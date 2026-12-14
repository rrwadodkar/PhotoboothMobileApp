package com.photobooth.client.data.discovery

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class TailscaleUtilsTest {

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    @Test
    fun detectsTailscaleCgnatRangeCorrectly() {
        assertTrue(TailscaleUtils.isTailscaleIpv4Literal("100.64.0.1"))
        assertTrue(TailscaleUtils.isTailscaleIpv4Literal("100.101.42.19"))
        assertTrue(TailscaleUtils.isTailscaleIpv4Literal("100.127.255.254"))

        assertFalse(TailscaleUtils.isTailscaleIpv4Literal("100.63.255.255"))
        assertFalse(TailscaleUtils.isTailscaleIpv4Literal("100.128.0.1"))
        assertFalse(TailscaleUtils.isTailscaleIpv4Literal("192.168.1.50"))
        assertFalse(TailscaleUtils.isTailscaleIpv4Literal("10.0.2.2"))

        assertTrue(TailscaleUtils.isTailscaleIpv4(InetAddress.getByName("100.99.88.77")))
        assertFalse(TailscaleUtils.isTailscaleIpv4(InetAddress.getByName("192.168.1.10")))
    }

    @Test
    fun classifiesEndpointsByType() {
        assertEquals(EndpointType.TAILSCALE, TailscaleUtils.classifyEndpoint("http://100.80.12.3:3000"))
        assertEquals(EndpointType.TAILSCALE, TailscaleUtils.classifyEndpoint("https://laptop.tail1234.ts.net"))
        assertEquals(EndpointType.LAN, TailscaleUtils.classifyEndpoint("http://192.168.1.42:3000"))
        assertEquals(EndpointType.LAN, TailscaleUtils.classifyEndpoint("http://photobooth.local:3000"))
        assertEquals(EndpointType.EMULATOR, TailscaleUtils.classifyEndpoint("http://10.0.2.2:3000"))
        assertEquals(EndpointType.OTHER, TailscaleUtils.classifyEndpoint("https://photos.example.com"))
    }

    @Test
    fun buildsNormalizedUrlsFromHostsAndSchemes() {
        assertEquals("http://my-laptop:3000", TailscaleUtils.buildServerUrl("my-laptop", 3000))
        assertEquals(
            "http://100.77.10.2:3000",
            TailscaleUtils.buildServerUrl("100.77.10.2", 3000)
        )
        assertEquals(
            "https://my-laptop.tail1234.ts.net",
            TailscaleUtils.buildServerUrl("https://my-laptop.tail1234.ts.net/", 3000)
        )
        assertEquals(
            "http://192.168.1.50:8080",
            TailscaleUtils.buildServerUrl("192.168.1.50:8080", 3000)
        )
        assertNull(TailscaleUtils.buildServerUrl("   ", 3000))
    }

    @Test
    fun prefersTailscaleIpv4OverOtherAddressesWhenResolving() {
        val addresses = arrayOf(
            InetAddress.getByName("fd7a:115c:a1e0::1234"),
            InetAddress.getByName("192.168.1.25"),
            InetAddress.getByName("100.112.45.67")
        )
        assertEquals("100.112.45.67", TailscaleUtils.pickPreferredResolvedHost(addresses))
    }

    @Test
    fun extractsOnlineTailscalePeersFromApiJson() {
        val raw = """
            {
              "devices": [
                {
                  "id": "1",
                  "name": "laptop.tail123.ts.net",
                  "addresses": ["100.88.1.10", "fd7a:115c:a1e0::1"],
                  "online": true
                },
                {
                  "id": "2",
                  "name": "offline-box.tail123.ts.net",
                  "addresses": ["100.88.1.20"],
                  "online": false
                },
                {
                  "id": "3",
                  "name": "phone.tail123.ts.net",
                  "addresses": ["100.88.1.10", "100.88.1.30"],
                  "connectedToControl": true
                }
              ]
            }
        """.trimIndent()

        val ips = TailscaleUtils.extractTailscaleIpsFromDevicesJson(raw, json)
        assertEquals(listOf("100.88.1.10", "100.88.1.30"), ips)
    }
}
