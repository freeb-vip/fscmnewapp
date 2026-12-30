/*
 * Copyright 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.samples.apps.nowinandroid.fscm.data

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.room.withTransaction
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random

@Serializable
internal data class ContainerAck(
    @SerialName("event_id") val event: String,
    val status: String,
    @SerialName("box_plan_id") val plan: Long = 0,
    @SerialName("location_code") val location: String = "",
    val operator: String = "",
    @SerialName("scanned_at") val at: String = "",
    val message: String = "",
    val unplanned: Boolean = false,
    val resolved: Boolean = false,
)

@Serializable
private data class ContainerAcks(val items: List<ContainerAck> = emptyList())

@Serializable
private data class RepeatReceipt(@SerialName("event_ids") val ids: List<String>)

internal suspend fun ContainerInboundDao.deliverRepeats(
    run: ContainerRun,
    send: suspend (List<ContainerScanRepeat>) -> List<String>,
) {
    while (true) {
        val rows = readyRepeats(run.id)
        if (rows.isEmpty()) return
        val ids = send(rows)
        if (ids.size != rows.size || ids.toSet() != rows.map { it.id }.toSet()) throw IOException("Incomplete repeat receipt")
        acknowledgeRepeats(run.id, ids)
    }
}

@Serializable
private data class RunAck(val token: String = "", val finished: Boolean = false, val settled: Boolean = false)

@Serializable
private data class PhotoOffset(@SerialName("next_offset") val offset: Long = 0, val complete: Boolean = false)

internal fun ContainerEvent.uploadBody() = buildJsonObject {
    put("event_id", id)
    put("seq", seq)
    move?.let { put("move", Json.encodeToJsonElement(it)) }
    put("raw_code", raw)
    put("box_plan_id", plan)
    put("location_code", location)
    put("scanned_at", at)
    put("reason", reason)
    put("source_event_id", source)
    put("photos", Json.encodeToJsonElement(photos))
}

internal fun containerBatch(queue: List<ContainerEvent>, limit: Int): List<ContainerEvent> {
    val result = mutableListOf<ContainerEvent>()
    var bytes = 0
    for (row in queue.take(limit.coerceIn(1, 100))) {
        val size = row.uploadBody().toString().toByteArray().size + 1
        // A move is atomic and may be larger than the normal weak-link budget.
        if (result.isNotEmpty() && (row.moveJson.isNotEmpty() || bytes + size > 64 * 1024)) break
        result.add(row)
        bytes += size
        if (row.moveJson.isNotEmpty()) break
    }
    return result
}

internal fun ContainerEvent.validFinal(status: String): Boolean = status == "review" ||
    if (moveJson.isNotEmpty()) status == "moved" else status == "received" || status == "duplicate"

internal fun Exception.retryInbox(): Boolean = this is IOException ||
    this is FscmApiException && statusCode in setOf(200, 408, 502, 503, 504)

internal class DeliveryWindow {
    var limit = 50
        private set

    fun observe(elapsed: Long, recovered: Boolean) {
        limit = when {
            recovered || elapsed > 3500 -> (limit / 2).coerceAtLeast(10)
            elapsed < 1200 -> (limit + 25).coerceAtMost(100)
            else -> limit
        }
    }
}

// Retrying a dispatched write is restricted to this idempotent protocol.
// Ask the next route which original events were durably saved first.
internal suspend fun deliverContainerBatch(
    rows: List<ContainerEvent>,
    window: DeliveryWindow,
    send: suspend (List<ContainerEvent>, Boolean) -> List<ContainerAck>,
): List<ContainerAck> {
    val started = System.nanoTime()
    var recovered = false
    val result = try {
        send(rows, false)
    } catch (error: Exception) {
        if (!error.retryInbox()) throw error
        recovered = true
        delay(Random.nextLong(200, 600))
        val known = send(rows, true)
        val absent = known.filter { it.status == "missing" }.mapTo(mutableSetOf()) { it.event }
        val missing = rows.filter { it.id in absent }
        if (missing.isEmpty()) {
            known
        } else {
            val smaller = missing.take((window.limit / 2).coerceAtLeast(1))
            known.filterNot { it.event in absent } + send(smaller, false) +
                missing.drop(smaller.size).map { ContainerAck(it.id, "missing") }
        }
    }
    window.observe((System.nanoTime() - started) / 1_000_000L, recovered)
    return result
}

enum class ContainerUploadFailure { SignIn, Permission, Connection, Rejected }

// A failed business response can also arrive over HTTP 200. It may need receipt
// reconciliation, but must not trigger a center connectivity warning.
internal fun Exception.connectionFailure(): Boolean = this is IOException ||
    this is SessionRefreshUnavailableException || this is FscmApiException && statusCode in setOf(408, 502, 503, 504)

internal fun Exception.uploadFailure(): ContainerUploadFailure = when {
    this is SessionExpiredException || this is FscmApiException && statusCode == 401 -> ContainerUploadFailure.SignIn
    this is FscmApiException && statusCode == 403 -> ContainerUploadFailure.Permission
    connectionFailure() -> ContainerUploadFailure.Connection
    else -> ContainerUploadFailure.Rejected
}

@Singleton
class ContainerSyncScheduler @Inject constructor(@ApplicationContext context: Context) {
    private val workManager by lazy { WorkManager.getInstance(context) }
    private val failed = MutableStateFlow<Map<String, ContainerUploadFailure>>(emptyMap())
    internal val failures = failed.asStateFlow()
    internal fun report(id: String, error: Exception?) {
        failed.update { if (error == null) it - id else it + (id to error.uploadFailure()) }
    }

    private val dataLock = Mutex()
    private val photoLock = Mutex()

    // A manual pass bypasses WorkManager retry backoff without cancelling an in-flight upload.
    // Serialize only workers of the same kind, never the capture queue or the other kind.
    internal suspend fun <T> serialized(photos: Boolean, action: suspend () -> T): T =
        (if (photos) photoLock else dataLock).withLock { action() }

    fun review(id: String) {
        val task = OneTimeWorkRequestBuilder<ContainerSyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInputData(workDataOf("review" to id))
            .build()
        workManager.enqueueUniqueWork("inbound-review-$id", ExistingWorkPolicy.KEEP, task)
    }

    fun uploadNow() {
        for (photo in listOf(false, true)) {
            val task = OneTimeWorkRequestBuilder<ContainerSyncWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInputData(workDataOf("photos" to photo, "manual" to true))
                .build()
            workManager.enqueueUniqueWork("inbound-manual-$photo", ExistingWorkPolicy.KEEP, task)
        }
    }

    // Separate from the capture worker: new scans must not wait for a scheduled poll.
    fun poll(second: Boolean) {
        val task = OneTimeWorkRequestBuilder<ContainerSyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(12, TimeUnit.SECONDS)
            .setInputData(workDataOf("second" to !second))
            .build()
        workManager.enqueueUniqueWork("inbound-inbox-poll-" + !second, ExistingWorkPolicy.KEEP, task)
    }

    // Backoff belongs to the durable retry, never to a new scan, login or reconnect.
    // The two workers share the same mutex and always reread the Room queue.
    internal suspend fun retryLater(photo: Boolean) {
        val task = OneTimeWorkRequestBuilder<ContainerSyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(30, TimeUnit.SECONDS)
            .setInputData(workDataOf("photos" to photo))
            .build()
        val op = workManager.enqueueUniqueWork("inbound-container-$photo", ExistingWorkPolicy.KEEP, task)
        kotlinx.coroutines.withContext(Dispatchers.IO) { op.result.get() }
    }

    private val requests = Channel<Unit>(Channel.CONFLATED)
    private val photos = Channel<Unit>(Channel.CONFLATED)

    init {
        for ((isPhoto, queue) in listOf(false to requests, true to photos)) {
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                for (ignored in queue) {
                    runCatching {
                        val work = workManager
                        val name = "inbound-capture-$isPhoto"
                        // One running worker plus one successor is sufficient even after a long outage.
                        val queued = work.getWorkInfosForUniqueWorkFlow(name).first()
                        if (queued.any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED }) return@runCatching
                        val task = OneTimeWorkRequestBuilder<ContainerSyncWorker>()
                            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                            .setInputData(workDataOf("photos" to isPhoto, "capture" to true))
                            .build()
                        work.enqueueUniqueWork(name, ExistingWorkPolicy.APPEND_OR_REPLACE, task)
                    }
                    delay(1000)
                }
            }
        }
    }

    fun kick() {
        requests.trySend(Unit)
    }

    fun pictures() {
        photos.trySend(Unit)
    }
}

// A late registration may return a token for a sealed container. Its scans still need
// acknowledgement and its photo queue must survive a restart after the last event.
internal fun ContainerRun.needsSync(): Boolean =
    !finished && (!settled || token.isNotBlank()) && (ending || lastSeq > 0 || location.isNotBlank())

@HiltWorker
class ContainerSyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted parameters: WorkerParameters,
    private val db: FscmDatabase,
    private val sessions: SessionStore,
    private val api: FscmApiClient,
    private val repository: ContainerInboundRepository,
    private val scheduler: ContainerSyncScheduler,
) : CoroutineWorker(context, parameters) {
    private val dao get() = db.containerInbound()

    override suspend fun doWork(): Result =
        scheduler.serialized(inputData.getBoolean("photos", false)) { upload() }

    private suspend fun upload(): Result {
        val session = sessions.current()
        val user = session.user?.id ?: return Result.success()
        val ns = session.currentNamespace?.id ?: return Result.success()
        val runs = dao.all(user, ns)
        if (runs.isEmpty()) return Result.success()
        if (session.isOffline) {
            if (inputData.getBoolean("photos", false)) return Result.success()
            if (!repository.recoverOnline()) {
                val error = if (sessions.current().token.isBlank()) SessionExpiredException() else IOException("Center offline")
                runs.forEach { scheduler.report(it.id, error) }
                return if (error is SessionExpiredException) Result.success() else Result.retry()
            }
        }
        var retry = false
        val review = inputData.getString("review")
        val queue = ArrayDeque(runs.map { it.id })
        while (queue.isNotEmpty()) {
            val run = dao.run(queue.removeFirst()) ?: continue
            if (review != null && run.id != review) continue
            try {
                if (review != null) {
                    refreshReviews(run)
                } else if (inputData.getBoolean("photos", false)) {
                    for (event in dao.pictures(run.id)) {
                        try {
                            uploadEvidence(run, event)
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            retry = true
                        }
                    }
                } else {
                    // The destination may already have been visited or just created.
                    // Drain it in this same pass even if the source has no events left.
                    val pending = recoverOffline(run)
                    for (id in pending) if (id !in queue) queue.addLast(id)
                    val ready = dao.run(run.id) ?: continue
                    // Do not register an empty cabinet just because its former scans had a location.
                    val transferredAll = ready.lastSeq == 0L && ready.token.isBlank() && !ready.ending && dao.hasRouted(ready.id)
                    if (!transferredAll && ready.needsSync()) sync(ready)
                    // The source receipt can become final in the same pass that seals a run.
                    // This queue also drains after a restart with an already finished run.
                    val current = dao.run(run.id) ?: continue
                    if (current.token.isNotBlank()) uploadRepeats(current)
                    scheduler.report(run.id, null)
                    if (inputData.getBoolean("manual", false)) scheduler.review(run.id)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (review != null) {
                    if (error.retryInbox() && runAttemptCount < 2) retry = true
                    continue
                }
                if (!inputData.getBoolean("photos", false)) scheduler.report(run.id, error)
                if (error.connectionFailure()) api.centerRouting.inboxUnavailable(scheduler::uploadNow)
                // Registration conflicts are not authoritative settlement acknowledgements.
                retry = true
            }
        }
        // The ordinary worker owns durable retries. A manual pass never blocks the next one.
        if (!retry) return Result.success()
        if (!inputData.getBoolean("manual", false) && !inputData.getBoolean("capture", false)) return Result.retry()
        return try {
            scheduler.retryLater(inputData.getBoolean("photos", false))
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Result.retry()
        }
    }

    private suspend fun verify(run: ContainerRun) {
        val session = sessions.current()
        check(!session.isOffline && session.user?.id == run.userId && session.currentNamespace?.id == run.namespaceId)
    }

    // Only a confirmed, final supervisor decision can retire a review.
    // Never put an already acknowledged observation back into the upload queue.
    private suspend fun refreshReviews(run: ContainerRun) {
        if (run.token.isBlank()) return
        for (rows in dao.openReviews(run.id).chunked(100)) {
            val replies = postInbox(run, rows, lookup = true, full = false)
            verify(run)
            db.withTransaction {
                replies.filter { it.resolved && it.status == "review" }.forEach { dao.resolveReview(run.id, it.event) }
            }
        }
    }

    private suspend fun recoverOffline(initial: ContainerRun): Set<String> {
        if (initial.finished) return emptySet()
        verify(initial)
        if (initial.settled && initial.ending && initial.token.isBlank() && dao.pending(initial.id).isNotEmpty()) {
            // Old versions marked a rejected registration as settled. Only a live
            // response for this exact warehouse, cabinet and cycle can reopen it.
            repository.containers(ContainerScope(initial.userId, initial.namespaceId, initial.sessionId), true)
            check(dao.run(initial.id)?.settled == false)
        }
        val run = dao.run(initial.id) ?: return emptySet()
        if (run.settled || !dao.hasUnassigned(run.id)) return emptySet()
        var tail = dao.snapshot(run.id).unsentTail()
        if (run.token.isNotBlank() && tail.any { it.mayFindOwner() }) {
            // An older build may have lost an ACK after delivery. The sequence
            // through the last known server record is immutable, including gaps.
            val known = mutableSetOf<String>()
            for (page in tail.filterNot { it.editableScan }.chunked(100)) {
                val replies = postInbox(run, page, lookup = true, full = false)
                if (replies.any { it.status != "missing" }) saveAcks(run, page, replies)
                replies.filterNot { it.status == "missing" }.mapTo(known) { it.event }
            }
            tail = tail.takeLastWhile { it.id !in known }
        }
        if (tail.none { it.mayFindOwner() }) return emptySet()
        val targets = repository.destinations(run, tail)
        verify(run)
        if (targets.isEmpty()) return emptySet()
        return db.routeOfflineTail(run, tail, targets)
    }

    private suspend fun sync(initial: ContainerRun) {
        var run = initial
        verify(run)
        if (run.token.isBlank()) {
            val ack = api.post<RunAck>(
                "${run.path}/start",
                run.headers,
                buildJsonObject {
                    put("run_id", run.id)
                    put("device_id", run.device)
                    put("container_id", run.containerId)
                    put("inbound_cycle", run.cycle)
                },
            )
            verify(run)
            check(ack.token.isNotBlank() || ack.settled)
            db.withTransaction {
                dao.started(run.id, ack.token, ack.settled)
                // A settled run has no editable screen left to complete the last bin.
                if (ack.settled && ack.token.isNotBlank()) dao.releaseBin(run.id)
            }
            run = requireNotNull(dao.run(run.id))
            if (ack.finished && dao.pending(run.id).isEmpty()) {
                dao.finish(run.id, ack.settled)
                return
            }
        }
        check(run.token.isNotBlank())
        val window = DeliveryWindow()
        var recoveryCount = 0
        while (true) {
            verify(run)
            val batch = containerBatch(dao.unsent(run.id), window.limit)
            if (batch.isEmpty()) break
            val acks = try {
                deliverContainerBatch(batch, window) { rows, lookup ->
                    postInbox(run, rows, lookup, full = true)
                }
            } catch (error: FscmApiException) {
                // Only a missing route on an older center permits the legacy protocol.
                if (error.statusCode != 404 || error.payload != null || dao.processing(run.id).isNotEmpty()) throw error
                legacySync(run)
                break
            }
            val progress = saveAcks(run, batch, acks)
            if (progress == 0 || acks.any { it.status == "missing" } && ++recoveryCount > 2) {
                error("No durable progress")
            }
        }
        // Poll only outstanding IDs. Never let a slow receipt hold the upload queue.
        for (page in 0 until 4) {
            val processing = dao.processing(run.id)
            if (processing.isEmpty()) break
            val acks = try {
                postInbox(run, processing, lookup = true, full = false)
            } catch (error: Exception) {
                if (!error.retryInbox()) throw error
                delay(Random.nextLong(200, 600))
                postInbox(run, processing, lookup = true, full = false)
            }
            saveAcks(run, processing, acks)
            if (acks.any { it.status == "queued" || it.status == "blocked" || it.status == "missing" }) break
        }
        val awaiting = dao.processing(run.id)
        if (awaiting.firstOrNull()?.delivery == "blocked") error("Inbox processing blocked")
        if (awaiting.isNotEmpty() || dao.unsent(run.id).isNotEmpty()) {
            scheduler.poll(inputData.getBoolean("second", false))
            return
        }
        run = requireNotNull(dao.run(run.id))
        if ((run.ending || run.settled) && !run.finished && dao.pending(run.id).isEmpty()) {
            if (dao.pictures(run.id).isNotEmpty()) {
                scheduler.pictures()
                scheduler.poll(inputData.getBoolean("second", false))
                return
            }
            verify(run)
            val ack = api.post<RunAck>(
                "${run.path}/finish",
                run.headers,
                buildJsonObject {
                    put("run_id", run.id)
                    put("token", run.token)
                    put("device_id", run.device)
                    put("last_seq", run.lastSeq)
                },
            )
            verify(run)
            check(ack.finished)
            dao.finish(run.id, ack.settled)
        }
    }

    private suspend fun uploadRepeats(run: ContainerRun) {
        dao.deliverRepeats(run) { rows ->
            verify(run)
            val body = buildJsonObject {
                put("run_id", run.id)
                put("device_id", run.device)
                put("token", run.token)
                val items = rows.map { row ->
                    buildJsonObject {
                        put("event_id", row.id)
                        put("source_event_id", row.source)
                        put("scanned_at", row.at)
                    }
                }
                put("items", Json.encodeToJsonElement(items))
            }
            val reply = api.post<RepeatReceipt>("${run.path}/scan-repeats", run.headers, body)
            verify(run)
            reply.ids
        }
    }

    private suspend fun postInbox(
        run: ContainerRun,
        rows: List<ContainerEvent>,
        lookup: Boolean,
        full: Boolean,
    ): List<ContainerAck> {
        verify(run)
        val reply = api.post<ContainerAcks>(
            run.path + if (lookup) "/inbox/receipts" else "/inbox",
            run.headers,
            buildJsonObject {
                put("run_id", run.id)
                put("token", run.token)
                put("device_id", run.device)
                put(
                    "items",
                    Json.encodeToJsonElement(
                        rows.map { row ->
                            if (full) {
                                row.uploadBody()
                            } else {
                                buildJsonObject {
                                    put("event_id", row.id)
                                    put("seq", row.seq)
                                }
                            }
                        },
                    ),
                )
            },
        )
        if (reply.items.size != rows.size || reply.items.map { it.event }.toSet() != rows.map { it.id }.toSet()) {
            throw IOException("Incomplete inbox response")
        }
        api.centerRouting.inboxAvailable()
        return reply.items
    }

    private suspend fun saveAcks(run: ContainerRun, rows: List<ContainerEvent>, acks: List<ContainerAck>): Int {
        verify(run)
        val byId = acks.associateBy { it.event }
        var progress = 0
        db.withTransaction {
            for (row in rows) {
                val ack = byId.getValue(row.id)
                when {
                    row.validFinal(ack.status) -> dao.ack(
                        row.id,
                        ack.status,
                        ack.plan.takeIf { it > 0 } ?: row.plan,
                        ack.location.ifBlank { row.firstLocation },
                        ack.operator.ifBlank { row.firstOperator },
                        ack.at.ifBlank { row.firstAt },
                        ack.unplanned,
                        ack.message,
                    )
                    ack.status == "queued" || ack.status == "blocked" || ack.status == "conflict" -> {
                        if (row.delivery != ack.status) dao.delivery(row.id, ack.status)
                    }
                    ack.status == "missing" -> {
                        if (row.processing) dao.delivery(row.id, "")
                        continue
                    }
                    else -> throw IOException("Invalid inbox receipt")
                }
                progress++
            }
        }
        if (rows.any { it.photoPending }) scheduler.pictures()
        return progress
    }

    private suspend fun legacySync(run: ContainerRun) {
        while (true) {
            verify(run)
            val queue = dao.unsent(run.id)
            // A move is one atomic request. Wait for receipt acks before submitting it.
            val pending = when (val index = queue.indexOfFirst { it.moveJson.isNotEmpty() }) {
                -1 -> queue
                0 -> queue.take(1)
                else -> queue.take(index)
            }
            if (pending.isEmpty()) break
            val reply = api.post<ContainerAcks>(
                "${run.path}/events",
                run.headers,
                buildJsonObject {
                    put("run_id", run.id)
                    put("token", run.token)
                    put("device_id", run.device)
                    put("items", Json.encodeToJsonElement(pending.map { it.uploadBody() }))
                },
            )
            verify(run)
            val byId = reply.items.associateBy { it.event }
            var retry = false
            db.withTransaction {
                for (row in pending) {
                    val ack = byId[row.id]
                    if (ack == null || !row.validFinal(ack.status)) {
                        retry = true
                        continue
                    }
                    dao.ack(row.id, ack.status, ack.plan.takeIf { it > 0 } ?: row.plan, ack.location.ifBlank { row.firstLocation }, ack.operator.ifBlank { row.firstOperator }, ack.at.ifBlank { row.firstAt }, ack.unplanned, ack.message)
                }
            }
            if (pending.any { it.photoPending }) scheduler.pictures()
            check(!retry)
        }
    }

    private suspend fun uploadEvidence(run: ContainerRun, event: ContainerEvent) {
        val headers = run.headers + ("X-FSCM-Inbound-Token" to run.token)
        for (photo in event.photos) {
            verify(run)
            val path = "${run.path}/events/${event.id}/photos/${photo.id}"
            var state = api.get<PhotoOffset>(path, mapOf("offset" to "0"), headers = headers)
            if (state.complete) continue
            val file = repository.photoFile(run, photo.id)
            check(file.length() == photo.size)
            RandomAccessFile(file, "r").use { stream ->
                while (!state.complete) {
                    verify(run)
                    val offset = state.offset
                    check(offset in 0 until photo.size)
                    stream.seek(offset)
                    val bytes = ByteArray(minOf(65536L, photo.size - offset).toInt())
                    stream.readFully(bytes)
                    state = api.send<PhotoOffset>(true) {
                        api.api.uploadJpegPart("$path?offset=$offset", headers, bytes.toRequestBody("image/jpeg".toMediaType()))
                    }
                    check(state.complete || state.offset > offset)
                }
            }
        }
        verify(run)
        dao.photosSaved(event.id)
        event.photos.forEach { repository.photoFile(run, it.id).delete() }
    }
}
