use std::collections::HashSet;
use std::sync::Arc;

use ytm_core::{model, ytm};

use crate::{
    Card, PlaylistSort, Track, YtmClient, YtmError, convert, require_text, require_video_id, run,
};

#[derive(Debug, uniffi::Record)]
pub struct LibrarySnapshot {
    pub playlists: Vec<Card>,
    pub albums: Vec<Card>,
    pub podcasts: Vec<Card>,
    pub artists: Vec<Card>,
    pub playlists_failed: bool,
    pub albums_failed: bool,
    pub artists_failed: bool,
}

#[derive(Debug, PartialEq, Eq, uniffi::Enum)]
pub enum SongRating {
    Like,
    Dislike,
    Indifferent,
}

impl From<ytm::SongRating> for SongRating {
    fn from(rating: ytm::SongRating) -> Self {
        match rating {
            ytm::SongRating::Like => Self::Like,
            ytm::SongRating::Dislike => Self::Dislike,
            ytm::SongRating::Indifferent => Self::Indifferent,
        }
    }
}

#[derive(Clone, Copy, Debug, uniffi::Enum)]
pub enum DuplicatePolicy {
    Ask,
    Skip,
    Add,
}

impl From<DuplicatePolicy> for ytm::Duplicates {
    fn from(policy: DuplicatePolicy) -> Self {
        match policy {
            DuplicatePolicy::Ask => Self::Ask,
            DuplicatePolicy::Skip => Self::Skip,
            DuplicatePolicy::Add => Self::Add,
        }
    }
}

#[derive(Debug, uniffi::Enum)]
pub enum AddResult {
    Added,
    Duplicates { tracks: Vec<Track> },
}

#[derive(Debug, uniffi::Record)]
pub struct PlaylistRemoval {
    pub video_id: String,
    pub set_video_id: String,
}

/// Server-supplied sort actions belonging to one playlist and account epoch.
#[derive(Debug, uniffi::Object)]
pub struct PlaylistSortToken {
    owner: Arc<()>,
    epoch: u64,
    playlist_id: String,
    actions: serde_json::Value,
}

/// An active play's watchtime handle, bound to the client and account epoch that started it.
#[derive(uniffi::Object)]
pub struct PlayReportHandle {
    owner: Arc<()>,
    epoch: u64,
    watchtime: ytm::Watchtime,
}

#[derive(uniffi::Record)]
pub struct PlayReport {
    pub handle: Arc<PlayReportHandle>,
    pub flush_at_seconds: Vec<u64>,
    pub flush_every_seconds: u64,
}

#[uniffi::export]
impl YtmClient {
    pub async fn library(self: Arc<Self>) -> Result<LibrarySnapshot, YtmError> {
        run(async move {
            let _account = self.account_changes.read().await;
            if self.is_spotify() {
                let sp = self.spotify_client(true).await?;
                let (playlists, albums, artists) = sp.library_cards().await?;
                return Ok(LibrarySnapshot {
                    playlists: convert(playlists),
                    albums: convert(albums),
                    podcasts: Vec::new(),
                    artists: convert(artists),
                    playlists_failed: false,
                    albums_failed: false,
                    artists_failed: false,
                });
            }
            self.require_account()?;
            let podcasts = async {
                if ytm::podcasts() {
                    ytm::saved_podcasts(&self.api).await.unwrap_or_default()
                } else {
                    vec![]
                }
            };
            let (playlists, albums, podcasts, artists) = tokio::join!(
                ytm::saved_playlists(&self.api),
                ytm::saved_albums(&self.api),
                podcasts,
                ytm::subscribed_artists(&self.api),
            );
            let playlists = match (playlists, &albums) {
                (Err(error), Err(_)) => return self.finish(Err(error)),
                (playlists, _) => playlists,
            };
            self.finish(Ok(LibrarySnapshot {
                playlists_failed: playlists.is_err(),
                albums_failed: albums.is_err(),
                artists_failed: artists.is_err(),
                playlists: playlists
                    .unwrap_or_default()
                    .into_iter()
                    .filter(saved_playlist_visible)
                    .map(Into::into)
                    .collect(),
                albums: convert(albums.unwrap_or_default()),
                podcasts: convert(podcasts),
                artists: convert(artists.unwrap_or_default()),
            }))
        })
        .await
    }

    pub async fn history(self: Arc<Self>) -> Result<Vec<Track>, YtmError> {
        run(async move {
            let _account = self.account_changes.read().await;
            if self.is_spotify() {
                return Ok(Vec::new());
            }
            self.require_account()?;
            self.finish(ytm::history(&self.api).await.map(convert))
        })
        .await
    }

