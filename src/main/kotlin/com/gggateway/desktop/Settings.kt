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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import com.gggateway.app.*
import com.gggateway.gateway.*
import java.time.*
import kotlinx.coroutines.*

@Composable
fun Field(
    label: String,
    text: String,
    mod: Modifier = Modifier,
    secret: Boolean = false,
    multi: Boolean = false,
    change: (String) -> Unit,
) {
    OutlinedTextField(
        text,
        change,
        modifier = mod.fillMaxWidth(),
        label = { Text(label) },
        singleLine = !multi,
        visualTransformation =
            if (secret) PasswordVisualTransformation() else VisualTransformation.None,
    )
}

@Composable
fun SwitchLine(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = ink)
        Switch(value, onChange)
    }
}

@Composable
fun Step(label: String, n: Int, range: IntRange, set: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Tiny("−") { set((n - 1).coerceIn(range)) }
        Text(n.toString())
        Tiny("＋") { set((n + 1).coerceIn(range)) }
    }
}

private val selectedSetting = compositionLocalOf { "" }

@Composable
private fun Setting(
    icon: ImageVector,
    title: String,
    value: String,
    first: Boolean = false,
    expand: Boolean = false,
    go: () -> Unit,
) {
    if (!first) HorizontalDivider(Modifier.padding(start = 60.dp))
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = 46.dp)
            .background(
                if (selectedSetting.current == title) colors.primaryContainer else Color.Transparent
            )
            .clickable(onClick = go)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(34.dp).background(colors.primaryContainer, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, Modifier.size(18.dp), tint = accent)
        }
        Text(
            title,
            Modifier.weight(1f),
            fontSize = 15.sp,
            color = if (selectedSetting.current == title) accent else ink,
        )
        Text(value, maxLines = 1, fontSize = 12.sp, color = if (expand) accent else gray)
        if (expand)
            Icon(Icons.Outlined.KeyboardArrowDown, null, Modifier.size(18.dp), tint = accent)
        else Next()
    }
}

@Composable
fun Settings(
    rt: DesktopRuntime,
    c: GatewayConfig,
    n: Navigation,
    hide: () -> Unit,
    quit: () -> Unit,
) {
    val calls by rt.calls.savedBytes.collectVisible()
    val logs by rt.logs.savedBytes.collectVisible()
    val captures by rt.captures.summaries.collectVisible()
    val captureSize = remember(captures) { captures.sumOf { it.byteSize } }
    val display = LocalDisplay.current
    val zoom = LocalAppliedZoom.current
    var zoomMenu by remember { mutableStateOf(false) }
    fun mb(bytes: Long) = "%.2f MB".format(bytes / 1048576.0)
    var appearance by remember { mutableStateOf(false) }
    Toolbar("设置")
    TwoPanes(
        .405f,
        left = {
            CompositionLocalProvider(selectedSetting provides n.setting) {
                ScrollPage(8) {
                    Caption("服务与运行")
                    Panel(padding = 0, spacing = 0) {
                        Setting(
                            BridgeIcons.Server,
                            "服务与接入",
                            "${c.port} · " + if (c.allowLan) "局域网" else "本机",
                            true,
                        ) {
                            n.setting = "服务与接入"
                        }
                        Setting(BridgeIcons.Moon, "后台运行", "系统托盘") { n.setting = "后台运行" }
                        Setting(
                            BridgeIcons.Bolt,
                            "签名与重试",
                            if (c.autoRetry) "完整网页 · 重试 ${c.retryCount} 次" else "完整网页",
                        ) {
                            n.setting = "签名与重试"
                        }
                        Setting(
                            BridgeIcons.Chart,
                            "模型配额",
                            if (rt.quotas.hasCustomizations()) "自定义" else "默认",
                        ) {
                            n.setting = "模型配额"
                        }
                    }
                    Caption("数据")
                    Panel(padding = 0, spacing = 0) {
                        Setting(BridgeIcons.ListDoc, "调用记录", mb(calls), true) { n.setting = "调用记录" }
                        Setting(BridgeIcons.Terminal, "运行日志", mb(logs)) { n.setting = "运行日志" }
                        Setting(
                            BridgeIcons.Swap,
                            "请求与响应",
                            (if (c.saveCaptures) "已开启" else "已关闭") + " · " + mb(captureSize),
                        ) {
                            n.setting = "请求与响应"
                        }
                    }
                    Caption("通用")
                    Panel(padding = 0, spacing = 0) {
                        Box {
                            Setting(BridgeIcons.Palette, "外观", c.appearance.label, true, true) {
                                appearance = true
                            }
                            DropdownMenu(appearance, { appearance = false }) {
                                Appearance.entries.forEach { item ->
                                    DropdownMenuItem(
                                        { Text(item.label) },
                                        {
                                            appearance = false
                                            rt.perform {
                                                rt.state.update {
                                                    it.copy(
                                                        config = it.config.copy(appearance = item)
                                                    )
                                                }
                                            }
                                        },
                                    )
                                }
                            }
                        }
                        Box {
                            Setting(
                                Icons.Outlined.Search,
                                "界面缩放",
                                if (display.selected == 0) "跟随 Windows · $zoom%" else "$zoom%",
                                expand = true,
                            ) {
                                zoomMenu = true
                            }
                            DropdownMenu(zoomMenu, { zoomMenu = false }) {
                                listOf(0).plus(zoomSteps).forEach { step ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                if (step == 0) "跟随 Windows  (Ctrl+0)" else "$step%"
                                            )
                                        },
                                        onClick = {
                                            display.selected = step
                                            zoomMenu = false
                                        },
                                        trailingIcon = {
                                            if (display.selected == step)
                                                Icon(Icons.Outlined.Check, null, tint = accent)
                                        },
                                    )
                                }
                                HorizontalDivider()
                                Hint("Ctrl + / −  调整大小", Modifier.padding(12.dp))
                                if (zoom < display.requested)
                                    Hint("放大窗口可显示 ${display.requested}%", Modifier.padding(12.dp))
                            }
                        }
                        Setting(BridgeIcons.InfoCircle, "关于", APP_VERSION) { n.setting = "关于" }
                    }
                }
            }
        },
        right = {
            Column {
                key(n.setting) {
                    if (n.setting == "模型配额") {
                        Lead("模型配额")
                        Quotas(rt, rt.state.state.collectVisible().value)
                    } else ServiceOptions(rt, c, n, hide, quit)
                }
            }
        },
    )
}

