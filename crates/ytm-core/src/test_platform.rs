use std::path::PathBuf;
use std::sync::{Mutex, atomic::{AtomicU64, Ordering}};

use crate::platform::SecretStore;

#[derive(Default)]
pub(super) struct MemoryCredentials {
    secrets: Mutex<std::collections::HashMap<String, Vec<u8>>>,
    after_set: Option<Box<dyn Fn() + Send + Sync>>,
}

impl MemoryCredentials {
    pub(super) fn checking_set(check: impl Fn() + Send + Sync + 'static) -> Self {
        Self { after_set: Some(Box::new(check)), ..Self::default() }
    }
}

impl SecretStore for MemoryCredentials {
    fn get(&self, name: &str) -> Option<Vec<u8>> {
        self.secrets.lock().unwrap().get(name).cloned()
    }
    fn set(&self, name: &str, secret: &[u8]) -> anyhow::Result<()> {
        self.secrets.lock().unwrap().insert(name.to_owned(), secret.to_vec());
        if let Some(check) = &self.after_set {
            check();
        }
        Ok(())
    }
    fn delete(&self, name: &str) {
        self.secrets.lock().unwrap().remove(name);
    }
}

pub(super) struct Profile(pub PathBuf);

impl Profile {
    pub(super) fn new() -> Self {
        static NEXT: AtomicU64 = AtomicU64::new(0);
        let at = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).unwrap().as_nanos();
        let path = std::env::temp_dir().canonicalize().unwrap().join(format!("ytm-test-{}-{at}-{}", std::process::id(), NEXT.fetch_add(1, Ordering::Relaxed)));
        std::fs::create_dir(&path).unwrap();
        Self(path)
    }
}

impl Drop for Profile {
    fn drop(&mut self) {
        let path = self.0.canonicalize().unwrap();
        assert_eq!(path, self.0);
        assert_eq!(path.parent(), Some(std::env::temp_dir().canonicalize().unwrap().as_path()));
        std::fs::remove_dir_all(path).unwrap();
    }
}

impl crate::platform::DataDirs for Profile {
    fn data(&self) -> &std::path::Path { &self.0 }
    fn cache(&self) -> &std::path::Path { &self.0 }
    fn downloads(&self) -> &std::path::Path { &self.0 }
}

pub(super) struct Direct;

impl crate::platform::ProxyConfig for Direct {
    fn http(&self) -> reqwest::Client { reqwest::Client::new() }
    fn apply(&self, builder: reqwest::ClientBuilder) -> reqwest::ClientBuilder { builder }
    fn routed(&self) -> bool { false }
    fn can_switch_exit(&self) -> bool { false }
    fn new_circuit(&self, _: crate::platform::ExitCheck) -> crate::platform::ProxyFuture<'_, bool> {
        Box::pin(async { false })
    }
    fn connect<'a>(&'a self, host: &'a str, port: u16) -> crate::platform::ProxyFuture<'a, anyhow::Result<tokio::net::TcpStream>> {
        Box::pin(async move { Ok(tokio::net::TcpStream::connect((host, port)).await?) })
    }
}

/// Run the opt-in account tests in a temporary profile with an explicit session fixture.
pub(super) fn signed_api() -> (Profile, crate::ytmapi::Api) {
    use crate::platform::DataDirs;
    let profile = Profile::new();
    let path = std::env::var_os("YTM_TEST_SESSION").expect("set YTM_TEST_SESSION to a test account's session JSON file");
    let session: crate::webmusic::Session = serde_json::from_slice(&std::fs::read(path).unwrap()).unwrap();
    let api = crate::test_api(profile.data());
    assert!(api.sign_in(session));
    (profile, api)
}
