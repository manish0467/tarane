# Privacy Policy

Tarane adds no ads and requires no Tarane account. This document covers the development
build. Released builds through 1.3.0 have different sign-in reporting, described below.

- **YouTube Music and Google** (`music.youtube.com`, `youtube.com`, `youtubei.googleapis.com`,
  `googlevideo.com`, `googleusercontent.com`, `accounts.google.com`): browsing, search, playback,
  downloads, and your library, likes and playlists. Your sign-in itself stays on your phone.
  When signed in, Tarane can also report songs you play to your YouTube watch history (off by
  default; Settings, "YouTube watch history").
- **Earlier Google sign-ins:** builds through 1.3.0 could send your email address, name,
  YouTube handle and app version to the developer's sign-in list on Neon, which records
  timestamps. This build stops those reports. Updating does not delete old records.
  They are never used for release mail. Request removal at [alenboshdev@gmail.com](mailto:alenboshdev@gmail.com).
- **MusicBrainz** (`musicbrainz.org`), when you choose Soundtracks in Search, or open About this
  song: the name you searched for, or the song's title and artist, to find official soundtrack
  albums or a recording's credits and release.
- **Lyrics** (`lyrics.api.dacubeking.com`, `unison.betterlyrics.org`, `lrclib.net`): the song's
  YouTube ID, title, artist, album and length, to find its lyrics.
- **Free Dictionary API** (`freedictionaryapi.com`), only when you hold a word in the lyrics: that
  one word, to show its meaning. Nothing else about you or the song is sent.
- **SponsorBlock** (`sponsor.ajay.app`): the first four characters of a hash of the video's ID, to
  find non-music parts of music videos to skip. It never learns which video is playing.
- **Last.fm** (`ws.audioscrobbler.com`) and **ListenBrainz** (`api.listenbrainz.org`), only after you
  connect an account: the songs you play (title, artist, album, length and when you played them).
- **Spotify** (`spotify.com`, `api-partner.spotify.com`), only when you sign in to a Spotify
  profile or bring playlists over from Spotify: browsing, search, library, likes, and the playlists
  you pick. Your Spotify sign-in stays on your phone. Playlist transfer also downloads a public file
  it needs from `code.thetadev.de`.
- **Wikidata** (`www.wikidata.org`), when "Artist socials & official links" is on in Settings:
  the artist's name, to look up their public Instagram, X, and official website links. No account or
  login is sent.
- **Instagram** (`www.instagram.com`), only when you turn on "Live Instagram posts on Artist pages"
  and sign in inside the app (or configure your own self-hosted bridge): fetches public posts and
  Reels for artists you open. Your Instagram session cookies stay encrypted in Android Keystore on
  your phone and are never exported in backups.
- **Discord** (`gateway.discord.gg`), only when you turn on Discord Rich Presence and save a token
  in Settings: the currently playing song's title and artist. Your token stays encrypted in Android
  Keystore and is never exported in backups.
- **Listen together** (`jam.gettarane.workers.dev`, on Cloudflare), only while you're in a room: the
  room code, the name you show in the room, the queue and the play state; what you send in it
  (reactions, votes, chat and voice notes), passed on to the others in the room and not kept; and
  whether your phone is on a call (only that: not who with), so the room can pause or carry on. No
  music and no account details. Anyone with the room code can preview the current song title,
  artist, playback status and participant count without joining. A room's data is deleted when it ends; the relay keeps only counts of
  rooms and people.
- **Listening now** is automatic for all playback, including local files and signed-out use.
  There is no switch to disable it. At playback start and about every four minutes while
  playing, Tarane sends the Jam relay a temporary random ID and a stop flag. Pausing or
  stopping ends the session; resuming uses a new ID. The counter sends no song or account
  details. Cloudflare can see your IP address. The relay holds active IDs in memory, expires
  them after ten minutes without a ping, and stores aggregate peaks. The website shows
  the estimated current session count. Playback still works if the counter is unreachable.
- **Updates** (on by default in builds with an in-app updater): when you open or return to Tarane,
  it checks the Tarane website for the latest release if the last successful check was at least
  12 hours ago or it has never received an answer. If the website check fails, it asks GitHub
  (`api.github.com`). It downloads the release from `github.com` when you choose to update.
  Turn off automatic checks in Settings, About.
- **Wi-Fi Web Remote** is off by default. Anyone with the private link on your network can
  see track details, lyrics and queue entries and control playback and volume. The connection
  uses unencrypted HTTP; use trusted networks only. Browsers may fetch artwork from its host.
  Turn off the remote to invalidate the link.
- **LAN Cast, local crash logs and JSON/ZIP backups**: speakers may fetch media from the
  streaming service. Crash logs stay local unless shared. Backups include history and custom
  covers; the storage provider you choose can access exported files.
- **Drive sync in earlier builds** (`googleapis.com`): after you connected Google Drive, Tarane
  could save play history, Jam history and saved listening sessions in its private Drive folder.
  This development build disables sync. Disabling it does not remove older backups.
- **Android's backup** (Google, when backup is on in your phone's settings): your play history
  (what Replay, History and Jam stats are made from) goes into your phone's backup in your Google
  account, about once a day, so it comes back when you install Tarane on a new or reset phone.
  Tarane never sees the backup. Your sign-in, settings and downloads are left out.

The Tarane website (`tarane.gettarane.workers.dev`) sets no cookies. Your browser asks the relay
for live counts. The website's server fetches release details and downloads from GitHub.

## Optional release emails

