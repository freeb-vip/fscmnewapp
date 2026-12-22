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

import android.os.Build
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.EditText
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.google.samples.apps.nowinandroid.R
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmTheme
import com.google.samples.apps.nowinandroid.fscm.data.InboundSessionStatus
import com.google.samples.apps.nowinandroid.fscm.data.InboundSessionSummary
import com.google.samples.apps.nowinandroid.fscm.data.InboundWorkspace
import com.google.samples.apps.nowinandroid.fscm.data.LocalInboundBatchEntity
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals

class InboundPdaDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun keepTestActivityVisible() {
        compose.activityRule.scenario.onActivity { activity ->
            activity.window.addFlags(
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED,
            )
        }
    }

    @Test
    fun keyboardWedgeKeepsFocusAcrossStagesAndRejectsInputWhileBusy() {
        val summary = InboundSessionSummary(
            sessionId = 1, sessionCode = "IN-001", warehouseName = "Test", warehouseCode = "WH-01", remoteStatus = "",
            totalCount = 10, inboundedCount = 0, localAssignedCount = 0, remainingCount = 10, centerPendingCount = 10,
            pendingCount = 0, conflictCount = 0, rejectedCount = 0, exceptionCount = 0, lastSyncAt = 0,
            snapshotComplete = true, locationCacheComplete = true, locationCacheRefreshedAt = 0, productCacheComplete = true,
            productCacheAt = 0, status = InboundSessionStatus.Active.value,
        )
        val workspace = InboundWorkspace(summary, null, emptyList(), conflicts = emptyList())
        val state = mutableStateOf(InboundSessionUiState(workspace = workspace))
        val received = mutableListOf<String>()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        compose.setContent {
            val current = state.value
            val input = remember(current.workspace?.draftBatch) { mutableStateOf("") }
            FscmTheme {
                Box(Modifier.size(320.dp, 440.dp)) {
                    InboundStation(
                        current, summary, crossOrderCount = 0, input = input.value, broadcastMode = false,
                        enabled = current.acceptsInboundScan(),
                        onValueChange = { handleInboundKeyboardInput(input, it, false, received::add) },
                        onHardwareScan = { received.add(it) },
                        onSubmit = { handleInboundKeyboardInput(input, input.value, true, received::add) },
                        onCamera = {}, onFinish = {}, onRequestCancel = {}, onChangeLocation = {}, onRemove = {},
                        onSyncPanel = {}, onRefresh = {}, onDismissNotice = {}, crossOrders = {}, overview = {},
                    )
                }
            }
        }
        val input = compose.onNode(hasSetTextAction())
        val pda = Build.MODEL.equals("i6310", ignoreCase = true)
        fun scan(code: String, suffix: Int) {
            if (pda) {
                input.assertDoesNotExist()
                compose.waitUntil(5_000) { compose.activity.currentFocus is EditText }
                compose.runOnIdle {
                    val receiver = compose.activity.currentFocus as EditText
                    assertEquals(false, receiver.showSoftInputOnFocus)
                    assertEquals(false, receiver.isClickable)
                }
            } else {
                input.assertIsFocused().assertIsDisplayed()
            }
            instrumentation.sendStringSync(code)
            instrumentation.sendKeyDownUpSync(suffix)
            compose.waitForIdle()
        }
        scan("01001", KeyEvent.KEYCODE_ENTER)
        compose.runOnIdle {
            assertEquals(listOf("01001"), received)
            val location = LocalInboundBatchEntity("batch", namespaceId = 1, sessionId = 1, locationCode = received.first())
            state.value = state.value.copy(workspace = workspace.copy(draftBatch = location))
        }
        compose.onNodeWithText("01001").assertIsDisplayed()
        scan("03101", KeyEvent.KEYCODE_TAB)
        compose.runOnIdle { state.value = state.value.copy(submitting = true) }
        val prompt = compose.onNodeWithText(instrumentation.targetContext.getString(R.string.inbound_scan_box))
        if (pda) prompt.assertIsDisplayed() else prompt.assertIsNotEnabled()
        instrumentation.sendStringSync("99999")
        compose.runOnIdle { state.value = state.value.copy(submitting = false) }
        scan("03102", KeyEvent.KEYCODE_ENTER)
        val extra = listOf("001309", "000081", "0450123489", "011102", "00abc32")
        extra.forEachIndexed { index, code -> scan(code, if (index % 2 == 0) KeyEvent.KEYCODE_TAB else KeyEvent.KEYCODE_ENTER) }
        compose.runOnIdle { assertEquals(listOf("01001", "03101", "03102") + extra, received) }
    }
}
