# Setting up Google Drive sync

Drive sync keeps the play log (Replay, History, Jams) in each user's own Google Drive, in
Tarane's hidden app folder, so every phone they connect has all of it. Code: `DriveSync.kt` and
`PlaySync.kt` in `core-bridge`; the Settings section is `DriveSyncSettings.kt`.

It needs a Google OAuth client for each package. Until one is set, that build has no Sync
section in Settings and never contacts Drive. This is a one-time setup in the Google Cloud
console, about 15 minutes.

## 1. A project with the Drive API

1. Open <https://console.cloud.google.com>, signed in with the Google account that should own
   Tarane's Google setup, and create a project (for example "Tarane").
2. **APIs & Services › Library**: find **Google Drive API** and press **Enable**.

## 2. The consent screen (Google Auth Platform)

1. **Google Auth Platform › Branding**: app name **Tarane**, your support email, and:
   - App home page: `https://tarane.gettarane.workers.dev`
   - Privacy policy: `https://tarane.gettarane.workers.dev/privacy/`
   - Developer contact: your email.
2. **Audience**: **External**.
3. **Data Access › Add or remove scopes**: add these three, then save:
   - `https://www.googleapis.com/auth/drive.appdata` (Tarane's own folder in Drive; nothing else)
   - `openid`
   - `.../auth/userinfo.email` (to show which account it syncs with)

   All three are non-sensitive, so the app doesn't need Google's verification review.
4. While the app is in **Testing**, only the test users you add under **Audience** can connect,
   and Google ends their connection after 7 days. When it works, press **Publish app** on the
   Audience page so anyone can connect and stays connected.

## 3. Two Android clients

**Clients › Create client › Android**, once for each package:

| Name | Package name | SHA-1 certificate fingerprint |
| --- | --- | --- |
| Tarane (debug) | `app.tarane.debug` | `2E:F7:B9:BC:5B:03:8E:41:18:E6:51:C8:1F:05:EF:AF:6C:36:37:AE` |
| Tarane | `app.tarane` | `DA:AB:2B:84:2E:72:1E:2D:57:48:82:8F:15:67:77:3C:2C:88:E2:AB` |

After creating each one, open it, find **Advanced settings**, tick **Enable custom URI scheme**
and save. Tarane signs in through the browser (no Google Play services, so the F-Droid build has
sync too), and Google sends the answer back on the client's custom scheme; without this setting
Google answers "invalid request".

The debug fingerprint above is this computer's debug key (`CN=Android Debug`). For the release
key, read it from a released APK:

```sh
apksigner verify --print-certs Tarane-1.0.x.apk | grep SHA-1
```

F-Droid signs its build with its own key. The browser sign-in doesn't depend on the fingerprint
(Google can't tell which app opens its answer), so the `app.tarane` client should work for the
F-Droid build as well. If Google ever refuses it, add another Android client for `app.tarane`
with F-Droid's fingerprint and use that one's ID in the F-Droid build.

## 4. Into the build

Each client's page shows its **Client ID** (`1234567890-abc….apps.googleusercontent.com`). Put
them in `android/gradle.properties`:

```properties
tarane.driveClientId=…apps.googleusercontent.com
tarane.driveClientIdDebug=…apps.googleusercontent.com
```

They aren't secret (an Android client has no secret, and every copy of the app carries its ID),
so they're committed, and F-Droid's build picks them up too. Rebuild: **Settings › Sync ›
Sync with Google Drive** appears.

## How it behaves

- Connecting opens Google's sign-in in a Custom Tab, asks for the permissions above, and syncs
  straight away. Then it syncs when Tarane opens, about twice a day in the background, and on
  **Sync now**.
- The play log is one file in the hidden app folder, `plays.json.gz`. Each sync merges it with
  the phone's log, both ways; syncing never loses a play, and syncing twice changes nothing.
- Saved listening sessions (the queue's "Save this session") are another, `sessions.json.gz`
  (`SavedSessions.kt`), merged per session: the later change wins, a deletion included. Opening
  Library asks Drive only for that file's version (at most every two minutes); it's downloaded
  only when another phone changed it, and written a few seconds after a change on this phone.
- Clearing the play history on one phone clears it on every synced phone at their next sync.
- **Disconnect** stops syncing and revokes Tarane's access; **Disconnect and delete from Drive**
  also deletes both files. Users can also remove Tarane's data in Drive's settings, under
  **Manage apps**.

























