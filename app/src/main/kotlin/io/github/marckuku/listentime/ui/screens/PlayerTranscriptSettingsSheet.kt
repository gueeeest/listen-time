package io.github.marckuku.listentime.ui.screens

import android.text.format.Formatter
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.marckuku.listentime.R
import io.github.marckuku.listentime.XmApplication
import io.github.marckuku.listentime.core.designsystem.XmAlertDialog
import io.github.marckuku.listentime.core.speech.AlbumGlossaryStore
import io.github.marckuku.listentime.core.speech.EpisodeTranscriptionState
import io.github.marckuku.listentime.core.speech.GlossaryEntry
import io.github.marckuku.listentime.core.speech.GlossaryExtractState
import io.github.marckuku.listentime.core.speech.GlossaryPronoun
import io.github.marckuku.listentime.core.speech.ModelDownloadState
import io.github.marckuku.listentime.core.speech.ModelError
import io.github.marckuku.listentime.core.speech.TranscriptManager
import io.github.marckuku.listentime.core.speech.TranscriptRefineState
import io.github.marckuku.listentime.ui.components.AiRequiredDialog
import io.github.marckuku.listentime.ui.components.AiRequirementReason
import io.github.marckuku.listentime.ui.components.DefaultClickDebounceMs
import io.github.marckuku.listentime.ui.components.FloatingSheet
import io.github.marckuku.listentime.ui.components.FloatingSheetHeader
import io.github.marckuku.listentime.ui.components.SettingsPillButton
import io.github.marckuku.listentime.ui.components.SettingsTone
import io.github.marckuku.listentime.ui.components.SettingsToneBadge
import io.github.marckuku.listentime.ui.components.SheetDismissButton
import io.github.marckuku.listentime.ui.components.SheetPresets
import io.github.marckuku.listentime.ui.components.SplicedSettingsRow
import io.github.marckuku.listentime.ui.components.XmMenu
import io.github.marckuku.listentime.ui.components.XmMenuItem
import io.github.marckuku.listentime.ui.components.XmSwitch
import io.github.marckuku.listentime.ui.components.XmTextField
import io.github.marckuku.listentime.ui.components.aiRequirementReason
import io.github.marckuku.listentime.ui.components.quietClickable
import io.github.marckuku.listentime.ui.components.rememberAnimationsEnabled
import io.github.marckuku.listentime.ui.components.rememberSettingsSplicedPalette
import io.github.marckuku.listentime.ui.components.sheetRaisedSurfaceColor
import io.github.marckuku.listentime.ui.components.softPanelEdges
import io.github.marckuku.listentime.ui.components.softVerticalScroll
import io.github.marckuku.listentime.ui.components.splicedItemShape
import io.github.marckuku.listentime.ui.icons.XmIcons

private const val SummaryPreviewLimit = 6

