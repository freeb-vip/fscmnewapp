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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.platform.app.InstrumentationRegistry
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmTheme
import com.google.samples.apps.nowinandroid.fscm.data.DailyDateMode
import com.google.samples.apps.nowinandroid.fscm.data.FscmNetworkModule
import com.google.samples.apps.nowinandroid.fscm.data.NamespaceProfile
import com.google.samples.apps.nowinandroid.fscm.data.OperatingDailyCost
import com.google.samples.apps.nowinandroid.fscm.data.OperatingDailyDay
import com.google.samples.apps.nowinandroid.fscm.data.OperatingDailyFilter
import com.google.samples.apps.nowinandroid.fscm.data.OperatingDailyFilterStore
import com.google.samples.apps.nowinandroid.fscm.data.OperatingDailyOverview
import com.google.samples.apps.nowinandroid.fscm.data.OperatingDailyPage
import com.google.samples.apps.nowinandroid.fscm.data.OperatingDailyPreferences
import com.google.samples.apps.nowinandroid.fscm.data.OperatingDailyShop
import com.google.samples.apps.nowinandroid.fscm.data.OperatingDailySource
import com.google.samples.apps.nowinandroid.fscm.data.OperatingDailySummary
import com.google.samples.apps.nowinandroid.fscm.data.SessionState
import com.google.samples.apps.nowinandroid.fscm.data.UserProfile
import com.google.samples.apps.nowinandroid.fscm.data.fscmRepeatedQueryPath
import com.google.samples.apps.nowinandroid.fscm.data.unwrapStandardPayload
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Locale
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "zh-rCN-w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OperatingDailyScreenTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val session = SessionState(user = UserProfile(id = 7), currentNamespace = NamespaceProfile(id = 1), permissions = listOf("mobile-app:profit", "operating-profit-daily"))
    private val shops = listOf(
        OperatingDailyShop(1, "A 店铺", "shopee", "TH", totalOrders = 428, saleAmount = "41860", profit = "8362", profitMargin = "0.1998", status = "已更新"),
        OperatingDailyShop(2, "B 店铺", "tiktok", "TH", totalOrders = 360, saleAmount = "35400", profit = "7800", profitMargin = "0.2203", status = "已更新"),
    )
    private val summary = OperatingDailySummary(totalOrders = 788, saleAmount = "77260", profit = "16162", profitMargin = "0.2092", averageOrderValue = "98.05", days = 2, expectedDays = 2, orderDays = 2, profitDays = 2, sourceUpdatedAt = "2026-10-08T01:35:00Z")
    private var failure = false
    private var empty = false
    private val vm = OperatingDailyViewModel(
        object : OperatingDailySource {
            override suspend fun overview(filter: OperatingDailyFilter, range: Pair<String, String>, page: Int, sort: String) = when {
                failure -> throw java.net.SocketTimeoutException()
                empty -> OperatingDailyOverview(shops = shops)
                else -> OperatingDailyOverview(summary, shops, shops, 2)
            }
            override suspend fun days(shopId: Long, range: Pair<String, String>, page: Int) = OperatingDailyPage(
                summary = summary.copy(totalOrders = 428, saleAmount = "41860", profit = "8362", profitMargin = "0.1998", averageOrderValue = "97.80", productCost = OperatingDailyCost("20000", "41860", "0.4778", 1), days = 1, reportDays = 1, expectedDays = 1, orderDays = 1, profitDays = 1),
                items = listOf(OperatingDailyDay(shopId = shopId, reportDate = range.first, totalOrders = 428, saleAmount = "41860", profit = "8362", profitMargin = "0.1998", status = "已更新")),
                total = 1,
            )
        },
        object : OperatingDailyPreferences {
            override suspend fun read(scope: String) = OperatingDailyFilter(dateMode = DailyDateMode.Custom, startDate = "2026-10-08", endDate = "2026-10-08")
            override suspend fun save(scope: String, filter: OperatingDailyFilter) = Unit
        },
    )

    @Test
    fun overviewRankingFilterAndDetailAreUsable() {
        render()
        compose.onNodeWithText("运营日报").assertIsDisplayed()
        compose.onNodeWithText("¥77,260.00").assertIsDisplayed()
        capture("overview")
        compose.onNodeWithText("排行榜").performClick()
        compose.onNodeWithText("销售额排行").performClick()
        capture("ranking")
        compose.onNodeWithTag("daily_filter").performClick()
        compose.mainClock.advanceTimeBy(1000)
        capture("filters", sheet = true)
        compose.onNodeWithText("应用筛选").assertIsDisplayed()
        compose.onNodeWithText("关闭").performClick()
        compose.onNodeWithTag("daily_list").performScrollToNode(hasText("A 店铺"))
        compose.onNodeWithText("A 店铺").performClick()
        compose.onNodeWithText("费用明细 · 金额 / 比例").assertIsDisplayed()
        capture("detail")
    }

    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h800dp")
    fun smallScreenWithLargeTypeKeepsFilterActionsVisible() {
        render(1.5f)
        compose.onNodeWithTag("daily_filter").performClick()
        compose.mainClock.advanceTimeBy(1000)
        capture("filters-large-type", sheet = true)
        compose.onNodeWithText("恢复默认").assertIsDisplayed()
        compose.onNodeWithText("应用筛选").assertIsDisplayed()
    }

    @Test
    fun retrofitReadsTheAuthorizedDashboardAndShopDayUsingTheApiEnvelope() = runBlocking {
        val requested = mutableListOf<HttpUrl>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requested.add(request.url)
            val payload = if (request.url.encodedPath.endsWith("/overview")) {
                requireNotNull(OperatingDailyScreenTest::class.java.getResourceAsStream("/daily-dashboard.json")).bufferedReader().use { it.readText() }
            } else {
                """{"code":0,"msg":"ok","data":{"summary":{"reportDays":1,"firstLegCost":{"amount":"3.15","ratio":"0.02866","days":1}},"total":1,"items":[{"shopId":7,"reportDate":"2026-10-08T00:00:00Z","profit":"-1.20","profitMargin":null}]}}"""
            }
            Response.Builder().request(request).code(200).message("OK").protocol(Protocol.HTTP_1_1)
                .body(payload.toResponseBody("application/json".toMediaType())).build()
        }.build()
        val json = FscmNetworkModule.json()
        val api = FscmNetworkModule.retrofitApi(client, json)
        val period = "2026-10-08" to "2026-10-08"
        val filter = OperatingDailyFilter(allPlatforms = false, platforms = setOf("tiktok", "shopee"), allShops = false, shopIds = setOf(7, 8))
        val overview = api.get(fscmRepeatedQueryPath("operating-profit-daily/overview", filter.overviewQuery(period, 1, "profit")))
        val summary = json.decodeFromJsonElement<OperatingDailyOverview>(overview.body().unwrapStandardPayload(overview.code()))
        assertEquals("dashboard", requested.first().queryParameter("view"))
        assertEquals(listOf("7", "8"), requested.first().queryParameterValues("shopIds"))
        assertEquals(listOf("shopee", "tiktok"), requested.first().queryParameterValues("platforms"))
        assertEquals("-1.09%", dailyPercent(summary.summary.profitMargin))
        assertEquals("—", dailyMoney(summary.summary.averageOrderValue))
        assertEquals("r1", summary.currentRevision)
        assertEquals("TH-7", summary.shops.single().sourceShopId)
        assertEquals(0L, summary.summary.totalOrders)
        val days = api.get("operating-profit-daily/days", mapOf("shopId" to summary.items.single().id.toString(), "startDate" to period.first, "endDate" to period.second))
        val page = json.decodeFromJsonElement<OperatingDailyPage>(days.body().unwrapStandardPayload(days.code()))
        assertEquals("7", requested.last().queryParameter("shopId"))
        assertEquals("-1.20", page.items.single().profit)
        assertEquals("3.15", page.summary.firstLegCost.amount)
    }

    @Test
    fun datastorePersistsModesAndKeepsAccountsSeparate() = runBlocking {
        val json = Json { ignoreUnknownKeys = true }
        val stored = OperatingDailyFilter(dateMode = DailyDateMode.Last7, allPlatforms = false, platforms = setOf("shopee"), allShops = false, shopIds = setOf(7, 12))
        OperatingDailyFilterStore(context, json).save("test-environment|7|1", stored)
        val recreated = OperatingDailyFilterStore(context, json)
        assertEquals(stored, recreated.read("test-environment|7|1"))
        assertEquals(OperatingDailyFilter(), recreated.read("test-environment|8|1"))
        assertEquals(OperatingDailyFilter(), recreated.read("test-environment|7|2"))
    }

    @Test
    fun retryAndQuickPeriodsRecoverWithoutShowingFakeZeroes() {
        failure = true
        render()
        capture("failure")
        compose.onNodeWithText("¥0.00").assertDoesNotExist()
        failure = false
        empty = true
        compose.onNodeWithText("重试").performClick()
        compose.onNodeWithText("当前筛选下暂无数据").assertIsDisplayed()
        capture("empty")
        empty = false
        compose.onNodeWithText("近7天").performClick()
        compose.onNodeWithText("¥77,260.00").assertIsDisplayed()
        compose.runOnIdle { assertEquals(DailyDateMode.Last7, vm.state.value.filter.dateMode) }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h640dp")
    fun narrowReportWorksInEnglish() {
        render(1.3f, "en")
        compose.onNodeWithTag("daily_filter").assertIsDisplayed()
        capture("en")
    }

    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h640dp")
    fun narrowReportWorksInThai() {
        render(1.3f, "th")
        capture("th")
    }

    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h640dp")
    fun narrowReportWorksInBurmese() {
        render(1.3f, "my")
        capture("my")
    }

    private fun render(fontScale: Float = 1f, locale: String = "zh-Hans") {
        RuntimeEnvironment.setFontScale(fontScale)
        compose.setContent {
            val configuration = Configuration(LocalConfiguration.current).apply {
                setLocale(Locale.forLanguageTag(locale))
                this.fontScale = fontScale
            }
            val localized = context.createConfigurationContext(configuration)
            CompositionLocalProvider(LocalConfiguration provides configuration, LocalContext provides localized, LocalResources provides localized.resources, LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                FscmTheme {
                    val state by vm.state.collectAsStateWithLifecycle()
                    LaunchedEffect(Unit) { vm.enter(session) }
                    OperatingDailyContent(state, vm, {}, { vm.enter(session) })
                }
            }
        }
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun capture(name: String, sheet: Boolean = false) {
        val file = File("build/outputs/operating-daily/$name.png")
        file.parentFile?.mkdirs()
        (if (sheet) compose.onNodeWithTag("daily_filter_sheet") else compose.onRoot()).captureRoboImage(file.path, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
    }
}
