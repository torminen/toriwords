package com.toriwords.app

import android.app.Application
import android.content.ComponentCallbacks2
import android.os.Build
import android.util.Log
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.toriwords.dictionary.BundledDictionary
import com.toriwords.enrichment.EnrichmentOrchestrator
import com.toriwords.enrichment.MlKitTranslator
import com.toriwords.enrichment.TtsPlayer
import com.toriwords.store.DeviceSettings
import com.toriwords.store.ExportFile
import com.toriwords.store.ToriStore
import com.toriwords.store.launch
import com.toriwords.sync.DriveApi
import com.toriwords.sync.DriveAuthorizer
import com.toriwords.sync.DriveTokenGate
import com.toriwords.sync.OkHttpDriveApi
import com.toriwords.sync.SyncController
import com.toriwords.sync.SyncEngine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.time.LocalDate

/** Manual DI: one instance of each long-lived component per process. */
class ToriApp : Application() {
    /** Work that must outlive a screen (turn on, delete, sync cycles). */
    val appScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> Log.w("Toriwords", "sync action failed", e) },
    )

    val store: ToriStore by lazy { ToriStore.open(this) }
    val authorizer: DriveAuthorizer by lazy { DriveAuthorizer(this) }
    val driveApi: DriveApi by lazy { OkHttpDriveApi(OkHttpClient(), authorizer) }
    val tokenGate: DriveTokenGate by lazy { DriveTokenGate(authorizer, driveApi, store) }
    val syncEngine: SyncEngine by lazy {
        SyncEngine(store, tokenGate, appScope, api = driveApi, appVersion = appVersion())
    }
    val syncController: SyncController get() = syncEngine
    val syncTriggers: SyncTriggers by lazy { SyncTriggers(this, syncController, appScope) }
    val deletion: PendingDeletion by lazy { PendingDeletion(store, appScope) }
    val deviceSettings: DeviceSettings by lazy { DeviceSettings(this) }
    val reminders: Reminders by lazy { Reminders(this) }
    val today: TodayRefresher by lazy { TodayRefresher(this, store, deviceSettings, reminders, appScope) }

    /** Tag editor suggestions for every screen, read once the store is launched and only while a screen shows. */
    val tagChoices: StateFlow<TagChoices> by lazy {
        flow {
            ready.await()
            emitAll(store.tagChoices())
        }.stateIn(appScope, SharingStarted.WhileSubscribed(5_000), TagChoices())
    }

    /** The bundled dictionary, once installed and opened; null when there is none (lookups then answer nothing). */
    val dictionary = CompletableDeferred<BundledDictionary?>()

    /** Review session on the back stack, if any; MainActivity.onStop commits its undoable answer. */
    var activeReview: ReviewViewModel? = null

    /** ML Kit translation; null without Google Play services (the device can never translate). */
    val translator: MlKitTranslator? by lazy {
        val gms = GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(this) == ConnectionResult.SUCCESS
        if (gms) MlKitTranslator(appScope) else null
    }

    val enrichment: EnrichmentOrchestrator by lazy { EnrichmentOrchestrator(store, BundledLookup(dictionary), translator) }
    val enrichmentTriggers: EnrichmentTriggers by lazy { EnrichmentTriggers(this, enrichment, translator, appScope) }
    val tts: TtsPlayer by lazy { TtsPlayer(this) }
    val captureSticky: CaptureSticky by lazy {
        CaptureSticky(PreferenceDataStoreFactory.create { preferencesDataStoreFile(CaptureSticky.FILE) })
    }

    val dataActions: DataActions by lazy {
        DataActions(
            store,
            syncController,
            appScope,
            exportsDir = File(cacheDir, "exports"),
            attribution = { dictionary.await()?.meta()?.get("licence_text") ?: ExportFile.DEFAULT_ATTRIBUTION },
            utcOffsetMin = { localOffsetMin(System.currentTimeMillis()) },
            today = { LocalDate.now() },
        )
    }

    /** Completes once the store is launched and the engine status reflects storage; workers await it. */
    val ready = CompletableDeferred<Unit>()

    /** Launch overlay (architecture.md §8): uptime ms of its first frame, so a recreated activity resumes it. */
    var launchStartedAt: Long? = null

    /** The launch overlay has finished in this process: later activities (warm start, rotation) skip it. */
    var launchPlayed = false

    override fun onCreate() {
        super.onCreate()
        store.onLocalChange = { syncTriggers.onLocalChange() }
        appScope.launch(Dispatchers.IO) { dictionary.complete(openDictionary(this@ToriApp)) }
        appScope.launch(Dispatchers.Main) { deviceSettings.accent.collect { tts.accent = it } }
        appScope.launch {
            try {
                store.launch(File(noBackupFilesDir, "device-marker"), Build.MODEL ?: "Android")
                syncEngine.start()
            } catch (e: Exception) {
                // The launch overlay shows "could not open its data"; awaiting workers fail rather than hang.
                Log.e("Toriwords", "launch failed", e)
                ready.completeExceptionally(e)
                return@launch
            }
            ready.complete(Unit)
            // Triggers observe the engine status, so they start once it reflects storage.
            today.start()
            withContext(Dispatchers.Main) {
                syncTriggers.start()
                enrichmentTriggers.start()
                ProcessLifecycleOwner.get().lifecycle.addObserver(
                    LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_START) today.recomputeDay()
                    },
                )
            }
            dictionary.await()?.let { d ->
                retryIfDictionaryChanged(getSharedPreferences("enrichment", MODE_PRIVATE), d.version) { enrichment.retryUnavailable() }
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) translator?.let { appScope.launch { it.close() } }
    }

    private fun appVersion(): String = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "0"
}
