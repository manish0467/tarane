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
import org.json.JSONObject

/** Light or dark pages; Now Playing always draws dark, over the album art, as on desktop. */
enum class ThemeMode { SYSTEM, DARK, LIGHT }

/** Curated static accent palettes used when album-art colors are disabled (or as fallback). */
enum class AccentPreset(val label: String, val argb: Long) {
    TARANE("Tarane Red", 0xFFE53935),
    OCEAN("Ocean Blue", 0xFF3B82F6),
    EMERALD("Emerald", 0xFF10B981),
    AMBER("Amber Gold", 0xFFF59E0B),
    VIOLET("Violet", 0xFF8B5CF6),
    ROSE("Rose", 0xFFEC4899),
}

/** Selectable Now Playing layouts. */
enum class PlayerLayout(val label: String, val detail: String) {
    CLASSIC("Classic Glass", "Rounded floating artwork with breathing motion"),
    CINEMATIC("Cinematic Full-Bleed", "Edge-to-edge artwork dissolving into a drifting mesh"),
    MINIMAL("Minimal Audiophile", "AMOLED canvas with verified codec pill and crisp art"),
}

enum class LyricsFontSize(val label: String, val scale: Float) {
    COMPACT("Compact", 0.88f),
    DEFAULT("Default", 1.0f),
    LARGE("Large", 1.18f),
}

enum class LyricsAlignment(val label: String) {
    LEFT("Left"),
    CENTER("Center"),
}

enum class ClipsFeedMode(val label: String) {
    OFF("Off"),
    LIBRARY("In Library"),
    TAB("Bottom tab"),
}

/** Output route bucket for per-device equalizer profiles. */
enum class AudioOutputProfile(val label: String) {
    SPEAKER("Phone speaker"),
    WIRED("Wired headphones"),
    BLUETOOTH("Bluetooth / Car"),
}

/** Built-in audio effect presets combining speed, pitch, stereo reverb, and warm bass boost. */
enum class AudioEffectPreset(
    val label: String,
    val speed: Float,
    val pitch: Float,
    val reverb: Float,
    val bassBoost: Float,
) {
    NORMAL("Normal", 1.0f, 1.0f, 0f, 0f),
    SLOWED_REVERB("Slowed + Reverb", 0.84f, 0.88f, 0.36f, 0.22f),
    NIGHTCORE("Nightcore", 1.24f, 1.22f, 0.08f, 0.12f),
    CONCERT_HALL("Concert Hall", 1.0f, 1.0f, 0.44f, 0.14f),
    BASS_BOOST("Bass Boost", 1.0f, 1.0f, 0f, 0.55f),
}

