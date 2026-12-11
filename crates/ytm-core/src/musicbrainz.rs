//! MusicBrainz (musicbrainz.org), the open music database: here only to find the official
//! soundtrack albums of a show or film by its name. Its data is free to use (CC0), and it asks
//! apps for a User-Agent that names them and for at most one request a second; Tarane makes one
//! per soundtrack search.

use serde_json::Value;
use std::time::Duration;

const SEARCH: &str = "https://musicbrainz.org/ws/2/release-group";
const RECORDING_SEARCH: &str = "https://musicbrainz.org/ws/2/recording";
const USER_AGENT: &str = concat!("Tarane/", env!("CARGO_PKG_VERSION"), " ( https://github.com/manish0467/tarane )");
/// MusicBrainz's own relevance, 0–100: below this a "soundtrack" only shares a word with the search.
const MIN_SCORE: u64 = 70;
/// A recording must be this close before its credits and release are trusted: a cover or a
/// different song with a similar name isn't evidence about this one.
const MIN_RECORDING_SCORE: u64 = 80;

/// An official soundtrack album, as MusicBrainz lists it.
#[derive(Clone, Debug, PartialEq)]
pub struct Soundtrack {
    pub title: String,
    /// Who it's credited to, as written ("Various Artists", the composer, …).
    pub artist: String,
    pub year: Option<u16>,
}

/// The soundtrack albums MusicBrainz has for `name` (a show or a film), best first.
pub async fn soundtracks(http: &reqwest::Client, name: &str, limit: usize) -> anyhow::Result<Vec<Soundtrack>> {
    let answer: Value = http
        .get(SEARCH)
        .query(&[("query", lucene_query(name).as_str()), ("fmt", "json"), ("limit", "25")])
        .header(reqwest::header::USER_AGENT, USER_AGENT)
        .timeout(Duration::from_secs(10))
        .send()
        .await?
        .error_for_status()?
        .json()
        .await?;
    Ok(parse(&answer, limit))
}

/// A recording MusicBrainz documents: its credits, and the release and album it came out on.
#[derive(Clone, Debug, PartialEq)]
pub struct Recording {
    pub title: String,
    pub artist: String,
    pub album: Option<String>,
    pub release: Option<String>,
    pub year: Option<u16>,
    /// Who contributed to the recording, as MusicBrainz credits them.
    pub credits: Vec<String>,
}

/// MusicBrainz's recording for [title] by [artist], when one matches clearly. An ambiguous
/// answer (a cover, or several close matches) is None rather than the wrong song's metadata.
pub async fn recording(http: &reqwest::Client, title: &str, artist: &str) -> anyhow::Result<Option<Recording>> {
    let query = format!("recording:({}) AND artist:({})", escape(title), escape(artist));
    let answer: Value = http
        .get(RECORDING_SEARCH)
        .query(&[("query", query.as_str()), ("fmt", "json"), ("limit", "5")])
        .header(reqwest::header::USER_AGENT, USER_AGENT)
        .timeout(Duration::from_secs(10))
        .send()
        .await?
        .error_for_status()?
        .json()
        .await?;
    Ok(parse_recording(&answer, title, artist))
}

fn parse_recording(answer: &Value, title: &str, artist: &str) -> Option<Recording> {
    let wanted_title = crate::lyric_search::words(title);
    let wanted_artist = crate::lyric_search::words(artist);
    let mut best: Option<(u64, Recording)> = None;
    for entry in answer["recordings"].as_array().into_iter().flatten() {
        let score = entry["score"].as_u64().unwrap_or(0);
        if score < MIN_RECORDING_SCORE {
            continue;
        }
        let found_title = entry["title"].as_str().unwrap_or_default();
        if crate::lyric_search::words(found_title) != wanted_title {
            continue;
        }
        let credits: Vec<String> = entry["artist-credit"]
            .as_array()
            .into_iter()
            .flatten()
            .map(|c| format!("{}{}", c["name"].as_str().unwrap_or_default(), c["joinphrase"].as_str().unwrap_or_default()))
            .map(|name| name.trim().to_owned())
            .filter(|name| !name.is_empty())
            .collect();
        if !credits.iter().any(|name| crate::lyric_search::words(name) == wanted_artist) {
            continue;
        }
        let releases: Vec<&Value> = entry["releases"].as_array().into_iter().flatten().collect();
        let dated = releases.iter().find(|release| release["date"].as_str().is_some());
        let release = dated.and_then(|release| release["title"].as_str()).map(str::to_owned);
        let album = dated
            .and_then(|release| release["release-group"]["title"].as_str().or_else(|| release["title"].as_str()))
            .map(str::to_owned);
        let year = dated
            .and_then(|release| release["date"].as_str())
            .and_then(|date| date.get(..4))
            .and_then(|year| year.parse().ok());
        let recording = Recording {
            title: found_title.to_owned(),
            artist: credits.first().cloned().unwrap_or_default(),
            album,
            release,
            year,
            credits,
        };
        if best.as_ref().is_none_or(|(best_score, _)| score > *best_score) {
            best = Some((score, recording));
        }
    }
    best.map(|(_, recording)| recording)
}

