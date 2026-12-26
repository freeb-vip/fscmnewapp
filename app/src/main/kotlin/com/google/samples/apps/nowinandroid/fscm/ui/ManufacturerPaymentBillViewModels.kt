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

import android.net.Uri
import android.os.SystemClock
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.mutableStateMapOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.samples.apps.nowinandroid.R
import com.google.samples.apps.nowinandroid.fscm.data.CreateManufacturerBillPaymentRequest
import com.google.samples.apps.nowinandroid.fscm.data.FscmApiException
import com.google.samples.apps.nowinandroid.fscm.data.ManufacturerBillBucket
import com.google.samples.apps.nowinandroid.fscm.data.ManufacturerBillDetail
import com.google.samples.apps.nowinandroid.fscm.data.ManufacturerBillGroup
import com.google.samples.apps.nowinandroid.fscm.data.ManufacturerBillQuery
import com.google.samples.apps.nowinandroid.fscm.data.ManufacturerFilteredSummary
import com.google.samples.apps.nowinandroid.fscm.data.ManufacturerPaymentBillRepository
import com.google.samples.apps.nowinandroid.fscm.data.PaymentAttachment
import com.google.samples.apps.nowinandroid.fscm.data.PaymentConfigOption
import com.google.samples.apps.nowinandroid.fscm.data.ReviewManufacturerBillRequest
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

data class ManufacturerPaymentBillsUiState(
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val bucket: ManufacturerBillBucket = ManufacturerBillBucket.PendingPayment,
    val query: String = "",
    val startDate: String = "",
    val endDate: String = "",
    val showFilters: Boolean = false,
    val groups: List<ManufacturerBillGroup> = emptyList(),
    val filteredSummary: ManufacturerFilteredSummary? = null,
    val appliedQuery: String = "",
    val retryMore: Boolean = false,
    val page: Int = 0,
    val total: Int = 0,
    val hasMore: Boolean = false,
    val error: UiText? = null,
)

@HiltViewModel
class ManufacturerPaymentBillsViewModel @Inject constructor(
    private val repository: ManufacturerPaymentBillRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(ManufacturerPaymentBillsUiState())
    val state = _state.asStateFlow()

    val listState = LazyListState()
    val expanded = mutableStateMapOf<Long, Boolean>()

    private var lastLoaded = 0L
    private var invalidated = false

    fun invalidate() {
        invalidated = true
    }

    fun resume() {
        if (invalidated || state.value.page == 0 || SystemClock.elapsedRealtime() - lastLoaded >= 60_000) {
            load(restorePages = true)
        }
    }

    fun search() {
        if (state.value.loading || state.value.loadingMore) return
        expanded.clear()
        listState.requestScrollToItem(0)
        _state.update { it.copy(groups = emptyList(), appliedQuery = it.query.trim(), filteredSummary = null, page = 0, hasMore = false) }
        load()
    }

    fun load(reset: Boolean = true, restorePages: Boolean = false) {
        val current = _state.value
        if (current.loading || current.loadingMore) return
        val nextPage = if (reset) 1 else current.page + 1
        _state.update { it.copy(loading = reset, loadingMore = !reset, error = null) }
        viewModelScope.launch {
            val snapshot = _state.value
            runCatching {
                val lastPage = if (restorePages) snapshot.page.coerceAtLeast(1) else nextPage
                val pages = (nextPage..lastPage).map { pageNumber ->
                    repository.groups(
                        ManufacturerBillQuery(
                            bucket = snapshot.bucket,
                            keyword = snapshot.appliedQuery,
                            startDate = snapshot.startDate,
                            endDate = snapshot.endDate,
                            page = pageNumber,
                        ),
                    )
                }
                pages.last().copy(items = pages.flatMap { it.items }.distinctBy { it.supplierOrder.id })
            }.onSuccess { page ->
                lastLoaded = SystemClock.elapsedRealtime()
                invalidated = false
                _state.update { state ->
                    val groups = if (reset) page.items else (state.groups + page.items).distinctBy { it.supplierOrder.id }
                    state.copy(
                        loading = false,
                        loadingMore = false,
                        groups = groups,
                        filteredSummary = page.filteredSummary,
                        page = page.page,
                        total = page.total,
                        hasMore = groups.size < page.total,
                    )
                }
            }.onFailure { error ->
                _state.update {
                    it.copy(
                        loading = false,
                        loadingMore = false,
                        retryMore = !reset,
                        error = error.paymentBillMessage(R.string.manufacturer_bills_load_failed),
                    )
                }
            }
        }
    }

    fun setBucket(bucket: ManufacturerBillBucket) {
        if (bucket == state.value.bucket || state.value.loading || state.value.loadingMore) return
        _state.update { it.copy(bucket = bucket) }
        search()
    }

    fun setQuery(value: String) = _state.update { it.copy(query = value) }

    fun openFilters() = _state.update { it.copy(showFilters = true) }

    fun closeFilters() = _state.update { it.copy(showFilters = false) }

    fun applyFilters(startDate: String, endDate: String) {
        _state.update {
            it.copy(
                startDate = startDate.trim(),
                endDate = endDate.trim(),
                showFilters = false,
            )
        }
        search()
    }

    fun consumeError() = _state.update { it.copy(error = null) }
}

