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
import kotlinx.serialization.encodeToString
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

// Paged cache with gaps in the ID space. A conversion should need two metadata
// requests, no shared bodies, and a fresh cabinet projection for all 4,425 rows.
internal suspend fun prepareLegacyUpgrade(dao: OfflineCacheDao): suspend () -> Unit {
    val target = CatalogTarget(ContainerScope(2, 3, 44), "WH", 55, 0)
    val rows = (0L until 4425L).map { n ->
        val id = n / 69 * 100 + n % 69 + 1
        ContainerBox(id, label = "TEST-$id", sku = "SKU-$id", quantity = 200, planned = true)
    }
    val store = WarehouseCatalogStore(dao, Json)
    val pages = rows.chunked(100)
    fun entry(suffix: String, body: String) =
        OfflineCacheEntity(userId = 2, namespaceId = 3, cacheKey = target.legacy + suffix, payload = body, updatedAt = 1)
    dao.upsertAll(pages.mapIndexed { i, page -> entry(i.toString(), Json.encodeToString(page)) } + entry("", pages.size.toString()))
    assertTrue(store.cached(target)?.boxes == rows)
    val groups = rows.chunked(69)
    return {
        var calls = 0
        val result = store.refresh(target, { true }) { params ->
            calls++
            val after = params.getValue("after_id").toLong()
            val pending = groups.filter { it.first().plan > after }
            val batch = pending.take(50)
            val hashes = params.getValue("known").split(",")
            assertEquals(batch.size, hashes.size)
            val blocks = batch.zip(hashes) { boxes, hash ->
                CatalogBlock(boxes.first().plan, boxes.last().plan, hash, List(boxes.size) { 64 })
            }
            CatalogPage(
                next = if (batch.size < pending.size) batch.last().last().plan else 0,
                protocol = 1,
                warehouse = target.warehouse,
                session = target.scope.session,
                container = target.container,
                cycle = target.cycle,
                blocks = blocks,
                count = batch.sumOf { it.size },
            )
        }
        assertEquals(2, calls)
        assertTrue(result.boxes == rows.map { it.copy(planned = false, unplanned = true) })
        assertTrue(WarehouseCatalogStore(dao, Json).cached(target)?.boxes == result.boxes)
    }
}
