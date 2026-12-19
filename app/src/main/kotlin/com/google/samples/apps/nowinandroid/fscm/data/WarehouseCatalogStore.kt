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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.util.Collections

internal data class CatalogTarget(val scope: ContainerScope, val warehouse: String, val container: Long, val cycle: Long) {
    init {
        require(warehouse.isNotBlank() && container > 0)
    }

    val index = "field-index:1:${scope.session}:$container:$cycle"
    val legacy = "container-box:${scope.session}:$container:$cycle:"
    val prefix = "field-page:1:${digest(warehouse.trim().uppercase())}:"
}

@Serializable
internal data class CatalogPage(
    val items: List<ContainerBox>? = null,
    @SerialName("next_after_id") val next: Long,
    val protocol: Int = 0,
    @SerialName("warehouse_code") val warehouse: String = "",
    @SerialName("container_id") val container: Long = 0,
    @SerialName("session_id") val session: Long = 0,
    @SerialName("inbound_cycle") val cycle: Long = -1,
    val blocks: List<CatalogBlock>? = null,
    val count: Int = -1,
)

@Serializable
internal data class CatalogBlock(val first: Long, val last: Long, val hash: String, val flags: List<Int>, val content: String? = null) {
    fun key(prefix: String) = prefix + first.toString().padStart(19, '0') + ":" + hash
}

@Serializable
private data class CatalogIndex(val warehouse: String, val count: Int, val blocks: List<CatalogBlock>)

private const val HEX = "0123456789abcdef"
private fun digest(text: String): String = buildString(64) {
    for (byte in MessageDigest.getInstance("SHA-256").digest(text.toByteArray())) {
        append(HEX[(byte.toInt() ushr 4) and 15])
        append(HEX[byte.toInt() and 15])
    }
}

// These bits belong to a single container projection, never to the warehouse identity.
private fun ContainerBox.flags() = (if (planned) 1 else 0) or (if (inContainer) 2 else 0) or
    (if (eligible) 4 else 0) or (if (exceptionEligible) 8 else 0) or (if (received) 16 else 0) or
    (if (receivedHere) 32 else 0) or (if (unplanned) 64 else 0)

private fun ContainerBox.project(bits: Int) = copy(
    planned = bits and 1 != 0,
    inContainer = bits and 2 != 0,
    eligible = bits and 4 != 0,
    exceptionEligible = bits and 8 != 0,
    received = bits and 16 != 0,
    receivedHere = bits and 32 != 0,
    unplanned = bits and 64 != 0,
)

internal fun legacyBlocks(rows: List<ContainerBox>, json: Json): List<CatalogBlock> =
    rows.groupBy { (it.plan - 1) / 100 }.values.map { boxes ->
        val content = json.encodeToString(boxes.map { it.project(0) })
        CatalogBlock(boxes.first().plan, boxes.last().plan, digest(content), boxes.map { it.flags() }, content)
    }

// Immutable pages are shared only inside one account, workspace and warehouse.
// The small per-cycle index is the commit point. Network calls never hold the disk mutex.
internal class WarehouseCatalogStore(private val dao: OfflineCacheDao, private val json: Json) {
    private val disk = Mutex()
    private val flights = InboundRefreshCoordinator<CatalogTarget, ContainerCatalog>()
    private val pages = LinkedHashMap<Triple<Long, Long, String>, List<ContainerBox>>(96, .75f, true)
    private var recent: Pair<CatalogTarget, ContainerCatalog>? = null
    private val invalid = Collections.synchronizedSet(mutableSetOf<Triple<Long, Long, String>>())

    private fun decode(content: String, hash: String): List<ContainerBox> {
        check(digest(content) == hash)
        return json.decodeFromString<List<ContainerBox>>(content).also { boxes ->
            check(boxes.size in 1..100 && boxes.all { it.flags() == 0 })
        }
    }

    private fun remember(key: Triple<Long, Long, String>, rows: List<ContainerBox>) {
        pages[key] = rows
        if (pages.size > 96) pages.remove(pages.keys.first())
    }

