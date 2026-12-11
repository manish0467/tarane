package org.ytm.app.core

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.util.Log
import androidx.browser.customtabs.CustomTabsIntent
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Where Drive sync stands, for Settings. */
data class DriveState(
    /** This build has a Google client for Drive (docs/android/DRIVE_SYNC.md); without one there's nothing to show. */
    val available: Boolean = false,
    /** The Google account synced with, or null when not connected. */
    val account: String? = null,
    val syncing: Boolean = false,
    /** When the last sync finished (epoch ms). */
    val lastSync: Long? = null,
    val error: String? = null,
)

/**
 * Keeps the play log (Replay, History, Jams) in the user's own Google Drive, so every phone
 * they connect has all of it, and they can fetch it whenever they like ("Sync now").
 *
 * It lives in Tarane's hidden app folder in their Drive (scope `drive.appdata`): Tarane can see
 * nothing else there, and the user can delete it from Drive's settings (Manage apps). One file,
 * `plays.json.gz`, holds everything; each sync merges it with this phone's log ([mergeSnapshots]),
 * takes in what's new, and writes the result back.
 *
 * Sign-in is Google's OAuth in a Custom Tab, with PKCE, for an "Android" OAuth client with custom
 * URI schemes on; no Google Play services, so the F-Droid build has it too. The refresh token is
 * kept encrypted with the other credentials ([AndroidSecrets]).
 */
