package app.veil.ui

import android.content.Context
import android.provider.Settings
import android.view.Window
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import kotlin.math.roundToInt

/** A temporary override on the preview window. The system brightness setting is never written. */
internal class PreviewBrightness(private val context: Context) {
    var fraction by mutableFloatStateOf(systemBrightness())
        private set
    val percent get() = (fraction * 100).roundToInt()
    private var window: Window? = null
    private var original = -1f
    private var changed = false
    private var active = true

    private fun systemBrightness() = (Settings.System.getInt(context.contentResolver,Settings.System.SCREEN_BRIGHTNESS,128) / 255f).coerceIn(0.02f,1f)
    fun refresh() {
        if (!changed) fraction = window?.attributes?.screenBrightness?.takeIf { it >= 0f }?.coerceIn(0.02f,1f) ?: systemBrightness()
    }
    fun attach(target: Window) {
        detach()
        window = target; original = target.attributes.screenBrightness
        refresh(); apply()
    }
    fun set(value: Float) { fraction = value.coerceIn(0.02f,1f); changed = true; apply() }
    fun pause() { active = false; restore() }
    fun resume() { active = true; apply() }
    private fun apply() {
        if (active && changed) window?.let { it.attributes = it.attributes.apply { screenBrightness = fraction } }
    }
    private fun restore() { window?.let { it.attributes = it.attributes.apply { screenBrightness = original } } }
    fun detach() { restore(); window = null }
}
