package io.github.marckuku.listentime.ui.screens

import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.marckuku.listentime.R
import io.github.marckuku.listentime.core.book.BookManager
import io.github.marckuku.listentime.core.book.model.PageAnimMode
import io.github.marckuku.listentime.core.book.model.ReadMode
import io.github.marckuku.listentime.core.book.model.ReaderSettings
import io.github.marckuku.listentime.core.book.model.TtsEngineType
import io.github.marckuku.listentime.core.designsystem.XmAlertDialog
import io.github.marckuku.listentime.ui.components.BrowsePage
import io.github.marckuku.listentime.ui.components.LocalAppSnackbar
import io.github.marckuku.listentime.ui.components.SettingsChoiceDialog
import io.github.marckuku.listentime.ui.components.SettingsChoiceOption
import io.github.marckuku.listentime.ui.components.SettingsPillButton
import io.github.marckuku.listentime.ui.components.SettingsTone
import io.github.marckuku.listentime.ui.components.SplicedSettingsGroup
import io.github.marckuku.listentime.ui.components.SplicedSettingsRow
import io.github.marckuku.listentime.ui.components.XmSwitch
import io.github.marckuku.listentime.ui.components.quietClickable
import io.github.marckuku.listentime.ui.components.rememberSettingsSplicedPalette
import io.github.marckuku.listentime.ui.icons.XmIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@StringRes
internal fun PageAnimMode.labelRes(): Int = when (this) {
    PageAnimMode.Cover -> R.string.book_reader_anim_cover
    PageAnimMode.Slide -> R.string.book_reader_anim_slide
    PageAnimMode.Fade -> R.string.book_reader_anim_fade
    PageAnimMode.Scroll -> R.string.book_reader_anim_scroll
    PageAnimMode.None -> R.string.book_reader_anim_none
}

internal fun PageAnimMode.icon(): ImageVector = when (this) {
    PageAnimMode.Cover -> XmIcons.Outlined.FlipToFront
    PageAnimMode.Slide -> XmIcons.Outlined.ViewCarousel
    PageAnimMode.Fade -> XmIcons.Outlined.BlurOn
    PageAnimMode.Scroll -> XmIcons.Outlined.SwapVert
    PageAnimMode.None -> XmIcons.Outlined.Block
}

internal fun ReaderSettings.withPageMode(mode: PageAnimMode) =
    copy(pageAnim = mode, readMode = if (mode == PageAnimMode.Scroll) ReadMode.Scroll else ReadMode.Paged)

