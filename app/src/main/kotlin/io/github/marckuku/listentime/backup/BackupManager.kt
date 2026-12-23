package io.github.marckuku.listentime.backup

import io.github.marckuku.listentime.XmApplication
import io.github.marckuku.listentime.core.book.LocalBooksStats
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Coordinates exporting and restoring Listen Time ZIP backups across settings, library, music plugins,
 * books (sources, shelf, RSS, settings, purification, HTTP TTS, covers, optional local files), downloads
 * and (optionally) account logins. Playback, narration and downloads are paused before restoring.
 */
class BackupManager(private val app: XmApplication) {
    suspend fun localBooksStats(): LocalBooksStats = withContext(Dispatchers.IO) {
        app.books.localBooksStats()
    }

    suspend fun exportToStream(
        output: OutputStream,
        includeAccounts: Boolean,
        includeLocalBooks: Boolean,
    ) = withContext(Dispatchers.IO) {
        val settings = BackupSettingsPayload(
            appearance = app.appearance.state.value,
            contentPreference = app.contentPreference.state.value,
            autoCheckUpdates = app.updates.state.value.autoCheck,
            musicPlayQuality = app.musicQuality.play.value,
            musicDownloadQuality = app.musicQuality.download.value,
            episodeCacheLimit = app.episodeCache.limit,
            musicCacheLimit = app.musicMediaCache.limit,
            albumSkips = app.albumSkips.exportAll(),
            albumAudio = app.albumAudio.exportAll(),
            glossaries = app.speech.glossaries.allModified(),
            autoTranscribe = app.speech.autoTranscribe.value,
            musicBrowsePrefs = app.musicBrowsePrefs.exportSnapshot(),
            aiConfig = app.aiSettings.exportForBackup(includeApiKey = includeAccounts),
        )
        val listens = app.listens.exportAll()
        val bookmarks = app.bookmarks.all()
        val musicLibrary = app.musicLibrary.exportJson()
        val downloads = app.downloads.exportTasksJson()
        val pluginsExport = app.plugins.exportBackup()
        val booksExport = app.books.exportBackup(includeLocalBooks = includeLocalBooks)
        val accounts = if (includeAccounts) {
            app.accounts.load()
            app.accounts.exportSnapshot()
        } else {
            null
        }
        BackupArchive.encodeToStream(
            output = output,
            versionName = app.updates.versionLabel,
            exportTimeIso = Instant.now().toString(),
            downloadRoot = app.downloads.downloadDirectory.absolutePath,
            settings = settings,
            listens = listens,
            bookmarks = bookmarks,
            musicLibrary = musicLibrary,
            downloads = downloads,
            accounts = accounts,
            pluginsIndexJson = pluginsExport.indexJson,
            pluginFiles = pluginsExport.files.map { (name, file) -> BackupStreamFile("plugins/$name", file) },
            booksJson = booksExport.json,
            bookAssets = booksExport.assets.map { asset -> BackupStreamFile(asset.entryPath, asset.file) },
        )
    }

    suspend fun inspect(input: InputStream): BackupDraft = withContext(Dispatchers.IO) {
        purgeStaleTempArchives()
        val tempFile = File.createTempFile(TempPrefix, ".zip", app.cacheDir)
        try {
            BackupArchive.copyBoundedToFile(input, tempFile)
            BackupArchive.inspectFile(
                archiveFile = tempFile,
                currentDownloadRoot = app.downloads.downloadDirectory.absolutePath,
                decodeDownloads = app.downloads::decodeTasksJson,
            )
        } catch (t: Throwable) {
            runCatching { tempFile.delete() }
            throw t
        }
    }

    suspend fun restore(draft: BackupDraft) = withContext(Dispatchers.IO) {
        try {
            // Stop live playback, narration and active transfers before replacing local state.
            withContext(Dispatchers.Main) {
                app.arbiter.pause()
                app.bookReadAloud.stop()
            }
            app.downloads.pauseAll()
            app.books.cacheDownloader.cancelAll()

            draft.settings?.let { s ->
                s.appearance?.let { a ->
                    app.appearance.setThemeMode(a.themeMode)
                    app.appearance.setSeedColor(a.seedColor)
                    app.appearance.setOledBlack(a.oledBlack)
                    app.appearance.setTextScale(a.textScale)
                    app.appearance.setDynamicColor(a.dynamicColor)
                }
                s.contentPreference?.let(app.contentPreference::set)
                s.autoCheckUpdates?.let(app.updates::setAutoCheck)
                s.musicPlayQuality?.let(app.musicQuality::setPlay)
                s.musicDownloadQuality?.let(app.musicQuality::setDownload)
                s.musicBrowsePrefs?.let(app.musicBrowsePrefs::restoreSnapshot)
                s.episodeCacheLimit?.let { app.episodeCache.setLimit(it) }
                s.musicCacheLimit?.let { app.musicMediaCache.setLimit(it) }
                s.albumSkips?.let(app.albumSkips::replaceAll)
                s.albumAudio?.let(app.albumAudio::replaceAll)
                s.glossaries?.let(app.speech.glossaries::replaceAll)
                s.autoTranscribe?.let(app.speech::setAutoTranscribe)
                s.aiConfig?.let(app.aiSettings::restoreFromBackup)
            }

            draft.listens?.let { app.listens.replaceAll(it) }
            draft.bookmarks?.let { app.bookmarks.replaceAll(it) }
            draft.musicLibrary?.let { app.musicLibrary.replaceFromJson(it) }
            draft.downloads?.let { app.downloads.replaceFromBackup(it, draft.preview.downloadRoot) }

            // Only replace plugins/books when present in the archive (so restoring a v1 backup preserves existing ones).
            draft.pluginsIndexJson?.let { indexJson ->
                app.plugins.restoreBackup(indexJson, draft.pluginScripts)
            }
            draft.books?.let { bookData ->
                val archive = draft.archiveFile
                if (archive != null && archive.isFile) {
                    ZipFile(archive).use { zip ->
                        app.books.restoreBackup(bookData) { entryPath ->
                            zip.getEntry(entryPath)?.let { zip.getInputStream(it) }
                        }
                    }
                } else {
                    app.books.restoreBackup(bookData) { null }
                }
            }

            draft.accounts?.let { incoming ->
                app.accounts.load()
                app.accounts.restoreSnapshot(incoming)
            }
        } finally {
            draft.cleanup()
        }
    }

    private fun purgeStaleTempArchives() {
        app.cacheDir.listFiles().orEmpty().forEach { f ->
            if (f.isFile && f.name.startsWith(TempPrefix) && f.name.endsWith(".zip")) {
                runCatching { f.delete() }
            }
        }
    }

    private companion object {
        const val TempPrefix = "backup_inspect_"
    }
}
