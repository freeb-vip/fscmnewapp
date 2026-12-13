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

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.samples.apps.nowinandroid.R
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmBrandDeep
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmBrandMain
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmDangerInk
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmInkSoft
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmInkStrong
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmPageTop
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmStrokeSoft
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmSuccessInk
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmWarningInk
import com.google.samples.apps.nowinandroid.fscm.data.ApprovalAdjustment
import com.google.samples.apps.nowinandroid.fscm.data.BusinessFilter
import com.google.samples.apps.nowinandroid.fscm.data.CentralReceiptBoxLabel
import com.google.samples.apps.nowinandroid.fscm.data.CentralReceiptScanResult
import com.google.samples.apps.nowinandroid.fscm.data.PurchaseApproval
import com.google.samples.apps.nowinandroid.fscm.data.ReceivingQuickScanResponse
import com.google.samples.apps.nowinandroid.fscm.data.SupplierOrder
import com.google.samples.apps.nowinandroid.fscm.data.SupplierOrderCategory
import com.google.samples.apps.nowinandroid.fscm.data.SupplierOrderFilters
import com.google.samples.apps.nowinandroid.fscm.data.SupplierOrderItem
import com.google.samples.apps.nowinandroid.fscm.data.SupplierOrderWarehouse
import com.google.samples.apps.nowinandroid.fscm.data.allowedSupplierOrderStatuses
import com.google.samples.apps.nowinandroid.fscm.data.calculatedAmount
import com.google.samples.apps.nowinandroid.fscm.data.detailSummary
import com.google.samples.apps.nowinandroid.fscm.ui.components.FscmCard
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.google.samples.apps.nowinandroid.fscm.ui.ScanAwareAlertDialog as AlertDialog

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SupplierOrdersScreen(
    onOpenDetail: (Long) -> Unit,
    viewModel: SupplierOrdersViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.load() }

    if (state.filterSheetVisible) {
        SupplierOrderFilterSheet(
            filters = state.draftFilters,
            warehouses = state.warehouses,
            warehousesLoading = state.warehousesLoading,
            warehouseError = state.warehouseError,
            onFiltersChange = viewModel::updateDraftFilters,
            onRetryWarehouses = viewModel::loadWarehouses,
            onApply = viewModel::applyFilters,
            onReset = viewModel::resetFilters,
            onDismiss = viewModel::dismissFilters,
        )
    }
    state.statusConfirmation?.let { confirmation ->
        SupplierOrderStatusDialog(
            confirmation = confirmation,
            remark = state.statusRemark,
            submitting = state.submittingOrderId == confirmation.order.id,
            onRemarkChange = viewModel::setStatusRemark,
            onConfirm = viewModel::confirmStatusUpdate,
            onDismiss = viewModel::dismissStatusConfirmation,
        )
    }

    BusinessPage {
        item {
            SearchBar(
                state.query,
                stringResource(if (state.searchByProductCode) R.string.business_product_code_filter else R.string.business_search_supplier_orders),
                viewModel::setQuery,
            ) { viewModel.load(reset = true) }
        }
        item {
            FilterChip(
                selected = state.searchByProductCode,
                onClick = { viewModel.setSearchByProductCode(!state.searchByProductCode) },
                enabled = !state.loading && !state.loadingMore,
                label = { Text(stringResource(R.string.business_product_code_filter)) },
            )
        }
        item { Notice(state.error, state.message, viewModel::consumeNotice) }
        item {
            MetricRow(
                listOf(
                    stringResource(R.string.business_metric_orders) to state.total.toString(),
                    stringResource(R.string.business_metric_boxes) to state.orders.sumOf { it.totalBoxCount }.toString(),
                    stringResource(R.string.business_metric_volume) to "%.3f m\u00b3".format(state.orders.sumOf { it.totalVolume }),
                ),
            )
        }
        item { SupplierOrderCategories(state.category, viewModel::setCategory) }
        if (state.loading && state.orders.isEmpty()) item { LoadingRow() }
        if (!state.loading && state.orders.isEmpty()) item { EmptyState(stringResource(R.string.business_no_supplier_orders)) }
        items(state.orders, key = { it.id }) { order ->
            SupplierOrderCard(
                order = order,
                submitting = state.submittingOrderId == order.id,
                onClick = { onOpenDetail(order.id) },
                onStatus = { target -> viewModel.requestStatusUpdate(order, target) },
            )
        }
        if (state.hasMore) {
            item {
                OutlinedButton(
                    onClick = viewModel::loadMore,
                    enabled = !state.loadingMore,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (state.loadingMore) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Text(stringResource(R.string.common_load_more))
                    }
                }
            }
        }
    }
}

