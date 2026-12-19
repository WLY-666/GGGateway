package com.gggateway.desktop

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.window.WindowPlacement
import java.awt.dnd.DragSource
import java.awt.event.*
import kotlin.math.roundToInt

internal fun Modifier.dragTitleBar(window: ComposeWindow) = pointerInput(window) {
    var drag: TitleDrag? = null
    try {
        awaitEachGesture {
            // Let buttons and navigation tabs consume the press first.
            awaitFirstDown()
            val press = currentEvent.nativeEvent as? MouseEvent ?: return@awaitEachGesture
            if (press.button == MouseEvent.BUTTON1) {
                drag?.detach()
                drag = TitleDrag(window, press)
            }
        }
    } finally {
        drag?.detach()
    }
}

// Resizing the window can send Compose a pointer exit without a pressed button.
// Follow the original AWT component's mouse capture through the actual release.
private class TitleDrag(private val window: ComposeWindow, press: MouseEvent) :
    MouseAdapter(), WindowStateListener, WindowFocusListener {
    private val source = press.component
    private val start = press.locationOnScreen
    private val offsetX = start.x - window.x
    private val offsetY = start.y - window.y
    private val fraction = offsetX.toDouble() / window.width
    private val maximized = window.placement == WindowPlacement.Maximized
    private var dragging = false
    private var cursor = start

    init {
        source.addMouseMotionListener(this)
        source.addMouseListener(this)
        window.addWindowFocusListener(this)
    }

    private fun move() {
        val anchor = if (maximized) (fraction * window.width).roundToInt() else offsetX
        window.setLocation(cursor.x - anchor, cursor.y - offsetY)
    }

    override fun mouseDragged(e: MouseEvent) {
        cursor = e.locationOnScreen
        if (!dragging && start.distance(cursor) < DragSource.getDragThreshold()) return
        if (!dragging && maximized) {
            window.addWindowStateListener(this)
            window.placement = WindowPlacement.Floating
        } else if (window.placement == WindowPlacement.Floating) move()
        dragging = true
    }

    override fun windowStateChanged(e: WindowEvent) {
        window.removeWindowStateListener(this)
        if (window.placement == WindowPlacement.Floating) move()
    }

    override fun mouseReleased(e: MouseEvent) {
        if (e.button != MouseEvent.BUTTON1) return
        mouseDragged(e)
        // The restore notification may arrive after a quick release.
        stopTracking()
    }

    private fun stopTracking() {
        source.removeMouseMotionListener(this)
        source.removeMouseListener(this)
        window.removeWindowFocusListener(this)
    }

    fun detach() {
        stopTracking()
        window.removeWindowStateListener(this)
    }

    override fun windowLostFocus(e: WindowEvent) = detach()
    override fun windowGainedFocus(e: WindowEvent) = Unit
}
