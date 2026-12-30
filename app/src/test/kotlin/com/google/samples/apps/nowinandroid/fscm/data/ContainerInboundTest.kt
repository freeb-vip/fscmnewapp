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

import androidx.room.Room
import androidx.room.withTransaction
import com.google.samples.apps.nowinandroid.fscm.ui.ContainerTab
import com.google.samples.apps.nowinandroid.fscm.ui.ContainerWorkState
import com.google.samples.apps.nowinandroid.fscm.ui.afterDiscard
import com.google.samples.apps.nowinandroid.fscm.ui.containerProgress
import com.google.samples.apps.nowinandroid.fscm.ui.reviewGroups
import com.google.samples.apps.nowinandroid.fscm.ui.withReceipt
import com.google.samples.apps.nowinandroid.fscm.ui.withSnapshot
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun row(seq: Long, plan: Long, status: String = "local") =
    ContainerEvent("e$seq", "run", 7, 9, seq, "raw-$plan", plan, "A01", "2026-12-17T05:00:00Z", "Worker", status, plan > 2)

class ContainerInboundTest {
    @Test
    fun onlyUnsentPhysicalCartonsWithUniqueOwnersAreEligible() {
        val local = row(3, 5)
        val stable = row(2, 4).copy(delivery = "queued")
        assertEquals(listOf(local), listOf(local, stable, row(1, 6)).unsentTail())
        assertTrue(local.mayFindOwner())
        assertFalse(stable.mayFindOwner())
        assertFalse(local.copy(keepCrossOrder = true).mayFindOwner())
        assertFalse(local.copy(originalRun = "r1").mayFindOwner())
        assertFalse(local.copy(pending = false).mayFindOwner())
        assertFalse(local.copy(photoPending = true).mayFindOwner())
        assertFalse(local.copy(source = "e2").mayFindOwner())
        assertFalse(local.copy(reason = "damaged").mayFindOwner())
        val planned = first.copy(label = local.raw, plan = local.plan, inContainer = true)
        val catalog = ContainerCatalog(listOf(planned))
        assertEquals(planned, catalog.offlineOwner(local))
        assertNull(catalog.offlineOwner(local.copy(plan = 7)))
        assertNull(catalog.offlineOwner(local.copy(raw = planned.sku)))
        assertNull(catalog.offlineOwner(local, listOf(7)))
        assertEquals(planned, catalog.offlineOwner(local.copy(raw = "alias"), listOf(5)))
        assertNull(ContainerCatalog(listOf(planned.copy(planned = false))).offlineOwner(local))
        assertNull(ContainerCatalog(listOf(planned.copy(inContainer = false))).offlineOwner(local))
        assertNull(ContainerCatalog(listOf(planned, planned.copy(plan = 6))).offlineOwner(local))
    }

    @Test
    fun onlyCommittedTransfersCanShortenTheScanList() {
        val kept = row(1, 1)
        val moved = row(2, 6)
        val run = ContainerRun("run", 7, 9, 26, 260, "device", "W", lastSeq = 2)
        val state = ContainerWorkState(run = run, events = listOf(moved, kept), latest = moved)
        val shorter = run.copy(lastSeq = 1)
        val summary = OfflineRoutedSummary(1, 1, 1)
        assertEquals(state, state.withSnapshot(shorter, listOf(kept)))
        assertEquals(state, state.withSnapshot(run, state.events, summary))
        val routed = state.withSnapshot(shorter, listOf(kept), summary)
        assertEquals(listOf(kept), routed.events)
        assertNull(routed.latest)
        assertEquals(routed, routed.withSnapshot(run, state.events, OfflineRoutedSummary(lastSeq = 2)))
        assertEquals(0, routed.withSnapshot(shorter, routed.events, summary.copy(pending = 0)).routed.pending)
    }

    @Test
    fun discardRecountsOneCartonAndIgnoresDelayedSnapshots() {
        val catalog = ContainerCatalog((1L..3L).map { ContainerBox(it, label = "raw-$it", planned = true) })
        val active = ContainerRun("run", 7, 9, 11, 2, "device", "W", location = "A01", lastSeq = 3)
        val rows = (3L downTo 1L).map { row(it, it).copy(delivery = "bin", unplanned = false) }
        val before = ContainerWorkState(run = active, catalog = catalog, events = rows, latest = rows.first(), progress = containerProgress(catalog, rows))
        val after = before.afterDiscard("e3", active.copy(lastSeq = 2), rows.drop(1))
        assertEquals(2, after.progress.locationCounts["A01"])
        assertEquals(3L, after.progress.missing.single().plan)
        assertEquals("e2", after.latest?.id)
        assertEquals(after, after.withSnapshot(active, rows))
        val rescan = rows.first().copy(id = "new", location = "B01")
        val rescanned = after.withReceipt(rescan)
        assertEquals(2, rescanned.progress.locationCounts["A01"])
        assertEquals(1, rescanned.progress.locationCounts["B01"])
        assertEquals(rescanned, rescanned.withSnapshot(active, rows))
    }

