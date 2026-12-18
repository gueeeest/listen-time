package io.github.marckuku.listentime.ui.screens

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.marckuku.listentime.R
import io.github.marckuku.listentime.core.designsystem.XmLayout
import io.github.marckuku.listentime.core.model.MusicAlbum
import io.github.marckuku.listentime.core.model.MusicArtist
import io.github.marckuku.listentime.core.model.MusicItem
import io.github.marckuku.listentime.core.model.MusicSheet
import io.github.marckuku.listentime.core.model.PluginMedia
import io.github.marckuku.listentime.core.plugin.InstalledPlugin
import io.github.marckuku.listentime.core.plugin.PluginProtocol
import io.github.marckuku.listentime.core.plugin.SearchType
import io.github.marckuku.listentime.music.AggregateSearchSource
import io.github.marckuku.listentime.music.MusicSearchViewModel
import io.github.marckuku.listentime.music.Paged
import io.github.marckuku.listentime.music.resolveAggregatePlatforms
import io.github.marckuku.listentime.music.searchTypes
import io.github.marckuku.listentime.ui.components.FloatingSheet
import io.github.marckuku.listentime.ui.components.FloatingSheetHeader
import io.github.marckuku.listentime.ui.components.MediaHairlineDivider
import io.github.marckuku.listentime.ui.components.MusicAlbumRow
import io.github.marckuku.listentime.ui.components.MusicArtistRow
import io.github.marckuku.listentime.ui.components.MusicSheetRow
import io.github.marckuku.listentime.ui.components.MusicSquareRowDividerIndent
import io.github.marckuku.listentime.ui.components.ScrollingDetailTabs
import io.github.marckuku.listentime.ui.components.SettingsPillButton
import io.github.marckuku.listentime.ui.components.SettingsTone
import io.github.marckuku.listentime.ui.components.SettingsToneBadge
import io.github.marckuku.listentime.ui.components.SettlingPager
import io.github.marckuku.listentime.ui.components.SongRow
import io.github.marckuku.listentime.ui.components.SongRowDividerIndent
import io.github.marckuku.listentime.ui.components.XmSwitch
import io.github.marckuku.listentime.ui.components.quietClickable
import io.github.marckuku.listentime.ui.components.rememberAnimationsEnabled
import io.github.marckuku.listentime.ui.components.rememberBottomBarClearance
import io.github.marckuku.listentime.ui.components.sheetRaisedSurfaceColor
import io.github.marckuku.listentime.ui.components.splicedItemShape
import io.github.marckuku.listentime.ui.components.tabular
import io.github.marckuku.listentime.ui.icons.XmIcons
import kotlinx.coroutines.launch

@StringRes
private fun SearchType.label(): Int = when (this) {
    SearchType.Music -> R.string.music_tab_songs
    SearchType.Album -> R.string.music_tab_albums
    SearchType.Artist -> R.string.music_type_artist
    SearchType.Sheet -> R.string.music_type_sheet
    SearchType.Lyric -> R.string.music_type_lyric
}

