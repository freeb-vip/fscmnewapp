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

import android.Manifest
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreInterceptKeyBeforeSoftKeyboard
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.samples.apps.nowinandroid.R
import com.google.samples.apps.nowinandroid.core.designsystem.component.NiaTab
import com.google.samples.apps.nowinandroid.core.designsystem.component.NiaTabRow
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmBrandDeep
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmBrandMain
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmBrandSoft
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmDangerInk
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmInkSoft
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmInkStrong
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmPageTop
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmStrokeSoft
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmSuccessInk
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmWarningInk
import com.google.samples.apps.nowinandroid.core.ui.BarcodeScanner
import com.google.samples.apps.nowinandroid.fscm.data.InboundDraftBoxDetail
import com.google.samples.apps.nowinandroid.fscm.data.InboundItemStatus
import com.google.samples.apps.nowinandroid.fscm.data.InboundSessionStatus
import com.google.samples.apps.nowinandroid.fscm.data.InboundSessionSummary
import com.google.samples.apps.nowinandroid.fscm.data.InboundWorkspace
import com.google.samples.apps.nowinandroid.fscm.data.LocalInboundItemEntity
import com.google.samples.apps.nowinandroid.fscm.data.LocalInboundSnapshotEntity
import com.google.samples.apps.nowinandroid.fscm.data.ReceivingProductBusiness
import com.google.samples.apps.nowinandroid.fscm.data.calculateInboundDraftMetrics
import com.google.samples.apps.nowinandroid.fscm.data.canStartInboundBatch
import com.google.samples.apps.nowinandroid.fscm.data.collectionBoxes
import com.google.samples.apps.nowinandroid.fscm.device.ScannerInputMode
import com.google.samples.apps.nowinandroid.fscm.ui.components.FscmCard
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.google.samples.apps.nowinandroid.fscm.ui.ScanAwareAlertDialog as AlertDialog
import com.google.samples.apps.nowinandroid.fscm.ui.ScanAwareDialog as Dialog

@Composable
fun InboundSessionListScreen(
    onOpenSession: (Long) -> Unit,
    viewModel: InboundSessionListViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(viewModel) { viewModel.load() }
    InboundTaskList(state, viewModel::setQuery, viewModel::setFilter, viewModel::load, onOpenSession)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InboundTaskList(
    state: InboundSessionListUiState,
    onQuery: (String) -> Unit,
    onFilter: (InboundSessionFilter) -> Unit,
    onRefresh: () -> Unit,
    onOpenSession: (Long) -> Unit,
) {
    val visible = state.visibleSessions
    val list = rememberLazyListState()
    LaunchedEffect(state.query, state.filter) { list.scrollToItem(0) }
    Column(Modifier.fillMaxSize().background(FscmPageTop)) {
        PrimaryTabRow(selectedTabIndex = state.filter.ordinal) {
            InboundSessionFilter.entries.forEach { filter ->
                val count = filterInboundSessions(state.sessions, filter, state.query).size
                val label = if (filter == InboundSessionFilter.Active) R.string.inbound_status_active else R.string.inbound_status_complete
                Tab(
                    selected = state.filter == filter,
                    onClick = { onFilter(filter) },
                    text = { Text("${stringResource(label)} ($count)") },
                )
            }
        }
        BusinessSearchField(
            state.query,
            stringResource(R.string.inbound_find_task),
            onQuery,
            onSearch = { onQuery(state.query.trim()) },
            onClear = { onQuery("") },
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        )
        if (state.preparingOffline) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(stringResource(R.string.inbound_preparing_offline_data), style = MaterialTheme.typography.bodySmall, color = FscmInkSoft, modifier = Modifier.padding(horizontal = 12.dp))
        }
        PullToRefreshBox(isRefreshing = state.loading, onRefresh = onRefresh, modifier = Modifier.weight(1f)) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = list,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                state.error?.let { error -> item { BusinessEmpty(error.resolve(), onRefresh) } }
                if (!state.loading && visible.isEmpty() && state.error == null) {
                    item {
                        InboundEmpty(
                            stringResource(
                                when {
                                    state.query.isNotBlank() -> R.string.inbound_no_matches
                                    state.filter == InboundSessionFilter.Active -> R.string.inbound_no_active_sessions
                                    else -> R.string.inbound_no_completed_sessions
                                },
                            ),
                        )
                    }
                }
                items(visible, key = { it.sessionId }) { session ->
                    InboundSessionCard(session) { onOpenSession(session.sessionId) }
                }
            }
        }
    }
}

