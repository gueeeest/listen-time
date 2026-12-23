@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package io.github.marckuku.listentime.ui.screens

import io.github.marckuku.listentime.ui.components.frostedDock
import io.github.marckuku.listentime.ui.components.softScrollEdges
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.marckuku.listentime.R
import io.github.marckuku.listentime.book.BookReadAloudController
import io.github.marckuku.listentime.book.ParagraphSpeakerChip
import io.github.marckuku.listentime.book.ReadAloudPhase
import io.github.marckuku.listentime.book.ReadAloudState
import io.github.marckuku.listentime.core.book.BookManager
import io.github.marckuku.listentime.core.book.model.Book
import io.github.marckuku.listentime.core.book.model.ReaderSettings
import io.github.marckuku.listentime.core.book.narration.RoleGender
import io.github.marckuku.listentime.core.designsystem.XmSheet
import io.github.marckuku.listentime.core.media.NowPlaying
import io.github.marckuku.listentime.core.media.SleepTimerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import io.github.marckuku.listentime.ui.components.DetailArtworkBackdrop
import io.github.marckuku.listentime.ui.components.PlayerMetaHeader
import io.github.marckuku.listentime.ui.components.DualStagePlayerContainer
import io.github.marckuku.listentime.ui.components.DualStagePlayerTopBar
import io.github.marckuku.listentime.ui.components.PlayerStageLayout
import io.github.marckuku.listentime.ui.components.SettlingPager
import io.github.marckuku.listentime.ui.components.SheetHeader
import io.github.marckuku.listentime.ui.components.TopGlassIconButton
import io.github.marckuku.listentime.ui.components.pressable
import io.github.marckuku.listentime.ui.components.quietClickable
import io.github.marckuku.listentime.ui.components.rememberAnimationsEnabled
import io.github.marckuku.listentime.ui.icons.XmIcons
import kotlinx.coroutines.launch

@Composable
internal fun ReaderSettings.narrationEmphasis(): Color =
    ttsHighlightColor?.let { Color(it) } ?: MaterialTheme.colorScheme.primary

