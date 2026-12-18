@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.marckuku.listentime.ui.screens

import io.github.marckuku.listentime.ui.components.softPanelEdges
import androidx.compose.foundation.lazy.rememberLazyListState
import io.github.marckuku.listentime.ui.components.softVerticalScroll
import io.github.marckuku.listentime.ui.components.softScrollEdges
import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import io.github.marckuku.listentime.ui.components.BatchConfirmation
import io.github.marckuku.listentime.ui.components.batchNames
import io.github.marckuku.listentime.ui.components.BatchButton
import io.github.marckuku.listentime.ui.components.rememberBatchSelection
import io.github.marckuku.listentime.ui.components.SelectionToolbar
import io.github.marckuku.listentime.ui.components.SelectionToolbarSpace
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.marckuku.listentime.R
import io.github.marckuku.listentime.core.designsystem.XmAlertDialog
import io.github.marckuku.listentime.core.designsystem.XmLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import io.github.marckuku.listentime.core.plugin.InstallResult
import io.github.marckuku.listentime.core.plugin.InstalledPlugin
import io.github.marckuku.listentime.core.plugin.PluginErrorReason
import io.github.marckuku.listentime.core.plugin.PluginProtocol
import io.github.marckuku.listentime.core.plugin.PluginRole
import io.github.marckuku.listentime.core.plugin.PluginSubscription
import io.github.marckuku.listentime.core.plugin.ResolverConfig
import io.github.marckuku.listentime.core.plugin.inferPluginPlatformKey
import io.github.marckuku.listentime.core.plugin.inferPluginPlatformKeys
import io.github.marckuku.listentime.core.plugin.linkName
import io.github.marckuku.listentime.core.plugin.normalizePlatformKey
import io.github.marckuku.listentime.music.InstallJob
import io.github.marckuku.listentime.music.PluginEvent
import io.github.marckuku.listentime.music.PluginsViewModel
import io.github.marckuku.listentime.music.failureText
import io.github.marckuku.listentime.music.installMessage
import io.github.marckuku.listentime.music.installSummary
import io.github.marckuku.listentime.ui.components.LocalDockHeight
import io.github.marckuku.listentime.ui.components.EmptyState
import io.github.marckuku.listentime.ui.components.FloatingSheet
import io.github.marckuku.listentime.ui.components.FloatingSheetHeader
import io.github.marckuku.listentime.ui.components.ListSkeleton
import io.github.marckuku.listentime.ui.components.MediaHairlineDivider
import io.github.marckuku.listentime.ui.components.SettingsChoiceDialog
import io.github.marckuku.listentime.ui.components.SettingsChoiceOption
import io.github.marckuku.listentime.ui.components.SettingsPillButton
import io.github.marckuku.listentime.ui.components.SettingsTone
import io.github.marckuku.listentime.ui.components.SettingsToneBadge
import io.github.marckuku.listentime.ui.components.ToolbarAction
import io.github.marckuku.listentime.ui.components.XmMenu
import io.github.marckuku.listentime.ui.components.XmMenuItem
import io.github.marckuku.listentime.ui.components.XmSwap
import io.github.marckuku.listentime.ui.components.XmSwitch
import io.github.marckuku.listentime.ui.components.XmTextField
import io.github.marckuku.listentime.ui.components.animateUiColor
import io.github.marckuku.listentime.ui.components.quietClickable
import io.github.marckuku.listentime.ui.components.rememberSettingsSplicedPalette
import io.github.marckuku.listentime.ui.components.sheetRaisedSurfaceColor
import io.github.marckuku.listentime.ui.components.splicedItemShape
import io.github.marckuku.listentime.ui.components.tabular
import io.github.marckuku.listentime.ui.icons.XmIcons

private val PluginRowHeight = 64.dp

/** What the top bar is showing; a change swaps its title, navigation icon and actions together. */
private enum class BarMode { Normal, Selecting, Sorting }

private enum class PluginRoleFilter { All, Catalog, Resolver }

