@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.marckuku.listentime.ui.screens

import io.github.marckuku.listentime.ui.components.ToolbarAction
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Build
import android.view.KeyEvent
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.EaseOutCubic
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import io.github.marckuku.listentime.R
import io.github.marckuku.listentime.book.BookReadAloudController
import io.github.marckuku.listentime.book.ReadAloudState
import io.github.marckuku.listentime.core.book.BookManager
import io.github.marckuku.listentime.core.book.model.Book
import io.github.marckuku.listentime.core.book.model.BookChapter
import io.github.marckuku.listentime.core.book.model.DefaultReaderPresets
import io.github.marckuku.listentime.core.book.model.PageAnimMode
import io.github.marckuku.listentime.core.book.model.ReaderFontWeight
import io.github.marckuku.listentime.core.book.model.ReaderSettings
import io.github.marckuku.listentime.core.book.model.ReaderThemePreset
import io.github.marckuku.listentime.core.book.model.ReaderTwoPageMode
import io.github.marckuku.listentime.core.designsystem.LocalWindowSpec
import io.github.marckuku.listentime.ui.components.LocalAppSnackbar
import io.github.marckuku.listentime.ui.components.XmMenu
import io.github.marckuku.listentime.ui.components.XmMenuItem
import io.github.marckuku.listentime.ui.components.pressable
import io.github.marckuku.listentime.ui.components.quietClickable
import io.github.marckuku.listentime.ui.components.rememberAnimationsEnabled
import io.github.marckuku.listentime.ui.icons.XmIcons
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.produceState
import io.github.marckuku.listentime.core.book.ProcessedChapter
import io.github.marckuku.listentime.core.book.store.Purification
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal data class ReaderPalette(
    val background: Color,
    val text: Color,
    val muted: Color,
    val chromeBackground: Color,
    val isDark: Boolean,
    val bgImagePath: String? = null,
    val bgDimAlpha: Float = 0.12f,
)

@Composable
internal fun resolveActivePalette(settings: ReaderSettings): ReaderPalette {
    val preset = settings.activePreset()
    if (preset != null) return paletteFromPreset(preset)
    val sysDark = isSystemInDarkTheme()
    val scheme = MaterialTheme.colorScheme
    return ReaderPalette(
        background = scheme.surface,
        text = scheme.onSurface,
        muted = scheme.onSurfaceVariant,
        chromeBackground = scheme.surfaceContainerHigh,
        isDark = sysDark,
    )
}

internal fun paletteFromPreset(preset: ReaderThemePreset): ReaderPalette {
    val bg = Color(preset.bgColor)
    val text = Color(preset.textColor)
    val imagePath = preset.bgImagePath?.takeIf { File(it).exists() }
    val chrome = when {
        imagePath != null && preset.isDark -> Color(0xFF1F2126)
        imagePath != null -> Color(0xFFF6F5F2)
        preset.isDark -> lerp(bg, Color.White, 0.08f)
        else -> lerp(bg, Color.Black, 0.05f)
    }
    val muted = lerp(text, chrome, 0.38f)
    return ReaderPalette(
        background = bg,
        text = text,
        muted = muted,
        chromeBackground = chrome,
        isDark = preset.isDark,
        bgImagePath = imagePath,
        bgDimAlpha = preset.bgDimAlpha,
    )
}

internal fun ReaderFontWeight.toComposeWeight(): FontWeight = when (this) {
    ReaderFontWeight.Light -> FontWeight.Light
    ReaderFontWeight.Normal -> FontWeight.Normal
    ReaderFontWeight.Medium -> FontWeight.Medium
    ReaderFontWeight.Bold -> FontWeight.Bold
}

/**
 * One exact positioned line on a rendered page.
 * When [justify] is true, the Canvas renderer distributes remaining horizontal slack evenly across glyphs
 * so left and right margins are pixel-perfectly symmetrical for CJK prose.
 */
private data class RenderedLine(
    val text: String,
    val yPx: Float,
    val isTitle: Boolean,
    val justify: Boolean,
    val paraIndex: Int,
    val ttsStartChar: Int = 0,
    val ttsEndChar: Int = 0,
)

private data class ReaderPageSlice(
    val lines: List<RenderedLine>,
    val startCharOffset: Int,
    val ttsStartCharOffset: Int = 0,
    val ttsEndCharOffset: Int = 0,
    val isTitlePage: Boolean = false,
)

@Composable
private fun adjacentChapter(
    manager: BookManager, book: Book, chapter: BookChapter?, config: Purification, cacheVersion: Int,
): ProcessedChapter? = key(book.bookUrl, chapter, config) {
    produceState<ProcessedChapter?>(null, cacheVersion) {
        val ch = chapter ?: return@produceState
        val raw = withContext(Dispatchers.IO) { manager.readCachedChapterContent(book.bookUrl, ch) }
        value = raw?.let { manager.contentProcessor.process(book, ch, it, config) }
    }.value
}

private fun findReadableNeighbor(chapters: List<BookChapter>, fromIndex: Int, delta: Int): BookChapter? {
    var cursor = fromIndex + delta
    while (cursor in chapters.indices) {
        val ch = chapters[cursor]
        if (!ch.isVolume) return ch
        cursor += delta
    }
    return null
}

/** Pre-measured text layout run positioned on a page so animation frames do zero TextMeasurer work. */
private data class PositionedTextRun(
    val paraIndex: Int,
    val layout: TextLayoutResult,
    val topLeft: Offset,
)

/** Pixel-accurate character hit box on a rendered page or paragraph for long-press text selection. */
private data class ReaderCharBox(
    val index: Int,
    val paraIndex: Int,
    val lineIndex: Int,
    val char: Char,
    val rect: Rect,
)

/**
 * Full-screen edge-to-edge book reader:
 * - Cover / Slide / Fade / Scroll / None page-turn animations extending cleanly behind status & navigation bars
 * - Symmetrical CJK justified Canvas rendering with zero left/right margin imbalance
 * - Custom theme presets (text color, background color or image, save & reorder)
 * - Independent window brightness, volume-key page turning, TOC drawer & live source switching
 */
