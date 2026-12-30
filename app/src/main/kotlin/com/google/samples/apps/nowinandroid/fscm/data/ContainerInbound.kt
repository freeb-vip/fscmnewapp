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

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.UUID

@Serializable
data class InboundContainer(
    @SerialName("container_id") val id: Long,
    @SerialName("container_no") val number: String = "",
    @SerialName("planned_count") val planned: Int = 0,
    val settled: Boolean = false,
)

@Serializable
data class InboundContainers(
    @SerialName("inbound_cycle") val cycle: Long = 0,
    @SerialName("warehouse_code") val warehouse: String = "",
    @SerialName("order_code") val order: String = "",
    val status: String = "",
    val items: List<InboundContainer> = emptyList(),
)

@Serializable
data class ContainerBox(
    @SerialName("box_plan_id") val plan: Long,
    @SerialName("box_uid") val uid: String = "",
    @SerialName("box_no") val number: String = "",
    @SerialName("label_code") val label: String = "",
    @SerialName("sku_code") val sku: String = "",
    @SerialName("product_code") val product: String = "",
    @SerialName("product_name") val name: String = "",
    @SerialName("supplier_order_id") val supplierOrder: Long = 0,
    @SerialName("supplier_code") val supplier: String = "",
    @SerialName("location_code") val location: String = "",
    @SerialName("scanned_at") val scannedAt: String = "",
    @SerialName("received_here") val receivedHere: Boolean = false,
    @SerialName("in_container") val inContainer: Boolean = false,
    @SerialName("is_mixed") val mixed: Boolean = false,
    val operator: String = "",
    val quantity: Int = 0,
    val planned: Boolean = false,
    val eligible: Boolean = false,
    @SerialName("exception_eligible") val exceptionEligible: Boolean = eligible,
    val received: Boolean = false,
    val unplanned: Boolean = false,
    val reason: String = "",
) {
    val code: String get() = label.ifBlank { number.ifBlank { uid } }

    fun priority(reference: ContainerBox?): Int {
        if (reference == null || sku.isBlank() || mixed || reference.mixed || sku != reference.sku || quantity <= 0 || quantity != reference.quantity) return 2
        val sameOrder = if (supplierOrder > 0 && reference.supplierOrder > 0) supplierOrder == reference.supplierOrder else supplier.isNotBlank() && supplier == reference.supplier
        return if (sameOrder) 0 else 1
    }
}

@Serializable
data class ContainerPhoto(val id: String, val role: String, val sha256: String, val size: Long)

enum class ExceptionStep { Reason, Link, First, Current, Location, Confirm }

@Serializable
data class ContainerDraft(
    val plan: Long,
    val reason: String,
    val raw: String = "",
    val source: String = "",
    val location: String = "",
    val photos: List<ContainerPhoto> = emptyList(),
) {
    // Derive the next action from persisted evidence so a reopened draft cannot skip a step.
    val step: ExceptionStep
        get() {
            val first = photos.find { it.role == "first" }
            val current = photos.find { it.role == "current" }
            return when {
                reason != "duplicate" && reason != "damaged" && reason != "unrecognized" -> ExceptionStep.Reason
                reason == "duplicate" && source.isBlank() -> ExceptionStep.Link
                reason == "duplicate" && first == null -> ExceptionStep.First
                current == null || reason == "duplicate" && first?.sha256 == current.sha256 -> ExceptionStep.Current
                location.isBlank() -> ExceptionStep.Location
                else -> ExceptionStep.Confirm
            }
        }

    val complete: Boolean get() = step == ExceptionStep.Confirm
}

@Entity(tableName = "container_runs", indices = [Index(value = ["userId", "namespaceId", "sessionId", "containerId", "cycle"], unique = true)])
data class ContainerRun(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val userId: Long,
    val namespaceId: Long,
    val sessionId: Long,
    val containerId: Long,
    val device: String,
    val warehouse: String,
    val cycle: Long = 0,
    val token: String = "",
    val location: String = "",
    val lastSeq: Long = 0,
    val batchAfter: Long = 0,
    val ending: Boolean = false,
    val finished: Boolean = false,
    val settled: Boolean = false,
    val draftJson: String = "",
) {
    val draft: ContainerDraft? get() = if (draftJson.isEmpty()) null else Json.decodeFromString(draftJson)
    val path: String get() = "mobile/app/inbound/sessions/$sessionId"
    val headers: Map<String, String> get() = inboundScopeHeaders(userId, namespaceId)
}

