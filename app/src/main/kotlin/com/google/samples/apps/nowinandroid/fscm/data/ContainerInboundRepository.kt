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
import android.util.Log
import androidx.room.withTransaction
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
private data class ContainerPage(
    val items: List<ContainerBox> = emptyList(),
    @SerialName("next_after_id") val next: Long = 0,
)

// A repeat must retain the first receipt even if the new QR carries different contents.
internal fun ContainerBox.checkedLabel(parsed: BoxLabelQrPayload?, skuMatches: Boolean, receivedLocally: Boolean): ContainerBox? =
    takeIf { receivedLocally || received || parsed == null || parsed.items.isEmpty() || (skuMatches && quantity > 0 && parsed.totalQuantity == quantity) }

class ContainerCatalog(val boxes: List<ContainerBox>) {
    val plans = boxes.associateBy { it.plan }
    private val codes = buildMap<String, Long> {
        boxes.forEach { box ->
            for (code in listOf(box.uid, box.number, box.label).filter(String::isNotBlank)) {
                val key = code.trim().uppercase()
                put(key, if (get(key)?.let { it != box.plan } == true) 0 else box.plan)
            }
        }
    }

    init {
        require(plans.size == boxes.size && boxes.all { it.plan > 0 })
    }

    fun lookup(keys: List<String>, mapped: List<Long>): ContainerBox? {
        val ids = (keys.mapNotNull { codes[it.uppercase()] } + mapped).distinct()
        return ids.singleOrNull()?.let(plans::get)
    }
}

data class ContainerScope(val user: Long, val ns: Long, val session: Long) {
    val headers get() = inboundScopeHeaders(user, ns)
    val path get() = "mobile/app/inbound/sessions/$session"
}

