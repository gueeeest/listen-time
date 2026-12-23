@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.marckuku.listentime.ui.screens

import io.github.marckuku.listentime.ui.components.softScrollEdges
import androidx.annotation.StringRes
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.marckuku.listentime.core.designsystem.XmSheet
import io.github.marckuku.listentime.ui.icons.XmIcons
import io.github.marckuku.listentime.R
import io.github.marckuku.listentime.core.designsystem.XmLayout
import io.github.marckuku.listentime.core.media.BookmarkEpisode
import io.github.marckuku.listentime.core.media.PlaybackController
import io.github.marckuku.listentime.core.media.PlaybackPhase
import io.github.marckuku.listentime.core.media.PlaybackQueueState
import io.github.marckuku.listentime.core.media.PlaybackSelection
import io.github.marckuku.listentime.core.download.DownloadTask
import io.github.marckuku.listentime.download.DownloadActions
import io.github.marckuku.listentime.core.media.PlaybackSkipSeconds
import io.github.marckuku.listentime.core.media.PlaybackState
import io.github.marckuku.listentime.core.media.SleepTimerState
import io.github.marckuku.listentime.core.model.AlbumSkip
import io.github.marckuku.listentime.core.protocol.XmlyTranscript
import io.github.marckuku.listentime.core.speech.EpisodeTranscriptionState
import io.github.marckuku.listentime.core.speech.GlossaryCorrector
import io.github.marckuku.listentime.core.speech.TranscriptManager
import io.github.marckuku.listentime.speech.AutoTranscriptCoordinator
import io.github.marckuku.listentime.library.CommentActions
import io.github.marckuku.listentime.library.LibraryActions
import io.github.marckuku.listentime.ui.components.FloatingSheet
import io.github.marckuku.listentime.ui.components.FloatingSheetHeader
import io.github.marckuku.listentime.ui.components.LocalAppSnackbar
import io.github.marckuku.listentime.ui.components.Cover
import io.github.marckuku.listentime.ui.components.DetailArtworkBackdrop
import io.github.marckuku.listentime.ui.components.DetailTopBarHeight
import io.github.marckuku.listentime.ui.components.DownloadButton
import io.github.marckuku.listentime.ui.components.ModeSwitch
import io.github.marckuku.listentime.ui.components.PlayerDockItem
import io.github.marckuku.listentime.ui.components.PlayerGlassDock
import io.github.marckuku.listentime.ui.components.PlayerGlassIconButton
import io.github.marckuku.listentime.ui.components.PlayerMetaHeader
import io.github.marckuku.listentime.ui.components.PlayerQuietAction
import io.github.marckuku.listentime.ui.components.DualStagePlayerContainer
import io.github.marckuku.listentime.ui.components.DualStagePlayerTopBar
import io.github.marckuku.listentime.ui.components.PlayerStageLayout
import io.github.marckuku.listentime.ui.components.SettingsTone
import io.github.marckuku.listentime.ui.components.SettingsToneBadge
import io.github.marckuku.listentime.ui.components.SettlingPager
import io.github.marckuku.listentime.ui.components.TopGlassIconButton
import io.github.marckuku.listentime.ui.components.UnifiedPlayButton
import io.github.marckuku.listentime.ui.components.UnifiedPlayerCover
import io.github.marckuku.listentime.ui.components.UnifiedPlayerPadding
import io.github.marckuku.listentime.ui.components.UnifiedPlayerPageWidth
import io.github.marckuku.listentime.ui.components.UnifiedPlayerSeekBar
import io.github.marckuku.listentime.ui.components.formatDuration
import io.github.marckuku.listentime.ui.components.pressable
import io.github.marckuku.listentime.ui.components.quietClickable
import io.github.marckuku.listentime.ui.components.sheetRaisedSurfaceColor
import io.github.marckuku.listentime.ui.components.splicedItemShape
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** A full-height sheet so closing the player does not navigate away from the page under it. */
@Composable
internal fun PlayerSheet(
    playback: PlaybackController,
    onDismiss: () -> Unit,
    onOpenAlbum: (String) -> Unit,
    onOpenAnchor: (albumId: String, uid: String?) -> Unit,
    onAccounts: () -> Unit,
    transcript: XmlyTranscript? = null,
    speech: TranscriptManager? = null,
    transcriptCoordinator: AutoTranscriptCoordinator? = null,
    libraryActions: LibraryActions? = null,
    comments: CommentActions? = null,
    downloads: DownloadActions? = null,
    initialPage: PlayerPage = PlayerPage.Playing,
    onPageChange: (PlayerPage) -> Unit = {},
) {
    val state by playback.state.collectAsStateWithLifecycle()
    val queue by playback.queue.collectAsStateWithLifecycle()
    val speed by playback.speed.collectAsStateWithLifecycle()
    val sleep by playback.sleepTimer.collectAsStateWithLifecycle()
    val skip by playback.skip.collectAsStateWithLifecycle()
    val volume by playback.volume.collectAsStateWithLifecycle()
    val muted by playback.muted.collectAsStateWithLifecycle()
    val sheet = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val scope = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }
    fun closeThen(next: () -> Unit = {}) {
        if (closing) return
        closing = true
        scope.launch {
            try {
                sheet.hide()
                if (!sheet.isVisible) {
                    onDismiss()
                    next()
                }
            } finally {
                if (sheet.isVisible) closing = false
            }
        }
    }
    val prompt = rememberDownloadPrompt(downloads)
    val noTasks = remember { MutableStateFlow(emptyList<DownloadTask>()) }
    val downloadTasks by (downloads?.tasks ?: noTasks).collectAsStateWithLifecycle()
    fun downloadEpisode(episode: PlaybackSelection) {
        val total = maxOf(episode.album.trackCount, episode.track.officialPosition ?: 0)
        prompt?.request(episode.album, total) { listOf(episode.track) }
    }
    XmSheet(
        onDismissRequest = onDismiss,
        sheetState = sheet,
        sheetMaxWidth = Dp.Unspecified,
        shape = RectangleShape,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        scrimColor = Color.Transparent,
        dragHandle = null,
        // The artwork fills the sheet while the controls apply the insets themselves.
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
    ) {
        val episode = state.selection
        val episodeLibrary = rememberEpisodeLibrary(episode, libraryActions)
        val bookmarkEpisode = playback.bookmarkEpisode()
        var showActions by remember(episode?.album?.id, episode?.track?.id) { mutableStateOf(false) }
        var showQueue by remember(episode?.album?.id) { mutableStateOf(false) }
        var showBookmarks by remember(bookmarkEpisode) { mutableStateOf<BookmarkEpisode?>(null) }
        var showSpeed by remember { mutableStateOf(false) }
        var showSleep by remember { mutableStateOf(false) }
        var showSkip by remember { mutableStateOf(false) }
        var showVolume by remember { mutableStateOf(false) }
        var showTranscriptSettings by remember(episode?.album?.id, episode?.track?.id) { mutableStateOf(false) }
        var hasOfficialTranscript by remember(episode?.track?.id) { mutableStateOf(false) }
        var preferGeneratedTranscript by remember(episode?.track?.id) { mutableStateOf(false) }
    var preferRefinedTranscript by remember(episode?.track?.id) { mutableStateOf(true) }
        fun startEpisodeTranscription(target: PlaybackSelection, resetExisting: Boolean = false) {
            transcriptCoordinator?.startManual(
                albumId = target.album.id,
                trackId = target.track.id,
                anchorPositionMs = state.positionMs,
                resetExisting = resetExisting,
            )
        }
        val episodeDownload = episode?.let { current -> downloadTasks.firstOrNull { it.trackId == current.track.id } }
        // Passively observe cached or in-progress timed ASR cues for the live single-line preview.
        LaunchedEffect(episode?.track?.id, speech) {
            episode?.track?.id?.let { speech?.loadCached(it) }
        }
        val allSpeechStates = speech?.states?.collectAsStateWithLifecycle()?.value.orEmpty()
        val allGlossaries = speech?.glossaries?.glossaries?.collectAsStateWithLifecycle()?.value.orEmpty()
        val timedCues = remember(episode?.track?.id, episode?.album?.id, allSpeechStates, allGlossaries) {
            val trackId = episode?.track?.id ?: return@remember emptyList()
            val raw = when (val st = allSpeechStates[trackId]) {
                is EpisodeTranscriptionState.Ready -> st.transcript.cues
                is EpisodeTranscriptionState.Running -> st.cues
                else -> emptyList()
            }
            if (raw.isEmpty()) emptyList()
            else GlossaryCorrector.applyToCues(raw, allGlossaries[episode.album.id]?.entries.orEmpty())
        }
        val activeTranscriptLine = remember(timedCues, state.positionMs) {
            if (timedCues.isEmpty()) null
            else (timedCues.lastOrNull { it.startMs <= state.positionMs } ?: timedCues.firstOrNull())?.text?.takeIf { it.isNotBlank() }
        }
        // 播放, 文稿 and 评论 are three pages a finger can swipe between; the headings follow the swipe.
        val pager = rememberPagerState(initialPage = initialPage.ordinal) { PlayerPage.entries.size }
        val currentPagerPage = PlayerPage.entries[pager.currentPage]
        var dualCompanionTab by rememberSaveable {
            mutableStateOf(if (initialPage == PlayerPage.Comments) PlayerPage.Comments else PlayerPage.Transcript)
        }
        var showDualCompanion by rememberSaveable { mutableStateOf(true) }
        LaunchedEffect(currentPagerPage) { onPageChange(currentPagerPage) }
        DisposableEffect(transcriptCoordinator) {
            onDispose { transcriptCoordinator?.setTranscriptPageVisible(false) }
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val isDualStage = maxWidth >= 840.dp && maxHeight >= 480.dp
            val transcriptVisible = episode != null && (
                if (isDualStage) showDualCompanion && dualCompanionTab == PlayerPage.Transcript
                else currentPagerPage == PlayerPage.Transcript
            )
            LaunchedEffect(transcriptVisible, episode?.track?.id, transcriptCoordinator) {
                transcriptCoordinator?.setTranscriptPageVisible(transcriptVisible)
            }
            if (episode?.coverUrl != null) {
                DetailArtworkBackdrop(
                    episode.coverUrl, Modifier.fillMaxWidth().height((maxHeight * 0.68f).coerceAtMost(540.dp)),
                )
            }
            // ModalBottomSheet consumes more of the top inset as it moves. Keep the full-screen
            // player's padding relative to the window so the controls travel with the artwork.
            Column(Modifier.fillMaxSize().padding(WindowInsets.safeDrawing.asPaddingValues())) {
                val currentPage = PlayerPage.entries[pager.currentPage]
                if (isDualStage && episode != null) {
                    DualStagePlayerTopBar(
                        onMinimize = { closeThen() },
                        showCompanion = showDualCompanion,
                        onToggleCompanion = { showDualCompanion = !showDualCompanion },
                    )
                } else {
                    PlayerTopBar(
                        hasEpisode = episode != null,
                        onMinimize = { closeThen() },
                        page = currentPage,
                        onPage = { target -> scope.launch { pager.animateScrollToPage(target.ordinal) } },
                        trailing = if (episode != null && currentPage == PlayerPage.Transcript && speech != null) {
                            {
                                TopGlassIconButton(
                                    icon = XmIcons.Outlined.Tune,
                                    contentDescription = stringResource(R.string.player_transcript_settings),
                                    onClick = { showTranscriptSettings = true },
                                )
                            }
                        } else {
                            null
                        },
                    )
                }
                if (episode == null) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text(stringResource(R.string.mini_player_idle), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    val renderTranscript: @Composable () -> Unit = {
                        if (transcript != null) {
                            TranscriptPanel(
                                albumId = episode.album.id,
                                albumTitle = episode.album.title.ifBlank { episode.track.albumTitle },
                                trackId = episode.track.id,
                                positionMs = state.positionMs,
                                isPlaying = state.wantsToPlay && state.phase != PlaybackPhase.Ended,
                                transcript = transcript,
                                speech = speech,
                                preferGenerated = preferGeneratedTranscript,
                                preferRefined = preferRefinedTranscript,
                                onPreferRefined = { preferRefinedTranscript = it },
                                fetchOfficial = { id, force ->
                                    transcriptCoordinator?.officialManuscript(id, forceRefresh = force)
                                        ?: transcript.manuscript(id)
                                },
                                onOfficialLoaded = { hasOfficialTranscript = it },
                                onRequestTranscribe = { startEpisodeTranscription(episode) },
                                onRequestRefine = {
                                    preferGeneratedTranscript = true
                                    preferRefinedTranscript = true
                                    speech?.refineEpisode(
                                        albumId = episode.album.id,
                                        albumTitle = episode.album.title.ifBlank { episode.track.albumTitle },
                                        trackId = episode.track.id,
                                        episodeTitle = episode.track.title,
                                        albumIntro = episode.album.intro,
                                        resetExisting = false,
                                    )
                                },
                                onSeek = { targetMs -> playback.seekTo(targetMs) },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                    val renderStage: @Composable (Boolean) -> Unit = { allowSplit ->
                        PlayerStageLayout(
                            cover = { UnifiedPlayerCover(episode.coverUrl, playing = state.wantsToPlay) },
                            meta = {
                                val fav = episodeLibrary.favorite == true
                                PlayerMetaHeader(
                                    title = episode.title,
                                    subtitle = episode.subtitle,
                                    onOpenSubtitle = { closeThen { onOpenAlbum(episode.album.id) } },
                                    subtitleAction = R.string.player_view_album,
                                    trailing = {
                                        PlayerGlassIconButton(
                                            icon = if (fav) XmIcons.Filled.Favorite else XmIcons.Outlined.FavoriteBorder,
                                            contentDescription = stringResource(R.string.player_favorite),
                                            onClick = episodeLibrary.onFavorite,
                                            enabled = episodeLibrary.available && episodeLibrary.favorite != null,
                                            tint = if (fav) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                        )
                                    },
                                    showPreviewSlot = timedCues.isNotEmpty() && !(isDualStage && showDualCompanion),
                                    previewLine = activeTranscriptLine,
                                    onOpenPreview = {
                                        if (isDualStage) {
                                            dualCompanionTab = PlayerPage.Transcript
                                            showDualCompanion = true
                                        } else {
                                            scope.launch { pager.animateScrollToPage(PlayerPage.Transcript.ordinal) }
                                        }
                                    },
                                    previewAction = R.string.player_page_transcript,
                                )
                            },
                            controls = {
                                PlayerControls(
                                    state = state,
                                    queue = queue,
                                    speed = speed,
                                    sleep = sleep,
                                    volumeHighlighted = muted || volume != 1f,
                                    muted = muted,
                                    playback = playback,
                                    onOpenQueue = {
                                        if (!showQueue && !showSpeed && !showSleep && !showVolume && !showActions && showBookmarks == null && !showTranscriptSettings) {
                                            showQueue = true
                                        }
                                    },
                                    onOpenSpeed = {
                                        if (!showQueue && !showSpeed && !showSleep && !showVolume && !showActions && showBookmarks == null && !showTranscriptSettings) {
                                            showSpeed = true
                                        }
                                    },
                                    onOpenSleep = {
                                        if (!showQueue && !showSpeed && !showSleep && !showVolume && !showActions && showBookmarks == null && !showTranscriptSettings) {
                                            showSleep = true
                                        }
                                    },
                                    onOpenBookmarks = {
                                        if (!showQueue && !showSpeed && !showSleep && !showVolume && !showActions && showBookmarks == null && !showTranscriptSettings) {
                                            showBookmarks = playback.bookmarkEpisode()
                                        }
                                    },
                                    onOpenVolume = {
                                        if (!showQueue && !showSpeed && !showSleep && !showVolume && !showActions && showBookmarks == null && !showTranscriptSettings) {
                                            showVolume = true
                                        }
                                    },
                                    onMore = {
                                        if (!showQueue && !showSpeed && !showSleep && !showVolume && !showActions && showBookmarks == null && !showTranscriptSettings) {
                                            showActions = true
                                        }
                                    },
                                    download = EpisodeDownload(
                                        task = episodeDownload,
                                        onDownload = { downloadEpisode(episode) },
                                        onPause = { scope.launch { downloads?.pause(episode.track.id) } },
                                        onResume = { scope.launch { downloads?.resume(episode.track.id) } },
                                    ),
                                    onAccounts = { closeThen(onAccounts) },
                                )
                            },
                            modifier = Modifier.fillMaxSize(),
                            allowHorizontalSplit = allowSplit,
                        )
                    }
                    if (isDualStage) {
                        DualStagePlayerContainer(
                            tabs = listOf(PlayerPage.Transcript, PlayerPage.Comments),
                            selectedTab = dualCompanionTab,
                            onSelectTab = { dualCompanionTab = it },
                            tabLabel = { stringResource(it.label) },
                            showCompanion = showDualCompanion,
                            stage = renderStage,
                            companion = { tab ->
                                when (tab) {
                                    PlayerPage.Transcript -> renderTranscript()
                                    PlayerPage.Comments -> PlayerComments(episode.track, comments, Modifier.fillMaxSize())
                                    PlayerPage.Playing -> renderTranscript()
                                }
                            },
                            companionTrailing = if (dualCompanionTab == PlayerPage.Transcript && speech != null) {
                                {
                                    TopGlassIconButton(
                                        icon = XmIcons.Outlined.Tune,
                                        contentDescription = stringResource(R.string.player_transcript_settings),
                                        onClick = { showTranscriptSettings = true },
                                    )
                                }
                            } else null,
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                        )
                    } else {
                        SettlingPager(pager, Modifier.weight(1f).fillMaxWidth()) { index ->
                            when (PlayerPage.entries[index]) {
                                PlayerPage.Transcript -> PlayerPageFrame { renderTranscript() }
                                PlayerPage.Comments -> PlayerPageFrame { PlayerComments(episode.track, comments, Modifier.fillMaxSize()) }
                                PlayerPage.Playing -> renderStage(true)
                            }
                        }
                    }
                }
            }

            LocalAppSnackbar.current?.let { host ->
                SnackbarHost(host, Modifier.align(Alignment.BottomCenter).padding(WindowInsets.safeDrawing.asPaddingValues()))
            }
        }
        if (showActions && episode != null) {
            PlayerActionsSheet(
                onDismiss = { showActions = false },
                onOpenAlbum = { closeThen { onOpenAlbum(episode.album.id) } },
                onOpenAnchor = { closeThen { onOpenAnchor(episode.album.id, episode.album.anchorUid) } },
                skip = skip,
                onOpenSkip = { showSkip = true },
                volume = volume,
                muted = muted,
                onOpenVolume = { showVolume = true },
                canGoToStart = state.canSeek && state.positionMs > 0,
                onGoToStart = {
                    // Playback may have changed while the sheet was closing.
                    if (playback.state.value.selection == episode) playback.goToStart()
                },
            )
        }
        if (showQueue && episode != null) {
            PlayerQueueSheet(
                queue, onSelect = playback::playQueued, onCheckNew = playback::checkNewEpisodes,
                onLoadMore = playback::loadMoreQueue, onDismiss = { showQueue = false },
            )
        }
        if (bookmarkEpisode != null && showBookmarks == bookmarkEpisode) {
            PlayerBookmarksSheet(playback, bookmarkEpisode, state.canSeek, onDismiss = { showBookmarks = null })
        }
        if (showSkip && episode != null) {
            PlayerSkipSheet(
                skip = skip,
                durationMs = state.durationMs,
                loadSuggestion = playback::skipRecommendation,
                onSkip = { playback.setSkip(episode.album.id, it) },
                onDismiss = { showSkip = false },
            )
        }
        if (showVolume && episode != null) {
            PlayerVolumeSheet(volume, muted, onVolume = playback::setVolume, onMuted = playback::setMuted, onDismiss = { showVolume = false })
        }
        if (showSpeed && episode != null) {
            PlayerSpeedSheet(speed, onSpeed = playback::setSpeed, onDismiss = { showSpeed = false })
        }
        if (showSleep && episode != null) {
            PlayerSleepSheet(
                timer = sleep,
                initialMinutes = playback.lastSleepMinutes(),
                onMinutes = playback::startSleepTimer,
                onEpisodeEnd = playback::sleepAtEpisodeEnd,
                onOff = playback::cancelSleepTimer,
                onDismiss = { showSleep = false },
                onAddMinutes = playback::extendSleepTimer,
            )
        }
        if (showTranscriptSettings && episode != null && speech != null) {
            PlayerTranscriptSettingsSheet(
                albumId = episode.album.id,
                albumTitle = episode.album.title.ifBlank { episode.track.albumTitle },
                episodeTitle = episode.track.title,
                albumIntro = episode.album.intro,
                trackId = episode.track.id,
                hasOfficialTranscript = hasOfficialTranscript,
                preferGenerated = preferGeneratedTranscript,
                onPreferGenerated = { preferGeneratedTranscript = it },
                onPreferRefined = { preferRefinedTranscript = it },
                speech = speech,
                onTranscribe = { startEpisodeTranscription(episode, resetExisting = true) },
                onDismiss = { showTranscriptSettings = false },
            )
        }

    }
    DownloadPromptHost(prompt)
}

/** The player's pages, in the order they swipe. */
internal enum class PlayerPage(@StringRes val label: Int) {
    Playing(R.string.player_page_playing),
    Transcript(R.string.player_page_transcript),
    Comments(R.string.player_page_comments),
}

/** 文稿 and 评论 keep to the column the cover and controls use, over the same backdrop. */
@Composable
internal fun PlayerPageFrame(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = PlayerPageWidth).fillMaxSize()) { content() }
    }
}

