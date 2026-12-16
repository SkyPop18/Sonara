package com.ozyern.exhale.desktop.ui.player.orbit


import androidx.compose.foundation.Canvas
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.ozyern.exhale.desktop.lyrics.Lyrics
import com.ozyern.exhale.desktop.data.LocalSettings
import com.ozyern.exhale.desktop.ui.player.lyricsFontFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.*

@Composable
internal fun OrbitWords(
    songId: String, lyrics: Lyrics?, romanize: Boolean, clock: State<Long>,
    offset: Long, samples: Int, modifier: Modifier
) {
    val timeline by key(songId, lyrics, romanize) {
        produceState<OrbitTimeline?>(null) {
            value = withContext(Dispatchers.Default) { OrbitTimeline(songId, lyrics, romanize) }
        }
    }
    val measurer = rememberTextMeasurer(cacheSize = 16)
    // Fresh sky on entry, stable over every frame, pause and seek in this visit.
    val seed = remember(songId) { kotlin.random.Random.nextInt() }
    val visible = remember { ArrayList<Cue>(4) }
    val family = lyricsFontFamily(LocalSettings.current.lyricsFont)
    val sprites = remember(measurer, songId, family) { LinkedHashMap<String, WordSprite>() }
    Canvas(modifier) {
        val track = timeline ?: return@Canvas
        val now = clock.value + offset
        track.visible(now, visible)
        drawOrbitStars(seed, track.starTravel(now), track.starTravel(now - 74L), samples <= 4)
        // Future words first, with the outgoing word crossing in front.
        for (index in visible.indices.reversed()) {
            val cue = visible[index]
            val sprite = sprites.getOrPut(cue.text) {
                if (sprites.size >= 16) sprites.remove(sprites.keys.first())
                rasterWord(measurer, cue.text, family)
            }
            val bitmap = sprite.sharp
            val base = min(size.height * .162f / sprite.height, size.width * .62f / sprite.width)
            val p = cue.pose(now)
            val prev = cue.pose(now - 16)
            val speed = hypot((p.x - prev.x) * size.width, (p.y - prev.y) * size.height) +
                abs(p.scale - prev.scale) * base * sprite.width * .5f
            val leaving = now > cue.end
            val arriving = now < cue.start
            val count = when {
                leaving -> (2 + speed / 2f).toInt().coerceIn(2, samples)
                else -> 1
            }
            // Integrate the projected path over the shutter. Limit the distance between
            // samples on fast exits to keep the strokes connected, even in lite mode.
            val shutter = when {
                leaving -> min(32f, 16f * count * 6f / speed.coerceAtLeast(1f))
                else -> 0f
            }
            val blur = when {
                arriving -> ((cue.start - now) / (cue.nearMs * .58f)).coerceIn(0f, 1f)
                leaving -> (speed / 24f).coerceIn(0f, 1f)
                else -> 0f
            }
            val extent = IntSize(bitmap.width, bitmap.height)
            for (k in count - 1 downTo 0) {
                val t = k.toFloat() / max(1, count - 1)
                val pose = if (k == 0) p else cue.pose(now - (shutter * t).roundToLong())
                val scale = base * pose.scale
                val opacity = if (count == 1) p.alpha else p.alpha * (1.48f - .68f*t) / count
                withTransform({
                    translate(pose.x * size.width, pose.y * size.height)
                    scale(scale, scale, Offset.Zero)
                    translate(-bitmap.width / 2f, -bitmap.height / 2f)
                }) {
                    if (blur > 0f) drawImage(sprite.soft, srcSize = extent, dstSize = extent,
                        alpha = opacity * blur, filterQuality = FilterQuality.Low)
                    if (blur < 1f) drawImage(bitmap, srcSize = extent, dstSize = extent,
                        alpha = opacity * (1f - blur), filterQuality = FilterQuality.Low)
                }
            }
        }
    }
}

private data class WordSprite(val sharp: ImageBitmap, val soft: ImageBitmap, val width: Int, val height: Int)

private fun DrawScope.rasterWord(measurer: TextMeasurer, text: String, family: FontFamily): WordSprite {
    // Font fallback can synthesize an extreme italic on Windows. Shape Indic and
    // joining scripts upright so their vowel marks and conjuncts stay together.
    val upright = text.any { it in '\u0590'..'\u109F' }
    val content = AnnotatedString(text)
    fun measure(px: Float) = measurer.measure(content,
        TextStyle(color = Color.White, fontFamily = family, fontWeight = FontWeight.Black,
            fontStyle = if (upright) FontStyle.Normal else FontStyle.Italic, fontSize = px.toSp()),
        softWrap = false, maxLines = 1, overflow = TextOverflow.Visible)

    // Fit an entire long line in the cache. Never crop it to the texture budget.
    val natural = measure(146f)
    val layout = if (natural.size.width <= 2000) natural else measure(146f * 2000f / natural.size.width)
    // Advances exclude overhanging ink. Leave space on all sides, including the
    // blur radius, without using the larger texture to size the visible word.
    val padX = 80
    val padY = 44
    val image = ImageBitmap(layout.size.width + 2 * padX, layout.size.height + 2 * padY)
    CanvasDrawScope().draw(this, layoutDirection, androidx.compose.ui.graphics.Canvas(image),
        Size(image.width.toFloat(), image.height.toFloat())) {
        drawText(layout, topLeft = Offset(padX.toFloat(), padY.toFloat()))
    }
    // Defocus just the glyph once. Shutter samples then integrate the actual
    // motion, without repeatedly filtering an entire frame or stamping hard outlines.
    val soft = ImageBitmap(image.width, image.height)
    val paint = Paint()
    org.jetbrains.skia.ImageFilter.makeBlur(4.2f, 4.2f, org.jetbrains.skia.FilterTileMode.DECAL).use {
        paint.skiaPaint.imageFilter = it
        androidx.compose.ui.graphics.Canvas(soft).drawImage(image, Offset.Zero, paint)
        paint.skiaPaint.imageFilter = null
    }
    image.prepareToDraw()
    soft.prepareToDraw()
    return WordSprite(image, soft, layout.size.width + 48, layout.size.height + 12)
}
