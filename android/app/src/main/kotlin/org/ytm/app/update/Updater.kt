package org.ytm.app.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.edit
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.net.toUri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Where the updater is. Every state past [Available] carries the update it is about. */
internal sealed interface UpdateState {
    val update: Update? get() = null

    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(override val update: Update) : UpdateState
    /** Android must allow Tarane to install apps first; its settings page is open. */
    data class NeedsPermission(override val update: Update) : UpdateState
    data class Downloading(override val update: Update, val done: Long, val total: Long) : UpdateState
    /** Handed to Android's installer, which asks the user to confirm. */
    data class Installing(override val update: Update) : UpdateState
    data class Failed(val message: String, override val update: Update? = null) : UpdateState
}

/**
 * Tarane's self-updater: it asks GitHub for the latest release of [REPO], and when that is
 * newer, downloads the APK for this phone, checks it against the release's SHA256SUMS.txt and
 * that it is signed with the same key as the installed app, and hands it to Android's installer.
 * Debug builds never update themselves: they aren't signed with the release key.
 */
internal object Updater {
    private const val REPO = "manish0467/tarane"
    private const val EDGE_LATEST = "https://tarane.gettarane.workers.dev/api/update"
    private const val GITHUB_LATEST = "https://api.github.com/repos/$REPO/releases/latest"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null

    private val mutableState = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = mutableState.asStateFlow()

    /** Whether the update dialog is up. */
    private val mutableDialog = MutableStateFlow(false)
    val dialog: StateFlow<Boolean> = mutableDialog.asStateFlow()

    private fun prefs(context: Context) = context.getSharedPreferences("updates", Context.MODE_PRIVATE)

    fun automatic(context: Context) = prefs(context).getBoolean("automatic", true)

    fun setAutomatic(context: Context, on: Boolean) = prefs(context).edit { putBoolean("automatic", on) }

    /**
     * Whether this build can update itself: a debug build is signed with another key, and
     * F-Droid's build gets its updates from F-Droid.
     */
    fun supported(context: Context) =
        org.ytm.app.BuildConfig.SELF_UPDATE && context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0

    /**
     * Each time Tarane opens or comes back to the screen, if automatic checks are on: asks GitHub when
     * its last answer is over [RECHECK_MS] old. Nothing happens while an update is being downloaded or
     * installed. An update already found and closed with a tap outside is offered again.
     */
    fun checkIfDue(context: Context) {
        val app = context.applicationContext
        if (!supported(app) || !automatic(app) || job?.isActive == true) return
        if (mutableState.value.let { it is UpdateState.Downloading || it is UpdateState.Installing || it is UpdateState.NeedsPermission }) return
        (mutableState.value as? UpdateState.Available)?.update?.let { found ->
            val prefs = prefs(app)
            if (mayOffer(found.version, prefs.getString("skipped", null), prefs.getString("snoozed", null),
                    prefs.getLong("snoozed_at", 0), System.currentTimeMillis())) {
                mutableDialog.value = true
                return
            }
        }
        if (!checkDue(prefs(app).getLong("last_check", 0), System.currentTimeMillis())) return
        check(app, manual = false)
    }