/** The episode's download state and what its button does in each. */
private class EpisodeDownload(
    val task: DownloadTask?,
    val onDownload: () -> Unit,
    val onPause: () -> Unit,
    val onResume: () -> Unit,
)

/** Minimize on the left and the page headings in the middle, styled like 发现's. */
@Composable
private fun PlayerTopBar(
    hasEpisode: Boolean,
    page: PlayerPage,
    onMinimize: () -> Unit,
    onPage: (PlayerPage) -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) =
    PlayerTopBar(
        pages = if (hasEpisode) PlayerPage.entries else emptyList(), page = page, label = { stringResource(it.label) },
        onMinimize = onMinimize, onPage = onPage, trailing = trailing,
    )

/** Minimize on the left and the page headings in the middle; all three players use it. */
@Composable
internal fun <T> PlayerTopBar(
    pages: List<T>,
    page: T,
    label: @Composable (T) -> String,
    onMinimize: () -> Unit,
    onPage: (T) -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().height(DetailTopBarHeight).padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TopGlassIconButton(
            icon = XmIcons.Filled.KeyboardArrowDown,
            contentDescription = stringResource(R.string.player_minimize),
            onClick = onMinimize,
        )
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            if (pages.isNotEmpty()) {
                ModeSwitch(
                    items = pages,
                    selected = page,
                    label = label,
                    onSelect = onPage,
                    textStyle = MaterialTheme.typography.titleMedium,
                )
            }
        }
        if (trailing != null) {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { trailing() }
        } else {
            Spacer(Modifier.size(48.dp))
        }
    }
}

