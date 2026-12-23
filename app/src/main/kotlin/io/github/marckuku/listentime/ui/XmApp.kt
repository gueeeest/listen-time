package io.github.marckuku.listentime.ui

import io.github.marckuku.listentime.settings.ContentModules
import io.github.marckuku.listentime.core.media.MusicPlaySource
import io.github.marckuku.listentime.core.model.MusicItem
import io.github.marckuku.listentime.core.media.SongResume
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.*
import androidx.navigation3.ui.NavDisplay
import io.github.marckuku.listentime.R
import io.github.marckuku.listentime.XmApplication
import io.github.marckuku.listentime.account.AccountViewModel
import io.github.marckuku.listentime.browse.AlbumViewModel
import io.github.marckuku.listentime.browse.AllAlbumsViewModel
import io.github.marckuku.listentime.browse.AnchorViewModel
import io.github.marckuku.listentime.browse.CategoriesViewModel
import io.github.marckuku.listentime.browse.CategoryAlbumsViewModel
import io.github.marckuku.listentime.browse.DiscoverViewModel
import io.github.marckuku.listentime.browse.RankingsViewModel
import io.github.marckuku.listentime.browse.RouteStores
import io.github.marckuku.listentime.browse.SearchViewModel
import io.github.marckuku.listentime.core.account.AccountsState
import io.github.marckuku.listentime.core.book.BookManager
import io.github.marckuku.listentime.core.book.model.Book
import io.github.marckuku.listentime.core.book.model.SearchBook
import io.github.marckuku.listentime.core.designsystem.*
import io.github.marckuku.listentime.core.media.PlaybackArbiter
import io.github.marckuku.listentime.core.media.PlaybackController
import io.github.marckuku.listentime.core.model.CategoryChannel
import io.github.marckuku.listentime.core.media.PlaybackHolder
import io.github.marckuku.listentime.core.media.PlaybackPhase
import io.github.marckuku.listentime.ui.components.LocalPlaybackRunning
import io.github.marckuku.listentime.book.BookReadAloudController
import io.github.marckuku.listentime.core.model.Playable
import io.github.marckuku.listentime.core.model.CategoryGroup
import io.github.marckuku.listentime.core.model.HotWord
import io.github.marckuku.listentime.core.protocol.XmlyTranscript
import io.github.marckuku.listentime.core.speech.TranscriptManager
import io.github.marckuku.listentime.speech.AutoTranscriptCoordinator
import io.github.marckuku.listentime.library.CommentActions
import io.github.marckuku.listentime.library.LibraryActions
import io.github.marckuku.listentime.download.DownloadActions
import io.github.marckuku.listentime.download.DownloadsViewModel
import io.github.marckuku.listentime.core.download.DownloadState
import io.github.marckuku.listentime.library.LibraryViewModel
import io.github.marckuku.listentime.music.MusicBrowseViewModel
import io.github.marckuku.listentime.music.MusicDetailKind
import io.github.marckuku.listentime.music.MusicSearchViewModel
import io.github.marckuku.listentime.core.model.MusicAlbum
import io.github.marckuku.listentime.core.model.MusicArtist
import io.github.marckuku.listentime.core.model.MusicSheet
import io.github.marckuku.listentime.music.MusicDetailViewModel
import io.github.marckuku.listentime.music.musicDetailItem
import io.github.marckuku.listentime.music.routeRaw
import io.github.marckuku.listentime.core.model.PluginMedia
import io.github.marckuku.listentime.music.PluginsViewModel
import io.github.marckuku.listentime.ui.components.ImportSheetSheet
import io.github.marckuku.listentime.ui.components.LocalDockHeight
import io.github.marckuku.listentime.ui.components.LocalHideBackNavigation
import io.github.marckuku.listentime.settings.AppLanguage
import io.github.marckuku.listentime.settings.ContentPreference
import io.github.marckuku.listentime.settings.ThemeColors
import io.github.marckuku.listentime.settings.ThemeMode
import io.github.marckuku.listentime.settings.setAppLanguage
import io.github.marckuku.listentime.update.UpdateService
import io.github.marckuku.listentime.ui.screens.*
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@Composable
fun XmApp(
    requestPlayer: Boolean = false,
    consumeRequest: () -> Unit = {},
    pendingLocalBook: PendingLocalBook? = null,
    consumeLocalBook: () -> Unit = {},
) {
    val application = LocalContext.current.applicationContext as XmApplication
    val accounts: AccountViewModel = viewModel(
        factory = AccountViewModel.factory(application.accounts, application.login, application.playback, application.profile),
    )
    val discover: DiscoverViewModel = viewModel(factory = DiscoverViewModel.factory(application.home, application.browse, application.accounts))
    val search: SearchViewModel = viewModel(factory = SearchViewModel.factory(application.search, application.discovery, application.searchHistory))
    val allAlbums: AllAlbumsViewModel = viewModel(factory = AllAlbumsViewModel.factory(application.browse))
    val categories: CategoriesViewModel = viewModel(factory = CategoriesViewModel.factory(application.discovery))
    val categoryAlbums: CategoryAlbumsViewModel = viewModel(factory = CategoryAlbumsViewModel.factory(application.discovery))
    val rankings: RankingsViewModel = viewModel(factory = RankingsViewModel.factory(application.discovery))
    val library: LibraryViewModel = viewModel(factory = LibraryViewModel.factory(application))
    val downloads: DownloadsViewModel = viewModel(factory = DownloadsViewModel.factory(application))
    val plugins: PluginsViewModel = viewModel(factory = PluginsViewModel.factory(application))
    val musicBrowse: MusicBrowseViewModel = viewModel(factory = MusicBrowseViewModel.factory(application))
    val musicSearch: MusicSearchViewModel = viewModel(factory = MusicSearchViewModel.factory(application))
    val preference by application.contentPreference.state.collectAsStateWithLifecycle()
    // A launch returns to the tab it was last on; the first launch opens on the kind that comes first.
    val start = remember {
        application.contentPreference.lastTab()?.let { name -> Destination.entries.firstOrNull { it.name == name } }
            ?: tabs(preference).first()
    }
    var lastSelected by rememberSaveable { mutableStateOf(start) }
    val selected = lastSelected.takeIf { it in tabs(preference) } ?: preference.first.destination
    LaunchedEffect(selected, lastSelected) {
        lastSelected = selected
        application.contentPreference.setLastTab(selected.name)
    }
    // Album and anchor pages live as long as their route is on the stack.
    val routeStores: RouteStores = viewModel()
    val albumPage: @Composable (AppRoute.AlbumPage) -> AlbumViewModel = { route ->
        viewModel(
            viewModelStoreOwner = routeStores.owner(route.contentKey),
            factory = AlbumViewModel.factory(route.albumId, application.album, application.accounts, application.libraryActions, application.downloadActions, application.listens),
        )
    }
    val anchorPage: @Composable (AppRoute.AnchorPage) -> AnchorViewModel = { route ->
        viewModel(viewModelStoreOwner = routeStores.owner(route.contentKey), factory = AnchorViewModel.factory(route, application.anchor, application.accounts, application.libraryActions))
    }
    val musicPage: @Composable (AppRoute.MusicDetail) -> MusicDetailViewModel? = { route ->
        val kind = MusicDetailKind.entries.firstOrNull { it.name == route.kind }
        val item = kind?.let { musicDetailItem(it, route.platform, route.raw) }
        if (kind == null || item == null) null
        else viewModel(viewModelStoreOwner = routeStores.owner(route.contentKey), factory = MusicDetailViewModel.factory(application.musicCatalog, kind, item))
    }
    // A song's artist or album, found in the song's plugin before the page loads.
    val musicLookupPage: @Composable (AppRoute.MusicLookup) -> MusicDetailViewModel? = { route ->
        val kind = MusicDetailKind.entries.firstOrNull { it.name == route.kind }
        val found = kind?.let { io.github.marckuku.listentime.music.musicLookupRoute(it, route.platform, route.song, route.name) }
        if (kind == null || found == null) null
        else viewModel(
            viewModelStoreOwner = routeStores.owner(route.contentKey),
            factory = MusicDetailViewModel.factory(application.musicCatalog, kind, found.first, found.second),
        )
    }
    // 下载 in every song menu and on the player reads the same tasks and the same download quality setting.
    val songDownloads = remember(application) {
        io.github.marckuku.listentime.ui.components.SongDownloads(
            application.downloadActions.tasks, application.musicQuality.download,
            application.downloadActions::downloadSong, application.downloadActions::pause, application.downloadActions::resume,
        )
    }
    val running by remember(application) {
        application.arbiter.nowPlaying.map { it.phase == PlaybackPhase.Playing }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(false)
    val appSnackbar = remember { SnackbarHostState() }
    val appScope = rememberCoroutineScope()
    CompositionLocalProvider(
        LocalPlaybackRunning provides running,
        io.github.marckuku.listentime.ui.components.LocalAppSnackbar provides appSnackbar,
        io.github.marckuku.listentime.ui.components.LocalAppSnackbarScope provides appScope,
        io.github.marckuku.listentime.ui.components.LocalMusicLibrary provides application.musicLibrary,
        io.github.marckuku.listentime.ui.components.LocalSongDownloads provides songDownloads,
    ) { XmAppContent(
        selected, { lastSelected = it }, accounts, discover, search, allAlbums, categories, categoryAlbums, rankings, albumPage,
        anchorPage = anchorPage, onRoutePopped = routeStores::remove, playback = application.playback, library = library, downloads = downloads, downloadActions = application.downloadActions,
        transcript = application.transcript, speech = application.speech, transcriptCoordinator = application.autoTranscript,
        libraryActions = application.libraryActions, comments = application.commentActions,
        plugins = plugins, musicBrowse = musicBrowse, musicPage = musicPage, musicLookupPage = musicLookupPage, musicSearch = musicSearch,
        musicPlayer = remember(application) {
            MusicPlayerDeps(
                application.music,
                application.musicLyrics,
                application.musicCatalog,
                application.musicLibrary,
                application.musicSources,
                application.plugins,
            )
        },
        arbiter = remember(application) { application.arbiter },
        bookManager = application.books,
        readAloud = application.bookReadAloud, requestPlayer = requestPlayer, consumeRequest = consumeRequest,
        pendingLocalBook = pendingLocalBook, consumeLocalBook = consumeLocalBook,
        bookSearchPage = { viewModel(viewModelStoreOwner = routeStores.owner(AppRoute.BookSearch.contentKey)) },
        updates = application.updates,
        contentPreference = preference,
        onContentPreference = application.contentPreference::set,
    ) }
}

@Composable
internal fun XmAppContent(
    selected: Destination,
    onSelect: (Destination) -> Unit,
    accounts: AccountViewModel? = null,
    discover: DiscoverViewModel? = null,
    search: SearchViewModel? = null,
    allAlbums: AllAlbumsViewModel? = null,
    categories: CategoriesViewModel? = null,
    categoryAlbums: CategoryAlbumsViewModel? = null,
    rankings: RankingsViewModel? = null,
    albumPage: @Composable (AppRoute.AlbumPage) -> AlbumViewModel? = { null },
    anchorPage: @Composable (AppRoute.AnchorPage) -> AnchorViewModel? = { null },
    onRoutePopped: (Any) -> Unit = {},
    playback: PlaybackController? = null,
    library: LibraryViewModel? = null,
    transcript: XmlyTranscript? = null,
    speech: TranscriptManager? = null,
    transcriptCoordinator: AutoTranscriptCoordinator? = null,
    libraryActions: LibraryActions? = null,
    comments: CommentActions? = null,
    downloads: DownloadsViewModel? = null,
    downloadActions: DownloadActions? = null,
    plugins: PluginsViewModel? = null,
    musicBrowse: MusicBrowseViewModel? = null,
    musicPage: @Composable (AppRoute.MusicDetail) -> MusicDetailViewModel? = { null },
    musicLookupPage: @Composable (AppRoute.MusicLookup) -> MusicDetailViewModel? = { null },
    musicSearch: MusicSearchViewModel? = null,
    musicPlayer: MusicPlayerDeps? = null,
    updates: UpdateService? = null,
    contentPreference: ContentModules = ContentModules(),
    onContentPreference: (ContentModules) -> Unit = {},
    arbiter: PlaybackArbiter? = null,
    readAloud: BookReadAloudController? = null,
    requestPlayer: Boolean = false,
    consumeRequest: () -> Unit = {},
    pendingLocalBook: PendingLocalBook? = null,
    consumeLocalBook: () -> Unit = {},
    bookManager: BookManager? = null,
    bookSearchPage: @Composable () -> BookSearchViewModel = { viewModel() },
) {
    val stack = rememberNavBackStack(AppRoute.Home)
    val navigator = remember(stack, accounts) {
        AccountNavigator(stack) { removed ->
            when (removed) {
                is AppRoute.ImportLogin -> accounts?.closeImport()
                AppRoute.PhoneLogin -> accounts?.closePhone()
                AppRoute.Search, is AppRoute.AllAlbums, is AppRoute.CategoryAlbums, is AppRoute.HotRanking,
                is AppRoute.AlbumPage, is AppRoute.AnchorPage, AppRoute.Player, AppRoute.Plugins, is AppRoute.MusicDetail, is AppRoute.MusicLookup, AppRoute.MusicSearch,
                AppRoute.Recent, is AppRoute.LibraryPage, is AppRoute.LocalSheet, AppRoute.LibrarySearch,
                AppRoute.Downloads, AppRoute.AiSettings, AppRoute.VoicePool, AppRoute.Appearance, AppRoute.ListenSettings, AppRoute.SpeechGlossaries, AppRoute.MusicSettings, AppRoute.BookSettings, AppRoute.About,
                AppRoute.BookSources, AppRoute.BookSearch, is AppRoute.BookDetail, is AppRoute.BookReader,
                is AppRoute.Licenses -> Unit
                else -> accounts?.clearError()
            }
        }
    }
    // Keep the underlying page, bottom bar and mini player untouched while the player or book reader overlays them.
    val pages = stack.filterNot { it == AppRoute.Player || it is AppRoute.BookReader }
    val isHome = pages.lastOrNull() == AppRoute.Home
    val activeBookReader = stack.lastOrNull { it is AppRoute.BookReader } as? AppRoute.BookReader
    val isPlayer = stack.lastOrNull() == AppRoute.Player
    val readerCoveredByRoute = activeBookReader != null &&
        stack.lastOrNull() != activeBookReader &&
        stack.lastOrNull() != AppRoute.Player
    val bookOriginsCache = remember { HashMap<String, List<SearchBook>>() }
    val bookCoverRegistry = remember { HashMap<String, Rect>() }
    var bookReaderClosing by remember { mutableStateOf(false) }
    var bookOpenRect by remember { mutableStateOf<Rect?>(null) }
    var bookOpenFromShelf by remember { mutableStateOf(false) }
    val stateHolder = rememberSaveableStateHolder()
    val security = rememberSensitiveWindow()
    val accountState = accounts?.accounts?.collectAsStateWithLifecycle()?.value ?: AccountsState.Ready(emptyList())
    val hotWords = search?.state?.collectAsStateWithLifecycle()?.value?.hotWords.orEmpty()
    // What the mini player shows, which is also what the player opens on and what the system session is keyed on. Lists
    // and pages read the same thing, so a song that is only waiting its turn is not marked as the one playing.
    val holding = arbiter?.nowPlaying?.collectAsStateWithLifecycle()?.value
    // Both players publish their position four times a second; the song does not change that often, so what is read
    // here changes only when it does. The arbiter owns this while it is around, and then nothing is subscribed at all.
    val songFlow = remember(musicPlayer) { musicPlayer?.playback?.state?.map { it.song }?.distinctUntilChanged() }
    val loadedSong = if (arbiter == null) songFlow?.collectAsStateWithLifecycle(null)?.value else null
    val playingSong = if (arbiter != null) (holding?.item as? Playable.Song)?.music else loadedSong
    val shownTrack = (holding?.item as? Playable.Episode)?.track?.id
    val trackFlow = remember(playback) { playback?.state?.map { it.selection?.track?.id }?.distinctUntilChanged() }
    val playingTrack = if (arbiter != null) shownTrack else trackFlow?.collectAsStateWithLifecycle(null)?.value
    val nowPlaying = NowPlaying(
        songKey = playingSong?.key, trackId = playingTrack.takeIf { playingSong == null },
        narrationKey = holding?.takeIf { it.holder == PlaybackHolder.Narration }?.item?.key,
    )
    val installedPlugins = plugins?.plugins?.collectAsStateWithLifecycle()?.value.orEmpty()

    val tabOrder = tabs(contentPreference)
    // Back on the first tab of the preference goes there, not to 听书.
    val firstTab = tabOrder.first()
    BackHandler(enabled = !isPlayer && activeBookReader == null && isHome && selected != firstTab) { onSelect(firstTab) }
    LaunchedEffect(accounts?.importCompleted) {
        if (accounts?.importCompleted == true) {
            navigator.authenticated()
            accounts.consumeImport()
        }
    }
    fun openPhone() {
        if (!navigator.push(AppRoute.PhoneLogin)) return
        accounts?.clearError()
    }
    fun openSearch() {
        if (!navigator.push(AppRoute.Search)) return
        search?.clear()
    }
    fun openAllAlbums(categoryId: Int) {
        if (!navigator.push(AppRoute.AllAlbums(categoryId))) return
        allAlbums?.start(categoryId)
    }
    fun openCategory(group: CategoryGroup, channel: CategoryChannel?) {
        if (!navigator.push(AppRoute.CategoryAlbums(group.id, group.title, channel?.relationMetadataValueId, channel?.title))) return
        categoryAlbums?.start(group.id, channel?.relationMetadataValueId)
    }
    fun openAlbum(albumId: String) {
        navigator.push(AppRoute.AlbumPage(albumId))
    }
    fun openAnchor(uid: String) {
        navigator.push(AppRoute.AnchorPage(uid))
    }
    fun openMusic(kind: MusicDetailKind, item: PluginMedia) {
        navigator.push(AppRoute.MusicDetail(kind.name, item.platform, item.id, item.routeRaw()))
    }
    /** A song's artist or album: the page opens at once on [name] and finds the plugin's own object. */
    fun openLookup(kind: MusicDetailKind, song: io.github.marckuku.listentime.core.model.MusicItem, name: String) {
        navigator.push(AppRoute.MusicLookup(kind.name, song.platform, song.routeRaw(), name))
    }
    /** Nothing matched: the page gives way to a search for [route]'s name on its plugin, and back skips it. */
    fun lookupToSearch(route: AppRoute.MusicLookup) {
        val kind = MusicDetailKind.entries.firstOrNull { it.name == route.kind }
        val type = if (kind == MusicDetailKind.Album) io.github.marckuku.listentime.core.plugin.SearchType.Album
        else io.github.marckuku.listentime.core.plugin.SearchType.Artist
        musicSearch?.searchFor(route.name, route.platform, type)
        val index = stack.indexOf(route)
        if (index < 0) return
        if (AppRoute.MusicSearch in stack || index != stack.lastIndex) {
            stack.removeAt(index)
            navigator.push(AppRoute.MusicSearch)
        } else {
            stack[index] = AppRoute.MusicSearch
        }
    }
    fun openMusic(item: PluginMedia) = when (item) {
        is MusicSheet -> openMusic(MusicDetailKind.Sheet, item)
        is MusicAlbum -> openMusic(MusicDetailKind.Album, item)
        is MusicArtist -> openMusic(MusicDetailKind.Artist, item)
        else -> Unit
    }
    fun openAlbumAnchor(albumId: String, uid: String?) {
        if (uid != null) openAnchor(uid)
        else navigator.push(AppRoute.AnchorPage(albumId, resolveFromAlbum = true))
    }
    fun openPlayer() {
        if (stack.lastOrNull() == AppRoute.Player) return
        // An older saved stack may have left the player under an account page.
        stack.remove(AppRoute.Player)
        navigator.push(AppRoute.Player)
    }
    LaunchedEffect(requestPlayer) {
        if (requestPlayer) {
            if (holding?.active == true) openPlayer()
            consumeRequest()
        }
    }
    val links = DiscoverLinks(::openSearch, ::openAllAlbums, { navigator.push(AppRoute.HotRanking(it)) }, ::openCategory, ::openAlbum, ::openAnchor)
    fun playSaved(albumId: String, trackId: String, positionMs: Long) {
        playback?.playSaved(albumId, trackId, positionMs, seekIfLoaded = true)
    }
    fun playHistoryEpisode(albumId: String, trackId: String, positionMs: Long) {
        playback?.playSaved(albumId, trackId, positionMs, seekIfLoaded = false)
    }
    // 继续听 and 最近播放 bring a song back with the list it was played from, where it stopped.
    fun playSong(resume: SongResume) {
        musicPlayer?.playback?.playList(resume.songs, resume.index, source = resume.source, positionMs = resume.positionMs)
    }
    // 从链接导入 opens over the 听过 page; the sheet it creates opens on top of it.
    var importing by remember { mutableStateOf(false) }
    val libraryLinks = LibraryLinks(
        onOpenAlbum = ::openAlbum,
        onPlay = ::playHistoryEpisode,
        onPlaySong = ::playSong,
        onOpenRecent = { navigator.push(AppRoute.Recent) },
        onOpenSection = { navigator.push(AppRoute.LibraryPage(it.name)) },
        onOpenStarred = { openMusic(MusicDetailKind.Sheet, it) },
        // Hooks for the next steps: library search and 导入.
        onOpenSheet = { navigator.push(AppRoute.LocalSheet(it)) },
        onSearch = { navigator.push(AppRoute.LibrarySearch) },
        onImportSheet = { importing = true },
        onPlayLikes = { songs -> musicPlayer?.playback?.playList(songs, 0, source = MusicPlaySource.Likes) },
        onLogin = ::openPhone,
    )
    val libraryTab: @Composable () -> Unit = {
        if (library != null) {
            LibraryScreen(
                library, musicPlayer?.library, accountState.hasAccounts, nowPlaying, libraryLinks,
                modules = contentPreference,
            )
        }
    }
    fun openImport(identity: String? = null) {
        val wasImport = stack.lastOrNull() is AppRoute.ImportLogin
        if (!navigator.push(AppRoute.ImportLogin(identity))) return
        if (!wasImport) accounts?.beginImport()
    }
    fun openBookDetail(book: Book, origins: List<SearchBook> = emptyList()) {
        if (!navigator.push(AppRoute.BookDetail(encodeBookRoute(book)))) return
        if (origins.isNotEmpty()) {
            bookOriginsCache[book.bookUrl] = origins
            bookManager?.saveSwitchSources(book, origins)
        }
    }
    fun openBookReader(book: Book, chapterIndex: Int = -1, fromShelf: Boolean = false) {
        if (activeBookReader != null) return
        val route = AppRoute.BookReader(encodeBookRoute(book), chapterIndex)
        if (!navigator.push(route)) return
        // Synchronously warm in-memory TOC & cached chapter so frame 0 renders real text cleanly.
        bookManager?.warmCacheSync(book, chapterIndex)
        bookOpenFromShelf = fromShelf
        bookOpenRect = if (fromShelf) bookCoverRegistry[book.bookUrl] else null
        bookReaderClosing = false
    }
    fun openAiSettingsFromAnywhere() {
        stack.remove(AppRoute.Player)
        navigator.push(AppRoute.AiSettings, bypassCooldown = true)
    }
    fun closeBookReader() {
        if (activeBookReader == null || bookReaderClosing) return
        bookReaderClosing = true
    }

    val appContext = LocalContext.current
    val appResources = androidx.compose.ui.platform.LocalResources.current
    val appSnackbar = io.github.marckuku.listentime.ui.components.LocalAppSnackbar.current
    val localImportScope = rememberCoroutineScope()
    LaunchedEffect(pendingLocalBook, bookManager) {
        val request = pendingLocalBook ?: return@LaunchedEffect
        val manager = bookManager ?: return@LaunchedEffect
        consumeLocalBook()
        // Launch in a scope decoupled from pendingLocalBook so clearing it does not cancel the import.
        localImportScope.launch {
            val result = importLocalBookUri(appContext, manager, request.uri, request.mimeType)
            result.onSuccess { info ->
                if (Destination.Book in tabs(contentPreference)) {
                    onSelect(Destination.Book)
                }
                stack.removeAll { it == AppRoute.Player || it is AppRoute.BookReader }
                bookReaderClosing = false
                bookOpenFromShelf = false
                bookOpenRect = null
                manager.warmCacheSync(info.book, info.book.durChapterIndex)
                navigator.push(AppRoute.BookReader(encodeBookRoute(info.book), info.book.durChapterIndex))
                val msg = if (info.alreadyOnShelf) {
                    appResources.getString(R.string.book_local_opened_existing, info.book.name)
                } else {
                    appResources.getString(R.string.book_local_imported_single, info.book.name)
                }
                appSnackbar?.showSnackbar(msg)
            }.onFailure {
                appSnackbar?.showSnackbar(appResources.getString(R.string.book_local_import_failed))
            }
        }
    }

    val spatial = rememberPageSlideSpec()
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1 else -1
    var dockHeight by remember { mutableStateOf(0.dp) }
    var railExpandedOverride by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val routeDecorator = remember(onRoutePopped) {
        NavEntryDecorator<NavKey>(onPop = onRoutePopped) { entry ->
            CompositionLocalProvider(LocalDockHeight provides dockHeight) { entry.Content() }
        }
    }
    ProvideWindowAdaptiveSpec {
    val windowSpec = LocalWindowSpec.current
    val bottomBar = !windowSpec.useSideNav
    val railExpanded = railExpandedOverride ?: windowSpec.expandRailByDefault
    CompositionLocalProvider(
        LocalBookCoverRegistry provides bookCoverRegistry,
        io.github.marckuku.listentime.ui.components.LocalMusicLookup provides ::openLookup,
        io.github.marckuku.listentime.ui.components.LocalOpenAiSettings provides ::openAiSettingsFromAnywhere,
    ) {
    Box(Modifier.fillMaxSize()) {
    Row(Modifier.fillMaxSize().zIndex(if (readerCoveredByRoute) 2f else 0f)) {
        if (windowSpec.useSideNav) {
            TabletNavigationRail(
                destinations = tabOrder,
                selected = selected,
                onSelect = { target ->
                    if (!isHome) stack.removeAll { it != AppRoute.Home }
                    onSelect(target)
                },
                expanded = railExpanded,
                canExpand = windowSpec.canExpandRail,
                onToggleExpanded = { railExpandedOverride = !railExpanded },
            )
        }
        // Each route reserves space at the end of its scrollable content, never below the viewport.
        Box(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .then(
                    if (windowSpec.useSideNav) {
                        Modifier.consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Start))
                    } else {
                        Modifier
                    },
                )
                .imePadding(),
        ) {
            val density = LocalDensity.current
            val bottomInset = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)
            NavDisplay(
                backStack = pages,
                onBack = { if (!isPlayer && (activeBookReader == null || readerCoveredByRoute)) navigator.pop() },
                modifier = Modifier.fillMaxSize()
                    .consumeWindowInsets(bottomInset)
                    .clipToBounds(),
                entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator(), routeDecorator),
                transitionSpec = { openTransform(direction, spatial, effects) },
                // Back, by gesture from either edge or by button, is the opening slide in reverse (see BackMotion.kt).
                popTransitionSpec = { backTransform(direction, spatial, effects) },
                predictivePopTransitionSpec = { backTransform(direction, spatial, effects) },
                entryProvider = entryProvider {
                    entry<AppRoute.Home> {
                        Surface(Modifier.fillMaxSize()) {
                            Crossfade(selected, animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(), label = "tab") { tab ->
                                val meDetailPane: @Composable (MeSettingSection) -> Unit = { section ->
                                    val app = LocalContext.current.applicationContext as? XmApplication
                                    CompositionLocalProvider(LocalHideBackNavigation provides true) {
                                        Crossfade(
                                            targetState = section,
                                            animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
                                            label = "meDetail",
                                        ) { activeSection ->
                                            when (activeSection) {
                                                MeSettingSection.Listen -> if (app != null) {
                                                    ListenSettingsPage(
                                                        accounts = accountState,
                                                        accountAvatars = accounts?.avatars.orEmpty(),
                                                        accountBusy = accounts?.busy == true,
                                                        accountErrorCode = accounts?.errorCode,
                                                        onAccounts = { navigator.push(AppRoute.Accounts) },
                                                        onLogin = ::openPhone,
                                                        uploader = playback?.historyUpload,
                                                        episodeCache = app.episodeCache,
                                                        speech = app.speech,
                                                        onOpenGlossaries = { navigator.push(AppRoute.SpeechGlossaries) },
                                                        onBack = {},
                                                    )
                                                }
                                                MeSettingSection.Music -> if (app != null) {
                                                    val protocolSettings = plugins?.protocolSettings?.collectAsStateWithLifecycle()?.value
                                                        ?: io.github.marckuku.listentime.core.plugin.ProtocolSettings()
                                                    MusicSettingsPage(
                                                        pluginCount = installedPlugins.count { it.enabled },
                                                        quality = app.musicQuality,
                                                        cache = app.musicMediaCache,
                                                        onPlugins = { navigator.push(AppRoute.Plugins) },
                                                        protocols = protocolSettings,
                                                        onProtocolToggle = plugins?.let { vm -> { protocol, enabled -> vm.setProtocolEnabled(protocol, enabled) } },
                                                        onBack = {},
                                                    )
                                                }
                                                MeSettingSection.Book -> if (bookManager != null) {
                                                    BookSettingsPage(
                                                        bookManager = bookManager,
                                                        onOpenSources = { navigator.push(AppRoute.BookSources) },
                                                        onOpenTts = { navigator.push(AppRoute.BookTts) },
                                                        onBack = {},
                                                    )
                                                }
                                                MeSettingSection.Appearance -> if (app != null) {
                                                    AppearanceScreen(app.appearance) {}
                                                }
                                                MeSettingSection.Downloads -> if (downloads != null) {
                                                    DownloadsScreen(
                                                        downloads, ::openAlbum, nowPlaying = nowPlaying,
                                                        onPlay = { albumId, trackId -> playback?.playEpisode(albumId, trackId) },
                                                        onPlaySongs = { songs, index -> musicPlayer?.playback?.playList(songs, index, source = MusicPlaySource(MusicPlaySource.Type.Download)) },
                                                        onBack = {},
                                                    )
                                                }
                                                MeSettingSection.Ai -> if (app != null) {
                                                    val voicePool by app.books.multiRoleStore.voicePool.collectAsStateWithLifecycle()
                                                    AiSettingsPage(
                                                        store = app.aiSettings,
                                                        client = app.aiClient,
                                                        voicePoolSummary = voicePoolSummaryText(voicePool),
                                                        onOpenVoicePool = { navigator.push(AppRoute.VoicePool) },
                                                        onEnabledChanged = { app.bookReadAloud.refreshMultiRoleBindings(requeue = true) },
                                                        onBack = {},
                                                    )
                                                }
                                                MeSettingSection.Backup -> if (app != null) {
                                                    BackupPage(app.backup) {}
                                                }
                                                MeSettingSection.About -> if (app != null) {
                                                    AboutPage(app.updates, { navigator.push(AppRoute.Licenses()) }) {}
                                                }
                                            }
                                        }
                                    }
                                }
                                TabContent(tab, stateHolder, accounts, discover, categories, rankings, hotWords, links,
                                    { navigator.push(AppRoute.Accounts) }, ::openPhone, library, downloads, ::openAlbum, ::openAnchor, { albumId, trackId, positionMs -> playback?.playSaved(albumId, trackId, positionMs) },
                                    { albumId, trackId -> playback?.playEpisode(albumId, trackId) },
                                    { songs -> musicPlayer?.playback?.playList(songs, 0, source = MusicPlaySource(MusicPlaySource.Type.Download)) }, plugins, { navigator.push(AppRoute.Plugins) }, musicBrowse,
                                    { sheet, ranking -> openMusic(if (ranking) MusicDetailKind.TopList else MusicDetailKind.Sheet, sheet) },
                                    { navigator.push(AppRoute.MusicSearch) }, libraryTab = libraryTab, onDownloads = { navigator.push(AppRoute.Downloads) },
                                    onAiSettings = { navigator.push(AppRoute.AiSettings) },
                                    onAppearance = { navigator.push(AppRoute.Appearance) },
                                    onListenSettings = { navigator.push(AppRoute.ListenSettings) },
                                    onMusicSettings = { navigator.push(AppRoute.MusicSettings) },
                                    onBookSettings = { navigator.push(AppRoute.BookSettings) },
                                    onBackup = { navigator.push(AppRoute.Backup) },
                                    onAbout = { navigator.push(AppRoute.About) },
                                    meDetailPane = meDetailPane,
                                    contentPreference = contentPreference, onContentPreference = onContentPreference,
                                    bookManager = bookManager,
                                    updates = updates,
                                    onBookSources = { navigator.push(AppRoute.BookSources) },
                                    onBookSearch = { navigator.push(AppRoute.BookSearch) },
                                    onOpenBookDetail = { b -> openBookDetail(b) },
                                    onOpenBookReader = { b -> openBookReader(b, fromShelf = true) })
                            }
                        }
                    }
                    entry<AppRoute.Search> {
                        Surface(Modifier.fillMaxSize()) { if (search != null) SearchScreen(search, ::openAlbum, ::openAnchor) { navigator.pop() } }
                    }
                    entry<AppRoute.AllAlbums> { route ->
                        Surface(Modifier.fillMaxSize()) { if (allAlbums != null) AllAlbumsScreen(allAlbums, route.categoryId, ::openAlbum) { navigator.pop() } }
                    }
                    entry<AppRoute.CategoryAlbums> { route ->
                        Surface(Modifier.fillMaxSize()) {
                            if (categoryAlbums != null) {
                                CategoryAlbumsScreen(categoryAlbums, route.groupId, route.groupTitle, route.channelId, route.channelTitle, ::openAlbum) { navigator.pop() }
                            }
                        }
                    }
                    entry<AppRoute.HotRanking> { route ->
                        Surface(Modifier.fillMaxSize()) { if (discover != null) HotRankingScreen(discover, route.pageId, ::openAlbum) { navigator.pop() } }
                    }
                    entry<AppRoute.AlbumPage>(clazzContentKey = { it.contentKey }) { route ->
                        Surface(Modifier.fillMaxSize()) {
                            albumPage(route)?.let { vm ->
                                AlbumScreen(
                                    vm, { navigator.pop() }, ::openAlbum,
                                    onOpenAnchor = { uid -> openAlbumAnchor(route.albumId, uid) },
                                    onPlayEpisode = { album, track -> playback?.playAlbum(album, track) },
                                    onPlaySaved = ::playSaved,
                                    playingTrackId = playingTrack.takeIf { playingSong == null },
                                )
                            }
                        }
                    }
                    entry<AppRoute.AnchorPage>(clazzContentKey = { it.contentKey }) { route ->
                        Surface(Modifier.fillMaxSize()) {
                            anchorPage(route)?.let { AnchorScreen(it, ::openAlbum) { navigator.pop() } }
                        }
                    }
                    entry<AppRoute.MusicSearch> {
                        Surface(Modifier.fillMaxSize()) {
                            if (musicSearch != null) {
                                val searchSource = plugins?.searchSource?.collectAsStateWithLifecycle()?.value
                                    ?: io.github.marckuku.listentime.music.AggregateSearchSource
                                val aggregateScope = plugins?.aggregateScope?.collectAsStateWithLifecycle()?.value
                                MusicSearchScreen(
                                    viewModel = musicSearch,
                                    plugins = plugins?.plugins?.collectAsStateWithLifecycle()?.value.orEmpty(),
                                    onBack = { navigator.pop() },
                                    onOpen = ::openMusic,
                                    onPlay = { musicPlayer?.playback?.playNow(it, MusicPlaySource(MusicPlaySource.Type.Search)) },
                                    onPlayNext = { musicPlayer?.playback?.addNext(it) },
                                    playingKey = playingSong?.key,
                                    source = searchSource,
                                    onSource = { plugins?.selectSearchSource(it) },
                                    aggregateScope = aggregateScope,
                                    onAggregateScope = { plugins?.setAggregateScope(it) },
                                )
                            }
                        }
                    }
                    entry<AppRoute.MusicLookup>(clazzContentKey = { it.contentKey }) { route ->
                        Surface(Modifier.fillMaxSize()) {
                            musicLookupPage(route)?.let { vm ->
                                val notFound by vm.notFound.collectAsStateWithLifecycle()
                                val message = stringResource(
                                    if (route.kind == MusicDetailKind.Album.name) io.github.marckuku.listentime.R.string.music_album_not_found
                                    else io.github.marckuku.listentime.R.string.music_artist_not_found,
                                )
                                val showMessage = io.github.marckuku.listentime.ui.components.rememberShowMessage()
                                LaunchedEffect(notFound) {
                                    if (notFound) {
                                        showMessage(message)
                                        lookupToSearch(route)
                                    }
                                }
                                MusicDetailScreen(
                                    vm, { navigator.pop() },
                                    onOpenAlbum = { openMusic(MusicDetailKind.Album, it) },
                                    onPlay = { songs, index -> musicPlayer?.playback?.playList(songs, index, vm.queuePages(), vm.playSource()) },
                                    onPlayNext = { musicPlayer?.playback?.addNext(it) },
                                    playingKey = playingSong?.key,
                                )
                            }
                        }
                    }
                    entry<AppRoute.MusicDetail>(clazzContentKey = { it.contentKey }) { route ->
                        Surface(Modifier.fillMaxSize()) {
                            musicPage(route)?.let { vm ->
                                MusicDetailScreen(
                                    vm, { navigator.pop() },
                                    onOpenAlbum = { openMusic(MusicDetailKind.Album, it) },
                                    onPlay = { songs, index -> musicPlayer?.playback?.playList(songs, index, vm.queuePages(), vm.playSource()) },
                                    onPlayNext = { musicPlayer?.playback?.addNext(it) },
                                    playingKey = playingSong?.key,
                                )
                            }
                        }
                    }
                    entry<AppRoute.LocalSheet> { route ->
                        Surface(Modifier.fillMaxSize()) {
                            val music = musicPlayer
                            if (music != null) {
                                LocalSheetScreen(
                                    music.library, route.id, { navigator.pop() },
                                    onPlay = { songs, index, source -> music.playback.playList(songs, index, source = source) },
                                    onPlayNext = { music.playback.addNext(it) },
                                    playingKey = playingSong?.key,
                                )
                            }
                        }
                    }
                    entry<AppRoute.LibrarySearch> {
                        Surface(Modifier.fillMaxSize()) {
                            val music = musicPlayer
                            if (library != null && music != null) {
                                LibrarySearchScreen(
                                    library, music.library, nowPlaying, { navigator.pop() }, ::openAlbum,
                                    onOpenSheet = { navigator.push(AppRoute.LocalSheet(it)) },
                                    onOpenStarred = { openMusic(MusicDetailKind.Sheet, it) },
                                    modules = contentPreference,
                                    onPlayEpisode = ::playHistoryEpisode,
                                    onPlaySong = ::playSong,
                                    onPlay = { music.playback.playNow(it, MusicPlaySource(MusicPlaySource.Type.Single)) },
                                    onPlayNext = { music.playback.addNext(it) },
                                )
                            }
                        }
                    }
                    entry<AppRoute.Recent> {
                        Surface(Modifier.fillMaxSize()) {
                            if (library != null) RecentScreen(library, nowPlaying, { navigator.pop() }, ::playHistoryEpisode, ::playSong, contentPreference)
                        }
                    }
                    entry<AppRoute.LibraryPage> { route ->
                        Surface(Modifier.fillMaxSize()) {
                            val section = LibrarySection.entries.firstOrNull { it.name == route.section }
                            if (library != null && section != null) {
                                val onPlaySection = if (section == LibrarySection.Bookmarks) ::playSaved else ::playHistoryEpisode
                                LibrarySectionScreen(library, section, { navigator.pop() }, ::openAlbum, ::openAnchor, onPlaySection)
                            }
                        }
                    }
                    entry<AppRoute.Plugins> {
                        Surface(Modifier.fillMaxSize()) { if (plugins != null) PluginsScreen(plugins) { navigator.pop() } }
                    }
                    entry<AppRoute.Downloads> {
                        Surface(Modifier.fillMaxSize()) {
                            if (downloads != null) DownloadsScreen(
                                downloads, ::openAlbum, nowPlaying = nowPlaying,
                                onPlay = { albumId, trackId -> playback?.playEpisode(albumId, trackId) },
                                onPlaySongs = { songs, index -> musicPlayer?.playback?.playList(songs, index, source = MusicPlaySource(MusicPlaySource.Type.Download)) },
                                onBack = { navigator.pop() },
                            )
                        }
                    }
                    entry<AppRoute.AiSettings> {
                        val app = LocalContext.current.applicationContext as XmApplication
                        val voicePool by app.books.multiRoleStore.voicePool.collectAsStateWithLifecycle()
                        Surface(Modifier.fillMaxSize()) {
                            AiSettingsPage(
                                store = app.aiSettings,
                                client = app.aiClient,
                                voicePoolSummary = voicePoolSummaryText(voicePool),
                                onOpenVoicePool = { navigator.push(AppRoute.VoicePool) },
                                onEnabledChanged = { app.bookReadAloud.refreshMultiRoleBindings(requeue = true) },
                                onBack = { navigator.pop() },
                            )
                        }
                    }
                    entry<AppRoute.VoicePool> {
                        val app = LocalContext.current.applicationContext as XmApplication
                        Surface(Modifier.fillMaxSize()) {
                            VoicePoolScreen(
                                bookManager = app.books,
                                readAloud = app.bookReadAloud,
                                onBack = { navigator.pop() },
                            )
                        }
                    }
                    entry<AppRoute.Appearance> {
                        val app = LocalContext.current.applicationContext as XmApplication
                        Surface(Modifier.fillMaxSize()) { AppearanceScreen(app.appearance) { navigator.pop() } }
                    }
                    entry<AppRoute.ListenSettings> {
                        val app = LocalContext.current.applicationContext as XmApplication
                        Surface(Modifier.fillMaxSize()) {
                            ListenSettingsPage(
                                accounts = accountState,
                                accountAvatars = accounts?.avatars.orEmpty(),
                                accountBusy = accounts?.busy == true,
                                accountErrorCode = accounts?.errorCode,
                                onAccounts = { navigator.push(AppRoute.Accounts) },
                                onLogin = ::openPhone,
                                uploader = playback?.historyUpload,
                                episodeCache = app.episodeCache,
                                speech = app.speech,
                                onOpenGlossaries = { navigator.push(AppRoute.SpeechGlossaries) },
                            ) { navigator.pop() }
                        }
                    }
                    entry<AppRoute.SpeechGlossaries> {
                        val app = LocalContext.current.applicationContext as XmApplication
                        Surface(Modifier.fillMaxSize()) {
                            SpeechGlossariesPage(app.speech) { navigator.pop() }
                        }
                    }
                    entry<AppRoute.MusicSettings> {
                        val app = LocalContext.current.applicationContext as XmApplication
                        val protocolSettings = plugins?.protocolSettings?.collectAsStateWithLifecycle()?.value
                            ?: io.github.marckuku.listentime.core.plugin.ProtocolSettings()
                        Surface(Modifier.fillMaxSize()) {
                            MusicSettingsPage(
                                pluginCount = installedPlugins.count { it.enabled },
                                quality = app.musicQuality,
                                cache = app.musicMediaCache,
                                onPlugins = { navigator.push(AppRoute.Plugins) },
                                protocols = protocolSettings,
                                onProtocolToggle = plugins?.let { vm -> { protocol, enabled -> vm.setProtocolEnabled(protocol, enabled) } },
                                onBack = { navigator.pop() },
                            )
                        }
                    }
                    entry<AppRoute.Backup> {
                        val app = LocalContext.current.applicationContext as XmApplication
                        Surface(Modifier.fillMaxSize()) {
                            BackupPage(app.backup) { navigator.pop() }
                        }
                    }
                    entry<AppRoute.About> {
                        val app = LocalContext.current.applicationContext as XmApplication
                        Surface(Modifier.fillMaxSize()) {
                            AboutPage(app.updates, { navigator.push(AppRoute.Licenses()) }) { navigator.pop() }
                        }
                    }
                    entry<AppRoute.Licenses> { route ->
                        Surface(Modifier.fillMaxSize()) {
                            val license = route.license?.let { name -> License.entries.firstOrNull { it.name == name } }
                            if (license == null) {
                                LicensesPage({ navigator.push(AppRoute.Licenses(it.name)) }) { navigator.pop() }
                            } else {
                                LicenseTextPage(license) { navigator.pop() }
                            }
                        }
                    }
                    entry<AppRoute.Accounts> {
                        Surface(Modifier.fillMaxSize()) {
                            AccountsContent(accountState, accounts?.busy == true, accounts?.errorCode,
                                { navigator.pop() }, ::openPhone, { accounts?.setPrimary(it) }, { accounts?.remove(it) },
                                { accounts?.refreshQuota(it) }, { accounts?.retryLoad() }, { openImport(it) },
                                { accounts?.claim(it) }, { accounts?.resumeRewards(it) }, { accounts?.setAutoClaim(it) },
                                avatars = accounts?.avatars.orEmpty())
                        }
                    }
                    entry<AppRoute.BookSources> {
                        Surface(Modifier.fillMaxSize()) {
                            if (bookManager != null) {
                                BookSourcesScreen(bookManager) { navigator.pop() }
                            }
                        }
                    }
                    entry<AppRoute.BookTts> {
                        val app = LocalContext.current.applicationContext as? XmApplication
                        Surface(Modifier.fillMaxSize()) {
                            if (bookManager != null && app != null) {
                                BookTtsSourcesScreen(
                                    bookManager = bookManager,
                                    readAloud = app.bookReadAloud,
                                    onOpenVoicePool = { navigator.push(AppRoute.VoicePool) },
                                    onBack = { navigator.pop() },
                                )
                            }
                        }
                    }
                    entry<AppRoute.BookSettings> {
                        Surface(Modifier.fillMaxSize()) {
                            if (bookManager != null) {
                                BookSettingsPage(
                                    bookManager = bookManager,
                                    onOpenSources = { navigator.push(AppRoute.BookSources) },
                                    onOpenTts = { navigator.push(AppRoute.BookTts) },
                                    onBack = { navigator.pop() },
                                )
                            }
                        }
                    }
                    entry<AppRoute.BookSearch>(clazzContentKey = { it.contentKey }) {
                        Surface(Modifier.fillMaxSize()) {
                            if (bookManager != null) {
                                BookSearchScreen(
                                    results = bookSearchPage(),
                                    bookManager = bookManager,
                                    onBack = { navigator.pop() },
                                    onOpenBook = ::openBookDetail,
                                )
                            }
                        }
                    }
                    entry<AppRoute.BookDetail> { route ->
                        Surface(Modifier.fillMaxSize()) {
                            val book = remember(route.bookJson) { decodeBookRoute(route.bookJson) }
                            if (bookManager != null && book != null) {
                                BookDetailScreen(
                                    initialBook = book,
                                    bookManager = bookManager,
                                    initialOrigins = bookOriginsCache[book.bookUrl].orEmpty(),
                                    onBack = { navigator.pop() },
                                    onRead = { b, chIdx -> openBookReader(b, chIdx, fromShelf = false) },
                                )
                            }
                        }
                    }
                    entry<AppRoute.PhoneLogin> {
                        SensitiveEntry(security) {
                            Surface(Modifier.fillMaxSize()) {
                                PhoneLoginScreen(accounts, { navigator.pop() }, { openImport() })
                            }
                        }
                    }
                    entry<AppRoute.ImportLogin> { route ->
                        SensitiveEntry(security) {
                            Surface(Modifier.fillMaxSize()) {
                                var primary by rememberSaveable { mutableStateOf(true) }
                                ImportAccountContent(accounts?.draft.orEmpty(), primary, accounts?.busy == true,
                                    accounts?.errorCode, { accounts?.updateDraft(it) }, { primary = it },
                                    { accounts?.importCredentials(primary, route.recoveryIdentity) }, { navigator.pop() },
                                    recovery = route.recoveryIdentity != null, showPrimaryOption = accountState.hasAccounts,
                                    onPhoneLogin = ::openPhone)
                            }
                        }
                    }
                },
            )
            // Messages show just above the mini player and the bottom bar, never over them.
            io.github.marckuku.listentime.ui.components.LocalAppSnackbar.current?.let { host ->
                SnackbarHost(host, Modifier.align(Alignment.BottomCenter).padding(bottom = dockHeight))
            }
            // The kind the queue was asked for, so a queue asked for as a song never opens for an episode.
            var miniQueue by androidx.compose.runtime.saveable.rememberSaveable {
                androidx.compose.runtime.mutableStateOf<PlaybackHolder?>(null)
            }
            Column(
                Modifier.align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .onSizeChanged { dockHeight = with(density) { it.height.toDp() } }
                    .windowInsetsPadding(bottomInset),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val hasItem = holding?.active == true
                if (hasItem) {
                    MiniPlayer(arbiter, onOpen = ::openPlayer, onQueue = { miniQueue = holding?.holder })
                }
                if (bottomBar) {
                    BottomNavigation(tabOrder, selected, onSelect, visible = isHome, hasItem = hasItem)
                }
            }
            if (importing && musicPlayer != null) {
                ImportSheetSheet(
                    plugins = installedPlugins, library = musicPlayer.library,
                    onImportSheet = musicPlayer.catalog::importSheet, onImportItem = musicPlayer.catalog::importItem,
                    onDismiss = { importing = false },
                    onCreated = { importing = false; navigator.push(AppRoute.LocalSheet(it)) },
                    onPlay = { musicPlayer.playback.playNow(it, MusicPlaySource(MusicPlaySource.Type.Single)) },
                    onPlugins = { importing = false; navigator.push(AppRoute.Plugins) },
                )
            }
            // The queue opens for what the mini player shows; asked for while nothing plays, it is dropped rather than
            // left pending and opening on its own later, and so is one asked for what has since stopped being shown.
            val nowKind = holding?.holder
            LaunchedEffect(nowKind) { if (nowKind == null || nowKind != miniQueue) miniQueue = null }
            if (miniQueue == PlaybackHolder.Narration && readAloud != null && bookManager != null) {
                NarrationQueue(readAloud, bookManager) { miniQueue = null }
            } else if (miniQueue == PlaybackHolder.Song && musicPlayer != null) {
                io.github.marckuku.listentime.ui.screens.MusicQueueSheet(
                    musicPlayer.playback, onClear = { miniQueue = null; musicPlayer.playback.clear() },
                    onDismiss = { miniQueue = null },
                )
            } else if (miniQueue == PlaybackHolder.Episode && playback != null) {
                val episodeQueue by playback.queue.collectAsStateWithLifecycle()
                PlayerQueueSheet(
                    episodeQueue, onSelect = playback::playQueued, onCheckNew = playback::checkNewEpisodes,
                    onLoadMore = playback::loadMoreQueue, onDismiss = { miniQueue = null },
                )
            }
        }
    }
    val readerRoute = activeBookReader
    val readerBook = remember(readerRoute?.bookJson) { readerRoute?.let { decodeBookRoute(it.bookJson) } }
    if (readerRoute != null && readerBook != null && bookManager != null) {
        Box(Modifier.fillMaxSize().zIndex(1f)) {
            BookReaderOverlayHost(
                book = readerBook,
                fallbackRect = bookOpenRect,
                coverRegistry = bookCoverRegistry,
                useShelfAnchor = bookOpenFromShelf,
                closing = bookReaderClosing,
                onClosed = {
                    stack.removeAll { it is AppRoute.BookReader }
                    bookReaderClosing = false
                    bookOpenRect = null
                    bookOpenFromShelf = false
                },
            ) { openSettled ->
                BackHandler(enabled = !bookReaderClosing && !isPlayer && !readerCoveredByRoute) { closeBookReader() }
                BookReaderScreen(
                    initialBook = readerBook,
                    startChapterIndex = readerRoute.chapterIndex,
                    bookManager = bookManager,
                    readAloud = readAloud,
                    onOpenPlayer = ::openPlayer,
                    playerVisible = isPlayer || readerCoveredByRoute,
                    openSettled = openSettled,
                    isClosing = bookReaderClosing,
                    onBack = ::closeBookReader,
                )
            }
        }
    }
    }
    // What the player opens on is what the mini player shows, so the two can never disagree.
    val songActive = playingSong != null
    // Remember which tab each player was left on so reopening returns to 文稿 / 歌词 / 评论 instead of resetting to 播放.
    var listenPlayerPage by rememberSaveable { mutableStateOf(PlayerPage.Playing) }
    var musicPlayerPage by rememberSaveable { mutableStateOf(MusicPage.Playing) }
    // The players cover everything, so their messages show in the player itself.
    val playerSnackbar = remember { SnackbarHostState() }
    var narrationPage by rememberSaveable { mutableStateOf(0) }
    LaunchedEffect(isPlayer, holding?.holder) {
        if (isPlayer && holding?.holder == PlaybackHolder.None) stack.remove(AppRoute.Player)
    }
    if (isPlayer && holding?.holder == PlaybackHolder.Narration && readAloud != null && bookManager != null) {
        NarrationPlayer(
            readAloud, bookManager, holding, narrationPage, { narrationPage = it },
            onDismiss = { stack.remove(AppRoute.Player) },
            onRead = { book ->
                stack.remove(AppRoute.Player)
                readAloud.restoreFollow(explicitReturn = true)
                if (activeBookReader?.let { decodeBookRoute(it.bookJson)?.bookUrl } != book.bookUrl) {
                    stack.removeAll { it is AppRoute.BookReader }
                    bookManager.warmCacheSync(book, book.durChapterIndex)
                    bookOpenFromShelf = false
                    bookOpenRect = null
                    bookReaderClosing = false
                    navigator.push(AppRoute.BookReader(encodeBookRoute(book), book.durChapterIndex))
                }
            },
        )
    } else if (isPlayer && musicPlayer != null && songActive) {
        CompositionLocalProvider(io.github.marckuku.listentime.ui.components.LocalAppSnackbar provides playerSnackbar) { MusicPlayerSheet(
            musicPlayer,
            onDismiss = { stack.remove(AppRoute.Player) },
            onOpenMusic = ::openMusic,
            onLookup = ::openLookup,
            initialPage = musicPlayerPage,
            onPageChange = { musicPlayerPage = it },
        ) }
    } else if (isPlayer && playback != null && holding?.holder != PlaybackHolder.None) {
        CompositionLocalProvider(io.github.marckuku.listentime.ui.components.LocalAppSnackbar provides playerSnackbar) { PlayerSheet(
            playback,
            onDismiss = { stack.remove(AppRoute.Player) },
            onOpenAlbum = ::openAlbum,
            onOpenAnchor = ::openAlbumAnchor,
            onAccounts = { navigator.push(AppRoute.Accounts) },
            transcript = transcript,
            speech = speech,
            transcriptCoordinator = transcriptCoordinator,
            libraryActions = libraryActions,
            comments = comments,
            downloads = downloadActions,
            initialPage = listenPlayerPage,
            onPageChange = { listenPlayerPage = it },
        ) }
    }
    // 应用更新 shows wherever the listener is: the automatic check may have found a release while 关于 was closed.
    if (updates != null) io.github.marckuku.listentime.ui.components.UpdateDialogs(updates)
    }
    }
}

