package org.ytm.app.playback

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL

data class LanCastDevice(
    val id: String,
    val name: String,
    val manufacturer: String?,
    val avTransportUrl: String,
    val renderingControlUrl: String?,
)

data class LanCastState(
    val scanning: Boolean = false,
    val devices: List<LanCastDevice> = emptyList(),
    val connected: LanCastDevice? = null,
    val castingTitle: String? = null,
    val playing: Boolean = false,
    val volume: Int = 50,
    val error: String? = null,
)

/**
 * Pure-Kotlin UPnP / DLNA MediaRenderer controller (SSDP discovery + AVTransport SOAP).
 * Works with Wi-Fi speakers, receivers, Kodi, VLC, and smart TVs without requiring
 * proprietary Google Play Services Cast SDKs.
 */
object LanCastManager {
    private val mutable = MutableStateFlow(LanCastState())
    val state: StateFlow<LanCastState> = mutable.asStateFlow()

    suspend fun discover(timeoutMs: Int = 2200) {
        mutable.value = mutable.value.copy(scanning = true, error = null)
        val found = withContext(Dispatchers.IO) {
            val locations = discoverSsdpLocations(timeoutMs)
            locations.mapNotNull { loc ->
                runCatching {
                    val xml = httpGet(loc)
                    parseUpnpRendererXml(loc, xml)
                }.getOrNull()
            }.distinctBy { it.avTransportUrl }
        }
        mutable.value = mutable.value.copy(scanning = false, devices = found)
    }

    suspend fun castTrack(
        device: LanCastDevice,
        streamUrl: String,
        title: String,
        artist: String,
        artworkUrl: String?,
        mimeType: String?,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val setUriBody = buildSetUriSoapEnvelope(streamUrl, title, artist, artworkUrl, mimeType ?: "audio/mp4")
            soapPost(device.avTransportUrl, AV_TRANSPORT_TYPE, "SetAVTransportURI", setUriBody)
            val playBody = buildSimpleSoapEnvelope(AV_TRANSPORT_TYPE, "Play", "<InstanceID>0</InstanceID><Speed>1</Speed>")
            soapPost(device.avTransportUrl, AV_TRANSPORT_TYPE, "Play", playBody)
            mutable.value = mutable.value.copy(
                connected = device,
                castingTitle = title,
                playing = true,
                error = null,
            )
        }.onFailure { err ->
            Log.w("TaraneCast", "Cast failed: ${err.message}")
            mutable.value = mutable.value.copy(error = err.message ?: "Could not cast to ${device.name}")
        }
    }

    suspend fun togglePlayPause() {
        val device = mutable.value.connected ?: return
        val shouldPlay = !mutable.value.playing
        withContext(Dispatchers.IO) {
            runCatching {
                if (shouldPlay) {
                    val body = buildSimpleSoapEnvelope(AV_TRANSPORT_TYPE, "Play", "<InstanceID>0</InstanceID><Speed>1</Speed>")
                    soapPost(device.avTransportUrl, AV_TRANSPORT_TYPE, "Play", body)
                } else {
                    val body = buildSimpleSoapEnvelope(AV_TRANSPORT_TYPE, "Pause", "<InstanceID>0</InstanceID>")
                    soapPost(device.avTransportUrl, AV_TRANSPORT_TYPE, "Pause", body)
                }
                mutable.value = mutable.value.copy(playing = shouldPlay, error = null)
            }.onFailure { err ->
                mutable.value = mutable.value.copy(error = err.message)
            }
        }
    }

    suspend fun setVolume(percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        val device = mutable.value.connected ?: return
        val controlUrl = device.renderingControlUrl ?: return
        mutable.value = mutable.value.copy(volume = clamped)
        withContext(Dispatchers.IO) {
            runCatching {
                val body = buildSimpleSoapEnvelope(
                    RENDERING_CONTROL_TYPE,
                    "SetVolume",
                    "<InstanceID>0</InstanceID><Channel>Master</Channel><DesiredVolume>$clamped</DesiredVolume>",
                )
                soapPost(controlUrl, RENDERING_CONTROL_TYPE, "SetVolume", body)
            }
        }
    }

    suspend fun disconnect() {
        val device = mutable.value.connected
        if (device != null) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val body = buildSimpleSoapEnvelope(AV_TRANSPORT_TYPE, "Stop", "<InstanceID>0</InstanceID>")
                    soapPost(device.avTransportUrl, AV_TRANSPORT_TYPE, "Stop", body)
                }
            }
        }
        mutable.value = mutable.value.copy(connected = null, castingTitle = null, playing = false, error = null)
    }

    private fun discoverSsdpLocations(timeoutMs: Int): Set<String> {
        val locations = LinkedHashSet<String>()
        val targets = listOf(
            "urn:schemas-upnp-org:device:MediaRenderer:1",
            "urn:schemas-upnp-org:service:AVTransport:1",
        )
        DatagramSocket().use { socket ->
            socket.soTimeout = 450
            val group = InetAddress.getByName("239.255.255.250")
            for (st in targets) {
                val query = buildString {
                    append("M-SEARCH * HTTP/1.1\r\n")
                    append("HOST: 239.255.255.250:1900\r\n")
                    append("MAN: \"ssdp:discover\"\r\n")
                    append("MX: 2\r\n")
                    append("ST: ").append(st).append("\r\n\r\n")
                }.toByteArray(Charsets.UTF_8)
                runCatching {
                    socket.send(DatagramPacket(query, query.size, group, 1900))
                }
            }
            val deadline = System.currentTimeMillis() + timeoutMs
            val buf = ByteArray(2048)
            while (System.currentTimeMillis() < deadline) {
                val packet = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(packet)
                    val response = String(packet.data, 0, packet.length, Charsets.UTF_8)
                    parseSsdpLocation(response)?.let { locations += it }
                } catch (_: SocketTimeoutException) {
                    // keep polling until deadline
                } catch (_: Exception) {
                    break
                }
            }
        }
        return locations
    }

    private fun httpGet(url: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 2500
            readTimeout = 2500
            requestMethod = "GET"
        }
        try {
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun soapPost(controlUrl: String, serviceType: String, action: String, body: String) {
        val conn = (URL(controlUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 4000
            readTimeout = 4000
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
            setRequestProperty("SOAPACTION", "\"$serviceType#$action\"")
        }
        try {
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("Speaker returned HTTP $code for $action")
            }
        } finally {
            conn.disconnect()
        }
    }
}

