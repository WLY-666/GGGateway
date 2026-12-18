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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import com.gggateway.app.*
import com.gggateway.gateway.*
import java.time.*
import java.time.format.DateTimeFormatter
import kotlin.math.max
import kotlinx.coroutines.*

@Composable
fun Counter() {
    var now by remember { mutableStateOf(Instant.now()) }
    LaunchedEffect(Unit) {
        while (isActive) {
            delay(1000)
            now = Instant.now()
        }
    }
    val next = QuotaDay.next(now)
    val local = next.atZone(ZoneId.systemDefault())
    val whenText = if (local.toLocalDate() == LocalDate.now()) "今日" else "明日"
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(BridgeIcons.Clock, null, Modifier.size(13.dp), tint = gray)
        Hint(
            "距额度刷新 ${clock((next.epochSecond-now.epochSecond).coerceAtLeast(0))} · $whenText ${local.format(DateTimeFormatter.ofPattern("HH:mm"))}"
        )
    }
}

private fun clock(s: Long) = "%02d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60)

@Composable
fun cycle(rt: DesktopRuntime): List<InvocationRecord> {
    val day by rt.day.collectAsState()
    val revision by rt.calls.revision.collectAsState()
    val records by
        produceState<List<InvocationRecord>>(emptyList(), day, revision) {
            value = rt.calls.query(QuotaDay.start().toEpochMilli())
        }
    return records
}

