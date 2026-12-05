package com.avenarius.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import com.avenarius.app.data.AppStorage

/** User switch "Жидкое стекло" (Настройки → Кастомизация), kept in app storage. */
object GlassPrefs {
    private var storage: AppStorage? = null
    var enabled by mutableStateOf(true)
        private set

    fun attach(s: AppStorage) {
        storage = s
        enabled = s.getString("glass") != "0"
    }

    fun set(value: Boolean) {
        enabled = value
        storage?.putString("glass", if (value) "1" else "0")
    }
}

/** Liquid glass (light or dark to match the theme); a flat solid panel when the user switches glass off. */
fun Modifier.liquidGlass(shape: Shape, base: Color = Color(0xCC17171A)): Modifier = composed {
    val light = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    // Dark panels are re-tinted in the light theme; translucent overlays on photos keep their own color.
    val tint = if (light && base.alpha > 0.5f && base.luminance() < 0.2f) Color.White.copy(alpha = 0.78f) else base
    if (GlassPrefs.enabled) {
        val sheen = if (light) listOf(Color.White.copy(alpha = 0.5f), Color.White.copy(alpha = 0.05f))
                    else listOf(Color.White.copy(alpha = 0.16f), Color.White.copy(alpha = 0.03f))
        val rim = if (light) listOf(Color.White.copy(alpha = 0.95f), Color.Black.copy(alpha = 0.10f), Color.White.copy(alpha = 0.7f))
                  else listOf(Color.White.copy(alpha = 0.55f), Color.White.copy(alpha = 0.05f), Color.White.copy(alpha = 0.28f))
        val ph = rememberInfiniteTransition(label = "glassHue").animateFloat(0f, 360f, infiniteRepeatable(tween(14000, easing = LinearEasing)), label = "gh")
        val step by remember { derivedStateOf { (ph.value / 6f).toInt() * 6f } }
        val rainbow = List(7) { i -> Color.hsv((step + i * 60f) % 360f, 0.5f, 1f, if (light) 0.55f else 0.45f) }
        this.clip(shape)
            .background(tint)
            .background(Brush.verticalGradient(sheen))
            .background(Brush.linearGradient(rainbow.map { it.copy(alpha = if (light) 0.07f else 0.09f) }))
            .border(1.2.dp, Brush.linearGradient(rim), shape)
            .border(1.2.dp, Brush.linearGradient(rainbow), shape)
    } else {
        val rim = if (light) Color.Black.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.08f)
        this.clip(shape).background(tint.copy(alpha = 1f)).border(1.dp, rim, shape)
    }
}
