use std::path::PathBuf;

use serde_json::{Value, json};

use super::*;

struct Profile(PathBuf);

impl Drop for Profile {
    fn drop(&mut self) {
        let _ = std::fs::remove_dir_all(&self.0);
    }
}

struct Callbacks;

impl SecretStore for Callbacks {
    fn get(&self, _: String) -> Option<Vec<u8>> {
        assert_eq!(std::thread::current().name(), Some("ytm-ffi"));
        None
    }
    fn set(&self, _: String, _: Vec<u8>) -> Result<(), YtmError> {
        Ok(())
    }
    fn delete(&self, _: String) {}
}

impl WebChallenge for Callbacks {
    fn begin(&self, _: u64, _: ChallengeKind) {
        panic!("unexpected challenge");
    }
    fn cancel(&self, _: u64) {}
    fn forget_sign_in(&self, _: SignInSite) {}
}

impl ClientEvents for Callbacks {
    fn on_event(&self, _: ClientEvent) {
        panic!("unexpected event");
    }
}

mod part_b;

fn test_config() -> (Profile, ClientConfig) {
    let profile =
        Profile(std::env::temp_dir().join(format!("ytm-ffi-test-{}", uuid::Uuid::new_v4())));
    let path = |name| profile.0.join(name).to_str().unwrap().to_owned();
    let config = ClientConfig {
        data_dir: path("data"),
        cache_dir: path("cache"),
        downloads_dir: path("downloads"),
        locale: "en-US".into(),
        proxy_route: ProxyRoute::Off,
    };
    (profile, config)
}

async fn open_client() -> (Profile, Arc<YtmClient>) {
    let (profile, config) = test_config();
    let client = YtmClient::open(
        config,
        Box::new(Callbacks),
        Box::new(Callbacks),
        Box::new(Callbacks),
    )
    .await
    .unwrap();
    (profile, client)
}

async fn replay(
    response: impl Fn(&str, &Value) -> Value + Send + Sync + 'static,
) -> (Profile, Arc<YtmClient>) {
    let (profile, client) = open_client().await;
    client.api.replay(move |endpoint, body| {
        assert_eq!(std::thread::current().name(), Some("ytm-ffi"));
        response(endpoint, body)
    });
    (profile, client)
}

fn row(text: &str) -> Value {
    serde_json::from_str(text).unwrap()
}

fn tabbed(renderer: &str, contents: Value) -> Value {
    json!({"contents": {(renderer): {"tabs": [{"tabRenderer": {"content": {
        "sectionListRenderer": contents
    }}}]}}})
}

fn next(token: &str) -> Value {
    json!({"nextContinuationData": {"continuation": token}})
}

#[tokio::test]
async fn open() {
    let (profile, client) = open_client().await;
    assert_eq!(client.api.locale(), locale::ENGLISH);
    assert!(profile.0.join("data").is_dir() && profile.0.join("cache").is_dir());
    assert!(profile.0.join("downloads").is_absolute());
}

#[tokio::test]
async fn home() {
    let (_profile, client) = replay(|endpoint, body| {
        assert_eq!(endpoint, "browse");
        assert_eq!(body["browseId"], "FEmusic_home");
        assert_eq!(body["params"], "mood");
        tabbed("singleColumnBrowseResultsRenderer", json!({
            "header": {"chipCloudRenderer": {"chips": [{"chipCloudChipRenderer": {"text": {"runs": [{"text": "Focus"}]}}}]}},
            "continuations": [next("HOME2")]
        }))
    }).await;
    let home = client.home(Some("mood".into())).await.unwrap();
    assert_eq!(home.chips[0].title, "Focus");
    assert_eq!(home.continuation.as_deref(), Some("HOME2"));
}

#[tokio::test]
async fn home_more() {
    let (_profile, client) = replay(|endpoint, body| {
        assert_eq!(endpoint, "browse");
        assert_eq!(body["continuation"], "HOME2");
        json!({"continuationContents": {"sectionListContinuation": {"continuations": [next("HOME3")]}}})
    }).await;
    assert_eq!(
        client
            .home_more("HOME2".into())
            .await
            .unwrap()
            .continuation
            .as_deref(),
        Some("HOME3")
    );
}

#[tokio::test]
async fn more_quick_picks() {
    let (_profile, client) = replay(|endpoint, body| {
        assert_eq!(endpoint, "next");
        assert_eq!(body["playlistId"], "RDAMVMJ7p4bzqLvCw");
        let item = row(include_str!("../../ytm-core/src/testdata/panel_item.json"));
        json!({"contents": {"singleColumnMusicWatchNextResultsRenderer": {"tabbedRenderer": {"watchNextTabbedResultsRenderer": {"tabs": [
            {"tabRenderer": {"content": {"musicQueueRenderer": {"content": {"playlistPanelRenderer": {"contents": [item]}}}}}}
        ]}}}}})
    }).await;
    let tracks = client.more_quick_picks("J7p4bzqLvCw".into()).await.unwrap();
    assert_eq!(tracks[0].title, "Resonance");
}

