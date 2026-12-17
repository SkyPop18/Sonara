package com.ozyern.exhale.desktop.data

import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files

internal data class SpotifyList(val path: String, val name: String)
internal data class SpotifySong(val title: String, val artist: String)

internal object SpotifyLibrary {
    private const val origin = "https://open.spotify.com"
    private const val library = "/collection/playlists"
    private val playlistPath = Regex("/playlist/[a-zA-Z0-9]{22}|/collection/tracks")
    private val profile get() = File(DesktopPrefs.dataDir, "spotify-browser")
    private val marker get() = File(profile, ".sonara-spotify")
    private val mutex = kotlinx.coroutines.sync.Mutex()
    val connected get() = marker.isFile && DesktopPrefs.raw("spotify_connected") == "true"

    private fun clearProfile() {
        if (!profile.exists()) return
        check(marker.isFile && profile.canonicalFile.parentFile == DesktopPrefs.dataDir.canonicalFile) {
            "Unable to verify the Sonara Spotify profile."
        }
        profile.listFiles()?.filter { it != marker }?.forEach {
            check(it.deleteRecursively()) { "Close the Spotify window and try signing out again." }
        }
        check(marker.delete()) { "Could not clear the Spotify profile." }
        profile.delete()
    }

    suspend fun disconnect() = withContext(Dispatchers.IO) {
        check(mutex.tryLock())
        try {
            clearProfile()
            DesktopPrefs.putAll(mapOf("spotify_connected" to null))
        } finally {
            mutex.unlock()
        }
    }

    suspend fun playlists(login: Boolean): List<SpotifyList> {
        val rows = scan(library, login)
        val result = rows.mapNotNull { (path, entry) ->
            val name = entry.first
            if (playlistPath.matches(path) && name.isNotBlank()) SpotifyList(path, name) else null
        }
        return (listOf(SpotifyList("/collection/tracks", "Liked Songs")) + result).distinctBy { it.path }
    }

    suspend fun tracks(playlist: SpotifyList): List<SpotifySong> {
        require(playlistPath.matches(playlist.path))
        return scan(playlist.path, false).values.map { SpotifySong(it.first, it.second) }
    }

    private suspend fun scan(path: String, login: Boolean): Map<String, Pair<String, String>> = withContext(Dispatchers.IO) {
        check(mutex.tryLock())
        var process: Process? = null
        var connection: CdpConnection? = null
        var ready = false
        try {
            val browser = BrowserSignIn.findBrowser() ?: error("Install Edge or Chrome to connect Spotify.")
            val dir = profile
            if (!marker.isFile) {
                check(dir.mkdirs() || dir.list()?.isEmpty() == true) { "Spotify profile folder is unavailable." }
                check(marker.createNewFile()) { "Could not initialize the Spotify profile." }
            }
            Files.deleteIfExists(File(dir, "DevToolsActivePort").toPath())
            val url = if (login) "https://accounts.spotify.com/login?continue=https%3A%2F%2Fopen.spotify.com%2Fcollection%2Fplaylists"
                else origin + path
            process = ProcessBuilder(browser.exe.absolutePath, "--user-data-dir=${dir.absolutePath}",
                "--remote-debugging-port=0", "--disable-sync", "--no-first-run", "--no-default-browser-check",
                "--disable-background-mode", "--window-size=1180,820", "--app=$url")
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
            val cdp = CdpConnection(BrowserSignIn.awaitDevTools(dir, process))
            connection = cdp
            val rows = withTimeout(if (login) 300_000L else 150_000L) { collect(cdp, path, login) }
            ready = true
            if (login) DesktopPrefs.putAll(mapOf("spotify_connected" to "true"))
            rows
        } finally {
            try {
                withContext(NonCancellable) {
                    BrowserSignIn.closeWindow(connection, process, profile, keepProfile = true)
                    if (login && !ready && marker.isFile) clearProfile()
                }
            } finally {
                mutex.unlock()
            }
        }
    }

    private suspend fun collect(cdp: CdpConnection, path: String, login: Boolean): Map<String, Pair<String, String>> {
        val rows = linkedMapOf<String, Pair<String, String>>()
        var session: String? = null
        var stable = 0
        var waiting = 0
        while (!cdp.closed) {
            delay(400)
            if (session == null) {
                val targets = cdp.call("Target.getTargets").getJSONArray("targetInfos")
                if (!login && (0 until targets.length()).any {
                        targets.getJSONObject(it).optString("url").startsWith("https://accounts.spotify.com/login")
                    }) error("Spotify session expired. Sign out here and sign in again.")
                val target = (0 until targets.length()).map { targets.getJSONObject(it) }
                    .firstOrNull { it.optString("type") == "page" && it.optString("url").startsWith("$origin/") }
                    ?: continue
                session = cdp.call("Target.attachToTarget", JSONObject().put("targetId", target.getString("targetId"))
                    .put("flatten", true)).getString("sessionId")
            }
            val script = "($reader)(${JSONObject.quote(path)})"
            val page = try {
                cdp.call("Runtime.evaluate", JSONObject().put("expression", script).put("returnByValue", true), session)
                    .optJSONObject("result")?.optJSONObject("value")
            } catch (e: IOException) {
                if (cdp.closed) throw e
                session = null
                continue
            }
            if (page == null) {
                if (++waiting > 60) error("Spotify didn't load. Sign in again or retry.")
                continue
            }
            if (page.optBoolean("signedOut")) {
                if (++waiting < 10) continue
                error("Spotify session expired. Sign out here and sign in again.")
            }
            waiting = 0
            val before = rows.size
            val items = page.getJSONArray("rows")
            for (i in 0 until items.length()) {
                val row = items.getJSONArray(i)
                rows[row.getString(0)] = row.getString(1) to row.optString(2)
            }
            stable = if (page.getBoolean("end") && rows.size == before) stable + 1 else 0
            if (stable >= 5 && rows.isNotEmpty()) return rows
            if (stable >= 12 && path == library && page.optBoolean("empty")) return rows
            if (stable >= 18) error("Spotify showed no readable entries. Check the list and retry.")
        }
        throw IOException("Browser closed")
    }

    // Only read rendered library entries. Spotify keeps the login in this dedicated browser profile.
    // Overlapping steps preserve rows as the web player recycles its virtual list.
    private val reader by lazy {
        checkNotNull(javaClass.getResource("/spotify-library.js")).readText()
    }
}
