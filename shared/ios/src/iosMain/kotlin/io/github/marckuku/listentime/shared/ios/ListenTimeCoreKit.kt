package io.github.marckuku.listentime.shared.ios

import io.github.marckuku.listentime.core.account.AccountRepository
import io.github.marckuku.listentime.core.account.AccountSnapshot
import io.github.marckuku.listentime.core.account.AccountSnapshotCodec
import io.github.marckuku.listentime.core.account.AccountStore
import io.github.marckuku.listentime.core.account.AccountSummary
import io.github.marckuku.listentime.core.account.AccountsState
import io.github.marckuku.listentime.core.account.BalanceLocks
import io.github.marckuku.listentime.core.account.QuotaReader
import io.github.marckuku.listentime.core.account.RewardClaimer
import io.github.marckuku.listentime.core.account.UsageLedger
import io.github.marckuku.listentime.core.account.UsageService
import io.github.marckuku.listentime.core.model.Album
import io.github.marckuku.listentime.core.model.AlbumDetail
import io.github.marckuku.listentime.core.model.AlbumListing
import io.github.marckuku.listentime.core.model.AlbumReplies
import io.github.marckuku.listentime.core.model.AlbumReviews
import io.github.marckuku.listentime.core.model.AlbumSkip
import io.github.marckuku.listentime.core.model.BrowseCategory
import io.github.marckuku.listentime.core.model.CategoryChannel
import io.github.marckuku.listentime.core.model.CategoryChannelInfo
import io.github.marckuku.listentime.core.model.CategoryDimension
import io.github.marckuku.listentime.core.model.CategoryGroup
import io.github.marckuku.listentime.core.model.Credentials
import io.github.marckuku.listentime.core.model.HomeChannel
import io.github.marckuku.listentime.core.model.HomeContent
import io.github.marckuku.listentime.core.model.HomeTab
import io.github.marckuku.listentime.core.model.HotRanking
import io.github.marckuku.listentime.core.model.HotWord
import io.github.marckuku.listentime.core.model.Page
import io.github.marckuku.listentime.core.model.Quota
import io.github.marckuku.listentime.core.model.RankBlock
import io.github.marckuku.listentime.core.model.RankCategory
import io.github.marckuku.listentime.core.model.ReadPolicy
import io.github.marckuku.listentime.core.model.SearchKind
import io.github.marckuku.listentime.core.model.SearchPage
import io.github.marckuku.listentime.core.model.Track
import io.github.marckuku.listentime.core.model.XmlyException
import io.github.marckuku.listentime.core.protocol.CloudListen
import io.github.marckuku.listentime.core.protocol.CloudListingPage
import io.github.marckuku.listentime.core.protocol.FavoriteTracksPage
import io.github.marckuku.listentime.core.protocol.GeetestProof
import io.github.marckuku.listentime.core.protocol.PlaybackAuthorization
import io.github.marckuku.listentime.core.protocol.SmsChallenge
import io.github.marckuku.listentime.core.protocol.SubscribedAlbum
import io.github.marckuku.listentime.core.protocol.SubscriptionsPage
import io.github.marckuku.listentime.core.protocol.TrackComment
import io.github.marckuku.listentime.core.protocol.TrackCommentPage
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
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import platform.Foundation.NSData
import platform.Foundation.dataWithBytes
import platform.posix.memcpy

/**
 * Implemented in Swift using Keychain (Security.framework) so account snapshots stay device-local and encrypted.
 * Returning null from [readData] indicates no saved snapshot (first run).
 * Throwing or returning false from [writeData] aborts the commit.
 */
interface RawAccountStorage {
    fun readSnapshot(): NSData?
    fun writeSnapshot(bytes: NSData): Boolean
}

/** Handle returned when observing Kotlin StateFlows from Swift. */
class FlowSubscription internal constructor(private val job: Job) {
    fun cancel() {
        job.cancel()
    }
}

/** Non-generic track page for frictionless Swift interop (avoids Objective-C generic erasure). */
data class TrackPage(
    val items: List<Track>,
    val page: Int,
    val pageSize: Int,
    val total: Int,
    val hasMore: Boolean,
)

