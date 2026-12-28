//! Kotlin-facing YouTube Music client.
//!
//! UniFFI polls the exported futures through its Kotlin coroutine bridge. Each
//! export submits its work to the same native Tokio runtime and awaits the
//! join handle. Dropping the export future requests cancellation of that task.

mod account;
mod ai;
pub use ai::*;
mod browse;
pub use browse::{Charts, Mood, MoodGroup, MoodPage};
mod downloads;
pub use downloads::{DownloadInfo, DownloadProgress};
mod integrations;
mod jam;
pub use jam::*;
mod library;
mod lyrics;
mod platform;
mod records;
mod recognize;
mod transfer;
pub use transfer::*;
pub use recognize::Recognition;

use std::collections::HashMap;
use std::future::Future;
use std::sync::{Arc, LazyLock};

use account::Challenges;
pub use account::{Account, ChallengeOutcome, Channel, Channels, SignInResult, SignInSite};
pub use integrations::*;
pub use library::{
    AddResult, DuplicatePolicy, LibrarySnapshot, PlayReport, PlayReportHandle, PlaylistRemoval,
    PlaylistSortToken, SongRating,
};
pub use lyrics::{Lyrics, LyricsLine};
pub use platform::{
    ChallengeKind, ClientConfig, ClientEvent, ClientEvents, ProxyRoute, SecretStore, WebChallenge,
};
use platform::{Dirs, Proxy, Secrets};
pub use records::*;
use ytm_core::platform::{DataDirs, ProxyConfig};
use ytm_core::stream_resolve::{self, AudioSource};
use ytm_core::{innertube, jsc, locale, ytm, ytmapi};

uniffi::setup_scaffolding!();

static RUNTIME: LazyLock<std::io::Result<tokio::runtime::Runtime>> = LazyLock::new(|| {
    tokio::runtime::Builder::new_multi_thread()
        // Balanced thread pool for mobile HTTP/SQLite/QuickJS I/O without reserving 8-core idle stacks.
        .worker_threads(4)
        .max_blocking_threads(8)
        .thread_name("ytm-ffi")
        .enable_all()
        .build()
});

struct AbortOnDrop(tokio::task::AbortHandle);

impl Drop for AbortOnDrop {
    fn drop(&mut self) {
        self.0.abort();
    }
}

async fn run<T: Send + 'static>(
    operation: impl Future<Output = Result<T, YtmError>> + Send + 'static,
) -> Result<T, YtmError> {
    let runtime = RUNTIME.as_ref().map_err(|_| YtmError::Internal)?;
    let task = runtime.spawn(operation);
    let _cancel = AbortOnDrop(task.abort_handle());
    task.await.map_err(|_| YtmError::Internal)?
}

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum YtmError {
    #[error("Invalid argument")]
    InvalidArgument,
    #[error("Sign in to continue")]
    SignInRequired,
    #[error("Permission denied")]
    PermissionDenied,
    #[error("This item is unavailable")]
    Unavailable,
    #[error("Could not connect")]
    Offline,
    #[error("The request timed out")]
    Timeout,
    #[error("Too many requests")]
    RateLimited { retry_after_ms: Option<u64> },
    #[error("Sign-in could not be completed")]
    ChallengeFailed,
    #[error("The account or channel has changed")]
    AccountChanged,
    #[error("Storage is unavailable")]
    Storage,
    #[error("YouTube Music request failed")]
    Service { status: Option<u16> },
    #[error("Internal error")]
    Internal,
}

impl From<anyhow::Error> for YtmError {
    fn from(error: anyhow::Error) -> Self {
        if error.is::<ytmapi::NotSignedIn>() || error.to_string() == "sign in to play this song" {
            return Self::SignInRequired;
        }
        if error.is::<innertube::Refused>() {
            return Self::Unavailable;
        }
        let response = error.downcast_ref::<reqwest::Error>();
        if response.is_some_and(reqwest::Error::is_timeout) {
            return Self::Timeout;
        }
        if response.is_some_and(reqwest::Error::is_connect) {
            return Self::Offline;
        }
        let status = error
            .downcast_ref::<ytmapi::ApiError>()
            .map(|e| e.status)
            .or_else(|| {
                response
                    .and_then(reqwest::Error::status)
                    .map(|s| s.as_u16())
            });
        match status {
            Some(401) => Self::SignInRequired,
            Some(403) => Self::PermissionDenied,
            Some(404 | 410) => Self::Unavailable,
            Some(429) => Self::RateLimited {
                retry_after_ms: None,
            },
            _ => Self::Service { status },
        }
    }
}

