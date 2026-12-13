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
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import com.google.samples.apps.nowinandroid.R
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmBrandDeep
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmDangerInk
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmSuccessInk
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmWarningInk
import com.google.samples.apps.nowinandroid.core.ui.BarcodeScanner
import com.google.samples.apps.nowinandroid.fscm.data.PdaScan
import com.google.samples.apps.nowinandroid.fscm.data.PdaScanRepository
import com.google.samples.apps.nowinandroid.fscm.data.PdaScope
import com.google.samples.apps.nowinandroid.fscm.data.SessionState
import com.google.samples.apps.nowinandroid.fscm.device.ReceivingScanFeedback
import com.google.samples.apps.nowinandroid.fscm.device.ScannerInputMode
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.format.DateTimeFormatter
import javax.inject.Inject

private data class Capture(val scope: PdaScope, val raw: String, val elapsed: Long)

@HiltViewModel
class PdaScanViewModel @Inject constructor(
    val repository: PdaScanRepository,
    private val feedback: ReceivingScanFeedback,
) : ViewModel() {
    private val captures = Channel<Capture>(Channel.UNLIMITED)
    val messages = MutableSharedFlow<Int>(extraBufferCapacity = 1)

    init {
        viewModelScope.launch(Dispatchers.IO) {
            for (capture in captures) {
                val (now, trusted) = repository.captureTime()
                val at = now - (SystemClock.elapsedRealtime() - capture.elapsed)
                val result = runCatching { repository.capture(capture.scope, capture.raw, at, trusted) }
                when {
                    result.isFailure -> messages.tryEmit(R.string.pda_save_failed)
                    result.getOrNull() == null -> messages.tryEmit(R.string.pda_unrecognized)
                    else -> feedback.success()
                }
            }
        }
    }

    internal fun scan(scope: PdaScope, code: String) {
        captures.trySend(Capture(scope, code, SystemClock.elapsedRealtime()))
    }
}

@Composable
fun PdaScanScreen(operation: String, session: SessionState, vm: PdaScanViewModel = hiltViewModel()) {
    val scope = remember(session, operation) { runCatching { vm.repository.scope(session, operation) }.getOrNull() } ?: return
    key(scope) { PdaStation(scope, vm) }
}

@Composable
private fun PdaStation(scope: PdaScope, vm: PdaScanViewModel) {
    val owner = LocalLifecycleOwner.current
    val scanner = LocalScannerManager.current
    val context = LocalContext.current
    val view = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(view) {
        val previous = view.keepScreenOn
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = previous }
    }
    var camera by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        camera = granted
        if (!granted) Toast.makeText(context, R.string.pda_camera_permission, Toast.LENGTH_SHORT).show()
    }
    val hardware = { raw: String -> vm.scan(scope, raw) }
    ScannerInputScope(!camera)
    DisposableEffect(owner, scanner, camera) {
        if (!camera) {
            scanner?.pushOnScanListener(hardware)
            scanner?.register(owner)
        }
        onDispose { if (!camera) scanner?.popOnScanListener() }
    }
    var day by remember { mutableStateOf(scope.day(System.currentTimeMillis())) }
    LaunchedEffect(owner, scope) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            launch(Dispatchers.IO) {
                runCatching { vm.repository.refresh(scope) }
                while (true) {
                    runCatching { vm.repository.sync() }
                    delay(3000)
                }
            }
            launch {
                while (true) {
                    val now = System.currentTimeMillis()
                    day = scope.day(now)
                    delay((day.second - now).coerceIn(1L, 60000L))
                }
            }
            vm.messages.collect { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
        }
    }
    val rows by remember(scope) { vm.repository.recent(scope) }.collectAsStateWithLifecycle(emptyList())
    val count by remember(scope, day) { vm.repository.count(scope, day) }.collectAsStateWithLifecycle(0)
    val mode = scanner?.scannerState?.collectAsStateWithLifecycle()?.value?.effectiveMode
    PdaScanPanel(rows, count, scope.zone) {
        Box(
            Modifier.fillMaxWidth().height(if (camera) 134.dp else 60.dp).clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.primaryContainer)
                .clickable {
                    if (camera) {
                        camera = false
                    } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                        camera = true
                    } else {
                        permission.launch(Manifest.permission.CAMERA)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            if (camera) {
                BarcodeScanner(onBarcodeDetected = hardware, modifier = Modifier.fillMaxSize(), continuous = true)
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Rounded.QrCodeScanner, null)
                    Text(stringResource(R.string.pda_ready), style = MaterialTheme.typography.titleMedium)
                }
            }
            if (!camera && mode != ScannerInputMode.IntentBroadcast) PdaKeyboardInput(hardware)
        }
    }
}

@Composable
internal fun PdaScanPanel(rows: List<PdaScan>, count: Int, zone: java.time.ZoneId, indicator: @Composable () -> Unit) {
    val time = remember(zone) { DateTimeFormatter.ofPattern("HH:mm:ss").withZone(zone) }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        indicator()
        Text(stringResource(R.string.pda_today), style = MaterialTheme.typography.labelLarge)
        Text(count.toString(), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold)
        BoxWithConstraints(Modifier.weight(1f)) {
            val limit = (maxHeight / 48.dp).toInt().coerceIn(5, 10)
            LazyColumn(Modifier.fillMaxSize()) {
                items(rows.take(limit), key = { it.id }) { row ->
                    Column(Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(row.number, color = FscmBrandDeep, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(time.format(Instant.ofEpochMilli(row.at)), style = MaterialTheme.typography.labelSmall)
                            val status = stringResource(
                                when (row.state) {
                                    "pending" -> R.string.pda_pending
                                    "accepted" -> R.string.pda_valid
                                    "duplicate" -> R.string.pda_duplicate
                                    "review" -> R.string.pda_review
                                    "invalid", "voided" -> R.string.pda_invalid
                                    else -> R.string.pda_queued
                                },
                            )
                            StatusChip(
                                if (row.repeated) stringResource(R.string.pda_repeat_state, status) else status,
                                when {
                                    row.state in listOf("invalid", "voided") -> FscmDangerInk
                                    row.repeated || row.state in listOf("duplicate", "review") -> FscmWarningInk
                                    row.state == "accepted" -> FscmSuccessInk
                                    else -> FscmBrandDeep
                                },
                            )
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun PdaKeyboardInput(scan: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    var value by remember { mutableStateOf("") }
    fun submit() {
        if (value.isNotBlank()) scan(value)
        value = ""
    }
    BasicTextField(
        value = value,
        onValueChange = { input ->
            val parts = input.split('\r', '\n', '\t')
            parts.dropLast(1).filter(String::isNotBlank).forEach(scan)
            value = parts.last()
        },
        modifier = Modifier.size(1.dp).focusRequester(focus).onPreviewKeyEvent { event ->
            val native = event.nativeKeyEvent
            if (native.keyCode in setOf(66, 160, 61)) {
                if (native.action == android.view.KeyEvent.ACTION_DOWN) submit()
                true
            } else {
                false
            }
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done, showKeyboardOnFocus = false),
        keyboardActions = KeyboardActions(onDone = { submit() }),
    )
    LaunchedEffect(Unit) { focus.requestFocus() }
}
