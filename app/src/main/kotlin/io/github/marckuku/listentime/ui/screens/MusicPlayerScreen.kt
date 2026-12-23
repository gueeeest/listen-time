@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.marckuku.listentime.ui.screens


import io.github.marckuku.listentime.ui.components.softPanelEdges
import io.github.marckuku.listentime.ui.components.softScrollEdges
import androidx.compose.foundation.background
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.annotation.StringRes
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.marckuku.listentime.R
import io.github.marckuku.listentime.core.designsystem.XmLayout
import io.github.marckuku.listentime.core.designsystem.XmSheet
import io.github.marckuku.listentime.core.media.MusicLibrary
import io.github.marckuku.listentime.core.media.MusicPlayMode
import io.github.marckuku.listentime.core.media.MusicPlayback
import io.github.marckuku.listentime.core.media.MusicPlaybackState
import io.github.marckuku.listentime.core.media.MusicQuality
import io.github.marckuku.listentime.core.media.MusicQueueState
import io.github.marckuku.listentime.core.media.PlaybackPhase
import io.github.marckuku.listentime.core.model.MusicAlbum
import io.github.marckuku.listentime.core.model.MusicArtist
import io.github.marckuku.listentime.core.model.MusicItem
import io.github.marckuku.listentime.core.model.PluginMedia
import io.github.marckuku.listentime.core.plugin.InstalledPlugin
import io.github.marckuku.listentime.core.plugin.LyricLine
import io.github.marckuku.listentime.core.plugin.LyricSource
import io.github.marckuku.listentime.core.plugin.MusicCatalog
import io.github.marckuku.listentime.core.plugin.MusicComment
import io.github.marckuku.listentime.core.plugin.MusicLyrics
import io.github.marckuku.listentime.core.plugin.MusicSources
import io.github.marckuku.listentime.core.plugin.PluginManager
import io.github.marckuku.listentime.core.plugin.ResolverConfig
import io.github.marckuku.listentime.core.plugin.SearchType
import io.github.marckuku.listentime.core.plugin.parseLrc
import io.github.marckuku.listentime.library.ListPage
import io.github.marckuku.listentime.library.ListSection
import io.github.marckuku.listentime.music.MusicDetailKind
import io.github.marckuku.listentime.ui.components.ListSkeleton
import io.github.marckuku.listentime.ui.components.LocalAppSnackbar
import io.github.marckuku.listentime.ui.components.rememberAnimationsEnabled
import io.github.marckuku.listentime.ui.components.rememberShowMessage
import io.github.marckuku.listentime.ui.components.AddToSheetSheet
import io.github.marckuku.listentime.ui.components.Avatar
import io.github.marckuku.listentime.ui.components.BrowsePillChip
import io.github.marckuku.listentime.ui.components.DetailArtworkBackdrop
import io.github.marckuku.listentime.ui.components.DownloadButton
import io.github.marckuku.listentime.ui.components.FloatingSheet
import io.github.marckuku.listentime.ui.components.FloatingSheetHeader
import io.github.marckuku.listentime.ui.components.InlineError
import io.github.marckuku.listentime.ui.components.LoadMoreEffect
import io.github.marckuku.listentime.ui.components.LocalSongDownloads
import io.github.marckuku.listentime.ui.components.MediaHairlineDivider
import io.github.marckuku.listentime.ui.components.MusicCover
import io.github.marckuku.listentime.ui.components.PagingFooter
import io.github.marckuku.listentime.ui.components.PlayerDockItem
import io.github.marckuku.listentime.ui.components.PlayerGlassDock
import io.github.marckuku.listentime.ui.components.PlayerGlassIconButton
import io.github.marckuku.listentime.ui.components.PlayerGlassPill
import io.github.marckuku.listentime.ui.components.PlayerMetaHeader
import io.github.marckuku.listentime.ui.components.DualStagePlayerContainer
import io.github.marckuku.listentime.ui.components.DualStagePlayerTopBar
import io.github.marckuku.listentime.ui.components.PlayerStageLayout
import io.github.marckuku.listentime.ui.components.SettingsPillButton
import io.github.marckuku.listentime.ui.components.SettingsTone
import io.github.marckuku.listentime.ui.components.SettingsToneBadge
import io.github.marckuku.listentime.ui.components.SettlingPager
import io.github.marckuku.listentime.ui.components.SongRow
import io.github.marckuku.listentime.ui.components.SongDownloadSheet
import io.github.marckuku.listentime.ui.components.TopGlassIconButton
import io.github.marckuku.listentime.ui.components.UnifiedPlayerCover
import io.github.marckuku.listentime.ui.components.XmMenu
import io.github.marckuku.listentime.ui.components.XmMenuItem
import io.github.marckuku.listentime.ui.components.XmSwap
import io.github.marckuku.listentime.ui.components.animateUiColor
import io.github.marckuku.listentime.ui.components.formatCount
import io.github.marckuku.listentime.ui.components.formatDate
import io.github.marckuku.listentime.ui.components.formatDuration
import io.github.marckuku.listentime.ui.components.pressable
import io.github.marckuku.listentime.ui.components.quietClickable
import io.github.marckuku.listentime.ui.components.rememberPlayerGlassStyle
import io.github.marckuku.listentime.ui.components.sheetRaisedSurfaceColor
import io.github.marckuku.listentime.ui.components.songDownload
import io.github.marckuku.listentime.ui.components.splicedItemShape
import io.github.marckuku.listentime.ui.components.tabular
import io.github.marckuku.listentime.ui.icons.XmIcons
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** What the music player reads and controls. */
class MusicPlayerDeps(
    val playback: MusicPlayback,
    val lyrics: MusicLyrics,
    val catalog: MusicCatalog,
    val library: MusicLibrary,
    val sources: MusicSources? = null,
    val plugins: PluginManager? = null,
)

/** The music player's pages, in the order they swipe. 评论 is left out when the song's plugin has no comments. */
internal enum class MusicPage(@StringRes val label: Int) {
    Playing(R.string.player_page_playing),
    Lyrics(R.string.player_page_lyrics),
    Comments(R.string.player_page_comments),
}

