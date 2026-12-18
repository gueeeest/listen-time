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
import io.github.marckuku.listentime.core.model.AlbumDetail
import io.github.marckuku.listentime.core.model.AlbumSkip
import io.github.marckuku.listentime.core.model.CategoryGroup
import io.github.marckuku.listentime.core.model.Credentials
import io.github.marckuku.listentime.core.model.HomeChannel
import io.github.marckuku.listentime.core.model.HomeContent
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
import io.github.marckuku.listentime.core.protocol.GeetestProof
import io.github.marckuku.listentime.core.protocol.PlaybackAuthorization
import io.github.marckuku.listentime.core.protocol.SmsChallenge
import io.github.marckuku.listentime.core.protocol.XmlyAlbum
import io.github.marckuku.listentime.core.protocol.XmlyAnchor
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

    suspend fun loadChannels(): List<HomeChannel> =
        home.channels(accounts.primaryCredentials())

    suspend fun loadHome(pageId: Int, tabId: Int): HomeContent =
        home.home(accounts.primaryCredentials(), pageId, tabId.takeIf { it > 0 })

    suspend fun loadCategoryGroups(): List<CategoryGroup> =
        discovery.categoryGroups()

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
