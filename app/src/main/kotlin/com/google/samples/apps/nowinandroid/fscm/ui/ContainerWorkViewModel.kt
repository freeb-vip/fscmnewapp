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

package com.google.samples.apps.nowinandroid.fscm.ui

import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.samples.apps.nowinandroid.R
import com.google.samples.apps.nowinandroid.fscm.data.ContainerBox
import com.google.samples.apps.nowinandroid.fscm.data.ContainerCatalog
import com.google.samples.apps.nowinandroid.fscm.data.ContainerDraft
import com.google.samples.apps.nowinandroid.fscm.data.ContainerEvent
import com.google.samples.apps.nowinandroid.fscm.data.ContainerInboundRepository
import com.google.samples.apps.nowinandroid.fscm.data.ContainerRun
import com.google.samples.apps.nowinandroid.fscm.data.ContainerScope
import com.google.samples.apps.nowinandroid.fscm.data.ContainerUploadFailure
import com.google.samples.apps.nowinandroid.fscm.data.ExceptionStep
import com.google.samples.apps.nowinandroid.fscm.data.InboundClientError
import com.google.samples.apps.nowinandroid.fscm.data.InboundClientException
import com.google.samples.apps.nowinandroid.fscm.data.InboundContainer
import com.google.samples.apps.nowinandroid.fscm.data.InboundContainers
import com.google.samples.apps.nowinandroid.fscm.data.OfflineRoutedSummary
import com.google.samples.apps.nowinandroid.fscm.data.OtherInboundOrder
import com.google.samples.apps.nowinandroid.fscm.data.OtherOrderScan
import com.google.samples.apps.nowinandroid.fscm.data.currentReceipts
import com.google.samples.apps.nowinandroid.fscm.device.ReceivingScanFeedback
import com.google.samples.apps.nowinandroid.fscm.device.ScannerManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

enum class ContainerTab { Scan, Recent, Collected, Missing, Exceptions, Extra, Upload, Processing, Review, Location, Move }

data class ContainerProgress(
    val receipts: Map<Long, ContainerEvent> = emptyMap(),
    val collected: List<ContainerBox> = emptyList(),
    val missing: List<ContainerBox> = emptyList(),
    val extra: List<ContainerBox> = emptyList(),
    val exceptions: List<ContainerBox> = emptyList(),
    val duplicateAttempts: List<ContainerEvent> = emptyList(),
    val linkedSources: Set<String> = emptySet(),
    val locationCounts: Map<String, Int> = emptyMap(),
    val processing: List<ContainerEvent> = emptyList(),
    val upload: List<ContainerEvent> = emptyList(),
    val review: List<ContainerEvent> = emptyList(),
) {
    // Count observations, including saved offline scans. Only approved cartons enter locationCounts.
    fun reviewsAt(location: String): Int = review.count {
        it.moveJson.isEmpty() && it.location.equals(location, ignoreCase = true)
    }
}

private fun ContainerCatalog.receivedBox(event: ContainerEvent): ContainerBox {
    val box = plans[event.plan] ?: ContainerBox(event.plan, label = event.raw, planned = !event.unplanned)
    return box.copy(location = event.location, operator = event.operator, scannedAt = event.at, unplanned = event.unplanned, reason = event.reason)
}

// Keep every observation individually selectable. A repeated code is not proof of one physical carton.
internal fun List<ContainerEvent>.reviewGroups(): List<List<ContainerEvent>> =
    groupBy { Triple(it.raw.ifBlank { it.id }, it.plan, it.reason) }.values.toList()

internal fun containerProgress(catalog: ContainerCatalog, events: List<ContainerEvent>): ContainerProgress {
    val linked = events.filter { it.source.isNotBlank() && (it.accepted || it.reason.isBlank()) }.mapTo(mutableSetOf()) { it.source }
    val received = catalog.boxes.filter { it.receivedHere }.associateBy { it.plan }.toMutableMap()
    val receipts = events.currentReceipts()
    receipts.forEach { event -> received[event.plan] = catalog.receivedBox(event) }
    return ContainerProgress(
        receipts = receipts.associateBy { it.plan },
        collected = received.values.toList(),
        missing = catalog.boxes.filter { it.planned && !it.received && it.plan !in received },
        extra = received.values.filter { it.unplanned },
        exceptions = received.values.filter { it.reason.isNotBlank() },
        duplicateAttempts = events.filter { it.status == "duplicate" },
        linkedSources = linked,
        locationCounts = received.values.groupingBy { it.location.trim().uppercase() }.eachCount(),
        processing = events.filter { it.processing },
        upload = events.filter { it.waitingUpload },
        review = events.filter { it.status == "review" && it.id !in linked },
    )
}

