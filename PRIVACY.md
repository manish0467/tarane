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
- **MusicBrainz** (`musicbrainz.org`), when you choose Soundtracks in Search: the name you searched
  for, to find the show's or film's official soundtrack albums.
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
- **Shazam** (`amp.shazam.com`, run by Apple), only when you use Recognize song: a fingerprint of up
  to 12 seconds of what your microphone hears (the peaks of the sound, which can't be played back),
  with a random ID. The recording itself never leaves your phone.
- **Listen together** (`jam.gettarane.workers.dev`, on Cloudflare), only while you're in a room: the
  room code, the name you show in the room, the queue and the play state. No audio and no account
  details. A room's data is deleted when it ends; the relay keeps only counts of rooms and people.
- **Listening now** (on by default; Settings, "Count me in listening now"): while music plays, the
  app tells the same relay about every two minutes, under a random ID made up each time playback
  starts, and says when it stops. Nothing else is sent. The relay forgets an ID five minutes after it
  last heard it and keeps only the count, which the Tarane website shows.
- **Updates** (on by default; Settings, "Check for updates automatically"): once a day the app asks
  GitHub (`api.github.com`) for Tarane's latest release, and downloads it from `github.com` when you
  choose to update.

The Tarane website (`tarane.gettarane.workers.dev`) is static. It asks the relay for the live counts
and GitHub for the latest release, and sets no cookies.

## Contact

Questions about privacy, or a request to delete your entry from the sign-up list:
[alenboshdev@gmail.com](mailto:alenboshdev@gmail.com).
