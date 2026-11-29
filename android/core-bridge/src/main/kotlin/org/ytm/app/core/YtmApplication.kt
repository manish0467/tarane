package org.ytm.app.core

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.os.SystemClock
import android.util.Log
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
import java.io.File

class YtmApplication : Application() {
    lateinit var music: MusicRepository
        private set

    override fun onCreate() {
        super.onCreate()
        music = MusicRepository(this)
        getSystemService(ConnectivityManager::class.java)?.registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = music.networkChanged()
                override fun onLost(network: Network) = music.networkChanged()
            },
        )
    }
}

class MusicRepository internal constructor(private val application: Application) {
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val settings = PlaybackSettings(application, applicationScope)
    val downloads by lazy { DownloadRepository(application, settings) }
    val spotifyTransfers by lazy { SpotifyTransfers(application) }
    init {
        applicationScope.launch(Dispatchers.IO) {
            try { downloads.recover() }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { Log.w("YtmApp", "Could not resume downloads: ${e.javaClass.simpleName}") }
        }
    }
    val equalizerBands = MutableStateFlow<List<EqualizerBand>>(emptyList())
    var scrubbingMediaId: String? = null

    private val integrations = MutableStateFlow<ScrobbleAccounts?>(null)
    val scrobbleAccounts = integrations.asStateFlow()

    suspend fun refreshScrobbleAccounts() {
        integrations.value = client().scrobbleAccounts()
    }

    private val openMutex = Mutex()
    @Volatile private var opened: YtmClient? = null

    private val nativeEvents = MutableSharedFlow<ClientEvent>(extraBufferCapacity = 16)
    val events = nativeEvents.asSharedFlow()
    private val revisions = MutableStateFlow(0L)
    val accountRevision = revisions.asStateFlow()
    val browseRevision = combine(accountRevision, settings.values.filterNotNull()
        .map { it.podcasts }.distinctUntilChanged()) { account, podcasts -> account to podcasts }

    private val playlistRevisions = MutableStateFlow(0L)
    val libraryRevision = combine(browseRevision, playlistRevisions) { browse, playlists -> browse to playlists }

    internal val browser = AndroidWebChallenge(application, applicationScope, ::client)

    suspend fun client(): YtmClient {
        val client = opened ?: openMutex.withLock { open() }
        client.setPodcasts(settings.read().podcasts)
        return client
    }

    private suspend fun open(): YtmClient =
        opened ?: YtmClient.open(
            config = ClientConfig(
                dataDir = File(application.filesDir, "ytm").absolutePath,
                cacheDir = File(application.cacheDir, "ytm").absolutePath,
                downloadsDir = File(application.filesDir, "downloads").absolutePath,
                locale = application.resources.configuration.locales[0].toLanguageTag(),
                proxyRoute = ProxyRoute.System,
            ),
            secrets = AndroidSecrets(application),
            web = browser,
            events = object : ClientEvents {
                override fun onEvent(event: ClientEvent) {
                    nativeEvents.tryEmit(event)
                }
            },
        ).also { opened = it }

    private val networks = MutableStateFlow(0L)
    val networkRevision = networks.asStateFlow()

    internal fun networkChanged() {
        opened?.networkChanged()
        networks.update { it + 1 }
    }

    fun accountChanged() {
        revisions.update { it + 1 }
    }

    fun playlistsChanged() { playlistRevisions.update { it + 1 } }

    suspend fun signOut() {
        client().signOut(SignInSite.GOOGLE)
        accountChanged()
    }

    suspend fun resolve(videoId: String, quality: StreamQuality): StreamInfo {
        val client = client()
        val start = SystemClock.elapsedRealtime()
        try {
            val result = client.resolveStream(videoId, quality)
            val elapsed = SystemClock.elapsedRealtime() - start
            val hls = result.source is StreamSource.Hls
            Log.i("YtmApp", "resolve mime=${result.mime} itag=${result.itag} hls=$hls latencyMs=$elapsed")
            return result
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            val elapsed = SystemClock.elapsedRealtime() - start
            Log.w("YtmApp", "resolve failed type=${error.javaClass.simpleName} latencyMs=$elapsed")
            throw error
        }
    }
}
