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
internal data class Update(val version: String, val code: Long, val notes: String, val apk: Asset, val sums: Asset?)

/**
 * A version `X.Y.Z` (a leading `v`, as in a tag, is allowed) as the app's version code: the
 * same `major × 1,000,000 + minor × 1,000 + patch` as app/build.gradle.kts. Null if it isn't one.
 */
internal fun versionCode(version: String): Long? {
    val match = Regex("""v?(\d{1,4})\.(\d{1,3})\.(\d{1,3})""").matchEntire(version.trim()) ?: return null
    val (major, minor, patch) = match.destructured.toList().map(String::toLong)
    return major * 1_000_000 + minor * 1_000 + patch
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
    val apk = pickApk(release.assets, abis) ?: return null
    return Update(release.tag.trim().removePrefix("v"), code, release.notes.trim(), apk, release.assets.firstOrNull { it.name == SUMS })
}

/** The lowercase SHA-256 that a `sha256sum` listing gives for [name], or null when it lists none. */
internal fun checksumFor(sums: String, name: String): String? = sums.lineSequence().firstNotNullOfOrNull { line ->
    val parts = line.trim().split(Regex("""\s+"""), limit = 2)
    if (parts.size == 2 && parts[1].removePrefix("*") == name && parts[0].matches(Regex("[0-9a-fA-F]{64}"))) parts[0].lowercase()
    else null
}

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
