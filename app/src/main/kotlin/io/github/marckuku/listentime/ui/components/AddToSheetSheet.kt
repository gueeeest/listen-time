@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.marckuku.listentime.ui.components

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.marckuku.listentime.R
import io.github.marckuku.listentime.core.designsystem.XmAlertDialog
import io.github.marckuku.listentime.core.media.MusicLibrary
import io.github.marckuku.listentime.core.model.MusicItem
import io.github.marckuku.listentime.ui.icons.XmIcons

/** The music library behind every song menu; null where there is none, as in previews. */
val LocalMusicLibrary = staticCompositionLocalOf<MusicLibrary?> { null }

/**
 * 加入歌单, as MusicFree's panel: 新建歌单 first, then 我喜欢 and the user's sheets with cover and count. Tapping one adds
 * [songs] to it; with [move] they leave [from] for it instead. [from] itself is not offered. [onDone] runs after a sheet
 * was chosen.
 */
@Composable
fun AddToSheetSheet(
    songs: List<MusicItem>,
    onDismiss: () -> Unit,
    from: String? = null,
    move: Boolean = false,
    onDone: () -> Unit = {},
) {
    val library = LocalMusicLibrary.current ?: return
    val liked by library.liked.collectAsStateWithLifecycle()
    val sheets by library.sheets.collectAsStateWithLifecycle()
    val showMessage = rememberShowMessage()
    val resources = LocalResources.current
    var creating by rememberSaveable { mutableStateOf(false) }
    var submitted by remember { mutableStateOf(false) }
    fun put(id: String, name: String) {
        if (submitted) return
        submitted = true
        val message = if (move && from != null) {
            library.moveSongs(songs, from, id)
            resources.getString(R.string.music_sheet_moved, name)
        } else if (library.addSongs(id, songs) > 0) {
            resources.getString(R.string.music_sheet_added, name)
        } else {
            resources.getString(R.string.music_sheet_present)
        }
        showMessage(message)
        onDismiss()
        onDone()
    }
    // As in MusicFree, cancelling the name brings the list back.
    if (creating) {
        SheetNameDialog(
            stringResource(R.string.library_sheet_new), stringResource(R.string.library_sheet_create),
            onDismiss = { creating = false },
        ) { name ->
            if (submitted) return@SheetNameDialog
            creating = false
            put(library.createSheet(name), name)
        }
        return
    }
    val likesName = stringResource(R.string.music_favorites)
    val availableSheets = sheets.filter { it.id != from }
    FloatingSheet(onDismiss = onDismiss, verticalSpacing = 12.dp) { dismiss ->
        FloatingSheetHeader(
            title = stringResource(if (move) R.string.music_move_to else R.string.music_add_to_sheet),
            onDismiss = dismiss,
        )
        Surface(shape = RoundedCornerShape(18.dp), color = sheetRaisedSurfaceColor()) {
            val edgeState = rememberLazyListState()
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 460.dp).softPanelEdges(edgeState), state = edgeState) {
                item(key = "new") {
                    TargetRow(null, XmIcons.Outlined.Add, stringResource(R.string.library_sheet_new), null, toneAccent = true) {
                        creating = true
                    }
                }
                if (from != MusicLibrary.LikesId) {
                    item(key = MusicLibrary.LikesId) {
                        MediaHairlineDivider(startIndent = 72.dp, endIndent = 14.dp)
                        TargetRow(liked.firstOrNull()?.artwork, XmIcons.Outlined.FavoriteBorder, likesName, liked.size) {
                            put(MusicLibrary.LikesId, likesName)
                        }
                    }
                }
                itemsIndexed(availableSheets, key = { _, it -> it.id }) { _, sheet ->
                    MediaHairlineDivider(startIndent = 72.dp, endIndent = 14.dp)
                    TargetRow(sheet.coverUrl, null, sheet.name, sheet.songs.size) { put(sheet.id, sheet.name) }
                }
            }
        }
    }
}

@Composable
private fun TargetRow(
    cover: String?,
    icon: ImageVector?,
    name: String,
    count: Int?,
    toneAccent: Boolean = false,
    onClick: () -> Unit,
) {
    val palette = rememberSettingsSplicedPalette()
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .quietClickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 60.dp)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (cover == null && icon != null) {
            Box(
                Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (toneAccent) palette.musicBg else palette.softSurface),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    icon,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = if (toneAccent) palette.musicFg else scheme.onSurfaceVariant,
                )
            }
        } else {
            MusicCover(cover, Modifier.size(46.dp), RoundedCornerShape(10.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                name,
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, lineHeight = 20.sp),
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (count != null) {
                Text(
                    pluralStringResource(R.plurals.music_song_count, count, count),
                    style = MaterialTheme.typography.bodySmall.tabular().copy(fontSize = 12.5.sp),
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

/** A sheet's name: one rounded field, for 新建歌单 and 重命名. The button stays off until the name is set and changed. */
@Composable
internal fun SheetNameDialog(
    title: String,
    confirm: String,
    onDismiss: () -> Unit,
    initial: String = "",
    onConfirm: (String) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(initial) }
    var confirmed by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val value = name.trim()
    val valid = value.isNotEmpty() && value != initial.trim() && !confirmed
    fun submitOnce() {
        if (!valid) return
        confirmed = true
        onConfirm(value)
    }
    XmAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            XmTextField(
                value = name,
                onValueChange = { name = it },
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                label = stringResource(R.string.library_sheet_name),
                imeAction = ImeAction.Done,
                onImeAction = ::submitOnce,
            )
        },
        confirmButton = {
            Button(onClick = ::submitOnce, enabled = valid) { Text(confirm) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
