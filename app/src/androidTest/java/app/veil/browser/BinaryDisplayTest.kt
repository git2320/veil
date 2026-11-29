package app.veil.browser

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry
import app.veil.MainActivity
import app.veil.VeilApp
import app.veil.AppState
import app.veil.core.AppLanguage
import app.veil.core.Engine
import app.veil.download.FixtureServer
import app.veil.ui.SettingsPage
import app.veil.ui.theme.BinaryDisplay
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import java.io.File

/** Audits final rendered pixels, including cross-origin frames and canvas/image content. */
class BinaryDisplayTest {
    private val instrument = InstrumentationRegistry.getInstrumentation()
    private lateinit var activity: MainActivity
    private lateinit var app: AppState
    private lateinit var server: FixtureServer
    private lateinit var frame: FixtureServer
    private lateinit var saved: Map<String,*>

    @Before fun setup() = runBlocking<Unit> {
        assertTrue(android.os.Build.MODEL.contains("sdk",true))
        saved = instrument.targetContext.getSharedPreferences("veil",0).all
        server = FixtureServer(instrument.context.assets); frame = FixtureServer(instrument.context.assets)
        activity = instrument.startActivitySync(Intent(instrument.targetContext,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        app = (activity.application as VeilApp).state
        withContext(Dispatchers.Main) {
            app.prefs.autoClear = false; app.prefs.noScreenshots = false
            app.prefs.eink = false; app.prefs.einkBinary = false; app.prefs.einkContrast = false
            app.prefs.interfaceStyle = 0; app.prefs.theme = 1
            app.settingsOpen = false; app.menuOpen = false; app.browser.closeAll(); app.applyAppearance()
        }
        await { Engine.helper != null }
    }
    @After fun cleanup() = runBlocking<Unit> {
        withContext(Dispatchers.Main) {
            app.settingsOpen = false; app.menuOpen = false; app.browser.requests.clear(); app.browser.closeAll()
            app.prefs.eink = saved["eink"] as? Boolean ?: false
            app.prefs.einkBinary = saved["eink_binary"] as? Boolean ?: false
            app.prefs.einkContrast = saved["eink_contrast"] as? Boolean ?: true
            app.prefs.interfaceStyle = saved["interface_style"] as? Int ?: 0
            app.prefs.theme = saved["theme"] as? Int ?: 0
            app.prefs.autoClear = saved["auto_clear"] as? Boolean ?: false
            app.prefs.noScreenshots = saved["no_screenshots"] as? Boolean ?: false
            app.applyAppearance(); activity.finish()
        }
        server.close(); frame.close()
    }
    private suspend fun await(condition: () -> Boolean) = withTimeout(30000) {
        while (!withContext(Dispatchers.Main) { condition() }) delay(50)
    }
    private fun browserView(view: View): View? = if (view is VeilGeckoView) view else if (view is ViewGroup)
        (0 until view.childCount).firstNotNullOfOrNull { browserView(view.getChildAt(it)) } else null

    private suspend fun pixels(name: String,webOnly: Boolean): Int {
        delay(1000); instrument.waitForIdleSync()
        val bitmap = instrument.uiAutomation.takeScreenshot() ?: error("No screenshot")
        val rect = withContext(Dispatchers.Main) {
            if (webOnly) {
                val view = browserView(activity.window.decorView) ?: error("No browser view")
                val xy = IntArray(2); view.getLocationOnScreen(xy)
                Rect(xy[0]+2,xy[1]+2,xy[0]+view.width-2,xy[1]+view.height-2)
            } else {
                val insets = ViewCompat.getRootWindowInsets(activity.window.decorView)!!.getInsets(WindowInsetsCompat.Type.systemBars())
                Rect(2,insets.top+2,bitmap.width-2,bitmap.height-insets.bottom-2)
            }
        }
        val folder = File(activity.getExternalFilesDir(null),"binary-display").apply { mkdirs() }
        File(folder,"$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
        val row = IntArray(rect.width()); var other = 0
        for (y in rect.top until rect.bottom) {
            bitmap.getPixels(row,0,row.size,rect.left,y,row.size,1)
            other += row.count { val rgb = it and 0xffffff; rgb != 0 && rgb != 0xffffff }
        }
        bitmap.recycle(); return other
    }
    @Test fun wholeWindowAndWebContentUseExactlyTwoColorsWithoutReloading() = runBlocking<Unit> {
        Assume.assumeTrue(BinaryDisplay.supported)
        frame.addPage("page/frame","<body style='background:linear-gradient(90deg,red,blue)'>Cross-origin frame</body>")
        server.addPage("page/binary","""<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1">
            <style>body{margin:0;background:linear-gradient(45deg,#f60,#39c);font:24px sans-serif}header{position:fixed;top:0;background:#ac2}canvas{width:100%;height:280px}iframe{width:100%;height:180px}</style>
            <header>Fixed header</header><h1>Two colors</h1><input value="Kept value"><canvas id="colors" width="256" height="256"></canvas>
            <iframe src="${frame.base}/page/frame"></iframe><script>window.fixture=37;document.cookie='binary=kept;path=/';let c=document.getElementById('colors').getContext('2d');let g=c.createLinearGradient(0,0,256,256);g.addColorStop(0,'yellow');g.addColorStop(1,'purple');c.fillStyle=g;c.fillRect(0,0,256,256);</script>""")
        val tab = withContext(Dispatchers.Main) { app.browser.newTab("${server.base}/page/binary") }
        await { !tab.loading && !tab.covering }
        assertTrue("The fixture must contain colored pixels",pixels("original",true) > 10000)
        withContext(Dispatchers.Main) { tab.session.loadUri("javascript:void(window.fixture=91,document.querySelector('input').value='Edited value',document.title='ready91')") }
        await { tab.title == "ready91" }
        val session = tab.session
        for (dark in listOf(false,true)) {
            withContext(Dispatchers.Main) { app.prefs.eink = true; app.prefs.einkBinary = true; app.prefs.theme = if (dark) 2 else 1; app.applyAppearance() }
            assertEquals("Web rendering must contain only black and white",0,pixels("web-$dark",true))
            if (!dark) {
                val root = activity.window.decorView
                val release = withContext(Dispatchers.Main) {
                    if (android.os.Build.VERSION.SDK_INT >= 31) root.setRenderEffect(null)
                    BinaryDisplay.attachLegacy(root)
                }
                try { assertEquals("The older Android renderer must also produce two colors",0,pixels("legacy",true)) }
                finally { withContext(Dispatchers.Main) { release(); BinaryDisplay.attach(root) } }
            }
            withContext(Dispatchers.Main) { app.settingsOpen = true; app.settingsPage = SettingsPage.EINK }
            assertEquals("Native controls must contain only black and white",0,pixels("settings-$dark",false))
            withContext(Dispatchers.Main) { app.settingsOpen = false; app.menuOpen = true }
            assertEquals("Sheets must contain only black and white",0,pixels("menu-$dark",false))
            withContext(Dispatchers.Main) { app.menuOpen = false }
        }
        withContext(Dispatchers.Main) { app.prefs.eink = false; app.applyAppearance() }
        assertTrue("Leaving e-ink mode restores colors while retaining its preference",pixels("ink-disabled",true) > 10000)
        withContext(Dispatchers.Main) { app.prefs.eink = true; app.applyAppearance() }
        assertEquals("The saved binary preference becomes active again",0,pixels("ink-enabled-again",true))
        withContext(Dispatchers.Main) { app.prefs.einkBinary = false; app.applyAppearance() }
        assertTrue("Turning the mode off must restore colors",pixels("restored",true) > 10000)
        withContext(Dispatchers.Main) { assertSame(session,tab.session); assertTrue(session.isOpen)
            tab.session.loadUri("javascript:void(document.title=JSON.stringify({value:window.fixture,cookie:document.cookie,input:document.querySelector('input').value}))") }
        await { tab.title.startsWith("{\"value\":") }
        val state = JSONObject(tab.title)
        assertEquals(91,state.getInt("value")); assertEquals("Edited value",state.getString("input")); assertTrue(state.getString("cookie").contains("binary=kept"))
    }
}
