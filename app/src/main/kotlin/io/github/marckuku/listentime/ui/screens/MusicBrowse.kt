@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.marckuku.listentime.ui.screens

import io.github.marckuku.listentime.ui.components.softPanelEdges
import androidx.compose.foundation.lazy.rememberLazyListState
import io.github.marckuku.listentime.ui.components.softScrollEdges
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.marckuku.listentime.R
import androidx.compose.foundation.layout.Spacer
import io.github.marckuku.listentime.core.designsystem.LocalWindowSpec
import io.github.marckuku.listentime.core.designsystem.XmLayout
import io.github.marckuku.listentime.core.model.MusicSheet
import io.github.marckuku.listentime.core.plugin.SheetTag
import io.github.marckuku.listentime.core.plugin.SheetTags
import io.github.marckuku.listentime.music.MusicBrowseViewModel
import io.github.marckuku.listentime.music.SheetSquare
import io.github.marckuku.listentime.music.TopLists
import io.github.marckuku.listentime.ui.components.LocalDockHeight
import io.github.marckuku.listentime.ui.components.BrowsePillChip
import io.github.marckuku.listentime.ui.components.ErrorState
import io.github.marckuku.listentime.ui.components.FloatingSheet
import io.github.marckuku.listentime.ui.components.FloatingSheetHeader
import io.github.marckuku.listentime.ui.components.GridSkeleton
import io.github.marckuku.listentime.ui.components.ListSkeleton
import io.github.marckuku.listentime.ui.components.LoadMoreEffect
import io.github.marckuku.listentime.ui.components.MediaHairlineDivider
import io.github.marckuku.listentime.ui.components.PagingFooter
import io.github.marckuku.listentime.ui.components.SheetCard
import io.github.marckuku.listentime.ui.components.TopListCardDividerIndent
import io.github.marckuku.listentime.ui.components.TopListRow
import io.github.marckuku.listentime.ui.components.rememberSettingsSplicedPalette
import io.github.marckuku.listentime.ui.icons.XmIcons

/** 推荐: the plugin's default list first, as MusicFree opens it; pinned tags beside it, every tag in a floating sheet. */
@Composable
internal fun RecommendPane(platform: String, browse: MusicBrowseViewModel, onOpenSheet: (MusicSheet) -> Unit) {
    LaunchedEffect(platform) { browse.openSquare(platform) }
    val square = browse.squares.collectAsStateWithLifecycle().value[platform] ?: SheetSquare(loading = true)
    var tagsOpen by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        TagRow(square, onSelect = { browse.selectTag(platform, it) }) {
            if (square.tags == null && square.tagsFailed) browse.retryTags(platform) else tagsOpen = true
        }
        when {
            square.sheets.isNotEmpty() -> SheetGrid(square, { browse.loadMoreSheets(platform) }, { browse.retrySheets(platform) }, onOpenSheet)
            square.failed -> ErrorState("generic", { browse.retrySheets(platform) })
            square.loading || square.page == 0 -> GridSkeleton()
            else -> MusicNothing()
        }
    }
    val tags = square.tags
    if (tagsOpen && tags != null) {
        TagSheet(tags, square.tag, onSelect = { browse.selectTag(platform, it); tagsOpen = false }) { tagsOpen = false }
    }
}

