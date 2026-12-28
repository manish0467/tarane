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
        run(async move {
            self.ai.remove_key(provider.into()).await;
            Ok(())
        })
        .await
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
    match key.as_str() {
        "title" => ytm_core::i18n::text("ai-mix").to_owned(),
        "prompt" => ytm_core::i18n::text("ai-mix-prompt").to_owned(),
        "example" => ytm_core::i18n::text("ai-mix-example").to_owned(),
        "generate" => ytm_core::i18n::text("ai-mix-generate").to_owned(),
        "listening" => ytm_core::i18n::text("ai-mix-use-listening").to_owned(),
        "consent" => ytm_core::i18n::text("ai-mix-consent").to_owned(),
        "accept" => ytm_core::i18n::text("ai-mix-consent-accept").to_owned(),
        "decline" => ytm_core::i18n::text("ai-mix-consent-decline").to_owned(),
        "save" => ytm_core::i18n::text("ai-mix-save").to_owned(),
        "sign-in" => ytm_core::i18n::text("ai-mix-sign-in").to_owned(),
        "empty" => ytm_core::i18n::text("ai-mix-no-matches").to_owned(),
        "saved" => ytm_core::i18n::text("ai-mix-saved").to_owned(),
        "name" => ytm_core::i18n::text("ai-mix-name").to_owned(),
        "play" => ytm_core::i18n::text("ai-mix-play").to_owned(),
        _ => key,
    }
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
    match key.as_str() {
        "title" => ytm_core::i18n::text("ai-search").to_owned(),
        "prompt" => ytm_core::i18n::text("ai-search-prompt").to_owned(),
        "example" => ytm_core::i18n::text("ai-search-example").to_owned(),
        "generate" => ytm_core::i18n::text("ai-search-generate").to_owned(),
        "empty" => ytm_core::i18n::text("ai-search-no-matches").to_owned(),
        "play" => ytm_core::i18n::text("ai-search-play").to_owned(),
        "setting" => ytm_core::i18n::text("ai-search-setting").to_owned(),
        "disclosure" => ytm_core::i18n::text("ai-search-disclosure").to_owned(),
        _ => key,
    }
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
    match key.as_str() {
        "title" => ytm_core::i18n::text("ai-sing").to_owned(),
        "notice" => ytm_core::i18n::text("ai-sing-notice").to_owned(),
        "notice-accept" => ytm_core::i18n::text("ai-sing-notice-accept").to_owned(),
        "hint" => ytm_core::i18n::text("ai-sing-hint").to_owned(),
        "record" => ytm_core::i18n::text("ai-sing-record").to_owned(),
        "recording" => ytm_core::i18n::text("ai-sing-recording").to_owned(),
        "stop" => ytm_core::i18n::text("ai-sing-stop").to_owned(),
        "retry" => ytm_core::i18n::text("ai-sing-retry").to_owned(),
        "cancel" => ytm_core::i18n::text("ai-sing-cancel").to_owned(),
        "no-speech" => ytm_core::i18n::text("ai-sing-no-speech").to_owned(),
        "permission" => ytm_core::i18n::text("ai-sing-permission").to_owned(),
        "needs-groq" => ytm_core::i18n::text("ai-sing-needs-groq").to_owned(),
        "found" => ytm_core::i18n::text("ai-sing-found").to_owned(),
        "heard" => ytm_core::i18n::text("ai-sing-heard").to_owned(),
        "setting" => ytm_core::i18n::text("ai-sing-setting").to_owned(),
        "disclosure" => ytm_core::i18n::text("ai-sing-disclosure").to_owned(),
        _ => key,
    }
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
    match key.as_str() {
        "write" => ytm_core::i18n::text("ai-replay-write").to_owned(),
        "caption" => ytm_core::i18n::text("ai-replay-caption").to_owned(),
        "consent" => ytm_core::i18n::text("ai-replay-consent").to_owned(),
        "accept" => ytm_core::i18n::text("ai-replay-consent-accept").to_owned(),
        "decline" => ytm_core::i18n::text("ai-replay-consent-decline").to_owned(),
        "disclosure" => ytm_core::i18n::text("ai-replay-disclosure").to_owned(),
        "share" => ytm_core::i18n::text("ai-replay-share").to_owned(),
        _ => key,
    }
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
    match key.as_str() {
        "suggest" => ytm_core::i18n::text("ai-playlist-suggest").to_owned(),
        "name" => ytm_core::i18n::text("ai-playlist-name").to_owned(),
        "description" => ytm_core::i18n::text("ai-playlist-description").to_owned(),
        "preview" => ytm_core::i18n::text("ai-playlist-preview").to_owned(),
        "accept" => ytm_core::i18n::text("ai-playlist-accept").to_owned(),
        "disclosure" => ytm_core::i18n::text("ai-playlist-disclosure").to_owned(),
        _ => key,
    }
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
    match key.as_str() {
        "blend" => ytm_core::i18n::text("ai-jam-blend").to_owned(),
        "working" => ytm_core::i18n::text("ai-jam-working").to_owned(),
        "added" => ytm_core::i18n::text("ai-jam-added").to_owned(),
        "empty" => ytm_core::i18n::text("ai-jam-empty").to_owned(),
        "not-host" => ytm_core::i18n::text("ai-jam-not-host").to_owned(),
        "disclosure" => ytm_core::i18n::text("ai-jam-disclosure").to_owned(),
        _ => key,
    }
}

