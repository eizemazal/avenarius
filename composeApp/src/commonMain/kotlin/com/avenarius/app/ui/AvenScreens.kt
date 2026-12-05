// patch22: aven-hub
package com.avenarius.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private val AV_BG = Color(0xFF0B1020)
private val AV_CARD = Color(0x1AFFFFFF)
private val AV_DIM = Color(0xFFB8C4E0)
private val AV_HINT = Color(0xFF7886A8)
private val AV_ACCENT = Color(0xFF7FB2FF)

/** Блокирует касания, чтобы они не проваливались в интерфейс под слоем. */
private fun Modifier.avenBlock(): Modifier = this.pointerInput(Unit) { detectTapGestures { } }

/** Все полноэкранные слои Avenarius; вызывается из TelegramPortalHost. */
@Composable
fun AvenariusOverlays() {
    val p = rememberAvenPlatform()
    AvenSettings.ensureLoaded(p)
    if (AvenHub.visible) AvenHubScreen(p)
    if (AvenSchedule.visible) AvenScheduleScreen(p)
    if (AvenBrowser.visible) AvenBrowserScreen(p)
    AvenSplashHost()
}

@Composable
internal fun AvenTopBar(title: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicText(
            "‹",
            modifier = Modifier.clickable(onClick = onBack).padding(horizontal = 16.dp, vertical = 4.dp),
            style = TextStyle(color = Color.White, fontSize = 30.sp),
        )
        BasicText(title, style = TextStyle(color = Color.White, fontSize = 20.sp))
    }
}

@Composable
internal fun AvenSection(text: String) {
    BasicText(
        text,
        modifier = Modifier.padding(start = 20.dp, top = 20.dp, bottom = 8.dp),
        style = TextStyle(color = AV_ACCENT, fontSize = 13.sp),
    )
}

@Composable
internal fun AvenSwitch(on: Boolean, onChange: (Boolean) -> Unit) {
    Box(
        Modifier
            .size(width = 50.dp, height = 30.dp)
            .clip(RoundedCornerShape(15.dp))
            .background(if (on) Color(0xFF2AABEE) else Color(0x33FFFFFF))
            .clickable { onChange(!on) }
            .padding(3.dp),
    ) {
        Box(
            Modifier
                .align(if (on) Alignment.CenterEnd else Alignment.CenterStart)
                .size(24.dp)
                .clip(CircleShape)
                .background(Color.White),
        )
    }
}

@Composable
internal fun AvenRow(title: String, sub: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 5.dp)
            .clip(shape)
            .background(AV_CARD)
            .border(1.dp, Color(0x22FFFFFF), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        BasicText(title, style = TextStyle(color = Color.White, fontSize = 16.sp))
        BasicText(sub, style = TextStyle(color = AV_DIM, fontSize = 13.sp))
    }
}

@Composable
internal fun AvenToggleRow(title: String, sub: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 5.dp)
            .clip(shape)
            .background(AV_CARD)
            .border(1.dp, Color(0x22FFFFFF), shape)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            BasicText(title, style = TextStyle(color = Color.White, fontSize = 16.sp))
            BasicText(sub, style = TextStyle(color = AV_DIM, fontSize = 13.sp))
        }
        AvenSwitch(checked, onChange)
    }
}

@Composable
internal fun AvenField(
    value: String,
    onChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
    actions: KeyboardActions = KeyboardActions.Default,
) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier
            .clip(shape)
            .background(AV_CARD)
            .border(1.dp, Color(0x22FFFFFF), shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        if (value.isEmpty()) BasicText(hint, style = TextStyle(color = AV_HINT, fontSize = 15.sp))
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = singleLine,
            textStyle = TextStyle(color = Color.White, fontSize = 15.sp),
            cursorBrush = SolidColor(Color.White),
            keyboardOptions = keyboard,
            keyboardActions = actions,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun RowScope.AvenChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        Modifier
            .weight(1f)
            .padding(3.dp)
            .clip(shape)
            .background(if (selected) Color(0xFF2AABEE) else Color(0x1AFFFFFF))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(label, style = TextStyle(color = Color.White, fontSize = 14.sp))
    }
}

// ---------------------------------------------------------------- настройки

