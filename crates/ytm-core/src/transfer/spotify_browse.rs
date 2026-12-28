//! Clean-room Spotify browsing (Home feed, Search, Recommendations, Library, Curated Playlists,
//! Albums, Artists) over Spotify's Pathfinder v2 GraphQL API (using the live hashes harvested from
//! open.spotify.com), returning Tarane's native `crate::model` types.

use anyhow::{Context, Result};
use serde_json::{Value, json};

use crate::model::{
    ArtistPage, Card, Collection, Link, Shelf, ShelfKind, Target, Thumb, Track as ModelTrack,
};
use crate::ytm::HomePage;

use super::{Client, Source, Track as SpotifyTrack};

pub const SPOTIFY_TRACK_PREFIX: &str = "sp:t:";
pub const SPOTIFY_PLAYLIST_PREFIX: &str = "sp:pl:";
pub const SPOTIFY_LIKED_ID: &str = "sp:liked";
pub const SPOTIFY_ALBUM_PREFIX: &str = "sp:al:";
pub const SPOTIFY_ARTIST_PREFIX: &str = "sp:ar:";

pub struct SpotifySearchPage {
    pub tracks: Vec<ModelTrack>,
    pub albums: Vec<Card>,
    pub artists: Vec<Card>,
    pub official_playlists: Vec<Card>,
    pub community_playlists: Vec<Card>,
}

impl Client {
    /// Signed-in Spotify profile display name and avatar URL via Pathfinder `profileAttributes`.
    pub async fn profile_info(&self) -> Result<(String, Option<String>)> {
        let p = self.query_v2("profileAttributes", json!({})).await?;
        let profile = &p["data"]["me"]["profile"];
        let name = profile["name"]
            .as_str()
            .or_else(|| profile["username"].as_str())
            .unwrap_or("Spotify")
            .trim()
            .to_owned();
        let photo = profile["avatar"]["sources"]
            .as_array()
            .and_then(|arr| arr.last().or_else(|| arr.first()))
            .and_then(|img| img["url"].as_str())
            .map(str::to_owned);
        Ok((name, photo))
    }

    /// Spotify Home feed via Pathfinder v2 `home` query: Trending, Made For You, Recently Played,
    /// Spotify curated official playlists, Popular Artists, Popular Albums, and Recommendations.
    pub async fn home(&self, gl: &str) -> Result<HomePage> {
        let sp_t = if self.device_id.is_empty() { "tarane" } else { &self.device_id };
        let time_zone = timezone_for_country(gl);
        let body = self
            .query_v2(
                "home",
                json!({
                    "timeZone": time_zone,
                    "sp_t": sp_t,
                    "facet": "",
                    "sectionItemsLimit": 12,
                    "homeEndUserIntegration": "INTEGRATION_WEB_PLAYER"
                }),
            )
            .await?;
        Ok(parse_pathfinder_home(&body))
    }

    /// Spotify Charts via Pathfinder search: Global / Country Top 50 & Viral 50 playlists.
    pub async fn charts(&self, gl: &str) -> Result<crate::ytm::Charts> {
        let country_query = country_chart_query(gl);
        let (global_res, local_res) = tokio::join!(
            self.search_all("Top 50 Global", gl),
            self.search_all(&country_query, gl),
        );
        let mut playlists = Vec::new();
        let mut seen = std::collections::HashSet::new();
        for page in [local_res.ok(), global_res.ok()].into_iter().flatten() {
            for card in page.official_playlists.into_iter().chain(page.community_playlists) {
                if let Target::Playlist(ref id) = card.target
                    && seen.insert(id.clone())
                {
                    playlists.push(card);
                }
            }
        }
        let top = if let Some(first_pl) = playlists.first()
            && let Target::Playlist(ref pid) = first_pl.target
        {
            self.playlist_collection(pid)
                .await
                .map(|c| c.tracks.into_iter().take(50).collect())
                .unwrap_or_default()
        } else {
            Vec::new()
        };
        Ok(crate::ytm::Charts { top, playlists, artists: Vec::new() })
    }

    /// Global Spotify genre & mood hubs mapped to Tarane's native MoodGroup model.
    pub fn mood_groups(&self) -> Vec<crate::ytm::MoodGroup> {
        vec![
            crate::ytm::MoodGroup {
                title: "Moods & moments".into(),
                moods: vec![
                    crate::ytm::Mood { title: "Chill".into(), params: "sp_mood:Chill Hits".into(), color: 0xFF3E_8E7E },
                    crate::ytm::Mood { title: "Feel Good".into(), params: "sp_mood:Mood Booster".into(), color: 0xFFE6_A23C },
                    crate::ytm::Mood { title: "Focus".into(), params: "sp_mood:Deep Focus".into(), color: 0xFF4A_6FA5 },
                    crate::ytm::Mood { title: "Workout".into(), params: "sp_mood:Beast Mode".into(), color: 0xFFD9_4B4B },
                    crate::ytm::Mood { title: "Party".into(), params: "sp_mood:Party Hits".into(), color: 0xFFB8_3B8A },
                    crate::ytm::Mood { title: "Sleep".into(), params: "sp_mood:Sleep".into(), color: 0xFF2E_4057 },
                    crate::ytm::Mood { title: "Romance".into(), params: "sp_mood:Love Pop".into(), color: 0xFFC8_4B6B },
                    crate::ytm::Mood { title: "Commute".into(), params: "sp_mood:Good Vibes".into(), color: 0xFF5D_9B9B },
                ],
            },
            crate::ytm::MoodGroup {
                title: "Genres".into(),
                moods: vec![
                    crate::ytm::Mood { title: "Pop".into(), params: "sp_mood:Today's Top Hits".into(), color: 0xFF1D_B954 },
                    crate::ytm::Mood { title: "Hip-Hop".into(), params: "sp_mood:RapCaviar".into(), color: 0xFFE0_6D2B },
                    crate::ytm::Mood { title: "Rock".into(), params: "sp_mood:Rock This".into(), color: 0xFF9E_2A2B },
                    crate::ytm::Mood { title: "Electronic".into(), params: "sp_mood:mint".into(), color: 0xFF2B_B6D6 },
                    crate::ytm::Mood { title: "R&B".into(), params: "sp_mood:Are & Be".into(), color: 0xFF7B_4B94 },
                    crate::ytm::Mood { title: "Indie".into(), params: "sp_mood:Indie Pop".into(), color: 0xFF6B_9080 },
                    crate::ytm::Mood { title: "Latin".into(), params: "sp_mood:Viva Latino".into(), color: 0xFFD4_5D2A },
                    crate::ytm::Mood { title: "K-Pop".into(), params: "sp_mood:K-Pop ON!".into(), color: 0xFFD9_5C9B },
                    crate::ytm::Mood { title: "Afrobeats".into(), params: "sp_mood:African Heat".into(), color: 0xFF3A_9D5D },
                    crate::ytm::Mood { title: "Jazz".into(), params: "sp_mood:Jazz Vibes".into(), color: 0xFFB0_8A4E },
                    crate::ytm::Mood { title: "Classical".into(), params: "sp_mood:Classical Essentials".into(), color: 0xFF6C_757D },
                    crate::ytm::Mood { title: "Lo-Fi".into(), params: "sp_mood:lofi beats".into(), color: 0xFF5A_6F8C },
                ],
            },
        ]
    }

