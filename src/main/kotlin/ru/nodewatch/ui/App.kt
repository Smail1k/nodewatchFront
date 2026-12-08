package ru.nodewatch.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import ru.nodewatch.model.*
import ru.nodewatch.data.DemoCsvExport
import ru.nodewatch.state.ClientState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val accent = Color(0xFF176B63)
private val timeFormat = DateTimeFormatter.ofPattern("dd.MM HH:mm:ss z").withZone(ZoneId.systemDefault())
internal fun time(at: Instant) = timeFormat.format(at)
internal val dashboardScreens = listOf("Обзор", "История показателей", "Журнал событий", "Оповещения", "Настройки мониторинга")

@Composable
fun NodeWatch(state: ClientState) {
    MaterialTheme(colorScheme = lightColorScheme(primary = accent, background = Color(0xFFF3F5F7))) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            if (!state.demo) Access(state) else Desktop(state)
        }
    }
}

@Composable
private fun Access(state: ClientState) {
    ConnectionScreen(state)
}

@Composable
private fun Desktop(state: ClientState) {
    LaunchedEffect(state) { while (true) { delay(1000); state.now = Instant.now() } }
    Column {
        Surface(color = Color(0xFFFFE8B5)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("ТЕСТОВЫЙ РЕЖИМ · искусственные данные · сервер не подключён")
                TextButton(onClick = { state.demo = false }) { Text("Выйти") }
            }
        }
        Row(Modifier.weight(1f)) {
            Surface(Modifier.width(218.dp).fillMaxHeight()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("NodeWatch", Modifier.padding(10.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    dashboardScreens.forEachIndexed { i, title ->
                        if (state.screen == i) Button(onClick = { state.screen = i }, modifier = Modifier.fillMaxWidth()) { Text(title) }
                        else TextButton(onClick = { state.screen = i }, modifier = Modifier.fillMaxWidth()) { Text(title) }
                    }
                    Spacer(Modifier.weight(1f))
                    Text("Один сервер\nDEMO-SERVER", Modifier.padding(10.dp))
                }
            }
            Column(Modifier.weight(1f).padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(dashboardScreens[state.screen], style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    var expanded by remember { mutableStateOf(false) }
                    Box {
                        OutlinedButton(onClick = { expanded = true }) { Text(state.scenario.label) }
                        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                            Scenario.entries.forEach { scenario -> DropdownMenuItem(text = { Text(scenario.label) }, onClick = { state.scenario = scenario; expanded = false }) }
                        }
                    }
                    OutlinedButton(onClick = { state.refreshDemo() }) { Text("Обновить тестовый снимок") }
                }
                when {
                    state.scenario == Scenario.LOADING -> { LinearProgressIndicator(Modifier.fillMaxWidth()); Text("Загрузка тестовой выборки…") }
                    state.scenario == Scenario.ERROR -> Text("Не удалось получить данные. Причина недоступности сервера неизвестна. Это тестовый сценарий.", color = MaterialTheme.colorScheme.error)
                    else -> when (state.screen) {
                        0 -> Overview(state)
                        1 -> History(state)
                        2 -> Events(state)
                        3 -> Alerts(state)
                        4 -> Settings(state)
                    }
                }
            }
        }
    }
}

@Composable
private fun Overview(state: ClientState) {
    val sample = state.samples.lastOrNull()
    val label = when (freshness(sample?.at, state.now)) {
        Freshness.CURRENT -> "Тестовый снимок актуален"
        Freshness.STALE -> "Нет актуальных данных: прошло 30 секунд или больше"
        Freshness.MISSING -> "Нет измерений"
    }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(label, color = if (freshness(sample?.at, state.now) == Freshness.CURRENT) accent else MaterialTheme.colorScheme.error)
        sample?.let { Text("Измерение: ${time(it.at)}") }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Metric("CPU", sample?.cpu, "%")
            Metric("RAM", sample?.ram, "%")
            Metric("Свободно C:", sample?.diskFree, "%")
            Metric("Сеть · приём", sample?.receiveBytesPerSecond?.div(1024), "КиБ/с")
        }
        Text("Активные оповещения", style = MaterialTheme.typography.titleMedium)
        val active = state.alerts.filter { it.state == "Активно" }
        if (active.isEmpty()) Text("Активных оповещений в выборке нет")
        active.forEach { alert -> Card(Modifier.fillMaxWidth()) { Text(alert.reason, Modifier.padding(16.dp)) } }
    }
}

