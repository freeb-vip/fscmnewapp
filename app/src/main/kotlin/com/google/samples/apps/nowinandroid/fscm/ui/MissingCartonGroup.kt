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
import com.google.samples.apps.nowinandroid.fscm.data.parseBoxLabelQr

internal data class MissingCartonGroup(
    val key: String,
    val boxes: List<ContainerBox>,
    val recommended: Boolean,
)

private fun ContainerBox.missingGroupKey(): String {
    // Mixed cartons only expose their first SKU. Keep their physical identity.
    if (mixed || sku.isBlank()) return "box:$plan"
    return "sku:${product.length}:$product$sku"
}

private fun ContainerBox.matchesMissingQuery(term: String): Boolean =
    sku.contains(term, ignoreCase = true) || product.contains(term, ignoreCase = true) ||
        name.contains(term, ignoreCase = true) || label.contains(term, ignoreCase = true) ||
        number.contains(term, ignoreCase = true) || uid.contains(term, ignoreCase = true) ||
        supplier.contains(term, ignoreCase = true) || (supplierOrder > 0 && supplierOrder.toString().contains(term))

internal fun missingCartonGroups(
    boxes: List<ContainerBox>,
    query: String,
    reference: ContainerBox?,
): List<MissingCartonGroup> {
    val term = query.trim()
    val label = if (',' in term || '|' in term || term.startsWith("FSCMBOX:", ignoreCase = true)) {
        runCatching { parseBoxLabelQr(term).labelCode }.getOrNull()
    } else {
        null
    }
    val original = reference?.takeIf { !it.mixed && it.sku.isNotBlank() }
    fun rank(box: ContainerBox): Int =
        if (original != null && !box.mixed && original.sku == box.sku) box.priority(original) else 3

    // groupBy and stable sorts preserve the plan order when counts and priorities tie.
    return boxes.asSequence()
        .filter { term.isEmpty() || it.matchesMissingQuery(term) || (label != null && it.code.equals(label, ignoreCase = true)) }
        .groupBy { it.missingGroupKey() }
        .map { (key, rows) ->
            val ordered = if (original == null) rows else rows.sortedBy(::rank)
            MissingCartonGroup(key, ordered, recommended = rank(ordered.first()) < 3)
        }
        .sortedWith(compareBy<MissingCartonGroup> { rank(it.boxes.first()) }.thenByDescending { it.boxes.size })
}
