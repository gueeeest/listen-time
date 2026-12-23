package io.github.marckuku.listentime.ui.components

import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import io.github.marckuku.listentime.R
import io.github.marckuku.listentime.core.designsystem.XmAlertDialog
import io.github.marckuku.listentime.core.designsystem.XmLayout
import io.github.marckuku.listentime.ui.icons.XmIcons

/** The smallest a settings row may be; it grows for a second line of text. */
private val RowMinHeight = 56.dp

/** Space above and below a row's text, which keeps a two-line row near 64dp instead of ListItem's 72dp. */
private val RowVerticalPadding = 8.dp

/** Space between a row's icon and its text, and between the text and what follows it. */
private val RowGap = 16.dp

/** Visual tone for the 36x36 rounded icon badges inside UI v4.0 M3 Expressive spliced settings rows. */
internal enum class SettingsTone {
    Neutral,
    Listen,
    Music,
    Book,
    Amber,
    Danger,
}

internal data class SettingsSplicedPalette(
    val isDark: Boolean,
    val cardSurface: Color,
    val softSurface: Color,
    val raisedSurface: Color,
    val dangerSoft: Color,
    val listenBg: Color,
    val listenFg: Color,
    val musicBg: Color,
    val musicFg: Color,
    val bookBg: Color,
    val bookFg: Color,
    val neutralBg: Color,
    val neutralFg: Color,
    val amberBg: Color,
    val amberFg: Color,
) {
    fun badgeBg(tone: SettingsTone): Color = when (tone) {
        SettingsTone.Listen -> listenBg
        SettingsTone.Music -> musicBg
        SettingsTone.Book -> bookBg
        SettingsTone.Neutral -> neutralBg
        SettingsTone.Amber -> amberBg
        SettingsTone.Danger -> dangerSoft
    }

    @Composable
    fun badgeFg(tone: SettingsTone): Color = when (tone) {
        SettingsTone.Listen -> listenFg
        SettingsTone.Music -> musicFg
        SettingsTone.Book -> bookFg
        SettingsTone.Neutral -> neutralFg
        SettingsTone.Amber -> amberFg
        SettingsTone.Danger -> MaterialTheme.colorScheme.error
    }
}

@Composable
internal fun rememberSettingsSplicedPalette(): SettingsSplicedPalette {
    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.background.luminance() < 0.4f
    val isOled = isDark && scheme.background == Color.Black
    return remember(isDark, isOled) {
        if (isDark) {
            SettingsSplicedPalette(
                isDark = true,
                cardSurface = if (isOled) Color(0xFF14161A) else Color(0xFF1A1C20),
                softSurface = if (isOled) Color(0xFF1E2026) else Color(0xFF24272E),
                raisedSurface = if (isOled) Color(0xFF202329) else Color(0xFF252830),
                dangerSoft = Color(0xFF3A1C1D),
                listenBg = Color(0xFF163634),
                listenFg = Color(0xFF7BE0D5),
                musicBg = Color(0xFF3A221A),
                musicFg = Color(0xFFFFA485),
                bookBg = Color(0xFF1E2642),
                bookFg = Color(0xFF9CB5FF),
                neutralBg = Color(0xFF262A32),
                neutralFg = Color(0xFFABB3BF),
                amberBg = Color(0xFF362914),
                amberFg = Color(0xFFF5C56B),
            )
        } else {
            SettingsSplicedPalette(
                isDark = false,
                cardSurface = Color(0xFFF5F6F8),
                softSurface = Color(0xFFEAEDF1),
                raisedSurface = Color.White,
                dangerSoft = Color(0xFFFDEAEA),
                listenBg = Color(0xFFDFF1EE),
                listenFg = Color(0xFF006A65),
                musicBg = Color(0xFFFBE8E0),
                musicFg = Color(0xFFB84B27),
                bookBg = Color(0xFFE3EAFB),
                bookFg = Color(0xFF3952A8),
                neutralBg = Color(0xFFE9ECF0),
                neutralFg = Color(0xFF4D5562),
                amberBg = Color(0xFFF9ECD2),
                amberFg = Color(0xFF9E6200),
            )
        }
    }
}

private val SplicedOuterRadius = 18.dp
private val SplicedInnerRadius = 5.dp
private val SplicedItemGap = 2.5.dp