/** The player for songs: the same full-height sheet as 听书, with 播放, 歌词 and 评论. */
@Composable
internal fun MusicPlayerSheet(
    deps: MusicPlayerDeps,
    onDismiss: () -> Unit,
    onOpenMusic: (MusicDetailKind, PluginMedia) -> Unit,
    onLookup: (MusicDetailKind, MusicItem, String) -> Unit = { _, _, _ -> },
    initialPage: MusicPage = MusicPage.Playing,
    onPageChange: (MusicPage) -> Unit = {},
) {
    val music = deps.playback
    val state by music.state.collectAsStateWithLifecycle()
    val queue by music.queue.collectAsStateWithLifecycle()
    val speed by music.speed.collectAsStateWithLifecycle()
    val sleep by music.sleepTimer.collectAsStateWithLifecycle()
    val liked by deps.library.liked.collectAsStateWithLifecycle()
    val showMessage = rememberShowMessage()
    val qualityFailed = stringResource(R.string.music_quality_failed)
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
    XmSheet(
        onDismissRequest = onDismiss,
        sheetState = sheet,
        sheetMaxWidth = Dp.Unspecified,
        shape = RectangleShape,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        scrimColor = Color.Transparent,
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
    ) {
        val song = state.song
        if (song == null) return@XmSheet
        val lyric = rememberSongLyric(song, state.resolverPlatform, deps.lyrics)
        val pages = if (deps.lyrics.supportsComments(song.platform)) MusicPage.entries
        else listOf(MusicPage.Playing, MusicPage.Lyrics)
        val pager = rememberPagerState(initialPage = pages.indexOf(initialPage).coerceAtLeast(0)) { pages.size }
        val currentMusicPage = pages[pager.currentPage.coerceIn(pages.indices)]
        LaunchedEffect(currentMusicPage) { onPageChange(currentMusicPage) }
        var showQueue by remember { mutableStateOf(false) }
        var showQuality by remember { mutableStateOf(false) }
        var showSleep by remember { mutableStateOf(false) }
        var showSpeed by remember { mutableStateOf(false) }
        var showSource by remember(song.key) { mutableStateOf(false) }
        var showSearch by remember(song.key) { mutableStateOf(false) }
        val installedPlugins = deps.plugins?.plugins?.collectAsStateWithLifecycle()?.value.orEmpty()
        val catalogName = installedPlugins.firstOrNull { it.platform == song.platform }?.displayName ?: song.platform
        val availableResolvers = remember(song.key, installedPlugins) {
            deps.sources?.availableResolversFor(song).orEmpty()
        }
        val resolverSwitched = stringResource(R.string.music_resolver_switched)
        val resolverFailed = stringResource(R.string.music_resolver_failed)
        // A song carries only names: the page that opens finds the plugin's own artist or album first.
        val artists = remember(song.key) { io.github.marckuku.listentime.core.plugin.splitArtists(song.artist) }
        val canArtist = artists.isNotEmpty() && deps.catalog.canFindArtist(song.platform)
        val canAlbum = song.album.isNotBlank() && deps.catalog.canFindAlbum(song.platform)
        var pickArtist by remember(song.key) { mutableStateOf(false) }
        if (pickArtist) {
            ArtistPicker(artists, onDismiss = { pickArtist = false }) { name ->
                pickArtist = false
                closeThen { onLookup(MusicDetailKind.Artist, song, name) }
            }
        }
        val openArtist: (() -> Unit)? = if (canArtist) {
            {
                if (artists.size > 1) pickArtist = true
                else closeThen { onLookup(MusicDetailKind.Artist, song, artists.first()) }
            }
        } else null
        val openAlbum: (() -> Unit)? = if (canAlbum) {
            { closeThen { onLookup(MusicDetailKind.Album, song, song.album) } }
        } else null
        fun openPage(page: MusicPage) {
            val index = pages.indexOf(page)
            if (index >= 0) scope.launch { pager.animateScrollToPage(index) }
        }
        val companionTabs = remember(pages) { pages.filter { it != MusicPage.Playing }.ifEmpty { listOf(MusicPage.Lyrics) } }
        var dualCompanionTab by rememberSaveable {
            mutableStateOf(if (initialPage == MusicPage.Comments && MusicPage.Comments in companionTabs) MusicPage.Comments else MusicPage.Lyrics)
        }
        LaunchedEffect(companionTabs) {
            if (dualCompanionTab !in companionTabs) dualCompanionTab = companionTabs.first()
        }
        var showDualCompanion by rememberSaveable { mutableStateOf(true) }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val isDualStage = maxWidth >= 840.dp && maxHeight >= 480.dp
            if (song.artwork != null) {
                DetailArtworkBackdrop(song.artwork, Modifier.fillMaxWidth().height((maxHeight * 0.68f).coerceAtMost(540.dp)))
            }
            Column(Modifier.fillMaxSize().padding(WindowInsets.safeDrawing.asPaddingValues())) {
                if (isDualStage) {
                    DualStagePlayerTopBar(
                        onMinimize = { closeThen() },
                        showCompanion = showDualCompanion,
                        onToggleCompanion = { showDualCompanion = !showDualCompanion },
                    )
                } else {
                    PlayerTopBar(
                        pages = pages,
                        page = pages[pager.currentPage.coerceIn(pages.indices)],
                        label = { stringResource(it.label) },
                        onMinimize = { closeThen() },
                        onPage = ::openPage,
                        trailing = if (currentMusicPage == MusicPage.Lyrics) ({
                            TopGlassIconButton(
                                icon = XmIcons.Outlined.Search,
                                contentDescription = stringResource(R.string.music_lyric_search),
                                onClick = { showSearch = true },
                            )
                        }) else null,
                    )
                }
                val renderStage: @Composable (Boolean) -> Unit = { allowSplit ->
                    PlayerStageLayout(
                        cover = { UnifiedPlayerCover(song.artwork, playing = state.wantsToPlay) },
                        meta = {
                            val songLiked = liked.any { it.isSame(song) }
                            val qualityLabel = stringResource((state.quality ?: MusicQuality.Standard).label)
                            PlayerMetaHeader(
                                title = song.title,
                                subtitle = song.artist,
                                onOpenSubtitle = openArtist,
                                subtitleAction = R.string.music_view_artist,
                                trailing = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        PlayerGlassPill(
                                            label = qualityLabel,
                                            contentDescription = stringResource(R.string.music_quality),
                                            onClick = { showQuality = true },
                                        )
                                        PlayerGlassIconButton(
                                            icon = if (songLiked) XmIcons.Filled.Favorite else XmIcons.Outlined.FavoriteBorder,
                                            contentDescription = stringResource(if (songLiked) R.string.music_unlike else R.string.music_like),
                                            onClick = { deps.library.toggleLike(song) },
                                            tint = if (songLiked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                        )
                                    }
                                },
                                showPreviewSlot = lyric.lyric?.lines?.isNotEmpty() == true && !(isDualStage && showDualCompanion),
                                previewLine = lyric.lyric?.lineAt(state.positionMs),
                                onOpenPreview = {
                                    if (isDualStage) {
                                        dualCompanionTab = MusicPage.Lyrics
                                        showDualCompanion = true
                                    } else {
                                        openPage(MusicPage.Lyrics)
                                    }
                                },
                                previewAction = R.string.player_page_lyrics,
                            )
                        },
                        controls = {
                            MusicControls(
                                song = song,
                                state = state,
                                queue = queue,
                                music = music,
                                sourceLabel = when {
                                    state.isCrossSource && !state.resolverName.isNullOrBlank() ->
                                        stringResource(R.string.music_cross_source_value, state.resolverName!!)
                                    !state.resolverName.isNullOrBlank() ->
                                        stringResource(R.string.music_resolver_value, state.resolverName!!)
                                    else ->
                                        stringResource(R.string.music_source_value, catalogName)
                                },
                                onOpenSource = { if (!showQueue && !showQuality && !showSleep && !showSpeed && !showSource && !showSearch) showSource = true },
                                onOpenArtist = openArtist,
                                onOpenAlbum = openAlbum,
                                onOpenQueue = { if (!showQueue && !showQuality && !showSleep && !showSpeed && !showSource && !showSearch) showQueue = true },
                                onOpenQuality = { if (!showQueue && !showQuality && !showSleep && !showSpeed && !showSource && !showSearch) showQuality = true },
                                onOpenSleep = { if (!showQueue && !showQuality && !showSleep && !showSpeed && !showSource && !showSearch) showSleep = true },
                                sleepActive = sleep.active,
                                onOpenComments = if (MusicPage.Comments in pages) {
                                    {
                                        if (isDualStage) {
                                            dualCompanionTab = MusicPage.Comments
                                            showDualCompanion = true
                                        } else {
                                            openPage(MusicPage.Comments)
                                        }
                                    }
                                } else null,
                                onOpenSpeed = { showSpeed = true },
                            )
                        },
                        modifier = Modifier.fillMaxSize(),
                        allowHorizontalSplit = allowSplit,
                    )
                }
                if (isDualStage) {
                    DualStagePlayerContainer(
                        tabs = companionTabs,
                        selectedTab = dualCompanionTab,
                        onSelectTab = { dualCompanionTab = it },
                        tabLabel = { stringResource(it.label) },
                        showCompanion = showDualCompanion,
                        stage = renderStage,
                        companion = { tab ->
                            when (tab) {
                                MusicPage.Lyrics -> LyricsPage(
                                    song = song,
                                    holder = lyric,
                                    state = state,
                                    queue = queue,
                                    music = music,
                                    onSearch = { showSearch = true },
                                    onOpenQueue = { showQueue = true },
                                )
                                MusicPage.Comments -> MusicComments(song, deps.lyrics, Modifier.fillMaxSize())
                                MusicPage.Playing -> Unit
                            }
                        },
                        companionTrailing = if (dualCompanionTab == MusicPage.Lyrics) {
                            {
                                TopGlassIconButton(
                                    icon = XmIcons.Outlined.Search,
                                    contentDescription = stringResource(R.string.music_lyric_search),
                                    onClick = { showSearch = true },
                                )
                            }
                        } else null,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                } else {
                    SettlingPager(pager, Modifier.weight(1f).fillMaxWidth()) { index ->
                        when (pages.getOrNull(index)) {
                            MusicPage.Playing -> renderStage(true)
                            MusicPage.Lyrics -> PlayerPageFrame {
                                LyricsPage(
                                    song = song,
                                    holder = lyric,
                                    state = state,
                                    queue = queue,
                                    music = music,
                                    onSearch = { showSearch = true },
                                    onOpenQueue = { showQueue = true },
                                )
                            }
                            MusicPage.Comments -> PlayerPageFrame { MusicComments(song, deps.lyrics, Modifier.fillMaxSize()) }
                            null -> Unit
                        }
                    }
                }
            }

            LocalAppSnackbar.current?.let { host ->
                SnackbarHost(host, Modifier.align(Alignment.BottomCenter).padding(WindowInsets.safeDrawing.asPaddingValues()))
            }
        }
        if (showQueue) {
            MusicQueueSheet(music, onClear = { closeThen { music.clear() } }, onDismiss = { showQueue = false })
        }
        if (showQuality) {
            MusicQualitySheet(
                current = state.quality,
                onSelect = { quality ->
                    scope.launch {
                        if (!music.changeQuality(quality)) showMessage(qualityFailed)
                    }
                },
                onDismiss = { showQuality = false },
            )
        }
        if (showSpeed) {
            PlayerSpeedSheet(speed, onSpeed = music::setSpeed, onDismiss = { showSpeed = false }, scope = null)
        }
        if (showSource) {
            val activeResolver = state.resolverPlatform ?: ResolverConfig.RouteOwn
            MusicSourceResolverSheet(
                catalogName = catalogName,
                activeResolver = activeResolver,
                resolvers = availableResolvers,
                onSelect = { chosen ->
                    showSource = false
                    val previousOverride = deps.sources?.songResolverOverride(song.key)
                    deps.sources?.setSongResolverOverride(song.key, chosen)
                    scope.launch {
                        val ok = music.reloadCurrentSource()
                        if (!ok) {
                            deps.sources?.setSongResolverOverride(song.key, previousOverride)
                        }
                        showMessage(if (ok) resolverSwitched else resolverFailed)
                    }
                },
                onDismiss = { showSource = false },
            )
        }
        if (showSleep) {
            PlayerSleepSheet(
                timer = sleep,
                initialMinutes = music.lastSleepMinutes(),
                onMinutes = music::startSleepTimer,
                onEpisodeEnd = music::sleepAtSongEnd,
                onOff = music::cancelSleepTimer,
                onDismiss = { showSleep = false },
                onAddMinutes = music::extendSleepTimer,
                endPreset = R.string.music_sleep_song_end,
                endStatus = R.string.music_sleep_status_song_end,
            )
        }
        if (showSearch) {
            LyricSearchSheet(
                song = song,
                deps = deps,
                onChosen = {
                    showSearch = false
                    lyric.reload()
                },
                onDismiss = { showSearch = false },
            )
        }

    }
}