    /// Loads playlists and tracks for a Spotify mood/genre hub (`sp_mood:<query>`).
    pub async fn mood_page(&self, params: &str, gl: &str) -> Result<crate::ytm::MoodPage> {
        let query = params.strip_prefix("sp_mood:").unwrap_or(params).trim();
        let search = self.search_all(query, gl).await?;
        let mut playlists = search.official_playlists;
        playlists.extend(search.community_playlists);
        let mut shelves = Vec::new();
        if !playlists.is_empty() {
            shelves.push(Shelf {
                title: "Playlists".into(),
                strapline: Some("SPOTIFY".into()),
                strap_thumb: None,
                own: false,
                kind: ShelfKind::Cards(playlists),
            });
        }
        if !search.tracks.is_empty() {
            shelves.push(Shelf {
                title: "Songs".into(),
                strapline: Some("SPOTIFY".into()),
                strap_thumb: None,
                own: false,
                kind: ShelfKind::Songs { tracks: search.tracks.into_iter().take(16).collect(), rows: 4 },
            });
        }
        Ok(crate::ytm::MoodPage { title: query.to_owned(), params: params.to_owned(), shelves })
    }

    /// Spotify Search via Pathfinder v2 `searchDesktop` query: tracks, albums, artists,
    /// official Spotify curated playlists, and community playlists.
    pub async fn search_all(&self, query: &str, _gl: &str) -> Result<SpotifySearchPage> {
        let body = self
            .query_v2(
                "searchDesktop",
                json!({
                    "searchTerm": query,
                    "offset": 0,
                    "limit": 20,
                    "numberOfTopResults": 5,
                    "includeAudiobooks": false,
                    "includeArtistHasConcertsField": false,
                    "includePreReleases": false,
                    "includeAuthors": false
                }),
            )
            .await?;
        Ok(parse_pathfinder_search(&body))
    }

    /// Spotify New Releases via Pathfinder `home` albums sections (or search fallback).
    pub async fn new_releases(&self, gl: &str) -> Result<Vec<Card>> {
        let home = self.home(gl).await?;
        let mut albums = Vec::new();
        for shelf in home.shelves {
            if let ShelfKind::Cards(cards) = shelf.kind {
                for card in cards {
                    if matches!(card.target, Target::Album(_)) {
                        albums.push(card);
                    }
                }
            }
        }
        if albums.is_empty() && let Ok(search) = self.search_all("new releases", gl).await {
            albums = search.albums;
        }
        Ok(albums)
    }

    /// Signed-in user's Spotify library via Pathfinder `libraryV3`:
    /// playlists (Liked Songs first), saved albums, and followed artists.
    pub async fn library_cards(&self) -> Result<(Vec<Card>, Vec<Card>, Vec<Card>)> {
        let (acc_res, albums_res, artists_res) = tokio::join!(
            self.account(),
            self.query_v2(
                "libraryV3",
                json!({
                    "filters": ["Albums"],
                    "order": null,
                    "textFilter": null,
                    "features": ["LIKED_SONGS"],
                    "limit": 40,
                    "offset": 0,
                    "flatten": true,
                    "folderUri": null,
                    "includeFoldersWhenFlattening": true
                }),
            ),
            self.query_v2(
                "libraryV3",
                json!({
                    "filters": ["Artists"],
                    "order": null,
                    "textFilter": null,
                    "features": ["LIKED_SONGS"],
                    "limit": 40,
                    "offset": 0,
                    "flatten": true,
                    "folderUri": null,
                    "includeFoldersWhenFlattening": true
                }),
            ),
        );

        let playlists = acc_res
            .map(|a| {
                a.library
                    .into_iter()
                    .map(|e| {
                        let target_id = match e.source {
                            Source::Liked => SPOTIFY_LIKED_ID.to_owned(),
                            Source::Playlist(id) => format!("{SPOTIFY_PLAYLIST_PREFIX}{id}"),
                        };
                        let subtitle = match (e.owner.is_empty(), e.count) {
                            (false, Some(n)) => format!("{} · {n} songs", e.owner),
                            (false, None) => e.owner,
                            (true, Some(n)) => format!("{n} songs"),
                            (true, None) => "Spotify".into(),
                        };
                        Card {
                            title: e.name,
                            subtitle,
                            thumbs: e.art.map(|u| vec![Thumb { url: u, width: 300, height: 300 }]).unwrap_or_default(),
                            target: Target::Playlist(target_id),
                            round: false,
                            links: Vec::new(),
                        }
                    })
                    .collect::<Vec<_>>()
            })
            .unwrap_or_default();

        let albums = albums_res
            .ok()
            .map(|v| {
                v["data"]["me"]["libraryV3"]["items"]
                    .as_array()
                    .into_iter()
                    .flatten()
                    .filter_map(|row| parse_gql_album_card(&row["item"]["data"]))
                    .collect::<Vec<_>>()
            })
            .unwrap_or_default();

        let artists = artists_res
            .ok()
            .map(|v| {
                v["data"]["me"]["libraryV3"]["items"]
                    .as_array()
                    .into_iter()
                    .flatten()
                    .filter_map(|row| parse_gql_artist_card(&row["item"]["data"]))
                    .collect::<Vec<_>>()
            })
            .unwrap_or_default();

        Ok((playlists, albums, artists))
    }

