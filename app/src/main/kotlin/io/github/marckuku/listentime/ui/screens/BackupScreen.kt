package io.github.marckuku.listentime.ui.screens

import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.marckuku.listentime.R
import io.github.marckuku.listentime.backup.BackupDraft
import io.github.marckuku.listentime.backup.BackupError
import io.github.marckuku.listentime.backup.BackupException
import io.github.marckuku.listentime.backup.BackupManager
import io.github.marckuku.listentime.backup.BackupPreview
import io.github.marckuku.listentime.core.book.LocalBooksStats
import io.github.marckuku.listentime.core.designsystem.XmAlertDialog
import io.github.marckuku.listentime.core.designsystem.XmLayout
import io.github.marckuku.listentime.ui.components.BrowsePage
import io.github.marckuku.listentime.ui.components.SettingsPillButton
import io.github.marckuku.listentime.ui.components.SettingsTone
import io.github.marckuku.listentime.ui.components.SplicedSettingsGroup
import io.github.marckuku.listentime.ui.components.SplicedSettingsRow
import io.github.marckuku.listentime.ui.components.XmSwitch
import io.github.marckuku.listentime.ui.components.rememberSettingsSplicedPalette
import io.github.marckuku.listentime.ui.components.softVerticalScroll
import io.github.marckuku.listentime.ui.icons.XmIcons
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 备份与恢复: exports and restores a ZIP archive containing settings, glossaries, library, music plugins & routing,
 * reading data (bookshelf, sources, RSS, settings, purification, HTTP TTS), download records, and optionally local
 * TXT/EPUB files and account logins. Always previews archive contents before restoring and leaves playback/downloads paused.
 */
