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
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EdgePrintTargetsTest {
    private val label = EdgePrintTemplate(code = "label", printerName = "Zebra", available = true)
    private val box = label.copy(type = "manufacturer_box_mark", code = "box", widthMM = 100.0, heightMM = 150.0, orientation = "portrait")
    private val inventory = EdgePrintInventory(
        printers = listOf(EdgePrinter("Zebra")),
        templates = listOf(label, label.copy(code = "small"), label.copy(code = "other", printerName = "Desk"), box),
    )
    private val a = EdgeNode(id = 1, nodeId = "north", status = "online", printInventory = inventory)
    private val b = a.copy(id = 2, nodeId = "south")
    private val nodes = listOf(EdgePrintNodeStatus(b, true), EdgePrintNodeStatus(a, false))
    private val prefs = EdgePrintPreferences(
        defaultEdgePrintNodeId = a.id,
        defaultNodeKey = a.nodeId,
        defaultSkuPrintTemplateCode = "small",
        defaultBoxMarkPrintTemplateCode = "box",
    )

    @Test
    fun preferredTemplateComesFirstAndSurvivesDiscoveryIdChange() {
        val found = prefs.printTargets(nodes)
        assertEquals("small", found.first().template.code)
        assertEquals(a, prefs.preferredTarget(found)?.node)
        val discovered = listOf(EdgePrintNodeStatus(a.copy(id = -1), true))
        assertEquals(-1L, prefs.preferredTarget(prefs.printTargets(discovered))?.node?.id)
        assertEquals(a, prefs.preferredTarget(prefs.printTargets(nodes, true), true)?.node)
        assertNull(prefs.preferredTarget(prefs.printTargets(nodes.take(1))))
    }

    @Test
    fun hiddenPrinterRemovesEveryLinkedTemplateOnItsOwnNodeOnly() {
        val filtered = prefs.withPrinterExcluded(a, " zebra ", true)
        val labels = filtered.printTargets(nodes)
        assertEquals(listOf("other"), labels.filter { it.node == a }.map { it.template.code })
        assertEquals(3, labels.count { it.node == b })
        assertEquals(b, filtered.printTargets(nodes, true).single().node)
        assertFalse(filtered.allows(a.copy(id = -23), "ZEBRA"))
        assertTrue(filtered.allows(b, "Zebra"))
        assertNull(filtered.preferredTarget(labels))
        assertEquals("", filtered.defaultSkuPrintTemplateCode)
        assertEquals("", filtered.defaultBoxMarkPrintTemplateCode)
        assertEquals(prefs.printTargets(nodes).size, filtered.withPrinterExcluded(a, "Zebra", false).printTargets(nodes).size)
    }

    @Test
    fun hiddenNodeClearsDefaultAndRestoringKeepsIndividualFilters() {
        val hidden = prefs.withPrinterExcluded(a, "Desk", true).withNodeExcluded(a, true)
        assertNull(hidden.defaultEdgePrintNodeId)
        assertFalse(hidden.isDefault(a))
        assertTrue(hidden.printTargets(nodes).all { it.node == b })
        assertTrue(hidden.printTargets(nodes, true).all { it.node == b })
        val restored = hidden.withNodeExcluded(a, false)
        assertFalse(restored.allows(a, "Desk"))
        assertTrue(restored.allows(a, "Zebra"))
    }

    @Test
    fun hiddenPrintersRemainManageableEvenWhenOffline() {
        assertEquals(listOf("Desk", "Zebra"), prefs.printerNames(a))
        val offline = a.copy(printInventory = EdgePrintInventory())
        val hidden = prefs.withPrinterExcluded(a, "Desk", true)
        assertEquals(listOf("Desk"), hidden.printerNames(offline))
        assertTrue(hidden.withPrinterExcluded(offline, "Desk", false).allows(a, "Desk"))
    }

    @Test
    fun multiplePrintersRequireAnExplicitTemplateBeforeQuickPrinting() {
        val settings = prefs.copy(defaultSkuPrintTemplateCode = "")
        assertNull(settings.preferredTarget(settings.printTargets(nodes)))
        assertEquals("box", settings.preferredTarget(settings.printTargets(nodes, true), true)?.template?.code)
    }

    @Test
    fun emptyListNeverFallsBackToHiddenNodes() {
        val hidden = prefs.withNodeExcluded(a, true).withNodeExcluded(b, true)
        assertTrue(hidden.printTargets(nodes).isEmpty())
        assertTrue(hidden.printTargets(nodes, true).isEmpty())
        assertFalse(hidden.allows(a, "Zebra"))
        assertFalse(hidden.allows(b, "Desk"))
    }
}
