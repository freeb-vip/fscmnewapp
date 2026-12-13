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

package com.google.samples.apps.nowinandroid.fscm.ui

import android.app.Application
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import com.google.samples.apps.nowinandroid.R
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmTheme
import com.google.samples.apps.nowinandroid.fscm.data.InboundDraftBoxDetail
import com.google.samples.apps.nowinandroid.fscm.data.InboundSessionStatus
import com.google.samples.apps.nowinandroid.fscm.data.InboundSessionSummary
import com.google.samples.apps.nowinandroid.fscm.data.InboundSkuQuantity
import com.google.samples.apps.nowinandroid.fscm.data.InboundWorkspace
import com.google.samples.apps.nowinandroid.fscm.data.LocalInboundBatchEntity
import com.google.samples.apps.nowinandroid.fscm.data.LocalInboundItemEntity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "zh-rCN-w320dp-h600dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InboundPdaScreenTest {
    @get:Rule val compose = createComposeRule()

    private val session = InboundSessionSummary(
        sessionId = 7, sessionCode = "RK-1208", warehouseName = "曼谷一仓", warehouseCode = "BKK", remoteStatus = "",
        consolidationOrderCode = "JY-20261208-06", consolidationOrderName = "小家电 · 海运专线",
        totalCount = 36, inboundedCount = 24, centerPendingCount = 12, remainingCount = 12, localAssignedCount = 0,
        pendingCount = 0, conflictCount = 0, rejectedCount = 0, exceptionCount = 0, lastSyncAt = 0, snapshotComplete = true,
        locationCacheComplete = true, locationCacheRefreshedAt = 0, productCacheComplete = false, productCacheAt = 0,
        status = InboundSessionStatus.Active.value,
    )
    private val batch = LocalInboundBatchEntity("batch", namespaceId = 1, sessionId = 7, locationCode = "A-03-16", locationName = "16 号架", zoneName = "A 区")
    private val details = (12 downTo 1).map { index ->
        val label = "BX-0612-" + index.toString().padStart(4, '0')
        InboundDraftBoxDetail(
            LocalInboundItemEntity(requestId = label, batchId = batch.id, namespaceId = 1, sessionId = 7, boxPlanId = index.toLong(), labelCode = label, rawCode = label, localLocationCode = batch.locationCode, scannedAt = 1800000000000L + index * 60000),
            listOf(InboundSkuQuantity("FAN-01-WH", 3, "桌面风扇", "白色"), InboundSkuQuantity("FAN-08-BL", 2, "折叠风扇", "蓝色"), InboundSkuQuantity("FAN-08-PK", 2)),
        )
    }
    private val scans = mutableListOf<String>()
    private var finished = false
    private var camera = false
    private var changed = false
    private var sync = false
    private val removed = mutableListOf<String>()

    @Test
    fun listFiltersImmediatelyAndOpensOnlyTheChosenOrder() {
        val state = mutableStateOf(
            InboundSessionListUiState(
                sessions = listOf(
                    session,
                    session.copy(sessionId = 8, sessionCode = "RK-1209", consolidationOrderCode = "JY-20261209-07", consolidationOrderName = "收纳用品 · 海运专线", inboundedCount = 7, remainingCount = 29, pendingCount = 3),
                    session.copy(sessionId = 9, sessionCode = "RK-1210", consolidationOrderCode = "JY-20261210-08", consolidationOrderName = "家居用品 · 陆运", inboundedCount = 34, remainingCount = 2),
                    session.copy(sessionId = 10, status = InboundSessionStatus.Complete.value),
                ),
            ),
        )
        var opened = 0L
        render {
            InboundTaskList(state.value, { state.value = state.value.copy(query = it) }, { state.value = state.value.copy(filter = it) }, {}, { opened = it })
        }
        capture("tasks")
        compose.onNode(hasSetTextAction()).performTextInput("rk-1209")
        compose.onNodeWithText(session.consolidationOrderCode).assertDoesNotExist()
        compose.onNodeWithText("JY-20261209-07").performClick()
        compose.runOnIdle { assertEquals(8L, opened) }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun locationThenBoxFieldRegainsFocusAfterScanAndResubmission() {
        val current = mutableStateOf(workspace(false))
        render { Station(current.value) }
        val field = compose.onNode(hasSetTextAction())
        field.assertIsFocused()
        capture("location")
        field.performTextInput("A-03-16")
        field.performKeyInput { pressKey(Key.Tab) }
        compose.runOnIdle { current.value = workspace(true) }
        field.assertIsFocused()
        capture("cartons")
        field.performTextInput("BX-13")
        field.performImeAction()
        field.performTextInput("BX-14")
        field.performKeyInput { pressKey(Key.Enter) }
        compose.runOnIdle { assertEquals(listOf("A-03-16", "BX-13", "BX-14"), scans) }
        compose.onNodeWithText("完成库位 · 12 箱").assertIsDisplayed().performClick()
        compose.runOnIdle { assertTrue(finished) }
    }

    @Test
    fun broadcastModeOffersManualFallbackAndProtectsRemoval() {
        render { Station(workspace(true), broadcast = true) }
        capture("broadcast")
        compose.onAllNodesWithText("展开全部 3 种 SKU")[0].performClick()
        compose.onNodeWithText("FAN-08-PK").assertIsDisplayed()
        compose.onAllNodesWithContentDescription("移除箱唛")[0].performClick()
        compose.onNodeWithText("从当前库位移除箱唛 BX-0612-0012？移除后可重新扫描。").assertIsDisplayed()
        compose.onNodeWithText("取消").performClick()
        compose.runOnIdle { assertTrue(removed.isEmpty()) }
        compose.onAllNodesWithContentDescription("移除箱唛")[0].performClick()
        compose.onNode(hasText("移除箱唛") and hasClickAction()).performClick()
        compose.runOnIdle { assertEquals(listOf("BX-0612-0012"), removed) }
        compose.onNodeWithText("手动输入").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("BX-15")
        compose.onNode(hasSetTextAction()).performImeAction()
        compose.runOnIdle { assertEquals(listOf("BX-15"), scans) }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h480dp")
    fun onShortPdaActionsStayVisibleAfterScrollAndFailure() {
        render(scale = 1.4f) { Station(workspace(true), error = true) }
        capture("short-error")
        compose.onNodeWithText("换库位").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("同步状态").performClick()
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(9)
        compose.onNodeWithContentDescription("摄像扫码").assertIsDisplayed().performClick()
        compose.onNodeWithText("完成库位 · 12 箱").assertIsDisplayed().performClick()
        compose.runOnIdle { assertTrue(changed && sync && finished && camera) }
    }

    @Test fun english() = translated("en")

    @Test fun thai() = translated("th")

    @Test fun burmese() = translated("my")

    private fun translated(language: String) {
        render(language, 1.4f) { Station(workspace(true), broadcast = true) }
        compose.onNodeWithText("A-03-16").assertIsDisplayed()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val config = Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) }
        val finish = context.createConfigurationContext(config).getString(R.string.inbound_finish_here, 12)
        compose.onNodeWithText(finish).assertIsDisplayed()
        capture("cartons-$language")
    }

    private fun workspace(active: Boolean) = InboundWorkspace(
        summary = session,
        draftBatch = if (active) batch else null,
        draftItems = if (active) details.map { it.item } else emptyList(),
        draftBoxDetails = if (active) details else emptyList(),
        conflicts = emptyList(),
    )

    @Composable
    private fun Station(workspace: InboundWorkspace, broadcast: Boolean = false, error: Boolean = false) {
        val input = remember(workspace.draftBatch) { mutableStateOf("") }
        val remove = remember { mutableStateOf<String?>(null) }
        val state = InboundSessionUiState(
            workspace = workspace,
            boxToRemove = remove.value,
            error = if (error) UiText.Resource(R.string.inbound_box_already_assigned) else null,
            message = if (!error && workspace.draftBatch != null) UiText.Resource(R.string.inbound_box_saved) else null,
        )
        InboundStation(
            state, session, crossOrderCount = 0, input = input.value, broadcastMode = broadcast, enabled = state.acceptsInboundScan(),
            onValueChange = { handleInboundKeyboardInput(input, it, false, scans::add) },
            onSubmit = { handleInboundKeyboardInput(input, input.value, true, scans::add) },
            onCamera = { camera = true }, onFinish = { finished = true }, onRequestCancel = {}, onChangeLocation = { changed = true },
            onRemove = { remove.value = it }, onSyncPanel = { sync = true }, onRefresh = {}, onDismissNotice = {}, crossOrders = {},
            overview = {
                FscmProgressOverview(
                    title = stringResource(R.string.inbound_progress_title),
                    totalLabel = stringResource(R.string.inbound_total),
                    pendingLabel = stringResource(R.string.collection_uncollected),
                    completedLabel = stringResource(R.string.collection_collected),
                    exceptionLabel = stringResource(R.string.inbound_metric_exception),
                    metrics = inboundProgress(session),
                )
            },
        )
        remove.value?.let { id ->
            InboundRemoveDialog(id, {
                removed.add(id)
                remove.value = null
            }, { remove.value = null })
        }
    }

    private fun render(language: String = "zh-Hans", scale: Float = 1f, content: @Composable () -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        compose.setContent {
            val config = Configuration(LocalConfiguration.current).apply {
                setLocale(Locale.forLanguageTag(language))
                fontScale = scale
            }
            val localized = context.createConfigurationContext(config)
            CompositionLocalProvider(
                LocalConfiguration provides config,
                LocalContext provides localized,
                LocalResources provides localized.resources,
                LocalDensity provides Density(LocalDensity.current.density, scale),
            ) {
                FscmTheme { content() }
            }
        }
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun capture(name: String) {
        val file = File("build/outputs/inbound-pda/$name.png")
        file.parentFile?.mkdirs()
        compose.onRoot().captureRoboImage(file.path, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
    }
}
