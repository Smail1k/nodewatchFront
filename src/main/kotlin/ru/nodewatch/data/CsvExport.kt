package ru.nodewatch.data

import ru.nodewatch.model.*
import java.io.BufferedWriter
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Instant

// Формат локальных примеров отделён от серверного CSV: модели демо не содержат всех полей API.
data class DemoCsv(val headers: List<String>, val rows: Sequence<List<String?>>)

object DemoCsvExport {
    fun events(events: List<Event>) = DemoCsv(
        listOf("demo", "id", "occurredAt", "category", "actor", "action", "object", "outcome", "details"),
        events.asSequence().map { listOf("true", it.id.toString(), it.at.toString(), it.category, it.actor, it.action, it.target, it.outcome, it.details) }
    )

    fun alerts(alerts: List<Alert>) = DemoCsv(
        listOf("demo", "id", "raisedAt", "reason", "severity", "state"),
        alerts.asSequence().map { listOf("true", it.id, it.at.toString(), it.reason, it.severity, it.state) }
    )

    fun metrics(samples: List<Sample>) = DemoCsv(
        listOf("demo", "measuredAt", "metric", "object", "value", "unit"),
        samples.asSequence().flatMap { sample ->
            sequenceOf(
                metricRow(sample.at, "cpuPercent", null, sample.cpu, "percent"),
                metricRow(sample.at, "ramPercent", null, sample.ram, "percent"),
                metricRow(sample.at, "diskFreePercent", "C:", sample.diskFree, "percent"),
                metricRow(sample.at, "networkRxBytesPerSecond", "demo-interface", sample.receiveBytesPerSecond, "bytesPerSecond")
            )
        }
    )

    private fun metricRow(at: Instant, name: String, target: String?, value: Double?, unit: String) =
        listOf("true", at.toString(), name, target, value?.takeIf { it.isFinite() }?.toString(), unit)
}

// Каждое поле заключаем в кавычки, текстовые формулы обезвреживаем до экранирования.
fun csvCell(value: String?): String {
    val text = value.orEmpty()
    val first = text.firstOrNull { !it.isWhitespace() }
    val safe = if (first in listOf('=', '+', '-', '@') || text.startsWith('\t') || text.startsWith('\r')) "'$text" else text
    return "\"${safe.replace("\"", "\"\"")}\""
}

// Атомарная замена поддерживается не всеми файловыми системами: при отказе сохраняем старый файл.
fun saveDemoCsv(target: Path, csv: DemoCsv, checkCancelled: () -> Unit = {}): Long {
    val destination = target.toAbsolutePath()
    val temp = Files.createTempFile(destination.parent, ".nodewatch-", ".part")
    try {
        var count = 0L
        Files.newBufferedWriter(temp, StandardCharsets.UTF_8).use { writer ->
            writer.write("\uFEFF")
            writer.writeCsvRow(csv.headers)
            csv.rows.forEach { row ->
                checkCancelled()
                require(row.size == csv.headers.size) { "Число полей CSV не совпадает с заголовком" }
                writer.writeCsvRow(row)
                count++
            }
        }
        checkCancelled()
        Files.move(temp, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        return count
    } finally {
        Files.deleteIfExists(temp)
    }
}

private fun BufferedWriter.writeCsvRow(row: List<String?>) {
    write(row.joinToString(",", transform = ::csvCell))
    write("\r\n")
}
