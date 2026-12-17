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
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmDangerInk
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmInkSoft
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmPageTop
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmSuccessInk
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmWarningInk
import com.google.samples.apps.nowinandroid.core.ui.BarcodeScanner
import com.google.samples.apps.nowinandroid.fscm.data.ContainerBox
import com.google.samples.apps.nowinandroid.fscm.data.ContainerDraft
import com.google.samples.apps.nowinandroid.fscm.data.ContainerEvent
import com.google.samples.apps.nowinandroid.fscm.device.ScannerInputMode
import com.google.samples.apps.nowinandroid.fscm.ui.components.FscmCard

@Composable
fun InboundSessionScreen(sessionId: Long, viewModel: ContainerWorkViewModel = hiltViewModel(key = "inbound-container-$sessionId")) {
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
    var finishing by remember { mutableStateOf(false) }
    var purchase by remember { mutableStateOf(false) }
    val enabled = state.active && state.catalog != null && !state.savingMove && !finishing && !purchase && camera.isEmpty() && !state.processingPhoto
    val canScan by rememberUpdatedState(enabled)
    ScannerInputScope(enabled)
    DisposableEffect(owner, vm) {
        vm.register(owner) { canScan }
        onDispose { vm.unregister() }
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
    var chosen by remember(run?.id, moving) { mutableStateOf(batch) }
    val picked = chosen.intersect(selectable.map { it.id }.toSet())
    val input = remember(run?.id, state.editing, state.linking, moving) { mutableStateOf("") }
    val list = rememberLazyListState()
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(state.tab, state.savingMove) { keyboard?.hide() }
    LaunchedEffect(state.tab, state.editing, state.latest?.id, run?.id) { list.scrollToItem(0) }
    val working = state.active && state.catalog != null && draft == null
    val scanning = working && state.tab == ContainerTab.Scan
    val choosingBox = working && state.tab == ContainerTab.Missing
    ScanAwareBackHandler(working && !scanning) { vm.tab(ContainerTab.Scan) }
    ScanAwareBackHandler(state.editing) { vm.edit(false) }
    Column(Modifier.fillMaxSize().background(FscmPageTop).imePadding()) {
        if ((!scanning && state.refreshing) || state.processingPhoto) LinearProgressIndicator(Modifier.fillMaxWidth())
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!scanning && !choosingBox && !locationPage && draft == null) {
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
                if (working) {
                    item { OutlinedButton(onClick = { vm.tab(ContainerTab.Scan) }) { Text(stringResource(R.string.cw_back_scan)) } }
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
                            TextButton(onClick = { vm.tab(ContainerTab.Scan) }) { Text(stringResource(R.string.cw_back_scan)) }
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
                        val id = state.progress.receipts[box.plan]?.id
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
                            }
                        }
                    }
                } else if (choosingBox) {
                    item {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.cw_missing) + " " + state.progress.missing.size, Modifier.weight(1f), fontWeight = FontWeight.Bold)
                            TextButton(onClick = { vm.tab(ContainerTab.Scan) }) { Text(stringResource(R.string.cw_back_scan)) }
                        }
                    }
                    records(state, vm, query) { query = it }
                } else {
                    item {
                        FscmCard(Modifier.fillMaxWidth(), padding = 12, spacing = 4) {
                            Text(stringResource(R.string.collection_document_progress, state.progress.collected.size, container.planned), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            if (state.active && run.token.isBlank()) Text(stringResource(R.string.cw_unregistered), color = FscmWarningInk)
                            if (!state.active) {
                                val status = when {
                                    (run.settled || container.settled) && state.events.any { it.pending } -> R.string.cw_settling
                                    run.settled || container.settled -> R.string.cw_settled
                                    run.finished -> R.string.cw_finished
                                    else -> R.string.cw_finishing
                                }
                                Text(stringResource(status), color = FscmWarningInk)
                            } else {
                                val locationText = if (run.location.isBlank()) {
                                    stringResource(R.string.inbound_scan_location)
                                } else {
                                    stringResource(R.string.cw_location_count, run.location, state.progress.locationCounts[run.location] ?: 0)
                                }
                                Text(locationText, style = MaterialTheme.typography.headlineSmall, color = FscmBrandDeep, fontWeight = FontWeight.Bold)
                                if (run.draft != null) {
                                    OutlinedButton(onClick = { vm.edit(true) }) { Text(stringResource(R.string.cw_resume)) }
                                }
                            }
                        }
                    }
                    item { ContainerFilters(state, vm) }
                    records(state, vm, query) { query = it }
                    item { PurchaseReceivingCard(sessionId) { purchase = it } }
                }
            } else if (!state.refreshing) {
                item { Text(stringResource(R.string.inbound_snapshot_required), color = FscmWarningInk) }
            }
        }
        if (state.active && run != null && state.catalog != null) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                val title = when {
                    moving -> R.string.inbound_new_location
                    state.linking -> R.string.cw_link
                    draft != null || run.location.isBlank() -> R.string.inbound_scan_location
                    else -> R.string.cw_scan
                }
                if (draft != null && draft.location.isNotBlank()) {
                    Text(
                        stringResource(R.string.cw_target_location, draft.location),
                        fontWeight = FontWeight.Bold,
                        color = FscmBrandDeep,
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                if (moving && state.moveTarget.isNotBlank()) {
                    Text(stringResource(R.string.cw_move_route, run.location, state.moveTarget), color = FscmBrandDeep, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
                }
                PdaScanInput(
                    title = stringResource(title),
                    value = input.value,
                    loading = !enabled,
                    broadcastMode = scanner.effectiveMode == ScannerInputMode.IntentBroadcast,
                    onValueChange = { handleInboundKeyboardInput(input, it, it.hasScanTerminator(), vm::scan) },
                    onSubmit = { handleInboundKeyboardInput(input, input.value, true, vm::scan) },
                    onCamera = { openCamera("scan") },
                )
                if (moving) {
                    Button(
                        onClick = { vm.move(picked) },
                        enabled = enabled && picked.isNotEmpty() && state.moveTarget.isNotBlank(),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    ) { Text(stringResource(R.string.cw_move_confirm, picked.size)) }
                } else if (scanning) {
                    OutlinedButton(onClick = { finishing = true }, enabled = enabled && run.draft == null, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.cw_finish)) }
                } else if (draft != null) {
                    Button(onClick = vm::confirm, enabled = enabled && draft.complete && state.catalog?.plans?.get(draft.plan)?.exceptionEligible == true, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(stringResource(R.string.cw_confirm)) }
                }
            }
        }
    }
    if (finishing && container != null) {
        ScanAwareAlertDialog(
            onDismissRequest = { finishing = false },
            text = { Text(stringResource(R.string.cw_finish_note, container.number.ifBlank { container.id.toString() })) },
            confirmButton = {
                Button(onClick = {
                    finishing = false
                    vm.finish()
                }) { Text(stringResource(R.string.common_confirm)) }
            },
            dismissButton = { TextButton(onClick = { finishing = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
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

@Composable
private fun ScanSummary(state: ContainerWorkState, vm: ContainerWorkViewModel) {
    val run = state.run ?: return
    val container = state.selected ?: return
    val event = state.latest.takeIf { state.error == null }
    val reference = event?.takeIf { it.moveJson.isEmpty() && !it.accepted && it.reason.isBlank() && it.id !in state.progress.linkedSources }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.cw_container, container.number.ifBlank { container.id.toString() }),
            Modifier.weight(1f),
            color = FscmInkSoft,
            style = MaterialTheme.typography.bodyMedium,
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
    FscmCard(Modifier.fillMaxWidth(), spacing = 8) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (run.location.isBlank()) {
                Text(stringResource(R.string.cw_location), color = FscmInkSoft)
            } else {
                val count = state.progress.locationCounts[run.location.uppercase()] ?: 0
                TextButton(onClick = { vm.tab(ContainerTab.Location) }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.cw_here, count), fontWeight = FontWeight.Bold)
                }
                if (state.progress.receipts.values.any { it.location == run.location }) {
                    OutlinedButton(onClick = { vm.tab(ContainerTab.Move) }, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.inbound_change_location))
                    }
                }
            }
        }
        Text(
            run.location.ifBlank { stringResource(R.string.inbound_scan_location) },
            style = MaterialTheme.typography.headlineLarge,
            color = FscmBrandDeep,
            fontWeight = FontWeight.Bold,
        )
        if (event != null) {
            HorizontalDivider()
            LatestCarton(event, state.catalog?.plans?.get(event.plan))
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.collection_document_progress, state.progress.collected.size, container.planned),
            Modifier.weight(1f),
            color = FscmInkSoft,
            style = MaterialTheme.typography.bodyMedium,
        )
        if (run.draft == null) {
            TextButton(onClick = { vm.tab(ContainerTab.Missing, reference) }) { Text(stringResource(R.string.cw_pick)) }
        } else {
            TextButton(onClick = { vm.edit(true) }) { Text(stringResource(R.string.cw_resume)) }
        }
    }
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
}