internal const val CREDIT_PAYMENT_METHOD = "诚意赊"
internal const val CREDIT_PAYMENT_INFO_TYPE = "chengyishe"

enum class ManufacturerBillAction {
    Approve,
    Reject,
    Pay,
}

data class ManufacturerPaymentBillDetailUiState(
    val loading: Boolean = false,
    val submitting: Boolean = false,
    val uploading: Boolean = false,
    val failedAttachment: Uri? = null,
    val detail: ManufacturerBillDetail? = null,
    val payments: List<com.google.samples.apps.nowinandroid.fscm.data.ManufacturerBillPayment> = emptyList(),
    val action: ManufacturerBillAction? = null,
    val paymentInfoId: Long? = null,
    val partialPayment: Boolean = false,
    val amount: String = "",
    val paymentMethod: String = "",
    val paymentSource: String = "",
    val chengyisheOrderNo: String = "",
    val paymentMethods: List<PaymentConfigOption> = emptyList(),
    val paymentSources: List<PaymentConfigOption> = emptyList(),
    val payer: String = "",
    val paymentDate: String = todayDate(),
    val remark: String = "",
    val pendingAttachments: List<PaymentAttachment> = emptyList(),
    val confirmSubmit: Boolean = false,
    val confirmDiscard: Boolean = false,
    val discardNavigation: Boolean = false,
    val error: UiText? = null,
    val message: UiText? = null,
) {
    val isCreditApproval: Boolean get() = action == ManufacturerBillAction.Approve && paymentMethod == CREDIT_PAYMENT_METHOD
    val hasUnsubmittedAttachments: Boolean get() = uploading || failedAttachment != null || pendingAttachments.isNotEmpty()
}

