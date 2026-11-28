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
        Ok(Self { client, policy })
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
            anyhow::ensure!(
                matches!(self.policy, HttpRoute::Off),
                "raw TCP proxying is unavailable"
            );
            Ok(tokio::net::TcpStream::connect((host, port)).await?)
        })
    }
}
