//! Finding a song by a line of its lyrics. YouTube Music's song search already matches
//! lyrics; this checks its top answers against their lyrics and finds the line that was
//! meant, so the right song can lead and show the words it was found by.

/// How much of what was typed a passage has to hold, in order, to count as the line meant.
pub const MATCH: f32 = 0.6;

/// Words without case, accents' neighbours or punctuation: "Tonight's" and "tonights" match.
pub(crate) fn words(text: &str) -> Vec<String> {
    text.to_lowercase()
        .replace(['\u{2019}', '\u{2018}', '\''], "")
        .split(|c: char| !c.is_alphanumeric())
        .filter(|w| !w.is_empty())
        .map(str::to_owned)
        .collect()
}

/// How many of `a`'s words appear in `b`, in order (their longest common subsequence).
fn in_order(a: &[String], b: &[String]) -> usize {
    let mut row = vec![0usize; b.len() + 1];
    for x in a {
        let mut diagonal = 0;
        for (j, y) in b.iter().enumerate() {
            let above = row[j + 1];
            row[j + 1] = if x == y { diagonal + 1 } else { above.max(row[j]) };
            diagonal = above;
        }
    }
    row[b.len()]
}

/// The passage of `lyrics` (one line, or two or three running on) that best holds `query`,
/// with how much of it (0..1). `None` when the query has no words or the lyrics none of them.
/// Of passages that hold it equally well the shortest wins, so the line shown is tight.
pub fn find_line(lyrics: &str, query: &str) -> Option<(f32, String)> {
    let wanted = words(query);
    if wanted.is_empty() {
        return None;
    }
    let lines: Vec<(&str, Vec<String>)> = lyrics.lines().map(str::trim).filter(|l| !l.is_empty()).map(|l| (l, words(l))).collect();
    let mut best: Option<(usize, usize, Vec<&str>)> = None;
    for start in 0..lines.len() {
        let mut joined = Vec::new();
        for span in 0..3.min(lines.len() - start) {
            joined.extend(lines[start + span].1.iter().cloned());
            let found = in_order(&wanted, &joined);
            let better = match &best {
                None => found > 0,
                Some((f, s, _)) => found > *f || (found == *f && span + 1 < *s),
            };
            if better {
                best = Some((found, span + 1, lines[start..=start + span].iter().map(|(l, _)| *l).collect()));
            }
        }
    }
    best.map(|(found, _, passage)| (found as f32 / wanted.len() as f32, passage.join(" / ")))
}

/// How many of the top answers have their lyrics checked, and how long each may take.
const CHECKED: usize = 6;
const CHECK_TIMEOUT: std::time::Duration = std::time::Duration::from_secs(8);

/// A song found by its lyrics, with the passage it was found by when its lyrics hold it.
pub struct Hit {
    pub track: crate::model::Track,
    pub line: Option<String>,
}

/// Songs for a line of lyrics: YouTube Music's song search for it, with the top answers'
/// lyrics (from YouTube Music's Lyrics tab, signed out) checked for the line. Those that
/// hold it lead, best match first; the rest follow in YouTube Music's order.
pub async fn search(api: &crate::ytmapi::Api, query: &str, auth: bool) -> anyhow::Result<Vec<Hit>> {
    let tracks = crate::ytm::search_songs(api, query, auth).await?;
    let checks = futures_util::future::join_all(tracks.iter().take(CHECKED).map(|t| async move {
        let text = tokio::time::timeout(CHECK_TIMEOUT, crate::ytm::lyrics(api, &t.id)).await.ok()?.ok()??;
        find_line(&text, query).filter(|(score, _)| *score >= MATCH)
    }))
    .await;
    let mut hits: Vec<(f32, usize, Hit)> = tracks
        .into_iter()
        .enumerate()
        .map(|(i, track)| {
            let found = checks.get(i).cloned().flatten();
            (found.as_ref().map_or(0.0, |f| f.0), i, Hit { track, line: found.map(|f| f.1) })
        })
        .collect();
    hits.sort_by(|a, b| b.0.total_cmp(&a.0).then(a.1.cmp(&b.1)));
    Ok(hits.into_iter().map(|(_, _, hit)| hit).collect())
}

#[cfg(test)]
mod tests {
    use super::*;

    const SONG: &str = "Is this the real life?\nIs this just fantasy?\nCaught in a landslide\n\nNo escape from reality\nOpen your eyes";

    #[test]
    fn finds_a_line_over_line_breaks_and_punctuation() {
        let (score, line) = find_line(SONG, "is this the real life is this just fantasy").unwrap();
        assert_eq!(score, 1.0);
        assert_eq!(line, "Is this the real life? / Is this just fantasy?");
        let (score, line) = find_line(SONG, "No escape from reality").unwrap();
        assert_eq!((score, line.as_str()), (1.0, "No escape from reality"));
    }

    #[test]
    fn a_misremembered_line_still_matches_mostly() {
        let (score, line) = find_line(SONG, "caught in the landslide").unwrap();
        assert!(score >= MATCH && score < 1.0, "{score}");
        assert_eq!(line, "Caught in a landslide");
        assert!(find_line(SONG, "hello darkness my old friend").map_or(true, |(s, _)| s < MATCH));
        assert!(find_line(SONG, "?!").is_none());
    }

    #[test]
    fn apostrophes_and_case_dont_matter() {
        let (score, _) = find_line("Tonight’s gonna be a good night", "TONIGHTS gonna be a good night").unwrap();
        assert_eq!(score, 1.0);
    }
}
