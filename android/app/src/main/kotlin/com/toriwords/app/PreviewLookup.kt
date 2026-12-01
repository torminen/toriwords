package com.toriwords.app

import android.util.Log
import com.toriwords.core.TextKey
import com.toriwords.core.ToriId
import com.toriwords.dictionary.BundledDictionary
import com.toriwords.dictionary.Variant
import com.toriwords.enrichment.MachineTranslator
import com.toriwords.store.EntryStatus
import com.toriwords.store.NewSense
import com.toriwords.store.SenseSource
import com.toriwords.store.ToriStore
import com.toriwords.store.entry
import com.toriwords.store.entryId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred

/**
 * The word preview shared by Add and the capture sheet: dictionary offers ("Save as" base form, contained phrases), then
 * the saved Entry with the same key and the translation choices (capture-and-enrichment.md §Pipeline, §Capture sheet).
 * [translator] adds the machine variant when its model is downloaded; null = no machine translation here.
 */
class PreviewLookup(
    private val store: ToriStore,
    private val dictionary: Deferred<BundledDictionary?>,
    private val translator: MachineTranslator? = null,
) {
    /** The saved Entry with the same key (it may be known or paused) and its translations in display order. */
    data class Existing(val id: ToriId, val status: EntryStatus, val translations: List<String> = emptyList())

    /** A translation row: a new variant, or a meaning the saved Entry already has (checked, disabled). */
    data class Choice(val sense: NewSense, val checked: Boolean, val existing: Boolean = false)

    /** "Save as": the base form (preselected) or the typed inflected form. */
    data class Forms(val base: String, val typed: String)

    data class Offers(val forms: Forms?, val phrases: List<String>)

    data class Loaded(
        val existing: Existing?,
        /** Existing meanings first, then dictionary variants, then the machine variant; the first new one is checked only for a new word. */
        val choices: List<Choice>,
        val ipa: String?,
        val partOfSpeech: String?,
    )

    /** "Save as" base form (when it differs) and the dictionary phrases contained in [word]. */
    suspend fun offers(word: String): Offers = dictionary.query(Offers(null, emptyList())) { d ->
        val r = d.resolve(word)
        val base = r.baseForms.firstOrNull()?.headword?.text?.takeIf { TextKey.matchKey(it) != r.key }
        Offers(base?.let { Forms(it, word) }, r.containedPhrases.map { it.text })
    }

    suspend fun load(term: String): Loaded {
        val saved = store.read { r -> r.entryId(matching = term)?.let { r.entry(it) } }
        val found = dictionary.query(Found()) { d ->
            val hws = d.headwords(TextKey.matchKey(term))
            Found(Variant.of(hws).map { it.newSense(d.version) }, hws.firstOrNull()?.ipa, hws.firstOrNull()?.partOfSpeech)
        }
        val have = saved?.senses.orEmpty().mapNotNull { it.translation }.distinctBy(TextKey::translationKey)
        val dict = found.variants.notIn(have)
        // The machine variant: the main suggestion on a miss, otherwise only when its key differs from every variant.
        val mt = machine(term)?.let { listOf(NewSense(it, source = SenseSource.MT_MLKIT)).notIn(have + dict.mapNotNull { s -> s.translation }) }.orEmpty()
        val choices = have.map { Choice(NewSense(it), checked = true, existing = true) } +
            (dict + mt).mapIndexed { i, s -> Choice(s, checked = saved == null && i == 0) }
        return Loaded(saved?.let { Existing(it.id, it.status, have) }, choices, saved?.ipa ?: found.ipa, found.partOfSpeech)
    }

    /** The machine translation of [text], only when the model is downloaded; a failure answers nothing. */
    suspend fun machine(text: String): String? {
        val t = translator ?: return null
        return try {
            if (t.isReady()) t.translate(text)?.trim()?.ifEmpty { null } else null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("PreviewLookup", "machine translation failed", e)
            null
        }
    }

    private data class Found(val variants: List<NewSense> = emptyList(), val ipa: String? = null, val partOfSpeech: String? = null)
}
