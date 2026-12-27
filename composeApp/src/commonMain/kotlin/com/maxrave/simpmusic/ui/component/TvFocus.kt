package com.maxrave.simpmusic.ui.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.maxrave.simpmusic.expect.isTvDevice
import com.maxrave.simpmusic.ui.theme.LocalTvFocusColor
import kotlinx.coroutines.launch

/**
 * Shows the focus ring on Android TV OR when navigating via keyboard/gamepad
 * (`LocalInputModeManager.current.inputMode == InputMode.Keyboard`).
 * Touching the screen switches back to [InputMode.Touch] and hides the ring immediately.
 */
@Composable
fun shouldShowFocusRing(): Boolean {
    val inputMode = LocalInputModeManager.current.inputMode
    return isTvDevice() || inputMode == InputMode.Keyboard
}

/**
 * Crisp D-pad / keyboard focus ring with a soft outer halo and subtle tint.
 * Uses [LocalTvFocusColor] (`#FF4081` by default, customizable in TV Settings).
 */
@Composable
fun Modifier.tvFocusRing(
    shape: Shape = RoundedCornerShape(10.dp),
    ringWidth: Dp = 2.5.dp,
): Modifier {
    if (!shouldShowFocusRing()) return this
    val focusColor = LocalTvFocusColor.current
    var focused by remember { mutableStateOf(false) }
    val borderColor by animateColorAsState(
        targetValue = if (focused) focusColor else Color.Transparent,
        animationSpec = tween(durationMillis = 120),
        label = "tvFocusBorderColor",
    )
    val glowColor by animateColorAsState(
        targetValue = if (focused) focusColor.copy(alpha = 0.40f) else Color.Transparent,
        animationSpec = tween(durationMillis = 120),
        label = "tvFocusGlowColor",
    )
    val tintColor by animateColorAsState(
        targetValue = if (focused) focusColor.copy(alpha = 0.14f) else Color.Transparent,
        animationSpec = tween(durationMillis = 120),
        label = "tvFocusTintColor",
    )
    return this
        .onFocusChanged { focused = it.isFocused }
        .drawWithContent {
            drawContent()
            if (borderColor.alpha > 0f) {
                val outline = shape.createOutline(size, layoutDirection, this)
                drawOutline(outline = outline, color = tintColor)
                drawOutline(outline = outline, color = glowColor, style = Stroke(width = (ringWidth + 3.dp).toPx()))
                drawOutline(outline = outline, color = borderColor, style = Stroke(width = ringWidth.toPx()))
            }
        }
}

private class TvFocusIndication(
    private val base: IndicationNodeFactory?,
    private val focusColor: Color,
    private val showRing: Boolean,
    private val cornerRadius: Dp = 10.dp,
    private val ringWidth: Dp = 2.5.dp,
) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        TvFocusIndicationNode(
            interactionSource = interactionSource,
            base = base,
            focusColor = focusColor,
            showRing = showRing,
            cornerRadius = cornerRadius,
            ringWidth = ringWidth,
        )

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TvFocusIndication) return false
        return base == other.base &&
            focusColor == other.focusColor &&
            showRing == other.showRing &&
            cornerRadius == other.cornerRadius &&
            ringWidth == other.ringWidth
    }

    override fun hashCode(): Int {
        var result = base?.hashCode() ?: 0
        result = 31 * result + focusColor.hashCode()
        result = 31 * result + showRing.hashCode()
        result = 31 * result + cornerRadius.hashCode()
        result = 31 * result + ringWidth.hashCode()
        return result
    }
}

private class TvFocusIndicationNode(
    private val interactionSource: InteractionSource,
    base: IndicationNodeFactory?,
    private val focusColor: Color,
    private val showRing: Boolean,
    private val cornerRadius: Dp,
    private val ringWidth: Dp,
) : DelegatingNode(),
    DrawModifierNode {
    private var isFocused = false

    init {
        if (base != null) {
            delegate(base.create(interactionSource))
        }
    }

    override fun onAttach() {
        coroutineScope.launch {
            var focusCount = 0
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is FocusInteraction.Focus -> focusCount++
                    is FocusInteraction.Unfocus -> focusCount = (focusCount - 1).coerceAtLeast(0)
                }
                val next = focusCount > 0
                if (isFocused != next) {
                    isFocused = next
                    invalidateDraw()
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        if (showRing && isFocused) {
            val r = CornerRadius(cornerRadius.toPx(), cornerRadius.toPx())
            drawRoundRect(color = focusColor.copy(alpha = 0.14f), cornerRadius = r)
            drawRoundRect(color = focusColor.copy(alpha = 0.40f), cornerRadius = r, style = Stroke(width = (ringWidth + 3.dp).toPx()))
            drawRoundRect(color = focusColor, cornerRadius = r, style = Stroke(width = ringWidth.toPx()))
        }
    }
}

/**
 * Wraps the current [LocalIndication] and overlays a focus ring only on TV or during
 * keyboard/gamepad navigation; disappears immediately on touch.
 */
@Composable
fun rememberPinkFocusIndication(): IndicationNodeFactory {
    val base = LocalIndication.current as? IndicationNodeFactory
    val focusColor = LocalTvFocusColor.current
    val showRing = shouldShowFocusRing()
    return remember(base, focusColor, showRing) { TvFocusIndication(base, focusColor, showRing) }
}