@Composable
fun BookReaderScreen(
    initialBook: Book,
    startChapterIndex: Int = -1,
    bookManager: BookManager,
    readAloud: BookReadAloudController? = null,
    onOpenPlayer: () -> Unit = {},
    playerVisible: Boolean = false,
    openSettled: Boolean = true,
    isClosing: Boolean = false,
    onBack: () -> Unit,
) {
    val settings by bookManager.readerSettings.collectAsStateWithLifecycle()
    val shelfBooks by bookManager.shelf.collectAsStateWithLifecycle()
    val cacheVersion by bookManager.chapterCacheVersion.collectAsStateWithLifecycle()
    val cacheTasks by bookManager.cacheTasks.collectAsStateWithLifecycle()
    val readAloudState = readAloud?.state?.collectAsStateWithLifecycle()?.value ?: ReadAloudState()
    val palette = resolveActivePalette(settings)

    var book by remember(initialBook.bookUrl) {
        mutableStateOf(bookManager.shelfStore.find(initialBook.bookUrl) ?: initialBook)
    }
    val onShelf = remember(shelfBooks, book.bookUrl) { shelfBooks.any { it.bookUrl == book.bookUrl } }

    var chapters by remember(book.bookUrl) {
        mutableStateOf(bookManager.peekChapters(book.bookUrl))
    }
    var chapterIndex by remember(book.bookUrl) {
        val rawIdx = when {
            startChapterIndex >= 0 -> startChapterIndex
            readAloudState.isReadingBook(book.bookUrl) && readAloudState.followPosition -> readAloudState.chapterIndex
            else -> book.durChapterIndex.coerceAtLeast(0)
        }
        mutableIntStateOf(if (chapters.isNotEmpty()) rawIdx.coerceIn(0, chapters.lastIndex) else rawIdx)
    }
    var targetCharPos by remember(book.bookUrl) {
        mutableIntStateOf(when {
            readAloudState.isReadingBook(book.bookUrl) && chapterIndex == readAloudState.chapterIndex -> 0
            startChapterIndex >= 0 && startChapterIndex != book.durChapterIndex -> 0
            else -> book.durChapterPos
        })
    }
    var jumpToLastPage by remember { mutableStateOf(false) }

    val config by bookManager.replaceRules.state.collectAsStateWithLifecycle()
    val displayChapters = rememberDisplayChapters(bookManager, book, chapters)
    var purifySelection by remember(book.bookUrl) { mutableStateOf<String?>(null) }
    fun peek(ch: BookChapter): ProcessedChapter? = bookManager.peekChapterContent(book.bookUrl, ch)?.let {
        bookManager.contentProcessor.peek(book, ch, it, config)
    }
    val initialLoaded = remember(book.bookUrl) { chapters.getOrNull(chapterIndex)?.let(::peek) }
    var loadedChapter by remember(book.bookUrl) { mutableStateOf(initialLoaded) }
    var loading by remember(book.bookUrl) { mutableStateOf(initialLoaded == null) }
    var chapterSwitching by remember(book.bookUrl) { mutableStateOf(false) }
    var loadError by remember(book.bookUrl) { mutableStateOf(false) }
    var reloadNonce by remember { mutableIntStateOf(0) }

    var showChrome by remember { mutableStateOf(false) }
    var showToc by remember { mutableStateOf(false) }
    var showCache by remember { mutableStateOf(false) }
    var showExport by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showSwitchSource by remember { mutableStateOf(false) }
    var showResplit by remember { mutableStateOf(false) }
    var confirmRemoveLocal by remember { mutableStateOf(false) }
    var showTopOverflow by remember { mutableStateOf(false) }
    var switchingSource by remember { mutableStateOf(false) }
    var visibleStartParaIndex by remember(book.bookUrl) { mutableIntStateOf(-1) }
    var visibleStartCharOffset by remember(book.bookUrl) { mutableIntStateOf(-1) }
    var onSpeakingPosition by remember(book.bookUrl) { mutableStateOf(true) }
    var pendingReturnToSpeaking by remember(book.bookUrl) {
        mutableStateOf(
            readAloudState.isReadingBook(book.bookUrl) &&
                readAloudState.followPosition &&
                (startChapterIndex < 0 || startChapterIndex == readAloudState.chapterIndex),
        )
    }
    var lastHandledRestoreNonce by remember(book.bookUrl) { mutableIntStateOf(readAloudState.followRestoreNonce) }
    val isReadingThisBook = readAloudState.isReadingBook(book.bookUrl)

    var volumeTurnNext by remember { mutableStateOf<(() -> Unit)?>(null) }
    var volumeTurnPrev by remember { mutableStateOf<(() -> Unit)?>(null) }

    val cachedChapterIndices = remember(book.bookUrl, chapters, cacheVersion) {
        bookManager.cachedChapterIndices(book.bookUrl, chapters)
    }

    val scope = rememberCoroutineScope()
    val snackbar = LocalAppSnackbar.current
    val resources = LocalResources.current
    val view = LocalView.current
    val systemDark = isSystemInDarkTheme()

    var clockText by remember { mutableStateOf(currentClock()) }
    LaunchedEffect(Unit) {
        while (true) {
            clockText = currentClock()
            delay(30_000L)
        }
    }

    DisposableEffect(view, settings.keepScreenOn, playerVisible) {
        val prev = view.keepScreenOn
        view.keepScreenOn = settings.keepScreenOn && !playerVisible
        onDispose { view.keepScreenOn = prev }
    }

    DisposableEffect(view, settings.followSystemBrightness, settings.brightness, playerVisible) {
        val window = (view.context as? Activity)?.window
        val orig = window?.attributes?.screenBrightness ?: -1f
        if (window != null) {
            val lp = window.attributes
            lp.screenBrightness = if (settings.followSystemBrightness || playerVisible) -1f else settings.brightness.coerceIn(0.02f, 1f)
            window.attributes = lp
        }
        onDispose {
            if (window != null) {
                val lp = window.attributes
                lp.screenBrightness = orig
                window.attributes = lp
            }
        }
    }

    DisposableEffect(view, palette.isDark, systemDark, settings.immersiveStatusBar, showChrome, showToc, isClosing, playerVisible) {
        val window = (view.context as? Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        val useDarkBars = if (showToc || isClosing || playerVisible) systemDark else palette.isDark
        controller?.isAppearanceLightStatusBars = !useDarkBars
        controller?.isAppearanceLightNavigationBars = !useDarkBars
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (settings.immersiveStatusBar && !showChrome && !showToc && !isClosing && !playerVisible) {
            controller?.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
            controller?.isAppearanceLightStatusBars = !systemDark
            controller?.isAppearanceLightNavigationBars = !systemDark
        }
    }

    val keyTurnAllowed by rememberUpdatedState(
        !showChrome && !showSettings && !showToc && !playerVisible &&
            !(isReadingThisBook && readAloudState.isSpeaking),
    )
    val volEnabled by rememberUpdatedState(settings.volumeKeyTurnPage && keyTurnAllowed)
    val latestNext by rememberUpdatedState(volumeTurnNext)
    val latestPrev by rememberUpdatedState(volumeTurnPrev)
    DisposableEffect(view) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val listener = View.OnUnhandledKeyEventListener { _, event ->
                when (event.keyCode) {
                    KeyEvent.KEYCODE_VOLUME_DOWN -> {
                        if (!volEnabled) return@OnUnhandledKeyEventListener false
                        if (event.action == KeyEvent.ACTION_DOWN) latestNext?.invoke()
                        true
                    }
                    KeyEvent.KEYCODE_VOLUME_UP -> {
                        if (!volEnabled) return@OnUnhandledKeyEventListener false
                        if (event.action == KeyEvent.ACTION_DOWN) latestPrev?.invoke()
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_SPACE -> {
                        if (!keyTurnAllowed) return@OnUnhandledKeyEventListener false
                        if (event.action == KeyEvent.ACTION_DOWN) latestNext?.invoke()
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_PAGE_UP -> {
                        if (!keyTurnAllowed) return@OnUnhandledKeyEventListener false
                        if (event.action == KeyEvent.ACTION_DOWN) latestPrev?.invoke()
                        true
                    }
                    else -> false
                }
            }
            view.addOnUnhandledKeyEventListener(listener)
            onDispose { view.removeOnUnhandledKeyEventListener(listener) }
        } else {
            onDispose { }
        }
    }

    LaunchedEffect(book.bookUrl) {
        if (chapters.isEmpty()) {
            loading = true
        }
        loadError = false
        val res = bookManager.loadChapters(book, forceRefresh = false)
        res.onSuccess { list ->
            chapters = list
            if (list.isNotEmpty()) {
                chapterIndex = chapterIndex.coerceIn(0, list.lastIndex)
            } else {
                loading = false
                loadError = true
            }
        }.onFailure {
            if (chapters.isEmpty()) {
                loading = false
                loadError = true
            }
        }
    }

    var lastRefresh by remember(book.bookUrl) { mutableIntStateOf(0) }
    LaunchedEffect(book.bookUrl, chapters.getOrNull(chapterIndex), reloadNonce, config) {
        val ch = chapters.getOrNull(chapterIndex) ?: return@LaunchedEffect
        val force = reloadNonce > 0 && reloadNonce != lastRefresh
        lastRefresh = reloadNonce
        loading = loadedChapter == null
        chapterSwitching = loadedChapter?.index != ch.index
        loadError = false
        val res = bookManager.loadChapterContent(book, ch, chapters, forceRefresh = force)
        res.onSuccess { text ->
            val result = bookManager.contentProcessor.process(book, ch, text, config)
            loadedChapter = result
            if (result.failed.isNotEmpty()) scope.launch {
                snackbar?.showSnackbar(resources.getString(R.string.purify_failed, result.failed.size))
            }
            loading = false
            chapterSwitching = false
            if (openSettled && !isReadingThisBook) {
                bookManager.updateReadingProgress(
                    bookUrl = book.bookUrl,
                    chapterIndex = ch.index,
                    chapterPos = targetCharPos,
                    chapterTitle = loadedChapter?.title ?: ch.title,
                    totalChapters = chapters.size,
                )
            }
        }.onFailure {
            if (loadedChapter == null) {
                loadError = true
            } else {
                scope.launch { snackbar?.showSnackbar(resources.getString(R.string.book_reader_load_failed)) }
            }
            loading = false
            chapterSwitching = false
        }
    }

    // Reorder the shelf only once the 3D book-open animation settles, so cards never move mid-flight.
    LaunchedEffect(openSettled, book.bookUrl) {
        if (openSettled) bookManager.markBookOpened(book.bookUrl)
    }

    // Defer saving reading progress until the 3D book-open animation completes.
    LaunchedEffect(openSettled, book.bookUrl, chapters.size, chapterIndex) {
        if (!openSettled || isReadingThisBook) return@LaunchedEffect
        val ch = chapters.getOrNull(chapterIndex) ?: return@LaunchedEffect
        if (loadedChapter?.index == ch.index) {
            bookManager.updateReadingProgress(
                bookUrl = book.bookUrl,
                chapterIndex = ch.index,
                chapterPos = targetCharPos,
                chapterTitle = loadedChapter?.title ?: ch.title,
                totalChapters = chapters.size,
            )
        }
    }

    LaunchedEffect(book.bookUrl, chapters.size, chapterIndex, settings.prefetchChapterCount) {
        if (chapters.isNotEmpty() && settings.prefetchChapterCount > 0) {
            bookManager.triggerPrefetch(book, chapterIndex, chapters)
        }
    }

    // Explicit return-to-speaking requests ("回到朗读位置" capsule or NarrationPlayer's "原文") always navigate
    // back to the exact spoken chapter & page/paragraph, even if automatic page-following is disabled.
    LaunchedEffect(isReadingThisBook, readAloudState.followRestoreNonce, chapters.size) {
        if (!isReadingThisBook || readAloudState.followRestoreNonce == lastHandledRestoreNonce) {
            return@LaunchedEffect
        }
        lastHandledRestoreNonce = readAloudState.followRestoreNonce
        pendingReturnToSpeaking = true
        if (chapters.isEmpty()) return@LaunchedEffect
        val targetIdx = readAloudState.chapterIndex.coerceIn(0, chapters.lastIndex)
        if (targetIdx != chapterIndex || loadedChapter?.index != targetIdx) {
            jumpToLastPage = false
            targetCharPos = 0
            reloadNonce = 0
            val targetCh = chapters[targetIdx]
            val cached = peek(targetCh)
            if (cached != null) {
                loadedChapter = cached
                loading = false
                chapterSwitching = false
                loadError = false
            } else {
                chapterSwitching = true
            }
            chapterIndex = targetIdx
        }
    }

    // Keep the reader synchronized when background/auto read-aloud advances chapters while follow-page is active.
    LaunchedEffect(
        isReadingThisBook,
        readAloudState.chapterIndex,
        readAloudState.followPosition,
        settings.ttsFollowPage,
        chapters.size,
    ) {
        if (!isReadingThisBook || !readAloudState.followPosition || !settings.ttsFollowPage || chapters.isEmpty()) {
            return@LaunchedEffect
        }
        val targetIdx = readAloudState.chapterIndex.coerceIn(0, chapters.lastIndex)
        if (targetIdx != chapterIndex) {
            jumpToLastPage = false
            targetCharPos = 0
            reloadNonce = 0
            val targetCh = chapters[targetIdx]
            val cached = peek(targetCh)
            if (cached != null) {
                loadedChapter = cached
                loading = false
                chapterSwitching = false
                loadError = false
            }
            chapterIndex = targetIdx
        }
    }

    fun goChapter(nextIdx: Int, endOfChapter: Boolean = false, byUser: Boolean = true) {
        if (chapters.isEmpty()) return
        if (nextIdx < 0) {
            scope.launch { snackbar?.showSnackbar(resources.getString(R.string.book_reader_first_chapter)) }
            return
        }
        if (nextIdx > chapters.lastIndex) {
            scope.launch { snackbar?.showSnackbar(resources.getString(R.string.book_reader_last_chapter)) }
            return
        }
        // Skip non-readable volume headers automatically when turning chapters.
        val step = if (nextIdx >= chapterIndex) 1 else -1
        var resolved = nextIdx
        while (resolved in chapters.indices && chapters[resolved].isVolume) {
            resolved += step
        }
        if (resolved !in chapters.indices) {
            scope.launch {
                snackbar?.showSnackbar(
                    resources.getString(if (step < 0) R.string.book_reader_first_chapter else R.string.book_reader_last_chapter),
                )
            }
            return
        }
        if (loadedChapter?.index == resolved && !loadError && !endOfChapter) return
        jumpToLastPage = endOfChapter
        targetCharPos = 0
        reloadNonce = 0
        // Manual chapter navigation detaches read-aloud follow instead of interrupting what TTS is speaking.
        if (byUser && isReadingThisBook) {
            pendingReturnToSpeaking = false
            readAloud?.detachFollow()
        }
        val targetCh = chapters[resolved]
        val cached = peek(targetCh)
        if (cached != null) {
            loadedChapter = cached
            loading = false
            chapterSwitching = false
            loadError = false
        } else {
            // Jump immediately to the target chapter's loading page so TOC/slider jumps give instant feedback.
            loadedChapter = null
            loading = true
            chapterSwitching = true
            loadError = false
        }
        chapterIndex = resolved
    }

    val currentChapter = chapters.getOrNull(chapterIndex)
    val chapterTitle = loadedChapter?.title ?: currentChapter?.title ?: book.durChapterTitle ?: book.name
    val chapterProgressPct = if (chapters.isEmpty()) 0f else ((chapterIndex + 1).toFloat() / chapters.size) * 100f

    val displayed = loadedChapter
    val prevNeighbor = remember(chapters, displayed?.index) {
        displayed?.let { findReadableNeighbor(chapters, it.index, -1) }
    }
    val nextNeighbor = remember(chapters, displayed?.index) {
        displayed?.let { findReadableNeighbor(chapters, it.index, 1) }
    }
    val prevContent = adjacentChapter(bookManager, book, prevNeighbor, config, cacheVersion)
    val nextContent = adjacentChapter(bookManager, book, nextNeighbor, config, cacheVersion)

    Box(modifier = Modifier.fillMaxSize()) {
        ReaderPageBackground(palette = palette, modifier = Modifier.fillMaxSize())

        when {
            loading && displayed == null -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) { detectTapGestures { showChrome = !showChrome } }
                        .padding(horizontal = 32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        currentChapter?.title?.takeIf { it.isNotBlank() }?.let { targetTitle ->
                            Text(
                                text = targetTitle,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.text,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        CircularProgressIndicator(
                            modifier = Modifier.size(26.dp),
                            strokeWidth = 2.5.dp,
                            color = palette.muted,
                        )
                        Text(
                            text = stringResource(R.string.book_reader_loading),
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.muted,
                        )
                    }
                }
            }

            loadError && displayed == null -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) { detectTapGestures { showChrome = !showChrome } }
                        .padding(horizontal = 32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        currentChapter?.title?.takeIf { it.isNotBlank() }?.let { targetTitle ->
                            Text(
                                text = targetTitle,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.text,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = stringResource(R.string.book_reader_load_failed),
                            style = MaterialTheme.typography.bodyLarge,
                            color = palette.muted,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (!book.isLocal) {
                                FilledTonalButton(onClick = { showSwitchSource = true }) {
                                    Text(stringResource(R.string.book_switch_source))
                                }
                            }
                            Button(onClick = { reloadNonce++ }) {
                                Text(stringResource(R.string.action_retry))
                            }
                        }
                    }
                }
            }

            displayed != null -> {
                val activeSpeakingPara = if (isReadingThisBook && readAloudState.chapterIndex == displayed.index) {
                    readAloudState.paraIndex
                } else {
                    null
                }
                val activeSpeakingChar = if (isReadingThisBook && readAloudState.chapterIndex == displayed.index) {
                    readAloudState.charOffset
                } else {
                    -1
                }
                if (settings.pageAnim == PageAnimMode.Scroll) {
                    ScrollChapterSurface(
                        initialCharPos = displayed.displayOffset(targetCharPos),
                        onPosition = { offset ->
                            targetCharPos = displayed.originalOffset(offset)
                            if (openSettled && !isReadingThisBook && !chapterSwitching) {
                                bookManager.updateReadingProgress(book.bookUrl, displayed.index, targetCharPos, displayed.title, chapters.size)
                            }
                        },
                        bookName = book.name,
                        title = displayed.title,
                        body = displayed.text,
                        settings = settings,
                        palette = palette,
                        clockText = clockText,
                        chapterIndex = displayed.index,
                        totalChapters = chapters.size,
                        chapterProgressPct = chapterProgressPct,
                        chromeVisible = showChrome,
                        speakingParaIndex = activeSpeakingPara,
                        followSpeaking = isReadingThisBook && settings.ttsFollowPage && readAloudState.followPosition,
                        pendingReturnToSpeaking = pendingReturnToSpeaking,
                        onReturnToSpeakingConsumed = { pendingReturnToSpeaking = false },
                        onPurify = { purifySelection = it },
                        onVisiblePositionChanged = { para, ttsOffset ->
                            visibleStartParaIndex = para
                            visibleStartCharOffset = ttsOffset
                        },
                        onSpeakingPositionChanged = { onSpeaking -> onSpeakingPosition = onSpeaking },
                        onUserNavigatedAway = {
                            if (isReadingThisBook) {
                                pendingReturnToSpeaking = false
                                readAloud?.detachFollow()
                            }
                        },
                        onUserReturnedToSpeaking = {
                            if (isReadingThisBook) readAloud?.restoreFollow(explicitReturn = false)
                        },
                        onToggleChrome = { showChrome = !showChrome },
                        onDismissChrome = { showChrome = false },
                        onBindVolumeKeys = { prev, next ->
                            volumeTurnPrev = prev
                            volumeTurnNext = next
                        },
                        onPrevChapter = {
                            val dest = displayed.index - 1
                            goChapter(dest, endOfChapter = false)
                        },
                        onNextChapter = {
                            val dest = displayed.index + 1
                            goChapter(dest, endOfChapter = false)
                        },
                    )
                } else {
                    PagedChapterSurface(
                        bookName = book.name,
                        title = displayed.title,
                        body = displayed.text,
                        prevChapterIndex = prevNeighbor?.index ?: -1,
                        prevChapterTitle = prevContent?.title ?: prevNeighbor?.title,
                        prevChapterBody = prevContent?.text,
                        nextChapterIndex = nextNeighbor?.index ?: -1,
                        nextChapterTitle = nextContent?.title ?: nextNeighbor?.title,
                        nextChapterBody = nextContent?.text,
                        settings = settings,
                        palette = palette,
                        clockText = clockText,
                        chapterIndex = displayed.index,
                        totalChapters = chapters.size,
                        initialCharPos = displayed.displayOffset(targetCharPos),
                        startAtLastPage = jumpToLastPage,
                        chapterLoading = chapterSwitching || loading,
                        chromeVisible = showChrome,
                        speakingParaIndex = activeSpeakingPara,
                        speakingCharOffset = activeSpeakingChar,
                        followSpeaking = isReadingThisBook && settings.ttsFollowPage && readAloudState.followPosition,
                        pendingReturnToSpeaking = pendingReturnToSpeaking,
                        onReturnToSpeakingConsumed = { pendingReturnToSpeaking = false },
                        onPurify = { purifySelection = it },
                        onVisiblePositionChanged = { para, ttsOffset ->
                            visibleStartParaIndex = para
                            visibleStartCharOffset = ttsOffset
                        },
                        onSpeakingPositionChanged = { onSpeaking -> onSpeakingPosition = onSpeaking },
                        onUserNavigatedAway = {
                            if (isReadingThisBook) {
                                pendingReturnToSpeaking = false
                                readAloud?.detachFollow()
                            }
                        },
                        onUserReturnedToSpeaking = {
                            if (isReadingThisBook) readAloud?.restoreFollow(explicitReturn = false)
                        },
                        onToggleChrome = { showChrome = !showChrome },
                        onDismissChrome = { showChrome = false },
                        onBindVolumeKeys = { prev, next ->
                            volumeTurnPrev = prev
                            volumeTurnNext = next
                        },
                        onPageChanged = { charOffset ->
                            targetCharPos = displayed.originalOffset(charOffset)
                            jumpToLastPage = false
                            if (openSettled && !isReadingThisBook) {
                                bookManager.updateReadingProgress(
                                    bookUrl = book.bookUrl,
                                    chapterIndex = displayed.index,
                                    chapterPos = targetCharPos,
                                    chapterTitle = displayed.title,
                                    totalChapters = chapters.size,
                                )
                            }
                        },
                        onPrevChapter = { goChapter(prevNeighbor?.index ?: (displayed.index - 1), endOfChapter = true) },
                        onNextChapter = { goChapter(nextNeighbor?.index ?: (displayed.index + 1), endOfChapter = false) },
                    )
                }
            }
        }

        // Top overlay bar — uniform translucent chrome behind status bar, zero prose reflow.
        val motion = MaterialTheme.motionScheme
        val animations = rememberAnimationsEnabled()
        val isCachingBook = cacheTasks[book.bookUrl]?.isActive == true
        AnimatedVisibility(
            visible = showChrome,
            enter = if (animations) {
                slideInVertically(motion.fastSpatialSpec()) { -it } + fadeIn(motion.fastEffectsSpec())
            } else {
                EnterTransition.None
            },
            exit = if (animations) {
                slideOutVertically(motion.fastSpatialSpec()) { -it } + fadeOut(motion.fastEffectsSpec())
            } else {
                ExitTransition.None
            },
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            ReaderTopMenuBar(
                bookName = book.name,
                chapterTitle = chapterTitle,
                palette = palette,
                onShelf = onShelf,
                isLocal = book.isLocal,
                isLocalTxt = book.isLocal && book.localFormat == Book.LOCAL_FORMAT_TXT,
                isCaching = isCachingBook,
                overflowExpanded = showTopOverflow,
                onOverflowExpandedChange = { showTopOverflow = it },
                onBack = onBack,
                onOpenCache = if (book.isLocal) null else ({
                    if (!showCache && !showExport && !showToc && !showSettings && !showSwitchSource && !showResplit && purifySelection == null) {
                        showTopOverflow = false
                        showChrome = false
                        showCache = true
                    }
                }),
                onOpenPurify = {
                    if (!showCache && !showExport && !showToc && !showSettings && !showSwitchSource && !showResplit && purifySelection == null) {
                        showTopOverflow = false
                        showChrome = false
                        purifySelection = ""
                    }
                },
                onOpenExport = {
                    if (!showCache && !showExport && !showToc && !showSettings && !showSwitchSource && !showResplit && purifySelection == null) {
                        showTopOverflow = false
                        showChrome = false
                        showExport = true
                    }
                },
                onOpenResplit = if (book.isLocal && book.localFormat == Book.LOCAL_FORMAT_TXT) ({
                    if (!showCache && !showExport && !showToc && !showSettings && !showSwitchSource && !showResplit && purifySelection == null) {
                        showTopOverflow = false
                        showChrome = false
                        showResplit = true
                    }
                }) else null,
                onRefresh = {
                    reloadNonce++
                    showChrome = false
                },
                onSwitchSource = if (book.isLocal) null else ({
                    if (!showCache && !showExport && !showToc && !showSettings && !showSwitchSource && !showResplit && purifySelection == null) {
                        showTopOverflow = false
                        showSwitchSource = true
                    }
                }),
                onToggleShelf = {
                    showTopOverflow = false
                    if (onShelf) {
                        if (book.isLocal) {
                            confirmRemoveLocal = true
                        } else {
                            bookManager.removeFromShelf(book.bookUrl)
                            scope.launch {
                                snackbar?.showSnackbar(resources.getString(R.string.book_detail_removed_shelf))
                            }
                        }
                    } else {
                        bookManager.addToShelf(
                            book.copy(
                                durChapterIndex = chapterIndex,
                                durChapterPos = targetCharPos,
                                durChapterTitle = chapterTitle,
                                durChapterTime = System.currentTimeMillis(),
                                totalChapterNum = maxOf(book.totalChapterNum, chapters.size),
                            ),
                        )
                        scope.launch {
                            snackbar?.showSnackbar(resources.getString(R.string.book_detail_added_shelf))
                        }
                    }
                },
            )
        }

        // Bottom overlay bar
        AnimatedVisibility(
            visible = showChrome,
            enter = if (animations) {
                slideInVertically(motion.fastSpatialSpec()) { it } + fadeIn(motion.fastEffectsSpec())
            } else {
                EnterTransition.None
            },
            exit = if (animations) {
                slideOutVertically(motion.fastSpatialSpec()) { it } + fadeOut(motion.fastEffectsSpec())
            } else {
                ExitTransition.None
            },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            ReaderBottomBar(
                chapters = displayChapters,
                chapterIndex = chapterIndex,
                palette = palette,
                isDark = palette.isDark,
                readAloudActive = isReadingThisBook,
                onSelectChapter = { idx -> goChapter(idx, endOfChapter = false) },
                onOpenToc = {
                    if (!showCache && !showExport && !showToc && !showSettings && !showSwitchSource && !showResplit && purifySelection == null) {
                        showChrome = false
                        showToc = true
                    }
                },
                onReadAloud = {
                    val tts = readAloud ?: return@ReaderBottomBar
                    showChrome = false
                    if (isReadingThisBook) {
                        if (!readAloudState.isSpeaking) tts.resume()
                    } else {
                        val cur = displayed
                        if (cur != null) {
                            tts.start(
                                book = book,
                                chapters = chapters,
                                chapterIndex = cur.index,
                                content = cur,
                                startParaIndex = visibleStartParaIndex,
                                startCharOffset = visibleStartCharOffset,
                            )
                        }
                    }
                },
                onToggleQuickTheme = {
                    bookManager.updateReaderSettings { cur ->
                        val presets = cur.resolvedPresets()
                        val target = if (palette.isDark) {
                            presets.firstOrNull { !it.isDark }
                        } else {
                            presets.firstOrNull { it.isDark }
                        }
                        cur.copy(activePresetId = target?.id ?: DefaultReaderPresets.SYSTEM_ID)
                    }
                },
                onOpenSettings = {
                    if (!showCache && !showExport && !showToc && !showSettings && !showSwitchSource && !showResplit && purifySelection == null) {
                        showChrome = false
                        showSettings = true
                    }
                },
            )
        }
        // Floating bottom read-aloud detach capsule ("回到朗读位置" / "从本页开始") when user navigates away.
        val sameSpeakingChapter = displayed != null && readAloudState.chapterIndex == displayed.index
        val awayFromSpeaking = !sameSpeakingChapter || !onSpeakingPosition
        val showDetachedCapsule = isReadingThisBook && displayed != null && !chapterSwitching &&
            !showChrome && !showToc && !showSettings && !showSwitchSource && !showResplit && !showCache && !showExport &&
            !playerVisible && !isClosing && awayFromSpeaking &&
            (!readAloudState.followPosition || !settings.ttsFollowPage || !sameSpeakingChapter)
        AnimatedVisibility(
            visible = showDetachedCapsule,
            enter = if (animations) fadeIn(motion.fastEffectsSpec()) else EnterTransition.None,
            exit = if (animations) fadeOut(motion.fastEffectsSpec()) else ExitTransition.None,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(horizontal = 16.dp)
                .padding(bottom = 36.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ReaderGlassCapsule(palette = palette, shape = CircleShape) {
                    Row(
                        modifier = Modifier
                            .quietClickable(role = Role.Button) {
                                val tts = readAloud ?: return@quietClickable
                                tts.restoreFollow(explicitReturn = true)
                            }
                            .heightIn(min = 40.dp)
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = XmIcons.Outlined.VolumeUp,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = settings.narrationEmphasis(),
                        )
                        Text(
                            text = stringResource(R.string.book_read_aloud_back_to_pos),
                            style = MaterialTheme.typography.labelLarge,
                            color = palette.text,
                            maxLines = 1,
                        )
                    }
                }
                ReaderGlassCapsule(palette = palette, shape = CircleShape) {
                    Row(
                        modifier = Modifier
                            .quietClickable(role = Role.Button) {
                                val tts = readAloud ?: return@quietClickable
                                val cur = displayed ?: return@quietClickable
                                tts.start(
                                    book = book,
                                    chapters = chapters,
                                    chapterIndex = cur.index,
                                    content = cur,
                                    startParaIndex = visibleStartParaIndex,
                                    startCharOffset = visibleStartCharOffset,
                                )
                            }
                            .heightIn(min = 40.dp)
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = XmIcons.Filled.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = settings.narrationEmphasis(),
                        )
                        Text(
                            text = stringResource(R.string.book_read_aloud_from_page),
                            style = MaterialTheme.typography.labelLarge,
                            color = palette.text,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        // Subtle corner indicator when fetching an uncached chapter over the network.
        if (chapterSwitching && displayed != null) {
            Surface(
                shape = CircleShape,
                color = palette.chromeBackground.copy(alpha = 0.92f),
                shadowElevation = 4.dp,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(end = 16.dp, bottom = 36.dp),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.padding(8.dp).size(16.dp),
                    strokeWidth = 2.dp,
                    color = palette.muted,
                )
            }
        } else if (isReadingThisBook && readAloud != null && !showChrome && !showToc && !playerVisible &&
            !showSettings && !showSwitchSource && !showResplit && !showCache && !showExport && !isClosing
        ) {
            NarrationBubble(
                readAloudState,
                book.displayCoverUrl,
                palette,
                readAloud::togglePlayPause,
                readAloud::stop,
                onOpenPlayer,
                bottomClearance = if (showDetachedCapsule) 60.dp else 0.dp,
            )
        }

        // Full-screen sliding TOC drawer with live search and cached-chapter badges.
        AnimatedVisibility(
            visible = showToc,
            enter = if (animations) {
                slideInHorizontally(motion.defaultSpatialSpec()) { -it } + fadeIn(motion.fastEffectsSpec())
            } else {
                EnterTransition.None
            },
            exit = if (animations) {
                slideOutHorizontally(motion.defaultSpatialSpec()) { -it } + fadeOut(motion.fastEffectsSpec())
            } else {
                ExitTransition.None
            },
            modifier = Modifier.fillMaxSize(),
        ) {
            ReaderTocDrawer(
                bookName = book.name,
                chapters = displayChapters,
                currentIndex = chapterIndex,
                cachedIndices = cachedChapterIndices,
                isCaching = cacheTasks[book.bookUrl]?.isActive == true,
                onOpenCache = if (book.isLocal) null else ({ showCache = true }),
                onSelect = { idx ->
                    showToc = false
                    showChrome = false
                    goChapter(idx, endOfChapter = false)
                },
                onDismiss = { showToc = false },
            )
        }
    }

    if (showCache) {
        BookCacheSheet(
            book = book,
            initialChapters = chapters,
            currentChapterIndex = chapterIndex,
            bookManager = bookManager,
            onDismiss = { showCache = false },
        )
    }

    if (showExport) {
        BookExportSheet(
            book = book,
            initialChapters = chapters,
            bookManager = bookManager,
            onOpenCache = {
                showExport = false
                showCache = true
            },
            onDismiss = { showExport = false },
        )
    }

    purifySelection?.let { selected ->
        PurificationSheet(bookManager, book, chapters.getOrNull(displayed?.index ?: chapterIndex), displayed, selected) {
            purifySelection = null
        }
    }
    if (showSettings) {
        BookReaderSettingsSheet(
            settings = settings,
            settingsStore = bookManager.readerSettingsStore,
            onUpdate = { transform -> bookManager.updateReaderSettings(transform) },
            onDismiss = { showSettings = false },
        )
    }

    if (confirmRemoveLocal) {
        LocalBookRemoveDialog(
            bookName = book.name,
            onDismiss = { confirmRemoveLocal = false },
            onConfirm = {
                confirmRemoveLocal = false
                bookManager.removeFromShelf(book.bookUrl)
                scope.launch {
                    snackbar?.showSnackbar(resources.getString(R.string.book_detail_removed_shelf))
                }
                onBack()
            },
        )
    }

    if (showResplit) {
        LocalBookResplitSheet(
            book = book,
            bookManager = bookManager,
            onApplied = { updatedBook, newChapters ->
                book = updatedBook
                chapters = newChapters
                loadedChapter = null
                chapterIndex = updatedBook.durChapterIndex.coerceIn(0, (newChapters.size - 1).coerceAtLeast(0))
                targetCharPos = updatedBook.durChapterPos
                jumpToLastPage = false
                reloadNonce++
                showResplit = false
                scope.launch {
                    snackbar?.showSnackbar(resources.getString(R.string.book_local_resplit_done, newChapters.size))
                }
            },
            onDismiss = { showResplit = false },
        )
    }

    if (showSwitchSource && !book.isLocal) {
        BookSwitchSourceSheet(
            book = book,
            bookManager = bookManager,
            switching = switchingSource,
            onSelect = { candidate ->
                switchingSource = true
                scope.launch {
                    val res = bookManager.switchSource(book, candidate, currentChapter?.title ?: chapterTitle)
                    switchingSource = false
                    showSwitchSource = false
                    showChrome = false
                    res.onSuccess { (newBook, newChapters) ->
                        book = newBook
                        chapters = newChapters
                        loadedChapter = null
                        chapterIndex = newBook.durChapterIndex.coerceIn(0, (newChapters.size - 1).coerceAtLeast(0))
                        targetCharPos = 0
                        jumpToLastPage = false
                        reloadNonce++
                        snackbar?.showSnackbar(resources.getString(R.string.book_switch_source_done, candidate.originName))
                    }.onFailure {
                        snackbar?.showSnackbar(resources.getString(R.string.book_switch_source_failed))
                    }
                }
            },
            onDismiss = { if (!switchingSource) showSwitchSource = false },
        )
    }
}

