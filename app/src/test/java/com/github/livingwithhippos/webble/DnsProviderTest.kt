package com.github.livingwithhippos.webble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsProviderTest {

    @Test
    fun dohUrls() {
        assertTrue(DohUrls.isValid("https://dns.example.org/dns-query"))
        assertTrue(DohUrls.isValid("  HTTPS://dns.example.org/dns-query  "))
        assertTrue(DohUrls.isValid("https://1.1.1.1/dns-query"))
        assertFalse(DohUrls.isValid("http://dns.example.org/dns-query"))
        assertFalse(DohUrls.isValid("https://"))
        assertFalse(DohUrls.isValid("https://dns example.org"))
        assertFalse(DohUrls.isValid("dns.example.org"))
        assertFalse(DohUrls.isValid(""))
    }

    @Test
    fun presetsAreValid() {
        DnsProvider.entries.mapNotNull { it.url }.forEach { assertTrue(it, DohUrls.isValid(it)) }
    }

    @Test
    fun fromKey() {
        assertEquals(DnsProvider.OFF, DnsProvider.fromKey(null))
        assertEquals(DnsProvider.OFF, DnsProvider.fromKey("nope"))
        assertEquals(DnsProvider.QUAD9, DnsProvider.fromKey("quad9"))
    }
}
