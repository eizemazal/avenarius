// patch22: aven-hub
package com.avenarius.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier

private fun avenBrowse(uri: String): Boolean =
    runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(uri)) }.isSuccess

private fun avenCopy(text: String): Boolean =
    runCatching {
        java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(text), null)
    }.isSuccess

@Composable
actual fun rememberAvenPlatform(): AvenPlatform = remember {
    object : AvenPlatform {
        private val prefs = java.util.prefs.Preferences.userRoot().node("avenarius")

        override fun now(): Long = System.currentTimeMillis()

        override fun pget(key: String, def: String): String = runCatching { prefs.get(key, def) }.getOrDefault(def)

        override fun pput(key: String, value: String) {
            runCatching {
                prefs.put(key, value.take(8000))
                prefs.flush()
            }
        }

        override fun scheduleSend(id: Long, text: String, atMillis: Long) {
            val delay = maxOf(0L, atMillis - System.currentTimeMillis())
            java.util.Timer(true).schedule(
                object : java.util.TimerTask() {
                    override fun run() {
                        avenCopy(text)
                        java.awt.Toolkit.getDefaultToolkit().beep()
                    }
                },
                delay,
            )
        }

        override fun cancelScheduled(id: Long) {
        }

        override fun shareText(text: String): Boolean = avenCopy(text)

        override fun requestNotifications() {
        }

        override fun openExternal(url: String): Boolean = avenBrowse(url)
    }
}

@Composable
actual fun AvenWebView(modifier: Modifier, proxy: String) {
    LaunchedEffect(Unit) {
        avenBrowse(AvenBrowser.startUrl)
        AvenBrowser.close()
    }
}
