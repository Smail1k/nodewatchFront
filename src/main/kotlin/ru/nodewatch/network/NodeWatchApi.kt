package ru.nodewatch.network

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit
import java.util.concurrent.ExecutionException

class ApiFailure(val status: Int = 0) : Exception("Ошибка API")
class SessionExpired : Exception("Сеанс завершён")

// Токен намеренно исключён из моделей данных и строкового представления клиента.
class NodeWatchApi(address: String) {
    private val base = validateAddress(address)
    private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
        .followRedirects(HttpClient.Redirect.NEVER).build()
    private val json = ObjectMapper()
    @Volatile private var token: String? = null

    fun login(login: String, password: String) {
        clearSession()
        val body = json.writeValueAsString(mapOf("login" to login, "password" to password))
        val response = request("auth/login", body, authenticated = false)
        val root = json.readTree(response)
        require(root.path("tokenType").asText() == "Bearer")
        val value = root.path("accessToken").asText()
        require(value.isNotBlank() && value.none { it.isWhitespace() || it.isISOControl() })
        require(Instant.parse(root.path("expiresAt").asText()) > Instant.parse(root.path("serverTime").asText()))
        token = value
    }

    fun overview(): LiveOverview = parseOverview(json.readTree(request("overview")))
    fun events(query: EventQuery): LiveEventPage = parseEventPage(json.readTree(request("events?${query.queryString()}")))
    fun event(id: java.util.UUID): LiveEvent = parseEvent(json.readTree(request("events/$id")))
    fun alerts(query: AlertQuery): LiveAlertPage = parseAlertPage(json.readTree(request("alerts?${query.queryString()}")))
    fun alert(id: java.util.UUID): LiveAlert = parseAlert(json.readTree(request("alerts/$id")))
    fun history(query: EventQuery): LiveMetricPage {
        require(query.category.isEmpty() && query.actor.isEmpty() && query.target.isEmpty() && query.outcome.isEmpty())
        return parseMetricPage(json.readTree(request("metrics/history?${query.queryString()}")))
    }
    fun settings(): LiveSettings = parseSettings(json.readTree(request("settings")))
    fun saveSettings(value: LiveSettings): LiveSettings {
        validateSettings(value)
        val result = parseSettings(json.readTree(request("settings", json.writeValueAsString(value), method = "PUT")))
        require(result.revision > value.revision)
        return result
    }
    fun export(dataset: String, parameters: String, target: java.nio.file.Path) {
        require(dataset in listOf("metrics", "events", "alerts"))
        val query = parameters.split("&").filterNot { it.substringBefore("=") in listOf("page", "size") }.joinToString("&")
        atomicDownload(target) { temp ->
        var subscriber: VerifiedFileSubscriber? = null
        val transferLock = Any()
        var aborted = false
        try {
            val request = HttpRequest.newBuilder(base.resolve("$dataset/export?$query"))
                .header("Authorization", "Bearer ${token ?: throw SessionExpired()}")
                .header("Accept", "text/csv").header("Accept-Encoding", "identity").timeout(Duration.ofSeconds(120)).GET().build()
            val pending = client.sendAsync(request, HttpResponse.BodyHandler<java.nio.file.Path> { info ->
                if(info.statusCode() == 401) { clearSession(); throw SessionExpired() }
                if(info.statusCode() != 200) throw ApiFailure(info.statusCode())
                require(info.headers().firstValue("Content-Encoding").orElse("") == "identity")
                val length = info.headers().firstValue("Content-Length").orElseThrow().toLong()
                val hash = info.headers().firstValue("X-Content-SHA256").orElseThrow()
                require(length >= 0 && hash.matches(Regex("[0-9a-f]{64}")))
                synchronized(transferLock) {
                    check(!aborted)
                    VerifiedFileSubscriber(temp, length, hash).also { subscriber = it }
                }
            })
            awaitResponse(pending,120,TimeUnit.SECONDS)

        } finally { synchronized(transferLock) { aborted = true; subscriber?.close() } }
        }
    }
    fun logout() { try { request("auth/logout", "") } finally { clearSession() } }
    fun clearSession() { token = null }

    private fun request(path: String, body: String? = null, authenticated: Boolean = true, method: String = "POST"): String {
        val builder = HttpRequest.newBuilder(base.resolve(path)).timeout(Duration.ofSeconds(15))
            .header("Accept", "application/json")
        if (authenticated) builder.header("Authorization", "Bearer ${token ?: throw SessionExpired()}")
        if (body == null) builder.GET() else builder.header("Content-Type", "application/json")
            .method(method, HttpRequest.BodyPublishers.ofString(body))
        val pending = client.sendAsync(builder.build(), HttpResponse.BodyHandler { BoundedJsonSubscriber() })
        val response = awaitResponse(pending, 15, TimeUnit.SECONDS)
        if (response.statusCode() == 401) { clearSession(); throw SessionExpired() }
        if (response.statusCode() !in 200..299) throw ApiFailure(response.statusCode())
        return response.body().toString(Charsets.UTF_8)
    }

    companion object {
        fun validateAddress(address: String): URI {
            val uri = URI(address.trim().trimEnd('/') + "/")
            require(uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null && uri.query == null && uri.fragment == null)
            require(uri.path == "/api/v1/")
            return uri
        }
    }
}

data class LiveOverview(val serverTime: Instant, val measuredAt: Instant?, val hostname: String?,
    val cpu: Double?, val ram: Double?, val activeAlerts: Long, val sample: LiveSample?, val services: List<LiveService>)

fun parseOverview(root: JsonNode): LiveOverview {
    val sampleNode = root.required("metrics").required("sample")
    val sample = if (sampleNode.isNull) null else parseSample(sampleNode)
    val count = root.required("activeAlertCount")
    require(count.isIntegralNumber && count.canConvertToLong() && count.asLong() >= 0)
    return LiveOverview(Instant.parse(root.text("serverTime")), sample?.at, root.nullText("hostname"), sample?.cpu, sample?.ram, count.asLong(), sample, parseServices(root))
}

// get ограничивает весь обмен, включая медленно поступающее тело ответа.
fun <T> awaitResponse(pending: java.util.concurrent.CompletableFuture<T>, timeout: Long, unit: TimeUnit): T = try {
    pending.get(timeout, unit)
} catch (error: Exception) {
    pending.cancel(true)
    if (error is InterruptedException) Thread.currentThread().interrupt()
    if (error is ExecutionException) {
        var cause = error.cause
        while(cause != null) {
            if(cause is SessionExpired || cause is ApiFailure) throw cause
            val next = cause.cause
            if(next === cause) break
            cause = next
        }
        throw (error.cause ?: error)
    }
    throw error
}
