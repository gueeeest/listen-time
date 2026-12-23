package io.github.marckuku.listentime.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.marckuku.listentime.R
import io.github.marckuku.listentime.core.designsystem.LocalWindowSpec
import io.github.marckuku.listentime.core.designsystem.XmPreview
import io.github.marckuku.listentime.core.designsystem.XmPreviews
import io.github.marckuku.listentime.core.media.NowPlaying
import io.github.marckuku.listentime.core.media.PlaybackArbiter
import io.github.marckuku.listentime.core.media.PlaybackHolder
import io.github.marckuku.listentime.core.media.PlaybackPhase
import io.github.marckuku.listentime.core.model.PlaybackItem
import io.github.marckuku.listentime.ui.components.Cover
import io.github.marckuku.listentime.ui.components.frostedDock
import io.github.marckuku.listentime.ui.components.quietClickable
import io.github.marckuku.listentime.ui.components.rememberAnimationsEnabled
import io.github.marckuku.listentime.ui.icons.XmIcons
import io.github.marckuku.listentime.ui.screens.BookCover
import io.github.marckuku.listentime.ui.screens.playbackMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MiniPlayer(
    arbiter: PlaybackArbiter? = null,
    onOpen: () -> Unit = {},
    modifier: Modifier = Modifier,
    onQueue: () -> Unit = {},
) {
    val now = arbiter?.nowPlaying?.collectAsStateWithLifecycle()?.value ?: NowPlaying()
    val active = now.active
    val phase = now.phase
    val wantsToPlay = now.wantsToPlay
    val loadingQueue = now.isLoadingQueue
    val progress = now.progress
    val toggle: () -> Unit = { arbiter?.toggle() }
    // Swiping left plays the next episode or song, swiping right the previous one, as QQ音乐 and 喜马拉雅 do. Going
    // back moves to the previous one even when the current one has only just begun, since the bar has already shown
    // what it holds.
    val swipe: (Boolean) -> Unit = { forward ->
        if (forward) arbiter?.next() else arbiter?.previousItem()
    }

    // What the bar shows: everything drawn for one item, frozen so an item that is sliding out keeps showing itself
    // while the next one comes in.
    val item = MiniItem(
        key = now.item?.key,
        title = now.item?.title,
        subtitle = now.item?.subtitle.orEmpty(),
        coverUrl = now.item?.coverUrl,
        active = active,
        error = now.errorCode?.let { stringResource(playbackMessage(it)) },
    )
    val animated = rememberAnimationsEnabled()
    val motion = MaterialTheme.motionScheme
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val latestSwipe by rememberUpdatedState(swipe)
    val latestItem by rememberUpdatedState(item)
    val latestSpec by rememberUpdatedState<() -> FiniteAnimationSpec<Float>> {
        if (animated) motion.defaultEffectsSpec() else snap()
    }
    val latestOpen by rememberUpdatedState(onOpen)
    val openLabel = stringResource(R.string.player_open)
    // A change of item is what a swipe and an advance have in common, so both slide the same way: the one leaving
    // heads off to the side the change was going, the one arriving comes in from the opposite one.
    val itemKey = item.key
    val latestKey by rememberUpdatedState(itemKey)
    val bar = remember { Carousel() }
    // The neighbour the finger is pulling in, drawn beside what is showing so the bar turns like a carousel rather
    // than sliding a card off into empty space. Which side it is on is read through a derived state: a drag moves the
    // finger many times a second, and only a change of side has anything new to draw.
    val side by remember { derivedStateOf { if (bar.drag < 0f) 1 else if (bar.drag > 0f) -1 else 0 } }
    val peek: MiniItem? = when (side) {
        1 -> now.next?.asMini()
        -1 -> now.previous?.asMini()
        else -> null
    }

    LaunchedEffect(itemKey) {
        // A change the listener made has already been slid in by the gesture that asked for it.
        if (bar.shownKey == itemKey) return@LaunchedEffect
        val previous = bar.shown
        bar.shownKey = itemKey
        bar.shown = item
        // A swipe of the listener's own is already sliding the newcomer in; the bar only notes what it shows now.
        if (bar.own) return@LaunchedEffect
        if (previous == null || !animated || bar.width <= 0) {
            bar.outgoing = null
            bar.exit.snapTo(0f)
            bar.enter.snapTo(0f)
            return@LaunchedEffect
        }
        val width = bar.width.toFloat()
        // An advance comes from the side the next key would take it, which is the way a swipe left goes.
        bar.direction = -1
        bar.outgoing = previous
        bar.exit.snapTo(0f)
        bar.enter.snapTo(width)
        coroutineScope {
            launch { bar.exit.animateTo(-width, latestSpec()) }
            launch { bar.enter.animateTo(0f, latestSpec()) }
        }
        bar.outgoing = null
        bar.exit.snapTo(0f)
        bar.enter.snapTo(0f)
    }

    val windowSpec = LocalWindowSpec.current
    val widthConstraint = if (windowSpec.miniPlayerMaxWidth != Dp.Unspecified) {
        Modifier.widthIn(max = windowSpec.miniPlayerMaxWidth)
    } else {
        Modifier
    }
    Row(
        modifier = modifier
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .padding(horizontal = DockMargin, vertical = DockGap)
            .then(widthConstraint)
            .fillMaxWidth()
            .heightIn(min = DockHeight)
            .frostedDock(24.dp)
            .pointerInput(active, density) {
                // Dragging the bar up opens the player, as the design asks of the floating bar.
                if (!active) return@pointerInput
                val open = with(density) { OpenThreshold.toPx() }
                var dragged = 0f
                detectVerticalDragGestures(
                    onDragStart = { dragged = 0f },
                    onDragCancel = { dragged = 0f },
                    onDragEnd = { if (dragged < -open) latestOpen() },
                ) { change, amount ->
                    dragged += amount
                    if (dragged < 0f) change.consume()
                }
            }
            .pointerInput(active, density) {
                if (!active) return@pointerInput
                val threshold = with(density) { SwipeThreshold.toPx() }
                detectHorizontalDragGestures(
                    onDragStart = {
                        // A settle still under way hands the bar over, so it never jumps under the finger.
                        bar.generation++
                        // Runs before the next frame, so the finger's travel moves from the drag to the curve
                        // without the words jumping back to the middle for one frame.
                        scope.launch(start = CoroutineStart.UNDISPATCHED) {
                            runCatching { bar.enter.stop() }
                            bar.drag = bar.enter.value
                            runCatching { bar.enter.snapTo(0f) }
                        }
                    },
                    onDragCancel = { settle(bar, scope, latestSpec) },
                    onDragEnd = {
                        val travelled = bar.drag
                        val forward = when {
                            travelled < -threshold -> true
                            travelled > threshold -> false
                            else -> null
                        }
                        val width = bar.width.toFloat()
                        if (forward == null || width <= 0f) {
                            settle(bar, scope, latestSpec)
                            return@detectHorizontalDragGestures
                        }
                        bar.drag = 0f
                        scope.launch(start = CoroutineStart.UNDISPATCHED) {
                            val mine = ++bar.generation
                            // What is on screen stays on screen, carried by the finger, while the bar asks for
                            // the item the swipe was for.
                            bar.direction = if (forward) -1 else 1
                            bar.outgoing = latestItem
                            bar.exit.snapTo(travelled)
                            // Where the neighbour was under the finger, so nothing jumps when it lets go.
                            bar.enter.snapTo(-bar.direction * width + travelled)
                            bar.own = true
                            val before = latestKey
                            try {
                                latestSwipe(forward)
                                // The next episode may take a moment to arrive, and may not arrive at all: the
                                // item that is leaving waits under the finger instead of leaving an empty bar.
                                withTimeoutOrNull(SwipeSwapTimeoutMs) {
                                    while (latestKey == before) delay(FrameMs)
                                }
                                if (mine != bar.generation) return@launch
                                if (latestKey == before) {
                                    // Nothing came of it, so the same item comes back where it was.
                                    bar.exit.animateTo(0f, latestSpec())
                                } else {
                                    // Noted here too, so the effect above does not slide the same change again.
                                    bar.shownKey = latestKey
                                    bar.shown = latestItem
                                    coroutineScope {
                                        launch { bar.exit.animateTo(bar.direction * width, latestSpec()) }
                                        launch { bar.enter.animateTo(0f, latestSpec()) }
                                    }
                                }
                            } finally {
                                bar.own = false
                                if (mine == bar.generation) {
                                    bar.outgoing = null
                                    bar.exit.snapTo(0f)
                                    bar.enter.snapTo(0f)
                                }
                            }
                        }
                    },
                ) { change, amount ->
                    change.consume()
                    bar.drag += amount
                }
            }
            .quietClickable(enabled = active, onClickLabel = openLabel, role = Role.Button, onClick = onOpen)
            .padding(start = 8.dp, top = 5.dp, bottom = 5.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Only the picture and the words move; the keys stay where they are, so a swipe never takes them from
        // under a finger. The item that is leaving is drawn on top of the newcomer until it is out of sight.
        // Clipped like a carousel's window: what is leaving disappears at the edge instead of crossing the keys.
        Box(Modifier.weight(1f).padding(end = 4.dp).clipToBounds().onSizeChanged { bar.width = it.width }) {
            bar.outgoing?.let { leaving ->
                MiniContent(leaving, Modifier.graphicsLayer { translationX = bar.exit.value })
            }
            // Behind the finger, on the side the change is coming from; the bar is already showing it once the
            // change runs, so it is only drawn while the finger is the one moving things.
            if (bar.outgoing == null) peek?.let { neighbour ->
                MiniContent(
                    neighbour,
                    Modifier.graphicsLayer { translationX = bar.drag + side * bar.width.toFloat() },
                )
            }
            MiniContent(
                item,
                Modifier.graphicsLayer { translationX = bar.enter.value + bar.drag },
            )
        }
        // On tablets, expose direct previous/next skip keys alongside play and queue for effortless large-screen reach.
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (windowSpec.useSideNav && active) {
                val prevDesc = stringResource(
                    if (now.holder == PlaybackHolder.Episode) R.string.player_previous_episode else R.string.music_previous,
                )
                IconButton(onClick = { arbiter?.previousItem() }) {
                    Icon(XmIcons.Filled.SkipPrevious, contentDescription = prevDesc, modifier = Modifier.size(22.dp))
                }
            }
            PlayProgressButton(
                active = active,
                retry = phase == PlaybackPhase.Failed,
                playing = wantsToPlay,
                progress = progress.takeIf { now.durationMs > 0 },
                onClick = toggle,
            )
            if (windowSpec.useSideNav && active) {
                val nextDesc = stringResource(
                    if (now.holder == PlaybackHolder.Episode) R.string.player_next_episode else R.string.music_next,
                )
                IconButton(onClick = { arbiter?.next() }) {
                    Icon(XmIcons.Filled.SkipNext, contentDescription = nextDesc, modifier = Modifier.size(22.dp))
                }
            }
            // The queue opens from here for both kinds, as in QQ音乐 and 喜马拉雅. While the album's queue is still
            // being read there is nothing to open yet, so the same place shows that it is on its way.
            if (loadingQueue) {
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                }
            } else if (active) IconButton(onClick = onQueue) {
                if (now.holder == PlaybackHolder.Narration) Icon(XmIcons.Outlined.Toc, stringResource(R.string.book_reader_toc))
                else Icon(XmIcons.Outlined.QueueMusic, stringResource(R.string.player_queue))
            }
        }
    }
}