/** Renders the page background (solid color or user-chosen image with readability scrim) edge-to-edge. */
@Composable
internal fun ReaderPageBackground(
    palette: ReaderPalette,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.background(palette.background)) {
        val imgPath = palette.bgImagePath
        if (imgPath != null) {
            AsyncImage(
                model = File(imgPath),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            if (palette.bgDimAlpha > 0.005f) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            (if (palette.isDark) Color.Black else palette.background)
                                .copy(alpha = palette.bgDimAlpha.coerceIn(0f, 0.85f)),
                        ),
                )
            }
        }
    }
}

@Composable
private fun PagedChapterSurface(
    bookName: String,
    title: String,
    body: String,
    prevChapterIndex: Int,
    prevChapterTitle: String?,
    prevChapterBody: String?,
    nextChapterIndex: Int,
    nextChapterTitle: String?,
    nextChapterBody: String?,
    settings: ReaderSettings,
    palette: ReaderPalette,
    clockText: String,
    chapterIndex: Int,
    totalChapters: Int,
    initialCharPos: Int,
    startAtLastPage: Boolean,
    chapterLoading: Boolean,
    chromeVisible: Boolean,
    speakingParaIndex: Int?,
    speakingCharOffset: Int,
    followSpeaking: Boolean,
    pendingReturnToSpeaking: Boolean,
    onReturnToSpeakingConsumed: () -> Unit,
    onPurify: (String) -> Unit,
    onVisiblePositionChanged: (Int, Int) -> Unit,
    onSpeakingPositionChanged: (Boolean) -> Unit,
    onUserNavigatedAway: () -> Unit,
    onUserReturnedToSpeaking: () -> Unit,
    onToggleChrome: () -> Unit,
    onDismissChrome: () -> Unit,
    onBindVolumeKeys: (prev: () -> Unit, next: () -> Unit) -> Unit,
    onPageChanged: (Int) -> Unit,
    onPrevChapter: () -> Unit,
    onNextChapter: () -> Unit,
) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current
    val resources = LocalResources.current
    val snackbar = LocalAppSnackbar.current
    val scope = rememberCoroutineScope()

    // Use TextUnit.Unspecified for lineHeight when measuring/drawing individual lines so Android's
    // StaticLayout first-line/middle-line trim asymmetry cannot cause uneven line gaps in 3+ line paragraphs.
    val bodyLineStyle = remember(
        settings.fontSizeSp,
        settings.letterSpacingEm,
        settings.fontWeight,
        palette.text,
    ) {
        TextStyle(
            fontSize = settings.fontSizeSp.sp,
            lineHeight = TextUnit.Unspecified,
            letterSpacing = settings.letterSpacingEm.em,
            fontWeight = settings.fontWeight.toComposeWeight(),
            color = palette.text,
        )
    }
    val titleLineStyle = remember(settings.fontSizeSp, settings.titleSizeOffsetSp, settings.titleCenter, palette.text) {
        TextStyle(
            fontSize = (settings.fontSizeSp + settings.titleSizeOffsetSp).sp,
            lineHeight = TextUnit.Unspecified,
            fontWeight = FontWeight.SemiBold,
            textAlign = if (settings.titleCenter) TextAlign.Center else TextAlign.Start,
            color = palette.text,
        )
    }
    val targetLineStepPx = with(density) { (settings.fontSizeSp * settings.lineHeightMultiplier).sp.toPx() }
    val targetTitleStepPx = with(density) { ((settings.fontSizeSp + settings.titleSizeOffsetSp) * 1.38f).sp.toPx() }

    // Edge-to-edge full-screen container so Cover/Slide/Fade pages cover status bar & nav bar seamlessly,
    // while header text stays safely below camera cutouts even in immersive mode.
    val statusTopDp = with(density) {
        val cutoutTop = WindowInsets.displayCutout.getTop(this)
        val topPx = if (settings.immersiveStatusBar) cutoutTop else maxOf(WindowInsets.statusBars.getTop(this), cutoutTop)
        topPx.toDp()
    }
    val navBottomDp = with(density) {
        if (settings.immersiveStatusBar) 0.dp else WindowInsets.navigationBars.getBottom(this).toDp()
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val hPad = settings.horizontalPaddingDp.dp
        val topBarH = 0.dp
        val footerH = if (settings.showFooterInfo) 26.dp else 0.dp
        val topPad = settings.topPaddingDp.dp
        val bottomPad = settings.bottomPaddingDp.dp

        val isTwoPage = when (settings.twoPageMode) {
            ReaderTwoPageMode.Auto -> maxWidth >= 840.dp && maxWidth > maxHeight * 1.05f
            ReaderTwoPageMode.Single -> false
            ReaderTwoPageMode.Always -> maxWidth >= 600.dp
        }
        val spineGapDp = 44.dp
        val colWidthDp: Dp
        val leftStartDp: Dp
        val rightStartDp: Dp
        val footerHorizontalPad: Dp
        if (isTwoPage) {
            val outerPad = maxOf(hPad, 28.dp)
            colWidthDp = ((maxWidth - outerPad * 2 - spineGapDp) / 2f).coerceIn(140.dp, 520.dp)
            val spreadWidth = colWidthDp * 2 + spineGapDp
            leftStartDp = ((maxWidth - spreadWidth) / 2f).coerceAtLeast(outerPad)
            rightStartDp = leftStartDp + colWidthDp + spineGapDp
            footerHorizontalPad = leftStartDp
        } else {
            val maxSingleWidth = if (maxWidth >= 600.dp) 680.dp else maxWidth
            colWidthDp = (maxWidth - hPad * 2).coerceAtMost(maxSingleWidth).coerceAtLeast(100.dp)
            leftStartDp = ((maxWidth - colWidthDp) / 2f).coerceAtLeast(hPad)
            rightStartDp = leftStartDp
            footerHorizontalPad = leftStartDp
        }

        val leftPadPx = with(density) { leftStartDp.toPx() }
        val rightPadPx = with(density) { rightStartDp.toPx() }
        val spineCenterPx = with(density) { (leftStartDp + colWidthDp + spineGapDp / 2f).toPx() }
        val availWidthPx = with(density) { colWidthDp.toPx().roundToInt().coerceAtLeast(100) }
        val availHeightPx = with(density) {
            (maxHeight - statusTopDp - navBottomDp - topBarH - footerH - topPad - bottomPad)
                .toPx().roundToInt().coerceAtLeast(120)
        }
        val paraGapPx = with(density) { settings.paragraphSpacingDp.dp.toPx() }
        val contentTopPx = with(density) { (statusTopDp + topBarH + topPad).toPx() }

        val rawPages = remember(
            title,
            body,
            availWidthPx,
            availHeightPx,
            bodyLineStyle,
            titleLineStyle,
            targetLineStepPx,
            targetTitleStepPx,
            paraGapPx,
            settings.paragraphIndent,
            settings.justifyText,
        ) {
            paginateChapter(
                measurer = measurer,
                title = title,
                body = body,
                indentSpaces = settings.paragraphIndent,
                justify = settings.justifyText,
                titleStyle = titleLineStyle,
                bodyStyle = bodyLineStyle,
                titleLineStepPx = targetTitleStepPx,
                bodyLineStepPx = targetLineStepPx,
                widthPx = availWidthPx,
                heightPx = availHeightPx,
                paragraphGapPx = paraGapPx,
            )
        }

        val prevRawPages = remember(
            prevChapterTitle,
            prevChapterBody,
            availWidthPx,
            availHeightPx,
            bodyLineStyle,
            titleLineStyle,
            targetLineStepPx,
            targetTitleStepPx,
            paraGapPx,
            settings.paragraphIndent,
            settings.justifyText,
        ) {
            if (prevChapterTitle != null && prevChapterBody != null) {
                paginateChapter(
                    measurer = measurer,
                    title = prevChapterTitle,
                    body = prevChapterBody,
                    indentSpaces = settings.paragraphIndent,
                    justify = settings.justifyText,
                    titleStyle = titleLineStyle,
                    bodyStyle = bodyLineStyle,
                    titleLineStepPx = targetTitleStepPx,
                    bodyLineStepPx = targetLineStepPx,
                    widthPx = availWidthPx,
                    heightPx = availHeightPx,
                    paragraphGapPx = paraGapPx,
                )
            } else {
                emptyList()
            }
        }
        val nextRawPages = remember(
            nextChapterTitle,
            nextChapterBody,
            availWidthPx,
            availHeightPx,
            bodyLineStyle,
            titleLineStyle,
            targetLineStepPx,
            targetTitleStepPx,
            paraGapPx,
            settings.paragraphIndent,
            settings.justifyText,
        ) {
            if (nextChapterTitle != null && nextChapterBody != null) {
                paginateChapter(
                    measurer = measurer,
                    title = nextChapterTitle,
                    body = nextChapterBody,
                    indentSpaces = settings.paragraphIndent,
                    justify = settings.justifyText,
                    titleStyle = titleLineStyle,
                    bodyStyle = bodyLineStyle,
                    titleLineStepPx = targetTitleStepPx,
                    bodyLineStepPx = targetLineStepPx,
                    widthPx = availWidthPx,
                    heightPx = availHeightPx,
                    paragraphGapPx = paraGapPx,
                )
            } else {
                emptyList()
            }
        }

        val pages = remember(rawPages, isTwoPage) { buildReaderSpreads(rawPages, isTwoPage) }
        val prevPages = remember(prevRawPages, isTwoPage) { buildReaderSpreads(prevRawPages, isTwoPage) }
        val nextPages = remember(nextRawPages, isTwoPage) { buildReaderSpreads(nextRawPages, isTwoPage) }

        val hasPrev = prevChapterIndex >= 0
        val hasNext = nextChapterIndex >= 0
        val prevOffset = if (hasPrev) 1 else 0
        val totalPagerPages = pages.size + prevOffset + (if (hasNext) 1 else 0)

        val targetRealPage = remember(chapterIndex, rawPages, pages, isTwoPage, initialCharPos, startAtLastPage) {
            when {
                startAtLastPage -> pages.lastIndex
                (followSpeaking || pendingReturnToSpeaking) && speakingParaIndex != null -> {
                    val rawIdx = findSpeakingPageIndex(rawPages, speakingParaIndex, speakingCharOffset)
                    if (rawIdx >= 0) (if (isTwoPage) rawIdx / 2 else rawIdx).coerceIn(0, pages.lastIndex)
                    else {
                        val posRaw = rawPages.indexOfLast { it.startCharOffset <= initialCharPos }.coerceIn(0, rawPages.lastIndex)
                        (if (isTwoPage) posRaw / 2 else posRaw).coerceIn(0, pages.lastIndex)
                    }
                }
                else -> {
                    val posRaw = rawPages.indexOfLast { it.startCharOffset <= initialCharPos }.coerceIn(0, rawPages.lastIndex)
                    (if (isTwoPage) posRaw / 2 else posRaw).coerceIn(0, pages.lastIndex)
                }
            }
        }

        // Key PagerState on chapterIndex so crossing a chapter sentinel swaps directly onto frame 0 of the
        // pixel-identical target page (first page of next chapter or last page of previous chapter) with zero flash.
        key(chapterIndex, body, title) {
        val pagerState = rememberPagerState(
            initialPage = (targetRealPage + prevOffset).coerceIn(0, (totalPagerPages - 1).coerceAtLeast(0)),
            pageCount = { totalPagerPages.coerceAtLeast(1) },
        )

        // Track target page with a monotonic turnToken so rapid consecutive taps never deadlock turnAnimating,
        // never snap backward, and animate seamlessly across chapter boundaries.
        var targetPage by remember(pages.size, prevOffset) { mutableIntStateOf(pagerState.currentPage) }
        var turnJob by remember { mutableStateOf<Job?>(null) }
        var turnToken by remember { mutableIntStateOf(0) }
        var turnAnimating by remember { mutableStateOf(false) }
        var autoFollowTargetPage by remember { mutableStateOf<Int?>(null) }

        val latestChapterLoading by rememberUpdatedState(chapterLoading)
        val latestSpeakingPara by rememberUpdatedState(speakingParaIndex)
        val latestSpeakingChar by rememberUpdatedState(speakingCharOffset)
        val latestOnUserNavigatedAway by rememberUpdatedState(onUserNavigatedAway)
        val latestOnUserReturnedToSpeaking by rememberUpdatedState(onUserReturnedToSpeaking)
        val latestPendingReturn by rememberUpdatedState(pendingReturnToSpeaking)
        val latestOnReturnConsumed by rememberUpdatedState(onReturnToSpeakingConsumed)
        val pagerDragged by pagerState.interactionSource.collectIsDraggedAsState()

        LaunchedEffect(pagerDragged) {
            if (pagerDragged) autoFollowTargetPage = null
        }

        LaunchedEffect(pagerState.isScrollInProgress, pagerState.settledPage) {
            if (!pagerState.isScrollInProgress && !turnAnimating) {
                targetPage = pagerState.settledPage.coerceIn(0, (totalPagerPages - 1).coerceAtLeast(0))
            }
        }

        fun turnTo(next: Int) {
            val clamped = next.coerceIn(0, (totalPagerPages - 1).coerceAtLeast(0))
            val myToken = ++turnToken
            targetPage = clamped
            turnJob?.cancel()
            turnAnimating = true
            turnJob = scope.launch {
                try {
                    if (settings.pageAnim == PageAnimMode.None) {
                        pagerState.scrollToPage(clamped)
                    } else {
                        // Glide continuously from the current fractional offset to the new target page
                        // without snapping/stopping mid-flight, keeping rapid taps completely fluid.
                        pagerState.animateScrollToPage(
                            page = clamped,
                            animationSpec = tween(durationMillis = 190, easing = EaseOutCubic),
                        )
                    }
                } finally {
                    if (turnToken == myToken) {
                        turnAnimating = false
                    }
                }
            }
        }

        fun findSpeakingSpreadIndex(paraIdx: Int?, charOff: Int): Int {
            val rawIdx = findSpeakingPageIndex(rawPages, paraIdx, charOff)
            if (rawIdx < 0) return -1
            return (if (isTwoPage) rawIdx / 2 else rawIdx).coerceIn(0, pages.lastIndex)
        }

        fun notifyManualTurn(targetPagerIndex: Int) {
            autoFollowTargetPage = null
            val spPage = findSpeakingSpreadIndex(latestSpeakingPara, latestSpeakingChar)
            if (spPage >= 0) {
                val destReal = targetPagerIndex - prevOffset
                if (destReal != spPage) latestOnUserNavigatedAway()
                else latestOnUserReturnedToSpeaking()
            }
        }

        fun turnPrev() {
            val minReal = prevOffset
            val rawBase = if (turnJob?.isActive == true || turnAnimating) targetPage else pagerState.currentPage
            when {
                rawBase > minReal -> {
                    val dest = rawBase - 1
                    notifyManualTurn(dest)
                    turnTo(dest)
                }
                hasPrev && rawBase > 0 -> {
                    if (!latestChapterLoading) {
                        notifyManualTurn(0)
                        turnTo(0)
                    }
                }
                !hasPrev -> {
                    autoFollowTargetPage = null
                    latestOnUserNavigatedAway()
                    onPrevChapter()
                }
            }
        }

        fun turnNext() {
            val maxReal = prevOffset + pages.lastIndex
            val nextSentinel = prevOffset + pages.size
            val rawBase = if (turnJob?.isActive == true || turnAnimating) targetPage else pagerState.currentPage
            when {
                rawBase < maxReal -> {
                    val dest = rawBase + 1
                    notifyManualTurn(dest)
                    turnTo(dest)
                }
                hasNext && rawBase < nextSentinel -> {
                    if (!latestChapterLoading) {
                        notifyManualTurn(nextSentinel)
                        turnTo(nextSentinel)
                    }
                }
                !hasNext -> {
                    autoFollowTargetPage = null
                    latestOnUserNavigatedAway()
                    onNextChapter()
                }
            }
        }

        val latestChromeVisible by rememberUpdatedState(chromeVisible)
        val latestTurnAnimating by rememberUpdatedState(turnAnimating)
        val latestTurnPrev by rememberUpdatedState(::turnPrev)
        val latestTurnNext by rememberUpdatedState(::turnNext)
        val latestToggleChrome by rememberUpdatedState(onToggleChrome)
        val latestDismissChrome by rememberUpdatedState(onDismissChrome)

        LaunchedEffect(pagerState, pages.size, prevOffset, settings.pageAnim) {
            onBindVolumeKeys({ latestTurnPrev() }, { latestTurnNext() })
        }

        // Re-align page index only when typography/layout settings change pages.size within the same chapter.
        LaunchedEffect(pages.size) {
            val dest = (targetRealPage + prevOffset).coerceIn(0, (totalPagerPages - 1).coerceAtLeast(0))
            if (pagerState.currentPage != dest && !turnAnimating) {
                targetPage = dest
                pagerState.scrollToPage(dest)
            }
        }

        LaunchedEffect(pagerState.settledPage, hasPrev, hasNext, pages.size) {
            val p = pagerState.settledPage
            val wasAutoFollow = autoFollowTargetPage == p || latestPendingReturn
            if (autoFollowTargetPage == p) {
                autoFollowTargetPage = null
            }
            when {
                hasPrev && p == 0 -> {
                    if (!wasAutoFollow && latestSpeakingPara != null) latestOnUserNavigatedAway()
                    onPrevChapter()
                }
                hasNext && p == prevOffset + pages.size -> {
                    if (!wasAutoFollow && latestSpeakingPara != null) latestOnUserNavigatedAway()
                    onNextChapter()
                }
                else -> {
                    val realIdx = (p - prevOffset).coerceIn(0, pages.lastIndex)
                    val spread = pages[realIdx]
                    val slice = spread.left
                    onPageChanged(slice.startCharOffset)
                    val firstPara = slice.lines.firstOrNull()?.paraIndex ?: -1
                    val startTtsOffset = if (slice.isTitlePage) -1 else slice.ttsStartCharOffset
                    onVisiblePositionChanged(firstPara, startTtsOffset)
                    val spPage = findSpeakingSpreadIndex(latestSpeakingPara, latestSpeakingChar)
                    if (spPage >= 0 && !wasAutoFollow && autoFollowTargetPage == null) {
                        if (realIdx != spPage) latestOnUserNavigatedAway()
                        else latestOnUserReturnedToSpeaking()
                    }
                }
            }
        }

        LaunchedEffect(pagerState.settledPage, speakingParaIndex, speakingCharOffset, pages.size, prevOffset) {
            if (speakingParaIndex == null || pages.isEmpty()) {
                onSpeakingPositionChanged(true)
            } else {
                val realIdx = (pagerState.settledPage - prevOffset).coerceIn(0, pages.lastIndex)
                val spPage = findSpeakingSpreadIndex(speakingParaIndex, speakingCharOffset)
                onSpeakingPositionChanged(spPage < 0 || realIdx == spPage)
            }
        }

        // Explicit one-shot return ("回到朗读位置" / NarrationPlayer "原文"): always jumps even when
        // auto-follow is disabled or a page turn / fling is currently in progress.
        LaunchedEffect(pendingReturnToSpeaking, speakingParaIndex, speakingCharOffset, pages.size, prevOffset) {
            if (!pendingReturnToSpeaking || speakingParaIndex == null || pages.isEmpty()) return@LaunchedEffect
            val matchingRealPage = findSpeakingSpreadIndex(speakingParaIndex, speakingCharOffset)
            if (matchingRealPage < 0) return@LaunchedEffect
            val dest = (matchingRealPage + prevOffset).coerceIn(0, (totalPagerPages - 1).coerceAtLeast(0))
            targetPage = dest
            turnJob?.cancel()
            turnAnimating = false
            if (pagerState.currentPage != dest || abs(pagerState.currentPageOffsetFraction) > 0.001f) {
                autoFollowTargetPage = dest
                if (abs(pagerState.currentPage - dest) <= 1 && settings.pageAnim != PageAnimMode.None) {
                    turnTo(dest)
                } else {
                    pagerState.scrollToPage(dest)
                    autoFollowTargetPage = null
                }
            } else {
                autoFollowTargetPage = null
            }
            latestOnReturnConsumed()
        }

        // Auto-turn to the exact page covering the spoken character offset when follow-page is active.
        LaunchedEffect(speakingParaIndex, speakingCharOffset, followSpeaking, pages.size, prevOffset) {
            if (!followSpeaking || speakingParaIndex == null || pages.isEmpty()) return@LaunchedEffect
            val matchingRealPage = findSpeakingSpreadIndex(speakingParaIndex, speakingCharOffset)
            if (matchingRealPage < 0) return@LaunchedEffect
            val dest = (matchingRealPage + prevOffset).coerceIn(0, (totalPagerPages - 1).coerceAtLeast(0))
            if (pagerState.currentPage != dest && (!pagerState.isScrollInProgress || autoFollowTargetPage != null)) {
                autoFollowTargetPage = dest
                if (abs(pagerState.currentPage - dest) <= 1 && settings.pageAnim != PageAnimMode.None) {
                    turnTo(dest)
                } else {
                    turnJob?.cancel()
                    turnAnimating = false
                    targetPage = dest
                    pagerState.scrollToPage(dest)
                    autoFollowTargetPage = null
                }
            }
        }

        val shadowWidthPx = with(density) { 20.dp.toPx() }
        val statusTopPx = with(density) { statusTopDp.toPx() }
        val navBottomPx = with(density) { navBottomDp.toPx() }

        // Long-press text selection state: compute char hit boxes LAZILY only on long-press so page turns do zero extra work.
        var selection by remember(title, pages.size, pagerState.settledPage) { mutableStateOf<IntRange?>(null) }
        var selectionCharBoxes by remember(title, pages.size, pagerState.settledPage) {
            mutableStateOf<List<ReaderCharBox>>(emptyList())
        }
        val activeRealIdx = (pagerState.settledPage - prevOffset).coerceIn(0, pages.lastIndex)
        val activeSpread = pages.getOrNull(activeRealIdx)
        val latestBuildCharBoxes by rememberUpdatedState {
            val spread = activeSpread
            if (spread == null) {
                emptyList()
            } else {
                val leftBoxes = buildPageCharBoxes(
                    slice = spread.left,
                    measurer = measurer,
                    titleStyle = titleLineStyle,
                    bodyStyle = bodyLineStyle,
                    titleCenter = settings.titleCenter,
                    hPadPx = leftPadPx,
                    contentTopPx = contentTopPx,
                    availWidthPx = availWidthPx,
                )
                val rightSlice = spread.right
                if (rightSlice == null) {
                    leftBoxes
                } else {
                    leftBoxes + buildPageCharBoxes(
                        slice = rightSlice,
                        measurer = measurer,
                        titleStyle = titleLineStyle,
                        bodyStyle = bodyLineStyle,
                        titleCenter = settings.titleCenter,
                        hPadPx = rightPadPx,
                        contentTopPx = contentTopPx,
                        availWidthPx = availWidthPx,
                    )
                }
            }
        }
        val latestSelection by rememberUpdatedState(selection)
        val longPressMaxDistPx = with(density) { 44.dp.toPx() }

        BackHandler(enabled = selection != null) {
            selection = null
            selectionCharBoxes = emptyList()
        }

        // Observe taps and long-presses in PointerEventPass.Initial so rapid clicks during a page-turn animation
        // are never eaten by HorizontalPager, while real drags still swipe normally and long-press enters selection.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    val slop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        val firstEvent = awaitPointerEvent(PointerEventPass.Initial)
                        if (latestSelection != null) return@awaitEachGesture
                        val down = firstEvent.changes.firstOrNull { it.pressed && !it.previousPressed }
                            ?: return@awaitEachGesture
                        if (firstEvent.changes.size != 1) return@awaitEachGesture
                        val downId = down.id
                        val downPos = down.position
                        val downTime = System.currentTimeMillis()
                        // If a tap-turn animation or settle is currently mid-flight, consume the pointer in Initial pass so
                        // HorizontalPager's internal scrollable cannot hijack it and snap backward on pointer up.
                        val interceptedMidTurn = latestTurnAnimating ||
                            pagerState.isScrollInProgress ||
                            abs(pagerState.currentPageOffsetFraction) > 0.001f
                        if (interceptedMidTurn) {
                            down.consume()
                        }
                        var isTap = true
                        var triggeredLongPress = false
                        val longPressJob = scope.launch {
                            delay(380L)
                            if (isTap && !latestChromeVisible && !interceptedMidTurn) {
                                val boxes = latestBuildCharBoxes()
                                val hit = findNearestCharIndex(boxes, downPos, longPressMaxDistPx)
                                if (hit >= 0) {
                                    triggeredLongPress = true
                                    isTap = false
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    selectionCharBoxes = boxes
                                    selection = findClauseRange(boxes, hit)
                                }
                            }
                        }
                        try {
                            while (true) {
                                val ev = awaitPointerEvent(PointerEventPass.Initial)
                                if (ev.changes.size > 1) {
                                    isTap = false
                                    longPressJob.cancel()
                                }
                                val change = ev.changes.firstOrNull { it.id == downId } ?: break
                                if (interceptedMidTurn) {
                                    change.consume()
                                }
                                if ((change.position - downPos).getDistance() > slop) {
                                    isTap = false
                                    longPressJob.cancel()
                                }
                                if (!change.pressed) {
                                    longPressJob.cancel()
                                    val dx = change.position.x - downPos.x
                                    if (isTap && !triggeredLongPress && System.currentTimeMillis() - downTime < 340L) {
                                        if (latestChromeVisible) {
                                            latestDismissChrome()
                                        } else {
                                            val width = size.width.toFloat()
                                            when {
                                                downPos.x < width * 0.34f -> latestTurnPrev()
                                                downPos.x > width * 0.66f -> latestTurnNext()
                                                else -> latestToggleChrome()
                                            }
                                        }
                                    } else if (interceptedMidTurn && !latestChromeVisible && abs(dx) > slop * 1.5f) {
                                        // Allow quick flicks initiated during a turn animation to continue turning cleanly.
                                        if (dx < 0f) latestTurnNext() else latestTurnPrev()
                                    }
                                    break
                                }
                            }
                        } finally {
                            longPressJob.cancel()
                        }
                    }
                },
        ) {
            // Disable HorizontalPager touch-scroll while a tap-turn animation is in flight so ScrollableNode's
            // awaitFirstDown(requireUnconsumed = false) can NEVER cancel animateScrollToPage on rapid taps.
            HorizontalPager(
                state = pagerState,
                beyondViewportPageCount = 1,
                userScrollEnabled = selection == null && !turnAnimating,
                modifier = Modifier.fillMaxSize(),
            ) { pageIdx ->
                val isPrevSentinel = hasPrev && pageIdx == 0
                val isNextSentinel = hasNext && pageIdx == prevOffset + pages.size
                val realIdx = (pageIdx - prevOffset).coerceIn(0, pages.lastIndex)

                // Read pageOffset strictly inside draw/graphicsLayer phases so animation frames trigger ZERO recompositions.
                val pageModifier = when (settings.pageAnim) {
                    PageAnimMode.Cover -> {
                        Modifier
                            .fillMaxSize()
                            // Higher page indices always sit underneath lower ones in Cover mode (constant, zero state read).
                            .zIndex(-pageIdx.toFloat())
                            .graphicsLayer {
                                val pageOffset = (pagerState.currentPage - pageIdx) + pagerState.currentPageOffsetFraction
                                clip = false
                                if (pageOffset < 0f) {
                                    // Incoming page stays anchored underneath edge-to-edge.
                                    translationX = pageOffset * size.width
                                }
                            }
                            .drawWithContent {
                                drawContent()
                                val pageOffset = (pagerState.currentPage - pageIdx) + pagerState.currentPageOffsetFraction
                                // Subtle right-edge page cast shadow ONLY along the vertical page fold — never at top/bottom!
                                if (pageOffset > 0.002f && pageOffset < 0.998f) {
                                    drawRect(
                                        brush = Brush.horizontalGradient(
                                            colors = listOf(Color.Black.copy(alpha = 0.20f), Color.Transparent),
                                            startX = size.width,
                                            endX = size.width + shadowWidthPx,
                                        ),
                                        topLeft = Offset(size.width, 0f),
                                        size = Size(shadowWidthPx, size.height),
                                    )
                                } else if (pageOffset < -0.002f && pageOffset > -1.0f) {
                                    // Gentle depth dimming on the page underneath that lifts smoothly as top page moves away.
                                    val dim = (abs(pageOffset) * 0.14f).coerceIn(0f, 0.14f)
                                    drawRect(color = Color.Black.copy(alpha = dim))
                                }
                            }
                    }
                    PageAnimMode.Fade -> {
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val pageOffset = (pagerState.currentPage - pageIdx) + pagerState.currentPageOffsetFraction
                                translationX = pageOffset * size.width
                                alpha = (1f - abs(pageOffset)).coerceIn(0f, 1f)
                            }
                    }
                    else -> Modifier.fillMaxSize()
                }

                Box(pageModifier) {
                    // Full-bleed edge-to-edge paper/image background on every individual page (covers status & nav bars!)
                    ReaderPageBackground(palette = palette, modifier = Modifier.fillMaxSize())

                    val renderSpread: ReaderSpread?
                    val renderTitle: String
                    val renderChapterIndex: Int
                    val renderPageCount: Int
                    when {
                        isPrevSentinel -> {
                            renderSpread = prevPages.lastOrNull()
                            renderTitle = prevChapterTitle.orEmpty()
                            renderChapterIndex = prevChapterIndex
                            renderPageCount = prevRawPages.size.coerceAtLeast(1)
                        }
                        isNextSentinel -> {
                            renderSpread = nextPages.firstOrNull()
                            renderTitle = nextChapterTitle.orEmpty()
                            renderChapterIndex = nextChapterIndex
                            renderPageCount = nextRawPages.size.coerceAtLeast(1)
                        }
                        else -> {
                            renderSpread = pages[realIdx]
                            renderTitle = title
                            renderChapterIndex = chapterIndex
                            renderPageCount = rawPages.size.coerceAtLeast(1)
                        }
                    }

                    if (renderSpread == null) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = palette.muted)
                        }
                    } else {
                        // Pre-measure every line/glyph run once per spread so page-turn frames do zero TextMeasurer work.
                        val pageRuns = remember(
                            renderSpread,
                            titleLineStyle,
                            bodyLineStyle,
                            settings.titleCenter,
                            leftPadPx,
                            rightPadPx,
                            contentTopPx,
                            availWidthPx,
                        ) {
                            val leftRuns = buildPageTextRuns(
                                slice = renderSpread.left,
                                measurer = measurer,
                                titleStyle = titleLineStyle,
                                bodyStyle = bodyLineStyle,
                                titleCenter = settings.titleCenter,
                                hPadPx = leftPadPx,
                                contentTopPx = contentTopPx,
                                availWidthPx = availWidthPx,
                            )
                            val rightSlice = renderSpread.right
                            if (rightSlice == null) {
                                leftRuns
                            } else {
                                leftRuns + buildPageTextRuns(
                                    slice = rightSlice,
                                    measurer = measurer,
                                    titleStyle = titleLineStyle,
                                    bodyStyle = bodyLineStyle,
                                    titleCenter = settings.titleCenter,
                                    hPadPx = rightPadPx,
                                    contentTopPx = contentTopPx,
                                    availWidthPx = availWidthPx,
                                )
                            }
                        }
                        val emphasis = settings.narrationEmphasis()
                        val activePara = speakingParaIndex.takeIf { renderChapterIndex == chapterIndex }
                        val spineLineColor = palette.muted.copy(alpha = if (palette.isDark) 0.14f else 0.12f)
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            if (isTwoPage) {
                                val topY = contentTopPx
                                val bottomY = (size.height - navBottomPx - with(density) { footerH.toPx() } - with(density) { bottomPad.toPx() })
                                    .coerceAtLeast(topY)
                                drawLine(
                                    color = spineLineColor,
                                    start = Offset(spineCenterPx, topY),
                                    end = Offset(spineCenterPx, bottomY),
                                    strokeWidth = 1.dp.toPx(),
                                )
                            }
                            for (run in pageRuns) {
                                drawText(run.layout, topLeft = run.topLeft,
                                    color = if (run.paraIndex == activePara) emphasis else Color.Unspecified)
                            }
                        }

                        // Per-page footer moves naturally with the page during Cover/Slide turns!
                        if (settings.showFooterInfo) {
                            val renderPageIdx = renderSpread.endPageIndex
                            val pagePct = formatReadingProgress(renderChapterIndex, renderPageIdx, renderPageCount, totalChapters)
                            val pageLabel = if (isTwoPage && renderSpread.right != null) {
                                "${renderSpread.startPageIndex + 1}–${renderSpread.endPageIndex + 1}/$renderPageCount"
                            } else {
                                stringResource(R.string.book_reader_page_indicator, renderSpread.startPageIndex + 1, renderPageCount)
                            }
                            ReaderStatusFooter(
                                leftLabel = clockText,
                                rightLabel = "$pageLabel · $pagePct",
                                color = palette.muted.copy(alpha = 0.72f),
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .padding(bottom = navBottomDp, start = footerHorizontalPad, end = footerHorizontalPad)
                                    .height(footerH),
                            )
                        }
                    }
                }
            }

            val activeSel = selection
            if (activeSel != null && selectionCharBoxes.isNotEmpty()) {
                ReaderSelectionOverlay(
                    boxes = selectionCharBoxes,
                    selection = activeSel,
                    palette = palette,
                    safeTopPx = statusTopPx,
                    safeBottomPx = navBottomPx,
                    showSelectPage = true,
                    onSelectionChange = { selection = it },
                    onPurify = {
                        onPurify(extractSelectedText(selectionCharBoxes, activeSel))
                        selection = null
                        selectionCharBoxes = emptyList()
                    },
                    onCopy = {
                        val picked = extractSelectedText(selectionCharBoxes, activeSel)
                        if (picked.isNotEmpty()) {
                            val cm = context.getSystemService(ClipboardManager::class.java)
                            cm?.setPrimaryClip(ClipData.newPlainText(bookName, picked))
                            scope.launch {
                                snackbar?.showSnackbar(resources.getString(R.string.book_selection_copied))
                            }
                        }
                        selection = null
                        selectionCharBoxes = emptyList()
                    },
                    onSelectParagraph = {
                        val para = selectionCharBoxes.getOrNull(activeSel.first)?.paraIndex
                        if (para != null) {
                            val firstIdx = selectionCharBoxes.indexOfFirst { it.paraIndex == para }
                            val lastIdx = selectionCharBoxes.indexOfLast { it.paraIndex == para }
                            if (firstIdx >= 0 && lastIdx >= firstIdx) {
                                selection = firstIdx..lastIdx
                            }
                        }
                    },
                    onSelectPage = {
                        selection = 0..selectionCharBoxes.lastIndex
                    },
                    onShare = {
                        val picked = extractSelectedText(selectionCharBoxes, activeSel)
                        if (picked.isNotEmpty()) {
                            val quote = resources.getString(R.string.book_selection_share_quote, picked, bookName)
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, quote)
                            }
                            runCatching { context.startActivity(Intent.createChooser(intent, null)) }
                        }
                        selection = null
                        selectionCharBoxes = emptyList()
                    },
                    onDismiss = {
                        selection = null
                        selectionCharBoxes = emptyList()
                    },
                )
            }
        }
        }
    }
}

