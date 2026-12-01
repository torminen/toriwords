package com.toriwords.app

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.toriwords.core.ToriId
import com.toriwords.designsystem.LocalToriColors
import com.toriwords.designsystem.ToriBadge
import com.toriwords.designsystem.ToriTopBar
import com.toriwords.store.EntryStatus
import com.toriwords.store.WordRow
import com.toriwords.store.WordStage
import com.toriwords.store.WordsQuery
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val filters: List<Pair<WordsQuery.Filter, Int>> = listOf(
    WordsQuery.Filter.All to R.string.filter_all,
    WordsQuery.Filter.NeedsTranslation to R.string.stage_needs_translation,
    WordsQuery.Filter.CheckTranslation to R.string.check_translation,
    WordsQuery.Filter.Phrases to R.string.phrases,
    WordsQuery.Filter.Stage(WordStage.NEW) to R.string.stage_new,
    WordsQuery.Filter.Stage(WordStage.LEARNING) to R.string.stage_learning,
    WordsQuery.Filter.Stage(WordStage.KNOWN_WELL) to R.string.stage_known_well,
    WordsQuery.Filter.Stage(WordStage.KNOWN) to R.string.stage_known,
    WordsQuery.Filter.Stage(WordStage.PAUSED) to R.string.stage_paused,
)

