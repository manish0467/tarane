package org.ytm.app.core

import android.content.Context
import android.os.Build
import org.json.JSONObject
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

data class CrashLogEntry(
    val id: String,
    val timestampMs: Long,
    val threadName: String,
    val exceptionType: String,
    val message: String,
    val appVersion: String,
    val deviceInfo: String,
    val stackTrace: String,
) {
    fun formatTimestamp(): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(timestampMs))

    fun formatSanitizedReport(): String = buildString {
        appendLine("Tarane Crash Report (local, sanitized)")
        appendLine("Time: ${formatTimestamp()}")
        appendLine("App: Tarane $appVersion")
        appendLine("Device: $deviceInfo")
        appendLine("Thread: $threadName")
        appendLine("Exception: $exceptionType${if (message.isNotBlank()) ": $message" else ""}")
        appendLine()
        appendLine(stackTrace.trim())
    }
}

private val REDACTION_PATTERNS: List<Pair<Regex, String>> = listOf(
    Regex("""(?i)\b(bearer|basic|sapisidhash)\s+[A-Za-z0-9._~+/=-]{8,}""") to "$1 [redacted]",
    Regex("""(?i)\b(authorization|cookie|set-cookie|x-goog-authuser|x-api-key)\s*[:=]\s*[^\r\n]+""") to "$1: [redacted]",
    Regex("""(?i)\b(?:https?|tarane|content)://\S+""") to "[redacted-link]",
    Regex("""(?i)\b(sp_dc|sapisid|__secure-3papisid|access_token|refresh_token|api_key|apikey|token|password|secret)\s*[:=]\s*[^\s,&;'"}\]]+""") to "$1=[redacted]",
    Regex("""\b(?:sk-[A-Za-z0-9_-]{16,}|AIza[0-9A-Za-z_-]{20,}|gh[pousr]_[A-Za-z0-9]{20,})\b""") to "[redacted-key]",
    Regex("""\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\b""") to "[redacted-email]",
    Regex("""/data/user/\d+/""") to "/data/user/[id]/",
)

/** Strips tokens, cookies, API keys, emails, and user IDs from crash messages and stack traces. */
fun sanitizeCrashText(raw: String): String {
    var out = raw
    for ((pattern, replacement) in REDACTION_PATTERNS) {
        out = pattern.replace(out, replacement)
    }
    return out.take(12_000)
}

/**
 * Zero-telemetry local crash capture & storage.
 *
 * Captures uncaught exceptions into private app storage (max 10 files), automatically scrubs
 * secrets/emails/cookies, and never sends anything over the network. Users can inspect, copy,
 * or attach a sanitized trace in Settings → About → Feedback & requests.
 */
object LocalCrashLog {
    private const val DIR_NAME = "crash_logs"
    private const val MAX_LOGS = 10
    private val installed = AtomicBoolean(false)

    fun install(context: Context) {
        if (!installed.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching { record(appContext, thread.name, throwable) }
            previous?.uncaughtException(thread, throwable)
        }
    }

    fun record(context: Context, threadName: String, throwable: Throwable): CrashLogEntry {
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        val version = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull().orEmpty().ifBlank { "?" }
        val device = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}"
        val entry = CrashLogEntry(
            id = UUID.randomUUID().toString().take(8),
            timestampMs = System.currentTimeMillis(),
            threadName = sanitizeCrashText(threadName).take(80),
            exceptionType = throwable.javaClass.name,
            message = sanitizeCrashText(throwable.message.orEmpty()).take(400),
            appVersion = version,
            deviceInfo = device,
            stackTrace = sanitizeCrashText(sw.toString()),
        )
        writeEntry(dir(context), entry)
        return entry
    }

    fun list(context: Context): List<CrashLogEntry> = readEntries(dir(context))

    fun delete(context: Context, id: String) {
        dir(context).listFiles()?.forEach { file ->
            if (file.name.contains("_$id.json")) file.delete()
        }
    }

    fun clear(context: Context) {
        dir(context).listFiles()?.forEach { it.delete() }
    }

    private fun dir(context: Context): File = File(context.filesDir, DIR_NAME).apply { mkdirs() }

    internal fun writeEntry(directory: File, entry: CrashLogEntry) {
        directory.mkdirs()
        val file = File(directory, "crash_${entry.timestampMs}_${entry.id}.json")
        file.writeText(encodeCrashEntry(entry).toString(2))
        val files = directory.listFiles { f -> f.isFile && f.name.endsWith(".json") }
            ?.sortedByDescending { it.name }
            .orEmpty()
        files.drop(MAX_LOGS).forEach { it.delete() }
    }

    internal fun readEntries(directory: File): List<CrashLogEntry> {
        if (!directory.isDirectory) return emptyList()
        return directory.listFiles { f -> f.isFile && f.name.endsWith(".json") }
            ?.sortedByDescending { it.name }
            ?.mapNotNull { file ->
                runCatching { decodeCrashEntry(JSONObject(file.readText())) }.getOrNull()
            }
            .orEmpty()
    }
}

internal fun encodeCrashEntry(entry: CrashLogEntry): JSONObject = JSONObject()
    .put("id", entry.id)
    .put("ts", entry.timestampMs)
    .put("thread", entry.threadName)
    .put("type", entry.exceptionType)
    .put("msg", entry.message)
    .put("ver", entry.appVersion)
    .put("dev", entry.deviceInfo)
    .put("trace", entry.stackTrace)

internal fun decodeCrashEntry(o: JSONObject): CrashLogEntry? {
    val id = o.optString("id").takeIf { it.isNotBlank() } ?: return null
    val type = o.optString("type").takeIf { it.isNotBlank() } ?: return null
    return CrashLogEntry(
        id = id,
        timestampMs = o.optLong("ts", 0L),
        threadName = o.optString("thread", "main"),
        exceptionType = type,
        message = o.optString("msg", ""),
        appVersion = o.optString("ver", "?"),
        deviceInfo = o.optString("dev", ""),
        stackTrace = o.optString("trace", ""),
    )
}
