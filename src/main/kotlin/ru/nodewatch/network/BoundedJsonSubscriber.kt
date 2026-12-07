package ru.nodewatch.network

import java.io.ByteArrayOutputStream
import java.net.http.HttpResponse
import java.nio.ByteBuffer
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.Flow

// Лимит в байтах проверяется до копирования очередного блока в память клиента.
class BoundedJsonSubscriber(private val limit: Int = 1_048_576) : HttpResponse.BodySubscriber<ByteArray> {
    private val result = CompletableFuture<ByteArray>()
    private val output = ByteArrayOutputStream()
    private var subscription: Flow.Subscription? = null
    init { require(limit > 0) }
    override fun getBody(): CompletionStage<ByteArray> = result
    override fun onSubscribe(value: Flow.Subscription) {
        if (subscription != null) { value.cancel(); return }
        subscription = value
        result.whenComplete { _, _ -> if (result.isCancelled) value.cancel() }
        if (!result.isDone) value.request(1)
    }
    override fun onNext(items: List<ByteBuffer>) {
        if (result.isDone) return
        val size = items.sumOf { it.remaining().toLong() }
        if (size > limit.toLong() - output.size()) {
            subscription?.cancel()
            output.reset()
            result.completeExceptionally(ApiFailure())
            return
        }
        items.forEach { buffer ->
            val bytes = ByteArray(buffer.remaining())
            buffer.get(bytes)
            output.write(bytes)
        }
        subscription?.request(1)
    }
    override fun onError(error: Throwable) { output.reset(); result.completeExceptionally(error) }
    override fun onComplete() { result.complete(output.toByteArray()); output.reset() }
}
