package com.github.livingwithhippos.webble.web

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/**
 * Looks up hostnames with DNS over HTTPS at [url]. The DoH server's own name is looked up with the
 * phone's DNS (the bootstrap): that is the only lookup that doesn't go over DoH.
 */
class DohResolver(val url: String) {

    private val doh = DnsOverHttps.Builder()
        .client(
            OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .build(),
        )
        .url(url.toHttpUrl())
        .includeIPv6(true)
        .build()

    private class Entry(val addresses: List<InetAddress>, val expires: Long)

    /** Host to addresses, least recently used first, so that one is dropped when full. */
    private val cache = object : LinkedHashMap<String, Entry>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>) =
            size > MAX_ENTRIES
    }

    /** Blocking: call off the main thread. Throws [UnknownHostException] when it can't resolve. */
    fun lookup(host: String): List<InetAddress> {
        val name = host.removePrefix("[").removeSuffix("]")
        // An IP address needs no lookup (getByName doesn't use DNS for literals).
        if (isIpLiteral(name)) return listOf(InetAddress.getByName(name))

        val key = name.lowercase()
        val now = System.currentTimeMillis()
        synchronized(cache) {
            cache[key]?.takeIf { it.expires > now }?.let { return it.addresses }
        }
        val addresses = doh.lookup(key)
        if (addresses.isEmpty()) throw UnknownHostException(key)
        synchronized(cache) { cache[key] = Entry(addresses, now + TTL_MS) }
        return addresses
    }

    private companion object {
        const val MAX_ENTRIES = 500
        const val TTL_MS = 60_000L
        val IPV4 = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")

        fun isIpLiteral(name: String) = IPV4.matches(name) || ':' in name
    }
}