class DriveSync internal constructor(
    private val app: Application, private val plays: PlayLog, private val sessions: SavedSessions,
    private val scope: kotlinx.coroutines.CoroutineScope,
) {
    private val clientId = app.packageManager.getApplicationInfo(app.packageName, PackageManager.GET_META_DATA)
        .metaData?.getString(CLIENT_ID_KEY).orEmpty()
    private val redirect = "com.googleusercontent.apps.${clientId.removeSuffix(".apps.googleusercontent.com")}:/oauth2redirect"
    private val prefs = app.getSharedPreferences("drive_sync", Context.MODE_PRIVATE)
    private val secrets = AndroidSecrets(app)
    private val mutex = Mutex()
    private var access: Pair<String, Long>? = null
    private var sessionsChecked = 0L
    private var pendingWrite: kotlinx.coroutines.Job? = null

    init {
        // A session saved, renamed or deleted goes to Drive a moment later (changes in a row go together).
        sessions.changed = {
            pendingWrite?.cancel()
            pendingWrite = scope.launch {
                kotlinx.coroutines.delay(3_000)
                refreshSessions(force = true)
            }
        }
    }

    private val mutable = MutableStateFlow(DriveState(
        available = clientId.isNotEmpty(),
        account = prefs.getString(ACCOUNT, null),
        lastSync = prefs.getLong(LAST_SYNC, 0L).takeIf { it > 0 },
    ))
    val state = mutable.asStateFlow()

    /** Opens Google's sign-in, asking for Tarane's Drive folder; the answer comes to [DriveSignInActivity]. */
    fun connect(context: Context) {
        if (clientId.isEmpty()) return
        val verifier = random(64)
        val challenge = Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()),
            Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        val state = random(24)
        prefs.edit().putString(VERIFIER, verifier).putString(STATE, state).apply()
        val uri = Uri.parse(AUTH).buildUpon()
            .appendQueryParameter("client_id", clientId)
            .appendQueryParameter("redirect_uri", redirect)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("scope", SCOPES)
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("state", state)
            // A long-lived token every time, even for an account that said yes before.
            .appendQueryParameter("access_type", "offline")
            .appendQueryParameter("prompt", "consent")
            .build()
        mutable.update { it.copy(error = null) }
        val tab = CustomTabsIntent.Builder().build()
        if (context !is Activity) tab.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            tab.launchUrl(context, uri)
        } catch (_: android.content.ActivityNotFoundException) {
            mutable.update { it.copy(error = "No browser to sign in with.") }
        }
    }

    /** Google's answer to [connect]: trades the code for tokens, then syncs. */
    internal suspend fun finishSignIn(answer: Uri) {
        val expected = prefs.getString(STATE, null)
        val verifier = prefs.getString(VERIFIER, null)
        prefs.edit().remove(STATE).remove(VERIFIER).apply()
        val code = answer.getQueryParameter("code")
        if (expected == null || verifier == null || answer.getQueryParameter("state") != expected || code == null) {
            // Cancelled ("access_denied"), or not an answer to our request.
            if (answer.getQueryParameter("error") == null && expected != null) mutable.update { it.copy(error = "Couldn't connect to Google Drive.") }
            return
        }
        try {
            val tokens = withContext(Dispatchers.IO) {
                post(TOKEN, mapOf("code" to code, "client_id" to clientId, "redirect_uri" to redirect,
                    "grant_type" to "authorization_code", "code_verifier" to verifier))
            }
            val refresh = tokens.optString("refresh_token").ifEmpty { throw IOException("no refresh token") }
            withContext(Dispatchers.IO) { secrets.set(REFRESH, refresh.toByteArray()) }
            access = tokens.getString("access_token") to System.currentTimeMillis() + tokens.optLong("expires_in", 3600) * 1000
            val email = tokens.optString("id_token").takeIf { it.isNotEmpty() }?.let(::emailOf) ?: "your Google account"
            prefs.edit().putString(ACCOUNT, email).apply()
            mutable.update { it.copy(account = email, error = null) }
            schedule(app)
            sync()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Log.w(TAG, "Drive sign-in failed", e)
            mutable.update { it.copy(error = "Couldn't connect to Google Drive. Try again.") }
        }
    }

    /**
     * Merges this phone's play log with the one in Drive, both ways. Returns false when it
     * couldn't (not connected, offline, or Google wants the user to connect again).
     */
    suspend fun sync(): Boolean = mutex.withLock {
        if (state.value.account == null) return false
        mutable.update { it.copy(syncing = true, error = null) }
        try {
            withContext(Dispatchers.IO) {
                val token = accessToken()
                val file = findFile(token)
                val drive = file?.let { decode(download(token, it)) } ?: PlaySnapshot()
                val local = plays.snapshot()
                val merged = mergeSnapshots(local, drive)
                val changes = changesFor(local, merged)
                if (!changes.isEmpty) plays.apply(changes)
                // Only what Drive didn't have is worth sending.
                if (file == null || merged != mergeSnapshots(drive, drive)) upload(token, file, FILE_NAME, encode(merged))
                sessionsRound(token)
            }
            val now = System.currentTimeMillis()
            prefs.edit().putLong(LAST_SYNC, now).apply()
            mutable.update { it.copy(syncing = false, lastSync = now) }
            true
        } catch (cancelled: CancellationException) {
            mutable.update { it.copy(syncing = false) }
            throw cancelled
        } catch (e: Exception) {
            Log.w(TAG, "Drive sync failed", e)
            val message = when (e) {
                is Revoked -> "Google Drive needs you to connect again."
                is NewerFile -> "Update Tarane to sync: Drive has history from a newer version."
                is IOException -> "Couldn't reach Google Drive. It'll try again later."
                else -> "Syncing with Google Drive failed."
            }
            mutable.update { it.copy(syncing = false, error = message) }
            false
        }
    }

    /**
     * Brings saved sessions up to date with Drive, when connected: when they're shown, at most
     * every couple of minutes, or after a change here ([force]). Returns whether it could.
     */
    suspend fun refreshSessions(force: Boolean = false): Boolean = mutex.withLock {
        if (state.value.account == null) return false
        if (!force && !sessions.dirty && System.currentTimeMillis() - sessionsChecked < 120_000) return true
        try {
            withContext(Dispatchers.IO) { sessionsRound(accessToken()) }
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Log.w(TAG, "Saved sessions: Drive sync failed", e)
            false
        }
    }

    /**
     * One look at Drive's copy of the saved sessions: just its version, which is all it costs
     * when nothing changed. Downloaded only when another phone changed it, written only when
     * this phone has something Drive doesn't.
     */
    private suspend fun sessionsRound(token: String) {
        val at = sessions.changes
        val (file, version) = findFile(token, SESSIONS_FILE) ?: (null to 0L)
        sessionsChecked = System.currentTimeMillis()
        if (file != null && version == sessions.driveVersion && !sessions.dirty) return
        val drive = if (file != null && version != sessions.driveVersion) decodeSessions(download(token, file)) else null
        val merged = if (drive != null) sessions.takeIn(drive) else sessions.all()
        val behind = when {
            file == null -> merged.isNotEmpty()
            drive != null -> merged != mergeSessions(drive, emptyList())
            else -> sessions.dirty
        }
        val written = if (behind) upload(token, file, SESSIONS_FILE, encodeSessions(merged)) else version
        sessions.synced(at, written)
    }

    /** Stops syncing; with [deleteFromDrive], also deletes Tarane's files from the user's Drive. */
    suspend fun disconnect(deleteFromDrive: Boolean) = mutex.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                val token = accessToken()
                if (deleteFromDrive) for (name in listOf(FILE_NAME, SESSIONS_FILE)) {
                    findFile(token, name)?.let { (id, _) -> request("DELETE", "$FILES/$id", token) }
                }
                val refresh = secrets.get(REFRESH)?.decodeToString()
                if (refresh != null) post(REVOKE, mapOf("token" to refresh))
            }.onFailure { Log.w(TAG, "Drive disconnect: couldn't reach Google", it) }
            secrets.delete(REFRESH)
            access = null
            prefs.edit().clear().apply()
            sessions.forgetDrive()
        }
        WorkManager.getInstance(app).cancelUniqueWork(PERIODIC)
        mutable.value = DriveState(available = clientId.isNotEmpty())
    }

    /** Starts syncing about twice a day, on any network, and once now; when connected. */
    internal fun schedule(context: Context) {
        if (state.value.account == null) return
        val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        val work = WorkManager.getInstance(context)
        work.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<DriveSyncWorker>(12, TimeUnit.HOURS).setConstraints(network).build())
        work.enqueueUniqueWork(NOW, ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<DriveSyncWorker>().setConstraints(network).build())
    }

    private fun accessToken(): String {
        access?.let { (token, until) -> if (System.currentTimeMillis() < until - 60_000) return token }
        val refresh = secrets.get(REFRESH)?.decodeToString() ?: throw Revoked()
        val tokens = try {
            post(TOKEN, mapOf("refresh_token" to refresh, "client_id" to clientId, "grant_type" to "refresh_token"))
        } catch (e: HttpError) {
            // invalid_grant: revoked, the password changed, or unused for six months.
            if (e.status == 400 || e.status == 401) throw Revoked() else throw e
        }
        val token = tokens.getString("access_token")
        access = token to System.currentTimeMillis() + tokens.optLong("expires_in", 3600) * 1000
        return token
    }

    /** The file called [name] in Tarane's Drive folder, and its version (which every change raises). */
    private fun findFile(token: String, name: String): Pair<String, Long>? {
        val query = URLEncoder.encode("name = '$name' and trashed = false", "UTF-8")
        val list = JSONObject(request("GET", "$FILES?spaces=appDataFolder&fields=files(id,version)&q=$query", token).decodeToString())
        val file = list.optJSONArray("files")?.optJSONObject(0) ?: return null
        val id = file.optString("id").takeIf { it.isNotEmpty() } ?: return null
        return id to (file.optString("version").toLongOrNull() ?: 0L)
    }

    private fun findFile(token: String): String? = findFile(token, FILE_NAME)?.first

    private fun download(token: String, id: String) = request("GET", "$FILES/$id?alt=media", token)

    /** Writes [body] to file [id], or a new file called [name]; returns the file's new version. */
    private fun upload(token: String, id: String?, name: String, body: ByteArray): Long {
        val answer = if (id != null) {
            request("PATCH", "$UPLOAD/$id?uploadType=media&fields=version", token, body, "application/gzip")
        } else {
            create(token, name, body)
        }
        return JSONObject(answer.decodeToString()).optString("version").toLongOrNull() ?: 0L
    }

    private fun create(token: String, name: String, body: ByteArray): ByteArray {
        val boundary = "tarane-" + random(16)
        val metadata = JSONObject().put("name", name).put("parents", JSONArray().put("appDataFolder")).toString()
        val multipart = ByteArrayOutputStream().apply {
            write("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$metadata\r\n".toByteArray())
            write("--$boundary\r\nContent-Type: application/gzip\r\n\r\n".toByteArray())
            write(body)
            write("\r\n--$boundary--\r\n".toByteArray())
        }.toByteArray()
        return request("POST", "$UPLOAD?uploadType=multipart&fields=id,version", token, multipart, "multipart/related; boundary=$boundary")
    }

    private fun request(method: String, url: String, token: String, body: ByteArray? = null, type: String? = null): ByteArray {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            // HttpURLConnection has no PATCH; Google's APIs take it as an override.
            connection.requestMethod = if (method == "PATCH") "POST" else method
            if (method == "PATCH") connection.setRequestProperty("X-HTTP-Method-Override", "PATCH")
            connection.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", type)
                connection.outputStream.use { it.write(body) }
            }
            val status = connection.responseCode
            if (status == 401) { access = null; throw IOException("Drive: HTTP 401") }
            if (status !in 200..299) throw HttpError(status)
            return connection.inputStream.use { it.readBytes() }
        } finally {
            connection.disconnect()
        }
    }

    private fun post(url: String, form: Map<String, String>): JSONObject {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            val body = form.entries.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
            connection.outputStream.use { it.write(body.toByteArray()) }
            val status = connection.responseCode
            if (status !in 200..299) throw HttpError(status)
            val text = connection.inputStream.use { it.readBytes().decodeToString() }
            return if (text.isBlank()) JSONObject() else JSONObject(text)
        } finally {
            connection.disconnect()
        }
    }

    private class HttpError(val status: Int) : IOException("HTTP $status")
    private class Revoked : Exception("Drive access was revoked")
    internal class NewerFile : Exception("Drive file is from a newer Tarane")

    companion object {
        private const val TAG = "DriveSync"
        private const val CLIENT_ID_KEY = "tarane.drive.clientId"
        private const val AUTH = "https://accounts.google.com/o/oauth2/v2/auth"
        private const val TOKEN = "https://oauth2.googleapis.com/token"
        private const val REVOKE = "https://oauth2.googleapis.com/revoke"
        private const val FILES = "https://www.googleapis.com/drive/v3/files"
        private const val UPLOAD = "https://www.googleapis.com/upload/drive/v3/files"
        /** Tarane's own hidden folder in Drive, and the account's email to show which one. */
        private const val SCOPES = "https://www.googleapis.com/auth/drive.appdata openid email"
        private const val FILE_NAME = "plays.json.gz"
        private const val SESSIONS_FILE = "sessions.json.gz"
        private const val REFRESH = "drive_refresh_token"
        private const val ACCOUNT = "account"
        private const val LAST_SYNC = "last_sync"
        private const val VERIFIER = "verifier"
        private const val STATE = "state"
        internal const val PERIODIC = "drive-sync"
        private const val NOW = "drive-sync-now"
    }
}

