//! Shared audio source selection and player requests.

use crate::{innertube, jsc, webmusic, ytmapi};
use anyhow::Context;
use std::future::Future;
use std::sync::Arc;
use tokio::sync::OnceCell;

#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Source {
    VisionOs,
    /// The visionOS player's HLS segments: where its file URLs are cut off at 1 MiB.
    VisionOsHls,
    /// iOS Producer's file, for a Made for Kids song visionOS refuses.
    IosProducer,
    WebMusic,
    /// An RSS podcast episode's file, which the web player finds without Premium.
    Feed,
    YtDlp,
    YtDlpAfterBotCheck,
    SafariHls,
}

/// The host supplies preferences and fallbacks that depend on its playback engine.
pub trait ResolverHost: Sync {
    type Stream: Send;

    fn api(&self) -> &ytmapi::Api;
    fn solver(&self) -> &jsc::Solver;
    fn http(&self) -> reqwest::Client {
        self.api().http()
    }
    fn warm_signed_in(&self);
    fn known_not_premium(&self) -> bool;
    fn is_premium(&self, session: &webmusic::Session) -> impl Future<Output = bool> + Send;
    fn resolve_from(
        &self,
        source: Source,
        video_id: &str,
        opus: bool,
    ) -> impl Future<Output = anyhow::Result<Self::Stream>> + Send;
    fn account_fallback(
        &self,
        session: &webmusic::Session,
        video_id: &str,
        best: bool,
        error: anyhow::Error,
    ) -> impl Future<Output = anyhow::Result<(Source, Self::Stream)>> + Send;
    fn unavailable_fallback(
        &self,
        session: &webmusic::Session,
        video_id: &str,
        best: bool,
    ) -> impl Future<Output = anyhow::Result<(Source, Self::Stream)>> + Send;

    /// Find a stream URL, trying the fastest source that can play the song. `best`
    /// (downloads) takes the high quality stream whatever the setting, and waits for
    /// the solver it needs. Playback takes Opus where there is one (Premium's 774 at
    /// ~256 kbps, else 251); downloads stay AAC, which saves as a tagged .m4a.
    fn resolve(
        &self,
        video_id: &str,
        best: bool,
        high_quality: bool,
        prefer_hls: bool,
    ) -> impl Future<Output = anyhow::Result<(Source, Self::Stream)>> + Send {
        async move {
            let hq = best || high_quality;
            if best
                && !self.solver().ready()
                && let Some(session) = self.api().account()
                && self.is_premium(&session).await
                && let Err(e) = self.solver().warm(&self.http()).await
            {
                log::warn!("solver warm-up failed: {e:#}");
            }
            // High quality needs the signed-in player's solver. Until it's prepared (a new
            // install, a new player version: ~5 s or more), play standard quality at once.
            // Without Premium it's never prepared, and standard quality is all there is.
            let solver_ready = self.solver().ready();
            if hq && !solver_ready && self.api().account().is_some() && !self.known_not_premium() {
                log::info!("{video_id}: solver not ready yet, standard quality for now");
                self.warm_signed_in();
            }
            // The signed-in web player refused already: it isn't asked again below.
            let mut web_refused = false;
            if hq
                && solver_ready
                && let Some(session) = self.api().account()
                && self.is_premium(&session).await
            {
                match self.resolve_from(Source::WebMusic, video_id, !best).await {
                    Ok(s) => return Ok((Source::WebMusic, s)),
                    // Not fatal: the usual 128 kbps stream still plays.
                    Err(e) => {
                        web_refused = e.downcast_ref::<innertube::Refused>().is_some();
                        log::warn!(
                            "high quality stream failed for {video_id} ({e:#}); using standard quality"
                        );
                    }
                }
            }
            // Downloads stay on the file stream: they're saved as the .m4a it is.
            if !best && prefer_hls {
                match self
                    .resolve_from(Source::VisionOsHls, video_id, false)
                    .await
                {
                    Ok(s) => return Ok((Source::VisionOsHls, s)),
                    // The signed-in paths below take it.
                    Err(e) if needs_account(&e) => {}
                    Err(e) => log::warn!(
                        "HLS stream failed for {video_id} ({e:#}); trying the file stream"
                    ),
                }
            }
            match self.resolve_from(Source::VisionOs, video_id, !best).await {
                Ok(s) => Ok((Source::VisionOs, s)),
                // Age-restricted or Premium-only: only signed-in web players get it.
                Err(e) if needs_account(&e) => {
                    log::info!("{video_id} needs a signed-in player ({e:#})");
                    let session = self
                        .api()
                        .account()
                        .ok_or_else(|| anyhow::anyhow!("sign in to play this song"))?;
                    if self.is_premium(&session).await {
                        match self.resolve_from(Source::WebMusic, video_id, !best).await {
                            Ok(s) => return Ok((Source::WebMusic, s)),
                            Err(e) => log::warn!(
                                "web music player failed ({e:#}); trying the host fallback"
                            ),
                        }
                    }
                    self.account_fallback(&session, video_id, best, e).await
                }
                // visionOS answers the same for a video that's gone, one blocked where the
                // user is (#373), a Made for Kids song, and an episode of a podcast added by
                // RSS. The signed-in web player gets one try: it may play the first two, and
                // has the episode's feed. Then iOS Producer, which plays Made for Kids songs:
                // last, so the others don't wait for it. (Upstream ytm-rs 5e54952.)
                Err(e) if not_available(&e) => {
                    if let Some(session) = self.api().account().filter(|_| !web_refused) {
                        match self.unavailable_fallback(&session, video_id, best).await {
                            Ok(found) => {
                                log::info!("{video_id}: visionOS said {e}; {:?} plays it", found.0);
                                return Ok(found);
                            }
                            Err(web) if web.downcast_ref::<innertube::Refused>().is_some() => {
                                log::info!("{video_id}: the signed-in web player says {web} too");
                            }
                            Err(web) => log::warn!("{video_id}: signed-in retry failed: {web:#}"),
                        }
                    }
                    match self.resolve_from(Source::IosProducer, video_id, false).await {
                        Ok(s) => {
                            log::info!("{video_id}: visionOS said {e}; iOS Producer plays it");
                            Ok((Source::IosProducer, s))
                        }
                        Err(ios) => {
                            log::info!("{video_id}: iOS Producer can't play it either ({ios:#})");
                            Err(e)
                        }
                    }
                }
                Err(e) => Err(e),
            }
        }
    }
}

