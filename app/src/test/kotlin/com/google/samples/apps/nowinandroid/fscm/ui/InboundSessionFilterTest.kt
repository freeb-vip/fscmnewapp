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

import com.google.samples.apps.nowinandroid.fscm.data.ContainerSummary
import com.google.samples.apps.nowinandroid.fscm.data.InboundSessionStatus
import com.google.samples.apps.nowinandroid.fscm.data.InboundSessionSummary
import com.google.samples.apps.nowinandroid.fscm.data.InboundWorkspace
import com.google.samples.apps.nowinandroid.fscm.data.LocalInboundBatchEntity
import com.google.samples.apps.nowinandroid.fscm.data.withContainerCounts
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InboundSessionFilterTest {
    @Test
    fun defaultFilter_onlyShowsActiveSessions() {
        val state = InboundSessionListUiState(
            sessions = InboundSessionStatus.entries.mapIndexed { index, status ->
                session(index.toLong(), status)
            },
        )

        assertEquals(InboundSessionFilter.Active, state.filter)
        assertEquals(
            InboundSessionStatus.entries.filterNot { it == InboundSessionStatus.Complete }.map { it.value },
            state.visibleSessions.map { it.status },
        )
    }

    @Test
    fun completeFilter_onlyShowsCompleteSessions() {
        val sessions = listOf(
            session(1, InboundSessionStatus.Active),
            session(2, InboundSessionStatus.Complete),
        )

        assertEquals(
            listOf(2L),
            filterInboundSessions(sessions, InboundSessionFilter.Complete).map { it.sessionId },
        )
    }

    @Test
    fun completedVirtualSession_remainsInCompletedFilterWhileRebindIsAvailable() {
        val completedVirtual =
            session(2, InboundSessionStatus.Complete).copy(
                hasVirtualInbound = true,
                rebindableCount = 1,
            )

        assertEquals(
            listOf(2L),
            filterInboundSessions(listOf(completedVirtual), InboundSessionFilter.Complete).map { it.sessionId },
        )
        assertEquals(
            emptyList(),
            filterInboundSessions(listOf(completedVirtual), InboundSessionFilter.Active),
        )
    }

    @Test
    fun localSearchMatchesOrderAndWarehouseAndRespectsStatus() {
        val active = session(1, InboundSessionStatus.Active).copy(consolidationOrderCode = "JY-123", consolidationOrderName = "Fan order")
        val rows = listOf(active, session(2, InboundSessionStatus.Complete))
        listOf("  rs-1 ", "jy-1", "FAN", "wh", "WAREHOUSE").forEach { term ->
            assertEquals(listOf(active), filterInboundSessions(rows, InboundSessionFilter.Active, term))
        }
        assertEquals(emptyList(), filterInboundSessions(rows, InboundSessionFilter.Active, "RS-2"))
    }

    @Test
    fun scansAreBlockedDuringReviewButAllowedForLocationChanges() {
        val summary = session(7, InboundSessionStatus.Active)
        val batch = LocalInboundBatchEntity("id", namespaceId = 2, sessionId = 7, locationCode = "A-1")
        val workspace = InboundWorkspace(summary, batch, emptyList(), conflicts = emptyList())
        val ready = InboundSessionUiState(workspace = workspace)
        assertTrue(ready.acceptsInboundScan())
        assertTrue(ready.copy(changingLocation = true).acceptsInboundScan())
        listOf(
            ready.copy(submitting = true), ready.copy(syncPanelOpen = true), ready.copy(syncDetailsOpen = true),
            ready.copy(issuesOpen = true), ready.copy(conflictDialogOpen = true), ready.copy(boxToRemove = "id"),
            ready.copy(finishConfirmationOpen = true), ready.copy(cancelConfirmationOpen = true),
            ready.copy(completedBoxesOpen = true), ready.copy(pendingBoxesOpen = true),
            ready.copy(workspace = null), ready.copy(workspace = workspace.copy(draftBatch = null, summary = summary.copy(remainingCount = 0))),
        ).forEach { assertFalse(it.acceptsInboundScan()) }
    }

    @Test
    fun otherDeviceReceiptsRemainVisibleWhenThereAreNoLocalScans() {
        val order = session(1, InboundSessionStatus.Active).copy(totalCount = 541, inboundedCount = 518, remainingCount = 23)
        val run = ContainerSummary(1, 0, 0, 0, 0, 0, true)
        assertEquals(23, order.withContainerCounts(run).remainingCount)
        val extra = run.copy(collected = 520, received = 518, extra = 2, pending = 2)
        val pending = order.withContainerCounts(extra)
        assertEquals(23, pending.remainingCount)
        assertEquals(2, pending.localAssignedCount)
        assertEquals(2, pending.pendingCount)
        assertEquals(22, order.withContainerCounts(extra.copy(collected = 521)).remainingCount)
    }

    private fun session(id: Long, status: InboundSessionStatus) = InboundSessionSummary(
        sessionId = id,
        sessionCode = "RS-$id",
        warehouseCode = "WH",
        warehouseName = "Warehouse",
        remoteStatus = "",
        totalCount = 1,
        inboundedCount = 0,
        localAssignedCount = 0,
        remainingCount = 1,
        centerPendingCount = 1,
        pendingCount = 0,
        conflictCount = 0,
        rejectedCount = 0,
        exceptionCount = 0,
        lastSyncAt = 0,
        snapshotComplete = true,
        locationCacheComplete = true,
        locationCacheRefreshedAt = 0,
        productCacheComplete = false,
        productCacheAt = 0,
        status = status.value,
    )
}
