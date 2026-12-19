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
import android.util.Log
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WarehouseCatalogDeviceTest {
    @Test
    fun sameWarehouseReusesAllBlocksAndOneChangedBoxInvalidatesOneBlock() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(app, FscmDatabase::class.java).build()
        try {
            val a = CatalogTarget(ContainerScope(1, 2, 24), "WH", 10, 3)
            val b = CatalogTarget(ContainerScope(1, 2, 23), "WH", 11, 4)
            val rows = (1L..4425L).map { id ->
                ContainerBox(
                    id, label = "TEST-$id", sku = "sku-$id", quantity = 200,
                    planned = id <= 773, inContainer = id <= 773, eligible = true,
                    exceptionEligible = id <= 773, unplanned = id > 773,
                )
            }
            val store = WarehouseCatalogStore(db.offlineCacheDao(), Json)
            suspend fun sync(target: CatalogTarget, boxes: List<ContainerBox>, expectedBodies: Int) {
                val blocks = legacyBlocks(boxes, Json)
                var bodies = 0
                val result = store.refresh(target, { true }) { params ->
                    val known = params["known"].orEmpty().split(",")
                    val after = params.getValue("after_id").toLong()
                    val pending = blocks.filter { it.first > after }
                    val batch = pending.take(if (expectedBodies > 1) 5 else 50).map {
                        if (it.hash in known) it.copy(content = null) else it.also { bodies++ }
                    }
                    CatalogPage(
                        next = if (batch.size < pending.size) batch.last().last else 0,
                        protocol = 1,
                        warehouse = target.warehouse,
                        session = target.scope.session,
                        container = target.container,
                        cycle = target.cycle,
                        blocks = batch,
                        count = batch.sumOf { it.flags.size },
                    )
                }
                assertEquals(expectedBodies, bodies)
                assertTrue(boxes == result.boxes)
                Log.i("InboundDeviceTest", "catalog simulation session=${target.scope.session} blocks=${blocks.size} downloaded=$bodies")
            }
            sync(a, rows, 45)
            val other = rows.map {
                val here = it.plan in 774..1314
                it.copy(planned = here, inContainer = here, exceptionEligible = here, unplanned = !here)
            }
            sync(b, other, 0)
            val updated = other.toMutableList()
            updated[800] = updated[800].copy(sku = "test-changed")
            sync(b, updated, 1)
            val restarted = WarehouseCatalogStore(db.offlineCacheDao(), Json)
            assertEquals(45, restarted.warm(a))
            assertTrue(rows == restarted.cached(a)?.boxes)
            assertTrue(updated == restarted.cached(b)?.boxes)
        } finally {
            db.close()
        }
    }
}