@Composable
private fun TabContent(destination: Destination, holder: SaveableStateHolder, accounts: AccountViewModel?, discover: DiscoverViewModel?,
    categories: CategoriesViewModel?, rankings: RankingsViewModel?, hotWords: List<HotWord>, links: DiscoverLinks,
    onAccounts: () -> Unit, onLogin: () -> Unit,
    library: LibraryViewModel?, downloads: DownloadsViewModel?, onAlbum: (String) -> Unit, onAnchor: (String) -> Unit, onPlay: (String, String, Long) -> Unit,
    onPlayEpisode: (String, String) -> Unit, onPlaySongs: (List<MusicItem>) -> Unit = {}, plugins: PluginsViewModel? = null, onPlugins: () -> Unit = {},
    musicBrowse: MusicBrowseViewModel? = null, onOpenSheet: (MusicSheet, Boolean) -> Unit = { _, _ -> }, onMusicSearch: () -> Unit = {},
    onDownloads: () -> Unit = {},
    onAiSettings: () -> Unit = {},
    onAppearance: () -> Unit = {}, onListenSettings: () -> Unit = {}, onMusicSettings: () -> Unit = {},
    onBookSettings: () -> Unit = {},
    onBackup: () -> Unit = {},
    onAbout: () -> Unit = {},
    meDetailPane: (@Composable (MeSettingSection) -> Unit)? = null,
    contentPreference: ContentModules = ContentModules(), onContentPreference: (ContentModules) -> Unit = {},
    libraryTab: (@Composable () -> Unit)? = null,
    bookManager: BookManager? = null,
    updates: UpdateService? = null,
    onBookSources: () -> Unit = {},
    onBookSearch: () -> Unit = {},
    onOpenBookDetail: (Book) -> Unit = {},
    onOpenBookReader: (Book) -> Unit = {}) {
    val installed = plugins?.plugins?.collectAsStateWithLifecycle()?.value
    holder.SaveableStateProvider(destination.name) {
        when (destination) {
            Destination.Discover -> if (discover != null && categories != null && rankings != null) DiscoverScreen(discover, categories, rankings, hotWords, links) else EmptyTab(destination.label, destination.icon)
            Destination.Music -> MusicScreen(if (plugins == null) emptyList() else installed, onPlugins,
                source = plugins?.source?.collectAsStateWithLifecycle()?.value, onSource = { plugins?.selectSource(it) }, browse = musicBrowse, onOpenSheet = onOpenSheet, onSearch = onMusicSearch)
            Destination.Book -> if (bookManager != null) {
                BookShelfScreen(bookManager, onBookSources, onBookSearch, onOpenBookDetail, onOpenBookReader)
            } else {
                EmptyTab(destination.label, destination.icon)
            }
            Destination.Library -> if (library != null && libraryTab != null) libraryTab() else EmptyTab(destination.label, destination.icon)
            Destination.Me -> {
                val app = LocalContext.current.applicationContext as? XmApplication
                val configuration = LocalConfiguration.current
                val language = remember(configuration) { AppLanguage.current() }
                var showLanguage by rememberSaveable { mutableStateOf(false) }
                val musicSummary = installed?.let { list ->
                    val enabled = list.count { it.enabled }
                    if (enabled > 0) stringResource(R.string.settings_me_plugins_summary, enabled)
                    else stringResource(R.string.settings_me_plugins_empty)
                }
                val bookSourcesState = bookManager?.sources?.collectAsStateWithLifecycle()?.value
                val bookSummary = bookSourcesState?.let { list ->
                    if (list.isEmpty()) stringResource(R.string.book_settings_sources_empty)
                    else stringResource(R.string.book_settings_sources_hint, list.count { it.enabled && it.isTextSource() }, list.size)
                }
                val appearanceState = app?.appearance?.state?.collectAsStateWithLifecycle()?.value
                val appearanceSummary = appearanceState?.let { state ->
                    val modeLabel = stringResource(
                        when (state.themeMode) {
                            ThemeMode.System -> R.string.appearance_theme_system
                            ThemeMode.Light -> R.string.appearance_theme_light
                            ThemeMode.Dark -> R.string.appearance_theme_dark
                        },
                    )
                    val colorLabel = if (state.dynamicColor) {
                        stringResource(R.string.appearance_wallpaper)
                    } else {
                        val preset = ThemeColors.Presets.firstOrNull { it.color == state.seedColor }
                        stringResource(
                            when {
                                state.seedColor == null -> ThemeColors.Default.label
                                preset != null -> preset.label
                                else -> ThemeColors.Custom.label
                            },
                        )
                    }
                    stringResource(R.string.settings_appearance_mode_color, modeLabel, colorLabel)
                }
                val downloadsTasks = downloads?.tasks?.collectAsStateWithLifecycle()?.value
                val downloadsSummary = downloadsTasks?.takeIf { it.isNotEmpty() }?.let { tasks ->
                    val done = tasks.count { it.state == DownloadState.Completed }
                    val active = tasks.size - done
                    stringResource(R.string.downloads_storage_summary, done, active)
                }
                val aiConfig = (LocalContext.current.applicationContext as? XmApplication)
                    ?.aiSettings?.config?.collectAsStateWithLifecycle()?.value
                val aiSummary = aiConfig?.let { aiSummaryText(it) }
                val windowSpec = LocalWindowSpec.current
                val defaultMeSection = when (contentPreference.first) {
                    ContentPreference.Listen -> MeSettingSection.Listen
                    ContentPreference.Music -> MeSettingSection.Music
                    ContentPreference.Book -> MeSettingSection.Book
                }
                var activeMeSection by rememberSaveable { mutableStateOf(defaultMeSection) }
                LaunchedEffect(contentPreference) {
                    val invalid = (activeMeSection == MeSettingSection.Listen && ContentPreference.Listen !in contentPreference.enabled) ||
                        (activeMeSection == MeSettingSection.Music && ContentPreference.Music !in contentPreference.enabled) ||
                        (activeMeSection == MeSettingSection.Book && ContentPreference.Book !in contentPreference.enabled)
                    if (invalid) activeMeSection = defaultMeSection
                }
                if (windowSpec.isDualPane && meDetailPane != null) {
                    val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)
                    Row(Modifier.fillMaxSize()) {
                        Box(
                            Modifier
                                .width(windowSpec.listPaneWidth)
                                .fillMaxHeight()
                                .drawBehind {
                                    drawLine(
                                        color = dividerColor,
                                        start = Offset(size.width - 0.5.dp.toPx(), 0f),
                                        end = Offset(size.width - 0.5.dp.toPx(), size.height),
                                        strokeWidth = 1.dp.toPx(),
                                    )
                                },
                        ) {
                            MeScreen(
                                viewModel = accounts,
                                language = language,
                                preference = contentPreference,
                                onPreference = onContentPreference,
                                onLanguage = { showLanguage = true },
                                onAppearance = { activeMeSection = MeSettingSection.Appearance },
                                onDownloads = { activeMeSection = MeSettingSection.Downloads },
                                onAiSettings = { activeMeSection = MeSettingSection.Ai },
                                onListen = { activeMeSection = MeSettingSection.Listen },
                                onMusic = { activeMeSection = MeSettingSection.Music },
                                onBook = { activeMeSection = MeSettingSection.Book },
                                onBackup = { activeMeSection = MeSettingSection.Backup },
                                onAbout = { activeMeSection = MeSettingSection.About },
                                musicSummary = musicSummary,
                                bookSummary = bookSummary,
                                appearanceSummary = appearanceSummary,
                                downloadsSummary = downloadsSummary,
                                aiSummary = aiSummary,
                                versionLabel = updates?.versionLabel?.let { "v$it" },
                                selectedSection = activeMeSection,
                            )
                        }
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            meDetailPane(activeMeSection)
                        }
                    }
                } else {
                    MeScreen(
                        viewModel = accounts,
                        language = language,
                        preference = contentPreference,
                        onPreference = onContentPreference,
                        onLanguage = { showLanguage = true },
                        onAppearance = onAppearance,
                        onDownloads = onDownloads,
                        onAiSettings = onAiSettings,
                        onListen = onListenSettings,
                        onMusic = onMusicSettings,
                        onBook = onBookSettings,
                        onBackup = onBackup,
                        onAbout = onAbout,
                        musicSummary = musicSummary,
                        bookSummary = bookSummary,
                        appearanceSummary = appearanceSummary,
                        downloadsSummary = downloadsSummary,
                        aiSummary = aiSummary,
                        versionLabel = updates?.versionLabel?.let { "v$it" },
                    )
                }
                if (showLanguage) LanguageDialog(language, { showLanguage = false; setAppLanguage(it) }, { showLanguage = false })
            }
        }
    }
}

@XmDevicePreviews
@Composable
private fun XmAppPreview() = XmPreview { XmAppContent(Destination.Discover, {}) }

@XmPreviews
@Composable
private fun XmAppMePreview() = XmPreview { XmAppContent(Destination.Me, {}) }
