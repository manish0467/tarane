package org.ytm.app.core

import android.app.Application
import android.content.ComponentCallbacks2
import android.net.ConnectivityManager
import android.net.Network
import android.os.SystemClock
import android.util.Log
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.imageLoader
import coil.memory.MemoryCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import uniffi.ytm_ffi.ScrobbleAccounts
import uniffi.ytm_ffi.ClientConfig
import uniffi.ytm_ffi.ClientEvent
import uniffi.ytm_ffi.ClientEvents
import uniffi.ytm_ffi.ProxyRoute
import uniffi.ytm_ffi.StreamQuality
import uniffi.ytm_ffi.SignInSite
import uniffi.ytm_ffi.StreamSource
import uniffi.ytm_ffi.StreamInfo
import uniffi.ytm_ffi.YtmClient
import uniffi.ytm_ffi.Track
import java.io.File
import kotlinx.coroutines.flow.drop

/** Below this many kbps (Android's estimate) a connection counts as slow. */
private const val SLOW_KBPS = 400

class YtmApplication : Application(), ImageLoaderFactory {
    lateinit var music: MusicRepository
        private set

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .memoryCache {
            // Cap decoded bitmap cache to 15% of app heap (down from Coil's 25% default).
            MemoryCache.Builder(this)
                .maxSizePercent(0.15)
                .build()
        }
        .diskCache {
            DiskCache.Builder()
                .directory(File(cacheDir, "image_cache"))
                .maxSizeBytes(64L * 1024L * 1024L)
                .build()
        }
        .allowRgb565(true)
        .crossfade(true)
        .build()

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            runCatching { imageLoader.memoryCache?.trimMemory(level) }
        }
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && ::music.isInitialized) {
            music.trimMemory()
        }
    }

    override fun onCreate() {
        super.onCreate()
        LocalCrashLog.install(this)
        music = MusicRepository(this)
        // Older builds used this file only to deduplicate automatic sign-in reports.
        music.applicationScope.launch(Dispatchers.IO) { deleteSharedPreferences("tarane_signups") }
        val connectivity = getSystemService(ConnectivityManager::class.java)
        // The callback says nothing when the app starts with no network at all (airplane mode),
        // so start from what the phone has now; the callback keeps it current from here.
        connectivity?.getNetworkCapabilities(connectivity.activeNetwork).let { caps ->
            music.connection(
                online = caps?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true,
                metered = caps?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == false,
            )
        }
        connectivity?.registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = music.networkChanged()
                override fun onLost(network: Network) {
                    music.connection(online = false, metered = false)
                    music.networkChanged()
                }
                override fun onCapabilitiesChanged(network: Network, caps: android.net.NetworkCapabilities) {
                    music.connection(
                        online = caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED),
                        metered = !caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
                        // Android's estimate of the link; 0 when it has none.
                        slow = caps.linkDownstreamBandwidthKbps in 1 until SLOW_KBPS,
                    )
                }
            },
        )
        // Google Drive sync is disabled; cancel any legacy scheduled Drive workers.
        music.drive.cancelScheduled(this)
    }
}

class MusicRepository internal constructor(private val application: Application) {
    internal val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    /** Application-lifetime scope for background/Undo work that outlives individual screens. */
    val scope: CoroutineScope get() = applicationScope
    val settings = PlaybackSettings(application, applicationScope)
    val playlistResume by lazy { PlaylistResume(application) }
    val homeLayout by lazy { HomeLayout(application) }
    val downloads by lazy { DownloadRepository(application, settings) { songCache } }
    val songCache by lazy { SongCache(application, settings) }
    val spotifyTransfers by lazy { SpotifyTransfers(application) }
    val plays by lazy { PlayLog(application) }
    /** The play log in the user's Google Drive, when they connect it (Settings › Sync). */
    val drive by lazy { DriveSync(application, plays, sessions, applicationScope) }
    /** Listening sessions saved as playlists, on the phone and in Drive when it's connected. */
    val sessions by lazy { SavedSessions(application) }
    /** Custom covers designed for saved sessions and playlists. */
    val playlistCovers by lazy { PlaylistCoverStore(application) }
    /** Multiple isolated Google/YouTube Music account profiles. */
    val profiles by lazy { AccountProfileStore(application) }
    /** Likes and playlist changes made offline, sent when there's a connection. */
    val edits by lazy { OfflineEdits(application, this) }

