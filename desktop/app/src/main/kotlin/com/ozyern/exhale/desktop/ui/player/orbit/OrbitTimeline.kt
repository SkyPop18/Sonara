package com.ozyern.exhale.desktop.ui.player.orbit


import com.ozyern.exhale.desktop.lyrics.*
import kotlin.math.*

internal data class Cue(val text: String, val start: Long, val end: Long, val lane: Float, val backing: Boolean,
    val nearMs: Long = 440, val farMs: Long = 540, val tailMs: Long = 180)
internal data class Pose(val x: Float, val y: Float, val scale: Float, val alpha: Float)

internal class OrbitTimeline(songId: String, lyrics: Lyrics?, romanize: Boolean) {
    private val raw = buildList {
        val lines = (lyrics as? Lyrics.Synced)?.lines.orEmpty()
        lines.forEachIndexed { i, line ->
            val words = line.words
            val translated = if (romanize) line.romanizedText ?: DesktopRomanizer.romanize(line.text) else null
            val tokens = translated?.trim()?.takeIf { it.isNotBlank() }?.split(Regex("\\s+"))
            // Keep real vocal boundaries even if romanization changes token count.
            val units = if (words.isEmpty()) {
                val stop = minOf(lines.getOrNull(i + 1)?.timeMs ?: Long.MAX_VALUE, line.timeMs + 3500)
                listOf(LyricWord(line.text, line.timeMs, stop))
            } else words
            units.forEachIndexed { j, word ->
                val text = when {
                    tokens == null -> word.text
                    tokens.size == units.size -> tokens[j]
                    else -> DesktopRomanizer.romanize(word.text) ?: word.text
                }.trim()
                if (text.isEmpty()) return@forEachIndexed
                // Synthetic final tokens sometimes span long instrumental gaps.
                val end = if (line.wordSynced) word.endMs else min(word.endMs, word.startMs + 2200)
                add(Cue(text, word.startMs, max(word.startMs + 40, end), 0f, word.isBackground))
            }
        }
    }.sortedWith(compareBy<Cue> { it.start }.thenBy { it.backing }).distinctBy { it.start }

    // One lead vocal at a time. Keep a backing vocal in a gap, not over the main singer.
    private val cues: List<Cue>
    init {
        val lead = ArrayList<Cue>()
        for (word in raw) {
            val last = lead.lastOrNull()
            if (word.backing && last != null && !last.backing && word.start < last.end) continue
            lead.add(word)
        }
        val firstSide = if ((songId.hashCode() and 1) == 0) 1f else -1f
        var side = firstSide
        cues = lead.mapIndexed { i, word ->
            val next = lead.getOrNull(i + 1)?.start ?: Long.MAX_VALUE
            val prev = lead.getOrNull(i - 1)?.start
            val before = lead.getOrNull(i - 2)?.start
            val near = if (prev == null) 440L else (word.start - prev).coerceIn(1L, 600L)
            val far = if (prev == null || before == null) 540L else (prev - before).coerceIn(1L, 600L)
            // Keep adjacent syllables apart. After a rest start a fresh phrase
            // on its own side, without introducing a new angle every beat.
            if (i > 0) {
                side = if (word.start - lead[i - 1].end < 360L) -side
                    else if ((word.start / 100L) % 2L == 0L) firstSide else -firstSide
            }
            word.copy(lane = side,
                end = min(word.end, next), nearMs = near, farMs = far,
                tailMs = (next - word.start).coerceIn(1L, 180L))
        }
    }

    // Cues end in order. Store the distance already travelled before each exit.
    // Closely spaced syllables share the available travel instead of stacking full bursts.
    private val distance = DoubleArray(cues.size + 1).also { sum ->
        cues.forEachIndexed { i, cue ->
            val spacing = if (i == 0) 300L else cue.end - cues[i - 1].end
            sum[i + 1] = sum[i] + .155 * (spacing / 300.0).coerceIn(0.0, 1.0)
        }
    }

    // Sample the absolute position, including any pushes still in flight. This also
    // works for the shutter's earlier sample after a seek, pause or dropped frame.
    fun starTravel(ms: Long): Double {
        val first = cues.binarySearchBy(ms - 145L) { it.end }
        var i = if (first < 0) -first - 1 else first + 1
        var travel = ms * .000036 + distance[i]
        while (i < cues.size && cues[i].end < ms + 35L) {
            val t = (ms + 35L - cues[i].end) / 180.0
            travel += (distance[i + 1] - distance[i]) * t * t * (3.0 - 2.0 * t)
            i++
        }
        return travel
    }

    // Binary search works identically during normal playback and backward seeks.
    fun visible(now: Long, out: MutableList<Cue>) {
        out.clear()
        var lo = 0
        var hi = cues.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (cues[mid].start <= now) lo = mid + 1 else hi = mid
        }
        // Look at the previous, current and next two words only, even after a seek.
        for (i in max(0, lo - 2) until min(cues.size, lo + 2)) {
            val cue = cues[i]
            if (now >= cue.end + cue.tailMs || now < cue.start - cue.nearMs - cue.farMs) continue
            out.add(cue)
        }
    }
}

internal fun Cue.pose(ms: Long): Pose {
    val ahead = start - ms
    val near = (ahead.toFloat() / nearMs).coerceIn(0f, 1f)
    val far = ((ahead - nearMs).toFloat() / farMs).coerceIn(0f, 1f)
    val sung = ((ms - start).toFloat() / (end - start)).coerceIn(0f, 1f)
    val exit = ((ms - end).toFloat() / tailMs).coerceIn(0f, 1f)
    // Both coordinates use the same depth. A word cannot bend or cross the centre.
    val depth = 1.18f + .91f * near + 1.53f * far - .32f * sung - .72f * exit * exit
    val zoom = 1f / depth
    val opacity = (1f - .54f * near) * (1f - far) * (1f - exit * exit)
    return Pose(.5f + lane * .092f * zoom, .265f + .279f * zoom,
        zoom * (if (backing) .8f else 1f), opacity * (if (backing) .72f else 1f))
}
