# Tarane Artist Instagram Bridge (`instagrapi`)

Lightweight self-hosted Python microservice powered by [`subzeroid/instagrapi`](https://github.com/subzeroid/instagrapi) that fetches an artist's latest Instagram posts for Tarane's Android **Artist** page.

Because `instagrapi` is a Python library and Instagram requires an authenticated session (and rate-limits unauthenticated scraping), running this bridge yourself keeps your Instagram session off the Android APK while caching artist lookups cleanly in memory.

## Quick start (local or VPS / Render / Railway)

```bash
cd tools/insta-artist-bridge
python3 -m venv .venv && source .venv/bin/activate
pip install -r requirements.txt

# Recommended: authenticate with a dedicated account's sessionid cookie
export IG_SESSIONID="your_instagram_sessionid_cookie"
# Optional: or IG_USERNAME + IG_PASSWORD
# Optional: IG_PROXY="http://user:pass@host:port"
# Optional: BRIDGE_TOKEN="shared-secret"

uvicorn app:app --host 0.0.0.0 --port 8088
```

## Connect Tarane Android

1. Open **Tarane → Settings → Browsing → Artist Instagram bridge**.
2. Enter your bridge URL (e.g. `https://your-insta-bridge.example.com` or `http://192.168.1.50:8088` on LAN).
3. Open any **Artist** page — Tarane will automatically display their **"On Instagram"** posts carousel with captions, video badges, like counts, and one-tap links to open each post.

## Endpoints

- `GET /health` — liveness check (`{"ok": true}`)
- `GET /artist/{artist_name}?limit=6` — resolves the artist's verified Instagram account and returns recent posts
- `GET /handle/{username}?limit=6` — fetches recent posts for a known Instagram handle