/**
 * 音乐's search: full-width result type tabs above a crisp context strip (single-dropdown source picker with optional
 * 全部 aggregate mode on the left, tabular result count + calm neutral 范围 pill on the right).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MusicSearchScreen(
    viewModel: MusicSearchViewModel,
    plugins: List<InstalledPlugin>,
    onBack: () -> Unit,
    onOpen: (PluginMedia) -> Unit,
    onPlay: (MusicItem) -> Unit,
    onPlayNext: (MusicItem) -> Unit = {},
    playingKey: String? = null,
    source: String = AggregateSearchSource,
    onSource: (String) -> Unit = {},
    aggregateScope: Set<String>? = null,
    onAggregateScope: (Set<String>) -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // Prefer catalog plugins so pure playback resolvers (e.g. LX multi-source scripts) don't clutter search pickers.
    val sources = remember(plugins) {
        val catalogs = plugins.filter { it.enabled && it.isCatalog && "search" in it.info.methods }
        if (catalogs.isNotEmpty()) catalogs else plugins.filter { it.enabled && "search" in it.info.methods }
    }
    val query = rememberTextFieldState(state.keyword.orEmpty())
    val focus = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }
    val animated = rememberAnimationsEnabled()
    var showScopeSheet by rememberSaveable { mutableStateOf(false) }

    fun submit(text: String) {
        if (viewModel.submit(text)) focus.clearFocus()
    }
    LaunchedEffect(Unit) { if (state.keyword == null && query.text.isEmpty()) focusRequester.requestFocus() }
    LaunchedEffect(state.keyword) {
        val keyword = state.keyword
        if (keyword != null && query.text.toString() != keyword) query.setTextAndPlaceCursorAtEnd(keyword)
    }

    val duplicateNames = remember(sources) {
        sources.groupingBy { it.displayName }.eachCount().filterValues { it > 1 }.keys
    }
    val protocolLabels = mapOf(
        PluginProtocol.MusicFree to stringResource(R.string.plugin_protocol_musicfree),
        PluginProtocol.Lx to stringResource(R.string.plugin_protocol_lx),
        PluginProtocol.Ceru to stringResource(R.string.plugin_protocol_ceru),
    )
    val sourceLabels = remember(sources, duplicateNames, protocolLabels) {
        sources.associate { plugin ->
            val label = if (plugin.displayName in duplicateNames) {
                "${plugin.displayName} · ${protocolLabels[plugin.protocol].orEmpty()}"
            } else plugin.displayName
            plugin.platform to label
        }
    }

    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
        SearchFieldRow(query, focusRequester, invalid = false, R.string.music_search_hint, onBack, viewModel::clear, ::submit)
        val keyword = state.keyword
        if (keyword == null || sources.isEmpty()) {
            Suggestions(
                state.history, emptyList(), hotLoading = false,
                onPick = {
                    query.setTextAndPlaceCursorAtEnd(it)
                    submit(it)
                },
                onRemove = viewModel::removeHistory, onClear = viewModel::clearHistory,
            )
            return@Column
        }

        val pinned = state.pinned
        val effectiveSource = when {
            pinned != null -> pinned.first
            source == AggregateSearchSource && sources.size > 1 -> AggregateSearchSource
            sources.any { it.platform == source } -> source
            sources.size > 1 -> AggregateSearchSource
            else -> sources.first().platform
        }
        val isAggregate = effectiveSource == AggregateSearchSource
        val activeAggPlugins = remember(sources, aggregateScope) { resolveAggregatePlatforms(sources, aggregateScope) }
        val currentPlugin = if (isAggregate) null else (sources.firstOrNull { it.platform == effectiveSource } ?: sources.first())

        key(effectiveSource) {
            // In aggregate mode, derive tabs from ALL available sources so editing scope never shrinks pager tabs mid-session.
            val types = remember(effectiveSource, currentPlugin, sources) {
                if (isAggregate) {
                    val union = sources.flatMap { it.searchTypes() }.distinct()
                    if (union.isEmpty()) listOf(SearchType.Music) else {
                        if (SearchType.Music in union) listOf(SearchType.Music) + (union - SearchType.Music) else union
                    }
                } else {
                    currentPlugin?.searchTypes()?.takeIf { it.isNotEmpty() } ?: listOf(SearchType.Music)
                }
            }
            val start = pinned?.takeIf { !isAggregate && it.first == currentPlugin?.platform }
                ?.second?.let(types::indexOf)?.coerceAtLeast(0) ?: 0
            val pager = key(keyword, start, types.size) {
                rememberPagerState(initialPage = start.coerceIn(0, (types.size - 1).coerceAtLeast(0))) { types.size }
            }
            val scope = rememberCoroutineScope()
            val safePage = pager.currentPage.coerceIn(0, (types.size - 1).coerceAtLeast(0))
            val type = types[safePage]
            val currentPaged = state.results[effectiveSource to type]
            val aggregateRunning = isAggregate && type in state.aggregateActive
            val typeAggPlatforms = remember(activeAggPlugins, type) {
                activeAggPlugins.filter { type in it.searchTypes() }.map { it.platform }
            }

            ScrollingDetailTabs(
                selected = safePage,
                labels = types.map { stringResource(it.label()) },
                onSelect = { index ->
                    scope.launch {
                        if (animated) pager.animateScrollToPage(index) else pager.scrollToPage(index)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            MediaHairlineDivider(startIndent = 0.dp, endIndent = 0.dp)
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = XmLayout.PagePadding, vertical = 7.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SourcePicker(
                    plugins = sources,
                    selected = effectiveSource,
                    maxWidth = 176.dp,
                    aggregateLabel = if (sources.size > 1) {
                        stringResource(R.string.music_search_all_capsule, activeAggPlugins.size)
                    } else null,
                    aggregateMenuLabel = stringResource(R.string.music_search_all_title),
                    aggregateBadge = pluralStringResource(R.plurals.music_search_source_count, activeAggPlugins.size, activeAggPlugins.size),
                ) {
                    viewModel.unpin()
                    onSource(it)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (currentPaged != null && currentPaged.page > 0) {
                        Text(
                            text = pluralStringResource(R.plurals.music_search_result_count, currentPaged.items.size, currentPaged.items.size),
                            style = MaterialTheme.typography.labelMedium.tabular(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (isAggregate) {
                        SettingsPillButton(
                            label = stringResource(R.string.music_search_scope),
                            neutral = true,
                            onClick = { showScopeSheet = true },
                        )
                    }
                }
            }
            if (aggregateRunning) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainer,
                )
            }

            LaunchedEffect(keyword, effectiveSource, type, typeAggPlatforms) {
                if (isAggregate) viewModel.openAggregate(typeAggPlatforms, type)
                else viewModel.open(effectiveSource, type)
            }

            SettlingPager(pager, Modifier.weight(1f), key = { types.getOrNull(it)?.key ?: "page_$it" }) { page ->
                val pageType = types.getOrNull(page) ?: return@SettlingPager
                val pageAggPlatforms = remember(activeAggPlugins, pageType) {
                    activeAggPlugins.filter { pageType in it.searchTypes() }.map { it.platform }
                }
                key(keyword, effectiveSource) {
                    Column(Modifier.fillMaxSize()) {
                        val paged = state.results[effectiveSource to pageType] ?: Paged(loading = true)
                        SearchResults(
                            paged = paged,
                            onLoadMore = { viewModel.loadMore(effectiveSource, pageType) },
                            onRetry = { viewModel.retry(effectiveSource, pageType, pageAggPlatforms) },
                            onOpen = onOpen,
                            onPlay = onPlay,
                            onPlayNext = onPlayNext,
                            playingKey = playingKey,
                            sourceLabels = if (isAggregate) sourceLabels else emptyMap(),
                        )
                    }
                }
            }
        }
    }

    if (showScopeSheet && sources.size > 1) {
        val committed = remember(sources, aggregateScope) {
            resolveAggregatePlatforms(sources, aggregateScope).mapTo(linkedSetOf()) { it.platform }
        }
        AggregateScopeSheet(
            sources = sources,
            initialSelected = committed,
            onApply = { chosen ->
                showScopeSheet = false
                if (chosen != committed) onAggregateScope(chosen)
            },
            onDismiss = { showScopeSheet = false },
        )
    }
}

/**
 * v4.0 FloatingSheet task panel for editing aggregate search sources: uses local draft state (zero background reloads
 * while toggling), pure raised M3E spliced cards with tone badges and unified [XmSwitch], and a single commit button.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AggregateScopeSheet(
    sources: List<InstalledPlugin>,
    initialSelected: Set<String>,
    onApply: (Set<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val raised = sheetRaisedSurfaceColor()
    var draft by remember(initialSelected) { mutableStateOf(initialSelected) }
    val allSelected = draft.size == sources.size
    FloatingSheet(onDismiss = onDismiss, verticalSpacing = 12.dp) { dismiss ->
        FloatingSheetHeader(
            title = stringResource(R.string.music_search_scope_title),
            supporting = stringResource(R.string.music_search_scope_selected, draft.size, sources.size),
            action = {
                SettingsPillButton(
                    label = stringResource(if (allSelected) R.string.music_search_scope_top5 else R.string.music_search_scope_all),
                    neutral = true,
                    onClick = {
                        draft = if (allSelected) sources.take(5).mapTo(linkedSetOf()) { it.platform }
                        else sources.mapTo(linkedSetOf()) { it.platform }
                    },
                )
            },
            onDismiss = dismiss,
        )
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp),
            verticalArrangement = Arrangement.spacedBy(2.5.dp),
        ) {
            itemsIndexed(sources, key = { _, plugin -> plugin.platform }) { index, plugin ->
                val checked = plugin.platform in draft
                val tone = if (plugin.protocol == PluginProtocol.Ceru) SettingsTone.Book else SettingsTone.Music
                val icon = if (plugin.protocol == PluginProtocol.Ceru) XmIcons.Outlined.AutoAwesome else XmIcons.Outlined.Extension
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = splicedItemShape(index, sources.size),
                    color = raised,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .quietClickable(role = Role.Switch) {
                                draft = if (checked) draft - plugin.platform else draft + plugin.platform
                            }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        SettingsToneBadge(icon = icon, tone = if (checked) tone else SettingsTone.Neutral)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = plugin.displayName,
                                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, lineHeight = 20.sp),
                                fontWeight = FontWeight.Medium,
                                color = scheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = plugin.protocol.badgeLabel(),
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                color = scheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                        XmSwitch(checked = checked, onCheckedChange = null)
                    }
                }
            }
        }
        Button(
            onClick = { onApply(draft) },
            enabled = draft.isNotEmpty(),
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
        ) {
            Text(stringResource(R.string.music_search_scope_apply, draft.size))
        }
    }
}

@Composable
private fun ColumnScope.SearchResults(
    paged: Paged<PluginMedia>,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    onOpen: (PluginMedia) -> Unit,
    onPlay: (MusicItem) -> Unit,
    onPlayNext: (MusicItem) -> Unit = {},
    playingKey: String?,
    sourceLabels: Map<String, String> = emptyMap(),
) {
    val list = rememberLazyListState()
    val bottomClearance = rememberBottomBarClearance()
    PagedList(paged, list, onLoadMore, onRetry, bottomSpace = bottomClearance) {
        itemsIndexed(paged.items, key = { index, item -> "$index:${item.platform}:${item.id}" }) { index, item ->
            val tag = sourceLabels[item.platform]
            Column(Modifier.fillMaxWidth()) {
                when (item) {
                    is MusicItem -> SongRow(
                        song = item,
                        playing = item.key == playingKey,
                        onPlayNext = { onPlayNext(item) },
                        sourceTag = tag,
                    ) { onPlay(item) }
                    is MusicAlbum -> MusicAlbumRow(item) { onOpen(item) }
                    is MusicArtist -> MusicArtistRow(item) { onOpen(item) }
                    is MusicSheet -> MusicSheetRow(item) { onOpen(item) }
                }
                if (index < paged.items.lastIndex) {
                    val indent = when (item) {
                        is MusicAlbum, is MusicSheet -> MusicSquareRowDividerIndent
                        else -> SongRowDividerIndent
                    }
                    MediaHairlineDivider(startIndent = indent)
                }
            }
        }
    }
}
