@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.marckuku.listentime.ui.screens

import io.github.marckuku.listentime.ui.components.softPanelEdges
import io.github.marckuku.listentime.ui.components.softVerticalScroll
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import io.github.marckuku.listentime.R
import io.github.marckuku.listentime.core.book.model.DefaultReaderPresets
import io.github.marckuku.listentime.core.book.model.PageAnimMode
import io.github.marckuku.listentime.core.book.model.ReaderFontWeight
import io.github.marckuku.listentime.core.book.model.ReaderSettings
import io.github.marckuku.listentime.core.book.model.ReaderThemePreset
import io.github.marckuku.listentime.core.book.model.ReaderTwoPageMode
import io.github.marckuku.listentime.core.book.store.ReaderSettingsStore
import io.github.marckuku.listentime.ui.components.LocalAppSnackbar
import io.github.marckuku.listentime.ui.components.SettlingPager
import io.github.marckuku.listentime.ui.components.XmTextField
import io.github.marckuku.listentime.ui.components.animateUiColor
import io.github.marckuku.listentime.ui.components.quietClickable
import io.github.marckuku.listentime.ui.components.quietSelectable
import io.github.marckuku.listentime.ui.components.quietToggleable
import io.github.marckuku.listentime.ui.components.rememberAnimationsEnabled
import io.github.marckuku.listentime.ui.components.SlidingPagerTabs
import io.github.marckuku.listentime.ui.components.SlidingSegments
import io.github.marckuku.listentime.ui.icons.XmIcons
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val CuratedTextColors = listOf(
    0xFF1F1F1FL, 0xFF2B2620L, 0xFF3A2E1EL, 0xFF203324L, 0xFF243447L,
    0xFF5C4B3BL, 0xFFD6DAE0L, 0xFFC9CDD3L, 0xFFA8AEB8L, 0xFFE6DCC8L,
)

private val CuratedBgColors = listOf(
    0xFFFFFFFFL, 0xFFF8F4ECL, 0xFFEEE2CAL, 0xFFF6F1D8L, 0xFFE1EFE3L,
    0xFFECEFF1L, 0xFFF2E6E6L, 0xFF24272CL, 0xFF1C1D20L, 0xFF000000L,
)

@Composable
internal fun presetDisplayName(preset: ReaderThemePreset): String {
    if (preset.name.isNotBlank()) return preset.name
    val res = when (preset.id) {
        "paper" -> R.string.book_reader_theme_paper
        "warm" -> R.string.book_reader_theme_warm
        "cream" -> R.string.book_reader_theme_cream
        "green" -> R.string.book_reader_theme_green
        "mist" -> R.string.book_reader_theme_mist
        "dark" -> R.string.book_reader_theme_dark
        "amoled" -> R.string.book_reader_theme_amoled
        else -> R.string.book_preset_default_name
    }
    return stringResource(res)
}

/**
 * 4-tab reader settings sheet with full custom theme preset creation (text color, bg color, bg image) and ordering.
 */
