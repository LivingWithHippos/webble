package com.github.livingwithhippos.webble

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * DNS over HTTPS servers for page lookups. [OFF] uses the phone's DNS; [CUSTOM] uses the URL in
 * [DnsPrefs.customUrl].
 */
enum class DnsProvider(val key: String, val label: String, val url: String?) {
    OFF("off", "Off", null),
    CLOUDFLARE("cloudflare", "Cloudflare", "https://cloudflare-dns.com/dns-query"),
    QUAD9("quad9", "Quad9", "https://dns.quad9.net/dns-query"),
    GOOGLE("google", "Google", "https://dns.google/dns-query"),
    MULLVAD("mullvad", "Mullvad", "https://dns.mullvad.net/dns-query"),
    ADGUARD("adguard", "AdGuard", "https://dns.adguard-dns.com/dns-query"),
    CUSTOM("custom", "Custom", null);

    companion object {
        fun fromKey(key: String?): DnsProvider = entries.firstOrNull { it.key == key } ?: OFF
    }
}

object DohUrls {
    /** An https URL with a host and no spaces, like https://dns.example.org/dns-query. */
    fun isValid(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.any { it.isWhitespace() }) return false
        return trimmed.toHttpUrlOrNull()?.isHttps == true
    }
}

/** The chosen DNS over HTTPS server, stored in the app's SharedPreferences. */
class DnsPrefs private constructor(context: Context) {

    companion object {
        private const val KEY = "dns_provider"
        private const val KEY_CUSTOM = "dns_custom_url"

        @Volatile
        private var instance: DnsPrefs? = null

        fun get(context: Context): DnsPrefs = instance ?: synchronized(this) {
            instance ?: DnsPrefs(context.applicationContext).also { instance = it }
        }
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _provider = MutableStateFlow(readProvider())
    val provider: StateFlow<DnsProvider> = _provider.asStateFlow()

    private val _customUrl = MutableStateFlow(readCustom())

    /** The user's own DoH server. Kept when switching to a preset or Off. */
    val customUrl: StateFlow<String> = _customUrl.asStateFlow()

    /** The DoH URL in use, or null for the phone's DNS. Updates as the settings change. */
    private val _activeUrl = MutableStateFlow(computeActive())
    val activeUrl: StateFlow<String?> = _activeUrl.asStateFlow()

    // Kept in a field: SharedPreferences only holds a weak reference to listeners.
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key == KEY) _provider.value = readProvider()
        if (key == null || key == KEY_CUSTOM) _customUrl.value = readCustom()
        _activeUrl.value = computeActive()
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    private fun readProvider() = DnsProvider.fromKey(prefs.getString(KEY, null))

    private fun readCustom() = prefs.getString(KEY_CUSTOM, null).orEmpty()

    /** A custom provider without a valid URL counts as off: there's nothing to send lookups to. */
    private fun computeActive(): String? {
        val provider = readProvider()
        if (provider != DnsProvider.CUSTOM) return provider.url
        return readCustom().takeIf { DohUrls.isValid(it) }
    }

    fun setProvider(provider: DnsProvider) {
        prefs.edit { putString(KEY, provider.key) }
    }

    fun setCustomUrl(url: String) {
        prefs.edit { putString(KEY_CUSTOM, url.trim()) }
    }
}
