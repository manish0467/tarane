package org.ytm.app.playback

import android.content.Context
import android.media.AudioManager
import androidx.media3.common.C
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.ytm.app.core.MusicRepository
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Lightweight local-network Wi-Fi Web Remote server (pure Kotlin HTTP/1.1, zero external dependencies).
 * Only binds when the user explicitly turns on Settings → Connections → Wi-Fi Web Remote.
 */
internal class WifiWebRemote(
    private val context: Context,
    private val player: ExoPlayer,
    private val liveLyrics: StateFlow<LiveLine?>,
    private val music: MusicRepository,
    private val scope: CoroutineScope,
) {
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    @Volatile private var sessionToken: String = ""

    fun setEnabled(enabled: Boolean) {
        if (enabled) start() else stop()
    }

    @Synchronized
    private fun start() {
        if (acceptJob?.isActive == true) return
        acceptJob = scope.launch(Dispatchers.IO) {
            val ip = localLanIpv4() ?: return@launch
            val address = InetAddress.getByName(ip)
            val socket = runCatching { ServerSocket(DEFAULT_PORT, 8, address) }
                .recoverCatching { ServerSocket(0, 8, address) }
                .getOrNull() ?: return@launch
            try {
                synchronized(this@WifiWebRemote) {
                    if (!isActive) return@launch
                    serverSocket = socket
                    sessionToken = generateSessionToken()
                    music.wifiRemoteUrl.value = "http://$ip:${socket.localPort}/#token=$sessionToken"
                }
                while (isActive && !socket.isClosed) {
                    val client = runCatching { socket.accept() }.getOrNull() ?: break
                    launch {
                        try {
                            handleClient(client)
                        } catch (_: IOException) {
                            // Idle browsers can time out or disconnect mid-response.
                        }
                    }.invokeOnCompletion { runCatching { client.close() } }
                }
            } finally {
                runCatching { socket.close() }
                synchronized(this@WifiWebRemote) {
                    if (serverSocket === socket) {
                        serverSocket = null
                        sessionToken = ""
                        music.wifiRemoteUrl.value = null
                    }
                }
            }
        }
    }

    @Synchronized
    fun stop() {
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        sessionToken = ""
        music.wifiRemoteUrl.value = null
    }

    private suspend fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 5000
            val reader = BufferedReader(InputStreamReader(s.getInputStream()))
            var remaining = 16 * 1024
            fun line(): String? {
                val text = StringBuilder()
                while (remaining-- > 0) {
                    when (val c = reader.read()) {
                        -1 -> return null
                        10 -> return text.toString().removeSuffix("\r")
                        else -> text.append(c.toChar())
                    }
                }
                return null
            }
            val requestLine = line() ?: return
            val headers = HashMap<String, String>()
            var headerLines = 0
            while (headerLines < 64) {
                val line = line() ?: return
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
                }
                headerLines++
            }
            val parts = requestLine.split(' ')
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val target = parts[1]
            val path = target.substringBefore('?')
            val query = target.substringAfter('?', "")
            val params = parseQueryParams(query)
            val providedToken = headers["x-tarane-token"]
            val origin = headers["origin"]
            val host = headers["host"]

            when {
                method == "GET" && path == "/" -> {
                    writeHttp(s, 200, "text/html; charset=utf-8", REMOTE_HTML.toByteArray(Charsets.UTF_8))
                }
                method == "GET" && path == "/api/state" -> {
                    val check = authorizeRemoteRequest(method, path, sessionToken, providedToken, origin, host)
                    if (check != 200) {
                        writeHttp(s, check, "application/json; charset=utf-8", """{"error":"unauthorized"}""".toByteArray(Charsets.UTF_8))
                        return
                    }
                    val json = snapshotStateJson()
                    writeHttp(s, 200, "application/json; charset=utf-8", json.toByteArray(Charsets.UTF_8))
                }
                path == "/api/control" -> {
                    val check = authorizeRemoteRequest(method, path, sessionToken, providedToken, origin, host)
                    if (check != 200) {
                        writeHttp(s, check, "application/json; charset=utf-8", """{"error":"forbidden"}""".toByteArray(Charsets.UTF_8))
                        return
                    }
                    applyControl(params)
                    val json = snapshotStateJson()
                    writeHttp(s, 200, "application/json; charset=utf-8", json.toByteArray(Charsets.UTF_8))
                }
                else -> {
                    writeHttp(s, 404, "text/plain; charset=utf-8", "Not found".toByteArray(Charsets.UTF_8))
                }
            }
        }
    }

    private suspend fun applyControl(params: Map<String, String>) {
        val action = params["action"] ?: return
        withContext(Dispatchers.Main.immediate) {
            when (action) {
                "toggle" -> {
                    if (player.playWhenReady) player.pause()
                    else {
                        if (player.playbackState == androidx.media3.common.Player.STATE_IDLE) player.prepare()
                        player.play()
                    }
                }
                "next" -> if (player.hasNextMediaItem()) player.seekToNextMediaItem()
                "prev" -> {
                    if (player.currentPosition > 3500L) player.seekTo(0L)
                    else if (player.hasPreviousMediaItem()) player.seekToPreviousMediaItem()
                }
                "seek" -> {
                    val pos = params["pos"]?.toLongOrNull() ?: return@withContext
                    val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: Long.MAX_VALUE
                    player.seekTo(pos.coerceIn(0L, dur))
                }
                "jump" -> {
                    val idx = params["index"]?.toIntOrNull() ?: return@withContext
                    if (idx in 0 until player.mediaItemCount) {
                        player.seekToDefaultPosition(idx)
                        if (!player.playWhenReady) player.play()
                    }
                }
                "vol" -> {
                    val pct = params["level"]?.toIntOrNull()?.coerceIn(0, 100) ?: return@withContext
                    val am = context.getSystemService(AudioManager::class.java) ?: return@withContext
                    val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                    val target = ((pct / 100f) * max).toInt().coerceIn(0, max)
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
                }
            }
        }
    }

    private suspend fun snapshotStateJson(): String = withContext(Dispatchers.Main.immediate) {
        val item = player.currentMediaItem
        val meta = item?.mediaMetadata
        val title = meta?.title?.toString().orEmpty()
        val artist = meta?.artist?.toString().orEmpty()
        val artwork = meta?.artworkUri?.toString().orEmpty()
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        val pos = player.currentPosition.coerceAtLeast(0L)
        val curIdx = player.currentMediaItemIndex
        val am = context.getSystemService(AudioManager::class.java)
        val volPct = if (am != null) {
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            (am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max).coerceIn(0, 100)
        } else 100
        val lyric = liveLyrics.value?.line?.takeIf { it.isNotBlank() && it != "♪" }.orEmpty()
        val queue = JSONArray()
        val start = (curIdx - 2).coerceAtLeast(0)
        val end = (start + 30).coerceAtMost(player.mediaItemCount)
        for (i in start until end) {
            val qItem = player.getMediaItemAt(i)
            queue.put(
                JSONObject()
                    .put("index", i)
                    .put("title", qItem.mediaMetadata.title?.toString().orEmpty())
                    .put("artist", qItem.mediaMetadata.artist?.toString().orEmpty())
                    .put("active", i == curIdx),
            )
        }
        JSONObject()
            .put("playing", player.playWhenReady && player.playbackState != androidx.media3.common.Player.STATE_ENDED)
            .put("title", title)
            .put("artist", artist)
            .put("artwork", artwork)
            .put("lyric", lyric)
            .put("positionMs", pos)
            .put("durationMs", duration)
            .put("volume", volPct)
            .put("currentIndex", curIdx)
            .put("queue", queue)
            .toString()
    }

    private fun writeHttp(socket: Socket, status: Int, contentType: String, body: ByteArray) {
        val statusText = when (status) {
            200 -> "OK"
            401 -> "Unauthorized"
            403 -> "Forbidden"
            405 -> "Method Not Allowed"
            else -> "Not Found"
        }
        val headers = buildString {
            append("HTTP/1.1 $status $statusText\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${body.size}\r\n")
            append("Cache-Control: no-store\r\n")
            append("Referrer-Policy: no-referrer\r\n")
            append("X-Frame-Options: DENY\r\n")
            append("Connection: close\r\n\r\n")
        }.toByteArray(Charsets.US_ASCII)
        val out = socket.getOutputStream()
        out.write(headers)
        out.write(body)
        out.flush()
    }

    companion object {
        const val DEFAULT_PORT = 8765
        private const val TOKEN_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        private val secureRandom = SecureRandom()

        internal fun generateSessionToken(length: Int = 26): String = buildString(length) {
            repeat(length) { append(TOKEN_ALPHABET[secureRandom.nextInt(TOKEN_ALPHABET.length)]) }
        }

        /**
         * Pure request authorization check for the LAN Web Remote:
         * - Requires POST for `/api/control` (blocks GET/<img> CSRF).
         * - Rejects cross-origin `Origin` headers (must match `Host` when present).
         * - Verifies the session token in constant time.
         * Returns HTTP status code (`200`, `401`, `403`, or `405`).
         */
        internal fun authorizeRemoteRequest(
            method: String,
            path: String,
            expectedToken: String,
            providedToken: String?,
            origin: String?,
            host: String?,
        ): Int {
            if (path == "/api/control" && !method.equals("POST", ignoreCase = true)) return 405
            if (!origin.isNullOrBlank()) {
                val originHost = runCatching {
                    val u = URI(origin)
                    val p = if (u.port > 0) ":${u.port}" else ""
                    "${u.host}$p"
                }.getOrNull()
                if (originHost == null || host.isNullOrBlank() || !originHost.equals(host, ignoreCase = true)) {
                    return 403
                }
            }
            if (expectedToken.isEmpty() || providedToken.isNullOrEmpty()) return 401
            val a = expectedToken.toByteArray(Charsets.UTF_8)
            val b = providedToken.toByteArray(Charsets.UTF_8)
            return if (MessageDigest.isEqual(a, b)) 200 else 401
        }

        internal fun parseQueryParams(query: String): Map<String, String> =
            query.split('&').mapNotNull { pair ->
                val idx = pair.indexOf('=')
                if (idx <= 0) null
                else {
                    val k = runCatching { URLDecoder.decode(pair.substring(0, idx), "UTF-8") }.getOrDefault("")
                    val v = runCatching { URLDecoder.decode(pair.substring(idx + 1), "UTF-8") }.getOrDefault("")
                    if (k.isBlank()) null else k to v
                }
            }.toMap()

        internal fun localLanIpv4(): String? = runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            ifaces
                .filter { it.isUp && !it.isLoopback && !it.isVirtual }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { !it.isLoopbackAddress && it.isSiteLocalAddress }
                ?.hostAddress
        }.getOrNull()
    }
}