data class OrderChoice(
    val runId: String,
    val order: OtherInboundOrder?,
    val raw: String,
    val plan: Long,
    val location: String,
)

data class ContainerWorkState(
    val orderChoice: OrderChoice? = null,
    val acceptedOrders: Set<Long> = emptySet(),
    val uploadFailure: ContainerUploadFailure? = null,
    val info: InboundContainers? = null,
    val selected: InboundContainer? = null,
    val catalog: ContainerCatalog? = null,
    val run: ContainerRun? = null,
    val events: List<ContainerEvent> = emptyList(),
    val progress: ContainerProgress = ContainerProgress(),
    val routed: OfflineRoutedSummary = OfflineRoutedSummary(),
    val latest: ContainerEvent? = null,
    val tab: ContainerTab = ContainerTab.Scan,
    val reference: ContainerEvent? = null,
    val legacy: Boolean = false,
    val oldDraft: Boolean = false,
    val error: UiText? = null,
    val refreshing: Boolean = false,
    val stale: Boolean = false,
    val moveTarget: String = "",
    val savingMove: Boolean = false,
    val discardedScans: Set<String> = emptySet(),
    val nextLocation: Boolean = false,
    val editing: Boolean = false,
    val processingPhoto: Boolean = false,
) {
    fun toScanner(): ContainerWorkState = copy(
        editing = false,
        tab = ContainerTab.Scan,
        reference = null,
        moveTarget = "",
        error = null,
    )

    val active: Boolean get() = run != null && !run.ending && !run.finished && !run.settled && selected?.settled != true && info?.status != "completed"
}

// Publish the committed row with the success state, without replaying earlier moves.
// If Room won the race, keep its authoritative status (including a server rejection).
internal fun ContainerWorkState.withReceipt(row: ContainerEvent): ContainerWorkState {
    val current = run ?: return this
    val snapshot = catalog ?: return this
    if (row.runId != current.id || !row.accepted || row.seq <= (events.firstOrNull()?.seq ?: 0L)) return this
    val rows = listOf(row) + events
    val box = snapshot.receivedBox(row)
    val bin = row.location.trim().uppercase()
    val next = if (box.receivedHere || row.plan in progress.receipts) {
        // A catalog refresh can already contain the same physical carton.
        containerProgress(snapshot, rows)
    } else {
        progress.copy(
            receipts = progress.receipts + (row.plan to row),
            collected = listOf(box) + progress.collected,
            missing = if (box.planned) progress.missing.filterNot { it.plan == row.plan } else progress.missing,
            extra = if (row.unplanned) listOf(box) + progress.extra else progress.extra,
            exceptions = if (row.reason.isNotBlank()) listOf(box) + progress.exceptions else progress.exceptions,
            linkedSources = if (row.source.isNotBlank()) progress.linkedSources + row.source else progress.linkedSources,
            locationCounts = progress.locationCounts + (bin to ((progress.locationCounts[bin] ?: 0) + 1)),
            upload = if (row.waitingUpload) listOf(row) + progress.upload else progress.upload,
            review = if (row.source.isNotBlank()) progress.review.filterNot { it.id == row.source } else progress.review,
        )
    }
    val updatedRun = current.copy(
        lastSeq = row.seq,
        location = row.location,
        batchAfter = if (current.location == row.location) current.batchAfter else row.seq - 1,
        draftJson = if (row.reason.isNotBlank()) "" else current.draftJson,
    )
    return copy(run = updatedRun, events = rows, progress = next, routed = routed.copy(lastSeq = row.seq))
}

internal fun ContainerWorkState.afterDiscard(
    removed: String,
    active: ContainerRun,
    rows: List<ContainerEvent>,
): ContainerWorkState {
    if (run?.id != active.id) return this
    val last = rows.firstOrNull { it.editableScan && it.location == active.location }
    return copy(
        run = active,
        events = rows,
        progress = catalog?.let { containerProgress(it, rows) } ?: progress,
        latest = rows.firstOrNull { it.id == latest?.id } ?: last,
        routed = routed.copy(lastSeq = active.lastSeq),
        discardedScans = discardedScans + removed,
        reference = reference?.takeUnless { it.id == removed },
        error = null,
    )
}

