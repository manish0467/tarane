use ytm_core::{model, ytm};

#[derive(Debug, uniffi::Record)]
pub struct Thumb {
    pub url: String,
    pub width: u32,
    pub height: u32,
}

impl From<model::Thumb> for Thumb {
    fn from(value: model::Thumb) -> Self {
        Self {
            url: value.url,
            width: value.width,
            height: value.height,
        }
    }
}

#[derive(Debug, uniffi::Record)]
pub struct Link {
    pub name: String,
    pub id: Option<String>,
}

impl From<model::Link> for Link {
    fn from(value: model::Link) -> Self {
        Self {
            name: value.name,
            id: value.id,
        }
    }
}

#[derive(Debug, uniffi::Record)]
pub struct Track {
    pub id: String,
    pub title: String,
    pub artists: Vec<Link>,
    pub album: Option<Link>,
    pub duration: Option<u32>,
    pub thumbs: Vec<Thumb>,
    pub track_nr: Option<u16>,
    pub plays: Option<u64>,
    pub music_video: bool,
    pub video: bool,
    pub explicit: bool,
    pub stands_for: Option<String>,
}

impl From<model::Track> for Track {
    fn from(value: model::Track) -> Self {
        Self {
            id: value.id,
            title: value.title,
            artists: value.artists.into_iter().map(Into::into).collect(),
            album: value.album.map(Into::into),
            duration: value.duration,
            thumbs: value.thumbs.into_iter().map(Into::into).collect(),
            track_nr: value.track_nr,
            plays: value.plays,
            music_video: value.music_video,
            video: value.video,
            explicit: value.explicit,
            stands_for: value.stands_for,
        }
    }
}

impl From<Track> for model::Track {
    fn from(t: Track) -> Self {
        let link = |l: Link| model::Link {
            name: l.name,
            id: l.id,
        };
        Self {
            id: t.id,
            title: t.title,
            artists: t.artists.into_iter().map(link).collect(),
            album: t.album.map(link),
            duration: t.duration,
            thumbs: t
                .thumbs
                .into_iter()
                .map(|t| model::Thumb {
                    url: t.url,
                    width: t.width,
                    height: t.height,
                })
                .collect(),
            track_nr: t.track_nr,
            plays: t.plays,
            music_video: t.music_video,
            video: t.video,
            explicit: t.explicit,
            stands_for: t.stands_for,
        }
    }
}

#[derive(Debug, uniffi::Record)]
pub struct Card {
    pub title: String,
    pub subtitle: String,
    pub thumbs: Vec<Thumb>,
    pub target: Target,
    pub round: bool,
    pub links: Vec<Link>,
}

impl From<model::Card> for Card {
    fn from(value: model::Card) -> Self {
        Self {
            title: value.title,
            subtitle: value.subtitle,
            thumbs: value.thumbs.into_iter().map(Into::into).collect(),
            target: value.target.into(),
            round: value.round,
            links: value.links.into_iter().map(Into::into).collect(),
        }
    }
}

#[derive(Debug, uniffi::Record)]
pub struct Shelf {
    pub title: String,
    pub strapline: Option<String>,
    pub strap_thumb: Option<String>,
    pub own: bool,
    pub kind: ShelfKind,
}

impl From<model::Shelf> for Shelf {
    fn from(value: model::Shelf) -> Self {
        Self {
            title: value.title,
            strapline: value.strapline,
            strap_thumb: value.strap_thumb,
            own: value.own,
            kind: value.kind.into(),
        }
    }
}

#[derive(Debug, uniffi::Record)]
pub struct Chip {
    pub title: String,
    pub params: Option<String>,
    pub selected: bool,
}

impl From<model::Chip> for Chip {
    fn from(value: model::Chip) -> Self {
        Self {
            title: value.title,
            params: value.params,
            selected: value.selected,
        }
    }
}

#[derive(Debug, uniffi::Record)]
pub struct Collection {
    pub id: String,
    pub is_album: bool,
    pub save_id: Option<String>,
    pub title: String,
    pub subtitle: String,
    pub artists: Vec<Link>,
    pub description: Option<String>,
    pub thumbs: Vec<Thumb>,
    pub count: Option<u64>,
    pub owned: bool,
    pub sorts: Vec<PlaylistSort>,
    pub entries: Vec<PlaylistEntry>,
}

impl From<model::Collection> for Collection {
    fn from(value: model::Collection) -> Self {
        Self {
            id: value.id,
            is_album: value.is_album,
            save_id: value.save_id,
            title: value.title,
            subtitle: value.subtitle,
            artists: value.artists.into_iter().map(Into::into).collect(),
            description: value.description,
            thumbs: value.thumbs.into_iter().map(Into::into).collect(),
            count: value.count,
            owned: value.owned,
            sorts: Vec::new(),
            entries: entries(value.tracks, value.set_ids),
        }
    }
}

#[derive(Debug, uniffi::Record)]
pub struct PlaylistSort {
    pub name: String,
    pub on: bool,
    pub manual: bool,
    pub token: std::sync::Arc<crate::PlaylistSortToken>,
}

