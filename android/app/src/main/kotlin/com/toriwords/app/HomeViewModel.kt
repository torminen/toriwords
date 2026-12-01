package com.toriwords.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.toriwords.core.DayModel
import com.toriwords.core.HomeState
import com.toriwords.store.StoreReader
import com.toriwords.store.ToriStore
import com.toriwords.store.WordRow
import com.toriwords.store.WordsQuery
import com.toriwords.store.dailyQueue
import com.toriwords.store.words
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import java.util.TimeZone

/** What Home shows, read in one go (iOS `HomeSnapshot`). */
data class HomeUi(
    val state: HomeState,
    val toReview: Int,
    val new: Int,
    val catchUp: Boolean,
    val waiting: Int,
    /** Days from today to the next due day; null when nothing is scheduled. */
    val nextDueInDays: Int?,
    val recent: List<WordRow>,
    /** Only for [HomeState.NONE_REVIEWABLE]: "N words need a translation". */
    val needsTranslation: Int,
) {
    companion object {
        const val RECENT_LIMIT = 5

        suspend fun read(r: StoreReader, now: Long, utcOffsetMin: Int): HomeUi {
            val q = r.dailyQueue(now, utcOffsetMin)
            val today = DayModel.dayNumber(now, utcOffsetMin)
            // ponytail: `words` reads every row to show five; add a LIMIT query if Home gets slow with large vocabularies.
            val recent = if (q.homeState == HomeState.EMPTY) emptyList() else r.words(WordsQuery()).take(RECENT_LIMIT)
            val needs = if (q.homeState == HomeState.NONE_REVIEWABLE) r.words(WordsQuery(filter = WordsQuery.Filter.NeedsTranslation)).size else 0
            // Cards can lag a translated Sense (sync order), so never show "0 words need a translation".
            val state = if (q.homeState == HomeState.NONE_REVIEWABLE && needs == 0) HomeState.NOTHING_DUE else q.homeState
            return HomeUi(state, q.toReviewCount, q.newCount, q.catchUp, q.waiting, q.nextDueDay?.let { it - today }, recent, needs)
        }
    }
}

class HomeViewModel(
    private val store: ToriStore,
    /** Today's review day: a 04:00 rollover while Home is open re-reads it. */
    day: Flow<Int> = flowOf(0),
    private val now: () -> Long = System::currentTimeMillis,
    private val utcOffsetMin: (Long) -> Int = ::localOffsetMin,
) : ViewModel() {
    private val resumes = MutableStateFlow(0)

    /** Re-read on every committed write and on [refresh], so the day rolls over when Home comes back. */
    val state: StateFlow<HomeUi?> = combine(store.version, resumes, day) { _, _, _ -> }
        .mapLatest {
            val t = now()
            store.read { HomeUi.read(it, t, utcOffsetMin(t)) }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun refresh() {
        resumes.value++
    }
}

fun localOffsetMin(at: Long): Int = TimeZone.getDefault().getOffset(at) / 60_000
