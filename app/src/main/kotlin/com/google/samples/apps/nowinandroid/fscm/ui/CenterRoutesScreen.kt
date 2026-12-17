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

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.google.samples.apps.nowinandroid.R
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmBrandDeep
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmDangerInk
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmInkSoft
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmPageTop
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmStrokeSoft
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmSuccessInk
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmWarningInk
import com.google.samples.apps.nowinandroid.fscm.data.CenterLine
import com.google.samples.apps.nowinandroid.fscm.data.CenterProbe
import com.google.samples.apps.nowinandroid.fscm.data.CenterRouteStatus
import com.google.samples.apps.nowinandroid.fscm.data.dnsLan
import com.google.samples.apps.nowinandroid.fscm.ui.components.FscmCard
import com.google.samples.apps.nowinandroid.fscm.ui.components.FscmStatusChip
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun CenterRouteOverlay(
    snackbarHostState: SnackbarHostState,
    visible: Boolean,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
    viewModel: CenterRoutesViewModel = hiltViewModel(),
) {
    if (!visible) {
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val message = stringResource(R.string.center_routes_failure)
        val action = stringResource(R.string.center_routes_action)
        LaunchedEffect(lifecycle, snackbarHostState, viewModel) {
            var nextNotice = 0L
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                viewModel.failures.collect {
                    val now = SystemClock.elapsedRealtime()
                    if (now < nextNotice) return@collect
                    nextNotice = now + 60_000L
                    val result = snackbarHostState.showSnackbar(message, action, duration = SnackbarDuration.Long)
                    if (result == SnackbarResult.ActionPerformed) onOpen()
                }
            }
        }
        return
    }

    val status by viewModel.status.collectAsStateWithLifecycle()
    val selection by viewModel.selection.collectAsStateWithLifecycle()
    LaunchedEffect(viewModel) { viewModel.opened() }
    ScannerInputScope(enabled = false)
    ScanAwareDialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.padding(12.dp).widthIn(max = 560.dp).fillMaxWidth().fillMaxHeight(0.94f),
            shape = MaterialTheme.shapes.large,
            color = FscmPageTop,
        ) {
            CenterRoutesPanel(status, selection, viewModel::retest, viewModel::select, onDismiss)
        }
    }
}

@Composable
internal fun CenterRoutesPanel(
    status: CenterRouteStatus,
    selection: CenterLineSelection,
    onRetest: () -> Unit,
    onSelect: (CenterLine?) -> Unit,
    onDismiss: () -> Unit,
) {
    // Keep the same tap targets until the current test finishes.
    val lines = if (status.testing) {
        remember(status.network, status.version, status.lines.toSet()) { status.lines }
    } else {
        status.lines
    }
    val online = status.network != "none"
    val idle = selection.pending == null
    val connected = remember(status.business, status.version, lines) { status.lastConnectedLine() }
    val measurements = remember(status.probes) { status.probes.associateBy { it.host to it.ip } }
    val lastProbe = connected?.let { measurements[it.host to it.ip] }
    Column {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.center_routes_title),
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, stringResource(R.string.common_close)) }
        }
        LazyColumn(
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "summary") { CenterRouteSummary(status, lastProbe) }
            item(key = "test") {
                Button(
                    onClick = onRetest,
                    enabled = online && !status.testing && idle,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Text(stringResource(if (status.testing) R.string.center_routes_testing else R.string.center_routes_retest))
                }
                if (status.testing) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (lines.isEmpty()) {
                if (online) item(key = "empty") { RouteDetail(stringResource(R.string.center_routes_empty)) }
            } else {
                item(key = "auto") {
                    CenterRouteOption(selected = status.manual == null, enabled = idle, onSelect = { onSelect(null) }) {
                        Text(stringResource(R.string.center_routes_auto), color = FscmBrandDeep, fontWeight = FontWeight.Bold)
                        RouteDetail(stringResource(R.string.center_routes_hint))
                    }
                }
            }
            items(lines, key = { "${it.host}/${it.ip}" }) { line ->
                val probe = measurements[line.host to line.ip]
                val failed = probe != null && (probe.successes == 0 || probe.error in setOf("tls", "identity"))
                CenterRouteOption(
                    selected = status.manual == line,
                    enabled = online && idle && !failed,
                    onSelect = { onSelect(line) },
                ) {
                    Text(line.ip, style = MaterialTheme.typography.titleMedium, color = FscmBrandDeep, fontWeight = FontWeight.Bold)
                    val source = if (line.dnsLan) stringResource(R.string.center_routes_dns) else line.country
                    RouteDetail(stringResource(R.string.center_routes_host, line.host, source))
                    if (line.lan || line == connected || line == status.recommended || line == status.manual || line == status.effective) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (line == connected) FscmStatusChip(stringResource(R.string.center_routes_last), FscmBrandDeep)
                            if (line == status.effective) FscmStatusChip(stringResource(R.string.center_routes_preferred), FscmBrandDeep)
                            if (line == status.manual) FscmStatusChip(stringResource(R.string.center_routes_selected), FscmBrandDeep)
                            if (line == status.recommended) FscmStatusChip(stringResource(R.string.center_routes_recommended), FscmSuccessInk)
                            if (line.lan) FscmStatusChip(stringResource(R.string.center_routes_lan), FscmBrandDeep)
                        }
                    }
                    CenterProbeDetails(probe, failed)
                    when (line) {
                        selection.pending -> Text(stringResource(R.string.center_routes_verifying), color = FscmBrandDeep)
                        selection.failed -> Text(stringResource(R.string.center_routes_rejected), color = FscmDangerInk)
                    }
                }
            }
        }
    }
}

