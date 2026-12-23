package io.github.marckuku.listentime.ui.components

import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.marckuku.listentime.R
import io.github.marckuku.listentime.core.media.PlaybackPhase
import io.github.marckuku.listentime.ui.icons.XmIcons
import kotlin.math.roundToInt

/** Shared horizontal padding and max column width across all three fullscreen players. */
internal val UnifiedPlayerPageWidth = 480.dp
internal val UnifiedPlayerPadding = 24.dp
internal val UnifiedPlayerCoverCorner = 24.dp
internal val UnifiedPlayerCoverElevation = 14.dp
internal const val UnifiedPausedCoverScale = 0.94f

@Immutable
internal data class PlayerGlassStyle(
    val fill: Brush,
    val border: Brush,
    val shadowAmbient: Color,
    val shadowSpot: Color,
    val isDark: Boolean,
)

/**
 * Static Liquid Glass palette for fullscreen player controls (top circles, meta pills, bottom tool island).
 * Pure static gradients and specular hairline borders — zero background sampling or real-time blur.
 */
@Composable
internal fun rememberPlayerGlassStyle(): PlayerGlassStyle {
    val palette = rememberSettingsSplicedPalette()
    val scheme = MaterialTheme.colorScheme
    val isOled = palette.isDark && scheme.background == Color.Black
    return remember(palette.isDark, isOled, scheme.outlineVariant) {
        if (palette.isDark) {
            val base = if (isOled) Color(0xFF171A21) else Color(0xFF212630)
            PlayerGlassStyle(
                fill = Brush.verticalGradient(listOf(base.copy(alpha = 0.90f), base.copy(alpha = 0.78f))),
                border = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.06f))),
                shadowAmbient = Color.Black.copy(alpha = 0.42f),
                shadowSpot = Color.Black.copy(alpha = 0.48f),
                isDark = true,
            )
        } else {
            PlayerGlassStyle(
                fill = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.90f), Color(0xFFF5F7FA).copy(alpha = 0.80f))),
                border = Brush.verticalGradient(listOf(Color.White, scheme.outlineVariant.copy(alpha = 0.44f))),
                shadowAmbient = Color.Black.copy(alpha = 0.09f),
                shadowSpot = Color.Black.copy(alpha = 0.13f),
                isDark = false,
            )
        }
    }
}

/** Circular static Liquid Glass button for player meta actions (like/favorite/read book) with zero ripple. */
@Composable
internal fun PlayerGlassIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    iconSize: Dp = 20.dp,
    discSize: Dp = 38.dp,
) {
    val glass = rememberPlayerGlassStyle()
    val animatedTint = animateUiColor(tint, "glassIconTint")
    val animatedAlpha = animateUiFloat(if (enabled) 1f else 0.38f, "glassIconAlpha")
    Box(
        modifier = modifier
            .size(44.dp)
            .alpha(animatedAlpha)
            .pressable(onClick = onClick, enabled = enabled, role = Role.Button, onClickLabel = contentDescription),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(discSize)
                .shadow(
                    elevation = if (glass.isDark) 6.dp else 4.dp,
                    shape = CircleShape,
                    ambientColor = glass.shadowAmbient,
                    spotColor = glass.shadowSpot,
                )
                .clip(CircleShape)
                .background(glass.fill)
                .border(0.6.dp, glass.border, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = contentDescription, modifier = Modifier.size(iconSize), tint = animatedTint)
        }
    }
}