/** A swipe that comes to nothing returns the bar to rest where it started. */
private fun settle(bar: Carousel, scope: CoroutineScope, spec: () -> FiniteAnimationSpec<Float>) {
    val travelled = bar.drag
    bar.drag = 0f
    scope.launch(start = CoroutineStart.UNDISPATCHED) {
        val mine = ++bar.generation
        bar.enter.snapTo(travelled)
        bar.enter.animateTo(0f, spec())
        if (mine == bar.generation) runCatching { bar.enter.snapTo(0f) }
    }
}

/** Everything the bar draws for one item, frozen when it is time for it to leave the bar. */
private fun PlaybackItem.asMini(): MiniItem = MiniItem(
    key = key,
    title = title,
    subtitle = subtitle.orEmpty(),
    coverUrl = coverUrl,
    active = true,
    error = null,
)

/** Everything the bar draws for one item, frozen when it is time for it to leave the bar. */
private data class MiniItem(
    val key: String?,
    val title: String?,
    val subtitle: String,
    val coverUrl: String?,
    val active: Boolean,
    val error: String?,
)

/**
 * The picture and the words of one item. [exit] carries the item that is leaving the bar, [enter] the one arriving and
 * [drag] a finger on the way; [width] is how far a whole change travels, [generation] tells a settle whether it is still
 * the newest one, [own] whether the change came from the listener rather than from one item ending and the next
 * starting, and [shownKey] which item the bar was last laid out with.
 */