#[tokio::test]
async fn suggest() {
    let (_profile, client) = replay(|endpoint, body| {
        assert_eq!(endpoint, "music/get_search_suggestions");
        assert_eq!(body["input"], "lo");
        // Trimmed from the signed-in response used in core's suggestions test.
        json!({"contents": [{"searchSuggestionsSectionRenderer": {"contents": [
            {"historySuggestionRenderer": {"suggestion": {"runs": [{"text": "lo", "bold": true}, {"text": "fi beats"}]},
                "serviceEndpoint": {"feedbackEndpoint": {"feedbackToken": "tok"}},
                "navigationEndpoint": {"searchEndpoint": {"query": "lofi beats"}}}},
            {"searchSuggestionRenderer": {"suggestion": {"runs": [{"text": "lo"}, {"text": "ve songs"}]}}}
        ]}}]})
    }).await;
    let result = client.suggest("lo".into()).await.unwrap();
    assert_eq!(result.terms[0].forget.as_deref(), Some("tok"));
    assert_eq!(result.terms[1].text, "love songs");
}

#[tokio::test]
async fn search() {
    let (_profile, client) = replay(|endpoint, body| {
        assert_eq!(endpoint, "search");
        assert_eq!(body["query"], "Blinding Lights");
        let item = row(include_str!("../../ytm-core/src/testdata/search_row.json"));
        tabbed(
            "tabbedSearchResultsRenderer",
            json!({"contents": [{"musicShelfRenderer": {"contents": [item]}}]}),
        )
    })
    .await;
    let result = client
        .clone()
        .search("Blinding Lights".into(), SearchScope::Everywhere)
        .await
        .unwrap();
    assert_eq!(result.tracks[0].id, "_l3v7ZyJZUI");
    assert!(matches!(
        client
            .search("Blinding Lights".into(), SearchScope::Library)
            .await,
        Err(YtmError::SignInRequired)
    ));
}

fn collection(header: Value, shelf: Value) -> Value {
    let mut response = tabbed(
        "twoColumnBrowseResultsRenderer",
        json!({"contents": [{"musicResponsiveHeaderRenderer": header}]}),
    );
    response["contents"]["twoColumnBrowseResultsRenderer"]["secondaryContents"] =
        json!({"sectionListRenderer": {"contents": [shelf]}});
    response
}

#[tokio::test]
async fn album() {
    let (_profile, client) = replay(|endpoint, body| {
        assert_eq!(endpoint, "browse");
        assert_eq!(body["browseId"], "MPREb_x");
        let item = row(include_str!("../../ytm-core/src/testdata/album_row.json"));
        collection(json!({"title": {"runs": [{"text": "After Hours"}]}, "buttons": [
            {"musicPlayButtonRenderer": {"playNavigationEndpoint": {"watchPlaylistEndpoint": {"playlistId": "OLAK5uy_x"}}}}
        ]}), json!({"musicShelfRenderer": {"contents": [item]}}))
    }).await;
    let album = client.album("MPREb_x".into()).await.unwrap();
    assert_eq!(album.save_id.as_deref(), Some("OLAK5uy_x"));
    assert_eq!(album.entries[0].track.title, "Alone Again");
}

fn playlist_row(set_id: &str) -> Value {
    let mut item = row(include_str!(
        "../../ytm-core/src/testdata/playlist_row.json"
    ));
    item["musicResponsiveListItemRenderer"]["playlistItemData"]["playlistSetVideoId"] =
        json!(set_id);
    item
}

async fn playlist_client() -> (Profile, Arc<YtmClient>) {
    replay(|endpoint, body| {
        assert_eq!(endpoint, "browse");
        if body["continuation"] == "NEXT" {
            return json!({"continuationContents": {"musicPlaylistShelfContinuation": {"contents": [playlist_row("entry-2")]}}});
        }
        assert_eq!(body["browseId"], "VLPLx");
        collection(json!({"title": {"runs": [{"text": "Official Videos"}]}}), json!({"musicPlaylistShelfRenderer": {"contents": [
            playlist_row("entry-1"),
            {"continuationItemRenderer": {"continuationEndpoint": {"continuationCommand": {"token": "NEXT"}}}}
        ]}}))
    }).await
}

