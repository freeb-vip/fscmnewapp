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
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import com.google.samples.apps.nowinandroid.R
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmTheme
import com.google.samples.apps.nowinandroid.fscm.data.EdgeNode
import com.google.samples.apps.nowinandroid.fscm.data.EdgePrintNodeOption
import com.google.samples.apps.nowinandroid.fscm.data.EdgePrintTemplate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w320dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EdgePrintControlsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun setDefaultHideAndRestoreNodeAndPrinter() {
        var excluded by mutableStateOf(false)
        var selected by mutableStateOf(false)
        var visible by mutableStateOf(true)
        val printer = "Zebra Warehouse 2 - Label 60x40"
        compose.setContent {
            FscmTheme {
                Column(Modifier.width(280.dp)) {
                    EdgeNodePrintActions(
                        isDefault = selected,
                        excluded = excluded,
                        onSetDefault = { selected = true },
                        onExclude = {
                            excluded = it
                            selected = false
                        },
                    )
                    PrinterVisibilityRow(printer, visible) { visible = it }
                }
            }
        }
        fun text(id: Int) = compose.onNodeWithText(compose.activity.getString(id))
        text(R.string.device_set_default_node).performClick()
        text(R.string.device_default_node).assertExists()
        compose.onNodeWithText(printer).assertIsOn().performClick()
        compose.onNodeWithText(printer).assertIsOff()
        text(R.string.edge_exclude_node).performClick()
        text(R.string.device_set_default_node).assertDoesNotExist()
        text(R.string.edge_restore_node).performClick()
        text(R.string.device_set_default_node).assertExists()
        compose.onNodeWithText(printer).assertIsOff().performClick()
        compose.onNodeWithText(printer).assertIsOn()
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test
    fun preferredTargetIsCompactAndAlternativesCanBeShownInEachLanguage() {
        val node = EdgeNode(id = 1, nodeId = "edge")
        val targets = listOf("A", "B").map { EdgePrintNodeOption(node, EdgePrintTemplate(code = it), true) }
        var language by mutableStateOf("en")
        val context = compose.activity
        fun configuration() = Configuration(context.resources.configuration).apply {
            setLocale(Locale.forLanguageTag(language))
            fontScale = 1.3f
        }
        compose.setContent {
            val config = configuration()
            val localized = context.createConfigurationContext(config)
            CompositionLocalProvider(
                LocalContext provides localized,
                LocalConfiguration provides config,
                LocalResources provides localized.resources,
                LocalDensity provides Density(LocalDensity.current.density, config.fontScale),
            ) {
                FscmTheme {
                    Column(Modifier.width(280.dp)) {
                        EdgeNodePrintActions(false, false, {}, {})
                        PrinterVisibilityRow("Zebra Warehouse 2 - Label 60x40", true) {}
                        PrintTargetChoices(targets, targets[0].selectionKey, true) { shown ->
                            shown.forEach { Text(it.template.code) }
                        }
                    }
                }
            }
        }
        val output = File("build/outputs/edge-print-controls").apply { mkdirs() }
        for (tag in listOf("en", "zh-Hans", "th", "my")) {
            compose.runOnIdle { language = tag }
            val localized = context.createConfigurationContext(configuration())
            fun text(id: Int) = compose.onNodeWithText(localized.getString(id))
            text(R.string.device_set_default_node).assertIsDisplayed()
            text(R.string.edge_exclude_node).assertIsDisplayed()
            compose.onNodeWithText("A").assertIsDisplayed()
            compose.onNodeWithText("B").assertDoesNotExist()
            compose.onRoot().captureRoboImage(
                File(output, "$tag.png").path,
                roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record),
            )
            text(R.string.edge_switch_target).performClick()
            compose.onNodeWithText("B").assertIsDisplayed()
            text(R.string.edge_show_selected).performClick()
        }
    }
}
