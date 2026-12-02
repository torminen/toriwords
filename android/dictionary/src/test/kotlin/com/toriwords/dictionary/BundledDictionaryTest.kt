package com.toriwords.dictionary

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.toriwords.core.TextKey
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Port of iOS `BundledDictionaryTests` on the committed sample (same schema as the full build). */
class BundledDictionaryTest {
    private val sampleFile = File(System.getProperty("sampleDictionary")!!)
    private val sample = BundledDictionary.open(sampleFile)

    @Test fun metaVersionAndLicence() {
        assertTrue(sample.version.endsWith("-sample"))
        assertTrue(sample.meta()["licence_text"]!!.contains("CC BY-SA 4.0"))
        assertEquals(64, sample.meta()["enwikt_sha256"]?.length)
    }

    @Test fun autocompleteOrderPrimaryTranslationAndExclusion() {
        val rows = sample.autocomplete("lo")
        assertEquals(8, rows.size)
        val ranks = rows.map { it.freqRank ?: Int.MAX_VALUE }
        assertEquals(ranks.sorted(), ranks)
        assertTrue(rows.all { it.key.startsWith("lo") })
        assertEquals("love", rows.first().key)
        val look = sample.autocomplete("look").first { it.key == "look" && it.partOfSpeech == "verb" }
        assertTrue(look.primaryTranslation != null && !look.isPhrase)
        val phrases = sample.autocomplete("look a")
        assertEquals(listOf("look after"), phrases.map { it.text })
        assertTrue(phrases[0].isPhrase)
        assertTrue(sample.autocomplete("lo", excluding = setOf("look")).none { it.key == "look" })
        assertTrue(sample.autocomplete("").isEmpty())
    }

    @Test fun textOrderThroughAutocompleteRange() {
        val cases = Json.parseToJsonElement(File(System.getProperty("fixturesDir"), "normalization/text-order.json").readText())
            .jsonObject.getValue("cases").jsonArray.map { it.jsonObject }.filter { "prefix" in it }
        assertTrue(cases.isNotEmpty())
        for (c in cases) {
            val keys = c.getValue("keys").jsonArray.map { it.jsonPrimitive.content }
            val file = makeDictionary("t", keys)
            val got = BundledDictionary.open(file).use { it.autocomplete(c.getValue("prefix").jsonPrimitive.content, limit = 100) }.map { it.key }
            assertEquals(c["id"].toString(), c.getValue("expected").jsonArray.map { it.jsonPrimitive.content }, got)
        }
    }

    @Test fun lookupSensesAndRankedVariants() {
        val hw = sample.headwords("look after").first()
        assertTrue(hw.isPhrase && hw.senses.isNotEmpty())
        assertEquals((1..hw.translations.size).toList(), hw.translations.map { it.rank })
        assertNotNull(hw.translations.first().senseOrdinal)
        assertTrue(hw.translations.any { it.senseOrdinal == null })
        val run = sample.headwords("run")
        assertEquals(setOf("adj", "noun", "verb"), run.map { it.partOfSpeech }.toSet())
        val verb = run.first { it.partOfSpeech == "verb" }
        assertEquals((1..verb.senses.size).toList(), verb.senses.map { it.ordinal })
        assertTrue(sample.headwords("qwertyuiop").isEmpty())
    }

    @Test fun baseFormOfferOnlyWithoutExactHitAndNeverForPhrases() {
        val ran = sample.resolve("Ran")
        assertTrue(ran.headwords.isEmpty())
        assertEquals(listOf("run/verb/past"), ran.baseForms.map { "${it.headword.text}/${it.headword.partOfSpeech}/${it.formTags ?: ""}" })
        assertEquals(listOf("noun", "verb"), sample.baseForms("houses").map { it.headword.partOfSpeech })
        assertTrue(sample.resolve("run").baseForms.isEmpty())
        assertTrue(sample.resolve("ran away").baseForms.isEmpty())
    }

    @Test fun containedPhrasesThroughBaseForms() {
        assertEquals(listOf("look after", "look for"), sample.containedPhrases("She looked after her brother and looked for him.").map { it.text })
        assertEquals(listOf("look forward to"), sample.resolve("I was looking forward to it").containedPhrases.map { it.text })
        assertTrue(sample.containedPhrases("look after").isEmpty())
        assertTrue(sample.containedPhrases("look").isEmpty())
    }

