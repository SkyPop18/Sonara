package com.ozyern.exhale.desktop.ui.player.orbit


import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.toSize
import com.ozyern.exhale.desktop.data.LocalSettings
import com.ozyern.exhale.desktop.ui.player.GlassTrack
import com.ozyern.exhale.desktop.ui.player.LyricsHoverControls
import com.ozyern.exhale.desktop.ui.player.lyricsFontFamily
import com.ozyern.exhale.desktop.ui.rememberPosition
import com.ozyern.exhale.desktop.lyrics.DesktopRomanizer
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.*
import com.ozyern.exhale.desktop.lyrics.Lyrics
import com.ozyern.exhale.desktop.player.*
import com.ozyern.exhale.desktop.ui.PlayPauseIcon
import com.ozyern.exhale.desktop.ui.resizedThumbnail
import com.ozyern.exhale.desktop.ui.shell.LocalTitleBarHeight
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay

internal val LocalOrbitMotion = compositionLocalOf<OrbitMotion?> { null }

@Composable
internal fun rememberOrbitMotion(open: Boolean): OrbitMotion? {
    val animation = remember { Animatable(0f) }
    val motion = remember { OrbitMotion(animation.asState()) }
    LaunchedEffect(open) {
        animation.animateTo(if (open) 1f else 0f, tween(510, easing = FastOutSlowInEasing))
    }
    return if (open || motion.visible) motion else null
}

internal class OrbitMotion(val progress: State<Float>) {
    val visible by derivedStateOf { progress.value > 0f }
    val settled by derivedStateOf { progress.value >= 1f }
    val cover = Flight(progress, isCover = true)
    val buttons = Flight(progress, buttonScale = .66f)
    val track = Flight(progress)
    val fade = Modifier.graphicsLayer { alpha = (1f - progress.value * 3f).coerceAtLeast(0f) }
    val volume = Modifier.graphicsLayer {
        val t = (progress.value * 1.8f).coerceAtMost(1f)
        translationY = 54.dp.toPx() * t
        alpha = 1f - t
    }
}

// Measure outside the transform so each endpoint stays fixed throughout a resize or reversal.
internal class Flight(private val progress: State<Float>, private val isCover: Boolean = false,
                      private val buttonScale: Float? = null) {
    private var from by mutableStateOf(Rect.Zero)
    private var to by mutableStateOf(Rect.Zero)
    val source = layer(false)
    val destination = layer(true)

    private fun layer(incoming: Boolean) = Modifier.onGloballyPositioned {
        val bounds = Rect(it.positionInRoot(), it.size.toSize())
        if (incoming) to = bounds else from = bounds
    }.graphicsLayer {
        val t = progress.value
        if (from.width <= 0f || to.width <= 0f) {
            alpha = if (incoming) t else 1f - t
            return@graphicsLayer
        }
        val delta = (to.center - from.center) * (if (incoming) t - 1f else t)
        translationX = delta.x
        translationY = delta.y
        val ratio = buttonScale ?: (to.width / from.width)
        scaleX = (1f + (ratio - 1f) * t) / (if (incoming) ratio else 1f)
        scaleY = scaleX
        val mix = if (isCover) ((t - .83f) / .17f).coerceIn(0f, 1f)
                  else ((t - .35f) / .46f).coerceIn(0f, 1f)
        alpha = if (incoming) mix else 1f - mix
    }
}

