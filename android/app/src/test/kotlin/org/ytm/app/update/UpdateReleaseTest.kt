package org.ytm.app.update

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdateReleaseTest {
    private fun apk(abi: String, version: String = "1.0.1") =
        Asset("tarane-$version-android-$abi.apk", "https://example.test/$abi.apk", 10)

    private val sums = Asset(SUMS, "https://example.test/sums", 1)
    private val all = listOf(apk("arm64-v8a"), apk("armeabi-v7a"), apk("x86_64"), apk("universal"), sums)

    @Test
    fun versions_become_the_same_codes_as_the_build() {
        assertEquals(1_000_000L, versionCode("1.0.0"))
        assertEquals(1_002_003L, versionCode("v1.2.3"))
        assertEquals(4_000L, versionCode("0.4.0"))
        assertNull(versionCode("1.0"))
        assertNull(versionCode("v1.0.0-beta"))
        assertNull(versionCode("1.1000.0"))
        assertNull(versionCode("1.3.901"))
        assertNull(versionCode("2100.0.1"))
        assertNull(versionCode("1.4.0-beta.1"))
    }

    @Test
    fun the_phones_best_abi_wins_then_universal() {
        assertEquals("tarane-1.0.1-android-arm64-v8a.apk", pickApk(all, listOf("arm64-v8a", "armeabi-v7a", "armeabi"))?.name)
        assertEquals("tarane-1.0.1-android-armeabi-v7a.apk", pickApk(all, listOf("armeabi-v7a", "armeabi"))?.name)
        assertEquals("tarane-1.0.1-android-universal.apk", pickApk(all, listOf("riscv64"))?.name)
        assertNull(pickApk(listOf(sums, Asset("other.apk", "https://example.test/o", 1)), listOf("arm64-v8a")))
    }

    @Test
    fun only_a_newer_full_release_is_offered() {
        val release = Release("v1.0.1", " Fixes \n", all)
        val update = newer(release, installed = 1_000_000, abis = listOf("arm64-v8a"))
        assertEquals("1.0.1", update?.version)
        assertEquals(1_000_001L, update?.code)
        assertEquals("Fixes", update?.notes)
        assertEquals(sums, update?.sums)
        assertNull(newer(release, installed = 1_000_001, abis = listOf("arm64-v8a")))
        assertNull(newer(release, installed = 2_000_000, abis = listOf("arm64-v8a")))
        assertNull(newer(release.copy(prerelease = true), installed = 1, abis = listOf("arm64-v8a")))
        assertNull(newer(release.copy(draft = true), installed = 1, abis = listOf("arm64-v8a")))
        assertNull(newer(release.copy(tag = "nightly"), installed = 1, abis = listOf("arm64-v8a")))
        assertNull(newer(release.copy(assets = listOf(sums)), installed = 1, abis = listOf("arm64-v8a")))
        assertNull(newer(release.copy(assets = all - sums), 1, listOf("arm64-v8a")))
        assertNull(newer(release.copy(assets = all + sums), 1, listOf("arm64-v8a")))
        assertNull(newer(release.copy(tag = "v1.0.2"), 1, listOf("arm64-v8a")))
    }

    @Test
    fun checksums_are_read_from_a_sha256sum_listing() {
        val a = "a".repeat(64)
        val b = "B".repeat(64)
        val listing = "$a  tarane-1.0.1-android-arm64-v8a.apk\n$b *tarane-1.0.1-android-universal.apk\n"
        assertEquals(a, checksumFor(listing, "tarane-1.0.1-android-arm64-v8a.apk"))
        assertEquals("b".repeat(64), checksumFor(listing, "tarane-1.0.1-android-universal.apk"))
        assertNull(checksumFor(listing, "tarane-1.0.1-android-x86_64.apk"))
        assertNull(checksumFor("nothex  tarane.apk", "tarane.apk"))
        assertNull(checksumFor("$a  tarane.apk\n$a  tarane.apk", "tarane.apk"))
    }

    @Test
    fun a_github_release_is_parsed() {
        val json = JSONObject(
            """{"tag_name":"v1.0.1","body":null,"draft":false,"prerelease":false,"assets":[
              {"name":"tarane-1.0.1-android-universal.apk","size":42,"browser_download_url":"https://github.com/x/u.apk"},
              {"name":"bad.apk","size":1,"browser_download_url":"http://insecure/bad.apk"}]}""",
        )
        val release = parseRelease(json)
        assertEquals("v1.0.1", release.tag)
        assertEquals("", release.notes)
        assertEquals(listOf(Asset("tarane-1.0.1-android-universal.apk", "https://github.com/x/u.apk", 42)), release.assets)
    }
}
