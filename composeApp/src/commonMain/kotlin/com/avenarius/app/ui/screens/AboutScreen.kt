package com.avenarius.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.avenarius.app.ui.AppIcons
import com.avenarius.app.ui.AppLinks
import com.avenarius.app.ui.glass
import com.avenarius.app.ui.components.openUriSafely
import com.avenarius.app.ui.rememberAppReviewLauncher

private const val APP_VERSION = "1.0.12"

/** "About" screen: what the app is, its version, and how to support it (rating, GitHub). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AboutScreen(onBack: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("О программе") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(AppIcons.Back, contentDescription = "Назад") } },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Авенариус", style = MaterialTheme.typography.headlineMedium)
            Text(
                "Версия $APP_VERSION",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            val legalUri = LocalUriHandler.current
            LegalNotice(onOpen = { url -> runCatching { legalUri.openUri(url) } })
            Text(
                "Неофициальный клиент Max с открытым исходным кодом. Без рекламы и трекеров. " +
                    "Если приложение вам полезно, поддержите проект:",
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(16.dp))
            val uriHandler = LocalUriHandler.current
            val launchReview = rememberAppReviewLauncher()
            SupportLink(
                title = "Оценить в Google Play",
                text = "Оценки и отзывы помогают другим людям найти приложение.",
                onClick = launchReview,
            )
            SupportLink(
                title = "Поставить звезду на GitHub",
                text =
                    "Звёзды показывают, что проект нужен, и помогают ему развиваться. " +
                        "Там же можно сообщить об ошибке или предложить идею.",
                onClick = { uriHandler.openUriSafely(AppLinks.GITHUB) },
            )
            Text(
                AppLinks.GITHUB,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SupportLink(
    title: String,
    text: String,
    onClick: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}


@Composable
private fun LegalNotice(onOpen: (String) -> Unit) {
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        Modifier.fillMaxWidth().glass().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Лицензия и авторство", style = MaterialTheme.typography.titleMedium)
        Text(
            "Неофициальный клиент. Не связан с владельцами сервиса Max и не одобрен ими; «Max» — товарный знак его правообладателей.",
            style = MaterialTheme.typography.bodySmall,
            color = dim,
        )
        Text(
            "Основано на проекте Avenarius. Авторские права на оригинальный код принадлежат его авторам.",
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            "Изменено: Andrui-youtuber, декабрь 2026 (режим «Призрак», сохранение удалённых сообщений, новый интерфейс и другое).",
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            "Это свободное ПО: вы можете использовать, изменять и распространять его на условиях GNU General Public License версии 3.",
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            "ПРОГРАММА ПОСТАВЛЯЕТСЯ БЕЗ КАКИХ-ЛИБО ГАРАНТИЙ в пределах, допустимых законом.",
            style = MaterialTheme.typography.bodySmall,
        )
        LegalLink("Исходный код этой версии", "https://github.com/Andrui-youtuber/avenarius", onOpen)
        LegalLink("Оригинальный проект Avenarius", "https://github.com/eizemazal/avenarius", onOpen)
        LegalLink("Текст лицензии GPLv3", "https://www.gnu.org/licenses/gpl-3.0.html", onOpen)
    }
}

@Composable
private fun LegalLink(label: String, url: String, onOpen: (String) -> Unit) {
    Text(
        label,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.primary,
        textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline,
        modifier = Modifier.clickable { onOpen(url) }.padding(vertical = 4.dp),
    )
}