    @Test
    fun savedReviewKeepsScannedBinAfterLocationSwitchAndServerAck() {
        val run = ContainerRun("run", 7, 9, 27, 25, "test", "WH", lastSeq = 1, location = "K4-05-4")
        val event = row(1, 19, "review").copy(location = run.location, raw = "E279CF2A44D6")
        val catalog = ContainerCatalog(listOf(ContainerBox(19, label = event.raw, eligible = false)))
        val pending = containerProgress(catalog, listOf(event))
        assertEquals(1, pending.reviewsAt("k4-05-4"))
        assertEquals(listOf(event), pending.upload)
        assertTrue(pending.collected.isEmpty())
        assertFalse(event.canPickBox)
        val state = ContainerWorkState(run = run, catalog = catalog, events = listOf(event), latest = event)
        val ack = event.copy(pending = false)
        val next = state.withSnapshot(run.copy(location = "K4-07-1"), listOf(ack))
        assertEquals("K4-05-4", next.latest?.location)
        assertEquals(0, next.progress.reviewsAt("K4-07-1"))
        assertEquals(1, next.progress.reviewsAt("K4-05-4"))
        assertTrue(next.progress.upload.isEmpty())
        assertTrue(next.progress.locationCounts.isEmpty())
        assertTrue(ack.needsSupervisor)
        assertTrue(containerProgress(catalog, listOf(ack.copy(status = "resolved"))).review.isEmpty())
    }

    @Test
    fun permissionAndBusinessDenialsDoNotShowNetworkFailures() {
        assertEquals(ContainerUploadFailure.SignIn, SessionExpiredException().uploadFailure())
        assertEquals(ContainerUploadFailure.Permission, FscmApiException("permission", 403).uploadFailure())
        for (status in listOf(200, 400, 403, 409)) {
            assertFalse(FscmApiException("rejected", status).connectionFailure())
        }
        assertEquals(ContainerUploadFailure.Rejected, FscmApiException("conflict", 409).uploadFailure())
        assertEquals(ContainerUploadFailure.Connection, IOException().uploadFailure())
        assertEquals(ContainerUploadFailure.Connection, FscmApiException("gateway", 504).uploadFailure())
    }

    @Test
    fun onlyOpenOrdersAtTheSameWarehouseCanPrompt() {
        val session = ReceivingSession(id = 27, warehouseCode = "WH", inboundStatus = "pending", status = "draft")
        assertTrue(session.activeIn("wh"))
        assertFalse(session.activeIn("other"))
        assertFalse(session.copy(inboundStatus = "completed").activeIn("WH"))
        assertFalse(session.copy(status = "cancelled").activeIn("WH"))
        assertFalse(session.copy(inboundCompletionOutcome = "deferred").activeIn("WH"))
    }

    @Test
    fun repeatedReviewEvidenceStaysSelectableWithoutRelabellingRecognizedCartons() {
        val known = row(1, 9, "review").copy(pending = false)
        val unknown = row(2, 0, "review").copy(pending = false)
        val again = unknown.copy(id = "e3", seq = 3)
        assertTrue(known.needsSupervisor)
        assertFalse(known.canPickBox)
        assertTrue(unknown.canPickBox)
        assertFalse(unknown.copy(status = "resolved").canPickBox)
        assertFalse(unknown.copy(reason = "damaged").canPickBox)
        assertTrue(known.copy(status = "duplicate").canPickBox)
        assertEquals(listOf(listOf(again, unknown), listOf(known)), listOf(again, known, unknown).reviewGroups())
        assertTrue(Json.decodeFromString<ContainerAck>("""{"event_id":"x","status":"review","resolved":true}""").resolved)
        assertFalse(Json.decodeFromString<ContainerAck>("""{"event_id":"x","status":"review"}""").resolved)
    }

    @Test
    fun secondCartonIsLinkedToTheDuplicateScanAndPreservesItsBin() {
        val duplicate = row(2, 9, "duplicate").copy(
            raw = "E279CF2A44D6",
            location = "K4-07-1",
            firstLocation = "K4-05-4",
            pending = false,
        )
        val report = duplicate.secondReport(3)
        assertTrue(report.pending)
        assertFalse(report.accepted)
        assertTrue(report.needsSupervisor)
        assertFalse(report.canReportSecond)
        val progress = containerProgress(ContainerCatalog(emptyList()), listOf(report, duplicate))
        assertTrue(duplicate.id in progress.linkedSources)
        assertEquals(listOf(report), progress.review)
        assertTrue(progress.collected.isEmpty())
        assertEquals(duplicate.id, report.source)
        assertEquals(duplicate.at, report.at)
        assertEquals("K4-07-1", report.location)
        assertEquals(duplicate.raw, report.raw)
        assertFalse(duplicate.copy(status = "received").canReportSecond)
        assertFalse(duplicate.copy(plan = 0).canReportSecond)
        assertEquals(duplicate.id, report.uploadBody()["source_event_id"].toString().trim('"'))
    }

    @Test
    fun batchWindowRespectsMovesBytesAndWeakRoutes() {
        val records = (1L..1238).map { row(it, it) }
        val window = DeliveryWindow()
        assertEquals(50, containerBatch(records, window.limit).size)
        repeat(3) { window.observe(100, false) }
        assertEquals(100, containerBatch(records, window.limit).size)
        window.observe(5000, true)
        assertEquals(50, window.limit)
        val big = records.take(100).map { it.copy(raw = "x".repeat(4096)) }
        assertTrue(containerBatch(big, 100).size in 1..16)
        val move = row(2, 0, "moving").copy(moveJson = Json.encodeToString(ContainerMove("A", listOf("e1"))))
        assertEquals(1, containerBatch(listOf(records.first(), move), 50).size)
        assertEquals(listOf(move), containerBatch(listOf(move, records.last()), 50))
        assertTrue("/api/mobile/app/inbound/sessions/24/inbox/receipts".isInboundInbox())
        assertFalse("/api/mobile/app/inbound/sessions/24/events".isInboundInbox())
        assertFalse(move.validFinal("received"))
        assertTrue(move.validFinal("moved"))
        assertFalse(records.first().validFinal("queued"))
    }

