@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.marckuku.listentime.ui.screens

import androidx.compose.material3.ExperimentalMaterial3Api
import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.material3.Checkbox
import io.github.marckuku.listentime.ui.components.*
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.marckuku.listentime.R
import io.github.marckuku.listentime.book.BookReadAloudController
import io.github.marckuku.listentime.book.SystemTtsEngineInfo
import io.github.marckuku.listentime.book.SystemTtsVoiceInfo
import io.github.marckuku.listentime.core.book.BookManager
import io.github.marckuku.listentime.core.book.HttpTtsSyncOutcome
import io.github.marckuku.listentime.core.book.engine.HttpTtsLoginUiEngine
import io.github.marckuku.listentime.core.book.engine.LoginUiRow
import io.github.marckuku.listentime.core.book.model.BookSourceImportResult
import io.github.marckuku.listentime.core.book.model.HttpTtsSource
import io.github.marckuku.listentime.core.book.model.HttpTtsSpeaker
import io.github.marckuku.listentime.core.book.model.TtsEngineType
import io.github.marckuku.listentime.core.book.store.SourceStateStore
import io.github.marckuku.listentime.core.designsystem.XmAlertDialog
import io.github.marckuku.listentime.core.designsystem.XmLayout
import io.github.marckuku.listentime.ui.icons.XmIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

private enum class TtsSheetView { ModeHome, CastManager, SourceLibrary }

private enum class NarrationModeOption { Single, MultiRole }

private fun formatHttpTtsRefreshSnackbar(
    resources: android.content.res.Resources,
    outcome: HttpTtsSyncOutcome,
): String {
    val diff = outcome.refreshDiff ?: return resources.getString(R.string.book_tts_http_refresh_updated)
    val resetCount = outcome.reconcile.totalResetCount + (if (outcome.singleVoiceResetToSystem) 1 else 0)
    return when {
        diff.addedVoices > 0 || diff.removedVoices > 0 -> {
            if (resetCount > 0) {
                resources.getString(R.string.book_tts_http_refresh_diff_reset, diff.addedVoices, diff.removedVoices, resetCount)
            } else {
                resources.getString(R.string.book_tts_http_refresh_diff, diff.addedVoices, diff.removedVoices)
            }
        }
        diff.updatedSources > 0 || diff.addedSources > 0 || diff.removedSources > 0 -> {
            resources.getString(R.string.book_tts_http_refresh_updated)
        }
        else -> resources.getString(R.string.book_tts_http_refresh_no_change)
    }
}

/**
 * Full-screen TTS & HTTP TTS voice manager navigated from Reading Settings.
 */
@Composable
internal fun BookTtsSourcesScreen(
    bookManager: BookManager,
    readAloud: BookReadAloudController,
    onOpenVoicePool: () -> Unit = {},
    onBack: () -> Unit,
) {
    val httpSources by bookManager.httpTtsSources.collectAsStateWithLifecycle()
    val hasLinkedSources = remember(httpSources) { httpSources.any { it.hasImportUrl() } }
    val context = LocalContext.current
    val resources = LocalResources.current
    val snackbar = LocalAppSnackbar.current
    val scope = rememberCoroutineScope()

    var showAddSheet by remember { mutableStateOf(false) }
    var showOverflow by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var refreshingAll by remember { mutableStateOf(false) }

    fun refreshAllLinked() {
        if (refreshingAll || !hasLinkedSources) return
        scope.launch {
            refreshingAll = true
            val res = bookManager.refreshAllHttpTtsUrls()
            refreshingAll = false
            res.onSuccess { outcome ->
                readAloud.onHttpTtsChanged()
                snackbar?.showSnackbar(formatHttpTtsRefreshSnackbar(resources, outcome))
            }.onFailure { err ->
                val detail = err.message?.takeIf { it.isNotBlank() }
                    ?: resources.getString(R.string.book_tts_http_refresh_failed)
                snackbar?.showSnackbar(detail)
            }
        }
    }

    val search = rememberSaveable { mutableStateOf("") }
    val visible = remember(httpSources, search.value) { filterVoices(httpSources, search.value) }
    val ids = remember(visible) { visible.mapTo(linkedSetOf()) { it.id } }
    val batch = rememberBatchSelection(ids, search.value)
    val chosen = visible.filter { it.id in batch.keys }
    var deleting by remember { mutableStateOf<List<HttpTtsSource>?>(null) }
    BrowsePage(
        title = if (batch.active) stringResource(R.string.history_selected, chosen.size) else stringResource(R.string.book_tts_settings_title),
        selecting = batch.active,
        onBack = { if (batch.active) batch.close() else onBack() },
        actions = {
            BatchButton(batch, ids)
            if (batch.active) return@BrowsePage
            if (hasLinkedSources) {
                IconButton(enabled = !refreshingAll, onClick = ::refreshAllLinked) {
                    if (refreshingAll) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(XmIcons.Outlined.Refresh, contentDescription = stringResource(R.string.book_tts_http_refresh_all))
                    }
                }
            }
            IconButton(onClick = { showAddSheet = true }) {
                Icon(XmIcons.Outlined.Add, contentDescription = stringResource(R.string.book_tts_http_add))
            }
            if (httpSources.isNotEmpty()) {
                Box {
                    IconButton(onClick = { showOverflow = true }) {
                        Icon(XmIcons.Outlined.MoreHoriz, contentDescription = stringResource(R.string.book_tts_http_more))
                    }
                    val menuCount = if (hasLinkedSources) 3 else 2
                    var menuIdx = 0
                    XmMenu(expanded = showOverflow, onDismissRequest = { showOverflow = false }) {
                        if (hasLinkedSources) {
                            XmMenuItem(
                                text = stringResource(R.string.book_tts_http_refresh_all),
                                icon = XmIcons.Outlined.Refresh,
                                index = menuIdx++,
                                count = menuCount,
                                onClick = {
                                    showOverflow = false
                                    refreshAllLinked()
                                },
                            )
                        }
                        XmMenuItem(
                            text = stringResource(R.string.book_tts_http_export_all),
                            icon = XmIcons.Outlined.ContentPaste,
                            index = menuIdx++,
                            count = menuCount,
                            onClick = {
                                showOverflow = false
                                val json = bookManager.httpTtsStore.exportJson(httpSources)
                                val cm = context.getSystemService(ClipboardManager::class.java)
                                cm?.setPrimaryClip(ClipData.newPlainText("httpTTS", json))
                                scope.launch {
                                    snackbar?.showSnackbar(resources.getString(R.string.book_tts_export_copied))
                                }
                            },
                        )
                        XmMenuItem(
                            text = stringResource(R.string.book_tts_http_clear_all),
                            icon = XmIcons.Outlined.Delete,
                            index = menuIdx,
                            count = menuCount,
                            onClick = {
                                showOverflow = false
                                showClearConfirm = true
                            },
                        )
                    }
                }
            }
        },
    ) {
        Box(Modifier.fillMaxSize()) {
            BookTtsManagerBody(
                bookManager = bookManager,
                readAloud = readAloud,
                showAddSheet = showAddSheet,
                onDismissAddSheet = { showAddSheet = false },
                onRequestAddSheet = { showAddSheet = true },
                inSheet = false,
                batch = batch,
                search = search,
                onOpenVoicePool = onOpenVoicePool,
            )
            SelectionToolbar(batch.active) {
                ToolbarAction(R.string.batch_copy, XmIcons.Outlined.ContentPaste, chosen.isNotEmpty()) {
                    val cm = context.getSystemService(ClipboardManager::class.java)
                    cm?.setPrimaryClip(ClipData.newPlainText("httpTTS", bookManager.httpTtsStore.exportJson(chosen)))
                    batch.close()
                    scope.launch { snackbar?.showSnackbar(resources.getString(R.string.book_tts_export_copied)) }
                }
                ToolbarAction(R.string.book_sources_delete, XmIcons.Outlined.Delete, chosen.isNotEmpty()) { deleting = chosen }
            }
        }
    }
    deleting?.let { targets ->
        val used = bookManager.multiRoleStore.countHttpSourceUsage(targets.mapTo(hashSetOf()) { it.id }).isUsed
        val summary = buildString {
            append(batchNames(targets.map { it.name }))
            if (used) {
                append("\n\n")
                append(resources.getString(R.string.batch_delete_voices_used_hint))
            }
        }
        BatchConfirmation(stringResource(R.string.batch_delete_voices, targets.size), summary,
            stringResource(R.string.book_sources_delete), onDismiss = { deleting = null }) {
            deleting = null
            batch.close()
            scope.applyLocalBatch(snackbar, resources.getString(R.string.library_action_failed),
                onSuccess = { readAloud.onHttpTtsChanged() },
            ) { bookManager.removeHttpTts(targets.mapTo(hashSetOf()) { it.id }) }
        }
    }

    if (showClearConfirm) {
        val hasUsedRoles = bookManager.multiRoleStore
            .countHttpSourceUsage(httpSources.mapTo(hashSetOf()) { it.id })
            .isUsed
        ClearAllHttpTtsDialog(
            count = httpSources.size,
            hasUsedRoles = hasUsedRoles,
            onConfirm = {
                bookManager.clearHttpTts()
                readAloud.onHttpTtsChanged()
                showClearConfirm = false
            },
            onDismiss = { showClearConfirm = false },
        )
    }
}

/**
 * Floating modal bottom sheet for switching read-aloud mode and voices inside [NarrationPlayer].
 * Top-level switches cleanly between Single-voice and Multi-role modes, with dedicated slide-in views
 * for Character Cast and the Voice Source Library so HTTP TTS & System engine settings remain accessible
 * even while Multi-role is active.
 */
