package io.github.marckuku.listentime.ui.screens

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.marckuku.listentime.R
import io.github.marckuku.listentime.XmApplication
import io.github.marckuku.listentime.core.designsystem.XmAlertDialog
import io.github.marckuku.listentime.core.speech.AlbumGlossary
import io.github.marckuku.listentime.core.speech.ModelDownloadState
import io.github.marckuku.listentime.core.speech.TranscriptManager
import io.github.marckuku.listentime.ui.components.AiRequiredDialog
import io.github.marckuku.listentime.ui.components.AiRequirementReason
import io.github.marckuku.listentime.ui.components.BrowsePage
import io.github.marckuku.listentime.ui.components.EmptyState
import io.github.marckuku.listentime.ui.components.FloatingSheet
import io.github.marckuku.listentime.ui.components.FloatingSheetHeader
import io.github.marckuku.listentime.ui.components.SettingsPillButton
import io.github.marckuku.listentime.ui.components.SettingsTone
import io.github.marckuku.listentime.ui.components.SettingsToneBadge
import io.github.marckuku.listentime.ui.components.SplicedSettingsGroup
import io.github.marckuku.listentime.ui.components.SplicedSettingsRow
import io.github.marckuku.listentime.ui.components.XmSwitch
import io.github.marckuku.listentime.ui.components.aiRequirementReason
import io.github.marckuku.listentime.ui.components.quietClickable
import io.github.marckuku.listentime.ui.components.rememberSettingsSplicedPalette
import io.github.marckuku.listentime.ui.icons.XmIcons

/**
 * 语音转文字 settings card inside 听书设置: offline speech pack download/removal,
 * generated transcript cache cleanup, and entry to all modified album glossaries.
 */