@Composable
fun AvenHubScreen(p: AvenPlatform) {
    PortalBackHandler { AvenHub.close() }
    var proxyDraft by remember { mutableStateOf(TelegramPortal.activeProxy) }
    val dim = TextStyle(color = AV_DIM, fontSize = 13.sp)
    Box(Modifier.fillMaxSize().background(AV_BG).avenBlock()) {
        Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())) {
            AvenTopBar("Настройки " + AvenInfo.APP_NAME) { AvenHub.close() }

            AvenSection("Кнопка Telegram Portal")
            AvenToggleRow(
                "Показывать кнопку",
                "Круглая кнопка с меню, её можно перетаскивать. Если выключить, у правого края останется тонкая полоска: нажмите на неё, чтобы вернуться сюда.",
                AvenSettings.fabVisible,
            ) { AvenSettings.setFab(p, it) }

            AvenSection("Инструменты")
            AvenRow("Telegram", "Открыть приложение Telegram") {
                AvenHub.close()
                TelegramPortal.open()
            }
            AvenRow("Telegram Web", "Встроенная версия Telegram") {
                AvenHub.close()
                TelegramPortal.openWeb()
            }
            AvenRow("Встроенный браузер", "Адресная строка, поиск, назад и вперёд") {
                AvenHub.close()
                AvenBrowser.open()
            }
            AvenRow("Отложенные сообщения", "Написать текст и отправить позже") {
                AvenHub.close()
                AvenSchedule.open()
            }

            AvenSection("Прокси для Telegram Web и браузера")
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AvenField(proxyDraft, { proxyDraft = it.trim() }, "127.0.0.1:1080 или socks5://host:port", Modifier.weight(1f))
                BasicText(
                    "Сохранить",
                    modifier = Modifier.padding(start = 14.dp).clickable { AvenSettings.setProxy(p, proxyDraft) },
                    style = TextStyle(color = AV_ACCENT, fontSize = 15.sp),
                )
            }
            BasicText(
                "Пусто = без прокси. Не влияет на приложение Telegram.",
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                style = dim,
            )

            AvenSection("О форке")
            val shape = RoundedCornerShape(16.dp)
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .clip(shape)
                    .background(AV_CARD)
                    .border(1.dp, Color(0x22FFFFFF), shape)
                    .padding(16.dp),
            ) {
                BasicText(AvenInfo.APP_NAME, style = TextStyle(color = Color.White, fontSize = 18.sp))
                Spacer(Modifier.height(8.dp))
                BasicText("Форк создал: " + AvenInfo.AUTHOR, style = TextStyle(color = Color.White, fontSize = 14.sp))
                BasicText("Версия: " + AvenInfo.VERSION, style = TextStyle(color = AV_DIM, fontSize = 14.sp))
                if (AvenInfo.BASE.isNotEmpty()) {
                    BasicText("Основа: " + AvenInfo.BASE, style = TextStyle(color = AV_DIM, fontSize = 14.sp))
                }
            }
            Spacer(Modifier.height(40.dp))
        }
    }
}

// ---------------------------------------------------------------- отложенные сообщения

@Composable
private fun AvenScheduledCard(item: AvenScheduled, now: Long, p: AvenPlatform) {
    val left = item.at - now
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 5.dp)
            .clip(shape)
            .background(AV_CARD)
            .border(1.dp, Color(0x22FFFFFF), shape)
            .padding(14.dp),
    ) {
        BasicText(item.text.take(160), style = TextStyle(color = Color.White, fontSize = 15.sp))
        Spacer(Modifier.height(6.dp))
        BasicText(
            if (left > 0) "Уведомление придёт через " + avenFmtLeft(left) else "Время пришло: нажмите «Отправить»",
            style = TextStyle(color = AV_DIM, fontSize = 13.sp),
        )
        Spacer(Modifier.height(8.dp))
        Row {
            BasicText(
                "Отправить сейчас",
                modifier = Modifier.clickable { p.shareText(item.text) }.padding(end = 20.dp, top = 4.dp, bottom = 4.dp),
                style = TextStyle(color = AV_ACCENT, fontSize = 14.sp),
            )
            BasicText(
                "Удалить",
                modifier = Modifier.clickable { AvenSettings.removeScheduled(p, item.id) }.padding(vertical = 4.dp),
                style = TextStyle(color = Color(0xFFFF8A8A), fontSize = 14.sp),
            )
        }
    }
}