@Composable
internal fun BookTtsManagerSheet(
    bookManager: BookManager,
    readAloud: BookReadAloudController,
    onDismiss: () -> Unit,
) {
    val httpSources by bookManager.httpTtsSources.collectAsStateWithLifecycle()
    val hasLinkedSources = remember(httpSources) { httpSources.any { it.hasImportUrl() } }
    val aiConfig = bookManager.aiSettings?.config?.collectAsStateWithLifecycle()?.value
    val aiReason = aiRequirementReason(aiConfig)
    val multiRoleActive = aiReason == null && aiConfig?.multiRoleEnabled == true
    val context = LocalContext.current
    val resources = LocalResources.current
    val snackbar = LocalAppSnackbar.current
    val scope = rememberCoroutineScope()

    var showAddSheet by remember { mutableStateOf(false) }
    var showOverflow by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var refreshingAll by remember { mutableStateOf(false) }
    var onHttpTab by remember { mutableStateOf(true) }
    var sheetView by rememberSaveable { mutableStateOf(TtsSheetView.ModeHome) }
    var rememberedSingleTab by rememberSaveable { mutableIntStateOf(-1) }
    var promptAiReason by remember { mutableStateOf<AiRequirementReason?>(null) }
    val motion = MaterialTheme.motionScheme
    val animated = rememberAnimationsEnabled()
    val colors = MaterialTheme.colorScheme
    val palette = rememberSettingsSplicedPalette()

    fun refreshAllLinked() {
        if (refreshingAll || !hasLinkedSources) return
        scope.launch {
            refreshingAll = true
            val res = bookManager.refreshAllHttpTtsUrls()
            refreshingAll = false
            res.onSuccess { outcome ->
                readAloud.onHttpTtsChanged()
                snackbar?.showSnackbar(formatHttpTtsRefreshSnackbar(resources, outcome))
            }.onFailure { err ->
                val detail = err.message?.takeIf { it.isNotBlank() }
                    ?: resources.getString(R.string.book_tts_http_refresh_failed)
                snackbar?.showSnackbar(detail)
            }
        }
    }

    @Composable
    fun HttpHeaderActions() {
        if (hasLinkedSources) {
            IconButton(enabled = !refreshingAll, onClick = ::refreshAllLinked) {
                if (refreshingAll) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Icon(XmIcons.Outlined.Refresh, contentDescription = stringResource(R.string.book_tts_http_refresh_all))
                }
            }
        }
        IconButton(onClick = { showAddSheet = true }) {
            Icon(XmIcons.Outlined.Add, contentDescription = stringResource(R.string.book_tts_http_add))
        }
        if (httpSources.isNotEmpty()) {
            Box {
                IconButton(onClick = { showOverflow = true }) {
                    Icon(XmIcons.Outlined.MoreHoriz, contentDescription = stringResource(R.string.book_tts_http_more))
                }
                val menuCount = if (hasLinkedSources) 3 else 2
                var menuIdx = 0
                XmMenu(expanded = showOverflow, onDismissRequest = { showOverflow = false }) {
                    if (hasLinkedSources) {
                        XmMenuItem(
                            text = stringResource(R.string.book_tts_http_refresh_all),
                            icon = XmIcons.Outlined.Refresh,
                            index = menuIdx++,
                            count = menuCount,
                            onClick = {
                                showOverflow = false
                                refreshAllLinked()
                            },
                        )
                    }
                    XmMenuItem(
                        text = stringResource(R.string.book_tts_http_export_all),
                        icon = XmIcons.Outlined.ContentPaste,
                        index = menuIdx++,
                        count = menuCount,
                        onClick = {
                            showOverflow = false
                            val json = bookManager.httpTtsStore.exportJson(httpSources)
                            val cm = context.getSystemService(ClipboardManager::class.java)
                            cm?.setPrimaryClip(ClipData.newPlainText("httpTTS", json))
                            scope.launch {
                                snackbar?.showSnackbar(resources.getString(R.string.book_tts_export_copied))
                            }
                        },
                    )
                    XmMenuItem(
                        text = stringResource(R.string.book_tts_http_clear_all),
                        icon = XmIcons.Outlined.Delete,
                        index = menuIdx,
                        count = menuCount,
                        onClick = {
                            showOverflow = false
                            showClearConfirm = true
                        },
                    )
                }
            }
        }
    }

    FloatingSheet(
        onDismiss = onDismiss,
        verticalSpacing = 0.dp,
    ) { dismiss ->
        AnimatedContent(
            targetState = sheetView,
            modifier = Modifier.fillMaxWidth(),
            transitionSpec = {
                if (!animated) {
                    (EnterTransition.None togetherWith ExitTransition.None) using
                        SizeTransform(clip = true) { _, _ -> snap() }
                } else {
                    val forward = targetState != TtsSheetView.ModeHome
                    val enter = slideInHorizontally(motion.defaultSpatialSpec()) { width ->
                        if (forward) width / 3 else -width / 4
                    } + fadeIn(motion.defaultEffectsSpec())
                    val exit = slideOutHorizontally(motion.defaultSpatialSpec()) { width ->
                        if (forward) -width / 4 else width / 3
                    } + fadeOut(motion.fastEffectsSpec())
                    (enter togetherWith exit) using
                        SizeTransform(clip = true) { _, _ -> motion.defaultSpatialSpec() }
                }
            },
            label = "bookTtsManagerSheetView",
        ) { currentView ->
            when (currentView) {
                TtsSheetView.CastManager -> {
                    BookCastManagerSheetView(
                        bookManager = bookManager,
                        readAloud = readAloud,
                        onBack = { sheetView = TtsSheetView.ModeHome },
                        onDismiss = dismiss,
                    )
                }
                TtsSheetView.SourceLibrary -> {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 40.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(palette.softSurface)
                                    .quietClickable(role = Role.Button) { sheetView = TtsSheetView.ModeHome },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = XmIcons.Outlined.ArrowBack,
                                    contentDescription = stringResource(R.string.action_back),
                                    modifier = Modifier.size(18.dp),
                                    tint = colors.onSurface,
                                )
                            }
                            Text(
                                text = stringResource(R.string.book_tts_source_library),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            HttpHeaderActions()
                            SheetDismissButton(onClick = dismiss)
                        }
                        BookTtsManagerBody(
                            bookManager = bookManager,
                            readAloud = readAloud,
                            showAddSheet = showAddSheet,
                            onDismissAddSheet = { showAddSheet = false },
                            onRequestAddSheet = { showAddSheet = true },
                            inSheet = true,
                            libraryOnly = true,
                            initialSheetTabOverride = rememberedSingleTab.takeIf { it >= 0 },
                            onSheetTabChanged = { tab ->
                                rememberedSingleTab = tab
                                onHttpTab = tab == 0
                            },
                        )
                    }
                }
                TtsSheetView.ModeHome -> {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        FloatingSheetHeader(
                            title = stringResource(R.string.book_tts_title),
                            onDismiss = dismiss,
                            action = {
                                if (!multiRoleActive && onHttpTab) {
                                    HttpHeaderActions()
                                } else if (multiRoleActive) {
                                    IconButton(onClick = { sheetView = TtsSheetView.SourceLibrary }) {
                                        Icon(
                                            XmIcons.Outlined.Tune,
                                            contentDescription = stringResource(R.string.book_tts_source_library),
                                        )
                                    }
                                }
                            },
                        )

                        SheetPresets(
                            options = listOf(NarrationModeOption.Single, NarrationModeOption.MultiRole),
                            selected = if (multiRoleActive) NarrationModeOption.MultiRole else NarrationModeOption.Single,
                            label = { option ->
                                stringResource(
                                    if (option == NarrationModeOption.Single) R.string.book_tts_mode_single
                                    else R.string.book_tts_mode_multi,
                                )
                            },
                            onSelect = { option ->
                                val wantMulti = option == NarrationModeOption.MultiRole
                                if (wantMulti && aiReason != null) {
                                    promptAiReason = aiReason
                                } else if (wantMulti != multiRoleActive) {
                                    bookManager.aiSettings?.update { it.copy(multiRoleEnabled = wantMulti) }
                                    readAloud.refreshMultiRoleBindings(requeue = true)
                                }
                            },
                        )

                        if (multiRoleActive) {
                            Box(Modifier.fillMaxWidth().height(460.dp)) {
                                MultiRoleSheetTabContent(
                                    bookManager = bookManager,
                                    readAloud = readAloud,
                                    onOpenCastManager = { sheetView = TtsSheetView.CastManager },
                                    showModeSwitchRow = false,
                                    onOpenSourceLibrary = { sheetView = TtsSheetView.SourceLibrary },
                                )
                            }
                        } else {
                            BookTtsManagerBody(
                                bookManager = bookManager,
                                readAloud = readAloud,
                                showAddSheet = showAddSheet,
                                onDismissAddSheet = { showAddSheet = false },
                                onRequestAddSheet = { showAddSheet = true },
                                inSheet = true,
                                libraryOnly = false,
                                initialSheetTabOverride = rememberedSingleTab.takeIf { it >= 0 },
                                onSheetTabChanged = { tab ->
                                    rememberedSingleTab = tab
                                    onHttpTab = tab == 0
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showClearConfirm) {
        val hasUsedRoles = bookManager.multiRoleStore
            .countHttpSourceUsage(httpSources.mapTo(hashSetOf()) { it.id })
            .isUsed
        ClearAllHttpTtsDialog(
            count = httpSources.size,
            hasUsedRoles = hasUsedRoles,
            onConfirm = {
                bookManager.clearHttpTts()
                readAloud.onHttpTtsChanged()
                showClearConfirm = false
            },
            onDismiss = { showClearConfirm = false },
        )
    }

    promptAiReason?.let { reason ->
        AiRequiredDialog(
            reason = reason,
            featureName = stringResource(R.string.ai_multi_role_title),
            onDismiss = { promptAiReason = null },
        )
    }
}

private fun filterVoices(sources: List<HttpTtsSource>, query: String): List<HttpTtsSource> =
    if (query.isBlank()) sources else sources.filter { it.name.contains(query.trim(), ignoreCase = true) }

@Composable
private fun BookTtsManagerBody(
    bookManager: BookManager,
    readAloud: BookReadAloudController,
    showAddSheet: Boolean,
    onDismissAddSheet: () -> Unit,
    onRequestAddSheet: () -> Unit,
    inSheet: Boolean,
    libraryOnly: Boolean = false,
    batch: BatchSelection<Long>? = null,
    search: MutableState<String>? = null,
    initialSheetTabOverride: Int? = null,
    onSheetTabChanged: ((Int) -> Unit)? = null,
    onOpenVoicePool: (() -> Unit)? = null,
) {
    val settings by bookManager.readerSettings.collectAsStateWithLifecycle()
    val httpSources by bookManager.httpTtsSources.collectAsStateWithLifecycle()
    val pool by bookManager.multiRoleStore.voicePool.collectAsStateWithLifecycle()
    val aiConfig = bookManager.aiSettings?.config?.collectAsStateWithLifecycle()?.value
    val aiReason = aiRequirementReason(aiConfig)
    val multiRoleActive = aiReason == null && aiConfig?.multiRoleEnabled == true
    val allowSingleSelect = !libraryOnly && !multiRoleActive
    var promptAiReason by remember { mutableStateOf<AiRequirementReason?>(null) }
    var refreshingSourceId by remember { mutableStateOf<Long?>(null) }
    val context = LocalContext.current
    val resources = LocalResources.current
    val snackbar = LocalAppSnackbar.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val palette = rememberSettingsSplicedPalette()
    val cardBg = if (inSheet) sheetRaisedSurfaceColor() else palette.cardSurface
    val animated = rememberAnimationsEnabled()
    val tabMotion = MaterialTheme.motionScheme.fastSpatialSpec<Float>()

    val defaultInitialTab = when {
        settings.ttsEngineType == TtsEngineType.Http && httpSources.isNotEmpty() -> 0
        else -> 1
    }
    val initialTab = (initialSheetTabOverride ?: defaultInitialTab).coerceIn(0, 1)
    val sheetPager = rememberPagerState(
        initialPage = initialTab,
    ) { 2 }
    LaunchedEffect(sheetPager.currentPage, onSheetTabChanged) {
        onSheetTabChanged?.invoke(sheetPager.currentPage)
    }
    val httpListState = rememberLazyListState()

    var systemEngines by remember { mutableStateOf<List<SystemTtsEngineInfo>>(emptyList()) }
    var systemVoices by remember { mutableStateOf<List<SystemTtsVoiceInfo>>(emptyList()) }
    var showEnginePicker by remember { mutableStateOf(false) }
    var showVoicePicker by remember { mutableStateOf(false) }
    val queryState: MutableState<String> = search ?: rememberSaveable { mutableStateOf("") }
    var httpSearchQuery by queryState

    var showUrlImport by remember { mutableStateOf(false) }
    var showPasteImport by remember { mutableStateOf(false) }
    var editingSource by remember { mutableStateOf<HttpTtsSource?>(null) }
    var configuringSource by remember { mutableStateOf<HttpTtsSource?>(null) }
    var pickingSpeakerSource by remember { mutableStateOf<HttpTtsSource?>(null) }
    var speakerRevision by remember { mutableIntStateOf(0) }
    var creatingNew by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<HttpTtsSource?>(null) }
    var importing by remember { mutableStateOf(false) }
    var testingKey by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        systemEngines = readAloud.querySystemEngines()
    }
    LaunchedEffect(settings.ttsSystemEnginePkg) {
        systemVoices = readAloud.querySystemVoices(settings.ttsSystemEnginePkg)
    }
    LaunchedEffect(httpSources.size) {
        if (httpSources.size < 6 && httpSearchQuery.isNotEmpty()) {
            httpSearchQuery = ""
        }
    }
    DisposableEffect(Unit) {
        onDispose { readAloud.stopPreview() }
    }

    fun switchToHttpTab() {
        if (inSheet && sheetPager.currentPage != 0) {
            scope.launch {
                if (animated) sheetPager.animateScrollToPage(0, animationSpec = tabMotion) else sheetPager.scrollToPage(0)
            }
        }
    }

    fun handleImportSuccess(result: BookSourceImportResult) {
        if (result.totalImported > 0) {
            readAloud.onHttpTtsChanged()
            switchToHttpTab()
        }
        scope.launch {
            val msg = if (result.totalImported > 0) {
                resources.getString(R.string.book_tts_http_import_done, result.totalImported, result.added, result.updated)
            } else {
                resources.getString(R.string.book_tts_http_import_none)
            }
            snackbar?.showSnackbar(msg)
        }
    }

    fun refreshSingleSource(source: HttpTtsSource) {
        if (refreshingSourceId != null || !source.hasImportUrl()) return
        scope.launch {
            refreshingSourceId = source.id
            val res = bookManager.refreshHttpTtsSource(source.id)
            refreshingSourceId = null
            res.onSuccess { outcome ->
                readAloud.onHttpTtsChanged()
                snackbar?.showSnackbar(formatHttpTtsRefreshSnackbar(resources, outcome))
            }.onFailure { err ->
                val detail = err.message?.takeIf { it.isNotBlank() }
                    ?: resources.getString(R.string.book_tts_http_refresh_failed)
                snackbar?.showSnackbar(detail)
            }
        }
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            importing = true
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                        ?: error("Empty file")
                    bookManager.importHttpTtsFromText(text)
                }
            }
            importing = false
            res.onSuccess(::handleImportSuccess).onFailure {
                snackbar?.showSnackbar(resources.getString(R.string.book_sources_import_failed))
            }
        }
    }

    val activeEngineLabel = systemEngines
        .firstOrNull { it.packageName == settings.ttsSystemEnginePkg }
        ?.label
        ?: stringResource(R.string.book_tts_system_default)
    val activeVoiceLabel = systemVoices
        .firstOrNull { it.name == settings.ttsSystemVoiceName }
        ?.displayName
        ?: settings.ttsSystemVoiceName.ifBlank { stringResource(R.string.book_tts_system_voice_default) }

    val activeHttpId = remember(httpSources, settings.ttsHttpSourceId) {
        settings.ttsHttpSourceId?.takeIf { id -> httpSources.any { it.id == id } }
    }
    val isSystemActive = settings.ttsEngineType == TtsEngineType.System || activeHttpId == null
    val filteredHttpSources = remember(httpSources, httpSearchQuery) {
        filterVoices(httpSources, httpSearchQuery)
    }

    LaunchedEffect(inSheet) {
        if (inSheet && settings.ttsEngineType == TtsEngineType.Http && activeHttpId != null) {
            val idx = httpSources.indexOfFirst { it.id == activeHttpId }
            if (idx > 2) {
                httpListState.scrollToItem((idx - 1).coerceAtLeast(0))
            }
        }
    }

    val dockHeight = LocalDockHeight.current
    val showHttpSearch = httpSources.size >= 6

    val systemGroupContent: @Composable () -> Unit = {
        val systemSelected = allowSingleSelect && isSystemActive
        Column(verticalArrangement = Arrangement.spacedBy(2.5.dp)) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = splicedItemShape(0, 4),
                color = cardBg,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (allowSingleSelect) {
                                Modifier.quietClickable {
                                    bookManager.updateReaderSettings { it.copy(ttsEngineType = TtsEngineType.System) }
                                    bookManager.multiRoleStore.clearForcedNarratorFallback()
                                    readAloud.applySettingsChanged(requeueAudio = true)
                                }
                            } else {
                                Modifier
                            },
                        )
                        .heightIn(min = 58.dp)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SettingsToneBadge(icon = XmIcons.Outlined.Smartphone, tone = SettingsTone.Listen)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.book_tts_engine_system),
                            fontSize = 15.sp,
                            lineHeight = 20.sp,
                            fontWeight = if (systemSelected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (systemSelected) colors.primary else colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = listOf(activeEngineLabel, activeVoiceLabel).joinToString(" · "),
                            fontSize = 12.5.sp,
                            lineHeight = 17.sp,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (testingKey == "sys") {
                        Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        }
                    } else {
                        SettingsPillButton(
                            label = stringResource(R.string.book_tts_preview),
                            neutral = true,
                            enabled = testingKey == null,
                            onClick = {
                                scope.launch {
                                    testingKey = "sys"
                                    val sample = resources.getString(R.string.book_tts_preview_sample)
                                    val r = readAloud.previewSystemTts(
                                        sampleText = sample,
                                        enginePkg = settings.ttsSystemEnginePkg,
                                        voiceName = settings.ttsSystemVoiceName,
                                    )
                                    testingKey = null
                                    if (r.isFailure) {
                                        snackbar?.showSnackbar(resources.getString(R.string.book_tts_preview_failed))
                                    }
                                }
                            },
                        )
                    }
                    if (allowSingleSelect) {
                        SettingsRadioDot(selected = systemSelected)
                    }
                }
            }

            TtsSystemOptionRow(
                shape = splicedItemShape(1, 4),
                cardBg = cardBg,
                icon = XmIcons.Outlined.Tune,
                title = stringResource(R.string.book_tts_system_engine),
                value = activeEngineLabel,
                onClick = { showEnginePicker = true },
            )

            TtsSystemOptionRow(
                shape = splicedItemShape(2, 4),
                cardBg = cardBg,
                icon = XmIcons.Outlined.VolumeUp,
                title = stringResource(R.string.book_tts_system_voice),
                value = activeVoiceLabel,
                onClick = { showVoicePicker = true },
            )

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = splicedItemShape(3, 4),
                color = cardBg,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.book_tts_pitch),
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.onSurface,
                        )
                        Text(
                            text = String.format(Locale.US, "%.1f", settings.ttsPitch),
                            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                            color = colors.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    ReaderSlider(
                        label = stringResource(R.string.book_tts_pitch),
                        value = settings.ttsPitch.coerceIn(0.5f, 2.0f),
                        onValueChange = { raw ->
                            val snapped = (raw * 10f).roundToInt() / 10f
                            bookManager.updateReaderSettings { it.copy(ttsPitch = snapped) }
                        },
                        onValueChangeFinished = { readAloud.applySettingsChanged(requeueAudio = true) },
                        valueRange = 0.5f..2.0f,
                    )
                }
            }
        }
    }

    if (inSheet) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SlidingPagerTabs(
                pager = sheetPager,
                labels = listOf(
                    if (httpSources.isNotEmpty()) stringResource(R.string.book_tts_http_section_count, httpSources.size)
                    else stringResource(R.string.narration_network_voice),
                    stringResource(R.string.book_tts_engine_system),
                ),
            )
            // Both tabs share one viewport so switching pages never changes the sheet anchor.
            val viewport = if (libraryOnly || httpSources.size >= 5) 460.dp else 320.dp
            SettlingPager(
                state = sheetPager,
                modifier = Modifier.fillMaxWidth().height(viewport),
                verticalAlignment = Alignment.Top,
            ) { page ->
                if (page == 0) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        if (showHttpSearch) {
                            XmTextField(
                                value = httpSearchQuery,
                                onValueChange = { httpSearchQuery = it },
                                placeholder = stringResource(R.string.book_tts_http_search),
                                leadingIcon = XmIcons.Outlined.Search,
                                imeAction = ImeAction.Search,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 10.dp),
                            )
                        }
                        LazyColumn(
                            state = httpListState,
                            modifier = Modifier.fillMaxWidth().softPanelEdges(httpListState),
                            contentPadding = PaddingValues(bottom = 4.dp),
                        ) {
                            if (importing) {
                                item(key = "importing") {
                                    Box(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                                    }
                                }
                            }
                            if (httpSources.isEmpty()) {
                                item(key = "http_empty") {
                                    HttpTtsEmptyCard(cardBg = cardBg, onAdd = onRequestAddSheet)
                                }
                            } else if (filteredHttpSources.isEmpty()) {
                                item(key = "http_search_empty") {
                                    HttpTtsSearchEmptyCard(cardBg = cardBg)
                                }
                            } else {
                                itemsIndexed(
                                    items = filteredHttpSources,
                                    key = { _, item -> item.id },
                                ) { index, source ->
                                    val selected = allowSingleSelect && settings.ttsEngineType == TtsEngineType.Http && activeHttpId == source.id
                                    val key = "http:${source.id}"
                                    val activeSpeakerName = remember(source.id, source.speakers, speakerRevision) {
                                        source.activeSpeaker()?.speakerName
                                    }
                                    HttpTtsVoiceRow(
                                        source = source,
                                        activeSpeakerName = activeSpeakerName,
                                        shape = splicedItemShape(index, filteredHttpSources.size),
                                        cardBg = cardBg,
                                        selected = selected,
                                        selectionEnabled = allowSingleSelect,
                                        testing = testingKey == key,
                                        testingBusy = testingKey != null,
                                        refreshing = refreshingSourceId == source.id,
                                        onRefresh = if (source.hasImportUrl()) ({ refreshSingleSource(source) }) else null,
                                        onSelect = {
                                            if (!allowSingleSelect) {
                                                if (source.hasSpeakers()) {
                                                    pickingSpeakerSource = source
                                                } else if (source.hasLoginConfig()) {
                                                    configuringSource = source
                                                }
                                            } else if (selected && source.hasSpeakers()) {
                                                pickingSpeakerSource = source
                                            } else if (selected && source.hasLoginConfig()) {
                                                configuringSource = source
                                            } else {
                                                bookManager.updateReaderSettings {
                                                    it.copy(ttsEngineType = TtsEngineType.Http, ttsHttpSourceId = source.id)
                                                }
                                                bookManager.multiRoleStore.clearForcedNarratorFallback()
                                                readAloud.applySettingsChanged(requeueAudio = true)
                                            }
                                        },
                                        onPreview = {
                                            scope.launch {
                                                testingKey = key
                                                val sample = resources.getString(R.string.book_tts_preview_sample)
                                                val r = readAloud.previewHttpTts(source, sample)
                                                testingKey = null
                                                r.onFailure { err ->
                                                    val msg = err.message?.takeIf { it.isNotBlank() }
                                                        ?: resources.getString(R.string.book_tts_preview_failed)
                                                    snackbar?.showSnackbar(msg)
                                                }
                                            }
                                        },
                                        onPickSpeaker = if (source.hasSpeakers()) ({ pickingSpeakerSource = source }) else null,
                                        onConfigure = if (source.hasLoginConfig()) ({ configuringSource = source }) else null,
                                        onEdit = { editingSource = source },
                                        onCopy = {
                                            val json = bookManager.httpTtsStore.exportJson(listOf(source))
                                            val cm = context.getSystemService(ClipboardManager::class.java)
                                            cm?.setPrimaryClip(ClipData.newPlainText(source.name, json))
                                            scope.launch {
                                                snackbar?.showSnackbar(resources.getString(R.string.book_tts_export_copied))
                                            }
                                        },
                                        onDelete = { deleteTarget = source },
                                        modifier = Modifier.padding(
                                            bottom = if (index < filteredHttpSources.lastIndex) 2.5.dp else 0.dp,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        systemGroupContent()
                    }
                }
            }
        }
    } else {
        val managerList = rememberLazyListState()
        LazyColumn(
            state = managerList,
            modifier = Modifier.fillMaxWidth().softScrollEdges(managerList),
            contentPadding = PaddingValues(
                start = XmLayout.PagePadding,
                end = XmLayout.PagePadding,
                top = 10.dp,
                bottom = dockHeight + if (batch?.active == true) SelectionToolbarSpace else 24.dp,
            ),
        ) {
            if (batch?.active != true) item(key = "mode_and_pool") {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(2.5.dp),
                ) {
                    val hasPoolRow = onOpenVoicePool != null
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = splicedItemShape(0, if (hasPoolRow) 2 else 1),
                        color = cardBg,
                    ) {
                        Box(Modifier.padding(12.dp)) {
                            SheetPresets(
                                options = listOf(NarrationModeOption.Single, NarrationModeOption.MultiRole),
                                selected = if (multiRoleActive) NarrationModeOption.MultiRole else NarrationModeOption.Single,
                                label = { option ->
                                    stringResource(
                                        if (option == NarrationModeOption.Single) R.string.book_tts_mode_single
                                        else R.string.book_tts_mode_multi,
                                    )
                                },
                                onSelect = { option ->
                                    val wantMulti = option == NarrationModeOption.MultiRole
                                    if (wantMulti && aiReason != null) {
                                        promptAiReason = aiReason
                                    } else if (wantMulti != multiRoleActive) {
                                        bookManager.aiSettings?.update { it.copy(multiRoleEnabled = wantMulti) }
                                        readAloud.refreshMultiRoleBindings(requeue = true)
                                    }
                                },
                            )
                        }
                    }
                    if (onOpenVoicePool != null) {
                        SplicedSettingsRow(
                            shape = splicedItemShape(1, 2),
                            title = stringResource(R.string.ai_voice_pool_title),
                            icon = XmIcons.Outlined.RecordVoiceOver,
                            tone = SettingsTone.Book,
                            supporting = voicePoolSummaryText(pool),
                            showChevron = true,
                            onClick = onOpenVoicePool,
                        )
                    }
                }
            }
            if (batch?.active != true) item(key = "sys_header") {
                Text(
                    text = stringResource(R.string.book_tts_engine_system),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(start = 6.dp, top = 2.dp, bottom = 8.dp),
                )
            }
            if (batch?.active != true) item(key = "sys_group") {
                systemGroupContent()
            }

            item(key = "http_header") {
                Text(
                    text = if (httpSources.isEmpty()) {
                        stringResource(R.string.book_tts_http_section)
                    } else {
                        stringResource(R.string.book_tts_http_section_count, httpSources.size)
                    },
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(start = 6.dp, top = 18.dp, bottom = 8.dp),
                )
            }
            if (showHttpSearch && batch?.active != true) {
                item(key = "http_search") {
                    XmTextField(
                        value = httpSearchQuery,
                        onValueChange = { httpSearchQuery = it },
                        placeholder = stringResource(R.string.book_tts_http_search),
                        leadingIcon = XmIcons.Outlined.Search,
                        imeAction = ImeAction.Search,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 10.dp),
                    )
                }
            }
            if (importing) {
                item(key = "importing") {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    }
                }
            }
            if (httpSources.isEmpty()) {
                item(key = "http_empty") {
                    HttpTtsEmptyCard(cardBg = cardBg, onAdd = onRequestAddSheet)
                }
            } else if (filteredHttpSources.isEmpty()) {
                item(key = "http_search_empty") {
                    HttpTtsSearchEmptyCard(cardBg = cardBg)
                }
            } else {
                itemsIndexed(
                    items = filteredHttpSources,
                    key = { _, item -> item.id },
                ) { index, source ->
                    if (batch?.active == true) {
                        val checked = source.id in batch.keys
                        Row(Modifier.fillMaxWidth().padding(bottom = 2.5.dp)
                            .background(cardBg, splicedItemShape(index, filteredHttpSources.size))
                            .batchCheck(checked) { batch.toggle(source.id) }.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(source.name, Modifier.weight(1f))
                            Checkbox(checked, null)
                        }
                        return@itemsIndexed
                    }
                    val selected = allowSingleSelect && settings.ttsEngineType == TtsEngineType.Http && activeHttpId == source.id
                    val key = "http:${source.id}"
                    val activeSpeakerName = remember(source.id, source.speakers, speakerRevision) {
                        source.activeSpeaker()?.speakerName
                    }
                    HttpTtsVoiceRow(
                        source = source,
                        activeSpeakerName = activeSpeakerName,
                        shape = splicedItemShape(index, filteredHttpSources.size),
                        cardBg = cardBg,
                        selected = selected,
                        selectionEnabled = allowSingleSelect,
                        testing = testingKey == key,
                        testingBusy = testingKey != null,
                        refreshing = refreshingSourceId == source.id,
                        onRefresh = if (source.hasImportUrl()) ({ refreshSingleSource(source) }) else null,
                        onSelect = {
                            if (!allowSingleSelect) {
                                if (source.hasSpeakers()) {
                                    pickingSpeakerSource = source
                                } else if (source.hasLoginConfig()) {
                                    configuringSource = source
                                }
                            } else if (selected && source.hasSpeakers()) {
                                pickingSpeakerSource = source
                            } else if (selected && source.hasLoginConfig()) {
                                configuringSource = source
                            } else {
                                bookManager.updateReaderSettings {
                                    it.copy(ttsEngineType = TtsEngineType.Http, ttsHttpSourceId = source.id)
                                }
                                bookManager.multiRoleStore.clearForcedNarratorFallback()
                                readAloud.applySettingsChanged(requeueAudio = true)
                            }
                        },
                        onPreview = {
                            scope.launch {
                                testingKey = key
                                val sample = resources.getString(R.string.book_tts_preview_sample)
                                val r = readAloud.previewHttpTts(source, sample)
                                testingKey = null
                                r.onFailure { err ->
                                    val msg = err.message?.takeIf { it.isNotBlank() }
                                        ?: resources.getString(R.string.book_tts_preview_failed)
                                    snackbar?.showSnackbar(msg)
                                }
                            }
                        },
                        onPickSpeaker = if (source.hasSpeakers()) ({ pickingSpeakerSource = source }) else null,
                        onConfigure = if (source.hasLoginConfig()) ({ configuringSource = source }) else null,
                        onEdit = { editingSource = source },
                        onCopy = {
                            val json = bookManager.httpTtsStore.exportJson(listOf(source))
                            val cm = context.getSystemService(ClipboardManager::class.java)
                            cm?.setPrimaryClip(ClipData.newPlainText(source.name, json))
                            scope.launch {
                                snackbar?.showSnackbar(resources.getString(R.string.book_tts_export_copied))
                            }
                        },
                        onDelete = { deleteTarget = source },
                        modifier = Modifier.padding(
                            bottom = if (index < filteredHttpSources.lastIndex) 2.5.dp else 0.dp,
                        ),
                    )
                }
            }
        }
    }

    // Add HTTP TTS 2x2 action sheet
    if (showAddSheet) {
        AddHttpTtsActionSheet(
            onNew = {
                onDismissAddSheet()
                creatingNew = true
            },
            onFileImport = {
                onDismissAddSheet()
                filePicker.launch(arrayOf("application/json", "text/*", "*/*"))
            },
            onUrlImport = {
                onDismissAddSheet()
                showUrlImport = true
            },
            onPasteImport = {
                onDismissAddSheet()
                showPasteImport = true
            },
            onDismiss = onDismissAddSheet,
        )
    }

    // System Engine picker dialog
    if (showEnginePicker) {
        val options = listOf(SystemTtsEngineInfo("", stringResource(R.string.book_tts_system_default))) + systemEngines
        SettingsChoiceDialog(
            title = stringResource(R.string.book_tts_system_engine),
            options = options.map { eng ->
                SettingsChoiceOption(
                    value = eng.packageName,
                    label = eng.label,
                )
            },
            selected = settings.ttsSystemEnginePkg,
            onSelect = { pkg ->
                bookManager.updateReaderSettings {
                    it.copy(
                        ttsEngineType = if (multiRoleActive) it.ttsEngineType else TtsEngineType.System,
                        ttsSystemEnginePkg = pkg,
                        ttsSystemVoiceName = "",
                    )
                }
                if (multiRoleActive) {
                    readAloud.refreshMultiRoleBindings(requeue = true)
                } else {
                    bookManager.multiRoleStore.clearForcedNarratorFallback()
                    readAloud.applySettingsChanged(requeueAudio = true)
                }
            },
            onDismiss = { showEnginePicker = false },
        )
    }

    // System Voice picker dialog (unified XmAlertDialog to prevent nested bottom sheet issues)
    if (showVoicePicker) {
        SystemVoicePickerDialog(
            voices = systemVoices,
            selectedVoiceName = settings.ttsSystemVoiceName,
            onSelect = { name ->
                bookManager.updateReaderSettings {
                    it.copy(
                        ttsEngineType = if (multiRoleActive) it.ttsEngineType else TtsEngineType.System,
                        ttsSystemVoiceName = name,
                    )
                }
                if (multiRoleActive) {
                    readAloud.refreshMultiRoleBindings(requeue = true)
                } else {
                    bookManager.multiRoleStore.clearForcedNarratorFallback()
                    readAloud.applySettingsChanged(requeueAudio = true)
                }
                showVoicePicker = false
            },
            onDismiss = { showVoicePicker = false },
        )
    }

    // HTTP TTS native speaker catalog picker (`speakersJson` / `emotionsJson`)
    pickingSpeakerSource?.let { target ->
        HttpTtsSpeakerPickerDialog(
            source = target,
            onPreviewSpeaker = { speaker ->
                val sample = resources.getString(R.string.book_tts_preview_sample)
                val r = readAloud.previewHttpTts(target, sample, speaker = speaker)
                r.onFailure { err ->
                    val msg = err.message?.takeIf { it.isNotBlank() }
                        ?: resources.getString(R.string.book_tts_preview_failed)
                    snackbar?.showSnackbar(msg)
                }
            },
            onSelectSpeaker = { speaker ->
                SourceStateStore.setSelectedToneId(target.getKey(), speaker.toneID)
                speakerRevision++
                if (!multiRoleActive) {
                    bookManager.updateReaderSettings {
                        it.copy(ttsEngineType = TtsEngineType.Http, ttsHttpSourceId = target.id)
                    }
                    bookManager.multiRoleStore.clearForcedNarratorFallback()
                    readAloud.applySettingsChanged(requeueAudio = true)
                } else {
                    readAloud.refreshMultiRoleBindings(requeue = true)
                }
                pickingSpeakerSource = null
            },
            onSelectEmotion = { tag ->
                SourceStateStore.setSelectedEmotionTag(target.getKey(), tag)
                speakerRevision++
                if (bookManager.readerSettings.value.ttsEngineType == TtsEngineType.Http && activeHttpId == target.id) {
                    readAloud.applySettingsChanged(requeueAudio = true)
                }
            },
            onDismiss = { pickingSpeakerSource = null },
        )
    }

    // HTTP TTS loginUi voice & config dialog
    configuringSource?.let { target ->
        HttpTtsLoginUiDialog(
            source = target,
            onPreview = {
                val sample = resources.getString(R.string.book_tts_preview_sample)
                val r = readAloud.previewHttpTts(target, sample)
                r.onFailure { err ->
                    val msg = err.message?.takeIf { it.isNotBlank() }
                        ?: resources.getString(R.string.book_tts_preview_failed)
                    snackbar?.showSnackbar(msg)
                }
            },
            onConfigChanged = { selectThis ->
                if (selectThis) {
                    bookManager.updateReaderSettings {
                        it.copy(ttsEngineType = TtsEngineType.Http, ttsHttpSourceId = target.id)
                    }
                    bookManager.multiRoleStore.clearForcedNarratorFallback()
                }
                if (selectThis || (bookManager.readerSettings.value.ttsEngineType == TtsEngineType.Http && activeHttpId == target.id)) {
                    readAloud.applySettingsChanged(requeueAudio = true)
                }
            },
            onDismiss = { configuringSource = null },
        )
    }

    // Import from URL dialog
    if (showUrlImport) {
        var urlText by remember { mutableStateOf("") }
        XmAlertDialog(
            onDismissRequest = { showUrlImport = false },
            title = { Text(stringResource(R.string.book_sources_import_url)) },
            text = {
                XmTextField(
                    value = urlText,
                    onValueChange = { urlText = it },
                    placeholder = stringResource(R.string.book_tts_http_import_url_hint),
                    keyboardType = KeyboardType.Uri,
                    autoCorrect = false,
                    imeAction = ImeAction.Done,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                SettingsPillButton(
                    label = stringResource(R.string.book_tts_import),
                    primary = true,
                    enabled = urlText.isNotBlank(),
                    onClick = {
                        val url = urlText.trim()
                        showUrlImport = false
                        scope.launch {
                            importing = true
                            val res = bookManager.importHttpTtsFromUrl(url)
                            importing = false
                            res.onSuccess(::handleImportSuccess).onFailure {
                                snackbar?.showSnackbar(resources.getString(R.string.book_sources_import_failed))
                            }
                        }
                    },
                )
            },
            dismissButton = {
                SettingsPillButton(
                    label = stringResource(R.string.action_cancel),
                    onClick = { showUrlImport = false },
                )
            },
        )
    }

    // Import from pasted JSON dialog
    if (showPasteImport) {
        var pasteText by remember { mutableStateOf("") }
        XmAlertDialog(
            onDismissRequest = { showPasteImport = false },
            title = { Text(stringResource(R.string.book_sources_import_paste)) },
            text = {
                XmTextField(
                    value = pasteText,
                    onValueChange = { pasteText = it },
                    placeholder = stringResource(R.string.book_tts_http_import_paste_hint),
                    minLines = 4,
                    maxLines = 8,
                    autoCorrect = false,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                SettingsPillButton(
                    label = stringResource(R.string.book_tts_import),
                    primary = true,
                    enabled = pasteText.isNotBlank(),
                    onClick = {
                        val raw = pasteText
                        showPasteImport = false
                        scope.launch {
                            importing = true
                            val res = withContext(Dispatchers.IO) {
                                runCatching { bookManager.importHttpTtsFromText(raw) }
                            }
                            importing = false
                            res.onSuccess(::handleImportSuccess).onFailure {
                                snackbar?.showSnackbar(resources.getString(R.string.book_sources_import_failed))
                            }
                        }
                    },
                )
            },
            dismissButton = {
                SettingsPillButton(
                    label = stringResource(R.string.action_cancel),
                    onClick = { showPasteImport = false },
                )
            },
        )
    }

    // Manual Create / Edit HTTP TTS source sheet
    if (creatingNew || editingSource != null) {
        val existing = editingSource
        HttpTtsEditorSheet(
            initial = existing,
            onCopyJson = if (existing != null) {
                {
                    val json = bookManager.httpTtsStore.exportJson(listOf(existing))
                    val cm = context.getSystemService(ClipboardManager::class.java)
                    cm?.setPrimaryClip(ClipData.newPlainText(existing.name, json))
                    scope.launch { snackbar?.showSnackbar(resources.getString(R.string.book_tts_export_copied)) }
                }
            } else {
                null
            },
            onPreview = { draft ->
                val sample = resources.getString(R.string.book_tts_preview_sample)
                val r = readAloud.previewHttpTts(draft, sample)
                r.onFailure { err ->
                    val msg = err.message?.takeIf { it.isNotBlank() }
                        ?: resources.getString(R.string.book_tts_preview_failed)
                    snackbar?.showSnackbar(msg)
                }
            },
            onSave = { updated ->
                bookManager.saveHttpTts(updated)
                readAloud.onHttpTtsChanged()
                switchToHttpTab()
                creatingNew = false
                editingSource = null
            },
            onDismiss = {
                creatingNew = false
                editingSource = null
            },
        )
    }

    // Delete confirmation
    deleteTarget?.let { target ->
        val used = bookManager.multiRoleStore.countHttpSourceUsage(setOf(target.id)).isUsed
        XmAlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.book_sources_delete)) },
            text = {
                Text(
                    stringResource(
                        if (used) R.string.book_tts_http_delete_used_confirm
                        else R.string.book_tts_http_delete_confirm,
                        target.name,
                    ),
                )
            },
            confirmButton = {
                SettingsPillButton(
                    label = stringResource(R.string.book_sources_delete),
                    danger = true,
                    onClick = {
                        bookManager.removeHttpTts(target.id)
                        readAloud.onHttpTtsChanged()
                        deleteTarget = null
                    },
                )
            },
            dismissButton = {
                SettingsPillButton(
                    label = stringResource(R.string.action_cancel),
                    onClick = { deleteTarget = null },
                )
            },
        )
    }

    promptAiReason?.let { reason ->
        AiRequiredDialog(
            reason = reason,
            featureName = stringResource(R.string.ai_multi_role_title),
            onDismiss = { promptAiReason = null },
        )
    }
}