@Composable
internal fun BookReaderSettingsSheet(
    settings: ReaderSettings,
    settingsStore: ReaderSettingsStore,
    onUpdate: ((ReaderSettings) -> ReaderSettings) -> Unit,
    onDismiss: () -> Unit,
) {
    var editingPreset by remember { mutableStateOf<ReaderThemePreset?>(null) }
    var creatingNewPreset by remember { mutableStateOf(false) }
    var managingPresets by remember { mutableStateOf(false) }

    val tabLabels = listOf(
        R.string.book_reader_tab_style,
        R.string.book_reader_tab_typography,
        R.string.book_reader_tab_layout,
        R.string.book_reader_tab_margins,
    )
    val pagerState = rememberPagerState(initialPage = 0) { tabLabels.size }

    BookPanelSheet(
        onDismiss = onDismiss,
        contentPadding = PaddingValues(top = 16.dp, bottom = 10.dp),
        verticalSpacing = 0.dp,
    ) {
        val motion = MaterialTheme.motionScheme
        val animations = rememberAnimationsEnabled()
        Column(Modifier.fillMaxWidth()) {
            SlidingPagerTabs(
                pager = pagerState,
                labels = tabLabels.map { stringResource(it) },
                modifier = Modifier.padding(horizontal = 18.dp),
            )
            val panelBg = MaterialTheme.colorScheme.surfaceContainerLow
            SettlingPager(
                state = pagerState,
                verticalAlignment = Alignment.Top,
                beyondViewportPageCount = tabLabels.size - 1,
                modifier = if (animations) {
                    Modifier.fillMaxWidth().animateContentSize(motion.defaultEffectsSpec())
                } else {
                    Modifier.fillMaxWidth()
                },
            ) { page ->
                val scrollState = rememberScrollState()
                Box(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 460.dp)
                            .softPanelEdges(scrollState).verticalScroll(scrollState)
                            .padding(horizontal = 18.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        when (page) {
                            0 -> ReaderStyleTab(
                                settings = settings,
                                onUpdate = onUpdate,
                                onEditPreset = { preset ->
                                    creatingNewPreset = false
                                    editingPreset = preset
                                },
                                onCreatePreset = {
                                    val active = settings.activePreset()
                                    creatingNewPreset = true
                                    editingPreset = ReaderThemePreset(
                                        id = "custom_${System.currentTimeMillis()}",
                                        name = "",
                                        textColor = active?.textColor ?: 0xFF2B2620L,
                                        bgColor = active?.bgColor ?: 0xFFF8F4ECL,
                                        bgImagePath = active?.bgImagePath,
                                        bgDimAlpha = active?.bgDimAlpha ?: 0.14f,
                                        isDark = active?.isDark ?: false,
                                        builtIn = false,
                                    )
                                },
                                onManagePresets = { managingPresets = true },
                            )
                            1 -> ReaderTypographyTab(settings, onUpdate)
                            2 -> ReaderLayoutTab(settings, onUpdate)
                            else -> ReaderMoreTab(settings, onUpdate)
                        }
                    }
                    if (scrollState.canScrollForward) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .height(24.dp)
                                .background(Brush.verticalGradient(listOf(Color.Transparent, panelBg))),
                        )
                    }
                }
            }
        }
    }

    editingPreset?.let { draft ->
        ThemePresetEditorSheet(
            initial = draft,
            isNew = creatingNewPreset,
            settingsStore = settingsStore,
            onSave = { saved, saveAsNew ->
                onUpdate { cur ->
                    val list = cur.resolvedPresets().toMutableList()
                    val finalPreset = if (saveAsNew || creatingNewPreset) {
                        saved.copy(id = "custom_${System.currentTimeMillis()}", builtIn = false)
                    } else {
                        saved
                    }
                    val existingIdx = list.indexOfFirst { it.id == finalPreset.id }
                    if (existingIdx >= 0) list[existingIdx] = finalPreset else list.add(finalPreset)
                    cur.copy(themePresets = list, activePresetId = finalPreset.id)
                }
                editingPreset = null
            },
            onDismiss = { editingPreset = null },
        )
    }

    if (managingPresets) {
        ThemePresetManageSheet(
            presets = settings.resolvedPresets(),
            activeId = settings.activePresetId,
            onReorder = { reordered ->
                onUpdate { it.copy(themePresets = reordered) }
            },
            onEdit = { preset ->
                managingPresets = false
                creatingNewPreset = false
                editingPreset = preset
            },
            onDelete = { preset ->
                settingsStore.deleteBackgroundImage(preset.bgImagePath)
                onUpdate { cur ->
                    val nextList = cur.resolvedPresets().filterNot { it.id == preset.id }
                    val nextActive = if (cur.activePresetId == preset.id) {
                        nextList.firstOrNull()?.id ?: DefaultReaderPresets.SYSTEM_ID
                    } else {
                        cur.activePresetId
                    }
                    cur.copy(themePresets = nextList, activePresetId = nextActive)
                }
            },
            onCreateNew = {
                managingPresets = false
                creatingNewPreset = true
                editingPreset = ReaderThemePreset(
                    id = "custom_${System.currentTimeMillis()}",
                    name = "",
                    textColor = 0xFF2B2620L,
                    bgColor = 0xFFF8F4ECL,
                    builtIn = false,
                )
            },
            onDismiss = { managingPresets = false },
        )
    }
}

