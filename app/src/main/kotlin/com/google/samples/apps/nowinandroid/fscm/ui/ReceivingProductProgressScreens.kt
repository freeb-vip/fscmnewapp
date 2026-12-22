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

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil.annotation.ExperimentalCoilApi
import coil.imageLoader
import coil.request.ImageRequest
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
import com.google.samples.apps.nowinandroid.fscm.data.ReceivingProductBoxDetail
import com.google.samples.apps.nowinandroid.fscm.data.ReceivingProductBusiness
import com.google.samples.apps.nowinandroid.fscm.data.ReceivingProductDocumentHeader
import com.google.samples.apps.nowinandroid.fscm.data.ReceivingProductProgress
import com.google.samples.apps.nowinandroid.fscm.data.ReceivingProductProgressRepository
import com.google.samples.apps.nowinandroid.fscm.data.ReceivingProductWorkStatus
import com.google.samples.apps.nowinandroid.fscm.data.resolveReceivingImage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

enum class ReceivingProductFilter {
    All,
    Pending,
    Exception,
    Completed,
}

data class ReceivingProductProgressUiState(
    val business: ReceivingProductBusiness = ReceivingProductBusiness.Warehouse,
    val documentId: Long = 0,
    val header: ReceivingProductDocumentHeader = ReceivingProductDocumentHeader(),
    val items: List<ReceivingProductProgress> = emptyList(),
    val query: String = "",
    val filter: ReceivingProductFilter = ReceivingProductFilter.All,
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val cacheComplete: Boolean = false,
    val cacheUpdatedAt: Long = 0,
    val error: String = "",
    val selectedProduct: ReceivingProductProgress? = null,
    val boxDetails: List<ReceivingProductBoxDetail> = emptyList(),
    val boxDetailsLoading: Boolean = false,
    val inboundBoxes: List<ReceivingProductBoxDetail> = emptyList(),
    val imageRetry: Int = 0,
    val refreshFailed: Boolean = false,
    val refreshError: UiText? = null,
) {
    val visibleItems: List<ReceivingProductProgress>
        get() = filterReceivingProducts(items, query, filter)
}