    /// Opens a Spotify playlist (`sp:pl:<id>`) or Liked Songs (`sp:liked`) as a native Collection.
    pub async fn playlist_collection(&self, raw_id: &str) -> Result<Collection> {
        let source = if raw_id == SPOTIFY_LIKED_ID || raw_id == "LM" {
            Source::Liked
        } else {
            let id = raw_id.strip_prefix(SPOTIFY_PLAYLIST_PREFIX).unwrap_or(raw_id);
            Source::Playlist(id.to_owned())
        };

        let info_fut = async {
            if let Source::Playlist(ref id) = source {
                self.playlist_info(id).await.ok()
            } else {
                None
            }
        };
        let playlist_fut = async {
            match &source {
                Source::Liked => self.liked(|_, _| {}).await,
                Source::Playlist(id) => self.playlist(id, |_, _| {}).await,
            }
        };

        let (playlist, info) = tokio::join!(playlist_fut, info_fut);
        let playlist = playlist?;
        let mut set_ids = Vec::with_capacity(playlist.tracks.len());
        let mut tracks = Vec::with_capacity(playlist.tracks.len());
        for (i, t) in playlist.tracks.into_iter().enumerate() {
            if t.local {
                continue;
            }
            set_ids.push(t.uid.clone());
            tracks.push(spotify_track_to_model(t, i));
        }
        let count = tracks.len() as u64;
        let owner = info
            .as_ref()
            .map(|e| e.owner.clone())
            .filter(|s| !s.is_empty())
            .unwrap_or_else(|| "Spotify".into());
        let thumbs = info
            .as_ref()
            .and_then(|e| e.art.clone())
            .map(|url| vec![Thumb { url, width: 640, height: 640 }])
            .unwrap_or_else(|| tracks.first().map(|t| t.thumbs.clone()).unwrap_or_default());

        Ok(Collection {
            id: raw_id.to_owned(),
            is_album: false,
            save_id: None,
            saved_in_library: None,
            title: playlist.name,
            subtitle: if source == Source::Liked { "Spotify Liked Songs".into() } else { owner },
            artists: Vec::new(),
            description: None,
            thumbs,
            set_ids,
            tracks,
            count: Some(count),
            owned: false,
            sorts: Vec::new(),
        })
    }

    /// Opens a Spotify album (`sp:al:<id>`) via Pathfinder v2 `getAlbum`.
    pub async fn album_collection(&self, raw_id: &str) -> Result<Collection> {
        let id = raw_id.strip_prefix(SPOTIFY_ALBUM_PREFIX).unwrap_or(raw_id);
        let body = self
            .query_v2(
                "getAlbum",
                json!({
                    "uri": format!("spotify:album:{id}"),
                    "locale": "",
                    "offset": 0,
                    "limit": 100
                }),
            )
            .await?;
        parse_pathfinder_album(id, &body)
    }

    /// Opens a Spotify artist (`sp:ar:<id>`) via Pathfinder v2 `queryArtistOverview`.
    pub async fn artist_page(&self, raw_id: &str, _gl: &str) -> Result<ArtistPage> {
        let id = raw_id.strip_prefix(SPOTIFY_ARTIST_PREFIX).unwrap_or(raw_id);
        let body = self
            .query_v2(
                "queryArtistOverview",
                json!({
                    "uri": format!("spotify:artist:{id}"),
                    "locale": ""
                }),
            )
            .await?;
        parse_pathfinder_artist(id, &body)
    }

    /// Fetches minimal metadata for one Spotify track (`sp:t:<id>`) via Pathfinder v2 `getTrack`.
    pub async fn track_metadata(&self, raw_id: &str) -> Result<(String, Vec<String>, Option<u32>)> {
        let id = raw_id.strip_prefix(SPOTIFY_TRACK_PREFIX).unwrap_or(raw_id);
        let body = self
            .query_v2("getTrack", json!({ "uri": format!("spotify:track:{id}") }))
            .await?;
        let tr = &body["data"]["trackUnion"];
        let title = tr["name"].as_str().context("Spotify track has no name")?.trim().to_owned();
        let artists: Vec<String> = tr["firstArtist"]["items"]
            .as_array()
            .into_iter()
            .flatten()
            .chain(tr["otherArtists"]["items"].as_array().into_iter().flatten())
            .chain(tr["artists"]["items"].as_array().into_iter().flatten())
            .filter_map(|a| a["profile"]["name"].as_str().map(str::to_owned))
            .collect();
        let duration = tr["duration"]["totalMilliseconds"].as_u64().map(|ms| (ms / 1000) as u32);
        Ok((title, artists, duration))
    }

