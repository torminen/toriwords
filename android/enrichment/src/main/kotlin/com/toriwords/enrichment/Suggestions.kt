package com.toriwords.enrichment

import com.toriwords.core.TextKey
import com.toriwords.store.NewSense
import com.toriwords.store.SenseSource

object Suggestions {
    /**
     * Dictionary variants (headword order, sense ordinal, variant rank), deduplicated by translation key, then the
     * machine variant only if its key differs from every dictionary variant.
     */
    fun build(headwords: List<DictionaryHeadword>, dictVersion: String?, machine: String?): List<NewSense> {
        val seen = HashSet<String>()
        val out = ArrayList<NewSense>()
        for (hw in headwords) {
            for (sense in hw.senses.sortedBy { it.ordinal ?: Int.MAX_VALUE }) {
                for (ru in sense.translationsRu) {
                    val text = ru.trim()
                    if (text.isEmpty() || !seen.add(TextKey.translationKey(text))) continue
                    out += NewSense(
                        translation = text,
                        definition = sense.glossEn,
                        partOfSpeech = hw.partOfSpeech,
                        source = SenseSource.WIKTIONARY,
                        dictVersion = dictVersion,
                        dictHeadwordKey = hw.key,
                        dictSenseOrdinal = sense.ordinal,
                    )
                }
            }
        }
        return withMachine(out, machine)
    }

    /** [variants] plus the machine variant (`mt_mlkit`), only if it is non-empty and its translation key is new. */
    fun withMachine(variants: List<NewSense>, machine: String?): List<NewSense> {
        val mt = machine?.trim()
        if (mt.isNullOrEmpty()) return variants
        val key = TextKey.translationKey(mt)
        if (variants.any { TextKey.translationKey(it.translation ?: "") == key }) return variants
        return variants + NewSense(translation = mt, source = SenseSource.MT_MLKIT)
    }
}
