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

import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Test
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.nio.file.Files
import java.security.KeyStore
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CenterProbeTransportTest {
    @Test
    fun monitoringDoesNotOverwriteBusinessAndWritesOnlyFailOverBeforeSending() {
        val base = "https://shop.example.org/api/".toHttpUrl()
        fun request(path: String) = Request.Builder().url(base.resolve(path)!!).build()
        listOf("mobile/center-probe", "mobile/center-routes", "edge/nodes", "edge/terminals/register", "edge/terminals/heartbeat").forEach {
            assertFalse(request(it).isCenterBusiness(base))
        }
        val login = request("auth/login")
        assertTrue(login.isCenterBusiness(base))
        assertTrue(login.canChangeRoute(sent = true))
        val write = login.newBuilder().post("{}".toRequestBody()).build()
        assertTrue(write.canChangeRoute(sent = false))
        assertFalse(write.canChangeRoute(sent = true))
    }

    @Test
    fun localTlsChecksHostIdentityColdSamplesReusedBusinessSocketsAndSingleDispatch() {
        // A one-off certificate for the loopback fixture, with normal TLS and hostname verification.
        val temp = Files.createTempDirectory("fscm-route-test")
        val store = temp.resolve("test.p12")
        val pass = UUID.randomUUID().toString()
        val keys = try {
            val tool = if (System.getProperty("os.name").orEmpty().startsWith("Windows")) "keytool.exe" else "keytool"
            val process = ProcessBuilder(
                requireNotNull(System.getProperty("java.home")) + "/bin/" + tool,
                "-genkeypair", "-alias", "loopback", "-keyalg", "EC", "-storetype", "PKCS12", "-keystore", store.toString(),
                "-storepass", pass, "-dname", "CN=route.test", "-ext", "SAN=dns:route.test", "-validity", "1", "-noprompt",
            ).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().use { it.readText() }
            assertEquals(0, process.waitFor(), output)
            KeyStore.getInstance("PKCS12").apply { Files.newInputStream(store).use { load(it, pass.toCharArray()) } }
        } finally {
            Files.deleteIfExists(store)
            Files.deleteIfExists(temp)
        }
        val km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keys, pass.toCharArray()) }
        val tm = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(keys) }
        val tls = SSLContext.getInstance("TLS").apply { init(km.keyManagers, tm.trustManagers, null) }
        val loopback = InetAddress.getByName("127.0.0.1")
        val server = HttpsServer.create(InetSocketAddress(loopback, 0), 0)
        val writes = AtomicInteger()
        val ports = CopyOnWriteArrayList<Int>()
        server.httpsConfigurator = HttpsConfigurator(tls)
        server.createContext("/") { exchange ->
            exchange.use {
                ports.add(it.remoteAddress.port)
                val write = it.requestMethod == "POST"
                if (write) writes.incrementAndGet()
                it.requestBody.readBytes()
                val content = """{"code":0,"data":{"center_id":"test"}}""".toByteArray()
                val status = when {
                    write -> 503
                    it.requestURI.path == "/redirect" -> 302
                    it.requestURI.path == "/gateway" -> 502
                    else -> 200
                }
                if (status == 302) it.responseHeaders.set("Location", "/")
                it.sendResponseHeaders(status, content.size.toLong())
                it.responseBody.write(content)
            }
        }
        server.start()
        val client = centerHttpClient().newBuilder()
            .sslSocketFactory(tls.socketFactory, tm.trustManagers.single() as X509TrustManager)
            .proxy(Proxy.NO_PROXY)
            .dns(object : Dns {
                override fun lookup(hostname: String) = listOf(loopback)
            })
            .build()
        try {
            val line = CenterLine("route.test", "127.0.0.1", "TH", false)
            val check = centerProbeRequest(line)
            val url = check.url.newBuilder().port(server.address.port).build()
            fun sample(host: String = line.host, id: String = "test", path: String = url.encodedPath) = runBlocking {
                val target = url.newBuilder().host(host).encodedPath(path).build()
                measureCenter(client, check.newBuilder().url(target).build(), id, Json)
            }
            assertTrue(sample().latencyMs!! > 0)
            assertEquals("identity", sample(id = "different").error)
            assertEquals("tls", sample(host = "wrong.test").error)
            assertEquals("http", sample(path = "/redirect").error)
            assertEquals("http", sample(path = "/gateway").error)
            assertEquals(4, ports.distinct().size)
            val peers = mutableListOf<String>()
            repeat(2) {
                val attempt = CenterAttempt { ip, proxy -> if (!proxy) peers.add(ip) }
                val request = Request.Builder().url(url).tag(CenterAttempt::class.java, attempt).build()
                client.newCall(request).execute().use { it.body!!.bytes() }
            }
            assertEquals(listOf(line.ip, line.ip), peers)
            assertEquals(1, ports.takeLast(2).distinct().size)
            val attempt = CenterAttempt()
            val write = Request.Builder().url(url).post("{}".toRequestBody()).tag(CenterAttempt::class.java, attempt).build()
            client.newCall(write).execute().use { assertEquals(503, it.code) }
            assertFalse(write.canChangeRoute(attempt.sent))
            assertEquals(1, writes.get())
        } finally {
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
            server.stop(0)
        }
    }
}
