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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.google.samples.apps.nowinandroid.R
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmBrandDeep
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmBrandSoft
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmInkSoft
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmPageTop
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmStrokeSoft
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmSuccessInk
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmSurfaceRaised
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmWarningInk
import com.google.samples.apps.nowinandroid.core.ui.BarcodeScanner
import com.google.samples.apps.nowinandroid.fscm.data.ShippingItem
import com.google.samples.apps.nowinandroid.fscm.data.ShippingTask
import com.google.samples.apps.nowinandroid.fscm.device.ScannerInputMode
import com.google.samples.apps.nowinandroid.fscm.ui.components.FscmCard
import com.google.samples.apps.nowinandroid.fscm.ui.ScanAwareAlertDialog as AlertDialog
import com.google.samples.apps.nowinandroid.fscm.ui.ScanAwareDialog as Dialog

internal fun shippingStageLabel(stage: String): Int = when (stage) {
    "packing" -> R.string.shipping_packing
    "shipping" -> R.string.shipping_dispatch
    "shipped" -> R.string.shipping_shipped
    else -> R.string.shipping_picking
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OfflineShippingListScreen(scopeKey: String, onOpen: (Long) -> Unit) {
    val viewModel: OfflineShippingListViewModel = hiltViewModel(key = "shipping-list-$scopeKey")
    val state by viewModel.state.collectAsStateWithLifecycle()
    var keyword by rememberSaveable(scopeKey) { mutableStateOf(state.keyword) }
    val list = viewModel.listState
    LaunchedEffect(scopeKey) { viewModel.resume() }
    Column(Modifier.fillMaxSize().background(FscmPageTop)) {
        PrimaryTabRow(selectedTabIndex = if (state.shipped) 1 else 0) {
            Tab(selected = !state.shipped, enabled = !state.loading, onClick = { viewModel.select(false) }, text = { Text(stringResource(R.string.shipping_pending)) })
            Tab(selected = state.shipped, enabled = !state.loading, onClick = { viewModel.select(true) }, text = { Text(stringResource(R.string.shipping_shipped)) })
        }
        BusinessSearchField(
            keyword,
            stringResource(R.string.shipping_search),
            { keyword = it },
            { viewModel.search(keyword) },
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            onClear = {
                keyword = ""
                viewModel.search("")
            },
            enabled = !state.loading,
        )
        PullToRefreshBox(isRefreshing = state.loading, onRefresh = { viewModel.refresh() }, modifier = Modifier.weight(1f)) {
            LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                state.error?.let { item { ShippingErrorNotice(it) { viewModel.refresh() } } }
                if (!state.loading && state.error == null && state.rows.isEmpty()) item { BusinessEmpty(stringResource(R.string.shipping_empty)) }
                items(state.rows, key = ShippingTask::orderId) { task ->
                    ShippingOrderListCard(task) { onOpen(task.orderId) }
                }
                if (state.rows.size < state.total) {
                    item {
                        OutlinedButton(onClick = { viewModel.refresh(true) }, enabled = !state.loading, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.shipping_more)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShippingErrorNotice(error: Int, retry: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text(stringResource(error), color = MaterialTheme.colorScheme.error)
        TextButton(onClick = retry) { Text(stringResource(R.string.shipping_retry)) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OfflineShippingDetailScreen(orderId: Long, scopeKey: String) {
    val viewModel: OfflineShippingDetailViewModel = hiltViewModel(key = "shipping-detail-$scopeKey-$orderId")
    val state by viewModel.state.collectAsStateWithLifecycle()
    val scanner by viewModel.scannerState.collectAsStateWithLifecycle()
    val owner = LocalLifecycleOwner.current
    val context = LocalContext.current
    var cameraScan by rememberSaveable { mutableStateOf(false) }
    ScannerInputScope(!cameraScan && !state.busy && !state.pending && state.scan == null && state.task?.stage == "picking")
    var photoCaptured by rememberSaveable(orderId) { mutableStateOf(false) }
    var carrier by rememberSaveable(orderId) { mutableStateOf("") }
    var tracking by rememberSaveable(orderId) { mutableStateOf("") }
    var logistics by rememberSaveable(orderId) { mutableStateOf(false) }
    var confirmShipment by rememberSaveable(orderId) { mutableStateOf(false) }
    var showPicked by rememberSaveable(orderId) { mutableStateOf(false) }
    var showPacking by rememberSaveable(orderId) { mutableStateOf(false) }
    var permissionAction by remember { mutableStateOf("") }
    val photoCamera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        if (success) photoCaptured = true
    }
    fun launchPhoto() {
        viewModel.preparePhoto { file ->
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            photoCamera.launch(uri)
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) {
            viewModel.cameraDenied()
        } else if (permissionAction == "scan") {
            cameraScan = true
        } else {
            launchPhoto()
        }
    }
    fun openCamera(action: String) {
        permissionAction = action
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            permission.launch(Manifest.permission.CAMERA)
        } else if (action == "scan") {
            cameraScan = true
        } else {
            launchPhoto()
        }
    }
    LaunchedEffect(orderId) { viewModel.load(orderId) }
    LaunchedEffect(photoCaptured, state.busy, state.task?.orderId) {
        // A restored camera result can arrive before this task finishes loading.
        if (photoCaptured && !state.busy && state.task?.orderId == orderId) {
            photoCaptured = false
            viewModel.captured()
        }
    }
    val picking = state.task?.stage == "picking" && !state.pending
    DisposableEffect(owner, picking, cameraScan) {
        if (picking && !cameraScan) viewModel.registerScanner(owner)
        onDispose { if (picking && !cameraScan) viewModel.unregisterScanner() }
    }
    val keyboardScan = scanner.effectiveMode != ScannerInputMode.IntentBroadcast
    if (cameraScan) {
        Dialog(onDismissRequest = { cameraScan = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize()) {
                BarcodeScanner(onBarcodeDetected = {
                    cameraScan = false
                    viewModel.scan(it)
                }, modifier = Modifier.fillMaxSize())
            }
        }
    }
    state.scan?.let { item ->
        AlertDialog(
            onDismissRequest = viewModel::dismissScan,
            title = { Text(stringResource(R.string.shipping_confirm_pick)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ShippingItemContent(item)
                    Text(stringResource(R.string.shipping_pick_quantity, item.quantity, item.unit), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                }
            },
            confirmButton = { Button(onClick = viewModel::confirmPick, enabled = !state.busy) { Text(stringResource(R.string.shipping_confirm_pick)) } },
            dismissButton = { TextButton(onClick = viewModel::dismissScan, enabled = !state.busy) { Text(stringResource(R.string.shipping_cancel)) } },
        )
    }
    state.preview?.let { bytes -> ExceptionPhotoViewer(bytes, stringResource(R.string.shipping_photo), viewModel::dismissPreview) }
    val current = state.task
    val tasks: OfflineShippingListViewModel = hiltViewModel(key = "shipping-list-$scopeKey")
    LaunchedEffect(current?.stage, current?.paymentPending) { if (current != null) tasks.taskChanged(current) }
    if (confirmShipment && current?.stage == "shipping" && !current.paymentPending) {
        AlertDialog(
            onDismissRequest = { confirmShipment = false },
            title = { Text(stringResource(R.string.shipping_confirm_ship)) },
            text = { Text(listOf(current.orderNo, current.warehouse, current.recipient.name, carrier, tracking).filter { it.isNotBlank() }.joinToString("\n")) },
            confirmButton = {
                Button(enabled = !state.busy && !state.pending, onClick = {
                    confirmShipment = false
                    viewModel.complete(carrier, tracking)
                }) { Text(stringResource(R.string.shipping_confirm_ship)) }
            },
            dismissButton = { TextButton(onClick = { confirmShipment = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    val list = rememberLazyListState()
    LaunchedEffect(current?.stage) { list.scrollToItem(0) }
    LaunchedEffect(state.error) { if (state.error != null) list.scrollToItem(0) }
    Column(Modifier.fillMaxSize().background(FscmPageTop).imePadding()) {
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        PullToRefreshBox(isRefreshing = false, onRefresh = viewModel::refresh, modifier = Modifier.weight(1f)) {
            LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                state.error?.let { item { ShippingErrorNotice(it, viewModel::refresh) } }
                if (state.pending) item { ShippingErrorNotice(R.string.shipping_pending_request, viewModel::refresh) }
                val task = state.task
                if (task == null && state.busy) item { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
                if (task != null) {
                    item { ShippingProgressCard(task, showPicked) { showPicked = !showPicked } }
                    if (task.stage == "shipped") {
                        item {
                            Text(stringResource(R.string.shipping_finished), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                            Text(listOfNotNull(task.shippedAt?.let(::shortShippingTime), task.carrier.takeIf(String::isNotBlank), task.trackingNo.takeIf(String::isNotBlank)).joinToString(" · "))
                        }
                    }
                    if (task.stage == "picking") {
                        item {
                            Text(stringResource(R.string.shipping_shortage_hint), style = MaterialTheme.typography.bodySmall, color = FscmInkSoft)
                        }
                    }
                    if (task.stage == "picking" || showPicked) {
                        items(task.items.filter { showPicked || !it.picked }.sortedBy { it.picked }, key = { "sku-${it.itemId}" }) { item ->
                            FscmCard(Modifier.fillMaxWidth(), padding = 0) {
                                Column(Modifier.padding(12.dp)) {
                                    ShippingItemContent(item)
                                    Text(stringResource(if (item.picked) R.string.shipping_picked else R.string.shipping_to_pick, item.quantity, item.unit), fontWeight = FontWeight.Bold, color = if (item.picked) FscmSuccessInk else FscmBrandDeep)
                                }
                            }
                        }
                    }
                    if (listOf(task.recipient.name, task.recipient.phone, task.recipient.address).any { it.isNotBlank() }) {
                        item {
                            FscmCard(Modifier.fillMaxWidth(), spacing = 4) {
                                listOf(task.recipient.name, task.recipient.phone, task.recipient.address).filter { it.isNotBlank() }.forEach { Text(it) }
                            }
                        }
                    }
                    item {
                        val packingActive = task.stage == "packing"
                        if (packingActive || task.stage in listOf("shipping", "shipped")) {
                            if (!packingActive) TextButton(onClick = { showPacking = !showPacking }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.shipping_packed)) }
                            if (packingActive || showPacking) ShippingPhotos(task, "packing", state, viewModel, onCamera = { openCamera("photo") })
                        }
                    }
                    if (task.stage in listOf("shipping", "shipped")) {
                        item {
                            Text(stringResource(R.string.shipping_dispatch), style = MaterialTheme.typography.titleMedium)
                            ShippingPhotos(task, "shipping", state, viewModel, onCamera = { openCamera("photo") })
                            if (task.stage == "shipping") {
                                TextButton(onClick = { logistics = !logistics }) { Text(stringResource(R.string.shipping_logistics_optional)) }
                                if (logistics) {
                                    OutlinedTextField(value = carrier, onValueChange = { carrier = it.take(100) }, label = { Text(stringResource(R.string.shipping_carrier)) }, enabled = !state.busy && !state.pending, modifier = Modifier.fillMaxWidth())
                                    OutlinedTextField(value = tracking, onValueChange = { tracking = it.take(120) }, label = { Text(stringResource(R.string.shipping_tracking)) }, enabled = !state.busy && !state.pending, modifier = Modifier.fillMaxWidth())
                                }
                            }
                        }
                    }
                }
            }
        }
        if (current != null && current.stage in listOf("picking", "packing", "shipping")) {
            BusinessFooter {
                val enabled = !state.busy && !state.pending
                if (current.stage == "picking") {
                    ShippingScanControls(
                        keyboardScan = keyboardScan,
                        enabled = enabled && state.scan == null && !cameraScan,
                        onScan = viewModel::scan,
                        onToggle = viewModel::toggleScanner,
                        onCamera = { openCamera("scan") },
                    )
                } else {
                    val stage = current.stage
                    val uploaded = current.photos.count { it.stage == stage }
                    val waiting = state.localPhotos.count { it.name.startsWith(stage + "_") }
                    if (current.paymentPending) Text(stringResource(R.string.shipping_payment_pending), color = FscmWarningInk)
                    if (waiting > 0) Text(stringResource(R.string.shipping_upload_first), color = FscmWarningInk)
                    if (uploaded == 0 && waiting == 0) {
                        Button(onClick = { openCamera("photo") }, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                            Text(stringResource(R.string.shipping_take_photo))
                        }
                    } else {
                        Button(
                            onClick = { if (stage == "shipping") confirmShipment = true else viewModel.complete(carrier, tracking) },
                            enabled = enabled && !current.paymentPending && uploaded > 0 && waiting == 0,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                        ) { Text(stringResource(if (stage == "packing") R.string.shipping_complete_pack else R.string.shipping_confirm_ship)) }
                    }
                }
            }
        }
    }
}

// Keep the hardware input target mounted even when the product list scrolls.
@Composable
internal fun ShippingScanControls(
    keyboardScan: Boolean,
    enabled: Boolean,
    onScan: (String) -> Unit,
    onToggle: () -> Unit,
    onCamera: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    var scanText by rememberSaveable { mutableStateOf("") }
    fun submit(raw: String) {
        if (enabled && raw.isNotBlank()) onScan(raw.trim())
        scanText = ""
    }
    LaunchedEffect(keyboardScan, enabled) {
        if (keyboardScan && enabled) focus.requestFocus()
    }
    OutlinedTextField(
        value = scanText,
        onValueChange = { value ->
            if (value.any { it == '\n' || it == '\r' || it == '\t' }) submit(value) else scanText = value
        },
        label = { Text(stringResource(R.string.shipping_scan)) },
        singleLine = true,
        enabled = enabled,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done, showKeyboardOnFocus = false),
        keyboardActions = KeyboardActions(onDone = { submit(scanText) }),
        modifier = Modifier.fillMaxWidth().focusRequester(focus),
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onToggle, enabled = enabled, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
            Text(stringResource(if (keyboardScan) R.string.shipping_use_pda else R.string.shipping_use_keyboard))
        }
        Button(onClick = onCamera, enabled = enabled, modifier = Modifier.weight(1f).heightIn(min = 56.dp)) {
            Text(stringResource(R.string.shipping_camera_scan))
        }
    }
}

@Composable
internal fun ShippingProgressCard(task: ShippingTask, expanded: Boolean, onToggle: () -> Unit) {
    val stages = listOf("picking", "packing", "shipping")
    val position = if (task.stage == "shipped") stages.size else stages.indexOf(task.stage)
    FscmCard(Modifier.fillMaxWidth(), spacing = 8) {
        Text(task.orderNo, color = FscmBrandDeep, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(listOf(task.warehouse, stringResource(R.string.shipping_task_counts, task.skuCount, task.quantity)).filter { it.isNotBlank() }.joinToString(" · "), color = FscmInkSoft, style = MaterialTheme.typography.bodyMedium)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            stages.forEachIndexed { index, stage ->
                if (index > 0) HorizontalDivider(Modifier.weight(1f), thickness = 2.dp, color = if (index <= position) FscmBrandDeep else FscmStrokeSoft)
                val active = index == position
                Box(Modifier.size(32.dp).background(if (index <= position) FscmBrandDeep else FscmBrandSoft, CircleShape), contentAlignment = Alignment.Center) {
                    Text(if (index < position) "✓" else (index + 1).toString(), color = if (index <= position) FscmSurfaceRaised else FscmBrandDeep, style = MaterialTheme.typography.labelMedium)
                }
                if (active) Text(stringResource(shippingStageLabel(stage)), modifier = Modifier.padding(horizontal = 6.dp).weight(2.5f, fill = false), fontWeight = FontWeight.Bold, color = FscmBrandDeep)
            }
        }
        val picked = task.items.count { it.picked }
        TextButton(onClick = onToggle, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.shipping_pick_progress, picked, task.items.size) + if (expanded) "  ▴" else "  ▾")
        }
        if (task.items.isNotEmpty()) LinearProgressIndicator(progress = { picked.toFloat() / task.items.size }, modifier = Modifier.fillMaxWidth(), trackColor = FscmBrandSoft)
    }
}

@Composable
private fun ShippingItemContent(item: ShippingItem) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (item.imageUrl.isNotBlank()) AsyncImage(model = item.imageUrl, contentDescription = item.skuCode, modifier = Modifier.size(64.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(item.skuCode, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (item.name.isNotBlank()) Text(item.name)
            if (item.spec.isNotBlank()) Text(item.spec)
            if (item.locations.isNotEmpty()) Text(stringResource(R.string.shipping_locations, item.locations.joinToString(" / ")))
        }
    }
}

@Composable
private fun ShippingPhotos(task: ShippingTask, stage: String, state: ShippingDetailState, viewModel: OfflineShippingDetailViewModel, onCamera: () -> Unit) {
    val active = task.stage == stage
    val photos = task.photos.filter { it.stage == stage }
    val local = state.localPhotos.filter { it.name.startsWith(stage + "_") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        photos.forEachIndexed { index, photo ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                var thumbnail by remember(photo.id) { mutableStateOf<ByteArray?>(null) }
                LaunchedEffect(photo.id) { thumbnail = viewModel.thumbnail(photo) }
                thumbnail?.let { bytes ->
                    AsyncImage(model = bytes, contentDescription = stringResource(R.string.shipping_photo), contentScale = ContentScale.Crop, modifier = Modifier.size(72.dp).clip(RoundedCornerShape(10.dp)).clickable(enabled = !state.busy) { viewModel.preview(photo) })
                }
                TextButton(onClick = { viewModel.preview(photo) }, enabled = !state.busy, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.shipping_view_photo, index + 1)) }
                if (active && !photo.confirmed) TextButton(onClick = { viewModel.removePhoto(photo) }, enabled = !state.busy && !state.pending) { Text(stringResource(R.string.shipping_remove)) }
            }
        }
        local.forEach { file ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                AsyncImage(model = file, contentDescription = stringResource(R.string.shipping_photo), modifier = Modifier.size(64.dp))
                TextButton(onClick = { viewModel.retryUpload(file) }, enabled = active && !state.busy && !state.pending) { Text(stringResource(R.string.shipping_retry_upload)) }
                TextButton(onClick = { viewModel.removeLocal(file) }, enabled = !state.busy && !state.pending) { Text(stringResource(R.string.shipping_remove)) }
            }
        }
        if (active) {
            ShippingPhotoGuide(stage)
            Text(stringResource(R.string.shipping_photo_hint), style = MaterialTheme.typography.bodySmall)
            if (photos.isNotEmpty() || local.isNotEmpty()) OutlinedButton(onClick = onCamera, enabled = !state.busy && !state.pending && photos.size + local.size < 5, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.shipping_take_photo)) }
        }
    }
}

@Composable
private fun ShippingPhotoGuide(stage: String) {
    val packing = stage == "packing"
    val filename = if (packing) "packing.jpg" else "dispatch.jpg"
    val example = "file:///android_asset/offline-shipping/$filename"
    val title = stringResource(if (packing) R.string.shipping_pack_example else R.string.shipping_dispatch_example)
    var showingExample by rememberSaveable(stage) { mutableStateOf(false) }
    Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
    AsyncImage(
        model = example,
        contentDescription = title,
        modifier = Modifier.fillMaxWidth().height(152.dp)
            .clickable(onClickLabel = stringResource(R.string.capture_example)) { showingExample = true },
    )
    Text(stringResource(if (packing) R.string.shipping_pack_guide else R.string.shipping_dispatch_guide), style = MaterialTheme.typography.bodyMedium)
    if (showingExample) CapturePreview(example, video = false) { showingExample = false }
}

private fun shortShippingTime(value: String): String = runCatching {
    java.time.OffsetDateTime.parse(value).atZoneSameInstant(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofLocalizedDateTime(java.time.format.FormatStyle.SHORT))
}.getOrDefault(value)
