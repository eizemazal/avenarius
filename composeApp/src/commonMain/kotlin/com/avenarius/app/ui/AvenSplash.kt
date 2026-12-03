// patch22: aven-hub
package com.avenarius.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.delay

object AvenSplash {
    var visible by mutableStateOf(true)
}

private fun seg(t: Float, a: Float, b: Float): Float = ((t - a) / (b - a)).coerceIn(0f, 1f)

/** Заставка при каждом запуске: звёзды, портал, название и карточка с информацией о форке. Нажатие пропускает. */
@Composable
fun AvenSplashHost() {
    if (!AvenSplash.visible) return
    LaunchedEffect(Unit) {
        delay(AvenInfo.SPLASH_MS)
        AvenSplash.visible = false
    }
    val bar = remember { Animatable(0f) }
    LaunchedEffect(Unit) { bar.animateTo(1f, tween(AvenInfo.SPLASH_MS.toInt(), easing = LinearEasing)) }
    val intro = remember { Animatable(0f) }
    LaunchedEffect(Unit) { intro.animateTo(1f, tween(2400, easing = FastOutSlowInEasing)) }

    val t = rememberInfiniteTransition(label = "splash")
    val spin by t.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(2200, easing = LinearEasing)),
        label = "spin",
    )
    val wave by t.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2600, easing = LinearEasing)),
        label = "wave",
    )
    val twinkle by t.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(3200, easing = LinearEasing)),
        label = "twinkle",
    )

    val logoA = seg(intro.value, 0f, 0.35f)
    val titleA = seg(intro.value, 0.2f, 0.55f)
    val infoA = seg(intro.value, 0.5f, 0.9f)

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF050816), Color(0xFF101A44), Color(0xFF2A1B5C))))
            .pointerInput(Unit) { detectTapGestures { AvenSplash.visible = false } },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            for (i in 0 until 36) {
                val fx = ((i * 53) % 97) / 97f
                val fy = ((i * 29 + 11) % 89) / 89f
                val ph = (twinkle + i / 36f) % 1f
                val a = 0.15f + 0.6f * abs(sin(ph * 6.2831855f))
                drawCircle(
                    color = Color.White.copy(alpha = a),
                    radius = (1 + (i % 3)).dp.toPx() * 0.8f,
                    center = Offset(size.width * fx, size.height * fy),
                )
            }
        }
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.graphicsLayer {
                    alpha = logoA
                    scaleX = 0.7f + 0.3f * logoA
                    scaleY = 0.7f + 0.3f * logoA
                },
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.size(210.dp)) {
                    val c = center
                    val maxR = size.minDimension / 2f
                    val phases = listOf(wave, (wave + 0.33f) % 1f, (wave + 0.66f) % 1f)
                    for (p in phases) {
                        drawCircle(
                            color = Color(0xFF2AABEE).copy(alpha = (1f - p) * 0.5f),
                            radius = maxR * (0.35f + 0.65f * p),
                            center = c,
                            style = Stroke(width = 3.dp.toPx()),
                        )
                    }
                    drawCircle(
                        brush = Brush.radialGradient(listOf(Color(0xFF7B5CFF), Color(0xFF2AABEE)), center = c, radius = maxR * 0.4f),
                        radius = maxR * 0.34f,
                        center = c,
                    )
                    rotate(spin, pivot = c) {
                        drawArc(
                            brush = Brush.sweepGradient(listOf(Color.Transparent, Color.White), center = c),
                            startAngle = 0f,
                            sweepAngle = 270f,
                            useCenter = false,
                            topLeft = Offset(c.x - maxR * 0.52f, c.y - maxR * 0.52f),
                            size = Size(maxR * 1.04f, maxR * 1.04f),
                            style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round),
                        )
                    }
                    for (k in 0 until 3) {
                        val ang = (spin * 1.5f + k * 120f) * 0.017453292f
                        val r = maxR * 0.85f
                        drawCircle(
                            color = Color.White.copy(alpha = 0.9f),
                            radius = 4.dp.toPx(),
                            center = Offset(c.x + cos(ang) * r, c.y + sin(ang) * r),
                        )
                    }
                }
                BasicText("A", style = TextStyle(color = Color.White, fontSize = 56.sp, fontWeight = FontWeight.Bold))
            }
            Spacer(Modifier.height(20.dp))
            Column(
                Modifier.graphicsLayer {
                    alpha = titleA
                    translationY = (1f - titleA) * 24.dp.toPx()
                },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                BasicText(
                    AvenInfo.APP_NAME.uppercase(),
                    style = TextStyle(color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = 6.sp),
                )
                Spacer(Modifier.height(6.dp))
                BasicText(
                    "Telegram Portal · Браузер · Отложенные сообщения",
                    style = TextStyle(color = Color(0xFFB8C4E0), fontSize = 13.sp, textAlign = TextAlign.Center),
                )
            }
            Spacer(Modifier.height(24.dp))
            val shape = RoundedCornerShape(20.dp)
            Column(
                Modifier
                    .graphicsLayer {
                        alpha = infoA
                        translationY = (1f - infoA) * 32.dp.toPx()
                    }
                    .fillMaxWidth()
                    .clip(shape)
                    .background(Color(0x1AFFFFFF))
                    .border(1.dp, Color(0x33FFFFFF), shape)
                    .padding(18.dp),
            ) {
                SplashRow("Форк создал", AvenInfo.AUTHOR)
                SplashRow("Версия", AvenInfo.VERSION)
                if (AvenInfo.BASE.isNotEmpty()) SplashRow("Основа", AvenInfo.BASE)
                SplashRow("Что нового", "Telegram Portal, встроенный браузер, отложенные сообщения")
            }
            Spacer(Modifier.weight(1f))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color(0x22FFFFFF)),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(bar.value)
                        .height(4.dp)
                        .background(Brush.horizontalGradient(listOf(Color(0xFF2AABEE), Color(0xFF7B5CFF)))),
                )
            }
            Spacer(Modifier.height(10.dp))
            BasicText("Нажмите, чтобы пропустить", style = TextStyle(color = Color(0xFF7886A8), fontSize = 12.sp))
        }
    }
}

@Composable
private fun SplashRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        BasicText(label, modifier = Modifier.padding(end = 12.dp), style = TextStyle(color = Color(0xFF7FB2FF), fontSize = 13.sp))
        BasicText(value, style = TextStyle(color = Color.White, fontSize = 14.sp))
    }
}
