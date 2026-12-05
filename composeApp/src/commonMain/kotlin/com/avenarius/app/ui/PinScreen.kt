package com.avenarius.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay

private val Violet = Color(0xFFB69DF8)
private val Muted = Color(0xFFA9A1BC)
private val Danger = Color(0xFFFF8A9B)

@Composable
internal fun PinDialog(onDismiss: () -> Unit, closable: Boolean = false, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        MaterialTheme(
            colorScheme = darkColorScheme(primary = Violet, onSurface = Color(0xFFF1ECFA)),
            typography = MaterialTheme.typography,
        ) {
            val appear = remember { Animatable(0f) }
            LaunchedEffect(Unit) { appear.animateTo(1f, tween(450)) }
            Box(
                Modifier.fillMaxSize()
                    .background(Brush.verticalGradient(listOf(Color(0xFF241747), Color(0xFF110D1C), Color(0xFF09080D))))
                    .safeDrawingPadding(),
            ) {
                Box(
                    Modifier.fillMaxSize().graphicsLayer {
                        alpha = appear.value
                        translationY = (1f - appear.value) * 60f
                    },
                ) { content() }
                if (closable) {
                    IconButton(onClick = onDismiss, modifier = Modifier.padding(8.dp)) {
                        Icon(AppIcons.Close, contentDescription = "Закрыть", tint = Muted)
                    }
                }
            }
        }
    }
}

@Composable
internal fun PinPad(title: String, onEntered: (String) -> Boolean) {
    var pin by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    val shake = remember { Animatable(0f) }
    val submit by rememberUpdatedState(onEntered)
    val haptic = LocalHapticFeedback.current

    // The short pause lets the fourth dot finish filling before the screen changes.
    LaunchedEffect(pin) {
        if (pin.length == 4) {
            delay(260)
            if (!submit(pin)) {
                wrong = true
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                for (x in listOf(36f, -36f, 22f, -22f, 10f, 0f)) shake.animateTo(x, tween(55))
                delay(150)
            }
            pin = ""
        }
    }

    val onKey: (Char) -> Unit = { key ->
        if (pin.length < 4) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            wrong = false
            pin = if (key == '<') pin.dropLast(1) else pin + key
        }
    }

    val header: @Composable () -> Unit = {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.size(72.dp).clip(CircleShape)
                    .background(Brush.linearGradient(listOf(Color(0xFF8B63F0), Color(0xFF4B2A9E))))
                    .border(1.dp, Color.White.copy(alpha = 0.2f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(AppIcons.Lock, contentDescription = null, tint = Color.White, modifier = Modifier.size(32.dp))
            }
            Spacer(Modifier.height(20.dp))
            AnimatedContent(
                targetState = title,
                transitionSpec = {
                    (slideInHorizontally { it / 2 } + fadeIn()) togetherWith (slideOutHorizontally { -it / 2 } + fadeOut())
                },
            ) { text ->
                Text(
                    text,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(Modifier.height(8.dp))
            val hint =
                when {
                    wrong && title == "Повторите код" -> "Коды не совпали"
                    wrong -> "Неверный код"
                    title == "Повторите код" -> "Шаг 2 из 2"
                    title == "Придумайте код" -> "Шаг 1 из 2"
                    else -> "4 цифры"
                }
            Text(hint, style = MaterialTheme.typography.bodyMedium, color = if (wrong) Danger else Muted)
            Spacer(Modifier.height(24.dp))
            Row(
                Modifier.height(22.dp).graphicsLayer { translationX = shake.value },
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(4) { i -> PinDot(filled = i < pin.length, error = wrong) }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val gap = 12.dp
        val wide = maxWidth > maxHeight
        val byWidth = ((if (wide) maxWidth / 2 else maxWidth) - 80.dp) / 3
        val byHeight = ((if (wide) maxHeight else maxHeight * 0.55f) - 48.dp) / 4
        val keySize = min(min(byWidth, byHeight), 80.dp).coerceAtLeast(40.dp)
        if (wide) {
            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { header() }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Keypad(keySize, gap, onKey) }
            }
        } else {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { header() }
                Keypad(keySize, gap, onKey)
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun PinDot(filled: Boolean, error: Boolean) {
    val size by animateDpAsState(if (filled) 18.dp else 14.dp, spring(dampingRatio = Spring.DampingRatioHighBouncy))
    val color by animateColorAsState(
        when {
            error -> Danger
            filled -> Violet
            else -> Color.Transparent
        },
    )
    Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(size).clip(CircleShape).background(color)
                .border(1.5.dp, if (error) Danger else Violet.copy(alpha = 0.7f), CircleShape),
        )
    }
}

@Composable
private fun Keypad(size: Dp, gap: Dp, onKey: (Char) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(gap)) {
        for (row in listOf("123", "456", "789", " 0<")) {
            Row(horizontalArrangement = Arrangement.spacedBy(gap * 2)) {
                for (key in row) {
                    if (key == ' ') Spacer(Modifier.size(size)) else PinKey(key, size) { onKey(key) }
                }
            }
        }
    }
}

@Composable
private fun PinKey(key: Char, size: Dp, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.86f else 1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy))
    val digit = key != '<'
    val fill by animateColorAsState(
        when {
            pressed -> Violet.copy(alpha = 0.38f)
            digit -> Color.White.copy(alpha = 0.07f)
            else -> Color.Transparent
        },
    )
    Box(
        Modifier.size(size)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(fill)
            .border(1.dp, Color.White.copy(alpha = if (digit) 0.09f else 0f), CircleShape)
            .clickable(
                interactionSource = source,
                indication = null,
                onClickLabel = if (digit) null else "Удалить",
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (digit) key.toString() else "⌫",
            fontSize = if (digit) 28.sp else 24.sp,
            color = if (digit) MaterialTheme.colorScheme.onSurface else Violet,
        )
    }
}
