package ru.nodewatch.state

import androidx.compose.runtime.*
import ru.nodewatch.data.DemoRepository
import ru.nodewatch.model.*
import java.time.Instant

class ClientState {
    var demo by mutableStateOf(false)
    var screen by mutableStateOf(0)
    var scenario by mutableStateOf(Scenario.NORMAL)
    var now by mutableStateOf(Instant.now())
    // Время тестового снимка фиксировано: перерисовка не создаёт новое измерение.
    var anchor by mutableStateOf(Instant.now())
    var address by mutableStateOf("")
    var message by mutableStateOf("")
    private val repository = DemoRepository()
    fun enterDemo() { anchor = Instant.now(); now = anchor; demo = true }
    fun refreshDemo() { anchor = Instant.now(); now = anchor }
    val samples get() = if (scenario == Scenario.EMPTY) emptyList() else repository.samples(if (scenario == Scenario.STALE) anchor.minusSeconds(60) else anchor)
    val events get() = if (scenario == Scenario.EMPTY) emptyList() else repository.events(anchor)
    val alerts get() = if (scenario == Scenario.EMPTY) emptyList() else repository.alerts(anchor)
}
