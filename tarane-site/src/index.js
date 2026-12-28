import { mailRequest, expireMail } from './mail.js';

// The Tarane website's server. Everything is a static file from ./public except:
//   /api/mail            opt-in and confirmation for one-time announcements
//   /api/latest          the newest release: version, date, size, notes (no links)
//   /api/update          release metadata for the Android updater
//   /download[/<abi>]    that release's APK (universal by default), streamed through here
//   /source              the source code of that release, as a .tar.gz
// The download page serves releases from this site. The Android updater receives the
// GitHub asset URLs for its download and checksum verification.

const REPO = 'manish0467/tarane';
const JAM_SERVER = 'https://jam.gettarane.workers.dev';
const ABIS = ['universal', 'arm64-v8a', 'armeabi-v7a', 'x86_64'];
const CACHE_SECONDS = 600;
const JAM_ALPHABET = /^[ABCDEFGHJKMNPQRSTUVWXYZ23456789]{6}$/;

export default {
  async scheduled(_controller, env) {
    await expireMail(env);
  },
  async fetch(request, env, ctx) {
    const url = new URL(request.url);
    if (url.pathname === '/api/mail') return mailRequest(request, env);
    if (request.method !== 'GET' && request.method !== 'HEAD') return new Response('Method not allowed', { status: 405 });
    try {
      if (url.pathname === '/api/latest') return await latestJson(ctx);
      if (url.pathname === '/api/update') return await updateJson(ctx);
      const jamApi = url.pathname.match(/^\/api\/jam\/([A-Za-z0-9]{6})\/?$/);
      if (jamApi) return await jamPreviewApi(jamApi[1].toUpperCase());
      const jamPage = url.pathname.match(/^\/jam\/([A-Za-z0-9]{6})\/?$/);
      if (jamPage) {
        const assetReq = new Request(new URL('/jam/index.html', url.origin), request);
        return env.ASSETS.fetch(assetReq);
      }
      const download = url.pathname.match(/^\/download(?:\/([a-z0-9_-]+))?\/?$/);
      if (download) return await apk(download[1] || 'universal', request, ctx);
      if (url.pathname === '/source' || url.pathname === '/source/') return await source(request, ctx);
    } catch (error) {
      console.error(`${url.pathname}: ${error}`);
      return new Response('The download is not available right now. Try again in a few minutes.', {
        status: 503, headers: { 'content-type': 'text/plain; charset=utf-8', 'retry-after': '120' },
      });
    }
    return env.ASSETS.fetch(request);
  },
};

/**
 * The latest release, cached at the edge for CACHE_SECONDS; null when there is none.
 * GitHub's API is often refused (403) from Cloudflare's shared addresses, so the version comes
 * from the github.com "latest release" redirect, the files from their fixed names, and the API
 * only adds the notes when it answers.
 */
async function latest(ctx) {
  const cache = caches.default;
  const key = new Request('https://cache.internal/tarane/latest-release-v3');
  const hit = await cache.match(key);
  if (hit) return hit.json();

  const page = await fetch(`https://github.com/${REPO}/releases/latest`, {
    redirect: 'manual', headers: { 'user-agent': 'tarane-site' },
  });
  const tag = (page.headers.get('location') || '').match(/\/releases\/tag\/(v\d+\.\d+\.\d+)$/)?.[1];
  if (!tag) {
    if (page.status === 302 || page.status === 404) return null; // no release yet
    throw new Error(`github.com answered ${page.status}`);
  }
  const version = tag.slice(1);
  const base = `https://github.com/${REPO}/releases/download/${tag}`;
  const assets = [
    ...ABIS.map((abi) => ({ name: `tarane-${version}-android-${abi}.apk`, url: `${base}/tarane-${version}-android-${abi}.apk`, size: null })),
    { name: 'SHA256SUMS.txt', url: `${base}/SHA256SUMS.txt`, size: null },
  ];

  let notes = '';
  let published = null;
  try {
    const api = await fetch(`https://api.github.com/repos/${REPO}/releases/tags/${tag}`, {
      headers: { accept: 'application/vnd.github+json', 'user-agent': 'tarane-site' },
    });
    if (api.ok) {
      const release = await api.json();
      notes = release.body || '';
      published = release.published_at || null;
      for (const asset of release.assets || []) {
        const mine = assets.find((a) => a.name === asset.name);
        if (mine) mine.size = asset.size;
      }
    }
  } catch (_) { /* notes are optional */ }
  const universal = assets[0];
  if (universal.size == null) {
    const head = await fetch(universal.url, { method: 'HEAD', redirect: 'follow', headers: { 'user-agent': 'tarane-site' } });
    if (!head.ok) throw new Error(`the APK answered ${head.status}`);
    universal.size = Number(head.headers.get('content-length')) || null;
  }

  const release = { tag, version, published, notes, assets };
  ctx.waitUntil(cache.put(key, new Response(JSON.stringify(release), {
    headers: { 'content-type': 'application/json', 'cache-control': `max-age=${CACHE_SECONDS}` },
  })));
  return release;
}