@HiltViewModel
class ManufacturerPaymentBillDetailViewModel @Inject constructor(
    private val repository: ManufacturerPaymentBillRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(ManufacturerPaymentBillDetailUiState())
    private var uploadJob: Job? = null
    val state = _state.asStateFlow()

    fun load(id: Long) = viewModelScope.launch {
        _state.update { it.copy(loading = true, error = null) }
        runCatching {
            repository.detail(id)
        }.onSuccess { detail ->
            _state.update {
                it.copy(
                    loading = false,
                    detail = detail,
                    payments = detail.bill.payments,
                )
            }
            runCatching { repository.payments(id) }.onSuccess { payments ->
                _state.update { it.copy(payments = payments.ifEmpty { detail.bill.payments }) }
            }.onFailure { error ->
                _state.update { it.copy(error = error.paymentBillMessage(R.string.manufacturer_bill_detail_load_failed)) }
            }
            if (detail.bill.approvalProvider == "local" && detail.bill.status in setOf("submitted", "partial_paid")) {
                runCatching {
                    repository.paymentOptions("payment_method") to repository.paymentOptions("payment_source")
                }.onSuccess { (methods, sources) ->
                    _state.update { it.copy(paymentMethods = methods, paymentSources = sources) }
                }.onFailure { error ->
                    _state.update { it.copy(error = error.paymentBillMessage(R.string.manufacturer_bill_detail_load_failed)) }
                }
            }
        }.onFailure { error ->
            _state.update {
                it.copy(loading = false, error = error.paymentBillMessage(R.string.manufacturer_bill_detail_load_failed))
            }
        }
    }

    fun openApprove() {
        val detail = _state.value.detail ?: return
        val bill = detail.bill
        if (!bill.canReview || bill.status != "submitted" || bill.approvalProvider != "local" || detail.paymentExecution?.canExecute == false) return
        _state.update { state ->
            val creditBill = bill.paymentMethod == CREDIT_PAYMENT_METHOD || bill.paymentInfoType == CREDIT_PAYMENT_INFO_TYPE ||
                bill.paymentStrategy == "chengyishe_credit"
            val method = if (creditBill) CREDIT_PAYMENT_METHOD else preferredPaymentOption(bill.paymentMethod, state.paymentMethods)
            state.copy(
                action = ManufacturerBillAction.Approve,
                paymentInfoId = bill.manufacturerPaymentInfoId,
                partialPayment = false,
                amount = bill.totalAmount.moneyInput(),
                paymentSource = preferredPaymentOption(bill.paymentSource, state.paymentSources),
                chengyisheOrderNo = bill.chengyisheOrderNo,
                remark = "",
                pendingAttachments = emptyList(),
                error = null,
            ).withPaymentMethod(method)
        }
    }

    fun openReject() {
        val bill = _state.value.detail?.bill ?: return
        if (!bill.canReview || bill.status != "submitted" || bill.approvalProvider != "local") return
        _state.update {
            it.copy(
                action = ManufacturerBillAction.Reject,
                remark = "",
                pendingAttachments = emptyList(),
                error = null,
            )
        }
    }

    fun openPayment() {
        val detail = _state.value.detail ?: return
        val bill = detail.bill
        if (bill.status != "partial_paid" || bill.paymentStrategy != "deposit_payment" || detail.paymentExecution?.canExecute == false) return
        val infos = detail.counterparty.paymentInfos.filterNot { it.type == CREDIT_PAYMENT_INFO_TYPE }
        _state.update {
            it.copy(
                action = ManufacturerBillAction.Pay,
                paymentInfoId = bill.manufacturerPaymentInfoId?.takeIf { id -> infos.any { info -> info.id == id } } ?: infos.firstOrNull { info -> info.isDefault }?.id ?: infos.firstOrNull()?.id,
                amount = bill.remainingAmount.moneyInput(),
                paymentMethod = preferredPaymentOption(bill.paymentMethod, it.paymentMethods.filterNot { option -> option.name == CREDIT_PAYMENT_METHOD }),
                paymentSource = preferredPaymentOption(bill.paymentSource, it.paymentSources),
                payer = "",
                paymentDate = todayDate(),
                remark = "",
                pendingAttachments = emptyList(),
                error = null,
            )
        }
    }

    fun closeAction() {
        if (_state.value.submitting) return
        if (_state.value.hasUnsubmittedAttachments) {
            _state.update { it.copy(confirmDiscard = true, discardNavigation = false) }
        } else {
            clearAction()
        }
    }

    fun requestDiscardNavigation() = _state.update { it.copy(confirmDiscard = true, discardNavigation = true) }

    fun cancelDiscard() = _state.update { it.copy(confirmDiscard = false, discardNavigation = false) }

    fun discardAttachmentsAndCloseAction() = clearAction()

    fun setPaymentInfo(id: Long) = _state.update { state ->
        val info = state.detail?.counterparty?.paymentInfos?.find { it.id == id } ?: return@update state
        val selected = state.copy(paymentInfoId = id)
        if (info.type == CREDIT_PAYMENT_INFO_TYPE && state.action == ManufacturerBillAction.Approve) {
            selected.withPaymentMethod(CREDIT_PAYMENT_METHOD)
        } else {
            selected
        }
    }

    fun setPartialPayment(partial: Boolean) {
        val remaining = _state.value.detail?.bill?.remainingAmount ?: 0.0
        _state.update { it.copy(partialPayment = partial, amount = if (partial) "" else remaining.moneyInput()) }
    }

    fun setAmount(value: String) = _state.update { it.copy(amount = value.filter { char -> char.isDigit() || char == '.' }) }

    fun setPaymentMethod(value: String) = _state.update { it.withPaymentMethod(value) }

    fun setPaymentSource(value: String) = _state.update { it.copy(paymentSource = value) }

    fun setChengyisheOrderNo(value: String) = _state.update { it.copy(chengyisheOrderNo = value.take(120)) }

    fun setPayer(value: String) = _state.update { it.copy(payer = value) }

    fun setPaymentDate(value: String) = _state.update { it.copy(paymentDate = value) }

    fun setRemark(value: String) = _state.update { it.copy(remark = value) }

    fun upload(uri: Uri) {
        val state = _state.value
        if (state.action !in setOf(ManufacturerBillAction.Approve, ManufacturerBillAction.Pay) ||
            state.pendingAttachments.size >= 5 || state.uploading || state.submitting
        ) {
            return
        }
        _state.update { it.copy(uploading = true, failedAttachment = null, error = null) }
        uploadJob = viewModelScope.launch {
            runCatching { repository.uploadAttachment(uri) }
                .onSuccess { attachment ->
                    _state.update {
                        it.copy(
                            uploading = false,
                            pendingAttachments = (it.pendingAttachments + attachment).distinctBy { item -> item.objectKey.ifBlank { item.url } },
                        )
                    }
                }.onFailure { error ->
                    if (error is CancellationException) throw error
                    _state.update {
                        it.copy(uploading = false, failedAttachment = uri, error = error.paymentBillMessage(R.string.manufacturer_bill_attachment_failed))
                    }
                }
        }
    }

    fun clearFailedAttachment() = _state.update { it.copy(failedAttachment = null, error = null) }

    fun removeAttachment(attachment: PaymentAttachment) = _state.update {
        it.copy(pendingAttachments = it.pendingAttachments.filterNot { item -> item.objectKey == attachment.objectKey })
    }

    fun requestSubmit() {
        val state = _state.value
        if (state.uploading || state.failedAttachment != null || state.submitting) return
        val detail = state.detail ?: return
        val error = validateManufacturerBillAction(state, detail)
        if (error != null) {
            _state.update { it.copy(error = error) }
        } else {
            _state.update { it.copy(confirmSubmit = true, error = null) }
        }
    }

    fun cancelSubmit() = _state.update { it.copy(confirmSubmit = false) }

    fun confirmSubmit(id: Long) {
        val state = _state.value
        val action = state.action ?: return
        val detail = state.detail ?: return
        if (state.uploading || state.failedAttachment != null || state.submitting || validateManufacturerBillAction(state, detail) != null) return
        _state.update { it.copy(submitting = true, confirmSubmit = false, error = null) }
        viewModelScope.launch {
            val amount = state.amount.toDoubleOrNull()
            val result = runCatching {
                when (action) {
                    ManufacturerBillAction.Reject -> repository.review(
                        id,
                        ReviewManufacturerBillRequest(approve = false, remark = state.remark),
                    )
                    ManufacturerBillAction.Approve -> repository.review(
                        id,
                        ReviewManufacturerBillRequest(
                            approve = true,
                            remark = state.remark,
                            amount = amount,
                            paymentStrategy = if (state.partialPayment) "deposit_payment" else "standard_payment",
                            manufacturerPaymentInfoId = state.paymentInfoId,
                            paymentMethod = state.paymentMethod,
                            paymentSource = state.paymentSource,
                            chengyisheOrderNo = state.chengyisheOrderNo,
                            attachments = state.pendingAttachments,
                        ),
                    )
                    ManufacturerBillAction.Pay -> repository.createPayment(
                        id,
                        CreateManufacturerBillPaymentRequest(
                            amount = requireNotNull(amount),
                            currency = detail.bill.currency,
                            paymentMethod = state.paymentMethod,
                            paymentSource = state.paymentSource,
                            manufacturerPaymentInfoId = requireNotNull(state.paymentInfoId),
                            attachments = state.pendingAttachments,
                            payer = state.payer,
                            paymentDate = state.paymentDate,
                            remark = state.remark,
                        ),
                    )
                }
            }
            result.onSuccess {
                _state.update {
                    ManufacturerPaymentBillDetailUiState(
                        detail = it.detail,
                        message = UiText.Resource(
                            when (action) {
                                ManufacturerBillAction.Reject -> R.string.manufacturer_bill_rejected
                                ManufacturerBillAction.Approve -> R.string.manufacturer_bill_approved
                                ManufacturerBillAction.Pay -> R.string.manufacturer_bill_payment_recorded
                            },
                        ),
                    )
                }
                load(id)
            }.onFailure { error ->
                _state.update {
                    it.copy(
                        submitting = false,
                        error = error.paymentBillMessage(R.string.manufacturer_bill_action_failed),
                    )
                }
                if (error.message.orEmpty().let { message -> message.contains("状态已变化") || message.contains("剩余应付金额") }) {
                    load(id)
                }
            }
        }
    }

    fun consumeNotice() = _state.update { it.copy(error = null, message = null) }

    private fun clearAction() {
        uploadJob?.cancel()
        _state.update {
            it.copy(
                uploading = false,
                failedAttachment = null,
                action = null,
                pendingAttachments = emptyList(),
                confirmDiscard = false,
                discardNavigation = false,
                confirmSubmit = false,
                remark = "",
            )
        }
    }
}

