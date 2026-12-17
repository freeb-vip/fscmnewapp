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

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

@Serializable
data class CenterTarget(val host: String, val ip: String)

@Serializable
data class CenterBusiness(
    @SerialName("at_ms") val atMs: Long,
    val host: String,
    val ip: String,
    @SerialName("actual_ip") val actualIp: String,
    val proxy: Boolean,
    val version: Long,
)

@Serializable
data class CenterProbe(
    val host: String,
    val ip: String,
    @SerialName("latency_ms") val latencyMs: Long?,
    val successes: Int,
    val attempts: Int,
    val error: String,
    @SerialName("at_ms") val atMs: Long,
)

@Serializable
data class CenterSelection(
    @SerialName("at_ms") val atMs: Long,
    @SerialName("network_since_ms") val networkSinceMs: Long,
    val network: String,
    val version: Long,
    val manual: CenterTarget?,
    val effective: CenterTarget?,
    val recommended: CenterTarget?,
    val reason: String,
)

@Serializable
data class CenterProbeRound(
    @SerialName("at_ms") val atMs: Long,
    val version: Long,
    val items: List<CenterProbe>,
)

@Serializable
data class CenterRouteDiagnostics(
    val selection: CenterSelection,
    val business: CenterBusiness?,
    val probes: CenterProbeRound?,
)

internal data class CenterRouteStatus(
    val network: String = "none",
    val version: Long = 0,
    val lines: List<CenterLine> = emptyList(),
    val manual: CenterLine? = null,
    val effective: CenterLine? = null,
    val recommended: CenterLine? = null,
    val business: CenterBusiness? = null,
    val probes: List<CenterProbe> = emptyList(),
    val testing: Boolean = false,
    val reason: String = "automatic",
)

internal fun CenterLine.target() = CenterTarget(host, ip)

// Published LAN entries always have a network allowlist. DNS candidates exist only in this session.
internal val CenterLine.dnsLan: Boolean get() = lan && networks.isEmpty()

internal fun InetAddress.isPrivateCenterAddress(): Boolean = when (this) {
    is Inet4Address -> isSiteLocalAddress
    is Inet6Address -> (address[0].toInt() and 0xfe) == 0xfc
    else -> false
}

internal fun dnsLanLines(
    host: String,
    answers: List<InetAddress>,
    localAddresses: List<InetAddress>,
    published: List<CenterLine>,
): List<CenterLine> {
    // An explicitly published address must still pass its configured subnet restrictions.
    val configured = published.filter { it.host == host }.map { InetAddress.getByName(it.ip) }.toSet()
    return answers.asSequence()
        .filter { it.isPrivateCenterAddress() && it !in localAddresses && it !in configured }
        .map { HttpUrl.Builder().scheme("https").host(it.hostAddress!!.substringBefore('%')).build().host }
        .distinct().sorted().take(4)
        .map { CenterLine(host, it, country = "", lan = true) }
        .toList()
}

internal data class CenterSample(val latencyMs: Long? = null, val error: String = "")

internal fun CenterLine.summarize(samples: List<CenterSample>, atMs: Long): CenterProbe {
    val times = samples.mapNotNull { it.latencyMs }.sorted()
    val median = if (times.isEmpty()) null else (times[(times.size - 1) / 2] + times[times.size / 2]) / 2
    val failure = samples.firstOrNull { it.error == "identity" || it.error == "tls" }
        ?: samples.lastOrNull { it.error.isNotEmpty() }
    return CenterProbe(host, ip, median, times.size, samples.size, failure?.error.orEmpty(), atMs)
}

private val CenterProbe.successRate: Double
    get() = successes.toDouble() / attempts.coerceAtLeast(1)

internal fun rankCenterLines(
    lines: List<CenterLine>,
    measurements: Map<CenterLine, CenterProbe>,
    country: String,
): List<CenterLine> = lines.sortedWith(
    compareByDescending<CenterLine> { measurements[it]?.successRate ?: 0.0 }
        .thenBy { measurements[it]?.latencyMs?.div(10) ?: Long.MAX_VALUE }
        .thenByDescending { it.lan }
        .thenByDescending { it.country == country }
        .thenBy { measurements[it]?.latencyMs ?: Long.MAX_VALUE },
)