@Composable
internal fun OrbitPlayer(
    state: PlayerState, player: DesktopPlayer, lyrics: Lyrics?, clock: State<Long>,
    offset: Long, romanize: Boolean, onToggleRomanize: () -> Unit,
    nudged: Boolean, onNudge: (Long) -> Unit, onResetNudge: () -> Unit,
    motion: OrbitMotion, onExit: () -> Unit, onMenu: () -> Unit
) {
    val song = state.current ?: return
    val focused = LocalWindowInfo.current.isWindowFocused
    val settings = LocalSettings.current
    val font = lyricsFontFamily(settings.lyricsFont)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val progress = motion.progress
    val seconds = remember { mutableFloatStateOf(0f) }
    var lean by remember { mutableStateOf(com.ozyern.exhale.desktop.data.Graphics.lite) }
    LaunchedEffect(focused) {
        if (!focused) return@LaunchedEffect
        var last = withFrameNanos { it }
        var slow = 0
        var frames = 0
        while (true) {
            val now = withFrameNanos { it }
            val elapsed = now - last
            last = now
            seconds.floatValue = (seconds.floatValue + elapsed / 1e9f) % 3600f
            if (elapsed > 24_000_000) slow++
            if (++frames == 120) {
                if (slow > 32) lean = true
                frames = 0
                slow = 0
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds().graphicsLayer {
        alpha = progress.value
    }.hoverable(interaction)) {
        val target = minOf(76.dp, maxHeight * .14f, maxWidth * .14f)
        val transportWidth = minOf(312.dp, maxWidth - (target + 32.dp) * 2).coerceAtLeast(158.dp)
        val titleBar = LocalTitleBarHeight.current
        // FullPlayer keeps its existing artwork layer alive through both directions.
        val reveal = Modifier.fillMaxSize().graphicsLayer { alpha = (progress.value * 1.6f).coerceAtMost(1f) }
        OrbitWords(song.id, lyrics, romanize, clock, offset, if (lean) 4 else 10, reveal)
        if (lyrics is Lyrics.Plain) {
            Column(reveal.verticalScroll(rememberScrollState()).padding(horizontal = maxWidth * .14f,
                vertical = maxHeight * .28f), horizontalAlignment = Alignment.CenterHorizontally) {
                lyrics.lines.forEach { line ->
                    val text = remember(line, romanize) {
                        if (romanize) DesktopRomanizer.romanize(line) ?: line else line
                    }
                    Text(text, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, fontFamily = font)
                }
            }
        }
        Crossfade(song.thumbnail, animationSpec = tween(450),
            modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp).size(target)
                .then(motion.cover.destination).clip(RoundedCornerShape(7.dp))
                .clickable(enabled = motion.settled, onClickLabel = "Return to player", onClick = onExit)) { url ->
            AsyncImage(url.resizedThumbnail(1200), song.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        if (settings.orbitShowClock) OrbitClock(Modifier.align(Alignment.TopCenter).padding(top = titleBar + maxHeight * .015f),
            (maxHeight.value * .088f).coerceIn(28f, 102f))
        Text("‹  Lyrics", color = Color.White, fontSize = 16.sp, modifier = Modifier
            .align(Alignment.TopStart).padding(top = titleBar + 12.dp, start = 16.dp)
            .clickable(onClick = onExit).padding(12.dp))
        Text("•••", color = Color.White, fontSize = 20.sp, modifier = Modifier
            .align(Alignment.TopEnd).padding(top = titleBar + 12.dp, end = 16.dp)
            .clickable(onClick = onMenu).padding(12.dp))
        Transport(state, player, motion, Modifier.align(Alignment.BottomCenter)
            .padding(bottom = 20.dp).width(transportWidth))
        OrbitLight(seconds, lean, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().padding(bottom = 110.dp)) {
            LyricsHoverControls(
                hovered = hovered && motion.settled, romanize = romanize,
                onToggleRomanize = if (lyrics is Lyrics.Synced || lyrics is Lyrics.Plain) onToggleRomanize else null,
                offsetMs = offset, nudged = nudged,
                onNudge = if (lyrics is Lyrics.Synced) onNudge else null,
                onResetNudge = onResetNudge, stackSync = this@BoxWithConstraints.maxWidth < 530.dp,
            )
        }
    }
}

@Composable
private fun OrbitClock(modifier: Modifier, font: Float) {
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = LocalDateTime.now()
            delay(60_000L - System.currentTimeMillis() % 60_000L)
        }
    }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(now.format(DateTimeFormatter.ofPattern("EEE d MMM")), fontSize = (font * .19f).coerceIn(12f, 18f).sp,
            fontFamily = FontFamily.Serif, fontStyle = FontStyle.Normal, color = Color.White.copy(.86f))
        Spacer(Modifier.height(4.dp))
        OrbitDigits(now.format(DateTimeFormatter.ofPattern("HH:mm", java.util.Locale.ROOT)), (font * .78f).dp)
    }
}

@Composable
private fun Transport(state: PlayerState, player: DesktopPlayer, motion: OrbitMotion, modifier: Modifier) {
    Column(modifier.background(Color.Black.copy(.38f), RoundedCornerShape(26.dp))
        .border(1.dp, Color.White.copy(.18f), RoundedCornerShape(26.dp))
        .padding(horizontal = 24.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth().then(motion.buttons.destination), horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically) {
            Skip(false, player::previous)
            Box(Modifier.size(46.dp).clickable(enabled = !state.isLoading, onClickLabel = if (state.isPlaying) "Pause" else "Play",
                onClick = player::togglePlayPause), contentAlignment = Alignment.Center) {
                PlayPauseIcon(state.isPlaying, Color.White, Modifier.size(33.dp))
            }
            Skip(true, player::next, state.hasNext)
        }
        key(state.current?.id) {
            OrbitSeek(state, player, Modifier.fillMaxWidth().then(motion.track.destination))
        }
    }
}

@Composable
private fun OrbitSeek(state: PlayerState, player: DesktopPlayer, modifier: Modifier) {
    val duration = state.durationSeconds.coerceAtLeast(0.0)
    val position by player.rememberPosition()
    GlassTrack(
        value = if (duration > 0) (position / duration).toFloat().coerceIn(0f, 1f) else 0f,
        onCommit = { player.seekTo(duration * it) },
        enabled = !state.isLoading && duration > 0,
        restHeight = 4.dp, transitionWindow = state.transitionWindow, mixing = state.mixing,
        modifier = modifier,
    )
}

@Composable
private fun Skip(forward: Boolean, action: () -> Unit, enabled: Boolean = true) {
    Canvas(Modifier.size(42.dp).alpha(if (enabled) 1f else .35f).clickable(enabled = enabled, onClickLabel = if (forward) "Next" else "Previous", onClick = action)) {
        val d = if (forward) 1 else -1
        val x = center.x + d * 7.dp.toPx()
        val y = center.y
        val r = 7.dp.toPx()
        drawPath(Path().apply {
            moveTo(x - d * r * 2, y - r)
            lineTo(x, y)
            lineTo(x - d * r * 2, y + r)
            close()
        }, Color.White)
        drawLine(Color.White, Offset(x, y-r), Offset(x, y+r), 2.dp.toPx())
    }
}
