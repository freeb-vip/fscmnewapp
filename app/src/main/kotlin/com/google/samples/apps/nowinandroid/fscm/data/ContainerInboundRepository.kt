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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

// A repeat must retain the first receipt even if the new QR carries different contents.
internal fun ContainerBox.checkedLabel(parsed: BoxLabelQrPayload?, skuMatches: Boolean, receivedLocally: Boolean): ContainerBox? =
    takeIf { receivedLocally || received || parsed == null || parsed.items.isEmpty() || (skuMatches && quantity > 0 && parsed.totalQuantity == quantity) }

// Only used for a cache miss. Actual locations must match an active entry for this warehouse.
private val containerLocationPattern = Regex(
    """(?:[A-Z]{1,3}[0-9]{1,5}|[A-Z]{1,4}[0-9]{0,4}[-_/][A-Z]{0,3}[0-9]{1,5}(?:[-_/][A-Z]{0,3}[0-9]{0,5}){0,8}|(?:LOC|BIN|LOCATION)[-_/].+)""",
)

internal fun looksLikeContainerLocation(code: String): Boolean =
    code == "FSCM-VIRTUAL-INBOUND" || containerLocationPattern.matches(code)

internal fun containerCodeIndex(boxes: List<ContainerBox>): Map<String, Long> = buildMap(boxes.size * 2) {
    fun index(code: String, plan: Long) {
        val key = code.trim().uppercase()
        if (key.isEmpty()) return
        val previous = get(key)
        if (previous == null) {
            put(key, plan)
        } else if (previous != plan) {
            put(key, 0L)
        }
    }
    for (box in boxes) {
        index(box.uid, box.plan)
        if (box.number != box.uid) index(box.number, box.plan)
        if (box.label != box.uid && box.label != box.number) index(box.label, box.plan)
    }
}

class ContainerCatalog internal constructor(val boxes: List<ContainerBox>, private val codes: Map<String, Long>) {
    constructor(boxes: List<ContainerBox>) : this(boxes, containerCodeIndex(boxes))

    val plans = boxes.associateBy { it.plan }
    private val skuCodes by lazy {
        boxes.asSequence().map { foldCatalogCode(it.sku) }.filter { it.isNotEmpty() }.toSet()
    }