/** A URL-safe random string of [length] characters. */
private fun random(length: Int): String {
    val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"
    val random = SecureRandom()
    return String(CharArray(length) { alphabet[random.nextInt(alphabet.length)] })
}

/** The email in a Google ID token (a JWT straight from Google's token endpoint over TLS, so not checked again). */
private fun emailOf(idToken: String): String? = runCatching {
    val payload = idToken.split('.')[1]
    JSONObject(Base64.decode(payload, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP).decodeToString()).optString("email")
}.getOrNull()?.takeIf { it.isNotEmpty() }

/** Google's browser sign-in for Drive sync comes back here, and goes straight on to [DriveSync]. */
class DriveSignInActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val answer = intent?.data
        val music = (application as YtmApplication).music
        if (answer != null) music.applicationScope.launch { music.drive.finishSignIn(answer) }
        // Back to the app, where Settings shows how it went; clearing what's above it closes the
        // sign-in tab, which is in the app's task too.
        packageManager.getLaunchIntentForPackage(packageName)?.let {
            startActivity(it.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }
        finish()
    }
}

/** Syncs with Drive in the background (see [DriveSync.schedule]). */
class DriveSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val drive = (applicationContext as YtmApplication).music.drive
        if (drive.state.value.account == null) return Result.success()
        return if (drive.sync()) Result.success() else Result.retry()
    }
}

