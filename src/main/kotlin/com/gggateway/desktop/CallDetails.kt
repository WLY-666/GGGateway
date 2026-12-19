package com.gggateway.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import com.gggateway.app.*
import com.gggateway.gateway.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*

internal fun elapsedMs(r: InvocationRecord, now: Long): Long? =
    if (r.status == InvocationStatus.ACTIVE) (now - r.startedAt).coerceAtLeast(0) else r.durationMs

@Composable
internal fun elapsedLabel(r: InvocationRecord): String {
    if (r.status != InvocationStatus.ACTIVE) return remember(r.durationMs) { seconds(r.durationMs) }
    val foreground = LocalForeground.current
    val time by
        produceState(System.currentTimeMillis(), r.id, foreground) {
            while (foreground) {
                value = System.currentTimeMillis()
                delay(200)
            }
        }
    return seconds(elapsedMs(r, time))
}

@Composable
private fun Payload(rt: DesktopRuntime, id: String?) {
    if (id == null) {
        Hint("本次暂无正文。可在设置中开启「保存请求与响应」，仅对后续请求生效，内容可能包含隐私。")
        return
    }
    val data by produceState<CapturedTraffic?>(null, id) { value = rt.captures.detail(id) }
    val d =
        data
            ?: run {
                Hint("正在读取，或记录已过期。")
                return
            }
    var tab by remember { mutableIntStateOf(0) }
    Segments(listOf("客户端请求", "客户端响应"), tab) { tab = it }
    val body =
        if (tab == 0) d.clientRequestBody
        else d.clientMergedResponse.ifBlank { d.clientRawResponse }
    var page by remember(tab) { mutableIntStateOf(0) }
    val pages = ((body.length + 4095) / 4096).coerceAtLeast(1)
    if (pages > 1)
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton({ page-- }, enabled = page > 0) { Text("上一页") }
            Hint("${page+1} / $pages")
            TextButton({ page++ }, enabled = page + 1 < pages) { Text("下一页") }
        }
    SelectionContainer {
        Text(body.drop(page * 4096).take(4096).ifEmpty { "无正文" }, fontSize = 13.sp)
    }
}