    /// Checks whether a Spotify entity (`sp:t:`, `sp:al:`, `sp:ar:`) is saved in the signed-in library.
    pub async fn is_in_library(&self, raw_id: &str) -> Result<bool> {
        let uri = spotify_uri_from_id(raw_id).context("Invalid Spotify entity ID")?;
        let body = self.query_v2("areEntitiesInLibrary", json!({ "uris": [uri] })).await?;
        Ok(parse_entity_saved(&body))
    }

    /// Adds or removes a Spotify entity (`sp:t:`, `sp:al:`, `sp:ar:`) in the signed-in user's library.
    pub async fn set_library_saved(&self, raw_id: &str, saved: bool) -> Result<()> {
        let uri = spotify_uri_from_id(raw_id).context("Invalid Spotify entity ID")?;
        if saved {
            self.query_v2(
                "addToLibrary",
                json!({ "libraryItemUris": [uri], "interactionId": null }),
            )
            .await?;
        } else {
            self.query_v2("removeFromLibrary", json!({ "libraryItemUris": [uri] })).await?;
        }
        Ok(())
    }

    /// Appends one or more Spotify tracks (`sp:t:<id>`) to a user playlist (`sp:pl:<id>`).
    pub async fn add_tracks_to_playlist(&self, raw_playlist_id: &str, track_ids: &[String]) -> Result<()> {
        let pl_id = raw_playlist_id
            .strip_prefix(SPOTIFY_PLAYLIST_PREFIX)
            .unwrap_or(raw_playlist_id);
        let uris: Vec<String> = track_ids
            .iter()
            .filter_map(|id| spotify_uri_from_id(id))
            .collect();
        if uris.is_empty() {
            return Ok(());
        }
        self.query_v2(
            "addToPlaylist",
            json!({
                "playlistUri": format!("spotify:playlist:{pl_id}"),
                "playlistItemUris": uris,
                "newPosition": {
                    "moveType": "BOTTOM_OF_PLAYLIST",
                    "fromUid": null
                },
                "interactionId": null
            }),
        )
        .await?;
        Ok(())
    }

    /// Removes playlist items by UID from a Spotify playlist (`sp:pl:<id>`).
    pub async fn remove_tracks_from_playlist(&self, raw_playlist_id: &str, uids: &[String]) -> Result<()> {
        let pl_id = raw_playlist_id
            .strip_prefix(SPOTIFY_PLAYLIST_PREFIX)
            .unwrap_or(raw_playlist_id);
        if uids.is_empty() {
            return Ok(());
        }
        self.query_v2(
            "removeFromPlaylist",
            json!({
                "playlistUri": format!("spotify:playlist:{pl_id}"),
                "uids": uids
            }),
        )
        .await?;
        Ok(())
    }

    /// Creates a new Spotify playlist via the Web API using the active Bearer token.
    pub async fn create_playlist(&self, title: &str, track_ids: &[String]) -> Result<String> {
        let created: Value = self
            .http
            .post("https://api.spotify.com/v1/me/playlists")
            .bearer_auth(&self.access_token)
            .json(&json!({ "name": title.trim(), "public": false }))
            .send()
            .await?
            .error_for_status()
            .context("Spotify refused creating a playlist with this session")?
            .json()
            .await?;
        let id = created["id"]
            .as_str()
            .context("Spotify returned no playlist id")?;
        let sp_id = format!("{SPOTIFY_PLAYLIST_PREFIX}{id}");
        if !track_ids.is_empty() {
            let _ = self.add_tracks_to_playlist(&sp_id, track_ids).await;
        }
        Ok(sp_id)
    }

    /// Updates a Spotify playlist's title and optional description via the Web API.
    pub async fn edit_playlist(&self, raw_playlist_id: &str, title: &str, description: Option<&str>) -> Result<()> {
        let pl_id = raw_playlist_id
            .strip_prefix(SPOTIFY_PLAYLIST_PREFIX)
            .unwrap_or(raw_playlist_id);
        let mut body = json!({ "name": title.trim() });
        if let Some(desc) = description {
            body["description"] = json!(desc);
        }
        self.http
            .put(format!("https://api.spotify.com/v1/playlists/{pl_id}"))
            .bearer_auth(&self.access_token)
            .json(&body)
            .send()
            .await?
            .error_for_status()
            .context("Spotify refused editing this playlist")?;
        Ok(())
    }

    /// Unfollows (removes/deletes) a Spotify playlist via the Web API.
    pub async fn delete_playlist(&self, raw_playlist_id: &str) -> Result<()> {
        let pl_id = raw_playlist_id
            .strip_prefix(SPOTIFY_PLAYLIST_PREFIX)
            .unwrap_or(raw_playlist_id);
        self.http
            .delete(format!("https://api.spotify.com/v1/playlists/{pl_id}/followers"))
            .bearer_auth(&self.access_token)
            .send()
            .await?
            .error_for_status()
            .context("Spotify refused deleting this playlist")?;
        Ok(())
    }
}

pub(crate) fn timezone_for_country(gl: &str) -> &'static str {
    match gl.trim().to_ascii_uppercase().as_str() {
        "IN" => "Asia/Kolkata",
        "US" => "America/New_York",
        "CA" => "America/Toronto",
        "MX" => "America/Mexico_City",
        "BR" => "America/Sao_Paulo",
        "AR" => "America/Argentina/Buenos_Aires",
        "CO" => "America/Bogota",
        "GB" => "Europe/London",
        "DE" => "Europe/Berlin",
        "FR" => "Europe/Paris",
        "ES" => "Europe/Madrid",
        "IT" => "Europe/Rome",
        "NL" => "Europe/Amsterdam",
        "SE" => "Europe/Stockholm",
        "PL" => "Europe/Warsaw",
        "TR" => "Europe/Istanbul",
        "JP" => "Asia/Tokyo",
        "KR" => "Asia/Seoul",
        "SG" => "Asia/Singapore",
        "ID" => "Asia/Jakarta",
        "PH" => "Asia/Manila",
        "AU" => "Australia/Sydney",
        "NZ" => "Pacific/Auckland",
        "ZA" => "Africa/Johannesburg",
        "NG" => "Africa/Lagos",
        "EG" => "Africa/Cairo",
        "AE" => "Asia/Dubai",
        _ => "UTC",
    }
}