@Entity(
    tableName = "container_events",
    indices = [Index(value = ["runId", "seq"], unique = true), Index(value = ["userId", "namespaceId", "plan"]), Index(value = ["runId", "pending"]), Index(value = ["originalRun"])],
)
data class ContainerEvent(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val runId: String,
    val userId: Long,
    val namespaceId: Long,
    val seq: Long,
    val raw: String,
    val plan: Long,
    val location: String,
    val at: String,
    val operator: String,
    val status: String,
    val unplanned: Boolean,
    val reason: String = "",
    val source: String = "",
    val photosJson: String = "",
    val photoPending: Boolean = false,
    val pending: Boolean = true,
    val firstLocation: String = "",
    val firstOperator: String = "",
    val firstAt: String = "",
    val message: String = "",
    val moveJson: String = "",
    @ColumnInfo(defaultValue = "''") val delivery: String = "",
    @ColumnInfo(defaultValue = "0") val keepCrossOrder: Boolean = false,
    @ColumnInfo(defaultValue = "''") val originalRun: String = "",
    @ColumnInfo(defaultValue = "0") val originalSeq: Long = 0,
) {
    val photos: List<ContainerPhoto> get() = if (photosJson.isEmpty()) emptyList() else Json.decodeFromString(photosJson)
    val move: ContainerMove? get() = if (moveJson.isEmpty()) null else Json.decodeFromString(moveJson)

    // 'bin' has never been handed to either transport, even after a restart.
    val editableScan: Boolean get() = pending && delivery == "bin" && moveJson.isEmpty() &&
        reason.isBlank() && source.isBlank() && photosJson.isEmpty() && !photoPending

    val processing: Boolean get() = pending && (delivery == "queued" || delivery == "blocked")
    val waitingUpload: Boolean get() = pending && !processing || photoPending
    val accepted: Boolean get() = status == "received" || status == "local"
    val needsSupervisor: Boolean get() = status == "review" && plan > 0 && reason.isBlank() && moveJson.isEmpty()
    val canReportSecond: Boolean get() = status == "duplicate" && reason.isBlank() && source.isBlank() &&
        plan > 0 && location.isNotBlank() && raw.isNotBlank() && moveJson.isEmpty()

    fun secondReport(sequence: Long): ContainerEvent {
        check(canReportSecond && sequence > seq)
        return ContainerEvent(
            runId = runId, userId = userId, namespaceId = namespaceId, seq = sequence,
            raw = raw, plan = plan, location = location, at = at, operator = operator,
            status = "review", unplanned = true, source = id, firstLocation = firstLocation,
        )
    }

    val canPickBox: Boolean get() = reason.isBlank() && moveJson.isEmpty() && (status == "duplicate" || status == "review" && !needsSupervisor)
}

@Serializable
data class ContainerMove(
    @SerialName("from_location") val from: String,
    @SerialName("receipt_ids") val receipts: List<String>,
)

// Keep receipt IDs, evidence and upload payloads immutable. Replay moves in run order.
internal fun List<ContainerEvent>.currentReceipts(): List<ContainerEvent> {
    val byId = filter { it.accepted }.associateByTo(linkedMapOf()) { it.id }
    filter { it.status == "moving" || it.status == "moved" }.sortedBy { it.seq }.forEach { action ->
        val move = requireNotNull(action.move)
        if (move.receipts.all { byId[it]?.location == move.from }) {
            move.receipts.forEach { id -> byId[id] = byId.getValue(id).copy(location = action.location, seq = action.seq) }
        }
    }
    return byId.values.toList()
}

data class ContainerSummary(
    val sessionId: Long,
    val collected: Int,
    val received: Int,
    val extra: Int,
    val pending: Int,
    val review: Int,
    val ready: Boolean,
)

// The source is an immutable scan from this run, with the same raw code, operator
// and location. A repeat has its own time and identity, never a receipt sequence.
@Entity(tableName = "container_scan_repeats", indices = [Index(value = ["runId"])])
data class ContainerScanRepeat(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val runId: String,
    val source: String,
    val at: String,
)

@Dao
interface ContainerInboundDao {
    @Insert suspend fun create(run: ContainerRun)

    @Insert suspend fun add(event: ContainerEvent)

    @Query("SELECT * FROM container_runs WHERE id=:id")
    suspend fun run(id: String): ContainerRun?

