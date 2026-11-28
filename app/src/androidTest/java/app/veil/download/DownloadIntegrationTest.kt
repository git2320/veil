package app.veil.download

import app.veil.TestLanguage
import android.content.Intent
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.veil.AppState
import app.veil.MainActivity
import app.veil.VeilApp
import app.veil.core.Engine
import app.veil.browser.Resource
import app.veil.browser.ResourceKind
import app.veil.vault.VaultCrypto
import app.veil.ui.openPdf
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class DownloadIntegrationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var activity: MainActivity
    private lateinit var app: AppState
    private lateinit var server: FixtureServer
    private var previousClear = false

    @Before fun setup() = runBlocking {
        server = FixtureServer(instrumentation.context.assets)
        activity = TestLanguage.startActivity(instrumentation,Intent(instrumentation.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        app = (activity.application as VeilApp).state
        withContext(Dispatchers.Main) {
            previousClear = app.prefs.autoClear; app.prefs.autoClear = true
            app.downloads.wipe()
        }
        withTimeout(30_000) { while (withContext(Dispatchers.Main) { app.downloads.loading }) delay(50) }
    }
    @After fun cleanup() = runBlocking {
        withContext(Dispatchers.Main) {
            app.previewTask = null; app.downloadsOpen = false
            app.downloads.wipe(); app.prefs.autoClear = previousClear
            activity.finish()
        }
        server.close()
    }
    private fun resource(path: String, private: Boolean = false) = Resource("${server.base}/$path", when {
        path.endsWith("m3u8") -> "application/vnd.apple.mpegurl"
        path.endsWith("mpd") -> "application/dash+xml"
        else -> "application/octet-stream"
    }, -1, if (path.endsWith("m3u8") || path.endsWith("mpd")) ResourceKind.VIDEO else ResourceKind.OTHER,
        mapOf("Cookie" to "fixture=source", "User-Agent" to "VeilDownloadFixture", "Referer" to "${server.base}/page"), "${server.base}/page", "Fixture", private)
    private suspend fun enqueue(path: String, private: Boolean = false) = withContext(Dispatchers.Main) { app.downloads.enqueue(resource(path, private)) }
    private suspend fun done(task: DownloadTask, timeout: Long = 60_000) = withTimeout(timeout) {
        while (true) {
            val state = withContext(Dispatchers.Main) { task.state }
            if (state == DownloadState.COMPLETE) return@withTimeout
            if (state == DownloadState.FAILED) throw AssertionError(task.error)
            delay(50)
        }
    }

    @Test fun videoSegmentsUseParallelRequestsAndTaskWideSpeed() = runBlocking {
        server.mediaLatencyMs = 150
        server.add("latency.m3u8", ("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:1\n" +
            (0 until 24).joinToString("") { "#EXTINF:1.0,\n/ts/segment000.ts?n=$it\n" } + "#EXT-X-ENDLIST\n").toByteArray())
        val began = android.os.SystemClock.elapsedRealtime()
        val task = enqueue("latency.m3u8")
        val samples = mutableListOf<Long>()
        withTimeout(30_000) {
            while (withContext(Dispatchers.Main) { task.state != DownloadState.COMPLETE }) {
                withContext(Dispatchers.Main) {
                    if (task.state == DownloadState.FAILED) throw AssertionError(task.error)
                    if (task.received > 0) samples += task.speed
                }
                delay(20)
            }
        }
        val elapsed = android.os.SystemClock.elapsedRealtime() - began
        android.util.Log.i("VeilDownloadBenchmark", "segments=24 durationMs=$elapsed peak=${server.peak.get()} nonzero=${samples.count { it > 0 }}/${samples.size}")
        assertTrue("Video requests remain serial: peak=${server.peak.get()}, time=$elapsed ms", server.peak.get() in 2..4)
        assertTrue("Speed stayed zero while small segments were downloading", samples.any { it > 0 })
    }

    @Test fun exportProgressIsMonotonicAndIncludesCopyAndMuxing() = runBlocking {
        for (path in listOf("bytes/8454144/progress.bin", "noheaders/index.m3u8", "fmp4/index.m3u8")) {
            val task = enqueue(path); done(task)
            val file = File(activity.cacheDir, "progress-export")
            val values = mutableListOf<Float>()
            try {
                withContext(Dispatchers.IO) { Exporter(activity, app.downloads.store).export(task, Uri.fromFile(file)) { values += it } }
                assertEquals(0f, values.first()); assertEquals(1f, values.last())
                assertTrue("Progress skipped the operation: $path", values.any { it > 0f && it < 1f })
                assertTrue(values.zipWithNext().all { (a, b) -> b >= a })
            } finally { file.delete() }
        }
        assertNull(withContext(Dispatchers.Main) { app.downloads.exports.progress })
    }

    @Test fun visibleResourceThumbnailsDecodeImagesAndEncryptedVideoWithoutDownloads() = runBlocking {
        val bytes = instrumentation.context.assets.open("scan/single.png").use { it.readBytes() }
        server.add("thumbnail.png", bytes)
        ResourceThumbnails(app.downloads.fetcher, app.downloads.planner).use { thumbnails ->
            val image = resource("thumbnail.png").copy(kind = ResourceKind.IMAGE, mime = "image/png")
            for (item in listOf(image, resource("aes/index.m3u8"), resource("dash/index.mpd"), resource("separate/master.m3u8"))) {
                val bitmap = thumbnails.load(item)
                assertNotNull("Missing thumbnail for ${item.kind} ${item.mime}", bitmap)
                assertTrue(bitmap!!.width <= 256 && bitmap.height <= 256)
            }
            val requests = server.requests.size
            assertNotNull(thumbnails.load(image)); assertEquals(requests, server.requests.size)
        }
        assertTrue(server.requests.all { it.headers["cookie"] == "fixture=source" })
        assertTrue(app.downloads.tasks.isEmpty())
        assertTrue(app.downloads.store.directory.listFiles().orEmpty().isEmpty())
    }

    @Test fun queuedDownloadNoticeClosesAutomatically() = runBlocking {
        enqueue("bytes/1024/notice.bin")
        assertNotNull(withContext(Dispatchers.Main) { app.downloads.notice })
        withTimeout(8000) { while (withContext(Dispatchers.Main) { app.downloads.notice != null }) delay(50) }
    }

    @Test fun directDownloadResponseRemainsEncryptedWithoutAnotherRequest() = runBlocking {
        val bytes = server.expected(0, 1024 * 1024)
        var closed = false
        val input = object : java.io.ByteArrayInputStream(bytes) { override fun close() { closed = true; super.close() } }
        val task = withContext(Dispatchers.Main) {
            app.downloads.enqueue(resource("received.bin").copy(size = bytes.size.toLong()), incoming = input, filename = "received.bin")
        }
        done(task)
        assertArrayEquals(bytes, DecryptedInput(app.downloads.store, task).use { it.readBytes() })
        assertFalse(app.downloads.store.blob(task.parts.first().id).readBytes().take(16).toByteArray().contentEquals(bytes.take(16).toByteArray()))
        assertTrue(server.requests.isEmpty())
        withTimeout(5000) { while (!closed) delay(25) }
    }

    @Test fun cancellingTheSystemFolderPickerKeepsTheAppAndDownloadsIntact() = runBlocking {
        val before = withContext(Dispatchers.Main) { app.browser.tabs.size }
        val pending = withContext(Dispatchers.Main) { app.scope.async { app.pickExportFolder!!.invoke(false) } }
        try {
            withTimeout(5000) { while (!app.pickingExportFolder) delay(25) }
            delay(4500)
            assertFalse(activity.isFinishing)
            assertEquals(before, withContext(Dispatchers.Main) { app.browser.tabs.size })
            instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
            assertNull(withTimeout(5000) { pending.await() })
            assertFalse(app.pickingExportFolder)
            assertTrue(app.downloads.tasks.isEmpty())
        } finally { pending.cancel() }
    }

    private fun exportedDocuments(tree: Uri): Set<Uri> {
        val children = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(tree, "root")
        return activity.contentResolver.query(children, arrayOf(android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)!!.use { cursor ->
            buildSet { while (cursor.moveToNext()) add(android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0))) }
        }
    }

    @Test fun exportSettingsNeverPromptOrWriteFilesWhenDownloading() = runBlocking {
        val tree = android.provider.DocumentsContract.buildTreeDocumentUri("app.veil.test.documents", "root")
        val previous = Triple(app.prefs.exportFolder, app.prefs.askExportLocation, app.pickExportFolder)
        val before = exportedDocuments(tree)
        try {
            for ((ask, path) in listOf(false to "bytes/65536/default.bin", true to "noheaders/index.m3u8")) {
                withContext(Dispatchers.Main) {
                    app.prefs.exportFolder = tree.toString(); app.prefs.askExportLocation = ask
                    app.pickExportFolder = { error("Downloading must not open the export picker") }
                    app.startDownloads(listOf(resource(path) to ""))
                }
                val task = withContext(Dispatchers.Main) { app.downloads.tasks.first() }
                done(task)
                assertTrue(task.allParts.isNotEmpty())
                assertNotEquals("", task.toJson("wrapped").getString("k"))
            }
            delay(300)
            assertEquals(before, exportedDocuments(tree))
            assertNull(withContext(Dispatchers.Main) { app.downloads.exports.progress })
        } finally {
            withContext(Dispatchers.Main) {
                app.prefs.exportFolder = previous.first; app.prefs.askExportLocation = previous.second; app.pickExportFolder = previous.third
            }
        }
    }

    @Test fun manualExportUsesTheDefaultFolderAndAsksAgainOnlyWhenEnabled() = runBlocking {
        val tree = android.provider.DocumentsContract.buildTreeDocumentUri("app.veil.test.documents", "root")
        val previous = app.prefs.exportFolder to app.prefs.askExportLocation
        val before = exportedDocuments(tree)
        val task = enqueue("bytes/65536/export.bin"); done(task)
        try {
            withContext(Dispatchers.Main) {
                app.prefs.exportFolder = tree.toString(); app.prefs.askExportLocation = false
                app.exportFiles!!.invoke(listOf(task), false)
            }
            withTimeout(15_000) { while (true) {
                val created = exportedDocuments(tree) - before
                val length = created.singleOrNull()?.let { uri ->
                    activity.contentResolver.query(uri, arrayOf(android.provider.DocumentsContract.Document.COLUMN_SIZE), null, null, null)?.use { if (it.moveToFirst()) it.getLong(0) else -1L }
                }
                if (length == 65536L && withContext(Dispatchers.Main) { app.downloads.exports.progress == null }) break
                delay(50)
            } }
            val saved = (exportedDocuments(tree) - before).single()
            assertArrayEquals(server.expected(0, 65536), activity.contentResolver.openInputStream(saved)!!.use { it.readBytes() })
            delay(200)
            withContext(Dispatchers.Main) {
                app.prefs.askExportLocation = true
                app.exportFiles!!.invoke(listOf(task), true)
            }
            withTimeout(5000) { while (instrumentation.uiAutomation.rootInActiveWindow?.packageName?.toString()?.contains("documentsui") != true) delay(50) }
            assertEquals(before + saved, exportedDocuments(tree))
            instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
            withTimeout(5000) { while (instrumentation.uiAutomation.rootInActiveWindow?.packageName?.toString() != "app.veil") delay(50) }
            assertTrue(task.authorized)
            assertTrue(withContext(Dispatchers.Main) { task in app.downloads.tasks })
            assertEquals(before + saved, exportedDocuments(tree))
        } finally {
            (exportedDocuments(tree) - before).forEach { android.provider.DocumentsContract.deleteDocument(activity.contentResolver, it) }
            withContext(Dispatchers.Main) {
                app.cancelExports?.invoke()
                app.prefs.exportFolder = previous.first; app.prefs.askExportLocation = previous.second
            }
        }
    }

    @Test fun exportingHlsWithoutRepeatedCodecHeadersIncludesTheLastVideoFrames() = runBlocking {
        val task = enqueue("noheaders/index.m3u8"); done(task)
        val file = File(activity.cacheDir, "noheaders-export.mp4")
        try {
            withContext(Dispatchers.IO) { Exporter(activity, app.downloads.store).export(task, Uri.fromFile(file)) }
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(file.absolutePath)
                val video = (0 until extractor.trackCount).first { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/") }
                extractor.selectTrack(video)
                var last = -1L
                while (extractor.sampleTrackIndex >= 0) { last = maxOf(last, extractor.sampleTime); extractor.advance() }
                android.util.Log.i("VeilDownloadBenchmark", "noheaders export lastVideoUs=$last durationUs=${extractor.getTrackFormat(video).getLong(MediaFormat.KEY_DURATION)}")
                assertTrue("Export only contains the beginning: last video PTS=$last", last >= 3_000_000)
                assertTrue("Export timestamps drift beyond the original four seconds: $last", last < 4_100_000)
            } finally { extractor.release() }
        } finally { file.delete() }
    }

    @Test fun exportedAacUsesRawAccessUnitsAndMatchesTheSourceDuration() = runBlocking {
        val task = enqueue("ts/index.m3u8"); done(task)
        val file = File(activity.cacheDir, "audio-access-unit-export.mp4")
        try {
            withContext(Dispatchers.IO) { Exporter(activity, app.downloads.store).export(task, Uri.fromFile(file)) }
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(file.absolutePath)
                val audio = (0 until extractor.trackCount).first { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/") }
                extractor.selectTrack(audio)
                val data = java.nio.ByteBuffer.allocate(64 * 1024)
                var count = 0
                while (extractor.sampleTrackIndex >= 0) {
                    data.clear(); val n = extractor.readSampleData(data, 0)
                    assertFalse("ADTS headers or several AAC frames were written into one MP4 sample", n >= 2 && data.get(0).toInt() and 255 == 255 && data.get(1).toInt() and 0xf6 == 0xf0)
                    count++; extractor.advance()
                }
                assertTrue("AAC frames were lost: $count", count in 165..180)
                assertTrue(extractor.getTrackFormat(audio).getLong(MediaFormat.KEY_DURATION) in 3_800_000..4_300_000)
            } finally { extractor.release() }
        } finally { file.delete() }
    }

    @OptIn(UnstableApi::class)
    @Test fun offlineSeekDecodesVideoWhenOnlyTheFirstSegmentContainsCodecHeaders() = runBlocking {
        val task = enqueue("noheaders/index.m3u8"); done(task)
        val frame = java.util.concurrent.atomic.AtomicLong(-1)
        val texture = android.graphics.SurfaceTexture(false)
        val surface = android.view.Surface(texture)
        val player = withContext(Dispatchers.Main) {
            ExoPlayer.Builder(activity).setMediaSourceFactory(CodecHlsExtractors.sourceFactory(EncryptedSource.factory(app.downloads.store, task)))
                .build().apply {
                    setVideoSurface(surface)
                    setVideoFrameMetadataListener { time, _, _, _ -> frame.set(time) }
                    setMediaItem(MediaItem.Builder().setUri(EncryptedSource.uri(task)).setMimeType(MimeTypes.APPLICATION_M3U8).build())
                    prepare()
                }
        }
        try {
            withTimeout(15_000) { while (withContext(Dispatchers.Main) { player.playbackState != Player.STATE_READY }) delay(50) }
            withContext(Dispatchers.Main) { frame.set(-1); player.seekTo(2500); player.play() }
            withTimeout(15_000) {
                while (frame.get() < 2_500_000) {
                    withContext(Dispatchers.Main) { player.playerError?.let { throw AssertionError("Seek failed", it) } }
                    delay(50)
                }
            }
        } finally {
            withContext(Dispatchers.Main) { player.release() }
            surface.release(); texture.release()
        }
    }

    @OptIn(UnstableApi::class)
    @Test fun tsVideoWithThreeByteStartCodesExportsAndSeeks() = runBlocking {
        var changed = 0
        for (index in 0..3) {
            val path = "noheaders/segment${index.toString().padStart(3, '0')}.ts"
            val data = server.bytes(path).copyOf()
            for (at in 0 until data.size step 188) {
                if (at + 188 > data.size || data[at + 1].toInt() and 64 == 0 || (data[at + 3].toInt() ushr 4) and 3 != 3) continue
                val adaptation = data[at + 4].toInt() and 255
                val payload = at + 5 + adaptation
                if (payload + 9 >= at + 188 || data[payload] != 0.toByte() || data[payload + 1] != 0.toByte() || data[payload + 2] != 1.toByte() || data[payload + 3] != 0xe0.toByte()) continue
                val nal = payload + 9 + (data[payload + 8].toInt() and 255)
                if (nal + 4 > at + 188 || data[nal] != 0.toByte() || data[nal + 1] != 0.toByte() || data[nal + 2] != 0.toByte() || data[nal + 3] != 1.toByte()) continue
                val shortened = data.copyOfRange(payload, nal) + data.copyOfRange(nal + 1, at + 188)
                data[at + 4] = (adaptation + 1).toByte(); data[payload] = 0xff.toByte()
                shortened.copyInto(data, payload + 1)
                changed++
            }
            server.add(path, data)
        }
        assertTrue(changed > 0)
        val task = enqueue("noheaders/index.m3u8"); done(task)
        val file = File(activity.cacheDir, "three-byte-export.mp4")
        try {
            withContext(Dispatchers.IO) { Exporter(activity, app.downloads.store).export(task, Uri.fromFile(file)) }
            verifyDecodedSeek(DefaultMediaSourceFactory(activity), Uri.fromFile(file), listOf(2000L, 3000L))
        } finally { if (InstrumentationRegistry.getArguments().getString("keep_export") != "true") file.delete() }
    }

    @OptIn(UnstableApi::class)
    @Test fun resourcePreviewUsesCapturedHeadersAndCreatesNoDownloadFiles() = runBlocking {
        val originalFiles = app.downloads.store.directory.list().orEmpty().toSet()
        val resource = resource("bytes/100000/preview.bin")
        ResourceSession(app.downloads.fetcher, resource).use { session ->
            val source = session.factory().createDataSource()
            try {
                withContext(Dispatchers.IO) {
                    assertEquals(100L, source.open(androidx.media3.datasource.DataSpec.Builder().setUri(resource.url).setPosition(65530).setLength(100).build()))
                    val result = ByteArray(100)
                    var used = 0
                    while (used < result.size) used += source.read(result, used, result.size - used)
                    assertArrayEquals(server.expected(65530, 100), result)
                }
            } finally { source.close() }
        }
        assertTrue(server.requests.filter { it.path.contains("preview.bin") }.all { it.headers["cookie"] == "fixture=source" && it.headers["user-agent"] == "VeilDownloadFixture" })
        assertEquals("Preview retains the source origin under Gecko's cross-site referrer policy", "${server.base}/", server.requests.first { it.path.contains("preview.bin") }.headers["referer"])
        assertTrue(app.downloads.tasks.isEmpty())
        assertEquals(originalFiles, app.downloads.store.directory.list().orEmpty().toSet())
    }

    @OptIn(UnstableApi::class)
    @Test fun onlinePreviewSeeksEncryptedHlsAndStreamsWithMissingRepeatedHeaders() = runBlocking {
        for (path in listOf("aes/index.m3u8", "noheaders/index.m3u8", "separate/master.m3u8")) {
            val resource = resource(path)
            ResourceSession(app.downloads.fetcher, resource).use { session ->
                verifyDecodedSeek(CodecHlsExtractors.sourceFactory(session.factory()), Uri.parse(resource.url), listOf(2500L))
            }
        }
        assertTrue(app.downloads.tasks.isEmpty())
        assertTrue(app.downloads.store.directory.listFiles().orEmpty().isEmpty())
    }

    @OptIn(UnstableApi::class)
    @Test fun realVideoDownloadSeekAndExport() = runBlocking {
        if (InstrumentationRegistry.getArguments().getString("real_video") != "true") return@runBlocking
        val config = File(activity.getExternalFilesDir(null), "regression-source.json")
        val o = org.json.JSONObject(config.readText())
        val address = if (o.has("mirror")) {
            val name = o.getString("mirror"); require(Regex("[a-z0-9-]+").matches(name))
            server.addFolder("real", File(activity.getExternalFilesDir(null), name))
            "${server.base}/real/index.m3u8"
        } else o.getString("url")
        val headers = o.getJSONObject("headers").let { h -> h.keys().asSequence().associateWith { h.getString(it) } }
        val resource = Resource(address, "application/vnd.apple.mpegurl", -1, ResourceKind.VIDEO, headers,
            o.getString("page"), "Regression video", false)
        val began = android.os.SystemClock.elapsedRealtime()
        val task = withContext(Dispatchers.Main) { app.downloads.enqueue(resource) }
        done(task, 600_000)
        val downloaded = android.os.SystemClock.elapsedRealtime() - began
        android.util.Log.i("VeilDownloadBenchmark", "realVideo stage=downloaded bytes=${task.received} downloadMs=$downloaded")
        val duration = task.tracks.first().segments.sumOf { it.durationUs } / 1000
        val targets = listOf(duration / 2, duration - 5000)
        verifyDecodedSeek(CodecHlsExtractors.sourceFactory(EncryptedSource.factory(app.downloads.store, task)), EncryptedSource.uri(task), targets)
        android.util.Log.i("VeilDownloadBenchmark", "realVideo stage=offline-seeks-ok")
        val file = File(activity.cacheDir, "regression-video-export.mp4")
        try {
            val exportStart = android.os.SystemClock.elapsedRealtime()
            withContext(Dispatchers.IO) { Exporter(activity, app.downloads.store).export(task, Uri.fromFile(file)) }
            val exportMs = android.os.SystemClock.elapsedRealtime() - exportStart
            android.util.Log.i("VeilDownloadBenchmark", "realVideo stage=exported bytes=${file.length()} exportMs=$exportMs")
            assertTrue("Export is truncated", file.length() > task.received * 0.8)
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(file.absolutePath)
                val video = (0 until extractor.trackCount).first { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/") }
                extractor.selectTrack(video); extractor.seekTo((duration - 5000) * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                var last = -1L
                while (extractor.sampleTrackIndex >= 0) { last = maxOf(last, extractor.sampleTime); extractor.advance() }
                assertTrue("Export has no final video frames: $last", last >= (duration - 2000) * 1000)
            } finally { extractor.release() }
            verifyDecodedSeek(DefaultMediaSourceFactory(activity), Uri.fromFile(file), targets)
            android.util.Log.i("VeilDownloadBenchmark", "realVideo bytes=${task.received} durationMs=$duration downloadMs=$downloaded exportMs=$exportMs exportedBytes=${file.length()} seeks=middle,end")
        } finally {
            if (InstrumentationRegistry.getArguments().getString("keep_export") != "true") file.delete()
            config.delete()
        }
    }

    @OptIn(UnstableApi::class)
    @Test fun realSitePreviewCompatibility() = runBlocking<Unit> {
        if (InstrumentationRegistry.getArguments().getString("real_preview") != "true") return@runBlocking
        val config = File(activity.getExternalFilesDir(null), "compatibility-preview.json")
        val o = org.json.JSONObject(config.readText())
        val headers = o.getJSONObject("headers").let { h -> h.keys().asSequence().associateWith { h.getString(it) } }
        val resource = Resource(o.getString("url"), "application/vnd.apple.mpegurl", -1, ResourceKind.VIDEO, headers,
            o.getString("page"), "Compatibility video", false)
        try {
            ResourceSession(app.downloads.fetcher, resource).use { session ->
                verifyDecodedSeek(CodecHlsExtractors.sourceFactory(session.factory()), Uri.parse(resource.url), listOf(15000L))
            }
        } finally { config.delete() }
    }

    @OptIn(UnstableApi::class)
    @Test fun redirectedAndDisguisedPlaylistsAreSniffedAndPlayWithTheirCapturedHeaders() = runBlocking<Unit> {
        withTimeout(30_000) { while (Engine.helper == null) delay(50) }
        server.add("aes/disguised",server.bytes("aes/index.m3u8"))
        server.redirect("entry.m3u8","/aes/disguised?auth_key=fixture")
        server.addPage("page/compatibility", """<!doctype html><script>
            document.cookie='fixture=source;path=/';
            fetch('/entry.m3u8').then(r=>r.text()).then(()=>document.title='Manifest received');
        </script>""")
        val tab = withContext(Dispatchers.Main) { app.browser.newTab("${server.base}/page/compatibility") }
        val captured = try { withTimeout(15_000) {
            while (true) {
                withContext(Dispatchers.Main) { tab.sniffer.resources.firstOrNull { it.url.contains("/aes/disguised") } }?.let { return@withTimeout it }
                delay(50)
            }
            @Suppress("UNREACHABLE_CODE") error("manifest")
        } } catch (e: TimeoutCancellationException) {
            throw AssertionError("Sniffer resources=${tab.sniffer.resources.map { it.url }} requests=${server.requests.map { it.path to (it.headers["cookie"]?.contains("fixture=source") == true) }}",e)
        }
        assertTrue(captured.playlist)
        assertEquals("application/vnd.apple.mpegurl",captured.mime)
        ResourceSession(app.downloads.fetcher,captured).use { session ->
            verifyDecodedSeek(CodecHlsExtractors.sourceFactory(session.factory()),Uri.parse(captured.url),listOf(2500L))
        }
        val redirected = resource("entry.m3u8")
        val plan = app.downloads.planner.load("redirect-test",redirected,"")
        assertTrue(plan.variants.single().tracks.flatMap { it.segments }.all { it.url.startsWith("${server.base}/aes/") })
        val task = withContext(Dispatchers.Main) { app.downloads.enqueue(captured) }
        done(task)
        verifyDecodedSeek(CodecHlsExtractors.sourceFactory(EncryptedSource.factory(app.downloads.store,task)),EncryptedSource.uri(task),listOf(2500L))
    }

    @OptIn(UnstableApi::class)
    private suspend fun verifyDecodedSeek(factory: androidx.media3.exoplayer.source.MediaSource.Factory, uri: Uri, targets: List<Long>) {
        val frame = java.util.concurrent.atomic.AtomicLong(-1)
        val surface = androidx.media3.exoplayer.video.PlaceholderSurface.newInstance(activity, false)
        val player = withContext(Dispatchers.Main) {
            ExoPlayer.Builder(activity).setMediaSourceFactory(factory).build().apply {
                volume = 0f; setVideoSurface(surface)
                setVideoFrameMetadataListener { time, _, _, _ -> frame.set(time) }
                setMediaItem(MediaItem.fromUri(uri)); prepare()
            }
        }
        try {
            suspend fun error() = withContext(Dispatchers.Main) { player.playerError?.let { throw AssertionError("Playback error code=${it.errorCode}") } }
            withTimeout(30_000) { while (withContext(Dispatchers.Main) { player.playbackState != Player.STATE_READY }) { error(); delay(50) } }
            android.util.Log.i("VeilDownloadBenchmark", "decodedSeek ready durationMs=${withContext(Dispatchers.Main) { player.duration }}")
            for (target in targets) {
                withContext(Dispatchers.Main) { player.pause(); frame.set(-1); player.seekTo(target); player.play() }
                try { withTimeout(30_000) { while (frame.get() !in target * 1000..(target + 2000) * 1000) { error(); delay(50) } } }
                catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                    android.util.Log.i("VeilDownloadBenchmark", "decodedSeek failed targetMs=$target frameUs=${frame.get()} positionMs=${withContext(Dispatchers.Main) { player.currentPosition }} state=${withContext(Dispatchers.Main) { player.playbackState }}")
                    throw e
                }
                android.util.Log.i("VeilDownloadBenchmark", "decodedSeek targetMs=$target frameUs=${frame.get()}")
            }
        } finally {
            withContext(Dispatchers.Main) { player.release() }
            surface.release()
        }
    }

    @Test fun anonymousRequestsCarryCapturedHeadersWithoutSavingResponseCookies() = runBlocking {
        val task = enqueue("bytes/8454144/file.bin")
        done(task)
        app.downloads.store.reader(task, task.parts).use { reader ->
            for (position in listOf(0L, 65530L, 4194300L, 8454000L)) {
                val count = minOf(100, (reader.length - position).toInt())
                val buffer = ByteArray(count)
                var n = 0
                while (n < count) n += reader.read(position + n, buffer, n, count - n)
                assertArrayEquals(server.expected(position, count), buffer)
            }
        }
        assertTrue(server.requests.filter { it.path.contains("file.bin") }.all { it.headers["cookie"] == "fixture=source" && it.headers["user-agent"] == "VeilDownloadFixture" })
        withContext(Dispatchers.Main) { app.browser.newTab("${server.base}/cookiecheck") }
        withTimeout(15_000) { while (server.requests.none { it.path.startsWith("/cookiecheck") }) delay(50) }
        assertFalse(server.requests.last { it.path.startsWith("/cookiecheck") }.headers["cookie"].orEmpty().contains(server.forbiddenCookie))
        assertTrue(server.peak.get() <= 4)
    }

    @Test fun hlsAes128AndThousandSegmentsRemainEncryptedAtRest() = runBlocking {
        val task = enqueue("aes/1000.m3u8")
        done(task, 180_000)
        val segments = task.tracks.first().segments.filterNot { it.id.startsWith("init:") }
        assertEquals(1000, segments.size)
        val plaintext = DecryptedInput(app.downloads.store, task, segments.first().parts).use { it.readBytes() }
        assertEquals(0x47, plaintext[0].toInt() and 255)
        assertEquals(1, server.requests.count { it.path == "/aes/key.bin" })
        val physical = app.downloads.store.blob(segments.first().parts.first().id).readBytes()
        assertFalse(physical.take(16).toByteArray().contentEquals(plaintext.take(16).toByteArray()))
        assertFalse(task.toJson("wrapped").getJSONObject("h").has("Cookie"))
        assertTrue(EncryptedSource.playlist(task, 0).contains("#EXT-X-ENDLIST"))
    }

    @Test fun fmp4AndByteRangeHlsCanBeExportedWithoutReencoding() = runBlocking {
        for (path in listOf("range/index.m3u8", "fmp4/index.m3u8", "ts/discontinuity.m3u8")) {
            val task = enqueue(path); done(task)
            if (path.startsWith("range")) assertTrue(server.requests.any { it.path == "/range/index.ts" && it.headers["range"] != null })
            if (path.contains("discontinuity")) assertTrue(EncryptedSource.playlist(task, 0).contains("#EXT-X-DISCONTINUITY"))
            verifyExport(task)
        }
    }

    @Test fun dashAndIndependentHlsAudioAreMergedIntoPlayableMp4() = runBlocking {
        for (path in listOf("dash/index.mpd", "separate/master.m3u8")) {
            val task = enqueue(path); done(task)
            assertEquals(2, task.tracks.size)
            assertTrue(task.tracks.all { it.segments.any { s -> !s.id.startsWith("init:") } })
            assertTrue(EncryptedSource.master(task).contains("GROUP-ID=\"audio\""))
            verifyExport(task)
        }
    }

    @Test fun liveHlsStopsAsACompletedRecording() = runBlocking {
        val task = enqueue("ts/live.m3u8")
        withTimeout(30_000) { while (withContext(Dispatchers.Main) { task.tracks.none { it.segments.isNotEmpty() } }) delay(50) }
        withContext(Dispatchers.Main) { app.downloads.stopRecording(task) }
        done(task)
        assertTrue(task.received > 0)
        verifyExport(task)
    }

    @Test fun dashAndSeparateAudioLiveRecordingsStopWithBothTracks() = runBlocking {
        for (path in listOf("dash/live.mpd", "separate/live.m3u8")) {
            val task = enqueue(path)
            withTimeout(30_000) { while (withContext(Dispatchers.Main) { task.tracks.none { it.segments.any { s -> !s.id.startsWith("init:") } } }) delay(50) }
            withContext(Dispatchers.Main) { app.downloads.stopRecording(task) }
            done(task)
            assertEquals(2, task.tracks.size)
            assertTrue(task.tracks.all { it.segments.any { s -> !s.id.startsWith("init:") } })
            verifyExport(task)
        }
    }

    @Test fun encryptedScratchSupportsRandomRewritesAndExportsThroughAProxyDescriptor() = runBlocking {
        withContext(Dispatchers.IO) {
            app.downloads.store.ensureMaster()
            EncryptedScratch(activity, app.downloads.store.directory).use { scratch ->
                val fd = scratch.descriptor.fileDescriptor
                android.system.Os.pwrite(fd, ByteArray(100000) { 3 }, 0, 100000, 0)
                android.system.Os.pwrite(fd, byteArrayOf(9, 8, 7), 0, 3, 65535)
                val out = java.io.ByteArrayOutputStream()
                scratch.copyTo(out)
                val data = out.toByteArray()
                assertEquals(100000, data.size)
                assertArrayEquals(byteArrayOf(3, 9, 8, 7, 3), data.copyOfRange(65534, 65539))
            }
            assertTrue(app.downloads.store.directory.listFiles().orEmpty().none { it.name.endsWith(".scratch") })
        }
    }

    @Test fun privateDownloadsRequireUnlockAndPanicErasesAllWrappedKeys() = runBlocking {
        withContext(Dispatchers.IO) { VaultCrypto.ensureKeys() }
        withContext(Dispatchers.Main) {
            app.vault.destroy()
            assertTrue(app.vault.setCode("", "fixture-private-code"))
            assertTrue(app.vault.unlock("fixture-private-code"))
            app.downloads.privateOpened()
        }
        val task = enqueue("bytes/100000/private.bin", true); done(task)
        withContext(Dispatchers.Main) { app.lockVault() }
        assertFalse(task.authorized)
        assertTrue(task.key.all { it == 0.toByte() })
        assertTrue(withContext(Dispatchers.Main) { app.downloads.tasks.none { it.vault } })
        withContext(Dispatchers.Main) { assertTrue(app.vault.unlock("fixture-private-code")); app.downloads.privateOpened() }
        withTimeout(15_000) { while (withContext(Dispatchers.Main) { app.downloads.tasks.none { it.vault } }) delay(50) }
        val restored = withContext(Dispatchers.Main) { app.downloads.tasks.single { it.vault } }
        assertEquals(100000L, restored.received)
        withContext(Dispatchers.Main) { app.panic() }
        assertTrue(app.downloads.store.directory.listFiles().orEmpty().isEmpty())
        withContext(Dispatchers.Main) { assertTrue(app.vault.unlock("fixture-private-code")); app.downloads.privateOpened() }
        delay(300)
        assertTrue(withContext(Dispatchers.Main) { app.downloads.tasks.none { it.vault } })
        withContext(Dispatchers.Main) { app.vault.destroy() }
    }

    @Test fun oneGigabyteDownloadPausesAndResumesWithoutReusingAnExtent() = runBlocking {
        val total = 1024L * 1024 * 1024
        server.throttle = true
        val task = enqueue("bytes/$total/one-gigabyte.bin")
        withTimeout(60_000) { while (withContext(Dispatchers.Main) { task.received < CryptoFile.EXTENT }) delay(50) }
        withContext(Dispatchers.Main) { app.downloads.pause(task) }
        val ids = task.parts.map { it.id }.toSet()
        assertTrue(ids.isNotEmpty())
        server.throttle = false
        withContext(Dispatchers.Main) { app.downloads.resume(task) }
        done(task, 300_000)
        assertEquals(total, task.received)
        assertEquals(task.parts.size, task.parts.map { it.id }.toSet().size)
        assertTrue(task.parts.map { it.id }.containsAll(ids))
        app.downloads.store.reader(task, task.parts).use { reader ->
            val out = ByteArray(100)
            reader.read(total - 100, out, 0, out.size)
            assertArrayEquals(server.expected(total - 100, 100), out)
        }
    }

    @OptIn(UnstableApi::class)
    @Test fun offlinePreviewPreparesAndSeeksHlsDashAndIndependentAudio() = runBlocking {
        val tasks = listOf("ts/index.m3u8", "fmp4/index.m3u8", "dash/index.mpd", "separate/master.m3u8")
            .map { enqueue(it).also { t -> done(t) } }
        server.close()
        for (task in tasks) {
            val player = withContext(Dispatchers.Main) {
                ExoPlayer.Builder(activity).setMediaSourceFactory(DefaultMediaSourceFactory(EncryptedSource.factory(app.downloads.store, task)))
                    .build().apply {
                        setMediaItem(MediaItem.Builder().setUri(EncryptedSource.uri(task)).setMimeType(MimeTypes.APPLICATION_M3U8).build())
                        prepare()
                    }
            }
            try {
                suspend fun ready() = withTimeout(20_000) {
                    while (withContext(Dispatchers.Main) {
                        player.playerError?.let { throw AssertionError(task.resource.url, it) }
                        player.playbackState != Player.STATE_READY
                    }) delay(50)
                }
                ready()
                withContext(Dispatchers.Main) {
                    assertTrue(player.duration > 2000)
                    assertTrue(player.currentTracks.containsType(androidx.media3.common.C.TRACK_TYPE_VIDEO))
                    assertTrue(player.currentTracks.containsType(androidx.media3.common.C.TRACK_TYPE_AUDIO))
                    player.seekTo(player.duration / 2)
                }
                ready()
                assertTrue(withContext(Dispatchers.Main) { player.currentPosition > 500 })
            } finally { withContext(Dispatchers.Main) { player.release() } }
        }
    }

    @Test fun pdfPreviewUsesOnlyAnAnonymousMemoryFile() = runBlocking {
        if (android.os.Build.VERSION.SDK_INT < 30) return@runBlocking
        val pdf = java.io.ByteArrayOutputStream().use { out ->
            val document = android.graphics.pdf.PdfDocument()
            try {
                val page = document.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(300, 400, 1).create())
                page.canvas.drawColor(android.graphics.Color.WHITE)
                page.canvas.drawText("Veil PDF fixture", 20f, 40f, android.graphics.Paint().apply { textSize = 18f })
                document.finishPage(page); document.writeTo(out)
            } finally { document.close() }
            out.toByteArray()
        }
        server.add("fixture.pdf", pdf)
        val task = withContext(Dispatchers.Main) { app.downloads.enqueue(resource("fixture.pdf").copy(mime = "application/pdf")) }
        done(task)
        val files = app.downloads.store.directory.list().orEmpty().toSet()
        withContext(Dispatchers.IO) {
            openPdf(app.downloads.store, task).use { document ->
                assertEquals(1, document.renderer.pageCount)
                val image = document.render(0, 600)
                assertEquals(600, image.width); assertEquals(800, image.height); image.recycle()
            }
        }
        assertEquals(files, app.downloads.store.directory.list().orEmpty().toSet())
        assertTrue(app.downloads.store.directory.listFiles().orEmpty().none { it.readBytes().take(4) == "%PDF".toByteArray().toList() })
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            val previous = app.prefs.noScreenshots
            try {
                withContext(Dispatchers.Main) { app.prefs.noScreenshots = false; app.previewTask = task }
                withTimeout(15_000) {
                    while (true) {
                        val flags = withContext(Dispatchers.Main) {
                            android.view.inspector.WindowInspector.getGlobalWindowViews().filter { it.isShown }
                                .mapNotNull { (it.layoutParams as? android.view.WindowManager.LayoutParams)?.flags }
                        }
                        if (flags.size >= 2 && flags.all { it and android.view.WindowManager.LayoutParams.FLAG_SECURE != 0 }) break
                        delay(50)
                    }
                }
            } finally { withContext(Dispatchers.Main) { app.previewTask = null; app.prefs.noScreenshots = previous } }
        }
    }

    @Test fun autoClearKeepsCompletedFilesAndAtomicBackupsRecover() = runBlocking {
        val completed = enqueue("bytes/100000/completed.bin"); done(completed)
        server.throttle = true
        val incomplete = enqueue("bytes/67108864/incomplete.bin")
        withTimeout(30_000) { while (withContext(Dispatchers.Main) { incomplete.received < CryptoFile.EXTENT }) delay(50) }
        val unfinishedIds = incomplete.allParts.map { it.id }
        withContext(Dispatchers.Main) { app.downloads.clearIncomplete() }
        assertTrue(unfinishedIds.all { !app.downloads.store.blob(it).exists() })
        assertEquals(listOf(completed.id), withContext(Dispatchers.Main) { app.downloads.tasks.map { it.id } })
        withContext(Dispatchers.IO) {
            for (name in listOf(".index", ".key", ".objects")) {
                val file = File(app.downloads.store.directory, name)
                assertTrue(file.renameTo(File(file.path + ".bak")))
            }
            val recovered = DownloadStore(activity, app.vault).initialize()
            assertEquals(listOf(completed.id), recovered.map { it.id })
            recovered.forEach { it.key.fill(0) }
        }
    }

    @Test fun deletingThePrivateSpaceDestroysCompletedDownloadKeysAndBlobs() = runBlocking {
        withContext(Dispatchers.IO) { VaultCrypto.ensureKeys() }
        withContext(Dispatchers.Main) {
            app.vault.destroy()
            assertTrue(app.vault.setCode("", "fixture-delete-code"))
            assertTrue(app.vault.unlock("fixture-delete-code")); app.downloads.privateOpened()
        }
        val task = enqueue("bytes/100000/private-delete.bin", true); done(task)
        val ids = task.allParts.map { it.id }
        withContext(Dispatchers.Main) {
            app.downloads.destroyPrivate(); app.lockVault(); app.vault.destroy()
        }
        assertTrue(task.key.all { it == 0.toByte() })
        assertTrue(ids.all { !app.downloads.store.blob(it).exists() })
        val ks = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        assertFalse(ks.containsAlias("veil.download.object.${task.id}"))
    }

    @Test fun ordinaryProgressCannotOverwritePrivateRecordsDuringUnlock() = runBlocking {
        withContext(Dispatchers.IO) { VaultCrypto.ensureKeys() }
        withContext(Dispatchers.Main) {
            app.vault.destroy()
            assertTrue(app.vault.setCode("", "fixture-concurrent-code"))
            assertTrue(app.vault.unlock("fixture-concurrent-code")); app.downloads.privateOpened()
        }
        val private = enqueue("bytes/100000/retained-private.bin", true); done(private)
        withContext(Dispatchers.Main) { app.lockVault() }
        server.throttle = true; server.throttleMs = 20
        val normal = enqueue("bytes/67108864/normal-progress.bin")
        withTimeout(30_000) { while (normal.received < CryptoFile.EXTENT) delay(50) }
        withContext(Dispatchers.Main) { assertTrue(app.vault.unlock("fixture-concurrent-code")) }
        val before = normal.received
        // Exercise progress checkpoints while the private catalogue has not finished loading.
        withTimeout(30_000) { while (normal.received <= before) delay(50) }
        withContext(Dispatchers.Main) { app.downloads.privateOpened() }
        withTimeout(15_000) { while (withContext(Dispatchers.Main) { app.downloads.tasks.none { it.id == private.id } }) delay(50) }
        assertEquals(100000L, withContext(Dispatchers.Main) { app.downloads.tasks.single { it.id == private.id }.received })
        withContext(Dispatchers.Main) { app.lockVault(); app.vault.destroy() }
    }

    @Test fun backgroundDownloadNotificationHidesNamesAndSources() = runBlocking {
        if (android.os.Build.VERSION.SDK_INT >= 33) instrumentation.uiAutomation.grantRuntimePermission(
            "app.veil", android.Manifest.permission.POST_NOTIFICATIONS)
        withContext(Dispatchers.Main) { app.prefs.autoClear = false }
        server.throttle = true
        server.throttleMs = 20
        val task = enqueue("bytes/67108864/private-filename.bin")
        val manager = activity.getSystemService(android.app.NotificationManager::class.java)
        val notification = withTimeout(15_000) {
            while (true) {
                manager.activeNotifications.firstOrNull { it.id == 14 }?.let { return@withTimeout it.notification }
                delay(50)
            }
            error("unreachable")
        }
        assertEquals(android.app.Notification.VISIBILITY_SECRET, notification.visibility)
        val text = notification.extras.getCharSequence(android.app.Notification.EXTRA_TITLE).toString()
        assertTrue(text.startsWith("Veil 正在下载"))
        assertFalse(notification.extras.toString().contains("private-filename"))
        assertFalse(notification.extras.toString().contains("127.0.0.1"))
        withTimeout(30_000) { while (withContext(Dispatchers.Main) { task.received == 0L }) delay(50) }
        val before = task.received
        instrumentation.targetContext.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        withTimeout(20_000) { while (withContext(Dispatchers.Main) { task.received <= before }) delay(50) }
        assertTrue(task.active || task.state == DownloadState.COMPLETE)
        server.throttle = false; done(task)
    }

    private suspend fun verifyExport(task: DownloadTask) {
        val file = File(activity.cacheDir, "export-${UUID.randomUUID()}.mp4")
        try {
            withContext(Dispatchers.IO) { Exporter(activity, app.downloads.store).export(task, Uri.fromFile(file)) }
            assertTrue(file.length() > 1000)
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(file.absolutePath)
                val formats = (0 until extractor.trackCount).map(extractor::getTrackFormat)
                assertTrue(formats.any { it.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true })
                assertTrue(formats.any { it.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true })
                assertTrue(formats.maxOf { it.getLong(MediaFormat.KEY_DURATION) } in 500_000L..6_000_000L)
            } finally { extractor.release() }
        } finally { file.delete() }
    }
}
