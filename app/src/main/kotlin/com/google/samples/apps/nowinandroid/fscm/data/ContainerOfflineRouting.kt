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

import androidx.room.withTransaction

data class OfflineRoutedSummary(val total: Int = 0, val pending: Int = 0, val lastSeq: Long = 0)

internal data class OfflineDestination(val session: Long, val cycle: Long, val container: Long, val plan: Long)

// The server consumes contiguous run sequences. Only the undelivered tail may be
// compacted, and a repeat, move or evidence must never lose its source.
internal fun List<ContainerEvent>.unsentTail(): List<ContainerEvent> =
    sortedBy { it.seq }.takeLastWhile { it.pending && (it.delivery.isEmpty() || it.editableScan) }

internal fun ContainerEvent.mayFindOwner(): Boolean =
    pending && delivery.isEmpty() && !keepCrossOrder && originalRun.isBlank() && (unplanned || plan == 0L) &&
        reason.isEmpty() && source.isEmpty() && !photoPending && photosJson.isEmpty() && moveJson.isEmpty() &&
        raw.isNotBlank() && location.isNotBlank() && status in setOf("local", "review", "duplicate")

internal fun ContainerCatalog.offlineOwner(event: ContainerEvent, mapped: List<Long> = emptyList()): ContainerBox? {
    val raw = event.raw.trimScannerSuffix()
    val label = runCatching { parseBoxLabelQr(raw).labelCode }.getOrNull()
    val box = lookup(listOfNotNull(raw, label), mapped) ?: return null
    // The warehouse pool can also list cartons from other orders.
    return box.takeIf {
        (event.plan == 0L || it.plan == event.plan) && it.inContainer && it.planned && (it.eligible || it.received)
    }
}

internal suspend fun FscmDatabase.routeOfflineTail(
    source: ContainerRun,
    tail: List<ContainerEvent>,
    destinations: Map<String, OfflineDestination>,
): Set<String> = withTransaction {
    val dao = containerInbound()
    check(dao.run(source.id) == source && !source.settled && !source.finished)
    check(tail.isNotEmpty() && tail.last().seq == source.lastSeq)
    check(dao.snapshot(source.id).unsentTail().takeLast(tail.size) == tail)
    val referenced = tail.flatMap { it.move?.receipts.orEmpty() + it.source }.toSet() + source.draft?.source.orEmpty()
    val changed = mutableSetOf<String>()
    var removed = 0L
    var boundary = source.batchAfter
    for ((index, event) in tail.withIndex()) {
        check(event.userId == source.userId && event.namespaceId == source.namespaceId && event.runId == source.id)
        check(event.seq == tail.first().seq + index)
        val dest = destinations[event.id]?.takeIf { event.mayFindOwner() && event.id !in referenced }
        if (dest == null) {
            if (removed > 0) check(dao.compact(source.id, event.id, event.seq - removed) == 1)
            continue
        }
        check(dest.session != source.sessionId && dest.plan > 0 && (event.plan == 0L || event.plan == dest.plan))
        val target = dao.find(source.userId, source.namespaceId, dest.session, dest.container, dest.cycle)
            ?: ContainerRun(
                userId = source.userId,
                namespaceId = source.namespaceId,
                sessionId = dest.session,
                containerId = dest.container,
                cycle = dest.cycle,
                device = source.device,
                warehouse = source.warehouse,
            ).also { dao.create(it) }
        check(!target.ending && !target.finished && !target.settled && target.warehouse.equals(source.warehouse, true) && target.device == source.device)
        // Insert before an open bin. Released rows must never skip a sequence or seal editable scans.
        val staged = dao.snapshot(target.id).takeWhile { it.editableScan }
        for (scan in staged) check(dao.compact(target.id, scan.id, scan.seq + 1) == 1)
        val next = target.lastSeq + 1 - staged.size
        check(dao.relocate(event.id, source.id, target.id, next, dest.plan) == 1)
        dao.relocateRepeats(source.id, event.id, target.id)
        dao.advance(target.id, target.lastSeq + 1)
        changed += target.id
        removed++
        if (event.seq <= source.batchAfter) boundary--
    }
    if (removed > 0) dao.resize(source.id, source.lastSeq - removed, boundary)
    changed
}

internal val openInboundStates = setOf("pending", "in_progress", "processing")

internal fun ContainerRun.canAcceptOffline(info: InboundContainers): Boolean =
    info.cycle == cycle && info.warehouse.equals(warehouse, true) && info.status in openInboundStates &&
        info.items.any { it.id == containerId && !it.settled }
