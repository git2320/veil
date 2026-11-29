package app.veil.update

import androidx.test.platform.app.InstrumentationRegistry
import app.veil.BuildConfig
import app.veil.R
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Collections

class UpdateMirrorsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val testContext = InstrumentationRegistry.getInstrumentation().context
    private lateinit var folder: File
    private lateinit var scope: CoroutineScope
    @Before fun setup() { folder = File(context.cacheDir,"mirror-test").apply { mkdirs() }; scope = CoroutineScope(SupervisorJob()+Dispatchers.Main) }
    @After fun cleanup() { scope.cancel(); folder.listFiles()?.forEach { it.delete() }; folder.delete() }
    private fun candidate(name: String = "valid"): Pair<ByteArray,UpdateRelease> {
        val data = testContext.assets.open("update/$name.apk").use { it.readBytes() }
        val code = BuildConfig.VERSION_CODE+1
        val hash = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
        return data to UpdateRelease(code.toLong(),"1.0.$code","https://github.com/xurdinge/veil/releases/download/v1.0.$code/veil.apk",hash,data.size.toLong(),26)
    }
    private fun manifest(r: UpdateRelease) = JSONObject().put("schema",1).put("packageName","app.veil").put("versionCode",r.versionCode)
        .put("versionName",r.versionName).put("url",r.url).put("sha256",r.sha256).put("size",r.size).put("minSdk",r.minSdk).toString()
    private inner class Network(val data: ByteArray,val release: UpdateRelease) : UpdateTransport {
        var offlineApi = false; var malformedProxy = false; var failFastest = false
        var gate: CompletableDeferred<Unit>? = null
        val attempts = Collections.synchronizedList(mutableListOf<String>())
        @Volatile var cancelled = 0
        override suspend fun text(url: String,mirror: UpdateMirror): String {
            if (url.startsWith("https://api.github.com/")) {
                if (offlineApi) throw UpdateHttpFailure(403)
                return JSONObject().put("draft",false).put("prerelease",false).put("tag_name","v${release.versionName}")
                    .put("assets",JSONArray().put(JSONObject().put("name","update.json").put("browser_download_url",release.url.substringBeforeLast('/')+"/update.json"))
                        .put(JSONObject().put("name","veil.apk").put("browser_download_url",release.url).put("size",release.size))).toString()
            }
            if (offlineApi && mirror.id == "direct") throw IOException("Blocked")
            if (malformedProxy && mirror.id == "gh-proxy") return "<html>Not an update</html>"
            if (mirror.id == "ghfast") delay(30)
            return manifest(release)
        }
        override suspend fun probe(release: UpdateRelease,mirror: UpdateMirror) = when (mirror.id) {
            "gh-proxy" -> MirrorMeasurement(200,2_000_000)
            "ghfast" -> MirrorMeasurement(50,1_000_000)
            else -> MirrorMeasurement(10,100_000)
        }
        override suspend fun download(release: UpdateRelease,target: File,mirror: UpdateMirror,progress: suspend (Long) -> Unit) {
            attempts += mirror.id
            target.writeBytes(data.take(100).toByteArray()); progress(minOf(100L,data.size.toLong()))
            if (failFastest && mirror.id == "gh-proxy") throw IOException("Connection interrupted")
            try { gate?.await() } catch (e: CancellationException) { cancelled++; throw e }
            target.writeBytes(data); progress(data.size.toLong())
        }
    }
    private suspend fun await(condition: () -> Boolean) = withTimeout(15000) { while (!withContext(Dispatchers.Main) { condition() }) delay(20) }

    @Test fun autoMeasuresThroughputAndRetriesFromZeroWithoutMixingFiles() = runBlocking<Unit> {
        val (data,r) = candidate(); val network = Network(data,r).apply { failFastest = true }
        val source = GitHubUpdateSource(http = network); val file = File(folder,"download.apk"); val progress = mutableListOf<Long>()
        source.download(r,file) { progress += it }
        assertEquals(listOf("gh-proxy","ghfast"),network.attempts)
        assertEquals("ghfast",source.mirrors.activeMirror?.id)
        assertArrayEquals(data,file.readBytes()); assertEquals(r.size,progress.last()); assertEquals(2,progress.count { it == 0L })
    }
    @Test fun blockedApiAndMalformedMirrorMetadataStillFindAValidRelease() = runBlocking<Unit> {
        val (data,r) = candidate(); val network = Network(data,r).apply { offlineApi = true; malformedProxy = true }
        val source = GitHubUpdateSource(http = network)
        assertEquals(r,source.latest())
    }
    @Test fun matchingMirrorHashesCannotBypassPackageAndSignerVerification() = runBlocking<Unit> {
        for (name in listOf("wrong-signer","wrong-package","valid")) {
            val (data,r) = candidate(name); val network = Network(data,r)
            val updater = withContext(Dispatchers.Main) { AppUpdater(context,scope,GitHubUpdateSource(http = network)) }
            withContext(Dispatchers.Main) { updater.check() }; await { updater.stage == UpdateStage.AVAILABLE }
            withContext(Dispatchers.Main) { updater.download() }; await { updater.stage in listOf(UpdateStage.READY,UpdateStage.FAILED) }
            if (name == "valid") assertEquals(UpdateStage.READY,updater.stage)
            else { assertEquals(UpdateStage.FAILED,updater.stage); assertEquals(R.string.update_verification_failed,updater.error) }
        }
    }
    @Test fun cancellationStopsTheCurrentMirrorAndCleansPartialFiles() = runBlocking<Unit> {
        val (data,r) = candidate(); val network = Network(data,r).apply { gate = CompletableDeferred() }
        val updater = withContext(Dispatchers.Main) { AppUpdater(context,scope,GitHubUpdateSource(http = network)) }
        withContext(Dispatchers.Main) { updater.check() }; await { updater.stage == UpdateStage.AVAILABLE }
        withContext(Dispatchers.Main) { updater.download() }; await { updater.received > 0 }
        withContext(Dispatchers.Main) { updater.cancel() }
        await { network.cancelled == 1 && File(context.cacheDir,"updates").listFiles().orEmpty().none { it.extension == "part" } }
        assertEquals(1,network.attempts.size); assertEquals(UpdateStage.AVAILABLE,updater.stage)
    }
    @Test fun manualSelectionStaysOnTheChosenRoute() = runBlocking<Unit> {
        val (data,r) = candidate(); val network = Network(data,r).apply { failFastest = true }
        val source = GitHubUpdateSource(http = network)
        source.mirrors.select("gh-proxy")
        try { source.download(r,File(folder,"manual.apk")) {}; fail("Manual mode must preserve the chosen route") }
        catch (_: IOException) {}
        assertEquals(listOf("gh-proxy"),network.attempts)
    }
    @Test fun realMirrorsCanUpdateWhenDirectGitHubIsBlocked() = runBlocking<Unit> {
        val args = InstrumentationRegistry.getArguments()
        if (args.getString("live_mirrors") != "true") return@runBlocking
        val real = UpdateHttp()
        val blocked = object : UpdateTransport {
            private fun route(mirror: UpdateMirror) { if (mirror.id == "direct") throw IOException("Direct route disabled by the fixture") }
            override suspend fun text(url: String,mirror: UpdateMirror): String { route(mirror); return real.text(url,mirror) }
            override suspend fun probe(release: UpdateRelease,mirror: UpdateMirror): MirrorMeasurement { route(mirror); return real.probe(release,mirror) }
            override suspend fun download(release: UpdateRelease,target: File,mirror: UpdateMirror,progress: suspend (Long) -> Unit) {
                route(mirror); real.download(release,target,mirror,progress)
            }
        }
        val source = GitHubUpdateSource(http = blocked)
        val r = withTimeout(45000) { source.latest() }
        val target = File(folder,"real-mirror.apk"); var received = 0L
        withTimeout(180000) { source.download(r,target) { received = it } }
        assertEquals(r.size,received); assertEquals(r.size,target.length())
        assertNotEquals("direct",source.mirrors.activeMirror?.id)
        android.util.Log.i("VeilMirrorSmoke","Verified ${r.versionName}, ${r.size} bytes from ${source.mirrors.activeMirror?.host}")
    }
}
