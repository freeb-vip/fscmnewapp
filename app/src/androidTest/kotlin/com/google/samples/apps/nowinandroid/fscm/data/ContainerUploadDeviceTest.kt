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
import android.content.ContextWrapper
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import com.google.samples.apps.nowinandroid.R
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmTheme
import com.google.samples.apps.nowinandroid.core.testing.repository.TestUserDataRepository
import com.google.samples.apps.nowinandroid.fscm.device.ReceivingScanFeedback
import com.google.samples.apps.nowinandroid.fscm.device.ScannerManager
import com.google.samples.apps.nowinandroid.fscm.ui.ContainerWorkViewModel
import com.google.samples.apps.nowinandroid.fscm.ui.InboundSessionScreen
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ContainerUploadDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val loseReply get() = InstrumentationRegistry.getArguments().getString("loseReply") == "true"

    private fun fixture(
        live: Boolean,
        savedDatabase: String? = null,
        respond: ((Request) -> String)? = null,
        test: suspend (Context, FscmDatabase, ContainerInboundRepository, FscmApiClient, ContainerSyncScheduler) -> Unit,
    ) = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val name = "field-test-" + UUID.randomUUID()
        val folder = File(app.cacheDir, name).also { check(it.mkdirs()) }
        val context = object : ContextWrapper(app) {
            var dedicated = false
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File {
                dedicated = true
                return folder
            }
        }
        val identity = DeviceIdentityManager(context)
        val clock = TrustedClock(context)
        val sessions = SessionStore(context, Json, SessionCipher(context), identity, OfflineLeaseVerifier(), clock)
        check(sessions.current() == SessionState() && context.dedicated)

        val role = "四海仓库"
        sessions.applyAuth(
            AuthPayload(
                user = UserProfile(id = 3, name = "worker", role = role),
                effectiveRole = role,
                currentNamespace = NamespaceProfile(id = 1),
                permissions = listOf("receiving_records", "mobile-app:inbound-management"),
            ),
        )
        val deny = AtomicBoolean(true)
        val dropWriteReply = AtomicBoolean(loseReply)
        val dropLookup = AtomicBoolean(loseReply)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            check(request.url.host == "127.0.0.1")
            if (respond != null) {
                val reply = respond(request)
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200)
                    .message("OK").body(reply.toResponseBody("application/json".toMediaType())).build()
            } else if (!live || request.url.encodedPath.endsWith("/start") && deny.getAndSet(false)) {
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(403)
                    .message("Denied").body("{}".toResponseBody()).build()
            } else if (request.url.encodedPath.endsWith("/inbox") && dropWriteReply.getAndSet(false)) {
                chain.proceed(request).close()
                throw IOException("Lost response after write")
            } else if (request.url.encodedPath.endsWith("/inbox/receipts") && dropLookup.getAndSet(false)) {
                throw IOException("First lookup unavailable")
            } else {
                chain.proceed(request)
            }
        }.build()
        val json = Json { ignoreUnknownKeys = true }
        val transport = Retrofit.Builder().baseUrl("http://127.0.0.1:18927/").client(client)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build().create(FscmRetrofitApi::class.java)
        val api = FscmApiClient(CenterRouting(context, json), transport, sessions, json, identity, clock)
        val scheduler = ContainerSyncScheduler(context)
        loadFscmSqlCipher()
        val key = if (savedDatabase == null) UUID.randomUUID().toString() else "demo-1230-only"
        val db = Room.databaseBuilder(app, FscmDatabase::class.java, savedDatabase ?: name)
            .addMigrations(CONTAINER_MIGRATION_28_29)
            .openHelperFactory(SupportOpenHelperFactory(key.encodeToByteArray())).build()
        try {
            val repository = ContainerInboundRepository(
                context, db, api, sessions, identity, scheduler,
                CrossOrderReceivingRepository(api, db, sessions, LocalInboundSyncScheduler(context), identity),
                WarehouseLocationRepository(api, sessions, db.warehouseLocationDao()),
                LocalSkuCatalogRepository(api, sessions, db),
                BoxLabelMappingRepository(api, sessions, db.boxLabelMappingDao(), db), Json,
            )

            if (live) {
                val factory = object : WorkerFactory() {
                    override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters): ListenableWorker? =
                        if (workerClassName == ContainerSyncWorker::class.java.name) {
                            ContainerSyncWorker(appContext, workerParameters, db, sessions, api, repository, scheduler)
                        } else {
                            null
                        }
                }
                WorkManager.initialize(app, Configuration.Builder().setWorkerFactory(factory).build())
            }
            db.warehouseLocationDao().upsertAll(
                listOf(LocalWarehouseLocationEntity(3, 1, 1, 1, "WH", "WH", 1, "A", "A", "A-09-01", "A-09-01", "storage", true, "", 1)),
            )
            test(app, db, repository, api, scheduler)
        } finally {
            if (live) WorkManager.getInstance(app).cancelUniqueWork("inbound-container-false").result.get()
            db.close()
            app.deleteDatabase(name)
            folder.deleteRecursively()
        }
    }

    // Instrumentation only. A previous demo APK may pre-seed this private fixture for an actual upgrade.
    @Test
    fun offlineCrossOrderSync() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("isolatedPda") == "true")
        val upgraded = InstrumentationRegistry.getArguments().getString("restore28") == "true"
        val received = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Long>>()
        val writes = AtomicLong()
        fun reply(request: Request): String {
            val path = request.url.encodedPath
            if (path.endsWith("/receiving-sessions")) {
                return Json.encodeToString(
                    listOf(26L, 27L).map {
                        ReceivingSession(id = it, warehouseCode = "WH", inboundStatus = "pending", inboundAppHidden = it == 27L, consolidationOrder = BoxLabelDocumentRef(it, "CO-" + it))
                    },
                )
            }
            val session = path.substringAfter("/sessions/").substringBefore("/").toLong()
            return when {
                path.endsWith("/containers") -> Json.encodeToString(
                    InboundContainers(1, "WH", "CO-" + session, "pending", listOf(InboundContainer(session * 10, "TEST", 102))),
                )
                path.endsWith("/catalog") -> {
                    val items = (1..104).map { n ->
                        val planned = (n in 2..103) == (session == 27L)
                        ContainerBox(plan = 1000L + n, label = "BOX-" + n, eligible = true, planned = planned, inContainer = planned)
                    }
                    Json.encodeToString(CatalogPage(items, 0))
                }
                path.endsWith("/start") -> """{"token":"demo-run"}"""
                path.endsWith("/inbox") || path.endsWith("/inbox/receipts") -> {
                    val buffer = Buffer()
                    requireNotNull(request.body).writeTo(buffer)
                    val items = Json.parseToJsonElement(buffer.readUtf8()).jsonObject.getValue("items").jsonArray
                    check(items.size in 1..100)
                    val replies = items.map { element ->
                        val item = element.jsonObject
                        val id = item.getValue("event_id").jsonPrimitive.content
                        val seq = item.getValue("seq").jsonPrimitive.long
                        if (path.endsWith("/inbox")) {
                            val n = item.getValue("raw_code").jsonPrimitive.content.substringAfter("-").toInt()
                            check(session == if (n in 2..103) 27L else 26L)
                            check(item.getValue("location_code").jsonPrimitive.content == "A-09-01")
                            check(item.getValue("scanned_at").jsonPrimitive.content == "2026-12-29T09:00:00Z")
                            check(received.putIfAbsent(id, session to seq) == null)
                            writes.incrementAndGet()
                        }
                        val status = if (id !in received.keys) {
                            "missing"
                        } else if (path.endsWith("/inbox")) {
                            "queued"
                        } else {
                            "received"
                        }
                        ContainerAck(event = id, status = status)
                    }
                    """{"items":${Json.encodeToString(replies)}}"""
                }
                else -> error("unexpected path $path")
            }
        }
        fixture(true, if (upgraded) "test-only-inbound-v28-1230" else null, ::reply) { app, db, repo, _, _ ->
            val dao = db.containerInbound()
            if (!upgraded) {
                val seed = ContainerRun(userId = 3, namespaceId = 1, sessionId = 26, containerId = 260, device = "demo-device", warehouse = "WH", cycle = 1, token = "registered", location = "A-09-01", lastSeq = 104)
                dao.create(seed)
                for (i in 1..104) {
                    dao.add(ContainerEvent(runId = seed.id, userId = 3, namespaceId = 1, seq = i.toLong(), raw = "BOX-$i", plan = 1000L + i, location = "A-09-01", at = "2026-12-29T09:00:00Z", operator = "worker", status = "local", unplanned = i in 2..103))
                }
            }
            val from = requireNotNull(dao.find(3, 1, 26, 260, 1))
            val rows = dao.snapshot(from.id)
            assertEquals(104, rows.size)
            Log.i("OfflineUpgrade", "before sync v29 hash=" + rows.map { it.id }.hashCode())
            assertTrue(rows.all { it.pending })
            repo.sync()
            withTimeout(65000) {
                while (true) {
                    val tasks = dao.all(3, 1)
                    if (tasks.size == 2 && tasks.all { dao.pending(it.id).isEmpty() }) break
                    kotlinx.coroutines.delay(300)
                }
            }
            val target = requireNotNull(dao.find(3, 1, 27, 270, 1))
            val kept = dao.snapshot(from.id)
            val moved = dao.snapshot(target.id)
            assertEquals(setOf(1L, 2L), kept.map { it.seq }.toSet())
            assertEquals((1L..102L).toSet(), moved.map { it.seq }.toSet())
            assertEquals(OfflineRoutedSummary(102, 0, 2), dao.routed(from.id).first())
            assertTrue(moved.all { it.originalRun == from.id && it.originalSeq == it.seq + 1 && !it.unplanned })
            assertEquals(rows.map { it.id }.toSet(), (kept + moved).map { it.id }.toSet())
            assertEquals(rows.map { it.id }.toSet(), received.keys.toSet())
            assertTrue((kept + moved).all { !it.pending && it.status == "received" })
            if (upgraded) assertTrue(dao.snapshot(dao.all(99, 1).single().id).single().pending)
            repo.sync()
            kotlinx.coroutines.delay(2000)
            assertEquals(104L, writes.get())
            Log.i("OfflineUpgrade", "sync OK, 26=2 27=102 writes=" + writes.get() + " restored=" + upgraded)
            WorkManager.getInstance(app).cancelAllWork().result.get()
        }
    }

    // Run alone in the demo instrumentation process, with adb reverse to a disposable Go fixture.
    @Test
    fun newScanBypassesRegistrationBackoff() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("isolatedPda") == "true")
        fixture(true) { _, db, repo, api, scheduler ->
            val info = api.get<JsonObject>("fixture")
            val scope = repo.scope(info.getValue("session").jsonPrimitive.long)
            val containers = requireNotNull(repo.containers(scope, true))
            val container = containers.items.single()
            val catalog = requireNotNull(repo.catalog(scope, container.id, containers.cycle, true))
            val run = repo.open(scope, containers, container)
            val dao = db.containerInbound()
            repo.capture(run, catalog, "A-09-01")
            withTimeout(20000) { scheduler.failures.first { it[run.id] == ContainerUploadFailure.Permission } }
            val box = catalog.boxes.first { it.plan == info.getValue("plan").jsonPrimitive.long }
            val start = System.nanoTime()
            val row = requireNotNull(repo.capture(run, catalog, box.label))
            assertTrue(row.pending)
            assertTrue(dao.unsent(run.id).isEmpty())
            repo.completeLocation(requireNotNull(dao.run(run.id)))
            if (loseReply) {
                withTimeout(20000) { scheduler.failures.first { it[run.id] == ContainerUploadFailure.Connection } }
                assertEquals(row.id, dao.pending(run.id).single().id)
            }
            val result = withTimeout(if (loseReply) 65000L else 25000L) { dao.events(run.id).first { it.singleOrNull()?.pending == false }.single() }
            assertEquals(row.id, result.id)
            assertEquals("received", result.status)
            assertEquals("A-09-01", result.location)
            assertTrue(dao.pending(run.id).isEmpty())
            withTimeout(5000) { scheduler.failures.first { run.id !in it } }
            Log.i("InboundDeviceTest", "403 -> automatic receipt ms=" + (System.nanoTime() - start) / 1000000)
            repo.finish(run)
            withTimeout(15000) { dao.watch(run.id).first { it?.finished == true } }
            api.get<JsonObject>("verify")
        }
    }

    @Test
    fun otherOrderRequiresChoiceBeforeCapture() = fixture(false) { app, db, repo, _, _ ->
        val run = ContainerRun(userId = 3, namespaceId = 1, sessionId = 4, containerId = 5, device = "test", warehouse = "WH", location = "A-09-01")
        val dao = db.containerInbound()
        dao.create(run)
        val other = (1L..3L).map { ContainerBox(it, label = "BOX0000000" + it, sku = "SKU", eligible = true, unplanned = true) }
        val info = InboundContainers(0, "WH", "CO-4", items = listOf(InboundContainer(5, "TEST", 1)))
        fun cache(k: String, value: String) = OfflineCacheEntity(userId = 3, namespaceId = 1, cacheKey = k, payload = value, updatedAt = System.currentTimeMillis())
        db.receivingDao().upsertSessions(
            listOf(4L, 6L, 7L).map {
                val item = ReceivingSession(id = it, code = "RS-" + it, warehouseCode = "WH", inboundStatus = "pending", inboundAppHidden = it == 6L, consolidationOrder = BoxLabelDocumentRef(it, "CO-" + it))
                ReceivingSessionEntity(userId = 3, namespaceId = 1, remoteId = it, code = item.code, payload = Json.encodeToString(item), updatedAt = 1)
            },
        )
        db.offlineCacheDao().upsertAll(
            listOf(
                cache("container-list:4", Json.encodeToString(info)),
                cache("container-box:4:5:0:", "1"),
                cache("container-box:4:5:0:0", Json.encodeToString(other)),

            ),
        )
        val unverified = runCatching { repo.capture(run, ContainerCatalog(other), other[0].label) }.exceptionOrNull()
        assertTrue(unverified is OtherOrderScan && unverified.order == null)
        assertTrue(dao.snapshot(run.id).isEmpty())
        db.offlineCacheDao().upsert(cache("cross-order:4", """{"warehouse_code":"WH","warehouse_id":1,"source_session_id":4,"source_order_id":4}"""))
        db.crossOrderCatalogDao().insert(
            other.map {
                val order = if (it.plan == 3L) 7 else 6
                CrossOrderCatalogBox(3, 1, 1, it.plan, it.label, "", "", """{"target_session_id":$order,"target_order_id":$order}""")
            },
        )
        val feedback = ReceivingScanFeedback(app)
        val vm = ContainerWorkViewModel(repo, feedback, ScannerManager(app, TestUserDataRepository(), feedback))
        val switched = AtomicLong()
        try {
            compose.setContent {
                FscmTheme {
                    InboundSessionScreen(4, vm, onSwitchOrder = { switched.set(it) }) {}
                }
            }
            compose.waitUntil(15000) { vm.state.value.active && vm.state.value.catalog != null }
            fun prompt() {
                compose.waitUntil(5000) { vm.state.value.orderChoice != null }
                compose.onNodeWithText(app.getString(R.string.cw_other_order_title)).assertIsDisplayed()
            }
            vm.scan(other[0].label)
            prompt()
            assertEquals("CO-6", vm.state.value.orderChoice?.order?.code)
            vm.scan(other[1].label)
            compose.onNodeWithText(app.getString(R.string.cw_switch_order)).performClick()
            compose.waitUntil(5000) { switched.get() == 6L }
            assertTrue(dao.snapshot(run.id).isEmpty())
            vm.scan(other[0].label)
            prompt()
            compose.onNodeWithText(app.getString(R.string.cw_keep_order)).performClick()
            compose.waitUntil(5000) { vm.state.value.acceptedOrders == setOf(6L) }
            vm.scan(other[1].label)
            compose.waitUntil(5000) { vm.state.value.events.size == 2 }
            assertTrue(dao.snapshot(run.id).all { it.unplanned && it.keepCrossOrder && !it.mayFindOwner() })
            vm.scan(other[2].label)
            prompt()
            assertEquals(7L, vm.state.value.orderChoice?.order?.sessionId)
            assertEquals(2, dao.snapshot(run.id).size)
        } finally {
            vm.viewModelScope.cancel()
        }
    }
}
