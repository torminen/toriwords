package com.toriwords.app

import com.toriwords.store.ExportFile
import com.toriwords.store.ExportFormat
import com.toriwords.store.RestoreError
import com.toriwords.store.RestoreSummary
import com.toriwords.store.ToriStore
import com.toriwords.store.isOutboxActive
import com.toriwords.store.restore
import com.toriwords.sync.SyncController
import com.toriwords.sync.SyncTrigger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.time.LocalDate

sealed interface ExportState {
    data object Idle : ExportState

    data class Preparing(val format: ExportFormat) : ExportState

    data class Ready(val file: File, val format: ExportFormat) : ExportState
}

sealed interface RestoreResult {
    data class Restored(val summary: RestoreSummary) : RestoreResult

    data object NotABackup : RestoreResult

    data object UpdateRequired : RestoreResult

    data object Failed : RestoreResult
}

/**
 * Settings → Data actions that must outlive the screen (data-model.md §9): export into `exportsDir`, restore, remove all.
 * Runs in [scope], the app scope.
 */
class DataActions(
    private val store: ToriStore,
    private val sync: SyncController,
    private val scope: CoroutineScope,
    private val exportsDir: File,
    /** The dictionary's licence text, else [ExportFile.DEFAULT_ATTRIBUTION]. */
    private val attribution: suspend () -> String,
    private val utcOffsetMin: () -> Int,
    private val today: () -> LocalDate,
) {
    private val _export = MutableStateFlow<ExportState>(ExportState.Idle)
    val export: StateFlow<ExportState> = _export
    private var exportJob: Job? = null
    private val lock = Any()

    private val _restoring = MutableStateFlow(false)
    val restoring: StateFlow<Boolean> = _restoring

    /** The result alert to show; null once dismissed. */
    private val _restoreResult = MutableStateFlow<RestoreResult?>(null)
    val restoreResult: StateFlow<RestoreResult?> = _restoreResult

    /** An export, save or remove failed: "Something went wrong". */
    private val _failed = MutableStateFlow(false)
    val failed: StateFlow<Boolean> = _failed

    fun startExport(format: ExportFormat) {
        synchronized(lock) { startExportLocked(format) }
    }

    private fun startExportLocked(format: ExportFormat) {
        if (_export.value is ExportState.Preparing) return
        val previous = exportJob
        _export.value = ExportState.Preparing(format)
        // Lazy, so the job is current before it can publish.
        exportJob = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            previous?.cancelAndJoin() // a cancelled export deletes its file by name; let it finish first
            val me = coroutineContext.job
            val file = File(exportsDir, ExportFile.name(format, today()))
            try {
                exportsDir.mkdirs()
                exportsDir.listFiles()?.forEach { it.delete() } // one export at a time; older ones are stale
                file.outputStream().buffered().use { ExportFile.write(format, store, it, attribution(), utcOffsetMin()) }
                if (!publish(me, ExportState.Ready(file, format))) file.delete()
            } catch (e: CancellationException) {
                file.delete()
                throw e
            } catch (_: Exception) {
                file.delete()
                if (publish(me, ExportState.Idle)) _failed.value = true
            }
        }.also { it.start() }
    }

    /** Sets [state] only while [job] is the current export, so a cancelled export never shows up. */
    private fun publish(job: Job, state: ExportState): Boolean = synchronized(lock) {
        (exportJob === job).also { if (it) _export.value = state }
    }

    /** Cancel while preparing: stops, and no file is left. */
    fun cancelExport() {
        synchronized(lock) {
            exportJob?.cancel()
            exportJob = null
            _export.value = ExportState.Idle
        }
    }

    /** The ready sheet was closed. */
    fun dismissExport() {
        if (_export.value is ExportState.Ready) _export.value = ExportState.Idle
    }

    /** Save to device: copies the prepared file into the picked document. */
    fun save(file: File, open: () -> OutputStream?) {
        scope.launch(Dispatchers.IO) {
            try {
                val out = open() ?: error("no output stream")
                out.use { o -> file.inputStream().use { it.copyTo(o) } }
            } catch (_: Exception) {
                _failed.value = true
            }
        }
    }

    /** [open] re-opens the picked file: restore reads it twice (header, then records). */
    fun restore(open: () -> InputStream) {
        if (_restoring.value) return
        _restoring.value = true
        scope.launch(Dispatchers.IO) {
            val result = try {
                // Entries deleted on other devices become local tombstones first (data-model.md §9.3).
                if (store.isOutboxActive()) sync.sync(SyncTrigger.SyncNow, foreground = true)
                RestoreResult.Restored(store.restore(open))
            } catch (e: CancellationException) {
                throw e
            } catch (e: RestoreError) {
                when (e.reason) {
                    RestoreError.Reason.NOT_A_BACKUP -> RestoreResult.NotABackup
                    RestoreError.Reason.UPDATE_REQUIRED -> RestoreResult.UpdateRequired
                }
            } catch (_: Exception) {
                RestoreResult.Failed
            }
            // Not restoring before the result shows: a restore started from the result alert must not be ignored.
            _restoring.value = false
            _restoreResult.value = result
        }
    }

    fun dismissRestoreResult() {
        _restoreResult.value = null
    }

    fun removeAllData() {
        scope.launch {
            try {
                sync.removeAllDataFromDevice()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _failed.value = true
            }
        }
    }

    fun dismissFailure() {
        _failed.value = false
    }
}
