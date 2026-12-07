package ru.nodewatch.network

import com.fasterxml.jackson.databind.JsonNode
import java.util.UUID

val ruleKinds = linkedMapOf("CPU_HIGH" to "Высокая загрузка CPU", "RAM_HIGH" to "Высокое использование RAM", "DISK_LOW" to "Мало места", "SERVICE_STOPPED" to "Остановка службы", "FAILED_LOGINS" to "Неудачные входы", "ADMIN_RIGHTS_GRANTED" to "Административные права", "FILE_CHANGED" to "Изменение файла", "REGISTRY_CHANGED" to "Изменение реестра", "AUDIT_TAMPERED" to "Вмешательство в аудит", "DEVICE_CONNECTED" to "Подключение устройства")
data class LiveRule(val id: UUID, val kind: String, val enabled: Boolean, val severity: String, val objectIds: List<String>, val threshold: Double?, val durationSeconds: Int?, val windowSeconds: Int?, val count: Int?)
data class LiveSettings(val revision: Long, val metricIntervalSeconds: Int, val serviceIntervalSeconds: Int, val metricRetentionDays: Int, val eventRetentionDays: Int, val alertRetentionDays: Int, val services: List<String>, val files: List<String>, val registryKeys: List<String>, val rules: List<LiveRule>)
internal fun JsonNode.strings(name: String): List<String> = required(name).let { require(it.isArray); it.map { item -> require(item.isTextual && item.asText().isNotBlank()); item.asText() } }
internal fun JsonNode.positiveInt(name: String): Int? = required(name).let { if (it.isNull) null else { require(it.isInt && it.asInt() > 0); it.asInt() } }
fun parseSettings(root: JsonNode): LiveSettings {
    val rules = root.required("rules"); require(rules.isArray)
    val revision = root.bytes("revision") ?: error("Нет версии")
    fun fixed(name: String, expected: Int): Int { val node = root.required(name); require(node.isInt && node.asInt() == expected); return expected }
    return LiveSettings(revision, fixed("metricIntervalSeconds",5), fixed("serviceIntervalSeconds",10), fixed("metricRetentionDays",30), fixed("eventRetentionDays",90), fixed("alertRetentionDays",90), root.strings("services"), root.strings("files"), root.strings("registryKeys"), rules.map {
        val kind = it.text("kind"); require(kind in ruleKinds)
        val severity = it.text("severity"); require(severity in alertSeverities)
        val enabled = it.required("enabled"); require(enabled.isBoolean)
        LiveRule(UUID.fromString(it.text("id")), kind, enabled.asBoolean(), severity, it.strings("objectIds"), it.number("threshold",100.0), it.positiveInt("durationSeconds"), it.positiveInt("windowSeconds"), it.positiveInt("count"))
    })
}
fun validateSettings(settings: LiveSettings) {
    require(settings.revision in 0 until Long.MAX_VALUE)
    require(settings.metricIntervalSeconds == 5 && settings.serviceIntervalSeconds == 10 && settings.metricRetentionDays == 30 && settings.eventRetentionDays == 90 && settings.alertRetentionDays == 90)
    listOf(settings.services,settings.files,settings.registryKeys).forEach { require(it.all(String::isNotBlank) && it.distinct().size == it.size) }
    require(settings.rules.map { it.id }.distinct().size == settings.rules.size)
    settings.rules.forEach { rule ->
        require(rule.kind in ruleKinds && rule.severity in alertSeverities && rule.objectIds.all(String::isNotBlank) && rule.objectIds.distinct().size == rule.objectIds.size)
        require(rule.threshold == null || rule.threshold.isFinite() && rule.threshold in 0.0..100.0)
        listOf(rule.durationSeconds, rule.windowSeconds, rule.count).forEach { require(it == null || it > 0) }
        val needsObjects = rule.kind in listOf("DISK_LOW","SERVICE_STOPPED","FILE_CHANGED","REGISTRY_CHANGED")
        if (needsObjects) require((!rule.enabled && rule.kind in listOf("DISK_LOW","SERVICE_STOPPED","FILE_CHANGED","REGISTRY_CHANGED")) || rule.objectIds.isNotEmpty()) else require(rule.objectIds.isEmpty())
        when (rule.kind) {
            "CPU_HIGH", "RAM_HIGH" -> require(rule.threshold != null && rule.durationSeconds != null && rule.windowSeconds == null && rule.count == null)
            "DISK_LOW" -> require(rule.threshold != null && rule.durationSeconds == null && rule.windowSeconds == null && rule.count == null)
            "FAILED_LOGINS" -> require(rule.threshold == null && rule.durationSeconds == null && rule.windowSeconds != null && rule.count != null)
            else -> require(rule.threshold == null && rule.durationSeconds == null && rule.windowSeconds == null && rule.count == null)
        }
        val available = when(rule.kind) { "SERVICE_STOPPED" -> settings.services; "FILE_CHANGED" -> settings.files; "REGISTRY_CHANGED" -> settings.registryKeys; else -> null }
        if (available != null) require(available.containsAll(rule.objectIds))
    }
}
