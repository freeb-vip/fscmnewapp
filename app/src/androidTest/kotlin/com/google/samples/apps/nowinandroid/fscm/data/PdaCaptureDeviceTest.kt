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
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PdaCaptureDeviceTest {
    @Test
    fun burstSurvivesDelayedReceiptRestartAndMidnight() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "pda-capture-test-${System.nanoTime()}"
        suspend fun withDatabase(block: suspend (FscmDatabase) -> Unit) {
            val db = Room.databaseBuilder(context, FscmDatabase::class.java, name).build()
            try {
                block(db)
            } finally {
                db.close()
            }
        }
        val scope = PdaScope(ShippingScope(2, 3), "test-device", "PACKING", ZoneId.of("Asia/Bangkok"))
        val day = scope.day(System.currentTimeMillis())
        val at = day.second - 2000
        fun row(i: Int) = PdaScan("id-$i", scope.key, 2, 3, scope.device, scope.operation, "T$i", "T$i", at + i, false)
        try {
            withDatabase { db ->
                val dao = db.pdaScans()
                assertFalse(dao.capture(row(0), day.first, day.second))
                val uploading = CompletableDeferred<Unit>()
                val delayedReceipt = launch {
                    val failure = runCatching {
                        drainPdaScans(db, scope.actor) { batch ->
                            assertEquals(listOf("id-0"), batch.map { it.id })
                            uploading.complete(Unit)
                            delay(10000)
                            throw java.io.IOException("test: response lost after upload")
                        }
                    }.exceptionOrNull()
                    assertTrue(failure is java.io.IOException)
                }
                uploading.await()
                for (i in 1 until 100) assertFalse(dao.capture(row(i), day.first, day.second))
                assertFalse(delayedReceipt.isCompleted)
                assertEquals(100, dao.count(scope.key, day.first, day.second).first())
                assertTrue(dao.capture(row(0).copy(id = "rescan", at = at + 100), day.first, day.second))
                delayedReceipt.join()
            }
            withDatabase { db ->
                val dao = db.pdaScans()
                assertEquals(100, dao.count(scope.key, day.first, day.second).first())
                assertEquals("rescan", dao.recent(scope.key).first().first().id)
                assertEquals(100, dao.due(2, 3, day.second - 1).size)
                assertTrue(dao.due(4, 3, day.second).isEmpty())
                assertTrue(dao.due(2, 4, day.second).isEmpty())
                val sent = mutableListOf<String>()
                val firstPass = drainPdaScans(db, scope.actor) { batch ->
                    assertTrue(batch.size <= 100 && batch.all { it.state == "queued" })
                    sent.addAll(batch.map { it.id })
                    batch.filterNot { it.id == "id-7" }.map { ScanReceipt(it.id, 1L, "pending") }
                }
                assertFalse(firstPass)
                assertEquals(101, sent.distinct().size)
                assertTrue("id-0" in sent)
                val retried = mutableListOf<String>()
                assertTrue(
                    drainPdaScans(db, scope.actor, System.currentTimeMillis() + 30000) { batch ->
                        retried.addAll(batch.filter { it.state == "queued" }.map { it.id })
                        batch.map { ScanReceipt(it.id, 1L, "accepted") }
                    },
                )
                assertEquals(listOf("id-7"), retried)
                assertTrue(dao.recent(scope.key).first().all { it.state == "accepted" })
                val tomorrow = scope.day(day.second)
                assertFalse(dao.capture(row(0).copy(id = "tomorrow", at = day.second), tomorrow.first, tomorrow.second))
                assertEquals(1, dao.count(scope.key, tomorrow.first, tomorrow.second).first())
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}
