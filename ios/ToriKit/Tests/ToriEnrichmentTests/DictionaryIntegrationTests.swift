import Foundation
import Testing
import ToriCore
import ToriDictionary
import ToriStore
@testable import ToriEnrichment

let sampleDictionary = try! BundledDictionary(path: URL(fileURLWithPath: #filePath)
    .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
    .appendingPathComponent("Resources/dictionary-sample.sqlite").path)

@Test func lookupMapsSenseVariantsAndLooseVariantsLast() throws {
    let hw = try #require(try sampleDictionary.lookup(key: "look after").first)
    #expect(hw.senses.dropLast().allSatisfy { $0.ordinal != nil && $0.glossEn != nil })
    let loose = try #require(hw.senses.last)
    #expect(loose.ordinal == nil && loose.glossEn == nil && loose.translationsRu.contains("заботиться, приглядывать"))
    let suggestions = Suggestions.build(headwords: [hw], dictVersion: sampleDictionary.version, machine: nil)
    #expect(suggestions.first?.sense.dictSenseOrdinal != nil)
    #expect(suggestions.last?.sense.dictSenseOrdinal == nil)
    #expect(suggestions.last?.sense.translation == "заботиться, приглядывать")
    #expect(Set(suggestions.map { TextKey.translationKey($0.sense.translation ?? "") }).count == suggestions.count)
}

@Test func headwordWithoutSensesStillSuggestsItsVariants() {
    let hw = DictionaryHeadword(text: "x", key: "x", partOfSpeech: nil, ipa: nil, senses: [
        DictionarySense(ordinal: nil, glossEn: nil, translationsRu: ["б"]),
        DictionarySense(ordinal: 2, glossEn: "g", translationsRu: ["а"]),
    ])
    #expect(Suggestions.build(headwords: [hw], dictVersion: "v", machine: nil).map(\.sense.translation) == ["а", "б"])
}

// MARK: DictionarySearch (Add / Entry adapter)

@Test func searchCompletesAndReversesRussianFromTwoLetters() {
    let search = DictionarySearch(sampleDictionary)
    let rows = search.complete("Ma", limit: 8)
    #expect(rows.count == 8 && rows.allSatisfy { TextKey.matchKey($0.text).hasPrefix("ma") && $0.entry == nil })
    #expect(search.reverse("б", limit: 8).isEmpty)
    let ru = search.reverse("бег", limit: 8)
    #expect(ru.first?.text == "run" && ru.first?.translation?.hasPrefix("бег") == true)
    #expect(DictionarySearch(nil).complete("ma", limit: 8).isEmpty && DictionarySearch(nil).reverse("бег", limit: 8).isEmpty)
}

@Test func searchOffersBaseFormAndContainedPhrases() {
    let search = DictionarySearch(sampleDictionary)
    #expect(search.baseForm(of: "Took") == "take")
    #expect(search.baseForm(of: "take") == nil)
    #expect(search.baseForm(of: "took off") == nil)
    #expect(search.containedPhrases(in: "She looked after her brother.") == ["look after"])
    #expect(DictionarySearch(nil).baseForm(of: "took") == nil)
}

@Test func relatedByWordMergesAllPartsOfSpeech() {
    let search = DictionarySearch(sampleDictionary)
    // "anything": the first headword (adv) has none; noun and verb share "something" and "everything".
    #expect(search.related(to: "anything").map(\.text) == ["something", "thing", "nothing", "everything"])
    // "about": "around" is a synonym of two of its parts of speech and appears once, in the build's rank order.
    #expect(search.related(to: "about").map(\.text) == ["around", "on"])
    // A form: the base form's headwords ("looked" → all of "look").
    #expect(search.related(to: "looked") == search.related(to: "look"))
}

@Test func relatedRowsAddWithDictionaryProvenance() throws {
    let search = DictionarySearch(sampleDictionary)
    let related = search.related(to: "Actually")
    #expect(!related.isEmpty && related.count <= BundledDictionary.relatedLimit)
    #expect(search.related(to: "zzzz").isEmpty && DictionarySearch(nil).related(to: "actually").isEmpty)
    let row = try #require(related.first { $0.translation != nil })
    let sense = try #require(search.primarySense(of: row))
    #expect(sense.translation == row.translation && sense.definition != nil)
    #expect(sense.source == .wiktionary && sense.dictVersion == sampleDictionary.version
            && sense.dictHeadwordKey == TextKey.matchKey(row.text))
}
