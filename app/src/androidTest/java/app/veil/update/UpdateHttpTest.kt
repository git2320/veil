package app.veil.update

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest

/** Uses real request/redirect/range/hash code with an in-memory connection boundary. */
class UpdateHttpTest {
    private val data = ByteArray(128*1024) { (it % 251).toByte() }.apply {
        this[0] = 0x50; this[1] = 0x4b; this[2] = 3; this[3] = 4
    }
    private val release get() = UpdateRelease(99,"1.0.99","https://github.com/xurdinge/veil/releases/download/v1.0.99/veil.apk",
        MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) },data.size.toLong(),26)
    private class Connection(uri: URI,val status: Int,val bytes: ByteArray,val headers: Map<String,String> = emptyMap()) : HttpURLConnection(uri.toURL()) {
        var closed = false
        override fun connect() {}
        override fun disconnect() { closed = true }
        override fun usingProxy() = false
        override fun getResponseCode() = status
        override fun getContentLengthLong() = bytes.size.toLong()
        override fun getInputStream() = ByteArrayInputStream(bytes)
        override fun getHeaderField(name: String) = headers[name]
    }
    @Test fun samplesUseRangesAndNeverSendBrowserCookiesOrAuthorization() = runBlocking<Unit> {
        lateinit var connection: Connection
        val http = UpdateHttp { uri -> Connection(uri,206,data.copyOf(65536),mapOf("Content-Range" to "bytes 0-65535/${data.size}")).also { connection = it } }
        val result = http.probe(release,UpdateMirror.DEFAULTS[1])
        assertTrue(result.bytesPerSecond > 0); assertEquals("bytes=0-65535",connection.getRequestProperty("Range"))
        assertEquals("",connection.getRequestProperty("Cookie")); assertNull(connection.getRequestProperty("Authorization")); assertTrue(connection.closed)
        val invalid = UpdateHttp { uri -> Connection(uri,200,ByteArray(data.size) { 32 }) }
        try { invalid.probe(release,UpdateMirror.DIRECT); fail("HTML must not count as a working APK source") }
        catch (_: UpdateIntegrityFailure) {}
    }
    @Test fun fullDownloadsRejectCachedPartialRangesAndCorruptBytes() = runBlocking<Unit> {
        val file = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,"http-update-fixture.apk")
        try {
            val partial = UpdateHttp { uri -> Connection(uri,206,data.copyOf(65536),mapOf("Content-Range" to "bytes 0-65535/${data.size}")) }
            try { partial.download(release,file,UpdateMirror.DIRECT) {}; fail("A cached sample is not a complete APK") }
            catch (_: UpdateIntegrityFailure) {}
            val changed = data.copyOf().apply { this[lastIndex] = 0 }
            val corrupt = UpdateHttp { uri -> Connection(uri,200,changed) }
            try { corrupt.download(release,file,UpdateMirror.DIRECT) {}; fail("A hash mismatch must fail") }
            catch (_: UpdateIntegrityFailure) {}
            val valid = UpdateHttp { uri -> Connection(uri,206,data,mapOf("Content-Range" to "bytes 0-${data.size-1}/${data.size}")) }
            valid.download(release,file,UpdateMirror.DIRECT) {}
            assertArrayEquals(data,file.readBytes())
        } finally { file.delete() }
    }
    @Test fun redirectsStayOnTheSelectedProxyAndCannotEscapeToUnrelatedHosts() = runBlocking<Unit> {
        val mirror = UpdateMirror.DEFAULTS[1]; val calls = mutableListOf<URI>()
        val http = UpdateHttp { uri ->
            calls += uri
            if (calls.size == 1) Connection(uri,302,byteArrayOf(),mapOf("Location" to "https://release-assets.githubusercontent.com/fixture?signature=public-fixture"))
            else Connection(uri,200,"{}".toByteArray())
        }
        assertEquals("{}",http.text(release.url,mirror)); assertEquals(2,calls.size)
        assertTrue(calls.all { it.host == mirror.host })
        var opened = 0
        val unsafe = UpdateHttp { uri -> opened++; Connection(uri,302,byteArrayOf(),mapOf("Location" to "https://unrelated.test/file")) }
        try { unsafe.text(release.url,mirror); fail("An unrelated redirect must be rejected") }
        catch (_: IllegalArgumentException) {}
        assertEquals(1,opened)
    }
}