/**
 * Portrait keeps the controls at the bottom and gives the cover the largest square left above them; when even the
 * smallest cover does not fit (short screens, large text) the page scrolls. Wide screens put the cover beside them.
 */
@Composable
internal fun PlayerLayout(cover: @Composable () -> Unit, controls: @Composable () -> Unit, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.TopCenter) {
        val viewport = maxHeight
        val scroll = rememberScrollState()
        if (maxWidth >= 560.dp && maxWidth > viewport * 1.25f) {
            Row(
                Modifier.widthIn(max = 900.dp).fillMaxWidth().softScrollEdges(scroll, overArtwork = true).verticalScroll(scroll).heightIn(min = viewport)
                    .padding(start = 28.dp, end = 28.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(32.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(minOf(320.dp, (viewport - 20.dp).coerceAtLeast(120.dp)))) { cover() }
                }
                Box(Modifier.weight(1f)) { controls() }
            }
        } else {
            Layout(
                content = {
                    Box { cover() }
                    Box { controls() }
                },
                modifier = Modifier.widthIn(max = PlayerPageWidth).fillMaxWidth().softScrollEdges(scroll, overArtwork = true).verticalScroll(scroll).padding(horizontal = PlayerPagePadding),
            ) { measurables, constraints ->
                val controlsPlaceable = measurables[1].measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
                val gap = CoverGap.roundToPx()
                val bottom = PlayerBottomPadding.roundToPx()
                val largest = minOf(MaxCover.roundToPx(), constraints.maxWidth)
                val room = viewport.roundToPx() - controlsPlaceable.height - bottom - gap * 2
                val edge = room.coerceIn(minOf(MinCover.roundToPx(), largest), largest)
                val coverPlaceable = measurables[0].measure(Constraints.fixed(edge, edge))
                val height = maxOf(viewport.roundToPx(), edge + gap * 2 + controlsPlaceable.height + bottom)
                val controlsTop = height - bottom - controlsPlaceable.height
                layout(constraints.maxWidth, height) {
                    coverPlaceable.place((constraints.maxWidth - edge) / 2, (controlsTop - edge) / 2)
                    controlsPlaceable.place(0, controlsTop)
                }
            }
        }
    }
}

