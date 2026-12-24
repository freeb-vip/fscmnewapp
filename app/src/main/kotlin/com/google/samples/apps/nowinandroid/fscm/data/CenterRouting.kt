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
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.SystemClock
import android.telephony.TelephonyManager
import android.util.Log
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.samples.apps.nowinandroid.BuildConfig
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.EventListener
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random

private val Context.centerRoutesStore by preferencesDataStore(name = "center_routes")

@Serializable
internal data class CenterLine(val host: String, val ip: String, val country: String, val lan: Boolean, val networks: List<String> = emptyList())

@Serializable
internal data class CenterSnapshot(@SerialName("center_id") val id: String, val version: Long, val routes: List<CenterLine>)

@Serializable
private data class ManifestResponse(val code: Int, val data: CenterSnapshot)

private fun literalIP(ip: String): InetAddress {
    require(ip.matches(Regex("[0-9.]+|[0-9a-fA-F:]+")) && ('.' in ip || ':' in ip))
    return InetAddress.getByName(ip)
}

private class LineClient(val client: OkHttpClient) {
    @Volatile var verified = false
}

private data class CenterNetwork(val net: Network?, val type: String, val links: List<String>)

/** Replaced on a manifest/network change so delayed results cannot affect the new set of routes. */
private class RouteSession(
    val network: CenterNetwork,
    val snapshot: CenterSnapshot?,
    val policy: CenterRoutePolicy,
    val since: Long,
    val direct: OkHttpClient,
) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val clients = mutableMapOf<CenterLine, LineClient>()
    val recovering = mutableMapOf<CenterLine, Job>()
    val pending = mutableMapOf<CenterLine, CenterProbe>()
    val changedDuringRound = mutableSetOf<CenterLine>()
    var round: Job? = null
    var fullRound = false
    var nextTest = 0L
    var nextDns = 0L
    var completed: CenterProbeRound? = null
    val version get() = snapshot?.version ?: 0L
}

