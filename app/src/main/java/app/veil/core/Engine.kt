package app.veil.core

import app.veil.R
import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.veil.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoPreferenceController
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.StorageController
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController

/**
 * Owns the single GeckoRuntime. All privacy settings are applied here, once, at start.
 * Created lazily from the Activity: GeckoView child processes also run Application.onCreate.
 */
object Engine {
    private lateinit var appContext: Context
    private const val TAG = "VeilEngine"
    const val UBO_ID = "uBlock0@raymondhill.net"
    private const val UBO_URI = "resource://android/assets/extensions/ublock/"

    data class Doh(val name: String, val uri: String)

    val DOH_PROVIDERS get() = listOf(
        Doh(tr(R.string.ui_off), ""),
        Doh(tr(R.string.ui_alidns), "https://dns.alidns.com/dns-query"),
        Doh("DNSPod", "https://doh.pub/dns-query"),
        Doh("Cloudflare", "https://mozilla.cloudflare-dns.com/dns-query"),
    )

    lateinit var runtime: GeckoRuntime
        private set

    /** The built-in uBlock Origin, once installed. */
    var ublock by mutableStateOf<WebExtension?>(null)
        private set
    private val uboListeners = mutableListOf<(WebExtension) -> Unit>()

    val isReady get() = ::runtime.isInitialized

    fun init(context: Context, prefs: Prefs) {
        if (isReady) return
        appContext = context.applicationContext
        val settings = GeckoRuntimeSettings.Builder()
            .contentBlocking(contentBlocking(prefs))
            .preferredColorScheme(colorScheme(prefs.theme))
            .allowInsecureConnections(
                if (prefs.httpsStrict) GeckoRuntimeSettings.HTTPS_ONLY else GeckoRuntimeSettings.ALLOW_ALL,
            )
            .globalPrivacyControlEnabled(true)
            .loginAutofillEnabled(false)
            // Keep uBO in the main process. Tested 2026-11-20: with a separate extensions process
            // adblock-tester.com dropped from 100 to 65 points (some requests went unblocked).
            .extensionsProcessEnabled(false)
            .translationsOfferPopup(false)
            .webManifest(false)
            .remoteDebuggingEnabled(false)
            .aboutConfigEnabled(false)
            .extensionsWebAPIEnabled(false)
            .consoleOutput(BuildConfig.DEBUG)
            .inputAutoZoomEnabled(false)
            .also { b ->
                val doh = DOH_PROVIDERS.getOrNull(prefs.doh)
                if (doh != null && doh.uri.isNotEmpty()) {
                    b.trustedRecursiveResolverMode(GeckoRuntimeSettings.TRR_MODE_FIRST)
                    b.trustedRecursiveResolverUri(doh.uri)
                }
            }
            .build()
        runtime = GeckoRuntime.create(context.applicationContext, settings)
        runtime.warmUp()
        applyHardeningPrefs()
        applyAppearance(prefs)
        if (prefs.translationMode > 0) enableTranslationDetection()
        clearLeftovers(cookies = !prefs.keepCookies)
        installHelper()
        updateSniffDepth(prefs)
        if (!prefs.adblock) toHelper(JSONObject().put("cmd", "adblock").put("on", false)) { }
        if (prefs.clearSearchCookies) clearSearchCookies(prefs)
        installUblock(prefs)
    }