    pub async fn uploads(self: Arc<Self>) -> Result<Vec<Track>, YtmError> {
        run(async move {
            let _account = self.account_changes.read().await;
            if self.is_spotify() {
                return Ok(Vec::new());
            }
            self.require_account()?;
            self.finish(ytm::uploads(&self.api).await.map(convert))
        })
        .await
    }

    pub async fn song_rating(
        self: Arc<Self>,
        video_id: String,
    ) -> Result<Option<SongRating>, YtmError> {
        run(async move {
            require_text(&video_id)?;
            let _account = self.account_changes.read().await;
            if self.is_spotify() {
                if !video_id.starts_with(ytm_core::transfer::spotify::SPOTIFY_TRACK_PREFIX) {
                    return Ok(None);
                }
                let Ok(sp) = self.spotify_client(true).await else {
                    return Ok(None);
                };
                let saved = sp.is_in_library(&video_id).await.unwrap_or(false);
                return Ok(Some(if saved { SongRating::Like } else { SongRating::Indifferent }));
            }
            if video_id.starts_with("sp:") {
                return Ok(None);
            }
            self.require_account()?;
            self.finish(
                ytm::song_rating(&self.api, &video_id)
                    .await
                    .map(|rating| rating.map(Into::into)),
            )
        })
        .await
    }

    /// When unliking, returns the other version's video ID if its like was also removed.
    pub async fn like(
        self: Arc<Self>,
        video_id: String,
        liked: bool,
    ) -> Result<Option<String>, YtmError> {
        run(async move {
            require_text(&video_id)?;
            if self.is_spotify() {
                if !video_id.starts_with(ytm_core::transfer::spotify::SPOTIFY_TRACK_PREFIX) {
                    return Err(YtmError::Unavailable);
                }
                let sp = self.spotify_client(true).await?;
                sp.set_library_saved(&video_id, liked).await?;
                return Ok(None);
            }
            let target_id = if video_id.starts_with("sp:") {
                self.resolve_ytm_video_id(&video_id).await?
            } else {
                video_id
            };
            let _change = self.account_changes.write().await;
            self.require_account()?;
            self.finish(ytm::set_like(&self.api, &target_id, liked).await)?;
            if liked {
                return Ok(None);
            }
            self.finish(
                ytm::remove_other_half_like(
                    &self.api,
                    &target_id,
                    self.api.epoch(),
                    &HashSet::new(),
                )
                .await,
            )
        })
        .await
    }

    pub async fn save_collection(
        self: Arc<Self>,
        save_id: String,
        saved: bool,
    ) -> Result<(), YtmError> {
        run(async move {
            require_text(&save_id)?;
            if self.is_spotify() || save_id.starts_with("sp:") {
                let sp = self.spotify_client(true).await?;
                sp.set_library_saved(&save_id, saved).await?;
                return Ok(());
            }
            let _change = self.account_changes.write().await;
            self.require_account()?;
            self.finish(ytm::save_collection(&self.api, &save_id, saved).await)
        })
        .await
    }

    pub async fn create_playlist(
        self: Arc<Self>,
        title: String,
        video_ids: Vec<String>,
    ) -> Result<String, YtmError> {
        run(async move {
            require_playlist_title(&title)?;
            video_ids.iter().try_for_each(|id| require_text(id))?;
            if self.is_spotify() {
                let sp = self.spotify_client(true).await?;
                return sp.create_playlist(&title, &video_ids).await.map_err(Into::into);
            }
            let _change = self.account_changes.write().await;
            self.require_account()?;
            self.finish(ytm::create_playlist_with(&self.api, &title, &video_ids).await)
        })
        .await
    }

    pub async fn rename_playlist(
        self: Arc<Self>,
        id: String,
        title: String,
    ) -> Result<(), YtmError> {
        run(async move {
            require_text(&id)?;
            require_playlist_title(&title)?;
            if self.is_spotify() || id.starts_with("sp:") {
                let sp = self.spotify_client(true).await?;
                return sp.edit_playlist(&id, title.trim(), None).await.map_err(Into::into);
            }
            let _change = self.account_changes.write().await;
            self.require_account()?;
            self.finish(ytm::rename_playlist(&self.api, &id, title.trim()).await)
        })
        .await
    }