@Composable
private fun ReaderStyleTab(
    settings: ReaderSettings,
    onUpdate: ((ReaderSettings) -> ReaderSettings) -> Unit,
    onEditPreset: (ReaderThemePreset) -> Unit,
    onCreatePreset: () -> Unit,
    onManagePresets: () -> Unit,
) {
    // Brightness card
    SheetSectionCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                XmIcons.Outlined.LightMode,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            ReaderSlider(
                label = stringResource(R.string.book_reader_brightness),
                value = settings.brightness,
                onValueChange = { v ->
                    onUpdate { it.copy(followSystemBrightness = false, brightness = v) }
                },
                valueRange = 0.05f..1f,
                modifier = Modifier.weight(1f),
            )
            FilterChip(
                shape = CircleShape,
                selected = settings.followSystemBrightness,
                onClick = { onUpdate { it.copy(followSystemBrightness = !it.followSystemBrightness) } },
                label = { Text(stringResource(R.string.book_reader_brightness_auto)) },
            )
        }
    }

    // Theme presets card
    SheetSectionCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.book_reader_theme),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            val activePreset = settings.activePreset()
            if (activePreset != null) {
                IconButton(onClick = { onEditPreset(activePreset) }) {
                    Icon(XmIcons.Outlined.Edit, stringResource(R.string.book_preset_edit), Modifier.size(20.dp))
                }
            }
            TextButton(
                onClick = onManagePresets,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
            ) {
                Text(stringResource(R.string.book_preset_manage))
            }
        }
        Spacer(Modifier.height(8.dp))
        val presets = settings.resolvedPresets()
        val systemSelected = settings.activePresetId == DefaultReaderPresets.SYSTEM_ID
        val activeIndex = presets.indexOfFirst { it.id == settings.activePresetId } + 1
        val presetScroll = rememberLazyListState(initialFirstVisibleItemIndex = (activeIndex - 1).coerceAtLeast(0))
        LazyRow(state = presetScroll, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // System auto swatch
            item(key = DefaultReaderPresets.SYSTEM_ID) {
                ThemeSwatchTile(
                    label = stringResource(R.string.book_reader_theme_system),
                    bgColor = MaterialTheme.colorScheme.surface,
                    textColor = MaterialTheme.colorScheme.onSurface,
                    bgImagePath = null,
                    bgDimAlpha = 0f,
                    isDark = false,
                    selected = systemSelected,
                    onClick = { onUpdate { it.copy(activePresetId = DefaultReaderPresets.SYSTEM_ID) } },
                )
            }
            items(presets, key = { it.id }) { preset ->
                val selected = settings.activePresetId == preset.id
                ThemeSwatchTile(
                    label = presetDisplayName(preset),
                    bgColor = Color(preset.bgColor),
                    textColor = Color(preset.textColor),
                    bgImagePath = preset.bgImagePath?.takeIf { File(it).exists() },
                    bgDimAlpha = preset.bgDimAlpha,
                    isDark = preset.isDark,
                    selected = selected,
                    onClick = { onUpdate { it.copy(activePresetId = preset.id) } },
                )
            }
            // Add new custom preset button
            item(key = "add_preset") {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .quietClickable(onClick = onCreatePreset)
                        .padding(2.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 64.dp, height = 52.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .border(
                                BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                                RoundedCornerShape(12.dp),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            XmIcons.Outlined.Add,
                            contentDescription = stringResource(R.string.book_preset_new),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Text(
                        text = stringResource(R.string.book_preset_new),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    SheetSectionCard {
        val highlight = settings.narrationEmphasis().toArgb().toLong() and 0xFFFFFFFFL
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.narration_highlight), Modifier.weight(1f),
                style = MaterialTheme.typography.titleSmall)
            TextButton(
                enabled = settings.ttsHighlightColor != null,
                onClick = { onUpdate { it.copy(ttsHighlightColor = null) } },
            ) { Text(stringResource(R.string.appearance_color_default)) }
        }
        val change: (Long) -> Unit = { color -> onUpdate { it.copy(ttsHighlightColor = color) } }
        ColorSwatchStrip(
            colors = listOf(0xFF00796BL, 0xFF1976D2L, 0xFF7442B9L, 0xFFBB355EL, 0xFFC25408L,
                0xFF79D9C8L, 0xFF92C9FFL, 0xFFE1B8FFL, 0xFFFFB1C4L, 0xFFFFCA85L),
            selected = highlight, onSelect = change,
        )
        RgbSliders(highlight, change)
    }

    // Page animation card
    SheetSectionCard {
        Text(
            text = stringResource(R.string.book_settings_page_anim),
            style = MaterialTheme.typography.titleSmall,
        )
        Spacer(Modifier.height(10.dp))
        ReaderChoices(
            options = PageAnimMode.entries,
            selected = settings.pageAnim,
            label = { stringResource(it.labelRes()) },
            icon = { it.icon() },
            onSelect = { mode -> onUpdate { it.withPageMode(mode) } },
        )
    }
}

@Composable
private fun ThemeSwatchTile(
    label: String,
    bgColor: Color,
    textColor: Color,
    bgImagePath: String?,
    bgDimAlpha: Float,
    isDark: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .quietSelectable(selected, role = Role.RadioButton, onClick = onClick)
            .padding(2.dp),
    ) {
        Box(
            modifier = Modifier
                .size(width = 64.dp, height = 52.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(bgColor)
                .border(
                    BorderStroke(
                        width = if (selected) 2.dp else 1.dp,
                        color = if (selected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                    ),
                    RoundedCornerShape(12.dp),
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (bgImagePath != null) {
                AsyncImage(
                    model = File(bgImagePath),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                if (bgDimAlpha > 0.005f) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(
                                (if (isDark) Color.Black else bgColor).copy(alpha = bgDimAlpha.coerceIn(0f, 0.85f)),
                            ),
                    )
                }
            }
            Text(
                text = stringResource(R.string.book_reader_theme_sample),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = textColor,
            )
            if (selected) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        XmIcons.Outlined.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(10.dp),
                    )
                }
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(66.dp),
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun ReaderTypographyTab(
    settings: ReaderSettings,
    onUpdate: ((ReaderSettings) -> ReaderSettings) -> Unit,
) {
    SheetSectionCard {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.book_reader_font_size),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = settings.fontSizeSp.roundToInt().toString(),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilledTonalIconButton(
                onClick = { onUpdate { it.copy(fontSizeSp = (it.fontSizeSp - 1f).coerceIn(12f, 36f)) } },
                modifier = Modifier.size(36.dp),
            ) {
                Icon(XmIcons.Filled.Remove, stringResource(R.string.book_text_smaller), Modifier.size(18.dp))
            }
            ReaderSlider(
                label = stringResource(R.string.book_reader_font_size),
                value = settings.fontSizeSp,
                onValueChange = { v -> onUpdate { it.copy(fontSizeSp = v.roundToInt().toFloat()) } },
                valueRange = 12f..36f,
                modifier = Modifier.weight(1f),
            )
            FilledTonalIconButton(
                onClick = { onUpdate { it.copy(fontSizeSp = (it.fontSizeSp + 1f).coerceIn(12f, 36f)) } },
                modifier = Modifier.size(36.dp),
            ) {
                Icon(XmIcons.Outlined.Add, stringResource(R.string.book_text_larger), Modifier.size(18.dp))
            }
        }
        Text(stringResource(R.string.book_reader_weight), style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(vertical = 8.dp))
        ReaderChoices(
            options = ReaderFontWeight.entries,
            selected = settings.fontWeight,
            label = { weight ->
                stringResource(
                    when (weight) {
                        ReaderFontWeight.Light -> R.string.book_reader_weight_light
                        ReaderFontWeight.Normal -> R.string.book_reader_weight_normal
                        ReaderFontWeight.Medium -> R.string.book_reader_weight_medium
                        ReaderFontWeight.Bold -> R.string.book_reader_weight_bold
                    },
                )
            },
            weight = { it.toComposeWeight() },
            onSelect = { weight -> onUpdate { it.copy(fontWeight = weight) } },
        )
    }

    SheetSectionCard {
        ReaderSliderRow(
            label = stringResource(R.string.book_reader_line_spacing),
            value = settings.lineHeightMultiplier,
            valueRange = 1.2f..2.4f,
            display = String.format(Locale.US, "%.2f", settings.lineHeightMultiplier),
            onChange = { v -> onUpdate { it.copy(lineHeightMultiplier = (v * 20f).roundToInt() / 20f) } },
        )
        ReaderSliderRow(
            label = stringResource(R.string.book_reader_paragraph_spacing),
            value = settings.paragraphSpacingDp,
            valueRange = 0f..32f,
            display = settings.paragraphSpacingDp.roundToInt().toString(),
            onChange = { v -> onUpdate { it.copy(paragraphSpacingDp = v.roundToInt().toFloat()) } },
        )
        ReaderSliderRow(
            label = stringResource(R.string.book_reader_letter_spacing),
            value = settings.letterSpacingEm,
            valueRange = -0.02f..0.20f,
            display = String.format(Locale.US, "%.2f", settings.letterSpacingEm),
            onChange = { v -> onUpdate { it.copy(letterSpacingEm = (v * 100f).roundToInt() / 100f) } },
        )
    }
}

@Composable
private fun ReaderLayoutTab(
    settings: ReaderSettings,
    onUpdate: ((ReaderSettings) -> ReaderSettings) -> Unit,
) {
    SheetSectionCard {
        Text(
            stringResource(R.string.book_reader_indent),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(vertical = 6.dp),
        )
        val labels = listOf(R.string.book_reader_indent_none, R.string.book_reader_indent_one, R.string.book_reader_indent_two)
        ReaderChoices(
            options = labels.indices.toList(),
            selected = settings.paragraphIndent,
            label = { stringResource(labels[it]) },
            onSelect = { indent -> onUpdate { it.copy(paragraphIndent = indent) } },
        )
        Spacer(Modifier.height(6.dp))
        ReaderSwitchRow(
            label = stringResource(R.string.book_reader_justify),
            checked = settings.justifyText,
            onCheckedChange = { checked -> onUpdate { it.copy(justifyText = checked) } },
        )
        ReaderSwitchRow(
            label = stringResource(R.string.book_reader_title_center),
            checked = settings.titleCenter,
            onCheckedChange = { checked -> onUpdate { it.copy(titleCenter = checked) } },
        )
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(R.string.book_layout_two_page),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(vertical = 6.dp),
        )
        ReaderChoices(
            options = ReaderTwoPageMode.entries,
            selected = settings.twoPageMode,
            label = { mode ->
                stringResource(
                    when (mode) {
                        ReaderTwoPageMode.Auto -> R.string.book_layout_two_page_auto
                        ReaderTwoPageMode.Single -> R.string.book_layout_two_page_single
                        ReaderTwoPageMode.Always -> R.string.book_layout_two_page_dual
                    },
                )
            },
            onSelect = { mode -> onUpdate { it.copy(twoPageMode = mode) } },
        )
    }

    SheetSectionCard {
        ReaderSliderRow(
            label = stringResource(R.string.book_reader_margin_horizontal),
            value = settings.horizontalPaddingDp,
            valueRange = 8f..40f,
            display = settings.horizontalPaddingDp.roundToInt().toString(),
            onChange = { v -> onUpdate { it.copy(horizontalPaddingDp = v.roundToInt().toFloat()) } },
        )
        ReaderSliderRow(
            label = stringResource(R.string.book_reader_margin_top),
            value = settings.topPaddingDp,
            valueRange = 4f..48f,
            display = settings.topPaddingDp.roundToInt().toString(),
            onChange = { v -> onUpdate { it.copy(topPaddingDp = v.roundToInt().toFloat()) } },
        )
        ReaderSliderRow(
            label = stringResource(R.string.book_reader_margin_bottom),
            value = settings.bottomPaddingDp,
            valueRange = 4f..48f,
            display = settings.bottomPaddingDp.roundToInt().toString(),
            onChange = { v -> onUpdate { it.copy(bottomPaddingDp = v.roundToInt().toFloat()) } },
        )
    }
}