    @Test
    fun alternateRouteQueriesBeforeResendingMissingOnly() = runTest {
        val rows = listOf(row(1, 1), row(2, 2))
        val window = DeliveryWindow()
        var calls = 0
        val result = deliverContainerBatch(rows, window) { batch, lookup ->
            when (++calls) {
                1 -> throw IOException("lost after dispatch")
                2 -> {
                    assertTrue(lookup)
                    assertEquals(rows, batch)
                    listOf(ContainerAck("e1", "queued"), ContainerAck("e2", "missing"))
                }
                else -> {
                    assertFalse(lookup)
                    assertEquals(listOf(rows.last()), batch)
                    listOf(ContainerAck("e2", "queued"))
                }
            }
        }
        assertEquals(3, calls)
        assertEquals(25, window.limit)
        assertTrue(result.all { it.status == "queued" })
        assertFalse(FscmApiException("wrong scope", 403).retryInbox())
        assertFalse(FscmApiException("conflict", 409).retryInbox())
        assertTrue(FscmApiException("gateway", 504).retryInbox())
    }

    private val first = ContainerBox(1, uid = "uid", label = "A", number = "N", sku = "S", supplier = "Alpha", quantity = 5, planned = true, eligible = true)

    @Test
    fun unknownBinShapesRequireANewLocationAndDoNotMatchBoxOrProductCodes() {
        for (code in listOf("F1-A2-L01-0", "F1-A2-L01-X", "K2-04-3", "A-03-02", "A01", "A/01", "FSCM-VIRTUAL-INBOUND")) {
            assertTrue(looksLikeContainerLocation(code), code)
        }
        for (code in listOf("TX200-4-white", "TB48-12-grid", "760255549871", "AB12CD34EF56", "AB12CD34EF56,S=1")) {
            assertFalse(looksLikeContainerLocation(foldCatalogCode(code)), code)
        }
        assertTrue(ContainerCatalog(listOf(first)).hasSku("s"))
    }

    @Test
    fun identitiesAreUniqueAcrossAliasesAndSkuIsNeverABox() {
        val catalog = ContainerCatalog(listOf(first, ContainerBox(2, label = "B", number = "N")))
        assertEquals(first, catalog.lookup(listOf("UID", "a"), listOf(1)))
        assertNull(catalog.lookup(listOf("N"), emptyList()))
        assertNull(catalog.lookup(listOf("A"), listOf(2)))
        assertNull(catalog.lookup(listOf("S"), emptyList()))
        assertNull(catalog.lookup(emptyList(), emptyList()))
    }

    @Test
    fun parsedQuantityMustMatchEvenForMixedCartonsUnlessAlreadyReceived() {
        val single = parseBoxLabelQr("ABCDEF123456,S=5")
        val mixed = parseBoxLabelQr("ABCDEF123456,S=2,T=3")
        val wrong = parseBoxLabelQr("ABCDEF123456,S=4")
        val mixedBox = first.copy(mixed = true)
        assertEquals(first, first.checkedLabel(single, true, false))
        assertEquals(mixedBox, mixedBox.checkedLabel(mixed, true, false))
        assertNull(first.checkedLabel(single, false, false))
        assertNull(first.checkedLabel(wrong, true, false))
        assertNull(mixedBox.checkedLabel(wrong, true, false))
        assertNull(first.copy(quantity = 0).checkedLabel(single, true, false))
        assertEquals(first, first.checkedLabel(wrong, false, true))
        assertNotNull(first.copy(received = true).checkedLabel(wrong, false, false))
        assertEquals(first, first.checkedLabel(parseBoxLabelQr("ABCDEF123456"), true, false))
    }

    @Test
    fun exactSupplierAndPackingWinsAndMixedCartonsAreNotMatchedByFirstSku() {
        assertEquals(0, first.copy(plan = 2).priority(first))
        assertEquals(1, first.copy(plan = 3, supplier = "Other").priority(first))
        assertEquals(2, first.copy(quantity = 6).priority(first))
        assertEquals(2, first.copy(mixed = true).priority(first))
    }

    @Test
    fun offlineMovesReplayInSequenceWithoutChangingEvidenceOrReceiptCounts() {
        val a = row(1, 1, "received").copy(pending = false)
        val b = row(2, 2)
        val move = ContainerMove("A01", listOf(a.id, b.id))
        val firstMove = row(3, 0, "moving").copy(raw = "", location = "B02", moveJson = Json.encodeToString(move))
        val again = row(4, 0, "moving").copy(raw = "", location = "C03", moveJson = Json.encodeToString(ContainerMove("B02", listOf(b.id))))
        assertEquals(Json.encodeToJsonElement(ContainerMove.serializer(), move), firstMove.uploadBody()["move"])
        assertNull(a.uploadBody()["move"])
        assertEquals("A01", a.uploadBody()["location_code"]?.jsonPrimitive?.content)
        val catalog = ContainerCatalog(listOf(first, first.copy(plan = 2), first.copy(plan = 3, receivedHere = true, location = "A01")))
        val p = containerProgress(catalog, listOf(again, firstMove.copy(status = "moved", pending = false), b, a))
        assertEquals(mapOf("A01" to 1, "B02" to 1, "C03" to 1), p.locationCounts)
        assertEquals(3, p.collected.size)
        assertEquals(2, p.receipts.size)
        assertTrue(p.exceptions.isEmpty())
        val conflict = containerProgress(catalog, listOf(again, firstMove.copy(status = "review", pending = false), b, a))
        assertEquals(mapOf("A01" to 3), conflict.locationCounts)
        assertEquals(1, conflict.review.size)
        val stale = listOf(firstMove, b.copy(status = "duplicate"), a).currentReceipts()
        assertEquals(listOf(a), stale)
    }

