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

import android.util.Log
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.time.Instant
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Entity(tableName = "local_inbound_sessions", primaryKeys = ["userId", "namespaceId", "sessionId"])
data class LocalInboundSessionEntity(
    val userId: Long = 0,
    val namespaceId: Long,
    val sessionId: Long,
    val sessionCode: String,
    val consolidationOrderCode: String = "",
    val consolidationOrderName: String = "",
    val warehouseCode: String = "",
    val warehouseName: String = "",
    val hasVirtualInbound: Boolean = false,
    val status: String = InboundSessionStatus.Active.value,
    val snapshotComplete: Boolean = false,
    val snapshotAt: Long = 0,
    val totalCount: Int = 0,
    val inboundedCount: Int = 0,
    val exceptionCount: Int = -1,
    val unassignedCount: Int = 0,
    val lastSyncAttemptAt: Long = 0,
    val lastSyncSuccessAt: Long = 0,
    val lastSyncError: String = "",
    val productCacheComplete: Boolean = false,
    val productCacheAt: Long = 0,
    val lastOpenedAt: Long = 0,
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "local_inbound_snapshots",
    primaryKeys = ["userId", "namespaceId", "sessionId", "boxPlanId"],
    indices = [Index(value = ["userId", "namespaceId", "sessionId", "labelCode"])],
)
data class LocalInboundSnapshotEntity(
    val userId: Long = 0,
    val namespaceId: Long,
    val sessionId: Long,
    val boxPlanId: Long,
    val labelCode: String,
    val boxNo: String,
    val boxUid: String,
    val status: String,
    val inboundStatus: String,
    val locationCode: String,
    val warehouseLocationId: Long = 0,
    val canScanRebind: Boolean = false,
    val receiptScanStatus: String = "",
    val exceptionReason: String = "",
    val remoteScannedBy: String = "",
    val remoteScannedAt: Long = 0,
    val eligible: Boolean,
    val snapshotAt: Long,
    val firstSkuCode: String = "",
    val firstSkuName: String = "",
    val firstProductCode: String = "",
    val firstProductName: String = "",
    val firstProductId: Long = 0,
    val isMixed: Boolean = false,
    @ColumnInfo(defaultValue = "0") val quantity: Int = 0,
)

@Entity(
    tableName = "local_inbound_batches",
    indices = [Index(value = ["userId", "namespaceId", "sessionId", "status", "createdAt"])],
)
data class LocalInboundBatchEntity(
    @PrimaryKey val id: String,
    val userId: Long = 0,
    val namespaceId: Long,
    val sessionId: Long,
    val locationCode: String,
    val warehouseLocationId: Long = 0,
    val locationName: String = "",
    val zoneName: String = "",
    val status: String = InboundBatchStatus.Draft.value,
    val createdAt: Long = System.currentTimeMillis(),
    val completedAt: Long = 0,
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "local_inbound_items",
    indices = [
        Index(value = ["batchId"]),
        Index(value = ["userId", "namespaceId", "labelCode"], unique = true),
        Index(value = ["userId", "namespaceId", "status", "scannedAt"]),
    ],
)
@Serializable
data class LocalInboundItemEntity(
    @PrimaryKey val requestId: String,
    val batchId: String,
    val userId: Long = 0,
    val namespaceId: Long,
    val sessionId: Long,
    val boxPlanId: Long,
    val labelCode: String,
    val rawCode: String,
    val localLocationCode: String,
    val localWarehouseLocationId: Long = 0,
    val remoteLocationCode: String = "",
    val remoteWarehouseLocationId: Long = 0,
    val status: String = InboundItemStatus.Draft.value,
    val errorCode: Int = 0,
    val errorMessage: String = "",
    val correctionRequestId: String = "",
    val scannedAt: Long = System.currentTimeMillis(),
    val syncedAt: Long = 0,
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "local_inbound_product_summaries",
    primaryKeys = ["userId", "namespaceId", "sessionId", "productId"],
    indices = [Index(value = ["userId", "namespaceId", "sessionId", "pendingBoxCount"])],
)
data class LocalInboundProductSummaryEntity(
    val userId: Long = 0,
    val namespaceId: Long,
    val sessionId: Long,
    val productId: Long,
    val productCode: String,
    val productName: String,
    val productImage: String,
    val skuCount: Int,
    val skuCodesJson: String = "[]",
    val boxPlanIdsJson: String = "[]",
    val totalBoxCount: Int,
    val inboundedBoxCount: Int,
    val pendingBoxCount: Int,
    val exceptionBoxCount: Int,
    val snapshotAt: Long,
)

enum class InboundSessionStatus(val value: String) {
    Active("active"),
    LocalCompletePendingSync("local_complete_pending_sync"),
    ConflictPending("conflict_pending"),
    Complete("complete"),
    Failed("failed"),
}

enum class InboundBatchStatus(val value: String) {
    Draft("draft"),
    Pending("pending"),
    Syncing("syncing"),
    Synced("synced"),
    ConflictPending("conflict_pending"),
    Failed("failed"),
}

enum class InboundItemStatus(val value: String) {
    Draft("draft"),
    Pending("pending"),
    Syncing("syncing"),
    Synced("synced"),
    ConflictPending("conflict_pending"),
    RemoteAccepted("remote_accepted"),
    RemoteOverridden("remote_overridden"),
    Rejected("rejected"),
}

data class InboundListTotals(
    val sessionId: Long,
    val total: Int = 0,
    val completed: Int = 0,
    val centerPending: Int = 0,
    val remaining: Int = 0,
    val exceptions: Int = 0,
    val virtual: Boolean = false,
    val rebindable: Int = 0,
    val local: Int = 0,
    val pending: Int = 0,
    val conflicts: Int = 0,
    val rejected: Int = 0,
)

@Dao
interface LocalInboundDao {
    // Keep both sides of the reconciliation, including local scans without a snapshot.
    // Join by the same exact label as calculateInboundProgress. Items are unique per scope and label.
    @Query(
        """
        WITH facts AS (
            SELECT s.sessionId, 1 AS isBox, s.eligible,
                UPPER(TRIM(s.locationCode)) IN ('', 'FSCM-VIRTUAL-INBOUND') AS missing,
                s.canScanRebind OR UPPER(TRIM(s.locationCode))='FSCM-VIRTUAL-INBOUND' AS virtualFlag,
                s.status='local_void' AS voided, i.requestId IS NOT NULL AS assigned, '' AS itemStatus
            FROM local_inbound_snapshots s
            LEFT JOIN local_inbound_items i ON i.userId=s.userId AND i.namespaceId=s.namespaceId
                AND i.sessionId=s.sessionId AND i.labelCode=s.labelCode AND i.status!='rejected'
            WHERE s.userId=:user AND s.namespaceId=:ns
            UNION ALL
            SELECT i.sessionId, 0, 0,
                UPPER(TRIM(COALESCE((
                    SELECT s.locationCode FROM local_inbound_snapshots s
                    WHERE s.userId=i.userId AND s.namespaceId=i.namespaceId
                        AND s.sessionId=i.sessionId AND s.labelCode=i.labelCode
                    ORDER BY s.boxNo LIMIT 1
                ), ''))) IN ('', 'FSCM-VIRTUAL-INBOUND'),
                0, 0, i.status!='rejected', i.status
            FROM local_inbound_items i WHERE i.userId=:user AND i.namespaceId=:ns
        )
        SELECT sessionId, SUM(isBox) AS total,
            SUM(isBox AND eligible AND NOT missing) AS completed,
            SUM(isBox AND eligible AND missing) AS centerPending,
            SUM(isBox AND eligible AND missing AND NOT assigned) AS remaining,
            SUM(isBox AND NOT eligible) AS exceptions,
            MAX(isBox AND virtualFlag) AS `virtual`,
            SUM(isBox AND eligible AND (virtualFlag OR voided)) AS rebindable,
            SUM(NOT isBox AND assigned AND missing) AS `local`,
            SUM(itemStatus IN ('draft','pending','syncing')) AS pending,
            SUM(itemStatus='conflict_pending') AS conflicts,
            SUM(itemStatus='rejected') AS rejected
        FROM facts GROUP BY sessionId
        """,
    )
    suspend fun listTotals(user: Long, ns: Long): List<InboundListTotals>

    @Query(
        """
        SELECT r.sessionId AS sessionId,
          COUNT(DISTINCT CASE WHEN e.status IN ('local','received') THEN e.plan END) AS collected,
          COUNT(DISTINCT CASE WHEN e.status='received' THEN e.plan END) AS received,
          COUNT(DISTINCT CASE WHEN e.status IN ('local','received') AND e.unplanned=1 THEN e.plan END) AS extra,
          SUM(CASE WHEN (e.pending=1 AND e.delivery NOT IN ('queued','blocked')) OR e.photoPending=1 THEN 1 ELSE 0 END) AS pending,
          SUM(CASE WHEN e.status='review' AND NOT EXISTS (
              SELECT 1 FROM container_events a WHERE a.runId=r.id AND a.source=e.id AND a.status IN ('local','received')
          ) THEN 1 ELSE 0 END) AS review,
          MIN(CASE WHEN c.cacheKey IS NOT NULL OR v.cacheKey IS NOT NULL THEN 1 ELSE 0 END) AS ready
        FROM container_runs r
        LEFT JOIN container_events e ON e.runId=r.id
        LEFT JOIN offline_cache c ON c.userId=r.userId AND c.namespaceId=r.namespaceId
          AND c.cacheKey='container-box:' || r.sessionId || ':' || r.containerId || ':' || r.cycle || ':'
        LEFT JOIN offline_cache v ON v.userId=r.userId AND v.namespaceId=r.namespaceId
          AND v.cacheKey='field-index:1:' || r.sessionId || ':' || r.containerId || ':' || r.cycle
        WHERE r.userId=:user AND r.namespaceId=:ns
          AND r.cycle=(SELECT MAX(cycle) FROM container_runs h WHERE h.userId=:user AND h.namespaceId=:ns AND h.sessionId=r.sessionId)
        GROUP BY r.sessionId
        """,
    )
    suspend fun containerSummaries(user: Long, ns: Long): List<ContainerSummary>

    @Query("DELETE FROM local_inbound_product_summaries WHERE userId = :userId AND namespaceId = :namespaceId AND sessionId NOT IN (SELECT DISTINCT sessionId FROM local_inbound_items WHERE userId = :userId AND namespaceId = :namespaceId AND status IN ('pending','syncing','conflict_pending','rejected','accept_remote_pending'))")
    suspend fun purgeProductCaches(userId: Long, namespaceId: Long)

    @Query("DELETE FROM local_inbound_snapshots WHERE userId = :userId AND namespaceId = :namespaceId AND sessionId NOT IN (SELECT DISTINCT sessionId FROM local_inbound_items WHERE userId = :userId AND namespaceId = :namespaceId AND status IN ('pending','syncing','conflict_pending','rejected','accept_remote_pending'))")
    suspend fun purgeSnapshots(userId: Long, namespaceId: Long)

    @Query("DELETE FROM local_inbound_batches WHERE userId = :userId AND namespaceId = :namespaceId AND sessionId NOT IN (SELECT DISTINCT sessionId FROM local_inbound_items WHERE userId = :userId AND namespaceId = :namespaceId AND status IN ('pending','syncing','conflict_pending','rejected','accept_remote_pending'))")
    suspend fun purgeBatches(userId: Long, namespaceId: Long)