/** 我的 → 插件: pure canvas with M3E spliced cards, custom tactile switches, and unified FloatingSheet workflows. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PluginsScreen(viewModel: PluginsViewModel, onBack: () -> Unit) {
    val plugins by viewModel.plugins.collectAsStateWithLifecycle()
    val subscriptions by viewModel.subscriptions.collectAsStateWithLifecycle()
    val resolverConfig by viewModel.resolverConfig.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            val text = when (event) {
                is PluginEvent.Results -> installMessage(resources, event.results)
                PluginEvent.LinkCopied -> resources.getString(R.string.plugin_link_copied)
            }
            if (text != null) snackbar.showSnackbar(text)
        }
    }
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) viewModel.installFiles(uris)
    }

    var sorting by rememberSaveable { mutableStateOf(false) }
    var order by remember { mutableStateOf<List<String>>(emptyList()) }
    var showInstall by rememberSaveable { mutableStateOf(false) }
    var showLink by rememberSaveable { mutableStateOf(false) }
    var showSubscriptions by rememberSaveable { mutableStateOf(false) }
    var showRouting by rememberSaveable { mutableStateOf(false) }
    var roleFilter by rememberSaveable { mutableStateOf(PluginRoleFilter.All) }
    var showMore by remember { mutableStateOf(false) }
    val platforms = remember(plugins) { plugins.orEmpty().mapTo(linkedSetOf()) { it.platform } }
    val batch = rememberBatchSelection(platforms)
    val selecting = batch.active
    val selected = batch.keys
    var confirmUninstall by remember { mutableStateOf(false) }
    var menuFor by rememberSaveable { mutableStateOf<String?>(null) }
    var variablesFor by rememberSaveable { mutableStateOf<String?>(null) }
    var aboutFor by rememberSaveable { mutableStateOf<String?>(null) }
    var uninstallFor by rememberSaveable { mutableStateOf<String?>(null) }
    val list = plugins.orEmpty()
    val catalogList = remember(list) { list.filter { it.isCatalog } }
    val resolverList = remember(list) { list.filter { it.role == PluginRole.Resolver } }
    val hasBothRoles = catalogList.isNotEmpty() && resolverList.isNotEmpty()
    val showRoutingEntry = resolverList.isNotEmpty() || catalogList.size > 1
    fun find(platform: String?) = list.firstOrNull { it.platform == platform }
    val job = viewModel.job
    val jobSheet = job != null && !viewModel.hidden && (!job.running || job.total > 1)
    val mode = when {
        selecting -> BarMode.Selecting
        sorting -> BarMode.Sorting
        else -> BarMode.Normal
    }
    val stopSelecting = batch::close
    BackHandler(enabled = sorting) { sorting = false }
    val dockHeight = LocalDockHeight.current
    val scheme = MaterialTheme.colorScheme
    Scaffold(
        containerColor = scheme.surface,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = scheme.surface),
                title = {
                    XmSwap(mode, contentAlignment = Alignment.CenterStart) { shown ->
                        Text(
                            when (shown) {
                                BarMode.Selecting -> stringResource(R.string.history_selected, selected.size)
                                BarMode.Sorting -> stringResource(R.string.plugin_sort)
                                BarMode.Normal -> stringResource(R.string.plugins_title)
                            },
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { if (selecting) stopSelecting() else if (sorting) sorting = false else onBack() }) {
                        XmSwap(mode == BarMode.Normal) { normal ->
                            Icon(if (normal) XmIcons.Outlined.ArrowBack else XmIcons.Outlined.Close, stringResource(R.string.action_back))
                        }
                    }
                },
                actions = {
                    XmSwap(mode, contentAlignment = Alignment.CenterEnd) { shown ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            when (shown) {
                                BarMode.Selecting -> BatchButton(batch, platforms)
                                BarMode.Sorting -> SettingsPillButton(
                                    label = stringResource(R.string.plugin_done),
                                    primary = true,
                                    onClick = { viewModel.reorder(order); sorting = false },
                                    modifier = Modifier.padding(end = 8.dp),
                                )
                                BarMode.Normal -> {
                                    if (showRoutingEntry) {
                                        SettingsPillButton(
                                            label = stringResource(R.string.plugin_resolver_routing),
                                            neutral = true,
                                            onClick = { showRouting = true },
                                        )
                                    }
                                    IconButton(onClick = { showInstall = true }, enabled = !viewModel.busy) {
                                        Icon(XmIcons.Outlined.Add, stringResource(R.string.plugin_install))
                                    }
                                    BatchButton(batch, platforms, !viewModel.busy)
                                    Box {
                                        IconButton(onClick = { showMore = true }) { Icon(XmIcons.Outlined.MoreVert, stringResource(R.string.plugin_more)) }
                                        XmMenu(showMore, onDismissRequest = { showMore = false }) {
                                            val moreCount = if (showRoutingEntry) 4 else 3
                                            XmMenuItem(
                                                stringResource(R.string.plugin_update_all),
                                                { showMore = false; viewModel.updateAll() },
                                                0, moreCount, enabled = !viewModel.busy && list.any { it.info.srcUrl != null },
                                            )
                                            XmMenuItem(
                                                stringResource(R.string.plugin_sort),
                                                { showMore = false; order = list.map { it.platform }; sorting = true },
                                                1, moreCount, enabled = list.size > 1,
                                            )
                                            XmMenuItem(stringResource(R.string.plugin_subscriptions), { showMore = false; showSubscriptions = true }, 2, moreCount)
                                            if (showRoutingEntry) {
                                                XmMenuItem(stringResource(R.string.plugin_resolver_routing), { showMore = false; showRouting = true }, 3, moreCount)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar, Modifier.padding(bottom = LocalDockHeight.current)) },
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = XmLayout.ContentWidth).fillMaxSize()) {
                if (viewModel.busy && !jobSheet) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
                } else {
                    Spacer(Modifier.height(2.dp))
                }
                val scroll = rememberScrollState()
                when {
                    plugins == null -> ListSkeleton(Modifier.weight(1f))
                    list.isEmpty() -> PluginsEmpty(Modifier.weight(1f)) { showInstall = true }
                    sorting -> SortList(order.mapNotNull(::find), dockHeight) { order = it }
                    else -> Column(
                        Modifier
                            .fillMaxSize()
                            .softScrollEdges(scroll).verticalScroll(scroll)
                            .padding(horizontal = XmLayout.PagePadding, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.5.dp),
                    ) {
                        if (hasBothRoles && !selecting) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(bottom = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                PluginRoleChip(
                                    label = stringResource(R.string.plugin_filter_all, list.size),
                                    selected = roleFilter == PluginRoleFilter.All,
                                    onClick = { roleFilter = PluginRoleFilter.All },
                                )
                                PluginRoleChip(
                                    label = stringResource(R.string.plugin_filter_catalog, catalogList.size),
                                    selected = roleFilter == PluginRoleFilter.Catalog,
                                    onClick = { roleFilter = PluginRoleFilter.Catalog },
                                )
                                PluginRoleChip(
                                    label = stringResource(R.string.plugin_filter_resolver, resolverList.size),
                                    selected = roleFilter == PluginRoleFilter.Resolver,
                                    onClick = { roleFilter = PluginRoleFilter.Resolver },
                                )
                            }
                        }
                        val effectiveFilter = if (hasBothRoles) roleFilter else PluginRoleFilter.All
                        val showGrouped = hasBothRoles && effectiveFilter == PluginRoleFilter.All
                        val hasMixedProtocols = remember(list) { list.map { it.protocol }.distinct().size > 1 }
                        if (showGrouped) {
                            PluginSectionHeader(stringResource(R.string.plugin_section_catalog))
                            catalogList.forEachIndexed { index, plugin ->
                                key(plugin.platform) {
                                    PluginRow(
                                        plugin = plugin,
                                        shape = splicedItemShape(index, catalogList.size),
                                        selecting = selecting,
                                        selected = plugin.platform in selected,
                                        showProtocolBadge = hasMixedProtocols,
                                        onOpen = { menuFor = plugin.platform },
                                        onSelect = { batch.toggle(plugin.platform) },
                                        onLongClick = if (sorting || selecting) null else ({ batch.toggle(plugin.platform) }),
                                        onToggle = { viewModel.setEnabled(plugin.platform, it) },
                                    )
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            PluginSectionHeader(stringResource(R.string.plugin_section_resolver))
                            resolverList.forEachIndexed { index, plugin ->
                                key(plugin.platform) {
                                    PluginRow(
                                        plugin = plugin,
                                        shape = splicedItemShape(index, resolverList.size),
                                        selecting = selecting,
                                        selected = plugin.platform in selected,
                                        showProtocolBadge = hasMixedProtocols,
                                        onOpen = { menuFor = plugin.platform },
                                        onSelect = { batch.toggle(plugin.platform) },
                                        onLongClick = if (sorting || selecting) null else ({ batch.toggle(plugin.platform) }),
                                        onToggle = { viewModel.setEnabled(plugin.platform, it) },
                                    )
                                }
                            }
                        } else {
                            val shownList = when (effectiveFilter) {
                                PluginRoleFilter.Catalog -> catalogList
                                PluginRoleFilter.Resolver -> resolverList
                                PluginRoleFilter.All -> list
                            }
                            shownList.forEachIndexed { index, plugin ->
                                key(plugin.platform) {
                                    PluginRow(
                                        plugin = plugin,
                                        shape = splicedItemShape(index, shownList.size),
                                        selecting = selecting,
                                        selected = plugin.platform in selected,
                                        showProtocolBadge = hasMixedProtocols,
                                        onOpen = { menuFor = plugin.platform },
                                        onSelect = { batch.toggle(plugin.platform) },
                                        onLongClick = if (sorting || selecting) null else ({ batch.toggle(plugin.platform) }),
                                        onToggle = { viewModel.setEnabled(plugin.platform, it) },
                                    )
                                }
                            }
                        }
                        val gap by animateDpAsState(
                            dockHeight + if (selecting) SelectionToolbarSpace else 20.dp,
                            MaterialTheme.motionScheme.defaultSpatialSpec(),
                            label = "toolbarGap",
                        )
                        Spacer(Modifier.height(gap))
                    }
                }
            }
            SelectionToolbar(selecting) {
                val chosen = list.filter { it.platform in selected }
                ToolbarAction(R.string.plugin_enable, XmIcons.Outlined.ToggleOn, chosen.any { it.meta.disabled }) {
                    viewModel.setEnabled(selected, true)
                    stopSelecting()
                }
                ToolbarAction(R.string.plugin_disable, XmIcons.Outlined.ToggleOff, chosen.any { !it.meta.disabled }) {
                    viewModel.setEnabled(selected, false)
                    stopSelecting()
                }
                ToolbarAction(R.string.plugin_update, XmIcons.Outlined.Refresh, !viewModel.busy && chosen.any { it.info.srcUrl != null }) {
                    viewModel.update(selected)
                    stopSelecting()
                }
                ToolbarAction(R.string.plugin_uninstall, XmIcons.Outlined.Delete, !viewModel.busy && chosen.isNotEmpty()) {
                    confirmUninstall = true
                }
            }
        }
    }

    if (jobSheet && job != null) InstallJobSheet(job, onDismiss = viewModel::dismissJob)
    if (showInstall) InstallSheet(
        onDismiss = { showInstall = false },
        onFile = { showInstall = false; pickFiles.launch(arrayOf("*/*")) },
        onLink = { showInstall = false; showLink = true },
    )
    if (showLink) LinkDialog(R.string.plugin_from_link, R.string.plugin_install, { showLink = false }) {
        showLink = false
        viewModel.installLink(it)
    }
    find(menuFor)?.let { plugin ->
        PluginMenu(
            plugin,
            onDismiss = { menuFor = null },
            onSettings = { menuFor = null; variablesFor = plugin.platform },
            onUpdate = { menuFor = null; viewModel.update(plugin.platform) },
            onAbout = { menuFor = null; aboutFor = plugin.platform },
            onCopy = {
                menuFor = null
                plugin.info.srcUrl?.let { url ->
                    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(plugin.platform, url))
                    viewModel.linkCopied()
                }
            },
            onUninstall = { menuFor = null; uninstallFor = plugin.platform },
            busy = viewModel.busy,
        )
    }
    find(variablesFor)?.let { plugin ->
        VariablesDialog(plugin, { variablesFor = null }) { values ->
            variablesFor = null
            viewModel.setVariables(plugin.platform, values)
        }
    }
    find(aboutFor)?.let { plugin ->
        val body = buildString {
            plugin.info.description?.takeIf { it.isNotBlank() }?.let { append(it) }
            plugin.info.updateAlert?.log?.takeIf { it.isNotBlank() }?.let { alertLog ->
                if (isNotEmpty()) append("\n\n")
                append(alertLog)
            }
        }
        XmAlertDialog(
            onDismissRequest = { aboutFor = null },
            title = { Text(plugin.displayName) },
            text = { Text(body) },
            confirmButton = { TextButton(onClick = { aboutFor = null }) { Text(stringResource(R.string.action_close)) } },
        )
    }
    find(uninstallFor)?.let { plugin ->
        XmAlertDialog(
            onDismissRequest = { uninstallFor = null },
            title = { Text(stringResource(R.string.plugin_uninstall_title, plugin.displayName)) },
            confirmButton = {
                TextButton(onClick = { uninstallFor = null; viewModel.uninstall(plugin.platform) }) {
                    Text(stringResource(R.string.plugin_uninstall), color = scheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { uninstallFor = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    if (confirmUninstall) {
        val count = selected.size
        BatchConfirmation(
            pluralStringResource(R.plurals.plugin_uninstall_count, count, count),
            batchNames(list.filter { it.platform in selected }.map { it.displayName }),
            stringResource(R.string.plugin_uninstall),
            onDismiss = { confirmUninstall = false },
        ) {
            confirmUninstall = false
            viewModel.uninstall(selected)
            stopSelecting()
        }
    }
    if (showSubscriptions) SubscriptionsSheet(
        subscriptions,
        busy = viewModel.busy,
        onDismiss = { showSubscriptions = false },
        onChange = viewModel::setSubscriptions,
        onUpdate = { showSubscriptions = false; viewModel.updateSubscriptions() },
    )
    if (showRouting) ResolverRoutingSheet(
        config = resolverConfig,
        resolvers = resolverList.filter { it.enabled },
        catalogs = catalogList.filter { it.enabled },
        onUpdate = viewModel::setResolverConfig,
        onDismiss = { showRouting = false },
    )
}

@Composable
private fun PluginsEmpty(modifier: Modifier = Modifier, onInstall: () -> Unit) {
    EmptyState(
        text = stringResource(R.string.plugins_empty),
        modifier = modifier,
        icon = XmIcons.Outlined.Extension,
        actionLabel = stringResource(R.string.plugin_install),
        onAction = onInstall,
    )
}

@Composable
private fun PluginSectionHeader(title: String) {
    Text(
        text = title,
        modifier = Modifier.padding(start = 6.dp, top = 4.dp, bottom = 5.dp),
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun PluginRoleChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val palette = rememberSettingsSplicedPalette()
    Text(
        text = label,
        modifier = Modifier
            .clip(CircleShape)
            .background(if (selected) scheme.primaryContainer else palette.cardSurface)
            .quietClickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 6.dp),
        style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.5.sp),
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        color = if (selected) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
        maxLines = 1,
    )
}

/** A plugin spliced card row: neutral surface, 36dp tone badge, clean metadata, and [XmSwitch] or selection check box. */
@Composable
private fun PluginRow(
    plugin: InstalledPlugin,
    shape: Shape,
    selecting: Boolean,
    selected: Boolean,
    showProtocolBadge: Boolean = false,
    onOpen: () -> Unit,
    onSelect: (Boolean) -> Unit,
    onLongClick: (() -> Unit)?,
    onToggle: (Boolean) -> Unit,
) {
    val palette = rememberSettingsSplicedPalette()
    val scheme = MaterialTheme.colorScheme
    val error = plugin.info.error ?: if (plugin.info.usable) null else PluginErrorReason.CannotParse
    val rowBg = animateUiColor(
        if (selecting && selected) scheme.primaryContainer.copy(alpha = 0.55f) else palette.cardSurface,
        "pluginCardBg",
    )
    val tone = when {
        error != null -> SettingsTone.Danger
        !plugin.protocolEnabled || plugin.meta.disabled -> SettingsTone.Neutral
        plugin.role == PluginRole.Resolver -> SettingsTone.Listen
        plugin.protocol == PluginProtocol.Ceru -> SettingsTone.Book
        else -> SettingsTone.Music
    }
    val icon = when {
        plugin.role == PluginRole.Resolver -> XmIcons.Outlined.SwapVert
        plugin.protocol == PluginProtocol.Ceru -> XmIcons.Outlined.AutoAwesome
        else -> XmIcons.Outlined.Extension
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        color = rowBg,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .quietClickable(
                    role = if (selecting) Role.Checkbox else Role.Button,
                    onClick = if (selecting) ({ onSelect(!selected) }) else onOpen,
                    onLongClick = onLongClick,
                )
                .heightIn(min = PluginRowHeight)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SettingsToneBadge(icon = icon, tone = tone)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        plugin.displayName,
                        modifier = Modifier.weight(1f, fill = false),
                        fontSize = 15.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Medium,
                        color = scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (showProtocolBadge) {
                        Text(
                            text = plugin.protocol.badgeLabel(),
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(palette.raisedSurface)
                                .padding(horizontal = 6.dp, vertical = 1.dp),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                    if (plugin.info.updateAlert != null) {
                        Text(
                            text = stringResource(R.string.plugin_has_update),
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(scheme.tertiaryContainer)
                                .padding(horizontal = 6.dp, vertical = 1.dp),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.onTertiaryContainer,
                            maxLines = 1,
                        )
                    }
                }
                if (error != null) {
                    Text(
                        stringResource(errorText(error)),
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                        color = scheme.error,
                        maxLines = 1,
                    )
                } else if (!plugin.protocolEnabled) {
                    Text(
                        stringResource(R.string.plugin_protocol_paused),
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                } else {
                    pluginMeta(plugin)?.let {
                        Text(
                            it,
                            fontSize = 12.5.sp,
                            lineHeight = 17.sp,
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            XmSwap(selecting) { picking ->
                when {
                    picking -> Checkbox(checked = selected, onCheckedChange = null)
                    error == null -> XmSwitch(checked = !plugin.meta.disabled && plugin.protocolEnabled, onCheckedChange = onToggle)
                }
            }
        }
    }
}

/** Version, role summary, and author, the one quiet line under a plugin's name. */
@Composable
private fun pluginMeta(plugin: InstalledPlugin): String? {
    val resolverSummary = if (plugin.role == PluginRole.Resolver && plugin.info.resolverSources.isNotEmpty()) {
        pluralStringResource(R.plurals.plugin_resolver_platforms_count, plugin.info.resolverSources.size, plugin.info.resolverSources.size)
    } else null
    return listOfNotNull(
        plugin.info.version?.takeIf { it.isNotBlank() }?.let { stringResource(R.string.plugin_version, it) },
        resolverSummary,
        plugin.info.author?.takeIf { it.isNotBlank() },
    ).joinToString(" · ").ifEmpty { null }
}

@StringRes
private fun errorText(reason: PluginErrorReason) = when (reason) {
    PluginErrorReason.CannotParse -> R.string.plugin_error_parse
    PluginErrorReason.VersionNotMatch -> R.string.plugin_error_version
    PluginErrorReason.UnsupportedDesktop -> R.string.plugin_fail_desktop_only
}

/** Rows that move under the finger once their handle is dragged; the new order is kept until 完成. */
@Composable
private fun SortList(plugins: List<InstalledPlugin>, dockHeight: androidx.compose.ui.unit.Dp, onOrder: (List<String>) -> Unit) {
    val rowPx = with(LocalDensity.current) { PluginRowHeight.toPx() }
    val haptics = LocalHapticFeedback.current
    val palette = rememberSettingsSplicedPalette()
    var dragging by remember { mutableStateOf<String?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    val current by rememberUpdatedState(plugins)
    Column(
        Modifier
            .fillMaxSize()
            .softVerticalScroll()
            .padding(horizontal = XmLayout.PagePadding, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.5.dp),
    ) {
        plugins.forEachIndexed { index, plugin ->
            key(plugin.platform) {
                val active = dragging == plugin.platform
                Surface(
                    color = if (active) palette.raisedSurface else palette.cardSurface,
                    shape = splicedItemShape(index, plugins.size),
                    modifier = Modifier
                        .zIndex(if (active) 1f else 0f)
                        .graphicsLayer { translationY = if (active) offset else 0f }
                        .then(if (active) Modifier.shadow(6.dp, splicedItemShape(index, plugins.size)) else Modifier),
                ) {
                    Row(
                        Modifier.fillMaxWidth().height(PluginRowHeight).padding(start = 14.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        SettingsToneBadge(icon = XmIcons.Outlined.Extension, tone = SettingsTone.Neutral)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                plugin.displayName,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            pluginMeta(plugin)?.let {
                                Text(it, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                            }
                        }
                        Box(
                            Modifier.size(48.dp).pointerInput(plugin.platform) {
                                detectVerticalDragGestures(
                                    onDragStart = { dragging = plugin.platform; offset = 0f; haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
                                    onDragEnd = { dragging = null; offset = 0f },
                                    onDragCancel = { dragging = null; offset = 0f },
                                ) { change, amount ->
                                    change.consume()
                                    offset += amount
                                    val names = current.map { it.platform }
                                    val at = names.indexOf(plugin.platform)
                                    val target = when {
                                        offset > rowPx / 2 && at < names.lastIndex -> at + 1
                                        offset < -rowPx / 2 && at > 0 -> at - 1
                                        else -> at
                                    }
                                    if (target != at) {
                                        offset -= (target - at) * rowPx
                                        onOrder(names.toMutableList().apply { add(target, removeAt(at)) })
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                }
                            },
                            contentAlignment = Alignment.Center,
                        ) { Icon(XmIcons.Outlined.DragHandle, stringResource(R.string.plugin_sort)) }
                    }
                }
            }
        }
        Spacer(Modifier.height(20.dp + dockHeight))
    }
}

@Composable
private fun InstallSheet(onDismiss: () -> Unit, onFile: () -> Unit, onLink: () -> Unit) {
    FloatingSheet(onDismiss = onDismiss, verticalSpacing = 12.dp) { dismiss ->
        FloatingSheetHeader(title = stringResource(R.string.plugin_install), onDismiss = dismiss)
        Surface(shape = RoundedCornerShape(18.dp), color = sheetRaisedSurfaceColor()) {
            Column(Modifier.fillMaxWidth()) {
                SheetActionRow(R.string.plugin_from_file, XmIcons.Outlined.FileOpen) { dismiss(); onFile() }
                MediaHairlineDivider(startIndent = 48.dp, endIndent = 14.dp)
                SheetActionRow(R.string.plugin_from_link, XmIcons.Outlined.Language) { dismiss(); onLink() }
            }
        }
    }
}

@Composable
private fun PluginMenu(
    plugin: InstalledPlugin,
    onDismiss: () -> Unit,
    onSettings: () -> Unit,
    onUpdate: () -> Unit,
    onAbout: () -> Unit,
    onCopy: () -> Unit,
    onUninstall: () -> Unit,
    busy: Boolean,
) {
    val usable = plugin.info.usable
    val actions = buildList {
        if (usable && plugin.info.variables.isNotEmpty()) add(Triple(R.string.plugin_settings, XmIcons.Outlined.Tune, true to onSettings))
        if (plugin.info.srcUrl != null) {
            add(Triple(R.string.plugin_update, XmIcons.Outlined.Refresh, (!busy) to onUpdate))
            add(Triple(R.string.plugin_copy_link, XmIcons.Outlined.Language, true to onCopy))
        }
        if (!plugin.info.description.isNullOrBlank() || plugin.info.updateAlert != null) {
            add(Triple(R.string.plugin_about, XmIcons.Outlined.AutoAwesome, true to onAbout))
        }
        add(Triple(R.string.plugin_uninstall, XmIcons.Outlined.Delete, true to onUninstall))
    }
    FloatingSheet(onDismiss = onDismiss, verticalSpacing = 12.dp) { dismiss ->
        FloatingSheetHeader(
            title = plugin.displayName,
            supporting = pluginMeta(plugin),
            onDismiss = dismiss,
        )
        Surface(shape = RoundedCornerShape(18.dp), color = sheetRaisedSurfaceColor()) {
            Column(Modifier.fillMaxWidth()) {
                actions.forEachIndexed { index, (labelRes, icon, pair) ->
                    if (index > 0) MediaHairlineDivider(startIndent = 48.dp, endIndent = 14.dp)
                    val (enabled, action) = pair
                    SheetActionRow(
                        label = labelRes,
                        icon = icon,
                        enabled = enabled,
                        danger = labelRes == R.string.plugin_uninstall,
                        onClick = action,
                    )
                }
            }
        }
    }
}

@Composable
private fun SheetActionRow(
    @StringRes label: Int,
    icon: ImageVector,
    enabled: Boolean = true,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val fg = when {
        !enabled -> scheme.onSurfaceVariant.copy(alpha = 0.38f)
        danger -> scheme.error
        else -> scheme.onSurface
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .quietClickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 50.dp)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = if (danger || !enabled) fg else scheme.onSurfaceVariant)
        Text(
            stringResource(label),
            style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp),
            fontWeight = FontWeight.Medium,
            color = fg,
        )
    }
}

/** Progress of a batch with a bar and the plugin it is at, then what each one came to, failures first. */
@Composable
private fun InstallJobSheet(job: InstallJob, onDismiss: () -> Unit) {
    val running by rememberUpdatedState(job.running)
    val state = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        confirmValueChange = { it != SheetValue.Hidden || !running },
    )
    val resources = LocalResources.current
    val scheme = MaterialTheme.colorScheme
    FloatingSheet(
        onDismiss = onDismiss,
        sheetState = state,
        verticalSpacing = 12.dp,
    ) { dismiss ->
        val results = job.results
        if (results == null) {
            FloatingSheetHeader(
                title = stringResource(if (job.update) R.string.plugin_updating else R.string.plugin_installing),
                onDismiss = null,
                action = {
                    Text(
                        stringResource(R.string.plugin_progress, (job.done + 1).coerceAtMost(job.total), job.total),
                        style = MaterialTheme.typography.labelLarge.tabular(),
                        color = scheme.onSurfaceVariant,
                    )
                },
            )
            val progress by animateFloatAsState(
                job.done.toFloat() / job.total.coerceAtLeast(1),
                MaterialTheme.motionScheme.defaultEffectsSpec(),
                label = "installProgress",
            )
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(4.dp))
            Text(
                job.current?.let(::linkName).orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            FloatingSheetHeader(title = installSummary(resources, results), onDismiss = dismiss)
            Surface(shape = RoundedCornerShape(18.dp), color = sheetRaisedSurfaceColor()) {
                val edgeState = rememberLazyListState()
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp).softPanelEdges(edgeState), state = edgeState) {
                    val sorted = results.sortedBy { it !is InstallResult.Failed }
                    items(sorted.size) { index ->
                        if (index > 0) MediaHairlineDivider(startIndent = 14.dp, endIndent = 14.dp)
                        InstallResultRow(sorted[index], job.update)
                    }
                }
            }
            Button(
                onClick = dismiss,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
            ) { Text(stringResource(R.string.plugin_done)) }
        }
    }
}

@Composable
private fun InstallResultRow(result: InstallResult, update: Boolean) {
    val failed = result is InstallResult.Failed
    val scheme = MaterialTheme.colorScheme
    val name = when (result) {
        is InstallResult.Installed -> result.platform
        is InstallResult.AlreadyInstalled -> result.platform
        is InstallResult.Failed -> linkName(result.source)
    }
    val detail = when (result) {
        is InstallResult.Installed -> result.version?.let { stringResource(R.string.plugin_version, it) }
        is InstallResult.AlreadyInstalled -> stringResource(if (update) R.string.plugin_result_latest else R.string.plugin_result_already)
        is InstallResult.Failed -> stringResource(failureText(result.reason))
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (failed) {
            Icon(XmIcons.Outlined.ErrorOutline, contentDescription = null, modifier = Modifier.size(20.dp), tint = scheme.error)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(name, fontSize = 14.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail != null) {
                Text(
                    detail,
                    fontSize = 12.sp,
                    color = if (failed) scheme.error else scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Starts empty: the user brings their own link. */
@Composable
private fun LinkDialog(@StringRes title: Int, @StringRes confirm: Int, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    XmAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = {
            XmTextField(
                text, { text = it }, Modifier.fillMaxWidth().focusRequester(focus),
                placeholder = stringResource(R.string.plugin_link_hint),
                leadingIcon = XmIcons.Outlined.Link,
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Done,
                onImeAction = { if (text.isNotBlank()) onConfirm(text.trim()) },
            )
            LaunchedEffect(Unit) { focus.requestFocus() }
        },
        confirmButton = { TextButton(onClick = { onConfirm(text.trim()) }, enabled = text.isNotBlank()) { Text(stringResource(confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** One field per user variable the plugin declares, filled with what was saved. */
@Composable
private fun VariablesDialog(plugin: InstalledPlugin, onDismiss: () -> Unit, onSave: (Map<String, String>) -> Unit) {
    val values = remember(plugin.platform) {
        mutableStateMapOf<String, String>().apply { plugin.info.variables.forEach { put(it.key, plugin.meta.variables[it.key].orEmpty()) } }
    }
    XmAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.plugin_settings)) },
        text = {
            Column(Modifier.softVerticalScroll(panel = true), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                plugin.info.variables.forEach { variable ->
                    XmTextField(
                        values[variable.key].orEmpty(), { values[variable.key] = it }, Modifier.fillMaxWidth(),
                        label = variable.name?.takeIf { it.isNotBlank() } ?: variable.key,
                        placeholder = variable.hint?.takeIf { it.isNotBlank() },
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(values.toMap().filterValues { it.isNotEmpty() }) }) { Text(stringResource(R.string.plugin_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun ResolverRoutingSheet(
    config: ResolverConfig,
    resolvers: List<InstalledPlugin>,
    catalogs: List<InstalledPlugin>,
    onUpdate: ((ResolverConfig) -> ResolverConfig) -> Unit,
    onDismiss: () -> Unit,
) {
    val raised = sheetRaisedSurfaceColor()
    val scheme = MaterialTheme.colorScheme
    val catalogsByPlatform = remember(catalogs) {
        val map = LinkedHashMap<String, MutableList<InstalledPlugin>>()
        catalogs.forEach { plugin ->
            inferPluginPlatformKeys(plugin).forEach { key ->
                map.getOrPut(key) { mutableListOf() }.add(plugin)
            }
        }
        map
    }
    val declaredProviderNames = remember(resolvers, catalogs) {
        buildMap<String, String> {
            (resolvers + catalogs).forEach { plugin ->
                plugin.info.providerNames.forEach { (rawKey, name) ->
                    val norm = normalizePlatformKey(rawKey) ?: return@forEach
                    if (norm !in this && name.isNotBlank()) put(norm, name)
                }
            }
        }
    }
    val platformKeys = remember(resolvers, catalogsByPlatform) {
        resolvers.flatMap { it.info.resolverSources.keys.mapNotNull(::normalizePlatformKey) }.distinct()
            .sortedByDescending { !catalogsByPlatform[it].isNullOrEmpty() }
    }
    var pickingDefault by rememberSaveable { mutableStateOf(false) }
    var pickingPlatform by rememberSaveable { mutableStateOf<String?>(null) }

    val defaultLabel = when (val def = config.effectiveDefault) {
        ResolverConfig.RouteAuto -> {
            if (resolvers.size == 1) resolvers.first().displayName
            else stringResource(R.string.plugin_resolver_route_auto)
        }
        ResolverConfig.RouteOwn -> stringResource(R.string.plugin_resolver_route_own)
        else -> resolvers.firstOrNull { it.platform == def }?.displayName
            ?: if (resolvers.size == 1) resolvers.first().displayName else stringResource(R.string.plugin_resolver_route_auto)
    }
    val followDefaultWithLabel = stringResource(R.string.plugin_resolver_route_default_with, defaultLabel)
    val hasResolvers = resolvers.isNotEmpty()
    val topCount = if (hasResolvers) 3 else 1

    FloatingSheet(onDismiss = onDismiss, scrollable = true, verticalSpacing = 12.dp) { dismiss ->
        FloatingSheetHeader(title = stringResource(R.string.plugin_resolver_routing), onDismiss = dismiss)
        Column(verticalArrangement = Arrangement.spacedBy(2.5.dp)) {
            var topIndex = 0
            if (hasResolvers) {
                Surface(modifier = Modifier.fillMaxWidth(), shape = splicedItemShape(topIndex++, topCount), color = raised) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .quietClickable(role = Role.Button) { pickingDefault = true }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        SettingsToneBadge(icon = XmIcons.Outlined.SwapVert, tone = SettingsTone.Listen)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(stringResource(R.string.plugin_resolver_default), fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Text(stringResource(R.string.plugin_resolver_default_desc), fontSize = 12.sp, color = scheme.onSurfaceVariant)
                        }
                        Text(defaultLabel, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = scheme.primary)
                    }
                }
                Surface(modifier = Modifier.fillMaxWidth(), shape = splicedItemShape(topIndex++, topCount), color = raised) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .quietClickable(role = Role.Switch) { onUpdate { it.copy(fallbackOwn = !it.fallbackOwn) } }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        SettingsToneBadge(icon = XmIcons.Outlined.Refresh, tone = SettingsTone.Music)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(stringResource(R.string.plugin_resolver_fallback), fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Text(stringResource(R.string.plugin_resolver_fallback_desc), fontSize = 12.sp, color = scheme.onSurfaceVariant)
                        }
                        XmSwitch(checked = config.fallbackOwn, onCheckedChange = null)
                    }
                }
            }
            Surface(modifier = Modifier.fillMaxWidth(), shape = splicedItemShape(topIndex, topCount), color = raised) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .quietClickable(role = Role.Switch) { onUpdate { it.copy(crossSourceFallback = !it.crossSourceFallback) } }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SettingsToneBadge(icon = XmIcons.Outlined.AutoAwesome, tone = SettingsTone.Book)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(stringResource(R.string.plugin_resolver_cross_source), fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Text(stringResource(R.string.plugin_resolver_cross_source_desc), fontSize = 12.sp, color = scheme.onSurfaceVariant)
                    }
                    XmSwitch(checked = config.crossSourceFallback, onCheckedChange = null)
                }
            }
        }
        if (platformKeys.isNotEmpty()) {
            PluginSectionHeader(stringResource(R.string.plugin_resolver_per_platform))
            Column(verticalArrangement = Arrangement.spacedBy(2.5.dp)) {
                platformKeys.forEachIndexed { index, key ->
                    val route = config.platformRoutes[key] ?: ResolverConfig.RouteDefault
                    val routeLabel = when (route) {
                        ResolverConfig.RouteDefault -> followDefaultWithLabel
                        ResolverConfig.RouteAuto -> stringResource(R.string.plugin_resolver_route_auto)
                        ResolverConfig.RouteOwn -> stringResource(R.string.plugin_resolver_route_own)
                        else -> resolvers.firstOrNull { it.platform == route }?.displayName ?: followDefaultWithLabel
                    }
                    val matched = catalogsByPlatform[key].orEmpty()
                    val hasMultipleProtocols = matched.map { it.protocol }.distinct().size > 1
                    val matchedSummary = if (matched.isEmpty()) {
                        stringResource(R.string.plugin_resolver_no_catalog)
                    } else {
                        matched.map { plugin ->
                            val duplicateName = matched.count { it.displayName == plugin.displayName } > 1
                            if ((hasMultipleProtocols && plugin.protocol != PluginProtocol.MusicFree) || duplicateName) {
                                stringResource(R.string.plugin_resolver_source_tagged, plugin.displayName, plugin.protocol.badgeLabel())
                            } else {
                                plugin.displayName
                            }
                        }.joinToString(" · ")
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = splicedItemShape(index, platformKeys.size),
                        color = raised,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .quietClickable(role = Role.Button) { pickingPlatform = key }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = platformKeyDisplayName(key, declaredProviderNames[key] ?: matched.firstOrNull()?.displayName),
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = matchedSummary,
                                    fontSize = 12.sp,
                                    color = scheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                text = routeLabel,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (route == ResolverConfig.RouteDefault) scheme.onSurfaceVariant else scheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }

    if (pickingDefault) {
        val options = buildList {
            if (resolvers.size > 1) {
                add(SettingsChoiceOption(ResolverConfig.RouteAuto, stringResource(R.string.plugin_resolver_route_auto)))
            }
            resolvers.forEach { add(SettingsChoiceOption(it.platform, it.displayName)) }
            add(SettingsChoiceOption(ResolverConfig.RouteOwn, stringResource(R.string.plugin_resolver_route_own)))
        }
        val effectiveSelected = if (resolvers.size == 1 && config.effectiveDefault == ResolverConfig.RouteAuto) {
            resolvers.first().platform
        } else config.effectiveDefault
        SettingsChoiceDialog(
            title = stringResource(R.string.plugin_resolver_default),
            options = options,
            selected = effectiveSelected,
            onSelect = { chosen ->
                pickingDefault = false
                onUpdate {
                    it.copy(
                        autoResolve = chosen != ResolverConfig.RouteOwn,
                        defaultResolver = chosen,
                    )
                }
            },
            onDismiss = { pickingDefault = false },
        )
    }

    pickingPlatform?.let { key ->
        val matching = resolvers.filter { plugin ->
            plugin.info.resolverSources.keys.any { normalizePlatformKey(it) == key }
        }
        val options = buildList {
            add(SettingsChoiceOption(ResolverConfig.RouteDefault, followDefaultWithLabel))
            if (matching.size > 1) {
                add(SettingsChoiceOption(ResolverConfig.RouteAuto, stringResource(R.string.plugin_resolver_route_auto)))
            }
            matching.forEach { add(SettingsChoiceOption(it.platform, it.displayName)) }
            add(SettingsChoiceOption(ResolverConfig.RouteOwn, stringResource(R.string.plugin_resolver_route_own)))
        }
        val matchedLabel = declaredProviderNames[key] ?: catalogsByPlatform[key]?.firstOrNull()?.displayName
        SettingsChoiceDialog(
            title = platformKeyDisplayName(key, matchedLabel),
            options = options,
            selected = config.platformRoutes[key] ?: ResolverConfig.RouteDefault,
            onSelect = { chosen ->
                pickingPlatform = null
                onUpdate {
                    val nextRoutes = if (chosen == ResolverConfig.RouteDefault) it.platformRoutes - key
                    else it.platformRoutes + (key to chosen)
                    it.copy(platformRoutes = nextRoutes)
                }
            },
            onDismiss = { pickingPlatform = null },
        )
    }
}

@Composable
private fun platformKeyDisplayName(key: String, fallbackName: String? = null): String = when (key.lowercase()) {
    "wy" -> stringResource(R.string.music_platform_wy)
    "tx", "qq" -> stringResource(R.string.music_platform_tx)
    "kg" -> stringResource(R.string.music_platform_kg)
    "kw" -> stringResource(R.string.music_platform_kw)
    "mg" -> stringResource(R.string.music_platform_mg)
    "qs" -> stringResource(R.string.music_platform_qs)
    "bili" -> stringResource(R.string.music_platform_bili)
    "yt" -> stringResource(R.string.music_platform_yt)
    "bd" -> stringResource(R.string.music_platform_bd)
    "xm" -> stringResource(R.string.music_platform_xm)
    "maoer" -> stringResource(R.string.music_platform_maoer)
    else -> fallbackName?.takeIf { it.isNotBlank() } ?: key.uppercase()
}

@Composable
private fun SubscriptionsSheet(
    subscriptions: List<PluginSubscription>,
    busy: Boolean,
    onDismiss: () -> Unit,
    onChange: (List<PluginSubscription>) -> Unit,
    onUpdate: () -> Unit,
) {
    var adding by rememberSaveable { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    FloatingSheet(onDismiss = onDismiss, verticalSpacing = 12.dp) { dismiss ->
        FloatingSheetHeader(
            title = stringResource(R.string.plugin_subscriptions),
            onDismiss = dismiss,
            action = {
                SettingsPillButton(
                    label = stringResource(R.string.subscription_add),
                    neutral = true,
                    onClick = { adding = true },
                )
            },
        )
        if (subscriptions.isEmpty()) {
            Box(Modifier.fillMaxWidth().padding(vertical = 20.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.subscription_empty), color = scheme.onSurfaceVariant)
            }
        } else {
            Surface(shape = RoundedCornerShape(18.dp), color = sheetRaisedSurfaceColor()) {
                Column(Modifier.fillMaxWidth()) {
                    subscriptions.forEachIndexed { index, subscription ->
                        if (index > 0) MediaHairlineDivider(startIndent = 14.dp, endIndent = 14.dp)
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    subscription.name.ifBlank { subscription.url },
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (subscription.name.isNotBlank()) {
                                    Text(
                                        subscription.url,
                                        fontSize = 12.sp,
                                        color = scheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            IconButton(onClick = { onChange(subscriptions - subscription) }) {
                                Icon(XmIcons.Outlined.Delete, stringResource(R.string.plugin_uninstall), tint = scheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            Button(
                onClick = onUpdate,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
            ) { Text(stringResource(R.string.subscription_update)) }
        }
    }
    if (adding) SubscriptionDialog({ adding = false }) { added ->
        adding = false
        onChange(subscriptions + added)
    }
}

@Composable
private fun SubscriptionDialog(onDismiss: () -> Unit, onAdd: (PluginSubscription) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var url by rememberSaveable { mutableStateOf("") }
    XmAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.subscription_add)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                XmTextField(name, { name = it }, Modifier.fillMaxWidth(), label = stringResource(R.string.subscription_name), imeAction = ImeAction.Next)
                XmTextField(
                    url, { url = it }, Modifier.fillMaxWidth(),
                    label = stringResource(R.string.plugin_link_hint), leadingIcon = XmIcons.Outlined.Link, keyboardType = KeyboardType.Uri,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onAdd(PluginSubscription(name.trim(), url.trim())) }, enabled = url.isNotBlank()) {
                Text(stringResource(R.string.plugin_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
