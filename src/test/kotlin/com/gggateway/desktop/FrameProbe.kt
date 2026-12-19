package com.gggateway.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import com.gggateway.gateway.GatewayPhase
import java.awt.*
import java.io.File
import java.nio.file.Files
import javax.swing.SwingUtilities
import kotlinx.coroutines.*

/** Opt-in diagnostic, uses an empty profile. Does not move the pointer or start a server. */
object FrameProbe {
    @JvmStatic
    fun main(args: Array<String>) {
        val root = Files.createTempDirectory("gg-frame").toFile()
        val rt = DesktopRuntime(root, File("unused"))
        val frames = mutableListOf<Long>()
        val tick = mutableLongStateOf(0L)
        val scale = DisplayScale(0)
        desktopRendering()
        val nav = Navigation()
        lateinit var w: ComposeWindow
        val backdrop = javax.swing.JFrame().apply {
            isUndecorated = true
            isAutoRequestFocus = false
            contentPane.background = java.awt.Color(204, 102, 51)
        }
        var rounded by mutableStateOf(true)
        fun edt(fn: () -> Unit) = SwingUtilities.invokeAndWait(fn)
        try {
            edt {
                w = ComposeWindow()
                w.isUndecorated = true
                w.isTransparent = true
                w.isAutoRequestFocus = false
                w.title = "GGGateway · 显示测试"
                w.setSize(1120, 760)
                w.setLocationRelativeTo(null)
                backdrop.setBounds(w.x - 8, w.y - 8, w.width + 16, w.height + 16)
                backdrop.isVisible = true
                w.setContent {
                    DesktopScreen(scale, false, true, rounded = rounded) {
                        Box(
                            Modifier.fillMaxSize().drawWithContent {
                                drawContent()
                                val t = tick.longValue
                                drawCircle(
                                    Color.Magenta,
                                    5f,
                                    Offset((t / 1000000L % 600).toFloat() + 20f, 12f),
                                )
                                frames.add(System.nanoTime())
                            }
                        ) {
                            App(rt, rt.state.snapshot, nav, GatewayPhase.STOPPED, {}, {})
                        }
                        LaunchedEffect(Unit) {
                            while (isActive) withFrameNanos { tick.longValue = it }
                        }
                    }
                }
                installWorkArea(w)
                println(
                    "work=${w.maximizedBounds} refresh=${w.graphicsConfiguration.device.displayMode.refreshRate}"
                )
                w.isVisible = true
            }
            for (mode in
                listOf(
                    java.awt.Frame.NORMAL,
                    java.awt.Frame.MAXIMIZED_BOTH,
                    java.awt.Frame.NORMAL,
                )) {
                edt {
                    rounded = mode == java.awt.Frame.NORMAL
                    w.extendedState = mode
                }
                Thread.sleep(if (mode == java.awt.Frame.MAXIMIZED_BOTH) 650 else 900)
                if (mode == java.awt.Frame.NORMAL && "--check-corners" in args) {
                    val region = Rectangle(w.x, w.y, 24, 24)
                    val corner = Robot().createMultiResolutionScreenCapture(region)
                        .resolutionVariants.last() as java.awt.image.BufferedImage
                    val folder = File("build/previews").apply { mkdirs() }
                    javax.imageio.ImageIO.write(corner, "png", folder.resolve("window-corner.png"))
                    val shades = (0 until corner.width).flatMap { x ->
                        (0 until corner.height).map { y -> corner.getRGB(x, y) }
                    }.distinct()
                    println("Window corner: ${shades.size} colors, outside=${shades.first().toUInt().toString(16)}")
                    check(shades.size > 4) { "Expected blended corner pixels" }
                }
                val lag = mutableListOf<Long>()
                edt { frames.clear() }
                val end = System.nanoTime() + 1400000000L
                while (System.nanoTime() < end) {
                    Thread.sleep(7)
                    val sent = System.nanoTime()
                    edt { lag.add(System.nanoTime() - sent) }
                }
                edt {
                    val times = frames.zipWithNext { a, b -> b - a }
                    if (mode == java.awt.Frame.NORMAL) {
                        check(w.width == 1120 && w.height == 760) {
                            "Floating size was not restored"
                        }
                    }
                    check(w.isTransparent && w.shape == null)
                    fun p95(list: List<Long>) =
                        list.sorted().getOrNull(list.size * 95 / 100)?.div(1000000.0)
                    println(
                        "mode=$mode ${w.width}x${w.height} dpi=${w.graphicsConfiguration.defaultTransform.scaleX} zoom=${scale.actual} api=${w.renderApi} drawsPerSecond=${1e9/times.average()} frame95=${p95(times)} edt95=${p95(lag)}"
                    )
                }
            }
        } finally {
            edt {
                w.dispose()
                backdrop.dispose()
            }
            rt.close()
            root.deleteRecursively()
        }
    }
}