    /// Renames a playlist and sets its description in one edit.
    pub async fn edit_playlist(
        self: Arc<Self>,
        id: String,
        title: String,
        description: String,
    ) -> Result<(), YtmError> {
        run(async move {
            require_text(&id)?;
            require_playlist_title(&title)?;
            if description.chars().count() > 5_000 {
                return Err(YtmError::InvalidArgument);
            }
            if self.is_spotify() || id.starts_with("sp:") {
                let sp = self.spotify_client(true).await?;
                return sp
                    .edit_playlist(&id, title.trim(), Some(&description))
                    .await
                    .map_err(Into::into);
            }
            let _change = self.account_changes.write().await;
            self.require_account()?;
            self.finish(
                ytm::edit_playlist(&self.api, &id, title.trim(), &description, None).await,
            )
        })
        .await
    }

    pub async fn delete_playlist(self: Arc<Self>, id: String) -> Result<(), YtmError> {
        run(async move {
            require_text(&id)?;
            if self.is_spotify() || id.starts_with("sp:") {
                let sp = self.spotify_client(true).await?;
                return sp.delete_playlist(&id).await.map_err(Into::into);
            }
            let _change = self.account_changes.write().await;
            self.require_account()?;
            self.finish(ytm::delete_playlist(&self.api, &id).await)
        })
        .await
    }

    pub async fn add_to_playlist(
        self: Arc<Self>,
        id: String,
        tracks: Vec<Track>,
        duplicates: DuplicatePolicy,
    ) -> Result<AddResult, YtmError> {
        run(async move {
            require_text(&id)?;
            tracks
                .iter()
                .try_for_each(|track| require_text(&track.id))?;
            if self.is_spotify() || id.starts_with("sp:") {
                if tracks.is_empty() {
                    return Ok(AddResult::Added);
                }
                let sp = self.spotify_client(true).await?;
                if id == ytm_core::transfer::spotify::SPOTIFY_LIKED_ID || id == "LM" {
                    for track in &tracks {
                        if track.id.starts_with(ytm_core::transfer::spotify::SPOTIFY_TRACK_PREFIX) {
                            sp.set_library_saved(&track.id, true).await?;
                        }
                    }
                } else {
                    let ids: Vec<String> = tracks.iter().map(|t| t.id.clone()).collect();
                    sp.add_tracks_to_playlist(&id, &ids).await?;
                }
                return Ok(AddResult::Added);
            }
            let _change = self.account_changes.write().await;
            self.require_account()?;
            if tracks.is_empty() {
                return Ok(AddResult::Added);
            }
            let video_ids = tracks
                .iter()
                .map(|track| track.id.clone())
                .collect::<Vec<_>>();
            let added =
                self.finish(ytm::add_videos(&self.api, &id, &video_ids, duplicates.into()).await)?;
            Ok(if added {
                AddResult::Added
            } else {
                AddResult::Duplicates { tracks }
            })
        })
        .await
    }

    pub async fn remove_from_playlist(
        self: Arc<Self>,
        id: String,
        entries: Vec<PlaylistRemoval>,
    ) -> Result<(), YtmError> {
        run(async move {
            require_text(&id)?;
            let entries = entries
                .into_iter()
                .map(|entry| {
                    require_text(&entry.video_id)?;
                    require_text(&entry.set_video_id)?;
                    Ok((entry.video_id, entry.set_video_id))
                })
                .collect::<Result<Vec<_>, YtmError>>()?;
            if self.is_spotify() || id.starts_with("sp:") {
                if entries.is_empty() {
                    return Ok(());
                }
                let sp = self.spotify_client(true).await?;
                if id == ytm_core::transfer::spotify::SPOTIFY_LIKED_ID || id == "LM" {
                    for (vid, _) in &entries {
                        sp.set_library_saved(vid, false).await?;
                    }
                } else {
                    let uids: Vec<String> = entries.into_iter().map(|(_, uid)| uid).collect();
                    sp.remove_tracks_from_playlist(&id, &uids).await?;
                }
                return Ok(());
            }
            let _change = self.account_changes.write().await;
            self.require_account()?;
            if entries.is_empty() {
                return Ok(());
            }
            self.finish(ytm::remove_videos(&self.api, &id, &entries).await)
        })
        .await
    }

    pub async fn move_in_playlist(
        self: Arc<Self>,
        id: String,
        set_id: String,
        before_set_id: Option<String>,
    ) -> Result<(), YtmError> {
        run(async move {
            require_text(&id)?;
            require_text(&set_id)?;
            if let Some(before) = &before_set_id {
                require_text(before)?;
                if *before == set_id {
                    return Err(YtmError::InvalidArgument);
                }
            }
            let _change = self.account_changes.write().await;
            self.require_account()?;
            self.finish(ytm::move_video(&self.api, &id, &set_id, before_set_id.as_deref()).await)
        })
        .await
    }

