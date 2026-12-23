package io.github.marckuku.listentime.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.marckuku.listentime.R
import io.github.marckuku.listentime.core.designsystem.XmSheet
import io.github.marckuku.listentime.ui.icons.XmIcons
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How long a value must stay put before it is applied, so holding a stepper button applies once, not at every step. */
private const val SettleMillis = 350L
private val PresetHeight = 40.dp

/** A player sheet's title, a line under it saying what the setting covers, and an action such as reset at the end. */
@Composable
internal fun SheetHeader(title: String, supporting: String? = null, action: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            if (supporting != null) {
                Text(supporting, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        action()
    }
}

/** One setting in a player sheet: its name at the start and its control, usually a [Stepper], at the end. */
@Composable
internal fun SheetSetting(name: String, control: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        control()
    }
}

/**
 * Common values one tap away, as equal cells in rows of [columns]. The cell for [selected] is filled; a value set
 * between them leaves every cell plain.
 */
@Composable
internal fun <T> SheetPresets(
    options: List<T>,
    selected: T?,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    columns: Int = options.size,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.chunked(columns).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { option ->
                    val active = option == selected
                    val bg = animateUiColor(
                        if (active) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
                        "presetBg",
                    )
                    val fg = animateUiColor(
                        if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
                        "presetFg",
                    )
                    Surface(
                        selected = active,
                        onClick = { onSelect(option) },
                        modifier = Modifier.weight(1f).heightIn(min = PresetHeight),
                        shape = MaterialTheme.shapes.medium,
                        color = bg,
                        contentColor = fg,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                label(option),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/**
 * Applies [value] once it has stopped changing for a moment, and again as the sheet closes so the last change is kept.
 * [apply] also receives values that are already set, and decides itself whether anything changes.
 */
@Composable
internal fun <T> ApplyWhenSettled(value: T, apply: (T) -> Unit) {
    val currentApply by rememberUpdatedState(apply)
    val latest by rememberUpdatedState(value)
    LaunchedEffect(value) {
        delay(SettleMillis)
        currentApply(value)
    }
    DisposableEffect(Unit) { onDispose { currentApply(latest) } }
}

/** The footer of a player sheet: a secondary and a primary action of equal width, in the same place on every sheet. */
@Composable
internal fun SheetActions(
    secondary: String,
    secondaryEnabled: Boolean,
    onSecondary: () -> Unit,
    primary: String,
    onPrimary: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(onClick = onSecondary, Modifier.weight(1f), enabled = secondaryEnabled) { Text(secondary) }
        Button(onClick = onPrimary, Modifier.weight(1f)) { Text(primary) }
    }
}

/** Elevated surface inside tonal sheet cards: crisp white in light theme, stepped charcoal in dark theme. */
@Composable
internal fun sheetRaisedSurfaceColor(): Color {
    val scheme = MaterialTheme.colorScheme
    return if (scheme.surface.luminance() < 0.5f) scheme.surfaceContainerHighest else scheme.surfaceContainerLowest
}

/** Compact circular dismiss button aligned to the end of a sheet header. */
@Composable
internal fun SheetDismissButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(XmIcons.Outlined.Close, stringResource(R.string.action_close))
    }
}