internal fun ManufacturerPaymentBillDetailUiState.withPaymentMethod(method: String): ManufacturerPaymentBillDetailUiState {
    val credit = method == CREDIT_PAYMENT_METHOD
    if (credit && action != ManufacturerBillAction.Approve) return this
    val infos = detail?.counterparty?.paymentInfos.orEmpty().filter { (it.type == CREDIT_PAYMENT_INFO_TYPE) == credit }
    val selected = infos.find { it.id == paymentInfoId } ?: infos.find { it.isDefault } ?: infos.firstOrNull()
    val source = when {
        credit -> CREDIT_PAYMENT_METHOD
        paymentSource == CREDIT_PAYMENT_METHOD -> preferredPaymentOption("", paymentSources.filterNot { it.name == CREDIT_PAYMENT_METHOD })
        else -> paymentSource
    }
    return copy(
        paymentMethod = method,
        paymentInfoId = selected?.id,
        paymentSource = source,
        partialPayment = partialPayment && !credit,
        amount = if (credit) detail?.bill?.remainingAmount?.moneyInput().orEmpty() else amount,
        chengyisheOrderNo = if (credit) chengyisheOrderNo else "",
    )
}

internal fun preferredPaymentOption(current: String, options: List<PaymentConfigOption>): String =
    current.takeIf { value -> options.any { option -> option.name == value } }
        ?: options.firstOrNull { it.isDefault }?.name
        ?: options.firstOrNull()?.name.orEmpty()

