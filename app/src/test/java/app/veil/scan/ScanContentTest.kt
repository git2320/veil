package app.veil.scan

import org.junit.Assert.*
import org.junit.Test

class ScanContentTest {
    @Test fun webLinksShowTheActualHost() {
        val result = ScanContent.parse("HTTPS://user@example.com:8443/a?q=一#two")
        assertEquals("example.com", result.domain)
        assertEquals("https://user@example.com:8443/a?q=一#two", result.url)
        assertFalse(result.searchable)
    }

    @Test fun hostEqualToSchemeDoesNotCorruptTheUrl() {
        assertEquals("http://http/path", ScanContent.parse("http://http/path").url)
    }

    @Test fun unicodeDomainsAreConvertedToPunycodeAndFlagged() {
        val result = ScanContent.parse("https://例子.测试/页面")
        assertEquals("xn--fsqu00a.xn--0zwm56d", result.domain)
        assertEquals("https://xn--fsqu00a.xn--0zwm56d/页面", result.url)
        assertTrue(result.suspiciousDomain)
        assertEquals("https://例子.测试/页面", result.text)
    }

    @Test fun alreadyEncodedInternationalDomainsAreAlsoFlagged() {
        assertTrue(ScanContent.parse("https://xn--pple-43d.com").suspiciousDomain)
        assertFalse(ScanContent.parse("https://example.com/例子").suspiciousDomain)
    }

    @Test fun userInfoCannotHideTheDestinationDomain() {
        assertEquals("evil.example", ScanContent.parse("https://trusted.example@evil.example/").domain)
    }

    @Test fun ipv6AndPortsStayIntact() {
        val result = ScanContent.parse("http://[::1]:8080/a")
        assertEquals("[::1]", result.domain)
        assertEquals("http://[::1]:8080/a", result.url)
    }

    @Test fun activeAndLocalSchemesAreCopyOnly() {
        listOf("javascript:alert(1)", " intent://x#Intent;end ", "DATA:text/html,test", "file:///sdcard/a").forEach {
            val result = ScanContent.parse(it)
            assertNull(result.url)
            assertFalse(result.searchable)
            assertEquals(it, result.text)
        }
    }

    @Test fun nonWebPayloadsRemainLiteralSearchQueries() {
        listOf("WIFI:T:WPA;S:test;P:password;;", "tel:+12345", "mailto:a@example.com", "example.com", "hello\nworld").forEach {
            val result = ScanContent.parse(it)
            assertNull(result.url)
            assertTrue(result.searchable)
            assertEquals(it, result.text)
        }
    }

    @Test fun malformedOrAmbiguousUrlsCannotBeOpened() {
        listOf("https:example.com", "https:///example.com", "https://", "https://example.com:99999/",
            "https://example.com:bad/", "https://example.com\\@evil.com/", "https://exa\nmple.com/",
            "https://%65xample.com/", "https://[invalid]/").forEach {
            assertNull(it, ScanContent.parse(it).url)
        }
    }
}
