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
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmTheme
import com.google.samples.apps.nowinandroid.fscm.data.CentralReceipt
import com.google.samples.apps.nowinandroid.fscm.data.CentralReceiptBoxLabel
import com.google.samples.apps.nowinandroid.fscm.data.CentralReceiptItem
import com.google.samples.apps.nowinandroid.fscm.data.CentralReceiptScanResult
import com.google.samples.apps.nowinandroid.fscm.data.CentralReceiptStatistics
import com.google.samples.apps.nowinandroid.fscm.data.ReceivingScanItem
import com.google.samples.apps.nowinandroid.fscm.data.ReceivingSession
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
class ReceivingPdaScreenTest {
    @get:Rule val compose = createComposeRule()

    private val box = ReceivingScanItem(id = 11, labelCode = "BX-000045", boxNo = "C-12", skuCode = "FAN-01", boxQty = 12, status = "normal")
    private val session = ReceivingSession(id = 1, code = "SH-1208-031", warehouseName = "曼谷一仓", containerNo = "TCLU 0123456", expectedBoxCount = 48, scannedBoxCount = 31, exceptionBoxCount = 1, status = "scanning", scanItems = listOf(box, box.copy(id = 12, labelCode = "BX-000044", boxNo = "C-11")))
    private val label = CentralReceiptBoxLabel(id = 1, labelCode = "BX-000123", skuCode = "FAN-01", status = "received")
    private val receipt = CentralReceipt(
        id = 3,
        code = "JY-1208-076",
        sourceName = "日用品专线",
        warehouseName = "义乌集运仓",
        status = "partial",
        items = listOf(CentralReceiptItem(id = 1, skuCode = "FAN-01", productName = "折叠风扇", expectedBoxCount = 60, receivedBoxCount = 23)),
    )
    private val stats = CentralReceiptStatistics(totalBoxCount = 60, receivedBoxCount = 23, pendingBoxCount = 37)
    private val saved = CentralReceiptScanResult(item = label, pendingOperationId = 77, status = "received_local", syncStatus = "pending", confirmed = true, localFallback = true)
    private val scans = mutableListOf<String>()
    private var broadcast: ((String) -> Unit)? = null

    @Composable
    private fun Scanner(enabled: Boolean, intent: Boolean = false) {
        ReceivingScanner(enabled, intent, { _, listener -> broadcast = listener }, { broadcast = null }, scans::add)
    }

