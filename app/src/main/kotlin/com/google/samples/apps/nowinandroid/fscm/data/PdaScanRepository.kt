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
import androidx.room.withTransaction
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
internal data class PdaRule(val code: String, val pattern: String, @SerialName("code_type") val type: String)

@Serializable
private data class PdaRules(val rules: List<PdaRule>)

@Serializable
internal data class ScanReceipt(
    @SerialName("client_scan_id") val id: String,
    @SerialName("record_id") val record: Long = 0,
    val status: String,
    @SerialName("validation_status") val validation: String = "",
)

@Serializable
private data class ScanReceipts(val items: List<ScanReceipt>)

internal class PdaRecognizer(rules: List<PdaRule>) {
    private val custom = rules.filter { it.code.startsWith("custom_") }.mapNotNull {
        runCatching { it.pattern.toRegex() to it.type }.getOrNull()
    }

    fun number(raw: String): String? {
        if (raw.length > 2000) return null
        val code = raw.filter { it.code >= 32 && it.code != 127 }.trim().uppercase(Locale.ROOT)
        if (code.isEmpty() || consolidation.matches(code)) return null
        if (known.matches(code) || isShopeeOrder(code)) return code
        val type = custom.firstOrNull { it.first.containsMatchIn(code) }?.second
        return code.takeIf { if (type == null) general.matches(code) else type == "order" || type == "tracking" }
    }

    private fun isShopeeOrder(code: String): Boolean {
        if (!shopee.matches(code)) return false
        return runCatching {
            java.time.LocalDate.of(2000 + code.take(2).toInt(), code.substring(2, 4).toInt(), code.substring(4, 6).toInt())
        }.isSuccess
    }

    private companion object {
        val shopee = Regex("^[0-9]{6}[A-Z0-9]{8}$")
        val known = Regex("^(?:[0-9]{18}|TH[A-Z0-9]{12,13}|SPXTH[0-9]{12}|BS[A-Z0-9]{11}|JTTH[0-9]{12}|[0-9]{14})$")
        val consolidation = Regex("^CO-[0-9]{8}-[0-9]{3,}$")
        val general = Regex("^[A-Z0-9]{13,31}$")
    }
}

internal data class PdaScope(val actor: ShippingScope, val device: String, val operation: String, val zone: ZoneId) {
    val key = "${actor.namespaceId}/${actor.userId}/$device/$operation"

    fun day(at: Long): Pair<Long, Long> {
        val date = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
        return date.atStartOfDay(zone).toInstant().toEpochMilli() to date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    }
}