/** Compact static Liquid Glass pill button (e.g., music quality selector beside song title). */
@Composable
internal fun PlayerGlassPill(
    label: String,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailingIcon: ImageVector? = XmIcons.Filled.ArrowDropDown,
) {
    val glass = rememberPlayerGlassStyle()
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .heightIn(min = 44.dp)
            .pressable(onClick = onClick, role = Role.Button, onClickLabel = contentDescription),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .height(34.dp)
                .shadow(
                    elevation = if (glass.isDark) 6.dp else 4.dp,
                    shape = CircleShape,
                    ambientColor = glass.shadowAmbient,
                    spotColor = glass.shadowSpot,
                )
                .clip(CircleShape)
                .background(glass.fill)
                .border(0.6.dp, glass.border, CircleShape)
                .padding(start = 11.dp, end = if (trailingIcon != null) 6.dp else 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (trailingIcon != null) {
                Icon(
                    imageVector = trailingIcon,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = scheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Keep the gaps clear and frost only the floating controls. No backdrop capture or blur pass. */
@Composable
internal fun Modifier.frostedDock(radius: Dp): Modifier {
    val base = rememberPlayerGlassStyle()
    val glass = remember(base) {
        val dark = base.isDark
        val top = if (dark) Color(0xEF343942) else Color(0xE8F3F6FA)
        val bottom = if (dark) Color(0xE51B1F27) else Color(0xDAE1E7EF)
        base.copy(
            fill = Brush.verticalGradient(listOf(top, bottom)),
            border = Brush.verticalGradient(
                0f to Color.White.copy(alpha = if (dark) 0.36f else 0.98f),
                0.52f to Color.White.copy(alpha = if (dark) 0.11f else 0.44f),
                1f to if (dark) Color(0x24FFFFFF) else Color(0x30788192),
            ),
            shadowAmbient = Color.Black.copy(alpha = if (dark) 0.48f else 0.17f),
            shadowSpot = Color.Black.copy(alpha = if (dark) 0.56f else 0.24f),
        )
    }
    return glassDock(radius, glass)
}

/** Shared static surface for the player controls, mini player and compact navigation. */
@Composable
internal fun Modifier.glassDock(radius: Dp, glass: PlayerGlassStyle = rememberPlayerGlassStyle()): Modifier {
    val shape = RoundedCornerShape(radius)
    return shadow(
        elevation = if (glass.isDark) 10.dp else 8.dp,
        shape = shape,
        ambientColor = glass.shadowAmbient,
        spotColor = glass.shadowSpot,
    ).clip(shape)
        .background(glass.fill)
        .border(0.6.dp, glass.border, shape)
}

/** Floating static Liquid Glass bottom tool island shared across all three fullscreen players. */
@Composable
internal fun PlayerGlassDock(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .glassDock(26.dp)
            .padding(horizontal = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        content = content,
    )
}

/** Equal-weight interactive slot inside [PlayerGlassDock], supporting icon-only or icon + short label with zero ripple. */
@Composable
internal fun RowScope.PlayerDockItem(
    onClick: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    label: String? = null,
    highlighted: Boolean = false,
    danger: Boolean = false,
    enabled: Boolean = true,
) {
    val scheme = MaterialTheme.colorScheme
    val bgTarget = when {
        highlighted && enabled -> scheme.primaryContainer.copy(alpha = 0.86f)
        else -> scheme.primaryContainer.copy(alpha = 0f)
    }
    val fgTarget = when {
        !enabled -> scheme.onSurface.copy(alpha = 0.36f)
        danger -> scheme.error
        highlighted -> scheme.onPrimaryContainer
        else -> scheme.onSurface
    }
    val bg = animateUiColor(bgTarget, label = "dockBg")
    val fg = animateUiColor(fgTarget, label = "dockFg")
    Row(
        modifier = modifier
            .weight(1f)
            .height(42.dp)
            .clip(CircleShape)
            .background(bg)
            .pressable(onClick = onClick, enabled = enabled, role = Role.Button, onClickLabel = contentDescription)
            .padding(horizontal = 6.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = if (label == null) contentDescription else null,
                modifier = Modifier.size(if (label == null) 21.dp else 18.dp),
                tint = fg,
            )
        }
        if (!label.isNullOrBlank()) {
            if (icon != null) Spacer(Modifier.width(5.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.tabular().copy(fontSize = 13.sp),
                fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Tactile zero-ripple secondary icon button for the clean action row above the seekbar. */
@Composable
internal fun RowScope.PlayerQuietAction(
    icon: ImageVector,
    @StringRes label: Int,
    onClick: () -> Unit,
    enabled: Boolean = true,
    highlighted: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    val tint = animateUiColor(
        when {
            !enabled -> scheme.onSurface.copy(alpha = 0.36f)
            highlighted -> scheme.primary
            else -> scheme.onSurfaceVariant
        },
        "quietActionTint",
    )
    val desc = stringResource(label)
    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .pressable(onClick = onClick, enabled = enabled, role = Role.Button, onClickLabel = desc),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = desc, modifier = Modifier.size(22.dp), tint = tint)
        }
    }
}

/**
 * Unified stage layout for all three fullscreen players (Audiobook, Music, Narration).
 * Portrait gives the cover dominant visual weight (~70% width square or 3:4 portrait book cover) with balanced
 * spacing whether or not a live transcript/lyric preview line is shown; short or large-font screens scroll cleanly.
 * Landscape switches to side-by-side cover + controls.
 */
@Composable
internal fun PlayerStageLayout(
    cover: @Composable () -> Unit,
    meta: @Composable () -> Unit,
    controls: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    portraitCover: Boolean = false,
    allowHorizontalSplit: Boolean = true,
) {
    BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val viewport = maxHeight
        val scroll = rememberScrollState()
        if (allowHorizontalSplit && maxWidth >= 560.dp && maxWidth > viewport * 1.25f) {
            Row(
                Modifier
                    .widthIn(max = 900.dp)
                    .fillMaxWidth()
                    .softScrollEdges(scroll, overArtwork = true).verticalScroll(scroll)
                    .heightIn(min = viewport)
                    .padding(start = 28.dp, end = 28.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(32.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    val maxEdge = minOf(300.dp, (viewport - 24.dp).coerceAtLeast(140.dp))
                    val sizeMod = if (portraitCover) {
                        Modifier.height(maxEdge).width(maxEdge * 0.75f)
                    } else {
                        Modifier.size(maxEdge)
                    }
                    Box(sizeMod) { cover() }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    meta()
                    controls()
                }
            }
        } else {
            Layout(
                content = {
                    Box { cover() }
                    Box { meta() }
                    Box { controls() }
                },
                modifier = Modifier
                    .widthIn(max = UnifiedPlayerPageWidth)
                    .fillMaxWidth()
                    .softScrollEdges(scroll, overArtwork = true).verticalScroll(scroll)
                    .padding(horizontal = UnifiedPlayerPadding),
            ) { measurables, constraints ->
                val loose = constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity)
                val metaPlaceable = measurables[1].measure(loose)
                val controlsPlaceable = measurables[2].measure(loose)
                val topMin = 10.dp.roundToPx()
                val coverMetaMin = 20.dp.roundToPx()
                val metaControlsMin = 14.dp.roundToPx()
                val bottomPad = 20.dp.roundToPx()
                val room = viewport.roundToPx()
                val fixed = topMin + coverMetaMin + metaPlaceable.height + metaControlsMin + controlsPlaceable.height + bottomPad

                val desiredCoverHeight = if (portraitCover) {
                    minOf(296.dp.roundToPx(), (constraints.maxWidth * 0.78f).roundToInt())
                } else {
                    minOf(288.dp.roundToPx(), (constraints.maxWidth * 0.78f).roundToInt())
                }
                val minCoverHeight = if (portraitCover) 188.dp.roundToPx() else 168.dp.roundToPx()
                val coverHeight = (room - fixed).coerceIn(minOf(minCoverHeight, desiredCoverHeight), desiredCoverHeight)
                val coverWidth = if (portraitCover) (coverHeight * 3 / 4) else coverHeight
                val coverPlaceable = measurables[0].measure(Constraints.fixed(coverWidth, coverHeight))

                val spare = (room - fixed - coverHeight).coerceAtLeast(0)
                val topExtra = (spare * 0.44f).roundToInt()
                val midExtra = (spare * 0.36f).roundToInt()
                val lowerExtra = spare - topExtra - midExtra

                val coverY = topMin + topExtra
                val metaY = coverY + coverHeight + coverMetaMin + midExtra
                val controlsY = metaY + metaPlaceable.height + metaControlsMin + lowerExtra
                val totalHeight = maxOf(room, controlsY + controlsPlaceable.height + bottomPad)

                layout(constraints.maxWidth, totalHeight) {
                    coverPlaceable.place((constraints.maxWidth - coverWidth) / 2, coverY)
                    metaPlaceable.place(0, metaY)
                    controlsPlaceable.place(0, controlsY)
                }
            }
        }
    }
}

/**
 * Tablet top bar for dual-stage fullscreen players: minimize on the left, companion panel focus toggle on the right.
 */
@Composable
internal fun DualStagePlayerTopBar(
    onMinimize: () -> Unit,
    showCompanion: Boolean,
    onToggleCompanion: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        TopGlassIconButton(
            icon = XmIcons.Filled.KeyboardArrowDown,
            contentDescription = stringResource(R.string.player_minimize),
            onClick = onMinimize,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            trailing?.invoke()
            TopGlassIconButton(
                icon = if (showCompanion) XmIcons.Outlined.Fullscreen else XmIcons.Outlined.ViewCarousel,
                contentDescription = stringResource(
                    if (showCompanion) R.string.player_toggle_companion_hide else R.string.player_toggle_companion_show,
                ),
                onClick = onToggleCompanion,
            )
        }
    }
}

/**
 * Large-screen dual-stage player container: primary cover + transport controls on the left,
 * persistent live companion pane (lyrics / transcript / comments / text) on the right.
 */
@Composable
internal fun <T> DualStagePlayerContainer(
    tabs: List<T>,
    selectedTab: T,
    onSelectTab: (T) -> Unit,
    tabLabel: @Composable (T) -> String,
    showCompanion: Boolean,
    stage: @Composable (allowHorizontalSplit: Boolean) -> Unit,
    companion: @Composable (T) -> Unit,
    companionTrailing: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val palette = rememberSettingsSplicedPalette()
    val scheme = MaterialTheme.colorScheme
    if (!showCompanion) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            stage(true)
        }
        return
    }
    val panelBg = if (palette.isDark) {
        Color(0xFF1A1D24).copy(alpha = 0.78f)
    } else {
        Color.White.copy(alpha = 0.78f)
    }
    val borderColor = if (palette.isDark) {
        Color.White.copy(alpha = 0.12f)
    } else {
        scheme.outlineVariant.copy(alpha = 0.36f)
    }
    Row(
        modifier = modifier
            .fillMaxSize()
            .padding(start = 20.dp, end = 24.dp, top = 4.dp, bottom = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .weight(0.45f)
                .fillMaxHeight(),
            contentAlignment = Alignment.Center,
        ) {
            stage(false)
        }
        Column(
            modifier = Modifier
                .weight(0.55f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(24.dp))
                .background(panelBg)
                .border(0.5.dp, borderColor, RoundedCornerShape(24.dp))
                .padding(top = 12.dp, bottom = 8.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (palette.isDark) Color.White.copy(alpha = 0.06f) else Color(0xFFF1F3F6))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    tabs.forEach { tab ->
                        val active = tab == selectedTab
                        val bg = animateUiColor(
                            if (active) scheme.primary else Color.Transparent,
                            "dualTabBg",
                        )
                        val fg = animateUiColor(
                            if (active) scheme.onPrimary else scheme.onSurfaceVariant,
                            "dualTabFg",
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(bg)
                                .quietClickable(role = Role.Tab) { onSelectTab(tab) }
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = tabLabel(tab),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                color = fg,
                                maxLines = 1,
                            )
                        }
                    }
                }
                companionTrailing?.invoke()
            }
            Spacer(Modifier.height(4.dp))
            Box(Modifier.weight(1f).fillMaxWidth()) {
                companion(selectedTab)
            }
        }
    }
}

