/*
 * Exhale Project Original (2026)
 * ozyern (github.com/ozyern)
 * Licensed Under GPL-3.0 | see git history for contributors
 */

package com.ozyern.exhale.desktop.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ozyern.exhale.desktop.data.DesktopPrefs
import com.ozyern.exhale.desktop.data.DownloadedPlaylist
import com.ozyern.exhale.desktop.player.DesktopPlayer
import com.ozyern.exhale.desktop.player.PlayerState
import com.ozyern.exhale.desktop.player.PlaylistDownloadProgress
import com.ozyern.exhale.desktop.player.SongDownloader
import com.ozyern.exhale.desktop.ui.ItemCard
import com.ozyern.exhale.desktop.ui.LocalNavigator
import com.ozyern.exhale.desktop.ui.NavIcons
import com.ozyern.exhale.desktop.ui.OptionsIcons
import com.ozyern.exhale.desktop.ui.SongRow
import com.ozyern.exhale.desktop.ui.TransportIcons
import com.ozyern.exhale.desktop.ui.cascade
import com.ozyern.exhale.desktop.ui.glass.glassPlate
import com.ozyern.exhale.desktop.ui.home.ChromeInsets
import com.ozyern.exhale.desktop.ui.home.LargeTitle
import com.ozyern.exhale.desktop.ui.home.SectionHeader
import com.ozyern.exhale.desktop.ui.pages.PillButton
import com.ozyern.exhale.desktop.ui.rememberCascade
import com.ozyern.exhale.desktop.ui.typingField
import com.ozyern.exhale.innertube.models.Artist
import com.ozyern.exhale.innertube.models.PlaylistItem
import com.ozyern.exhale.innertube.models.SongItem

private val DownloadTabs = listOf("All", "Playlists", "Songs")

/**
 * The Library -> Downloaded section: downloaded playlists shown as playlists at the top,
 * downloaded songs (including singles) listed below, active download progress, and one-click
 * access to the local `Music/Sonara` folder.
 */
