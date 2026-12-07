package ru.nodewatch.network

import com.fasterxml.jackson.databind.JsonNode
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.UUID

val eventCategories = linkedMapOf("AUTHENTICATION" to "Входы и выходы", "COMMAND" to "Команды", "RESOURCE_ACCESS" to "Доступ к ресурсам", "FILE_REGISTRY_PERMISSIONS" to "Файлы, реестр, права", "ACCOUNT" to "Учётные записи", "GROUP_PRIVILEGES" to "Группы и привилегии", "CONFIGURATION_FILE" to "Конфигурация", "SERVICE" to "Службы", "SCHEDULER_AUTORUN" to "Планировщик и автозапуск", "AUDIT" to "Аудит", "REMOTE_CONNECTION" to "Удалённые подключения", "NETWORK_FIREWALL" to "Сеть и firewall", "SOFTWARE" to "Программы", "DEVICE_CONNECTION" to "Устройства")
val eventOutcomes = linkedMapOf("SUCCESS" to "Успех", "FAILURE" to "Неудача", "UNKNOWN" to "Неизвестно")

data class EventQuery(val from: Instant, val to: Instant, val category: String = "", val actor: String = "", val target: String = "", val outcome: String = "", val page: Int = 0, val size: Int = 50) {
    init { require(from < to && page >= 0 && size in 1..200); require(category.isEmpty() || category in eventCategories); require(outcome.isEmpty() || outcome in eventOutcomes) }
    fun queryString(): String = linkedMapOf("from" to from.toString(), "to" to to.toString(), "category" to category, "actor" to actor, "object" to target, "outcome" to outcome, "page" to page.toString(), "size" to size.toString(), "order" to "desc")
        .filterValues { it.isNotEmpty() }.entries.joinToString("&") { (key, value) -> "$key=${URLEncoder.encode(value, StandardCharsets.UTF_8)}" }
}

data class LiveEvent(val id: UUID, val at: Instant, val receivedAt: Instant, val hostname: String?, val category: String, val actor: String?, val action: String, val target: String?, val outcome: String, val details: Map<String, String?>, val provider: String, val channel: String?, val eventId: Long?, val recordId: String?)
data class LiveEventPage(val serverTime: Instant, val items: List<LiveEvent>, val page: Int, val size: Int, val total: Long)
internal fun JsonNode.text(name: String): String = required(name).let { require(it.isTextual); it.asText() }
internal fun JsonNode.nullText(name: String): String? = required(name).let { if (it.isNull) null else { require(it.isTextual); it.asText() } }
fun parseEvent(root: JsonNode): LiveEvent {
    val source = root.required("source")
    val details = root.required("details"); require(details.isObject)
    val category = root.text("category"); require(category in eventCategories)
    val outcome = root.text("outcome"); require(outcome in eventOutcomes)
    val eventId = source.required("eventId").let { if (it.isNull) null else { require(it.isIntegralNumber && it.canConvertToLong()); it.asLong() } }
    return LiveEvent(UUID.fromString(root.text("id")), Instant.parse(root.text("occurredAt")), Instant.parse(root.text("receivedAt")), root.nullText("hostname"), category, root.nullText("actor"), root.text("action"), root.nullText("object"), outcome,
        details.properties().associate { (key, value) -> require(value.isNull || value.isTextual); key to if (value.isNull) null else value.asText() }, source.text("provider"), source.nullText("channel"), eventId, source.nullText("recordId"))
}
fun parseEventPage(root: JsonNode): LiveEventPage {
    val items = root.required("items"); require(items.isArray)
    val page = root.required("page"); val size = root.required("size"); val total = root.required("totalElements")
    require(page.isInt && page.asInt() >= 0 && size.isInt && size.asInt() in 1..200 && total.isIntegralNumber && total.canConvertToLong() && total.asLong() >= 0)
    require(items.size() <= size.asInt())
    return LiveEventPage(Instant.parse(root.text("serverTime")), items.map(::parseEvent), page.asInt(), size.asInt(), total.asLong())
}
