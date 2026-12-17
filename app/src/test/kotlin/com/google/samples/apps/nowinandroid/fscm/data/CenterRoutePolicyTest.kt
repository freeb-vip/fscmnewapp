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

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Test
import java.net.InetAddress
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CenterRoutePolicyTest {
    private val th = CenterLine("a.example.org", "192.0.2.1", "TH", false)
    private val cn = CenterLine("a.example.org", "192.0.2.2", "CN", false)
    private val slow = CenterLine("b.example.org", "192.0.2.3", "CN", false)
    private val lan = CenterLine("lan.example.org", "10.0.0.2", "TH", true, listOf("10.0.0.0/8"))
    private val lines = listOf(th, cn, slow, lan)
    private val policy = CenterRoutePolicy(lines, "TH")

    private fun CenterLine.result(vararg durations: Int) = summarize(
        durations.map { if (it <= 0) CenterSample(error = "timeout") else CenterSample(it.toLong()) },
        100L,
    )

    private val dns = CenterLine(cn.host, "192.168.98.33", "", true)

    @Test
    fun dnsOnlyAddsUniquePrivateAnswersAndRespectsConfiguredAddresses() {
        val addresses = listOf(
            dns.ip, "127.0.0.1", "169.254.4.1", "::1", "fe80::1", "0.0.0.0", "8.8.8.8", "224.1.1.1",
            dns.ip, "172.18.0.2", "10.0.0.1", "192.168.98.52", "fd00::3",
        ).map { InetAddress.getByName(it) }
        val restricted = dns.copy(ip = "10.0.0.1", country = "CN", networks = listOf("10.0.0.0/8"))
        val found = dnsLanLines(cn.host, addresses, listOf(InetAddress.getByName("192.168.98.52")), listOf(restricted))
        assertEquals(setOf(dns.ip, "172.18.0.2", "fd00::3"), found.map { it.ip }.toSet())
        assertTrue(found.all { it.dnsLan && it.host == cn.host })
    }

    @Test
    fun fastestHealthyLanOverridesPublicHysteresisButNotManualSelection() {
        val route = CenterRoutePolicy(listOf(cn), "CN")
        route.finishRound(mapOf(cn to cn.result(90)), emptySet())
        route.updateDns(listOf(dns))
        assertEquals(listOf(cn), route.candidates())
        route.finishRound(mapOf(cn to cn.result(90), dns to dns.result(75, 0, 75)), emptySet())
        assertEquals(cn, route.effective)
        route.finishRound(mapOf(cn to cn.result(90), dns to dns.result(75, 75, 75)), emptySet())
        assertEquals(dns, route.effective)
        route.manual(cn, cn.result(90))
        route.finishRound(mapOf(cn to cn.result(90), dns to dns.result(5)), emptySet())
        assertEquals(cn, route.effective)
        assertEquals(dns, route.recommended)
        route.automatic()
        assertEquals(dns, route.effective)
        route.failed(dns)
        assertEquals(cn, route.effective)
        route.recovered(dns, dns.result(70))
        assertEquals(dns, route.effective)
    }

    @Test
    fun emptyManifestAllowsVerifiedDnsAndDropsStalePreferencesWhenResolutionChanges() {
        val route = CenterRoutePolicy(emptyList(), "TH")
        route.updateDns(listOf(dns))
        assertNull(route.effective)
        route.finishRound(mapOf(dns to dns.result(30).copy(error = "identity")), emptySet())
        assertNull(route.recommended)
        assertTrue(route.candidates().isEmpty())
        assertTrue(route.rejectedAddress(dns.host, InetAddress.getByName(dns.ip)))
        route.finishRound(mapOf(dns to dns.result(30)), emptySet())
        assertFalse(route.rejectedAddress(dns.host, InetAddress.getByName(dns.ip)))
        assertEquals(dns, route.effective)
        route.manual(dns, dns.result(35))
        val next = dns.copy(ip = "192.168.98.34")
        assertEquals(setOf(dns), route.updateDns(listOf(next)))
        assertNull(route.manual)
        assertTrue(route.results.isEmpty())
        assertTrue(route.candidates().isEmpty())
        route.finishRound(mapOf(next to next.result(25)), emptySet())
        assertEquals(next, route.effective)
    }

    @Test
    fun automaticProbeChecksDnsThreeTimesEvenAfterSlowFirstSample() = runTest {
        val results = probeCenterLines(
            listOf(cn, th, dns),
            cn,
            "TH",
            false,
            { CenterSample(if (it == dns) 220 else 55) },
            { _, _ -> },
        )
        assertEquals(3, results.getValue(dns).attempts)
    }

    @Test
    fun crossBorderStabilityBeatsRegionAndUnstableLowLatency() {
        val mixed = lan.result(80, 0, 110)
        assertEquals(95L, mixed.latencyMs)
        assertEquals(2, mixed.successes)
        assertEquals("timeout", mixed.error)
        policy.finishRound(
            mapOf(th to th.result(280, 250, 900), cn to cn.result(125, 121, 131), lan to mixed),
            emptySet(),
        )
        assertEquals(cn, policy.recommended)
        assertEquals(listOf(cn, th, lan, slow), policy.candidates())
        assertEquals(280L, th.result(280, 250, 900).latencyMs)
    }

    @Test
    fun countryAndEligibleLanOnlyBreakNearTies() {
        fun ordered(l: Int) = rankCenterLines(
            listOf(cn, th, lan),
            mapOf(th to th.result(129), cn to cn.result(121), lan to lan.result(l)),
            "TH",
        )
        assertEquals(listOf(lan, th, cn), ordered(126))
        assertEquals(listOf(th, cn, lan), ordered(500))
    }

    @Test
    fun switchingRequiresBothRelativeAndAbsoluteImprovement() {
        fun round(local: Int, overseas: Int) {
            policy.finishRound(mapOf(th to th.result(local), cn to cn.result(overseas)), emptySet())
        }
        round(100, 200)
        round(100, 60)
        assertEquals(cn, policy.recommended)
        assertEquals(th, policy.effective)
        round(500, 420)
        assertEquals(th, policy.effective)
        round(250, 200)
        assertEquals(cn, policy.effective)
        policy.finishRound(mapOf(cn to cn.result(20, 0, 20), th to th.result(350, 340, 360)), emptySet())
        assertEquals(th, policy.effective)
    }

    @Test
    fun manualBypassesFailuresWithoutFlappingAndCanReturnToAuto() {
        policy.manual(th, th.result(400))
        val results = mapOf(th to th.result(400), cn to cn.result(60))
        policy.finishRound(results, emptySet())
        assertEquals(th, policy.candidates().first())
        assertEquals(cn, policy.recommended)
        assertTrue(policy.failed(th))
        assertFalse(policy.failed(th))
        policy.finishRound(results, setOf(th))
        assertEquals(th, policy.manual)
        assertEquals(cn, policy.effective)
        assertEquals("failover", policy.reason)
        policy.recovered(th, th.result(20))
        assertEquals(cn, policy.effective)
        policy.recovered(th, th.result(20, 0))
        assertEquals(cn, policy.effective)
        policy.recovered(th, th.result(300, 280))
        assertEquals(th, policy.effective)
        assertEquals("recovered", policy.reason)
        policy.automatic()
        assertNull(policy.manual)
        assertEquals(cn, policy.effective)
    }

    @Test
    fun aBusinessFailureDuringTheFirstRoundDoesNotHideTheMeasurementOrBypassCooldown() {
        policy.failed(th)
        policy.finishRound(mapOf(th to th.result(0, 0, 0), cn to cn.result(80)), setOf(th))
        assertEquals(3, policy.results.single { it.ip == th.ip }.attempts)
        policy.recovered(th, th.result(0))
        assertEquals(3, policy.results.single { it.ip == th.ip }.attempts)
        policy.finishRound(mapOf(th to th.result(10, 12, 11)), setOf(th))
        assertEquals(11L, policy.results.single { it.ip == th.ip }.latencyMs)
        assertFalse(policy.isAvailable(th))
        assertEquals(cn, policy.effective)
    }

    @Test
    fun standbyFailureDoesNotCreateAFalseFailoverNotice() {
        policy.finishRound(mapOf(th to th.result(90), cn to cn.result(180)), emptySet())
        policy.failed(cn)
        assertEquals("automatic", policy.reason)
        assertEquals(th, policy.effective)
    }

    @Test
    fun missingAndUnhealthyEntriesCannotMasqueradeAsFastConnections() {
        policy.finishRound(lines.associateWith { it.result(0, 0, 0) }, emptySet())
        assertTrue(policy.candidates().isEmpty())
        assertNull(policy.effective)
        assertNull(policy.recommended)
        assertEquals("dns", policy.reason)
        policy.finishRound(mapOf(cn to cn.result(120).copy(error = "identity")), emptySet())
        assertFalse(policy.isAvailable(cn))
        policy.finishRound(mapOf(cn to cn.result(120).copy(error = "tls")), emptySet())
        assertFalse(policy.isAvailable(cn))
        policy.finishRound(mapOf(cn to cn.result(120)), emptySet())
        assertEquals(cn, policy.effective)
    }

    @Test
    fun automaticSamplesCurrentAndTopTwoWhileFullRoundTestsEveryLineThreeTimes() = runTest {
        val times = mapOf(th to 80L, cn to 32L, slow to 200L, lan to 100L)
        val seen = mutableListOf<CenterProbe>()
        suspend fun round(full: Boolean) = probeCenterLines(
            lines,
            slow,
            "TH",
            full,
            { CenterSample(times[it]) },
            { _, result -> seen += result },
        )
        assertEquals(listOf(3, 3, 3, 1), round(false).values.map { it.attempts })
        assertEquals(10, seen.size)
        assertEquals(listOf(3, 3, 3, 3), round(true).values.map { it.attempts })
    }

    @Test
    fun registrationOnlyIncludesDiagnosticsWhenAttachedByCentralHeartbeat() {
        val registration = EdgeTerminalRegistrationRequest("device", null, "Demo", "1", "android", "", emptyList())
        val json = Json { explicitNulls = false }
        assertFalse("center_route_diagnostics" in json.encodeToJsonElement(registration).jsonObject)
        val diagnostic = CenterRouteDiagnostics(
            CenterSelection(300, 100, "wifi", 0, th.target(), cn.target(), cn.target(), "failover"),
            CenterBusiness(250, cn.host, "", cn.ip, false, 0),
            CenterProbeRound(300, 0, listOf(th.result(0), cn.result(100, 90, 80))),
        )
        val wire = json.encodeToJsonElement(registration.copy(centerRouteDiagnostics = diagnostic)).jsonObject
        val rows = wire.getValue("center_route_diagnostics").jsonObject
        assertEquals("100", rows.getValue("selection").jsonObject.getValue("network_since_ms").toString())
        assertEquals("false", rows.getValue("business").jsonObject.getValue("proxy").toString())
        assertEquals("0", rows.getValue("probes").jsonObject.getValue("items").jsonArray[0].jsonObject["successes"].toString())
        assertEquals(diagnostic, json.decodeFromString<CenterRouteDiagnostics>(rows.toString()))
    }
}