@Composable
private fun LatestCarton(event: ContainerEvent, box: ContainerBox?) {
    if (event.moveJson.isNotEmpty()) {
        MoveLine(event)
        return
    }
    val duplicate = event.status == "duplicate"
    val color = when {
        duplicate -> FscmDangerInk
        event.accepted -> FscmSuccessInk
        else -> FscmWarningInk
    }
    val status = when {
        duplicate -> R.string.cw_dup
        event.accepted -> R.string.collection_collected
        else -> R.string.cw_review
    }
    Text(stringResource(status), color = color, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
    if (duplicate) {
        Text(stringResource(R.string.cw_original, event.firstLocation.ifBlank { "—" }), color = color, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
    } else if (event.reason.isNotBlank()) {
        Text(stringResource(R.string.cw_target_location, event.location), color = color)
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
    val label = box?.code?.takeIf { it.isNotBlank() } ?: event.raw
    if (label.isNotBlank()) Text(label, color = FscmInkSoft, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun ContainerFilters(state: ContainerWorkState, vm: ContainerWorkViewModel) {
    val p = state.progress
    val selected = if (state.tab == ContainerTab.Scan) ContainerTab.Recent else state.tab
    val labels = mapOf(
        ContainerTab.Recent to (R.string.cw_recent to null),
        ContainerTab.Collected to (R.string.collection_collected to p.collected.size),
        ContainerTab.Missing to (R.string.cw_missing to p.missing.size),
        ContainerTab.Exceptions to (R.string.cw_exception_received to p.exceptions.size),
        ContainerTab.Extra to (R.string.cw_extra to p.extra.size),
        ContainerTab.Upload to (R.string.cw_upload to p.upload.size),
        ContainerTab.Review to (R.string.cw_review to p.review.size),
    )
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        labels.forEach { (tab, data) ->
            val (label, count) = data
            FilterChip(selected = selected == tab, onClick = { vm.tab(tab) }, label = {
                Text(stringResource(label) + (count?.let { " $it" } ?: ""))
            })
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
        ContainerTab.Upload -> p.upload
        ContainerTab.Review -> p.review
        ContainerTab.Scan, ContainerTab.Recent -> state.events.take(30)
        else -> emptyList()
    }
    if (boxes != null) {
        item {
            OutlinedTextField(query, onQuery, label = { Text(stringResource(R.string.cw_search)) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        }
        val missing = state.tab == ContainerTab.Missing
        val reference = state.reference
        val original = reference?.let { state.catalog?.plans?.get(it.plan) }
        val matching = if (query.isBlank()) {
            boxes
        } else {
            boxes.filter { row ->
                listOf(row.code, row.number, row.product, row.name, row.sku, row.supplier).any { it.contains(query.trim(), ignoreCase = true) }
            }
        }
        val rows = if (missing && original != null) matching.sortedBy { it.priority(original) } else matching
        if (rows.isEmpty() && boxes.isNotEmpty()) item { Text(stringResource(R.string.cw_no_data)) }
        items(rows, key = { "box-${it.plan}" }) { row ->
            val editable = state.active && missing && row.inContainer && row.eligible && row.exceptionEligible && !row.received && state.run?.draft == null
            val onClick: (() -> Unit)? = if (!editable) {
                null
            } else {
                {
                    val reason = when (reference?.status) {
                        "duplicate" -> "duplicate"
                        "review" -> "unrecognized"
                        else -> ""
                    }
                    vm.draft(ContainerDraft(row.plan, reason, reference?.raw.orEmpty(), reference?.id.orEmpty()))
                }
            }
            FscmCard(Modifier.fillMaxWidth(), padding = 12, onClick = onClick) {
                BoxLine(row)
                if (editable) Text(stringResource(R.string.cw_exception), color = FscmBrandDeep)
            }
        }
    }
    if (state.tab == ContainerTab.Exceptions && events.isNotEmpty()) {
        item { Text(stringResource(R.string.cw_duplicate_attempts), color = FscmInkSoft, fontWeight = FontWeight.Bold) }
    }
    items(events, key = { it.id }) { event ->
        FscmCard(Modifier.fillMaxWidth(), padding = 12) { EventLine(event, vm) }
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
        event.pending -> R.string.cw_local
        else -> R.string.cw_processed
    }
    Text(stringResource(status) + if (duplicate) "" else " · " + event.location, color = color)
    if (duplicate) Text(firstReceiptInfo(event), color = color)
    if (vm.state.value.active && event.reason.isBlank() && (duplicate || review) && event.id !in vm.state.value.progress.linkedSources) {
        TextButton(onClick = { vm.tab(ContainerTab.Missing, event) }) { Text(stringResource(R.string.cw_pick)) }
    }
    if (event.pending) Text(stringResource(R.string.cw_upload), color = FscmWarningInk)
    if (event.photoPending) Text(stringResource(R.string.cw_photo_pending), color = FscmWarningInk)
    if (!event.pending && !event.photoPending) Text(stringResource(R.string.cw_uploaded), color = FscmSuccessInk)
}

@Composable
private fun ExceptionEditor(state: ContainerWorkState, draft: ContainerDraft, vm: ContainerWorkViewModel, camera: (String) -> Unit) {
    val run = state.run ?: return
    val box = state.catalog?.plans?.get(draft.plan) ?: ContainerBox(draft.plan, label = "#${draft.plan}")
    FscmCard(Modifier.fillMaxWidth(), padding = 12, spacing = 6) {
        Text(stringResource(R.string.cw_exception), fontWeight = FontWeight.Bold)
        BoxLine(box)
        Text(stringResource(R.string.cw_reason))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("duplicate" to R.string.cw_dup, "damaged" to R.string.cw_damaged, "unrecognized" to R.string.cw_unknown).forEach { (reason, label) ->
                FilterChip(
                    selected = draft.reason == reason,
                    onClick = {
                        if (reason != draft.reason) {
                            val ref = state.reference?.takeIf { (reason == "duplicate" && it.status == "duplicate") || (reason == "unrecognized" && it.status == "review") }
                            vm.draft(ContainerDraft(box.plan, reason, ref?.raw.orEmpty(), ref?.id.orEmpty()))
                        }
                    },
                    label = { Text(stringResource(label)) },
                )
            }
        }
        if (draft.reason == "duplicate") {
            val linked = state.events.firstOrNull { it.id == draft.source }
            if (linked != null) {
                Text(state.catalog?.plans?.get(linked.plan)?.code ?: draft.raw, color = FscmDangerInk, fontWeight = FontWeight.Bold)
                Text(firstReceiptInfo(linked), color = FscmDangerInk)
            }
            if (linked == null || state.linking) {
                val used = state.progress.linkedSources
                state.events.filter { it.status == "duplicate" && it.reason.isBlank() && it.id !in used && it.plan != draft.plan }.take(5).forEach { source ->
                    FilterChip(
                        selected = draft.source == source.id,
                        onClick = { vm.draft(draft.copy(source = source.id, raw = source.raw)) },
                        label = { Text(source.raw + " · " + localScanTime(source.at)) },
                    )
                }
            }
            OutlinedButton(onClick = { vm.edit(true, !state.linking) }) { Text(stringResource(if (state.linking) R.string.common_cancel else R.string.cw_link)) }
        }
        if (draft.reason.isNotEmpty()) {
            val roles = if (draft.reason == "duplicate") listOf("first", "current") else listOf("current")
            roles.forEach { role ->
                val title = stringResource(if (role == "first") R.string.cw_first else R.string.cw_current)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    draft.photos.find { it.role == role }?.let {
                        AsyncImage(model = vm.photo(run, it.id), contentDescription = title, modifier = Modifier.size(72.dp))
                    }
                    OutlinedButton(onClick = { camera(role) }, enabled = !state.processingPhoto, modifier = Modifier.weight(1f)) { Text(title) }
                }
            }
            if (draft.photos.size > 1 && draft.photos.distinctBy { it.sha256 }.size < 2) Text(stringResource(R.string.cw_different), color = FscmDangerInk)
        }
        FlowRow {
            TextButton(onClick = { vm.edit(false) }) { Text(stringResource(R.string.cw_later)) }
            TextButton(onClick = { vm.draft(null) }) { Text(stringResource(R.string.cw_discard), color = FscmDangerInk) }
        }
    }
}