@Composable
private fun ReaderMoreTab(
    settings: ReaderSettings,
    onUpdate: ((ReaderSettings) -> ReaderSettings) -> Unit,
) {
    SheetSectionCard {
        ReaderSwitchRow(
            label = stringResource(R.string.book_settings_volume_turn),
            checked = settings.volumeKeyTurnPage,
            onCheckedChange = { checked -> onUpdate { it.copy(volumeKeyTurnPage = checked) } },
        )
        ReaderSwitchRow(
            label = stringResource(R.string.book_reader_keep_screen_on),
            checked = settings.keepScreenOn,
            onCheckedChange = { checked -> onUpdate { it.copy(keepScreenOn = checked) } },
        )
        ReaderSwitchRow(
            label = stringResource(R.string.book_settings_immersive),
            checked = settings.immersiveStatusBar,
            onCheckedChange = { checked -> onUpdate { it.copy(immersiveStatusBar = checked) } },
        )
        ReaderSwitchRow(
            label = stringResource(R.string.book_settings_show_footer),
            checked = settings.showFooterInfo,
            onCheckedChange = { checked -> onUpdate { it.copy(showFooterInfo = checked) } },
        )
    }

    SheetSectionCard {
        val prefetchCount = settings.prefetchChapterCount.coerceIn(0, 20)
        ReaderSliderRow(
            label = stringResource(R.string.book_settings_prefetch),
            value = prefetchCount.toFloat(),
            valueRange = 0f..20f,
            display = if (prefetchCount == 0) {
                stringResource(R.string.book_settings_prefetch_off)
            } else {
                stringResource(R.string.book_settings_prefetch_count, prefetchCount)
            },
            onChange = { v -> onUpdate { it.copy(prefetchChapterCount = v.roundToInt().coerceIn(0, 20)) } },
        )
    }

    val snackbar = LocalAppSnackbar.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton(
            onClick = {
                onUpdate {
                    ReaderSettings(
                        theme = it.theme,
                        activePresetId = it.activePresetId,
                        themePresets = it.themePresets,
                        pageAnim = it.pageAnim,
                        readMode = it.readMode,
                        followSystemBrightness = it.followSystemBrightness,
                        brightness = it.brightness,
                        volumeKeyTurnPage = it.volumeKeyTurnPage,
                        keepScreenOn = it.keepScreenOn,
                        immersiveStatusBar = it.immersiveStatusBar,
                        prefetchChapterCount = it.prefetchChapterCount,
                        ttsHighlightColor = it.ttsHighlightColor,
                    )
                }
                scope.launch {
                    snackbar?.showSnackbar(resources.getString(R.string.book_settings_reset_done))
                }
            },
        ) {
            Text(stringResource(R.string.book_settings_reset_reader))
        }
    }
}

