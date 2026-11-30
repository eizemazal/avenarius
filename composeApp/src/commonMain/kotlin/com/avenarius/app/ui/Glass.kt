package com.avenarius.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** Фон: тёмный градиент с размытыми цветными пятнами. Оборачивает корневой экран. */
@Composable
fun GlassBackground(content: @Composable BoxScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(Color(0xFF0B1020))) {
        Box(Modifier.size(320.dp).offset((-80).dp, (-60).dp).blur(90.dp)
            .background(Color(0xFF3B82F6).copy(alpha = 0.55f), RoundedCornerShape(50)))
        Box(Modifier.size(280.dp).align(androidx.compose.ui.Alignment.CenterEnd).offset(90.dp, 120.dp).blur(90.dp)
            .background(Color(0xFFA855F7).copy(alpha = 0.45f), RoundedCornerShape(50)))
        Box(Modifier.size(300.dp).align(androidx.compose.ui.Alignment.BottomStart).offset((-70).dp, 60.dp).blur(100.dp)
            .background(Color(0xFF22D3EE).copy(alpha = 0.35f), RoundedCornerShape(50)))
        content()
    }
}

/** Стеклянная панель: полупрозрачная заливка + светящаяся рамка. */
fun Modifier.glass(radius: Int = 24): Modifier = this
    .clip(RoundedCornerShape(radius.dp))
    .background(
        Brush.linearGradient(
            listOf(Color.White.copy(alpha = 0.16f), Color.White.copy(alpha = 0.05f)),
            start = Offset(0f, 0f), end = Offset(600f, 900f),
        ),
    )
    .border(
        1.dp,
        Brush.linearGradient(listOf(Color.White.copy(alpha = 0.5f), Color.White.copy(alpha = 0.08f))),
        RoundedCornerShape(radius.dp),
    )
