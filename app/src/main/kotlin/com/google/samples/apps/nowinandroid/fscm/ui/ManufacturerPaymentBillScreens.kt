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
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AddAPhoto
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Payment
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.google.samples.apps.nowinandroid.R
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
import com.google.samples.apps.nowinandroid.fscm.data.ManufacturerBillBucket
import com.google.samples.apps.nowinandroid.fscm.data.ManufacturerBillGroup
import com.google.samples.apps.nowinandroid.fscm.data.ManufacturerFilteredSummary
import com.google.samples.apps.nowinandroid.fscm.data.ManufacturerPaymentBill
import com.google.samples.apps.nowinandroid.fscm.data.ManufacturerPaymentInfo
import com.google.samples.apps.nowinandroid.fscm.data.PaymentAttachment
import com.google.samples.apps.nowinandroid.fscm.data.PaymentConfigOption
import com.google.samples.apps.nowinandroid.fscm.ui.components.FscmCard
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import com.google.samples.apps.nowinandroid.fscm.ui.ScanAwareAlertDialog as AlertDialog
import com.google.samples.apps.nowinandroid.fscm.ui.ScanAwareBackHandler as BackHandler

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManufacturerPaymentBillsScreen(
    onOpenBill: (Long) -> Unit,
    onOpenSupplierOrder: (Long) -> Unit,
    viewModel: ManufacturerPaymentBillsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val expanded = viewModel.expanded
    LaunchedEffect(viewModel) { viewModel.resume() }

    if (state.showFilters) {
        ManufacturerBillFilterSheet(
            initialStartDate = state.startDate,
            initialEndDate = state.endDate,
            onDismiss = viewModel::closeFilters,
            onApply = viewModel::applyFilters,
        )
    }

    Column(Modifier.fillMaxSize().background(FscmPageTop)) {
        val enabled = !state.loading && !state.loadingMore
        PrimaryTabRow(selectedTabIndex = state.bucket.ordinal) {
            ManufacturerBillBucket.entries.forEach { bucket ->
                Tab(
                    selected = state.bucket == bucket,
                    enabled = enabled,
                    onClick = { viewModel.setBucket(bucket) },
                    text = {
                        Text(
                            stringResource(
                                when (bucket) {
                                    ManufacturerBillBucket.Draft -> R.string.status_draft
                                    ManufacturerBillBucket.PendingPayment -> R.string.mb_pending
                                    ManufacturerBillBucket.Paid -> R.string.mb_paid
                                },
                            ),
                        )
                    },
                )
            }
        }
        BusinessSearchField(
            state.query, stringResource(R.string.mb_search), viewModel::setQuery, viewModel::search,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            onClear = {
                viewModel.setQuery("")
                viewModel.applyFilters("", "")
            },
            onFilter = viewModel::openFilters,
            filtered = state.startDate.isNotEmpty() || state.endDate.isNotEmpty(),
            enabled = enabled,
        )
        PullToRefreshBox(isRefreshing = state.loading, onRefresh = { viewModel.load() }, modifier = Modifier.weight(1f)) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = viewModel.listState,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (state.startDate.isNotBlank() || state.endDate.isNotBlank()) {
                    item {
                        TextButton(onClick = viewModel::openFilters, enabled = enabled) { Text(listOf(state.startDate, state.endDate).joinToString(" – ")) }
                    }
                }
                state.filteredSummary?.let { summary -> item { ManufacturerBillSummaryCard(summary, state.bucket) } }
                state.error?.let { error ->
                    item {
                        BillNotice(error.resolve(), FscmDangerInk) {
                            TextButton(onClick = {
                                viewModel.consumeError()
                                viewModel.load(!state.retryMore)
                            }) { Text(stringResource(R.string.common_retry)) }
                        }
                    }
                }
                if (!state.loading && state.error == null && state.groups.isEmpty()) {
                    item { BillEmpty(stringResource(R.string.mb_empty)) }
                }
                items(state.groups, key = { it.supplierOrder.id }) { group ->
                    val isExpanded = expanded[group.supplierOrder.id] ?: (group.billCount == 1)
                    ManufacturerBillGroupCard(
                        group = group,
                        expanded = isExpanded,
                        onToggle = { expanded[group.supplierOrder.id] = !isExpanded },
                        onOpenBill = onOpenBill,
                        onOpenSupplierOrder = onOpenSupplierOrder,
                    )
                }
                if (state.hasMore) {
                    item {
                        OutlinedButton(
                            onClick = { viewModel.load(false) },
                            enabled = enabled,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            if (state.loadingMore) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            } else {
                                Text(stringResource(R.string.shipping_more))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun amountLabel(bucket: ManufacturerBillBucket) = stringResource(
    when (bucket) {
        ManufacturerBillBucket.Draft -> R.string.mb_total
        ManufacturerBillBucket.PendingPayment -> R.string.mb_balance
        ManufacturerBillBucket.Paid -> R.string.mb_paid_total
    },
)

@Composable
internal fun ManufacturerBillSummaryCard(summary: ManufacturerFilteredSummary, bucket: ManufacturerBillBucket) {
    if (summary.total == 0L || summary.amounts(bucket).isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp)) {
        Text(amountLabel(bucket) + " · " + stringResource(R.string.mb_count, summary.total), color = FscmInkSoft, style = MaterialTheme.typography.bodyMedium)
        summary.amounts(bucket).toSortedMap().forEach { (currency, amount) ->
            Text(money(currency, amount), color = FscmBrandDeep, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }
    }
}

private fun ManufacturerPaymentBill.focusAmount(): Double = when (status) {
    "paid" -> paidTotalAmount
    in pendingPaymentStatuses -> remainingAmount
    else -> totalAmount
}

@Composable
internal fun ManufacturerBillGroupCard(
    group: ManufacturerBillGroup,
    expanded: Boolean,
    onToggle: () -> Unit,
    onOpenBill: (Long) -> Unit,
    onOpenSupplierOrder: (Long) -> Unit,
) {
    val order = group.supplierOrder
    val single = group.bills.singleOrNull()?.bill
    val open = if (single != null) ({ onOpenBill(single.id) }) else onToggle
    FscmCard(Modifier.fillMaxWidth(), onClick = open, spacing = 8) {
        Text(order.manufacturer?.shortName.orEmpty().ifBlank { order.manufacturer?.name.orEmpty().ifBlank { stringResource(R.string.mb_no_supplier) } }, style = MaterialTheme.typography.titleMedium, color = FscmInkStrong, fontWeight = FontWeight.Bold)
        if (single != null) {
            ManufacturerBillRow(single)
        } else {
            val bills = group.bills.map { it.bill }
            val bucket = when (bills.firstOrNull()?.status) {
                "paid" -> ManufacturerBillBucket.Paid
                "draft" -> ManufacturerBillBucket.Draft
                else -> ManufacturerBillBucket.PendingPayment
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(amountLabel(bucket) + " · " + stringResource(R.string.mb_count, bills.size), Modifier.weight(1f), color = FscmInkSoft)
                Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, stringResource(if (expanded) R.string.mb_collapse else R.string.mb_expand), tint = FscmBrandDeep)
            }
            bills.groupBy { it.currency.uppercase(Locale.ROOT) }.toSortedMap().forEach { (currency, rows) ->
                Text(money(currency, rows.sumOf { it.focusAmount() }), style = MaterialTheme.typography.titleLarge, color = FscmBrandDeep, fontWeight = FontWeight.Bold)
            }
            if (expanded) {
                bills.forEach { bill ->
                    HorizontalDivider(color = FscmStrokeSoft)
                    Column(Modifier.fillMaxWidth().clickable { onOpenBill(bill.id) }.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        ManufacturerBillRow(bill)
                    }
                }
            }
        }
        HorizontalDivider(color = FscmStrokeSoft)
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { onOpenSupplierOrder(order.id) }, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(order.code.ifBlank { "#${order.id}" }, color = FscmBrandDeep, fontWeight = FontWeight.SemiBold)
                order.purchaseOrder?.code?.takeIf { it.isNotBlank() }?.let { Text(stringResource(R.string.mb_purchase, it), style = MaterialTheme.typography.bodySmall, color = FscmInkSoft) }
            }
            Icon(Icons.AutoMirrored.Rounded.ArrowForward, stringResource(R.string.feature_supplier_order_detail), tint = FscmBrandDeep)
        }
        if (group.productRefs.isNotEmpty()) Text(group.productRefs.joinToString(" · ") { it.code }, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = FscmInkSoft)
    }
}

@Composable
private fun ManufacturerBillRow(bill: ManufacturerPaymentBill) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(bill.billNo.ifBlank { "#${bill.id}" }, color = FscmBrandDeep, fontWeight = FontWeight.SemiBold)
        BillStatusPill(paymentBillStatusText(bill.status), paymentBillStatusColor(bill.status))
    }
    val label = when (bill.status) {
        "paid" -> R.string.mb_paid_total
        in pendingPaymentStatuses -> R.string.mb_balance
        else -> R.string.mb_total
    }
    Text(stringResource(label), color = FscmInkSoft, style = MaterialTheme.typography.bodySmall)
    Text(money(bill.currency, bill.focusAmount()), color = FscmBrandDeep, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    if (bill.status in pendingPaymentStatuses) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.mb_total) + "  " + money(bill.currency, bill.totalAmount), style = MaterialTheme.typography.bodySmall, color = FscmInkSoft)
            Text(stringResource(R.string.mb_paid_total) + "  " + money(bill.currency, bill.paidTotalAmount), style = MaterialTheme.typography.bodySmall, color = FscmInkSoft)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ManufacturerBillFilterSheet(
    initialStartDate: String,
    initialEndDate: String,
    onDismiss: () -> Unit,
    onApply: (String, String) -> Unit,
) {
    var start by rememberSaveable { mutableStateOf(initialStartDate) }
    var end by rememberSaveable { mutableStateOf(initialEndDate) }
    var picking by rememberSaveable { mutableStateOf("") }
    val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.mb_dates), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (picking.isBlank()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(R.string.mb_today to today, R.string.mb_week to today.minusDays(6), R.string.mb_month to today.withDayOfMonth(1)).forEach { (label, from) ->
                        FilterChip(selected = start == from.toString() && end == today.toString(), onClick = {
                            start = from.toString()
                            end = today.toString()
                        }, label = { Text(stringResource(label)) })
                    }
                }
                OutlinedButton(onClick = { picking = "start" }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.mb_start) + "  " + start) }
                OutlinedButton(onClick = { picking = "end" }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.mb_end) + "  " + end) }
                val valid = end.isBlank() || start <= end
                if (!valid) Text(stringResource(R.string.mb_range_error), color = FscmDangerInk)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(onClick = { onApply("", "") }) { Text(stringResource(R.string.oe_clear)) }
                    Button(onClick = { onApply(start, end) }, enabled = valid, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) { Text(stringResource(R.string.mb_apply)) }
                }
            } else {
                val value = if (picking == "start") start else end
                val picker = rememberDatePickerState(initialSelectedDateMillis = value.takeIf { it.isNotBlank() }?.let { LocalDate.parse(it).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() })
                DatePicker(state = picker, title = null, headline = null, showModeToggle = false)
                Row {
                    TextButton(onClick = { picking = "" }) { Text(stringResource(R.string.common_cancel)) }
                    Button(onClick = {
                        val date = Instant.ofEpochMilli(requireNotNull(picker.selectedDateMillis)).atZone(ZoneOffset.UTC).toLocalDate().toString()
                        if (picking == "start") start = date else end = date
                        picking = ""
                    }, enabled = picker.selectedDateMillis != null, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.common_confirm)) }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManufacturerPaymentBillDetailScreen(
    id: Long,
    onOpenSupplierOrder: (Long) -> Unit,
    onBack: () -> Unit,
    viewModel: ManufacturerPaymentBillDetailViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val detail = state.detail
    val bill = detail?.bill
    var showAllItems by remember { mutableStateOf(false) }
    LaunchedEffect(id) { viewModel.load(id) }

    BackHandler(enabled = state.hasUnsubmittedAttachments) { viewModel.requestDiscardNavigation() }

    if (state.action != null) {
        ManufacturerBillActionSheet(state, viewModel)
    }
    if (state.confirmSubmit) {
        val actionText = when (state.action) {
            ManufacturerBillAction.Reject -> stringResource(R.string.mb_reject_question)
            ManufacturerBillAction.Approve -> stringResource(R.string.mb_approve_question, money(bill?.currency.orEmpty(), state.amount.toDoubleOrNull() ?: 0.0))
            ManufacturerBillAction.Pay -> stringResource(R.string.mb_pay_question, money(bill?.currency.orEmpty(), state.amount.toDoubleOrNull() ?: 0.0))
            null -> stringResource(R.string.common_confirm)
        }
        AlertDialog(
            onDismissRequest = viewModel::cancelSubmit,
            title = { Text(actionText) },
            text = {
                if (state.action != ManufacturerBillAction.Reject) {
                    val remaining = ((bill?.remainingAmount ?: 0.0) - (state.amount.toDoubleOrNull() ?: 0.0)).coerceAtLeast(0.0)
                    Text(stringResource(R.string.mb_summary, detail?.counterparty?.manufacturer?.name.orEmpty().ifBlank { "-" }, money(bill?.currency.orEmpty(), remaining)))
                } else {
                    Text(state.remark)
                }
            },
            confirmButton = { Button(onClick = { viewModel.confirmSubmit(id) }) { Text(stringResource(R.string.common_confirm)) } },
            dismissButton = { TextButton(onClick = viewModel::cancelSubmit) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    if (state.confirmDiscard) {
        AlertDialog(
            onDismissRequest = viewModel::cancelDiscard,
            title = { Text(stringResource(R.string.mb_unsubmitted)) },
            text = { Text(stringResource(R.string.manufacturer_bill_discard_files)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        val navigate = state.discardNavigation
                        viewModel.discardAttachmentsAndCloseAction()
                        if (navigate) onBack()
                    },
                ) { Text(stringResource(R.string.mb_discard)) }
            },
            dismissButton = { TextButton(onClick = viewModel::cancelDiscard) { Text(stringResource(R.string.mb_edit)) } },
        )
    }

    Column(Modifier.fillMaxSize().background(FscmPageTop)) {
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            state.error?.let { error -> item { BillNotice(error.resolve(), FscmDangerInk) { TextButton(onClick = { viewModel.load(id) }) { Text(stringResource(R.string.common_retry)) } } } }
            state.message?.let { message -> item { BillNotice(message.resolve(), FscmSuccessInk) { TextButton(onClick = viewModel::consumeNotice) { Text(stringResource(R.string.common_close)) } } } }
            if (state.loading && bill == null) item { BillLoading(stringResource(R.string.loading)) }
            bill?.let { current ->
                item { BillAmountCard(current, detail.counterparty.manufacturer?.name.orEmpty()) }
                if (current.status == "submitted" && current.approvalProvider == "local" && !current.canReview) {
                    item { BillNotice(current.reviewReason.ifBlank { stringResource(R.string.mb_review_denied) }, FscmWarningInk) }
                }
                detail.paymentExecution?.takeIf { !it.canExecute }?.let { execution ->
                    item { BillNotice(execution.blockedReason.ifBlank { stringResource(R.string.mb_blocked) }, FscmDangerInk) }
                }
                if (current.approvalProvider != "local") {
                    item { BillNotice(stringResource(R.string.mb_wecom), FscmWarningInk) }
                }
                if (current.status == "credit_pending_repayment") {
                    item { BillNotice(stringResource(R.string.mb_web), FscmWarningInk) }
                }
                item { BillPaymentInformationCard(current, detail.counterparty.paymentInfos) }
                item { ManufacturerAndOrderCard(detail, onOpenSupplierOrder) }
                detail.sourceDetail?.takeIf { it.items.isNotEmpty() }?.let { source ->
                    item {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.mb_products), color = FscmInkStrong, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            if (source.items.size > 3) TextButton(onClick = { showAllItems = !showAllItems }) { Text(if (showAllItems) stringResource(R.string.mb_collapse) else stringResource(R.string.mb_all, source.items.size)) }
                        }
                    }
                    items(if (showAllItems) source.items else source.items.take(3), key = { it.supplierOrderItemId }) { item ->
                        BillCard {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(item.productCode.ifBlank { item.skuCode.ifBlank { stringResource(R.string.mb_products) } }, color = FscmInkStrong, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                Text(money(item.currency, item.totalAmount), color = FscmBrandDeep, fontWeight = FontWeight.Bold)
                            }
                            Text(item.productName.ifBlank { item.skuName.ifBlank { stringResource(R.string.business_unnamed_product) } }, color = FscmInkSoft, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(stringResource(R.string.mb_item, item.skuCode.ifBlank { "-" }, item.boxCount, item.totalQty), color = FscmInkSoft)
                            Text(stringResource(R.string.mb_unit) + "  " + money(item.currency, item.unitPrice), color = FscmInkSoft)
                        }
                    }
                }
                item { BillAttachmentHistoryCard(current.attachments, state.payments) }
                if (current.approverName.isNotBlank() || current.approvalRemark.isNotBlank()) {
                    item {
                        BillCard {
                            Text(stringResource(R.string.mb_log), color = FscmInkStrong, fontWeight = FontWeight.Bold)
                            if (current.approverName.isNotBlank()) Text(stringResource(R.string.mb_actor) + "  ${current.approverName}", color = FscmInkSoft)
                            if (current.approvedAt.isNotBlank()) Text(stringResource(R.string.mb_time) + "  ${current.approvedAt.displayDateTime()}", color = FscmInkSoft)
                            if (current.approvalRemark.isNotBlank()) Text(stringResource(R.string.mb_note) + "  ${current.approvalRemark}", color = FscmInkSoft)
                            if (current.approvalException) Text(current.approvalExceptionReason.ifBlank { stringResource(R.string.mb_error) }, color = FscmDangerInk, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        bill?.let { current ->
            ManufacturerBillPaymentActions(
                bill = current,
                canExecute = detail.paymentExecution?.canExecute != false,
                submitting = state.submitting,
                onApprove = viewModel::openApprove,
                onPay = viewModel::openPayment,
                onReject = viewModel::openReject,
            )
        }
    }
}

@Composable
internal fun ManufacturerBillPaymentActions(
    bill: ManufacturerPaymentBill,
    canExecute: Boolean,
    submitting: Boolean,
    onApprove: () -> Unit,
    onPay: () -> Unit,
    onReject: () -> Unit,
) {
    if (bill.approvalProvider != "local") return
    val approve = bill.status == "submitted"
    if (approve && !bill.canReview) return
    if (!approve && !(canExecute && bill.status == "partial_paid" && bill.paymentStrategy == "deposit_payment")) return
    BusinessFooter {
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (approve) {
                TextButton(onClick = onReject, enabled = !submitting) { Text(stringResource(R.string.business_reject), color = FscmDangerInk) }
            }
            Button(
                onClick = if (approve) onApprove else onPay,
                enabled = !submitting && canExecute,
                modifier = (if (LocalDensity.current.fontScale >= 1.3f || LocalConfiguration.current.screenWidthDp < 350) Modifier.fillMaxWidth() else Modifier.weight(1f)).heightIn(min = 56.dp),
            ) {
                Icon(Icons.Rounded.Payment, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(if (approve) R.string.manufacturer_bill_pay_approve else R.string.manufacturer_bill_continue_payment),
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
private fun BillAmountCard(bill: ManufacturerPaymentBill, manufacturer: String) {
    BillCard {
        Text(manufacturer.ifBlank { stringResource(R.string.mb_no_supplier) }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        ManufacturerBillRow(bill)
        if (bill.totalAmount > 0 && bill.status in pendingPaymentStatuses) {
            LinearProgressIndicator(progress = { (bill.paidTotalAmount / bill.totalAmount).toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth(), trackColor = FscmBrandSoft)
        }
    }
}

@Composable
private fun ManufacturerAndOrderCard(
    detail: com.google.samples.apps.nowinandroid.fscm.data.ManufacturerBillDetail,
    onOpenSupplierOrder: (Long) -> Unit,
) {
    val manufacturer = detail.counterparty.manufacturer
    val related = detail.paymentExecution?.relatedSupplierOrders?.firstOrNull()
    BillCard {
        Text(stringResource(R.string.mb_linked), color = FscmInkStrong, fontWeight = FontWeight.Bold)
        Text(manufacturer?.shortName.orEmpty().ifBlank { manufacturer?.name.orEmpty().ifBlank { stringResource(R.string.mb_no_supplier) } }, color = FscmInkStrong, style = MaterialTheme.typography.titleMedium)
        manufacturer?.code?.takeIf(String::isNotBlank)?.let { Text(stringResource(R.string.mb_code) + "  $it", color = FscmInkSoft) }
        related?.let { order ->
            HorizontalDivider(color = FscmStrokeSoft)
            Row(
                modifier = Modifier.fillMaxWidth().clickable { onOpenSupplierOrder(order.id) }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.feature_supplier_orders) + "  ${order.code.ifBlank { "#${order.id}" }}", color = FscmBrandMain, fontWeight = FontWeight.SemiBold)
                    if (order.purchaseOrderCode.isNotBlank()) Text(stringResource(R.string.mb_purchase, order.purchaseOrderCode), color = FscmInkSoft)
                }
                Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = stringResource(R.string.feature_supplier_order_detail), tint = FscmBrandMain)
            }
        }
    }
}

@Composable
private fun BillPaymentInformationCard(bill: ManufacturerPaymentBill, infos: List<ManufacturerPaymentInfo>) {
    val selectedInfo = infos.firstOrNull { it.id == bill.manufacturerPaymentInfoId }
    BillCard {
        Text(stringResource(R.string.mb_info), color = FscmInkStrong, fontWeight = FontWeight.Bold)
        Text(stringResource(R.string.mb_actual) + "  ${money(bill.currency, bill.paidTotalAmount)}", color = FscmBrandDeep, fontWeight = FontWeight.SemiBold)
        Text(stringResource(R.string.mb_method) + "  ${bill.paymentMethod.ifBlank { stringResource(R.string.oe_not_recorded) }}", color = FscmInkStrong)
        Text(stringResource(R.string.mb_source) + "  ${bill.paymentSource.ifBlank { stringResource(R.string.oe_not_recorded) }}", color = FscmInkStrong)
        Text(stringResource(R.string.mb_payer) + "  ${bill.payer.ifBlank { stringResource(R.string.oe_not_recorded) }}", color = FscmInkSoft)
        Text(stringResource(R.string.mb_date) + "  ${bill.paymentDate.ifBlank { bill.paidAt }.displayDateTime().ifBlank { stringResource(R.string.oe_not_recorded) }}", color = FscmInkSoft)
        if (bill.chengyisheOrderNo.isNotBlank()) Text(stringResource(R.string.mb_id) + "  ${bill.chengyisheOrderNo}", color = FscmInkSoft)
        HorizontalDivider(color = FscmStrokeSoft)
        Text(stringResource(R.string.mb_account), color = FscmInkStrong, fontWeight = FontWeight.SemiBold)
        if (selectedInfo == null) {
            Text(if (bill.manufacturerPaymentInfoId == null) stringResource(R.string.mb_none) else stringResource(R.string.mb_gone), color = FscmInkSoft)
        } else {
            Text(selectedInfo.displayLabel(), color = FscmInkSoft)
            if (selectedInfo.accountNo.isNotBlank()) Text(stringResource(R.string.mb_number) + "  ${selectedInfo.accountNo}", color = FscmInkStrong)
            if (selectedInfo.bankBranch.isNotBlank()) Text(stringResource(R.string.mb_branch) + "  ${selectedInfo.bankBranch}", color = FscmInkSoft)
            if (selectedInfo.qrImageUrl.isNotBlank()) ManufacturerPaymentQrLink(selectedInfo.qrImageUrl)
            if (selectedInfo.remark.isNotBlank()) Text(selectedInfo.remark, color = FscmInkSoft)
        }
    }
}

@Composable
private fun BillAttachmentHistoryCard(
    billAttachments: List<PaymentAttachment>,
    payments: List<com.google.samples.apps.nowinandroid.fscm.data.ManufacturerBillPayment>,
) {
    BillCard {
        Text(stringResource(R.string.mb_history), color = FscmInkStrong, fontWeight = FontWeight.Bold)
        Text(if (billAttachments.isEmpty()) stringResource(R.string.mb_no_files) else stringResource(R.string.mb_files, billAttachments.size), color = FscmInkSoft)
        billAttachments.forEach { attachment -> AttachmentLink(attachment) }
        payments.forEachIndexed { index, payment ->
            HorizontalDivider(color = FscmStrokeSoft)
            Text("#${index + 1}  " + money(payment.currency, payment.amount), color = FscmBrandDeep, fontWeight = FontWeight.Bold)
            Text("${payment.paymentDate.ifBlank { payment.createdAt }.displayDateTime()} · ${payment.payer.ifBlank { stringResource(R.string.oe_not_recorded) }}", color = FscmInkSoft)
            Text(stringResource(R.string.mb_method) + "  ${payment.paymentMethod.ifBlank { stringResource(R.string.oe_not_recorded) }}", color = FscmInkSoft)
            Text(stringResource(R.string.mb_source) + "  ${payment.paymentSource.ifBlank { stringResource(R.string.oe_not_recorded) }}", color = FscmInkSoft)
            if (payment.remark.isNotBlank()) Text(payment.remark, color = FscmInkSoft)
            payment.attachments.forEach { AttachmentLink(it) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ManufacturerBillActionSheet(
    state: ManufacturerPaymentBillDetailUiState,
    viewModel: ManufacturerPaymentBillDetailViewModel,
) {
    val detail = state.detail ?: return
    val bill = detail.bill
    val action = state.action ?: return
    val infos = detail.counterparty.paymentInfos.filter { info ->
        when {
            state.isCreditApproval -> info.type == CREDIT_PAYMENT_INFO_TYPE
            action == ManufacturerBillAction.Pay -> info.type != CREDIT_PAYMENT_INFO_TYPE
            else -> true
        }
    }
    ModalBottomSheet(onDismissRequest = viewModel::closeAction, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().imePadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(
                    when (action) {
                        ManufacturerBillAction.Approve -> stringResource(R.string.mb_action_review)
                        ManufacturerBillAction.Reject -> stringResource(R.string.mb_action_reject)
                        ManufacturerBillAction.Pay -> stringResource(R.string.mb_action_pay)
                    },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
            }
            state.error?.let { error -> item { BillNotice(error.resolve(), FscmDangerInk) } }
            if (action == ManufacturerBillAction.Reject) {
                item {
                    OutlinedTextField(state.remark, viewModel::setRemark, label = { Text(stringResource(R.string.mb_reason)) }, minLines = 3, modifier = Modifier.fillMaxWidth())
                }
            } else {
                if (infos.isNotEmpty() || !state.isCreditApproval) {
                    item {
                        Text(stringResource(R.string.mb_account), fontWeight = FontWeight.SemiBold)
                        if (infos.isEmpty()) Text(stringResource(R.string.mb_unavailable), color = FscmDangerInk)
                    }
                }
                items(infos, key = { it.id }) { info ->
                    FilterChip(
                        selected = state.paymentInfoId == info.id,
                        onClick = { viewModel.setPaymentInfo(info.id) },
                        label = { Text(info.displayLabel()) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (state.paymentInfoId == info.id && info.qrImageUrl.isNotBlank()) ManufacturerPaymentQrLink(info.qrImageUrl)
                }
                if (action == ManufacturerBillAction.Approve && !state.isCreditApproval) {
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = !state.partialPayment, onClick = { viewModel.setPartialPayment(false) }, label = { Text(stringResource(R.string.mb_full)) })
                            FilterChip(selected = state.partialPayment, onClick = { viewModel.setPartialPayment(true) }, label = { Text(stringResource(R.string.mb_deposit)) })
                        }
                    }
                }
                item {
                    OutlinedTextField(
                        value = state.amount,
                        onValueChange = viewModel::setAmount,
                        enabled = !state.submitting && !state.isCreditApproval,
                        label = { Text(stringResource(R.string.mb_actual) + " (${bill.currency})") },
                        supportingText = { Text(stringResource(R.string.mb_total) + " " + money(bill.currency, bill.totalAmount) + " · " + stringResource(R.string.mb_balance) + " " + money(bill.currency, bill.remainingAmount)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                item {
                    PaymentOptionSelector(
                        label = stringResource(R.string.mb_method) + " *",
                        value = state.paymentMethod,
                        options = if (action == ManufacturerBillAction.Pay) state.paymentMethods.filterNot { it.name == CREDIT_PAYMENT_METHOD } else state.paymentMethods,
                        onSelect = viewModel::setPaymentMethod,
                    )
                }
                if (state.isCreditApproval) {
                    item {
                        OutlinedTextField(
                            value = state.chengyisheOrderNo,
                            onValueChange = viewModel::setChengyisheOrderNo,
                            label = { Text(stringResource(R.string.mb_id) + " *") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                item {
                    PaymentOptionSelector(
                        label = stringResource(R.string.mb_source) + " *",
                        value = state.paymentSource,
                        options = if (state.isCreditApproval) emptyList() else state.paymentSources,
                        onSelect = viewModel::setPaymentSource,
                    )
                }
                if (action == ManufacturerBillAction.Pay) {
                    item { OutlinedTextField(state.payer, viewModel::setPayer, label = { Text(stringResource(R.string.mb_payer) + " · " + stringResource(R.string.mb_optional)) }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
                    item { OutlinedTextField(state.paymentDate, viewModel::setPaymentDate, label = { Text(stringResource(R.string.mb_paydate)) }, placeholder = { Text("YYYY-MM-DD") }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
                }
                item { OutlinedTextField(state.remark, viewModel::setRemark, label = { Text(stringResource(R.string.mb_note) + " · " + stringResource(R.string.mb_optional)) }, minLines = 2, modifier = Modifier.fillMaxWidth()) }
                item { PendingAttachmentPicker(state, viewModel) }
            }
            item {
                Button(
                    onClick = viewModel::requestSubmit,
                    enabled = !state.submitting && !state.uploading && state.failedAttachment == null && (action == ManufacturerBillAction.Reject || state.isCreditApproval || infos.isNotEmpty()),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (state.submitting) {
                        CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                    } else {
                        Text(if (action == ManufacturerBillAction.Reject) stringResource(R.string.mb_reject) else stringResource(R.string.mb_check))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PaymentOptionSelector(
    label: String,
    value: String,
    options: List<PaymentConfigOption>,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it && options.isNotEmpty() },
        modifier = Modifier.fillMaxWidth(),
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = {},
            readOnly = true,
            enabled = options.isNotEmpty(),
            label = { Text(label) },
            placeholder = { Text(if (options.isEmpty()) stringResource(R.string.mb_options) else stringResource(R.string.mb_choose)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable).fillMaxWidth(),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.name) },
                    onClick = {
                        onSelect(option.name)
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
private fun PendingAttachmentPicker(
    state: ManufacturerPaymentBillDetailUiState,
    viewModel: ManufacturerPaymentBillDetailViewModel,
) {
    val context = LocalContext.current
    var cameraUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(viewModel::upload) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        if (success) cameraUri?.let(viewModel::upload)
    }
    fun launchCamera() {
        val directory = File(context.cacheDir, "payment-attachments").apply { mkdirs() }
        val file = File(directory, "payment-${System.currentTimeMillis()}.jpg")
        cameraUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        camera.launch(requireNotNull(cameraUri))
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchCamera() else Toast.makeText(context, R.string.shipping_camera_permission, Toast.LENGTH_SHORT).show()
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.mb_attachment), fontWeight = FontWeight.SemiBold)
        state.pendingAttachments.forEach { attachment ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                AttachmentLink(attachment, Modifier.weight(1f))
                TextButton(onClick = { viewModel.removeAttachment(attachment) }) { Text(stringResource(R.string.shipping_remove)) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { filePicker.launch(arrayOf("image/*", "application/pdf")) },
                enabled = !state.uploading && !state.submitting && state.pendingAttachments.size < 5,
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Rounded.AttachFile, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.mb_pick))
            }
            OutlinedButton(
                onClick = {
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                        launchCamera()
                    } else {
                        permission.launch(Manifest.permission.CAMERA)
                    }
                },
                enabled = !state.uploading && !state.submitting && state.pendingAttachments.size < 5,
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Rounded.AddAPhoto, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.shipping_take_photo))
            }
        }
        if (state.uploading) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.mb_upload), color = FscmInkSoft)
            }
        }
        state.failedAttachment?.let { uri ->
            Text(stringResource(R.string.manufacturer_bill_attachment_failed), color = MaterialTheme.colorScheme.error)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { viewModel.upload(uri) }) { Text(stringResource(R.string.common_retry)) }
                TextButton(onClick = viewModel::clearFailedAttachment) { Text(stringResource(R.string.manufacturer_bill_remove_attachment)) }
            }
        }
        Text(stringResource(R.string.mb_limits), color = FscmInkSoft, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun AttachmentLink(attachment: PaymentAttachment, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var imagePreview by remember { mutableStateOf(false) }
    var imageFailed by remember(attachment.url) { mutableStateOf(false) }
    val isPdf = attachment.mimeType == "application/pdf" || attachment.name.endsWith(".pdf", true) || Uri.parse(attachment.url).path.orEmpty().endsWith(".pdf", true)
    Row(
        modifier = modifier.fillMaxWidth().clickable {
            if (attachment.url.isBlank()) {
                Toast.makeText(context, R.string.mb_file_error, Toast.LENGTH_SHORT).show()
            } else if (!isPdf) {
                imagePreview = true
            } else if (attachment.url.isNotBlank()) {
                runCatching {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(attachment.url)).apply {
                            setDataAndType(Uri.parse(attachment.url), attachment.mimeType.ifBlank { "application/pdf" })
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        },
                    )
                }.onFailure {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(attachment.url))) }
                        .onFailure { Toast.makeText(context, R.string.mb_no_viewer, Toast.LENGTH_SHORT).show() }
                }
            }
        }.padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (isPdf) Icons.Rounded.PictureAsPdf else Icons.Rounded.AttachFile, contentDescription = null, tint = FscmBrandMain)
        Spacer(Modifier.width(8.dp))
        Text(attachment.name.ifBlank { stringResource(R.string.mb_view) }, color = FscmBrandMain, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (imagePreview) {
        AlertDialog(
            onDismissRequest = { imagePreview = false },
            confirmButton = { TextButton(onClick = { imagePreview = false }) { Text(stringResource(R.string.common_close)) } },
            text = {
                if (imageFailed) {
                    Text(stringResource(R.string.mb_img_error))
                } else {
                    AsyncImage(
                        model = attachment.url,
                        contentDescription = attachment.name,
                        modifier = Modifier.fillMaxWidth().height(420.dp),
                        contentScale = ContentScale.Fit,
                        onError = { imageFailed = true },
                    )
                }
            },
        )
    }
}

@Composable
private fun BillCard(
    containerColor: Color = Color.White,
    content: @Composable ColumnScope.() -> Unit,
) {
    FscmCard(Modifier.fillMaxWidth(), containerColor = containerColor, spacing = 8, content = content)
}

@Composable
private fun BillStatusPill(text: String, color: Color) = StatusChip(text, color)

@Composable
private fun BillNotice(text: String, color: Color, action: @Composable (() -> Unit)? = null) {
    Surface(modifier = Modifier.fillMaxWidth(), color = color.copy(alpha = 0.09f), shape = RoundedCornerShape(8.dp)) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, color = color, modifier = Modifier.weight(1f))
            action?.invoke()
        }
    }
}

@Composable
private fun BillLoading(text: String) = BillCard {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(10.dp))
        Text(text, color = FscmInkSoft)
    }
}

@Composable
private fun BillEmpty(text: String) = BusinessEmpty(text)

@Composable
private fun paymentBillStatusText(status: String): String = when (status.lowercase()) {
    "draft" -> stringResource(R.string.status_draft)
    "submitted" -> stringResource(R.string.mb_review)
    "approved" -> stringResource(R.string.mb_approved)
    "partial_paid" -> stringResource(R.string.mb_partial)
    "credit_pending_repayment" -> stringResource(R.string.mb_credit)
    "paid" -> stringResource(R.string.mb_paid)
    "rejected" -> stringResource(R.string.mb_rejected)
    "voided" -> stringResource(R.string.status_voided)
    else -> status.ifBlank { stringResource(R.string.common_unknown) }
}

private fun paymentBillStatusColor(status: String): Color = when (status.lowercase()) {
    "paid" -> FscmSuccessInk
    "rejected", "voided" -> FscmDangerInk
    "draft", "submitted", "credit_pending_repayment" -> FscmWarningInk
    else -> FscmBrandMain
}

private val pendingPaymentStatuses = setOf("submitted", "approved", "partial_paid", "credit_pending_repayment")

private fun money(currency: String, amount: Double): String {
    val code = currency.ifBlank { "CNY" }.uppercase()
    val symbol = if (code == "CNY") "¥" else "$code "
    return "$symbol${String.format(Locale.US, "%,.2f", amount)}"
}

@Composable
private fun ManufacturerPaymentInfo.displayLabel(): String {
    val typeName = when (type) {
        "bank_card" -> bankName.ifBlank { stringResource(R.string.mb_card) }
        "alipay_qr" -> stringResource(R.string.mb_provider_alipay)
        "wechat_qr" -> stringResource(R.string.mb_provider_wechat)
        "coral_payment" -> stringResource(R.string.mb_provider_coral)
        "chengyishe" -> stringResource(R.string.mb_provider_credit)
        else -> customTypeName.ifBlank { stringResource(R.string.mb_other) }
    }
    val tail = accountNo.takeLast(4).takeIf(String::isNotBlank)?.let { " · " + stringResource(R.string.mb_tail, it) }.orEmpty()
    val owner = accountName.takeIf(String::isNotBlank)?.let { " · $it" }.orEmpty()
    return "$typeName$owner$tail"
}

private fun String.displayDateTime(): String = replace('T', ' ').take(19)