/** The cover eases back a little with a spring while paused. */
@Composable
internal fun PlayerCover(artwork: String?, playing: Boolean) = UnifiedPlayerCover(artwork, playing)

/**
 * Top to bottom: direct episode actions, M3E seek bar, transport controls, playback errors, and the Liquid Glass
 * listening dock (queue, speed, sleep timer).
 */
@Composable
private fun PlayerControls(
    state: PlaybackState,
    queue: PlaybackQueueState,
    speed: Float,
    sleep: SleepTimerState,
    volumeHighlighted: Boolean,
    muted: Boolean,
    playback: PlaybackController,
    onOpenQueue: () -> Unit,
    onOpenSpeed: () -> Unit,
    onOpenSleep: () -> Unit,
    onOpenBookmarks: () -> Unit,
    onOpenVolume: () -> Unit,
    download: EpisodeDownload,
    onMore: () -> Unit,
    onAccounts: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        EpisodeActions(
            download = download,
            onOpenBookmarks = onOpenBookmarks,
            bookmarksAvailable = state.canSeek,
            onOpenVolume = onOpenVolume,
            volumeHighlighted = volumeHighlighted,
            muted = muted,
            onMore = onMore,
        )
        SeekBar(state, playback::seekTo, Modifier.padding(top = 6.dp))
        TransportControls(state, queue, playback, Modifier.padding(top = 10.dp))
        PlaybackErrors(state, queue, onAccounts)
        ListeningTools(
            hasQueue = queue.items.isNotEmpty(),
            speed = speed,
            sleep = sleep,
            onOpenQueue = onOpenQueue,
            onOpenSpeed = onOpenSpeed,
            onOpenSleep = onOpenSleep,
            modifier = Modifier.padding(top = 18.dp),
        )
    }
}

