package app.veil.scan

import app.veil.TestLanguage
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.view.WindowManager
import android.view.inspector.WindowInspector
import androidx.annotation.RequiresApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.veil.MainActivity
import app.veil.VeilApp
import app.veil.browser.Browser
import app.veil.core.Engine
import app.veil.ui.copySensitive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.net.ServerSocket
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

@RunWith(AndroidJUnit4::class)
class SessionImagesTest {
    /** Real Gecko requests to an in-device server, with different HTTP-only cookies in each jar. */
    @Test fun imagesUseTheirSourceSessionAndFrameAndResultsRetainThePrivateContainer() = runBlocking {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val qr = instrument.context.assets.open("scan/single.png").use { it.readBytes() }.let { it.copyOf(maxOf(it.size, 53 * 1024)) }
        val requests = CopyOnWriteArrayList<Pair<String, String>>()
        val server = ServerSocket(0)
        val worker = thread(isDaemon = true) {
            while (!server.isClosed) {
                try {
                    server.accept().use { socket ->
                        socket.soTimeout = 5000
                        val input = socket.getInputStream().bufferedReader()
                        val path = input.readLine()?.split(' ')?.getOrNull(1).orEmpty()
                        val headers = mutableMapOf<String, String>()
                        while (true) {
                            val line = input.readLine() ?: break
                            if (line.isEmpty()) break
                            headers[line.substringBefore(':').lowercase()] = line.substringAfter(':').trim()
                        }
                        val cookie = headers["cookie"].orEmpty()
                        requests += path to cookie
                        var status = "200 OK"
                        var extra = ""
                        val body: ByteArray
                        val type: String
                        when {
                            path.startsWith("/video-") -> {
                                body = byteArrayOf(1, 2, 3, 4); type = "video/mp4"
                            }
                            path.startsWith("/image") -> {
                                val role = path.substringAfter("token=")
                                if (!cookie.contains("veil=$role")) status = "403 Forbidden"
                                body = if (status.startsWith("200")) qr else byteArrayOf()
                                type = "image/png"
                            }
                            else -> {
                                val html = when (path) {
                                    "/page/normal" -> {
                                        extra = "Set-Cookie: veil=normal; Path=/; HttpOnly; SameSite=Lax\r\n"
                                        "<img src='/image?token=normal'><script>fetch('/video-normal.mp4')</script>"
                                    }
                                    "/page/private" -> {
                                        extra = "Set-Cookie: veil=private; Path=/; HttpOnly; SameSite=Lax\r\n"
                                        "<iframe src='/frame'></iframe>"
                                    }
                                    "/frame" -> "<img src='/image?token=private'><script>fetch('/video-private.mp4')</script>"
                                    else -> "<p>scan result</p>"
                                }
                                body = "<!doctype html><html><body>$html</body></html>".toByteArray()
                                type = "text/html"
                            }
                        }
                        socket.getOutputStream().apply {
                            write(("HTTP/1.1 $status\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\n" +
                                "Cache-Control: no-store\r\nConnection: close\r\n$extra\r\n").toByteArray())
                            write(body)
                            flush()
                        }
                    }
                } catch (_: IOException) { if (server.isClosed) break }
            }
        }
        var activity: MainActivity? = null
        try {
            val screen = TestLanguage.startActivity(instrument,Intent(instrument.targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
            activity = screen
            val app = (screen.application as VeilApp).state
            val base = "http://127.0.0.1:${server.localPort}"
            withTimeout(30_000) { while (withContext(Dispatchers.Main) { Engine.helper == null }) delay(100) }
            val normal = withContext(Dispatchers.Main) { app.browser.newTab("$base/page/normal") }
            withTimeout(30_000) { while (requests.none { it.first == "/image?token=normal" }) delay(100) }
            val privateTab = withContext(Dispatchers.Main) { app.browser.newTab("$base/page/private", vault = true) }
            withTimeout(30_000) { while (requests.none { it.first == "/image?token=private" }) delay(100) }
            delay(500) // iframe content-script port connects after its parent has loaded.
            val normalImage = try { withContext(Dispatchers.Main) { normal.images.read("$base/image?token=normal") } }
                catch (e: Exception) { throw AssertionError("Normal image: requests=$requests", e) }
            assertArrayEquals(qr, normalImage)
            assertArrayEquals(qr, withContext(Dispatchers.Main) { privateTab.images.read("$base/image?token=private") })
            // Reading the normal tab again while the private tab is selected must keep normal cookies.
            assertArrayEquals(qr, withContext(Dispatchers.Main) { normal.images.read("$base/image?token=normal") })
            assertTrue(requests.filter { it.first == "/image?token=normal" }.all { it.second.contains("veil=normal") })
            assertTrue(requests.filter { it.first == "/image?token=private" }.all { it.second.contains("veil=private") })
            withTimeout(15_000) {
                while (withContext(Dispatchers.Main) { normal.sniffer.resources.size < 2 || privateTab.sniffer.resources.size < 2 }) delay(100)
            }
            withContext(Dispatchers.Main) {
                assertTrue(normal.sniffer.resources.all { !it.vault && !it.url.contains("private") })
                assertTrue(privateTab.sniffer.resources.all { it.vault && !it.url.contains("normal") })
                assertTrue(normal.sniffer.resources.all { r -> r.headers.entries.any { it.key.equals("cookie", true) && it.value.contains("veil=normal") } })
                assertTrue(privateTab.sniffer.resources.all { r -> r.headers.entries.any { it.key.equals("cookie", true) && it.value.contains("veil=private") } })
            }
            if (Build.VERSION.SDK_INT >= 29) {
                val previous = app.prefs.noScreenshots
                try {
                    withContext(Dispatchers.Main) {
                        app.prefs.noScreenshots = false
                        app.browser.select(normal)
                        app.startScan(normal, "$base/image?token=normal")
                    }
                    // Main Activity, scanner Dialog, and decoded-result sheet must all agree.
                    awaitScreenshotPolicy(secure = false)
                    withContext(Dispatchers.Main) { app.prefs.noScreenshots = true }
                    awaitScreenshotPolicy(secure = true)
                    withContext(Dispatchers.Main) { app.prefs.noScreenshots = false }
                    awaitScreenshotPolicy(secure = false)
                } finally {
                    withContext(Dispatchers.Main) { app.closeScan(); app.prefs.noScreenshots = previous }
                }
            }
            withContext(Dispatchers.Main) {
                app.startScan(privateTab)
                val origin = app.scan!!
                app.browser.select(normal)
                app.openScanResult(origin, "$base/result")
                assertTrue(app.browser.current!!.vault)
                assertEquals(Browser.VAULT_CONTEXT, app.browser.current!!.session.settings.contextId)
                copySensitive(screen, "private scan fixture")
                if (Build.VERSION.SDK_INT >= 33) {
                    val clipboard = screen.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    assertTrue(clipboard.primaryClipDescription!!.extras!!.getBoolean("android.content.extra.IS_SENSITIVE"))
                }
                app.browser.close(privateTab)
                app.browser.close(normal)
                assertTrue(privateTab.sniffer.resources.isEmpty())
                assertTrue(normal.sniffer.resources.isEmpty())
            }
        } finally {
            activity?.let { a -> instrument.runOnMainSync { a.finish() } }
            server.close()
            worker.join(1000)
        }
    }

    @RequiresApi(29)
    private suspend fun awaitScreenshotPolicy(secure: Boolean) = withTimeout(15_000) {
        while (true) {
            val flags = withContext(Dispatchers.Main) {
                WindowInspector.getGlobalWindowViews().filter { it.isShown }.mapNotNull {
                    (it.layoutParams as? WindowManager.LayoutParams)?.flags
                }
            }
            if (flags.size >= 3 && flags.all { (it and WindowManager.LayoutParams.FLAG_SECURE != 0) == secure }) return@withTimeout
            delay(100)
        }
    }
}
