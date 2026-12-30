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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.google.samples.apps.nowinandroid.R
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmBrandDeep
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmBrandMain
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmBrandSoft
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmDangerInk
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmInkSoft
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmPageTop
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmSuccessInk
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmSurfaceRaised
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmWarningInk
import com.google.samples.apps.nowinandroid.core.ui.BarcodeScanner
import com.google.samples.apps.nowinandroid.fscm.data.ContainerBox
import com.google.samples.apps.nowinandroid.fscm.data.ContainerDraft
import com.google.samples.apps.nowinandroid.fscm.data.ContainerEvent
import com.google.samples.apps.nowinandroid.fscm.data.ContainerUploadFailure
import com.google.samples.apps.nowinandroid.fscm.data.ExceptionStep
import com.google.samples.apps.nowinandroid.fscm.device.ScannerInputMode
import com.google.samples.apps.nowinandroid.fscm.ui.components.FscmCard

@Composable
fun InboundSessionScreen(
    sessionId: Long,
    viewModel: ContainerWorkViewModel = hiltViewModel(key = "inbound-container-$sessionId"),
    onSwitchOrder: (Long) -> Unit = {},
    onComplete: () -> Unit = {},
) {
    val vm = viewModel
    val state by vm.state.collectAsStateWithLifecycle()
    var legacy by rememberSaveable(sessionId) { mutableStateOf(false) }
    LaunchedEffect(sessionId) { vm.load(sessionId) }
    if (legacy || state.legacy) {
        LegacyInboundSessionScreen(sessionId)
        ScanAwareBackHandler(legacy) { legacy = false }
        return
    }
    val run = state.run
    val container = state.selected
    val draft = run?.draft?.takeIf { state.editing && state.active }
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scanner by vm.scannerState.collectAsStateWithLifecycle()
    var camera by remember { mutableStateOf("") }
    var requested by remember { mutableStateOf("") }
    var management by remember(run?.id, state.tab) { mutableStateOf(false) }
    val enabled = state.orderChoice == null && state.active && state.catalog != null && !state.savingMove && camera.isEmpty() && !state.processingPhoto
    val step = draft?.step
    val showScanner = !state.editing || step == ExceptionStep.Link || step == ExceptionStep.Location
    val working = state.active && state.catalog != null && !state.editing
    val scanning = working && state.tab == ContainerTab.Scan
    val choosingBox = working && state.tab == ContainerTab.Missing
    // null = browsing with live receipt input, including when the list is expanded.
    var search by rememberSaveable(choosingBox, run?.id) { mutableStateOf<String?>(null) }
    val onBroadcast by rememberUpdatedState<(String) -> Unit> { code ->
        if (enabled && showScanner) {
            if (search != null) search = code.cleanScanInput() else vm.scan(code)
        }
    }
    ScannerInputScope(enabled && showScanner)
    DisposableEffect(owner, vm) {
        vm.register(owner) { code -> onBroadcast(code) }
        onDispose { vm.unregister() }
    }
    DisposableEffect(vm) { onDispose { vm.leaveOrder() } }
    state.orderChoice?.let { choice ->
        val target = choice.order
        ScanAwareAlertDialog(
            onDismissRequest = vm::clearOrderChoice,
            containerColor = FscmSurfaceRaised,
            title = { Text(stringResource(if (target == null) R.string.cw_unverified_title else R.string.cw_other_order_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.cw_current_order, state.info?.order.orEmpty()))
                    if (target != null) Text(stringResource(R.string.cw_other_order, target.code), color = FscmBrandDeep, fontWeight = FontWeight.Bold)
                    Text(stringResource(if (target == null) R.string.cw_unverified_hint else R.string.cw_other_order_hint))
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (vm.state.value.orderChoice == choice) {
                        if (target == null) {
                            vm.clearOrderChoice()
                            vm.refresh()
                        } else {
                            vm.leaveOrder()
                            onSwitchOrder(target.sessionId)
                        }
                    }
                }) { Text(stringResource(if (target == null) R.string.common_refresh else R.string.cw_switch_order)) }
            },
            dismissButton = {
                TextButton(onClick = { vm.continueHere(choice) }) { Text(stringResource(if (target == null) R.string.cw_keep_one else R.string.cw_keep_order)) }
            },
        )
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) camera = requested else vm.cameraError()
    }
    val openCamera: (String) -> Unit = { role ->
        requested = role
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            camera = role
        } else {
            permission.launch(Manifest.permission.CAMERA)
        }
    }
    var query by rememberSaveable(state.tab, run?.id) { mutableStateOf("") }
    val moving = state.tab == ContainerTab.Move && state.active
    val locationPage = moving || state.active && state.tab == ContainerTab.Location
    val atLocation = if (locationPage && run != null) {
        state.progress.collected.filter { it.location.equals(run.location, true) }
            .sortedByDescending { state.progress.receipts[it.plan]?.seq ?: 0 }
    } else {
        emptyList()
    }
    val selectable = atLocation.mapNotNull { state.progress.receipts[it.plan] }
    val batch = selectable.filter { it.seq > (run?.batchAfter ?: 0L) }.map { it.id }.toSet()
    var chosen by remember(run?.id, run?.location, moving) { mutableStateOf(emptySet<String>()) }
    val picked = chosen.intersect(selectable.map { it.id }.toSet())
    val input = remember(run?.id, state.editing, step, moving) { mutableStateOf("") }
    val list = rememberLazyListState()
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(state.tab, state.savingMove, state.editing, step) { keyboard?.hide() }
    LaunchedEffect(state.tab, state.editing, step, state.latest?.id, run?.id, state.error) { list.scrollToItem(0) }
    ScanAwareBackHandler(working && !scanning) {
        if (search != null) {
            keyboard?.hide()
            search = null
        } else {
            vm.tab(ContainerTab.Scan)
        }
    }
    ScanAwareBackHandler(state.editing) { vm.returnToScan() }
    Column(Modifier.fillMaxSize().background(FscmPageTop).imePadding()) {
        if ((!scanning && state.refreshing) || state.processingPhoto) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (scanning) ScanHeader(state, vm)
        state.uploadFailure?.let { failure ->
            val label = when (failure) {
                ContainerUploadFailure.SignIn -> R.string.cw_upload_login
                ContainerUploadFailure.Permission -> R.string.cw_upload_denied
                ContainerUploadFailure.Connection -> R.string.cw_upload_network
                ContainerUploadFailure.Rejected -> R.string.cw_upload_rejected
            }
            Text(stringResource(label), Modifier.padding(horizontal = 12.dp), color = FscmWarningInk, style = MaterialTheme.typography.bodySmall)
        }
        if (choosingBox) {
            MissingCartons(state, vm, search, { search = it }, Modifier.weight(1f))
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!scanning && !locationPage && draft == null) {
                    item {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(state.info?.order.orEmpty(), color = FscmBrandDeep, fontWeight = FontWeight.Bold)
                                if (container != null) Text(stringResource(R.string.cw_container, container.number.ifBlank { container.id.toString() }), fontWeight = FontWeight.Bold)
                            }
                            if (container != null && state.info?.items.orEmpty().size > 1) {
                                TextButton(onClick = vm::switchContainer) { Text(stringResource(R.string.cw_choose)) }
                            }
                            TextButton(onClick = vm::refresh) { Text(stringResource(R.string.cw_retry)) }
                        }
                        if (state.stale) Text(stringResource(R.string.collection_refresh_failed), color = FscmWarningInk)
                    }
                    if (state.oldDraft) {
                        item {
                            OutlinedButton(onClick = { legacy = true }) { Text(stringResource(R.string.cw_legacy)) }
                        }
                    }
                }
                state.error?.let { error ->
                    item { Text(error.resolve(), color = FscmDangerInk, fontWeight = FontWeight.Bold) }
                }
                if (container == null) {
                    item { Text(stringResource(if (state.info != null) R.string.cw_choose else R.string.inbound_snapshot_not_ready)) }
                    items(state.info?.items.orEmpty(), key = { it.id }) { row ->
                        FscmCard(Modifier.fillMaxWidth(), onClick = { vm.select(row) }) {
                            Text(stringResource(R.string.cw_container, row.number.ifBlank { row.id.toString() }), color = FscmBrandDeep, fontWeight = FontWeight.Bold)
                            Text(stringResource(R.string.collection_plan, row.planned))
                            if (row.settled) Text(stringResource(R.string.cw_settled), color = FscmSuccessInk)
                        }
                    }
                } else if (run != null && state.catalog != null) {
                    if (draft != null) {
                        item { ExceptionEditor(state, draft, vm, openCamera) }
                    } else if (scanning) {
                        item { ScanSummary(state, vm) }
                    } else if (locationPage) {
                        item {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.cw_location_count, run.location, atLocation.size), Modifier.weight(1f), color = FscmBrandDeep, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            }
                            if (moving) {
                                TextButton(onClick = { chosen = if (picked == batch) emptySet() else batch }, enabled = batch.isNotEmpty()) {
                                    Checkbox(checked = picked == batch && batch.isNotEmpty(), onCheckedChange = null)
                                    Text(stringResource(R.string.cw_move_batch, batch.size), Modifier.padding(start = 8.dp))
                                }
                            } else if (selectable.isNotEmpty()) {
                                OutlinedButton(onClick = { vm.tab(ContainerTab.Move) }) { Text(stringResource(R.string.inbound_change_location)) }
                            }
                        }
                        val boxes = if (moving) atLocation.filter { it.plan in state.progress.receipts } else atLocation
                        if (boxes.isEmpty()) item { Text(stringResource(R.string.cw_no_data), color = FscmInkSoft) }
                        items(boxes, key = { it.plan }) { box ->
                            val receipt = state.progress.receipts[box.plan]
                            val id = receipt?.id
                            val toggle: (() -> Unit)? = if (moving && id != null && !state.savingMove) {
                                { chosen = if (id in picked) picked - id else picked + id }
                            } else {
                                null
                            }
                            FscmCard(Modifier.fillMaxWidth(), padding = 12, onClick = toggle) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (moving) Checkbox(checked = id in picked, onCheckedChange = null, modifier = Modifier.padding(end = 12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(box.code, color = FscmBrandDeep, fontWeight = FontWeight.Bold)
                                        val sku = if (box.mixed) stringResource(R.string.collection_mixed) else box.sku.ifBlank { box.name }
                                        val pcs = if (box.quantity > 0) stringResource(R.string.cw_pieces, box.quantity) else ""
                                        Text(listOf(sku, pcs).filter(String::isNotBlank).joinToString(" · "))
                                        if (!moving && box.operator.isNotBlank()) Text(box.operator, color = FscmInkSoft, style = MaterialTheme.typography.bodySmall)
                                    }
                                    if (!moving && receipt != null) DeleteBinScan(receipt, vm)
                                }
                            }
                        }
                    } else {
                        item {
                            Text(
                                stringResource(R.string.collection_document_progress, state.progress.collected.size, container.planned),
                                fontWeight = FontWeight.Bold,
                                color = FscmBrandDeep,
                            )
                            if (!state.active) {
                                val status = when {
                                    (run.settled || container.settled) && state.events.any { it.pending } -> R.string.cw_settling
                                    run.settled || container.settled || state.info?.status == "completed" -> R.string.cw_settled
                                    run.finished -> R.string.cw_finished
                                    else -> R.string.cw_finishing
                                }
                                Text(stringResource(status), color = FscmWarningInk)
                            } else if (run.token.isBlank() && (state.routed.total == 0 || state.events.isNotEmpty())) {
                                Text(stringResource(R.string.cw_unregistered), color = FscmWarningInk)
                            }
                            if (state.routed.total > 0) {
                                Text(
                                    stringResource(R.string.cw_routed, state.routed.total, state.routed.pending),
                                    color = if (state.routed.pending > 0) FscmWarningInk else FscmBrandDeep,
                                )
                            }
                        }
                        item {
                            ContainerFilters(state, vm) { management = !management }
                            if (state.active && run.draft != null) DraftNotice(state, vm)
                        }
                        if (management && working) {
                            item {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        stringResource(R.string.cw_finish_note, container.number.ifBlank { container.id.toString() }),
                                        color = FscmInkSoft,
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    OutlinedButton(
                                        onClick = {
                                            management = false
                                            vm.finish()
                                        },
                                        enabled = enabled && run.draft == null,
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                    ) { Text(stringResource(R.string.cw_seal), color = FscmDangerInk) }
                                }
                            }
                        }
                        records(state, vm, query) { query = it }
                    }
                } else if (!state.refreshing) {
                    item { Text(stringResource(R.string.inbound_snapshot_required), color = FscmWarningInk) }
                }
            }
        }
        if (state.active && run != null && state.catalog != null && search == null) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                if (showScanner) {
                    val title = when {
                        moving -> R.string.inbound_new_location
                        step == ExceptionStep.Link && run.location.isNotBlank() -> R.string.cw_link
                        draft == null && run.location.isBlank() && state.nextLocation -> R.string.cw_next_location
                        draft != null || run.location.isBlank() -> R.string.inbound_scan_location
                        else -> R.string.cw_scan
                    }
                    if (moving && state.moveTarget.isNotBlank()) {
                        Text(stringResource(R.string.cw_move_route, run.location, state.moveTarget), color = FscmBrandDeep, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
                    }
                    // Preserve scanner focus on the log, location and uncollected pages.
                    val inlineFilter = working && when (state.tab) {
                        ContainerTab.Collected, ContainerTab.Extra, ContainerTab.Exceptions -> true
                        else -> false
                    }
                    PdaScanInput(
                        title = stringResource(title),
                        value = input.value,
                        loading = !enabled,
                        broadcastMode = scanner.effectiveMode == ScannerInputMode.IntentBroadcast,
                        onValueChange = { handleInboundKeyboardInput(input, it, it.hasScanTerminator(), vm::scan) },
                        onSubmit = { handleInboundKeyboardInput(input, input.value, true, vm::scan) },
                        onHardwareScan = vm::scan,
                        nativeField = !inlineFilter,
                        cameraLabel = if (step == ExceptionStep.Location) stringResource(R.string.cw_scan_bin) else null,
                        onCamera = { openCamera("scan") },
                    )
                }
                if (moving) {
                    Button(
                        onClick = { vm.move(picked) },
                        enabled = enabled && picked.isNotEmpty() && state.moveTarget.isNotBlank(),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    ) { Text(stringResource(R.string.cw_move_confirm, picked.size)) }
                } else if (scanning) {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = {
                                input.value = ""
                                vm.completeLocation()
                            },
                            enabled = enabled && run.location.isNotBlank(),
                            modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = FscmBrandMain, contentColor = FscmSurfaceRaised),
                        ) {
                            Text(stringResource(R.string.cw_location_done), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        }
                        IconButton(
                            onClick = { vm.uploadNow(onComplete) },
                            enabled = enabled,
                            modifier = Modifier.size(52.dp).background(FscmBrandSoft, RoundedCornerShape(16.dp)),
                        ) {
                            Icon(Icons.Rounded.Sync, stringResource(R.string.cw_finish), Modifier.size(28.dp), tint = FscmBrandDeep)
                        }
                    }
                } else if (step == ExceptionStep.First || step == ExceptionStep.Current) {
                    val first = step == ExceptionStep.First
                    Button(
                        onClick = { openCamera(if (first) "first" else "current") },
                        enabled = enabled,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp),
                    ) {
                        Icon(Icons.Rounded.CameraAlt, null)
                        Text(stringResource(if (first) R.string.cw_first else R.string.cw_current), Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleMedium)
                    }
                } else if (draft != null && step == ExceptionStep.Confirm) {
                    Button(
                        onClick = vm::confirm,
                        enabled = enabled && state.progress.missing.any { it.plan == draft.plan && it.exceptionEligible },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp),
                    ) { Text(stringResource(R.string.cw_confirm), style = MaterialTheme.typography.titleMedium) }
                }
                if (draft != null) {
                    DiscardDraft(draft, vm, enabled)
                } else if (working && !scanning && !choosingBox) {
                    ReturnToScanButton(enabled = !state.savingMove) { vm.returnToScan() }
                }
            }
        }
    }
    if (camera == "scan") {
        ScanAwareDialog(onDismissRequest = { camera = "" }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize()) {
                BarcodeScanner(onBarcodeDetected = {
                    camera = ""
                    vm.scan(it)
                }, modifier = Modifier.fillMaxSize())
                Button(onClick = { camera = "" }, modifier = Modifier.align(Alignment.TopEnd)) { Text(stringResource(R.string.common_close)) }
            }
        }
    } else if (camera.isNotBlank() && run != null) {
        val role = camera
        val file = remember(run.id, role) { vm.cameraFile(run) }
        ProductCaptureCamera(
            file = file,
            isVideo = false,
            steps = listOf(stringResource(if (role == "first") R.string.cw_first else R.string.cw_current)),
            onReady = {
                camera = ""
                vm.attach(run, role, file)
            },
            onFailure = {
                camera = ""
                vm.cameraError()
            },
            onClose = {
                camera = ""
                file.delete()
            },
        )
    }
}

