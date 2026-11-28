package app.veil.browser

import app.veil.TestLanguage
import android.content.Intent
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.veil.MainActivity
import app.veil.VeilApp
import app.veil.core.Search
import app.veil.download.FixtureServer
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class SearchFlowTest {
    @Test fun localColdAndWarmSearchAndShortcutRouting() = runBlocking<Unit> {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val start = SystemClock.elapsedRealtime()
        val activity = TestLanguage.startActivity(instrument,Intent(instrument.targetContext,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val app = (activity.application as VeilApp).state
        val server = FixtureServer(instrument.context.assets)
        server.addPage("page/search","""<!doctype html><title>Search fixture</title><script>fetch('/page/ready'+location.search);</script>""")
        val old = withContext(Dispatchers.Main) { listOf(app.prefs.engineId,app.prefs.customEngines,app.prefs.searchShortcuts) }
        try {
            withContext(Dispatchers.Main) {
                app.prefs.customEngines = JSONArray().put(JSONObject().put("id","fixture").put("name","Fixture").put("template","${server.base}/page/search?q=%s")).toString()
                app.prefs.engineId = "fixture"; app.prefs.searchShortcuts = "{}"
                assertNull(Search.setShortcut(app.prefs,Search.current(app.prefs),"fx"))
            }
            val metrics = JSONObject().put("activityMs",SystemClock.elapsedRealtime()-start)
            for ((label,text) in listOf("first" to "first local query","second" to "second local query","shortcut" to "fx third local query")) {
                val now = SystemClock.elapsedRealtime()
                withContext(Dispatchers.Main) { app.submit(text) }
                val expected = if (label == "shortcut") "third+local+query" else text.replace(' ','+')
                withTimeout(20000) { while (server.requests.none { it.path == "/page/search?q=$expected" }) delay(10) }
                metrics.put(label+"RequestMs",SystemClock.elapsedRealtime()-now)
                withTimeout(20000) { while (server.requests.none { it.path == "/page/ready?q=$expected" }) delay(10) }
                withTimeout(20000) { while (withContext(Dispatchers.Main) { app.browser.current?.loading != false || app.browser.current?.covering != false }) delay(10) }
                metrics.put(label+"LoadedMs",SystemClock.elapsedRealtime()-now)
                assertEquals("fixture",app.prefs.engineId)
            }
            File(activity.getExternalFilesDir(null),"search-timing.json").writeText(metrics.toString())
        } finally {
            withContext(Dispatchers.Main) {
                app.prefs.engineId=old[0];app.prefs.customEngines=old[1];app.prefs.searchShortcuts=old[2]
                app.browser.closeAll();activity.finish()
            }
            server.close()
        }
    }
}
