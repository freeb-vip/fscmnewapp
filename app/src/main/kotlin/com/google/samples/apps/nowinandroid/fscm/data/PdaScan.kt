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

internal const val PDA_PERMISSION = "mobile-app:order-statistics"
internal val pdaEntries = mapOf("pda_inspection" to "INSPECTION", "pda_packing" to "PACKING")

@Entity(
    tableName = "pda_scans",
    indices = [
        Index(value = ["scope", "at", "number"]),
        Index(value = ["userId", "namespaceId", "state", "nextCheck"]),
    ],
)
data class PdaScan(
    @PrimaryKey val id: String,
    val scope: String,
    val userId: Long,
    val namespaceId: Long,
    val device: String,
    val operation: String,
    val raw: String,
    val number: String,
    val at: Long,
    val trusted: Boolean,
    val repeated: Boolean = false,
    val state: String = "queued",
    val nextCheck: Long = 0,
)

@Dao
interface PdaScanDao {
    @Insert
    suspend fun insert(row: PdaScan)

    @Query("SELECT EXISTS(SELECT 1 FROM pda_scans WHERE scope=:scope AND at>=:start AND at<:end AND number=:number)")
    suspend fun seen(scope: String, number: String, start: Long, end: Long): Boolean

    @Transaction
    suspend fun capture(row: PdaScan, start: Long, end: Long): Boolean {
        val repeated = seen(row.scope, row.number, start, end)
        insert(row.copy(repeated = repeated))
        return repeated
    }

    @Query("SELECT COUNT(DISTINCT number) FROM pda_scans WHERE scope=:scope AND at>=:start AND at<:end")
    fun count(scope: String, start: Long, end: Long): Flow<Int>

    @Query("SELECT * FROM pda_scans WHERE scope=:scope ORDER BY at DESC, rowid DESC LIMIT 10")
    fun recent(scope: String): Flow<List<PdaScan>>

    @Query("SELECT * FROM pda_scans WHERE userId=:user AND namespaceId=:ns AND state IN ('queued','pending','review') AND nextCheck<=:now ORDER BY nextCheck, rowid LIMIT 100")
    suspend fun due(user: Long, ns: Long, now: Long): List<PdaScan>

    @Query("UPDATE pda_scans SET state=:state, nextCheck=:next WHERE id=:id")
    suspend fun update(id: String, state: String, next: Long)
}

internal val PDA_MIGRATION_23_24 = object : Migration(23, 24) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE pda_scans (id TEXT NOT NULL PRIMARY KEY, scope TEXT NOT NULL, userId INTEGER NOT NULL, namespaceId INTEGER NOT NULL, device TEXT NOT NULL, operation TEXT NOT NULL, raw TEXT NOT NULL, number TEXT NOT NULL, at INTEGER NOT NULL, trusted INTEGER NOT NULL, repeated INTEGER NOT NULL, state TEXT NOT NULL, nextCheck INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX index_pda_scans_scope_at_number ON pda_scans(scope,at,number)")
        db.execSQL("CREATE INDEX index_pda_scans_userId_namespaceId_state_nextCheck ON pda_scans(userId,namespaceId,state,nextCheck)")
    }
}
