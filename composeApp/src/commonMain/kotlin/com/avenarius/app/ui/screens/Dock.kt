package com.avenarius.app.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.avenarius.app.model.*
import com.avenarius.app.ui.*

@Composable
internal fun Dock(tab: Tab, onSelect: (Tab) -> Unit) {
    Row(
        Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp)
            .liquidGlass(CircleShape, Color(0xE6101012)).padding(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (t in listOf(Tab.CHATS, Tab.CALLS, Tab.CONTACTS, Tab.SETTINGS)) {
            val on = t == tab
            val light = MaterialTheme.colorScheme.surface.luminance() > 0.5f
            val source = remember { MutableInteractionSource() }
            val pressed by source.collectIsPressedAsState()
            val scale by animateFloatAsState(if (pressed) 0.9f else 1f)
            val weight by animateFloatAsState(if (on) 2.4f else 1f, tween(300))
            val fill by animateColorAsState(if (on) (if (light) Color(0xFF1C1C20) else Color(0xFFD9D9DD)) else Color.Transparent, tween(300))
            val ink by animateColorAsState(if (on) (if (light) Color.White else Color(0xFF111113)) else (if (light) Color(0xFF3A3A40) else Color(0xFFE6E6EA)), tween(300))
            val (icon, label) = when (t) {
                Tab.CHATS -> AppIcons.ChatsSelected to "Чаты"
                Tab.CALLS -> AppIcons.Call to "Звонки"
                Tab.CONTACTS -> AppIcons.ContactsSelected to "Контакты"
                Tab.SETTINGS -> AppIcons.Settings to "Настройки"
            }
            Row(
                Modifier.weight(weight).height(52.dp).scale(scale).clip(CircleShape).background(fill)
                    .clickable(source, null) { onSelect(t) },
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(icon, contentDescription = label, tint = ink, modifier = Modifier.size(24.dp))
                if (on) {
                    Spacer(Modifier.width(8.dp))
                    Text(label, color = ink, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                }
            }
        }
    }
}

private fun Modifier.scale(s: Float) = graphicsLayer {
    scaleX = s
    scaleY = s
}

@Composable
internal fun Modifier.tabFade(tab: Tab): Modifier {
    val a = remember(tab) { Animatable(0f) }
    LaunchedEffect(a) { a.animateTo(1f, tween(260)) }
    return graphicsLayer {
        alpha = a.value
        val r = (1f - a.value) * 40f
        renderEffect = if (r > 1f) BlurEffect(r, r) else null
    }
}

@Composable
internal fun CallsTab(state: AppState, vm: AppViewModel) {
    val history = CallHistory.items
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Section("Недавние") }
        if (history.isEmpty()) item { Text("Здесь появятся новые звонки", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(history) { c ->
            val kind = if (c.missed) "Пропущенный" else if (c.incoming) "↙ Входящий" else "↗ Исходящий"
            CallRow(c.name, kind + " · " + formatListTime(c.time), null, c.missed) { vm.startCall(c.peerId, it) }
        }
        item { Section("Позвонить") }
        items(state.contactsList) { u ->
            CallRow(state.contacts[u.id] ?: "Контакт", "Контакт", u.avatarUrl, false) { vm.startCall(u.id, it) }
        }
    }
}

@Composable
private fun Section(text: String) = Text(text, style = MaterialTheme.typography.titleMedium)

@Composable
private fun CallRow(name: String, info: String, avatar: String?, missed: Boolean, onCall: (Boolean) -> Unit) {
    Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).clip(CircleShape).background(Color(0xFF35353B)), contentAlignment = Alignment.Center) {
                Text(name.take(1).uppercase(), style = MaterialTheme.typography.titleMedium)
                if (avatar != null) AsyncImage(avatar, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(name, maxLines = 1)
                val ink = if (missed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                Text(info, style = MaterialTheme.typography.bodySmall, color = ink)
            }
            IconButton(onClick = { onCall(false) }) { Icon(AppIcons.Call, contentDescription = "Аудиозвонок") }
            IconButton(onClick = { onCall(true) }) { Icon(AppIcons.VideoNote, contentDescription = "Видеозвонок") }
        }
    }
}
