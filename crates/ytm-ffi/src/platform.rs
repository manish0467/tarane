use std::path::{Path, PathBuf};

use ytm_core::platform as core;

use crate::YtmError;

#[derive(uniffi::Record)]
pub struct ClientConfig {
    pub data_dir: String,
    pub cache_dir: String,
    pub downloads_dir: String,
    pub locale: String,
    pub proxy_route: ProxyRoute,
}

#[derive(uniffi::Enum)]
pub enum ProxyRoute {
    Off,
    /// Uses the system proxy sources available to reqwest.
    System,
    Custom {
        url: String,
    },
}

#[uniffi::export(callback_interface)]
pub trait SecretStore: Send + Sync {
    fn get(&self, name: String) -> Option<Vec<u8>>;
    fn set(&self, name: String, secret: Vec<u8>) -> Result<(), YtmError>;
    fn delete(&self, name: String);
}

#[derive(uniffi::Enum)]
pub enum ChallengeKind {
    Google,
    Spotify,
    Turnstile,
}

#[uniffi::export(callback_interface)]
pub trait WebChallenge: Send + Sync {
    fn begin(&self, request_id: u64, kind: ChallengeKind);
    fn cancel(&self, request_id: u64);
    fn forget_sign_in(&self, site: crate::SignInSite);
}

#[derive(uniffi::Enum)]
pub enum ClientEvent {
    SessionRejected,
}

#[uniffi::export(callback_interface)]
pub trait ClientEvents: Send + Sync {
    fn on_event(&self, event: ClientEvent);
}

pub(crate) struct Secrets(pub Box<dyn SecretStore>);

impl core::SecretStore for Secrets {
    fn get(&self, name: &str) -> Option<Vec<u8>> {
        self.0.get(name.to_owned())
    }

    fn set(&self, name: &str, secret: &[u8]) -> anyhow::Result<()> {
        Ok(self.0.set(name.to_owned(), secret.to_vec())?)
    }

    fn delete(&self, name: &str) {
        self.0.delete(name.to_owned());
    }
}

pub(crate) struct Dirs {
    pub data: PathBuf,
    pub cache: PathBuf,
    pub downloads: PathBuf,
}

impl core::DataDirs for Dirs {
    fn data(&self) -> &Path {
        &self.data
    }
    fn cache(&self) -> &Path {
        &self.cache
    }
    fn downloads(&self) -> &Path {
        &self.downloads
    }
}

pub(crate) struct Proxy {
    socket_route: hyper_util::client::proxy::matcher::Matcher,
    client: reqwest::Client,
    policy: HttpRoute,
}

enum HttpRoute {
    Off,
    System,
    Custom(Box<reqwest::Proxy>),
}

impl HttpRoute {
    fn apply(&self, builder: reqwest::ClientBuilder) -> reqwest::ClientBuilder {
        let builder = builder.use_rustls_tls();
        match self {
            Self::Off => builder.no_proxy(),
            Self::System => builder,
            Self::Custom(proxy) => builder.no_proxy().proxy(proxy.as_ref().clone()),
        }
    }
}

impl Proxy {
    pub fn new(route: ProxyRoute) -> Result<Self, YtmError> {
        use hyper_util::client::proxy::matcher::Matcher;
        let socket_route = match &route {
            ProxyRoute::System => Matcher::from_system(),
            ProxyRoute::Off => Matcher::builder().build(),
            ProxyRoute::Custom { url } => {
                let matcher = Matcher::builder().all(url).build();
                if matcher
                    .intercept(&"https://example.org".parse().unwrap())
                    .is_none()
                {
                    return Err(YtmError::InvalidArgument);
                }
                matcher
            }
        };
        let policy = match route {
            ProxyRoute::Off => HttpRoute::Off,
            ProxyRoute::System => HttpRoute::System,
            ProxyRoute::Custom { url } => {
                let proxy = reqwest::Proxy::all(url).map_err(|_| YtmError::InvalidArgument)?;
                HttpRoute::Custom(Box::new(proxy))
            }
        };
        let client = policy
            .apply(reqwest::Client::builder())
            .connect_timeout(std::time::Duration::from_secs(10))
            .timeout(std::time::Duration::from_secs(30))
            .build()
            .map_err(|_| YtmError::Internal)?;
        Ok(Self {
            client,
            policy,
            socket_route,
        })
    }
}

