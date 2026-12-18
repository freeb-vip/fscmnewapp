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
import com.google.samples.apps.nowinandroid.fscm.data.ExceptionStep
import com.google.samples.apps.nowinandroid.fscm.data.InboundClientException
import com.google.samples.apps.nowinandroid.fscm.data.InboundContainer
import com.google.samples.apps.nowinandroid.fscm.data.InboundContainers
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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

enum class ContainerTab { Scan, Recent, Collected, Missing, Exceptions, Extra, Upload, Review, Location, Move }

data class ContainerProgress(
    val receipts: Map<Long, ContainerEvent> = emptyMap(),
    val collected: List<ContainerBox> = emptyList(),
    val missing: List<ContainerBox> = emptyList(),
    val extra: List<ContainerBox> = emptyList(),
    val exceptions: List<ContainerBox> = emptyList(),
    val duplicateAttempts: List<ContainerEvent> = emptyList(),
    val linkedSources: Set<String> = emptySet(),
    val locationCounts: Map<String, Int> = emptyMap(),
    val upload: List<ContainerEvent> = emptyList(),
    val review: List<ContainerEvent> = emptyList(),
)

internal fun containerProgress(catalog: ContainerCatalog, events: List<ContainerEvent>): ContainerProgress {
    val linked = events.filter { it.accepted && it.source.isNotBlank() }.mapTo(mutableSetOf()) { it.source }
    val received = catalog.boxes.filter { it.receivedHere }.associateBy { it.plan }.toMutableMap()
    val receipts = events.currentReceipts()
    receipts.forEach { event ->
        val box = catalog.plans[event.plan] ?: ContainerBox(event.plan, label = event.raw, planned = !event.unplanned)
        received[event.plan] = box.copy(location = event.location, operator = event.operator, scannedAt = event.at, unplanned = event.unplanned, reason = event.reason)
    }
    return ContainerProgress(
        receipts = receipts.associateBy { it.plan },
        collected = received.values.toList(),
        missing = catalog.boxes.filter { it.planned && !it.receivedHere && it.plan !in received },
        extra = received.values.filter { it.unplanned },
        exceptions = received.values.filter { it.reason.isNotBlank() },
        duplicateAttempts = events.filter { it.status == "duplicate" },
        linkedSources = linked,
        locationCounts = received.values.groupingBy { it.location.trim().uppercase() }.eachCount(),
        upload = events.filter { it.pending || it.photoPending },
        review = events.filter { it.status == "review" && it.id !in linked },
    )
}