@Composable
internal fun NarrationPlayer(
    controller: BookReadAloudController,
    manager: BookManager,
    now: NowPlaying,
    initialPage: Int,
    onPage: (Int) -> Unit,
    onDismiss: () -> Unit,
    onRead: (Book) -> Unit,
) {
    val state by controller.state.collectAsStateWithLifecycle()
    val settings by manager.readerSettings.collectAsStateWithLifecycle()
    val book = controller.currentBook ?: return
    val emphasis = settings.narrationEmphasis()
    val timer = controller.sleepTimer
    val sleep by timer.state.collectAsStateWithLifecycle()
    val sheet = rememberBottomSheetState(initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded))
    val scope = rememberCoroutineScope()
    val animated = rememberAnimationsEnabled()
    val pager = rememberPagerState(initialPage) { 2 }
    LaunchedEffect(pager.currentPage) { onPage(pager.currentPage) }
    var tool by remember(book.bookUrl) { mutableStateOf<NarrationTool?>(null) }
    var reassignTarget by remember(book.bookUrl) { mutableStateOf<ParagraphSpeakerChip?>(null) }
    var closing by remember { mutableStateOf(false) }
    fun close(next: () -> Unit = onDismiss) {
        if (closing) return
        closing = true
        scope.launch {
            try {
                sheet.hide()
                if (!sheet.isVisible) next()
            } finally {
                if (sheet.isVisible) closing = false
            }
        }
    }
    XmSheet(
        onDismissRequest = onDismiss, sheetState = sheet, sheetMaxWidth = Dp.Unspecified,
        shape = RectangleShape, containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface, scrimColor = Color.Transparent,
        dragHandle = null, contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
    ) {
        var showDualCompanion by rememberSaveable { mutableStateOf(true) }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val isDualStage = maxWidth >= 840.dp && maxHeight >= 480.dp
            book.displayCoverUrl?.let {
                DetailArtworkBackdrop(it, Modifier.fillMaxWidth().height((maxHeight * .68f).coerceAtMost(540.dp)))
            }
            Column(Modifier.fillMaxSize().padding(WindowInsets.safeDrawing.asPaddingValues())) {
                if (isDualStage) {
                    DualStagePlayerTopBar(
                        onMinimize = { close() },
                        showCompanion = showDualCompanion,
                        onToggleCompanion = { showDualCompanion = !showDualCompanion },
                    )
                } else {
                    PlayerTopBar(
                        pages = listOf(0, 1), page = pager.currentPage,
                        label = { stringResource(if (it == 0) R.string.player_page_playing else R.string.narration_text) },
                        onMinimize = { close() },
                        onPage = { scope.launch { if (animated) pager.animateScrollToPage(it) else pager.scrollToPage(it) } },
                        trailing = if (pager.currentPage == 1) ({
                            TopGlassIconButton(
                                icon = XmIcons.Outlined.RecordVoiceOver,
                                contentDescription = stringResource(R.string.book_tts_manage_engines),
                                onClick = { tool = NarrationTool.Manager },
                            )
                        }) else null,
                    )
                }
                val read = {
                    close {
                        val current = controller.state.value
                        onRead(book.copy(durChapterIndex = current.chapterIndex, durChapterPos = controller.sourceOffset(current.charOffset)))
                    }
                }
                val renderStage: @Composable (Boolean) -> Unit = { allowSplit ->
                    PlayerStageLayout(
                        portraitCover = true,
                        cover = {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                val scale by animateFloatAsState(
                                    if (now.wantsToPlay) 1f else PausedCoverScale,
                                    if (animated) MaterialTheme.motionScheme.defaultSpatialSpec() else snap(),
                                    label = "narrationCover",
                                )
                                BookCover(book.name, book.displayCoverUrl,
                                    Modifier.fillMaxHeight().aspectRatio(.75f).graphicsLayer {
                                        scaleX = scale
                                        scaleY = scale
                                    },
                                    cornerRadius = 16.dp, elevation = CoverElevation, author = book.author)
                            }
                        },
                        meta = {
                            val preview = if (state.paraIndex < 0) state.paragraphs.firstOrNull() else state.spokenText
                            PlayerMetaHeader(
                                title = state.chapterTitle,
                                subtitle = state.bookName,
                                onOpenSubtitle = read,
                                subtitleAction = R.string.narration_read,
                                showPreviewSlot = (state.paragraphs.isNotEmpty() || !preview.isNullOrBlank()) && !(isDualStage && showDualCompanion),
                                previewLine = preview,
                                onOpenPreview = {
                                    if (isDualStage) {
                                        showDualCompanion = true
                                    } else {
                                        scope.launch { if (animated) pager.animateScrollToPage(1) else pager.scrollToPage(1) }
                                    }
                                },
                                previewAction = R.string.narration_text,
                                emphasis = emphasis,
                            )
                        },
                        controls = {
                            NarrationControls(state, now, settings.ttsSpeechRate, sleep, controller) { tool = it }
                        },
                        modifier = Modifier.fillMaxSize(),
                        allowHorizontalSplit = allowSplit,
                    )
                }
                if (isDualStage) {
                    DualStagePlayerContainer(
                        tabs = listOf(1),
                        selectedTab = 1,
                        onSelectTab = {},
                        tabLabel = { stringResource(R.string.narration_text) },
                        showCompanion = showDualCompanion,
                        stage = renderStage,
                        companion = {
                            NarrationText(
                                state = state,
                                controller = controller,
                                emphasis = emphasis,
                                onTapSpeakerChip = { chip -> reassignTarget = chip },
                                modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                            )
                        },
                        companionTrailing = {
                            TopGlassIconButton(
                                icon = XmIcons.Outlined.RecordVoiceOver,
                                contentDescription = stringResource(R.string.book_tts_manage_engines),
                                onClick = { tool = NarrationTool.Manager },
                            )
                        },
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                } else {
                    SettlingPager(pager, Modifier.weight(1f).fillMaxWidth()) { page ->
                        if (page == 0) {
                            renderStage(true)
                        } else PlayerPageFrame {
                            Column(Modifier.fillMaxSize().padding(horizontal = PlayerPagePadding)) {
                                NarrationText(
                                    state = state,
                                    controller = controller,
                                    emphasis = emphasis,
                                    onTapSpeakerChip = { chip -> reassignTarget = chip },
                                    modifier = Modifier.weight(1f),
                                )
                                NarrationTransport(now, controller, state)
                                Spacer(Modifier.height(PlayerBottomPadding))
                            }
                        }
                    }
                }
            }
        }
        val dismiss = { tool = null }
        when (tool) {
            null -> Unit
            NarrationTool.Contents -> NarrationQueue(controller, manager, dismiss)
            NarrationTool.Manager -> BookTtsManagerSheet(manager, controller, dismiss)
            NarrationTool.Speed -> PlayerSpeedSheet(
                speed = settings.ttsSpeechRate, scope = null, narration = true, onDismiss = dismiss,
                onSpeed = { rate ->
                    manager.updateReaderSettings { it.copy(ttsSpeechRate = rate) }
                    controller.applySettingsChanged(speedOnly = true)
                },
            )
            NarrationTool.Timer -> PlayerSleepSheet(
                timer = sleep, initialMinutes = timer.lastMinutes(),
                onMinutes = timer::start, onEpisodeEnd = timer::stopAtEpisodeEnd,
                onOff = timer::cancel, onDismiss = dismiss, onAddMinutes = { timer.extend(it) },
                endPreset = R.string.book_tts_sleep_chapter, endStatus = R.string.narration_chapter_end,
            )
            NarrationTool.Reading -> NarrationToolSheet(
                bookManager = manager,
                onPurify = { tool = NarrationTool.Purify },
                onDismiss = dismiss,
            )
            NarrationTool.Purify -> PurificationSheet(
                manager, controller.currentBook, controller.currentChapters.getOrNull(state.chapterIndex), state.processed,
                onBeforeNavigate = dismiss,
            ) { tool = NarrationTool.Reading }
        }
        reassignTarget?.let { chip ->
            ReassignSpeakerSheet(
                bookManager = manager,
                readAloud = controller,
                utteranceIndex = chip.utteranceIndex,
                currentSpeaker = chip.speaker,
                onDismiss = { reassignTarget = null },
            )
        }
    }
}

