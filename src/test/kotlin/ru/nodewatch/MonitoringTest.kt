package ru.nodewatch

import kotlin.test.*
import org.junit.jupiter.api.Test
import ru.nodewatch.data.DemoRepository
import ru.nodewatch.model.*
import java.time.Instant

class MonitoringTest {
    private val now = Instant.parse("2026-11-18T12:00:00Z")
    @Test fun freshnessUsesMeasurementAgeAndIncludesBoundary() {
        assertEquals(Freshness.CURRENT, freshness(now.minusSeconds(29), now))
        assertEquals(Freshness.STALE, freshness(now.minusSeconds(30), now))
        assertEquals(Freshness.STALE, freshness(now.minusSeconds(31), now))
        assertEquals(Freshness.MISSING, freshness(null, now))
        assertEquals(Freshness.MISSING, freshness(now.plusSeconds(1), now))
    }
    @Test fun filtersApplyBeforePaginationAndUnknownActorDoesNotMatch() {
        val repository = DemoRepository()
        val all = repository.events(now)
        assertTrue(all.size > 15)
        val filtered = all.filter(EventFilter(now.minusSeconds(4000), now.plusSeconds(1), actor = "operator")::matches)
        assertTrue(filtered.size > 15)
        assertTrue(filtered.all { it.actor != null })
        val pages = (0..((filtered.size-1)/15)).flatMap { page(filtered, it, 15) }
        assertEquals(filtered, pages)
        assertEquals(emptyList(), page(filtered, 100, 15))
    }
    @Test fun periodIsHalfOpenAndMissingMetricIsPreserved() {
        val event = DemoRepository().events(now).first()
        assertTrue(EventFilter(now, now.plusSeconds(1)).matches(event))
        assertFalse(EventFilter(now.minusSeconds(1), now).matches(event))
        assertTrue(DemoRepository().samples(now).any { it.cpu == null })
    }
    @Test fun refreshingDoesNotCreateNewActiveAlerts() {
        val repository = DemoRepository()
        assertEquals(repository.alerts(now).map { it.id }, repository.alerts(now.plusSeconds(5)).map { it.id })
        assertEquals(1, repository.alerts(now).count { it.state == "Активно" })
    }
    @Test fun historyPreservesGapsAndUnits() {
        val a = Sample(now, 40.0, null, 8.0, 2048.0)
        val missing = a.copy(at = now.plusSeconds(5), cpu = null)
        val b = a.copy(at = now.plusSeconds(10))
        assertTrue(historySegments(listOf(a, missing, b), HistoryMetric.CPU).isEmpty())
        assertEquals(1, historySegments(listOf(a, b), HistoryMetric.CPU).size)
        assertTrue(historySegments(listOf(a, b.copy(at = now.plusSeconds(11))), HistoryMetric.CPU).isEmpty())
        assertTrue(historySegments(listOf(a, a), HistoryMetric.CPU).isEmpty())
        assertNull(HistoryMetric.CPU.value(a.copy(cpu = Double.NaN)))
        assertNull(HistoryMetric.RAM.value(a))
        assertEquals(2.0, HistoryMetric.NETWORK_RX.value(a))
        assertEquals(100.0, HistoryMetric.DISK_FREE.upperBound(listOf(a)))
        assertEquals(1.0, HistoryMetric.NETWORK_RX.upperBound(emptyList()))
        assertEquals(2.2, HistoryMetric.NETWORK_RX.upperBound(listOf(a)))
    }
}
