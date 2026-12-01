package com.toriwords.app

import android.animation.ValueAnimator
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.toriwords.core.CardDirection
import com.toriwords.core.Rating
import com.toriwords.designsystem.Haptics
import com.toriwords.designsystem.LocalToriColors
import com.toriwords.designsystem.ToriBadge
import com.toriwords.store.DeviceSettings
import com.toriwords.store.EntryStatus
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlin.math.abs

/** The card tilts 1° per this much drag (ui.md §5.3); at [GRADE_DEGREES] a release grades. */
private val DP_PER_DEGREE = 15.dp
private const val GRADE_DEGREES = 10f

/** Swipe demo nudge distance (ui.md §5.3). */
private val DEMO_NUDGE = 70.dp

/**
 * Review (ui.md §4.4): own header, no top app bar. [onClose] runs after the pending answer is committed (✕, Back, Done).
 */
@Composable
fun ReviewScreen(
    vm: ReviewViewModel,
    ui: ReviewViewModel.Ui,
    autoPlay: Boolean,
    onClose: () -> Unit,
    onEdit: (String) -> Unit,
    onAddWord: () -> Unit,
    onTurnOnReminder: (minutes: Int) -> Unit = {},
) {
    val close = {
        vm.close()
        onClose()
    }
    BackHandler(onBack = close)
    SpeechLifecycle()
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp).padding(bottom = 16.dp)) {
        Header(vm, ui, close, onEdit)
        when (val s = ui.screen) {
            ReviewViewModel.Screen.Loading -> {}
            is ReviewViewModel.Screen.Card -> CardSession(s.content, ui.flipped, ui.swipeDemo, autoPlay, vm::flip, vm::grade, vm::swipeDemoStarted)
            is ReviewViewModel.Screen.AllDone -> Finished(
                stringResource(R.string.all_done_today),
                stringResource(R.string.session_summary, s.summary.reviewed, s.summary.remembered, s.summary.newWords),
                s.nextDueInDays,
                s.canLearnMore,
                vm::learnMore,
                close,
            )
            is ReviewViewModel.Screen.PracticeDone -> Finished(
                stringResource(R.string.practice_done),
                stringResource(R.string.practice_summary, s.summary.reviewed, s.summary.remembered),
                null,
                false,
                {},
                close,
            )
            is ReviewViewModel.Screen.NothingDue ->
                Finished(stringResource(R.string.nothing_to_review_today), null, s.nextDueInDays, s.canLearnMore, vm::learnMore, close)
            ReviewViewModel.Screen.NothingAdded -> Column(
                Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            ) {
                Text(stringResource(R.string.add_words_to_start), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                Button(onClick = {
                    vm.close()
                    onAddWord()
                }) { Text(stringResource(R.string.add_a_word)) }
            }
        }
    }
    // The permission launcher lives here, not in the sheet: the sheet leaves composition before the result arrives.
    var offerMinutes by rememberSaveable { mutableIntStateOf(DeviceSettings.DEFAULT_REMINDER_MINUTES) }
    val turnOnReminder = rememberReminderTurnOn { onTurnOnReminder(offerMinutes) }
    if (ui.reminderOffer) {
        ReminderOfferSheet(onTurnOn = {
            offerMinutes = it
            turnOnReminder()
        }, onDismiss = vm::dismissReminderOffer)
    }
    if (ui.failed) {
        AlertDialog(
            onDismissRequest = vm::dismissError,
            title = { Text(stringResource(R.string.something_went_wrong)) },
            confirmButton = { TextButton(onClick = vm::dismissError) { Text(stringResource(R.string.ok)) } },
        )
    }
}