// The file in Drive: the snapshot as gzipped JSON. Field names are kept short; version 1.

internal fun encode(snapshot: PlaySnapshot): ByteArray {
    val json = JSONObject()
        .put("version", 1)
        .put("clearedAt", snapshot.clearedAt)
        .put("plays", JSONArray(snapshot.plays.map { p ->
            JSONObject().put("v", p.videoId).put("t", p.title).put("a", p.artist).putOpt("ai", p.artistId)
                .putOpt("al", p.album).putOpt("ali", p.albumId).putOpt("c", p.cover).put("d", p.durationMs)
                .put("at", p.playedAt).put("l", p.listenedMs).putOpt("j", p.jamId).putOpt("by", p.addedBy)
        }))
        .put("jams", JSONArray(snapshot.jams.map { j ->
            JSONObject().put("id", j.id).put("code", j.code).put("host", j.host).put("at", j.startedAt).putOpt("end", j.endedAt)
        }))
        .put("members", JSONArray(snapshot.members.map { m ->
            JSONObject().put("j", m.jamId).put("m", m.memberId).put("n", m.name).put("you", m.you)
                .put("at", m.joinedAt).putOpt("left", m.leftAt)
        }))
        .put("reactions", JSONArray(snapshot.reactions.map { r ->
            JSONObject().put("j", r.jamId).putOpt("v", r.videoId).put("e", r.emoji).put("n", r.name).put("you", r.you).put("at", r.at)
        }))
        .put("votes", JSONArray(snapshot.votes.map { v ->
            JSONObject().put("j", v.jamId).put("v", v.videoId).put("up", v.up).put("down", v.down)
        }))
    return ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(json.toString().toByteArray()) } }.toByteArray()
}