@Composable
fun DownloadedScreen(
    player: DesktopPlayer,
    state: PlayerState,
    insets: ChromeInsets,
) {
    val downloadedPlaylists by DesktopPrefs.downloadedPlaylists.collectAsState()
    val downloadedSongs by DesktopPrefs.downloadedSongs.collectAsState()
    val downloadedIds by DesktopPrefs.downloaded.collectAsState()
    val playlistDownloads by SongDownloader.playlistDownloads.collectAsState()
    val downloadingIds by SongDownloader.downloadingIds.collectAsState()
    val navigator = LocalNavigator.current
    val downloadFolder = remember { SongDownloader.downloadDir().absolutePath }

    var filterTab by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    val trimmedQuery = query.trim()

    val playlistSongIds = remember(downloadedPlaylists) {
        downloadedPlaylists.flatMapTo(HashSet()) { it.songIds }
    }
    val singleSongs = remember(downloadedSongs, playlistSongIds) {
        downloadedSongs.filterNot { it.id in playlistSongIds }
    }

    val filteredPlaylists = remember(downloadedPlaylists, trimmedQuery) {
        if (trimmedQuery.isEmpty()) downloadedPlaylists
        else downloadedPlaylists.filter {
            it.name.contains(trimmedQuery, ignoreCase = true) ||
                it.author?.contains(trimmedQuery, ignoreCase = true) == true
        }
    }

    val baseSongs = if (filterTab == 2 && downloadedPlaylists.isNotEmpty()) singleSongs else downloadedSongs
    val filteredSongs = remember(baseSongs, trimmedQuery) {
        if (trimmedQuery.isEmpty()) baseSongs
        else baseSongs.filter { song ->
            song.title.contains(trimmedQuery, ignoreCase = true) ||
                song.artists.any { it.name.contains(trimmedQuery, ignoreCase = true) }
        }
    }

    val showPlaylists = filterTab != 2 && filteredPlaylists.isNotEmpty()
    val showSongs = filterTab != 1 && filteredSongs.isNotEmpty()
    val cascade = rememberCascade("downloaded", ready = downloadedSongs.isNotEmpty() || downloadedPlaylists.isNotEmpty())

    LazyVerticalGrid(
        columns = GridCells.Adaptive(420.dp),
        contentPadding = PaddingValues(
            start = insets.start + 20.dp,
            end = 40.dp,
            top = 30.dp,
            bottom = insets.bottom + 16.dp,
        ),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    LargeTitle("Downloaded")
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Saved to $downloadFolder",
                        fontSize = 12.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(12.dp))
                DownloadSearchField(query, onQuery = { query = it })
            }
        }

        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(
                Modifier.padding(top = 10.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val playTarget = if (filteredSongs.isNotEmpty()) filteredSongs else downloadedSongs
                PillButton("Play", TransportIcons.Play, primary = true, enabled = playTarget.isNotEmpty()) {
                    player.play(playTarget, 0)
                }
                PillButton("Shuffle", TransportIcons.Shuffle, primary = false, enabled = playTarget.isNotEmpty()) {
                    player.play(playTarget.shuffled(), 0)
                }
                PillButton("Open Folder", NavIcons.Folder, primary = false) {
                    SongDownloader.openDownloadFolder()
                }
                Spacer(Modifier.width(4.dp))
                val summary = buildList {
                    if (downloadedPlaylists.isNotEmpty()) {
                        add("${downloadedPlaylists.size} ${if (downloadedPlaylists.size == 1) "playlist" else "playlists"}")
                    }
                    add("${downloadedSongs.size} ${if (downloadedSongs.size == 1) "song" else "songs"}")
                }.joinToString(" · ")
                Text(summary, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        if (downloadedPlaylists.isNotEmpty() || downloadedSongs.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(
                    Modifier.padding(top = 4.dp, bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DownloadTabs.forEachIndexed { idx, label ->
                        val active = idx == filterTab
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(18.dp))
                                .background(
                                    if (active) MaterialTheme.colorScheme.primary
                                    else Color.White.copy(alpha = 0.08f),
                                )
                                .clickable { filterTab = idx }
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                        ) {
                            Text(
                                when (idx) {
                                    1 -> "$label (${downloadedPlaylists.size})"
                                    2 -> if (downloadedPlaylists.isNotEmpty()) "Single Songs (${singleSongs.size})" else "$label (${downloadedSongs.size})"
                                    else -> label
                                },
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }

        if (playlistDownloads.isNotEmpty() || downloadingIds.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(
                    Modifier.padding(bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    playlistDownloads.values.forEach { progress ->
                        ActivePlaylistDownloadBanner(progress) {
                            SongDownloader.cancelPlaylistDownload(progress.playlistId)
                        }
                    }
                    if (playlistDownloads.isEmpty() && downloadingIds.isNotEmpty()) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .glassPlate(RoundedCornerShape(14.dp))
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                        ) {
                            Text(
                                "Downloading ${downloadingIds.size} ${if (downloadingIds.size == 1) "song" else "songs"}...",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }

        if (downloadedPlaylists.isEmpty() && downloadedSongs.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.padding(vertical = 24.dp)) {
                    Text(
                        "No downloads yet",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Right-click any playlist or song, or click ⋯ -> Download in a playlist. Downloaded songs are stored in $downloadFolder and playlists appear here ready to play offline.",
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            if (showPlaylists) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.padding(top = 6.dp, bottom = 8.dp)) {
                        SectionHeader(null, "Downloaded Playlists")
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    DownloadedPlaylistsGrid(
                        playlists = filteredPlaylists,
                        downloadedIds = downloadedIds,
                        onOpen = { pl ->
                            navigator?.openDownloadedPlaylist?.invoke(pl.id, pl.name, pl.thumbnail)
                                ?: navigator?.openPlaylist?.invoke(pl.id, pl.name, pl.thumbnail)
                        },
                        onPlay = { pl ->
                            val songs = DesktopPrefs.downloadedPlaylistSongs(pl.id)
                            if (songs.isNotEmpty()) player.play(songs, 0)
                        },
                    )
                }
            }

            if (showSongs) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.padding(top = if (showPlaylists) 18.dp else 4.dp, bottom = 6.dp)) {
                        val songsHeading = when {
                            filterTab == 2 && downloadedPlaylists.isNotEmpty() -> "Single Downloaded Songs"
                            downloadedPlaylists.isNotEmpty() -> "Downloaded Songs"
                            else -> "Songs"
                        }
                        SectionHeader(null, songsHeading)
                    }
                }
                itemsIndexed(filteredSongs, key = { i, song -> "dl:$i:${song.id}" }) { i, song ->
                    Box(Modifier.cascade(i, cascade)) {
                        SongRow(
                            song = song,
                            isActive = song.id == state.current?.id,
                            onClick = { player.play(filteredSongs, i) },
                            player = player,
                        )
                    }
                }
            } else if (trimmedQuery.isNotEmpty() && !showPlaylists) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        "No downloads match “$trimmedQuery”.",
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 20.dp),
                    )
                }
            } else if (filterTab == 2 && filteredSongs.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        "No single songs downloaded yet. Use Download on any song's ⋯ menu to save individual tracks here.",
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 20.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ActivePlaylistDownloadBanner(
    progress: PlaylistDownloadProgress,
    onCancel: () -> Unit,
) {
    val fraction = (progress.completed.toFloat() / progress.total.coerceAtLeast(1)).coerceIn(0f, 1f)
    Column(
        Modifier
            .fillMaxWidth()
            .glassPlate(RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(OptionsIcons.Download, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "Downloading “${progress.title}” · ${progress.completed} / ${progress.total}",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                progress.activeSongTitle?.let { track ->
                    Text(
                        track,
                        fontSize = 11.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Text(
                "Cancel",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onCancel)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.12f)),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(fraction)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
            )
        }
    }
}

@Composable
private fun DownloadedPlaylistsGrid(
    playlists: List<DownloadedPlaylist>,
    downloadedIds: Set<String>,
    onOpen: (DownloadedPlaylist) -> Unit,
    onPlay: (DownloadedPlaylist) -> Unit,
) {
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        playlists.forEach { pl ->
            val readyCount = pl.songIds.count { it in downloadedIds }
            val countText = if (readyCount == pl.songIds.size) {
                "${pl.songIds.size} ${if (pl.songIds.size == 1) "song" else "songs"}"
            } else {
                "$readyCount / ${pl.songIds.size} downloaded"
            }
            val item = remember(pl, countText) {
                PlaylistItem(
                    id = pl.id,
                    title = pl.name,
                    author = pl.author?.let { Artist(name = it, id = null) },
                    songCountText = countText,
                    thumbnail = pl.thumbnail,
                    playEndpoint = null,
                    shuffleEndpoint = null,
                    radioEndpoint = null,
                )
            }
            ItemCard(
                item = item,
                isActive = false,
                onClick = { onOpen(pl) },
                artSize = 176.dp,
                onPlay = { onPlay(pl) },
            )
        }
    }
}

@Composable
private fun DownloadSearchField(query: String, onQuery: (String) -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier
            .width(220.dp)
            .height(34.dp)
            .clip(shape)
            .background(Color.White.copy(alpha = 0.08f))
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(NavIcons.Search, null, tint = Color.White.copy(alpha = 0.55f), modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(7.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) {
                Text("Find in Downloads", fontSize = 13.sp, color = Color.White.copy(alpha = 0.45f), maxLines = 1)
            }
            BasicTextField(
                value = query,
                onValueChange = onQuery,
                singleLine = true,
                textStyle = TextStyle(fontSize = 13.sp, color = Color.White),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier.fillMaxWidth().typingField(),
            )
        }
        if (query.isNotEmpty()) {
            Box(
                Modifier.size(20.dp).clip(CircleShape).clickable { onQuery("") },
                contentAlignment = Alignment.Center,
            ) {
                Text("×", fontSize = 13.sp, color = Color.White.copy(alpha = 0.75f))
            }
        }
    }
}