@Composable
private fun ScrollChapterSurface(
    initialCharPos: Int,
    onPosition: (Int) -> Unit,
    bookName: String,
    title: String,
    body: String,
    settings: ReaderSettings,
    palette: ReaderPalette,
    clockText: String,
    chapterIndex: Int,
    totalChapters: Int,
    chapterProgressPct: Float,
    chromeVisible: Boolean,
    speakingParaIndex: Int?,
    followSpeaking: Boolean,
    pendingReturnToSpeaking: Boolean,
    onReturnToSpeakingConsumed: () -> Unit,
    onPurify: (String) -> Unit,
    onVisiblePositionChanged: (Int, Int) -> Unit,
    onSpeakingPositionChanged: (Boolean) -> Unit,
    onUserNavigatedAway: () -> Unit,
    onUserReturnedToSpeaking: () -> Unit,
    onToggleChrome: () -> Unit,
    onDismissChrome: () -> Unit,
    onBindVolumeKeys: (prev: () -> Unit, next: () -> Unit) -> Unit,
    onPrevChapter: () -> Unit,
    onNextChapter: () -> Unit,
) {
    val paragraphs = remember(body, settings.paragraphIndent) {
        formatParagraphs(body, settings.paragraphIndent)
    }
    val ttsParaOffsets = remember(body) {
        val clean = body.replace("\r\n", "\n")
            .split('\n')
            .map { it.trim { ch -> ch <= ' ' || ch == '\u3000' } }
            .filter { it.isNotEmpty() }
        IntArray(clean.size).also { offsets ->
            var acc = 0
            for (i in clean.indices) {
                offsets[i] = acc
                acc += clean[i].length + 1
            }
        }
    }
    val listState = rememberLazyListState()
    val dragged by listState.interactionSource.collectIsDraggedAsState()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current
    val resources = LocalResources.current
    val snackbar = LocalAppSnackbar.current
    val latestOnUserNavigatedAway by rememberUpdatedState(onUserNavigatedAway)
    val latestOnUserReturnedToSpeaking by rememberUpdatedState(onUserReturnedToSpeaking)
    val latestOnReturnConsumed by rememberUpdatedState(onReturnToSpeakingConsumed)
    LaunchedEffect(chapterIndex, title, body) {
        if (!(followSpeaking || pendingReturnToSpeaking) || speakingParaIndex == null) {
            val target = if (initialCharPos == 0) 0 else ttsParaOffsets.indexOfLast { it <= initialCharPos } + 1
            listState.scrollToItem(target)
        }
    }
    LaunchedEffect(listState.firstVisibleItemIndex, chapterIndex, body) {
        delay(250)
        onPosition(ttsParaOffsets.getOrNull(listState.firstVisibleItemIndex - 1) ?: 0)
    }
    LaunchedEffect(dragged, speakingParaIndex) {
        if (dragged && speakingParaIndex != null) latestOnUserNavigatedAway()
    }
    LaunchedEffect(listState.firstVisibleItemIndex) {
        // item 0 is title (-1), item 1..N are body paragraphs (0..N-1).
        val firstPara = (listState.firstVisibleItemIndex - 1).coerceAtLeast(-1)
        val ttsOffset = if (firstPara < 0) -1 else ttsParaOffsets.getOrElse(firstPara) { 0 }
        onVisiblePositionChanged(firstPara, ttsOffset)
    }
    LaunchedEffect(listState.firstVisibleItemIndex, speakingParaIndex, paragraphs.size) {
        if (speakingParaIndex == null) {
            onSpeakingPositionChanged(true)
        } else {
            val targetItem = if (speakingParaIndex < 0) 0 else (speakingParaIndex + 1).coerceIn(0, paragraphs.size)
            val visible = listState.layoutInfo.visibleItemsInfo.any { it.index == targetItem }
            onSpeakingPositionChanged(visible)
            if (visible && !followSpeaking && dragged) latestOnUserReturnedToSpeaking()
        }
    }
    LaunchedEffect(pendingReturnToSpeaking, speakingParaIndex, paragraphs.size) {
        if (!pendingReturnToSpeaking || speakingParaIndex == null) return@LaunchedEffect
        val targetItem = if (speakingParaIndex < 0) 0 else (speakingParaIndex + 1).coerceIn(0, paragraphs.size)
        listState.scrollToItem(targetItem)
        latestOnReturnConsumed()
    }
    LaunchedEffect(speakingParaIndex, followSpeaking, paragraphs.size) {
        if (!followSpeaking || speakingParaIndex == null) return@LaunchedEffect
        val targetItem = if (speakingParaIndex < 0) 0 else (speakingParaIndex + 1).coerceIn(0, paragraphs.size)
        if (!listState.isScrollInProgress) {
            listState.animateScrollToItem(targetItem)
        }
    }

    var selectedParaIdx by remember(chapterIndex, title) { mutableStateOf<Int?>(null) }
    var selectedRange by remember(chapterIndex, title) { mutableStateOf<IntRange?>(null) }
    var selectedParaBoxes by remember(chapterIndex, title) { mutableStateOf<List<ReaderCharBox>>(emptyList()) }

    BackHandler(enabled = selectedParaIdx != null) {
        selectedParaIdx = null
        selectedRange = null
    }

    val bodyLineStyle = remember(
        settings.fontSizeSp,
        settings.letterSpacingEm,
        settings.fontWeight,
        palette.text,
    ) {
        TextStyle(
            fontSize = settings.fontSizeSp.sp,
            lineHeight = TextUnit.Unspecified,
            letterSpacing = settings.letterSpacingEm.em,
            fontWeight = settings.fontWeight.toComposeWeight(),
            color = palette.text,
        )
    }
    val targetLineStepPx = with(density) { (settings.fontSizeSp * settings.lineHeightMultiplier).sp.toPx() }
    val titleStyle = remember(settings.fontSizeSp, settings.titleSizeOffsetSp, settings.titleCenter, palette.text) {
        TextStyle(
            fontSize = (settings.fontSizeSp + settings.titleSizeOffsetSp).sp,
            lineHeight = ((settings.fontSizeSp + settings.titleSizeOffsetSp) * 1.38f).sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = if (settings.titleCenter) TextAlign.Center else TextAlign.Start,
            color = palette.text,
        )
    }
    val hPad = settings.horizontalPaddingDp.dp
    val statusTopDp = with(density) {
        val cutoutTop = WindowInsets.displayCutout.getTop(this)
        val topPx = if (settings.immersiveStatusBar) cutoutTop else maxOf(WindowInsets.statusBars.getTop(this), cutoutTop)
        topPx.toDp()
    }
    val navBottomDp = with(density) {
        if (settings.immersiveStatusBar) 0.dp else WindowInsets.navigationBars.getBottom(this).toDp()
    }
    val measurer = rememberTextMeasurer()
    val latestChromeVisible by rememberUpdatedState(chromeVisible)

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val scrollEffectiveHPad = if (maxWidth >= 600.dp) {
            maxOf(hPad, (maxWidth - 680.dp) / 2f)
        } else {
            hPad
        }
        val availWidthPx = with(density) { (maxWidth - scrollEffectiveHPad * 2).toPx().roundToInt().coerceAtLeast(100) }
        val scrollStepPx = with(density) { maxHeight.toPx() * 0.80f }

        LaunchedEffect(listState, scrollStepPx) {
            onBindVolumeKeys(
                {
                    latestOnUserNavigatedAway()
                    scope.launch { listState.animateScrollBy(-scrollStepPx) }
                },
                {
                    latestOnUserNavigatedAway()
                    scope.launch { listState.animateScrollBy(scrollStepPx) }
                },
            )
        }

        LazyColumn(
            state = listState,
            userScrollEnabled = selectedParaIdx == null,
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(scrollStepPx) {
                    detectTapGestures { offset ->
                        if (selectedParaIdx != null) {
                            selectedParaIdx = null
                            selectedRange = null
                        } else if (latestChromeVisible) {
                            onDismissChrome()
                        } else {
                            val h = size.height.toFloat()
                            when {
                                offset.y < h * 0.30f -> {
                                    latestOnUserNavigatedAway()
                                    scope.launch { listState.animateScrollBy(-scrollStepPx) }
                                }
                                offset.y > h * 0.70f -> {
                                    latestOnUserNavigatedAway()
                                    scope.launch { listState.animateScrollBy(scrollStepPx) }
                                }
                                else -> onToggleChrome()
                            }
                        }
                    }
                },
            contentPadding = PaddingValues(
                start = scrollEffectiveHPad,
                end = scrollEffectiveHPad,
                top = statusTopDp + settings.topPaddingDp.dp,
                bottom = navBottomDp + settings.bottomPaddingDp.dp + if (settings.showFooterInfo) 32.dp else 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(settings.paragraphSpacingDp.dp),
        ) {
            item(key = "title") {
                Text(
                    text = title,
                    style = titleStyle,
                    color = if (speakingParaIndex == -1) settings.narrationEmphasis() else Color.Unspecified,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                )
            }
            items(paragraphs.size, key = { it }) { idx ->
                val isSelectedPara = selectedParaIdx == idx
                val isSpeakingPara = speakingParaIndex == idx
                val emphasis = settings.narrationEmphasis()
                Box(Modifier.fillMaxWidth()) {
                    UniformParagraphCanvas(
                        paraIndex = idx,
                        text = paragraphs[idx],
                        style = if (isSpeakingPara) bodyLineStyle.copy(color = emphasis) else bodyLineStyle,
                        targetLineStepPx = targetLineStepPx,
                        justify = settings.justifyText,
                        measurer = measurer,
                        widthPx = availWidthPx,
                        selection = if (isSelectedPara) selectedRange else null,
                        onLongPressSelect = { boxes, range ->
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onDismissChrome()
                            selectedParaBoxes = boxes
                            selectedParaIdx = idx
                            selectedRange = range
                        },
                        onSelectionChange = { newRange -> selectedRange = newRange },
                        onDismissSelection = {
                            selectedParaIdx = null
                            selectedRange = null
                        },
                    )
                }
            }
            item(key = "nav") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 24.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    FilledTonalButton(
                        onClick = onPrevChapter,
                        enabled = chapterIndex > 0,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.book_reader_prev_chapter))
                    }
                    Button(
                        onClick = onNextChapter,
                        enabled = totalChapters > 0 && chapterIndex < totalChapters - 1,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.book_reader_next_chapter))
                    }
                }
            }
        }

        if (settings.showFooterInfo) {
            val pctText = if (chapterProgressPct > 0f && chapterProgressPct < 0.1f) "0.1%"
            else String.format(Locale.US, "%.1f%%", chapterProgressPct)
            ReaderStatusFooter(
                leftLabel = clockText,
                rightLabel = pctText,
                color = palette.muted.copy(alpha = 0.72f),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(palette.background.copy(alpha = if (palette.bgImagePath != null) 0f else 0.9f))
                    .padding(bottom = navBottomDp, start = hPad, end = hPad)
                    .height(26.dp),
            )
        }

        val activeScrollRange = selectedRange
        if (selectedParaIdx != null && activeScrollRange != null && selectedParaBoxes.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = navBottomDp + 44.dp),
            ) {
                ReaderSelectionToolbar(
                    palette = palette,
                    showSelectPage = false,
                    onPurify = {
                        onPurify(extractSelectedText(selectedParaBoxes, activeScrollRange))
                        selectedParaIdx = null
                        selectedRange = null
                    },
                    onCopy = {
                        val picked = extractSelectedText(selectedParaBoxes, activeScrollRange)
                        if (picked.isNotEmpty()) {
                            val cm = context.getSystemService(ClipboardManager::class.java)
                            cm?.setPrimaryClip(ClipData.newPlainText(bookName, picked))
                            scope.launch {
                                snackbar?.showSnackbar(resources.getString(R.string.book_selection_copied))
                            }
                        }
                        selectedParaIdx = null
                        selectedRange = null
                    },
                    onSelectParagraph = {
                        selectedRange = 0..selectedParaBoxes.lastIndex
                    },
                    onSelectPage = {},
                    onShare = {
                        val picked = extractSelectedText(selectedParaBoxes, activeScrollRange)
                        if (picked.isNotEmpty()) {
                            val quote = resources.getString(R.string.book_selection_share_quote, picked, bookName)
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, quote)
                            }
                            runCatching { context.startActivity(Intent.createChooser(intent, null)) }
                        }
                        selectedParaIdx = null
                        selectedRange = null
                    },
                )
            }
        }
    }
}

