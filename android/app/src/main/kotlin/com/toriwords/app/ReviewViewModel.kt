package com.toriwords.app

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.toriwords.core.CardDirection
import com.toriwords.core.DayModel
import com.toriwords.core.Highlight
import com.toriwords.core.HomeState
import com.toriwords.core.Rating
import com.toriwords.core.ReviewSession
import com.toriwords.core.SentenceRotation
import com.toriwords.core.ToriId
import com.toriwords.store.EntryStatus
import com.toriwords.store.StoreReader
import com.toriwords.store.ToriStore
import com.toriwords.store.cardEntry
import com.toriwords.store.commitAnswer
import com.toriwords.store.dailyQueue
import com.toriwords.store.entry
import com.toriwords.store.queueInput
import com.toriwords.store.setStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.random.Random

/** What one card shows; read fresh each time the card appears, so an edit shows at once. */
data class CardContent(
    val card: ReviewSession.Card,
    val direction: CardDirection,
    val word: String,
    val ipa: String?,
    val partOfSpeech: String?,
    /** Distinct, in Sense order. */
    val translations: List<String>,
    val definitions: List<String>,
    /** Any sentence for recognition; only highlighted ones for recall and cloze. */
    val frontSentence: Sentence?,
    /** The front's sentence, or the rotated one when the front had none. */
    val backSentence: Sentence?,
) {
    data class Sentence(val text: String, val highlight: Highlight?, val source: String?)
}

/**
 * Review session (product.md §5.6, scheduler.md §Review session). The last answer stays undoable until it is committed:
 * on the next answer, Learn more, [close], reaching All done, or [commitPending] from the activity's `onStop`. Commits
 * run in [commits] (the app scope) under [NonCancellable], one after another, so leaving the screen cannot cut them.
 *
 * [practice] (scheduler.md §Practice): today's answered cards, shuffled, each once; answers are never committed. ⋮ actions
 * still change the word and drop its cards from the session.
 *
 * `answerMs` is measured on [elapsed] (monotonic, scheduler.md); [now] gives only `reviewedAt`. [Ui.swipeDemo] asks the
 * screen to play the once-ever swipe demo on the flipped card (ui.md §5.3); the flag is read before the first card shows.
 */
