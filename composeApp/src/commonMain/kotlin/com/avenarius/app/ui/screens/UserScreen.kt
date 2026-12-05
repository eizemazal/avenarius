package com.avenarius.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.avenarius.app.model.UserInfo
import com.avenarius.app.ui.AppIcons
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.avenarius.app.ui.liquidGlass
import com.avenarius.app.ui.components.Avatar
import com.avenarius.app.ui.components.CenteredSpinner
import com.avenarius.app.ui.components.LinkedText
import com.avenarius.app.ui.formatDate

@Composable
internal fun UserScreen(
    user: UserInfo?,
    isMe: Boolean,
    onBack: () -> Unit,
    onWrite: (UserInfo) -> Unit,
    onAvatarClick: (String) -> Unit,
    onEdit: () -> Unit,
) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (user == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CenteredSpinner() }
        } else {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding()) {
                Box(Modifier.fillMaxWidth().height(380.dp)) {
                    if (user.avatarUrl != null) {
                        AsyncImage(
                            user.avatarUrl,
                            null,
                            Modifier.fillMaxSize().clickable { onAvatarClick(user.avatarUrl!!) },
                            contentScale = ContentScale.Crop,
                        )
                    } else {
                        Box(
                            Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF3B2A6B), Color(0xFF14121C)))),
                            contentAlignment = Alignment.Center,
                        ) { Text(user.name.take(1).uppercase(), style = MaterialTheme.typography.displayLarge, color = Color.White) }
                    }
                    Box(
                        Modifier.fillMaxSize().background(
                            Brush.verticalGradient(0.5f to Color.Transparent, 0.85f to Color(0xB3000000), 1f to MaterialTheme.colorScheme.background),
                        ),
                    )
                    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        IconButton(onClick = onBack, modifier = Modifier.liquidGlass(CircleShape, Color(0x66000000))) {
                            Icon(AppIcons.Back, contentDescription = "Назад", tint = Color.White)
                        }
                        if (isMe) {
                            IconButton(onClick = onEdit, modifier = Modifier.liquidGlass(CircleShape, Color(0x66000000))) {
                                Icon(AppIcons.Edit, contentDescription = "Редактировать", tint = Color.White)
                            }
                        }
                    }
                    Column(Modifier.align(Alignment.BottomStart).padding(start = 20.dp, end = 20.dp, bottom = 16.dp)) {
                        Text(user.name, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 2)
                        if (isMe) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(10.dp).clip(CircleShape).background(Color(0xFF3DDC84)))
                                Spacer(Modifier.width(8.dp))
                                Text("онлайн", style = MaterialTheme.typography.bodyLarge, color = Color.White.copy(alpha = 0.8f))
                            }
                        }
                    }
                }
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    user.description?.takeIf { it.isNotBlank() }?.let { bio ->
                        LinkedText(bio, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (!isMe) {
                        Button(onClick = { onWrite(user) }, modifier = Modifier.fillMaxWidth().height(52.dp), shape = CircleShape) {
                            Text("Написать")
                        }
                    }
                    Column(Modifier.fillMaxWidth().liquidGlass(RoundedCornerShape(28.dp)).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        InfoRow("Телефон", user.phone?.let { "+$it" })
                        InfoRow("Пол", when (user.gender) { "MALE" -> "Мужской"; "FEMALE" -> "Женский"; else -> user.gender })
                        InfoRow("Страна", user.country)
                        InfoRow("Ссылка", user.link)
                        InfoRow("Регистрация", user.registrationTime?.takeIf { it > 0 }?.let { formatDate(it) })
                        InfoRow("ID", user.id.toString())
                    }
                }
            }
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String?) {
    if (value.isNullOrBlank()) return
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}
