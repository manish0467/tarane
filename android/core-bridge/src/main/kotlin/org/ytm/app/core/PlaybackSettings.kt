package org.ytm.app.core

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import uniffi.ytm_ffi.ScrobbleService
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

/** Light or dark pages; Now Playing always draws dark, over the album art, as on desktop. */
enum class ThemeMode { SYSTEM, DARK, LIGHT }

data class PlaybackPreferences(
    val wifiDownloads: Boolean = false,
    val sharedDownloads: Boolean = false,
    val quality: StreamQuality = StreamQuality.STANDARD,
    val hideExplicit: Boolean = false,
    val podcasts: Boolean = false,
    val normalize: Boolean = true,
    val sponsorBlock: Boolean = false,
    val lastFm: Boolean = false,
    val listenBrainz: Boolean = false,
    val speed: Float = 1f,
    val pitch: Float = 1f,
    val equalizer: Boolean = false,
    val bandLevels: Map<Int, Int> = emptyMap(),
    val theme: ThemeMode = ThemeMode.DARK,
    val reduceMotion: Boolean = false,
    /** Whether the app takes its colours from the playing song's cover. */
    val coverColors: Boolean = true,
    /** How far the skip back and skip forward buttons jump, in seconds. */
    val skipBackSeconds: Int = 10,
    val skipForwardSeconds: Int = 10,
    /** Quality on mobile data; [quality] is the one for Wi-Fi and other unmetered networks. */
    val mobileQuality: StreamQuality = StreamQuality.STANDARD,
    val skipSilence: Boolean = false,
    val smartOffline: Boolean = false,
    val smartSize: Int = 50,
    val smartMode: SmartMode = SmartMode.BALANCED,
    /** The most downloads may take, in MB (2 GB unless changed). */
    val storageLimitMb: Int = 2048,
    /** How big the song cache can grow, in MB: songs played stay on the phone up to this (see [SongCache]). 0: off. */
    val songCacheMb: Int = 1024,
    /** Keep playing similar songs when the queue runs out. */
    val autoplay: Boolean = true,
    /** The country home, charts and new releases are picked for, by code; null follows the device. */
    val country: String? = null,
    /** Where the line being sung shows while the app is in the background. */
    val liveLyrics: LiveLyricsMode = LiveLyricsMode.OFF,
    /** Save songs you play to your signed-in YouTube watch history, Recap and recommendations. */
    val youtubeHistory: Boolean = false,
    /** Tapping the song that's playing (in a list or on Now Playing's cover) pauses or resumes it instead of starting it over. */
    val holdToLike: Boolean = false,
    val holdToLikeSeconds: Int = 2,
    val tapToToggle: Boolean = false,
    /** Under each lyric line: its translation into the phone's language… */
    val lyricsTranslate: Boolean = false,
    /** …and lyrics in other scripts (Hindi, Korean, Japanese…) in English letters. */
    val lyricsRomanize: Boolean = false,
    /** Seconds songs blend into each other (DJ-style crossfade); 0 is off. */
    val lastSleepMinutes: Int? = null,
    val crossfadeSeconds: Int = 0,
    /** Songs and artists taken out of rotation for a while (expired ones included until cleared). */
    val snoozed: List<Snooze> = emptyList(),
    /** Home's "sign in" card was answered (signed in or "Not now"): it doesn't come back. */
    val signInOffered: Boolean = false,
    /** Hosting a Jam: the music stops for everyone while anyone in it is on a call. Off, it plays on. */
    val jamPausesForCalls: Boolean = false,
    val aiEnabled: Boolean = false,
    val aiMix: Boolean = false,
    val aiSteer: Boolean = false,
    val aiLyrics: Boolean = false,
    val aiSearch: Boolean = false,
    val aiSing: Boolean = false,
    /** The first-use notice for Sing to search was read. */
    val aiSingNotice: Boolean = false,
    val aiReplay: Boolean = false,
    val aiPlaylist: Boolean = false,
    val aiJam: Boolean = false,
    val aiAbout: Boolean = false,
    val aiHelp: Boolean = false,
    val aiDj: Boolean = false,
    val djVoice: String = "",
) {
    fun scrobbles(service: ScrobbleService) = when (service) {
        ScrobbleService.LAST_FM -> lastFm
        ScrobbleService.LISTEN_BRAINZ -> listenBrainz
    }
}