    /** Whether there's a working connection, and whether it costs data (mobile, hotspots). */
    private val online = MutableStateFlow(true)
    val isOnline = online.asStateFlow()

    /**
     * Offline, the songs that can still play: downloaded, or kept whole in the song cache. Null
     * while online, when every song can. Lists grey out the rest, and playing skips them.
     */
    val playableOffline: kotlinx.coroutines.flow.StateFlow<Set<String>?> by lazy {
        combine(isOnline, downloads.rows, songCache.songs) { online, rows, cached ->
            if (online) null
            else rows.filter { it.status == DownloadStatus.DONE }.mapTo(HashSet()) { it.videoId } + cached
        }.stateIn(applicationScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, null)
    }
    @Volatile var metered = false
        private set

    /**
     * Every song that plays without a connection: downloads first, then the songs the song
     * cache holds whole, the latest played first. Offline search and lists read this.
     */
    val songsOnPhone: kotlinx.coroutines.flow.Flow<List<Track>> by lazy {
        combine(downloads.rows, songCache.songs, plays.observeLatestPerVideo(500)) { rows, cached, played ->
            val saved = rows.filter { it.status == DownloadStatus.DONE }.sortedByDescending { it.queuedAt }.map { it.track() }
            val ids = saved.mapTo(HashSet()) { it.id }
            saved + played.filter { it.videoId in cached && it.videoId !in ids }.map { it.track() }
        }
    }

    private val slowLink = MutableStateFlow(false)

    /** Connected, but Android estimates the link too slow for high quality (2G, a weak signal). */
    val isSlow = slowLink.asStateFlow()

    internal fun connection(online: Boolean, metered: Boolean, slow: Boolean = false) {
        this.online.value = online
        this.metered = metered
        slowLink.value = online && slow
    }

    /**
     * The quality to stream at on the network in use: Settings' Wi-Fi or mobile-data choice, and
     * standard quality on a slow link, so playback keeps going rather than stalling.
     */
    fun streamQuality(): StreamQuality =
        if (slowLink.value) StreamQuality.STANDARD else settings.current.let { if (metered) it.mobileQuality else it.quality }

    /** What the last resolve of each song chose, for Stats for nerds. */
    val streamDetails = MutableStateFlow<Map<String, StreamDetails>>(emptyMap())
    init {
        applicationScope.launch(Dispatchers.IO) {
            try { downloads.recover() }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { Log.w("YtmApp", "Could not resume downloads: ${e.javaClass.simpleName}") }
        }
        // Keep Smart Offline's schedule in step with its settings, and refresh the mix when they change.
        applicationScope.launch {
            settings.values.filterNotNull().map { Triple(it.smartOffline, it.smartSize, it.smartMode) }.distinctUntilChanged()
                .drop(1).collect { (enabled, _, _) ->
                    SmartOffline.schedule(application, enabled)
                    SmartOffline.runNow(application)
                }
        }
        applicationScope.launch {
            SmartOffline.schedule(application, settings.read().smartOffline)
        }
        DownloadCheckWorker.schedule(application)
    }
    val equalizerBands = MutableStateFlow<List<EqualizerBand>>(emptyList())
    val activeAudioOutput = MutableStateFlow(AudioOutputProfile.SPEAKER)
    /** Non-intrusive prompt to switch to Mono audio when Bluetooth earbuds connect. */
    val singleBudMonoPrompt = MutableStateFlow(false)
    /** Non-intrusive tip when connected Bluetooth headphones support LDAC but Android chose a lower codec. */
    val ldacCodecHint = MutableStateFlow(false)
    /** Non-intrusive trigger when car Bluetooth audio connects and auto Car Mode is enabled. */
    val carModeTrigger = MutableStateFlow(false)
    /** Active LAN URL of the local Wi-Fi Web Remote server when enabled, else null. */
    val wifiRemoteUrl = MutableStateFlow<String?>(null)
    /** Persistent per-track timestamped bookmarks and synced lyrics timing offsets. */
    val trackExtras = TrackExtrasStore(application)
    /** Optional client for self-hosted instagrapi bridge showing artist Instagram posts. */
    val artistInstagram = ArtistInstagramClient()
    var scrubbingMediaId: String? = null