#[derive(uniffi::Record)]
pub struct AiAbout {
    /// Only what MusicBrainz metadata documents.
    pub facts: Vec<String>,
    /// What the lyrics suggest, clearly an interpretation.
    pub interpretation: Option<String>,
}

#[derive(uniffi::Enum)]
pub enum AiAboutResult {
    About { article: AiAbout },
    /// Nothing documented and no lyrics: there is nothing to show.
    NotEnough,
    Failed { status: AiStatus },
}

#[uniffi::export]
impl YtmClient {
    pub async fn ai_about_song(
        self: Arc<Self>,
        video_id: String,
        title: String,
        artist: String,
        album: Option<String>,
        year: Option<u16>,
    ) -> Result<AiAboutResult, YtmError> {
        run(async move {
            crate::require_video_id(&video_id)?;
            crate::require_text(&title)?;
            if artist.len() > 300 || album.as_ref().is_some_and(|album| album.len() > 300) {
                return Err(YtmError::InvalidArgument);
            }
            let language = ytm_core::i18n::current();
            let artist_hints: Vec<String> = artist
                .split(',')
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .map(str::to_owned)
                .collect();
            let resolved_id = self
                .resolve_ytm_video_id_with_hint(&video_id, Some(&title), &artist_hints, None)
                .await
                .unwrap_or_else(|_| video_id.clone());
            let song = ai::about::Song {
                video_id: &resolved_id,
                title: &title,
                artist: &artist,
                album: album.as_deref(),
                year,
                language: &language,
            };
            Ok(match self.ai_about.about(&self.ai, &self.api, song).await {
                Ok(ai::about::Answer::About(article)) => AiAboutResult::About {
                    article: AiAbout {
                        facts: article.facts,
                        interpretation: article.interpretation,
                    },
                },
                Ok(ai::about::Answer::NotEnough) => AiAboutResult::NotEnough,
                Err(error) => AiAboutResult::Failed {
                    status: error.into(),
                },
            })
        })
        .await
    }
}

#[uniffi::export]
pub fn ai_about_text(key: String) -> String {
    match key.as_str() {
        "title" => ytm_core::i18n::text("ai-about-title").to_owned(),
        "facts" => ytm_core::i18n::text("ai-about-facts").to_owned(),
        "interpretation" => ytm_core::i18n::text("ai-about-interpretation").to_owned(),
        "label" => ytm_core::i18n::text("ai-about-label").to_owned(),
        "not-enough" => ytm_core::i18n::text("ai-about-not-enough").to_owned(),
        "close" => ytm_core::i18n::text("ai-about-close").to_owned(),
        "menu" => ytm_core::i18n::text("ai-about-menu").to_owned(),
        _ => key,
    }
}

/// A song the DJ may introduce: id, title and artist only.
#[derive(uniffi::Record)]
pub struct AiDjSong {
    pub id: String,
    pub title: String,
    pub artist: String,
}

