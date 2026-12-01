package com.toriwords.app

import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.toriwords.core.ToriId
import com.toriwords.enrichment.EnrichmentOrchestrator
import com.toriwords.enrichment.MlKitTranslator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * Enrichment triggers (capture-and-enrichment.md §Enrichment work). In-process triggers call the orchestrator directly,
 * so overlapping ones coalesce into its running pass; the unique `enrichment` work is the backstop for process death.
 * `translator == null`: no Google Play services, so the model is never downloaded.
 */
class EnrichmentTriggers(
    context: Context,
    private val orchestrator: EnrichmentOrchestrator,
    private val translator: MlKitTranslator?,
    private val scope: CoroutineScope,
) {
    private val work by lazy { WorkManager.getInstance(context) }

    /** Call once from `Application.onCreate` after the store is ready (main thread). */
    fun start() {
        ProcessLifecycleOwner.get().lifecycle.addObserver(
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_START) fillPending()
            },
        )
        if (translator != null) scope.launch { if (!translator.isReady()) work.enqueueUniqueWork(MODEL, ExistingWorkPolicy.KEEP, modelDownloadRequest(wifiOnly = true)) }
    }

    /** The on-device model state for Settings (ui.md §4.10 Translation); re-read on every change of the download work. */
    val modelStatus: Flow<TranslationModelStatus> by lazy {
        if (translator == null) {
            flowOf(TranslationModelStatus.NotAvailable)
        } else {
            work.getWorkInfosForUniqueWorkFlow(MODEL).map { infos ->
                val info = infos.firstOrNull()
                translationModelStatus(available = true, ready = translator.isReady(), state = info?.state, wifiOnly = info?.tags?.contains(TAG_ANY_NETWORK) != true)
            }
        }
    }

    /** "Download now on mobile data": replaces the waiting Wi-Fi request. */
    fun downloadOnMobileData() {
        work.enqueueUniqueWork(MODEL, ExistingWorkPolicy.REPLACE, modelDownloadRequest(wifiOnly = false))
    }

    /** "Try again" after Download failed. */
    fun retryModelDownload() {
        work.enqueueUniqueWork(MODEL, ExistingWorkPolicy.REPLACE, modelDownloadRequest(wifiOnly = true))
    }

    /** Foreground, or a word saved without a translation. */
    fun fillPending() {
        work.enqueueUniqueWork(ENRICHMENT, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<EnrichmentWorker>().build())
        scope.launch { orchestrator.runPending() }
    }

    /** Try again on the Entry screen; runs in the app scope so it outlives the screen. */
    fun tryAgain(id: ToriId) {
        scope.launch { orchestrator.tryAgain(id) }
    }

    internal companion object {
        const val ENRICHMENT = "enrichment"
        const val MODEL = "mlkit-model"
        const val WIFI_ONLY = "wifiOnly"

        /** Marks a mobile-data download, so the status reads "Waiting for network" rather than "Waiting for Wi-Fi". */
        const val TAG_ANY_NETWORK = "any-network"

        fun modelDownloadRequest(wifiOnly: Boolean): OneTimeWorkRequest = OneTimeWorkRequestBuilder<ModelDownloadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED).build())
            .setInputData(workDataOf(WIFI_ONLY to wifiOnly))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .apply { if (!wifiOnly) addTag(TAG_ANY_NETWORK) }
            .build()
    }
}

enum class TranslationModelStatus { Ready, Downloading, WaitingForWifi, WaitingForNetwork, Failed, NotAvailable }

/**
 * The model state from the translator and the `mlkit-model` work. No work yet (before `start()` enqueues it) reads as
 * waiting; finished work without a model (failed, cancelled, or the model was removed since) reads as failed.
 */
internal fun translationModelStatus(available: Boolean, ready: Boolean, state: WorkInfo.State?, wifiOnly: Boolean): TranslationModelStatus = when {
    !available -> TranslationModelStatus.NotAvailable
    ready -> TranslationModelStatus.Ready
    state == WorkInfo.State.RUNNING -> TranslationModelStatus.Downloading
    state == null || state == WorkInfo.State.ENQUEUED || state == WorkInfo.State.BLOCKED ->
        if (wifiOnly) TranslationModelStatus.WaitingForWifi else TranslationModelStatus.WaitingForNetwork
    else -> TranslationModelStatus.Failed
}

/** Backstop fill of pending Entries: waits for a running in-process pass, so it completes only after a full pass. */
class EnrichmentWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as ToriApp
        app.ready.await()
        app.enrichment.runPending(wait = true)
        return Result.success()
    }
}

/** The `mlkit-model` download (Wi-Fi only unless the user chose mobile data); when it finishes, `unavailable` Entries get another chance. Stops after 5 attempts. */
class ModelDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as ToriApp
        app.ready.await()
        val translator = app.translator ?: return Result.success()
        try {
            translator.download(inputData.getBoolean(EnrichmentTriggers.WIFI_ONLY, true))
        } catch (e: Exception) {
            return if (runAttemptCount < 4) Result.retry() else Result.failure()
        }
        app.enrichment.retryUnavailable()
        return Result.success()
    }
}