@Composable
fun ServiceOptions(
    rt: DesktopRuntime,
    config: GatewayConfig,
    n: Navigation,
    hide: () -> Unit,
    quit: () -> Unit,
) {
    var c by remember(config) { mutableStateOf(config) }
    var port by remember(config) { mutableStateOf(config.port.toString()) }
    var show by remember { mutableStateOf(false) }
    val busy by rt.busy.collectVisible()
    Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(n.setting, Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 18.sp)
        if (n.setting != "关于" && n.setting != "后台运行")
            Button(
                {
                    val value = c.copy(port = port.toIntOrNull() ?: 0, apiKey = c.apiKey.trim())
                    val name = n.setting
                    rt.perform("设置已保存") {
                        if (name == "服务与接入") rt.apply(value)
                        else
                            rt.state.update { p ->
                                p.copy(
                                    config =
                                        when (name) {
                                            "签名与重试" ->
                                                p.config.copy(
                                                    autoRetry = value.autoRetry,
                                                    retryCount = value.retryCount,
                                                    retryIntervalMs = value.retryIntervalMs,
                                                    sseKeepalive = value.sseKeepalive,
                                                )
                                            "调用记录" ->
                                                p.config.copy(
                                                    retainInvocations = value.retainInvocations,
                                                    invocationDays = value.invocationDays,
                                                )
                                            "运行日志" ->
                                                p.config.copy(
                                                    retainLogs = value.retainLogs,
                                                    logDays = value.logDays,
                                                )
                                            "请求与响应" ->
                                                p.config.copy(
                                                    saveCaptures = value.saveCaptures,
                                                    captureHours = value.captureHours,
                                                )
                                            else -> p.config
                                        }
                                )
                            }
                    }
                },
                enabled = !busy,
            ) {
                Text("保存")
            }
    }
    ScrollPage {
        when (n.setting) {
            "服务与接入" -> {
                Panel {
                    Field("监听端口", port) { port = it.filter(Char::isDigit).take(5) }
                    Field("API Key", c.apiKey, secret = !show) { c = c.copy(apiKey = it) }
                    Row {
                        Tiny(if (show) "隐藏密钥" else "显示密钥") { show = !show }
                        Tiny("生成新密钥") { c = c.copy(apiKey = LocalApiKey.generate()) }
                    }
                    SwitchLine("监听 IPv6 回环地址", c.ipv6Loopback) { c = c.copy(ipv6Loopback = it) }
                    SwitchLine("允许局域网访问", c.allowLan) { c = c.copy(allowLan = it) }
                    if (c.allowLan) Hint("局域网采用 HTTP，请仅在可信网络中启用。")
                }
                Caption("Cloudflare Tunnel")
                Panel {
                    SwitchLine("开启公网 HTTPS 接入", c.cloudflareTunnelEnabled) {
                        c = c.copy(cloudflareTunnelEnabled = it)
                    }
                    if (c.cloudflareTunnelEnabled) {
                        Hint("将隧道域名指向 http://127.0.0.1:$port，公网调用需要 API Key。")
                        Field("Tunnel Token 或安装命令", c.cloudflareTunnelToken, secret = true) {
                            c = c.copy(cloudflareTunnelToken = it)
                        }
                        Step("并发连接数", c.cloudflareTunnelConnections, 1..4) {
                            c = c.copy(cloudflareTunnelConnections = it)
                        }
                    }
                    if (c.cloudflareTunnelToken.isNotEmpty())
                        Tiny("清除隧道配置") {
                            c = c.copy(cloudflareTunnelToken = "", cloudflareTunnelEnabled = false)
                        }
                }
                Hint("保存接入设置时将重启运行中的服务，当前对话可能中断。")
            }
            "后台运行" ->
                Panel {
                    Lead("Windows 系统托盘")
                    Hint("关闭主窗口时保留后台服务。双击托盘图标可恢复窗口，右键可管理服务或退出。")
                    if (LocalTrayAvailable.current) Button(hide) { Text("收起到托盘") }
                    Tiny("退出 GGGateway") { quit() }
                }
            "关于" -> {
                UpdateSettings(rt.updates)
                Panel {
                    GatewayBrandMark(Modifier.size(54.dp))
                    Lead("GGGateway  $APP_VERSION")
                    Hint("Windows x64   ·   AGPL-3.0")
                    Hint("基于 GoldenglowMeow/GGGateway 的桌面移植。系统浏览器可打开 Google 账号页，不能自动同步登录状态。")
                    Tiny("打开 GitHub 仓库") {
                        rt.perform {
                            java.awt.Desktop.getDesktop()
                                .browse(java.net.URI(rt.updates.repositoryUrl ?: return@perform))
                        }
                    }
                    Tiny("退出 GGGateway") { quit() }
                }
            }
            "签名与重试" ->
                Panel {
                    Lead("完整网页兼容")
                    Hint("通过 Windows WebView2 独立加载各账号的 AI Studio 网页。")
                    SwitchLine("失败后自动重试", c.autoRetry) { c = c.copy(autoRetry = it) }
                    if (c.autoRetry) {
                        Step("最多重试次数", c.retryCount, 1..5) { c = c.copy(retryCount = it) }
                        Step("重试间隔（秒）", c.retryIntervalMs / 1000, 0..60) {
                            c = c.copy(retryIntervalMs = it * 1000)
                        }
                    }
                    SwitchLine("流式响应心跳", c.sseKeepalive) { c = c.copy(sseKeepalive = it) }
                }
            "调用记录" ->
                Panel {
                    SwitchLine("保存调用记录", c.retainInvocations) { c = c.copy(retainInvocations = it) }
                    Step("保留天数", c.invocationDays, 1..365) { c = c.copy(invocationDays = it) }
                    Hint("关闭记录会影响本机的配额统计。")
                }
            "运行日志" ->
                Panel {
                    SwitchLine("保存运行日志", c.retainLogs) { c = c.copy(retainLogs = it) }
                    Step("保留天数", c.logDays, 1..365) { c = c.copy(logDays = it) }
                }
            "请求与响应" ->
                Panel {
                    SwitchLine("保存请求与响应", c.saveCaptures) { c = c.copy(saveCaptures = it) }
                    Hint("仅供本机排障。记录可能包含对话内容和隐私信息，默认关闭。")
                    Step("保留小时数", c.captureHours, 1..8760) { c = c.copy(captureHours = it) }
                }
        }
    }
}
