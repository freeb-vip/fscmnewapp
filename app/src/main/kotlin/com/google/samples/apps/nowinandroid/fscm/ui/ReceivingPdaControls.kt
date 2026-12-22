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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.samples.apps.nowinandroid.R
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmBrandDeep
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmBrandMain
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmBrandSoft
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmDangerInk
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmInkSoft
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmInkStrong
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmWarningInk
import com.google.samples.apps.nowinandroid.core.ui.BarcodeScanner
import com.google.samples.apps.nowinandroid.fscm.data.BusinessFilter
import com.google.samples.apps.nowinandroid.fscm.ui.components.FscmCard
import com.google.samples.apps.nowinandroid.fscm.ui.components.FscmStatusChip
import com.google.samples.apps.nowinandroid.fscm.ui.ScanAwareAlertDialog as AlertDialog
import com.google.samples.apps.nowinandroid.fscm.ui.ScanAwareDialog as Dialog

@Composable
internal fun ReceivingScanner(
    enabled: Boolean,
    broadcast: Boolean,
    register: (LifecycleOwner, (String) -> Unit) -> Unit,
    unregister: () -> Unit,
    onScan: (String) -> Unit,
    matcher: ((String) -> Boolean)? = null,
) {
    val owner = LocalLifecycleOwner.current
    val input = rememberSaveable { mutableStateOf("") }
    var camera by remember { mutableStateOf(false) }
    var requesting by rememberSaveable { mutableStateOf(false) }
    var denied by remember { mutableStateOf(false) }
    val ready = enabled && !camera && !requesting
    val active by rememberUpdatedState(ready)
    val scan by rememberUpdatedState(onScan)
    ScannerInputScope(ready)
    DisposableEffect(owner, register) {
        register(owner) { code ->
            if (active && !camera && !requesting) handleInboundKeyboardInput(input, code, true, scan)
        }
        onDispose { unregister() }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        requesting = false
        camera = granted && enabled
        denied = !granted
    }
    if (camera) {
        Dialog(onDismissRequest = { camera = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                BarcodeScanner(
                    onBarcodeDetected = { code ->
                        if (camera && enabled) {
                            camera = false
                            handleInboundKeyboardInput(input, code, true, scan)
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                    showSelectionDialogForMultiple = true,
                    preferredBarcodeMatcher = matcher,
                    preferredBarcodeWaitMillis = 800L,
                    noPreferredBarcodeTitle = stringResource(R.string.box_label_scan_not_detected),
                    noPreferredBarcodePrompt = stringResource(R.string.box_label_scan_retry_prompt),
                    retryScanLabel = stringResource(R.string.box_label_scan_retry),
                )
                IconButton(onClick = { camera = false }, modifier = Modifier.align(Alignment.TopEnd).padding(16.dp).background(Color.White, RoundedCornerShape(12.dp))) {
                    Icon(Icons.Rounded.Close, stringResource(R.string.business_close_camera))
                }
            }
        }
    }
    BusinessFooter {
        if (denied) {
            ReceivingNotice(stringResource(R.string.pda_camera_permission), FscmWarningInk) { denied = false }
        }
        PdaScanInput(
            title = stringResource(R.string.rcv_scan),
            value = input.value,
            loading = !ready,
            broadcastMode = broadcast,
            onHardwareScan = { if (active) handleInboundKeyboardInput(input, it, true, scan) },
            onValueChange = { if (active) handleInboundKeyboardInput(input, it, it.hasScanTerminator(), scan) },
            onSubmit = { if (active) handleInboundKeyboardInput(input, input.value, true, scan) },
            onCamera = {
                denied = false
                requesting = true
                permission.launch(Manifest.permission.CAMERA)
            },
        )
    }
}

@Composable
internal fun ReceivingNotice(text: String, color: Color, dismiss: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(color.copy(alpha = 0.09f), RoundedCornerShape(12.dp)).padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f).padding(vertical = 8.dp), color, fontWeight = FontWeight.SemiBold)
        IconButton(onClick = dismiss) { Icon(Icons.Rounded.Close, stringResource(R.string.business_close_notice), tint = color) }
    }
}

