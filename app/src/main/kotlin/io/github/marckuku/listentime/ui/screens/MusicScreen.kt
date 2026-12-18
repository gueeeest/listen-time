package io.github.marckuku.listentime.ui.screens

import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.marckuku.listentime.R
import io.github.marckuku.listentime.core.designsystem.XmPreview
import io.github.marckuku.listentime.core.designsystem.XmPreviews
import io.github.marckuku.listentime.core.model.MusicSheet
import io.github.marckuku.listentime.core.plugin.InstalledPlugin
import io.github.marckuku.listentime.core.plugin.PluginProtocol
import io.github.marckuku.listentime.music.AggregateSearchSource
import io.github.marckuku.listentime.music.MusicBrowseViewModel
import io.github.marckuku.listentime.ui.components.EmptyState
import io.github.marckuku.listentime.ui.components.ListSkeleton
import io.github.marckuku.listentime.ui.components.ModeSwitch
import io.github.marckuku.listentime.ui.components.SettlingPager
import io.github.marckuku.listentime.ui.components.TopGlassIconButton
import io.github.marckuku.listentime.ui.components.XmMenu
import io.github.marckuku.listentime.ui.components.XmMenuChoice
import io.github.marckuku.listentime.ui.components.pressable
import io.github.marckuku.listentime.ui.components.rememberAnimationsEnabled
import io.github.marckuku.listentime.ui.components.rememberPlayerGlassStyle
import io.github.marckuku.listentime.ui.icons.XmIcons
import kotlinx.coroutines.launch

/** 推荐 lists sheets by tag, 榜单 the top lists; a plugin is offered for a mode only when it has that method. */
enum class MusicMode(@StringRes val label: Int, val method: String) {
    Recommend(R.string.music_mode_recommend, "getRecommendSheetsByTag"),
    Ranking(R.string.music_mode_ranking, "getTopLists"),
}

@Composable
internal fun PluginProtocol.badgeLabel(): String = when (this) {
    PluginProtocol.MusicFree -> stringResource(R.string.plugin_protocol_musicfree)
    PluginProtocol.Lx -> stringResource(R.string.plugin_protocol_lx)
    PluginProtocol.Ceru -> stringResource(R.string.plugin_protocol_ceru)
}

/**
 * The 音乐 tab: mode headings (swipeable & clickable) merged with a Liquid Glass single-dropdown source capsule and
 * search circle on the same top row. Pure resolver plugins are excluded from browse sources; when only resolvers are
 * installed, a dedicated empty state guides the user to import a catalog plugin.
 */