    @Test
    fun confirmationAndNextScanAreImmediateAndIgnoreStaleOrPartialRoomSnapshots() {
        val catalog = ContainerCatalog(listOf(first, first.copy(plan = 2), first.copy(plan = 3, planned = false)))
        val old = listOf(row(2, 1, "review"), row(1, 1))
        val run = ContainerRun("run", 7, 9, 4, 5, "test", "WH", lastSeq = 2, location = "A01")
        val before = ContainerWorkState(run = run, catalog = catalog, events = old, progress = containerProgress(catalog, old))
        val receipt = row(3, 2).copy(reason = "unrecognized", source = "e2", location = "B02", photoPending = true)
        val saved = before.withReceipt(receipt)
        val active = requireNotNull(saved.run)
        assertEquals(2L, active.batchAfter)
        assertEquals("B02", active.location)
        assertEquals(containerProgress(catalog, listOf(receipt) + old), saved.progress)
        assertEquals(2, saved.progress.collected.size)
        assertEquals(1, saved.progress.exceptions.size)
        assertTrue(saved.progress.review.isEmpty())
        assertEquals(mapOf("A01" to 1, "B02" to 1), saved.progress.locationCounts)
        assertEquals(saved, saved.withReceipt(receipt))
        assertEquals(saved, saved.withSnapshot(run, old))
        assertEquals(saved, saved.withSnapshot(active, old))
        assertEquals(saved, saved.withSnapshot(run, saved.events))
        assertEquals(saved, saved.withSnapshot(active, saved.events))
        val next = row(4, 3).copy(location = "B02")
        val continued = saved.withReceipt(next)
        assertEquals(2L, continued.run?.batchAfter)
        assertEquals(containerProgress(catalog, listOf(next, receipt) + old), continued.progress)
        assertEquals(continued, continued.withSnapshot(active, saved.events))
        assertEquals(continued, continued.withReceipt(receipt))
        assertEquals(continued, continued.withReceipt(row(5, 3, "duplicate")))
        assertEquals(continued, continued.withReceipt(row(5, 4).copy(runId = "other")))
        val rejected = receipt.copy(status = "duplicate", pending = false)
        val synced = continued.withSnapshot(requireNotNull(continued.run), listOf(next, rejected) + old)
        assertEquals(2, synced.progress.collected.size)
        assertTrue(synced.progress.exceptions.isEmpty())
        assertEquals(1, synced.progress.locationCounts["B02"])
        assertEquals(synced, synced.withReceipt(receipt))
    }

    @Test
    fun aServerEchoOrAnEarlierRoomNotificationDoesNotAddAnotherCarton() {
        val catalog = ContainerCatalog(listOf(first.copy(receivedHere = true, location = "B02", reason = "damaged")))
        val run = ContainerRun("run", 7, 9, 4, 5, "test", "WH", location = "A01")
        val initial = ContainerWorkState(run = run, catalog = catalog, progress = containerProgress(catalog, emptyList()))
        val event = row(1, 1).copy(reason = "damaged", location = "B02")
        val saved = initial.withReceipt(event)
        val refreshed = initial.withSnapshot(requireNotNull(saved.run), listOf(event))
        assertEquals(saved, refreshed.withReceipt(event))
        assertEquals(1, saved.progress.exceptions.size)
        assertEquals(mapOf("B02" to 1), saved.progress.locationCounts)
        assertEquals(1, saved.progress.collected.size)
    }

    @Test
    fun crossOrderCaptureUploadsPhysicalEvidenceAndKeepsOtherMissingLabels() {
        val incoming = first.copy(plan = 3, label = "EXTRA", planned = false, inContainer = false)
        val original = first.copy(label = "MISSING")
        val elsewhere = first.copy(plan = 2, received = true, receivedHere = false, inContainer = false)
        val catalog = ContainerCatalog(listOf(original, elsewhere, incoming))
        val match = catalog.lookup(listOf("EXTRA"), emptyList())
        assertEquals(incoming, match?.checkedLabel(null, true, false))
        val event = row(1, 3).copy(raw = "EXTRA")
        val body = event.uploadBody()
        assertEquals("EXTRA", body.getValue("raw_code").jsonPrimitive.content)
        assertEquals("3", body.getValue("box_plan_id").jsonPrimitive.content)
        assertFalse(body.containsKey("order_id"))
        assertFalse(body.containsKey("purchase_id"))
        val progress = containerProgress(catalog, listOf(event))
        assertEquals(listOf(1L), progress.missing.map { it.plan })
        assertEquals(listOf(3L), progress.extra.map { it.plan })
        assertEquals(listOf(event), progress.upload)
        assertTrue(progress.review.isEmpty())
    }

    @Test
    fun physicalTotalsKeepOriginalShortagesAndDoNotDoubleCountServerEchoes() {
        val manifest = ContainerCatalog(
            listOf(
                first.copy(received = true, receivedHere = true),
                first.copy(plan = 2, label = "B"),
                ContainerBox(3, eligible = true),
                ContainerBox(4, received = true),
                ContainerBox(5, eligible = true),
            ),
        )
        val events = listOf(
            row(1, 1, "received").copy(pending = false),
            row(2, 1, "duplicate"),
            row(3, 3),
            row(4, 0, "review"),
            row(5, 0, "review"),
            row(6, 5, "received").copy(pending = false, photoPending = true),
        )
        val progress = containerProgress(manifest, events)
        assertEquals(listOf(1L, 3L, 5L), progress.collected.map { it.plan })
        assertEquals(listOf(2L), progress.missing.map { it.plan })
        assertEquals(2, progress.extra.size)
        assertEquals(1, progress.duplicateAttempts.size)
        assertTrue(progress.exceptions.isEmpty())
        assertEquals(2, progress.review.size)
        assertEquals(5, progress.upload.size)
    }

