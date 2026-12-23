package io.github.marckuku.listentime

import android.app.Application
import android.os.Environment
import io.github.marckuku.listentime.account.RewardScheduler
import io.github.marckuku.listentime.account.XmlyUsageService
import io.github.marckuku.listentime.core.account.AccountRepository
import io.github.marckuku.listentime.core.account.BalanceLocks
import io.github.marckuku.listentime.core.account.UsageLedger
import io.github.marckuku.listentime.core.data.KeystoreAccountStore
import io.github.marckuku.listentime.core.download.DownloadManager
import io.github.marckuku.listentime.core.download.DownloadStore
import io.github.marckuku.listentime.core.download.SongSource
import io.github.marckuku.listentime.core.media.AlbumAudioStore
import io.github.marckuku.listentime.core.media.EpisodeMediaCache
import io.github.marckuku.listentime.core.media.SleepTimerStore
import io.github.marckuku.listentime.core.media.AlbumSkipStore
import io.github.marckuku.listentime.core.media.HistoryUploader
import io.github.marckuku.listentime.core.media.MusicPlayback
import io.github.marckuku.listentime.core.media.MusicQuality
import io.github.marckuku.listentime.core.media.ResolvedSong
import io.github.marckuku.listentime.core.media.SongSourceResolver
import io.github.marckuku.listentime.core.media.ListenHistoryStore
import io.github.marckuku.listentime.core.media.PlaybackArbiter
import io.github.marckuku.listentime.core.media.PlaybackBookmarkStore
import io.github.marckuku.listentime.core.media.PlaybackController
import io.github.marckuku.listentime.core.media.PlaybackOwner
import io.github.marckuku.listentime.core.media.PlaybackProgressStore
import io.github.marckuku.listentime.core.media.PlaybackSessionStore
import io.github.marckuku.listentime.core.plugin.MusicCatalog
import io.github.marckuku.listentime.core.plugin.MusicSources
import io.github.marckuku.listentime.core.plugin.PluginManager
import io.github.marckuku.listentime.core.protocol.XmlyAlbum
import io.github.marckuku.listentime.core.protocol.XmlyAnchor
import io.github.marckuku.listentime.core.protocol.XmlyBrowse
import io.github.marckuku.listentime.core.protocol.XmlyComments
import io.github.marckuku.listentime.core.protocol.XmlyDiscovery
import io.github.marckuku.listentime.core.protocol.XmlyHistory
import io.github.marckuku.listentime.core.protocol.XmlyHome
import io.github.marckuku.listentime.core.protocol.XmlyHttp
import io.github.marckuku.listentime.core.protocol.XmlyLibrary
import io.github.marckuku.listentime.core.protocol.XmlyLogin
import io.github.marckuku.listentime.core.protocol.XmlyPlayback
import io.github.marckuku.listentime.core.protocol.XmlyProfile
import io.github.marckuku.listentime.core.protocol.XmlyQuotaClient
import io.github.marckuku.listentime.core.protocol.XmlyRewards
import io.github.marckuku.listentime.core.protocol.XmlySearch
import io.github.marckuku.listentime.core.protocol.XmlySkip
import io.github.marckuku.listentime.core.protocol.XmlyTranscript
import io.github.marckuku.listentime.core.speech.TranscriptManager
import io.github.marckuku.listentime.download.DownloadActions
import io.github.marckuku.listentime.library.BookmarkNames
import io.github.marckuku.listentime.library.CommentActions
import io.github.marckuku.listentime.library.LibraryActions
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

class XmApplication : Application(), PlaybackOwner {
    /** Work that belongs to the process rather than to a screen. */
    private val processScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** The one door to the API hosts, shared by every account. */
    val http = XmlyHttp()

    /** Theme, accent and text size: [MainActivity] reads it to wrap the whole app. */
    val appearance by lazy { io.github.marckuku.listentime.settings.AppearanceSettings(this) }

