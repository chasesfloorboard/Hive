package com.local.hive.mobile.data

import okhttp3.Dns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.UnknownHostException

class HiveDnsTest {
    private val dohAddr = InetAddress.getByAddress("doh", byteArrayOf(142.toByte(), 251.toByte(), 150.toByte(), 4))
    private val sysAddr = InetAddress.getByAddress("sys", byteArrayOf(10, 0, 0, 1))
    private val doh = Dns { listOf(dohAddr) }
    private val system = Dns { listOf(sysAddr) }

    @Test fun `youtube api and media hosts route through DoH`() {
        assertTrue(HiveDns.usesDoh("www.youtube.com"))
        assertTrue(HiveDns.usesDoh("youtube.com"))
        assertTrue(HiveDns.usesDoh("youtubei.googleapis.com"))
        assertTrue(HiveDns.usesDoh("rr5---sn-qja5mc-5h.googlevideo.com"))
        assertTrue(HiveDns.usesDoh("i.ytimg.com"))
        assertTrue(HiveDns.usesDoh("yt3.ggpht.com"))
        assertTrue(HiveDns.usesDoh("WWW.YOUTUBE.COM")) // case-insensitive
    }

    @Test fun `non-youtube hosts and IP literals use the system resolver`() {
        assertFalse(HiveDns.usesDoh("example.com"))
        assertFalse(HiveDns.usesDoh("api.music.apple.com"))
        assertFalse(HiveDns.usesDoh("100.64.0.1"))         // a Tailscale peer (IP literal)
        assertFalse(HiveDns.usesDoh("notyoutube.com.evil.com"))
        assertFalse(HiveDns.usesDoh("youtube.com.evil.com")) // suffix must be a real label boundary
    }

    @Test fun `lookup sends youtube to DoH and everything else to system`() {
        val dns = HiveDns(doh, system)
        assertEquals(listOf(dohAddr), dns.lookup("music.youtube.com"))
        assertEquals(listOf(sysAddr), dns.lookup("example.com"))
        assertEquals(listOf(sysAddr), dns.lookup("100.64.0.1"))
    }

    @Test fun `a DoH failure falls back to the system resolver`() {
        val failingDoh = Dns { throw UnknownHostException("blocked") }
        val dns = HiveDns(failingDoh, system)
        assertEquals(listOf(sysAddr), dns.lookup("www.youtube.com"))
    }

    @Test fun `an empty DoH answer falls back to the system resolver`() {
        val emptyDoh = Dns { emptyList() }
        val dns = HiveDns(emptyDoh, system)
        assertEquals(listOf(sysAddr), dns.lookup("www.youtube.com"))
    }
}