/** Progress, transport, errors, and bottom static Liquid Glass tool island. */
@Composable
private fun MusicControls(
    song: MusicItem,
    state: MusicPlaybackState,
    queue: MusicQueueState,
    music: MusicPlayback,
    sourceLabel: String,
    onOpenSource: () -> Unit,
    onOpenArtist: (() -> Unit)?,
    onOpenAlbum: (() -> Unit)?,
    onOpenQueue: () -> Unit,
    onOpenQuality: () -> Unit,
    onOpenSleep: () -> Unit,
    sleepActive: Boolean,
    onOpenComments: (() -> Unit)?,
    onOpenSpeed: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        MusicTransport(
            state = state,
            queue = queue,
            music = music,
            onOpenQueue = onOpenQueue,
        )
        val error = state.errorCode
        if (error != null) {
            Text(
                stringResource(playbackMessage(error)), Modifier.fillMaxWidth().padding(top = 8.dp),
                color = scheme.error, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
            )
        }
        MusicGlassActions(
            song = song,
            sourceLabel = sourceLabel,
            onOpenSource = onOpenSource,
            onOpenArtist = onOpenArtist,
            onOpenAlbum = onOpenAlbum,
            onOpenQuality = onOpenQuality,
            onOpenSleep = onOpenSleep,
            sleepActive = sleepActive,
            onOpenComments = onOpenComments,
            onOpenSpeed = onOpenSpeed,
            modifier = Modifier.padding(top = 18.dp),
        )
    }
}