@Composable
private fun EpisodeActions(
    download: EpisodeDownload,
    onOpenBookmarks: () -> Unit,
    bookmarksAvailable: Boolean,
    onOpenVolume: () -> Unit,
    volumeHighlighted: Boolean,
    muted: Boolean,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        PlayerQuietAction(XmIcons.Outlined.BookmarkAdd, R.string.player_bookmarks, onOpenBookmarks, enabled = bookmarksAvailable)
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            DownloadButton(download.task, download.onDownload, download.onPause, download.onResume)
        }
        PlayerQuietAction(
            icon = if (muted) XmIcons.Outlined.VolumeOff else XmIcons.Outlined.VolumeUp,
            label = R.string.player_volume,
            onClick = onOpenVolume,
            highlighted = volumeHighlighted,
        )
        PlayerQuietAction(XmIcons.Outlined.MoreHoriz, R.string.player_more, onMore)
    }
}

@Composable
internal fun RowScope.PlayerAction(icon: ImageVector, @StringRes label: Int, onClick: () -> Unit, enabled: Boolean = true) =
    PlayerQuietAction(icon, label, onClick, enabled = enabled)

/** M3E 5dp rounded progress track with vertical capsule thumb and tabular timestamps below. */
@Composable
private fun SeekBar(state: PlaybackState, onSeek: (Long) -> Unit, modifier: Modifier = Modifier) =
    PlayerSeekBar(state.positionMs, state.durationMs, state.canSeek, state.selection?.track?.id, onSeek, modifier)

