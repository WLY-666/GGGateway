package com.gggateway.desktop

import com.gggateway.gateway.*
import kotlin.system.measureNanoTime
import kotlin.test.*
import kotlinx.coroutines.runBlocking

class ActivityIndexTest {
    @Test
    fun onlyFinishedCallsAffectSuccessRateAndOnlyErrorsMatchFailureFilter() = runBlocking {
        val records = InvocationStatus.entries.map {
            InvocationRecord(status = it, model = "alias", upstreamModel = "Target")
        }
        val index = CycleIndex(records)
        val all = index.report("target", 0, false)
        assertEquals(4, all.matched)
        assertEquals(2, all.completed)
        assertEquals(1, all.successes)
        assertEquals(1, all.failures)
        assertEquals(1, all.cancelled)
        val failed = index.report("alias", 2, false)
        assertEquals(InvocationStatus.ERROR, failed.groups.values.flatten().single().status)
    }

    @Test
    fun detailReturnPreservesFiltersUntilOpeningANewList() {
        val nav = Navigation()
        nav.calls("demo")
        nav.callStatus = 2
        nav.oldestFirst = true
        nav.openCall(InvocationRecord())
        nav.page = ""
        assertEquals(2, nav.callStatus)
        assertTrue(nav.oldestFirst)
        assertEquals("demo", nav.filter)
        nav.calls()
        assertEquals(0, nav.callStatus)
        assertFalse(nav.oldestFirst)
        assertEquals("", nav.filter)
    }

    @Test
    fun streamFramesDoNotInvalidateHistory() {
        val r = InvocationRecord(status = InvocationStatus.ACTIVE, accountId = "A")
        fun signature(row: InvocationRecord) = mapOf(row.id to row).activeRows()
        val initial = signature(r)
        repeat(1000) { i ->
            val frame =
                r.copy(
                    durationMs = i.toLong(),
                    outputTokens = i.toLong(),
                    events = listOf(InvocationEvent(i.toLong(), "stream")),
                )
            assertEquals(initial, signature(frame))
        }
        assertNotEquals(initial, signature(r.copy(ttftMs = 300)))
        assertNotEquals(initial, signature(r.copy(accountId = "B")))
        assertNotEquals(initial, signature(r.copy(status = InvocationStatus.SUCCESS)))
    }

    @Test
    fun groupAcrossMidnightInEitherDirection() = runBlocking {
        val start =
            java.time.LocalDate.now()
                .atStartOfDay(java.time.ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli()
        val index =
            CycleIndex(
                listOf(InvocationRecord(startedAt = start), InvocationRecord(startedAt = start - 1))
            )
        for (reverse in listOf(false, true)) {
            val report = index.report("", 0, reverse)
            assertEquals(2, report.groups.size)
            assertEquals(
                if (reverse) index.records.reversed() else index.records,
                report.groups.values.flatten(),
            )
        }
    }

    @Test
    fun countOncePerAccountAfterRetries() {
        val records =
            listOf(
                InvocationRecord(
                    accountId = "B",
                    quotaAttempts = listOf(QuotaAttempt("A"), QuotaAttempt("A"), QuotaAttempt("B")),
                ),
                InvocationRecord(accountId = "C", quotaAttempts = listOf(QuotaAttempt("B"))),
                InvocationRecord(accountId = "A"),
                InvocationRecord(accountId = null),
            )
        val index = CycleIndex(records)
        assertEquals(mapOf("A" to 2, "B" to 2, "C" to 1), index.byAccount)
    }

    @Test
    fun largeCycleMatchesGatewayCountsAndFilters() = runBlocking {
        val ids = List(100) { "id-" + it }
        val records =
            List(10000) { i ->
                InvocationRecord(
                    id = "r-" + i,
                    startedAt = 1700000000000L - i * 1000L,
                    accountId = ids[i % 100],
                    model = if (i % 2 == 0) "Demo" else "Alpha",
                    quotaAttempts =
                        if (i % 7 == 0) listOf(QuotaAttempt("id-6"), QuotaAttempt("id-6"))
                        else null,
                    status =
                        when (i % 4) {
                            0,
                            1 -> InvocationStatus.SUCCESS
                            2 -> InvocationStatus.ERROR
                            else -> InvocationStatus.CANCELLED
                        },
                    inputTokens = 10L,
                    outputTokens = 20L,
                    cacheTokens = 2L,
                    thinkingTokens = 3L,
                    ttftMs = if (i % 2 == 0) 400L else null,
                )
            }
        fun legacy() =
            ids.associateWith { id -> records.count { it.matchesScope(targetAccountId = id) } }
        val reference = legacy()
        repeat(2) { assertEquals(reference, CycleIndex(records).byAccount) }
        val old = List(5) { measureNanoTime { assertEquals(reference, legacy()) } }.sorted()[2]
        val indexed =
            List(5) { measureNanoTime { assertEquals(reference, CycleIndex(records).byAccount) } }
                .sorted()[2]
        println(
            "100 accounts x 10000 records median old: " + old + " ns, index: " + indexed + " ns"
        )
        val data = CycleIndex(records)
        assertEquals(records.take(5), data.recent)
        val full = data.report("", 0, false)
        assertEquals(records, full.groups.values.flatten())
        assertEquals(2500, full.cancelled)
        assertEquals(400L, full.latency)
        assertEquals(100000L, full.input)
        assertEquals(230000L, full.output)
        assertEquals(20000L, full.cached)
        assertEquals(30000L, full.thinking)
        val results = data.report("dEMO", 1, true)
        assertEquals(5000, results.matched)
        assertEquals(2500, results.successes)
        assertEquals(2500, results.counts.total)
        assertEquals("r-9996", results.groups.values.first().first().id)
        assertEquals(2500, data.report("Alph", 0, false).cancelled)
        assertEquals(0, data.report("Alph", 2, false).counts.total)
        assertEquals(2500, data.report("Demo", 2, false).counts.total)
        assertEquals(0, data.report("missing", 0, false).counts.total)
    }
}
