package com.gggateway.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import com.gggateway.app.*
import com.gggateway.gateway.*
import java.awt.GraphicsEnvironment
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.io.RandomAccessFile
import java.time.*
import java.time.format.DateTimeFormatter
import javax.imageio.ImageIO
import javax.swing.JOptionPane
import kotlin.math.roundToInt
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest

private val timeFormat =
    DateTimeFormatter.ofPattern("MM-dd HH:mm:ss").withZone(ZoneId.systemDefault())

fun stamp(ms: Long) = timeFormat.format(Instant.ofEpochMilli(ms))

internal val colors
    @Composable get() = MaterialTheme.colorScheme
internal val ink
    @Composable get() = colors.onSurface
internal val gray
    @Composable get() = colors.onSurfaceVariant
internal val accent
    @Composable get() = colors.primary
internal val red
    @Composable get() = colors.error

private class Frame(val scope: FrameWindowScope, val state: WindowState, val close: () -> Unit) {
    fun toggle() {
        state.placement =
            if (state.placement == WindowPlacement.Maximized) WindowPlacement.Floating
            else WindowPlacement.Maximized
    }
}

private val LocalFrame = staticCompositionLocalOf<Frame?> { null }

@Composable
private fun Header(content: @Composable () -> Unit) {
    val frame = LocalFrame.current
    if (frame == null) content()
    else
        Box(
            Modifier.fillMaxWidth()
                .pointerInput(frame) { detectTapGestures(onDoubleTap = { frame.toggle() }) }
                .dragTitleBar(frame.scope.window)
        ) { content() }
}

@Composable
private fun Controls(rt: DesktopRuntime) {
    val dark = colors.background.luminance() < .5f
    val frame = LocalFrame.current
    val max = frame?.state?.placement == WindowPlacement.Maximized
    IconButton({
        rt.perform {
            rt.state.update {
                it.copy(
                    config =
                        it.config.copy(appearance = if (dark) Appearance.LIGHT else Appearance.DARK)
                )
            }
        }
    }) {
        Icon(
            if (dark) BridgeIcons.Sun else BridgeIcons.Moon,
            if (dark) "切换浅色" else "切换深色",
            Modifier.size(21.dp),
            tint = gray,
        )
    }
    listOf("最小化", if (max) "还原" else "最大化", "关闭").forEachIndexed { i, label ->
        Box(
            Modifier.size(38.dp).clip(MaterialTheme.shapes.small).clickable(onClickLabel = label) {
                if (frame != null)
                    when (i) {
                        0 -> frame.state.isMinimized = true
                        1 -> frame.toggle()
                        else -> frame.close()
                    }
            },
            contentAlignment = Alignment.Center,
        ) {
            val c = ink
            Canvas(Modifier.size(12.dp)) {
                val w = 1.dp.toPx()
                val edge = size.width
                val end = androidx.compose.ui.geometry.Offset(edge, edge)
                val zero = androidx.compose.ui.geometry.Offset.Zero
                when (i) {
                    0 -> drawLine(c, zero.copy(y = center.y), end.copy(y = center.y), w)
                    1 -> {
                        val shift = if (max) 3.dp.toPx() else 0f
                        drawRect(
                            c,
                            zero.copy(y = shift),
                            androidx.compose.ui.geometry.Size(edge - shift, edge - shift),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(w),
                        )
                        if (max) {
                            drawLine(c, zero.copy(x = shift), zero.copy(x = edge), w)
                            drawLine(c, zero.copy(x = edge), end.copy(y = edge - shift), w)
                        }
                    }
                    else -> {
                        drawLine(c, zero, end, w)
                        drawLine(c, zero.copy(x = edge), zero.copy(y = edge), w)
                    }
                }
            }
        }
    }
}

class Navigation {
    var selected by mutableStateOf<InvocationRecord?>(null)

    fun openCall(r: InvocationRecord) {
        selected = r
        page = "调用详情"
    }