#[derive(uniffi::Object)]
pub struct YtmClient {
    api: Arc<ytmapi::Api>,
    transfer_lock: tokio::sync::Mutex<()>,
    solver: jsc::Solver,
    lyrics: ytm_core::lyrics::Client,
    translate: ytm_core::translate::Client,
    ai: ytm_core::ai::Client,
    ai_lyrics: ytm_core::ai::lyrics::Explanations,
    ai_replay: ytm_core::ai::replay::Writer,
    ai_about: ytm_core::ai::about::Library,
    last_fm: ytm_core::lastfm::Client,
    listen_brainz: ytm_core::listenbrainz::Client,
    last_fm_sign_in_lock: tokio::sync::Mutex<()>,
    listen_brainz_sign_in_lock: tokio::sync::Mutex<()>,
    premium: std::sync::Mutex<(u64, Arc<tokio::sync::OnceCell<bool>>)>,
    range_supported: std::sync::Mutex<Arc<tokio::sync::OnceCell<bool>>>,
    proxy: Arc<Proxy>,
    _dirs: Dirs,
    web: Box<dyn WebChallenge>,
    secrets: Arc<Secrets>,
    challenges: Challenges,
    account_changes: tokio::sync::RwLock<()>,
    events: Box<dyn ClientEvents>,
    identity: Arc<()>,
    /// The country from the device's locale, for going back to it after a pick.
    device_gl: &'static str,
    /// Active music provider (0 = YouTube Music, 1 = Spotify).
    provider: std::sync::atomic::AtomicU8,
    /// Cached Spotify web-player client for the active Spotify profile.
    spotify: tokio::sync::Mutex<Option<CachedSpotify>>,
    /// Metadata for Spotify tracks (`sp:t:<id>`) to match them to YouTube Music streams on play.
    spotify_track_meta: std::sync::Mutex<HashMap<String, SpotifyTrackMeta>>,
    /// Resolved `sp:t:<id> -> ytmVideoId` persistent cache so playback, lyrics, and heatmap are instant.
    spotify_ytm_map: std::sync::Mutex<HashMap<String, SpotifyYtmCacheEntry>>,
    spotify_ytm_cache_path: std::path::PathBuf,
}

type SpotifyTrackMeta = (String, Vec<String>, Option<u32>);

const SPOTIFY_YTM_CACHE_FILE: &str = "spotify_ytm_cache.json";
const SPOTIFY_YTM_CACHE_MAX: usize = 2_000;

#[derive(Clone, Debug)]
pub(crate) struct SpotifyYtmCacheEntry {
    pub video_id: String,
    pub title: String,
    pub artist: String,
    pub duration: Option<u32>,
    pub ts: u64,
}

