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
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals

class ReceivingPdaDeviceTest {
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
    fun pinnedReceiverKeepsLeadingZerosAndRejectsBusyKeys() {
        val busy = mutableStateOf(false)
        val received = mutableListOf<String>()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        compose.setContent {
            FscmTheme {
                Box(Modifier.size(320.dp, 440.dp)) {
                    CentralTasks(CentralReceivingUiState(submitting = busy.value), {}, {}, {}, {}, {}, {}, {}) { enabled ->
                        ReceivingScanner(enabled, false, { _, _ -> }, {}, received::add)
                    }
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
        scan("000812", KeyEvent.KEYCODE_TAB)
        compose.runOnIdle { busy.value = true }
        val prompt = compose.onNodeWithText(instrumentation.targetContext.getString(R.string.rcv_scan))
        if (pda) prompt.assertIsDisplayed() else prompt.assertIsNotEnabled()
        instrumentation.sendStringSync("99999")
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER)
        compose.runOnIdle { busy.value = false }
        scan("000813", KeyEvent.KEYCODE_ENTER)
        scan("000814", KeyEvent.KEYCODE_NUMPAD_ENTER)
        compose.runOnIdle { assertEquals(listOf("000812", "000813", "000814"), received) }
    }
}