data class ContainerWorkState(
    val info: InboundContainers? = null,
    val selected: InboundContainer? = null,
    val catalog: ContainerCatalog? = null,
    val run: ContainerRun? = null,
    val events: List<ContainerEvent> = emptyList(),
    val progress: ContainerProgress = ContainerProgress(),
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
    val editing: Boolean = false,
    val processingPhoto: Boolean = false,
) {
    val active: Boolean get() = run != null && !run.ending && !run.finished && !run.settled && selected?.settled != true && info?.status != "completed"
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
    private var watching: Job? = null
    private var opening: Job? = null
    private var sessionId = 0L
    private var key: ContainerScope? = null

    @Volatile private var generation = 0L

    init {
        viewModelScope.launch(Dispatchers.IO) {
            for (action in commands) {
                try {
                    action()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    feedback.failure()
                    mutable.update {
                        it.copy(savingMove = false, error = if (error is InboundClientException) error.inboundUiText() else UiText.Resource(R.string.cw_failed))
                    }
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
                cached?.items?.singleOrNull()?.let { if (state.value.selected == null) select(it) }
                val fresh = repository.containers(scope, true)
                if (sessionId != id || fresh == null) return@launch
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
                mutable.update { it.copy(run = run, catalog = catalog, progress = catalog?.let { snapshot -> containerProgress(snapshot, emptyList()) } ?: it.progress) }
                launch { refreshCatalog(scope, container, info.cycle, revision) }
                combine(repository.watch(run.id), repository.events(run.id)) { active, events -> active to events }
                    .conflate().collect { (active, events) ->
                        if (generation != revision || active == null) return@collect
                        val provisional = state.value.events.filter { it.pending && it.status != "duplicate" }.mapTo(mutableSetOf()) { it.id }
                        val lost = events.firstOrNull { row -> !row.pending && row.status == "duplicate" && row.id in provisional }
                        if (lost != null) feedback.failure()
                        mutable.update { current ->
                            if (current.run?.id != run.id) {
                                current
                            } else {
                                current.copy(
                                    run = active,
                                    events = events,
                                    progress = current.catalog?.let { containerProgress(it, events) } ?: current.progress,
                                    latest = lost ?: current.latest?.let { local -> events.firstOrNull { it.id == local.id } ?: local },
                                )
                            }
                        }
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
            val catalog = repository.catalog(scope, container.id, cycle, true)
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

    fun register(owner: LifecycleOwner, enabled: () -> Boolean) {
        scanner.pushOnScanListener { code -> if (enabled()) scan(code) }
        scanner.register(owner)
    }

    fun unregister() = scanner.popOnScanListener()

    fun scan(code: String) {
        val snapshot = state.value
        val run = snapshot.run ?: return
        val catalog = snapshot.catalog ?: return
        if (code.isBlank() || !snapshot.active || snapshot.savingMove) return
        val step = if (snapshot.editing) run.draft?.step else null
        if (snapshot.processingPhoto || snapshot.editing && step != ExceptionStep.Link && step != ExceptionStep.Location) return
        if (step == ExceptionStep.Location) {
            commands.trySend {
                val active = state.value
                if (!active.editing || active.run?.id != run.id || active.run.draftJson != run.draftJson) return@trySend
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
            commands.trySend {
                if (state.value.tab != ContainerTab.Move || state.value.run?.id != run.id) return@trySend
                if (code.trim().equals(run.location, true)) {
                    mutable.update { it.copy(moveTarget = "", error = UiText.Resource(R.string.inbound_same_location)) }
                    feedback.failure()
                    return@trySend
                }
                val target = repository.moveTarget(run, code)
                mutable.update {
                    if (it.tab == ContainerTab.Move && it.run?.id == run.id) it.copy(moveTarget = target, error = null) else it
                }
                feedback.success()
            }
            return
        }
        commands.trySend {
            val row = repository.capture(run, catalog, code, snapshot.editing, step == ExceptionStep.Link)
            if (row?.status == "duplicate") feedback.failure() else feedback.success()
            if (state.value.run?.id == run.id) {
                mutable.update { current ->
                    val latest = row?.let { event -> current.events.firstOrNull { it.id == event.id } ?: event }
                    current.copy(latest = latest, error = null, tab = if (current.editing) current.tab else ContainerTab.Scan)
                }
            }
        }
    }

    fun tab(tab: ContainerTab, reference: ContainerEvent? = null) {
        mutable.update { if (it.savingMove) it else it.copy(tab = tab, reference = reference, moveTarget = "", error = null) }
    }

    fun move(ids: Set<String>) {
        val snapshot = state.value
        val run = snapshot.run ?: return
        if (!snapshot.active || snapshot.tab != ContainerTab.Move || snapshot.moveTarget.isBlank() || ids.isEmpty() || snapshot.savingMove) return
        mutable.update { it.copy(savingMove = true) }
        commands.trySend {
            val row = repository.move(run, ids, snapshot.moveTarget)
            mutable.update {
                if (it.run?.id == run.id) it.copy(tab = ContainerTab.Scan, latest = row, moveTarget = "", savingMove = false, error = null) else it
            }
            feedback.success()
        }
    }

    fun draft(draft: ContainerDraft?) {
        val run = state.value.run ?: return
        commands.trySend {
            repository.saveDraft(run, draft)
            if (state.value.run?.id == run.id) mutable.update { it.copy(editing = draft != null, error = null) }
        }
    }

    fun edit(open: Boolean) {
        mutable.update { it.copy(editing = open, error = null) }
    }

    fun cameraFile(run: ContainerRun) = repository.cameraFile(run)
    fun photo(run: ContainerRun, id: String) = repository.photoFile(run, id)

    fun attach(run: ContainerRun, role: String, file: File) {
        mutable.update { it.copy(processingPhoto = true) }
        commands.trySend {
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
        commands.trySend {
            val active = state.value
            if (!active.editing || active.run?.id != run.id || active.run.draftJson != run.draftJson) return@trySend
            val row = requireNotNull(repository.capture(run, catalog, "", confirm = true))
            mutable.update {
                val current = it.run
                if (current?.id != run.id) {
                    it
                } else {
                    it.copy(
                        run = current.copy(location = row.location, draftJson = ""),
                        latest = row,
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

    fun finish() {
        val run = state.value.run ?: return
        commands.trySend { repository.finish(run) }
    }

    fun refresh() {
        repository.sync()
        load(sessionId, true)
    }

    fun cameraError() = mutable.update { it.copy(error = UiText.Resource(R.string.pda_camera_permission)) }
}
