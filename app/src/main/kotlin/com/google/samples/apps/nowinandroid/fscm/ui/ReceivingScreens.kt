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

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.samples.apps.nowinandroid.R
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmBrandDeep
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmDangerInk
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmInkSoft
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmInkStrong
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmPageTop
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmSuccessInk
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmWarningInk
import com.google.samples.apps.nowinandroid.fscm.data.BusinessFilter
import com.google.samples.apps.nowinandroid.fscm.data.CentralReceipt
import com.google.samples.apps.nowinandroid.fscm.data.CentralReceiptScanResult
import com.google.samples.apps.nowinandroid.fscm.data.ReceivingScanItem
import com.google.samples.apps.nowinandroid.fscm.data.ReceivingSession
import com.google.samples.apps.nowinandroid.fscm.data.isReceivingComplete
import com.google.samples.apps.nowinandroid.fscm.device.ScannerInputMode
import com.google.samples.apps.nowinandroid.fscm.device.isSuccessfulScanResult
import com.google.samples.apps.nowinandroid.fscm.ui.components.FscmCard

@Composable
fun WarehouseReceivingScreen(onOpenDetail: (Long) -> Unit, viewModel: WarehouseReceivingViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(viewModel) { viewModel.load() }
    WarehouseTasks(state, viewModel::setFilter, { viewModel.load() }, onOpenDetail)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WarehouseTasks(state: WarehouseReceivingUiState, onFilter: (BusinessFilter) -> Unit, onRefresh: () -> Unit, onOpen: (Long) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val list = rememberLazyListState()
    val matches = remember(state.sessions, query) {
        val term = query.trim()
        state.sessions.filter { session ->
            term.isEmpty() || listOf(session.code, session.warehouseName, session.warehouseCode, session.containerNo, "RS-${session.id}").any { it.contains(term, ignoreCase = true) }
        }
    }
    val (finished, pending) = remember(matches) { matches.partition { it.isReceivingComplete() || it.status == "cancelled" } }
    val groups = mapOf(BusinessFilter.All to matches, BusinessFilter.Completed to finished, BusinessFilter.Pending to pending)
    val visible = groups.getValue(state.filter)
    LaunchedEffect(query, state.filter) { list.scrollToItem(0) }
    Column(Modifier.fillMaxSize().background(FscmPageTop)) {
        ReceiptTabs(state.filter, onFilter, groups.mapValues { it.value.size })
        BusinessSearchField(
            query,
            stringResource(R.string.rcv_find),
            { query = it },
            { query = query.trim() },
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            onClear = { query = "" },
        )
        PullToRefreshBox(state.loading, onRefresh, Modifier.weight(1f)) {
            LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                state.error?.let { item { BusinessEmpty(it.resolve(), onRefresh) } }
                if (!state.loading && visible.isEmpty() && state.error == null) {
                    item {
                        BusinessEmpty(stringResource(if (query.isBlank()) R.string.business_no_warehouse_receipts else R.string.inbound_no_matches))
                    }
                }
                items(visible, key = { it.id }) { session ->
                    val metrics = warehouseReceivingProgress(session)
                    ReceiptCard(
                        session.number(),
                        session.info().ifBlank { stringResource(R.string.business_unbound_warehouse) },
                        session.status,
                        metrics.completed,
                        metrics.total,
                        metrics.exception,
                    ) { onOpen(session.id) }
                }
            }
        }
    }
}

private fun ReceivingSession.number() = code.ifBlank { "RS-$id" }
private fun ReceivingSession.info() = listOf(warehouseName.ifBlank { warehouseCode }, containerNo).filter(String::isNotBlank).joinToString(" · ")
private fun ReceivingScanItem.label() = labelCode.ifBlank { boxNo.ifBlank { boxUid.ifBlank { rawCode } } }

