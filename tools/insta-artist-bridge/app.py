"""
Tarane Artist Instagram Bridge powered by instagrapi (https://github.com/subzeroid/instagrapi).

Exposes a lightweight JSON API so Tarane's Android Artist screens can display an artist's
latest Instagram posts without embedding Instagram credentials or Python in the APK.

Endpoints:
  GET /health
  GET /artist/{artist_name}?limit=6
  GET /handle/{username}?limit=6
"""

from __future__ import annotations

import logging
import os
import re
import threading
import time
from dataclasses import dataclass
from pathlib import Path
from typing import Any

from fastapi import FastAPI, Header, HTTPException, Query
from fastapi.middleware.cors import CORSMiddleware
from instagrapi import Client
from instagrapi.exceptions import LoginRequired, PleaseWaitFewMinutes, UserNotFound

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
log = logging.getLogger("tarane-insta-bridge")

SESSION_PATH = Path(os.getenv("IG_SESSION_FILE", "session.json"))
CACHE_TTL_SECONDS = int(os.getenv("CACHE_TTL_SECONDS", "3600"))
NEGATIVE_CACHE_TTL_SECONDS = int(os.getenv("NEGATIVE_CACHE_TTL_SECONDS", "900"))
BRIDGE_TOKEN = os.getenv("BRIDGE_TOKEN", "").strip()
MAX_LIMIT = 12

app = FastAPI(title="Tarane Artist Instagram Bridge", version="1.0.0")
app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_methods=["GET"],
    allow_headers=["*"],
)


@dataclass
class CacheEntry:
    expires_at: float
    payload: dict[str, Any] | None


class InstaBridge:
    def __init__(self) -> None:
        self._client: Client | None = None
        self._client_lock = threading.Lock()
        self._cache_lock = threading.Lock()
        self._cache: dict[str, CacheEntry] = {}

    def _connect(self) -> Client:
        with self._client_lock:
            if self._client is not None:
                return self._client
            cl = Client()
            cl.delay_range = [1, 3]
            proxy = os.getenv("IG_PROXY", "").strip()
            if proxy:
                cl.set_proxy(proxy)

            if SESSION_PATH.is_file():
                log.info("Loading instagrapi session from %s", SESSION_PATH)
                cl.load_settings(str(SESSION_PATH))

            sessionid = os.getenv("IG_SESSIONID", "").strip()
            username = os.getenv("IG_USERNAME", "").strip()
            password = os.getenv("IG_PASSWORD", "").strip()

            if sessionid:
                cl.login_by_sessionid(sessionid)
                cl.dump_settings(str(SESSION_PATH))
            elif username and password:
                cl.login(username, password)
                cl.dump_settings(str(SESSION_PATH))
            elif not SESSION_PATH.is_file():
                raise RuntimeError(
                    "Set IG_SESSIONID or IG_USERNAME + IG_PASSWORD (or provide session.json) to authenticate instagrapi."
                )

            self._client = cl
            return cl

    def _reset_client(self) -> None:
        with self._client_lock:
            self._client = None

    def _get_cached(self, key: str) -> tuple[bool, dict[str, Any] | None]:
        now = time.time()
        with self._cache_lock:
            entry = self._cache.get(key)
            if entry and entry.expires_at > now:
                return True, entry.payload
            if entry:
                del self._cache[key]
        return False, None

    def _put_cached(self, key: str, payload: dict[str, Any] | None) -> None:
        ttl = CACHE_TTL_SECONDS if payload is not None else NEGATIVE_CACHE_TTL_SECONDS
        with self._cache_lock:
            if len(self._cache) > 512:
                # Drop expired or oldest entries cleanly
                now = time.time()
                expired = [k for k, v in self._cache.items() if v.expires_at <= now]
                for k in expired:
                    del self._cache[k]
                if len(self._cache) > 512:
                    self._cache.pop(next(iter(self._cache)))
            self._cache[key] = CacheEntry(time.time() + ttl, payload)

    def fetch_by_artist(self, artist_name: str, limit: int) -> dict[str, Any] | None:
        norm = _normalize(artist_name)
        if not norm:
            return None
        cache_key = f"artist:{norm}:{limit}"
        hit, cached = self._get_cached(cache_key)
        if hit:
            return cached

        cl = self._connect()
        try:
            users = cl.search_users(artist_name.strip(), amount=8)
        except LoginRequired:
            self._reset_client()
            cl = self._connect()
            users = cl.search_users(artist_name.strip(), amount=8)

        best = _pick_best_artist_user(artist_name, users)
        if best is None:
            self._put_cached(cache_key, None)
            return None

        payload = self._build_payload(cl, best, limit)
        self._put_cached(cache_key, payload)
        return payload

    def fetch_by_handle(self, username: str, limit: int) -> dict[str, Any] | None:
        clean = username.strip().lstrip("@").lower()
        if not clean:
            return None
        cache_key = f"handle:{clean}:{limit}"
        hit, cached = self._get_cached(cache_key)
        if hit:
            return cached

        cl = self._connect()
        try:
            user = cl.user_info_by_username(clean)
        except UserNotFound:
            self._put_cached(cache_key, None)
            return None
        except LoginRequired:
            self._reset_client()
            cl = self._connect()
            user = cl.user_info_by_username(clean)

        payload = self._build_payload(cl, user, limit)
        self._put_cached(cache_key, payload)
        return payload

    def _build_payload(self, cl: Client, user: Any, limit: int) -> dict[str, Any]:
        medias = cl.user_medias(user.pk, amount=limit)
        posts = []
        for m in medias[:limit]:
            thumb = _extract_thumbnail_url(m)
            if not thumb:
                continue
            code = getattr(m, "code", "") or ""
            taken = getattr(m, "taken_at", None)
            taken_epoch = int(taken.timestamp()) if taken is not None else 0
            media_type = getattr(m, "media_type", 1)
            posts.append(
                {
                    "id": str(getattr(m, "pk", "")),
                    "shortcode": code,
                    "url": f"https://www.instagram.com/p/{code}/" if code else f"https://www.instagram.com/{user.username}/",
                    "thumbnail_url": thumb,
                    "caption": (getattr(m, "caption_text", "") or "").strip()[:280],
                    "like_count": int(getattr(m, "like_count", 0) or 0),
                    "taken_at": taken_epoch,
                    "is_video": media_type == 2,
                }
            )
        return {
            "username": user.username,
            "full_name": getattr(user, "full_name", "") or user.username,
            "profile_pic_url": str(getattr(user, "profile_pic_url", "") or ""),
            "is_verified": bool(getattr(user, "is_verified", False)),
            "profile_url": f"https://www.instagram.com/{user.username}/",
            "posts": posts,
        }


