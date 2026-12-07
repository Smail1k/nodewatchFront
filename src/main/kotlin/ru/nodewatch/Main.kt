package ru.nodewatch

import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import ru.nodewatch.state.ClientState
import ru.nodewatch.ui.NodeWatch
import ru.nodewatch.network.configureTlsTrust

fun main() {
    configureTlsTrust()
    application {
    Window(onCloseRequest = ::exitApplication, title = "NodeWatch", state = rememberWindowState(width = 1180.dp, height = 780.dp)) {
        NodeWatch(remember { ClientState() })
    }
}
}