/**
 * Unified M3E progress bar and five-button transport row shared by 播放 and 歌词 pages.
 */
@Composable
private fun MusicTransport(
    state: MusicPlaybackState,
    queue: MusicQueueState,
    music: MusicPlayback,
    onOpenQueue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hasQueue = queue.items.isNotEmpty()
    val scheme = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth()) {
        PlayerSeekBar(
            positionMs = state.positionMs,
            durationMs = state.durationMs,
            enabled = state.durationMs > 0 && state.phase != PlaybackPhase.Failed && state.phase != PlaybackPhase.Preparing,
            trackId = state.song?.key,
            onSeek = music::seekTo,
        )
        Row(
            Modifier.fillMaxWidth().padding(top = TransportGap),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val modeDesc = stringResource(queue.mode.label)
            Box(
                Modifier.size(48.dp).clip(CircleShape)
                    .pressable(onClick = music::toggleMode, role = Role.Button, onClickLabel = modeDesc),
                contentAlignment = Alignment.Center,
            ) {
                XmSwap(queue.mode) { mode ->
                    Icon(mode.icon, stringResource(mode.label), Modifier.size(22.dp), tint = scheme.onSurfaceVariant)
                }
            }
            PlayerSkipButton(false, hasQueue, music::previous, R.string.music_previous)
            PlayerPlayButton(state.phase, state.wantsToPlay, loadingQueue = false, onClick = music::toggle)
            PlayerSkipButton(true, hasQueue, music::next, R.string.music_next)
            val queueDesc = stringResource(R.string.player_queue)
            Box(
                Modifier.size(48.dp).clip(CircleShape)
                    .pressable(onClick = onOpenQueue, enabled = hasQueue, role = Role.Button, onClickLabel = queueDesc),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    XmIcons.Outlined.QueueMusic,
                    queueDesc,
                    Modifier.size(22.dp),
                    tint = if (hasQueue) scheme.onSurfaceVariant else scheme.onSurface.copy(alpha = 0.36f),
                )
            }
        }
    }
}

/** Bottom Liquid Glass dock: 加入歌单, 下载, conditional 评论, and 更多 (anchored menu). */
@Composable
private fun MusicGlassActions(
    song: MusicItem,
    sourceLabel: String,
    onOpenSource: () -> Unit,
    onOpenArtist: (() -> Unit)?,
    onOpenAlbum: (() -> Unit)?,
    onOpenQuality: () -> Unit,
    onOpenSleep: () -> Unit,
    sleepActive: Boolean,
    onOpenComments: (() -> Unit)?,
    onOpenSpeed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var adding by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val downloads = LocalSongDownloads.current
    val task = downloads?.tasks?.collectAsStateWithLifecycle()?.value?.songDownload(song)
    PlayerGlassDock(modifier = modifier) {
        PlayerDockItem(
            onClick = { adding = true },
            contentDescription = stringResource(R.string.music_add_to_sheet),
            icon = XmIcons.Outlined.PlaylistAdd,
        )
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            DownloadButton(
                task,
                onDownload = { downloading = true },
                onPause = { downloads?.let { scope.launch { it.pause(song.key) } } },
                onResume = { downloads?.let { scope.launch { it.resume(song.key) } } },
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
        if (onOpenComments != null) {
            PlayerDockItem(
                onClick = onOpenComments,
                contentDescription = stringResource(R.string.player_page_comments),
                icon = XmIcons.Outlined.ChatBubbleOutline,
            )
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            val moreLabel = stringResource(R.string.player_more)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(42.dp)
                    .clip(CircleShape)
                    .pressable(onClick = { more = true }, role = Role.Button, onClickLabel = moreLabel),
                contentAlignment = Alignment.Center,
            ) {
                Icon(XmIcons.Outlined.MoreHoriz, moreLabel, Modifier.size(21.dp), tint = MaterialTheme.colorScheme.onSurface)
            }
            XmMenu(more, onDismissRequest = { more = false }) {
                fun pick(action: () -> Unit): () -> Unit = {
                    more = false
                    action()
                }
                val count = 6
                XmMenuItem(
                    stringResource(R.string.music_view_artist), pick { onOpenArtist?.invoke() }, 0, count,
                    icon = XmIcons.Outlined.Person, enabled = onOpenArtist != null,
                )
                XmMenuItem(
                    stringResource(R.string.music_view_album), pick { onOpenAlbum?.invoke() }, 1, count,
                    icon = XmIcons.Outlined.Album, enabled = onOpenAlbum != null,
                )
                XmMenuItem(stringResource(R.string.music_quality), pick(onOpenQuality), 2, count, icon = XmIcons.Outlined.Tune)
                XmMenuItem(
                    stringResource(R.string.player_sleep), pick(onOpenSleep), 3, count,
                    icon = if (sleepActive) XmIcons.Filled.Timer else XmIcons.Outlined.Timer,
                )
                XmMenuItem(stringResource(R.string.player_speed), pick(onOpenSpeed), 4, count, icon = XmIcons.Outlined.Speed)
                XmMenuItem(sourceLabel, pick(onOpenSource), 5, count, icon = XmIcons.Outlined.Link)
            }
        }
    }
    if (adding) AddToSheetSheet(listOf(song), onDismiss = { adding = false })
    if (downloading) SongDownloadSheet(song, onDismiss = { downloading = false })
}

