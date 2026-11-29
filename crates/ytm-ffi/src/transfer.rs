use std::sync::Arc;

use crate::{AbortOnDrop, YtmClient, YtmError, run};
use ytm_core::{
    platform::SecretStore,
    transfer::{Dest, Phase, SPOTIFY_SECRET, Search, Transfer, spotify},
};

#[derive(uniffi::Record)]
pub struct SpotifyPlaylist {
    pub id: String,
    pub name: String,
    pub count: Option<u64>,
}

#[derive(Clone, Copy, uniffi::Enum)]
pub enum TransferStage {
    Reading,
    Matching,
    Checking,
    Saving,
}

#[uniffi::export(callback_interface)]
pub trait TransferProgress: Send + Sync {
    fn progress(&self, stage: TransferStage, done: u64, total: u64);
}

#[derive(uniffi::Record)]
pub struct TransferResult {
    pub added: u64,
    pub not_found: Vec<String>,
    pub skipped: u64,
    pub error: Option<String>,
}

#[uniffi::export]
impl YtmClient {
    pub async fn spotify_playlists(self: Arc<Self>) -> Result<Vec<SpotifyPlaylist>, YtmError> {
        run(async move {
            let cookie = self.spotify_cookie()?;
            let client =
                spotify::Client::connect(Some(&cookie), &self._dirs.data, self.proxy.as_ref())
                    .await
                    .map_err(spotify_error)?;
            Ok(client
                .account()
                .await
                .map_err(spotify_error)?
                .library
                .into_iter()
                .map(|entry| SpotifyPlaylist {
                    id: entry.source.key().into(),
                    name: entry.name,
                    count: entry.count.map(|n| n as u64),
                })
                .collect())
        })
        .await
    }

    /// Creates a private playlist. Cancelling the UniFFI future stops the Rust job.
    pub async fn transfer_spotify(
        self: Arc<Self>,
        playlist: SpotifyPlaylist,
        expected_epoch: u64,
        progress: Box<dyn TransferProgress>,
    ) -> Result<TransferResult, YtmError> {
        run(async move {
            let _single = self.transfer_lock.try_lock().map_err(|_| YtmError::InvalidArgument)?;
            let _account = self.account_changes.read().await;
            self.require_account()?;
            self.require_epoch(expected_epoch)?;
            self.spotify_cookie()?;
            let source = if playlist.id == "liked" { spotify::Source::Liked }
                else { spotify::Source::parse(&playlist.id).map_err(|_| YtmError::InvalidArgument)? };
            let notifications = Arc::new(tokio::sync::Notify::new());
            let wake = notifications.clone();
            let transfer = Transfer::without_browser(&self._dirs.data, self.secrets.clone(), self.proxy.clone(),
                Arc::new(move || wake.notify_one()));
            // Spotify's web client keeps its query cache next to the transfer files.
            let mut task = transfer.start_task(&tokio::runtime::Handle::current(),self.api.clone(),source,
                Dest::Playlist(format!("{} (from Spotify)", playlist.name)), false).ok_or(YtmError::Internal)?;
            let _stop = AbortOnDrop(task.abort_handle());
            loop {
                tokio::select! {
                    ended = &mut task => { ended.map_err(|_| YtmError::Internal)?; break; },
                    _ = notifications.notified() => {
                        let update = transfer.job.lock().unwrap().as_ref().and_then(|job| match job.phase {
                            Phase::Reading => Some((TransferStage::Reading,job.read)),
                            Phase::Searching => Some((TransferStage::Matching,(job.searched(),job.tracks.len()))),
                            Phase::Checking => Some((TransferStage::Checking,(0,0))),
                            Phase::Saving => Some((TransferStage::Saving, job.saving)),
                            _ => None,
                        });
                        if let Some((stage,(done,total))) = update { progress.progress(stage,done as u64,total as u64); }
                        transfer.skip_review();
                    }
                }
            }
            let job = transfer.job.lock().unwrap();
            let job = job.as_ref().ok_or(YtmError::Internal)?;
            Ok(TransferResult {
                added: job.summary.as_ref().map_or(0, |s| s.added as u64),
                not_found: job.tracks.iter().zip(&job.results).filter(|(_,result)| matches!(result, Search::Missing | Search::Skipped))
                   .map(|(track,_)| format!("{} · {}", track.name, track.artist_line())).collect(),
                skipped: job.not_songs as u64,
                error: match &job.phase { Phase::Failed(message) => Some(message.clone()), _ => None },
            })
        }).await
    }
}

impl YtmClient {
    fn spotify_cookie(&self) -> Result<String, YtmError> {
        self.secrets
            .get(SPOTIFY_SECRET)
            .and_then(|b| String::from_utf8(b).ok())
            .ok_or(YtmError::SignInRequired)
    }
}

fn spotify_error(error: anyhow::Error) -> YtmError {
    if error.is::<spotify::SignedOut>() {
        YtmError::SignInRequired
    } else {
        error.into()
    }
}
