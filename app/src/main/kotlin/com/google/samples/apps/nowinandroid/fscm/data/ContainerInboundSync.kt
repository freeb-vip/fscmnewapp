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
import kotlinx.coroutines.flow.first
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
import java.io.RandomAccessFile
import javax.inject.Inject
import javax.inject.Singleton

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
)

@Serializable
private data class ContainerAcks(val items: List<ContainerAck> = emptyList())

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

@Singleton
class ContainerSyncScheduler @Inject constructor(@ApplicationContext context: Context) {
    private val workManager by lazy { WorkManager.getInstance(context) }
    private val dataLock = Mutex()
    private val photoLock = Mutex()

    // A manual pass bypasses WorkManager retry backoff without cancelling an in-flight upload.
    // Serialize only workers of the same kind, never the capture queue or the other kind.
    internal suspend fun <T> serialized(photos: Boolean, action: suspend () -> T): T =
        (if (photos) photoLock else dataLock).withLock { action() }

    fun uploadNow() {
        for (photo in listOf(false, true)) {
            val task = OneTimeWorkRequestBuilder<ContainerSyncWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInputData(workDataOf("photos" to photo, "manual" to true))
                .build()
            workManager.enqueueUniqueWork("inbound-manual-$photo", ExistingWorkPolicy.KEEP, task)
        }
    }

    private val requests = Channel<Unit>(Channel.CONFLATED)
    private val photos = Channel<Unit>(Channel.CONFLATED)

    init {
        for ((isPhoto, queue) in listOf(false to requests, true to photos)) {
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                for (ignored in queue) {
                    runCatching {
                        val work = workManager
                        val name = "inbound-container-$isPhoto"
                        // One running worker plus one successor is sufficient even after a long outage.
                        val queued = work.getWorkInfosForUniqueWorkFlow(name).first()
                        if (queued.any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED }) return@runCatching
                        val task = OneTimeWorkRequestBuilder<ContainerSyncWorker>()
                            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                            .setInputData(workDataOf("photos" to isPhoto))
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
        if (session.isOffline) return Result.success()
        val user = session.user?.id ?: return Result.success()
        val ns = session.currentNamespace?.id ?: return Result.success()
        var retry = false
        for (run in dao.all(user, ns)) {
            try {
                if (inputData.getBoolean("photos", false)) {
                    for (event in dao.pictures(run.id)) {
                        try {
                            uploadEvidence(run, event)
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            retry = true
                        }
                    }
                } else if (run.needsSync()) {
                    sync(run)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Registration conflicts are not authoritative settlement acknowledgements.
                retry = true
            }
        }
        // The ordinary worker owns durable retries. A manual pass never blocks the next one.
        if (!retry) return Result.success()
        if (!inputData.getBoolean("manual", false)) return Result.retry()
        if (inputData.getBoolean("photos", false)) scheduler.pictures() else scheduler.kick()
        return Result.success()
    }

    private suspend fun verify(run: ContainerRun) {
        val session = sessions.current()
        check(!session.isOffline && session.user?.id == run.userId && session.currentNamespace?.id == run.namespaceId)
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
            dao.started(run.id, ack.token, ack.settled)
            run = requireNotNull(dao.run(run.id))
            if (ack.finished && dao.pending(run.id).isEmpty()) {
                dao.finish(run.id, ack.settled)
                return
            }
        }
        check(run.token.isNotBlank())
        while (true) {
            verify(run)
            val queue = dao.pending(run.id)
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
                    val statuses = if (row.moveJson.isEmpty()) setOf("received", "duplicate", "review") else setOf("moved", "review")
                    if (ack == null || ack.status !in statuses) {
                        retry = true
                        continue
                    }
                    dao.ack(row.id, ack.status, ack.plan.takeIf { it > 0 } ?: row.plan, ack.location.ifBlank { row.firstLocation }, ack.operator.ifBlank { row.firstOperator }, ack.at.ifBlank { row.firstAt }, ack.unplanned, ack.message)
                }
            }
            if (pending.any { it.photoPending }) scheduler.pictures()
            check(!retry)
        }
        run = requireNotNull(dao.run(run.id))
        if ((run.ending || run.settled) && !run.finished && dao.pending(run.id).isEmpty()) {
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
