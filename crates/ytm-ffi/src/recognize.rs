use std::sync::Arc;
use std::time::Instant;

use ytm_core::recognize::{
    Problem, shazam,
    signature::{SAMPLE_RATE, Signature},
};

use crate::{Track, YtmClient, YtmError, run};

#[derive(uniffi::Record)]
pub struct Recognition {
    pub title: String,
    pub artist: String,
    pub song: Option<Track>,
}

#[uniffi::export]
impl YtmClient {
    pub async fn recognize(
        self: Arc<Self>,
        sample_rate: u32,
        samples: Vec<i16>,
    ) -> Result<Option<Recognition>, YtmError> {
        run(async move {
            if !(SAMPLE_RATE..=192_000).contains(&sample_rate)
                || !(sample_rate as usize * 2..=sample_rate as usize * 12).contains(&samples.len())
            {
                return Err(YtmError::InvalidArgument);
            }
            let signature = tokio::task::spawn_blocking(move || {
                let rate = sample_rate as usize;
                let target = SAMPLE_RATE as usize;
                let mono = (0..(samples.len() as u64 * target as u64 / rate as u64) as usize)
                    .map(|i| {
                        let start = (i as u64 * rate as u64 / target as u64) as usize;
                        let end = ((i as u64 + 1) * rate as u64 / target as u64) as usize;
                        let sum: i32 = samples[start..end].iter().map(|&s| i32::from(s)).sum();
                        sum as f32 / ((end - start) as f32 * 32768.0)
                    })
                    .collect::<Vec<_>>();
                Signature::from_samples(&mono)
            })
            .await
            .map_err(|_| YtmError::Internal)?;
            if signature.is_empty() {
                return Ok(None);
            }
            let Some(heard) = shazam::identify(&self.api.http(), &signature)
                .await
                .map_err(|error| match error {
                    Problem::Offline => YtmError::Offline,
                    Problem::RateLimited(until) => YtmError::RateLimited {
                        retry_after_ms: Some(
                            until.saturating_duration_since(Instant::now()).as_millis() as u64,
                        ),
                    },
                    _ => YtmError::Service { status: None },
                })?
            else {
                return Ok(None);
            };
            let song = self
                .finish(
                    ytm_core::ytm::recognized_song(&self.api, &heard.title, &heard.artist).await,
                )?
                .ok()
                .map(Into::into);
            Ok(Some(Recognition {
                title: heard.title,
                artist: heard.artist,
                song,
            }))
        })
        .await
    }
}
