package app.veil.download

import app.veil.TestLanguage
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.veil.AppState
import app.veil.MainActivity
import app.veil.VeilApp
import app.veil.browser.*
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ResourceCompatibilityTest {
    private val instrument = InstrumentationRegistry.getInstrumentation()
    private lateinit var app: AppState
    private lateinit var activity: MainActivity
    private lateinit var server: FixtureServer
    @Before fun setup() = runBlocking<Unit> {
        server = FixtureServer(instrument.context.assets)
        activity = TestLanguage.startActivity(instrument,Intent(instrument.targetContext,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        app = (activity.application as VeilApp).state
    }
    @After fun cleanup() { server.close(); instrument.runOnMainSync { activity.finish() } }
    private fun resource(path: String,mime: String = "video/mp4") = Resource("${server.base}/$path",mime,-1,ResourceKind.VIDEO,
        mapOf("Cookie" to "fixture=source"),"${server.base}/page","fixture",false)
    @Test fun expiredProgressiveUrlRetriesTheCurrentTabSignatureOnce() = runBlocking<Unit> {
        val path = "bytes/100000/movie.mp4"; server.status("/$path?token=old",403)
        val old = resource("$path?token=old")
        ResourceSession(app.downloads.fetcher,old) { old.copy(url="${server.base}/$path?token=new") }.use { session ->
            withContext(Dispatchers.IO) { session.response().use { assertEquals(200,it.status) } }
        }
        assertEquals(1,server.requests.count { it.path.endsWith("token=old") })
        assertEquals(1,server.requests.count { it.path.endsWith("token=new") })
    }
    @Test fun hlsRefreshesASignedSegmentFromTheCurrentPlaylist() = runBlocking<Unit> {
        server.add("fresh.m3u8","#EXTM3U\n#EXT-X-TARGETDURATION:1\n#EXTINF:1,\nts/segment000.ts?token=new\n#EXT-X-ENDLIST\n".toByteArray())
        server.status("/ts/segment000.ts?token=old",403)
        val root = resource("fresh.m3u8","application/vnd.apple.mpegurl")
        ResourceSession(app.downloads.fetcher,root) { root }.use { session ->
            withContext(Dispatchers.IO) { session.response("${server.base}/ts/segment000.ts?token=old").use { assertEquals(200,it.status) } }
        }
        assertEquals(1,server.requests.count { it.path.endsWith("token=new") })
    }
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    @Test fun aNonRangeServerFailsLargeUnbufferedSeeksWithoutReadingTheWholeFile() = runBlocking<Unit> {
        val path = "bytes/10000000/no-range.mp4"; server.ignoreRanges.add(path)
        ResourceSession(app.downloads.fetcher,resource(path)).use { session ->
            withContext(Dispatchers.IO) {
                val source = session.factory().createDataSource()
                try {
                    source.open(androidx.media3.datasource.DataSpec.Builder().setUri("${server.base}/$path").setPosition(4L*1024*1024).build())
                    fail("Expected an explicit unsupported-range failure")
                } catch (e: DownloadFailure) { assertTrue(e.message.orEmpty().contains("不支持远程跳转")); assertTrue(session.rangeUnsupported) }
                finally { source.close() }
            }
        }
    }
    @Test fun capturedCrossOriginCookiesAreScopedToThatExactOrigin() = runBlocking<Unit> {
        val second = FixtureServer(instrument.context.assets)
        try {
            val root = resource("video.m3u8").copy(originHeaders = mapOf(second.base to mapOf("Cookie" to "fixture=source; audio=allowed")))
            val own = MediaPlanner.scopedHeaders(root,"${second.base}/ts/segment000.ts")
            assertEquals("fixture=source; audio=allowed",own["Cookie"])
            assertFalse(MediaPlanner.scopedHeaders(root,"http://unrelated.test/media").keys.any { it.equals("cookie",true) })
            withContext(Dispatchers.IO) { app.downloads.fetcher.get("cross-origin","${second.base}/ts/segment000.ts",own).use { assertEquals(200,it.status) } }
        } finally { app.downloads.fetcher.cancel("cross-origin"); second.close() }
    }
}