@Composable
internal fun BookSettingsPage(
    bookManager: BookManager,
    onOpenSources: () -> Unit,
    onOpenTts: () -> Unit,
    onBack: () -> Unit,
) {
    val sources by bookManager.sources.collectAsStateWithLifecycle()
    val httpTtsSources by bookManager.httpTtsSources.collectAsStateWithLifecycle()
    val settings by bookManager.readerSettings.collectAsStateWithLifecycle()
    val aiConfig = bookManager.aiSettings?.config?.collectAsStateWithLifecycle()?.value
    val voicePool by bookManager.multiRoleStore.voicePool.collectAsStateWithLifecycle()
    val purification by bookManager.replaceRules.state.collectAsStateWithLifecycle()
    var showPurification by rememberSaveable { mutableStateOf(false) }
    if (showPurification) PurificationSheet(bookManager) { showPurification = false }
    val enabledCount = remember(sources) { sources.count { it.enabled && it.isTextSource() } }

    var cacheBytes by remember { mutableLongStateOf(0L) }
    var showAppearance by rememberSaveable { mutableStateOf(false) }
    var showAnimDialog by rememberSaveable { mutableStateOf(false) }
    var showPrefetchDialog by rememberSaveable { mutableStateOf(false) }
    var showConcurrencyDialog by rememberSaveable { mutableStateOf(false) }
    var showClearCacheDialog by rememberSaveable { mutableStateOf(false) }

    val context = LocalContext.current
    val resources = LocalResources.current
    val snackbar = LocalAppSnackbar.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        cacheBytes = withContext(Dispatchers.IO) { bookManager.chapterCache.totalSizeBytes() }
    }

    BrowsePage(stringResource(R.string.settings_book_settings), onBack) {
        SettingsPage {
            SplicedSettingsGroup(R.string.book_settings_section_sources) {
                item { shape ->
                    SplicedSettingsRow(
                        shape = shape,
                        title = stringResource(R.string.book_sources_title),
                        icon = XmIcons.Outlined.LibraryBooks,
                        tone = SettingsTone.Book,
                        supporting = if (sources.isEmpty()) {
                            stringResource(R.string.book_settings_sources_empty)
                        } else {
                            stringResource(R.string.book_settings_sources_hint, enabledCount, sources.size)
                        },
                        showChevron = true,
                        onClick = onOpenSources,
                    )
                }
                item { shape ->
                    SplicedSettingsRow(
                        shape = shape,
                        title = stringResource(R.string.purify_title),
                        icon = XmIcons.Outlined.AutoAwesome,
                        tone = SettingsTone.Book,
                        supporting = stringResource(R.string.purify_summary,
                            purification.rules.count { it.isEnabled }, purification.rules.size),
                        showChevron = true,
                        onClick = { showPurification = true },
                    )
                }
                item { shape ->
                    val multiRoleActive = aiConfig?.isConfigured == true && aiConfig.multiRoleEnabled
                    val activeHttpTts = settings.ttsHttpSourceId?.let { id -> httpTtsSources.firstOrNull { it.id == id } }
                    val ttsSummary = when {
                        multiRoleActive -> stringResource(
                            R.string.book_tts_summary_multi_role,
                            voicePoolSummaryText(voicePool),
                            settings.ttsSpeechRate,
                        )
                        settings.ttsEngineType == TtsEngineType.Http && activeHttpTts != null -> {
                            val spk = activeHttpTts.activeSpeaker()
                            val displayName = if (spk != null) "${activeHttpTts.name} · ${spk.speakerName}" else activeHttpTts.name
                            stringResource(R.string.book_tts_summary_http, displayName, settings.ttsSpeechRate)
                        }
                        else -> stringResource(R.string.book_tts_summary_system, settings.ttsSpeechRate)
                    }
                    SplicedSettingsRow(
                        shape = shape,
                        title = stringResource(R.string.book_tts_settings_title),
                        icon = XmIcons.Outlined.Headphones,
                        tone = SettingsTone.Listen,
                        supporting = ttsSummary,
                        showChevron = true,
                        onClick = onOpenTts,
                    )
                }
            }

            SplicedSettingsGroup(R.string.book_settings_section_layout) {
                item { shape ->
                    ReaderLayoutPreviewCard(
                        shape = shape,
                        settings = settings,
                        onAdjust = { showAppearance = true },
                    )
                }
                item { shape ->
                    SplicedSettingsRow(
                        shape = shape,
                        title = stringResource(R.string.book_settings_page_anim),
                        icon = settings.pageAnim.icon(),
                        tone = SettingsTone.Book,
                        endValue = stringResource(settings.pageAnim.labelRes()),
                        showDropdownCaret = true,
                        onClick = { showAnimDialog = true },
                    )
                }
                item { shape ->
                    SplicedSettingsRow(
                        shape = shape,
                        title = stringResource(R.string.book_settings_volume_turn),
                        icon = XmIcons.Outlined.VolumeUp,
                        tone = SettingsTone.Neutral,
                        checked = settings.volumeKeyTurnPage,
                        onClick = {
                            bookManager.updateReaderSettings { it.copy(volumeKeyTurnPage = !it.volumeKeyTurnPage) }
                        },
                        trailing = { XmSwitch(checked = settings.volumeKeyTurnPage, onCheckedChange = null) },
                    )
                }
                item { shape ->
                    SplicedSettingsRow(
                        shape = shape,
                        title = stringResource(R.string.book_reader_keep_screen_on),
                        icon = XmIcons.Outlined.LightMode,
                        tone = SettingsTone.Neutral,
                        checked = settings.keepScreenOn,
                        onClick = {
                            bookManager.updateReaderSettings { it.copy(keepScreenOn = !it.keepScreenOn) }
                        },
                        trailing = { XmSwitch(checked = settings.keepScreenOn, onCheckedChange = null) },
                    )
                }
                item { shape ->
                    SplicedSettingsRow(
                        shape = shape,
                        title = stringResource(R.string.book_settings_immersive),
                        icon = XmIcons.Outlined.Fullscreen,
                        tone = SettingsTone.Neutral,
                        checked = settings.immersiveStatusBar,
                        onClick = {
                            bookManager.updateReaderSettings { it.copy(immersiveStatusBar = !it.immersiveStatusBar) }
                        },
                        trailing = { XmSwitch(checked = settings.immersiveStatusBar, onCheckedChange = null) },
                    )
                }
                item { shape ->
                    SplicedSettingsRow(
                        shape = shape,
                        title = stringResource(R.string.book_settings_reset_reader),
                        icon = XmIcons.Outlined.RestartAlt,
                        tone = SettingsTone.Neutral,
                        onClick = {
                            bookManager.updateReaderSettings {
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
                                    cacheConcurrency = it.cacheConcurrency,
                                    ttsEngineType = it.ttsEngineType,
                                    ttsSystemEnginePkg = it.ttsSystemEnginePkg,
                                    ttsSystemVoiceName = it.ttsSystemVoiceName,
                                    ttsHttpSourceId = it.ttsHttpSourceId,
                                    ttsSpeechRate = it.ttsSpeechRate,
                                    ttsPitch = it.ttsPitch,
                                    ttsAutoNextChapter = it.ttsAutoNextChapter,
                                    ttsFollowPage = it.ttsFollowPage,
                                )
                            }
                            scope.launch {
                                snackbar?.showSnackbar(resources.getString(R.string.book_settings_reset_done))
                            }
                        },
                    )
                }
            }

            SplicedSettingsGroup(R.string.book_settings_section_cache) {
                item { shape ->
                    val prefetchLabel = if (settings.prefetchChapterCount <= 0) {
                        stringResource(R.string.book_settings_prefetch_off)
                    } else {
                        stringResource(R.string.book_settings_prefetch_count, settings.prefetchChapterCount)
                    }
                    SplicedSettingsRow(
                        shape = shape,
                        title = stringResource(R.string.book_settings_prefetch),
                        icon = XmIcons.Outlined.Downloading,
                        tone = SettingsTone.Amber,
                        supporting = stringResource(R.string.book_settings_prefetch_hint),
                        endValue = prefetchLabel,
                        showDropdownCaret = true,
                        onClick = { showPrefetchDialog = true },
                    )
                }
                item { shape ->
                    SplicedSettingsRow(
                        shape = shape,
                        title = stringResource(R.string.book_settings_cache_concurrency),
                        icon = XmIcons.Outlined.Speed,
                        tone = SettingsTone.Neutral,
                        supporting = stringResource(R.string.book_settings_concurrency_hint),
                        endValue = stringResource(
                            R.string.book_settings_cache_concurrency_value,
                            settings.cacheConcurrency.coerceIn(1, 8),
                        ),
                        showDropdownCaret = true,
                        onClick = { showConcurrencyDialog = true },
                    )
                }
                item { shape ->
                    val hasCache = cacheBytes > 0L
                    SplicedSettingsRow(
                        shape = shape,
                        title = stringResource(R.string.book_settings_offline_cache),
                        icon = XmIcons.Outlined.Storage,
                        tone = SettingsTone.Danger,
                        supporting = if (hasCache) {
                            Formatter.formatShortFileSize(context, cacheBytes)
                        } else {
                            stringResource(R.string.book_settings_cache_count_zero)
                        },
                        enabled = hasCache,
                        onClick = if (hasCache) ({ showClearCacheDialog = true }) else null,
                        trailing = {
                            SettingsPillButton(
                                label = stringResource(R.string.settings_action_clear),
                                danger = true,
                                enabled = hasCache,
                                onClick = { showClearCacheDialog = true },
                            )
                        },
                    )
                }
            }
        }
    }

    if (showAppearance) {
        BookReaderSettingsSheet(
            settings = settings,
            settingsStore = bookManager.readerSettingsStore,
            onUpdate = bookManager::updateReaderSettings,
            onDismiss = { showAppearance = false },
        )
    }

    if (showClearCacheDialog) {
        val sizeText = Formatter.formatShortFileSize(context, cacheBytes)
        XmAlertDialog(
            onDismissRequest = { showClearCacheDialog = false },
            title = { Text(stringResource(R.string.book_settings_cache_clear_title)) },
            text = { Text(stringResource(R.string.book_settings_cache_clear_body, sizeText)) },
            dismissButton = {
                SettingsPillButton(
                    label = stringResource(R.string.action_cancel),
                    onClick = { showClearCacheDialog = false },
                )
            },
            confirmButton = {
                SettingsPillButton(
                    label = stringResource(R.string.action_clear),
                    danger = true,
                    onClick = {
                        showClearCacheDialog = false
                        scope.launch {
                            withContext(Dispatchers.IO) { bookManager.chapterCache.clearAll() }
                            cacheBytes = 0L
                        }
                    },
                )
            },
        )
    }

    if (showAnimDialog) {
        SettingsChoiceDialog(
            title = stringResource(R.string.book_settings_page_anim),
            options = PageAnimMode.entries.map { option ->
                SettingsChoiceOption(
                    value = option,
                    label = stringResource(option.labelRes()),
                    icon = option.icon(),
                )
            },
            selected = settings.pageAnim,
            onSelect = { option -> bookManager.updateReaderSettings { it.withPageMode(option) } },
            onDismiss = { showAnimDialog = false },
        )
    }

    if (showPrefetchDialog) {
        val options = listOf(0, 1, 3, 5, 10, 20)
        SettingsChoiceDialog(
            title = stringResource(R.string.book_settings_prefetch),
            supporting = stringResource(R.string.book_settings_prefetch_hint),
            options = options.map { count ->
                val label = if (count == 0) {
                    stringResource(R.string.book_settings_prefetch_off)
                } else {
                    stringResource(R.string.book_settings_prefetch_count, count)
                }
                SettingsChoiceOption(value = count, label = label)
            },
            selected = settings.prefetchChapterCount,
            tabular = true,
            onSelect = { count -> bookManager.updateReaderSettings { it.copy(prefetchChapterCount = count) } },
            onDismiss = { showPrefetchDialog = false },
        )
    }

    if (showConcurrencyDialog) {
        val options = listOf(1, 2, 4, 6, 8)
        val current = settings.cacheConcurrency.coerceIn(1, 8)
        SettingsChoiceDialog(
            title = stringResource(R.string.book_settings_cache_concurrency),
            supporting = stringResource(R.string.book_settings_concurrency_hint),
            options = options.map { count ->
                SettingsChoiceOption(
                    value = count,
                    label = stringResource(R.string.book_settings_cache_concurrency_value, count),
                )
            },
            selected = current,
            tabular = true,
            onSelect = { count -> bookManager.updateReaderSettings { it.copy(cacheConcurrency = count) } },
            onDismiss = { showConcurrencyDialog = false },
        )
    }
}

