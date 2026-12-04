//! MusicBrainz (musicbrainz.org), the open music database: here only to find the official
//! soundtrack albums of a show or film by its name. Its data is free to use (CC0), and it asks
//! apps for a User-Agent that names them and for at most one request a second; Tarane makes one
//! per soundtrack search.

use serde_json::Value;
use std::time::Duration;

const SEARCH: &str = "https://musicbrainz.org/ws/2/release-group";
const USER_AGENT: &str = concat!("Tarane/", env!("CARGO_PKG_VERSION"), " ( https://github.com/manish0467/tarane )");
/// MusicBrainz's own relevance, 0–100: below this a "soundtrack" only shares a word with the search.
const MIN_SCORE: u64 = 70;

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
