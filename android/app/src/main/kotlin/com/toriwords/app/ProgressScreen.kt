package com.toriwords.app

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.toriwords.designsystem.LocalToriColors
import com.toriwords.designsystem.ToriCard
import com.toriwords.designsystem.ToriTopBar
import com.toriwords.store.ProgressSummary
import com.toriwords.store.WordStage

/** Progress (ui.md §4.9). No XP, levels or streaks. */
@Composable
fun ProgressScreen(p: ProgressSummary?, push: (Route) -> Unit, onPractice: () -> Unit, onBack: () -> Unit) {
    val colors = LocalToriColors.current
    Scaffold(
        containerColor = colors.background,
        topBar = { ToriTopBar(stringResource(R.string.progress), onBack, stringResource(R.string.back)) },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when {
                p == null -> {}
                // The vocabulary emptied while the screen was open.
                p.isEmpty -> ToriCard {
                    Text(stringResource(R.string.build_vocabulary), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.words_come_back), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(onClick = { push(Route.Add()) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.add_a_word)) }
                }
                else -> Content(p, push, onPractice)
            }
        }
    }
}

@Composable
private fun Content(p: ProgressSummary, push: (Route) -> Unit, onPractice: () -> Unit) {
    Header(R.string.progress_today)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Tile(p.today.cardsReviewed, R.string.progress_reviewed, Modifier.weight(1f))
        Tile(p.today.stillDue, R.string.progress_still_due, Modifier.weight(1f))
        Tile(p.today.newWordsIntroduced, R.string.progress_new_words, Modifier.weight(1f))
    }
    if (p.today.cardsReviewed > 0) {
        OutlinedButton(onClick = onPractice, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.practice_todays_words)) }
        Caption(R.string.practice_footer)
    }

    Header(R.string.progress_vocabulary)
    for ((stage, label) in VOCABULARY_ROWS) {
        ListItem(
            headlineContent = { Text(stringResource(label)) },
            trailingContent = { Text((p.vocabulary[stage] ?: 0).toString(), style = MaterialTheme.typography.bodyLarge) },
            colors = ListItemDefaults.colors(containerColor = LocalToriColors.current.background),
            modifier = Modifier.clickable { push(Route.Words(stage)) },
        )
    }

    Header(R.string.progress_activity)
    Bars(p.activity, stringResource(R.string.progress_activity_caption))
    Caption(R.string.progress_activity_caption)

    Header(R.string.progress_captured)
    Bars(p.capturedPerWeek, stringResource(R.string.progress_captured_caption))
    Caption(R.string.progress_captured_caption)

    if (p.topSources.isNotEmpty()) {
        Header(R.string.progress_top_sources)
        for (s in p.topSources) {
            ListItem(
                headlineContent = { Text(s.label) },
                trailingContent = { Text(s.entryCount.toString(), style = MaterialTheme.typography.bodyLarge) },
                colors = ListItemDefaults.colors(containerColor = LocalToriColors.current.background),
            )
        }
    }
}

private val VOCABULARY_ROWS = listOf(
    WordStage.NEW to R.string.stage_new,
    WordStage.LEARNING to R.string.stage_learning,
    WordStage.KNOWN_WELL to R.string.stage_known_well,
    WordStage.KNOWN to R.string.stage_already_known,
    WordStage.PAUSED to R.string.stage_paused,
)

@Composable
private fun Header(@StringRes text: Int) {
    Text(
        stringResource(text),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp).semantics { heading() },
    )
}

@Composable
private fun Caption(@StringRes text: Int) {
    Text(stringResource(text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Tile(value: Int, @StringRes label: Int, modifier: Modifier) {
    val text = stringResource(label)
    Surface(modifier.clearAndSetSemantics { contentDescription = "$value $text" }, shape = MaterialTheme.shapes.large, color = LocalToriColors.current.surface) {
        Column(Modifier.padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value.toString(), style = MaterialTheme.typography.headlineSmall)
            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Oldest-first bar chart scaled to the largest value; TalkBack reads [description]. */
@Composable
private fun Bars(values: List<Int>, description: String) {
    val max = values.maxOrNull()?.coerceAtLeast(1) ?: 1
    val color = MaterialTheme.colorScheme.primary
    Row(
        Modifier.fillMaxWidth().height(120.dp).clearAndSetSemantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        for (v in values) {
            Box(Modifier.weight(1f).fillMaxHeight(v.toFloat() / max).background(color, RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp)))
        }
    }
}
