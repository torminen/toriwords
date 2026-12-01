package com.toriwords.enrichment

/** What enrichment needs from the bundled dictionary; the `dictionary` module implements it. */
interface DictionaryLookup {
    /** `meta.dictionary_version`, e.g. `2026.11.1`; stored as Sense provenance. Read only after [lookup] found headwords. */
    suspend fun version(): String

    /**
     * Exact `headword.key = key` hits (key = `TextKey.matchKey`), several POS possible, in dictionary order
     * (`freq_rank` ascending NULL last, then `key`, then `id`). Empty when there is no hit.
     */
    suspend fun lookup(key: String): List<DictionaryHeadword>
}

data class DictionaryHeadword(
    val text: String,
    /** `headword.key`; stored as `dict_headword_key`. */
    val key: String,
    val partOfSpeech: String?,
    val ipa: String?,
    /** Ordered by `sense.ordinal`. */
    val senses: List<DictionarySense>,
)

data class DictionarySense(
    /** `sense.ordinal`; null = RU variants not tied to a sense, listed after the senses. */
    val ordinal: Int?,
    val glossEn: String?,
    /** `translation_ru.text` tied to this sense, by `rank` (not yet deduplicated). */
    val translationsRu: List<String>,
)

/** Machine translation EN→RU (ML Kit; a fake in tests). `null` translator = the device can never translate. */
interface MachineTranslator {
    /** The model is downloaded: fills run only then and never start a download. */
    suspend fun isReady(): Boolean

    /** One machine variant; null or empty = "returned nothing". */
    suspend fun translate(text: String): String?
}
