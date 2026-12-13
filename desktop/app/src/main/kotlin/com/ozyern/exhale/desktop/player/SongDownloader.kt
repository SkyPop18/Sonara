/*
 * Exhale Project Original (2026)
 * ozyern (github.com/ozyern)
 * Licensed Under GPL-3.0 | see git history for contributors
 */

package com.ozyern.exhale.desktop.player

import com.ozyern.exhale.desktop.data.DesktopPrefs
import com.ozyern.exhale.desktop.ui.AppToast
import com.ozyern.exhale.desktop.ui.pages.clean
import com.ozyern.exhale.innertube.YouTube
import com.ozyern.exhale.innertube.models.SongItem
import com.ozyern.exhale.innertube.utils.completed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.awt.Desktop
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

data class PlaylistDownloadProgress(
    val playlistId: String,
    val title: String,
    val completed: Int,
    val total: Int,
    val failed: Int = 0,
    val activeSongTitle: String? = null,
)

object SongDownloader {
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val downloadSemaphore = Semaphore(3)
    private val songJobs = ConcurrentHashMap<String, Job>()
    private val playlistJobs = ConcurrentHashMap<String, Job>()

    private val _downloadingIds = MutableStateFlow<Set<String>>(emptySet())
    val downloadingIds: StateFlow<Set<String>> = _downloadingIds.asStateFlow()

    private val _playlistDownloads = MutableStateFlow<Map<String, PlaylistDownloadProgress>>(emptyMap())
    val playlistDownloads: StateFlow<Map<String, PlaylistDownloadProgress>> = _playlistDownloads.asStateFlow()

    fun downloadDir(): File = File(System.getProperty("user.home"), "Music/Sonara").apply { mkdirs() }

    fun isDownloading(id: String): Boolean = id in _downloadingIds.value
    fun isDownloaded(id: String): Boolean = DesktopPrefs.isDownloaded(id)
    fun isPlaylistDownloading(playlistId: String): Boolean = playlistId in _playlistDownloads.value

    fun isPlaylistDownloaded(playlistId: String, songs: List<SongItem>? = null): Boolean {
        val saved = DesktopPrefs.downloadedPlaylist(playlistId) ?: return false
        val targetIds = songs?.takeIf { it.isNotEmpty() }?.map { it.id } ?: saved.songIds
        if (targetIds.isEmpty()) return false
        val downloadedSet = DesktopPrefs.downloaded.value
        return targetIds.all { it in downloadedSet }
    }

    internal fun sanitizedBaseName(song: SongItem): String {
        val artist = song.artists.joinToString(", ") { it.name }.ifBlank { "Unknown Artist" }
        val rawName = "$artist - ${song.title}"
        return rawName.replace(Regex("""[\\/:*?"<>|]"""), "_").take(180)
    }

    internal fun extensionForMime(mimeType: String): String = when {
        "mp4" in mimeType || "m4a" in mimeType -> ".m4a"
        "opus" in mimeType || "webm" in mimeType -> ".opus"
        "flac" in mimeType -> ".flac"
        else -> ".m4a"
    }

    internal fun findLocalFileInDir(dir: File, song: SongItem): File? {
        val base = sanitizedBaseName(song)
        return listOf(".flac", ".m4a", ".opus", ".webm", ".mp3")
            .asSequence()
            .map { ext -> File(dir, base + ext) }
            .firstOrNull { it.isFile && it.length() > 0L }
    }

    fun findLocalFile(song: SongItem): File? {
        DesktopPrefs.downloadedFilePath(song.id)
            ?.let(::File)
            ?.takeIf { it.isFile && it.length() > 0L }
            ?.let { return it }
        return findLocalFileInDir(downloadDir(), song)
    }

    fun resolvedLocalStream(song: SongItem): ResolvedStream? {
        if (!DesktopPrefs.isDownloaded(song.id)) return null
        val file = findLocalFile(song) ?: return null
        val ext = file.extension.lowercase()
        val mime = when (ext) {
            "flac" -> "audio/flac"
            "opus", "webm" -> "audio/webm; codecs=\"opus\""
            "mp3" -> "audio/mpeg"
            else -> "audio/mp4; codecs=\"mp4a.40.2\""
        }
        return ResolvedStream(
            url = file.absolutePath,
            headers = StreamHeaders("Sonara", null, null),
            mimeType = mime,
            bitrate = 0,
            clientName = "Downloaded",
            loudnessDb = null,
            lossless = ext == "flac",
            sourceLabel = "Downloaded",
        )
    }

    fun openDownloadFolder() {
        val dir = downloadDir()
        runCatching {
            if (Desktop.isDesktopSupported()) Desktop.getDesktop().open(dir)
        }.onFailure {
            AppToast.show("Downloads folder: ${dir.absolutePath}")
        }
    }

    fun revealSongFile(song: SongItem) {
        val file = findLocalFile(song)
        if (file == null) {
            openDownloadFolder()
            return
        }
        val os = System.getProperty("os.name").orEmpty()
        val opened = runCatching {
            if (os.contains("Windows", ignoreCase = true)) {
                ProcessBuilder("explorer.exe", "/select,${file.absolutePath}").start()
                true
            } else {
                false
            }
        }.getOrDefault(false)
        if (!opened) openDownloadFolder()
    }

