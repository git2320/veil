package app.veil.browser

import app.veil.R
import app.veil.core.tr
import androidx.compose.runtime.*
import app.veil.core.Prefs
import app.veil.core.AppLanguage
import java.util.Locale
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoPreferenceController
import org.mozilla.geckoview.TranslationsController.RuntimeTranslation as Runtime
import org.mozilla.geckoview.TranslationsController.SessionTranslation as Session
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal suspend fun <T> GeckoResult<T>.awaitValue(): T = suspendCancellableCoroutine { continuation ->
    accept({ value -> if (continuation.isActive) { @Suppress("UNCHECKED_CAST") continuation.resume(value as T) } }, { error ->
        if (continuation.isActive) continuation.resumeWithException(error ?: IllegalStateException(tr(R.string.ui_translation_unavailable)))
    })
}

class PageTranslation {
    var source by mutableStateOf("")
    var target by mutableStateOf("")
    var busy by mutableStateOf(false)
    var translated by mutableStateOf(false)
    var offered by mutableStateOf(false)
    var suppressAuto by mutableStateOf(false)
    private var pageUrl = ""
    var error by mutableStateOf<String?>(null)
    fun reset(url: String = "") { if (url != pageUrl) suppressAuto = false; pageUrl = url; source = ""; target = ""; busy = false; translated = false; offered = false; error = null }
    fun attach(session: GeckoSession) {
        session.setTranslationsSessionDelegate(object : Session.Delegate {
            override fun onOfferTranslate(session: GeckoSession) { offered = true }
            override fun onTranslationStateChange(session: GeckoSession, state: Session.TranslationState?) {
                if (state == null) return
                state.detectedLanguages?.docLangTag?.let { source = it }
                if (state.error != null) { error = tr(R.string.ui_translation_failed_try_again); busy = false }
                if (state.hasVisibleChange == true) { translated = true; busy = false; target = state.requestedTranslationPair?.toLanguage.orEmpty() }
            }
        })
    }
}

