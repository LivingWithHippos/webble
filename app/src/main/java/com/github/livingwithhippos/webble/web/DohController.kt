package com.github.livingwithhippos.webble.web

import android.content.Context
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.github.livingwithhippos.webble.DnsPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.Executor

/**
 * Points every WebView of the app at [DohProxy] while DNS over HTTPS is on, and back at the
 * phone's network when it's off. Main thread only.
 */
object DohController {

    private const val TAG = "DohController"

    private var initialized = false
    private lateinit var executor: Executor

    @Volatile
    private var proxy: DohProxy? = null

    /** True once WebView uses the current setting: before that, pages must wait. */
    @Volatile
    private var ready = true
    private val pending = mutableListOf<() -> Unit>()

    fun isSupported(): Boolean = WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)

    fun init(context: Context) {
        if (initialized) return
        initialized = true
        executor = ContextCompat.getMainExecutor(context)
        val prefs = DnsPrefs.get(context)
        // Applied right away, so a page loaded straight after waits for it.
        apply(prefs.activeUrl.value)
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).launch {
            prefs.activeUrl.collect { apply(it) }
        }
    }

    /**
     * Runs [block] once WebView uses the current DNS setting. Call it before a page's first load,
     * so it doesn't start with the phone's DNS while the proxy is still being set up.
     */
    fun whenReady(context: Context, block: () -> Unit) {
        init(context)
        if (ready) block() else pending += block
    }

    /** The port of the running proxy, for other lookups that should use DoH too (favicons). */
    fun proxyPort(): Int? = proxy?.port?.takeIf { ready }

    private fun apply(url: String?) {
        if (!isSupported()) return
        val current = proxy
        if (url == current?.resolverUrl) return

        if (url == null) {
            proxy = null
            ProxyController.getInstance().clearProxyOverride(executor) {
                current?.stop()
            }
            markReady()
            return
        }

        val next = try {
            DohProxy(DohResolver(url))
        } catch (e: Exception) {
            // The URL passed validation but OkHttp rejected it, or no local port was free.
            Log.w(TAG, "Couldn't start the DoH proxy: ${e.javaClass.simpleName}")
            return
        }
        proxy = next
        ready = false
        val config = ProxyConfig.Builder()
            .addProxyRule("${DohProxy.LOOPBACK_HOST}:${next.port}")
            .build()
        ProxyController.getInstance().setProxyOverride(config, executor) {
            current?.stop()
            // A newer setting may have replaced this one while it was being applied.
            if (proxy === next) markReady()
        }
    }

    private fun markReady() {
        ready = true
        val blocks = pending.toList()
        pending.clear()
        blocks.forEach { it() }
    }
}