/** The unified seek bar shared by all three players; [trackId] resets a drag when what is playing changes. */
@Composable
internal fun PlayerSeekBar(
    positionMs: Long,
    durationMs: Long,
    enabled: Boolean,
    trackId: Any?,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) = UnifiedPlayerSeekBar(positionMs, durationMs, enabled, trackId, onSeek, modifier)

/** Seek back, previous episode, play/pause, next episode, seek forward. */
@Composable
private fun TransportControls(
    state: PlaybackState,
    queue: PlaybackQueueState,
    playback: PlaybackController,
    modifier: Modifier = Modifier,
) {
    val canChange = queue.currentTrackId != null && !queue.isLoading
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SeekButton(forward = false, enabled = state.canSeek, onClick = playback::skipBack)
        PlayerSkipButton(forward = false, enabled = canChange, onClick = playback::previousEpisode)
        MainPlaybackButton(state, queue.isLoading, playback::toggle)
        PlayerSkipButton(forward = true, enabled = canChange && queue.hasNext, onClick = playback::nextEpisode)
        SeekButton(forward = true, enabled = state.canSeek, onClick = playback::skipForward)
    }
}

@Composable
private fun PlaybackErrors(state: PlaybackState, queue: PlaybackQueueState, onAccounts: () -> Unit) {
    val queueError = queue.errorCode
    val playError = state.errorCode
    if (queueError == null && playError == null) return
    Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (queueError != null) {
            Text(
                stringResource(playbackMessage(queueError)),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
            )
        }
        if (playError != null) {
            Text(stringResource(playbackMessage(playError)), color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
            if (playError in AccountErrors) TextButton(onAccounts) { Text(stringResource(R.string.account_manage)) }
        }
    }
}

/**
 * Floating static Liquid Glass tool island for queue, speed, optional stop, and sleep timer.
 * Non-default speed and active timers highlight inside the glass dock with tabular numbers.
 */
