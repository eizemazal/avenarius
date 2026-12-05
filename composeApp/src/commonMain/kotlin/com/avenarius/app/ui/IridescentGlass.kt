package com.avenarius.app.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Liquid-glass overlay for the profile sheet: a slow rainbow wash, drifting liquid colour blobs,
 * a holographic glint and a top specular highlight. Hue and intensity follow the sheet:
 * pulling it open shifts the colours and brightens the glass, scrolling it away shifts them back.
 * All animated values are read in the draw phase only, so nothing recomposes per frame.
 */
@Composable
fun BoxScope.IridescentGlass(pull: () -> Float, scroll: () -> Int) {
    val tr = rememberInfiniteTransition(label = "irid")
    val hue = tr.animateFloat(0f, 360f, infiniteRepeatable(tween(11000, easing = LinearEasing)), label = "hue")
    val flow = tr.animateFloat(0f, 1f, infiniteRepeatable(tween(7000, easing = LinearEasing)), label = "flow")
    val glint = tr.animateFloat(0f, 1f, infiniteRepeatable(tween(5600, easing = LinearEasing)), label = "glint")
    val pullMax = with(LocalDensity.current) { 180.dp.toPx() }
    Box(
        Modifier.matchParentSize().drawBehind {
            val w = size.width
            val h = size.height
            val open = (pull() / pullMax).coerceIn(0f, 1f)
            val fold = (scroll() / h).coerceIn(0f, 1f)
            val base = hue.value + open * 150f + fold * 90f
            val boost = 1f + open * 0.35f - fold * 0.4f
            fun c(off: Float, a: Float): Color =
                Color.hsv((((base + off) % 360f) + 360f) % 360f, 0.55f, 1f, (a * boost).coerceIn(0f, 1f))

            // 1. мягкая радужная заливка по диагонали
            drawRect(
                Brush.linearGradient(
                    listOf(c(0f, 0.07f), c(60f, 0.04f), c(120f, 0.07f), c(180f, 0.04f), c(240f, 0.07f), c(300f, 0.04f)),
                    start = Offset(0f, 0f),
                    end = Offset(w, h),
                ),
                blendMode = BlendMode.Screen,
            )

            // 2. «жидкие» цветные пятна, плывут по замкнутым кривым
            val t = flow.value * 2f * PI.toFloat()
            val r = maxOf(w, h) * 0.55f
            for (i in 0 until 3) {
                val cx = w * (0.5f + 0.40f * cos(t + i * 2.1f))
                val cy = h * (0.5f + 0.36f * sin(2f * t + i * 1.7f))
                drawCircle(
                    Brush.radialGradient(listOf(c(i * 110f, 0.14f), Color.Transparent), center = Offset(cx, cy), radius = r),
                    radius = r,
                    center = Offset(cx, cy),
                    blendMode = BlendMode.Screen,
                )
            }

            // 3. голографический блик: белое ядро с радужными краями
            val x = -w + glint.value * w * 3f
            drawRect(
                Brush.linearGradient(
                    listOf(Color.Transparent, c(30f, 0.14f), Color.White.copy(alpha = 0.18f), c(210f, 0.14f), Color.Transparent),
                    start = Offset(x, 0f),
                    end = Offset(x + w * 0.9f, h * 0.5f),
                ),
                blendMode = BlendMode.Screen,
            )

            // 4. верхний зеркальный отблик, как у выпуклого стекла
            val top = h * 0.4f
            drawRect(
                Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.10f), Color.Transparent), startY = 0f, endY = top),
                size = Size(w, top),
            )
        },
    )
}
