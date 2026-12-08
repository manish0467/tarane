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