    private suspend fun read(target: CatalogTarget, blocks: List<CatalogBlock>, coldRead: Boolean = false): List<ContainerBox> {
        val (user, ns) = target.scope
        val keys = blocks.map { it.key(target.prefix) }
        // Snapshot the access-ordered map on its owner before decoding on worker threads.
        val cached = keys.map { pages[Triple(user, ns, it)] }
        val missing = keys.filterIndexed { i, _ -> blocks[i].content == null && cached[i] == null }
        val payloads = missing.chunked(200).flatMap { dao.findKeys(user, ns, it) }.associate { it.cacheKey to it.payload }
        fun decodeAt(i: Int): List<ContainerBox> {
            val block = blocks[i]
            if (block.content != null) return decode(block.content, block.hash)
            return cached[i] ?: try {
                decode(payloads.getValue(keys[i]), block.hash)
            } catch (failure: RuntimeException) {
                invalid += Triple(user, ns, keys[i])
                throw failure
            }
        }
        // One helper only for a large local read. Keep background sync single-threaded.
        val decoded = if (coldRead && missing.size >= 12) {
            coroutineScope {
                val mid = keys.size / 2
                val tail = async(Dispatchers.Default) { (mid until keys.size).map(::decodeAt) }
                (0 until mid).map(::decodeAt) + tail.await()
            }
        } else {
            keys.indices.map(::decodeAt)
        }
        val boxes = ArrayList<ContainerBox>()
        blocks.forEachIndexed { i, block ->
            val rows = decoded[i]
            check(rows.first().plan == block.first && rows.last().plan == block.last && rows.size == block.flags.size)
            rows.forEachIndexed { j, box ->
                val flags = block.flags[j]
                check(flags in 0..127 && box.plan > (boxes.lastOrNull()?.plan ?: 0L))
                boxes += box.project(flags)
            }
            remember(Triple(user, ns, keys[i]), rows)
        }
        return boxes
    }

    suspend fun cached(target: CatalogTarget): ContainerCatalog? = disk.withLock {
        val (user, ns) = target.scope
        recent?.takeIf { it.first == target }?.let { return@withLock it.second }
        val index = dao.find(user, ns, target.index)
        val rows = if (index != null) {
            val manifest = json.decodeFromString<CatalogIndex>(index.payload)
            check(manifest.warehouse == target.warehouse)
            read(target, manifest.blocks, coldRead = true).also { check(it.size == manifest.count) }
        } else {
            // First launch after upgrade can be completely offline.
            val count = dao.find(user, ns, target.legacy)?.payload?.toIntOrNull() ?: return@withLock null
            val keys = (0 until count).map { target.legacy + it }
            val entries = keys.chunked(200).flatMap { dao.findKeys(user, ns, it) }.associateBy { it.cacheKey }
            if (entries.size != count) return@withLock null
            keys.flatMap { json.decodeFromString<List<ContainerBox>>(entries.getValue(it).payload) }
        }
        ContainerCatalog(rows).also { recent = target to it }
    }

