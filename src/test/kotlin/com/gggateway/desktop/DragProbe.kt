package com.gggateway.desktop

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import java.awt.event.MouseEvent
import javax.swing.SwingUtilities
import kotlinx.coroutines.delay

/** Exercise the desktop window without moving the user's mouse. */
object DragProbe {
    @JvmStatic
    fun main(args: Array<String>) = application {
        val state = rememberWindowState(width = 980.dp, height = 640.dp)
        var buttonClicks = 0
        Window(::exitApplication, state = state, undecorated = true, transparent = true, title = "GGGateway drag test") {
            DisposableEffect(window) { onDispose(installWorkArea(window)) }
            Box(Modifier.fillMaxSize().windowCorners(state.placement == WindowPlacement.Floating).background(Color.White)) {
            Box(Modifier.fillMaxWidth().height(78.dp)
                .pointerInput(Unit) { detectTapGestures(onDoubleTap = {
                    state.placement = if (state.placement == WindowPlacement.Maximized)
                        WindowPlacement.Floating else WindowPlacement.Maximized
                }) }.dragTitleBar(window)) {
                Box(Modifier.size(70.dp).clickable { buttonClicks++ })
            }
            }
            LaunchedEffect(Unit) {
                delay(600)
                val target = SwingUtilities.getDeepestComponentAt(window, 300, 30)
                fun send(id: Int, x: Int, y: Int, button: Int = 1) {
                    val p = target.locationOnScreen
                    target.dispatchEvent(MouseEvent(target, id, System.currentTimeMillis(),
                        if (id == MouseEvent.MOUSE_RELEASED) 0 else MouseEvent.getMaskForButton(button),
                        x - p.x, y - p.y, x, y, 1, false,
                        if (id == MouseEvent.MOUSE_DRAGGED) 0 else button))
                }
                fun click() {
                    send(MouseEvent.MOUSE_PRESSED, window.x + 300, window.y + 30)
                    send(MouseEvent.MOUSE_RELEASED, window.x + 300, window.y + 30)
                }
                send(MouseEvent.MOUSE_PRESSED, window.x + 35, window.y + 30)
                send(MouseEvent.MOUSE_RELEASED, window.x + 35, window.y + 30)
                delay(100)
                check(buttonClicks == 1)
                repeat(2) {
                    send(MouseEvent.MOUSE_PRESSED, window.x + 300, window.y + 30, 3)
                    send(MouseEvent.MOUSE_RELEASED, window.x + 300, window.y + 30, 3)
                    delay(100)
                }
                delay(500)
                check(state.placement == WindowPlacement.Floating) { "Right click maximized the window" }
                repeat(2) { click(); delay(100) }
                delay(500)
                check(state.placement == WindowPlacement.Maximized) { "Double click failed: $target" }
                for (continuous in listOf(true, false)) {
                    state.placement = WindowPlacement.Maximized
                    delay(500)
                    val x = window.x + window.width / 2
                    val y = window.y + 30
                    send(MouseEvent.MOUSE_PRESSED, x, y)
                    send(MouseEvent.MOUSE_DRAGGED, x + 1, y + 1)
                    delay(100)
                    check(state.placement == WindowPlacement.Maximized)
                    send(MouseEvent.MOUSE_DRAGGED, x, y + 90)
                    if (continuous) {
                        delay(300)
                        check(state.placement == WindowPlacement.Floating) { "Still maximized during drag" }
                        target.dispatchEvent(MouseEvent(target, MouseEvent.MOUSE_EXITED,
                            System.currentTimeMillis(), 0, -1, -1, 0, false))
                        send(MouseEvent.MOUSE_DRAGGED, x + 70, y + 150)
                        delay(150)
                        check(kotlin.math.abs(window.x + 490 - x - 70) <= 1) {
                            "Expected center at ${x + 70} while dragging, got ${window.bounds}"
                        }
                    }
                    val endX = if (continuous) x + 70 else x
                    val endY = if (continuous) y + 150 else y + 90
                    send(MouseEvent.MOUSE_RELEASED, endX, endY)
                    delay(500)
                    println("continuous=$continuous placement=${state.placement} bounds=${window.bounds}")
                    check(state.placement == WindowPlacement.Floating && window.isTransparent)
                    check(window.width == 980 && window.height == 640)
                    check(kotlin.math.abs(window.x + 490 - endX) <= 1)
                    check(kotlin.math.abs(window.y + 30 - endY) <= 1)
                }
                val origin = window.location
                send(MouseEvent.MOUSE_PRESSED, origin.x + 300, origin.y + 30)
                send(MouseEvent.MOUSE_DRAGGED, origin.x + 360, origin.y + 50)
                send(MouseEvent.MOUSE_RELEASED, origin.x + 360, origin.y + 50)
                delay(300)
                check(kotlin.math.abs(window.x - origin.x - 60) <= 1)
                check(kotlin.math.abs(window.y - origin.y - 20) <= 1)
                exitApplication()
            }
        }
    }
}