internal fun splicedItemShape(index: Int, count: Int): RoundedCornerShape {
    val top = if (index == 0) SplicedOuterRadius else SplicedInnerRadius
    val bottom = if (index == count - 1) SplicedOuterRadius else SplicedInnerRadius
    return RoundedCornerShape(
        topStart = top,
        topEnd = top,
        bottomStart = bottom,
        bottomEnd = bottom,
    )
}

internal class SplicedGroupScope {
    internal val items = mutableListOf<@Composable (Shape) -> Unit>()

    fun item(content: @Composable (Shape) -> Unit) {
        items.add(content)
    }
}

/**
 * UI v4.0 M3 Expressive spliced settings group: clean neutral cards separated by crisp 2.5dp canvas gaps, with
 * 18dp outer corners and 5dp inner corners.
 */
@Composable
internal fun SplicedSettingsGroup(
    @StringRes label: Int? = null,
    content: @Composable SplicedGroupScope.() -> Unit,
) {
    val scope = SplicedGroupScope()
    scope.content()
    if (scope.items.isEmpty()) return
    Column(modifier = Modifier.fillMaxWidth()) {
        if (label != null) {
            Text(
                text = stringResource(label),
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .padding(horizontal = XmLayout.PagePadding + 6.dp)
                    .padding(bottom = 7.dp),
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = XmLayout.PagePadding),
            verticalArrangement = Arrangement.spacedBy(SplicedItemGap),
        ) {
            val total = scope.items.size
            scope.items.forEachIndexed { index, itemBlock ->
                itemBlock(splicedItemShape(index, total))
            }
        }
    }
}

@Composable
internal fun SettingsToneBadge(
    icon: ImageVector,
    tone: SettingsTone = SettingsTone.Neutral,
    modifier: Modifier = Modifier,
) {
    val palette = rememberSettingsSplicedPalette()
    val bg = animateUiColor(palette.badgeBg(tone), "badgeBg")
    val fg = animateUiColor(palette.badgeFg(tone), "badgeFg")
    Box(
        modifier = modifier
            .size(36.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(bg),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = fg,
        )
    }
}

