package ru.nodewatch.network

import com.fasterxml.jackson.databind.JsonNode
import java.time.Instant
import java.util.UUID

data class LiveDisk(val id: String, val label: String?, val totalBytes: Long?, val freeBytes: Long?, val freePercent: Double?)
data class LiveNetwork(val id: String, val label: String?, val rx: Double?, val tx: Double?)
data class LiveService(val name: String, val displayName: String?, val measuredAt: Instant?, val state: String)
data class LiveSample(val id: UUID, val at: Instant, val cpu: Double?, val ram: Double?, val ramUsedBytes: Long?, val ramTotalBytes: Long?, val disks: List<LiveDisk>?, val networks: List<LiveNetwork>?)
internal fun JsonNode.number(name: String, max: Double = Double.MAX_VALUE): Double? = required(name).let {
    if (it.isNull) null else { require(it.isNumber && it.asDouble().isFinite() && it.asDouble() in 0.0..max); it.asDouble() }
}
internal fun JsonNode.bytes(name: String): Long? = required(name).let { if (it.isNull) null else { require(it.isIntegralNumber && it.canConvertToLong() && it.asLong() >= 0); it.asLong() } }
internal fun <T> JsonNode.nullList(name: String, parse: (JsonNode) -> T): List<T>? = required(name).let { if (it.isNull) null else { require(it.isArray); it.map(parse) } }
fun parseSample(root: JsonNode): LiveSample {
    val disks = root.nullList("disks") { LiveDisk(it.text("id"), it.nullText("label"), it.bytes("totalBytes"), it.bytes("freeBytes"), it.number("freePercent", 100.0)) }
    val networks = root.nullList("networkInterfaces") { LiveNetwork(it.text("id"), it.nullText("label"), it.number("rxBytesPerSecond"), it.number("txBytesPerSecond")) }
    return LiveSample(UUID.fromString(root.text("id")), Instant.parse(root.text("measuredAt")), root.number("cpuPercent", 100.0), root.number("ramPercent", 100.0), root.bytes("ramUsedBytes"), root.bytes("ramTotalBytes"), disks, networks)
}
fun parseServices(root: JsonNode): List<LiveService> {
    val services = root.required("services"); require(services.isArray)
    return services.map {
        val state = it.text("state"); require(state in listOf("RUNNING", "STOPPED", "START_PENDING", "STOP_PENDING", "PAUSED", "PAUSE_PENDING", "CONTINUE_PENDING", "UNKNOWN"))
        LiveService(it.text("name"), it.nullText("displayName"), it.nullText("measuredAt")?.let(Instant::parse), state)
    }
}
data class LiveMetricPage(val serverTime: Instant, val items: List<LiveSample>, val page: Int, val size: Int, val total: Long)
fun parseMetricPage(root: JsonNode): LiveMetricPage {
    val page = root.required("page"); val size = root.required("size"); val total = root.required("totalElements"); val items = root.required("items")
    require(page.isInt && page.asInt() >= 0 && size.isInt && size.asInt() in 1..200 && total.isIntegralNumber && total.canConvertToLong() && total.asLong() >= 0 && items.isArray && items.size() <= size.asInt())
    return LiveMetricPage(Instant.parse(root.text("serverTime")), items.map(::parseSample), page.asInt(), size.asInt(), total.asLong())
}
