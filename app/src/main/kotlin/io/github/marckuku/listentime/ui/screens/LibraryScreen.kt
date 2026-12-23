package io.github.marckuku.listentime.ui.screens

import io.github.marckuku.listentime.settings.ContentModules
import io.github.marckuku.listentime.ui.components.softScrollEdges
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import io.github.marckuku.listentime.ui.components.MediaHairlineDivider
import io.github.marckuku.listentime.ui.components.TopGlassIconButton
import io.github.marckuku.listentime.ui.components.quietClickable
import io.github.marckuku.listentime.ui.components.rememberSettingsSplicedPalette
import io.github.marckuku.listentime.ui.components.tabular
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.foundation.layout.height
import androidx.compose.ui.unit.Dp
import io.github.marckuku.listentime.core.designsystem.LocalWindowSpec
import io.github.marckuku.listentime.core.designsystem.XmAlertDialog
import io.github.marckuku.listentime.core.model.MusicItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Checkbox
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.activity.compose.BackHandler
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import io.github.marckuku.listentime.ui.components.LocalDockHeight
import io.github.marckuku.listentime.ui.components.PlayingBars
import io.github.marckuku.listentime.ui.components.ReorderHandle
import io.github.marckuku.listentime.ui.components.ReorderState
import io.github.marckuku.listentime.ui.components.rememberAnimationsEnabled
import io.github.marckuku.listentime.ui.components.rememberReorderState
import io.github.marckuku.listentime.ui.components.reorderItem
import io.github.marckuku.listentime.ui.components.SectionHeader
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.marckuku.listentime.R
import io.github.marckuku.listentime.core.designsystem.XmLayout
import io.github.marckuku.listentime.core.media.ListenRecord
import io.github.marckuku.listentime.core.media.MusicLibrary
import io.github.marckuku.listentime.core.media.SongResume
import io.github.marckuku.listentime.core.media.UserSheet
import io.github.marckuku.listentime.core.model.ContentKind
import io.github.marckuku.listentime.core.model.MusicSheet
import io.github.marckuku.listentime.library.LibraryViewModel
import io.github.marckuku.listentime.ui.Destination
import io.github.marckuku.listentime.ui.components.Cover
import io.github.marckuku.listentime.ui.components.DefaultClickDebounceMs
import io.github.marckuku.listentime.ui.components.pressable
import io.github.marckuku.listentime.ui.components.ModeSwitch
import io.github.marckuku.listentime.ui.components.MusicCover
import io.github.marckuku.listentime.ui.components.SheetNameDialog
import io.github.marckuku.listentime.ui.components.SelectAllButton
import io.github.marckuku.listentime.ui.components.SelectionToolbar
import io.github.marckuku.listentime.ui.components.SelectionToolbarSpace
import io.github.marckuku.listentime.ui.components.ToolbarAction
import io.github.marckuku.listentime.ui.icons.XmIcons

/** How many items 继续听 shows. */
private const val ContinueCount = 10

/** What is playing now, so 继续听 can mark it: a song's key or an episode's track id. */
data class NowPlaying(val songKey: String? = null, val trackId: String? = null, val narrationKey: String? = null) {
    fun matches(record: ListenRecord): Boolean = when (record.kind) {
        ContentKind.Song -> songKey != null && record.albumId == songKey
        ContentKind.Narration -> record.trackId == narrationKey
        ContentKind.Episode -> trackId != null && record.trackId == trackId
    }
}

/** Where the 听过 overview leads. Null hooks hide what they would open until it exists. */
class LibraryLinks(
    val onOpenAlbum: (String) -> Unit,
    val onPlay: (String, String, Long) -> Unit,
    val onPlaySong: (SongResume) -> Unit,
    val onOpenRecent: () -> Unit,
    val onOpenSection: (LibrarySection) -> Unit,
    val onOpenStarred: (MusicSheet) -> Unit,
    /** 我喜欢 ([MusicLibrary.LikesId]) and 自建 sheets. */
    val onOpenSheet: ((String) -> Unit)? = null,
    /** Plays 我喜欢 from the top. */
    val onPlayLikes: ((List<MusicItem>) -> Unit)? = null,
    val onSearch: (() -> Unit)? = null,
    val onImportSheet: (() -> Unit)? = null,
    /** Opens account sign-in, as 我的 does. */
    val onLogin: (() -> Unit)? = null,
)

