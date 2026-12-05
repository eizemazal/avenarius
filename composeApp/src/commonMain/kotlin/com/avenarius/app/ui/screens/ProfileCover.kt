package com.avenarius.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.drawBehind
import com.avenarius.app.ui.IridescentGlass
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import coil3.compose.AsyncImage
import com.avenarius.app.model.Account
import com.avenarius.app.ui.AppIcons
import com.avenarius.app.ui.OwnProfile

/** Edge-to-edge profile cover: photo, scrim, name and online status, edit and QR buttons. */
@Composable
internal fun ProfileCover(account: Account?, onEdit: () -> Unit, onQr: (() -> Unit)?, scroll: () -> Int = { 0 }, pull: () -> Float = { 0f }) {
    val name = listOfNotNull(account?.firstName, account?.lastName).joinToString(" ").ifBlank { "Профиль" }
    val qrUser: String? = if (account != null) name else null
    val qrLink: String? = if (account != null) OwnProfile.link else null
    var showQr by remember { mutableStateOf(false) }
    if (showQr && qrUser != null && qrLink != null) {
        MyQrDialog(username = qrUser, link = qrLink, onScan = onQr, onClose = { showQr = false })
    }
    BoxWithConstraints(
        Modifier.layout { measurable, c ->
            val extra = 32.dp.roundToPx() // cancels the 16dp side padding of the settings column
            val p = measurable.measure(c.copy(minWidth = c.maxWidth + extra, maxWidth = c.maxWidth + extra))
            layout(c.maxWidth, p.height) { p.place(-extra / 2, 0) }
        },
    ) {
        Box(
            Modifier.fillMaxWidth().height(290.dp + with(androidx.compose.ui.platform.LocalDensity.current) { pull().toDp() }).graphicsLayer {
                val s = scroll().toFloat()
                alpha = (1f - s / size.height * 1.2f).coerceIn(0f, 1f)
                translationY = s * 0.5f
            },
        ) {
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF1B1530), MaterialTheme.colorScheme.background))))
            IridescentGlass(pull, scroll)
            val url = account?.avatarUrl
            val avatarSize = 150.dp + with(androidx.compose.ui.platform.LocalDensity.current) { (pull() * 0.45f).toDp() }
            Box(
                Modifier.align(Alignment.TopCenter).padding(top = 40.dp).size(avatarSize).clip(CircleShape)
                    .border(2.dp, Brush.sweepGradient(listOf(Color(0xFFFF6FB1), Color(0xFFFFD36F), Color(0xFF6FFFB9), Color(0xFF6FC7FF), Color(0xFFB66FFF), Color(0xFFFF6FB1))), CircleShape),
            ) {
                if (url != null) {
                    AsyncImage(url, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                } else {
                    Box(
                        Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF3B2A6B), Color(0xFF14121C)))),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(name.take(1).uppercase(), style = MaterialTheme.typography.displayLarge, color = Color.White)
                    }
                }
                AvatarShimmer()
            }
            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                if (onQr != null || qrLink != null) {
                    IconButton(onClick = { if (qrLink != null) showQr = true else onQr?.invoke() }, modifier = Modifier.clip(CircleShape).background(Color(0x66000000))) {
                        Icon(AppIcons.QrScan, contentDescription = "Вход по QR-коду", tint = Color.White)
                    }
                } else {
                    Spacer(Modifier.size(48.dp))
                }
                IconButton(onClick = onEdit, modifier = Modifier.clip(CircleShape).background(Color(0x66000000))) {
                    Icon(AppIcons.Edit, contentDescription = "Редактировать профиль", tint = Color.White)
                }
            }
            Column(Modifier.align(Alignment.BottomCenter).padding(start = 20.dp, bottom = 16.dp, end = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(name, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(Color(0xFF3DDC84)))
                    Spacer(Modifier.width(8.dp))
                    Text("онлайн", style = MaterialTheme.typography.bodyLarge, color = Color.White.copy(alpha = 0.8f))
                }
            }
        }
    }
}

@Composable
private fun BoxScope.AvatarShimmer() {
    val t by rememberInfiniteTransition(label = "shimmer").animateFloat(
        0f,
        1f,
        infiniteRepeatable(tween(4200, easing = LinearEasing)),
        label = "sweep",
    )
    Box(
        Modifier.matchParentSize().drawBehind {
            val x = -size.width + t * size.width * 3f
            drawRect(
                Brush.linearGradient(
                    listOf(Color.Transparent, Color.White.copy(alpha = 0.16f), Color.Transparent),
                    start = Offset(x, 0f),
                    end = Offset(x + size.width, size.height * 0.6f),
                ),
            )
        },
    )
}
