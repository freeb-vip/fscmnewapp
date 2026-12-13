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

import android.content.ClipboardManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.google.samples.apps.nowinandroid.R
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmPageTop
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmTheme
import com.google.samples.apps.nowinandroid.fscm.data.ManufacturerBillBucket
import com.google.samples.apps.nowinandroid.fscm.data.ManufacturerBillGroup
import com.google.samples.apps.nowinandroid.fscm.data.ManufacturerBillListItem
import com.google.samples.apps.nowinandroid.fscm.data.ManufacturerFilteredSummary
import com.google.samples.apps.nowinandroid.fscm.data.ManufacturerPaymentBill
import com.google.samples.apps.nowinandroid.fscm.data.ManufacturerRef
import com.google.samples.apps.nowinandroid.fscm.data.OrderProductPreview
import com.google.samples.apps.nowinandroid.fscm.data.ShippingItem
import com.google.samples.apps.nowinandroid.fscm.data.ShippingTask
import com.google.samples.apps.nowinandroid.fscm.data.SupplierOrder
import com.google.samples.apps.nowinandroid.fscm.data.WarehouseException
import com.google.samples.apps.nowinandroid.fscm.data.WarehouseExceptionOrder
import com.google.samples.apps.nowinandroid.fscm.data.WarehouseExceptionType
import com.google.samples.apps.nowinandroid.fscm.data.WarehouseExceptionWarehouse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Isolated product fixtures; no real order is read or changed. */
class OrderListCardsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun keepTestWindowAwake() {
        compose.activityRule.scenario.onActivity {
            it.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD)
        }
    }

    @Test
    fun bothListsShowProductAndIdentifiersAndOpenTheOrder() {
        val image = fixtureImage()
        var exceptionOpened = false
        var shippingOpened = false
        compose.setContent {
            FscmTheme {
                Column(Modifier.fillMaxSize().background(FscmPageTop).verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ExceptionOrderListCard(
                        WarehouseException(id = 1, order = WarehouseExceptionOrder(number = "000123456789", tracking = listOf("000987654321")), warehouse = WarehouseExceptionWarehouse("Warehouse A"), types = listOf(WarehouseExceptionType("Packing issue")), createdAt = "2026-11-12 10:20", productPreview = OrderProductPreview("Protective shipping carton", "000SKU-A", image, 3)),
                    ) { exceptionOpened = true }
                    ShippingOrderListCard(ShippingTask(orderId = 2, orderNo = "OFF-000042", warehouse = "Warehouse A", stage = "packing", skuCount = 2, quantity = 12, productPreview = OrderProductPreview("Protective shipping carton", "000SKU-B", image, 2))) { shippingOpened = true }
                }
            }
        }
        saveScreenshot("order-list-cards")
        compose.onNodeWithText("000123456789").assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.runOnIdle {
            assertFalse(exceptionOpened)
            assertEquals("000123456789", context.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text.toString())
        }
        compose.onNodeWithText("Packing issue").performClick()
        compose.onNodeWithText("OFF-000042").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertTrue(exceptionOpened)
            assertTrue(shippingOpened)
        }
    }

    @Test
    fun missingProductsAndLongIdentifiersRemainUsableWithLargeText() {
        var opened = false
        val order = "ORDER-000000000000000000000000000000123456789"
        compose.setContent {
            FscmTheme {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, 1.4f)) {
                    Column(Modifier.fillMaxSize().background(FscmPageTop).verticalScroll(rememberScrollState()).padding(12.dp)) {
                        ExceptionOrderListCard(WarehouseException(id = 1, order = WarehouseExceptionOrder(number = order))) { opened = true }
                    }
                }
            }
        }
        compose.onNodeWithText(context.getString(R.string.order_card_product_missing)).assertIsDisplayed()
        saveScreenshot("order-list-cards-large-font")
        compose.onNodeWithText(order).assertIsDisplayed().performClick()
        compose.runOnIdle { assertFalse(opened) }
        compose.onNodeWithText(context.getString(R.string.order_card_product_missing)).performClick()
        compose.runOnIdle { assertTrue(opened) }
    }

    @Test
    fun financialAndWarehouseCardsKeepIndependentActions() {
        val config = Configuration(context.resources.configuration).apply { setLocale(Locale.SIMPLIFIED_CHINESE) }
        val localized = context.createConfigurationContext(config)
        val paid = ManufacturerPaymentBill(id = 9, billNo = "BILL-0009", currency = "THB", status = "partial_paid", totalAmount = 8300.0, paidTotalAmount = 300.0, remainingAmount = 8000.0)
        val order = SupplierOrder(id = 42, code = "SO-20261213-00042", manufacturer = ManufacturerRef(name = "远航电器"))
        val group = ManufacturerBillGroup(supplierOrder = order, billCount = 1, bills = listOf(ManufacturerBillListItem(paid)))
        val task = ShippingTask(orderId = 2, orderNo = "OFF-000042", warehouse = "A-01", stage = "packing", skuCount = 2, quantity = 12, items = listOf(ShippingItem(1, "A01", quantity = 8, picked = true), ShippingItem(2, "A02", quantity = 4, picked = true)))
        var orderId = 0L
        var billId = 0L
        var expanded = false
        val selection = mutableStateOf("operation")
        compose.setContent {
            CompositionLocalProvider(LocalContext provides localized, LocalResources provides localized.resources, LocalConfiguration provides config) {
                FscmTheme {
                    Column(Modifier.fillMaxSize().background(FscmPageTop).verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        ManufacturerBillSummaryCard(ManufacturerFilteredSummary(3, emptyMap(), mapOf("CNY" to 990.0, "THB" to 12800.0), emptyMap()), ManufacturerBillBucket.PendingPayment)
                        ManufacturerBillGroupCard(group, true, {}, { billId = it }, { orderId = it })
                        ShippingProgressCard(task, false) { expanded = true }
                        CorrectionTypes(selection.value, true) { selection.value = it }
                    }
                }
            }
        }
        compose.onNodeWithText("THB 12,800.00").assertIsDisplayed()
        compose.onNodeWithText("THB 8,000.00").assertIsDisplayed()
        saveScreenshot("business-actions")
        compose.onNodeWithText(order.code).performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(42L, orderId)
            assertEquals(0L, billId)
        }
        compose.onNodeWithText(paid.billNo).performScrollTo().performClick()
        compose.runOnIdle { assertEquals(9L, billId) }
        compose.onNodeWithText(localized.getString(R.string.shipping_pick_progress, 2, 2), substring = true).performScrollTo().performClick()
        compose.runOnIdle { assertTrue(expanded) }
        compose.onNodeWithText(localized.getString(R.string.oe_problem_other)).performScrollTo().performClick()
        compose.runOnIdle { assertEquals("other", selection.value) }
        saveScreenshot("business-correction")
    }

    @Test
    fun pickingInputAndCameraStayAvailableAfterScrolling() {
        val scanned = mutableListOf<String>()
        var camera = false
        compose.setContent {
            FscmTheme {
                Column(Modifier.fillMaxSize().background(FscmPageTop)) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(12.dp)) {
                        ShippingProgressCard(ShippingTask(orderId = 2, orderNo = "OFF-000042", warehouse = "A-01", stage = "picking", skuCount = 80, quantity = 80, items = List(80) { ShippingItem(it.toLong() + 1, "SKU-$it", quantity = 1) }), false) {}
                        repeat(80) { Text("SKU-$it", Modifier.padding(12.dp)) }
                    }
                    BusinessFooter {
                        ShippingScanControls(true, true, { scanned.add(it) }, {}, { camera = true })
                    }
                }
            }
        }
        val input = compose.onNode(hasSetTextAction())
        input.assertIsDisplayed()
        saveScreenshot("shipping-input")
        compose.onNodeWithText("SKU-79").performScrollTo().assertIsDisplayed()
        input.assertIsDisplayed().performTextInput("SKU-79")
        input.performImeAction()
        input.performTextInput("SKU-78")
        input.performImeAction()
        compose.onNodeWithText(context.getString(R.string.shipping_camera_scan)).assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(listOf("SKU-79", "SKU-78"), scanned)
            assertTrue(camera)
        }
    }

    private fun fixtureImage(): String {
        val bitmap = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(233, 241, 255))
        val paint = Paint().apply {
            color = Color.rgb(198, 155, 100)
            isAntiAlias = true
        }
        canvas.drawRect(35f, 55f, 205f, 200f, paint)
        paint.color = Color.rgb(237, 202, 148)
        canvas.drawRect(106f, 55f, 134f, 200f, paint)
        val file = File(context.cacheDir, "order-card-fixture.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        return file.toURI().toString()
    }

    private fun saveScreenshot(name: String) {
        compose.waitForIdle()
        InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()?.let { bitmap ->
            File(context.getExternalFilesDir(null), "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }
}
