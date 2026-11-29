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
import app.veil.R
import app.veil.core.AppLanguage
import app.veil.core.Engine
import app.veil.core.MenuLayout
import app.veil.core.Prefs
import app.veil.core.tr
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
            app.settingsOpen = false; app.menuOpen = false; app.editing = false; app.browser.closeAll(); app.applyAppearance()
        }
        await { Engine.helper != null }
    }
    @After fun cleanup() = runBlocking<Unit> {
        withContext(Dispatchers.Main) {
            app.settingsOpen = false; app.menuOpen = false; app.editing = false; app.browser.requests.clear(); app.browser.closeAll()
            app.prefs.eink = saved["eink"] as? Boolean ?: false
            app.prefs.einkBinary = saved["eink_binary"] as? Boolean ?: false
            app.prefs.einkContrast = saved["eink_contrast"] as? Boolean ?: true
            app.prefs.interfaceStyle = saved["interface_style"] as? Int ?: 0
            app.prefs.theme = saved["theme"] as? Int ?: 0
            app.prefs.autoClear = saved["auto_clear"] as? Boolean ?: false
            app.prefs.noScreenshots = saved["no_screenshots"] as? Boolean ?: false
            app.prefs.engineId = saved["engine"] as? String ?: "yandex"
            app.applyAppearance(); activity.finish()
        }
        server.close(); frame.close()
    }
    private suspend fun await(condition: () -> Boolean) = withTimeout(30000) {
        while (!withContext(Dispatchers.Main) { condition() }) delay(50)
    }
    private fun browserView(view: View): View? = if (view is VeilGeckoView) view else if (view is ViewGroup)
        (0 until view.childCount).firstNotNullOfOrNull { browserView(view.getChildAt(it)) } else null

    private fun node(matches: (android.view.accessibility.AccessibilityNodeInfo) -> Boolean): android.view.accessibility.AccessibilityNodeInfo? {
        if (android.os.Build.VERSION.SDK_INT >= 33) instrument.uiAutomation.clearCache()
        fun visit(node: android.view.accessibility.AccessibilityNodeInfo?): android.view.accessibility.AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.isVisibleToUser && matches(node)) return node
            return (0 until node.childCount).firstNotNullOfOrNull { visit(node.getChild(it)) }
        }
        return visit(instrument.uiAutomation.rootInActiveWindow)
    }
    private fun touch(node: android.view.accessibility.AccessibilityNodeInfo) {
        val bounds = Rect().also { node.getBoundsInScreen(it) }
        val now = android.os.SystemClock.uptimeMillis()
        for (action in listOf(android.view.MotionEvent.ACTION_DOWN,android.view.MotionEvent.ACTION_UP)) {
            val event = android.view.MotionEvent.obtain(now,android.os.SystemClock.uptimeMillis(),action,bounds.exactCenterX(),bounds.exactCenterY(),0)
            try { assertTrue(instrument.uiAutomation.injectInputEvent(event,true)) } finally { event.recycle() }
        }
    }
    private suspend fun assertVisiblePage(name: String,twoColors: Boolean) {
        if (twoColors) assertEquals(0,pixels(name,true)) else delay(1000)
        val bitmap = instrument.uiAutomation.takeScreenshot() ?: error("No screenshot")
        val rect = withContext(Dispatchers.Main) {
            val view = browserView(activity.window.decorView)!!
            val position = IntArray(2); view.getLocationOnScreen(position)
            Rect(position[0],position[1],position[0]+view.width,position[1]+view.height)
        }
        var black = 0; var white = 0
        val row = IntArray(rect.width())
        for (y in rect.top until rect.bottom) {
            bitmap.getPixels(row,0,row.size,rect.left,y,row.size,1)
            black += row.count { it and 0xffffff == 0 }
            white += row.count { it and 0xffffff == 0xffffff }
        }
        bitmap.recycle()
        assertTrue("The search result became a solid page: black=$black white=$white",black > 1000 && white > 1000)
    }
    @Test fun webContrastDoesNotForceSiteStylesOrBlockTouch() = runBlocking<Unit> {
        server.addPage("page/contrast","""<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1"><title>Contrast fixture</title>
            <body style="background:rgb(20,150,220);color:rgb(230,80,30);font:32px sans-serif"><h1>Readable result</h1>
            <button style="font:32px sans-serif;padding:32px;background:rgb(40,220,80)" onclick="document.title='Touched'">Touch result</button>
            <canvas id="colors" width="320" height="320"></canvas><script>let c=document.getElementById('colors').getContext('2d');c.fillStyle='#4c8';c.fillRect(0,0,320,320)</script></body>""")
        withContext(Dispatchers.Main) { app.prefs.eink = true; app.prefs.einkContrast = true; app.prefs.einkBinary = false; app.applyAppearance() }
        val tab = withContext(Dispatchers.Main) { app.browser.newTab("${server.base}/page/contrast") }
        await { !tab.loading && !tab.covering }
        val session = tab.session
        withContext(Dispatchers.Main) { session.loadUri("javascript:void(document.title='InkState:'+JSON.stringify({forced:matchMedia('(forced-colors: active)').matches,background:getComputedStyle(document.body).backgroundColor}))") }
        await { tab.title.startsWith("InkState:") }
        val state = JSONObject(tab.title.removePrefix("InkState:"))
        assertFalse("E-ink must not activate site-specific forced-colors layouts",state.getBoolean("forced"))
        assertEquals("rgb(20, 150, 220)",state.getString("background"))
        delay(600)
        fun coloredPixels(): Int {
            val image = instrument.uiAutomation.takeScreenshot() ?: error("No screenshot")
            val position = IntArray(2)
            val rect = Rect()
            instrument.runOnMainSync {
                val view = browserView(activity.window.decorView)!!; view.getLocationOnScreen(position)
                rect.set(position[0]+2,position[1]+2,position[0]+view.width-2,position[1]+view.height-2)
            }
            var count = 0
            val row = IntArray(rect.width())
            for (y in rect.top until rect.bottom) {
                image.getPixels(row,0,row.size,rect.left,y,row.size,1)
                count += row.count { color -> val r = color shr 16 and 255; val g = color shr 8 and 255; val b = color and 255; maxOf(r,g,b)-minOf(r,g,b) > 1 }
            }
            image.recycle(); return count
        }
        assertEquals("High contrast must include canvas and images",0,coloredPixels())
        await { node { it.text?.toString() == "Touch result" } != null }
        touch(node { it.text?.toString() == "Touch result" }!!); await { tab.title == "Touched" }
        withContext(Dispatchers.Main) { app.prefs.einkContrast = false; app.applyAppearance() }
        delay(600)
        assertTrue("Turning contrast off restores original colors",coloredPixels() > 10000)
        withContext(Dispatchers.Main) { assertSame(session,tab.session); assertTrue(session.isOpen) }
    }
    @Test fun searchingFromHomeKeepsPageAndTouchResponsiveInBothThemes() = runBlocking<Unit> {
        Assume.assumeTrue(BinaryDisplay.supported)
        server.addPage("page/search","""<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1"><title>Search result</title>
            <body style="background:white;color:black;font:32px sans-serif"><h1>Search result</h1>
            <button style="font:32px sans-serif;padding:32px" onclick="document.title='Touched'">Touch result</button><input placeholder="Web input"></body>""")
        for (twoColors in listOf(false,true)) for (dark in listOf(false,true)) {
            withContext(Dispatchers.Main) {
                app.browser.current?.let { app.browser.goHome(it) }
                app.prefs.theme = if (dark) 2 else 1; app.prefs.eink = true; app.prefs.einkBinary = twoColors
                app.prefs.einkContrast = true; app.applyAppearance()
            }
            await { node { it.contentDescription?.toString() == tr(R.string.ui_search_or_enter_address) } != null }
            touch(node { it.contentDescription?.toString() == tr(R.string.ui_search_or_enter_address) }!!)
            await { app.editing && node { it.className?.toString() == "android.widget.EditText" } != null }
            val field = node { it.className?.toString() == "android.widget.EditText" }!!
            val args = android.os.Bundle().apply { putCharSequence(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,"${server.base}/page/search?q=ink") }
            assertTrue(field.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_TEXT,args))
            await { node { it.contentDescription?.toString() == tr(R.string.ui_go) } != null }
            delay(700)
            touch(node { it.contentDescription?.toString() == tr(R.string.ui_go) }!!)
            await { !app.editing && app.browser.current?.let { !it.loading && !it.covering && it.title == "Search result" } == true }
            assertVisiblePage("search-$twoColors-$dark",twoColors)
            await { node { it.text?.toString() == "Touch result" } != null }
            touch(node { it.text?.toString() == "Touch result" }!!)
            await { app.browser.current?.title == "Touched" }
        }
    }
    @Test fun disabledHomeMenuActionsRemainVisibleInTwoColors() = runBlocking<Unit> {
        Assume.assumeTrue(BinaryDisplay.supported)
        val previous = app.menu.layout
        try {
            withContext(Dispatchers.Main) { app.menu.change(MenuLayout.defaults()); app.prefs.menuLabels = true }
            for (dark in listOf(false,true)) {
                withContext(Dispatchers.Main) {
                    app.menuOpen = false; app.prefs.eink = true; app.prefs.einkBinary = true
                    app.prefs.theme = if (dark) 2 else 1; app.menuOpen = true; app.applyAppearance()
                }
                await { node { it.contentDescription?.toString() == tr(R.string.ui_reload) } != null }
                delay(500)
                val item = node { it.contentDescription?.toString() == tr(R.string.ui_reload) }!!
                val bounds = Rect().also { item.getBoundsInScreen(it) }
                val bitmap = instrument.uiAutomation.takeScreenshot() ?: error("No screenshot")
                var ink = 0
                for (y in bounds.top+8 until bounds.bottom-8) for (x in bounds.left+8 until bounds.right-8) {
                    if ((bitmap.getPixel(x,y) and 0xffffff) == (if (dark) 0xffffff else 0)) ink++
                }
                bitmap.recycle()
                assertTrue("Disabled menu icon and label vanished: ink=$ink, dark=$dark",ink > 100)
            }
        } finally {
            withContext(Dispatchers.Main) { app.menuOpen = false; app.menu.change(previous); app.menu.finish(); app.prefs.menuLabels = saved["menu_labels"] as? Boolean ?: true }
        }
    }
    @Test fun menuShortcutTogglesEinkWithoutReplacingTheSessionOrItsPreferences() = runBlocking<Unit> {
        server.addPage("page/menu-ink","<!doctype html><title>Kept session</title><h1>Kept session</h1>")
        val tab = withContext(Dispatchers.Main) { app.browser.newTab("${server.base}/page/menu-ink") }
        await { !tab.loading && !tab.covering }
        val previous = app.menu.layout; val session = tab.session
        try {
            for (style in listOf(0,1)) for (dark in listOf(false,true)) {
                withContext(Dispatchers.Main) {
                    app.menuOpen = false; app.menu.change(MenuLayout.defaults()); app.prefs.interfaceStyle = style
                    app.prefs.theme = if (dark) 2 else 1; app.prefs.eink = false; app.prefs.einkBinary = true
                    app.menuOpen = true; app.applyAppearance()
                }
                await { node { it.contentDescription?.toString() == tr(R.string.ui_page_of,"2","2") } != null }
                touch(node { it.contentDescription?.toString() == tr(R.string.ui_page_of,"2","2") }!!)
                await { node { it.contentDescription?.toString() == tr(R.string.eink_mode) } != null }
                delay(400)
                touch(node { it.contentDescription?.toString() == tr(R.string.eink_mode) }!!)
                await { app.prefs.eink }
                assertTrue(app.menuOpen); assertTrue(app.prefs.einkBinary); assertTrue(app.prefs.einkPromptSeen)
                assertTrue(Prefs(activity).eink)
                withContext(Dispatchers.Main) { assertSame(session,tab.session); assertTrue(session.isOpen) }
                delay(300)
                touch(node { it.contentDescription?.toString() == tr(R.string.eink_mode) }!!)
                await { !app.prefs.eink }
                assertTrue(app.prefs.einkBinary); assertSame(session,tab.session)
            }
        } finally {
            withContext(Dispatchers.Main) { app.menuOpen = false; app.menu.change(previous); app.menu.finish(); app.prefs.einkPromptSeen = saved["eink_prompt_seen"] as? Boolean ?: false }
        }
    }
    @Test fun liveSearchAfterEnablingEinkInSettings() = runBlocking<Unit> {
        if (androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("live_search") != "true") return@runBlocking
        withContext(Dispatchers.Main) {
            app.prefs.interfaceStyle = 1; app.prefs.theme = 1; app.prefs.einkBinary = false; app.prefs.einkContrast = true; app.prefs.engineId = "bing"
            app.settingsOpen = true; app.settingsPage = SettingsPage.APPEARANCE; app.applyAppearance()
        }
        await {
            if (node { it.contentDescription?.toString() == tr(R.string.eink_mode) } != null) true else {
                node { it.isScrollable }?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD); false
            }
        }
        touch(node { it.contentDescription?.toString() == tr(R.string.eink_mode) }!!)
        await { app.prefs.eink }
        instrument.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        await { app.settingsPage == null }
        instrument.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        await { !app.settingsOpen }
        await { node { it.contentDescription?.toString() == tr(R.string.ui_search_or_enter_address) } != null }
        touch(node { it.contentDescription?.toString() == tr(R.string.ui_search_or_enter_address) }!!)
        await { node { it.className?.toString() == "android.widget.EditText" } != null }
        val args = android.os.Bundle().apply { putCharSequence(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,"veil browser") }
        assertTrue(node { it.className?.toString() == "android.widget.EditText" }!!.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_TEXT,args))
        await { node { it.contentDescription?.toString() == tr(R.string.ui_go) } != null }
        delay(700) // Let the system keyboard finish moving the native address row.
        touch(node { it.contentDescription?.toString() == tr(R.string.ui_go) }!!)
        await { !app.editing && app.browser.current?.home == false }
        for (index in 1..4) {
            delay(3000)
            val folder = File(activity.getExternalFilesDir(null),"binary-display").apply { mkdirs() }
            instrument.uiAutomation.takeScreenshot()?.let { image ->
                File(folder,"live-search-$index.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG,100,it) }; image.recycle()
            }
            println("Search sample $index: loading=${app.browser.current?.loading} covering=${app.browser.current?.covering} home=${app.browser.current?.home} shield=${app.shield} editor=${app.editing} menu=${node { it.contentDescription?.toString() == tr(R.string.ui_menu) } != null}")
        }
        touch(node { it.contentDescription?.toString() == tr(R.string.ui_menu) } ?: error("Menu disappeared"))
        await { app.menuOpen }
    }

    private suspend fun pixels(name: String,webOnly: Boolean): Int {
        if (app.prefs.eink && app.prefs.einkBinary && BinaryDisplay.supported) await {
            fun texture(view: View): Boolean = view is android.view.TextureView || view is ViewGroup &&
                (0 until view.childCount).any { texture(view.getChildAt(it)) }
            browserView(activity.window.decorView)?.let(::texture) == true
        }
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
