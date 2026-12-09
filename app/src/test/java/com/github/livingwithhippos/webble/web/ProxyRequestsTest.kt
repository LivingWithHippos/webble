package com.github.livingwithhippos.webble.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProxyRequestsTest {

    @Test
    fun parsesHead() {
        val head = ProxyRequests.parseHead(
            "GET http://example.com/a?b=1 HTTP/1.1\r\nHost: example.com\r\nProxy-Connection: keep-alive\r\n\r\n",
        )!!
        assertEquals("GET", head.method)
        assertEquals("http://example.com/a?b=1", head.target)
        assertEquals("HTTP/1.1", head.version)
        assertEquals(listOf("Host" to "example.com", "Proxy-Connection" to "keep-alive"), head.headers)
    }

    @Test
    fun rejectsMalformedHeads() {
        assertNull(ProxyRequests.parseHead(""))
        assertNull(ProxyRequests.parseHead("GET /\r\n\r\n"))
        assertNull(ProxyRequests.parseHead("GET / SPDY/3\r\n\r\n"))
        assertNull(ProxyRequests.parseHead("GET / HTTP/1.1\r\nno colon here\r\n\r\n"))
    }

    @Test
    fun connectTargets() {
        assertEquals(ProxyRequests.HostPort("example.com", 443), ProxyRequests.connectTarget("example.com:443"))
        assertEquals(ProxyRequests.HostPort("[2001:db8::1]", 443), ProxyRequests.connectTarget("[2001:db8::1]:443"))
        assertNull(ProxyRequests.connectTarget("example.com"))
        assertNull(ProxyRequests.connectTarget("example.com:0"))
        assertNull(ProxyRequests.connectTarget("example.com:99999"))
        assertNull(ProxyRequests.connectTarget(":443"))
    }

    @Test
    fun forwardTargets() {
        assertEquals(
            ProxyRequests.Forward("example.com", 80, "/a?b=1"),
            ProxyRequests.forwardTarget("http://example.com/a?b=1"),
        )
        assertEquals(
            ProxyRequests.Forward("example.com", 8080, "/"),
            ProxyRequests.forwardTarget("http://example.com:8080"),
        )
        assertNull(ProxyRequests.forwardTarget("https://example.com/"))
        assertNull(ProxyRequests.forwardTarget("/relative"))
    }

    @Test
    fun rewritesForTheSite() {
        val head = ProxyRequests.parseHead(
            "GET http://example.com/a HTTP/1.1\r\nHost: example.com\r\nProxy-Connection: keep-alive\r\n" +
                "Connection: keep-alive\r\nKeep-Alive: 300\r\nAccept: */*\r\n\r\n",
        )!!
        val forward = ProxyRequests.forwardTarget(head.target)!!
        assertEquals(
            "GET /a HTTP/1.1\r\nHost: example.com\r\nAccept: */*\r\nConnection: close\r\n\r\n",
            ProxyRequests.rewrite(head, forward),
        )
    }

    @Test
    fun addsMissingHost() {
        val head = ProxyRequests.parseHead("GET http://example.com:8080/ HTTP/1.0\r\n\r\n")!!
        val rewritten = ProxyRequests.rewrite(head, ProxyRequests.forwardTarget(head.target)!!)
        assertTrue(rewritten.contains("Host: example.com:8080\r\n"))
        assertFalse(rewritten.contains("Proxy"))
    }
}