private val ContainerEvent.isExceptionReceipt: Boolean get() = accepted && reason.isNotBlank()

@Composable
private fun ScanHeader(state: ContainerWorkState, vm: ContainerWorkViewModel) {
    val run = state.run ?: return
    val container = state.selected ?: return
    val reference = state.latest?.takeIf {
        state.error == null && it.canPickBox && it.id !in state.progress.linkedSources
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.cw_container, container.number.ifBlank { container.id.toString() }),
                Modifier.weight(1f),
                color = FscmBrandDeep,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            val conflicts = state.progress.review.count { it.moveJson.isNotEmpty() }
            if (conflicts > 0) {
                TextButton(onClick = { vm.tab(ContainerTab.Review) }) {
                    Text(stringResource(R.string.cw_review) + " " + conflicts, color = FscmDangerInk)
                }
            } else if (state.stale || run.token.isBlank()) {
                Text(stringResource(R.string.cw_offline), color = FscmWarningInk, style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = { vm.tab(ContainerTab.Recent) }) { Text(stringResource(R.string.cw_details)) }
        }
        ContainerProgressPanel(
            planned = container.planned,
            progress = state.progress,
            onMissing = { vm.tab(ContainerTab.Missing, reference) },
            onExceptions = { vm.tab(ContainerTab.Exceptions) },
        )
    }
}