@Composable
private fun ReaderStatusFooter(
    leftLabel: String,
    rightLabel: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = leftLabel,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = rightLabel,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            maxLines = 1,
        )
    }
}

@Composable
internal fun ReaderGlassCapsule(
    palette: ReaderPalette,
    shape: Shape,
    modifier: Modifier = Modifier,
    specularInset: Dp = 22.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    val borderColor = if (palette.isDark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.08f)
    val glassTop = palette.chromeBackground.copy(alpha = if (palette.isDark) 0.94f else 0.96f)
    val glassBottom = lerp(palette.chromeBackground, palette.background, 0.24f)
        .copy(alpha = if (palette.isDark) 0.97f else 0.98f)
    val specularColor = Color.White.copy(alpha = if (palette.isDark) 0.15f else 0.65f)
    Box(
        modifier = modifier
            .shadow(8.dp, shape, clip = false)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(glassTop, glassBottom)))
            .border(0.5.dp, borderColor, shape)
            .drawBehind {
                val inset = minOf(specularInset.toPx(), size.width * 0.25f)
                val endX = (size.width - inset).coerceAtLeast(inset)
                drawLine(
                    color = specularColor,
                    start = Offset(inset, 0.75f),
                    end = Offset(endX, 0.75f),
                    strokeWidth = 1.dp.toPx(),
                )
            },
        contentAlignment = Alignment.Center,
        content = content,
    )
}

