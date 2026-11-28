package app.veil.browser

import app.veil.TestLanguage
import android.content.Intent
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.veil.MainActivity
import app.veil.VeilApp
import app.veil.core.Engine
import app.veil.download.FixtureServer
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.GeckoSession
import java.io.File

@RunWith(AndroidJUnit4::class)
class RuleSnapshotTest {
    @Test fun restoredRulesStillBlockNormalAndPrivateRequests() = runBlocking<Unit> {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val activity = TestLanguage.startActivity(instrument,Intent(instrument.targetContext,MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val app = (activity.application as VeilApp).state
        val server = FixtureServer(instrument.context.assets)
        server.addPage("page/allowed.js","window.allowed = true;")
        server.type("page/allowed.js","application/javascript")
        server.add("ads.js","window.advertisement = true;".toByteArray())
        server.type("ads.js","application/javascript")
        server.addPage("page/filter-check","""<!doctype html><title>Rule restore fixture</title><h1>Visible content</h1>
            <script src="/page/allowed.js"></script><script src="/ads.js?api_key=fixture&header=1"></script>""")
        try {
            assertTrue(app.prefs.adblock)
            for (private in listOf(false,true)) {
                server.requests.clear()
                val tab = withContext(Dispatchers.Main) { app.browser.newTab("${server.base}/page/filter-check",vault = private) }
                withTimeout(15000) { while (withContext(Dispatchers.Main) { tab.loading || tab.covering }) delay(20) }
                assertTrue("Allowed scripts should load",server.requests.any { it.path == "/page/allowed.js" })
                assertFalse("Restored rules must block in private=$private",server.requests.any { it.path.startsWith("/ads.js") })
            }
        } finally {
            withContext(Dispatchers.Main) { app.browser.closeAll(); activity.finish() }
            server.close()
        }
    }
    @Test fun compiledRulesAreSavedDuringAShortSession() = runBlocking<Unit> {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val activity = TestLanguage.startActivity(instrument,Intent(instrument.targetContext,MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val app = (activity.application as VeilApp).state
        var status: JSONObject? = null
        var invalidAt = 0L
        val session = withContext(Dispatchers.Main) { GeckoSession().also { session ->
            session.contentDelegate = object : GeckoSession.ContentDelegate {
                override fun onTitleChange(session: GeckoSession, title: String?) {
                    if (title?.startsWith("UBO_TIMING:") != true) return
                    status = JSONObject(title.removePrefix("UBO_TIMING:"))
                    if (status?.optBoolean("snapshotReady") == false && invalidAt == 0L) invalidAt = SystemClock.elapsedRealtime()
                }
            }
            session.open(Engine.runtime); session.setActive(true)
        } }
        try {
            withTimeout(20000) { while (withContext(Dispatchers.Main) { Engine.ublock == null }) delay(20) }
            withContext(Dispatchers.Main) {
                val root = requireNotNull(Engine.ublock!!.metaData.optionsPageUrl).substringBeforeLast('/')
                val delay = InstrumentationRegistry.getArguments().getString("rule_snapshot_delay")?.toIntOrNull()
                val query = if (delay != null) "?delay=$delay" else ""
                session.loadUri("$root/veil-startup-test.html$query#invalidate")
            }
            withTimeout(15000) { while (withContext(Dispatchers.Main) { invalidAt == 0L }) delay(20) }
            try {
                withTimeout(8000) { while (withContext(Dispatchers.Main) { status?.optBoolean("snapshotReady") != true }) delay(20) }
            } catch (e: TimeoutCancellationException) { throw AssertionError("Rules were not saved before a short session ends: $status",e) }
            val elapsed = SystemClock.elapsedRealtime()-invalidAt
            assertTrue(status!!.getBoolean("ready"))
            File(activity.getExternalFilesDir(null),"rule-snapshot-timing.json").writeText(status!!.put("savedAfterMs",elapsed).toString(2))
        } finally {
            withContext(Dispatchers.Main) { session.close(); app.browser.closeAll(); activity.finish() }
        }
    }
}