/** Release notes as plain lines: links become their text, bare URLs and GitHub-only lines go. */
function plainNotes(body) {
  return String(body || '')
    .split('\n')
    .map((line) => line
      .replace(/\[([^\]]*)\]\([^)]*\)/g, '$1')
      .replace(/https?:\/\/\S+/g, '')
      .replace(/\bby @[\w-]+ in\s*$/i, '')
      .replace(/[*_`#>]/g, '')
      .trim())
    .filter((line) => line && !/^(full changelog|new contributors|what's changed)\b:?/i.test(line) && !/^[-–:]+$/.test(line));
}

async function jamPreviewApi(code) {
  if (!JAM_ALPHABET.test(code)) {
    return new Response(JSON.stringify({ active: false, error: 'bad_code' }), {
      status: 400, headers: { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store' },
    });
  }
  try {
    const upstream = await fetch(`${JAM_SERVER}/preview/${code}`, {
      headers: { 'user-agent': 'tarane-site' },
    });
    if (!upstream.ok) {
      return new Response(JSON.stringify({ active: false, listeners: 0, members: [], playing: false, track: null }), {
        status: 200, headers: { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store' },
      });
    }
    const body = await upstream.text();
    return new Response(body, {
      status: 200, headers: { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store' },
    });
  } catch (_) {
    return new Response(JSON.stringify({ active: false, listeners: 0, members: [], playing: false, track: null }), {
      status: 200, headers: { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store' },
    });
  }
}

async function latestJson(ctx) {
  const release = await latest(ctx);
  const body = release ? {
    version: release.version,
    published: release.published,
    size: release.assets[0].size,
    notes: plainNotes(release.notes),
  } : null;
  return new Response(JSON.stringify(body), {
    headers: { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'public, max-age=300' },
  });
}

/** GitHub-release-compatible JSON for the in-app updater, edge-cached to avoid GitHub's 60 req/hr/IP limit. */
async function updateJson(ctx) {
  const release = await latest(ctx);
  if (!release) return new Response('No release yet.', { status: 404 });
  const body = {
    tag_name: release.tag,
    body: release.notes || '',
    draft: false,
    prerelease: false,
    assets: release.assets.map((a) => ({
      name: a.name,
      size: a.size || 0,
      browser_download_url: a.url,
    })),
  };
  return new Response(JSON.stringify(body), {
    headers: { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'public, max-age=300' },
  });
}

async function apk(abi, request, ctx) {
  if (!ABIS.includes(abi)) return new Response('Not found', { status: 404 });
  const release = await latest(ctx);
  const asset = (release?.assets || []).find((a) => a.name.endsWith(`-android-${abi}.apk`));
  if (!asset) return new Response('No release yet.', { status: 404 });
  return stream(asset.url, asset.name, 'application/vnd.android.package-archive', request);
}

async function source(request, ctx) {
  const release = await latest(ctx);
  if (!release) return new Response('No release yet.', { status: 404 });
  const tag = release.tag;
  const url = `https://codeload.github.com/${REPO}/tar.gz/refs/tags/${encodeURIComponent(tag)}`;
  return stream(url, `tarane-${tag.replace(/^v/, '')}-source.tar.gz`, 'application/gzip', request);
}

/** Streams a file from GitHub as if it were this site's own. */
async function stream(from, name, type, request) {
  const upstream = await fetch(from, { method: request.method, redirect: 'follow', headers: { 'user-agent': 'tarane-site' } });
  if (!upstream.ok) throw new Error(`download answered ${upstream.status}`);
  const headers = new Headers({
    'content-type': type,
    'content-disposition': `attachment; filename="${name}"`,
    'cache-control': 'public, max-age=3600',
    'x-content-type-options': 'nosniff',
  });
  const length = upstream.headers.get('content-length');
  if (length) headers.set('content-length', length);
  return new Response(request.method === 'HEAD' ? null : upstream.body, { status: 200, headers });
}