@HiltViewModel
class ReceivingProductProgressViewModel @Inject constructor(
    private val repository: ReceivingProductProgressRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(ReceivingProductProgressUiState())
    val state = _state.asStateFlow()
    private var observeJob: Job? = null

    fun load(business: ReceivingProductBusiness, documentId: Long, initialFilter: ReceivingProductFilter = if (business == ReceivingProductBusiness.Inbound) ReceivingProductFilter.All else ReceivingProductFilter.Pending) {
        if (_state.value.documentId == documentId && _state.value.business == business && observeJob != null) return
        observeJob?.cancel()
        _state.value = ReceivingProductProgressUiState(business = business, documentId = documentId, loading = true, filter = initialFilter)
        observeJob = viewModelScope.launch {
            launch {
                runCatching { repository.documentHeader(business, documentId) }
                    .onSuccess { header ->
                        _state.update {
                            it.copy(
                                header = if (business == ReceivingProductBusiness.Inbound) it.header.copy(code = header.code, warehouse = header.warehouse, status = header.status) else header,
                                filter = if (business != ReceivingProductBusiness.Inbound && header.status in setOf("completed", "cancelled", "complete")) ReceivingProductFilter.All else it.filter,

                            )
                        }
                    }
                    .onFailure { error ->
                        if (error is CancellationException) throw error
                        _state.update { it.copy(error = error.message.orEmpty()) }
                    }
            }
            launch {
                repository.observe(business, documentId).collect { snapshot ->
                    _state.update {
                        it.copy(
                            items = snapshot.items,
                            inboundBoxes = if (business == ReceivingProductBusiness.Inbound) snapshot.inboundBoxes else it.inboundBoxes,
                            selectedProduct = it.selectedProduct?.let { selected -> snapshot.items.find { row -> row.productKey == selected.productKey } },
                            header = if (business == ReceivingProductBusiness.Inbound) {
                                it.header.copy(
                                    totalBoxCount = snapshot.items.sumOf { row -> row.totalBoxCount },
                                    completedBoxCount = snapshot.items.sumOf { row -> row.completedBoxCount },
                                    pendingBoxCount = snapshot.items.sumOf { row -> row.pendingBoxCount },
                                    exceptionBoxCount = snapshot.items.sumOf { row -> row.exceptionBoxCount },
                                    localPendingCount = snapshot.items.sumOf { row -> row.pendingSyncBoxCount },
                                    draftBoxCount = snapshot.items.sumOf { row -> row.draftBoxCount },
                                )
                            } else {
                                it.header
                            },
                            cacheComplete = snapshot.complete,
                            cacheUpdatedAt = snapshot.updatedAt,
                            loading = false,
                        )
                    }
                }
            }
            refresh(onlyIfStale = business == ReceivingProductBusiness.Inbound)
        }
    }

    internal suspend fun signImage(key: String, scope: Pair<Long, Long>): String? = repository.signProductImage(key, scope)

    fun refresh(onlyIfStale: Boolean = false) {
        val current = _state.value
        if (current.refreshing) return
        _state.update { it.copy(refreshing = true, refreshFailed = false, refreshError = null, error = "") }
        viewModelScope.launch {
            val actor = repository.currentScopeKey()
            if (current.business == ReceivingProductBusiness.Inbound) {
                // Fetch display metadata independently. A slow image endpoint must not hold the refresh spinner.
                launch(Dispatchers.IO) {
                    try {
                        repository.refreshInboundImages(current.documentId, actor, onlyIfStale)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // Keep the previous product cache and retry on the next refresh.
                    }
                }
            }
            val result = runCatching { repository.refresh(current.business, current.documentId, onlyIfStale) }
            if (result.exceptionOrNull() is kotlinx.coroutines.CancellationException) throw result.exceptionOrNull()!!
            if (repository.currentScopeKey() != actor) return@launch
            val header = runCatching { repository.documentHeader(current.business, current.documentId) }.getOrNull()
            if (repository.currentScopeKey() != actor) return@launch
            _state.update {
                if (it.documentId != current.documentId || it.business != current.business) {
                    it
                } else {
                    it.copy(
                        refreshing = false,
                        imageRetry = if (onlyIfStale) it.imageRetry else it.imageRetry + 1,
                        loading = false,
                        refreshFailed = !result.getOrDefault(false),
                        refreshError = result.exceptionOrNull()?.inboundUiText(),
                        header = if (current.business == ReceivingProductBusiness.Inbound) {
                            it.header.copy(code = header?.code ?: it.header.code, warehouse = header?.warehouse ?: it.header.warehouse, status = header?.status ?: it.header.status)
                        } else {
                            header ?: it.header
                        },
                    )
                }
            }
        }
    }

    fun setQuery(value: String) = _state.update { it.copy(query = value) }

    fun setFilter(value: ReceivingProductFilter) = _state.update { it.copy(filter = value) }

    fun openProduct(product: ReceivingProductProgress) {
        if (product.business == ReceivingProductBusiness.Inbound) {
            _state.update { it.copy(selectedProduct = product, boxDetailsLoading = false) }
            return
        }
        _state.update { it.copy(selectedProduct = product, boxDetails = emptyList(), boxDetailsLoading = true) }
        viewModelScope.launch {
            runCatching { repository.boxDetails(product) }
                .onSuccess { rows -> _state.update { if (it.selectedProduct?.productKey == product.productKey && it.documentId == product.documentId && it.business == product.business) it.copy(boxDetails = rows, boxDetailsLoading = false) else it } }
                .onFailure { error -> _state.update { it.copy(boxDetailsLoading = false, error = error.message.orEmpty()) } }
        }
    }

    fun closeProduct() = _state.update { it.copy(selectedProduct = null, boxDetails = emptyList()) }
}

