package com.toriwords.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.toriwords.dictionary.BundledDictionary
import com.toriwords.dictionary.DictionaryInstaller
import java.io.File

/**
 * Installs the bundled dictionary if it changed, then opens it. A failed install keeps the old file (if any) and is
 * retried on the next start; null = no dictionary, so every lookup answers nothing.
 */
internal fun openDictionary(context: Context): BundledDictionary? {
    val dir = File(context.noBackupFilesDir, "dictionary")
    try {
        val manifest = DictionaryInstaller.Manifest.parse(context.assets.open("dictionary/manifest.json").use { it.readBytes().decodeToString() })
        DictionaryInstaller.install(dir, manifest) { context.assets.open("dictionary/${DictionaryInstaller.FILE}") }
    } catch (e: Exception) {
        Log.w("Toriwords", "dictionary install failed", e)
    }
    val file = File(dir, DictionaryInstaller.FILE)
    if (!file.exists()) return null
    return try {
        BundledDictionary.open(file)
    } catch (e: Exception) {
        Log.w("Toriwords", "dictionary open failed", e)
        null
    }
}

/** `MY_PACKAGE_REPLACED`: installs the new bundled dictionary before the next launch. */
class PackageReplacedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        WorkManager.getInstance(context)
            .enqueueUniqueWork("dictionary-install", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<DictionaryInstallWorker>().build())
    }
}

/** The install runs in app start-up; the work keeps the process alive until it is done. */
class DictionaryInstallWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        (applicationContext as ToriApp).dictionary.await()
        return Result.success()
    }
}