@Composable
private fun InboundSessionCard(session: InboundSessionSummary, onClick: () -> Unit) {
    val done = session.inboundedCount + session.localAssignedCount
    val status = if (session.isEffectivelyComplete()) InboundSessionStatus.Complete.value else session.status
    FscmCard(Modifier.fillMaxWidth(), padding = 12, spacing = 6, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                session.consolidationOrderCode.ifBlank { session.sessionCode },
                color = FscmBrandDeep,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            Box(Modifier.widthIn(max = 116.dp)) { InboundStatusPill(status) }
        }
        if (session.consolidationOrderName.isNotBlank()) {
            Text(session.consolidationOrderName, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        val warehouse = session.warehouseName.ifBlank { session.warehouseCode }
        val order = if (session.consolidationOrderCode.isNotBlank()) stringResource(R.string.inbound_session_label, session.sessionCode) else ""
        Text(listOf(warehouse, order).filter(String::isNotBlank).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = FscmInkSoft)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.inbound_left_count, session.remainingCount), modifier = Modifier.weight(1f), fontWeight = FontWeight.Bold, color = if (session.remainingCount == 0) FscmSuccessInk else FscmBrandDeep)
            Text(stringResource(R.string.inbound_collected_ratio, done, session.totalCount), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = FscmInkSoft, textAlign = TextAlign.End)
        }
        LinearProgressIndicator(
            progress = { progressPercentage(session.totalCount, done) / 100f },
            modifier = Modifier.fillMaxWidth(),
            color = if (session.isEffectivelyComplete()) FscmSuccessInk else FscmBrandMain,
            trackColor = FscmBrandSoft,
        )
        if (!session.snapshotComplete) Text(stringResource(R.string.inbound_snapshot_not_ready), color = FscmWarningInk, style = MaterialTheme.typography.bodySmall)
        if (!session.locationCacheComplete) Text(stringResource(R.string.inbound_location_cache_not_ready), color = FscmWarningInk, style = MaterialTheme.typography.bodySmall)
        if (session.pendingCount + session.conflictCount + session.rejectedCount > 0) {
            Text(
                if (session.conflictCount + session.rejectedCount > 0) stringResource(R.string.inbound_sync_counts, session.pendingCount, session.conflictCount, session.rejectedCount) else stringResource(R.string.inbound_sync_queue, session.pendingCount),
                color = FscmWarningInk,
                style = MaterialTheme.typography.bodySmall,
            )
        } else if (session.snapshotComplete && session.locationCacheComplete) {
            Text(stringResource(R.string.inbound_offline_ready), color = FscmSuccessInk, style = MaterialTheme.typography.bodySmall)
        }
        if (session.exceptionCount > 0) Text(stringResource(R.string.inbound_center_exception_count, session.exceptionCount), color = FscmDangerInk, style = MaterialTheme.typography.bodySmall)
        if (session.rebindableCount > 0) Text(stringResource(R.string.inbound_virtual_rebind_available, session.rebindableCount), color = FscmWarningInk, style = MaterialTheme.typography.bodySmall)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InboundSessionScreen(
    sessionId: Long,
    viewModel: InboundSessionViewModel = hiltViewModel(),
) {
    val crossOrderTasks by viewModel.crossOrder.tasks.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    var menuOpen by remember(sessionId) { mutableStateOf(false) }
    var purchaseOpen by remember(sessionId) { mutableStateOf(false) }
    val queueOpen by viewModel.crossOrder.queueOpen.collectAsStateWithLifecycle()
    val reviewing by viewModel.crossOrder.review.collectAsStateWithLifecycle()
    val selected by viewModel.crossOrder.selected.collectAsStateWithLifecycle()
    val busy by viewModel.crossOrder.busy.collectAsStateWithLifecycle()
    val canScan = state.acceptsInboundScan() && !purchaseOpen && !menuOpen && !state.cameraOpen && !queueOpen && reviewing == null && selected == null && !busy
    val scannerEnabled by rememberUpdatedState(canScan)
    ScannerInputScope(canScan)
    val scannerState by viewModel.scannerState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val input = rememberSaveable(sessionId, state.workspace?.draftBatch?.id) { mutableStateOf("") }
    val editInput: (String) -> Unit = { value -> handleInboundKeyboardInput(input, value, value.hasScanTerminator(), viewModel::scan) }
    val submitInput = { handleInboundKeyboardInput(input, input.value, true, viewModel::scan) }

    LaunchedEffect(sessionId) { viewModel.load(sessionId) }
    LaunchedEffect(state.cameraResumeToken, state.changingLocation) { input.value = "" }
    DisposableEffect(lifecycleOwner, viewModel) {
        viewModel.registerScanner(lifecycleOwner) { scannerEnabled }
        onDispose(viewModel::unregisterScanner)
    }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) viewModel.openCamera() else viewModel.cameraDenied()
    }
    val openCamera = {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            viewModel.openCamera()
        } else {
            cameraPermission.launch(Manifest.permission.CAMERA)
        }
    }

    val workspace = state.workspace
    val collection = remember(workspace) { workspace?.collectionBoxes.orEmpty() }
    val summary = workspace?.summary?.let { original ->
        if (!original.snapshotComplete) {
            original
        } else {
            original.copy(
                totalCount = collection.count { it.eligible },
                inboundedCount = collection.count { it.collected },
                centerPendingCount = collection.count { it.eligible && !it.collected },
                exceptionCount = collection.count { it.exception },
            )
        }
    }
    val draftBatch = workspace?.draftBatch
    if (summary == null) {
        Column(Modifier.fillMaxSize().background(FscmPageTop)) {
            if (state.loading) InboundLoading()
            state.error?.let { error -> BusinessEmpty(error.resolve()) { viewModel.load(sessionId) } }
        }
    } else {
        InboundStation(
            state = state,
            summary = summary,
            crossOrderCount = crossOrderTasks.count { it.batchId == draftBatch?.id },
            input = input.value,
            broadcastMode = scannerState.effectiveMode == ScannerInputMode.IntentBroadcast,
            enabled = canScan && !state.changingLocation,
            onValueChange = editInput,
            onSubmit = submitInput,
            onCamera = openCamera,
            onFinish = viewModel::requestFinish,
            onRequestCancel = viewModel::requestCancelDraft,
            onChangeLocation = viewModel::requestChangeLocation,
            onMenuChange = { menuOpen = it },
            onRemove = { viewModel.requestRemoveBox(it) },
            onSyncPanel = { viewModel.setSyncPanel(true) },
            onRefresh = viewModel::manualSync,
            onDismissNotice = viewModel::consumeNotice,
            crossOrders = { CrossOrderReceivingPanel(viewModel.crossOrder, compact = true) },
            overview = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    FscmProgressOverview(
                        title = stringResource(R.string.inbound_progress_title),
                        totalLabel = stringResource(R.string.inbound_total),
                        pendingLabel = stringResource(R.string.collection_uncollected),
                        completedLabel = stringResource(R.string.collection_collected),
                        exceptionLabel = stringResource(R.string.inbound_metric_exception),
                        metrics = inboundProgress(summary),
                        onPendingClick = viewModel::openPendingBoxes,
                        onCompletedClick = viewModel::openCompletedBoxes,
                        onExceptionClick = viewModel::openIssues,
                    )
                    Text(stringResource(R.string.collection_center_count, collection.count { it.centerConfirmed }), color = FscmInkSoft, style = MaterialTheme.typography.bodySmall)
                    val drafts = collection.count { it.draft }
                    if (drafts > 0) Text(stringResource(R.string.collection_draft_count, drafts), color = FscmWarningInk)
                    PurchaseReceivingCard(sessionId) { purchaseOpen = it }
                }
            },
        )
        if (state.syncPanelOpen) {
            ModalBottomSheet(onDismissRequest = { viewModel.setSyncPanel(false) }) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    InboundSyncBand(
                        summary = summary,
                        submitting = state.syncing || state.backgroundSyncing,
                        refreshingSnapshot = state.refreshingSnapshot,
                        syncProcessed = state.syncProcessed,
                        syncTotal = state.syncTotal,
                        onSync = {
                            viewModel.setSyncPanel(false)
                            viewModel.manualSync()
                        },
                        onOpenDetails = viewModel::openSyncDetails,
                    )
                    InboundSyncStatus(state, viewModel::updateOfflineReferences)
                    if (state.referenceSyncing) InboundNotice(stringResource(R.string.inbound_reference_syncing), false)
                    if (state.referenceSyncErrors.isNotEmpty()) InboundNotice(state.referenceSyncErrors.joinToString("\n"), true)
                }
            }
        }
        state.boxToRemove?.let { id ->
            val box = workspace.draftItems.firstOrNull { it.requestId == id }
            if (box == null) {
                LaunchedEffect(id) { viewModel.requestRemoveBox(null) }
            } else {
                InboundRemoveDialog(box.labelCode, viewModel::confirmRemoveBox) { viewModel.requestRemoveBox(null) }
            }
        }
    }

    state.pendingRebind?.let { pending ->
        AlertDialog(
            modifier = Modifier.blockScanSuffix(),
            onDismissRequest = viewModel::dismissRebind,
            title = { Text(stringResource(R.string.inbound_rebind_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.inbound_rebind_confirmation,
                        pending.confirmation.labelCode,
                        pending.confirmation.sourceLocationCode,
                        pending.confirmation.targetLocationCode,
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = viewModel::confirmRebind, enabled = !state.submitting) {
                    Text(stringResource(R.string.inbound_rebind_confirm), color = FscmDangerInk)
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissRebind) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }

    if (state.changingLocation && workspace != null && draftBatch != null) {
        ModalBottomSheet(onDismissRequest = viewModel::dismissChangeLocation) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.inbound_change_location), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.inbound_change_location_current, draftBatch.locationCode, workspace.draftItems.size))
                state.error?.let { Text(it.resolve(), color = FscmDangerInk) }
                InboundScanInput(
                    title = stringResource(R.string.inbound_new_location),
                    value = state.locationInput,
                    loading = state.submitting || state.cameraOpen,
                    broadcastMode = false,
                    onValueChange = { value ->
                        viewModel.setLocationInput(value)
                        if (value.hasScanTerminator()) viewModel.scan(value.cleanScanInput())
                    },
                    onSubmit = { viewModel.scan(viewModel.state.value.locationInput.cleanScanInput()) },
                    onCamera = openCamera,
                )
                state.candidateLocation?.let { location ->
                    Text(location.code, color = FscmBrandMain, style = MaterialTheme.typography.titleMedium)
                    Text(listOf(location.warehouseName, location.zoneName, location.name).filter(String::isNotBlank).joinToString(" · "))
                    Text(
                        stringResource(
                            if (location.locationId == draftBatch.warehouseLocationId) R.string.inbound_same_location else R.string.inbound_change_location_hint,
                            workspace.draftItems.size,
                        ),
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(onClick = viewModel::dismissChangeLocation, enabled = !state.submitting, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.common_cancel))
                    }
                    Button(
                        onClick = viewModel::confirmChangeLocation,
                        enabled = !state.submitting && state.candidateLocation != null && state.candidateLocation?.locationId != draftBatch.warehouseLocationId,
                        modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                    ) {
                        Text(stringResource(R.string.inbound_confirm_change_location))
                    }
                }
            }
        }
    }

    if (state.finishConfirmationOpen) {
        AlertDialog(
            modifier = Modifier.blockScanSuffix(),
            onDismissRequest = viewModel::dismissFinish,
            title = { Text(stringResource(R.string.inbound_finish_location)) },
            text = {
                Text(stringResource(R.string.inbound_finish_confirmation, workspace?.draftBatch?.locationCode.orEmpty(), workspace?.draftItems?.size ?: 0))
            },
            confirmButton = { Button(onClick = viewModel::finishBatch, enabled = !state.submitting) { Text(stringResource(R.string.inbound_finish_short)) } },
            dismissButton = { TextButton(onClick = viewModel::dismissFinish) { Text(stringResource(R.string.common_cancel)) } },
        )
    }

    if (state.cancelConfirmationOpen) {
        AlertDialog(
            modifier = Modifier.blockScanSuffix(),
            onDismissRequest = viewModel::dismissCancelDraft,
            title = { Text(stringResource(R.string.inbound_cancel_location)) },
            text = {
                Column {
                    Text(
                        stringResource(
                            R.string.inbound_cancel_confirmation,
                            workspace?.draftBatch?.locationCode.orEmpty(),
                            workspace?.draftItems?.size ?: 0,
                        ),
                    )
                    Text(stringResource(R.string.inbound_cross_keep))
                }
            },
            confirmButton = {
                TextButton(onClick = viewModel::cancelDraft) {
                    Text(stringResource(R.string.inbound_cancel_location), color = FscmDangerInk)
                }
            },
            dismissButton = { TextButton(onClick = viewModel::dismissCancelDraft) { Text(stringResource(R.string.common_cancel)) } },
        )
    }

    if (state.conflictDialogOpen) {
        workspace?.conflicts?.firstOrNull()?.let { conflict ->
            InboundConflictDialog(
                item = conflict,
                submitting = state.submitting,
                onUseLocal = { viewModel.overrideRemote(conflict.requestId) },
                onUseRemote = { viewModel.acceptRemote(conflict.requestId) },
                onDismiss = viewModel::dismissConflictDialog,
            )
        }
    }

    if (state.issuesOpen && workspace != null) {
        InboundExceptionsSheet(
            workspace = workspace,
            onDismiss = viewModel::dismissIssues,
        )
    }

    if (state.pendingBoxesOpen && workspace != null) {
        InboundBoxDetailsSheet(
            workspace = workspace,
            completed = false,
            onDismiss = viewModel::dismissPendingBoxes,
        )
    }

    if (state.completedBoxesOpen && workspace != null) {
        InboundBoxDetailsSheet(
            workspace = workspace,
            completed = true,
            onDismiss = viewModel::dismissCompletedBoxes,
        )
    }

    if (state.syncDetailsOpen && workspace != null) {
        InboundSyncDetailsSheet(
            workspace = workspace,
            submitting = state.syncing || state.backgroundSyncing,
            syncProcessed = state.syncProcessed,
            syncTotal = state.syncTotal,
            onSync = viewModel::manualSync,
            onUseLocal = { requestId ->
                viewModel.dismissSyncDetails()
                viewModel.overrideRemote(requestId)
            },
            onUseRemote = { requestId ->
                viewModel.dismissSyncDetails()
                viewModel.acceptRemote(requestId)
            },
            onDismiss = viewModel::dismissSyncDetails,
        )
    }

    if (state.cameraOpen) {
        Dialog(onDismissRequest = viewModel::closeCamera, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                BarcodeScanner(
                    onBarcodeDetected = viewModel::scan,
                    modifier = Modifier.fillMaxSize(),
                    showSelectionDialogForMultiple = true,
                    resumeToken = state.cameraResumeToken,
                    selectionTitle = stringResource(if (workspace?.draftBatch == null || state.changingLocation) R.string.inbound_choose_location else R.string.inbound_choose_box),
                    selectionPrompt = stringResource(R.string.inbound_multiple_codes),
                    preferredBarcodeMatcher = if (workspace?.draftBatch != null && !state.changingLocation) {
                        viewModel::isKnownBoxLabelCode
                    } else {
                        viewModel::isKnownLocationCode
                    },
                    preferredBarcodeWaitMillis = 800L,
                    allowNonPreferredBarcodeFallback = workspace?.draftBatch == null || state.changingLocation,
                    noPreferredBarcodeTitle = stringResource(
                        if (workspace?.draftBatch == null || state.changingLocation) {
                            R.string.inbound_location_scan_not_detected
                        } else {
                            R.string.box_label_scan_not_detected
                        },
                    ),
                    noPreferredBarcodePrompt = stringResource(
                        if (workspace?.draftBatch == null || state.changingLocation) {
                            R.string.inbound_location_scan_retry_prompt
                        } else {
                            R.string.box_label_scan_retry_prompt
                        },
                    ),
                    retryScanLabel = stringResource(R.string.box_label_scan_retry),
                )
                state.error?.let { error ->
                    Surface(Modifier.align(Alignment.BottomCenter).padding(16.dp), shape = RoundedCornerShape(14.dp), color = Color.White) {
                        InboundNotice(error.resolve(), true, viewModel::consumeNotice)
                    }
                }
                IconButton(
                    onClick = viewModel::closeCamera,
                    modifier = Modifier.align(Alignment.TopEnd).padding(16.dp).background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(8.dp)),
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.common_close), tint = Color.White)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InboundStation(
    state: InboundSessionUiState,
    summary: InboundSessionSummary,
    crossOrderCount: Int,
    input: String,
    broadcastMode: Boolean,
    enabled: Boolean,
    onValueChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onCamera: () -> Unit,
    onFinish: () -> Unit,
    onRequestCancel: () -> Unit,
    onChangeLocation: () -> Unit,
    onRemove: (String) -> Unit,
    onSyncPanel: () -> Unit,
    onRefresh: () -> Unit,
    onDismissNotice: () -> Unit,
    crossOrders: @Composable () -> Unit,
    overview: @Composable () -> Unit,
    onMenuChange: (Boolean) -> Unit = {},
) {
    val workspace = state.workspace ?: return
    val batch = workspace.draftBatch
    val active = batch != null || summary.canStartInboundBatch()
    val details = remember(workspace.draftBoxDetails, workspace.draftItems) {
        workspace.draftBoxDetails.ifEmpty { workspace.draftItems.map { InboundDraftBoxDetail(it, emptyList()) } }
    }
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val metrics = remember(details) { calculateInboundDraftMetrics(details) }
    val list = rememberLazyListState()
    LaunchedEffect(batch?.id, details.firstOrNull()?.item?.requestId, state.error, state.cameraResumeToken) {
        list.scrollToItem(0)
    }
    val syncIssue = summary.conflictCount + summary.rejectedCount > 0 || state.referenceSyncErrors.isNotEmpty() ||
        (state.references.detailSessionId == summary.sessionId && state.references.detailsUpdated == false)
    Column(Modifier.fillMaxSize().background(FscmPageTop).imePadding()) {
        Surface(color = Color.White) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (active) {
                        Text(
                            if (batch == null) "1 / 2" else "2 / 2",
                            color = FscmBrandDeep,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.background(FscmBrandSoft, RoundedCornerShape(8.dp)).padding(horizontal = 9.dp, vertical = 5.dp),
                        )
                        Spacer(Modifier.size(8.dp))
                    }
                    Text(
                        stringResource(
                            when {
                                batch != null -> R.string.inbound_box_step
                                active -> R.string.inbound_location_step
                                else -> R.string.inbound_progress_title
                            },
                        ),
                        color = FscmInkStrong,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onSyncPanel, enabled = !state.submitting) {
                        Icon(if (syncIssue) Icons.Rounded.ErrorOutline else Icons.Rounded.Sync, stringResource(R.string.inbound_sync_status), tint = if (syncIssue) FscmDangerInk else FscmBrandDeep)
                    }
                    if (batch != null) {
                        var menu by remember(batch.id) { mutableStateOf(false) }
                        DisposableEffect(menu) {
                            onMenuChange(menu)
                            onDispose { onMenuChange(false) }
                        }
                        Box {
                            IconButton(onClick = { menu = true }, enabled = enabled) {
                                Icon(Icons.Rounded.MoreVert, stringResource(R.string.common_more), tint = FscmInkSoft)
                            }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.inbound_cancel_location), color = FscmDangerInk) },
                                    onClick = {
                                        menu = false
                                        onRequestCancel()
                                    },
                                )
                            }
                        }
                    }
                }
                if (batch != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Rounded.LocationOn, null, tint = FscmBrandDeep, modifier = Modifier.size(22.dp))
                        Text(batch.locationCode, modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()), color = FscmBrandDeep, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
                        TextButton(onClick = onChangeLocation, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.inbound_short_change))
                        }
                    }
                } else {
                    Text(
                        listOf(summary.consolidationOrderCode.ifBlank { summary.sessionCode }, summary.warehouseName.ifBlank { summary.warehouseCode }).filter(String::isNotBlank).joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium,
                        color = FscmBrandDeep,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(bottom = 10.dp),
                    )
                }
            }
        }
        if (state.submitting || state.referenceSyncing || state.backgroundSyncing) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        crossOrders()
        PullToRefreshBox(isRefreshing = state.syncing, onRefresh = onRefresh, modifier = Modifier.weight(1f)) {
            LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                state.error?.let { error ->
                    item { InboundNotice(error.resolve(), true, onDismissNotice) }
                }
                if (state.error == null) {
                    state.message?.let { message ->
                        item { InboundNotice(message.resolve(), false, onDismissNotice) }
                    }
                }
                if (syncIssue || summary.pendingCount > 0 || !summary.snapshotComplete || !summary.locationCacheComplete) {
                    item {
                        val caption = when {
                            syncIssue -> stringResource(R.string.inbound_sync_attention)
                            !summary.snapshotComplete -> stringResource(R.string.inbound_snapshot_not_ready)
                            !summary.locationCacheComplete -> stringResource(R.string.inbound_location_cache_not_ready)
                            else -> stringResource(R.string.inbound_sync_queue, summary.pendingCount)
                        }
                        Row(Modifier.fillMaxWidth().clickable(onClick = onSyncPanel).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.Sync, null, tint = FscmWarningInk, modifier = Modifier.size(20.dp))
                            Text(caption, color = FscmWarningInk, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                if (batch == null) {
                    when {
                        summary.rebindableCount > 0 -> item { InboundVirtualRebindBand(summary.rebindableCount) }
                        !active && summary.isEffectivelyComplete() -> item { InboundCompleteBand() }
                        !active -> item { InboundWaitingBand() }
                    }
                    item { overview() }
                } else {
                    item {
                        val name = listOf(batch.zoneName, batch.locationName).filter(String::isNotBlank).joinToString(" · ")
                        if (name.isNotBlank()) Text(name, style = MaterialTheme.typography.bodySmall, color = FscmInkSoft)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(stringResource(R.string.inbound_batch_count, metrics.boxCount), modifier = Modifier.weight(1f), fontWeight = FontWeight.Bold, color = FscmInkStrong)
                            val quantityKnown = metrics.quantityComplete || metrics.boxCount == 0
                            val quantity = if (quantityKnown) stringResource(R.string.inbound_quantity_short, metrics.totalQuantity) else stringResource(R.string.inbound_quantity_pending)
                            Text(stringResource(R.string.inbound_sku_count_short, metrics.skuCount) + " · " + quantity, modifier = Modifier.weight(1.4f), textAlign = TextAlign.End, style = MaterialTheme.typography.bodySmall, color = if (quantityKnown) FscmInkSoft else FscmWarningInk)
                        }
                    }
                    if (details.isEmpty()) {
                        item {
                            Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Rounded.QrCodeScanner, null, tint = FscmBrandMain, modifier = Modifier.size(36.dp))
                                Text(stringResource(R.string.inbound_empty_location_prompt), color = FscmInkSoft, textAlign = TextAlign.Center)
                            }
                        }
                    }
                    items(details, key = { it.item.requestId }) { detail ->
                        InboundActiveBoxRow(detail, latest = detail == details.first(), enabled = enabled, onDelete = { onRemove(detail.item.requestId) })
                    }
                }
            }
        }
        if (active) {
            BusinessFooter {
                InboundScanInput(
                    title = stringResource(if (batch == null) R.string.inbound_scan_location else R.string.inbound_scan_box),
                    value = input,
                    loading = !enabled,
                    broadcastMode = broadcastMode,
                    onValueChange = onValueChange,
                    onSubmit = onSubmit,
                    onCamera = onCamera,
                )
                if (!keyboardVisible && batch != null && (details.isNotEmpty() || crossOrderCount > 0)) {
                    Button(onClick = onFinish, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                        Icon(Icons.Rounded.CheckCircle, null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.size(8.dp))
                        Text(if (crossOrderCount > 0) stringResource(R.string.inbound_finish_location) else stringResource(R.string.inbound_finish_here, metrics.boxCount), fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun InboundActiveBoxRow(
    detail: InboundDraftBoxDetail,
    latest: Boolean,
    enabled: Boolean,
    onDelete: () -> Unit,
) {
    Surface(
        color = if (latest) FscmBrandSoft else Color.White,
        shape = RoundedCornerShape(14.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, if (latest) FscmBrandMain else FscmStrokeSoft),
    ) {
        Column(Modifier.padding(start = 12.dp, top = 9.dp, bottom = 9.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(detail.item.labelCode, color = FscmInkStrong, fontWeight = FontWeight.Bold)
                    val scannedAt = formatInboundTime(detail.item.scannedAt)
                    Text(
                        if (latest) stringResource(R.string.inbound_latest_scan) + " · " + scannedAt else stringResource(R.string.inbound_scanned_at, scannedAt),
                        color = if (latest) FscmBrandDeep else FscmInkSoft,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                IconButton(onClick = onDelete, enabled = enabled) {
                    Icon(Icons.Rounded.Delete, contentDescription = stringResource(R.string.inbound_remove_box), tint = FscmInkSoft)
                }
            }
            if (detail.skuItems.isEmpty()) {
                Text(stringResource(R.string.inbound_sku_pending), color = FscmWarningInk, style = MaterialTheme.typography.bodySmall)
            } else {
                var expanded by rememberSaveable(detail.item.requestId) { mutableStateOf(false) }
                val limit = if (latest) 2 else 1
                val shown = if (expanded) detail.skuItems else detail.skuItems.take(limit)
                shown.forEach { sku ->
                    Row(Modifier.fillMaxWidth().padding(end = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(Modifier.weight(1f)) {
                            Text(sku.skuCode, color = FscmBrandDeep, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val description = listOf(sku.skuName.ifBlank { sku.productName }, sku.spec).filter(String::isNotBlank).joinToString(" · ")
                            if (description.isNotBlank()) Text(description, color = FscmInkSoft, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.size(8.dp))
                        Text(
                            sku.quantity?.let { stringResource(R.string.inbound_sku_quantity, it) }
                                ?: stringResource(R.string.inbound_sku_quantity_pending),
                            color = if (sku.quantity == null) FscmWarningInk else FscmInkStrong,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                if (detail.skuItems.size > limit) {
                    TextButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (expanded) stringResource(R.string.inbound_hide_skus) else stringResource(R.string.inbound_more_skus, detail.skuItems.size))
                    }
                }
            }
        }
    }
}

@Composable
private fun InboundSyncBand(
    summary: InboundSessionSummary,
    submitting: Boolean,
    refreshingSnapshot: Boolean,
    syncProcessed: Int,
    syncTotal: Int,
    onSync: () -> Unit,
    onOpenDetails: () -> Unit,
) = InboundCard {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Sync, contentDescription = null, tint = FscmBrandMain)
        Spacer(Modifier.size(8.dp))
        Column(
            Modifier
                .weight(1f)
                .clickable(onClick = onOpenDetails)
                .padding(vertical = 4.dp),
        ) {
            Text(stringResource(R.string.inbound_sync_status), color = FscmInkStrong, fontWeight = FontWeight.Bold)
            Text(
                when {
                    submitting && syncTotal > 0 -> "$syncProcessed / $syncTotal"
                    refreshingSnapshot -> stringResource(R.string.inbound_snapshot_refreshing)
                    summary.snapshotComplete && summary.locationCacheComplete -> stringResource(
                        R.string.inbound_offline_data_updated,
                        formatInboundTime(maxOf(summary.lastSyncAt, summary.locationCacheRefreshedAt)),
                    )
                    summary.snapshotComplete -> stringResource(R.string.inbound_location_cache_not_ready)
                    summary.lastSyncAt > 0 -> stringResource(R.string.inbound_last_sync, formatInboundTime(summary.lastSyncAt))
                    else -> stringResource(R.string.inbound_never_synced)
                },
                color = FscmInkSoft,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        OutlinedButton(onClick = onSync, enabled = !submitting) {
            if (submitting) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp) else Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.size(5.dp))
            Text(stringResource(R.string.inbound_manual_sync))
        }
    }
    if (summary.pendingCount > 0 || summary.conflictCount > 0 || summary.rejectedCount > 0) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onOpenDetails),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.inbound_sync_counts, summary.pendingCount, summary.conflictCount, summary.rejectedCount),
                color = if (summary.conflictCount > 0 || summary.rejectedCount > 0) FscmWarningInk else FscmInkSoft,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = FscmWarningInk, modifier = Modifier.size(18.dp))
        }
    }
}

private fun Modifier.blockScanSuffix() = onPreviewKeyEvent {
    it.key == Key.Enter || it.key == Key.NumPadEnter || it.key == Key.Tab
}

@Composable
internal fun InboundRemoveDialog(label: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.blockScanSuffix(),
        title = { Text(stringResource(R.string.inbound_remove_box)) },
        text = { Text(stringResource(R.string.inbound_remove_confirm, label)) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.inbound_remove_box), color = FscmDangerInk) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun InboundScanInput(
    title: String,
    value: String,
    loading: Boolean,
    broadcastMode: Boolean,
    onValueChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onCamera: () -> Unit,
) {
    var manual by remember(title, broadcastMode) { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    // A keyboard wedge can deliver several keys before Compose renders the new field value.
    val wedge = remember(title, loading, manual) { StringBuilder(value) }
    // InputDispatcher can deliver buffered keys after a disabled field regains focus.
    // KeyEvent.eventTime and uptimeMillis use the same monotonic clock.
    val acceptFrom = remember(title, loading, manual) { SystemClock.uptimeMillis() }
    val submit = {
        wedge.clear()
        keyboard?.hide()
        onSubmit()
        manual = false
    }
    // Consume scanner keystrokes before the software keyboard can intercept a prefix.
    val acceptKey: (androidx.compose.ui.input.key.KeyEvent) -> Boolean = { event ->
        val key = event.nativeKeyEvent
        val charCode = key.unicodeChar
        val terminator = event.key == Key.Tab || event.key == Key.Enter || event.key == Key.NumPadEnter
        when {
            (terminator || charCode in 32..126) && key.eventTime in 1L until acceptFrom -> true
            terminator -> {
                if (event.type == KeyEventType.KeyDown && !loading && key.repeatCount == 0) submit()
                true
            }
            !manual && !key.isCtrlPressed && !key.isAltPressed && !key.isMetaPressed &&
                key.flags and android.view.KeyEvent.FLAG_SOFT_KEYBOARD == 0 && charCode in 32..126 -> {
                if (event.type == KeyEventType.KeyDown && !loading) {
                    onValueChange(wedge.append(charCode.toChar()).toString())
                }
                true
            }
            else -> false
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (broadcastMode && !manual) {
            Row(
                Modifier.weight(1f).background(FscmBrandSoft, RoundedCornerShape(12.dp)).clickable(enabled = !loading) { manual = true }.heightIn(min = 56.dp).padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Rounded.QrCodeScanner, null, tint = FscmBrandDeep)
                Column(Modifier.weight(1f)) {
                    Text(title, fontWeight = FontWeight.Bold, color = FscmBrandDeep, style = MaterialTheme.typography.bodyMedium)
                    Text(stringResource(R.string.inbound_manual), style = MaterialTheme.typography.labelMedium, color = FscmInkSoft)
                }
                Icon(Icons.Rounded.Keyboard, null, tint = FscmBrandDeep)
            }
        } else {
            LaunchedEffect(title, loading, manual) {
                if (!loading) {
                    focus.requestFocus()
                    if (manual) keyboard?.show()
                }
            }
            OutlinedTextField(
                value = value,
                onValueChange = { edited ->
                    wedge.clear().append(edited)
                    onValueChange(edited)
                },
                modifier = Modifier.weight(1f).focusRequester(focus)
                    .onPreInterceptKeyBeforeSoftKeyboard(acceptKey)
                    .onPreviewKeyEvent(acceptKey),
                placeholder = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                singleLine = true,
                enabled = !loading,
                shape = RoundedCornerShape(12.dp),
                trailingIcon = {
                    if (value.isNotBlank()) {
                        IconButton(onClick = submit, enabled = !loading) {
                            Icon(Icons.Rounded.CheckCircle, stringResource(R.string.common_confirm), tint = FscmBrandDeep)
                        }
                    } else if (manual) {
                        IconButton(onClick = {
                            manual = false
                            keyboard?.hide()
                        }) {
                            Icon(Icons.Rounded.Close, stringResource(R.string.common_cancel))
                        }
                    } else {
                        Icon(Icons.Rounded.QrCodeScanner, null, tint = FscmBrandDeep)
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done, showKeyboardOnFocus = manual),
                keyboardActions = KeyboardActions(onDone = { submit() }),
            )
        }
        IconButton(
            onClick = {
                keyboard?.hide()
                onCamera()
            },
            enabled = !loading,
            modifier = Modifier.size(56.dp).background(FscmBrandSoft, RoundedCornerShape(12.dp)),
        ) {
            Icon(Icons.Rounded.CameraAlt, stringResource(R.string.inbound_camera_scan), tint = FscmBrandDeep)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InboundExceptionsSheet(
    workspace: InboundWorkspace,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Color.White) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.inbound_center_exceptions),
                color = FscmInkStrong,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            item {
                InboundIssueSectionTitle(
                    stringResource(R.string.inbound_center_exceptions),
                    workspace.summary.exceptionCount,
                    FscmDangerInk,
                )
            }
            if (workspace.centerExceptions.isEmpty()) {
                item { InboundIssueEmpty(stringResource(R.string.inbound_no_center_exceptions)) }
            } else {
                items(workspace.centerExceptions, key = { "center-${it.boxPlanId}" }) { item ->
                    InboundCenterExceptionRow(item)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InboundBoxDetailsSheet(
    workspace: InboundWorkspace,
    completed: Boolean,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Color.White) {
        Box(Modifier.fillMaxWidth().fillMaxHeight(0.9f)) {
            ReceivingProductProgressScreen(
                business = ReceivingProductBusiness.Inbound,
                documentId = workspace.summary.sessionId,
                viewModel = hiltViewModel(key = "collection-${workspace.summary.sessionId}-$completed"),
                initialFilter = if (completed) ReceivingProductFilter.All else ReceivingProductFilter.Pending,
            )
        }
    }
}
internal enum class InboundSyncDetailsTab {
    Pending,
    Conflict,
    Failed,
}

internal fun localSyncItemsForTab(
    items: List<LocalInboundItemEntity>,
    tab: InboundSyncDetailsTab,
): List<LocalInboundItemEntity> = items.filter { item ->
    when (tab) {
        InboundSyncDetailsTab.Pending -> item.status in setOf(InboundItemStatus.Pending.value, InboundItemStatus.Syncing.value)
        InboundSyncDetailsTab.Conflict -> item.status == InboundItemStatus.ConflictPending.value
        InboundSyncDetailsTab.Failed -> item.status == InboundItemStatus.Rejected.value
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InboundSyncDetailsSheet(
    workspace: InboundWorkspace,
    submitting: Boolean,
    syncProcessed: Int,
    syncTotal: Int,
    onSync: () -> Unit,
    onUseLocal: (String) -> Unit,
    onUseRemote: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedTabIndex by rememberSaveable { mutableStateOf(0) }
    val tabs = InboundSyncDetailsTab.entries
    val selectedTab = tabs[selectedTabIndex]
    val visibleItems = localSyncItemsForTab(workspace.localSyncItems, selectedTab)
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Color.White) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.inbound_local_sync_data),
                    color = FscmInkStrong,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                if (submitting && syncTotal > 0) {
                    Text(
                        stringResource(R.string.inbound_sync_progress, syncProcessed, syncTotal),
                        color = FscmInkSoft,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            OutlinedButton(onClick = onSync, enabled = !submitting) {
                if (submitting) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.size(5.dp))
                Text(stringResource(R.string.inbound_manual_sync))
            }
        }
        NiaTabRow(selectedTabIndex = selectedTabIndex, modifier = Modifier.fillMaxWidth()) {
            tabs.forEachIndexed { index, tab ->
                val count = localSyncItemsForTab(workspace.localSyncItems, tab).size
                NiaTab(
                    selected = selectedTabIndex == index,
                    onClick = { selectedTabIndex = index },
                    text = {
                        Text(
                            stringResource(
                                when (tab) {
                                    InboundSyncDetailsTab.Pending -> R.string.inbound_sync_tab_pending
                                    InboundSyncDetailsTab.Conflict -> R.string.inbound_sync_tab_conflict
                                    InboundSyncDetailsTab.Failed -> R.string.inbound_sync_tab_failed
                                },
                                count,
                            ),
                        )
                    },
                )
            }
        }
        PullToRefreshBox(isRefreshing = submitting, onRefresh = onSync) {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                if (visibleItems.isEmpty()) {
                    item { InboundIssueEmpty(stringResource(R.string.inbound_no_sync_items_for_status)) }
                } else {
                    items(visibleItems, key = { it.requestId }) { item ->
                        InboundLocalSyncIssueRow(
                            item = item,
                            submitting = submitting,
                            onUseLocal = { onUseLocal(item.requestId) },
                            onUseRemote = { onUseRemote(item.requestId) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InboundIssueSectionTitle(title: String, count: Int, color: Color) {
    Row(
        modifier = Modifier.fillMaxWidth().background(FscmPageTop).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = FscmInkStrong, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        Text(count.coerceAtLeast(0).toString(), color = color, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun InboundCenterExceptionRow(item: LocalInboundSnapshotEntity) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                item.labelCode.ifBlank { item.boxNo.ifBlank { item.boxUid } },
                color = FscmBrandDeep,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(localizedStatusText(item.status), color = FscmDangerInk, style = MaterialTheme.typography.labelMedium)
        }
        Text(
            item.exceptionReason.ifBlank { localizedStatusText(item.status) },
            color = FscmInkStrong,
            style = MaterialTheme.typography.bodyMedium,
        )
        if (item.receiptScanStatus.isNotBlank()) {
            InboundIssueMeta(stringResource(R.string.inbound_receipt_scan_status), localizedStatusText(item.receiptScanStatus))
        }
        if (item.locationCode.isNotBlank()) {
            InboundIssueMeta(stringResource(R.string.inbound_remote_location), item.locationCode)
        }
        if (item.remoteScannedBy.isNotBlank()) {
            InboundIssueMeta(stringResource(R.string.inbound_scanned_by), item.remoteScannedBy)
        }
        if (item.remoteScannedAt > 0) {
            InboundIssueMeta(stringResource(R.string.inbound_exception_time), formatInboundTime(item.remoteScannedAt))
        }
    }
    HorizontalDivider(color = FscmStrokeSoft)
}

@Composable
private fun InboundLocalSyncIssueRow(
    item: LocalInboundItemEntity,
    submitting: Boolean,
    onUseLocal: () -> Unit,
    onUseRemote: () -> Unit,
) {
    val conflict = item.status == InboundItemStatus.ConflictPending.value
    val pending = item.status in setOf(InboundItemStatus.Pending.value, InboundItemStatus.Syncing.value)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                item.labelCode,
                color = FscmBrandDeep,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                stringResource(
                    when {
                        pending -> R.string.inbound_status_pending_sync
                        conflict -> R.string.inbound_status_conflict
                        else -> R.string.inbound_status_failed
                    },
                ),
                color = when {
                    pending -> FscmBrandMain
                    conflict -> FscmWarningInk
                    else -> FscmDangerInk
                },
                style = MaterialTheme.typography.labelMedium,
            )
        }
        if (item.errorMessage.isNotBlank()) {
            Text(item.errorMessage, color = FscmInkStrong, style = MaterialTheme.typography.bodyMedium)
        }
        if (item.errorCode != 0) {
            InboundIssueMeta(stringResource(R.string.inbound_error_code), item.errorCode.toString())
        }
        InboundIssueMeta(stringResource(R.string.inbound_local_location), item.localLocationCode)
        InboundIssueMeta(stringResource(R.string.inbound_scanned_time), formatInboundTime(item.scannedAt))
        InboundIssueMeta(stringResource(R.string.inbound_batch_id), item.batchId)
        if (item.remoteLocationCode.isNotBlank()) {
            InboundIssueMeta(stringResource(R.string.inbound_remote_location), item.remoteLocationCode)
        }
        if (conflict) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onUseRemote, enabled = !submitting, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.inbound_use_remote_location))
                }
                Button(onClick = onUseLocal, enabled = !submitting, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.inbound_use_local_location))
                }
            }
        }
    }
    HorizontalDivider(color = FscmStrokeSoft)
}

@Composable
private fun InboundIssueMeta(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = FscmInkSoft, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.size(12.dp))
        Text(
            value.ifBlank { "-" },
            color = FscmInkStrong,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun InboundIssueEmpty(text: String) {
    Text(
        text,
        color = FscmInkSoft,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 18.dp),
    )
}

@Composable
private fun InboundConflictDialog(
    item: LocalInboundItemEntity,
    submitting: Boolean,
    onUseLocal: () -> Unit,
    onUseRemote: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(8.dp), color = Color.White) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = FscmWarningInk)
                    Spacer(Modifier.size(8.dp))
                    Text(stringResource(R.string.inbound_location_conflict), color = FscmInkStrong, fontWeight = FontWeight.Bold)
                }
                Text(item.labelCode, color = FscmBrandDeep, fontWeight = FontWeight.Bold)
                InboundValueRow(stringResource(R.string.inbound_local_location), item.localLocationCode)
                InboundValueRow(stringResource(R.string.inbound_remote_location), item.remoteLocationCode)
                Button(onClick = onUseLocal, enabled = !submitting, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.inbound_use_local_location))
                }
                OutlinedButton(onClick = onUseRemote, enabled = !submitting, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.inbound_use_remote_location))
                }
                TextButton(onClick = onDismiss, enabled = !submitting, modifier = Modifier.align(Alignment.End)) {
                    Text(stringResource(R.string.inbound_resolve_later))
                }
            }
        }
    }
}

