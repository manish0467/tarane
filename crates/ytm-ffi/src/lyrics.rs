use std::sync::Arc;

use ytm_core::{lyrics, ytm};

use crate::{YtmClient, YtmError, require_video_id, run};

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
}

#[derive(Debug, uniffi::Record)]
pub struct Lyrics {
    pub source: String,
    pub lines: Vec<LyricsLine>,
    pub plain_text: Option<String>,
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
                })
                .collect()
        } else {
            vec![]
        },
        plain_text: (!synced).then(|| lyrics::plain_words(chosen)),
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

#[uniffi::export]
impl YtmClient {
    pub async fn lyrics(self: Arc<Self>, video_id: String) -> Result<Option<Lyrics>, YtmError> {
        run(async move {
            require_video_id(&video_id)?;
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
            self.finish(
                self.lyrics
                    .fetch(&query, ytm::lyrics(&self.api, &video_id))
                    .await
                    .map(select),
            )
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