    @Query("DELETE FROM local_inbound_sessions WHERE userId = :userId AND namespaceId = :namespaceId AND sessionId NOT IN (SELECT DISTINCT sessionId FROM local_inbound_items WHERE userId = :userId AND namespaceId = :namespaceId AND status IN ('pending','syncing','conflict_pending','rejected','accept_remote_pending'))")
    suspend fun purgeSessions(userId: Long, namespaceId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSession(entity: LocalInboundSessionEntity)

    @Query("SELECT * FROM local_inbound_sessions WHERE userId = :userId AND namespaceId = :namespaceId ORDER BY updatedAt DESC")
    suspend fun sessions(userId: Long, namespaceId: Long): List<LocalInboundSessionEntity>

    @Query(
        """SELECT sessionId FROM local_inbound_sessions
           WHERE userId=:userId AND namespaceId=:namespaceId
             AND (status IN ('conflict_pending','failed') OR (:offline AND status='active'))
           UNION SELECT sessionId FROM local_inbound_items
           WHERE userId=:userId AND namespaceId=:namespaceId AND status IN ('draft','conflict_pending','rejected')""",
    )
    suspend fun actionableSessionIds(userId: Long, namespaceId: Long, offline: Boolean): List<Long>

    @Query("SELECT * FROM local_inbound_sessions WHERE userId = :userId AND namespaceId = :namespaceId AND sessionId = :sessionId LIMIT 1")
    suspend fun session(userId: Long, namespaceId: Long, sessionId: Long): LocalInboundSessionEntity?

    @Query("SELECT * FROM local_inbound_sessions WHERE userId = :userId AND namespaceId = :namespaceId AND sessionId = :sessionId LIMIT 1")
    fun observeSession(userId: Long, namespaceId: Long, sessionId: Long): Flow<LocalInboundSessionEntity?>

    @Query(
        "UPDATE local_inbound_sessions SET lastOpenedAt = :openedAt, updatedAt = :openedAt WHERE userId = :userId AND namespaceId = :namespaceId AND sessionId = :sessionId",
    )
    suspend fun touchSession(userId: Long, namespaceId: Long, sessionId: Long, openedAt: Long = System.currentTimeMillis())

    @Query("DELETE FROM local_inbound_snapshots WHERE userId = :userId AND namespaceId = :namespaceId AND sessionId = :sessionId")
    suspend fun deleteSnapshots(userId: Long, namespaceId: Long, sessionId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSnapshots(rows: List<LocalInboundSnapshotEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSnapshot(row: LocalInboundSnapshotEntity)

    @Query(
        "SELECT * FROM local_inbound_snapshots WHERE userId = :userId AND namespaceId = :namespaceId AND sessionId = :sessionId ORDER BY boxNo, labelCode",
    )
    suspend fun snapshots(userId: Long, namespaceId: Long, sessionId: Long): List<LocalInboundSnapshotEntity>

    @Query("SELECT boxPlanId FROM local_inbound_snapshots WHERE userId=:user AND namespaceId=:ns AND sessionId=:session")
    suspend fun snapshotPlanIds(user: Long, ns: Long, session: Long): List<Long>

    @Query("SELECT * FROM local_inbound_snapshots WHERE userId = :userId AND namespaceId = :namespaceId AND sessionId = :sessionId AND (labelCode COLLATE NOCASE IN (:codes) OR boxNo COLLATE NOCASE IN (:codes) OR boxUid COLLATE NOCASE IN (:codes)) LIMIT 2")
    suspend fun scanCandidates(userId: Long, namespaceId: Long, sessionId: Long, codes: List<String>): List<LocalInboundSnapshotEntity>

    @Query(
        "SELECT * FROM local_inbound_snapshots WHERE userId = :userId AND namespaceId = :namespaceId AND sessionId = :sessionId ORDER BY boxNo, labelCode",
    )
    fun observeSnapshots(userId: Long, namespaceId: Long, sessionId: Long): Flow<List<LocalInboundSnapshotEntity>>

    @Query(
        "UPDATE local_inbound_snapshots SET locationCode = :locationCode, warehouseLocationId = :warehouseLocationId, snapshotAt = :updatedAt WHERE userId = :userId AND namespaceId = :namespaceId AND sessionId = :sessionId AND boxPlanId = :boxPlanId",
    )
    suspend fun updateSnapshotLocation(
        userId: Long,
        namespaceId: Long,
        sessionId: Long,
        boxPlanId: Long,
        locationCode: String,
        warehouseLocationId: Long,
        updatedAt: Long = System.currentTimeMillis(),
    )

    @Transaction
    suspend fun replaceSnapshots(
        session: LocalInboundSessionEntity,
        rows: List<LocalInboundSnapshotEntity>,
    ) {
        deleteSnapshots(session.userId, session.namespaceId, session.sessionId)
        if (rows.isNotEmpty()) insertSnapshots(rows)
        upsertSession(session)
    }

    @Insert
    suspend fun insertBatch(entity: LocalInboundBatchEntity)

    @Query(
        "SELECT * FROM local_inbound_batches WHERE userId = :userId AND namespaceId = :namespaceId AND sessionId = :sessionId AND status = 'draft' ORDER BY createdAt DESC LIMIT 1",
    )
    suspend fun draftBatch(userId: Long, namespaceId: Long, sessionId: Long): LocalInboundBatchEntity?

    @Query("SELECT * FROM local_inbound_batches WHERE id = :batchId LIMIT 1")
    suspend fun batch(batchId: String): LocalInboundBatchEntity?

    @Query(
        "UPDATE local_inbound_batches SET warehouseLocationId = :warehouseLocationId, locationCode = :locationCode, locationName = :locationName, zoneName = :zoneName, updatedAt = :updatedAt WHERE id = :batchId",
    )
    suspend fun updateBatchLocation(
        batchId: String,
        warehouseLocationId: Long,
        locationCode: String,
        locationName: String,
        zoneName: String,
        updatedAt: Long = System.currentTimeMillis(),
    )

    @Transaction
    suspend fun changeDraftLocation(
        batchId: String,
        userId: Long,
        namespaceId: Long,
        location: LocalWarehouseLocationEntity,
    ) {
        val draft = batch(batchId)
            ?.takeIf { it.userId == userId && it.namespaceId == namespaceId && it.status == InboundBatchStatus.Draft.value }
            ?: throw InboundClientException(InboundClientError.BatchNotFound)
        if (itemsForBatch(draft.id).any { it.status != InboundItemStatus.Draft.value }) {
            throw InboundClientException(InboundClientError.BatchNotFound)
        }
        updateBatchLocation(draft.id, location.locationId, location.code, location.name, location.zoneName)
        updateBatchItemsLocation(draft.id, location.locationId, location.code)
    }

    @Query(
        "SELECT * FROM local_inbound_batches WHERE userId = :userId AND namespaceId = :namespaceId AND sessionId = :sessionId ORDER BY createdAt DESC",
    )
    suspend fun batches(userId: Long, namespaceId: Long, sessionId: Long): List<LocalInboundBatchEntity>

    @Query("UPDATE local_inbound_batches SET status = :status, completedAt = :completedAt, updatedAt = :updatedAt WHERE id = :batchId")
    suspend fun updateBatchStatus(
        batchId: String,
        status: String,
        completedAt: Long,
        updatedAt: Long = System.currentTimeMillis(),
    )

    @Query("DELETE FROM local_inbound_batches WHERE id = :batchId AND status = 'draft'")
    suspend fun deleteDraftBatch(batchId: String)

    @Transaction
    suspend fun recordDraftBox(
        batch: LocalInboundBatchEntity,
        resolvedSnapshot: LocalInboundSnapshotEntity,
        rawCode: String,
        confirmedRebind: InboundRebindConfirmation?,
    ): LocalInboundItemEntity {
        val existing = itemForLabel(batch.userId, batch.namespaceId, resolvedSnapshot.labelCode)
        inboundScanRejection(batch, resolvedSnapshot, existing, false)?.let { throw it }
        // Do not remove the previous operation or create a new draft before explicit confirmation.
        requireInboundRebindConfirmation(batch, resolvedSnapshot, confirmedRebind, existing)
        if (existing != null) {
            deleteTerminalItemForLabel(batch.userId, batch.namespaceId, resolvedSnapshot.labelCode)
        }
        val item =
            LocalInboundItemEntity(
                requestId = UUID.randomUUID().toString(),
                batchId = batch.id,
                userId = batch.userId,
                namespaceId = batch.namespaceId,
                sessionId = batch.sessionId,
                boxPlanId = resolvedSnapshot.boxPlanId,
                labelCode = resolvedSnapshot.labelCode,
                rawCode = rawCode.trimScannerSuffix(),
                localLocationCode = batch.locationCode,
                localWarehouseLocationId = batch.warehouseLocationId,
            )
        insertItem(item)
        return item
    }

    @Insert
    suspend fun insertItem(entity: LocalInboundItemEntity)

    @Query("SELECT * FROM local_inbound_items WHERE batchId = :batchId ORDER BY scannedAt DESC")
    suspend fun itemsForBatch(batchId: String): List<LocalInboundItemEntity>

    @Query(
        "SELECT * FROM local_inbound_items WHERE userId = :userId AND namespaceId = :namespaceId AND sessionId = :sessionId ORDER BY scannedAt DESC",
    )
    suspend fun itemsForSession(userId: Long, namespaceId: Long, sessionId: Long): List<LocalInboundItemEntity>

    @Query("SELECT * FROM local_inbound_items WHERE userId = :userId AND namespaceId = :namespaceId AND labelCode = :labelCode LIMIT 1")
    suspend fun itemForLabel(userId: Long, namespaceId: Long, labelCode: String): LocalInboundItemEntity?

    @Query(
        "DELETE FROM local_inbound_items WHERE userId = :userId AND namespaceId = :namespaceId AND labelCode = :labelCode AND status IN ('synced', 'remote_accepted', 'remote_overridden')",
    )
    suspend fun deleteTerminalItemForLabel(userId: Long, namespaceId: Long, labelCode: String)

    @Query("SELECT * FROM local_inbound_items WHERE userId = :userId AND namespaceId = :namespaceId AND requestId = :requestId LIMIT 1")
    suspend fun item(userId: Long, namespaceId: Long, requestId: String): LocalInboundItemEntity?

    @Query(
        "SELECT * FROM local_inbound_items WHERE userId = :userId AND namespaceId = :namespaceId AND status IN ('pending', 'syncing', 'accept_remote_pending') ORDER BY scannedAt ASC",
    )
    suspend fun pendingItems(userId: Long, namespaceId: Long): List<LocalInboundItemEntity>

    @Query(
        "UPDATE local_inbound_items SET status = 'pending', errorCode = 0, errorMessage = '', updatedAt = :updatedAt WHERE userId = :userId AND namespaceId = :namespaceId AND sessionId = :sessionId AND status = 'rejected'",
    )
    suspend fun retryRejected(
        userId: Long,
        namespaceId: Long,
        sessionId: Long,
        updatedAt: Long = System.currentTimeMillis(),
    )

    @Query(
        "SELECT * FROM local_inbound_items WHERE userId = :userId AND namespaceId = :namespaceId AND sessionId = :sessionId AND status = 'conflict_pending' ORDER BY scannedAt ASC",
    )
    suspend fun conflicts(userId: Long, namespaceId: Long, sessionId: Long): List<LocalInboundItemEntity>

    @Query(
        "SELECT * FROM local_inbound_items WHERE userId = :userId AND namespaceId = :namespaceId AND sessionId = :sessionId AND status IN ('conflict_pending', 'rejected') ORDER BY scannedAt DESC",
    )
    suspend fun syncIssues(userId: Long, namespaceId: Long, sessionId: Long): List<LocalInboundItemEntity>

    @Query(
        "SELECT * FROM local_inbound_items WHERE userId = :userId AND namespaceId = :namespaceId AND sessionId = :sessionId AND status IN ('pending', 'syncing', 'conflict_pending', 'rejected', 'accept_remote_pending') ORDER BY scannedAt DESC",
    )
    suspend fun localSyncItems(userId: Long, namespaceId: Long, sessionId: Long): List<LocalInboundItemEntity>

    @Query(
        "SELECT * FROM local_inbound_items WHERE userId = :userId AND namespaceId = :namespaceId AND sessionId = :sessionId AND status IN ('pending', 'syncing', 'conflict_pending', 'rejected', 'accept_remote_pending') ORDER BY scannedAt DESC",
    )
    fun observeLocalSyncItems(userId: Long, namespaceId: Long, sessionId: Long): Flow<List<LocalInboundItemEntity>>

    @Query("SELECT * FROM local_inbound_items WHERE userId = :userId AND namespaceId = :namespaceId AND sessionId = :sessionId ORDER BY scannedAt DESC")
    fun observeCollectionItems(userId: Long, namespaceId: Long, sessionId: Long): Flow<List<LocalInboundItemEntity>>

    @Query(
        "SELECT * FROM local_inbound_items WHERE userId = :userId AND namespaceId = :namespaceId AND sessionId = :sessionId AND status IN ('pending', 'syncing', 'conflict_pending', 'rejected', 'accept_remote_pending') ORDER BY scannedAt ASC",
    )
    suspend fun reconcilableItems(userId: Long, namespaceId: Long, sessionId: Long): List<LocalInboundItemEntity>

    @Query(
        "UPDATE local_inbound_items SET status = :status, remoteLocationCode = :remoteLocationCode, remoteWarehouseLocationId = :remoteWarehouseLocationId, boxPlanId = :boxPlanId, errorCode = :errorCode, errorMessage = :errorMessage, syncedAt = :syncedAt, updatedAt = :updatedAt WHERE requestId = :requestId",
    )
    suspend fun updateItemResultRow(
        requestId: String,
        status: String,
        remoteLocationCode: String,
        remoteWarehouseLocationId: Long,
        boxPlanId: Long,
        errorCode: Int,
        errorMessage: String,
        syncedAt: Long,
        updatedAt: Long = System.currentTimeMillis(),
    )

    @Query("SELECT * FROM local_inbound_items WHERE requestId=:requestId")
    suspend fun findItemById(requestId: String): LocalInboundItemEntity?

    @Query("UPDATE auto_receipt_scan_items SET scanJson=:payload, ackJson=CASE WHEN :ack='' THEN ackJson ELSE :ack END, errorMessage='' WHERE requestId=:requestId AND crossOrder=0")
    suspend fun updateFrozenItem(requestId: String, payload: String, ack: String)

    @Transaction
    suspend fun updateItemResult(requestId: String, status: String, remoteLocationCode: String, remoteWarehouseLocationId: Long, boxPlanId: Long, errorCode: Int, errorMessage: String, syncedAt: Long, updatedAt: Long = System.currentTimeMillis(), ackJson: String = "") {
        updateItemResultRow(requestId, status, remoteLocationCode, remoteWarehouseLocationId, boxPlanId, errorCode, errorMessage, syncedAt, updatedAt)
        findItemById(requestId)?.let { updateFrozenItem(requestId, Json.encodeToString(it), ackJson) }
    }

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun freezeReceiptScan(row: AutoReceiptScanSnapshot)

    @Transaction
    suspend fun saveAcceptedLocation(item: LocalInboundItemEntity, ack: InboundScanAck) {
        updateItemResult(item.requestId, InboundItemStatus.RemoteAccepted.value, ack.locationCode, ack.locationId, item.boxPlanId, 0, "", System.currentTimeMillis(), ackJson = Json.encodeToString(ack))
        updateSnapshotLocation(item.userId, item.namespaceId, item.sessionId, item.boxPlanId, ack.locationCode, ack.locationId)
    }

    @Query(
        "UPDATE local_inbound_items SET localWarehouseLocationId = :warehouseLocationId, localLocationCode = :locationCode, updatedAt = :updatedAt WHERE requestId = :requestId",
    )
    suspend fun updateItemLocalLocation(
        requestId: String,
        warehouseLocationId: Long,
        locationCode: String,
        updatedAt: Long = System.currentTimeMillis(),
    )

    @Query(
        "UPDATE local_inbound_items SET localWarehouseLocationId = :warehouseLocationId, localLocationCode = :locationCode, updatedAt = :updatedAt WHERE batchId = :batchId",
    )
    suspend fun updateBatchItemsLocation(
        batchId: String,
        warehouseLocationId: Long,
        locationCode: String,
        updatedAt: Long = System.currentTimeMillis(),
    )

    @Query("UPDATE local_inbound_items SET correctionRequestId = :correctionRequestId, updatedAt = :updatedAt WHERE requestId = :requestId")
    suspend fun updateCorrectionRequest(
        requestId: String,
        correctionRequestId: String,
        updatedAt: Long = System.currentTimeMillis(),
    )

    @Query("DELETE FROM local_inbound_items WHERE batchId = :batchId AND status = 'draft'")
    suspend fun deleteDraftItems(batchId: String)

    @Query("DELETE FROM local_inbound_items WHERE requestId = :requestId AND status = 'draft'")
    suspend fun deleteDraftItem(requestId: String)

    @Query("UPDATE local_inbound_items SET status = 'pending', updatedAt = :updatedAt WHERE batchId = :batchId AND status = 'draft'")
    suspend fun queueDraftItems(batchId: String, updatedAt: Long = System.currentTimeMillis())

    @Query("SELECT COUNT(*) FROM local_inbound_items WHERE batchId = :batchId")
    suspend fun batchItemCount(batchId: String): Int

    @Transaction
    suspend fun finishBatch(batchId: String, completedAt: Long = System.currentTimeMillis()) {
        saveAutoReceiptIntent(batchId)
        queueDraftItems(batchId, completedAt)
        updateBatchStatus(batchId, InboundBatchStatus.Pending.value, completedAt, completedAt)
    }

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAutoReceiptIntent(intent: AutoReceiptIntentEntity)

    @Query("SELECT * FROM cross_order_scans WHERE userId=:user AND namespaceId=:namespace AND batchId=:batchId AND operation='inbound'")
    suspend fun crossOrderBatchItems(user: Long, namespace: Long, batchId: String): List<CrossOrderScanEntity>

    @Transaction
    suspend fun saveAutoReceiptIntent(batchId: String) {
        val batch = requireNotNull(batch(batchId))
        val refs = itemsForBatch(batchId).map { AutoReceiptScanRef(it.requestId) } +
            crossOrderBatchItems(batch.userId, batch.namespaceId, batchId).map { AutoReceiptScanRef(it.id, crossOrder = true) }
        insertAutoReceiptIntent(AutoReceiptIntentEntity(batchId, batch.userId, batch.namespaceId, batch.sessionId, Json.encodeToString(refs), System.currentTimeMillis()))
        itemsForBatch(batchId).forEach { item ->
            freezeReceiptScan(AutoReceiptScanSnapshot("$batchId:false:${item.requestId}", batchId, batch.userId, batch.namespaceId, batch.sessionId, item.requestId, false, Json.encodeToString(if (item.status == "draft") item.copy(status = "pending") else item)))
        }
        crossOrderBatchItems(batch.userId, batch.namespaceId, batchId).forEach { item ->
            freezeReceiptScan(AutoReceiptScanSnapshot("$batchId:true:${item.id}", batchId, batch.userId, batch.namespaceId, batch.sessionId, item.id, true, Json.encodeToString(item)))
        }
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProductSummaries(rows: List<LocalInboundProductSummaryEntity>)

    @Query(
        "DELETE FROM local_inbound_product_summaries WHERE userId = :userId AND namespaceId = :namespaceId AND sessionId = :sessionId",
    )
    suspend fun deleteProductSummaries(userId: Long, namespaceId: Long, sessionId: Long)

    @Query(
        "SELECT * FROM local_inbound_product_summaries WHERE userId = :userId AND namespaceId = :namespaceId AND sessionId = :sessionId ORDER BY pendingBoxCount DESC, productCode ASC",
    )
    suspend fun productSummaries(userId: Long, namespaceId: Long, sessionId: Long): List<LocalInboundProductSummaryEntity>

    @Query(
        "SELECT * FROM local_inbound_product_summaries WHERE userId = :userId AND namespaceId = :namespaceId AND sessionId = :sessionId ORDER BY pendingBoxCount DESC, productCode ASC",
    )
    fun observeProductSummaries(
        userId: Long,
        namespaceId: Long,
        sessionId: Long,
    ): Flow<List<LocalInboundProductSummaryEntity>>

    @Query(
        "UPDATE local_inbound_sessions SET productCacheComplete = 1, productCacheAt = :snapshotAt, updatedAt = :snapshotAt WHERE userId = :userId AND namespaceId = :namespaceId AND sessionId = :sessionId",
    )
    suspend fun markProductCacheComplete(userId: Long, namespaceId: Long, sessionId: Long, snapshotAt: Long)

    @Transaction
    suspend fun replaceProductSummaries(
        userId: Long,
        namespaceId: Long,
        sessionId: Long,
        rows: List<LocalInboundProductSummaryEntity>,
        snapshotAt: Long,
    ) {
        deleteProductSummaries(userId, namespaceId, sessionId)
        if (rows.isNotEmpty()) insertProductSummaries(rows)
        markProductCacheComplete(userId, namespaceId, sessionId, snapshotAt)
    }

    @Query("UPDATE OR IGNORE local_inbound_sessions SET userId = :userId WHERE userId = 0 AND namespaceId = :namespaceId")
    suspend fun adoptLegacySessions(userId: Long, namespaceId: Long)

    @Query("UPDATE OR IGNORE local_inbound_snapshots SET userId = :userId WHERE userId = 0 AND namespaceId = :namespaceId")
    suspend fun adoptLegacySnapshots(userId: Long, namespaceId: Long)

    @Query("UPDATE OR IGNORE local_inbound_batches SET userId = :userId WHERE userId = 0 AND namespaceId = :namespaceId")
    suspend fun adoptLegacyBatches(userId: Long, namespaceId: Long)

    @Query("UPDATE OR IGNORE local_inbound_items SET userId = :userId WHERE userId = 0 AND namespaceId = :namespaceId")
    suspend fun adoptLegacyItems(userId: Long, namespaceId: Long)
}

@Serializable
data class ReceivingInboundItem(
    val quantity: Int = 0,
    @SerialName("first_sku_code") val firstSkuCode: String = "",
    @SerialName("first_sku_name") val firstSkuName: String = "",
    @SerialName("first_product_code") val firstProductCode: String = "",
    @SerialName("first_product_name") val firstProductName: String = "",
    @SerialName("first_product_id") val firstProductId: Long = 0,
    @SerialName("is_mixed") val isMixed: Boolean = false,
    val id: Long = 0,
    @SerialName("box_plan_id") val boxPlanId: Long = id,
    @SerialName("box_no") val boxNo: String = "",
    @SerialName("label_code") val labelCode: String = "",
    @SerialName("box_uid") val boxUid: String = "",
    @SerialName("location_code") val locationCode: String = "",
    @SerialName("warehouse_location_id") val warehouseLocationId: Long = 0,
    @SerialName("can_scan_rebind") val canScanRebind: Boolean = false,
    @SerialName("virtual_recovery_required") val virtualRecoveryRequired: Boolean = false,
    @SerialName("recoverable_void") val recoverableVoid: Boolean = false,
    @SerialName("manual_received") val manualReceived: Boolean = false,
    val status: String = "",
    @SerialName("inbound_status") val inboundStatus: String = "",
    @SerialName("receipt_scan_status") val receiptScanStatus: String = "",
    @SerialName("exception_reason") val exceptionReason: String = "",
    @SerialName("scanned_by") val scannedBy: String = "",
    @SerialName("scanned_at") val scannedAt: String = "",
)

@Serializable
data class ReceivingInboundSummary(
    @SerialName("total_count") val totalCount: Int = 0,
    @SerialName("inbounded_count") val inboundedCount: Int = 0,
    @SerialName("pending_count") val pendingCount: Int = 0,
    @SerialName("exception_count") val exceptionCount: Int = 0,
    @SerialName("unassigned_count") val unassignedCount: Int = pendingCount,
)

@Serializable
internal data class ReceivingInboundProductSummary(
    @SerialName("product_id") val productId: Long = 0,
    @SerialName("product_code") val productCode: String = "",
    @SerialName("product_name") val productName: String = "",
    @SerialName("product_image") val productImage: String = "",
    @SerialName("sku_count") val skuCount: Int = 0,
    @SerialName("sku_codes") val skuCodes: List<String> = emptyList(),
    @SerialName("box_plan_ids") val boxPlanIds: List<Long> = emptyList(),
    @SerialName("total_box_count") val totalBoxCount: Int = 0,
    @SerialName("inbounded_box_count") val inboundedBoxCount: Int = 0,
    @SerialName("pending_box_count") val pendingBoxCount: Int = 0,
    @SerialName("exception_box_count") val exceptionBoxCount: Int = 0,
)

@Serializable
internal data class InboundProductPage(val items: List<ReceivingInboundProductSummary>, val total: Int)

// Never replace an offline cache with the first few pages of an interrupted download.
internal suspend fun loadInboundProductSummaries(
    userId: Long,
    namespaceId: Long,
    sessionId: Long,
    now: Long,
    fetch: suspend (Int) -> InboundProductPage,
): List<LocalInboundProductSummaryEntity> {
    val products = mutableMapOf<Long, LocalInboundProductSummaryEntity>()
    var page = 1
    var total: Int? = null
    do {
        val result = fetch(page++)
        if (total == null) total = result.total
        check(result.total == total && (result.items.isNotEmpty() || total == 0))
        for (item in result.items) {
            check(item.productId > 0 && item.productId !in products)
            products[item.productId] = LocalInboundProductSummaryEntity(
                userId = userId, namespaceId = namespaceId, sessionId = sessionId,
                productId = item.productId, productCode = item.productCode, productName = item.productName,
                productImage = item.productImage.trim(), skuCount = item.skuCount,
                skuCodesJson = Json.encodeToString(item.skuCodes), boxPlanIdsJson = Json.encodeToString(item.boxPlanIds),
                totalBoxCount = item.totalBoxCount, inboundedBoxCount = item.inboundedBoxCount,
                pendingBoxCount = item.pendingBoxCount, exceptionBoxCount = item.exceptionBoxCount, snapshotAt = now,
            )
        }
        check(products.size <= result.total)
    } while (products.size < result.total)
    return products.values.toList()
}

@Serializable
private data class ReceivingInboundPage(
    val data: List<ReceivingInboundItem> = emptyList(),
    val total: Int = 0,
    val page: Int = 1,
    val pageSize: Int = 200,
    val summary: ReceivingInboundSummary = ReceivingInboundSummary(),
    @SerialName("has_more") val hasMore: Boolean? = null,
)

@Serializable
private data class ReceivingInboundMutationResponse(
    @SerialName("scan_ack") val scanAck: InboundScanAck? = null,
    val result: String = "",
    val item: ReceivingInboundItem = ReceivingInboundItem(),
    val duplicate: Boolean = false,
    val replayed: Boolean = false,
)

@Serializable
private data class ReceivingInboundBatchItemResult(
    @SerialName("scan_ack") val scanAck: InboundScanAck? = null,
    @SerialName("request_id") val requestId: String = "",
    val status: String = "",
    val code: Int = 0,
    val message: String = "",
    val item: ReceivingInboundItem = ReceivingInboundItem(),
)

@Serializable
private data class ReceivingInboundBatchResponse(
    val items: List<ReceivingInboundBatchItemResult> = emptyList(),
    val summary: ReceivingInboundSummary = ReceivingInboundSummary(),
)

data class InboundSessionSummary(
    val sessionId: Long,
    val sessionCode: String,
    val consolidationOrderCode: String = "",
    val consolidationOrderName: String = "",
    val warehouseCode: String,
    val warehouseName: String,
    val remoteStatus: String,
    val totalCount: Int,
    val inboundedCount: Int,
    val localAssignedCount: Int,
    val remainingCount: Int,
    val centerPendingCount: Int,
    val pendingCount: Int,
    val conflictCount: Int,
    val rejectedCount: Int,
    val exceptionCount: Int,
    val hasVirtualInbound: Boolean = false,
    val rebindableCount: Int = 0,
    val lastSyncAt: Long,
    val snapshotComplete: Boolean,
    val locationCacheComplete: Boolean,
    val locationCacheRefreshedAt: Long,
    val productCacheComplete: Boolean,
    val productCacheAt: Long,
    val status: String,
    val containerSummary: ContainerSummary? = null,
    val deferredCount: Int = 0,
    val endedWithDeferrals: Boolean = false,
    val inboundAppHidden: Boolean = false,
)

data class InboundWorkspace(
    val summary: InboundSessionSummary,
    val draftBatch: LocalInboundBatchEntity?,
    val draftItems: List<LocalInboundItemEntity>,
    val draftBoxDetails: List<InboundDraftBoxDetail> = emptyList(),
    val conflicts: List<LocalInboundItemEntity>,
    val centerExceptions: List<LocalInboundSnapshotEntity> = emptyList(),
    val syncIssues: List<LocalInboundItemEntity> = emptyList(),
    val localSyncItems: List<LocalInboundItemEntity> = emptyList(),
    val pendingProducts: List<LocalInboundProductSummaryEntity> = emptyList(),
    val collectionItems: List<LocalInboundItemEntity> = emptyList(),
    val locationCache: WarehouseLocationCacheState = WarehouseLocationCacheState(),
    val snapshotItems: List<LocalInboundSnapshotEntity> = emptyList(),
)

internal fun LocalInboundSnapshotEntity.isPendingPhysicalInbound(): Boolean =
    eligible && locationCode.isBlankOrVirtualInboundLocation()

internal fun LocalInboundSnapshotEntity.isCompletedPhysicalInbound(): Boolean =
    eligible && !locationCode.isBlankOrVirtualInboundLocation()

private fun normalizeRemoteInboundStatus(value: String): String =
    when (value.trim().lowercase()) {
        "completed", "complete", "inbound_completed", "inbounded" -> InboundSessionStatus.Complete.value
        "cancelled", "canceled" -> "cancelled"
        "failed", "error" -> InboundSessionStatus.Failed.value
        "" -> ""
        else -> InboundSessionStatus.Active.value
    }

@Serializable
private data class InboundCompletionPreview(
    @SerialName("snapshot_hash") val snapshotHash: String = "",
    @SerialName("requires_confirmation") val requiresConfirmation: Boolean = false,
    @SerialName("can_auto_complete") val canAutoComplete: Boolean = false,
    val metrics: JsonObject = buildJsonObject {},
)

internal fun inboundCompletionRequest(snapshotHash: String, requestId: String, confirmExceptions: Boolean): JsonObject =
    buildJsonObject {
        put("request_id", requestId)
        put("snapshot_hash", snapshotHash)
        put("reason", "移动端扫描入库完成")
        put("confirm_exceptions", confirmExceptions)
    }

data class InboundProductCache(
    val items: List<LocalInboundProductSummaryEntity>,
    val complete: Boolean,
    val updatedAt: Long,
    val session: LocalInboundSessionEntity? = null,
    val localSyncItems: List<LocalInboundItemEntity> = emptyList(),
    val collectionItems: List<LocalInboundItemEntity> = emptyList(),
    val snapshotItems: List<LocalInboundSnapshotEntity> = emptyList(),
)

data class InboundSkuQuantity(
    val skuCode: String,
    val quantity: Int?,
    val skuName: String = "",
    val spec: String = "",
    val productName: String = "",
)

data class InboundDraftBoxDetail(
    val item: LocalInboundItemEntity,
    val skuItems: List<InboundSkuQuantity>,
)

data class InboundDraftMetrics(
    val boxCount: Int,
    val skuCount: Int,
    val totalQuantity: Int,
    val quantityComplete: Boolean,
)

data class InboundProgress(
    val localContribution: Int,
    val remaining: Int,
    val pending: Int,
    val conflicts: Int,
    val rejected: Int,
)

internal data class InboundItemReconciliation(
    val status: String,
    val remoteLocationCode: String,
    val remoteWarehouseLocationId: Long,
    val boxPlanId: Long,
    val errorCode: Int,
    val errorMessage: String,
)

internal fun reconcileInboundItem(
    item: LocalInboundItemEntity,
    remote: LocalInboundSnapshotEntity?,
): InboundItemReconciliation? {
    if (
        item.status !in
        setOf(
            InboundItemStatus.Pending.value,
            InboundItemStatus.Syncing.value,
            InboundItemStatus.ConflictPending.value,
            InboundItemStatus.Rejected.value,
        ) ||
        remote == null
    ) {
        return null
    }
    val remoteLocation = remote.locationCode.trim()
    return when {
        !remote.eligible ->
            InboundItemReconciliation(
                status = InboundItemStatus.Rejected.value,
                remoteLocationCode = remoteLocation,
                remoteWarehouseLocationId = remote.warehouseLocationId,
                boxPlanId = remote.boxPlanId,
                errorCode = item.errorCode,
                errorMessage = remote.exceptionReason.ifBlank { remote.status },
            )
        remoteLocation.equals(item.localLocationCode, ignoreCase = true) ->
            InboundItemReconciliation(
                status = InboundItemStatus.Synced.value,
                remoteLocationCode = remoteLocation,
                remoteWarehouseLocationId = remote.warehouseLocationId,
                boxPlanId = remote.boxPlanId,
                errorCode = 0,
                errorMessage = "",
            )
        remoteLocation.isBlankOrVirtualInboundLocation() || remote.canScanRebind ->
            InboundItemReconciliation(
                status = InboundItemStatus.Pending.value,
                remoteLocationCode = remoteLocation,
                remoteWarehouseLocationId = remote.warehouseLocationId,
                boxPlanId = remote.boxPlanId,
                errorCode = 0,
                errorMessage = "",
            )
        else ->
            InboundItemReconciliation(
                status = InboundItemStatus.ConflictPending.value,
                remoteLocationCode = remoteLocation,
                remoteWarehouseLocationId = remote.warehouseLocationId,
                boxPlanId = remote.boxPlanId,
                errorCode = INBOUND_LOCATION_CONFLICT_CODE,
                errorMessage = item.errorMessage,
            )
    }
}

internal fun calculateInboundProgress(
    snapshots: List<LocalInboundSnapshotEntity>,
    items: List<LocalInboundItemEntity>,
): InboundProgress {
    val assignedLocal = items.filterNot { it.status == InboundItemStatus.Rejected.value }
    val assignedLabels = assignedLocal.mapTo(hashSetOf()) { it.labelCode }
    val locations = buildMap {
        if (assignedLabels.isNotEmpty()) {
            snapshots.forEach { if (it.labelCode in assignedLabels && it.labelCode !in this) put(it.labelCode, it.locationCode) }
        }
    }
    return InboundProgress(
        localContribution =
        assignedLocal.count { item ->
            locations[item.labelCode].isNullOrVirtualInboundLocation()
        },
        remaining = snapshots.count {
            it.eligible && it.locationCode.isBlankOrVirtualInboundLocation() && it.labelCode !in assignedLabels
        },
        pending =
        items.count {
            it.status in
                setOf(
                    InboundItemStatus.Draft.value,
                    InboundItemStatus.Pending.value,
                    InboundItemStatus.Syncing.value,
                )
        },
        conflicts = items.count { it.status == InboundItemStatus.ConflictPending.value },
        rejected = items.count { it.status == InboundItemStatus.Rejected.value },
    )
}

data class InboundRebindConfirmation(
    val batchId: String,
    val labelCode: String,
    val sourceLocationCode: String,
    val sourceLocationId: Long,
    val targetLocationCode: String,
    val targetLocationId: Long,
)

class InboundRebindConfirmationRequired(val confirmation: InboundRebindConfirmation) : Exception()

internal fun requireInboundRebindConfirmation(
    batch: LocalInboundBatchEntity,
    snapshot: LocalInboundSnapshotEntity,
    confirmed: InboundRebindConfirmation?,
    existing: LocalInboundItemEntity? = null,
) {
    // A successful local sync can be newer than the offline snapshot.
    val newerLocal = existing?.takeIf { !it.blocksVirtualRebind() && it.updatedAt > snapshot.snapshotAt }
    val sourceCode = newerLocal?.let { it.remoteLocationCode.ifBlank { it.localLocationCode } } ?: snapshot.locationCode
    val sourceId = newerLocal?.let { it.remoteWarehouseLocationId.takeIf { id -> id > 0 } ?: it.localWarehouseLocationId }
        ?: snapshot.warehouseLocationId
    if (sourceCode.isBlankOrVirtualInboundLocation()) return
    val required = InboundRebindConfirmation(
        batchId = batch.id,
        labelCode = snapshot.labelCode,
        sourceLocationCode = sourceCode,
        sourceLocationId = sourceId,
        targetLocationCode = batch.locationCode,
        targetLocationId = batch.warehouseLocationId,
    )
    if (confirmed != required) throw InboundRebindConfirmationRequired(required)
}

internal fun LocalInboundSnapshotEntity.canScanIntoInboundLocation(): Boolean =
    eligible && (canScanRebind || locationCode.isVirtualInboundLocation() || (locationCode.isBlank() && warehouseLocationId == 0L))

internal suspend fun resolveInboundPreviewAssignment(
    preview: ReceivingScanResponse,
    loadPersistedAssignment: suspend () -> ReceivingCurrentAssignment,
): ReceivingCurrentAssignment = preview.currentAssignment ?: loadPersistedAssignment()

internal fun inboundSnapshotFromPreview(
    batch: LocalInboundBatchEntity,
    cached: LocalInboundSnapshotEntity?,
    preview: ReceivingScanResponse,
    assignment: ReceivingCurrentAssignment,
): LocalInboundSnapshotEntity {
    val item = preview.resolvedData
    val canScanRebind = preview.resolvedCanScanRebind || assignment.locationCode.isVirtualInboundLocation()
    return LocalInboundSnapshotEntity(
        userId = batch.userId,
        namespaceId = batch.namespaceId,
        sessionId = batch.sessionId,
        boxPlanId = item.boxPlanId,
        labelCode = item.labelCode,
        boxNo = item.boxNo,
        boxUid = item.boxUid,
        status = item.status.ifBlank { cached?.status.orEmpty() },
        inboundStatus = cached?.inboundStatus.orEmpty(),
        locationCode = assignment.locationCode,
        warehouseLocationId = assignment.warehouseLocationId ?: 0,
        canScanRebind = canScanRebind,
        receiptScanStatus = cached?.receiptScanStatus.orEmpty(),
        exceptionReason = item.exceptionReason,
        remoteScannedBy = item.scannedBy,
        remoteScannedAt = item.scannedAt.toInboundEpochMillis(),
        eligible = canScanRebind || (!preview.duplicate && item.status.equals("normal", true)),
        snapshotAt = System.currentTimeMillis(),
        firstSkuCode = cached?.firstSkuCode.orEmpty(),
        firstSkuName = cached?.firstSkuName.orEmpty(),
        firstProductCode = cached?.firstProductCode.orEmpty(),
        firstProductName = cached?.firstProductName.orEmpty(),
        firstProductId = cached?.firstProductId ?: 0,
        isMixed = cached?.isMixed ?: false,
        quantity = cached?.quantity ?: 0,
    )
}

internal suspend fun resolveInboundCartonWithRefresh(
    offline: Boolean,
    refresh: suspend () -> Unit,
    resolve: suspend (afterRefresh: Boolean) -> LocalInboundSnapshotEntity,
): LocalInboundSnapshotEntity {
    try {
        return resolve(false)
    } catch (error: InboundClientException) {
        if (offline || error.reason != InboundClientError.BoxOfflineNotFound) throw error
        try {
            refresh()
        } catch (network: java.io.IOException) {
            // Connectivity may disappear before the session changes to offline mode.
            if (network is java.net.UnknownHostException || network is java.net.SocketException || network is java.net.SocketTimeoutException) throw error
            throw network
        }
    }
    try {
        return resolve(true)
    } catch (error: InboundClientException) {
        if (error.reason == InboundClientError.BoxOfflineNotFound) {
            throw InboundClientException(InboundClientError.BoxNotInSession, error.detail, error.scannedCode)
        }
        throw error
    }
}

/** Explains a rejection without changing the existing admission or rebind rules. */
internal fun inboundScanRejection(
    batch: LocalInboundBatchEntity,
    snapshot: LocalInboundSnapshotEntity,
    existing: LocalInboundItemEntity?,
    previewDuplicate: Boolean = false,
): InboundClientException? {
    val manualReceived = snapshot.receiptScanStatus == "manual_received"
    val rebindable = snapshot.canScanRebind || snapshot.locationCode.isVirtualInboundLocation()
    val existingBlocks = existing != null && (!rebindable || existing.blocksVirtualRebind())
    if (!manualReceived && snapshot.eligible && snapshot.canScanIntoInboundLocation() && !existingBlocks) return null

    val reason = when {
        manualReceived -> InboundClientError.BoxManualReceived
        !rebindable && (snapshot.locationCode.isNotBlank() || snapshot.warehouseLocationId != 0L) ->
            return InboundClientException(InboundClientError.BoxAlreadyAssigned, snapshot.locationCode)
        existing != null && existing.blocksVirtualRebind() ->
            return InboundClientException(
                if (existing.batchId == batch.id) InboundClientError.BoxScannedInCurrentBatch else InboundClientError.BoxAlreadyScanned,
                existing.localLocationCode,
            )
        snapshot.status.lowercase() == "voided" -> InboundClientError.BoxVoided
        snapshot.status.lowercase() in setOf("cancelled", "canceled") -> InboundClientError.BoxCancelled
        snapshot.status.lowercase() in setOf("shortage_marked", "shorted") -> InboundClientError.BoxShorted
        snapshot.status.lowercase() == "adjusted_out" -> InboundClientError.BoxAdjustedOut
        snapshot.exceptionReason.isNotBlank() || snapshot.status.equals("exception", true) ||
            snapshot.inboundStatus.lowercase() in setOf("exception", "invalid") -> InboundClientError.BoxException
        previewDuplicate || existingBlocks -> InboundClientError.BoxDuplicateRecord
        else -> InboundClientError.BoxNotEligible
    }
    return InboundClientException(reason, snapshot.exceptionReason)
}

internal fun LocalInboundItemEntity.blocksVirtualRebind(): Boolean =
    status !in TERMINAL_INBOUND_ITEM_STATUSES

internal fun InboundSessionSummary.canStartInboundBatch(): Boolean =
    remainingCount > 0 || rebindableCount > 0

internal fun resolveInboundSkuQuantities(
    rawCode: String,
    fallbackSkuCode: String = "",
    fallbackQuantity: Int = 0,
): List<InboundSkuQuantity> {
    val parsed = runCatching { parseBoxLabelQr(rawCode) }.getOrNull()
    if (!parsed?.items.isNullOrEmpty()) {
        return parsed.items.map { item -> InboundSkuQuantity(item.skuCode, item.quantity) }
    }
    return fallbackSkuCode.trim().takeIf(String::isNotBlank)?.let { skuCode ->
        listOf(InboundSkuQuantity(skuCode, fallbackQuantity.takeIf { it > 0 }))
    }.orEmpty()
}

internal fun calculateInboundDraftMetrics(details: List<InboundDraftBoxDetail>): InboundDraftMetrics {
    val skuItems = details.flatMap(InboundDraftBoxDetail::skuItems)
    return InboundDraftMetrics(
        boxCount = details.size,
        skuCount = skuItems.map { normalizeCatalogCode(it.skuCode) }.filter(String::isNotBlank).distinct().size,
        totalQuantity = skuItems.sumOf { it.quantity ?: 0 },
        quantityComplete =
        details.isNotEmpty() &&
            details.all { detail ->
                detail.skuItems.isNotEmpty() && detail.skuItems.all { it.quantity != null }
            },
    )
}

internal fun sortInboundDraftBoxDetails(details: List<InboundDraftBoxDetail>): List<InboundDraftBoxDetail> =
    details.sortedByDescending { it.item.scannedAt }

internal fun mergeInboundSessionIds(
    remote: List<ReceivingSession>,
    local: List<LocalInboundSessionEntity>,
): Set<Long> = remote.mapTo(linkedSetOf()) { it.id }.apply { addAll(local.map { it.sessionId }) }

// A cabinet can contain cartons from several shipping orders. Pending work is
// supplied by the server separately from the frozen plan and local upload queue.
internal fun InboundSessionSummary.withFieldProgress(remote: ReceivingSession?, field: ContainerSummary?): InboundSessionSummary {
    val ended = remote?.inboundStatus == "completed" && remote.inboundCompletionOutcome == "deferred"
    val pending = if (ended) 0 else remote?.inboundPendingCount
    val received = remote?.inboundedBoxCount ?: inboundedCount.takeIf { ended }
    val summary = if (remote == null) this else copy(inboundAppHidden = remote.inboundAppHidden && remote.inboundStatus != "completed")
    if (remote == null || pending == null || received == null) return field?.let { summary.withContainerCounts(it) } ?: summary
    return summary.copy(
        status = if (ended) InboundSessionStatus.Complete.value else status,
        totalCount = remote.expectedBoxCount,
        inboundedCount = received,
        localAssignedCount = 0,
        remainingCount = pending,
        centerPendingCount = pending,
        pendingCount = pendingCount + (field?.pending ?: 0),
        snapshotComplete = field?.ready ?: snapshotComplete,
        containerSummary = field,
        deferredCount = remote.deferredBoxCount,
        endedWithDeferrals = ended,
    )
}

internal fun InboundSessionSummary.withContainerCounts(field: ContainerSummary): InboundSessionSummary {
    // Server receipts include other PDAs. A local run can have zero events even on a nearly full cabinet.
    val collected = maxOf(inboundedCount, field.collected)
    val synced = maxOf(inboundedCount, field.received)
    return copy(
        inboundedCount = synced,
        localAssignedCount = collected - synced,
        remainingCount = (totalCount - (collected - field.extra)).coerceAtLeast(0),
        pendingCount = pendingCount + field.pending,
        snapshotComplete = field.ready,
        containerSummary = field,
    )
}

class InboundClientException(
    val reason: InboundClientError,
    val detail: String = "",
    val scannedCode: String = "",
) : IllegalStateException()

enum class InboundClientError {
    SnapshotUnavailable,
    RescanLocation,
    ProductInsteadOfBox,
    RepeatedUnrecognizedBox,
    InvalidLocation,
    LocationCacheUnavailable,
    LocationNotFound,
    LocationInactive,
    LocationWarehouseMismatch,
    SkuCacheMiss,
    SkuAmbiguous,
    SkuServerUpgradeRequired,
    TargetWarehouseMissing,
    SessionComplete,
    BatchNotFound,
    EmptyBatch,
    InvalidBoxLabel,
    MappingCacheMiss,
    BoxNotInSession,
    PhysicalIdentityUnverified,
    BoxNotEligible,
    BoxOfflineNotFound,
    BoxOwnershipConflict,
    BoxScannedInCurrentBatch,
    BoxDuplicateRecord,
    BoxManualReceived,
    BoxVoided,
    BoxCancelled,
    BoxShorted,
    BoxAdjustedOut,
    BoxException,
    BoxAlreadyAssigned,
    BoxAlreadyScanned,
    ConflictNotFound,
    OfflineSyncUnavailable,
}

fun isValidInboundLocation(value: String): Boolean {
    val normalized = value.trimScannerSuffix()
    return normalized.isNotBlank() && normalized.length <= 100 && normalized.none(Char::isISOControl)
}

fun normalizeInboundLocation(value: String): String {
    val normalized = value.trimScannerSuffix().uppercase(Locale.ROOT)
    if (!isValidInboundLocation(normalized)) throw InboundClientException(InboundClientError.InvalidLocation)
    return normalized
}

@Singleton
class LocalInboundRepository
@Inject
constructor(
    private val crossOrderRepository: CrossOrderReceivingRepository,
    private val api: FscmApiClient,
    private val receivingRepository: ReceivingRepository,
    private val sessionStore: SessionStore,
    private val dao: LocalInboundDao,
    private val boxLabelMappingRepository: BoxLabelMappingRepository,
    private val warehouseLocationRepository: WarehouseLocationRepository,
    private val skuCatalogRepository: LocalSkuCatalogRepository,
    private val syncScheduler: LocalInboundSyncScheduler,
) {
    private val syncMutex = Mutex()
    val downloadProgress = kotlinx.coroutines.flow.MutableStateFlow<InboundDownloadProgress?>(null)
    private val manualSyncs = InboundRefreshCoordinator<Triple<Long, Long, Long>, InboundWorkspace>()
    private val detailRefreshes = InboundRefreshCoordinator<Triple<Long, Long, Long>, Pair<ReceivingSession, List<Long>>>()
    private val productRefreshes = InboundRefreshCoordinator<Triple<Long, Long, Long>, Unit>()
    private val snapshotRefreshes = InboundRefreshCoordinator<Triple<Long, Long, Long>, InboundWorkspace>()
    private val syncActivity = kotlinx.coroutines.flow.MutableStateFlow<Triple<Long, Long, Long>?>(null)
    suspend fun observeSyncActivity(sessionId: Long): Flow<Boolean> {
        val current = scope()
        return syncActivity.map { it == Triple(current.userId, current.namespaceId, sessionId) }
    }
    private val draftMutex = Mutex()

    val referenceSyncReport = kotlinx.coroutines.flow.MutableStateFlow(ReferenceSyncReport())
    private val cacheRefreshMutex = kotlinx.coroutines.sync.Mutex()

    @Volatile private var batchEndpointSupported: Boolean? = null

    suspend fun sessionSummaries(refreshRemote: Boolean = true): List<InboundSessionSummary> = withContext(Dispatchers.Default) {
        val started = System.nanoTime()
        val scope = scope()
        val localRows = dao.sessions(scope.userId, scope.namespaceId)
        val remote =
            if (!refreshRemote || sessionStore.current().isOffline) {
                receivingRepository.cachedSessions(scope.userId, scope.namespaceId)
            } else {
                runCatching { receivingRepository.sessions() }.getOrElse { error ->
                    if (error is kotlinx.coroutines.CancellationException || localRows.isEmpty()) throw error
                    // Local counters alone cannot tell which sessions the supervisor hid.
                    receivingRepository.cachedSessions(scope.userId, scope.namespaceId)
                }
            }
        val local = localRows.associateBy { it.sessionId }
        val remoteById = remote.associateBy { it.id }
        val cacheState = warehouseLocationRepository.cacheState()
        val counts = dao.containerSummaries(scope.userId, scope.namespaceId).associateBy { it.sessionId }
        val orderedIds = mergeInboundSessionIds(remote, localRows) + counts.keys
        val totals = dao.listTotals(scope.userId, scope.namespaceId).associateBy { it.sessionId }
        check(scope() == scope) { "Session changed" }
        val result = orderedIds.map { sessionId ->
            val session = remoteById[sessionId]
            val localSession = local[sessionId]
            val summary = buildSummary(
                userId = scope.userId,
                namespaceId = scope.namespaceId,
                sessionId = sessionId,
                sessionCode = session?.code.orEmpty().ifBlank { localSession?.sessionCode.orEmpty() },
                consolidationOrderCode = session?.consolidationOrder?.code.orEmpty(),
                consolidationOrderName = session?.consolidationOrder?.name.orEmpty(),
                warehouseCode = session?.warehouseCode.orEmpty().ifBlank { localSession?.warehouseCode.orEmpty() },
                warehouseName = session?.warehouseName.orEmpty().ifBlank { localSession?.warehouseName.orEmpty() },
                hasVirtualInbound = session?.hasVirtualInbound == true,
                remoteStatus = session?.inboundStatus.orEmpty().ifBlank { session?.status.orEmpty() },
                localSession = localSession,
                fallbackTotal = session?.expectedBoxCount ?: 0,
                totals = totals[sessionId] ?: InboundListTotals(sessionId),
                locationCache = cacheState,
            )
            summary.withFieldProgress(session, counts[sessionId])
        }
        Log.i("FscmInboundSync", "list remote=$refreshRemote rows=${result.size} elapsedMs=${(System.nanoTime() - started) / 1_000_000}")
        result
    }

    suspend fun isOffline() = sessionStore.current().isOffline

    suspend fun prepareOfflineData() {
        if (!sessionStore.current().isOffline) enqueueReferenceRefresh()
    }

    suspend fun prepareSession(sessionId: Long): InboundWorkspace {
        enqueueReferenceRefresh()
        val scope = scope()
        val localSession = dao.session(scope.userId, scope.namespaceId, sessionId)
        if (
            localSession?.snapshotComplete == true &&
            localSession.warehouseCode.isNotBlank()
        ) {
            dao.touchSession(scope.userId, scope.namespaceId, sessionId)
            return workspace(sessionId)
        }
        if (sessionStore.current().isOffline) {
            throw InboundClientException(InboundClientError.SnapshotUnavailable)
        }
        val workspace = refreshSessionSnapshot(sessionId)
        dao.touchSession(scope.userId, scope.namespaceId, sessionId)
        return workspace
    }

    suspend fun refreshSessionIfStale(sessionId: Long): InboundWorkspace? {
        val scope = scope()
        val localSession =
            dao.session(scope.userId, scope.namespaceId, sessionId)
                ?: return if (sessionStore.current().isOffline) null else refreshSessionSnapshot(sessionId)
        if (
            (!localSession.isSnapshotStale() && localSession.warehouseCode.isNotBlank()) ||
            sessionStore.current().isOffline
        ) {
            return null
        }
        return refreshSessionSnapshot(sessionId, localSession.sessionCode)
    }

    suspend fun cachedSession(sessionId: Long): LocalInboundSessionEntity? {
        val actor = scope()
        return dao.session(actor.userId, actor.namespaceId, sessionId)
    }

    suspend fun workspace(sessionId: Long, remoteStatus: String = ""): InboundWorkspace = withContext(Dispatchers.Default) {
        val scope = scope()
        val localSession =
            dao.session(scope.userId, scope.namespaceId, sessionId)
                ?: throw InboundClientException(InboundClientError.SnapshotUnavailable)
        val refreshed = localSession
        val draft = dao.draftBatch(scope.userId, scope.namespaceId, sessionId)
        val draftItems = draft?.let { dao.itemsForBatch(it.id) }.orEmpty()
        val mappings = boxLabelMappingRepository.cachedMappings(draftItems.map { it.rawCode })
        val snapshots = dao.snapshots(scope.userId, scope.namespaceId, sessionId)
        val snapshotsById = snapshots.associateBy { it.boxPlanId }
        val quantitiesByRequest = draftItems.associate { item ->
            val mapping = mappings[item.rawCode]
            val box = snapshotsById[item.boxPlanId]?.takeUnless { it.isMixed }
            val sku = box?.firstSkuCode.orEmpty().ifBlank { mapping?.skuCode.orEmpty() }
            val quantity = box?.quantity?.takeIf { it > 0 } ?: mapping?.qtyPerCarton ?: 0
            item.requestId to resolveInboundSkuQuantities(item.rawCode, sku, quantity)
        }
        val skus = skuCatalogRepository.find(quantitiesByRequest.values.flatten().map { it.skuCode }.distinct())
        val locationCache = warehouseLocationRepository.cacheState()
        InboundWorkspace(
            summary =
            buildSummary(
                userId = scope.userId,
                namespaceId = scope.namespaceId,
                sessionId = sessionId,
                sessionCode = refreshed.sessionCode,
                remoteStatus = remoteStatus,
                localSession = refreshed,
                locationCache = locationCache,
            ),
            draftBatch = draft,
            draftItems = draftItems,
            draftBoxDetails =
            sortInboundDraftBoxDetails(
                draftItems.map { item ->
                    val mapping = mappings[item.rawCode]
                    val quantities = quantitiesByRequest[item.requestId].orEmpty()
                    InboundDraftBoxDetail(
                        item = item,
                        skuItems =
                        quantities.map { quantity ->
                            val sku = skus[normalizeCatalogCode(quantity.skuCode)]
                            quantity.copy(skuName = sku?.name.orEmpty(), spec = sku?.spec.orEmpty(), productName = sku?.productName.orEmpty())
                        },
                    )
                },
            ),
            conflicts = dao.conflicts(scope.userId, scope.namespaceId, sessionId),
            centerExceptions =
            snapshots.filterNot(LocalInboundSnapshotEntity::eligible),
            syncIssues = dao.syncIssues(scope.userId, scope.namespaceId, sessionId),
            localSyncItems = dao.localSyncItems(scope.userId, scope.namespaceId, sessionId),
            pendingProducts = dao.productSummaries(scope.userId, scope.namespaceId, sessionId),
            collectionItems = dao.itemsForSession(scope.userId, scope.namespaceId, sessionId),
            locationCache = locationCache,
            snapshotItems = snapshots,
        )
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    suspend fun observeProductCache(sessionId: Long): Flow<InboundProductCache> {
        return sessionStore.session.map { (it.user?.id ?: 0L) to (it.currentNamespace?.id ?: 0L) }.distinctUntilChanged().flatMapLatest { (userId, namespaceId) ->
            combine(
                dao.observeSession(userId, namespaceId, sessionId),
                dao.observeProductSummaries(userId, namespaceId, sessionId),
                dao.observeCollectionItems(userId, namespaceId, sessionId),
                dao.observeSnapshots(userId, namespaceId, sessionId),
            ) { session, products, localSyncItems, snapshots ->
                InboundProductCache(
                    items = products,
                    complete = session?.snapshotComplete == true,
                    updatedAt = session?.snapshotAt ?: 0,
                    session = session,
                    snapshotItems = snapshots,
                    localSyncItems = localSyncItems.filter { it.status in setOf("pending", "syncing", "conflict_pending", "rejected", "accept_remote_pending") },
                    collectionItems = localSyncItems,
                )
            }
        }
    }

    suspend fun startBatch(sessionId: Long, rawLocation: String): LocalInboundBatchEntity {
        val scope = scope()
        sessionStore.current().requireOfflineOperationPermission("receiving")
        dao.draftBatch(scope.userId, scope.namespaceId, sessionId)?.let { return it }
        val localSession =
            dao.session(scope.userId, scope.namespaceId, sessionId)
                ?: throw InboundClientException(InboundClientError.SnapshotUnavailable)
        val summary =
            buildSummary(
                userId = scope.userId,
                namespaceId = scope.namespaceId,
                sessionId = sessionId,
                sessionCode = localSession.sessionCode,
                remoteStatus = "",
                localSession = localSession,
                warehouseCode = localSession.warehouseCode,
                warehouseName = localSession.warehouseName,
                locationCache = warehouseLocationRepository.cacheState(),
            )
        if (!summary.canStartInboundBatch()) throw InboundClientException(InboundClientError.SessionComplete)
        val resolved = warehouseLocationRepository.resolveForCapture(rawLocation, localSession.warehouseCode).location
        val batch =
            LocalInboundBatchEntity(
                id = UUID.randomUUID().toString(),
                userId = scope.userId,
                namespaceId = scope.namespaceId,
                sessionId = sessionId,
                locationCode = resolved.code,
                warehouseLocationId = resolved.locationId,
                locationName = resolved.name,
                zoneName = resolved.zoneName,
            )
        check(scope == scope()) { "工作空间已切换，请重新扫描" }
        dao.insertBatch(batch)
        return batch
    }

    suspend fun resolveDraftLocation(batchId: String, rawLocation: String): LocalWarehouseLocationEntity {
        val scope = scope()
        sessionStore.current().requireOfflineOperationPermission("receiving")
        val batch = dao.batch(batchId)
            ?.takeIf { it.userId == scope.userId && it.namespaceId == scope.namespaceId && it.status == InboundBatchStatus.Draft.value }
            ?: throw InboundClientException(InboundClientError.BatchNotFound)
        val session = dao.session(scope.userId, scope.namespaceId, batch.sessionId)
            ?: throw InboundClientException(InboundClientError.SnapshotUnavailable)
        return warehouseLocationRepository.resolveForCapture(rawLocation, session.warehouseCode).location
    }

    suspend fun changeDraftLocation(batchId: String, rawLocation: String): InboundWorkspace =
        draftMutex.withLock { changeDraftLocationLocked(batchId, rawLocation) }

    private suspend fun changeDraftLocationLocked(batchId: String, rawLocation: String): InboundWorkspace {
        val location = resolveDraftLocation(batchId, rawLocation)
        val scope = scope()
        dao.changeDraftLocation(batchId, scope.userId, scope.namespaceId, location)
        return workspace(dao.batch(batchId)!!.sessionId)
    }

    suspend fun addBox(
        batchId: String,
        rawCode: String,
        confirmedRebind: InboundRebindConfirmation? = null,
    ): LocalInboundItemEntity = draftMutex.withLock { addBoxLocked(batchId, rawCode, confirmedRebind) }

    private suspend fun addBoxLocked(
        batchId: String,
        rawCode: String,
        confirmedRebind: InboundRebindConfirmation?,
    ): LocalInboundItemEntity {
        val currentSession = sessionStore.current()
        currentSession.requireOfflineOperationPermission("receiving")
        val storedBatch =
            dao.batch(batchId)?.takeIf { it.status == InboundBatchStatus.Draft.value && it.userId == currentSession.user?.id && it.namespaceId == currentSession.currentNamespace?.id }
                ?: throw InboundClientException(InboundClientError.BatchNotFound)
        val batch = storedBatch
        if (batch.warehouseLocationId <= 0) throw InboundClientException(InboundClientError.LocationCacheUnavailable)
        val resolvedSnapshot = resolveInboundCartonWithRefresh(
            offline = currentSession.isOffline,
            refresh = { refreshBoxDetails(batch.sessionId, batch.userId to batch.namespaceId) },
        ) { afterRefresh ->
            check(matchesScope(batch.userId, batch.namespaceId)) { "工作空间已切换，请重新扫描" }
            checkNotNull(crossOrderRepository.intercept(batch.sessionId, rawCode, "inbound", batch, previewMissing = afterRefresh))
        }
        check(matchesScope(batch.userId, batch.namespaceId)) { "工作空间已切换，请重新扫描" }
        return dao.recordDraftBox(batch, resolvedSnapshot, rawCode, confirmedRebind)
    }

    suspend fun deleteDraftBox(requestId: String) = draftMutex.withLock { dao.deleteDraftItem(requestId) }

    suspend fun cancelDraft(batchId: String) = draftMutex.withLock {
        dao.deleteDraftItems(batchId)
        dao.deleteDraftBatch(batchId)
    }

    suspend fun finishBatch(batchId: String): InboundWorkspace =
        draftMutex.withLock { finishBatchLocked(batchId) }

    private suspend fun finishBatchLocked(batchId: String): InboundWorkspace {
        sessionStore.current().requireOfflineOperationPermission("receiving")
        val batch = dao.batch(batchId) ?: throw InboundClientException(InboundClientError.BatchNotFound)
        if (batch.status != InboundBatchStatus.Draft.value) throw InboundClientException(InboundClientError.BatchNotFound)
        if (dao.batchItemCount(batchId) == 0 && crossOrderRepository.batchCount(batchId) == 0) throw InboundClientException(InboundClientError.EmptyBatch)
        dao.finishBatch(batchId)
        syncScheduler.enqueueSoon()
        requestBackgroundSync(batch.sessionId)
        recomputeSession(batch.userId, batch.namespaceId, batch.sessionId, "")
        return workspace(batch.sessionId)
    }

    /** Rebuilds inbound caches from the center service while preserving unsynced work. */
    suspend fun resetInboundCacheFromCenter(): List<InboundSessionSummary> {
        if (sessionStore.current().isOffline) throw InboundClientException(InboundClientError.OfflineSyncUnavailable)
        val scope = scope()
        val remote = receivingRepository.sessions()
        dao.purgeProductCaches(scope.userId, scope.namespaceId)
        dao.purgeSnapshots(scope.userId, scope.namespaceId)
        dao.purgeBatches(scope.userId, scope.namespaceId)
        dao.purgeSessions(scope.userId, scope.namespaceId)
        remote.filter(ReceivingSession::isInboundCacheCandidate)
            .forEach { refreshSessionSnapshot(it.id, it.code, it) }
        return sessionSummaries(refreshRemote = true)
    }

    suspend fun completeInboundIfReady(sessionId: Long): Boolean {
        if (sessionStore.current().isOffline) return false
        // Inbound completion must never close an order while the receiving
        // stage is still in progress. The receiving stage is authoritative.
        val actor = currentScopeKey()
        val local = dao.session(actor.first, actor.second, sessionId) ?: return false
        if (!local.snapshotComplete || local.unassignedCount > 0 || dao.pendingItems(actor.first, actor.second).any { it.sessionId == sessionId }) return false
        val receivingSession = receivingRepository.session(sessionId, forceRefresh = true)
        if (currentScopeKey() != actor) return false
        if (receivingSession.status.trim().lowercase() != "completed") return false
        return runCatching { completeInboundStage(sessionId) }.isSuccess
    }

    private suspend fun completeInboundStage(sessionId: Long) {
        val originalScope = scope()
        syncPendingItems(sessionId = sessionId, refreshTouchedSessions = false)
        val preview = api.get<InboundCompletionPreview>(
            "receiving-sessions/$sessionId/inbound/completion-preview",
            headers = inboundScopeHeaders(originalScope.userId, originalScope.namespaceId),
        )
        check(scope() == originalScope) { "Session changed" }
        if (preview.snapshotHash.isBlank()) return
        api.post<JsonObject>(
            "receiving-sessions/$sessionId/inbound/complete",
            body = inboundCompletionRequest(preview.snapshotHash, UUID.randomUUID().toString(), preview.requiresConfirmation),
            headers = inboundScopeHeaders(originalScope.userId, originalScope.namespaceId),
        )
        check(scope() == originalScope) { "Session changed" }
        val session = dao.session(originalScope.userId, originalScope.namespaceId, sessionId)
        if (session != null) dao.upsertSession(session.copy(status = InboundSessionStatus.Complete.value, updatedAt = System.currentTimeMillis()))
    }

    suspend fun knownLocationCodes(sessionId: Long): Set<String> {
        val scope = scope()
        val session = dao.session(scope.userId, scope.namespaceId, sessionId) ?: return emptySet()
        return warehouseLocationRepository.knownCodes(session.warehouseCode)
    }

    suspend fun syncAllPending(): Boolean =
        syncMutex.withLock {
            return@withLock syncPendingItems()
        }

    private suspend fun syncPendingItems(
        sessionId: Long? = null,
        refreshTouchedSessions: Boolean = true,
        onProgress: (processed: Int, total: Int) -> Unit = { _, _ -> },
    ): Boolean {
        if (sessionStore.current().isOffline) return false
        val scope = scope()
        val pending =
            dao.pendingItems(scope.userId, scope.namespaceId)
                .filter { sessionId == null || it.sessionId == sessionId }
        val touchedSessions = pending.mapTo(linkedSetOf()) { it.sessionId }
        var allTransientSucceeded = true
        val attemptAt = System.currentTimeMillis()
        var processed = 0
        onProgress(processed, pending.size)
        pending.filter { it.status == "accept_remote_pending" }.forEach { item ->
            val result = runCatching { syncAcceptedLocation(item) }
            if (result.isFailure) {
                allTransientSucceeded = false
                val error = result.exceptionOrNull()
                val needsReview = (error as? FscmApiException)?.statusCode?.let { it in 400..499 && it != 429 } == true
                dao.updateItemResult(item.requestId, if (needsReview) InboundItemStatus.ConflictPending.value else "accept_remote_pending", item.remoteLocationCode, item.remoteWarehouseLocationId, item.boxPlanId, 0, error?.message ?: "后台库位确认失败，请联网重试", 0)
            }
            processed++
            onProgress(processed, pending.size)
        }
        groupInboundSyncItems(pending.filter { it.status != "accept_remote_pending" }).forEach { group ->
            if (scope() != scope) return false
            val result = runCatching { syncItemGroup(group) }
            if (!result.getOrDefault(false)) allTransientSucceeded = false
            processed += group.size
            onProgress(processed, pending.size)
        }
        if (!refreshTouchedSessions) return allTransientSucceeded
        touchedSessions.forEach { sessionId ->
            if (scope() != scope) return false
            val session = dao.session(scope.userId, scope.namespaceId, sessionId) ?: return@forEach
            val refreshed =
                runCatching {
                    refreshSessionSnapshot(sessionId, session.sessionCode, minimumStartedAt = System.nanoTime())
                }.isSuccess
            dao.upsertSession(
                (dao.session(scope.userId, scope.namespaceId, sessionId) ?: session).copy(
                    lastSyncAttemptAt = attemptAt,
                    lastSyncSuccessAt = if (refreshed) System.currentTimeMillis() else session.lastSyncSuccessAt,
                    lastSyncError = if (refreshed) "" else session.lastSyncError,
                    updatedAt = System.currentTimeMillis(),
                ),
            )
            recomputeSession(scope.userId, scope.namespaceId, sessionId, "")
            recomputeBatches(scope.userId, scope.namespaceId, sessionId)
        }
        return allTransientSucceeded
    }

    suspend fun syncSessionManually(
        sessionId: Long,
        onPhase: (String) -> Unit = {},
        onProgress: (processed: Int, total: Int) -> Unit = { _, _ -> },
    ): InboundWorkspace {
        val actor = currentScopeKey()
        return manualSyncs.run(Triple(actor.first, actor.second, sessionId)) {
            coroutineScope {
                val references = async { refreshCachesInBackground(force = true) }
                val business = cacheSyncResult { syncSessionNow(sessionId, onPhase, onProgress) }
                val referencesSucceeded = references.await()
                business.getOrThrow()
                check(referencesSucceeded) { "单据已同步；${referenceSyncReport.value.errors.joinToString("；").ifBlank { "资料更新未完成，请联网后重试" }}" }
                workspace(sessionId)
            }
        }
    }

    private suspend fun syncSessionNow(sessionId: Long, onPhase: (String) -> Unit, onProgress: (Int, Int) -> Unit): InboundWorkspace = syncMutex.withLock {
        if (sessionStore.current().isOffline) throw InboundClientException(InboundClientError.OfflineSyncUnavailable)
        val scope = scope()
        syncActivity.value = Triple(scope.userId, scope.namespaceId, sessionId)
        try {
            val attemptAt = System.currentTimeMillis()
            val session =
                dao.session(scope.userId, scope.namespaceId, sessionId)
                    ?: throw InboundClientException(InboundClientError.SnapshotUnavailable)
            dao.draftBatch(scope.userId, scope.namespaceId, sessionId)?.takeIf { it.warehouseLocationId <= 0 }?.let { legacy ->
                draftMutex.withLock { validateBatchLocation(legacy) }
            }
            onPhase("upload")
            val hadCrossPending = crossOrderRepository.hasPendingInbound(sessionId)
            check(crossOrderRepository.sync(sessionId, "inbound")) { "跨单记录尚未同步，请重试" }
            val hadPending = hadCrossPending || dao.pendingItems(scope.userId, scope.namespaceId).any { it.sessionId == sessionId }
            check(syncPendingItems(sessionId, refreshTouchedSessions = false, onProgress = onProgress)) { "Inbound sync incomplete; retry when connected" }
            check(scope() == scope) { "Session changed" }
            onPhase("download")
            refreshSessionSnapshot(sessionId, session.sessionCode, minimumStartedAt = if (hadPending) System.nanoTime() else Long.MIN_VALUE)
            val refreshed = dao.session(scope.userId, scope.namespaceId, sessionId) ?: session
            dao.upsertSession(
                refreshed.copy(
                    lastSyncAttemptAt = attemptAt,
                    lastSyncSuccessAt = System.currentTimeMillis(),
                    lastSyncError = "",
                    updatedAt = System.currentTimeMillis(),
                ),
            )
            recomputeSession(scope.userId, scope.namespaceId, sessionId, "")
            recomputeBatches(scope.userId, scope.namespaceId, sessionId)
            check(scope() == scope) { "Session changed" }
            completeInboundIfReady(sessionId)
            workspace(sessionId)
        } finally {
            syncActivity.value = null
        }
    }

    suspend fun acceptRemote(requestId: String): InboundWorkspace {
        val scope = scope()
        val item = findConflict(scope.userId, scope.namespaceId, requestId)
        dao.updateItemResult(item.requestId, "accept_remote_pending", item.remoteLocationCode, item.remoteWarehouseLocationId, item.boxPlanId, 0, "采用后台库位待联网确认", 0)
        syncScheduler.enqueueSoon()
        recomputeSession(scope.userId, scope.namespaceId, item.sessionId, "")
        return workspace(item.sessionId)
    }

    private suspend fun syncAcceptedLocation(item: LocalInboundItemEntity) {
        val ack: InboundScanAck = api.post(
            "receiving-sessions/${item.sessionId}/inbound-items/${item.boxPlanId}/accept-location",
            headers = inboundScopeHeaders(item.userId, item.namespaceId),
            body = buildJsonObject {
                put("request_id", "accept-${item.requestId}")
                put("warehouse_location_id", item.remoteWarehouseLocationId)
                put("location_code", item.remoteLocationCode)
            },
        )
        dao.saveAcceptedLocation(item, ack)
    }

    suspend fun overrideRemote(requestId: String): InboundWorkspace {
        if (sessionStore.current().isOffline) throw InboundClientException(InboundClientError.OfflineSyncUnavailable)
        val scope = scope()
        var item = findConflict(scope.userId, scope.namespaceId, requestId)
        val correctionRequestId =
            item.correctionRequestId.ifBlank {
                UUID.randomUUID().toString().also { dao.updateCorrectionRequest(item.requestId, it) }
            }
        item = ensureItemLocation(findConflict(scope.userId, scope.namespaceId, requestId))
        val response =
            try {
                api.put<ReceivingInboundMutationResponse>(
                    "receiving-sessions/${item.sessionId}/inbound-items/${item.boxPlanId}/location",
                    inboundCorrectionRequest(item, correctionRequestId),
                    headers = inboundScopeHeaders(item.userId, item.namespaceId),
                )
            } catch (error: FscmApiException) {
                if (error.inboundStandardCode() == INBOUND_CONCURRENT_CHANGE_CODE) {
                    val authoritative = error.authoritativeLocation()
                    dao.updateItemResult(
                        requestId = item.requestId,
                        status = InboundItemStatus.ConflictPending.value,
                        remoteLocationCode = authoritative.location.ifBlank { item.remoteLocationCode },
                        remoteWarehouseLocationId =
                        authoritative.warehouseLocationId.takeIf { it > 0 }
                            ?: item.remoteWarehouseLocationId,
                        boxPlanId = authoritative.boxPlanId.takeIf { it > 0 } ?: item.boxPlanId,
                        errorCode = INBOUND_CONCURRENT_CHANGE_CODE,
                        errorMessage = error.serverMessage.orEmpty(),
                        syncedAt = 0,
                    )
                }
                throw error
            }
        val location = response.item.locationCode.ifBlank { item.localLocationCode }
        val warehouseLocationId =
            response.item.warehouseLocationId.takeIf { it > 0 }
                ?: item.localWarehouseLocationId
        val boxPlanId = response.item.boxPlanId.takeIf { it > 0 } ?: item.boxPlanId
        dao.updateItemResult(
            requestId = item.requestId,
            status = InboundItemStatus.RemoteOverridden.value,
            remoteLocationCode = location,
            remoteWarehouseLocationId = warehouseLocationId,
            boxPlanId = boxPlanId,
            errorCode = 0,
            errorMessage = "",
            syncedAt = System.currentTimeMillis(),
            ackJson = response.scanAck?.let { Json.encodeToString(it) }.orEmpty(),
        )
        dao.updateSnapshotLocation(
            scope.userId,
            scope.namespaceId,
            item.sessionId,
            boxPlanId,
            location,
            warehouseLocationId,
        )
        recomputeSession(scope.userId, scope.namespaceId, item.sessionId, "")
        recomputeBatches(scope.userId, scope.namespaceId, item.sessionId)
        return workspace(item.sessionId)
    }

    private suspend fun syncItem(storedItem: LocalInboundItemEntity) {
        var item = storedItem
        try {
            item = ensureItemLocation(item)
            dao.updateItemResult(
                requestId = item.requestId,
                status = InboundItemStatus.Syncing.value,
                remoteLocationCode = item.remoteLocationCode,
                remoteWarehouseLocationId = item.remoteWarehouseLocationId,
                boxPlanId = item.boxPlanId,
                errorCode = 0,
                errorMessage = "",
                syncedAt = 0,
            )
            Log.i("FscmInboundScan", "scan path=receiving-sessions/${item.sessionId}/inbound-scan sessionId=${item.sessionId} boxPlanId=${item.boxPlanId} rawCode=${item.rawCode}")
            val response = api.post<ReceivingInboundMutationResponse>(
                "receiving-sessions/${item.sessionId}/inbound-scan",
                body = inboundScanRequest(item),
                headers = inboundScopeHeaders(item.userId, item.namespaceId),
            )
            dao.updateItemResult(
                requestId = item.requestId,
                status = InboundItemStatus.Synced.value,
                ackJson = response.scanAck?.let { Json.encodeToString(it) }.orEmpty(),
                remoteLocationCode = response.item.locationCode.ifBlank { item.localLocationCode },
                remoteWarehouseLocationId =
                response.item.warehouseLocationId.takeIf { it > 0 }
                    ?: item.localWarehouseLocationId,
                boxPlanId = response.item.boxPlanId.takeIf { it > 0 } ?: item.boxPlanId,
                errorCode = 0,
                errorMessage = "",
                syncedAt = System.currentTimeMillis(),
            )
        } catch (error: FscmApiException) {
            val code = error.inboundStandardCode()
            if (code == INBOUND_LOCATION_CONFLICT_CODE) {
                val authoritative = error.authoritativeLocation()
                dao.updateItemResult(
                    requestId = item.requestId,
                    status = InboundItemStatus.ConflictPending.value,
                    remoteLocationCode = authoritative.location,
                    remoteWarehouseLocationId = authoritative.warehouseLocationId,
                    boxPlanId = authoritative.boxPlanId.takeIf { it > 0 } ?: item.boxPlanId,
                    errorCode = code,
                    errorMessage = error.serverMessage.orEmpty(),
                    syncedAt = 0,
                )
            } else if (error.statusCode >= 500 || error.statusCode == 401) {
                dao.updateItemResult(
                    requestId = item.requestId,
                    status = InboundItemStatus.Pending.value,
                    remoteLocationCode = item.remoteLocationCode,
                    remoteWarehouseLocationId = item.remoteWarehouseLocationId,
                    boxPlanId = item.boxPlanId,
                    errorCode = code,
                    errorMessage = error.serverMessage.orEmpty(),
                    syncedAt = 0,
                )
                throw error
            } else {
                dao.updateItemResult(
                    requestId = item.requestId,
                    status = InboundItemStatus.Rejected.value,
                    remoteLocationCode = item.remoteLocationCode,
                    remoteWarehouseLocationId = item.remoteWarehouseLocationId,
                    boxPlanId = item.boxPlanId,
                    errorCode = code,
                    errorMessage = error.serverMessage.orEmpty(),
                    syncedAt = 0,
                )
            }
        } catch (error: InboundClientException) {
            val retry = error.reason == InboundClientError.LocationCacheUnavailable
            dao.updateItemResult(
                requestId = item.requestId,
                status = if (retry) InboundItemStatus.Pending.value else InboundItemStatus.Rejected.value,
                remoteLocationCode = item.remoteLocationCode,
                remoteWarehouseLocationId = item.remoteWarehouseLocationId,
                boxPlanId = item.boxPlanId,
                errorCode = error.reason.inboundLocationErrorCode(),
                errorMessage = error.reason.name,
                syncedAt = 0,
            )
            if (retry) throw error
        } catch (error: Exception) {
            dao.updateItemResult(
                requestId = item.requestId,
                status = InboundItemStatus.Pending.value,
                remoteLocationCode = item.remoteLocationCode,
                remoteWarehouseLocationId = item.remoteWarehouseLocationId,
                boxPlanId = item.boxPlanId,
                errorCode = 0,
                errorMessage = error.message.orEmpty(),
                syncedAt = 0,
            )
            throw error
        }
    }

    private suspend fun syncItemGroup(storedItems: List<LocalInboundItemEntity>): Boolean {
        val legacyItems = storedItems.filter { it.localWarehouseLocationId <= 0 }
        var succeeded = syncItemsIndividually(legacyItems)
        val batchItems = storedItems.filter { it.localWarehouseLocationId > 0 }
        if (batchItems.isEmpty()) return succeeded
        if (batchEndpointSupported == false) {
            return syncItemsIndividually(batchItems) && succeeded
        }
        batchItems.chunked(INBOUND_BATCH_SIZE).forEach { chunk ->
            val chunkSucceeded =
                runCatching { syncBatchChunk(chunk) }.getOrElse { error ->
                    if (error is FscmApiException && error.statusCode in setOf(404, 405)) {
                        batchEndpointSupported = false
                        syncItemsIndividually(chunk)
                    } else {
                        markBatchRetryable(chunk, error)
                        false
                    }
                }
            if (!chunkSucceeded) succeeded = false
        }
        return succeeded
    }

    private suspend fun syncItemsIndividually(items: List<LocalInboundItemEntity>): Boolean {
        var succeeded = true
        items.forEach { item ->
            if (runCatching { syncItem(item) }.isFailure) succeeded = false
        }
        return succeeded
    }

    private suspend fun syncBatchChunk(storedItems: List<LocalInboundItemEntity>): Boolean {
        val items = storedItems.map { ensureItemLocation(it) }
        items.forEach { item ->
            dao.updateItemResult(
                requestId = item.requestId,
                status = InboundItemStatus.Syncing.value,
                remoteLocationCode = item.remoteLocationCode,
                remoteWarehouseLocationId = item.remoteWarehouseLocationId,
                boxPlanId = item.boxPlanId,
                errorCode = 0,
                errorMessage = "",
                syncedAt = 0,
            )
        }
        val first = items.first()
        val response =
            api.post<ReceivingInboundBatchResponse>(
                "receiving-sessions/${first.sessionId}/inbound-scan/batch",
                body = inboundBatchScanRequest(first.batchId, items),
                headers = inboundScopeHeaders(first.userId, first.namespaceId),
            )
        batchEndpointSupported = true
        val results = response.items.associateBy { it.requestId }
        var succeeded = true
        items.forEach { item ->
            val result = results[item.requestId]
            if (result == null) {
                succeeded = false
                updateBatchItemResult(item, "retryable", 0, "Batch response omitted item", ReceivingInboundItem())
            } else {
                if (result.status == "retryable") succeeded = false
                updateBatchItemResult(item, result.status, result.code, result.message, result.item, result.scanAck)
            }
        }
        return succeeded
    }

    private suspend fun updateBatchItemResult(
        item: LocalInboundItemEntity,
        resultStatus: String,
        code: Int,
        message: String,
        remote: ReceivingInboundItem,
        ack: InboundScanAck? = null,
    ) {
        val status =
            when (resultStatus) {
                "synced" -> InboundItemStatus.Synced.value
                "conflict" -> InboundItemStatus.ConflictPending.value
                "rejected" -> InboundItemStatus.Rejected.value
                else -> InboundItemStatus.Pending.value
            }
        dao.updateItemResult(
            requestId = item.requestId,
            ackJson = ack?.let { Json.encodeToString(it) }.orEmpty(),
            status = status,
            remoteLocationCode =
            remote.locationCode.ifBlank {
                if (status == InboundItemStatus.Synced.value) item.localLocationCode else item.remoteLocationCode
            },
            remoteWarehouseLocationId =
            remote.warehouseLocationId.takeIf { it > 0 }
                ?: if (status == InboundItemStatus.Synced.value) item.localWarehouseLocationId else item.remoteWarehouseLocationId,
            boxPlanId = remote.boxPlanId.takeIf { it > 0 } ?: item.boxPlanId,
            errorCode = code,
            errorMessage = message,
            syncedAt = if (status == InboundItemStatus.Synced.value) System.currentTimeMillis() else 0,
        )
    }

    private suspend fun markBatchRetryable(items: List<LocalInboundItemEntity>, error: Throwable) {
        items.forEach { item ->
            dao.updateItemResult(
                requestId = item.requestId,
                status = InboundItemStatus.Pending.value,
                remoteLocationCode = item.remoteLocationCode,
                remoteWarehouseLocationId = item.remoteWarehouseLocationId,
                boxPlanId = item.boxPlanId,
                errorCode = (error as? FscmApiException)?.inboundStandardCode() ?: 0,
                errorMessage = (error as? FscmApiException)?.serverMessage ?: error.message.orEmpty(),
                syncedAt = 0,
            )
        }
    }

    private suspend fun validateBatchLocation(batch: LocalInboundBatchEntity): LocalInboundBatchEntity {
        if (batch.warehouseLocationId > 0) return batch
        val session =
            ensureSessionWarehouse(
                dao.session(batch.userId, batch.namespaceId, batch.sessionId)
                    ?: throw InboundClientException(InboundClientError.SnapshotUnavailable),
            )
        val resolved =
            warehouseLocationRepository.resolvePersisted(
                locationId = batch.warehouseLocationId,
                locationCode = batch.locationCode,
                warehouseCode = session.warehouseCode,
            ).location
        dao.updateBatchLocation(
            batchId = batch.id,
            warehouseLocationId = resolved.locationId,
            locationCode = resolved.code,
            locationName = resolved.name,
            zoneName = resolved.zoneName,
        )
        dao.updateBatchItemsLocation(batch.id, resolved.locationId, resolved.code)
        return batch.copy(
            warehouseLocationId = resolved.locationId,
            locationCode = resolved.code,
            locationName = resolved.name,
            zoneName = resolved.zoneName,
        )
    }

    private suspend fun ensureItemLocation(item: LocalInboundItemEntity): LocalInboundItemEntity {
        if (item.localWarehouseLocationId > 0) return item
        val session =
            ensureSessionWarehouse(
                dao.session(item.userId, item.namespaceId, item.sessionId)
                    ?: throw InboundClientException(InboundClientError.SnapshotUnavailable),
            )
        val resolved =
            warehouseLocationRepository.resolvePersisted(
                locationId = item.localWarehouseLocationId,
                locationCode = item.localLocationCode,
                warehouseCode = session.warehouseCode,
            ).location
        dao.updateItemLocalLocation(item.requestId, resolved.locationId, resolved.code)
        return item.copy(
            localWarehouseLocationId = resolved.locationId,
            localLocationCode = resolved.code,
        )
    }

    private suspend fun ensureSessionWarehouse(
        session: LocalInboundSessionEntity,
    ): LocalInboundSessionEntity {
        if (session.warehouseCode.isNotBlank()) return session
        if (sessionStore.current().isOffline) {
            throw InboundClientException(InboundClientError.TargetWarehouseMissing)
        }
        val remote = receivingRepository.session(session.sessionId, forceRefresh = true)
        if (remote.warehouseCode.isBlank()) {
            throw InboundClientException(InboundClientError.TargetWarehouseMissing)
        }
        return session.copy(
            sessionCode = remote.code.ifBlank { session.sessionCode },
            warehouseCode = remote.warehouseCode,
            warehouseName = remote.warehouseName,
            hasVirtualInbound = session.hasVirtualInbound || remote.hasVirtualInbound,
            updatedAt = System.currentTimeMillis(),
        ).also { dao.upsertSession(it) }
    }

    private suspend fun refreshSnapshot(
        scope: LocalInboundScope,
        sessionId: Long,
        sessionCode: String,
        consolidationOrderCode: String,
        consolidationOrderName: String,
        warehouseCode: String,
        warehouseName: String,
        hasVirtualInbound: Boolean = false,
    ): List<Long> {
        val snapshotStartedAt = System.currentTimeMillis()
        val startedNanos = System.nanoTime()
        val rows = mutableListOf<ReceivingInboundItem>()
        var page = 1
        downloadProgress.value = InboundDownloadProgress(scope.userId, scope.namespaceId, sessionId, 0, 0)
        suspend fun fetch(number: Int): ReceivingInboundPage {
            check(scope() == scope) { "Session changed" }
            val response = api.get<ReceivingInboundPage>(
                "receiving-sessions/$sessionId/inbound-items",
                mapOf(
                    "page" to number.toString(),
                    "pageSize" to SNAPSHOT_PAGE_SIZE.toString(),
                    "include_summary" to (number == 1).toString(),
                    "include_total" to (number == 1).toString(),
                ),
                headers = inboundScopeHeaders(scope.userId, scope.namespaceId),
            )
            check(scope() == scope) { "Session changed" }
            return response
        }
        val first = fetch(1)
        val total = first.total
        val summary = first.summary
        fun accept(response: ReceivingInboundPage) {
            rows += response.data
            check(response.hasMore != true || rows.size < total) { "箱资料数量发生变化，请重试" }
            check(response.hasMore != false || rows.size == total) { "箱资料分页不完整，请重试" }
            downloadProgress.value = InboundDownloadProgress(scope.userId, scope.namespaceId, sessionId, rows.size, total)
        }
        accept(first)
        // Bound concurrency and retain page order. Never publish partial or duplicate snapshots.
        while (rows.size < total && first.data.isNotEmpty()) {
            val batch = if (total - rows.size > first.data.size) 2 else 1
            val pages = coroutineScope {
                (1..batch).map { offset -> async { fetch(page + offset) } }.map { it.await() }
            }
            for (response in pages) {
                page++
                check(response.data.isNotEmpty()) { "箱资料分页不完整，请重试" }
                accept(response)
            }
        }
        val planIds = rows.map { it.boxPlanId.takeIf { id -> id > 0 } ?: it.id }
        if (rows.size != total || planIds.any { it <= 0 } || planIds.toSet().size != total) {
            throw InboundClientException(InboundClientError.SnapshotUnavailable)
        }
        check(scope() == scope) { "Session changed" }
        val now = System.currentTimeMillis()
        val snapshotRows =
            rows.map { row ->
                LocalInboundSnapshotEntity(
                    userId = scope.userId,
                    namespaceId = scope.namespaceId,
                    sessionId = sessionId,
                    boxPlanId = row.boxPlanId.takeIf { it > 0 } ?: row.id,
                    labelCode = row.labelCode.ifBlank { row.boxNo.ifBlank { row.boxUid } },
                    boxNo = row.boxNo,
                    boxUid = row.boxUid,
                    status = if (row.recoverableVoid) "local_void" else row.status,
                    inboundStatus = row.inboundStatus,
                    locationCode = row.locationCode,
                    warehouseLocationId = row.warehouseLocationId,
                    canScanRebind = row.canScanRebind,
                    receiptScanStatus = if (row.manualReceived) "manual_received" else row.receiptScanStatus,
                    exceptionReason = row.exceptionReason,
                    remoteScannedBy = row.scannedBy,
                    remoteScannedAt = row.scannedAt.toInboundEpochMillis(),
                    eligible = row.isInboundEligible(),
                    snapshotAt = snapshotStartedAt,
                    firstSkuCode = row.firstSkuCode,
                    firstSkuName = row.firstSkuName,
                    firstProductCode = row.firstProductCode,
                    firstProductName = row.firstProductName,
                    firstProductId = row.firstProductId,
                    isMixed = row.isMixed,
                    quantity = row.quantity,
                )
            }
        val localSummary = summary.copy(
            inboundedCount = snapshotRows.count(LocalInboundSnapshotEntity::isCompletedPhysicalInbound),
            unassignedCount = snapshotRows.count(LocalInboundSnapshotEntity::isPendingPhysicalInbound),
        )
        val storedSession =
            dao.session(scope.userId, scope.namespaceId, sessionId)
                ?: LocalInboundSessionEntity(scope.userId, scope.namespaceId, sessionId, sessionCode)
        dao.replaceSnapshots(
            session =
            storedSession.copy(
                sessionCode = sessionCode,
                consolidationOrderCode = consolidationOrderCode,
                consolidationOrderName = consolidationOrderName,
                warehouseCode = warehouseCode,
                warehouseName = warehouseName,
                hasVirtualInbound =
                storedSession.hasVirtualInbound ||
                    hasVirtualInbound ||
                    snapshotRows.any { it.canScanRebind || it.locationCode.isVirtualInboundLocation() },
                snapshotComplete = true,
                snapshotAt = now,
                totalCount = localSummary.totalCount,
                inboundedCount = localSummary.inboundedCount,
                exceptionCount = localSummary.exceptionCount,
                unassignedCount = localSummary.unassignedCount,
                updatedAt = now,
            ),
            rows = snapshotRows,
        )
        val snapshotsById = snapshotRows.associateBy { it.boxPlanId }
        val snapshotsByLabel = snapshotRows.associateBy { it.labelCode }
        dao.reconcilableItems(scope.userId, scope.namespaceId, sessionId).forEach { item ->
            val remote = snapshotsById[item.boxPlanId] ?: snapshotsByLabel[item.labelCode]
            val reconciliation = reconcileInboundItem(item, remote) ?: return@forEach
            dao.updateItemResult(
                requestId = item.requestId,
                status = reconciliation.status,
                remoteLocationCode = reconciliation.remoteLocationCode,
                remoteWarehouseLocationId = reconciliation.remoteWarehouseLocationId,
                boxPlanId = reconciliation.boxPlanId,
                errorCode = reconciliation.errorCode,
                errorMessage = reconciliation.errorMessage,
                syncedAt = if (reconciliation.status == InboundItemStatus.Synced.value) now else 0,
            )
        }
        Log.i("FscmInboundSync", "snapshot session=$sessionId rows=${snapshotRows.size} pages=$page elapsedMs=${(System.nanoTime() - startedNanos) / 1_000_000}")
        return snapshotRows.map(LocalInboundSnapshotEntity::boxPlanId)
    }

    private suspend fun refreshSessionSnapshot(
        sessionId: Long,
        cachedSessionCode: String = "",
        prefetchedSession: ReceivingSession? = null,
        minimumStartedAt: Long = Long.MIN_VALUE,
    ): InboundWorkspace {
        val actor = currentScopeKey()
        return snapshotRefreshes.run(Triple(actor.first, actor.second, sessionId), minimumStartedAt) {
            check(currentScopeKey() == actor) { "Session changed" }
            val (session, boxPlanIds) = refreshBoxDetails(sessionId, actor, cachedSessionCode, prefetchedSession, minimumStartedAt)
            check(currentScopeKey() == actor) { "Session changed" }
            finishSnapshotRefresh(sessionId, actor, session, boxPlanIds)
        }
    }

    private suspend fun refreshBoxDetails(
        sessionId: Long,
        actor: Pair<Long, Long>,
        cachedSessionCode: String = "",
        prefetchedSession: ReceivingSession? = null,
        minimumStartedAt: Long = Long.MIN_VALUE,
    ) = detailRefreshes.run(Triple(actor.first, actor.second, sessionId), minimumStartedAt) {
        check(currentScopeKey() == actor) { "Session changed" }
        val session = prefetchedSession ?: receivingRepository.session(sessionId, forceRefresh = cachedSessionCode.isBlank())
        check(currentScopeKey() == actor) { "Session changed" }
        val ids = withContext(Dispatchers.Default) {
            refreshSnapshot(
                LocalInboundScope(actor.first, actor.second),
                sessionId,
                cachedSessionCode.ifBlank { session.code.ifBlank { "RS-$sessionId" } },
                session.consolidationOrder?.code.orEmpty(),
                session.consolidationOrder?.name.orEmpty(),
                session.warehouseCode,
                session.warehouseName,
                session.hasVirtualInbound,
            )
        }
        check(currentScopeKey() == actor) { "Session changed" }
        session to ids
    }

    private suspend fun finishSnapshotRefresh(
        sessionId: Long,
        actor: Pair<Long, Long>,
        session: ReceivingSession,
        boxPlanIds: List<Long>,
    ): InboundWorkspace {
        downloadProgress.value = InboundDownloadProgress(actor.first, actor.second, sessionId, 0, 0, "recognition")
        boxLabelMappingRepository.refreshSession(sessionId, boxPlanIds)
        check(currentScopeKey() == actor) { "Session changed" }
        crossOrderRepository.prepare(sessionId)
        recomputeSession(actor.first, actor.second, sessionId, session.inboundStatus.ifBlank { session.status })
        return workspace(sessionId, session.inboundStatus.ifBlank { session.status })
    }

    suspend fun referenceCacheState(): ReferenceSyncReport {
        val actor = currentScopeKey()
        val report = ReferenceSyncReport(
            userId = actor.first,
            namespaceId = actor.second,
            locations = warehouseLocationRepository.cacheState(),
            skus = skuCatalogRepository.cacheState(),
        )
        return if (currentScopeKey() == actor) report else ReferenceSyncReport()
    }

    suspend fun refreshCachesInBackground(preferredSessionId: Long? = null, force: Boolean = false): Boolean = cacheRefreshMutex.withLock {
        val actor = currentScopeKey()
        val session = sessionStore.current()
        if (session.isOffline || actor.first == 0L || actor.second == 0L) return false
        val canReceive = "receiving_records" in session.permissions
        val canLocation = canReceive || "warehouse_locations" in session.permissions
        val canSku = canReceive || session.permissions.any { it in setOf("mobile-app:receiving", "mobile-app:product-counting", "skus", "products") }
        val canMapping = canReceive || session.permissions.any { it in setOf("mobile-app:box-labels", "mobile-app:receiving") }
        referenceSyncReport.value = ReferenceSyncReport(
            actor.first,
            actor.second,
            true,
            locations = warehouseLocationRepository.cacheState(),
            skus = skuCatalogRepository.cacheState(),
        )
        try {
            val details = preferredSessionId?.takeIf { force && canReceive }?.let { id ->
                cacheSyncResult { refreshBoxDetails(id, actor) }
            }
            if (currentScopeKey() != actor) return false
            val (locationResult, skuResult) = coroutineScope {
                val locations = async { cacheSyncResult { if (canLocation) warehouseLocationRepository.refreshIfStale(force) } }
                val skus = async { cacheSyncResult { if (canSku) skuCatalogRepository.refreshIfStale(force) } }
                locations.await() to skus.await()
            }
            if (currentScopeKey() != actor) return false
            val mappingResult = cacheSyncResult { if (canMapping) boxLabelMappingRepository.refreshIfStale(force) }
            if (currentScopeKey() != actor) return false
            val businessResult = cacheSyncResult {
                if (!canReceive) return@cacheSyncResult
                preferredSessionId?.let { id -> crossOrderRepository.prepare(id, force) }
            }
            check(currentScopeKey() == actor) { "工作空间已切换" }
            referenceSyncReport.value = ReferenceSyncReport(
                actor.first,
                actor.second,
                false,
                listOf("库位" to locationResult, "SKU" to skuResult, "箱码" to mappingResult, "跨单目录" to businessResult)
                    .filter { it.second.isFailure }.map { "${it.first}资料同步失败：${it.second.exceptionOrNull()!!.referenceSyncMessage()}" },
                System.currentTimeMillis(),
                warehouseLocationRepository.cacheState(),
                skuCatalogRepository.cacheState(),
                detailSessionId = preferredSessionId,
                detailsUpdated = details?.isSuccess,
                detailError = details?.exceptionOrNull()?.referenceSyncMessage().orEmpty(),
            )
            return details?.isFailure != true && locationResult.isSuccess && skuResult.isSuccess && mappingResult.isSuccess && businessResult.isSuccess
        } finally {
            val report = referenceSyncReport.value
            if (report.userId == actor.first && report.namespaceId == actor.second) referenceSyncReport.value = report.copy(running = false)
        }
    }

    internal suspend fun refreshProductImages(sessionId: Long, actor: Pair<Long, Long>, onlyIfStale: Boolean) {
        val (user, namespace) = actor
        if (sessionStore.current().isOffline || user <= 0 || namespace <= 0) return
        productRefreshes.run(Triple(user, namespace, sessionId)) {
            val session = dao.session(user, namespace, sessionId)
            val now = System.currentTimeMillis()
            if (onlyIfStale && session?.productCacheComplete == true &&
                now - session.productCacheAt in 0 until INBOUND_SNAPSHOT_MAX_AGE_MILLIS
            ) {
                return@run
            }
            val rows = loadInboundProductSummaries(user, namespace, sessionId, now) { page ->
                check(matchesScope(user, namespace) && !sessionStore.current().isOffline)
                api.get<InboundProductPage>(
                    "receiving-sessions/$sessionId/inbound-products",
                    mapOf("page" to page.toString(), "page_size" to "200"),
                    headers = inboundScopeHeaders(user, namespace),
                )
            }
            if (matchesScope(user, namespace)) dao.replaceProductSummaries(user, namespace, sessionId, rows, now)
        }
    }

    // Product details only consume the reconciled Room snapshot. A workspace is built only for actual work.
    suspend fun refreshProductCache(sessionId: Long, onlyIfStale: Boolean): Unit = withContext(Dispatchers.Default) {
        val actor = currentScopeKey()
        val cached = dao.session(actor.first, actor.second, sessionId)
        if (onlyIfStale && cached != null && !cached.isSnapshotStale() && cached.warehouseCode.isNotBlank()) return@withContext
        if (sessionStore.current().isOffline) {
            if (onlyIfStale) return@withContext
            throw InboundClientException(InboundClientError.OfflineSyncUnavailable)
        }
        val started = System.nanoTime()
        val (session, _) = refreshBoxDetails(sessionId, actor, if (onlyIfStale) cached?.sessionCode.orEmpty() else "")
        check(currentScopeKey() == actor) { "Session changed" }
        recomputeSession(actor.first, actor.second, sessionId, session.inboundStatus.ifBlank { session.status })
        syncScheduler.enqueueCacheRefresh(sessionId, userId = actor.first, namespaceId = actor.second, detailReferences = true)
        Log.i("FscmInboundSync", "detail session=$sessionId elapsedMs=${(System.nanoTime() - started) / 1_000_000}")
    }

    internal suspend fun refreshDetailReferences(sessionId: Long, actor: Pair<Long, Long>) {
        if (!matchesScope(actor.first, actor.second)) return
        check(!sessionStore.current().isOffline)
        val started = System.nanoTime()
        val ids = dao.snapshotPlanIds(actor.first, actor.second, sessionId)
        if (ids.isEmpty() || currentScopeKey() != actor) return
        boxLabelMappingRepository.refreshSession(sessionId, ids)
        if (currentScopeKey() != actor) return
        crossOrderRepository.prepare(sessionId)
        Log.i("FscmInboundSync", "references session=$sessionId elapsedMs=${(System.nanoTime() - started) / 1_000_000}")
    }

    suspend fun requestBackgroundSync(sessionId: Long) {
        val current = scope()
        if (dao.pendingItems(current.userId, current.namespaceId).none { it.sessionId == sessionId }) return
        withContext(Dispatchers.IO) {
            syncScheduler.enqueueSession(sessionId, current.userId, current.namespaceId)
        }
    }

    suspend fun syncSessionInBackground(sessionId: Long) = syncMutex.withLock {
        val actor = scope()
        if (dao.pendingItems(actor.userId, actor.namespaceId).none { it.sessionId == sessionId }) return@withLock
        check(syncPendingItems(sessionId, refreshTouchedSessions = false)) { "Inbound sync incomplete" }
        check(scope() == actor) { "Session changed" }
        refreshSessionSnapshot(sessionId, minimumStartedAt = System.nanoTime())
        recomputeSession(actor.userId, actor.namespaceId, sessionId, "")
        recomputeBatches(actor.userId, actor.namespaceId, sessionId)
        completeInboundIfReady(sessionId)
    }

    suspend fun updateOfflineReferences(sessionId: Long) {
        enqueueReferenceRefresh(sessionId, force = true)
    }

    private suspend fun enqueueReferenceRefresh(sessionId: Long? = null, force: Boolean = false) {
        val actor = currentScopeKey()
        syncScheduler.enqueueCacheRefresh(sessionId, force, actor.first, actor.second)
    }

    suspend fun currentScopeKey(): Pair<Long, Long> {
        val current = sessionStore.current()
        return (current.user?.id ?: 0L) to (current.currentNamespace?.id ?: 0L)
    }

    suspend fun matchesScope(userId: Long, namespaceId: Long): Boolean {
        val current = sessionStore.current()
        return current.user?.id == userId && current.currentNamespace?.id == namespaceId
    }

    private suspend fun buildSummary(
        userId: Long,
        namespaceId: Long,
        sessionId: Long,
        sessionCode: String,
        consolidationOrderCode: String = "",
        consolidationOrderName: String = "",
        hasVirtualInbound: Boolean = false,
        remoteStatus: String,
        localSession: LocalInboundSessionEntity?,
        fallbackTotal: Int = 0,
        warehouseCode: String = "",
        warehouseName: String = "",
        locationCache: WarehouseLocationCacheState = WarehouseLocationCacheState(),
        totals: InboundListTotals? = null,
    ): InboundSessionSummary {
        val counts = totals ?: run {
            val snapshots = dao.snapshots(userId, namespaceId, sessionId)
            val progress = calculateInboundProgress(snapshots, dao.itemsForSession(userId, namespaceId, sessionId))
            InboundListTotals(
                sessionId = sessionId,
                total = snapshots.size,
                completed = snapshots.count(LocalInboundSnapshotEntity::isCompletedPhysicalInbound),
                centerPending = snapshots.count(LocalInboundSnapshotEntity::isPendingPhysicalInbound),
                remaining = progress.remaining,
                exceptions = snapshots.count { !it.eligible },
                virtual = snapshots.any { it.canScanRebind || it.locationCode.isVirtualInboundLocation() },
                rebindable = snapshots.count { it.eligible && (it.canScanRebind || it.locationCode.isVirtualInboundLocation() || it.status == "local_void") },
                local = progress.localContribution,
                pending = progress.pending,
                conflicts = progress.conflicts,
                rejected = progress.rejected,
            )
        }
        return InboundSessionSummary(
            sessionId = sessionId,
            sessionCode = sessionCode.ifBlank { "RS-$sessionId" },
            consolidationOrderCode = consolidationOrderCode.ifBlank { localSession?.consolidationOrderCode.orEmpty() },
            consolidationOrderName = consolidationOrderName.ifBlank { localSession?.consolidationOrderName.orEmpty() },
            warehouseCode = warehouseCode.ifBlank { localSession?.warehouseCode.orEmpty() },
            warehouseName = warehouseName.ifBlank { localSession?.warehouseName.orEmpty() },
            remoteStatus = remoteStatus,
            totalCount = localSession?.totalCount?.takeIf { it > 0 } ?: counts.total.takeIf { it > 0 } ?: fallbackTotal,
            inboundedCount = if (localSession?.snapshotComplete == true) counts.completed else localSession?.inboundedCount ?: 0,
            localAssignedCount = counts.local,
            remainingCount = if (localSession?.snapshotComplete == true) counts.remaining else fallbackTotal,
            centerPendingCount = if (localSession?.snapshotComplete == true) counts.centerPending else localSession?.unassignedCount ?: counts.remaining,
            pendingCount = counts.pending,
            conflictCount = counts.conflicts,
            rejectedCount = counts.rejected,
            exceptionCount = localSession?.exceptionCount?.takeIf { it >= 0 } ?: counts.exceptions,
            hasVirtualInbound = hasVirtualInbound || localSession?.hasVirtualInbound == true || counts.virtual,
            rebindableCount = counts.rebindable,
            lastSyncAt = localSession?.lastSyncSuccessAt ?: 0,
            snapshotComplete = localSession?.snapshotComplete == true,
            locationCacheComplete = locationCache.complete,
            locationCacheRefreshedAt = locationCache.refreshedAt,
            productCacheComplete = localSession?.productCacheComplete == true,
            productCacheAt = localSession?.productCacheAt ?: 0,
            // The center service is authoritative when online. Local status only
            // describes pending/offline work and must not override a remote state.
            status = normalizeRemoteInboundStatus(remoteStatus).ifBlank { localSession?.status ?: InboundSessionStatus.Active.value },
        )
    }

    private suspend fun recomputeSession(userId: Long, namespaceId: Long, sessionId: Long, remoteStatus: String) {
        val session = dao.session(userId, namespaceId, sessionId) ?: return
        val summary =
            buildSummary(
                userId = userId,
                namespaceId = namespaceId,
                sessionId = sessionId,
                sessionCode = session.sessionCode,
                remoteStatus = remoteStatus,
                localSession = session,
            )
        val status =
            when {
                summary.conflictCount > 0 -> InboundSessionStatus.ConflictPending.value
                summary.rejectedCount > 0 -> InboundSessionStatus.Failed.value
                summary.pendingCount > 0 && summary.remainingCount == 0 -> InboundSessionStatus.LocalCompletePendingSync.value
                summary.pendingCount > 0 -> InboundSessionStatus.Active.value
                summary.snapshotComplete &&
                    session.unassignedCount == 0 &&
                    summary.remainingCount == 0 -> InboundSessionStatus.Complete.value
                else -> InboundSessionStatus.Active.value
            }
        dao.upsertSession(session.copy(status = status, updatedAt = System.currentTimeMillis()))
    }

    private suspend fun recomputeBatches(userId: Long, namespaceId: Long, sessionId: Long) {
        dao.batches(userId, namespaceId, sessionId).filterNot { it.status == InboundBatchStatus.Draft.value }.forEach { batch ->
            val items = dao.itemsForBatch(batch.id)
            val status =
                when {
                    items.any { it.status == InboundItemStatus.ConflictPending.value } -> InboundBatchStatus.ConflictPending.value
                    items.any { it.status == InboundItemStatus.Rejected.value } -> InboundBatchStatus.Failed.value
                    items.any {
                        it.status in
                            setOf(
                                InboundItemStatus.Pending.value,
                                InboundItemStatus.Syncing.value,
                            )
                    } -> InboundBatchStatus.Pending.value
                    else -> InboundBatchStatus.Synced.value
                }
            dao.updateBatchStatus(batch.id, status, batch.completedAt)
        }
    }

    private suspend fun findConflict(userId: Long, namespaceId: Long, requestId: String): LocalInboundItemEntity =
        dao.item(userId, namespaceId, requestId)?.takeIf { it.status == InboundItemStatus.ConflictPending.value }
            ?: throw InboundClientException(InboundClientError.ConflictNotFound)

    private suspend fun scope(): LocalInboundScope {
        val session = sessionStore.current()
        return LocalInboundScope(session.user?.id ?: 0, session.currentNamespace?.id ?: 0)
    }
}

internal fun LocalInboundSessionEntity.isSnapshotStale(now: Long = System.currentTimeMillis()): Boolean =
    !snapshotComplete || snapshotAt <= 0 || now - snapshotAt >= INBOUND_SNAPSHOT_MAX_AGE_MILLIS

data class InboundDownloadProgress(val userId: Long, val namespaceId: Long, val sessionId: Long, val processed: Int, val total: Int, val phase: String = "download")

private data class LocalInboundScope(val userId: Long, val namespaceId: Long)

private data class AuthoritativeInboundLocation(
    val boxPlanId: Long,
    val warehouseLocationId: Long,
    val location: String,
)

internal fun FscmApiException.inboundStandardCode(): Int =
    (payload as? JsonObject)?.get("code")?.jsonPrimitive?.intOrNull ?: statusCode

private fun FscmApiException.authoritativeLocation(): AuthoritativeInboundLocation {
    val data = runCatching { (payload as JsonObject)["data"]?.jsonObject }.getOrNull()
    return AuthoritativeInboundLocation(
        boxPlanId =
        data?.get("box_plan_id")?.jsonPrimitive?.longOrNull
            ?: data?.get("id")?.jsonPrimitive?.longOrNull
            ?: 0,
        warehouseLocationId = data?.get("warehouse_location_id")?.jsonPrimitive?.longOrNull ?: 0,
        location = data?.get("location_code")?.jsonPrimitive?.contentOrNull.orEmpty(),
    )
}

private fun InboundClientError.inboundLocationErrorCode(): Int =
    when (this) {
        InboundClientError.LocationNotFound -> INBOUND_LOCATION_NOT_FOUND_CODE
        InboundClientError.LocationInactive -> INBOUND_LOCATION_INACTIVE_CODE
        InboundClientError.LocationWarehouseMismatch -> INBOUND_LOCATION_WAREHOUSE_MISMATCH_CODE
        else -> 0
    }

internal fun inboundScanRequest(item: LocalInboundItemEntity): JsonObject =
    buildJsonObject {
        put("scanned_at", java.time.Instant.ofEpochMilli(item.scannedAt).toString())
        put("raw_code", item.rawCode)
        put("warehouse_location_id", item.localWarehouseLocationId)
        put("location_code", item.localLocationCode)
        put("request_id", item.requestId)
        put("operation_mode", "scan")
    }

internal fun inboundBatchScanRequest(batchId: String, items: List<LocalInboundItemEntity>): JsonObject =
    buildJsonObject {
        val first = items.first()
        put("batch_id", batchId)
        put("warehouse_location_id", first.localWarehouseLocationId)
        put("location_code", first.localLocationCode)
        put("operation_mode", "scan")
        put("confirm_receipt", false)
        put(
            "items",
            buildJsonArray {
                items.forEach { item ->
                    add(
                        buildJsonObject {
                            put("request_id", item.requestId)
                            put("scanned_at", java.time.Instant.ofEpochMilli(item.scannedAt).toString())
                            put("box_plan_id", item.boxPlanId)
                            put("raw_code", item.rawCode)
                            // Sending the replacement label as a second physical identifier makes the
                            // center journal see two different cartons when a verified old label is used.
                            if (item.rawCode.isBlank() || item.rawCode == item.labelCode) put("box_no", item.labelCode)
                        },
                    )
                }
            },
        )
    }

internal fun groupInboundSyncItems(
    items: List<LocalInboundItemEntity>,
    batchSize: Int = INBOUND_BATCH_SIZE,
): List<List<LocalInboundItemEntity>> =
    items
        .groupBy { listOf(it.userId, it.namespaceId, it.batchId, it.sessionId, it.localWarehouseLocationId, it.localLocationCode) }
        .values
        .flatMap { it.chunked(batchSize) }

internal fun pendingInboundProducts(
    products: List<LocalInboundProductSummaryEntity>,
    query: String = "",
): List<LocalInboundProductSummaryEntity> {
    val keyword = query.trim().lowercase(Locale.ROOT)
    return products
        .asSequence()
        .filter { it.pendingBoxCount > 0 }
        .filter {
            keyword.isBlank() ||
                it.productCode.lowercase(Locale.ROOT).contains(keyword) ||
                it.productName.lowercase(Locale.ROOT).contains(keyword)
        }
        .sortedWith(compareByDescending<LocalInboundProductSummaryEntity> { it.pendingBoxCount }.thenBy { it.productCode })
        .toList()
}

internal fun inboundCorrectionRequest(
    item: LocalInboundItemEntity,
    correctionRequestId: String,
): JsonObject =
    buildJsonObject {
        put("expected_location_code", item.remoteLocationCode)
        put("warehouse_location_id", item.localWarehouseLocationId)
        put("location_code", item.localLocationCode)
        put("reason", "移动端离线入库冲突，用户确认采用本地库位")
        put("request_id", correctionRequestId)
    }

private fun ReceivingInboundItem.isInboundEligible(): Boolean =
    !manualReceived && (recoverableVoid || (status.lowercase() !in INELIGIBLE_INBOUND_STATUSES && inboundStatus.lowercase() !in setOf("exception", "invalid")))

private fun ReceivingSession.isInboundCacheCandidate(): Boolean =
    status.trim().lowercase() !in CANCELLED_RECEIVING_SESSION_STATUSES &&
        (normalizeRemoteInboundStatus(inboundStatus) != InboundSessionStatus.Complete.value || hasVirtualInbound || hasLocalVoidRecovery)

internal fun String.trimScannerSuffix(): String = trim { it.isWhitespace() || it == '\u0000' || it == '\uFEFF' }

private fun String.isVirtualInboundLocation(): Boolean =
    trim().equals(VIRTUAL_INBOUND_LOCATION_CODE, ignoreCase = true)

private fun String?.isNullOrVirtualInboundLocation(): Boolean =
    isNullOrBlank() || orEmpty().isVirtualInboundLocation()

private fun String.isBlankOrVirtualInboundLocation(): Boolean =
    isBlank() || isVirtualInboundLocation()

private fun String.toInboundEpochMillis(): Long =
    takeIf(String::isNotBlank)
        ?.let { runCatching { Instant.parse(it).toEpochMilli().coerceAtLeast(0) }.getOrDefault(0) }
        ?: 0

private val INELIGIBLE_INBOUND_STATUSES = setOf("shortage_marked", "adjusted_out", "shorted", "cancelled", "voided", "exception")
private val CANCELLED_RECEIVING_SESSION_STATUSES = setOf("cancelled", "canceled")
private val TERMINAL_INBOUND_ITEM_STATUSES =
    setOf(
        InboundItemStatus.Synced.value,
        InboundItemStatus.RemoteAccepted.value,
        InboundItemStatus.RemoteOverridden.value,
    )
private const val VIRTUAL_INBOUND_LOCATION_CODE = "FSCM-VIRTUAL-INBOUND"
private const val SNAPSHOT_PAGE_SIZE = 200
private const val INBOUND_BATCH_SIZE = 100
private const val INBOUND_SNAPSHOT_MAX_AGE_MILLIS = 12 * 60 * 60 * 1000L
private const val INBOUND_LOCATION_CONFLICT_CODE = 40942
private const val INBOUND_CONCURRENT_CHANGE_CODE = 40943
private const val INBOUND_LOCATION_NOT_FOUND_CODE = 42244
private const val INBOUND_LOCATION_INACTIVE_CODE = 42245
private const val INBOUND_LOCATION_WAREHOUSE_MISMATCH_CODE = 42246

data class ReferenceSyncReport(
    val userId: Long = 0,
    val namespaceId: Long = 0,
    val running: Boolean = false,
    val errors: List<String> = emptyList(),
    val completedAt: Long = 0,
    val locations: WarehouseLocationCacheState? = null,
    val skus: ReferenceCacheMeta? = null,
    val detailSessionId: Long? = null,
    val detailsUpdated: Boolean? = null,
    val detailError: String = "",
)
