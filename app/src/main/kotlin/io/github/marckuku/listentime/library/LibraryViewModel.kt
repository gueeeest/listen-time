package io.github.marckuku.listentime.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.marckuku.listentime.XmApplication
import io.github.marckuku.listentime.core.account.AccountRepository
import io.github.marckuku.listentime.core.account.AccountsState
import io.github.marckuku.listentime.core.media.BookmarkEntry
import io.github.marckuku.listentime.core.media.ListenHistoryStore
import io.github.marckuku.listentime.core.media.ListenRecord
import io.github.marckuku.listentime.core.media.PlaybackBookmarkStore
import io.github.marckuku.listentime.core.media.SongResume
import io.github.marckuku.listentime.core.model.Credentials
import io.github.marckuku.listentime.core.model.Track
import io.github.marckuku.listentime.core.model.XmlyException
import io.github.marckuku.listentime.core.protocol.SubscribedAlbum
import io.github.marckuku.listentime.core.protocol.XmlyAnchor
import io.github.marckuku.listentime.core.protocol.XmlyHistory
import io.github.marckuku.listentime.core.protocol.XmlyLibrary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 听过. Local history and bookmarks are read from this device; the rest come from the primary account and are read
 * one page at a time, as each section is first shown and scrolled.
 */
class LibraryViewModel(
    private val listens: ListenHistoryStore,
    private val bookmarkStore: PlaybackBookmarkStore,
    private val accounts: AccountRepository,
    cloud: XmlyHistory,
    private val library: XmlyLibrary,
    private val anchors: XmlyAnchor,
    private val actions: LibraryActions,
    private val names: BookmarkNames,
    val resumeNarration: (ListenRecord) -> Unit,
) : ViewModel() {
    /**
     * Local history, newest first: one row per album for 听书 (the episode last played from it) and one per song.
     * Null until the store has been read.
     */
    val listenHistory: StateFlow<List<ListenRecord>?> = listens.records()
        .stateIn<List<ListenRecord>?>(viewModelScope, SharingStarted.WhileSubscribed(StopTimeoutMs), null)

    private val bookmarkState = MutableStateFlow<List<BookmarkEntry>?>(null)

    /** Every bookmark on this device, newest first. Null until [loadBookmarks] has read them. */
    val bookmarks: StateFlow<List<BookmarkEntry>?> = bookmarkState

    internal fun activeIdentity() = (accounts.state.value as? AccountsState.Ready)
        ?.accounts?.firstOrNull { it.primary && !it.expired }?.identity

    private val signedIn: suspend () -> Boolean = { accounts.primaryCredentials() != null }

    private val cloudListing = cloud.listing()

    val cloudHistory = ListSection(viewModelScope, signedIn) { cursor ->
        val page = cloudListing.page(credentials(), (cursor ?: FirstPage).toInt())
        ListPage(page.items, page.nextPage?.toLong())
    }

    val updates = ListSection(viewModelScope, signedIn) { cursor ->
        val page = library.updates(credentials(), cursor)
        ListPage(page.items, if (page.hasMore) page.nextBefore else null)
    }

    val subscriptions = ListSection(viewModelScope, signedIn) { cursor ->
        // A page number rides in the cursor, starting from the first page.
        val number = cursor ?: FirstPage
        val page = library.subscriptions(credentials(), number.toInt())
        ListPage(page.items, if (page.hasMore) number + 1 else null)
    }

    val favorites = ListSection(viewModelScope, signedIn) { cursor ->
        val number = cursor ?: FirstPage
        val page = library.favorites(credentials(), number.toInt())
        ListPage(page.tracks, if (page.hasMore) number + 1 else null)
    }

    val followings = ListSection(viewModelScope, signedIn) { cursor ->
        val number = cursor ?: FirstPage
        val page = anchors.followings(credentials().uid, number.toInt())
        ListPage(page.items, if (page.hasMore) number + 1 else null)
    }

    /**
     * The cloud lists belong to the primary account: signing in, switching or signing out drops what was read, so no
     * row of the previous account stays on screen.
     */
    init {
        viewModelScope.launch {
            var identity: String? = null
            accounts.state.collect { state ->
                val ready = state as? AccountsState.Ready
                val next = ready?.accounts?.firstOrNull { it.primary && !it.expired }?.identity
                if (next == identity) return@collect
                identity = next
                listOf(cloudHistory, updates, subscriptions, favorites, followings).forEach { it.restart() }
            }
        }
    }

    fun loadBookmarks() {
        viewModelScope.launch {
            val entries = bookmarkStore.all()
            bookmarkState.value = entries
            // Bookmarks that still lack names are completed, then the list is read again.
            if (names.complete(entries)) bookmarkState.value = bookmarkStore.all()
        }
    }

    private var resumeSongJob: kotlinx.coroutines.Job? = null
    private var pendingResumeSongKey: String? = null

    /** Reads back the list a song row was played from, then hands it to [play]. 听书 rows have none. */
    fun resumeSong(record: ListenRecord, play: (SongResume) -> Unit) {
        val key = "${record.albumId}:${record.trackId}"
        if (resumeSongJob?.isActive == true && pendingResumeSongKey == key) return
        resumeSongJob?.cancel()
        pendingResumeSongKey = key
        resumeSongJob = viewModelScope.launch {
            try {
                listens.resume(record)?.let(play)
            } finally {
                if (pendingResumeSongKey == key) pendingResumeSongKey = null
            }
        }
    }

    fun removeHistory(record: ListenRecord) {
        viewModelScope.launch { listens.remove(record) }
    }

    /** Puts back a row removed by mistake; the store keeps a newer row for the album if there is one. */
    fun restoreHistory(record: ListenRecord) {
        viewModelScope.launch { listens.restore(record) }
    }

    /** Unsubscribes; the row leaves the list once the server has confirmed it. */
    suspend fun unsubscribe(album: SubscribedAlbum) {
        actions.setSubscribed(album.album.id, subscribed = false)
        subscriptions.remove { it.album.id == album.album.id }
    }

    /** Removes a track from 收藏 once the server has confirmed it. */
    suspend fun unfavorite(track: Track) {
        actions.setFavorite(track.id, track.albumId, favorite = false)
        favorites.remove { it.id == track.id }
    }

    private suspend fun credentials(): Credentials =
        accounts.primaryCredentials() ?: throw XmlyException("login_required", definitive = true)

    companion object {
        private const val StopTimeoutMs = 5_000L
        private const val FirstPage = 1L

        fun factory(app: XmApplication) = viewModelFactory {
            initializer {
                LibraryViewModel(
                    app.listens, app.bookmarks, app.accounts, app.history, app.library, app.anchor, app.libraryActions,
                    app.bookmarkNames, { app.bookReadAloud.resumeHistory(it) },
                )
            }
        }
    }
}