package com.github.livingwithhippos.webble.web

import android.util.Log
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * A small HTTP proxy on 127.0.0.1 that WebView is pointed at (see DohController). WebView then
 * doesn't look up hostnames itself: it sends them here, and they are looked up with [DohResolver].
 * Handles CONNECT (https, wss) and plain http requests.
 *
 * Any app on the phone could connect to it if it found the random port. It only forwards
 * connections, and Android gives non-VPN apps no reliable way to tell which app is connecting.
 */
class DohProxy(private val resolver: DohResolver) {

    companion object {
        /**
         * Where the proxy listens, and what WebView and favicons connect to. IPv4 on purpose:
         * on Android InetAddress.getLoopbackAddress() is ::1, which refuses 127.0.0.1.
         */
        const val LOOPBACK_HOST = "127.0.0.1"

        private const val TAG = "DohProxy"
        private const val MAX_HEAD = 64 * 1024
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val HEAD_TIMEOUT_MS = 30_000
        private const val BUFFER = 16 * 1024
    }

    // A literal address: no DNS lookup.
    private val server = ServerSocket(0, 50, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
    val port: Int = server.localPort

    /** The DoH server lookups go to. */
    val resolverUrl: String get() = resolver.url

    private val pool: ExecutorService = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, TAG).apply { isDaemon = true }
    }

    @Volatile
    private var running = true

    /** Hostnames only when enabled: adb shell setprop log.tag.DohProxy DEBUG */
    private val debug get() = Log.isLoggable(TAG, Log.DEBUG)

    init {
        pool.execute {
            while (running) {
                val client = try {
                    server.accept()
                } catch (_: IOException) {
                    break // closed by stop()
                }
                pool.execute { handle(client) }
            }
        }
        Log.i(TAG, "DoH proxy listening on $LOOPBACK_HOST:$port")
        // Off the main thread (Android forbids socket connects there): only to report problems.
        pool.execute {
            try {
                Socket().use { it.connect(InetSocketAddress(LOOPBACK_HOST, port), 1_000) }
            } catch (e: IOException) {
                Log.w(TAG, "DoH proxy isn't reachable on $LOOPBACK_HOST:$port", e)
            }
        }
    }

    fun stop() {
        running = false
        try {
            server.close()
        } catch (_: IOException) {
        }
        pool.shutdownNow()
    }

    private fun handle(client: Socket) {
        client.use {
            try {
                client.soTimeout = HEAD_TIMEOUT_MS
                val input = BufferedInputStream(client.getInputStream())
                val output = client.getOutputStream()
                val head = readHead(input)?.let(ProxyRequests::parseHead)
                if (head == null) {
                    respond(output, "400 Bad Request")
                    return
                }
                if (head.method.equals("CONNECT", ignoreCase = true)) {
                    val target = ProxyRequests.connectTarget(head.target)
                        ?: return respond(output, "400 Bad Request")
                    if (debug) Log.d(TAG, "CONNECT ${target.host}:${target.port}")
                    val site = open(target.host, target.port, output) ?: return
                    site.use {
                        output.write("HTTP/1.1 200 Connection established\r\n\r\n".toByteArray())
                        output.flush()
                        tunnel(client, input, site)
                    }
                } else {
                    val forward = ProxyRequests.forwardTarget(head.target)
                        ?: return respond(output, "400 Bad Request")
                    if (debug) Log.d(TAG, "${head.method} http://${forward.host}:${forward.port}")
                    val site = open(forward.host, forward.port, output) ?: return
                    site.use {
                        site.getOutputStream().apply {
                            write(ProxyRequests.rewrite(head, forward).toByteArray(Charsets.ISO_8859_1))
                            flush()
                        }
                        tunnel(client, input, site)
                    }
                }
            } catch (e: IOException) {
                if (debug) Log.d(TAG, "Connection ended: ${e.javaClass.simpleName}")
            }
        }
    }

    /** Connects to the site, or answers the browser with an error and returns null. */
    private fun open(host: String, port: Int, output: OutputStream): Socket? {
        val addresses = try {
            resolver.lookup(host)
        } catch (e: Exception) {
            // UnknownHostException, or the DoH server couldn't be reached. No fallback to the
            // phone's DNS: that would quietly defeat the setting.
            Log.w(TAG, "DoH lookup failed: ${e.javaClass.simpleName}")
            respond(output, "502 Bad Gateway")
            return null
        }
        var timedOut = false
        for (address in addresses) {
            val socket = Socket()
            try {
                socket.connect(InetSocketAddress(address, port), CONNECT_TIMEOUT_MS)
                return socket
            } catch (e: IOException) {
                if (e is SocketTimeoutException) timedOut = true
                socket.close()
            }
        }
        respond(output, if (timedOut) "504 Gateway Timeout" else "502 Bad Gateway")
        return null
    }

    /** Copies bytes both ways until either side is done. */
    private fun tunnel(client: Socket, clientInput: InputStream, site: Socket) {
        client.soTimeout = 0
        val upload = pool.submit { copy(clientInput, site) }
        copy(site.getInputStream(), client)
        upload.cancel(true)
    }

    private fun copy(from: InputStream, to: Socket) {
        val buffer = ByteArray(BUFFER)
        try {
            val out = to.getOutputStream()
            while (true) {
                val read = from.read(buffer)
                if (read < 0) break
                out.write(buffer, 0, read)
                out.flush()
            }
            to.shutdownOutput()
        } catch (_: IOException) {
            try {
                to.close()
            } catch (_: IOException) {
            }
        }
    }

    /** Reads up to the blank line after the headers, leaving any body in [input]. */
    private fun readHead(input: InputStream): String? {
        val bytes = ByteArrayOutputStream()
        var matched = 0
        val end = byteArrayOf('\r'.code.toByte(), '\n'.code.toByte(), '\r'.code.toByte(), '\n'.code.toByte())
        while (matched < end.size) {
            val b = input.read()
            if (b < 0 || bytes.size() >= MAX_HEAD) return null
            bytes.write(b)
            matched = if (b.toByte() == end[matched]) matched + 1 else if (b == '\r'.code) 1 else 0
        }
        return bytes.toString(Charsets.ISO_8859_1.name())
    }

    private fun respond(output: OutputStream, status: String) {
        try {
            output.write("HTTP/1.1 $status\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            output.flush()
        } catch (_: IOException) {
        }
    }
}
