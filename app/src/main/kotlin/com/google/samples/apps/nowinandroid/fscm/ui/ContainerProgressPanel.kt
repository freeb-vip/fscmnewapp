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

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.google.samples.apps.nowinandroid.R
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmBrandDeep
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmBrandSoft
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmInkSoft
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmInkStrong
import com.google.samples.apps.nowinandroid.fscm.ui.components.FscmCard

@Composable
internal fun ContainerProgressPanel(
    planned: Int,
    progress: ContainerProgress,
    onMissing: () -> Unit,
    onExceptions: () -> Unit,
) {
    FscmCard(Modifier.fillMaxWidth(), padding = 8) {
        Layout(
            content = {
                CartonStat(stringResource(R.string.cw_stat_planned), planned, "cw_stat_planned")
                CartonStat(stringResource(R.string.cw_stat_collected), progress.collected.size, "cw_stat_collected")
                CartonStat(stringResource(R.string.cw_stat_missing), progress.missing.size, "cw_stat_missing", onMissing)
                CartonStat(stringResource(R.string.cw_stat_extra), progress.extra.size, "cw_stat_extra")
            },
            modifier = Modifier.fillMaxWidth(),
        ) { cells, constraints ->
            // Measure the localized labels, counts and chevron together, including font scaling.
            val quarter = constraints.maxWidth / 4
            val columns = if (quarter < 48.dp.roundToPx() || cells.any { it.maxIntrinsicWidth(Constraints.Infinity) > quarter }) 2 else 4
            val width = constraints.maxWidth / columns
            val items = cells.map { it.measure(Constraints.fixedWidth(width)) }
            val height = items.maxOf { it.height }
            layout(constraints.maxWidth, height * (items.size / columns)) {
                items.forEachIndexed { index, item ->
                    item.placeRelative(index % columns * width, index / columns * height + (height - item.height) / 2)
                }
            }
        }
        if (progress.exceptions.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onExceptions).heightIn(min = 48.dp).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.cw_exception_count, progress.exceptions.size), style = MaterialTheme.typography.bodyMedium, color = FscmInkSoft)
                Icon(Icons.Rounded.ChevronRight, null, tint = FscmInkSoft, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun CartonStat(label: String, count: Int, tag: String, onClick: (() -> Unit)? = null) {
    val cell = Modifier.testTag(tag)
    val target = if (onClick == null) {
        cell.semantics(mergeDescendants = true) {}
    } else {
        cell.clip(RoundedCornerShape(10.dp)).background(FscmBrandSoft).clickable(role = Role.Button, onClick = onClick)
    }
    Column(
        modifier = target.heightIn(min = 48.dp).padding(vertical = 4.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            label,
            color = if (onClick == null) FscmInkSoft else FscmBrandDeep,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                count.toString(),
                color = if (onClick == null) FscmInkStrong else FscmBrandDeep,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            if (onClick != null) Icon(Icons.Rounded.ChevronRight, null, tint = FscmBrandDeep, modifier = Modifier.size(18.dp))
        }
    }
}