@Composable
private fun SupplierOrderCategories(
    selected: SupplierOrderCategory,
    onSelected: (SupplierOrderCategory) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SupplierOrderCategory.entries.forEach { category ->
            FilterChip(
                selected = selected == category,
                onClick = { onSelected(category) },
                label = {
                    Text(
                        stringResource(
                            when (category) {
                                SupplierOrderCategory.InProgress -> R.string.business_supplier_in_progress
                                SupplierOrderCategory.Completed -> R.string.status_completed
                                SupplierOrderCategory.All -> R.string.common_all
                            },
                        ),
                    )
                },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SupplierOrderFilterSheet(
    filters: SupplierOrderFilters,
    warehouses: List<SupplierOrderWarehouse>,
    warehousesLoading: Boolean,
    warehouseError: UiText?,
    onFiltersChange: ((SupplierOrderFilters) -> SupplierOrderFilters) -> Unit,
    onRetryWarehouses: () -> Unit,
    onApply: () -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    var warehouseMenuExpanded by remember { mutableStateOf(false) }
    val selectedWarehouse = warehouses.firstOrNull { it.code == filters.warehouseCode }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.business_supplier_filters),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = FscmInkStrong,
            )
            Box(Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { warehouseMenuExpanded = true },
                    enabled = !warehousesLoading,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        selectedWarehouse?.let { "${it.name} \u00b7 ${it.code}" }
                            ?: stringResource(R.string.business_all_warehouses),
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null)
                }
                DropdownMenu(
                    expanded = warehouseMenuExpanded,
                    onDismissRequest = { warehouseMenuExpanded = false },
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.business_all_warehouses)) },
                        onClick = {
                            warehouseMenuExpanded = false
                            onFiltersChange { it.copy(warehouseCode = "") }
                        },
                    )
                    warehouses.forEach { warehouse ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    "${warehouse.name} \u00b7 ${warehouse.code}",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            onClick = {
                                warehouseMenuExpanded = false
                                onFiltersChange { it.copy(warehouseCode = warehouse.code) }
                            },
                        )
                    }
                }
            }
            if (warehousesLoading) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.business_loading_warehouses), color = FscmInkSoft)
                }
            }
            warehouseError?.let { error ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(error.resolve(), color = FscmDangerInk, modifier = Modifier.weight(1f))
                    TextButton(onClick = onRetryWarehouses) { Text(stringResource(R.string.common_retry)) }
                }
            }
            OutlinedTextField(
                value = filters.productCode,
                onValueChange = { value -> onFiltersChange { it.copy(productCode = value) } },
                label = { Text(stringResource(R.string.business_product_code_filter)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = filters.manufacturerName,
                onValueChange = { value -> onFiltersChange { it.copy(manufacturerName = value) } },
                label = { Text(stringResource(R.string.business_manufacturer_filter)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = filters.purchaseOrderCode,
                onValueChange = { value -> onFiltersChange { it.copy(purchaseOrderCode = value) } },
                label = { Text(stringResource(R.string.business_purchase_order_filter)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = onReset, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.business_reset_filters))
                }
                Button(onClick = onApply, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.business_apply_filters))
                }
            }
        }
    }
}

