package ru.nodewatch.data

import ru.nodewatch.model.*
import java.time.Instant

// Локальные модели представления; сетевые DTO будут определены отдельно. Подключение и вход не имитируются.
interface MonitoringRepository {
    fun samples(now: Instant): List<Sample>
    fun events(now: Instant): List<Event>
    fun alerts(now: Instant): List<Alert>
}
class DemoRepository : MonitoringRepository {
    override fun samples(now: Instant) = (0..120).map { i ->
        Sample(now.minusSeconds((120L-i)*5), if (i in 45..51) null else 35.0 + 22 * kotlin.math.sin(i / 9.0), 62.0, 8.4, 235000.0)
    }
    override fun events(now: Instant) = (0..124).map { i ->
        Event(i, now.minusSeconds(i * 21L), if (i % 3 == 0) "Входы" else "Файлы", if (i % 7 == 0) null else "DEMO\\operator", if (i % 3 == 0) "Попытка входа" else "Изменение файла", if (i % 3 == 0) "DEMO-SERVER" else "C:\\Shared\\Отдел аналитики\\Отчёт за ноябрь.xlsx", if (i % 3 == 0) "Неудача" else "Неизвестно", "Искусственное событие №$i. Реальный аудит не подключён.")
    }
    override fun alerts(now: Instant) = listOf(
        Alert("disk-demo", now.minusSeconds(300), "Свободное место C: ниже 10% (8,4%)", "Высокая", "Активно"),
        Alert("cpu-demo", now.minusSeconds(1200), "CPU был выше 90% в течение минуты", "Средняя", "Восстановлено"),
        Alert("device-demo", now.minusSeconds(1800), "Подключение устройства — тестовый пример", "Информация", "Событие")
    )
}
