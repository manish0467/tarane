//! Services provided by the app hosting the music core.

use std::future::Future;
use std::path::Path;
use std::pin::Pin;

pub trait SecretStore: Send + Sync {
    fn get(&self, name: &str) -> Option<Vec<u8>>;
    fn set(&self, name: &str, secret: &[u8]) -> anyhow::Result<()>;
    fn delete(&self, name: &str);
}

pub trait DataDirs: Send + Sync {
    fn data(&self) -> &Path;
    fn cache(&self) -> &Path;
    fn downloads(&self) -> &Path;
}

pub type ProxyFuture<'a, T> = Pin<Box<dyn Future<Output = T> + Send + 'a>>;
pub type ExitCheck = for<'a> fn(&'a reqwest::Client) -> ProxyFuture<'a, bool>;

pub trait ProxyConfig: Send + Sync {
    fn http(&self) -> reqwest::Client;
    fn apply(&self, builder: reqwest::ClientBuilder) -> reqwest::ClientBuilder;
    fn routed(&self) -> bool;
    fn can_switch_exit(&self) -> bool;
    fn new_circuit(&self, available: ExitCheck) -> ProxyFuture<'_, bool>;
    fn connect<'a>(&'a self, host: &'a str, port: u16) -> ProxyFuture<'a, anyhow::Result<tokio::net::TcpStream>>;
}