@Composable
private fun Header(vm: ReviewViewModel, ui: ReviewViewModel.Ui, close: () -> Unit, onEdit: (String) -> Unit) {
    val card = (ui.screen as? ReviewViewModel.Screen.Card)?.content
    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Row(Modifier.align(Alignment.CenterStart)) {
            IconButton(onClick = close) { Icon(Icons.Filled.Close, stringResource(R.string.close)) }
            if (ui.canUndo) {
                IconButton(onClick = vm::undo) {
                    Icon(painterResource(R.drawable.ic_undo), stringResource(R.string.undo_last_answer))
                }
            }
        }
        if (card != null) {
            val a11y = stringResource(R.string.card_n_of_m, ui.position, ui.total)
            Text(
                if (ui.practice) stringResource(R.string.practice_position, ui.position, ui.total) else "${ui.position} / ${ui.total}",
                color = LocalToriColors.current.textSecondary,
                modifier = Modifier.align(Alignment.Center).semantics { contentDescription = a11y },
            )
        }
        if (card != null && ui.flipped) {
            Box(Modifier.align(Alignment.CenterEnd)) { CardMenu(vm, card.word) { onEdit(card.card.entry.toString()) } }
        }
    }
}

/** ⋮ on the back: Edit, I already know this, Pause, Delete (confirmed). */
@Composable
private fun CardMenu(vm: ReviewViewModel, word: String, edit: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    IconButton(onClick = { expanded = true }) { Icon(Icons.Filled.MoreVert, stringResource(R.string.more)) }
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
        listOf<Pair<Int, () -> Unit>>(
            R.string.edit to edit,
            R.string.i_already_know_this to { vm.setStatus(EntryStatus.KNOWN) },
            R.string.pause to { vm.setStatus(EntryStatus.PAUSED) },
            R.string.delete to { confirmDelete = true },
        ).forEach { (label, action) ->
            DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = {
                expanded = false
                action()
            })
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.delete_word_title, word)) },
            text = { Text(stringResource(R.string.delete_word_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    vm.delete()
                }) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/**
 * The card (ui.md §5.3): tap flips; after the flip it follows a horizontal drag and tilts, a release past 10° (or a
 * button) flies it off to its side, and only then is it graded; the next card grows in. With [swipeDemo], the first flip
 * nudges the card right, then left, then back (skipped with Remove animations); a drag or a button cuts it short.
 */
@Composable
private fun androidx.compose.foundation.layout.ColumnScope.CardSession(
    content: CardContent,
    flipped: Boolean,
    swipeDemo: Boolean,
    autoPlay: Boolean,
    onFlip: () -> Unit,
    onGrade: (Rating) -> Unit,
    onSwipeDemoStarted: () -> Unit,
) {
    val c = LocalToriColors.current
    val scope = rememberCoroutineScope()
    val pxPerDegree = with(LocalDensity.current) { DP_PER_DEGREE.toPx() }
    val flyOff = with(LocalDensity.current) { 1000.dp.toPx() }
    val nudge = with(LocalDensity.current) { DEMO_NUDGE.toPx() }
    val view = LocalView.current
    val x = remember(content.card) { Animatable(0f) }
    val grow = remember(content.card) { Animatable(0.9f) }
    var flying by remember(content.card) { mutableStateOf(false) }
    val tts = LocalTts.current
    LaunchedEffect(content.card) { tts.stop() }
    // Auto-play on reveal (product.md §5.12): once per flip, silent while the ringer is on silent or vibrate. Saveable, so
    // showing the revealed card again (rotation, back from Edit) does not speak again.
    var spokenFlip by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(content.card, flipped) {
        val key = content.card.toString()
        if (!flipped) {
            spokenFlip = null
        } else if (spokenFlip != key) {
            spokenFlip = key
            if (autoPlay) tts.speakOnReveal(content.word)
        }
    }
    LaunchedEffect(content.card) { grow.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow)) }
    // Keyed on the flip only: starting the demo clears [swipeDemo], which must not cancel it.
    val demo = remember(content.card) { arrayOfNulls<Job>(1) }
    LaunchedEffect(content.card, flipped) {
        if (!flipped || !swipeDemo || !ValueAnimator.areAnimatorsEnabled()) return@LaunchedEffect
        demo[0] = coroutineContext.job
        onSwipeDemoStarted()
        delay(400)
        x.animateTo(nudge, tween(350))
        x.animateTo(-nudge, tween(450))
        x.animateTo(0f, spring(dampingRatio = 0.6f))
    }
    val rotation by animateFloatAsState(if (flipped) 180f else 0f, tween(350), label = "flip")
    val tapToShow = stringResource(R.string.tap_to_show_answer)

    fun fly(rating: Rating, velocity: Float = 0f) {
        if (flying) return
        flying = true
        demo[0]?.cancel()
        scope.launch {
            val target = if (rating == Rating.REMEMBERED) flyOff else -flyOff
            x.animateTo(target, spring(stiffness = Spring.StiffnessMediumLow), initialVelocity = velocity)
            onGrade(rating)
        }
    }

    Box(
        Modifier
            .weight(1f)
            .fillMaxWidth()
            .padding(vertical = 16.dp)
            .graphicsLayer {
                translationX = x.value
                rotationZ = x.value / pxPerDegree
                scaleX = grow.value
                scaleY = grow.value
                alpha = (grow.value - 0.9f) * 10f
            }
            .pointerInput(content.card, flipped) {
                if (!flipped) return@pointerInput
                val tracker = VelocityTracker()
                // Past the grade angle a grade is armed; the detent haptic plays on every change, and a release
                // grades exactly when armed, so it always matches the last tick felt (architecture.md §9.2).
                var armed = false
                detectHorizontalDragGestures(
                    onDragStart = {
                        demo[0]?.cancel()
                        tracker.resetTracking()
                        armed = false
                    },
                    onDragEnd = {
                        val degrees = x.value / pxPerDegree
                        when {
                            flying -> {}
                            armed -> fly(if (degrees > 0) Rating.REMEMBERED else Rating.FORGOT, tracker.calculateVelocity().x)
                            else -> scope.launch { x.animateTo(0f, spring(dampingRatio = 0.6f)) }
                        }
                    },
                    onDragCancel = { scope.launch { x.animateTo(0f, spring(dampingRatio = 0.6f)) } },
                ) { change, dx ->
                    if (flying) return@detectHorizontalDragGestures
                    tracker.addPosition(change.uptimeMillis, change.position)
                    val next = x.value + dx
                    if ((abs(next / pxPerDegree) >= GRADE_DEGREES) != armed) {
                        armed = !armed
                        Haptics.detent(view, armed)
                    }
                    scope.launch { x.snapTo(next) }
                }
            },
    ) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = c.surface,
            tonalElevation = 2.dp,
            shadowElevation = 2.dp,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    rotationY = rotation
                    cameraDistance = 12f * density
                }
                .clickable(enabled = !flipped, onClickLabel = tapToShow, onClick = onFlip),
        ) {
            // Past 90° the back faces the user; turn it so it doesn't read mirrored.
            if (rotation <= 90f) {
                CardFront(content)
            } else {
                Box(Modifier.graphicsLayer { rotationY = 180f }) { CardBack(content) }
            }
        }
        val degrees = x.value / pxPerDegree
        SwipeLabel(stringResource(R.string.remembered_arrow), c.successFill, c.success, degrees, outsideStart = true, Modifier.align(Alignment.CenterStart))
        SwipeLabel(stringResource(R.string.forgot_arrow), c.danger.copy(alpha = 0.15f), c.danger, -degrees, outsideStart = false, Modifier.align(Alignment.CenterEnd))
    }

    val enabled = flipped && !flying
    Row(
        Modifier.fillMaxWidth().graphicsLayer { alpha = if (flipped) 1f else 0f },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Button(
            onClick = { fly(Rating.FORGOT) },
            enabled = enabled,
            colors = ButtonDefaults.buttonColors(containerColor = c.danger, contentColor = Color.White),
            modifier = Modifier.weight(1f).heightIn(min = 52.dp),
        ) { Text(stringResource(R.string.forgot)) }
        Button(
            onClick = { fly(Rating.REMEMBERED) },
            enabled = enabled,
            colors = ButtonDefaults.buttonColors(containerColor = c.success, contentColor = Color.White),
            modifier = Modifier.weight(1f).heightIn(min = 52.dp),
        ) { Text(stringResource(R.string.remembered)) }
    }
}