private enum class SheetGroup { Mine, Starred }

private class Tile(@StringRes val label: Int, val icon: ImageVector, val onClick: () -> Unit)

/**
 * 听过, after QQ 音乐's 我的 and 喜马拉雅's 我听: 继续听 with the latest of both kinds, then a 听书 section (the account
 * collections, or 书签 and a sign-in line when signed out) and a 音乐 section (我喜欢, then the user's own and starred
 * sheets).
 */
@Composable
fun LibraryScreen(
    viewModel: LibraryViewModel,
    music: MusicLibrary?,
    signedIn: Boolean,
    nowPlaying: NowPlaying,
    links: LibraryLinks,
    modules: ContentModules = ContentModules(),
) {
    val history by viewModel.listenHistory.collectAsStateWithLifecycle()
    val showMusic = music != null && modules.shows(ContentKind.Song)
    val liked = music?.liked?.collectAsStateWithLifecycle()?.value.orEmpty()
    val sheets = music?.sheets?.collectAsStateWithLifecycle()?.value.orEmpty()
    val starred = music?.starred?.collectAsStateWithLifecycle()?.value.orEmpty()
    var group by rememberSaveable { mutableStateOf(SheetGroup.Mine) }
    var creating by rememberSaveable { mutableStateOf(false) }
    // 管理歌单: check boxes and drag handles on the shown group, in place.
    var manageMode by rememberSaveable { mutableStateOf(false) }
    val managing = showMusic && manageMode
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var confirmDelete by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    val opened = remember { OpenedKeys() }
    val animated = rememberAnimationsEnabled()
    val haptics = LocalHapticFeedback.current
    val sheetOrder = rememberReorderState<UserSheet>(list, { sheetKey(it) }) { from, to -> music?.moveSheet(from, to) }
    val starredOrder = rememberReorderState<MusicSheet>(list, { starredKey(it) }) { from, to -> music?.moveStarred(from, to) }
    val keys = if (group == SheetGroup.Mine) sheets.map(::sheetKey) else starred.map(::starredKey)
    fun endManage() {
        manageMode = false
        selected = emptySet()
    }
    fun toggle(key: String) {
        selected = if (key in selected) selected - key else selected + key
    }
    fun startManage(key: String) {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        manageMode = true
        selected = setOf(key)
    }
    BackHandler(enabled = managing, onBack = ::endManage)
    // 继续听 holds the order it was opened with: starting one of them must not pull that card to the front under the
    // finger. The cards themselves stay live, because each one is read back by key from the newest history.
    val now = remember(history, modules.enabled) { history.orEmpty().filter { modules.shows(it.kind) } }
    val openedKeys = if (now.isEmpty()) null else opened.of(now.map(::recordKey))
    val latest = now.associateBy(::recordKey)
    val recent = openedKeys.orEmpty().mapNotNull(latest::get).take(ContinueCount)
    val bookmarksTile = Tile(R.string.listen_tab_bookmarks, XmIcons.Outlined.BookmarkBorder) {
        links.onOpenSection(LibrarySection.Bookmarks)
    }
    val tiles = listOf(
        Tile(R.string.listen_tab_subscriptions, XmIcons.Outlined.CollectionsBookmark) { links.onOpenSection(LibrarySection.Subscriptions) },
        Tile(R.string.library_favorites, XmIcons.Outlined.Star) { links.onOpenSection(LibrarySection.Favorites) },
        Tile(R.string.listen_tab_updates, XmIcons.Outlined.AutoAwesome) { links.onOpenSection(LibrarySection.Updates) },
        bookmarksTile,
        Tile(R.string.library_following, XmIcons.Outlined.Person) { links.onOpenSection(LibrarySection.Anchors) },
        Tile(R.string.listen_tab_cloud, XmIcons.Outlined.Sync) { links.onOpenSection(LibrarySection.Cloud) },
    )
    fun LazyListScope.booksSection() {
        item(key = "books") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionHeader(stringResource(R.string.tab_discover))
                if (signedIn) TileGrid(tiles) else SignedOutBooks(bookmarksTile, links.onLogin)
            }
        }
    }
    fun LazyListScope.musicSection() {
        if (!managing) {
            item(key = "musicHeading") {
                SectionHeader(stringResource(R.string.tab_music))
            }
            item(key = "likes") {
                LikesRow(
                    liked,
                    onClick = links.onOpenSheet?.let { open -> { open(MusicLibrary.LikesId) } },
                    onPlay = links.onPlayLikes?.takeIf { liked.isNotEmpty() }?.let { play -> { play(liked) } },
                )
            }
        }
        item(key = "sheetsHeader") {
            SheetsHeader(
                group, sheets.size, starred.size, { group = it; selected = emptySet() },
                onCreate = if (managing) null else ({ creating = true }),
                onImport = links.onImportSheet.takeUnless { managing },
            )
        }
        when (group) {
            SheetGroup.Mine -> if (sheets.isEmpty()) {
                item(key = "sheetsEmpty") { EmptySheets() { creating = true } }
            } else {
                items(if (managing) sheetOrder.items(sheets) else sheets, key = ::sheetKey) { sheet ->
                    val key = sheetKey(sheet)
                    SheetListRow(
                        sheet.coverUrl, sheet.name,
                        pluralStringResource(R.plurals.music_song_count, sheet.songs.size, sheet.songs.size),
                        modifier = if (managing) Modifier.reorderItem(this, sheetOrder, sheet, animated)
                            .semantics { this.selected = key in selected } else Modifier,
                        onClick = if (managing) ({ toggle(key) }) else links.onOpenSheet?.let { open -> { open(sheet.id) } },
                        onLongClick = if (managing) null else ({ startManage(key) }),
                        trailing = if (managing) ({ ManageTrailing(key in selected, sheetOrder, sheet) }) else null,
                    )
                }
            }
            SheetGroup.Starred -> if (starred.isEmpty()) {
                item(key = "starredEmpty") {
                    QuietLine(stringResource(R.string.library_starred_empty))
                }
            } else {
                items(if (managing) starredOrder.items(starred) else starred, key = ::starredKey) { sheet ->
                    val key = starredKey(sheet)
                    SheetListRow(
                        sheet.coverUrl, sheet.title,
                        listOfNotNull(
                            sheet.artist.takeIf { it.isNotBlank() },
                            sheet.worksNum?.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.music_song_count, it, it) },
                        ).joinToString(" · ").ifEmpty { null },
                        modifier = if (managing) Modifier.reorderItem(this, starredOrder, sheet, animated)
                            .semantics { this.selected = key in selected } else Modifier,
                        onClick = if (managing) ({ toggle(key) }) else ({ links.onOpenStarred(sheet) }),
                        onLongClick = if (managing) null else ({ startManage(key) }),
                        trailing = if (managing) ({ ManageTrailing(key in selected, starredOrder, sheet) }) else null,
                    )
                }
            }
        }
    }
    fun LazyListScope.sectionGap() {
        item(key = "sectionGap") { Spacer(Modifier.height(18.dp)) }
    }
    TabScaffold(
        Destination.Library.label,
        titleStyle = if (managing) MaterialTheme.typography.titleLarge else
            MaterialTheme.typography.headlineSmall.copy(fontSize = 25.sp, lineHeight = 31.sp, fontWeight = FontWeight.SemiBold),
        headline = if (managing) stringResource(R.string.history_selected, selected.size) else null,
        navigation = {
            if (managing) IconButton(onClick = ::endManage) { Icon(XmIcons.Outlined.Close, stringResource(R.string.action_cancel)) }
        },
        actions = {
            if (managing) {
                val all = keys.isNotEmpty() && keys.all { it in selected }
                SelectAllButton(all, keys.isNotEmpty()) { selected = if (all) emptySet() else keys.toSet() }
            } else {
                if (showMusic && (sheets.isNotEmpty() || starred.isNotEmpty())) {
                    IconButton(onClick = { manageMode = true }) {
                        Icon(XmIcons.Outlined.Checklist, stringResource(R.string.library_manage_sheets))
                    }
                }
                links.onSearch?.let { search ->
                    TopGlassIconButton(XmIcons.Outlined.Search, stringResource(R.string.library_search), search)
                }
                Spacer(Modifier.width(8.dp))
            }
        },
    ) { padding ->
        val dockHeight = LocalDockHeight.current
        val windowSpec = LocalWindowSpec.current
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                Modifier.widthIn(max = windowSpec.browseMaxWidth.coerceAtMost(960.dp)).fillMaxSize().softScrollEdges(list), list,
                contentPadding = PaddingValues(top = 4.dp, bottom = dockHeight + if (managing) SelectionToolbarSpace else XmLayout.ItemGap),
            ) {
                if (recent.isNotEmpty() && !managing) {
                    item(key = "continue") {
                        ContinueRow(recent, nowPlaying, links.onOpenRecent) { record ->
                            viewModel.resume(record, links.onPlay, links.onPlaySong)
                        }
                    }
                    item(key = "continueGap") { Spacer(Modifier.height(18.dp)) }
                }
                val showBooks = !managing && modules.shows(ContentKind.Episode)
                if (!showBooks && !showMusic && recent.isEmpty() && history != null) {
                    item { QuietLine(stringResource(R.string.library_recent_empty)) }
                }
                when {
                    showBooks && showMusic -> if (modules.first.kind == ContentKind.Song) {
                        musicSection()
                        sectionGap()
                        booksSection()
                    } else {
                        booksSection()
                        sectionGap()
                        musicSection()
                    }
                    showBooks -> booksSection()
                    showMusic -> musicSection()
                }
            }
            val starredGroup = group == SheetGroup.Starred
            SelectionToolbar(managing) {
                ToolbarAction(
                    if (starredGroup) R.string.music_unstar else R.string.downloads_delete,
                    if (starredGroup) XmIcons.Filled.Star else XmIcons.Outlined.Delete,
                    selected.isNotEmpty(), inlineLabel = true,
                ) { confirmDelete = true }
            }
        }
    }
    if (creating && showMusic && music != null) {
        NewSheetDialog(onDismiss = { creating = false }) { name ->
            creating = false
            music.createSheet(name)
        }
    }
    if (confirmDelete && showMusic && music != null) {
        XmAlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(if (group == SheetGroup.Mine) R.string.music_sheets_delete_title else R.string.music_sheets_unstar_title)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    if (group == SheetGroup.Mine) music.deleteSheets(sheets.filter { sheetKey(it) in selected }.map { it.id })
                    else starred.filter { starredKey(it) in selected }.forEach(music::unstar)
                    endManage()
                }) { Text(stringResource(if (group == SheetGroup.Mine) R.string.downloads_delete else R.string.music_unstar)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

private fun sheetKey(sheet: UserSheet) = "sheet:${sheet.id}"

/** One 继续听 card per album, or per song, whichever kind it is. */
private fun recordKey(record: ListenRecord) = "${record.kind.key}:${record.albumId}"

/**
 * The 继续听 cards in the order they were first shown. A record already on screen keeps its place when it is played
 * again, so a card never moves out from under the finger that started it; one met for the first time comes to the front,
 * which is how a newly started book gets there. [of] answers the same list for the same history, so redrawing is safe.
 */
private class OpenedKeys {
    private val shown = ArrayList<String>()

    fun of(keys: List<String>): List<String> {
        val fresh = keys.filterNot { it in shown }
        shown.retainAll(keys.toSet())
        if (fresh.isNotEmpty()) shown.addAll(0, fresh)
        return shown
    }
}

private fun starredKey(sheet: MusicSheet) = "starred:${sheet.platform}:${sheet.id}"

@Composable
private fun <T> ManageTrailing(checked: Boolean, order: ReorderState<T>, item: T) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = null)
        ReorderHandle(order, item)
    }
}