@Composable
fun BrandTitle(action: () -> Unit) {
    val shift = with(LocalDensity.current) { 1.dp.roundToPx() }
    Row(
        Modifier.clickable(onClick = action).padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GatewayBrandMark(Modifier.size(30.dp).alignBy { it.measuredHeight - shift })
        Text(
            "ateway",
            Modifier.alignBy(FirstBaseline).offset(x = (-2.4).dp),
            color = ink,
            fontSize = 29.sp,
            letterSpacing = (-0.7).sp,
        )
        Text(
            "v0.1.0",
            Modifier.alignBy(FirstBaseline).padding(start = 5.dp),
            color = gray,
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

@Composable
fun Status(rt: DesktopRuntime, phase: GatewayPhase, paused: Boolean) {
    val start by rt.server.runningSince.collectAsState()
    var now by remember { mutableLongStateOf(System.nanoTime() / 1000000) }
    LaunchedEffect(start) {
        while (start != null) {
            now = System.nanoTime() / 1000000
            delay(1000)
        }
    }
    val running = phase == GatewayPhase.RUNNING
    val tone =
        when {
            paused -> red
            running -> positive()
            phase == GatewayPhase.STARTING -> colors.tertiary
            else -> gray
        }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Dot(tone)
        Spacer(Modifier.width(6.dp))
        Text(
            when {
                paused -> "已暂停"
                running -> clock(max(0, now - (start ?: now)) / 1000)
                phase == GatewayPhase.STARTING -> "启动中"
                else -> "未运行"
            },
            color = tone,
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

@Composable fun Dot(tone: Color) = Box(Modifier.size(7.dp).background(tone, CircleShape))

@Composable
fun Overview(rt: DesktopRuntime, p: GatewayPreferences, n: Navigation, phase: GatewayPhase) {
    val config = p.config
    val tunnel by rt.tunnel.status.collectAsState()
    val addresses by rt.addresses.collectAsState()
    val busy by rt.busy.collectAsState()
    val recent = cycle(rt)
    val running = phase == GatewayPhase.RUNNING
    val available = p.accounts.count { it.available && it.cooldown("") == null }
    ScrollPage(16) {
        if (p.regionPause != null)
            Panel {
                Text(p.regionPause, color = red)
                Tiny("恢复调用") {
                    rt.perform {
                        rt.state.update { it.copy(regionPause = null) }
                        rt.client.refreshAll()
                    }
                }
            }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Column(Modifier.weight(.54f), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                Panel(padding = 21, spacing = 11) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(
                            Modifier.weight(1f).clickable {
                                rt.copyText(" Base URL", config.baseUrl)
                            },
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(BridgeIcons.Copy, null, Modifier.size(15.dp), tint = gray)
                                Text("Base URL", fontSize = 14.sp, color = gray)
                            }
                            val label = gray
                            val pink = accent
                            Text(
                                buildAnnotatedString {
                                    withStyle(SpanStyle(color = label)) { append("http://") }
                                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                                        append("127.0.0.1")
                                    }
                                    withStyle(
                                        SpanStyle(color = pink, fontWeight = FontWeight.Bold)
                                    ) {
                                        append(":${config.port}")
                                    }
                                },
                                fontSize = 25.sp,
                                maxLines = 1,
                                autoSize =
                                    androidx.compose.foundation.text.TextAutoSize.StepBased(
                                        14.sp,
                                        25.sp,
                                    ),
                            )
                        }
                        GatewayServiceToggleButton(running, phase == GatewayPhase.STARTING, !busy) {
                            rt.perform { rt.toggle() }
                        }
                    }
                    Address(rt, "OpenAI", config.baseUrl + "/v1")
                    if (config.allowLan) {
                        if (addresses.isEmpty()) Address(rt, "局域网地址", null, "暂无可用局域网地址")
                        else addresses.forEach { Address(rt, "局域网地址", "http://$it:${config.port}") }
                    }
                    if (config.cloudflareTunnelEnabled) {
                        val host =
                            tunnel.hostnames.firstOrNull()?.takeIf {
                                running && tunnel.phase == CloudflareTunnelPhase.CONNECTED
                            }
                        Address(
                            rt,
                            "公网地址",
                            host?.let { "https://$it" },
                            if (!running) "服务启动后自动连接" else tunnel.phase.label,
                        )
                        tunnel.error?.let {
                            Text(
                                DiagnosticRedaction.sanitize(it),
                                color = red,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    Address(rt, "API Key", config.apiKey, masked = true)
                    HorizontalDivider()

                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        Column(Modifier.weight(1f).clickable { n.go(1) }) {
                            Text(
                                "$available/${p.accounts.size}",
                                fontSize = 24.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Hint("可用账号")
                        }
                        VerticalDivider(Modifier.height(44.dp))
                        Column(Modifier.weight(1f).clickable { n.calls() }) {
                            Text(
                                recent.size.toString(),
                                color = accent,
                                fontSize = 24.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Hint("本周期调用 ›")
                        }
                    }
                    Counter()
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Shortcut("添加账号", Icons.Outlined.Add, Modifier.weight(1f)) { n.add() }
                    Shortcut("模型目录", BridgeIcons.Processor, Modifier.weight(1f)) { n.page = "模型目录" }
                }
            }
            Column(Modifier.weight(.46f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Panel(padding = 18, spacing = 12) {
                    SectionLink("账号池", "管理") { n.go(1) }
                    if (p.accounts.isEmpty()) {
                        Column(
                            Modifier.fillMaxWidth().padding(vertical = 9.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            Box(
                                Modifier.size(42.dp)
                                    .background(colors.primaryContainer, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Outlined.Person,
                                    null,
                                    Modifier.size(25.dp),
                                    tint = accent,
                                )
                            }
                            Text("暂无账号", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            Hint("添加 Google 账号后即可调度模型")
                            FilledTonalButton({ n.add() }) {
                                Icon(Icons.Outlined.Add, null, Modifier.size(18.dp))
                                Text(" 添加账号")
                            }
                        }
                    } else {
                        Row {
                            Hint("$available / ${p.accounts.size} 可用", Modifier.weight(1f))
                            Hint(config.routing.label)
                        }
                        Health(p.accounts)
                        p.accounts.take(4).forEachIndexed { i, a ->
                            HorizontalDivider()
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                Identity(a, i)
                                AccountStatus(a)
                                AccountMenu(rt, n, a)
                            }
                        }
                        if (p.accounts.size > 4) Tiny("查看全部 ${p.accounts.size} 个账号") { n.go(1) }
                    }
                }
                Panel(padding = 14, spacing = 0) {
                    SectionLink("服务与接入", "配置") {
                        n.setting = "服务与接入"
                        n.go(3)
                    }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    listOf(
                            BridgeIcons.Server to
                                ("局域网访问" to if (config.allowLan) "已开启" else "已关闭"),
                            BridgeIcons.Globe to
                                ("Cloudflare Tunnel" to
                                    if (config.cloudflareTunnelEnabled) tunnel.phase.label
                                    else "已关闭"),
                        )
                        .forEach { (icon, item) ->
                            Row(
                                Modifier.height(33.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(icon, null, Modifier.size(17.dp), tint = accent)
                                Text(item.first, Modifier.weight(1f), fontSize = 14.sp)
                                Text(
                                    item.second,
                                    color = if (item.second == "已关闭") gray else positive(),
                                    fontSize = 13.sp,
                                )
                            }
                        }
                }
            }
        }
        Panel(padding = 16, spacing = 8) {
            SectionLink("最近调用", "全部记录") { n.calls() }
            TableHead()
            if (recent.isEmpty())
                Box(Modifier.fillMaxWidth().height(62.dp), contentAlignment = Alignment.Center) {
                    Hint("暂无调用记录")
                }
            recent.sortedByDescending { it.startedAt }.take(5).forEach { r -> CallRow(r) }
        }
    }
}

@Composable
private fun Address(
    rt: DesktopRuntime,
    label: String,
    value: String?,
    fallback: String = "",
    masked: Boolean = false,
) {
    HorizontalDivider()
    Row(
        Modifier.fillMaxWidth().heightIn(min = 39.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Text(
            if (value == null) fallback else if (masked) "••••••••" + value.takeLast(4) else value,
            Modifier.weight(1f),
            color = gray,
            fontSize = 14.sp,
            fontFamily = if (value != null) FontFamily.Monospace else null,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
        )
        if (value != null)
            IconButton({ rt.copyText(label, value) }, Modifier.size(34.dp)) {
                Icon(BridgeIcons.Copy, "复制$label", Modifier.size(20.dp))
            }
    }
}

@Composable
fun Shortcut(title: String, icon: ImageVector, mod: Modifier, action: () -> Unit) {
    Panel(mod.clip(MaterialTheme.shapes.large).clickable(onClick = action), 10) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                Modifier.size(32.dp).background(colors.primaryContainer, RoundedCornerShape(9.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, null, Modifier.size(18.dp), tint = accent)
            }
            Text(
                title,
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            Next()
        }
    }
}

@Composable
fun Models(rt: DesktopRuntime) {
    val p by rt.state.state.collectAsState()
    val catalog = remember(p) { Catalog.merge(p.accounts) }
    var query by remember { mutableStateOf("") }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.weight(1f)) { Field("搜索模型", query) { query = it } }
        Hint(if (catalog.usesDefaults) "内置目录" else "可调度目录")
        if (rt.client.enabled) Tiny("刷新模型") { rt.perform { rt.client.refreshAll() } }
    }
    Panel(padding = 16) {
        Row(
            Modifier.fillMaxWidth()
                .background(colors.surfaceContainerLow, RoundedCornerShape(8.dp))
                .padding(12.dp)
        ) {
            listOf("模型 ID" to 2.5f, "输入上限" to 1f, "输出上限" to 1f, "等级" to .8f, "思考等级" to 2f)
                .forEach { (s, w) -> Hint(s, Modifier.weight(w)) }
            Spacer(Modifier.width(40.dp))
        }
        val models = catalog.entries.filter { it.model.id.contains(query, true) }
        if (models.isEmpty()) Hint("没有匹配的模型")
        val scroll = rememberLazyListState()
        Box {
            LazyColumn(Modifier.fillMaxWidth(), state = scroll) {
                items(models) { entry ->
                    val m = entry.model
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            m.id,
                            Modifier.weight(2.5f),
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                        )
                        Hint(m.inputLimit?.toString() ?: "—", Modifier.weight(1f))
                        Hint(m.totalOutput?.toString() ?: "—", Modifier.weight(1f))
                        Hint(entry.requiresTier?.label ?: "可用", Modifier.weight(.8f))
                        Hint(
                            m.effectiveThinkingLevels.joinToString(" / ").ifEmpty { "—" },
                            Modifier.weight(2f),
                        )
                        IconButton({ rt.copyText("模型 ID", m.id) }, Modifier.size(40.dp)) {
                            Icon(BridgeIcons.Copy, "复制模型 ID", Modifier.size(18.dp), tint = accent)
                        }
                    }
                    HorizontalDivider()
                }
            }
            VerticalScrollbar(
                rememberScrollbarAdapter(scroll),
                Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(5.dp),
            )
        }
    }
}

@Composable
fun SectionLink(title: String, link: String, go: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(27.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.weight(1f))
        Text(
            "$link ›",
            Modifier.clickable(onClick = go).padding(horizontal = 8.dp),
            fontSize = 14.sp,
            color = accent,
        )
    }
}