@Singleton
class PdaScanRepository @Inject constructor(
    private val db: FscmDatabase,
    private val api: FscmApiClient,
    private val sessions: SessionStore,
    private val identity: DeviceIdentityManager,
    private val clock: TrustedClock,
    private val scheduler: OfflineSyncScheduler,
    @param:FscmJson private val json: Json,
    @param:ApplicationContext context: Context,
) {
    private val prefs = context.getSharedPreferences("pda-order-rules", Context.MODE_PRIVATE)
    private val matchers = java.util.concurrent.ConcurrentHashMap<Long, PdaRecognizer>()
    private val syncLock = Mutex()
    private val dao get() = db.pdaScans()
    private val base = "mobile/app/order-statistics"

    internal fun scope(session: SessionState, op: String): PdaScope {
        require(op in pdaEntries.values && session.isLoggedIn && PDA_PERMISSION in session.permissions)
        val ns = requireNotNull(session.currentNamespace)
        return PdaScope(ShippingScope(requireNotNull(session.user).id, ns.id), identity.deviceId(), op, ZoneId.of(ns.timezone.ifBlank { "Asia/Bangkok" }))
    }

    internal suspend fun refresh(scope: PdaScope) {
        val rules = api.get<PdaRules>("$base/rules", headers = scope.actor.headers())
        val ns = scope.actor.namespaceId
        prefs.edit().putString(ns.toString(), json.encodeToString(rules)).apply()
        matchers[ns] = PdaRecognizer(rules.rules)
    }

    internal fun recent(scope: PdaScope) = dao.recent(scope.key)
    internal fun count(scope: PdaScope, day: Pair<Long, Long>) = dao.count(scope.key, day.first, day.second)

    internal suspend fun capture(scope: PdaScope, raw: String, at: Long, trusted: Boolean): Boolean? {
        val actor = scope.actor
        val recognizer = matchers.getOrPut(actor.namespaceId) {
            val saved = prefs.getString(actor.namespaceId.toString(), null)
            PdaRecognizer(saved?.let { json.decodeFromString<PdaRules>(it).rules }.orEmpty())
        }
        val code = recognizer.number(raw) ?: return null
        val row = PdaScan(UUID.randomUUID().toString(), scope.key, actor.userId, actor.namespaceId, scope.device, scope.operation, raw, code, at, trusted)
        val day = scope.day(at)
        val repeated = dao.capture(row, day.first, day.second)
        // The periodic worker also recovers a capture if immediate scheduling is unavailable.
        runCatching { scheduler.enqueue() }
        return repeated
    }

    fun captureTime(): Pair<Long, Boolean> {
        val trusted = clock.trustedNowMillis()
        return (trusted ?: System.currentTimeMillis()) to (trusted != null)
    }

    suspend fun sync(): Boolean = syncLock.withLock {
        val session = sessions.current()
        if (!session.isLoggedIn || session.token.isBlank() || PDA_PERMISSION !in session.permissions) return@withLock true
        val actor = ShippingScope(requireNotNull(session.user).id, requireNotNull(session.currentNamespace).id)
        drainPdaScans(db, actor) { synchronizeGroup(actor, it) }
    }

    private suspend fun synchronizeGroup(actor: ShippingScope, group: List<PdaScan>): List<ScanReceipt> {
        val first = group.first()
        val upload = first.state == "queued"
        val body = buildJsonObject {
            if (upload) {
                put("device_id", first.device)
                put("operation_type_code", first.operation)
                putJsonArray("items") {
                    group.forEach { row ->
                        add(
                            buildJsonObject {
                                put("client_scan_id", row.id)
                                put("raw_code", row.raw)
                                put("scanned_at", Instant.ofEpochMilli(row.at).toString())
                                put("clock_trusted", row.trusted)
                            },
                        )
                    }
                }
            } else {
                putJsonArray("client_scan_ids") { group.forEach { add(kotlinx.serialization.json.JsonPrimitive(it.id)) } }
            }
        }
        val path = if (upload) "pda/scans/batch" else "scans/results"
        return api.post<ScanReceipts>("$base/$path", body = body, headers = actor.headers()).items
    }
}

internal suspend fun drainPdaScans(
    db: FscmDatabase,
    actor: ShippingScope,
    started: Long = System.currentTimeMillis(),
    send: suspend (List<PdaScan>) -> List<ScanReceipt>,
): Boolean {
    val dao = db.pdaScans()
    var success = true
    while (true) {
        val rows = dao.due(actor.userId, actor.namespaceId, started)
        if (rows.isEmpty()) break
        for (group in rows.groupBy { Triple(it.state == "queued", it.device, it.operation) }.values) {
            val receipts = try {
                send(group).associateBy { it.id }
            } catch (failure: FscmApiException) {
                if (failure.statusCode != 409) throw failure
                db.withTransaction {
                    group.forEach { dao.update(it.id, it.state, maxOf(started, System.currentTimeMillis()) + 60_000L) }
                }
                success = false
                continue
            }
            db.withTransaction {
                for (row in group) {
                    val ack = receipts[row.id]
                    val state = when {
                        ack == null || ack.record == 0L -> row.state
                        ack.validation in setOf("ambiguous", "failed") -> "review"
                        ack.status in setOf("accepted", "duplicate", "invalid", "voided", "pending") -> ack.status
                        else -> row.state
                    }
                    if (state == "queued" || ack == null) success = false
                    val delay = when (state) {
                        "queued" -> 10_000L
                        "review" -> 900_000L
                        else -> 3_000L
                    }
                    dao.update(row.id, state, maxOf(started, System.currentTimeMillis()) + delay)
                }
            }
        }
    }
    return success
}