/**
 * Top-right settings sheet for the transcript page.
 * Keeps the main sheet compact with a glossary summary card + M3E spliced action rows, and replaces in-place
 * with a bounded two-column glossary manager when the user taps into the album glossary.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerTranscriptSettingsSheet(
    albumId: String,
    albumTitle: String,
    episodeTitle: String = "",
    albumIntro: String? = null,
    trackId: String,
    hasOfficialTranscript: Boolean,
    preferGenerated: Boolean,
    onPreferGenerated: (Boolean) -> Unit,
    onPreferRefined: (Boolean) -> Unit = {},
    speech: TranscriptManager,
    onTranscribe: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    var showGlossaryManager by rememberSaveable(albumId) { mutableStateOf(false) }
    var confirmClearGlossary by remember(albumId) { mutableStateOf(false) }

    val glossaries by speech.glossaries.glossaries.collectAsStateWithLifecycle()
    val modelState by speech.models.state.collectAsStateWithLifecycle()
    val autoTranscribe by speech.autoTranscribe.collectAsStateWithLifecycle()
    val states by speech.states.collectAsStateWithLifecycle()
    val episodeState = states[trackId] ?: EpisodeTranscriptionState.Idle
    val refineStates by speech.refiningStates.collectAsStateWithLifecycle()
    val refineState = refineStates[trackId] ?: TranscriptRefineState.Idle
    val extractStates by speech.glossaryExtractStates.collectAsStateWithLifecycle()
    val extractState = extractStates[albumId] ?: GlossaryExtractState.Idle
    val aiConfig = speech.aiSettings?.config?.collectAsStateWithLifecycle()?.value
    val aiReason = aiRequirementReason(aiConfig)
    val aiReady = aiReason == null && speech.aiClient != null
    var aiPrompt by remember { mutableStateOf<Pair<AiRequirementReason, String>?>(null) }
    val extractFeatureName = stringResource(R.string.ai_glossary_extract_action)
    val autoRefineFeatureName = stringResource(R.string.ai_asr_auto_title)
    val refineFeatureName = stringResource(R.string.ai_asr_refine_now)
    val entries = glossaries[albumId]?.entries.orEmpty()
    val context = LocalContext.current
    val app = context.applicationContext as? XmApplication

    val isRunning = episodeState is EpisodeTranscriptionState.Running
    val waitingForAudio = (episodeState as? EpisodeTranscriptionState.Running)?.waitingForAudio == true
    val canRefineNow = !isRunning || waitingForAudio
    val isRefining = refineState is TranscriptRefineState.Running
    val hasGenerated = when (episodeState) {
        is EpisodeTranscriptionState.Ready -> episodeState.transcript.cues.isNotEmpty()
        is EpisodeTranscriptionState.Running -> episodeState.cues.isNotEmpty()
        else -> false
    }
    val hasRefined = when (episodeState) {
        is EpisodeTranscriptionState.Ready -> episodeState.transcript.refinedCues.isNotEmpty()
        is EpisodeTranscriptionState.Running -> episodeState.refinedCues.isNotEmpty()
        else -> false
    }

    val startExtract: ((Boolean) -> Unit)? = if (albumId.isNotBlank() && speech.aiClient != null) ({ includeImages ->
        speech.startExtractGlossaryFromAlbum(
            albumId = albumId,
            albumTitle = albumTitle,
            albumIntro = albumIntro,
            includeImages = includeImages,
            fetchRichIntro = {
                runCatching { app?.album?.introduction(albumId, app.accounts.primaryCredentials()) }.getOrNull()
            },
        )
    }) else null
    val requireAiForExtract: (() -> Unit)? = if (!aiReady && albumId.isNotBlank()) ({
        aiPrompt = (aiReason ?: AiRequirementReason.Unconfigured) to extractFeatureName
    }) else null

    val motion = MaterialTheme.motionScheme
    val animated = rememberAnimationsEnabled()

    FloatingSheet(
        onDismiss = onDismiss,
        sheetState = sheetState,
        scrollable = false,
        verticalSpacing = 0.dp,
    ) { dismiss ->
        AnimatedContent(
            targetState = showGlossaryManager,
            modifier = Modifier.fillMaxWidth(),
            transitionSpec = {
                if (!animated) {
                    (EnterTransition.None togetherWith ExitTransition.None) using
                        SizeTransform(clip = true) { _, _ -> snap() }
                } else {
                    val forward = targetState
                    val enter = slideInHorizontally(motion.defaultSpatialSpec()) { width ->
                        if (forward) width / 3 else -width / 4
                    } + fadeIn(motion.defaultEffectsSpec())
                    val exit = slideOutHorizontally(motion.defaultSpatialSpec()) { width ->
                        if (forward) -width / 4 else width / 3
                    } + fadeOut(motion.fastEffectsSpec())
                    (enter togetherWith exit) using
                        SizeTransform(clip = true) { _, _ -> motion.defaultSpatialSpec() }
                }
            },
            label = "transcriptSettingsSheetView",
        ) { inGlossaryManager ->
            if (inGlossaryManager) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    GlossaryManagerHeader(
                        count = entries.size,
                        albumTitle = albumTitle,
                        onBack = { showGlossaryManager = false },
                        onClear = if (entries.isNotEmpty()) ({
                            if (entries.size >= 5) confirmClearGlossary = true else speech.glossaries.clearAlbum(albumId)
                        }) else null,
                        onDismiss = dismiss,
                    )
                    AlbumGlossaryEditor(
                        albumId = albumId,
                        albumTitle = albumTitle,
                        entries = entries,
                        store = speech.glossaries,
                        extractState = extractState,
                        onStartExtract = startExtract,
                        onRequireAiForExtract = requireAiForExtract,
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .softVerticalScroll(panel = true),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    FloatingSheetHeader(
                        title = stringResource(R.string.player_transcript_settings),
                        supporting = albumTitle.takeIf { it.isNotBlank() },
                        onDismiss = dismiss,
                    )

                    AlbumGlossarySummaryCard(
                        entries = entries,
                        extractState = extractState,
                        onStartExtract = startExtract,
                        onRequireAiForExtract = requireAiForExtract,
                        onOpenManager = { showGlossaryManager = true },
                    )

                    if (hasOfficialTranscript && (hasGenerated || isRunning)) {
                        SheetPresets(
                            options = listOf(false, true),
                            selected = preferGenerated,
                            label = { generated ->
                                stringResource(
                                    if (generated) R.string.transcript_speech_use_generated else R.string.transcript_speech_use_official,
                                )
                            },
                            onSelect = onPreferGenerated,
                        )
                    }

                    val rows = mutableListOf<@Composable (Shape) -> Unit>()

                    rows += { shape ->
                        if (isRunning) {
                            SplicedSettingsRow(
                                shape = shape,
                                title = stringResource(R.string.transcript_speech_cancel),
                                icon = XmIcons.Outlined.Cancel,
                                tone = SettingsTone.Danger,
                                onClick = { speech.cancel(trackId) },
                            )
                        } else {
                            SplicedSettingsRow(
                                shape = shape,
                                title = stringResource(
                                    if (hasGenerated) R.string.transcript_speech_retry else R.string.transcript_speech_start,
                                ),
                                icon = XmIcons.Outlined.AutoAwesome,
                                tone = SettingsTone.Listen,
                                showChevron = true,
                                debounceMs = DefaultClickDebounceMs,
                                onClick = {
                                    onPreferGenerated(true)
                                    if (modelState is ModelDownloadState.Ready) {
                                        onTranscribe()
                                        onDismiss()
                                    } else if (modelState !is ModelDownloadState.Downloading) {
                                        speech.models.startDownload()
                                    }
                                },
                            )
                        }
                    }

                    if (hasGenerated) {
                        rows += { shape ->
                            SplicedSettingsRow(
                                shape = shape,
                                title = stringResource(R.string.transcript_speech_delete),
                                icon = XmIcons.Outlined.Delete,
                                tone = SettingsTone.Danger,
                                enabled = !isRunning,
                                debounceMs = DefaultClickDebounceMs,
                                onClick = {
                                    speech.deleteTranscript(trackId)
                                    if (hasOfficialTranscript) onPreferGenerated(false)
                                },
                            )
                        }
                    }

                    rows += { shape ->
                        SplicedSettingsRow(
                            shape = shape,
                            title = stringResource(R.string.settings_speech_auto_transcribe),
                            icon = XmIcons.Outlined.Sync,
                            tone = SettingsTone.Neutral,
                            supporting = stringResource(R.string.settings_speech_auto_transcribe_hint),
                            supportingMaxLines = 1,
                            checked = autoTranscribe,
                            onClick = { speech.setAutoTranscribe(!autoTranscribe) },
                            trailing = { XmSwitch(checked = autoTranscribe, onCheckedChange = null) },
                        )
                    }

                    if (speech.aiClient != null) {
                        val autoRefine = aiReady && aiConfig?.asrRefineAutoEnabled == true
                        val refineRunning = refineState as? TranscriptRefineState.Running
                        val refineFailed = refineState as? TranscriptRefineState.Failed
                        val refinedCueCount = when (episodeState) {
                            is EpisodeTranscriptionState.Ready -> episodeState.transcript.refinedCues.size
                            is EpisodeTranscriptionState.Running -> episodeState.refinedCues.size
                            else -> 0
                        }
                        val refineSupporting = when {
                            refineRunning != null && refineRunning.refinedCues > 0 && refineRunning.totalCues > 0 -> stringResource(
                                R.string.ai_asr_refining_progress,
                                refineRunning.refinedCues,
                                refineRunning.totalCues,
                            )
                            refineRunning != null -> stringResource(R.string.ai_asr_refining)
                            refineFailed != null -> refineFailed.message?.takeIf { it.isNotBlank() }?.let {
                                stringResource(R.string.ai_asr_refine_failed_detail, it)
                            } ?: stringResource(R.string.ai_asr_refine_failed)
                            refinedCueCount > 0 -> stringResource(R.string.ai_asr_refine_done, refinedCueCount)
                            else -> stringResource(R.string.ai_asr_refine_now_hint)
                        }

                        rows += { shape ->
                            SplicedSettingsRow(
                                shape = shape,
                                title = stringResource(R.string.ai_asr_auto_title),
                                icon = XmIcons.Outlined.AutoAwesome,
                                tone = SettingsTone.Book,
                                supporting = stringResource(R.string.ai_asr_auto_hint),
                                supportingMaxLines = 1,
                                checked = autoRefine,
                                onClick = {
                                    if (!aiReady) {
                                        aiPrompt = (aiReason ?: AiRequirementReason.Unconfigured) to autoRefineFeatureName
                                        return@SplicedSettingsRow
                                    }
                                    val nextEnabled = !autoRefine
                                    speech.aiSettings?.update { it.copy(asrRefineAutoEnabled = nextEnabled) }
                                    if (nextEnabled && hasGenerated && !hasRefined && canRefineNow && !isRefining) {
                                        onPreferGenerated(true)
                                        onPreferRefined(true)
                                        speech.refineEpisode(
                                            albumId = albumId,
                                            albumTitle = albumTitle,
                                            trackId = trackId,
                                            episodeTitle = episodeTitle,
                                            albumIntro = albumIntro,
                                            resetExisting = false,
                                        )
                                    }
                                },
                                trailing = { XmSwitch(checked = autoRefine, onCheckedChange = null) },
                            )
                        }

                        if (hasGenerated) {
                            rows += { shape ->
                                val refineRowEnabled = !aiReady || canRefineNow || isRefining
                                if (isRefining) {
                                    SplicedSettingsRow(
                                        shape = shape,
                                        title = stringResource(R.string.ai_asr_cancel_refine),
                                        icon = XmIcons.Outlined.Cancel,
                                        tone = SettingsTone.Danger,
                                        supporting = refineSupporting,
                                        supportingMaxLines = 1,
                                        debounceMs = DefaultClickDebounceMs,
                                        onClick = { speech.cancelRefine(trackId) },
                                    )
                                } else {
                                    SplicedSettingsRow(
                                        shape = shape,
                                        title = stringResource(
                                            if (hasRefined) R.string.ai_asr_refine_again else R.string.ai_asr_refine_now,
                                        ),
                                        icon = XmIcons.Outlined.Refresh,
                                        tone = SettingsTone.Book,
                                        supporting = refineSupporting,
                                        supportingMaxLines = 1,
                                        enabled = refineRowEnabled,
                                        showChevron = true,
                                        debounceMs = DefaultClickDebounceMs,
                                        onClick = {
                                            if (!aiReady) {
                                                aiPrompt = (aiReason ?: AiRequirementReason.Unconfigured) to refineFeatureName
                                                return@SplicedSettingsRow
                                            }
                                            onPreferGenerated(true)
                                            onPreferRefined(true)
                                            speech.refineEpisode(
                                                albumId = albumId,
                                                albumTitle = albumTitle,
                                                trackId = trackId,
                                                episodeTitle = episodeTitle,
                                                albumIntro = albumIntro,
                                                resetExisting = true,
                                            )
                                            onDismiss()
                                        },
                                    )
                                }
                            }
                        }
                    }

                    rows += { shape ->
                        SpeechPackStatusSplicedItem(
                            shape = shape,
                            modelState = modelState,
                            packSizeLabel = Formatter.formatShortFileSize(context, speech.models.packSizeBytes),
                            onDownload = { speech.models.startDownload() },
                            onCancel = { speech.models.cancelDownload() },
                            onDelete = { speech.deleteModel() },
                        )
                    }

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(2.5.dp),
                    ) {
                        val total = rows.size
                        rows.forEachIndexed { index, rowBlock ->
                            rowBlock(splicedItemShape(index, total))
                        }
                    }
                }
            }
        }
    }

    if (confirmClearGlossary) {
        GlossaryClearConfirmDialog(
            count = entries.size,
            onDismiss = { confirmClearGlossary = false },
            onConfirm = {
                confirmClearGlossary = false
                speech.glossaries.clearAlbum(albumId)
            },
        )
    }
    aiPrompt?.let { (reason, feature) ->
        AiRequiredDialog(
            reason = reason,
            featureName = feature,
            onDismiss = { aiPrompt = null },
            onBeforeNavigate = onDismiss,
        )
    }
}

@Composable
private fun GlossaryManagerHeader(
    count: Int,
    albumTitle: String,
    onBack: () -> Unit,
    onClear: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val palette = rememberSettingsSplicedPalette()
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(palette.softSurface)
                .quietClickable(role = Role.Button, onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = XmIcons.Outlined.ArrowBack,
                contentDescription = stringResource(R.string.action_back),
                modifier = Modifier.size(18.dp),
                tint = scheme.onSurface,
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = stringResource(R.string.transcript_glossary_title),
                    modifier = Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (count > 0) {
                    Text(
                        text = count.toString(),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum",
                        ),
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(palette.softSurface)
                            .padding(horizontal = 7.dp, vertical = 1.dp),
                    )
                }
            }
            if (albumTitle.isNotBlank()) {
                Text(
                    text = albumTitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (onClear != null) {
            GlossaryClearIconButton(onClick = onClear)
        }
        SheetDismissButton(onClick = onDismiss)
    }
}

@Composable
internal fun GlossaryClearIconButton(onClick: () -> Unit) {
    val palette = rememberSettingsSplicedPalette()
    val scheme = MaterialTheme.colorScheme
    val clearLabel = stringResource(R.string.transcript_glossary_clear_album)
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(palette.softSurface)
            .quietClickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = clearLabel },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = XmIcons.Outlined.Delete,
            contentDescription = null,
            tint = scheme.onSurfaceVariant,
            modifier = Modifier.size(17.dp),
        )
    }
}

@Composable
internal fun GlossaryClearConfirmDialog(
    count: Int,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    XmAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.transcript_glossary_clear_album)) },
        text = { Text(stringResource(R.string.transcript_glossary_clear_confirm, count)) },
        dismissButton = {
            SettingsPillButton(
                label = stringResource(R.string.action_cancel),
                neutral = true,
                onClick = onDismiss,
            )
        },
        confirmButton = {
            SettingsPillButton(
                label = stringResource(R.string.downloads_delete),
                danger = true,
                onClick = onConfirm,
            )
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AlbumGlossarySummaryCard(
    entries: List<GlossaryEntry>,
    extractState: GlossaryExtractState,
    onStartExtract: ((Boolean) -> Unit)?,
    onRequireAiForExtract: (() -> Unit)? = null,
    onOpenManager: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val palette = rememberSettingsSplicedPalette()

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = palette.cardSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .quietClickable(role = Role.Button, onClick = onOpenManager)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SettingsToneBadge(icon = XmIcons.Outlined.Person, tone = SettingsTone.Listen)
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.transcript_glossary_title),
                            fontSize = 15.sp,
                            lineHeight = 20.sp,
                            fontWeight = FontWeight.Medium,
                            color = scheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (entries.isNotEmpty()) {
                            Text(
                                text = entries.size.toString(),
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                                color = scheme.onSurfaceVariant,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(palette.softSurface)
                                    .padding(horizontal = 6.dp, vertical = 1.dp),
                            )
                        }
                    }
                    val statusLine = extractStatusText(extractState)
                    when {
                        statusLine != null -> Text(
                            text = statusLine.first,
                            fontSize = 12.5.sp,
                            lineHeight = 17.sp,
                            color = if (statusLine.second) scheme.error else scheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        entries.isEmpty() -> Text(
                            text = stringResource(R.string.transcript_glossary_empty),
                            fontSize = 12.5.sp,
                            lineHeight = 17.sp,
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (onStartExtract != null || onRequireAiForExtract != null) {
                    GlossaryExtractButton(
                        extractState = extractState,
                        onStartExtract = onStartExtract ?: {},
                        onRequireAi = onRequireAiForExtract,
                    )
                } else {
                    Icon(
                        imageVector = XmIcons.Outlined.ChevronRight,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = scheme.onSurfaceVariant,
                    )
                }
            }

            if (entries.isNotEmpty()) {
                val previewEntries = remember(entries) {
                    entries.sortedByDescending { it.protagonist }.take(SummaryPreviewLimit)
                }
                val previewChipHeight = 28.dp
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    previewEntries.forEach { entry ->
                        val dotColor = pronounAccentColor(entry.pronoun, palette)
                        Row(
                            modifier = Modifier
                                .height(previewChipHeight)
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (entry.protagonist) scheme.primaryContainer.copy(alpha = 0.5f)
                                    else palette.softSurface,
                                )
                                .padding(horizontal = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (entry.protagonist) {
                                Icon(
                                    imageVector = XmIcons.Filled.Star,
                                    contentDescription = null,
                                    tint = scheme.primary,
                                    modifier = Modifier.size(11.dp),
                                )
                            } else if (dotColor != null) {
                                Box(
                                    Modifier
                                        .size(5.dp)
                                        .clip(CircleShape)
                                        .background(dotColor),
                                )
                            }
                            Text(
                                text = entry.term,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontSize = 12.5.sp,
                                    lineHeight = 16.sp,
                                    fontWeight = if (entry.protagonist) FontWeight.Medium else FontWeight.Normal,
                                ),
                                color = if (entry.protagonist) scheme.onPrimaryContainer else scheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Row(
                        modifier = Modifier
                            .height(previewChipHeight)
                            .clip(RoundedCornerShape(8.dp))
                            .background(scheme.primaryContainer.copy(alpha = 0.72f))
                            .padding(start = 9.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = if (entries.size > SummaryPreviewLimit) {
                                stringResource(R.string.transcript_glossary_manage_all, entries.size)
                            } else {
                                stringResource(R.string.transcript_glossary_manage)
                            },
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontSize = 12.5.sp,
                                lineHeight = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFeatureSettings = "tnum",
                            ),
                            color = scheme.onPrimaryContainer,
                            maxLines = 1,
                        )
                        Icon(
                            imageVector = XmIcons.Outlined.ChevronRight,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = scheme.onPrimaryContainer,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GlossaryExtractButton(
    extractState: GlossaryExtractState,
    onStartExtract: (includeImages: Boolean) -> Unit,
    onRequireAi: (() -> Unit)? = null,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    if (extractState is GlossaryExtractState.Running) {
        Row(
            modifier = Modifier
                .clip(CircleShape)
                .background(scheme.primaryContainer.copy(alpha = 0.7f))
                .heightIn(min = 32.dp)
                .padding(horizontal = 11.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(13.dp),
                strokeWidth = 2.dp,
                color = scheme.onPrimaryContainer,
            )
            Text(
                text = stringResource(R.string.ai_glossary_extracting),
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onPrimaryContainer,
                maxLines = 1,
            )
        }
    } else {
        Box {
            SettingsPillButton(
                label = stringResource(R.string.ai_glossary_extract_action),
                trailingIcon = if (onRequireAi == null) XmIcons.Filled.ArrowDropDown else null,
                onClick = {
                    if (onRequireAi != null) {
                        onRequireAi()
                    } else {
                        menuExpanded = true
                    }
                },
            )
            XmMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
            ) {
                XmMenuItem(
                    text = stringResource(R.string.ai_glossary_extract_text_only),
                    icon = XmIcons.Outlined.Description,
                    index = 0,
                    count = 2,
                    onClick = {
                        menuExpanded = false
                        onStartExtract(false)
                    },
                )
                XmMenuItem(
                    text = stringResource(R.string.ai_glossary_extract_with_images),
                    icon = XmIcons.Outlined.ViewCarousel,
                    index = 1,
                    count = 2,
                    onClick = {
                        menuExpanded = false
                        onStartExtract(true)
                    },
                )
            }
        }
    }
}

/**
 * Reusable editor for one album's proper-noun glossary, shared by the player's transcript settings sheet
 * and the global album glossaries screen inside audiobook settings.
 * Renders an aligned add bar, a balanced section + extract header, and a bounded two-column grid with
 * high-weight protagonists pinned cleanly at the top.
 */