    fun download(song: SongItem) {
        if (isDownloading(song.id)) {
            AppToast.show("Already downloading \"${song.title}\"")
            return
        }

        val job = scope.launch {
            AppToast.show("Downloading \"${song.title}\"...")
            val result = downloadSongFile(song)
            withContext(Dispatchers.Main) {
                result.onSuccess {
                    AppToast.show("Downloaded \"${song.title}\" to Music/Sonara")
                }.onFailure { e ->
                    if (e !is CancellationException) {
                        AppToast.show("Download failed: ${e.message ?: "Unknown error"}")
                    }
                }
            }
        }
        songJobs[song.id] = job
        job.invokeOnCompletion { songJobs.remove(song.id, job) }
    }

    fun downloadSongs(songs: List<SongItem>, collectionTitle: String? = null) {
        val unique = songs.distinctBy { it.id }
        if (unique.isEmpty()) return
        scope.launch {
            val label = collectionTitle ?: "${unique.size} songs"
            withContext(Dispatchers.Main) { AppToast.show("Downloading $label...") }
            var ok = 0
            var failed = 0
            coroutineScope {
                unique.map { song ->
                    async {
                        downloadSemaphore.withPermit {
                            val existing = findLocalFile(song)
                            if (isDownloaded(song.id) && existing != null) {
                                DesktopPrefs.markDownloaded(song, existing.absolutePath)
                                true
                            } else {
                                downloadSongFile(song).isSuccess
                            }
                        }
                    }
                }.awaitAll().forEach { if (it) ok++ else failed++ }
            }
            withContext(Dispatchers.Main) {
                if (failed == 0) {
                    AppToast.show("Downloaded $ok ${if (ok == 1) "song" else "songs"} to Music/Sonara")
                } else {
                    AppToast.show("Downloaded $ok/${unique.size} songs ($failed failed)")
                }
            }
        }
    }

