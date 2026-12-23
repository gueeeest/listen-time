package io.github.marckuku.listentime.ui.screens

import io.github.marckuku.listentime.ui.components.softScrollEdges
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.marckuku.listentime.R
import io.github.marckuku.listentime.core.designsystem.LocalWindowSpec
import io.github.marckuku.listentime.core.designsystem.XmLayout
import io.github.marckuku.listentime.core.designsystem.XmSideSheet
import io.github.marckuku.listentime.core.media.PlaybackQueueState
import io.github.marckuku.listentime.ui.components.FloatingSheet
import io.github.marckuku.listentime.ui.components.LoadMoreEffect
import io.github.marckuku.listentime.ui.components.PlayingBars
import io.github.marckuku.listentime.ui.components.PlayingMarkSize
import io.github.marckuku.listentime.ui.components.SheetHeader
import io.github.marckuku.listentime.ui.components.formatDuration
import io.github.marckuku.listentime.ui.components.sheetRaisedSurfaceColor
import io.github.marckuku.listentime.ui.icons.XmIcons
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun QueuePanel(
    onDismiss: () -> Unit,
    list: LazyListState,
    header: @Composable () -> Unit,
    content: LazyListScope.() -> Unit,
) {
    if (LocalWindowSpec.current.useSideSheet) {
        XmSideSheet(onDismissRequest = onDismiss) {
            Column(
                modifier = Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                header()
                Surface(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = sheetRaisedSurfaceColor(),
                ) {
                    LazyColumn(
                        Modifier.fillMaxSize().softScrollEdges(list, overArtwork = true),
                        state = list,
                        contentPadding = PaddingValues(vertical = 4.dp),
                        content = content,
                    )
                }
            }
        }
    } else {
        FloatingSheet(onDismiss, contentPadding = PaddingValues(16.dp), verticalSpacing = 8.dp) {
            header()
            Surface(shape = RoundedCornerShape(18.dp), color = sheetRaisedSurfaceColor()) {
                LazyColumn(
                    Modifier.fillMaxWidth().fillMaxHeight(.6f).softScrollEdges(list, overArtwork = true), state = list,
                    contentPadding = PaddingValues(vertical = 4.dp), content = content,
                )
            }
        }
    }
}

@Composable
internal fun QueueNumber(
    number: String?,
    current: Boolean,
    paused: Boolean = false,
    emphasis: Color = MaterialTheme.colorScheme.primary,
) {
    Box(Modifier.width(32.dp), contentAlignment = Alignment.Center) {
        when {
            current && paused -> Icon(XmIcons.Filled.Pause, stringResource(R.string.book_tts_paused),
                Modifier.size(PlayingMarkSize), tint = emphasis)
            current -> PlayingBars(Modifier.size(PlayingMarkSize), emphasis)
            number != null -> Text(number, style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

@Composable
internal fun Modifier.queueDivider(show: Boolean): Modifier {
    if (!show) return this
    val color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .45f)
    return drawBehind {
        val y = size.height - .5f
        drawLine(color, Offset(64.dp.toPx(), y), Offset(size.width - 16.dp.toPx(), y))
    }
}

/**
 * The album's episodes around the one playing. Scrolling toward either end loads the album page beyond it, so the list
 * runs from the first episode to the last; a page added above keeps the rows in view where they were.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerQueueSheet(
    queue: PlaybackQueueState,
    onSelect: (String) -> Unit,
    onCheckNew: () -> Unit,
    onLoadMore: (forward: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val current = queue.items.indexOfFirst { it.id == queue.currentTrackId }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = current.coerceAtLeast(0))
    val scope = rememberCoroutineScope()
    val latest by rememberUpdatedState(queue)
    val pagingError = queue.pagingErrorCode
    // Later pages: as the end comes into view. A failed page waits for its retry rather than asking again.
    LoadMoreEffect(
        { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index }, { list.layoutInfo.totalItemsCount },
        queue.items.size, queue.reachedEnd, pagingError,
    ) {
        if (!latest.reachedEnd && latest.pagingErrorCode == null) onLoadMore(true)
    }
    // Earlier pages: as the top comes into view.
    val nearTop by remember { derivedStateOf { list.firstVisibleItemIndex <= EarlierPageThreshold } }
    LaunchedEffect(nearTop, queue.hasEarlier, queue.items.size, pagingError) {
        if (nearTop && queue.hasEarlier && pagingError == null) onLoadMore(false)
    }
    QueuePanel(onDismiss, list, header = {
        SheetHeader(stringResource(R.string.player_queue)) {
            IconButton(onClick = { scope.launch { list.scrollToItem(current) } }, enabled = current >= 0) {
                Icon(XmIcons.Outlined.MyLocation, stringResource(R.string.player_queue_locate))
            }
        }
        if (queue.isLoading || queue.pagingForward == false) LinearProgressIndicator(Modifier.fillMaxWidth())
        queue.errorCode?.let { code -> QueueError(code, onRetry = null) }
        if (pagingError != null && !queue.pagingErrorForward) QueueError(pagingError) { onLoadMore(false) }
    }) {
        itemsIndexed(queue.items, key = { _, track -> track.id }) { index, track ->
            val isCurrent = track.id == queue.currentTrackId
            val label = stringResource(R.string.player_queue_current)
            ListItem(
                onClick = { onSelect(track.id) },
                modifier = Modifier.fillMaxWidth().queueDivider(index < queue.items.lastIndex)
                    .semantics { if (isCurrent) stateDescription = label },
                leadingContent = { QueueNumber(track.officialPosition?.toString(), isCurrent) },
                trailingContent = if (track.durationSeconds > 0) ({
                    Text(formatDuration(track.durationSeconds), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }) else null,
                colors = ListItemDefaults.colors(
                    containerColor = Color.Transparent,
                ),
            ) {
                Text(track.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isCurrent) MaterialTheme.colorScheme.primary else LocalContentColor.current)
            }
        }
        when {
            queue.pagingForward == true -> item(key = "paging") {
                Box(Modifier.fillMaxWidth().padding(XmLayout.PagePadding), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                }
            }
            pagingError != null && queue.pagingErrorForward -> item(key = "paging-error") {
                QueueError(pagingError) { onLoadMore(true) }
            }
            queue.reachedEnd -> item(key = "check-new") {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = XmLayout.PagePadding),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onCheckNew, enabled = !queue.isLoading) {
                        Icon(XmIcons.Outlined.Refresh, contentDescription = null, Modifier.size(18.dp))
                        Text(stringResource(R.string.player_queue_check), Modifier.padding(start = 8.dp))
                    }
                    queue.addedCount?.let { added ->
                        Text(
                            if (added > 0) stringResource(R.string.player_queue_check_added, added) else stringResource(R.string.player_queue_check_none),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/** A failed read in one line, with a retry icon when there is something to retry. */
@Composable
private fun QueueError(code: String, onRetry: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().padding(start = XmLayout.PagePadding, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(playbackMessage(code)), Modifier.weight(1f).padding(vertical = 4.dp),
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
        )
        if (onRetry != null) IconButton(onClick = onRetry) { Icon(XmIcons.Outlined.Refresh, stringResource(R.string.action_retry)) }
    }
}

/** How close to the top, in rows, the list asks for the page before it. */
private const val EarlierPageThreshold = 3