    suspend fun refresh(
        target: CatalogTarget,
        valid: suspend () -> Boolean,
        fetch: suspend (Map<String, String>) -> CatalogPage,
    ): ContainerCatalog = flights.run(target) {
        val (user, ns, session) = target.scope
        val known = disk.withLock {
            dao.catalogKeys(user, ns, target.prefix + "*").filterNot { Triple(user, ns, it) in invalid }
        }
        val blocks = mutableListOf<CatalogBlock>()
        val legacy = mutableListOf<ContainerBox>()
        var after = 0L
        var protocol: Int? = null
        var requests = 0
        var count = 0
        do {
            check(valid())
            val hashes = known.asSequence().filter { it.substringAfter(target.prefix).substringBefore(':').toLong() > after }
                .map { it.substringAfterLast(':') }.take(50).toList()
            val params = mutableMapOf("container_id" to target.container.toString(), "after_id" to after.toString())
            if (protocol != 0) {
                params["sync"] = "1"
                params["cycle"] = target.cycle.toString()
                if (hashes.isNotEmpty()) params["known"] = hashes.joinToString(",")
            }
            val page = fetch(params)
            requests++
            check(valid() && (protocol == null || protocol == page.protocol))
            protocol = page.protocol
            val last = when (protocol) {
                0 -> {
                    val items = requireNotNull(page.items)
                    check(page.blocks == null && items.size <= 500)
                    items.forEach {
                        check(it.plan > (legacy.lastOrNull()?.plan ?: 0L))
                        legacy += it
                    }
                    items.lastOrNull()?.plan
                }
                1 -> {
                    check(page.session == session && page.container == target.container && page.cycle == target.cycle)
                    check(page.warehouse == target.warehouse && page.items == null)
                    val batch = requireNotNull(page.blocks)
                    check(batch.size <= 50 && page.count == batch.sumOf { it.flags.size })
                    batch.forEach { block ->
                        check(block.first > after && block.flags.size in 1..100 && block.hash.length == 64)
                        check(block.content != null || block.hash in hashes)
                    }
                    count += page.count
                    blocks += batch
                    batch.lastOrNull()?.last
                }
                else -> error("Unsupported catalog protocol")
            }
            check(page.next == 0L || (page.next > after && page.next == last))
            check(after == 0L || last != null)
            after = page.next
        } while (after != 0L)
        if (protocol == 0) {
            count = legacy.size
            blocks += legacyBlocks(legacy, json)
        }
        check(valid())
        disk.withLock {
            val rows = if (protocol == 0) legacy else read(target, blocks)
            check(rows.size == count)
            val result = ContainerCatalog(rows)
            val now = System.currentTimeMillis()
            fun entry(key: String, payload: String) = OfflineCacheEntity(userId = user, namespaceId = ns, cacheKey = key, payload = payload, updatedAt = now)
            val existing = dao.catalogKeys(user, ns, target.prefix + "*").toSet()
            val additions = blocks.filter {
                val key = it.key(target.prefix)
                key !in existing || Triple(user, ns, key) in invalid
            }
            // Small independent writes allow the scanner to commit between blocks.
            additions.chunked(4).forEach { batch ->
                check(valid())
                dao.upsertAll(batch.map { entry(it.key(target.prefix), requireNotNull(it.content)) })
                batch.forEach { invalid.remove(Triple(user, ns, it.key(target.prefix))) }
            }
            val manifest = CatalogIndex(target.warehouse, count, blocks.map { it.copy(content = null) })
            val payload = json.encodeToString(manifest)
            val previous = dao.find(user, ns, target.index)
            check(valid())
            if (previous?.payload != payload) dao.upsert(entry(target.index, payload))
            if (protocol == 0) {
                // Legacy responses already decoded the boxes. Prime the same neutral cache for the next cabinet.
                var offset = 0
                for (block in blocks) {
                    val key = Triple(user, ns, block.key(target.prefix))
                    val end = offset + block.flags.size
                    if (!pages.containsKey(key)) remember(key, rows.subList(offset, end).map { it.project(0) })
                    offset = end
                }
            }
            recent = target to result
            Log.i("FscmInboundSync", "directory session=$session protocol=$protocol requests=$requests rows=$count blocks=${blocks.size} written=${additions.size} reused=${blocks.size - additions.size}")
            if (existing.isNotEmpty() && previous?.payload != payload) prune(target, existing)
            result
        }
    }

    private suspend fun prune(target: CatalogTarget, existing: Set<String>) {
        val (user, ns) = target.scope
        val keep = mutableSetOf<String>()
        for (payload in dao.catalogIndexes(user, ns)) {
            val index = json.decodeFromString<CatalogIndex>(payload)
            if (index.warehouse.trim().uppercase() == target.warehouse.trim().uppercase()) {
                index.blocks.mapTo(keep) { it.key(target.prefix) }
            }
        }
        (existing - keep).chunked(32).forEach { dao.deleteCatalogPages(user, ns, it) }
    }
}