pub(crate) fn country_chart_query(gl: &str) -> String {
    match gl.trim().to_ascii_uppercase().as_str() {
        "US" => "Top 50 USA".into(),
        "GB" => "Top 50 United Kingdom".into(),
        "IN" => "Top 50 India".into(),
        "JP" => "Top 50 Japan".into(),
        "KR" => "Top 50 South Korea".into(),
        "BR" => "Top 50 Brazil".into(),
        "DE" => "Top 50 Germany".into(),
        "FR" => "Top 50 France".into(),
        "ES" => "Top 50 Spain".into(),
        "MX" => "Top 50 Mexico".into(),
        "CA" => "Top 50 Canada".into(),
        "AU" => "Top 50 Australia".into(),
        "NG" => "Top 50 Nigeria".into(),
        "ZA" => "Top 50 South Africa".into(),
        _ => "Viral 50 Global".into(),
    }
}

pub fn spotify_uri_from_id(raw_id: &str) -> Option<String> {
    if let Some(id) = raw_id.strip_prefix(SPOTIFY_TRACK_PREFIX) {
        (!id.is_empty()).then(|| format!("spotify:track:{id}"))
    } else if let Some(id) = raw_id.strip_prefix(SPOTIFY_ALBUM_PREFIX) {
        (!id.is_empty()).then(|| format!("spotify:album:{id}"))
    } else if let Some(id) = raw_id.strip_prefix(SPOTIFY_ARTIST_PREFIX) {
        (!id.is_empty()).then(|| format!("spotify:artist:{id}"))
    } else if let Some(id) = raw_id.strip_prefix(SPOTIFY_PLAYLIST_PREFIX) {
        (!id.is_empty()).then(|| format!("spotify:playlist:{id}"))
    } else if raw_id.starts_with("spotify:") {
        Some(raw_id.to_owned())
    } else {
        None
    }
}

pub(crate) fn parse_entity_saved(body: &Value) -> bool {
    body["data"]["lookup"]
        .as_array()
        .and_then(|arr| arr.first())
        .and_then(|row| row["data"]["saved"].as_bool())
        .unwrap_or(false)
}

fn uri_tail(uri: &str) -> Option<&str> {
    uri.rsplit(':').next().filter(|s| !s.is_empty())
}

fn parse_sources(value: &Value) -> Vec<Thumb> {
    value
        .as_array()
        .into_iter()
        .flatten()
        .filter_map(|img| {
            let url = img["url"].as_str()?.to_owned();
            let width = img["width"].as_u64().unwrap_or(300) as u32;
            let height = img["height"].as_u64().unwrap_or(300) as u32;
            Some(Thumb { url, width, height })
        })
        .collect()
}

fn parse_gql_artists(value: &Value) -> Vec<Link> {
    value
        .as_array()
        .into_iter()
        .flatten()
        .filter_map(|a| {
            let name = a["profile"]["name"]
                .as_str()
                .or_else(|| a["name"].as_str())?
                .trim()
                .to_owned();
            if name.is_empty() {
                return None;
            }
            let id = a["uri"]
                .as_str()
                .and_then(uri_tail)
                .map(|id| format!("{SPOTIFY_ARTIST_PREFIX}{id}"));
            Some(Link { name, id })
        })
        .collect()
}

fn parse_gql_track(item: &Value, fallback_thumbs: &[Thumb], fallback_album: Option<&Link>) -> Option<ModelTrack> {
    let uri = item["uri"].as_str()?;
    let id = uri_tail(uri)?;
    let title = item["name"].as_str()?.trim().to_owned();
    if title.is_empty() {
        return None;
    }
    let artists = parse_gql_artists(&item["artists"]["items"]);
    let album_obj = &item["albumOfTrack"];
    let album = album_obj["name"]
        .as_str()
        .map(|name| Link {
            name: name.to_owned(),
            id: album_obj["uri"]
                .as_str()
                .and_then(uri_tail)
                .map(|aid| format!("{SPOTIFY_ALBUM_PREFIX}{aid}")),
        })
        .or_else(|| fallback_album.cloned());
    let mut thumbs = parse_sources(&album_obj["coverArt"]["sources"]);
    if thumbs.is_empty() {
        thumbs = fallback_thumbs.to_vec();
    }
    let duration = item["duration"]["totalMilliseconds"]
        .as_u64()
        .or_else(|| item["trackDuration"]["totalMilliseconds"].as_u64())
        .map(|ms| (ms / 1000) as u32);
    let explicit = item["contentRating"]["label"]
        .as_str()
        .is_some_and(|l| l.eq_ignore_ascii_case("EXPLICIT"));
    let track_nr = item["trackNumber"].as_u64().map(|n| n as u16);

    Some(ModelTrack {
        id: format!("{SPOTIFY_TRACK_PREFIX}{id}"),
        title,
        artists,
        album,
        duration,
        thumbs,
        track_nr,
        plays: item["playcount"].as_str().and_then(|s| s.parse::<u64>().ok()),
        music_video: false,
        video: false,
        explicit,
        stands_for: None,
    })
}

