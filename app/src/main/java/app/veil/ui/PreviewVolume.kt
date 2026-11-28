package app.veil.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlin.math.roundToInt
import androidx.media3.common.Player
import app.veil.core.Prefs

/** Per-player attenuation. Hardware keys continue to control the system media stream. */
internal class PreviewVolume(private val player: Player, private val prefs: Prefs) {
    var level by mutableIntStateOf(prefs.previewVolume.coerceIn(0,100))
        private set
    val maximum = 100
    private var audible = level.takeIf { it > 0 } ?: 100
    val fraction get() = level.toFloat() / maximum
    val percent get() = (fraction * 100).roundToInt()
    val adjustable = true
    init { player.volume = fraction }
    fun set(value: Float) {
        level = (value.coerceIn(0f,1f) * maximum).roundToInt()
        player.volume = fraction
        prefs.previewVolume = level
        if (level > 0) audible = level
    }
    fun toggleMute() { set(if (level == 0) audible.toFloat() / maximum else 0f) }
}
