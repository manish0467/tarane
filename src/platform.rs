//! Services provided by the app hosting the music core.

use std::path::Path;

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