struct CachedSpotify {
    client: Arc<ytm_core::transfer::spotify::Client>,
    authenticated: bool,
    created_at: std::time::Instant,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum MusicProvider {
    YouTubeMusic,
    Spotify,
}

/// A country YouTube Music can answer for.
#[derive(Debug, uniffi::Record)]
pub struct Country {
    /// ISO code, as YouTube takes it ("IN").
    pub code: String,
    pub name: String,
}

/// A continuation belongs to the client and session that produced it.
#[derive(Debug, uniffi::Object)]
pub struct PlaylistCursor {
    owner: Arc<()>,
    epoch: u64,
    token: String,
    remaining: usize,
}

#[derive(uniffi::Record)]
pub struct PlaylistPage {
    pub collection: Collection,
    pub continuation: Option<Arc<PlaylistCursor>>,
}

#[derive(uniffi::Record)]
pub struct PlaylistEntriesPage {
    pub entries: Vec<PlaylistEntry>,
    pub continuation: Option<Arc<PlaylistCursor>>,
}

#[derive(Clone, Copy, Debug, uniffi::Enum)]
pub enum StreamQuality {
    Standard,
    High,
}

#[derive(Debug, uniffi::Enum)]
pub enum StreamSource {
    Progressive { url: String },
    Hls { manifest_url: String },
}

#[derive(Debug, uniffi::Record)]
pub struct StreamInfo {
    pub source: StreamSource,
    pub mime: Option<String>,
    pub itag: Option<u32>,
    pub loudness_db: Option<f32>,
    pub duration_ms: Option<u64>,
    pub expires_at_ms: Option<u64>,
    pub headers: HashMap<String, String>,
}

impl From<AudioSource> for StreamInfo {
    fn from(audio: AudioSource) -> Self {
        let (source, mime, itag, loudness_db, duration, user_agent) = match audio {
            AudioSource::Progressive { stream, user_agent } => {
                let mime = stream.mime.or_else(|| {
                    Some(
                        if stream.opus {
                            "audio/webm"
                        } else {
                            "audio/mp4"
                        }
                        .to_owned(),
                    )
                });
                (
                    StreamSource::Progressive { url: stream.url },
                    mime,
                    stream.itag,
                    stream.loudness_db,
                    stream.duration_ms,
                    user_agent,
                )
            }
            AudioSource::Hls(stream) => (
                StreamSource::Hls {
                    manifest_url: stream.manifest_url,
                },
                Some("application/vnd.apple.mpegurl".to_owned()),
                Some(stream.itag),
                stream.loudness_db,
                stream.duration_ms,
                innertube::UA,
            ),
            AudioSource::Feed(feed) => (
                StreamSource::Progressive { url: feed.url },
                None,
                None,
                None,
                feed.duration_ms,
                ytm_core::webmusic::UA,
            ),
        };
        let url = match &source {
            StreamSource::Progressive { url } => url,
            StreamSource::Hls { manifest_url } => manifest_url,
        };
        let expires_at_ms = reqwest::Url::parse(url).ok().and_then(|url| {
            let query_expiry = url
                .query_pairs()
                .find(|(key, _)| key == "expire")
                .and_then(|(_, value)| value.parse::<u64>().ok());
            // Manifest URLs also encode parameters as alternating path segments.
            let expiry = query_expiry.or_else(|| {
                let mut segments = url.path_segments()?;
                segments.find(|segment| *segment == "expire")?;
                segments.next()?.parse().ok()
            })?;
            expiry.checked_mul(1_000)
        });
        Self {
            source,
            mime,
            itag,
            loudness_db,
            duration_ms: (duration > 0).then_some(duration),
            expires_at_ms,
            headers: HashMap::from([("User-Agent".to_owned(), user_agent.to_owned())]),
        }
    }
}

#[uniffi::export]
impl YtmClient {
    #[uniffi::constructor]
    pub async fn open(
        config: ClientConfig,
        secrets: Box<dyn SecretStore>,
        web: Box<dyn WebChallenge>,
        events: Box<dyn ClientEvents>,
    ) -> Result<Arc<Self>, YtmError> {
        run(async move {
            let dirs = Dirs {
                data: config.data_dir.into(),
                cache: config.cache_dir.into(),
                downloads: config.downloads_dir.into(),
            };
            if [dirs.data(), dirs.cache(), dirs.downloads()]
                .iter()
                .any(|path| !path.is_absolute())
            {
                return Err(YtmError::InvalidArgument);
            }
            let proxy = Arc::new(Proxy::new(config.proxy_route)?);
            tokio::fs::create_dir_all(dirs.data())
                .await
                .map_err(|_| YtmError::Storage)?;
            tokio::fs::create_dir_all(dirs.cache())
                .await
                .map_err(|_| YtmError::Storage)?;
            let locale = config.locale.replace('_', "-");
            ytm_core::i18n::init(Some(&locale));
            let secrets = Arc::new(Secrets(secrets));
            let api = ytmapi::Api::new(dirs.data(), secrets.clone(), proxy.clone());
            let mut parts = locale.split('-');
            let language = parts.next().unwrap_or_default().to_ascii_lowercase();
            let region = parts
                .find(|part| part.len() == 2 && part.bytes().all(|b| b.is_ascii_alphabetic()))
                .map(str::to_ascii_uppercase);
            let hl = locale::language(&locale).map_or(language.as_str(), |entry| entry.0);
            let device_locale = locale::Locale::from_codes(Some(hl), region.as_deref());
            api.set_locale(device_locale);
            let solver = jsc::Solver::new(dirs.cache());
            let lyrics = ytm_core::lyrics::Client::without_challenge(api.http(), &dirs).with_disk_cache(dirs.cache());
            let translate = ytm_core::translate::Client::new(api.http(), dirs.cache());
            let spotify_ytm_cache_path = dirs.cache().join(SPOTIFY_YTM_CACHE_FILE);
            let spotify_ytm_map = load_spotify_ytm_cache(&spotify_ytm_cache_path);
            let client = Arc::new(Self {
                api: Arc::new(api),
                transfer_lock: Default::default(),
                ai_lyrics: ytm_core::ai::lyrics::Explanations::new(dirs.cache()),
                ai_replay: ytm_core::ai::replay::Writer::new(dirs.cache()),
                ai_about: ytm_core::ai::about::Library::new(dirs.cache()),
                solver,
                lyrics,
                translate,
                ai: ytm_core::ai::Client::new(proxy.apply(reqwest::Client::builder()), secrets.clone())
                    .map_err(|_| YtmError::Internal)?,
                last_fm: ytm_core::lastfm::Client::new(dirs.data(), secrets.clone()),
                listen_brainz: ytm_core::listenbrainz::Client::new(dirs.data(), secrets.clone()),
                last_fm_sign_in_lock: Default::default(),
                listen_brainz_sign_in_lock: Default::default(),
                premium: Default::default(),
                range_supported: Default::default(),
                proxy,
                _dirs: dirs,
                web,
                secrets,
                challenges: Default::default(),
                account_changes: Default::default(),
                events,
                identity: Arc::new(()),
                device_gl: device_locale.gl,
                provider: std::sync::atomic::AtomicU8::new(0),
                spotify: Default::default(),
                spotify_track_meta: Default::default(),
                spotify_ytm_map: std::sync::Mutex::new(spotify_ytm_map),
                spotify_ytm_cache_path,
            });
            client.warm_signed_in();
            Ok(client)
        })
        .await
    }

    pub fn set_provider(&self, provider: MusicProvider) {
        let code = match provider {
            MusicProvider::YouTubeMusic => 0,
            MusicProvider::Spotify => 1,
        };
        self.provider.store(code, std::sync::atomic::Ordering::Relaxed);
    }

    pub fn provider(&self) -> MusicProvider {
        if self.is_spotify() {
            MusicProvider::Spotify
        } else {
            MusicProvider::YouTubeMusic
        }
    }

    pub async fn home(self: Arc<Self>, chip_params: Option<String>) -> Result<HomePage, YtmError> {
        run(async move {
            if self.is_spotify() {
                let sp = self.spotify_client(false).await?;
                let gl = self.api.locale().gl;
                let page = sp.home(gl).await?;
                self.cache_spotify_shelves(&page.shelves);
                return Ok(page.into());
            }
            self.finish(
                ytm::home(&self.api, chip_params.as_deref(), self.auth())
                    .await
                    .map(Into::into),
            )
        })
        .await
    }

