use std::{collections::HashSet, time::Duration};

use futures_util::{StreamExt, stream};
use serde::Deserialize;
use serde_json::json;

use crate::{lyric_search::words, model::Track, ytm, ytmapi::Api};

use super::{Client, Error};

const MAX_TRACKS: usize = 25;
const MAX_SUGGESTIONS: usize = 32;

#[derive(Deserialize)]
struct Proposal {
    title: String,
    artist: String,
}

#[derive(Deserialize)]
struct Proposals {
    songs: Vec<Proposal>,
}

pub async fn build(
    client: &Client,
    api: &Api,
    request: &str,
    artists: Vec<String>,
    hide_explicit: bool,
) -> Result<Vec<Track>, Error> {
    let input = json!({"request": request, "favorite_artists": artists});
    let prompt = format!(
        "Suggest up to {MAX_SUGGESTIONS} distinct real recorded songs for a playlist. Honor the request's         exclusions and use favorite artists only as optional inspiration. Give exact song titles         and the primary artist for each song. Omit any song you are unsure exists. Input: {input}"
    );
    let schema = json!({
        "type": "object", "required": ["songs"], "properties": {
            "songs": {"type": "array", "items": {"type": "object", "required": ["title", "artist"],
                "properties": {"title": {"type": "string"}, "artist": {"type": "string"}}}}
        }
    });
    let (answer, _) = client.generate_json(&prompt, schema).await?;
    let suggestions: Proposals =
        serde_json::from_value(answer).map_err(|_| Error::InvalidResponse)?;
    let mut queries = HashSet::new();
    let candidates: Vec<_> = suggestions
        .songs
        .into_iter()
        .take(MAX_SUGGESTIONS)
        .filter(|item| {
            item.title.len() <= 300
                && item.artist.len() <= 300
                && !words(&item.title).is_empty()
                && !words(&item.artist).is_empty()
                && queries.insert((words(&item.title), words(&item.artist)))
        })
        .collect();
    let mut results = stream::iter(candidates)
        .map(|item| async move {
            let query = format!("{} {}", item.title, item.artist);
            let tracks = tokio::time::timeout(
                Duration::from_secs(5),
                ytm::search_songs(api, &query, false),
            )
            .await
            .ok()?
            .ok()?;
            Some(tracks.into_iter().find(|track| {
                !track.id.is_empty() && (!hide_explicit || !track.explicit) && matches(&item, track)
            }))
        })
        .buffered(8);
    let mut seen = HashSet::new();
    let mut tracks = Vec::new();
    let mut searched = false;
    while let Some(result) = results.next().await {
        if let Some(track) = result {
            searched = true;
            if let Some(track) = track.filter(|track| seen.insert(track.id.clone())) {
                tracks.push(track);
                if tracks.len() == MAX_TRACKS {
                    break;
                }
            }
        }
    }
    if !searched && !queries.is_empty() {
        return Err(Error::Offline);
    }
    Ok(tracks)
}

fn matches(proposal: &Proposal, track: &Track) -> bool {
    let artist = words(&proposal.artist);
    !artist.is_empty()
        && words(&proposal.title) == words(&track.title)
        && track
            .artists
            .iter()
            .any(|candidate| words(&candidate.name) == artist)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::model::Link;

    #[test]
    fn requires_matching_title_and_artist() {
        let proposal = Proposal {
            title: "Tonight’s Song".into(),
            artist: "The Artist".into(),
        };
        let mut track = Track {
            title: "Tonights Song".into(),
            artists: vec![Link {
                name: "The Artist".into(),
                id: None,
            }],
            ..Default::default()
        };
        assert!(matches(&proposal, &track));
        track.title = "Tonights Song remix".into();
        assert!(!matches(&proposal, &track));
        track.title = "Tonights Song".into();
        track.artists[0].name = "Another Artist".into();
        assert!(!matches(&proposal, &track));
    }
}
