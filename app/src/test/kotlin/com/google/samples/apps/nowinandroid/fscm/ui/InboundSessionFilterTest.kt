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
import com.google.samples.apps.nowinandroid.fscm.data.ReceivingSession
import com.google.samples.apps.nowinandroid.fscm.data.activeIn
import com.google.samples.apps.nowinandroid.fscm.data.loadPendingInboundSessions
import com.google.samples.apps.nowinandroid.fscm.data.mergeReceivingSessionPages
import com.google.samples.apps.nowinandroid.fscm.data.withContainerCounts
import com.google.samples.apps.nowinandroid.fscm.data.withFieldProgress
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InboundSessionFilterTest {
    @Test
    fun hiddenOrderStaysAvailableForCrossOrderScanButDisappearsFromCountsAndSearch() {
        val hidden = Json.decodeFromString<ReceivingSession>(
            """{"id":26,"warehouse_code":"WH","inbound_status":"pending","inbound_app_hidden":true}""",
        )
        val local = session(26, InboundSessionStatus.Active)
        val cached = Json.decodeFromString<ReceivingSession>(Json.encodeToString(ReceivingSession.serializer(), hidden))
        assertTrue(cached.activeIn("WH"))
        val row = local.withFieldProgress(cached, null)
        assertTrue(row.inboundAppHidden)
        for (filter in InboundSessionFilter.entries) {
            assertTrue(filterInboundSessions(listOf(row), filter).isEmpty())
            assertTrue(filterInboundSessions(listOf(row), filter, row.sessionCode).isEmpty())
        }
        val restored = row.withFieldProgress(cached.copy(inboundAppHidden = false, inboundPendingCount = 1, inboundedBoxCount = 0), null)
        assertEquals(listOf(restored), InboundSessionListUiState(sessions = listOf(restored)).visibleSessions)
        val done = session(26, InboundSessionStatus.Complete).withFieldProgress(hidden.copy(inboundStatus = "completed"), null)
        assertFalse(done.inboundAppHidden)
        assertEquals(listOf(done), filterInboundSessions(listOf(done), InboundSessionFilter.Complete))
        assertFalse(Json.decodeFromString<ReceivingSession>("""{"id":27}""").inboundAppHidden)
    }

    @Test
    fun aPageOfHiddenOrdersCannotCrowdOutTheNextVisibleOrder() = runBlocking {
        val rows = loadPendingInboundSessions { page ->
            if (page == 1) (1L..100L).map { ReceivingSession(id = it, inboundAppHidden = true) } else listOf(ReceivingSession(id = 101))
        }
        assertEquals(101, rows.size)
        val summaries = rows.map { session(it.id, InboundSessionStatus.Active).withFieldProgress(it, null) }
        assertEquals(listOf(101L), InboundSessionListUiState(sessions = summaries).visibleSessions.map { it.sessionId })
    }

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

    @Test
    fun deferredClosureBetweenPageRequestsWinsOverActiveAndLocalProgress() {
        val active = ReceivingSession(id = 25, inboundStatus = "pending", expectedBoxCount = 479, inboundPendingCount = 0, inboundedBoxCount = 478, deferredBoxCount = 2)
        val closed = active.copy(inboundStatus = "completed", inboundCompletionOutcome = "deferred")
        val other = active.copy(id = 24, expectedBoxCount = 773, inboundedBoxCount = 790, deferredBoxCount = 1)
        val rows = mergeReceivingSessionPages(listOf(active, other), listOf(closed))
        assertEquals(listOf(closed, other), rows)
        val summaries = rows.map { session(it.id, InboundSessionStatus.Active).withFieldProgress(it, null) }
        assertEquals(listOf(25L), filterInboundSessions(summaries, InboundSessionFilter.Complete).map { it.sessionId })
        assertEquals(listOf(24L), filterInboundSessions(summaries, InboundSessionFilter.Active).map { it.sessionId })
        val cached = closed.copy(inboundPendingCount = null, inboundedBoxCount = null)
        val field = ContainerSummary(25, 1, 0, 1, 1, 0, true)
        val result = session(25, InboundSessionStatus.Active).withFieldProgress(cached, field)
        assertTrue(result.isEffectivelyComplete())
        assertTrue(result.endedWithDeferrals)
        assertEquals(0, result.remainingCount)
        assertEquals(1, result.pendingCount)
        assertEquals(2, result.deferredCount)
    }

    @Test
    fun fieldProgressUsesActualPendingAcrossOrdersAndDeferrals() {
        val order = session(23, InboundSessionStatus.Active)
        val remote = Json.decodeFromString<ReceivingSession>(
            """{"id":23,"expected_box_count":541,"inbounded_box_count":540,"inbound_pending_count":23,"deferred_box_count":0}""",
        )
        val run = ContainerSummary(23, 22, 21, 22, 1, 0, true)
        val result = order.withFieldProgress(remote, run)
        assertEquals(541, result.totalCount)
        assertEquals(540, result.inboundedCount)
        assertEquals(23, result.remainingCount)
        assertEquals(1, result.pendingCount)
        val closed = remote.copy(inboundStatus = "completed", inboundCompletionOutcome = "deferred", inboundPendingCount = 0, deferredBoxCount = 23)
        val ended = order.withFieldProgress(closed, null)
        assertTrue(ended.endedWithDeferrals)
        assertEquals(0, ended.remainingCount)
        assertEquals(23, ended.deferredCount)
        val over = order.withFieldProgress(remote.copy(inboundedBoxCount = 552), null)
        assertEquals(552, over.inboundedCount)
        assertEquals(23, over.remainingCount)
        val source = order.withFieldProgress(remote.copy(expectedBoxCount = 773, inboundedBoxCount = 0, inboundPendingCount = 751), run)
        assertEquals(0, source.inboundedCount)
        assertEquals(751, source.remainingCount)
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
