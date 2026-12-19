package com.gggateway.desktop

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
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
    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun windowCornersUsePartialAlphaOnlyWhenFloating() {
        for (dpi in listOf(1f, 1.25f, 1.5f, 2f)) {
            var rounded by mutableStateOf(true)
            val scene = ImageComposeScene(96, 96, density = Density(dpi)) {
                Box(Modifier.fillMaxSize().windowCorners(rounded).background(Color.White))
            }
            try {
                for (floating in listOf(true, false, true)) {
                    rounded = floating
                    scene.render().close()
                    val image = scene.render().use { frame ->
                        checkNotNull(frame.encodeToData()).use {
                            javax.imageio.ImageIO.read(it.bytes.inputStream())
                        }
                    }
                    for (x in listOf(0, 95)) for (y in listOf(0, 95)) {
                        fun alpha(i: Int, j: Int) = image.getRGB(kotlin.math.abs(x-i), kotlin.math.abs(y-j)) ushr 24
                        assertEquals(if (floating) 0 else 255, alpha(0, 0))
                        assertEquals(255, alpha(30, 0))
                        val partial = (0..24).sumOf { i -> (0..24).count { j -> alpha(i, j) in 1..254 } }
                        if (floating) assertTrue(partial >= 8, "dpi=$dpi x=$x y=$y blended=$partial")
                        else assertEquals(0, partial)
                    }
                }
            } finally {
                scene.close()
            }
        }
    }

    @OptIn(InternalComposeUiApi::class, ExperimentalComposeUiApi::class)
    @Test
    fun zoomKeysStepThroughPreferenceWhileWindowIsSmall() {
        val scale = DisplayScale(150)
        scale.actual = appliedZoom(scale.requested, 760f, 510f)
        fun press(key: Key) {
            assertTrue(scale.shortcut(KeyEvent(key = key, type = KeyEventType.KeyDown, isCtrlPressed = true)))
        }
        press(Key.Equals)
        assertEquals(175, scale.selected)
        press(Key.NumPadAdd)
        assertEquals(200, scale.selected)
        press(Key.Minus)
        assertEquals(175, scale.selected)
        press(Key.Zero)
        assertEquals(0, scale.selected)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun cachedUpdateDoesNotInterruptBackgroundOperation() {
        val root = Files.createTempDirectory("GGGateway-prompt-").toFile()
        try {
            val store = DesktopUpdateStore(root.resolve("updates.properties"))
            store.setCachedVersion("WLY-666/GGGateway", "9.9.9")
            DesktopRuntime(root, File("unused")).use { rt ->
                rt.updates.showAvailable()
                assertNotNull(rt.updates.activePrompt.value)
                var foreground by mutableStateOf(false)
                val scene =
                    ImageComposeScene(760, 510, density = Density(1f)) {
                        DesktopScreen(DisplayScale(100), true, foreground) {
                            UpdateDialog(rt) { fail("Unexpected quit") }
                        }
                    }
                try {
                    val hidden =
                        scene.render().use {
                            checkNotNull(it.encodeToData()).use { data -> data.bytes }
                        }
                    foreground = true
                    repeat(5) { scene.render().close() }
                    val visible =
                        scene.render().use {
                            checkNotNull(it.encodeToData()).use { data -> data.bytes }
                        }
                    File("build/previews")
                        .apply { mkdirs() }
                        .resolve("update.png")
                        .writeBytes(visible)
                    assertTrue(visible.size > hidden.size)
                    rt.updates.ignoreForSession("9.9.9")
                    repeat(5) { scene.render().close() }
                    val dismissed =
                        scene.render().use {
                            checkNotNull(it.encodeToData()).use { data -> data.bytes }
                        }
                    assertContentEquals(hidden, dismissed)
                } finally {
                    scene.close()
                }
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun tokenBreakdownMatchesMobileAndPreservesTotals() {
        val record = InvocationRecord(inputTokens = 43427, outputTokens = 2531)
        val parts = tokenParts(record)
        assertEquals(listOf("未缓存输入", "缓存命中", "思考", "输出正文"), parts.map { it.first })
        assertEquals(listOf(945, 0, 0, 55), tokenShares(parts.map { it.second }))
        val mixed =
            record.copy(inputTokens = 12, cacheTokens = 8, toolInputTokens = 2, thinkingTokens = 7)
        assertEquals(listOf(4L, 8L, 2L, 7L, 2531L), tokenParts(mixed).map { it.second })
        assertEquals(
            mixed.inputTotal!! + mixed.outputTotal!!,
            tokenParts(mixed).sumOf { it.second },
        )
        assertEquals(0L, tokenParts(record.copy(cacheTokens = 99999)).first().second)
        assertEquals(listOf(334, 333, 333), tokenShares(listOf(1, 1, 1)))
        assertTrue(tokenShares(listOf(0, 0)).isEmpty())
        assertEquals(1000, tokenShares(listOf(Long.MAX_VALUE, Long.MAX_VALUE)).sum())
    }

    @Test
    fun requestInformationShowsOnlyRelevantValues() {
        val r =
            InvocationRecord(
                model = "pg-demo",
                upstreamModel = "demo",
                path = "/chat/completions",
                accountLabel = "演示",
                tier = AccountTier.PRO,
                status = InvocationStatus.SUCCESS,
                finishReason = "STOP",
                clientFinishReason = "tool_calls",
                tools = listOf("get_weather"),
                retryCount = 1,
                continued = 2,
                groundingSources = 3,
            )
        val fields = requestFields(r).toMap()
        assertEquals("模型默认", fields["思考配置"])
        assertEquals("演示 · Pro", fields["命中账号"])
        assertEquals("1 次 / 2 轮", fields["重试 / 续写"])
        assertEquals("STOP", fields["上游结束原因"])
        assertEquals("tool_calls", fields["客户端结束原因"])
        assertEquals("get_weather", fields["工具"])
        assertEquals("3 个", fields["搜索来源"])
        val failed =
            requestFields(
                    r.copy(
                        status = InvocationStatus.ERROR,
                        clientFinishReason = "STOP",
                        errorStatus = "TIMEOUT",
                        thinking = "HIGH",
                    )
                )
                .toMap()
        assertNull(failed["客户端结束原因"])
        assertNotNull(failed["最后尝试账号"])
        assertEquals("TIMEOUT", failed["错误类型"])
        assertEquals("HIGH", failed["思考配置"])
    }

    @Test
    fun workAreaKeepsMonitorOffsetsAndTaskbar() {
        assertEquals(
            java.awt.Rectangle(-1920, 40, 1920, 1040),
            workBounds(java.awt.Rectangle(-1920, 0, 1920, 1080), java.awt.Insets(40, 0, 0, 0)),
        )
        assertEquals(
            java.awt.Rectangle(56, 0, 1992, 1104),
            workBounds(java.awt.Rectangle(0, 0, 2048, 1152), java.awt.Insets(0, 56, 48, 0)),
        )
    }

    @Test
    fun zoomFitIsContinuous() {
        val results = (760..1450).map { appliedZoom(200, it.toFloat(), 1000f) }
        assertTrue(results.zipWithNext().all { (a, b) -> b - a in 0..1 })
        assertEquals(100, DisplayScale(0).requested)
        assertEquals(100, appliedZoom(100, 2048f, 1152f))
    }

    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    @Test
    fun hitTargetsFollowResizeAndDpi() {
        for (dpi in listOf(1f, 1.25f, 1.5f, 2f)) {
            val scale = DisplayScale(0)
            var hits = 0
            var density = 0f
            val scene =
                ImageComposeScene(
                    (2048 * dpi).toInt(),
                    (1152 * dpi).toInt(),
                    density = Density(dpi),
                ) {
                    DesktopScreen(scale, false, true) {
                        density = androidx.compose.ui.platform.LocalDensity.current.density
                        Box(Modifier.fillMaxSize()) {
                            Box(Modifier.align(Alignment.TopEnd).size(38.dp).clickable { hits++ })
                        }
                    }
                }
            try {
                for ((width, height, zoom) in
                    listOf(
                        Triple(1120, 760, 0),
                        Triple(2048, 1152, 150),
                        Triple(760, 510, 150),
                        Triple(1120, 760, 0),
                    )) {
                    scale.selected = zoom
                    scene.constraints =
                        Constraints.fixed((width * dpi).toInt(), (height * dpi).toInt())
                    scene.render().close()
                    val expected =
                        dpi *
                            appliedZoom(
                                if (zoom == 0) 100 else zoom,
                                width.toFloat(),
                                height.toFloat(),
                            ) / 100f
                    assertEquals(expected, density, .001f)
                    val point = Offset((width * dpi).toInt() - 19 * expected, 19 * expected)
                    val last = hits
                    scene.sendPointerEvent(PointerEventType.Press, position = point)
                    scene.sendPointerEvent(PointerEventType.Release, position = point)
                    scene.render().close()
                    assertEquals(last + 1, hits)
                }
            } finally {
                scene.close()
            }
        }
    }

    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    @Test
    fun recordHoverAndClick() {
        val nav = Navigation()
        val record =
            InvocationRecord(
                model = "demo-model",
                accountLabel = "账号 1",
                httpStatus = 200,
                status = InvocationStatus.SUCCESS,
                inputTokens = 41274,
                outputTokens = 2264,
                ttftMs = 102760,
                durationMs = 103660,
            )
        for (width in listOf(760, 1480)) {
            val scene =
                ImageComposeScene(width, 525, density = Density(1f)) {
                    DesktopScreen(DisplayScale(100, 100), false, true) {
                        androidx.compose.material3.Surface(color = colors.background) {
                            Column(
                                Modifier.fillMaxSize().padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Caption(stamp(record.startedAt).take(5) + "   ·   1 条")
                                TableHead()
                                CallRow(record, nav, standalone = true)
                            }
                        }
                    }
                }
            try {
                scene.render(0L).close()
                val point = Offset(width / 2f, 116f)
                scene.sendPointerEvent(PointerEventType.Move, position = point)
                repeat(15) { scene.render(it * 16666667L).close() }
                scene.render(300000000L).use { img ->
                    val folder = File("build/previews").apply { mkdirs() }
                    folder
                        .resolve("hover-$width.png")
                        .writeBytes(checkNotNull(img.encodeToData()).use { it.bytes })
                }
                scene.sendPointerEvent(PointerEventType.Press, position = point)
                scene.sendPointerEvent(PointerEventType.Release, position = point)
                scene.render().close()
                assertEquals(record, nav.selected)
                nav.selected = null
            } finally {
                scene.close()
            }
        }
    }

    @Test
    fun activeClockStopsAtCompletion() {
        val r = InvocationRecord(startedAt = 1000, status = InvocationStatus.ACTIVE)
        assertEquals(250L, elapsedMs(r, 1250))
        assertEquals(0L, elapsedMs(r, 950))
        assertEquals(
            420L,
            elapsedMs(r.copy(status = InvocationStatus.SUCCESS, durationMs = 420), 9000),
        )
    }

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
        assertEquals(102, appliedZoom(200, 740f, 460f))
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
        val renders = File("build/previews").apply { mkdirs() }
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
                    val nav =
                        Navigation().apply {
                            if (tab == 5 || tab == 6) {
                                go(3)
                                setting = if (tab == 5) "关于" else "重试与心跳"
                            } else if (tab != 4) go(tab)
                            else
                                openCall(
                                    InvocationRecord(
                                        id = "12345678-abcd-4321-abcd-000000000017",
                                        protocol = ApiProtocol.OPENAI,
                                        model = "pg-gemini-demo",
                                        upstreamModel = "gemini-demo",
                                        finishReason = "STOP",
                                        clientFinishReason = "tool_calls",
                                        tools = listOf("get_weather"),
                                        delivery = "流式（SSE）",
                                        accountLabel = "演示账号",
                                        tier = AccountTier.PRO,
                                        path = "/v1/chat/completions",
                                        status = InvocationStatus.SUCCESS,
                                        httpStatus = 200,
                                        ttftMs = 1250,
                                        durationMs = 5420,
                                        inputTokens = 10520,
                                        outputTokens = 215,
                                        thinkingTokens = 45,
                                        cacheTokens = 2104,
                                        toolCallCount = 1,
                                        generationStartMs = 1250,
                                        generationStartTokens = 1,
                                        generationEndMs = 5410,
                                        events =
                                            listOf(
                                                InvocationEvent(0, "收到请求"),
                                                InvocationEvent(18, "选中账号", "轮询调度 · 演示账号"),
                                                InvocationEvent(36, "签名完成", "18 ms"),
                                                InvocationEvent(1250, "收到首包"),
                                                InvocationEvent(4100, "工具调用", "get_weather"),
                                                InvocationEvent(5420, "请求完成", "HTTP 200"),
                                            ),
                                    )
                                )
                        }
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
                            DesktopScreen(scale, dark, true, rounded = true) {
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
                preview(1120, 850, 1f, 4, true)
                preview(1240, 1090, 1f, 4, true)
                preview(1120, 820, 1f, 5)
                preview(760, 510, 1f, 5, true)
                preview(760, 510, 1f, 6)
                preview(760, 510, 1f, 4)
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