    @Test
    fun duplicateScanAndExceptionReceiptCountAsOneExceptionAndIncludeOtherDevicesOnlyOnce() {
        val original = first.copy(label = "X001", receivedHere = true, received = true, location = "A01")
        val replacement = first.copy(plan = 2, label = "X002")
        val attempt = row(1, 1, "duplicate").copy(raw = "X001")
        val receipt = row(2, 2).copy(raw = "X001", reason = "duplicate", source = attempt.id)
        val review = row(3, 4, "review").copy(reason = "damaged")
        val events = listOf(attempt, receipt, review)
        val local = containerProgress(ContainerCatalog(listOf(original, replacement)), events)
        assertEquals(listOf(2L), local.exceptions.map { it.plan })
        assertEquals(listOf(attempt), local.duplicateAttempts)
        assertTrue(attempt.id in local.linkedSources)
        assertEquals(2, local.locationCounts["A01"])
        val echo = replacement.copy(receivedHere = true, received = true, location = "A01", reason = receipt.reason)
        val remote = original.copy(plan = 3, label = "X003", location = "B02", reason = "damaged")
        val refreshed = containerProgress(ContainerCatalog(listOf(original, echo, remote)), events)
        assertEquals(listOf(2L, 3L), refreshed.exceptions.map { it.plan })
        assertEquals(mapOf("A01" to 2, "B02" to 1), refreshed.locationCounts)
    }

    @Test
    fun returningToScanPreservesDraftLocationAndQueue() {
        val run = ContainerRun("r", 7, 9, 11, 2, "device", "W", location = "A01", lastSeq = 1, draftJson = Json.encodeToString(ContainerDraft(1, "damaged")))
        val event = row(1, 1)
        for (tab in ContainerTab.entries) {
            val before = ContainerWorkState(run = run, editing = true, tab = tab, reference = event, events = listOf(event), moveTarget = "B02")
            val after = before.toScanner()
            assertTrue(after.active)
            assertEquals(ContainerTab.Scan, after.tab)
            assertFalse(after.editing)
            assertNull(after.reference)
            assertEquals("", after.moveTarget)
            assertEquals(run, after.run)
            assertEquals(listOf(event), after.events)
            assertTrue(run.needsSync())
        }
    }

    @Test
    fun onlyUnregisteredConflictsResumeInTheSameOpenCycle() {
        val run = ContainerRun("r", 7, 9, 11, 2, "device", "W", cycle = 3, ending = true, settled = true, lastSeq = 2)
        val info = InboundContainers(cycle = 3, warehouse = "W", status = "pending", items = listOf(InboundContainer(2)))
        assertTrue(run.canResumeRegistration(info))
        assertFalse(run.copy(token = "registered").canResumeRegistration(info))
        assertFalse(run.copy(finished = true).canResumeRegistration(info))
        assertFalse(run.copy(ending = false).canResumeRegistration(info))
        assertFalse(run.copy(settled = false).canResumeRegistration(info))
        assertFalse(run.canResumeRegistration(info.copy(items = listOf(InboundContainer(2, settled = true)))))
        assertFalse(run.canResumeRegistration(info.copy(items = listOf(InboundContainer(3)))))
        assertFalse(run.canResumeRegistration(info.copy(status = "completed")))
        assertFalse(run.canResumeRegistration(info.copy(cycle = 4)))
        assertFalse(run.canResumeRegistration(info.copy(warehouse = "OTHER")))
    }

    @Test
    fun lateDeviceStillUploadsButViewingAClosedContainerDoesNotOpenARun() {
        val run = ContainerRun("late", 7, 9, 11, 2, "device", "W")
        assertFalse(run.needsSync())
        assertTrue(run.copy(location = "A01").needsSync())
        assertFalse(run.copy(settled = true).needsSync())
        val late = run.copy(settled = true, lastSeq = 3, token = "token")
        assertTrue(late.needsSync())
        assertFalse(late.copy(finished = true).needsSync())
    }

    @Test
    fun unknownLinkedToAcceptedExceptionIsOnlyCountedOnce() {
        val source = row(1, 0, "review")
        val linked = row(2, 1, "received").copy(source = source.id, reason = "unrecognized")
        val accepted = containerProgress(ContainerCatalog(listOf(first)), listOf(source, linked))
        assertTrue(accepted.review.isEmpty())
        assertEquals(1, accepted.collected.size)
        assertEquals(1, accepted.exceptions.size)
        val rejected = containerProgress(ContainerCatalog(listOf(first)), listOf(source, linked.copy(status = "review")))
        assertTrue(rejected.collected.isEmpty())
        assertEquals(2, rejected.review.size)
    }

    @Test
    fun draftResumesAtFirstMissingAction() {
        val blank = ContainerDraft(1, "", "X001", "source")
        val first = ContainerPhoto("1", "first", "a", 100)
        val current = ContainerPhoto("2", "current", "b", 100)
        assertEquals(ExceptionStep.Reason, blank.step)
        val duplicate = blank.copy(reason = "duplicate")
        assertEquals(ExceptionStep.Link, duplicate.copy(source = "").step)
        assertEquals(ExceptionStep.First, duplicate.step)
        assertEquals(ExceptionStep.Current, duplicate.copy(photos = listOf(first)).step)
        assertEquals(ExceptionStep.Current, duplicate.copy(photos = listOf(first, current.copy(sha256 = "a"))).step)
        val ready = duplicate.copy(photos = listOf(first, current))
        assertEquals(ExceptionStep.Location, Json.decodeFromString<ContainerDraft>(Json.encodeToString(ready)).step)
        assertEquals(ExceptionStep.Confirm, ready.copy(location = "A01").step)
        for (reason in listOf("damaged", "unrecognized")) {
            val single = ContainerDraft(1, reason)
            assertEquals(ExceptionStep.Current, single.step)
            val taken = single.copy(photos = listOf(current))
            assertEquals(ExceptionStep.Location, taken.step)
            assertEquals(ExceptionStep.Confirm, taken.copy(location = "A01").step)
        }
    }