internal fun decode(bytes: ByteArray): PlaySnapshot {
    val json = JSONObject(GZIPInputStream(bytes.inputStream()).use { it.readBytes().decodeToString() })
    // A file from a newer Tarane that this one can't read: start from this phone's alone rather than lose it.
    if (json.optInt("version", 1) > 1) throw DriveSync.NewerFile()
    fun JSONObject.str(key: String) = if (isNull(key)) null else optString(key)
    fun JSONObject.long(key: String) = if (isNull(key) || !has(key)) null else getLong(key)
    fun <T> JSONObject.rows(key: String, read: (JSONObject) -> T): List<T> {
        val array = optJSONArray(key) ?: return emptyList()
        return (0 until array.length()).map { read(array.getJSONObject(it)) }
    }
    return PlaySnapshot(
        clearedAt = json.optLong("clearedAt", 0),
        plays = json.rows("plays") { p ->
            PlayRow(videoId = p.getString("v"), title = p.getString("t"), artist = p.getString("a"), artistId = p.str("ai"),
                album = p.str("al"), albumId = p.str("ali"), cover = p.str("c"), durationMs = p.getLong("d"),
                playedAt = p.getLong("at"), listenedMs = p.getLong("l"), jamId = p.str("j"), addedBy = p.str("by"))
        },
        jams = json.rows("jams") { j -> JamRow(j.getString("id"), j.getString("code"), j.getBoolean("host"), j.getLong("at"), j.long("end")) },
        members = json.rows("members") { m ->
            JamMemberRow(jamId = m.getString("j"), memberId = m.getString("m"), name = m.getString("n"), you = m.getBoolean("you"),
                joinedAt = m.getLong("at"), leftAt = m.long("left"))
        },
        reactions = json.rows("reactions") { r ->
            JamReactionRow(jamId = r.getString("j"), videoId = r.str("v"), emoji = r.getString("e"), name = r.getString("n"),
                you = r.getBoolean("you"), at = r.getLong("at"))
        },
        votes = json.rows("votes") { v -> JamVoteRow(v.getString("j"), v.getString("v"), v.getInt("up"), v.getInt("down")) },
    )
}
