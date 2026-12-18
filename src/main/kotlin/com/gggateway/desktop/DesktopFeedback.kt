package com.gggateway.desktop

import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import kotlinx.coroutines.launch

// A desktop pointer can cross several targets during one mobile-style ripple.
// Change just the current target's draw state without animating the old ones.
internal data class DesktopFeedback(private val color: Color) : IndicationNodeFactory {
    override fun create(
        interactionSource: InteractionSource
    ): androidx.compose.ui.node.DelegatableNode =
        object : Modifier.Node(), DrawModifierNode {
            private var hover = false
            private var pressed = false
            private var focused = false

            override fun onAttach() {
                coroutineScope.launch {
                    interactionSource.interactions.collect { event ->
                        when (event) {
                            is HoverInteraction.Enter -> hover = true
                            is HoverInteraction.Exit -> hover = false
                            is PressInteraction.Press -> pressed = true
                            is PressInteraction.Release,
                            is PressInteraction.Cancel -> pressed = false
                            is FocusInteraction.Focus -> focused = true
                            is FocusInteraction.Unfocus -> focused = false
                            else -> return@collect
                        }
                        invalidateDraw()
                    }
                }
            }

            override fun onDetach() {
                hover = false
                pressed = false
                focused = false
            }

            override fun ContentDrawScope.draw() {
                drawContent()
                val alpha =
                    when {
                        pressed -> .13f
                        focused -> .10f
                        hover -> .055f
                        else -> 0f
                    }
                if (alpha > 0) drawRect(color, alpha = alpha)
            }
        }
}