@Composable
internal fun ListeningTools(
    hasQueue: Boolean,
    speed: Float,
    sleep: SleepTimerState,
    onOpenQueue: () -> Unit,
    onOpenSpeed: () -> Unit,
    onOpenSleep: () -> Unit,
    modifier: Modifier = Modifier,
    @StringRes queueLabel: Int = R.string.player_queue,
    @StringRes speedLabelRes: Int = R.string.player_speed,
    @StringRes endLabel: Int = R.string.player_sleep_episode_end_short,
    queueIcon: ImageVector = XmIcons.Outlined.QueueMusic,
    onStop: (() -> Unit)? = null,
) {
    val queueText = stringResource(queueLabel)
    val speedChanged = speed != 1f
    val speedText = if (!speedChanged) stringResource(speedLabelRes)
    else stringResource(R.string.player_speed_value, speedLabel(speed))
    val sleepLabel = sleep.remainingMs?.let { formatDuration(it / 1000.0) }
        ?: stringResource(if (sleep.atEpisodeEnd) endLabel else R.string.player_sleep)
    PlayerGlassDock(modifier = modifier) {
        PlayerDockItem(
            onClick = onOpenQueue,
            contentDescription = queueText,
            icon = queueIcon,
            label = queueText,
            enabled = hasQueue,
        )
        PlayerDockItem(
            onClick = onOpenSpeed,
            contentDescription = speedText,
            icon = if (speedChanged) null else XmIcons.Outlined.Speed,
            label = speedText,
            highlighted = speedChanged,
        )
        PlayerDockItem(
            onClick = onOpenSleep,
            contentDescription = sleepLabel,
            icon = if (sleep.active) XmIcons.Filled.Timer else XmIcons.Outlined.Timer,
            label = sleepLabel,
            highlighted = sleep.active,
        )
        if (onStop != null) {
            val stopLabel = stringResource(R.string.book_tts_stop)
            PlayerDockItem(
                onClick = onStop,
                contentDescription = stopLabel,
                icon = XmIcons.Outlined.Close,
                label = stopLabel,
                danger = true,
            )
        }
    }
}

@Composable
internal fun PlayerSkipButton(
    forward: Boolean, enabled: Boolean, onClick: () -> Unit,
    @StringRes label: Int = if (forward) R.string.player_next_episode else R.string.player_previous_episode,
) {
    val desc = stringResource(label)
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .pressable(onClick = onClick, enabled = enabled, role = Role.Button, onClickLabel = desc),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (forward) XmIcons.Filled.SkipNext else XmIcons.Filled.SkipPrevious,
            desc,
            Modifier.size(32.dp),
            tint = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.36f),
        )
    }
}

@Composable
private fun PlayerActionsSheet(
    onDismiss: () -> Unit,
    onOpenAlbum: () -> Unit,
    onOpenAnchor: () -> Unit,
    skip: AlbumSkip,
    onOpenSkip: () -> Unit,
    volume: Float,
    muted: Boolean,
    onOpenVolume: () -> Unit,
    canGoToStart: Boolean,
    onGoToStart: () -> Unit,
) {
    PlayerMoreSheet(onDismiss) { choose ->
        MoreRow(XmIcons.Outlined.Album, R.string.player_view_album, { choose(onOpenAlbum) }, index = 0, total = 5, tone = SettingsTone.Listen)
        MoreRow(XmIcons.Outlined.Person, R.string.player_view_anchor, { choose(onOpenAnchor) }, index = 1, total = 5, tone = SettingsTone.Neutral)
        MoreRow(
            XmIcons.Outlined.ContentCut, R.string.player_skip_title, { choose(onOpenSkip) },
            supporting = if (skip.isOff) stringResource(R.string.player_skip_off)
            else stringResource(R.string.player_skip_value, skip.introSeconds, skip.outroSeconds),
            highlighted = !skip.isOff,
            index = 2,
            total = 5,
            tone = SettingsTone.Amber,
        )
        MoreRow(
            if (muted) XmIcons.Outlined.VolumeOff else XmIcons.Outlined.VolumeUp,
            R.string.player_volume, { choose(onOpenVolume) },
            supporting = if (muted) stringResource(R.string.player_volume_muted)
            else stringResource(R.string.player_volume_value, volumePercent(volume)),
            highlighted = muted || volume != 1f,
            index = 3,
            total = 5,
            tone = SettingsTone.Listen,
        )
        MoreRow(
            XmIcons.Filled.Replay, R.string.player_go_to_start, { choose(onGoToStart) },
            enabled = canGoToStart, chevron = false,
            index = 4,
            total = 5,
            tone = SettingsTone.Neutral,
        )
    }
}

@Composable
internal fun PlayerMoreSheet(
    onDismiss: () -> Unit,
    content: @Composable (choose: (() -> Unit) -> Unit) -> Unit,
) {
    val sheet = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val scope = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }

    fun select(action: () -> Unit) {
        if (closing || sheet.targetValue == SheetValue.Hidden) return
        closing = true
        scope.launch {
            try {
                sheet.hide()
                if (!sheet.isVisible) {
                    onDismiss()
                    action()
                }
            } finally {
                closing = false
            }
        }
    }

    FloatingSheet(
        onDismiss = onDismiss,
        sheetState = sheet,
        scrollable = true,
        verticalSpacing = 12.dp,
    ) { dismiss ->
        FloatingSheetHeader(title = stringResource(R.string.player_more), onDismiss = dismiss)
        Column(verticalArrangement = Arrangement.spacedBy(2.5.dp)) {
            content(::select)
        }
    }
}