@Composable
private fun ReaderTopMenuBar(
    bookName: String,
    chapterTitle: String,
    palette: ReaderPalette,
    onShelf: Boolean,
    isLocal: Boolean,
    isLocalTxt: Boolean,
    isCaching: Boolean,
    overflowExpanded: Boolean,
    onOverflowExpandedChange: (Boolean) -> Unit,
    onBack: () -> Unit,
    onOpenCache: (() -> Unit)?,
    onOpenPurify: () -> Unit,
    onOpenExport: () -> Unit,
    onOpenResplit: (() -> Unit)?,
    onRefresh: () -> Unit,
    onSwitchSource: (() -> Unit)?,
    onToggleShelf: () -> Unit,
) {
    val pillShape = CircleShape

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(horizontal = 12.dp)
            .padding(top = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Left capsule: Back + aligned book title and full chapter subtitle
            ReaderGlassCapsule(
                palette = palette,
                shape = pillShape,
                specularInset = 24.dp,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .heightIn(min = 52.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 4.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            XmIcons.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                            tint = palette.text,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(1.dp),
                    ) {
                        Text(
                            text = bookName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = chapterTitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // Right capsule: compact grouped actions (switch source, refresh, overflow with cache/export/shelf)
            ReaderGlassCapsule(
                palette = palette,
                shape = pillShape,
                specularInset = 24.dp,
                modifier = Modifier
                    .fillMaxHeight()
                    .heightIn(min = 52.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxHeight()
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onSwitchSource != null) {
                        IconButton(
                            onClick = onSwitchSource,
                            modifier = Modifier.size(40.dp),
                        ) {
                            Icon(
                                XmIcons.Outlined.ChangeCircle,
                                contentDescription = stringResource(R.string.book_action_source),
                                tint = palette.text,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    if (isLocalTxt && onOpenResplit != null) {
                        IconButton(
                            onClick = onOpenResplit,
                            modifier = Modifier.size(40.dp),
                        ) {
                            Icon(
                                XmIcons.Outlined.FormatListNumbered,
                                contentDescription = stringResource(R.string.book_local_resplit_title),
                                tint = palette.text,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    } else if (!isLocal) {
                        IconButton(
                            onClick = onRefresh,
                            modifier = Modifier.size(40.dp),
                        ) {
                            Icon(
                                XmIcons.Outlined.Refresh,
                                contentDescription = stringResource(R.string.action_retry),
                                tint = palette.text,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    Box {
                        IconButton(
                            onClick = { onOverflowExpandedChange(true) },
                            modifier = Modifier.size(40.dp),
                        ) {
                            Icon(
                                XmIcons.Outlined.MoreVert,
                                contentDescription = stringResource(R.string.action_more),
                                tint = palette.text,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        XmMenu(
                            expanded = overflowExpanded,
                            onDismissRequest = { onOverflowExpandedChange(false) },
                        ) {
                            val totalItems = if (onOpenCache != null) 4 else 3
                            var idx = 0
                            if (onOpenCache != null) {
                                XmMenuItem(
                                    text = stringResource(R.string.book_cache_title),
                                    icon = if (isCaching) XmIcons.Outlined.Downloading else XmIcons.Outlined.Download,
                                    index = idx++,
                                    count = totalItems,
                                    onClick = onOpenCache,
                                )
                            }
                            XmMenuItem(
                                text = stringResource(R.string.book_export_title),
                                icon = XmIcons.Outlined.FileOpen,
                                index = idx++,
                                count = totalItems,
                                onClick = onOpenExport,
                            )
                            XmMenuItem(
                                text = stringResource(R.string.purify_title),
                                icon = XmIcons.Outlined.AutoAwesome,
                                index = idx++,
                                count = totalItems,
                                onClick = onOpenPurify,
                            )
                            XmMenuItem(
                                text = stringResource(
                                    if (onShelf) R.string.book_detail_remove_shelf else R.string.book_detail_add_shelf,
                                ),
                                icon = if (onShelf) XmIcons.Filled.CollectionsBookmark else XmIcons.Outlined.CollectionsBookmark,
                                index = idx,
                                count = totalItems,
                                onClick = onToggleShelf,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReaderBottomBar(
    chapters: List<BookChapter>,
    chapterIndex: Int,
    palette: ReaderPalette,
    isDark: Boolean,
    readAloudActive: Boolean,
    onSelectChapter: (Int) -> Unit,
    onOpenToc: () -> Unit,
    onReadAloud: () -> Unit,
    onToggleQuickTheme: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    var dragging by remember { mutableStateOf(false) }
    var sliderPos by remember(chapterIndex) { mutableFloatStateOf(chapterIndex.toFloat()) }
    val previewChapter = chapters.getOrNull(sliderPos.roundToInt().coerceIn(0, (chapters.size - 1).coerceAtLeast(0)))
    val borderColor = if (palette.isDark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.08f)
    val cardBorder = BorderStroke(0.5.dp, borderColor)
    val cardShape = RoundedCornerShape(26.dp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 12.dp)
            .padding(bottom = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (dragging && previewChapter != null) {
            val previewNum = sliderPos.roundToInt().coerceIn(0, chapters.lastIndex) + 1
            val previewPct = ((previewNum.toFloat() / chapters.size) * 100f).coerceIn(0f, 100f)
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = palette.chromeBackground.copy(alpha = 0.94f),
                border = cardBorder,
                shadowElevation = 6.dp,
                modifier = Modifier
                    .widthIn(max = 560.dp)
                    .padding(bottom = 10.dp),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = previewChapter.title,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        color = palette.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val previewMeta = listOf(
                        stringResource(R.string.book_reader_page_indicator, previewNum, chapters.size),
                        String.format(Locale.US, "%.1f%%", previewPct),
                    ).joinToString(" · ")
                    Text(
                        text = previewMeta,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.muted,
                    )
                }
            }
        }

        // Static Liquid Glass floating capsule card (no bulky circle buttons, 4 classic equal actions).
        ReaderGlassCapsule(
            palette = palette,
            shape = cardShape,
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 560.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (chapters.size > 1) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ReaderChapterNavText(
                            label = stringResource(R.string.book_reader_prev_chapter),
                            enabled = chapterIndex > 0,
                            palette = palette,
                            onClick = { onSelectChapter(chapterIndex - 1) },
                        )
                        ReaderSlider(
                            label = stringResource(R.string.book_reader_toc),
                            tint = palette.text,
                            value = sliderPos.coerceIn(0f, chapters.lastIndex.toFloat()),
                            onValueChange = {
                                dragging = true
                                sliderPos = it
                            },
                            onValueChangeFinished = {
                                dragging = false
                                onSelectChapter(sliderPos.roundToInt())
                            },
                            valueRange = 0f..chapters.lastIndex.toFloat(),
                            modifier = Modifier.weight(1f),
                        )
                        ReaderChapterNavText(
                            label = stringResource(R.string.book_reader_next_chapter),
                            enabled = chapterIndex < chapters.lastIndex,
                            palette = palette,
                            onClick = { onSelectChapter(chapterIndex + 1) },
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ReaderBarAction(
                        icon = XmIcons.Outlined.Toc,
                        label = stringResource(R.string.book_reader_toc),
                        palette = palette,
                        onClick = onOpenToc,
                    )
                    ReaderBarAction(
                        icon = if (isDark) XmIcons.Outlined.LightMode else XmIcons.Outlined.DarkMode,
                        label = stringResource(if (isDark) R.string.book_reader_day else R.string.book_reader_night),
                        palette = palette,
                        onClick = onToggleQuickTheme,
                    )
                    ReaderBarAction(
                        icon = if (readAloudActive) XmIcons.Outlined.GraphicEq else XmIcons.Outlined.VolumeUp,
                        label = stringResource(R.string.book_reader_read_aloud),
                        palette = palette,
                        active = readAloudActive,
                        onClick = onReadAloud,
                    )
                    ReaderBarAction(
                        icon = XmIcons.Outlined.Tune,
                        label = stringResource(R.string.book_reader_settings),
                        palette = palette,
                        onClick = onOpenSettings,
                    )
                }
            }
        }
    }
}

@Composable
private fun ReaderChapterNavText(
    label: String,
    enabled: Boolean,
    palette: ReaderPalette,
    onClick: () -> Unit,
) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        color = palette.text.copy(alpha = if (enabled) 0.85f else 0.30f),
        maxLines = 1,
        modifier = Modifier
            .quietClickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 6.dp),
    )
}

@Composable
private fun RowScope.ReaderBarAction(
    icon: ImageVector,
    label: String,
    palette: ReaderPalette,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    val fg = if (active) accent else palette.text
    Column(
        modifier = Modifier
            .weight(1f)
            .pressable(onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(22.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (active) accent else palette.muted,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun ReaderTocDrawer(
    bookName: String,
    chapters: List<BookChapter>,
    currentIndex: Int,
    cachedIndices: Set<Int>,
    isCaching: Boolean,
    onOpenCache: (() -> Unit)?,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var reversed by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    val queryState = rememberTextFieldState()
    val focusRequester = remember { FocusRequester() }
    val query = queryState.text.toString().trim()

    val orderedChapters = remember(chapters, reversed) {
        if (reversed) chapters.asReversed() else chapters
    }
    val displayList = remember(orderedChapters, query) {
        if (query.isEmpty()) orderedChapters
        else orderedChapters.filter { it.title.contains(query, ignoreCase = true) }
    }
    val currentPos = remember(displayList, currentIndex) {
        displayList.indexOfFirst { it.index == currentIndex }.coerceAtLeast(0)
    }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (currentPos - 4).coerceAtLeast(0))
    val scope = rememberCoroutineScope()

    BackHandler {
        if (searching) {
            queryState.setTextAndPlaceCursorAtEnd("")
            searching = false
        } else {
            onDismiss()
        }
    }

    LaunchedEffect(searching) {
        if (searching) {
            runCatching { focusRequester.requestFocus() }
        }
    }

    LaunchedEffect(reversed) {
        if (query.isEmpty()) {
            listState.scrollToItem((currentPos - 4).coerceAtLeast(0))
        }
    }

    val isTabletSideDrawer = LocalWindowSpec.current.isDualPane
    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (isTabletSideDrawer) {
                    Modifier
                        .background(Color.Black.copy(alpha = 0.28f))
                        .quietClickable(onClick = onDismiss)
                } else {
                    Modifier
                },
            ),
    ) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = if (isTabletSideDrawer) RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp) else RectangleShape,
        shadowElevation = if (isTabletSideDrawer) 12.dp else 0.dp,
        modifier = Modifier
            .align(Alignment.CenterStart)
            .then(if (isTabletSideDrawer) Modifier.width(380.dp).fillMaxHeight() else Modifier.fillMaxSize())
            .pointerInput(Unit) {},
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .imePadding(),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Full-width Material 3 top bar with inline pill search mode matching app search pages.
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.statusBars),
                ) {
                    if (searching) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextField(
                                state = queryState,
                                modifier = Modifier
                                    .weight(1f)
                                    .focusRequester(focusRequester),
                                placeholder = { Text(stringResource(R.string.book_toc_search_hint), maxLines = 1) },
                                leadingIcon = {
                                    IconButton(
                                        onClick = {
                                            queryState.setTextAndPlaceCursorAtEnd("")
                                            searching = false
                                        },
                                    ) {
                                        Icon(XmIcons.Outlined.ArrowBack, stringResource(R.string.action_back))
                                    }
                                },
                                trailingIcon = {
                                    if (queryState.text.isNotEmpty()) {
                                        IconButton(
                                            onClick = {
                                                queryState.setTextAndPlaceCursorAtEnd("")
                                                focusRequester.requestFocus()
                                            },
                                        ) {
                                            Icon(XmIcons.Outlined.Close, stringResource(R.string.search_clear))
                                        }
                                    }
                                },
                                lineLimits = TextFieldLineLimits.SingleLine,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                shape = CircleShape,
                                colors = TextFieldDefaults.colors(
                                    focusedIndicatorColor = Color.Transparent,
                                    unfocusedIndicatorColor = Color.Transparent,
                                    errorIndicatorColor = Color.Transparent,
                                    disabledIndicatorColor = Color.Transparent,
                                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                ),
                            )
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(64.dp)
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(onClick = onDismiss) {
                                Icon(XmIcons.Outlined.ArrowBack, stringResource(R.string.action_back))
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = bookName,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val subtitle = if (cachedIndices.isNotEmpty()) {
                                    stringResource(R.string.book_toc_summary_cached, chapters.size, cachedIndices.size)
                                } else {
                                    stringResource(R.string.book_detail_toc_title, chapters.size)
                                }
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(onClick = { searching = true }) {
                                Icon(
                                    XmIcons.Outlined.Search,
                                    contentDescription = stringResource(R.string.book_toc_search),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (onOpenCache != null) {
                                IconButton(onClick = onOpenCache) {
                                    Icon(
                                        if (isCaching) XmIcons.Outlined.Downloading else XmIcons.Outlined.Download,
                                        contentDescription = stringResource(R.string.book_cache_title),
                                        tint = if (isCaching) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            IconButton(
                                onClick = {
                                    scope.launch { listState.animateScrollToItem((currentPos - 4).coerceAtLeast(0)) }
                                },
                            ) {
                                Icon(
                                    XmIcons.Outlined.MyLocation,
                                    contentDescription = stringResource(R.string.book_toc_locate_current),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = { reversed = !reversed }) {
                                Icon(
                                    XmIcons.Outlined.Sort,
                                    contentDescription = stringResource(R.string.book_toc_reverse),
                                    tint = if (reversed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                if (searching && query.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.book_toc_search_count, displayList.size),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    )
                }

                if (displayList.isEmpty()) {
                    Box(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(
                                if (query.isNotEmpty()) R.string.book_toc_search_empty else R.string.book_detail_toc_empty,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(top = 6.dp, bottom = navBottom + 76.dp),
                    ) {
                        items(displayList, key = { "${it.index}:${it.url}" }) { ch ->
                            ChapterRow(
                                chapter = ch,
                                current = ch.index == currentIndex,
                                cached = ch.index in cachedIndices,
                            ) {
                                onSelect(ch.index)
                            }
                        }
                    }
                }
            }

            // Quick-jump floating pill for long chapter lists (Top / Current / Bottom).
            if (!searching && displayList.size > 15) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    tonalElevation = 3.dp,
                    shadowElevation = 4.dp,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .padding(end = 16.dp, bottom = 16.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = { scope.launch { listState.animateScrollToItem(0) } },
                            modifier = Modifier.size(40.dp),
                        ) {
                            Icon(
                                XmIcons.Filled.KeyboardArrowUp,
                                contentDescription = stringResource(R.string.book_toc_jump_top),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(
                            onClick = {
                                scope.launch { listState.animateScrollToItem((currentPos - 4).coerceAtLeast(0)) }
                            },
                            modifier = Modifier.size(40.dp),
                        ) {
                            Icon(
                                XmIcons.Outlined.MyLocation,
                                contentDescription = stringResource(R.string.book_toc_locate_current),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                        IconButton(
                            onClick = {
                                scope.launch { listState.animateScrollToItem(displayList.lastIndex) }
                            },
                            modifier = Modifier.size(40.dp),
                        ) {
                            Icon(
                                XmIcons.Filled.KeyboardArrowDown,
                                contentDescription = stringResource(R.string.book_toc_jump_bottom),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
    }
}

private data class ReaderSpread(
    val left: ReaderPageSlice,
    val right: ReaderPageSlice?,
    val startPageIndex: Int,
    val endPageIndex: Int,
)

private fun buildReaderSpreads(pages: List<ReaderPageSlice>, twoPage: Boolean): List<ReaderSpread> {
    if (pages.isEmpty()) return emptyList()
    if (!twoPage) {
        return pages.mapIndexed { idx, slice -> ReaderSpread(slice, null, idx, idx) }
    }
    return pages.chunked(2).mapIndexed { spreadIdx, pair ->
        val start = spreadIdx * 2
        ReaderSpread(
            left = pair[0],
            right = pair.getOrNull(1),
            startPageIndex = start,
            endPageIndex = start + pair.lastIndex,
        )
    }
}

/**
 * Pre-computes all positioned [TextLayoutResult] runs for a page once so Canvas redraws during
 * page-turn animations perform zero text measurement or object allocation.
 */
private fun buildPageTextRuns(
    slice: ReaderPageSlice,
    measurer: TextMeasurer,
    titleStyle: TextStyle,
    bodyStyle: TextStyle,
    titleCenter: Boolean,
    hPadPx: Float,
    contentTopPx: Float,
    availWidthPx: Int,
): List<PositionedTextRun> {
    val out = ArrayList<PositionedTextRun>(slice.lines.size * 18)
    for (line in slice.lines) {
        val y = contentTopPx + line.yPx
        if (line.isTitle) {
            val layout = measurer.measure(
                text = line.text,
                style = titleStyle,
                constraints = Constraints(maxWidth = availWidthPx),
            )
            val x = if (titleCenter) {
                hPadPx + ((availWidthPx - layout.size.width).coerceAtLeast(0) / 2f)
            } else {
                hPadPx
            }
            out.add(PositionedTextRun(line.paraIndex, layout, Offset(x, y)))
        } else if (line.justify) {
            val units = splitJustifyUnits(line.text)
            if (units.size < 2) {
                out.add(PositionedTextRun(line.paraIndex, measurer.measure(line.text, bodyStyle), Offset(hPadPx, y)))
            } else {
                val layouts = units.map { measurer.measure(it, bodyStyle) }
                val totalAdvance = layouts.sumOf { it.getLineRight(0).toDouble() }.toFloat()
                val slack = availWidthPx.toFloat() - totalAdvance
                if (slack <= 0.5f || totalAdvance < availWidthPx * 0.58f) {
                    out.add(PositionedTextRun(line.paraIndex, measurer.measure(line.text, bodyStyle), Offset(hPadPx, y)))
                } else {
                    val gap = slack / (units.size - 1)
                    var curX = hPadPx
                    for (ul in layouts) {
                        out.add(PositionedTextRun(line.paraIndex, ul, Offset(curX, y)))
                        curX += ul.getLineRight(0) + gap
                    }
                }
            }
        } else {
            out.add(PositionedTextRun(line.paraIndex, measurer.measure(line.text, bodyStyle), Offset(hPadPx, y)))
        }
    }
    return out
}

/**
 * Draws one CJK/mixed line with true symmetrical full justification from [startX] to [startX] + [targetWidthPx].
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawJustifiedLine(
    measurer: TextMeasurer,
    text: String,
    style: TextStyle,
    startX: Float,
    y: Float,
    targetWidthPx: Float,
) {
    val units = splitJustifyUnits(text)
    if (units.size < 2) {
        drawText(measurer.measure(text, style), topLeft = Offset(startX, y))
        return
    }
    val layouts = units.map { measurer.measure(it, style) }
    val totalAdvance = layouts.sumOf { it.getLineRight(0).toDouble() }.toFloat()
    val slack = targetWidthPx - totalAdvance
    // If line doesn't need stretching or is too short to stretch naturally, render cleanly without wide gaps.
    if (slack <= 0.5f || totalAdvance < targetWidthPx * 0.58f) {
        drawText(measurer.measure(text, style), topLeft = Offset(startX, y))
        return
    }
    val gap = slack / (units.size - 1)
    var curX = startX
    for (i in layouts.indices) {
        drawText(layouts[i], topLeft = Offset(curX, y))
        curX += layouts[i].getLineRight(0) + gap
    }
}

/** Groups consecutive ASCII word characters together while keeping each CJK character/punctuation individual. */
private fun splitJustifyUnits(line: String): List<String> {
    val out = ArrayList<String>(line.length)
    var i = 0
    while (i < line.length) {
        val c = line[i]
        if (c.code in 0x21..0x7E && (c.isLetterOrDigit() || c == '\'' || c == '-')) {
            val start = i
            while (i < line.length && line[i].code in 0x21..0x7E && (line[i].isLetterOrDigit() || line[i] == '\'' || line[i] == '-')) {
                i++
            }
            out.add(line.substring(start, i))
        } else {
            out.add(c.toString())
            i++
        }
    }
    return out
}

private fun formatReadingProgress(chapterIndex: Int, pageIdx: Int, pageCount: Int, totalChapters: Int): String {
    if (totalChapters <= 0) return "0.0%"
    val chFrac = (pageIdx + 1).toFloat() / pageCount.coerceAtLeast(1)
    val pct = ((chapterIndex + chFrac) / totalChapters * 100f).coerceIn(0f, 100f)
    return if (pct > 0f && pct < 0.1f) "0.1%" else String.format(Locale.US, "%.1f%%", pct)
}

private fun formatParagraphs(body: String, indentSpaces: Int): List<String> {
    val prefix = "\u3000".repeat(indentSpaces.coerceIn(0, 2))
    return body.split('\n')
        .map { it.trim { ch -> ch <= ' ' || ch == '\u3000' } }
        .filter { it.isNotEmpty() }
        .map { prefix + it }
}

private fun currentClock(): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

private fun findSpeakingPageIndex(
    pages: List<ReaderPageSlice>,
    speakingParaIndex: Int?,
    speakingCharOffset: Int,
): Int {
    if (pages.isEmpty() || speakingParaIndex == null) return -1
    if (speakingParaIndex < 0) return 0
    if (speakingCharOffset >= 0) {
        val byRange = pages.indexOfFirst { slice ->
            slice.ttsEndCharOffset > slice.ttsStartCharOffset &&
                speakingCharOffset in slice.ttsStartCharOffset until slice.ttsEndCharOffset
        }
        if (byRange >= 0) return byRange
        val byStart = pages.indexOfLast { slice ->
            slice.lines.any { !it.isTitle } && slice.ttsStartCharOffset <= speakingCharOffset
        }
        if (byStart >= 0) return byStart
    }
    return pages.indexOfLast { slice -> slice.lines.any { it.paraIndex == speakingParaIndex } }
}

private fun paginateChapter(
    measurer: TextMeasurer,
    title: String,
    body: String,
    indentSpaces: Int,
    justify: Boolean,
    titleStyle: TextStyle,
    bodyStyle: TextStyle,
    titleLineStepPx: Float,
    bodyLineStepPx: Float,
    widthPx: Int,
    heightPx: Int,
    paragraphGapPx: Float,
): List<ReaderPageSlice> {
    val constraints = Constraints(maxWidth = widthPx)
    val prefixLen = indentSpaces.coerceIn(0, 2)
    val rawParagraphs = formatParagraphs(body, indentSpaces)
    val pages = ArrayList<ReaderPageSlice>()
    var curLines = ArrayList<RenderedLine>()
    var curY = 0f
    var curPageStartOffset = 0

    // Measure single-line natural glyph height once so every line step is pixel-identical regardless of paragraph length.
    val sampleGlyph = "Ag" // ui-text: data
    val singleTitleH = measurer.measure(sampleGlyph, titleStyle).size.height.toFloat()
    val singleBodyH = measurer.measure(sampleGlyph, bodyStyle).size.height.toFloat()
    val titleStep = maxOf(singleTitleH, titleLineStepPx)
    val bodyStep = maxOf(singleBodyH, bodyLineStepPx)

    // Measure and place chapter title at the top of page 0.
    val titleLayout = measurer.measure(title, titleStyle, constraints = constraints)
    for (ti in 0 until titleLayout.lineCount) {
        val s = titleLayout.getLineStart(ti)
        val e = titleLayout.getLineEnd(ti, visibleEnd = true).coerceIn(s, title.length)
        val lineText = title.substring(s, e)
        curLines.add(RenderedLine(lineText, curY, isTitle = true, justify = false, paraIndex = -1))
        curY += titleStep
    }
    curY += paragraphGapPx + 12f

    fun finalizeSlice(sliceLines: List<RenderedLine>, pageStart: Int): ReaderPageSlice {
        val hasTitle = sliceLines.firstOrNull()?.isTitle == true
        val firstBody = sliceLines.firstOrNull { !it.isTitle }
        val lastBody = sliceLines.lastOrNull { !it.isTitle }
        return ReaderPageSlice(
            lines = sliceLines,
            startCharOffset = pageStart,
            ttsStartCharOffset = if (hasTitle) 0 else (firstBody?.ttsStartChar ?: 0),
            ttsEndCharOffset = lastBody?.ttsEndChar ?: 0,
            isTitlePage = hasTitle,
        )
    }

    if (rawParagraphs.isEmpty()) {
        return listOf(finalizeSlice(curLines, 0))
    }

    fun flushPage(nextStartOffset: Int) {
        if (curLines.isNotEmpty()) {
            pages.add(finalizeSlice(curLines, curPageStartOffset))
        }
        curLines = ArrayList()
        curY = 0f
        curPageStartOffset = nextStartOffset
    }

    var runningTtsOffset = 0
    for ((paraIdx, para) in rawParagraphs.withIndex()) {
        val cleanParaLen = (para.length - prefixLen).coerceAtLeast(0)
        val layout = measurer.measure(para, bodyStyle, constraints = constraints)
        val lineCount = layout.lineCount
        for (lineIdx in 0 until lineCount) {
            val isFirstLineOfPara = lineIdx == 0
            val isLastLineOfPara = lineIdx == lineCount - 1
            val gapBefore = if (isFirstLineOfPara && curLines.isNotEmpty() && !curLines.last().isTitle) {
                paragraphGapPx
            } else {
                0f
            }

            if (curY + gapBefore + singleBodyH > heightPx && curLines.isNotEmpty()) {
                val sliceStart = layout.getLineStart(lineIdx)
                flushPage(runningTtsOffset + (sliceStart - prefixLen).coerceAtLeast(0))
            } else {
                curY += gapBefore
            }

            val s = layout.getLineStart(lineIdx)
            val e = layout.getLineEnd(lineIdx, visibleEnd = true).coerceIn(s, para.length)
            val lineText = para.substring(s, e)
            if (lineText.isNotEmpty()) {
                val ttsStart = runningTtsOffset + (s - prefixLen).coerceIn(0, cleanParaLen)
                val ttsEnd = runningTtsOffset + (e - prefixLen).coerceIn(0, cleanParaLen)
                curLines.add(
                    RenderedLine(
                        text = lineText,
                        yPx = curY,
                        isTitle = false,
                        justify = justify && !isLastLineOfPara,
                        paraIndex = paraIdx,
                        ttsStartChar = ttsStart,
                        ttsEndChar = ttsEnd,
                    ),
                )
            }
            curY += bodyStep
        }
        runningTtsOffset += cleanParaLen + 1
    }

    if (curLines.isNotEmpty() || pages.isEmpty()) {
        pages.add(finalizeSlice(curLines, curPageStartOffset))
    }
    return pages
}

@Composable
private fun UniformParagraphCanvas(
    paraIndex: Int,
    text: String,
    style: TextStyle,
    targetLineStepPx: Float,
    justify: Boolean,
    measurer: TextMeasurer,
    widthPx: Int,
    selection: IntRange?,
    onLongPressSelect: (List<ReaderCharBox>, IntRange) -> Unit,
    onSelectionChange: (IntRange) -> Unit,
    onDismissSelection: () -> Unit,
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val accent = MaterialTheme.colorScheme.primary
    val layout = remember(text, style, widthPx) {
        measurer.measure(
            text = text,
            style = style,
            constraints = Constraints(maxWidth = widthPx),
        )
    }
    val singleLineH = remember(style) {
        measurer.measure("Ag", style).size.height.toFloat() // ui-text: data
    }
    val lineStep = maxOf(singleLineH, targetLineStepPx)
    val totalHeightPx = (layout.lineCount * lineStep).coerceAtLeast(singleLineH)
    val heightDp = with(density) { totalHeightPx.toDp() }
    val paraBoxes = remember(text, style, lineStep, justify, widthPx, paraIndex) {
        val lines = (0 until layout.lineCount).mapNotNull { i ->
            val s = layout.getLineStart(i)
            val e = layout.getLineEnd(i, visibleEnd = true).coerceIn(s, text.length)
            val lineText = text.substring(s, e)
            if (lineText.isEmpty()) null
            else RenderedLine(
                text = lineText,
                yPx = i * lineStep,
                isTitle = false,
                justify = justify && i < layout.lineCount - 1,
                paraIndex = paraIndex,
            )
        }
        buildPageCharBoxes(
            slice = ReaderPageSlice(lines, 0),
            measurer = measurer,
            titleStyle = style,
            bodyStyle = style,
            titleCenter = false,
            hPadPx = 0f,
            contentTopPx = 0f,
            availWidthPx = widthPx,
        )
    }
    val latestSel by rememberUpdatedState(selection)
    val handleGrabRadiusPx = with(density) { 36.dp.toPx() }
    val knobRadiusPx = with(density) { 7.dp.toPx() }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(heightDp)
            .pointerInput(paraBoxes) {
                val slop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val first = awaitPointerEvent(PointerEventPass.Initial)
                    val down = first.changes.firstOrNull { it.pressed && !it.previousPressed }
                        ?: return@awaitEachGesture
                    val sel = latestSel
                    if (sel != null && paraBoxes.isNotEmpty()) {
                        val sBox = paraBoxes[sel.first.coerceIn(0, paraBoxes.lastIndex)]
                        val eBox = paraBoxes[sel.last.coerceIn(0, paraBoxes.lastIndex)]
                        val startKnob = Offset(sBox.rect.left - knobRadiusPx * 0.5f, sBox.rect.bottom + knobRadiusPx)
                        val endKnob = Offset(eBox.rect.right + knobRadiusPx * 0.5f, eBox.rect.bottom + knobRadiusPx)
                        val dStart = (down.position - startKnob).getDistance()
                        val dEnd = (down.position - endKnob).getDistance()
                        val draggingHandle = when {
                            dStart <= handleGrabRadiusPx && dStart <= dEnd -> 1
                            dEnd <= handleGrabRadiusPx -> 2
                            else -> 0
                        }
                        if (draggingHandle != 0) {
                            down.consume()
                            val fixedAnchor = if (draggingHandle == 1) sel.last else sel.first
                            var lastBoundary = if (draggingHandle == 1) sel.first else sel.last
                            while (true) {
                                val ev = awaitPointerEvent(PointerEventPass.Initial)
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                ch.consume()
                                if (!ch.pressed) break
                                val hit = findNearestCharIndex(paraBoxes, Offset(ch.position.x, ch.position.y - knobRadiusPx), Float.MAX_VALUE)
                                if (hit >= 0 && hit != lastBoundary) {
                                    lastBoundary = hit
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSelectionChange(minOf(fixedAnchor, hit)..maxOf(fixedAnchor, hit))
                                }
                            }
                            return@awaitEachGesture
                        }
                    }
                    // Long-press on paragraph to start selection (timer fires even if finger stays motionless).
                    val downPos = down.position
                    var moved = false
                    var fired = false
                    val lpJob = scope.launch {
                        delay(380L)
                        if (!moved) {
                            val hit = findNearestCharIndex(paraBoxes, downPos, Float.MAX_VALUE)
                            if (hit >= 0) {
                                fired = true
                                onLongPressSelect(paraBoxes, findClauseRange(paraBoxes, hit))
                            }
                        }
                    }
                    try {
                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Initial)
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if ((ch.position - downPos).getDistance() > slop) {
                                moved = true
                                lpJob.cancel()
                            }
                            if (!ch.pressed) {
                                lpJob.cancel()
                                if (!moved && !fired && latestSel != null) {
                                    onDismissSelection()
                                }
                                break
                            }
                        }
                    } finally {
                        lpJob.cancel()
                    }
                }
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val activeSel = selection
            if (activeSel != null && paraBoxes.isNotEmpty()) {
                drawSelectionHighlightAndHandles(
                    boxes = paraBoxes,
                    selection = activeSel,
                    accent = accent,
                    knobRadiusPx = knobRadiusPx,
                )
            }
            val count = layout.lineCount
            for (i in 0 until count) {
                val s = layout.getLineStart(i)
                val e = layout.getLineEnd(i, visibleEnd = true).coerceIn(s, text.length)
                val lineText = text.substring(s, e)
                val y = i * lineStep
                if (justify && i < count - 1) {
                    drawJustifiedLine(
                        measurer = measurer,
                        text = lineText,
                        style = style,
                        startX = 0f,
                        y = y,
                        targetWidthPx = widthPx.toFloat(),
                    )
                } else {
                    val measured = measurer.measure(text = lineText, style = style)
                    drawText(measured, topLeft = Offset(0f, y))
                }
            }
        }
    }
}

/**
 * Interactive text selection overlay for Paged mode: renders merged rounded highlight per line,
 * draggable start/end teardrop handles, and a floating Material 3 action toolbar.
 */
@Composable
private fun ReaderSelectionOverlay(
    boxes: List<ReaderCharBox>,
    selection: IntRange,
    palette: ReaderPalette,
    safeTopPx: Float,
    safeBottomPx: Float,
    showSelectPage: Boolean,
    onSelectionChange: (IntRange) -> Unit,
    onCopy: () -> Unit,
    onPurify: () -> Unit,
    onSelectParagraph: () -> Unit,
    onSelectPage: () -> Unit,
    onShare: () -> Unit,
    onDismiss: () -> Unit,
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val accent = MaterialTheme.colorScheme.primary
    val handleGrabRadiusPx = with(density) { 38.dp.toPx() }
    val knobRadiusPx = with(density) { 7.dp.toPx() }
    val latestSelection by rememberUpdatedState(selection)
    val latestBoxes by rememberUpdatedState(boxes)
    var toolbarSize by remember { mutableStateOf(IntSize.Zero) }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val screenW = constraints.maxWidth.toFloat()
        val screenH = constraints.maxHeight.toFloat()

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    val slop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        val first = awaitPointerEvent(PointerEventPass.Initial)
                        val down = first.changes.firstOrNull { it.pressed && !it.previousPressed }
                            ?: return@awaitEachGesture
                        val curBoxes = latestBoxes
                        val curSel = latestSelection
                        if (curBoxes.isEmpty()) return@awaitEachGesture
                        val sBox = curBoxes[curSel.first.coerceIn(0, curBoxes.lastIndex)]
                        val eBox = curBoxes[curSel.last.coerceIn(0, curBoxes.lastIndex)]
                        val startKnob = Offset(sBox.rect.left - knobRadiusPx * 0.5f, sBox.rect.bottom + knobRadiusPx)
                        val endKnob = Offset(eBox.rect.right + knobRadiusPx * 0.5f, eBox.rect.bottom + knobRadiusPx)
                        val dStart = (down.position - startKnob).getDistance()
                        val dEnd = (down.position - endKnob).getDistance()
                        val draggingHandle = when {
                            dStart <= handleGrabRadiusPx && dStart <= dEnd -> 1
                            dEnd <= handleGrabRadiusPx -> 2
                            else -> 0
                        }
                        if (draggingHandle != 0) {
                            down.consume()
                            val fixedAnchor = if (draggingHandle == 1) curSel.last else curSel.first
                            var lastBoundary = if (draggingHandle == 1) curSel.first else curSel.last
                            while (true) {
                                val ev = awaitPointerEvent(PointerEventPass.Initial)
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                ch.consume()
                                if (!ch.pressed) break
                                val targetPoint = Offset(ch.position.x, ch.position.y - knobRadiusPx * 1.4f)
                                val hit = findNearestCharIndex(curBoxes, targetPoint, Float.MAX_VALUE)
                                if (hit >= 0 && hit != lastBoundary) {
                                    lastBoundary = hit
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSelectionChange(minOf(fixedAnchor, hit)..maxOf(fixedAnchor, hit))
                                }
                            }
                        } else {
                            val downPos = down.position
                            var moved = false
                            while (true) {
                                val ev = awaitPointerEvent(PointerEventPass.Initial)
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if ((ch.position - downPos).getDistance() > slop) moved = true
                                if (!ch.pressed) {
                                    if (!moved) onDismiss()
                                    break
                                }
                            }
                        }
                    }
                },
        ) {
            drawSelectionHighlightAndHandles(
                boxes = boxes,
                selection = selection,
                accent = accent,
                knobRadiusPx = knobRadiusPx,
            )
        }

        // Compute smart floating toolbar coordinates above selection (or below if near the top edge).
        val clampedStart = selection.first.coerceIn(0, boxes.lastIndex)
        val clampedEnd = selection.last.coerceIn(clampedStart, boxes.lastIndex)
        var minTop = Float.MAX_VALUE
        var maxBottom = 0f
        var minLeft = Float.MAX_VALUE
        var maxRight = 0f
        for (i in clampedStart..clampedEnd) {
            val r = boxes[i].rect
            if (r.top < minTop) minTop = r.top
            if (r.bottom > maxBottom) maxBottom = r.bottom
            if (r.left < minLeft) minLeft = r.left
            if (r.right > maxRight) maxRight = r.right
        }
        val gapAbovePx = with(density) { 12.dp.toPx() }
        val gapBelowPx = with(density) { 28.dp.toPx() }
        val edgePadPx = with(density) { 12.dp.toPx() }
        val barW = toolbarSize.width.toFloat().coerceAtLeast(1f)
        val barH = toolbarSize.height.toFloat().coerceAtLeast(with(density) { 44.dp.toPx() })
        val preferredAboveY = minTop - barH - gapAbovePx
        val preferredBelowY = maxBottom + gapBelowPx
        val minY = safeTopPx + edgePadPx
        val maxY = (screenH - safeBottomPx - barH - edgePadPx).coerceAtLeast(minY)
        val toolbarY = when {
            preferredAboveY >= minY -> preferredAboveY
            preferredBelowY <= maxY -> preferredBelowY
            else -> minY
        }.coerceIn(minY, maxY)
        val centerX = (minLeft + maxRight) * 0.5f
        val maxX = (screenW - barW - edgePadPx).coerceAtLeast(edgePadPx)
        val toolbarX = (centerX - barW * 0.5f).coerceIn(edgePadPx, maxX)

        Box(
            modifier = Modifier
                .offset { IntOffset(toolbarX.roundToInt(), toolbarY.roundToInt()) }
                .onSizeChanged { toolbarSize = it },
        ) {
            ReaderSelectionToolbar(
                palette = palette,
                showSelectPage = showSelectPage,
                onCopy = onCopy,
                onPurify = onPurify,
                onSelectParagraph = onSelectParagraph,
                onSelectPage = onSelectPage,
                onShare = onShare,
            )
        }
    }
}

@Composable
private fun ReaderSelectionToolbar(
    palette: ReaderPalette,
    showSelectPage: Boolean,
    onCopy: () -> Unit,
    onPurify: () -> Unit,
    onSelectParagraph: () -> Unit,
    onSelectPage: () -> Unit,
    onShare: () -> Unit,
) {
    ReaderGlassCapsule(palette, CircleShape) {
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SelectionToolbarAction(stringResource(R.string.book_selection_copy), palette.text, onCopy)
            SelectionToolbarDivider(palette.muted)
            SelectionToolbarAction(stringResource(R.string.book_selection_paragraph), palette.text, onSelectParagraph)
            if (showSelectPage) {
                SelectionToolbarDivider(palette.muted)
                SelectionToolbarAction(stringResource(R.string.book_selection_page), palette.text, onSelectPage)
            }
            SelectionToolbarDivider(palette.muted)
            SelectionToolbarAction(stringResource(R.string.purify_short), palette.text, onPurify)
            SelectionToolbarDivider(palette.muted)
            SelectionToolbarAction(stringResource(R.string.book_selection_share), palette.text, onShare)
        }
    }
}

@Composable
private fun SelectionToolbarAction(
    label: String,
    color: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .quietClickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = color,
            maxLines = 1,
        )
    }
}

@Composable
private fun SelectionToolbarDivider(muted: Color) {
    Box(
        Modifier
            .width(0.5.dp)
            .height(16.dp)
            .background(muted.copy(alpha = 0.26f)),
    )
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSelectionHighlightAndHandles(
    boxes: List<ReaderCharBox>,
    selection: IntRange,
    accent: Color,
    knobRadiusPx: Float,
) {
    if (boxes.isEmpty()) return
    val startIdx = selection.first.coerceIn(0, boxes.lastIndex)
    val endIdx = selection.last.coerceIn(startIdx, boxes.lastIndex)
    val corner = CornerRadius(4.dp.toPx(), 4.dp.toPx())
    val highlightColor = accent.copy(alpha = 0.26f)

    // Merge consecutive character rects on each line into one clean rounded highlight band.
    var lineId = boxes[startIdx].lineIndex
    var l = boxes[startIdx].rect.left
    var t = boxes[startIdx].rect.top
    var r = boxes[startIdx].rect.right
    var b = boxes[startIdx].rect.bottom
    for (i in (startIdx + 1)..endIdx) {
        val box = boxes[i]
        if (box.lineIndex == lineId) {
            if (box.rect.left < l) l = box.rect.left
            if (box.rect.top < t) t = box.rect.top
            if (box.rect.right > r) r = box.rect.right
            if (box.rect.bottom > b) b = box.rect.bottom
        } else {
            drawRoundRect(
                color = highlightColor,
                topLeft = Offset(l - 1f, t),
                size = Size((r - l + 2f).coerceAtLeast(2f), (b - t).coerceAtLeast(2f)),
                cornerRadius = corner,
            )
            lineId = box.lineIndex
            l = box.rect.left
            t = box.rect.top
            r = box.rect.right
            b = box.rect.bottom
        }
    }
    drawRoundRect(
        color = highlightColor,
        topLeft = Offset(l - 1f, t),
        size = Size((r - l + 2f).coerceAtLeast(2f), (b - t).coerceAtLeast(2f)),
        cornerRadius = corner,
    )

    // Start & end selection handles (vertical stem + tactile circular knob slightly offset outward).
    val stemW = 2.dp.toPx()
    val startRect = boxes[startIdx].rect
    val endRect = boxes[endIdx].rect
    drawRect(
        color = accent,
        topLeft = Offset(startRect.left - stemW * 0.5f, startRect.top),
        size = Size(stemW, startRect.height + knobRadiusPx * 0.6f),
    )
    drawCircle(
        color = accent,
        radius = knobRadiusPx,
        center = Offset(startRect.left - knobRadiusPx * 0.45f, startRect.bottom + knobRadiusPx * 0.9f),
    )
    drawRect(
        color = accent,
        topLeft = Offset(endRect.right - stemW * 0.5f, endRect.top),
        size = Size(stemW, endRect.height + knobRadiusPx * 0.6f),
    )
    drawCircle(
        color = accent,
        radius = knobRadiusPx,
        center = Offset(endRect.right + knobRadiusPx * 0.45f, endRect.bottom + knobRadiusPx * 0.9f),
    )
}

/** Builds exact screen-space bounding boxes matching drawJustifiedLine & drawText character-for-character. */
private fun buildPageCharBoxes(
    slice: ReaderPageSlice,
    measurer: TextMeasurer,
    titleStyle: TextStyle,
    bodyStyle: TextStyle,
    titleCenter: Boolean,
    hPadPx: Float,
    contentTopPx: Float,
    availWidthPx: Int,
): List<ReaderCharBox> {
    val out = ArrayList<ReaderCharBox>(256)
    var charIdx = 0
    slice.lines.forEachIndexed { lineIdx, line ->
        val y = contentTopPx + line.yPx
        if (line.isTitle) {
            val layout = measurer.measure(line.text, titleStyle, constraints = Constraints(maxWidth = availWidthPx))
            val startX = if (titleCenter) hPadPx + ((availWidthPx - layout.size.width).coerceAtLeast(0) / 2f) else hPadPx
            val h = layout.size.height.toFloat()
            for (i in line.text.indices) {
                val c = line.text[i]
                if (c == '\u3000') continue
                val bb = layout.getBoundingBox(i)
                out.add(ReaderCharBox(charIdx++, line.paraIndex, lineIdx, c, Rect(startX + bb.left, y, startX + bb.right, y + h)))
            }
        } else if (line.justify) {
            val units = splitJustifyUnits(line.text)
            val layouts = units.map { measurer.measure(it, bodyStyle) }
            val totalAdvance = layouts.sumOf { it.getLineRight(0).toDouble() }.toFloat()
            val slack = availWidthPx.toFloat() - totalAdvance
            if (units.size < 2 || slack <= 0.5f || totalAdvance < availWidthPx * 0.58f) {
                val layout = measurer.measure(line.text, bodyStyle)
                val h = layout.size.height.toFloat()
                for (i in line.text.indices) {
                    val c = line.text[i]
                    if (c == '\u3000') continue
                    val bb = layout.getBoundingBox(i)
                    out.add(ReaderCharBox(charIdx++, line.paraIndex, lineIdx, c, Rect(hPadPx + bb.left, y, hPadPx + bb.right, y + h)))
                }
            } else {
                val gap = slack / (units.size - 1)
                var curX = hPadPx
                for (uIdx in units.indices) {
                    val unit = units[uIdx]
                    val ul = layouts[uIdx]
                    val h = ul.size.height.toFloat()
                    if (unit.length == 1) {
                        val c = unit[0]
                        val w = ul.getLineRight(0)
                        if (c != '\u3000') {
                            out.add(ReaderCharBox(charIdx++, line.paraIndex, lineIdx, c, Rect(curX, y, curX + w, y + h)))
                        }
                        curX += w + gap
                    } else {
                        for (j in unit.indices) {
                            val c = unit[j]
                            if (c == '\u3000') continue
                            val bb = ul.getBoundingBox(j)
                            out.add(ReaderCharBox(charIdx++, line.paraIndex, lineIdx, c, Rect(curX + bb.left, y, curX + bb.right, y + h)))
                        }
                        curX += ul.getLineRight(0) + gap
                    }
                }
            }
        } else {
            val layout = measurer.measure(line.text, bodyStyle)
            val h = layout.size.height.toFloat()
            for (i in line.text.indices) {
                val c = line.text[i]
                if (c == '\u3000') continue
                val bb = layout.getBoundingBox(i)
                out.add(ReaderCharBox(charIdx++, line.paraIndex, lineIdx, c, Rect(hPadPx + bb.left, y, hPadPx + bb.right, y + h)))
            }
        }
    }
    return out
}

private fun findNearestCharIndex(boxes: List<ReaderCharBox>, point: Offset, maxDistPx: Float): Int {
    if (boxes.isEmpty()) return -1
    var bestIdx = -1
    var bestDist = Float.MAX_VALUE
    for (i in boxes.indices) {
        val r = boxes[i].rect
        val dx = when {
            point.x < r.left -> r.left - point.x
            point.x > r.right -> point.x - r.right
            else -> 0f
        }
        val dy = when {
            point.y < r.top -> r.top - point.y
            point.y > r.bottom -> point.y - r.bottom
            else -> 0f
        }
        // Weight vertical distance slightly higher so dragging along a line stays locked to that line cleanly.
        val dist = dx + dy * 1.6f
        if (dist < bestDist) {
            bestDist = dist
            bestIdx = i
        }
    }
    return if (bestDist <= maxDistPx) bestIdx else -1
}

private fun findClauseRange(boxes: List<ReaderCharBox>, hitIndex: Int): IntRange {
    if (boxes.isEmpty() || hitIndex !in boxes.indices) return 0..0
    val para = boxes[hitIndex].paraIndex
    val delimiters = "，。！？；：、,.!?;:\n" // ui-text: data
    var start = hitIndex
    while (start > 0 && boxes[start - 1].paraIndex == para && boxes[start - 1].char !in delimiters) {
        start--
    }
    var end = hitIndex
    while (end < boxes.lastIndex && boxes[end + 1].paraIndex == para && boxes[end].char !in delimiters) {
        end++
    }
    // Include trailing punctuation if right at end of clause; avoid selecting only a lone punctuation mark.
    if (end == start && end < boxes.lastIndex && boxes[end + 1].paraIndex == para) {
        end++
    }
    return start..end
}

private fun extractSelectedText(boxes: List<ReaderCharBox>, selection: IntRange): String {
    if (boxes.isEmpty()) return ""
    val start = selection.first.coerceIn(0, boxes.lastIndex)
    val end = selection.last.coerceIn(start, boxes.lastIndex)
    val sb = StringBuilder(end - start + 16)
    var prevPara = boxes[start].paraIndex
    for (i in start..end) {
        val b = boxes[i]
        if (b.paraIndex != prevPara) {
            sb.append('\n')
            prevPara = b.paraIndex
        }
        sb.append(b.char)
    }
    return sb.toString().trim()
}
