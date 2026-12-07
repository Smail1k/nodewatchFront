package ru.nodewatch.model

import java.time.Duration

enum class HistoryMetric(val label: String, val unit: String) {
    CPU("CPU", "%"), RAM("RAM", "%"), DISK_FREE("Свободно C:", "%"), NETWORK_RX("Сеть · приём", "КиБ/с");

    fun value(sample: Sample): Double? = when (this) {
        CPU -> sample.cpu
        RAM -> sample.ram
        DISK_FREE -> sample.diskFree
        NETWORK_RX -> sample.receiveBytesPerSecond?.div(1024.0)
    }?.takeIf { it.isFinite() && it >= 0 && (this == NETWORK_RX || it <= 100) }

    fun upperBound(samples: List<Sample>): Double = if (this == NETWORK_RX) {
        (samples.mapNotNull(::value).maxOrNull()?.times(1.1) ?: 1.0).coerceAtLeast(1.0)
    } else 100.0
}

// Не соединяем пропуски, повторы времени и разрывы сбора больше десяти секунд.
fun historySegments(samples: List<Sample>, metric: HistoryMetric): List<Pair<Sample, Sample>> =
    samples.sortedBy { it.at }.zipWithNext().filter { (a, b) ->
        val gap = Duration.between(a.at, b.at)
        metric.value(a) != null && metric.value(b) != null &&
            !gap.isZero && !gap.isNegative && gap <= Duration.ofSeconds(10)
    }
