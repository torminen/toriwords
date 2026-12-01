import SwiftUI
import ToriCore
import ToriEnrichment
import ToriStore
import ToriUI

/// Related words: a List section with up to 8 rows with + Add and ✕; saved ones show "✓ In vocabulary".
/// Hidden when the dictionary knows none. ✕ hides a row for this screen only (not stored).
/// Each word is its own List row: buttons inside one row would all fire on a tap.
struct RelatedWords: View {
    let word: String
    var title: Text?
    @Environment(AppEnvironment.self) private var env
    @State private var saved: Set<String> = []
    @State private var dismissed: Set<String> = []
    @State private var preview: Completion?

    static let limit = 8

    /// Read in `body`, not in `.task`: in a List an empty Group has no rows, so a `.task` on it never runs.
    private var items: [Completion] { env.dictionarySearch.related(to: word, limit: Self.limit) }

    var body: some View {
        let items = self.items
        let visible = items.filter { !dismissed.contains($0.text) }
        if !visible.isEmpty {
            Section {
                // The header row carries the section's task and sheet: it is the one view always present.
                VStack(alignment: .leading, spacing: Spacing.s) {
                    (title ?? Text("Related words")).font(Typography.heading).accessibilityAddTraits(.isHeader)
                    if visible.allSatisfy({ saved.contains(TextKey.matchKey($0.text)) }) {
                        Text("You have all related words").font(Typography.secondary).foregroundStyle(Palette.textSecondary)
                    }
                }
                .task(id: word) { refreshSaved(items) }
                .sheet(item: $preview) { item in
                    RelatedPreview(item: item, definition: env.dictionarySearch.primarySense(of: item)?.definition,
                                   isSaved: saved.contains(TextKey.matchKey(item.text))) { add(item) }
                }
                ForEach(visible, id: \.text) { row($0) }
            }
        }
    }

    private func row(_ item: Completion) -> some View {
        let isSaved = saved.contains(TextKey.matchKey(item.text))
        return HStack(spacing: Spacing.m) {
            Button { preview = item } label: {
                VStack(alignment: .leading, spacing: 2) {
                    Text(verbatim: item.text).font(Typography.body.weight(.semibold)).foregroundStyle(Palette.text)
                    if let t = item.translation {
                        Text(verbatim: t).font(Typography.secondary).foregroundStyle(Palette.textSecondary)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            if isSaved {
                Badge("✓ In vocabulary", fill: Palette.successFill)
            } else {
                Button("Add") { add(item) }.font(Typography.body.weight(.semibold))
                    .buttonStyle(.borderless)
                Button { dismissed.insert(item.text) } label: { Image(systemName: "xmark") }
                    .buttonStyle(.borderless)
                    .foregroundStyle(Palette.textSecondary)
                    .accessibilityLabel(Text("Hide \(item.text)"))
            }
        }
        .frame(minHeight: 44)
    }

    private func refreshSaved(_ items: [Completion]) {
        guard let store = env.store else { return }
        saved = Set(items.compactMap { item in
            (try? store.read { try $0.entryID(matching: item.text) }).flatMap { $0 }.map { _ in TextKey.matchKey(item.text) }
        })
    }

    /// One-tap add with the primary translation and no sentence; source "Suggested from '<word>'".
    private func add(_ item: Completion) {
        guard let store = env.store else { return }
        // Rank-1 dictionary variant with its provenance (version, headword key, sense); none → enrichment fills it.
        let senses = env.dictionarySearch.primarySense(of: item).map { [$0] } ?? []
        _ = try? store.capture(CaptureInput(term: item.text, capturedAt: Now.ms, origin: "typed", senses: senses,
                                            source: SourceInput(kind: .suggested, title: word)))
        env.didChangeWords()
        refreshSaved(items)
        if let enrichment = env.enrichment { Task { _ = try? await enrichment.runPending() } }
    }
}

extension Completion: @retroactive Identifiable {
    public var id: String { text }
}

/// Tapping a related word: word with ▶, part of speech, translation, Add to my words, Close (proposal).
private struct RelatedPreview: View {
    let item: Completion
    let definition: String?
    let isSaved: Bool
    let add: () -> Void
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.m) {
            HStack(alignment: .firstTextBaseline) {
                Text(verbatim: item.text).font(Typography.cardWord)
                SpeakButton(item.text)
            }
            if let pos = item.partOfSpeech {
                Text(verbatim: pos).font(Typography.secondary).foregroundStyle(Palette.textSecondary)
            }
            if let t = item.translation { Text(verbatim: t).font(Typography.heading) }
            if let d = definition { Text(verbatim: d).font(Typography.body).foregroundStyle(Palette.textSecondary) }
            Spacer(minLength: Spacing.l)
            if isSaved {
                Badge("✓ In vocabulary", fill: Palette.successFill)
            } else {
                Button("Add to my words") { add(); dismiss() }.buttonStyle(.toriPrimary)
            }
            Button("Close") { dismiss() }.frame(maxWidth: .infinity, minHeight: 44)
        }
        .padding(Spacing.xl)
        .presentationDetents([.medium])
    }
}
