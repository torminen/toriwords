package com.toriwords.store

import com.toriwords.core.AuthorRank
import com.toriwords.core.Capture
import com.toriwords.core.TextKey
import com.toriwords.core.ToriId

/** Entry edit mode: the editable copy of an Entry; [ToriStore.save] applies it. */
data class EntryDraft(
    val text: String,
    val ipa: String,
    val note: String,
    val meanings: List<Meaning>,
    val sentences: List<Sentence>,
    val tags: List<String>,
) {
    /**
     * `sense` is null for a row added in the editor. `origin`: the suggested meaning the row was picked from; it is saved
     * with its provenance while translation, definition and part of speech are unchanged, else as a user Sense.
     */
    data class Meaning(
        val sense: ToriId? = null,
        val translation: String = "",
        val definition: String = "",
        val partOfSpeech: String = "",
        val origin: NewSense? = null,
    ) {
        constructor(suggested: NewSense) : this(
            translation = suggested.translation ?: "",
            definition = suggested.definition ?: "",
            partOfSpeech = suggested.partOfSpeech ?: "",
            origin = suggested,
        )

        internal val isBlank: Boolean get() = translation.isBlank() && definition.isBlank()

        /** The row as saved: the untouched suggestion, or a user Sense of the edited values. */
        internal val newSense: NewSense
            get() = origin?.takeIf {
                Triple(it.translation ?: "", it.definition ?: "", it.partOfSpeech ?: "") == Triple(translation, definition, partOfSpeech)
            } ?: NewSense(nonEmpty(translation), nonEmpty(definition), nonEmpty(partOfSpeech))
    }

    /** Existing sentences can only be removed (no Context edit); new ones get a typed highlight. `source` is a title. */
    data class Sentence(val context: ToriId? = null, val text: String = "", val source: String? = null)

    constructor(e: EntryDetail) : this(
        e.text,
        e.ipa ?: "",
        e.note ?: "",
        e.senses.map { Meaning(it.id, it.translation ?: "", it.definition ?: "", it.partOfSpeech ?: "") },
        e.contexts.filter { it.sentence != null }.map { Sentence(it.id, it.sentence!!, it.sourceTitle ?: it.sourceUrl) },
        e.tags.map { it.name },
    )

    /** "Discard changes?" only when something differs; blank new rows are not a change. */
    fun hasChanges(from: EntryDetail): Boolean = copy(
        meanings = meanings.filterNot { it.sense == null && it.isBlank },
        sentences = sentences.filterNot { it.context == null && it.text.isBlank() },
    ) != EntryDraft(from)

    /** Done needs some text that can be a word (a Latin letter). */
    val canSave: Boolean get() = Capture.clean(text).isSaveable
}

/**
 * Applies an edit in one transaction. A text equal to another Entry's returns [KeyEditResult.Duplicate] before anything is
 * written; call again with `mergeIfDuplicate` after the user confirms Merge. The Entry ID stays valid: reads resolve a
 * merged ID.
 */
suspend fun ToriStore.save(d: EntryDraft, original: EntryDetail, mergeIfDuplicate: Boolean = false): KeyEditResult = write { tx ->
    val e = original
    val text = Capture.clean(d.text).text
    if (text != e.text) {
        val result = setEntryText(tx, e.id, text, mergeIfDuplicate)
        if (result != KeyEditResult.Saved) return@write result
    }
    if (nonEmpty(d.ipa) != e.ipa) setEntryIpa(tx, e.id, nonEmpty(d.ipa), AuthorRank.USER)
    if (nonEmpty(d.note) != e.note) setEntryNote(tx, e.id, nonEmpty(d.note))

    // Meanings: delete, edit, add, then renumber when the order changed.
    val kept = d.meanings.mapNotNull { it.sense }.toSet()
    for (s in e.senses) if (s.id !in kept) tx.delete(RecordType.SENSE, s.id)
    val order = ArrayList<ToriId>()
    for (m in d.meanings) {
        if (m.sense != null) {
            val old = e.senses.firstOrNull { it.id == m.sense }
            if (old != null && Triple(old.translation ?: "", old.definition ?: "", old.partOfSpeech ?: "") != Triple(m.translation, m.definition, m.partOfSpeech)) {
                editSense(tx, m.sense, nonEmpty(m.translation), nonEmpty(m.definition), nonEmpty(m.partOfSpeech))
            }
            order.add(m.sense)
        } else if (!m.isBlank) {
            order.add(addSense(tx, e.id, m.newSense, tx.newId(), AuthorRank.USER))
        }
    }
    // New Senses are appended; renumber only when the edited order differs from "kept in old order, then new".
    val natural = e.senses.map { it.id }.filter { it in kept } + order.filter { it !in kept }
    if (order != natural) order.forEachIndexed { i, id -> moveSense(tx, id, (i + 1).toDouble()) }

    // Sentences: delete removed ones, add new ones.
    val keptContexts = d.sentences.mapNotNull { it.context }.toSet()
    for (c in e.contexts) if (c.sentence != null && c.id !in keptContexts) tx.delete(RecordType.CONTEXT, c.id)
    for (s in d.sentences) {
        if (s.context != null) continue
        val sentence = nonEmpty(s.text) ?: continue
        val source = nonEmpty(s.source ?: "")?.let { source(tx, SourceInput(SourceInput.Kind.OTHER, title = it)) }
        addContext(tx, e.id, sentence, Capture.typedHighlight(sentence, text), source, tx.now)
    }

    // Tags by tag key.
    val wanted = d.tags.map(TextKey::tagKey).toSet()
    for (t in e.tags) if (TextKey.tagKey(t.name) !in wanted) setMembership(tx, e.id, t.id, present = false)
    val have = e.tags.map { TextKey.tagKey(it.name) }.toSet()
    for (name in d.tags) {
        val key = TextKey.tagKey(name)
        if (key.isNotEmpty() && key !in have) setMembership(tx, e.id, tagId(tx, name), present = true)
    }
    KeyEditResult.Saved
}

private fun nonEmpty(s: String): String? = s.trim().ifEmpty { null }