    pub async fn home_more(self: Arc<Self>, continuation: String) -> Result<HomePage, YtmError> {
        run(async move {
            require_text(&continuation)?;
            if self.is_spotify() {
                return Ok(HomePage { chips: Vec::new(), shelves: Vec::new(), continuation: None });
            }
            self.finish(
                ytm::home_more(&self.api, &continuation, self.auth())
                    .await
                    .map(Into::into),
            )
        })
        .await
    }

    pub async fn more_quick_picks(self: Arc<Self>, seed: String) -> Result<Vec<Track>, YtmError> {
        run(async move {
            require_text(&seed)?;
            let ytm_seed = self.resolve_ytm_video_id(&seed).await?;
            let auth = !self.is_spotify() && self.auth();
            self.finish(
                ytm::radio(&self.api, &ytm_seed, auth, 0)
                    .await
                    .map(convert),
            )
        })
        .await
    }

    pub async fn suggest(self: Arc<Self>, query: String) -> Result<Suggestions, YtmError> {
        run(async move {
            if self.is_spotify() {
                let q = query.trim().to_owned();
                if q.is_empty() {
                    return Ok(Suggestions { terms: Vec::new(), hits: Vec::new() });
                }
                if let Ok(sp) = self.spotify_client(false).await
                    && let Ok(page) = sp.search_all(&q, self.api.locale().gl).await
                {
                    let mut terms: Vec<Suggestion> = Vec::new();
                    let mut seen = std::collections::HashSet::new();
                    let mut push = |text: String| {
                        let key = text.to_lowercase();
                        if !text.trim().is_empty() && seen.insert(key) && terms.len() < 8 {
                            terms.push(Suggestion { text, forget: None });
                        }
                    };
                    for artist in page.artists.iter().take(3) {
                        push(artist.title.clone());
                    }
                    for track in page.tracks.iter().take(4) {
                        push(track.title.clone());
                    }
                    for album in page.albums.iter().take(2) {
                        push(album.title.clone());
                    }
                    let mut hits: Vec<Card> = Vec::new();
                    hits.extend(convert(page.artists.into_iter().take(2).collect::<Vec<_>>()));
                    hits.extend(convert(page.albums.into_iter().take(2).collect::<Vec<_>>()));
                    return Ok(Suggestions { terms, hits });
                }
            }
            let auth = !self.is_spotify() && self.auth();
            self.finish(ytm::suggestions(&self.api, &query, auth).await.map(
                |(terms, hits)| Suggestions {
                    terms: terms.into_iter().take(8).map(Into::into).collect(),
                    hits: convert(hits),
                },
            ))
        })
        .await
    }

    pub async fn search(
        self: Arc<Self>,
        query: String,
        scope: SearchScope,
    ) -> Result<SearchResults, YtmError> {
        run(async move {
            require_text(&query)?;
            if self.is_spotify() {
                let q = query.trim().to_owned();
                match scope {
                    SearchScope::Everywhere => {
                        let sp = self.spotify_client(false).await?;
                        let gl = self.api.locale().gl;
                        let page = sp.search_all(&q, gl).await?;
                        self.cache_spotify_tracks(&page.tracks);
                        return Ok(SearchResults {
                            query: q,
                            scope,
                            tracks: convert(page.tracks),
                            videos: Vec::new(),
                            albums: convert(page.albums),
                            artists: convert(page.artists),
                            playlists: convert(page.official_playlists),
                            community: convert(page.community_playlists),
                            podcasts: Vec::new(),
                            episodes: Vec::new(),
                            scoped_cards: Vec::new(),
                        });
                    }
                    SearchScope::Library => {
                        let sp = self.spotify_client(true).await?;
                        let (playlists, albums, artists) = sp.library_cards().await?;
                        let needle = q.to_lowercase();
                        let matched: Vec<_> = playlists
                            .into_iter()
                            .chain(albums)
                            .chain(artists)
                            .filter(|c| {
                                c.title.to_lowercase().contains(&needle)
                                    || c.subtitle.to_lowercase().contains(&needle)
                            })
                            .collect();
                        return Ok(SearchResults {
                            query: q,
                            scope,
                            tracks: Vec::new(),
                            videos: Vec::new(),
                            albums: Vec::new(),
                            artists: Vec::new(),
                            playlists: Vec::new(),
                            community: Vec::new(),
                            podcasts: Vec::new(),
                            episodes: Vec::new(),
                            scoped_cards: convert(matched),
                        });
                    }
                    SearchScope::Uploads => {
                        return Ok(SearchResults {
                            query: q,
                            scope,
                            tracks: Vec::new(),
                            videos: Vec::new(),
                            albums: Vec::new(),
                            artists: Vec::new(),
                            playlists: Vec::new(),
                            community: Vec::new(),
                            podcasts: Vec::new(),
                            episodes: Vec::new(),
                            scoped_cards: Vec::new(),
                        });
                    }
                }
            }
            self.finish(search(&self.api, query, scope, self.auth()).await)
        })
        .await
    }

    /// The soundtracks of the show or film `query` names (Search › Soundtracks).
    pub async fn soundtracks(self: Arc<Self>, query: String) -> Result<Soundtracks, YtmError> {
        run(async move {
            require_text(&query)?;
            let name = query.trim().to_owned();
            let found = self.finish(ytm::soundtracks(&self.api, &name, self.auth()).await)?;
            Ok(Soundtracks {
                query: name,
                albums: found.albums.into_iter().map(Into::into).collect(),
                playlists: found.playlists.into_iter().map(Into::into).collect(),
            })
        })
        .await
    }