@Composable
internal fun AlbumGlossaryEditor(
    albumId: String,
    albumTitle: String,
    entries: List<GlossaryEntry>,
    store: AlbumGlossaryStore,
    extractState: GlossaryExtractState = GlossaryExtractState.Idle,
    onStartExtract: ((includeImages: Boolean) -> Unit)? = null,
    onRequireAiForExtract: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val palette = rememberSettingsSplicedPalette()
    val cardBg = sheetRaisedSurfaceColor()
    var input by remember(albumId) { mutableStateOf("") }
    var editingEntry by remember(albumId) { mutableStateOf<GlossaryEntry?>(null) }

    val protagonists = remember(entries) { entries.filter { it.protagonist } }
    val others = remember(entries) { entries.filterNot { it.protagonist } }
    val protagonistPairs = remember(protagonists) { protagonists.chunked(2) }
    val otherPairs = remember(others) { others.chunked(2) }
    val listState = rememberLazyListState()

    fun submit() {
        if (input.isBlank()) return
        store.addTerms(albumId, albumTitle, input)
        input = ""
    }

    val statusLine = extractStatusText(extractState)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Equal-height add input bar.
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            XmTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                placeholder = stringResource(R.string.transcript_glossary_input_placeholder),
                imeAction = ImeAction.Done,
                onImeAction = ::submit,
            )
            val canSubmit = input.isNotBlank()
            Box(
                modifier = Modifier
                    .height(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (canSubmit) scheme.primary else palette.softSurface)
                    .quietClickable(enabled = canSubmit, role = Role.Button, onClick = ::submit)
                    .padding(horizontal = 18.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.transcript_glossary_add),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (canSubmit) scheme.onPrimary else scheme.onSurfaceVariant.copy(alpha = 0.6f),
                    maxLines = 1,
                )
            }
        }

        // Balanced section header + AI extract button on the same line (zero awkward whitespace).
        if (onStartExtract != null || onRequireAiForExtract != null || entries.isNotEmpty() || statusLine != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    val primarySectionTitle = when {
                        protagonists.isNotEmpty() -> stringResource(R.string.transcript_glossary_protagonist_section, protagonists.size)
                        entries.isNotEmpty() -> stringResource(R.string.transcript_glossary_all_section, entries.size)
                        else -> null
                    }
                    if (primarySectionTitle != null) {
                        Text(
                            text = primarySectionTitle,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (protagonists.isNotEmpty()) scheme.primary else scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (statusLine != null) {
                        Text(
                            text = statusLine.first,
                            fontSize = 12.sp,
                            color = if (statusLine.second) scheme.error else scheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (onStartExtract != null || onRequireAiForExtract != null) {
                    GlossaryExtractButton(
                        extractState = extractState,
                        onStartExtract = onStartExtract ?: {},
                        onRequireAi = onRequireAiForExtract,
                    )
                }
            }
        }

        if (entries.isEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = cardBg,
                border = BorderStroke(0.5.dp, scheme.outlineVariant.copy(alpha = 0.45f)),
            ) {
                Text(
                    text = stringResource(R.string.transcript_glossary_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .softPanelEdges(listState),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (protagonistPairs.isNotEmpty()) {
                    items(
                        items = protagonistPairs,
                        key = { pair -> "pro:" + pair.joinToString("\u0000") { it.term } },
                    ) { pair ->
                        GlossaryGridPairRow(
                            pair = pair,
                            cardBg = cardBg,
                            onSelect = { editingEntry = it },
                        )
                    }
                }
                if (protagonists.isNotEmpty() && others.isNotEmpty()) {
                    item(key = "hdr_others") {
                        Text(
                            text = stringResource(R.string.transcript_glossary_other_section, others.size),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 2.dp, top = 6.dp),
                        )
                    }
                }
                if (otherPairs.isNotEmpty()) {
                    items(
                        items = otherPairs,
                        key = { pair -> "oth:" + pair.joinToString("\u0000") { it.term } },
                    ) { pair ->
                        GlossaryGridPairRow(
                            pair = pair,
                            cardBg = cardBg,
                            onSelect = { editingEntry = it },
                        )
                    }
                }
            }
            Text(
                text = stringResource(R.string.transcript_glossary_tap_hint),
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 2.dp),
            )
        }
    }

    val selectedEntry = editingEntry
    if (selectedEntry != null) {
        GlossaryTermOptionsDialog(
            entry = selectedEntry,
            onDismiss = { editingEntry = null },
            onDelete = {
                store.removeTerm(albumId, selectedEntry.term)
                editingEntry = null
            },
            onSave = { strict, pronoun, protagonist, nicknames ->
                store.updateEntry(albumId, albumTitle, selectedEntry.term, strict, pronoun, protagonist, nicknames)
                editingEntry = null
            },
        )
    }
}