    @Test
    fun warehouseSearchNarrowsByContainerAndOpensChosenReceipt() {
        var opened = 0L
        val rows = listOf(session, session.copy(id = 2, code = "SH-1208-032", containerNo = "ABCD 975310", scannedBoxCount = 4, exceptionBoxCount = 0), session.copy(id = 3, status = "completed"))
        render { WarehouseTasks(WarehouseReceivingUiState(sessions = rows), {}, {}, { opened = it }) }
        capture("warehouse")
        compose.onNode(hasSetTextAction()).performTextInput("abcd")
        compose.onNodeWithText(session.code).assertDoesNotExist()
        compose.onNodeWithText("SH-1208-032").performClick()
        compose.runOnIdle { assertEquals(2L, opened) }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun warehouseResumesFocusAndBlocksBroadcastUntilUndoIsDismissed() {
        val removed = mutableListOf<ReceivingScanItem>()
        render { WarehouseStation(ReceivingDetailUiState(session = session), {}, {}, removed::add) { Scanner(it) } }
        capture("warehouse-scan")
        val field = compose.onNode(hasSetTextAction())
        field.assertIsFocused().performTextInput("00034")
        field.performKeyInput { pressKey(Key.Tab) }
        compose.onAllNodesWithText("撤销")[0].performClick()
        compose.runOnIdle { requireNotNull(broadcast)("WRONG") }
        compose.onNodeWithText("撤销这箱的收货记录？\nBX-000045").assertIsDisplayed()
        compose.onNodeWithText("取消").performClick()
        field.assertIsFocused().performTextInput("00035")
        field.performKeyInput { pressKey(Key.Enter) }
        compose.runOnIdle {
            assertEquals(listOf("00034", "00035"), scans)
            assertTrue(removed.isEmpty())
        }
        compose.onAllNodesWithText("撤销")[0].performClick()
        compose.onNode(hasText("撤销") and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
        compose.runOnIdle { assertEquals(listOf(box), removed) }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h480dp")
    fun centralBroadcastManualAndPendingReview() {
        val cancelled = mutableListOf<Long>()
        val state = mutableStateOf(CentralReceivingUiState(receipts = listOf(receipt), statistics = stats, snapshotAt = 1800000000000L))
        render { CentralTasks(state.value, {}, {}, {}, {}, {}, {}, cancelled::add) { Scanner(it, true) } }
        capture("central")
        compose.runOnIdle { requireNotNull(broadcast)("00123\r") }
        compose.onNodeWithText("手动输入").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("00124")
        compose.onNode(hasSetTextAction()).performImeAction()
        compose.runOnIdle {
            assertEquals(listOf("00123", "00124"), scans)
            state.value = state.value.copy(lastScan = saved, recentScans = listOf(saved), pendingSyncCount = 1)
        }
        capture("central-saved")
        compose.onNodeWithText("本机已收，待同步").assertIsDisplayed()
        compose.onNodeWithText("撤销").performClick()
        compose.runOnIdle { requireNotNull(broadcast)("BLOCKED") }
        compose.onNode(hasText("撤销") and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
        compose.runOnIdle {
            assertEquals(listOf(77L), cancelled)
            assertEquals(2, scans.size)
            state.value = state.value.copy(lastScan = saved.copy(duplicate = true, pendingOperationId = 78))
        }
        compose.onNodeWithText("此箱已收，请扫下一箱").assertIsDisplayed()
    }

    @Test
    fun centralDetailSwitchesFromSkusToLabelsWithoutLosingScanner() {
        render { CentralDocument(CentralReceiptDetailUiState(receipt = receipt, statistics = stats, boxLabels = listOf(label)), {}, {}) { Scanner(it) } }
        capture("central-detail")
        compose.onNodeWithText("折叠风扇").assertIsDisplayed()
        compose.onNodeWithText("箱唛明细 (1)").performClick()
        compose.onNodeWithText(label.labelCode).assertIsDisplayed()
        compose.onNode(hasSetTextAction()).assertIsDisplayed().assertIsFocused()
    }

    @Test
    fun failedUploadCanBeRetriedAndQueuedUndoCannotCancelAnUploadedBox() {
        val failed = saved.copy(syncStatus = "retryable", message = "等待重试")
        val state = mutableStateOf(CentralReceivingUiState(recentScans = listOf(failed)))
        val retries = mutableListOf<Long>()
        val cancelled = mutableListOf<Long>()
        render { CentralTasks(state.value, {}, {}, {}, {}, {}, retries::add, cancelled::add) { Scanner(it) } }
        compose.onNodeWithText("展开").performClick()
        compose.onNodeWithText("重试").performClick()
        compose.onNodeWithText("撤销").performClick()
        compose.runOnIdle { state.value = state.value.copy(recentScans = listOf(saved.copy(syncStatus = "received", localFallback = false))) }
        compose.onNode(hasText("撤销") and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
        compose.runOnIdle {
            assertEquals(listOf(77L), retries)
            assertTrue(cancelled.isEmpty())
        }
    }

    @Test fun largeEnglish() = large("en")

    @Test fun largeThai() = large("th")

    @Test fun largeBurmese() = large("my")

    @Test fun largeChinese() = large("zh-Hans")

    private fun large(locale: String) {
        render(locale, 1.5f) {
            CentralTasks(CentralReceivingUiState(receipts = listOf(receipt), statistics = stats, lastScan = saved.copy(status = "pending_validation", confirmed = false)), {}, {}, {}, {}, {}, {}, {}) { Scanner(it, true) }
        }
        compose.onNodeWithText(label.labelCode).assertIsDisplayed()
        capture("large-$locale")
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
                LocalActivityResultRegistryOwner provides requireNotNull(LocalActivityResultRegistryOwner.current),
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
        val file = File("build/outputs/receiving-pda/$name.png")
        file.parentFile?.mkdirs()
        compose.onRoot().captureRoboImage(file.path, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
    }
}