/**
 * Full custom reading theme editor: preset name, live preview card, text color picker, solid bg color OR
 * gallery background image with readability dim slider, and save / save-as-new actions.
 */
@Composable
private fun ThemePresetEditorSheet(
    initial: ReaderThemePreset,
    isNew: Boolean,
    settingsStore: ReaderSettingsStore,
    onSave: (ReaderThemePreset, saveAsNew: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val defaultName = presetDisplayName(initial)
    var name by remember(initial.id) { mutableStateOf(if (isNew) "" else defaultName) }
    var textColorLong by remember(initial.id) { mutableLongStateOf(initial.textColor) }
    var bgColorLong by remember(initial.id) { mutableLongStateOf(initial.bgColor) }
    var bgImagePath by remember(initial.id) { mutableStateOf(initial.bgImagePath) }
    var bgDimAlpha by remember(initial.id) { mutableFloatStateOf(initial.bgDimAlpha) }
    var isDark by remember(initial.id) { mutableStateOf(initial.isDark) }
    var useImageBg by remember(initial.id) { mutableStateOf(!initial.bgImagePath.isNullOrBlank()) }

    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val savedPath = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: return@runCatching null
                    settingsStore.saveBackgroundImage(bytes, "jpg")
                }.getOrNull()
            }
            if (savedPath != null) {
                bgImagePath = savedPath
                useImageBg = true
            }
        }
    }

    fun save(asNew: Boolean) {
        val finalName = name.trim().ifEmpty { resources.getString(R.string.book_preset_default_name) }
        onSave(
            initial.copy(
                name = finalName,
                textColor = textColorLong,
                bgColor = bgColorLong,
                bgImagePath = if (useImageBg) bgImagePath else null,
                bgDimAlpha = bgDimAlpha,
                isDark = isDark,
            ),
            asNew,
        )
    }

    val previewPalette = ReaderPalette(
        background = Color(bgColorLong),
        text = Color(textColorLong),
        muted = Color(textColorLong).copy(alpha = 0.65f),
        chromeBackground = Color(bgColorLong),
        isDark = isDark,
        bgImagePath = if (useImageBg) bgImagePath?.takeIf { File(it).exists() } else null,
        bgDimAlpha = bgDimAlpha,
    )

    BookPanelSheet(onDismiss) {
        BookSheetHeader(title = stringResource(if (isNew) R.string.book_preset_new else R.string.book_preset_edit)) {
            Button(onClick = { save(isNew) }) {
                Text(stringResource(R.string.book_preset_save))
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 520.dp)
                .softVerticalScroll(panel = true),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Live typography preview card
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(104.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .border(
                        BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                        RoundedCornerShape(16.dp),
                    ),
            ) {
                ReaderPageBackground(palette = previewPalette, modifier = Modifier.fillMaxSize())
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = stringResource(R.string.book_preset_preview_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = previewPalette.text,
                    )
                    Text(
                        text = stringResource(R.string.book_preset_preview_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = previewPalette.text,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Preset name using app's native XmTextField
            XmTextField(
                value = name,
                onValueChange = { name = it },
                placeholder = stringResource(R.string.book_preset_name_hint),
                modifier = Modifier.fillMaxWidth(),
            )

            // Text color picker
            SheetSectionCard {
                Text(stringResource(R.string.book_preset_text_color), style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(10.dp))
                ColorSwatchStrip(
                    colors = CuratedTextColors,
                    selected = textColorLong,
                    onSelect = { textColorLong = it },
                )
                Spacer(Modifier.height(6.dp))
                RgbSliders(colorLong = textColorLong, onChange = { textColorLong = it })
            }

            // Background color or image picker
            SheetSectionCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.book_preset_bg_color),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f),
                    )
                    SlidingSegments(
                        labels = listOf(stringResource(R.string.book_preset_bg_solid), stringResource(R.string.book_preset_bg_image)),
                        selected = if (useImageBg) 1 else 0,
                        modifier = Modifier.weight(2f),
                    ) { useImageBg = it == 1 }
                }
                Spacer(Modifier.height(10.dp))
                if (!useImageBg) {
                    ColorSwatchStrip(
                        colors = CuratedBgColors,
                        selected = bgColorLong,
                        onSelect = {
                            bgColorLong = it
                            isDark = Color(it).luminance() < 0.35f
                        },
                    )
                    Spacer(Modifier.height(6.dp))
                    RgbSliders(
                        colorLong = bgColorLong,
                        onChange = {
                            bgColorLong = it
                            isDark = Color(it).luminance() < 0.35f
                        },
                    )
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FilledTonalButton(
                            onClick = { imagePicker.launch(arrayOf("image/*")) },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(stringResource(R.string.book_preset_pick_image))
                        }
                        if (!bgImagePath.isNullOrBlank()) {
                            TextButton(
                                onClick = {
                                    bgImagePath = null
                                    useImageBg = false
                                },
                            ) {
                                Text(stringResource(R.string.book_preset_clear_image))
                            }
                        }
                    }
                    if (!bgImagePath.isNullOrBlank()) {
                        Spacer(Modifier.height(6.dp))
                        ReaderSliderRow(
                            label = stringResource(R.string.book_preset_bg_dim),
                            value = bgDimAlpha,
                            valueRange = 0f..0.75f,
                            display = "${(bgDimAlpha * 100).roundToInt()}%",
                            onChange = { bgDimAlpha = it },
                        )
                    }
                }
                ReaderSwitchRow(
                    label = stringResource(R.string.book_preset_dark_mode),
                    checked = isDark,
                    onCheckedChange = { isDark = it },
                )
            }

            if (!isNew) {
                FilledTonalButton(onClick = { save(true) }, modifier = Modifier.fillMaxWidth()) {
                    Icon(XmIcons.Outlined.Add, null, Modifier.size(20.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.book_preset_save_as_new))
                }
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}