/** Runtime APIs are called only from an explicit translation action/settings page. */
data class TranslationLanguage(val code: String, val localizedDisplayName: String)
data class TranslationModel(val language: TranslationLanguage, val isDownloaded: Boolean, val size: Long)
data class TranslationDownload(val code: String, val completed: Long = 0, val total: Long = 0) {
    val fraction get() = if (total > 0) (completed.toFloat()/total).coerceIn(0f,1f) else 0f
}
class PageTranslations(private val prefs: Prefs) {
    val commonLanguages = listOf("en","zh-Hans","ja","ko","fr","de","es","ru","pt","ar")
    var tab by mutableStateOf<Tab?>(null)
    var languages by mutableStateOf<List<TranslationLanguage>>(emptyList())
    var targets by mutableStateOf<List<TranslationLanguage>>(emptyList())
    var models by mutableStateOf<List<TranslationModel>>(emptyList())
    var busy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var download by mutableStateOf<TranslationDownload?>(null)
        private set
    val downloadErrors = mutableStateMapOf<String,String>()
    val targetLabel get() = label(prefs.translationTarget)
    fun label(code: String) = when (code) {
        "zh-Hans" -> tr(R.string.ui_simplified_chinese); "zh-Hant" -> tr(R.string.ui_traditional_chinese); "en" -> tr(R.string.ui_english); "ja" -> tr(R.string.ui_japanese); "ko" -> tr(R.string.ui_korean)
        "fr" -> tr(R.string.ui_french); "de" -> tr(R.string.ui_german); "es" -> tr(R.string.ui_spanish); "ru" -> tr(R.string.ui_russian); "pt" -> tr(R.string.ui_portuguese); "ar" -> tr(R.string.ui_arabic)
        else -> Locale.forLanguageTag(code).getDisplayName(AppLanguage.locale).ifBlank { code }
    }
    suspend fun load() {
        busy = true; error = null
        try {
            enableEngine()
            check(Runtime.isTranslationsEngineSupported().awaitValue() == true) { tr(R.string.ui_on_device_translation_is_not_supported_on_this_device) }
            val support = kotlinx.coroutines.withTimeout(30000) { Runtime.listSupportedLanguages().awaitValue() }
            languages = support.fromLanguages.orEmpty().filterNotNull().map { TranslationLanguage(it.code.orEmpty(),it.localizedDisplayName ?: it.code.orEmpty()) }
            targets = support.toLanguages.orEmpty().filterNotNull().map { TranslationLanguage(it.code.orEmpty(),it.localizedDisplayName ?: it.code.orEmpty()) }
            refreshModels()
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { error = e.message ?: tr(R.string.ui_could_not_load_language_packs) }
        finally { busy = false }
    }
    suspend fun downloadSize(source: String): Long = kotlinx.coroutines.withTimeout(30000) { Runtime.checkPairDownloadSize(source,prefs.translationTarget).awaitValue() }.also { check(it >= 0) { tr(R.string.ui_could_not_read_language_pack_size) } }
    suspend fun translate(selected: Tab, source: String, allowDownload: Boolean) {
        val state = selected.translation; state.busy = true; state.error = null; state.suppressAuto = false
        try {
            kotlinx.coroutines.withTimeout(180000) {
                enableEngine()
                // Enabling the engine can precede replacement of about:blank's actor.
                // Wait for metadata from the actual document before submitting translation.
                kotlinx.coroutines.withTimeout(15000) { while (state.source.isBlank() || selected.loading) kotlinx.coroutines.delay(100) }
                requireNotNull(selected.session.sessionTranslation).translate(source,prefs.translationTarget,
                    Session.TranslationOptions.Builder().downloadModel(allowDownload).build()).awaitValue()
                state.target = prefs.translationTarget
                while (state.busy && !state.translated && state.error == null) kotlinx.coroutines.delay(100)
            }
        } catch (_: kotlinx.coroutines.TimeoutCancellationException) { state.error = tr(R.string.ui_translation_timed_out_try_again); state.busy = false
        } catch (e: kotlinx.coroutines.CancellationException) { state.busy = false; throw e }
        catch (_: Exception) { state.error = tr(R.string.ui_translation_failed_try_again); state.busy = false }
    }
    suspend fun restore(selected: Tab) {
        try { selected.translation.suppressAuto = true; requireNotNull(selected.session.sessionTranslation).restoreOriginalPage().awaitValue(); selected.translation.translated = false; selected.translation.busy = false }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { selected.translation.error = tr(R.string.ui_could_not_show_original) }
    }
    suspend fun deleteModel(code: String) {
        if (download != null) return
        try {
            Runtime.manageLanguageModel(Runtime.ModelManagementOptions.Builder().languageToManage(code).operation(Runtime.DELETE).operationLevel(Runtime.LANGUAGE).build()).awaitValue()
            refreshModels()
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { error = tr(R.string.ui_could_not_delete_language_pack) }
    }
    suspend fun installModel(code: String) {
        if (download != null) return
        download = TranslationDownload(code); downloadErrors.remove(code)
        try {
            withTimeout(600000) {
                enableEngine()
                val requested = listOf(code,prefs.translationTarget).distinct().filter { candidate -> models.any { it.language.code == candidate && !it.isDownloaded } }
                val directions = requested.filter { it != "en" }.flatMap { listOf(it to "en","en" to it) }.distinct()
                suspend fun remaining() = withTimeout(15000) { directions.sumOf { (from,to) -> Runtime.checkPairDownloadSize(from,to).awaitValue().coerceAtLeast(0) } }
                val total = remaining()
                download = TranslationDownload(code,total = total)
                coroutineScope {
                    val transfer = async {
                        for (language in requested) Runtime.manageLanguageModel(Runtime.ModelManagementOptions.Builder()
                            .languageToManage(language).operation(Runtime.DOWNLOAD).operationLevel(Runtime.LANGUAGE).build()).awaitValue()
                    }
                    while (!transfer.isCompleted) {
                        delay(750)
                        try {
                            val completed = (total-remaining()).coerceIn(0,total)
                            download = TranslationDownload(code,maxOf(download?.completed ?: 0,completed),total)
                        } catch (_: kotlinx.coroutines.TimeoutCancellationException) { /* The transfer can still be making progress. */ }
                        catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (_: Exception) { /* Keep the last verified progress until the next native update. */ }
                    }
                    transfer.await()
                }
                refreshModels()
                check(models.any { it.language.code == code && it.isDownloaded }) { tr(R.string.ui_language_pack_is_incomplete) }
            }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) { downloadErrors[code] = tr(R.string.ui_download_timed_out)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { downloadErrors[code] = tr(R.string.ui_download_failed) }
        finally { download = null }
    }
    private suspend fun refreshModels() {
        models = Runtime.listModelDownloadStates().awaitValue().orEmpty().filterNotNull().mapNotNull { entry -> entry.language?.let {
            TranslationModel(TranslationLanguage(it.code.orEmpty(),it.localizedDisplayName ?: it.code.orEmpty()),entry.isDownloaded == true,entry.size)
        } }
    }
    @androidx.annotation.OptIn(org.mozilla.geckoview.ExperimentalGeckoViewApi::class)
    private suspend fun enableEngine() {
        GeckoPreferenceController.setGeckoPref("browser.translations.enable",true,GeckoPreferenceController.PREF_BRANCH_USER).awaitValue()
        check(GeckoPreferenceController.getGeckoPref("browser.translations.enable").awaitValue()?.value == true) { tr(R.string.ui_could_not_enable_on_device_translation) }
    }
}