#[derive(uniffi::Record)]
pub struct AiDjIntro {
    pub track_id: String,
    pub text: String,
}

#[derive(uniffi::Enum)]
pub enum AiDjResult {
    Intros { intros: Vec<AiDjIntro> },
    Failed { status: AiStatus },
}

#[uniffi::export]
impl YtmClient {
    pub async fn ai_dj_intros(
        self: Arc<Self>,
        songs: Vec<AiDjSong>,
    ) -> Result<AiDjResult, YtmError> {
        run(async move {
            if songs.len() > 20 {
                return Err(YtmError::InvalidArgument);
            }
            let language = ytm_core::i18n::current();
            let wanted: Vec<_> = songs
                .iter()
                .map(|song| ai::dj::Song {
                    id: &song.id,
                    title: &song.title,
                    artist: &song.artist,
                })
                .collect();
            Ok(match ai::dj::intros(&self.ai, wanted, &language).await {
                Ok(intros) => AiDjResult::Intros {
                    intros: intros
                        .into_iter()
                        .map(|intro| AiDjIntro {
                            track_id: intro.track_id,
                            text: intro.text,
                        })
                        .collect(),
                },
                Err(error) => AiDjResult::Failed {
                    status: error.into(),
                },
            })
        })
        .await
    }
}

#[uniffi::export]
pub fn ai_dj_text(key: String) -> String {
    match key.as_str() {
        "setting" => ytm_core::i18n::text("ai-dj-setting").to_owned(),
        "disclosure" => ytm_core::i18n::text("ai-dj-disclosure").to_owned(),
        _ => key,
    }
}

#[derive(uniffi::Record)]
pub struct AiHelpAnswer {
    pub answer: String,
    /// Allowlisted destination ids the app may turn into buttons.
    pub actions: Vec<String>,
}

#[derive(uniffi::Enum)]
pub enum AiHelpResult {
    Answer { reply: AiHelpAnswer },
    Failed { status: AiStatus },
}

#[uniffi::export]
impl YtmClient {
    pub async fn ai_ask(self: Arc<Self>, question: String) -> Result<AiHelpResult, YtmError> {
        run(async move {
            let question = question.trim();
            if question.is_empty() || question.chars().count() > 500 {
                return Err(YtmError::InvalidArgument);
            }
            let language = ytm_core::i18n::current();
            Ok(match ai::help::ask(&self.ai, question, &language).await {
                Ok(reply) => AiHelpResult::Answer {
                    reply: AiHelpAnswer {
                        answer: reply.answer,
                        actions: reply.actions,
                    },
                },
                Err(error) => AiHelpResult::Failed {
                    status: error.into(),
                },
            })
        })
        .await
    }
}

#[uniffi::export]
pub fn ai_help_text(key: String) -> String {
    match key.as_str() {
        "title" => ytm_core::i18n::text("ai-help-title").to_owned(),
        "placeholder" => ytm_core::i18n::text("ai-help-placeholder").to_owned(),
        "send" => ytm_core::i18n::text("ai-help-send").to_owned(),
        "thinking" => ytm_core::i18n::text("ai-help-thinking").to_owned(),
        "no-key" => ytm_core::i18n::text("ai-help-no-key").to_owned(),
        "disclaimer" => ytm_core::i18n::text("ai-help-disclaimer").to_owned(),
        "open" => ytm_core::i18n::text("ai-help-open").to_owned(),
        "settings" => ytm_core::i18n::text("ai-help-settings").to_owned(),
        _ => key,
    }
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
    match key.as_str() {
        "setting" => ytm_core::i18n::text("ai-lyrics-setting").to_owned(),
        "line" => ytm_core::i18n::text("ai-lyrics-line").to_owned(),
        "song" => ytm_core::i18n::text("ai-lyrics-song").to_owned(),
        "disclosure" => ytm_core::i18n::text("ai-lyrics-disclosure").to_owned(),
        "loading" => ytm_core::i18n::text("ai-lyrics-loading").to_owned(),
        "label" => ytm_core::i18n::text("ai-lyrics-label").to_owned(),
        "close" => ytm_core::i18n::text("ai-lyrics-close").to_owned(),
        _ => key,
    }
}