@Composable
internal fun SpeechSettingsSection(
    speech: TranscriptManager,
    onOpenGlossaries: () -> Unit,
) {
    val context = LocalContext.current
    val modelState by speech.models.state.collectAsStateWithLifecycle()
    val autoTranscribe by speech.autoTranscribe.collectAsStateWithLifecycle()
    val aiConfig = speech.aiSettings?.config?.collectAsStateWithLifecycle()?.value
    val aiReason = aiRequirementReason(aiConfig)
    var promptAiReason by remember { mutableStateOf<AiRequirementReason?>(null) }
    val glossaries by speech.glossaries.glossaries.collectAsStateWithLifecycle()
    val modifiedCount = remember(glossaries) { glossaries.values.count { it.entries.isNotEmpty() } }

    var cacheBytes by rememberSaveable { mutableLongStateOf(0L) }
    var cacheCount by rememberSaveable { mutableIntStateOf(0) }
    var showClearCache by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(showClearCache) {
        if (!showClearCache) {
            cacheBytes = speech.store.usedBytes()
            cacheCount = speech.store.count()
        }
    }

    SplicedSettingsGroup(R.string.settings_speech_section) {
        item { shape ->
            SplicedSettingsRow(
                shape = shape,
                title = stringResource(R.string.settings_speech_auto_transcribe),
                icon = XmIcons.Outlined.AutoAwesome,
                tone = SettingsTone.Book,
                supporting = stringResource(R.string.settings_speech_auto_transcribe_hint),
                checked = autoTranscribe,
                onClick = { speech.setAutoTranscribe(!autoTranscribe) },
                trailing = { XmSwitch(checked = autoTranscribe, onCheckedChange = null) },
            )
        }
        if (speech.aiClient != null) {
            item { shape ->
                val autoRefine = aiReason == null && aiConfig?.asrRefineAutoEnabled == true
                SplicedSettingsRow(
                    shape = shape,
                    title = stringResource(R.string.ai_asr_auto_title),
                    icon = XmIcons.Outlined.Lyrics,
                    tone = SettingsTone.Listen,
                    supporting = stringResource(R.string.ai_asr_auto_hint),
                    checked = autoRefine,
                    onClick = {
                        if (aiReason != null) {
                            promptAiReason = aiReason
                        } else {
                            speech.aiSettings?.update { it.copy(asrRefineAutoEnabled = !it.asrRefineAutoEnabled) }
                        }
                    },
                    trailing = { XmSwitch(checked = autoRefine, onCheckedChange = null) },
                )
            }
        }
        item { shape ->
            SpeechPackStatusSplicedItem(
                shape = shape,
                modelState = modelState,
                packSizeLabel = Formatter.formatShortFileSize(context, speech.models.packSizeBytes),
                onDownload = { speech.models.startDownload() },
                onCancel = { speech.models.cancelDownload() },
                onDelete = { speech.deleteModel() },
            )
        }
        item { shape ->
            SplicedSettingsRow(
                shape = shape,
                title = stringResource(R.string.settings_speech_glossaries),
                icon = XmIcons.Outlined.MenuBook,
                tone = SettingsTone.Neutral,
                supporting = stringResource(R.string.settings_speech_glossaries_hint),
                endValue = if (modifiedCount > 0) {
                    stringResource(R.string.settings_speech_glossary_summary_short, modifiedCount)
                } else {
                    stringResource(R.string.settings_speech_cache_empty)
                },
                showChevron = true,
                onClick = onOpenGlossaries,
            )
        }
        item { shape ->
            val cacheSummary = if (cacheCount > 0) {
                stringResource(
                    R.string.settings_speech_cache_summary,
                    cacheCount,
                    Formatter.formatShortFileSize(context, cacheBytes),
                )
            } else {
                stringResource(R.string.settings_speech_cache_empty)
            }
            SplicedSettingsRow(
                shape = shape,
                title = stringResource(R.string.settings_speech_cache),
                icon = XmIcons.Outlined.Lyrics,
                tone = SettingsTone.Danger,
                supporting = cacheSummary,
                enabled = cacheCount > 0,
                onClick = if (cacheCount > 0) ({ showClearCache = true }) else null,
                trailing = {
                    SettingsPillButton(
                        label = stringResource(R.string.settings_action_clear),
                        danger = true,
                        enabled = cacheCount > 0,
                        onClick = { showClearCache = true },
                    )
                },
            )
        }
    }

    if (showClearCache) {
        XmAlertDialog(
            onDismissRequest = { showClearCache = false },
            title = { Text(stringResource(R.string.settings_speech_cache)) },
            text = {
                Text(
                    stringResource(
                        R.string.settings_speech_cache_summary,
                        cacheCount,
                        Formatter.formatShortFileSize(context, cacheBytes),
                    ),
                )
            },
            dismissButton = {
                SettingsPillButton(
                    label = stringResource(R.string.action_cancel),
                    onClick = { showClearCache = false },
                )
            },
            confirmButton = {
                SettingsPillButton(
                    label = stringResource(R.string.action_clear),
                    danger = true,
                    onClick = {
                        speech.clearAllTranscripts()
                        cacheBytes = 0L
                        cacheCount = 0
                        showClearCache = false
                    },
                )
            },
        )
    }
    promptAiReason?.let { reason ->
        AiRequiredDialog(
            reason = reason,
            featureName = stringResource(R.string.ai_asr_auto_title),
            onDismiss = { promptAiReason = null },
        )
    }
}

