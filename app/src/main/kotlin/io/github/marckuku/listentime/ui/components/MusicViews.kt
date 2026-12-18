package io.github.marckuku.listentime.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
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
import io.github.marckuku.listentime.core.download.DownloadState
import io.github.marckuku.listentime.core.download.DownloadTask
import io.github.marckuku.listentime.core.model.MusicAlbum
import io.github.marckuku.listentime.core.model.MusicArtist
import io.github.marckuku.listentime.core.model.MusicItem
import io.github.marckuku.listentime.core.model.MusicSheet
import io.github.marckuku.listentime.core.plugin.splitArtists
import io.github.marckuku.listentime.music.MusicDetailKind
import io.github.marckuku.listentime.ui.icons.XmIcons
import kotlinx.coroutines.launch

/** Opens an artist or album detail page from any song list menu without coupling row components to navigation. */
val LocalMusicLookup = compositionLocalOf<((MusicDetailKind, MusicItem, String) -> Unit)?> { null }

/** Hairline divider indents matching the text start of each music list row variant. */
internal val SongRowDividerIndent = 74.dp
internal val MusicSquareRowDividerIndent = 80.dp
internal val TopListCardDividerIndent = 82.dp

/** A square cover; without an image it uses the neutral spliced palette surface with a subtle note glyph. */
@Composable
fun MusicCover(url: String?, modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(10.dp)) {
    if (url != null) {
        Cover(url, modifier, shape)
        return
    }
    val palette = rememberSettingsSplicedPalette()
    Box(modifier.clip(shape).background(palette.softSurface), contentAlignment = Alignment.Center) {
        Icon(
            XmIcons.Filled.MusicNote,
            contentDescription = null,
            modifier = Modifier.fillMaxSize(0.4f),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.68f),
        )
    }
}

