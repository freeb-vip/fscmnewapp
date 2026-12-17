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

import android.graphics.Rect
import android.os.SystemClock
import android.view.ViewTreeObserver
import android.view.inputmethod.InputMethodManager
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreInterceptKeyBeforeSoftKeyboard
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.google.samples.apps.nowinandroid.R
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmBrandDeep
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmBrandSoft
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmInkSoft

internal fun Modifier.blockScanSuffix() = onPreviewKeyEvent {
    it.key == Key.Enter || it.key == Key.NumPadEnter || it.key == Key.Tab
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun PdaScanInput(
    title: String,
    value: String,
    loading: Boolean,
    broadcastMode: Boolean,
    onValueChange: (String) -> Unit,
    onSubmit: () -> Unit,
    cameraLabel: String? = null,
    onCamera: () -> Unit,
) {
    var manual by remember(title, broadcastMode) { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    // A keyboard wedge can deliver several keys before Compose renders the new field value.
    val wedge = remember(title, loading, manual) { StringBuilder(value) }
    // InputDispatcher can deliver buffered keys after a disabled field regains focus.
    // KeyEvent.eventTime and uptimeMillis use the same monotonic clock.
    val acceptFrom = remember(title, loading, manual) { SystemClock.uptimeMillis() }
    val submit = {
        wedge.clear()
        keyboard?.hide()
        onSubmit()
        manual = false
    }
    // Consume scanner keystrokes before the software keyboard can intercept a prefix.
    val acceptKey: (androidx.compose.ui.input.key.KeyEvent) -> Boolean = { event ->
        val key = event.nativeKeyEvent
        val charCode = key.unicodeChar
        val terminator = event.key == Key.Tab || event.key == Key.Enter || event.key == Key.NumPadEnter
        when {
            (terminator || charCode in 32..126) && key.eventTime in 1L until acceptFrom -> true
            terminator -> {
                if (event.type == KeyEventType.KeyDown && !loading && key.repeatCount == 0) submit()
                true
            }
            !manual && !key.isCtrlPressed && !key.isAltPressed && !key.isMetaPressed &&
                key.flags and android.view.KeyEvent.FLAG_SOFT_KEYBOARD == 0 && charCode in 32..126 -> {
                if (event.type == KeyEventType.KeyDown && !loading) {
                    onValueChange(wedge.append(charCode.toChar()).toString())
                }
                true
            }
            else -> false
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (broadcastMode && !manual) {
            Row(
                Modifier.weight(1f).background(FscmBrandSoft, RoundedCornerShape(12.dp)).clickable(enabled = !loading) { manual = true }.heightIn(min = 56.dp).padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Rounded.QrCodeScanner, null, tint = FscmBrandDeep)
                Column(Modifier.weight(1f)) {
                    Text(title, fontWeight = FontWeight.Bold, color = FscmBrandDeep, style = MaterialTheme.typography.bodyMedium)
                    Text(stringResource(R.string.inbound_manual), style = MaterialTheme.typography.labelMedium, color = FscmInkSoft)
                }
                Icon(Icons.Rounded.Keyboard, null, tint = FscmBrandDeep)
            }
        } else {
            LaunchedEffect(title, loading, manual) {
                if (!loading) {
                    focus.requestFocus()
                    if (manual) keyboard?.show()
                }
            }
            if (!loading && !manual && cameraLabel != null) {
                // API 25 keyboard wedges need an editable field. Dismiss the first IME
                // layout without closing the input connection or suppressing hardware keys.
                val view = LocalView.current
                DisposableEffect(view, title) {
                    val frame = Rect()
                    val listener = object : ViewTreeObserver.OnGlobalLayoutListener {
                        override fun onGlobalLayout() {
                            view.getWindowVisibleDisplayFrame(frame)
                            val height = view.rootView.height
                            if (height > 0 && frame.bottom < height * 0.8f) {
                                view.viewTreeObserver.removeOnGlobalLayoutListener(this)
                                view.context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(view.windowToken, 0)
                            }
                        }
                    }
                    view.viewTreeObserver.addOnGlobalLayoutListener(listener)
                    onDispose { view.viewTreeObserver.removeOnGlobalLayoutListener(listener) }
                }
            }
            OutlinedTextField(
                value = value,
                onValueChange = { edited ->
                    wedge.clear().append(edited)
                    onValueChange(edited)
                },
                modifier = Modifier.weight(1f).focusRequester(focus)
                    .onPreInterceptKeyBeforeSoftKeyboard(acceptKey)
                    .onPreviewKeyEvent(acceptKey),
                placeholder = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                singleLine = true,
                enabled = !loading,
                shape = RoundedCornerShape(12.dp),
                trailingIcon = {
                    if (value.isNotBlank()) {
                        IconButton(onClick = submit, enabled = !loading) {
                            Icon(Icons.Rounded.CheckCircle, stringResource(R.string.common_confirm), tint = FscmBrandDeep)
                        }
                    } else if (manual) {
                        IconButton(onClick = {
                            manual = false
                            keyboard?.hide()
                        }) {
                            Icon(Icons.Rounded.Close, stringResource(R.string.common_cancel))
                        }
                    } else {
                        Icon(Icons.Rounded.QrCodeScanner, null, tint = FscmBrandDeep)
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done, showKeyboardOnFocus = manual),
                keyboardActions = KeyboardActions(onDone = { submit() }),
            )
        }
        val scanWithCamera = {
            keyboard?.hide()
            onCamera()
        }
        if (cameraLabel != null) {
            OutlinedButton(
                onClick = scanWithCamera,
                enabled = !loading,
                modifier = Modifier.weight(0.9f).heightIn(min = 56.dp),
                shape = RoundedCornerShape(12.dp),
            ) {
                Icon(Icons.Rounded.CameraAlt, stringResource(R.string.inbound_camera_scan))
                Text(cameraLabel, Modifier.padding(start = 6.dp), fontWeight = FontWeight.Bold)
            }
        } else {
            IconButton(
                onClick = scanWithCamera,
                enabled = !loading,
                modifier = Modifier.size(56.dp).background(FscmBrandSoft, RoundedCornerShape(12.dp)),
            ) {
                Icon(Icons.Rounded.CameraAlt, stringResource(R.string.inbound_camera_scan), tint = FscmBrandDeep)
            }
        }
    }
}

internal fun handleInboundKeyboardInput(buffer: MutableState<String>, value: String, submit: Boolean, scan: (String) -> Unit) {
    if (submit) {
        buffer.value = ""
        val code = value.cleanScanInput()
        if (code.isNotEmpty()) scan(code)
    } else {
        buffer.value = value
    }
}

internal fun String.hasScanTerminator(): Boolean = contains('\n') || contains('\r') || contains('\t')

internal fun String.cleanScanInput(): String = trim { it.isWhitespace() || it == '\u0000' || it == '\uFEFF' }