/** 继续听: the latest items of both kinds; its title opens 最近播放. */
@Composable
private fun ContinueRow(records: List<ListenRecord>, nowPlaying: NowPlaying, onOpenRecent: () -> Unit, onResume: (ListenRecord) -> Unit) {
    // As the shelves on 听书 home: a heading with 全部 at its end, and the covers below.
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SectionHeader(stringResource(R.string.library_continue), actionLabel = stringResource(R.string.library_continue_all), onAction = onOpenRecent)
        LazyRow(
            contentPadding = PaddingValues(horizontal = XmLayout.PagePadding),
            horizontalArrangement = Arrangement.spacedBy(XmLayout.ItemGap),
        ) {
            items(records, key = ::recordKey) { record ->
                ContinueCard(record, nowPlaying.matches(record)) { onResume(record) }
            }
        }
    }
}

@Composable
private fun ContinueCard(record: ListenRecord, playing: Boolean, onClick: () -> Unit) {
    val song = record.kind == ContentKind.Song
    val novel = record.kind == ContentKind.Narration
    val title = if (song) record.trackTitle.ifBlank { record.albumTitle } else record.albumTitle.ifBlank { record.trackTitle }
    val detail = if (song) record.anchor else record.trackTitle
    Column(Modifier.width(if (novel) 84.dp else 112.dp).pressable(onClick, debounceMs = DefaultClickDebounceMs)) {
        Box(Modifier.fillMaxWidth().height(112.dp).clip(MaterialTheme.shapes.medium)) {
            when (record.kind) {
                ContentKind.Narration -> BookCover(record.albumTitle, record.coverUrl, Modifier.matchParentSize(),
                    author = record.anchor, elevation = 0.dp)
                ContentKind.Song -> MusicCover(record.coverUrl, Modifier.matchParentSize())
                ContentKind.Episode -> Cover(record.coverUrl, Modifier.matchParentSize())
            }
            if (!song && record.durationMs > 0) {
                val progress = (record.positionMs.toFloat() / record.durationMs).coerceIn(0f, 1f)
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.align(Alignment.BottomStart).padding(horizontal = 8.dp, vertical = 7.dp).fillMaxWidth().height(3.dp),
                    strokeCap = StrokeCap.Round,
                    gapSize = 0.dp,
                    drawStopIndicator = {},
                    color = Color.White, trackColor = Color.Black.copy(alpha = 0.42f),
                )
            }
            CoverKindBadge(record.kind, Modifier.align(Alignment.TopStart).padding(BadgeInset))
            if (playing) {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(6.dp).size(24.dp).clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    PlayingBars(Modifier.size(12.dp), MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }
        }
        Text(
            title, modifier = Modifier.padding(top = 6.dp),
            style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
            color = if (playing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (detail.isNotBlank() && detail != title) {
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private val BadgeSize = 18.dp
private val BadgeInset = 6.dp

private val ContentKind.badgeIcon get() = when (this) {
    ContentKind.Song -> XmIcons.Filled.MusicNote
    ContentKind.Episode -> XmIcons.Filled.Headphones
    ContentKind.Narration -> XmIcons.Filled.MenuBook
}

private val ContentKind.badgeLabel get() = when (this) {
    ContentKind.Song -> R.string.tab_music
    ContentKind.Episode -> R.string.tab_discover
    ContentKind.Narration -> R.string.recent_novels
}

/** The kind on a cover's corner: a white mark on a soft dark disc, readable on any picture. */
@Composable
private fun CoverKindBadge(kind: ContentKind, modifier: Modifier = Modifier) {
    Box(modifier.size(20.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
        Icon(
            kind.badgeIcon,
            contentDescription = stringResource(kind.badgeLabel),
            Modifier.size(12.dp), tint = Color.White,
        )
    }
}

/** A small round mark on a cover that tells 听书 from 音乐. */
@Composable
internal fun KindBadge(kind: ContentKind, modifier: Modifier = Modifier, size: Dp = BadgeSize) {
    Box(
        modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.92f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            kind.badgeIcon,
            contentDescription = stringResource(kind.badgeLabel),
            Modifier.size(size * 0.65f),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SignedOutBooks(bookmarks: Tile, onLogin: (() -> Unit)?) {
    Column(Modifier.padding(horizontal = XmLayout.PagePadding), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ShortcutTile(bookmarks, Modifier.fillMaxWidth())
        if (onLogin != null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.library_sign_in_hint), Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FilledTonalButton(onClick = onLogin) { Text(stringResource(R.string.library_sign_in)) }
            }
        }
    }
}

/** 我喜欢 as a row of its own, as QQ 音乐 has it: mosaic, name and count, and a play button for the whole list. */
@Composable
private fun LikesRow(songs: List<MusicItem>, onClick: (() -> Unit)?, onPlay: (() -> Unit)?, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().then(if (onClick != null) Modifier.quietClickable(onClick = onClick) else Modifier).heightIn(min = 64.dp)
            .padding(start = XmLayout.PagePadding, end = if (onPlay != null) 4.dp else XmLayout.PagePadding)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(XmLayout.ItemGap),
    ) {
        if (songs.isEmpty()) {
            Box(
                Modifier.size(46.dp).clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(XmIcons.Filled.Favorite, contentDescription = null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        } else {
            SheetMosaic(songs, Modifier.size(46.dp), MaterialTheme.shapes.medium)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(R.string.music_favorites), style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, lineHeight = 20.sp), fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                pluralStringResource(R.plurals.music_song_count, songs.size, songs.size),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
            )
        }
        onPlay?.let {
            IconButton(onClick = it) {
                Icon(XmIcons.Filled.PlayArrow, stringResource(R.string.music_play_all), tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

/** One quiet line where a list is empty. */
@Composable
private fun QuietLine(text: String, modifier: Modifier = Modifier) {
    Text(
        text, modifier.fillMaxWidth().padding(horizontal = XmLayout.PagePadding, vertical = 12.dp),
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun TileGrid(tiles: List<Tile>) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = XmLayout.PagePadding)) {
        val columns = when {
            maxWidth >= 520.dp && LocalDensity.current.fontScale <= 1.2f -> 3
            maxWidth < 300.dp || LocalDensity.current.fontScale > 1.4f -> 1
            else -> 2
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            tiles.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { tile -> ShortcutTile(tile, Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun ShortcutTile(tile: Tile, modifier: Modifier = Modifier) {
    val palette = rememberSettingsSplicedPalette()
    Row(
        modifier.pressable(tile.onClick).background(palette.cardSurface, RoundedCornerShape(16.dp))
            .heightIn(min = 54.dp).padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(36.dp).background(palette.listenBg, CircleShape), contentAlignment = Alignment.Center) {
            Icon(tile.icon, contentDescription = null, Modifier.size(20.dp), tint = palette.listenFg)
        }
        Text(stringResource(tile.label), style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** 自建 n · 收藏 n, switched in place, with 新建 and 导入 at the end. */
@Composable
private fun SheetsHeader(
    group: SheetGroup,
    mine: Int,
    starred: Int,
    onGroup: (SheetGroup) -> Unit,
    onCreate: (() -> Unit)?,
    onImport: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    // Smaller than the card's heading: it switches the list below rather than naming a section.
    Row(modifier.fillMaxWidth().padding(top = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        ModeSwitch(
            SheetGroup.entries, group,
            label = { if (it == SheetGroup.Mine) stringResource(R.string.library_sheets_mine, mine) else stringResource(R.string.library_sheets_starred, starred) },
            onSelect = onGroup, modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            textStyle = MaterialTheme.typography.titleSmall.tabular(),
        )
        onCreate?.let { IconButton(onClick = it) { Icon(XmIcons.Outlined.Add, stringResource(R.string.library_sheet_new)) } }
        onImport?.let { IconButton(onClick = it) { Icon(XmIcons.Outlined.Input, stringResource(R.string.library_sheet_import)) } }
    }
}

@Composable
private fun EmptySheets(modifier: Modifier = Modifier, onCreate: () -> Unit) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = XmLayout.PagePadding, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(XmLayout.ItemGap),
    ) {
        Text(
            stringResource(R.string.library_sheets_empty), Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FilledTonalButton(onClick = onCreate) { Text(stringResource(R.string.library_sheet_new)) }
    }
}

/** A sheet on the overview: cover, name and one quiet line; while managing, a check box and a drag handle end it. */
@Composable
private fun SheetListRow(
    cover: String?,
    name: String,
    meta: String?,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)?,
    onLongClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val click = if (onClick == null) Modifier else Modifier.quietClickable(onLongClick = onLongClick, onClick = onClick)
    Column(modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)) {
        Row(
            Modifier.fillMaxWidth().then(click).heightIn(min = 64.dp)
                .padding(start = XmLayout.PagePadding, end = if (trailing != null) 4.dp else XmLayout.PagePadding)
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(XmLayout.ItemGap),
        ) {
            MusicCover(cover, Modifier.size(46.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(name, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, lineHeight = 20.sp), fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (meta != null) {
                    Text(
                        meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            trailing?.invoke()
        }
        MediaHairlineDivider(startIndent = XmLayout.PagePadding + 46.dp + XmLayout.ItemGap)
    }
}

/** 新建歌单: one name field. */
@Composable
internal fun NewSheetDialog(onDismiss: () -> Unit, onCreate: (String) -> Unit) =
    SheetNameDialog(stringResource(R.string.library_sheet_new), stringResource(R.string.library_sheet_create), onDismiss, onConfirm = onCreate)
