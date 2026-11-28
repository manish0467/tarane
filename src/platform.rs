//! Services provided by the app hosting the music core.

pub trait SecretStore: Send + Sync {
    fn get(&self, name: &str) -> Option<Vec<u8>>;
    fn set(&self, name: &str, secret: &[u8]) -> anyhow::Result<()>;
    fn delete(&self, name: &str);
}