data class EqualizerBand(val frequencyHz: Int, val minLevel: Int, val maxLevel: Int)

private val Context.playbackStore by preferencesDataStore("playback")
private val wifiDownloads = booleanPreferencesKey("wifi_downloads")
private val sharedDownloads = booleanPreferencesKey("shared_downloads")
private val highQuality = booleanPreferencesKey("high_quality")
private val hideExplicit = booleanPreferencesKey("hide_explicit")
private val podcasts = booleanPreferencesKey("podcasts")
private val normalize = booleanPreferencesKey("normalize")

private val sponsorBlock = booleanPreferencesKey("sponsor_block")
private val lastFm = booleanPreferencesKey("last_fm_enabled")
private val listenBrainz = booleanPreferencesKey("listen_brainz_enabled")
private val speed = floatPreferencesKey("speed")
private val pitch = floatPreferencesKey("pitch")
private val equalizer = booleanPreferencesKey("equalizer_enabled")
private val theme = stringPreferencesKey("theme")
private val reduceMotion = booleanPreferencesKey("reduce_motion")
private val coverColors = booleanPreferencesKey("cover_colors")
private val skipBack = intPreferencesKey("skip_back_seconds")
private val mobileHigh = booleanPreferencesKey("mobile_high_quality")
private val skipSilence = booleanPreferencesKey("skip_silence")
private val smartOffline = booleanPreferencesKey("smart_offline")
private val smartSize = intPreferencesKey("smart_offline_size")
private val smartMode = stringPreferencesKey("smart_offline_mode")
private val storageLimit = intPreferencesKey("storage_limit_mb")
private val songCache = intPreferencesKey("song_cache_mb")
private val autoplay = booleanPreferencesKey("autoplay")
private val country = stringPreferencesKey("content_country")
private val liveLyrics = stringPreferencesKey("live_lyrics")
private val youtubeHistory = booleanPreferencesKey("youtube_history")
private val holdToLike = booleanPreferencesKey("hold_to_like")
private val holdToLikeSeconds = intPreferencesKey("hold_to_like_seconds")
val HOLD_TO_LIKE_SECONDS = listOf(1, 2, 3, 4)
private val tapToToggle = booleanPreferencesKey("tap_to_toggle")
private val lyricsTranslate = booleanPreferencesKey("lyrics_translate")
private val lyricsRomanize = booleanPreferencesKey("lyrics_romanize")
private val lastSleepMinutes = intPreferencesKey("last_sleep_minutes")
private val crossfade = intPreferencesKey("crossfade_seconds")
private val snoozed = stringSetPreferencesKey("snoozed")
private val signInOffered = booleanPreferencesKey("sign_in_offered")
private val jamPausesForCalls = booleanPreferencesKey("jam_pauses_for_calls")
private val aiEnabled = booleanPreferencesKey("ai_enabled")
private val aiMix = booleanPreferencesKey("ai_mix")
private val aiSteer = booleanPreferencesKey("ai_steer")
private val aiLyrics = booleanPreferencesKey("ai_lyrics")
private val aiSearch = booleanPreferencesKey("ai_search")
private val aiSing = booleanPreferencesKey("ai_sing")
private val aiSingNotice = booleanPreferencesKey("ai_sing_notice")
private val aiReplay = booleanPreferencesKey("ai_replay")
private val aiPlaylist = booleanPreferencesKey("ai_playlist")
private val aiJam = booleanPreferencesKey("ai_jam")
private val aiAbout = booleanPreferencesKey("ai_about")
private val aiHelp = booleanPreferencesKey("ai_help")
private val aiDj = booleanPreferencesKey("ai_dj")
private val djVoiceName = stringPreferencesKey("dj_voice")

