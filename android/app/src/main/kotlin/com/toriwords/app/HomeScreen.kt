package com.toriwords.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.toriwords.core.HomeState
import com.toriwords.core.ToriId
import com.toriwords.designsystem.LocalToriColors
import com.toriwords.designsystem.LogoMark
import com.toriwords.designsystem.ToriCard
import com.toriwords.store.TranslationState
import com.toriwords.store.WordRow

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(ui: HomeUi?, hidden: Set<ToriId>, push: (Route) -> Unit) {
    val colors = LocalToriColors.current
    Scaffold(
        containerColor = colors.background,
        topBar = {
            TopAppBar(
                title = {
                    val name = stringResource(R.string.app_name)
                    Row(
                        Modifier.clearAndSetSemantics { heading(); contentDescription = name },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        LogoMark(32.dp)
                        Text(name, style = MaterialTheme.typography.titleLarge)
                    }
                },
                actions = {
                    TextButton(onClick = { push(Route.Words()) }) { Text(stringResource(R.string.words)) }
                    IconButton(onClick = { push(Route.Settings) }) { Icon(Icons.Filled.Settings, stringResource(R.string.settings)) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.background),
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            AddField { push(Route.Add()) }
            if (ui == null) return@Column
            if (ui.state == HomeState.EMPTY) {
                FirstRunCard(onAdd = { push(Route.Add()) })
            } else {
                DueTodayBlock(ui, push)
                RecentlyAdded(ui.recent.filterNot { it.id in hidden }, push)
            }
        }
    }
}

@Composable
private fun AddField(onClick: () -> Unit) {
    Surface(onClick = onClick, shape = MaterialTheme.shapes.medium, color = LocalToriColors.current.neutralFill) {
        Text(
            stringResource(R.string.add_a_word_field),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 14.dp),
        )
    }
}

@Composable
private fun DueTodayBlock(ui: HomeUi, push: (Route) -> Unit) {
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    val next = nextReview(ui.nextDueInDays)
    val (headline, detail) = when (ui.state) {
        HomeState.DUE -> dueCounts(ui.toReview, ui.new) to
            if (ui.catchUp) pluralStringResource(R.plurals.welcome_back, ui.waiting, ui.waiting) else null
        HomeState.ALL_DONE -> stringResource(R.string.all_done_today) to next
        HomeState.NOTHING_DUE -> (next ?: stringResource(R.string.nothing_to_review_today)) to null
        HomeState.NONE_REVIEWABLE -> pluralStringResource(R.plurals.words_need_translation, ui.needsTranslation, ui.needsTranslation) to null
        HomeState.EMPTY -> return
    }
    val label = when (ui.state) {
        HomeState.ALL_DONE -> next?.let { stringResource(R.string.all_done_today_a11y, it) } ?: headline
        HomeState.NOTHING_DUE -> next?.let { stringResource(R.string.due_today_a11y, it) } ?: headline
        HomeState.NONE_REVIEWABLE -> headline
        else -> stringResource(R.string.due_today_a11y, headline)
    }
    val needsTranslation = ui.state == HomeState.NONE_REVIEWABLE
    ToriCard {
        Column(
            Modifier
                .fillMaxWidth()
                .clickable(onClickLabel = stringResource(if (needsTranslation) R.string.hint_opens_needs_translation else R.string.hint_opens_progress)) {
                    // ponytail: Progress is not built in M1, so the block opens nothing except in the needs-translation state.
                    if (needsTranslation) push(Route.Words(needsTranslation = true))
                }
                .clearAndSetSemantics { contentDescription = label },
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.due_today), style = MaterialTheme.typography.bodyMedium, color = secondary)
            Text(headline, style = MaterialTheme.typography.titleLarge)
            detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = secondary) }
        }
        if (ui.state == HomeState.DUE) {
            val hint = stringResource(R.string.hint_starts_review)
            Button(
                onClick = { push(Route.Review) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { onClick(label = hint, action = null) },
            ) { Text(stringResource(R.string.review)) }
        }
    }
}

@Composable
private fun RecentlyAdded(rows: List<WordRow>, push: (Route) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (rows.isNotEmpty()) {
            Text(stringResource(R.string.recently_added), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            rows.forEach { row ->
                Column(Modifier.fillMaxWidth().clickable { push(Route.Entry(row.id.toString())) }.padding(vertical = 4.dp)) {
                    Text(row.text, fontWeight = FontWeight.SemiBold)
                    Text(translationLine(row.translation), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        TextButton(onClick = { push(Route.Words()) }) { Text(stringResource(R.string.all_words)) }
    }
}

/** The empty-state card; without [onAdd] it is the hint under the empty Add field. */
@Composable
fun FirstRunCard(onAdd: (() -> Unit)?) {
    ToriCard {
        Text(stringResource(R.string.build_vocabulary), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.words_come_back), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        IconLine(Icons.Filled.Edit, stringResource(R.string.type_it_hint))
        IconLine(Icons.Filled.Share, stringResource(R.string.from_any_app_hint))
        IconLine(Icons.Filled.CheckCircle, stringResource(R.string.works_offline))
        onAdd?.let { Button(onClick = it, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.add_first_word)) } }
    }
}

@Composable
private fun IconLine(icon: ImageVector, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text)
    }
}

/** A word's second line (Home, Words): the primary translation or why there is none. */
@Composable
fun translationLine(t: TranslationState): String = when (t) {
    is TranslationState.Has -> t.text
    TranslationState.Pending -> stringResource(R.string.translation_pending)
    TranslationState.NotFound -> stringResource(R.string.no_translation_found_add_own)
    TranslationState.None -> stringResource(R.string.no_translation_yet)
}

@Composable
internal fun nextReview(inDays: Int?): String? = when {
    inDays == null || inDays <= 0 -> null
    inDays == 1 -> stringResource(R.string.next_review_tomorrow)
    else -> pluralStringResource(R.plurals.next_review_in_days, inDays, inDays)
}

@Composable
private fun dueCounts(toReview: Int, new: Int): String = when {
    toReview == 0 -> stringResource(R.string.due_new, new)
    new == 0 -> stringResource(R.string.due_to_review, toReview)
    else -> stringResource(R.string.due_to_review_and_new, toReview, new)
}