private class Carousel {
    var width by mutableIntStateOf(0)
    var drag by mutableFloatStateOf(0f)
    val enter = Animatable(0f)
    val exit = Animatable(0f)
    var direction by mutableIntStateOf(-1)
    var generation by mutableIntStateOf(0)
    var own by mutableStateOf(false)
    var shownKey by mutableStateOf<String?>(null)
    var shown by mutableStateOf<MiniItem?>(null)
    var outgoing by mutableStateOf<MiniItem?>(null)
}

@Composable
private fun MiniContent(item: MiniItem, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val shape = RoundedCornerShape(CoverCorner)
        val coverSize = Modifier.size(CoverSize)
        // No crossfade: a picture that fades up from the placeholder blinks during redraws, and the slide already
        // says that what is showing has changed.
        val cover = item.coverUrl
        if (item.key?.startsWith("tts:") == true) {
            BookCover(item.subtitle, cover, coverSize, cornerRadius = CoverCorner, elevation = 0.dp)
        } else if (cover != null) Cover(cover, coverSize, shape, crossfade = false)
        else Surface(modifier = coverSize, shape = shape, color = MaterialTheme.colorScheme.primaryContainer) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = XmIcons.Filled.MusicNote,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = item.title ?: stringResource(R.string.mini_player_idle),
                style = MaterialTheme.typography.bodyLarge,
                color = if (!item.active) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val supporting = item.error ?: item.subtitle
            if (supporting.isNotEmpty()) {
                Text(
                    supporting, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (item.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PlayProgressButton(
    active: Boolean,
    retry: Boolean,
    playing: Boolean,
    progress: Float?,
    onClick: () -> Unit,
) {
    val trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = if (active) 0.14f else 0.08f)
    val progressColor = MaterialTheme.colorScheme.primary
    IconButton(onClick = onClick, enabled = active) {
        Box(
            modifier = Modifier
                .size(PlayRingSize)
                .circularProgressRing(
                    progress = progress,
                    color = progressColor,
                    trackColor = trackColor,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (retry) XmIcons.Outlined.Refresh else if (playing) XmIcons.Filled.Pause else XmIcons.Filled.PlayArrow,
                contentDescription = stringResource(if (retry) R.string.action_retry else if (playing) R.string.action_pause else R.string.action_play),
                modifier = Modifier.size(if (retry) RetryIconSize else PlayIconSize),
            )
        }
    }
}

private val CoverCorner = 13.dp
private val CoverSize = 42.dp

/** How far a finger has to travel to change what is playing. */
private val SwipeThreshold = 64.dp

/** How far the bar has to be dragged up to open the player. */
private val OpenThreshold = 24.dp

private val PlayRingSize = 30.dp
private val PlayRingStroke = 2.2.dp
private val PlayIconSize = 20.dp
private val RetryIconSize = 18.dp

/** How long the bar waits for the item a swipe asked for before it slides back with what is still playing. */
private const val SwipeSwapTimeoutMs = 600L

/** How often that wait looks again; one frame at a time is what the change arrives in. */
private const val FrameMs = 16L

/**
 * Keep the button size stable even when the duration is unknown.
 */
private fun Modifier.circularProgressRing(progress: Float?, color: Color, trackColor: Color): Modifier = drawBehind {
    if (progress == null) return@drawBehind
    val stroke = PlayRingStroke.toPx()
    val inset = stroke / 2f
    val diameter = size.minDimension - stroke
    if (diameter <= 0f) return@drawBehind
    val topLeft = Offset(inset, inset)
    val arcSize = Size(diameter, diameter)
    drawArc(
        color = trackColor,
        startAngle = 0f,
        sweepAngle = 360f,
        useCenter = false,
        topLeft = topLeft,
        size = arcSize,
        style = Stroke(width = stroke),
    )
    val sweep = progress.coerceIn(0f, 1f) * 360f
    if (sweep > 0f) {
        drawArc(
            color = color,
            startAngle = -90f,
            sweepAngle = sweep,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
    }
}

@XmPreviews
@Composable
private fun MiniPlayerPreview() = XmPreview { MiniPlayer() }
