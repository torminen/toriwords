package com.toriwords.app

import android.util.Log
import com.toriwords.core.TextKey
import com.toriwords.core.ToriId
import com.toriwords.dictionary.BundledDictionary
import com.toriwords.dictionary.Variant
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
