package app.veil.ui

import app.veil.R
import app.veil.core.tr
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.LayoutDirection
import app.veil.ui.theme.C
import app.veil.ui.theme.D
import app.veil.ui.theme.PlayerStyle
import app.veil.ui.theme.S

/** A stable, thin track with a 48dp input area; buffering never changes its geometry. */
@Composable
internal fun PreviewSeekBar(value: Float, buffered: Float, enabled: Boolean, scrubbing: Boolean,
    onScrub: (Float?) -> Unit, onSeek: (Float) -> Unit, modifier: Modifier = Modifier, label: String = tr(R.string.ui_playback_progress), steps: Int = 0) {
    val accent = PlayerStyle.accent
    val binary = S.current.binary
    val inactiveTrack = if (binary) Color.White else PlayerStyle.inactiveTrack
    val bufferedTrack = if (binary) Color.White else PlayerStyle.bufferedTrack
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val currentScrub by rememberUpdatedState(onScrub)
    val currentSeek by rememberUpdatedState(onSeek)
    val currentValue by rememberUpdatedState(value)
    val keyStep = if (steps > 0) 1f / (steps + 1) else 0.01f
    val stroke by animateDpAsState(if (scrubbing) PlayerStyle.activeTrack else PlayerStyle.track, tween(120))
    val thumb by animateDpAsState(if (scrubbing) PlayerStyle.activeThumb else PlayerStyle.thumb, tween(120))
    Canvas(modifier.fillMaxWidth().height(D.touch).semantics {
        contentDescription = label
        progressBarRangeInfo = ProgressBarRangeInfo(value.coerceIn(0f, 1f), 0f..1f, steps)
        if (!enabled) disabled()
        setProgress { target -> if (enabled) { currentSeek(target.coerceIn(0f, 1f)); true } else false }
    }.onKeyEvent { event ->
        if (!enabled || event.type != KeyEventType.KeyDown) false
        else when (event.key) {
            Key.DirectionLeft -> { currentSeek((currentValue - if (rtl) -keyStep else keyStep).coerceIn(0f, 1f)); true }
            Key.DirectionRight -> { currentSeek((currentValue + if (rtl) -keyStep else keyStep).coerceIn(0f, 1f)); true }
            else -> false
        }
    }.focusable(enabled).pointerInput(enabled, rtl) {
        if (!enabled) return@pointerInput
        val inset = D.s2.toPx()
        fun fraction(x: Float): Float {
            val at = ((x - inset) / (size.width - inset * 2).coerceAtLeast(1f)).coerceIn(0f, 1f)
            return if (rtl) 1f - at else at
        }
        awaitEachGesture {
            val down = awaitFirstDown()
            var target = fraction(down.position.x)
            currentScrub(target); down.consume()
            try {
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (event.changes.count { it.pressed } > 1) break
                    target = fraction(change.position.x); currentScrub(target); change.consume()
                    if (!change.pressed) { currentSeek(target); break }
                }
            } finally { currentScrub(null) }
        }
    }) {
        val inset = D.s2.toPx()
        val start = if (rtl) size.width - inset else inset
        val end = if (rtl) inset else size.width - inset
        fun point(fraction: Float) = Offset(start + (end - start) * fraction.coerceIn(0f, 1f), size.height / 2)
        val rail = if (binary) stroke.toPx()/2 else stroke.toPx()
        drawLine(inactiveTrack, point(0f), point(1f), rail, StrokeCap.Round)
        drawLine(bufferedTrack, point(0f), point(buffered), rail, StrokeCap.Round)
        drawLine(accent, point(0f), point(value), stroke.toPx(), StrokeCap.Round)
        if (enabled) drawCircle(accent, thumb.toPx() / 2, point(value))
    }
}