/** One spliced entry of the 更多 floating sheet: 36×36 tinted badge, title, optional supporting line, zero ripple. */
@Composable
internal fun MoreRow(
    icon: ImageVector,
    @StringRes title: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    supporting: String? = null,
    highlighted: Boolean = false,
    chevron: Boolean = true,
    index: Int = 0,
    total: Int = 1,
    tone: SettingsTone = SettingsTone.Neutral,
) {
    val colors = MaterialTheme.colorScheme
    val faded = if (enabled) 1f else 0.38f
    val shape = splicedItemShape(index, total)
    Row(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(sheetRaisedSurfaceColor())
            .quietClickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SettingsToneBadge(icon = icon, tone = tone, modifier = Modifier.graphicsLayer { alpha = faded })
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                stringResource(title),
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp),
                fontWeight = FontWeight.Medium,
                color = colors.onSurface.copy(alpha = faded),
            )
            if (supporting != null) {
                Text(
                    supporting,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (highlighted) colors.primary else colors.onSurfaceVariant.copy(alpha = faded),
                )
            }
        }
        if (chevron) {
            Icon(
                XmIcons.Filled.KeyboardArrowRight,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = colors.onSurfaceVariant.copy(alpha = faded),
            )
        }
    }
}
@Composable
private fun SeekButton(forward: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val description = stringResource(
        if (forward) R.string.player_seek_forward else R.string.player_seek_back, PlaybackSkipSeconds,
    )
    val tint = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.36f)
    Box(
        modifier = Modifier
            .size(SeekButtonSize)
            .clip(CircleShape)
            .pressable(onClick = onClick, enabled = enabled, role = Role.Button, onClickLabel = description),
        contentAlignment = Alignment.Center,
    ) {
        SeekGlyph(PlaybackSkipSeconds, forward, tint)
    }
}

/**
 * A thin ring open on the side it seeks toward (left for back, right for forward), with an arrowhead pointing into the
 * gap and the interval centred inside. Forward mirrors the arc only, so the number still reads normally.
 */
@Composable
private fun SeekGlyph(seconds: Int, forward: Boolean, color: Color) {
    Box(Modifier.size(SeekGlyphSize), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val mirror = if (forward) -1f else 1f
            val cx = size.width / 2f
            val cy = size.height / 2f
            val radius = size.width * 0.36f
            fun ring(deg: Float): Offset {
                val rad = Math.toRadians(deg.toDouble())
                return Offset(cx + mirror * radius * cos(rad).toFloat(), cy + radius * sin(rad).toFloat())
            }
            val steps = 48
            val arc = Path()
            for (i in 0..steps) {
                val p = ring(SeekArcStart + SeekArcSweep * i / steps)
                if (i == 0) arc.moveTo(p.x, p.y) else arc.lineTo(p.x, p.y)
            }
            drawPath(arc, color, style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))

            // The arc ends at the upper edge of the gap; the arrowhead points along the direction of travel, into the gap.
            val endRad = Math.toRadians((SeekArcStart + SeekArcSweep).toDouble())
            val tip = ring(SeekArcStart + SeekArcSweep)
            val dir = Offset(mirror * sin(endRad).toFloat(), -cos(endRad).toFloat())
            val across = Offset(-dir.y, dir.x)
            val length = 4.dp.toPx()
            val half = 3.dp.toPx()
            val head = Path().apply {
                moveTo(tip.x + dir.x * length, tip.y + dir.y * length)
                lineTo(tip.x + across.x * half, tip.y + across.y * half)
                lineTo(tip.x - across.x * half, tip.y - across.y * half)
                close()
            }
            drawPath(head, color)
        }
        Text(
            "$seconds", Modifier.clearAndSetSemantics {},
            color = color, style = MaterialTheme.typography.labelMedium, fontSize = 10.sp, lineHeight = 10.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun MainPlaybackButton(state: PlaybackState, loadingQueue: Boolean, onClick: () -> Unit) =
    PlayerPlayButton(state.phase, state.wantsToPlay, loadingQueue, onClick)

/** The large play / pause button shared across all three players. */
@Composable
internal fun PlayerPlayButton(
    phase: PlaybackPhase,
    wantsToPlay: Boolean,
    loadingQueue: Boolean,
    onClick: () -> Unit,
    size: Dp = 68.dp,
) = UnifiedPlayButton(phase, wantsToPlay, loadingQueue, onClick, size = size)

/** The column every player page keeps to, and its side margins. */
internal val PlayerPageWidth = UnifiedPlayerPageWidth
internal val PlayerPagePadding = UnifiedPlayerPadding

private val MinCover = 160.dp
private val MaxCover = 400.dp
private val CoverGap = 16.dp
internal val CoverElevation = 14.dp
internal val PlayerBottomPadding = 28.dp
internal const val PausedCoverScale = 0.94f

private val SeekButtonSize = 48.dp
private val SeekGlyphSize = 36.dp
// The gap is centred on 180 degrees (left) for back; forward mirrors it to the right.
private const val SeekArcStart = 150f
private const val SeekArcSweep = -300f

private val AccountErrors = setOf("login_required", "login_expired", "insufficient_quota", "usage_uncertain", "uncertain")

@StringRes
internal fun playbackMessage(code: String): Int = when (code) {
    "insufficient_quota" -> R.string.player_insufficient_quota
    "login_required" -> R.string.player_login_required
    "login_expired" -> R.string.account_expired
    "permission_denied", "preview_only" -> R.string.player_permission_denied
    "network", "network_error" -> R.string.error_network
    "rate_limited" -> R.string.error_rate_limited
    "catalogue_changed", "duplicate_page", "missing_track" -> R.string.player_queue_changed
    "catalogue_limit" -> R.string.player_queue_limit
    "usage_uncertain", "uncertain" -> R.string.account_uncertain
    "account_read_failed", "invalid_ledger" -> R.string.account_read_error
    else -> R.string.player_unavailable
}
