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

package com.google.samples.apps.nowinandroid.fscm.data

import java.security.MessageDigest

internal const val MAX_LABEL_COPIES = 5

internal fun printDigest(value: String): String =
    MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

internal data class PrintAttempt(val key: String, val local: Boolean, val replay: Boolean)

internal fun selectPrintAttempt(
    previous: String?,
    nodeId: String,
    digest: String,
    suggestedKey: String,
    preferLocal: Boolean,
): PrintAttempt {
    if (previous == null) return PrintAttempt(suggestedKey, preferLocal, false)
    val parts = previous.split('\n', limit = 2)
    check(parts.size == 2 && parts[1].isNotBlank()) { "上次打印记录损坏，请在原节点核对任务" }
    val local = when (parts[0]) {
        "$nodeId:local:$digest" -> true
        "$nodeId:remote:$digest" -> false
        else -> throw PrintReceiptPendingException()
    }
    return PrintAttempt(parts[1], local, true)
}

internal class PrintReceiptPendingException(cause: Throwable? = null) :
    IllegalStateException("Print receipt pending", cause)

internal class LocalDirectPrintUnavailableException :
    IllegalStateException("本地直打未受理，当前无法转发中心")

internal suspend fun dispatchPrintAttempt(
    attempt: PrintAttempt,
    localAvailable: Boolean,
    centerAvailable: Boolean,
    switchToCenter: suspend () -> Unit,
    local: suspend (String) -> EdgePrintSubmission,
    center: suspend (String) -> EdgePrintSubmission,
): EdgePrintSubmission {
    if (attempt.local) {
        check(localAvailable) { "上次直连结果未知，请连接原节点核对，避免重复打印" }
        try {
            return local(attempt.key)
        } catch (error: LocalDirectPrintUnavailableException) {
            // A rejection of a retry says nothing about the original request.
            if (attempt.replay || !centerAvailable) throw error
            switchToCenter()
        }
    }
    check(centerAvailable) { "请连接中心核对打印任务" }
    return center(attempt.key)
}
