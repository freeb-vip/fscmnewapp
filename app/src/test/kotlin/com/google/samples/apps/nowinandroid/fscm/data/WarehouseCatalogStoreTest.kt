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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class WarehouseCatalogStoreTest {
    private val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), FscmDatabase::class.java)
        .allowMainThreadQueries().build()
    private val dao = db.offlineCacheDao()
    private val a = CatalogTarget(ContainerScope(7, 9, 24), "WH", 101, 1)
    private val b = CatalogTarget(ContainerScope(7, 9, 23), "WH", 202, 1)
    private val stock = listOf(
        ContainerBox(2, label = "A", planned = true, eligible = true, inContainer = true),
        ContainerBox(105, label = "B", sku = "Blue", received = true, receivedHere = true, location = "L1", inContainer = true),
    )

    private fun store() = WarehouseCatalogStore(dao, Json)

    private fun page(target: CatalogTarget, rows: List<ContainerBox>, known: String? = null): CatalogPage {
        val blocks = legacyBlocks(rows, Json).map { if (it.hash in known.orEmpty().split(",")) it.copy(content = null) else it }
        return CatalogPage(
            next = 0,
            protocol = 1,
            warehouse = target.warehouse,
            session = target.scope.session,
            container = target.container,
            cycle = target.cycle,
            blocks = blocks,
            count = rows.size,
        )
    }

    @After
    fun close() = db.close()

    @Test
    fun preloadSharesOnlyVerifiedContentAndReadsLatestProjectionAtOpen() = runBlocking {
        val writer = store()
        writer.refresh(a, { true }) { page(a, stock) }
        val other = stock.map { it.copy(planned = false, unplanned = true, receivedHere = false) }
        writer.refresh(b, { true }) { page(b, other, it["known"]) }
        val reader = WarehouseCatalogStore(
            object : OfflineCacheDao by dao {
                var reads = 0
                override suspend fun findKeys(user: Long, namespace: Long, keys: List<String>): List<OfflineCacheEntity> {
                    check(++reads == 1)
                    return dao.findKeys(user, namespace, keys)
                }
            },
            Json,
        )
        assertEquals(0, reader.warm(a.copy(warehouse = "OTHER")))
        assertEquals(0, reader.warm(a.copy(scope = a.scope.copy(user = 8))))
        assertEquals(0, reader.warm(a.copy(cycle = 2)))
        assertEquals(2, reader.warm(a))
        val latest = stock.map { it.copy(received = true, receivedHere = true, eligible = false) }
        writer.refresh(a, { true }) { page(a, latest, it["known"]) }
        assertEquals(other, reader.cached(b)?.boxes)
        assertEquals(other.first(), reader.cached(b)?.lookup(listOf("a"), emptyList()))
        assertEquals(latest, reader.cached(a)?.boxes)
        assertEquals(latest.first(), reader.cached(a)?.lookup(listOf("a"), emptyList()))
        assertEquals(0, reader.warm(b))
    }

    @Test
    fun changedAndRemovedLabelsInvalidateTheWholeLookup() = runBlocking {
        val writer = store()
        writer.refresh(a, { true }) { page(a, stock) }
        val reader = store()
        assertEquals(2, reader.warm(a))
        val updated = listOf(stock.first().copy(label = "NEW"), stock.last())
        writer.refresh(a, { true }) { page(a, updated, it["known"]) }
        val reopened = requireNotNull(reader.cached(a))
        assertNull(reopened.lookup(listOf("a"), emptyList()))
        assertEquals(updated.first(), reopened.lookup(listOf("new"), emptyList()))
        val only = reader.refresh(b, { true }) { page(b, updated.take(1), it["known"]) }
        assertNull(only.lookup(listOf("B"), emptyList()))
        assertEquals(updated.first(), only.lookup(listOf("NEW"), emptyList()))
        assertEquals(updated.last(), reopened.lookup(listOf("B"), emptyList()))
    }

    @Test
    fun openingDoesNotWaitForSpeculativeDiskRead() = runBlocking {
        store().refresh(a, { true }) { page(a, stock) }
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val reader = WarehouseCatalogStore(
            object : OfflineCacheDao by dao {
                override suspend fun findKeys(user: Long, namespace: Long, keys: List<String>): List<OfflineCacheEntity> {
                    if (started.complete(Unit)) release.await()
                    return dao.findKeys(user, namespace, keys)
                }
            },
            Json,
        )
        withTimeout(5_000) {
            val warming = async { reader.warm(a) }
            started.await()
            assertEquals(0, reader.warm(a))
            assertEquals(stock, reader.cached(a)?.boxes)
            release.complete(Unit)
            assertEquals(0, warming.await())
        }
    }

    @Test
    fun damagedPreloadCannotPopulateOfflineCatalog() = runBlocking {
        store().refresh(a, { true }) { page(a, stock) }
        val key = dao.catalogKeys(7, 9, a.prefix + "*").first()
        val entry = requireNotNull(dao.find(7, 9, key))
        dao.upsert(entry.copy(payload = "[]"))
        val reader = store()
        assertFails { reader.warm(a) }
        assertFails { reader.cached(a) }
        dao.upsert(entry)
        assertEquals(stock, reader.cached(a)?.boxes)
    }

    @Test
    fun lookupRetainsBlankRepeatedAndAmbiguousCodeRules() {
        val first = ContainerBox(1, uid = " a ", number = "A", label = "a")
        val second = ContainerBox(2, uid = "b", number = " c ", label = "C")
        val catalog = ContainerCatalog(listOf(first, second, ContainerBox(3, label = "B")))
        assertEquals(first, catalog.lookup(listOf("a"), emptyList()))
        assertEquals(second, catalog.lookup(listOf("c"), listOf(2L)))
        assertNull(catalog.lookup(listOf(""), emptyList()))
        assertNull(catalog.lookup(listOf("b"), emptyList()))
        assertNull(catalog.lookup(listOf("A"), listOf(3L)))
    }

    @Test
    fun sharedContentNeverSharesPlannedReceivedOrExceptionEligibility() = runBlocking {
        val repo = store()
        repo.refresh(a, { true }) { page(a, stock) }
        val other = stock.map { it.copy(inContainer = false, planned = false, unplanned = true, receivedHere = false, exceptionEligible = false) }
        val keys = dao.catalogKeys(7, 9, a.prefix + "*")
        assertEquals(2, keys.size)
        repo.refresh(b, { true }) { query ->
            page(b, other, query["known"]).also { response -> assertTrue(response.blocks!!.all { it.content == null }) }
        }
        assertEquals(keys, dao.catalogKeys(7, 9, a.prefix + "*"))
        val reopened = store()
        assertEquals(stock, reopened.cached(a)?.boxes)
        assertEquals(other, reopened.cached(b)?.boxes)
        assertNull(reopened.cached(a.copy(scope = a.scope.copy(ns = 8))))
        assertNull(reopened.cached(a.copy(scope = a.scope.copy(user = 6))))
        assertNull(reopened.cached(a.copy(cycle = 2)))
        assertNotEquals(a.prefix, a.copy(warehouse = "WH2").prefix)
    }

    @Test
    fun interruptedWrongCycleAndCorruptUpdatesNeverPublishPartialDirectory() = runBlocking {
        val repo = store()
        repo.refresh(a, { true }) { page(a, stock) }
        val fresh = page(a, listOf(stock.first().copy(label = "new")))
        assertFails {
            repo.refresh(a, { true }) { query ->
                if (query["after_id"] == "0") fresh.copy(next = 2) else error("offline")
            }
        }
        assertFails { repo.refresh(a, { true }) { fresh.copy(cycle = 2) } }
        assertFails { repo.refresh(a, { true }) { fresh.copy(warehouse = "WH2") } }
        assertFails { repo.refresh(a, { true }) { fresh.copy(count = 2) } }
        assertFails { repo.refresh(a, { true }) { fresh.copy(blocks = fresh.blocks!!.map { it.copy(content = "[]") }) } }
        assertFails { repo.refresh(a, { true }) { fresh.copy(next = 9) } }
        assertFails { repo.refresh(a, { false }) { fresh } }
        assertEquals(stock, store().cached(a)?.boxes)
        val changed = listOf(stock.first().copy(label = "new"))
        repo.refresh(a, { true }) { fresh }
        assertEquals(changed, store().cached(a)?.boxes)
        assertEquals(1, dao.catalogKeys(7, 9, a.prefix + "*").size)
    }

    @Test
    fun legacyCacheOpensOfflineAndLegacyServerUpgradesWithoutLosingOtherViews() = runBlocking {
        fun row(name: String, payload: String) = OfflineCacheEntity(userId = 7, namespaceId = 9, cacheKey = name, payload = payload, updatedAt = 10)
        dao.upsertAll(listOf(row(a.legacy, "1"), row(a.legacy + "0", Json.encodeToString(stock))))
        val repo = store()
        assertEquals(0, repo.warm(a))
        assertEquals(stock, repo.cached(a)?.boxes)
        repo.refresh(a, { true }) { query ->
            if (query["after_id"] == "0") CatalogPage(stock.take(1), 2) else CatalogPage(stock.drop(1), 0)
        }
        repo.refresh(b, { true }) { CatalogPage(stock, 0) }
        repo.refresh(a, { true }) { CatalogPage(emptyList(), 0) }
        assertEquals(2, dao.catalogKeys(7, 9, a.prefix + "*").size)
        assertEquals(stock, store().cached(b)?.boxes)
        assertEquals(emptyList(), store().cached(a)?.boxes)
    }

    @Test
    fun missingBlockCanBeFetchedAgainAndNewCycleRequiresItsOwnIndex() = runBlocking {
        store().refresh(a, { true }) { page(a, stock) }
        dao.deleteCatalogPages(7, 9, dao.catalogKeys(7, 9, a.prefix + "*").take(1))
        val restarted = store()
        assertFails { restarted.cached(a) }
        restarted.refresh(a, { true }) { query ->
            page(a, stock, query["known"]).also { response -> assertEquals(1, response.blocks!!.count { it.content != null }) }
        }
        assertEquals(stock, store().cached(a)?.boxes)
    }
}
