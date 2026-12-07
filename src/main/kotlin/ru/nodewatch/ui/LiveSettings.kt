package ru.nodewatch.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import ru.nodewatch.network.*
import java.util.UUID

private fun lines(text: String) = text.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
@Composable
fun LiveSettingsScreen(api: NodeWatchApi, onExpired: () -> Unit, onDirty: (Boolean) -> Unit) {
    var saved by remember { mutableStateOf<LiveSettings?>(null) }; var draft by remember { mutableStateOf<LiveSettings?>(null) }
    var busy by remember { mutableStateOf(false) }; var message by remember { mutableStateOf("") }
    var reload by remember { mutableStateOf(0) }; var confirmReload by remember { mutableStateOf(false) }
    var conflict by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    SideEffect { onDirty(draft != saved) }
    LaunchedEffect(api, reload) {
        busy = true
        try { val value = runInterruptible(Dispatchers.IO) { api.settings() }; ensureActive(); saved = value; draft = value; conflict = false; message = "" }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: SessionExpired) { onExpired() }
        catch (_: Exception) { message = "Не удалось прочитать настройки. Черновик сохранён." }
        finally { busy = false }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(if (draft != saved) "Есть несохранённые изменения" else "Изменений нет")
        Text("Отключение или удаление правила не означает восстановление: прежнее активное оповещение сохраняется. Повторное включение требует нового достоверного наблюдения.")
        Text(message)
        OutlinedButton(enabled = !busy, onClick = { if (draft != saved) confirmReload = true else reload++ }) { Text("Перечитать с сервера") }
        key(saved?.revision, reload) { draft?.let { value ->
            Text("Версия ${value.revision} · сбор 5/10 с · хранение 30/90/90 дней")
            ListSetting("Системные имена служб, по одному в строке", value.services, busy) { draft = value.copy(services = it) }
            ListSetting("Файлы, по одному в строке", value.files, busy) { draft = value.copy(files = it) }
            ListSetting("Ключи реестра, по одному в строке", value.registryKeys, busy) { draft = value.copy(registryKeys = it) }
            value.rules.forEach { rule -> key(rule.id) {
                Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(ruleKinds[rule.kind].orEmpty())
                    fun update(next: LiveRule) { draft = value.copy(rules = value.rules.map { if(it.id == next.id) next else it }) }
                    Row { Checkbox(rule.enabled, onCheckedChange = if (busy) null else { enabled -> update(rule.copy(enabled = enabled)) }); Text("Включено") }
                    if (rule.objectIds.isEmpty() && rule.kind in listOf("DISK_LOW","SERVICE_STOPPED","FILE_CHANGED","REGISTRY_CHANGED")) Text("Требует выбора объектов перед включением")
                    EventChoice(rule.severity, alertSeverities, "Важность") { if (!busy && it.isNotEmpty()) update(rule.copy(severity = it)) }
                    if (rule.kind in listOf("DISK_LOW","SERVICE_STOPPED","FILE_CHANGED","REGISTRY_CHANGED")) ListSetting("Идентификаторы объектов, по одному в строке", rule.objectIds, busy) { update(rule.copy(objectIds = it)) }
                    if (rule.kind in listOf("CPU_HIGH","RAM_HIGH","DISK_LOW")) NumberSetting("Порог, %", rule.threshold?.toString().orEmpty(), busy) { update(rule.copy(threshold = it.toDoubleOrNull())) }
                    if (rule.kind in listOf("CPU_HIGH","RAM_HIGH")) NumberSetting("Длительность, с", rule.durationSeconds?.toString().orEmpty(), busy) { update(rule.copy(durationSeconds = it.toIntOrNull())) }
                    if (rule.kind == "FAILED_LOGINS") {
                        NumberSetting("Окно, с", rule.windowSeconds?.toString().orEmpty(), busy) { update(rule.copy(windowSeconds = it.toIntOrNull())) }
                        NumberSetting("Число входов", rule.count?.toString().orEmpty(), busy) { update(rule.copy(count = it.toIntOrNull())) }
                    }
                    TextButton(enabled = !busy, onClick = { draft = value.copy(rules = value.rules.filter { it.id != rule.id }) }) { Text("Удалить правило из черновика") }
                } }
            } }
            EventChoice("", ruleKinds, "Добавить правило") { kind -> if (!busy && kind.isNotEmpty()) {
                val rule = LiveRule(UUID.randomUUID(), kind, false, "WARNING", emptyList(), if(kind in listOf("CPU_HIGH","RAM_HIGH")) 90.0 else if(kind == "DISK_LOW") 10.0 else null, if(kind in listOf("CPU_HIGH","RAM_HIGH")) 60 else null, if(kind == "FAILED_LOGINS") 300 else null, if(kind == "FAILED_LOGINS") 5 else null)
                draft = value.copy(rules = value.rules + rule)
            } }
            Button(enabled = !busy && !conflict && draft != saved, onClick = {
                try { validateSettings(value) } catch (_: Exception) { message = "Проверьте параметры, выбранные объекты и отсутствие повторов."; return@Button }
                busy = true
                scope.launch {
                    try { val result = runInterruptible(Dispatchers.IO) { api.saveSettings(value) }; ensureActive(); saved = result; draft = result; message = "Настройки сохранены." }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: SessionExpired) { onExpired() }
                    catch (error: ApiFailure) { conflict = error.status == 409; message = if(conflict) "Настройки изменились на сервере. Черновик сохранён. Перечитайте актуальные данные перед повторным сохранением." else "Сохранение не подтверждено. Черновик сохранён; перечитайте сервер перед повтором." }
                    catch (_: Exception) { conflict = true; message = "Результат сохранения неизвестен. Черновик сохранён; перечитайте сервер." }
                    finally { busy = false }
                }
            }) { Text("Сохранить") }
        } }
    }
    if (confirmReload) AlertDialog(onDismissRequest = { confirmReload = false }, title = { Text("Заменить черновик?") }, text = { Text("Несохранённые изменения будут заменены актуальными настройками сервера.") }, confirmButton = { TextButton({ confirmReload = false; reload++ }) { Text("Перечитать") } }, dismissButton = { TextButton({ confirmReload = false }) { Text("Оставить черновик") } })
}

@Composable
private fun NumberSetting(label: String, value: String, disabled: Boolean, onChange: (String) -> Unit) {
    var text by remember { mutableStateOf(value) }
    OutlinedTextField(text, { text = it; onChange(it) }, enabled = !disabled, label = { Text(label) })
}

@Composable
private fun ListSetting(label: String, values: List<String>, disabled: Boolean, onChange: (List<String>) -> Unit) {
    var text by remember { mutableStateOf(values.joinToString("\n")) }
    OutlinedTextField(text, { text = it; onChange(lines(it)) }, enabled = !disabled, label = { Text(label) })
}
