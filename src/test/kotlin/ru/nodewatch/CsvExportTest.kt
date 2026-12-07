package ru.nodewatch

import org.junit.jupiter.api.Test
import kotlin.test.*
import ru.nodewatch.data.*
import ru.nodewatch.model.*
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.CancellationException

class CsvExportTest {
    private fun inDirectory(check: (Path) -> Unit) {
        val dir = Files.createTempDirectory("nodewatch-csv-test-")
        try { check(dir) } finally {
            Files.list(dir).use { paths -> paths.forEach { Files.deleteIfExists(it) } }
            Files.deleteIfExists(dir)
        }
    }

    @Test fun exportsAllFilteredRowsBeyondPageAndPreservesUnknowns() = inDirectory { dir ->
        val now = Instant.parse("2026-11-23T12:00:00Z")
        val filter = EventFilter(now.minusSeconds(4000), now.plusNanos(1), category = "Входы")
        val events = DemoRepository().events(now).filter(filter::matches)
        assertTrue(events.size > 15)
        assertFalse(EventFilter(now.minusSeconds(4000), now.plusNanos(1), category = "Вхо").matches(events.first()))
        val target = dir.resolve("events.csv")
        assertEquals(events.size.toLong(), saveDemoCsv(target, DemoCsvExport.events(events)))
        val bytes = Files.readAllBytes(target)
        assertContentEquals(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()), bytes.take(3).toByteArray())
        val text = Files.readString(target)
        assertEquals(events.size + 1, text.split("\r\n").filter(String::isNotEmpty).size)
        assertTrue(text.contains("\"true\",\"0\""))
        assertTrue(text.contains("\"Входы\",\"\","))
        assertFalse(text.contains("Файлы"))
        assertEquals(1L, Files.list(dir).use { it.count() })
    }

    @Test fun quotesTextAndNeutralizesSpreadsheetFormulas() {
        assertEquals("\"a,\"\"b\"\"\r\nc\"", csvCell("a,\"b\"\r\nc"))
        listOf("=1+1", " +SUM(A1)", "-1", "@cmd", "\tvalue", "\rvalue").forEach {
            assertTrue(csvCell(it).startsWith("\"'"))
        }
        assertEquals("\"\"", csvCell(null))
        assertEquals("\"Обычный текст\"", csvCell("Обычный текст"))
    }

    @Test fun emptyExportHasHeaderAndMetricsKeepBaseUnits() = inDirectory { dir ->
        val target = dir.resolve("empty.csv")
        assertEquals(0L, saveDemoCsv(target, DemoCsvExport.events(emptyList())))
        assertEquals(1, Files.readString(target).count { it == '\n' })
        val sample = Sample(Instant.EPOCH, null, 62.0, 8.4, 2048.0)
        val rows = DemoCsvExport.metrics(listOf(sample)).rows.toList()
        assertEquals(4, rows.size)
        assertNull(rows[0][4])
        assertEquals("2048.0", rows.last()[4])
        assertEquals("bytesPerSecond", rows.last()[5])
    }

    @Test fun failedOrCancelledExportPreservesExistingFileAndCleansPartial() = inDirectory { dir ->
        val target = dir.resolve("existing.csv")
        Files.writeString(target, "previous")
        val broken = DemoCsv(listOf("a"), sequence {
            yield(listOf("first"))
            error("Сбой источника")
        })
        assertFailsWith<IllegalStateException> { saveDemoCsv(target, broken) }
        assertEquals("previous", Files.readString(target))
        assertFailsWith<CancellationException> {
            saveDemoCsv(target, DemoCsvExport.events(emptyList())) { throw CancellationException() }
        }
        assertEquals("previous", Files.readString(target))
        assertEquals(1L, Files.list(dir).use { it.count() })
        saveDemoCsv(target, DemoCsvExport.events(emptyList()))
        assertTrue(Files.readString(target).startsWith("\uFEFF\"demo\""))
    }
}
