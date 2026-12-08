package ru.nodewatch.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import ru.nodewatch.network.*
import ru.nodewatch.state.ClientState
import java.time.Duration

@Composable
fun ConnectionScreen(state: ClientState) {
    var api by remember { mutableStateOf<NodeWatchApi?>(null) }
    var login by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    DisposableEffect(api) { val current = api; onDispose { current?.clearSession() } }
    val current = api
    if (current != null) {
        LiveDashboard(current, busy, onExpired = { api = null; message = "Сеанс завершён. Войдите снова." }, onLogout = {
            if (!busy) {
            busy = true
            scope.launch {
                try { runInterruptible(Dispatchers.IO) { current.logout() }; message = "Вы вышли из системы." }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { message = "Локальный сеанс закрыт. Отзыв на сервере не подтверждён." }
                finally { api = null; busy = false }
            }
            }
        })
    } else {
        Column(Modifier.fillMaxSize().padding(40.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("NodeWatch", style = MaterialTheme.typography.headlineLarge)
            Text("Вход администратора", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(state.address, { state.address = it }, enabled = !busy, label = { Text("Адрес: https://сервер:порт/api/v1") }, modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(), singleLine = true)
            OutlinedTextField(login, { login = it }, enabled = !busy, label = { Text("Логин") }, singleLine = true)
            OutlinedTextField(password, { password = it }, enabled = !busy, label = { Text("Пароль") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
            Button(enabled = !busy && login.isNotBlank() && password.isNotEmpty(), onClick = {
                val candidate = try { NodeWatchApi(state.address) } catch (_: Exception) { message = "Укажите HTTPS-адрес сервера с путём /api/v1."; null }
                if (candidate != null) {
                    busy = true; message = ""
                    val enteredPassword = password
                    password = ""
                    scope.launch {
                        try {
                            runInterruptible(Dispatchers.IO) { candidate.login(login, enteredPassword) }
                            api = candidate
                        } catch (cancelled: CancellationException) { candidate.clearSession(); throw cancelled }
                        catch (_: SessionExpired) { message = "Вход не выполнен. Проверьте логин и пароль." }
                        catch (_: Exception) { message = "Не удалось выполнить вход. Проверьте адрес, соединение и сертификат сервера." }
                        finally { busy = false }
                    }
                }
            }) { Text(if (busy) "Вход…" else "Войти") }
            Text(message)
            HorizontalDivider()
            Text("Тестовый режим показывает искусственные данные и не подключается к серверу.")
            OutlinedButton(enabled = !busy, onClick = { password = ""; state.enterDemo() }) { Text("Открыть тестовый режим") }
        }
    }
}

@Composable
private fun LiveDashboard(api: NodeWatchApi, exiting: Boolean, onExpired: () -> Unit, onLogout: () -> Unit) {
    var screen by remember(api) { mutableStateOf(0) }
    var dirty by remember(api) { mutableStateOf(false) }
    var destination by remember(api) { mutableStateOf<Int?>(null) }
    fun navigate(next: Int) { if (dirty) destination = next else if(next < 0) onLogout() else screen = next }
    var overview by remember(api) { mutableStateOf<LiveOverview?>(null) }
    var received by remember(api) { mutableStateOf(0L) }
    var elapsed by remember(api) { mutableStateOf(Duration.ZERO) }
    var error by remember(api) { mutableStateOf("") }
    LaunchedEffect(api, exiting, screen) {
        if (exiting || screen != 0) return@LaunchedEffect
        while (isActive) {
            try {
                val value = runInterruptible(Dispatchers.IO) { api.overview() }
                overview = value; received = System.nanoTime(); elapsed = Duration.ZERO; error = ""
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: SessionExpired) { onExpired(); return@LaunchedEffect }
            catch (_: Exception) { error = "Не удалось обновить обзор. Причина недоступности данных неизвестна." }
            delay(5000)
        }
    }
    LaunchedEffect(api) { while (isActive) { elapsed = if (received == 0L) Duration.ZERO else Duration.ofNanos(System.nanoTime() - received); delay(1000) } }
    if(destination != null) AlertDialog(onDismissRequest = { destination = null }, title = { Text("Оставить несохранённые изменения?") }, text = { Text("Черновик будет потерян при переходе или выходе.") }, confirmButton = { TextButton({ val next = destination!!; destination = null; dirty = false; if(next < 0) onLogout() else screen = next }) { Text("Продолжить") } }, dismissButton = { TextButton({ destination = null }) { Text("Остаться") } })
    Row(Modifier.fillMaxSize()) {
        Surface(Modifier.width(214.dp).fillMaxHeight()) {
            Column(Modifier.padding(12.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("NodeWatch", Modifier.padding(10.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                dashboardScreens.forEachIndexed { index, title ->
                    val select = { navigate(index) }
                    if (index == screen) {
                        Button(select, modifier = Modifier.fillMaxWidth()) { Text(title) }
                    } else {
                        TextButton(select, enabled = !exiting, modifier = Modifier.fillMaxWidth()) { Text(title) }
                    }
                }
                HorizontalDivider()
                Text(overview?.hostname ?: "Сервер подключён", Modifier.padding(horizontal = 10.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                TextButton(onClick = { navigate(-1) }, enabled = !exiting) { Text("Выйти") }
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(dashboardScreens[screen], style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            key(screen) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (screen == 0) {
                        if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
                        val value = overview
                        if (value != null) LiveOverviewContent(value, elapsed)
                        else if (error.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
                    } else if (!exiting) {
                        when (screen) {
                            1 -> LiveHistory(api, onExpired)
                            2 -> LiveEvents(api, onExpired)
                            3 -> LiveAlerts(api, onExpired)
                            4 -> LiveSettingsScreen(api, onExpired) { dirty = it }
                        }
                    }
                }
            }
        }
    }
}