data class PlaybackPreferences(
    val wifiDownloads: Boolean = false,
    val sharedDownloads: Boolean = false,
    val quality: StreamQuality = StreamQuality.STANDARD,
    val hideExplicit: Boolean = false,
    val podcasts: Boolean = false,
    val normalize: Boolean = true,
    /** Target integrated loudness in LUFS when ReplayGain / LUFS normalization is active (-18..-11). */
    val loudnessTargetLufs: Int = -14,
    val sponsorBlock: Boolean = false,
    val lastFm: Boolean = false,
    val listenBrainz: Boolean = false,
    val speed: Float = 1f,
    val pitch: Float = 1f,
    /** Stereo reverb wet mix (0..1) for Slowed + Reverb and Concert Hall effects. */
    val reverbLevel: Float = 0f,
    /** Warm low-shelf bass boost intensity (0..1). */
    val bassBoostLevel: Float = 0f,
    /** Mid/Side stereo width multiplier (0.5 = narrower, 1.0 = natural, 1.8 = wide). */
    val stereoWidth: Float = 1.0f,
    /** Bauer-style headphone crossfeed (0..1) to reduce IEM fatigue. */
    val crossfeed: Float = 0f,
    /** Night Mode soft dynamic range compressor for quiet late-night listening. */
    val nightMode: Boolean = false,
    /** Slow 8D auto-panning effect across the stereo field. */
    val spatial8d: Boolean = false,
    /** Smart Shuffle with artist spacing to prevent back-to-back songs by the same artist. */
    val smartShuffle: Boolean = true,
    /** Optional per-song speed & pitch overrides keyed by trackId. */
    val songSpeeds: Map<String, Pair<Float, Float>> = emptyMap(),
    /** Pure #000000 AMOLED black background in Dark mode. */
    val amoledBlack: Boolean = false,
    /** Curated accent palette when coverColors is off. */
    val accentPreset: AccentPreset = AccentPreset.TARANE,
    /** Selectable Now Playing layout style. */
    val playerLayout: PlayerLayout = PlayerLayout.CLASSIC,
    /** Lyrics font scale. */
    val lyricsFontSize: LyricsFontSize = LyricsFontSize.DEFAULT,
    /** Lyrics horizontal alignment. */
    val lyricsAlignment: LyricsAlignment = LyricsAlignment.LEFT,
    /** Opt-in vertical Artist Clips & Reels feed entry point. */
    val clipsFeedMode: ClipsFeedMode = ClipsFeedMode.OFF,
    /** Shake phone while sleep timer is active to extend by +10 minutes. */
    val shakeToExtendSleep: Boolean = true,
    /** Automatically offer or open Car / Driving Mode when car Bluetooth audio connects. */
    val carModeAutoBluetooth: Boolean = false,
    /** Serve a lightweight local Wi-Fi Web Remote controller while playback service runs. */
    val wifiRemoteEnabled: Boolean = false,
    val equalizer: Boolean = false,
    val bandLevels: Map<Int, Int> = emptyMap(),
    /** Keep separate 10-band equalizer curves per output route (speaker, wired, Bluetooth/car). */
    val eqPerDevice: Boolean = false,
    val deviceBandLevels: Map<AudioOutputProfile, Map<Int, Int>> = emptyMap(),
    /** Do not request Android audio focus so music can keep playing alongside other apps. */
    val playAlongside: Boolean = false,
    /** Automatically resume playback when Bluetooth headphones or car audio connect. */
    val bluetoothAutoPlay: Boolean = false,
    /** Subtle breathing motion on Now Playing album art (disabled when Reduce Motion is on). */
    val animatedCanvas: Boolean = true,
    /** Subtle tactile haptics on playback controls. */
    val playbackHaptics: Boolean = true,
    /** Floating frosted-glass music player overlay over the lock screen (requires overlay permission). */
    val lockScreenPlayer: Boolean = false,
    /** Broadcast active playback to Discord Rich Presence (requires user token). */
    val discordRpc: Boolean = false,
    /** Network proxy mode for YouTube Music & Spotify requests: SYSTEM, OFF, or CUSTOM. */
    val proxyMode: ProxyMode = ProxyMode.SYSTEM,
    /** Custom HTTP or SOCKS5 proxy URL (e.g. http://127.0.0.1:8080 or socks5://host:1080). */
    val proxyUrl: String = "",
    /** Show official artist socials (Instagram, X, website) via public Wikidata without login. */
    val artistSocials: Boolean = true,
    /** Show live artist Instagram posts & Reels via in-app Instagram sign-in or custom bridge. */
    val artistInstagramPosts: Boolean = false,
    /** Optional self-hosted instagrapi bridge base URL to display artist Instagram posts. */
    val instagramBridgeUrl: String = "",
    /** Mix stereo channels into mono (useful for single-earbud listening). */
    val monoAudio: Boolean = false,
    /** Left/right stereo balance (-1 = full left, 0 = center, +1 = full right). */
    val channelBalance: Float = 0f,
    /** Soft-knee peak limiter after EQ to prevent digital clipping on boosted bands. */
    val peakLimiter: Boolean = true,
    /** Optional per-playlist speed & pitch overrides keyed by playlistKey. */
    val playlistSpeeds: Map<String, Pair<Float, Float>> = emptyMap(),
    val theme: ThemeMode = ThemeMode.DARK,
    val uiStyle: UiStyle = UiStyle.MODERN,
    val reduceMotion: Boolean = false,
    val keepScreenOn: Boolean = true,
    val screenTimeoutMinutes: Int = SCREEN_TIMEOUT_UNLIMITED,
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
    /** When crossfade is on, analyze outro loudness so fades start on natural quiet dips. */
    val smartAutomix: Boolean = false,
    /** Songs and artists taken out of rotation for a while (expired ones included until cleared). */
    val snoozed: List<Snooze> = emptyList(),
    /** Home's "sign in" card was answered (signed in or "Not now"): it doesn't come back. */
    val signInOffered: Boolean = false,
    /** First-run 3-step visual welcome was completed or skipped. */
    val onboardingSeen: Boolean = false,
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

    /** Band levels active for [output], using per-device curves when [eqPerDevice] is enabled. */
    fun activeBandLevels(output: AudioOutputProfile): Map<Int, Int> =
        if (eqPerDevice) deviceBandLevels[output].orEmpty() else bandLevels

    /** Effective (speed, pitch) for the active track or playlist, falling back to global defaults. */
    fun effectiveSpeedPitch(playlistKey: String?, trackId: String? = null): Pair<Float, Float> =
        trackId?.let { songSpeeds[it] } ?: playlistKey?.let { playlistSpeeds[it] } ?: (speed to pitch)
}

