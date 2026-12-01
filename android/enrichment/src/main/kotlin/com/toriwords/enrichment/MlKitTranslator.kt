package com.toriwords.enrichment

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await

/**
 * ML Kit EN→RU, one per process. The `Translator` is created lazily and closed after 60 s without use or on
 * [close] (`onTrimMemory`). `translate` is called only when the model is downloaded; interactive use never downloads.
 */
class MlKitTranslator(private val scope: CoroutineScope) : MachineTranslator {
    private val model = TranslateRemoteModel.Builder(TranslateLanguage.RUSSIAN).build()
    private val models = RemoteModelManager.getInstance()
    private val lock = Mutex()
    private var client: Translator? = null
    private var idleClose: Job? = null

    override suspend fun isReady(): Boolean = models.isModelDownloaded(model).await()

    override suspend fun translate(text: String): String? = lock.withLock {
        idleClose?.cancel()
        val c = client ?: Translation.getClient(
            TranslatorOptions.Builder().setSourceLanguage(TranslateLanguage.ENGLISH).setTargetLanguage(TranslateLanguage.RUSSIAN).build(),
        ).also { client = it }
        try {
            c.translate(text).await()
        } finally {
            idleClose = scope.launch {
                delay(IDLE_MS)
                close()
            }
        }
    }

    suspend fun close() = lock.withLock {
        client?.close()
        client = null
    }

    /** The `mlkit-model` worker's download; `wifiOnly = false` after "Download now on mobile data". Throws on failure. */
    suspend fun download(wifiOnly: Boolean) {
        val conditions = DownloadConditions.Builder().apply { if (wifiOnly) requireWifi() }.build()
        models.download(model, conditions).await()
    }

    private companion object {
        const val IDLE_MS = 60_000L
    }
}
