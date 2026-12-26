package dev.simplepbx

import dev.simplepbx.services.PublicIpDetector
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import java.net.URI
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PublicIpDetectorTest {
    @Test
    fun `validates public IPv4 addresses and rejects private, loopback, CGNAT, link-local, multicast`() {
        assertTrue(PublicIpDetector.isPublicIpv4("203.0.113.42"))
        assertTrue(PublicIpDetector.isPublicIpv4("1.1.1.1"))
        assertTrue(PublicIpDetector.isPublicIpv4("88.198.10.20"))

        assertFalse(PublicIpDetector.isPublicIpv4("127.0.0.1"))
        assertFalse(PublicIpDetector.isPublicIpv4("10.0.0.5"))
        assertFalse(PublicIpDetector.isPublicIpv4("172.16.0.1"))
        assertFalse(PublicIpDetector.isPublicIpv4("172.31.255.254"))
        assertFalse(PublicIpDetector.isPublicIpv4("192.168.1.10"))
        assertFalse(PublicIpDetector.isPublicIpv4("100.64.0.1"))
        assertFalse(PublicIpDetector.isPublicIpv4("169.254.1.1"))
        assertFalse(PublicIpDetector.isPublicIpv4("224.0.0.1"))
        assertFalse(PublicIpDetector.isPublicIpv4("0.0.0.0"))
        assertFalse(PublicIpDetector.isPublicIpv4("not-an-ip"))
    }

    @Test
    fun `falls back across endpoints and skips private or failing responses`() = runBlocking {
        val calls = mutableListOf<String>()
        val detector = PublicIpDetector(
            enabled = true,
            endpoints = listOf(
                URI.create("https://first.example/ip"),
                URI.create("https://second.example/ip"),
                URI.create("https://third.example/ip"),
            ),
        ) { uri ->
            calls.add(uri.host)
            when (uri.host) {
                "first.example" -> throw RuntimeException("timeout")
                "second.example" -> "10.0.0.9\n"
                "third.example" -> "198.51.100.77\n"
                else -> null
            }
        }

        val result = detector.detect()
        assertEquals("198.51.100.77", result.externalIp)
        assertEquals("third.example", result.source)
        assertEquals(listOf("first.example", "second.example", "third.example"), calls)
    }

    @Test
    fun `returns null immediately when disabled`() = runBlocking {
        var called = false
        val detector = PublicIpDetector(enabled = false) {
            called = true
            "203.0.113.1"
        }
        val result = detector.detect()
        assertNull(result.externalIp)
        assertNull(result.source)
        assertFalse(called)
    }
}