@Composable
private fun NarrationControls(
    state: ReadAloudState,
    now: NowPlaying,
    speed: Float,
    sleep: SleepTimerState,
    controller: BookReadAloudController,
    onTool: (NarrationTool) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            PlayerAction(XmIcons.Outlined.Tune, R.string.narration_options, { onTool(NarrationTool.Reading) })
            PlayerAction(XmIcons.Outlined.RecordVoiceOver, R.string.book_tts_manage_engines, { onTool(NarrationTool.Manager) })
            PlayerAction(XmIcons.Filled.Replay, R.string.player_go_to_start, controller::restartChapter, enabled = now.canSeek)
        }
        NarrationTransport(now, controller, state)
        if (state.phase == ReadAloudPhase.Error) {
            Text(stringResource(R.string.book_tts_error), color = MaterialTheme.colorScheme.error)
        }
        ListeningTools(
            hasQueue = state.totalChapters > 0, speed = speed, sleep = sleep,
            onOpenQueue = { onTool(NarrationTool.Contents) },
            onOpenSpeed = { onTool(NarrationTool.Speed) },
            onStop = controller::stop,
            onOpenSleep = { onTool(NarrationTool.Timer) },
            modifier = Modifier.padding(top = 18.dp),
            queueLabel = R.string.book_reader_toc, queueIcon = XmIcons.Outlined.Toc,
            speedLabelRes = R.string.book_tts_speed, endLabel = R.string.narration_chapter_short,
        )
    }
}

@Composable
private fun NarrationTransport(now: NowPlaying, controller: BookReadAloudController, state: ReadAloudState) {
    val scheme = MaterialTheme.colorScheme
    PlayerSeekBar(
        positionMs = now.positionMs, durationMs = now.durationMs, enabled = now.canSeek,
        trackId = now.item?.key, onSeek = controller::seekTo, modifier = Modifier.padding(top = 6.dp),
    )
    Row(
        Modifier.fillMaxWidth().padding(top = 10.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val prevParaEnabled = state.totalUtterances > 0 && (now.previous != null || state.paraIndex >= 0)
        val prevParaLabel = stringResource(R.string.book_tts_prev_para)
        Box(
            Modifier.size(48.dp).clip(CircleShape)
                .pressable(onClick = controller::previousParagraph, enabled = prevParaEnabled, role = Role.Button, onClickLabel = prevParaLabel),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                XmIcons.Filled.KeyboardArrowUp,
                prevParaLabel,
                Modifier.size(28.dp),
                tint = if (prevParaEnabled) scheme.onSurface else scheme.onSurface.copy(alpha = 0.36f),
            )
        }
        PlayerSkipButton(false, now.previous != null, controller::previousChapter, R.string.book_reader_prev_chapter)
        PlayerPlayButton(now.phase, now.wantsToPlay, false, controller::togglePlayPause)
        PlayerSkipButton(true, now.next != null, controller::nextChapter, R.string.book_reader_next_chapter)
        val nextParaEnabled = state.totalUtterances > 0 && (now.next != null || state.paraIndex < state.paragraphs.lastIndex)
        val nextParaLabel = stringResource(R.string.book_tts_next_para)
        Box(
            Modifier.size(48.dp).clip(CircleShape)
                .pressable(onClick = controller::nextParagraph, enabled = nextParaEnabled, role = Role.Button, onClickLabel = nextParaLabel),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                XmIcons.Filled.KeyboardArrowDown,
                nextParaLabel,
                Modifier.size(28.dp),
                tint = if (nextParaEnabled) scheme.onSurface else scheme.onSurface.copy(alpha = 0.36f),
            )
        }
    }
}