@Composable
private fun GlossaryGridPairRow(
    pair: List<GlossaryEntry>,
    cardBg: Color,
    onSelect: (GlossaryEntry) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        GlossaryTermGridCell(
            entry = pair[0],
            cardBg = cardBg,
            onClick = { onSelect(pair[0]) },
            modifier = Modifier.weight(1f).fillMaxHeight(),
        )
        if (pair.size > 1) {
            GlossaryTermGridCell(
                entry = pair[1],
                cardBg = cardBg,
                onClick = { onSelect(pair[1]) },
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
        } else {
            Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun GlossaryTermGridCell(
    entry: GlossaryEntry,
    cardBg: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val palette = rememberSettingsSplicedPalette()
    val strictActive = entry.strict && entry.term.length == 2
    val pronounLabel = pronounShortLabel(entry.pronoun)
    val cellBg = if (entry.protagonist) scheme.primaryContainer.copy(alpha = 0.42f) else cardBg
    val cellBorder = BorderStroke(
        width = 0.5.dp,
        color = if (entry.protagonist) scheme.primary.copy(alpha = 0.30f) else scheme.outlineVariant.copy(alpha = 0.45f),
    )

    Surface(
        modifier = modifier.heightIn(min = 42.dp),
        shape = RoundedCornerShape(12.dp),
        color = cellBg,
        border = cellBorder,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .quietClickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (entry.protagonist) {
                    Icon(
                        imageVector = XmIcons.Filled.Star,
                        contentDescription = null,
                        tint = scheme.primary,
                        modifier = Modifier.size(13.dp),
                    )
                }
                Text(
                    text = entry.term,
                    fontSize = 14.sp,
                    fontWeight = if (entry.protagonist) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (entry.protagonist) scheme.onPrimaryContainer else scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (pronounLabel != null) {
                    val (bg, fg) = pronounBadgeColors(entry.pronoun, palette)
                    Text(
                        text = pronounLabel,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, lineHeight = 14.sp),
                        fontWeight = FontWeight.SemiBold,
                        color = fg,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(bg)
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
                if (strictActive) {
                    Text(
                        text = stringResource(R.string.transcript_glossary_strict_short),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, lineHeight = 14.sp),
                        fontWeight = FontWeight.SemiBold,
                        color = palette.amberFg,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(palette.amberBg)
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
            }
            if (entry.nicknames.isNotEmpty()) {
                Text(
                    text = entry.nicknames.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, lineHeight = 14.sp),
                    color = if (entry.protagonist) scheme.onPrimaryContainer.copy(alpha = 0.72f) else scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun extractStatusText(state: GlossaryExtractState): Pair<String, Boolean>? = when (state) {
    GlossaryExtractState.Idle, GlossaryExtractState.Running -> null
    is GlossaryExtractState.Completed -> {
        val text = if (state.addedCount > 0) {
            stringResource(R.string.ai_glossary_extract_done, state.addedCount)
        } else {
            stringResource(R.string.ai_glossary_extract_empty)
        }
        text to false
    }
    is GlossaryExtractState.Failed -> stringResource(
        R.string.ai_glossary_extract_failed,
        state.message?.takeIf { it.isNotBlank() } ?: "error",
    ) to true
}

private fun pronounAccentColor(
    pronoun: GlossaryPronoun,
    palette: io.github.marckuku.listentime.ui.components.SettingsSplicedPalette,
): Color? = when (pronoun) {
    GlossaryPronoun.None -> null
    GlossaryPronoun.He -> palette.bookFg
    GlossaryPronoun.She -> palette.musicFg
    GlossaryPronoun.It -> palette.neutralFg
}

private fun pronounBadgeColors(
    pronoun: GlossaryPronoun,
    palette: io.github.marckuku.listentime.ui.components.SettingsSplicedPalette,
): Pair<Color, Color> = when (pronoun) {
    GlossaryPronoun.He -> palette.bookBg to palette.bookFg
    GlossaryPronoun.She -> palette.musicBg to palette.musicFg
    GlossaryPronoun.It, GlossaryPronoun.None -> palette.neutralBg to palette.neutralFg
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GlossaryTermOptionsDialog(
    entry: GlossaryEntry,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
    onSave: (strict: Boolean, pronoun: GlossaryPronoun, protagonist: Boolean, nicknames: List<String>) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val palette = rememberSettingsSplicedPalette()
    var protagonist by remember(entry) { mutableStateOf(entry.protagonist) }
    var pronoun by remember(entry) { mutableStateOf(entry.pronoun) }
    var strict by remember(entry) { mutableStateOf(entry.strict) }
    var nicknames by remember(entry) { mutableStateOf(entry.nicknames) }
    var nicknameInput by remember(entry) { mutableStateOf("") }
    val isTwoChar = entry.term.length == 2

    fun appendPendingNicknames(current: List<String>, raw: String): List<String> {
        val parsed = AlbumGlossaryStore.parseNicknameInput(raw, excludeTerm = entry.term)
        return if (parsed.isEmpty()) current else (current + parsed).distinct()
    }

    fun addNicknamesFromInput() {
        if (nicknameInput.isBlank()) return
        nicknames = appendPendingNicknames(nicknames, nicknameInput)
        nicknameInput = ""
    }

    XmAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(entry.term) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .softVerticalScroll(panel = true),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .quietClickable(role = Role.Switch) { protagonist = !protagonist }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            stringResource(R.string.transcript_glossary_protagonist_toggle),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            stringResource(R.string.transcript_glossary_protagonist_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                    XmSwitch(checked = protagonist, onCheckedChange = null)
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(R.string.transcript_glossary_nicknames_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = scheme.onSurface,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        XmTextField(
                            value = nicknameInput,
                            onValueChange = { nicknameInput = it },
                            modifier = Modifier.weight(1f),
                            placeholder = stringResource(R.string.transcript_glossary_nicknames_placeholder),
                            imeAction = ImeAction.Done,
                            onImeAction = ::addNicknamesFromInput,
                        )
                        val canAdd = nicknameInput.isNotBlank()
                        Box(
                            modifier = Modifier
                                .height(46.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (canAdd) scheme.primary else palette.softSurface)
                                .quietClickable(enabled = canAdd, role = Role.Button, onClick = ::addNicknamesFromInput)
                                .padding(horizontal = 14.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(R.string.transcript_glossary_add),
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (canAdd) scheme.onPrimary else scheme.onSurfaceVariant.copy(alpha = 0.6f),
                                maxLines = 1,
                            )
                        }
                    }
                    if (nicknames.isNotEmpty()) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            nicknames.forEach { nick ->
                                val removeDesc = stringResource(R.string.transcript_glossary_nickname_remove, nick)
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(palette.softSurface)
                                        .quietClickable(
                                            role = Role.Button,
                                            onClickLabel = removeDesc,
                                        ) { nicknames = nicknames - nick }
                                        .padding(start = 10.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = nick,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = scheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Icon(
                                        imageVector = XmIcons.Outlined.Close,
                                        contentDescription = removeDesc,
                                        tint = scheme.onSurfaceVariant,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            }
                        }
                    }
                    Text(
                        stringResource(R.string.transcript_glossary_nicknames_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                }

                Text(
                    stringResource(R.string.transcript_glossary_pronoun_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = scheme.onSurface,
                )
                SheetPresets(
                    options = GlossaryPronoun.entries,
                    selected = pronoun,
                    label = { option -> stringResource(pronounOptionString(option)) },
                    onSelect = { pronoun = it },
                )
                Text(
                    stringResource(R.string.transcript_glossary_pronoun_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                )
                if (isTwoChar) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .quietClickable(role = Role.Switch) { strict = !strict }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                stringResource(R.string.transcript_glossary_strict_toggle),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                stringResource(R.string.transcript_glossary_strict_toggle_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                        XmSwitch(checked = strict, onCheckedChange = null)
                    }
                }
            }
        },
        dismissButton = {
            SettingsPillButton(
                label = stringResource(R.string.downloads_delete),
                danger = true,
                onClick = onDelete,
            )
        },
        confirmButton = {
            SettingsPillButton(
                label = stringResource(R.string.transcript_glossary_save),
                primary = true,
                onClick = {
                    val finalNicknames = appendPendingNicknames(nicknames, nicknameInput)
                    onSave(if (isTwoChar) strict else false, pronoun, protagonist, finalNicknames)
                },
            )
        },
    )
}

@Composable
private fun pronounShortLabel(pronoun: GlossaryPronoun): String? = when (pronoun) {
    GlossaryPronoun.None -> null
    GlossaryPronoun.He -> stringResource(R.string.transcript_glossary_pronoun_he)
    GlossaryPronoun.She -> stringResource(R.string.transcript_glossary_pronoun_she)
    GlossaryPronoun.It -> stringResource(R.string.transcript_glossary_pronoun_it)
}

private fun pronounOptionString(pronoun: GlossaryPronoun): Int = when (pronoun) {
    GlossaryPronoun.None -> R.string.transcript_glossary_pronoun_none
    GlossaryPronoun.He -> R.string.transcript_glossary_pronoun_he
    GlossaryPronoun.She -> R.string.transcript_glossary_pronoun_she
    GlossaryPronoun.It -> R.string.transcript_glossary_pronoun_it
}

internal fun modelErrorString(error: ModelError): Int = when (error) {
    ModelError.Network -> R.string.transcript_speech_download_failed_network
    ModelError.Storage -> R.string.transcript_speech_download_failed_storage
    ModelError.Checksum -> R.string.transcript_speech_download_failed_checksum
    ModelError.Unknown -> R.string.transcript_speech_download_failed_unknown
}