/** Mutable only under CenterRouting's lock. Each network and manifest generation has its own policy. */
internal class CenterRoutePolicy(
    lines: List<CenterLine>,
    var country: String,
    initialManual: CenterLine? = null,
    initialReason: String = "automatic",
) {
    var lines = lines
        private set

    fun updateDns(discovered: List<CenterLine>): Set<CenterLine> {
        val removed = lines.filterTo(mutableSetOf()) { it.dnsLan && it !in discovered }
        lines = lines.filterNot { it.dnsLan } + discovered
        unavailable.removeAll(removed)
        measurements.keys.removeAll(removed)
        if (manual in removed) {
            manual = null
            reason = "removed"
        }
        if (auto in removed) auto = recommended
        return removed
    }

    private val measurements = mutableMapOf<CenterLine, CenterProbe>()
    private val unavailable = mutableSetOf<CenterLine>()
    private var auto: CenterLine? = null
    var manual = initialManual
        private set
    var reason = initialReason
        private set
    val ranked: List<CenterLine> get() = rankCenterLines(lines, measurements, country)
    val recommended: CenterLine? get() = ranked.firstOrNull { it !in unavailable && (measurements[it]?.successes ?: 0) > 0 }
    val effective: CenterLine? get() = manual?.takeUnless { it in unavailable } ?: auto?.takeUnless { it in unavailable }
        ?: ranked.firstOrNull { isAvailable(it) }
    val results: List<CenterProbe> get() = measurements.values.toList()

    fun isAvailable(line: CenterLine) = line in lines && line !in unavailable &&
        (!line.dnsLan || (measurements[line]?.successes ?: 0) > 0)

    fun rejectedAddress(host: String, address: InetAddress): Boolean = measurements.any { (line, result) ->
        line.host == host && result.error in setOf("tls", "identity") && InetAddress.getByName(line.ip) == address
    }

    fun candidates(): List<CenterLine> {
        val first = effective
        return listOfNotNull(first) + ranked.filter { it != first && isAvailable(it) }
    }

    fun manual(line: CenterLine, result: CenterProbe) {
        if (line in unavailable || measurements[line] == null) measurements[line] = result
        unavailable.remove(line)
        manual = line
        reason = "manual"
    }

    fun automatic() {
        manual = null
        auto = recommended
        reason = if (effective == null) "dns" else "automatic"
    }

    fun failed(line: CenterLine, probe: CenterProbe? = null): Boolean {
        val wasEffective = line == effective
        if (probe != null) measurements[line] = probe
        if (!unavailable.add(line)) return false
        if (auto == line) auto = recommended
        if (wasEffective) reason = if (effective == null) "dns" else "failover"
        return true
    }

    fun recovered(line: CenterLine, result: CenterProbe) {
        if (result.successes != result.attempts || manual == line && result.successes < 2) {
            // Keep the full round's failure count while a single recovery check is still failing.
            if (measurements[line]?.successes != 0) measurements[line] = result
            return
        }
        measurements[line] = result
        unavailable.remove(line)
        if (manual == line || manual == null && auto == null) reason = "recovered"
        chooseAutomatic()
    }

    // A round in progress must never undo a newer business failure or a manual recovery hold.
    fun finishRound(results: Map<CenterLine, CenterProbe>, protected: Set<CenterLine>) {
        results.forEach { (line, result) ->
            if (line in protected) {
                // Cooldown protects routing decisions, not the visibility of a newer measurement.
                if ((measurements[line]?.atMs ?: 0L) <= result.atMs) measurements[line] = result
                return@forEach
            }
            if (result.successes == 0 || result.error in setOf("identity", "tls")) {
                failed(line, result)
            } else {
                measurements[line] = result
                unavailable.remove(line)
            }
        }
        chooseAutomatic()
        if (effective == null) {
            reason = "dns"
        } else if (reason == "dns") {
            reason = if (manual != null && manual != effective) "failover" else "automatic"
        }
    }

    private fun chooseAutomatic() {
        val best = recommended ?: return
        val old = auto?.takeIf { it !in unavailable }?.let { measurements[it] }
        val next = measurements.getValue(best)
        // Prefer a verified LAN over a public route even if the saving is below the usual 50 ms threshold.
        val preferLan = best.lan && auto?.lan == false && next.latencyMs != null &&
            old?.latencyMs != null && next.latencyMs <= old.latencyMs && next.successRate >= old.successRate
        if (old == null || preferLan || next.successRate > old.successRate ||
            next.successRate == old.successRate && old.latencyMs != null && next.latencyMs != null &&
            old.latencyMs - next.latencyMs >= 50 && next.latencyMs * 5 <= old.latencyMs * 4
        ) {
            auto = best
        }
    }
}