@Composable
private fun SupplierOrderStatusDialog(
    confirmation: SupplierOrderStatusConfirmation,
    remark: String,
    submitting: Boolean,
    onRemarkChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val order = confirmation.order
    val targetText = supplierStatusText(confirmation.targetStatus)
    AlertDialog(
        onDismissRequest = { if (!submitting) onDismiss() },
        title = { Text(stringResource(R.string.business_confirm_status_transition, targetText)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    stringResource(
                        R.string.business_status_transition_summary,
                        order.code.ifBlank { "SO-${order.id}" },
                        supplierStatusText(order.status),
                        targetText,
                    ),
                )
                OutlinedTextField(
                    value = remark,
                    onValueChange = onRemarkChange,
                    label = { Text(stringResource(R.string.business_status_remark)) },
                    enabled = !submitting,
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = !submitting) {
                if (submitting) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Text(stringResource(R.string.common_confirm))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !submitting) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

@Composable
fun SupplierOrderDetailScreen(
    id: Long,
    viewModel: SupplierOrderDetailViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(id) { viewModel.load(id) }
    BusinessPage {
        if (state.loading) item { LoadingRow() }
        state.error?.let { error -> item { Notice(error, null, null) } }
        state.order?.let { order ->
            val summary = order.detailSummary()
            item {
                BusinessCard {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(order.code.ifBlank { "SO-${order.id}" }, fontWeight = FontWeight.Bold, color = FscmInkStrong)
                        StatusPill(supplierStatusText(order.status), statusColor(order.status))
                    }
                    Text(order.manufacturer?.shortName.orEmpty().ifBlank { order.manufacturer?.name ?: stringResource(R.string.business_unbound_manufacturer) }, color = FscmInkStrong)
                    Text(order.purchaseOrder?.code.orEmpty().ifBlank { stringResource(R.string.business_unbound_purchase_order) }, color = FscmInkSoft)
                    Text(stringResource(R.string.business_amount_boxes_quantity, summary.totalAmount, summary.totalBoxCount, summary.totalQty), color = FscmBrandDeep)
                    if (order.remark.isNotBlank()) Text(order.remark, color = FscmInkSoft)
                }
            }
            item {
                MetricRow(
                    listOf(
                        stringResource(R.string.business_metric_orders) to summary.productCount.toString(),
                        stringResource(R.string.business_supplier_sku_count) to summary.skuCount.toString(),
                        stringResource(R.string.business_metric_boxes) to summary.totalBoxCount.toString(),
                    ),
                )
            }
            if (order.items.isNotEmpty()) {
                item { SectionTitle(stringResource(R.string.business_related_products)) }
                items(order.items, key = { it.id }) { item -> SupplierOrderItemCard(item) }
            } else if (order.productRefs.isNotEmpty()) {
                item { SectionTitle(stringResource(R.string.business_related_products)) }
                items(order.productRefs, key = { it.id }) { product ->
                    BusinessCard { Text(product.code.ifBlank { stringResource(R.string.business_product_number, product.id) }, color = Color.Black, fontWeight = FontWeight.Bold) }
                }
            }
        }
    }
}

@Composable
private fun SupplierOrderItemCard(item: SupplierOrderItem) = BusinessCard {
    val sku = item.sku
    val product = sku.product
    Text(
        product?.name.orEmpty().ifBlank {
            product?.code.orEmpty().ifBlank {
                stringResource(R.string.business_product_number, product?.id ?: 0)
            }
        },
        color = FscmInkStrong,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    Text(
        listOf(product?.code.orEmpty(), sku.code)
            .filter(String::isNotBlank)
            .joinToString(" \u00b7 ")
            .ifBlank { stringResource(R.string.business_no_product_code) },
        color = Color.Black,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    if (sku.name.isNotBlank()) Text(sku.name, color = FscmInkSoft, maxLines = 1, overflow = TextOverflow.Ellipsis)
    val boxCount = item.displayBoxCount.takeIf { it > 0 } ?: item.boxCount
    Text(stringResource(R.string.business_supplier_item_summary, boxCount, item.qtyPerCarton, item.totalQty), color = FscmBrandDeep)
    Text(stringResource(R.string.business_supplier_item_amount, item.currency, item.unitPrice, item.calculatedAmount()), color = FscmInkSoft)
}

@Composable
fun PurchaseApprovalsScreen(
    onOpenDetail: (Long) -> Unit,
    viewModel: PurchaseApprovalsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.load(true) }
    BusinessPage {
        item { SearchBar(state.query, stringResource(R.string.business_search_approvals), viewModel::setQuery) { viewModel.load(true) } }
        state.error?.let { item { Notice(it, null, null) } }
        item {
            MetricRow(
                listOf(
                    stringResource(R.string.business_metric_total) to state.total.toString(),
                    stringResource(R.string.business_metric_pending_review) to state.approvals.count { it.status == "pending_quote" }.toString(),
                    stringResource(R.string.business_metric_amount) to "%.2f".format(state.approvals.sumOf { it.totalAmount }),
                ),
            )
        }
        item { BusinessFilters(state.filter, viewModel::setFilter) }
        if (state.loading && state.approvals.isEmpty()) item { LoadingRow() }
        if (!state.loading && state.approvals.isEmpty()) item { EmptyState(stringResource(R.string.business_no_approvals)) }
        items(state.approvals, key = { it.id }) { approval -> PurchaseApprovalCard(approval) { onOpenDetail(approval.id) } }
        if (state.hasMore) item { OutlinedButton(onClick = { viewModel.load(false) }, enabled = !state.loading, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.common_load_more)) } }
    }
}

@Composable
fun PurchaseApprovalDetailScreen(
    id: Long,
    viewModel: PurchaseApprovalDetailViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val approval = state.detail.approval
    LaunchedEffect(id) { viewModel.load(id) }
    BusinessPage(bottomPadding = 100) {
        item { Notice(state.error, state.message, viewModel::consumeNotice) }
        approval?.let { row ->
            item {
                BusinessCard {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(row.code.ifBlank { "SO-${row.id}" }, fontWeight = FontWeight.Bold, color = FscmInkStrong)
                        StatusPill(supplierStatusText(row.status), statusColor(row.status))
                    }
                    Text("${row.currency} %.2f".format(row.totalAmount), style = MaterialTheme.typography.headlineSmall, color = FscmBrandDeep, fontWeight = FontWeight.Bold)
                    Text("${row.manufacturer?.shortName.orEmpty().ifBlank { row.manufacturer?.name ?: stringResource(R.string.business_unbound_manufacturer) }} · ${row.purchaseOrder?.code.orEmpty().ifBlank { row.approvalSourceCode }}", color = FscmInkSoft)
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.business_approval_summary, state.detail.summary.skuCount, state.detail.summary.totalBoxCount, state.detail.summary.totalQty))
                    if (state.detail.summary.missingPriceCount > 0) Text(stringResource(R.string.business_missing_prices_block, state.detail.summary.missingPriceCount), color = FscmDangerInk, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        if (state.detail.items.isNotEmpty()) {
            item { SectionTitle(stringResource(R.string.business_review_details)) }
            items(state.detail.items, key = { it.id }) { item ->
                BusinessCard {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(item.productCode.ifBlank { item.skuCode.ifBlank { "ITEM-${item.id}" } }, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text("${item.currency} %.2f".format(item.totalAmount), color = FscmBrandDeep)
                    }
                    Text(item.skuName.ifBlank { item.productName.ifBlank { stringResource(R.string.business_unnamed_product) } }, color = FscmInkSoft, maxLines = 2)
                    Text(stringResource(R.string.business_item_summary, item.displayBoxCount.takeIf { it > 0 } ?: item.boxCount, item.totalQty, item.boxUnitPrice))
                    if (item.missingPrice) Text(stringResource(R.string.business_missing_price), color = FscmDangerInk, fontWeight = FontWeight.Bold)
                    if (item.remark.isNotBlank()) Text(stringResource(R.string.business_remark_value, item.remark), color = FscmInkSoft)
                }
            }
        }
        if (approval?.status == "pending_quote") {
            item { SectionTitle(stringResource(R.string.business_review_action)) }
            item {
                BusinessCard {
                    Text(stringResource(R.string.business_adjustment_type), fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ApprovalAdjustment.entries.forEach { option ->
                            FilterChip(
                                selected = state.adjustment == option,
                                onClick = { viewModel.setAdjustment(option) },
                                label = {
                                    Text(
                                        when (option) {
                                            ApprovalAdjustment.None -> stringResource(R.string.business_original_price)
                                            ApprovalAdjustment.Amount -> stringResource(R.string.business_reduction)
                                            ApprovalAdjustment.Rate -> stringResource(R.string.business_discount)
                                        },
                                    )
                                },
                            )
                        }
                    }
                    if (state.adjustment != ApprovalAdjustment.None) {
                        OutlinedTextField(
                            value = state.adjustmentValue,
                            onValueChange = viewModel::setAdjustmentValue,
                            label = { Text(stringResource(if (state.adjustment == ApprovalAdjustment.Amount) R.string.business_reduction_amount else R.string.business_discount_rate)) },
                            keyboardOptions = KeyboardOptions.Default,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    OutlinedTextField(
                        value = state.remark,
                        onValueChange = viewModel::setRemark,
                        label = { Text(stringResource(R.string.business_review_remark)) },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = viewModel::requestReject, enabled = !state.submitting, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.business_reject), color = FscmDangerInk) }
                        Button(onClick = viewModel::requestApprove, enabled = !state.submitting && state.detail.summary.missingPriceCount == 0, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.business_approve)) }
                    }
                }
            }
        }
        if (state.detail.records.isNotEmpty()) {
            item { SectionTitle(stringResource(R.string.business_action_history)) }
            items(state.detail.records, key = { it.id }) { record ->
                BusinessCard {
                    Text(stringResource(if (record.actionType == "reject") R.string.business_rejected else R.string.business_approved), fontWeight = FontWeight.SemiBold, color = if (record.actionType == "reject") FscmDangerInk else FscmSuccessInk)
                    Text("${record.operator.ifBlank { stringResource(R.string.business_system) }} · ${record.remark.ifBlank { record.rejectReason.ifBlank { stringResource(R.string.business_no_remark) } }}", color = FscmInkSoft)
                    Text(record.createdAt.businessTime(), style = MaterialTheme.typography.bodySmall, color = FscmInkSoft)
                }
            }
        }
        if (state.loading) item { LoadingRow() }
    }
    state.confirmAction?.let { action ->
        AlertDialog(
            onDismissRequest = viewModel::dismissConfirmation,
            title = { Text(stringResource(if (action == "approve") R.string.business_confirm_approve_title else R.string.business_confirm_reject_title)) },
            text = { Text(stringResource(if (action == "approve") R.string.business_confirm_approve_text else R.string.business_confirm_reject_text)) },
            confirmButton = { Button(onClick = { viewModel.confirm(id) }) { Text(stringResource(R.string.common_confirm)) } },
            dismissButton = { TextButton(onClick = viewModel::dismissConfirmation) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

@Composable
private fun BusinessPage(bottomPadding: Int = 24, content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().background(FscmPageTop),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = bottomPadding.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

@Composable
private fun BusinessCard(onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    FscmCard(Modifier.fillMaxWidth(), onClick = onClick, spacing = 8, content = content)
}

@Composable
private fun UnrecognizedBoxLabelCard() = BusinessCard {
    Text(stringResource(R.string.business_unrecognized_label), color = FscmDangerInk, fontWeight = FontWeight.Bold)
    Text(stringResource(R.string.business_reenter_label), color = FscmInkSoft, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun ReceivingQuantityConfirmCard(
    preview: ReceivingQuickScanResponse,
    quantity: String,
    submitting: Boolean,
    onQuantityChange: (String) -> Unit,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) = BusinessCard {
    val item = preview.data
    Text(stringResource(R.string.business_label_identified), color = FscmSuccessInk, fontWeight = FontWeight.Bold)
    BusinessCopyableValueRow(
        label = stringResource(R.string.receiving_label_code),
        value = item.labelCode.ifBlank { item.boxNo.ifBlank { item.rawCode } },
    )
    val skuItems = preview.parsedPayload?.items.orEmpty()
    if (skuItems.isEmpty()) {
        BusinessCopyableValueRow(label = "SKU", value = item.skuCode)
        BusinessValueRow(
            label = stringResource(R.string.device_quantity),
            value = (item.qtyPerCarton.takeIf { it > 0 } ?: item.boxQty).takeIf { it > 0 }?.toString().orEmpty(),
        )
    } else {
        skuItems.forEach { parsedItem ->
            BusinessCopyableValueRow(label = "SKU", value = parsedItem.skuCode)
            BusinessValueRow(label = stringResource(R.string.device_quantity), value = parsedItem.quantity.toString())
        }
    }
    val qrQuantity = preview.parsedPayload?.totalQuantity ?: 0
    val serverQuantity = item.qtyPerCarton.takeIf { it > 0 } ?: item.boxQty
    if (!preview.localFallback && qrQuantity > 0 && serverQuantity > 0 && qrQuantity != serverQuantity) {
        Text(stringResource(R.string.business_qr_quantity_mismatch, qrQuantity, serverQuantity), color = FscmWarningInk)
    }
    OutlinedTextField(
        value = quantity,
        onValueChange = onQuantityChange,
        label = { Text(stringResource(R.string.business_confirm_quantity)) },
        singleLine = true,
        enabled = !submitting,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onCancel, enabled = !submitting, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.common_cancel)) }
        Button(
            onClick = onConfirm,
            enabled = quantity.toIntOrNull()?.let { it > 0 } == true && !submitting,
            modifier = Modifier.weight(1f),
        ) { Text(stringResource(R.string.scan_receiving)) }
    }
}

@Composable
private fun CentralQuantityConfirmCard(
    preview: CentralReceiptScanResult,
    quantity: String,
    submitting: Boolean,
    onQuantityChange: (String) -> Unit,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) = BusinessCard {
    val item: CentralReceiptBoxLabel? = preview.item
    Text(stringResource(R.string.business_label_identified), color = FscmSuccessInk, fontWeight = FontWeight.Bold)
    BusinessCopyableValueRow(
        label = stringResource(R.string.receiving_label_code),
        value = item?.labelCode.orEmpty().ifBlank { item?.boxNo.orEmpty() },
    )
    val skuItems = preview.parsedPayload?.items.orEmpty()
    if (skuItems.isEmpty()) {
        BusinessCopyableValueRow(label = "SKU", value = item?.skuCode.orEmpty())
        BusinessValueRow(
            label = stringResource(R.string.device_quantity),
            value = item?.qtyPerCarton?.takeIf { it > 0 }?.toString().orEmpty(),
        )
    } else {
        skuItems.forEach { parsedItem ->
            BusinessCopyableValueRow(label = "SKU", value = parsedItem.skuCode)
            BusinessValueRow(label = stringResource(R.string.device_quantity), value = parsedItem.quantity.toString())
        }
    }
    val qrQuantity = preview.parsedPayload?.totalQuantity ?: 0
    val serverQuantity = item?.qtyPerCarton ?: 0
    if (!preview.localFallback && qrQuantity > 0 && serverQuantity > 0 && qrQuantity != serverQuantity) {
        Text(stringResource(R.string.business_qr_quantity_mismatch, qrQuantity, serverQuantity), color = FscmWarningInk)
    }
    OutlinedTextField(
        value = quantity,
        onValueChange = onQuantityChange,
        label = { Text(stringResource(R.string.business_confirm_quantity)) },
        singleLine = true,
        enabled = !submitting,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onCancel, enabled = !submitting, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.common_cancel)) }
        Button(
            onClick = onConfirm,
            enabled = quantity.toIntOrNull()?.let { it > 0 } == true && !submitting,
            modifier = Modifier.weight(1f),
        ) { Text(stringResource(R.string.scan_receiving)) }
    }
}