/** Shows the song's catalog source and lets the user switch playback resolver and replay on the spot. */
@Composable
private fun MusicSourceResolverSheet(
    catalogName: String,
    activeResolver: String,
    resolvers: List<InstalledPlugin>,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    FloatingSheet(onDismiss = onDismiss, scrollable = true, verticalSpacing = 12.dp) { dismiss ->
        FloatingSheetHeader(title = stringResource(R.string.music_source_sheet_title), onDismiss = dismiss)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = splicedItemShape(0, 1),
            color = sheetRaisedSurfaceColor(),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.music_source_catalog_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurfaceVariant,
                )
                Text(
                    text = catalogName,
                    style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp),
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (resolvers.isNotEmpty()) {
            Text(
                text = stringResource(R.string.music_source_switch_resolver),
                modifier = Modifier.padding(start = 4.dp),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurfaceVariant,
            )
            val rows = resolvers.map { it.platform to it.displayName } + (ResolverConfig.RouteOwn to stringResource(R.string.plugin_resolver_route_own))
            Column(verticalArrangement = Arrangement.spacedBy(2.5.dp)) {
                rows.forEachIndexed { index, (id, label) ->
                    val selected = id == activeResolver
                    val rowBg = animateUiColor(if (selected) scheme.primaryContainer else sheetRaisedSurfaceColor(), "resolverRowBg")
                    val rowFg = animateUiColor(if (selected) scheme.onPrimaryContainer else scheme.onSurface, "resolverRowFg")
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = splicedItemShape(index, rows.size),
                        color = rowBg,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .quietClickable(role = Role.RadioButton) {
                                    dismiss()
                                    if (!selected) onSelect(id)
                                }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp),
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = rowFg,
                            )
                            if (selected) {
                                Icon(XmIcons.Outlined.Check, contentDescription = null, modifier = Modifier.size(18.dp), tint = rowFg)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 低品质 to 超高品质 inside a v4.0 FloatingSheet with M3E spliced radio rows. */
@Composable
private fun MusicQualitySheet(current: MusicQuality?, onSelect: (MusicQuality) -> Unit, onDismiss: () -> Unit) {
    val sheet = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    FloatingSheet(
        onDismiss = onDismiss,
        sheetState = sheet,
        verticalSpacing = 12.dp,
    ) { dismiss ->
        val scheme = MaterialTheme.colorScheme
        FloatingSheetHeader(title = stringResource(R.string.music_quality), onDismiss = dismiss)
        Column(verticalArrangement = Arrangement.spacedBy(2.5.dp)) {
            val entries = MusicQuality.entries
            entries.forEachIndexed { index, quality ->
                val selected = quality == current
                val rowBg = animateUiColor(
                    if (selected) scheme.primaryContainer.copy(alpha = 0.55f) else sheetRaisedSurfaceColor(),
                    "qualityRowBg",
                )
                val rowFg = animateUiColor(if (selected) scheme.onPrimaryContainer else scheme.onSurface, "qualityRowFg")
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(splicedItemShape(index, entries.size))
                        .background(rowBg)
                        .quietClickable(role = Role.RadioButton) {
                            dismiss()
                            if (!selected) onSelect(quality)
                        }
                        .padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(quality.label),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp),
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = rowFg,
                    )
                    if (selected) {
                        Icon(XmIcons.Outlined.Check, null, Modifier.size(20.dp), tint = scheme.primary)
                    }
                }
            }
        }
    }
}

/** A song's lyric, parsed: the lines, and the translation of each line by its time. */
private class SongLyric(val lines: List<LyricLine>, val translations: Map<Long, String>) {
    fun indexAt(positionMs: Long): Int = lines.indexOfLast { it.timeMs <= positionMs }

    fun lineAt(positionMs: Long): String? = lines.getOrNull(indexAt(positionMs))?.text?.takeIf { it.isNotBlank() }
}

/** Loads the lyric of a song once per song; [reload] asks again after the user chose another one. */
private class LyricHolder {
    var lyric by mutableStateOf<SongLyric?>(null)
    var loaded by mutableStateOf(false)
    var version by mutableIntStateOf(0)

    fun reload() {
        version++
    }
}