// Room emits run and event queries independently. Do not mix different revisions
// or replace a committed local receipt with a delayed pre-commit emission.
internal fun ContainerWorkState.withSnapshot(
    active: ContainerRun,
    rows: List<ContainerEvent>,
    summary: OfflineRoutedSummary = routed.copy(lastSeq = active.lastSeq),
): ContainerWorkState {
    val current = run ?: return this
    if (current.id != active.id || active.lastSeq != summary.lastSeq || active.lastSeq != (rows.firstOrNull()?.seq ?: 0L)) return this
    // A committed transfer shortens this run while keeping the total local scan count.
    if (summary.total < routed.total || active.lastSeq + summary.total < current.lastSeq + routed.total) return this
    // Rerouting can lower the bin boundary. Reject stale snapshots after a local deletion.
    if (summary.total == routed.total && active.batchAfter < current.batchAfter) return this
    if (discardedScans.isNotEmpty() && rows.any { it.id in discardedScans }) return this
    if (events == rows) return if (current == active && routed == summary) this else copy(run = active, routed = summary)
    return copy(
        run = active,
        routed = summary,
        events = rows,
        progress = catalog?.let { containerProgress(it, rows) } ?: progress,
        latest = latest?.let { local -> rows.firstOrNull { it.id == local.id } ?: local.takeIf { summary.total == routed.total } },
    )
}