@Composable
internal fun ReceivingDetailScreen(sessionId: Long, viewModel: ReceivingDetailViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val scanner by viewModel.scannerState.collectAsStateWithLifecycle()
    val controller = viewModel.crossOrder
    val queue by controller.queueOpen.collectAsStateWithLifecycle()
    val review by controller.review.collectAsStateWithLifecycle()
    val selected by controller.selected.collectAsStateWithLifecycle()
    val busy by controller.busy.collectAsStateWithLifecycle()
    LaunchedEffect(sessionId) { viewModel.load(sessionId) }
    WarehouseStation(
        state,
        { if (state.session == null) viewModel.load(sessionId) else viewModel.sync(sessionId) },
        viewModel::clearError,
        { viewModel.voidScan(sessionId, it) },
        crossOrder = { CrossOrderReceivingPanel(controller, compact = true) },
    ) { enabled ->
        ReceivingScanner(
            enabled && !queue && review == null && selected == null && !busy,
            scanner.configuredMode == ScannerInputMode.IntentBroadcast,
            viewModel::registerScanner,
            viewModel::unregisterScanner,
            { viewModel.scanAndReceive(sessionId, it) },
            viewModel::isKnownBoxLabelCode,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WarehouseStation(
    state: ReceivingDetailUiState,
    refresh: () -> Unit,
    clearError: () -> Unit,
    undo: (ReceivingScanItem) -> Unit,
    crossOrder: @Composable () -> Unit = {},
    scanner: @Composable (Boolean) -> Unit,
) {
    val session = state.session
    val list = rememberLazyListState()
    var removing by remember(session?.id) { mutableStateOf<ReceivingScanItem?>(null) }
    val latest = session?.scanItems?.firstOrNull()
    LaunchedEffect(latest, state.error) { if (latest != null || state.error != null) list.scrollToItem(0) }
    Column(Modifier.fillMaxSize().background(FscmPageTop).imePadding()) {
        crossOrder()
        if (state.submitting) LinearProgressIndicator(Modifier.fillMaxWidth())
        PullToRefreshBox(state.syncing || state.loading, refresh, Modifier.weight(1f)) {
            LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                state.error?.let { error ->
                    item {
                        if (session == null) {
                            BusinessEmpty(error.resolve(), refresh)
                        } else {
                            ReceivingNotice(error.resolve(), FscmDangerInk, clearError)
                        }
                    }
                }
                if (session != null) {
                    item { ReceiptProgress(warehouseReceivingProgress(session), session.number(), session.info(), session.status) }
                    item { Text(stringResource(R.string.business_recent_scans), color = FscmInkStrong, fontWeight = FontWeight.Bold) }
                    if (latest == null) item { BusinessEmpty(stringResource(R.string.receiving_no_scan_records)) }
                    items(session.scanItems) { box ->
                        FscmCard(Modifier.fillMaxWidth(), padding = 12, spacing = 4) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(box.label(), fontWeight = FontWeight.Bold, color = if (box == latest) FscmBrandDeep else FscmInkStrong)
                                    if (box.boxNo.isNotBlank() && box.boxNo != box.label()) Text(box.boxNo, style = MaterialTheme.typography.bodySmall)
                                }
                                ReceiptStatus(box.status, localizedStatusText(box.status))
                            }
                            if (box.rawCode.isNotBlank() && !box.rawCode.equals(box.label(), ignoreCase = true)) {
                                Text(box.rawCode, color = FscmInkSoft, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    stringResource(R.string.receiving_pieces_per_box, box.skuCode.ifBlank { "-" }, box.boxQty.takeIf { it > 0 } ?: box.qtyPerCarton),
                                    Modifier.weight(1f),
                                    color = FscmInkSoft,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                TextButton(onClick = { removing = box }, enabled = !state.busy) { Text(stringResource(R.string.rcv_undo), color = FscmDangerInk) }
                            }
                        }
                    }
                }
            }
        }
        if (session != null) {
            if (session.isReceivingComplete() || session.status == "cancelled") {
                BusinessFooter { Text(if (session.status == "cancelled") businessStatusText(session.status) else stringResource(R.string.rcv_done), color = FscmInkStrong, fontWeight = FontWeight.Bold) }
            } else {
                scanner(!state.busy && removing == null)
            }
        }
    }
    removing?.let { box ->
        UndoReceipt(box.label(), {
            removing = null
            undo(box)
        }, { removing = null })
    }
}

@Composable
fun CentralReceivingScreen(onOpenDetail: (Long) -> Unit, viewModel: CentralReceivingViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val scanner by viewModel.scannerState.collectAsStateWithLifecycle()
    LaunchedEffect(viewModel) { viewModel.load() }
    CentralTasks(state, viewModel::setFilter, onOpenDetail, { viewModel.load() }, viewModel::sync, viewModel::consumeNotice, viewModel::retryPending, viewModel::cancelPending) { enabled ->
        ReceivingScanner(
            enabled,
            scanner.configuredMode == ScannerInputMode.IntentBroadcast,
            viewModel::registerScanner,
            viewModel::unregisterScanner,
            viewModel::preview,
        )
    }
}

