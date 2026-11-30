package com.avenarius.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

@Composable
fun AttributionSplash(onDone: () -> Unit) {
    LaunchedEffect(Unit) {
        delay(3000)
        onDone()
    }
    val uri = LocalUriHandler.current
    Column(
        Modifier.fillMaxSize().padding(24.dp).clickable { onDone() },
        verticalArrangement = Arrangement.Center,
    ) {
        Text("Avenarius (модифицированная версия)", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(12.dp))
        Text("Оригинал: © eizemazal\nИзменения: Andrui-youtuber\nЛицензия GNU GPL v3. Программа поставляется БЕЗ ГАРАНТИЙ.")
        TextButton({ uri.openUri("https://github.com/eizemazal/avenarius") }) { Text("Исходный код оригинала") }
        TextButton({ uri.openUri("https://github.com/Andrui-youtuber/avenarius") }) { Text("Исходный код этой версии") }
        TextButton({ uri.openUri("https://www.gnu.org/licenses/gpl-3.0.html") }) { Text("Текст лицензии GPLv3") }
        Text("Нажмите, чтобы продолжить", style = MaterialTheme.typography.bodySmall)
    }
}
