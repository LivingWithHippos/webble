package com.github.livingwithhippos.webble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AddressInputTest {

    private fun resolve(input: String) = AddressInput.resolve(input, SearchEngine.DUCKDUCKGO)

    private fun assertAddress(input: String, expected: String) {
        assertEquals(AddressInput.Result(expected, isSearch = false), resolve(input))
    }

    private fun assertSearch(input: String, expected: String) {
        assertEquals(AddressInput.Result(expected, isSearch = true), resolve(input))
    }

    @Test
    fun blankIsNothing() {
        assertNull(resolve(""))
        assertNull(resolve("   "))
    }

    @Test
    fun addressesWithScheme() {
        assertAddress("https://x.org/a?b=1", "https://x.org/a?b=1")
        assertAddress("  HTTP://Example.com  ", "HTTP://Example.com")
    }

    @Test
    fun bareAddressesGetHttps() {
        assertAddress("example.com", "https://example.com")
        assertAddress("en.wikipedia.org/wiki/Bubble", "https://en.wikipedia.org/wiki/Bubble")
        assertAddress("localhost:8080", "https://localhost:8080")
        assertAddress("192.168.1.1", "https://192.168.1.1")
        assertAddress("my-site.dev:3000/path#top", "https://my-site.dev:3000/path#top")
    }

    @Test
    fun everythingElseIsSearched() {
        assertSearch("android bubbles api", "https://duckduckgo.com/?q=android+bubbles+api")
        assertSearch("hello", "https://duckduckgo.com/?q=hello")
        assertSearch("c++ & kotlin?", "https://duckduckgo.com/?q=c%2B%2B+%26+kotlin%3F")
        assertSearch("example.com is down", "https://duckduckgo.com/?q=example.com+is+down")
        assertSearch("ftp://files.example.com", "https://duckduckgo.com/?q=ftp%3A%2F%2Ffiles.example.com")
    }

    @Test
    fun otherEngines() {
        assertEquals(
            "https://www.startpage.com/do/search?q=kotlin+flows",
            SearchEngine.STARTPAGE.searchUrl("kotlin flows"),
        )
        assertEquals(SearchEngine.DUCKDUCKGO, SearchEngine.fromKey("nope"))
        assertEquals(SearchEngine.BRAVE, SearchEngine.fromKey("brave"))
    }
}
