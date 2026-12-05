package io.github.devjardins.sidespeed.companion.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** The single-line field used across screens: hairline resting border, emerald ring while focused. */
@Composable
fun SsTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    imeAction: ImeAction = ImeAction.Default,
    onDone: (() -> Unit)? = null,
    ltr: Boolean = false,
) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val borderColor by animateColorAsState(if (focused) Ss.accent else Ss.border, tween(150))
    val borderWidth = if (focused) 2.dp else 1.dp
    val shape = RoundedCornerShape(14.dp)
    val fontFamily = LocalSsFontFamily.current
    CompositionLocalProvider(
        LocalLayoutDirection provides if (ltr) LayoutDirection.Ltr else LocalLayoutDirection.current,
    ) {
        Box(
            modifier
                .fillMaxWidth()
                .background(Ss.surfaceAlt, shape)
                .border(borderWidth, borderColor, shape)
                .padding(16.dp),
        ) {
            BasicTextField(
                value,
                onValueChange,
                Modifier.fillMaxWidth(),
                textStyle = Ss.body.copy(
                    fontFamily = fontFamily,
                    color = Ss.textPrimary,
                    textDirection = if (ltr) TextDirection.Ltr else TextDirection.Unspecified,
                ),
                cursorBrush = SolidColor(Ss.accent),
                singleLine = true,
                interactionSource = source,
                keyboardOptions = KeyboardOptions(imeAction = imeAction),
                keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }),
            )
            if (value.isEmpty()) SsText(placeholder, Ss.caption.copy(color = Ss.textMuted))
        }
    }
}
