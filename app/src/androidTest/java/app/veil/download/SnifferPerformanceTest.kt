package app.veil.download

import app.veil.TestLanguage
import android.content.Intent
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.veil.MainActivity
import app.veil.VeilApp
import app.veil.core.Engine
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.WebExtensionController
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Opt-in local comparison; disabling the helper also removes its pre-existing observers. */
@RunWith(AndroidJUnit4::class)
class SnifferPerformanceTest {
    @Test fun compareLocalPageLoadsAndVideoFrames() = runBlocking {
        if (InstrumentationRegistry.getArguments().getString("performance") != "true") return@runBlocking
        val instrument = InstrumentationRegistry.getInstrumentation()
        val activity = TestLanguage.startActivity(instrument,Intent(instrument.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val app = (activity.application as VeilApp).state
        val previous = app.prefs.autoClear
        withContext(Dispatchers.Main) { app.prefs.autoClear = true }
        withTimeout(30_000) { while (Engine.helper == null) delay(100) }
        var extension = Engine.helper!!
        suspend fun enabled(value: Boolean) = withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { continuation ->
                val controller = Engine.runtime.webExtensionController
                val result = if (value) controller.enable(extension, WebExtensionController.EnableSource.APP)
                    else controller.disable(extension, WebExtensionController.EnableSource.APP)
                result.accept({ next -> extension = next!!; continuation.resume(Unit) }, { continuation.resumeWithException(it!!) })
            }
        }
        val image = instrument.context.assets.open("scan/single.png").use { it.readBytes() }.copyOf(100 * 1024)
        val media = java.io.ByteArrayOutputStream().apply {
            write(instrument.context.assets.open("download/fmp4/init.mp4").use { it.readBytes() })
            (0..3).forEach { write(instrument.context.assets.open("download/fmp4/index$it.m4s").use { it.readBytes() }) }
        }.toByteArray()
        val server = ServerSocket(0)
        val pool = Executors.newCachedThreadPool()
        val results = LinkedBlockingQueue<String>()
        val address = "http://127.0.0.1:${server.localPort}"
        val acceptor = thread(isDaemon = true) {
            while (!server.isClosed) try {
                val socket = server.accept()
                pool.execute {
                    socket.use { s ->
                        runCatching {
                            val reader = s.getInputStream().bufferedReader()
                            val path = reader.readLine()?.split(' ')?.getOrNull(1).orEmpty()
                            while (!reader.readLine().isNullOrEmpty()) { }
                            val (mime, bytes) = when {
                                path.startsWith("/metric/") -> { results.offer(path.substringAfter("/metric/")); "text/plain" to byteArrayOf() }
                                path.startsWith("/image/") -> "image/png" to image
                                path.startsWith("/video.mp4") -> "video/mp4" to media
                                else -> {
                                    val token = path.substringAfter('?')
                                    "text/html" to ("<!doctype html><meta name='viewport' content='width=device-width'><title>Benchmark</title>" +
                                        (0 until 24).joinToString("") { "<img width='64' height='64' src='/image/$it.png?$token'>" } +
                                        "<video muted autoplay playsinline width='160' src='/video.mp4?$token'></video>" +
                                        "<script>onload=()=>{fetch('/metric/load/'+performance.now());" +
                                        "let v=document.querySelector('video');v.onended=()=>{let q=v.getVideoPlaybackQuality();" +
                                        "fetch('/metric/video/'+q.droppedVideoFrames+'/'+q.totalVideoFrames)};v.play().catch(()=>{})}</script>").toByteArray()
                                }
                            }
                            s.getOutputStream().apply {
                                write("HTTP/1.1 200 OK\r\nContent-Type: $mime\r\nContent-Length: ${bytes.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n".toByteArray())
                                write(bytes); flush()
                            }
                        }
                    }
                }
            } catch (_: Exception) { if (server.isClosed) break }
        }
        suspend fun metric(prefix: String): String = withContext(Dispatchers.IO) {
            withTimeout(20_000) { while (true) {
                val result = results.poll(1, TimeUnit.SECONDS)
                if (result?.startsWith(prefix) == true) return@withTimeout result.removePrefix(prefix)
                ensureActive()
            }; error("unreachable") }
        }
        try {
            val samples = mutableMapOf(false to mutableListOf<Double>(), true to mutableListOf())
            val frames = mutableMapOf<Boolean, String>()
            var serial = 0
            val tab = withContext(Dispatchers.Main) { app.browser.newTab() }
            for (on in listOf(false, true, true, false, false, true)) {
                enabled(on); delay(500)
                repeat(12) { i ->
                    results.clear()
                    withContext(Dispatchers.Main) { tab.session.loadUri("$address/page?${serial++}") }
                    val time = metric("load/").toDouble()
                    if (i >= 2) samples.getValue(on).add(time)
                }
                if (on) withTimeout(10_000) { while (withContext(Dispatchers.Main) { tab.sniffer.resources.size < 24 }) delay(50) }
                frames[on] = metric("video/")
            }
            fun median(values: List<Double>) = values.sorted().let { (it[it.size / 2 - 1] + it[it.size / 2]) / 2 }
            val baseline = median(samples.getValue(false))
            val observed = median(samples.getValue(true))
            val report = JSONObject().put("baselineMs", baseline).put("observedMs", observed)
                .put("differencePercent", (observed / baseline - 1) * 100).put("samplesPerMode", 30)
                .put("baselineDroppedTotal", frames[false]).put("observedDroppedTotal", frames[true])
                .put("scope", "Local page: 24 images and fragmented MP4; helper enabled versus disabled; emulator")
            Log.i("VeilBenchmark", report.toString())
            File(activity.getExternalFilesDir(null), "sniffer-benchmark.json").writeText(report.toString(2))
            assertEquals(30, samples.getValue(true).size)
            assertTrue("No decoded video frames: $frames", frames.values.all { it.substringAfter('/').toInt() > 0 })
        } finally {
            enabled(true)
            withContext(Dispatchers.Main) { app.browser.closeAll(); app.prefs.autoClear = previous; activity.finish() }
            server.close(); pool.shutdownNow(); acceptor.join(1000)
        }
    }
}