@Composable
private fun rememberSongLyric(song: MusicItem, activeResolverPlatform: String?, lyrics: MusicLyrics): LyricHolder {
    val holder = remember(song.key) { LyricHolder() }
    LaunchedEffect(song.key, activeResolverPlatform, holder.version) {
        val source = try {
            lyrics.lyric(song, activeResolverPlatform)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        holder.lyric = source?.parsed()
        holder.loaded = true
    }
    return holder
}

private fun LyricSource.parsed(): SongLyric? {
    val main = parseLrc(rawLrc)
    val translation = parseLrc(translation)
    if (main.isEmpty() && translation.isEmpty()) return null
    if (main.isEmpty()) return SongLyric(translation, emptyMap())
    if (translation.isEmpty()) return main.withInlineTranslation()
    return SongLyric(main, translation.filter { it.text.isNotBlank() }.associate { it.timeMs to it.text })
}

/**
 * Some plugins (酷我's lyrics) put the translation in the lyric itself: each translated line follows its original but
 * carries the next line's time, so that time appears twice. As LX Music reads them, the line before a repeated time is
 * the translation of the line before it. Applied only when most times repeat, so ordinary lyrics stay as they are.
 */
private fun List<LyricLine>.withInlineTranslation(): SongLyric {
    val counts = groupingBy { it.timeMs }.eachCount()
    val shared = counts.count { it.value == 2 }
    if (shared < InlineTranslationMinPairs || shared * 2 < counts.size) return SongLyric(this, emptyMap())
    val seen = HashSet<Long>()
    val lines = mutableListOf<LyricLine>()
    val translations = mutableMapOf<Long, String>()
    for (line in this) {
        if (!seen.add(line.timeMs) && lines.size >= 2) {
            val translation = lines.removeAt(lines.lastIndex)
            if (translation.text.isNotBlank()) translations[lines.last().timeMs] = translation.text
        }
        lines += line
    }
    // The last translation has no next line to lend it a time, so it follows the last original on a time of its own.
    if (lines.size >= 2 && counts[lines.last().timeMs] == 1 && lines[lines.lastIndex - 1].timeMs !in translations) {
        val translation = lines.removeAt(lines.lastIndex)
        if (translation.text.isNotBlank()) translations[lines.last().timeMs] = translation.text
    }
    return SongLyric(lines, translations)
}

/** Fewer pairs than this are lines that happen to share a time, such as 词 and 曲 at the start. */
private const val InlineTranslationMinPairs = 3

/**
 * The lyric over the same progress and transport as 播放, or 暂无歌词 with 搜索歌词.
 */
@Composable
private fun LyricsPage(
    song: MusicItem,
    holder: LyricHolder,
    state: MusicPlaybackState,
    queue: MusicQueueState,
    music: MusicPlayback,
    onSearch: () -> Unit,
    onOpenQueue: () -> Unit,
) {
    val lyric = holder.lyric
    var translated by rememberSaveable { mutableStateOf(true) }
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = PlayerPagePadding, end = PlayerPagePadding, top = 4.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            MusicCover(song.artwork, Modifier.size(36.dp), RoundedCornerShape(9.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = song.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (song.artist.isNotBlank()) {
                    Text(
                        text = song.artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (lyric != null && lyric.translations.isNotEmpty()) {
                BrowsePillChip(
                    label = stringResource(R.string.music_lyric_translation),
                    selected = translated,
                    onClick = { translated = !translated },
                    role = Role.Switch,
                )
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                !holder.loaded -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                lyric == null -> Column(
                    Modifier.align(Alignment.Center).padding(horizontal = PlayerPagePadding),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SettingsToneBadge(icon = XmIcons.Outlined.Lyrics, tone = SettingsTone.Music, modifier = Modifier.size(48.dp))
                    Text(
                        text = stringResource(R.string.music_lyric_empty),
                        style = MaterialTheme.typography.bodyLarge,
                        color = scheme.onSurfaceVariant,
                    )
                    SettingsPillButton(
                        label = stringResource(R.string.music_lyric_search),
                        primary = true,
                        onClick = onSearch,
                    )
                }
                else -> {
                    LyricLines(
                        lyric = lyric,
                        translated = translated,
                        positionMs = state.positionMs,
                        onSeek = music::seekTo,
                        onPlayFrom = { position ->
                            music.seekTo(position)
                            if (!music.state.value.wantsToPlay) music.resume()
                        },
                    )
                }
            }
        }
        MusicTransport(
            state = state,
            queue = queue,
            music = music,
            onOpenQueue = onOpenQueue,
            modifier = Modifier.padding(
                start = PlayerPagePadding,
                end = PlayerPagePadding,
                top = 8.dp,
                bottom = 18.dp,
            ),
        )
    }
}

/**
 * Left-aligned lines anchored at [LyricAnchor] with generous top/bottom padding so even the opening and closing lines
 * settle on the anchor. Dragging reveals a hairline scrub guide and static Liquid Glass timestamp capsule.
 */
@Composable
private fun LyricLines(
    lyric: SongLyric,
    translated: Boolean,
    positionMs: Long,
    onSeek: (Long) -> Unit,
    onPlayFrom: (Long) -> Unit,
) {
    val animated = rememberAnimationsEnabled()
    val spec = MaterialTheme.motionScheme.slowSpatialSpec<Float>()
    val motion = MaterialTheme.motionScheme
    val current = lyric.indexAt(positionMs)
    val list = rememberLazyListState()
    val dragged by list.interactionSource.collectIsDraggedAsState()
    var browsing by remember { mutableStateOf(false) }
    val settleSpec = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    LaunchedEffect(dragged) {
        if (dragged) {
            browsing = true
        } else if (browsing) {
            snapshotFlow { list.isScrollInProgress }.first { !it }
            list.anchor(list.layoutInfo.indexAtAnchor(), if (animated) settleSpec else null)
            delay(LyricFollowDelayMs)
            browsing = false
        }
    }
    var placed by remember(lyric) { mutableStateOf(false) }
    LaunchedEffect(lyric, current, browsing) {
        if (browsing) return@LaunchedEffect
        list.anchor(current.coerceAtLeast(0), if (animated && placed) spec else null)
        placed = true
    }
    val centred by remember(list) {
        derivedStateOf {
            list.layoutInfo.indexAtAnchor()
        }
    }
    val glass = rememberPlayerGlassStyle()
    val scheme = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val topSpace = (maxHeight * LyricAnchor - 24.dp).coerceAtLeast(16.dp)
        val bottomSpace = (maxHeight * (1f - LyricAnchor) - 24.dp).coerceAtLeast(16.dp)
        LazyColumn(
            Modifier.fillMaxSize().lyricFade(),
            state = list,
            contentPadding = PaddingValues(top = topSpace, bottom = bottomSpace),
        ) {
            itemsIndexed(lyric.lines) { index, line ->
                LyricRow(
                    line = line,
                    translation = if (translated) lyric.translations[line.timeMs] else null,
                    distance = abs(index - current),
                    focused = browsing && index == centred,
                    animated = animated,
                    onClick = { onSeek(line.timeMs) },
                )
            }
        }
        val focusLine = lyric.lines.getOrNull(centred)
        AnimatedVisibility(
            visible = browsing && focusLine != null,
            enter = if (animated) fadeIn(motion.fastEffectsSpec()) else fadeIn(snap()),
            exit = if (animated) fadeOut(motion.fastEffectsSpec()) else fadeOut(snap()),
            modifier = Modifier
                .align(Alignment.TopStart)
                .offset(y = maxHeight * LyricAnchor - 20.dp)
                .fillMaxWidth()
                .height(40.dp),
        ) {
            if (focusLine != null) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = PlayerPagePadding, end = PlayerPagePadding - 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(1.dp)
                            .background(
                                Brush.horizontalGradient(
                                    listOf(
                                        scheme.outlineVariant.copy(alpha = 0f),
                                        scheme.outlineVariant.copy(alpha = 0.45f),
                                        scheme.outlineVariant.copy(alpha = 0.25f),
                                    ),
                                ),
                            ),
                    )
                    Row(
                        modifier = Modifier
                            .heightIn(min = 32.dp)
                            .shadow(
                                elevation = if (glass.isDark) 6.dp else 4.dp,
                                shape = CircleShape,
                                ambientColor = glass.shadowAmbient,
                                spotColor = glass.shadowSpot,
                            )
                            .clip(CircleShape)
                            .background(glass.fill)
                            .border(0.6.dp, glass.border, CircleShape)
                            .pressable(
                                onClick = {
                                    browsing = false
                                    onPlayFrom(focusLine.timeMs)
                                },
                                role = Role.Button,
                                onClickLabel = stringResource(R.string.music_lyric_play_here),
                            )
                            .padding(start = 8.dp, end = 11.dp, top = 5.dp, bottom = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            XmIcons.Filled.PlayArrow,
                            contentDescription = stringResource(R.string.music_lyric_play_here),
                            modifier = Modifier.size(16.dp),
                            tint = scheme.primary,
                        )
                        Text(
                            text = formatDuration(focusLine.timeMs / 1000.0),
                            style = MaterialTheme.typography.labelMedium.tabular(),
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}

/** One line and its translation; [distance] is how many lines it is from the one being sung. */
@Composable
private fun LyricRow(
    line: LyricLine,
    translation: String?,
    distance: Int,
    focused: Boolean,
    animated: Boolean,
    onClick: () -> Unit,
) {
    val active = distance == 0
    val motion = MaterialTheme.motionScheme
    val alpha by animateFloatAsState(
        when {
            active -> 1f
            focused -> 0.9f
            distance == 1 -> 0.60f
            distance == 2 -> 0.42f
            else -> 0.26f
        },
        if (animated) motion.defaultEffectsSpec() else snap(),
        label = "lyricAlpha",
    )
    val scale by animateFloatAsState(
        if (active) ActiveLyricScale else 1f,
        if (animated) motion.defaultSpatialSpec() else snap(),
        label = "lyricScale",
    )
    val scheme = MaterialTheme.colorScheme
    val color by animateColorAsState(
        if (active) scheme.primary else scheme.onSurface,
        if (animated) motion.defaultEffectsSpec() else snap(),
        label = "lyricColor",
    )
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = LyricBandInset)
            .clip(RoundedCornerShape(14.dp))
            .quietClickable(role = Role.Button, onClick = onClick)
            .padding(start = PlayerPagePadding - LyricBandInset, end = PlayerPagePadding + 14.dp, top = 11.dp, bottom = 11.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(0f, 0.5f)
                this.alpha = alpha
            },
    ) {
        Text(
            line.text,
            style = MaterialTheme.typography.titleLarge.copy(
                fontSize = LyricFontSize, lineHeight = LyricLineHeight,
                letterSpacing = LyricLetterSpacing, fontWeight = FontWeight.Bold,
            ),
            color = color,
        )
        if (!translation.isNullOrBlank()) {
            Text(
                translation,
                Modifier.padding(top = 5.dp),
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontSize = LyricTranslationFontSize, letterSpacing = LyricTranslationLetterSpacing,
                ),
                color = color.copy(alpha = if (active) 0.85f else 0.72f),
            )
        }
    }
}

/** The lyric fades out softly at both edges instead of clipping sharply. */
private fun Modifier.lyricFade(): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            drawRect(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    LyricFadeTop to Color.Black,
                    1f - LyricFadeBottom to Color.Black,
                    1f to Color.Transparent,
                ),
                blendMode = BlendMode.DstIn,
            )
        }

