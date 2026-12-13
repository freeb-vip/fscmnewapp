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

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.samples.apps.nowinandroid.R
import com.google.samples.apps.nowinandroid.fscm.data.CrossOrderReceivingRepository
import com.google.samples.apps.nowinandroid.fscm.data.CrossOrderScanEntity
import com.google.samples.apps.nowinandroid.fscm.data.CrossOrderScanPending
import com.google.samples.apps.nowinandroid.fscm.data.InboundReviewOffer
import com.google.samples.apps.nowinandroid.fscm.data.confirmation
import com.google.samples.apps.nowinandroid.fscm.data.crossText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import com.google.samples.apps.nowinandroid.fscm.ui.ScanAwareAlertDialog as AlertDialog

class CrossOrderReceivingController(private val scope: CoroutineScope, private val repository: CrossOrderReceivingRepository, private val feedback: com.google.samples.apps.nowinandroid.fscm.device.ReceivingScanFeedback) {
    val tasks = MutableStateFlow<List<CrossOrderScanEntity>>(emptyList())
    val review = MutableStateFlow<InboundReviewOffer?>(null)
    val selected = MutableStateFlow<String?>(null)
    val busy = MutableStateFlow(false)
    val queueOpen = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)
    private var observation: Job? = null
    val isBlocking get() = queueOpen.value || selected.value != null || review.value != null || busy.value

    fun load(sourceId: Long, refreshRemote: Boolean = true) {
        observation?.cancel()
        queueOpen.value = false
        review.value = null
        selected.value = null
        observation = scope.launch {
            var initialized = false
            repository.observe(sourceId).collect { rows ->
                if (initialized && rows.any { row -> row.state == "completed" && tasks.value.any { it.id == row.id && it.state != "completed" } }) feedback.success()
                tasks.value = rows
                initialized = true
            }
        }
        if (refreshRemote) {
            scope.launch {
                runCatching { repository.prepare(sourceId) }
                runCatching { repository.sync() }.onFailure { error.value = it.message }
            }
        }
    }

    fun handle(failure: Throwable): Boolean {
        if (failure is InboundReviewOffer) {
            feedback.failure()
            review.value = failure
            return true
        }
        if (failure !is CrossOrderScanPending) return false
        feedback.failure()
        if (failure.task.state == "awaiting_confirmation") selected.value = failure.task.id
        return true
    }

    fun submitReview() = scope.launch {
        if (busy.value) return@launch
        val offer = review.value ?: return@launch
        busy.value = true
        try {
            repository.submitOriginalScan(offer)
        } catch (failure: Exception) {
            if (failure is kotlinx.coroutines.CancellationException) throw failure
            error.value = failure.message
        } finally {
            review.value = null
            busy.value = false
        }
    }

    fun dismiss() {
        if (!busy.value) selected.value = null
    }
    fun open(id: String) {
        if (!busy.value) selected.value = id
    }
    fun confirm(id: String) = scope.launch {
        if (busy.value) return@launch
        busy.value = true
        runCatching { repository.confirm(id) }.onFailure { error.value = it.message }
        busy.value = false
        selected.value = null
    }
    fun retry(id: String) = scope.launch {
        if (busy.value) return@launch
        busy.value = true
        runCatching { repository.retry(id) }.onFailure { error.value = it.message }
        busy.value = false
    }
}

@Composable
fun CrossOrderReceivingPanel(controller: CrossOrderReceivingController, compact: Boolean = false) {
    val tasks by controller.tasks.collectAsStateWithLifecycle()
    val review by controller.review.collectAsStateWithLifecycle()
    val selected by controller.selected.collectAsStateWithLifecycle()
    val busy by controller.busy.collectAsStateWithLifecycle()
    val error by controller.error.collectAsStateWithLifecycle()
    val listOpen by controller.queueOpen.collectAsStateWithLifecycle()
    if (tasks.isNotEmpty() || error != null) {
        Column {
            error?.let { Text(it) }
            TextButton(onClick = { controller.queueOpen.value = true }) {
                Text(stringResource(R.string.co_queue) + " · ${tasks.count { it.state != "completed" }}")
            }
            if (!compact) tasks.firstOrNull()?.let { Text(it.message) }
        }
    }
    review?.let { offer ->
        AlertDialog(
            modifier = Modifier.onPreviewKeyEvent { it.key == Key.Enter || it.key == Key.NumPadEnter },
            onDismissRequest = { if (!busy) controller.review.value = null },
            title = { Text(stringResource(R.string.inbound_review_title)) },
            text = { Text(stringResource(R.string.inbound_review_explanation, offer.task.sourceSessionId, offer.task.rawCode.take(100), offer.location)) },
            confirmButton = { TextButton(enabled = !busy, onClick = { controller.submitReview() }) { Text(stringResource(R.string.inbound_review_submit)) } },
            dismissButton = { TextButton(enabled = !busy, onClick = { controller.review.value = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    if (listOpen) {
        AlertDialog(
            onDismissRequest = { controller.queueOpen.value = false },
            title = { Text(stringResource(R.string.co_review)) },
            text = {
                LazyColumn(Modifier.heightIn(max = 400.dp)) {
                    items(tasks, key = { it.id }) { task ->
                        Column {
                            Text(task.rawCode)
                            Text(task.message)
                            if (task.state == "awaiting_confirmation") {
                                TextButton(enabled = !busy, onClick = {
                                    controller.queueOpen.value = false
                                    controller.open(task.id)
                                }) { Text(stringResource(R.string.co_continue)) }
                            } else if (task.state != "completed") {
                                TextButton(enabled = !busy, onClick = { controller.retry(task.id) }) { Text(if (task.state == "needs_identification") stringResource(R.string.co_retry) else stringResource(R.string.common_retry)) }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { controller.queueOpen.value = false }) { Text(stringResource(R.string.common_close)) } },
        )
    }
    val task = tasks.firstOrNull { it.id == selected }
    val confirmation = task?.confirmation()
    if (task != null && confirmation != null) {
        AlertDialog(
            modifier = Modifier.onPreviewKeyEvent { it.key == Key.Enter || it.key == Key.NumPadEnter },
            onDismissRequest = controller::dismiss,
            title = { Text(stringResource(R.string.co_confirm)) },
            text = {
                Column {
                    Text(stringResource(R.string.co_current) + "  ${confirmation.crossText("source_order_code")}")
                    Text(stringResource(R.string.co_owner) + "  ${confirmation.crossText("target_order_code")}")
                    Text(stringResource(R.string.co_warehouse) + "  ${confirmation.crossText("warehouse_name")}")
                    Text(stringResource(R.string.co_label) + "  ${confirmation.crossText("label_code")}")
                    Text("SKU：${confirmation.crossText("sku_code")}" + " · " + stringResource(R.string.co_qty) + "  ${confirmation.crossText("quantity")}")
                    if (task.operation == "inbound") Text(stringResource(R.string.co_location) + "  ${confirmation.crossText("location_code")}")
                    Text(stringResource(R.string.co_offline))
                }
            },
            confirmButton = { TextButton(enabled = !busy, onClick = { controller.confirm(task.id) }) { Text(if (task.operation == "inbound") stringResource(R.string.co_inbound) else stringResource(R.string.co_receive)) } },
            dismissButton = { TextButton(enabled = !busy, onClick = controller::dismiss) { Text(stringResource(R.string.co_later)) } },
        )
    }
}