@Composable
internal fun SettingsAvatarBadge(
    url: String?,
    fallbackText: String? = null,
    icon: ImageVector = XmIcons.Outlined.Person,
    tone: SettingsTone = SettingsTone.Listen,
    modifier: Modifier = Modifier,
) {
    val palette = rememberSettingsSplicedPalette()
    Box(
        modifier = modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(palette.badgeBg(tone)),
        contentAlignment = Alignment.Center,
    ) {
        if (!fallbackText.isNullOrBlank()) {
            Text(
                text = fallbackText,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = palette.badgeFg(tone),
            )
        } else {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = palette.badgeFg(tone),
            )
        }
        if (url != null) {
            AsyncImage(
                model = url,
                contentDescription = null,
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

/**
 * Compact 46x26 tactile M3 Expressive switch matching UI v4.0 proportions without touch ripples. When placed inside a
 * whole-row toggle container, leave [onCheckedChange] null so TalkBack exposes a single switch node on the row.
 */
@Composable
internal fun XmSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val scheme = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val palette = rememberSettingsSplicedPalette()
    val animate = rememberAnimationsEnabled()
    val thumbSize by animateDpAsState(
        targetValue = if (checked) 19.dp else 14.dp,
        animationSpec = if (animate) motion.fastSpatialSpec() else snap(),
        label = "xmSwitchSize",
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 24.dp else 4.dp,
        animationSpec = if (animate) motion.fastSpatialSpec() else snap(),
        label = "xmSwitchOffset",
    )
    val trackColor by animateColorAsState(
        targetValue = if (checked) scheme.primary else palette.softSurface,
        animationSpec = if (animate) motion.fastEffectsSpec() else snap(),
        label = "xmSwitchTrack",
    )
    val thumbColor by animateColorAsState(
        targetValue = if (checked) scheme.onPrimary else scheme.outline,
        animationSpec = if (animate) motion.fastEffectsSpec() else snap(),
        label = "xmSwitchThumb",
    )
    val borderColor = if (checked) Color.Transparent else scheme.outline
    Box(
        modifier = modifier
            .size(width = 46.dp, height = 26.dp)
            .alpha(if (enabled) 1f else 0.48f)
            .clip(CircleShape)
            .background(trackColor)
            .then(if (checked) Modifier else Modifier.border(1.5.dp, borderColor, CircleShape))
            .then(
                if (onCheckedChange != null) {
                    Modifier.quietToggleable(
                        value = checked,
                        enabled = enabled,
                        role = Role.Switch,
                        onValueChange = onCheckedChange,
                    )
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .size(thumbSize)
                .then(if (checked) Modifier.shadow(1.dp, CircleShape) else Modifier)
                .clip(CircleShape)
                .background(thumbColor),
        )
    }
}

@Composable
internal fun SettingsPillButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    danger: Boolean = false,
    neutral: Boolean = false,
    primary: Boolean = false,
    trailingIcon: ImageVector? = null,
    debounceMs: Long = DefaultClickDebounceMs,
) {
    val scheme = MaterialTheme.colorScheme
    val palette = rememberSettingsSplicedPalette()
    val bg: Color
    val fg: Color
    when {
        primary -> {
            bg = scheme.primary
            fg = scheme.onPrimary
        }
        danger -> {
            bg = palette.dangerSoft
            fg = scheme.error
        }
        neutral -> {
            bg = palette.softSurface
            fg = scheme.onSurface
        }
        else -> {
            bg = scheme.primaryContainer
            fg = scheme.onPrimaryContainer
        }
    }
    Row(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.48f)
            .clip(CircleShape)
            .background(bg)
            .quietClickable(enabled = enabled, role = Role.Button, debounceMs = debounceMs, onClick = onClick)
            .heightIn(min = 32.dp)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(
            text = label,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (trailingIcon != null) {
            Icon(
                imageVector = trailingIcon,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = fg,
            )
        }
    }
}

@Composable
internal fun SplicedSettingsRow(
    shape: Shape,
    title: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    tone: SettingsTone = SettingsTone.Neutral,
    leading: (@Composable () -> Unit)? = null,
    statusDotColor: Color? = null,
    supporting: String? = null,
    supportingMaxLines: Int = 2,
    endValue: String? = null,
    endValueColor: Color? = null,
    showChevron: Boolean = false,
    showDropdownCaret: Boolean = false,
    enabled: Boolean = true,
    checked: Boolean? = null,
    selected: Boolean = false,
    role: Role? = if (checked != null) Role.Switch else Role.Button,
    debounceMs: Long = 0L,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val palette = rememberSettingsSplicedPalette()
    val clickModifier = when {
        onClick == null -> Modifier
        checked != null -> Modifier.quietToggleable(
            value = checked,
            enabled = enabled,
            role = Role.Switch,
            onValueChange = { onClick() },
        )
        else -> Modifier.quietClickable(
            enabled = enabled,
            role = role,
            debounceMs = debounceMs,
            onClick = onClick,
        )
    }
    val containerColor = if (selected) {
        scheme.primary.copy(alpha = if (palette.isDark) 0.16f else 0.10f)
    } else {
        palette.cardSurface
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = containerColor,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(clickModifier)
                .heightIn(min = RowMinHeight)
                .alpha(if (enabled) 1f else 0.48f)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when {
                leading != null -> leading()
                icon != null -> SettingsToneBadge(icon = icon, tone = tone)
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (statusDotColor != null) {
                        Box(
                            Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(statusDotColor),
                        )
                    }
                    Text(
                        text = title,
                        fontSize = 15.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Medium,
                        color = scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (supporting != null) {
                    Text(
                        text = supporting,
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                        color = scheme.onSurfaceVariant,
                        maxLines = supportingMaxLines,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            when {
                trailing != null -> trailing()
                else -> {
                    if (endValue != null || showChevron || showDropdownCaret) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (endValue != null) {
                                Text(
                                    text = endValue,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    style = TextStyle(fontFeatureSettings = "tnum"),
                                    color = endValueColor ?: scheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (showDropdownCaret) {
                                Icon(
                                    imageVector = XmIcons.Filled.ArrowDropDown,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = scheme.onSurfaceVariant,
                                )
                            } else if (showChevron) {
                                Icon(
                                    imageVector = XmIcons.Outlined.ChevronRight,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp),
                                    tint = scheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Reusable M3 Expressive storage card + cap selector modal shared by episode and music media caches.
 * Never renders a fake 0% fill while [usedBytes] is still loading (< 0).
 */
@Composable
internal fun StorageUsageSplicedCard(
    shape: Shape,
    title: String,
    supporting: String,
    dialogTitle: String,
    usedBytes: Long,
    limitBytes: Long,
    limits: List<Long>,
    formatSize: (Long) -> String,
    onSelectLimit: (Long) -> Unit,
    onClear: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val palette = rememberSettingsSplicedPalette()
    var open by rememberSaveable { mutableStateOf(false) }

    val knownUsage = usedBytes >= 0L
    val limitText = formatSize(limitBytes)
    val usedText = if (knownUsage) formatSize(usedBytes) else ""
    val ratio = if (knownUsage && limitBytes > 0L) (usedBytes.toFloat() / limitBytes.toFloat()).coerceIn(0f, 1f) else 0f
    val pct = (ratio * 100f).toInt().coerceIn(0, 100)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        color = palette.cardSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .quietClickable(role = Role.Button, onClick = { open = true })
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SettingsToneBadge(icon = XmIcons.Outlined.Storage, tone = SettingsTone.Amber)
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = title,
                        fontSize = 15.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Medium,
                        color = scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = supporting,
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                        color = scheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                SettingsPillButton(
                    label = stringResource(R.string.settings_cache_limit_pill, limitText),
                    neutral = true,
                    trailingIcon = XmIcons.Filled.ArrowDropDown,
                    onClick = { open = true },
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 48.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (knownUsage) {
                            stringResource(R.string.settings_cache_used_ratio, usedText, limitText)
                        } else {
                            stringResource(R.string.settings_cache_limit_pill, limitText)
                        },
                        fontSize = 11.5.sp,
                        color = scheme.onSurfaceVariant,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                    if (knownUsage) {
                        Text(
                            text = stringResource(R.string.settings_cache_percent, pct),
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = scheme.onSurfaceVariant,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(CircleShape)
                        .background(palette.softSurface),
                ) {
                    if (knownUsage && ratio > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(ratio.coerceAtLeast(0.02f))
                                .clip(CircleShape)
                                .background(scheme.primary),
                        )
                    }
                }
            }
        }
    }

    if (open) {
        SettingsChoiceDialog(
            title = dialogTitle,
            supporting = if (knownUsage) {
                stringResource(R.string.settings_cache_limit_dialog_hint, usedText)
            } else {
                stringResource(R.string.settings_cache_limit_dialog_hint_unknown)
            },
            options = limits.map { option ->
                SettingsChoiceOption(value = option, label = formatSize(option))
            },
            selected = limitBytes,
            onSelect = onSelectLimit,
            onDismiss = { open = false },
            tabular = true,
            dismissOnSelect = false,
            dismissButton = {
                SettingsPillButton(
                    label = stringResource(R.string.settings_action_clear_cache),
                    danger = true,
                    enabled = usedBytes != 0L,
                    onClick = {
                        onClear()
                        open = false
                    },
                )
            },
            confirmButton = {
                SettingsPillButton(
                    label = stringResource(R.string.settings_action_done),
                    primary = true,
                    onClick = { open = false },
                )
            },
        )
    }
}

/** One option inside [SettingsChoiceDialog]. */
internal data class SettingsChoiceOption<T>(
    val value: T,
    val label: String,
    val supporting: String? = null,
    val icon: ImageVector? = null,
)

/** Clean 18dp circular radio indicator matching UI v4.0 single-choice dialogs without Material ripple chrome. */
@Composable
internal fun SettingsRadioDot(
    selected: Boolean,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val borderColor = animateUiColor(if (selected) scheme.primary else scheme.outline, "radioBorder")
    val dotSize = animateUiDp(if (selected) 9.dp else 0.dp, "radioDot")
    Box(
        modifier = modifier
            .size(18.dp)
            .clip(CircleShape)
            .border(
                width = 2.dp,
                color = borderColor,
                shape = CircleShape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (dotSize > 0.5.dp) {
            Box(
                modifier = Modifier
                    .size(dotSize)
                    .clip(CircleShape)
                    .background(scheme.primary),
            )
        }
    }
}

/**
 * Single rounded choice row used in unified v4.0 selection dialogs & pickers (cache limits, page animations,
 * prefetch count, language, TTS engine/voice).
 */
@Composable
internal fun SettingsChoiceRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    icon: ImageVector? = null,
    tabular: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    val palette = rememberSettingsSplicedPalette()
    val rowBg = animateUiColor(
        if (selected) scheme.primaryContainer.copy(alpha = 0.55f) else palette.cardSurface,
        "choiceRowBg",
    )
    val iconTint = animateUiColor(if (selected) scheme.primary else scheme.onSurfaceVariant, "choiceIcon")
    val labelColor = animateUiColor(if (selected) scheme.primary else scheme.onSurface, "choiceLabel")
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(rowBg)
            .quietSelectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(19.dp),
                tint = iconTint,
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                fontSize = 14.5.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = labelColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = if (tabular) TextStyle(fontFeatureSettings = "tnum") else TextStyle.Default,
            )
            if (!supporting.isNullOrBlank()) {
                Text(
                    text = supporting,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = scheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        SettingsRadioDot(selected = selected)
    }
}

/**
 * Unified v4.0 single-choice floating card dialog shared across all settings pages (book layout/cache options,
 * app language, cache capacity, TTS engine selection, etc.).
 */
@Composable
internal fun <T> SettingsChoiceDialog(
    title: String,
    options: List<SettingsChoiceOption<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
    supporting: String? = null,
    tabular: Boolean = false,
    dismissOnSelect: Boolean = true,
    dismissButton: (@Composable () -> Unit)? = null,
    confirmButton: @Composable () -> Unit = {
        SettingsPillButton(
            label = stringResource(R.string.action_cancel),
            onClick = onDismiss,
        )
    },
) {
    val scheme = MaterialTheme.colorScheme
    XmAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!supporting.isNullOrBlank()) {
                    Text(
                        text = supporting,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        color = scheme.onSurfaceVariant,
                    )
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup()
                        .softVerticalScroll(panel = true),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    options.forEach { option ->
                        SettingsChoiceRow(
                            label = option.label,
                            supporting = option.supporting,
                            icon = option.icon,
                            selected = option.value == selected,
                            tabular = tabular,
                            onClick = {
                                onSelect(option.value)
                                if (dismissOnSelect) onDismiss()
                            },
                        )
                    }
                }
            }
        },
        dismissButton = dismissButton,
        confirmButton = confirmButton,
    )
}

/**
 * The card a settings page groups its rows in: one tonal surface per group, so the rows inside sit next to each other
 * rather than each floating in a card of its own.
 */
@Composable
internal fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        Modifier.padding(horizontal = XmLayout.PagePadding).fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(Modifier.padding(vertical = 4.dp), content = content)
    }
}

/** The line between two rows of a [SettingsCard], starting where their text does. */
@Composable
internal fun SettingsDivider() {
    HorizontalDivider(
        Modifier.padding(start = XmLayout.PagePadding + 24.dp + RowGap),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
    )
}

/**
 * One line of a [SettingsCard]: an icon, a name, an optional line under it and something at the end. Tapping gives no
 * ripple, as the rest of the app does; the row is its own touch target, so callers need no extra padding.
 */
@Composable
internal fun SettingsRow(
    title: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    supporting: String? = null,
    supportingMaxLines: Int = 2,
    enabled: Boolean = true,
    role: Role? = Role.Button,
    onClick: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) Modifier.clickable(
                    interactionSource = interaction, indication = null, enabled = enabled, role = role, onClick = onClick,
                ) else Modifier,
            )
            .heightIn(min = RowMinHeight)
            .padding(horizontal = XmLayout.PagePadding, vertical = RowVerticalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(RowGap),
    ) {
        if (leading != null) leading() else if (icon != null) Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (supporting != null) {
                Text(
                    supporting, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = supportingMaxLines, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        // A row that opens something says so; one that holds a switch brings its own ending.
        if (trailing != null) trailing() else if (onClick != null) Icon(
            XmIcons.Outlined.ChevronRight, contentDescription = null, modifier = Modifier.size(24.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
