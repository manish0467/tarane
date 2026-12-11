//! Groq's Whisper transcription of a short sung clip. The audio is sent only to Groq,
//! only when a Groq key is configured, and is never logged.

use reqwest::multipart::{Form, Part};

use super::{Client, Error, Provider, network_error, response_json};

pub const MODEL: &str = "whisper-large-v3-turbo";
/// A minute of 16-bit mono audio is the most that is accepted.
const MAX_BYTES: usize = 16_000 * 2 * 60;

impl Client {
    /// The words sung or spoken in 16-bit mono PCM, or an empty string when there are none.
    pub async fn transcribe(&self, pcm: &[u8], sample_rate: u32) -> Result<String, Error> {
        let key = self.key(Provider::Groq)?;
        let clip = wav(pcm, sample_rate).ok_or(Error::InvalidResponse)?;
        let part = Part::bytes(clip)
            .file_name("clip.wav")
            .mime_str("audio/wav")
            .map_err(|_| Error::InvalidResponse)?;
        let form = Form::new()
            .part("file", part)
            .text("model", MODEL)
            .text("response_format", "json");
        let response = self
            .http
            .post(format!("{}/audio/transcriptions", Provider::Groq.base()))
            .bearer_auth(key)
            .multipart(form)
            .send()
            .await
            .map_err(network_error)?;
        let value = response_json(response).await?;
        Ok(value["text"]
            .as_str()
            .unwrap_or_default()
            .trim()
            .to_owned())
    }
}

/// The clip as a 16-bit mono WAV file, or None when it isn't usable.
fn wav(pcm: &[u8], sample_rate: u32) -> Option<Vec<u8>> {
    if pcm.is_empty()
        || pcm.len() > MAX_BYTES
        || !pcm.len().is_multiple_of(2)
        || !(8_000..=48_000).contains(&sample_rate)
    {
        return None;
    }
    let data = u32::try_from(pcm.len()).ok()?;
    let mut out = Vec::with_capacity(44 + pcm.len());
    out.extend_from_slice(b"RIFF");
    out.extend_from_slice(&(36 + data).to_le_bytes());
    out.extend_from_slice(b"WAVEfmt ");
    out.extend_from_slice(&16u32.to_le_bytes());
    out.extend_from_slice(&1u16.to_le_bytes()); // PCM
    out.extend_from_slice(&1u16.to_le_bytes()); // mono
    out.extend_from_slice(&sample_rate.to_le_bytes());
    out.extend_from_slice(&(sample_rate * 2).to_le_bytes()); // bytes per second
    out.extend_from_slice(&2u16.to_le_bytes()); // bytes per sample frame
    out.extend_from_slice(&16u16.to_le_bytes()); // bits per sample
    out.extend_from_slice(b"data");
    out.extend_from_slice(&data.to_le_bytes());
    out.extend_from_slice(pcm);
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn wraps_pcm_in_a_playable_wav_header() {
        let clip = wav(&[1, 0, 255, 255], 16_000).unwrap();
        assert_eq!(&clip[..4], b"RIFF");
        assert_eq!(&clip[8..12], b"WAVE");
        assert_eq!(&clip[36..40], b"data");
        assert_eq!(clip.len(), 44 + 4);
        assert_eq!(u32::from_le_bytes(clip[24..28].try_into().unwrap()), 16_000);
        assert_eq!(u32::from_le_bytes(clip[40..44].try_into().unwrap()), 4);
    }

    #[test]
    fn refuses_empty_odd_or_oversized_clips() {
        assert!(wav(&[], 16_000).is_none());
        assert!(wav(&[1], 16_000).is_none());
        assert!(wav(&[1, 0], 0).is_none());
        assert!(wav(&vec![0; MAX_BYTES + 2], 16_000).is_none());
    }
}
