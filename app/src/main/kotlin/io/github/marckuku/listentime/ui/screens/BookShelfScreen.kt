@file:OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)

package io.github.marckuku.listentime.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.marckuku.listentime.R
import io.github.marckuku.listentime.core.book.BookCacheTask
import io.github.marckuku.listentime.core.book.BookManager
import io.github.marckuku.listentime.core.book.model.Book
import androidx.compose.foundation.layout.widthIn
import io.github.marckuku.listentime.core.designsystem.LocalWindowSpec
import io.github.marckuku.listentime.core.designsystem.XmLayout
import io.github.marckuku.listentime.ui.components.BatchButton
import io.github.marckuku.listentime.ui.components.BatchConfirmation
import io.github.marckuku.listentime.ui.components.BatchSelection
import io.github.marckuku.listentime.ui.components.BrowsePillChip
import io.github.marckuku.listentime.ui.components.EmptyState
import io.github.marckuku.listentime.ui.components.LocalAppSnackbar
import io.github.marckuku.listentime.ui.components.LocalDockHeight
import io.github.marckuku.listentime.ui.components.MediaHairlineDivider
import io.github.marckuku.listentime.ui.components.ModeSwitch
import io.github.marckuku.listentime.ui.components.SelectionToolbar
import io.github.marckuku.listentime.ui.components.SelectionToolbarSpace
import io.github.marckuku.listentime.ui.components.ToolbarAction
import io.github.marckuku.listentime.ui.components.TopGlassActionCapsule
import io.github.marckuku.listentime.ui.components.TopGlassCapsuleAction
import io.github.marckuku.listentime.ui.components.TopGlassIconButton
import io.github.marckuku.listentime.ui.components.XmMenu
import io.github.marckuku.listentime.ui.components.XmMenuItem
import io.github.marckuku.listentime.ui.components.applyLocalBatch
import io.github.marckuku.listentime.ui.components.pressable
import io.github.marckuku.listentime.ui.components.quietClickable
import io.github.marckuku.listentime.ui.components.rememberAnimationsEnabled
import io.github.marckuku.listentime.ui.components.rememberBatchSelection
import io.github.marckuku.listentime.ui.components.softScrollEdges
import io.github.marckuku.listentime.ui.components.tabular
import io.github.marckuku.listentime.ui.icons.XmIcons
import kotlinx.coroutines.launch

private enum class BookTabMode(val labelRes: Int) {
    Shelf(R.string.book_shelf_title),
    Subscriptions(R.string.rss_title),
}

private enum class ShelfFilter { All, Local, Online }

/**
 * The 读书 tab: unified single-row ModeSwitch header shared by Bookshelf and Subscriptions,
 * clean unobstructed book covers, local TXT/EPUB import, and adaptive action sheets.
 */
