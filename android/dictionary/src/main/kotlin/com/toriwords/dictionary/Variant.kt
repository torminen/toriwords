package com.toriwords.dictionary

import com.toriwords.core.TextKey

/**
 * One RU variant to offer (Add preview, capture sheet, suggested meanings, one-tap add), with what Sense provenance needs:
 * `headwordKey` and `senseOrdinal` (null = not tied to a sense).
 */
data class Variant(
    val translation: String,
    /** The gloss of the variant's sense; null for variants not tied to a sense. */
    val gloss: String?,
    val partOfSpeech: String,
    val headwordKey: String,
    val senseOrdinal: Int?,
) {
    companion object {
        /**
         * Headwords in their order; within one, by sense ordinal then variant rank, variants not tied to a sense last.
         * Deduplicated by translation key.
         */
        fun of(headwords: List<Headword>): List<Variant> {
            val seen = HashSet<String>()
            return headwords.flatMap { hw ->
                val glossOf = hw.senses.associate { it.ordinal to it.glossEn }
                hw.translations.sortedWith(compareBy({ it.senseOrdinal ?: Int.MAX_VALUE }, { it.rank }))
                    .filter { seen.add(TextKey.translationKey(it.text)) }
                    .map { Variant(it.text, it.senseOrdinal?.let(glossOf::get), hw.partOfSpeech, hw.key, it.senseOrdinal) }
            }
        }

        /** The headword's rank-1 variant with its sense's gloss; null without Russian variants. */
        fun primary(hw: Headword): Variant? = hw.translations.minByOrNull { it.rank }?.let { t ->
            Variant(t.text, hw.senses.firstOrNull { it.ordinal == t.senseOrdinal }?.glossEn, hw.partOfSpeech, hw.key, t.senseOrdinal)
        }
    }
}