fn parse_gql_album_card(data: &Value) -> Option<Card> {
    let uri = data["uri"].as_str()?;
    let id = uri_tail(uri)?;
    let title = data["name"].as_str()?.trim().to_owned();
    if title.is_empty() {
        return None;
    }
    let links = parse_gql_artists(&data["artists"]["items"]);
    let kind = data["type"].as_str().unwrap_or("ALBUM");
    let kind_label = match kind.to_uppercase().as_str() {
        "SINGLE" => "Single",
        "EP" => "EP",
        "COMPILATION" => "Compilation",
        _ => "Album",
    };
    let artist_text = links.iter().map(|l| l.name.as_str()).collect::<Vec<_>>().join(", ");
    let subtitle = if artist_text.is_empty() {
        kind_label.into()
    } else {
        format!("{kind_label} · {artist_text}")
    };
    Some(Card {
        title,
        subtitle,
        thumbs: parse_sources(&data["coverArt"]["sources"]),
        target: Target::Album(format!("{SPOTIFY_ALBUM_PREFIX}{id}")),
        round: false,
        links,
    })
}

fn parse_gql_artist_card(data: &Value) -> Option<Card> {
    let uri = data["uri"].as_str()?;
    let id = uri_tail(uri)?;
    let title = data["profile"]["name"].as_str()?.trim().to_owned();
    if title.is_empty() {
        return None;
    }
    Some(Card {
        title,
        subtitle: "Artist".into(),
        thumbs: parse_sources(&data["visuals"]["avatarImage"]["sources"]),
        target: Target::Artist(format!("{SPOTIFY_ARTIST_PREFIX}{id}")),
        round: true,
        links: Vec::new(),
    })
}

fn is_official_gql_playlist(data: &Value) -> bool {
    let owner = &data["ownerV2"]["data"];
    owner["username"]
        .as_str()
        .is_some_and(|u| u.eq_ignore_ascii_case("spotify"))
        || owner["name"]
            .as_str()
            .is_some_and(|n| n.eq_ignore_ascii_case("Spotify"))
}

fn parse_gql_playlist_card(data: &Value) -> Option<Card> {
    let uri = data["uri"].as_str()?;
    let id = uri_tail(uri)?;
    let title = data["name"].as_str()?.trim().to_owned();
    if title.is_empty() {
        return None;
    }
    let owner = data["ownerV2"]["data"]["name"]
        .as_str()
        .or_else(|| data["ownerV2"]["data"]["username"].as_str())
        .unwrap_or("Spotify");
    let count = data["content"]["totalCount"].as_u64();
    let subtitle = match count {
        Some(n) => format!("{owner} · {n} songs"),
        None => owner.to_owned(),
    };
    let mut thumbs: Vec<Thumb> = data["images"]["items"]
        .as_array()
        .and_then(|arr| arr.first())
        .map(|img| parse_sources(&img["sources"]))
        .unwrap_or_default();
    if thumbs.is_empty()
        && let Some(url) = data["attributes"]
            .as_array()
            .into_iter()
            .flatten()
            .find(|a| a["key"].as_str() == Some("image_url"))
            .and_then(|a| a["value"].as_str())
    {
        thumbs.push(Thumb { url: url.to_owned(), width: 300, height: 300 });
    }
    Some(Card {
        title,
        subtitle,
        thumbs,
        target: Target::Playlist(format!("{SPOTIFY_PLAYLIST_PREFIX}{id}")),
        round: false,
        links: Vec::new(),
    })
}

pub(crate) fn parse_pathfinder_home(body: &Value) -> HomePage {
    let sections = body["data"]["home"]["sectionContainer"]["sections"]["items"]
        .as_array()
        .cloned()
        .unwrap_or_default();
    let mut shelves = Vec::new();

    for sec in sections {
        let mut title = sec["data"]["title"]["transformedLabel"]
            .as_str()
            .or_else(|| sec["data"]["title"]["text"].as_str())
            .unwrap_or("")
            .trim()
            .to_owned();
        let items = sec["sectionItems"]["items"].as_array().cloned().unwrap_or_default();
        if title.is_empty() {
            if items.is_empty() {
                continue;
            }
            title = "Quick access".into();
        }
        let mut tracks = Vec::new();
        let mut cards = Vec::new();
        for item in items {
            let data = &item["content"]["data"];
            match data["__typename"].as_str().unwrap_or("") {
                "Track" => {
                    if let Some(t) = parse_gql_track(data, &[], None) {
                        tracks.push(t);
                    }
                }
                "Playlist" => {
                    if let Some(c) = parse_gql_playlist_card(data) {
                        cards.push(c);
                    }
                }
                "PseudoPlaylist" => {
                    let name = data["name"].as_str().unwrap_or("Liked Songs").trim().to_owned();
                    let count = data["count"].as_u64();
                    let subtitle = match count {
                        Some(n) => format!("Spotify · {n} songs"),
                        None => "Spotify Liked Songs".into(),
                    };
                    cards.push(Card {
                        title: if name.is_empty() { "Liked Songs".into() } else { name },
                        subtitle,
                        thumbs: parse_sources(&data["image"]["sources"]),
                        target: Target::Playlist(SPOTIFY_LIKED_ID.to_owned()),
                        round: false,
                        links: Vec::new(),
                    });
                }
                "Album" => {
                    if let Some(c) = parse_gql_album_card(data) {
                        cards.push(c);
                    }
                }
                "Artist" => {
                    if let Some(c) = parse_gql_artist_card(data) {
                        cards.push(c);
                    }
                }
                _ => {}
            }
        }
        if !tracks.is_empty() {
            shelves.push(Shelf {
                title,
                strapline: Some("SPOTIFY".into()),
                strap_thumb: None,
                own: false,
                kind: ShelfKind::Songs { tracks, rows: 4 },
            });
        } else if !cards.is_empty() {
            shelves.push(Shelf {
                title,
                strapline: None,
                strap_thumb: None,
                own: false,
                kind: ShelfKind::Cards(cards),
            });
        }
    }

    HomePage { chips: Vec::new(), shelves, continuation: None }
}

