package com.gggateway.desktop

import com.gggateway.gateway.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

// InvocationStore already returns newest first. Keep one index across the three views.
// Individual calls can change accounts while retrying. Count each account once per call.
internal class CycleIndex(val records: List<InvocationRecord>) {
    val byAccount: Map<String, Int> = buildMap {
        val seen = HashSet<String>()
        for (record in records) {
            seen.clear()
            record.accountId?.let(seen::add)
            record.quotaAttempts?.forEach { seen.add(it.accountId) }
            for (id in seen) if (id.isNotBlank()) put(id, (get(id) ?: 0) + 1)
        }
    }
    val recent = records.take(5)
}

internal fun DesktopRuntime.cycleIndex() =
    combine(day, calls.revision, calls.visible) { _, _, _ -> Unit }
        .conflate()
        .map {
            // Limit disk reads during bursts of streaming updates. Always process the latest
            // revision.
            delay(180)
            CycleIndex(calls.query(QuotaDay.start().toEpochMilli()))
        }
        .flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.WhileSubscribed(3500, 30_000), CycleIndex(emptyList()))

private val dateFormat = DateTimeFormatter.ofPattern("MM-dd").withZone(ZoneId.systemDefault())

internal class CallReport(
    val matched: Int,
    val successes: Int,
    val groups: Map<String, List<InvocationRecord>>,
    val counts: InvocationCounts,
    val cancelled: Int,
    val latency: Long?,
    val input: Long,
    val output: Long,
    val cached: Long,
    val thinking: Long,
) {
    companion object {
        val empty =
            CallReport(
                0,
                0,
                emptyMap(),
                InvocationCounts.calculate(emptyList()),
                0,
                null,
                0,
                0,
                0,
                0,
            )
    }
}

internal suspend fun CycleIndex.report(
    query: String,
    status: Int,
    oldestFirst: Boolean,
): CallReport {
    val context = currentCoroutineContext()
    var matched = 0
    var ok = 0
    var cancelled = 0
    var ttftSum = 0L
    var ttftCount = 0
    var input = 0L
    var output = 0L
    var cached = 0L
    var thinking = 0L
    val rows = ArrayList<InvocationRecord>()
    val groups = linkedMapOf<String, MutableList<InvocationRecord>>()
    for (r in if (oldestFirst) records.asReversed() else records) {
        context.ensureActive()
        if (
            query.isNotEmpty() &&
                !r.model.contains(query, true) &&
                !r.accountLabel.contains(query, true) &&
                !r.id.contains(query, true) &&
                r.error?.contains(query, true) != true
        )
            continue
        matched++
        val success = r.status == InvocationStatus.SUCCESS
        if (success) ok++
        if (status != 0 && success != (status == 1)) continue
        if (r.status == InvocationStatus.CANCELLED) cancelled++
        r.ttftMs?.let {
            ttftSum += it
            ttftCount++
        }
        input += r.inputTotal ?: 0L
        output += r.outputTotal ?: 0L
        cached += r.cacheTokens
        thinking += r.thinkingTokens
        rows.add(r)
        val date = dateFormat.format(Instant.ofEpochMilli(r.startedAt))
        groups.getOrPut(date) { arrayListOf() }.add(r)
    }
    return CallReport(
        matched,
        ok,
        groups,
        InvocationCounts.calculate(rows),
        cancelled,
        if (ttftCount == 0) null else ttftSum / ttftCount,
        input,
        output,
        cached,
        thinking,
    )
}