@Composable
internal fun SpeechPackStatusSplicedItem(
    shape: Shape,
    modelState: ModelDownloadState,
    packSizeLabel: String,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val palette = rememberSettingsSplicedPalette()

    when (modelState) {
        ModelDownloadState.NotInstalled -> SplicedSettingsRow(
            shape = shape,
            title = stringResource(R.string.settings_speech_pack),
            icon = XmIcons.Outlined.Download,
            tone = SettingsTone.Listen,
            supporting = stringResource(R.string.settings_speech_pack_not_installed, packSizeLabel),
            onClick = onDownload,
            trailing = {
                SettingsPillButton(
                    label = stringResource(R.string.settings_action_download),
                    onClick = onDownload,
                )
            },
        )
        is ModelDownloadState.Downloading -> {
            val pct = (modelState.progress * 100f).toInt().coerceIn(0, 100)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = shape,
                color = palette.cardSurface,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .quietClickable(role = Role.Button, onClick = onCancel)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        SettingsToneBadge(icon = XmIcons.Outlined.Downloading, tone = SettingsTone.Listen)
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.settings_speech_pack),
                                fontSize = 15.sp,
                                lineHeight = 20.sp,
                                fontWeight = FontWeight.Medium,
                                color = scheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = stringResource(
                                    R.string.transcript_speech_downloading,
                                    Formatter.formatShortFileSize(context, modelState.downloadedBytes),
                                    Formatter.formatShortFileSize(context, modelState.totalBytes),
                                ),
                                fontSize = 12.5.sp,
                                lineHeight = 17.sp,
                                color = scheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        SettingsPillButton(
                            label = stringResource(R.string.action_cancel),
                            neutral = true,
                            onClick = onCancel,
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
                                text = stringResource(R.string.settings_speech_pack_downloading, pct),
                                fontSize = 11.5.sp,
                                color = scheme.onSurfaceVariant,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(CircleShape)
                                .background(palette.softSurface),
                        ) {
                            val fraction = modelState.progress.coerceIn(0f, 1f)
                            if (fraction > 0f) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .fillMaxWidth(fraction.coerceAtLeast(0.02f))
                                        .clip(CircleShape)
                                        .background(scheme.primary),
                                )
                            }
                        }
                    }
                }
            }
        }
        is ModelDownloadState.Ready -> SplicedSettingsRow(
            shape = shape,
            title = stringResource(R.string.settings_speech_pack),
            icon = XmIcons.Outlined.DownloadDone,
            tone = SettingsTone.Listen,
            supporting = stringResource(
                R.string.settings_speech_pack_ready,
                Formatter.formatShortFileSize(context, modelState.sizeBytes),
            ),
            trailing = {
                SettingsPillButton(
                    label = stringResource(R.string.settings_speech_pack_delete),
                    neutral = true,
                    onClick = onDelete,
                )
            },
        )
        is ModelDownloadState.Failed -> SplicedSettingsRow(
            shape = shape,
            title = stringResource(R.string.settings_speech_pack),
            icon = XmIcons.Outlined.ErrorOutline,
            tone = SettingsTone.Danger,
            supporting = stringResource(modelErrorString(modelState.error)),
            onClick = onDownload,
            trailing = {
                SettingsPillButton(
                    label = stringResource(R.string.settings_action_retry),
                    onClick = onDownload,
                )
            },
        )
    }
}