    @Test
    fun evidenceAndLocationAreRequiredAndRetryUsesTheSamePayload() {
        val photo = ContainerPhoto("1", "current", "a", 100)
        val draft = ContainerDraft(2, "duplicate", "bad", "src", "A01", listOf(photo))
        assertFalse(draft.complete)
        assertFalse(draft.copy(photos = draft.photos + photo.copy(role = "first")).complete)
        val complete = draft.copy(photos = draft.photos + photo.copy(id = "2", role = "first", sha256 = "b"))
        assertTrue(complete.complete)
        assertFalse(complete.copy(source = "").complete)
        assertFalse(complete.copy(location = "").complete)
        assertTrue(draft.copy(reason = "damaged", source = "").complete)
        assertTrue(draft.copy(reason = "unrecognized").complete)
        val event = row(1, 2).copy(reason = complete.reason, source = complete.source, raw = complete.raw, photosJson = Json.encodeToString(complete.photos))
        val payload = event.uploadBody()
        assertEquals("bad", payload.getValue("raw_code").jsonPrimitive.content)
        assertEquals("src", payload.getValue("source_event_id").jsonPrimitive.content)
        assertEquals("2", payload.getValue("box_plan_id").jsonPrimitive.content)
        assertEquals(payload, event.copy().uploadBody())
    }
}

@RunWith(RobolectricTestRunner::class)
class ContainerQueueTest {
    private suspend fun FscmDatabase.useQueue(block: suspend (FscmDatabase) -> Unit) {
        try {
            block(this)
        } finally {
            close()
        }
    }

    @Test
    fun editableBinSurvivesRestartAndOnlyPublishesRetainedScansWithoutGaps() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val name = "edit-bin-" + java.util.UUID.randomUUID()
        fun open() = Room.databaseBuilder(context, FscmDatabase::class.java, name).allowMainThreadQueries().build()
        try {
            open().useQueue { db ->
                val dao = db.containerInbound()
                dao.create(ContainerRun("run", 7, 9, 11, 2, "device", "W", lastSeq = 5, location = "A01", batchAfter = 1))
                dao.add(row(1, 1).copy(location = "PREVIOUS"))
                for (seq in 2L..5L) dao.add(row(seq, seq).copy(delivery = "bin"))
                assertEquals(listOf("e1"), dao.unsent("run").map { it.id })
                assertFalse(dao.discardScan("run", "e1"))
                assertFalse(dao.discardScan("other", "e3"))
            }
            open().useQueue { db ->
                val dao = db.containerInbound()
                assertTrue(dao.discardScan("run", "e3"))
                assertFalse(dao.discardScan("run", "e3"))
                assertEquals(4L, dao.run("run")?.lastSeq)
                assertEquals(listOf("e1", "e2", "e4", "e5"), dao.snapshot("run").asReversed().map { it.id })
                assertEquals((1L..4L).toList(), dao.snapshot("run").asReversed().map { it.seq })
                assertTrue(dao.discardScan("run", "e5"))
                dao.locate("run", "")
                assertEquals("", dao.run("run")?.location)
                assertEquals(3L, dao.run("run")?.batchAfter)
                assertFalse(dao.discardScan("run", "e4"))
                dao.locate("run", "B01")
                dao.add(row(4, 3).copy(id = "rescan", location = "B01", delivery = "bin"))
                dao.advance("run", 4)
                assertEquals(listOf("PREVIOUS", "A01", "A01"), dao.unsent("run").map { it.location })
                dao.locate("run", "C01")
                val submitted = dao.unsent("run")
                assertEquals(listOf("PREVIOUS", "A01", "A01", "B01"), submitted.map { it.location })
                assertEquals((1L..4L).toList(), submitted.map { it.seq })
                assertEquals(4L, dao.run("run")?.batchAfter)
                dao.delivery("rescan", "queued")
                assertFalse(dao.discardScan("run", "rescan"))
                dao.ack("rescan", "received", 3, "", "", "", false, "")
                assertFalse(dao.discardScan("run", "rescan"))
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun routingKeepsOpenBinsPrivateAndDeletableOnBothOrders() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        Room.inMemoryDatabaseBuilder(context, FscmDatabase::class.java).allowMainThreadQueries().build().useQueue { db ->
            val dao = db.containerInbound()
            val source = ContainerRun("run", 7, 9, 11, 2, "device", "W", lastSeq = 2, location = "A01", batchAfter = 1)
            val target = source.copy(id = "target", sessionId = 12, lastSeq = 1, batchAfter = 0, location = "B01")
            dao.create(source)
            dao.create(target)
            val routed = row(1, 5)
            val open = row(2, 6).copy(delivery = "bin")
            val other = row(1, 7).copy(runId = target.id, id = "other", delivery = "bin", location = target.location)
            listOf(routed, open, other).forEach { dao.add(it) }
            val tail = dao.snapshot(source.id).unsentTail()
            assertEquals(listOf(routed, open), tail)
            assertFalse(open.mayFindOwner())
            val dest = OfflineDestination(target.sessionId, target.cycle, target.containerId, routed.plan)
            assertEquals(setOf(target.id), db.routeOfflineTail(source, tail, mapOf(routed.id to dest)))
            assertTrue(dao.unsent(source.id).isEmpty())
            assertEquals(1L, dao.unsent(target.id).single().seq)
            assertEquals(2L, dao.event(other.id)?.seq)
            assertTrue(dao.discardScan(source.id, open.id))
            assertTrue(dao.discardScan(target.id, other.id))
            assertEquals(0L, dao.run(source.id)?.lastSeq)
            assertEquals(routed.id, dao.snapshot(target.id).single().id)
        }
    }

    @Test
    fun deletionCannotChangeReleasedRowsOrReferencedEvidence() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        Room.inMemoryDatabaseBuilder(context, FscmDatabase::class.java).allowMainThreadQueries().build().useQueue { db ->
            val dao = db.containerInbound()
            dao.create(ContainerRun("run", 7, 9, 11, 2, "device", "W", lastSeq = 2, location = "A01"))
            dao.add(row(1, 1).copy(delivery = "bin"))
            dao.add(row(2, 1, "duplicate").copy(delivery = "bin"))
            dao.draft("run", Json.encodeToString(ContainerDraft(2, "duplicate", source = "e2")))
            assertFalse(dao.discardScan("run", "e2"))
            dao.draft("run", "")
            dao.releaseBin("run")
            assertFalse(dao.discardScan("run", "e1"))
            assertEquals(listOf("e1", "e2"), dao.unsent("run").map { it.id })
        }
    }

