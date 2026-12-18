package com.gggateway.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import com.gggateway.app.*
import com.gggateway.gateway.*
import java.awt.Dimension
import java.awt.SystemTray
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.io.RandomAccessFile
import java.time.*
import java.time.format.DateTimeFormatter
import javax.imageio.ImageIO
import javax.swing.JOptionPane
import kotlinx.coroutines.*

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

class Navigation {
    var tab by mutableStateOf(0)
    var page by mutableStateOf("")
    var quota by mutableStateOf(false)
    var account by mutableStateOf<String?>(null)
    var record by mutableStateOf(0)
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

fun main() {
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
    val icon =
        BitmapPainter(
            ImageIO.read(DesktopRuntime::class.java.getResource("/assets/AppIcon.png"))
                .toComposeImageBitmap()
        )
    try {
        application(exitProcessOnExit = false) {
            var visible by remember { mutableStateOf(true) }
            val nav = remember { Navigation() }
            val phase by runtime.server.phase.collectAsState()
            val canHide = SystemTray.isSupported()
            val windowState =
                rememberWindowState(
                    width =
                        minOf(
                                1120,
                                java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment()
                                    .maximumWindowBounds
                                    .width - 26,
                            )
                            .dp,
                    height =
                        minOf(
                                800,
                                java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment()
                                    .maximumWindowBounds
                                    .height - 32,
                            )
                            .dp,
                    position = WindowPosition(Alignment.Center),
                )
            if (canHide)
                Tray(
                    icon,
                    tooltip = "GGGateway · " + if (phase == GatewayPhase.RUNNING) "运行中" else "待机",
                    onAction = {
                        visible = true
                        windowState.isMinimized = false
                    },
                    menu = {
                        Item(
                            "显示主窗口",
                            onClick = {
                                visible = true
                                windowState.isMinimized = false
                            },
                        )
                        Item(
                            if (phase == GatewayPhase.STOPPED) "启动网关" else "停止网关",
                            onClick = { runtime.perform { runtime.toggle() } },
                        )
                        Separator()
                        Item("退出 GGGateway", onClick = ::exitApplication)
                    },
                )
            Window(
                onCloseRequest = { if (canHide) visible = false else exitApplication() },
                visible = visible,
                title = "GGGateway",
                icon = icon,
                state = windowState,
            ) {
                window.minimumSize = Dimension(800, 570)
                val p by runtime.state.state.collectAsState()
                val dark =
                    when (p.config.appearance) {
                        Appearance.DARK -> true
                        Appearance.LIGHT -> false
                        else -> isSystemInDarkTheme()
                    }
                MaterialTheme(colorScheme = bridgeColors(dark)) {
                    App(runtime, p, nav, phase, { visible = false }, { exitApplication() })
                }
            }
        }
    } finally {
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
    val titles = listOf("概览", "账号", "记录", "设置")
    val icons =
        listOf(
            Icons.Outlined.Home,
            Icons.Outlined.Person,
            Icons.AutoMirrored.Outlined.List,
            Icons.Outlined.Settings,
        )
    val message by rt.notice.collectAsState()
    val snack = remember { SnackbarHostState() }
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
            Box(
                Modifier.fillMaxWidth().background(colors.surface),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    Modifier.widthIn(max = 1440.dp)
                        .fillMaxWidth()
                        .height(78.dp)
                        .padding(horizontal = 26.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BrandTitle { n.go(0) }
                    Spacer(Modifier.weight(1f))
                    titles.forEachIndexed { i, s ->
                        val active = n.tab == i
                        val color = if (active) accent else gray
                        Row(
                            Modifier.clip(CircleShape)
                                .background(
                                    if (active) colors.primaryContainer else Color.Transparent
                                )
                                .clickable { n.go(i) }
                                .padding(horizontal = 18.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            Icon(icons[i], s, Modifier.size(21.dp), tint = color)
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
                    if (SystemTray.isSupported()) {
                        Spacer(Modifier.width(12.dp))
                        IconButton(hide) {
                            Icon(
                                BridgeIcons.Moon,
                                "收起到托盘",
                                tint = gray,
                                modifier = Modifier.size(21.dp),
                            )
                        }
                    }
                }
            }
            HorizontalDivider()
            Column(
                Modifier.widthIn(max = 1440.dp)
                    .fillMaxSize()
                    .padding(horizontal = 26.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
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
                        "模型目录" -> Models(rt)
                        "模型配额" -> Quotas(rt, p)
                        "" ->
                            when (n.tab) {
                                0 -> Overview(rt, p, n, phase)
                                1 -> Accounts(rt, p, n)
                                2 -> History(rt, n)
                                else -> Settings(rt, p.config, n, hide, quit)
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
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        Box(Modifier.weight(leftWeight)) { left() }
        Box(Modifier.weight(1f - leftWeight)) { right() }
    }
}

@Composable
fun ScrollPage(gap: Int = 12, content: @Composable ColumnScope.() -> Unit) {
    val scroll = rememberScrollState()
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(scroll).padding(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(gap.dp),
            content = content,
        )
        VerticalScrollbar(
            rememberScrollbarAdapter(scroll),
            Modifier.align(Alignment.CenterEnd).offset(x = 12.dp).width(5.dp).fillMaxHeight(),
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