@Singleton
class ContainerInboundRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val db: FscmDatabase,
    private val api: FscmApiClient,
    private val sessions: SessionStore,
    private val identity: DeviceIdentityManager,
    private val scheduler: ContainerSyncScheduler,
    private val locations: WarehouseLocationRepository,
    private val skus: LocalSkuCatalogRepository,
    private val mappings: BoxLabelMappingRepository,
    @param:FscmJson private val json: Json,
) {
    private val dao get() = db.containerInbound()
    private val cache get() = db.offlineCacheDao()

    suspend fun scope(id: Long): ContainerScope {
        val session = sessions.current()
        session.requireOfflineOperationPermission("receiving")
        return ContainerScope(requireNotNull(session.user).id, requireNotNull(session.currentNamespace).id, id)
    }

    private suspend fun checkRun(run: ContainerRun) {
        check(scope(run.sessionId) == ContainerScope(run.userId, run.namespaceId, run.sessionId))
    }

    suspend fun hasOldDraft(key: ContainerScope): Boolean =
        db.localInboundDao().draftBatch(key.user, key.ns, key.session) != null

    suspend fun containers(key: ContainerScope, refresh: Boolean): InboundContainers? {
        val name = "container-list:${key.session}"
        check(key == scope(key.session))
        if (!refresh || sessions.current().isOffline) return cache.find(key.user, key.ns, name)?.let { json.decodeFromString(it.payload) }
        val result = api.get<InboundContainers>("${key.path}/containers", headers = key.headers)
        check(key == scope(key.session) && result.items.distinctBy { it.id }.size == result.items.size)
        cache.upsert(OfflineCacheEntity(userId = key.user, namespaceId = key.ns, cacheKey = name, payload = json.encodeToString(result), updatedAt = System.currentTimeMillis()))
        return result
    }

    suspend fun catalog(key: ContainerScope, container: Long, cycle: Long, refresh: Boolean): ContainerCatalog? = withContext(Dispatchers.IO) {
        val started = System.nanoTime()
        val prefix = "container-box:${key.session}:$container:$cycle:"
        check(key == scope(key.session))
        if (!refresh || sessions.current().isOffline) {
            val count = cache.find(key.user, key.ns, prefix)?.payload?.toIntOrNull() ?: return@withContext null
            val rows = (0 until count).map { "$prefix$it" }.chunked(300).flatMap { cache.findKeys(key.user, key.ns, it) }
            if (rows.size != count) return@withContext null
            val catalog = ContainerCatalog(rows.flatMap { json.decodeFromString<List<ContainerBox>>(it.payload) })
            Log.i("FscmInboundSync", "catalog cached session=${key.session} rows=${catalog.boxes.size} elapsedMs=${(System.nanoTime() - started) / 1_000_000}")
            return@withContext catalog
        }
        val boxes = mutableListOf<ContainerBox>()
        var cursor = 0L
        do {
            val page = api.get<ContainerPage>("${key.path}/catalog", mapOf("container_id" to container.toString(), "after_id" to cursor.toString()), headers = key.headers)
            check(key == scope(key.session))
            check(page.next == 0L || page.next > cursor && page.items.isNotEmpty())
            boxes += page.items
            cursor = page.next
        } while (cursor != 0L)
        val index = ContainerCatalog(boxes)
        val now = System.currentTimeMillis()
        fun row(name: String, payload: String) = OfflineCacheEntity(userId = key.user, namespaceId = key.ns, cacheKey = name, payload = payload, updatedAt = now)
        val pages = boxes.chunked(100).mapIndexed { i, batch -> row("$prefix$i", json.encodeToString(batch)) }
        check(key == scope(key.session))
        cache.upsertAll(pages + row(prefix, pages.size.toString()))
        Log.i("FscmInboundSync", "catalog remote session=${key.session} rows=${boxes.size} elapsedMs=${(System.nanoTime() - started) / 1_000_000}")
        index
    }

    suspend fun isOffline() = sessions.current().isOffline

    suspend fun references(force: Boolean) {
        if (sessions.current().isOffline) return
        locations.refreshIfStale(force)
        mappings.refreshIfStale(force)
        skus.refreshIfStale(force)
    }

    suspend fun open(key: ContainerScope, info: InboundContainers, container: InboundContainer): ContainerRun {
        check(key == scope(key.session))
        val run = db.withTransaction {
            dao.find(key.user, key.ns, key.session, container.id, info.cycle)
                ?: ContainerRun(userId = key.user, namespaceId = key.ns, sessionId = key.session, containerId = container.id, device = identity.deviceId(), warehouse = info.warehouse, cycle = info.cycle, settled = container.settled || info.status == "completed").also { dao.create(it) }
        }
        if (run.needsSync()) scheduler.kick()
        return run
    }

    fun watch(id: String) = dao.watch(id)
    fun events(id: String) = dao.events(id)
    fun sync() {
        scheduler.kick()
        scheduler.pictures()
    }

    private suspend fun validLocation(run: ContainerRun, raw: String): Boolean {
        val code = raw.trimScannerSuffix().uppercase()
        return code.isNotBlank() && code != "FSCM-VIRTUAL-INBOUND" &&
            db.warehouseLocationDao().findActive(run.userId, run.namespaceId, run.warehouse.uppercase(), code) != null
    }

    private suspend fun lookup(run: ContainerRun, catalog: ContainerCatalog, code: String, parsed: BoxLabelQrPayload?): ContainerBox? {
        val codes = listOfNotNull(code, parsed?.labelCode).distinct()
        val alias = cache.inboundAlias(run.userId, run.namespaceId, codes)
        val matches = db.boxLabelMappingDao().captureMatches(run.userId, run.namespaceId, codes, code)
        if (alias?.targetPlan != null && matches.all { it.supplierOrderBoxPlanId in setOf(alias.sourcePlan, alias.targetPlan) }) {
            return catalog.plans[alias.targetPlan]
        }
        return catalog.lookup(codes, matches.map { it.supplierOrderBoxPlanId })
    }

    private suspend fun matchesSku(run: ContainerRun, box: ContainerBox, parsed: BoxLabelQrPayload): Boolean {
        if (box.received || box.mixed || parsed.items.isEmpty() || box.sku.isBlank()) return true
        val identities = (parsed.items.map { it.skuCode } + box.sku).distinct()
        if (identities.size <= 1) return true
        val keys = identities.flatMap { listOf(it) + legacySkuFallbackCodes(it) }.map(::foldCatalogCode).distinct()
        val local = db.localSkuCatalogDao()
        val candidates = keys.chunked(300).flatMap { local.candidates(run.userId, run.namespaceId, it) }
        val metas = (listOf("skus") + keys.map { "sku_group:$it" }).chunked(300).flatMap { local.metas(run.userId, run.namespaceId, it) }
        val catalogCache = SkuCatalogCache(candidates, metas)
        val ids = identities.map { catalogCache.resolve(it)?.skuId ?: return false }
        return ids.distinct().size == 1
    }

    private suspend fun active(run: ContainerRun): ContainerRun {
        checkRun(run)
        return requireNotNull(dao.run(run.id)).also { check(!it.ending && !it.settled && !it.finished) }
    }

    // A bin scan changes only this draft. No receipt or worker is needed until confirmation.
    suspend fun scanDraftLocation(run: ContainerRun, input: String): String {
        val code = input.trimScannerSuffix().uppercase()
        checkRun(run)
        return db.withTransaction {
            val current = requireNotNull(dao.run(run.id))
            check(!current.ending && !current.settled && !current.finished)
            val draft = requireNotNull(current.draft)
            check(draft.step == ExceptionStep.Location)
            if (!validLocation(current, code)) throw InboundClientException(InboundClientError.LocationNotFound)
            val saved = Json.encodeToString(draft.copy(location = code))
            dao.draft(current.id, saved)
            saved
        }
    }

    // All foreground commands share one FIFO. No remote requests or catalog downloads under this transaction.
    suspend fun capture(
        run: ContainerRun,
        catalog: ContainerCatalog,
        input: String,
        editing: Boolean = false,
        reference: Boolean = false,
        confirm: Boolean = false,
    ): ContainerEvent? {
        if (editing && !reference) {
            scanDraftLocation(run, input)
            return null
        }
        val raw = input.trimScannerSuffix()
        val current = active(run)
        val draft = current.draft
        if (reference) check(draft?.step == ExceptionStep.Link)
        if (!confirm && validLocation(current, raw)) {
            check(!reference)
            dao.locate(run.id, raw.uppercase())
            scheduler.kick()
            return null
        }
        val exception = if (confirm) requireNotNull(draft) else null
        val location = exception?.location ?: if (reference) current.location.ifBlank { draft?.location.orEmpty() } else current.location
        if (exception != null) {
            check(exception.complete && validLocation(current, location))
            check(exception.photos.all { photoFile(run, it.id).length() == it.size })
        } else {
            if (location.isBlank() && !reference) throw InboundClientException(InboundClientError.LocationNotFound)
        }
        if (exception == null && (raw.isEmpty() || raw.encodeToByteArray().size > 4096 || raw.contains(0.toChar()))) {
            throw InboundClientException(InboundClientError.InvalidBoxLabel)
        }
        val parsed = if (exception == null) runCatching { parseBoxLabelQr(raw) }.getOrNull() else null
        val candidate = if (exception != null) {
            catalog.plans[exception.plan]
        } else {
            try {
                lookup(run, catalog, raw, parsed)
            } catch (_: InboundClientException) {
                null
            }
        }
        val skuMatches = try {
            candidate == null || parsed == null || matchesSku(run, candidate, parsed)
        } catch (_: InboundClientException) {
            false
        }
        val user = requireNotNull(sessions.current().user)
        checkRun(run)
        val event = db.withTransaction {
            val latest = requireNotNull(dao.run(current.id))
            check(!latest.ending && !latest.settled && latest.draftJson == current.draftJson && latest.location == current.location)
            val previous = candidate?.let { dao.first(run.userId, run.namespaceId, it.plan, run.sessionId, run.cycle) }
            val box = candidate?.checkedLabel(parsed, skuMatches, previous != null)
            val repeated = previous != null || box?.received == true
            if (exception != null) {
                check(box != null && box.planned && box.inContainer && box.eligible && box.exceptionEligible && !repeated)
                if (exception.source.isNotBlank()) {
                    val source = requireNotNull(dao.event(exception.source))
                    check(source.runId == current.id && source.reason.isBlank() && source.raw == exception.raw && !dao.linked(current.id, source.id))
                    if (exception.reason == "duplicate") {
                        check(source.status == "duplicate" && source.plan != box.plan)
                    } else {
                        check(exception.reason == "unrecognized" && source.status == "review")
                    }
                }
            }
            val status = when {
                repeated -> "duplicate"
                box == null || !box.eligible -> "review"
                else -> "local"
            }
            val scannedLocation = location.ifBlank { previous?.location ?: box?.location.orEmpty() }
            if (reference) {
                check(status == "duplicate" && draft?.reason == "duplicate" && draft.plan != box?.plan)
                if (scannedLocation.isBlank()) throw InboundClientException(InboundClientError.LocationNotFound)
            }
            val row = ContainerEvent(
                runId = run.id, userId = run.userId, namespaceId = run.namespaceId, seq = latest.lastSeq + 1,
                raw = exception?.raw ?: raw, plan = box?.plan ?: 0, location = scannedLocation,
                at = Instant.now().toString(), operator = user.name.ifBlank { user.username }, status = status,
                unplanned = box != null && !box.planned, reason = exception?.reason.orEmpty(), source = exception?.source.orEmpty(),
                photosJson = exception?.let { Json.encodeToString(it.photos) }.orEmpty(), photoPending = exception != null,
                firstLocation = previous?.let { first ->
                    dao.moves(first.runId).firstOrNull { first.id in requireNotNull(it.move).receipts }?.location ?: first.location
                } ?: box?.location.orEmpty(),
                firstOperator = previous?.operator ?: box?.operator.orEmpty(),
                firstAt = previous?.at ?: box?.scannedAt.orEmpty(),
            )
            dao.add(row)
            if (reference) dao.draft(run.id, Json.encodeToString(requireNotNull(draft).copy(source = row.id, raw = raw)))
            if (confirm) {
                dao.draft(run.id, "")
                dao.locate(run.id, scannedLocation)
            }
            dao.advance(run.id, row.seq)
            row
        }
        scheduler.kick()
        return event
    }

    suspend fun moveTarget(run: ContainerRun, raw: String): String {
        val target = raw.trimScannerSuffix().uppercase()
        if (!validLocation(run, target) || target.equals(run.location, ignoreCase = true)) {
            throw InboundClientException(InboundClientError.LocationNotFound)
        }
        return target
    }

    suspend fun move(run: ContainerRun, ids: Set<String>, raw: String): ContainerEvent {
        val target = moveTarget(run, raw)
        val user = requireNotNull(sessions.current().user)
        val row = db.withTransaction {
            val current = active(run)
            check(current.location.isNotBlank() && current.location == run.location && ids.size in 1..10000)
            val selected = dao.snapshot(run.id).currentReceipts().filter { it.id in ids }
            check(selected.size == ids.size && selected.all { it.location == current.location })
            val move = ContainerMove(current.location, selected.sortedBy { it.seq }.map { it.id })
            val event = ContainerEvent(
                runId = run.id, userId = run.userId, namespaceId = run.namespaceId, seq = current.lastSeq + 1,
                raw = "", plan = 0, location = target, at = Instant.now().toString(),
                operator = user.name.ifBlank { user.username }, status = "moving", unplanned = false,
                moveJson = Json.encodeToString(move),
            )
            dao.add(event)
            dao.locate(run.id, target)
            dao.advance(run.id, event.seq)
            event
        }
        scheduler.kick()
        return row
    }

    suspend fun saveDraft(run: ContainerRun, draft: ContainerDraft?) {
        val current = active(run)
        dao.draft(run.id, draft?.let { Json.encodeToString(it) }.orEmpty())
        current.draft?.photos.orEmpty().filterNot { it in draft?.photos.orEmpty() }.forEach { photoFile(run, it.id).delete() }
    }

    suspend fun finish(run: ContainerRun) {
        active(run)
        check(dao.end(run.id) == 1)
        scheduler.kick()
    }

    fun photoFile(run: ContainerRun, id: String): File = File(context.filesDir, "inbound/${run.userId}/${run.namespaceId}/${run.id}/$id.jpg")

    fun cameraFile(run: ContainerRun): File = photoFile(run, UUID.randomUUID().toString()).apply { parentFile?.mkdirs() }

    suspend fun attach(run: ContainerRun, role: String, file: File) = withContext(Dispatchers.IO) {
        val draft = requireNotNull(active(run).draft)
        val prepared = normalizeShippingPhoto(file)
        check(prepared.renameTo(file))
        val digest = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
        val photo = ContainerPhoto(file.nameWithoutExtension, role, digest, file.length())
        check(active(run).draft == draft)
        saveDraft(run, draft.copy(location = "", photos = draft.photos.filterNot { it.role == role } + photo))
    }
}
