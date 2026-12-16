package com.ozyern.exhale.desktop.ui.player.orbit

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder
import kotlin.math.*

// Project the inset perimeter onto the outer one so both sides agree at every
// corner. Keep the whole white core inside the window, even on a square display.
private const val EDGE_LIGHT = """
    uniform float2 viewport;
    uniform float phase;
    uniform float band;
    uniform float thickness;
    half4 main(float2 p) {
        float2 nearEdge = min(p, viewport - p);
        float d = min(nearEdge.x, nearEdge.y);
        float2 q = (p - d) * viewport / max(viewport - 2.0 * d, float2(1.0));
        float w = viewport.x;
        float h = viewport.y;
        float along = nearEdge.x < nearEdge.y
            ? (p.x < w * 0.5 ? q.y : h + w + (h - q.y))
            : (p.y < h * 0.5 ? 2.0 * (w + h) - q.x : h + q.x);
        float age = fract(phase - along / (2.0 * (w + h)));
        if (age >= 0.50) return half4(0.0);
        float light = smoothstep(0.0, 0.085, age) * (1.0 - smoothstep(0.13, 0.50, age));
        float width = thickness * (0.20 + 0.80 * light);
        float core = 1.0 - smoothstep(width - 0.85, width + 0.85, d);
        // Let the glows mix in the corners without a diagonal crease.
        float2 halo = (0.56 * exp(-nearEdge / (thickness * 1.55)) + 0.34 * exp(-nearEdge / (band * 0.46)))
            * (1.0 - smoothstep(float2(band * 0.55), float2(band), nearEdge));
        float spill = halo.x + halo.y - halo.x * halo.y;
        float a = light * mix(spill, 1.0, core);
        return half4(a, a, a, a);
    }
"""

@Composable
internal fun OrbitLight(seconds: State<Float>, lean: Boolean, modifier: Modifier) {
    val builder = remember { RuntimeEffect.makeForShader(EDGE_LIGHT).use { RuntimeShaderBuilder(it) } }
    val paint = remember { org.jetbrains.skia.Paint() }
    DisposableEffect(builder, paint) {
        onDispose {
            paint.close()
            builder.close()
        }
    }
    Box(modifier.drawWithCache {
        val w = size.width
        val h = size.height
        val band = min((if (lean) 54 else 94).dp.toPx(), size.minDimension * .32f)
        val core = (size.minDimension * .010f).coerceIn(4.5.dp.toPx(), 8.5.dp.toPx())
        // Draw just four non-overlapping strips. No full-window texture or blur.
        val strips = arrayOf(
            org.jetbrains.skia.Rect.makeLTRB(0f, 0f, w, band),
            org.jetbrains.skia.Rect.makeLTRB(0f, h - band, w, h),
            org.jetbrains.skia.Rect.makeLTRB(0f, band, band, h - band),
            org.jetbrains.skia.Rect.makeLTRB(w - band, band, w, h - band)
        )
        builder.uniform("viewport", w, h)
        builder.uniform("band", band)
        builder.uniform("thickness", core)
        onDrawBehind {
            if (band <= 0f) return@onDrawBehind
            builder.uniform("phase", (seconds.value % 6f) / 6f)
            builder.makeShader().use { shader ->
                paint.shader = shader
                val canvas = drawContext.canvas.skiaCanvas
                for (strip in strips) canvas.drawRect(strip, paint)
                paint.shader = null
            }
        }
    })
}

// Reproducible random values for a particle's entire lifetime, including seeks.
private fun unitHash(key: Int): Float {
    var x = key
    x = (x xor (x ushr 16)) * 0x7feb352d
    x = (x xor (x ushr 15)) * 0x846ca68b.toInt()
    return ((x xor (x ushr 16)) ushr 8) / 16777216f
}

private val streak = Brush.horizontalGradient(
    0f to Color.White.copy(0f), .4f to Color.White.copy(.34f), 1f to Color.White,
    startX = 0f, endX = 1f
)

private fun depth(t: Float) = .075f + t * (.51f + .73f * t)

internal fun DrawScope.drawOrbitStars(seed: Int, travel: Double, previous: Double, lean: Boolean) {
    val origin = Offset(center.x, size.height * .30f)
    for (i in 0 until if (lean) 22 else 44) {
        val id = seed + (i + 1) * 0x9e3779b9.toInt()
        val rate = .69f + unitHash(id + 1) * .56f
        val position = travel * rate + unitHash(id)
        val life = floor(position)
        val t = (position - life).toFloat()
        val past = (t - (travel - previous).toFloat() * rate).coerceAtLeast(0f)
        val key = id + life.toInt() * 0x632be5ab
        // Each new star picks its own destination. Survivors keep the same ray.
        val side = unitHash(key + 2)
        val u = unitHash(key + 3)
        val target = when {
            side < .33f -> Offset(0f, u * size.height)
            side < .66f -> Offset(size.width, u * size.height)
            side < .89f -> Offset(u * size.width, size.height)
            else -> Offset(u * size.width, 0f)
        }
        val ray = target - origin
        val end = if (unitHash(key + 4) < .68f) 1.06f else .56f + unitHash(key + 5) * .25f
        val fade = (t / .20f).coerceIn(0f, 1f) * ((end - t) / .20f).coerceIn(0f, 1f)
        if (fade <= 0f || depth(past) >= 1f) continue

        val head = origin + ray * depth(t)
        val tail = origin + ray * depth(past)
        val length = (head - tail).getDistance()
        val radius = (.58f + .57f * unitHash(key + 6)).dp.toPx()
        val brightness = fade * (.24f + .26f * unitHash(key + 7))
        // As the shutter catches up, the trail shrinks into the moving point.
        val speed = (length / (radius * 16f)).coerceIn(0f, 1f)
        if (length > radius) {
            withTransform({
                translate(tail.x, tail.y)
                rotate(atan2(ray.y, ray.x) * 180f / PI.toFloat(), Offset.Zero)
                scale(length, 1f, Offset.Zero)
            }) {
                drawLine(streak, Offset.Zero, Offset(1f, 0f), strokeWidth = radius * 1.65f,
                    alpha = brightness * speed)
            }
        }
        drawCircle(Color.White, radius, head, alpha = brightness * (1f - .30f * speed))
    }
}
