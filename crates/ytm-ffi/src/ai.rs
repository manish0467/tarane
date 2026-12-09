use std::sync::Arc;

use ytm_core::ai;

use crate::{YtmClient, YtmError, run};

#[derive(Clone, Copy, uniffi::Enum)]
pub enum AiProvider {
    Gemini,
    Groq,
    OpenRouter,
}

impl From<AiProvider> for ai::Provider {
    fn from(provider: AiProvider) -> Self {
        match provider {
            AiProvider::Gemini => Self::Gemini,
            AiProvider::Groq => Self::Groq,
            AiProvider::OpenRouter => Self::OpenRouter,
        }
    }
}

#[derive(uniffi::Enum)]
pub enum AiStatus {
    Ready,
    NoKey,
    InvalidKey,
    Storage,
    Offline,
    Busy,
    Limited { retry_after_seconds: Option<u64> },
    Refused,
    InvalidResponse,
    NoModel,
    Http { status: u16 },
}

impl From<ai::Error> for AiStatus {
    fn from(error: ai::Error) -> Self {
        match error {
            ai::Error::NoKey => Self::NoKey,
            ai::Error::InvalidKey => Self::InvalidKey,
            ai::Error::Storage => Self::Storage,
            ai::Error::Offline => Self::Offline,
            ai::Error::Busy => Self::Busy,
            ai::Error::Limited {
                retry_after_seconds,
            } => Self::Limited {
                retry_after_seconds,
            },
            ai::Error::Refused => Self::Refused,
            ai::Error::NoModel => Self::NoModel,
            ai::Error::Http { status } => Self::Http { status },
            ai::Error::InvalidResponse => Self::InvalidResponse,
        }
    }
}

#[uniffi::export]
impl YtmClient {
    pub async fn ai_configured(self: Arc<Self>, provider: AiProvider) -> Result<bool, YtmError> {
        run(async move { Ok(self.ai.configured(provider.into())) }).await
    }

    pub async fn ai_save_key(
        self: Arc<Self>,
        provider: AiProvider,
        key: String,
    ) -> Result<AiStatus, YtmError> {
        run(async move {
            Ok(self
                .ai
                .save_key(provider.into(), &key)
                .await
                .map_or_else(Into::into, |()| AiStatus::Ready))
        })
        .await
    }

    pub async fn ai_remove_key(self: Arc<Self>, provider: AiProvider) -> Result<(), YtmError> {
        run(async move { Ok(self.ai.remove_key(provider.into()).await) }).await
    }

    pub async fn ai_test(self: Arc<Self>, provider: AiProvider) -> Result<AiStatus, YtmError> {
        run(async move {
            Ok(self
                .ai
                .test(provider.into())
                .await
                .map_or_else(Into::into, |()| AiStatus::Ready))
        })
        .await
    }
}

#[derive(uniffi::Enum)]
pub enum AiMixResult {
    Songs { tracks: Vec<crate::Track> },
    Failed { status: AiStatus },
}

#[uniffi::export]
impl YtmClient {
    pub async fn ai_make_mix(
        self: Arc<Self>,
        prompt: String,
        artists: Vec<String>,
        hide_explicit: bool,
    ) -> Result<AiMixResult, YtmError> {
        run(async move {
            let prompt = prompt.trim();
            if prompt.is_empty() || prompt.chars().count() > 500 {
                return Err(YtmError::InvalidArgument);
            }
            let artists = artists
                .into_iter()
                .take(15)
                .filter(|artist| artist.len() <= 300)
                .collect();
            Ok(
                match ai::mix::build(&self.ai, &self.api, prompt, artists, hide_explicit).await {
                    Ok(tracks) => AiMixResult::Songs {
                        tracks: tracks.into_iter().map(Into::into).collect(),
                    },
                    Err(error) => AiMixResult::Failed {
                        status: error.into(),
                    },
                },
            )
        })
        .await
    }
}

#[uniffi::export]
pub fn ai_mix_text(key: String) -> String {
    let id = match key.as_str() {
        "title" => "ai-mix",
        "prompt" => "ai-mix-prompt",
        "example" => "ai-mix-example",
        "generate" => "ai-mix-generate",
        "listening" => "ai-mix-use-listening",
        "consent" => "ai-mix-consent",
        "accept" => "ai-mix-consent-accept",
        "decline" => "ai-mix-consent-decline",
        "save" => "ai-mix-save",
        "sign-in" => "ai-mix-sign-in",
        "empty" => "ai-mix-no-matches",
        "saved" => "ai-mix-saved",
        "name" => "ai-mix-name",
        "play" => "ai-mix-play",
        _ => return key,
    };
    ytm_core::i18n::text(id).to_owned()
}

