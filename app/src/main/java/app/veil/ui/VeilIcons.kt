package app.veil.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import app.veil.ui.theme.D

/** Simple strokes shared by the scan entry points and camera controls. */
object VeilIcons {
    val Scan = lineIcon("Scan") {
        moveTo(8f, 4f); horizontalLineTo(4f); verticalLineTo(8f)
        moveTo(16f, 4f); horizontalLineTo(20f); verticalLineTo(8f)
        moveTo(4f, 16f); verticalLineTo(20f); horizontalLineTo(8f)
        moveTo(20f, 16f); verticalLineTo(20f); horizontalLineTo(16f)
        moveTo(7f, 12f); horizontalLineTo(17f)
    }

    val Flashlight = lineIcon("Flashlight") {
        moveTo(7f, 3f); horizontalLineTo(17f); verticalLineTo(7f)
        lineTo(14f, 11f); verticalLineTo(20f); horizontalLineTo(10f)
        verticalLineTo(11f); lineTo(7f, 7f); close()
        moveTo(12f, 13f); verticalLineTo(16f)
    }

    val Album = lineIcon("Album") {
        moveTo(8f, 4f); horizontalLineTo(16f); curveTo(18.2f, 4f, 20f, 5.8f, 20f, 8f)
        verticalLineTo(16f); curveTo(20f, 18.2f, 18.2f, 20f, 16f, 20f)
        horizontalLineTo(8f); curveTo(5.8f, 20f, 4f, 18.2f, 4f, 16f)
        verticalLineTo(8f); curveTo(4f, 5.8f, 5.8f, 4f, 8f, 4f); close()
        moveTo(7f, 15f); curveTo(8f, 12f, 9f, 10f, 12f, 12f); lineTo(17f, 15f)
    }

    val Back = lineIcon("ScanBack", autoMirror = true) {
        moveTo(15f, 4f); lineTo(7f, 12f); lineTo(15f, 20f)
    }

    private fun lineIcon(name: String, autoMirror: Boolean = false, draw: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name, D.icon, D.icon, 24f, 24f, autoMirror = autoMirror).apply {
            path(fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round, pathBuilder = draw)
        }.build()
}
