# Android beta sign-off

Record build tag, SHA-256, ABI, phone, Android version, tester and date. Mark each
case Pass / Fail / Blocked with evidence. Use test accounts and authorised media.
Repeat on Android 8 and a current release, including at least one physical ARM phone.
Do not paste email addresses, tokens, signed URLs or real room links into the record.

| ID | Action | Expected result |
| --- | --- | --- |
| S01 | Install universal APK on a clean phone | Certificate matches and Home opens |
| S02 | Search signed out; open an album | Results load or explain regional restrictions |
| S03 | Play, pause, seek, resume | Audio follows the cursor without overlap |
| S04 | Background and lock screen | Media controls and notification remain usable |
| S05 | Force stop and reopen | Queue and position restore |
| S06 | Sign in, switch profiles and sign out | No other profile's library or pending edits appear |
| S07 | Launch, sign in and play after a fresh install and an upgrade | No Neon sign-in report. Counter silent until playback; no listener switch in Settings |
| S08 | Play signed out for five minutes, pause, resume and stop | One temporary ID at start and after four minutes, stop on pause, new ID on resume. No track or account details |
| S09 | Restore a settings backup on a fresh phone | No email consent or credentials restored |
| S10 | Upgrade from 1.3.0 to beta then target stable | Package updates in place and library survives |
| U01 | Offer an older version, draft or beta to the stable updater | No prompt |
| U02 | Remove or duplicate the manifest or omit the ABI's entry | Update cannot install |
| U03 | Corrupt the downloaded APK | Digest check fails before installation |
| U04 | Test a different signing key with a matching digest | Installer rejects the APK |
| U05 | Cancel the install prompt and retry | Existing installation still plays |
| U06 | Install each ABI and a store build | Correct native library loads; store updater disabled |
| P01 | Switch Wi-Fi to mobile to airplane mode and back | Bounded retry or clear failure; local tracks remain usable |
| P02 | Disconnect headphones and receive a call | Audio focus and pause respect device settings |
| P03 | Play a long queue for two hours | No crash, accumulating duplicate jobs or overheating |
| P04 | Seek through timed and untimed lyrics | Highlight follows playback or falls back to plain text |
| P05 | Fill storage during download | Clear error, no apparently complete partial file |
| P06 | Join a test Jam on two devices, leave and reconnect | Queue syncs; old link stops working when room ends |
| A01 | Use TalkBack, large text and dark mode | Controls are named, reachable and legible |
| A02 | Rotate and resize widgets, try small and RTL screens | No clipped critical actions |
| W01 | Open download and privacy pages on desktop and mobile | Version, source, signing and disclosures match |
| W02 | Submit both mail topics and confirm one | Only confirmed topic qualifies; duplicates do not repeat |
| W03 | Remove a request, open its old confirmation URL | No reinstatement |
| W04 | Test offline site, failed DB and rate limiting | No false success or exposed credentials |

Run `python3 scripts/test-tracker.py` to create an offline HTML tracker in `dist/`.
Export results before switching devices or clearing browser storage.
