use std::collections::HashMap;
use std::sync::Mutex;

use tokio::sync::mpsc;

use super::*;
use ytm_core::webmusic::Session;

#[derive(Default, Clone)]
struct MemorySecrets(Arc<Mutex<HashMap<String, Vec<u8>>>>);

impl SecretStore for MemorySecrets {
    fn get(&self, name: String) -> Option<Vec<u8>> {
        self.0.lock().unwrap().get(&name).cloned()
    }
    fn set(&self, name: String, value: Vec<u8>) -> Result<(), YtmError> {
        self.0.lock().unwrap().insert(name, value);
        Ok(())
    }
    fn delete(&self, name: String) {
        self.0.lock().unwrap().remove(&name);
    }
}

enum BrowserEvent {
    Begin(u64, ChallengeKind),
    Cancel(u64),
    Forget(SignInSite),
}

struct Browser(mpsc::UnboundedSender<BrowserEvent>);

impl WebChallenge for Browser {
    fn begin(&self, id: u64, kind: ChallengeKind) {
        let _ = self.0.send(BrowserEvent::Begin(id, kind));
    }
    fn cancel(&self, id: u64) {
        let _ = self.0.send(BrowserEvent::Cancel(id));
    }
    fn forget_sign_in(&self, site: SignInSite) {
        let _ = self.0.send(BrowserEvent::Forget(site));
    }
}

async fn browser_client() -> (
    Profile,
    Arc<YtmClient>,
    MemorySecrets,
    mpsc::UnboundedReceiver<BrowserEvent>,
) {
    let (profile, config) = test_config();
    let (send, receive) = mpsc::unbounded_channel();
    let secrets = MemorySecrets::default();
    let client = YtmClient::open(
        config,
        Box::new(secrets.clone()),
        Box::new(Browser(send)),
        Box::new(Callbacks),
    )
    .await
    .unwrap();
    (profile, client, secrets, receive)
}

fn cookie(value: &str) -> ChallengeOutcome {
    ChallengeOutcome::Cookie {
        cookie: value.into(),
    }
}

