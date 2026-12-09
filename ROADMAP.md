# Roadmap

Things that are planned or were set aside, with what's known about them.

## Song recognition (Recognize song)

Hear a song playing nearby and find it on YouTube Music. Taken out of the Android app in
December 2026 because it rarely worked; the core still has it, ready to bring back.

**Why it was taken out.** Recognition uses Shazam's unofficial endpoint (`amp.shazam.com`), as
[SongRec](https://github.com/marin-m/SongRec) does: free, no account, no key, but undocumented,
and Shazam limits how many requests it takes from one internet address without saying what the
limit is. On a home Wi-Fi network and on Airtel mobile data it answered "429 Too Many Requests"
to most tries from the phone, even with an automatic retry (5 s, then 10 s). Measured from a
computer on the same Wi-Fi:

- With few requests, about 1 in 8 is refused; after a burst (20 in two minutes) nearly all are.
  Every device on the network shares the one allowance.
- Shazam sends no `Retry-After`, so there's no telling how long to wait.
- The microphone was never the problem: the phone records 12 s of real sound and the
  fingerprint is built correctly.

**What's still there.** The fingerprinting (`crates/ytm-core/src/recognize/`), the Shazam request,
and `YtmClient::recognize` in the FFI, which also finds the song on YouTube Music. The Android
screen, the Search button and the launcher shortcut were removed. The last version of the screen,
with the retry and its tests, is in git history (`RecognizeScreen.kt`, `RecognizeRetryTest.kt`,
before the "drop Recognize" commit).

**To bring it back, first find a way past the rate limit:**

- Send a varied, current Android user agent instead of the fixed Android 6 one. In one test,
  modern user agents were refused 6 times in 10 against 9 in 10 for the old one, but that was
  on a network already being limited, so it needs a clean test.
- Look at what SongRec and other Shazam clients do now (user agents, request fields, timing).
- Consider another recognition service, or one that runs on the phone.
- When Shazam does refuse, don't let a YouTube Music lookup failure hide a song Shazam did name:
  show the title and artist even if the YouTube search fails.
- Test with spaced-out requests only; every test request counts against the network's allowance.

## AI features (with the listener's own keys)

Planned in December 2026. The first milestone adds provider settings and Make a Mix.
The second milestone adds Steer the Radio and Add 10 like these. The third adds cached explanations for a lyric line or song. The design follows MovieBox's AI,
rewritten in the Rust core.

**Decisions.**

- Built in the Rust core (`crates/ytm-core/src/ai/`), exported through `ytm-ffi`.
- The listener's own keys only: Gemini, with Groq and then OpenRouter as backups. There is no
  built-in key and no CI secret. Everything stays off until a key is added, and each feature has
  its own switch.
- "Use my listening" is asked each time a feature could use it, never remembered as a setting.
- Mixes are saved to the listener's YouTube Music account (needs sign-in).
- Sing to search is in, and sends audio to Groq.

**Rules.**

- **The AI never invents a song to play.** It either picks from real YouTube Music results by
  their IDs, or names {title, artist} pairs that are then checked with YouTube Music search
  (reusing `lyric_search`'s word normalising). Anything without a close match is dropped.
- **Listening history leaves the phone only when the listener says yes, that time.** Even then,
  only the top 15 artists of the last 90 days, or Replay's totals, are sent. Never the play log,
  the email or the account.
- **Every service is listed in `PRIVACY.md`, with what each feature sends:**
  `generativelanguage.googleapis.com`, `api.groq.com` (chat and Whisper audio) and
  `openrouter.ai`. Google's free tier and some OpenRouter providers may keep prompts.
- Each feature makes one call per tap, and answers are cached where they can be. Nothing runs
  in the background except the opt-in DJ.

**How it fits the core.**

```
crates/ytm-core/src/ai/
  mod.rs        AiResult (Ok{text, via} | Limited{retry_at, daily} | Failed{kind} | Refused | NoKey), turns, JSON schemas
  gemini.rs     pick the newest stable gemini-X.Y-flash; generateContent with responseSchema and a
                thinking level (minimal, then low, then none); read 429 quotas (QuotaFailure "PerDay",
                RetryInfo); move to the next Flash model when one is busy (503), silent for 30 s,
                retired (404) or out of quota
  compat.rs     Groq and OpenRouter (the same chat/completions format): model picking from /models,
                retry-after on 429, asked again without JSON mode on a 400
  whisper.rs    Groq audio/transcriptions (whisper-large-v3-turbo): recorded samples as a WAV file
  prefs.rs      ai_state.json in the data folder: model picks, models out of quota and until when,
                a hash of a refused key (never the key)
  client.rs     one generate / generate_json for every feature: Gemini → Groq → OpenRouter, a retry
                after 1.5 s and 4 s when the network never answered, a 30 s timeout
  features/     mix, steer, lyrics, search, sing, story, jam, about, help, dj, auto
                (each: prompt builder + answer parser + song matching)
crates/ytm-ffi/src/ai.rs   the exported calls and an AiError Kotlin can show (no key, limited until…,
                           offline, busy, refused)
```

- **Keys:** kept in `SecretStore` as `ai.gemini`, `ai.groq` and `ai.openrouter`.
- **Where things live:** the feature switches sit in Kotlin's settings, like the others. The
  play log stays in Kotlin (Room); Kotlin asks the listener, then passes only the summary above.
- **Strings:** new text goes in `locales/en-US/*.ftl`, which Fluent falls back to.
- **Dependencies to agree on first:** the `multipart` feature of `reqwest`, for Whisper.
  Gemini's daily quota resets at midnight Pacific; that is computed by hand with the US
  daylight-saving rule and tested, instead of adding a time-zone crate.
- **Tests (`cargo test`):** pure tests for request bodies, quota reading, model picking,
  prompts, answer parsing and matching. The HTTP flows run against a small local tokio test
  server, without a new crate.

**Stages, one branch each, in this order.**

| # | Stage | What the listener gets | AI use |
|---|---|---|---|
| 0 | Foundation | Settings › AI: Gemini, Groq and OpenRouter keys, a Test button each, a switch per feature; the `PRIVACY.md` entries | none |
| 1 | Make a mix | A prompt on Home and ✨ in Search ("rainy evening Hindi indie, nothing sad") gives 25 matched songs, played as a queue; Save to YouTube Music when signed in (`create_playlist_with`), otherwise "Sign in to save" | 1 call per mix |
| 2 | Steer the radio | A chip in the queue ("more upbeat", "only Punjabi", "no remixes"): the AI picks 15 of 50 real radio songs by ID. Also "Add 10 like these" on a playlist | about 1 per 15 songs |
| 3 | Lyrics | Hold a line for "Explain this line", beside the word meaning box; "What is this song about?". Good for Hindi and Urdu poetry, idioms and slang; answers in the app's language, cached per song and line | 1, cached |
| 4 | Search in plain words | ✨ in Search ("that slow Arijit rain song from 2019"): 5 matched songs, each with a reason. Typed lyrics keep the current lyric search | 1 |
| 5 | Sing to search | A small recording screen (Recognize's was removed, see above; its recording code is in git history). Sing about 8 s; Whisper writes out the words and `lyric_search` finds the song. Humming alone won't work. A first-use notice says audio goes to Groq. A possible way to bring back recognition without Shazam | 1 transcription |
| 6 | Replay and playlists | "Write my month" on Replay and a story-card caption, from totals only (cached per month); name and description ideas for a playlist | rare |
| 7 | Jam blend | The host's "Blend for the room": next songs picked from real radio results, from what each member added (`addedBy`) | 1 per blend |
| 8 | About this song | Facts grounded only in MusicBrainz data (credits, release, album) and the lyrics, marked "AI, may be wrong" | 1, cached |
| 9 | Ask Tarane | A help chat that knows the app from a built-in help file and can open the screen it talks about | 1 per question |
| 10 | AI DJ (opt-in) | Short spoken intros between songs: one call writes the next 5, read aloud by Android's own voice on the phone (Gemini's speech quota is too small), with the music lowered while it speaks. Stops when out of quota | 1 per 5 songs |
| 11 | Android Auto | A spoken request ("something chill for the drive") becomes a mix (stage 1). Listening history is never used in the car, because there is no way to ask | 1 per request |

Stages 1–5 are the main part. Each later stage is small once stage 0 exists.

**Where things stand (December 2026).** All eight later stages are implemented on their own
local branches, each with the AI contract (providers in the Rust core, keys from the secret
store, one request per action, validated songs, bounded fallback, localized text) and
automated tests. Nothing has been merged, pushed or installed.

- Implemented and covered by automated tests: Search in plain words, Sing to search (WAV +
  Groq request and silence handling), Replay writing and playlist ideas (aggregate-only
  consent, caching), Jam blend (anonymous contributions, ID validation), About this song
  (evidence gating), Ask Tarane (help file and action allowlist), AI DJ (intro binding and
  ducking state), Android Auto (Make a Mix with no listening history, ordinary search
  otherwise).
- Awaiting device verification: real-provider answers for every new feature; recording and
  permission flows for Sing to search; Android Auto voice in a car; AI DJ speech, ducking
  and restore during calls, sleep timer and crossfade; Jam blend on two phones.
- Still unverified from earlier stages: successful generation with a listener's real keys.
  The Gemini, Groq and OpenRouter model-discovery and fallback fixes are kept.

**Quota.** Gemini's limits vary by project, tier and model. Use the provider's response
and active limits instead of quoting a daily allowance. Groq and OpenRouter can take over
when their keys are configured. Check Groq's current transcription limits before shipping
Sing to Search.

## Tansen voice assistant (planned)

A Siri-like assistant, named after the ancient musician Tansen: the listener speaks a
request and Tarane plays it. Nothing is implemented yet; this is the feasibility finding.

**Verdict.** Feasible. Almost every part already exists in the app: voice input (Search
uses Android's `RecognizerIntent`), audio transcription (Sing to Search sends clips to Groq
Whisper), text-to-speech (the AI DJ uses the phone's own voice), a Rust AI layer that turns
free text into validated structured JSON, playback control through the MediaSession
(`PlaybackService`), and the car voice path through Make a Mix.

**Shape.**

```
mic → speech-to-text → Tansen intent parser (Rust core, JSON schema)
    → local validation against an allowlist of actions
    → dispatch: play / mix / steer / search / next / pause / volume
    → Android TTS reply
```

The parser returns something like `{action: "mix", request: "chill Punjabi for the drive"}`;
the app runs it with the existing pipelines and speaks a short reply. Unknown or unsafe
actions get an honest spoken refusal. Replies duck the music the way the DJ does.

**Invocation, easiest to hardest.**

1. Push-to-talk (recommended first): a mic button in the app, a headset long-press, or the
   car's voice button listens once and acts. Siri-like in use, no always-on service.
2. Assistant integration: an Android App Action or custom intent, so "Hey Google, ask
   Tansen to play…" or the car assistant can hand over a spoken request.
3. Wake word "Hey Tansen": needs an always-listening foreground service with the
   microphone and an on-device wake-word engine (openWakeWord, Porcupine, sherpa-onnx).
   Possible, but restricted by modern Android's mic foreground-service rules, fights calls
   and other assistants for the mic, costs battery, and conflicts with the current promise
   that nothing runs in the background except the opt-in DJ. A product decision first.

**Findings and risks.**

- Song-request speech is often inaccurate, especially Hindi/Urdu with the system
  recogniser. The AI layer plus YouTube Music verification is what makes a request
  reliable; Whisper is more accurate for non-English but costs a round trip.
- TTS replies must be short, cancellable, and must duck and restore music correctly.
- Audio goes only to the configured provider, is never logged, and Tansen must not use
  listening history unless the listener agrees for that request; in the car it never does.
- Bluetooth headset, phone-call interruption and the car all need testing on a real phone.

**First milestone, if taken up:** push-to-talk Tansen (listen once → parse → play → speak
a one-line reply), reusing the AI, mix and TTS plumbing.