@Composable
private fun InboundValueRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = FscmInkSoft)
        Text(value.ifBlank { "-" }, color = FscmInkStrong, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun InboundCompleteBand() = InboundCard {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = FscmSuccessInk)
        Spacer(Modifier.size(8.dp))
        Text(stringResource(R.string.inbound_collection_done), color = FscmSuccessInk, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun InboundVirtualRebindBand(rebindableCount: Int) = InboundCard {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, tint = FscmBrandMain)
        Spacer(Modifier.size(8.dp))
        Column {
            Text(
                stringResource(R.string.inbound_virtual_rebind_available, rebindableCount),
                color = FscmBrandMain,
                fontWeight = FontWeight.Bold,
            )
            Text(
                stringResource(R.string.inbound_virtual_rebind_hint),
                color = FscmInkSoft,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun InboundWaitingBand() = InboundCard {
    Text(stringResource(R.string.inbound_local_complete_waiting), color = FscmWarningInk, fontWeight = FontWeight.Bold)
    Text(stringResource(R.string.inbound_waiting_center_confirmation), color = FscmInkSoft, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun InboundNotice(text: String, error: Boolean, onDismiss: (() -> Unit)? = null) {
    val color = if (error) FscmDangerInk else FscmSuccessInk
    Row(Modifier.fillMaxWidth().background(color.copy(alpha = 0.08f), RoundedCornerShape(12.dp)).padding(start = 12.dp, end = 4.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, color = color, modifier = Modifier.weight(1f).padding(vertical = 6.dp), style = MaterialTheme.typography.bodyMedium)
        onDismiss?.let { IconButton(onClick = it, modifier = Modifier.size(48.dp)) { Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.common_close), tint = color) } }
    }
}

@Composable
private fun InboundCard(content: @Composable ColumnScope.() -> Unit) {
    FscmCard(Modifier.fillMaxWidth(), spacing = 8, content = content)
}

@Composable
private fun InboundStatusPill(status: String) {
    val (text, color) = when (status) {
        InboundSessionStatus.Complete.value -> stringResource(R.string.inbound_collected_status) to FscmSuccessInk
        InboundSessionStatus.ConflictPending.value -> stringResource(R.string.inbound_status_conflict) to FscmWarningInk
        InboundSessionStatus.LocalCompletePendingSync.value -> stringResource(R.string.inbound_status_pending_sync) to FscmWarningInk
        InboundSessionStatus.Failed.value -> stringResource(R.string.inbound_status_failed) to FscmDangerInk
        else -> stringResource(R.string.inbound_status_active) to FscmBrandMain
    }
    StatusChip(text, color)
}

@Composable
private fun InboundLoading() = Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }

@Composable
private fun InboundEmpty(text: String) = BusinessEmpty(text)

internal fun handleInboundKeyboardInput(buffer: MutableState<String>, value: String, submit: Boolean, scan: (String) -> Unit) {
    if (submit) {
        buffer.value = ""
        val code = value.cleanScanInput()
        if (code.isNotEmpty()) scan(code)
    } else {
        buffer.value = value
    }
}

private fun String.hasScanTerminator(): Boolean = contains('\n') || contains('\r') || contains('\t')

private fun String.cleanScanInput(): String = trim { it.isWhitespace() || it == '\u0000' || it == '\uFEFF' }

private fun formatInboundTime(value: Long): String = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(value))

@Composable
private fun InboundSyncStatus(state: InboundSessionUiState, onUpdateReferences: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        val locations = state.references.locations
        val skus = state.references.skus
        val report = state.references
        if (report.detailsUpdated != null && report.detailSessionId == state.workspace?.summary?.sessionId) {
            Text(
                if (report.detailsUpdated) {
                    stringResource(R.string.inbound_details_updated)
                } else {
                    stringResource(R.string.inbound_details_update_failed, report.detailError)
                },
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                stringResource(if (report.errors.isEmpty()) R.string.inbound_references_updated else R.string.inbound_references_update_failed),
                style = MaterialTheme.typography.titleSmall,
            )
        }
        Text(
            stringResource(
                R.string.inbound_location_cache_status,
                locations?.totalCount ?: 0,
                locations?.refreshedAt?.takeIf { it > 0 }?.let(::formatInboundTime) ?: stringResource(R.string.inbound_reference_never_synced),
            ),
            color = FscmInkSoft,
        )
        Text(
            stringResource(
                R.string.inbound_sku_cache_status,
                skus?.totalCount ?: 0,
                skus?.refreshedAt?.takeIf { it > 0 }?.let(::formatInboundTime) ?: stringResource(R.string.inbound_reference_never_synced),
            ),
            color = FscmInkSoft,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            if (state.syncing || state.loading) {
                Text(
                    stringResource(
                        when (state.syncPhase) {
                            "upload" -> R.string.inbound_phase_upload
                            "recognition" -> R.string.inbound_phase_recognition
                            else -> R.string.inbound_phase_download
                        },
                    ) + if (state.syncTotal > 0) " ${state.syncProcessed} / ${state.syncTotal}" else "",
                    modifier = Modifier.weight(1f),
                )
            }
            TextButton(onClick = onUpdateReferences, enabled = !state.referenceSyncing) {
                Text(stringResource(R.string.inbound_update_offline_references))
            }
        }
    }
}