    var tab by mutableStateOf(0)
    var page by mutableStateOf("")
    var quota by mutableStateOf(false)
    var account by mutableStateOf<String?>(null)
    var record by mutableStateOf(0)
    var callStatus by mutableIntStateOf(0)
    var oldestFirst by mutableStateOf(false)
    var edit by mutableStateOf<Account?>(null)
    var sorting by mutableStateOf(false)
    var emails by mutableStateOf(false)
    var filter by mutableStateOf("")
    var setting by mutableStateOf("服务与接入")
    var pending by mutableStateOf(false)

    fun go(n: Int) {
        tab = n
        page = ""
        sorting = false
        quota = false
        account = null
        filter = ""
        record = 0
        callStatus = 0
        oldestFirst = false
        emails = false
    }

    fun add(old: Account? = null) {
        edit = old
        page = if (old == null) "添加账号" else "重新登录"
    }

    fun limits(id: String? = null) {
        go(1)
        quota = true
        account = id
    }

    fun calls(label: String = "") {
        go(2)
        filter = label
    }
}

internal fun desktopRendering() {
    System.getProperties().putIfAbsent("compose.scrolling.smooth.enabled", "false")
}

fun main() {
    desktopRendering()
    val root = File(System.getenv("LOCALAPPDATA"), "GGGateway").apply { mkdirs() }
    val lockFile = RandomAccessFile(root.resolve("instance.lock"), "rw")
    val lock = lockFile.channel.tryLock()
    if (lock == null) {
        JOptionPane.showMessageDialog(null, "GGGateway 已运行，请从系统托盘打开。")
        return
    }
    val appDir =
        File(System.getProperty("jpackage.app-path") ?: "GGGateway.exe").absoluteFile.parentFile
    val helper = File(System.getProperty("gg.helper") ?: appDir.resolve("app/web/GGWeb.exe").path)
    val runtime =
        try {
            DesktopRuntime(root, helper)
        } catch (e: Exception) {
            JOptionPane.showMessageDialog(
                null,
                "无法读取本地配置（${e.javaClass.simpleName}）。\n请使用原 Windows 用户登录，并检查 $root。原文件未被覆盖。",
            )
            return
        }
    val artwork = ImageIO.read(DesktopRuntime::class.java.getResource("/assets/AppIcon.png"))
    val icon = BitmapPainter(artwork.toComposeImageBitmap())
    val displayFile = root.resolve("desktop.json")
    val area = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds.size
    var layout = DisplayOptions.load(displayFile).within(area)
    val scale = DisplayScale(layout.zoom)
    try {
        application(exitProcessOnExit = false) {
            var visible by remember { mutableStateOf(true) }
            val nav = remember { Navigation() }
            LaunchedEffect(runtime) {
                withContext(Dispatchers.IO) { runtime.installer?.cleanOldDownloads() }
                while (isActive) {
                    if (runtime.updates.activePrompt.value == null) runtime.updates.check()
                    // Re-evaluate the 24-hour interval even when running in the tray.
                    delay(60 * 60 * 1000L)
                }
            }
            val phase by runtime.server.phase.collectAsState()
            var activation by remember { mutableIntStateOf(0) }
            val windowState =
                rememberWindowState(
                    width = layout.width.dp,
                    height = layout.height.dp,
                    placement =
                        if (layout.maximized) WindowPlacement.Maximized
                        else WindowPlacement.Floating,
                    position = WindowPosition(Alignment.Center),
                )
            LaunchedEffect(windowState) {
                snapshotFlow {
                        Triple(windowState.placement, windowState.size, windowState.isMinimized)
                    }
                    .collectLatest { (mode, size, minimized) ->
                        if (minimized) return@collectLatest
                        if (mode == WindowPlacement.Floating) delay(120)
                        if (
                            mode == WindowPlacement.Floating &&
                                size.isSpecified &&
                                size.width.value >= 1 &&
                                size.height.value >= 1
                        )
                            layout =
                                layout.copy(
                                    width = size.width.value.roundToInt(),
                                    height = size.height.value.roundToInt(),
                                    maximized = false,
                                )
                        else if (mode == WindowPlacement.Maximized)
                            layout = layout.copy(maximized = true)
                    }
            }
            val canHide =
                desktopTray(
                    artwork,
                    phase,
                    show = {
                        visible = true
                        windowState.isMinimized = false
                        activation++
                    },
                    toggle = { runtime.perform { runtime.toggle() } },
                    quit = ::exitApplication,
                )
            Window(
                onCloseRequest = { if (canHide) visible = false else exitApplication() },
                visible = visible,
                undecorated = true,
                transparent = true,
                title = "GGGateway",
                icon = icon,
                state = windowState,
                onPreviewKeyEvent = scale::shortcut,
            ) {
                DisposableEffect(window) {
                    val cleanup = installWorkArea(window)
                    onDispose { cleanup() }
                }
                LaunchedEffect(activation) {
                    if (activation > 0) {
                        window.toFront()
                        window.requestFocus()
                    }
                }
                val foreground = visible && !windowState.isMinimized
                val p by runtime.state.state.collectAsState()
                val dark =
                    when (p.config.appearance) {
                        Appearance.DARK -> true
                        Appearance.LIGHT -> false
                        else -> isSystemInDarkTheme()
                    }
                DesktopScreen(scale, dark, foreground, rounded = windowState.placement == WindowPlacement.Floating) {
                    val frame =
                        remember(window, canHide) {
                            Frame(this@Window, windowState) {
                                if (canHide) visible = false else exitApplication()
                            }
                        }
                    CompositionLocalProvider(
                        LocalFrame provides frame,
                        LocalTrayAvailable provides canHide,
                    ) {
                        App(
                            runtime,
                            p,
                            nav,
                            phase,
                            { if (canHide) visible = false },
                            { exitApplication() },
                        )
                    }
                }
            }
        }
    } finally {
        // Persist only the window geometry and zoom, once on a clean exit.
        runCatching {
            displayFile.writeText(codec.encodeToString(layout.copy(zoom = scale.selected)))
        }
        runtime.close()
        lock.release()
        lockFile.close()
    }
    kotlin.system.exitProcess(0)
}

