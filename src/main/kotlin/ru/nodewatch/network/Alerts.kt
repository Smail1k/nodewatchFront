package ru.nodewatch.network

import com.fasterxml.jackson.databind.JsonNode
import java.time.Instant
import java.util.UUID
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

val alertStates = linkedMapOf("ACTIVE" to "Активно", "RECOVERED" to "Восстановлено", "EVENT" to "Событие")
val alertSeverities = linkedMapOf("INFO" to "Информация", "WARNING" to "Предупреждение", "CRITICAL" to "Критическая")
data class AlertQuery(val from: Instant, val to: Instant, val state: String = "", val severity: String = "", val ruleId: UUID? = null, val page: Int = 0, val size: Int = 50) {
    init { require(from < to && page >= 0 && size in 1..200); require(state.isEmpty() || state in alertStates); require(severity.isEmpty() || severity in alertSeverities) }
    fun queryString() = linkedMapOf("from" to from.toString(), "to" to to.toString(), "state" to state, "severity" to severity, "ruleId" to ruleId?.toString().orEmpty(), "page" to page.toString(), "size" to size.toString(), "order" to "desc")
        .filterValues { it.isNotEmpty() }.entries.joinToString("&") { (key, value) -> "$key=${URLEncoder.encode(value, StandardCharsets.UTF_8)}" }
}
data class LiveAlert(val id: UUID, val ruleId: UUID, val objectId: String?, val kind: String, val state: String, val severity: String, val raisedAt: Instant, val recoveredAt: Instant?, val reason: String, val sourceEventId: UUID?)
data class LiveAlertPage(val serverTime: Instant, val items: List<LiveAlert>, val page: Int, val size: Int, val total: Long)
fun parseAlert(root: JsonNode): LiveAlert {
    val kind = root.text("kind"); val state = root.text("state"); val severity = root.text("severity")
    require(kind in listOf("THRESHOLD", "EVENT") && state in alertStates && severity in alertSeverities)
    val raised = Instant.parse(root.text("raisedAt"))
    val recovered = root.nullText("recoveredAt")?.let(Instant::parse)
    require((kind == "EVENT") == (state == "EVENT"))
    require(if (state == "RECOVERED") recovered != null && recovered >= raised else recovered == null)
    return LiveAlert(UUID.fromString(root.text("id")), UUID.fromString(root.text("ruleId")), root.nullText("objectId"), kind, state, severity, raised, recovered, root.text("reason"), root.nullText("sourceEventId")?.let(UUID::fromString))
}
fun parseAlertPage(root: JsonNode): LiveAlertPage {
    val items = root.required("items"); val page = root.required("page"); val size = root.required("size"); val total = root.required("totalElements")
    require(items.isArray && page.isInt && page.asInt() >= 0 && size.isInt && size.asInt() in 1..200 && total.isIntegralNumber && total.canConvertToLong() && total.asLong() >= 0 && items.size() <= size.asInt())
    return LiveAlertPage(Instant.parse(root.text("serverTime")), items.map(::parseAlert), page.asInt(), size.asInt(), total.asLong())
}
