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
fun LiveAlerts(api: NodeWatchApi, onExpired: () -> Unit) {
    val now = remember { Instant.now() }
    var from by remember { mutableStateOf(now.minusSeconds(86400).toString()) }
    var to by remember { mutableStateOf(now.toString()) }
    var state by remember { mutableStateOf("") }; var severity by remember { mutableStateOf("") }
    var ruleId by remember { mutableStateOf("") }
    var query by remember { mutableStateOf(AlertQuery(now.minusSeconds(86400), now)) }
    var revision by remember { mutableStateOf(0) }
    var page by remember { mutableStateOf<LiveAlertPage?>(null) }
    var error by remember { mutableStateOf("") }; var loading by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<UUID?>(null) }
    var detail by remember { mutableStateOf<LiveAlert?>(null) }; var detailError by remember { mutableStateOf("") }
    val format = remember { DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss z").withZone(ZoneId.systemDefault()) }
    LaunchedEffect(api, query, revision) {
        page = null; selected = null
        while (isActive) {
            loading = true
            try {
                val result = runInterruptible(Dispatchers.IO) { api.alerts(query) }; ensureActive()
                require(result.page == query.page && result.size == query.size)
                page = result; error = ""
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: SessionExpired) { onExpired(); return@LaunchedEffect }
            catch (_: Exception) { error = "Не удалось обновить оповещения. Показанная выборка может устареть." }
            finally { loading = false }
            delay(5000)
        }
    }
    LaunchedEffect(api, selected) {
        detail = null; detailError = ""
        selected?.let { id ->
            try {
                val result = runInterruptible(Dispatchers.IO) { api.alert(id) }; ensureActive()
                require(result.id == id); detail = result
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: SessionExpired) { onExpired() }
            catch (failure: ApiFailure) { detailError = if (failure.status == 404) "Оповещение больше недоступно." else "Не удалось загрузить детали." }
            catch (_: Exception) { detailError = "Не удалось загрузить детали." }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ServerExportButton(api, "alerts", query.queryString(), onExpired)
        Text("Период создания: начало включено, конец исключён. Обновляется фиксированная выборка; для новых записей измените конец периода.")
        OutlinedTextField(from, { from = it }, label = { Text("Начало UTC") })
        OutlinedTextField(to, { to = it }, label = { Text("Конец UTC") })
        EventChoice(state, alertStates, "Все состояния") { state = it }
        EventChoice(severity, alertSeverities, "Любая важность") { severity = it }
        OutlinedTextField(ruleId, { ruleId = it }, label = { Text("Идентификатор правила (необязательно)") })
        Button(onClick = {
            try {
                query = AlertQuery(Instant.parse(from), Instant.parse(to), state, severity, ruleId.takeIf { it.isNotBlank() }?.let(UUID::fromString)); revision++
            } catch (_: Exception) { error = "Проверьте период UTC и идентификатор правила." }
        }) { Text("Применить / повторить") }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(error)
        page?.let { result ->
            Text("Всего: ${result.total} · страница ${result.page + 1} · получено ${format.format(result.serverTime)}")
            if (result.items.isEmpty()) Text("Оповещений по заданным фильтрам нет")
            result.items.forEach { alert -> OutlinedButton(onClick = { selected = alert.id }, modifier = Modifier.fillMaxWidth()) {
                Text("${format.format(alert.raisedAt)} · ${alertSeverities[alert.severity]} · ${alertStates[alert.state]}\n${alert.reason}")
            } }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { query = query.copy(page = query.page - 1) }, enabled = query.page > 0) { Text("Назад") }
                OutlinedButton(onClick = { query = query.copy(page = query.page + 1) }, enabled = (result.page.toLong() + 1) * result.size < result.total) { Text("Далее") }
            }
        }
    }
    if (selected != null) AlertDialog(onDismissRequest = { selected = null }, title = { Text("Детали оповещения") }, confirmButton = { TextButton({ selected = null }) { Text("Закрыть") } }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (detail == null) Text(detailError.ifEmpty { "Загрузка…" })
            detail?.let { alert ->
                Text(alert.reason); Text("${alertSeverities[alert.severity]} · ${alertStates[alert.state]}")
                Text("Создано: ${format.format(alert.raisedAt)}")
                Text("Восстановление: ${if (alert.kind == "EVENT") "Не применяется к факту события" else alert.recoveredAt?.let(format::format) ?: "Не отмечено"}")
                Text("Объект: ${alert.objectId ?: "Неизвестно"}")
                Text("Правило: ${alert.ruleId}")
                if (alert.kind == "EVENT") Text("Это факт события; просмотр не отменяет произошедшее.")
                alert.sourceEventId?.let { Text("Исходное событие: $it") }
                Text("Детали загружены на момент открытия. Чтобы получить новое состояние, откройте оповещение снова.")
            }
        }
    })
}