@Singleton
class CenterRouting @Inject constructor(
    @param:ApplicationContext private val context: Context,
    @param:FscmJson private val json: Json,
) : Interceptor {
    private val recentUses = mutableMapOf<Triple<Long, String, String>, CenterRouteUse>()

    @Synchronized
    internal fun recentRoutes(namespace: Long): List<CenterRouteUse> {
        val cutoff = System.currentTimeMillis() - 900_000L
        recentUses.values.removeAll { it.usedAtMs < cutoff }
        return recentUses.filterKeys { it.first == namespace }.values.sortedByDescending { it.usedAtMs }.take(65)
    }

    @PublishedApi
    internal fun confirmBusinessResponse(response: Response) {
        recordUse(response.request, response, response.request.tag(CenterSnapshot::class.java)?.version ?: 0)
    }

    @Synchronized
    private fun recordUse(request: Request, response: Response, version: Long) {
        val ns = request.header("X-Namespace-ID")?.toLongOrNull() ?: return
        if (!response.isSuccessful || !request.isCenterBusiness(base)) return
        val line = response.request.tag(CenterLine::class.java)
        if (line == null && response.request.url.host != base.host) return
        val host = line?.host ?: request.url.host
        val ip = line?.ip.orEmpty()
        recentUses[Triple(ns, host, ip)] = CenterRouteUse(host, ip, version, System.currentTimeMillis())
    }

    private val base = BuildConfig.BACKEND_URL.toHttpUrl()
    private val key = stringPreferencesKey(base.toString())
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val children = ConcurrentHashMap<Call, Call>()
    val cancellation = object : EventListener() {
        override fun canceled(call: Call) {
            children.remove(call)?.cancel()
        }
    }
    private val direct = centerHttpClient()
    private val ready = kotlinx.coroutines.CompletableDeferred<Unit>()

    // Leave a slot available for a user's verification even with a 64-line queue.
    private val probeSlots = Semaphore(4)
    private val backgroundSlots = Semaphore(3)
    private val retestLock = Mutex()
    private val mutableStatus = MutableStateFlow(CenterRouteStatus())
    private val networkFailures = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    internal val status = mutableStatus.asStateFlow()
    internal val failures = networkFailures.asSharedFlow()
    private var retryInbox: (() -> Unit)? = null

    // The upload worker already tried the next candidate and reconciled the
    // event IDs. Notify only when that recovery failed, then wake once when
    // the network or preferred route changes. WorkManager survives restarts.
    @Synchronized
    internal fun inboxUnavailable(wake: () -> Unit) {
        retryInbox = wake
        networkFailures.tryEmit(Unit)
    }

    @Synchronized
    internal fun inboxAvailable() {
        retryInbox = null
    }

    internal val diagnosticsChanged = changes.asSharedFlow()
    private val businesses = mutableMapOf<Long, CenterBusiness>()
    private var selection: CenterSelection? = null

    @Volatile private var snapshot: CenterSnapshot? = null

    @Volatile private var session: RouteSession? = null

    @Volatile private var due = 0L

    @Volatile private var foreground = false

    @Synchronized
    internal fun diagnostics(namespace: Long): CenterRouteDiagnostics? {
        val current = selection ?: return null
        return CenterRouteDiagnostics(current, businesses[namespace], session?.completed)
    }

    // Called only under this router's monitor. Never hold the lock across a network exchange.
    private fun publish(run: RouteSession, report: Boolean = false) {
        val policy = run.policy
        val effective = policy.effective
        val recommended = policy.recommended
        val old = selection
        val next = CenterSelection(
            atMs = old?.atMs ?: 0,
            networkSinceMs = run.since,
            network = run.network.type,
            version = run.version,
            manual = policy.manual?.target(),
            effective = effective?.target(),
            recommended = recommended?.target(),
            reason = policy.reason,
        )
        if (next != old) selection = next.copy(atMs = maxOf(System.currentTimeMillis(), next.atMs + 1))
        mutableStatus.value = CenterRouteStatus(
            network = run.network.type,
            version = run.version,
            lines = policy.ranked,
            manual = policy.manual,
            effective = effective,
            recommended = recommended,
            business = mutableStatus.value.business,
            probes = if (run.round != null) run.pending.values.toList() else policy.results,
            testing = run.round != null,
            reason = policy.reason,
        )
        if (effective != null && (old?.effective != next.effective || old?.networkSinceMs != next.networkSinceMs)) {
            retryInbox?.let { wake ->
                retryInbox = null
                scope.launch { wake() }
            }
        }
        if (report) changes.tryEmit(Unit)
    }

    private fun saveMeasurements(run: RouteSession) {
        val results = run.policy.results
        // Older centers accept up to 64 samples. Keep the active and recommended routes in a full manifest.
        val items = if (results.size <= 64) {
            results
        } else {
            val priority = listOfNotNull(run.policy.effective, run.policy.manual, run.policy.recommended).map { it.target() }
            results.sortedByDescending { CenterTarget(it.host, it.ip) in priority }.take(64)
        }
        if (run.completed?.items == items) return
        val at = maxOf(System.currentTimeMillis(), (run.completed?.atMs ?: 0L) + 1)
        run.completed = CenterProbeRound(at, run.version, items)
    }

    fun start() {
        scope.launch {
            try {
                context.centerRoutesStore.data.first()[key]?.let { snapshot = validate(json.decodeFromString<CenterSnapshot>(it)) }
            } catch (e: Exception) {
                Log.w(TAG, "Route cache unavailable", e)
            } finally {
                ready.complete(Unit)
            }
            while (true) {
                refresh()
                delay(30_000)
            }
        }
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = refreshSoon()
            override fun onLost(network: Network) = refreshSoon()
            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) = refreshSoon()
            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) = refreshSoon()
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            connectivity.registerDefaultNetworkCallback(callback)
        } else {
            connectivity.registerNetworkCallback(NetworkRequest.Builder().build(), callback)
        }
        val work = PeriodicWorkRequestBuilder<CenterRoutesWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork("center-routes", ExistingPeriodicWorkPolicy.KEEP, work)
    }

    fun setForeground(visible: Boolean) {
        foreground = visible
        if (visible) refreshSoon()
    }

    fun refreshSoon() {
        scope.launch {
            ready.await()
            val run = current()
            if (foreground) test(run, full = false)
            if (SystemClock.elapsedRealtime() >= due) refresh()
        }
    }

    @Synchronized
    private fun current(): RouteSession {
        val active = connectivity.activeNetwork
        val caps = active?.let { connectivity.getNetworkCapabilities(it) }
        val type = when {
            active == null -> "none"
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true -> "vpn"
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "wifi"
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "cellular"
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true -> "ethernet"
            else -> "other"
        }
        val links = active?.let { connectivity.getLinkProperties(it) }?.linkAddresses.orEmpty()
        val network = CenterNetwork(active, type, links.map { it.toString() }.sorted())
        val old = session
        val manifest = snapshot
        val changed = old?.network != network
        if (!changed && old.snapshot == manifest) return old
        if (old != null) {
            old.scope.cancel()
            val pools = old.clients.values.map { it.client.connectionPool } + old.direct.connectionPool
            scope.launch { pools.forEach { it.evictAll() } }
        }
        if (changed) {
            businesses.clear()
            mutableStatus.value = CenterRouteStatus()
            due = 0
        }
        val lines = if (active == null) emptyList() else manifest?.routes.orEmpty().filter { eligible(it, active) }
        val previous = old?.policy?.manual
        val manual = if (changed) null else lines.firstOrNull { it.host == previous?.host && it.ip == previous.ip }
        val reason = when {
            changed && old != null -> "network_changed"
            manual != null -> "manual"
            previous != null -> "removed"
            lines.isEmpty() -> "dns"
            else -> "automatic"
        }
        val region = when {
            !changed -> old.policy.country
            type == "cellular" -> context.getSystemService(TelephonyManager::class.java)?.networkCountryIso.orEmpty().uppercase()
            else -> ""
        }
        val policy = CenterRoutePolicy(lines, region, manual, reason)
        val fallback = direct.newBuilder().connectionPool(ConnectionPool())
            .addNetworkInterceptor { chain ->
                // System DNS may return the very LAN endpoint rejected by a pinned identity probe.
                val connection = chain.connection()
                if (connection != null && connection.route().proxy.type() == Proxy.Type.DIRECT) {
                    val remote = connection.socket().inetAddress
                    if (remote.isPrivateCenterAddress() && synchronized(this) { policy.rejectedAddress(base.host, remote) }) {
                        throw IOException("Center identity mismatch on DNS fallback")
                    }
                }
                chain.proceed(chain.request())
            }.build()
        val run = RouteSession(
            network,
            manifest,
            policy,
            if (!changed) old.since else System.currentTimeMillis(),
            fallback,
        )
        session = run
        if (manual != null && previous != null && !old.policy.isAvailable(previous)) {
            run.policy.failed(manual)
            scheduleRecovery(run, manual)
        }
        publish(run)
        if (foreground) test(run, full = false)
        return run
    }

    private fun validate(s: CenterSnapshot): CenterSnapshot {
        require(s.id.isNotBlank() && s.version >= 0 && s.routes.size <= 64)
        require(s.routes.distinctBy { it.target() }.size == s.routes.size)
        s.routes.forEach {
            require(("https://" + it.host).toHttpUrl().host == it.host)
            literalIP(it.ip)
            require(!it.lan || it.networks.isNotEmpty())
            for (cidr in it.networks) {
                val address = literalIP(cidr.substringBefore('/'))
                require((cidr.substringAfter('/').toIntOrNull() ?: 0) in 1..address.address.size * 8)
            }
            require(it.country.matches(Regex("[A-Z]{2}")))
        }
        return s
    }

    internal suspend fun refresh(): Boolean {
        ready.await()
        return mutex.withLock {
            val run = current()
            if (run.network.net == null) return@withLock false
            if (foreground) test(run, full = false)
            if (SystemClock.elapsedRealtime() < due) return@withLock true
            val old = run.snapshot
            var request = Request.Builder().url(base.resolve("mobile/center-routes")!!)
            if (old != null) request = request.header("If-None-Match", "\"${old.id}-${old.version}\"")
            try {
                route(request.build(), run, null).use { r ->
                    if (current() !== run) return@withLock false
                    if (r.code == 200) {
                        require(base.isHttps || BuildConfig.DEBUG)
                        val reply = json.decodeFromString<ManifestResponse>(r.body!!.string())
                        val next = validate(reply.data)
                        require(reply.code == 0 && (old == null || old.id == next.id && old.version <= next.version))
                        context.centerRoutesStore.edit { it[key] = json.encodeToString(CenterSnapshot.serializer(), next) }
                        snapshot = next
                    } else if (r.code == 404 && old == null) {
                        due = SystemClock.elapsedRealtime() + 600_000
                        return@withLock true
                    } else if (r.code != 304 || old == null) {
                        throw IOException("Manifest HTTP ${r.code}")
                    }
                    synchronized(this) {
                        val latest = current()
                        if (run.network == latest.network) {
                            r.header("X-FSCM-Country")?.let { latest.policy.country = it }
                            due = SystemClock.elapsedRealtime() + Random.nextLong(600_000, 720_001)
                        }
                    }
                    Log.i(TAG, "Confirmed version=${snapshot?.version} routes=${snapshot?.routes?.size}")
                }
                true
            } catch (e: Exception) {
                if (session === run) due = SystemClock.elapsedRealtime() + RECOVERY_DELAY_MS
                Log.w(TAG, "Route sync deferred: ${e.message}")
                false
            }
        }
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        if (req.url.host != base.host || req.url.port != base.port || req.url.scheme != base.scheme) return chain.proceed(req)
        runBlocking { ready.await() }
        val run = current()
        val s = run.snapshot
        val response = try {
            route(req, run, chain.call())
        } catch (e: IOException) {
            if (!chain.call().isCanceled() && req.isCenterBusiness(base) && !req.url.encodedPath.isInboundInbox()) networkFailures.tryEmit(Unit)
            throw e
        }
        if (response.code in GATEWAY_FAILURES && req.isCenterBusiness(base) && !req.url.encodedPath.isInboundInbox()) networkFailures.tryEmit(Unit)
        if (response.isSuccessful && SystemClock.elapsedRealtime() >= due) refreshSoon()
        if (req.tag(retrofit2.Invocation::class.java) == null) {
            recordUse(req, response, s?.version ?: 0)
            return response
        }
        val observedRequest = response.request.newBuilder().tag(CenterSnapshot::class.java, s).build()
        return response.newBuilder().request(observedRequest).build()
    }

    private fun client(line: CenterLine, run: RouteSession): LineClient = synchronized(this) {
        val net = run.network.net
        if (session !== run || net == null || line !in run.policy.lines) throw IOException("Route changed")
        run.clients.getOrPut(line) {
            val ip = literalIP(line.ip)
            val dns = object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    if (hostname != line.host) throw java.net.UnknownHostException(hostname)
                    return listOf(ip)
                }
            }
            LineClient(
                direct.newBuilder().dns(dns).proxy(Proxy.NO_PROXY).socketFactory(net.socketFactory)
                    .connectionPool(ConnectionPool()).connectTimeout(2, TimeUnit.SECONDS).build(),
            )
        }
    }

    private fun eligible(line: CenterLine, net: Network): Boolean {
        if (!line.lan) return true
        val links = connectivity.getLinkProperties(net)?.linkAddresses.orEmpty()
        return line.networks.any { cidr ->
            val bits = cidr.substringAfter('/').toIntOrNull() ?: return@any false
            val address = literalIP(cidr.substringBefore('/')).address
            links.any { sameEdgeSubnet(it.address.address, address, bits) }
        }
    }

    private suspend fun backgroundSample(run: RouteSession, line: CenterLine): CenterSample =
        backgroundSlots.withPermit { sample(run, line) }

    private suspend fun sample(run: RouteSession, line: CenterLine): CenterSample = probeSlots.withPermit {
        if (run !== session || run.snapshot == null) return@withPermit CenterSample(error = "connect")
        try {
            val endpoint = client(line, run)
            val result = measureCenter(endpoint.client, centerProbeRequest(line), run.snapshot.id, json)
            endpoint.verified = result.latencyMs != null
            result
        } catch (_: IOException) {
            CenterSample(error = "connect")
        }
    }

    internal fun retest() {
        scope.launch {
            ready.await()
            if (!retestLock.tryLock()) return@launch
            try {
                val run = current()
                if (run.snapshot == null) {
                    synchronized(this@CenterRouting) {
                        if (session === run) mutableStatus.value = mutableStatus.value.copy(testing = true)
                    }
                    due = 0
                    refresh()
                    synchronized(this@CenterRouting) {
                        if (session === run) publish(run)
                    }
                }
                test(current(), full = true)
            } finally {
                retestLock.unlock()
            }
        }
    }

    private suspend fun resolveLan(run: RouteSession): List<CenterLine>? {
        val network = run.network.net ?: return emptyList()
        val manifest = run.snapshot ?: return emptyList()
        if (!base.isHttps || base.port != 443) return emptyList()
        // Android DNS can outlive a coroutine timeout. Never wait for it on a business request.
        val lookup = run.scope.async {
            try {
                val answers = network.getAllByName(base.host).toList()
                val local = connectivity.getLinkProperties(network)?.linkAddresses.orEmpty().map { it.address }
                dnsLanLines(base.host, answers, local, manifest.routes)
            } catch (_: IOException) {
                null
            }
        }
        return withTimeoutOrNull(1_500L) { lookup.await() }
    }

    private fun replaceDns(run: RouteSession, discovered: List<CenterLine>) {
        for (line in run.policy.updateDns(discovered)) {
            run.recovering.remove(line)?.cancel()
            val pool = run.clients.remove(line)?.client?.connectionPool
            if (pool != null) scope.launch { pool.evictAll() }
        }
    }

    @Synchronized
    private fun test(run: RouteSession, full: Boolean) {
        if (run !== session || run.network.net == null || run.snapshot == null) return
        val now = SystemClock.elapsedRealtime()
        val dueForRound = full || now >= run.nextTest
        if (!dueForRound && now < run.nextDns) return
        if (run.round != null) {
            if (!full || run.fullRound) return
            run.round?.cancel()
        }
        val policy = run.policy
        run.pending.clear()
        run.changedDuringRound.clear()
        run.fullRound = full
        val job = run.scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val token = coroutineContext[Job]
            val discovered = resolveLan(run)
            val (lines, first, country) = synchronized(this@CenterRouting) {
                if (run.round !== token || current() !== run) return@launch
                val existing = policy.lines.filter { it.dnsLan }
                // A transient lookup failure can retain a previously verified address only until the next round.
                val local = discovered ?: if (dueForRound) emptyList() else existing
                run.nextDns = SystemClock.elapsedRealtime() + if (discovered == null) RECOVERY_DELAY_MS else 60_000L
                if (local == existing && !dueForRound) {
                    run.round = null
                    publish(run)
                    return@launch
                }
                if (local != existing) replaceDns(run, local)
                publish(run)
                Triple(policy.lines, policy.effective, policy.country)
            }
            val results = probeCenterLines(lines, first, country, full, { backgroundSample(run, it) }) { line, result ->
                synchronized(this@CenterRouting) {
                    if (run === session && run.round === token) {
                        run.pending[line] = result
                        if (result.error in setOf("identity", "tls") && line !in run.changedDuringRound) {
                            failed(run, line, result)
                        }
                        mutableStatus.value = mutableStatus.value.copy(probes = run.pending.values.toList())
                    }
                }
            }
            synchronized(this@CenterRouting) {
                if (run.round !== token || current() !== run) return@synchronized
                run.round = null
                policy.finishRound(results, run.changedDuringRound + run.recovering.keys)
                val retryAll = policy.effective == null && policy.lines.isNotEmpty()
                run.nextTest = SystemClock.elapsedRealtime() + if (retryAll) RECOVERY_DELAY_MS else ROUTE_VALID_MS
                saveMeasurements(run)
                for (line in listOfNotNull(policy.manual, first).distinct()) {
                    if (!policy.isAvailable(line)) scheduleRecovery(run, line)
                }
                publish(run, report = true)
            }
        }
        run.round = job
        if (dueForRound) publish(run)
        job.start()
    }

    internal fun useAutomatic() {
        synchronized(this) {
            val run = session ?: return
            run.policy.automatic()
            publish(run, report = true)
        }
    }

    internal suspend fun selectLine(line: CenterLine): Boolean = withContext(Dispatchers.IO) {
        ready.await()
        val run = current()
        if (!synchronized(this@CenterRouting) { line in run.policy.lines }) return@withContext false
        val result = sample(run, line)
        synchronized(this@CenterRouting) {
            if (run !== current() || line !in run.policy.lines) return@synchronized false
            if (result.latencyMs == null) {
                failed(run, line, line.summarize(listOf(result), System.currentTimeMillis()))
                saveMeasurements(run)
                changes.tryEmit(Unit)
                return@synchronized false
            }
            run.recovering.remove(line)?.cancel()
            run.changedDuringRound.add(line)
            run.policy.manual(line, line.summarize(listOf(result), System.currentTimeMillis()))
            saveMeasurements(run)
            publish(run, report = true)
            true
        }
    }

    @Synchronized
    private fun failed(run: RouteSession, line: CenterLine, probe: CenterProbe? = null) {
        if (session !== run || line !in run.policy.lines) return
        run.changedDuringRound.add(line)
        if (run.policy.failed(line, probe)) {
            scheduleRecovery(run, line)
            publish(run)
        }
    }

    private fun scheduleRecovery(run: RouteSession, line: CenterLine) {
        if (line in run.recovering) return
        val job = run.scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val token = coroutineContext[Job]
            var interval = RECOVERY_DELAY_MS
            while (isActive) {
                delay(interval)
                val manual = synchronized(this@CenterRouting) { run.policy.manual == line }
                val samples = mutableListOf(backgroundSample(run, line))
                if (manual && samples.first().latencyMs != null) samples += backgroundSample(run, line)
                val result = line.summarize(samples, System.currentTimeMillis())
                synchronized(this@CenterRouting) {
                    if (session !== run || run.recovering[line] !== token) return@launch
                    run.changedDuringRound.add(line)
                    run.policy.recovered(line, result)
                    saveMeasurements(run)
                    val done = run.policy.isAvailable(line) || run.policy.manual != line && run.policy.effective != null
                    if (done) run.recovering.remove(line)
                    publish(run, report = run.policy.isAvailable(line))
                    if (done) return@launch
                }
                interval = (interval * 2).coerceAtMost(ROUTE_VALID_MS)
            }
        }
        run.recovering[line] = job
        job.start()
    }

    private fun observe(req: Request, run: RouteSession, line: CenterLine?): CenterAttempt {
        if (!req.isCenterBusiness(base)) return CenterAttempt()
        val namespace = req.header("X-Namespace-ID")?.toLongOrNull()
        return CenterAttempt { ip, proxy ->
            synchronized(this) {
                if (session !== run) return@synchronized
                val business = CenterBusiness(
                    System.currentTimeMillis(),
                    line?.host ?: req.url.host,
                    line?.ip.orEmpty(),
                    ip,
                    proxy,
                    run.version,
                )
                if (namespace != null) businesses[namespace] = business
                mutableStatus.value = mutableStatus.value.copy(business = business)
            }
        }
    }

    private fun route(req: Request, run: RouteSession, outer: Call?): Response {
        val start = SystemClock.elapsedRealtime()
        val remaining = synchronized(this) { run.policy.candidates().toMutableList() }
        val failedIPs = mutableSetOf<String>()
        val timeout = if (outer == null) PROBE_TIMEOUT_MS else 0L
        while (remaining.isNotEmpty() && SystemClock.elapsedRealtime() - start < 8_000) {
            val line = remaining.firstOrNull { it.ip !in failedIPs } ?: remaining.first()
            remaining.remove(line)
            if (!synchronized(this) { run.policy.isAvailable(line) }) continue
            val state = client(line, run)
            val attempt = observe(req, run, line)
            try {
                if (line.lan && !state.verified) {
                    synchronized(state) {
                        if (!state.verified) {
                            runBlocking {
                                probeSlots.withPermit {
                                    exchange(state.client, centerProbeRequest(line), outer, PROBE_TIMEOUT_MS).use {
                                        val id = run.snapshot?.id ?: throw IOException("No center identity")
                                        if (it.probeError(json, id).isNotEmpty()) throw IOException("Center identity mismatch")
                                    }
                                }
                            }
                            state.verified = true
                        }
                    }
                }
                if (!synchronized(this) { session === run && run.policy.isAvailable(line) }) continue
                val target = req.url.newBuilder().scheme("https").host(line.host).port(443).build()
                val routed = req.newBuilder().url(target).tag(CenterLine::class.java, line)
                    .tag(CenterAttempt::class.java, attempt).build()
                val res = exchange(state.client, routed, outer, timeout)
                if (res.code !in GATEWAY_FAILURES) {
                    // Keep a truncated inbox response inside the route failure boundary.
                    // The sender reconciles uncertain writes by event ID on the next line.
                    if (res.isSuccessful && req.url.encodedPath.isInboundInbox()) {
                        try {
                            res.peekBody(2L shl 20)
                        } catch (error: IOException) {
                            res.close()
                            throw error
                        }
                    }
                    return res
                }
                failed(run, line)
                if (!req.canChangeRoute(sent = true)) return res
                res.close()
            } catch (e: IOException) {
                if (outer?.isCanceled() == true) throw e
                failed(run, line)
                failedIPs.add(line.ip)
                if (!req.canChangeRoute(attempt.sent)) throw e
            }
        }
        if (session !== run) throw IOException("Route changed")
        val fallback = req.newBuilder().tag(CenterAttempt::class.java, observe(req, run, null)).build()
        return exchange(run.direct, fallback, outer, timeout)
    }

    private fun exchange(client: OkHttpClient, req: Request, outer: Call?, timeoutMs: Long): Response {
        val attempt = req.tag(CenterAttempt::class.java) ?: CenterAttempt()
        val call = client.newCall(req.newBuilder().tag(CenterAttempt::class.java, attempt).build())
        if (timeoutMs > 0) call.timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS)
        if (outer != null) {
            attempt.finished = { completed -> children.remove(outer, completed) }
            children[outer] = call
            if (outer.isCanceled()) call.cancel()
        }
        return call.execute()
    }

    private companion object {
        const val TAG = "FscmCenterRoutes"
        val GATEWAY_FAILURES = setOf(502, 503, 504)
    }
}

@HiltWorker
class CenterRoutesWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val routes: CenterRouting,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = if (routes.refresh()) Result.success() else Result.retry()
}
