use std::sync::Arc;

use ytm_core::{lyrics, ytm};

use crate::{Track, YtmClient, YtmError, require_text, require_video_id, run};

/// A word or syllable of a line, timed: the line fills in as each is sung (karaoke).
#[derive(Debug, uniffi::Record)]
pub struct LyricsPart {
    pub text: String,
    pub start_ms: u32,
    pub end_ms: u32,
}

#[derive(Debug, uniffi::Record)]
pub struct LyricsLine {
    pub text: String,
    pub start_ms: u32,
    pub end_ms: Option<u32>,
    /// The line's own words with their timing, in order; empty when only the line is timed.
    /// Background vocals are left out.
    pub parts: Vec<LyricsPart>,
    /// The line in Latin letters, when the lyrics came with it (Apple-style TTML).
    pub romanized: Option<String>,
    /// Translations the lyrics came with, by language.
    pub translations: Vec<LyricsTranslation>,
}

#[derive(Debug, uniffi::Record)]
pub struct LyricsTranslation {
    /// A BCP 47 tag such as `en` or `pt-BR`.
    pub language: String,
    pub text: String,
}

/// Romanization and translation fetched for lyrics, index-aligned with the lines asked about.
/// A line that needs neither (already in Latin letters, already in the language) has `None`.
#[derive(Debug, uniffi::Record)]
pub struct LyricsExtras {
    pub romanized: Vec<Option<String>>,
    pub translated: Vec<Option<String>>,
}

#[derive(Debug, uniffi::Record)]
pub struct Lyrics {
    pub source: String,
    pub lines: Vec<LyricsLine>,
    pub plain_text: Option<String>,
    /// The language the source says the lyrics are in.
    pub language: Option<String>,
}

fn select(set: lyrics::LyricsSet) -> Option<Lyrics> {
    let chosen = set
        .sources
        .iter()
        .filter(|source| lyrics::usable(source))
        .min_by_key(|source| source.sync == lyrics::Sync::None)?;
    let synced = chosen.sync != lyrics::Sync::None;
    Some(Lyrics {
        source: chosen.provider.name().to_owned(),
        lines: if synced {
            chosen
                .lines
                .iter()
                .filter(|line| !line.instrumental && !line.text.trim().is_empty())
                .map(|line| LyricsLine {
                    text: line.text.clone(),
                    start_ms: line.start.max(0) as u32,
                    end_ms: (line.dur > 0).then(|| line.end().max(0) as u32),
                    parts: if chosen.sync == lyrics::Sync::Word { parts(line) } else { vec![] },
                    romanized: line.romanization.clone().filter(|r| !r.trim().is_empty()),
                    translations: line
                        .translations
                        .iter()
                        .filter(|(_, text)| !text.trim().is_empty())
                        .map(|(language, text)| LyricsTranslation { language: language.clone(), text: text.clone() })
                        .collect(),
                })
                .collect()
        } else {
            vec![]
        },
        plain_text: (!synced).then(|| lyrics::plain_words(chosen)),
        language: chosen.language.clone().filter(|l| !l.trim().is_empty()),
    })
}

/// The sung words of a line, timed, for the karaoke fill.
fn parts(line: &lyrics::Line) -> Vec<LyricsPart> {
    line.parts
        .iter()
        .filter(|p| !p.bg && !p.text.trim().is_empty())
        .map(|p| LyricsPart {
            text: p.text.clone(),
            start_ms: p.start.max(0) as u32,
            end_ms: (p.start + p.dur.max(0)).max(0) as u32,
        })
        .collect()
}

/// A song found by a line of its lyrics (Search › By lyrics), with the passage that matched
/// when its lyrics were checked and hold it.
#[derive(Debug, uniffi::Record)]
pub struct LyricsHit {
    pub track: Track,
    pub line: Option<String>,
}

#[uniffi::export]
impl YtmClient {
    /// Songs whose lyrics hold `query`, a line remembered (it needn't be exact): those
    /// whose lyrics were checked and hold it first, with the line, then other likely songs.
    pub async fn search_lyrics(self: Arc<Self>, query: String) -> Result<Vec<LyricsHit>, YtmError> {
        run(async move {
            require_text(&query)?;
            let hits = self.finish(ytm_core::lyric_search::search(&self.api, query.trim(), self.auth()).await)?;
            Ok(hits.into_iter().map(|h| LyricsHit { track: h.track.into(), line: h.line }).collect())
        })
        .await
    }
}