@Composable
internal fun ReceiptStatus(status: String, label: String = businessStatusText(status)) {
    FscmStatusChip(label, statusColor(status), modifier = Modifier.widthIn(max = 114.dp))
}

@Composable
internal fun ReceiptProgress(metrics: FscmProgressMetrics, heading: String, subtitle: String = "", status: String = "", action: @Composable () -> Unit = {}) {
    FscmCard(Modifier.fillMaxWidth(), padding = 12, spacing = 8) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(heading, color = FscmBrandDeep, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (subtitle.isNotBlank()) Text(subtitle, color = FscmInkSoft, style = MaterialTheme.typography.bodySmall)
            }
            if (status.isNotBlank()) ReceiptStatus(status)
            action()
        }
        LinearProgressIndicator(
            progress = { metrics.fraction },
            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(6.dp)),
            color = FscmBrandMain,
            trackColor = FscmBrandSoft,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ReceiptNumber(stringResource(R.string.receiving_pending), metrics.pending.toString(), FscmBrandDeep, Modifier.weight(1f))
            ReceiptNumber(stringResource(R.string.receiving_received), "${metrics.completed} / ${metrics.total}", FscmInkStrong, Modifier.weight(if (LocalDensity.current.fontScale > 1.15f) 1.25f else 1.65f))
            ReceiptNumber(stringResource(R.string.receiving_exception), metrics.exception.toString(), if (metrics.exception > 0) FscmDangerInk else FscmInkSoft, Modifier.weight(1f))
        }
    }
}

@Composable
private fun ReceiptNumber(label: String, value: String, color: Color, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = color, fontWeight = FontWeight.Bold, style = if (LocalDensity.current.fontScale > 1.15f || value.length > 9) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Text(label, color = FscmInkSoft, style = if (LocalDensity.current.fontScale > 1.15f) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun ReceiptCard(code: String, info: String, status: String, received: Int, total: Int, exceptions: Int = 0, onOpen: () -> Unit) {
    FscmCard(Modifier.fillMaxWidth(), padding = 12, spacing = 6, onClick = onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(code, Modifier.weight(1f), color = FscmBrandDeep, fontWeight = FontWeight.Bold)
            ReceiptStatus(status)
        }
        if (info.isNotBlank()) Text(info, color = FscmInkSoft, style = MaterialTheme.typography.bodyMedium)
        LinearProgressIndicator(
            progress = { if (total <= 0) 0f else (received.toFloat() / total).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth(),
            color = FscmBrandMain,
            trackColor = FscmBrandSoft,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("${stringResource(R.string.receiving_pending)} ${(total - received).coerceAtLeast(0)}", Modifier.weight(1f), fontWeight = FontWeight.Bold, color = FscmBrandDeep)
            Text("${stringResource(R.string.receiving_received)} $received / $total", Modifier.weight(1.4f), style = MaterialTheme.typography.bodyMedium)
            Icon(Icons.Rounded.ChevronRight, null, tint = FscmBrandDeep)
        }
        if (exceptions > 0) Text("${stringResource(R.string.business_metric_exception_boxes)} $exceptions", color = FscmDangerInk)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReceiptTabs(filter: BusinessFilter, onFilter: (BusinessFilter) -> Unit, counts: Map<BusinessFilter, Int> = emptyMap()) {
    PrimaryTabRow(selectedTabIndex = filter.ordinal) {
        BusinessFilter.entries.forEach { item ->
            val label = stringResource(
                when (item) {
                    BusinessFilter.Pending -> R.string.receiving_pending
                    BusinessFilter.Completed -> R.string.rcv_tab_done
                    BusinessFilter.All -> R.string.common_all
                },
            )
            Tab(selected = item == filter, onClick = { onFilter(item) }, modifier = Modifier.heightIn(min = 48.dp)) {
                val large = LocalDensity.current.fontScale > 1.15f
                val suffix = counts[item]?.let { if (large) "\n($it)" else " ($it)" }.orEmpty()
                Text(label + suffix, style = if (large) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
internal fun UndoReceipt(label: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        modifier = Modifier.blockScanSuffix(),
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.rcv_undo)) },
        text = { Text(stringResource(R.string.rcv_undo_check, label)) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.rcv_undo), color = FscmDangerInk) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}