    pub async fn album(self: Arc<Self>, id: String) -> Result<Collection, YtmError> {
        run(async move {
            require_text(&id)?;
            if id.starts_with(ytm_core::transfer::spotify::SPOTIFY_ALBUM_PREFIX) {
                let sp = self.spotify_client(false).await?;
                let col = sp.album_collection(&id).await?;
                self.cache_spotify_tracks(&col.tracks);
                return Ok(col.into());
            }
            self.finish(ytm::album(&self.api, &id).await.map(Into::into))
        })
        .await
    }

    pub async fn playlist(self: Arc<Self>, id: String) -> Result<PlaylistPage, YtmError> {
        run(async move {
            require_text(&id)?;
            if id.starts_with("sp:") || (self.is_spotify() && (id == "LM" || id == "VLLM")) {
                let sp_id = if id == "LM" || id == "VLLM" {
                    ytm_core::transfer::spotify::SPOTIFY_LIKED_ID.to_owned()
                } else {
                    id
                };
                let sp = self.spotify_client(sp_id == ytm_core::transfer::spotify::SPOTIFY_LIKED_ID).await?;
                let col = sp.playlist_collection(&sp_id).await?;
                self.cache_spotify_tracks(&col.tracks);
                return Ok(PlaylistPage {
                    collection: col.into(),
                    continuation: None,
                });
            }
            let _account = self.account_changes.read().await;
            let epoch = self.api.epoch();
            let (mut collection, token, limit) =
                self.finish(ytm::playlist_start(&self.api, &id, self.auth(), None).await)?;
            let continuation =
                self.cursor(token, limit.saturating_sub(collection.tracks.len()), epoch);
            let sorts = self.playlist_sorts(&mut collection, epoch);
            let mut collection: Collection = collection.into();
            collection.sorts = sorts;
            Ok(PlaylistPage {
                collection,
                continuation,
            })
        })
        .await
    }

    pub async fn playlist_more(
        self: Arc<Self>,
        cursor: Arc<PlaylistCursor>,
    ) -> Result<PlaylistEntriesPage, YtmError> {
        run(async move {
            let _account = self.account_changes.read().await;
            if !Arc::ptr_eq(&cursor.owner, &self.identity) || cursor.epoch != self.api.epoch() {
                return Err(YtmError::InvalidArgument);
            }
            let (mut tracks, set_ids, token) =
                self.finish(ytm::playlist_more(&self.api, &cursor.token, self.auth()).await)?;
            tracks.truncate(cursor.remaining);
            let remaining = cursor.remaining - tracks.len();
            let continuation = self.cursor(
                token.filter(|_| !tracks.is_empty()),
                remaining,
                cursor.epoch,
            );
            Ok(PlaylistEntriesPage {
                entries: records::entries(tracks, set_ids),
                continuation,
            })
        })
        .await
    }

    pub async fn artist(self: Arc<Self>, id: String) -> Result<ArtistPage, YtmError> {
        run(async move {
            require_text(&id)?;
            if id.starts_with(ytm_core::transfer::spotify::SPOTIFY_ARTIST_PREFIX) {
                let sp = self.spotify_client(false).await?;
                let gl = self.api.locale().gl;
                let page = sp.artist_page(&id, gl).await?;
                self.cache_spotify_tracks(&page.top);
                return Ok(page.into());
            }
            self.finish(
                ytm::artist(&self.api, &id, self.auth())
                    .await
                    .map(Into::into),
            )
        })
        .await
    }

    pub fn set_podcasts(&self, enabled: bool) {
        ytm::set_podcasts(enabled);
    }

    /// The countries YouTube Music answers for, by name in the app's language.
    pub fn countries(&self) -> Vec<Country> {
        let mut all: Vec<Country> = locale::COUNTRIES
            .iter()
            .map(|c| Country { code: c.0.to_owned(), name: ytm_core::i18n::country_name(c.0) })
            .collect();
        all.sort_by_key(|c| c.name.to_lowercase());
        all
    }

    /// The country home, charts and new releases are picked for, by code ("IN", "US").
    /// None goes back to the device's region. Pages already loaded keep their country.
    pub fn set_country(&self, code: Option<String>) {
        let current = self.api.locale();
        let gl = code.as_deref().and_then(locale::country).map(|c| c.0).unwrap_or(self.device_gl);
        self.api.set_locale(locale::Locale { hl: current.hl, gl });
    }

    /// The country now in use, by code.
    pub fn country(&self) -> String {
        self.api.locale().gl.to_owned()
    }

    /// Forget the range decision when the host reports a network change.
    pub fn network_changed(&self) {
        // Swap cells so a probe already in progress can't cache its old route's result.
        *self.range_supported.lock().unwrap() = Arc::default();
    }

    pub async fn resolve_stream(
        self: Arc<Self>,
        video_id: String,
        quality: StreamQuality,
    ) -> Result<StreamInfo, YtmError> {
        run(async move {
            require_video_id(&video_id)?;
            let _account = self.account_changes.read().await;
            let resolved_id = self.resolve_ytm_video_id(&video_id).await?;
            let player = self.player();
            self.finish(
                player
                    .resolve(&resolved_id, matches!(quality, StreamQuality::High))
                    .await
                    .map(Into::into),
            )
        })
        .await
    }