#[uniffi::export]
impl YtmClient {
    pub async fn ai_radio_candidates(
        self: Arc<Self>,
        seeds: Vec<String>,
        excluded: Vec<String>,
    ) -> Result<Vec<crate::Track>, YtmError> {
        run(async move {
            let seeds: Vec<_> = seeds.into_iter().take(3).collect();
            if seeds.is_empty() {
                return Err(YtmError::InvalidArgument);
            }
            for seed in &seeds {
                crate::require_text(seed)?;
            }
            self.finish(
                ai::steer::candidates(&self.api, seeds, excluded, self.auth())
                    .await
                    .map(crate::convert),
            )
        })
        .await
    }

    pub async fn ai_steer(
        self: Arc<Self>,
        candidates: Vec<crate::Track>,
        request: String,
        limit: u8,
    ) -> Result<AiMixResult, YtmError> {
        run(async move {
            let request = request.trim();
            if request.is_empty() || request.chars().count() > 500 || limit == 0 {
                return Err(YtmError::InvalidArgument);
            }
            Ok(
                match ai::steer::pick(
                    &self.ai,
                    candidates.into_iter().map(Into::into).collect(),
                    request,
                    limit.into(),
                )
                .await
                {
                    Ok(tracks) => AiMixResult::Songs {
                        tracks: tracks.into_iter().map(Into::into).collect(),
                    },
                    Err(error) => AiMixResult::Failed {
                        status: error.into(),
                    },
                },
            )
        })
        .await
    }
}

#[derive(uniffi::Record)]
pub struct AiSong {
    pub track: crate::Track,
    pub reason: String,
}

#[derive(uniffi::Enum)]
pub enum AiSongSearch {
    Songs { songs: Vec<AiSong> },
    Failed { status: AiStatus },
}

#[uniffi::export]
impl YtmClient {
    pub async fn ai_search_words(
        self: Arc<Self>,
        query: String,
        hide_explicit: bool,
    ) -> Result<AiSongSearch, YtmError> {
        run(async move {
            let query = query.trim();
            if query.is_empty() || query.chars().count() > 500 {
                return Err(YtmError::InvalidArgument);
            }
            let language = ytm_core::i18n::current();
            Ok(
                match ai::search::search(&self.ai, &self.api, query, &language, hide_explicit).await {
                    Ok(picks) => AiSongSearch::Songs {
                        songs: picks
                            .into_iter()
                            .map(|pick| AiSong {
                                track: pick.track.into(),
                                reason: pick.reason,
                            })
                            .collect(),
                    },
                    Err(error) => AiSongSearch::Failed {
                        status: error.into(),
                    },
                },
            )
        })
        .await
    }
}

#[uniffi::export]
pub fn ai_search_text(key: String) -> String {
    let id = match key.as_str() {
        "title" => "ai-search",
        "prompt" => "ai-search-prompt",
        "example" => "ai-search-example",
        "generate" => "ai-search-generate",
        "empty" => "ai-search-no-matches",
        "play" => "ai-search-play",
        "setting" => "ai-search-setting",
        "disclosure" => "ai-search-disclosure",
        _ => return key,
    };
    ytm_core::i18n::text(id).to_owned()
}

#[derive(uniffi::Record)]
pub struct AiSingHit {
    pub track: crate::Track,
    /// The lyric line the words were found in, when the lyrics were checked.
    pub line: Option<String>,
}

#[derive(uniffi::Enum)]
pub enum AiSingResult {
    Songs { transcript: String, hits: Vec<AiSingHit> },
    /// Nothing was sung: silence, or no words came out.
    NoSpeech,
    Failed { status: AiStatus },
}

