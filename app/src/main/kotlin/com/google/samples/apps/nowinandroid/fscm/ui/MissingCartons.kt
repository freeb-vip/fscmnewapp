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

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.google.samples.apps.nowinandroid.R
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmBrandDeep
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmBrandSoft
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmInkSoft
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmSurfaceRaised
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmWarningInk
import com.google.samples.apps.nowinandroid.fscm.data.ContainerBox
import com.google.samples.apps.nowinandroid.fscm.data.ContainerDraft
import com.google.samples.apps.nowinandroid.fscm.ui.components.FscmCard

@Composable
internal fun MissingCartons(
    state: ContainerWorkState,
    vm: ContainerWorkViewModel,
    search: String?,
    onSearch: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val missing = state.progress.missing
    val reference = state.reference
    val original = reference?.let { state.catalog?.plans?.get(it.plan) }
    val groups = remember(missing, search, original) { missingCartonGroups(missing, search.orEmpty(), original) }
    val list = rememberLazyListState()
    var expanded by rememberSaveable(state.run?.id, reference?.id, search) {
        mutableStateOf(groups.firstOrNull { it.recommended }?.key)
    }
    LaunchedEffect(search, state.error) { list.scrollToItem(0) }
    val keyboard = LocalSoftwareKeyboardController.current
    val back = {
        keyboard?.hide()
        vm.tab(ContainerTab.Scan)
    }
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = back) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back)) }
            Text(
                stringResource(R.string.cw_missing_title, missing.size),
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            TextButton(onClick = back) { Text(stringResource(R.string.cw_back_scan)) }
        }
        InboundSearch(search, onSearch, stringResource(R.string.cw_search_hint))
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            state = list,
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            state.error?.let { error -> item { Text(error.resolve(), color = FscmWarningInk) } }
            if (state.run?.draft != null) {
                item { DraftNotice(state, vm) }
            }
            if (groups.isEmpty()) {
                item { Text(stringResource(if (missing.isEmpty()) R.string.cw_all_collected else R.string.cw_no_data), color = FscmInkSoft) }
            }
            groups.forEach { group ->
                val open = group.key == expanded
                item(key = group.key) {
                    GroupHeading(group, open) {
                        keyboard?.hide()
                        expanded = if (open) null else group.key
                    }
                }
                // Keep expanded rows lazy even when a single SKU spans hundreds of cartons.
                if (open) {
                    items(group.boxes, key = { "detail-${it.plan}" }) { box ->
                        MissingCartonLine(box, state.run?.draft != null) {
                            keyboard?.hide()
                            if (state.run?.draft != null) {
                                vm.edit(true)
                            } else {
                                vm.draft(ContainerDraft(box.plan, "", reference?.raw.orEmpty(), reference?.id.orEmpty()))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun InboundSearch(search: String?, onSearch: (String?) -> Unit, hint: String) {
    val keyboard = LocalSoftwareKeyboardController.current
    if (search == null) {
        // A button cannot steal the scanner focus while browsing.
        FscmCard(Modifier.fillMaxWidth().padding(horizontal = 12.dp), padding = 0, onClick = { onSearch("") }) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.Search, null, tint = FscmInkSoft)
                Text(hint, color = FscmInkSoft)
            }
        }
    } else {
        val focus = remember { FocusRequester() }
        LaunchedEffect(focus) { focus.requestFocus() }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = search,
                onValueChange = { onSearch(it.trimEnd('\r', '\n', '\t')) },
                label = { Text(stringResource(R.string.cw_search_active)) },
                placeholder = { Text(hint) },
                modifier = Modifier.weight(1f).focusRequester(focus),
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
            )
            TextButton(onClick = {
                keyboard?.hide()
                onSearch(null)
            }) { Text(stringResource(R.string.cw_end_search)) }
        }
    }
}

@Composable
private fun GroupHeading(group: MissingCartonGroup, expanded: Boolean, onClick: () -> Unit) {
    val first = group.boxes.first()
    val title = if (first.mixed) stringResource(R.string.collection_mixed) else first.sku.ifBlank { first.name.ifBlank { first.product } }
    val description = if (first.mixed || first.sku.isBlank()) first.code else first.name.ifBlank { first.product }
    FscmCard(Modifier.fillMaxWidth(), padding = 0, containerColor = if (expanded) FscmBrandSoft else FscmSurfaceRaised) {
        Row(
            Modifier.fillMaxWidth()
                .clickable(role = Role.Button, onClick = onClick).heightIn(min = 64.dp).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                if (title.isNotBlank()) Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (description.isNotBlank()) Text(description, color = FscmInkSoft, style = MaterialTheme.typography.bodyMedium)
            }
            Text(stringResource(R.string.cw_group_count, group.boxes.size), color = FscmBrandDeep, fontWeight = FontWeight.Bold)
            Icon(if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, null, tint = FscmBrandDeep)
        }
    }
}

@Composable
private fun MissingCartonLine(box: ContainerBox, hasDraft: Boolean, onException: () -> Unit) {
    val unavailable = when {
        box.received -> R.string.cw_already_received
        !box.inContainer -> R.string.cw_other_container
        !box.eligible -> R.string.cw_not_eligible
        !box.exceptionEligible -> R.string.cw_not_exception
        else -> null
    }
    FscmCard(Modifier.fillMaxWidth().padding(start = 12.dp), padding = 10) {
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Column(Modifier.padding(end = 8.dp)) {
                Text(box.code, fontWeight = FontWeight.Bold)
                val supplier = box.supplier.ifBlank { box.supplierOrder.takeIf { it > 0 }?.toString().orEmpty() }
                val pieces = if (box.quantity > 0) stringResource(R.string.cw_pieces, box.quantity) else ""
                Text(listOf(supplier, pieces).filter(String::isNotBlank).joinToString(" · "), color = FscmInkSoft, style = MaterialTheme.typography.bodyMedium)
            }
            if (unavailable == null) {
                FilledTonalButton(onClick = onException, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(if (hasDraft) R.string.cw_resume else R.string.cw_exception))
                }
            } else {
                Text(stringResource(unavailable), color = FscmWarningInk)
            }
        }
    }
}