#[uniffi::export]
impl YtmClient {
    pub async fn lyrics(self: Arc<Self>, video_id: String) -> Result<Option<Lyrics>, YtmError> {
        run(async move {
            require_video_id(&video_id)?;
            // Check disk cache under the original ID first (enables 100% offline lyrics for sp:t: tracks too).
            if let Some(cached) = self.lyrics.cached(&video_id) {
                return Ok(select(cached));
            }
            let raw_id = video_id.clone();
            let video_id = self.resolve_ytm_video_id(&video_id).await?;
            if let Some(cached) = self.lyrics.cached(&video_id) {
                return Ok(select(cached));
            }
            let track = ytm::song(&self.api, &video_id, false)
                .await
                .ok()
                .flatten()
                .unwrap_or_default();
            let artist = track.artist_line();
            let (bare_song, main_artist) = ytm::lyrics_names(&track);
            let query = lyrics::Query {
                video_id: &video_id,
                song: &track.title,
                artist: &artist,
                album: track.album.as_ref().map(|album| album.name.as_str()),
                duration: track.duration,
                bare_song: &bare_song,
                main_artist: &main_artist,
            };
            let result = self.finish(
                self.lyrics
                    .fetch(&query, ytm::lyrics(&self.api, &video_id))
                    .await,
            )?;
            if raw_id != video_id {
                self.lyrics.save_cached(&raw_id, &result);
            }
            Ok(select(result))
        })
        .await
    }
}

#[uniffi::export]
impl YtmClient {
    /// Romanization (for lines not in Latin letters) and a translation into `target` (a
    /// language code such as `en`) for `lines` of a song's lyrics from `source`. `language`
    /// is what the lyrics say they're in. Answers are kept on the phone per song, source
    /// and target, so a song asked about again doesn't go to the network. `None` when there's
    /// nothing to fetch or the services couldn't be reached.
    pub async fn lyrics_extras(
        self: Arc<Self>,
        video_id: String,
        source: String,
        lines: Vec<String>,
        language: Option<String>,
        target: String,
    ) -> Result<Option<LyricsExtras>, YtmError> {
        run(async move {
            require_video_id(&video_id)?;
            let target = target.trim();
            if target.is_empty() || target.len() > 16 || lines.len() > 2_000 {
                return Err(YtmError::InvalidArgument);
            }
            let key = format!("{video_id}_{source}");
            let extras = self.translate.extras(&key, &lines, language.as_deref(), target).await;
            Ok(extras.map(|e| LyricsExtras { romanized: e.roman, translated: e.trans }))
        })
        .await
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn recorded_unison_has_source_and_timing() {
        let sources = lyrics::recorded_unison(
            include_str!("../../ytm-core/src/testdata/unison-hey-boyyy.json"),
            "Xk_vH2uOb2c",
            180_000,
        );
        let words = select(lyrics::LyricsSet { sources }).unwrap();
        assert_eq!(words.source, lyrics::Provider::UnisonRich.name());
        assert!(words.plain_text.is_none());
        assert!(
            words
                .lines
                .iter()
                .any(|line| line.end_ms.is_some_and(|end| end > line.start_ms))
        );
    }

    #[test]
    fn word_synced_lyrics_carry_their_words_in_order() {
        let sources = lyrics::recorded_unison(
            include_str!("../../ytm-core/src/testdata/unison-hey-boyyy.json"),
            "Xk_vH2uOb2c",
            180_000,
        );
        let words = select(lyrics::LyricsSet { sources }).unwrap();
        let line = words.lines.iter().find(|l| l.parts.len() > 1).expect("a line timed word by word");
        assert!(line.parts.windows(2).all(|w| w[0].start_ms <= w[1].start_ms));
        assert!(line.parts.iter().all(|p| p.end_ms >= p.start_ms && !p.text.trim().is_empty()));
        // Every sung word is in the line's text.
        assert!(line.parts.iter().all(|p| line.text.contains(p.text.trim())));
    }
}
