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

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Connection
import okhttp3.ConnectionPool
import okhttp3.EventListener
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.InterruptedIOException
import java.net.Proxy
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.coroutines.resume

internal const val PROBE_TIMEOUT_MS = 4_000L
internal const val ROUTE_VALID_MS = 600_000L
internal const val RECOVERY_DELAY_MS = 30_000L

internal fun Request.isCenterBusiness(base: HttpUrl): Boolean {
    val path = url.encodedPath
    return path.startsWith(base.encodedPath) &&
        !path.endsWith("/mobile/center-probe") && !path.endsWith("/mobile/center-routes") &&
        !path.contains("/edge/terminals/") && !path.endsWith("/edge/nodes")
}

private val inboxPath = Regex("/mobile/app/inbound/sessions/[0-9]+/inbox(?:/receipts)?$")
internal fun String.isInboundInbox() = inboxPath.containsMatchIn(this)

internal fun Request.canChangeRoute(sent: Boolean) = !sent || method == "GET" || method == "HEAD"

internal fun centerHttpClient(): OkHttpClient = OkHttpClient.Builder()
    .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
    .addInterceptor(PaymentAttachmentTimeouts)
    .addNetworkInterceptor { chain ->
        val request = chain.request()
        if (!request.canChangeRoute(request.tag(CenterAttempt::class.java)?.sent == true)) {
            throw java.net.ProtocolException("Write already dispatched")
        }
        chain.proceed(request)
    }
    .eventListenerFactory { it.request().tag(CenterAttempt::class.java) ?: EventListener.NONE }
    .build()

internal class CenterAttempt(
    private val connected: (String, Boolean) -> Unit = { _, _ -> },
) : EventListener() {
    var finished: (Call) -> Unit = {}
    override fun callEnd(call: Call) = finished(call)
    override fun callFailed(call: Call, ioe: IOException) = finished(call)

    override fun connectionAcquired(call: Call, connection: Connection) {
        val proxy = connection.route().proxy.type() != Proxy.Type.DIRECT
        val address = if (proxy) "" else connection.socket().inetAddress?.hostAddress.orEmpty().substringBefore('%')
        val canonical = if (':' in address) HttpUrl.Builder().scheme("https").host(address).build().host else address
        connected(canonical, proxy)
    }

    @Volatile var sent = false
    override fun requestHeadersStart(call: Call) {
        sent = true
    }
}

@Serializable
private data class ProbeIdentity(@SerialName("center_id") val id: String)

@Serializable
private data class ProbeResponse(val code: Int, val data: ProbeIdentity)

internal fun centerProbeRequest(line: CenterLine): Request = Request.Builder()
    .url(HttpUrl.Builder().scheme("https").host(line.host).encodedPath("/api/mobile/center-probe").build())
    .header("X-FSCM-Client", "mobile-app")
    .header("Cache-Control", "no-cache, no-store")
    .build()

internal fun Response.probeError(json: Json, expected: String): String {
    if (code != 200) return "http"
    val content = body?.string() ?: return "invalid"
    val reply = runCatching { json.decodeFromString<ProbeResponse>(content) }.getOrNull() ?: return "invalid"
    return when {
        reply.code != 0 -> "invalid"
        reply.data.id != expected -> "identity"
        else -> ""
    }
}

private fun IOException.toSample() = CenterSample(
    error = when (this) {
        is SSLException -> "tls"
        is InterruptedIOException -> "timeout"
        else -> "connect"
    },
)

// Each sample gets a cold connection. Never use the business interceptor or another line as fallback.
internal suspend fun measureCenter(
    pinned: OkHttpClient,
    request: Request,
    expected: String,
    json: Json,
): CenterSample = suspendCancellableCoroutine { waiting ->
    val call = pinned.newBuilder()
        .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
        .callTimeout(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .build().newCall(request)
    waiting.invokeOnCancellation { call.cancel() }
    val began = System.nanoTime()
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = waiting.resume(e.toSample())

        override fun onResponse(call: Call, response: Response) {
            val result = try {
                val error = response.use { it.probeError(json, expected) }
                if (error.isEmpty()) {
                    CenterSample(latencyMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - began).coerceAtLeast(1))
                } else {
                    CenterSample(error = error)
                }
            } catch (e: IOException) {
                e.toSample()
            }
            waiting.resume(result)
        }
    })
}

internal suspend fun probeCenterLines(
    lines: List<CenterLine>,
    current: CenterLine?,
    country: String,
    full: Boolean,
    sample: suspend (CenterLine) -> CenterSample,
    progress: (CenterLine, CenterProbe) -> Unit,
): Map<CenterLine, CenterProbe> = coroutineScope {
    val samples = lines.associateWith { mutableListOf<CenterSample>() }
    val results = mutableMapOf<CenterLine, CenterProbe>()
    suspend fun pass(targets: List<CenterLine>) {
        targets.map { line ->
            async {
                val attempts = samples.getValue(line)
                attempts += sample(line)
                val result = line.summarize(attempts, System.currentTimeMillis())
                progress(line, result)
                line to result
            }
        }.awaitAll().forEach { (line, result) -> results[line] = result }
    }
    pass(lines)
    val followUp = if (full) {
        lines
    } else {
        val best = rankCenterLines(lines, results, country).filter { results.getValue(it).successes > 0 }.take(2)
        (best + listOfNotNull(current) + lines.filter { it.dnsLan }).distinct().filter { it in lines }
    }
    repeat(2) { pass(followUp) }
    results
}