/** 榜单: each ranking group rendered inside a crisp M3E neutral card with indented dividers. */
@Composable
internal fun RankingPane(platform: String, browse: MusicBrowseViewModel, onOpenSheet: (MusicSheet) -> Unit) {
    LaunchedEffect(platform) { browse.openTopLists(platform) }
    val lists = browse.topLists.collectAsStateWithLifecycle().value[platform] ?: TopLists(loading = true)
    val groups = lists.groups
    val palette = rememberSettingsSplicedPalette()
    val bottomClearance = LocalDockHeight.current + XmLayout.ItemGap
    val topList = rememberLazyListState()
    val windowSpec = LocalWindowSpec.current
    when {
        groups == null && lists.failed -> ErrorState("generic", { browse.retryTopLists(platform) })
        groups == null -> ListSkeleton()
        groups.isEmpty() -> MusicNothing()
        else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                Modifier.widthIn(max = windowSpec.browseMaxWidth).fillMaxSize().softScrollEdges(topList), state = topList,
                contentPadding = PaddingValues(top = 6.dp, bottom = bottomClearance),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                groups.forEachIndexed { index, group ->
                    if (group.title.isNotBlank()) {
                        item(key = "title:$index") {
                            Text(
                                text = group.title,
                                modifier = Modifier.padding(horizontal = windowSpec.pagePadding).padding(top = if (index == 0) 2.dp else 6.dp),
                                style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, lineHeight = 22.sp),
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    if (group.sheets.isNotEmpty()) {
                        item(key = "card:$index") {
                            Surface(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = windowSpec.pagePadding),
                                shape = RoundedCornerShape(18.dp),
                                color = palette.cardSurface,
                            ) {
                                if (windowSpec.isDualPane && group.sheets.size > 1) {
                                    val pairs = group.sheets.chunked(2)
                                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                        pairs.forEachIndexed { pairIdx, pair ->
                                            Row(Modifier.fillMaxWidth()) {
                                                Box(Modifier.weight(1f)) {
                                                    TopListRow(pair[0], horizontalPadding = 12.dp) { onOpenSheet(pair[0]) }
                                                }
                                                Box(Modifier.weight(1f)) {
                                                    pair.getOrNull(1)?.let { second ->
                                                        TopListRow(second, horizontalPadding = 12.dp) { onOpenSheet(second) }
                                                    } ?: Spacer(Modifier.fillMaxWidth())
                                                }
                                            }
                                            if (pairIdx < pairs.lastIndex) {
                                                MediaHairlineDivider(startIndent = 12.dp, endIndent = 12.dp)
                                            }
                                        }
                                    }
                                } else {
                                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                        group.sheets.forEachIndexed { rowIndex, sheet ->
                                            TopListRow(sheet, horizontalPadding = 12.dp) { onOpenSheet(sheet) }
                                            if (rowIndex < group.sheets.lastIndex) {
                                                MediaHairlineDivider(startIndent = TopListCardDividerIndent, endIndent = 12.dp)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TagRow(square: SheetSquare, onSelect: (SheetTag?) -> Unit, onAll: () -> Unit) {
    val pinned = square.tags?.pinned.orEmpty()
    val chosen = square.tag
    val picked = chosen?.takeIf { tag -> pinned.none { it.id == tag.id } }
    val hasMore = square.tags?.groups?.isNotEmpty() == true || square.tagsFailed
    LazyRow(
        Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = XmLayout.PagePadding, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        item {
            BrowsePillChip(
                label = stringResource(R.string.music_tag_default),
                selected = chosen == null,
                onClick = { onSelect(null) },
                role = Role.RadioButton,
            )
        }
        if (picked != null) {
            item {
                BrowsePillChip(
                    label = picked.title,
                    selected = true,
                    onClick = { onSelect(picked) },
                    role = Role.RadioButton,
                )
            }
        }
        items(pinned) { tag ->
            BrowsePillChip(
                label = tag.title,
                selected = chosen?.id == tag.id,
                onClick = { onSelect(tag) },
                role = Role.RadioButton,
            )
        }
        if (hasMore) {
            item {
                BrowsePillChip(
                    label = stringResource(R.string.music_tag_all),
                    selected = false,
                    onClick = onAll,
                    role = Role.Button,
                    trailingIcon = XmIcons.Filled.ArrowDropDown,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagSheet(tags: SheetTags, chosen: SheetTag?, onSelect: (SheetTag) -> Unit, onDismiss: () -> Unit) {
    FloatingSheet(onDismiss = onDismiss, verticalSpacing = 12.dp) { dismiss ->
        FloatingSheetHeader(title = stringResource(R.string.music_tag_all), onDismiss = dismiss)
        val edgeState = rememberLazyListState()
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp).softPanelEdges(edgeState), state = edgeState,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            items(tags.groups) { group ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (group.title.isNotBlank()) {
                        Text(
                            text = group.title,
                            style = MaterialTheme.typography.titleSmall.copy(fontSize = 13.5.sp),
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        group.tags.forEach { tag ->
                            BrowsePillChip(
                                label = tag.title,
                                selected = chosen?.id == tag.id,
                                onClick = { onSelect(tag) },
                                role = Role.RadioButton,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetGrid(square: SheetSquare, onLoadMore: () -> Unit, onRetry: () -> Unit, onOpen: (MusicSheet) -> Unit) {
    val grid = rememberLazyGridState()
    val bottomClearance = LocalDockHeight.current + XmLayout.ItemGap
    LoadMoreEffect(
        { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index },
        { grid.layoutInfo.totalItemsCount },
        grid,
        square.page,
        square.loading,
        onLoadMore = onLoadMore,
    )
    val windowSpec = LocalWindowSpec.current
    val cellMinWidth = if (windowSpec.isDualPane) 132.dp else 104.dp
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyVerticalGrid(
            GridCells.Adaptive(cellMinWidth),
            Modifier.widthIn(max = windowSpec.browseMaxWidth).fillMaxSize().softScrollEdges(grid),
            grid,
            contentPadding = PaddingValues(start = windowSpec.pagePadding, end = windowSpec.pagePadding, top = 6.dp, bottom = bottomClearance),
            horizontalArrangement = Arrangement.spacedBy(if (windowSpec.isDualPane) 16.dp else XmLayout.ItemGap),
            verticalArrangement = Arrangement.spacedBy(if (windowSpec.isDualPane) 18.dp else 14.dp),
        ) {
            items(square.sheets, key = { it.id }) { SheetCard(it, Modifier.fillMaxWidth()) { onOpen(it) } }
            item(key = "footer", span = { GridItemSpan(maxLineSpan) }) { PagingFooter(square.loading, square.failed, !square.isEnd, onRetry) }
        }
    }
}

/** A list the plugin returned empty. */
@Composable
internal fun MusicNothing(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().padding(bottom = LocalDockHeight.current).padding(XmLayout.FormPadding), contentAlignment = Alignment.Center) {
        Text(
            stringResource(R.string.music_nothing),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}