    @Query("SELECT * FROM container_runs WHERE userId=:user AND namespaceId=:ns AND sessionId=:session AND containerId=:container AND cycle=:cycle")
    suspend fun find(user: Long, ns: Long, session: Long, container: Long, cycle: Long = 0): ContainerRun?

    @Query("SELECT * FROM container_runs WHERE userId=:user AND namespaceId=:ns")
    suspend fun all(user: Long, ns: Long): List<ContainerRun>

    @Query("SELECT * FROM container_runs WHERE id=:id")
    fun watch(id: String): Flow<ContainerRun?>

    @Query("SELECT * FROM container_events WHERE runId=:id ORDER BY seq DESC")
    fun events(id: String): Flow<List<ContainerEvent>>

    @Query(
        """SELECT COUNT(*) AS total, COALESCE(SUM(CASE WHEN pending=1 OR photoPending=1 THEN 1 ELSE 0 END),0) AS pending,
            (SELECT lastSeq FROM container_runs WHERE id=:id) AS lastSeq
            FROM container_events WHERE originalRun=:id""",
    )
    fun routed(id: String): Flow<OfflineRoutedSummary>

    @Query("SELECT EXISTS(SELECT 1 FROM container_events WHERE originalRun=:id)")
    suspend fun hasRouted(id: String): Boolean

    @Query("SELECT * FROM container_events WHERE runId=:id ORDER BY seq DESC")
    suspend fun snapshot(id: String): List<ContainerEvent>

    @Query("SELECT * FROM container_events WHERE runId=:id AND status IN ('moving','moved') ORDER BY seq DESC")
    suspend fun moves(id: String): List<ContainerEvent>

    // Only a locally queued tail can change runs. Never change an acknowledged sequence.
    @Query("UPDATE container_events SET runId=:target,seq=:next,originalRun=:sourceRun,originalSeq=seq,unplanned=0,plan=:plan WHERE runId=:sourceRun AND id=:event AND pending=1 AND delivery='' AND originalRun='' AND keepCrossOrder=0")
    suspend fun relocate(event: String, sourceRun: String, target: String, next: Long, plan: Long): Int

    @Query("UPDATE container_events SET seq=:next WHERE runId=:run AND id=:event AND pending=1 AND delivery IN ('','bin')")
    suspend fun compact(run: String, event: String, next: Long): Int

    @Query("UPDATE container_runs SET lastSeq=:last,batchAfter=:boundary,ending=CASE WHEN :last=0 AND token='' THEN 0 ELSE ending END WHERE id=:run")
    suspend fun resize(run: String, last: Long, boundary: Long)

    @Query("UPDATE container_scan_repeats SET runId=:target WHERE runId=:run AND source=:source")
    suspend fun relocateRepeats(run: String, source: String, target: String)

    @Query("SELECT EXISTS(SELECT 1 FROM container_events WHERE runId=:run AND pending=1 AND delivery='' AND originalRun='' AND keepCrossOrder=0 AND reason='' AND moveJson='' AND (unplanned=1 OR plan=0))")
    suspend fun hasUnassigned(run: String): Boolean

    @Query("SELECT * FROM container_events WHERE id=:id")
    suspend fun event(id: String): ContainerEvent?

    @Query("SELECT id FROM container_events WHERE runId=:id AND seq=:seq AND status='review' AND plan=0 AND reason='' AND raw=:raw AND location=:location")
    suspend fun unrecognizedSource(id: String, seq: Long, raw: String, location: String): String?

    @Insert suspend fun saveRepeat(row: ContainerScanRepeat)

    @Query("SELECT r.* FROM container_scan_repeats r JOIN container_events e ON e.id=r.source AND e.runId=r.runId WHERE r.runId=:run AND e.pending=0 ORDER BY r.rowid LIMIT 100")
    suspend fun readyRepeats(run: String): List<ContainerScanRepeat>

    @Query("DELETE FROM container_scan_repeats WHERE runId=:run AND id IN (:ids)")
    suspend fun acknowledgeRepeats(run: String, ids: List<String>)

    @Query("SELECT e.* FROM container_events e JOIN container_runs r ON e.runId=r.id WHERE e.userId=:user AND e.namespaceId=:ns AND e.plan=:plan AND e.status IN ('local','received') AND (r.sessionId<>:session OR r.cycle=:cycle) ORDER BY e.at LIMIT 1")
    suspend fun first(user: Long, ns: Long, plan: Long, session: Long = 0, cycle: Long = 0): ContainerEvent?

