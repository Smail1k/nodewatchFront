package ru.nodewatch.model

import java.time.Duration
import java.time.Instant

data class Sample(val at: Instant, val cpu: Double?, val ram: Double?, val diskFree: Double?, val receiveBytesPerSecond: Double?)
data class Event(val id: Int, val at: Instant, val category: String, val actor: String?, val action: String, val target: String?, val outcome: String, val details: String)
data class Alert(val id: String, val at: Instant, val reason: String, val severity: String, val state: String)
enum class Scenario(val label: String) { NORMAL("Обычные данные"), EMPTY("Пустая выборка"), STALE("Устаревшие данные"), ERROR("Ошибка соединения"), LOADING("Загрузка") }
enum class Freshness { CURRENT, STALE, MISSING }
fun freshness(measuredAt: Instant?, now: Instant): Freshness = when {
    measuredAt == null -> Freshness.MISSING
    measuredAt > now -> Freshness.MISSING
    Duration.between(measuredAt, now) >= Duration.ofSeconds(30) -> Freshness.STALE
    else -> Freshness.CURRENT
}
data class EventFilter(val from: Instant, val to: Instant, val category: String = "", val actor: String = "", val target: String = "", val outcome: String = "") {
    init { require(from < to) }
    fun matches(e: Event) = e.at >= from && e.at < to &&
        (category.isBlank() || e.category == category) &&
        (actor.isBlank() || e.actor?.contains(actor, true) == true) &&
        (target.isBlank() || e.target?.contains(target, true) == true) &&
        (outcome.isBlank() || e.outcome == outcome)
}
fun <T> page(items: List<T>, index: Int, size: Int): List<T> {
    require(index >= 0 && size > 0)
    return items.drop(index * size).take(size)
}