    /** Whether 听书 or 音乐 comes first: the leftmost tab and the order of the cards on 听过. */
    val contentPreference by lazy { io.github.marckuku.listentime.settings.ContentPreferenceSettings(this) }

    /** Selected music browse source, search source and aggregate search scope. */
    val musicBrowsePrefs by lazy { io.github.marckuku.listentime.settings.MusicBrowsePreferences(this) }

    /** OpenAI-compatible LLM configuration and client for smart purification, ASR refinement, and multi-role narration. */
    val aiSettings by lazy { io.github.marckuku.listentime.core.ai.AiSettingsStore(filesDir) }
    val aiClient: io.github.marckuku.listentime.core.ai.LlmClient by lazy {
        io.github.marckuku.listentime.core.ai.OpenAiCompatClient(aiSettings)
    }


    /** 应用更新: the published release, its download and the system installer. */
    val updates by lazy { io.github.marckuku.listentime.update.UpdateService(this) }

    /** 备份与恢复: exports and imports settings, library, downloads and optional logins as a ZIP archive. */
    val backup by lazy { io.github.marckuku.listentime.backup.BackupManager(this) }

    private val quotaClient by lazy { XmlyQuotaClient(http) }

    val home by lazy { XmlyHome(http) }
    val browse by lazy { XmlyBrowse(http) }
    val discovery by lazy { XmlyDiscovery(http) }
    val search by lazy { XmlySearch(http) }
    val album by lazy { XmlyAlbum(http) }
    val playbackApi by lazy { XmlyPlayback(http) }
    val anchor by lazy { XmlyAnchor(http) }
    val profile by lazy { XmlyProfile(http) }

    /** Keywords searched on this device; never part of a backup. */
    val searchHistory by lazy { io.github.marckuku.listentime.browse.SearchHistoryStore(this) }
    val musicSearchHistory by lazy {
        io.github.marckuku.listentime.browse.SearchHistoryStore(this, io.github.marckuku.listentime.browse.SearchHistoryStore.MusicKey)
    }
    val transcript by lazy { XmlyTranscript(http) }
    /** On-device speech-to-text transcripts, offline recognition pack and per-album glossaries. */
    val speech by lazy { TranscriptManager(this, processScope, aiSettings, aiClient) }
    /** Legado-compatible book sources, bookshelf, chapter cache and reader preferences. */
    val books by lazy {
        io.github.marckuku.listentime.core.book.BookManager(filesDir, aiSettings, aiClient).apply {
            cacheDownloader.onForegroundNeeded = {
                io.github.marckuku.listentime.book.BookCacheService.start(this@XmApplication)
            }
        }
    }

    /** Novel read-aloud controller (System TTS + Legado-compatible HTTP TTS), coordinated with [arbiter]. */
    val bookReadAloud: io.github.marckuku.listentime.book.BookReadAloudController by lazy {
        io.github.marckuku.listentime.book.BookReadAloudController(
            context = this,
            bookManager = books,
            history = listens,
            onWillStartPlayback = { arbiter.claimNarration() },
            onPreview = { arbiter.pause() },
        )
    }
    /** Automatically transcribes the active audiobook episode in the foreground when no official manuscript exists. */
    val autoTranscript by lazy {
        io.github.marckuku.listentime.speech.AutoTranscriptCoordinator(
            speech = speech,
            playback = playback,
            arbiter = arbiter,
            episodeCache = episodeCache,
            transcriptApi = transcript,
            scope = processScope,
        )
    }
    val library by lazy { XmlyLibrary(http) }
    val libraryActions by lazy { LibraryActions(accounts, library) }
    val comments by lazy { XmlyComments(http) }
    val commentActions by lazy { CommentActions(accounts, comments) }

    /** Cloud listening history; it reads and writes progress and never spends listening time. */
    val history by lazy { XmlyHistory(http) }

    /** 听过 on this device; written by playback and read by the Library tab. */
    val listens by lazy { ListenHistoryStore(this) }

