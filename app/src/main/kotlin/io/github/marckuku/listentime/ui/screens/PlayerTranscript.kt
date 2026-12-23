package io.github.marckuku.listentime.ui.screens

import io.github.marckuku.listentime.ui.components.frostedDock
import io.github.marckuku.listentime.ui.components.softScrollEdges
import android.text.format.Formatter
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.marckuku.listentime.R
import io.github.marckuku.listentime.core.designsystem.XmAlertDialog
import io.github.marckuku.listentime.core.model.XmlyException
import io.github.marckuku.listentime.core.protocol.XmlyTranscript
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import io.github.marckuku.listentime.core.speech.EpisodeTranscriptionState
import io.github.marckuku.listentime.core.speech.GlossaryCorrector
import io.github.marckuku.listentime.core.speech.GlossaryEntry
import io.github.marckuku.listentime.core.speech.GlossaryExtractState
import io.github.marckuku.listentime.core.speech.ModelDownloadState
import io.github.marckuku.listentime.core.speech.TranscriptCue
import io.github.marckuku.listentime.core.speech.TranscriptCueAlignment
import io.github.marckuku.listentime.core.speech.TranscriptError
import io.github.marckuku.listentime.core.speech.TranscriptManager
import io.github.marckuku.listentime.core.speech.TranscriptRefineState
import io.github.marckuku.listentime.ui.components.InlineError
import io.github.marckuku.listentime.ui.components.XmTextField
import io.github.marckuku.listentime.ui.components.quietClickable
import io.github.marckuku.listentime.ui.components.rememberAnimationsEnabled
import io.github.marckuku.listentime.ui.icons.XmIcons
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

private sealed interface OfficialTranscriptState {
    data object Loading : OfficialTranscriptState
    /** [text] is null when the episode has no official manuscript. */
    data class Ready(val text: String?) : OfficialTranscriptState
    data class Failed(val code: String) : OfficialTranscriptState
}

/**
 * 文稿, the player's second page: shows the official manuscript when present, or lets the listener generate a
 * synced on-device transcript when none exists (and optionally switch to on-device recognition from top-right settings).
 * Applying or editing the album's glossary updates every displayed line immediately without re-running recognition.
 */
