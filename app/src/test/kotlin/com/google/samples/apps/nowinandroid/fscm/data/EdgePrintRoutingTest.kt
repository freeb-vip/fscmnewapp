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

import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.net.SocketTimeoutException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EdgePrintRoutingTest {
    private val calls = mutableListOf<String>()
    private val fresh = PrintAttempt("nonce", local = true, replay = false)

    private suspend fun submit(
        attempt: PrintAttempt = fresh,
        lan: Boolean = true,
        online: Boolean = true,
        failure: Exception? = null,
    ) = dispatchPrintAttempt(
        attempt,
        lan,
        online,
        switchToCenter = { calls.add("persist") },
        local = {
            calls.add("local:$it")
            if (failure != null) throw failure
            EdgePrintSubmission("edge", true, "queued", "1")
        },
        center = {
            calls.add("center:$it")
            EdgePrintSubmission("edge", false, "queued", "2")
        },
    )

    @Test
    fun prefersLanEvenWhenCenterIsOffline() = runBlocking {
        assertTrue(submit().local)
        assertTrue(submit(online = false).local)
        assertEquals(listOf("local:nonce", "local:nonce"), calls)
    }

    @Test
    fun refusedLocalPersistsRouteBeforeCenterAndKeepsKey() = runBlocking {
        assertFalse(submit(failure = LocalDirectPrintUnavailableException()).local)
        assertEquals(listOf("local:nonce", "persist", "center:nonce"), calls)
    }

    @Test
    fun failedProbeAndRecoveredLanKeepOriginalCenterRoute() = runBlocking {
        val first = selectPrintAttempt(null, "edge", "digest", "nonce", false)
        assertFalse(submit(first, lan = false).local)
        val retry = selectPrintAttempt("edge:remote:digest\nnonce", "edge", "digest", "other", true)
        assertFalse(submit(retry).local)
        assertEquals(listOf("center:nonce", "center:nonce"), calls)
    }

    @Test
    fun lostReceiptNeverSwitchesEvenIfProbeOrRetryFails() = runBlocking {
        assertFailsWith<SocketTimeoutException> { submit(failure = SocketTimeoutException()) }
        val retry = selectPrintAttempt("edge:local:digest\nnonce", "edge", "digest", "other", false)
        assertFailsWith<IllegalStateException> { submit(retry, lan = false) }
        assertFailsWith<LocalDirectPrintUnavailableException> { submit(retry, failure = LocalDirectPrintUnavailableException()) }
        assertTrue(submit(retry).local)
        assertEquals(List(3) { "local:nonce" }, calls)
    }

    @Test
    fun offlineOrTemplateConflictDoesNotDispatchToCenter() = runBlocking {
        assertFailsWith<LocalDirectPrintUnavailableException> { submit(online = false, failure = LocalDirectPrintUnavailableException()) }
        assertFailsWith<EdgePrintTemplateUnavailableException> { submit(failure = EdgePrintTemplateUnavailableException()) }
        assertEquals(listOf("local:nonce", "local:nonce"), calls)
    }

    @Test
    fun onlyExplicitUnavailableBeforeAcceptanceAllowsFallback() {
        assertTrue(isDirectPrintRouteUnavailable(503, "DIRECT_PRINT_AUTH_UNAVAILABLE"))
        for (code in listOf(401, 403, 408, 409, 500, 502, 503, 504)) {
            assertFalse(isDirectPrintRouteUnavailable(code, "UNKNOWN"))
        }
        assertFailsWith<IllegalStateException> { selectPrintAttempt("edge:local:a\nonce", "edge", "b", "new", true) }
        assertFailsWith<IllegalStateException> { selectPrintAttempt("edge:local:a\nonce", "other", "a", "new", true) }
    }

    @Test
    fun manuallyDiscoveredNodeKeepsRegisteredIdForFallback() {
        val local = EdgeNode(id = -2, nodeId = "edge", lanBaseUrl = "http://192.168.0.1:8089")
        val registered = local.copy(id = 42, lanBaseUrl = local.lanBaseUrl + "/api")
        assertEquals(42L, mergePrintNodes(listOf(local), listOf(registered)).single().id)
    }
}