internal const val AV_TRANSPORT_TYPE = "urn:schemas-upnp-org:service:AVTransport:1"
internal const val RENDERING_CONTROL_TYPE = "urn:schemas-upnp-org:service:RenderingControl:1"

internal fun parseSsdpLocation(response: String): String? =
    response.lineSequence()
        .firstOrNull { it.startsWith("LOCATION:", ignoreCase = true) }
        ?.substringAfter(':')
        ?.trim()
        ?.takeIf { it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true) }

internal fun parseUpnpRendererXml(locationUrl: String, xml: String): LanCastDevice? {
    val avControl = extractServiceControlUrl(xml, "AVTransport") ?: return null
    val renderControl = extractServiceControlUrl(xml, "RenderingControl")
    val friendlyName = extractXmlTag(xml, "friendlyName")?.trim()?.takeIf { it.isNotBlank() } ?: "Wi-Fi Speaker"
    val manufacturer = extractXmlTag(xml, "manufacturer")?.trim()?.takeIf { it.isNotBlank() }
    val udn = extractXmlTag(xml, "UDN")?.trim()?.takeIf { it.isNotBlank() } ?: locationUrl
    val base = URI(locationUrl)
    return LanCastDevice(
        id = udn,
        name = friendlyName,
        manufacturer = manufacturer,
        avTransportUrl = base.resolve(avControl).toString(),
        renderingControlUrl = renderControl?.let { base.resolve(it).toString() },
    )
}

private fun extractXmlTag(xml: String, tag: String): String? {
    val regex = Regex("<$tag[^>]*>(.*?)</$tag>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    return regex.find(xml)?.groupValues?.getOrNull(1)
}

private fun extractServiceControlUrl(xml: String, serviceKeyword: String): String? {
    val serviceRegex = Regex("<service[^>]*>(.*?)</service>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    for (match in serviceRegex.findAll(xml)) {
        val block = match.groupValues[1]
        val type = extractXmlTag(block, "serviceType") ?: continue
        if (type.contains(serviceKeyword, ignoreCase = true)) {
            val control = extractXmlTag(block, "controlURL")?.trim()
            if (!control.isNullOrBlank()) return control
        }
    }
    return null
}

internal fun xmlEscape(value: String): String =
    value.replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

internal fun buildSimpleSoapEnvelope(serviceType: String, action: String, innerXml: String): String =
    """<?xml version="1.0" encoding="utf-8"?>""" +
        """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">""" +
        """<s:Body><u:$action xmlns:u="$serviceType">$innerXml</u:$action></s:Body></s:Envelope>"""

internal fun buildSetUriSoapEnvelope(
    streamUrl: String,
    title: String,
    artist: String,
    artworkUrl: String?,
    mimeType: String,
): String {
    val artTag = artworkUrl?.takeIf { it.isNotBlank() }?.let { "<upnp:albumArtURI>${xmlEscape(it)}</upnp:albumArtURI>" }.orEmpty()
    val didl = """<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/">""" +
        """<item id="0" parentID="-1" restricted="1">""" +
        """<dc:title>${xmlEscape(title)}</dc:title>""" +
        """<dc:creator>${xmlEscape(artist)}</dc:creator>""" +
        artTag +
        """<upnp:class>object.item.audioItem.musicTrack</upnp:class>""" +
        """<res protocolInfo="http-get:*:${xmlEscape(mimeType)}:*">${xmlEscape(streamUrl)}</res>""" +
        """</item></DIDL-Lite>"""
    return buildSimpleSoapEnvelope(
        AV_TRANSPORT_TYPE,
        "SetAVTransportURI",
        "<InstanceID>0</InstanceID>" +
            "<CurrentURI>${xmlEscape(streamUrl)}</CurrentURI>" +
            "<CurrentURIMetaData>${xmlEscape(didl)}</CurrentURIMetaData>",
    )
}