pub(crate) fn parse_pathfinder_search(body: &Value) -> SpotifySearchPage {
    let s = &body["data"]["searchV2"];
    let tracks = s["tracksV2"]["items"]
        .as_array()
        .into_iter()
        .flatten()
        .filter_map(|row| parse_gql_track(&row["item"]["data"], &[], None))
        .collect();
    let albums = s["albumsV2"]["items"]
        .as_array()
        .into_iter()
        .flatten()
        .filter_map(|row| parse_gql_album_card(&row["data"]))
        .collect();
    let artists = s["artists"]["items"]
        .as_array()
        .into_iter()
        .flatten()
        .filter_map(|row| parse_gql_artist_card(&row["data"]))
        .collect();
    let mut official_playlists = Vec::new();
    let mut community_playlists = Vec::new();
    for row in s["playlists"]["items"].as_array().into_iter().flatten() {
        let data = &row["data"];
        if let Some(card) = parse_gql_playlist_card(data) {
            if is_official_gql_playlist(data) {
                official_playlists.push(card);
            } else {
                community_playlists.push(card);
            }
        }
    }
    SpotifySearchPage {
        tracks,
        albums,
        artists,
        official_playlists,
        community_playlists,
    }
}

pub(crate) fn parse_pathfinder_album(id: &str, body: &Value) -> Result<Collection> {
    let alb = &body["data"]["albumUnion"];
    let title = alb["name"].as_str().context("Spotify album missing name")?.trim().to_owned();
    let thumbs = parse_sources(&alb["coverArt"]["sources"]);
    let artists = parse_gql_artists(&alb["artists"]["items"]);
    let year = alb["date"]["isoString"].as_str().and_then(|d| d.get(..4)).unwrap_or("");
    let artist_text = artists.iter().map(|a| a.name.as_str()).collect::<Vec<_>>().join(", ");
    let subtitle = if year.is_empty() { artist_text } else { format!("{artist_text} · {year}") };
    let album_link = Link { name: title.clone(), id: Some(format!("{SPOTIFY_ALBUM_PREFIX}{id}")) };

    let tracks: Vec<ModelTrack> = alb["tracksV2"]["items"]
        .as_array()
        .or_else(|| alb["tracks"]["items"].as_array())
        .into_iter()
        .flatten()
        .filter_map(|row| parse_gql_track(&row["track"], &thumbs, Some(&album_link)))
        .collect();
    let count = tracks.len() as u64;

    Ok(Collection {
        id: format!("{SPOTIFY_ALBUM_PREFIX}{id}"),
        is_album: true,
        save_id: Some(format!("{SPOTIFY_ALBUM_PREFIX}{id}")),
        saved_in_library: alb["saved"].as_bool(),
        title,
        subtitle,
        artists,
        description: None,
        thumbs,
        set_ids: Vec::new(),
        tracks,
        count: Some(count),
        owned: false,
        sorts: Vec::new(),
    })
}

pub(crate) fn parse_pathfinder_artist(id: &str, body: &Value) -> Result<ArtistPage> {
    let art = &body["data"]["artistUnion"];
    let name = art["profile"]["name"]
        .as_str()
        .context("Spotify artist missing name")?
        .trim()
        .to_owned();
    let banner = {
        let header = parse_sources(&art["visuals"]["headerImage"]["sources"]);
        if header.is_empty() {
            parse_sources(&art["visuals"]["avatarImage"]["sources"])
        } else {
            header
        }
    };
    let subscribers = art["stats"]["followers"].as_u64();
    let top = art["discography"]["topTracks"]["items"]
        .as_array()
        .into_iter()
        .flatten()
        .filter_map(|row| parse_gql_track(&row["track"], &[], None))
        .collect();
    let mut albums = Vec::new();
    let mut seen_albums = std::collections::HashSet::new();
    for key in ["albums", "singles", "popularReleasesAlbums"] {
        for group in art["discography"][key]["items"].as_array().into_iter().flatten() {
            let releases = group["releases"]["items"].as_array()
                .map(Vec::as_slice).unwrap_or_else(|| std::slice::from_ref(group));
            for rel in releases {
                if let Some(card) = parse_gql_album_card(rel)
                    && let Target::Album(ref aid) = card.target
                    && seen_albums.insert(aid.clone())
                {
                    albums.push(card);
                }
            }
        }
    }
    let similar = art["relatedContent"]["relatedArtists"]["items"]
        .as_array()
        .into_iter()
        .flatten()
        .filter_map(parse_gql_artist_card)
        .collect();
    let playlists = art["relatedContent"]["discoveredOnV2"]["items"]
        .as_array()
        .into_iter()
        .flatten()
        .filter_map(|row| parse_gql_playlist_card(&row["data"]))
        .collect();

    Ok(ArtistPage {
        id: format!("{SPOTIFY_ARTIST_PREFIX}{id}"),
        name,
        banner,
        subscribers,
        subscribed: art["saved"].as_bool().unwrap_or(false),
        channel_id: Some(format!("{SPOTIFY_ARTIST_PREFIX}{id}")),
        asked: std::time::Instant::now(),
        description: art["profile"]["biography"]["text"].as_str().map(str::to_owned),
        top,
        top_playlist: None,
        albums,
        videos: Vec::new(),
        library: Vec::new(),
        playlists,
        similar,
    })
}

