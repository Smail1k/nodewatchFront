package ru.nodewatch.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import ru.nodewatch.network.*
import ru.nodewatch.model.freshness
import java.time.Instant

@Composable
fun LiveObjects(value: LiveOverview, elapsed: java.time.Duration) {
    val now = value.serverTime.plus(elapsed)
    Text("RAM: ${value.sample?.ramUsedBytes ?: "Нет данных"} / ${value.sample?.ramTotalBytes ?: "Нет данных"} байт")
    val disks = value.sample?.disks
    Text("Диски")
    if (disks == null) Text("Нет измерений дисков") else if (disks.isEmpty()) Text("Дисков в снимке нет")
    disks?.forEach { Text("${it.label ?: it.id} (${it.id}) · свободно ${it.freePercent ?: "Нет данных"} % · ${it.freeBytes ?: "Нет данных"} / ${it.totalBytes ?: "Нет данных"} байт") }
    Text("Сеть")
    val networks = value.sample?.networks
    if (networks == null) Text("Нет измерений сети") else if (networks.isEmpty()) Text("Интерфейсов в снимке нет")
    networks?.forEach { Text("${it.label ?: it.id} (${it.id}) · приём ${it.rx ?: "Нет данных"} байт/с · передача ${it.tx ?: "Нет данных"} байт/с") }
    Text("Выбранные службы")
    if (value.services.isEmpty()) Text("Выбранных служб нет")
    val states = mapOf("RUNNING" to "Работает", "STOPPED" to "Остановлена", "UNKNOWN" to "Неизвестно", "START_PENDING" to "Запускается", "STOP_PENDING" to "Останавливается", "PAUSED" to "Приостановлена", "PAUSE_PENDING" to "Приостанавливается", "CONTINUE_PENDING" to "Возобновляется")
    value.services.forEach { Text("${it.displayName ?: it.name} (${it.name}) · ${states[it.state]} · ${it.measuredAt ?: "Нет измерения"} · ${when (freshness(it.measuredAt, now)) { ru.nodewatch.model.Freshness.CURRENT -> "Актуально"; ru.nodewatch.model.Freshness.STALE -> "Устарело"; else -> "Нет подтверждённых данных" }}") }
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
        ServerExportButton(api, "metrics", query.queryString(), onExpired)
        OutlinedTextField(from, { from = it }, label = { Text("Начало UTC (включительно)") })
        OutlinedTextField(to, { to = it }, label = { Text("Конец UTC (исключительно)") })
        Button(onClick = { try { query = EventQuery(Instant.parse(from), Instant.parse(to), size = 200); refresh++ } catch (_: Exception) { error = "Проверьте период UTC." } }) { Text("Загрузить / повторить") }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(error)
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
                Text("Шкала 0–$upper ${if (metric in listOf("rx", "tx")) "КиБ/с" else "%"}")
                Canvas(Modifier.fillMaxWidth().height(220.dp).background(Color.White)) {
                    val start = samples.first().at.toEpochMilli(); val span = (samples.last().at.toEpochMilli() - start).coerceAtLeast(1)
                    fun point(s: LiveSample) = Offset((s.at.toEpochMilli()-start).toFloat()/span*size.width, size.height*(1-(number(s)!!/upper).toFloat()))
                    samples.zipWithNext().forEach { (a,b) -> if (number(a)!=null && number(b)!=null && b.at > a.at && java.time.Duration.between(a.at,b.at) <= java.time.Duration.ofSeconds(10)) drawLine(Color(0xFF176B63), point(a), point(b), 2.dp.toPx()) }
                    samples.filter { number(it)!=null }.forEach { drawCircle(Color(0xFF176B63), 2.dp.toPx(), point(it)) }
                }
                Text("${samples.first().at} — ${samples.last().at} · UTC; пропуски не соединяются")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ query = query.copy(page = query.page - 1) }, enabled = query.page > 0) { Text("Назад") }
                OutlinedButton({ query = query.copy(page = query.page + 1) }, enabled = (result.page.toLong()+1)*result.size < result.total) { Text("Далее") }
            }
        }
    }
}