@Composable
internal fun TranscriptPanel(
    albumId: String,
    albumTitle: String,
    trackId: String,
    positionMs: Long,
    isPlaying: Boolean = true,
    transcript: XmlyTranscript,
    speech: TranscriptManager?,
    preferGenerated: Boolean,
    preferRefined: Boolean = true,
    onPreferRefined: (Boolean) -> Unit = {},
    fetchOfficial: suspend (trackId: String, forceRefresh: Boolean) -> String? = { id, _ -> transcript.manuscript(id) },
    onOfficialLoaded: (Boolean) -> Unit,
    onRequestTranscribe: () -> Unit,
    onRequestRefine: () -> Unit = {},
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    var attempt by remember(trackId) { mutableIntStateOf(0) }
    val officialState by produceState<OfficialTranscriptState>(OfficialTranscriptState.Loading, trackId, attempt) {
        value = try {
            OfficialTranscriptState.Ready(fetchOfficial(trackId, attempt > 0))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: XmlyException) {
            OfficialTranscriptState.Failed(failure.code)
        } catch (_: Exception) {
            OfficialTranscriptState.Failed("unknown")
        }
    }

    LaunchedEffect(officialState) {
        if (officialState is OfficialTranscriptState.Ready) {
            onOfficialLoaded((officialState as OfficialTranscriptState.Ready).text != null)
        }
    }

    LaunchedEffect(trackId, speech) {
        speech?.loadCached(trackId)
    }

    val allStates = speech?.states?.collectAsStateWithLifecycle()?.value.orEmpty()
    val episodeSpeech = allStates[trackId] ?: EpisodeTranscriptionState.Idle
    val refineStates = speech?.refiningStates?.collectAsStateWithLifecycle()?.value.orEmpty()
    val refineState = refineStates[trackId] ?: TranscriptRefineState.Idle
    val extractStates = speech?.glossaryExtractStates?.collectAsStateWithLifecycle()?.value.orEmpty()
    val extractState = extractStates[albumId] ?: GlossaryExtractState.Idle
    val modelState = speech?.models?.state?.collectAsStateWithLifecycle()?.value ?: ModelDownloadState.NotInstalled
    val allGlossaries = speech?.glossaries?.glossaries?.collectAsStateWithLifecycle()?.value.orEmpty()
    val glossaryEntries = allGlossaries[albumId]?.entries.orEmpty()

    LaunchedEffect(extractState, albumId, speech) {
        if (extractState is GlossaryExtractState.Completed && speech != null) {
            delay(4_000L)
            speech.dismissGlossaryExtractNotice(albumId)
        }
    }

    var showDownloadPrompt by remember { mutableStateOf(false) }
    var showAutoTranscribePrompt by remember { mutableStateOf(false) }
    var pendingAutoStart by remember(trackId) { mutableStateOf(false) }
    var quickFixCue by remember(trackId) { mutableStateOf<TranscriptCue?>(null) }

    fun startManualTranscribe() {
        onRequestTranscribe()
        if (speech?.shouldPromptAutoTranscribe() == true) {
            speech.markAutoTranscribePrompted()
            showAutoTranscribePrompt = true
        }
    }

    // Once the offline speech pack finishes downloading after the listener requested transcription, start automatically.
    LaunchedEffect(modelState, pendingAutoStart) {
        if (pendingAutoStart && modelState is ModelDownloadState.Ready) {
            pendingAutoStart = false
            startManualTranscribe()
        }
    }

    fun triggerTranscribe() {
        if (speech == null) return
        when (modelState) {
            is ModelDownloadState.Ready -> startManualTranscribe()
            is ModelDownloadState.Downloading -> pendingAutoStart = true
            ModelDownloadState.NotInstalled, is ModelDownloadState.Failed -> showDownloadPrompt = true
        }
    }

    val officialText = (officialState as? OfficialTranscriptState.Ready)?.text
    val showGenerated = speech != null && (
        preferGenerated ||
            officialText == null ||
            episodeSpeech is EpisodeTranscriptionState.Running
        ) && (
        episodeSpeech !is EpisodeTranscriptionState.Idle ||
            officialText == null
        )

    Box(modifier) {
        when {
            officialState is OfficialTranscriptState.Loading && episodeSpeech is EpisodeTranscriptionState.Idle -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            officialState is OfficialTranscriptState.Failed && episodeSpeech is EpisodeTranscriptionState.Idle && !preferGenerated -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        InlineError((officialState as OfficialTranscriptState.Failed).code, onRetry = { attempt += 1 })
                        if (speech != null) {
                            OutlinedButton(onClick = ::triggerTranscribe) {
                                Icon(XmIcons.Outlined.AutoAwesome, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.transcript_speech_start))
                            }
                        }
                    }
                }
            }
            showGenerated -> {
                GeneratedTranscriptContent(
                    trackId = trackId,
                    state = episodeSpeech,
                    refineState = refineState,
                    extractState = extractState,
                    preferRefined = preferRefined,
                    onPreferRefined = onPreferRefined,
                    modelState = modelState,
                    pendingAutoStart = pendingAutoStart,
                    glossaryEntries = glossaryEntries,
                    positionMs = positionMs,
                    isPlaying = isPlaying,
                    pauseAutoFollow = quickFixCue != null,
                    onStart = ::triggerTranscribe,
                    onCancel = { speech.cancel(trackId) },
                    onCancelRefine = { speech.cancelRefine(trackId) },
                    onRetryRefine = onRequestRefine,
                    onDismissRefineNotice = { speech.dismissRefineNotice(trackId) },
                    onDismissExtractNotice = { speech.dismissGlossaryExtractNotice(albumId) },
                    onCancelDownload = {
                        pendingAutoStart = false
                        speech.models.cancelDownload()
                    },
                    onSeek = onSeek,
                    onLongPressCue = { quickFixCue = it },
                )
            }
            officialText != null -> {
                val displayText = remember(officialText, glossaryEntries) {
                    GlossaryCorrector.apply(officialText, glossaryEntries)
                }
                val scroll = rememberScrollState()
                Text(
                    displayText,
                    Modifier
                        .fillMaxSize()
                        .softScrollEdges(scroll, overArtwork = true)
                        .verticalScroll(scroll)
                        .padding(start = PlayerPagePadding, end = PlayerPagePadding, top = 8.dp, bottom = 24.dp),
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontSize = TranscriptFontSize,
                        lineHeight = OfficialTranscriptLineHeight,
                    ),
                )
            }
            else -> {
                Box(Modifier.fillMaxSize().padding(horizontal = PlayerPagePadding), contentAlignment = Alignment.Center) {
                    Text(
                        stringResource(R.string.player_transcript_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // When not inside the active synced cue overlay, still surface background album glossary extraction status.
        val cueOverlayHandlesExtract = showGenerated &&
            (episodeSpeech is EpisodeTranscriptionState.Running || episodeSpeech is EpisodeTranscriptionState.Ready)
        if (!cueOverlayHandlesExtract && extractState !is GlossaryExtractState.Idle && speech != null) {
            GlossaryExtractOverlay(
                state = extractState,
                onDismiss = { speech.dismissGlossaryExtractNotice(albumId) },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = PlayerPagePadding, end = PlayerPagePadding, bottom = 16.dp),
            )
        }
    }

    if (showDownloadPrompt && speech != null) {
        val context = LocalContext.current
        val sizeText = Formatter.formatShortFileSize(context, speech.models.packSizeBytes)
        XmAlertDialog(
            onDismissRequest = { showDownloadPrompt = false },
            title = { Text(stringResource(R.string.transcript_speech_need_model_title)) },
            text = { Text(stringResource(R.string.transcript_speech_need_model_body, sizeText)) },
            dismissButton = {
                TextButton(onClick = { showDownloadPrompt = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
            confirmButton = {
                Button(onClick = {
                    showDownloadPrompt = false
                    pendingAutoStart = true
                    speech.models.startDownload()
                }) {
                    Text(stringResource(R.string.transcript_speech_download_action))
                }
            },
        )
    }

    if (showAutoTranscribePrompt && speech != null) {
        XmAlertDialog(
            onDismissRequest = { showAutoTranscribePrompt = false },
            title = { Text(stringResource(R.string.transcript_speech_auto_prompt_title)) },
            text = { Text(stringResource(R.string.transcript_speech_auto_prompt_body)) },
            dismissButton = {
                TextButton(onClick = { showAutoTranscribePrompt = false }) {
                    Text(stringResource(R.string.transcript_speech_auto_prompt_dismiss))
                }
            },
            confirmButton = {
                Button(onClick = {
                    showAutoTranscribePrompt = false
                    speech.setAutoTranscribe(true)
                }) {
                    Text(stringResource(R.string.transcript_speech_auto_prompt_enable))
                }
            },
        )
    }

    val targetCue = quickFixCue
    if (targetCue != null && speech != null) {
        QuickFixGlossaryDialog(
            cueText = targetCue.text,
            onDismiss = { quickFixCue = null },
            onSave = { wrong, right ->
                speech.glossaries.addAlias(albumId, albumTitle, wrong, right)
                quickFixCue = null
            },
        )
    }
}

@Composable
private fun GeneratedTranscriptContent(
    trackId: String,
    state: EpisodeTranscriptionState,
    refineState: TranscriptRefineState,
    extractState: GlossaryExtractState,
    preferRefined: Boolean,
    onPreferRefined: (Boolean) -> Unit,
    modelState: ModelDownloadState,
    pendingAutoStart: Boolean,
    glossaryEntries: List<GlossaryEntry>,
    positionMs: Long,
    isPlaying: Boolean,
    pauseAutoFollow: Boolean,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onCancelRefine: () -> Unit,
    onRetryRefine: () -> Unit,
    onDismissRefineNotice: () -> Unit,
    onDismissExtractNotice: () -> Unit,
    onCancelDownload: () -> Unit,
    onSeek: (Long) -> Unit,
    onLongPressCue: (TranscriptCue) -> Unit,
) {
    val context = LocalContext.current

    if (pendingAutoStart && modelState is ModelDownloadState.Downloading) {
        Box(Modifier.fillMaxSize().padding(horizontal = PlayerPagePadding), contentAlignment = Alignment.Center) {
            Column(
                Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    stringResource(
                        R.string.transcript_speech_downloading,
                        Formatter.formatShortFileSize(context, modelState.downloadedBytes),
                        Formatter.formatShortFileSize(context, modelState.totalBytes),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                LinearProgressIndicator(
                    progress = { modelState.progress },
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(onClick = onCancelDownload) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        }
        return
    }

    if (pendingAutoStart && modelState is ModelDownloadState.Failed) {
        Box(Modifier.fillMaxSize().padding(horizontal = PlayerPagePadding), contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    stringResource(modelErrorString(modelState.error)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Button(onClick = onStart) {
                    Text(stringResource(R.string.transcript_speech_download_action))
                }
            }
        }
        return
    }

    when (state) {
        EpisodeTranscriptionState.Idle -> {
            Box(Modifier.fillMaxSize().padding(horizontal = PlayerPagePadding), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(
                        stringResource(R.string.player_transcript_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Button(onClick = onStart) {
                        Icon(XmIcons.Outlined.AutoAwesome, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.transcript_speech_start))
                    }
                }
            }
        }
        is EpisodeTranscriptionState.Failed -> {
            val message = when (state.error) {
                TranscriptError.ModelMissing -> R.string.transcript_speech_need_model_title
                TranscriptError.AudioUnavailable -> R.string.transcript_speech_error_audio
                TranscriptError.DecodeFailed -> R.string.transcript_speech_error_decode
                TranscriptError.RecognitionFailed -> R.string.transcript_speech_error_failed
            }
            Box(Modifier.fillMaxSize().padding(horizontal = PlayerPagePadding), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(
                        stringResource(message),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Button(onClick = onStart) {
                        Text(stringResource(R.string.transcript_speech_retry))
                    }
                }
            }
        }
        is EpisodeTranscriptionState.Running, is EpisodeTranscriptionState.Ready -> {
            val isRunning = state is EpisodeTranscriptionState.Running
            val waitingForAudio = (state as? EpisodeTranscriptionState.Running)?.waitingForAudio == true
            val refineRunning = refineState as? TranscriptRefineState.Running
            val refineCompleted = refineState as? TranscriptRefineState.Completed
            val refineFailed = refineState as? TranscriptRefineState.Failed
            val isRefining = refineRunning != null
            val rawCues = when (state) {
                is EpisodeTranscriptionState.Running -> state.cues
                is EpisodeTranscriptionState.Ready -> state.transcript.cues
            }
            val refinedCues = when (state) {
                is EpisodeTranscriptionState.Running -> state.refinedCues
                is EpisodeTranscriptionState.Ready -> state.transcript.refinedCues
            }
            val displaySourceCues = remember(rawCues, refinedCues, preferRefined) {
                if (preferRefined && refinedCues.isNotEmpty()) {
                    TranscriptCueAlignment.mergeForDisplay(rawCues, refinedCues)
                } else {
                    rawCues
                }
            }
            val correctedCues = remember(displaySourceCues, glossaryEntries) {
                GlossaryCorrector.applyToCues(displaySourceCues, glossaryEntries)
            }
            LaunchedEffect(refineCompleted) {
                if (refineCompleted != null) {
                    delay(4_000L)
                    onDismissRefineNotice()
                }
            }
            val extractCompleted = extractState as? GlossaryExtractState.Completed
            val extractFailed = extractState as? GlossaryExtractState.Failed
            val isExtracting = extractState is GlossaryExtractState.Running
            val activelyDecoding = isRunning && !waitingForAudio
            val showCompletedPill = refineCompleted != null && !activelyDecoding && !isRefining
            if (!isRunning && correctedCues.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(horizontal = PlayerPagePadding), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Text(
                            stringResource(R.string.transcript_speech_empty_result),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(onClick = onStart) {
                            Text(stringResource(R.string.transcript_speech_retry))
                        }
                    }
                }
            } else {
                // Keep Running and Ready in the exact same composition slot so LazyListState and scroll position are
                // preserved across recognition completion and resume transitions. Keep the status pill below the last readable line.
                Box(Modifier.fillMaxSize()) {
                    if (correctedCues.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    } else {
                        SyncedCueList(
                            trackId = trackId,
                            cues = correctedCues,
                            positionMs = positionMs,
                            isPlaying = isPlaying,
                            isStreamingCues = isRunning,
                            pauseAutoFollow = pauseAutoFollow,
                            onSeek = onSeek,
                            onLongPressCue = onLongPressCue,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    if (refinedCues.isNotEmpty()) {
                        RefinedViewFloatingToggle(
                            preferRefined = preferRefined,
                            onToggle = { onPreferRefined(!preferRefined) },
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 6.dp, end = PlayerPagePadding),
                        )
                    }
                    val overlayModifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(start = PlayerPagePadding, end = PlayerPagePadding, bottom = 16.dp)
                    when {
                        activelyDecoding -> TranscriptStatusOverlay(
                            running = true,
                            label = stringResource(R.string.transcript_speech_running),
                            muted = false,
                            showSpinner = true,
                            onCancel = onCancel,
                            modifier = overlayModifier,
                        )
                        refineRunning != null -> TranscriptStatusOverlay(
                            running = true,
                            label = if (refineRunning.refinedCues > 0 && refineRunning.totalCues > 0) {
                                stringResource(
                                    R.string.ai_asr_refining_progress,
                                    refineRunning.refinedCues,
                                    refineRunning.totalCues,
                                )
                            } else {
                                stringResource(R.string.ai_asr_refining)
                            },
                            muted = false,
                            showSpinner = true,
                            onCancel = onCancelRefine,
                            modifier = overlayModifier,
                        )
                        refineFailed != null -> TranscriptNoticeOverlay(
                            label = refineFailed.message?.takeIf { it.isNotBlank() }?.let {
                                stringResource(R.string.ai_asr_refine_failed_detail, it)
                            } ?: stringResource(R.string.ai_asr_refine_failed),
                            isError = true,
                            actionLabel = stringResource(R.string.action_retry),
                            onAction = onRetryRefine,
                            onDismiss = onDismissRefineNotice,
                            modifier = overlayModifier,
                        )
                        showCompletedPill -> TranscriptNoticeOverlay(
                            label = stringResource(R.string.ai_asr_refine_done, refineCompleted.refinedCues.coerceAtLeast(1)),
                            isError = false,
                            actionLabel = null,
                            onAction = null,
                            onDismiss = onDismissRefineNotice,
                            modifier = overlayModifier,
                        )
                        isExtracting || extractFailed != null || extractCompleted != null -> GlossaryExtractOverlay(
                            state = extractState,
                            onDismiss = onDismissExtractNotice,
                            modifier = overlayModifier,
                        )
                        isRunning -> TranscriptStatusOverlay(
                            running = true,
                            label = stringResource(R.string.transcript_speech_following),
                            muted = true,
                            showSpinner = false,
                            onCancel = onCancel,
                            modifier = overlayModifier,
                        )
                    }
                }
            }
        }
    }
}

/** Compact liquid-glass pill floating at top-right of the transcript body to switch between Refined and Raw views. */
@Composable
private fun RefinedViewFloatingToggle(
    preferRefined: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val tint = if (preferRefined) scheme.primary else scheme.onSurfaceVariant
    Box(
        modifier = modifier
            .frostedDock(20.dp)
            .clip(CircleShape)
            .quietClickable(role = Role.Button, onClick = onToggle),
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 32.dp)
                .padding(horizontal = 11.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = XmIcons.Outlined.AutoAwesome,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = stringResource(if (preferRefined) R.string.ai_asr_view_refined else R.string.ai_asr_view_raw),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = tint,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun GlossaryExtractOverlay(
    state: GlossaryExtractState,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (state) {
        GlossaryExtractState.Idle -> Unit
        GlossaryExtractState.Running -> Box(modifier.frostedDock(28.dp)) {
            Row(
                Modifier
                    .heightIn(min = 36.dp)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = stringResource(R.string.ai_glossary_extracting),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        is GlossaryExtractState.Failed -> TranscriptNoticeOverlay(
            label = stringResource(
                R.string.ai_glossary_extract_failed,
                state.message?.takeIf { it.isNotBlank() } ?: "error",
            ),
            isError = true,
            actionLabel = null,
            onAction = null,
            onDismiss = onDismiss,
            modifier = modifier,
        )
        is GlossaryExtractState.Completed -> TranscriptNoticeOverlay(
            label = if (state.addedCount > 0) {
                stringResource(R.string.ai_glossary_extract_done, state.addedCount)
            } else {
                stringResource(R.string.ai_glossary_extract_empty)
            },
            isError = false,
            actionLabel = null,
            onAction = null,
            onDismiss = onDismiss,
            modifier = modifier,
        )
    }
}

/** Floating status pill shown only while transcription or refinement is active so completed transcripts stay edge-to-edge. */
@Composable
private fun TranscriptStatusOverlay(
    running: Boolean,
    label: String,
    muted: Boolean,
    showSpinner: Boolean = false,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val animated = rememberAnimationsEnabled()
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    AnimatedVisibility(
        visible = running,
        enter = fadeIn(if (animated) effects else snap()),
        exit = fadeOut(if (animated) effects else snap()),
        modifier = modifier,
    ) {
        Box(Modifier.frostedDock(28.dp)) {
            Row(
                Modifier
                    .heightIn(min = 36.dp)
                    .padding(start = 14.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (showSpinner) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = if (muted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                    )
                }
                Text(
                    label,
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = if (muted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                TextButton(
                    onClick = onCancel,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                ) {
                    Text(stringResource(R.string.transcript_speech_cancel))
                }
            }
        }
    }
}

@Composable
private fun TranscriptNoticeOverlay(
    label: String,
    isError: Boolean,
    actionLabel: String?,
    onAction: (() -> Unit)?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Box(modifier.frostedDock(28.dp)) {
        Row(
            Modifier
                .heightIn(min = 36.dp)
                .padding(start = 12.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = if (isError) XmIcons.Outlined.ErrorOutline else XmIcons.Outlined.AutoAwesome,
                contentDescription = null,
                tint = if (isError) scheme.error else scheme.primary,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = if (isError) scheme.error else scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (actionLabel != null && onAction != null) {
                TextButton(
                    onClick = onAction,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                ) {
                    Text(actionLabel)
                }
            }
            TextButton(
                onClick = onDismiss,
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
            ) {
                Text(
                    text = stringResource(R.string.action_close),
                    color = scheme.onSurfaceVariant,
                )
            }
        }
    }
}

private data class KeyedCue(val key: Long, val cue: TranscriptCue)

private const val TranscriptFollowDelayMs = 3_500L
private const val SeekHighlightHoldMs = 700L
private const val ActiveCatchUpGraceMs = 1_500L
private val TranscriptFontSize = 18.sp
private val TranscriptLineHeight = 30.sp
private val OfficialTranscriptLineHeight = 32.sp
private const val ActiveTranscriptScale = 1.02f
private val TranscriptRowInset = 10.dp
private const val TranscriptFadeEdge = 0.10f
private const val TranscriptAnchor = 0.35f

/**
 * Lyrics-style synced transcript list tailored for live-streaming audiobooks:
 * - Current sentence settles smoothly near the upper-third anchor with theme-color emphasis and distance fade.
 * - Dragging pauses auto-follow cleanly without snapping away; auto-follow resumes after a short reading pause.
 * - Incremental tail appends never disturb the user's scroll position, and head/middle backfills keep the visible
 *   sentence locked in place without cancelling an active drag gesture.
 */
@Composable
private fun SyncedCueList(
    trackId: String,
    cues: List<TranscriptCue>,
    positionMs: Long,
    isPlaying: Boolean,
    isStreamingCues: Boolean,
    pauseAutoFollow: Boolean,
    onSeek: (Long) -> Unit,
    onLongPressCue: (TranscriptCue) -> Unit,
    modifier: Modifier = Modifier,
) {
    val animated = rememberAnimationsEnabled()
    val followSpec = MaterialTheme.motionScheme.slowSpatialSpec<Float>()
    val listState = rememberLazyListState()
    val haptic = LocalHapticFeedback.current

    // Assign stable, unique keys based on startMs (never list index) so prepending earlier segments never scrambles items.
    val keyedCues = remember(cues) {
        var lastKey = Long.MIN_VALUE
        cues.map { cue ->
            val key = if (cue.startMs > lastKey) cue.startMs else lastKey + 1L
            lastKey = key
            KeyedCue(key, cue)
        }
    }
    val latestCues by rememberUpdatedState(keyedCues)

    val dragged by listState.interactionSource.collectIsDraggedAsState()
    val latestDragged by rememberUpdatedState(dragged)
    val latestPauseFollow by rememberUpdatedState(pauseAutoFollow)
    var browsing by remember(trackId) { mutableStateOf(false) }
    val latestBrowsing by rememberUpdatedState(browsing)

    // Suspend auto-follow while the listener drags or flings, then smoothly resume after a reading pause.
    LaunchedEffect(trackId, dragged) {
        if (dragged) {
            browsing = true
        } else if (browsing) {
            snapshotFlow { listState.isScrollInProgress }.first { !it }
            if (!latestBrowsing) return@LaunchedEffect
            delay(TranscriptFollowDelayMs)
            while (latestPauseFollow && latestBrowsing) {
                delay(300L)
            }
            browsing = false
        }
    }

    // Optimistic seek target prevents a 1-frame highlight flash back to the old position while ExoPlayer completes seek.
    var optimisticSeekMs by remember(trackId) { mutableStateOf<Long?>(null) }
    LaunchedEffect(optimisticSeekMs) {
        if (optimisticSeekMs != null) {
            delay(SeekHighlightHoldMs)
            optimisticSeekMs = null
        }
    }
    LaunchedEffect(positionMs) {
        val target = optimisticSeekMs
        if (target != null && abs(positionMs - target) < 1_500L) {
            optimisticSeekMs = null
        }
    }

    // Keep the viewport anchored when background backfill prepends earlier cues before index 0.
    // For firstVisibleItemIndex > 0, Compose LazyColumn already shifts the index using the stable item key;
    // adjusting again would double-shift the list downward on every backfilled cue.
    var previousKeys by remember(trackId) { mutableStateOf<List<Long>>(emptyList()) }
    LaunchedEffect(keyedCues) {
        val newKeys = keyedCues.map { it.key }
        if (previousKeys.isNotEmpty() && newKeys.size > previousKeys.size && !latestDragged && !listState.isScrollInProgress) {
            if (listState.firstVisibleItemIndex == 0) {
                val oldFirstKey = previousKeys.firstOrNull()
                val visibleFirstKey = listState.layoutInfo.visibleItemsInfo.firstOrNull()?.key as? Long
                if (oldFirstKey != null && visibleFirstKey != oldFirstKey) {
                    val movedTo = newKeys.indexOf(oldFirstKey)
                    if (movedTo > 0) {
                        listState.scrollToItem(movedTo, listState.firstVisibleItemScrollOffset)
                    }
                }
            }
        }
        previousKeys = newKeys
    }

    val effectivePositionMs = optimisticSeekMs ?: positionMs
    val activeIndex = remember(keyedCues, effectivePositionMs, isStreamingCues, optimisticSeekMs) {
        val idx = keyedCues.indexOfLast { effectivePositionMs >= it.cue.startMs }
        if (idx < 0) return@remember -1
        val cue = keyedCues[idx].cue
        // While ASR is still streaming and catching up from earlier audio toward playback position, do not treat
        // every trailing decoded cue as the active spoken line or chase it with repeated auto-scrolls.
        val catchingUpBehindPlayback = isStreamingCues &&
            optimisticSeekMs == null &&
            idx == keyedCues.lastIndex &&
            effectivePositionMs > cue.endMs + ActiveCatchUpGraceMs
        if (catchingUpBehindPlayback) -1 else idx
    }
    val activeKey = if (activeIndex >= 0) keyedCues[activeIndex].key else null

    // Only auto-follow when the active cue's identity genuinely changes while playing (or on first placement / user tap).
    var placed by remember(trackId) { mutableStateOf(false) }
    LaunchedEffect(trackId, activeKey, browsing, pauseAutoFollow, isPlaying, optimisticSeekMs) {
        if (activeKey == null || browsing || pauseAutoFollow) return@LaunchedEffect
        if (placed && !isPlaying && optimisticSeekMs == null) return@LaunchedEffect
        val index = latestCues.indexOfFirst { it.key == activeKey }
        if (index < 0) return@LaunchedEffect
        listState.anchorTranscript(index, if (animated && placed) followSpec else null)
        placed = true
    }

    BoxWithConstraints(modifier) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().transcriptFade(),
            contentPadding = PaddingValues(
                top = maxHeight * TranscriptFadeEdge,
                bottom = maxHeight * 0.45f,
            ),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            itemsIndexed(keyedCues, key = { _, item -> item.key }) { index, item ->
                val cue = item.cue
                val cueSpeakers = cue.allSpeakers
                val prevSpeakers = if (index > 0) keyedCues[index - 1].cue.allSpeakers else emptyList()
                val displaySpeakers = if (cueSpeakers.size == 1 && prevSpeakers == cueSpeakers) {
                    emptyList()
                } else {
                    cueSpeakers
                }
                val distance = if (activeIndex >= 0) abs(index - activeIndex) else Int.MAX_VALUE
                TranscriptCueRow(
                    text = cue.text,
                    speakers = displaySpeakers,
                    distance = distance,
                    hasActive = activeIndex >= 0,
                    browsing = browsing,
                    animated = animated,
                    onClick = {
                        optimisticSeekMs = cue.startMs
                        browsing = false
                        onSeek(cue.startMs)
                    },
                    onLongClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onLongPressCue(cue)
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun TranscriptCueRow(
    text: String,
    speakers: List<String>,
    distance: Int,
    hasActive: Boolean,
    browsing: Boolean,
    animated: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val active = hasActive && distance == 0
    val motion = MaterialTheme.motionScheme
    val targetAlpha = when {
        active -> 1f
        browsing -> 0.78f
        !hasActive -> 0.68f
        distance == 1 -> 0.62f
        else -> 0.42f
    }
    val alpha by animateFloatAsState(
        targetAlpha,
        if (animated) motion.defaultEffectsSpec() else snap(),
        label = "transcriptAlpha",
    )
    val scale by animateFloatAsState(
        if (active) ActiveTranscriptScale else 1f,
        if (animated) motion.defaultSpatialSpec() else snap(),
        label = "transcriptScale",
    )
    val baseColor = MaterialTheme.colorScheme.onSurface
    val color by animateColorAsState(
        if (active) MaterialTheme.colorScheme.primary else baseColor,
        if (animated) motion.defaultEffectsSpec() else snap(),
        label = "transcriptColor",
    )

    // Keep identical font weight across states and apply scale via graphicsLayer so wrapping never shifts row height.
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = TranscriptRowInset)
            .clip(MaterialTheme.shapes.medium)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(
                start = PlayerPagePadding - TranscriptRowInset,
                end = PlayerPagePadding - TranscriptRowInset + 8.dp,
                top = 8.dp,
                bottom = 8.dp,
            ),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (speakers.isNotEmpty()) {
            FlowRow(
                modifier = Modifier.graphicsLayer { this.alpha = alpha },
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                speakers.forEach { name ->
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (active) 0.9f else 0.6f),
                    ) {
                        Text(
                            text = name,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge.copy(
                fontSize = TranscriptFontSize,
                lineHeight = TranscriptLineHeight,
            ),
            color = color,
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = TransformOrigin(0f, 0.5f)
                    this.alpha = alpha
                },
        )
    }
}

/** Soft fade at the top and bottom edges so transcript lines melt out instead of clipping abruptly. */
private fun Modifier.transcriptFade(): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            drawRect(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    TranscriptFadeEdge to Color.Black,
                    1f - TranscriptFadeEdge to Color.Black,
                    1f to Color.Transparent,
                ),
                blendMode = BlendMode.DstIn,
            )
        }

private fun LazyListLayoutInfo.transcriptAnchorOffset(): Int =
    viewportStartOffset + ((viewportEndOffset - viewportStartOffset) * TranscriptAnchor).toInt()

private suspend fun LazyListState.anchorTranscript(index: Int, spec: AnimationSpec<Float>?) {
    repeat(2) {
        val info = layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.index == index }
        if (item == null) {
            scrollToItem(index)
            withFrameNanos { }
            return@repeat
        }
        val delta = (item.offset + item.size / 2 - info.transcriptAnchorOffset()).toFloat()
        if (abs(delta) < 1f) return
        if (spec == null) scrollBy(delta) else animateScrollBy(delta, spec)
        return
    }
}

@Composable
private fun QuickFixGlossaryDialog(
    cueText: String,
    onDismiss: () -> Unit,
    onSave: (wrongWord: String, correctTerm: String) -> Unit,
) {
    var wrong by remember { mutableStateOf("") }
    var right by remember { mutableStateOf("") }
    val canSave = right.trim().isNotEmpty()
    XmAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.transcript_glossary_quick_fix_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    cueText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                )
                XmTextField(
                    value = right,
                    onValueChange = { right = it },
                    label = stringResource(R.string.transcript_glossary_quick_fix_right),
                    placeholder = stringResource(R.string.transcript_glossary_input_placeholder),
                    imeAction = ImeAction.Next,
                    modifier = Modifier.fillMaxWidth(),
                )
                XmTextField(
                    value = wrong,
                    onValueChange = { wrong = it },
                    label = stringResource(R.string.transcript_glossary_quick_fix_wrong),
                    imeAction = ImeAction.Done,
                    onImeAction = { if (canSave) onSave(wrong, right) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    stringResource(R.string.transcript_glossary_quick_fix_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
        confirmButton = {
            Button(
                onClick = { onSave(wrong, right) },
                enabled = canSave,
            ) {
                Text(stringResource(R.string.transcript_glossary_save))
            }
        },
    )
}
