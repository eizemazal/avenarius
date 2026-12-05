// patch25: fork-portal v3
package com.avenarius.app.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** true, если патч нашёл экран настроек и вставил туда раздел «Форк». Тогда кнопку портала можно скрывать. */
const val FORK_SETTINGS_HOOKED = false

/** Настройки форка (сохраняются в ForkStore). */
object ForkSettings {
    var portalButton by mutableStateOf(true)
    var panelVisible by mutableStateOf(false)
    private var store: ForkStore? = null
    private var loaded = false

    fun load(s: ForkStore) {
        if (loaded) return
        loaded = true
        store = s
        portalButton = s.getString("portal_button") != "0"
        TelegramPortal.activeProxy = s.getString("proxy") ?: ""
    }

    fun changePortalButton(value: Boolean) {
        portalButton = value
        store?.putString("portal_button", if (value) "1" else "0")
    }

    fun saveProxy(value: String) {
        store?.putString("proxy", value)
    }
}

/** Встроенный браузер. */
object ForkBrowser {
    const val HOME = "https://duckduckgo.com/"
    var visible by mutableStateOf(false)
    var url by mutableStateOf(HOME)
    var attempt by mutableStateOf(0)

    fun open() {
        visible = true
        attempt += 1
    }

    fun go(raw: String) {
        url = forkNormalizeUrl(raw)
        attempt += 1
    }
}

fun forkNormalizeUrl(raw: String): String {
    val t = raw.trim()
    if (t.isEmpty()) return ForkBrowser.HOME
    if (t.startsWith("http://") || t.startsWith("https://")) return t
    if (!t.contains(" ") && t.contains(".")) return "https://" + t
    return "https://duckduckgo.com/?q=" + forkEncode(t)
}

private fun forkEncode(s: String): String {
    val hex = "0123456789ABCDEF"
    val sb = StringBuilder()
    for (b in s.encodeToByteArray()) {
        val v = b.toInt() and 0xFF
        val c = v.toChar()
        if (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '-' || c == '_' || c == '.' || c == '~') {
            sb.append(c)
        } else {
            sb.append('%')
            sb.append(hex[v shr 4])
            sb.append(hex[v and 15])
        }
    }
    return sb.toString()
}

/** Ставится один раз в корне приложения (App.kt): кнопка портала, окно портала, браузер, панель форка. */
@Composable
fun ForkOverlays() {
    val store = rememberForkStore()
    remember(store) { ForkSettings.load(store) }
    if (ForkSettings.portalButton) TelegramPortalFab()
    TelegramPortalHost()
    ForkBrowserHost()
    ForkPanelHost()
}

@Composable
fun ForkBrowserHost() {
    if (!ForkBrowser.visible) return
    var input by remember { mutableStateOf(ForkBrowser.url) }
    var status by remember { mutableStateOf("") }
    PortalBackHandler { ForkBrowser.visible = false }
    val link = TextStyle(color = Color(0xFF7FB2FF), fontSize = 16.sp)
    Box(Modifier.fillMaxSize().background(Color(0xFF0B1020))) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicText("Закрыть", modifier = Modifier.clickable { ForkBrowser.visible = false }, style = link)
                Box(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    BasicTextField(
                        value = input,
                        onValueChange = { input = it },
                        singleLine = true,
                        textStyle = TextStyle(color = Color.White, fontSize = 15.sp),
                        cursorBrush = SolidColor(Color.White),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { ForkBrowser.go(input) }),
                    )
                }
                BasicText("Перейти", modifier = Modifier.clickable { ForkBrowser.go(input) }, style = link)
            }
            if (status.isNotEmpty()) {
                BasicText(
                    status,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                    style = TextStyle(color = Color(0xFFB8C4E0), fontSize = 12.sp),
                )
            }
            androidx.compose.runtime.key(ForkBrowser.url, ForkBrowser.attempt, TelegramPortal.activeProxy) {
                PortalWebView(
                    url = ForkBrowser.url,
                    proxy = TelegramPortal.activeProxy,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    onLoaded = { status = "" },
                    onError = { info -> status = "Ошибка: " + info },
                    onProgress = { p -> status = if (p in 1..99) "Загрузка " + p + "%" else "" },
                    onUrl = { u -> input = u },
                    onClose = { ForkBrowser.visible = false },
                )
            }
        }
    }
}

@Composable
fun ForkSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    val x by animateDpAsState(targetValue = if (checked) 22.dp else 2.dp, label = "switch")
    Box(
        Modifier
            .width(48.dp)
            .height(28.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (checked) Color(0xFF2AABEE) else Color(0x55808080))
            .clickable { onChange(!checked) },
    ) {
        Box(Modifier.offset(x = x, y = 2.dp).size(24.dp).clip(RoundedCornerShape(12.dp)).background(Color.White))
    }
}

@Composable
private fun ForkRow(title: String, subtitle: String, onClick: () -> Unit, trailing: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            BasicText(title, style = TextStyle(color = MaterialTheme.colorScheme.onSurface, fontSize = 16.sp))
            if (subtitle.isNotEmpty()) {
                BasicText(subtitle, style = TextStyle(color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp))
            }
        }
        trailing()
    }
}

@Composable
private fun ForkCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
        content = content,
    )
}

@Composable
private fun ForkSettingsRows() {
    if (FORK_SETTINGS_HOOKED) {
        ForkRow(
            "Кнопка Telegram Portal",
            "Показывать на экране. Скрыть можно и крестиком на самой кнопке",
            onClick = { ForkSettings.changePortalButton(!ForkSettings.portalButton) },
        ) {
            ForkSwitch(ForkSettings.portalButton) { ForkSettings.changePortalButton(it) }
        }
    }
    ForkRow("Открыть Telegram Portal", "Telegram Web внутри клиента", onClick = {
        ForkSettings.panelVisible = false
        TelegramPortal.open()
    })
    ForkRow("Встроенный браузер", "Адрес или поисковый запрос", onClick = {
        ForkSettings.panelVisible = false
        ForkBrowser.open()
    })
}

/** Раздел «Форк» для экрана настроек (патч вставляет вызов автоматически). */
@Composable
fun ForkSettingsSection() {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        BasicText(
            "Форк",
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            style = TextStyle(color = MaterialTheme.colorScheme.primary, fontSize = 16.sp),
        )
        ForkCard { ForkSettingsRows() }
    }
}

/** Панель форка поверх приложения: открывается долгим нажатием на кнопку Telegram Portal. */
@Composable
fun ForkPanelHost() {
    if (!ForkSettings.panelVisible) return
    PortalBackHandler { ForkSettings.panelVisible = false }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())) {
            Row(Modifier.fillMaxWidth().padding(16.dp)) {
                BasicText("Форк", style = TextStyle(color = MaterialTheme.colorScheme.onBackground, fontSize = 20.sp))
                Box(Modifier.weight(1f))
                BasicText(
                    "Закрыть",
                    modifier = Modifier.clickable { ForkSettings.panelVisible = false },
                    style = TextStyle(color = MaterialTheme.colorScheme.primary, fontSize = 16.sp),
                )
            }
            Box(Modifier.padding(horizontal = 16.dp)) { ForkCard { ForkSettingsRows() } }
        }
    }
}