    /** Bookmarks on this device, shared by playback and the 书签 list. */
    val bookmarks by lazy { PlaybackBookmarkStore(this) }

    /** Fills in the names of bookmarks made before they were kept, one lookup per episode for each launch. */
    val bookmarkNames by lazy { BookmarkNames(bookmarks, album, playbackApi) }

    /** Claims and debits change the same balance, so they share one lock per account. */
    private val balanceLocks = BalanceLocks()

    val accounts: AccountRepository by lazy {
        AccountRepository(KeystoreAccountStore(this), quotaClient::queryQuota, XmlyRewards(http)::claim, balanceLocks)
    }

    /** Every charge for listening time goes through this ledger. */
    val usage: UsageLedger by lazy { UsageLedger(accounts, XmlyUsageService(quotaClient), balanceLocks) }

    /** Episodes kept for offline listening: the app's music folder on external storage, or the app's own files without it. */
    val downloads: DownloadManager by lazy {
        val folder = getExternalFilesDir(Environment.DIRECTORY_MUSIC)?.let { File(it, "ListenTime") } ?: File(filesDir, "ListenTime-downloads")
        DownloadManager(
            folder, DownloadStore(File(filesDir, "downloads/tasks.json")), accounts, playbackApi, usage, processScope,
            // Songs fall back in resolver-first, quality-order-second order so default resolvers aren't hijacked by low-bitrate trial links.
            songSource = { song, quality ->
                val preferred = MusicQuality.fromKey(quality) ?: MusicQuality.Standard
                val order = musicQuality.order(preferred).map { it.key }
                musicSources.mediaSourceAcrossQualities(song, order)?.second
                    ?.takeIf { it.localFile == null }
                    ?.let { SongSource(it.url, it.headers) }
            },
            songLyric = { song -> musicLyrics.lyric(song)?.rawLrc },
            songQuality = { musicQuality.download.value.key },
        )
    }

    val downloadActions by lazy { DownloadActions(accounts, album, playbackApi, usage, downloads) }

    // Resolve an interrupted debit locally before allowing a new playback to charge.
    private val usageReady by lazy {
        processScope.async {
            accounts.load()
            usage.load()
            downloads.start()
        }
    }
    /** Episodes heard lately, kept on disk so hearing one again is offline. Songs have a cache of their own. */
    override val episodeCache: EpisodeMediaCache by lazy { EpisodeMediaCache(this) }

    /** Per-album intro/outro skip settings, shared by playback and backup. */
    val albumSkips by lazy { AlbumSkipStore(this) }

    /** Per-album speed and volume settings, shared by playback and backup. */
    val albumAudio by lazy { AlbumAudioStore(this) }

    override val playback by lazy {
        PlaybackController(
            accounts, usage, playbackApi, album, PlaybackProgressStore(this), history,
            HistoryUploader(this, accounts, history), bookmarks,
            albumSkips, albumAudio, SleepTimerStore(this), XmlySkip(http), PlaybackSessionStore(this), listens, downloads,
            { usageReady.await() },
        )
    }

    /** One login session per process: it owns the SMS cooldowns and the pending challenge. */
    val login: XmlyLogin by lazy { XmlyLogin() }

    /** Music plugins. Their own client, so Ximalaya's headers and cookies never reach a plugin's requests. */
    val plugins: PluginManager by lazy { PluginManager(this, OkHttpClient()) }

    /** What 音乐 reads from the plugins: sheets, rankings, search and details. */
    val musicCatalog: MusicCatalog by lazy { MusicCatalog(plugins) }

    /** Where a song plays from: downloads, resolvers, own catalog or cross-source match. */
    val musicSources: MusicSources by lazy {
        MusicSources(this, plugins, musicCatalog) { song -> downloads.completedSongFile(song) }
    }

    /** The quality songs play and download in: 默认播放音质 and 下载音质. */
    val musicQuality: io.github.marckuku.listentime.core.media.MusicQualitySettings by lazy {
        io.github.marckuku.listentime.core.media.MusicQualitySettings(this)
    }

