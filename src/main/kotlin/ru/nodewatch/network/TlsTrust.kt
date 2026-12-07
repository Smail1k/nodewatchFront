package ru.nodewatch.network

import java.nio.file.Files
import java.nio.file.Path

// Настраиваем доверие до создания HttpClient, не меняя глобальный cacerts установленной Java.
fun configureTlsTrust(environment: Map<String, String> = System.getenv()) {
    val path = environment["NODEWATCH_CLIENT_TRUSTSTORE"] ?: return
    val password = requireNotNull(environment["NODEWATCH_CLIENT_TRUSTSTORE_PASSWORD"]) {
        "Не задан пароль хранилища доверия клиента"
    }
    require(Files.isRegularFile(Path.of(path)) && Files.isReadable(Path.of(path))) {
        "Хранилище доверия клиента недоступно"
    }
    System.setProperty("javax.net.ssl.trustStore", Path.of(path).toAbsolutePath().toString())
    System.setProperty("javax.net.ssl.trustStoreType", "PKCS12")
    System.setProperty("javax.net.ssl.trustStorePassword", password)
}
