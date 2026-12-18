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

import com.google.samples.apps.nowinandroid.fscm.data.ContainerBox
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MissingCartonGroupsTest {
    private val pink = ContainerBox(
        plan = 1, label = "8F23A7BC0913", number = "BOX-0001", uid = "UID-A",
        product = "P-01", name = "粉色收纳盒", sku = "TX204-Pink", supplier = "M431", supplierOrder = 8831, quantity = 200,
    )
    private val black = ContainerBox(plan = 2, product = "P-01", sku = "TX108-Black", quantity = 100)
    private val next = pink.copy(plan = 3, label = "8F23A7BC0914", number = "BOX-0003", uid = "UID-B", supplier = "M432", supplierOrder = 8832)

    @Test
    fun countDescendingWithStablePlanOrderAndDistinctProducts() {
        val other = pink.copy(plan = 4, product = "P-02")
        val boxes = listOf(other, black, pink, next, black.copy(plan = 5))
        val groups = missingCartonGroups(boxes, " ", null)
        assertEquals(listOf(listOf(2L, 5L), listOf(1L, 3L), listOf(4L)), groups.map { it.boxes.map(ContainerBox::plan) })
        assertTrue(groups.none { it.recommended })
        assertEquals(groups.size, groups.distinctBy { it.key }.size)
    }

    @Test
    fun searchShowsOnlyMatchingCartonsAndKeepsGroupKeyAcrossFilters() {
        val boxes = listOf(pink, black, next)
        val key = missingCartonGroups(boxes, "", null).first().key
        for (query in listOf(" 8f23a7bc0913 ", "BOX-0001", "uid-a", "m431", "8831", "8F23A7BC0913,TX204-Pink=200")) {
            val match = missingCartonGroups(boxes, query, null).single()
            assertEquals(listOf(pink), match.boxes)
            assertEquals(key, match.key)
        }
        assertEquals(2, missingCartonGroups(boxes, "P-01", null).size)
        assertEquals(listOf(pink, next), missingCartonGroups(boxes, "粉色", null).single().boxes)
        assertEquals(listOf(pink, next), missingCartonGroups(boxes, "tx204", null).single().boxes)
        assertTrue(missingCartonGroups(boxes, "unknown", null).isEmpty())
    }

    @Test
    fun duplicateRecommendsSameOrderAndPackBeforeOtherPacksAndUnrelatedProducts() {
        val differentPack = pink.copy(plan = 4, quantity = 100)
        val boxes = listOf(black, differentPack, next, pink, black.copy(plan = 5), black.copy(plan = 6))
        val reference = pink.copy(plan = 7)
        val groups = missingCartonGroups(boxes, "", reference)
        assertEquals(listOf(pink, next, differentPack), groups.first().boxes)
        assertTrue(groups.first().recommended)
        assertFalse(groups.last().recommended)
        val fallback = missingCartonGroups(listOf(black, differentPack), "", reference).first()
        assertTrue(fallback.recommended)
        assertEquals(listOf(differentPack), fallback.boxes)
    }

    @Test
    fun mixedAndUnknownSkuCartonsStaySeparateAndAreNeverRecommended() {
        val mixed = pink.copy(mixed = true)
        val unknown = pink.copy(sku = "")
        val boxes = listOf(mixed, mixed.copy(plan = 2), unknown.copy(plan = 3), unknown.copy(plan = 4))
        val groups = missingCartonGroups(boxes, "", pink)
        assertEquals(boxes, groups.map { it.boxes.single() })
        assertEquals(4, groups.distinctBy { it.key }.size)
        assertTrue(groups.none { it.recommended })
        assertFalse(missingCartonGroups(listOf(next), "", mixed).single().recommended)
    }
}
