package ru.nodewatch.ui

import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import ru.nodewatch.data.*
import java.awt.FileDialog
import java.awt.Frame
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.JOptionPane

@Composable
fun DemoExportButton(dataset: String, csv: DemoCsv) {
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    OutlinedButton(enabled = !busy, onClick = {
        val dialog = FileDialog(null as Frame?, "Сохранить тестовые данные CSV", FileDialog.SAVE)
        val target: Path? = try {
            dialog.file = "nodewatch-demo-$dataset.csv"
            dialog.isVisible = true
            dialog.file?.let { Path.of(dialog.directory, it) }
        } finally { dialog.dispose() }
        if (target != null && (!Files.exists(target) || JOptionPane.showConfirmDialog(
                null, "Заменить существующий файл?", "Сохранение CSV", JOptionPane.YES_NO_OPTION
            ) == JOptionPane.YES_OPTION)) {
            busy = true
            scope.launch {
                try {
                    val count = withContext(Dispatchers.IO) {
                        val context = currentCoroutineContext()
                        saveDemoCsv(target, csv) { context.ensureActive() }
                    }
                    message = if (count == 0L) "Записей нет. Сохранён CSV с заголовками." else "Сохранено строк: $count. Это тестовые данные."
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    message = "Не удалось сохранить CSV. Проверьте папку, права записи и свободное место."
                } finally { busy = false }
            }
        }
    }) { Text(if (busy) "Сохранение…" else "Экспорт тестовых данных CSV") }
    message?.let { text ->
        AlertDialog(onDismissRequest = { message = null }, title = { Text("Экспорт тестовых данных") },
            text = { Text(text) }, confirmButton = { TextButton({ message = null }) { Text("Закрыть") } })
    }
}
