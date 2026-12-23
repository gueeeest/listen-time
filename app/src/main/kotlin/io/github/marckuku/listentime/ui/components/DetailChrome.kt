@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.marckuku.listentime.ui.components

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.marckuku.listentime.ui.icons.XmIcons
import io.github.marckuku.listentime.R
import io.github.marckuku.listentime.core.designsystem.LocalWindowSpec
import io.github.marckuku.listentime.core.designsystem.XmLayout
import kotlinx.coroutines.launch

internal val DetailTopBarHeight = 56.dp
private val RevealStart = 24.dp
private val RevealSpan = 72.dp
private val BackdropBlur = 40.dp
private const val ShowHeaderThreshold = 0.5f

/**
 * Edge-to-edge details with tabs under a shared collapsible header. List position is independent of the header.
 * [actions] end the top bar, so they stay in reach after the header has scrolled away.
 */
@Composable
internal fun DetailPage(
    onBack: () -> Unit,
    title: String = "",
    header: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    /** Replaces the back button, as ✕ does while selecting. */
    navigation: (@Composable () -> Unit)? = null,
    /** Keeps [title] shown while the header is still in view, as 已选 3 is while selecting. */
    pinTitle: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val density = LocalDensity.current
    val top = WindowInsets.statusBars.getTop(density).toFloat()
    val bar = with(density) { DetailTopBarHeight.toPx() }
    val revealStart = with(density) { RevealStart.toPx() }
    val revealSpan = with(density) { RevealSpan.toPx() }
    val chrome = remember(top, bar, header != null) { CollapsingChrome(top + bar, expandOnlyAtTop = true) }
    val progress = { ((-chrome.offset - revealStart) / revealSpan).coerceIn(0f, 1f) }
    val scope = rememberCoroutineScope()
    val motion = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()

    val windowSpec = LocalWindowSpec.current
    val surfaceColor = MaterialTheme.colorScheme.surface
    val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)

    if (windowSpec.isDualPane && header != null) {
        Box(Modifier.fillMaxSize().background(surfaceColor)) {
            Row(Modifier.fillMaxSize()) {
                Box(
                    Modifier
                        .width(windowSpec.detailHeaderPaneWidth)
                        .fillMaxHeight()
                        .drawBehind {
                            drawLine(
                                color = dividerColor,
                                start = Offset(size.width - 0.5.dp.toPx(), 0f),
                                end = Offset(size.width - 0.5.dp.toPx(), size.height),
                                strokeWidth = 1.dp.toPx(),
                            )
                        }
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = rememberBottomBarClearance(24.dp)),
                ) {
                    header()
                }
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clipToBounds(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    DetailTopBarSpace()
                    content()
                }
            }
            DetailTopBar(
                title = title,
                progress = { if (pinTitle) 1f else 0f },
                onBack = onBack,
                onShowHeader = {},
                actions = actions,
                navigation = navigation,
                pinTitle = pinTitle,
                modifier = Modifier.align(Alignment.TopCenter),
            )
        }
        return
    }

    Box(Modifier.fillMaxSize().background(surfaceColor)) {
        Column(
            Modifier.fillMaxSize().clipToBounds().nestedScroll(chrome.connection),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (header == null) {
                DetailTopBarSpace()
            } else {
                Box(Modifier.collapsing(chrome)) {
                    Box(
                        Modifier.onSizeChanged { chrome.height = it.height.toFloat() }
                            .graphicsLayer {
                                val remaining = size.height + chrome.offset - top - bar
                                alpha = (remaining / 36.dp.toPx()).coerceIn(0f, 1f)
                            },
                    ) { header() }
                }
            }
            content()
        }
        DetailTopBar(
            title = title,
            progress = progress,
            onBack = onBack,
            onShowHeader = { scope.launch { chrome.animateExpand(motion) } },
            actions = actions,
            navigation = navigation,
            pinTitle = pinTitle,
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }
}

/** The artwork extends behind the status bar and fades into the page below the hero. */
@Composable
internal fun DetailHero(
    artwork: String?,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(modifier.fillMaxWidth()) {
        DetailArtworkBackdrop(artwork, Modifier.matchParentSize())
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            DetailTopBarSpace()
            content()
        }
    }
}

@Composable
internal fun DetailArtworkBackdrop(artwork: String?, modifier: Modifier = Modifier) {
    val surface = MaterialTheme.colorScheme.surface
    Box(modifier.clipToBounds()) {
        // Inset the blurred RenderEffect layer from the bottom clip edge and finish fading into solid surface above it
        // so fractional scaling during predictive back cannot expose a 1px sub-pixel seam.
        Cover(artwork, Modifier.matchParentSize().padding(bottom = 4.dp).blur(BackdropBlur), RectangleShape)
        Box(
            Modifier.matchParentSize().background(
                Brush.verticalGradient(
                    0f to surface.copy(alpha = 0.6f),
                    0.5f to surface.copy(alpha = 0.85f),
                    0.92f to surface,
                    1f to surface,
                ),
            ),
        )
    }
}

@Composable
private fun DetailTopBarSpace() {
    Spacer(Modifier.windowInsetsTopHeight(WindowInsets.statusBars))
    Spacer(Modifier.height(DetailTopBarHeight))
}