/** Hero cover art with 24dp corners, soft depth shadow, and subtle pause scale-down respecting motion prefs. */
@Composable
internal fun UnifiedPlayerCover(
    artwork: String?,
    playing: Boolean,
    modifier: Modifier = Modifier,
) {
    val animated = rememberAnimationsEnabled()
    val scale by animateFloatAsState(
        targetValue = if (playing) 1f else UnifiedPausedCoverScale,
        animationSpec = if (animated) MaterialTheme.motionScheme.defaultSpatialSpec() else snap(),
        label = "playerCoverScale",
    )
    val shape = RoundedCornerShape(UnifiedPlayerCoverCorner)
    Cover(
        artwork,
        modifier
            .fillMaxSize()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                shadowElevation = UnifiedPlayerCoverElevation.toPx()
                this.shape = shape
                clip = true
            },
        shape,
    )
}

/**
 * Unified title, clickable subtitle, trailing glass action(s), and conditional single-line live preview strip.
 * When [showPreviewSlot] is false (e.g., an audiobook without timed transcript or a song without lyrics),
 * no placeholder space is reserved so the stage keeps natural vertical balance.
 */
@Composable
internal fun PlayerMetaHeader(
    title: String,
    subtitle: String,
    onOpenSubtitle: (() -> Unit)?,
    @StringRes subtitleAction: Int,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
    showPreviewSlot: Boolean = false,
    previewLine: String? = null,
    onOpenPreview: (() -> Unit)? = null,
    @StringRes previewAction: Int = R.string.player_page_transcript,
    emphasis: Color = MaterialTheme.colorScheme.primary,
) {
    val scheme = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge.copy(fontSize = 21.sp, lineHeight = 27.sp),
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotBlank() && subtitle != title) {
                    val subtitleLabel = stringResource(subtitleAction)
                    Row(
                        modifier = Modifier
                            .heightIn(min = 28.dp)
                            .quietClickable(
                                enabled = onOpenSubtitle != null,
                                role = if (onOpenSubtitle != null) Role.Button else null,
                                onClickLabel = if (onOpenSubtitle != null) subtitleLabel else null,
                                onClick = { onOpenSubtitle?.invoke() },
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = subtitle,
                            modifier = Modifier.weight(1f, fill = false),
                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (onOpenSubtitle != null) {
                            Icon(
                                imageVector = XmIcons.Filled.KeyboardArrowRight,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp),
                                tint = scheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            if (trailing != null) {
                trailing()
            }
        }
        if (showPreviewSlot) {
            val previewLabel = stringResource(previewAction)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp)
                    .heightIn(min = 26.dp)
                    .quietClickable(
                        enabled = onOpenPreview != null,
                        role = if (onOpenPreview != null) Role.Button else null,
                        onClickLabel = if (onOpenPreview != null) previewLabel else null,
                        onClick = { onOpenPreview?.invoke() },
                    ),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text = previewLine.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp),
                    fontWeight = FontWeight.Medium,
                    color = emphasis,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * M3 Expressive unified seek bar: 5dp rounded track, vertical capsule thumb, and tabular timestamps below both ends.
 * Keeps full tap/drag seek fidelity and TalkBack range semantics.
 */
@Composable
internal fun UnifiedPlayerSeekBar(
    positionMs: Long,
    durationMs: Long,
    enabled: Boolean,
    trackId: Any?,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val duration = durationMs.coerceAtLeast(0L)
    var dragging by remember(trackId, enabled) { mutableStateOf<Float?>(null) }
    var barWidth by remember { mutableIntStateOf(0) }
    val played = if (duration > 0) positionMs.toFloat() / duration else 0f
    val fraction = (dragging ?: played).coerceIn(0f, 1f)
    val shownMs = dragging?.let { (it * duration).toLong() } ?: positionMs
    val currentText = formatDuration(shownMs / 1000.0)
    val totalText = formatDuration(duration / 1000.0)
    val seek by rememberUpdatedState(onSeek)
    val total by rememberUpdatedState(duration)
    val animated = rememberAnimationsEnabled()
    val thumbWidth by animateDpAsState(
        targetValue = if (dragging != null) 5.dp else 4.dp,
        animationSpec = if (animated) MaterialTheme.motionScheme.fastSpatialSpec() else snap(),
        label = "seekThumbW",
    )
    val thumbHeight by animateDpAsState(
        targetValue = if (dragging != null) 20.dp else 15.dp,
        animationSpec = if (animated) MaterialTheme.motionScheme.fastSpatialSpec() else snap(),
        label = "seekThumbH",
    )

    fun fractionAt(x: Float): Float =
        if (barWidth <= 0) 0f else (x / barWidth.toFloat()).coerceIn(0f, 1f)

    val scheme = MaterialTheme.colorScheme
    val activeColor = animateUiColor(if (enabled) scheme.primary else scheme.outline.copy(alpha = 0.5f), "seekActive")
    val timeColor = animateUiColor(if (dragging != null) scheme.primary else scheme.onSurfaceVariant, "seekTime")
    val inactiveColor = scheme.outlineVariant.copy(alpha = 0.45f)
    val label = stringResource(R.string.player_progress)
    val stateText = "$currentText / $totalText"

    Column(modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .onSizeChanged { barWidth = it.width }
                .pointerInput(enabled, trackId) {
                    if (enabled) detectTapGestures { seek((fractionAt(it.x) * total).toLong()) }
                }
                .pointerInput(enabled, trackId) {
                    if (enabled) {
                        detectHorizontalDragGestures(
                            onDragStart = { dragging = fractionAt(it.x) },
                            onDragEnd = {
                                dragging?.let { seek((it * total).toLong()) }
                                dragging = null
                            },
                            onDragCancel = { dragging = null },
                        ) { change, _ ->
                            change.consume()
                            dragging = fractionAt(change.position.x)
                        }
                    }
                }
                .clearAndSetSemantics {
                    contentDescription = label
                    stateDescription = stateText
                    progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                    if (enabled) {
                        setProgress { target ->
                            seek((target.coerceIn(0f, 1f) * total).toLong())
                            true
                        }
                    } else {
                        disabled()
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val trackH = 5.dp.toPx()
                val thumbW = thumbWidth.toPx()
                val thumbH = thumbHeight.toPx()
                val gap = 3.dp.toPx()
                val centerY = size.height / 2f
                val padX = thumbW / 2f
                val usableW = (size.width - padX * 2f).coerceAtLeast(0f)
                val thumbX = padX + usableW * fraction

                val activeEnd = (thumbX - thumbW / 2f - gap).coerceAtLeast(0f)
                if (activeEnd > trackH / 2f) {
                    drawLine(
                        color = activeColor,
                        start = Offset(trackH / 2f, centerY),
                        end = Offset(activeEnd, centerY),
                        strokeWidth = trackH,
                        cap = StrokeCap.Round,
                    )
                }
                val inactiveStart = (thumbX + thumbW / 2f + gap).coerceAtMost(size.width)
                if (size.width - inactiveStart > trackH / 2f) {
                    drawLine(
                        color = inactiveColor,
                        start = Offset(inactiveStart, centerY),
                        end = Offset(size.width - trackH / 2f, centerY),
                        strokeWidth = trackH,
                        cap = StrokeCap.Round,
                    )
                }
                drawRoundRect(
                    color = activeColor,
                    topLeft = Offset(thumbX - thumbW / 2f, centerY - thumbH / 2f),
                    size = Size(thumbW, thumbH),
                    cornerRadius = CornerRadius(thumbW / 2f, thumbW / 2f),
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = currentText,
                style = MaterialTheme.typography.labelSmall.tabular().copy(fontSize = 11.5.sp),
                fontWeight = if (dragging != null) FontWeight.SemiBold else FontWeight.Normal,
                color = timeColor,
                maxLines = 1,
            )
            Text(
                text = totalText,
                style = MaterialTheme.typography.labelSmall.tabular().copy(fontSize = 11.5.sp),
                color = scheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

/** Tactile 68dp solid primary play/pause circle with zero-ripple spring feedback. */
@Composable
internal fun UnifiedPlayButton(
    phase: PlaybackPhase,
    wantsToPlay: Boolean,
    loadingQueue: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 68.dp,
) {
    val scheme = MaterialTheme.colorScheme
    val retry = phase == PlaybackPhase.Failed
    val waitingForQueue = loadingQueue && !wantsToPlay
    val loading = phase == PlaybackPhase.Preparing || phase == PlaybackPhase.Buffering || waitingForQueue
    val label = stringResource(
        when {
            waitingForQueue -> R.string.action_cancel
            retry -> R.string.action_retry
            wantsToPlay -> R.string.action_pause
            else -> R.string.action_play
        },
    )
    Box(
        modifier = modifier
            .size(size)
            .shadow(
                elevation = 8.dp,
                shape = CircleShape,
                ambientColor = scheme.primary.copy(alpha = 0.28f),
                spotColor = scheme.primary.copy(alpha = 0.34f),
            )
            .clip(CircleShape)
            .background(scheme.primary)
            .pressable(onClick = onClick, role = Role.Button, onClickLabel = label),
        contentAlignment = Alignment.Center,
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(size * 0.38f),
                color = scheme.onPrimary,
                strokeWidth = 2.4.dp,
            )
        } else {
            val icon = when {
                retry -> XmIcons.Outlined.Refresh
                wantsToPlay -> XmIcons.Filled.Pause
                else -> XmIcons.Filled.PlayArrow
            }
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(32.dp),
                tint = scheme.onPrimary,
            )
        }
    }
}
