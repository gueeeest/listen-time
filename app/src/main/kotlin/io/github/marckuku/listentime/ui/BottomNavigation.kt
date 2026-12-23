package io.github.marckuku.listentime.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.marckuku.listentime.ui.components.animateUiColor
import io.github.marckuku.listentime.ui.components.frostedDock
import io.github.marckuku.listentime.ui.components.quietSelectable
import io.github.marckuku.listentime.ui.components.rememberAnimationsEnabled

internal val DockMargin = 16.dp
internal val DockGap = 8.dp
internal val DockHeight = 58.dp

@Composable
internal fun BottomNavigation(
    destinations: List<Destination>,
    selected: Destination,
    onSelect: (Destination) -> Unit,
    visible: Boolean,
    hasItem: Boolean,
) {
    val motion = MaterialTheme.motionScheme
    val animate = rememberAnimationsEnabled()
    AnimatedVisibility(
        visible = visible,
        enter = if (animate) expandVertically(motion.fastSpatialSpec(), expandFrom = Alignment.Top) else EnterTransition.None,
        exit = if (animate) shrinkVertically(motion.fastSpatialSpec(), shrinkTowards = Alignment.Top) else ExitTransition.None,
    ) {
        // The mini player already provides the gap above the bar. Let larger labels grow the whole row.
        Row(
            Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .padding(horizontal = DockMargin)
                .padding(top = if (hasItem) 0.dp else DockGap, bottom = DockGap)
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .heightIn(min = DockHeight)
                .height(IntrinsicSize.Min)
                .frostedDock(29.dp)
                .selectableGroup(),
        ) {
            destinations.forEach { destination ->
                key(destination) {
                    val active = selected == destination
                    val colors = MaterialTheme.colorScheme
                    val tint = animateUiColor(if (active) colors.primary else colors.onSurfaceVariant, "tabTint")
                    Column(
                        Modifier.weight(1f).fillMaxHeight()
                            .quietSelectable(active, role = Role.Tab) { onSelect(destination) }
                            .padding(vertical = 5.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                    ) {
                        Icon(
                            if (active) destination.selectedIcon else destination.icon,
                            contentDescription = null,
                            modifier = Modifier.size(23.dp),
                            tint = tint,
                        )
                        Text(
                            stringResource(destination.label),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            color = tint,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}
