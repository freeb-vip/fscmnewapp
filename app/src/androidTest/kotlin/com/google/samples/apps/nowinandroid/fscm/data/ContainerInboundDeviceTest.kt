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
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import android.view.KeyEvent
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.testing.WorkManagerTestInitHelper
import com.google.samples.apps.nowinandroid.R
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmTheme
import com.google.samples.apps.nowinandroid.core.testing.repository.TestUserDataRepository
import com.google.samples.apps.nowinandroid.fscm.device.ReceivingScanFeedback
import com.google.samples.apps.nowinandroid.fscm.device.ScannerInputMode
import com.google.samples.apps.nowinandroid.fscm.device.ScannerManager
import com.google.samples.apps.nowinandroid.fscm.ui.ContainerProgressPanel
import com.google.samples.apps.nowinandroid.fscm.ui.ContainerTab
import com.google.samples.apps.nowinandroid.fscm.ui.ContainerWorkViewModel
import com.google.samples.apps.nowinandroid.fscm.ui.InboundSessionScreen
import com.google.samples.apps.nowinandroid.fscm.ui.containerProgress
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy
import java.util.Locale
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ContainerInboundDeviceTest {
    // Room and the scanner publish on IO. Drive recomposition on the test clock
    // instead of resuming a UI frame inline on the publishing thread.
    @OptIn(ExperimentalTestApi::class)
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>(effectContext = StandardTestDispatcher())

    @Test
    fun largeTypeUsesTwoRowsAndRetainsPlannedShortage() {
        val manifest = ContainerCatalog(
            (1L..1003L).map {
                ContainerBox(it, planned = it <= 1000, receivedHere = it <= 995 || it > 1000, unplanned = it > 1000)
            },
        )
        val progress = containerProgress(manifest, emptyList())
        val context = ApplicationProvider.getApplicationContext<Context>()
        val resources = context.createConfigurationContext(
            Configuration(context.resources.configuration).apply { setLocale(Locale.ENGLISH) },
        ).resources
        var opened = false
        compose.setContent {
            CompositionLocalProvider(LocalResources provides resources, LocalDensity provides Density(LocalDensity.current.density, 1.6f)) {
                FscmTheme { ContainerProgressPanel(1000, progress, onMissing = { opened = true }, onExceptions = {}) }
            }
        }
        fun cell(key: String, count: Int) = compose.onNode(hasTestTag("cw_stat_$key") and hasText(count.toString())).assertIsDisplayed()
        val top = cell("planned", 1000).fetchSemanticsNode().boundsInRoot
        val missing = cell("missing", 5)
        val second = missing.fetchSemanticsNode().boundsInRoot
        assertTrue(second.top >= top.bottom)
        assertEquals(top.left, second.left)
        cell("collected", 998)
        cell("extra", 3)
        missing.performClick()
        compose.runOnIdle { assertTrue(opened) }
    }

    @Test
    fun localBurstDuplicateAndEvidenceSurviveReopen() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>()
        compose.activityRule.scenario.onActivity {
            it.window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            it.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        }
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
        sessions.applyAuth(AuthPayload(user = UserProfile(id = 2, name = "Test"), currentNamespace = NamespaceProfile(id = 3)))
        val transport = Proxy.newProxyInstance(
            FscmRetrofitApi::class.java.classLoader,
            arrayOf(FscmRetrofitApi::class.java),
        ) { _, method, _ -> error("Unexpected network call: " + method.name) } as FscmRetrofitApi
        val api = FscmApiClient(CenterRouting(context, Json), transport, sessions, Json, identity, clock)
        // Keep network-constrained uploads queued, including the explicit sync action.
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        val scheduler = ContainerSyncScheduler(context)
        val key = UUID.randomUUID().toString().encodeToByteArray()
        loadFscmSqlCipher()
        val run = ContainerRun(userId = 2, namespaceId = 3, sessionId = 4, containerId = 5, device = "test", warehouse = "WH")
        val catalog = ContainerCatalog(
            (1L..110L).map {
                val (sku, name) = when (it) {
                    in 105L..107L -> "TX108-Black" to "黑色收纳盒"
                    in 108L..110L -> "TX203-White" to "白色收纳盒"
                    else -> "TX204-Pink" to "粉色收纳盒"
                }
                ContainerBox(
                    it, label = "BOX" + it.toString().padStart(8, '0'), sku = sku, name = name, supplier = "M431",
                    planned = it != 100L, eligible = true, inContainer = it != 100L, exceptionEligible = it != 107L, quantity = 200,
                )
            },
        )
        suspend fun reopen(block: suspend (FscmDatabase, ContainerInboundRepository) -> Unit) {
            val db = Room.databaseBuilder(app, FscmDatabase::class.java, name)
                .openHelperFactory(SupportOpenHelperFactory(key.copyOf())).build()
            try {
                val repository = ContainerInboundRepository(
                    context, db, api, sessions, identity, scheduler,
                    CrossOrderReceivingRepository(api, db, sessions, LocalInboundSyncScheduler(context), identity),
                    WarehouseLocationRepository(api, sessions, db.warehouseLocationDao()),
                    LocalSkuCatalogRepository(api, sessions, db),
                    BoxLabelMappingRepository(api, sessions, db.boxLabelMappingDao(), db), Json,
                )
                block(db, repository)
            } finally {
                db.close()
            }
        }
        suspend fun photo(repo: ContainerInboundRepository, db: FscmDatabase, role: String, color: Int) {
            val file = repo.cameraFile(run)
            val image = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888)
            image.eraseColor(color)
            file.outputStream().use { check(image.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
            image.recycle()
            repo.attach(requireNotNull(db.containerInbound().run(run.id)), role, file)
        }
        try {
            reopen { db, repo ->
                db.warehouseLocationDao().upsertAll(
                    listOf("A-03-02", "A-05-03", "A-06-01").mapIndexed { i, code ->
                        LocalWarehouseLocationEntity(2, 3, i + 1L, 1, "WH", "WH", 1, "A", "A", code, code, "storage", true, "", 1)
                    },
                )
                val dao = db.containerInbound()
                dao.create(run)
                repo.capture(run, catalog, "A-03-02")
                suspend fun blocked(code: String, expected: InboundClientError) {
                    val failure = runCatching { repo.capture(run, catalog, code) }.exceptionOrNull()
                    assertEquals(expected, (failure as? InboundClientException)?.reason, code)
                    assertTrue(dao.pending(run.id).isEmpty())
                    assertEquals(0L, dao.run(run.id)?.lastSeq)
                }
                db.localSkuCatalogDao().insert(
                    listOf(LocalSkuCatalogEntity(2, 3, "TB48-12-grid", 88, "Item", "", 55, "TB48", "Product", aliasesJson = """["123456789012"]""")),
                )
                blocked("TX204-Pink", InboundClientError.ProductInsteadOfBox)
                blocked("tb48-12-GRID", InboundClientError.ProductInsteadOfBox)
                blocked("123456789012", InboundClientError.ProductInsteadOfBox)
                blocked("https://example.org/item", InboundClientError.InvalidBoxLabel)
                blocked("AA12345678BB,SKU=0", InboundClientError.InvalidBoxLabel)
                assertEquals("A-03-02", dao.run(run.id)?.location)
                val disabled = LocalWarehouseLocationEntity(2, 3, 10, 1, "WH", "WH", 1, "A", "A", "CLOSED", "", "storage", false, "", 1)
                val foreign = disabled.copy(locationId = 11, warehouseId = 2, warehouseCode = "OTHER", code = "REMOTE", isActive = true)
                db.warehouseLocationDao().upsertAll(listOf(disabled, foreign))
                for (code in listOf(disabled.code, foreign.code, "FSCM-VIRTUAL-INBOUND")) {
                    blocked(code, InboundClientError.RescanLocation)
                    assertEquals("", dao.run(run.id)?.location)
                    blocked(catalog.boxes.first().label, InboundClientError.RescanLocation)
                    repo.capture(run, catalog, "A-03-02")
                }
                blocked("f1-a2-l01-0\r\n", InboundClientError.RescanLocation)
                assertEquals("", dao.run(run.id)?.location)
            }
            reopen { db, repo ->
                val dao = db.containerInbound()
                val stale = run.copy(location = "A-03-02")
                assertTrue(runCatching { repo.capture(stale, catalog, catalog.boxes.first().label) }.isFailure)
                assertTrue(runCatching { repo.capture(stale, catalog, "ABCDEF123456") }.isFailure)
                assertTrue(dao.snapshot(run.id).isEmpty())
                assertEquals("", dao.run(run.id)?.location)
                repo.capture(run, catalog, "A-03-02")
                val separate = run.copy(id = UUID.randomUUID().toString(), containerId = 6, location = "A-05-03")
                dao.create(separate)
                val review = requireNotNull(repo.capture(separate, catalog, "ABCDEF123456"))
                assertEquals("review", review.status)
                assertEquals("ABCDEF123456", review.raw)
                assertEquals("A-05-03", review.location)
                val repeated = requireNotNull(repo.capture(separate, catalog, "ABCDEF123456\n"))
                assertTrue(repeated.id != review.id)
                assertEquals(review.location, repeated.location)
                assertEquals("review", repeated.status)
                assertEquals(listOf(review, repeated), dao.pending(separate.id))
                assertEquals(2L, dao.run(separate.id)?.lastSeq)
                repo.capture(separate, catalog, "A-06-01")
                assertEquals(3L, repo.capture(separate, catalog, "ABCDEF123456")?.seq)
                assertEquals("review", repo.capture(separate, catalog, "760255549871")?.status)
                assertTrue(runCatching { repo.moveTarget(separate, "BAD-BIN") }.isFailure)
                assertEquals("", dao.run(separate.id)?.location)
                assertTrue(runCatching { repo.capture(separate, catalog, catalog.boxes.first().label) }.isFailure)
                assertEquals(listOf(1L, 2L, 3L, 4L), dao.pending(separate.id).map { it.seq })
                dao.ack(review.id, "received", 800, "", "", "", false, "")
                dao.ack(repeated.id, "duplicate", 800, review.location, "", "", false, "")
                val second = repo.reportSecond(separate, requireNotNull(dao.event(repeated.id)))
                assertEquals("review", second.status)
                assertEquals(repeated.location, second.location)
                assertEquals(repeated.id, second.source)
                assertTrue(runCatching { repo.reportSecond(separate, requireNotNull(dao.event(repeated.id))) }.isFailure)
                assertTrue(dao.readyRepeats(separate.id).isEmpty())
                // Exercise a live workbench reader and an upload queue while writing.
                val pressure = InstrumentationRegistry.getArguments().getString("pressure") == "1"
                val readers = if (pressure) {
                    launch(Dispatchers.IO) {
                        launch { dao.events(run.id).collect { containerProgress(catalog, it) } }
                        dao.watch(run.id).collect { dao.pending(run.id) }
                    }
                } else {
                    null
                }
                // Refresh another cabinet on the same encrypted database during the burst.
                val upgrade = InstrumentationRegistry.getArguments().getString("upgrade") == "1"
                val background = if (pressure && upgrade) {
                    val refresh = prepareLegacyUpgrade(db.offlineCacheDao())
                    // Deliberately stress the writer without the workbench idle gate.
                    async(Dispatchers.IO) { refresh() }
                } else if (pressure) {
                    async(Dispatchers.IO) {
                        val target = CatalogTarget(ContainerScope(2, 3, 44), "WH", 55, 0)
                        val store = WarehouseCatalogStore(db.offlineCacheDao(), Json)
                        val rows = (1L..4425L).map { ContainerBox(it, label = "TEST-$it", planned = true) }
                        val refreshed = store.refresh(target, { true }) { params ->
                            val start = params.getValue("after_id").toInt()
                            val end = minOf(start + 500, rows.size)
                            CatalogPage(rows.subList(start, end), if (end == rows.size) 0L else end.toLong())
                        }
                        assertEquals(rows.size, refreshed.boxes.size)
                    }
                } else {
                    null
                }
                val times = catalog.boxes.take(100).map { box ->
                    val start = System.nanoTime()
                    val event = requireNotNull(repo.capture(run, catalog, box.label))
                    assertEquals("local", event.status)
                    (System.nanoTime() - start) / 1000000.0
                }.sorted()
                background?.await()
                readers?.cancelAndJoin()
                assertEquals((1L..100L).toList(), dao.pending(run.id).map { it.seq })
                Log.i("InboundDeviceTest", "100 captures pressure=$pressure, p50=" + times[49] + " p95=" + times[94] + " max=" + times.last())
                val info = InboundContainers(0, "WH", "CO-TEST", items = listOf(InboundContainer(5, "TEST-1", 109)))
                fun cache(k: String, data: String) = OfflineCacheEntity(userId = 2, namespaceId = 3, cacheKey = k, payload = data, updatedAt = 1)
                db.offlineCacheDao().upsertAll(
                    listOf(
                        cache("container-list:4", Json.encodeToString(info)),
                        cache("container-box:4:5:0:", "1"),
                        cache("container-box:4:5:0:0", Json.encodeToString(catalog.boxes)),
                    ),
                )
                val feedback = ReceivingScanFeedback(app)
                val manager = ScannerManager(app, TestUserDataRepository(), feedback)
                val vm = ContainerWorkViewModel(repo, feedback, manager)
                try {
                    vm.load(4)
                    compose.waitUntil(15000) { vm.state.value.progress.collected.size == 100 }
                    val visiting = mutableStateOf(true)
                    val labels = mutableStateOf(app.resources)
                    compose.setContent {
                        CompositionLocalProvider(LocalResources provides labels.value) {
                            FscmTheme {
                                if (visiting.value) InboundSessionScreen(4, vm) { visiting.value = false }
                            }
                        }
                    }
                    fun progress(collected: Int, missing: Int) {
                        for ((tag, expected) in listOf("planned" to 109, "collected" to collected, "missing" to missing, "extra" to 1)) {
                            compose.onNode(hasTestTag("cw_stat_$tag") and hasText(expected.toString())).assertIsDisplayed()
                        }
                    }
                    fun scan(text: String, suffix: Int) {
                        compose.waitUntil(5000) { compose.activity.currentFocus is EditText }
                        compose.runOnIdle {
                            val field = compose.activity.currentFocus as EditText
                            assertTrue(!field.showSoftInputOnFocus)
                            requireNotNull(field.onCreateInputConnection(EditorInfo())).commitText(text, 1)
                            if (suffix != KeyEvent.KEYCODE_UNKNOWN) {
                                field.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, suffix))
                                field.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, suffix))
                            }
                        }
                    }
                    fun tap(label: Int) {
                        val title = app.getString(label)
                        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(title))
                        compose.onAllNodesWithText(title)[0].performClick()
                    }
                    fun snapshot(name: String) {
                        if (InstrumentationRegistry.getArguments().getString("screens") != "1") return
                        compose.waitForIdle()
                        // Compose idleness does not include the system IME animation or thumbnail decoding.
                        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
                        automation.waitForIdle(if (name == "locate") 1200L else 350L, 5000)
                        val image = automation.takeScreenshot()
                        File(app.cacheDir, "pda-$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
                        image.recycle()
                    }
                    compose.onNodeWithText(app.getString(R.string.cw_recent)).assertDoesNotExist()
                    progress(100, 10)
                    assertTrue(dao.unsent(run.id).isEmpty())
                    compose.onNodeWithContentDescription(app.getString(R.string.cw_finish)).performClick()
                    compose.waitUntil(10000) { !visiting.value }
                    compose.onNodeWithContentDescription(app.getString(R.string.cw_finish)).assertDoesNotExist()
                    assertEquals(100, dao.unsent(run.id).size)
                    compose.runOnIdle { visiting.value = true }
                    compose.waitUntil(10000) { vm.state.value.active && vm.state.value.catalog != null }
                    progress(100, 10)
                    assertTrue(requireNotNull(dao.run(run.id)).needsSync())
                    compose.onNodeWithText(app.getString(R.string.cw_details)).performClick()
                    compose.onNodeWithText(app.getString(R.string.cw_recent), substring = true).assertIsDisplayed()
                    snapshot("details")
                    compose.onNodeWithText(app.getString(R.string.cw_back_scan)).performClick()
                    compose.onNodeWithText(app.getString(R.string.cw_stat_missing)).performClick()
                    compose.onNodeWithText(app.getString(R.string.cw_missing_title, 10)).assertIsDisplayed()
                    compose.onNodeWithText(catalog.boxes[100].label).assertDoesNotExist()
                    compose.onNodeWithText("TX108-Black").performClick()
                    assertEquals(false, vm.state.value.catalog?.plans?.get(107L)?.exceptionEligible)
                    val disabledReason = app.getString(R.string.cw_not_exception)
                    snapshot("unavailable")
                    compose.onNodeWithText(disabledReason).assertIsDisplayed()
                    compose.onNodeWithText("TX204-Pink").performClick()
                    compose.onNodeWithText(catalog.boxes[104].label).assertDoesNotExist()
                    compose.onNodeWithText(catalog.boxes[100].label).assertIsDisplayed()
                    compose.onNodeWithText("TX204-Pink").performClick()
                    compose.onNodeWithText(app.getString(R.string.cw_search_hint)).performClick()
                    compose.onNode(hasSetTextAction()).assertIsFocused().performTextInput(catalog.boxes[101].label)
                    compose.onNodeWithText("TX108-Black").assertDoesNotExist()
                    compose.onNodeWithText(app.getString(R.string.cw_group_count, 1)).assertIsDisplayed()
                    compose.runOnIdle {
                        manager.applyInputMode(ScannerInputMode.IntentBroadcast)
                        manager.onScannerBroadcast(Intent(ScannerManager.FSCM_SCAN_ACTION).putExtra("barcode", catalog.boxes[109].label))
                    }
                    compose.onNodeWithText("TX203-White").assertIsDisplayed()
                    compose.onNodeWithText("TX204-Pink").assertDoesNotExist()
                    compose.runOnIdle { manager.applyInputMode(ScannerInputMode.Keyboard) }
                    compose.onNodeWithText(app.getString(R.string.cw_end_search)).performClick()
                    assertEquals(100L, vm.state.value.run?.lastSeq)
                    assertEquals(ContainerTab.Missing, vm.state.value.tab)
                    scan("TX204-Pink", KeyEvent.KEYCODE_ENTER)
                    compose.waitUntil(10000) { vm.state.value.error != null }
                    compose.onNodeWithText(app.getString(R.string.cw_product_instead_of_box)).assertIsDisplayed()
                    assertEquals(100L, dao.run(run.id)?.lastSeq)
                    assertEquals("A-03-02", dao.run(run.id)?.location)
                    scan(catalog.boxes[101].label, KeyEvent.KEYCODE_UNKNOWN)
                    compose.waitUntil(10000) {
                        vm.state.value.tab == ContainerTab.Scan && vm.state.value.latest?.plan == 102L && vm.state.value.progress.collected.size == 101
                    }
                    progress(101, 9)
                    val wrong = requireNotNull(vm.state.value.latest)
                    compose.onNodeWithText(app.getString(R.string.common_delete)).performClick()
                    compose.onNode(hasAnyAncestor(isDialog()) and hasText(app.getString(R.string.common_cancel))).performClick()
                    assertTrue(dao.event(wrong.id) != null)
                    compose.onNodeWithText(app.getString(R.string.common_delete)).performClick()
                    compose.onNode(hasAnyAncestor(isDialog()) and hasText(app.getString(R.string.common_delete))).performClick()
                    compose.waitUntil(10000) { vm.state.value.progress.collected.size == 100 && vm.state.value.latest == null }
                    assertTrue(dao.event(wrong.id) == null)
                    assertEquals(100L, dao.run(run.id)?.lastSeq)
                    progress(100, 10)
                    compose.onNodeWithText(app.getString(R.string.cw_location_done)).performClick()
                    compose.waitUntil(10000) { vm.state.value.run?.location == "" && vm.state.value.nextLocation }
                    compose.onNodeWithText(app.getString(R.string.cw_bin_done)).assertIsDisplayed()
                    scan(catalog.boxes[101].label, KeyEvent.KEYCODE_ENTER)
                    compose.waitUntil(10000) { vm.state.value.error != null }
                    assertEquals(100L, dao.run(run.id)?.lastSeq)
                    scan("A-05-03", KeyEvent.KEYCODE_ENTER)
                    scan(catalog.boxes[101].label, KeyEvent.KEYCODE_ENTER)
                    compose.waitUntil(10000) { vm.state.value.latest?.location == "A-05-03" }
                    assertTrue(dao.snapshot(run.id).drop(1).all { it.location == "A-03-02" })
                    compose.onNodeWithText(app.getString(R.string.common_delete)).performClick()
                    compose.onNode(hasAnyAncestor(isDialog()) and hasText(app.getString(R.string.common_delete))).performClick()
                    compose.waitUntil(10000) { vm.state.value.progress.collected.size == 100 }
                    scan("A-03-02", KeyEvent.KEYCODE_ENTER)
                    scan(catalog.boxes[101].label, KeyEvent.KEYCODE_ENTER)
                    compose.waitUntil(10000) { vm.state.value.latest?.plan == 102L && vm.state.value.progress.collected.size == 101 }
                    val pieces = app.getString(R.string.cw_pieces, 200)
                    compose.onNodeWithText("A-03-02").assertIsDisplayed()
                    compose.onNodeWithText("TX204-Pink").assertIsDisplayed()
                    compose.onNodeWithText(pieces).assertIsDisplayed()
                    compose.onNodeWithText(app.getString(R.string.cw_upload)).assertDoesNotExist()
                    snapshot("normal")
                    for (tag in listOf("zh-Hans", "en", "th", "my")) {
                        val config = Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) }
                        val localized = app.createConfigurationContext(config).resources
                        compose.runOnIdle { labels.value = localized }
                        progress(101, 9)
                        compose.onNodeWithText(localized.getString(R.string.cw_pieces, 200)).assertIsDisplayed()
                        snapshot("stats-$tag")
                        compose.onNodeWithText(localized.getString(R.string.cw_stat_missing)).performClick()
                        compose.onNodeWithText(localized.getString(R.string.cw_missing_title, 9)).assertIsDisplayed()
                        compose.onNodeWithText("TX108-Black").assertIsDisplayed()
                        if (tag == "zh-Hans") snapshot("groups")
                        compose.onNodeWithText("TX204-Pink").performClick()
                        compose.onNodeWithText(catalog.boxes[100].label).assertIsDisplayed()
                        compose.onAllNodesWithText(localized.getString(R.string.cw_exception))[0].assertIsDisplayed()
                        if (tag == "zh-Hans") {
                            compose.mainClock.advanceTimeBy(500)
                            snapshot("expanded")
                        }
                        compose.onNodeWithText(localized.getString(R.string.cw_back_scan)).performClick()
                    }
                    compose.runOnIdle { labels.value = app.resources }
                    progress(101, 9)
                    fun here(count: Int) = app.getString(R.string.cw_here, count)
                    fun change(count: Int) = app.getString(R.string.cw_move_confirm, count)
                    compose.onNodeWithText(here(101)).performClick()
                    compose.waitUntil(10000) { vm.state.value.tab == ContainerTab.Location }
                    compose.onNodeWithText(catalog.boxes[101].label).assertIsDisplayed()
                    tap(R.string.inbound_change_location)
                    compose.onNodeWithText(change(0)).assertIsNotEnabled()
                    compose.onNodeWithText(app.getString(R.string.cw_move_batch, 1)).performClick()
                    compose.onNodeWithText(change(1)).assertIsNotEnabled()
                    compose.onNodeWithText(app.getString(R.string.cw_move_batch, 1)).performClick()
                    compose.onNodeWithText(change(0)).assertIsNotEnabled()
                    compose.onNodeWithText(catalog.boxes[101].label).performClick()
                    compose.onNodeWithText(catalog.boxes[99].label).performClick()
                    compose.onNodeWithText(change(2)).assertIsNotEnabled()
                    scan("A-03-02", KeyEvent.KEYCODE_ENTER)
                    compose.waitUntil(10000) { vm.state.value.error != null }
                    compose.onNodeWithText(change(2)).assertIsNotEnabled()
                    scan("A-05-03", KeyEvent.KEYCODE_ENTER)
                    compose.waitUntil(10000) { vm.state.value.moveTarget == "A-05-03" }
                    snapshot("move")
                    compose.onNodeWithText(change(2)).performClick()
                    compose.waitUntil(10000) { vm.state.value.tab == ContainerTab.Scan && vm.state.value.progress.locationCounts["A-05-03"] == 2 }
                    assertEquals(99, vm.state.value.progress.locationCounts["A-03-02"])
                    assertEquals(101, vm.state.value.progress.collected.size)
                    compose.onNodeWithText(here(2)).performClick()
                    compose.onNodeWithText(catalog.boxes[99].label).assertIsDisplayed()
                    snapshot("detail")
                    tap(R.string.inbound_change_location)
                    compose.onNodeWithText(change(0)).assertIsNotEnabled()
                    compose.onNodeWithText(catalog.boxes[99].label).performClick()
                    compose.onNodeWithText(catalog.boxes[101].label).performClick()
                    compose.onNodeWithText(change(2)).assertIsNotEnabled()
                    scan("A-03-02", KeyEvent.KEYCODE_ENTER)
                    compose.waitUntil(10000) { vm.state.value.moveTarget == "A-03-02" }
                    compose.onNodeWithText(change(2)).performClick()
                    compose.waitUntil(10000) { vm.state.value.tab == ContainerTab.Scan && vm.state.value.progress.locationCounts["A-03-02"] == 101 }
                    assertEquals(101, vm.state.value.progress.collected.size)
                    val beforeInvalid = dao.run(run.id)?.lastSeq
                    scan("K2-04-3", KeyEvent.KEYCODE_ENTER)
                    vm.scan(catalog.boxes[100].label)
                    compose.waitUntil(10000) { vm.state.value.run?.location == "" && vm.state.value.error != null }
                    compose.onNodeWithText(app.getString(R.string.cw_rescan_location)).assertIsDisplayed()
                    scan("A-05-03", KeyEvent.KEYCODE_TAB)
                    compose.waitUntil(10000) { vm.state.value.run?.location == "A-05-03" && vm.state.value.latest == null && vm.state.value.error == null }
                    assertEquals(beforeInvalid, dao.run(run.id)?.lastSeq)
                    compose.onNodeWithText("A-05-03").assertIsDisplayed()
                    compose.onNodeWithText(pieces).assertDoesNotExist()
                    snapshot("location")
                    scan(catalog.boxes.first().label, KeyEvent.KEYCODE_ENTER)
                    compose.waitUntil(10000) { vm.state.value.latest?.status == "duplicate" }
                    val repeat = requireNotNull(vm.state.value.latest)
                    assertEquals("A-03-02", repeat.firstLocation)
                    compose.onNodeWithText(app.getString(R.string.cw_original, "A-03-02")).assertIsDisplayed()
                    compose.onNodeWithText("A-05-03").assertIsDisplayed()
                    snapshot("duplicate")
                    progress(101, 9)
                    compose.onNodeWithText(app.getString(R.string.cw_stat_missing)).performClick()
                    compose.waitUntil(10000) { vm.state.value.tab == ContainerTab.Missing }
                    compose.onNodeWithText(catalog.boxes[100].label).assertIsDisplayed()
                    tap(R.string.cw_exception)
                    fun awaitStep(step: ExceptionStep) {
                        compose.waitUntil(10000) { vm.state.value.editing && vm.state.value.run?.draft?.step == step }
                        if (step != ExceptionStep.Confirm) compose.onNodeWithText(app.getString(R.string.cw_confirm)).assertDoesNotExist()
                        val scanBin = compose.onNodeWithText(app.getString(R.string.cw_scan_bin))
                        if (step != ExceptionStep.Location) {
                            compose.onNode(hasSetTextAction()).assertDoesNotExist()
                            scanBin.assertDoesNotExist()
                        } else {
                            scanBin.assertIsEnabled()
                        }
                    }
                    awaitStep(ExceptionStep.Reason)
                    compose.onNodeWithText(app.getString(R.string.cw_first)).assertDoesNotExist()
                    compose.onNodeWithText(app.getString(R.string.cw_current)).assertDoesNotExist()
                    snapshot("reason")
                    compose.onNodeWithText(app.getString(R.string.cw_discard)).assertIsDisplayed().performClick()
                    compose.onNode(hasText(app.getString(R.string.cw_discard)) and hasAnyAncestor(isDialog())).performClick()
                    compose.waitUntil(5000) { !vm.state.value.editing && vm.state.value.run?.draft == null }
                    // Discard returns to the list that opened the draft.
                    assertEquals(ContainerTab.Missing, vm.state.value.tab)
                    assertTrue(vm.returnToScan())
                    assertEquals(ContainerTab.Scan, vm.state.value.tab)
                    progress(101, 9)
                    compose.onNodeWithText(app.getString(R.string.cw_stat_missing)).performClick()
                    tap(R.string.cw_exception)
                    awaitStep(ExceptionStep.Reason)
                    tap(R.string.cw_dup)
                    awaitStep(ExceptionStep.First)
                    val unlocated = ContainerDraft(101, "duplicate", repeat.raw, repeat.id)
                    assertEquals(unlocated, vm.state.value.run?.draft)
                    compose.onNodeWithText("A-03-02", substring = true).assertIsDisplayed()
                    compose.onNodeWithText(app.getString(R.string.cw_first)).assertIsEnabled()
                    compose.onNodeWithText(app.getString(R.string.cw_current)).assertDoesNotExist()
                    snapshot("first")
                    assertTrue(vm.returnToScan())
                    assertEquals(ContainerTab.Scan, vm.state.value.tab)
                    assertEquals(unlocated, vm.state.value.run?.draft)
                    tap(R.string.cw_resume)
                    awaitStep(ExceptionStep.First)
                    vm.scan("A-06-01")
                    assertTrue(runCatching { repo.capture(run, catalog, "A-06-01", editing = true) }.isFailure)
                    photo(repo, db, "first", Color.BLUE)
                    awaitStep(ExceptionStep.Current)
                    compose.onNodeWithText(app.getString(R.string.cw_first)).assertDoesNotExist()
                    compose.onNodeWithText(app.getString(R.string.cw_current)).assertIsEnabled()
                    snapshot("second")
                    photo(repo, db, "current", Color.RED)
                    awaitStep(ExceptionStep.Location)
                    snapshot("locate")
                    scan("BAD-BIN", KeyEvent.KEYCODE_ENTER)
                    compose.waitUntil(5000) { vm.state.value.error != null && vm.state.value.run?.location == "" }
                    awaitStep(ExceptionStep.Location)
                    scan("A-06-01", KeyEvent.KEYCODE_TAB)
                    awaitStep(ExceptionStep.Confirm)
                    compose.onNodeWithText(app.getString(R.string.cw_target_location, "A-06-01")).assertIsDisplayed()
                    assertEquals("", vm.state.value.run?.location)
                    compose.onNodeWithText(app.getString(R.string.cw_confirm)).assertIsEnabled()
                    snapshot("confirm")
                    compose.onNodeWithText(app.getString(R.string.common_more)).performClick()
                    compose.onNodeWithText(app.getString(R.string.inbound_change_location)).performClick()
                    awaitStep(ExceptionStep.Location)
                    assertEquals(2, vm.state.value.run?.draft?.photos?.size)
                    for ((reason, screen) in listOf(R.string.cw_damaged to "damage", R.string.cw_unknown to "unknown")) {
                        vm.draft(null)
                        compose.waitUntil(5000) { !vm.state.value.editing && vm.state.value.run?.draft == null }
                        vm.draft(ContainerDraft(103, "", repeat.raw, repeat.id))
                        awaitStep(ExceptionStep.Reason)
                        tap(reason)
                        awaitStep(ExceptionStep.Current)
                        assertEquals("", vm.state.value.run?.draft?.source)
                        compose.onNodeWithText(app.getString(R.string.cw_first)).assertDoesNotExist()
                        snapshot(screen)
                        photo(repo, db, "current", Color.BLUE)
                        awaitStep(ExceptionStep.Location)
                        if (reason == R.string.cw_damaged) {
                            scan("A-06-01", KeyEvent.KEYCODE_ENTER)
                        } else {
                            compose.waitUntil(5000) { compose.activity.currentFocus is EditText }
                            val start = System.nanoTime()
                            compose.runOnIdle {
                                val field = compose.activity.currentFocus as EditText
                                assertTrue(!field.showSoftInputOnFocus)
                                val connection = requireNotNull(field.onCreateInputConnection(EditorInfo()))
                                connection.commitText("A-06-01", 1)
                            }
                            compose.waitUntil(5000) { vm.state.value.run?.draft?.complete == true }
                            Log.i("InboundDeviceTest", "IME commit to saved location ms=" + (System.nanoTime() - start) / 1000000.0)
                        }
                        awaitStep(ExceptionStep.Confirm)
                        assertEquals(1, vm.state.value.run?.draft?.photos?.size)
                    }
                    // Check the first success emission, not an eventual database refresh.
                    val firstSuccess = async(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                        val saved = vm.state.first { !it.editing && it.latest?.plan == 103L }
                        System.nanoTime() to saved
                    }
                    val confirmButton = compose.onNodeWithText(app.getString(R.string.cw_confirm)).assertIsEnabled()
                    val started = System.nanoTime()
                    confirmButton.performClick()
                    val (published, success) = withTimeout(10000) { firstSuccess.await() }
                    assertEquals(102, success.progress.collected.size)
                    assertEquals(1, success.progress.exceptions.size)
                    assertEquals("A-06-01", success.progress.exceptions.single().location)
                    assertEquals("A-06-01", success.run?.location)
                    assertEquals(1, success.progress.locationCounts["A-06-01"])
                    assertEquals(101, success.progress.locationCounts["A-03-02"])
                    Log.i("InboundDeviceTest", "Confirm click to first success with counts 102/1/1 ms=" + (published - started) / 1000000.0)
                    compose.onNodeWithText(app.getString(R.string.cw_exception_success)).assertIsDisplayed()
                    progress(102, 8)
                    compose.onNodeWithText(app.getString(R.string.cw_exception_count, 1)).assertIsDisplayed()
                    compose.onNodeWithText(here(1)).assertIsDisplayed()
                    snapshot("success")

                    // The i6310 has no suffix. Also exercise scanners that flush immediately with Enter.
                    val noSuffix = InstrumentationRegistry.getArguments().getString("noSuffix") == "1"
                    val instrument = InstrumentationRegistry.getInstrumentation()
                    compose.waitUntil(5000) { compose.activity.currentFocus is EditText }
                    val scanner = compose.runOnIdle { compose.activity.currentFocus as EditText }
                    val burst = System.nanoTime()
                    fun elapsedMs() = (System.nanoTime() - burst) / 1000000
                    val watcher = compose.runOnIdle {
                        scanner.doAfterTextChanged { if (it.isNullOrEmpty()) Log.i("InboundDeviceTest", "Scanner submitted atMs=" + elapsedMs()) }
                    }
                    val timing = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                        var last = requireNotNull(success.latest).seq
                        vm.state.collect { state ->
                            val seq = state.latest?.seq ?: return@collect
                            if (seq > last) {
                                last = seq
                                Log.i("InboundDeviceTest", "Committed scan seq=$seq atMs=" + elapsedMs())
                            }
                        }
                    }
                    for (plan in listOf(104L, 105L, 106L, 104L)) {
                        instrument.runOnMainSync {
                            assertTrue(scanner.hasFocus() && !scanner.showSoftInputOnFocus)
                            val connection = requireNotNull(scanner.onCreateInputConnection(EditorInfo()))
                            Log.i("InboundDeviceTest", "Scanner input atMs=" + elapsedMs())
                            connection.commitText(catalog.plans.getValue(plan).label, 1)
                            if (!noSuffix) {
                                scanner.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
                                scanner.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
                            }
                        }
                        // Leave a gap between unframed codes without waiting for a database update.
                        if (noSuffix) android.os.SystemClock.sleep(180)
                    }
                    compose.waitUntil(10000) { vm.state.value.latest?.plan == 104L && vm.state.value.latest?.status == "duplicate" }
                    val afterBurst = vm.state.value.progress
                    assertEquals(105, afterBurst.collected.size)
                    assertEquals(1, afterBurst.exceptions.size)
                    assertEquals(4, afterBurst.locationCounts["A-06-01"])
                    assertTrue((103L..106L).all { afterBurst.receipts[it]?.location == "A-06-01" })
                    timing.cancel()
                    progress(105, 5)
                    compose.onNodeWithText(here(4)).assertIsDisplayed()
                    compose.runOnIdle {
                        scanner.removeTextChangedListener(watcher)
                        assertTrue(scanner.hasFocus())
                    }
                    Log.i("InboundDeviceTest", "Burst 3 cartons + 1 duplicate, noSuffix=$noSuffix counts 105/1/4 ms=" + (System.nanoTime() - burst) / 1000000.0)
                    snapshot("burst")
                    compose.onNodeWithText(app.getString(R.string.cw_exception_count, 1)).performClick()
                    compose.waitUntil(5000) { vm.state.value.tab == ContainerTab.Exceptions }
                    compose.onNodeWithText(app.getString(R.string.cw_back_scan)).performClick()
                    repo.saveDraft(requireNotNull(dao.run(run.id)), unlocated)
                } finally {
                    vm.viewModelScope.cancel()
                }
                photo(repo, db, "first", Color.BLUE)
                assertEquals(0, dao.end(run.id))
                assertTrue(runCatching { repo.capture(run, catalog, "", confirm = true) }.isFailure)
            }
            reopen { db, repo ->
                val draft = requireNotNull(db.containerInbound().run(run.id)?.draft)
                assertEquals("first", draft.photos.single().role)
                photo(repo, db, "current", Color.RED)
                assertTrue(runCatching { repo.capture(run, catalog, "", confirm = true) }.isFailure)
                repo.capture(run, catalog, "A-05-03", editing = true)
                val receipt = requireNotNull(repo.capture(run, catalog, "", confirm = true))
                assertEquals(101L, receipt.plan)
                assertEquals("A-05-03", receipt.location)
                repo.finish(run)
            }
            reopen { db, repo ->
                val rows = repo.events(run.id).first()
                val progress = containerProgress(catalog, rows)
                assertEquals(2, rows.count { it.move != null })
                assertEquals(101, progress.locationCounts["A-03-02"])
                assertEquals((1L..110L).toList(), rows.map { it.seq }.sorted())
                assertEquals(106, progress.collected.size)
                assertEquals(1, progress.extra.size)
                assertEquals(2, progress.exceptions.size)
                assertEquals(2, progress.duplicateAttempts.size)
                assertEquals(4, progress.missing.size)
                assertEquals(4, progress.locationCounts["A-06-01"])
                assertTrue(rows.all { it.pending })
                assertTrue(rows.first().photoPending)
                assertEquals(2, rows.first().photos.count { repo.photoFile(run, it.id).length() == it.size })
                assertTrue(db.containerInbound().run(run.id)?.ending == true)
            }
        } finally {
            WorkManagerTestInitHelper.closeWorkDatabase()
            sessions.clear()
            app.deleteDatabase(name)
            folder.deleteRecursively()
        }
    }
}
