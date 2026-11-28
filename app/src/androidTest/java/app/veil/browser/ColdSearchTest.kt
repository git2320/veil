package app.veil.browser

import app.veil.TestLanguage
import android.content.Intent
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.veil.MainActivity
import app.veil.VeilApp
import app.veil.download.FixtureServer
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.ProfilerController
import java.io.File

/** Run each timing test in a fresh instrumentation process on the test emulator. */
@RunWith(AndroidJUnit4::class)
class ColdSearchTest {
    @Test fun firstSearchTiming() = runBlocking<Unit> {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        val remote = args.getString("cold_search_remote") == "true"
        val start = SystemClock.elapsedRealtime()
        val activity = TestLanguage.startActivity(instrument,Intent(instrument.targetContext,MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val app = (activity.application as VeilApp).state
        if (args.getString("cold_search_vault") == "prepare") {
            try { withContext(Dispatchers.Default) { assertTrue(app.vault.setCode("","cold-search-fixture-code")) } }
            finally { withContext(Dispatchers.Main) { activity.finish() } }
            return@runBlocking
        }
        val profile = args.getString("cold_search_profile") == "true"
        if (profile) withContext(Dispatchers.Main) {
            ProfilerController.startProfiler(arrayOf("GeckoMain","AndroidUI"),arrayOf("js","stackwalk","java"))
        }
        val server = FixtureServer(instrument.context.assets)
        server.addPage("page/search", """<!doctype html><title>Search fixture</title><h1>Search results</h1><p>A visible first result.</p>""")
        val old = withContext(Dispatchers.Main) { listOf(app.prefs.engineId, app.prefs.customEngines) }
        val metrics = JSONObject().put("activityMs",SystemClock.elapsedRealtime()-start).put("remote",remote)
        try {
            withContext(Dispatchers.Main) {
                val template = args.getString("cold_search_template")
                if (remote && template == null) app.prefs.engineId = "bing"
                else {
                    app.prefs.customEngines = JSONArray().put(JSONObject().put("id","cold-fixture").put("name","Fixture")
                        .put("template",template ?: "${server.base}/page/search?q=%s")).toString()
                    app.prefs.engineId = "cold-fixture"
                }
            }
            delay(args.getString("cold_search_dwell_ms")?.toLongOrNull() ?: 1500L)
            val runs = JSONArray()
            metrics.put("runs", runs)
            val delegates = withContext(Dispatchers.Main) {
                app.browser.current!!.session.let { it.progressDelegate!! to it.contentDelegate!! }
            }
            repeat(2) { index ->
                val run = JSONObject().put("index",index)
                runs.put(run)
                var submitted = 0L
                var paintAt = 0L
                var stopped = false
                var network: JSONObject? = null
                val tab = withContext(Dispatchers.Main) { app.browser.current!! }
                withContext(Dispatchers.Main) {
                    val progress = delegates.first
                    tab.session.progressDelegate = object : GeckoSession.ProgressDelegate by progress {
                        override fun onPageStart(session: GeckoSession, url: String) {
                            if (url != "about:blank") run.put("pageStartMs",SystemClock.elapsedRealtime()-submitted)
                            progress.onPageStart(session,url)
                        }
                        override fun onPageStop(session: GeckoSession, success: Boolean) {
                            progress.onPageStop(session,success)
                            run.put("stopMs",SystemClock.elapsedRealtime()-submitted).put("success",success)
                            stopped = true
                        }
                    }
                    val content = delegates.second
                    tab.session.contentDelegate = object : GeckoSession.ContentDelegate by content {
                        override fun onFirstContentfulPaint(session: GeckoSession) {
                            content.onFirstContentfulPaint(session)
                            paintAt = SystemClock.elapsedRealtime()
                            run.put("paintMs",paintAt-submitted)
                        }
                        override fun onTitleChange(session: GeckoSession, title: String?) {
                            if (title?.startsWith("VEIL_TIMING:") == true) network = JSONObject(title.removePrefix("VEIL_TIMING:"))
                            else content.onTitleChange(session,title)
                        }
                    }
                    submitted = SystemClock.elapsedRealtime()
                    if (profile) ProfilerController.addMarker("ColdSearchSubmit$index")
                    app.submit(if (index == 0) args.getString("cold_search_query") ?: "英语" else "英语 发音")
                }
                withTimeout(45000) { while (withContext(Dispatchers.Main) { paintAt == 0L }) delay(10) }
                withContext(Dispatchers.Main) {
                    run.put("url",tab.url).put("coveringAtPaint",tab.covering)
                    tab.session.loadUri("javascript:void(document.title='VEIL_TIMING:'+JSON.stringify({nav:performance.getEntriesByType('navigation')[0]?.toJSON(),paint:performance.getEntriesByType('paint').map(p=>p.toJSON()),ready:document.readyState}))")
                }
                withTimeout(5000) { while (withContext(Dispatchers.Main) { network == null }) delay(10) }
                run.put("network",network)
                withTimeout(45000) { while (withContext(Dispatchers.Main) { !stopped }) delay(10) }
            }
            val limit = args.getString("cold_search_limit_ms")?.toLongOrNull() ?: 3000L
            assertTrue("First search took ${runs.getJSONObject(0).getLong("paintMs")} ms: $metrics",
                runs.getJSONObject(0).getLong("paintMs") <= limit)
        } finally {
            File(activity.getExternalFilesDir(null),"cold-search-timing.json").writeText(metrics.toString(2))
            if (profile) withContext(Dispatchers.Main) {
                File(activity.getExternalFilesDir(null),"cold-search-profile.json.gz").writeBytes(ProfilerController.stopProfiler().awaitValue())
            }
            withContext(Dispatchers.Main) {
                app.prefs.engineId=old[0]; app.prefs.customEngines=old[1]
                app.browser.closeAll(); activity.finish()
            }
            server.close()
        }
    }
}
