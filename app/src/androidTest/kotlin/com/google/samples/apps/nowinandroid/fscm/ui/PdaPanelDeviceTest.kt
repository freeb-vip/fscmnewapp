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

import android.content.res.Configuration
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.google.samples.apps.nowinandroid.R
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmTheme
import com.google.samples.apps.nowinandroid.fscm.data.PdaScan
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.time.ZoneId
import java.util.Locale

class PdaPanelDeviceTest {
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
    fun recentNumbersAndTotalsFitCompactScreenInFourLanguages() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val configuration = mutableStateOf(Configuration(context.resources.configuration))
        val rows = (10 downTo 1).map { PdaScan("id-$it", "s", 1, 1, "pda", "PACKING", "TH0000000000$it", "TH0000000000$it", it.toLong(), true) }
        compose.setContent {
            CompositionLocalProvider(LocalConfiguration provides configuration.value, LocalContext provides context.createConfigurationContext(configuration.value)) {
                FscmTheme {
                    Box(Modifier.size(300.dp, 480.dp)) {
                        PdaScanPanel(rows, 10, ZoneId.of("Asia/Bangkok")) {
                            Text(stringResource(R.string.pda_ready), Modifier.height(60.dp))
                        }
                    }
                }
            }
        }
        for (language in listOf("en", "zh-Hans", "th", "my")) {
            val localized = Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) }
            compose.runOnIdle { configuration.value = localized }
            val resources = context.createConfigurationContext(localized).resources
            compose.onNodeWithText(resources.getString(R.string.pda_today)).assertIsDisplayed()
            compose.onNodeWithText("10").assertIsDisplayed()
            compose.onNodeWithText(rows.first().number).assertIsDisplayed()
            compose.onNodeWithText(rows[4].number).assertIsDisplayed()
        }
    }
}