    /** Lyrics and comments of songs. */
    val musicLyrics: io.github.marckuku.listentime.core.plugin.MusicLyrics by lazy {
        io.github.marckuku.listentime.core.plugin.MusicLyrics(this, plugins, musicCatalog)
    }

    /** 我喜欢, the user's own sheets and starred plugin sheets. */
    val musicLibrary: io.github.marckuku.listentime.core.media.MusicLibrary by lazy {
        io.github.marckuku.listentime.core.media.MusicLibrary(this)
    }

    /** Songs heard lately, kept on disk. One instance only: Media3 locks the folder. */
    val musicMediaCache: io.github.marckuku.listentime.core.media.MusicMediaCache by lazy {
        io.github.marckuku.listentime.core.media.MusicMediaCache(this)
    }

    /** Songs share the player with 听书; starting one stops the other. */
    override val music: MusicPlayback by lazy {
        val resolver = SongSourceResolver { song, quality ->
            musicSources.mediaSource(song, quality.key)?.let {
                ResolvedSong(it.url, it.headers, it.localFile, resolverPlatform = it.resolverPlatform, resolverName = it.resolverName, isCrossSource = it.isCrossSource)
            }
        }
        val bestResolver = io.github.marckuku.listentime.core.media.SongBestSourceResolver { song, qualities ->
            musicSources.mediaSourceAcrossQualities(song, qualities.map { it.key })?.let { (qKey, src) ->
                val matched = MusicQuality.fromKey(qKey) ?: qualities.first()
                matched to ResolvedSong(src.url, src.headers, src.localFile, resolverPlatform = src.resolverPlatform, resolverName = src.resolverName, isCrossSource = src.isCrossSource)
            }
        }
        val attemptResolver = io.github.marckuku.listentime.core.media.SongAttemptResolver { song, qualities, failedUrls, failedScopes ->
            musicSources.resolveAttempt(song, qualities.map { it.key }, failedUrls, failedScopes)?.let { (qKey, src) ->
                val matched = MusicQuality.fromKey(qKey) ?: qualities.first()
                matched to ResolvedSong(src.url, src.headers, src.localFile, resolverPlatform = src.resolverPlatform, resolverName = src.resolverName, isCrossSource = src.isCrossSource)
            }
        }
        val info = io.github.marckuku.listentime.core.media.SongInfoResolver { song ->
            musicCatalog.musicInfo(song, music.state.value.resolverPlatform)
        }
        MusicPlayback(
            this,
            resolver,
            musicMediaCache,
            info,
            listens,
            musicQuality,
            bestResolver = bestResolver,
            cacheScope = musicSources::expectedResolverScope,
            resolverNameOf = musicSources::resolverDisplayName,
            attemptResolver = attemptResolver,
            onSourceConfirmed = { song, q, src ->
                musicSources.confirmPlayback(
                    song,
                    q.key,
                    io.github.marckuku.listentime.core.plugin.MediaSource(
                        url = src.url,
                        headers = src.headers,
                        quality = q.key,
                        localFile = src.localFile,
                        resolverPlatform = src.resolverPlatform,
                        resolverName = src.resolverName,
                        isCrossSource = src.isCrossSource,
                    ),
                )
            },
            onSourceInvalidated = { song, q, src ->
                musicSources.invalidateCachedUrl(song, q.key, src.resolverPlatform)
            },
            isPreviewClip = musicSources::shouldRejectPreviewClip,
        )
    }

    /** Coordinates episodes, songs and narration for the UI and the system session. */
    override val arbiter: PlaybackArbiter by lazy { PlaybackArbiter(this, playback, music, episodeCache, bookReadAloud) }

    override fun onCreate() {
        super.onCreate()
        RewardScheduler(accounts, processScope)
        usageReady.start()
        autoTranscript.start()
        processScope.launch { plugins.start() }
    }
}
