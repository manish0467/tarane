//! Pages kept for offline use: every `browse` answer (home, library, playlists, albums,
//! artists, and the further pages of each) is written to disk as it comes, and when
//! YouTube Music can't be reached the last one kept for the same request is answered
//! instead, so the page still opens without a connection. Like a music app's metadata
//! cache: the songs listed may not play offline, but the list is there.
//!
//! Kept per account and channel (a sign-in or sign-out clears them all, so one account
//! never sees another's library), under a size cap: the pages saved longest ago go first.

use serde_json::Value;
use sha2::{Digest, Sha256};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU32, Ordering::Relaxed};

/// How much disk the kept pages may take.
const CAP_BYTES: u64 = 64 * 1024 * 1024;
/// Prune after this many saves, not after each: it lists the whole folder.
const PRUNE_EVERY: u32 = 25;

/// The endpoints whose answers are kept: reading pages, not acting on anything.
pub(crate) fn kept(endpoint: &str) -> bool {
    endpoint == "browse"
}

pub(crate) struct SavedPages {
    dir: PathBuf,
    saves: AtomicU32,
}

impl SavedPages {
    pub(crate) fn new(data_dir: &Path) -> Self {
        Self { dir: data_dir.join("saved-pages"), saves: AtomicU32::new(0) }
    }

    /// The file a request's answer is kept in. `scope` says whose it is: anonymous, or
    /// signed in as a channel.
    fn file(&self, scope: &str, endpoint: &str, body: &Value) -> PathBuf {
        let mut hash = Sha256::new();
        for part in [scope, "\n", endpoint, "\n", &body.to_string()] {
            hash.update(part.as_bytes());
        }
        let name: String = hash.finalize().iter().take(16).map(|b| format!("{b:02x}")).collect();
        self.dir.join(format!("{name}.json"))
    }

    /// Keeps `answer`. Written to a temporary file and renamed, so a page is never half there.
    pub(crate) async fn keep(&self, scope: &str, endpoint: &str, body: &Value, answer: &Value) {
        let file = self.file(scope, endpoint, body);
        let temp = file.with_extension("tmp");
        let Ok(bytes) = serde_json::to_vec(answer) else { return };
        let written = async {
            tokio::fs::create_dir_all(&self.dir).await?;
            tokio::fs::write(&temp, &bytes).await?;
            tokio::fs::rename(&temp, &file).await
        };
        if let Err(e) = written.await {
            log::debug!("saved pages: couldn't keep a page: {e}");
            return;
        }
        if self.saves.fetch_add(1, Relaxed).is_multiple_of(PRUNE_EVERY) {
            let dir = self.dir.clone();
            let _ = tokio::task::spawn_blocking(move || prune(&dir, CAP_BYTES)).await;
        }
    }

    /// Whether an answer is kept for this request.
    pub(crate) fn has(&self, scope: &str, endpoint: &str, body: &Value) -> bool {
        self.file(scope, endpoint, body).exists()
    }

    /// The answer last kept for this request, if any.
    pub(crate) async fn get(&self, scope: &str, endpoint: &str, body: &Value) -> Option<Value> {
        let bytes = tokio::fs::read(self.file(scope, endpoint, body)).await.ok()?;
        serde_json::from_slice(&bytes).ok()
    }

    /// Forgets every kept page: after a sign-in or sign-out they'd be someone else's.
    pub(crate) fn clear(&self) {
        let _ = std::fs::remove_dir_all(&self.dir);
    }
}

/// Deletes the pages saved longest ago until the folder is under `cap` bytes.
fn prune(dir: &Path, cap: u64) {
    let Ok(entries) = std::fs::read_dir(dir) else { return };
    let mut files: Vec<(std::time::SystemTime, u64, PathBuf)> = entries
        .flatten()
        .filter_map(|e| {
            let meta = e.metadata().ok()?;
            Some((meta.modified().ok()?, meta.len(), e.path()))
        })
        .collect();
    let mut total: u64 = files.iter().map(|f| f.1).sum();
    files.sort_by_key(|f| f.0);
    for (_, len, path) in files {
        if total <= cap {
            break;
        }
        if std::fs::remove_file(&path).is_ok() {
            total -= len;
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    fn folder(name: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!("tarane-saved-pages-{name}-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        dir
    }

    #[tokio::test]
    async fn a_page_comes_back_for_the_same_request_and_account_only() {
        let saved = SavedPages::new(&folder("same"));
        let body = json!({ "browseId": "VLPL123" });
        saved.keep("in:", "browse", &body, &json!({ "title": "Mine" })).await;
        assert_eq!(saved.get("in:", "browse", &body).await, Some(json!({ "title": "Mine" })));
        assert_eq!(saved.get("anon", "browse", &body).await, None);
        assert_eq!(saved.get("in:", "browse", &json!({ "browseId": "VLPL456" })).await, None);
        saved.clear();
        assert_eq!(saved.get("in:", "browse", &body).await, None);
    }

    #[test]
    fn pruning_drops_the_oldest_pages_first() {
        let dir = folder("prune");
        std::fs::create_dir_all(&dir).unwrap();
        for (i, name) in ["old", "middle", "new"].iter().enumerate() {
            let path = dir.join(format!("{name}.json"));
            std::fs::write(&path, vec![b'x'; 100]).unwrap();
            let at = std::time::SystemTime::UNIX_EPOCH + std::time::Duration::from_secs(1_000 + i as u64);
            std::fs::File::options().write(true).open(&path).unwrap().set_modified(at).unwrap();
        }
        prune(&dir, 200);
        assert!(!dir.join("old.json").exists());
        assert!(dir.join("middle.json").exists() && dir.join("new.json").exists());
        let _ = std::fs::remove_dir_all(&dir);
    }
}
