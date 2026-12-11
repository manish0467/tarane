# Privacy

Tarane has no account of its own, no ads and no analytics. The app talks only to the services
below, and only for the features that need them.

- **YouTube Music and Google** (`music.youtube.com`, `youtube.com`, `youtubei.googleapis.com`,
  `googlevideo.com`, `googleusercontent.com`, `accounts.google.com`): browsing, search, playback,
  downloads, and your library, likes and playlists. Your sign-in itself stays on your phone.
  When signed in, Tarane can also report songs you play to your YouTube watch history (off by
  default; Settings, "YouTube watch history").
- **Tarane's sign-up list** (on Neon, `neon.tech`), each time you sign in with Google: the
  account's email address, name and YouTube handle, and the app's version, so Tarane's developer
  knows who uses it. Nothing about what you play or search is sent. To have your entry deleted,
  email [alenboshdev@gmail.com](mailto:alenboshdev@gmail.com).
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
- **Spotify** (`spotify.com`), only when you bring playlists over from Spotify, to read the ones you
  pick. The transfer also downloads a public file it needs from `code.thetadev.de`.
- **Listen together** (`jam.gettarane.workers.dev`, on Cloudflare), only while you're in a room: the
  room code, the name you show in the room, the queue and the play state; what you send in it
  (reactions, votes, chat and voice notes), passed on to the others in the room and not kept; and
  whether your phone is on a call (only that: not who with), so the room can pause or carry on. No
  music and no account details. A room's data is deleted when it ends; the relay keeps only counts of
  rooms and people.
- **Listening now**, always while music plays: the app tells the same relay about every two
  minutes, under a random ID made up each time playback starts, and says when it stops. Nothing else
  is sent. The relay forgets an ID five minutes after it last heard it and keeps only the count,
  which the Tarane website shows.
- **Updates** (on by default; Settings, "Check for updates automatically"): once a day the app asks
  GitHub (`api.github.com`) for Tarane's latest release, and downloads it from `github.com` when you
  choose to update.
- **Google Drive** (`googleapis.com`), only after you connect it in Settings, Sync: your play
  history and Jams (what Replay, History and Jam stats are made from) and the listening sessions you
  save as playlists, in Tarane's hidden folder in your own Drive, so your other phones have them too.
  Tarane can't see anything else in your Drive. Disconnect in Settings to stop, and choose there to
  delete it from Drive as well.
- **Android's backup** (Google, when backup is on in your phone's settings): your play history
  (what Replay, History and Jam stats are made from) goes into your phone's backup in your Google
  account, about once a day, so it comes back when you install Tarane on a new or reset phone.
  Tarane never sees the backup. Your sign-in, settings and downloads are left out.

The Tarane website (`tarane.gettarane.workers.dev`) is static. It asks the relay for the live counts
and GitHub for the latest release, and sets no cookies.

## Contact

Questions about privacy, or a request to delete your entry from the sign-up list:
[alenboshdev@gmail.com](mailto:alenboshdev@gmail.com).

### Optional AI features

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