@Composable
internal fun BackupPage(
    backup: BackupManager,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var includeLogins by rememberSaveable { mutableStateOf(false) }
    var includeLocalBooks by rememberSaveable { mutableStateOf(false) }
    var confirmExportLogins by rememberSaveable { mutableStateOf(false) }
    var localStats by remember { mutableStateOf(LocalBooksStats(0, 0L)) }
    var busy by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var pendingDraft by remember { mutableStateOf<BackupDraft?>(null) }

    LaunchedEffect(backup) {
        localStats = runCatching { backup.localBooksStats() }.getOrDefault(LocalBooksStats(0, 0L))
    }

    DisposableEffect(Unit) {
        onDispose {
            pendingDraft?.cleanup()
        }
    }

    val exportSuccessText = stringResource(R.string.backup_export_saved)
    val restoreSuccessText = stringResource(R.string.backup_restore_done)
    val writeFailedText = stringResource(R.string.backup_error_write)
    val readFailedText = stringResource(R.string.backup_error_read)
    val restoreFailedText = stringResource(R.string.backup_error_restore)
    val tooLargeText = stringResource(R.string.backup_error_too_large)
    val invalidText = stringResource(R.string.backup_error_invalid)
    val unsupportedText = stringResource(R.string.backup_error_version)

    fun errorMessage(error: Throwable, fallback: String): String = when ((error as? BackupException)?.error) {
        BackupError.TooLarge -> tooLargeText
        BackupError.InvalidArchive -> invalidText
        BackupError.UnsupportedVersion -> unsupportedText
        BackupError.ReadFailed -> readFailedText
        BackupError.WriteFailed -> writeFailedText
        BackupError.RestoreFailed -> restoreFailedText
        null -> fallback
    }

    val createDocument = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri: Uri? ->
        if (uri == null || busy) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            statusMessage = null
            try {
                withContext(Dispatchers.IO) {
                    val output = context.contentResolver.openOutputStream(uri)
                        ?: throw BackupException(BackupError.WriteFailed)
                    output.use {
                        backup.exportToStream(
                            output = it,
                            includeAccounts = includeLogins,
                            includeLocalBooks = includeLocalBooks,
                        )
                    }
                }
                statusMessage = exportSuccessText
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                statusMessage = errorMessage(error, writeFailedText)
            } finally {
                busy = false
            }
        }
    }

    val openDocument = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null || busy) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            statusMessage = null
            try {
                pendingDraft?.cleanup()
                pendingDraft = null
                val draft = withContext(Dispatchers.IO) {
                    val input = context.contentResolver.openInputStream(uri)
                        ?: throw BackupException(BackupError.ReadFailed)
                    input.use { backup.inspect(it) }
                }
                pendingDraft = draft
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                statusMessage = errorMessage(error, readFailedText)
            } finally {
                busy = false
            }
        }
    }

    fun launchExport() {
        val date = LocalDate.now().toString()
        val suffix = buildString {
            if (includeLogins) append("-accounts")
            if (includeLocalBooks) append("-books")
        }
        createDocument.launch("ListenTime-$date$suffix.zip")
    }

    BrowsePage(stringResource(R.string.settings_backup), onBack) {
        SettingsPage {
            SplicedSettingsGroup(R.string.backup_section_archive) {
                item { shape ->
                    SplicedSettingsRow(
                        shape = shape,
                        title = stringResource(R.string.backup_include_logins),
                        icon = XmIcons.Outlined.Key,
                        tone = if (includeLogins) SettingsTone.Danger else SettingsTone.Amber,
                        supporting = stringResource(
                            if (includeLogins) R.string.backup_include_logins_warning else R.string.backup_include_logins_hint,
                        ),
                        enabled = !busy,
                        checked = includeLogins,
                        onClick = { includeLogins = !includeLogins },
                        trailing = { XmSwitch(checked = includeLogins, onCheckedChange = null, enabled = !busy) },
                    )
                }
                item { shape ->
                    val localSupporting = if (localStats.count > 0) {
                        stringResource(
                            R.string.backup_include_local_books_stats,
                            localStats.count,
                            Formatter.formatShortFileSize(context, localStats.totalBytes),
                        )
                    } else {
                        stringResource(R.string.backup_include_local_books_hint)
                    }
                    SplicedSettingsRow(
                        shape = shape,
                        title = stringResource(R.string.backup_include_local_books),
                        icon = XmIcons.Outlined.MenuBook,
                        tone = SettingsTone.Book,
                        supporting = localSupporting,
                        enabled = !busy,
                        checked = includeLocalBooks,
                        onClick = { includeLocalBooks = !includeLocalBooks },
                        trailing = { XmSwitch(checked = includeLocalBooks, onCheckedChange = null, enabled = !busy) },
                    )
                }
                item { shape ->
                    SplicedSettingsRow(
                        shape = shape,
                        title = stringResource(R.string.backup_export),
                        icon = XmIcons.Outlined.CloudUpload,
                        tone = SettingsTone.Listen,
                        showChevron = true,
                        enabled = !busy,
                        onClick = {
                            if (includeLogins) confirmExportLogins = true else launchExport()
                        },
                    )
                }
                item { shape ->
                    SplicedSettingsRow(
                        shape = shape,
                        title = stringResource(R.string.backup_restore),
                        icon = XmIcons.Outlined.RestartAlt,
                        tone = SettingsTone.Neutral,
                        supporting = stringResource(R.string.backup_restore_hint),
                        showChevron = true,
                        enabled = !busy,
                        onClick = {
                            openDocument.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
                        },
                    )
                }
            }

            if (busy) {
                LinearProgressIndicator(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = XmLayout.PagePadding),
                )
            }

            statusMessage?.let { message ->
                Text(
                    message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(horizontal = XmLayout.PagePadding)
                        .semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite },
                )
            }
        }
    }

    if (confirmExportLogins) {
        XmAlertDialog(
            onDismissRequest = { confirmExportLogins = false },
            title = { Text(stringResource(R.string.backup_export_logins_title)) },
            text = { Text(stringResource(R.string.backup_export_logins_body)) },
            dismissButton = {
                SettingsPillButton(
                    label = stringResource(R.string.action_cancel),
                    onClick = { confirmExportLogins = false },
                )
            },
            confirmButton = {
                SettingsPillButton(
                    label = stringResource(R.string.backup_export_confirm),
                    primary = true,
                    onClick = {
                        confirmExportLogins = false
                        launchExport()
                    },
                )
            },
        )
    }

    val draft = pendingDraft
    if (draft != null) {
        BackupPreviewDialog(
            preview = draft.preview,
            onDismiss = {
                draft.cleanup()
                pendingDraft = null
            },
            onConfirm = {
                pendingDraft = null
                scope.launch {
                    busy = true
                    statusMessage = null
                    try {
                        backup.restore(draft)
                        localStats = runCatching { backup.localBooksStats() }.getOrDefault(LocalBooksStats(0, 0L))
                        statusMessage = restoreSuccessText
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Throwable) {
                        statusMessage = errorMessage(error, restoreFailedText)
                    } finally {
                        busy = false
                    }
                }
            },
        )
    }
}