    /** Asks GitHub for the latest release. A manual check always shows what it found. */
    fun check(context: Context, manual: Boolean) {
        val app = context.applicationContext
        if (job?.isActive == true) return
        if (!supported(app)) {
            mutableState.value = UpdateState.Failed("This is a debug build: it doesn't update itself.")
            return
        }
        mutableState.value = UpdateState.Checking
        job = scope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { latest() } }
            val release = result.getOrElse { error ->
                // Offline or refused: the next start or return to the app tries again.
                mutableState.value = if (manual) UpdateState.Failed(describe(error)) else UpdateState.Idle
                return@launch
            }
            prefs(app).edit { putLong("last_check", System.currentTimeMillis()) }
            val update = release?.let { newer(it, installedCode(app), Build.SUPPORTED_ABIS.toList()) }
            if (update == null) {
                mutableState.value = UpdateState.UpToDate
                withContext(Dispatchers.IO) { folder(app).deleteRecursively() }
            } else {
                mutableState.value = UpdateState.Available(update)
                val prefs = prefs(app)
                mutableDialog.value = manual || mayOffer(
                    update.version,
                    skipped = prefs.getString("skipped", null),
                    snoozed = prefs.getString("snoozed", null),
                    snoozedAt = prefs.getLong("snoozed_at", 0),
                    now = System.currentTimeMillis(),
                )
            }
        }
    }

    /** Shows the dialog again for the update already found. */
    fun showDialog() {
        if (mutableState.value.update != null) mutableDialog.value = true
    }

    /** Closes the dialog without putting the update off; the next automatic check offers it again. */
    fun hide() {
        val state = mutableState.value
        if (state is UpdateState.Downloading || state is UpdateState.Installing) return
        mutableDialog.value = false
    }

    /** "Later": hides the dialog, and the automatic check offers this version again in a day. */
    fun later(context: Context) {
        val state = mutableState.value
        if (state is UpdateState.Downloading || state is UpdateState.Installing) return
        state.update?.let {
            prefs(context).edit { putString("snoozed", it.version); putLong("snoozed_at", System.currentTimeMillis()); remove("later") }
        }
        mutableDialog.value = false
    }

    /** "Skip this version": the automatic check won't offer it again; a newer one is offered as usual. */
    fun skip(context: Context) {
        val state = mutableState.value
        if (state is UpdateState.Downloading || state is UpdateState.Installing) return
        state.update?.let { prefs(context).edit { putString("skipped", it.version); remove("later") } }
        mutableDialog.value = false
    }

    /** "Update": downloads, checks and installs [update]. */
    fun install(context: Context, update: Update) {
        val app = context.applicationContext
        if (job?.isActive == true) return
        if (!app.packageManager.canRequestPackageInstalls()) {
            mutableState.value = UpdateState.NeedsPermission(update)
            val settings = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${app.packageName}".toUri())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { app.startActivity(settings) }
            return
        }
        mutableDialog.value = true
        mutableState.value = UpdateState.Downloading(update, 0, update.apk.size)
        job = scope.launch {
            try {
                val apk = withContext(Dispatchers.IO) { download(app, update) }
                withContext(Dispatchers.IO) { commit(app, apk) }
                mutableState.value = UpdateState.Installing(update)
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                mutableState.value = UpdateState.Failed(describe(error), update)
            }
        }
    }

    /** From [UpdateReceiver]: the installer's answer. On success Android restarts the app, so there is nothing to do. */
    fun installerSaid(status: Int, message: String?) {
        val update = mutableState.value.update
        mutableState.value = when (status) {
            PackageInstaller.STATUS_SUCCESS -> UpdateState.Idle
            PackageInstaller.STATUS_FAILURE_ABORTED -> update?.let { UpdateState.Available(it) } ?: UpdateState.Idle
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                UpdateState.Failed("Android couldn't install it over this copy of Tarane.", update)
            PackageInstaller.STATUS_FAILURE_STORAGE -> UpdateState.Failed("There isn't enough free space to install it.", update)
            else -> UpdateState.Failed(message?.takeIf { it.isNotBlank() }?.let { "Install failed: $it" } ?: "Install failed.", update)
        }
    }

    private fun latest(): Release? {
        // Prefer Tarane's edge-cached release endpoint (avoids GitHub's 60 req/hr/IP limit on carrier CGNAT).
        // Fall back to GitHub directly if the edge endpoint is unreachable or not yet deployed.
        runCatching { fetchRelease(EDGE_LATEST, github = false) }
            .onSuccess { return it }
        return fetchRelease(GITHUB_LATEST, github = true)
    }

    private fun fetchRelease(url: String, github: Boolean): Release? {
        val connection = open(url)
        try {
            if (github) connection.setRequestProperty("Accept", "application/vnd.github+json")
            when (val code = connection.responseCode) {
                HttpURLConnection.HTTP_OK -> Unit
                HttpURLConnection.HTTP_NOT_FOUND -> if (github) return null else throw IOException("Edge endpoint not found.")
                403, 429 -> throw IOException("GitHub is limiting requests. Try again later.")
                else -> throw IOException("Update server answered $code.")
            }
            val release = parseRelease(JSONObject(connection.inputStream.bufferedReader().use { it.readText() }))
            if (!github && (versionCode(release.tag) == null || release.assets.none { it.name == SUMS })) {
                throw IOException("Incomplete release data from Tarane.")
            }
            return release
        } finally {
            connection.disconnect()
        }
    }

    private fun download(context: Context, update: Update): File {
        val expected = update.sums.let { sums ->
            val connection = open(sums.url)
            try {
                if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("Couldn't download the checksums.")
                checksumFor(connection.inputStream.bufferedReader().use { it.readText() }, update.apk.name)
                    ?: throw IOException("Missing or ambiguous checksum for this APK.")
            } finally {
                connection.disconnect()
            }
        }
        val folder = folder(context).apply { deleteRecursively(); mkdirs() }
        val file = File(folder, update.apk.name)
        val digest = MessageDigest.getInstance("SHA-256")
        val connection = open(update.apk.url)
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("The download failed (${connection.responseCode}).")
            val total = connection.contentLengthLong.takeIf { it > 0 } ?: update.apk.size
            var done = 0L
            var shown = 0L
            connection.inputStream.use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        done += read
                        if (done - shown >= 256 * 1024 || done == total) {
                            shown = done
                            mutableState.value = UpdateState.Downloading(update, done, total)
                        }
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (expected != actual) {
            file.delete()
            throw IOException("The download was damaged. Try again.")
        }
        if (!sameSignerAndVersion(context, file, update)) {
            file.delete()
            throw IOException("The APK's identity, version or signing key didn't match. It wasn't installed.")
        }
        return file
    }

    private fun commit(context: Context, apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            .apply { setAppPackageName(context.packageName) }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("tarane.apk", 0, apk.length()).use { output ->
                apk.inputStream().use { it.copyTo(output) }
                session.fsync(output)
            }
            val answer = Intent(context, UpdateReceiver::class.java).setPackage(context.packageName)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            session.commit(PendingIntent.getBroadcast(context, id, answer, flags).intentSender)
        }
    }

    /** Whether [apk] is this app, signed with the same certificates as the copy installed. */
    private fun sameSignerAndVersion(context: Context, apk: File, update: Update): Boolean {
        val manager = context.packageManager
        val archive = archiveInfo(manager, apk) ?: return false
        if (archive.packageName != context.packageName || archive.versionName != update.version ||
            PackageInfoCompat.getLongVersionCode(archive) != update.code) return false
        val theirs = certificates(archive)
        return theirs.isNotEmpty() && theirs == certificates(installedInfo(context))
    }

    @Suppress("DEPRECATION")
    private fun archiveInfo(manager: PackageManager, apk: File): PackageInfo? {
        if (Build.VERSION.SDK_INT >= 28) {
            manager.getPackageArchiveInfo(apk.path, PackageManager.GET_SIGNING_CERTIFICATES)
                ?.takeIf { it.signingInfo != null }?.let { return it }
        }
        return manager.getPackageArchiveInfo(apk.path, PackageManager.GET_SIGNATURES)
    }

    @Suppress("DEPRECATION")
    private fun installedInfo(context: Context): PackageInfo =
        if (Build.VERSION.SDK_INT >= 28) context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        else context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)

    @Suppress("DEPRECATION")
    private fun certificates(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= 28 && info.signingInfo != null) info.signingInfo?.apkContentsSigners else info.signatures
        val sha = MessageDigest.getInstance("SHA-256")
        return signatures.orEmpty().mapTo(mutableSetOf()) { signature ->
            sha.digest(signature.toByteArray()).joinToString("") { "%02x".format(it) }
        }
    }

    private fun installedCode(context: Context): Long =
        PackageInfoCompat.getLongVersionCode(context.packageManager.getPackageInfo(context.packageName, 0))

    private fun folder(context: Context) = File(context.cacheDir, "updates")

    private fun open(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        setRequestProperty("User-Agent", "Tarane")
    }

    private fun describe(error: Throwable): String = when (error) {
        is java.net.UnknownHostException, is java.net.ConnectException, is java.net.SocketTimeoutException ->
            "Couldn't reach GitHub. Check your connection."
        else -> error.message?.takeIf { it.isNotBlank() } ?: "Something went wrong."
    }
}