pub struct Player<'a> {
    api: &'a ytmapi::Api,
    solver: &'a jsc::Solver,
    proxied: bool,
    premium: Arc<OnceCell<bool>>,
    range_supported: Arc<OnceCell<bool>>,
    tried_web: std::sync::atomic::AtomicBool,
}

impl<'a> Player<'a> {
    pub fn new(api: &'a ytmapi::Api, solver: &'a jsc::Solver, proxied: bool) -> Self {
        Self {
            api,
            solver,
            proxied,
            premium: Default::default(),
            range_supported: Default::default(),
            tried_web: Default::default(),
        }
    }

    /// Share status across requests for one account epoch.
    pub fn with_premium_status(mut self, status: Arc<OnceCell<bool>>) -> Self {
        self.premium = status;
        self
    }

    /// Share the visionOS range probe result across requests using one client route.
    pub fn with_range_status(mut self, status: Arc<OnceCell<bool>>) -> Self {
        self.range_supported = status;
        self
    }

    fn http(&self) -> reqwest::Client {
        self.api.http()
    }

    pub async fn web_stream(
        &self,
        session: &webmusic::Session,
        video_id: &str,
        opus: bool,
    ) -> anyhow::Result<webmusic::Audio> {
        session
            .audio_stream(&self.http(), self.solver, video_id, opus, self.proxied)
            .await
    }

    pub async fn visionos_hls(&self, video_id: &str) -> anyhow::Result<innertube::HlsStream> {
        #[cfg(feature = "test-support")]
        if let Some(response) = self
            .api
            .recorded("visionos/hls", &serde_json::json!({ "videoId": video_id }))
        {
            let url = response["manifestUrl"]
                .as_str()
                .ok_or_else(|| anyhow::anyhow!("missing recorded HLS URL"))?;
            let media = response["mediaPlaylist"]
                .as_str()
                .ok_or_else(|| anyhow::anyhow!("missing recorded media playlist"))?;
            return innertube::hls_media_stream(&response, video_id, url.to_owned(), media);
        }
        let vd = self.api.visitor_data(false).await?;
        match innertube::hls_audio(&self.http(), video_id, &vd).await {
            Ok(s) => Ok(s),
            Err(e) if needs_account(&e) => Err(e),
            Err(e) => {
                log::info!("visionOS player (HLS): {e:#}; retrying with new visitor data");
                let vd = self.api.visitor_data(true).await?;
                innertube::hls_audio(&self.http(), video_id, &vd).await
            }
        }
    }