@Composable
fun BookShelfScreen(
    bookManager: BookManager,
    onOpenSources: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenDetail: (Book) -> Unit,
    onOpenReader: (Book) -> Unit,
) {
    val sources by bookManager.sources.collectAsStateWithLifecycle()
    val books by bookManager.shelf.collectAsStateWithLifecycle()
    val cacheTasks by bookManager.cacheTasks.collectAsStateWithLifecycle()
    val enabledCount = remember(sources) { sources.count { it.enabled && it.isTextSource() } }

    var gridMode by rememberSaveable { mutableStateOf(true) }
    var shelfFilter by rememberSaveable { mutableStateOf(ShelfFilter.All) }
    var overflowOpen by remember { mutableStateOf(false) }
    var importingLocal by remember { mutableStateOf(false) }
    var menuBook by remember { mutableStateOf<Book?>(null) }
    var coverKey by rememberSaveable { mutableStateOf<String?>(null) }
    var switchBook by remember { mutableStateOf<Book?>(null) }
    var resplitBook by remember { mutableStateOf<Book?>(null) }
    var cacheBook by remember { mutableStateOf<Book?>(null) }
    var exportBook by remember { mutableStateOf<Book?>(null) }
    var confirmRemoveLocal by remember { mutableStateOf<Book?>(null) }
    var switching by remember { mutableStateOf(false) }

    val context = LocalContext.current
    val snackbar = LocalAppSnackbar.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val animated = rememberAnimationsEnabled()

    val localCount = remember(books) { books.count { it.isLocal } }
    val onlineCount = books.size - localCount
    val showFilterChips = localCount > 0 && onlineCount > 0
    LaunchedEffect(showFilterChips) {
        if (!showFilterChips && shelfFilter != ShelfFilter.All) shelfFilter = ShelfFilter.All
    }
    val visibleBooks = remember(books, shelfFilter, showFilterChips) {
        if (!showFilterChips || shelfFilter == ShelfFilter.All) books
        else if (shelfFilter == ShelfFilter.Local) books.filter { it.isLocal }
        else books.filterNot { it.isLocal }
    }

    val ids = remember(visibleBooks) { visibleBooks.mapTo(linkedSetOf()) { it.bookUrl } }
    val batch = rememberBatchSelection(ids)
    var removing by remember { mutableStateOf<Set<String>?>(null) }

    val pager = rememberPagerState { BookTabMode.entries.size }
    val activeTab = BookTabMode.entries[pager.currentPage.coerceIn(0, BookTabMode.entries.lastIndex)]
    val rssChrome = remember { SubscriptionsChromeState() }

    val localBookPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            importingLocal = true
            var added = 0
            var existing = 0
            var failed = 0
            var singleImported: Book? = null
            for (uri in uris) {
                val res = importLocalBookUri(context, bookManager, uri)
                res.onSuccess { info ->
                    if (info.alreadyOnShelf) existing++ else added++
                    if (uris.size == 1) singleImported = info.book
                }.onFailure {
                    failed++
                }
            }
            importingLocal = false
            val message = when {
                added > 0 && failed == 0 -> resources.getString(R.string.book_local_import_done, added)
                added == 0 && existing > 0 && failed == 0 ->
                    singleImported?.let { resources.getString(R.string.book_local_already_exists, it.name) }
                        ?: resources.getString(R.string.book_local_already_exists_many, existing)
                added > 0 && failed > 0 -> resources.getString(R.string.book_local_import_partial, added, failed)
                else -> resources.getString(R.string.book_local_import_failed)
            }
            snackbar?.showSnackbar(message)
        }
    }

    val launchLocalImport: () -> Unit = {
        if (!importingLocal) localBookPicker.launch(LocalBookMimeTypes)
    }

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
        ) {
            // Single-row unified top bar shared by Bookshelf and Subscriptions (hidden only inside RSS sub-views).
            val showSharedTopBar = !(activeTab == BookTabMode.Subscriptions && rssChrome.inSubView)
            if (showSharedTopBar) {
                if (batch.active && activeTab == BookTabMode.Shelf) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .padding(start = 6.dp, end = 6.dp, top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = batch::close) {
                            Icon(XmIcons.Outlined.Close, stringResource(R.string.action_cancel))
                        }
                        Text(
                            text = stringResource(R.string.history_selected, batch.keys.size),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        BatchButton(batch, ids)
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp, end = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        ModeSwitch(
                            items = BookTabMode.entries,
                            selected = activeTab,
                            label = { stringResource(it.labelRes) },
                            onSelect = { target ->
                                overflowOpen = false
                                scope.launch {
                                    if (animated) pager.animateScrollToPage(target.ordinal)
                                    else pager.scrollToPage(target.ordinal)
                                }
                            },
                            modifier = Modifier.weight(1f),
                            textStyle = MaterialTheme.typography.titleLarge.copy(fontSize = 22.sp, lineHeight = 28.sp),
                        )
                        if (activeTab == BookTabMode.Shelf) {
                            if (enabledCount > 0) {
                                TopGlassIconButton(
                                    icon = XmIcons.Outlined.Search,
                                    contentDescription = stringResource(R.string.book_go_search),
                                    onClick = onOpenSearch,
                                )
                            }
                            Box {
                                TopGlassActionCapsule {
                                    TopGlassCapsuleAction(
                                        icon = XmIcons.Outlined.Add,
                                        contentDescription = stringResource(R.string.book_local_import_action),
                                        onClick = launchLocalImport,
                                    )
                                    TopGlassCapsuleAction(
                                        icon = XmIcons.Outlined.LibraryBooks,
                                        contentDescription = stringResource(R.string.book_sources_title),
                                        onClick = onOpenSources,
                                    )
                                    if (books.isNotEmpty()) {
                                        TopGlassCapsuleAction(
                                            icon = XmIcons.Outlined.MoreHoriz,
                                            contentDescription = stringResource(R.string.action_more),
                                            onClick = { overflowOpen = true },
                                        )
                                    }
                                }
                                XmMenu(expanded = overflowOpen, onDismissRequest = { overflowOpen = false }) {
                                    XmMenuItem(
                                        text = stringResource(if (gridMode) R.string.book_layout_list else R.string.book_layout_grid),
                                        icon = if (gridMode) XmIcons.Outlined.ViewList else XmIcons.Outlined.GridView,
                                        index = 0,
                                        count = 2,
                                        onClick = {
                                            overflowOpen = false
                                            gridMode = !gridMode
                                        },
                                    )
                                    XmMenuItem(
                                        text = stringResource(R.string.history_select),
                                        icon = XmIcons.Outlined.Checklist,
                                        index = 1,
                                        count = 2,
                                        onClick = {
                                            overflowOpen = false
                                            batch.start()
                                        },
                                    )
                                }
                            }
                        } else {
                            TopGlassActionCapsule {
                                TopGlassCapsuleAction(
                                    icon = XmIcons.Outlined.Star,
                                    contentDescription = stringResource(R.string.player_favorite),
                                    onClick = rssChrome::openFavorites,
                                )
                                TopGlassCapsuleAction(
                                    icon = XmIcons.Outlined.History,
                                    contentDescription = stringResource(R.string.rss_history),
                                    onClick = rssChrome::openHistory,
                                )
                                TopGlassCapsuleAction(
                                    icon = XmIcons.Outlined.Add,
                                    contentDescription = stringResource(R.string.rss_import),
                                    onClick = rssChrome::openImport,
                                )
                            }
                        }
                    }
                }
            }

            if (importingLocal) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                )
            }

            HorizontalPager(
                state = pager,
                modifier = Modifier.weight(1f),
                userScrollEnabled = !batch.active && !(activeTab == BookTabMode.Subscriptions && rssChrome.inSubView),
            ) { page ->
                if (page == BookTabMode.Subscriptions.ordinal) {
                    Subscriptions(bookManager, rssChrome)
                    return@HorizontalPager
                }
                Column(Modifier.fillMaxSize()) {
                    if (showFilterChips && !batch.active) {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = XmLayout.PagePadding, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            item {
                                BrowsePillChip(
                                    label = stringResource(R.string.book_shelf_filter_all, books.size),
                                    selected = shelfFilter == ShelfFilter.All,
                                    onClick = { shelfFilter = ShelfFilter.All },
                                )
                            }
                            item {
                                BrowsePillChip(
                                    label = stringResource(R.string.book_shelf_filter_local, localCount),
                                    selected = shelfFilter == ShelfFilter.Local,
                                    onClick = { shelfFilter = ShelfFilter.Local },
                                )
                            }
                            item {
                                BrowsePillChip(
                                    label = stringResource(R.string.book_shelf_filter_online, onlineCount),
                                    selected = shelfFilter == ShelfFilter.Online,
                                    onClick = { shelfFilter = ShelfFilter.Online },
                                )
                            }
                        }
                    }

                    if (books.isEmpty()) {
                        val hasSources = enabledCount > 0
                        EmptyState(
                            text = stringResource(if (hasSources) R.string.book_empty_shelf else R.string.book_empty_no_sources),
                            icon = XmIcons.Outlined.MenuBook,
                            actionLabel = stringResource(if (hasSources) R.string.book_go_search else R.string.book_local_import_action),
                            onAction = if (hasSources) onOpenSearch else launchLocalImport,
                            secondaryActionLabel = stringResource(if (hasSources) R.string.book_local_import_action else R.string.book_import_sources),
                            onSecondaryAction = if (hasSources) launchLocalImport else onOpenSources,
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        BookshelfItems(
                            books = visibleBooks,
                            cacheTasks = cacheTasks,
                            gridMode = gridMode,
                            batch = batch,
                            onClick = { if (batch.active) batch.toggle(it.bookUrl) else onOpenReader(it) },
                            onMore = { if (batch.active) batch.toggle(it.bookUrl) else menuBook = it },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        SelectionToolbar(batch.active && activeTab == BookTabMode.Shelf) {
            ToolbarAction(R.string.batch_remove, XmIcons.Outlined.Delete, batch.keys.isNotEmpty(), inlineLabel = true) {
                removing = batch.keys
            }
        }
    }

    removing?.let { targets ->
        val hasLocalSelected = remember(targets, books) { books.any { it.bookUrl in targets && it.isLocal } }
        BatchConfirmation(
            title = stringResource(R.string.batch_remove_books, targets.size),
            message = stringResource(
                if (hasLocalSelected) R.string.batch_remove_books_body_with_local else R.string.batch_remove_books_body,
            ),
            action = stringResource(R.string.book_detail_remove_shelf),
            onDismiss = { removing = null },
        ) {
            removing = null
            batch.close()
            scope.applyLocalBatch(snackbar, resources.getString(R.string.library_action_failed)) { bookManager.removeFromShelf(targets) }
        }
    }

    confirmRemoveLocal?.let { target ->
        LocalBookRemoveDialog(
            bookName = target.name,
            onDismiss = { confirmRemoveLocal = null },
            onConfirm = {
                confirmRemoveLocal = null
                bookManager.removeFromShelf(target.bookUrl)
                scope.launch {
                    snackbar?.showSnackbar(resources.getString(R.string.book_detail_removed_shelf))
                }
            },
        )
    }

    menuBook?.let { target ->
        val activeTask = cacheTasks[target.bookUrl]?.takeIf { it.isActive }
        BookShelfActionSheet(
            book = target,
            activeTask = activeTask,
            onDetail = {
                menuBook = null
                onOpenDetail(target)
            },
            onCache = {
                menuBook = null
                cacheBook = target
            },
            onResplit = {
                menuBook = null
                resplitBook = target
            },
            onExport = {
                menuBook = null
                exportBook = target
            },
            onChangeCover = {
                menuBook = null
                coverKey = target.bookUrl
            },
            onSwitchSource = {
                menuBook = null
                switchBook = target
            },
            onRemove = {
                menuBook = null
                if (target.isLocal) {
                    confirmRemoveLocal = target
                } else {
                    bookManager.removeFromShelf(target.bookUrl)
                    scope.launch {
                        snackbar?.showSnackbar(resources.getString(R.string.book_detail_removed_shelf))
                    }
                }
            },
            onDismiss = { menuBook = null },
        )
    }

    books.firstOrNull { it.bookUrl == coverKey }?.let { target ->
        BookCoverSheet(target, bookManager, onSelect = { bookManager.shelfStore.setCover(target.bookUrl, it) }) { coverKey = null }
    }

    resplitBook?.let { target ->
        LocalBookResplitSheet(
            book = target,
            bookManager = bookManager,
            onApplied = { _, chapters ->
                resplitBook = null
                scope.launch {
                    snackbar?.showSnackbar(resources.getString(R.string.book_local_resplit_done, chapters.size))
                }
            },
            onDismiss = { resplitBook = null },
        )
    }

    switchBook?.let { target ->
        BookSwitchSourceSheet(
            book = target,
            bookManager = bookManager,
            switching = switching,
            onSelect = { candidate ->
                switching = true
                scope.launch {
                    val res = bookManager.switchSource(target, candidate, target.durChapterTitle)
                    switching = false
                    switchBook = null
                    val msg = if (res.isSuccess) {
                        resources.getString(R.string.book_switch_source_done, candidate.originName)
                    } else {
                        resources.getString(R.string.book_switch_source_failed)
                    }
                    snackbar?.showSnackbar(msg)
                }
            },
            onDismiss = { if (!switching) switchBook = null },
        )
    }

    cacheBook?.let { target ->
        BookCacheSheet(
            book = target,
            initialChapters = emptyList(),
            currentChapterIndex = target.durChapterIndex,
            bookManager = bookManager,
            onDismiss = { cacheBook = null },
        )
    }

    exportBook?.let { target ->
        BookExportSheet(
            book = target,
            initialChapters = emptyList(),
            bookManager = bookManager,
            onOpenCache = {
                exportBook = null
                if (!target.isLocal) cacheBook = target
            },
            onDismiss = { exportBook = null },
        )
    }
}

@Composable
private fun BookShelfActionSheet(
    book: Book,
    activeTask: BookCacheTask?,
    onDetail: () -> Unit,
    onCache: () -> Unit,
    onResplit: () -> Unit,
    onExport: () -> Unit,
    onSwitchSource: () -> Unit,
    onChangeCover: () -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val progressPct = progressPercent(book)
    val originLabel = book.localizedOriginLabel()

    BookPanelSheet(onDismiss = onDismiss, scrollable = true) {
        BookPanelCard(
            modifier = Modifier.pressable(onClick = onDetail, role = null),
            contentPadding = PaddingValues(0.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                BookCover(
                    title = book.name,
                    coverUrl = book.displayCoverUrl,
                    author = book.author,
                    formatTag = book.localFormat,
                    modifier = Modifier.size(width = 46.dp, height = 64.dp),
                    cornerRadius = 8.dp,
                    elevation = 2.dp,
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = book.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val meta = listOfNotNull(
                        book.author.takeIf { it.isNotBlank() },
                        originLabel.takeIf { it.isNotBlank() },
                    ).joinToString(" · ")
                    if (meta.isNotEmpty()) {
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val statusLine = when {
                        activeTask != null -> stringResource(
                            R.string.book_cache_running,
                            activeTask.completed,
                            activeTask.totalTarget,
                        )
                        progressPct != null -> stringResource(R.string.book_progress_percent, progressPct)
                        else -> stringResource(R.string.book_unread)
                    }
                    Text(
                        text = statusLine,
                        style = MaterialTheme.typography.labelSmall.tabular(),
                        color = if (activeTask != null) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    XmIcons.Outlined.ChevronRight,
                    contentDescription = stringResource(R.string.book_detail_view_info),
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        val actions = if (book.isLocal) {
            buildList {
                add(BookSheetAction(XmIcons.Outlined.Info, stringResource(R.string.book_action_info), onClick = onDetail))
                if (book.localFormat == Book.LOCAL_FORMAT_TXT) {
                    add(
                        BookSheetAction(
                            XmIcons.Outlined.FormatListNumbered,
                            stringResource(R.string.book_local_resplit_short),
                            onClick = onResplit,
                        ),
                    )
                }
                add(BookSheetAction(XmIcons.Outlined.FileOpen, stringResource(R.string.book_action_export), onClick = onExport))
            }
        } else {
            val cachePct = activeTask?.let { (it.progress * 100f).toInt().coerceIn(0, 100) }
            listOf(
                BookSheetAction(XmIcons.Outlined.Info, stringResource(R.string.book_action_info), onClick = onDetail),
                BookSheetAction(
                    icon = if (activeTask != null) XmIcons.Outlined.Downloading else XmIcons.Outlined.Download,
                    label = if (cachePct != null) {
                        stringResource(R.string.book_progress_percent, cachePct)
                    } else {
                        stringResource(R.string.book_action_cache)
                    },
                    highlighted = activeTask != null,
                    onClick = onCache,
                ),
                BookSheetAction(XmIcons.Outlined.FileOpen, stringResource(R.string.book_action_export), onClick = onExport),
                BookSheetAction(XmIcons.Outlined.ChangeCircle, stringResource(R.string.book_action_source), onClick = onSwitchSource),
            )
        }
        BookActionRow(actions = actions)

        BookPanelCard(Modifier.pressable(onClick = onChangeCover), contentPadding = PaddingValues(0.dp)) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(XmIcons.Outlined.Palette, null, Modifier.size(18.dp))
                Text(stringResource(R.string.book_cover_change), style = MaterialTheme.typography.labelLarge)
            }
        }

        BookPanelCard(
            modifier = Modifier.pressable(onClick = onRemove),
            color = colors.errorContainer.copy(alpha = 0.42f),
            shape = RoundedCornerShape(16.dp),
            contentPadding = PaddingValues(0.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    XmIcons.Outlined.Delete,
                    contentDescription = null,
                    tint = colors.error,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.book_detail_remove_shelf),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.error,
                )
            }
        }
    }
}

@Composable
private fun BookshelfItems(
    books: List<Book>,
    cacheTasks: Map<String, BookCacheTask>,
    gridMode: Boolean,
    batch: BatchSelection<String>,
    onClick: (Book) -> Unit,
    onMore: (Book) -> Unit,
    modifier: Modifier = Modifier,
) {
    val list = rememberLazyGridState()
    val windowSpec = LocalWindowSpec.current
    val fontScale = LocalDensity.current.fontScale
    val minimumWidth = when {
        fontScale > 1.3f -> 136.dp
        windowSpec.isDualPane -> 124.dp
        else -> 96.dp
    }
    val listColumns = if (windowSpec.isDualPane) 2 else 1
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        LazyVerticalGrid(
            state = list,
            columns = if (gridMode) GridCells.Adaptive(minimumWidth) else GridCells.Fixed(listColumns),
            modifier = Modifier.widthIn(max = windowSpec.browseMaxWidth).fillMaxSize().softScrollEdges(list),
            contentPadding = PaddingValues(
                start = windowSpec.pagePadding,
                end = windowSpec.pagePadding,
                top = 6.dp,
                bottom = LocalDockHeight.current + if (batch.active) SelectionToolbarSpace else XmLayout.ItemGap,
            ),
            horizontalArrangement = Arrangement.spacedBy(if (windowSpec.isDualPane) 20.dp else 15.dp),
            verticalArrangement = Arrangement.spacedBy(if (gridMode) 20.dp else 0.dp),
        ) {
            itemsIndexed(books, key = { _, it -> it.bookUrl }) { index, book ->
                val activeTask = cacheTasks[book.bookUrl]?.takeIf { it.isActive }
                val checked = book.bookUrl in batch.keys
                if (gridMode) {
                    ShelfTile(
                        book = book,
                        activeTask = activeTask,
                        selecting = batch.active,
                        checked = checked,
                        onClick = onClick,
                        onMore = onMore,
                    )
                } else {
                    Column(Modifier.fillMaxWidth()) {
                        ShelfRow(book, activeTask, onClick, onMore, checked.takeIf { batch.active })
                        if (index < books.size - listColumns) {
                            MediaHairlineDivider(startIndent = 70.dp, endIndent = 0.dp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShelfTile(
    book: Book,
    activeTask: BookCacheTask?,
    selecting: Boolean,
    checked: Boolean,
    onClick: (Book) -> Unit,
    onMore: (Book) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val coverRegistry = LocalBookCoverRegistry.current
    val progressPct = progressPercent(book)
    val scheme = MaterialTheme.colorScheme

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (selecting) Modifier.semantics { selected = checked } else Modifier),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .pressable(
                    onClick = { onClick(book) },
                    onLongClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onMore(book)
                    },
                ),
        ) {
            BookCover(
                title = book.name,
                coverUrl = book.displayCoverUrl,
                author = book.author,
                formatTag = book.localFormat,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(3f / 4f)
                    .onGloballyPositioned { coords -> coverRegistry?.set(book.bookUrl, coords.boundsInRoot()) },
                cornerRadius = 10.dp,
                elevation = 2.dp,
            )
            if (selecting) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(7.dp)
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(if (checked) scheme.primary else Color.Black.copy(alpha = 0.34f))
                        .border(
                            width = 1.5.dp,
                            color = if (checked) scheme.primary else Color.White.copy(alpha = 0.92f),
                            shape = CircleShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (checked) {
                        Icon(
                            XmIcons.Outlined.Check,
                            contentDescription = null,
                            tint = scheme.onPrimary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = book.name,
            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 18.sp),
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(1.dp))
        val subtitle = when {
            activeTask != null -> stringResource(
                R.string.book_cache_running,
                activeTask.completed,
                activeTask.totalTarget,
            )
            progressPct != null -> stringResource(R.string.book_progress_percent, progressPct)
            else -> stringResource(R.string.book_unread)
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 22.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = if (activeTask != null) scheme.primary else scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (!selecting) {
                Box(
                    modifier = Modifier
                        .size(width = 26.dp, height = 22.dp)
                        .quietClickable(
                            role = Role.Button,
                            onClickLabel = stringResource(R.string.book_cover_more, book.name),
                            onClick = { onMore(book) },
                        ),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Icon(
                        XmIcons.Outlined.MoreHoriz,
                        contentDescription = null,
                        tint = scheme.onSurfaceVariant.copy(alpha = 0.45f),
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ShelfRow(
    book: Book,
    activeTask: BookCacheTask?,
    onClick: (Book) -> Unit,
    onMore: (Book) -> Unit,
    checked: Boolean?,
) {
    val haptic = LocalHapticFeedback.current
    val coverRegistry = LocalBookCoverRegistry.current
    val progressPct = progressPercent(book)
    val originLabel = book.localizedOriginLabel()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .quietClickable(
                onClick = { onClick(book) },
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onMore(book)
                },
            )
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BookCover(
            title = book.name,
            coverUrl = book.displayCoverUrl,
            author = book.author,
            formatTag = book.localFormat,
            modifier = Modifier
                .size(width = 56.dp, height = 76.dp)
                .onGloballyPositioned { coords -> coverRegistry?.set(book.bookUrl, coords.boundsInRoot()) },
            cornerRadius = 8.dp,
            elevation = 2.dp,
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = book.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = listOfNotNull(
                book.author.takeIf { it.isNotBlank() },
                originLabel.takeIf { it.isNotBlank() },
                progressPct?.let { stringResource(R.string.book_progress_percent, it) }
                    ?: stringResource(R.string.book_unread),
            ).joinToString(" · ")
            Text(
                text = meta,
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val detailLine = when {
                activeTask != null -> stringResource(R.string.book_cache_running, activeTask.completed, activeTask.totalTarget)
                else -> book.durChapterTitle?.takeIf { it.isNotBlank() }
                    ?: book.latestChapterTitle?.takeIf { it.isNotBlank() }
            }
            if (detailLine != null) {
                Text(
                    text = detailLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (activeTask != null) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (checked != null) Checkbox(checked, null, Modifier.padding(12.dp))
        else IconButton(onClick = { onMore(book) }) {
            Icon(
                XmIcons.Outlined.MoreHoriz,
                contentDescription = stringResource(R.string.book_cover_more, book.name),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun progressPercent(book: Book): Int? {
    if (book.durChapterTime <= 0L && book.durChapterIndex == 0 && book.durChapterPos == 0) return null
    if (book.totalChapterNum <= 0) return 1
    val raw = (((book.durChapterIndex + 1).toFloat() / book.totalChapterNum) * 100f).toInt()
    return raw.coerceIn(1, 100)
}
