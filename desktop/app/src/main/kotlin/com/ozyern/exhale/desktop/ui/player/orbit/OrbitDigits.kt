package com.ozyern.exhale.desktop.ui.player.orbit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp

// Upright display figures in a 52 x 100 em box. The narrow incisions are
// transparent counters so the artwork shows through at any display scale.
private val figures by lazy {
    listOf(
        "M26 0 C10 0 3 14 3 32 V45 L0 50 L3 55 V68 C3 86 10 100 26 100 C42 100 49 86 49 68 V55 L52 50 L49 45 V32 C49 14 42 0 26 0 Z " +
            "M26 6 C34 6 36 15 36 29 V71 C36 85 34 94 26 94 C18 94 16 85 16 71 V29 C16 15 18 6 26 6 Z M7 24 L9 50 L7 76 Z M45 24 L43 50 L45 76 Z",
        "M12 9 Q22 7 28 1 H33 V45 L36 50 L33 55 V92 L38 99 H15 L20 92 V55 L17 50 L20 45 V15 L13 17 Z M24 13 L26 50 L24 90 Z",
        "M2 30 C2 11 11 0 27 0 C44 0 53 13 48 32 C45 43 37 54 31 63 L33 65 L27 69 L13 91 H34 Q43 91 45 73 H50 V99 H2 V94 L19 65 L17 63 L23 59 C32 44 37 32 37 21 Q37 6 26 6 Q14 6 15 24 L18 30 Z M41 15 Q46 31 28 55 Q43 30 41 15 Z",
        "M3 28 Q4 0 26 0 C53 0 56 33 34 46 L40 49 Q50 56 49 73 Q48 100 25 100 Q5 100 2 73 H16 Q14 94 26 94 Q36 94 36 72 Q36 51 21 51 H17 V45 H21 Q36 45 36 22 Q36 6 26 6 Q15 6 16 28 Z M41 13 Q46 28 35 39 Q44 25 41 13 Z M41 58 Q46 71 41 88 Z",
        "M27 1 H46 L40 8 L10 62 H29 V39 L26 33 H46 L42 39 V61 L51 64 L42 69 V92 L47 99 H24 L29 92 V69 H1 V62 L14 38 L13 35 L18 32 L30 8 Z M34 9 L17 44 L32 9 Z M33 40 L35 66 L33 91 Z",
        "M5 1 H47 V25 H43 Q41 9 31 9 H13 V39 C32 28 49 39 49 65 L52 69 L49 73 Q47 100 25 100 Q5 100 2 74 H16 Q14 94 26 94 Q36 94 36 68 Q36 34 13 47 L10 51 L5 48 Z M40 47 Q47 66 40 88 Q44 67 40 47 Z",
        "M47 22 H34 Q35 6 26 6 Q15 6 15 42 C32 30 49 42 49 68 Q49 100 26 100 Q3 100 3 63 V55 L0 50 L3 45 Q3 0 27 0 Q44 0 47 22 Z M16 49 V69 Q16 94 26 94 Q36 94 36 68 Q36 37 16 49 Z M8 22 L10 51 L8 78 Z M41 52 Q46 70 41 86 Z",
        "M2 1 H51 V6 L35 46 L37 49 L32 53 L17 93 L19 99 H1 L7 91 L22 52 L20 49 L25 45 L40 9 H21 Q9 9 6 29 H2 Z M41 16 L13 90 L16 77 Z",
        "M26 0 C52 0 55 33 37 47 C57 60 53 100 26 100 C-1 100 -5 60 15 47 C-3 33 0 0 26 0 Z M26 6 C13 6 13 34 24 41 L29 44 C39 36 40 6 26 6 Z M21 51 C11 61 11 94 26 94 C40 94 40 66 29 57 Z M9 15 Q7 36 25 46 Q10 33 9 15 Z M43 86 Q45 65 27 54 Q42 67 43 86 Z",
        "M5 78 H18 Q17 94 26 94 Q37 94 37 58 C20 70 3 58 3 32 Q3 0 26 0 Q49 0 49 37 V45 L52 50 L49 55 Q49 100 25 100 Q8 100 5 78 Z M36 51 V31 Q36 6 26 6 Q16 6 16 32 Q16 63 36 51 Z M44 78 L42 49 L44 22 Z M11 48 Q6 30 11 14 Z",
    ).map { PathParser().parsePathString(it).toPath().apply { fillType = PathFillType.EvenOdd } }
}

@Composable
internal fun OrbitDigits(time: String, height: Dp) {
    Canvas(Modifier.size(height * 2.88f, height).semantics { contentDescription = time }) {
        val ink = Color.White.copy(alpha = .9f)
        val scale = size.height / 100f
        var x = 0f
        for (char in time) {
            withTransform({
                scale(scale, scale, Offset.Zero)
                translate(x, 0f)
            }) {
                if (char == ':') {
                    drawCircle(ink, 5f, Offset(12f, 33f))
                    drawCircle(ink, 5f, Offset(12f, 69f))
                } else {
                    drawPath(figures[char.digitToInt()], ink)
                }
            }
            x += if (char == ':') 36f else 66f
        }
    }
}