    pub async fn visionos_stream(
        &self,
        video_id: &str,
        opus: bool,
    ) -> anyhow::Result<innertube::Stream> {
        #[cfg(feature = "test-support")]
        if let Some(response) = self.api.recorded(
            "visionos/player",
            &serde_json::json!({ "videoId": video_id }),
        ) {
            return innertube::select_audio(&response, video_id, opus);
        }
        let vd = self.api.visitor_data(false).await?;
        match innertube::audio_stream(&self.http(), video_id, &vd, opus).await {
            Ok(s) => Ok(s),
            Err(e) if needs_account(&e) => Err(e),
            Err(e) => {
                // A stale/flagged visitor ID is the usual cause; retry once with a fresh one.
                log::info!("visionOS player: {e:#}; retrying with new visitor data");
                let vd = self.api.visitor_data(true).await?;
                innertube::audio_stream(&self.http(), video_id, &vd, opus).await
            }
        }
    }
}

/// The anonymous visionOS player refused because the song needs an account:
/// age-restricted (LOGIN_REQUIRED) or Music Premium only.
pub fn needs_account(e: &anyhow::Error) -> bool {
    let msg = e.to_string();
    msg.contains("LOGIN_REQUIRED") || msg.contains("Premium")
}

/// The anonymous visionOS player says the video isn't there ("ERROR: This video is not
/// available"), which is also its answer for an episode of a podcast added by RSS.
/// Nothing in that answer tells the two apart.
pub fn not_available(e: &anyhow::Error) -> bool {
    e.downcast_ref::<innertube::Refused>()
        .is_some_and(|r| matches!(r.status.as_str(), "ERROR" | "UNPLAYABLE"))
}

pub enum AudioSource {
    Progressive {
        stream: innertube::Stream,
        user_agent: &'static str,
    },
    Hls(innertube::HlsStream),
    Feed(webmusic::Feed),
}

#[derive(Debug)]
struct RangeProbeTransport;

impl std::fmt::Display for RangeProbeTransport {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str("visionOS range probe could not reach the server")
    }
}

impl Player<'_> {
    pub async fn source(
        &self,
        source: Source,
        video_id: &str,
        opus: bool,
    ) -> anyhow::Result<AudioSource> {
        match source {
            Source::VisionOs => Ok(AudioSource::Progressive {
                stream: self.visionos_stream(video_id, opus).await?,
                user_agent: innertube::UA,
            }),
            Source::VisionOsHls => Ok(AudioSource::Hls(self.visionos_hls(video_id).await?)),
            Source::IosProducer => {
                let vd = self.api.visitor_data(false).await?;
                Ok(AudioSource::Progressive {
                    stream: innertube::ios_producer_audio_stream(&self.http(), video_id, &vd).await?,
                    user_agent: innertube::IOS_PRODUCER_UA,
                })
            }
            Source::WebMusic => {
                let session = self.api.account().ok_or(ytmapi::NotSignedIn)?;
                Ok(match self.web_stream(&session, video_id, opus).await? {
                    webmusic::Audio::YouTube(stream) => AudioSource::Progressive {
                        stream,
                        user_agent: webmusic::UA,
                    },
                    webmusic::Audio::Feed(feed) => AudioSource::Feed(feed),
                })
            }
            _ => anyhow::bail!("source requires a host fallback"),
        }
    }

    /// Prepare the signed-in player ahead of playback on the host runtime.
    pub async fn warm_if_premium(&self, session: &webmusic::Session, epoch: u64) {
        if self.is_premium(session).await
            && self.api.epoch() == epoch
            && let Err(error) = self.solver.warm(&self.http()).await
        {
            log::warn!("solver warm-up failed: {error:#}");
        }
    }

    /// Prefer the same taggable AAC file as desktop downloads, with HLS on routes
    /// where the file cannot be resolved or read beyond its first range.
    pub async fn resolve_download(&self, video_id: &str) -> anyhow::Result<AudioSource> {
        match ResolverHost::resolve(self, video_id, true, false, false).await {
            Ok((_, audio)) => Ok(audio),
            Err(error) => self.source(Source::VisionOsHls, video_id, false).await.or(Err(error)),
        }
    }

    /// Portable playback: try the configured audio source order, then HLS if
    /// progressive playback cannot be resolved.
    pub async fn resolve(&self, video_id: &str, high_quality: bool) -> anyhow::Result<AudioSource> {
        let high_quality = high_quality && self.premium.get() == Some(&true) && self.solver.ready();
        let prefer_hls = self.range_supported.get() == Some(&false);
        let primary =
            match ResolverHost::resolve(self, video_id, false, high_quality, prefer_hls).await {
                Ok((_, audio)) => return Ok(audio),
                Err(error) => error,
            };
        // A transport error on the range probe takes the per-song HLS path.
        if !primary.is::<RangeProbeTransport>()
            && !self.tried_web.load(std::sync::atomic::Ordering::Relaxed)
            && self.api.account().is_some()
            && let Ok(stream) = self.resolve_from(Source::WebMusic, video_id, true).await
        {
            return Ok(stream);
        }
        if prefer_hls {
            return Err(primary);
        }
        self.source(Source::VisionOsHls, video_id, false)
            .await
            .or(Err(primary))
    }
}

