package com.github.livingwithhippos.webble

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.URLEncoder

/** Search engines for text typed in the address bar that isn't an address. */
enum class SearchEngine(val key: String, val label: String, private val template: String) {
    DUCKDUCKGO("duckduckgo", "DuckDuckGo", "https://duckduckgo.com/?q=%s"),
    STARTPAGE("startpage", "Startpage", "https://www.startpage.com/do/search?q=%s"),
    BRAVE("brave", "Brave Search", "https://search.brave.com/search?q=%s"),
    GOOGLE("google", "Google", "https://www.google.com/search?q=%s"),
    BING("bing", "Bing", "https://www.bing.com/search?q=%s");

    fun searchUrl(query: String): String =
        // The Charset overload needs API 33; minSdk is 30.
        template.replace("%s", URLEncoder.encode(query.trim(), "UTF-8"))

    companion object {
        val DEFAULT = DUCKDUCKGO

        fun fromKey(key: String?): SearchEngine = entries.firstOrNull { it.key == key } ?: DEFAULT
    }
}

/**
 * What the address bar should load for [input]: the address itself (https:// added when there's
 * no scheme), or a search with [engine]. Null for blank input. Plain Kotlin, so it's unit-tested.
 */
object AddressInput {

    private val SCHEME = Regex("^(?i)https?://\\S+$")

    /** host[:port][/path...]: a domain with a TLD, an IPv4 address or localhost. */
    private val BARE_ADDRESS = Regex(
        "^(?i)(" +
            "([a-z0-9]([a-z0-9-]*[a-z0-9])?\\.)+[a-z]{2,}" +
            "|(\\d{1,3}\\.){3}\\d{1,3}" +
            "|localhost" +
            ")(:\\d{1,5})?([/?#]\\S*)?$",
    )

    fun resolve(input: String, engine: SearchEngine): Result? {
        val text = input.trim()
        return when {
            text.isEmpty() -> null
            SCHEME.matches(text) -> Result(text, isSearch = false)
            BARE_ADDRESS.matches(text) -> Result("https://$text", isSearch = false)
            else -> Result(engine.searchUrl(text), isSearch = true)
        }
    }

    data class Result(val url: String, val isSearch: Boolean)
}

/** The chosen search engine, stored in the app's SharedPreferences. */
class SearchPrefs private constructor(context: Context) {

    companion object {
        private const val KEY = "search_engine"

        @Volatile
        private var instance: SearchPrefs? = null

        fun get(context: Context): SearchPrefs = instance ?: synchronized(this) {
            instance ?: SearchPrefs(context.applicationContext).also { instance = it }
        }
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _engine = MutableStateFlow(read())
    val engine: StateFlow<SearchEngine> = _engine.asStateFlow()

    // Kept in a field: SharedPreferences only holds a weak reference to listeners.
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key == KEY) _engine.value = read()
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    private fun read() = SearchEngine.fromKey(prefs.getString(KEY, null))

    fun setEngine(engine: SearchEngine) {
        prefs.edit { putString(KEY, engine.key) }
    }
}