@Composable
fun AvenScheduleScreen(p: AvenPlatform) {
    PortalBackHandler { AvenSchedule.close() }
    var text by remember { mutableStateOf("") }
    var preset by remember { mutableStateOf(1L) }
    var custom by remember { mutableStateOf("") }
    var hours by remember { mutableStateOf(false) }
    var now by remember { mutableStateOf(p.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = p.now()
            delay(1000)
        }
    }
    val customVal = custom.toLongOrNull()
    val minutes = if (customVal != null) (if (hours) customVal * 60L else customVal) else preset
    val canSend = text.isNotBlank() && minutes in 1L..43200L
    val presets = listOf(
        1L to "1 мин", 5L to "5 мин", 15L to "15 мин", 30L to "30 мин",
        60L to "1 ч", 180L to "3 ч", 720L to "12 ч", 1440L to "24 ч",
    )
    Box(Modifier.fillMaxSize().background(AV_BG).avenBlock()) {
        Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())) {
            AvenTopBar("Отложенные сообщения") { AvenSchedule.close() }
            BasicText(
                "Напишите текст и выберите срок. В нужное время придёт уведомление: нажмите на него, выберите Telegram и чат, текст уже будет вставлен, останется нажать «Отправить».",
                modifier = Modifier.padding(horizontal = 20.dp),
                style = TextStyle(color = AV_DIM, fontSize = 13.sp),
            )
            Spacer(Modifier.height(12.dp))
            AvenField(
                value = text,
                onChange = { text = it },
                hint = "Текст сообщения",
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).heightIn(min = 110.dp),
                singleLine = false,
            )

            AvenSection("Через сколько отправить")
            Row(Modifier.fillMaxWidth().padding(horizontal = 13.dp)) {
                presets.take(4).forEach { (m, label) ->
                    AvenChip(label, custom.isEmpty() && preset == m) {
                        preset = m
                        custom = ""
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 13.dp)) {
                presets.drop(4).forEach { (m, label) ->
                    AvenChip(label, custom.isEmpty() && preset == m) {
                        preset = m
                        custom = ""
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AvenField(
                    custom,
                    { custom = it.filter { c -> c.isDigit() }.take(5) },
                    "Свой срок, число",
                    Modifier.weight(1f),
                    keyboard = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                BasicText(
                    if (hours) "часов" else "минут",
                    modifier = Modifier.padding(start = 14.dp).clickable { hours = !hours },
                    style = TextStyle(color = AV_ACCENT, fontSize = 16.sp),
                )
            }
            Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                PortalButton(
                    if (canSend) "Запланировать через " + avenFmtMinutes(minutes) else "Введите текст и срок до 30 дней",
                    canSend,
                ) {
                    if (canSend) {
                        AvenSettings.addScheduled(p, text.trim(), minutes * 60000L)
                        p.requestNotifications()
                        text = ""
                        custom = ""
                    }
                }
            }

            AvenSection("Запланировано")
            if (AvenSettings.scheduled.isEmpty()) {
                BasicText(
                    "Пока ничего нет",
                    modifier = Modifier.padding(horizontal = 20.dp),
                    style = TextStyle(color = AV_HINT, fontSize = 14.sp),
                )
            }
            AvenSettings.scheduled.toList().forEach { item ->
                key(item.id) { AvenScheduledCard(item, now, p) }
            }
            Spacer(Modifier.height(40.dp))
        }
    }
}

// ---------------------------------------------------------------- встроенный браузер

@Composable
private fun RowScope.AvenBarBtn(label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .weight(1f)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            label,
            style = TextStyle(color = if (enabled) Color.White else Color(0x55FFFFFF), fontSize = 24.sp),
        )
    }
}

@Composable
fun AvenBrowserScreen(p: AvenPlatform) {
    PortalBackHandler {
        if (AvenBrowser.canBack) AvenBrowser.send(AvenCmd.Back) else AvenBrowser.close()
    }
    Box(Modifier.fillMaxSize().background(AV_BG).avenBlock()) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            AvenField(
                AvenBrowser.input,
                { AvenBrowser.input = it },
                "Адрес или поиск",
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                actions = KeyboardActions(onGo = { AvenBrowser.go(AvenBrowser.input) }),
            )
            if (AvenBrowser.progress in 1..99) {
                Box(
                    Modifier
                        .fillMaxWidth(AvenBrowser.progress / 100f)
                        .height(3.dp)
                        .background(Color(0xFF2AABEE)),
                )
            }
            if (AvenBrowser.error.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                    BasicText(
                        "Не загрузилось: " + AvenBrowser.error,
                        modifier = Modifier.weight(1f),
                        style = TextStyle(color = Color(0xFFFF8A8A), fontSize = 13.sp),
                    )
                    BasicText(
                        "Повторить",
                        modifier = Modifier.padding(start = 12.dp).clickable {
                            AvenBrowser.error = ""
                            AvenBrowser.send(AvenCmd.Reload)
                        },
                        style = TextStyle(color = AV_ACCENT, fontSize = 13.sp),
                    )
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                key(AvenBrowser.session) {
                    AvenWebView(Modifier.fillMaxSize(), TelegramPortal.activeProxy)
                }
            }
            Row(Modifier.fillMaxWidth().background(Color(0xFF111833))) {
                AvenBarBtn("‹", AvenBrowser.canBack) { AvenBrowser.send(AvenCmd.Back) }
                AvenBarBtn("›", AvenBrowser.canForward) { AvenBrowser.send(AvenCmd.Forward) }
                AvenBarBtn("↻", true) { AvenBrowser.send(AvenCmd.Reload) }
                AvenBarBtn("↗", true) { p.openExternal(AvenBrowser.url.ifEmpty { AvenBrowser.startUrl }) }
                AvenBarBtn("✕", true) { AvenBrowser.close() }
            }
        }
    }
}