    pub async fn resolve_alternate_stream(
        self: Arc<Self>,
        video_id: String,
        rejected_hls: bool,
    ) -> Result<StreamInfo, YtmError> {
        run(async move {
            require_video_id(&video_id)?;
            let _account = self.account_changes.read().await;
            let resolved_id = self.resolve_ytm_video_id(&video_id).await?;
            self.finish(self.player().resolve_alternate(&resolved_id, rejected_hls, false).await.map(Into::into))
        }).await
    }
}

impl YtmClient {
    fn warm_signed_in(self: &Arc<Self>) {
        let epoch = self.api.epoch();
        if let Some(session) = self.api.account() {
            let client = self.clone();
            let premium = self.premium_status();
            tokio::spawn(async move {
                if client.api.epoch() == epoch {
                    stream_resolve::Player::new(&client.api, &client.solver, client.proxy.routed())
                        .with_premium_status(premium)
                        .warm_if_premium(&session, epoch)
                        .await;
                }
            });
        }
    }

    fn premium_status(&self) -> Arc<tokio::sync::OnceCell<bool>> {
        let mut premium = self.premium.lock().unwrap();
        let epoch = self.api.epoch();
        if premium.0 != epoch {
            *premium = (epoch, Arc::default());
        }
        premium.1.clone()
    }

    fn range_status(&self) -> Arc<tokio::sync::OnceCell<bool>> {
        self.range_supported.lock().unwrap().clone()
    }

    fn player(&self) -> stream_resolve::Player<'_> {
        stream_resolve::Player::new(&self.api, &self.solver, self.proxy.routed())
            .with_premium_status(self.premium_status())
            .with_range_status(self.range_status())
    }

    pub(crate) fn is_spotify(&self) -> bool {
        self.provider.load(std::sync::atomic::Ordering::Relaxed) == 1
    }

    pub(crate) async fn clear_spotify_client(&self) {
        *self.spotify.lock().await = None;
    }

    pub(crate) async fn spotify_client(
        &self,
        require_auth: bool,
    ) -> Result<Arc<ytm_core::transfer::spotify::Client>, YtmError> {
        let mut guard = self.spotify.lock().await;
        use ytm_core::platform::SecretStore as _;
        let cookie = self
            .secrets
            .get(ytm_core::transfer::SPOTIFY_SECRET)
            .and_then(|bytes| String::from_utf8(bytes).ok())
            .filter(|s| !s.trim().is_empty());
        let has_auth = cookie.is_some();
        if require_auth && !has_auth {
            return Err(YtmError::SignInRequired);
        }
        // Reuse the cached client while its auth mode matches and its 1h access token is fresh.
        if let Some(existing) = guard.as_ref()
            && existing.authenticated == has_auth
            && existing.created_at.elapsed() < std::time::Duration::from_secs(45 * 60)
        {
            return Ok(existing.client.clone());
        }
        let client = ytm_core::transfer::spotify::Client::connect(
            cookie.as_deref(),
            self._dirs.data(),
            self.proxy.as_ref(),
        )
        .await?;
        let arc = Arc::new(client);
        *guard = Some(CachedSpotify {
            client: arc.clone(),
            authenticated: has_auth,
            created_at: std::time::Instant::now(),
        });
        Ok(arc)
    }

    pub(crate) fn cache_spotify_tracks(&self, tracks: &[ytm_core::model::Track]) {
        let mut map = self.spotify_track_meta.lock().unwrap();
        for t in tracks {
            if t.id.starts_with(ytm_core::transfer::spotify::SPOTIFY_TRACK_PREFIX) {
                let artists = t.artists.iter().map(|a| a.name.clone()).collect();
                map.insert(t.id.clone(), (t.title.clone(), artists, t.duration));
            }
        }
    }

    pub(crate) fn cache_spotify_shelves(&self, shelves: &[ytm_core::model::Shelf]) {
        for s in shelves {
            if let ytm_core::model::ShelfKind::Songs { tracks, .. } = &s.kind {
                self.cache_spotify_tracks(tracks);
            }
        }
    }

    pub(crate) async fn resolve_ytm_video_id(&self, id: &str) -> Result<String, YtmError> {
        self.resolve_ytm_video_id_with_hint(id, None, &[], None).await
    }

