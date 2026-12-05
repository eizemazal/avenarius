// patch25: fork-portal v3
package com.avenarius.app.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Отступ кнопки от нижнего края, dp. Если перекрывает элементы клиента, измените число. */
const val PORTAL_BUTTON_BOTTOM_DP = 96

/** Кнопка «Telegram Portal»: касание открывает портал, долгое нажатие открывает панель форка, × скрывает кнопку. */
@Composable
fun TelegramPortalFab() {
    if (TelegramPortal.visible) return
    val pulse by rememberInfiniteTransition(label = "fab").animateFloat(
        initialValue = 0.94f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1400), RepeatMode.Reverse),
        label = "pulse",
    )
    val shape = RoundedCornerShape(24.dp)
    Box(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 12.dp, bottom = PORTAL_BUTTON_BOTTOM_DP.dp)
                .graphicsLayer {
                    scaleX = pulse
                    scaleY = pulse
                }
                .clip(shape)
                .background(Brush.horizontalGradient(listOf(Color(0xFF2AABEE), Color(0xFF7B5CFF))))
                .border(1.dp, Color(0x66FFFFFF), shape)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { TelegramPortal.open() },
                        onLongPress = { ForkSettings.panelVisible = true },
                    )
                }
                .padding(start = 18.dp, top = 6.dp, bottom = 6.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText("Telegram Portal", style = TextStyle(color = Color.White, fontSize = 14.sp))
            if (FORK_SETTINGS_HOOKED) {
                BasicText(
                    "×",
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp).clickable { ForkSettings.changePortalButton(false) },
                    style = TextStyle(color = Color.White, fontSize = 18.sp),
                )
            } else {
                Spacer(Modifier.width(12.dp))
            }
        }
    }
}
