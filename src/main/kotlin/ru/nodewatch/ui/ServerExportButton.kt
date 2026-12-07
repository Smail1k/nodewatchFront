package ru.nodewatch.ui

import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import ru.nodewatch.network.*
import java.awt.FileDialog
import java.awt.Frame
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.JOptionPane

@Composable
fun ServerExportButton(api: NodeWatchApi, dataset: String, parameters: String, onExpired: () -> Unit) {
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    OutlinedButton(enabled = !busy, onClick = {
        val dialog = FileDialog(null as Frame?, "Сохранить CSV с сервера", FileDialog.SAVE)
        val target: Path? = try {
            dialog.file = "nodewatch-$dataset.csv"
            dialog.isVisible = true
            dialog.file?.let { Path.of(dialog.directory, it) }
        } finally { dialog.dispose() }
        if (target != null && (!Files.exists(target) || JOptionPane.showConfirmDialog(
                null, "Заменить существующий файл?", "Сохранение CSV", JOptionPane.YES_NO_OPTION
            ) == JOptionPane.YES_OPTION)) {
            busy = true
            scope.launch {
                try {
                    runInterruptible(Dispatchers.IO) { api.export(dataset, parameters, target) }
                    message = "CSV сохранён. Размер и SHA-256 проверены. Пустая выборка содержит только заголовки."
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: SessionExpired) {
                    onExpired()
                } catch (_: Exception) {
                    message = "Не удалось сохранить CSV. Проверьте папку, права записи и свободное место."
                } finally { busy = false }
            }
        }
    }) { Text(if (busy) "Сохранение…" else "Экспорт данных CSV") }
    message?.let { text ->
        AlertDialog(onDismissRequest = { message = null }, title = { Text("Экспорт данных") },
            text = { Text(text) }, confirmButton = { TextButton({ message = null }) { Text("Закрыть") } })
    }
}
