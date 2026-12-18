package com.gggateway.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import com.gggateway.app.*
import com.gggateway.gateway.*
import java.awt.Desktop
import java.net.URI
import java.time.*
import javax.swing.JOptionPane
import kotlin.math.roundToInt
import kotlinx.coroutines.*

@Composable
fun Health(list: List<Account>) {
    if (list.isEmpty()) {
        Box(Modifier.fillMaxWidth().height(6.dp).background(colors.surfaceVariant, CircleShape))
        return
    }
    val tones = list.map { tone(it) }
    Canvas(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape)) {
        val step = size.width / tones.size
        val gap = if (tones.size < 50) minOf(3.dp.toPx(), step / 3) else 0f
        tones.forEachIndexed { i, color ->
            drawRoundRect(
                color,
                topLeft = androidx.compose.ui.geometry.Offset(step * i, 0f),
                size = androidx.compose.ui.geometry.Size(step - gap, size.height),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(gap),
            )
        }
    }
}

@Composable
private fun tone(a: Account) =
    when {
        !a.enabled -> gray
        !a.available -> colors.tertiary
        a.cooldown("") != null -> red
        else -> positive()
    }

@Composable
fun AccountStatus(a: Account) {
    val color = tone(a)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Dot(color)
        Text(
            when {
                !a.enabled -> "已停用"
                a.verification != null -> "待验证"
                !a.available -> "需登录"
                a.cooldown("") != null -> "冷却中"
                else -> "已登录"
            },
            color = color,
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

@Composable
fun RowScope.Identity(a: Account, i: Int, mod: Modifier = Modifier) {
    val color = tone(a)
    Box(
        mod.size(34.dp).background(color.copy(alpha = .11f), RoundedCornerShape(9.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Text((i + 1).toString(), color = color, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
    }
    Row(
        Modifier.weight(1f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            a.label,
            Modifier.weight(1f, fill = false),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontWeight = FontWeight.Medium,
        )
        if (a.tier != AccountTier.UNKNOWN) Chip(a.tier.label, tierColor(a.tier))
    }
}

@Composable
fun AccountMenu(rt: DesktopRuntime, n: Navigation, a: Account) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true }, Modifier.size(32.dp)) {
            Icon(Icons.Outlined.MoreVert, "更多操作", tint = gray)
        }
        DropdownMenu(open, { open = false }) {
            fun action(fn: () -> Unit) {
                open = false
                fn()
            }
            DropdownMenuItem({ Text("模型额度") }, { action { n.limits(a.id) } })
            DropdownMenuItem(
                { Text("刷新模型") },
                {
                    action {
                        rt.perform {
                            require(rt.client.enabled) { "请先启动服务。" }
                            require(rt.client.refresh(a.id)) { "未刷新，请查看运行日志。" }
                        }
                    }
                },
            )
            DropdownMenuItem(
                { Text("重命名") },
                {
                    action {
                        val label = JOptionPane.showInputDialog("账号名称", a.label)?.trim()
                        if (!label.isNullOrEmpty())
                            rt.perform {
                                rt.state.updateAccount(a.id) { it.copy(label = label.take(50)) }
                            }
                    }
                },
            )
            DropdownMenuItem({ Text("重新登录 / 导入") }, { action { n.add(a) } })
            DropdownMenuItem(
                { Text("删除账号", color = red) },
                {
                    action {
                        if (
                            JOptionPane.showConfirmDialog(
                                null,
                                "删除「${a.label}」及其本地登录信息？",
                                "确认删除",
                                JOptionPane.YES_NO_OPTION,
                            ) == JOptionPane.YES_OPTION
                        )
                            rt.perform("已移除账号") { rt.web.remove(a, rt.client::cancelAccount) }
                    }
                },
            )
        }
    }
}

@Composable
fun Accounts(rt: DesktopRuntime, p: GatewayPreferences, n: Navigation) {
    Toolbar("账号池") {
        Box(Modifier.width(238.dp)) {
            Segments(listOf("账号", "模型额度"), if (n.quota) 1 else 0) {
                n.quota = it == 1
                n.account = null
            }
        }
        Tiny(if (n.sorting) "完成" else "排序") { n.sorting = !n.sorting }
        IconButton({ n.emails = !n.emails }) {
            Icon(if (n.emails) BridgeIcons.Visible else BridgeIcons.Hidden, "显示所有邮箱", tint = accent)
        }
        Button({ n.add() }) {
            Icon(Icons.Outlined.Add, null, Modifier.size(17.dp))
            Text(" 添加账号")
        }
    }
    if (n.quota) {
        key(n.account) { Quotas(rt, p, n.account) }
        return
    }
    val list = p.accounts
    val cycle by rt.cycle.collectVisible()
    val available = list.count { it.available && it.cooldown("") == null }
    TwoPanes(
        .43f,
        left = {
            ScrollPage(14) {
                Panel {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(available.toString(), fontSize = 28.sp, fontWeight = FontWeight.Bold)
                        Hint("  / ${list.size} 可参与调度", Modifier.weight(1f))
                        Column(
                            Modifier.clickable { n.limits() },
                            horizontalAlignment = Alignment.End,
                        ) {
                            Text(
                                cycle.records.size.toString(),
                                fontSize = 18.sp,
                                color = accent,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                "查看全池额度 ›",
                                style = MaterialTheme.typography.labelMedium,
                                color = accent,
                            )
                        }
                    }
                    Health(list)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        listOf(
                                "可用 $available" to positive(),
                                "冷却 ${list.count{it.available&&it.cooldown("")!=null}}" to red,
                                "待处理 ${list.count{it.enabled&&!it.available}}" to colors.tertiary,
                                "停用 ${list.count{!it.enabled}}" to gray,
                            )
                            .forEach { (s, c) -> Text("● $s", fontSize = 11.sp, color = c) }
                    }
                    HorizontalDivider()
                    Counter()
                }
                Caption("调度方式")
                Panel {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RoutingStrategy.entries.forEach { mode ->
                            val selected = p.config.routing == mode
                            val color = if (selected) accent else gray
                            Row(
                                Modifier.weight(1f)
                                    .height(48.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(
                                        if (selected) colors.primaryContainer
                                        else colors.surfaceContainerLow
                                    )
                                    .border(
                                        if (selected) 1.5.dp else 1.dp,
                                        if (selected) accent else colors.outlineVariant,
                                        RoundedCornerShape(12.dp),
                                    )
                                    .clickable {
                                        rt.perform {
                                            rt.state.update {
                                                it.copy(config = it.config.copy(routing = mode))
                                            }
                                        }
                                    },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                Icon(
                                    if (mode == RoutingStrategy.STICKY) BridgeIcons.Priority
                                    else Icons.Outlined.Refresh,
                                    null,
                                    Modifier.size(17.dp),
                                    tint = color,
                                )
                                Text(
                                    " " + mode.label,
                                    color = color,
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                        }
                    }
                    Hint(
                        if (p.config.routing == RoutingStrategy.STICKY) "优先使用顺位靠前的可用账号。"
                        else "按可用账号的顺位依次轮换。"
                    )
                }
            }
        },
        right = {
            ListPanel(gap = 14, inset = 12) {
                item(key = "account-header") {
                    if (list.isEmpty())
                        Panel(padding = 22, spacing = 16) {
                            Lead("添加第一个账号")
                            Hint("每个账号使用独立的登录环境。登录后可在这里管理账号顺位、状态和模型额度。")
                            Button({ n.add() }) {
                                Icon(Icons.Outlined.Add, null, Modifier.size(17.dp))
                                Text(" 添加账号")
                            }
                        }
                    else Caption(if (n.sorting) "拖动序号或使用按钮调整顺位" else "账号  ·  ${list.size}")
                }
                itemsIndexed(list, key = { _, a -> "account-${a.id}" }) { i, a ->
                    val drag =
                        Modifier.pointerInput(i, list.size) {
                            var dy = 0f
                            detectDragGesturesAfterLongPress(
                                onDragStart = { dy = 0f },
                                onDragEnd = {
                                    val dest =
                                        (i +
                                                (dy / (if (n.sorting) 86.dp else 230.dp).toPx())
                                                    .roundToInt())
                                            .coerceIn(0, list.lastIndex)
                                    rt.perform { rt.state.reorder(a.id, dest) }
                                },
                            ) { change, d ->
                                change.consume()
                                dy += d.y
                            }
                        }
                    Panel {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Identity(a, i, drag)
                            if (n.sorting) {
                                if (i > 0)
                                    Tiny("上移") { rt.perform { rt.state.reorder(a.id, i - 1) } }
                                if (i < list.lastIndex)
                                    Tiny("下移") { rt.perform { rt.state.reorder(a.id, i + 1) } }
                            } else
                                Switch(
                                    a.enabled,
                                    { enabled ->
                                        rt.perform {
                                            if (!enabled) rt.client.cancelAccount(a.id)
                                            rt.state.updateAccount(a.id) {
                                                it.copy(enabled = enabled)
                                            }
                                            if (enabled) rt.client.refresh(a.id)
                                        }
                                    },
                                )
                        }
                        if (!n.sorting) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                AccountStatus(a)
                                Spacer(Modifier.weight(1f))
                                Hint(if (rt.web.isEditing(a.id)) "编辑中" else "空闲")
                            }
                            var refreshing by remember(a.profileId) { mutableStateOf(false) }
                            var reveal by remember(n.emails) { mutableStateOf(n.emails) }
                            Row(
                                Modifier.fillMaxWidth()
                                    .height(36.dp)
                                    .background(
                                        colors.surfaceContainerLowest,
                                        RoundedCornerShape(8.dp),
                                    )
                                    .clickable(enabled = !refreshing) {
                                        if (a.email.isBlank() && a.signedIn) {
                                            refreshing = true
                                            rt.perform("已补全邮箱，点击眼睛查看。") {
                                                try {
                                                    rt.web.refreshEmail(a)
                                                } finally {
                                                    refreshing = false
                                                }
                                            }
                                        } else reveal = !reveal
                                    }
                                    .padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(Icons.Outlined.Email, null, Modifier.size(16.dp), tint = gray)
                                Hint(
                                    (if (reveal) a.email else a.maskedEmail).ifBlank {
                                        if (refreshing) "正在核对邮箱…"
                                        else if (a.signedIn) "未获取邮箱 · 点击刷新" else "未获取邮箱"
                                    },
                                    Modifier.weight(1f),
                                )
                                Icon(
                                    if (a.email.isBlank() && a.signedIn) Icons.Outlined.Refresh
                                    else if (reveal) BridgeIcons.Visible else BridgeIcons.Hidden,
                                    "邮箱",
                                    Modifier.size(16.dp),
                                    tint = gray,
                                )
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    Modifier.weight(1f)
                                        .background(
                                            colors.surfaceContainerLowest,
                                            RoundedCornerShape(8.dp),
                                        )
                                        .clickable { n.calls(a.label) }
                                        .padding(10.dp)
                                ) {
                                    Hint("本周期调用", Modifier.weight(1f))
                                    Text(
                                        "${cycle.byAccount[a.id] ?: 0} 次 ›",
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                }
                                Text(
                                    "模型额度 ›",
                                    Modifier.background(
                                            colors.primaryContainer,
                                            RoundedCornerShape(8.dp),
                                        )
                                        .clickable { n.limits(a.id) }
                                        .padding(10.dp),
                                    color = accent,
                                    fontSize = 12.sp,
                                )
                                AccountMenu(rt, n, a)
                            }
                        }
                    }
                }
            }
        },
    )
}