impl core::ProxyConfig for Proxy {
    fn http(&self) -> reqwest::Client {
        self.client.clone()
    }
    fn apply(&self, builder: reqwest::ClientBuilder) -> reqwest::ClientBuilder {
        self.policy.apply(builder)
    }
    fn routed(&self) -> bool {
        matches!(self.policy, HttpRoute::Custom(_))
    }
    fn can_switch_exit(&self) -> bool {
        false
    }
    fn new_circuit(&self, _: core::ExitCheck) -> core::ProxyFuture<'_, bool> {
        Box::pin(async { false })
    }

    fn connect<'a>(
        &'a self,
        host: &'a str,
        port: u16,
    ) -> core::ProxyFuture<'a, anyhow::Result<tokio::net::TcpStream>> {
        Box::pin(async move {
            use hyper_util::client::legacy::connect::{
                HttpConnector,
                proxy::{SocksV5, Tunnel},
            };
            use tower_service::Service;

            let dst = format!("https://{host}:{port}/").parse()?;
            let Some(proxy) = self.socket_route.intercept(&dst) else {
                return Ok(tokio::net::TcpStream::connect((host, port)).await?);
            };
            let mut tcp = HttpConnector::new();
            tcp.enforce_http(false);
            let uri = proxy.uri();
            let stream = match uri.scheme_str() {
                Some("http") => {
                    let mut tunnel = Tunnel::new(uri.clone(), tcp);
                    if let Some(auth) = proxy.basic_auth() {
                        tunnel = tunnel.with_auth(auth.clone());
                    }
                    tunnel.call(dst).await?
                }
                Some("socks5" | "socks5h") => {
                    let mut tunnel = SocksV5::new(uri.clone(), tcp);
                    if let Some((user, pass)) = proxy.raw_auth() {
                        tunnel = tunnel.with_auth(user.to_owned(), pass.to_owned());
                    }
                    tunnel.call(dst).await?
                }
                _ => anyhow::bail!("unsupported Jam proxy scheme"),
            };
            Ok(stream.into_inner())
        })
    }
}

#[cfg(test)]
mod jam_tests {
    use super::*;
    use ytm_core::platform::ProxyConfig;
    use tokio::io::{AsyncBufReadExt, AsyncWriteExt, BufReader};
    use tokio::net::TcpListener;

    #[tokio::test]
    async fn system_route_can_open_a_jam_socket_without_a_proxy() {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let mut proxy = Proxy::new(ProxyRoute::System).unwrap();
        // Isolate the test from proxy settings on the machine running it.
        proxy.socket_route = hyper_util::client::proxy::matcher::Matcher::builder().build();
        let socket = proxy
            .connect("127.0.0.1", listener.local_addr().unwrap().port())
            .await
            .unwrap();
        assert_eq!(socket.peer_addr().unwrap(), listener.local_addr().unwrap());
    }

    #[tokio::test]
    async fn custom_http_route_tunnels_to_the_relay() {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let proxy = Proxy::new(ProxyRoute::Custom {
            url: format!("http://{}", listener.local_addr().unwrap()),
        })
        .unwrap();
        let server = tokio::spawn(async move {
            let (mut client, _) = listener.accept().await.unwrap();
            let mut lines = BufReader::new(&mut client).lines();
            assert_eq!(
                lines.next_line().await.unwrap().unwrap(),
                "CONNECT relay.example:443 HTTP/1.1"
            );
            while !lines.next_line().await.unwrap().unwrap().is_empty() {}
            client.write_all(b"HTTP/1.1 200 OK\r\n\r\n").await.unwrap();
        });
        proxy.connect("relay.example", 443).await.unwrap();
        server.await.unwrap();
    }
}
