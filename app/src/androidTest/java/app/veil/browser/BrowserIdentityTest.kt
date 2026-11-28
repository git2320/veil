package app.veil.browser

import app.veil.TestLanguage
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.veil.MainActivity
import app.veil.VeilApp
import app.veil.AppState
import app.veil.core.Engine
import app.veil.download.FixtureServer
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.net.URLDecoder

@RunWith(AndroidJUnit4::class)
class BrowserIdentityTest {
    private val instrument = InstrumentationRegistry.getInstrumentation()
    private lateinit var app: AppState
    private lateinit var activity: MainActivity
    private lateinit var server: FixtureServer
    private lateinit var old: Triple<String, String, Boolean>

    @Before fun setup() = runBlocking {
        server = FixtureServer(instrument.context.assets)
        val page = """<!doctype html><title>Identity fixture</title><script>
            document.cookie='fixture=source;path=/';
            setTimeout(()=>fetch('/identity?data='+encodeURIComponent(JSON.stringify({ua:navigator.userAgent,platform:navigator.platform,vendor:navigator.vendor,mobile:navigator.userAgentData?.mobile}))),900);
        </script>""".trimIndent()
        server.addPage("page/identity", page)
        activity = TestLanguage.startActivity(instrument,Intent(instrument.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        app = (activity.application as VeilApp).state
        withContext(Dispatchers.Main) {
            old = Triple(app.prefs.browserIdentity, app.prefs.identitySites, app.prefs.autoClear)
            app.prefs.autoClear = true; app.prefs.browserIdentity = "{}"; app.prefs.identitySites = "{}"
            app.browser.closeAll()
        }
        withTimeout(30_000) { while (Engine.helper == null) delay(50) }
    }

    @After fun cleanup() = runBlocking {
        withContext(Dispatchers.Main) {
            app.identitySettings = false; app.identityTab = null
            app.browser.closeAll()
            app.prefs.browserIdentity = old.first; app.prefs.identitySites = old.second; app.prefs.autoClear = old.third
            activity.finish()
        }
        server.close()
    }

    private suspend fun report(after: Int = 0): Pair<JSONObject, Map<String,String>> = withTimeout(15_000) {
        while (true) {
            val matches = server.requests.filter { it.path.startsWith("/identity?data=") }
            if (matches.size > after) {
                val r = matches.last()
                return@withTimeout JSONObject(URLDecoder.decode(r.path.substringAfter("data="), "UTF-8")) to r.headers
            }
            delay(50)
        }
        @Suppress("UNREACHABLE_CODE") error("report")
    }
    private fun reports() = server.requests.count { it.path.startsWith("/identity?data=") }

    @Test fun presetsUpdateRequestAndNavigatorAndUseTheMatchingViewport() = runBlocking<Unit> {
        val tab = withContext(Dispatchers.Main) { app.browser.newTab("${server.base}/page/identity") }
        assertTrue(report().first.getString("ua").contains("Firefox/"))
        for (choice in listOf(AgentChoice("chrome_windows", enhanced = true), AgentChoice("safari_iphone", enhanced = true), AgentChoice("custom", "VeilFixture/1.0", desktop = true), AgentChoice())) {
            val before = reports()
            withContext(Dispatchers.Main) { app.browser.setIdentity(tab,choice) }
            val (navigator, headers) = report(before)
            if (choice.userAgent != null) assertEquals(choice.userAgent, navigator.getString("ua"))
            assertEquals(navigator.getString("ua"),headers["user-agent"])
            assertEquals(choice.isDesktop, withContext(Dispatchers.Main) { tab.desktop })
            if (choice.enhanced) {
                assertEquals(choice.preset.platform,navigator.getString("platform"))
                assertEquals(choice.preset.vendor,navigator.getString("vendor"))
            }
            if (choice.id == "chrome_windows") {
                assertEquals("\"Windows\"",headers["sec-ch-ua-platform"])
                assertEquals("?0",headers["sec-ch-ua-mobile"])
                assertFalse(navigator.getBoolean("mobile"))
                assertEquals("?0",server.requests.last { it.path == "/page/identity" }.headers["sec-ch-ua-mobile"])
            } else assertNull(headers["sec-ch-ua"])
        }
        assertEquals("{}", app.prefs.identitySites)
    }

    @Test fun transientRulesStayInTheirTabAndExactHostAndRememberingIsExplicit() = runBlocking<Unit> {
        val browser = app.browser
        val address = "${server.base}/page/identity"
        val first = withContext(Dispatchers.Main) { browser.newTab(address) }
        report()
        var before = reports()
        withContext(Dispatchers.Main) { browser.setIdentity(first, AgentChoice("chrome_android")) }
        assertTrue(report(before).first.getString("ua").contains("Chrome/"))
        assertEquals("{}", app.prefs.identitySites)
        val second = withContext(Dispatchers.Main) { browser.newTab(address) }
        assertEquals("default",withContext(Dispatchers.Main) { second.identity.id })
        withContext(Dispatchers.Main) { browser.setIdentity(first,AgentChoice("safari_ipad"),remember = true) }
        val remembered = withContext(Dispatchers.Main) { browser.newTab(address) }
        assertEquals("safari_ipad",withContext(Dispatchers.Main) { remembered.identity.id })
        val privateTab = withContext(Dispatchers.Main) { browser.newTab(address,vault = true) }
        assertEquals("default", withContext(Dispatchers.Main) { privateTab.identity.id })
        withContext(Dispatchers.Main) { browser.setIdentity(privateTab,AgentChoice("chrome_windows"),remember = true) }
        assertEquals("safari_ipad",BrowserIdentity.remembered(app.prefs,"127.0.0.1")!!.id)
        withContext(Dispatchers.Main) {
            browser.applyIdentity(first,address.replace("127.0.0.1","localhost"))
            assertEquals("default",first.identity.id)
            browser.applyIdentity(first,address)
            assertEquals("safari_ipad",first.identity.id)
            browser.close(first)
            app.panic()
        }
        assertEquals("{}", app.prefs.identitySites)
    }

    @Test fun globalDefaultAppliesToNewTabsAndIdentitySheetUsesExistingComponents() = runBlocking<Unit> {
        withContext(Dispatchers.Main) { app.browser.setGlobalIdentity(AgentChoice("chrome_android",enhanced = true)) }
        val chrome = withContext(Dispatchers.Main) { app.browser.newTab("${server.base}/page/identity") }
        assertEquals("?1",report().second["sec-ch-ua-mobile"])
        assertEquals("?1",server.requests.first { it.path == "/page/identity" }.headers["sec-ch-ua-mobile"])
        withContext(Dispatchers.Main) { app.browser.close(chrome) }
        val before = reports()
        withContext(Dispatchers.Main) { app.browser.setGlobalIdentity(AgentChoice("firefox_windows")) }
        val tab = withContext(Dispatchers.Main) { app.browser.newTab("${server.base}/page/identity") }
        assertTrue(report(before).first.getString("ua").contains("Windows NT"))
        assertTrue(withContext(Dispatchers.Main) { tab.desktop })
        if (InstrumentationRegistry.getArguments().getString("capture_identity") == "true") {
            val screenshotPolicy = app.prefs.noScreenshots
            try {
                withContext(Dispatchers.Main) { app.prefs.noScreenshots = false; app.identityTab = tab }
                delay(1000)
                val image = instrument.uiAutomation.takeScreenshot()!!
                java.io.File(activity.getExternalFilesDir(null),"identity-sheet.png").outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
                image.recycle()
            } finally { withContext(Dispatchers.Main) { app.prefs.noScreenshots = screenshotPolicy; app.identityTab = null } }
        }
    }
}