fn spotify_track_to_model(track: SpotifyTrack, index: usize) -> ModelTrack {
    let sp_id = track
        .uri
        .as_deref()
        .and_then(|u| u.strip_prefix("spotify:track:"))
        .map(|id| format!("{SPOTIFY_TRACK_PREFIX}{id}"))
        .unwrap_or_else(|| format!("{SPOTIFY_TRACK_PREFIX}idx_{index}"));
    ModelTrack {
        id: sp_id,
        title: track.name,
        artists: track.artists.into_iter().map(|name| Link { name, id: None }).collect(),
        album: None,
        duration: track.duration,
        thumbs: track.art.map(|url| vec![Thumb { url, width: 300, height: 300 }]).unwrap_or_default(),
        track_nr: None,
        plays: None,
        music_video: false,
        video: false,
        explicit: false,
        stands_for: None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn pathfinder_search_separates_official_spotify_playlists() {
        let payload = json!({
            "data": {
                "searchV2": {
                    "tracksV2": {
                        "items": [{
                            "item": {
                                "data": {
                                    "uri": "spotify:track:0VjIjW4GlUZAMYd2vXMi3b",
                                    "name": "Blinding Lights",
                                    "duration": {"totalMilliseconds": 200040},
                                    "contentRating": {"label": "NONE"},
                                    "artists": {"items": [{"uri": "spotify:artist:1Xyo4u8uXC1ZmMpatF05PJ", "profile": {"name": "The Weeknd"}}]},
                                    "albumOfTrack": {"uri": "spotify:album:4yP0hdKOZPNshxUOjY0cZj", "name": "After Hours", "coverArt": {"sources": [{"url": "https://i.scdn.co/a.jpg", "width": 640, "height": 640}]}}
                                }
                            }
                        }]
                    },
                    "albumsV2": {"items": []},
                    "artists": {"items": []},
                    "playlists": {
                        "items": [
                            {"data": {"uri": "spotify:playlist:37i9dQZF1DXcBWIGoYBM5M", "name": "Today's Top Hits", "ownerV2": {"data": {"username": "spotify", "name": "Spotify"}}, "images": {"items": []}}},
                            {"data": {"uri": "spotify:playlist:user123456789012345678", "name": "Gym Mix", "ownerV2": {"data": {"username": "alex", "name": "Alex"}}, "images": {"items": []}}}
                        ]
                    }
                }
            }
        });
        let page = parse_pathfinder_search(&payload);
        assert_eq!(page.tracks.len(), 1);
        assert_eq!(page.tracks[0].id, "sp:t:0VjIjW4GlUZAMYd2vXMi3b");
        assert_eq!(page.tracks[0].duration, Some(200));
        assert_eq!(page.official_playlists.len(), 1);
        assert_eq!(page.official_playlists[0].title, "Today's Top Hits");
        assert_eq!(page.community_playlists.len(), 1);
        assert_eq!(page.community_playlists[0].title, "Gym Mix");
    }

    #[test]
    fn pathfinder_home_parses_track_and_playlist_shelves() {
        let payload = json!({
            "data": {
                "home": {
                    "sectionContainer": {
                        "sections": {
                            "items": [
                                {
                                    "data": {"title": {"transformedLabel": "Trending songs"}},
                                    "sectionItems": {
                                        "items": [{
                                            "content": {
                                                "data": {
                                                    "__typename": "Track",
                                                    "uri": "spotify:track:abc123",
                                                    "name": "Song A",
                                                    "artists": {"items": [{"uri": "spotify:artist:ar1", "profile": {"name": "Artist A"}}]},
                                                    "albumOfTrack": {"coverArt": {"sources": []}}
                                                }
                                            }
                                        }]
                                    }
                                },
                                {
                                    "data": {"title": {"transformedLabel": "Featured Charts"}},
                                    "sectionItems": {
                                        "items": [{
                                            "content": {
                                                "data": {
                                                    "__typename": "Playlist",
                                                    "uri": "spotify:playlist:pl123",
                                                    "name": "Top 50 - Global",
                                                    "ownerV2": {"data": {"name": "Spotify"}},
                                                    "images": {"items": []}
                                                }
                                            }
                                        }]
                                    }
                                }
                            ]
                        }
                    }
                }
            }
        });
        let page = parse_pathfinder_home(&payload);
        assert_eq!(page.shelves.len(), 2);
        assert_eq!(page.shelves[0].title, "Trending songs");
        assert_eq!(page.shelves[1].title, "Featured Charts");
    }

    #[test]
    fn pathfinder_uri_and_saved_status_parse_cleanly() {
        assert_eq!(spotify_uri_from_id("sp:t:abc"), Some("spotify:track:abc".into()));
        assert_eq!(spotify_uri_from_id("sp:al:def"), Some("spotify:album:def".into()));
        assert_eq!(spotify_uri_from_id("sp:ar:ghi"), Some("spotify:artist:ghi".into()));
        assert_eq!(spotify_uri_from_id("sp:pl:jkl"), Some("spotify:playlist:jkl".into()));
        assert_eq!(spotify_uri_from_id("invalid"), None);
        assert!(parse_entity_saved(&json!({ "data": { "lookup": [{ "data": { "saved": true } }] } })));
        assert!(!parse_entity_saved(&json!({ "data": { "lookup": [{ "data": { "saved": false } }] } })));
    }

    #[test]
    fn timezone_and_chart_queries_adapt_to_region() {
        assert_eq!(timezone_for_country("US"), "America/New_York");
        assert_eq!(timezone_for_country("IN"), "Asia/Kolkata");
        assert_eq!(timezone_for_country("JP"), "Asia/Tokyo");
        assert_eq!(timezone_for_country("ZZ"), "UTC");
        assert_eq!(country_chart_query("US"), "Top 50 USA");
        assert_eq!(country_chart_query("GB"), "Top 50 United Kingdom");
        assert_eq!(country_chart_query("ZZ"), "Viral 50 Global");
    }
}
