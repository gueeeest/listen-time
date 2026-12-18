@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.marckuku.listentime.ui.screens

import io.github.marckuku.listentime.ui.components.softScrollEdges
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.marckuku.listentime.R
import io.github.marckuku.listentime.core.designsystem.XmLayout
import io.github.marckuku.listentime.core.media.MusicLibrary
import io.github.marckuku.listentime.core.model.MusicAlbum
import io.github.marckuku.listentime.core.model.MusicArtist
import io.github.marckuku.listentime.core.model.MusicItem
import io.github.marckuku.listentime.core.model.MusicSheet
import io.github.marckuku.listentime.core.model.PluginMedia
import io.github.marckuku.listentime.core.plugin.isVirtual
import io.github.marckuku.listentime.music.MusicDetailKind
import io.github.marckuku.listentime.music.MusicDetailViewModel
import io.github.marckuku.listentime.music.Paged
import io.github.marckuku.listentime.ui.components.AddToSheetSheet
import io.github.marckuku.listentime.ui.components.DetailHero
import io.github.marckuku.listentime.ui.components.DetailPage
import io.github.marckuku.listentime.ui.components.ErrorState
import io.github.marckuku.listentime.ui.components.FloatingSheet
import io.github.marckuku.listentime.ui.components.FloatingSheetHeader
import io.github.marckuku.listentime.ui.components.ListSkeleton
import io.github.marckuku.listentime.ui.components.LoadMoreEffect
import io.github.marckuku.listentime.ui.components.LocalMusicLibrary
import io.github.marckuku.listentime.ui.components.LocalSongDownloads
import io.github.marckuku.listentime.ui.components.MediaHairlineDivider
import io.github.marckuku.listentime.ui.components.MusicAlbumRow
import io.github.marckuku.listentime.ui.components.MusicCover
import io.github.marckuku.listentime.ui.components.MusicSquareRowDividerIndent
import io.github.marckuku.listentime.ui.components.PagerTabs
import io.github.marckuku.listentime.ui.components.PagingFooter
import io.github.marckuku.listentime.ui.components.SelectionToolbar
import io.github.marckuku.listentime.ui.components.SelectionToolbarSpace
import io.github.marckuku.listentime.ui.components.SettlingPager
import io.github.marckuku.listentime.ui.components.SongRow
import io.github.marckuku.listentime.ui.components.SongRowDividerIndent
import io.github.marckuku.listentime.ui.components.ToolbarAction
import io.github.marckuku.listentime.ui.components.TopGlassIconButton
import io.github.marckuku.listentime.ui.components.formatCount
import io.github.marckuku.listentime.ui.components.quietClickable
import io.github.marckuku.listentime.ui.components.rememberBottomBarClearance
import io.github.marckuku.listentime.ui.components.rememberShowMessage
import io.github.marckuku.listentime.ui.components.tabular
import io.github.marckuku.listentime.ui.icons.XmIcons
import kotlinx.coroutines.launch

private val HeroCover = 114.dp
private val ArtistAvatar = 78.dp

/**
 * 歌单, 榜单, 专辑 and 歌手 from a plugin. The first three share the album page's head and a song list with 播放全部 on
 * top; 歌手 has its songs and albums in two tabs. Tapping a song plays the list from that song.
 */