@Composable
internal fun CallDetails(rt: DesktopRuntime, initial: InvocationRecord) {
    val foreground = LocalForeground.current
    val r by
        produceState(initial, initial.id, foreground) {
            if (!foreground) return@produceState
            val current = rt.calls.visible.value[initial.id] ?: rt.calls.detail(initial.id) ?: value
            value = current
            if (current.status == InvocationStatus.ACTIVE) {
                rt.calls.visible
                    .map { it[initial.id] }
                    .distinctUntilChanged()
                    .first { next ->
                        val updated = next ?: rt.calls.detail(initial.id)
                        if (updated != null) value = updated
                        if (updated?.status == InvocationStatus.ACTIVE) delay(150)
                        updated?.status != InvocationStatus.ACTIVE
                    }
            }
        }
    val tone =
        when (r.status) {
            InvocationStatus.SUCCESS -> positive()
            InvocationStatus.ACTIVE -> accent
            else -> red
        }
    var expanded by remember(r.id) { mutableStateOf(false) }
    val speed = InvocationCounts.calculate(listOf(r)).averageSpeed
    ScrollPage {
        Panel {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Chip(r.httpStatus?.toString() ?: r.status.label, tone)
                Box(Modifier.weight(1f)) { Lead(r.model.ifBlank { r.path }) }
                val tools = r.toolCallCount ?: r.tools.size
                if (tools > 0) Chip("工具 ×$tools", accent)
                FilledTonalButton({ expanded = !expanded }) {
                    Text(if (expanded) "收起请求与响应" else "查看请求与响应")
                }
            }
            val date =
                Instant.ofEpochMilli(r.startedAt)
                    .atZone(ZoneId.systemDefault())
                    .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
            Hint(
                listOf(
                        date,
                        r.protocol.label,
                        r.delivery,
                        "${r.method} ${r.path}",
                        r.accountLabel,
                        r.tier.label.takeUnless { r.tier == AccountTier.UNKNOWN }.orEmpty(),
                    )
                    .filter { it.isNotBlank() }
                    .joinToString("   ·   ")
            )
            r.error?.let { Text(DiagnosticRedaction.sanitize(it).take(500), color = red) }
            if (expanded) Payload(rt, r.captureId)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf("首字", "总耗时", "生成速度").forEachIndexed { i, title ->
                Panel(Modifier.weight(1f), spacing = 4) {
                    Hint(title)
                    Text(
                        when (i) {
                            0 -> seconds(r.ttftMs)
                            1 -> elapsedLabel(r)
                            else -> speed?.let { "%.2f tok/s".format(it) } ?: "—"
                        },
                        fontWeight = FontWeight.Bold,
                        fontSize = 21.sp,
                    )
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Panel(Modifier.weight(1.12f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Lead("调度与执行时间线")
                    Spacer(Modifier.weight(1f))
                    Hint("相对收到请求")
                }
                HorizontalDivider()
                if (r.events.isEmpty()) Hint("暂无事件")
                r.events.forEachIndexed { i, event ->
                    Row(
                        Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        val color =
                            if (i == r.events.lastIndex) tone else if (i == 0) gray else accent
                        Box(
                            Modifier.width(30.dp).fillMaxHeight(),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                Modifier.width(2.dp)
                                    .fillMaxHeight()
                                    .background(colors.outlineVariant)
                            )
                            Box(
                                Modifier.size(30.dp)
                                    .background(colors.surface, CircleShape)
                                    .background(color.copy(alpha = .12f), CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text((i + 1).toString(), color = color, fontSize = 13.sp)
                            }
                        }
                        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                            Text(event.title, fontWeight = FontWeight.SemiBold)
                            if (event.detail.isNotBlank())
                                Hint(DiagnosticRedaction.sanitize(event.detail).take(500))
                        }
                        Hint(
                            if (event.offsetMs < 1000) "+${event.offsetMs} ms"
                            else "+${seconds(event.offsetMs)}"
                        )
                    }
                }
            }
            TokenComposition(r, Modifier.weight(1f))
        }
        RequestInformation(r) { rt.copyText("请求 ID", r.id) }
    }
}

// Allocate tenths by largest remainder so the displayed percentages add up to 100%.
internal fun tokenShares(counts: List<Long>): List<Int> {
    val total = counts.sumOf { it.toDouble() }
    if (total == 0.0) return emptyList()
    val exact = counts.map { it / total * 1000 }
    val shares = exact.map { it.toInt() }.toMutableList()
    val order = exact.indices.sortedByDescending { exact[it] - shares[it] }
    order.take((1000 - shares.sum()).coerceAtLeast(0)).forEach { shares[it]++ }
    return shares
}

internal fun tokenParts(r: InvocationRecord): List<Pair<String, Long>> = buildList {
    val input = (r.inputTokens ?: 0).coerceAtLeast(0)
    val cached = r.cacheTokens.coerceIn(0, input)
    add("未缓存输入" to input - cached)
    add("缓存命中" to cached)
    if (r.toolInputTokens > 0) add("工具输入" to r.toolInputTokens)
    add("思考" to r.thinkingTokens.coerceAtLeast(0))
    add("输出正文" to (r.outputTokens ?: 0).coerceAtLeast(0))
}

private fun percent(value: Long, total: Long?): String =
    if (total == null || total <= 0) "—"
    else "%.1f".format(Locale.ROOT, value.toDouble() / total * 100).removeSuffix(".0") + "%"

private fun tokenNumber(n: Long?) = n?.let { "%,d".format(Locale.US, it) } ?: "—"

