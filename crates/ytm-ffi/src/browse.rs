//! Explore for Android: Moods & genres, a category's page, charts and new releases.

use std::sync::Arc;

use ytm_core::ytm;

use crate::{Card, Shelf, Track, YtmClient, YtmError, convert, require_text, run};

/// One of Explore's Moods & genres categories, with the colour YouTube Music gives it.
#[derive(Debug, uniffi::Record)]
pub struct Mood {
    pub title: String,
    pub params: String,
    /// ARGB of the category's stripe; 0 when none was given.
    pub color: u32,
}

/// A group of categories ("Moods & moments", "Genres").
#[derive(Debug, uniffi::Record)]
pub struct MoodGroup {
    pub title: String,
    pub moods: Vec<Mood>,
}

/// A category's page: shelves of playlists.
#[derive(Debug, uniffi::Record)]
pub struct MoodPage {
    pub title: String,
    pub shelves: Vec<Shelf>,
}

/// The charts for the country set in the locale (global where it has none).
#[derive(Debug, uniffi::Record)]
pub struct Charts {
    pub top: Vec<Track>,
    pub playlists: Vec<Card>,
}

impl From<ytm::MoodGroup> for MoodGroup {
    fn from(group: ytm::MoodGroup) -> Self {
        Self {
            title: group.title,
            moods: group
                .moods
                .into_iter()
                .map(|m| Mood { title: m.title, params: m.params, color: m.color })
                .collect(),
        }
    }
}

impl From<ytm::MoodPage> for MoodPage {
    fn from(page: ytm::MoodPage) -> Self {
        Self { title: page.title, shelves: convert(page.shelves) }
    }
}

impl From<ytm::Charts> for Charts {
    fn from(charts: ytm::Charts) -> Self {
        Self { top: convert(charts.top), playlists: convert(charts.playlists) }
    }
}

#[derive(uniffi::Record)]
pub struct SongHeatmap {
    pub points: Vec<f32>,
    pub best_part_ms: u64,
}

impl From<ytm::SongHeatmap> for SongHeatmap {
    fn from(h: ytm::SongHeatmap) -> Self {
        Self { points: h.points, best_part_ms: h.best_part_ms }
    }
}

#[uniffi::export]
impl YtmClient {
    pub async fn moods(self: Arc<Self>) -> Result<Vec<MoodGroup>, YtmError> {
        run(async move {
            if self.is_spotify() {
                let sp = self.spotify_client(false).await?;
                return Ok(convert(sp.mood_groups()));
            }
            self.finish(ytm::moods(&self.api, self.auth()).await.map(convert))
        })
        .await
    }

    pub async fn mood(self: Arc<Self>, params: String) -> Result<MoodPage, YtmError> {
        run(async move {
            require_text(&params)?;
            if self.is_spotify() || params.starts_with("sp_mood:") {
                let sp = self.spotify_client(false).await?;
                let gl = self.api.locale().gl;
                return Ok(sp.mood_page(&params, gl).await?.into());
            }
            self.finish(ytm::mood(&self.api, &params, self.auth()).await.map(Into::into))
        })
        .await
    }

    pub async fn charts(self: Arc<Self>) -> Result<Charts, YtmError> {
        run(async move {
            if self.is_spotify() {
                let sp = self.spotify_client(false).await?;
                let gl = self.api.locale().gl;
                let charts = sp.charts(gl).await?;
                self.cache_spotify_tracks(&charts.top);
                return Ok(charts.into());
            }
            self.finish(ytm::charts(&self.api).await.map(Into::into))
        })
        .await
    }

    pub async fn new_releases(self: Arc<Self>) -> Result<Vec<Card>, YtmError> {
        run(async move {
            if self.is_spotify() {
                let sp = self.spotify_client(false).await?;
                let gl = self.api.locale().gl;
                return Ok(convert(sp.new_releases(gl).await?));
            }
            self.finish(ytm::new_albums(&self.api, self.auth()).await.map(convert))
        })
        .await
    }

    pub async fn song_heatmap(self: Arc<Self>, video_id: String) -> Result<Option<SongHeatmap>, YtmError> {
        run(async move {
            if video_id.is_empty() || video_id.starts_with("local:") {
                return Ok(None);
            }
            let resolved = self.resolve_ytm_video_id(&video_id).await?;
            self.finish(ytm::song_heatmap(&self.api, &resolved).await.map(|opt| opt.map(Into::into)))
        })
        .await
    }

    /// Playlists for a query, YouTube Music's own first and then its listeners', without
    /// the songs, albums and artists a full search also fetches: for curated collections
    /// (charts, award winners, soundtracks).
    pub async fn find_playlists(self: Arc<Self>, query: String) -> Result<Vec<Card>, YtmError> {
        run(async move {
            require_text(&query)?;
            if self.is_spotify() {
                let sp = self.spotify_client(false).await?;
                let gl = self.api.locale().gl;
                let page = sp.search_all(query.trim(), gl).await?;
                let mut cards = page.official_playlists;
                cards.extend(page.community_playlists);
                return Ok(convert(cards));
            }
            let (official, community) = tokio::join!(
                ytm::search_cards(&self.api, &query, ytm::Filter::Playlists, self.auth()),
                ytm::search_cards(&self.api, &query, ytm::Filter::Community, self.auth()),
            );
            let mut cards = official?;
            let mut seen: std::collections::HashSet<String> = cards.iter().map(|c| c.title.clone()).collect();
            cards.extend(
                community
                    .unwrap_or_default()
                    .into_iter()
                    .filter(|c| matches!(c.target, ytm_core::model::Target::Playlist(_)) && seen.insert(c.title.clone())),
            );
            Ok(convert(cards))
        })
        .await
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn mood_groups_keep_their_colours_and_params() {
        let group = MoodGroup::from(ytm::MoodGroup {
            title: "Genres".into(),
            moods: vec![ytm::Mood { title: "Pop".into(), params: "p1".into(), color: 0xFF22_33AA }],
        });
        assert_eq!(group.title, "Genres");
        assert_eq!(group.moods.len(), 1);
        assert_eq!((group.moods[0].title.as_str(), group.moods[0].params.as_str(), group.moods[0].color), ("Pop", "p1", 0xFF22_33AA));
    }

    #[test]
    fn charts_carry_songs_and_playlists() {
        let charts = Charts::from(ytm::Charts { top: vec![], playlists: vec![], artists: vec!["UC1".into()] });
        assert!(charts.top.is_empty() && charts.playlists.is_empty());
    }
}
