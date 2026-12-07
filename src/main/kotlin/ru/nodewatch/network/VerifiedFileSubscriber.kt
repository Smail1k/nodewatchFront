package ru.nodewatch.network

import java.net.http.HttpResponse
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.Flow

// Запись последовательных блоков без накопления файла в памяти. Метаданные относятся ко всем байтам, включая BOM.
class VerifiedFileSubscriber(val target: Path, private val length: Long, private val sha256: String) : HttpResponse.BodySubscriber<Path>, AutoCloseable {
    init { require(length >= 0 && sha256.matches(Regex("[0-9a-f]{64}"))) }
    private val result = CompletableFuture<Path>()
    private val output = Files.newOutputStream(target)
    private val digest = MessageDigest.getInstance("SHA-256")
    private var received = 0L
    private var subscription: Flow.Subscription? = null
    override fun getBody(): CompletionStage<Path> = result
    @Synchronized override fun onSubscribe(value: Flow.Subscription) {
        if (subscription != null || result.isDone) { value.cancel(); return }
        subscription = value
        result.whenComplete { _, _ -> if(result.isCancelled) close() }
        value.request(1)
    }
    @Synchronized override fun onNext(items: List<ByteBuffer>) {
        if (result.isDone) return
        try {
            for(buffer in items) {
                require(buffer.remaining().toLong() <= length-received)
                val bytes = ByteArray(minOf(buffer.remaining(), 8192))
                while(buffer.hasRemaining()) {
                    val size = minOf(buffer.remaining(), bytes.size)
                    buffer.get(bytes,0,size); output.write(bytes,0,size); digest.update(bytes,0,size); received += size
                }
            }
            subscription?.request(1)
        } catch(error: Exception) { onError(error) }
    }
    @Synchronized override fun onError(error: Throwable) { subscription?.cancel(); output.close(); result.completeExceptionally(error) }
    @Synchronized override fun onComplete() {
        if (result.isDone) return
        try {
            output.close()
            require(received == length && digest.digest().joinToString("") { "%02x".format(it) } == sha256)
            result.complete(target)
        } catch(error: Exception) { onError(error) }
    }
    @Synchronized override fun close() { subscription?.cancel(); output.close(); result.cancel(true) }
}

// Неполная загрузка никогда не заменяет выбранный администратором файл.
fun atomicDownload(target: Path, transfer: (Path) -> Unit) {
    val destination = target.toAbsolutePath()
    val temp = Files.createTempFile(destination.parent, ".nodewatch-", ".part")
    try {
        transfer(temp)
        if(Thread.currentThread().isInterrupted) throw InterruptedException()
        Files.move(temp,destination,java.nio.file.StandardCopyOption.ATOMIC_MOVE,java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    } finally { Files.deleteIfExists(temp) }
}
