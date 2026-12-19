package com.gggateway.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import com.gggateway.app.*
import com.gggateway.gateway.*
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.time.*
import javax.swing.JOptionPane
import kotlinx.coroutines.*

@Composable
fun Chip(s: String, tint: Color) {
    Text(
        s,
        Modifier.background(tint.copy(alpha = .10f), RoundedCornerShape(5.dp))
            .padding(horizontal = 6.dp, vertical = 3.dp),
        color = tint,
        style = MaterialTheme.typography.labelMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
fun TableHead() {
    Row(
        Modifier.fillMaxWidth()
            .background(colors.surfaceContainerLow, RoundedCornerShape(8.dp))
            .padding(12.dp)
    ) {
        listOf(
                "时间" to 1.25f,
                "状态" to .85f,
                "模型" to 2.1f,
                "账号" to 1.25f,
                "输入 / 输出" to 1.5f,
                "首字" to .88f,
                "耗时" to .8f,
            )
            .forEach { (s, w) -> Hint(s, Modifier.weight(w)) }
    }
}

@Composable
fun CallRow(
    r: InvocationRecord,
    n: Navigation,
    calls: InvocationStore? = null,
    standalone: Boolean = false,
) {
    val shape = RoundedCornerShape(if (standalone) 12.dp else 8.dp)
    val background =
        if (standalone)
            Modifier.background(colors.surface, shape).border(1.dp, colors.outlineVariant, shape)
        else Modifier
    Row(
        Modifier.fillMaxWidth()
            .then(background)
            .clip(shape)
            .clickable { n.openCall(r) }
            .heightIn(min = if (standalone) 48.dp else 40.dp)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val compact = LocalCompact.current
        val stamp =
            remember(r.startedAt, compact, standalone) {
                stamp(r.startedAt).let { if (compact && standalone) it.takeLast(8) else it }
            }
        Cell(stamp, Modifier.weight(1.25f))
        Box(Modifier.weight(.85f)) {
            Chip(
                r.httpStatus?.toString() ?: r.status.label,
                if (r.status == InvocationStatus.SUCCESS) positive()
                else if (r.status == InvocationStatus.ACTIVE) accent else red,
            )
        }
        Text(
            r.model.ifBlank { r.path },
            Modifier.weight(2.1f),
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            r.accountLabel.ifBlank { "—" },
            Modifier.weight(1.25f),
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        TokenCell(r, calls, Modifier.weight(1.5f))
        Cell(remember(r.ttftMs) { seconds(r.ttftMs) }, Modifier.weight(.88f))
        ElapsedCell(r, Modifier.weight(.8f))
    }
}

@Composable
private fun Cell(label: String, modifier: Modifier) {
    Text(
        label,
        modifier,
        style = MaterialTheme.typography.bodySmall,
        color = gray,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

// Keep token-only streaming updates local to visible cells. Final totals come from finish().
@Composable
private fun TokenCell(r: InvocationRecord, calls: InvocationStore?, modifier: Modifier) {
    val current =
        if (r.status == InvocationStatus.ACTIVE && calls != null && LocalForeground.current) {
            val live by
                produceState(r, r.id, calls) {
                    calls.visible.collect { rows ->
                        val latest = rows[r.id]
                        if (
                            latest != null &&
                                (latest.inputTotal != value.inputTotal ||
                                    latest.outputTotal != value.outputTotal)
                        )
                            value = latest
                        delay(200)
                    }
                }
            live
        } else r
    Cell("${current.inputTotal?:"—"} / ${current.outputTotal?:"—"}", modifier)
}

@Composable
private fun ElapsedCell(r: InvocationRecord, modifier: Modifier) {
    Cell(elapsedLabel(r), modifier)
}

internal fun seconds(v: Long?) = v?.let { "%.2f s".format(it / 1000.0) } ?: "—"

@Composable
internal fun ListPanel(gap: Int = 10, inset: Int = 0, content: LazyListScope.() -> Unit) {
    val scroll = rememberLazyListState()
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            state = scroll,
            contentPadding = PaddingValues(vertical = inset.dp),
            verticalArrangement = Arrangement.spacedBy(gap.dp),
            content = content,
        )
        VerticalScrollbar(
            rememberScrollbarAdapter(scroll),
            Modifier.align(Alignment.CenterEnd)
                .offset(x = if (LocalCompact.current) 8.dp else 12.dp)
                .width(7.dp)
                .fillMaxHeight(),
        )
    }
}

@Composable
private fun Metric(mod: Modifier, title: String, value: String, detail: String) {
    Panel(mod, 10, 5) {
        Hint(title)
        Lead(value)
        Hint(detail)
    }
}

@Composable
fun History(rt: DesktopRuntime, n: Navigation, saveCaptures: Boolean) {
    val categories = listOf("调用记录", "请求与响应", "运行日志")
    Toolbar("记录") {
        Box(Modifier.width(400.dp)) {
            Segments(categories, n.record) {
                n.record = it
                n.filter = ""
            }
        }
        IconButton({
            val category = n.record
            if (
                JOptionPane.showConfirmDialog(
                    null,
                    "确定清空「${categories[category]}」？",
                    "清空",
                    JOptionPane.YES_NO_OPTION,
                ) == JOptionPane.YES_OPTION
            )
                rt.perform("已清空") {
                    when (category) {
                        0 -> rt.calls.clearCompleted()
                        1 -> try {
                            rt.captures.clear()
                        } catch (e: java.io.IOException) {
                            throw IllegalStateException("请求与响应未完全清空，请检查文件占用和目录权限后重试。", e)
                        }
                        else -> rt.logs.clear(all = true)
                    }
                }
        }) {
            Icon(Icons.Outlined.Delete, "清空当前分类", tint = gray)
        }
    }
    val status = n.callStatus
    val order = n.oldestFirst
    val inputQuery = n.filter
    val q by
        produceState(inputQuery.trim(), inputQuery) {
            // Delay only typing. A clearing action should immediately restore the whole view.
            if (inputQuery.isNotBlank()) delay(100)
            value = inputQuery.trim()
        }
    OutlinedTextField(
        inputQuery,
        { n.filter = it },
        Modifier.fillMaxWidth(),
        singleLine = true,
        leadingIcon = { Icon(Icons.Outlined.Search, null) },
        placeholder = {
            Text(if (n.record == 2) "搜索运行日志" else "搜索模型、账号、请求 ID、报错", fontSize = 15.sp)
        },
    )
    key(n.record) {
        when (n.record) {
            2 -> {
                val entries by rt.logs.latest.collectVisible()
                val logs by
                    produceState(entries.asReversed(), entries, q) {
                        val source = entries.asReversed()
                        value =
                            if (q.isEmpty()) source
                            else
                                withContext(Dispatchers.Default) {
                                    source.filter {
                                        it.category.contains(q, true) ||
                                            it.message.contains(q, true)
                                    }
                                }
                    }
                ListPanel {
                    items(logs, key = { it.id }) { l ->
                        Panel {
                            Hint(
                                "${stamp(Instant.parse(l.timestamp).toEpochMilli())} · ${l.category} · ${l.level}"
                            )
                            SelectionContainer { Text(l.message, fontSize = 14.sp) }
                        }
                    }
                }
            }
            1 -> {
                val captured by rt.captures.summaries.collectVisible()
                val items by
                    produceState(captured, captured, q) {
                        val source = captured
                        value =
                            if (q.isEmpty()) source
                            else
                                withContext(Dispatchers.Default) {
                                    source.filter {
                                        it.model.contains(q, true) ||
                                            it.accountLabel.contains(q, true) ||
                                            it.invocationId?.contains(q, true) == true ||
                                            it.errorMessage?.contains(q, true) == true
                                    }
                                }
                    }
                if (items.isEmpty()) Panel {
                    Hint(
                        when {
                            q.isNotEmpty() -> "暂无匹配的记录"
                            saveCaptures -> "暂无请求与响应记录"
                            else -> "可在「设置 → 请求与响应」中开启记录"
                        }
                    )
                }
                ListPanel {
                    items(items, key = { it.id }) { c ->
                        var open by remember { mutableStateOf(false) }
                        Panel(Modifier.clickable { open = !open }) {
                            Lead(c.model.ifBlank { c.clientPath })
                            Hint("${c.createdAt} · ${c.httpStatus} · ${c.byteSize} B")
                            if (open) {
                                val detail by
                                    produceState<CapturedTraffic?>(null, c.id) {
                                        value = rt.captures.detail(c.id)
                                    }
                                detail?.let { d ->
                                    SelectionContainer {
                                        Column {
                                            Hint("请求 · 前 4096 字符")
                                            Text(d.clientRequestBody.take(4096), fontSize = 12.sp)
                                            Hint("响应 · 前 4096 字符")
                                            Text(
                                                d.clientMergedResponse
                                                    .ifBlank { d.clientRawResponse }
                                                    .take(4096),
                                                fontSize = 12.sp,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            else -> {
                val index by rt.cycle.collectVisible()
                val report by
                    produceState(CallReport.empty, index, q, status, order) {
                        val data = index
                        val search = q
                        val filter = status
                        val reverse = order
                        value =
                            withContext(Dispatchers.Default) {
                                data.report(search, filter, reverse)
                            }
                    }
                val ok = report.successes
                val failures = report.failures
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        Modifier.width(310.dp)
                            .background(colors.surfaceVariant, RoundedCornerShape(10.dp))
                            .padding(2.dp)
                    ) {
                        listOf("全部 ${report.matched}", "成功 $ok", "失败 $failures").forEachIndexed {
                            i,
                            s ->
                            Text(
                                s,
                                Modifier.weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(
                                        if (status == i) colors.surface else Color.Transparent
                                    )
                                    .clickable { n.callStatus = i }
                                    .padding(vertical = 8.dp),
                                textAlign = TextAlign.Center,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    FilledTonalButton(
                        { n.oldestFirst = !order },
                        contentPadding = PaddingValues(horizontal = 9.dp),
                        shape = RoundedCornerShape(9.dp),
                        colors =
                            ButtonDefaults.filledTonalButtonColors(
                                containerColor = colors.surfaceVariant,
                                contentColor = ink,
                            ),
                    ) {
                        Icon(BridgeIcons.Filter, null, Modifier.size(16.dp))
                        Text(if (order) " 最早" else " 最新", fontSize = 12.sp)
                    }
                }
                ListPanel {
                    item {
                        val cancelled = report.cancelled
                        val success = report.counts.success
                        val total = report.completed
                        val input = report.input
                        val output = report.output
                        fun pct(num: Long, den: Long) =
                            if (den == 0L) "—" else "%.1f%%".format(num * 100.0 / den)
                        val speed = report.counts.averageSpeed?.let { "%.1f t/s".format(it) } ?: "—"
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Metric(
                                Modifier.weight(1f),
                                "本周期调用",
                                "${report.counts.total} 次",
                                "成功率 ${pct(success.toLong(),total.toLong())} · 取消 $cancelled",
                            )
                            Metric(
                                Modifier.weight(1f),
                                "平均首字",
                                seconds(report.latency),
                                "生成均速 $speed",
                            )
                            Metric(
                                Modifier.weight(1f),
                                "输入 Token",
                                ModelQuotaFormatting.compactTokens(input),
                                "缓存命中 ${pct(report.cached,input)}",
                            )
                            Metric(
                                Modifier.weight(1f),
                                "输出 Token",
                                ModelQuotaFormatting.compactTokens(output),
                                "含思考 ${pct(report.thinking,output)}",
                            )
                        }
                    }
                    report.groups.forEach { (date, records) ->
                        item(key = "date-$date", contentType = "heading") {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Caption("$date   ·   ${records.size} 条")
                                TableHead()
                            }
                        }
                        items(records, key = { it.id }, contentType = { "call" }) {
                            CallRow(it, n, rt.calls, standalone = true)
                        }
                    }
                }
            }
        }
    }
}

private fun quotaFile(save: Boolean): File? {
    val dialog =
        FileDialog(
            null as Frame?,
            if (save) "导出配额" else "导入配额",
            if (save) FileDialog.SAVE else FileDialog.LOAD,
        )
    return try {
        dialog.file = if (save) "GGGateway-quota.json" else "*.json"
        dialog.isVisible = true
        dialog.file?.let { File(dialog.directory, it) }
    } finally {
        dialog.dispose()
    }
}

@Composable
fun Quotas(rt: DesktopRuntime, p: GatewayPreferences, initial: String? = null) {
    val revision by rt.calls.revision.collectVisible()
    val day by rt.day.collectVisible()
    val caps by rt.quotas.state.collectAsState()
    var account by remember { mutableStateOf<String?>(initial) }
    var menu by remember { mutableStateOf(false) }
    var previous by remember { mutableStateOf(false) }
    val target = p.accounts.find { it.id == account }
    val rows by
        produceState<List<ModelQuotaRowStat>>(
            emptyList(),
            revision,
            day,
            previous,
            p.accounts,
            target?.id,
            caps,
        ) {
            value =
                withContext(Dispatchers.IO) {
                    val start =
                        (if (previous) QuotaDay.previousStart() else QuotaDay.start())
                            .toEpochMilli()
                    val end = (if (previous) QuotaDay.start() else QuotaDay.next()).toEpochMilli()
                    val usage =
                        ModelQuotaStore.aggregateUsage(rt.calls.queryRange(start, end), start, end)
                    val stats =
                        rt.quotas.computeModelStats(
                            rt.quotas.configuredUpstreamModels(caps),
                            Catalog.merge(p.accounts),
                            p.accounts,
                            usageByAccount = usage,
                            period = if (previous) QuotaPeriod.PREVIOUS else QuotaPeriod.CURRENT,
                            scopedAccountId = target?.id,
                            current = caps,
                        )
                    stats.first + stats.second
                }
        }
    FlowRow(verticalArrangement = Arrangement.Center) {
        Box {
            OutlinedButton({ menu = true }) { Text((target?.label ?: "全部账号").take(12) + "  ▾") }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem(
                    { Text("全部账号") },
                    {
                        account = null
                        menu = false
                    },
                )
                p.accounts.forEach { a ->
                    DropdownMenuItem(
                        { Text(a.label) },
                        {
                            account = a.id
                            menu = false
                        },
                    )
                }
            }
        }
        Tiny(if (previous) "上一周期 ▸" else "◂ 本周期") { previous = !previous }
        Spacer(Modifier.weight(1f))
        Tiny("导入 JSON") {
            quotaFile(false)?.let { f ->
                rt.perform {
                    require(f.length() <= 4_194_304) { "配额文件太大。" }
                    val update = rt.quotas.previewImport(f.readText())
                    val apply =
                        withContext(Dispatchers.Main) {
                            JOptionPane.showConfirmDialog(
                                null,
                                "将更新 ${update.changes.size} 项配额，确认导入？",
                                "导入配额",
                                JOptionPane.YES_NO_OPTION,
                            )
                        }
                    if (apply == JOptionPane.YES_OPTION) rt.quotas.applyImport(update)
                }
            }
        }
        Tiny("导出 JSON") {
            quotaFile(true)?.let { f ->
                rt.perform("配额已导出") {
                    f.writeText(rt.quotas.exportJson(rows.map { it.upstreamModel }))
                }
            }
        }
    }
    Hint("${if(previous) QuotaDay.previousKey() else day}  ·  按美国太平洋时间零点结算。剩余次数为本机估算。")
    if (rows.isEmpty()) Hint("暂无可统计模型。添加账号并启动服务后刷新模型。")
    ListPanel {
        items(rows, key = { it.upstreamModel }) { row ->
            var edit by remember { mutableStateOf(false) }
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { Lead(row.displayModel) }
                    Tiny(if (edit) "收起" else "修改配额") { edit = !edit }
                }
                Hint(
                    "已调用 ${row.calls} 次     ·     ${row.tokens} Tokens     ·     剩余 ${if(row.capRequests>0) row.remainingRequests.toString() else "未知"} 次"
                )
                if (row.capRequests > 0)
                    LinearProgressIndicator(
                        { row.rawRequestRatio.coerceIn(0.0, 1.0).toFloat() },
                        Modifier.fillMaxWidth(),
                    )
                if (edit) {
                    Hint("配额按账号等级设置。-1 表示未知，0 表示没有额度。")
                    AccountTier.quotaTiers.forEach { tier ->
                        val cap = rt.quotas.cap(row.upstreamModel, tier, caps)
                        var count by remember(cap) { mutableStateOf(cap.maxRequests.toString()) }
                        var tokens by remember(cap) { mutableStateOf(cap.maxTokens.toString()) }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Hint(tier.label, Modifier.width(68.dp))
                            Field("次数", count, Modifier.weight(1f)) { count = it }
                            Field("Tokens", tokens, Modifier.weight(1f)) { tokens = it }
                            Tiny("保存") {
                                rt.perform("已保存配额") {
                                    val n = count.toIntOrNull()
                                    val t = tokens.toLongOrNull()
                                    require(n != null && t != null && n >= -1 && t >= -1) {
                                        "配额必须为 -1 或非负整数。"
                                    }
                                    rt.quotas.setCap(ModelQuotaCap(n, t), row.upstreamModel, tier)
                                }
                            }
                            Tiny("恢复") {
                                rt.perform { rt.quotas.restoreDefault(row.upstreamModel, tier) }
                            }
                        }
                    }
                }
            }
        }
    }
}