/** The crossfade lengths offered, in seconds; 0 is off. */
val CROSSFADE_CHOICES = listOf(0, 3, 6, 9, 12)

/** How many songs Smart Offline can keep. */
val SMART_SIZES = listOf(25, 50, 100, 200)
private val skipForward = intPreferencesKey("skip_forward_seconds")

/** The jumps the skip buttons offer; Android has an icon for each. */
val SKIP_CHOICES = listOf(5, 10, 15, 30)
private const val BAND_PREFIX = "equalizer_hz_"

class PlaybackSettings internal constructor(context: Context, scope: CoroutineScope) {
    private val store = context.playbackStore
    val values = store.data.map { prefs ->
        val enabled = prefs[aiEnabled] == true
        PlaybackPreferences(
            wifiDownloads = prefs[wifiDownloads] ?: false,
            sharedDownloads = prefs[sharedDownloads] ?: false,
            quality = if (prefs[highQuality] == true) StreamQuality.HIGH else StreamQuality.STANDARD,
            hideExplicit = prefs[hideExplicit] ?: false,
            podcasts = prefs[podcasts] ?: false,
            normalize = prefs[normalize] ?: true,
            sponsorBlock = prefs[sponsorBlock] ?: false,
            lastFm = prefs[lastFm] ?: false,
            listenBrainz = prefs[listenBrainz] ?: false,
            speed = prefs[speed]?.takeIf { it in 0.5f..2f } ?: 1f,
            pitch = prefs[pitch]?.takeIf { it in 0.5f..2f } ?: 1f,
            equalizer = prefs[equalizer] ?: false,
            bandLevels = prefs.asMap().mapNotNull { (key, value) ->
                if (!key.name.startsWith(BAND_PREFIX) || value !is Int) null
                else key.name.removePrefix(BAND_PREFIX).toIntOrNull()?.let { it to value }
            }.toMap(),
            theme = ThemeMode.entries.firstOrNull { it.name == prefs[theme] } ?: ThemeMode.DARK,
            reduceMotion = prefs[reduceMotion] ?: false,
            coverColors = prefs[coverColors] ?: true,
            skipBackSeconds = prefs[skipBack]?.takeIf { it in SKIP_CHOICES } ?: 10,
            skipForwardSeconds = prefs[skipForward]?.takeIf { it in SKIP_CHOICES } ?: 10,
            mobileQuality = if (prefs[mobileHigh] == true) StreamQuality.HIGH else StreamQuality.STANDARD,
            skipSilence = prefs[skipSilence] ?: false,
            smartOffline = prefs[smartOffline] ?: false,
            smartSize = prefs[smartSize]?.takeIf { it in SMART_SIZES } ?: 50,
            smartMode = SmartMode.entries.firstOrNull { it.name == prefs[smartMode] } ?: SmartMode.BALANCED,
            storageLimitMb = prefs[storageLimit]?.takeIf { it >= 100 } ?: 2048,
            songCacheMb = prefs[songCache]?.takeIf { it in SONG_CACHE_SIZES } ?: 1024,
            autoplay = prefs[autoplay] ?: true,
            country = prefs[country]?.takeIf { it.isNotBlank() },
            liveLyrics = LiveLyricsMode.entries.firstOrNull { it.name == prefs[liveLyrics] } ?: LiveLyricsMode.OFF,
            youtubeHistory = prefs[youtubeHistory] ?: false,
            holdToLike = prefs[holdToLike] ?: false,
            holdToLikeSeconds = prefs[holdToLikeSeconds]?.takeIf { it in HOLD_TO_LIKE_SECONDS } ?: 2,
            tapToToggle = prefs[tapToToggle] ?: false,
            lyricsTranslate = prefs[lyricsTranslate] ?: false,
            lyricsRomanize = prefs[lyricsRomanize] ?: false,
            lastSleepMinutes = prefs[lastSleepMinutes],
            crossfadeSeconds = prefs[crossfade]?.takeIf { it in CROSSFADE_CHOICES } ?: 0,
            snoozed = prefs[snoozed].orEmpty().mapNotNull(Snooze::decode).sortedBy { it.until },
            signInOffered = prefs[signInOffered] ?: false,
            jamPausesForCalls = prefs[jamPausesForCalls] ?: false,
            aiEnabled = enabled,
            aiMix = enabled && prefs[aiMix] == true,
            aiSteer = enabled && prefs[aiSteer] == true,
            aiLyrics = enabled && prefs[aiLyrics] == true,
            aiSearch = enabled && prefs[aiSearch] == true,
            aiSing = enabled && prefs[aiSing] == true,
            aiSingNotice = prefs[aiSingNotice] ?: false,
            aiReplay = enabled && prefs[aiReplay] == true,
            aiPlaylist = enabled && prefs[aiPlaylist] == true,
            aiJam = enabled && prefs[aiJam] == true,
            aiAbout = enabled && prefs[aiAbout] == true,
            aiHelp = enabled && prefs[aiHelp] == true,
            aiDj = enabled && prefs[aiDj] == true,
            djVoice = prefs[djVoiceName].orEmpty(),
        )
    }.catch { error ->
        if (error !is IOException) throw error
        emit(PlaybackPreferences())
    }.stateIn(scope, SharingStarted.Eagerly, null)