/**
 * Sits just outside the card's edge at mid-height (left of it for "Remembered →", right for "← Forgot") and moves and
 * tilts with the card. Grows from 70 % and fades in with the tilt toward its side; fully shown at 10°. Not read by TalkBack.
 */
@Composable
private fun SwipeLabel(text: String, fill: Color, ink: Color, degrees: Float, outsideStart: Boolean, modifier: Modifier) {
    val progress = (degrees / GRADE_DEGREES).coerceIn(0f, 1f)
    if (progress == 0f) return
    ToriBadge(
        text,
        fill,
        ink,
        modifier
            .layout { measurable, constraints ->
                val p = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                val gap = 12.dp.roundToPx()
                layout(p.width, p.height) { p.place(if (outsideStart) -p.width - gap else p.width + gap, 0) }
            }.graphicsLayer {
                alpha = progress
                scaleX = 0.7f + 0.3f * progress
                scaleY = scaleX
            },
    )
}

@Composable
private fun CardFront(content: CardContent) {
    val c = LocalToriColors.current
    val tap = stringResource(R.string.tap_to_show_answer)
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        val s = content.frontSentence
        val translations = @Composable {
            Text(content.translations.joinToString(", "), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        }
        when (content.direction) {
            CardDirection.RECOGNITION -> {
                Spacer(Modifier.weight(1f))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(content.word, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
                    SpeakerButton(content.word, s?.text)
                }
                s?.let { Text(sentenceText(it, blank = false, c.accent), color = c.textSecondary, textAlign = TextAlign.Center) }
                Spacer(Modifier.weight(1f))
            }
            CardDirection.RECALL -> {
                Text(stringResource(R.string.say_it_in_english), style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
                Spacer(Modifier.weight(1f))
                translations()
                s?.let { Text(sentenceText(it, blank = true, c.accent), color = c.textSecondary, textAlign = TextAlign.Center) }
                Spacer(Modifier.weight(1f))
            }
            CardDirection.CLOZE -> {
                Spacer(Modifier.weight(1f))
                if (s != null) {
                    Text(sentenceText(s, blank = true, c.accent), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                    Text(stringResource(R.string.fill_in_missing_word), style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
                } else {
                    translations()
                }
                Spacer(Modifier.weight(1f))
            }
        }
        Text(tap, style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
    }
}

@Composable
private fun CardBack(content: CardContent) {
    val c = LocalToriColors.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(content.word, style = MaterialTheme.typography.headlineMedium)
            SpeakerButton(content.word, content.backSentence?.text)
        }
        listOfNotNull(content.ipa, content.partOfSpeech).filter { it.isNotEmpty() }.takeIf { it.isNotEmpty() }?.let {
            Text(it.joinToString(" · "), color = c.textSecondary)
        }
        if (content.translations.isNotEmpty()) Text(content.translations.joinToString(", "), style = MaterialTheme.typography.titleLarge)
        content.definitions.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.textSecondary) }
        content.backSentence?.let { s ->
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(sentenceText(s, blank = false, c.accent), Modifier.weight(1f))
                SpeakerButton(s.text, label = R.string.play_sentence)
            }
            s.source?.let { Text("— $it", style = MaterialTheme.typography.bodyMedium, color = c.textSecondary) }
        }
    }
}

