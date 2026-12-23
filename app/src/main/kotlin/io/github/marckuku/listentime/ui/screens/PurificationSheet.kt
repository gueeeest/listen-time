@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.marckuku.listentime.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.marckuku.listentime.R
import io.github.marckuku.listentime.core.book.BookManager
import io.github.marckuku.listentime.core.book.ProcessedChapter
import io.github.marckuku.listentime.core.book.ai.CandidatePurifyRule
import io.github.marckuku.listentime.core.book.ai.SmartPurifyEngine
import io.github.marckuku.listentime.core.book.model.Book
import io.github.marckuku.listentime.core.book.model.BookChapter
import io.github.marckuku.listentime.core.book.store.Purification
import io.github.marckuku.listentime.core.book.store.ReplaceRule
import io.github.marckuku.listentime.core.book.store.ReplaceRuleStore
import io.github.marckuku.listentime.core.designsystem.XmAlertDialog
import io.github.marckuku.listentime.ui.components.*
import io.github.marckuku.listentime.ui.icons.XmIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun rememberDisplayChapters(manager: BookManager, book: Book?, chapters: List<BookChapter>): List<BookChapter> {
    val config by manager.replaceRules.state.collectAsStateWithLifecycle()
    if (book == null) return chapters
    return key(book.bookUrl, chapters) {
        produceState(chapters, config) {
            value = manager.contentProcessor.titles(book, chapters, config)
        }.value
    }
}

@Composable
internal fun RuleToggle(label: String, checked: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .quietToggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        XmSwitch(checked = checked, enabled = enabled, onCheckedChange = null)
    }
}

@Composable
internal fun RuleChips(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        content = content)
}

private enum class Filter(val label: Int) {
    Effective(R.string.purify_effective), All(R.string.purify_all),
    Enabled(R.string.purify_enabled), Disabled(R.string.purify_disabled),
}