/// The search: release groups whose title has every word typed, and that MusicBrainz marks as
/// soundtracks.
fn lucene_query(name: &str) -> String {
    let words: Vec<String> = name.split_whitespace().map(escape).filter(|w| !w.is_empty()).collect();
    format!("releasegroup:({}) AND secondarytype:soundtrack", words.join(" AND "))
}

/// A word with Lucene's special characters escaped, so a title like "9-1-1" or "M*A*S*H" is searched as written.
fn escape(word: &str) -> String {
    let mut out = String::with_capacity(word.len());
    for c in word.chars() {
        if "+-&|!(){}[]^\"~*?:\\/".contains(c) {
            out.push('\\');
        }
        out.push(c);
    }
    out
}

fn parse(answer: &Value, limit: usize) -> Vec<Soundtrack> {
    let mut seen = std::collections::HashSet::new();
    answer["release-groups"]
        .as_array()
        .into_iter()
        .flatten()
        .filter(|g| g["score"].as_u64().unwrap_or(0) >= MIN_SCORE)
        .filter_map(|g| {
            let title = g["title"].as_str()?.trim().to_owned();
            let artist = g["artist-credit"]
                .as_array()
                .into_iter()
                .flatten()
                .map(|c| format!("{}{}", c["name"].as_str().unwrap_or_default(), c["joinphrase"].as_str().unwrap_or_default()))
                .collect::<String>()
                .trim()
                .to_owned();
            let year = g["first-release-date"].as_str().and_then(|d| d.get(..4)).and_then(|y| y.parse().ok());
            Some(Soundtrack { title, artist, year })
        })
        // The same album is often listed again (a deluxe or a vinyl release group).
        .filter(|s| seen.insert(s.title.to_lowercase()))
        .take(limit)
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn the_search_wants_every_word_and_a_soundtrack() {
        assert_eq!(lucene_query("Stranger  Things"), "releasegroup:(Stranger AND Things) AND secondarytype:soundtrack");
        assert_eq!(lucene_query("9-1-1"), r"releasegroup:(9\-1\-1) AND secondarytype:soundtrack");
    }

    #[test]
    fn a_recording_is_kept_only_when_title_and_artist_match_clearly() {
        let answer = json!({ "recordings": [
            { "score": 95, "title": "Rain Song", "artist-credit": [{ "name": "Arijit Singh", "joinphrase": "" }],
              "releases": [{ "title": "Rain Song - Single", "date": "2019-05-01", "release-group": { "title": "Rain Song" } }] },
            { "score": 99, "title": "Rain Song", "artist-credit": [{ "name": "Some Cover Band", "joinphrase": "" }] },
            { "score": 99, "title": "Rain Song (Live)", "artist-credit": [{ "name": "Arijit Singh", "joinphrase": "" }] }
        ]});
        let found = parse_recording(&answer, "Rain Song", "Arijit Singh").unwrap();
        assert_eq!(found.title, "Rain Song");
        assert_eq!(found.album.as_deref(), Some("Rain Song"));
        assert_eq!(found.release.as_deref(), Some("Rain Song - Single"));
        assert_eq!(found.year, Some(2019));
        assert_eq!(found.credits, ["Arijit Singh"]);
        assert_eq!(parse_recording(&answer, "Other Song", "Arijit Singh"), None);
        assert_eq!(parse_recording(&answer, "Rain Song", "Someone Else"), None);
    }

    #[test]
    fn soundtracks_are_read_best_first_without_repeats_or_weak_matches() {
        let answer = json!({ "release-groups": [
            { "score": 100, "title": "Stranger Things (Soundtrack from the Netflix Series)", "first-release-date": "2022-07-01",
              "artist-credit": [{ "name": "Various Artists", "joinphrase": "" }] },
            { "score": 98, "title": "Stranger Things, Vol. 1", "first-release-date": "2016-08-12",
              "artist-credit": [{ "name": "Kyle Dixon", "joinphrase": " & " }, { "name": "Michael Stein", "joinphrase": "" }] },
            { "score": 95, "title": "stranger things, vol. 1", "first-release-date": "2017" },
            { "score": 40, "title": "Things Unrelated" }
        ]});
        assert_eq!(parse(&answer, 10), vec![
            Soundtrack { title: "Stranger Things (Soundtrack from the Netflix Series)".into(), artist: "Various Artists".into(), year: Some(2022) },
            Soundtrack { title: "Stranger Things, Vol. 1".into(), artist: "Kyle Dixon & Michael Stein".into(), year: Some(2016) },
        ]);
    }
}