    pub(crate) async fn resolve_ytm_video_id_with_hint(
        &self,
        id: &str,
        hint_title: Option<&str>,
        hint_artists: &[String],
        hint_duration: Option<u32>,
    ) -> Result<String, YtmError> {
        if !id.starts_with(ytm_core::transfer::spotify::SPOTIFY_TRACK_PREFIX) {
            return Ok(id.to_owned());
        }
        if let Some(cached) = self.spotify_ytm_map.lock().unwrap().get(id).cloned() {
            return Ok(cached.video_id);
        }
        let meta = self.spotify_track_meta.lock().unwrap().get(id).cloned();
        let (title, artists, duration) = match meta {
            Some(m) => m,
            None => {
                if let Some(t) = hint_title.map(str::trim).filter(|t| !t.is_empty()) {
                    (t.to_owned(), hint_artists.to_vec(), hint_duration)
                } else {
                    let from_pathfinder = match self.spotify_client(self.is_spotify()).await {
                        Ok(sp) => sp.track_metadata(id).await.ok(),
                        Err(_) => None,
                    };
                    match from_pathfinder {
                        Some(m) => m,
                        None => self.spotify_oembed_track_meta(id).await.ok_or(YtmError::Unavailable)?,
                    }
                }
            }
        };
        let query = if artists.is_empty() {
            title.clone()
        } else {
            format!("{title} {}", artists[0])
        };
        let candidates = ytm::search_songs(&self.api, &query, false).await?;
        let best = candidates
            .into_iter()
            .min_by_key(|c| score_ytm_candidate(&title, &artists, duration, c))
            .ok_or(YtmError::Unavailable)?;
        let now_ts = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map(|d| d.as_secs())
            .unwrap_or(0);
        let entry = SpotifyYtmCacheEntry {
            video_id: best.id.clone(),
            title,
            artist: artists.first().cloned().unwrap_or_default(),
            duration,
            ts: now_ts,
        };
        let snapshot = {
            let mut map = self.spotify_ytm_map.lock().unwrap();
            map.insert(id.to_owned(), entry);
            prune_spotify_ytm_cache(&mut map, SPOTIFY_YTM_CACHE_MAX);
            map.clone()
        };
        let path = self.spotify_ytm_cache_path.clone();
        tokio::task::spawn_blocking(move || save_spotify_ytm_cache(&path, &snapshot));
        Ok(best.id)
    }

    async fn spotify_oembed_track_meta(&self, raw_id: &str) -> Option<(String, Vec<String>, Option<u32>)> {
        let sp_id = raw_id.strip_prefix(ytm_core::transfer::spotify::SPOTIFY_TRACK_PREFIX)?;
        let url = format!(
            "https://open.spotify.com/oembed?url=https://open.spotify.com/track/{sp_id}"
        );
        let resp = self.api.http().get(url).send().await.ok()?;
        if !resp.status().is_success() {
            return None;
        }
        let body: serde_json::Value = resp.json().await.ok()?;
        let title = body["title"].as_str()?.trim();
        if title.is_empty() {
            return None;
        }
        let author = body["author_name"]
            .as_str()
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(str::to_owned);
        Some((title.to_owned(), author.into_iter().collect(), None))
    }

    fn auth(&self) -> bool {
        self.api.account().is_some()
    }

    fn finish<T>(&self, result: anyhow::Result<T>) -> Result<T, YtmError> {
        if self.api.take_signed_out() {
            self.events.on_event(ClientEvent::SessionRejected);
        }
        result.map_err(Into::into)
    }

    fn cursor(
        &self,
        token: Option<String>,
        remaining: usize,
        epoch: u64,
    ) -> Option<Arc<PlaylistCursor>> {
        token.filter(|_| remaining > 0).map(|token| {
            Arc::new(PlaylistCursor {
                owner: self.identity.clone(),
                epoch,
                token,
                remaining,
            })
        })
    }
}

fn require_video_id(id: &str) -> Result<(), YtmError> {
    if id.starts_with(ytm_core::transfer::spotify::SPOTIFY_TRACK_PREFIX) && id.len() > 5 {
        return Ok(());
    }
    if id.len() == 11
        && id
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_')
    {
        Ok(())
    } else {
        Err(YtmError::InvalidArgument)
    }
}

fn require_text(text: &str) -> Result<(), YtmError> {
    if text.trim().is_empty() {
        Err(YtmError::InvalidArgument)
    } else {
        Ok(())
    }
}

fn convert<T, U: From<T>>(values: Vec<T>) -> Vec<U> {
    values.into_iter().map(Into::into).collect()
}

async fn search(
    api: &ytmapi::Api,
    query: String,
    scope: SearchScope,
    auth: bool,
) -> anyhow::Result<SearchResults> {
    let mut results = SearchResults {
        query,
        scope,
        tracks: vec![],
        videos: vec![],
        albums: vec![],
        artists: vec![],
        playlists: vec![],
        community: vec![],
        podcasts: vec![],
        episodes: vec![],
        scoped_cards: vec![],
    };
    let q = results.query.as_str();
    match scope {
        SearchScope::Library | SearchScope::Uploads => {
            let scope = if matches!(scope, SearchScope::Library) {
                ytm::Scope::Library
            } else {
                ytm::Scope::Uploads
            };
            if !auth {
                return Err(ytmapi::NotSignedIn.into());
            }
            let scoped = ytm::search_in(api, q, scope).await?;
            results.tracks = convert(scoped.tracks);
            results.episodes = convert(scoped.episodes);
            results.scoped_cards = convert(scoped.cards);
        }
        SearchScope::Everywhere => {
            let podcasts = async {
                if !ytm::podcasts() {
                    return (vec![], vec![]);
                }
                let (shows, episodes) = tokio::join!(
                    ytm::search_cards(api, q, ytm::Filter::Podcasts, auth),
                    ytm::search_episodes(api, q, auth)
                );
                (
                    convert(shows.unwrap_or_default()),
                    convert(episodes.unwrap_or_default()),
                )
            };
            let (tracks, videos, albums, artists, playlists, community, (shows, episodes)) = tokio::join!(
                ytm::search_songs(api, q, auth),
                ytm::search_videos(api, q, auth),
                ytm::search_cards(api, q, ytm::Filter::Albums, auth),
                ytm::search_cards(api, q, ytm::Filter::Artists, auth),
                ytm::search_cards(api, q, ytm::Filter::Playlists, auth),
                ytm::search_cards(api, q, ytm::Filter::Community, auth),
                podcasts
            );
            results.tracks = convert(tracks?);
            results.videos = convert(videos.unwrap_or_default());
            results.albums = convert(albums.unwrap_or_default());
            results.artists = convert(artists.unwrap_or_default());
            results.playlists = convert(playlists.unwrap_or_default());
            results.community = community
                .unwrap_or_default()
                .into_iter()
                .filter(|card| matches!(card.target, ytm_core::model::Target::Playlist(_)))
                .map(Into::into)
                .collect();
            results.podcasts = shows;
            results.episodes = episodes;
        }
    }
    Ok(results)
}