@Composable
fun AddAccount(rt: DesktopRuntime, n: Navigation, p: GatewayPreferences) {
    var label by remember { mutableStateOf(n.edit?.label.orEmpty()) }
    var raw by remember { mutableStateOf("") }
    var importing by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    fun submit(paste: String?) {
        val old = n.edit
        val name = label.trim().ifBlank { "账号 ${p.accounts.size+1}" }
        n.pending = true
        raw = ""
        rt.perform("已保存账号，请通过实际对话确认服务可用。") {
            try {
                val id = rt.web.enroll(old, name, paste, rt.client::cancelAccount)
                if (n.page == "添加账号" || n.page == "重新登录") n.go(1)
                // Saving the account is complete. Model discovery must not block confirmation.
                if (rt.client.enabled) rt.perform { rt.client.refresh(id) }
            } catch (e: Exception) {
                failed = true
                throw e
            } finally {
                n.pending = false
            }
        }
    }
    ScrollPage {
        Field("账号名称（可选）", label) { label = it.take(50) }
        Panel(spacing = 14) {
            if (!importing) {
                Hint("完成 Google 验证后会自动返回。若页面停留，请点击「完成登录」。无需打开 AI Studio。")
                Button({ submit(null) }, Modifier.fillMaxWidth(), enabled = !n.pending) {
                    Icon(BridgeIcons.Globe, null, Modifier.size(18.dp))
                    Text(if (n.pending) "  正在登录…" else "  网页登录")
                }
                FilledTonalButton(
                    { importing = true },
                    Modifier.fillMaxWidth(),
                    enabled = !n.pending,
                ) {
                    Icon(BridgeIcons.Import, null, Modifier.size(18.dp))
                    Text("  导入 Cookie")
                }
            } else {
                Field("Cookie 或 JSON", raw, Modifier.height(140.dp), secret = true, multi = true) {
                    raw = it
                }
                Hint("仅导入你自己的登录信息，支持 JSON、Cookie 请求头和 Netscape 格式。")
                Button(
                    { submit(raw) },
                    Modifier.fillMaxWidth(),
                    enabled = raw.isNotBlank() && !n.pending,
                ) {
                    Text("导入")
                }
                Tiny("返回网页登录") {
                    raw = ""
                    importing = false
                }
            }
        }
        if (failed || n.pending)
            Panel {
                Hint("内置登录受限时可在系统浏览器检查账号。外部浏览器不会自动同步登录状态。")
                Tiny("在系统浏览器打开 Google 登录页") {
                    rt.perform { Desktop.getDesktop().browse(URI("https://accounts.google.com/")) }
                }
                Tiny("安装或更新 WebView2") {
                    rt.perform {
                        Desktop.getDesktop()
                            .browse(URI("https://developer.microsoft.com/microsoft-edge/webview2/"))
                    }
                }
            }
    }
}
