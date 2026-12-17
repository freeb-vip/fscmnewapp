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

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.dp
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmBrandDeep
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmBrandSoft
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmDangerInk
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmInkSoft
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmInkStrong
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmStrokeSoft
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmSurfaceRaised
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmWarning
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmWarningInk

@Composable
internal fun CartonPhotoGuide(reason: String, first: Boolean) {
    Canvas(Modifier.fillMaxWidth().height(150.dp).background(FscmBrandSoft, RoundedCornerShape(12.dp))) {
        val pair = reason == "duplicate"
        val width = if (pair) 270f else 138f
        val zoom = minOf(size.width / width, size.height / 124f)
        withTransform({
            translate(center.x - width * zoom / 2, center.y - 62 * zoom)
            scale(zoom, zoom, Offset.Zero)
        }) {
            carton(active = !pair || first, damaged = reason == "damaged")
            if (pair) translate(left = 132f) { carton(active = !first, damaged = false) }
        }
    }
}

// The frame moves to the second physical carton while the printed label stays the same.
private fun DrawScope.carton(active: Boolean, damaged: Boolean) {
    val face = if (active) FscmWarning else FscmStrokeSoft
    val side = if (active) FscmWarningInk else FscmInkSoft
    val ink = if (active) FscmInkStrong else FscmInkSoft
    drawRect(face, Offset(16f, 38f), Size(86f, 68f))
    drawPath(
        Path().apply {
            moveTo(16f, 38f)
            lineTo(37f, 19f)
            lineTo(123f, 19f)
            lineTo(102f, 38f)
            close()
        },
        face.copy(alpha = 0.55f),
    )
    drawPath(
        Path().apply {
            moveTo(102f, 38f)
            lineTo(123f, 19f)
            lineTo(123f, 87f)
            lineTo(102f, 106f)
            close()
        },
        side.copy(alpha = 0.85f),
    )
    drawPath(
        Path().apply {
            moveTo(79f, 19f)
            lineTo(58f, 38f)
            lineTo(58f, 50f)
        },
        side.copy(alpha = 0.45f),
        style = Stroke(13f),
    )
    drawRect(FscmSurfaceRaised, Offset(30f, 57f), Size(58f, 38f))
    var x = 35f
    for (w in listOf(2, 4, 1, 3, 2, 1, 4, 2, 3, 1, 3)) {
        drawRect(ink, Offset(x, 63f), Size(w.toFloat(), 19f))
        x += w + 2f
    }
    drawRect(ink.copy(alpha = 0.55f), Offset(35f, 86f), Size(31f, 3f))
    if (damaged) {
        val tear = Path().apply {
            moveTo(65f, 54f)
            lineTo(51f, 72f)
            lineTo(65f, 76f)
            lineTo(50f, 98f)
        }
        drawPath(tear, FscmSurfaceRaised, style = Stroke(8f))
        drawPath(tear, FscmDangerInk, style = Stroke(3f))
    }
    if (active) {
        for (left in listOf(true, false)) {
            for (top in listOf(true, false)) {
                val corner = Offset(if (left) 7f else 131f, if (top) 9f else 115f)
                drawLine(FscmBrandDeep, corner, corner + Offset(if (left) 18f else -18f, 0f), 4f)
                drawLine(FscmBrandDeep, corner, corner + Offset(0f, if (top) 18f else -18f), 4f)
            }
        }
    }
}