    @Test fun reverseLookupOnFoldedRussianPrefix() {
        val hits = sample.reverse("Дом")
        assertTrue(hits.any { it.headword.key == "house" })
        assertEquals(hits.size, hits.map { it.headword.id }.toSet().size)
        assertTrue(hits.all { it.matchedTranslation.lowercase().contains("дом") })
        assertEquals(hits, sample.reverse("ДОМ"))
        assertTrue(sample.reverse("дом house").isEmpty())
        assertTrue(sample.reverse("123").isEmpty())
        assertTrue(sample.reverse("д").isEmpty())
        assertEquals(hits.map { it.headword.id }, sample.reverse("\"дом").map { it.headword.id })
        assertTrue(BundledDictionary.isRussianInput("ёж") && !BundledDictionary.isRussianInput("ёж é"))
    }

    @Test fun relatedOrderedByKindThenFrequency() {
        val look = sample.headwords("look").first { it.partOfSpeech == "intj" }
        assertEquals(listOf("so", "see", "well"), sample.related(listOf(look.id)).map { it.headword.text })
        val verb = sample.headwords("look").first { it.partOfSpeech == "verb" }
        val related = sample.related(listOf(verb.id))
        assertTrue(related.size <= BundledDictionary.RELATED_LIMIT && related.all { it.kind == "phrase" })
        assertTrue(sample.related(listOf(-1L)).isEmpty() && sample.related(emptyList<Long>()).isEmpty())
        // By word: all its headwords, or else the base form's.
        val lookIds = sample.headwords("look").map { it.id }
        assertEquals(sample.related(lookIds), sample.related("look"))
        assertEquals(sample.related(lookIds), sample.related("looked"))
    }

    @Test fun relatedByWordMergesAllPartsOfSpeech() {
        // "anything": the first headword (adv) has none; noun and verb share "something" and "everything".
        assertEquals(listOf("something", "Thing", "nothing", "everything"), sample.related("anything").map { it.headword.text })
        // "about": "around" is a synonym of two of its parts of speech and appears once.
        assertEquals(listOf("on", "around", "bring about"), sample.related("about").map { it.headword.text })
    }

    @Test fun relatedIsEmptyWhenTheBuildPrunedIt() {
        val file = File(Files.createTempDirectory("dict").toFile(), "d.sqlite")
        sampleFile.copyTo(file)
        BundledSQLiteDriver().open(file.path).apply { execSQL("DELETE FROM related") }.close()
        assertTrue(BundledDictionary.open(file).use { it.related("anything") }.isEmpty())
    }

    @Test(expected = IllegalStateException::class)
    fun missingVersionIsAnError() {
        BundledDictionary.open(makeDictionary(null, emptyList()))
    }

    @Test fun variantsBySenseOrdinalThenRankLooseLastWithoutRepeats() {
        val hws = sample.headwords("run")
        val variants = Variant.of(hws)
        assertEquals(hws.flatMap { h -> h.translations.map { TextKey.translationKey(it.text) } }.toSet().size, variants.size)
        assertTrue(variants.all { (it.senseOrdinal == null) == (it.gloss == null) })
        for (hw in hws) {
            val own = variants.filter { it.headwordKey == hw.key && it.partOfSpeech == hw.partOfSpeech }.map { it.senseOrdinal ?: Int.MAX_VALUE }
            assertEquals(own.sorted(), own)
        }
        assertTrue(Variant.of(emptyList()).isEmpty())
        val primary = sample.primaryVariant(sample.autocomplete("look after").first())!!
        assertEquals(sample.headwords("look after").first().translations.first().text, primary.translation)
        assertNotNull(primary.gloss)
    }

    /** A minimal dictionary file with the tables autocomplete touches; `version` null leaves `meta` empty. */
    private fun makeDictionary(version: String?, keys: List<String>): File {
        val file = File(Files.createTempDirectory("dict").toFile(), "d.sqlite")
        BundledSQLiteDriver().open(file.path).apply {
            execSQL("CREATE TABLE meta (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)")
            execSQL(
                "CREATE TABLE headword (id INTEGER PRIMARY KEY, text TEXT NOT NULL, key TEXT NOT NULL, pos TEXT NOT NULL, " +
                    "freq_rank INTEGER, ipa TEXT, is_phrase INTEGER NOT NULL)",
            )
            execSQL(
                "CREATE TABLE translation_ru (id INTEGER PRIMARY KEY, headword_id INTEGER NOT NULL, sense_id INTEGER, " +
                    "text TEXT NOT NULL, text_folded TEXT NOT NULL, origin TEXT NOT NULL, rank INTEGER NOT NULL)",
            )
            if (version != null) {
                prepare("INSERT INTO meta VALUES ('dictionary_version', ?)").use {
                    it.bindText(1, version)
                    it.step()
                }
            }
            keys.forEachIndexed { i, k ->
                prepare("INSERT INTO headword VALUES (?, ?, ?, 'noun', NULL, NULL, 0)").use {
                    it.bindLong(1, i + 1L)
                    it.bindText(2, k)
                    it.bindText(3, k)
                    it.step()
                }
            }
        }.close()
        return file
    }
}
