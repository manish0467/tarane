//! Sing to search: a short sung clip becomes words (Groq Whisper), and the words go to
//! the existing lyric search. Humming alone has no words and finds nothing.

use super::{Client, Error};
use crate::{
    lyric_search::{self, words},
    model::Track,
    ytmapi::Api,
};

/// The quietest peak that still counts as something sung: below it the clip is silence
/// and is not sent anywhere.
const AUDIBLE: i16 = 180;
const MAX_HITS: usize = 8;

pub struct Hit {
    pub track: Track,
    pub line: Option<String>,
}

pub enum Answer {
    Songs { transcript: String, hits: Vec<Hit> },
    NoSpeech,
}

pub async fn search(
    client: &Client,
    api: &Api,
    pcm: &[u8],
    sample_rate: u32,
    auth: bool,
) -> Result<Answer, Error> {
    if !audible(pcm) {
        return Ok(Answer::NoSpeech);
    }
    let transcript = client.transcribe(pcm, sample_rate).await?;
    let transcript = transcript.trim();
    if words(transcript).is_empty() {
        return Ok(Answer::NoSpeech);
    }
    let transcript: String = transcript.chars().take(500).collect();
    let hits = lyric_search::search(api, &transcript, auth)
        .await
        .map_err(|_| Error::Offline)?;
    Ok(Answer::Songs {
        transcript,
        hits: hits
            .into_iter()
            .take(MAX_HITS)
            .map(|hit| Hit {
                track: hit.track,
                line: hit.line,
            })
            .collect(),
    })
}

/// Whether any sample rises above the noise floor.
fn audible(pcm: &[u8]) -> bool {
    pcm.chunks_exact(2)
        .any(|sample| i16::from_le_bytes([sample[0], sample[1]]).unsigned_abs() >= AUDIBLE as u16)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn silence_is_recognised_before_anything_is_sent() {
        assert!(!audible(&vec![0; 32_000]));
        let mut quiet = vec![0u8; 32_000];
        quiet[0] = 100; // under the floor
        assert!(!audible(&quiet));
    }

    #[test]
    fn a_loud_sample_is_heard() {
        let mut loud = vec![0u8; 32_000];
        loud[0..2].copy_from_slice(&1_000i16.to_le_bytes());
        assert!(audible(&loud));
    }
}