    fun downloadPlaylist(
        playlistId: String,
        title: String,
        author: String? = null,
        thumbnail: String? = null,
        initialSongs: List<SongItem> = emptyList(),
        continuation: String? = null,
    ) {
        if (isPlaylistDownloading(playlistId)) {
            AppToast.show("Already downloading \"$title\"")
            return
        }

        val job = scope.launch {
            _playlistDownloads.update {
                it + (playlistId to PlaylistDownloadProgress(playlistId, title, completed = 0, total = initialSongs.size.coerceAtLeast(1)))
            }
            try {
                var resolvedTitle = title
                var resolvedAuthor = author
                var resolvedThumb = thumbnail

                val allSongs: List<SongItem> = when {
                    playlistId.startsWith("local:") -> {
                        val local = initialSongs.ifEmpty { DesktopPrefs.playlistSongs(playlistId) }.distinctBy { it.id }
                        if (resolvedTitle.isBlank()) {
                            DesktopPrefs.playlists.value.find { it.id == playlistId }?.let {
                                resolvedTitle = it.name
                                resolvedThumb = resolvedThumb ?: it.thumbnail
                            }
                        }
                        local
                    }
                    initialSongs.isNotEmpty() && continuation == null -> initialSongs.distinctBy { it.id }
                    initialSongs.isNotEmpty() && continuation != null -> {
                        val collected = initialSongs.toMutableList()
                        var next: String? = continuation
                        while (next != null) {
                            val page = YouTube.playlistContinuation(next).getOrNull() ?: break
                            val nextSongs = page.songs.clean()
                            if (nextSongs.isEmpty()) break
                            collected += nextSongs
                            val candidate = page.continuation
                            next = candidate?.takeIf { it != next }
                        }
                        collected.distinctBy { it.id }
                    }
                    else -> {
                        val page = YouTube.playlist(playlistId).completed().getOrNull()
                        if (page != null) {
                            resolvedTitle = page.playlist.title.ifBlank { resolvedTitle }
                            resolvedAuthor = resolvedAuthor ?: page.playlist.author?.name
                            resolvedThumb = resolvedThumb ?: page.playlist.thumbnail
                            page.songs.clean().distinctBy { it.id }
                        } else {
                            DesktopPrefs.downloadedPlaylistSongs(playlistId)
                        }
                    }
                }

                if (allSongs.isEmpty()) {
                    withContext(Dispatchers.Main) { AppToast.show("No songs found in \"$resolvedTitle\"") }
                    return@launch
                }

                DesktopPrefs.saveDownloadedPlaylist(
                    id = playlistId,
                    name = resolvedTitle,
                    author = resolvedAuthor,
                    thumbnail = resolvedThumb,
                    songs = allSongs,
                )

                val total = allSongs.size
                val doneCount = AtomicInteger(0)
                val failCount = AtomicInteger(0)
                _playlistDownloads.update {
                    it + (playlistId to PlaylistDownloadProgress(playlistId, resolvedTitle, completed = 0, total = total))
                }
                withContext(Dispatchers.Main) {
                    AppToast.show("Downloading playlist \"$resolvedTitle\" ($total songs)...")
                }

                coroutineScope {
                    allSongs.map { song ->
                        async {
                            downloadSemaphore.withPermit {
                                _playlistDownloads.update { current ->
                                    val prev = current[playlistId] ?: return@update current
                                    current + (playlistId to prev.copy(activeSongTitle = song.title))
                                }
                                val existing = findLocalFile(song)
                                val ok = if (isDownloaded(song.id) && existing != null) {
                                    DesktopPrefs.markDownloaded(song, existing.absolutePath)
                                    true
                                } else {
                                    downloadSongFile(song).isSuccess
                                }
                                val completedNow = doneCount.incrementAndGet()
                                val failedNow = if (ok) failCount.get() else failCount.incrementAndGet()
                                _playlistDownloads.update { current ->
                                    val prev = current[playlistId] ?: return@update current
                                    current + (playlistId to prev.copy(completed = completedNow, failed = failedNow))
                                }
                            }
                        }
                    }.awaitAll()
                }

                val failedFinal = failCount.get()
                val okFinal = total - failedFinal
                withContext(Dispatchers.Main) {
                    if (failedFinal == 0) {
                        AppToast.show("Downloaded playlist \"$resolvedTitle\" ($okFinal songs)")
                    } else {
                        AppToast.show("Downloaded $okFinal/$total songs from \"$resolvedTitle\" ($failedFinal failed)")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    AppToast.show("Playlist download failed: ${e.message ?: "Unknown error"}")
                }
            } finally {
                _playlistDownloads.update { it - playlistId }
                playlistJobs.remove(playlistId)
            }
        }
        playlistJobs[playlistId] = job
    }

    fun cancelDownload(songId: String) {
        songJobs.remove(songId)?.cancel()
    }

    fun cancelPlaylistDownload(playlistId: String) {
        playlistJobs.remove(playlistId)?.cancel()
        _playlistDownloads.update { it - playlistId }
        AppToast.show("Cancelled playlist download")
    }

    fun removeDownload(song: SongItem, deleteFile: Boolean = true) {
        cancelDownload(song.id)
        if (deleteFile) {
            runCatching { findLocalFile(song)?.delete() }
        }
        DesktopPrefs.unmarkDownloaded(song.id)
        AppToast.show("Removed download for \"${song.title}\"")
    }

    fun removePlaylistDownload(playlistId: String, removeOrphanSongs: Boolean = true) {
        cancelPlaylistDownload(playlistId)
        val playlistSongs = DesktopPrefs.downloadedPlaylistSongs(playlistId)
        DesktopPrefs.removeDownloadedPlaylist(playlistId)
        if (removeOrphanSongs && playlistSongs.isNotEmpty()) {
            val remainingPlaylistSongIds = DesktopPrefs.downloadedPlaylists.value
                .flatMapTo(HashSet()) { it.songIds }
            val byId = DesktopPrefs.downloadedSongs.value.associateBy { it.id }
            playlistSongs.forEach { song ->
                if (song.id !in remainingPlaylistSongIds) {
                    val target = byId[song.id] ?: song
                    runCatching { findLocalFile(target)?.delete() }
                    DesktopPrefs.unmarkDownloaded(song.id)
                }
            }
        }
        AppToast.show("Removed downloaded playlist")
    }

    private suspend fun downloadSongFile(song: SongItem): Result<File> {
        val existing = findLocalFile(song)
        if (DesktopPrefs.isDownloaded(song.id) && existing != null) {
            DesktopPrefs.markDownloaded(song, existing.absolutePath)
            return Result.success(existing)
        }
        _downloadingIds.update { it + song.id }
        var tempFile: File? = null
        return try {
            val resolved = StreamResolver.resolve(song.id).getOrThrow()
            val ext = extensionForMime(resolved.mimeType)
            val musicDir = downloadDir()
            val safeName = sanitizedBaseName(song) + ext
            val destFile = File(musicDir, safeName)
            tempFile = File(musicDir, "$safeName.part")

            val reqBuilder = Request.Builder()
                .url(resolved.url)
                .header("User-Agent", resolved.headers.userAgent)

            resolved.headers.origin?.let { reqBuilder.header("Origin", it) }
            resolved.headers.referer?.let { reqBuilder.header("Referer", it) }

            client.newCall(reqBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) error("HTTP ${response.code}")
                tempFile.outputStream().use { out ->
                    response.body.byteStream().copyTo(out)
                }
            }

            if (tempFile.exists() && tempFile.length() > 0) {
                if (destFile.exists()) destFile.delete()
                if (!tempFile.renameTo(destFile)) {
                    tempFile.copyTo(destFile, overwrite = true)
                    tempFile.delete()
                }
                DesktopPrefs.markDownloaded(song, destFile.absolutePath)
                Result.success(destFile)
            } else {
                tempFile.delete()
                error("Downloaded file is empty")
            }
        } catch (e: CancellationException) {
            tempFile?.delete()
            throw e
        } catch (e: Exception) {
            tempFile?.delete()
            Result.failure(e)
        } finally {
            _downloadingIds.update { it - song.id }
        }
    }
}
