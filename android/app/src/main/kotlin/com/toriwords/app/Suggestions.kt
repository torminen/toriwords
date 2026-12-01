package com.toriwords.app

import android.util.Log
import com.toriwords.core.TextKey
import com.toriwords.core.ToriId
import com.toriwords.dictionary.BundledDictionary
import com.toriwords.dictionary.Variant
import com.toriwords.enrichment.DictionaryHeadword
import com.toriwords.enrichment.DictionaryLookup
import com.toriwords.enrichment.DictionarySense
import com.toriwords.enrichment.MachineTranslator
import com.toriwords.store.NewSense
import com.toriwords.store.SenseSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One autocomplete row on Add: a saved Entry ("In your vocabulary", `entry` set) or a dictionary headword. */
data class Completion(val text: String, val partOfSpeech: String? = null, val translation: String? = null, val entry: ToriId? = null)

/** A dictionary variant as a Sense with its provenance (`wiktionary`, version, headword key, sense ordinal). */
fun Variant.newSense(dictVersion: String) = NewSense(
    translation,
    gloss,
    partOfSpeech,
    SenseSource.WIKTIONARY,
    dictVersion,
    headwordKey,
    senseOrdinal,
)

/** Runs a dictionary query off the main thread once the dictionary is ready; no dictionary or a read error = no hits. */
suspend fun <T> Deferred<BundledDictionary?>.query(none: T, block: (BundledDictionary) -> T): T {
    val d = await() ?: return none
    return try {
        withContext(Dispatchers.IO) { block(d) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w("Dictionary", "query failed", e)
        none
    }
}

/** Dictionary suggestions for a word: its variants as Senses (capture-and-enrichment.md "Suggestions per sense"). */
suspend fun Deferred<BundledDictionary?>.suggestions(word: String): List<NewSense> = query(emptyList()) { d -> d.variants(word).map { it.newSense(d.version) } }

/** Suggestions whose translation key is not among `have`. */
fun List<NewSense>.notIn(have: Collection<String>): List<NewSense> {
    val keys = have.map(TextKey::translationKey).toSet()
    return filter { TextKey.translationKey(it.translation ?: "") !in keys }
}

/** ML Kit's variant for `text`; null without a translator, before the model is downloaded, or on failure. Never downloads. */
suspend fun MachineTranslator?.machine(text: String): String? {
    if (this == null) return null
    return try {
        if (isReady()) translate(text)?.trim()?.ifEmpty { null } else null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w("Translator", "translate failed", e)
        null
    }
}

/** The bundled dictionary for background fills; it waits for the start-up install and open. */
class BundledLookup(private val dictionary: Deferred<BundledDictionary?>) : DictionaryLookup {
    override suspend fun version(): String = checkNotNull(dictionary.await()).version

    override suspend fun lookup(key: String): List<DictionaryHeadword> = dictionary.query(emptyList()) { d ->
        d.headwords(key).map { hw ->
            val byOrdinal = hw.translations.sortedBy { it.rank }.groupBy { it.senseOrdinal }
            DictionaryHeadword(
                text = hw.text,
                key = hw.key,
                partOfSpeech = hw.partOfSpeech,
                ipa = hw.ipa,
                senses = hw.senses.map { s -> DictionarySense(s.ordinal, s.glossEn, byOrdinal[s.ordinal].orEmpty().map { it.text }) } +
                    listOfNotNull(byOrdinal[null]?.let { t -> DictionarySense(null, null, t.map { it.text }) }),
            )
        }
    }
}
