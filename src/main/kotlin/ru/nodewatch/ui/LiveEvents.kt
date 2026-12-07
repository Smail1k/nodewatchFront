package ru.nodewatch.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import ru.nodewatch.network.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

@Composable
internal fun EventChoice(value: String, options: Map<String, String>, all: String, onChange: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton({ expanded = true }) { Text(options[value] ?: all) }
        DropdownMenu(expanded, { expanded = false }) {
            DropdownMenuItem(text = { Text(all) }, onClick = { onChange(""); expanded = false })
            options.forEach { (key, label) -> DropdownMenuItem(text = { Text(label) }, onClick = { onChange(key); expanded = false }) }
        }
    }
}

@Composable
fun LiveEvents(api: NodeWatchApi, onExpired: () -> Unit) {
    val initialTo = remember { Instant.now() }
    var from by remember { mutableStateOf(initialTo.minusSeconds(3600).toString()) }
    var to by remember { mutableStateOf(initialTo.toString()) }
    var actor by remember { mutableStateOf("") }; var target by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("") }; var outcome by remember { mutableStateOf("") }
    var query by remember { mutableStateOf(EventQuery(initialTo.minusSeconds(3600), initialTo)) }
    var revision by remember { mutableStateOf(0) }
    var page by remember { mutableStateOf<LiveEventPage?>(null) }
    var error by remember { mutableStateOf("") }; var loading by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<UUID?>(null) }
    var detail by remember { mutableStateOf<LiveEvent?>(null) }; var detailError by remember { mutableStateOf("") }
    val format = remember { DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss z").withZone(ZoneId.systemDefault()) }
    LaunchedEffect(api, query, revision) {
        page = null; error = ""; loading = true; selected = null
        try {
            val result = runInterruptible(Dispatchers.IO) { api.events(query) }
            ensureActive()
            require(result.page == query.page && result.size == query.size)
            page = result
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: SessionExpired) { onExpired() }
        catch (_: Exception) { error = "Не удалось загрузить журнал. Повторите запрос." }
        finally { loading = false }
    }
    LaunchedEffect(api, selected) {
        detail = null; detailError = ""
        selected?.let { id ->
            try {
                val result = runInterruptible(Dispatchers.IO) { api.event(id) }; ensureActive()
                require(result.id == id); detail = result
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: SessionExpired) { onExpired() }
            catch (failure: ApiFailure) { detailError = if (failure.status == 404) "Событие больше недоступно." else "Не удалось загрузить детали." }
            catch (_: Exception) { detailError = "Не удалось загрузить детали." }
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ServerExportButton(api, "events", query.queryString(), onExpired)
        Text("Период UTC: начало включено, конец исключён")
        OutlinedTextField(from, { from = it }, label = { Text("Начало, например 2026-12-04T10:00:00Z") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(to, { to = it }, label = { Text("Конец UTC") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(actor, { actor = it }, label = { Text("Пользователь содержит") })
        OutlinedTextField(target, { target = it }, label = { Text("Объект содержит") })
        EventChoice(category, eventCategories, "Все категории") { category = it }
        EventChoice(outcome, eventOutcomes, "Любой результат") { outcome = it }
        Button(onClick = {
            try { query = EventQuery(Instant.parse(from), Instant.parse(to), category, actor, target, outcome); revision++ }
            catch (_: Exception) { error = "Проверьте даты UTC и порядок начала и конца периода." }
        }) { Text("Применить / повторить") }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(error)
        page?.let { result ->
            Text("Всего: ${result.total} · страница ${result.page + 1}")
            if (result.items.isEmpty()) Text("Событий по заданным фильтрам нет")
            result.items.forEach { event ->
                OutlinedButton(onClick = { selected = event.id }, modifier = Modifier.fillMaxWidth()) {
                    Text("${format.format(event.at)} · ${eventCategories[event.category]}\n${event.actor ?: "Пользователь неизвестен"} · ${event.action}\n${event.target ?: "Объект неизвестен"} · ${eventOutcomes[event.outcome]}")
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { query = query.copy(page = query.page - 1) }, enabled = query.page > 0) { Text("Назад") }
                OutlinedButton(onClick = { query = query.copy(page = query.page + 1) }, enabled = (result.page.toLong() + 1) * result.size < result.total) { Text("Далее") }
            }
        }
    }
    if (selected != null) AlertDialog(onDismissRequest = { selected = null }, title = { Text("Детали события") }, confirmButton = { TextButton({ selected = null }) { Text("Закрыть") } }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (detail == null) Text(detailError.ifEmpty { "Загрузка…" })
            detail?.let { event ->
                Text(format.format(event.at)); Text(event.action)
                Text("Сервер: ${event.hostname ?: "Неизвестно"}")
                Text("Пользователь: ${event.actor ?: "Неизвестно"}")
                Text("Объект: ${event.target ?: "Неизвестно"}")
                Text("Результат: ${eventOutcomes[event.outcome]}")
                Text("Источник: ${event.provider} · ${event.channel ?: "Неизвестно"}")
                event.details.forEach { (key, value) -> Text("$key: ${value ?: "Неизвестно"}") }
            }
        }
    })
}