    private val integrations = MutableStateFlow<ScrobbleAccounts?>(null)
    val scrobbleAccounts = integrations.asStateFlow()

    suspend fun refreshScrobbleAccounts() {
        integrations.value = client().scrobbleAccounts()
    }

    private val openMutex = Mutex()
    @Volatile private var opened: YtmClient? = null
    private val secondaryClients = java.util.concurrent.ConcurrentHashMap<String, YtmClient>()

    private val nativeEvents = MutableSharedFlow<ClientEvent>(extraBufferCapacity = 16)
    val events = nativeEvents.asSharedFlow()
    private val rejection = MutableStateFlow(false)
    /** YouTube turned the saved sign-in down; until signing in again, or out. */
    val sessionRejected = rejection.asStateFlow()

    /** The sign-in was replaced or removed: nothing rejected any more. */
    fun sessionReplaced() { rejection.value = false }
    private val revisions = MutableStateFlow(0L)
    val accountRevision = revisions.asStateFlow()
    // Pages reload when the account, podcasts or the country they're picked for change.
    val browseRevision = combine(accountRevision, settings.values.filterNotNull()
        .map { it.podcasts to it.country }.distinctUntilChanged()) { account, content -> account to content }

    private val playlistRevisions = MutableStateFlow(0L)
    private val likedRevisions = MutableStateFlow(0L)
    /** Reload trigger for collections other than Liked Music (doesn't fire on song likes). */
    val playlistRevision = combine(browseRevision, playlistRevisions) { browse, playlists -> browse to playlists }
    /** Reload trigger for the Library tab and Liked Music itself. */
    val libraryRevision = combine(browseRevision, playlistRevisions, likedRevisions) { browse, playlists, likes ->
        Triple(browse, playlists, likes)
    }

    private val knownLikedSongs = MutableStateFlow<Set<String>>(emptySet())
    /** Song IDs known to be liked for the active account in this session. */
    val likedSongs = knownLikedSongs.asStateFlow()

    fun markLiked(id: String, liked: Boolean) {
        knownLikedSongs.update { current -> if (liked) current + id else current - id }
    }

    fun markLiked(ids: Collection<String>) {
        if (ids.isEmpty()) return
        knownLikedSongs.update { it + ids }
    }

    internal val browser = AndroidWebChallenge(application, applicationScope, ::client)

    suspend fun client(): YtmClient {
        val client = opened ?: openMutex.withLock { open() }
        val prefs = settings.read()
        client.setPodcasts(prefs.podcasts)
        client.setCountry(prefs.country)
        val provider = if (profiles.activeProfile().provider == ProfileProvider.SPOTIFY) {
            uniffi.ytm_ffi.MusicProvider.SPOTIFY
        } else {
            uniffi.ytm_ffi.MusicProvider.YOU_TUBE_MUSIC
        }
        client.setProvider(provider)
        return client
    }

    /** Secure encrypted store for local integration tokens (e.g. Discord Rich Presence). */
    private val localSecrets by lazy { AndroidSecrets(application, DEFAULT_PROFILE_ID) }

    fun getDiscordToken(): String? =
        localSecrets.get("discord_rpc_token")?.toString(Charsets.UTF_8)?.takeIf { it.isNotBlank() }

    fun setDiscordToken(token: String?) {
        val clean = token?.trim().orEmpty()
        if (clean.isEmpty()) localSecrets.delete("discord_rpc_token")
        else localSecrets.set("discord_rpc_token", clean.toByteArray(Charsets.UTF_8))
    }

    fun getInstagramBridgeToken(): String? =
        localSecrets.get("instagram_bridge_token")?.toString(Charsets.UTF_8)?.takeIf { it.isNotBlank() }

    fun setInstagramBridgeToken(token: String?) {
        val clean = token?.trim().orEmpty()
        if (clean.isEmpty()) localSecrets.delete("instagram_bridge_token")
        else localSecrets.set("instagram_bridge_token", clean.toByteArray(Charsets.UTF_8))
    }

    private val igConnected = MutableStateFlow(false)
    val instagramConnected = igConnected.asStateFlow()

    fun refreshInstagramSessionState() {
        igConnected.value = getInstagramSession() != null
    }