@Composable
private fun BusinessCopyableValueRow(label: String, value: String) {
    val clipboardManager = LocalClipboardManager.current
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, color = FscmInkSoft, style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(64.dp))
        Text(
            text = value.ifBlank { "-" },
            color = FscmInkStrong,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        IconButton(
            onClick = { clipboardManager.setText(AnnotatedString(value)) },
            enabled = value.isNotBlank(),
        ) {
            Icon(Icons.Rounded.ContentCopy, contentDescription = stringResource(R.string.common_copy), tint = FscmBrandMain)
        }
    }
}

@Composable
private fun BusinessValueRow(label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, color = FscmInkSoft, style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(64.dp))
        Text(value.ifBlank { "-" }, color = FscmInkStrong, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun SearchBar(value: String, placeholder: String, onValueChange: (String) -> Unit, onSearch: () -> Unit) =
    BusinessSearchField(value, placeholder, onValueChange, onSearch)

@Composable
private fun BusinessFilters(selected: BusinessFilter, onSelected: (BusinessFilter) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BusinessFilter.entries.forEach { filter ->
            FilterChip(
                selected = selected == filter,
                onClick = { onSelected(filter) },
                label = {
                    Text(
                        when (filter) {
                            BusinessFilter.Pending -> stringResource(R.string.status_pending)
                            BusinessFilter.Completed -> stringResource(R.string.status_completed)
                            BusinessFilter.All -> stringResource(R.string.common_all)
                        },
                    )
                },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun MetricRow(metrics: List<Pair<String, String>>) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        metrics.forEach { (label, value) ->
            Card(modifier = Modifier.weight(1f), shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(Color.White), border = androidx.compose.foundation.BorderStroke(1.dp, FscmStrokeSoft)) {
                Column(Modifier.padding(vertical = 10.dp, horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(value, fontWeight = FontWeight.Bold, color = FscmBrandDeep, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(label, style = MaterialTheme.typography.labelSmall, color = FscmInkSoft, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun SupplierOrderCard(order: SupplierOrder, onClick: () -> Unit) = BusinessCard(onClick) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(order.code, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        StatusPill(supplierStatusText(order.status), statusColor(order.status))
    }
    Text(order.manufacturer?.shortName.orEmpty().ifBlank { order.manufacturer?.name ?: stringResource(R.string.business_unbound_manufacturer) }, color = FscmInkStrong)
    Text(order.purchaseOrder?.code.orEmpty().ifBlank { stringResource(R.string.business_unbound_purchase_order) }, color = FscmInkSoft)
    Text(order.productRefs.take(3).joinToString(" \u00b7 ") { it.code }.ifBlank { stringResource(R.string.business_no_product_code) }, color = Color.Black, fontWeight = FontWeight.Bold, maxLines = 2)
    Text(stringResource(R.string.business_order_amount_volume, order.totalAmount, order.totalBoxCount, order.totalVolume), color = FscmBrandDeep)
}

@Composable
private fun SupplierOrderCard(
    order: SupplierOrder,
    submitting: Boolean,
    onClick: () -> Unit,
    onStatus: (String) -> Unit,
) = BusinessCard(onClick) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(
            order.code.ifBlank { "SO-${order.id}" },
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        StatusPill(supplierStatusText(order.status), statusColor(order.status))
    }
    Text(order.manufacturer?.shortName.orEmpty().ifBlank { order.manufacturer?.name ?: stringResource(R.string.business_unbound_manufacturer) }, color = FscmInkStrong)
    Text(order.purchaseOrder?.code.orEmpty().ifBlank { stringResource(R.string.business_unbound_purchase_order) }, color = FscmInkSoft)
    Text(order.productRefs.take(3).joinToString(" \u00b7 ") { it.code }.ifBlank { stringResource(R.string.business_no_product_code) }, color = Color.Black, fontWeight = FontWeight.Bold, maxLines = 2)
    Text(stringResource(R.string.business_order_amount_volume, order.totalAmount, order.totalBoxCount, order.totalVolume), color = FscmBrandDeep)
    val targets = allowedSupplierOrderStatuses(order.status)
    if (order.status == "pending_quote") {
        Text(
            stringResource(R.string.business_supplier_review_required),
            color = FscmWarningInk,
            style = MaterialTheme.typography.bodySmall,
        )
    } else if (targets.isNotEmpty()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            targets.forEach { target ->
                OutlinedButton(
                    onClick = { onStatus(target) },
                    enabled = !submitting,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(supplierStatusText(target), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (submitting) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        }
    }
}

@Composable
private fun PurchaseApprovalCard(approval: PurchaseApproval, onClick: () -> Unit) = BusinessCard(onClick) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(approval.code.ifBlank { "SO-${approval.id}" }, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        StatusPill(supplierStatusText(approval.status), statusColor(approval.status))
    }
    Text(approval.manufacturer?.shortName.orEmpty().ifBlank { approval.manufacturer?.name ?: stringResource(R.string.business_unbound_manufacturer) }, color = FscmInkStrong)
    Text(stringResource(R.string.business_approval_card_summary, approval.currency, approval.totalAmount, approval.skuCount, approval.totalBoxCount), color = FscmBrandDeep)
    if (approval.missingPriceCount > 0) Text(stringResource(R.string.business_missing_price_count, approval.missingPriceCount), color = FscmDangerInk, fontWeight = FontWeight.SemiBold)
    if (approval.warningText.isNotBlank()) Text(approval.warningText, color = FscmWarningInk, maxLines = 2)
}

@Composable
private fun receivingResultMessage(result: ReceivingQuickScanResponse): String =
    if (result.localFallback) {
        stringResource(if (result.duplicate) R.string.business_offline_duplicate else R.string.business_offline_saved)
    } else {
        result.message.ifBlank { businessStatusText(result.data.status) }
    }

@Composable
private fun StatusPill(text: String, color: Color) {
    StatusChip(text, color)
}

@Composable
private fun Notice(error: UiText?, message: UiText?, onDismiss: (() -> Unit)?) {
    val text = (error ?: message)?.resolve() ?: return
    val color = if (error != null) FscmDangerInk else FscmSuccessInk
    Row(Modifier.fillMaxWidth().background(color.copy(alpha = 0.08f), RoundedCornerShape(8.dp)).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, color = color, modifier = Modifier.weight(1f))
        if (onDismiss != null) IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) { Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.business_close_notice), tint = color) }
    }
}

@Composable private fun SectionTitle(text: String) = Text(text, fontWeight = FontWeight.Bold, color = FscmInkStrong, modifier = Modifier.padding(top = 4.dp))

@Composable private fun LoadingRow() = Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }

@Composable private fun EmptyState(text: String) = BusinessEmpty(text)

@Composable
internal fun businessStatusText(status: String): String = businessStatusTextRes(status)
    ?.let { stringResource(it) }
    ?: status.ifBlank { stringResource(R.string.status_pending) }

@StringRes
internal fun businessStatusTextRes(status: String): Int? = when (status.lowercase()) {
    "draft" -> R.string.status_draft
    "pending", "tally" -> R.string.business_metric_pending
    "partial" -> R.string.business_status_partial
    "scanning" -> R.string.business_status_scanning
    "normal" -> R.string.business_status_receivable
    "received", "received_local" -> R.string.status_received
    "completed" -> R.string.status_completed
    "cancelled" -> R.string.status_cancelled
    "duplicate", "duplicate_received", "duplicate_local" -> R.string.status_duplicate
    "wrong_order" -> R.string.business_status_wrong_order
    "unknown" -> R.string.common_unknown
    "damaged" -> R.string.status_damaged
    "voided" -> R.string.status_voided
    "uploading", "retryable", "pending_validation", "pending_sync", "complete_pending_sync" -> R.string.business_save_pending_sync
    else -> null
}

@Composable
internal fun supplierStatusText(status: String): String = supplierStatusTextRes(status)
    ?.let { stringResource(it) }
    ?: status.ifBlank { stringResource(R.string.status_pending) }

@StringRes
internal fun supplierStatusTextRes(status: String): Int? = when (status.lowercase()) {
    "draft" -> R.string.status_draft
    "pending_quote" -> R.string.business_status_pending_review
    "pending_price_approval" -> R.string.business_status_historical_price_review
    "ready_to_order" -> R.string.business_status_ready_to_order
    "producing" -> R.string.business_status_producing
    "shipped" -> R.string.business_status_shipped
    "same_day_delivery" -> R.string.business_status_same_day_delivery
    "arrived_central_warehouse" -> R.string.business_status_arrived_central
    "completed" -> R.string.status_completed
    "archived" -> R.string.status_archived
    else -> null
}

internal fun statusColor(status: String): Color = when (status.lowercase()) {
    "completed", "received", "received_local", "normal", "ready_to_order", "arrived_central_warehouse", "archived" -> FscmSuccessInk
    "damaged", "wrong_order", "unknown", "rejected", "exception", "cancelled", "voided" -> FscmDangerInk
    "partial", "pending", "uploading", "retryable", "pending_validation", "pending_sync", "pending_quote", "pending_price_approval" -> FscmWarningInk
    else -> FscmBrandMain
}

private fun String.businessTime(): String = takeIf { it.isNotBlank() }?.take(16)?.replace('T', ' ') ?: "-"

internal fun formatCentralSnapshotTime(value: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(value))