The website takes separate requests for the next beta and the next stable release. Cloudflare
processes your request and uses the IP address for rate limiting. Neon stores the email address,
topic, random link token, and request, confirmation and sending times. The mail provider processes
the address and message for delivery. Confirm each notice separately. Use its removal link or
email the maintainer to withdraw. The daily cleanup removes unconfirmed requests after seven days,
confirmed requests after 90 days or seven days after a send attempt, whichever comes first.
These limits apply to the live mailing table; provider logs and backups may have different lifetimes.

## Contact

Questions about privacy, or a request to delete your entry from the sign-up list:
[alenboshdev@gmail.com](mailto:alenboshdev@gmail.com).

### Optional AI features (beta)

AI features are off by default and use API keys you supply. Tarane stores those keys in
its Android secret store and sends each key only to its provider. Testing a key sends a
short sample prompt. Make a Mix sends the prompt you type to Gemini
(`generativelanguage.googleapis.com`), then can try Groq (`api.groq.com`) or OpenRouter
(`openrouter.ai`) when you have configured their keys. Tarane requests OpenRouter routes
with data collection disabled and zero data retention. Provider terms and retention
policies still apply. If you explicitly choose to use your listening for a mix, Tarane also sends up to
15 artist names from the last 90 days. Tarane never shares the raw play log, microphone
recordings, or account details for Make a Mix. Tarane verifies the suggestions using YouTube Music
search and saves a playlist to YouTube Music if you choose to save it while signed in.

Steer the Radio sends the text you enter and the IDs, titles, artists, and albums of
the YouTube Music radio candidates to your configured AI providers. Add 10 like these
uses the same candidate data and a built-in prompt. Tarane uses the queue or playlist
locally to choose radio seeds and exclude duplicates. It does not send the queue, the
playlist, or the listening log to AI providers.

Explain Lyrics sends the song title and artist, the app language, and a lyric excerpt
to the configured AI providers. A line explanation sends the chosen line and up to
two nearby lines on either side. A song overview sends an excerpt capped at 4,000
characters. Tarane caches successful explanations in the app's local cache so
reopening one can avoid another provider request.

Search in plain words sends the words you type and the app language to your configured
AI providers. It then checks each suggested title and artist in YouTube Music and keeps
only songs that were found; the short reason is written from your request and the song's
own title and artist. Typed-lyrics search is unchanged and makes no AI request.

Sing to search records about eight seconds of audio on the phone and sends that clip to
Groq (`api.groq.com`, Whisper) to write out the words; no other provider gets it. The
transcript then goes to the same lyric search as typed words, which may ask YouTube Music
and the lyrics services above. The clip is held in memory only and discarded when the
search ends, is cancelled, or the screen closes. It is never written to a log. Humming
alone has no words and finds nothing.

Write my month and Story caption on Replay send your configured AI providers only the
month's totals, after you agree: minutes, plays, song and artist counts, and the top
artist names. They never send the play log, an email or an account identifier. Answers
are cached on the phone for that month and summary. The playlist name and description
ideas send the playlist's current text and up to 30 song titles and artists; saving still
goes through the app's own playlist edit.

Blend for the room in a Jam sends the configured AI providers the radio candidate
metadata and, for each member who added songs, an anonymous label and the songs they
added. Member names stay on the phone. The room's queue itself is not sent; the host
picks from candidates already offered by YouTube Music radio.

About this song sends the AI providers the song's title, artist, album and year, the
credits and release MusicBrainz returned, and a lyrics excerpt. It caches the answer on
the phone. With no documented metadata and no lyrics it makes no request.

Ask Tarane sends your question, the app language, the bundled help text, and for shorter
follow-ups a brief excerpt from the previous Ask Tarane exchange. The chat is kept in memory
on your phone. If you tap the microphone in AI chat, your device's speech recognizer handles
dictation. You can edit the resulting text before sending it to an AI provider. Suggested
buttons can open destinations from a fixed list checked by the app.

AI chat's Refine my mix and Playlist cleanup reorder requests send your prompt and
candidate song metadata. Find this version can include the current track's title and artist.
Jam DJ also uses song titles from guest contributions without their names.
Offline trip mix sends the prompt and candidate download metadata after you confirm.
With no connection, it filters downloads on the device.

AI DJ (off by default) sends the configured AI providers the titles and artists of the
next songs in the queue, up to five at a time, to write short introductions. Introductions
are kept in memory and spoken by your phone's text-to-speech; they are not sent anywhere
else. Generation stops when the provider reports no quota left.

Android Auto spoken requests use the same Make a Mix path as the phone when Make a Mix is
on, and an ordinary YouTube Music search otherwise. Listening history is never sent in
the car, because there is no way to ask there.

### Artist Clips & Reels (opt-in)

Off by default (`Settings → Browsing → Artist Clips & Reels feed`). When turned on and opened,
Tarane fetches clips strictly for artists you follow or listen to most:

- **YouTube channel RSS** (`https://www.youtube.com/feeds/videos.xml?channel_id=...`) — public,
  zero-login feeds for artists with a `UC...` channel ID.
- **Instagram public embed pages** (`https://www.instagram.com/reel/<shortcode>/embed/`) — used
  only when you play an Instagram Reel inline, resolving direct CDN `.mp4` URLs hosted on
  `*.cdninstagram.com` or `*.fbcdn.net` without cookies.

AutoEq headphone profiles, Daylist mixes, custom `.lrc` parsing, and shareable EQ codes run
entirely on your device with no network requests.