#[tokio::test]
async fn sign_in() {
    let (_profile, client, secrets, mut browser) = browser_client().await;
    let (warming, mut warmed) = mpsc::unbounded_channel();
    client.api.replay(move |endpoint, _| match endpoint {
        "webmusic/session" => {
            json!(r#"{"USER_SESSION_ID":"test-user","SESSION_INDEX":"2","datasyncId":"900||111"}"#)
        }
        "webmusic/premium" => {
            warming.send(()).unwrap();
            json!(false)
        }
        _ => panic!("unexpected endpoint {endpoint}"),
    });

    let google = tokio::spawn(client.clone().sign_in(SignInSite::Google));
    let Some(BrowserEvent::Begin(id, ChallengeKind::Google)) = browser.recv().await else {
        panic!("Google challenge did not start")
    };
    client
        .clone()
        .complete_challenge(id, cookie("SAPISID=test-value"))
        .await
        .unwrap();
    assert_eq!(google.await.unwrap().unwrap(), SignInResult::SignedIn);
    assert_eq!(client.api.account().unwrap().channel(), Some("900"));
    assert_eq!(secrets.0.lock().unwrap().len(), 1);
    tokio::time::timeout(std::time::Duration::from_secs(2), warmed.recv())
        .await
        .unwrap()
        .unwrap();

    let spotify = tokio::spawn(client.clone().sign_in(SignInSite::Spotify));
    let Some(BrowserEvent::Begin(id, ChallengeKind::Spotify)) = browser.recv().await else {
        panic!("Spotify challenge did not start")
    };
    client
        .clone()
        .complete_challenge(id, cookie("test-spotify"))
        .await
        .unwrap();
    assert_eq!(spotify.await.unwrap().unwrap(), SignInResult::SignedIn);
    assert_eq!(
        secrets
            .get(ytm_core::transfer::SPOTIFY_SECRET.into())
            .as_deref(),
        Some(&b"test-spotify"[..])
    );
}

#[tokio::test]
async fn sign_out() {
    let (_profile, client, secrets, mut browser) = browser_client().await;
    assert!(
        client
            .api
            .sign_in_persisted(Session::new("SAPISID=test-value".into(), 0, None))
    );
    client.premium_status().set(true).unwrap();
    let signup = tokio::spawn(client.clone().sign_in(SignInSite::Google));
    let Some(BrowserEvent::Begin(id, ChallengeKind::Google)) = browser.recv().await else {
        panic!("challenge did not start")
    };
    client.clone().sign_out(SignInSite::Google).await.unwrap();
    assert!(
        matches!(browser.recv().await, Some(BrowserEvent::Cancel(cancelled)) if cancelled == id)
    );
    assert!(matches!(
        browser.recv().await,
        Some(BrowserEvent::Forget(SignInSite::Google))
    ));
    assert_eq!(signup.await.unwrap().unwrap(), SignInResult::Cancelled);
    assert!(client.api.account().is_none());
    assert!(secrets.0.lock().unwrap().is_empty());
    assert_eq!(client.premium_status().get(), None);
    assert!(matches!(
        client.complete_challenge(id, cookie("late")).await,
        Err(YtmError::InvalidArgument)
    ));
}

#[tokio::test]
async fn complete_challenge() {
    let (_profile, client, _secrets, mut browser) = browser_client().await;
    let signup = tokio::spawn(client.clone().sign_in(SignInSite::Google));
    let Some(BrowserEvent::Begin(id, ChallengeKind::Google)) = browser.recv().await else {
        panic!("challenge did not start")
    };
    assert!(matches!(
        client
            .clone()
            .complete_challenge(id + 1000, ChallengeOutcome::Cancelled)
            .await,
        Err(YtmError::InvalidArgument)
    ));
    client
        .clone()
        .complete_challenge(id, ChallengeOutcome::Cancelled)
        .await
        .unwrap();
    assert_eq!(signup.await.unwrap().unwrap(), SignInResult::Cancelled);
    assert!(matches!(
        client
            .complete_challenge(id, ChallengeOutcome::Cancelled)
            .await,
        Err(YtmError::InvalidArgument)
    ));
}

async fn signed(
    response: impl Fn(&str, &Value) -> Value + Send + Sync + 'static,
) -> (Profile, Arc<YtmClient>) {
    let (profile, client) = replay(move |endpoint, body| {
        if endpoint == "webmusic/premium" {
            json!(false)
        } else {
            response(endpoint, body)
        }
    })
    .await;
    assert!(
        client
            .api
            .sign_in_persisted(Session::new("SAPISID=test-value".into(), 0, None))
    );
    (profile, client)
}

#[tokio::test]
async fn account() {
    let (_profile, client) = signed(|endpoint, _| {
        assert_eq!(endpoint, "account/account_menu");
        json!({"activeAccountHeaderRenderer": {"accountName": {"runs": [{"text": "Ada"}]}, "accountPhoto": {
            "thumbnails": [{"url": "https://example.test/ada"}]
        }}})
    }).await;
    let result = client.account().await.unwrap().unwrap();
    assert_eq!(result.name.as_deref(), Some("Ada"));
    assert_eq!(result.photo.as_deref(), Some("https://example.test/ada"));
}

#[tokio::test]
async fn channels() {
    let (_profile, client) = signed(|endpoint, _| {
        assert_eq!(endpoint, "account/accounts_list");
        // Same selectActiveIdentity tokens as the core switcher fixtures.
        json!({"items": [
            {"accountItem": {"accountName": {"simpleText": "Ada"}, "isSelected": true,
              "serviceEndpoint": {"selectActiveIdentityEndpoint": {"supportedTokens": [
                  {"datasyncIdToken": {"datasyncIdToken": "111||"}}
              ]}}}},
            {"accountItem": {"accountName": {"simpleText": "Ada Records"}, "accountByline": {"simpleText": "@ada"},
              "serviceEndpoint": {"selectActiveIdentityEndpoint": {"supportedTokens": [
                  {"datasyncIdToken": {"datasyncIdToken": "900||111"}}, {"pageIdToken": {"pageId": "900"}}
              ]}}}}
        ]})
    }).await;
    let current_epoch = client.api.epoch();
    let result = client.channels().await.unwrap();
    assert_eq!(result.list.len(), 2);
    assert_eq!(result.list[1].page_id.as_deref(), Some("900"));
    assert_eq!(result.current, None);
    assert_eq!(result.epoch, current_epoch);
}

#[tokio::test]
async fn switch_channel() {
    let (_profile, client) = signed(|endpoint, _| panic!("unexpected endpoint {endpoint}")).await;
    let epoch = client.api.epoch();
    let old = client.premium_status();
    old.set(true).unwrap();
    let new = client
        .clone()
        .switch_channel(Some("900".into()), epoch)
        .await
        .unwrap();
    assert_eq!(new, epoch + 1);
    assert_eq!(client.api.account().unwrap().channel(), Some("900"));
    assert!(!Arc::ptr_eq(&old, &client.premium_status()));
    assert!(matches!(
        client.switch_channel(None, epoch).await,
        Err(YtmError::AccountChanged)
    ));
}

#[tokio::test]
async fn library() {
    let (_profile, client) = signed(|endpoint, body| {
        assert_eq!(endpoint, "browse");
        if body["browseId"] == "FEmusic_library_corpus_artists" {
            return tabbed("singleColumnBrowseResultsRenderer", json!({"contents": []}));
        }
        assert!(body["continuation"].is_string());
        json!({"continuationContents": {"sectionListContinuation": {"contents": [
            {"gridRenderer": {"items": [{"musicTwoRowItemRenderer": {
                "title": {"runs": [{"text": "Saved"}]},
                "navigationEndpoint": {"browseEndpoint": {"browseId": "VLa",
                    "browseEndpointContextSupportedConfigs": {"browseEndpointContextMusicConfig": {"pageType": "MUSIC_PAGE_TYPE_PLAYLIST"}}}}
            }}]}}
        ]}}})
    }).await;
    let library = client.library().await.unwrap();
    assert_eq!(library.playlists[0].title, "Saved");
    assert!(!library.playlists_failed && !library.albums_failed && !library.artists_failed);
}

#[tokio::test]
async fn history() {
    let (_profile, client) = signed(|endpoint, body| {
        assert_eq!(endpoint, "browse");
        assert_eq!(body["browseId"], "FEmusic_history");
        let track = row(include_str!(
            "../../../ytm-core/src/testdata/search_row.json"
        ));
        tabbed(
            "singleColumnBrowseResultsRenderer",
            json!({"contents": [{"musicShelfRenderer": {"contents": [track, track]}}]}),
        )
    })
    .await;
    let tracks = client.history().await.unwrap();
    assert_eq!(tracks.len(), 1);
    assert_eq!(tracks[0].id, "_l3v7ZyJZUI");
}

#[tokio::test]
async fn uploads() {
    let (_profile, client) = signed(|endpoint, body| {
        assert_eq!(endpoint, "browse");
        assert_eq!(body["browseId"], "FEmusic_library_privately_owned_tracks");
        let track = row(include_str!(
            "../../../ytm-core/src/testdata/upload_row.json"
        ));
        tabbed(
            "singleColumnBrowseResultsRenderer",
            json!({"contents": [{"musicShelfRenderer": {"contents": [track]}}]}),
        )
    })
    .await;
    assert_eq!(
        client.uploads().await.unwrap()[0].title,
        "A Sky Full Of Stars"
    );
}

#[tokio::test]
async fn song_rating() {
    let (_profile, client) = signed(|endpoint, body| {
        assert_eq!(endpoint, "next");
        assert_eq!(body["videoId"], "FDpg6FxVQZU");
        json!({"playerOverlays": {"playerOverlayRenderer": {"actions": [
            {"likeButtonRenderer": {"target": {"videoId": "different00"}, "likeStatus": "DISLIKE"}},
            {"likeButtonRenderer": {"target": {"videoId": "FDpg6FxVQZU"}, "likeStatus": "LIKE"}}
        ]}}})
    })
    .await;
    assert_eq!(
        client.song_rating("FDpg6FxVQZU".into()).await.unwrap(),
        Some(SongRating::Like)
    );
}

#[tokio::test]
async fn like() {
    let (_profile, client) = signed(|endpoint, body| {
        assert_eq!(endpoint, "like/like");
        assert_eq!(body["target"]["videoId"], "FDpg6FxVQZU");
        json!({})
    })
    .await;
    assert_eq!(client.like("FDpg6FxVQZU".into(), true).await.unwrap(), None);
}

#[tokio::test]
async fn save_collection() {
    let (_profile, client) = signed(|endpoint, body| {
        assert_eq!(endpoint, "like/removelike");
        assert_eq!(body["target"]["playlistId"], "OLAK5uy_x");
        json!({})
    })
    .await;
    client
        .save_collection("OLAK5uy_x".into(), false)
        .await
        .unwrap();
}

#[tokio::test]
async fn create_playlist() {
    let (_profile, client) = signed(|endpoint, body| {
        assert_eq!(endpoint, "playlist/create");
        assert_eq!(body["title"], "Mix");
        assert_eq!(body["privacyStatus"], "PRIVATE");
        assert_eq!(body["videoIds"], json!(["FDpg6FxVQZU"]));
        json!({"playlistId": "PLx"})
    })
    .await;
    assert_eq!(
        client
            .create_playlist("<Mix>".into(), vec!["FDpg6FxVQZU".into()])
            .await
            .unwrap(),
        "PLx"
    );
}

#[tokio::test]
async fn add_to_playlist() {
    let (_profile, client) = signed(|endpoint, body| {
        assert_eq!(endpoint, "browse/edit_playlist");
        let action = &body["actions"][0];
        assert_eq!(action["addedVideoId"], "FDpg6FxVQZU");
        if action["dedupeOption"] == "DEDUPE_OPTION_CHECK" {
            json!({"status": "STATUS_FAILED", "actions": [{"dedupeOption": "DEDUPE_OPTION_SKIP"}]})
        } else {
            assert_eq!(action["dedupeOption"], "DEDUPE_OPTION_DROP_DUPLICATE");
            json!({"status": "STATUS_SUCCEEDED"})
        }
    })
    .await;
    let track = ytm_core::model::Track {
        id: "FDpg6FxVQZU".into(),
        ..Default::default()
    }
    .into();
    let AddResult::Duplicates { tracks } = client
        .clone()
        .add_to_playlist("PLx".into(), vec![track], DuplicatePolicy::Ask)
        .await
        .unwrap()
    else {
        panic!("server offered to add duplicates")
    };
    assert!(matches!(
        client
            .add_to_playlist("PLx".into(), tracks, DuplicatePolicy::Skip)
            .await
            .unwrap(),
        AddResult::Added
    ));
}

#[tokio::test]
async fn remove_from_playlist() {
    let (_profile, client) = signed(|endpoint, body| {
        assert_eq!(endpoint, "browse/edit_playlist");
        assert_eq!(body["actions"], json!([{"action": "ACTION_REMOVE_VIDEO", "removedVideoId": "FDpg6FxVQZU", "setVideoId": "entry2"}]));
        json!({"status": "STATUS_SUCCEEDED"})
    }).await;
    client
        .remove_from_playlist(
            "PLx".into(),
            vec![PlaylistRemoval {
                video_id: "FDpg6FxVQZU".into(),
                set_video_id: "entry2".into(),
            }],
        )
        .await
        .unwrap();
}

#[tokio::test]
async fn move_in_playlist() {
    let (_profile, client) = signed(|endpoint, body| {
        assert_eq!(endpoint, "browse/edit_playlist");
        assert_eq!(body["actions"], json!([{"action": "ACTION_MOVE_VIDEO_BEFORE", "setVideoId": "entry2", "movedSetVideoIdSuccessor": "entry1"}]));
        json!({"status": "STATUS_SUCCEEDED"})
    }).await;
    client
        .move_in_playlist("PLx".into(), "entry2".into(), Some("entry1".into()))
        .await
        .unwrap();
}

#[tokio::test]
async fn sort_playlist() {
    let (_profile, client) = signed(|endpoint, body| {
        if endpoint == "browse" {
            return collection(json!({"title": {"runs": [{"text": "My Playlist"}]}}), json!({
                "musicPlaylistShelfRenderer": {"contents": [], "header": {"musicSideAlignedItemRenderer": {"startItems": [
                    {"sortFilterSubMenuRenderer": {"subMenuItems": [{"title": "Newest first", "serviceEndpoint": {
                        "playlistEditEndpoint": {"actions": [{"action": "ACTION_SET_PLAYLIST_VIDEO_ORDER", "playlistVideoOrder": 1}]}
                    }}]}}
                ]}}}
            }));
        }
        assert_eq!(endpoint, "browse/edit_playlist");
        assert_eq!(body["playlistId"], "PLx");
        assert_eq!(body["actions"][0]["playlistVideoOrder"], 1);
        json!({"status": "STATUS_SUCCEEDED"})
    }).await;
    let playlist = client.clone().playlist("PLx".into()).await.unwrap();
    let token = playlist.collection.sorts[0].token.clone();
    assert!(matches!(
        client
            .clone()
            .sort_playlist("other".into(), token.clone())
            .await,
        Err(YtmError::InvalidArgument)
    ));
    client
        .clone()
        .sort_playlist("PLx".into(), token.clone())
        .await
        .unwrap();
    client
        .clone()
        .switch_channel(None, client.api.epoch())
        .await
        .unwrap();
    assert!(matches!(
        client.sort_playlist("PLx".into(), token).await,
        Err(YtmError::AccountChanged)
    ));
}

#[tokio::test]
async fn subscribe() {
    let (_profile, client) = signed(|endpoint, body| {
        assert_eq!(endpoint, "subscription/subscribe");
        assert_eq!(body["channelIds"], json!(["UCa"]));
        json!({"status": "STATUS_SUCCEEDED"})
    })
    .await;
    client.subscribe("UCa".into(), true).await.unwrap();
}

#[tokio::test]
async fn high_quality_uses_standard_while_the_solver_is_cold() {
    let (_profile, client) = signed(|endpoint, _| {
        assert_eq!(endpoint, "visionos/player");
        json!({"streamingData": {"adaptiveFormats": [
            {"itag": 251, "url": "https://example.test/audio", "contentLength": "100"}
        ]}})
    })
    .await;
    client.premium_status().set(true).unwrap();
    assert_eq!(
        client
            .resolve_stream("FDpg6FxVQZU".into(), StreamQuality::High)
            .await
            .unwrap()
            .itag,
        Some(251)
    );
}

async fn serves_probes(
    statuses: Vec<Option<&'static str>>,
) -> (String, tokio::task::JoinHandle<()>) {
    use tokio::io::{AsyncReadExt, AsyncWriteExt};
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let url = format!("http://{}/audio", listener.local_addr().unwrap());
    let serve = tokio::spawn(async move {
        for status in statuses {
            let (mut stream, _) = listener.accept().await.unwrap();
            let mut request = Vec::new();
            while !request.ends_with(b"\r\n\r\n") {
                request.push(stream.read_u8().await.unwrap());
            }
            let request = String::from_utf8(request).unwrap().to_ascii_lowercase();
            assert!(request.contains("\r\nrange: bytes=1048576-1048576\r\n"));
            if let Some(status) = status {
                stream
                    .write_all(
                        format!(
                            "HTTP/1.1 {status}\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                        )
                        .as_bytes(),
                    )
                    .await
                    .unwrap();
            } else {
                // Hold the connection open without a response until the client times out.
                let mut abandoned = Vec::new();
                stream.read_to_end(&mut abandoned).await.unwrap();
            }
        }
    });
    (url, serve)
}

#[tokio::test]
async fn successful_range_probe_is_shared_by_later_resolves() {
    let (url, serve) = serves_probes(vec![Some("206 Partial Content")]).await;
    let (_profile, client) = replay(move |endpoint, _| {
        assert_eq!(endpoint, "visionos/player");
        json!({"streamingData": {"adaptiveFormats": [
            {"itag": 251, "url": url, "contentLength": "1048577"}
        ]}})
    })
    .await;
    for _ in 0..2 {
        assert_eq!(
            client
                .clone()
                .resolve_stream("FDpg6FxVQZU".into(), StreamQuality::Standard)
                .await
                .unwrap()
                .itag,
            Some(251)
        );
    }
    assert_eq!(client.range_status().get(), Some(&true));
    serve.await.unwrap();
}

#[tokio::test]
async fn failed_range_probe_makes_later_resolves_start_with_hls() {
    use std::sync::atomic::{AtomicUsize, Ordering};
    let (url, serve) = serves_probes(vec![Some("403 Forbidden")]).await;
    let progressive_calls = Arc::new(AtomicUsize::new(0));
    let progressive = progressive_calls.clone();
    let (_profile, client) = replay(move |endpoint, _| match endpoint {
        "visionos/player" => {
            progressive.fetch_add(1, Ordering::Relaxed);
            json!({"streamingData": {"adaptiveFormats": [
                {"itag": 251, "url": url, "contentLength": "1048577"}
            ]}})
        }
        "visionos/hls" => json!({
            "manifestUrl": "https://example.test/itag/234/index.m3u8",
            "mediaPlaylist": "#EXTM3U\n#EXTINF:7.0,\nhttps://example.test/segment\n#EXT-X-ENDLIST\n"
        }),
        _ => panic!("unexpected endpoint {endpoint}"),
    })
    .await;
    for _ in 0..2 {
        let stream = client
            .clone()
            .resolve_stream("FDpg6FxVQZU".into(), StreamQuality::Standard)
            .await
            .unwrap();
        assert!(matches!(stream.source, StreamSource::Hls { .. }));
        assert_eq!(stream.itag, Some(234));
    }
    assert_eq!(progressive_calls.load(Ordering::Relaxed), 1);
    assert_eq!(client.range_status().get(), Some(&false));
    serve.await.unwrap();
}

#[tokio::test]
async fn timed_out_range_probe_uses_hls_without_caching() {
    let (url, serve) = serves_probes(vec![None, Some("206 Partial Content")]).await;
    let (_profile, client) = signed(move |endpoint, _| match endpoint {
        "visionos/player" => json!({"streamingData": {"adaptiveFormats": [
            {"itag": 251, "url": url, "contentLength": "1048577"}
        ]}}),
        "visionos/hls" => json!({
            "manifestUrl": "https://example.test/itag/234/index.m3u8",
            "mediaPlaylist": "#EXTM3U\n#EXTINF:7.0,\nhttps://example.test/segment\n#EXT-X-ENDLIST\n"
        }),
        _ => panic!("unexpected endpoint {endpoint}"),
    })
    .await;
    let first = client
        .clone()
        .resolve_stream("FDpg6FxVQZU".into(), StreamQuality::Standard)
        .await
        .unwrap();
    assert!(matches!(first.source, StreamSource::Hls { .. }));
    assert_eq!(client.range_status().get(), None);
    let second = client
        .clone()
        .resolve_stream("FDpg6FxVQZU".into(), StreamQuality::Standard)
        .await
        .unwrap();
    assert!(matches!(second.source, StreamSource::Progressive { .. }));
    assert_eq!(client.range_status().get(), Some(&true));
    serve.await.unwrap();
}

#[tokio::test]
async fn network_changed_clears_range_decisions_and_isolates_old_probes() {
    let (_profile, client) = open_client().await;
    for cached in [false, true] {
        client.range_status().set(cached).unwrap();
        client.network_changed();
        assert_eq!(client.range_status().get(), None);
    }

    let old_probe = client.range_status();
    client.network_changed();
    old_probe.set(false).unwrap();
    assert_eq!(client.range_status().get(), None);
}

#[tokio::test]
async fn report_play_signed_out_returns_none() {
    let (_profile, client) = open_client().await;
    assert!(client.report_play("gIhejm0k3dU".into()).await.unwrap().is_none());
}

#[tokio::test]
async fn report_play_and_watchtime() {
    let calls = Arc::new(Mutex::new(Vec::<(String, Value)>::new()));
    let seen = calls.clone();
    let (_profile, client) = signed(move |endpoint, body| {
        seen.lock().unwrap().push((endpoint.to_owned(), body.clone()));
        match endpoint {
            "jsc/sts" => json!(20767),
            "player" => json!({
                "playbackTracking": {
                    "videostatsPlaybackUrl": {"baseUrl": "https://music.youtube.com/api/stats/playback"},
                    "videostatsWatchtimeUrl": {"baseUrl": "https://music.youtube.com/api/stats/watchtime"},
                    "videostatsScheduledFlushWalltimeSeconds": [10, 20, 30],
                    "videostatsDefaultFlushIntervalSeconds": 40
                }
            }),
            "get_signed_in" => Value::Null,
            _ => panic!("unexpected endpoint {endpoint}"),
        }
    })
    .await;

    let report = client
        .clone()
        .report_play("gIhejm0k3dU".into())
        .await
        .unwrap()
        .expect("signed-in play report");
    assert_eq!(report.flush_at_seconds, vec![10, 20, 30]);
    assert_eq!(report.flush_every_seconds, 40);

    client
        .clone()
        .report_watchtime(report.handle.clone(), 0.0, 10.0, 10.0, false)
        .await
        .unwrap();
    client
        .clone()
        .report_watchtime(report.handle, 10.0, 25.0, 25.0, true)
        .await
        .unwrap();

    let recorded = calls.lock().unwrap();
    assert_eq!(recorded[1].0, "player");
    assert_eq!(recorded[1].1["videoId"], "gIhejm0k3dU");
    assert_eq!(
        recorded[1].1["playbackContext"]["contentPlaybackContext"]["signatureTimestamp"],
        20767
    );

    assert_eq!(recorded[2].0, "get_signed_in");
    assert_eq!(recorded[2].1["url"], "https://music.youtube.com/api/stats/playback");
    assert_eq!(recorded[2].1["query"]["ver"], "2");
    assert_eq!(recorded[2].1["query"]["c"], "WEB_REMIX");
    let cpn = recorded[2].1["query"]["cpn"].as_str().unwrap().to_owned();
    assert_eq!(cpn.len(), 16);

    assert_eq!(recorded[3].0, "get_signed_in");
    assert_eq!(recorded[3].1["url"], "https://music.youtube.com/api/stats/watchtime");
    assert_eq!(recorded[3].1["query"]["cpn"], cpn);
    assert_eq!(recorded[3].1["query"]["st"], "0.000");
    assert_eq!(recorded[3].1["query"]["et"], "10.000");
    assert_eq!(recorded[3].1["query"]["cmt"], "10.000");
    assert_eq!(recorded[3].1["query"]["rt"], "10.000");
    assert_eq!(recorded[3].1["query"]["state"], "playing");
    assert!(recorded[3].1["query"].get("final").is_none());

    assert_eq!(recorded[4].0, "get_signed_in");
    assert_eq!(recorded[4].1["query"]["st"], "10.000");
    assert_eq!(recorded[4].1["query"]["et"], "25.000");
    assert_eq!(recorded[4].1["query"]["state"], "paused");
    assert_eq!(recorded[4].1["query"]["final"], "1");
}

#[tokio::test]
async fn report_watchtime_rejects_after_sign_out() {
    let (_profile, client) = signed(|endpoint, _| match endpoint {
        "jsc/sts" => json!(20767),
        "player" => json!({
            "playbackTracking": {
                "videostatsPlaybackUrl": {"baseUrl": "https://music.youtube.com/api/stats/playback"},
                "videostatsWatchtimeUrl": {"baseUrl": "https://music.youtube.com/api/stats/watchtime"}
            }
        }),
        "get_signed_in" => Value::Null,
        _ => panic!("unexpected endpoint {endpoint}"),
    })
    .await;

    let report = client
        .clone()
        .report_play("gIhejm0k3dU".into())
        .await
        .unwrap()
        .unwrap();
    client.clone().sign_out(SignInSite::Google).await.unwrap();

    assert!(matches!(
        client
            .report_watchtime(report.handle, 0.0, 5.0, 5.0, true)
            .await,
        Err(YtmError::AccountChanged)
    ));
}

#[tokio::test]
async fn report_play_and_watchtime_validate_destinations() {
    for bad_playback in [
        "http://music.youtube.com/api/stats/playback",
        "https://evil.example/api/stats/playback",
    ] {
        let calls = Arc::new(Mutex::new(Vec::<String>::new()));
        let seen = calls.clone();
        let bad_url = bad_playback.to_owned();
        let (_profile, client) = signed(move |endpoint, _| {
            seen.lock().unwrap().push(endpoint.to_owned());
            match endpoint {
                "jsc/sts" => json!(20767),
                "player" => json!({
                    "playbackTracking": {
                        "videostatsPlaybackUrl": {"baseUrl": bad_url},
                        "videostatsWatchtimeUrl": {"baseUrl": "https://s.youtube.com/api/stats/watchtime"}
                    }
                }),
                "get_signed_in" => Value::Null,
                _ => panic!("unexpected endpoint {endpoint}"),
            }
        })
        .await;

        assert!(
            client.report_play("gIhejm0k3dU".into()).await.is_err(),
            "expected invalid playback URL to fail: {bad_playback}"
        );
        assert!(
            !calls.lock().unwrap().iter().any(|e| e == "get_signed_in"),
            "invalid playback URL must fail before get_signed_in dispatch"
        );
    }

    for bad_watchtime in [
        "http://s.youtube.com/api/stats/watchtime",
        "https://evil.example/api/stats/watchtime",
    ] {
        let calls = Arc::new(Mutex::new(Vec::<(String, Value)>::new()));
        let seen = calls.clone();
        let bad_url = bad_watchtime.to_owned();
        let (_profile, client) = signed(move |endpoint, body| {
            seen.lock().unwrap().push((endpoint.to_owned(), body.clone()));
            match endpoint {
                "jsc/sts" => json!(20767),
                "player" => json!({
                    "playbackTracking": {
                        "videostatsPlaybackUrl": {"baseUrl": "https://s.youtube.com/api/stats/playback"},
                        "videostatsWatchtimeUrl": {"baseUrl": bad_url}
                    }
                }),
                "get_signed_in" => Value::Null,
                _ => panic!("unexpected endpoint {endpoint}"),
            }
        })
        .await;

        let report = client
            .clone()
            .report_play("gIhejm0k3dU".into())
            .await
            .unwrap()
            .expect("https://s.youtube.com playback URL should be accepted");
        assert!(
            client
                .report_watchtime(report.handle, 0.0, 10.0, 10.0, false)
                .await
                .is_err(),
            "expected invalid watchtime URL to fail: {bad_watchtime}"
        );
        let get_calls: Vec<_> = calls
            .lock()
            .unwrap()
            .iter()
            .filter(|(e, _)| e == "get_signed_in")
            .cloned()
            .collect();
        assert_eq!(get_calls.len(), 1);
        assert_eq!(
            get_calls[0].1["url"],
            "https://s.youtube.com/api/stats/playback"
        );
    }
}