@Composable
fun WordsScreen(
    vm: WordsViewModel,
    query: WordsQuery,
    rows: List<WordRow>?,
    selection: Set<ToriId>?,
    tags: TagChoices?,
    onBack: () -> Unit,
    push: (Route) -> Unit,
) {
    var openRow by remember { mutableStateOf<ToriId?>(null) }
    var confirmDelete by remember { mutableStateOf<WordRow?>(null) }
    var confirmBulkDelete by rememberSaveable { mutableStateOf(false) }
    var bulkTagging by rememberSaveable { mutableStateOf(false) }
    var filteringTags by rememberSaveable { mutableStateOf(false) }
    val list = rememberLazyListState()
    val selecting = selection != null
    val selected = if (selection == null) emptyList() else rows.orEmpty().filter { it.id in selection }
    // Back, scrolling and a tap elsewhere close an open row first; Back leaves select mode.
    BackHandler(enabled = openRow != null) { openRow = null }
    BackHandler(enabled = selecting) { vm.stopSelecting() }
    LaunchedEffect(list.isScrollInProgress) { if (list.isScrollInProgress) openRow = null }
    LaunchedEffect(selecting) { if (selecting) openRow = null }

    Scaffold(
        topBar = {
            if (selecting) {
                SelectTopBar(selected.size, allSelected = rows.orEmpty().isNotEmpty() && selected.size == rows.orEmpty().size, vm)
            } else {
                ToriTopBar(stringResource(R.string.words), onBack, stringResource(R.string.back)) {
                    SortMenu(query.sort, vm::sort)
                    MoreMenu { vm.startSelecting() }
                    IconButton(onClick = { push(Route.Add()) }) { Icon(Icons.Filled.Add, stringResource(R.string.add_a_word)) }
                }
            }
        },
        bottomBar = {
            if (selecting) {
                SelectBottomBar(
                    selected,
                    onTag = { bulkTagging = true },
                    onStatus = vm::setSelectedStatus,
                    onDelete = { confirmBulkDelete = true },
                )
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            OutlinedTextField(
                value = query.search,
                onValueChange = vm::search,
                placeholder = { Text(stringResource(R.string.search_words)) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                singleLine = true,
                shape = MaterialTheme.shapes.extraLarge,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(filters) { (filter, label) ->
                    FilterChip(selected = query.filter == filter, onClick = { vm.filter(filter) }, label = { Text(stringResource(label)) })
                }
                item {
                    FilterChip(selected = query.tags.isNotEmpty(), onClick = { filteringTags = true }, label = { Text(tagChipLabel(query.tags, tags)) })
                }
            }
            if (rows == null) return@Column
            Text(
                pluralStringResource(
                    when (query.sort) {
                        WordsQuery.Sort.NEWEST -> R.plurals.words_count_newest
                        WordsQuery.Sort.ALPHABETICAL -> R.plurals.words_count_az
                        WordsQuery.Sort.NEXT_DUE -> R.plurals.words_count_next_due
                    },
                    rows.size,
                    rows.size,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            val search = query.search.trim()
            if (rows.isEmpty() && search.isNotEmpty()) {
                NoResults(search) { push(Route.Add(search)) }
                return@Column
            }
            LazyColumn(state = list, modifier = Modifier.fillMaxSize()) {
                items(rows, key = { it.id.toString() }) { row ->
                    if (selection != null) {
                        SelectRow(row, row.id in selection) { vm.toggle(row.id) }
                        return@items
                    }
                    SwipeRow(
                        row = row,
                        open = openRow == row.id,
                        onOpen = { openRow = if (it) row.id else null },
                        onTap = { if (openRow != null) openRow = null else push(Route.Entry(row.id.toString())) },
                        onSelect = { vm.startSelecting(row.id) },
                        onStatus = {
                            openRow = null
                            vm.setStatus(row, it)
                        },
                        onDelete = {
                            openRow = null
                            confirmDelete = row
                        },
                    )
                }
            }
        }
    }
    confirmDelete?.let { row ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(stringResource(R.string.delete_word_title, row.text)) },
            text = { Text(stringResource(R.string.delete_word_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = null
                    vm.delete(row)
                }) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (confirmBulkDelete) {
        val n = selected.size
        AlertDialog(
            onDismissRequest = { confirmBulkDelete = false },
            title = { Text(pluralStringResource(R.plurals.delete_n_words_title, n, n)) },
            text = { Text(stringResource(R.string.delete_words_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmBulkDelete = false
                    vm.deleteSelected()
                }) {
                    Text(pluralStringResource(R.plurals.delete_n_words, n, n), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmBulkDelete = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (bulkTagging) {
        AddTagsSheet(selected.size, onDismiss = { bulkTagging = false }) {
            bulkTagging = false
            vm.tagSelected(it)
        }
    }
    if (filteringTags) {
        TagFilterSheet(tags ?: TagChoices(), query.tags, vm::count, onDismiss = { filteringTags = false }) {
            filteringTags = false
            vm.filterTags(it)
        }
    }
}

/** "Tag", "work", "work +1". */
@Composable
private fun tagChipLabel(ids: Set<ToriId>, tags: TagChoices?): String {
    val names = tags?.tags.orEmpty().filter { it.id in ids }.map { it.name }
    return when (names.size) {
        0 -> stringResource(R.string.tag)
        1 -> names[0]
        else -> stringResource(R.string.tag_plus_n, names[0], names.size - 1)
    }
}

@Composable
private fun MoreMenu(onSelect: () -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    IconButton(onClick = { expanded = true }) { Icon(Icons.Filled.MoreVert, stringResource(R.string.more)) }
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
        DropdownMenuItem(text = { Text(stringResource(R.string.select)) }, onClick = {
            expanded = false
            onSelect()
        })
    }
}

/** Contextual top app bar: Cancel · N selected · Select all / Deselect all. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectTopBar(count: Int, allSelected: Boolean, vm: WordsViewModel) {
    TopAppBar(
        navigationIcon = { TextButton(onClick = vm::stopSelecting) { Text(stringResource(R.string.cancel)) } },
        title = { Text(pluralStringResource(R.plurals.n_selected, count, count)) },
        actions = {
            TextButton(onClick = vm::toggleAll) { Text(stringResource(if (allSelected) R.string.deselect_all else R.string.select_all)) }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = LocalToriColors.current.background),
    )
}

/** Tag · Known · Pause · Delete; Resume learning replaces Known and Pause when every selected word is Known or Paused. */
@Composable
private fun SelectBottomBar(selected: List<WordRow>, onTag: () -> Unit, onStatus: (EntryStatus) -> Unit, onDelete: () -> Unit) {
    val enabled = selected.isNotEmpty()
    val resumable = enabled && selected.all { it.stage == WordStage.KNOWN || it.stage == WordStage.PAUSED }
    val knownLabel = stringResource(R.string.i_already_know_this)
    BottomAppBar {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            TextButton(onClick = onTag, enabled = enabled) { Text(stringResource(R.string.tag)) }
            if (resumable) {
                TextButton(onClick = { onStatus(EntryStatus.ACTIVE) }) { Text(stringResource(R.string.resume_learning)) }
            } else {
                TextButton(
                    onClick = { onStatus(EntryStatus.KNOWN) },
                    enabled = enabled,
                    modifier = Modifier.semantics { contentDescription = knownLabel },
                ) { Text(stringResource(R.string.stage_known)) }
                TextButton(onClick = { onStatus(EntryStatus.PAUSED) }, enabled = enabled) { Text(stringResource(R.string.pause)) }
            }
            TextButton(onClick = onDelete, enabled = enabled) {
                Text(stringResource(R.string.delete), color = if (enabled) LocalToriColors.current.danger else Color.Unspecified)
            }
        }
    }
}

@Composable
private fun SelectRow(row: WordRow, checked: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = { onToggle() })
            .heightIn(min = 56.dp)
            .padding(start = 4.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null, modifier = Modifier.padding(12.dp))
        Column(Modifier.weight(1f)) {
            Text(row.text, fontWeight = FontWeight.SemiBold)
            Text(translationLine(row.translation), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        StageBadge(row.stage)
    }
}

/** Bulk Tag: the tag editor; it only adds tags. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddTagsSheet(count: Int, onDismiss: () -> Unit, onAdd: (List<String>) -> Unit) {
    var names by rememberSaveable { mutableStateOf(listOf<String>()) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).imePadding(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SheetHeader(
                R.string.add_tags,
                start = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
                end = { TextButton(onClick = { onAdd(names) }, enabled = names.isNotEmpty()) { Text(stringResource(R.string.add)) } },
            )
            TagEditor(names) { names = it }
            Text(
                pluralStringResource(R.plurals.adds_tags_to_n_words, count, count),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 16.dp),
            )
        }
    }
}

/** "Filter by tag": checkable tags with counts, Clear · Done, Show N words. Several tags match any of them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TagFilterSheet(
    tags: TagChoices,
    selected: Set<ToriId>,
    count: suspend (Set<ToriId>) -> Int,
    onDismiss: () -> Unit,
    onApply: (Set<ToriId>) -> Unit,
) {
    var draft by remember { mutableStateOf(selected) }
    val matching by produceState<Int?>(null, draft) { value = count(draft) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            SheetHeader(
                R.string.filter_by_tag,
                start = { TextButton(onClick = { draft = emptySet() }) { Text(stringResource(R.string.clear)) } },
                end = { TextButton(onClick = { onApply(draft) }) { Text(stringResource(R.string.done)) } },
            )
            if (tags.tags.isEmpty()) {
                Text(stringResource(R.string.no_tags_yet_hint), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 16.dp))
            }
            LazyColumn(Modifier.weight(1f, fill = false)) {
                items(tags.tags, key = { it.id.toString() }) { tag ->
                    val checked = tag.id in draft
                    ListItem(
                        headlineContent = { Text(tag.name) },
                        leadingContent = { Checkbox(checked = checked, onCheckedChange = null) },
                        trailingContent = { Text((tags.counts[tag.id] ?: 0).toString()) },
                        modifier = Modifier.toggleable(value = checked, role = Role.Checkbox) { draft = if (it) draft + tag.id else draft - tag.id },
                    )
                }
            }
            Button(onClick = { onApply(draft) }, modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp)) {
                val n = matching ?: 0
                Text(pluralStringResource(R.plurals.show_n_words, n, n))
            }
        }
    }
}

@Composable
private fun SheetHeader(title: Int, start: @Composable () -> Unit, end: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        start()
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
        end()
    }
}

@Composable
private fun SortMenu(sort: WordsQuery.Sort, onSort: (WordsQuery.Sort) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    IconButton(onClick = { expanded = true }) { Icon(Icons.AutoMirrored.Filled.List, stringResource(R.string.sort)) }
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
        listOf(
            WordsQuery.Sort.NEWEST to R.string.sort_newest,
            WordsQuery.Sort.ALPHABETICAL to R.string.sort_az,
            WordsQuery.Sort.NEXT_DUE to R.string.sort_next_due,
        ).forEach { (s, label) ->
            DropdownMenuItem(
                text = { Text(stringResource(label)) },
                leadingIcon = { RadioButton(selected = s == sort, onClick = null) },
                onClick = {
                    expanded = false
                    onSort(s)
                },
            )
        }
    }
}

@Composable
private fun NoResults(text: String, onAdd: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(stringResource(R.string.no_words_match, text), textAlign = TextAlign.Center)
        Button(onClick = onAdd) { Text(stringResource(R.string.add_text, text)) }
    }
}

internal class SwipeAction(val label: String, val color: Color, val run: () -> Unit)

/** A row with swipe-left actions (ui.md §4.5); the same actions are TalkBack custom actions. */
@Composable
private fun SwipeRow(
    row: WordRow,
    open: Boolean,
    onOpen: (Boolean) -> Unit,
    onTap: () -> Unit,
    onSelect: () -> Unit,
    onStatus: (EntryStatus) -> Unit,
    onDelete: () -> Unit,
) {
    val c = LocalToriColors.current
    val excluded = row.stage == WordStage.KNOWN || row.stage == WordStage.PAUSED
    val actions = buildList {
        if (excluded) {
            add(SwipeAction(stringResource(R.string.resume_learning), c.accent) { onStatus(EntryStatus.ACTIVE) })
        } else {
            add(SwipeAction(stringResource(R.string.i_already_know_this), c.success) { onStatus(EntryStatus.KNOWN) })
            add(SwipeAction(stringResource(R.string.pause), Color.Gray) { onStatus(EntryStatus.PAUSED) })
        }
        add(SwipeAction(stringResource(R.string.delete), c.danger, onDelete))
    }
    SwipeActionsRow(actions, open, onOpen, onTap, onSelect = onSelect) {
        Column(Modifier.weight(1f)) {
            Text(row.text, fontWeight = FontWeight.SemiBold)
            Text(translationLine(row.translation), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        StageBadge(row.stage)
    }
}

/** A list row that slides left to reveal [actions]; the same actions are TalkBack custom actions. */
@Composable
internal fun SwipeActionsRow(
    actions: List<SwipeAction>,
    open: Boolean,
    onOpen: (Boolean) -> Unit,
    onTap: () -> Unit,
    onTapLabel: String? = null,
    /** Long press and the TalkBack "Select" action; none when null. */
    onSelect: (() -> Unit)? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val selectLabel = stringResource(R.string.select)
    val actionWidth = 88.dp
    val revealPx = with(LocalDensity.current) { (actionWidth * actions.size).toPx() }
    val offset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(open) { offset.animateTo(if (open) -revealPx else 0f) }

    Box(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Row(Modifier.matchParentSize(), horizontalArrangement = Arrangement.End) {
            actions.forEach { a ->
                Box(
                    Modifier.width(actionWidth).fillMaxHeight().background(a.color).clickable(onClick = a.run),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(a.label, color = Color.White, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, modifier = Modifier.padding(4.dp))
                }
            }
        }
        Row(
            Modifier
                .offset { IntOffset(offset.value.roundToInt(), 0) }
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.background)
                .pointerInput(revealPx) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            val opened = offset.value < -revealPx / 2
                            onOpen(opened)
                            scope.launch { offset.animateTo(if (opened) -revealPx else 0f) }
                        },
                        onHorizontalDrag = { _, dx -> scope.launch { offset.snapTo((offset.value + dx).coerceIn(-revealPx, 0f)) } },
                    )
                }
                .combinedClickable(onClickLabel = onTapLabel, onClick = onTap, onLongClick = onSelect)
                .semantics {
                    customActions = actions.map { a ->
                        CustomAccessibilityAction(a.label) {
                            a.run()
                            true
                        }
                    } + listOfNotNull(
                        onSelect?.let {
                            CustomAccessibilityAction(selectLabel) {
                                it()
                                true
                            }
                        },
                    )
                }
                .heightIn(min = 56.dp)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

@Composable
internal fun StageBadge(stage: WordStage) {
    val c = LocalToriColors.current
    val (label, fill) = when (stage) {
        WordStage.NEEDS_TRANSLATION -> R.string.stage_needs_translation to c.warningFill
        WordStage.NEW -> R.string.stage_new to c.neutralFill
        WordStage.LEARNING -> R.string.stage_learning to c.infoFill
        WordStage.KNOWN_WELL -> R.string.stage_known_well to c.successFill
        WordStage.KNOWN -> R.string.stage_known to c.successFill
        WordStage.PAUSED -> R.string.stage_paused to c.neutralFill
    }
    ToriBadge(stringResource(label), fill, if (stage == WordStage.LEARNING) c.accent else c.text)
}
