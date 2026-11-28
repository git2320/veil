package app.veil.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player

/** A held gesture temporarily overrides this preview's selected rate. */
internal class PreviewPlaybackRate(private val player: Player) : AutoCloseable {
    var selected by mutableFloatStateOf(player.playbackParameters.speed)
        private set
    var actual by mutableFloatStateOf(player.playbackParameters.speed)
        private set
    var boosting by mutableStateOf(false)
        private set

    private val listener = object : Player.Listener {
        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) { actual = playbackParameters.speed }
        override fun onIsPlayingChanged(isPlaying: Boolean) { if (!isPlaying) endBoost() }
        override fun onPlaybackStateChanged(playbackState: Int) { if (playbackState != Player.STATE_READY) endBoost() }
    }

    init { player.addListener(listener) }

    fun select(speed: Float) {
        require(speed in speeds)
        selected = speed; boosting = false; player.setPlaybackSpeed(speed)
    }

    fun beginBoost() {
        if (!player.isPlaying || boosting) return
        boosting = true
        player.setPlaybackSpeed(maxOf(2f, selected))
    }

    fun endBoost() {
        if (!boosting) return
        boosting = false; player.setPlaybackSpeed(selected)
    }

    override fun close() { endBoost(); player.removeListener(listener) }

    companion object {
        val speeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f)
        fun label(speed: Float) = speed.toString().removeSuffix(".0") + "×"
    }
}
