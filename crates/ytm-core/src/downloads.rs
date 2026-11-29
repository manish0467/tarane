//! Metadata and cover art for downloaded songs.

use std::path::Path;

use crate::lyrics::{LyricsSet, Provider};
use crate::model::Track;

/// What a downloaded file's lyrics tag holds.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum FileLyrics {
    /// Timed lyrics as LRC, where the source has timing; plain words where it doesn't.
    Synced,
    Plain,
    Off,
}

impl FileLyrics {
    pub const ALL: [Self; 3] = [Self::Synced, Self::Plain, Self::Off];

    pub fn key(self) -> &'static str {
        match self {
            Self::Synced => "synced",
            Self::Plain => "plain",
            Self::Off => "off",
        }
    }

    pub fn from_key(key: &str) -> Self {
        Self::ALL.into_iter().find(|m| m.key() == key).unwrap_or(Self::Synced)
    }
}

/// A song downloaded before the index kept its details: title, artists and album from
/// the file's tags, else the file's name.
pub fn from_tags(id: &str, path: &Path) -> Track {
    let tag = mp4ameta::Tag::read_from_path(path).ok();
    let name = path.file_stem().map(|s| s.to_string_lossy().into_owned()).unwrap_or_else(|| id.to_owned());
    let link = |name: &str| crate::model::Link { name: name.to_owned(), id: None };
    Track {
        id: id.to_owned(),
        title: tag.as_ref().and_then(|t| t.title()).map(str::to_owned).unwrap_or(name),
        artists: tag.as_ref().map(|t| t.artists().map(link).collect()).unwrap_or_default(),
        album: tag.as_ref().and_then(|t| t.album()).map(link),
        track_nr: tag.as_ref().and_then(|t| t.track_number()),
        explicit: tag.as_ref().is_some_and(|t| t.advisory_rating() == Some(mp4ameta::AdvisoryRating::Explicit)),
        ..Default::default()
    }
}

/// What a file's lyrics tag holds: the `source`'s lyrics, as the setting says, timed
/// `shift_ms` later than the source has them.
pub fn tag_text(set: &LyricsSet, source: Option<Provider>, mode: FileLyrics, shift_ms: i32) -> Option<String> {
    let l = set.get(source?)?;
    let text = match mode {
        FileLyrics::Synced => crate::lyrics::to_lrc(l, shift_ms),
        FileLyrics::Plain => crate::lyrics::plain_words(l),
        FileLyrics::Off => return None,
    };
    (!text.trim().is_empty()).then_some(text)
}

pub fn tag(path: &Path, t: &Track, cover: Option<Vec<u8>>) -> anyhow::Result<()> {
    let mut tag = mp4ameta::Tag::read_from_path(path)?;
    tag.set_title(&t.title);
    for (i, a) in t.artists.iter().enumerate() {
        if i == 0 {
            tag.set_artist(&a.name);
        } else {
            tag.add_artist(&a.name);
        }
    }
    if let Some(a) = t.artists.first() {
        tag.set_album_artist(&a.name);
    }
    if let Some(album) = &t.album {
        tag.set_album(&album.name);
    }
    if let Some(n) = t.track_nr {
        tag.set_track_number(n);
    }
    // The "E" other players show too.
    if t.explicit {
        tag.set_advisory_rating(mp4ameta::AdvisoryRating::Explicit);
    }
    let img = cover.and_then(|c| match c.get(..4) {
        Some([0xff, 0xd8, ..]) => Some(mp4ameta::Img::jpeg(c)),
        Some([0x89, b'P', b'N', b'G']) => Some(mp4ameta::Img::png(c)),
        _ => None,
    });
    if let Some(img) = img {
        tag.set_artwork(img);
    }
    tag.write_to_path(path)?;
    Ok(())
}

pub fn cover(path: &Path) -> Option<Vec<u8>> {
    let tag = mp4ameta::Tag::read_from_path(path).inspect_err(|e| log::debug!("no cover from {}: {e}", path.display())).ok()?;
    tag.artwork().map(|img| img.data.to_vec())
}

pub fn write_lyrics(audio: &Path, want: Option<String>) {
    // Written to a copy that then takes the file's place, as a download is: a write cut
    // short (the app quit, the disk full) leaves the song as it was, not half moved along.
    let part = audio.with_extension("m4a.lyrics.part");
    let written = (|| -> anyhow::Result<()> {
        let mut tag = mp4ameta::Tag::read_from_path(audio)?;
        if tag.lyrics() == want.as_deref() {
            return Ok(());
        }
        match &want {
            Some(w) => tag.set_lyrics(w),
            None => tag.remove_lyrics(),
        }
        std::fs::copy(audio, &part)?;
        tag.write_to_path(&part)?;
        std::fs::rename(&part, audio)?;
        Ok(())
    })();
    if let Err(e) = written {
        let _ = std::fs::remove_file(&part);
        log::warn!("couldn't tag the lyrics of {}: {e:#}", audio.display());
    }
}

mod transfer;
pub use transfer::{IncompleteAudio, fetch};