/**
 * Manage and reorder reading theme presets (move up/down, edit, delete custom, add new).
 */
@Composable
private fun ThemePresetManageSheet(
    presets: List<ReaderThemePreset>,
    activeId: String,
    onReorder: (List<ReaderThemePreset>) -> Unit,
    onEdit: (ReaderThemePreset) -> Unit,
    onDelete: (ReaderThemePreset) -> Unit,
    onCreateNew: () -> Unit,
    onDismiss: () -> Unit,
) {
    BookPanelSheet(onDismiss) {
        BookSheetHeader(
            title = stringResource(R.string.book_manage_themes),
            action = {
                TextButton(onClick = onCreateNew) {
                    Text(stringResource(R.string.book_preset_new))
                }
            },
        )
        val edgeState = rememberLazyListState()
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 420.dp).softPanelEdges(edgeState), state = edgeState,
            contentPadding = PaddingValues(vertical = 2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            itemsIndexed(presets, key = { _, p -> p.id }) { idx, preset ->
                val topR = if (idx == 0) 20.dp else 4.dp
                val bottomR = if (idx == presets.lastIndex) 20.dp else 4.dp
                val rowShape = RoundedCornerShape(topR, topR, bottomR, bottomR)
                Surface(
                    shape = rowShape,
                    color = if (preset.id == activeId) {
                        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
                    } else {
                        MaterialTheme.colorScheme.surface
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(rowShape)
                        .quietClickable(onClickLabel = stringResource(R.string.book_preset_edit)) { onEdit(preset) },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(preset.bgColor))
                                .border(
                                    BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                                    RoundedCornerShape(10.dp),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            preset.bgImagePath?.takeIf { File(it).exists() }?.let { path ->
                                AsyncImage(
                                    model = File(path),
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                                if (preset.bgDimAlpha > 0.005f) {
                                    Box(
                                        Modifier
                                            .fillMaxSize()
                                            .background(
                                                (if (preset.isDark) Color.Black else Color(preset.bgColor))
                                                    .copy(alpha = preset.bgDimAlpha.coerceIn(0f, 0.85f)),
                                            ),
                                    )
                                }
                            }
                            Text(
                                text = stringResource(R.string.book_reader_theme_sample),
                                style = MaterialTheme.typography.labelLarge,
                                color = Color(preset.textColor),
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = presetDisplayName(preset),
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = {
                                if (idx > 0) {
                                    val copy = presets.toMutableList()
                                    val moved = copy.removeAt(idx)
                                    copy.add(idx - 1, moved)
                                    onReorder(copy)
                                }
                            },
                            enabled = idx > 0,
                        ) {
                            Icon(
                                XmIcons.Filled.KeyboardArrowUp,
                                contentDescription = stringResource(R.string.book_preset_move_up),
                            )
                        }
                        IconButton(
                            onClick = {
                                if (idx < presets.lastIndex) {
                                    val copy = presets.toMutableList()
                                    val moved = copy.removeAt(idx)
                                    copy.add(idx + 1, moved)
                                    onReorder(copy)
                                }
                            },
                            enabled = idx < presets.lastIndex,
                        ) {
                            Icon(
                                XmIcons.Filled.KeyboardArrowDown,
                                contentDescription = stringResource(R.string.book_preset_move_down),
                            )
                        }
                        if (!preset.builtIn && presets.size > 1) {
                            IconButton(onClick = { onDelete(preset) }) {
                                Icon(
                                    XmIcons.Outlined.Delete,
                                    contentDescription = stringResource(R.string.book_sources_delete),
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun ColorSwatchStrip(
    colors: List<Long>,
    selected: Long,
    onSelect: (Long) -> Unit,
) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(colors, key = { it }) { c ->
            val color = Color(c)
            val isSel = (c and 0xFFFFFFL) == (selected and 0xFFFFFFL)
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(color)
                    .border(
                        BorderStroke(
                            width = if (isSel) 2.dp else 1.dp,
                            color = if (isSel) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.outlineVariant,
                        ),
                        CircleShape,
                    )
                    .quietClickable { onSelect(c) },
                contentAlignment = Alignment.Center,
            ) {
                if (isSel) {
                    Icon(
                        XmIcons.Outlined.Check,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = if (color.luminance() > 0.5f) Color.Black else Color.White,
                    )
                }
            }
        }
    }
}

@Composable
private fun RgbSliders(
    colorLong: Long,
    onChange: (Long) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    TextButton(onClick = { expanded = !expanded }) {
        Icon(if (expanded) XmIcons.Filled.KeyboardArrowUp else XmIcons.Filled.KeyboardArrowDown, null, Modifier.size(18.dp))
        Text(stringResource(R.string.book_preset_fine_tune))
    }
    if (!expanded) return
    val c = Color(colorLong)
    var r = (c.red * 255f).roundToInt()
    var g = (c.green * 255f).roundToInt()
    var b = (c.blue * 255f).roundToInt()

    fun emit(nr: Int, ng: Int, nb: Int) {
        val packed = Color(nr / 255f, ng / 255f, nb / 255f, 1f).toArgb().toLong() and 0xFFFFFFFFL
        onChange(packed)
    }

    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
        CompactColorSlider(stringResource(R.string.book_color_red), r, Color(0xFFD9534F)) { r = it; emit(r, g, b) }
        CompactColorSlider(stringResource(R.string.book_color_green), g, Color(0xFF4CAF50)) { g = it; emit(r, g, b) }
        CompactColorSlider(stringResource(R.string.book_color_blue), b, Color(0xFF3F88C5)) { b = it; emit(r, g, b) }
    }
}

@Composable
private fun CompactColorSlider(
    label: String,
    value: Int,
    dotColor: Color,
    onChange: (Int) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(dotColor))
        ReaderSlider(
            tint = dotColor,
            label = label,
            value = value.toFloat(),
            onValueChange = { onChange(it.roundToInt().coerceIn(0, 255)) },
            valueRange = 0f..255f,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value.toString(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(26.dp),
            textAlign = TextAlign.End,
        )
    }
}

@Composable
private fun SheetSectionCard(
    content: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
            content()
        }
    }
}

@Composable
private fun ReaderSliderRow(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    display: String,
    onChange: (Float) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.width(64.dp),
        )
        ReaderSlider(
            label = label,
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onChange,
            valueRange = valueRange,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = display,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(38.dp),
            textAlign = TextAlign.End,
        )
    }
}

