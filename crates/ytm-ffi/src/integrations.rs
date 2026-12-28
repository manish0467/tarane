use std::sync::Arc;

use ytm_core::{lastfm, listenbrainz, sponsorblock};

use crate::{YtmClient, YtmError, require_text, require_video_id, run};

#[derive(uniffi::Record)]
pub struct SponsorSegment {
    pub start_ms: u64,
    pub end_ms: u64,
    pub video_duration_ms: Option<u64>,
    pub category: String,
}

impl From<sponsorblock::Segment> for SponsorSegment {
    fn from(segment: sponsorblock::Segment) -> Self {
        use sponsorblock::Category;
        Self {
            start_ms: (segment.start * 1000.0).round() as u64,
            end_ms: (segment.end * 1000.0).round() as u64,
            video_duration_ms: (segment.video_duration > 0.0)
                .then(|| (segment.video_duration * 1000.0).round() as u64),
            category: match segment.category {
                Category::MusicOfftopic => "music_offtopic",
                Category::Sponsor => "sponsor",
                Category::Selfpromo => "selfpromo",
                Category::Interaction => "interaction",
                Category::Unknown => "unknown",
            }
            .into(),
        }
    }
}

#[uniffi::export(callback_interface)]
pub trait BrowserLauncher: Send + Sync {
    fn open(&self, url: String) -> Result<(), YtmError>;
}

#[derive(uniffi::Enum)]
pub enum ScrobbleService {
    LastFm,
    ListenBrainz,
}

#[derive(uniffi::Record)]
pub struct ScrobbleAccounts {
    pub last_fm: Option<String>,
    pub listen_brainz: Option<String>,
}

#[derive(uniffi::Record)]
pub struct ScrobbleTrack {
    pub video_id: String,
    pub title: String,
    pub artist: String,
    pub artists: String,
    pub album: Option<String>,
    pub duration_ms: Option<u64>,
    pub started_at_seconds: i64,
}

impl ScrobbleTrack {
    fn records(self) -> Result<(lastfm::Scrobble, listenbrainz::Listen), YtmError> {
        require_video_id(&self.video_id)?;
        require_text(&self.title)?;
        require_text(&self.artist)?;
        let duration = self.duration_ms.and_then(|ms| (ms / 1000).try_into().ok());
        let play = lastfm::Scrobble {
            artist: self.artist,
            track: self.title,
            album: self.album,
            duration,
            timestamp: self.started_at_seconds,
        };
        let listen = listenbrainz::Listen {
            artist: self.artists,
            track: play.track.clone(),
            album: play.album.clone(),
            duration,
            timestamp: play.timestamp,
            video_id: self.video_id,
        };
        Ok((play, listen))
    }
}

#[uniffi::export]
impl YtmClient {
    pub async fn sponsor_segments(
        self: Arc<Self>,
        video_id: String,
    ) -> Result<Vec<SponsorSegment>, YtmError> {
        run(async move {
            require_video_id(&video_id)?;
            let resolved = self.resolve_ytm_video_id(&video_id).await?;
            Ok(sponsorblock::segments(&self.api.http(), &resolved)
                .await?
                .into_iter()
                .map(Into::into)
                .collect())
        })
        .await
    }

    pub async fn scrobble_accounts(self: Arc<Self>) -> Result<ScrobbleAccounts, YtmError> {
        run(async move {
            Ok(ScrobbleAccounts {
                last_fm: self.last_fm.user(),
                listen_brainz: self.listen_brainz.user(),
            })
        })
        .await
    }

    pub async fn last_fm_sign_in(
        self: Arc<Self>,
        browser: Box<dyn BrowserLauncher>,
    ) -> Result<String, YtmError> {
        run(async move {
            let _change = self.last_fm_sign_in_lock.lock().await;
            self.last_fm
                .sign_in(&self.api.http(), |url| Ok(browser.open(url.to_owned())?))
                .await
                .map_err(integration_error)
        })
        .await
    }

    pub async fn listen_brainz_connect(self: Arc<Self>, token: String) -> Result<String, YtmError> {
        run(async move {
            require_text(&token)?;
            let _change = self.listen_brainz_sign_in_lock.lock().await;
            self.listen_brainz
                .connect(&self.api.http(), &token)
                .await
                .map_err(integration_error)
        })
        .await
    }

    pub async fn scrobble_sign_out(
        self: Arc<Self>,
        service: ScrobbleService,
    ) -> Result<(), YtmError> {
        run(async move {
            match service {
                ScrobbleService::LastFm => {
                    let _change = self.last_fm_sign_in_lock.lock().await;
                    self.last_fm.sign_out();
                }
                ScrobbleService::ListenBrainz => {
                    let _change = self.listen_brainz_sign_in_lock.lock().await;
                    self.listen_brainz.sign_out();
                }
            }
            Ok(())
        })
        .await
    }

    pub async fn scrobble_now_playing(
        self: Arc<Self>,
        service: ScrobbleService,
        track: ScrobbleTrack,
    ) -> Result<(), YtmError> {
        run(async move {
            let (play, listen) = track.records()?;
            let http = self.api.http();
            match service {
                ScrobbleService::LastFm => self.last_fm.now_playing(&http, &play).await,
                ScrobbleService::ListenBrainz => {
                    self.listen_brainz.now_playing(&http, &listen).await
                }
            }
            Ok(())
        })
        .await
    }

    pub async fn scrobble(
        self: Arc<Self>,
        service: ScrobbleService,
        track: ScrobbleTrack,
    ) -> Result<(), YtmError> {
        run(async move {
            let (play, listen) = track.records()?;
            let http = self.api.http();
            // Let a qualifying play reach the persistent queue even if the caller
            // disappears while the transport is waiting.
            tokio::spawn(async move {
                match service {
                    ScrobbleService::LastFm => self.last_fm.scrobble(&http, play).await,
                    ScrobbleService::ListenBrainz => self.listen_brainz.listen(&http, listen).await,
                }
            })
            .await
            .map_err(|_| YtmError::Internal)
        })
        .await
    }

    pub async fn retry_scrobbles(
        self: Arc<Self>,
        service: ScrobbleService,
    ) -> Result<(), YtmError> {
        run(async move {
            let http = self.api.http();
            match service {
                ScrobbleService::LastFm => self.last_fm.flush(&http).await,
                ScrobbleService::ListenBrainz => self.listen_brainz.flush(&http).await,
            }
            Ok(())
        })
        .await
    }
}

fn integration_error(error: anyhow::Error) -> YtmError {
    match error.downcast::<YtmError>() {
        Ok(error) => error,
        Err(error) if error.is::<reqwest::Error>() => error.into(),
        Err(_) => YtmError::ChallengeFailed,
    }
}
