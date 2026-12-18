package com.gggateway.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.*
import com.gggateway.gateway.*
import java.awt.Dimension
import java.io.File
import java.nio.file.Files
import kotlin.test.*

class DisplayTest {
    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    @Test
    fun zoomWhileSwitchingPages() {
        val root = Files.createTempDirectory("GGGateway-switch-").toFile()
        try {
            DesktopRuntime(root, File("unused")).use { rt ->
                val scale = DisplayScale(0, 110)
                val nav = Navigation()
                val scene =
                    ImageComposeScene(1600, 960, density = Density(1.25f)) {
                        DesktopScreen(scale, false, true) {
                            App(rt, rt.state.snapshot, nav, GatewayPhase.STOPPED, {}, {})
                        }
                    }
                try {
                    fun checkZoom(key: Key, percent: Int) {
                        assertTrue(
                            scale.shortcut(
                                KeyEvent(
                                    key = key,
                                    type = KeyEventType.KeyDown,
                                    isCtrlPressed = true,
                                )
                            )
                        )
                        scene.render().close()
                        assertEquals(percent, scale.actual)
                    }
                    scene.render().close()
                    assertEquals(110, scale.actual)
                    assertFalse(
                        scale.shortcut(KeyEvent(key = Key.Minus, type = KeyEventType.KeyDown))
                    )
                    checkZoom(Key.Equals, 125)
                    nav.go(1)
                    checkZoom(Key.NumPadAdd, 150)
                    nav.go(2)
                    checkZoom(Key.Minus, 125)
                    nav.go(3)
                    checkZoom(Key.NumPadSubtract, 110)
                    nav.go(0)
                    checkZoom(Key.Zero, 110)
                    assertEquals(0, scale.selected)
                } finally {
                    scene.close()
                }
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun scaleAndRestoreOnSmallerDisplay() {
        val state = DisplayOptions(3800, 2048, true, 200)
        val saved = codec.decodeFromString<DisplayOptions>(codec.encodeToString(state))
        assertEquals(state, saved)
        val small = state.within(Dimension(1366, 728))
        assertEquals(1342, small.width)
        assertEquals(704, small.height)
        assertTrue(small.maximized)
        assertEquals(100, appliedZoom(200, 740f, 460f))
        assertEquals(200, appliedZoom(200, 1600f, 900f))
        assertEquals(90, appliedZoom(90, 1100f, 760f))
        assertEquals(0, state.copy(zoom = 999).within(Dimension(1280, 720)).zoom)
        for (width in 700..2560 step 19) for (height in 400..1400 step 19) {
            val k = appliedZoom(200, width.toFloat(), height.toFloat()) / 100f
            assertTrue(width / k >= 719.9f && height / k >= 404.9f)
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun scrollOnlyComposesNearbyRows() {
        val seen = mutableSetOf<Int>()
        val scene =
            ImageComposeScene(1000, 600, density = Density(1f)) {
                ListPanel {
                    items(10000, key = { it }) { i ->
                        SideEffect { seen.add(i) }
                        Spacer(Modifier.fillMaxWidth().height(80.dp))
                    }
                }
            }
        try {
            scene.render(0L).close()
            val initial = seen.size
            assertTrue(initial in 6..14)
            repeat(8) { n ->
                scene.sendPointerEvent(
                    PointerEventType.Scroll,
                    position = Offset(400f, 200f),
                    scrollDelta = Offset(0f, 3f),
                )
                repeat(8) { frame -> scene.render((n * 8 + frame + 1) * 16666667L).close() }
            }
            println(
                "Composed rows for 10000 items, initial=" + initial + " after wheel=" + seen.size
            )
            assertTrue(seen.size > initial && seen.size < 100)
        } finally {
            scene.close()
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun renderDesktopPages() {
        val root = Files.createTempDirectory("GGGateway-display-").toFile()
        val renders = File("../../Windows/build/previews").apply { mkdirs() }
        try {
            DesktopRuntime(root, File("unused")).use { rt ->
                val defaults = rt.state.snapshot
                val prefs =
                    defaults.copy(config = defaults.config.copy(apiKey = "example-only-0000"))
                fun preview(
                    w: Int,
                    h: Int,
                    dpi: Float,
                    tab: Int,
                    dark: Boolean = false,
                    zoom: Int = 100,
                ) {
                    val nav = Navigation().apply { go(tab) }
                    val scale = DisplayScale(zoom, 100)
                    val content =
                        if (tab == 1)
                            prefs.copy(
                                accounts =
                                    List(120) {
                                        Account(label = "测试账号 " + (it + 1), signedIn = true)
                                    }
                            )
                        else prefs
                    val scene =
                        ImageComposeScene(w, h, density = Density(dpi)) {
                            DesktopScreen(scale, dark, true) {
                                App(rt, content, nav, GatewayPhase.STOPPED, {}, {})
                            }
                        }
                    try {
                        scene.render().close()
                        scene.render().use { image ->
                            assertEquals(w, image.width)
                            assertEquals(h, image.height)
                            val bytes = checkNotNull(image.encodeToData()).use { it.bytes }
                            assertTrue(bytes.size > 5000)
                            renders.resolve("tab-$tab-$w.png").writeBytes(bytes)
                        }
                    } finally {
                        scene.close()
                    }
                }
                preview(1120, 760, 1f, 0)
                for (tab in 0..3) preview(784, 525, 1f, tab)
                preview(1680, 1110, 1.5f, 0)
                preview(2240, 1510, 2f, 3, true)
                preview(1400, 940, 1.25f, 0)
                preview(1750, 1180, 1.25f, 1, true, 125)
                preview(1500, 910, 1f, 2, false, 200)
                preview(1920, 1050, 1.5f, 3, false, 110)
                preview(3840, 2060, 2f, 0, false, 110)
            }
        } finally {
            root.deleteRecursively()
        }
    }
}
