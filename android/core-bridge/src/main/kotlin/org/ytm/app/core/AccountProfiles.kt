package org.ytm.app.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

const val DEFAULT_PROFILE_ID = "default"

enum class ProfileProvider(val label: String) {
    YOUTUBE_MUSIC("YouTube Music"),
    SPOTIFY("Spotify"),
}

data class AccountProfile(
    val id: String,
    val name: String,
    val photo: String? = null,
    val addedAt: Long = 0L,
    val provider: ProfileProvider = ProfileProvider.YOUTUBE_MUSIC,
)

data class AccountProfilesState(
    val activeId: String = DEFAULT_PROFILE_ID,
    val profiles: List<AccountProfile> = listOf(AccountProfile(DEFAULT_PROFILE_ID, "Primary account")),
)

/**
 * Manages multiple isolated Google/YouTube Music account profiles so listeners can switch
 * between accounts without signing out. The "default" profile keeps the legacy credentials
 * and data paths for 100% backwards compatibility.
 */
class AccountProfileStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("tarane_account_profiles", Context.MODE_PRIVATE)
    private val mutable = MutableStateFlow(load())
    val state: StateFlow<AccountProfilesState> = mutable.asStateFlow()

    val activeId: String get() = mutable.value.activeId

    fun activeProfile(): AccountProfile {
        val current = mutable.value
        return current.profiles.firstOrNull { it.id == current.activeId } ?: current.profiles.first()
    }

    fun createProfile(provider: ProfileProvider = ProfileProvider.YOUTUBE_MUSIC): AccountProfile {
        val current = mutable.value
        val sameKindCount = current.profiles.count { it.provider == provider }
        val defaultName = when (provider) {
            ProfileProvider.SPOTIFY -> if (sameKindCount == 0) "Spotify" else "Spotify ${sameKindCount + 1}"
            ProfileProvider.YOUTUBE_MUSIC -> "YouTube Music ${sameKindCount + 1}"
        }
        val created = AccountProfile(
            id = "p_${UUID.randomUUID().toString().take(8)}",
            name = defaultName,
            photo = null,
            addedAt = System.currentTimeMillis(),
            provider = provider,
        )
        val next = AccountProfilesState(
            activeId = created.id,
            profiles = current.profiles + created,
        )
        save(next)
        return created
    }

    fun selectProfile(id: String): Boolean {
        val current = mutable.value
        if (current.activeId == id || current.profiles.none { it.id == id }) return false
        save(current.copy(activeId = id))
        return true
    }

    fun updateProfileInfo(id: String, name: String?, photo: String?) {
        val cleanName = name?.trim()?.takeIf { it.isNotBlank() } ?: return
        val current = mutable.value
        var changed = false
        val updated = current.profiles.map { profile ->
            if (profile.id == id && (profile.name != cleanName || profile.photo != photo)) {
                changed = true
                profile.copy(name = cleanName, photo = photo)
            } else {
                profile
            }
        }
        if (changed) save(current.copy(profiles = updated))
    }

    fun removeProfile(id: String): Boolean {
        if (id == DEFAULT_PROFILE_ID) return false
        val current = mutable.value
        if (current.profiles.none { it.id == id }) return false
        val remaining = current.profiles.filterNot { it.id == id }
        val nextActive = if (current.activeId == id) DEFAULT_PROFILE_ID else current.activeId
        save(AccountProfilesState(activeId = nextActive, profiles = remaining))
        credentialsDir(context, id).deleteRecursively()
        dataDir(context, id).deleteRecursively()
        cacheDir(context, id).deleteRecursively()
        return true
    }

    private fun load(): AccountProfilesState {
        val raw = prefs.getString("profiles_json", null)
        return if (raw.isNullOrBlank()) AccountProfilesState() else parseProfilesJson(raw)
    }

    private fun save(next: AccountProfilesState) {
        mutable.value = next
        prefs.edit().putString("profiles_json", encodeProfilesJson(next)).apply()
    }

    companion object {
        fun credentialsDir(context: Context, profileId: String): File =
            if (profileId == DEFAULT_PROFILE_ID) File(context.noBackupFilesDir, "credentials")
            else File(context.noBackupFilesDir, "credentials_$profileId")

        fun dataDir(context: Context, profileId: String): File =
            if (profileId == DEFAULT_PROFILE_ID) File(context.filesDir, "ytm")
            else File(context.filesDir, "ytm_$profileId")

        fun cacheDir(context: Context, profileId: String): File =
            if (profileId == DEFAULT_PROFILE_ID) File(context.cacheDir, "ytm")
            else File(context.cacheDir, "ytm_$profileId")
    }
}

fun encodeProfilesJson(state: AccountProfilesState): String {
    val arr = JSONArray()
    state.profiles.forEach { p ->
        arr.put(
            JSONObject()
                .put("id", p.id)
                .put("name", p.name)
                .put("photo", p.photo ?: JSONObject.NULL)
                .put("addedAt", p.addedAt)
                .put("provider", p.provider.name),
        )
    }
    return JSONObject()
        .put("activeId", state.activeId)
        .put("profiles", arr)
        .toString()
}

fun parseProfilesJson(raw: String): AccountProfilesState = try {
    val root = JSONObject(raw)
    val arr = root.optJSONArray("profiles")
    val list = mutableListOf<AccountProfile>()
    if (arr != null) {
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id").trim()
            if (id.isBlank()) continue
            val name = obj.optString("name").trim().ifBlank { if (id == DEFAULT_PROFILE_ID) "Primary account" else "Account" }
            val photo = obj.optString("photo").takeIf { it.isNotBlank() && it != "null" }
            val provider = ProfileProvider.entries.firstOrNull { it.name == obj.optString("provider") }
                ?: ProfileProvider.YOUTUBE_MUSIC
            list += AccountProfile(id = id, name = name, photo = photo, addedAt = obj.optLong("addedAt", 0L), provider = provider)
        }
    }
    if (list.none { it.id == DEFAULT_PROFILE_ID }) {
        list.add(0, AccountProfile(DEFAULT_PROFILE_ID, "Primary account"))
    }
    val requestedActive = root.optString("activeId", DEFAULT_PROFILE_ID)
    val active = if (list.any { it.id == requestedActive }) requestedActive else DEFAULT_PROFILE_ID
    AccountProfilesState(activeId = active, profiles = list)
} catch (_: Exception) {
    AccountProfilesState()
}
