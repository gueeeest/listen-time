package io.github.marckuku.listentime.core.designsystem

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Shared content rhythm. Wide windows constrain forms rather than stretching input fields. */
object XmLayout {
    val PagePadding = 16.dp
    val FormPadding = 24.dp
    val ItemGap = 12.dp
    val SectionGap = 24.dp
    val ContentWidth = 640.dp
    val FormWidth = 560.dp
}

/** Material 3 window width breakpoints extended with Large for 13"+ tablets and desktop windows. */
enum class WindowWidthTier {
    Compact,
    Medium,
    Expanded,
    Large,
}

/**
 * Window-derived layout metrics shared across navigation, browse screens, split detail panes,
 * dual-stage players, two-page reading, and floating sheets.
 */
@Immutable
data class WindowAdaptiveSpec(
    val widthDp: Dp = 390.dp,
    val heightDp: Dp = 844.dp,
) {
    val widthTier: WindowWidthTier
        get() = when {
            widthDp >= 1200.dp -> WindowWidthTier.Large
            widthDp >= 840.dp -> WindowWidthTier.Expanded
            widthDp >= 600.dp -> WindowWidthTier.Medium
            else -> WindowWidthTier.Compact
        }

    val useSideNav: Boolean get() = widthTier != WindowWidthTier.Compact
    val canExpandRail: Boolean get() = widthTier == WindowWidthTier.Expanded || widthTier == WindowWidthTier.Large
    val expandRailByDefault: Boolean get() = widthTier == WindowWidthTier.Large
    val isDualPane: Boolean get() = widthTier == WindowWidthTier.Expanded || widthTier == WindowWidthTier.Large
    val isDualStagePlayer: Boolean get() = widthDp >= 840.dp && heightDp >= 480.dp
    val isWideLandscape: Boolean get() = widthDp >= 560.dp && widthDp > heightDp * 1.2f
    val isTwoPageReaderEligible: Boolean get() = widthDp >= 840.dp && widthDp > heightDp * 1.05f

    val pagePadding: Dp get() = if (widthTier == WindowWidthTier.Compact) XmLayout.PagePadding else 24.dp
    val browseMaxWidth: Dp
        get() = when (widthTier) {
            WindowWidthTier.Compact -> XmLayout.ContentWidth
            WindowWidthTier.Medium -> 680.dp
            WindowWidthTier.Expanded -> 1160.dp
            WindowWidthTier.Large -> 1280.dp
        }
    val readingMaxWidth: Dp get() = if (widthTier == WindowWidthTier.Compact) Dp.Unspecified else 680.dp
    val listPaneWidth: Dp get() = if (widthTier == WindowWidthTier.Large) 360.dp else 320.dp
    val detailHeaderPaneWidth: Dp get() = if (widthTier == WindowWidthTier.Large) 380.dp else 340.dp
    val miniPlayerMaxWidth: Dp
        get() = when (widthTier) {
            WindowWidthTier.Compact -> Dp.Unspecified
            WindowWidthTier.Medium -> 520.dp
            else -> 560.dp
        }
    val useSideSheet: Boolean get() = isDualPane
}

val LocalWindowSpec = staticCompositionLocalOf { WindowAdaptiveSpec() }

/** Measures the live window box (including split-screen and freeform windows) and provides [LocalWindowSpec]. */
@Composable
fun ProvideWindowAdaptiveSpec(content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val spec = WindowAdaptiveSpec(widthDp = maxWidth, heightDp = maxHeight)
        CompositionLocalProvider(LocalWindowSpec provides spec, content = content)
    }
}