internal fun filterReceivingProducts(
    items: List<ReceivingProductProgress>,
    query: String,
    filter: ReceivingProductFilter,
): List<ReceivingProductProgress> {
    val normalized = query.trim().lowercase()
    return items.asSequence()
        .filter { item ->
            normalized.isBlank() || item.productCode.lowercase().contains(normalized) || item.productName.lowercase().contains(normalized)
        }
        .filter { item ->
            when (filter) {
                ReceivingProductFilter.All -> true
                ReceivingProductFilter.Pending -> item.pendingBoxCount > 0 && item.workStatus == ReceivingProductWorkStatus.Pending.value
                ReceivingProductFilter.Exception -> item.exceptionBoxCount > 0 || item.workStatus == ReceivingProductWorkStatus.ClosedWithException.value
                ReceivingProductFilter.Completed -> if (item.business == ReceivingProductBusiness.Inbound) {
                    item.totalBoxCount > 0 && item.pendingBoxCount == 0 && item.exceptionBoxCount == 0
                } else {
                    item.workStatus in setOf(
                        ReceivingProductWorkStatus.Completed.value,
                        ReceivingProductWorkStatus.ClosedWithException.value,
                    )
                }
            }
        }
        .sortedWith(
            compareByDescending<ReceivingProductProgress> { it.pendingBoxCount }
                .thenByDescending { it.exceptionBoxCount > 0 }
                .thenByDescending { it.lastOperatedAt }
                .thenBy { it.productCode },
        )
        .toList()
}

@Composable
fun ReceivingProductProgressScreen(
    business: ReceivingProductBusiness,
    documentId: Long,
    viewModel: ReceivingProductProgressViewModel = hiltViewModel(),
    onReturnToScan: (() -> Unit)? = null,
    initialFilter: ReceivingProductFilter = if (business == ReceivingProductBusiness.Inbound) ReceivingProductFilter.All else ReceivingProductFilter.Pending,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(business, documentId, initialFilter) { viewModel.load(business, documentId, initialFilter) }
    // A shared ViewModel can still hold the previous order until the load effect runs.
    if (state.documentId != documentId || state.business != business) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        PullToRefreshBox(modifier = Modifier.weight(1f), isRefreshing = state.refreshing, onRefresh = { viewModel.refresh() }) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().background(FscmPageTop),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item { ReceivingProductDocumentSummary(state) }
                if (state.refreshFailed || state.error.isNotBlank()) {
                    item {
                        Text(state.error.ifBlank { stringResource(R.string.collection_refresh_failed) }, color = FscmDangerInk)
                        state.refreshError?.let { Text(it.resolve(), color = FscmDangerInk) }
                    }
                }
                item {
                    OutlinedTextField(
                        value = state.query,
                        onValueChange = viewModel::setQuery,
                        keyboardOptions = KeyboardOptions(showKeyboardOnFocus = !usesPdaInput()),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                        label = { Text(stringResource(R.string.receiving_product_search)) },
                    )
                }
                item {
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ReceivingProductFilter.entries.forEach { filter ->
                            FilterChip(
                                selected = state.filter == filter,
                                onClick = { viewModel.setFilter(filter) },
                                label = {
                                    Text(
                                        stringResource(
                                            when (filter) {
                                                ReceivingProductFilter.All -> R.string.receiving_product_filter_all
                                                ReceivingProductFilter.Pending -> if (business == ReceivingProductBusiness.Inbound) R.string.collection_uncollected else R.string.receiving_product_filter_pending
                                                ReceivingProductFilter.Exception -> R.string.receiving_product_filter_exception
                                                ReceivingProductFilter.Completed -> R.string.receiving_product_filter_completed
                                            },
                                        ),
                                        maxLines = 1,
                                    )
                                },
                            )
                        }
                    }
                }
                if (!state.cacheComplete) {
                    item {
                        Text(
                            stringResource(
                                if (state.items.isEmpty()) R.string.receiving_product_cache_preparing else R.string.receiving_product_cache_partial,
                            ),
                            color = FscmWarningInk,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                } else if (business != ReceivingProductBusiness.Inbound && state.cacheUpdatedAt > 0) {
                    item {
                        Text(
                            stringResource(R.string.receiving_product_cache_time, formatReceivingProductTime(state.cacheUpdatedAt)),
                            color = FscmInkSoft,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                if (state.loading && state.items.isEmpty()) {
                    item {
                        Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = FscmBrandMain)
                        }
                    }
                } else if (state.visibleItems.isEmpty()) {
                    item {
                        Text(
                            stringResource(
                                when {
                                    state.query.isNotBlank() -> R.string.collection_search_empty
                                    state.items.isNotEmpty() -> R.string.collection_filter_empty
                                    else -> R.string.collection_document_empty
                                },
                            ),
                            color = FscmInkSoft,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                        )
                    }
                } else {
                    items(state.visibleItems, key = { it.productKey }) { product ->
                        ReceivingProductProgressRow(
                            product = product,
                            signImage = viewModel::signImage,
                            imageRetry = state.imageRetry,
                            completedLabel = stringResource(
                                if (business == ReceivingProductBusiness.Inbound) {
                                    R.string.collection_collected
                                } else {
                                    R.string.receiving_product_received
                                },
                            ),
                            onClick = { viewModel.openProduct(product) },
                        )
                    }
                }
            }
        }

        if (onReturnToScan != null) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                ReturnToScanButton(onClick = onReturnToScan)
            }
        }
    }

    state.selectedProduct?.let { product ->
        ReceivingProductBoxesSheet(
            product = product,
            rows = if (business == ReceivingProductBusiness.Inbound) state.inboundBoxes.filter { it.id.removePrefix("inbound-").toLongOrNull() in product.boxPlanIds } else state.boxDetails,
            loading = state.boxDetailsLoading,
            onDismiss = viewModel::closeProduct,
            onReturnToScan = onReturnToScan?.let { back ->
                {
                    viewModel.closeProduct()
                    back()
                }
            },
        )
    }
}