#[uniffi::export]
impl YtmClient {
    /// Transcribes a short clip of 16-bit mono PCM and looks the words up in song lyrics.
    pub async fn ai_sing_search(
        self: Arc<Self>,
        pcm: Vec<u8>,
        sample_rate: u32,
    ) -> Result<AiSingResult, YtmError> {
        run(async move {
            if pcm.len() > 2_000_000 || !(8_000..=48_000).contains(&sample_rate) {
                return Err(YtmError::InvalidArgument);
            }
            Ok(
                match ai::sing::search(&self.ai, &self.api, &pcm, sample_rate, self.auth()).await {
                    Ok(ai::sing::Answer::Songs { transcript, hits }) => AiSingResult::Songs {
                        transcript,
                        hits: hits
                            .into_iter()
                            .map(|hit| AiSingHit {
                                track: hit.track.into(),
                                line: hit.line,
                            })
                            .collect(),
                    },
                    Ok(ai::sing::Answer::NoSpeech) => AiSingResult::NoSpeech,
                    Err(error) => AiSingResult::Failed {
                        status: error.into(),
                    },
                },
            )
        })
        .await
    }
}

#[uniffi::export]
pub fn ai_sing_text(key: String) -> String {
    let id = match key.as_str() {
        "title" => "ai-sing",
        "notice" => "ai-sing-notice",
        "notice-accept" => "ai-sing-notice-accept",
        "hint" => "ai-sing-hint",
        "record" => "ai-sing-record",
        "recording" => "ai-sing-recording",
        "stop" => "ai-sing-stop",
        "retry" => "ai-sing-retry",
        "cancel" => "ai-sing-cancel",
        "no-speech" => "ai-sing-no-speech",
        "permission" => "ai-sing-permission",
        "needs-groq" => "ai-sing-needs-groq",
        "found" => "ai-sing-found",
        "heard" => "ai-sing-heard",
        "setting" => "ai-sing-setting",
        "disclosure" => "ai-sing-disclosure",
        _ => return key,
    };
    ytm_core::i18n::text(id).to_owned()
}

/// Replay's aggregate for one month: counts and top artist names, never the play log.
#[derive(uniffi::Record)]
pub struct AiReplayTotals {
    pub month: String,
    pub minutes: u64,
    pub plays: u32,
    pub songs: u32,
    pub artists: u32,
    pub top_artists: Vec<String>,
}

#[derive(uniffi::Enum)]
pub enum AiReplayKind {
    Month,
    Caption,
}

#[derive(uniffi::Enum)]
pub enum AiTextResult {
    Text { text: String },
    Failed { status: AiStatus },
}

#[uniffi::export]
impl YtmClient {
    pub async fn ai_replay_write(
        self: Arc<Self>,
        totals: AiReplayTotals,
        kind: AiReplayKind,
    ) -> Result<AiTextResult, YtmError> {
        run(async move {
            if totals.month.chars().count() > 40
                || totals.top_artists.len() > 50
                || totals.top_artists.iter().any(|artist| artist.len() > 300)
            {
                return Err(YtmError::InvalidArgument);
            }
            let language = ytm_core::i18n::current();
            let AiReplayTotals {
                month,
                minutes,
                plays,
                songs,
                artists,
                top_artists,
            } = totals;
            let totals = ai::replay::Totals {
                month: &month,
                minutes,
                plays,
                songs,
                artists,
                top_artists: &top_artists,
                language: &language,
            };
            let kind = match kind {
                AiReplayKind::Month => ai::replay::Kind::Month,
                AiReplayKind::Caption => ai::replay::Kind::Caption,
            };
            Ok(match self.ai_replay.write(&self.ai, totals, kind).await {
                Ok(text) => AiTextResult::Text { text },
                Err(error) => AiTextResult::Failed {
                    status: error.into(),
                },
            })
        })
        .await
    }
}

#[uniffi::export]
pub fn ai_replay_text(key: String) -> String {
    let id = match key.as_str() {
        "write" => "ai-replay-write",
        "caption" => "ai-replay-caption",
        "consent" => "ai-replay-consent",
        "accept" => "ai-replay-consent-accept",
        "decline" => "ai-replay-consent-decline",
        "disclosure" => "ai-replay-disclosure",
        "share" => "ai-replay-share",
        _ => return key,
    };
    ytm_core::i18n::text(id).to_owned()
}

#[derive(uniffi::Enum)]
pub enum AiPlaylistIdea {
    Idea { name: String, description: String },
    Failed { status: AiStatus },
}

