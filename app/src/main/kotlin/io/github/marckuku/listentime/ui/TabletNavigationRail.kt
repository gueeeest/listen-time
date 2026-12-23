package io.github.marckuku.listentime.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.marckuku.listentime.R
import io.github.marckuku.listentime.ui.components.animateUiColor
import io.github.marckuku.listentime.ui.components.quietSelectable
import io.github.marckuku.listentime.ui.components.rememberAnimationsEnabled
import io.github.marckuku.listentime.ui.icons.XmIcons

private val CollapsedRailWidth = 80.dp
private val ExpandedRailWidth = 216.dp

/**
 * Tablet and large-screen side navigation rail.
 *
 * Uses a calm neutral surface separated by a hairline edge, keeps navigation icons consistent with
 * [BottomNavigation], and smoothly animates between compact (80dp) and expanded (216dp) modes on
 * Expanded/Large windows. Never displays global Ximalaya account identity.
 */
@Composable
internal fun TabletNavigationRail(
    destinations: List<Destination>,
    selected: Destination,
    onSelect: (Destination) -> Unit,
    expanded: Boolean,
    canExpand: Boolean,
    onToggleExpanded: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val animate = rememberAnimationsEnabled()
    val motion = MaterialTheme.motionScheme
    val colors = MaterialTheme.colorScheme
    val isDark = colors.background.luminance() < 0.5f
    val isOled = colors.background == Color.Black
    val railColor = when {
        isOled -> Color.Black
        isDark -> Color(0xFF14161A)
        else -> Color(0xFFFAFBFC)
    }
    val dividerColor = colors.outlineVariant.copy(alpha = if (isDark) 0.28f else 0.42f)
    val effectiveExpanded = expanded && canExpand
    val width by animateDpAsState(
        targetValue = if (effectiveExpanded) ExpandedRailWidth else CollapsedRailWidth,
        animationSpec = if (animate) motion.fastSpatialSpec() else snap(),
        label = "railWidth",
    )

    Column(
        modifier = modifier
            .fillMaxHeight()
            .background(railColor)
            .drawBehind {
                drawLine(
                    color = dividerColor,
                    start = Offset(size.width - 0.5.dp.toPx(), 0f),
                    end = Offset(size.width - 0.5.dp.toPx(), size.height),
                    strokeWidth = 1.dp.toPx(),
                )
            }
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start + WindowInsetsSides.Vertical))
            .width(width)
            .padding(horizontal = 10.dp, vertical = 12.dp)
            .selectableGroup(),
        horizontalAlignment = if (effectiveExpanded) Alignment.Start else Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (canExpand) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (effectiveExpanded) Arrangement.spacedBy(8.dp) else Arrangement.Center,
            ) {
                IconButton(onClick = onToggleExpanded) {
                    Icon(
                        imageVector = if (effectiveExpanded) XmIcons.Outlined.ArrowBack else XmIcons.Outlined.ViewList,
                        contentDescription = stringResource(
                            if (effectiveExpanded) R.string.nav_rail_collapse else R.string.nav_rail_expand,
                        ),
                        tint = colors.onSurfaceVariant,
                    )
                }
                if (effectiveExpanded) {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        } else {
            Spacer(Modifier.height(4.dp))
        }

        destinations.forEach { destination ->
            key(destination) {
                val active = destination == selected
                val tint = animateUiColor(if (active) colors.primary else colors.onSurfaceVariant, "railTint")
                val pillBg = animateUiColor(
                    if (active) colors.primary.copy(alpha = if (isDark) 0.16f else 0.11f) else Color.Transparent,
                    "railBg",
                )
                if (effectiveExpanded) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(pillBg)
                            .quietSelectable(active, role = Role.Tab) { onSelect(destination) }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = if (active) destination.selectedIcon else destination.icon,
                            contentDescription = null,
                            modifier = Modifier.size(22.dp),
                            tint = tint,
                        )
                        Text(
                            text = stringResource(destination.label),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            color = tint,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(pillBg)
                            .quietSelectable(active, role = Role.Tab) { onSelect(destination) }
                            .padding(vertical = 8.dp, horizontal = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
                    ) {
                        Icon(
                            imageVector = if (active) destination.selectedIcon else destination.icon,
                            contentDescription = null,
                            modifier = Modifier.size(22.dp),
                            tint = tint,
                        )
                        Text(
                            text = stringResource(destination.label),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            color = tint,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
