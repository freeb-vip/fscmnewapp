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

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.samples.apps.nowinandroid.fscm.data.AuthRepository
import com.google.samples.apps.nowinandroid.fscm.data.CenterLine
import com.google.samples.apps.nowinandroid.fscm.data.CenterRouteStatus
import com.google.samples.apps.nowinandroid.fscm.data.CenterRouting
import com.google.samples.apps.nowinandroid.fscm.data.shouldRefreshStoredSession
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.IOException
import java.net.InetAddress
import javax.inject.Inject

internal fun CenterRouteStatus.lastConnectedLine(): CenterLine? {
    val last = business ?: return null
    if (last.proxy || last.version != version || last.ip.isBlank() || last.actualIp.isBlank()) return null
    if (last.ip != last.actualIp) {
        // A socket can report an expanded IPv6 address for a compressed manifest literal.
        if (':' !in last.ip || ':' !in last.actualIp) return null
        val same = runCatching { InetAddress.getByName(last.ip) == InetAddress.getByName(last.actualIp) }
        if (same.getOrDefault(false).not()) return null
    }
    return lines.firstOrNull { it.host == last.host && it.ip == last.ip }
}

internal data class CenterLineSelection(
    val pending: CenterLine? = null,
    val failed: CenterLine? = null,
)

@HiltViewModel
internal class CenterRoutesViewModel @Inject constructor(
    private val routes: CenterRouting,
    private val auth: AuthRepository,
) : ViewModel() {
    val status = routes.status
    val failures = routes.failures
    private val _selection = MutableStateFlow(CenterLineSelection())
    val selection = _selection.asStateFlow()

    fun opened() {
        if (_selection.value.pending == null) _selection.value = CenterLineSelection()
        routes.refreshSoon()
    }

    fun retest() {
        if (_selection.value.pending != null || status.value.testing) return
        _selection.value = CenterLineSelection()
        routes.retest()
    }

    fun select(line: CenterLine?) {
        if (_selection.value.pending != null || status.value.manual == line) return
        _selection.value = CenterLineSelection(pending = line)
        viewModelScope.launch {
            if (line == null) {
                routes.useAutomatic()
            } else {
                val switched = try {
                    routes.selectLine(line)
                } catch (_: IOException) {
                    false
                }
                _selection.value = CenterLineSelection(failed = line.takeUnless { switched })
                if (!switched) return@launch
            }
            val session = auth.session.first()
            if (session.isOffline && shouldRefreshStoredSession(session)) auth.refreshStoredSession()
        }
    }
}
