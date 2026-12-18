package com.gggateway.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.gggateway.app.*
import com.gggateway.gateway.*
import java.time.*
import java.time.format.DateTimeFormatter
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
                listOf(date, r.protocol.label, r.delivery, r.accountLabel, r.tier.label)
                    .filter { it.isNotBlank() }
                    .joinToString("   ·   ")
            )
            SelectionContainer { Hint("${r.method} ${r.path}    ·    ${r.id}") }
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
            Panel(Modifier.weight(1.55f)) {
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
            Panel(Modifier.weight(1f)) {
                Lead("Token 构成")
                fun count(n: Long?) = n?.let { "%,d".format(it) } ?: "—"
                listOf(r.inputTotal, r.outputTotal).forEachIndexed { i, total ->
                    HorizontalDivider()
                    val part = if (i == 0) r.cacheTokens else r.thinkingTokens
                    val ratio =
                        if (total != null && total > 0) (part.toFloat() / total).coerceIn(0f, 1f)
                        else null
                    Hint(if (i == 0) "输入" else "输出")
                    Text(count(total), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    LinearProgressIndicator(
                        progress = { ratio ?: 0f },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Hint(
                        (if (i == 0) "缓存命中率" else "思考占比") +
                            "  " +
                            (ratio?.let { "%.1f%%".format(it * 100) } ?: "—")
                    )
                }
                HorizontalDivider()
                Hint("重试 ${r.retryCount} 次   ·   切换账号 ${r.switchCount} 次")
            }
        }
    }
}
