package ru.nodewatch.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import ru.nodewatch.network.*
import ru.nodewatch.model.Freshness
import ru.nodewatch.model.freshness
import java.time.Duration
import java.time.Instant
import java.util.Locale

private val russian = Locale.forLanguageTag("ru")
private fun decimal(value: Double) = String.format(russian, "%.1f", value)

private fun capacity(bytes: Long?): String {
    if (bytes == null) return "Нет данных"
    val mib = bytes / 1048576.0
    return if (mib < 1024) "${decimal(mib)} МиБ" else "${decimal(mib / 1024)} ГиБ"
}

private fun rate(bytes: Double?) = bytes?.let { "${decimal(it / 1024)} КиБ/с" } ?: "Нет данных"

@Composable
fun LiveOverviewContent(value: LiveOverview, elapsed: Duration) {
    val now = value.serverTime.plus(elapsed)
    val status = freshness(value.measuredAt, now)
    val sample = value.sample
    Text(when (status) {
        Freshness.CURRENT -> "Данные актуальны"
        Freshness.STALE -> "Нет актуальных данных"
        Freshness.MISSING -> "Нет подтверждённых измерений"
    }, color = if (status == Freshness.CURRENT) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
    value.measuredAt?.let { Text("Последнее измерение · ${time(it)}", style = MaterialTheme.typography.bodySmall) }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Metric("CPU", value.cpu, "%")
        val memory = sample?.let { "${capacity(it.ramUsedBytes)} из ${capacity(it.ramTotalBytes)}" }
        Metric("Оперативная память", value.ram, "%", memory)
        Metric("Активные оповещения", value.activeAlerts.toDouble(), "")
    }

    LivePanel("Диски") {
        val disks = sample?.disks
        if (disks.isNullOrEmpty()) Text(if (disks == null) "Нет измерений дисков" else "Дисков в снимке нет")
        disks?.forEachIndexed { index, disk ->
            if (index > 0) HorizontalDivider()
            val name = disk.label ?: "Том ${disk.id}"
            val percent = disk.freePercent?.let { " · ${decimal(it)} %" }.orEmpty()
            ObjectSummary(name, "Свободно ${capacity(disk.freeBytes)} из ${capacity(disk.totalBytes)}$percent")
            disk.freePercent?.let { free ->
                LinearProgressIndicator(progress = { (free / 100).toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            }
        }
    }
    LivePanel("Сетевые интерфейсы") {
        val networks = sample?.networks
        if (networks.isNullOrEmpty()) Text(if (networks == null) "Нет измерений сети" else "Интерфейсов в снимке нет")
        networks?.forEachIndexed { index, network ->
            if (index > 0) HorizontalDivider()
            ObjectSummary(network.label ?: network.id, "Приём: ${rate(network.rx)}   ·   Передача: ${rate(network.tx)}")
        }
    }
    LivePanel("Выбранные службы") {
        if (value.services.isEmpty()) Text("Выбранных служб нет")
        val states = mapOf("RUNNING" to "Работает", "STOPPED" to "Остановлена", "START_PENDING" to "Запускается", "STOP_PENDING" to "Останавливается", "PAUSED" to "Приостановлена", "PAUSE_PENDING" to "Приостанавливается", "CONTINUE_PENDING" to "Возобновляется")
        value.services.forEachIndexed { index, service ->
            if (index > 0) HorizontalDivider()
            val age = when (freshness(service.measuredAt, now)) {
                Freshness.CURRENT -> service.measuredAt?.let(::time).orEmpty()
                Freshness.STALE -> "Измерение устарело · ${service.measuredAt?.let(::time).orEmpty()}"
                Freshness.MISSING -> "Нет подтверждённых данных"
            }
            ObjectSummary(service.displayName ?: service.name, "${states[service.state] ?: "Неизвестно"} · $age")
        }
    }
}

@Composable
private fun LivePanel(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun ObjectSummary(name: String, summary: String) {
    Text(name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
    Text(summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun LiveHistory(api: NodeWatchApi, onExpired: () -> Unit) {
    val now = remember { Instant.now() }
    var from by remember { mutableStateOf(now.minusSeconds(3600).toString()) }
    var to by remember { mutableStateOf(now.toString()) }
    var query by remember { mutableStateOf(EventQuery(now.minusSeconds(3600), now, size = 200)) }
    var refresh by remember { mutableStateOf(0) }
    var page by remember { mutableStateOf<LiveMetricPage?>(null) }
    var error by remember { mutableStateOf("") }; var loading by remember { mutableStateOf(false) }
    var metric by remember { mutableStateOf("cpu") }
    var objectId by remember { mutableStateOf("") }
    var quickPeriod by remember { mutableStateOf(60L) }
    LaunchedEffect(api, query, refresh) {
        loading = true; page = null; error = ""
        try {
            val result = runInterruptible(Dispatchers.IO) { api.history(query) }; ensureActive()
            require(result.page == query.page && result.size == query.size); page = result
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: SessionExpired) { onExpired() }
        catch (_: Exception) { error = "Не удалось загрузить историю. Повторите запрос." }
        finally { loading = false }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(5L to "5 минут", 15L to "15 минут", 60L to "Час").forEach { (minutes, label) ->
                FilterChip(quickPeriod == minutes, onClick = {
                    val end = Instant.now()
                    val start = end.minusSeconds(minutes * 60)
                    from = start.toString()
                    to = end.toString()
                    query = EventQuery(start, end, size = 200)
                    quickPeriod = minutes
                }, label = { Text(label) })
            }
        }
        OutlinedTextField(from, { from = it }, label = { Text("Начало UTC (включительно)") })
        OutlinedTextField(to, { to = it }, label = { Text("Конец UTC (исключительно)") })
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                try {
                    query = EventQuery(Instant.parse(from), Instant.parse(to), size = 200)
                    quickPeriod = 0L
                    refresh++
                } catch (_: Exception) { error = "Проверьте период UTC." }
            }) { Text("Загрузить период") }
            ServerExportButton(api, "metrics", query.queryString(), onExpired)
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
        EventChoice(metric, linkedMapOf("cpu" to "CPU, %", "ram" to "RAM, %", "disk" to "Свободно на диске, %", "rx" to "Приём сети, КиБ/с", "tx" to "Передача сети, КиБ/с"), "Выберите показатель") { if (it.isNotEmpty()) { metric = it; objectId = "" } }
        page?.let { result ->
            val objects = if (metric == "disk") result.items.flatMap { it.disks.orEmpty().map { disk -> disk.id to (disk.label ?: disk.id) } }.toMap() else result.items.flatMap { it.networks.orEmpty().map { net -> net.id to (net.label ?: net.id) } }.toMap()
            if (metric in listOf("disk", "rx", "tx")) EventChoice(objectId, objects, "Выберите объект из снимков") { objectId = it }
            val samples = result.items.sortedBy { it.at }
            fun number(s: LiveSample): Double? = when (metric) { "cpu" -> s.cpu; "ram" -> s.ram; "disk" -> s.disks?.find { it.id == objectId }?.freePercent; "rx" -> s.networks?.find { it.id == objectId }?.rx?.div(1024); "tx" -> s.networks?.find { it.id == objectId }?.tx?.div(1024); else -> null }
            val values = samples.mapNotNull(::number)
            Text("Всего снимков: ${result.total} · страница ${result.page + 1} · график только этой страницы (${result.items.size} снимков)")
            if (values.isEmpty()) Text("Измерений выбранного показателя/объекта нет") else {
                val upper = if (metric in listOf("cpu", "ram", "disk")) 100.0 else (values.maxOrNull()!! * 1.1).coerceAtLeast(1.0)
                Text("Шкала 0–${decimal(upper)} ${if (metric in listOf("rx", "tx")) "КиБ/с" else "%"}")
                Canvas(Modifier.fillMaxWidth().height(220.dp).background(Color.White)) {
                    val start = samples.first().at.toEpochMilli(); val span = (samples.last().at.toEpochMilli() - start).coerceAtLeast(1)
                    fun point(s: LiveSample) = Offset((s.at.toEpochMilli()-start).toFloat()/span*size.width, size.height*(1-(number(s)!!/upper).toFloat()))
                    samples.zipWithNext().forEach { (a,b) -> if (number(a)!=null && number(b)!=null && b.at > a.at && java.time.Duration.between(a.at,b.at) <= java.time.Duration.ofSeconds(10)) drawLine(Color(0xFF176B63), point(a), point(b), 2.dp.toPx()) }
                    samples.filter { number(it)!=null }.forEach { drawCircle(Color(0xFF176B63), 2.dp.toPx(), point(it)) }
                }
                Text("${time(samples.first().at)} — ${time(samples.last().at)}")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ query = query.copy(page = query.page - 1) }, enabled = query.page > 0) { Text("Назад") }
                OutlinedButton({ query = query.copy(page = query.page + 1) }, enabled = (result.page.toLong()+1)*result.size < result.total) { Text("Далее") }
            }
        }
    }
}
