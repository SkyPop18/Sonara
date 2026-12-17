/*
 * Exhale Project Original (2026)
 * ozyern (github.com/ozyern)
 * Licensed Under GPL-3.0 | see git history for contributors
 */

package com.ozyern.exhale.desktop.integrations

import com.ozyern.exhale.desktop.data.DesktopPrefs
import com.ozyern.exhale.desktop.player.DesktopPlayer
import com.ozyern.exhale.innertube.models.Artist
import com.ozyern.exhale.innertube.models.SongItem
import com.ozyern.exhale.jam.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.*
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.UUID
import kotlin.math.abs

object DesktopListenTogether {
    internal const val SERVER = "https://api.bitchord.kushagrasingh.in"
    data class Session(val code: String, val id: String, val members: List<PartyMember>, val hostOnly: Boolean) {
        val host get() = members.any { it.memberId == id && it.isHost }
    }

    private val client = JamClient()
    private val json = client.json
    private val clock = JamClock()
    private val _session = MutableStateFlow<Session?>(null)
    val session = _session.asStateFlow()
    private val _status = MutableStateFlow<String?>(null)
    val status = _status.asStateFlow()
    private var player: DesktopPlayer? = null
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var membership: PartyMembership? = null
    private var socket: WebSocket? = null
    private var connecting: Job? = null
    private var playbackJob: Job? = null
    private var ping: Job? = null
    private var resume: Job? = null
    private var retry = 0
    private var playback: PartyPlayback? = null
    private var queue = PartyQueue()
    private var observed: Local? = null
    private var loadingRemote: String? = null
    private var ready = false
    private fun now() = System.nanoTime() / 1_000_000L

    fun attach(player: DesktopPlayer, scope: CoroutineScope) {
        this.player = player
        this.scope = scope
    }

    fun createRoom(username: String) = enter(null, username)

    fun joinRoom(code: String, username: String) {
        val key = code.trim().substringBefore('?').substringBefore('#').trimEnd('/').substringAfterLast('/')
            .filter(Char::isLetterOrDigit).uppercase()
        if (key.length !in 1..12) {
            _status.value = "Enter a valid room code."
            return
        }
        enter(key, username)
    }

    private fun enter(code: String?, name: String) {
        if (connecting?.isActive == true || membership != null) return
        _status.value = if (code == null) "Creating a room…" else "Joining $code…"
        connecting = scope.launch(Dispatchers.Main) {
            val id = DesktopPrefs.raw("jam_device") ?: UUID.randomUUID().toString().also {
                DesktopPrefs.putAll(mapOf("jam_device" to it))
            }
            val request = JoinRequest(id, id, name)
            try {
                val result = if (code == null) client.create(SERVER, request) else client.join(SERVER, code, request)
                membership = result
                _session.value = Session(result.code, result.you.memberId, result.party.members, result.party.hostOnlyControl)
                _status.value = "Connecting…"
                connect(result)
            } catch (e: JamException) {
                _status.value = e.message
            }
        }
    }

    fun leave() {
        val old = membership
        membership = null
        connecting?.cancel()
        stopSocket()
        retry = 0
        clock.reset()
        playback = null
        queue = PartyQueue()
        loadingRemote = null
        _session.value = null
        _status.value = null
        if (old != null) scope.launch(Dispatchers.IO) { client.leave(SERVER, old.code, old.token) }
    }

    private fun stopSocket() {
        ready = false
        socket?.close(1000, null)
        socket = null
        playbackJob?.cancel()
        ping?.cancel()
        resume?.cancel()
    }

