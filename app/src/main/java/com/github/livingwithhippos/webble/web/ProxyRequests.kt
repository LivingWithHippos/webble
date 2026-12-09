package com.github.livingwithhippos.webble.web

import java.net.URI

/** Parsing and rewriting of the requests WebView sends to the local proxy. Plain Kotlin, unit-tested. */
object ProxyRequests {

    data class Head(
        val method: String,
        val target: String,
        val version: String,
        val headers: List<Pair<String, String>>,
    )

    data class HostPort(val host: String, val port: Int)

    /** Where a plain-HTTP request goes, and the path to send it with ("origin form"). */
    data class Forward(val host: String, val port: Int, val path: String)

    /** The request line and headers, or null when it isn't a well-formed HTTP/1.x request. */
    fun parseHead(text: String): Head? {
        val lines = text.split("\r\n").dropLastWhile { it.isEmpty() }
        val parts = lines.firstOrNull()?.split(' ') ?: return null
        if (parts.size != 3 || !parts[2].startsWith("HTTP/1.")) return null
        val headers = lines.drop(1).map { line ->
            val colon = line.indexOf(':')
            if (colon <= 0) return null
            line.substring(0, colon).trim() to line.substring(colon + 1).trim()
        }
        return Head(parts[0], parts[1], parts[2], headers)
    }

    /** "host:port" or "[v6]:port" from a CONNECT request. */
    fun connectTarget(target: String): HostPort? {
        val colon = target.lastIndexOf(':')
        if (colon <= 0) return null
        val host = target.substring(0, colon)
        val port = target.substring(colon + 1).toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        if (host.isBlank() || host.startsWith("[") != host.endsWith("]")) return null
        return HostPort(host, port)
    }

    /** An absolute http:// URL (what a browser sends to a proxy) as host, port and path. */
    fun forwardTarget(target: String): Forward? {
        val uri = try {
            URI(target)
        } catch (_: Exception) {
            return null
        }
        if (!uri.scheme.equals("http", ignoreCase = true)) return null
        val host = uri.host ?: return null
        val port = if (uri.port == -1) 80 else uri.port
        val path = (uri.rawPath?.takeIf { it.isNotEmpty() } ?: "/") +
            (uri.rawQuery?.let { "?$it" } ?: "")
        return Forward(host, port, path)
    }

    /**
     * The request to send to the site: origin-form request line, no proxy headers, and
     * Connection: close so each connection carries one request (they may go to different hosts).
     */
    fun rewrite(head: Head, forward: Forward): String = buildString {
        append("${head.method} ${forward.path} ${head.version}\r\n")
        var hasHost = false
        for ((name, value) in head.headers) {
            val lower = name.lowercase()
            if (lower.startsWith("proxy-") || lower == "connection" || lower == "keep-alive") continue
            if (lower == "host") hasHost = true
            append("$name: $value\r\n")
        }
        if (!hasHost) {
            val host = if (forward.port == 80) forward.host else "${forward.host}:${forward.port}"
            append("Host: $host\r\n")
        }
        append("Connection: close\r\n\r\n")
    }
}
