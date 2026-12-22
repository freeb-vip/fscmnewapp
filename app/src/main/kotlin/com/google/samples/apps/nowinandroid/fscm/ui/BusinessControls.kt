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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.google.samples.apps.nowinandroid.R
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmBrandDeep
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmBrandSoft
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmInkSoft
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmInkStrong
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmStrokeSoft
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmSurfaceRaised

@Composable
internal fun BusinessSearchField(
    value: String,
    hint: String,
    onChange: (String) -> Unit,
    onSearch: () -> Unit,
    modifier: Modifier = Modifier,
    onClear: (() -> Unit)? = null,
    onFilter: (() -> Unit)? = null,
    filtered: Boolean = false,
    showKeyboardOnFocus: Boolean = true,
    enabled: Boolean = true,
) {
    val focus = LocalFocusManager.current
    val submit = {
        focus.clearFocus()
        onSearch()
    }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            enabled = enabled,
            modifier = Modifier.weight(1f),
            placeholder = { Text(hint, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = {
                IconButton(onClick = submit, enabled = enabled) {
                    Icon(Icons.Rounded.Search, stringResource(R.string.common_search), tint = FscmBrandDeep)
                }
            },
            trailingIcon = if (onClear != null && (value.isNotEmpty() || filtered)) {
                {
                    IconButton(enabled = enabled, onClick = {
                        focus.clearFocus()
                        onClear()
                    }) { Icon(Icons.Rounded.Close, stringResource(R.string.oe_clear)) }
                }
            } else {
                null
            },
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                unfocusedContainerColor = FscmSurfaceRaised,
                focusedContainerColor = FscmSurfaceRaised,
                unfocusedBorderColor = FscmStrokeSoft,
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, showKeyboardOnFocus = showKeyboardOnFocus),
            keyboardActions = KeyboardActions(onSearch = { submit() }),
        )
        if (onFilter != null) {
            IconButton(
                enabled = enabled,
                onClick = {
                    focus.clearFocus()
                    onFilter()
                },
                modifier = Modifier.padding(start = 6.dp).size(48.dp).background(if (filtered) FscmBrandSoft else FscmSurfaceRaised, RoundedCornerShape(14.dp)),
            ) {
                Icon(Icons.Rounded.FilterList, stringResource(R.string.oe_advanced_filters), tint = if (filtered) FscmBrandDeep else FscmInkStrong)
            }
        }
    }
}

@Composable
internal fun BusinessFooter(content: @Composable ColumnScope.() -> Unit) {
    Surface(color = FscmSurfaceRaised, modifier = Modifier.fillMaxWidth()) {
        Column {
            HorizontalDivider(color = FscmStrokeSoft)
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                content = content,
            )
        }
    }
}

@Composable
internal fun BusinessEmpty(text: String, retry: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(if (retry == null) Icons.Outlined.Inventory2 else Icons.Rounded.Refresh, null, tint = FscmBrandDeep, modifier = Modifier.size(48.dp).background(FscmBrandSoft, CircleShape).padding(12.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, color = FscmInkSoft)
        if (retry != null) OutlinedButton(onClick = retry) { Text(stringResource(R.string.oe_retry)) }
    }
}
