//! Shared YouTube Music client and platform services.

pub mod ai;
pub mod downloads;
pub mod hls_audio;
pub mod i18n;
pub mod innertube;
pub mod jam;
pub mod jsc;
pub mod lastfm;
pub mod link;
pub mod listenbrainz;
pub mod locale;
pub mod lyric_search;
pub mod lyrics;
pub mod model;
pub mod musicbrainz;
pub mod platform;
pub mod recognize;
mod saved_pages;
mod scrobble_store;
pub mod sponsorblock;
pub mod stream_resolve;
pub mod transfer;
pub mod translate;
pub mod webmusic;
pub mod ytm;
pub mod ytmapi;

#[cfg(test)]
mod scrobble_tests;
#[cfg(test)]
mod test_platform;

/// Milliseconds since 1970, by the system clock (0 should it be set before then).
pub fn unix_ms() -> u64 {
    std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map_or(0, |d| d.as_millis() as u64)
}

/// Seconds since 1970, by the system clock.
pub fn unix_secs() -> u64 {
    unix_ms() / 1000
}

#[cfg(test)]
fn test_api(data_dir: &std::path::Path) -> ytmapi::Api {
    use std::sync::Arc;
    ytmapi::Api::new(data_dir, Arc::new(test_platform::MemoryCredentials::default()), Arc::new(test_platform::Direct))
}
