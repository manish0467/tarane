# Verify a Tarane APK

The official GitHub package is `app.tarane`. Its certificate SHA-256 fingerprint is:

```
C3:F1:1E:13:70:0B:02:91:96:A3:88:D5:3D:C4:CC:CE:15:69:6B:95:34:7C:F3:E1:60:1E:F6:43:53:E9:98:71
```

Download the APK and `SHA256SUMS.txt` from the **same** [release](https://github.com/manish0467/tarane/releases).
On Linux, in a clean folder with those two files, run:

```sh
sha256sum --check --ignore-missing SHA256SUMS.txt
apksigner verify --print-certs *.apk
```

Expect `OK` for your APK, a successful verification, and the fingerprint above,
ignoring colons and letter case. `apksigner` ships with Android SDK Build Tools.
For releases with build provenance, also run `gh attestation verify *.apk --repo manish0467/tarane`.
The digest detects corrupt downloads, the certificate identifies the signer, and
the attestation ties the file to a GitHub build. Older builds may lack attestations.

Stop on a mismatch. Keep the existing installation and [report it privately](SECURITY.md).
An independent store may sign its own builds. Use the same distribution channel for updates.