@Composable
private fun BackupPreviewDialog(
    preview: BackupPreview,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val booksSep = stringResource(R.string.backup_preview_books_sep)
    val bookParts = buildList {
        if (preview.bookCount > 0) add(stringResource(R.string.backup_preview_books_shelf, preview.bookCount))
        if (preview.bookSourceCount > 0) add(stringResource(R.string.backup_preview_books_sources, preview.bookSourceCount))
        if (preview.bookRssCount > 0) add(stringResource(R.string.backup_preview_books_rss, preview.bookRssCount))
        if (preview.bookReplaceRuleCount > 0) add(stringResource(R.string.backup_preview_books_rules, preview.bookReplaceRuleCount))
        if (preview.bookHttpTtsCount > 0) add(stringResource(R.string.backup_preview_books_tts, preview.bookHttpTtsCount))
    }

    val lines = buildList {
        formatExportTime(preview.exportTime)?.let { time ->
            add(stringResource(R.string.backup_preview_time, time))
        }
        if (preview.hasSettings) {
            add(stringResource(R.string.backup_preview_settings))
        }
        if (preview.glossaryCount > 0) {
            add(stringResource(R.string.backup_preview_glossaries, preview.glossaryCount))
        }
        if (preview.historyCount > 0) {
            add(stringResource(R.string.backup_preview_history, preview.historyCount))
        }
        if (preview.bookmarkCount > 0) {
            add(stringResource(R.string.backup_preview_bookmarks, preview.bookmarkCount))
        }
        if (preview.likedSongCount > 0 || preview.sheetCount > 0 || preview.starredSheetCount > 0) {
            add(
                stringResource(
                    R.string.backup_preview_music,
                    preview.likedSongCount,
                    preview.sheetCount + preview.starredSheetCount,
                ),
            )
        }
        when {
            preview.pluginCount > 0 && preview.pluginSubscriptionCount > 0 ->
                add(stringResource(R.string.backup_preview_plugins_with_subs, preview.pluginCount, preview.pluginSubscriptionCount))
            preview.pluginCount > 0 ->
                add(stringResource(R.string.backup_preview_plugins, preview.pluginCount))
            preview.pluginSubscriptionCount > 0 ->
                add(stringResource(R.string.backup_preview_plugin_subs_only, preview.pluginSubscriptionCount))
        }
        if (bookParts.isNotEmpty()) {
            add(stringResource(R.string.backup_preview_books, bookParts.joinToString(booksSep)))
        }
        if (preview.localBookCount > 0) {
            add(stringResource(R.string.backup_preview_local_books, preview.localBookCount))
        }
        if (preview.downloadCount > 0) {
            add(stringResource(R.string.backup_preview_downloads, preview.downloadCount))
        }
        add(
            if (preview.includeLogins) {
                stringResource(R.string.backup_preview_accounts_included, preview.accountCount)
            } else {
                stringResource(R.string.backup_preview_accounts_omitted)
            },
        )
    }

    val palette = rememberSettingsSplicedPalette()
    XmAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.backup_preview_title)) },
        text = {
            Column(
                Modifier.softVerticalScroll(panel = true),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = palette.cardSurface,
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        lines.forEach { line ->
                            Text(line, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                if (preview.remapsDownloadFolder) {
                    Text(
                        stringResource(R.string.backup_preview_remap_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    stringResource(R.string.backup_preview_footer),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        dismissButton = {
            SettingsPillButton(
                label = stringResource(R.string.action_cancel),
                onClick = onDismiss,
            )
        },
        confirmButton = {
            SettingsPillButton(
                label = stringResource(R.string.backup_restore_confirm),
                primary = true,
                onClick = onConfirm,
            )
        },
    )
}

private fun formatExportTime(iso: String): String? = runCatching {
    val instant = Instant.parse(iso)
    val local = instant.atZone(ZoneId.systemDefault())
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).format(local)
}.getOrNull()
