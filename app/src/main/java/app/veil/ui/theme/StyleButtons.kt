package app.veil.ui.theme

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp

@Composable private fun adaptedButtonColors(colors: ButtonColors): ButtonColors = when {
    S.current.eink -> colors.copy(disabledContainerColor = C.c.bg,disabledContentColor = C.c.textDim)
    S.current.material.glass -> colors.copy(disabledContainerColor = Color.Transparent)
    else -> colors
}

@Composable private fun pressStyle(modifier: Modifier,source: MutableInteractionSource,shape: Shape,filled: Boolean): Modifier {
    val style = S.current
    val pressed by source.collectIsPressedAsState()
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(pressed) { if (pressed && style.material.glass) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
    if (style.eink) return if (pressed) modifier.border(1.5.dp,if (filled) C.c.onAccent else C.c.text,shape) else modifier
    if (!style.material.glass) return modifier
    val scale by animateFloatAsState(if (pressed) style.motion.pressScale else 1f,style.motion.springSpec())
    return modifier.graphicsLayer { scaleX = scale; scaleY = scale }
}

@Composable fun VeilButton(onClick: () -> Unit,modifier: Modifier = Modifier,enabled: Boolean = true,
    shape: Shape = ButtonDefaults.shape,colors: ButtonColors = ButtonDefaults.buttonColors(),
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,content: @Composable RowScope.() -> Unit) {
    val source = remember { MutableInteractionSource() }
    val actualShape = if (S.current.material.glass) RoundedCornerShape(50) else shape
    val surface = if (!enabled && S.current.material.glass) modifier.styleSurface(shape = actualShape,outline = false) else modifier
    Button(onClick,pressStyle(surface,source,actualShape,true),enabled,actualShape,adaptedButtonColors(colors),
        border = if (!enabled && S.current.eink) BorderStroke(S.stroke,C.c.textDim) else null,
        interactionSource = source,contentPadding = contentPadding,content = content)
}
@Composable fun VeilOutlinedButton(onClick: () -> Unit,modifier: Modifier = Modifier,enabled: Boolean = true,
    shape: Shape = ButtonDefaults.shape,colors: ButtonColors = ButtonDefaults.outlinedButtonColors(),
    content: @Composable RowScope.() -> Unit) {
    val source = remember { MutableInteractionSource() }
    val glass = S.current.material.glass
    val actualShape = if (glass) RoundedCornerShape(50) else shape
    val surface = if (glass) modifier.styleSurface(shape = actualShape,outline = false) else modifier
    OutlinedButton(onClick,pressStyle(surface,source,actualShape,false),enabled,actualShape,adaptedButtonColors(colors),
        border = if (glass) BorderStroke(1.dp,C.c.accent.copy(alpha = .2f)) else ButtonDefaults.outlinedButtonBorder(enabled),
        interactionSource = source,content = content)
}
@Composable fun VeilTextButton(onClick: () -> Unit,modifier: Modifier = Modifier,enabled: Boolean = true,
    shape: Shape = RoundedCornerShape(100.dp),colors: ButtonColors = ButtonDefaults.textButtonColors(),
    content: @Composable RowScope.() -> Unit) {
    val source = remember { MutableInteractionSource() }
    TextButton(onClick,pressStyle(modifier,source,shape,false),enabled,shape,adaptedButtonColors(colors),interactionSource = source,content = content)
}