/**
 * 专辑角色词表管理: lists every album that has modified glossary settings and lets the listener
 * inspect, edit, add/remove terms, or clear any album directly from settings.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SpeechGlossariesPage(
    speech: TranscriptManager,
    onBack: () -> Unit,
) {
    val glossaries by speech.glossaries.glossaries.collectAsStateWithLifecycle()
    val albums = remember(glossaries) {
        glossaries.values
            .filter { it.entries.isNotEmpty() }
            .sortedByDescending { it.updatedAtMs }
    }
    var editingAlbumId by rememberSaveable { mutableStateOf<String?>(null) }

    BrowsePage(stringResource(R.string.settings_speech_glossaries), onBack) {
        if (albums.isEmpty()) {
            EmptyState(
                text = stringResource(R.string.settings_speech_glossaries_empty),
                detail = stringResource(R.string.settings_speech_glossaries_empty_page),
                icon = XmIcons.Outlined.Edit,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            SettingsPage {
                SplicedSettingsGroup {
                    albums.forEach { glossary ->
                        val title = glossary.albumTitle.ifBlank {
                            stringResource(R.string.settings_speech_glossary_album_fallback, glossary.albumId)
                        }
                        val preview = glossary.entries.take(4).joinToString(" · ") { it.term }
                        val countLabel = stringResource(R.string.settings_speech_glossary_terms_count, glossary.entries.size)
                        val summary = if (preview.isNotEmpty()) "$countLabel · $preview" else countLabel
                        item { shape ->
                            SplicedSettingsRow(
                                shape = shape,
                                title = title,
                                icon = XmIcons.Outlined.Album,
                                tone = SettingsTone.Neutral,
                                supporting = summary,
                                showChevron = true,
                                onClick = { editingAlbumId = glossary.albumId },
                            )
                        }
                    }
                }
            }
        }
    }

    val selectedId = editingAlbumId
    val selectedAlbum: AlbumGlossary? = selectedId?.let { glossaries[it] }
    if (selectedId != null && selectedAlbum != null) {
        val sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        )
        val title = selectedAlbum.albumTitle.ifBlank {
            stringResource(R.string.settings_speech_glossary_album_fallback, selectedAlbum.albumId)
        }
        var confirmClear by remember(selectedAlbum.albumId) { mutableStateOf(false) }
        FloatingSheet(
            onDismiss = { editingAlbumId = null },
            sheetState = sheetState,
            scrollable = false,
        ) { dismiss ->
            FloatingSheetHeader(
                title = title,
                supporting = stringResource(R.string.settings_speech_glossary_terms_count, selectedAlbum.entries.size),
                action = {
                    if (selectedAlbum.entries.isNotEmpty()) {
                        GlossaryClearIconButton {
                            if (selectedAlbum.entries.size >= 5) {
                                confirmClear = true
                            } else {
                                speech.glossaries.clearAlbum(selectedAlbum.albumId)
                            }
                        }
                    }
                },
                onDismiss = dismiss,
            )
            val context = LocalContext.current
            val app = context.applicationContext as? XmApplication
            val aiConfig = speech.aiSettings?.config?.collectAsStateWithLifecycle()?.value
            val aiReason = aiRequirementReason(aiConfig)
            val aiReady = aiReason == null && speech.aiClient != null
            var promptExtractReason by remember { mutableStateOf<AiRequirementReason?>(null) }
            val extractStates by speech.glossaryExtractStates.collectAsStateWithLifecycle()
            val extractState = extractStates[selectedAlbum.albumId] ?: io.github.marckuku.listentime.core.speech.GlossaryExtractState.Idle
            AlbumGlossaryEditor(
                albumId = selectedAlbum.albumId,
                albumTitle = selectedAlbum.albumTitle,
                entries = selectedAlbum.entries,
                store = speech.glossaries,
                extractState = extractState,
                onStartExtract = if (selectedAlbum.albumId.isNotBlank() && speech.aiClient != null) ({ includeImages ->
                    speech.startExtractGlossaryFromAlbum(
                        albumId = selectedAlbum.albumId,
                        albumTitle = selectedAlbum.albumTitle,
                        albumIntro = null,
                        includeImages = includeImages,
                        fetchRichIntro = {
                            runCatching { app?.album?.introduction(selectedAlbum.albumId, app.accounts.primaryCredentials()) }.getOrNull()
                        },
                    )
                }) else null,
                onRequireAiForExtract = if (!aiReady && selectedAlbum.albumId.isNotBlank()) ({
                    promptExtractReason = aiReason ?: AiRequirementReason.Unconfigured
                }) else null,
            )
            promptExtractReason?.let { reason ->
                AiRequiredDialog(
                    reason = reason,
                    featureName = stringResource(R.string.ai_glossary_extract_action),
                    onDismiss = { promptExtractReason = null },
                    onBeforeNavigate = { editingAlbumId = null },
                )
            }
        }
        if (confirmClear) {
            GlossaryClearConfirmDialog(
                count = selectedAlbum.entries.size,
                onDismiss = { confirmClear = false },
                onConfirm = {
                    confirmClear = false
                    speech.glossaries.clearAlbum(selectedAlbum.albumId)
                },
            )
        }
    } else if (selectedId != null) {
        // Close the sheet cleanly once the last term in the album is cleared.
        LaunchedEffect(selectedId) { editingAlbumId = null }
    }
}
