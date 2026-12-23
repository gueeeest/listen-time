package io.github.marckuku.listentime.ui.screens

import io.github.marckuku.listentime.settings.ContentModules
import io.github.marckuku.listentime.ui.components.softVerticalScroll
import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import io.github.marckuku.listentime.ui.destination
import io.github.marckuku.listentime.ui.components.FloatingSheet
import io.github.marckuku.listentime.ui.components.FloatingSheetHeader
import io.github.marckuku.listentime.ui.components.XmSwitch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.marckuku.listentime.R
import io.github.marckuku.listentime.core.designsystem.XmLayout
import io.github.marckuku.listentime.settings.AppLanguage
import io.github.marckuku.listentime.settings.ContentPreference
import io.github.marckuku.listentime.ui.components.rememberBottomBarClearance
import io.github.marckuku.listentime.ui.components.SettingsTone
import io.github.marckuku.listentime.ui.components.SplicedSettingsGroup
import io.github.marckuku.listentime.ui.components.SplicedSettingsRow
import io.github.marckuku.listentime.ui.components.quietSelectable
import io.github.marckuku.listentime.ui.components.rememberAnimationsEnabled
import io.github.marckuku.listentime.ui.components.rememberSettingsSplicedPalette
import io.github.marckuku.listentime.ui.icons.XmIcons

enum class MeSettingSection {
    Listen,
    Music,
    Book,
    Appearance,
    Downloads,
    Ai,
    Backup,
    About,
}

/**
 * What 我的 holds: one group per area — Content (听书/音乐/读书), General, and Data & more — rendered as clean M3
 * Expressive spliced cards on a neutral canvas. Accounts live exclusively inside 听书设置 -> 喜马拉雅账号.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsGroups(
    listenSummary: String?,
    musicSummary: String?,
    bookSummary: String?,
    appearanceSummary: String?,
    downloadsSummary: String?,
    aiSummary: String? = null,
    versionEndLabel: String?,
    language: AppLanguage,
    preference: ContentModules,
    onPreference: (ContentModules) -> Unit,
    onLanguage: () -> Unit,
    onDownloads: () -> Unit,
    onAiSettings: () -> Unit = {},
    onListen: () -> Unit,
    onMusic: () -> Unit,
    onBook: () -> Unit,
    onAppearance: () -> Unit,
    onBackup: () -> Unit,
    onAbout: () -> Unit,
    selectedSection: MeSettingSection? = null,
) {
    var showModules by rememberSaveable { mutableStateOf(false) }
    if (showModules) {
        FloatingSheet(onDismiss = { showModules = false }, scrollable = true) {
            FloatingSheetHeader(
                title = stringResource(R.string.settings_content_modules),
                supporting = stringResource(R.string.settings_content_modules_hint),
            )
            SplicedSettingsGroup {
                ContentPreference.entries.forEach { module ->
                    val checked = module in preference.enabled
                    val canChange = !checked || preference.enabled.size > 1
                    item { shape ->
                        SplicedSettingsRow(
                            shape = shape,
                            title = stringResource(module.destination.label),
                            icon = module.destination.icon,
                            tone = when (module) {
                                ContentPreference.Listen -> SettingsTone.Listen
                                ContentPreference.Music -> SettingsTone.Music
                                ContentPreference.Book -> SettingsTone.Book
                            },
                            enabled = canChange,
                            checked = checked,
                            onClick = { onPreference(preference.toggle(module)) },
                            trailing = { XmSwitch(checked, onCheckedChange = null, enabled = canChange) },
                        )
                    }
                }
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(XmLayout.SectionGap)) {
        SplicedSettingsGroup(R.string.settings_content_section) {
            if (ContentPreference.Listen in preference.enabled) item { shape ->
                SplicedSettingsRow(
                    shape = shape,
                    title = stringResource(R.string.settings_listen_settings),
                    icon = XmIcons.Outlined.Headphones,
                    tone = SettingsTone.Listen,
                    supporting = listenSummary,
                    selected = selectedSection == MeSettingSection.Listen,
                    showChevron = selectedSection == null,
                    onClick = onListen,
                )
            }
            if (ContentPreference.Music in preference.enabled) item { shape ->
                SplicedSettingsRow(
                    shape = shape,
                    title = stringResource(R.string.settings_music_settings),
                    icon = XmIcons.Outlined.MusicNote,
                    tone = SettingsTone.Music,
                    supporting = musicSummary,
                    selected = selectedSection == MeSettingSection.Music,
                    showChevron = selectedSection == null,
                    onClick = onMusic,
                )
            }
            if (ContentPreference.Book in preference.enabled) item { shape ->
                SplicedSettingsRow(
                    shape = shape,
                    title = stringResource(R.string.settings_book_settings),
                    icon = XmIcons.Outlined.MenuBook,
                    tone = SettingsTone.Book,
                    supporting = bookSummary,
                    selected = selectedSection == MeSettingSection.Book,
                    showChevron = selectedSection == null,
                    onClick = onBook,
                )
            }
        }
        SplicedSettingsGroup(R.string.settings_general_section) {
            item { shape ->
                SplicedSettingsRow(
                    shape = shape,
                    title = stringResource(R.string.settings_content_modules),
                    icon = XmIcons.Outlined.GridView,
                    supporting = ContentPreference.entries.filter { it in preference.enabled }
                        .map { stringResource(it.destination.label) }.joinToString(" · "),
                    showChevron = true,
                    onClick = { showModules = true },
                )
            }
            if (preference.enabled.size > 1) item { shape ->
                SplicedSettingsRow(
                    shape = shape,
                    title = stringResource(R.string.settings_content_preference),
                    icon = XmIcons.Outlined.Home,
                    tone = SettingsTone.Neutral,
                    role = null,
                    trailing = { PreferenceChoice(preference) { onPreference(preference.copy(first = it)) } },
                )
            }
            item { shape ->
                SplicedSettingsRow(
                    shape = shape,
                    title = stringResource(R.string.settings_appearance),
                    icon = XmIcons.Outlined.Palette,
                    tone = SettingsTone.Amber,
                    supporting = appearanceSummary,
                    selected = selectedSection == MeSettingSection.Appearance,
                    showChevron = selectedSection == null,
                    onClick = onAppearance,
                )
            }
            item { shape ->
                SplicedSettingsRow(
                    shape = shape,
                    title = stringResource(R.string.setting_language),
                    icon = XmIcons.Outlined.Language,
                    tone = SettingsTone.Neutral,
                    endValue = languageLabel(language),
                    showDropdownCaret = true,
                    onClick = onLanguage,
                )
            }
            item { shape ->
                SplicedSettingsRow(
                    shape = shape,
                    title = stringResource(R.string.downloads_title),
                    icon = XmIcons.Outlined.Download,
                    tone = SettingsTone.Listen,
                    supporting = downloadsSummary,
                    selected = selectedSection == MeSettingSection.Downloads,
                    showChevron = selectedSection == null,
                    onClick = onDownloads,
                )
            }
            item { shape ->
                SplicedSettingsRow(
                    shape = shape,
                    title = stringResource(R.string.settings_ai_service),
                    icon = XmIcons.Outlined.AutoAwesome,
                    tone = SettingsTone.Book,
                    supporting = aiSummary,
                    selected = selectedSection == MeSettingSection.Ai,
                    showChevron = selectedSection == null,
                    onClick = onAiSettings,
                )
            }
        }
        SplicedSettingsGroup(R.string.settings_data_other_section) {
            item { shape ->
                SplicedSettingsRow(
                    shape = shape,
                    title = stringResource(R.string.settings_backup),
                    icon = XmIcons.Outlined.CloudUpload,
                    tone = SettingsTone.Neutral,
                    selected = selectedSection == MeSettingSection.Backup,
                    showChevron = selectedSection == null,
                    onClick = onBackup,
                )
            }
            item { shape ->
                SplicedSettingsRow(
                    shape = shape,
                    title = stringResource(R.string.settings_about),
                    icon = XmIcons.Outlined.Info,
                    tone = SettingsTone.Neutral,
                    endValue = versionEndLabel,
                    selected = selectedSection == MeSettingSection.About,
                    showChevron = selectedSection == null,
                    onClick = onAbout,
                )
            }
        }
    }
}

/** The size of one of [PreferenceChoice]'s cells, and the gap the moving thumb has to travel across. */
private val PreferenceCell = 32.dp
private val PreferenceCellGap = 2.dp

