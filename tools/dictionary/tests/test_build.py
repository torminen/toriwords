from toridict import build


def hw(lex, text, pos):
    return next(h for h in lex.headwords if (h.text, h.pos) == (text, pos))


def test_join_ranks_enwikt_by_sense_then_ruwikt_and_dedupes(lexicon):
    run = hw(lexicon, "run", "verb")
    assert [(t.text, t.origin) for t in run.translations] == [
        ("бежать", "enwikt"), ("бегать", "enwikt"), ("течь", "enwikt"), ("управлять", "ruwikt"), ("руководить", "ruwikt")]
    assert [s.gloss for s in run.senses][-1] == "To manage a business - or a project."  # second etymology merged
    assert [t.text for t in hw(lexicon, "run", "noun").translations] == ["бег", "пробег"]


def test_ru_phrase_joins_en_verb_through_pos_table(lexicon):
    assert [t.text for t in hw(lexicon, "run out", "verb").translations] == ["кончаться", "заканчиваться, иссякать"]
    assert not any(h.text == "run out" and h.pos == "phrase" for h in lexicon.headwords)


def test_unmatched_ru_entries_become_headwords(lexicon):
    follow = hw(lexicon, "follow up", "phrase")
    assert follow.ipa == "[ˌfɒləʊ ˈʌp]" and follow.is_phrase and [t.text for t in follow.translations] == ["преследовать"]
    assert hw(lexicon, "Elbonia", "unknown").translations


def test_proper_names_need_a_russian_translation(lexicon):
    texts = {h.text for h in lexicon.headwords}
    assert "Paris" not in texts and "Moscow" in texts


def test_layout_ids_forms_related(lexicon):
    rows = build.lay_out(lexicon)
    keys = [(r[2], r[3]) for r in rows.headword]
    assert keys == sorted(keys) and [r[0] for r in rows.headword] == list(range(1, len(keys) + 1))
    ids = {(r[1], r[3]): r[0] for r in rows.headword}
    run_v, color = ids[("run", "verb")], ids[("color", "noun")]
    assert ("ran", run_v, "past") in rows.form and ("colour", color, "British") in rows.form
    assert ("runs", run_v, "present singular third-person") in rows.form
    assert not any(f[0] == "run" for f in rows.form)
    # "sprint" (synonym) has no Russian translation, so it is not offered; "runner" is not a headword.
    assert [(r[1], r[2]) for r in rows.related if r[0] == run_v] == [(ids[("run out", "verb")], "phrase")]
    sense_of = {r[0]: (r[1], r[2]) for r in rows.sense}
    run_tr = [r for r in rows.translation_ru if r[1] == run_v]
    assert [(r[3], r[6], sense_of[r[2]][1] if r[2] else None) for r in run_tr] == [
        ("бежать", 1, 2), ("бегать", 2, 2), ("течь", 3, None), ("управлять", 4, None), ("руководить", 5, None)]
    assert next(r[4] for r in rows.translation_ru if r[3] == "Ёлка") == "елка"
    assert rows.example and rows.headword[[r[1] for r in rows.headword].index("run out")][4] == 9000


def test_prune_ladder(lexicon):
    assert build.PRUNE_STEPS == ["none", "examples", "rare-untranslated", "untranslated-50k", "untranslated-20k",
                                 "untranslated-10k", "related"]
    rows = build.lay_out(lexicon, "examples")
    assert not rows.example and rows.related
    texts = {r[1] for r in build.lay_out(lexicon, "rare-untranslated").headword}
    assert "sprint" not in texts and "thee" not in texts and {"run", "color", "follow up"} <= texts
    rows = build.lay_out(lexicon, "untranslated-10k")
    assert rows.related and not rows.example  # related rows outlive headword pruning
    last = build.lay_out(lexicon, "related")
    assert not last.related and not last.example and last.headword == rows.headword  # cumulative: keeps the 10k cut


def _tr(text):
    return build.Translation(text, None, "enwikt")


def _hw(text, pos, rank=None, translated=True):
    return build.Headword(text, text.lower(), pos, None, translations=[_tr("x")] if translated else [], freq_rank=rank)


def test_related_ranked_per_key_by_sense_kind_frequency():
    s0, s1 = build.Sense("first", ""), build.Sense("second", "")
    noun, verb = _hw("book", "noun", 5), _hw("book", "verb", 5)
    noun.senses, verb.senses = [s0], [s1, build.Sense("other", "")]
    verb_s0 = verb.senses[1]  # ordinal 1 of the verb
    noun.related = [("w2", "derived", s0), ("w1", "synonym", s0), ("late", "synonym", None), ("Fairbanks", "derived", s0)]
    verb.related = [("w1", "synonym", s1),  # also related to the noun: listed once, at its best place
                    ("w1", "related", s1),  # a w1 headword of another POS: the same word, still once
                    ("record", "synonym", s1), ("tome", "synonym", verb_s0), ("Dexter", "synonym", s1),
                    ("bare", "synonym", s1), ("w3", "related", s1)]
    targets = [_hw("w1", "noun", 10), _hw("w1", "verb", 10), _hw("w2", "noun", 20), _hw("w3", "noun", 30), _hw("late", "noun", 1),
               _hw("tome", "noun"), _hw("record", "adj", 3), _hw("record", "verb", 3), _hw("Dexter", "name"),
               _hw("bare", "noun", 1, translated=False),  # no RU translation: never offered
               _hw("Fairbanks", "noun", 1)]  # capitalised: only for a capitalised word
    rows = build.lay_out(build.Lexicon([noun, verb, *targets], []))
    ids = {(r[1], r[3]): r[0] for r in rows.headword}
    got = sorted((r for r in rows.related if r[0] in (ids["book", "noun"], ids["book", "verb"])), key=lambda r: r[3])
    # synonyms and related terms by sense: ordinal 0 of either POS (kind, then freq_rank), ordinal 1, headword-level;
    # derived terms after them (w2 is 6th, cut); the same POS as the source when the key has it ("record" verb, not adj);
    # no proper names, no capitalised targets; capped to 5
    assert [(r[1], r[2], r[3]) for r in got] == [
        (ids["record", "verb"], "synonym", 1), (ids["w1", "noun"], "synonym", 2), (ids["w3", "noun"], "related", 3),
        (ids["tome", "noun"], "synonym", 4), (ids["late", "noun"], "synonym", 5)]
    assert got[1][0] == ids["book", "noun"]  # w1: the noun's row (same order, lower target id)
    assert build.RELATED_LIMIT == 5


def test_keep_keys_selects_a_subset(lexicon):
    rows = build.lay_out(lexicon, keep_keys={"run", "sprint"})
    assert {r[1] for r in rows.headword} == {"run", "sprint"}
    assert all(r[1] <= len(rows.headword) for r in rows.related + rows.form)