@Composable
private fun CenterRouteSummary(status: CenterRouteStatus, lastProbe: CenterProbe?) {
    val network = stringResource(
        when (status.network) {
            "wifi" -> R.string.center_routes_wifi
            "cellular" -> R.string.center_routes_cellular
            "ethernet" -> R.string.center_routes_ethernet
            "vpn" -> R.string.center_routes_vpn
            "none" -> R.string.center_routes_offline
            else -> R.string.center_routes_other
        },
    )
    FscmCard(modifier = Modifier.fillMaxWidth(), padding = 12, spacing = 6) {
        RouteDetail(stringResource(R.string.center_routes_network, network, status.version))
        val last = status.business
        if (last == null) {
            RouteDetail(stringResource(R.string.center_routes_no_business))
        } else {
            val actualIp = last.actualIp.ifBlank { stringResource(R.string.common_unknown) }
            Text(
                stringResource(if (last.proxy) R.string.center_routes_proxy else R.string.center_routes_actual, actualIp),
                style = MaterialTheme.typography.titleMedium,
                color = FscmBrandDeep,
                fontWeight = FontWeight.Bold,
            )
            val target = last.ip.ifBlank { stringResource(R.string.center_routes_dns) }
            RouteDetail(stringResource(R.string.center_routes_business, last.host, target, routeTime(last.atMs), last.version))
            if (lastProbe != null) {
                val latency = lastProbe.latencyMs?.let { stringResource(R.string.center_routes_latency, it) }
                    ?: stringResource(R.string.common_unavailable)
                RouteDetail(stringResource(R.string.center_routes_result, latency, lastProbe.successes, lastProbe.attempts))
            }
        }
        if (status.network == "none") return@FscmCard
        HorizontalDivider(color = FscmStrokeSoft)
        val mode = stringResource(if (status.manual == null) R.string.center_routes_auto else R.string.center_routes_selected)
        val preferred = status.effective?.let { stringResource(R.string.center_routes_host, it.host, it.ip) }
            ?: stringResource(R.string.center_routes_dns)
        Text(stringResource(R.string.center_routes_next, mode, preferred), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
        val reason = when (status.reason) {
            "failover" -> if (status.manual == null) R.string.center_routes_failover else R.string.center_routes_bypass
            "recovered" -> R.string.center_routes_recovered
            "network_changed" -> R.string.center_routes_changed
            "removed" -> R.string.center_routes_removed
            "dns" -> when {
                status.manual != null -> R.string.center_routes_bypass
                status.lines.isNotEmpty() -> R.string.center_routes_fallback
                else -> null
            }
            else -> null
        }
        if (reason != null) {
            Text(
                stringResource(reason),
                color = if (status.reason == "recovered") FscmSuccessInk else FscmWarningInk,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun CenterRouteOption(
    selected: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    FscmCard(
        modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
            .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect),
        padding = 12,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = selected, onClick = null, enabled = enabled)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp), content = content)
        }
    }
}

@Composable
private fun CenterProbeDetails(probe: CenterProbe?, failed: Boolean) {
    if (probe == null) {
        RouteDetail(stringResource(R.string.center_routes_untested))
        return
    }
    probe.latencyMs?.let {
        Text(stringResource(R.string.center_routes_latency, it), fontWeight = FontWeight.Bold, color = FscmBrandDeep)
    }
    RouteDetail(stringResource(R.string.center_routes_samples, probe.successes, probe.attempts, routeTime(probe.atMs)))
    if (probe.error.isNotEmpty() || failed) {
        val message = when (probe.error) {
            "timeout" -> R.string.center_routes_timeout
            "tls" -> R.string.center_routes_tls
            "identity" -> R.string.center_routes_identity
            "http" -> R.string.center_routes_http
            "invalid" -> R.string.center_routes_invalid
            else -> R.string.center_routes_connect
        }
        Text(
            stringResource(message),
            color = if (failed) FscmDangerInk else FscmWarningInk,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun RouteDetail(value: String) {
    Text(value, style = MaterialTheme.typography.bodySmall, color = FscmInkSoft)
}

private fun routeTime(atMs: Long): String = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()).format(Date(atMs))