fn load_spotify_ytm_cache(path: &std::path::Path) -> HashMap<String, SpotifyYtmCacheEntry> {
    let mut map = HashMap::new();
    let Ok(bytes) = std::fs::read(path) else {
        return map;
    };
    let Ok(serde_json::Value::Object(obj)) = serde_json::from_slice::<serde_json::Value>(&bytes) else {
        return map;
    };
    for (k, v) in obj {
        let Some(video_id) = v["video_id"].as_str().filter(|s| !s.is_empty()) else {
            continue;
        };
        map.insert(
            k,
            SpotifyYtmCacheEntry {
                video_id: video_id.to_owned(),
                title: v["title"].as_str().unwrap_or_default().to_owned(),
                artist: v["artist"].as_str().unwrap_or_default().to_owned(),
                duration: v["duration"].as_u64().map(|d| d as u32),
                ts: v["ts"].as_u64().unwrap_or(0),
            },
        );
    }
    map
}

fn save_spotify_ytm_cache(path: &std::path::Path, map: &HashMap<String, SpotifyYtmCacheEntry>) {
    let mut obj = serde_json::Map::with_capacity(map.len());
    for (k, v) in map {
        obj.insert(
            k.clone(),
            serde_json::json!({
                "video_id": v.video_id,
                "title": v.title,
                "artist": v.artist,
                "duration": v.duration,
                "ts": v.ts,
            }),
        );
    }
    if let Ok(bytes) = serde_json::to_vec(&serde_json::Value::Object(obj)) {
        let _ = std::fs::write(path, bytes);
    }
}

fn prune_spotify_ytm_cache(map: &mut HashMap<String, SpotifyYtmCacheEntry>, max_entries: usize) {
    if map.len() <= max_entries {
        return;
    }
    let mut keys_by_ts: Vec<(u64, String)> = map.iter().map(|(k, v)| (v.ts, k.clone())).collect();
    keys_by_ts.sort_by_key(|(ts, _)| *ts);
    let remove_count = map.len() - max_entries;
    for (_, key) in keys_by_ts.into_iter().take(remove_count) {
        map.remove(&key);
    }
}

const VERSION_TAGS: [&str; 9] = [
    "live",
    "remix",
    "cover",
    "sped up",
    "slowed",
    "karaoke",
    "instrumental",
    "nightcore",
    "acoustic",
];

fn normalize_match_text(text: &str) -> String {
    text.to_lowercase()
        .chars()
        .map(|c| if c.is_alphanumeric() { c } else { ' ' })
        .collect::<String>()
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
}

/// Lower score is better. Rewards normalized title overlap, primary artist match,
/// and duration within ±12s; strongly penalizes mismatched version tags (live, remix,
/// slowed, sped up, cover, karaoke, instrumental, nightcore, acoustic).
pub(crate) fn score_ytm_candidate(
    title: &str,
    artists: &[String],
    duration: Option<u32>,
    candidate: &ytm_core::model::Track,
) -> u32 {
    let want_title = normalize_match_text(title);
    let got_title = normalize_match_text(&candidate.title);
    let want_words: std::collections::HashSet<&str> = want_title.split_whitespace().collect();
    let got_words: std::collections::HashSet<&str> = got_title.split_whitespace().collect();
    let missing_words = want_words.iter().filter(|w| !got_words.contains(*w)).count() as u32;
    let title_penalty = if got_title == want_title {
        0
    } else {
        missing_words.saturating_mul(18).min(90)
    };

    let dur_penalty = match (duration, candidate.duration) {
        (Some(a), Some(b)) => {
            let diff = a.abs_diff(b);
            if diff <= 12 { diff } else { diff.saturating_mul(2) + 25 }
        }
        _ => 30,
    };

    let artist_line = normalize_match_text(&candidate.artist_line());
    let artist_penalty = if let Some(primary) = artists.first() {
        let p = normalize_match_text(primary);
        if !p.is_empty() && artist_line.contains(&p) { 0 } else { 40 }
    } else {
        0
    };

    let want_raw = title.to_lowercase();
    let got_raw = candidate.title.to_lowercase();
    let version_penalty: u32 = VERSION_TAGS
        .iter()
        .filter(|tag| got_raw.contains(*tag) && !want_raw.contains(*tag))
        .count() as u32
        * 120;

    title_penalty + dur_penalty + artist_penalty + version_penalty
}

#[cfg(test)]
mod tests;
