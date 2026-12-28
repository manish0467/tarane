use std::path::PathBuf;
use std::sync::Arc;

use ytm_core::{
    downloads, model,
    stream_resolve::AudioSource,
};

use crate::{Track, YtmClient, YtmError, require_video_id, run};

#[uniffi::export(callback_interface)]
pub trait DownloadProgress: Send + Sync {
    /// Bytes for a file stream, or segments for HLS. The total may be unknown.
    fn progress(&self, completed: u64, total: Option<u64>);
}

#[derive(uniffi::Record)]
pub struct DownloadInfo {
    pub loudness_db: Option<f32>,
}

#[uniffi::export]
impl YtmClient {
    /// Cancellation of the UniFFI future aborts transfer and removes the partial file.
    pub async fn download_track(
        self: Arc<Self>,
        track: Track,
        destination: String,
        progress: Box<dyn DownloadProgress>,
    ) -> Result<DownloadInfo, YtmError> {
        run(async move {
            require_video_id(&track.id)?;
            let destination = PathBuf::from(destination);
            if !destination.is_absolute() || destination.extension().is_none_or(|ext| ext != "m4a")
            {
                return Err(YtmError::InvalidArgument);
            }
            let track: model::Track = track.into();
            let _account = self.account_changes.read().await;
            let artist_names: Vec<String> = track.artists.iter().map(|a| a.name.clone()).collect();
            let resolved_id = self
                .resolve_ytm_video_id_with_hint(&track.id, Some(&track.title), &artist_names, track.duration)
                .await?;
            let player = self.player();
            let http = self.api.http();
            let source = self.finish(player.resolve_download(&resolved_id).await)?;
            let rejected_hls = matches!(source, AudioSource::Hls(_));
            let progressive = matches!(source, AudioSource::Progressive { .. });
            let mut loudness_db = loudness(&source);
            if let Err(error) =
                downloads::fetch(&http, source, &track, &destination, |done, total| {
                    progress.progress(done, total)
                })
                .await
            {
                let forbidden = error
                    .downcast_ref::<reqwest::Error>()
                    .and_then(reqwest::Error::status)
                    .is_some_and(|status| matches!(status.as_u16(), 403 | 410));
                if !(forbidden || progressive && error.is::<downloads::IncompleteAudio>()) {
                    return Err(download_error(error));
                }
                let source =
                    self.finish(player.resolve_alternate(&resolved_id, rejected_hls, true).await)?;
                loudness_db = loudness(&source);
                downloads::fetch(&http, source, &track, &destination, |done, total| {
                    progress.progress(done, total)
                })
                .await
                .map_err(download_error)?;
            }
            Ok(DownloadInfo { loudness_db })
        })
        .await
    }
}

fn download_error(error: anyhow::Error) -> YtmError {
    if error
        .downcast_ref::<reqwest::Error>()
        .is_some_and(|e| e.is_body() && !e.is_timeout())
    {
        return YtmError::Offline;
    }
    if error.is::<std::io::Error>() {
        return YtmError::Storage;
    }
    error.into()
}

fn loudness(source: &AudioSource) -> Option<f32> {
    match source {
        AudioSource::Progressive { stream, .. } => stream.loudness_db,
        AudioSource::Hls(stream) => stream.loudness_db,
        AudioSource::Feed(_) => None,
    }
}