#[tokio::test]
async fn playlist() {
    let (_profile, client) = playlist_client().await;
    let result = client.playlist("PLx".into()).await.unwrap();
    assert_eq!(
        result.collection.entries[0].set_video_id.as_deref(),
        Some("entry-1")
    );
    assert!(result.continuation.is_some());
}

#[tokio::test]
async fn playlist_more() {
    let (_profile, client) = playlist_client().await;
    let result = client.clone().playlist("PLx".into()).await.unwrap();
    let cursor = result.continuation.unwrap();
    let (_other_profile, other) = open_client().await;
    assert!(matches!(
        other.playlist_more(cursor.clone()).await,
        Err(YtmError::InvalidArgument)
    ));
    let more = client.playlist_more(cursor).await.unwrap();
    assert_eq!(
        more.entries[0].track.id,
        result.collection.entries[0].track.id
    );
    assert_eq!(more.entries[0].set_video_id.as_deref(), Some("entry-2"));
    assert!(more.continuation.is_none());
}

#[tokio::test]
async fn artist() {
    let (_profile, client) = replay(|endpoint, body| {
        assert_eq!(endpoint, "browse");
        assert_eq!(body["browseId"], "UCa");
        json!({"header": {"musicImmersiveHeaderRenderer": {"title": {"runs": [{"text": "Ashe"}]}}}})
    })
    .await;
    assert_eq!(client.artist("UCa".into()).await.unwrap().name, "Ashe");
}

#[tokio::test]
async fn resolve_stream() {
    let (_profile, client) = replay(|endpoint, body| {
        assert_eq!(endpoint, "visionos/player");
        assert_eq!(body["videoId"], "JH398xAYpZA");
        json!({"streamingData": {"adaptiveFormats": [
            {"itag": 251, "url": "https://example.test/audio?expire=1234", "contentLength": "100", "approxDurationMs": "12000",
             "mimeType": "audio/webm", "loudnessDb": -2.0}
        ]}})
    }).await;
    let result = client
        .resolve_stream("JH398xAYpZA".into(), StreamQuality::Standard)
        .await
        .unwrap();
    assert_eq!(result.itag, Some(251));
    assert_eq!(result.mime.as_deref(), Some("audio/webm"));
    assert_eq!(result.expires_at_ms, Some(1_234_000));
    assert_eq!(result.loudness_db, Some(-2.0));
    assert_eq!(result.duration_ms, Some(12_000));
    assert_eq!(result.headers["User-Agent"], innertube::UA);
}

#[test]
fn hls_manifest_expiry_and_metadata() {
    let info = StreamInfo::from(AudioSource::Hls(innertube::HlsStream {
        manifest_url: "https://example.test/api/manifest/expire/1234/itag/234/index.m3u8".into(),
        itag: 234,
        segments: vec![],
        duration_ms: 19_040,
        loudness_db: None,
    }));
    assert!(matches!(info.source, StreamSource::Hls { .. }));
    assert_eq!(info.expires_at_ms, Some(1_234_000));
    assert_eq!(info.itag, Some(234));
    assert_eq!(info.mime.as_deref(), Some("application/vnd.apple.mpegurl"));
}

type ProgressLog = Arc<std::sync::Mutex<Vec<(u64, Option<u64>)>>>;

struct Progress(ProgressLog);

impl DownloadProgress for Progress {
    fn progress(&self, done: u64, total: Option<u64>) {
        self.0.lock().unwrap().push((done, total));
    }
}