@Composable
private fun ReceivingProductDocumentSummary(state: ReceivingProductProgressUiState) {
    if (state.business == ReceivingProductBusiness.Inbound) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(state.header.code.ifBlank { "#${state.documentId}" }, color = FscmBrandDeep, fontWeight = FontWeight.Bold)
            if (state.header.totalBoxCount > 0) {
                Text(
                    stringResource(R.string.collection_document_progress, state.header.completedBoxCount, state.header.totalBoxCount),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
            if (state.header.localPendingCount > 0) {
                Text(stringResource(R.string.receiving_product_local_pending_count, state.header.localPendingCount), color = FscmWarningInk)
            }
        }
        return
    }
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(Color.White),
        border = BorderStroke(1.dp, FscmStrokeSoft),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(state.header.code.ifBlank { "#${state.documentId}" }, color = FscmInkStrong, fontWeight = FontWeight.Bold)
                    if (state.header.warehouse.isNotBlank()) {
                        Text(state.header.warehouse, color = FscmInkSoft, style = MaterialTheme.typography.bodySmall)
                    }
                }
                ReceivingProductStatusPill(state.header.status)
            }
            Text(
                stringResource(
                    R.string.receiving_product_document_receiving_progress,
                    state.header.completedBoxCount,
                    state.header.totalBoxCount,
                ),
                color = FscmBrandDeep,
                fontWeight = FontWeight.Bold,
            )
            LinearProgressIndicator(
                progress = {
                    if (state.header.totalBoxCount <= 0) 0f else state.header.completedBoxCount.toFloat().div(state.header.totalBoxCount).coerceIn(0f, 1f)
                },
                modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(4.dp)),
                color = FscmBrandMain,
                trackColor = FscmBrandSoft,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stringResource(R.string.receiving_product_pending_count, state.header.pendingBoxCount), color = FscmWarningInk, style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.receiving_product_exception_count, state.header.exceptionBoxCount), color = FscmDangerInk, style = MaterialTheme.typography.bodySmall)
            }
            if (state.header.draftBoxCount > 0) Text(stringResource(R.string.collection_draft_count, state.header.draftBoxCount), color = FscmWarningInk)
            if (state.header.localPendingCount > 0) {
                Text(
                    stringResource(R.string.receiving_product_local_pending_count, state.header.localPendingCount),
                    color = FscmWarningInk,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@OptIn(ExperimentalCoilApi::class)
@Composable
private fun ReceivingProductThumbnail(product: ReceivingProductProgress, signImage: suspend (String, Pair<Long, Long>) -> String?) {
    val context = LocalContext.current
    val source = product.productImage.trim()
    val scope = product.imageScope
    val model by produceState<ImageRequest?>(null, source, scope) {
        if (source.isBlank()) return@produceState
        val key = scope?.let { "receiving-product:${it.first}:${it.second}:$source" }
        try {
            // Keep the snapshot open while Coil decodes the file. Cached pictures need no new signed URL.
            if (key != null && source.startsWith("products/")) {
                withContext(Dispatchers.IO) {
                    context.imageLoader.diskCache?.openSnapshot(key)?.use { cached ->
                        value = ImageRequest.Builder(context).data(cached.data.toFile()).memoryCacheKey(key).build()
                        awaitCancellation()
                    }
                }
            }
            val url = resolveReceivingImage(source) { path -> scope?.let { signImage(path, it) } } ?: return@produceState
            value = ImageRequest.Builder(context).data(url).memoryCacheKey(key).diskCacheKey(key).build()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The shared thumbnail keeps its placeholder when offline or signing fails.
        }
    }
    OrderProductThumbnail(model, product.productName)
}

@Composable
internal fun ReceivingProductProgressRow(
    signImage: suspend (String, Pair<Long, Long>) -> String?,
    imageRetry: Int,
    product: ReceivingProductProgress,
    completedLabel: String,
    onClick: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(Color.White),
        border = BorderStroke(1.dp, FscmStrokeSoft),
    ) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            key(product.imageScope, product.productImage, imageRetry) {
                ReceivingProductThumbnail(product, signImage)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        product.productCode.ifBlank { stringResource(if (product.business == ReceivingProductBusiness.Inbound) R.string.collection_unknown_product else R.string.receiving_product_unknown_code) },
                        color = FscmBrandDeep,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    ReceivingProductStatusPill(product.workStatus)
                }
                Text(product.productName, color = FscmInkStrong, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (product.business == ReceivingProductBusiness.Inbound) {
                    Text(stringResource(R.string.collection_plan, product.totalBoxCount), color = FscmInkStrong)
                    if (product.draftBoxCount > 0) Text(stringResource(R.string.collection_draft_count, product.draftBoxCount), color = FscmWarningInk)
                    if (product.pendingSyncBoxCount > 0) Text(stringResource(R.string.collection_sync_count, product.pendingSyncBoxCount), color = FscmBrandMain)
                }
                Text(stringResource(R.string.receiving_product_sku_count, product.skuCount), color = FscmInkSoft, style = MaterialTheme.typography.labelSmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.receiving_product_progress_value, completedLabel, product.completedBoxCount, product.totalBoxCount),
                        color = FscmSuccessInk,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    Text(stringResource(R.string.receiving_product_pending_count, product.pendingBoxCount), color = FscmWarningInk, style = MaterialTheme.typography.labelSmall)
                }
                LinearProgressIndicator(
                    progress = {
                        if (product.totalBoxCount <= 0) 0f else product.completedBoxCount.toFloat().div(product.totalBoxCount).coerceIn(0f, 1f)
                    },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                    color = FscmBrandMain,
                    trackColor = FscmBrandSoft,
                )
                if (product.exceptionBoxCount > 0) {
                    Text(stringResource(R.string.receiving_product_exception_count, product.exceptionBoxCount), color = FscmDangerInk, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReceivingProductBoxesSheet(
    product: ReceivingProductProgress,
    rows: List<ReceivingProductBoxDetail>,
    loading: Boolean,
    onDismiss: () -> Unit,
    onReturnToScan: (() -> Unit)?,
) {
    var boxFilter by rememberSaveable(product.productKey) { mutableStateOf(0) }
    val inbound = product.business == ReceivingProductBusiness.Inbound
    val visibleRows = if (!inbound) {
        rows
    } else {
        rows.filter {
            when (boxFilter) {
                0 -> it.eligible && !it.collected
                1 -> true
                else -> it.collected
            }
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Color.White) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Text(product.productCode.ifBlank { stringResource(R.string.collection_unknown_product) }, color = FscmBrandDeep, fontWeight = FontWeight.Bold)
            Text(product.productName, color = FscmInkStrong, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                stringResource(R.string.receiving_product_box_progress, product.completedBoxCount, product.totalBoxCount),
                color = FscmInkSoft,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (inbound) {
            FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(R.string.collection_uncollected, R.string.receiving_product_filter_all, R.string.collection_collected).forEachIndexed { index, label ->
                    FilterChip(selected = boxFilter == index, onClick = { boxFilter = index }, label = { Text(stringResource(label)) })
                }
            }
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 560.dp),
            contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
        ) {
            if (loading) {
                item {
                    Box(Modifier.fillMaxWidth().height(100.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = FscmBrandMain)
                    }
                }
            } else if (visibleRows.isEmpty()) {
                item { Text(stringResource(if (inbound && boxFilter == 0 && product.totalBoxCount > 0 && product.pendingBoxCount == 0) R.string.collection_all_collected else R.string.receiving_product_no_boxes), color = FscmInkSoft, modifier = Modifier.padding(16.dp)) }
            } else {
                items(visibleRows, key = { it.id }) { row -> ReceivingProductBoxRow(row) }
            }
        }
        if (onReturnToScan != null) {
            Box(Modifier.fillMaxWidth().padding(12.dp)) { ReturnToScanButton(onClick = onReturnToScan) }
        }
    }
}

@Composable
private fun ReceivingProductBoxRow(row: ReceivingProductBoxDetail) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(row.labelCode, color = FscmBrandDeep, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            ReceivingProductStatusPill(if (row.localPending) "local_pending" else row.status)
        }
        if (row.boxNo.isNotBlank() && row.boxNo != row.labelCode) Text(row.boxNo, color = FscmInkSoft)
        Text(if (row.id.startsWith("inbound-")) row.skuName.ifBlank { stringResource(R.string.collection_sku_name_pending, row.skuCode) } else row.skuCode, color = FscmInkStrong, style = MaterialTheme.typography.bodySmall)
        if (row.isMixed) Text(stringResource(R.string.collection_mixed), color = FscmWarningInk, style = MaterialTheme.typography.labelSmall)
        if (row.exceptionReason.isNotBlank()) Text(row.exceptionReason, color = FscmDangerInk, style = MaterialTheme.typography.bodySmall)
        if (row.locationCode.isNotBlank()) ReceivingProductBoxMeta(stringResource(R.string.receiving_product_location), row.locationCode)
        if (row.operator.isNotBlank()) ReceivingProductBoxMeta(stringResource(R.string.receiving_product_operator), row.operator)
        if (row.operatedAt > 0) ReceivingProductBoxMeta(stringResource(R.string.receiving_product_time), formatReceivingProductTime(row.operatedAt))
    }
    HorizontalDivider(color = FscmStrokeSoft)
}

@Composable
private fun ReceivingProductBoxMeta(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, color = FscmInkSoft, style = MaterialTheme.typography.labelSmall)
        Spacer(Modifier.size(8.dp))
        Text(value, color = FscmInkStrong, style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ReceivingProductStatusPill(status: String) {
    val (text, color) = when (status) {
        "draft" -> stringResource(R.string.collection_draft) to FscmWarningInk
        "completed", "complete" -> stringResource(R.string.receiving_product_status_completed) to FscmSuccessInk
        "closed_with_exception", "cancelled" -> stringResource(R.string.receiving_product_status_closed_exception) to FscmWarningInk
        "local_pending", "pending_sync", "syncing" -> stringResource(R.string.receiving_product_status_local_pending) to FscmBrandMain
        "exception", "rejected", "failed" -> stringResource(R.string.receiving_product_status_exception) to FscmDangerInk
        else -> stringResource(R.string.receiving_product_status_pending) to FscmWarningInk
    }
    Surface(color = color.copy(alpha = 0.12f), shape = RoundedCornerShape(4.dp)) {
        Text(text, color = color, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp), maxLines = 1)
    }
}

private fun formatReceivingProductTime(value: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(value))
