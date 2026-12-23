package io.github.marckuku.listentime.settings

import android.content.Context
import io.github.marckuku.listentime.music.AggregateSearchSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class MusicBrowsePrefsSnapshot(
    val source: String?,
    val searchSource: String,
    val aggregateScope: Set<String>?,
)

/**
 * Shared music browse/search source preferences (`source`, `search_source`, `aggregate_scope`),
 * owned by [io.github.marckuku.listentime.XmApplication] so backup restoration updates live screens immediately.
 */
class MusicBrowsePreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("music", Context.MODE_PRIVATE)

    private val mutableSource = MutableStateFlow(preferences.getString(SourceKey, null))
    val source: StateFlow<String?> = mutableSource.asStateFlow()

    private val mutableSearchSource = MutableStateFlow(
        preferences.getString(SearchSourceKey, AggregateSearchSource) ?: AggregateSearchSource,
    )
    val searchSource: StateFlow<String> = mutableSearchSource.asStateFlow()

    private val mutableAggregateScope = MutableStateFlow<Set<String>?>(
        if (preferences.contains(AggregateScopeKey)) {
            preferences.getStringSet(AggregateScopeKey, emptySet())?.toSet()
        } else {
            null
        },
    )
    val aggregateScope: StateFlow<Set<String>?> = mutableAggregateScope.asStateFlow()

    fun selectSource(platform: String) {
        mutableSource.value = platform
        preferences.edit().putString(SourceKey, platform).apply()
    }

    fun selectSearchSource(sourceKey: String) {
        mutableSearchSource.value = sourceKey
        preferences.edit().putString(SearchSourceKey, sourceKey).apply()
    }

    fun setAggregateScope(platforms: Set<String>) {
        val copy = platforms.toSet()
        mutableAggregateScope.value = copy
        preferences.edit().putStringSet(AggregateScopeKey, HashSet(copy)).apply()
    }

    fun exportSnapshot(): MusicBrowsePrefsSnapshot = MusicBrowsePrefsSnapshot(
        source = mutableSource.value,
        searchSource = mutableSearchSource.value,
        aggregateScope = mutableAggregateScope.value,
    )

    fun restoreSnapshot(snapshot: MusicBrowsePrefsSnapshot) {
        val editor = preferences.edit()
        if (snapshot.source != null) {
            editor.putString(SourceKey, snapshot.source)
        } else {
            editor.remove(SourceKey)
        }
        editor.putString(SearchSourceKey, snapshot.searchSource)
        if (snapshot.aggregateScope != null) {
            editor.putStringSet(AggregateScopeKey, HashSet(snapshot.aggregateScope))
        } else {
            editor.remove(AggregateScopeKey)
        }
        editor.apply()
        mutableSource.value = snapshot.source
        mutableSearchSource.value = snapshot.searchSource
        mutableAggregateScope.value = snapshot.aggregateScope?.toSet()
    }

    private companion object {
        const val SourceKey = "source"
        const val SearchSourceKey = "search_source"
        const val AggregateScopeKey = "aggregate_scope"
    }
}