@HiltViewModel
class ContainerWorkViewModel @Inject constructor(
    private val repository: ContainerInboundRepository,
    private val feedback: ReceivingScanFeedback,
    private val scanner: ScannerManager,
) : ViewModel() {
    private val mutable = MutableStateFlow(ContainerWorkState())
    val state = mutable.asStateFlow()
    val scannerState = scanner.scannerState
    private val commands = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val queued = MutableStateFlow(0)

    // Count buffered and executing commands. Only background conversion waits.
    private fun enqueue(action: suspend () -> Unit) {
        queued.update { it + 1 }
        if (commands.trySend(action).isFailure) queued.update { it - 1 }
    }

    private var watching: Job? = null
    private var opening: Job? = null
    private var sessionId = 0L
    private var key: ContainerScope? = null

    @Volatile private var generation = 0L

    init {
        viewModelScope.launch {
            repository.uploadFailures.collect { failures ->
                mutable.update { it.copy(uploadFailure = failures[it.run?.id]) }
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            for (action in commands) {
                try {
                    action()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    feedback.failure()
                    mutable.update {
                        val reset = error is InboundClientException && error.reason == InboundClientError.RescanLocation
                        val current = if (reset && !it.editing) it.toScanner().copy(latest = null) else it
                        current.copy(savingMove = false, error = if (error is InboundClientException) error.inboundUiText() else UiText.Resource(R.string.cw_failed))
                    }
                } finally {
                    queued.update { it - 1 }
                }
            }
        }
    }

    fun load(id: Long, force: Boolean = false) {
        if (sessionId != id) {
            generation++
            watching?.cancel()
            mutable.value = ContainerWorkState()
        }
        sessionId = id
        opening?.cancel()
        opening = viewModelScope.launch(Dispatchers.IO) {
            mutable.update { it.copy(refreshing = true, stale = false) }
            try {
                val scope = repository.scope(id)
                key = scope
                val oldDraft = repository.hasOldDraft(scope)
                val cached = repository.containers(scope, false)
                val wasOpen = state.value.selected != null
                mutable.update { it.copy(oldDraft = oldDraft, info = cached ?: it.info) }
                launch { runCatching { repository.references(force) }.onFailure { if (key == scope) mutable.update { it.copy(stale = true) } } }
                (cached ?: state.value.info)?.let { info -> launch { prepareOwners(scope, info.warehouse, force) } }
                cached?.items?.singleOrNull()?.let { if (state.value.selected == null) select(it) }
                val fresh = repository.containers(scope, true)
                if (sessionId != id || fresh == null) return@launch
                if (cached?.warehouse != fresh.warehouse) launch { prepareOwners(scope, fresh.warehouse, force) }
                val changed = state.value.info?.cycle != fresh.cycle
                mutable.update { it.copy(info = fresh, legacy = fresh.items.isEmpty()) }
                val current = state.value.selected
                if (current == null) {
                    fresh.items.singleOrNull()?.let(::select)
                } else {
                    if (fresh.items.none { it.id == current.id }) switchContainer()
                    fresh.items.find { it.id == current.id }?.let { selected ->
                        mutable.update { it.copy(selected = selected) }
                        if (changed || state.value.run == null && force) {
                            select(selected)
                        } else if (wasOpen && (force || state.value.run != null)) {
                            refreshCatalog(scope, selected, fresh.cycle, generation)
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (sessionId == id) {
                    mutable.update {
                        it.copy(stale = true)
                    }
                }
            } finally {
                if (sessionId == id) mutable.update { it.copy(refreshing = false) }
            }
        }
    }

    private suspend fun prepareOwners(scope: ContainerScope, warehouse: String, force: Boolean) {
        try {
            repository.prepareOwners(scope, warehouse, force)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (key == scope) mutable.update { it.copy(stale = true) }
        }
    }

    fun switchContainer() {
        generation++
        watching?.cancel()
        mutable.update { ContainerWorkState(info = it.info, oldDraft = it.oldDraft) }
    }

    fun select(container: InboundContainer) {
        val scope = key ?: return
        val info = state.value.info ?: return
        val revision = ++generation
        watching?.cancel()
        mutable.update { ContainerWorkState(info = info, selected = container, oldDraft = it.oldDraft, refreshing = true) }
        watching = viewModelScope.launch(Dispatchers.IO) {
            try {
                val run = repository.open(scope, info, container)
                val catalog = repository.catalog(scope, container.id, info.cycle, false)
                if (generation != revision) return@launch
                mutable.update { it.copy(run = run, catalog = catalog, uploadFailure = repository.uploadFailures.value[run.id], progress = catalog?.let { snapshot -> containerProgress(snapshot, emptyList()) } ?: it.progress) }
                // Offline catalog() would decode the same complete cache twice.
                if (repository.isOffline()) {
                    if (generation == revision) mutable.update { it.copy(refreshing = false) }
                } else {
                    launch { refreshCatalog(scope, container, info.cycle, revision) }
                }
                combine(repository.watch(run.id), repository.events(run.id), repository.routed(run.id)) { active, events, summary ->
                    Triple(active, events, summary)
                }.conflate().collect { (active, events, summary) ->
                    if (generation != revision || active == null) return@collect
                    if (active.lastSeq != summary.lastSeq || active.lastSeq != (events.firstOrNull()?.seq ?: 0L)) return@collect
                    val before = state.value
                    val lost = if (active.lastSeq >= (before.run?.lastSeq ?: 0L) && events != before.events) {
                        val provisional = before.events.filter { it.pending && it.accepted }.mapTo(mutableSetOf()) { it.id }
                        events.firstOrNull { row -> !row.pending && (row.status == "duplicate" || row.status == "review") && row.id in provisional }
                    } else {
                        null
                    }
                    mutable.update { current ->
                        val next = current.withSnapshot(active, events, summary)
                        if (lost != null && next !== current) next.copy(latest = lost) else next
                    }
                    if (lost != null) feedback.failure()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (generation == revision) mutable.update { it.copy(stale = true, refreshing = false) }
            }
        }
    }

    private suspend fun refreshCatalog(scope: ContainerScope, container: InboundContainer, cycle: Long, revision: Long) {
        try {
            val catalog = repository.catalog(scope, container.id, cycle, true) {
                if (queued.value != 0) queued.first { it == 0 }
            }
            if (catalog != null && generation == revision) {
                mutable.update {
                    it.copy(catalog = catalog, progress = containerProgress(catalog, it.events))
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (generation == revision) mutable.update { it.copy(stale = true) }
        } finally {
            if (generation == revision) mutable.update { it.copy(refreshing = false) }
        }
    }

    fun register(owner: LifecycleOwner, onScan: (String) -> Unit) {
        scanner.pushOnScanListener(onScan)
        scanner.register(owner)
    }

    fun unregister() = scanner.popOnScanListener()

    fun clearOrderChoice() {
        mutable.update { it.copy(orderChoice = null) }
    }

    fun leaveOrder() {
        mutable.update { it.copy(orderChoice = null, acceptedOrders = emptySet()) }
    }

    fun continueHere(choice: OrderChoice) {
        val current = state.value
        if (current.orderChoice != choice || current.run?.id != choice.runId || !current.active) return
        if (mutable.compareAndSet(current, current.copy(orderChoice = null))) scan(choice.raw, choice)
    }

    fun scan(code: String) = scan(code, null)

    private fun scan(code: String, choice: OrderChoice?) {
        val snapshot = state.value
        val run = snapshot.run ?: return
        val catalog = snapshot.catalog ?: return
        if (code.isBlank() || !snapshot.active || snapshot.savingMove || snapshot.orderChoice != null) return
        val step = if (snapshot.editing) run.draft?.step else null
        if (snapshot.processingPhoto || snapshot.editing && step != ExceptionStep.Link && step != ExceptionStep.Location) return
        if (step == ExceptionStep.Location) {
            enqueue {
                val active = state.value
                if (!active.editing || active.run?.id != run.id || active.run.draftJson != run.draftJson) return@enqueue
                val saved = repository.scanDraftLocation(run, code)
                // Publish immediately after commit. The Room observer also refreshes the full catalog.
                mutable.update {
                    val current = it.run
                    when {
                        current?.id != run.id -> it
                        current.draftJson == run.draftJson -> it.copy(run = current.copy(draftJson = saved), error = null)
                        current.draftJson == saved -> it.copy(error = null)
                        else -> it
                    }
                }
                feedback.success()
            }
            return
        }
        if (snapshot.tab == ContainerTab.Move) {
            mutable.update { it.copy(moveTarget = "", error = null) }
            enqueue {
                if (state.value.tab != ContainerTab.Move || state.value.run?.id != run.id) return@enqueue
                if (code.trim().equals(run.location, true)) {
                    mutable.update { it.copy(moveTarget = "", error = UiText.Resource(R.string.inbound_same_location)) }
                    feedback.failure()
                    return@enqueue
                }
                val target = repository.moveTarget(run, code)
                mutable.update {
                    if (it.tab == ContainerTab.Move && it.run?.id == run.id) it.copy(moveTarget = target, error = null) else it
                }
                feedback.success()
            }
            return
        }
        enqueue {
            val active = state.value
            if (active.run?.id != run.id || active.orderChoice != null || !active.active) return@enqueue
            val accepted = choice?.order?.let { active.acceptedOrders + it.sessionId } ?: active.acceptedOrders
            val row = try {
                repository.capture(
                    run,
                    catalog,
                    code,
                    snapshot.editing,
                    step == ExceptionStep.Link,
                    acceptedOrders = accepted,
                    expectedPlan = choice?.plan,
                    expectedLocation = choice?.location,
                )
            } catch (warning: OtherOrderScan) {
                mutable.update {
                    if (it.run?.id != run.id) {
                        it
                    } else {
                        it.copy(
                            orderChoice = OrderChoice(run.id, warning.order, code, warning.plan, warning.location),
                            error = null,
                        )
                    }
                }
                feedback.failure()
                return@enqueue
            }
            mutable.update { current ->
                if (current.run?.id != run.id) return@update current
                val latest = row?.let { event -> current.events.firstOrNull { it.id == event.id } ?: event }
                val next = if (row?.accepted == true) current.withReceipt(row) else current
                next.copy(acceptedOrders = accepted, latest = latest, nextLocation = false, error = null, tab = if (current.editing) current.tab else ContainerTab.Scan)
            }
            if (row != null && !row.accepted) feedback.failure() else feedback.success()
        }
    }

    // Leaving a step keeps its draft. Only the explicit stop button discards it.
    fun returnToScan(): Boolean {
        val current = state.value
        if (!current.editing && (current.tab == ContainerTab.Scan || !current.active)) return false
        if (!current.savingMove) mutable.update { it.toScanner() }
        return true
    }

    fun tab(tab: ContainerTab, reference: ContainerEvent? = null) {
        mutable.update { if (it.savingMove) it else it.copy(tab = tab, reference = reference, moveTarget = "", error = null) }
    }

    fun reportSecond(event: ContainerEvent) {
        val snapshot = state.value
        val run = snapshot.run ?: return
        if (!snapshot.active || !event.canReportSecond || event.id in snapshot.progress.linkedSources) return
        enqueue {
            val row = repository.reportSecond(run, event)
            mutable.update {
                if (it.run?.id == run.id) it.copy(tab = ContainerTab.Scan, latest = row, error = null) else it
            }
        }
    }

    fun move(ids: Set<String>) {
        val snapshot = state.value
        val run = snapshot.run ?: return
        if (!snapshot.active || snapshot.tab != ContainerTab.Move || snapshot.moveTarget.isBlank() || ids.isEmpty() || snapshot.savingMove) return
        mutable.update { it.copy(savingMove = true) }
        enqueue {
            val row = repository.move(run, ids, snapshot.moveTarget)
            mutable.update {
                if (it.run?.id == run.id) it.copy(tab = ContainerTab.Scan, latest = row, moveTarget = "", savingMove = false, error = null) else it
            }
            feedback.success()
        }
    }

    fun draft(draft: ContainerDraft?) {
        val snapshot = state.value
        val run = snapshot.run ?: return
        if (!snapshot.active || snapshot.processingPhoto) return
        if (!snapshot.editing && run.draft != null && draft != null) {
            edit(true)
            return
        }
        enqueue {
            repository.saveDraft(run, draft)
            mutable.update {
                when {
                    it.run?.id != run.id -> it
                    draft == null -> it.copy(run = it.run.copy(draftJson = ""), editing = false, error = null)
                    else -> it.copy(run = it.run.copy(draftJson = kotlinx.serialization.json.Json.encodeToString(draft)), editing = true, error = null)
                }
            }
        }
    }

    fun edit(open: Boolean) {
        mutable.update { it.copy(editing = open, error = null) }
    }

    fun cameraFile(run: ContainerRun) = repository.cameraFile(run)
    fun photo(run: ContainerRun, id: String) = repository.photoFile(run, id)

    fun attach(run: ContainerRun, role: String, file: File) {
        mutable.update { it.copy(processingPhoto = true) }
        enqueue {
            try {
                repository.attach(run, role, file)
            } finally {
                mutable.update { it.copy(processingPhoto = false) }
            }
        }
    }

    fun confirm() {
        val snapshot = state.value
        val run = snapshot.run ?: return
        val catalog = snapshot.catalog ?: return
        if (!snapshot.editing || run.draft?.complete != true || snapshot.processingPhoto) return
        enqueue {
            val active = state.value
            if (!active.editing || active.run?.id != run.id || active.run.draftJson != run.draftJson) return@enqueue
            val row = requireNotNull(repository.capture(run, catalog, "", confirm = true))
            mutable.update {
                val current = it.run
                if (current?.id != run.id) {
                    it
                } else {
                    it.withReceipt(row).copy(
                        latest = it.events.firstOrNull { event -> event.id == row.id } ?: row,
                        editing = false,
                        tab = ContainerTab.Scan,
                        reference = null,
                        error = null,
                    )
                }
            }
            feedback.success()
        }
    }

    fun completeLocation() {
        val snapshot = state.value
        val run = snapshot.run ?: return
        if (!snapshot.active || run.location.isBlank() || snapshot.editing || snapshot.savingMove) return
        enqueue {
            if (state.value.run?.id != run.id) return@enqueue
            val updated = repository.completeLocation(run)
            mutable.update {
                if (it.run?.id != run.id) it else it.toScanner().copy(run = updated, latest = null, nextLocation = true)
            }
            feedback.success()
        }
    }

    fun discardScan(event: ContainerEvent) {
        val snapshot = state.value
        val run = snapshot.run ?: return
        if (!snapshot.active || !event.editableScan || snapshot.editing || snapshot.savingMove) return
        enqueue {
            if (state.value.run?.id != run.id) return@enqueue
            val change = repository.discardScan(run, event)
            mutable.update {
                when {
                    it.run?.id != run.id -> it
                    change == null -> it.copy(error = UiText.Resource(R.string.cw_delete_unavailable))
                    else -> it.afterDiscard(event.id, change.first, change.second)
                }
            }
            if (change == null) feedback.failure() else feedback.success()
        }
    }

    fun uploadNow(onComplete: () -> Unit) {
        val run = state.value.run ?: return
        // Drain scanner commands and commit the open bin before leaving the page.
        enqueue {
            repository.uploadNow(run)
            withContext(Dispatchers.Main.immediate) {
                if (state.value.run?.id == run.id) onComplete()
            }
        }
    }

    fun finish() {
        val run = state.value.run ?: return
        enqueue { repository.finish(run) }
    }

    fun refresh() {
        repository.sync()
        load(sessionId, true)
    }

    fun cameraError() = mutable.update { it.copy(error = UiText.Resource(R.string.pda_camera_permission)) }
}