data class EqualizerBand(val frequencyHz: Int, val minLevel: Int, val maxLevel: Int)

private val Context.playbackStore by preferencesDataStore("playback")
private val wifiDownloads = booleanPreferencesKey("wifi_downloads")
private val sharedDownloads = booleanPreferencesKey("shared_downloads")
private val highQuality = booleanPreferencesKey("high_quality")
private val hideExplicit = booleanPreferencesKey("hide_explicit")
private val podcasts = booleanPreferencesKey("podcasts")
private val normalize = booleanPreferencesKey("normalize")
private val loudnessTargetLufs = intPreferencesKey("loudness_target_lufs")
val LOUDNESS_TARGET_CHOICES = listOf(-18, -16, -14, -11)

private val sponsorBlock = booleanPreferencesKey("sponsor_block")
private val lastFm = booleanPreferencesKey("last_fm_enabled")
private val listenBrainz = booleanPreferencesKey("listen_brainz_enabled")
private val speed = floatPreferencesKey("speed")
private val pitch = floatPreferencesKey("pitch")
private val reverbLevel = floatPreferencesKey("reverb_level")
private val bassBoostLevel = floatPreferencesKey("bass_boost_level")
private val stereoWidth = floatPreferencesKey("stereo_width")
private val crossfeed = floatPreferencesKey("crossfeed")
private val nightMode = booleanPreferencesKey("night_mode")
private val spatial8d = booleanPreferencesKey("spatial_8d")
private val smartShuffle = booleanPreferencesKey("smart_shuffle")
private val songSpeedsJson = stringPreferencesKey("song_speeds_json")
private val amoledBlack = booleanPreferencesKey("amoled_black")
private val accentPreset = stringPreferencesKey("accent_preset")
private val playerLayout = stringPreferencesKey("player_layout")
private val lyricsFontSize = stringPreferencesKey("lyrics_font_size")
private val lyricsAlignment = stringPreferencesKey("lyrics_alignment")
private val clipsFeedMode = stringPreferencesKey("clips_feed_mode")
private val shakeToExtendSleep = booleanPreferencesKey("shake_to_extend_sleep")
private val carModeAutoBluetooth = booleanPreferencesKey("car_mode_auto_bluetooth")
private val wifiRemoteEnabled = booleanPreferencesKey("wifi_remote_enabled")
private val equalizer = booleanPreferencesKey("equalizer_enabled")
private val eqPerDevice = booleanPreferencesKey("equalizer_per_device")
private val playAlongside = booleanPreferencesKey("play_alongside")
private val bluetoothAutoPlay = booleanPreferencesKey("bluetooth_auto_play")
private val animatedCanvas = booleanPreferencesKey("animated_canvas")
private val playbackHaptics = booleanPreferencesKey("playback_haptics")
private val lockScreenPlayer = booleanPreferencesKey("lock_screen_player")
private val discordRpc = booleanPreferencesKey("discord_rpc")
private val proxyMode = stringPreferencesKey("proxy_mode")
private val proxyUrl = stringPreferencesKey("proxy_url")
private val artistSocials = booleanPreferencesKey("artist_socials")
private val artistInstagramPosts = booleanPreferencesKey("artist_instagram_posts")
private val instagramBridgeUrl = stringPreferencesKey("instagram_bridge_url")
private val monoAudio = booleanPreferencesKey("mono_audio")
private val channelBalance = floatPreferencesKey("channel_balance")
private val peakLimiter = booleanPreferencesKey("peak_limiter")
private val playlistSpeedsJson = stringPreferencesKey("playlist_speeds_json")
private val theme = stringPreferencesKey("theme")
private val uiStyle = stringPreferencesKey("ui_style")
private val reduceMotion = booleanPreferencesKey("reduce_motion")
private val keepScreenOn = booleanPreferencesKey("keep_screen_on")
private val screenTimeoutMinutes = intPreferencesKey("screen_timeout_minutes")
const val SCREEN_TIMEOUT_UNLIMITED = 0
val SCREEN_TIMEOUT_CHOICES = listOf(1, 2, 5, 10, 15, 30, 60, SCREEN_TIMEOUT_UNLIMITED)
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
// Consent belongs to this installation. Deliberately excluded from portableBooleans.
private val holdToLike = booleanPreferencesKey("hold_to_like")
private val holdToLikeSeconds = intPreferencesKey("hold_to_like_seconds")
val HOLD_TO_LIKE_SECONDS = listOf(1, 2, 3, 4)
private val tapToToggle = booleanPreferencesKey("tap_to_toggle")
private val lyricsTranslate = booleanPreferencesKey("lyrics_translate")
private val lyricsRomanize = booleanPreferencesKey("lyrics_romanize")
private val lastSleepMinutes = intPreferencesKey("last_sleep_minutes")
private val crossfade = intPreferencesKey("crossfade_seconds")
private val smartAutomix = booleanPreferencesKey("smart_automix")
private val snoozed = stringSetPreferencesKey("snoozed")
private val signInOffered = booleanPreferencesKey("sign_in_offered")
private val onboardingSeen = booleanPreferencesKey("onboarding_seen")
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
private const val EQ_LEVEL_LIMIT = 1500

