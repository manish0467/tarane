package org.ytm.app.update

import org.json.JSONObject

/** One file attached to a GitHub release. */
internal data class Asset(val name: String, val url: String, val size: Long)

/** A GitHub release, as much of it as the updater reads. */
internal data class Release(
    val tag: String,
    val notes: String,
    val assets: List<Asset>,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
)

/** A newer Tarane this phone can install: the APK for its ABI and the release's checksums. */
internal data class Update(val version: String, val code: Long, val notes: String, val apk: Asset, val sums: Asset)

/**
 * A version `X.Y.Z` (a leading `v`, as in a tag, is allowed) as the app's version code: the
 * same `major × 1,000,000 + minor × 1,000 + patch` as app/build.gradle.kts. Null if it isn't one.
 */
internal fun versionCode(version: String): Long? {
    val match = Regex("""v?(\d{1,4})\.(\d{1,3})\.(\d{1,3})""").matchEntire(version.trim()) ?: return null
    val (major, minor, patch) = match.destructured.toList().map(String::toLong)
    if (patch > 900) return null
    return (major * 1_000_000 + minor * 1_000 + patch).takeIf { it in 1..2_100_000_000L }
}

/** The release's APK for this phone: the first of its ABIs (best first) that has one, else the universal APK. */
internal fun pickApk(assets: List<Asset>, abis: List<String>): Asset? {
    val apks = assets.filter { it.name.startsWith("tarane-") && it.name.endsWith(".apk") }
    for (abi in abis) apks.firstOrNull { it.name.endsWith("-android-$abi.apk") }?.let { return it }
    return apks.firstOrNull { it.name.endsWith("-android-universal.apk") }
}

/** The update [release] offers over the installed version code, or null when it isn't newer or has no APK for this phone. */
internal fun newer(release: Release, installed: Long, abis: List<String>): Update? {
    if (release.draft || release.prerelease) return null
    val code = versionCode(release.tag) ?: return null
    if (code <= installed) return null
    val version = release.tag.trim().removePrefix("v")
    val names = (abis + "universal").map { "tarane-$version-android-$it.apk" }
    val apk = pickApk(release.assets.filter { it.name in names }, abis) ?: return null
    val sums = release.assets.singleOrNull { it.name == SUMS } ?: return null
    return Update(version, code, release.notes.trim(), apk, sums)
}

/** The lowercase SHA-256 that a `sha256sum` listing gives for [name], or null when it lists none. */
internal fun checksumFor(sums: String, name: String): String? = sums.lineSequence().mapNotNull { line ->
    val parts = line.trim().split(Regex("""\s+"""), limit = 2)
    if (parts.size == 2 && parts[1].removePrefix("*") == name && parts[0].matches(Regex("[0-9a-fA-F]{64}"))) parts[0].lowercase()
    else null
}.singleOrNull()

/** A release from GitHub's REST API (`/repos/{owner}/{repo}/releases/latest`). */
internal fun parseRelease(json: JSONObject): Release {
    val list = json.optJSONArray("assets")
    val assets = (0 until (list?.length() ?: 0)).mapNotNull { i ->
        val asset = list?.optJSONObject(i) ?: return@mapNotNull null
        val name = asset.optString("name")
        val url = asset.optString("browser_download_url")
        if (name.isEmpty() || !url.startsWith("https://")) null else Asset(name, url, asset.optLong("size"))
    }
    return Release(
        tag = json.optString("tag_name"),
        notes = if (json.isNull("body")) "" else json.optString("body"),
        assets = assets,
        draft = json.optBoolean("draft"),
        prerelease = json.optBoolean("prerelease"),
    )
}

internal const val SUMS = "SHA256SUMS.txt"

/** How long a check that got an answer counts: the app asks again when it opens or comes back after this. */
internal const val RECHECK_MS = 12 * 60 * 60 * 1000L

/** How long "Later" holds an update back from the automatic check. */
internal const val SNOOZE_MS = 24 * 60 * 60 * 1000L

/**
 * Whether an automatic check is due: never asked, the last answer is [RECHECK_MS] old, or
 * the clock went back since (the stored time is in the future, so it can't be trusted). Only answers
 * count: a failed check doesn't hold off the next one.
 */
internal fun checkDue(lastAnswered: Long, now: Long): Boolean =
    lastAnswered <= 0L || now < lastAnswered || now - lastAnswered >= RECHECK_MS

/**
 * Whether the automatic check may show the update dialog for [version]: not for the version the user
 * skipped, and not for one they put off with "Later" under [SNOOZE_MS] ago. A newer version than
 * either is offered straight away. A check from Settings shows what it found whatever this says.
 */
internal fun mayOffer(version: String, skipped: String?, snoozed: String?, snoozedAt: Long, now: Long): Boolean = when {
    version == skipped -> false
    version == snoozed -> now < snoozedAt || now - snoozedAt >= SNOOZE_MS
    else -> true
}