    fun hasSku(code: String): Boolean = foldCatalogCode(code) in skuCodes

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

data class OtherInboundOrder(val sessionId: Long, val code: String)

internal class OtherOrderScan(val order: OtherInboundOrder?, val plan: Long, val location: String) : Exception()

internal fun ReceivingSession.activeIn(warehouse: String): Boolean =
    id > 0 && warehouse.isNotBlank() && warehouseCode.equals(warehouse, ignoreCase = true) &&
        inboundStatus in openInboundStates &&
        status !in setOf("cancelled", "canceled", "archived") && inboundCompletionOutcome != "deferred"

@Singleton
class ContainerInboundRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val db: FscmDatabase,
    private val api: FscmApiClient,
    private val sessions: SessionStore,
    private val identity: DeviceIdentityManager,
    private val scheduler: ContainerSyncScheduler,
    private val crossOrders: CrossOrderReceivingRepository,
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
        // Only a fresh server response for this user, warehouse and cycle can reopen an
        // unregistered local run. Preserve its UUID, sequence, evidence and pending outbox.
        for (container in result.items) {
            val previous = dao.find(key.user, key.ns, key.session, container.id, result.cycle) ?: continue
            if (previous.warehouse == result.warehouse && (container.settled || result.status == "completed")) {
                // Another device closed the container. Its read-only screen cannot submit this bin.
                if (dao.releaseBin(previous.id) > 0) scheduler.kick()
            } else if (previous.canResumeRegistration(result) && dao.resumeRejectedRegistration(previous.id) == 1) {
                scheduler.kick()
            }
        }
        return result
    }

    private val directory by lazy { WarehouseCatalogStore(cache, json) }

    suspend fun warmCatalog(actor: Pair<Long, Long>, sessionId: Long) = withContext<Unit>(Dispatchers.IO) {
        try {
            val key = ContainerScope(actor.first, actor.second, sessionId)
            val info = containers(key, false) ?: return@withContext
            val container = info.items.firstOrNull() ?: return@withContext
            if (scope(sessionId) != key) return@withContext
            directory.warm(CatalogTarget(key, info.warehouse, container.id, info.cycle))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The normal open path will validate the cache and repair it online if needed.
            Log.w("FscmInboundSync", "preload skipped")
        }
    }

    suspend fun catalog(
        key: ContainerScope,
        container: Long,
        cycle: Long,
        refresh: Boolean,
        awaitIdle: suspend () -> Unit = {},
    ): ContainerCatalog? = withContext(Dispatchers.IO) {
        val start = System.nanoTime()
        check(key == scope(key.session))
        val info = containers(key, false) ?: return@withContext null
        check(info.cycle == cycle && info.items.any { it.id == container })
        val target = CatalogTarget(key, info.warehouse, container, cycle)
        val remote = refresh && !sessions.current().isOffline
        val result = if (!remote) {
            try {
                directory.cached(target)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: RuntimeException) {
                // A damaged cache must not prevent the online rebuild or enable scanning partial data.
                Log.w("FscmInboundSync", "catalog unreadable session=${key.session}")
                null
            }
        } else {
            directory.refresh(
                target,
                awaitIdle = awaitIdle,
                valid = { key == scope(key.session) && !sessions.current().isOffline },
            ) { params ->
                api.get<CatalogPage>("${key.path}/catalog", params, headers = key.headers)
            }
        }
        check(key == scope(key.session))
        val source = if (remote) "remote" else "cached"
        Log.i("FscmInboundSync", "catalog $source session=${key.session} rows=${result?.boxes?.size} elapsedMs=${(System.nanoTime() - start) / 1_000_000}")
        result
    }

    suspend fun isOffline() = sessions.current().isOffline

    internal suspend fun recoverOnline(): Boolean {
        val current = sessions.current()
        if (!current.isOffline) return true
        if (!shouldRefreshStoredSession(current)) return false
        return AuthRepository(api, sessions, identity, json).refreshStoredSession() == StoredSessionRefreshResult.Refreshed
    }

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
        if (run.token.isNotBlank() && dao.openReviews(run.id).isNotEmpty()) scheduler.review(run.id)
        return run
    }

    internal val uploadFailures get() = scheduler.failures

    // Prepare the existing warehouse index away from the scan FIFO. Never infer ownership from a SKU.
    private suspend fun multipleOrders(key: ContainerScope, warehouse: String): Boolean {
        val active = db.receivingDao().sessions(key.user, key.ns).mapNotNull { it.toModel(json) }
            .filter { it.activeIn(warehouse) }
        return active.any { it.id == key.session } && active.any { it.id != key.session }
    }

    internal suspend fun prepareOwners(key: ContainerScope, warehouse: String, force: Boolean) {
        if (sessions.current().isOffline || scope(key.session) != key) return
        if (multipleOrders(key, warehouse)) crossOrders.prepare(key.session, force)
    }

    private suspend fun otherOrder(run: ContainerRun, box: ContainerBox, confirmed: Boolean): OtherInboundOrder? {
        if (box.inContainer || box.planned || !box.eligible || box.received || box.receivedHere) return null
        val user = run.userId
        val ns = run.namespaceId
        val header = cache.find(user, ns, "cross-order:${run.sessionId}")?.let { json.parseToJsonElement(it.payload).jsonObject }
        if (header == null || header.crossID("source_session_id") != run.sessionId || !header.crossText("warehouse_code").equals(run.warehouse, true)) {
            // The first scan can beat the directory download. Keep offline capture possible
            // but require an explicit decision before accepting an unverified extra carton.
            if (!confirmed && multipleOrders(ContainerScope(user, ns, run.sessionId), run.warehouse)) {
                throw OtherOrderScan(null, box.plan, run.location)
            }
            return null
        }
        val row = db.crossOrderCatalogDao().byPlan(user, ns, header.crossID("warehouse_id"), box.plan) ?: return null
        val owner = json.parseToJsonElement(row.payload).jsonObject
        val targetId = owner.crossID("target_session_id")
        val orderId = owner.crossID("target_order_id")
        if (targetId <= 0 || targetId == run.sessionId || orderId <= 0 || orderId == header.crossID("source_order_id")) return null
        val source = db.receivingDao().session(user, ns, run.sessionId)?.toModel(json) ?: return null
        val target = db.receivingDao().session(user, ns, targetId)?.toModel(json) ?: return null
        if (!source.activeIn(run.warehouse) || !target.activeIn(run.warehouse)) return null
        if (target.consolidationOrder?.id != orderId || source.consolidationOrder?.id != header.crossID("source_order_id")) return null
        return OtherInboundOrder(target.id, target.consolidationOrder.code.ifBlank { target.code })
    }

    // Resolve only original labels from a fresh, complete set of pending orders.
    // Keep the Room transaction free of HTTP and reject mixed generations.
    internal suspend fun destinations(run: ContainerRun, tail: List<ContainerEvent>): Map<String, OfflineDestination> {
        val candidates = tail.filter { it.mayFindOwner() }
        if (candidates.isEmpty()) return emptyMap()
        checkRun(run)
        val active = mutableMapOf<Long, ReceivingSession>()
        var page = 1
        while (true) {
            val payload = api.get<kotlinx.serialization.json.JsonElement>(
                "receiving-sessions",
                mapOf("page" to page.toString(), "page_size" to "100", "inbound_status" to "pending"),
                headers = run.headers,
            )
            val rows = decodeReceivingSessionsPayload(payload, json)
            rows.forEach { check(active.put(it.id, it) == null) }
            if (rows.size < 100) break
            page++
        }
        val source = active[run.sessionId]?.takeIf { it.activeIn(run.warehouse) } ?: return emptyMap()
        val sourceInfo = containers(scope(source.id), true) ?: return emptyMap()
        val sourceOrder = source.consolidationOrder ?: return emptyMap()
        if (!run.canAcceptOffline(sourceInfo) || sourceInfo.order.isBlank() || sourceInfo.order != sourceOrder.code) return emptyMap()
        val matches = mutableMapOf<String, MutableSet<OfflineDestination>>()
        // Resolve label aliases using the same scoped mapping used by capture.
        val mappedPlans = candidates.associate { row ->
            val raw = row.raw.trimScannerSuffix()
            val codes = listOfNotNull(raw, runCatching { parseBoxLabelQr(raw).labelCode }.getOrNull()).distinct()
            row.id to db.boxLabelMappingDao().captureMatches(run.userId, run.namespaceId, codes, raw)
                .map { it.supplierOrderBoxPlanId }.distinct()
        }
        for (session in active.values) {
            if (!session.activeIn(run.warehouse) || session.id == source.id) continue
            val order = session.consolidationOrder ?: continue
            if (order.id <= 0 || order.id == sourceOrder.id) continue
            val key = ContainerScope(run.userId, run.namespaceId, session.id)
            val info = requireNotNull(containers(key, true))
            if (!info.warehouse.equals(run.warehouse, true) || info.status !in openInboundStates ||
                info.order.isBlank() || info.order != order.code
            ) {
                continue
            }
            for (container in info.items.filter { !it.settled }) {
                val fresh = requireNotNull(catalog(key, container.id, info.cycle, true))
                for (row in candidates) {
                    val box = fresh.offlineOwner(row, mappedPlans.getValue(row.id)) ?: continue
                    matches.getOrPut(row.id) { mutableSetOf() }.add(OfflineDestination(session.id, info.cycle, container.id, box.plan))
                }
            }
        }
        checkRun(run)
        check(!sessions.current().isOffline)
        return matches.mapNotNull { (id, owners) -> owners.singleOrNull()?.let { id to it } }.toMap()
    }

    fun watch(id: String) = dao.watch(id)
    fun events(id: String) = dao.events(id)
    fun routed(id: String) = dao.routed(id)
    suspend fun uploadNow(run: ContainerRun) {
        db.withTransaction {
            active(run)
            dao.releaseBin(run.id)
        }
        scheduler.uploadNow()
    }

    suspend fun completeLocation(run: ContainerRun): ContainerRun {
        val updated = db.withTransaction {
            val current = active(run)
            check(current.location.isNotBlank() && current.location == run.location)
            dao.locate(current.id, "")
            requireNotNull(dao.run(current.id))
        }
        scheduler.kick()
        return updated
    }

    suspend fun discardScan(run: ContainerRun, event: ContainerEvent): Pair<ContainerRun, List<ContainerEvent>>? =
        db.withTransaction {
            active(run)
            if (event.runId != run.id || !dao.discardScan(run.id, event.id)) return@withTransaction null
            requireNotNull(dao.run(run.id)) to dao.snapshot(run.id)
        }

    fun sync() = scheduler.uploadNow()

    private suspend fun validLocation(run: ContainerRun, raw: String): Boolean {
        val code = raw.trimScannerSuffix().uppercase()
        return isValidInboundLocation(code) && code != "FSCM-VIRTUAL-INBOUND" &&
            db.warehouseLocationDao().findActive(run.userId, run.namespaceId, run.warehouse.uppercase(), code) != null
    }

    // Commit the reset before reporting the error. Otherwise a rollback or reopening the
    // workbench could silently put the next carton in the previous bin.
    private suspend fun requireNewLocation(run: ContainerRun): Nothing {
        db.withTransaction {
            val current = requireNotNull(dao.run(run.id))
            check(!current.ending && !current.settled && !current.finished)
            dao.disarm(current.id)
            current.draft?.takeIf { it.location.isNotBlank() }?.let {
                dao.draft(current.id, Json.encodeToString(it.copy(location = "")))
            }
        }
        throw InboundClientException(InboundClientError.RescanLocation)
    }

    private suspend fun lookup(run: ContainerRun, catalog: ContainerCatalog, code: String, parsed: BoxLabelQrPayload?): ContainerBox? {
        val codes = listOfNotNull(code, parsed?.labelCode).distinct()
        val alias = cache.inboundAlias(run.userId, run.namespaceId, codes)
        val matches = db.boxLabelMappingDao().captureMatches(run.userId, run.namespaceId, codes, code)
        if (alias?.targetPlan != null && matches.all { it.supplierOrderBoxPlanId in setOf(alias.sourcePlan, alias.targetPlan) }) {
            return catalog.plans[alias.targetPlan]
        }
        val box = catalog.lookup(codes, matches.map { it.supplierOrderBoxPlanId })
        // Exact box numbers, UIDs and mapped supplier labels need not use the QR syntax.
        if (box != null || matches.isNotEmpty()) return box

        val folded = foldCatalogCode(code)
        if (catalog.hasSku(code) || db.localSkuCatalogDao().candidates(run.userId, run.namespaceId, listOf(folded)).isNotEmpty()) {
            throw InboundClientException(InboundClientError.ProductInsteadOfBox)
        }
        if (db.warehouseLocationDao().containsCode(run.userId, run.namespaceId, folded) ||
            (parsed == null && looksLikeContainerLocation(folded))
        ) {
            requireNewLocation(run)
        }
        if (parsed == null) throw InboundClientException(InboundClientError.InvalidBoxLabel)
        return null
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

    // A valid bin belongs to this draft until confirmation. An invalid one must
    // also disarm normal capture if the operator leaves the draft.
    suspend fun scanDraftLocation(run: ContainerRun, input: String): String {
        val code = input.trimScannerSuffix().uppercase()
        checkRun(run)
        return db.withTransaction {
            val current = requireNotNull(dao.run(run.id))
            check(!current.ending && !current.settled && !current.finished)
            val draft = requireNotNull(current.draft)
            check(draft.step == ExceptionStep.Location)
            if (!validLocation(current, code)) return@withTransaction null
            val saved = Json.encodeToString(draft.copy(location = code))
            dao.draft(current.id, saved)
            saved
        } ?: requireNewLocation(run)
    }

    // All foreground commands share one FIFO. No remote requests or catalog downloads under this transaction.
    suspend fun capture(
        run: ContainerRun,
        catalog: ContainerCatalog,
        input: String,
        editing: Boolean = false,
        reference: Boolean = false,
        confirm: Boolean = false,
        acceptedOrders: Set<Long> = emptySet(),
        expectedPlan: Long? = null,
        expectedLocation: String? = null,
    ): ContainerEvent? {
        if (editing && !reference) {
            scanDraftLocation(run, input)
            return null
        }
        val raw = input.trimScannerSuffix()
        val current = active(run)
        val draft = current.draft
        if (reference) check(draft?.step == ExceptionStep.Link)
        if (expectedPlan == null && !confirm && validLocation(current, raw)) {
            check(!reference || current.location.isBlank())
            dao.locate(run.id, raw.uppercase())
            scheduler.kick()
            return null
        }
        val exception = if (confirm) requireNotNull(draft) else null
        val location = exception?.location ?: current.location
        if (exception != null) check(exception.complete)
        if (location.isBlank()) throw InboundClientException(InboundClientError.RescanLocation)
        if (!validLocation(current, location)) requireNewLocation(current)
        if (exception != null) check(exception.photos.all { photoFile(run, it.id).length() == it.size })
        if (exception == null && (raw.isEmpty() || raw.encodeToByteArray().size > 4096 || raw.contains(0.toChar()))) {
            throw InboundClientException(InboundClientError.InvalidBoxLabel)
        }
        val parsed = if (exception == null) runCatching { parseBoxLabelQr(raw) }.getOrNull() else null
        val candidate = if (exception != null) {
            catalog.plans[exception.plan]
        } else {
            try {
                lookup(run, catalog, raw, parsed)
            } catch (error: InboundClientException) {
                if (error.reason != InboundClientError.BoxOwnershipConflict) throw error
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
            if (expectedPlan != null) check(box?.plan == expectedPlan && location == expectedLocation)
            var keepCrossOrder = expectedPlan != null
            if (exception == null && !reference && !repeated && box != null) {
                val owner = otherOrder(latest, box, expectedPlan != null)
                if (owner != null && owner.sessionId !in acceptedOrders) throw OtherOrderScan(owner, box.plan, location)
                if (owner != null) keepCrossOrder = true
            }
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
            // Two identical carton labels at the same bin must keep independent, reviewable scans.
            if (box == null && !reference && latest.lastSeq > latest.batchAfter && parsed == null) {
                val source = dao.unrecognizedSource(latest.id, latest.lastSeq, raw, location)
                if (source != null) {
                    dao.saveRepeat(ContainerScanRepeat(runId = latest.id, source = source, at = Instant.now().toString()))
                    return@withTransaction null
                }
            }
            if (reference) {
                check(status == "duplicate" && draft?.reason == "duplicate" && draft.plan != box?.plan)
            }
            val row = ContainerEvent(
                runId = run.id, userId = run.userId, namespaceId = run.namespaceId, seq = latest.lastSeq + 1,
                raw = exception?.raw ?: raw, plan = box?.plan ?: 0, location = location,
                keepCrossOrder = keepCrossOrder,
                at = Instant.now().toString(), operator = user.name.ifBlank { user.username }, status = status,
                unplanned = box != null && !box.planned, reason = exception?.reason.orEmpty(), source = exception?.source.orEmpty(),
                delivery = if (exception == null && !reference) "bin" else "",
                photosJson = exception?.let { Json.encodeToString(it.photos) }.orEmpty(), photoPending = exception != null,
                firstLocation = previous?.let { first ->
                    dao.moves(first.runId).firstOrNull { first.id in requireNotNull(it.move).receipts }?.location ?: first.location
                } ?: box?.location.orEmpty(),
                firstOperator = previous?.operator ?: box?.operator.orEmpty(),
                firstAt = previous?.at ?: box?.scannedAt.orEmpty(),
            )
            if (reference) dao.releaseBin(run.id)
            dao.add(row)
            if (reference) dao.draft(run.id, Json.encodeToString(requireNotNull(draft).copy(source = row.id, raw = raw)))
            if (confirm) {
                dao.draft(run.id, "")
                dao.locate(run.id, location)
            }
            dao.advance(run.id, row.seq)
            row
        }
        if (event?.editableScan != true) scheduler.kick()
        // Report the warning only after the repeat is durable.
        return event ?: throw InboundClientException(InboundClientError.RepeatedUnrecognizedBox)
    }

    suspend fun moveTarget(run: ContainerRun, raw: String): String {
        val target = raw.trimScannerSuffix().uppercase()
        if (!validLocation(run, target)) requireNewLocation(active(run))
        if (target.equals(run.location, ignoreCase = true)) {
            throw InboundClientException(InboundClientError.LocationNotFound)
        }
        return target
    }

    suspend fun reportSecond(run: ContainerRun, event: ContainerEvent): ContainerEvent {
        val report = db.withTransaction {
            val current = active(run)
            check(current.draft == null && event.runId == current.id)
            val source = requireNotNull(dao.event(event.id))
            check(source.runId == current.id && source.location == event.location && source.raw == event.raw && source.plan == event.plan)
            check(!dao.linked(current.id, source.id))
            dao.releaseBin(current.id)
            val row = source.secondReport(current.lastSeq + 1)
            dao.add(row)
            dao.advance(current.id, row.seq)
            row
        }
        scheduler.kick()
        return report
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
        // A delayed tap, capture callback or discard must never replace newer evidence.
        check(current.draftJson == run.draftJson)
        check(current.draft == null || draft == null || current.draft?.plan == draft.plan)
        check(dao.replaceDraft(run.id, run.draftJson, draft?.let { Json.encodeToString(it) }.orEmpty()) == 1)
        current.draft?.photos.orEmpty().filterNot { it in draft?.photos.orEmpty() }.forEach { photoFile(run, it.id).delete() }
    }

    suspend fun finish(run: ContainerRun) {
        db.withTransaction {
            active(run)
            check(dao.end(run.id) == 1)
            dao.releaseBin(run.id)
        }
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

internal fun ContainerRun.canResumeRegistration(fresh: InboundContainers): Boolean =
    ending && settled && !finished && token.isBlank() &&
        cycle == fresh.cycle && warehouse == fresh.warehouse && fresh.status != "completed" &&
        fresh.items.any { it.id == containerId && !it.settled }
