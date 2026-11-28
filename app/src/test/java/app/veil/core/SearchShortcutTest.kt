package app.veil.core

import org.junit.Assert.*
import org.junit.Test

class SearchShortcutTest {
    private val engines = listOf(SearchEngine("g","Google","https://example.test/?q=%s"),SearchEngine("b","Bing","https://other.test/?q=%s"))
    private val aliases = mapOf("g" to "gg","b" to "b")
    @Test fun aShortcutRequiresAWholePrefixAndASeparator() {
        assertNull(Search.shortcut("gg",engines,aliases))
        assertNull(Search.shortcut("gg.example",engines,aliases))
        assertNull(Search.shortcut("hello gg world",engines,aliases))
        assertNull(Search.shortcut("unknown query",engines,aliases))
        assertEquals("Google",Search.shortcut("GG query",engines,aliases)?.engine?.name)
        assertEquals("GG  ",Search.shortcut("GG  query",engines,aliases)?.prefix)
    }
    @Test fun thePrefixIsRemovedAndUrlsRemainSearchTermsAfterAShortcut() {
        assertEquals("example.com",Search.shortcut("b  example.com",engines,aliases)?.query)
        assertEquals("https://other.test/?q=example.com",Search.shortcut("b example.com",engines,aliases)?.let { it.engine.urlFor(it.query) })
        assertEquals("你好 world",Search.shortcut("gg 你好 world",engines,aliases)?.query)
        assertEquals("",Search.shortcut("gg ",engines,aliases)?.query)
    }
    @Test fun disabledShortcutsAndNormalAddressResolutionStayDistinct() {
        assertNull(Search.shortcut("gg query",engines,mapOf("g" to "")))
        assertEquals("https://example.com",Search.resolve("example.com",engines[0]))
        assertEquals("https://example.test/?q=some+words",Search.resolve("some words",engines[0]))
    }
}
