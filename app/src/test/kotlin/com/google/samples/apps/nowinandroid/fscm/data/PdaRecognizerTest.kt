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

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PdaRecognizerTest {
    @Test
    fun normalizesAndUsesNamespaceRulesBeforeGenericFallback() {
        val rules = listOf(PdaRule("custom_1", "^WH-[0-9]+$", "order"), PdaRule("custom_2", "^ZZ", "consolidation"))
        val matcher = PdaRecognizer(rules)
        assertEquals("TH123456789012", matcher.number(" th123456789012\r\n"))
        assertEquals("WH-42", matcher.number("wh-42"))
        assertEquals("261127ABCD1234", matcher.number("261127abcd1234"))
        assertNull(matcher.number("ZZ123456789012"))
        assertNull(matcher.number("CO-20261127-123"))
        assertNull(matcher.number("unknown"))
    }
}
