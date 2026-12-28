package org.ytm.app.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LanCastTest {
    @Test
    fun parsesSsdpLocationHeader() {
        val response = "HTTP/1.1 200 OK\r\nST: urn:schemas-upnp-org:device:MediaRenderer:1\r\nLOCATION: http://192.168.1.42:8200/desc.xml\r\n\r\n"
        assertEquals("http://192.168.1.42:8200/desc.xml", parseSsdpLocation(response))
        assertNull(parseSsdpLocation("HTTP/1.1 200 OK\r\nSERVER: test\r\n\r\n"))
    }

    @Test
    fun parsesUpnpRendererXmlAndResolvesRelativeControlUrls() {
        val xml = """
            <root><device>
              <friendlyName>Living Room Speaker</friendlyName>
              <manufacturer>Sonos</manufacturer>
              <UDN>uuid:1234</UDN>
              <serviceList>
                <service>
                  <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
                  <controlURL>/MediaRenderer/AVTransport/Control</controlURL>
                </service>
                <service>
                  <serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType>
                  <controlURL>/MediaRenderer/RenderingControl/Control</controlURL>
                </service>
              </serviceList>
            </device></root>
        """.trimIndent()
        val device = parseUpnpRendererXml("http://192.168.1.42:1400/xml/device_description.xml", xml)
        assertNotNull(device)
        assertEquals("Living Room Speaker", device!!.name)
        assertEquals("http://192.168.1.42:1400/MediaRenderer/AVTransport/Control", device.avTransportUrl)
        assertEquals("http://192.168.1.42:1400/MediaRenderer/RenderingControl/Control", device.renderingControlUrl)
    }

    @Test
    fun buildsEscapedSetUriSoapEnvelope() {
        val soap = buildSetUriSoapEnvelope(
            streamUrl = "https://example.com/audio?a=1&b=2",
            title = "Rock & Roll",
            artist = "Led <Zeppelin>",
            artworkUrl = "https://example.com/art.jpg",
            mimeType = "audio/mp4",
        )
        assertTrue(soap.contains("SetAVTransportURI"))
        assertTrue(soap.contains("https://example.com/audio?a=1&amp;b=2"))
        assertTrue(soap.contains("Rock &amp;amp; Roll"))
    }
}