@Composable
private fun ReaderSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .quietToggleable(checked, role = Role.Switch, onValueChange = onCheckedChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun <T> ReaderChoices(
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    icon: ((T) -> ImageVector)? = null,
    weight: (T) -> FontWeight = { FontWeight.Medium },
    onSelect: (T) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    FlowRow(
        modifier = Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (option in options) {
            val active = option == selected
            val background = animateUiColor(if (active) colors.primaryContainer else colors.surfaceContainer, "readerOptBg")
            val foreground = animateUiColor(if (active) colors.onPrimaryContainer else colors.onSurfaceVariant, "readerOptFg")
            Column(
                modifier = Modifier.weight(1f)
                    .clip(MaterialTheme.shapes.medium)
                    .background(background)
                    .quietSelectable(active, role = Role.RadioButton) { onSelect(option) }
                    .heightIn(min = 48.dp)
                    .padding(vertical = 8.dp, horizontal = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
            ) {
                if (icon != null) Icon(icon(option), null, Modifier.size(22.dp), tint = foreground)
                Text(label(option), color = foreground, style = MaterialTheme.typography.labelMedium,
                    fontWeight = weight(option), textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
internal fun ReaderSlider(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onValueChangeFinished: (() -> Unit)? = null,
    tint: Color = MaterialTheme.colorScheme.primary,
) {
    val sliderState = remember(valueRange) { SliderState(value, 0, valueRange) }
    sliderState.value = value
    Slider(
        state = sliderState,
        onValueChange = onValueChange,
        onValueChangeFinished = onValueChangeFinished,
        modifier = modifier.semantics { contentDescription = label },
        thumb = {
            Box(Modifier.size(20.dp).shadow(2.dp, CircleShape).background(tint, CircleShape))
        },
        track = { state ->
            val span = (valueRange.endInclusive - valueRange.start).takeIf { it > 0f } ?: 1f
            val fraction = (state.value - valueRange.start) / span
            Box(Modifier.fillMaxWidth().height(5.dp).clip(CircleShape).background(tint.copy(alpha = 0.16f))) {
                Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(5.dp).background(tint))
            }
        },
    )
}