private fun deviceBandPrefix(profile: AudioOutputProfile): String =
    "equalizer_${profile.name.lowercase()}_hz_"

// Only portable preferences. Account state, tokens, AI consent and download locations stay local.
private val portableBooleans = listOf(wifiDownloads, highQuality, mobileHigh, hideExplicit, podcasts, normalize,
    sponsorBlock, equalizer, eqPerDevice, playAlongside, bluetoothAutoPlay, animatedCanvas, playbackHaptics, monoAudio, peakLimiter, smartAutomix, reduceMotion, coverColors, skipSilence, autoplay, holdToLike, tapToToggle,
    lyricsTranslate, lyricsRomanize, jamPausesForCalls, keepScreenOn, shakeToExtendSleep, carModeAutoBluetooth,
    nightMode, spatial8d, smartShuffle, amoledBlack)
private val portableInts = listOf(skipBack, skipForward, smartSize, storageLimit, songCache, holdToLikeSeconds,
    lastSleepMinutes, crossfade, screenTimeoutMinutes, loudnessTargetLufs)
private val portableStrings = listOf(theme, uiStyle, smartMode, country, liveLyrics, accentPreset, playerLayout, lyricsFontSize, lyricsAlignment, clipsFeedMode)
private val portableFloats = listOf(speed, pitch, channelBalance, reverbLevel, bassBoostLevel, stereoWidth, crossfeed)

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
            loudnessTargetLufs = prefs[loudnessTargetLufs]?.takeIf { it in LOUDNESS_TARGET_CHOICES } ?: -14,
            sponsorBlock = prefs[sponsorBlock] ?: false,
            lastFm = prefs[lastFm] ?: false,
            listenBrainz = prefs[listenBrainz] ?: false,
            speed = prefs[speed]?.takeIf { it in 0.5f..2f } ?: 1f,
            pitch = prefs[pitch]?.takeIf { it in 0.5f..2f } ?: 1f,
            reverbLevel = prefs[reverbLevel]?.takeIf { it in 0f..1f } ?: 0f,
            bassBoostLevel = prefs[bassBoostLevel]?.takeIf { it in 0f..1f } ?: 0f,
            stereoWidth = prefs[stereoWidth]?.takeIf { it in 0.5f..1.8f } ?: 1.0f,
            crossfeed = prefs[crossfeed]?.takeIf { it in 0f..1f } ?: 0f,
            nightMode = prefs[nightMode] ?: false,
            spatial8d = prefs[spatial8d] ?: false,
            smartShuffle = prefs[smartShuffle] ?: true,
            songSpeeds = decodePlaylistSpeeds(prefs[songSpeedsJson]),
            amoledBlack = prefs[amoledBlack] ?: false,
            accentPreset = AccentPreset.entries.firstOrNull { it.name == prefs[accentPreset] } ?: AccentPreset.TARANE,
            playerLayout = PlayerLayout.entries.firstOrNull { it.name == prefs[playerLayout] } ?: PlayerLayout.CLASSIC,
            lyricsFontSize = LyricsFontSize.entries.firstOrNull { it.name == prefs[lyricsFontSize] } ?: LyricsFontSize.DEFAULT,
            lyricsAlignment = LyricsAlignment.entries.firstOrNull { it.name == prefs[lyricsAlignment] } ?: LyricsAlignment.LEFT,
            clipsFeedMode = ClipsFeedMode.entries.firstOrNull { it.name == prefs[clipsFeedMode] } ?: ClipsFeedMode.OFF,
            shakeToExtendSleep = prefs[shakeToExtendSleep] ?: true,
            carModeAutoBluetooth = prefs[carModeAutoBluetooth] ?: false,
            wifiRemoteEnabled = prefs[wifiRemoteEnabled] ?: false,
            equalizer = prefs[equalizer] ?: false,
            bandLevels = prefs.asMap().mapNotNull { (key, value) ->
                if (!key.name.startsWith(BAND_PREFIX) || value !is Int) null
                else key.name.removePrefix(BAND_PREFIX).toIntOrNull()?.let { it to value }
            }.toMap(),
            eqPerDevice = prefs[eqPerDevice] ?: false,
            deviceBandLevels = AudioOutputProfile.entries.associateWith { profile ->
                val prefix = deviceBandPrefix(profile)
                prefs.asMap().mapNotNull { (key, value) ->
                    if (!key.name.startsWith(prefix) || value !is Int) null
                    else key.name.removePrefix(prefix).toIntOrNull()?.let { it to value }
                }.toMap()
            }.filterValues { it.isNotEmpty() },
            playAlongside = prefs[playAlongside] ?: false,
            bluetoothAutoPlay = prefs[bluetoothAutoPlay] ?: false,
            animatedCanvas = prefs[animatedCanvas] ?: true,
            playbackHaptics = prefs[playbackHaptics] ?: true,
            lockScreenPlayer = prefs[lockScreenPlayer] ?: false,
            discordRpc = prefs[discordRpc] ?: false,
            proxyMode = ProxyMode.entries.firstOrNull { it.name == prefs[proxyMode] } ?: ProxyMode.SYSTEM,
            proxyUrl = prefs[proxyUrl].orEmpty(),
            artistSocials = prefs[artistSocials] ?: true,
            artistInstagramPosts = prefs[artistInstagramPosts] ?: (prefs[instagramBridgeUrl]?.isNotBlank() == true),
            instagramBridgeUrl = prefs[instagramBridgeUrl].orEmpty(),
            monoAudio = prefs[monoAudio] ?: false,
            channelBalance = prefs[channelBalance]?.takeIf { it in -1f..1f } ?: 0f,
            peakLimiter = prefs[peakLimiter] ?: true,
            playlistSpeeds = decodePlaylistSpeeds(prefs[playlistSpeedsJson]),
            theme = ThemeMode.entries.firstOrNull { it.name == prefs[theme] } ?: ThemeMode.DARK,
            uiStyle = UiStyle.entries.firstOrNull { it.name == prefs[uiStyle] } ?: UiStyle.MODERN,
            reduceMotion = prefs[reduceMotion] ?: false,
            keepScreenOn = prefs[keepScreenOn] ?: true,
            screenTimeoutMinutes = prefs[screenTimeoutMinutes]?.takeIf { it in SCREEN_TIMEOUT_CHOICES }
                ?: SCREEN_TIMEOUT_UNLIMITED,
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
            smartAutomix = prefs[smartAutomix] ?: false,
            snoozed = prefs[snoozed].orEmpty().mapNotNull(Snooze::decode).sortedBy { it.until },
            signInOffered = prefs[signInOffered] ?: false,
            onboardingSeen = prefs[onboardingSeen] ?: false,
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

    suspend fun exportPreferences(): String {
        val saved = store.data.first()
        val output = JSONObject()
        (portableBooleans + portableInts + portableStrings + portableFloats).forEach { key ->
            saved[key]?.let { output.put(key.name, it) }
        }
        val bandsJson = JSONObject()
        saved.asMap().forEach { (key, value) ->
            if (key.name.startsWith(BAND_PREFIX) && value is Int) {
                bandsJson.put(key.name.removePrefix(BAND_PREFIX), value)
            }
        }
        if (bandsJson.length() > 0) output.put("bandLevels", bandsJson)
        val deviceBandsJson = JSONObject()
        AudioOutputProfile.entries.forEach { profile ->
            val prefix = deviceBandPrefix(profile)
            val profileJson = JSONObject()
            saved.asMap().forEach { (key, value) ->
                if (key.name.startsWith(prefix) && value is Int) {
                    profileJson.put(key.name.removePrefix(prefix), value)
                }
            }
            if (profileJson.length() > 0) deviceBandsJson.put(profile.name, profileJson)
        }
        if (deviceBandsJson.length() > 0) output.put("deviceBandLevels", deviceBandsJson)
        saved[playlistSpeedsJson]?.takeIf { it.isNotBlank() }?.let { raw ->
            runCatching { JSONObject(raw) }.getOrNull()?.takeIf { it.length() > 0 }?.let { output.put("playlistSpeeds", it) }
        }
        return JSONObject().put("version", 1).put("preferences", output).toString(2)
    }

    suspend fun importPreferences(file: String) {
        val root = JSONObject(file)
        require(root.optInt("version") == 1) { "This settings file version isn't supported." }
        val input = root.getJSONObject("preferences")
        store.edit { prefs ->
            portableBooleans.forEach { key -> (input.opt(key.name) as? Boolean)?.let { prefs[key] = it } }
            portableInts.forEach { key ->
                val value = input.opt(key.name) as? Int ?: return@forEach
                val valid = when (key) {
                    skipBack, skipForward -> value in SKIP_CHOICES
                    smartSize -> value in SMART_SIZES
                    songCache -> value in SONG_CACHE_SIZES
                    holdToLikeSeconds -> value in HOLD_TO_LIKE_SECONDS
                    crossfade -> value in CROSSFADE_CHOICES
                    screenTimeoutMinutes -> value in SCREEN_TIMEOUT_CHOICES
                    loudnessTargetLufs -> value in LOUDNESS_TARGET_CHOICES
                    lastSleepMinutes -> value in 1..1440
                    storageLimit -> value >= 100
                    else -> false
                }
                if (valid) prefs[key] = value
            }
            portableStrings.forEach { key ->
                val value = input.opt(key.name) as? String ?: return@forEach
                val valid = when (key) {
                    theme -> ThemeMode.entries.any { it.name == value }
                    uiStyle -> UiStyle.entries.any { it.name == value }
                    smartMode -> SmartMode.entries.any { it.name == value }
                    country -> value.matches(Regex("[A-Z]{2}"))
                    liveLyrics -> LiveLyricsMode.entries.any { it.name == value }
                    accentPreset -> AccentPreset.entries.any { it.name == value }
                    playerLayout -> PlayerLayout.entries.any { it.name == value }
                    lyricsFontSize -> LyricsFontSize.entries.any { it.name == value }
                    lyricsAlignment -> LyricsAlignment.entries.any { it.name == value }
                    clipsFeedMode -> ClipsFeedMode.entries.any { it.name == value }
                    else -> false
                }
                if (valid) prefs[key] = value
            }
            portableFloats.forEach { key ->
                val value = (input.opt(key.name) as? Number)?.toFloat() ?: return@forEach
                val valid = when (key) {
                    channelBalance -> value in -1f..1f
                    reverbLevel, bassBoostLevel, crossfeed -> value in 0f..1f
                    stereoWidth -> value in 0.5f..1.8f
                    else -> value in 0.5f..2f
                }
                if (valid) prefs[key] = value
            }
            input.optJSONObject("bandLevels")?.let { bandsJson ->
                val keys = bandsJson.keys()
                while (keys.hasNext()) {
                    val hzStr = keys.next()
                    val hz = hzStr.toIntOrNull() ?: continue
                    val value = (bandsJson.opt(hzStr) as? Number)?.toInt() ?: continue
                    prefs[intPreferencesKey("$BAND_PREFIX$hz")] = value.coerceIn(-EQ_LEVEL_LIMIT, EQ_LEVEL_LIMIT)
                }
            }
            input.optJSONObject("deviceBandLevels")?.let { deviceBandsJson ->
                AudioOutputProfile.entries.forEach { profile ->
                    val profileJson = deviceBandsJson.optJSONObject(profile.name) ?: return@forEach
                    val prefix = deviceBandPrefix(profile)
                    val keys = profileJson.keys()
                    while (keys.hasNext()) {
                        val hzStr = keys.next()
                        val hz = hzStr.toIntOrNull() ?: continue
                        val value = (profileJson.opt(hzStr) as? Number)?.toInt() ?: continue
                        prefs[intPreferencesKey("$prefix$hz")] = value.coerceIn(-EQ_LEVEL_LIMIT, EQ_LEVEL_LIMIT)
                    }
                }
            }
            input.optJSONObject("playlistSpeeds")?.let { speedsJson ->
                val decoded = decodePlaylistSpeeds(speedsJson.toString())
                if (decoded.isNotEmpty()) prefs[playlistSpeedsJson] = encodePlaylistSpeeds(decoded)
            }
        }
    }

    suspend fun wifiDownloads(enabled: Boolean) { store.edit { it[wifiDownloads] = enabled } }
    suspend fun sharedDownloads(enabled: Boolean) { store.edit { it[sharedDownloads] = enabled } }
    suspend fun quality(high: Boolean) { store.edit { it[highQuality] = high } }
    suspend fun explicit(hidden: Boolean) { store.edit { it[hideExplicit] = hidden } }
    suspend fun podcasts(shown: Boolean) { store.edit { it[podcasts] = shown } }
    suspend fun normalize(enabled: Boolean) { store.edit { it[normalize] = enabled } }
    suspend fun loudnessTargetLufs(lufs: Int) {
        if (lufs in LOUDNESS_TARGET_CHOICES) store.edit { it[loudnessTargetLufs] = lufs }
    }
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
    suspend fun reverbLevel(value: Float) { store.edit { it[reverbLevel] = value.coerceIn(0f, 1f) } }
    suspend fun bassBoostLevel(value: Float) { store.edit { it[bassBoostLevel] = value.coerceIn(0f, 1f) } }
    suspend fun stereoWidth(value: Float) { store.edit { it[stereoWidth] = value.coerceIn(0.5f, 1.8f) } }
    suspend fun crossfeed(value: Float) { store.edit { it[crossfeed] = value.coerceIn(0f, 1f) } }
    suspend fun nightMode(enabled: Boolean) { store.edit { it[nightMode] = enabled } }
    suspend fun spatial8d(enabled: Boolean) { store.edit { it[spatial8d] = enabled } }
    suspend fun smartShuffle(enabled: Boolean) { store.edit { it[smartShuffle] = enabled } }
    suspend fun amoledBlack(enabled: Boolean) { store.edit { it[amoledBlack] = enabled } }
    suspend fun accentPreset(preset: AccentPreset) { store.edit { it[accentPreset] = preset.name } }
    suspend fun playerLayout(layout: PlayerLayout) { store.edit { it[playerLayout] = layout.name } }
    suspend fun lyricsFontSize(size: LyricsFontSize) { store.edit { it[lyricsFontSize] = size.name } }
    suspend fun lyricsAlignment(alignment: LyricsAlignment) { store.edit { it[lyricsAlignment] = alignment.name } }
    suspend fun clipsFeedMode(mode: ClipsFeedMode) { store.edit { it[clipsFeedMode] = mode.name } }
    suspend fun songSpeedPitch(trackId: String, speedValue: Float?, pitchValue: Float?) {
        store.edit { prefs ->
            val current = decodePlaylistSpeeds(prefs[songSpeedsJson]).toMutableMap()
            if (speedValue == null || pitchValue == null) current.remove(trackId)
            else current[trackId] = speedValue.coerceIn(0.5f, 2f) to pitchValue.coerceIn(0.5f, 2f)
            if (current.isEmpty()) prefs.remove(songSpeedsJson)
            else prefs[songSpeedsJson] = encodePlaylistSpeeds(current)
        }
    }
    suspend fun applyAudioPreset(preset: AudioEffectPreset) {
        store.edit {
            it[speed] = preset.speed
            it[pitch] = preset.pitch
            it[reverbLevel] = preset.reverb
            it[bassBoostLevel] = preset.bassBoost
        }
    }
    suspend fun shakeToExtendSleep(enabled: Boolean) { store.edit { it[shakeToExtendSleep] = enabled } }
    suspend fun carModeAutoBluetooth(enabled: Boolean) { store.edit { it[carModeAutoBluetooth] = enabled } }
    suspend fun wifiRemoteEnabled(enabled: Boolean) { store.edit { it[wifiRemoteEnabled] = enabled } }
    suspend fun equalizer(enabled: Boolean) { store.edit { it[equalizer] = enabled } }
    suspend fun eqPerDevice(enabled: Boolean, seedOutput: AudioOutputProfile? = null) {
        store.edit { prefs ->
            prefs[eqPerDevice] = enabled
            if (enabled && seedOutput != null) {
                val prefix = deviceBandPrefix(seedOutput)
                val alreadySeeded = prefs.asMap().keys.any { it.name.startsWith(prefix) }
                if (!alreadySeeded) {
                    prefs.asMap().forEach { (key, value) ->
                        if (key.name.startsWith(BAND_PREFIX) && value is Int) {
                            val hz = key.name.removePrefix(BAND_PREFIX)
                            prefs[intPreferencesKey("$prefix$hz")] = value
                        }
                    }
                }
            }
        }
    }
    suspend fun playAlongside(enabled: Boolean) { store.edit { it[playAlongside] = enabled } }
    suspend fun bluetoothAutoPlay(enabled: Boolean) { store.edit { it[bluetoothAutoPlay] = enabled } }
    suspend fun animatedCanvas(enabled: Boolean) { store.edit { it[animatedCanvas] = enabled } }
    suspend fun playbackHaptics(enabled: Boolean) { store.edit { it[playbackHaptics] = enabled } }
    suspend fun lockScreenPlayer(enabled: Boolean) { store.edit { it[lockScreenPlayer] = enabled } }
    suspend fun discordRpc(enabled: Boolean) { store.edit { it[discordRpc] = enabled } }
    suspend fun proxy(mode: ProxyMode, url: String) {
        store.edit {
            it[proxyMode] = mode.name
            val clean = url.trim()
            if (clean.isEmpty()) it.remove(proxyUrl) else it[proxyUrl] = clean
        }
    }
    suspend fun artistSocials(enabled: Boolean) { store.edit { it[artistSocials] = enabled } }
    suspend fun artistInstagramPosts(enabled: Boolean) { store.edit { it[artistInstagramPosts] = enabled } }
    suspend fun instagramBridgeUrl(url: String) {
        store.edit {
            val clean = url.trim().trimEnd('/')
            if (clean.isEmpty()) it.remove(instagramBridgeUrl) else it[instagramBridgeUrl] = clean
        }
    }
    suspend fun monoAudio(enabled: Boolean) { store.edit { it[monoAudio] = enabled } }
    suspend fun channelBalance(value: Float) { store.edit { it[channelBalance] = value.coerceIn(-1f, 1f) } }
    suspend fun peakLimiter(enabled: Boolean) { store.edit { it[peakLimiter] = enabled } }
    suspend fun playlistSpeedPitch(playlistKey: String, speedValue: Float?, pitchValue: Float?) {
        store.edit { prefs ->
            val current = decodePlaylistSpeeds(prefs[playlistSpeedsJson]).toMutableMap()
            if (speedValue == null || pitchValue == null) {
                current.remove(playlistKey)
            } else {
                current[playlistKey] = speedValue.coerceIn(0.5f, 2f) to pitchValue.coerceIn(0.5f, 2f)
            }
            if (current.isEmpty()) prefs.remove(playlistSpeedsJson)
            else prefs[playlistSpeedsJson] = encodePlaylistSpeeds(current)
        }
    }
    suspend fun theme(mode: ThemeMode) { store.edit { it[theme] = mode.name } }
    suspend fun uiStyle(style: UiStyle) { store.edit { it[uiStyle] = style.name } }
    suspend fun reduceMotion(enabled: Boolean) { store.edit { it[reduceMotion] = enabled } }
    suspend fun keepScreenOn(enabled: Boolean) { store.edit { it[keepScreenOn] = enabled } }
    suspend fun screenTimeoutMinutes(minutes: Int) {
        require(minutes in SCREEN_TIMEOUT_CHOICES)
        store.edit { it[screenTimeoutMinutes] = minutes }
    }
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
    suspend fun smartAutomix(enabled: Boolean) { store.edit { it[smartAutomix] = enabled } }
    suspend fun signInOffered() { store.edit { it[signInOffered] = true } }
    suspend fun onboardingSeen(seen: Boolean = true) { store.edit { it[onboardingSeen] = seen } }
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
    suspend fun bandLevel(frequencyHz: Int, value: Int, profile: AudioOutputProfile? = null) {
        val key = if (profile != null) "${deviceBandPrefix(profile)}$frequencyHz" else "$BAND_PREFIX$frequencyHz"
        store.edit { it[intPreferencesKey(key)] = value.coerceIn(-EQ_LEVEL_LIMIT, EQ_LEVEL_LIMIT) }
    }
}