    private fun contentBlocking(prefs: Prefs): ContentBlocking.Settings =
        ContentBlocking.Settings.Builder()
            // Standard tracking protection: uBO already blocks ads/trackers, and the strict
            // level is known to break embedded video players.
            .antiTracking(ContentBlocking.AntiTracking.DEFAULT or ContentBlocking.AntiTracking.STP)
            .enhancedTrackingProtectionLevel(ContentBlocking.EtpLevel.DEFAULT)
            // Total Cookie Protection: third-party cookies are partitioned per site.
            .cookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS)
            .cookieBehaviorPrivateMode(ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS)
            .queryParameterStrippingEnabled(true)
            .queryParameterStrippingPrivateBrowsingEnabled(true)
            .safeBrowsing(if (prefs.safeBrowsing) ContentBlocking.SafeBrowsing.DEFAULT else ContentBlocking.SafeBrowsing.NONE)
            .build()

    @androidx.annotation.OptIn(org.mozilla.geckoview.ExperimentalGeckoViewApi::class)
    fun enableTranslationDetection() {
        setPref("browser.translations.enable",true) {
            GeckoPreferenceController.setGeckoPref("browser.translations.enable",true,GeckoPreferenceController.PREF_BRANCH_USER)
        }
    }

    /**
     * Gecko prefs with no public API. Each one stops a background connection or a leak.
     * Unknown prefs are logged and skipped.
     */
    @androidx.annotation.OptIn(org.mozilla.geckoview.ExperimentalGeckoViewApi::class)
    private fun applyHardeningPrefs() {
        val bools = mapOf(
            "network.captive-portal-service.enabled" to false,   // detectportal.firefox.com
            "network.connectivity-service.enabled" to false,
            "network.prefetch-next" to false,
            "network.dns.disablePrefetch" to true,
            "network.dns.disablePrefetchFromHTTPS" to true,
            "network.predictor.enabled" to false,
            "browser.send_pings" to false,
            "beacon.enabled" to false,
            "media.peerconnection.ice.default_address_only" to true, // WebRTC: no local IPs
            "media.peerconnection.ice.no_host" to true,
            "dom.security.https_first" to true,
            "dom.security.https_first_pbm" to true,
            "dom.push.enabled" to false,                         // no Mozilla push server connection
            "dom.webnotifications.enabled" to false,
            "dom.disable_open_during_load" to true,              // block popups without a click
            "toolkit.telemetry.enabled" to false,
            "datareporting.healthreport.uploadEnabled" to false,
            "browser.safebrowsing.downloads.remote.enabled" to false,
            "browser.region.update.enabled" to false,
            "extensions.update.enabled" to false,
            "extensions.getAddons.cache.enabled" to false,
            "app.normandy.enabled" to false,
            "browser.cache.disk.enable" to false,
        )
        val ints = mapOf(
            "network.http.speculative-parallel-limit" to 0,
            "security.OCSP.enabled" to 0,                        // OCSP tells the CA which sites you visit
            "security.pki.crlite_mode" to 2,                     // revocation via local CRLite lists instead
            "network.http.referer.XOriginPolicy" to 0,
            "network.http.referer.XOriginTrimmingPolicy" to 2,  // cross-site referer: origin only
        )
        val strings = mapOf(
            "browser.region.network.url" to "",
            "geo.provider.network.url" to "",
        )
        val branch = GeckoPreferenceController.PREF_BRANCH_DEFAULT
        bools.forEach { (k, v) -> setPref(k, v) { GeckoPreferenceController.setGeckoPref(k, v, branch) } }
        ints.forEach { (k, v) -> setPref(k, v) { GeckoPreferenceController.setGeckoPref(k, v, branch) } }
        strings.forEach { (k, v) -> setPref(k, v) { GeckoPreferenceController.setGeckoPref(k, v, branch) } }
    }

    @androidx.annotation.OptIn(org.mozilla.geckoview.ExperimentalGeckoViewApi::class)
    private inline fun setPref(name: String, expected: Any, block: () -> org.mozilla.geckoview.GeckoResult<Void>) {
        runCatching {
            block().accept({
                // Debug builds read each pref back so a renamed/ignored pref shows up in logcat.
                if (BuildConfig.DEBUG) {
                    GeckoPreferenceController.getGeckoPref(name).accept({ p ->
                        val actual = p?.value
                        if (actual != expected) Log.w(TAG, "pref $name = $actual, expected $expected")
                        else Log.d(TAG, "pref $name ok")
                    }, { e -> Log.w(TAG, "pref $name read: ${e?.message}") })
                }
            }, { e -> Log.w(TAG, "pref $name: ${e?.message}") })
        }.onFailure { Log.w(TAG, "pref $name: ${it.message}") }
    }

    /**
     * Wipes caches, HTTP auth and site permissions at every start. Cookies and site storage are
     * wiped too unless you chose to keep them.
     */
    fun clearLeftovers(cookies: Boolean) {
        val flags = StorageController.ClearFlags.ALL_CACHES or
            StorageController.ClearFlags.AUTH_SESSIONS or
            StorageController.ClearFlags.PERMISSIONS
        // DOM_STORAGES is left alone: clearing it also wipes uBO's storage and stalls page loads.
        runtime.storageController.clearData(flags)
        // Cookies go through the helper so search settings cookies survive.
        if (cookies) {
            toHelper(JSONObject().put("cmd", "clearAll")) {
                runtime.storageController.clearData(StorageController.ClearFlags.COOKIES)
            }
        }
    }

    /**
     * Search engines tie queries together (and to you) through their cookies. Dropping them
     * at every start and exit limits that to one session. Signed-in search accounts get signed out.
     */
    fun clearSearchCookies(prefs: Prefs) {
        val domains = Search.cookieDomains(prefs)
        domains.forEach {
            runtime.storageController.clearDataFromBaseDomain(it, StorageController.ClearFlags.DOM_STORAGES)
        }
        // Cookies go through the helper extension: GeckoView itself can only drop all of a site's
        // cookies, which would also erase the engine's own settings (e.g. Yandex's family filter).
        toHelper(JSONObject().put("cmd", "clearSearch").put("domains", JSONArray(domains))) {
            domains.forEach {
                runtime.storageController.clearDataFromBaseDomain(it, StorageController.ClearFlags.COOKIES)
            }
        }
    }

    /** A new private tab: copy the saved settings cookies into the in-memory jar. */
    fun seedPrivateCookies() {
        toHelper(JSONObject().put("cmd", "seedPrivate")) { }
    }

    fun updateBrowserIdentity(prefs: Prefs) {
        toHelper(JSONObject().put("cmd","identitySettings")
            .put("defaultChoice",app.veil.browser.BrowserIdentity.global(prefs).json())
            .put("sites",runCatching { JSONObject(prefs.identitySites) }.getOrDefault(JSONObject()))) { }
    }

    fun updateSniffDepth(prefs: Prefs) {
        toHelper(JSONObject().put("cmd","sniffDepth").put("depth",SniffDepth.from(prefs.sniffDepth).ordinal).put("enabled",prefs.sniffEnabled)) { }
    }

    // ---- helper extension (assets/extensions/veil) ----------------------------------------

    private const val HELPER_ID = "helper@veil.app"
    private const val HELPER_URI = "resource://android/assets/extensions/veil/"
    private var helperPort: WebExtension.Port? = null
    var helper: WebExtension? = null
        private set
    private val helperListeners = mutableListOf<(WebExtension) -> Unit>()

    fun onHelper(ready: (WebExtension) -> Unit) {
        helperListeners += ready
        helper?.let(ready)
    }
    private var helperFailed = false
    private var nextHelperId = 1

    /** Sent but not answered yet. Re-sent if the helper restarts; every command is idempotent. */
    private val helperPending = sortedMapOf<Int, Pair<JSONObject, () -> Unit>>()

    private fun installHelper() {
        val c = runtime.webExtensionController
        c.ensureBuiltIn(HELPER_URI, HELPER_ID)
            // Needed to reach the private (in-memory) cookie jar. Changing it reloads the
            // extension, so only once.
            .then { ext ->
                if (ext!!.metaData.allowedInPrivateBrowsing) GeckoResult.fromValue(ext)
                else c.setAllowedInPrivateBrowsing(ext, true)
            }
            .accept({ ext ->
                if (ext == null) return@accept helperUnavailable()
                helper = ext
                helperListeners.forEach { it(ext) }
                ext.setMessageDelegate(object : WebExtension.MessageDelegate {
                    override fun onConnect(port: WebExtension.Port) {
                        helperPort = port
                        port.setDelegate(object : WebExtension.PortDelegate {
                            override fun onPortMessage(message: Any, port: WebExtension.Port) {
                                if (BuildConfig.DEBUG) Log.d(TAG, "helper: $message")
                                (message as? JSONObject)?.optInt("id")?.let { helperPending.remove(it) }
                            }

                            override fun onDisconnect(port: WebExtension.Port) {
                                if (helperPort === port) helperPort = null
                            }
                        })
                        helperPending.values.forEach { (msg, _) -> port.postMessage(msg) }
                    }
                }, "veil")
            }, { e ->
                Log.e(TAG, "helper install failed", e)
                helperUnavailable()
            })
    }

    /** Without the helper, fall back to GeckoView's coarser clearing (settings cookies go too). */
    private fun helperUnavailable() {
        helperFailed = true
        helperPending.values.forEach { (_, fallback) -> fallback() }
        helperPending.clear()
    }

    /** Sends now, or as soon as the helper has started. [fallback] runs if the helper is missing. */
    private fun toHelper(msg: JSONObject, fallback: () -> Unit) {
        if (helperFailed) return fallback()
        val keep = JSONObject()
        Search.SETTINGS_COOKIES.forEach { (d, names) -> keep.put(d, JSONArray(names)) }
        val id = nextHelperId++
        msg.put("id", id).put("keep", keep)
        helperPending[id] = msg to fallback
        helperPort?.postMessage(msg)
    }

    private fun installUblock(prefs: Prefs) {
        val controller = runtime.webExtensionController
        controller.ensureBuiltIn(UBO_URI, UBO_ID)
            // Changing this permission reloads the extension, so only do it once.
            .then { ext ->
                if (ext!!.metaData.allowedInPrivateBrowsing) org.mozilla.geckoview.GeckoResult.fromValue(ext)
                else controller.setAllowedInPrivateBrowsing(ext, true)
            }
            .then { ext ->
                if (ext != null && !prefs.adblock && ext.metaData.enabled) {
                    controller.disable(ext, WebExtensionController.EnableSource.USER)
                } else {
                    org.mozilla.geckoview.GeckoResult.fromValue(ext)
                }
            }
            .accept({ ext ->
                if (ext != null) {
                    ublock = ext
                    uboListeners.forEach { it(ext) }
                }
            }, { e -> Log.e(TAG, "uBO install failed", e) })
    }

    fun onUblock(listener: (WebExtension) -> Unit) {
        ublock?.let(listener)
        uboListeners += listener
    }

    fun setAdblock(enabled: Boolean) {
        toHelper(JSONObject().put("cmd", "adblock").put("on", enabled)) { }
        val ext = ublock ?: return
        val c = runtime.webExtensionController
        val r = if (enabled) c.enable(ext, WebExtensionController.EnableSource.USER)
        else c.disable(ext, WebExtensionController.EnableSource.USER)
        r.accept { updated -> if (updated != null) ublock = updated }
    }

    fun colorScheme(theme: Int) = when (theme) {
        1 -> GeckoRuntimeSettings.COLOR_SCHEME_LIGHT
        2 -> GeckoRuntimeSettings.COLOR_SCHEME_DARK
        else -> GeckoRuntimeSettings.COLOR_SCHEME_SYSTEM
    }

    fun applyTheme(theme: Int) {
        runtime.settings.setPreferredColorScheme(colorScheme(theme))
    }

    @androidx.annotation.OptIn(org.mozilla.geckoview.ExperimentalGeckoViewApi::class)
    fun applyAppearance(prefs: Prefs) {
        val dark = prefs.theme == 2 || prefs.theme == 0 && appContext.resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES
        val foreground = if (dark) "#FFFFFF" else "#000000"
        val background = if (dark) "#000000" else "#FFFFFF"
        fun pref(name: String,value: Any?) {
            if (value == null) { GeckoPreferenceController.clearGeckoUserPref(name); return }
            when (value) {
                is Boolean -> setPref(name,value) { GeckoPreferenceController.setGeckoPref(name,value,GeckoPreferenceController.PREF_BRANCH_USER) }
                is Int -> setPref(name,value) { GeckoPreferenceController.setGeckoPref(name,value,GeckoPreferenceController.PREF_BRANCH_USER) }
                is String -> setPref(name,value) { GeckoPreferenceController.setGeckoPref(name,value,GeckoPreferenceController.PREF_BRANCH_USER) }
            }
        }
        val contrast = prefs.eink && prefs.einkContrast
        pref("browser.display.document_color_use",if (contrast) 2 else null)
        pref("browser.display.use_system_colors",if (contrast) false else null)
        pref("browser.display.foreground_color",if (contrast) foreground else null)
        pref("browser.display.background_color",if (contrast) background else null)
        pref("browser.anchor_color",if (contrast) foreground else null)
        pref("browser.visited_color",if (contrast) foreground else null)
        pref("ui.prefersReducedMotion",if (prefs.eink && prefs.einkReducedMotion) 1 else null)
        pref("general.smoothScroll",if (prefs.eink && prefs.einkReducedMotion) false else null)
    }

    fun applyHttps(strict: Boolean) {
        runtime.settings.setAllowInsecureConnections(
            if (strict) GeckoRuntimeSettings.HTTPS_ONLY else GeckoRuntimeSettings.ALLOW_ALL,
        )
    }

    fun applySafeBrowsing(on: Boolean) {
        runtime.settings.contentBlocking.setSafeBrowsing(
            if (on) ContentBlocking.SafeBrowsing.DEFAULT else ContentBlocking.SafeBrowsing.NONE,
        )
    }

    fun applyDoh(index: Int) {
        val doh = DOH_PROVIDERS.getOrNull(index) ?: DOH_PROVIDERS[0]
        if (doh.uri.isEmpty()) {
            runtime.settings.setTrustedRecursiveResolverMode(GeckoRuntimeSettings.TRR_MODE_OFF)
        } else {
            runtime.settings.setTrustedRecursiveResolverUri(doh.uri)
            runtime.settings.setTrustedRecursiveResolverMode(GeckoRuntimeSettings.TRR_MODE_FIRST)
        }
    }
}