@Composable
private fun NarrationText(
    state: ReadAloudState,
    controller: BookReadAloudController,
    emphasis: Color,
    onTapSpeakerChip: (ParagraphSpeakerChip) -> Unit,
    modifier: Modifier,
) {
    val list = rememberLazyListState()
    val dragging by list.interactionSource.collectIsDraggedAsState()
    var follow by remember(state.chapterIndex) { mutableStateOf(true) }
    val animated = rememberAnimationsEnabled()
    LaunchedEffect(dragging) { if (dragging) follow = false }
    LaunchedEffect(follow, state.chapterIndex, state.paraIndex, state.paragraphs.size) {
        if (follow && state.paragraphs.isNotEmpty()) {
            val target = (state.paraIndex + 1).coerceIn(0, state.paragraphs.size)
            val offset = -list.layoutInfo.viewportSize.height / 4
            if (animated) list.animateScrollToItem(target, offset) else list.scrollToItem(target, offset)
        }
    }
    Box(modifier.fillMaxWidth()) {
        LazyColumn(Modifier.fillMaxSize().softScrollEdges(list, overArtwork = true), state = list, contentPadding = PaddingValues(top = 24.dp, bottom = 72.dp)) {
            item {
                Column(Modifier.padding(bottom = 16.dp)) {
                    Text(state.chapterTitle, style = MaterialTheme.typography.headlineSmall)
                    if (state.phase == ReadAloudPhase.Error) {
                        Text(stringResource(R.string.book_tts_error), color = MaterialTheme.colorScheme.error)
                    } else if (state.paraIndex in state.paragraphs.indices) {
                        val paraStatus = buildString {
                            append(stringResource(R.string.narration_paragraph, state.paraIndex + 1, state.paragraphs.size))
                            if (state.multiRoleActive) {
                                append(" · ")
                                append(
                                    when {
                                        state.multiRoleAnalyzing && state.multiRoleTotalDialogues > 0 -> stringResource(
                                            R.string.ai_multi_role_analyzing_progress,
                                            state.multiRoleDoneDialogues,
                                            state.multiRoleTotalDialogues,
                                        )
                                        state.multiRoleAnalyzing -> stringResource(R.string.ai_multi_role_analyzing)
                                        state.multiRoleError != null -> stringResource(R.string.ai_multi_role_failed)
                                        else -> stringResource(R.string.ai_multi_role_badge)
                                    },
                                )
                            }
                        }
                        Text(paraStatus,
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            items(state.paragraphs.size) { index ->
                val current = state.paraIndex == index
                val motion = MaterialTheme.motionScheme
                val targetAlpha = if (current || state.paraIndex < 0) 1f else 0.62f
                val textAlpha by animateFloatAsState(
                    targetAlpha,
                    if (animated) motion.defaultEffectsSpec() else snap(),
                    label = "narrationAlpha",
                )
                val textScale by animateFloatAsState(
                    if (current) 1.02f else 1f,
                    if (animated) motion.defaultSpatialSpec() else snap(),
                    label = "narrationScale",
                )
                val textColor by animateColorAsState(
                    if (current) emphasis else MaterialTheme.colorScheme.onSurface,
                    if (animated) motion.defaultEffectsSpec() else snap(),
                    label = "narrationColor",
                )
                val chips = if (state.multiRoleActive) state.paragraphSpeakers[index].orEmpty() else emptyList()
                // Match ASR transcript typography (18sp / 30sp, uniform weight with subtle graphicsLayer scale).
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { selected = current }
                        .quietClickable {
                            controller.jumpToParagraph(index)
                            follow = true
                        }
                        .padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (chips.isNotEmpty()) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val scheme = MaterialTheme.colorScheme
                            chips.forEach { chip ->
                                val chipBg = when {
                                    chip.isExtra -> scheme.surfaceContainerHigh
                                    chip.gender == RoleGender.Female -> scheme.tertiaryContainer
                                    else -> scheme.primaryContainer
                                }
                                val chipFg = when {
                                    chip.isExtra -> scheme.onSurfaceVariant
                                    chip.gender == RoleGender.Female -> scheme.onTertiaryContainer
                                    else -> scheme.onPrimaryContainer
                                }
                                Surface(
                                    shape = CircleShape,
                                    color = chipBg.copy(alpha = if (current) 0.95f else 0.68f),
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .quietClickable(role = Role.Button) { onTapSpeakerChip(chip) },
                                ) {
                                    Text(
                                        text = if (chip.isExtra) {
                                            stringResource(R.string.ai_cast_extra_chip, chip.speaker)
                                        } else {
                                            chip.speaker
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = chipFg,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                    )
                                }
                            }
                        }
                    }
                    Text(
                        text = state.paragraphs[index],
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer {
                                scaleX = textScale
                                scaleY = textScale
                                transformOrigin = TransformOrigin(0f, 0.5f)
                                alpha = textAlpha
                            },
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontSize = 18.sp,
                            lineHeight = 30.sp,
                        ),
                        color = textColor,
                    )
                }
            }
        }
        if (state.multiRoleActive && (state.multiRoleAnalyzing || state.multiRoleError != null)) {
            val scheme = MaterialTheme.colorScheme
            val isError = !state.multiRoleAnalyzing && state.multiRoleError != null
            val pillLabel = when {
                state.multiRoleAnalyzing && state.multiRoleTotalDialogues > 0 -> stringResource(
                    R.string.ai_multi_role_analyzing_progress,
                    state.multiRoleDoneDialogues,
                    state.multiRoleTotalDialogues,
                )
                state.multiRoleAnalyzing -> stringResource(R.string.ai_multi_role_analyzing)
                !state.multiRoleError.isNullOrBlank() -> stringResource(
                    R.string.ai_multi_role_failed_detail,
                    state.multiRoleError.orEmpty(),
                )
                else -> stringResource(R.string.ai_multi_role_failed)
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 10.dp, end = if (!follow) 52.dp else 0.dp)
                    .frostedDock(28.dp),
            ) {
                Row(
                    modifier = Modifier
                        .heightIn(min = 36.dp)
                        .padding(start = 12.dp, end = if (isError) 6.dp else 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (state.multiRoleAnalyzing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = scheme.primary,
                        )
                    } else {
                        Icon(
                            imageVector = XmIcons.Outlined.ErrorOutline,
                            contentDescription = null,
                            tint = scheme.error,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Text(
                        text = pillLabel,
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        color = if (isError) scheme.error else scheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (isError) {
                        TextButton(
                            onClick = controller::retryMultiRoleAnalysis,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Text(stringResource(R.string.action_retry))
                        }
                        TextButton(
                            onClick = controller::dismissMultiRoleError,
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
        }
        if (!follow) {
            TopGlassIconButton(
                icon = XmIcons.Outlined.MyLocation,
                contentDescription = stringResource(R.string.narration_locate),
                onClick = { follow = true },
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 4.dp, bottom = 8.dp),
            )
        }
    }
}

@Composable
internal fun NarrationQueue(controller: BookReadAloudController, manager: BookManager, onDismiss: () -> Unit) {
    val settings by manager.readerSettings.collectAsStateWithLifecycle()
    val emphasis = settings.narrationEmphasis()
    val state by controller.state.collectAsStateWithLifecycle()
    val chapters = rememberDisplayChapters(manager, controller.currentBook, controller.currentChapters)
    val list = rememberLazyListState(initialFirstVisibleItemIndex = state.chapterIndex)
    val scope = rememberCoroutineScope()
    QueuePanel(onDismiss, list, header = {
        SheetHeader(stringResource(R.string.book_reader_toc)) {
            IconButton(onClick = { scope.launch { list.scrollToItem(state.chapterIndex) } }) {
                Icon(XmIcons.Outlined.MyLocation, stringResource(R.string.player_queue_locate))
            }
        }
    }) {
        items(chapters.size) { index ->
            val chapter = chapters[index]
            val current = index == state.chapterIndex
            ListItem(
                modifier = Modifier
                    .fillMaxWidth()
                    .quietClickable(enabled = !chapter.isVolume) {
                        controller.jumpToChapter(index)
                        onDismiss()
                    }
                    .queueDivider(index < chapters.lastIndex)
                    .semantics { selected = current },
                leadingContent = {
                    QueueNumber(if (chapter.isVolume) null else (index + 1).toString(), current,
                        paused = !state.isSpeaking, emphasis = emphasis)
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            ) {
                Text(chapter.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = if (current) emphasis else LocalContentColor.current,
                    fontWeight = if (current || chapter.isVolume) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}