/** Non-generic album page for Swift interop. */
data class AlbumPage(
    val items: List<Album>,
    val page: Int,
    val pageSize: Int,
    val total: Int,
    val hasMore: Boolean,
)

/** Non-generic category channel page for Swift interop. */
data class CategoryChannelPage(
    val items: List<CategoryChannel>,
    val page: Int,
    val pageSize: Int,
    val total: Int,
    val hasMore: Boolean,
)

/** Result of loading a Discover home channel, including auto-resolved first sub-tab when applicable. */
data class HomeFeedResult(
    val content: HomeContent,
    val tabs: List<HomeTab>,
    val selectedTabId: Int,
)

/** Swift-friendly representation of a single category filter selection (dimensionId -> valueId). */
data class FilterSelection(
    val dimensionId: Int,
    val valueId: Int,
)

/** Flattened accounts state snapshot for SwiftUI observation without sealed-interface ObjC casting. */
data class IosAccountsSnapshot(
    val isLoading: Boolean,
    val isUnavailable: Boolean,
    val accounts: List<AccountSummary>,
    val autoClaim: Boolean,
)

/**
 * Swift-friendly entry point bundling the shared KMP account, ledger and protocol clients.
 * Suspend methods map directly to Swift `async throws`.
 */
class ListenTimeCoreContainer(storage: RawAccountStorage) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val http: XmlyHttp = XmlyHttp()
    val quotaClient: XmlyQuotaClient = XmlyQuotaClient(http)
    val rewardsApi: XmlyRewards = XmlyRewards(http)
    val balanceLocks: BalanceLocks = BalanceLocks()

    val accountStore: AccountStore = KeychainBackedAccountStore(storage)
    val accounts: AccountRepository = AccountRepository(
        store = accountStore,
        quotaReader = QuotaReader { credentials -> quotaClient.queryQuota(credentials) },
        rewards = RewardClaimer { credentials -> rewardsApi.claim(credentials) },
        locks = balanceLocks,
    )

    val ledger: UsageLedger = UsageLedger(
        store = accounts,
        service = object : UsageService {
            override suspend fun quota(credentials: Credentials): Quota = withContext(ReadPolicy(0)) {
                quotaClient.queryQuota(credentials)
            }

            override suspend fun debit(credentials: Credentials, seconds: Int, newDevice: Boolean): Quota =
                quotaClient.debit(credentials, seconds, newDevice)
        },
        locks = balanceLocks,
    )

    val login: XmlyLogin = XmlyLogin()
    val home: XmlyHome = XmlyHome(http)
    val browse: XmlyBrowse = XmlyBrowse(http)
    val discovery: XmlyDiscovery = XmlyDiscovery(http)
    val search: XmlySearch = XmlySearch(http)
    val album: XmlyAlbum = XmlyAlbum(http)
    val anchor: XmlyAnchor = XmlyAnchor(http)
    val playback: XmlyPlayback = XmlyPlayback(http)
    val profile: XmlyProfile = XmlyProfile(http)
    val history: XmlyHistory = XmlyHistory(http)
    val library: XmlyLibrary = XmlyLibrary(http)
    val skip: XmlySkip = XmlySkip(http)
    val transcript: XmlyTranscript = XmlyTranscript(http)
    val comments: XmlyComments = XmlyComments(http)
    private val historyListing: XmlyHistory.Listing = history.listing()

    /** Loads durable account state and recovers any pending ledger entries without hitting the network. */
    suspend fun bootstrap() {
        accounts.load()
        ledger.load()
    }

    fun currentAccountsSnapshot(): IosAccountsSnapshot = toIosSnapshot(accounts.state.value)

    fun observeAccounts(onChange: (IosAccountsSnapshot) -> Unit): FlowSubscription {
        val job = scope.launch {
            accounts.state.collect { state ->
                onChange(toIosSnapshot(state))
            }
        }
        return FlowSubscription(job)
    }

    private fun toIosSnapshot(state: AccountsState): IosAccountsSnapshot = when (state) {
        AccountsState.Loading -> IosAccountsSnapshot(isLoading = true, isUnavailable = false, accounts = emptyList(), autoClaim = false)
        AccountsState.Unavailable -> IosAccountsSnapshot(isLoading = false, isUnavailable = true, accounts = emptyList(), autoClaim = false)
        is AccountsState.Ready -> IosAccountsSnapshot(isLoading = false, isUnavailable = false, accounts = state.accounts, autoClaim = state.autoClaim)
    }

    // region Swift convenience wrappers (avoiding default-argument friction in Objective-C/Swift interop)

    private suspend fun <T> withAccountFallback(block: suspend (Credentials?) -> T): T {
        val credentials = accounts.primaryCredentials()
        return try {
            block(credentials)
        } catch (failure: XmlyException) {
            if (credentials != null && failure.code == "login_expired") block(null) else throw failure
        }
    }

    suspend fun loadChannels(): List<HomeChannel> =
        withAccountFallback { home.channels(it) }

    suspend fun loadHome(pageId: Int, tabId: Int): HomeContent =
        withAccountFallback { home.home(it, pageId, tabId.takeIf { id -> id > 0 }) }

    /**
     * Loads a channel's feed, automatically opening its first sub-tab when [tabId] <= 0 and the channel
     * returns sub-tabs (e.g. Novels), matching the Android DiscoverViewModel behavior.
     */
    suspend fun loadHomeWithAutoTab(pageId: Int, tabId: Int): HomeFeedResult {
        val requested = tabId.takeIf { it > 0 }
        var resolvedTab = requested
        var content = withAccountFallback { home.home(it, pageId, resolvedTab) }
        val initialTabs = content.tabs
        if (initialTabs.isNotEmpty() && resolvedTab == null) {
            resolvedTab = initialTabs.first().tabId
            content = withAccountFallback { home.home(it, pageId, resolvedTab) }
        }
        val effectiveTabs = content.tabs.ifEmpty { initialTabs }
        return HomeFeedResult(
            content = content,
            tabs = effectiveTabs,
            selectedTabId = resolvedTab ?: 0,
        )
    }

    suspend fun loadHotRanking(categoryId: Int): HotRanking =
        browse.hotRanking(categoryId.coerceAtLeast(0))

    suspend fun loadBrowseCategories(): List<BrowseCategory> =
        browse.categories()

    suspend fun loadAllAlbums(categoryId: Int, sort: Int, page: Int): AlbumListing =
        browse.albums(categoryId.coerceAtLeast(0), sort, page)

    suspend fun loadCategoryGroups(): List<CategoryGroup> =
        discovery.categoryGroups()

    suspend fun loadCategoryChannels(groupId: Int, page: Int): CategoryChannelPage {
        val result: Page<CategoryChannel> = discovery.categoryChannels(groupId, page)
        return CategoryChannelPage(
            items = result.items,
            page = result.page,
            pageSize = result.pageSize,
            total = result.total,
            hasMore = result.hasMore,
        )
    }

    suspend fun loadCategoryInfo(channelRelationMetadataId: Int): CategoryChannelInfo =
        discovery.categoryInfo(channelRelationMetadataId)

    suspend fun loadCategoryAlbums(
        groupId: Int,
        metadataValueId: Int,
        page: Int,
        sort: Int,
        filters: List<FilterSelection>,
    ): AlbumPage {
        val metadata = linkedMapOf<Int, Int>()
        for (selection in filters) {
            metadata[selection.dimensionId] = selection.valueId
        }
        val result: Page<Album> = discovery.categoryAlbums(
            groupId = groupId,
            metadataValueId = metadataValueId.takeIf { it > 0 },
            page = page,
            sort = sort,
            metadata = metadata,
        )
        return AlbumPage(
            items = result.items,
            page = result.page,
            pageSize = result.pageSize,
            total = result.total,
            hasMore = result.hasMore,
        )
    }

    fun reachableCategoryDimensions(info: CategoryChannelInfo, filters: List<FilterSelection>): List<CategoryDimension> =
        info.reachableDimensions(filters.associate { it.dimensionId to it.valueId })

    fun selectCategoryFilterValue(
        info: CategoryChannelInfo,
        filters: List<FilterSelection>,
        dimensionId: Int,
        valueId: Int,
    ): List<FilterSelection> = runCatching {
        val current = filters.associate { it.dimensionId to it.valueId }
        val updated = info.selectValue(current, dimensionId, valueId.takeIf { it > 0 })
        updated.entries.map { FilterSelection(it.key, it.value) }
    }.getOrElse { filters }

    suspend fun loadRankTabs(): List<RankCategory> =
        discovery.rankTabs()

    suspend fun loadRankElements(rankingId: Int): List<RankBlock> =
        discovery.rankElements(rankingId)

    suspend fun loadHotWords(): List<HotWord> =
        discovery.hotWords()

    suspend fun searchCatalog(keyword: String, kind: SearchKind, page: Int, pageSize: Int): SearchPage =
        search.search(keyword, kind, page, pageSize)

    suspend fun loadAlbumDetail(albumId: String): AlbumDetail =
        album.detail(albumId)

    suspend fun loadAlbumTracks(
        albumId: String,
        page: Int,
        ascending: Boolean,
        recordDescending: Boolean,
    ): TrackPage {
        val result: Page<Track> = album.episodePage(albumId, page, ascending, recordDescending, accounts.primaryCredentials())
        return TrackPage(
            items = result.items,
            page = result.page,
            pageSize = result.pageSize,
            total = result.total,
            hasMore = result.hasMore,
        )
    }

    suspend fun loadSkipRecommendation(albumId: String): AlbumSkip? {
        val credentials = accounts.primaryCredentials() ?: return null
        return skip.recommendation(credentials, albumId)
    }

    suspend fun loadTranscript(trackId: String): String? =
        transcript.manuscript(trackId)

    suspend fun loadCloudHistory(page: Int): CloudListingPage {
        val credentials = accounts.primaryCredentials() ?: throw XmlyException("login_required", definitive = true)
        return historyListing.page(credentials, page)
    }

    suspend fun loadSubscriptions(page: Int): SubscriptionsPage {
        val credentials = accounts.primaryCredentials() ?: throw XmlyException("login_required", definitive = true)
        return library.subscriptions(credentials, page)
    }

    suspend fun setAlbumSubscribed(albumId: String, subscribed: Boolean) {
        val credentials = accounts.primaryCredentials() ?: throw XmlyException("login_required", definitive = true)
        library.setSubscribed(credentials, albumId, subscribed)
    }

    suspend fun loadFavoriteTracks(page: Int): FavoriteTracksPage {
        val credentials = accounts.primaryCredentials() ?: throw XmlyException("login_required", definitive = true)
        return library.favorites(credentials, page)
    }

    suspend fun setTrackFavorite(trackId: String, albumId: String, favorite: Boolean) {
        val credentials = accounts.primaryCredentials() ?: throw XmlyException("login_required", definitive = true)
        library.setFavorite(credentials, trackId, albumId, favorite)
    }

    suspend fun loadAlbumReviews(albumId: String, page: Int, newest: Boolean): AlbumReviews =
        album.reviews(albumId, page, newest)

    suspend fun loadAlbumReviewReplies(albumId: String, commentId: String, page: Int): AlbumReplies =
        album.replies(albumId, commentId, page)

    suspend fun loadTrackComments(trackId: String, page: Int): TrackCommentPage =
        withAccountFallback { comments.load(trackId, page, it) }

    suspend fun postTrackComment(trackId: String, content: String) {
        val credentials = accounts.primaryCredentials() ?: throw XmlyException("login_required", definitive = true)
        comments.create(credentials, trackId, content)
    }

    suspend fun setTrackCommentLiked(trackId: String, comment: TrackComment, liked: Boolean) {
        val credentials = accounts.primaryCredentials() ?: throw XmlyException("login_required", definitive = true)
        comments.setLiked(credentials, trackId, comment, liked)
    }

    suspend fun deleteTrackComment(trackId: String, comment: TrackComment) {
        val credentials = accounts.primaryCredentials() ?: throw XmlyException("login_required", definitive = true)
        comments.delete(credentials, trackId, comment)
    }

    suspend fun resolvePlayback(trackId: String): PlaybackAuthorization {
        val credentials = accounts.primaryCredentials()
        return playback.resolve(trackId, credentials) { identity ->
            ledger.queryQuota(identity)
        }
    }

    suspend fun sendSmsCode(mobile: String, lot: String, passToken: String, genTime: String, captchaOutput: String): SmsChallenge {
        val proof = GeetestProof.fromBridge(
            buildJsonObject {
                put("captcha_id", XmlyLogin.CaptchaId)
                put("lot_number", lot)
                put("pass_token", passToken)
                put("gen_time", genTime)
                put("captcha_output", captchaOutput)
            },
        )
        return login.sendSms(mobile, proof)
    }

    suspend fun verifySmsAndImport(challengeId: String, code: String, makePrimary: Boolean): Credentials {
        val credentials = login.verifySms(challengeId, code)
        accounts.importCredentials(credentials, makePrimary = makePrimary)
        return credentials
    }

    suspend fun importCookieString(cookieOrJson: String, makePrimary: Boolean) {
        accounts.importCredentials(cookieOrJson, makePrimary = makePrimary)
    }

    suspend fun refreshAccountQuota(identity: String) {
        accounts.refreshQuota(identity)
    }

    suspend fun claimRewardOnce(identity: String) {
        accounts.claimOnce(identity)
    }

    suspend fun setPrimaryAccount(identity: String) {
        accounts.setPrimary(identity)
    }

    suspend fun removeAccount(identity: String) {
        accounts.remove(identity)
    }

    suspend fun setAutoClaim(enabled: Boolean) {
        accounts.setAutoClaim(enabled)
    }

    suspend fun startPlaybackMeter(auth: PlaybackAuthorization, speed: Double) {
        ledger.startWatch(
            identity = auth.accountIdentity,
            trackId = auth.track.id,
            requiresReward = auth.requiresListeningTime,
            prepaid = auth.localPath != null,
            speed = speed,
        )
    }

    fun recordPlaybackMeterState(playing: Boolean, buffering: Boolean, speed: Double) {
        ledger.recordPlaybackState(playing = playing, buffering = buffering, speed = speed)
    }

    suspend fun observePlaybackMeter(playing: Boolean, buffering: Boolean, speed: Double) {
        ledger.observe(playing = playing, buffering = buffering, speed = speed)
    }

    suspend fun stopPlaybackMeter() {
        ledger.stopWatch()
    }

    fun captchaId(): String = XmlyLogin.CaptchaId

    // endregion
}

private class KeychainBackedAccountStore(private val storage: RawAccountStorage) : AccountStore {
    override suspend fun read(): AccountSnapshot {
        val data = storage.readSnapshot() ?: return AccountSnapshot()
        val bytes = data.toKotlinByteArray()
        if (bytes.isEmpty()) return AccountSnapshot()
        return AccountSnapshotCodec.decode(bytes)
    }

    override suspend fun write(snapshot: AccountSnapshot) {
        val bytes = AccountSnapshotCodec.encode(snapshot)
        try {
            val ok = storage.writeSnapshot(bytes.toFoundationNSData())
            if (!ok) throw XmlyException("account_write_failed")
        } finally {
            bytes.fill(0)
        }
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun ByteArray.toFoundationNSData(): NSData {
    if (isEmpty()) return NSData()
    return usePinned { pinned ->
        NSData.dataWithBytes(pinned.addressOf(0), size.convert())
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun NSData.toKotlinByteArray(): ByteArray {
    val count = length.toInt()
    if (count == 0) return ByteArray(0)
    val bytes = ByteArray(count)
    bytes.usePinned { pinned ->
        memcpy(pinned.addressOf(0), this.bytes, count.convert())
    }
    return bytes
}
