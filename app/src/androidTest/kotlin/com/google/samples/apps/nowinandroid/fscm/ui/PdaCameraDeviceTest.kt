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

import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.google.samples.apps.nowinandroid.core.ui.BarcodeScanner
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals

/** Run with camera_fixture set to the number displayed to the back camera. */
class PdaCameraDeviceTest {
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
    fun heldLabelProducesOneCapture() {
        val expected = InstrumentationRegistry.getArguments().getString("camera_fixture")
        assumeTrue(!expected.isNullOrEmpty())
        val scans = CopyOnWriteArrayList<String>()
        compose.setContent {
            BarcodeScanner(onBarcodeDetected = { scans.add(it) }, modifier = Modifier.fillMaxSize(), continuous = true)
        }
        compose.waitUntil(30000) { scans.isNotEmpty() }
        Thread.sleep(1500)
        assertEquals(listOf(expected), scans.toList())
    }
}
