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

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// Match Go FieldBox field order, omitted timestamps and HTML escaping. The flags
// are always neutral. Any encoding difference becomes a cache miss on the server.
@Serializable
private data class SharedBox(
    val box_plan_id: Long,
    val box_uid: String,
    val box_no: String,
    val label_code: String,
    val sku_code: String,
    val product_code: String,
    val product_name: String,
    val quantity: Int,
    val is_mixed: Boolean,
    val supplier_order_id: Long,
    val supplier_code: String,
    val location_code: String,
    val operator: String,
    val scanned_at: String? = null,
    val planned: Boolean,
    val in_container: Boolean,
    val eligible: Boolean,
    val exception_eligible: Boolean,
    val received: Boolean,
    val received_here: Boolean,
    val unplanned: Boolean,
    val reason: String,
)

internal fun sharedBoxContent(rows: List<ContainerBox>): String = Json.encodeToString(
    rows.map { box ->
        SharedBox(
            box.plan, box.uid, box.number, box.label, box.sku, box.product, box.name,
            box.quantity, box.mixed, box.supplierOrder, box.supplier, box.location,
            box.operator, box.scannedAt.ifEmpty { null },
            planned = false, in_container = false, eligible = false, exception_eligible = false,
            received = false, received_here = false, unplanned = false, reason = box.reason,
        )
    },
).replace("&", "\\u0026").replace("<", "\\u003c").replace(">", "\\u003e")
    .replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")
