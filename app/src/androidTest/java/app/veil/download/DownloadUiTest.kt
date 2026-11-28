package app.veil.download

import app.veil.TestLanguage
import android.content.Intent
import android.graphics.Bitmap
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.veil.MainActivity
import app.veil.VeilApp
import app.veil.browser.Resource
import app.veil.browser.ResourceKind
import kotlinx.coroutines.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Explicit opt-in captures of fixture data for light/dark and device-size inspection. */
@RunWith(AndroidJUnit4::class)
class DownloadUiTest {
    @Test fun captureDownloadSurfaces() = runBlocking {
        if (InstrumentationRegistry.getArguments().getString("capture_ui") != "true") return@runBlocking
        val instrument = InstrumentationRegistry.getInstrumentation()
        val activity = TestLanguage.startActivity(instrument,Intent(instrument.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val app = (activity.application as VeilApp).state
        val server = FixtureServer(instrument.context.assets)
        val previous = listOf(app.prefs.theme, if (app.prefs.noScreenshots) 1 else 0, if (app.prefs.autoClear) 1 else 0)
        val destination = File(activity.getExternalFilesDir(null), "validation").apply { mkdirs() }
        val automation = instrument.uiAutomation
        automation.serviceInfo = automation.serviceInfo.apply { flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        suspend fun settle() { delay(700); instrument.waitForIdleSync() }
        suspend fun capture(name: String) {
            if (name.endsWith("sniff")) delay(1500)
            settle()
            val image = instrument.uiAutomation.takeScreenshot() ?: error("screenshot")
            File(destination, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            image.recycle()
        }
        fun find(node: AccessibilityNodeInfo?, description: String): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.contentDescription?.toString() == description) return node
            for (i in 0 until node.childCount) find(node.getChild(i), description)?.let { return it }
            return null
        }
        try {
            withContext(Dispatchers.Main) {
                app.downloads.wipe(); app.prefs.autoClear = true; app.prefs.noScreenshots = false
                app.settingsOpen = false; app.vaultOpen = false; app.closeScan()
            }
            fun source(path: String, kind: ResourceKind, mime: String) = Resource("${server.base}/$path", mime, -1, kind,
                mapOf("Cookie" to "fixture=source"), "${server.base}/page", "示例视频", false)
            val video = source("separate/master.m3u8", ResourceKind.VIDEO, "application/vnd.apple.mpegurl")
            val qr = instrument.context.assets.open("scan/single.png").use { it.readBytes() }
            server.add("cover.png", qr)
            val image = source("cover.png", ResourceKind.IMAGE, "image/png")
            val tab = withContext(Dispatchers.Main) { app.browser.newTab("${server.base}/page") }
            val completed = withContext(Dispatchers.Main) { app.downloads.enqueue(video) }
            withTimeout(30_000) { while (completed.state != DownloadState.COMPLETE) delay(50) }
            val cover = withContext(Dispatchers.Main) { app.downloads.enqueue(image) }
            withTimeout(30_000) { while (cover.state != DownloadState.COMPLETE) delay(50) }
            server.throttle = true; server.throttleMs = 20
            val unfinished = withContext(Dispatchers.Main) { app.downloads.enqueue(source("bytes/67108864/example.bin", ResourceKind.OTHER, "application/octet-stream")) }
            withTimeout(30_000) { while (unfinished.received < CryptoFile.EXTENT) delay(50) }
            withContext(Dispatchers.Main) { app.downloads.pause(unfinished) }
            withTimeout(20_000) { while (withContext(Dispatchers.Main) { tab.loading || tab.covering }) delay(50) }
            delay(700)
            withContext(Dispatchers.Main) {
                app.downloads.notice = null
            }
            val resources = listOf(video, image, source("dash/index.mpd", ResourceKind.VIDEO, "application/dash+xml"))
            for ((theme, name) in listOf(1 to "light", 2 to "dark")) {
                withContext(Dispatchers.Main) {
                    tab.sniffer.resources.clear(); tab.sniffer.resources.addAll(resources)
                    app.prefs.theme = theme; app.menuOpen = true
                }
                capture("$name-menu-1")
                val node = (automation.windows.mapNotNull { it.root } + listOfNotNull(automation.rootInActiveWindow))
                    .firstNotNullOfOrNull { find(it, "第 2 页，共 2 页") }
                if (node?.performAction(AccessibilityNodeInfo.ACTION_CLICK) != true) {
                    val metrics = activity.resources.displayMetrics
                    val bottom = withContext(Dispatchers.Main) { activity.window.decorView.rootWindowInsets.systemWindowInsetBottom }
                    val y = metrics.heightPixels - bottom - 250 * metrics.density
                    val now = android.os.SystemClock.uptimeMillis()
                    for (step in 0..16) {
                        val action = when (step) { 0 -> android.view.MotionEvent.ACTION_DOWN; 16 -> android.view.MotionEvent.ACTION_UP; else -> android.view.MotionEvent.ACTION_MOVE }
                        val x = metrics.widthPixels * (0.75f - 0.5f * step / 16)
                        android.view.MotionEvent.obtain(now, now + step * 16L, action, x, y, 0).also {
                            automation.injectInputEvent(it, true); it.recycle()
                        }
                    }
                }
                capture("$name-menu-2")
                withContext(Dispatchers.Main) {
                    tab.sniffer.resources.clear(); tab.sniffer.resources.addAll(resources)
                    app.menuOpen = false; app.openSniffer()
                }
                capture("$name-sniff")
                withContext(Dispatchers.Main) { app.sniffOpen = false; app.openDownloads() }
                capture("$name-downloads")
                withContext(Dispatchers.Main) { app.downloadSettingsOpen = true }
                capture("$name-download-settings")
                withContext(Dispatchers.Main) { app.downloadSettingsOpen = false }
                withContext(Dispatchers.Main) { app.downloadsOpen = false }
            }
            server.throttle = false
            withContext(Dispatchers.Main) { app.downloads.resume(unfinished); app.downloadsOpen = true }
            withTimeout(30_000) { while (unfinished.state != DownloadState.COMPLETE) delay(50) }
            val tree = android.provider.DocumentsContract.buildTreeDocumentUri("app.veil.test.documents", "root")
            val parent = android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, "root")
            val uri = android.provider.DocumentsContract.createDocument(activity.contentResolver, parent, "application/octet-stream", "progress.bin")!!
            val job = withContext(Dispatchers.Main) { app.scope.launch {
                app.downloads.exports.export(unfinished, uri.buildUpon().appendQueryParameter("slow", "1").build())
            } }
            try {
                withTimeout(5000) { while (withContext(Dispatchers.Main) { app.downloads.exports.progress == null }) delay(10) }
                capture("export-progress")
                check(job.isActive)
                withTimeout(30_000) { job.join() }
            } finally { job.cancelAndJoin(); android.provider.DocumentsContract.deleteDocument(activity.contentResolver, uri) }
        } finally {
            withContext(Dispatchers.Main) {
                app.menuOpen = false; app.sniffOpen = false; app.downloadsOpen = false; app.downloadSettingsOpen = false
                app.downloads.wipe(); app.browser.closeAll()
                app.prefs.theme = previous[0]; app.prefs.noScreenshots = previous[1] == 1; app.prefs.autoClear = previous[2] == 1
                activity.finish()
            }
            server.close()
        }
    }
}