    fun getInstagramSession(): Pair<String, String>? {
        val cookie = localSecrets.get("instagram_session_cookie")?.toString(Charsets.UTF_8)?.takeIf { it.isNotBlank() }
            ?: return null
        val csrf = localSecrets.get("instagram_session_csrf")?.toString(Charsets.UTF_8).orEmpty()
        return cookie to csrf
    }

    fun saveInstagramSession(cookieHeader: String, csrfToken: String) {
        localSecrets.set("instagram_session_cookie", cookieHeader.toByteArray(Charsets.UTF_8))
        if (csrfToken.isNotBlank()) {
            localSecrets.set("instagram_session_csrf", csrfToken.toByteArray(Charsets.UTF_8))
        } else {
            localSecrets.delete("instagram_session_csrf")
        }
        artistInstagram.clearCache()
        igConnected.value = true
    }

    fun clearInstagramSession() {
        localSecrets.delete("instagram_session_cookie")
        localSecrets.delete("instagram_session_csrf")
        artistInstagram.clearCache()
        igConnected.value = false
    }

    suspend fun reloadClientForProxy() {
        openMutex.withLock {
            opened?.destroy()
            opened = null
            closeSecondaryClients()
        }
        networkChanged()
    }

    /**
     * Returns a [YtmClient] bound to [profileId] without switching the active profile.
     * Used by Android Auto to browse Spotify (or secondary YTM) profile libraries directly.
     */
    suspend fun clientForProfile(profileId: String): YtmClient {
        if (profileId == profiles.activeId) return client()
        val profile = profiles.state.value.profiles.firstOrNull { it.id == profileId }
            ?: return client()
        val existing = secondaryClients[profileId]
        val resolved = existing ?: openMutex.withLock {
            secondaryClients[profileId] ?: openProfileClient(profileId).also { secondaryClients[profileId] = it }
        }
        val prefs = settings.read()
        resolved.setPodcasts(prefs.podcasts)
        resolved.setCountry(prefs.country)
        val provider = if (profile.provider == ProfileProvider.SPOTIFY) {
            uniffi.ytm_ffi.MusicProvider.SPOTIFY
        } else {
            uniffi.ytm_ffi.MusicProvider.YOU_TUBE_MUSIC
        }
        resolved.setProvider(provider)
        return resolved
    }

    private fun closeSecondaryClients(onlyId: String? = null) {
        if (onlyId != null) {
            secondaryClients.remove(onlyId)?.let { runCatching { it.destroy() } }
            return
        }
        val entries = secondaryClients.values.toList()
        secondaryClients.clear()
        entries.forEach { runCatching { it.destroy() } }
    }

    /** Evicts idle secondary profile clients under memory pressure (re-opened on demand). */
    fun trimMemory() {
        if (secondaryClients.isEmpty()) return
        applicationScope.launch(Dispatchers.IO) {
            openMutex.withLock { closeSecondaryClients() }
        }
    }

    private suspend fun open(): YtmClient {
        opened?.let { return it }
        return openProfileClient(profiles.activeId).also { opened = it }
    }

    private suspend fun openProfileClient(profileId: String): YtmClient {
        val prefs = settings.read()
        val route = when (prefs.proxyMode) {
            ProxyMode.OFF -> ProxyRoute.Off
            ProxyMode.CUSTOM -> prefs.proxyUrl.trim().takeIf { it.isNotEmpty() }?.let { ProxyRoute.Custom(it) } ?: ProxyRoute.System
            ProxyMode.SYSTEM -> ProxyRoute.System
        }
        return YtmClient.open(
            config = ClientConfig(
                dataDir = AccountProfileStore.dataDir(application, profileId).absolutePath,
                cacheDir = AccountProfileStore.cacheDir(application, profileId).absolutePath,
                downloadsDir = File(application.filesDir, "downloads").absolutePath,
                locale = application.resources.configuration.locales[0].toLanguageTag(),
                proxyRoute = route,
            ),
            secrets = AndroidSecrets(application, profileId),
            web = browser,
            events = object : ClientEvents {
                override fun onEvent(event: ClientEvent) {
                    if (event == ClientEvent.SESSION_REJECTED && profileId == profiles.activeId) {
                        rejection.value = true
                    }
                    nativeEvents.tryEmit(event)
                }
            },
        )
    }

    suspend fun switchProfile(profileId: String): Boolean {
        if (!profiles.selectProfile(profileId)) return false
        openMutex.withLock {
            opened?.destroy()
            opened = null
            closeSecondaryClients(profileId)
        }
        sessionReplaced()
        accountChanged()
        return true
    }

