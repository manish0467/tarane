package org.ytm.app.core

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import uniffi.ytm_ffi.StreamQuality
import java.io.IOException

data class PlaybackPreferences(
    val quality: StreamQuality = StreamQuality.STANDARD,
    val hideExplicit: Boolean = false,
    val podcasts: Boolean = false,
    val normalize: Boolean = true,
)

private val Context.playbackStore by preferencesDataStore("playback")
private val highQuality = booleanPreferencesKey("high_quality")
private val hideExplicit = booleanPreferencesKey("hide_explicit")
private val podcasts = booleanPreferencesKey("podcasts")
private val normalize = booleanPreferencesKey("normalize")

class PlaybackSettings internal constructor(context: Context, scope: CoroutineScope) {
    private val store = context.playbackStore
    val values = store.data.map { prefs ->
        PlaybackPreferences(
            quality = if (prefs[highQuality] == true) StreamQuality.HIGH else StreamQuality.STANDARD,
            hideExplicit = prefs[hideExplicit] ?: false,
            podcasts = prefs[podcasts] ?: false,
            normalize = prefs[normalize] ?: true,
        )
    }.catch { error ->
        if (error !is IOException) throw error
        emit(PlaybackPreferences())
    }.stateIn(scope, SharingStarted.Eagerly, null)

    val current get() = values.value ?: PlaybackPreferences()

    suspend fun read(): PlaybackPreferences = values.filterNotNull().first()

    suspend fun quality(high: Boolean) { store.edit { it[highQuality] = high } }
    suspend fun explicit(hidden: Boolean) { store.edit { it[hideExplicit] = hidden } }
    suspend fun podcasts(shown: Boolean) { store.edit { it[podcasts] = shown } }
    suspend fun normalize(enabled: Boolean) { store.edit { it[normalize] = enabled } }
}