@Composable
internal fun MusicDetailScreen(
    viewModel: MusicDetailViewModel,
    onBack: () -> Unit,
    onOpenAlbum: (MusicAlbum) -> Unit,
    onPlay: (List<MusicItem>, Int) -> Unit,
    onPlayNext: (MusicItem) -> Unit = {},
    playingKey: String? = null,
) {
    LaunchedEffect(viewModel) { viewModel.start() }
    val item by viewModel.item.collectAsStateWithLifecycle()
    val songs by viewModel.songs.collectAsStateWithLifecycle()
    val title = item.title()
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    val showMessage = rememberShowMessage()
    val downloads = LocalSongDownloads.current
    val library = LocalMusicLibrary.current
    val scheme = MaterialTheme.colorScheme
    var selecting by rememberSaveable { mutableStateOf(false) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var adding by remember { mutableStateOf<List<MusicItem>?>(null) }
    val chosen = songs.items.filter { it.key in selected }
    fun endSelection() {
        selecting = false
        selected = emptySet()
    }
    BackHandler(enabled = selecting, onBack = ::endSelection)
    val selection = SongSelection(
        active = selecting,
        selected = selected,
        onToggle = { song -> selected = if (song.key in selected) selected - song.key else selected + song.key },
        onStart = { song ->
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            selecting = true
            selected = setOf(song.key)
        },
    )
    DetailPage(
        onBack,
        if (selecting) stringResource(R.string.history_selected, selected.size) else title,
        header = { MusicHero(item) },
        navigation = if (selecting) ({
            TopGlassIconButton(XmIcons.Outlined.Close, stringResource(R.string.action_cancel), ::endSelection)
        }) else null,
        pinTitle = selecting,
        actions = {
            if (selecting) {
                val all = songs.items.isNotEmpty() && songs.items.all { it.key in selected }
                TopGlassIconButton(
                    icon = XmIcons.Outlined.DoneAll,
                    contentDescription = stringResource(if (all) R.string.batch_clear_selection else R.string.history_select_all),
                    onClick = { selected = if (all) emptySet() else songs.items.mapTo(HashSet()) { it.key } },
                    tint = if (all) scheme.primary else scheme.onSurface,
                )
            } else {
                val sheet = item as? MusicSheet
                if (sheet != null && library != null) StarAction(library, sheet)
            }
        },
    ) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.fillMaxSize()) {
                if (viewModel.kind == MusicDetailKind.Artist && !item.isVirtual) {
                    ArtistPages(viewModel, songs, onOpenAlbum, onPlay, onPlayNext, playingKey, selection)
                } else {
                    val list = rememberLazyListState()
                    SongList(songs, list, viewModel::loadMoreSongs, viewModel::retrySongs, onPlay, onPlayNext, playingKey, total = item.count(), selection)
                }
            }
            SelectionToolbar(selecting) {
                val any = chosen.isNotEmpty()
                if (library != null) ToolbarAction(R.string.music_add_to_sheet, XmIcons.Outlined.PlaylistAdd, any) { adding = chosen }
                if (downloads != null) ToolbarAction(R.string.player_download, XmIcons.Outlined.Download, any) {
                    val queue = chosen
                    endSelection()
                    scope.launch {
                        val added = queue.count { downloads.download(it, null) }
                        if (added > 0) showMessage(resources.getQuantityString(R.plurals.music_download_added, added, added))
                    }
                }
            }
        }
    }
    adding?.let { AddToSheetSheet(it, onDismiss = { adding = null }, onDone = ::endSelection) }
}

/** Multi-select on a plugin's song list: whether it is on, what is chosen, and how a row changes it. */
private class SongSelection(
    val active: Boolean,
    val selected: Set<String>,
    val onToggle: (MusicItem) -> Unit,
    val onStart: (MusicItem) -> Unit,
)

@Composable
private fun StarAction(library: MusicLibrary, sheet: MusicSheet) {
    val starred by library.starred.collectAsStateWithLifecycle()
    val on = starred.any { it.platform == sheet.platform && it.id == sheet.id }
    val haptics = LocalHapticFeedback.current
    val showMessage = rememberShowMessage()
    val starredText = stringResource(R.string.music_star_done)
    val unstarredText = stringResource(R.string.music_unstar_done)
    val scheme = MaterialTheme.colorScheme
    TopGlassIconButton(
        icon = if (on) XmIcons.Filled.Star else XmIcons.Outlined.Star,
        contentDescription = stringResource(if (on) R.string.library_unstar else R.string.library_star),
        onClick = {
            if (on) {
                library.unstar(sheet)
                haptics.performHapticFeedback(HapticFeedbackType.ToggleOff)
                showMessage(unstarredText)
            } else {
                library.star(sheet)
                haptics.performHapticFeedback(HapticFeedbackType.ToggleOn)
                showMessage(starredText)
            }
        },
        tint = if (on) scheme.primary else scheme.onSurface,
    )
}

