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

import com.google.samples.apps.nowinandroid.core.model.data.EdgePrintPreferences

// A discovered node can gain a center ID later. Its edge identity remains the same.
internal val EdgeNode.printKey: String
    get() = nodeId.trim().ifBlank { "id:$id" }

private val EdgeNode.printerPrefix: String
    get() = "${printKey.length}:$printKey:"

internal fun EdgePrintPreferences.isDefault(node: EdgeNode): Boolean =
    if (defaultNodeKey.isNotBlank()) defaultNodeKey == node.printKey else defaultEdgePrintNodeId == node.id

internal fun EdgePrintPreferences.excludesPrinter(node: EdgeNode, name: String): Boolean =
    excludedPrinters.any { it.startsWith(node.printerPrefix) && it.removePrefix(node.printerPrefix).equals(name.trim(), ignoreCase = true) }

internal fun EdgePrintPreferences.printerNames(node: EdgeNode): List<String> =
    (
        node.printInventory.printers.map { it.name } +
            node.printInventory.templates.map { it.printerName } +
            excludedPrinters.filter { it.startsWith(node.printerPrefix) }.map { it.removePrefix(node.printerPrefix) }
        )
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinctBy { it.lowercase() }
        .sortedWith(String.CASE_INSENSITIVE_ORDER)

internal fun EdgePrintPreferences.withNodeExcluded(node: EdgeNode, excluded: Boolean): EdgePrintPreferences {
    val updated = copy(excludedNodes = if (excluded) excludedNodes + node.printKey else excludedNodes - node.printKey)
    if (!excluded || !isDefault(node)) return updated
    return updated.copy(defaultNodeKey = "", defaultEdgePrintNodeId = null, defaultSkuPrintTemplateCode = "", defaultBoxMarkPrintTemplateCode = "")
}

internal fun EdgePrintPreferences.withPrinterExcluded(node: EdgeNode, name: String, excluded: Boolean): EdgePrintPreferences {
    val key = node.printerPrefix + name.trim()
    val updated = copy(
        excludedPrinters = if (excluded) {
            excludedPrinters + key
        } else {
            excludedPrinters.filterNot { it.startsWith(node.printerPrefix) && it.equals(key, ignoreCase = true) }.toSet()
        },
    )
    if (!excluded || !isDefault(node)) return updated
    val codes = node.printInventory.templates.filter { it.printerName.trim().equals(name.trim(), ignoreCase = true) }.map { it.code }
    return updated.copy(
        defaultSkuPrintTemplateCode = defaultSkuPrintTemplateCode.takeUnless { it in codes }.orEmpty(),
        defaultBoxMarkPrintTemplateCode = defaultBoxMarkPrintTemplateCode.takeUnless { it in codes }.orEmpty(),
    )
}

internal fun EdgePrintPreferences.allows(node: EdgeNode, printer: String): Boolean =
    node.printKey !in excludedNodes && printer.isNotBlank() && !excludesPrinter(node, printer)

internal fun EdgePrintPreferences.printTargets(
    nodes: List<EdgePrintNodeStatus>,
    boxMarks: Boolean = false,
): List<EdgePrintNodeOption> {
    val code = if (boxMarks) defaultBoxMarkPrintTemplateCode else defaultSkuPrintTemplateCode
    return nodes.flatMap { status ->
        val node = status.node
        node.printInventory.templates.filter { template ->
            allows(node, template.printerName) && if (boxMarks) {
                (status.localReachable || node.status == "online") && template.isAvailableBoxMarkTemplate()
            } else {
                template.isLabelTemplate() && template.available
            }
        }.map { EdgePrintNodeOption(node, it, status.localReachable) }
    }.sortedWith(
        compareByDescending<EdgePrintNodeOption> { isDefault(it.node) }
            .thenByDescending { isDefault(it.node) && it.template.code == code },
    )
}

internal fun EdgePrintPreferences.preferredTarget(
    options: List<EdgePrintNodeOption>,
    boxMarks: Boolean = false,
): EdgePrintNodeOption? {
    val code = if (boxMarks) defaultBoxMarkPrintTemplateCode else defaultSkuPrintTemplateCode
    val candidates = options.filter { isDefault(it.node) && allows(it.node, it.template.printerName) }
    if (code.isNotBlank()) return candidates.firstOrNull { it.template.code == code }
    // Never redirect a quick print to another printer after the preferred one was hidden.
    val first = candidates.firstOrNull() ?: return null
    if (candidates.any { !it.template.printerName.trim().equals(first.template.printerName.trim(), ignoreCase = true) }) return null
    return first.takeUnless { excludedPrinters.any { key -> key.startsWith(first.node.printerPrefix) } }
}

internal class PrintTargetExcludedException : IllegalStateException()