    private fun connect(room: PartyMembership) {
        socket = client.open(SERVER, room.code, room.token, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                scope.launch(Dispatchers.Main) {
                    if (socket !== webSocket) return@launch
                    webSocket.send("""{"type":"sync"}""")
                    ping = launch {
                        while (isActive) {
                            webSocket.send("""{"type":"ping","clientMs":${now()}}""")
                            delay(5_000)
                            player?.let {
                                webSocket.send("""{"type":"report","positionMs":${position()},"isPlaying":${it.state.value.isPlaying}}""")
                            }
                        }
                    }
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                scope.launch(Dispatchers.Main) {
                    if (socket !== webSocket) return@launch
                    try {
                        receive(json.parseToJsonElement(text).jsonObject)
                    } catch (_: IllegalArgumentException) {
                        _status.value = "Couldn't read a party update."
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = lost(webSocket)
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = lost(webSocket)

            private fun lost(source: WebSocket) {
                scope.launch(Dispatchers.Main) {
                    if (socket !== source) return@launch
                    stopSocket()
                    if (++retry > 4) {
                        leave()
                        _status.value = "Connection lost. Please join again."
                        return@launch
                    }
                    _status.value = "Reconnecting…"
                    delay(1000L * retry)
                    if (membership === room) connect(room)
                }
            }
        })
    }

    private fun receive(frame: JsonObject) {
        val room = _session.value ?: return
        when (frame["type"]?.jsonPrimitive?.content) {
            "welcome" -> {
                val snapshot = json.decodeFromJsonElement<PartySnapshot>(frame.getValue("party"))
                _session.value = room.copy(members = snapshot.members, hostOnly = snapshot.hostOnlyControl)
                queue = snapshot.queue
                _status.value = null
                retry = 0
                ready = true
                playback = snapshot.playback
                val local = current()
                if (snapshot.playback.track == null && room.host) publishTrack()
                else applyRemote(snapshot.playback)
                observed = current()
                playbackJob?.cancel()
                if (local != null) playbackJob = scope.launch(Dispatchers.Main) {
                    player?.state?.collect { localChange() }
                }
            }
            "members" -> _session.value = room.copy(
                members = frame["members"]?.let { json.decodeFromJsonElement<List<PartyMember>>(it) } ?: room.members,
                hostOnly = frame["hostOnlyControl"]?.jsonPrimitive?.booleanOrNull ?: room.hostOnly,
            )
            "queue" -> queue = json.decodeFromJsonElement(frame.getValue("queue"))
            "state" -> {
                val next = json.decodeFromJsonElement<PartyPlayback>(frame.getValue("playback"))
                if (next.seq <= (playback?.seq ?: -1)) return
                playback = next
                if (next.updatedBy != room.id) applyRemote(next)
            }
            "pong" -> {
                val first = !clock.synced
                clock.observe(frame.getValue("clientMs").jsonPrimitive.long, frame.getValue("serverMs").jsonPrimitive.long, now())
                if (first) playback?.takeIf { it.updatedBy != room.id }?.let(::applyRemote)
            }
            "error" -> _status.value = frame["message"]?.jsonPrimitive?.contentOrNull ?: "Party control refused."
            "bye" -> {
                leave()
                _status.value = "You left the party."
            }
        }
    }

    private fun control(action: String, body: JsonObjectBuilder.() -> Unit) {
        if (!ready) return
        socket?.send(buildJsonObject {
            put("type", "control")
            put("action", action)
            body()
        }.toString())
    }

    fun hostOnly(enabled: Boolean) = control("setHostOnlyControl") { put("enabled", enabled) }
    fun kick(id: String) = control("kick") { put("memberId", id) }

    private data class Local(val id: String?, val playing: Boolean, val seek: Int)
    private fun current() = player?.state?.value?.let { Local(it.current?.id, it.isPlaying, it.seekGeneration) }
    private fun position() = ((player?.position?.value ?: 0.0) * 1000).toLong().coerceAtLeast(0)

    private fun localChange() {
        val room = _session.value ?: return
        val local = current() ?: return
        if (player?.state?.value?.isLoading == true) return
        val before = observed
        observed = local
        if (loadingRemote != null) {
            val target = loadingRemote
            loadingRemote = null
            if (target == local.id) {
                playback?.let(::applyRemote)
                return
            }
        }
        if (before == local || local.id == null || player?.state?.value?.error != null) return
        // Engine play/pause notifications can arrive after applyRemote has returned.
        if (before?.id == local.id && before.seek == local.seek && playback?.track?.videoId == local.id &&
            playback?.isPlaying == local.playing) return
        if (room.hostOnly && !room.host) {
            if (local.playing) playback?.let(::applyRemote)
            return
        }
        when {
            before?.id != local.id -> publishTrack()
            before.playing != local.playing -> control(if (local.playing) "play" else "pause") { put("positionMs", position()) }
            before.seek != local.seek -> control("seek") { put("positionMs", position()) }
        }
    }

    private fun publishTrack() {
        val state = player?.state?.value ?: return
        val song = state.current ?: return
        control("setTrack") {
            put("track", json.encodeToJsonElement(song.partyTrack()))
            put("positionMs", position())
            put("isPlaying", state.isPlaying)
        }
        val start = (state.index - 10).coerceAtLeast(0)
        control("setQueue") {
            put("queue", json.encodeToJsonElement(state.queue.drop(start).take(50).map { it.partyTrack() }))
            put("queueIndex", state.index - start)
        }
    }

    private fun applyRemote(next: PartyPlayback) {
        val p = player ?: return
        val track = next.track ?: return
        resume?.cancel()
        val synced = clock.isFresh(now())
        val time = if (synced) clock.serverNow(now()) else next.anchorMs
        val target = if (synced) JamSync.positionAt(next, time).coerceAtLeast(0)
            else maxOf(next.positionMs, next.effectivePositionMs)
        if (p.state.value.current?.id != track.videoId) {
            loadingRemote = track.videoId
            val index = next.queueIndex
            if (queue.items.getOrNull(index)?.videoId == track.videoId) {
                p.play(queue.items.map { it.song() }, index, target / 1000.0)
            } else p.play(listOf(track.song()), 0, target / 1000.0)
        }
        observed = current()
        if (p.state.value.isLoading) {
            loadingRemote = track.videoId
            return
        }
        loadingRemote = null
        if (abs(position() - target) > 350) p.seekTo(target / 1000.0)
        val wait = JamSync.startDelayMs(next, time)
        if (wait in 1..5000 && !p.state.value.isPlaying) {
            resume = scope.launch(Dispatchers.Main) {
                delay(wait)
                if (p.state.value.current?.id == track.videoId && !p.state.value.isPlaying) p.togglePlayPause()
                observed = current()
            }
        } else if (p.state.value.isPlaying != next.isPlaying) p.togglePlayPause()
        observed = current()
    }
}

private fun SongItem.partyTrack() = PartyTrack(id, title, artists.joinToString { it.name }, thumbnail, duration?.times(1000L))

private fun PartyTrack.song() = SongItem(
    id = videoId, title = title,
    artists = artist.split(", ").filter { it.isNotBlank() }.map { Artist(it, null) },
    duration = durationMs?.let { (it / 1000).toInt() }?.takeIf { it > 0 },
    thumbnail = thumbnailUrl.orEmpty(),
)