@Composable
internal fun Metric(title: String, value: Double?, unit: String, details: String? = null) {
    Card(Modifier.width(175.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title)
            val formatted = value?.let {
                if (unit.isEmpty()) it.toInt().toString()
                else String.format(java.util.Locale.forLanguageTag("ru"), "%.1f %s", it, unit)
            }
            Text(formatted ?: "Нет данных", style = MaterialTheme.typography.titleLarge)
            details?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun History(state: ClientState) {
    var minutes by remember { mutableStateOf(10L) }
    var metric by remember { mutableStateOf(HistoryMetric.CPU) }
    val from = state.anchor.minusSeconds(minutes * 60)
    val to = state.anchor.plusNanos(1)
    val data = state.samples.filter { it.at >= from && it.at < to }
    val upper = metric.upperBound(data)
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(5L, 10L).forEach { n -> FilterChip(minutes == n, onClick = { minutes = n }, label = { Text("$n минут") }) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HistoryMetric.entries.forEach { item -> FilterChip(metric == item, { metric = item }, label = { Text(item.label) }) }
        }
        Text("${metric.label}, ${metric.unit} · время: ${ZoneId.systemDefault()} · пропуски не соединяются")
        if (data.none { metric.value(it) != null }) Text("За выбранный период нет измерений показателя") else {
            Text(String.format(java.util.Locale.forLanguageTag("ru"), "%.1f %s", upper, metric.unit))
            Canvas(Modifier.fillMaxWidth().height(240.dp).background(Color.White).border(1.dp, Color.LightGray)) {
                val start = from.toEpochMilli()
                val span = (to.toEpochMilli() - start).coerceAtLeast(1)
                fun point(sample: Sample) = Offset(
                    (sample.at.toEpochMilli()-start).toFloat()/span*size.width,
                    size.height*(1-(metric.value(sample)!!/upper).toFloat())
                )
                historySegments(data, metric).forEach { (a, b) -> drawLine(accent, point(a), point(b), 2.dp.toPx()) }
                data.filter { metric.value(it) != null }.forEach { drawCircle(accent, 2.dp.toPx(), point(it)) }
            }
            Text("0 ${metric.unit}     ${time(from)} — ${time(to)}")
        }
        DemoExportButton("metrics", DemoCsvExport.metrics(data))
        Text("Тестовые измерения одного диска и одного сетевого интерфейса. CSV содержит все четыре показателя за выбранный период.")
    }
}

@Composable
private fun Events(state: ClientState) {
    var actor by remember { mutableStateOf("") }
    var target by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("") }
    var outcome by remember { mutableStateOf("") }
    var minutes by remember { mutableStateOf(60L) }
    var index by remember(actor, target, category, outcome, minutes, state.scenario) { mutableStateOf(0) }
    var selected by remember { mutableStateOf<Event?>(null) }
    val filter = EventFilter(state.anchor.minusSeconds(minutes * 60), state.anchor.plusNanos(1), category, actor, target, outcome)
    val filtered = state.events.filter(filter::matches)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(actor, { actor = it }, label = { Text("Пользователь") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(target, { target = it }, label = { Text("Объект") }, singleLine = true, modifier = Modifier.weight(1f))
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(minutes == 10L, { minutes = 10 }, label = { Text("10 минут") })
            FilterChip(minutes == 60L, { minutes = 60 }, label = { Text("Час") })
            FilterChip(category == "Входы", { category = if (category.isEmpty()) "Входы" else "" }, label = { Text("Только входы") })
            FilterChip(outcome == "Неудача", { outcome = if (outcome.isEmpty()) "Неудача" else "" }, label = { Text("Только неудачи") })
        }
        DemoExportButton("events", DemoCsvExport.events(filtered))
        Text("Найдено: ${filtered.size} · страница ${index + 1} · по 15 записей")
        if (filtered.isEmpty()) Text("По выбранным фильтрам событий нет")
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(page(filtered, index, 15), key = { it.id }) { event ->
                Surface(Modifier.fillMaxWidth().clickable { selected = event }, color = Color.White) {
                    Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(time(event.at), Modifier.width(175.dp))
                        Text(event.actor ?: "Неизвестно", Modifier.width(140.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Column(Modifier.weight(1f)) { Text(event.action); Text(event.target ?: "Объект неизвестен", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        Text(event.outcome, Modifier.width(95.dp))
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ index-- }, enabled = index > 0) { Text("Назад") }
            OutlinedButton({ index++ }, enabled = (index + 1)*15 < filtered.size) { Text("Далее") }
        }
    }
    selected?.let { event -> AlertDialog(onDismissRequest = { selected = null }, confirmButton = { TextButton({ selected = null }) { Text("Закрыть") } }, title = { Text(event.action) }, text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) { Text(time(event.at)); Text("Пользователь: ${event.actor ?: "Неизвестно"}"); Text("Объект: ${event.target ?: "Неизвестно"}"); Text("Результат: ${event.outcome}"); Text(event.details) } }) }
}

@Composable
private fun Alerts(state: ClientState) {
    var activeOnly by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FilterChip(activeOnly, { activeOnly = !activeOnly }, label = { Text("Только активные") })
        val alerts = state.alerts.filter { !activeOnly || it.state == "Активно" }
        DemoExportButton("alerts", DemoCsvExport.alerts(alerts))
        if (alerts.isEmpty()) Text("Оповещений в выборке нет")
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(alerts, key = { it.id }) { alert -> Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${alert.severity} · ${alert.state}", color = accent)
                    Text(alert.reason, fontWeight = FontWeight.Medium)
                    Text(time(alert.at))
                }
            } }
        }
    }
}

@Composable
private fun Settings(state: ClientState) {
    var cpu by remember { mutableStateOf("90") }
    var services by remember { mutableStateOf("LanmanServer") }
    var files by remember { mutableStateOf("C:\\Shared") }
    val valid = cpu.toDoubleOrNull()?.let { it > 0 && it <= 100 } == true
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Тестовый черновик · настройки не отправляются на сервер и не сохраняются после закрытия")
        OutlinedTextField(state.address, { state.address = it }, label = { Text("Адрес подключения") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(cpu, { cpu = it }, label = { Text("Порог CPU, % · длительность 60 секунд") }, isError = !valid)
        OutlinedTextField(services, { services = it }, label = { Text("Выбранные службы") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(files, { files = it }, label = { Text("Выбранные файлы и каталоги") }, modifier = Modifier.fillMaxWidth())
        Text("Начальные правила: RAM > 90% в течение 60 с; место < 10%; остановка выбранной службы; 5 неудачных входов за 5 минут. Событийные правила и полное редактирование появятся на следующем этапе.")
        Button(onClick = { state.message = "Тестовый черновик проверен. На сервер ничего не отправлено." }, enabled = valid) { Text("Проверить черновик") }
        Text(state.message)
        Text("Сбор метрик: 5 с · проверка служб: 10 с\nХранение: метрики 30 дней, аудит и оповещения 90 дней")
    }
}