/** Compact pill button used inside sheets for reset, +5 min extend, off, and start actions. */
@Composable
internal fun SheetPillAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    containerColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    contentColor: Color = MaterialTheme.colorScheme.onSecondaryContainer,
    enabled: Boolean = true,
    contentDescription: String? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor,
        modifier = modifier.heightIn(min = 32.dp).then(
            if (contentDescription != null) Modifier.semantics { this.contentDescription = contentDescription } else Modifier,
        ),
    ) {
        Row(
            Modifier.padding(contentPadding),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Icon(icon, null, Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
            }
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Tactile raised pill/circle stepper button that repeats while held via [rememberHoldStepHandler]. */
@Composable
internal fun HoldStepPill(
    enabled: Boolean,
    onStep: () -> Unit,
    description: String,
    modifier: Modifier = Modifier,
    shape: Shape = CircleShape,
    containerColor: Color = sheetRaisedSurfaceColor(),
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    content: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val handleClick = rememberHoldStepHandler(interaction, enabled, onStep)
    val scheme = MaterialTheme.colorScheme
    val pillBg = animateUiColor(if (enabled) containerColor else containerColor.copy(alpha = 0.55f), "stepPillBg")
    val pillFg = animateUiColor(if (enabled) contentColor else contentColor.copy(alpha = 0.38f), "stepPillFg")
    val pillBorder = animateUiColor(scheme.outlineVariant.copy(alpha = if (enabled) 0.55f else 0.25f), "stepPillBorder")
    Surface(
        onClick = handleClick,
        enabled = enabled,
        interactionSource = interaction,
        shape = shape,
        color = pillBg,
        contentColor = pillFg,
        border = BorderStroke(0.5.dp, pillBorder),
        shadowElevation = animateUiDp(if (enabled) 1.dp else 0.dp, "stepPillElev"),
        modifier = modifier.semantics {
            role = Role.Button
            contentDescription = description
        },
    ) {
        Box(contentAlignment = Alignment.Center) {
            content()
        }
    }
}

internal val LocalFloatingSheetDismiss = staticCompositionLocalOf<(() -> Unit)?> { null }
internal val LocalFloatingSheetImmediateDismiss = staticCompositionLocalOf<(() -> Unit)?> { null }

/**
 * Shared v4.0 floating rounded sheet container (`surfaceContainerLow`, 18dp horizontal / 16dp top / 18dp bottom
 * padding) so player, reader, and book-management sheets share identical geometry and dismiss motion.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FloatingSheet(
    onDismiss: () -> Unit,
    sheetState: SheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    ),
    contentPadding: PaddingValues = PaddingValues(start = 18.dp, top = 16.dp, end = 18.dp, bottom = 18.dp),
    verticalSpacing: Dp = 12.dp,
    scrollable: Boolean = false,
    content: @Composable ColumnScope.(dismiss: () -> Unit) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val latestDismiss by rememberUpdatedState(onDismiss)
    var dismissing by remember { mutableStateOf(false) }
    val dismissOnce: () -> Unit = {
        if (!dismissing) {
            dismissing = true
            latestDismiss()
        }
    }
    val dismissWithAnimation: () -> Unit = {
        if (!dismissing) {
            dismissing = true
            scope.launch {
                try {
                    sheetState.hide()
                } finally {
                    latestDismiss()
                }
            }
        }
    }
    XmSheet(
        onDismissRequest = dismissOnce,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentWindowInsets = { WindowInsets.safeDrawing },
        floating = true,
    ) {
        CompositionLocalProvider(
            LocalFloatingSheetDismiss provides dismissWithAnimation,
            LocalFloatingSheetImmediateDismiss provides dismissOnce,
        ) {
            val baseModifier = Modifier.fillMaxWidth().let {
                if (scrollable) it.softVerticalScroll(panel = true) else it
            }
            Column(
                modifier = baseModifier.padding(contentPadding),
                verticalArrangement = Arrangement.spacedBy(verticalSpacing),
            ) {
                content(dismissWithAnimation)
            }
        }
    }
}

/**
 * Unified v4.0 floating sheet header: `titleLarge` SemiBold title, optional inline badge and supporting subtitle,
 * optional trailing action, and a compact close button wired to smooth sheet dismissal.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FloatingSheetHeader(
    title: String,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    titleBadge: (@Composable () -> Unit)? = null,
    action: @Composable () -> Unit = {},
    onDismiss: (() -> Unit)? = LocalFloatingSheetDismiss.current,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    modifier = Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (titleBadge != null) titleBadge()
            }
            if (!supporting.isNullOrBlank()) {
                Text(
                    text = supporting,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        action()
        if (onDismiss != null) {
            SheetDismissButton(onClick = onDismiss)
        }
    }
}