class ReviewViewModel(
    private val store: ToriStore,
    private val deletion: PendingDeletion,
    private val commits: CoroutineScope,
    private val practice: Boolean = false,
    private val now: () -> Long = System::currentTimeMillis,
    private val elapsed: () -> Long = SystemClock::elapsedRealtime,
    private val utcOffsetMin: (Long) -> Int = ::localOffsetMin,
    /** True exactly once per device: the one-time reminder offer (product.md §5.14). */
    private val claimReminderOffer: suspend () -> Boolean = { false },
    /** The once-ever Review swipe demo already played on this device; [markSwipeDemoShown] records that it did. */
    private val swipeDemoShown: suspend () -> Boolean = { true },
    private val markSwipeDemoShown: suspend () -> Unit = {},
) : ViewModel() {
    sealed interface Screen {
        data object Loading : Screen
        data class Card(val content: CardContent) : Screen
        data class AllDone(val summary: ReviewSession.Summary, val nextDueInDays: Int?, val canLearnMore: Boolean) : Screen
        data class PracticeDone(val summary: ReviewSession.Summary) : Screen
        data class NothingDue(val nextDueInDays: Int?, val canLearnMore: Boolean) : Screen
        data object NothingAdded : Screen
    }

    data class Ui(
        val screen: Screen = Screen.Loading,
        val flipped: Boolean = false,
        val position: Int = 0,
        val total: Int = 0,
        val canUndo: Boolean = false,
        val failed: Boolean = false,
        val practice: Boolean = false,
        /** The reminder offer sheet over All done (first finished session ever). */
        val reminderOffer: Boolean = false,
        /** The swipe demo has never been played on this device. */
        val swipeDemo: Boolean = false,
    )

    private val _ui = MutableStateFlow(Ui(practice = practice))
    val ui: StateFlow<Ui> = _ui

    private var session = ReviewSession(emptyList(), emptySet())
    private var shownAt = 0L
    private var extraNewBatches = 0
    private var lastCommit: Job? = null

    init {
        perform { start() }
        // An edit (⋮ Edit), a sync or a delete elsewhere: re-read the card on screen, keeping its flip.
        viewModelScope.launch {
            combine(store.version, deletion.hidden) { _, _ -> }.drop(1).collect {
                if (_ui.value.screen is Screen.Card) showCurrent(resetTimer = false, keepFlip = true)
            }
        }
    }

    private suspend fun start() {
        val demo = !swipeDemoShown()
        _ui.update { it.copy(swipeDemo = demo) }
        val t = now()
        val (queue, fresh) = store.read { r -> r.dailyQueue(t, utcOffsetMin(t)) to newEntries(r) }
        if (practice) {
            session = ReviewSession(cards(queue.answeredToday.shuffled(Random)), emptySet(), reshowsForgot = false)
            return showCurrent()
        }
        if (queue.sessionOrder.isEmpty()) {
            val screen = if (queue.homeState == HomeState.EMPTY) {
                Screen.NothingAdded
            } else {
                Screen.NothingDue(queue.nextDueDay?.let { it - DayModel.dayNumber(t, utcOffsetMin(t)) }, queue.canLearnMore)
            }
            _ui.update { it.copy(screen = screen) }
            return
        }
        session = ReviewSession(cards(queue.sessionOrder), fresh)
        showCurrent()
    }

    fun flip() {
        if (_ui.value.screen is Screen.Card) _ui.update { it.copy(flipped = true) }
    }

    fun grade(rating: Rating) {
        if (_ui.value.screen !is Screen.Card || !_ui.value.flipped) return
        val t = now()
        session.answer(rating, t, utcOffsetMin(t), elapsed() - shownAt)?.let(::commit)
        perform { showCurrent() }
    }

    fun undo() {
        session.undo()
        perform { showCurrent() }
    }

    /** ✕, Back, Done, or leaving for Add: keeps every answer given. */
    fun close() = commitPending()

    /** Session end, or the app leaving the foreground. */
    fun commitPending() {
        session.flush()?.let(::commit)
        _ui.update { it.copy(canUndo = false) }
    }

    fun setStatus(status: EntryStatus) {
        val c = (_ui.value.screen as? Screen.Card)?.content ?: return
        session.remove(c.card.entry)
        perform {
            store.setStatus(listOf(c.card.entry), status)
            showCurrent()
        }
    }

    /** After the confirm dialog. Undo keeps the word, but its cards stay out of this session. */
    fun delete() {
        val c = (_ui.value.screen as? Screen.Card)?.content ?: return
        session.remove(c.card.entry)
        deletion.schedule(listOf(c.card.entry), c.word)
        perform { showCurrent() }
    }

    /** One more batch of new words for this session only. */
    fun learnMore() {
        commitPending()
        extraNewBatches++
        perform {
            lastCommit?.join()
            val t = now()
            val (queue, fresh) = store.read { r -> r.dailyQueue(t, utcOffsetMin(t), extraNewBatches) to newEntries(r) }
            val more = cards(queue.new)
            if (session.isFinished && session.summary.reviewed == 0) session = ReviewSession(more, fresh) else session.append(more)
            showCurrent()
        }
    }

    /** The screen started the swipe demo: it never plays again on this device. */
    fun swipeDemoStarted() {
        _ui.update { it.copy(swipeDemo = false) }
        commits.launch { markSwipeDemoShown() }
    }

    fun dismissError() = _ui.update { it.copy(failed = false) }

    private suspend fun showCurrent(resetTimer: Boolean = true, keepFlip: Boolean = false) {
        while (true) {
            val card = session.current ?: return finish()
            val content = load(card)
            if (session.current != card) continue // answered or removed while reading
            if (content == null) {
                // Entry deleted, hidden or excluded meanwhile: its cards leave the list.
                session.remove(card.entry)
                continue
            }
            if (resetTimer) shownAt = elapsed()
            val sameCard = (_ui.value.screen as? Screen.Card)?.content?.card == card
            _ui.update {
                it.copy(
                    screen = Screen.Card(content),
                    flipped = keepFlip && sameCard && it.flipped,
                    position = session.position,
                    total = session.total,
                    canUndo = session.canUndo,
                )
            }
            return
        }
    }

    private suspend fun finish() {
        commitPending()
        if (practice) return _ui.update { it.copy(screen = Screen.PracticeDone(session.summary), flipped = false) }
        lastCommit?.join()
        val t = now()
        val queue = store.read { it.dailyQueue(t, utcOffsetMin(t)) }
        val next = queue.nextDueDay?.let { it - DayModel.dayNumber(t, utcOffsetMin(t)) }
        _ui.update { it.copy(screen = Screen.AllDone(session.summary, next, queue.canLearnMore), flipped = false) }
        if (session.summary.reviewed > 0 && claimReminderOffer()) _ui.update { it.copy(reminderOffer = true) }
    }

    fun dismissReminderOffer() = _ui.update { it.copy(reminderOffer = false) }

    /** A widget or reminder tap reached this Review: a finished one starts over with today's queue. */
    fun restartIfFinished() {
        val s = _ui.value.screen
        if (practice || s is Screen.Card || s is Screen.Loading) return
        extraNewBatches = 0
        _ui.update { Ui() }
        perform { start() }
    }

    private fun commit(a: ReviewSession.Answer) {
        if (practice) return
        val previous = lastCommit
        lastCommit = commits.launch(NonCancellable) {
            previous?.join()
            try {
                store.commitAnswer(a.card.id, a.rating, a.reviewedAt, a.utcOffsetMin, a.answerMs)
            } catch (e: Exception) {
                _ui.update { it.copy(failed = true) }
            }
        }
    }

    private fun perform(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(failed = true) }
            }
        }
    }

    private suspend fun cards(ids: List<ToriId>): List<ReviewSession.Card> = store.read { r -> ids.mapNotNull { id -> r.cardEntry(id)?.let { ReviewSession.Card(id, it) } } }

    private suspend fun load(card: ReviewSession.Card): CardContent? {
        if (card.entry in deletion.hidden.value) return null
        val e = store.read { it.entry(card.entry) } ?: return null
        if (e.status != EntryStatus.ACTIVE) return null
        val detail = e.cards.firstOrNull { it.id == card.id } ?: return null
        val rotation = e.contexts.map { SentenceRotation.Context(it.id, it.capturedAt, !it.sentence.isNullOrEmpty(), it.highlight != null) }
        fun sentence(id: ToriId?): CardContent.Sentence? {
            val c = e.contexts.firstOrNull { it.id == id } ?: return null
            return CardContent.Sentence(c.sentence ?: return null, c.highlight, c.sourceTitle ?: c.sourceUrl?.let(::host))
        }
        val front = SentenceRotation.pick(rotation, detail.reps, needsHighlight = detail.direction != CardDirection.RECOGNITION)
        val back = front ?: SentenceRotation.pick(rotation, detail.reps, needsHighlight = false)
        return CardContent(
            card = card,
            direction = detail.direction,
            word = e.text,
            ipa = e.ipa,
            partOfSpeech = e.senses.firstNotNullOfOrNull { it.partOfSpeech },
            translations = e.senses.mapNotNull { it.translation?.ifEmpty { null } }.distinct(),
            definitions = e.senses.mapNotNull { it.definition?.ifEmpty { null } }.distinct(),
            frontSentence = sentence(front),
            backSentence = sentence(back),
        )
    }

    /** Entries with no rated log yet: answering one of their cards introduces a new word (summary). */
    private suspend fun newEntries(r: StoreReader): Set<ToriId> {
        val (entries, logs) = r.queueInput()
        val answered = logs.filter { it.rating != null }.map { it.cardId }.toSet()
        return entries.filter { e -> e.cards.none { it.id in answered } }.map { it.id }.toSet()
    }
}

private fun host(url: String): String? = runCatching { java.net.URI(url).host }.getOrNull()