#[tokio::test]
async fn recorded_player_download_is_tagged_and_published() {
    // Same minimal collection of MP4 atoms as the desktop tagging test.
    use tokio::io::{AsyncReadExt, AsyncWriteExt};
    use ytm_core::{downloads, model};

    let mut mvhd = [&b"\0\0\0\x6cmvhd"[..], &[0; 100]].concat();
    mvhd[20..24].copy_from_slice(&1000u32.to_be_bytes());
    let audio = [
        &b"\0\0\0\x14ftypdash\0\0\0\0M4A "[..],
        b"\0\0\0\x74moov",
        &mvhd,
        b"\0\0\0\x08mdat",
    ]
    .concat();
    let size = audio.len();
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let url = format!("http://{}/audio", listener.local_addr().unwrap());
    let server = tokio::spawn(async move {
        let (mut socket, _) = listener.accept().await.unwrap();
        let mut request = [0; 4096];
        assert!(socket.read(&mut request).await.unwrap() > 0);
        socket
            .write_all(
                format!("HTTP/1.1 200 OK\r\nContent-Length: {size}\r\nConnection: close\r\n\r\n")
                    .as_bytes(),
            )
            .await
            .unwrap();
        socket.write_all(&audio).await.unwrap();
    });
    let (profile, client) = replay(move |endpoint, _| {
        assert_eq!(endpoint, "visionos/player");
        json!({"streamingData": {"adaptiveFormats": [{
            "itag": 140, "url": url, "contentLength": size.to_string(), "loudnessDb": -2.0
        }]}})
    })
    .await;
    let path = profile.0.join("track.m4a");
    let track = model::Track {
        id: "JH398xAYpZA".into(),
        title: "Track title".into(),
        artists: vec![model::Link {
            name: "Artist name".into(),
            id: None,
        }],
        album: Some(model::Link {
            name: "Album name".into(),
            id: None,
        }),
        ..Default::default()
    };
    let data = Arc::new(std::sync::Mutex::new(vec![]));
    let info = client
        .download_track(
            track.into(),
            path.to_string_lossy().into(),
            Box::new(Progress(data.clone())),
        )
        .await
        .unwrap();
    server.await.unwrap();
    assert_eq!(info.loudness_db, Some(-2.0));
    let track = downloads::from_tags("JH398xAYpZA", &path);
    assert_eq!(track.title, "Track title");
    assert_eq!(track.artist_line(), "Artist name");
    assert_eq!(track.album.unwrap().name, "Album name");
    assert_eq!(
        data.lock().unwrap().last(),
        Some(&(size as u64, Some(size as u64)))
    );
    assert!(!std::fs::read_dir(&profile.0).unwrap().any(|file| {
        file.unwrap()
            .path()
            .extension()
            .is_some_and(|x| x == "part")
    }));
}

#[tokio::test]
async fn recognition_of_silence_does_not_contact_shazam() {
    let (_profile, client) = open_client().await;
    assert!(
        client
            .recognize(48_000, vec![0; 48_000 * 2])
            .await
            .unwrap()
            .is_none()
    );
}

#[tokio::test]
async fn spotify_library_requires_the_spotify_session() {
    let (_profile, client) = open_client().await;
    assert!(matches!(
        client.spotify_playlists().await,
        Err(YtmError::SignInRequired)
    ));
}

#[test]
fn spotify_ytm_cache_persists_and_prunes_oldest() {
    let dir = std::env::temp_dir().join(format!("ytm-sp-cache-{}", uuid::Uuid::new_v4()));
    let _ = std::fs::create_dir_all(&dir);
    let path = dir.join("spotify_ytm_cache.json");
    let mut map = HashMap::new();
    map.insert(
        "sp:t:old".into(),
        SpotifyYtmCacheEntry { video_id: "vid_old".into(), title: "Old".into(), artist: "A".into(), duration: Some(180), ts: 10 },
    );
    map.insert(
        "sp:t:mid".into(),
        SpotifyYtmCacheEntry { video_id: "vid_mid".into(), title: "Mid".into(), artist: "B".into(), duration: Some(200), ts: 20 },
    );
    map.insert(
        "sp:t:new".into(),
        SpotifyYtmCacheEntry { video_id: "vid_new".into(), title: "New".into(), artist: "C".into(), duration: Some(210), ts: 30 },
    );
    prune_spotify_ytm_cache(&mut map, 2);
    assert!(!map.contains_key("sp:t:old"));
    assert_eq!(map.len(), 2);
    save_spotify_ytm_cache(&path, &map);
    let reloaded = load_spotify_ytm_cache(&path);
    assert_eq!(reloaded.get("sp:t:new").map(|e| e.video_id.as_str()), Some("vid_new"));
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn score_ytm_candidate_penalizes_wrong_versions() {
    let make = |title: &str, artist: &str, duration: u32| ytm_core::model::Track {
        id: "id".into(),
        title: title.into(),
        artists: vec![ytm_core::model::Link { name: artist.into(), id: None }],
        duration: Some(duration),
        ..Default::default()
    };
    let studio = make("Blinding Lights", "The Weeknd", 200);
    let live = make("Blinding Lights (Live)", "The Weeknd", 202);
    let slowed = make("Blinding Lights (Slowed + Reverb)", "The Weeknd", 205);
    let remix = make("Blinding Lights (Remix)", "The Weeknd", 200);
    let artists = vec!["The Weeknd".to_string()];

    let s_studio = score_ytm_candidate("Blinding Lights", &artists, Some(200), &studio);
    assert!(s_studio < score_ytm_candidate("Blinding Lights", &artists, Some(200), &live));
    assert!(s_studio < score_ytm_candidate("Blinding Lights", &artists, Some(200), &slowed));
    assert!(s_studio < score_ytm_candidate("Blinding Lights", &artists, Some(200), &remix));
    // If the Spotify track itself is a live version, don't penalize "live".
    let s_live_wanted = score_ytm_candidate("Blinding Lights (Live)", &artists, Some(202), &live);
    assert!(s_live_wanted < 20);
}
