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

package com.google.samples.apps.nowinandroid

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.google.samples.apps.nowinandroid.core.data.repository.UserDataRepository
import com.google.samples.apps.nowinandroid.fscm.data.CentralReceivingSyncScheduler
import com.google.samples.apps.nowinandroid.fscm.data.LocalInboundSyncScheduler
import com.google.samples.apps.nowinandroid.fscm.data.LocalReceivingSyncScheduler
import com.google.samples.apps.nowinandroid.fscm.data.OfflineSyncScheduler
import com.google.samples.apps.nowinandroid.fscm.data.ProductCaptureRepository
import com.google.samples.apps.nowinandroid.fscm.ui.AppLanguage
import com.google.samples.apps.nowinandroid.fscm.ui.setAppLanguage
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import javax.inject.Inject

@HiltAndroidApp
class FscmApplication : Application(), ImageLoaderFactory, Configuration.Provider {
    @Inject
    lateinit var imageLoader: dagger.Lazy<ImageLoader>

    @Inject
    lateinit var centerRouting: com.google.samples.apps.nowinandroid.fscm.data.CenterRouting

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var userDataRepository: UserDataRepository

    @Inject
    lateinit var localReceivingSyncScheduler: LocalReceivingSyncScheduler

    @Inject
    lateinit var localInboundSyncScheduler: LocalInboundSyncScheduler

    @Inject
    lateinit var containerSync: com.google.samples.apps.nowinandroid.fscm.data.ContainerSyncScheduler

    @Inject
    lateinit var offlineSyncScheduler: OfflineSyncScheduler

    @Inject
    lateinit var centralReceivingSyncScheduler: CentralReceivingSyncScheduler

    @Inject
    lateinit var productCaptureRepository: ProductCaptureRepository

    @Inject
    lateinit var sessionStore: com.google.samples.apps.nowinandroid.fscm.data.SessionStore

    @Inject
    lateinit var networkMonitor: com.google.samples.apps.nowinandroid.core.data.util.NetworkMonitor

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        centerRouting.start()
        localReceivingSyncScheduler.schedulePeriodic()
        localInboundSyncScheduler.schedulePeriodic()
        offlineSyncScheduler.schedulePeriodic()
        centralReceivingSyncScheduler.schedulePeriodic()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: android.app.Activity) = refreshReferences()
            override fun onActivityCreated(activity: android.app.Activity, state: android.os.Bundle?) = Unit
            private var started = 0
            override fun onActivityStarted(activity: android.app.Activity) {
                if (++started == 1) centerRouting.setForeground(true)
            }

            override fun onActivityPaused(activity: android.app.Activity) = Unit
            override fun onActivityStopped(activity: android.app.Activity) {
                if (--started == 0) centerRouting.setForeground(false)
            }

            override fun onActivitySaveInstanceState(activity: android.app.Activity, state: android.os.Bundle) = Unit
            override fun onActivityDestroyed(activity: android.app.Activity) = Unit
        })
        applicationScope.launch {
            networkMonitor.isOnline.distinctUntilChanged().collect { online ->
                if (online) refreshReferences()
            }
        }
        applicationScope.launch {
            sessionStore.session.map { session ->
                Triple(session.user?.id ?: 0L, session.currentNamespace?.id ?: 0L, session.isOffline)
            }.distinctUntilChanged().collect { (user, namespace, offline) ->
                if (user > 0 && namespace > 0 && !offline) {
                    localInboundSyncScheduler.enqueueCacheRefresh(userId = user, namespaceId = namespace)
                    containerSync.kick()
                    containerSync.pictures()
                }
            }
        }
        val legacyTag = runBlocking {
            withContext(Dispatchers.IO) { userDataRepository.userData.first().language }
        }
        if (legacyTag.isNotBlank()) {
            if (AppCompatDelegate.getApplicationLocales().isEmpty) {
                AppLanguage.fromLanguageTag(legacyTag)
                    .takeUnless { it == AppLanguage.System }
                    ?.let(::setAppLanguage)
            }
            applicationScope.launch {
                userDataRepository.clearLegacyLanguage()
            }
        }
    }

    private fun refreshReferences() {
        centerRouting.refreshSoon()
        applicationScope.launch {
            val session = sessionStore.current()
            val user = session.user?.id ?: 0L
            val namespace = session.currentNamespace?.id ?: 0L
            if (user > 0 && namespace > 0) containerSync.kick()
            if (user > 0 && namespace > 0 && !session.isOffline) {
                localInboundSyncScheduler.enqueueCacheRefresh(userId = user, namespaceId = namespace)
                containerSync.pictures()
                productCaptureRepository.recoverUploads()
            }
        }
    }

    override fun newImageLoader(): ImageLoader = imageLoader.get()

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()
}