@Composable
private fun TokenComposition(r: InvocationRecord, mod: Modifier) {
    Panel(mod) {
        Lead("Token 构成")
        HorizontalDivider()
        if (r.inputTotal == null && r.outputTotal == null) {
            Hint("暂无 Token 用量数据")
            return@Panel
        }
        val rows = tokenParts(r)
        val shares = remember(rows) { tokenShares(rows.map { it.second }) }
        val tones =
            listOfNotNull(
                accent,
                positive(),
                if (r.toolInputTokens > 0) toolInputColor() else null,
                thinkingColor(),
                tierColor(AccountTier.PRO),
            )
        Row(
            Modifier.fillMaxWidth().height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            listOf(r.inputTotal, r.outputTotal).forEachIndexed { i, total ->
                if (i == 1) VerticalDivider(color = colors.outlineVariant)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Hint(if (i == 0) "输入" else "输出")
                    Text(tokenNumber(total), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Hint(
                        if (i == 0)
                            "缓存命中率 " +
                                percent(rows[1].second, total) +
                                (if (r.toolInputTokens > 0) " · 含工具输入" else "")
                        else "思考占比 " + percent(r.thinkingTokens.coerceAtLeast(0), total)
                    )
                }
            }
        }
        if (shares.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().height(9.dp).clip(CircleShape)) {
                rows.forEachIndexed { index, (_, count) ->
                    if (count > 0)
                        Box(
                            Modifier.weight(count.toFloat())
                                .fillMaxHeight()
                                .background(tones[index])
                        )
                }
            }
        }
        rows.forEachIndexed { index, (label, count) ->
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Dot(tones[index])
                Text(
                    label,
                    Modifier.weight(1f),
                    color = tones[index],
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(tokenNumber(count), style = MaterialTheme.typography.bodyMedium)
                if (shares.isNotEmpty())
                    Text(
                        percent(shares[index].toLong(), 1000),
                        Modifier.width(56.dp),
                        textAlign = TextAlign.End,
                        color = gray,
                        style = MaterialTheme.typography.bodySmall,
                    )
            }
        }
    }
}

internal fun requestFields(r: InvocationRecord): List<Pair<String, String>> = buildList {
    if (r.path.isNotBlank()) add("路径" to r.path)
    if (r.model.isNotBlank()) add("客户端模型" to r.model)
    if (r.upstreamModel.isNotBlank()) {
        add("上游模型" to r.upstreamModel)
        add("思考配置" to (r.thinking?.takeIf { it.isNotBlank() } ?: "模型默认"))
    }
    if (r.accountLabel.isNotBlank()) {
        val account =
            buildList {
                    add(r.accountLabel)
                    if (r.tier != AccountTier.UNKNOWN) add(r.tier.label)
                }
                .joinToString(" · ")
        add((if (r.status == InvocationStatus.SUCCESS) "命中账号" else "最后尝试账号") to account)
    }
    add("重试 / 续写" to "${r.retryCount} 次 / ${r.continued} 轮")
    add("切换账号" to "${r.switchCount} 次")
    r.finishReason?.let { add("上游结束原因" to it) }
    r.clientFinishReason?.takeIf { it != r.finishReason }?.let { add("客户端结束原因" to it) }
    r.errorStatus?.let { add("错误类型" to it) }
    if (r.tools.isNotEmpty()) add("工具" to r.tools.joinToString(" · "))
    if (r.groundingSources > 0) add("搜索来源" to "${r.groundingSources} 个")
}

@Composable
private fun RequestInformation(r: InvocationRecord, copyId: () -> Unit) {
    Panel(spacing = 8) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Lead("请求信息")
            Spacer(Modifier.weight(1f))
            Hint("请求 ID")
            SelectionContainer { Text(r.id, fontFamily = FontFamily.Monospace, fontSize = 14.sp) }
            IconButton(copyId, Modifier.size(32.dp)) {
                Icon(BridgeIcons.Copy, "复制请求 ID", Modifier.size(18.dp))
            }
        }
        HorizontalDivider()
        val fields = requestFields(r)
        val columns = if (LocalCompact.current) 1 else 2
        SelectionContainer {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(40.dp)) {
                fields.chunked((fields.size + columns - 1) / columns).forEach { group ->
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        group.forEach { (label, value) ->
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Hint(label)
                                Text(
                                    value,
                                    Modifier.weight(1f),
                                    textAlign = TextAlign.End,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