/** A sheet in a 3-column browse grid: rounded artwork with compact play-count pill and two-line title. */
@Composable
fun SheetCard(sheet: MusicSheet, modifier: Modifier = Modifier, onClick: () -> Unit = {}) {
    Column(modifier.pressable(onClick), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
            MusicCover(sheet.coverUrl, Modifier.matchParentSize(), RoundedCornerShape(12.dp))
            sheet.playCount?.takeIf { it > 0 }?.let { PlayCountBadge(it, Modifier.align(Alignment.BottomEnd)) }
        }
        Text(
            text = sheet.title,
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.5.sp, lineHeight = 18.sp),
            fontWeight = FontWeight.Medium,
            minLines = 2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * A song row: 46dp artwork, title and artist · album without background tint or touch ripple. When playing,
 * animates smoothly to primary accent text + live animated equalizer bars.
 */
@Composable
fun SongRow(
    song: MusicItem,
    modifier: Modifier = Modifier,
    playing: Boolean = false,
    onPlayNext: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    extraItems: List<SongMenuItem> = emptyList(),
    sourceTag: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit = {},
) {
    val scheme = MaterialTheme.colorScheme
    val titleColor = animateUiColor(if (playing) scheme.primary else scheme.onSurface, "songRowTitle")
    val ends = trailing != null || onPlayNext != null
    Row(
        modifier
            .fillMaxWidth()
            .quietClickable(role = Role.Button, onLongClick = onLongClick, onClick = onClick)
            .heightIn(min = 60.dp)
            .padding(start = XmLayout.PagePadding, end = if (ends) 4.dp else XmLayout.PagePadding)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        MusicCover(song.artwork, Modifier.size(46.dp), RoundedCornerShape(10.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = song.title,
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, lineHeight = 20.sp),
                fontWeight = if (playing) FontWeight.SemiBold else FontWeight.Medium,
                color = titleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = listOf(song.artist, song.album).filter { it.isNotBlank() }.joinToString(" · ")
            if (meta.isNotEmpty() || !sourceTag.isNullOrBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (meta.isNotEmpty()) {
                        Text(
                            text = meta,
                            modifier = Modifier.weight(1f, fill = false),
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp, lineHeight = 17.sp),
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (!sourceTag.isNullOrBlank()) {
                        Text(
                            text = sourceTag,
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(scheme.surfaceContainer)
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp, lineHeight = 14.sp),
                            fontWeight = FontWeight.Medium,
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        if (playing) {
            PlayingBars(Modifier.padding(end = 6.dp).size(PlayingMarkSize))
        }
        when {
            trailing != null -> trailing()
            onPlayNext != null -> SongMenu(song, playing, onPlayNext, extraItems)
        }
    }
}

/** An action a list adds to the song menu after the shared ones, such as 从歌单移除. */
class SongMenuItem(val text: String, val icon: ImageVector, val onClick: () -> Unit)

/**
 * The song menu, shared by every song list: 下一首播放 and 加入歌单 (with [LocalMusicLibrary]), 下载 (with
 * [LocalSongDownloads], showing what the download is doing), then [extraItems]. [onPlayNext] null leaves 下一首播放 out.
 */
@Composable
fun SongMenu(
    song: MusicItem,
    playing: Boolean,
    onPlayNext: (() -> Unit)?,
    extraItems: List<SongMenuItem> = emptyList(),
) {
    var open by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf(false) }
    var pickingArtist by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val showMessage = rememberShowMessage()
    val added = stringResource(R.string.music_play_next_added)
    val moreLabel = stringResource(R.string.music_song_more)
    val library = LocalMusicLibrary.current
    val downloads = LocalSongDownloads.current
    val lookup = LocalMusicLookup.current
    val artists = remember(song.key) { splitArtists(song.artist) }
    val canArtist = lookup != null && artists.isNotEmpty()
    val canAlbum = lookup != null && song.album.isNotBlank()
    val task = downloads?.tasks?.collectAsStateWithLifecycle()?.value?.songDownload(song)
    Box {
        Box(
            modifier = Modifier
                .size(44.dp)
                .quietClickable(role = Role.Button, onClickLabel = moreLabel) { open = true },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                XmIcons.Outlined.MoreHoriz,
                contentDescription = moreLabel,
                modifier = Modifier.size(19.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        XmMenu(open, { open = false }) {
            val count = (if (onPlayNext != null) 1 else 0) + (if (library != null) 1 else 0) +
                (if (downloads != null) 1 else 0) + (if (canArtist) 1 else 0) + (if (canAlbum) 1 else 0) + extraItems.size
            var index = 0
            if (onPlayNext != null) {
                XmMenuItem(
                    stringResource(R.string.music_play_next),
                    {
                        open = false
                        onPlayNext()
                        showMessage(added)
                    },
                    index++,
                    count,
                    icon = XmIcons.Outlined.QueueMusic,
                    enabled = !playing,
                )
            }
            if (library != null) {
                XmMenuItem(
                    stringResource(R.string.music_add_to_sheet),
                    { open = false; adding = true },
                    index++,
                    count,
                    icon = XmIcons.Outlined.PlaylistAdd,
                )
            }
            if (downloads != null) {
                val state = task?.state
                val label = when (state) {
                    null -> stringResource(R.string.player_download)
                    DownloadState.Queued -> stringResource(R.string.downloads_waiting)
                    DownloadState.Running -> downloadProgress(task) ?: stringResource(R.string.downloads_running)
                    DownloadState.Paused -> stringResource(R.string.downloads_paused)
                    DownloadState.Completed -> stringResource(R.string.downloads_done)
                    DownloadState.Failed -> stringResource(R.string.downloads_retry)
                }
                val icon = when (state) {
                    null -> XmIcons.Outlined.Download
                    DownloadState.Queued, DownloadState.Running, DownloadState.Paused -> XmIcons.Outlined.Downloading
                    DownloadState.Completed -> XmIcons.Outlined.DownloadDone
                    DownloadState.Failed -> XmIcons.Outlined.Refresh
                }
                XmMenuItem(
                    label,
                    {
                        open = false
                        when (state) {
                            null -> downloading = true
                            DownloadState.Failed -> scope.launch { downloads.download(song, null) }
                            else -> Unit
                        }
                    },
                    index++,
                    count,
                    icon = icon,
                    enabled = state == null || state == DownloadState.Failed,
                )
            }
            if (canArtist) {
                XmMenuItem(
                    stringResource(R.string.music_view_artist),
                    {
                        open = false
                        if (artists.size > 1) pickingArtist = true
                        else lookup?.invoke(MusicDetailKind.Artist, song, artists.first())
                    },
                    index++,
                    count,
                    icon = XmIcons.Outlined.Person,
                )
            }
            if (canAlbum) {
                XmMenuItem(
                    stringResource(R.string.music_view_album),
                    {
                        open = false
                        lookup?.invoke(MusicDetailKind.Album, song, song.album)
                    },
                    index++,
                    count,
                    icon = XmIcons.Outlined.Album,
                )
            }
            extraItems.forEach { item ->
                XmMenuItem(item.text, { open = false; item.onClick() }, index++, count, icon = item.icon)
            }
        }
    }
    if (adding) AddToSheetSheet(listOf(song), onDismiss = { adding = false })
    if (downloading) SongDownloadSheet(song, onDismiss = { downloading = false })
    if (pickingArtist && lookup != null) {
        MusicArtistPickerSheet(artists, onDismiss = { pickingArtist = false }) { name ->
            pickingArtist = false
            lookup(MusicDetailKind.Artist, song, name)
        }
    }
}

/** Shared picker when a song has several artists: opens immediately with zero network wait. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun MusicArtistPickerSheet(artists: List<String>, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    FloatingSheet(
        onDismiss = onDismiss,
        verticalSpacing = 12.dp,
    ) { dismiss ->
        FloatingSheetHeader(title = stringResource(R.string.music_pick_artist), onDismiss = dismiss)
        Column(verticalArrangement = Arrangement.spacedBy(2.5.dp)) {
            artists.forEachIndexed { index, name ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(splicedItemShape(index, artists.size))
                        .background(sheetRaisedSurfaceColor())
                        .quietClickable(role = Role.Button) {
                            dismiss()
                            onPick(name)
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    MusicCover(null, Modifier.size(38.dp), CircleShape)
                    Text(
                        text = name,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp),
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(XmIcons.Outlined.ChevronRight, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** 下载中 42% while a song's size is known, as the menu says what the download is doing. */
@Composable
private fun downloadProgress(task: DownloadTask): String? {
    val total = task.totalBytes?.takeIf { it > 0 } ?: return null
    return stringResource(R.string.downloads_downloading_percent, (task.bytes * 100 / total).toInt().coerceIn(0, 100))
}

/** An album in a list: cover, title, and the date and song count when the plugin gives them. */
@Composable
fun MusicAlbumRow(album: MusicAlbum, modifier: Modifier = Modifier, onClick: () -> Unit = {}) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier
            .fillMaxWidth()
            .quietClickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 64.dp)
            .padding(horizontal = XmLayout.PagePadding, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        MusicCover(album.artwork, Modifier.size(52.dp), RoundedCornerShape(10.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                album.title,
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, lineHeight = 20.sp),
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val count = album.worksNum?.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.music_song_count, it, it) }
            val meta = listOfNotNull(album.date.takeIf { it.isNotBlank() }, count).joinToString(" · ")
            if (meta.isNotEmpty()) {
                Text(
                    meta,
                    style = MaterialTheme.typography.bodySmall.tabular().copy(fontSize = 12.5.sp, lineHeight = 17.sp),
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(XmIcons.Outlined.ChevronRight, contentDescription = null, Modifier.size(18.dp), tint = scheme.onSurfaceVariant.copy(alpha = 0.65f))
    }
}

/** An artist in a list: round avatar, name, and fans or works when the plugin gives them. */
@Composable
fun MusicArtistRow(artist: MusicArtist, modifier: Modifier = Modifier, onClick: () -> Unit = {}) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier
            .fillMaxWidth()
            .quietClickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 60.dp)
            .padding(horizontal = XmLayout.PagePadding, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        MusicCover(artist.avatar, Modifier.size(46.dp), CircleShape)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                artist.name,
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, lineHeight = 20.sp),
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = listOfNotNull(
                artist.fans?.takeIf { it > 0 }?.let { stringResource(R.string.music_fans, formatCount(it)) },
                artist.worksNum?.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.music_song_count, it, it) },
            ).joinToString(" · ")
            if (meta.isNotEmpty()) {
                Text(
                    meta,
                    style = MaterialTheme.typography.bodySmall.tabular().copy(fontSize = 12.5.sp, lineHeight = 17.sp),
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(XmIcons.Outlined.ChevronRight, contentDescription = null, Modifier.size(18.dp), tint = scheme.onSurfaceVariant.copy(alpha = 0.65f))
    }
}

/** A sheet in a list: cover, title, and who made it with its song count. */
@Composable
fun MusicSheetRow(sheet: MusicSheet, modifier: Modifier = Modifier, onClick: () -> Unit = {}) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier
            .fillMaxWidth()
            .quietClickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 64.dp)
            .padding(horizontal = XmLayout.PagePadding, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        MusicCover(sheet.coverUrl, Modifier.size(52.dp), RoundedCornerShape(10.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                sheet.title,
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, lineHeight = 20.sp),
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = listOfNotNull(
                sheet.artist.takeIf { it.isNotBlank() },
                sheet.worksNum?.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.music_song_count, it, it) },
            ).joinToString(" · ")
            if (meta.isNotEmpty()) {
                Text(
                    meta,
                    style = MaterialTheme.typography.bodySmall.tabular().copy(fontSize = 12.5.sp, lineHeight = 17.sp),
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(XmIcons.Outlined.ChevronRight, contentDescription = null, Modifier.size(18.dp), tint = scheme.onSurfaceVariant.copy(alpha = 0.65f))
    }
}

/** A ranking chart row inside [RankingPane]'s grouped cards: 56dp rounded artwork, title, and compact summary. */
@Composable
fun TopListRow(
    sheet: MusicSheet,
    modifier: Modifier = Modifier,
    horizontalPadding: androidx.compose.ui.unit.Dp = XmLayout.PagePadding,
    onClick: () -> Unit = {},
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier
            .fillMaxWidth()
            .quietClickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 68.dp)
            .padding(horizontal = horizontalPadding, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        MusicCover(sheet.coverUrl, Modifier.size(56.dp), RoundedCornerShape(11.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                sheet.title,
                style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, lineHeight = 20.sp),
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val preview = sheet.description.trim().lineSequence().map(String::trim).filter(String::isNotEmpty).joinToString(" · ")
            if (preview.isNotEmpty()) {
                Text(
                    preview,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp, lineHeight = 17.sp),
                    color = scheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(
            XmIcons.Outlined.ChevronRight,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = scheme.onSurfaceVariant.copy(alpha = 0.65f),
        )
    }
}