internal fun validateManufacturerBillAction(
    state: ManufacturerPaymentBillDetailUiState,
    detail: ManufacturerBillDetail,
): UiText? {
    val action = state.action ?: return UiText.Resource(R.string.mb_action_required)
    val bill = detail.bill
    // The confirmation dialog may outlive a refresh, so re-check server-owned state before submission.
    if (bill.approvalProvider != "local") return UiText.Resource(R.string.mb_wecom)
    if (bill.status == "submitted" && !bill.canReview) return UiText.Resource(R.string.mb_review_denied)
    if (action == ManufacturerBillAction.Reject) {
        if (bill.status != "submitted") return UiText.Resource(R.string.mb_not_rejectable)
        return if (state.remark.isBlank()) UiText.Resource(R.string.mb_reason_required) else null
    }
    if (action == ManufacturerBillAction.Approve && bill.status != "submitted") return UiText.Resource(R.string.mb_not_payable)
    if (action == ManufacturerBillAction.Pay && (bill.status != "partial_paid" || bill.paymentStrategy != "deposit_payment")) {
        return UiText.Resource(R.string.mb_no_split)
    }
    if (detail.paymentExecution?.canExecute == false) return detail.paymentExecution.blockedReason.takeIf(String::isNotBlank)?.let(UiText::Dynamic) ?: UiText.Resource(R.string.mb_blocked)
    if (!state.isCreditApproval && state.paymentInfoId == null) return UiText.Resource(R.string.mb_choose_info)
    if (state.paymentMethod.isBlank()) return UiText.Resource(R.string.mb_choose_method)
    if (state.paymentSource.isBlank()) return UiText.Resource(R.string.mb_choose_source)
    if (state.isCreditApproval) {
        if (state.chengyisheOrderNo.isBlank()) return UiText.Resource(R.string.mb_enter_id)
    }
    val amount = state.amount.toDoubleOrNull() ?: return UiText.Resource(R.string.mb_enter_amount)
    if (!amount.isFinite() || amount <= 0) return UiText.Resource(R.string.mb_positive)
    if (amount > bill.remainingAmount + 0.001) return UiText.Resource(R.string.mb_excess)
    if (action == ManufacturerBillAction.Approve && state.partialPayment && amount >= bill.remainingAmount - 0.001) {
        return UiText.Resource(R.string.mb_deposit_limit)
    }
    if (action == ManufacturerBillAction.Approve && !state.partialPayment && kotlin.math.abs(amount - bill.remainingAmount) > 0.001) {
        return UiText.Resource(R.string.mb_must_full)
    }
    if (action == ManufacturerBillAction.Pay && !state.paymentDate.matches(Regex("\\d{4}-\\d{2}-\\d{2}"))) {
        return UiText.Resource(R.string.mb_date_error)
    }
    return null
}

private fun Throwable.paymentBillMessage(fallback: Int): UiText = when {
    this is FscmApiException && statusCode in listOf(401, 403) -> UiText.Resource(R.string.mb_access)
    this is FscmApiException && statusCode == 409 -> UiText.Resource(R.string.mb_changed)
    this is java.io.IOException -> UiText.Resource(R.string.mb_network)
    else -> UiText.Resource(fallback)
}

private fun Double.moneyInput(): String = "%.2f".format(Locale.US, this)

private fun todayDate(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
