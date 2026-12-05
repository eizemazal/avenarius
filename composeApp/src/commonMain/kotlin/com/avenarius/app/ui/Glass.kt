package com.avenarius.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/** Soft gradient backdrop with two accent glows; screens draw glass on top of it. */
@Composable
fun GlassBackground(modifier: Modifier = Modifier) {
    val base = MaterialTheme.colorScheme.background
    val a = MaterialTheme.colorScheme.primary
    val b = MaterialTheme.colorScheme.tertiary
    if (base == Color.Black) {
        Box(modifier.fillMaxSize().background(base))
        return
    }
    Box(modifier.fillMaxSize().background(base)) {
        Box(
            Modifier.fillMaxSize().background(
                Brush.radialGradient(
                    colors = listOf(a.copy(alpha = 0.35f), Color.Transparent),
                    center = Offset(200f, 300f),
                    radius = 900f,
                ),
            ),
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.radialGradient(
                    colors = listOf(b.copy(alpha = 0.28f), Color.Transparent),
                    center = Offset(900f, 1800f),
                    radius = 1100f,
                ),
            ),
        )
    }
}

/** Translucent "glass" panel: faint fill plus a thin light edge. */
fun Modifier.glass(shape: Shape = RoundedCornerShape(20.dp)): Modifier = this
    .clip(shape)
    .background(Color.White.copy(alpha = 0.08f))
    .border(1.dp, Color.White.copy(alpha = 0.18f), shape)