#[uniffi::export]
impl YtmClient {
    pub async fn ai_playlist_idea(
        self: Arc<Self>,
        name: String,
        description: String,
        tracks: Vec<String>,
    ) -> Result<AiPlaylistIdea, YtmError> {
        run(async move {
            if name.chars().count() > 200
                || description.chars().count() > 500
                || tracks.len() > 500
            {
                return Err(YtmError::InvalidArgument);
            }
            let language = ytm_core::i18n::current();
            Ok(
                match ai::playlist::suggest(&self.ai, &name, &description, tracks, &language).await {
                    Ok(idea) => AiPlaylistIdea::Idea {
                        name: idea.name,
                        description: idea.description,
                    },
                    Err(error) => AiPlaylistIdea::Failed {
                        status: error.into(),
                    },
                },
            )
        })
        .await
    }
}

#[uniffi::export]
pub fn ai_playlist_text(key: String) -> String {
    let id = match key.as_str() {
        "suggest" => "ai-playlist-suggest",
        "name" => "ai-playlist-name",
        "description" => "ai-playlist-description",
        "preview" => "ai-playlist-preview",
        "accept" => "ai-playlist-accept",
        "disclosure" => "ai-playlist-disclosure",
        _ => return key,
    };
    ytm_core::i18n::text(id).to_owned()
}

/// One Jam member's additions, grouped on the phone under an anonymous label.
#[derive(uniffi::Record)]
pub struct JamContribution {
    pub label: String,
    pub songs: Vec<String>,
}

#[uniffi::export]
impl YtmClient {
    pub async fn ai_jam_blend(
        self: Arc<Self>,
        candidates: Vec<crate::Track>,
        contributions: Vec<JamContribution>,
        limit: u8,
    ) -> Result<AiMixResult, YtmError> {
        run(async move {
            if limit == 0 || contributions.len() > 50 {
                return Err(YtmError::InvalidArgument);
            }
            let contributions = contributions
                .into_iter()
                .map(|contribution| ai::jam::Contribution {
                    label: contribution.label,
                    songs: contribution.songs,
                })
                .collect();
            Ok(
                match ai::jam::blend(
                    &self.ai,
                    candidates.into_iter().map(Into::into).collect(),
                    contributions,
                    limit.into(),
                )
                .await
                {
                    Ok(tracks) => AiMixResult::Songs {
                        tracks: tracks.into_iter().map(Into::into).collect(),
                    },
                    Err(error) => AiMixResult::Failed {
                        status: error.into(),
                    },
                },
            )
        })
        .await
    }
}

#[uniffi::export]
pub fn ai_jam_text(key: String) -> String {
    let id = match key.as_str() {
        "blend" => "ai-jam-blend",
        "working" => "ai-jam-working",
        "added" => "ai-jam-added",
        "empty" => "ai-jam-empty",
        "not-host" => "ai-jam-not-host",
        "disclosure" => "ai-jam-disclosure",
        _ => return key,
    };
    ytm_core::i18n::text(id).to_owned()
}

#[derive(uniffi::Enum)]
pub enum AiExplanation {
    Text { text: String },
    Failed { status: AiStatus },
}

#[uniffi::export]
impl YtmClient {
    pub async fn ai_explain_lyrics(
        self: Arc<Self>,
        video_id: String,
        song: String,
        lines: Vec<String>,
        line: Option<u32>,
    ) -> Result<AiExplanation, YtmError> {
        run(async move {
            crate::require_video_id(&video_id)?;
            if lines.is_empty()
                || lines.len() > 2_000
                || lines.iter().map(String::len).sum::<usize>() > 128_000
            {
                return Err(YtmError::InvalidArgument);
            }
            let language = ytm_core::i18n::current();
            let question = ai::lyrics::Question {
                video_id: &video_id,
                song: &song,
                lines: &lines,
                line: line.map(|line| line as usize),
                language: &language,
            };
            Ok(match self.ai_lyrics.explain(&self.ai, question).await {
                Ok(text) => AiExplanation::Text { text },
                Err(error) => AiExplanation::Failed {
                    status: error.into(),
                },
            })
        })
        .await
    }
}

#[uniffi::export]
pub fn ai_lyrics_text(key: String) -> String {
    let id = match key.as_str() {
        "setting" => "ai-lyrics-setting",
        "line" => "ai-lyrics-line",
        "song" => "ai-lyrics-song",
        "disclosure" => "ai-lyrics-disclosure",
        "loading" => "ai-lyrics-loading",
        "label" => "ai-lyrics-label",
        "close" => "ai-lyrics-close",
        _ => return key,
    };
    ytm_core::i18n::text(id).to_owned()
}
