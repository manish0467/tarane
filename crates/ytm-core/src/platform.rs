//! Services provided by the app hosting the music core.

use std::future::Future;
use std::path::{Path, PathBuf};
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

#[derive(Clone, Copy)]
pub enum SignInSite {
    Google,
    Spotify,
}

pub enum SignInOutcome {
    /// Google's Cookie header or Spotify's sp_dc value.
    Cookie(String),
    Cancelled,
    Failed(String),
}

pub trait WebChallenge: Send + Sync {
    fn sign_in(&self, site: SignInSite, profile: PathBuf, done: Box<dyn FnOnce(SignInOutcome) + Send>);
    fn forget_sign_in(&self, profile: &Path);
    /// Runs the verification page synchronously. Call from a blocking thread.
    fn turnstile(&self, profile: PathBuf) -> anyhow::Result<String>;
}

pub mod translation {
    use std::sync::OnceLock;

    use fluent_templates::fluent_bundle::FluentValue;

    pub trait Translator: Send + Sync {
        fn text(&self, id: &'static str) -> &'static str;
        fn format(&self, id: &'static str, args: &[(&'static str, FluentValue<'_>)]) -> String;
    }

    static TRANSLATOR: OnceLock<&'static dyn Translator> = OnceLock::new();

    /// Install an app's translator before its services start.
    pub fn install(translator: &'static dyn Translator) {
        let _ = TRANSLATOR.set(translator);
    }

    fn active() -> &'static dyn Translator {
        TRANSLATOR.get().copied().unwrap_or(&crate::i18n::FluentTranslator)
    }

    pub fn text(id: &'static str) -> &'static str {
        active().text(id)
    }

    pub fn format(id: &'static str, args: &[(&'static str, FluentValue<'_>)]) -> String {
        active().format(id, args)
    }
}