@Composable
private fun TtsSystemOptionRow(
    shape: Shape,
    cardBg: Color,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    value: String,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        color = cardBg,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .quietClickable(role = Role.Button, onClick = onClick)
                .heightIn(min = 56.dp)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SettingsToneBadge(icon = icon, tone = SettingsTone.Neutral)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Medium,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = value,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = XmIcons.Outlined.ChevronRight,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = scheme.onSurfaceVariant.copy(alpha = 0.72f),
            )
        }
    }
}

@Composable
private fun HttpTtsVoiceRow(
    source: HttpTtsSource,
    activeSpeakerName: String?,
    shape: Shape,
    cardBg: Color,
    selected: Boolean,
    selectionEnabled: Boolean = true,
    testing: Boolean,
    testingBusy: Boolean,
    refreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    onSelect: () -> Unit,
    onPreview: () -> Unit,
    onPickSpeaker: (() -> Unit)?,
    onConfigure: (() -> Unit)?,
    onEdit: () -> Unit,
    onCopy: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val palette = rememberSettingsSplicedPalette()
    var showMenu by remember { mutableStateOf(false) }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = cardBg,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (selectionEnabled) {
                        Modifier.quietSelectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
                    } else if (onPickSpeaker != null || onConfigure != null) {
                        Modifier.quietClickable(role = Role.Button, onClick = onSelect)
                    } else {
                        Modifier
                    },
                )
                .heightIn(min = 56.dp)
                .padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (selectionEnabled) {
                SettingsRadioDot(selected = selected)
                Spacer(Modifier.width(2.dp))
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = source.name,
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (selected) scheme.primary else scheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!activeSpeakerName.isNullOrBlank()) {
                    Text(
                        text = stringResource(R.string.book_tts_http_speaker_summary, activeSpeakerName),
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val actionBg = animateUiColor(if (selected) scheme.primaryContainer else palette.softSurface, "ttsActBg")
            val actionFg = animateUiColor(if (selected) scheme.onPrimaryContainer else scheme.onSurfaceVariant, "ttsActFg")
            if (onPickSpeaker != null) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(actionBg)
                        .quietClickable(role = Role.Button, onClick = onPickSpeaker),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = XmIcons.Outlined.RecordVoiceOver,
                        contentDescription = stringResource(R.string.book_tts_http_pick_speaker),
                        modifier = Modifier.size(18.dp),
                        tint = actionFg,
                    )
                }
            }
            if (onConfigure != null) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(actionBg)
                        .quietClickable(role = Role.Button, onClick = onConfigure),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = XmIcons.Outlined.Tune,
                        contentDescription = stringResource(R.string.book_tts_http_config),
                        modifier = Modifier.size(18.dp),
                        tint = actionFg,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(actionBg)
                    .quietClickable(enabled = !testingBusy, role = Role.Button, onClick = onPreview),
                contentAlignment = Alignment.Center,
            ) {
                if (testing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = if (selected) scheme.onPrimaryContainer else scheme.primary,
                    )
                } else {
                    Icon(
                        imageVector = XmIcons.Outlined.PlayArrow,
                        contentDescription = stringResource(R.string.book_tts_preview),
                        modifier = Modifier.size(18.dp),
                        tint = if (selected) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                    )
                }
            }
            Box {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .quietClickable(enabled = !refreshing, role = Role.Button) { showMenu = true },
                    contentAlignment = Alignment.Center,
                ) {
                    if (refreshing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = scheme.primary,
                        )
                    } else {
                        Icon(
                            imageVector = XmIcons.Outlined.MoreHoriz,
                            contentDescription = stringResource(R.string.book_tts_http_more),
                            modifier = Modifier.size(20.dp),
                            tint = scheme.onSurfaceVariant,
                        )
                    }
                }
                val menuCount = 3 + (if (onRefresh != null) 1 else 0) + (if (onPickSpeaker != null) 1 else 0) + (if (onConfigure != null) 1 else 0)
                var menuIdx = 0
                XmMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                    if (onRefresh != null) {
                        XmMenuItem(
                            text = stringResource(R.string.book_tts_http_refresh),
                            icon = XmIcons.Outlined.Refresh,
                            index = menuIdx++,
                            count = menuCount,
                            onClick = {
                                showMenu = false
                                onRefresh()
                            },
                        )
                    }
                    if (onPickSpeaker != null) {
                        XmMenuItem(
                            text = stringResource(R.string.book_tts_http_pick_speaker),
                            icon = XmIcons.Outlined.RecordVoiceOver,
                            index = menuIdx++,
                            count = menuCount,
                            onClick = {
                                showMenu = false
                                onPickSpeaker()
                            },
                        )
                    }
                    if (onConfigure != null) {
                        XmMenuItem(
                            text = stringResource(R.string.book_tts_http_config),
                            icon = XmIcons.Outlined.Tune,
                            index = menuIdx++,
                            count = menuCount,
                            onClick = {
                                showMenu = false
                                onConfigure()
                            },
                        )
                    }
                    XmMenuItem(
                        text = stringResource(R.string.book_tts_http_edit),
                        icon = XmIcons.Outlined.Edit,
                        index = menuIdx++,
                        count = menuCount,
                        onClick = {
                            showMenu = false
                            onEdit()
                        },
                    )
                    XmMenuItem(
                        text = stringResource(R.string.book_tts_http_copy_config),
                        icon = XmIcons.Outlined.ContentPaste,
                        index = menuIdx++,
                        count = menuCount,
                        onClick = {
                            showMenu = false
                            onCopy()
                        },
                    )
                    XmMenuItem(
                        text = stringResource(R.string.book_sources_delete),
                        icon = XmIcons.Outlined.Delete,
                        index = menuIdx,
                        count = menuCount,
                        onClick = {
                            showMenu = false
                            onDelete()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun AddHttpTtsActionSheet(
    onNew: () -> Unit,
    onFileImport: () -> Unit,
    onUrlImport: () -> Unit,
    onPasteImport: () -> Unit,
    onDismiss: () -> Unit,
) {
    XmAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.book_tts_http_add)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    BookActionTile(
                        icon = XmIcons.Outlined.Edit,
                        label = stringResource(R.string.book_tts_http_new),
                        onClick = onNew,
                        modifier = Modifier.weight(1f),
                    )
                    BookActionTile(
                        icon = XmIcons.Outlined.FileOpen,
                        label = stringResource(R.string.book_sources_import_file),
                        onClick = onFileImport,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    BookActionTile(
                        icon = XmIcons.Outlined.Link,
                        label = stringResource(R.string.book_sources_import_url),
                        onClick = onUrlImport,
                        modifier = Modifier.weight(1f),
                    )
                    BookActionTile(
                        icon = XmIcons.Outlined.ContentPaste,
                        label = stringResource(R.string.book_sources_import_paste),
                        onClick = onPasteImport,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        },
        confirmButton = {
            SettingsPillButton(
                label = stringResource(R.string.action_cancel),
                onClick = onDismiss,
            )
        },
    )
}

@Composable
private fun HttpTtsSpeakerPickerDialog(
    source: HttpTtsSource,
    onPreviewSpeaker: suspend (HttpTtsSpeaker) -> Unit,
    onSelectSpeaker: (HttpTtsSpeaker) -> Unit,
    onSelectEmotion: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val palette = rememberSettingsSplicedPalette()
    val scope = rememberCoroutineScope()

    val speakers = source.speakers
    val groups = remember(speakers) {
        speakers.mapNotNull { it.groupName?.takeIf { g -> g.isNotBlank() } }.distinct()
    }
    var selectedGroup by remember(source.id) { mutableStateOf<String?>(null) }
    var query by remember(source.id) { mutableStateOf("") }
    var testingToneId by remember(source.id) { mutableStateOf<String?>(null) }
    var selectedEmotion by remember(source.id) {
        mutableStateOf(SourceStateStore.getSelectedEmotionTag(source.getKey()))
    }

    val activeToneId = remember(source.id, speakers) { source.activeSpeaker()?.toneID }
    val filtered = remember(speakers, selectedGroup, query) {
        val q = query.trim()
        speakers.filter { sp ->
            val groupMatch = selectedGroup == null || sp.groupName == selectedGroup
            val textMatch = q.isEmpty() ||
                sp.speakerName.contains(q, ignoreCase = true) ||
                sp.toneID.contains(q, ignoreCase = true) ||
                sp.groupName.orEmpty().contains(q, ignoreCase = true) ||
                sp.tags.any { it.contains(q, ignoreCase = true) }
            groupMatch && textMatch
        }
    }

    XmAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(source.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (speakers.size > 6) {
                    XmTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = stringResource(R.string.book_tts_http_search),
                        leadingIcon = XmIcons.Outlined.Search,
                        imeAction = ImeAction.Search,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (groups.size > 1) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        SpeakerFilterChip(
                            label = stringResource(R.string.book_tts_http_speaker_all),
                            selected = selectedGroup == null,
                            onClick = { selectedGroup = null },
                        )
                        groups.forEach { grp ->
                            SpeakerFilterChip(
                                label = grp,
                                selected = selectedGroup == grp,
                                onClick = { selectedGroup = grp },
                            )
                        }
                    }
                }
                if (source.emotions.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        SpeakerFilterChip(
                            label = stringResource(R.string.book_tts_http_emotion_default),
                            selected = selectedEmotion.isNullOrBlank(),
                            onClick = {
                                selectedEmotion = null
                                onSelectEmotion(null)
                            },
                        )
                        source.emotions.forEach { emo ->
                            SpeakerFilterChip(
                                label = emo.emotionName,
                                selected = selectedEmotion == emo.emotionTag,
                                onClick = {
                                    selectedEmotion = emo.emotionTag
                                    onSelectEmotion(emo.emotionTag)
                                },
                            )
                        }
                    }
                }
                val edgeState = rememberLazyListState()
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp).softPanelEdges(edgeState), state = edgeState,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    contentPadding = PaddingValues(vertical = 2.dp),
                ) {
                    if (filtered.isEmpty()) {
                        item(key = "__speaker_empty__") {
                            Text(
                                text = stringResource(R.string.book_tts_http_search_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = scheme.onSurfaceVariant,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    } else {
                        itemsIndexed(
                            items = filtered,
                            key = { idx, sp -> "sp:$idx:${sp.toneID}" },
                        ) { _, sp ->
                            val isSelected = sp.toneID == activeToneId
                            val isTesting = testingToneId == sp.toneID
                            val meta = buildList {
                                sp.groupName?.takeIf { it.isNotBlank() }?.let(::add)
                                addAll(sp.tags)
                            }.distinct().joinToString(" · ")
                            val rowBg = if (isSelected) {
                                scheme.primaryContainer.copy(alpha = 0.55f)
                            } else {
                                palette.cardSurface
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(rowBg)
                                    .quietSelectable(
                                        selected = isSelected,
                                        role = Role.RadioButton,
                                        onClick = { onSelectSpeaker(sp) },
                                    )
                                    .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                SettingsRadioDot(selected = isSelected)
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = sp.speakerName,
                                        fontSize = 14.5.sp,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (isSelected) scheme.primary else scheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (meta.isNotBlank()) {
                                        Text(
                                            text = meta,
                                            fontSize = 12.sp,
                                            color = scheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                val previewBg = animateUiColor(
                                    if (isSelected) scheme.primaryContainer else palette.softSurface,
                                    "ttsSpeakerPreviewBg",
                                )
                                Box(
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .background(previewBg)
                                        .quietClickable(enabled = testingToneId == null, role = Role.Button) {
                                            scope.launch {
                                                testingToneId = sp.toneID
                                                onPreviewSpeaker(sp)
                                                testingToneId = null
                                            }
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (isTesting) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(15.dp),
                                            strokeWidth = 2.dp,
                                            color = scheme.primary,
                                        )
                                    } else {
                                        Icon(
                                            imageVector = XmIcons.Outlined.PlayArrow,
                                            contentDescription = stringResource(R.string.book_tts_preview),
                                            modifier = Modifier.size(17.dp),
                                            tint = if (isSelected) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            SettingsPillButton(
                label = stringResource(R.string.action_cancel),
                onClick = onDismiss,
            )
        },
    )
}

@Composable
private fun SpeakerFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val palette = rememberSettingsSplicedPalette()
    Surface(
        shape = CircleShape,
        color = if (selected) scheme.primary else palette.cardSurface,
        contentColor = if (selected) scheme.onPrimary else scheme.onSurfaceVariant,
        modifier = Modifier.quietSelectable(selected = selected, role = Role.Tab, onClick = onClick),
    ) {
        Text(
            text = label,
            fontSize = 12.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SystemVoicePickerDialog(
    voices: List<SystemTtsVoiceInfo>,
    selectedVoiceName: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var query by remember { mutableStateOf("") }
    val filtered = remember(voices, query) {
        val q = query.trim()
        if (q.isEmpty()) voices
        else voices.filter {
            it.displayName.contains(q, ignoreCase = true) || it.localeTag.contains(q, ignoreCase = true)
        }
    }

    XmAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.book_tts_system_voice)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (voices.size > 6) {
                    XmTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = stringResource(R.string.book_tts_search_voice),
                        leadingIcon = XmIcons.Outlined.Search,
                        imeAction = ImeAction.Search,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                val edgeState = rememberLazyListState()
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp).softPanelEdges(edgeState), state = edgeState,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    contentPadding = PaddingValues(vertical = 2.dp),
                ) {
                    if (query.isBlank()) {
                        item(key = "__default_voice__") {
                            SettingsChoiceRow(
                                label = stringResource(R.string.book_tts_system_voice_default),
                                selected = selectedVoiceName.isBlank(),
                                onClick = { onSelect("") },
                            )
                        }
                    }
                    if (filtered.isEmpty()) {
                        item(key = "__no_voices__") {
                            Text(
                                text = stringResource(R.string.book_tts_system_voice_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    } else {
                        itemsIndexed(
                            items = filtered,
                            key = { idx, voice -> "voice:$idx:${voice.name}" },
                        ) { _, voice ->
                            SettingsChoiceRow(
                                label = voice.displayName,
                                supporting = voice.localeTag.takeIf { it.isNotBlank() },
                                selected = selectedVoiceName == voice.name,
                                onClick = { onSelect(voice.name) },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            SettingsPillButton(
                label = stringResource(R.string.action_cancel),
                onClick = onDismiss,
            )
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HttpTtsLoginUiDialog(
    source: HttpTtsSource,
    onPreview: suspend () -> Unit,
    onConfigChanged: (selectThis: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val palette = rememberSettingsSplicedPalette()
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()

    var loading by remember(source.id) { mutableStateOf(true) }
    var busy by remember(source.id) { mutableStateOf(false) }
    var rows by remember(source.id) { mutableStateOf<List<LoginUiRow>>(emptyList()) }
    var values by remember(source.id) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var statusMessage by remember(source.id) { mutableStateOf<String?>(null) }
    var statusError by remember(source.id) { mutableStateOf(false) }
    var hasDirtyAction by remember(source.id) { mutableStateOf(false) }

    suspend fun reloadForm(keepStatus: Boolean = false) {
        val res = HttpTtsLoginUiEngine.loadForm(source)
        res.onSuccess { form ->
            rows = form.rows
            values = form.values
            if (!keepStatus && !form.toastMessage.isNullOrBlank()) {
                statusMessage = form.toastMessage
                statusError = false
            }
        }.onFailure { err ->
            statusMessage = err.message?.takeIf { it.isNotBlank() }
                ?: resources.getString(R.string.book_tts_http_config_failed)
            statusError = true
        }
        loading = false
    }

    LaunchedEffect(source.id) {
        loading = true
        reloadForm(keepStatus = false)
    }

    fun triggerRowAction(row: LoginUiRow, updatedValues: Map<String, String>) {
        if (busy) return
        scope.launch {
            busy = true
            val outcome = HttpTtsLoginUiEngine.runRowAction(source, row, updatedValues)
            if (outcome.ok) {
                hasDirtyAction = true
                if (!outcome.toastMessage.isNullOrBlank()) {
                    statusMessage = outcome.toastMessage
                    statusError = false
                }
                reloadForm(keepStatus = !outcome.toastMessage.isNullOrBlank())
                onConfigChanged(false)
            } else {
                statusMessage = outcome.toastMessage ?: outcome.errorMessage
                    ?: resources.getString(R.string.book_tts_http_config_failed)
                statusError = true
            }
            busy = false
        }
    }

    val groupedBlocks = remember(rows) { groupLoginUiBlocks(rows) }

    XmAlertDialog(
        onDismissRequest = {
            if (hasDirtyAction) onConfigChanged(false)
            onDismiss()
        },
        title = { Text(source.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (!statusMessage.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (statusError) palette.dangerSoft else scheme.primaryContainer.copy(alpha = 0.6f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = statusMessage.orEmpty(),
                            fontSize = 12.5.sp,
                            lineHeight = 17.sp,
                            color = if (statusError) scheme.error else scheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }
                if (loading) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    }
                } else if (rows.isEmpty()) {
                    Text(
                        text = stringResource(R.string.book_tts_http_config_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 380.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        groupedBlocks.forEach { block ->
                            when (block) {
                                is LoginUiBlock.ButtonGroup -> {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        block.items.forEach { (row, weight) ->
                                            Surface(
                                                modifier = Modifier
                                                    .weight(weight)
                                                    .heightIn(min = 40.dp)
                                                    .quietClickable(enabled = !busy, role = Role.Button) {
                                                        triggerRowAction(row, values)
                                                    },
                                                shape = RoundedCornerShape(12.dp),
                                                color = palette.cardSurface,
                                                contentColor = scheme.onSurface,
                                            ) {
                                                Box(
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    Text(
                                                        text = row.label,
                                                        fontSize = 13.sp,
                                                        lineHeight = 17.sp,
                                                        fontWeight = FontWeight.Medium,
                                                        textAlign = TextAlign.Center,
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                                is LoginUiBlock.Single -> {
                                    val row = block.row
                                    when (row.type) {
                                        "select" -> {
                                            val current = values[row.name] ?: row.defaultValue ?: row.chars.firstOrNull().orEmpty()
                                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Text(
                                                    text = row.label,
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = scheme.onSurfaceVariant,
                                                )
                                                FlowRow(
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                                ) {
                                                    row.chars.forEach { option ->
                                                        val active = current == option
                                                        Surface(
                                                            shape = CircleShape,
                                                            color = if (active) scheme.primary else palette.cardSurface,
                                                            contentColor = if (active) scheme.onPrimary else scheme.onSurface,
                                                            modifier = Modifier.quietSelectable(
                                                                selected = active,
                                                                enabled = !busy,
                                                                role = Role.RadioButton,
                                                            ) {
                                                                val next = LinkedHashMap(values).apply { put(row.name, option) }
                                                                values = next
                                                                hasDirtyAction = true
                                                                if (!row.action.isNullOrBlank()) {
                                                                    triggerRowAction(row, next)
                                                                }
                                                            },
                                                        ) {
                                                            Text(
                                                                text = option,
                                                                fontSize = 12.5.sp,
                                                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                        "toggle" -> {
                                            val chars = row.chars.ifEmpty { listOf("false", "true") }
                                            val current = values[row.name] ?: row.defaultValue ?: chars.first()
                                            val checked = if (chars.size >= 2) current == chars[1] else current.equals("true", true)
                                            Surface(
                                                shape = RoundedCornerShape(14.dp),
                                                color = palette.cardSurface,
                                                modifier = Modifier.fillMaxWidth(),
                                            ) {
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .heightIn(min = 48.dp)
                                                        .quietToggleable(
                                                            value = checked,
                                                            enabled = !busy,
                                                            role = Role.Switch,
                                                        ) { nextChecked ->
                                                            val nextVal = if (chars.size >= 2) {
                                                                if (nextChecked) chars[1] else chars[0]
                                                            } else {
                                                                nextChecked.toString()
                                                            }
                                                            val next = LinkedHashMap(values).apply { put(row.name, nextVal) }
                                                            values = next
                                                            hasDirtyAction = true
                                                            if (!row.action.isNullOrBlank()) {
                                                                triggerRowAction(row, next)
                                                            }
                                                        }
                                                        .padding(horizontal = 14.dp, vertical = 8.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                ) {
                                                    Text(
                                                        text = row.label,
                                                        fontSize = 14.sp,
                                                        fontWeight = FontWeight.Medium,
                                                        modifier = Modifier.weight(1f),
                                                    )
                                                    XmSwitch(checked = checked, onCheckedChange = null)
                                                }
                                            }
                                        }
                                        else -> {
                                            val current = values[row.name].orEmpty()
                                            XmTextField(
                                                value = current,
                                                onValueChange = { updated ->
                                                    values = LinkedHashMap(values).apply { put(row.name, updated) }
                                                },
                                                label = row.label,
                                                visualTransformation = if (row.type == "password") {
                                                    PasswordVisualTransformation()
                                                } else {
                                                    androidx.compose.ui.text.input.VisualTransformation.None
                                                },
                                                autoCorrect = false,
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsPillButton(
                    label = stringResource(R.string.book_tts_preview),
                    neutral = true,
                    enabled = !busy && !loading,
                    onClick = {
                        scope.launch {
                            busy = true
                            onPreview()
                            busy = false
                        }
                    },
                )
                SettingsPillButton(
                    label = stringResource(R.string.action_cancel),
                    neutral = true,
                    onClick = {
                        if (hasDirtyAction) onConfigChanged(false)
                        onDismiss()
                    },
                )
            }
        },
        confirmButton = {
            SettingsPillButton(
                label = stringResource(R.string.book_preset_save),
                primary = true,
                enabled = !busy && !loading,
                onClick = {
                    scope.launch {
                        busy = true
                        val outcome = HttpTtsLoginUiEngine.saveAndLogin(source, values)
                        busy = false
                        if (outcome.ok) {
                            onConfigChanged(true)
                            onDismiss()
                        } else {
                            statusMessage = outcome.toastMessage ?: outcome.errorMessage
                                ?: resources.getString(R.string.book_tts_http_config_failed)
                            statusError = true
                        }
                    }
                },
            )
        },
    )
}

private sealed interface LoginUiBlock {
    data class Single(val row: LoginUiRow) : LoginUiBlock
    data class ButtonGroup(val items: List<Pair<LoginUiRow, Float>>) : LoginUiBlock
}

private fun groupLoginUiBlocks(rows: List<LoginUiRow>): List<LoginUiBlock> {
    val result = ArrayList<LoginUiBlock>()
    val pending = ArrayList<Pair<LoginUiRow, Float>>()
    var rowSum = 0f

    fun flushButtons() {
        if (pending.isNotEmpty()) {
            result.add(LoginUiBlock.ButtonGroup(pending.toList()))
            pending.clear()
            rowSum = 0f
        }
    }

    for (row in rows) {
        if (row.type == "button") {
            val pct = row.flexBasisPercent
            val fraction = when {
                pct <= 0f -> 0.5f
                pct >= 0.8f -> 1f
                else -> pct.coerceIn(0.2f, 1f)
            }
            if (pending.isNotEmpty() && rowSum + fraction > 1.05f) {
                flushButtons()
            }
            pending.add(row to fraction)
            rowSum += fraction
            if (rowSum >= 0.92f) {
                flushButtons()
            }
        } else {
            flushButtons()
            result.add(LoginUiBlock.Single(row))
        }
    }
    flushButtons()
    return result
}

@Composable
private fun ClearAllHttpTtsDialog(
    count: Int,
    hasUsedRoles: Boolean = false,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val base = stringResource(R.string.book_tts_http_clear_confirm, count)
    val hint = stringResource(R.string.batch_delete_voices_used_hint)
    XmAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.book_tts_http_clear_all)) },
        text = { Text(if (hasUsedRoles) "$base\n\n$hint" else base) },
        confirmButton = {
            SettingsPillButton(
                label = stringResource(R.string.book_sources_delete),
                danger = true,
                onClick = onConfirm,
            )
        },
        dismissButton = {
            SettingsPillButton(
                label = stringResource(R.string.action_cancel),
                onClick = onDismiss,
            )
        },
    )
}

@Composable
private fun HttpTtsEditorSheet(
    initial: HttpTtsSource?,
    onCopyJson: (() -> Unit)?,
    onPreview: suspend (HttpTtsSource) -> Unit,
    onSave: (HttpTtsSource) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var name by remember(initial?.id) { mutableStateOf(initial?.name.orEmpty()) }
    var url by remember(initial?.id) { mutableStateOf(initial?.url.orEmpty()) }
    var contentType by remember(initial?.id) { mutableStateOf(initial?.contentType.orEmpty()) }
    var header by remember(initial?.id) { mutableStateOf(initial?.header.orEmpty()) }
    var concurrentRate by remember(initial?.id) {
        mutableStateOf(initial?.concurrentRate?.takeIf { it != "0" }.orEmpty())
    }
    var importUrl by remember(initial?.id) { mutableStateOf(initial?.importUrl.orEmpty()) }
    var testing by remember { mutableStateOf(false) }

    fun buildSource(): HttpTtsSource {
        val base = initial ?: HttpTtsSource(id = System.currentTimeMillis())
        return base.copy(
            name = name.trim(),
            url = url.trim(),
            contentType = contentType.trim().ifEmpty { null },
            header = header.trim().ifEmpty { null },
            concurrentRate = concurrentRate.trim().ifEmpty { "0" },
            importUrl = importUrl.trim().ifEmpty { null },
        )
    }

    val canSave = name.isNotBlank() && url.isNotBlank()

    XmAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(if (initial == null) R.string.book_tts_http_new else R.string.book_tts_http_edit),
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (onCopyJson != null) {
                    SettingsPillButton(
                        label = stringResource(R.string.book_selection_copy),
                        neutral = true,
                        onClick = onCopyJson,
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                XmTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = stringResource(R.string.book_tts_http_name_label),
                    placeholder = stringResource(R.string.book_tts_http_name_hint),
                    modifier = Modifier.fillMaxWidth(),
                )
                XmTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = stringResource(R.string.book_tts_http_url_label),
                    placeholder = stringResource(R.string.book_tts_http_url_hint),
                    minLines = 3,
                    maxLines = 6,
                    autoCorrect = false,
                    modifier = Modifier.fillMaxWidth(),
                )
                XmTextField(
                    value = contentType,
                    onValueChange = { contentType = it },
                    label = stringResource(R.string.book_tts_http_content_type_label),
                    placeholder = stringResource(R.string.book_tts_http_content_type_hint),
                    autoCorrect = false,
                    modifier = Modifier.fillMaxWidth(),
                )
                XmTextField(
                    value = header,
                    onValueChange = { header = it },
                    label = stringResource(R.string.book_tts_http_header_label),
                    placeholder = stringResource(R.string.book_tts_http_header_hint),
                    minLines = 2,
                    maxLines = 4,
                    autoCorrect = false,
                    modifier = Modifier.fillMaxWidth(),
                )
                XmTextField(
                    value = concurrentRate,
                    onValueChange = { concurrentRate = it },
                    label = stringResource(R.string.book_tts_http_rate_label),
                    placeholder = stringResource(R.string.book_tts_http_rate_hint),
                    autoCorrect = false,
                    modifier = Modifier.fillMaxWidth(),
                )
                XmTextField(
                    value = importUrl,
                    onValueChange = { importUrl = it },
                    label = stringResource(R.string.book_tts_http_import_url_label),
                    placeholder = stringResource(R.string.book_tts_http_import_url_optional_hint),
                    keyboardType = KeyboardType.Uri,
                    autoCorrect = false,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsPillButton(
                    label = stringResource(R.string.book_tts_preview),
                    neutral = true,
                    enabled = url.isNotBlank() && !testing,
                    onClick = {
                        scope.launch {
                            testing = true
                            onPreview(buildSource())
                            testing = false
                        }
                    },
                )
                SettingsPillButton(
                    label = stringResource(R.string.action_cancel),
                    neutral = true,
                    onClick = onDismiss,
                )
            }
        },
        confirmButton = {
            SettingsPillButton(
                label = stringResource(R.string.book_preset_save),
                primary = true,
                enabled = canSave,
                onClick = { onSave(buildSource()) },
            )
        },
    )
}

@Composable
private fun HttpTtsEmptyCard(
    cardBg: Color,
    onAdd: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = cardBg,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.book_tts_http_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            SettingsPillButton(
                label = stringResource(R.string.book_tts_http_add),
                primary = true,
                onClick = onAdd,
            )
        }
    }
}

@Composable
private fun HttpTtsSearchEmptyCard(cardBg: Color) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = cardBg,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.book_tts_http_search_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

private fun splicedItemShape(index: Int, count: Int): RoundedCornerShape = when {
    count <= 1 -> RoundedCornerShape(18.dp)
    index == 0 -> RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 5.dp, bottomEnd = 5.dp)
    index == count - 1 -> RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp, bottomStart = 18.dp, bottomEnd = 18.dp)
    else -> RoundedCornerShape(5.dp)
}
