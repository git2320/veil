package app.veil.ui.theme

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp

/** GPU-only backdrop of Veil's own content. A Gecko SurfaceView is never recorded. */
class VeilBackdrop(val layer: GraphicsLayer) {
    var origin = Offset.Zero
    var available = false
}
val LocalVeilBackdrop = staticCompositionLocalOf<VeilBackdrop?> { null }

fun Modifier.recordVeilBackdrop(backdrop: VeilBackdrop?) = if (backdrop == null) this else
    onGloballyPositioned { backdrop.origin = it.positionInRoot() }.drawWithContent {
        backdrop.layer.record { this@drawWithContent.drawContent() }
        backdrop.available = true
        drawLayer(backdrop.layer)
    }

@Composable fun NativeStylePage(content: @Composable () -> Unit) {
    if (!S.current.material.glass) { content(); return }
    val layer = rememberGraphicsLayer()
    val backdrop = remember(layer) { VeilBackdrop(layer) }
    val colors = C.c
    CompositionLocalProvider(LocalVeilBackdrop provides backdrop) {
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.matchParentSize().recordVeilBackdrop(backdrop).background(Brush.verticalGradient(listOf(colors.bg,
                colors.accent.copy(alpha = .10f).compositeOver(colors.bg),colors.bg))))
            content()
        }
    }
}

/** Applied inside every native dialog so e-ink never receives a dimming layer or window animation. */
@Composable fun StyleDialogWindow() {
    if (!S.current.eink) return
    val window = (androidx.compose.ui.platform.LocalView.current.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
    SideEffect { window?.setDimAmount(0f); window?.setWindowAnimations(0) }
}

@Composable fun Modifier.styleBorder(shape: Shape = RoundedCornerShape(S.card)): Modifier = when {
    S.current.eink -> border(S.stroke,C.c.text,shape)
    S.current.material.glass -> border(1.dp,if (C.c.isDark) Color.White.copy(alpha = .12f) else Color.White.copy(alpha = .4f),shape)
    else -> this
}

@Composable fun GlassSurface(modifier: Modifier = Modifier,web: Boolean = false,
    shape: Shape = RoundedCornerShape(S.card),outline: Boolean = true,elevation: Dp = 4.dp,
    content: @Composable BoxScope.() -> Unit) {
    val style = S.current; val colors = C.c; val backdrop = LocalVeilBackdrop.current
    var origin by remember { mutableStateOf(Offset.Zero) }
    val glass = style.material.glass
    val canBlur = glass && !web && Build.VERSION.SDK_INT >= 31 && backdrop != null
    val opacity = if (!glass) 1f else if (web) style.material.tint.coerceAtLeast(GlassStyle.minimumWebTint)
        else if (!canBlur) style.material.tint.coerceAtLeast(GlassStyle.minimumFallbackTint) else style.material.tint
    Box(modifier.then(if (glass && elevation > 0.dp) Modifier.shadow(elevation,shape) else Modifier).clip(shape)
        .onGloballyPositioned { origin = it.positionInRoot() }.then(if (outline) Modifier.styleBorder(shape) else Modifier)) {
        if (canBlur && backdrop != null) {
            Box(Modifier.matchParentSize().graphicsLayer { renderEffect = BlurEffect(24f,24f,TileMode.Clamp) }
                .drawWithContent { if (backdrop.available) translate(backdrop.origin.x-origin.x,backdrop.origin.y-origin.y) { drawLayer(backdrop.layer) } })
        }
        Box(Modifier.matchParentSize().background(colors.surface.copy(alpha = opacity)))
        content()
    }
}