@Composable
fun MusicScreen(
    plugins: List<InstalledPlugin>?,
    onPlugins: () -> Unit,
    onSearch: (() -> Unit)? = null,
    source: String? = null,
    onSource: (String) -> Unit = {},
    browse: MusicBrowseViewModel? = null,
    onOpenSheet: (MusicSheet, Boolean) -> Unit = { _, _ -> },
) {
    val usable = plugins.orEmpty().filter { it.enabled }
    val catalog = usable.filter { it.isCatalog }
    val hasSearchable = usable.any { "search" in it.info.methods }
    val hasResolversOnly = catalog.isEmpty() && usable.any { it.isResolver }
    val pager = rememberPagerState { MusicMode.entries.size }
    val scope = rememberCoroutineScope()
    val animated = rememberAnimationsEnabled()
    val activeMode = MusicMode.entries[pager.currentPage.coerceIn(0, MusicMode.entries.lastIndex)]
    val supporting = catalog.filter { activeMode.method in it.info.methods }
    val current = supporting.firstOrNull { it.platform == source } ?: supporting.firstOrNull()

    Column(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp, end = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            ModeSwitch(
                MusicMode.entries,
                activeMode,
                { stringResource(it.label) },
                { target ->
                    scope.launch {
                        if (animated) pager.animateScrollToPage(target.ordinal) else pager.scrollToPage(target.ordinal)
                    }
                },
                Modifier.weight(1f),
                textStyle = MaterialTheme.typography.titleLarge.copy(fontSize = 22.sp, lineHeight = 28.sp),
            )
            if (current != null) {
                SourcePicker(supporting, current.platform, maxWidth = 128.dp, onSelect = onSource)
            }
            if (onSearch != null && hasSearchable) {
                TopGlassIconButton(XmIcons.Outlined.Search, stringResource(R.string.search_submit), onSearch)
            }
        }
        when {
            plugins == null -> ListSkeleton(Modifier.weight(1f))
            hasResolversOnly -> MusicMessage(R.string.music_empty_resolvers_only, R.string.plugins_title, onPlugins, filled = true)
            usable.isEmpty() -> MusicMessage(R.string.music_empty, R.string.music_import_plugin, onPlugins, filled = true)
            browse == null -> Box(Modifier.weight(1f).fillMaxWidth())
            else -> SettlingPager(pager, Modifier.weight(1f), key = { MusicMode.entries[it].name }) { pageIndex ->
                val pageMode = MusicMode.entries[pageIndex]
                val pageSupporting = catalog.filter { pageMode.method in it.info.methods }
                val pageCurrent = pageSupporting.firstOrNull { it.platform == source } ?: pageSupporting.firstOrNull()
                Column(Modifier.fillMaxSize()) {
                    if (pageCurrent == null) {
                        MusicMessage(R.string.music_unsupported, R.string.plugins_title, onPlugins, filled = false)
                    } else {
                        when (pageMode) {
                            MusicMode.Recommend -> RecommendPane(pageCurrent.platform, browse) { onOpenSheet(it, false) }
                            MusicMode.Ranking -> RankingPane(pageCurrent.platform, browse) { onOpenSheet(it, true) }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Static Liquid Glass single-dropdown source capsule: uniform single-row menu items with symmetric trailing badges
 * shown ONLY when two enabled sources share the same display name. Optionally includes an aggregate option at top.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SourcePicker(
    plugins: List<InstalledPlugin>,
    selected: String,
    modifier: Modifier = Modifier,
    maxWidth: Dp = 128.dp,
    aggregateLabel: String? = null,
    aggregateMenuLabel: String? = null,
    aggregateBadge: String? = null,
    onSelect: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val hasAggregate = aggregateLabel != null && plugins.size > 1
    val duplicateNames = remember(plugins) {
        plugins.groupingBy { it.displayName }.eachCount().filterValues { it > 1 }.keys
    }
    val selectedPlugin = plugins.firstOrNull { it.platform == selected }
    val capsuleText = when {
        hasAggregate && selected == AggregateSearchSource -> aggregateLabel.orEmpty()
        selectedPlugin != null -> {
            if (selectedPlugin.displayName in duplicateNames) {
                "${selectedPlugin.displayName} · ${selectedPlugin.protocol.badgeLabel()}"
            } else selectedPlugin.displayName
        }
        else -> selected
    }
    val description = stringResource(R.string.music_source_value, capsuleText)
    val single = plugins.size <= 1 && !hasAggregate
    val arrow by animateFloatAsState(if (open) 180f else 0f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "arrow")
    val glass = rememberPlayerGlassStyle()
    val scheme = MaterialTheme.colorScheme
    Box(modifier) {
        val interactiveModifier = if (single) {
            Modifier
        } else {
            Modifier.pressable(onClick = { open = true }, role = Role.Button, onClickLabel = description)
        }
        Row(
            modifier = Modifier
                .heightIn(min = 34.dp)
                .shadow(
                    elevation = if (glass.isDark) 5.dp else 3.dp,
                    shape = CircleShape,
                    ambientColor = glass.shadowAmbient,
                    spotColor = glass.shadowSpot,
                )
                .clip(CircleShape)
                .background(glass.fill)
                .border(0.6.dp, glass.border, CircleShape)
                .then(interactiveModifier)
                .semantics { this.contentDescription = if (single) capsuleText else description }
                .padding(start = 12.dp, end = if (single) 12.dp else 7.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = capsuleText,
                modifier = Modifier.widthIn(max = maxWidth),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.5.sp),
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurface,
            )
            if (!single) {
                Spacer(Modifier.width(2.dp))
                Icon(
                    imageVector = XmIcons.Filled.ArrowDropDown,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp).graphicsLayer { rotationZ = arrow },
                    tint = scheme.onSurfaceVariant,
                )
            }
        }
        XmMenu(open, onDismissRequest = { open = false }) {
            val totalCount = plugins.size + if (hasAggregate) 1 else 0
            if (hasAggregate) {
                val chosen = selected == AggregateSearchSource
                XmMenuChoice(
                    text = aggregateMenuLabel ?: aggregateLabel.orEmpty(),
                    selected = chosen,
                    onClick = { open = false; if (!chosen) onSelect(AggregateSearchSource) },
                    index = 0,
                    count = totalCount,
                    badge = aggregateBadge,
                )
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    color = scheme.outlineVariant.copy(alpha = 0.55f),
                )
            }
            plugins.forEachIndexed { index, plugin ->
                val chosen = plugin.platform == selected
                val badge = if (plugin.displayName in duplicateNames) plugin.protocol.badgeLabel() else null
                XmMenuChoice(
                    text = plugin.displayName,
                    selected = chosen,
                    onClick = { open = false; if (!chosen) onSelect(plugin.platform) },
                    index = index + if (hasAggregate) 1 else 0,
                    count = totalCount,
                    badge = badge,
                )
            }
        }
    }
}

/** One line and one action, centred in the space under the header. */
@Composable
private fun ColumnScope.MusicMessage(@StringRes text: Int, @StringRes action: Int, onAction: () -> Unit, filled: Boolean) {
    EmptyState(
        text = stringResource(text),
        modifier = Modifier.weight(1f),
        icon = XmIcons.Filled.MusicNote,
        actionLabel = if (filled) stringResource(action) else null,
        onAction = if (filled) onAction else null,
    )
}

@XmPreviews
@Composable
private fun MusicEmptyPreview() = XmPreview { MusicScreen(emptyList(), {}) }