/**
 * 听书, 音乐, and 读书 as one switch: headphones, note, and book. The thumb slides cleanly to the active tab without
 * ripple so startup preference is readable and directly comparable at a glance.
 */
@Composable
private fun PreferenceChoice(modules: ContentModules, onSelect: (ContentPreference) -> Unit) {
    val motion = MaterialTheme.motionScheme
    val palette = rememberSettingsSplicedPalette()
    val cells = ContentPreference.entries.filter { it in modules.enabled }
    val preference = modules.first
    val travel = if (rememberAnimationsEnabled()) motion.fastSpatialSpec<Dp>() else snap()
    val x by animateDpAsState((PreferenceCell + PreferenceCellGap) * cells.indexOf(preference), travel, label = "preferenceThumb")
    Box(
        Modifier.clip(CircleShape).background(palette.softSurface)
            .selectableGroup().padding(3.dp),
    ) {
        Box(
            Modifier.offset(x = x).shadow(1.dp, CircleShape).clip(CircleShape)
                .background(palette.raisedSurface).size(PreferenceCell),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(PreferenceCellGap)) {
            cells.forEach { option ->
                val selected = option == preference
                val label = stringResource(option.destination.label)
                val tint by animateColorAsState(
                    if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    motion.fastEffectsSpec(), label = "preferenceIcon",
                )
                Box(
                    Modifier.quietSelectable(
                        selected = selected,
                        role = Role.RadioButton,
                        onClick = { onSelect(option) },
                    ).size(PreferenceCell),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        option.destination.icon,
                        contentDescription = label,
                        modifier = Modifier.size(18.dp),
                        tint = tint,
                    )
                }
            }
        }
    }
}

/** One titled group of cards, headed the way legacy settings pages head their own rows. */
@Composable
internal fun SettingsGroup(@StringRes label: Int, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(XmLayout.ItemGap)) {
        Text(
            stringResource(label), style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = XmLayout.PagePadding),
        )
        content()
    }
}

/**
 * The body of a settings page: cards down one column, narrow enough to read and scrollable when they do not fit, so a
 * tablet does not stretch rows across the whole window.
 */
@Composable
internal fun SettingsPage(content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = XmLayout.ContentWidth).fillMaxSize().softVerticalScroll()
                .padding(top = 8.dp, bottom = rememberBottomBarClearance(24.dp)),
            verticalArrangement = Arrangement.spacedBy(XmLayout.SectionGap),
            content = content,
        )
    }
}
