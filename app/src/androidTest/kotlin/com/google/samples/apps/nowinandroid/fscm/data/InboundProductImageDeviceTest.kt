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

import android.graphics.Bitmap
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import coil.Coil
import coil.annotation.ExperimentalCoilApi
import coil.imageLoader
import com.google.samples.apps.nowinandroid.R
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmTheme
import com.google.samples.apps.nowinandroid.fscm.ui.ReceivingProductProgressRow
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoilApi::class)
class InboundProductImageDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun thumbnailLoadsFromSignedUrlThenDiskWithoutAnotherRequest() {
        val original = compose.activity.imageLoader
        val calls = AtomicInteger()
        val signs = AtomicInteger()
        val image = ByteArrayOutputStream().apply {
            val bitmap = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.BLUE)
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, this)
            bitmap.recycle()
        }.toByteArray()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            calls.incrementAndGet()
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .header("Content-Type", "image/png")
                .body(image.toResponseBody("image/png".toMediaType()))
                .build()
        }.build()
        val loader = original.newBuilder().okHttpClient(client).respectCacheHeaders(false).build()
        val id = UUID.randomUUID().toString()
        val path = "products/$id.thumb.jpg"
        val product = ReceivingProductProgress(
            ReceivingProductBusiness.Inbound, 11, "A", 1, "A", "Product A", path, 1,
            listOf("sku"), emptyList(), listOf(12), 1, 0, 1, 0, "pending", 0, imageScope = 7L to 9L,
        )
        val missing = compose.activity.getString(R.string.order_card_image_missing)
        val visible = mutableStateOf(true)
        fun waitForPicture() {
            compose.waitUntil(15000) {
                compose.onAllNodesWithContentDescription(product.productName, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithContentDescription(missing, useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
            }
        }
        val key = "receiving-product:7:9:$path"
        Coil.setImageLoader(loader)
        try {
            compose.setContent {
                if (visible.value) {
                    FscmTheme {
                        ReceivingProductProgressRow(
                            signImage = { source, actor ->
                                assertEquals(path, source)
                                assertEquals(7L to 9L, actor)
                                if (signs.incrementAndGet() == 1) "https://example.invalid/$id.png" else null
                            },
                            imageRetry = 0,
                            product = product,
                            completedLabel = "OK",
                            onClick = {},
                        )
                    }
                }
            }
            waitForPicture()
            compose.runOnIdle { visible.value = false }
            compose.waitForIdle()
            compose.onNodeWithContentDescription(product.productName).assertDoesNotExist()
            assertTrue(loader.diskCache?.openSnapshot(key)?.use { it.data.toFile().length() > 0 } == true)
            loader.memoryCache?.clear()
            compose.runOnIdle { visible.value = true }
            waitForPicture()
            assertEquals(1, signs.get())
            assertEquals(1, calls.get())
        } finally {
            compose.runOnIdle { visible.value = false }
            compose.waitForIdle()
            Coil.setImageLoader(original)
            loader.diskCache?.remove(key)
        }
    }
}