@Composable
fun App(
    rt: DesktopRuntime,
    p: GatewayPreferences,
    n: Navigation,
    phase: GatewayPhase,
    hide: () -> Unit,
    quit: () -> Unit,
) {
    val compact = LocalCompact.current
    val side = if (compact) 16.dp else 26.dp
    val titles = listOf("概览", "账号", "记录", "设置")
    val icons =
        listOf(
            Icons.Outlined.Home,
            Icons.Outlined.Person,
            Icons.AutoMirrored.Outlined.List,
            Icons.Outlined.Settings,
        )
    val tabs = rememberSaveableStateHolder()
    val message by rt.notice.collectVisible()
    val snack = remember { SnackbarHostState() }
    UpdateDialog(rt, quit)
    LaunchedEffect(message) {
        if (message.isNotEmpty()) {
            snack.showSnackbar(message, withDismissAction = true)
            rt.notice.compareAndSet(message, "")
        }
    }
    Scaffold(containerColor = colors.background, snackbarHost = { SnackbarHost(snack) }) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Header {
                Box(
                    Modifier.fillMaxWidth().background(colors.surface),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        Modifier.fillMaxWidth()
                            .height(if (compact) 62.dp else 78.dp)
                            .padding(start = side, end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BrandTitle { n.go(0) }
                        Spacer(Modifier.weight(1f))
                        titles.forEachIndexed { i, s ->
                            val active = n.tab == i
                            val color = if (active) accent else gray
                            val highlight = colors.primaryContainer

                            Row(
                                Modifier.clip(CircleShape)
                                    .background(
                                        if (active) highlight
                                        else androidx.compose.ui.graphics.Color.Transparent
                                    )
                                    .clickable { n.go(i) }
                                    .padding(
                                        horizontal = if (compact) 9.dp else 16.dp,
                                        vertical = if (compact) 8.dp else 11.dp,
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                if (!compact) Icon(icons[i], s, Modifier.size(21.dp), tint = color)
                                Text(
                                    s,
                                    color = color,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                    fontSize = 15.sp,
                                )
                            }
                            Spacer(Modifier.width(4.dp))
                        }
                        Spacer(Modifier.weight(1f))
                        Status(rt, phase, p.regionPause != null)
                        Controls(rt)
                    }
                }
            }
            HorizontalDivider()
            Column(
                Modifier.widthIn(max = 1560.dp)
                    .fillMaxSize()
                    .padding(horizontal = side, vertical = if (compact) 8.dp else 14.dp),
                verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 10.dp),
            ) {
                if (n.page.isNotEmpty()) {
                    Row(Modifier.height(46.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton({ n.page = "" }) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回")
                        }
                        Text(n.page, fontWeight = FontWeight.Bold, fontSize = 21.sp)
                    }
                }
                key(n.tab, n.page) {
                    when (n.page) {
                        "添加账号",
                        "重新登录" ->
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                                Box(Modifier.widthIn(max = 590.dp)) { AddAccount(rt, n, p) }
                            }
                        "调用详情" -> n.selected?.let { CallDetails(rt, it) }
                        "模型目录" -> Models(rt)
                        "模型配额" -> Quotas(rt, p)
                        "" ->
                            tabs.SaveableStateProvider(n.tab) {
                                when (n.tab) {
                                    0 -> Overview(rt, p, n, phase)
                                    1 -> Accounts(rt, p, n)
                                    2 -> History(rt, n, p.config.saveCaptures)
                                    else -> Settings(rt, p.config, n, hide, quit)
                                }
                            }
                        else -> ServiceOptions(rt, p.config, n, hide, quit)
                    }
                }
            }
        }
    }
}