    @Query("SELECT EXISTS(SELECT 1 FROM container_events WHERE runId=:id AND source=:source AND (status IN ('local','received') OR reason=''))")
    suspend fun linked(id: String, source: String): Boolean

    // Older clients mistook a rejected registration for a settled container.
    @Query("UPDATE container_runs SET ending=0,settled=0 WHERE id=:id AND ending=1 AND settled=1 AND finished=0 AND token=''")
    suspend fun resumeRejectedRegistration(id: String): Int

    @Query("SELECT * FROM container_events WHERE runId=:id AND pending=1 ORDER BY seq LIMIT 100")
    suspend fun pending(id: String): List<ContainerEvent>

    @Query("SELECT * FROM container_events WHERE runId=:id AND pending=1 AND delivery='' ORDER BY seq LIMIT 100")
    suspend fun unsent(id: String): List<ContainerEvent>

    @Query("SELECT * FROM container_events WHERE runId=:id AND pending=1 AND delivery IN ('queued','blocked') ORDER BY seq LIMIT 100")
    suspend fun processing(id: String): List<ContainerEvent>

    @Query("UPDATE container_events SET delivery=:state WHERE id=:id AND pending=1")
    suspend fun delivery(id: String, state: String)

    @Query("SELECT * FROM container_events WHERE runId=:id AND (pending=0 OR delivery IN ('queued','blocked')) AND photoPending=1 ORDER BY seq")
    suspend fun pictures(id: String): List<ContainerEvent>

    @Query("UPDATE container_events SET delivery='' WHERE runId=:id AND pending=1 AND delivery='bin'")
    suspend fun releaseBin(id: String): Int

    @Query("UPDATE container_runs SET location=:location, batchAfter=lastSeq WHERE id=:id AND ending=0 AND settled=0 AND finished=0")
    suspend fun switchBin(id: String, location: String): Int

    // Scanning the next code (even the same code) and tapping Done share one boundary.
    @Transaction
    suspend fun locate(id: String, location: String) {
        check(switchBin(id, location) == 1)
        releaseBin(id)
    }

    @Query("UPDATE container_runs SET location='' WHERE id=:id")
    suspend fun disarm(id: String)

    @Query("DELETE FROM container_events WHERE runId=:run AND id=:event AND pending=1 AND delivery='bin'")
    suspend fun removeLocalScan(run: String, event: String): Int

    @Query("UPDATE container_events SET seq=seq-1 WHERE runId=:run AND id=:event AND pending=1 AND delivery='bin'")
    suspend fun shiftLocalScan(run: String, event: String): Int

    @Query("SELECT EXISTS(SELECT 1 FROM container_scan_repeats WHERE runId=:run AND source=:event)")
    suspend fun hasRepeats(run: String, event: String): Boolean

    // Only the private, unsent tail can be edited. Compact in ascending order to
    // preserve the unique run/seq index and the center's contiguous sequence.
    @Transaction
    suspend fun discardScan(runId: String, eventId: String): Boolean {
        val active = run(runId) ?: return false
        val target = event(eventId) ?: return false
        if (active.ending || active.finished || active.settled || target.runId != runId ||
            !target.editableScan || target.seq <= active.batchAfter || target.seq > active.lastSeq ||
            active.draft?.source == eventId || linked(runId, eventId) || hasRepeats(runId, eventId)
        ) {
            return false
        }
        val later = snapshot(runId).takeWhile { it.seq > target.seq }.asReversed()
        if (later.size.toLong() != active.lastSeq - target.seq || later.any { !it.editableScan }) return false
        check(removeLocalScan(runId, eventId) == 1)
        later.forEach { check(shiftLocalScan(runId, it.id) == 1) }
        advance(runId, active.lastSeq - 1)
        return true
    }

    @Query("UPDATE container_runs SET draftJson=:draft WHERE id=:id AND draftJson=:expected AND ending=0 AND settled=0 AND finished=0")
    suspend fun replaceDraft(id: String, expected: String, draft: String): Int

    @Query("SELECT * FROM container_events WHERE runId=:id AND pending=0 AND status='review' AND reason='' AND moveJson='' ORDER BY seq")
    suspend fun openReviews(id: String): List<ContainerEvent>

    @Query("UPDATE container_events SET status='resolved' WHERE runId=:run AND id=:event AND status='review' AND pending=0 AND reason='' AND moveJson=''")
    suspend fun resolveReview(run: String, event: String)