    val current get() = values.value ?: PlaybackPreferences()

    suspend fun read(): PlaybackPreferences = values.filterNotNull().first()

    suspend fun wifiDownloads(enabled: Boolean) { store.edit { it[wifiDownloads] = enabled } }
    suspend fun sharedDownloads(enabled: Boolean) { store.edit { it[sharedDownloads] = enabled } }
    suspend fun quality(high: Boolean) { store.edit { it[highQuality] = high } }
    suspend fun explicit(hidden: Boolean) { store.edit { it[hideExplicit] = hidden } }
    suspend fun podcasts(shown: Boolean) { store.edit { it[podcasts] = shown } }
    suspend fun normalize(enabled: Boolean) { store.edit { it[normalize] = enabled } }
    suspend fun sponsorBlock(enabled: Boolean) { store.edit { it[sponsorBlock] = enabled } }
    suspend fun scrobbles(service: ScrobbleService, enabled: Boolean) {
        val key = when (service) {
            ScrobbleService.LAST_FM -> lastFm
            ScrobbleService.LISTEN_BRAINZ -> listenBrainz
        }
        store.edit { it[key] = enabled }
    }
    suspend fun speed(value: Float) { store.edit { it[speed] = value.coerceIn(0.5f, 2f) } }
    suspend fun pitch(value: Float) { store.edit { it[pitch] = value.coerceIn(0.5f, 2f) } }
    suspend fun equalizer(enabled: Boolean) { store.edit { it[equalizer] = enabled } }
    suspend fun theme(mode: ThemeMode) { store.edit { it[theme] = mode.name } }
    suspend fun reduceMotion(enabled: Boolean) { store.edit { it[reduceMotion] = enabled } }
    suspend fun coverColors(enabled: Boolean) { store.edit { it[coverColors] = enabled } }
    suspend fun skipBack(seconds: Int) { store.edit { it[skipBack] = seconds } }
    suspend fun skipForward(seconds: Int) { store.edit { it[skipForward] = seconds } }
    suspend fun mobileQuality(high: Boolean) { store.edit { it[mobileHigh] = high } }
    suspend fun skipSilence(enabled: Boolean) { store.edit { it[skipSilence] = enabled } }
    suspend fun smartOffline(enabled: Boolean) { store.edit { it[smartOffline] = enabled } }
    suspend fun smartSize(size: Int) { store.edit { it[smartSize] = size } }
    suspend fun smartMode(mode: SmartMode) { store.edit { it[smartMode] = mode.name } }
    suspend fun autoplay(enabled: Boolean) { store.edit { it[autoplay] = enabled } }
    suspend fun liveLyrics(mode: LiveLyricsMode) { store.edit { it[liveLyrics] = mode.name } }
    suspend fun youtubeHistory(enabled: Boolean) { store.edit { it[youtubeHistory] = enabled } }
    suspend fun holdToLike(enabled: Boolean) { store.edit { it[holdToLike] = enabled } }
    suspend fun holdToLikeSeconds(seconds: Int) { store.edit { it[holdToLikeSeconds] = seconds } }
    suspend fun tapToToggle(enabled: Boolean) { store.edit { it[tapToToggle] = enabled } }
    suspend fun lyricsTranslate(enabled: Boolean) { store.edit { it[lyricsTranslate] = enabled } }
    suspend fun lyricsRomanize(enabled: Boolean) { store.edit { it[lyricsRomanize] = enabled } }
    suspend fun lastSleepMinutes(minutes: Int) { store.edit { it[lastSleepMinutes] = minutes } }
    suspend fun crossfade(seconds: Int) { store.edit { it[crossfade] = seconds } }
    suspend fun signInOffered() { store.edit { it[signInOffered] = true } }
    suspend fun jamPausesForCalls(enabled: Boolean) { store.edit { it[jamPausesForCalls] = enabled } }
    suspend fun aiEnabled(enabled: Boolean) { store.edit { it[aiEnabled] = enabled } }
    suspend fun aiMix(enabled: Boolean) { store.edit { it[aiMix] = enabled } }
    suspend fun aiSteer(enabled: Boolean) { store.edit { it[aiSteer] = enabled } }
    suspend fun aiLyrics(enabled: Boolean) { store.edit { it[aiLyrics] = enabled } }
    suspend fun aiSearch(enabled: Boolean) { store.edit { it[aiSearch] = enabled } }
    suspend fun aiSing(enabled: Boolean) { store.edit { it[aiSing] = enabled } }
    suspend fun aiSingNoticeSeen() { store.edit { it[aiSingNotice] = true } }
    suspend fun aiReplay(enabled: Boolean) { store.edit { it[aiReplay] = enabled } }
    suspend fun aiPlaylist(enabled: Boolean) { store.edit { it[aiPlaylist] = enabled } }
    suspend fun aiJam(enabled: Boolean) { store.edit { it[aiJam] = enabled } }
    suspend fun aiAbout(enabled: Boolean) { store.edit { it[aiAbout] = enabled } }
    suspend fun aiHelp(enabled: Boolean) { store.edit { it[aiHelp] = enabled } }
    suspend fun aiDj(enabled: Boolean) { store.edit { it[aiDj] = enabled } }
    suspend fun djVoice(name: String) { store.edit { it[djVoiceName] = name } }