@Composable
fun Toolbar(title: String, content: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.weight(1f))
        content()
    }
}

@Composable
fun TwoPanes(
    leftWeight: Float = .48f,
    left: @Composable () -> Unit,
    right: @Composable () -> Unit,
) {
    Row(
        Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(if (LocalCompact.current) 14.dp else 20.dp),
    ) {
        Box(Modifier.weight(leftWeight)) { left() }
        Box(Modifier.weight(1f - leftWeight)) { right() }
    }
}

@Composable
fun ScrollPage(gap: Int = 12, content: @Composable ColumnScope.() -> Unit) {
    val scroll = rememberScrollState()
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxWidth()
                .verticalScroll(scroll)
                .padding(vertical = if (LocalCompact.current) 7.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(gap.dp),
            content = content,
        )
        VerticalScrollbar(
            rememberScrollbarAdapter(scroll),
            Modifier.align(Alignment.CenterEnd)
                .offset(x = if (LocalCompact.current) 7.dp else 12.dp)
                .width(7.dp)
                .fillMaxHeight(),
        )
    }
}

@Composable
fun Panel(
    mod: Modifier = Modifier,
    padding: Int = 14,
    spacing: Int = 10,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        mod.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = colors.surface,
        border = BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Column(
            Modifier.padding(padding.dp),
            verticalArrangement = Arrangement.spacedBy(spacing.dp),
            content = content,
        )
    }
}

@Composable
fun Lead(s: String) = Text(s, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, color = ink)

@Composable
fun Hint(s: String, mod: Modifier = Modifier) =
    Text(s, mod, style = MaterialTheme.typography.bodySmall, color = gray)

@Composable
fun Tiny(s: String, click: () -> Unit) {
    TextButton(onClick = click, contentPadding = PaddingValues(6.dp)) { Text(s, fontSize = 14.sp) }
}

@Composable
fun Caption(s: String) =
    Text(
        s,
        Modifier.padding(start = 2.dp),
        color = gray,
        style = MaterialTheme.typography.labelLarge,
    )

@Composable
fun Next() =
    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(17.dp), tint = gray)

@Composable
fun Segments(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        labels.forEachIndexed { i, s ->
            SegmentedButton(
                selected == i,
                { onSelect(i) },
                SegmentedButtonDefaults.itemShape(i, labels.size),
                colors =
                    SegmentedButtonDefaults.colors(
                        activeContainerColor = colors.primaryContainer,
                        activeContentColor = accent,
                        inactiveContainerColor = colors.background,
                    ),
                label = { Text(s, maxLines = 1, fontSize = 13.sp) },
            )
        }
    }
}

fun DesktopRuntime.copyText(label: String, value: String) {
    Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(value), null)
    notice.value = "已复制$label"
}