@Composable
internal fun PurificationSheet(
    manager: BookManager,
    book: Book? = null,
    chapter: BookChapter? = null,
    content: ProcessedChapter? = null,
    selectedText: String = "",
    onBeforeNavigate: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val store = manager.replaceRules
    val config by store.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val list = rememberLazyListState()
    var query by rememberSaveable { mutableStateOf("") }
    var group by rememberSaveable { mutableStateOf<String?>(null) }
    var filter by rememberSaveable { mutableStateOf(if (book == null) Filter.All else Filter.Effective) }
    var selected by remember { mutableStateOf<Set<Long>?>(null) }
    var delete by remember { mutableStateOf<Set<Long>?>(null) }
    var regroup by remember { mutableStateOf(false) }
    var groupName by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    var importing by rememberSaveable { mutableStateOf(false) }
    var original by rememberSaveable { mutableStateOf(false) }
    var editor by remember {
        mutableStateOf(if (selectedText.isBlank()) null else ReplaceRule(
            pattern = selectedText.lines().joinToString("\n") { it.trim() },
            scope = book?.name, isRegex = false,
        ))
    }
    var message by remember { mutableIntStateOf(0) }
    var writing by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf<List<ReplaceRule>>(emptyList()) }
    val aiConfig = manager.aiSettings?.config?.collectAsStateWithLifecycle()?.value
    val hasChapterContext = manager.aiClient != null && book != null && chapter != null && content != null
    val smartScanReason = aiRequirementReason(aiConfig, featureEnabled = aiConfig?.smartPurifyEnabled == true)
    var promptScanReason by remember { mutableStateOf<AiRequirementReason?>(null) }
    var scanningChapter by remember { mutableStateOf(false) }
    var scanCandidates by remember { mutableStateOf<List<CandidatePurifyRule>?>(null) }
    var scanSelected by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var scanError by remember { mutableStateOf(false) }
    val createFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            message = withContext(Dispatchers.IO) {
                runCatching {
                    requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use {
                        it.write(ReplaceRuleStore.export(exporting))
                    }
                }.fold({ R.string.purify_saved }, { R.string.purify_error })
            }
        }
    }

    fun save(done: () -> Unit = {}, change: (Purification) -> Purification) {
        if (writing) return
        writing = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { store.update(change) } }
            writing = false
            message = if (result.isFailure) R.string.purify_error else 0
            if (result.isSuccess) done()
        }
    }

    val rules = config.rules
    val groups = remember(rules) { rules.flatMap { it.groups }.distinct() }
    val visible = remember(rules, content, query, group, filter) {
        rules.filter { rule ->
            val matches = when (filter) {
                Filter.Effective -> rule.id in content?.hits.orEmpty()
                Filter.All -> true
                Filter.Enabled -> rule.isEnabled
                Filter.Disabled -> !rule.isEnabled
            }
            matches && (group == null || group in rule.groups || (group == "" && rule.groups.isEmpty())) &&
                (query.isBlank() || listOf(rule.name, rule.pattern, rule.replacement, rule.group, rule.scope)
                    .any { it?.contains(query.trim(), ignoreCase = true) == true })
        }
    }
    val selection = selected
    val batch = selection != null
    val chosen = if (batch) rules.filter { it.id in selection.orEmpty() } else rules
    fun toggle(id: Long) {
        val ids = selected.orEmpty()
        selected = if (id in ids) ids - id else ids + id
    }
    fun changeSelection(modify: (ReplaceRule) -> ReplaceRule) {
        save({ selected = null; group = null }) { old ->
            old.copy(rules = old.rules.map { if (it.id in selection.orEmpty()) modify(it) else it })
        }
    }
    fun finishEdit() {
        editor = null
        if (selectedText.isNotBlank()) onDismiss()
    }

    if (importing) {
        RuleImportSheet(rules, message, { importing = false }) { items ->
            save({ importing = false; filter = Filter.All; group = null; query = "" }) { it.merge(items) }
        }
        return
    }
    scanCandidates?.let { candidates ->
        FloatingSheet(onDismiss = { scanCandidates = null }, verticalSpacing = 12.dp) { dismiss ->
            FloatingSheetHeader(
                title = stringResource(R.string.ai_purify_scan_title),
                onDismiss = dismiss,
            )
            if (candidates.isEmpty()) {
                Text(
                    text = stringResource(R.string.ai_purify_scan_clean),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(candidates, key = { it.rule.id }) { item ->
                        val checked = item.rule.id in scanSelected
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .quietClickable(role = Role.Checkbox) {
                                    scanSelected = if (checked) scanSelected - item.rule.id else scanSelected + item.rule.id
                                },
                            shape = RoundedCornerShape(14.dp),
                            color = if (checked) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                            else MaterialTheme.colorScheme.surfaceContainerHigh,
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Checkbox(checked = checked, onCheckedChange = null)
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = item.rule.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = buildString {
                                            append(stringResource(R.string.purify_hits, item.hitCount))
                                            if (item.sampleMatch.isNotBlank()) {
                                                append(" · ")
                                                append(item.sampleMatch)
                                            }
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val chosenRules = candidates.filter { it.rule.id in scanSelected }.map { it.rule }
                    SettingsPillButton(
                        label = stringResource(R.string.ai_purify_import_count, chosenRules.size),
                        primary = true,
                        enabled = chosenRules.isNotEmpty(),
                        onClick = {
                            save({ scanCandidates = null; filter = Filter.Effective }) { it.merge(chosenRules) }
                        },
                    )
                }
            }
        }
        return
    }
    editor?.let { draft ->
        RuleEditor(manager, draft, book, chapter, content, config, message,
            onCancel = ::finishEdit,
            onSave = { rule -> save({ finishEdit() }) { it.merge(listOf(rule)) } },
            onDelete = { delete = setOf(draft.id) },
            onCloseSheet = { editor = null; (onBeforeNavigate ?: onDismiss)() })
    }
    if (original && content != null) {
        FloatingSheet(onDismiss = { original = false }, scrollable = true) { dismiss ->
            FloatingSheetHeader(stringResource(R.string.purify_before), onDismiss = dismiss)
            Text(chapter?.title.orEmpty(), style = MaterialTheme.typography.titleMedium)
            Text(content.original)
        }
        return
    }

    if (delete != null || regroup) {
        val ids = delete
        XmAlertDialog(
            onDismissRequest = { delete = null; regroup = false },
            title = {
                Text(
                    if (ids == null) stringResource(R.string.purify_replace_group)
                    else stringResource(R.string.purify_delete_confirm, ids.size),
                )
            },
            text = if (ids == null) ({
                XmTextField(
                    value = groupName,
                    onValueChange = { groupName = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = stringResource(R.string.purify_group),
                )
            }) else null,
            confirmButton = {
                SettingsPillButton(
                    label = stringResource(if (ids == null) R.string.purify_save else R.string.purify_delete),
                    primary = ids == null,
                    danger = ids != null,
                    onClick = {
                        if (ids == null) {
                            regroup = false
                            changeSelection { it.copy(group = groupName.trim().ifBlank { null }) }
                        } else {
                            delete = null
                            save({ selected = null; group = null; editor = null }) { cfg ->
                                cfg.ordered(cfg.rules.filterNot { it.id in ids })
                            }
                        }
                    },
                )
            },
            dismissButton = {
                SettingsPillButton(
                    label = stringResource(R.string.action_cancel),
                    onClick = { delete = null; regroup = false },
                )
            },
        )
    }
    if (editor != null) return

    var order by remember(rules) { mutableStateOf<List<ReplaceRule>?>(null) }
    var dragging by remember { mutableStateOf<Long?>(null) }
    var distance by remember { mutableFloatStateOf(0f) }
    val canSort = !batch && filter == Filter.All && query.isBlank() && group == null
    val rows = order ?: visible
    val close: () -> Unit = { if (selected != null) selected = null else onDismiss() }
    FloatingSheet(onDismiss = close, verticalSpacing = 6.dp) { dismiss ->
        FloatingSheetHeader(
            title = if (batch) stringResource(R.string.purify_selected, selection.orEmpty().size)
                else stringResource(R.string.purify_title),
            onDismiss = if (batch) close else dismiss,
            action = {
                if (!batch && hasChapterContext) {
                    if (scanningChapter) {
                        Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        }
                    } else {
                        SettingsPillButton(
                            label = stringResource(R.string.ai_purify_scan_action),
                            trailingIcon = XmIcons.Outlined.AutoAwesome,
                            onClick = {
                                if (smartScanReason != null) {
                                    promptScanReason = smartScanReason
                                    return@SettingsPillButton
                                }
                                val client = manager.aiClient ?: return@SettingsPillButton
                                val curBook = book ?: return@SettingsPillButton
                                val curChapter = chapter ?: return@SettingsPillButton
                                val curContent = content ?: return@SettingsPillButton
                                scanningChapter = true
                                scanError = false
                                scope.launch {
                                    val res = SmartPurifyEngine.scanChapter(
                                        client = client,
                                        processor = manager.contentProcessor,
                                        book = curBook,
                                        chapter = curChapter,
                                        content = curContent,
                                        baseConfig = config,
                                    )
                                    scanningChapter = false
                                    res.onSuccess { list ->
                                        scanCandidates = list
                                        scanSelected = list.mapTo(linkedSetOf()) { it.rule.id }
                                    }.onFailure {
                                        scanError = true
                                    }
                                }
                            },
                        )
                    }
                }
                if (!batch) IconButton(onClick = { editor = ReplaceRule(scope = book?.name, isRegex = false) }) {
                    Icon(XmIcons.Outlined.Add, stringResource(R.string.purify_create))
                }
                Box {
                    IconButton(onClick = { menu = true }) {
                        Icon(XmIcons.Outlined.MoreHoriz, stringResource(R.string.action_more))
                    }
                    XmMenu(menu, { menu = false }) {
                        val count = 4 + if (!batch && content != null) 1 else 0
                        if (batch) {
                            XmMenuItem(stringResource(R.string.purify_replace_group), {
                                menu = false; groupName = ""; regroup = true
                            }, 0, count, XmIcons.Outlined.Edit, chosen.isNotEmpty())
                        } else {
                            XmMenuItem(stringResource(R.string.purify_select), {
                                menu = false; selected = emptySet()
                            }, 0, count, XmIcons.Outlined.Checklist, rules.isNotEmpty())
                        }
                        XmMenuItem(stringResource(R.string.purify_export_rules), {
                            menu = false
                            exporting = chosen
                            createFile.launch("replace_rules.json")
                        }, 1, count, XmIcons.Outlined.Download, chosen.isNotEmpty())
                        XmMenuItem(stringResource(R.string.purify_share), {
                            menu = false
                            runCatching {
                                val intent = Intent(Intent.ACTION_SEND).setType("text/plain")
                                    .putExtra(Intent.EXTRA_TEXT, ReplaceRuleStore.export(chosen))
                                context.startActivity(Intent.createChooser(intent, null))
                            }.onFailure { message = R.string.purify_error }
                        }, 2, count, XmIcons.Filled.Send, chosen.isNotEmpty())
                        if (batch) {
                            XmMenuItem(stringResource(R.string.purify_delete), {
                                menu = false; delete = selection
                            }, 3, count, XmIcons.Outlined.Delete, chosen.isNotEmpty())
                        } else {
                            XmMenuItem(stringResource(R.string.purify_import), {
                                menu = false; message = 0; importing = true
                            }, 3, count, XmIcons.Outlined.FileOpen)
                            if (content != null) XmMenuItem(stringResource(R.string.purify_original), {
                                menu = false; original = true
                            }, 4, count, XmIcons.Outlined.Visibility)
                        }
                    }
                }
            },
        )
        if (message != 0) Text(stringResource(message), style = MaterialTheme.typography.bodySmall)
        if (scanError) {
            Text(
                text = stringResource(R.string.ai_purify_scan_failed),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (batch) {
            val all = visible.isNotEmpty() && visible.all { it.id in selection.orEmpty() }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ToolbarAction(
                    label = if (all) R.string.purify_select_none else R.string.purify_select_all,
                    icon = XmIcons.Outlined.DoneAll,
                    enabled = visible.isNotEmpty(),
                ) { selected = if (all) emptySet() else visible.map { it.id }.toSet() }
                ToolbarAction(
                    label = R.string.purify_enable,
                    icon = XmIcons.Outlined.ToggleOn,
                    enabled = chosen.isNotEmpty(),
                ) { changeSelection { it.copy(isEnabled = true) } }
                ToolbarAction(
                    label = R.string.purify_disable,
                    icon = XmIcons.Outlined.ToggleOff,
                    enabled = chosen.isNotEmpty(),
                ) { changeSelection { it.copy(isEnabled = false) } }
            }
        }
        LazyColumn(Modifier.fillMaxWidth().fillMaxHeight(0.72f).softPanelEdges(list), state = list) {
            item {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (book == null) {
                        BookPanelCard(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                            RuleToggle(stringResource(R.string.purify_default), config.enabled) { value ->
                                save { it.copy(enabled = value) }
                            }
                            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                            RuleToggle(stringResource(R.string.purify_duplicate), config.removeDuplicateTitle) { value ->
                                save { it.copy(removeDuplicateTitle = value) }
                            }
                        }
                    } else {
                        RuleChips {
                            Text(stringResource(R.string.purify_this), style = MaterialTheme.typography.labelLarge)
                            listOf(null to R.string.purify_follow, true to R.string.purify_on, false to R.string.purify_off)
                                .forEach { (value, label) ->
                                    FilterChip(
                                        selected = config.overrideFor(book) == value,
                                        onClick = { save { it.forBook(book, value) } },
                                        shape = CircleShape,
                                        label = { Text(stringResource(label)) },
                                    )
                                }
                        }
                    }
                    XmTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = stringResource(R.string.purify_search),
                        leadingIcon = XmIcons.Outlined.Search,
                    )
                    RuleChips {
                        Filter.entries.forEach { f ->
                            if (f != Filter.Effective || book != null) {
                                FilterChip(
                                    selected = filter == f,
                                    onClick = { filter = f },
                                    shape = CircleShape,
                                    label = { Text(stringResource(f.label)) },
                                )
                            }
                        }
                    }
                    if (groups.isNotEmpty()) RuleChips {
                        (listOf(null, "") + groups).forEach { name ->
                            FilterChip(
                                selected = group == name,
                                onClick = { group = name },
                                shape = CircleShape,
                                label = {
                                    Text(when (name) {
                                        null -> stringResource(R.string.purify_groups)
                                        "" -> stringResource(R.string.purify_no_group)
                                        else -> name
                                    })
                                },
                            )
                        }
                    }
                    if (rows.isEmpty()) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                text = stringResource(when {
                                    rules.isEmpty() -> R.string.purify_empty
                                    filter == Filter.Effective -> R.string.purify_no_hits
                                    else -> R.string.purify_none
                                }),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (rules.isEmpty()) {
                                SettingsPillButton(
                                    label = stringResource(R.string.purify_import),
                                    primary = true,
                                    onClick = { importing = true },
                                )
                            }
                        }
                    }
                }
            }
            items(rows, key = { it.id }) { rule ->
                val count = content?.hits?.get(rule.id)
                val active = dragging == rule.id
                val scheme = MaterialTheme.colorScheme
                val isChosen = rule.id in selection.orEmpty()
                val detail = buildList {
                    rule.group?.takeIf(String::isNotBlank)?.let(::add)
                    if (count != null) add(stringResource(R.string.purify_hits, count))
                    add(rule.replacement.ifEmpty { stringResource(R.string.purify_deleted) })
                }
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 3.dp)
                        .zIndex(if (active) 1f else 0f)
                        .graphicsLayer { translationY = if (active) distance else 0f }
                        .clip(RoundedCornerShape(16.dp))
                        .quietClickable(role = if (batch) Role.Checkbox else Role.Button) {
                            if (batch) toggle(rule.id) else editor = rule
                        },
                    shape = RoundedCornerShape(16.dp),
                    color = when {
                        active -> scheme.surfaceContainerHighest
                        batch && isChosen -> scheme.primaryContainer.copy(alpha = 0.45f)
                        else -> scheme.surfaceContainerHigh
                    },
                    shadowElevation = if (active) 6.dp else 0.dp,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 10.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (batch) {
                            Checkbox(checked = isChosen, onCheckedChange = null)
                        } else if (canSort) {
                            Icon(
                                imageVector = XmIcons.Outlined.DragHandle,
                                contentDescription = stringResource(R.string.purify_sort),
                                tint = scheme.onSurfaceVariant,
                                modifier = Modifier
                                    .size(38.dp)
                                    .pointerInput(rule.id, rules) {
                                        detectVerticalDragGestures(
                                            onDragStart = { order = rules; dragging = rule.id; distance = 0f },
                                            onDragCancel = { dragging = null; order = null },
                                            onDragEnd = {
                                                val finalOrder = order
                                                dragging = null
                                                order = null
                                                if (finalOrder != null && finalOrder != rules) save { old ->
                                                    val byId = old.rules.associateBy { it.id }
                                                    old.ordered(finalOrder.mapNotNull { byId[it.id] })
                                                }
                                            },
                                        ) { change, delta ->
                                            change.consume()
                                            distance += delta
                                            val current = order ?: return@detectVerticalDragGestures
                                            val info = list.layoutInfo.visibleItemsInfo
                                            val from = info.find { it.key == rule.id } ?: return@detectVerticalDragGestures
                                            val center = from.offset + from.size / 2 + distance
                                            val to = info.find {
                                                it.index > 0 && it.key != rule.id &&
                                                    center.toInt() in it.offset until (it.offset + it.size)
                                            } ?: return@detectVerticalDragGestures
                                            val idx = current.indexOfFirst { it.id == rule.id }
                                            val target = current.indexOfFirst { it.id == to.key }
                                            if (idx >= 0 && target >= 0 && idx != target) {
                                                order = current.toMutableList().apply { add(target, removeAt(idx)) }
                                                distance -= to.offset - from.offset
                                            }
                                        }
                                    }
                                    .padding(8.dp),
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = rule.name.ifBlank { rule.pattern },
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = detail.joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (!batch) {
                            XmSwitch(
                                checked = rule.isEnabled,
                                onCheckedChange = { enabled ->
                                    save { old ->
                                        old.copy(rules = old.rules.map { if (it.id == rule.id) it.copy(isEnabled = enabled) else it })
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
    promptScanReason?.let { reason ->
        AiRequiredDialog(
            reason = reason,
            featureName = stringResource(R.string.ai_purify_scan_action),
            onDismiss = { promptScanReason = null },
            onBeforeNavigate = onBeforeNavigate ?: onDismiss,
        )
    }
}