@Composable
private fun ScanSummary(state: ContainerWorkState, vm: ContainerWorkViewModel) {
    val run = state.run ?: return
    val event = state.latest.takeIf { state.error == null }
    FscmCard(Modifier.fillMaxWidth(), padding = 12, spacing = 4) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (run.location.isBlank()) {
                Text(stringResource(if (state.nextLocation) R.string.cw_bin_done else R.string.cw_location), color = FscmInkSoft)
            } else {
                val count = state.progress.locationCounts[run.location.uppercase()] ?: 0
                TextButton(onClick = { vm.tab(ContainerTab.Location) }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.cw_here, count), fontWeight = FontWeight.Bold)
                }
                val reviews = state.progress.reviewsAt(run.location)
                if (reviews > 0) {
                    TextButton(onClick = { vm.tab(ContainerTab.Review) }) {
                        Text(stringResource(R.string.cw_here_reviews, reviews), color = FscmWarningInk)
                    }
                }
                if (state.progress.receipts.values.any { it.location == run.location }) {
                    OutlinedButton(onClick = { vm.tab(ContainerTab.Move) }, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.inbound_change_location))
                    }
                }
            }
        }
        Text(
            run.location.ifBlank { stringResource(if (state.nextLocation) R.string.cw_next_location else R.string.inbound_scan_location) },
            style = MaterialTheme.typography.headlineLarge,
            color = FscmBrandDeep,
            fontWeight = FontWeight.Bold,
        )
        if (event != null) {
            HorizontalDivider()
            LatestCarton(event, state.catalog?.plans?.get(event.plan), vm)
            if (state.active && event.canReportSecond && event.id !in state.progress.linkedSources) {
                ReportSecondButton(event, vm)
            }
        }
    }
    if (run.draft != null) DraftNotice(state, vm)
}