    /** Snoozes [snooze] (a song or an artist), replacing an earlier snooze of it; ended ones are cleared. */
    suspend fun snooze(snooze: Snooze) = editSnoozes { list -> list.filterNot { it.kind == snooze.kind && it.id == snooze.id } + snooze }

    /** Ends a snooze early. */
    suspend fun wake(kind: Snooze.Kind, id: String) = editSnoozes { list -> list.filterNot { it.kind == kind && it.id == id } }

    private suspend fun editSnoozes(change: (List<Snooze>) -> List<Snooze>) {
        store.edit { prefs ->
            val now = System.currentTimeMillis()
            val list = change(prefs[snoozed].orEmpty().mapNotNull(Snooze::decode).active(now))
            prefs[snoozed] = list.map { it.encode() }.toSet()
        }
    }
    /** Null goes back to the device's country. */
    suspend fun country(code: String?) { store.edit { if (code == null) it.remove(country) else it[country] = code } }
    suspend fun storageLimitMb(mb: Int) { store.edit { it[storageLimit] = mb.coerceAtLeast(100) } }
    suspend fun songCacheMb(mb: Int) { store.edit { it[songCache] = mb } }
    suspend fun bandLevel(frequencyHz: Int, value: Int) {
        store.edit { it[intPreferencesKey("$BAND_PREFIX$frequencyHz")] = value }
    }
}

/**
 * Where live lyrics show outside the app: the system's island (Android 16 Live Updates,
 * shown by phones with a dynamic island), a floating pill over other apps, or the island
 * where the phone has one and the pill where it doesn't.
 */
enum class LiveLyricsMode { OFF, AUTO, ISLAND, FLOATING }
