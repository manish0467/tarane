//! SponsorBlock (sponsor.ajay.app): parts of music videos the community marked as not
//! music (talking, skits, a scene before the song starts) or as sponsor and
//! self-promotion breaks, to skip during playback. Album songs have none; music videos
//! often do.

use sha2::{Digest, Sha256};

const API: &str = "https://sponsor.ajay.app/api/skipSegments";
const CATEGORIES: &str = r#"["music_offtopic","sponsor","selfpromo","interaction"]"#;

#[derive(Clone, Copy, Debug, PartialEq, Eq, serde::Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Category {
    MusicOfftopic,
    Sponsor,
    Selfpromo,
    Interaction,
    #[serde(other)]
    Unknown,
}

/// Seconds into the video.
#[derive(Clone, Copy, Debug)]
pub struct Segment {
    pub category: Category,
    pub start: f64,
    pub end: f64,
    /// Length of the cut it was marked on, in seconds; 0 when unknown.
    pub video_duration: f64,
}

impl Segment {
    /// Whether it was marked on a cut of this length (in seconds). One marked on a
    /// longer or shorter upload of the same video would skip the wrong part.
    pub fn fits(&self, duration: f64) -> bool {
        self.video_duration <= 0.0 || (self.video_duration - duration).abs() < 3.0
    }
}

#[derive(serde::Deserialize)]
struct Video {
    #[serde(rename = "videoID")]
    video_id: String,
    segments: Vec<Raw>,
}

#[derive(serde::Deserialize)]
struct Raw {
    segment: [f64; 2],
    #[serde(rename = "actionType")]
    action: String,
    category: Category,
    /// Length of the video the segment was marked on; 0 when unknown.
    #[serde(rename = "videoDuration", default)]
    duration: f64,
}

/// The parts of a video to skip, in order. Asked for by the first four hex digits of
/// the ID's SHA-256, as the extension does, so the server never sees which song plays.
/// Each keeps the length of the cut it was marked on: check it with [`Segment::fits`]
/// against the stream's own length, not the song row's, which can be another cut's.
pub async fn segments(http: &reqwest::Client, video_id: &str) -> anyhow::Result<Vec<Segment>> {
    let hash = Sha256::digest(video_id.as_bytes());
    let url = url::Url::parse_with_params(&format!("{API}/{:02x}{:02x}", hash[0], hash[1]), [("categories", CATEGORIES), ("actionType", "skip")])?;
    let resp = http.get(url).send().await?;
    // No video with that prefix has any.
    if resp.status() == reqwest::StatusCode::NOT_FOUND {
        return Ok(Vec::new());
    }
    let videos: Vec<Video> = resp.error_for_status()?.json().await?;
    Ok(for_video(videos, video_id))
}

fn for_video(videos: Vec<Video>, video_id: &str) -> Vec<Segment> {
    let mut out: Vec<Segment> = videos
        .into_iter()
        .filter(|v| v.video_id == video_id)
        .flat_map(|v| v.segments)
        .filter(|s| s.action == "skip" && s.category != Category::Unknown && s.segment[0] >= 0.0 && s.segment[1] > s.segment[0] + 0.5)
        .map(|s| Segment { category: s.category, start: s.segment[0], end: s.segment[1], video_duration: s.duration })
        .collect();
    out.sort_by(|a, b| a.start.total_cmp(&b.start));
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn response_keeps_matching_skip_categories_and_cut_duration() {
        let videos = serde_json::from_str(r#"[
            {"videoID":"other", "segments":[{"segment":[0,7],"category":"sponsor","actionType":"skip"}]},
            {"videoID":"song", "segments":[
                {"segment":[10,20],"category":"music_offtopic","actionType":"skip","videoDuration":180},
                {"segment":[4,9],"category":"selfpromo","actionType":"skip"},
                {"segment":[0,6],"category":"sponsor","actionType":"mute"},
                {"segment":[20,25],"category":"unrelated","actionType":"skip"}
            ]}
        ]"#).unwrap();
        let got = for_video(videos, "song");
        assert_eq!(got.iter().map(|x| x.category).collect::<Vec<_>>(), [Category::Selfpromo, Category::MusicOfftopic]);
        assert!(got[1].fits(179.0));
        assert!(!got[1].fits(185.0));
    }
}
