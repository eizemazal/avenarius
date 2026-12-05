// patch25: fork-portal v3
package com.avenarius.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier

private fun browse(uri: String): Boolean = runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(uri)) }.isSuccess

@Composable
actual fun rememberTelegramLauncher(): TelegramLauncher = remember {
    object : TelegramLauncher {
        override fun launchApp(): Boolean = browse("tg://resolve")

        override fun openInstallPage(): Boolean = browse("https://telegram.org/apps")
    }
}

@Composable
actual fun rememberForkStore(): ForkStore = remember {
    val node = java.util.prefs.Preferences.userRoot().node("avenarius-fork")
    object : ForkStore {
        override fun getString(key: String): String? = node.get(key, null)

        override fun putString(key: String, value: String) {
            node.put(key, value)
        }
    }
}

@Composable
actual fun PortalBackHandler(onBack: () -> Unit) {
}

@Composable
actual fun PortalWebView(
    url: String,
    proxy: String,
    modifier: Modifier,
    onLoaded: () -> Unit,
    onError: (String) -> Unit,
    onProgress: (Int) -> Unit,
    onUrl: (String) -> Unit,
    onClose: () -> Unit,
) {
    LaunchedEffect(url) {
        if (browse(url)) onClose() else onError("не удалось открыть браузер")
    }
}