    suspend fun createAndSwitchProfile(provider: ProfileProvider = ProfileProvider.YOUTUBE_MUSIC): AccountProfile {
        val created = profiles.createProfile(provider)
        openMutex.withLock {
            opened?.destroy()
            opened = null
        }
        sessionReplaced()
        accountChanged()
        return created
    }

    suspend fun removeProfile(profileId: String): Boolean {
        val wasActive = profiles.activeId == profileId
        openMutex.withLock { closeSecondaryClients(profileId) }
        if (!profiles.removeProfile(profileId)) return false
        if (wasActive) {
            openMutex.withLock {
                opened?.destroy()
                opened = null
            }
            sessionReplaced()
            accountChanged()
        }
        return true
    }

    private val networks = MutableStateFlow(0L)
    val networkRevision = networks.asStateFlow()

    internal fun networkChanged() {
        opened?.networkChanged()
        networks.update { it + 1 }
    }

    fun accountChanged() {
        knownLikedSongs.value = emptySet()
        revisions.update { it + 1 }
        // Changes made offline were the last account's: they aren't sent to another one.
        applicationScope.launch { edits.clear() }
    }

    fun playlistsChanged() { playlistRevisions.update { it + 1 } }

    /** Notes that Liked Music changed without forcing unrelated playlist or album screens to reload. */
    fun likedSongsChanged() { likedRevisions.update { it + 1 } }

    suspend fun playlistTracks(id: String): List<Track> {
        val revision = accountRevision.value
        val client = client()
        val first = client.playlist(id)
        var cursor = first.continuation
        try {
            val songs = try { first.collection.entries.map { it.track }.toMutableList() }
                finally { first.collection.destroy() }
            while (true) {
                val current = cursor ?: break
                check(accountRevision.value == revision) { "The account changed. Try again." }
                val page = client.playlistMore(current)
                cursor = page.continuation
                current.destroy()
                songs += page.entries.map { it.track }
            }
            check(accountRevision.value == revision) { "The account changed. Try again." }
            return songs
        } finally {
            cursor?.destroy()
        }
    }

    suspend fun signOut() {
        val site = if (profiles.activeProfile().provider == ProfileProvider.SPOTIFY) {
            SignInSite.SPOTIFY
        } else {
            SignInSite.GOOGLE
        }
        client().signOut(site)
        sessionReplaced()
        accountChanged()
    }

    suspend fun resolve(videoId: String, quality: StreamQuality, rejectedHls: Boolean? = null): StreamInfo {
        val client = client()
        val start = SystemClock.elapsedRealtime()
        try {
            val result = if (rejectedHls == null) client.resolveStream(videoId, quality)
                else client.resolveAlternateStream(videoId, rejectedHls)
            val elapsed = SystemClock.elapsedRealtime() - start
            val hls = result.source is StreamSource.Hls
            Log.i("YtmApp", "resolve mime=${result.mime} itag=${result.itag} hls=$hls latencyMs=$elapsed")
            streamDetails.value = (streamDetails.value + (videoId to StreamDetails(
                result.mime, result.itag?.toInt(), hls, result.loudnessDb, quality, metered, elapsed,
            ))).entries.toList().takeLast(32).associate { it.toPair() }
            return result
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            val elapsed = SystemClock.elapsedRealtime() - start
            Log.w("YtmApp", "resolve failed type=${error.javaClass.simpleName} latencyMs=$elapsed")
            throw error
        }
    }
}

/** The YouTube Music playlist ID for Liked Music. */
const val LIKED_MUSIC_PLAYLIST_ID = "LM"

/** Whether [playlistId] refers to Liked Music (with or without YouTube's `VL` prefix) or Spotify Liked Songs. */
fun isLikedMusicPlaylist(playlistId: String): Boolean =
    playlistId.removePrefix("VL") == LIKED_MUSIC_PLAYLIST_ID || playlistId == "sp:liked"

/** How a song is being streamed, as Stats for nerds shows it. */
data class StreamDetails(
    val mime: String?,
    val itag: Int?,
    val hls: Boolean,
    val loudnessDb: Float?,
    val quality: StreamQuality,
    val metered: Boolean,
    val resolveMs: Long,
)
