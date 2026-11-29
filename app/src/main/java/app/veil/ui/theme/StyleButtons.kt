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
    Button(onClick,pressStyle(modifier,source,shape,true),enabled,shape,colors,interactionSource = source,contentPadding = contentPadding,content = content)
}
@Composable fun VeilOutlinedButton(onClick: () -> Unit,modifier: Modifier = Modifier,enabled: Boolean = true,
    shape: Shape = ButtonDefaults.shape,colors: ButtonColors = ButtonDefaults.outlinedButtonColors(),
    content: @Composable RowScope.() -> Unit) {
    val source = remember { MutableInteractionSource() }
    OutlinedButton(onClick,pressStyle(modifier,source,shape,false),enabled,shape,colors,interactionSource = source,content = content)
}
@Composable fun VeilTextButton(onClick: () -> Unit,modifier: Modifier = Modifier,enabled: Boolean = true,
    shape: Shape = RoundedCornerShape(100.dp),colors: ButtonColors = ButtonDefaults.textButtonColors(),
    content: @Composable RowScope.() -> Unit) {
    val source = remember { MutableInteractionSource() }
    TextButton(onClick,pressStyle(modifier,source,shape,false),enabled,shape,colors,interactionSource = source,content = content)
}