impl ResolverHost for Player<'_> {
    type Stream = AudioSource;

    fn api(&self) -> &ytmapi::Api {
        self.api
    }
    fn solver(&self) -> &jsc::Solver {
        self.solver
    }
    fn warm_signed_in(&self) {}
    fn known_not_premium(&self) -> bool {
        self.premium.get() == Some(&false)
    }

    async fn is_premium(&self, session: &webmusic::Session) -> bool {
        self.premium
            .get_or_try_init(|| async {
                #[cfg(feature = "test-support")]
                if let Some(response) = self
                    .api
                    .recorded("webmusic/premium", &serde_json::Value::Null)
                {
                    return Ok(response.as_bool().unwrap_or(false));
                }
                session.is_premium(&self.http(), self.proxied).await
            })
            .await
            .copied()
            .unwrap_or(false)
    }

    async fn resolve_from(
        &self,
        source: Source,
        video_id: &str,
        opus: bool,
    ) -> anyhow::Result<Self::Stream> {
        if source == Source::WebMusic {
            self.tried_web
                .store(true, std::sync::atomic::Ordering::Relaxed);
        }
        let audio = self.source(source, video_id, opus).await?;
        if source == Source::VisionOs
            && let AudioSource::Progressive { stream, user_agent } = &audio
            && stream.size > 1 << 20
        {
            // Some networks can read the first MiB but reject subsequent ranges.
            let supported = self
                .range_supported
                .get_or_try_init(|| async {
                    self.http()
                        .get(&stream.url)
                        .header(reqwest::header::USER_AGENT, *user_agent)
                        .header(reqwest::header::RANGE, "bytes=1048576-1048576")
                        .timeout(std::time::Duration::from_secs(8))
                        .send()
                        .await
                        .map(|response| response.status() == reqwest::StatusCode::PARTIAL_CONTENT)
                        .map_err(reqwest::Error::without_url)
                        .context(RangeProbeTransport)
                })
                .await?;
            anyhow::ensure!(*supported, "visionOS file cannot be read beyond 1 MiB");
        }
        Ok(audio)
    }

    async fn account_fallback(
        &self,
        _: &webmusic::Session,
        _: &str,
        _: bool,
        error: anyhow::Error,
    ) -> anyhow::Result<(Source, Self::Stream)> {
        Err(error)
    }

    async fn unavailable_fallback(
        &self,
        _: &webmusic::Session,
        video_id: &str,
        best: bool,
    ) -> anyhow::Result<(Source, Self::Stream)> {
        Ok((
            Source::WebMusic,
            self.resolve_from(Source::WebMusic, video_id, !best).await?,
        ))
    }
}