    pub async fn sort_playlist(
        self: Arc<Self>,
        id: String,
        sort_token: Arc<PlaylistSortToken>,
    ) -> Result<(), YtmError> {
        run(async move {
            let _change = self.account_changes.write().await;
            if !Arc::ptr_eq(&self.identity, &sort_token.owner) || id != sort_token.playlist_id {
                return Err(YtmError::InvalidArgument);
            }
            self.require_epoch(sort_token.epoch)?;
            self.require_account()?;
            self.finish(ytm::sort_playlist(&self.api, &id, sort_token.actions.clone()).await)
        })
        .await
    }

    pub async fn subscribe(
        self: Arc<Self>,
        channel_id: String,
        subscribed: bool,
    ) -> Result<(), YtmError> {
        run(async move {
            require_text(&channel_id)?;
            if self.is_spotify() || channel_id.starts_with(ytm_core::transfer::spotify::SPOTIFY_ARTIST_PREFIX) {
                let sp = self.spotify_client(true).await?;
                sp.set_library_saved(&channel_id, subscribed).await?;
                return Ok(());
            }
            let _change = self.account_changes.write().await;
            self.require_account()?;
            self.finish(ytm::set_subscribed(&self.api, &channel_id, subscribed).await)
        })
        .await
    }

    pub async fn report_play(
        self: Arc<Self>,
        video_id: String,
    ) -> Result<Option<PlayReport>, YtmError> {
        run(async move {
            require_video_id(&video_id)?;
            let _account = self.account_changes.read().await;
            if self.is_spotify() || video_id.starts_with("sp:") || !self.auth() {
                return Ok(None);
            }
            let epoch = self.api.epoch();
            let sts = self.report_play_sts().await;
            let watchtime = self.finish(ytm::report_play(&self.api, &video_id, sts).await)?;
            let flush_at_seconds = watchtime.flush_at.clone();
            let flush_every_seconds = watchtime.flush_every;
            Ok(Some(PlayReport {
                handle: Arc::new(PlayReportHandle {
                    owner: self.identity.clone(),
                    epoch,
                    watchtime,
                }),
                flush_at_seconds,
                flush_every_seconds,
            }))
        })
        .await
    }

    pub async fn report_watchtime(
        self: Arc<Self>,
        handle: Arc<PlayReportHandle>,
        from_seconds: f64,
        to_seconds: f64,
        elapsed_seconds: f64,
        is_final: bool,
    ) -> Result<(), YtmError> {
        run(async move {
            if !from_seconds.is_finite()
                || !to_seconds.is_finite()
                || !elapsed_seconds.is_finite()
                || from_seconds < 0.0
                || to_seconds < 0.0
                || elapsed_seconds < 0.0
            {
                return Err(YtmError::InvalidArgument);
            }
            let _account = self.account_changes.read().await;
            if !Arc::ptr_eq(&handle.owner, &self.identity) {
                return Err(YtmError::InvalidArgument);
            }
            self.require_epoch(handle.epoch)?;
            self.finish(
                ytm::report_watchtime(
                    &self.api,
                    &handle.watchtime,
                    from_seconds,
                    to_seconds,
                    elapsed_seconds,
                    is_final,
                )
                .await,
            )
        })
        .await
    }
}

impl YtmClient {
    async fn report_play_sts(&self) -> Option<u32> {
        #[cfg(test)]
        if let Some(value) = self.api.recorded("jsc/sts", &serde_json::Value::Null) {
            return value.as_u64().and_then(|n| u32::try_from(n).ok());
        }
        self.solver.signature_timestamp(&self.api.http()).await.ok()
    }
    pub(crate) fn playlist_sorts(
        &self,
        collection: &mut model::Collection,
        epoch: u64,
    ) -> Vec<PlaylistSort> {
        std::mem::take(&mut collection.sorts)
            .into_iter()
            .map(|sort| PlaylistSort {
                name: sort.name,
                on: sort.on,
                manual: sort.manual,
                token: Arc::new(PlaylistSortToken {
                    owner: self.identity.clone(),
                    epoch,
                    playlist_id: collection.id.clone(),
                    actions: sort.actions,
                }),
            })
            .collect()
    }
}

fn require_playlist_title(title: &str) -> Result<(), YtmError> {
    require_text(title.trim_matches(|c: char| c.is_whitespace() || matches!(c, '<' | '>')))
}

/// The "Episodes for later" system playlist is shown only when it has episodes.
fn saved_playlist_visible(card: &model::Card) -> bool {
    card.target != model::Target::Playlist("SE".into())
        || card
            .subtitle
            .split(|c: char| !c.is_ascii_digit())
            .any(|n| n.parse::<u64>().is_ok_and(|n| n > 0))
}