/** With the header visible the left button goes back; when collapsed it restores the header without scrolling the list. */
@Composable
private fun DetailTopBar(
    title: String,
    progress: () -> Float,
    onBack: () -> Unit,
    onShowHeader: () -> Unit,
    actions: @Composable RowScope.() -> Unit,
    navigation: (@Composable () -> Unit)?,
    pinTitle: Boolean,
    modifier: Modifier,
) {
    val surface = MaterialTheme.colorScheme.surface
    val currentProgress by rememberUpdatedState(progress)
    val showBack by remember { derivedStateOf { currentProgress() < ShowHeaderThreshold } }
    Column(modifier.fillMaxWidth().drawWithCache {
        val shade = Brush.verticalGradient(
            0f to surface, 0.55f to surface.copy(alpha = 0.88f), 1f to surface.copy(alpha = 0f),
        )
        onDrawBehind { drawRect(shade, alpha = progress()) }
    }) {
        Spacer(Modifier.windowInsetsTopHeight(WindowInsets.statusBars))
        Row(Modifier.fillMaxWidth().height(DetailTopBarHeight).padding(start = 11.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (navigation != null) {
                Box { navigation() }
            } else {
                TopGlassIconButton(
                    icon = if (showBack) XmIcons.Outlined.ArrowBack else XmIcons.Filled.KeyboardArrowUp,
                    contentDescription = stringResource(if (showBack) R.string.action_back else R.string.detail_show_header),
                    onClick = if (showBack) onBack else onShowHeader,
                )
            }
            Spacer(Modifier.width(6.dp))
            Box(Modifier.weight(1f).padding(end = 8.dp).graphicsLayer { alpha = if (pinTitle) 1f else progress() }) {
                if (title.isNotBlank()) Text(
                    title, Modifier.frostedDock(24.dp).padding(horizontal = 14.dp, vertical = 7.dp),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            actions()
        }
    }
}

private val TabStripHeight = 42.dp
private val TabStripSpacing = 20.dp
private val TabIndicatorWidth = 20.dp
private val TabIndicatorHeight = 2.5.dp
private val TabLabelSize = 15.sp

/** One tab label with the shared active colour, indicator width and baseline spacing. */
@Composable
private fun TabStripLabel(label: String, active: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val color = animateUiColor(if (active) scheme.primary else scheme.onSurfaceVariant, "tabStripColor")
    val indicatorWidth = animateUiDp(if (active) TabIndicatorWidth else 0.dp, "tabStripIndicator")
    val indicatorColor = animateUiColor(if (active) scheme.primary else scheme.primary.copy(alpha = 0f), "tabStripIndicatorColor")
    Column(
        modifier = Modifier.height(TabStripHeight).quietClickable(role = Role.Tab, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Bottom,
    ) {
        Text(
            text = label,
            color = color,
            style = MaterialTheme.typography.titleSmall.tabular().copy(fontSize = TabLabelSize),
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(7.dp))
        Box(
            Modifier
                .width(indicatorWidth)
                .height(TabIndicatorHeight)
                .clip(CircleShape)
                .background(indicatorColor),
        )
    }
}

/** A tap switches pages immediately; the Material indicator still animates and the pager can still be swiped. */
@Composable
internal fun DetailTabs(pager: PagerState, labels: List<Int>, modifier: Modifier = Modifier) =
    PagerTabs(pager, labels.map { stringResource(it) }, modifier)

/** Left-aligned v4.0 tab strip with smooth pill indicator and zero Material ripple, synced with [pager]. */
@Composable
internal fun PagerTabs(pager: PagerState, labels: List<String>, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val animated = rememberAnimationsEnabled()
    val listState = rememberLazyListState()
    LaunchedEffect(pager.currentPage, labels.size) {
        if (pager.currentPage in labels.indices) listState.animateScrollToItem(pager.currentPage)
    }
    Column(modifier.fillMaxWidth()) {
        LazyRow(
            modifier = Modifier.fillMaxWidth().height(TabStripHeight),
            state = listState,
            contentPadding = PaddingValues(horizontal = XmLayout.PagePadding),
            horizontalArrangement = Arrangement.spacedBy(TabStripSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            itemsIndexed(labels, key = { index, label -> "$index:$label" }) { index, label ->
                TabStripLabel(label, pager.currentPage == index) {
                    scope.launch {
                        if (animated) pager.animateScrollToPage(index) else pager.scrollToPage(index)
                    }
                }
            }
        }
        MediaHairlineDivider(startIndent = 0.dp, endIndent = 0.dp)
    }
}

/**
 * Scrollable channel/result tabs sharing [TabStripLabel]'s metrics with the pager tabs, with auto-scroll to keep the
 * active tab in view.
 */
@Composable
internal fun ScrollingDetailTabs(selected: Int, labels: List<String>, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val listState = rememberLazyListState()
    LaunchedEffect(selected, labels.size) {
        if (selected in labels.indices) listState.animateScrollToItem(selected)
    }
    LazyRow(
        modifier = modifier.fillMaxWidth().height(TabStripHeight),
        state = listState,
        contentPadding = PaddingValues(horizontal = XmLayout.PagePadding),
        horizontalArrangement = Arrangement.spacedBy(TabStripSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        itemsIndexed(labels, key = { index, label -> "$index:$label" }) { index, label ->
            TabStripLabel(label, selected == index) { onSelect(index) }
        }
    }
}