/** The word highlighted, or blanked as "______" (recall, cloze); a stale range shows the plain sentence. */
private fun sentenceText(s: CardContent.Sentence, blank: Boolean, accent: Color): AnnotatedString = buildAnnotatedString {
    val h = s.highlight?.takeIf { it.offset >= 0 && it.length > 0 && it.offset + it.length <= s.text.length }
    if (h == null) return@buildAnnotatedString append(s.text)
    append(s.text.substring(0, h.offset))
    val style = SpanStyle(fontWeight = FontWeight.SemiBold, color = accent)
    pushStyle(style)
    append(if (blank) "______" else s.text.substring(h.offset, h.offset + h.length))
    pop()
    append(s.text.substring(h.offset + h.length))
}

@Composable
private fun Finished(
    title: String,
    detail: String?,
    nextDueInDays: Int?,
    canLearnMore: Boolean,
    learnMore: () -> Unit,
    done: () -> Unit,
) {
    val c = LocalToriColors.current
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Spacer(Modifier.weight(1f))
        Text(title, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
        detail?.let { Text(it, color = c.textSecondary, textAlign = TextAlign.Center) }
        nextReview(nextDueInDays)?.let { Text(it, color = c.textSecondary, textAlign = TextAlign.Center) }
        Spacer(Modifier.weight(1f))
        if (canLearnMore) {
            OutlinedButton(onClick = learnMore, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.learn_more_new_words)) }
        }
        Button(onClick = done, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.done)) }
    }
}
