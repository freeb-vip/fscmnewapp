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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
private data class CatalogIndex(val warehouse: String, val count: Int, val blocks: List<CatalogBlock>, val protocol: Int? = null)

private data class Snapshot(val target: CatalogTarget, val catalog: ContainerCatalog, val index: CatalogIndex?)

private const val MAX_PAGES = 96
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
    private val publishing = Mutex()
    private val warming = Mutex()
    private val flights = InboundRefreshCoordinator<CatalogTarget, ContainerCatalog>()
    private val pages = LinkedHashMap<Triple<Long, Long, String>, List<ContainerBox>>(MAX_PAGES, .75f, true)

    // Only code -> plan IDs can be shared. A receipt, location or eligibility always
    // comes from the current cabinet's boxes, even when the code index is reused.
    private data class Lookup(val keys: List<Triple<Long, Long, String>>, val codes: Map<String, Long>)
    private var lookup: Lookup? = null
    private var recent: Snapshot? = null

    // Prefer the last verified warehouse generation when old indexes still pin v0 pages.
    private var shared: Pair<CatalogTarget, List<String>>? = null
    private val invalid = Collections.synchronizedSet(mutableSetOf<Triple<Long, Long, String>>())

    private fun decode(content: String, hash: String): List<ContainerBox> {
        check(digest(content) == hash)
        return json.decodeFromString<List<ContainerBox>>(content).also { boxes ->
            check(boxes.size in 1..100 && boxes.all { it.flags() == 0 })
        }
    }

    private fun remember(key: Triple<Long, Long, String>, rows: List<ContainerBox>) {
        pages[key] = rows
        if (pages.size > MAX_PAGES) pages.remove(pages.keys.first())
    }

    private fun CatalogTarget.pageKeys(blocks: List<CatalogBlock>) =
        blocks.map { Triple(scope.user, scope.ns, it.key(prefix)) }

    private fun assemble(target: CatalogTarget, blocks: List<CatalogBlock>, rows: List<ContainerBox>): ContainerCatalog {
        if (blocks.size !in 1..MAX_PAGES) {
            lookup = null
            return ContainerCatalog(rows)
        }
        val keys = target.pageKeys(blocks)
        val index = lookup?.takeIf { it.keys == keys } ?: Lookup(keys, containerCodeIndex(rows))
        return ContainerCatalog(rows, index.codes).also { lookup = index }
    }

    // Speculative work is limited to immutable warehouse data. Never cache a cabinet
    // projection here: its flags and membership must come from the index at open time.
    suspend fun warm(target: CatalogTarget): Int {
        if (!warming.tryLock()) return 0
        try {
            if (disk.isLocked || disk.withLock { recent != null || pages.isNotEmpty() }) return 0
            val started = System.nanoTime()
            val (user, ns) = target.scope
            val index = dao.find(user, ns, target.index) ?: return 0
            val manifest = json.decodeFromString<CatalogIndex>(index.payload)
            if (manifest.warehouse != target.warehouse) return 0
            var count = 0
            var readNanos = 0L
            var decodeNanos = 0L
            for (batch in manifest.blocks.take(MAX_PAGES).chunked(12)) {
                if (disk.isLocked) return count
                val keys = batch.associateBy { it.key(target.prefix) }
                val start = System.nanoTime()
                val entries = dao.findKeys(user, ns, keys.keys.toList())
                val loaded = System.nanoTime()
                readNanos += loaded - start
                // Only hold the shared mutex to publish verified pages. An immediate tap
                // can always load the remainder without waiting for speculative I/O.
                val decoded = entries.map { row ->
                    currentCoroutineContext().ensureActive()
                    if (disk.isLocked) return count
                    row.cacheKey to decode(row.payload, keys.getValue(row.cacheKey).hash)
                }
                decodeNanos += System.nanoTime() - loaded
                if (!disk.tryLock()) return count
                try {
                    if (recent != null) return count
                    for ((key, rows) in decoded) remember(Triple(user, ns, key), rows)
                    count += decoded.size
                } finally {
                    disk.unlock()
                }
            }
            // The entire ordered set must match, including account, workspace,
            // warehouse, and every content digest. Partial preloads only prime pages.
            val indexStart = System.nanoTime()
            if (count > 0 && count == manifest.blocks.size) {
                val keys = target.pageKeys(manifest.blocks)
                val chunks = disk.withLock {
                    if (recent != null) return count
                    keys.map { pages[it] ?: return count }
                }
                val codes = containerCodeIndex(chunks.flatten())
                disk.withLock { if (recent == null) lookup = Lookup(keys, codes) }
            }
            val indexMs = (System.nanoTime() - indexStart) / 1_000_000
            Log.i("FscmInboundSync", "preload blocks=$count indexMs=$indexMs readMs=${readNanos / 1_000_000} decodeMs=${decodeNanos / 1_000_000} elapsedMs=${(System.nanoTime() - started) / 1_000_000}")
            return count
        } finally {
            warming.unlock()
        }
    }

    private suspend fun read(
        target: CatalogTarget,
        blocks: List<CatalogBlock>,
        coldRead: Boolean = false,
        verified: Map<String, List<ContainerBox>> = emptyMap(),
    ): List<ContainerBox> {
        val (user, ns) = target.scope
        val keys = blocks.map { it.key(target.prefix) }
        // Snapshot the access-ordered map on its owner before decoding on worker threads.
        val cached = keys.map { pages[Triple(user, ns, it)] }
        val missing = keys.filterIndexed { i, _ -> blocks[i].content == null && cached[i] == null }
        val started = System.nanoTime()
        val payloads = missing.chunked(200).flatMap { dao.findKeys(user, ns, it) }.associate { it.cacheKey to it.payload }
        fun decodeAt(i: Int): List<ContainerBox> {
            val block = blocks[i]
            if (block.content != null) return verified[block.hash] ?: decode(block.content, block.hash)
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
        val decodedAt = System.nanoTime()
        val boxes = ArrayList<ContainerBox>(blocks.sumOf { it.flags.size })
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
        if (coldRead) {
            Log.i("FscmInboundSync", "pages cached=${keys.size - missing.size} disk=${missing.size} loadMs=${(decodedAt - started) / 1_000_000} projectMs=${(System.nanoTime() - decodedAt) / 1_000_000}")
        }
        return boxes
    }

    suspend fun cached(target: CatalogTarget): ContainerCatalog? = disk.withLock {
        val (user, ns) = target.scope
        recent?.takeIf { it.target == target }?.let { return@withLock it.catalog }
        val index = dao.find(user, ns, target.index)
        val manifest = index?.let { json.decodeFromString<CatalogIndex>(it.payload) }
        val rows = if (manifest != null) {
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
        val started = System.nanoTime()
        assemble(target, manifest?.blocks.orEmpty(), rows).also {
            recent = Snapshot(target, it, manifest)
            Log.i("FscmInboundSync", "lookup rows=${rows.size} elapsedMs=${(System.nanoTime() - started) / 1_000_000}")
        }
    }

    // Reuse only the complete snapshot opened for this exact account, warehouse and cycle.
    // No extra offline reads, and never own the cache mutex while awaiting a scan.
    private suspend fun upgrade(
        target: CatalogTarget,
        keys: List<String>,
        awaitIdle: suspend () -> Unit,
    ): Map<String, String> {
        val source = disk.withLock { recent?.takeIf { it.target == target } } ?: return emptyMap()
        val index = source.index
        if (index?.protocol == 1) return emptyMap()
        val boxes = source.catalog.boxes
        if (boxes.isEmpty()) return emptyMap()
        val first = index?.blocks?.firstOrNull()
        // Unmarked indexes shipped before this upgrade. Only convert a known v0 encoding.
        if (first != null && index.protocol == null) {
            val sample = boxes.take(first.flags.size)
            if (legacyBlocks(sample, json).singleOrNull()?.hash != first.hash) return emptyMap()
        }
        val existing = keys.toHashSet()
        val bodies = mutableMapOf<String, String>()
        var start = 0
        while (start < boxes.size) {
            currentCoroutineContext().ensureActive()
            awaitIdle()
            val id = boxes[start].plan
            val bucket = (id - 1) / 100
            var end = start + 1
            while (end < boxes.size && (boxes[end].plan - 1) / 100 == bucket) {
                if (boxes[end].plan <= boxes[end - 1].plan) return emptyMap()
                end++
            }
            if (start > 0 && id <= boxes[start - 1].plan) return emptyMap()
            val content = sharedBoxContent(boxes.subList(start, end))
            val key = CatalogBlock(id, boxes[end - 1].plan, digest(content), emptyList()).key(target.prefix)
            if (key !in existing) bodies[key] = content
            start = end
        }
        return bodies
    }

    suspend fun refresh(
        target: CatalogTarget,
        valid: suspend () -> Boolean,
        awaitIdle: suspend () -> Unit = {},
        fetch: suspend (Map<String, String>) -> CatalogPage,
    ): ContainerCatalog = flights.run(target) {
        val (user, ns, session) = target.scope
        check(valid())
        val keys = dao.catalogKeys(user, ns, target.prefix + "*").filterNot { Triple(user, ns, it) in invalid }
        val available = keys.toHashSet()
        val preferred = disk.withLock {
            shared?.takeIf { (previous, _) ->
                previous.scope.user == user && previous.scope.ns == ns && previous.prefix == target.prefix
            }?.second
        }?.filter { it in available }.orEmpty()
        val candidates = if (preferred.isEmpty()) upgrade(target, keys, awaitIdle) else emptyMap()
        val known = if (candidates.isEmpty() && preferred.isEmpty()) {
            keys
        } else {
            // Reserve the 50 hash slots for candidates ahead of obsolete page versions.
            (preferred + candidates.keys + keys).distinctBy { it.substringBeforeLast(':') }.sorted()
        }
        var converted = 0
        var downloaded = 0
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
                    for (block in batch) {
                        val local = if (block.content == null) candidates[block.key(target.prefix)] else null
                        if (local != null) converted++
                        if (block.content != null) downloaded++
                        blocks += if (local == null) block else block.copy(content = local)
                    }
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
        // Decode converted pages outside the read lock. Apply only the server's
        // current cabinet flags, including when the shared body was a local hit.
        val verified = if (candidates.isEmpty()) {
            emptyMap()
        } else {
            blocks.filter { it.content != null }.associate { block ->
                awaitIdle()
                block.hash to decode(requireNotNull(block.content), block.hash)
            }
        }
        publishing.withLock {
            val result = disk.withLock {
                val rows = if (protocol == 0) legacy else read(target, blocks, verified = verified)
                check(rows.size == count)
                assemble(target, blocks, rows)
            }
            val now = System.currentTimeMillis()
            fun entry(key: String, payload: String) = OfflineCacheEntity(userId = user, namespaceId = ns, cacheKey = key, payload = payload, updatedAt = now)
            val existing = dao.catalogKeys(user, ns, target.prefix + "*").toSet()
            val additions = blocks.filter {
                val key = it.key(target.prefix)
                key !in existing || Triple(user, ns, key) in invalid
            }
            // Small independent writes allow the scanner to commit between blocks.
            additions.chunked(4).forEach { batch ->
                if (candidates.isNotEmpty()) awaitIdle()
                check(valid())
                dao.upsertAll(batch.map { entry(it.key(target.prefix), requireNotNull(it.content)) })
                batch.forEach { invalid.remove(Triple(user, ns, it.key(target.prefix))) }
            }
            val manifest = CatalogIndex(target.warehouse, count, blocks.map { it.copy(content = null) }, protocol)
            val payload = json.encodeToString(manifest)
            val previous = dao.find(user, ns, target.index)
            if (candidates.isNotEmpty()) awaitIdle()
            disk.withLock {
                check(valid())
                if (previous?.payload != payload) dao.upsert(entry(target.index, payload))
                if (protocol == 0) {
                    // Legacy responses already decoded the boxes. Prime the same neutral cache for the next cabinet.
                    var offset = 0
                    for (block in blocks) {
                        val key = Triple(user, ns, block.key(target.prefix))
                        val end = offset + block.flags.size
                        if (!pages.containsKey(key)) remember(key, legacy.subList(offset, end).map { it.project(0) })
                        offset = end
                    }
                }
                if (protocol == 1) shared = target to blocks.map { it.key(target.prefix) }
                recent = Snapshot(target, result, manifest)
            }
            Log.i("FscmInboundSync", "directory session=$session protocol=$protocol requests=$requests rows=$count blocks=${blocks.size} written=${additions.size} reused=${blocks.size - additions.size} converted=$converted downloaded=$downloaded")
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