/** The gap above the transport; the progress bar already keeps some room under its track. */
private val TransportGap = 12.dp

private const val ActiveLyricScale = 1.05f
private val LyricBandInset = 12.dp
private const val LyricFadeTop = 0.08f
private const val LyricFadeBottom = 0.14f

/**
 * The lyric reads as text to sing along to, not as a headline: a little smaller than a title, and spaced out so the
 * characters of a line stay apart at a glance.
 */
private val LyricFontSize = 22.sp
private val LyricLineHeight = 31.sp
private val LyricTranslationFontSize = 15.sp
private val LyricLetterSpacing = 2.sp
private val LyricTranslationLetterSpacing = 1.2.sp

/** Where the line being sung settles, as a share of the lyric's height. */
private const val LyricAnchor = 0.35f

private fun LazyListLayoutInfo.anchorOffset(): Int =
    viewportStartOffset + ((viewportEndOffset - viewportStartOffset) * LyricAnchor).toInt()

/** The line whose middle is nearest the anchor. */
private fun LazyListLayoutInfo.indexAtAnchor(): Int {
    val target = anchorOffset()
    return visibleItemsInfo.minByOrNull { abs(it.offset + it.size / 2 - target) }?.index ?: 0
}

/** Scrolls so the item at [index] sits at the anchor, or as close as the list allows; instantly when [spec] is null. */
private suspend fun LazyListState.anchor(index: Int, spec: AnimationSpec<Float>?) {
    repeat(2) {
        val info = layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.index == index }
        if (item == null) {
            scrollToItem(index)
            return@repeat
        }
        val delta = (item.offset + item.size / 2 - info.anchorOffset()).toFloat()
        if (spec == null) scrollBy(delta) else animateScrollBy(delta, spec)
        return
    }
}

