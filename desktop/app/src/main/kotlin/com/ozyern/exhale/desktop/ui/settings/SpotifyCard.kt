package com.ozyern.exhale.desktop.ui.settings

import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import com.ozyern.exhale.desktop.data.DesktopPrefs
import com.ozyern.exhale.desktop.data.MusicLinks
import com.ozyern.exhale.desktop.data.SpotifyLibrary
import com.ozyern.exhale.desktop.data.SpotifyList
import com.ozyern.exhale.innertube.models.SongItem
import kotlinx.coroutines.*

@Composable
internal fun SpotifyCard() {
    val scope = rememberCoroutineScope()
    var connected by remember { mutableStateOf(SpotifyLibrary.connected) }
    var lists by remember { mutableStateOf<List<SpotifyList>?>(null) }
    var expanded by remember { mutableStateOf(false) }
    var limit by remember { mutableIntStateOf(10) }
    var job by remember { mutableStateOf<Job?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    fun runAction(label: String, action: suspend () -> Unit) {
        if (job != null) return
        message = label
        job = scope.launch {
            try {
                action()
            } catch (_: TimeoutCancellationException) {
                message = "Spotify timed out. Try again."
            } catch (e: CancellationException) {
                message = "Cancelled."
                throw e
            } catch (e: IllegalStateException) {
                message = e.message ?: "Spotify couldn't finish. Try again."
            } catch (_: Exception) {
                message = "Couldn't connect to Spotify. Close the Spotify sign-in window and retry."
            } finally {
                job = null
            }
        }
    }

    fun load(login: Boolean) = runAction(if (login) "Finish signing in in the browser…" else "Reading your Spotify library…") {
        lists = SpotifyLibrary.playlists(login)
        connected = true
        expanded = true
        limit = 10
        message = null
    }

    fun importList(list: SpotifyList) = runAction("Reading ${list.name}…") {
        val tracks = SpotifyLibrary.tracks(list)
        val matches = linkedMapOf<String, SongItem>()
        tracks.forEachIndexed { index, track ->
            message = "Matching song ${index + 1} of ${tracks.size}…"
            val song = withContext(Dispatchers.IO) { MusicLinks.matchSong(track.title, track.artist) }
            if (song != null) matches[song.id] = song
        }
        if (matches.isEmpty()) {
            message = "No matching songs found for ${list.name}."
        } else {
            DesktopPrefs.createPlaylist(list.name, matches.values.toList())
            message = "Imported ${matches.size} of ${tracks.size} songs into ${list.name}."
        }
    }

    RowShell(if (connected) "Spotify connected" else "Sign in to Spotify",
        message ?: if (connected) "Import playlists as local copies using YouTube Music matches."
        else "Sign in through your browser to bring your playlists into Sonara.") {
        when {
            job != null -> OutlinedButton(onClick = { job?.cancel() }) { Text("Cancel") }
            !connected -> Button(onClick = { load(true) }) { Text("Sign in") }
            else -> OutlinedButton(onClick = {
                runAction("Signing out…") {
                    SpotifyLibrary.disconnect()
                    lists = null
                    connected = false
                    message = null
                }
            }) { Text("Sign out") }
        }
    }
    if (!connected) return
    RowDivider()
    RowShell("Playlists", lists?.let { "${it.size - 1} playlists and Liked Songs" } ?: "View your Spotify library") {
        OutlinedButton(enabled = job == null, onClick = {
            if (lists == null) load(false) else expanded = !expanded
        }) { Text(if (expanded) "Hide" else "View") }
    }
    RowDivider()
    RowShell("Refresh playlists", "Check Spotify for changes. Imported copies stay in your library.") {
        OutlinedButton(enabled = job == null, onClick = { load(false) }) { Text("Refresh") }
    }
    if (expanded) {
        val items = lists.orEmpty()
        for (list in items.take(limit)) {
            RowDivider()
            RowShell(list.name, null) {
                OutlinedButton(enabled = job == null, onClick = { importList(list) }) { Text("Import") }
            }
        }
        if (items.size > limit) {
            RowDivider()
            RowShell("Show more", "${items.size - limit} remaining", onClick = { limit += 10 })
        }
    }
}
