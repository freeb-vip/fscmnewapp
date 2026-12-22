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

import android.os.Build
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.EditText
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreInterceptKeyBeforeSoftKeyboard
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.SoftwareKeyboardControllerCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.samples.apps.nowinandroid.R
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmBrandDeep
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmBrandSoft
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmInkSoft
import com.google.samples.apps.nowinandroid.core.designsystem.theme.FscmInkStrong
import com.google.samples.apps.nowinandroid.fscm.device.usesPdaInput

@Composable
internal fun usesPdaInput(): Boolean {
    val scanner = LocalScannerManager.current?.scannerState?.collectAsStateWithLifecycle()?.value
    return scanner?.usesPdaInput(Build.MODEL) ?: Build.MODEL.equals("i6310", ignoreCase = true)
}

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
    onHardwareScan: (String) -> Unit,
    nativeField: Boolean = false,
    onCamera: () -> Unit,
) {
    val pda = broadcastMode || usesPdaInput()
    var manual by remember(title, pda) { mutableStateOf(false) }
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
        if (pda) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                Row(
                    Modifier.heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.QrCodeScanner, null, tint = FscmBrandDeep)
                    Text(title, fontWeight = FontWeight.Bold, color = FscmBrandDeep, style = MaterialTheme.typography.bodyLarge)
                }
                if (!broadcastMode) {
                    // Keep a real input connection for scanner firmware, outside the touch UI.
                    HardwareScanField(title, !loading, Modifier.size(1.dp).alpha(0f), onHardwareScan, null, hidden = true)
                } else {
                    LaunchedEffect(Unit) { keyboard?.hide() }
                }
            }
        } else if (!manual && nativeField) {
            HardwareScanField(
                title = title,
                enabled = !loading,
                modifier = Modifier.weight(1f).heightIn(min = 56.dp).border(2.dp, FscmBrandDeep, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp),
                onScan = onHardwareScan,
                onManual = if (cameraLabel == null) ({ manual = true }) else null,
            )
        } else {
            LaunchedEffect(title, loading, manual) {
                if (!loading) {
                    focus.requestFocus()
                    if (manual) keyboard?.show()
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

// The i6310 writes decoded text through Android's input connection. A read-only
// field drops those scans. Prevent the IME at the editor, before it can open.
@Composable
private fun HardwareScanField(
    title: String,
    enabled: Boolean,
    modifier: Modifier,
    onScan: (String) -> Unit,
    onManual: (() -> Unit)?,
    hidden: Boolean = false,
) {
    val submit by rememberUpdatedState(onScan)
    val manual by rememberUpdatedState(onManual)
    // A previous editor may finish opening its keyboard after this scanner got focus.
    // Hide it only while the hardware field is attached, never during manual entry.
    val view = LocalView.current
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    LaunchedEffect(view, enabled, keyboardVisible) {
        if (enabled && (hidden || keyboardVisible)) SoftwareKeyboardControllerCompat(view).hide()
    }
    AndroidView(
        modifier = modifier,
        factory = { context ->
            object : EditText(context) {
                private val send = Runnable { submitCode() }

                private fun submitCode() {
                    removeCallbacks(send)
                    val code = text.toString().cleanScanInput()
                    text.clear()
                    if (isEnabled && hasFocus() && code.isNotEmpty()) submit(code)
                }

                init {
                    background = null
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, 0, 0, 0)
                    setSingleLine()
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                    imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                    showSoftInputOnFocus = false
                    isCursorVisible = false
                    isLongClickable = false
                    isSaveEnabled = false
                    setTextColor(FscmInkStrong.toArgb())
                    setHintTextColor(FscmInkSoft.toArgb())
                    textSize = 16f
                    if (hidden) {
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        isClickable = false
                        isFocusableInTouchMode = true
                    } else {
                        setOnClickListener { manual?.invoke() }
                    }
                    setOnEditorActionListener { _, _, event ->
                        if (event == null || event.action == KeyEvent.ACTION_DOWN) submitCode()
                        true
                    }
                    doAfterTextChanged { edited ->
                        removeCallbacks(send)
                        if (!edited.isNullOrEmpty()) {
                            // Also handle scanners without a terminator. A suffix flushes immediately.
                            if (edited.toString().hasScanTerminator()) post(send) else postDelayed(send, 90L)
                        }
                    }
                }

                override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
                    val connection = super.onCreateInputConnection(outAttrs)
                    // Accept direct scanner commits, but do not let a language IME compose barcode keys.
                    outAttrs.inputType = InputType.TYPE_NULL
                    return connection
                }

                private fun scannerKey(event: KeyEvent): Boolean {
                    if (!isEnabled || event.isCtrlPressed || event.isAltPressed || event.isMetaPressed) return false
                    val terminator = when (event.keyCode) {
                        KeyEvent.KEYCODE_TAB, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> true
                        else -> false
                    }
                    val char = event.unicodeChar
                    if (!terminator && char !in 32..126) return false
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                        if (terminator) submitCode() else text.append(char.toChar())
                    }
                    return true
                }

                override fun dispatchKeyEventPreIme(event: KeyEvent): Boolean =
                    scannerKey(event) || super.dispatchKeyEventPreIme(event)

                override fun dispatchKeyEvent(event: KeyEvent): Boolean =
                    scannerKey(event) || super.dispatchKeyEvent(event)

                override fun onDetachedFromWindow() {
                    removeCallbacks(send)
                    super.onDetachedFromWindow()
                }
            }
        },
        update = { field ->
            field.hint = if (hidden) null else title
            field.isEnabled = enabled
            if (!enabled) {
                field.text.clear()
                field.clearFocus()
            } else if (!field.hasFocus()) {
                field.post { if (field.isAttachedToWindow && field.isEnabled) field.requestFocus() }
            }
        },
    )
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