bridge = InstaBridge()


def _normalize(value: str) -> str:
    return re.sub(r"[^a-z0-9]+", "", value.lower())


def _pick_best_artist_user(artist_name: str, users: list[Any]) -> Any | None:
    target = _normalize(artist_name)
    if not target or not users:
        return None
    best_user = None
    best_score = -1
    for u in users:
        if getattr(u, "is_private", False):
            continue
        uname = _normalize(getattr(u, "username", "") or "")
        fname = _normalize(getattr(u, "full_name", "") or "")
        verified = bool(getattr(u, "is_verified", False))
        score = 0
        if verified:
            score += 50
        if uname == target:
            score += 40
        elif fname == target:
            score += 35
        elif target in uname or uname in target:
            score += 20
        elif target in fname or fname in target:
            score += 15
        if score > best_score and (verified or score >= 35):
            best_score = score
            best_user = u
    return best_user


def _extract_thumbnail_url(media: Any) -> str:
    direct = getattr(media, "thumbnail_url", None)
    if direct:
        return str(direct)
    resources = getattr(media, "resources", None) or []
    for res in resources:
        res_thumb = getattr(res, "thumbnail_url", None)
        if res_thumb:
            return str(res_thumb)
    return ""


def _check_auth(authorization: str | None) -> None:
    if not BRIDGE_TOKEN:
        return
    expected = f"Bearer {BRIDGE_TOKEN}"
    if (authorization or "").strip() != expected:
        raise HTTPException(status_code=401, detail="Unauthorized")


@app.get("/health")
def health() -> dict[str, Any]:
    return {"ok": True, "service": "tarane-insta-bridge"}


@app.get("/artist/{artist_name}")
def get_artist_posts(
    artist_name: str,
    limit: int = Query(default=6, ge=1, le=MAX_LIMIT),
    authorization: str | None = Header(default=None),
) -> dict[str, Any]:
    _check_auth(authorization)
    try:
        payload = bridge.fetch_by_artist(artist_name, limit)
    except PleaseWaitFewMinutes as exc:
        raise HTTPException(status_code=429, detail="Instagram rate limit reached; retry later") from exc
    except Exception as exc:
        log.warning("Artist lookup failed for %s: %s", artist_name, exc)
        raise HTTPException(status_code=502, detail=str(exc)) from exc
    if payload is None:
        raise HTTPException(status_code=404, detail="No verified artist Instagram account found")
    return payload


@app.get("/handle/{username}")
def get_handle_posts(
    username: str,
    limit: int = Query(default=6, ge=1, le=MAX_LIMIT),
    authorization: str | None = Header(default=None),
) -> dict[str, Any]:
    _check_auth(authorization)
    try:
        payload = bridge.fetch_by_handle(username, limit)
    except PleaseWaitFewMinutes as exc:
        raise HTTPException(status_code=429, detail="Instagram rate limit reached; retry later") from exc
    except Exception as exc:
        log.warning("Handle lookup failed for %s: %s", username, exc)
        raise HTTPException(status_code=502, detail=str(exc)) from exc
    if payload is None:
        raise HTTPException(status_code=404, detail="Instagram account not found")
    return payload