    @Test
    fun repeatQueueSurvivesRestartAndOnlyClearsOnCompleteReceipt() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val name = "repeat-" + java.util.UUID.randomUUID()
        fun open() = Room.databaseBuilder(context, FscmDatabase::class.java, name)
            .allowMainThreadQueries().addMigrations(CONTAINER_MIGRATION_27_28, CONTAINER_MIGRATION_28_29).build()
        suspend fun withDatabase(action: suspend (FscmDatabase) -> Unit) {
            val db = open()
            try {
                action(db)
            } finally {
                db.close()
            }
        }
        val run = ContainerRun("run", 7, 9, 11, 2, "device", "W", lastSeq = 1)
        val rows = listOf("a", "b").map { ContainerScanRepeat(it, run.id, "e1", "2026-12-17T05:01:00Z") }
        try {
            withDatabase { db ->
                val dao = db.containerInbound()
                dao.create(run)
                dao.add(row(1, 0, "review"))
                val sql = db.openHelper.writableDatabase
                sql.execSQL("DROP TABLE container_scan_repeats")
                sql.execSQL("DROP INDEX index_container_events_originalRun")
                sql.execSQL("ALTER TABLE container_events DROP COLUMN keepCrossOrder")
                sql.execSQL("ALTER TABLE container_events DROP COLUMN originalRun")
                sql.execSQL("ALTER TABLE container_events DROP COLUMN originalSeq")
                sql.version = 27
            }
            withDatabase { db ->
                val dao = db.containerInbound()
                for (repeat in rows) dao.saveRepeat(repeat)
                assertTrue(dao.readyRepeats(run.id).isEmpty())
                assertEquals(1, dao.pending(run.id).size)
                dao.ack("e1", "received", 77, "", "", "", false, "")
                dao.finish(run.id, true)
                assertTrue(runCatching { dao.deliverRepeats(run) { listOf("a") } }.exceptionOrNull() is IOException)
            }
            withDatabase { db ->
                val dao = db.containerInbound()
                val closed = requireNotNull(dao.run(run.id))
                assertFalse(closed.needsSync())
                assertEquals(1L, closed.lastSeq)
                assertEquals(rows, dao.readyRepeats(run.id))
                assertTrue(dao.readyRepeats("other").isEmpty())
                dao.deliverRepeats(closed) { it.map { item -> item.id }.reversed() }
                assertTrue(dao.readyRepeats(run.id).isEmpty())
                assertEquals(1, dao.snapshot(run.id).size)
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun savedOnCenterStillAwaitsBusinessResultAndPhotoAfterRestart() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val name = "inbox-" + java.util.UUID.randomUUID()
        fun open() = Room.databaseBuilder(context, FscmDatabase::class.java, name)
            .allowMainThreadQueries().addMigrations(CONTAINER_MIGRATION_26_27, CONTAINER_MIGRATION_27_28, CONTAINER_MIGRATION_28_29).build()
        suspend fun withOpenDatabase(action: suspend (FscmDatabase) -> Unit) {
            val database = open()
            try {
                action(database)
            } finally {
                database.close()
            }
        }
        try {
            withOpenDatabase { db ->
                val dao = db.containerInbound()
                dao.create(ContainerRun("run", 7, 9, 11, 2, "device", "W"))
                db.withTransaction {
                    for (i in 1L..1238) dao.add(row(i, i).copy(photoPending = i == 1L))
                    dao.advance("run", 1238L)
                }
                val sql = db.openHelper.writableDatabase
                sql.execSQL("ALTER TABLE container_events DROP COLUMN delivery")
                sql.execSQL("DROP INDEX index_container_events_originalRun")
                sql.execSQL("ALTER TABLE container_events DROP COLUMN keepCrossOrder")
                sql.execSQL("ALTER TABLE container_events DROP COLUMN originalRun")
                sql.execSQL("ALTER TABLE container_events DROP COLUMN originalSeq")
                sql.version = 26
            }
            withOpenDatabase { db ->
                val dao = db.containerInbound()
                var batches = 0
                while (true) {
                    val pending = dao.unsent("run")
                    if (pending.isEmpty()) break
                    db.withTransaction { pending.forEach { dao.delivery(it.id, "queued") } }
                    batches++
                }
                assertEquals(13, batches)
            }
            withOpenDatabase { db ->
                val dao = db.containerInbound()
                assertTrue(dao.unsent("run").isEmpty())
                assertEquals(100, dao.processing("run").size)
                assertEquals("e1", dao.pictures("run").single().id)
                val event = requireNotNull(dao.event("e2"))
                assertTrue(event.processing)
                assertFalse(event.waitingUpload)
                assertTrue(event.pending)
                dao.ack("e2", "duplicate", 2L, "A", "Worker", "", false, "")
                assertFalse(requireNotNull(dao.event("e2")).processing)
                assertEquals(1238L, requireNotNull(dao.run("run")).lastSeq)
            }
        } finally {
            context.deleteDatabase(name)
        }
        Unit
    }

    @Test
    fun upgradeAndReopenKeepSequencesDraftsAndPendingPhotosSeparate() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val name = "container-${java.util.UUID.randomUUID()}"
        fun open() = Room.databaseBuilder(context, FscmDatabase::class.java, name).allowMainThreadQueries()
            .addMigrations(CONTAINER_MIGRATION_24_25, CONTAINER_MIGRATION_25_26, CONTAINER_MIGRATION_26_27, CONTAINER_MIGRATION_27_28, CONTAINER_MIGRATION_28_29).build()
        suspend fun withDatabase(action: suspend (FscmDatabase) -> Unit) {
            val database = open()
            try {
                action(database)
            } finally {
                database.close()
            }
        }

        try {
            withDatabase { old ->
                old.localInboundDao().insertBatch(LocalInboundBatchEntity("legacy", 7, 9, 11, "A-01", 101))
                val sql = old.openHelper.writableDatabase
                sql.execSQL("DROP TABLE container_events")
                sql.execSQL("DROP TABLE container_runs")
                sql.version = 24
            }
            val draft = ContainerDraft(2, "damaged", photos = listOf(ContainerPhoto("1", "current", "digest", 108)))
            withDatabase { db ->
                assertNotNull(db.localInboundDao().batch("legacy"))
                val dao = db.containerInbound()
                dao.create(ContainerRun("run", 7, 9, 11, 2, "device", "W"))
                db.withTransaction {
                    for (seq in 1L..102L) {
                        dao.add(row(seq, seq).copy(photoPending = seq == 1L))
                        dao.advance("run", seq)
                    }
                }
                dao.locate("run", "A02")
                dao.draft("run", Json.encodeToString(draft))
                assertEquals(0, dao.end("run"))
                assertNull(dao.find(8, 9, 11, 2))
                assertNull(dao.first(7, 10, 1))
                assertEquals(100, dao.pending("run").size)
                assertTrue(dao.pictures("run").isEmpty())
                dao.ack("e1", "received", 1, "A01", "Worker", "", false, "")
                dao.ack("e2", "duplicate", 2, "B", "Other", "", false, "")
            }
            withDatabase { db ->
                val dao = db.containerInbound()
                val run = requireNotNull(dao.run("run"))
                assertEquals(102L, run.lastSeq)
                val counts = db.localInboundDao().containerSummaries(7, 9).single()
                assertEquals(101, counts.collected)
                assertEquals(101, counts.pending)
                assertEquals(100, counts.extra)
                assertFalse(counts.ready)
                assertEquals("A02", run.location)
                assertEquals(draft, run.draft)
                assertEquals(3L, dao.pending("run").first().seq)
                assertEquals("e1", dao.pictures("run").single().id)
                assertNull(dao.first(7, 9, 2))
                assertEquals("B", dao.event("e2")?.firstLocation)
                assertEquals(102, dao.events("run").first().size)
                assertEquals(0, dao.replaceDraft("run", "", ""))
                assertEquals(draft, dao.run("run")?.draft)
                assertEquals(1, dao.replaceDraft("run", run.draftJson, ""))
                assertEquals(0, dao.replaceDraft("run", run.draftJson, run.draftJson))
                dao.ack("e3", "review", 3, "", "", "", true, "check")
                assertEquals(listOf("e3"), dao.openReviews("run").map { it.id })
                dao.resolveReview("other", "e3")
                assertEquals("review", dao.event("e3")?.status)
                dao.resolveReview("run", "e3")
                assertTrue(dao.openReviews("run").isEmpty())
                assertEquals("resolved", dao.event("e3")?.status)
                assertFalse(requireNotNull(dao.event("e3")).accepted)
                assertEquals(1, dao.end("run"))
                assertEquals(0, dao.end("run"))
                dao.create(ContainerRun("reopened", 7, 9, 11, 2, "device", "W", cycle = 1))
                assertEquals("reopened", dao.find(7, 9, 11, 2, 1)?.id)
                val blocked = ContainerRun("blocked", 7, 9, 11, 2, "device", "W", cycle = 2, location = "A01", lastSeq = 1, ending = true, settled = true)
                dao.create(blocked)
                val pending = row(1, 1, "review").copy(id = "pending", runId = blocked.id)
                dao.add(pending)
                assertEquals(1, dao.resumeRejectedRegistration(blocked.id))
                assertEquals(blocked.copy(ending = false, settled = false), dao.run(blocked.id))
                assertEquals(listOf(pending), dao.pending(blocked.id))
                assertEquals(0, dao.resumeRejectedRegistration(blocked.id))
                assertEquals(0, dao.resumeRejectedRegistration("run"))
                assertNull(dao.first(7, 9, 1, 11, 1))
                assertEquals("e1", dao.first(7, 9, 1, 11, 0)?.id)
                dao.photosSaved("e1")
                assertTrue(dao.pictures("run").isEmpty())
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}