private val REMOTE_HTML = """
<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8"/>
<meta name="viewport" content="width=device-width,initial-scale=1"/>
<title>Tarane · Wi-Fi Remote</title>
<style>
  :root{color-scheme:dark}
  *{box-sizing:border-box;font-family:system-ui,-apple-system,Segoe UI,Roboto,sans-serif}
  body{margin:0;min-height:100vh;background:radial-gradient(circle at 20% 20%,#2c1928,#0b0b12 65%);color:#f7f4f1;display:flex;justify-content:center;padding:24px 16px}
  .shell{width:100%;max-width:520px;display:flex;flex-direction:column;gap:16px}
  .card{background:rgba(255,255,255,.07);backdrop-filter:blur(22px);border:1px solid rgba(255,255,255,.14);border-radius:24px;padding:20px}
  .hero{display:flex;gap:16px;align-items:center}
  .art{width:88px;height:88px;border-radius:16px;object-fit:cover;background:rgba(255,255,255,.08);flex-shrink:0}
  .meta{min-width:0;flex:1}
  .title{font-size:20px;font-weight:700;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
  .artist{font-size:14px;color:rgba(255,255,255,.7);margin-top:4px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
  .lyric{margin-top:14px;font-size:15px;font-style:italic;color:#ffd4dc;min-height:22px;text-align:center}
  input[type=range]{width:100%;accent-color:#ff4d67;cursor:pointer}
  .times{display:flex;justify-content:space-between;font-size:12px;color:rgba(255,255,255,.6)}
  .controls{display:flex;justify-content:center;align-items:center;gap:18px;margin-top:14px}
  button{border:1px solid rgba(255,255,255,.18);background:rgba(255,255,255,.1);color:#fff;border-radius:999px;padding:12px 18px;font-size:15px;font-weight:600;cursor:pointer}
  button.primary{background:#fff;color:#111;border:none;padding:14px 28px;font-size:16px}
  .vol{display:flex;align-items:center;gap:10px;margin-top:14px;font-size:13px;color:rgba(255,255,255,.75)}
  .qhead{font-size:13px;text-transform:uppercase;letter-spacing:.08em;color:rgba(255,255,255,.55);margin-bottom:10px}
  .qlist{display:flex;flex-direction:column;gap:6px;max-height:320px;overflow:auto}
  .qrow{display:flex;flex-direction:column;padding:10px 12px;border-radius:14px;cursor:pointer;background:rgba(255,255,255,.04)}
  .qrow.active{background:rgba(255,77,103,.24);border:1px solid rgba(255,77,103,.45)}
  .qrow small{color:rgba(255,255,255,.62)}
</style>
</head>
<body>
<div class="shell">
  <div id="authCard" class="card" style="display:none">
    <div class="title" style="font-size:17px">Enter Remote PIN / Token</div>
    <div class="artist" style="margin-bottom:12px">Scan the QR code in Tarane Settings or paste the token from the link.</div>
    <div style="display:flex;gap:8px">
      <input id="tokInput" type="text" placeholder="Token" style="flex:1;padding:10px 14px;border-radius:12px;border:1px solid rgba(255,255,255,.2);background:rgba(255,255,255,.08);color:#fff;font-size:15px"/>
      <button class="primary" style="padding:10px 18px" onclick="saveToken()">Unlock</button>
    </div>
  </div>
  <div id="mainCard" class="card">
    <div class="hero">
      <img id="art" class="art" alt=""/>
      <div class="meta">
        <div id="title" class="title">Nothing playing</div>
        <div id="artist" class="artist">Tarane Wi-Fi Remote</div>
      </div>
    </div>
    <div id="lyric" class="lyric"></div>
    <input id="seek" type="range" min="0" max="1000" value="0"/>
    <div class="times"><span id="pos">0:00</span><span id="dur">0:00</span></div>
    <div class="controls">
      <button onclick="cmd('prev')">Prev</button>
      <button id="playBtn" class="primary" onclick="cmd('toggle')">Play</button>
      <button onclick="cmd('next')">Next</button>
    </div>
    <div class="vol"><span>Vol</span><input id="vol" type="range" min="0" max="100" value="80" onchange="cmd('vol&level='+this.value)"/></div>
  </div>
  <div class="card">
    <div class="qhead">Queue</div>
    <div id="queue" class="qlist"></div>
  </div>
</div>
<script>
let durationMs=0;
let token=new URLSearchParams(location.hash.slice(1)).get('token')||sessionStorage.getItem('tarane_tok')||'';
if(token){sessionStorage.setItem('tarane_tok',token);if(location.hash)history.replaceState(null,'','/');}
function setAuthUi(locked){
  document.getElementById('authCard').style.display=locked?'block':'none';
  document.getElementById('mainCard').style.opacity=locked?'0.4':'1';
}
function saveToken(){
  const v=(document.getElementById('tokInput').value||'').trim().toUpperCase();
  if(!v)return;
  token=v;sessionStorage.setItem('tarane_tok',token);setAuthUi(false);poll();
}
function fmt(ms){const s=Math.max(0,Math.floor(ms/1000));return Math.floor(s/60)+':'+String(s%60).padStart(2,'0')}
function render(d){
  setAuthUi(false);
  durationMs=d.durationMs||0;
  document.getElementById('title').textContent=d.title||'Nothing playing';
  document.getElementById('artist').textContent=d.artist||'Tarane Wi-Fi Remote';
  document.getElementById('lyric').textContent=d.lyric?('“'+d.lyric+'”'):'';
  const art=document.getElementById('art');
  if(d.artwork&&art.src!==d.artwork)art.src=d.artwork;
  document.getElementById('playBtn').textContent=d.playing?'Pause':'Play';
  document.getElementById('pos').textContent=fmt(d.positionMs||0);
  document.getElementById('dur').textContent=fmt(durationMs);
  document.getElementById('seek').value=durationMs>0?Math.round((d.positionMs/durationMs)*1000):0;
  document.getElementById('vol').value=d.volume??80;
  const q=document.getElementById('queue');
  q.innerHTML=(d.queue||[]).map(it=>'<div class="qrow'+(it.active?' active':'')+'" onclick="cmd(\'jump&index='+it.index+'\')"><strong>'+esc(it.title)+'</strong><small>'+esc(it.artist)+'</small></div>').join('');
}
function esc(s){return (s||'').replace(/[&<>"]/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;'}[c]))}
async function poll(){
  if(!token){setAuthUi(true);return;}
  try{const r=await fetch('/api/state',{headers:{'X-Tarane-Token':token}});if(r.status===401||r.status===403){setAuthUi(true);return;}if(r.ok)render(await r.json())}catch(e){}
}
async function cmd(a){
  if(!token){setAuthUi(true);return;}
  try{const r=await fetch('/api/control?action='+a,{method:'POST',headers:{'X-Tarane-Token':token}});if(r.status===401||r.status===403){setAuthUi(true);return;}if(r.ok)render(await r.json())}catch(e){}
}
document.getElementById('seek').addEventListener('change',e=>{if(durationMs>0)cmd('seek&pos='+Math.round((e.target.value/1000)*durationMs))});
poll();setInterval(poll,1200);
</script>
</body>
</html>
""".trimIndent()