#[derive(Debug, uniffi::Record)]
pub struct ArtistPage {
    pub id: String,
    pub name: String,
    pub banner: Vec<Thumb>,
    pub subscribers: Option<u64>,
    pub subscribed: bool,
    pub channel_id: Option<String>,
    pub description: Option<String>,
    pub top: Vec<Track>,
    pub top_playlist: Option<String>,
    pub albums: Vec<Card>,
    pub videos: Vec<Card>,
    pub library: Vec<Card>,
    pub playlists: Vec<Card>,
    pub similar: Vec<Card>,
}

impl From<model::ArtistPage> for ArtistPage {
    fn from(value: model::ArtistPage) -> Self {
        Self {
            id: value.id,
            name: value.name,
            banner: value.banner.into_iter().map(Into::into).collect(),
            subscribers: value.subscribers,
            subscribed: value.subscribed,
            channel_id: value.channel_id,
            description: value.description,
            top: value.top.into_iter().map(Into::into).collect(),
            top_playlist: value.top_playlist,
            albums: value.albums.into_iter().map(Into::into).collect(),
            videos: value.videos.into_iter().map(Into::into).collect(),
            library: value.library.into_iter().map(Into::into).collect(),
            playlists: value.playlists.into_iter().map(Into::into).collect(),
            similar: value.similar.into_iter().map(Into::into).collect(),
        }
    }
}

#[derive(Debug, uniffi::Record)]
pub struct HomePage {
    pub chips: Vec<Chip>,
    pub shelves: Vec<Shelf>,
    pub continuation: Option<String>,
}

impl From<ytm::HomePage> for HomePage {
    fn from(value: ytm::HomePage) -> Self {
        Self {
            chips: value.chips.into_iter().map(Into::into).collect(),
            shelves: value.shelves.into_iter().map(Into::into).collect(),
            continuation: value.continuation,
        }
    }
}

#[derive(Debug, uniffi::Record)]
pub struct Suggestion {
    pub text: String,
    pub forget: Option<String>,
}

impl From<ytm::Suggestion> for Suggestion {
    fn from(value: ytm::Suggestion) -> Self {
        Self {
            text: value.text,
            forget: value.forget,
        }
    }
}

#[derive(Debug, uniffi::Enum)]
pub enum Target {
    Song { track: Track },
    Album { id: String },
    Playlist { id: String },
    Artist { id: String },
}

impl From<model::Target> for Target {
    fn from(value: model::Target) -> Self {
        match value {
            model::Target::Song(track) => Self::Song {
                track: track.into(),
            },
            model::Target::Album(id) => Self::Album { id },
            model::Target::Playlist(id) => Self::Playlist { id },
            model::Target::Artist(id) => Self::Artist { id },
        }
    }
}

#[derive(Debug, uniffi::Enum)]
pub enum ShelfKind {
    Cards { cards: Vec<Card> },
    Songs { tracks: Vec<Track>, rows: u32 },
}

impl From<model::ShelfKind> for ShelfKind {
    fn from(value: model::ShelfKind) -> Self {
        match value {
            model::ShelfKind::Cards(cards) => Self::Cards {
                cards: cards.into_iter().map(Into::into).collect(),
            },
            model::ShelfKind::Songs { tracks, rows } => Self::Songs {
                tracks: tracks.into_iter().map(Into::into).collect(),
                rows: rows as u32,
            },
        }
    }
}

#[derive(Debug, uniffi::Record)]
pub struct PlaylistEntry {
    pub track: Track,
    pub set_video_id: Option<String>,
}

pub(crate) fn entries(
    tracks: Vec<model::Track>,
    set_ids: Vec<Option<String>>,
) -> Vec<PlaylistEntry> {
    let mut ids = set_ids.into_iter();
    tracks
        .into_iter()
        .map(|track| PlaylistEntry {
            track: track.into(),
            set_video_id: ids.next().flatten(),
        })
        .collect()
}

#[derive(Debug, uniffi::Record)]
pub struct Suggestions {
    pub terms: Vec<Suggestion>,
    pub hits: Vec<Card>,
}

#[derive(Clone, Copy, Debug, uniffi::Enum)]
pub enum SearchScope {
    Everywhere,
    Library,
    Uploads,
}

/// A show's or film's soundtracks: official soundtrack albums first, then playlists of its songs.
#[derive(Debug, uniffi::Record)]
pub struct Soundtracks {
    pub query: String,
    pub albums: Vec<Card>,
    pub playlists: Vec<Card>,
}

#[derive(Debug, uniffi::Record)]
pub struct SearchResults {
    pub query: String,
    pub scope: SearchScope,
    pub tracks: Vec<Track>,
    pub videos: Vec<Track>,
    pub albums: Vec<Card>,
    pub artists: Vec<Card>,
    pub playlists: Vec<Card>,
    pub community: Vec<Card>,
    pub podcasts: Vec<Card>,
    pub episodes: Vec<Track>,
    pub scoped_cards: Vec<Card>,
}