@Composable
private fun ColumnScope.ArtistPages(
    viewModel: MusicDetailViewModel,
    songs: Paged<MusicItem>,
    onOpenAlbum: (MusicAlbum) -> Unit,
    onPlay: (List<MusicItem>, Int) -> Unit,
    onPlayNext: (MusicItem) -> Unit = {},
    playingKey: String?,
    selection: SongSelection,
) {
    val pager = rememberPagerState { 2 }
    val songList = rememberLazyListState()
    val albumList = rememberLazyListState()
    val albums by viewModel.albums.collectAsStateWithLifecycle()
    val bottomClearance = rememberBottomBarClearance()
    LaunchedEffect(pager.currentPage) { if (pager.currentPage == 1) viewModel.startAlbums() }
    PagerTabs(pager, listOf(stringResource(R.string.music_tab_songs), stringResource(R.string.music_tab_albums)))
    SettlingPager(pager, Modifier.weight(1f).fillMaxWidth()) { page ->
        Column(Modifier.fillMaxWidth()) {
            if (page == 0) {
                SongList(songs, songList, viewModel::loadMoreSongs, viewModel::retrySongs, onPlay, onPlayNext, playingKey, total = null, selection)
            } else {
                PagedList(albums, albumList, viewModel::loadMoreAlbums, viewModel::retryAlbums, bottomSpace = bottomClearance) {
                    itemsIndexed(albums.items, key = { index, album -> "$index:${album.id}" }) { index, album ->
                        Column(Modifier.fillMaxWidth()) {
                            MusicAlbumRow(album) { onOpenAlbum(album) }
                            if (index < albums.items.lastIndex) {
                                MediaHairlineDivider(startIndent = MusicSquareRowDividerIndent)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.SongList(
    songs: Paged<MusicItem>,
    list: LazyListState,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    onPlay: (List<MusicItem>, Int) -> Unit,
    onPlayNext: (MusicItem) -> Unit = {},
    playingKey: String?,
    total: Int?,
    selection: SongSelection,
) {
    val bottomClearance = if (selection.active) rememberBottomBarClearance(SelectionToolbarSpace) else rememberBottomBarClearance()
    PagedList(songs, list, onLoadMore, onRetry, bottomSpace = bottomClearance) {
        item(key = "play_all") {
            PlayAllRow(total ?: songs.items.size.takeIf { songs.isEnd }) { if (!selection.active) onPlay(songs.items, 0) }
        }
        itemsIndexed(songs.items, key = { index, song -> "$index:${song.id}" }) { index, song ->
            Column(Modifier.fillMaxWidth()) {
                SongRow(
                    song,
                    playing = song.key == playingKey,
                    onPlayNext = { onPlayNext(song) },
                    onLongClick = if (selection.active) null else ({ selection.onStart(song) }),
                    trailing = if (selection.active) ({
                        Checkbox(checked = song.key in selection.selected, onCheckedChange = null, Modifier.padding(12.dp))
                    }) else null,
                ) { if (selection.active) selection.onToggle(song) else onPlay(songs.items, index) }
                if (index < songs.items.lastIndex) {
                    MediaHairlineDivider(startIndent = SongRowDividerIndent)
                }
            }
        }
    }
}

/** A list that pages itself, with a skeleton before its first page and a retry when that page fails. */
@Composable
internal fun <T> ColumnScope.PagedList(
    paged: Paged<T>,
    list: LazyListState,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    bottomSpace: Dp = 8.dp,
    content: LazyListScope.() -> Unit,
) {
    when {
        paged.page == 0 && paged.failed -> ErrorState("generic", onRetry, Modifier.weight(1f))
        paged.page == 0 -> ListSkeleton(Modifier.weight(1f))
        paged.items.isEmpty() -> MusicNothing(Modifier.weight(1f))
        else -> {
            LoadMoreEffect({ list.layoutInfo.visibleItemsInfo.lastOrNull()?.index }, { list.layoutInfo.totalItemsCount }, list, paged.page,
                paged.loading, onLoadMore = onLoadMore)
            LazyColumn(Modifier.weight(1f).fillMaxWidth().widthIn(max = XmLayout.ContentWidth).softScrollEdges(list), list, PaddingValues(bottom = bottomSpace)) {
                content()
                item(key = "footer") { PagingFooter(paged.loading, paged.failed, !paged.isEnd, onRetry) }
            }
        }
    }
}

/** The page's main action: crisp tonal play badge, label, tabular count, and hairline divider without touch ripple. */
@Composable
internal fun PlayAllRow(count: Int?, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .quietClickable(role = Role.Button, onClick = onClick)
                .heightIn(min = 50.dp)
                .padding(horizontal = XmLayout.PagePadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(scheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    XmIcons.Filled.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = scheme.onPrimaryContainer,
                )
            }
            Text(
                stringResource(R.string.music_play_all),
                style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp),
                fontWeight = FontWeight.SemiBold,
            )
            if (count != null && count > 0) {
                Text(
                    pluralStringResource(R.plurals.music_song_count, count, count),
                    style = MaterialTheme.typography.bodySmall.tabular().copy(fontSize = 12.5.sp),
                    color = scheme.onSurfaceVariant,
                )
            }
        }
        MediaHairlineDivider(startIndent = 0.dp, endIndent = 0.dp)
    }
}

/**
 * The head of an artist page: bordered & shadowed circular avatar over its own blurred backdrop, tabular numbers,
 * and a collapsible introduction opening a full floating sheet when truncated.
 */
@Composable
private fun ArtistHero(artist: MusicArtist) {
    val scheme = MaterialTheme.colorScheme
    DetailHero(artist.avatar) {
        Column(
            Modifier
                .widthIn(max = XmLayout.ContentWidth)
                .fillMaxWidth()
                .padding(horizontal = XmLayout.PagePadding)
                .padding(top = 4.dp, bottom = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            MusicCover(
                artist.avatar,
                Modifier
                    .size(ArtistAvatar)
                    .shadow(elevation = 6.dp, shape = CircleShape)
                    .border(2.dp, scheme.surface.copy(alpha = 0.85f), CircleShape),
                CircleShape,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                artist.name,
                style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp, lineHeight = 25.sp),
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            heroNumbers(artist)?.let {
                Spacer(Modifier.height(4.dp))
                Text(
                    it,
                    style = MaterialTheme.typography.labelMedium.tabular(),
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
            artist.description.takeIf { it.isNotBlank() }?.let { intro ->
                Spacer(Modifier.height(8.dp))
                var truncated by remember(intro) { mutableStateOf(false) }
                var showIntro by rememberSaveable(artist.id) { mutableStateOf(false) }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (truncated) Modifier.quietClickable(role = Role.Button) { showIntro = true } else Modifier),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        intro,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp, lineHeight = 18.sp),
                        color = scheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        onTextLayout = { if (!truncated && it.hasVisualOverflow) truncated = true },
                    )
                    if (truncated) {
                        Icon(
                            XmIcons.Outlined.ChevronRight,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp).padding(bottom = 1.dp),
                            tint = scheme.onSurfaceVariant,
                        )
                    }
                }
                if (showIntro) {
                    FloatingSheet(onDismiss = { showIntro = false }, scrollable = true) { dismiss ->
                        FloatingSheetHeader(title = artist.name, onDismiss = dismiss)
                        Text(
                            intro,
                            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                            color = scheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}

/** The head of a playlist, chart, or album: blurred backdrop, 114dp cover, title, byline, and tabular stats. */
@Composable
private fun MusicHero(item: PluginMedia) {
    if (item is MusicArtist) {
        ArtistHero(item)
        return
    }
    val shape = RoundedCornerShape(14.dp)
    val scheme = MaterialTheme.colorScheme
    DetailHero(item.cover()) {
        Row(
            Modifier
                .widthIn(max = XmLayout.ContentWidth)
                .fillMaxWidth()
                .padding(horizontal = XmLayout.PagePadding)
                .padding(top = 4.dp, bottom = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MusicCover(item.cover(), Modifier.size(HeroCover).shadow(elevation = 10.dp, shape = shape), shape)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    item.title(),
                    style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp, lineHeight = 26.sp),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                item.byline()?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                        fontWeight = FontWeight.Medium,
                        color = scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                heroNumbers(item)?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.labelMedium.tabular(),
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun heroNumbers(item: PluginMedia): String? {
    val parts = buildList {
        item.count()?.takeIf { it > 0 }?.let { add(pluralStringResource(R.plurals.music_song_count, it, it)) }
        when (item) {
            is MusicSheet -> item.playCount?.takeIf { it > 0 }?.let { add(stringResource(R.string.rank_plays, formatCount(it))) }
            is MusicAlbum -> item.date.takeIf { it.isNotBlank() }?.let { add(it) }
            is MusicArtist -> item.fans?.takeIf { it > 0 }?.let { add(stringResource(R.string.music_fans, formatCount(it))) }
            else -> Unit
        }
    }
    return parts.joinToString(" · ").ifEmpty { null }
}

private fun PluginMedia.title(): String = when (this) {
    is MusicSheet -> title
    is MusicAlbum -> title
    is MusicArtist -> name
    is MusicItem -> title
}

private fun PluginMedia.cover(): String? = when (this) {
    is MusicSheet -> coverUrl
    is MusicAlbum -> artwork
    is MusicArtist -> avatar
    is MusicItem -> artwork
}

private fun PluginMedia.byline(): String? = when (this) {
    is MusicSheet -> artist
    is MusicAlbum -> artist
    is MusicArtist -> null
    is MusicItem -> artist
}?.takeIf { it.isNotBlank() }

private fun PluginMedia.count(): Int? = when (this) {
    is MusicSheet -> worksNum
    is MusicAlbum -> worksNum
    is MusicArtist -> worksNum
    is MusicItem -> null
}