@Composable
private fun ReaderLayoutPreviewCard(
    shape: Shape,
    settings: ReaderSettings,
    onAdjust: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val splicedPalette = rememberSettingsSplicedPalette()
    val readerPalette = resolveActivePalette(settings)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        color = splicedPalette.cardSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .quietClickable(role = Role.Button, onClick = onAdjust)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.book_settings_preview_label),
                    fontSize = 12.5.sp,
                    color = scheme.onSurfaceVariant,
                )
                SettingsPillButton(
                    label = stringResource(R.string.book_settings_preview_adjust),
                    onClick = onAdjust,
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .border(
                        width = 1.dp,
                        color = scheme.outlineVariant.copy(alpha = 0.25f),
                        shape = RoundedCornerShape(14.dp),
                    ),
            ) {
                ReaderPageBackground(
                    palette = readerPalette,
                    modifier = Modifier.matchParentSize(),
                )
                val previewSize = settings.fontSizeSp.coerceIn(12f, 24f)
                Text(
                    text = stringResource(R.string.book_settings_preview_sample),
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    color = readerPalette.text,
                    fontSize = previewSize.sp,
                    lineHeight = (previewSize * settings.lineHeightMultiplier).sp,
                    fontWeight = settings.fontWeight.toComposeWeight(),
                    letterSpacing = settings.letterSpacingEm.em,
                )
            }
        }
    }
}