/** Lyrics found by the plugins that search lyrics; choosing one uses it for the song from now on. */
@Composable
private fun LyricSearchSheet(song: MusicItem, deps: MusicPlayerDeps, onChosen: () -> Unit, onDismiss: () -> Unit) {
    val failed = stringResource(R.string.music_lyric_failed)
    val lyricSnackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var results by remember(song.key) { mutableStateOf<List<MusicItem>?>(null) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(song.key) {
        val targets = deps.lyrics.lyricSearchTargets()
        val firstArtist = io.github.marckuku.listentime.core.plugin.splitArtists(song.artist).firstOrNull().orEmpty()
        val musicQuery = listOf(song.title.trim(), firstArtist).filter { it.isNotEmpty() }.joinToString(" ")
        results = coroutineScope {
            targets.map { (platform, searchType) ->
                async {
                    try {
                        val q = if (searchType == SearchType.Music && musicQuery.isNotBlank()) musicQuery else song.title
                        deps.catalog.search(platform, q, 1, searchType).items.filterIsInstance<MusicItem>()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        emptyList()
                    }
                }
            }.awaitAll().flatten()
        }
    }
    FloatingSheet(
        onDismiss = onDismiss,
        verticalSpacing = 12.dp,
    ) { dismiss ->
        FloatingSheetHeader(
            title = stringResource(R.string.music_lyric_search),
            supporting = song.title,
            onDismiss = dismiss,
        )
        val found = results
        when {
            found == null -> ListSkeleton(Modifier.heightIn(max = 460.dp))
            found.isEmpty() -> Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.music_nothing), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> Surface(shape = RoundedCornerShape(18.dp), color = sheetRaisedSurfaceColor()) {
                val edgeState = rememberLazyListState()
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 460.dp).softPanelEdges(edgeState), state = edgeState) {
                    itemsIndexed(found) { index, match ->
                        SongRow(match, onClick = {
                            if (busy) return@SongRow
                            busy = true
                            scope.launch {
                                val chosen = try {
                                    deps.lyrics.choose(song, match)
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    false
                                }
                                busy = false
                                if (chosen) onChosen() else scope.launch { lyricSnackbar.showSnackbar(failed) }
                            }
                        })
                        if (index < found.lastIndex) {
                            MediaHairlineDivider(startIndent = 72.dp, endIndent = 16.dp)
                        }
                    }
                }
            }
        }
        SnackbarHost(lyricSnackbar)
    }
}

/** 评论 for a song: the plugin's pages of comments, read only. */
@Composable
private fun MusicComments(song: MusicItem, lyrics: MusicLyrics, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val locale = LocalConfiguration.current.locales[0]
    val list = remember(song.key) {
        ListSection(scope, { true }) { cursor ->
            val page = (cursor ?: 1L).toInt()
            val result = lyrics.comments(song, page)
            ListPage(result.items, if (result.isEnd) null else page + 1L)
        }
    }
    val state by list.flow.collectAsStateWithLifecycle()
    val lazy = rememberLazyListState()
    LaunchedEffect(list) { list.ensureLoaded() }
    LoadMoreEffect(
        { lazy.layoutInfo.visibleItemsInfo.lastOrNull()?.index },
        { state.items.size + 1 },
        state.next,
        state.items.size,
        onLoadMore = { list.loadMore() },
    )
    val failure = state.failure
    Box(modifier) {
        when {
            state.items.isEmpty() && failure != null -> InlineError(failure, onRetry = { list.refresh() }, modifier = Modifier.fillMaxSize())
            state.items.isEmpty() && (!state.loaded || state.loading) -> ListSkeleton()
            state.items.isEmpty() -> Column(
                Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(XmIcons.Outlined.ChatBubbleOutline, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.outlineVariant)
                Spacer(Modifier.size(12.dp))
                Text(stringResource(R.string.comment_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> LazyColumn(Modifier.fillMaxSize().softScrollEdges(lazy, overArtwork = true), state = lazy) {
                items(state.items) { comment -> MusicCommentRow(comment, locale) }
                item(key = "footer") {
                    PagingFooter(state.loading, failure != null, state.next != null, onRetry = { list.loadMore() })
                }
            }
        }
    }
}

/** Avatar, name, the comment, then when and where it was written and its likes; replies sit under it in a quiet box. */
@Composable
private fun MusicCommentRow(comment: MusicComment, locale: Locale) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(horizontal = PlayerPagePadding, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Avatar(comment.avatar, Modifier.size(36.dp))
        Column(Modifier.weight(1f)) {
            Text(
                comment.nickName, style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                comment.comment, Modifier.padding(top = 4.dp),
                style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp), color = scheme.onSurface,
            )
            if (comment.replies.isNotEmpty()) {
                Column(
                    Modifier.padding(top = 8.dp).fillMaxWidth().clip(MaterialTheme.shapes.medium)
                        .padding(0.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    comment.replies.forEach { reply ->
                        Text(
                            "${reply.nickName}: ${reply.comment}", style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                val meta = listOfNotNull(
                    comment.createAt?.let { formatDate(it, locale) },
                    comment.location?.takeIf { it.isNotBlank() },
                    comment.replies.size.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.comment_replies, it, it) },
                ).joinToString(" · ")
                Text(
                    meta, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                val likes = comment.like ?: 0
                if (likes > 0) {
                    Icon(XmIcons.Outlined.ThumbUpOutlined, null, Modifier.size(16.dp), tint = scheme.onSurfaceVariant)
                    Text(
                        formatCount(likes), Modifier.padding(start = 4.dp), style = MaterialTheme.typography.labelMedium,
                        color = scheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

internal val MusicPlayMode.icon: ImageVector
    get() = when (this) {
        MusicPlayMode.Queue -> XmIcons.Outlined.Repeat
        MusicPlayMode.Single -> XmIcons.Outlined.RepeatOne
        MusicPlayMode.Shuffle -> XmIcons.Outlined.Shuffle
    }

@get:StringRes
internal val MusicPlayMode.label: Int
    get() = when (this) {
        MusicPlayMode.Queue -> R.string.music_mode_queue
        MusicPlayMode.Single -> R.string.music_mode_single
        MusicPlayMode.Shuffle -> R.string.music_mode_shuffle
    }

@get:StringRes
internal val MusicQuality.label: Int
    get() = when (this) {
        MusicQuality.Low -> R.string.music_quality_low
        MusicQuality.Standard -> R.string.music_quality_standard
        MusicQuality.High -> R.string.music_quality_high
        MusicQuality.Super -> R.string.music_quality_super
    }

/** A song sung by several artists: which one to open. Picking needs no network, so it answers at once. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ArtistPicker(artists: List<String>, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    FloatingSheet(
        onDismiss = onDismiss,
        verticalSpacing = 12.dp,
    ) { dismiss ->
        FloatingSheetHeader(title = stringResource(R.string.music_pick_artist), onDismiss = dismiss)
        Column(verticalArrangement = Arrangement.spacedBy(2.5.dp)) {
            artists.forEachIndexed { index, name ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(splicedItemShape(index, artists.size))
                        .background(sheetRaisedSurfaceColor())
                        .quietClickable(role = Role.Button) {
                            dismiss()
                            onPick(name)
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    io.github.marckuku.listentime.ui.components.MusicCover(null, Modifier.size(38.dp), CircleShape)
                    Text(
                        text = name,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp),
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(XmIcons.Outlined.ChevronRight, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** How long the lyric waits after a drag before it follows the song again. */
private const val LyricFollowDelayMs = 3_000L