    @Query("UPDATE container_runs SET draftJson=:draft WHERE id=:id")
    suspend fun draft(id: String, draft: String)

    @Query("UPDATE container_runs SET lastSeq=:seq WHERE id=:id")
    suspend fun advance(id: String, seq: Long)

    @Query("UPDATE container_runs SET token=:token, settled=:settled WHERE id=:id")
    suspend fun started(id: String, token: String, settled: Boolean)

    @Query("UPDATE container_runs SET ending=1 WHERE id=:id AND draftJson='' AND ending=0")
    suspend fun end(id: String): Int

    @Query("UPDATE container_runs SET finished=1,settled=:settled WHERE id=:id")
    suspend fun finish(id: String, settled: Boolean)

    @Query("UPDATE container_events SET photoPending=0 WHERE id=:id")
    suspend fun photosSaved(id: String)

    @Query("UPDATE container_events SET pending=0,delivery='',status=:status,plan=:plan,firstLocation=:location,firstOperator=:operator,firstAt=:at,unplanned=:unplanned,message=:message WHERE id=:id")
    suspend fun ack(id: String, status: String, plan: Long, location: String, operator: String, at: String, unplanned: Boolean, message: String)
}

internal val CONTAINER_MIGRATION_24_25 = object : Migration(24, 25) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS container_runs (id TEXT NOT NULL PRIMARY KEY, userId INTEGER NOT NULL, namespaceId INTEGER NOT NULL, sessionId INTEGER NOT NULL, containerId INTEGER NOT NULL, cycle INTEGER NOT NULL, device TEXT NOT NULL, warehouse TEXT NOT NULL, token TEXT NOT NULL, location TEXT NOT NULL, lastSeq INTEGER NOT NULL, ending INTEGER NOT NULL, finished INTEGER NOT NULL, settled INTEGER NOT NULL, draftJson TEXT NOT NULL)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_container_runs_userId_namespaceId_sessionId_containerId_cycle ON container_runs(userId,namespaceId,sessionId,containerId,cycle)")
        db.execSQL("CREATE TABLE IF NOT EXISTS container_events (id TEXT NOT NULL PRIMARY KEY, runId TEXT NOT NULL, userId INTEGER NOT NULL, namespaceId INTEGER NOT NULL, seq INTEGER NOT NULL, raw TEXT NOT NULL, plan INTEGER NOT NULL, location TEXT NOT NULL, at TEXT NOT NULL, operator TEXT NOT NULL, status TEXT NOT NULL, unplanned INTEGER NOT NULL, reason TEXT NOT NULL, source TEXT NOT NULL, photosJson TEXT NOT NULL, photoPending INTEGER NOT NULL, pending INTEGER NOT NULL, firstLocation TEXT NOT NULL, firstOperator TEXT NOT NULL, firstAt TEXT NOT NULL, message TEXT NOT NULL)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_container_events_runId_seq ON container_events(runId,seq)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_container_events_userId_namespaceId_plan ON container_events(userId,namespaceId,plan)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_container_events_runId_pending ON container_events(runId,pending)")
    }
}

internal val CONTAINER_MIGRATION_25_26 = object : Migration(25, 26) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE container_runs ADD COLUMN batchAfter INTEGER NOT NULL DEFAULT 0")
        db.execSQL("UPDATE container_runs SET batchAfter=lastSeq")
        db.execSQL("ALTER TABLE container_events ADD COLUMN moveJson TEXT NOT NULL DEFAULT ''")
    }
}

internal val CONTAINER_MIGRATION_26_27 = object : Migration(26, 27) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE container_events ADD COLUMN delivery TEXT NOT NULL DEFAULT ''")
    }
}

internal val CONTAINER_MIGRATION_27_28 = object : Migration(27, 28) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS container_scan_repeats (id TEXT NOT NULL PRIMARY KEY, runId TEXT NOT NULL, source TEXT NOT NULL, at TEXT NOT NULL)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_container_scan_repeats_runId ON container_scan_repeats(runId)")
    }
}

internal val CONTAINER_MIGRATION_28_29 = object : Migration(28, 29) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE container_events ADD COLUMN keepCrossOrder INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE container_events ADD COLUMN originalRun TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE container_events ADD COLUMN originalSeq INTEGER NOT NULL DEFAULT 0")
        db.execSQL("CREATE INDEX index_container_events_originalRun ON container_events(originalRun)")
    }
}
