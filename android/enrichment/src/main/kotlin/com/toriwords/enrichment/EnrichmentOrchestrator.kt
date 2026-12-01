package com.toriwords.enrichment

import com.toriwords.core.TextKey
import com.toriwords.core.ToriId
import com.toriwords.core.AuthorRank
import com.toriwords.store.NewSense
import com.toriwords.store.SenseSource
import com.toriwords.store.ToriStore
import com.toriwords.store.entry
import com.toriwords.store.fillAutomaticSense
import com.toriwords.store.markEnrichmentUnavailable
import com.toriwords.store.pendingEnrichment
import com.toriwords.store.recordEnrichmentFailure
import com.toriwords.store.retryEnrichment
import com.toriwords.store.setEntryIpa
import com.toriwords.store.unavailableEnrichment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Background fills of pending Entries: dictionary first, ML Kit fallback, three ML Kit failures → `unavailable`.
 * Triggers (the app calls them): foreground / Add without a translation → [runPending]; model downloaded →
 * [retryUnavailable]; dictionary replaced → [updateDictionary]; Try again → [tryAgain]. Overlapping calls coalesce
 * into one more pass of the running one.
 *
 * `translator == null` means this device can never translate (no Google Play services): a pending Entry without a
 * dictionary hit becomes `unavailable` at once. A translator that is not ready (model missing) leaves it pending.
 */
class EnrichmentOrchestrator(
    private val store: ToriStore,
    @Volatile private var dictionary: DictionaryLookup?,
    private val translator: MachineTranslator?,
    private val now: () -> Long = System::currentTimeMillis,
) {
    data class RunSummary(val filled: Int = 0, val failed: Int = 0, val deferred: Int = 0)

    private class Failures(val count: Int, val at: Long)

    private val mutex = Mutex()
    private val rerun = AtomicBoolean(false)

    /** In-memory backoff so rapid foreground triggers do not burn the three attempts: 1, 2, 4 … min. */
    private val failures = HashMap<ToriId, Failures>()

    private val _retrying = MutableStateFlow<Set<ToriId>>(emptySet())

    /** Entries whose Try again is still running (the button is disabled meanwhile). */
    val retrying: StateFlow<Set<ToriId>> = _retrying

    /**
     * Fills every pending Entry. A call while a pass runs makes that pass run once more and returns at once, unless
     * [wait] (the background worker), which waits for the running pass and returns after the extra pass.
     */
    suspend fun runPending(wait: Boolean = false): RunSummary {
        rerun.set(true)
        var total = RunSummary()
        if (wait) {
            mutex.lock()
            total = drain(total)
        }
        while (rerun.get() && mutex.tryLock()) total = drain(total)
        return total
    }

    /** Runs passes while triggered; called with [mutex] held, releases it. */
    private suspend fun drain(start: RunSummary): RunSummary {
        var total = start
        try {
            while (rerun.getAndSet(false)) {
                val pass = pendingPass()
                total = RunSummary(total.filled + pass.filled, total.failed + pass.failed, pass.deferred)
            }
            _retrying.value = emptySet()
        } finally {
            mutex.unlock()
        }
        return total
    }

    /** A new dictionary build was installed: `unavailable` Entries get another chance. */
    suspend fun updateDictionary(dictionary: DictionaryLookup?): RunSummary {
        this.dictionary = dictionary
        return retryUnavailable()
    }

    /** A new source appeared (the model was downloaded): `unavailable` → `pending`, then fill. */
    suspend fun retryUnavailable(): RunSummary {
        for (id in store.read { it.unavailableEnrichment() }) reset(id)
        return runPending()
    }

    /** "Try again" on one Entry. */
    suspend fun tryAgain(id: ToriId): RunSummary {
        _retrying.update { it + id }
        reset(id)
        return runPending()
    }

    private suspend fun reset(id: ToriId) {
        synchronized(failures) { failures.remove(id) }
        store.retryEnrichment(id)
    }

    private suspend fun pendingPass(): RunSummary {
        var filled = 0
        var failed = 0
        var deferred = 0
        val ids = store.read { it.pendingEnrichment() }
        if (ids.isEmpty()) return RunSummary()
        val dict = dictionary
        var mtReady: Boolean? = null
        for (id in ids) {
            // No status check: a fill writes rank 0 only, so fields the user wrote (rank 1) stay as they are.
            val entry = store.read { it.entry(id) } ?: continue
            val headwords = lookup(dict, entry.text)
            val first = Suggestions.build(headwords, dict?.version, machine = null).firstOrNull()
            if (first != null) {
                store.fillAutomaticSense(entry.id, first)
                val ipa = headwords.firstOrNull { it.key == first.dictHeadwordKey }?.ipa
                if (entry.ipa == null && ipa != null) store.setEntryIpa(entry.id, ipa, AuthorRank.AUTOMATIC)
                filled++
                continue
            }
            if (translator == null) {
                store.markEnrichmentUnavailable(entry.id)
                continue
            }
            if (mtReady == null) mtReady = translator.isReady()
            if (mtReady != true || inBackoff(entry.id)) {
                deferred++
                continue
            }
            val result = try {
                translator.translate(entry.text)?.trim()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (!result.isNullOrEmpty()) {
                synchronized(failures) { failures.remove(entry.id) }
                store.fillAutomaticSense(entry.id, NewSense(translation = result, source = SenseSource.MT_MLKIT))
                filled++
            } else {
                synchronized(failures) { failures[entry.id] = Failures((failures[entry.id]?.count ?: 0) + 1, now()) }
                store.recordEnrichmentFailure(entry.id)
                failed++
            }
        }
        return RunSummary(filled, failed, deferred)
    }

    private fun inBackoff(id: ToriId): Boolean {
        val f = synchronized(failures) { failures[id] } ?: return false
        return now() < f.at + (BACKOFF_BASE_MS shl minOf(f.count - 1, 10))
    }

    /** A dictionary that cannot be read counts as "no hit": ML Kit still gets its chance. */
    private suspend fun lookup(dict: DictionaryLookup?, text: String): List<DictionaryHeadword> =
        try {
            dict?.lookup(TextKey.matchKey(text)).orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }

    companion object {
        const val BACKOFF_BASE_MS = 60_000L
    }
}
