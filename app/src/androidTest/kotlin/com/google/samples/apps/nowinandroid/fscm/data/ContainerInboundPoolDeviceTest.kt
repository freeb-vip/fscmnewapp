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

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import net.zetetic.database.sqlcipher.SQLiteConnection
import net.zetetic.database.sqlcipher.SQLiteDatabaseHook
import net.zetetic.database.sqlcipher.SQLiteGlobal
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.Test
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class ContainerInboundPoolDeviceTest {
    @Test
    fun readersOverlappingReceiptDoNotExpandTheScannerPool() = runBlocking {
        val original = SQLiteGlobal.getWALConnectionPoolSize()
        try {
            loadFscmSqlCipher()
            val limit = SQLiteGlobal.getWALConnectionPoolSize()
            if (InstrumentationRegistry.getArguments().getString("comparePool") == "1") {
                SQLiteGlobal.setWALConnectionPoolSize(10)
                exercise(10)
                SQLiteGlobal.setWALConnectionPoolSize(limit)
            }
            val opened = exercise(limit)
            if (Build.MODEL.equals("i6310", ignoreCase = true)) {
                assertEquals(1, limit)
                assertEquals(1, opened)
            } else {
                assertEquals(original, limit)
            }
        } finally {
            SQLiteGlobal.setWALConnectionPoolSize(original)
        }
    }

    private suspend fun exercise(limit: Int): Int {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val name = "pool-test-" + UUID.randomUUID()
        val connections = AtomicInteger()
        val hook = object : SQLiteDatabaseHook {
            override fun preKey(connection: SQLiteConnection) {
                Log.i("InboundPoolTest", "limit=$limit opening connection=" + connections.incrementAndGet())
            }

            override fun postKey(connection: SQLiteConnection) = Unit
        }
        val key = UUID.randomUUID().toString().encodeToByteArray()
        val db = Room.databaseBuilder(app, FscmDatabase::class.java, name)
            .openHelperFactory(SupportOpenHelperFactory(key, hook, false)).build()
        try {
            val dao = db.containerInbound()
            val run = ContainerRun(userId = 2, namespaceId = 3, sessionId = 4, containerId = 5, device = "test", warehouse = "WH")
            dao.create(run)
            val wal = db.openHelper.writableDatabase.isWriteAheadLoggingEnabled
            // Independent reads during a write, like the workbench and upload worker.
            // Never await a reader while holding the transaction.
            withTimeout(30000) {
                repeat(2) { index ->
                    val seq = index + 1L
                    val start = System.nanoTime()
                    coroutineScope {
                        val writing = CompletableDeferred<Unit>()
                        val detail = async(Dispatchers.IO) {
                            writing.await()
                            dao.snapshot(run.id)
                        }
                        val upload = async(Dispatchers.IO) {
                            writing.await()
                            dao.pending(run.id)
                        }
                        db.withTransaction {
                            dao.add(
                                ContainerEvent(
                                    runId = run.id, userId = 2, namespaceId = 3, seq = seq, raw = "BOX$seq", plan = seq,
                                    location = "A01", at = "", operator = "test", status = "local", unplanned = false,
                                ),
                            )
                            dao.advance(run.id, seq)
                            writing.complete(Unit)
                            delay(50)
                        }
                        val committed = System.nanoTime()
                        detail.await()
                        upload.await()
                        val complete = System.nanoTime()
                        Log.i("InboundPoolTest", "limit=$limit wal=$wal seq=$seq writeMs=" + (committed - start) / 1000000 + " totalMs=" + (complete - start) / 1000000)
                    }
                    assertEquals(seq, assertNotNull(dao.run(run.id)).lastSeq)
                    assertEquals((seq downTo 1L).toList(), dao.snapshot(run.id).map { it.seq })
                    assertEquals(seq.toInt(), dao.pending(run.id).size)
                }
            }
            return connections.get()
        } finally {
            db.close()
            key.fill(0)
            app.deleteDatabase(name)
        }
    }
}
