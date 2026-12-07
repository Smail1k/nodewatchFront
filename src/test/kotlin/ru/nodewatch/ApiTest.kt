package ru.nodewatch

import com.fasterxml.jackson.databind.ObjectMapper
import org.junit.jupiter.api.Test
import kotlin.test.*
import ru.nodewatch.network.*

class ApiTest {
    @Test fun restrictsCredentialsToHttpsApiAddress() {
        assertEquals("https://example.test/api/v1/", NodeWatchApi.validateAddress("https://example.test/api/v1").toString())
        listOf("http://example.test/api/v1", "https://user:secret@example.test/api/v1", "https://example.test/api/v1?x=1", "https://example.test/").forEach {
            assertFails { NodeWatchApi.validateAddress(it) }
        }
    }
    @Test fun unknownMeasurementsRemainUnknown() {
        val root = ObjectMapper().readTree("""{"serverTime":"2026-11-29T12:00:00Z","hostname":null,"metrics":{"sample":null},"services":[],"activeAlertCount":0}""")
        val overview = parseOverview(root)
        assertNull(overview.cpu); assertNull(overview.ram); assertNull(overview.measuredAt)
        assertNull(overview.hostname)
    }
    @Test fun rejectsMalformedMeasurements() {
        val mapper = ObjectMapper()
        assertFails { parseOverview(mapper.readTree("{}")) }
        assertFails { parseOverview(mapper.readTree("""{"serverTime":"2026-11-29T12:00:00Z","hostname":null,"metrics":{"sample":{"measuredAt":"2026-11-29T12:00:00Z","cpuPercent":101,"ramPercent":null}},"activeAlertCount":0}""")) }
    }
    @Test fun boundedBodyCancelsBeforeCopyingOversizedChunk() {
        var cancelled = false
        var requests = 0L
        val subscriber = BoundedJsonSubscriber(4)
        subscriber.onSubscribe(object : java.util.concurrent.Flow.Subscription {
            override fun request(n: Long) { requests += n }
            override fun cancel() { cancelled = true }
        })
        subscriber.onNext(listOf(java.nio.ByteBuffer.wrap(byteArrayOf(1, 2))))
        val oversized = java.nio.ByteBuffer.wrap(byteArrayOf(3, 4, 5))
        subscriber.onNext(listOf(oversized))
        assertTrue(cancelled)
        assertEquals(0, oversized.position())
        assertEquals(2L, requests)
        assertTrue(subscriber.body.toCompletableFuture().isCompletedExceptionally)
    }
    @Test fun boundedBodyAcceptsExactLimitAndPropagatesCancellation() {
        val subscriber = BoundedJsonSubscriber(4)
        subscriber.onSubscribe(object : java.util.concurrent.Flow.Subscription {
            override fun request(n: Long) {}
            override fun cancel() {}
        })
        subscriber.onNext(listOf(java.nio.ByteBuffer.wrap(byteArrayOf(1, 2)), java.nio.ByteBuffer.wrap(byteArrayOf(3, 4))))
        subscriber.onComplete()
        assertContentEquals(byteArrayOf(1, 2, 3, 4), subscriber.body.toCompletableFuture().join())
        var cancelled = false
        val other = BoundedJsonSubscriber()
        other.onSubscribe(object : java.util.concurrent.Flow.Subscription {
            override fun request(n: Long) {}
            override fun cancel() { cancelled = true }
        })
        other.body.toCompletableFuture().cancel(true)
        assertTrue(cancelled)
    }
    @Test fun deadlineCancelsPendingResponse() {
        val pending = java.util.concurrent.CompletableFuture<String>()
        assertFailsWith<java.util.concurrent.TimeoutException> {
            awaitResponse(pending, 1, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
        assertTrue(pending.isCancelled)
        val interrupted = java.util.concurrent.CompletableFuture<String>()
        Thread.currentThread().interrupt()
        try {
            assertFailsWith<InterruptedException> { awaitResponse(interrupted, 1, java.util.concurrent.TimeUnit.SECONDS) }
            assertTrue(interrupted.isCancelled)
            assertTrue(Thread.currentThread().isInterrupted)
        } finally { Thread.interrupted() }
    }
    @Test fun eventQueryEncodesLiteralFiltersAndPages() {
        val query = EventQuery(java.time.Instant.EPOCH, java.time.Instant.EPOCH.plusSeconds(60), actor = "a+b &%_", target = "C:\\Общий", page = 2)
        val parameters = query.queryString().split("&").associate {
            val pair = it.split("=", limit = 2)
            pair[0] to java.net.URLDecoder.decode(pair[1], java.nio.charset.StandardCharsets.UTF_8)
        }
        assertEquals("a+b &%_", parameters["actor"])
        assertEquals("C:\\Общий", parameters["object"])
        assertEquals("2", parameters["page"])
        assertEquals(14, eventCategories.size)
        assertFails { query.copy(size = 201) }
        assertFails { query.copy(to = query.from) }
        assertFails { query.copy(category = "Входы") }
    }
    @Test fun eventParsingKeepsUnknownValuesAndEvidence() {
        val root = ObjectMapper().readTree("""{"id":"00000000-0000-0000-0000-000000000001","occurredAt":"2026-12-04T10:00:00Z","receivedAt":"2026-12-04T10:00:01Z","hostname":null,"category":"COMMAND","actor":null,"action":"Запуск","object":null,"outcome":"UNKNOWN","source":{"provider":"Windows","channel":null,"eventId":null,"recordId":null},"details":{"evidence":null}}""")
        val event = parseEvent(root)
        assertNull(event.actor); assertNull(event.hostname); assertNull(event.target)
        assertNull(event.details["evidence"]); assertEquals("UNKNOWN", event.outcome)
        assertEquals("Windows", event.provider)
        val page = ObjectMapper().readTree("""{"serverTime":"2026-12-04T10:00:02Z","items":[],"page":2,"size":50,"totalElements":125}""")
        assertEquals(125L, parseEventPage(page).total)
        assertTrue(parseEventPage(page).items.isEmpty())
    }
    @Test fun alertStatesPreserveRecoveryAndRejectContradictions() {
        fun fixture(state: String, kind: String = "THRESHOLD", recovered: String = "null") = ObjectMapper().readTree("""{"id":"00000000-0000-0000-0000-000000000001","ruleId":"00000000-0000-0000-0000-000000000002","objectId":null,"kind":"$kind","state":"$state","severity":"WARNING","raisedAt":"2026-12-04T10:00:00Z","recoveredAt":$recovered,"reason":"Причина","sourceEventId":null}""")
        assertEquals("ACTIVE", parseAlert(fixture("ACTIVE")).state)
        assertNull(parseAlert(fixture("ACTIVE")).objectId)
        assertEquals("EVENT", parseAlert(fixture("EVENT", "EVENT")).state)
        assertNotNull(parseAlert(fixture("RECOVERED", recovered = "\"2026-12-04T11:00:00Z\"")).recoveredAt)
        assertFails { parseAlert(fixture("RECOVERED")) }
        assertFails { parseAlert(fixture("EVENT")) }
        assertFails { parseAlert(fixture("ACTIVE", "EVENT")) }
        assertFails { parseAlert(fixture("RECOVERED", recovered = "\"2026-12-04T09:00:00Z\"")) }
    }
    @Test fun alertsQueryAndEmptyPageKeepWholeSelectionTotal() {
        val query = AlertQuery(java.time.Instant.EPOCH, java.time.Instant.EPOCH.plusSeconds(60), "RECOVERED", "CRITICAL", page = 2)
        assertTrue(query.queryString().contains("state=RECOVERED"))
        assertTrue(query.queryString().contains("severity=CRITICAL"))
        assertFails { query.copy(state = "Неизвестно") }
        assertFails { query.copy(page = -1) }
        val page = parseAlertPage(ObjectMapper().readTree("""{"serverTime":"2026-12-04T10:00:00Z","items":[],"page":2,"size":50,"totalElements":125}"""))
        assertEquals(125L, page.total); assertEquals(2, page.page); assertTrue(page.items.isEmpty())
    }
    @Test fun fullSampleAndServiceUnknownsRemainDistinct() {
        val root = ObjectMapper().readTree("""{"id":"00000000-0000-0000-0000-000000000001","measuredAt":"2026-12-05T10:00:00Z","cpuPercent":null,"ramPercent":50,"ramUsedBytes":1024,"ramTotalBytes":2048,"disks":[{"id":"volume-guid","label":null,"totalBytes":200,"freeBytes":0,"freePercent":0}],"networkInterfaces":null}""")
        val sample = parseSample(root)
        assertNull(sample.cpu); assertNull(sample.networks)
        assertEquals(0.0, sample.disks!!.single().freePercent)
        assertEquals("volume-guid", sample.disks!!.single().id)
        val overview = ObjectMapper().readTree("""{"serverTime":"2026-12-05T10:00:01Z","hostname":null,"metrics":{"sample":null},"activeAlertCount":0,"services":[{"name":"ServiceA","displayName":null,"measuredAt":null,"state":"UNKNOWN"}]}""")
        assertNull(parseOverview(overview).services.single().measuredAt)
    }
    @Test fun settingsRoundtripValidatesObjectPlaceholdersAndVersion() {
        val mapper = ObjectMapper()
        val value = parseSettings(mapper.readTree("""{"revision":7,"metricIntervalSeconds":5,"serviceIntervalSeconds":10,"metricRetentionDays":30,"eventRetentionDays":90,"alertRetentionDays":90,"services":[],"files":[],"registryKeys":[],"rules":[]}"""))
        val rule = LiveRule(java.util.UUID.randomUUID(), "DISK_LOW", false, "WARNING", emptyList(), 10.0, null,null,null)
        val draft = value.copy(rules = listOf(rule))
        validateSettings(draft)
        assertEquals(draft, parseSettings(mapper.readTree(mapper.writeValueAsString(draft))))
        assertFails { validateSettings(draft.copy(rules = listOf(rule.copy(enabled = true)))) }
        assertFails { validateSettings(draft.copy(rules = listOf(rule,rule))) }
        assertFails { validateSettings(value.copy(metricIntervalSeconds = 1)) }
        assertEquals(7, draft.revision.toInt())
    }
    @Test fun verifiedFileStreamsAndRejectsShortOrCorruptedBody() {
        val dir = java.nio.file.Files.createTempDirectory("nodewatch-verified-")
        try {
            val bytes = "\uFEFFdemo\r\n".toByteArray()
            val hash = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            for(mode in 0..2) {
                val path = dir.resolve("$mode.part")
                val subscriber = VerifiedFileSubscriber(path, bytes.size.toLong(), if(mode == 2) "0".repeat(64) else hash)
                subscriber.onSubscribe(object : java.util.concurrent.Flow.Subscription { override fun request(n: Long) {}; override fun cancel() {} })
                subscriber.onNext(listOf(java.nio.ByteBuffer.wrap(if(mode == 1) bytes.copyOf(bytes.size-1) else bytes)))
                subscriber.onComplete()
                if(mode == 0) {
                    assertEquals(path, subscriber.body.toCompletableFuture().join())
                    assertContentEquals(bytes, java.nio.file.Files.readAllBytes(path))
                } else assertTrue(subscriber.body.toCompletableFuture().isCompletedExceptionally)
                subscriber.close()
            }
        } finally { java.nio.file.Files.list(dir).use { it.forEach(java.nio.file.Files::delete) }; java.nio.file.Files.delete(dir) }
    }
    @Test fun exportUnauthorizedCauseIsNotLostInTransportWrapping() {
        val future = java.util.concurrent.CompletableFuture<String>()
        future.completeExceptionally(java.io.IOException(SessionExpired()))
        assertFailsWith<SessionExpired> { awaitResponse(future,1,java.util.concurrent.TimeUnit.SECONDS) }
    }
    @Test fun failedDownloadPreservesPreviousFileAndRemovesPartial() {
        val dir = java.nio.file.Files.createTempDirectory("nodewatch-atomic-")
        val target = dir.resolve("export.csv")
        try {
            java.nio.file.Files.writeString(target,"previous")
            assertFailsWith<java.io.IOException> { atomicDownload(target) { temp -> java.nio.file.Files.writeString(temp,"partial"); throw java.io.IOException() } }
            assertEquals("previous", java.nio.file.Files.readString(target))
            assertEquals(1L, java.nio.file.Files.list(dir).use { it.count() })
            atomicDownload(target) { temp -> java.nio.file.Files.writeString(temp,"complete") }
            assertEquals("complete",java.nio.file.Files.readString(target))
        } finally { java.nio.file.Files.list(dir).use { it.forEach(java.nio.file.Files::delete) }; java.nio.file.Files.delete(dir) }
    }
    @Test fun verifiedTransferHandlesLargeFileAndExcessBytes() {
        val dir = java.nio.file.Files.createTempDirectory("nodewatch-large-")
        try {
            val bytes = ByteArray(2_000_000) { (it % 256).toByte() }
            val hash = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            val path = dir.resolve("large.part")
            val subscriber = VerifiedFileSubscriber(path,bytes.size.toLong(),hash)
            subscriber.onSubscribe(object : java.util.concurrent.Flow.Subscription { override fun request(n: Long) {}; override fun cancel() {} })
            bytes.asList().chunked(8192).forEach { subscriber.onNext(listOf(java.nio.ByteBuffer.wrap(it.toByteArray()))) }
            subscriber.onComplete()
            assertEquals(path,subscriber.body.toCompletableFuture().join())
            assertEquals(2_000_000L,java.nio.file.Files.size(path)); subscriber.close()
            val excess = VerifiedFileSubscriber(dir.resolve("excess.part"),0,"0".repeat(64))
            excess.onSubscribe(object : java.util.concurrent.Flow.Subscription { override fun request(n: Long) {}; override fun cancel() {} })
            excess.onNext(listOf(java.nio.ByteBuffer.wrap(byteArrayOf(1))))
            assertTrue(excess.body.toCompletableFuture().isCompletedExceptionally); excess.close()
            val cancelled = VerifiedFileSubscriber(dir.resolve("cancel.part"),10,"0".repeat(64))
            cancelled.close(); assertTrue(cancelled.body.toCompletableFuture().isCancelled)
        } finally { java.nio.file.Files.list(dir).use { it.forEach(java.nio.file.Files::delete) }; java.nio.file.Files.delete(dir) }
    }
    @Test fun backendFailedLoginFixtureIsAnEventWithoutRecovery() {
        val input = requireNotNull(javaClass.getResourceAsStream("/api/failed-logins-alert.json"))
        val alert = input.use { parseAlert(ObjectMapper().readTree(it)) }
        assertEquals("EVENT", alert.kind); assertEquals("EVENT", alert.state)
        assertNull(alert.recoveredAt)
        assertTrue(alert.objectId!!.matches(Regex("account:[0-9a-f]{64}")))
        assertNotNull(alert.sourceEventId)
        assertEquals("FAILED_LOGINS: fixture-host\\alice", alert.reason)
    }
    @Test fun disabledFileAndRegistryPlaceholdersRequireObjectsWhenEnabled() {
        val settings = LiveSettings(0,5,10,30,90,90,emptyList(),emptyList(),emptyList(),emptyList())
        for(kind in listOf("FILE_CHANGED","REGISTRY_CHANGED")) {
            val rule = LiveRule(java.util.UUID.randomUUID(),kind,false,"WARNING",emptyList(),null,null,null,null)
            validateSettings(settings.copy(rules = listOf(rule)))
            assertFails { validateSettings(settings.copy(rules = listOf(rule.copy(enabled = true)))) }
            val selected = if(kind == "FILE_CHANGED") settings.copy(files = listOf("C:\\Shared\\test.txt")) else settings.copy(registryKeys = listOf("HKLM\\Software\\Test"))
            val objects = if(kind == "FILE_CHANGED") selected.files else selected.registryKeys
            validateSettings(selected.copy(rules = listOf(rule.copy(enabled = true, objectIds = objects))))
            assertFails { validateSettings(settings.copy(rules = listOf(rule.copy(enabled = true, objectIds = objects)))) }
        }
    }
}