@Composable
internal fun CentralTasks(
    state: CentralReceivingUiState,
    filter: (BusinessFilter) -> Unit,
    open: (Long) -> Unit,
    refresh: () -> Unit,
    sync: () -> Unit,
    dismiss: () -> Unit,
    retry: (Long) -> Unit,
    cancel: (Long) -> Unit,
    scanner: @Composable (Boolean) -> Unit,
) {
    CentralStation(
        state.loading, state.submitting, state.recentScans, state.lastScan, state.error, state.message,
        refresh, dismiss, scanner, retry, cancel,
        overview = {
            ReceiptProgress(
                centralReceivingProgress(state.statistics),
                stringResource(R.string.business_quick_receiving),
                if (state.snapshotAt > 0) stringResource(R.string.business_central_local_snapshot, formatCentralSnapshotTime(state.snapshotAt)) else stringResource(R.string.business_central_no_snapshot),
            ) {
                IconButton(onClick = sync, enabled = !state.submitting) {
                    Icon(Icons.Rounded.Sync, stringResource(R.string.receiving_sync_now), tint = FscmBrandDeep)
                }
            }
        },
    ) {
        if (state.pendingSyncCount > 0 || state.problemCount > 0) {
            item {
                Text(
                    stringResource(R.string.business_central_sync_summary, state.pendingSyncCount, state.problemCount),
                    color = if (state.problemCount > 0) FscmWarningInk else FscmInkSoft,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        item { ReceiptTabs(state.filter, filter) }
        if (!state.loading && state.receipts.isEmpty() && state.error == null) item { BusinessEmpty(stringResource(R.string.business_no_central_receipts)) }
        items(state.receipts, key = { "receipt-${it.id}" }) { receipt ->
            ReceiptCard(
                receipt.number(),
                receipt.info(),
                receipt.status,
                receipt.items.sumOf { it.receivedBoxCount },
                receipt.items.sumOf { it.expectedBoxCount },
            ) { open(receipt.id) }
        }
    }
}

private fun CentralReceipt.number() = code.ifBlank { "CR-$id" }
private fun CentralReceipt.info() = listOf(sourceName, externalOrderNo, warehouseName.ifBlank { warehouseCode }).filter(String::isNotBlank).distinct().joinToString(" · ")

@Composable
fun CentralReceiptDetailScreen(id: Long, viewModel: CentralReceiptDetailViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val scanner by viewModel.scannerState.collectAsStateWithLifecycle()
    LaunchedEffect(id) { viewModel.load(id) }
    CentralDocument(state, { viewModel.load(id) }, viewModel::consumeNotice) { enabled ->
        ReceivingScanner(
            enabled,
            scanner.configuredMode == ScannerInputMode.IntentBroadcast,
            viewModel::registerScanner,
            viewModel::unregisterScanner,
            { viewModel.preview(id, it) },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CentralDocument(state: CentralReceiptDetailUiState, refresh: () -> Unit, dismiss: () -> Unit, scanner: @Composable (Boolean) -> Unit) {
    val receipt = state.receipt
    val items = receipt?.items.orEmpty()
    var boxes by rememberSaveable(receipt?.id) { mutableStateOf(false) }
    val showBoxes = items.isEmpty() || boxes && state.boxLabels.isNotEmpty()
    CentralStation(
        state.loading, state.submitting, state.recentScans, state.lastScan, state.error, state.message,
        refresh, dismiss, scanner = { enabled ->
            if (receipt?.status in setOf("completed", "cancelled")) {
                BusinessFooter { Text(businessStatusText(requireNotNull(receipt).status), fontWeight = FontWeight.Bold) }
            } else if (receipt != null) {
                scanner(enabled)
            }
        },
        overview = {
            if (receipt != null) ReceiptProgress(centralReceivingProgress(state.statistics), receipt.number(), receipt.info(), receipt.status)
        },
    ) {
        if (items.isNotEmpty() || state.boxLabels.isNotEmpty()) {
            item {
                PrimaryTabRow(if (showBoxes) 1 else 0) {
                    Tab(!showBoxes, onClick = { boxes = false }, enabled = items.isNotEmpty(), text = { Text("SKU (${items.size})") })
                    Tab(showBoxes, onClick = { boxes = true }, enabled = state.boxLabels.isNotEmpty(), text = { Text("${stringResource(R.string.business_box_label_details)} (${state.boxLabels.size})") })
                }
            }
        }
        if (!showBoxes) {
            items(items, key = { "sku-${it.id}" }) { item ->
                FscmCard(Modifier.fillMaxWidth(), padding = 12, spacing = 4) {
                    Text(item.skuCode.ifBlank { item.productName.ifBlank { "SKU-${item.id}" } }, fontWeight = FontWeight.Bold, color = FscmBrandDeep)
                    Text(item.productName.ifBlank { item.skuName }, color = FscmInkSoft, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(stringResource(R.string.business_received_expected_boxes, item.receivedBoxCount, item.expectedBoxCount), color = FscmInkStrong)
                }
            }
        } else {
            items(state.boxLabels, key = { "label-${it.id}" }) { label ->
                FscmCard(Modifier.fillMaxWidth(), padding = 12, spacing = 4) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(label.labelCode.ifBlank { label.boxNo }, fontWeight = FontWeight.Bold, color = FscmBrandDeep, modifier = Modifier.weight(1f))
                        ReceiptStatus(label.status)
                    }
                    Text(listOf(label.skuCode, label.caseSpecName).filter(String::isNotBlank).joinToString(" · ").ifBlank { stringResource(R.string.business_no_sku_info) }, color = FscmInkSoft)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CentralStation(
    loading: Boolean,
    submitting: Boolean,
    recent: List<CentralReceiptScanResult>,
    last: CentralReceiptScanResult?,
    error: UiText?,
    message: UiText?,
    refresh: () -> Unit,
    dismiss: () -> Unit,
    scanner: @Composable (Boolean) -> Unit,
    retry: ((Long) -> Unit)? = null,
    cancel: ((Long) -> Unit)? = null,
    overview: @Composable () -> Unit,
    content: LazyListScope.() -> Unit,
) {
    val list = rememberLazyListState()
    var expanded by rememberSaveable { mutableStateOf(false) }
    var removing by remember { mutableStateOf<CentralReceiptScanResult?>(null) }
    val latest = last?.let { scan -> recent.firstOrNull { it.pendingOperationId == scan.pendingOperationId && scan.pendingOperationId > 0 } ?: scan }
    val history = if (latest == null) recent else recent - latest
    val requestUndo: ((CentralReceiptScanResult) -> Unit)? = if (cancel == null) null else { scan -> removing = scan }
    LaunchedEffect(last, error, message) { if (last != null || error != null || message != null) list.scrollToItem(0) }
    Column(Modifier.fillMaxSize().background(FscmPageTop).imePadding()) {
        if (submitting) LinearProgressIndicator(Modifier.fillMaxWidth())
        PullToRefreshBox(loading && recent.isEmpty() && last == null, refresh, Modifier.weight(1f)) {
            LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                (error ?: message)?.let { item { ReceivingNotice(it.resolve(), if (error != null) FscmDangerInk else FscmBrandDeep, dismiss) } }
                if (latest != null) item { CentralScanCard(latest, submitting, retry, requestUndo) }
                item { overview() }
                if (history.isNotEmpty()) {
                    item {
                        Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("${stringResource(R.string.business_recent_scans)} (${history.size})", Modifier.weight(1f), fontWeight = FontWeight.Bold)
                            Text(stringResource(if (expanded) R.string.od_collapse else R.string.od_expand), color = FscmBrandDeep)
                        }
                    }
                    if (expanded) items(history) { scan -> CentralScanCard(scan, submitting, retry, requestUndo) }
                }
                content()
            }
        }
        scanner(!submitting && removing == null)
    }
    removing?.let { scan ->
        UndoReceipt(scan.code(), {
            removing = null
            val current = recent.firstOrNull { it.pendingOperationId == scan.pendingOperationId } ?: latest?.takeIf { it.pendingOperationId == scan.pendingOperationId }
            if (current?.canUndo() == true) cancel?.invoke(current.pendingOperationId)
        }, { removing = null })
    }
}

private fun CentralReceiptScanResult.code() = item?.labelCode.orEmpty().ifBlank { item?.boxNo.orEmpty() }
private fun CentralReceiptScanResult.canUndo() = pendingOperationId > 0 && syncStatus in setOf("pending", "retryable", "rejected")

@Composable
private fun CentralScanCard(scan: CentralReceiptScanResult, busy: Boolean, retry: ((Long) -> Unit)?, remove: ((CentralReceiptScanResult) -> Unit)?) {
    val problem = scan.syncStatus in setOf("retryable", "rejected")
    val color = when {
        problem -> FscmDangerInk
        scan.isSuccessfulScanResult() -> FscmSuccessInk
        else -> FscmWarningInk
    }
    val result = when {
        problem -> scan.message.ifBlank { businessStatusText(scan.syncStatus) }
        scan.duplicate -> stringResource(R.string.rcv_duplicate)
        scan.status == "pending_validation" -> stringResource(R.string.rcv_validation)
        scan.isSuccessfulScanResult() -> stringResource(if (scan.localFallback) R.string.rcv_local else R.string.receiving_received)
        else -> scan.message.ifBlank { stringResource(R.string.business_unrecognized_box_label) }
    }
    FscmCard(Modifier.fillMaxWidth(), padding = 12, spacing = 4) {
        Text(scan.code().ifBlank { stringResource(R.string.business_unrecognized_box_label) }, fontWeight = FontWeight.Bold, color = FscmBrandDeep)
        val stacked = problem || LocalDensity.current.fontScale > 1.15f
        if (stacked) Text(result, color = color, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, itemVerticalAlignment = Alignment.CenterVertically) {
            if (!stacked) Text(result, Modifier.weight(1f), color = color, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
            if (problem && retry != null) TextButton(onClick = { retry(scan.pendingOperationId) }, enabled = !busy) { Text(stringResource(R.string.common_retry)) }
            if (scan.canUndo() && remove != null) TextButton(onClick = { remove(scan) }, enabled = !busy) { Text(stringResource(R.string.rcv_undo), color = FscmDangerInk) }
        }
    }
}