@Composable
private fun MoveLine(event: ContainerEvent) {
    val move = requireNotNull(event.move)
    val review = event.status == "review"
    val status = when {
        review -> R.string.cw_move_conflict
        event.pending -> R.string.cw_move_local
        else -> R.string.cw_move_done
    }
    Text(stringResource(status, move.receipts.size), color = if (review) FscmDangerInk else FscmSuccessInk, fontWeight = FontWeight.Bold)
    Text(stringResource(R.string.cw_move_route, move.from, event.location), color = FscmInkSoft)
    if (event.delivery == "conflict" || event.delivery == "blocked") {
        Text(stringResource(R.string.cw_delivery_issue), color = FscmDangerInk)
    } else if (event.processing) {
        Text(stringResource(R.string.cw_processing), color = FscmWarningInk)
    }
}

@Composable
private fun ReportSecondButton(event: ContainerEvent, vm: ContainerWorkViewModel) {
    var confirming by remember(event.id) { mutableStateOf(false) }
    OutlinedButton(onClick = { confirming = true }) {
        Text(stringResource(R.string.cw_report_second, event.location))
    }
    if (confirming) {
        ScanAwareAlertDialog(
            onDismissRequest = { confirming = false },
            containerColor = FscmSurfaceRaised,
            title = { Text(stringResource(R.string.cw_report_second, event.location)) },
            text = { Text(stringResource(R.string.cw_second_hint, event.raw, event.location)) },
            confirmButton = {
                Button(onClick = {
                    confirming = false
                    vm.reportSecond(event)
                }) { Text(stringResource(R.string.cw_second_submit)) }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

@Composable
private fun DeleteBinScan(event: ContainerEvent, vm: ContainerWorkViewModel) {
    val state = vm.state.value
    if (!event.editableScan || !state.active || state.run?.draft?.source == event.id || event.id in state.progress.linkedSources) return
    val code = state.catalog?.plans?.get(event.plan)?.code?.takeIf { it.isNotBlank() } ?: event.raw
    var confirming by remember(event.id) { mutableStateOf(false) }
    TextButton(onClick = { confirming = true }, modifier = Modifier.heightIn(min = 48.dp)) {
        Icon(Icons.Rounded.Delete, null, Modifier.size(20.dp), tint = FscmDangerInk)
        Text(stringResource(R.string.common_delete), Modifier.padding(start = 4.dp), color = FscmDangerInk)
    }
    if (confirming) {
        ScanAwareAlertDialog(
            onDismissRequest = { confirming = false },
            containerColor = FscmSurfaceRaised,
            title = { Text(stringResource(R.string.cw_delete_scan)) },
            text = { Text(stringResource(R.string.cw_delete_confirm, code, event.location)) },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    vm.discardScan(event)
                }) { Text(stringResource(R.string.common_delete), color = FscmDangerInk) }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

@Composable
private fun LatestCarton(event: ContainerEvent, box: ContainerBox?, vm: ContainerWorkViewModel) {
    if (event.moveJson.isNotEmpty()) {
        MoveLine(event)
        return
    }
    val duplicate = event.status == "duplicate"
    val color = when {
        duplicate -> FscmDangerInk
        event.isExceptionReceipt -> FscmSurfaceRaised
        event.accepted -> FscmSuccessInk
        else -> FscmWarningInk
    }
    val status = when {
        duplicate -> R.string.cw_dup
        event.status == "resolved" -> R.string.cw_resolved
        event.isExceptionReceipt -> R.string.cw_exception_success
        event.accepted -> R.string.cw_scan_success
        else -> R.string.cw_review
    }
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = if (event.isExceptionReceipt) {
                Modifier.fillMaxWidth().background(FscmSuccessInk, RoundedCornerShape(10.dp)).padding(8.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite }
            } else if (event.editableScan) {
                Modifier.heightIn(min = 48.dp)
            } else {
                Modifier
            },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (event.accepted) Icon(Icons.Rounded.CheckCircle, null, tint = color, modifier = Modifier.size(20.dp))
            Text(stringResource(status), color = color, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
        }
        DeleteBinScan(event, vm)
        if (event.accepted && event.unplanned) {
            Text(
                stringResource(R.string.cw_stat_extra),
                modifier = Modifier.background(FscmBrandSoft, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 2.dp),
                color = FscmBrandDeep,
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
    if (duplicate) {
        Text(stringResource(R.string.cw_original, event.firstLocation.ifBlank { "—" }), color = color, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
    } else if (!event.accepted && event.reason.isNotBlank()) {
        Text(stringResource(R.string.cw_target_location, event.location), color = color)
    }
    if (event.status == "review" && event.reason.isBlank()) {
        val delivery = when {
            event.delivery == "conflict" || event.delivery == "blocked" -> R.string.cw_delivery_issue
            event.editableScan -> R.string.cw_bin_saved
            event.processing -> R.string.cw_processing
            event.pending -> R.string.cw_upload
            else -> R.string.cw_uploaded
        }
        Text(
            stringResource(R.string.cw_saved_at, event.location) + " · " + stringResource(delivery),
            color = FscmWarningInk,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        Text(box?.code?.takeIf { it.isNotBlank() } ?: event.raw, fontWeight = FontWeight.Bold)
        ReviewHint(event)
        return
    }
    if (box != null) {
        val sku = when {
            box.mixed -> stringResource(R.string.collection_mixed)
            else -> box.sku.ifBlank { box.name }
        }
        if (sku.isNotBlank()) Text(sku, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        if (box.quantity > 0) {
            Text(stringResource(R.string.cw_pieces, box.quantity), style = MaterialTheme.typography.headlineLarge, color = FscmBrandDeep, fontWeight = FontWeight.Bold)
        }
    }
    if (event.status == "review") ReviewHint(event)
    val label = box?.code?.takeIf { it.isNotBlank() } ?: event.raw
    if (label.isNotBlank()) Text(label, color = FscmInkSoft, style = MaterialTheme.typography.bodyMedium)
    if (event.editableScan) Text(stringResource(R.string.cw_bin_saved), color = FscmInkSoft, style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun ReturnToScanButton(enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp).heightIn(min = 52.dp),
    ) { Text(stringResource(R.string.cw_back_scan), fontWeight = FontWeight.Bold) }
}

@Composable
private fun ContainerFilters(state: ContainerWorkState, vm: ContainerWorkViewModel, onManage: () -> Unit) {
    val p = state.progress
    val labels = mapOf(
        ContainerTab.Recent to (R.string.cw_recent to null),
        ContainerTab.Collected to (R.string.collection_collected to p.collected.size),
        ContainerTab.Missing to (R.string.cw_missing to p.missing.size),
        ContainerTab.Exceptions to (R.string.cw_exception_received to p.exceptions.size),
        ContainerTab.Extra to (R.string.cw_extra to p.extra.size),
        ContainerTab.Processing to (R.string.cw_processing to p.processing.size),
        ContainerTab.Upload to (R.string.cw_upload to p.upload.size),
        ContainerTab.Review to (R.string.cw_review to p.review.size),
    )
    var expanded by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            val (title, total) = labels[state.tab] ?: labels.getValue(ContainerTab.Recent)
            OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(stringResource(title) + (total?.let { " $it" } ?: ""), modifier = Modifier.weight(1f, fill = false))
                Icon(Icons.Rounded.ArrowDropDown, contentDescription = null)
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                labels.forEach { (tab, data) ->
                    val (label, count) = data
                    DropdownMenuItem(
                        text = { Text(stringResource(label) + (count?.let { " $it" } ?: "")) },
                        onClick = {
                            expanded = false
                            vm.tab(tab)
                        },
                    )
                }
            }
        }
        if (state.active) TextButton(onClick = onManage) { Text(stringResource(R.string.cw_manage)) }
    }
    if (p.upload.isNotEmpty() || p.processing.isNotEmpty() || p.review.isNotEmpty()) {
        FlowRow {
            if (p.processing.isNotEmpty()) {
                TextButton(onClick = { vm.tab(ContainerTab.Processing) }) {
                    Text(stringResource(R.string.cw_processing) + " " + p.processing.size)
                }
            }
            if (p.upload.isNotEmpty()) {
                TextButton(onClick = { vm.tab(ContainerTab.Upload) }) {
                    Text(stringResource(R.string.cw_upload) + " " + p.upload.size)
                }
            }
            if (p.review.isNotEmpty()) {
                TextButton(onClick = { vm.tab(ContainerTab.Review) }) {
                    Text(stringResource(R.string.cw_review) + " " + p.review.size, color = FscmWarningInk)
                }
            }
        }
    }
}

private fun LazyListScope.records(state: ContainerWorkState, vm: ContainerWorkViewModel, query: String, onQuery: (String) -> Unit) {
    val p = state.progress
    val boxes = when (state.tab) {
        ContainerTab.Collected -> p.collected
        ContainerTab.Missing -> p.missing
        ContainerTab.Extra -> p.extra
        ContainerTab.Exceptions -> p.exceptions
        else -> null
    }
    val events = when (state.tab) {
        ContainerTab.Exceptions -> p.duplicateAttempts
        ContainerTab.Processing -> p.processing
        ContainerTab.Upload -> p.upload
        ContainerTab.Review -> p.review
        ContainerTab.Scan, ContainerTab.Recent -> state.events.take(30)
        else -> emptyList()
    }
    if (boxes != null) {
        item {
            OutlinedTextField(
                query,
                onQuery,
                label = { Text(stringResource(R.string.cw_search)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                keyboardOptions = KeyboardOptions(showKeyboardOnFocus = !usesPdaInput()),
            )
        }
        val matching = if (query.isBlank()) {
            boxes
        } else {
            boxes.filter { row ->
                listOf(row.code, row.number, row.product, row.name, row.sku, row.supplier).any { it.contains(query.trim(), ignoreCase = true) }
            }
        }
        if (matching.isEmpty() && boxes.isNotEmpty()) item { Text(stringResource(R.string.cw_no_data)) }
        items(matching, key = { "box-${it.plan}" }) { row ->
            FscmCard(Modifier.fillMaxWidth(), padding = 12) { BoxLine(row) }
        }
    }
    if (state.tab == ContainerTab.Exceptions && events.isNotEmpty()) {
        item { Text(stringResource(R.string.cw_duplicate_attempts), color = FscmInkSoft, fontWeight = FontWeight.Bold) }
    }
    if (state.tab == ContainerTab.Review && events.isNotEmpty()) {
        val groups = events.reviewGroups()
        item { Text(stringResource(R.string.cw_review_totals, events.size, groups.size), color = FscmInkSoft) }
        groups.forEach { rows ->
            item(key = rows.first().id) {
                FscmCard(Modifier.fillMaxWidth(), padding = 12) {
                    EventLine(rows.first(), vm)
                    if (rows.size > 1) {
                        var expanded by remember(rows.first().id) { mutableStateOf(false) }
                        TextButton(onClick = { expanded = !expanded }) {
                            Text(stringResource(if (expanded) R.string.cw_collapse else R.string.cw_show_scans, rows.size))
                        }
                        if (expanded) {
                            rows.drop(1).forEach { event ->
                                HorizontalDivider()
                                EventLine(event, vm)
                            }
                        }
                    }
                }
            }
        }
    } else {
        items(events, key = { it.id }) { event ->
            FscmCard(Modifier.fillMaxWidth(), padding = 12) { EventLine(event, vm) }
        }
    }
    if (events.isEmpty() && boxes.isNullOrEmpty()) item { Text(stringResource(R.string.cw_no_data), color = FscmInkSoft) }
}

private fun localScanTime(instant: String): String = exceptionRegistrationTime(instant, java.time.ZoneId.systemDefault().id)

@Composable
private fun BoxLine(row: ContainerBox) {
    Text(row.code, color = FscmBrandDeep, fontWeight = FontWeight.Bold)
    Text(listOf(row.name, row.sku, row.supplier).filter(String::isNotBlank).joinToString(" · ") + if (row.quantity > 0) " × ${row.quantity}" else "")
    if (row.mixed) Text(stringResource(R.string.collection_mixed))
    if (row.reason.isNotBlank()) ExceptionReason(row.reason)
    if (row.location.isNotBlank()) Text(listOf(row.location, row.operator, localScanTime(row.scannedAt)).filter(String::isNotBlank).joinToString(" · "), color = FscmInkSoft)
}

@Composable
private fun ExceptionReason(reason: String) {
    val label = when (reason) {
        "duplicate" -> R.string.cw_dup
        "damaged" -> R.string.cw_damaged
        else -> R.string.cw_unknown
    }
    Text(stringResource(label), color = FscmWarningInk)
}

@Composable
private fun firstReceiptInfo(event: ContainerEvent): String =
    stringResource(R.string.cw_dup_info, event.firstLocation.ifBlank { "—" }, event.firstOperator.ifBlank { "—" }, localScanTime(event.firstAt).ifBlank { "—" })

@Composable
private fun EventLine(event: ContainerEvent, vm: ContainerWorkViewModel) {
    if (event.moveJson.isNotEmpty()) {
        MoveLine(event)
        return
    }
    val duplicate = event.status == "duplicate"
    val review = event.status == "review"
    val color = if (duplicate) {
        FscmDangerInk
    } else if (review) {
        FscmWarningInk
    } else {
        FscmBrandDeep
    }
    val selected = vm.state.value.catalog?.plans?.get(event.plan)
    Text(selected?.code ?: event.raw.ifBlank { "#${event.plan}" }, color = color, fontWeight = FontWeight.Bold)
    if (event.raw.isNotBlank() && selected != null && event.raw != selected.code) Text(event.raw, color = color)
    if (selected != null && selected.sku.isNotBlank()) Text("${selected.sku} × ${selected.quantity}", color = FscmInkSoft)
    if (event.reason.isNotBlank()) ExceptionReason(event.reason)
    val status = when {
        duplicate -> R.string.cw_dup
        review -> R.string.cw_review
        event.status == "resolved" -> R.string.cw_resolved
        event.pending -> R.string.cw_local
        else -> R.string.cw_processed
    }
    Text(stringResource(status) + if (duplicate) "" else " · " + event.location, color = color)
    DeleteBinScan(event, vm)
    if (duplicate) Text(firstReceiptInfo(event), color = color)
    if (vm.state.value.active && event.canReportSecond && event.id !in vm.state.value.progress.linkedSources) {
        ReportSecondButton(event, vm)
    }
    if (review) {
        Text("#${event.seq} · " + localScanTime(event.at), color = FscmInkSoft)
        ReviewHint(event)
    }
    if (vm.state.value.active && event.canPickBox && event.id !in vm.state.value.progress.linkedSources) {
        TextButton(onClick = { vm.tab(ContainerTab.Missing, event) }) { Text(stringResource(R.string.cw_pick)) }
    }
    when {
        event.delivery == "conflict" || event.delivery == "blocked" -> Text(stringResource(R.string.cw_delivery_issue), color = FscmDangerInk)
        event.editableScan -> Text(stringResource(R.string.cw_bin_saved), color = FscmInkSoft)
        event.processing -> Text(stringResource(R.string.cw_processing), color = FscmWarningInk)
        event.pending -> Text(stringResource(R.string.cw_upload), color = FscmWarningInk)
    }
    if (event.photoPending) Text(stringResource(R.string.cw_photo_pending), color = FscmWarningInk)
    if (!event.pending && !event.photoPending) Text(stringResource(R.string.cw_uploaded), color = FscmSuccessInk)
}

@Composable
private fun ExceptionEditor(state: ContainerWorkState, draft: ContainerDraft, vm: ContainerWorkViewModel, camera: (String) -> Unit) {
    val run = state.run ?: return
    val box = state.catalog?.plans?.get(draft.plan) ?: ContainerBox(draft.plan, label = "#${draft.plan}")
    val step = draft.step
    val source = state.events.firstOrNull { it.id == draft.source }
    val number = when (step) {
        ExceptionStep.Reason, ExceptionStep.Link -> 1
        ExceptionStep.First, ExceptionStep.Current -> 2
        ExceptionStep.Location -> 3
        ExceptionStep.Confirm -> 4
    }
    FscmCard(Modifier.fillMaxWidth(), padding = 16, spacing = 12) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.cw_exception) + "   $number / 4", Modifier.weight(1f), color = FscmBrandDeep, fontWeight = FontWeight.Bold)
            if (draft.reason.isNotEmpty()) DraftActions(state, draft, vm, camera)
        }
        LinearProgressIndicator(progress = { number / 4f }, modifier = Modifier.fillMaxWidth())
        BoxLine(box)
        if (state.progress.missing.none { it.plan == draft.plan } || !box.exceptionEligible) {
            Text(stringResource(R.string.cw_stale_draft), color = FscmDangerInk)
        }
        HorizontalDivider()
        when (step) {
            ExceptionStep.Reason -> {
                Text(stringResource(R.string.cw_reason), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                listOf("duplicate" to R.string.cw_dup, "damaged" to R.string.cw_damaged, "unrecognized" to R.string.cw_unknown).forEach { (reason, label) ->
                    Button(
                        onClick = {
                            val ref = source?.takeIf { reason == "duplicate" && it.status == "duplicate" || reason == "unrecognized" && it.status == "review" }
                            vm.draft(ContainerDraft(box.plan, reason, ref?.raw.orEmpty(), ref?.id.orEmpty()))
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp),
                        shape = MaterialTheme.shapes.medium,
                    ) { Text(stringResource(label), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
                }
            }
            ExceptionStep.Link -> {
                Text(stringResource(R.string.cw_link), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                val recent = state.events.filter { it.status == "duplicate" && it.reason.isBlank() && it.id !in state.progress.linkedSources && it.plan != draft.plan }.take(5)
                if (recent.isNotEmpty()) {
                    var show by remember { mutableStateOf(false) }
                    Box {
                        TextButton(onClick = { show = true }) { Text(stringResource(R.string.cw_link_recent)) }
                        DropdownMenu(expanded = show, onDismissRequest = { show = false }) {
                            recent.forEach { event ->
                                DropdownMenuItem(
                                    text = { Text(event.raw + " · " + localScanTime(event.at)) },
                                    onClick = {
                                        show = false
                                        vm.draft(draft.copy(source = event.id, raw = event.raw))
                                    },
                                )
                            }
                        }
                    }
                }
            }
            ExceptionStep.First, ExceptionStep.Current -> {
                val first = step == ExceptionStep.First
                if (draft.reason == "duplicate") {
                    val code = source?.let { state.catalog?.plans?.get(it.plan)?.code } ?: draft.raw
                    Text(stringResource(R.string.cw_dup) + " · " + code, color = FscmInkSoft)
                    if (first) {
                        Text(
                            stringResource(R.string.cw_original, source?.firstLocation.orEmpty().ifBlank { "—" }),
                            style = MaterialTheme.typography.titleLarge,
                            color = FscmBrandDeep,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                val hint = when {
                    first -> R.string.cw_guide_first
                    draft.reason == "duplicate" -> R.string.cw_guide_second
                    draft.reason == "damaged" -> R.string.cw_guide_damage
                    else -> R.string.cw_guide_unknown
                }
                Text(stringResource(hint), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                CartonPhotoGuide(draft.reason, first)
                if (draft.photos.size > 1 && draft.photos.distinctBy { it.sha256 }.size < 2) Text(stringResource(R.string.cw_different), color = FscmDangerInk)
            }
            ExceptionStep.Location, ExceptionStep.Confirm -> {
                if (step == ExceptionStep.Location) {
                    Icon(Icons.Rounded.QrCodeScanner, null, tint = FscmBrandDeep, modifier = Modifier.size(48.dp))
                    Text(stringResource(R.string.cw_side_location), style = MaterialTheme.typography.titleLarge, color = FscmBrandDeep, fontWeight = FontWeight.Bold)
                } else {
                    Text(stringResource(R.string.cw_target_location, draft.location), style = MaterialTheme.typography.headlineSmall, color = FscmBrandDeep, fontWeight = FontWeight.Bold)
                }
                ExceptionReason(draft.reason)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    draft.photos.sortedBy { it.role != "first" }.forEach {
                        val title = stringResource(if (it.role == "first") R.string.cw_first else R.string.cw_current)
                        AsyncImage(model = vm.photo(run, it.id), contentDescription = title, modifier = Modifier.size(80.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun DraftActions(state: ContainerWorkState, draft: ContainerDraft, vm: ContainerWorkViewModel, camera: (String) -> Unit) {
    var expanded by remember(draft) { mutableStateOf(false) }
    var reset by remember(draft) { mutableStateOf(false) }
    Box {
        TextButton(onClick = { expanded = true }, enabled = !state.processingPhoto) { Text(stringResource(R.string.common_more)) }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            if (draft.reason.isNotEmpty()) {
                DropdownMenuItem(text = { Text(stringResource(R.string.cw_reason)) }, onClick = {
                    expanded = false
                    reset = true
                })
            }
            if (draft.complete) {
                DropdownMenuItem(text = { Text(stringResource(R.string.inbound_change_location)) }, onClick = {
                    expanded = false
                    vm.draft(draft.copy(location = ""))
                })
            }
            draft.photos.forEach { photo ->
                val label = if (photo.role == "first") R.string.cw_retake_first else R.string.cw_retake_current
                DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = {
                    expanded = false
                    camera(photo.role)
                })
            }
        }
    }
    if (reset) {
        ScanAwareAlertDialog(
            onDismissRequest = { reset = false },
            text = { Text(stringResource(R.string.cw_reset_reason)) },
            confirmButton = {
                Button(onClick = {
                    reset = false
                    vm.draft(ContainerDraft(draft.plan, ""))
                }) { Text(stringResource(R.string.common_confirm)) }
            },
            dismissButton = { TextButton(onClick = { reset = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

@Composable
private fun ReviewHint(event: ContainerEvent) {
    val message = when (event.message) {
        "现场上报同码第二箱，待主管核实并生成新箱唛" -> stringResource(R.string.cw_report_second, event.location)
        "箱唛状态或归属异常" -> stringResource(R.string.cw_label_exception)
        "集运已作废，扫描已保留，待主管核实后恢复补收" -> stringResource(R.string.cw_void_label)
        else -> event.message
    }
    if (message.isNotBlank()) Text(message, color = FscmWarningInk)
    if (event.needsSupervisor) {
        Text(stringResource(R.string.cw_supervisor), color = FscmWarningInk)
    } else if (event.reason.isBlank() && event.plan == 0L) {
        Text(stringResource(R.string.cw_check_label), color = FscmInkSoft)
    }
}

@Composable
internal fun DraftNotice(state: ContainerWorkState, vm: ContainerWorkViewModel) {
    val draft = state.run?.draft ?: return
    val label = state.catalog?.plans?.get(draft.plan)?.code?.ifBlank { null } ?: "#${draft.plan}"
    FscmCard(Modifier.fillMaxWidth(), padding = 12) {
        Text(stringResource(R.string.cw_saved_draft, label, draft.photos.size), color = FscmWarningInk, fontWeight = FontWeight.Bold)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { vm.edit(true) }, enabled = !state.processingPhoto) { Text(stringResource(R.string.cw_resume)) }
            DiscardDraft(draft, vm, !state.processingPhoto)
        }
    }
}

@Composable
private fun DiscardDraft(draft: ContainerDraft, vm: ContainerWorkViewModel, enabled: Boolean) {
    var confirm by remember(draft) { mutableStateOf(false) }
    TextButton(onClick = { confirm = true }, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(stringResource(R.string.cw_discard), color = FscmDangerInk, fontWeight = FontWeight.Bold)
    }
    if (confirm) {
        ScanAwareAlertDialog(
            onDismissRequest = { confirm = false },
            text = { Text(stringResource(R.string.cw_discard_confirm, draft.photos.size)) },
            confirmButton = {
                Button(onClick = {
                    confirm = false
                    if (vm.state.value.run?.draft == draft) vm.draft(null)
                }, enabled = enabled) { Text(stringResource(R.string.cw_discard)) }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}
