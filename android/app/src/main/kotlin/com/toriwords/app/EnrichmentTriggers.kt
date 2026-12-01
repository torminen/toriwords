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
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.toriwords.core.ToriId
import com.toriwords.enrichment.EnrichmentOrchestrator
import com.toriwords.enrichment.MlKitTranslator
import kotlinx.coroutines.CoroutineScope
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
        if (translator != null) scope.launch { if (!translator.isReady()) enqueueModelDownload() }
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

    private fun enqueueModelDownload() {
        val request = OneTimeWorkRequestBuilder<ModelDownloadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        work.enqueueUniqueWork(MODEL, ExistingWorkPolicy.KEEP, request)
    }

    private companion object {
        const val ENRICHMENT = "enrichment"
        const val MODEL = "mlkit-model"
    }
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

/** The `mlkit-model` download on Wi-Fi; when it finishes, `unavailable` Entries get another chance. Stops after 5 attempts. */
class ModelDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as ToriApp
        app.ready.await()
        val translator = app.translator ?: return Result.success()
        try {
            translator.download()
        } catch (e: Exception) {
            return if (runAttemptCount < 4) Result.retry() else Result.failure()
        }
        app.enrichment.retryUnavailable()
        return Result.success()
    }
}