/**
 * Where live lyrics show outside the app: the system's island (Android 16 Live Updates,
 * shown by phones with a dynamic island), a floating pill over other apps, or the island
 * where the phone has one and the pill where it doesn't.
 */
enum class LiveLyricsMode { OFF, AUTO, ISLAND, FLOATING }

enum class ProxyMode(val label: String) {
    SYSTEM("System"),
    OFF("Direct"),
    CUSTOM("Custom"),
}

private fun decodePlaylistSpeeds(raw: String?): Map<String, Pair<Float, Float>> {
    if (raw.isNullOrBlank()) return emptyMap()
    return runCatching {
        val obj = JSONObject(raw)
        buildMap {
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val entry = obj.optJSONObject(key) ?: continue
                val s = entry.optDouble("s", Double.NaN).toFloat()
                val p = entry.optDouble("p", Double.NaN).toFloat()
                if (s in 0.5f..2f && p in 0.5f..2f) put(key, s to p)
            }
        }
    }.getOrDefault(emptyMap())
}

private fun encodePlaylistSpeeds(map: Map<String, Pair<Float, Float>>): String {
    val obj = JSONObject()
    map.entries.take(100).forEach { (k, v) ->
        obj.put(k, JSONObject().put("s", v.first.toDouble()).put("p", v.second.toDouble()))
    }
    return obj.toString()
}
