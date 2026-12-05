// patch25: fork-portal v3
package com.avenarius.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

enum class PortalPhase { Loading, Loaded, Failed }

enum class PortalFailure { NoTelegram, Timeout, WebError, LaunchError }

/** Состояние портала. open() и openWeb() открывают встроенный Telegram Web; openApp() запускает приложение Telegram. */
object TelegramPortal {
    const val STALL_MS = 15000L
    const val TOTAL_MS = 60000L
    const val LOADING_TEXT = "Скоро вы попадёте в Telegram. Вам только нужно подождать окончания загрузки"
    const val SLOW_TEXT = "Проверьте интернет или подключите прокси"

    var visible by mutableStateOf(false)

    /** Прокси ("host:port" или "socks5://host:port") для встроенного браузера; пусто = без прокси. */
    var activeProxy by mutableStateOf("")
    var proxyVisible by mutableStateOf(false)
    var phase by mutableStateOf(PortalPhase.Loading)
    var failure by mutableStateOf<PortalFailure?>(null)
    var detail by mutableStateOf("")
    var webMode by mutableStateOf(true)
    var attempt by mutableStateOf(0)
    var progress by mutableStateOf(0)

    /** Версия Telegram Web: "k" или "a". */
    var webVersion by mutableStateOf("k")

    val url: String get() = "https://web.telegram.org/" + webVersion + "/"

    fun open() = openWeb()

    fun openWeb() {
        webMode = true
        retry()
        visible = true
    }

    fun openApp() {
        webMode = false
        retry()
        visible = true
    }

    fun switchVersion() {
        webVersion = if (webVersion == "k") "a" else "k"
        openWeb()
    }

    fun retry() {
        failure = null
        detail = ""
        progress = 0
        phase = PortalPhase.Loading
        attempt += 1
    }

    fun fail(reason: PortalFailure, info: String = "") {
        failure = reason
        detail = info
        phase = PortalPhase.Failed
    }

    fun close() {
        visible = false
    }
}

/** Запуск приложения Telegram и страницы установки. Реализация зависит от платформы. */
interface TelegramLauncher {
    /** true, если система приняла Intent (приложение Telegram найдено и запущено). */
    fun launchApp(): Boolean

    /** true, если удалось открыть магазин приложений или сайт загрузки. */
    fun openInstallPage(): Boolean
}

@Composable
expect fun rememberTelegramLauncher(): TelegramLauncher

/** Простое хранилище настроек форка (Android: SharedPreferences, десктоп: java.util.prefs). */
interface ForkStore {
    fun getString(key: String): String?

    fun putString(key: String, value: String)
}

@Composable
expect fun rememberForkStore(): ForkStore

/** Встроенный браузер. Колбэки сообщают реальный результат загрузки страницы. */
@Composable
expect fun PortalWebView(
    url: String,
    proxy: String,
    modifier: Modifier,
    onLoaded: () -> Unit,
    onError: (String) -> Unit,
    onProgress: (Int) -> Unit,
    onUrl: (String) -> Unit,
    onClose: () -> Unit,
)

@Composable
expect fun PortalBackHandler(onBack: () -> Unit)

/** Окно Telegram Portal. Размещается один раз в ForkOverlays. */
@Composable
fun TelegramPortalHost() {
    if (!TelegramPortal.visible) return
    val launcher = rememberTelegramLauncher()
    val web = TelegramPortal.webMode
    PortalBackHandler { TelegramPortal.close() }

    if (web) {
        // Ошибка, если страница не двигается 15 секунд или вообще не загрузилась за минуту.
        LaunchedEffect(TelegramPortal.attempt) {
            var last = -1
            var idle = 0L
            var total = 0L
            while (TelegramPortal.phase == PortalPhase.Loading) {
                delay(500)
                total += 500
                val p = TelegramPortal.progress
                if (p != last) {
                    last = p
                    idle = 0L
                } else {
                    idle += 500
                }
                if (idle >= TelegramPortal.STALL_MS || total >= TelegramPortal.TOTAL_MS) {
                    TelegramPortal.fail(PortalFailure.Timeout, "нет прогресса загрузки (" + p + "%) " + TelegramPortal.url)
                }
            }
        }
    } else {
        // Приложение Telegram: короткая анимация, затем Intent. Закрываем портал только если Intent принят.
        LaunchedEffect(TelegramPortal.attempt) {
            if (TelegramPortal.phase != PortalPhase.Loading) return@LaunchedEffect
            delay(1500)
            if (launcher.launchApp()) {
                TelegramPortal.close()
            } else {
                TelegramPortal.fail(PortalFailure.NoTelegram)
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Color(0xFF0B1020))) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                BasicText("Telegram Portal", style = TextStyle(color = Color.White, fontSize = 18.sp))
                Box(Modifier.weight(1f))
                if (web) {
                    BasicText(
                        "Web " + TelegramPortal.webVersion.uppercase(),
                        modifier = Modifier.clickable { TelegramPortal.switchVersion() },
                        style = TextStyle(color = Color(0xFF7FB2FF), fontSize = 16.sp),
                    )
                }
                BasicText(
                    "Прокси",
                    modifier = Modifier.padding(start = 16.dp).clickable { TelegramPortal.proxyVisible = !TelegramPortal.proxyVisible },
                    style = TextStyle(color = Color(0xFF7FB2FF), fontSize = 16.sp),
                )
                BasicText(
                    "Закрыть",
                    modifier = Modifier.padding(start = 16.dp).clickable { TelegramPortal.close() },
                    style = TextStyle(color = Color(0xFF7FB2FF), fontSize = 16.sp),
                )
            }
            if (TelegramPortal.proxyVisible) PortalProxyRow()
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (web) {
                    key(TelegramPortal.activeProxy, TelegramPortal.attempt) {
                        PortalWebView(
                            url = TelegramPortal.url,
                            proxy = TelegramPortal.activeProxy,
                            modifier = Modifier.fillMaxSize(),
                            onLoaded = {
                                if (TelegramPortal.phase == PortalPhase.Loading) TelegramPortal.phase = PortalPhase.Loaded
                            },
                            onError = { info -> TelegramPortal.fail(PortalFailure.WebError, info) },
                            onProgress = { p -> TelegramPortal.progress = p },
                            onUrl = { },
                            onClose = { TelegramPortal.close() },
                        )
                    }
                }
                when (TelegramPortal.phase) {
                    PortalPhase.Loading -> PortalLoadingScreen()
                    PortalPhase.Failed -> PortalFailureScreen(launcher)
                    PortalPhase.Loaded -> Unit
                }
            }
        }
    }
}

@Composable
private fun PortalProxyRow() {
    var draft by remember { mutableStateOf(TelegramPortal.activeProxy) }
    val dim = TextStyle(color = Color(0xFFB8C4E0), fontSize = 14.sp)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Box(Modifier.weight(1f)) {
                if (draft.isEmpty()) BasicText("Прокси: 127.0.0.1:1080 (пусто = без прокси)", style = dim)
                BasicTextField(
                    value = draft,
                    onValueChange = { draft = it.trim() },
                    singleLine = true,
                    textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
                    cursorBrush = SolidColor(Color.White),
                )
            }
            BasicText(
                "Применить",
                modifier = Modifier.padding(start = 12.dp).clickable {
                    TelegramPortal.activeProxy = draft
                    ForkSettings.saveProxy(draft)
                    TelegramPortal.openWeb()
                },
                style = TextStyle(color = Color(0xFF7FB2FF), fontSize = 14.sp),
            )
        }
        BasicText("Прокси действует на встроенный браузер и Telegram Web, но не на приложение Telegram.", style = dim)
    }
}

@Composable
fun PortalButton(text: String, primary: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val fill = if (primary) {
        Brush.horizontalGradient(listOf(Color(0xFF2AABEE), Color(0xFF7B5CFF)))
    } else {
        Brush.horizontalGradient(listOf(Color(0x22FFFFFF), Color(0x11FFFFFF)))
    }
    Box(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .clip(shape)
            .background(fill)
            .border(1.dp, Color(0x33FFFFFF), shape)
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(text, style = TextStyle(color = Color.White, fontSize = 16.sp))
    }
}

/** Анимированный «портал»: расходящиеся кольца, светящееся ядро и вращающаяся дуга. */
@Composable
fun PortalOrb(orbSize: Dp) {
    val t = rememberInfiniteTransition(label = "orb")
    val spin by t.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing)),
        label = "spin",
    )
    val wave by t.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing)),
        label = "wave",
    )
    Canvas(Modifier.size(orbSize)) {
        val c = center
        val maxR = size.minDimension / 2f
        val phases = listOf(wave, (wave + 0.33f) % 1f, (wave + 0.66f) % 1f)
        for (p in phases) {
            drawCircle(
                color = Color(0xFF2AABEE).copy(alpha = (1f - p) * 0.55f),
                radius = maxR * (0.35f + 0.65f * p),
                center = c,
                style = Stroke(width = 3.dp.toPx()),
            )
        }
        drawCircle(
            brush = Brush.radialGradient(listOf(Color(0xFF7B5CFF), Color(0xFF2AABEE)), center = c, radius = maxR * 0.4f),
            radius = maxR * 0.32f,
            center = c,
        )
        rotate(spin, pivot = c) {
            drawArc(
                brush = Brush.sweepGradient(listOf(Color.Transparent, Color.White), center = c),
                startAngle = 0f,
                sweepAngle = 270f,
                useCenter = false,
                topLeft = Offset(c.x - maxR * 0.5f, c.y - maxR * 0.5f),
                size = Size(maxR, maxR),
                style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round),
            )
        }
    }
}

/** Экран загрузки: плавное появление, «портал», текст и процент загрузки. */
@Composable
fun PortalLoadingScreen() {
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, tween(600)) }
    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF0B1020), Color(0xFF16204A))))
            .graphicsLayer { alpha = appear.value },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
            PortalOrb(220.dp)
            Spacer(Modifier.height(24.dp))
            BasicText("Telegram Portal", style = TextStyle(color = Color.White, fontSize = 22.sp))
            Spacer(Modifier.height(12.dp))
            BasicText(
                TelegramPortal.LOADING_TEXT,
                style = TextStyle(color = Color(0xFFB8C4E0), fontSize = 15.sp, textAlign = TextAlign.Center),
            )
            if (TelegramPortal.webMode && TelegramPortal.progress > 0) {
                Spacer(Modifier.height(10.dp))
                BasicText(
                    "Загрузка " + TelegramPortal.progress + "%",
                    style = TextStyle(color = Color(0xFF8090B0), fontSize = 13.sp),
                )
            }
        }
    }
}

/** Экран ошибки: причина, подробности и кнопки действий. Бесконечной загрузки нет. */
@Composable
fun PortalFailureScreen(launcher: TelegramLauncher) {
    val reason = TelegramPortal.failure
    val title = when (reason) {
        PortalFailure.NoTelegram -> "Telegram не найден"
        PortalFailure.Timeout, PortalFailure.WebError -> "Не удалось загрузить Telegram"
        else -> "Не удалось открыть Telegram"
    }
    val body = when (reason) {
        PortalFailure.NoTelegram -> "Установите приложение Telegram или откройте Telegram Web прямо здесь."
        PortalFailure.Timeout, PortalFailure.WebError -> TelegramPortal.SLOW_TEXT
        else -> "Попробуйте ещё раз."
    }
    Box(Modifier.fillMaxSize().background(Color(0xFF0B1020)), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(28.dp)) {
            BasicText(title, style = TextStyle(color = Color.White, fontSize = 22.sp, textAlign = TextAlign.Center))
            Spacer(Modifier.height(10.dp))
            BasicText(body, style = TextStyle(color = Color(0xFFB8C4E0), fontSize = 15.sp, textAlign = TextAlign.Center))
            if (TelegramPortal.detail.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                BasicText(
                    TelegramPortal.detail,
                    style = TextStyle(color = Color(0xFF8090B0), fontSize = 12.sp, textAlign = TextAlign.Center),
                )
            }
            Spacer(Modifier.height(20.dp))
            if (reason == PortalFailure.NoTelegram) {
                PortalButton("Установить Telegram", true) {
                    if (!launcher.openInstallPage()) TelegramPortal.detail = "Не удалось открыть магазин приложений"
                }
                PortalButton("Открыть Telegram Web", false) { TelegramPortal.openWeb() }
            }
            PortalButton("Повторить попытку", reason != PortalFailure.NoTelegram) { TelegramPortal.retry() }
            if (reason == PortalFailure.Timeout || reason == PortalFailure.WebError) {
                PortalButton("Попробовать Web " + (if (TelegramPortal.webVersion == "k") "A" else "K"), false) {
                    TelegramPortal.switchVersion()
                }
                PortalButton("Открыть настройки прокси", false) { TelegramPortal.proxyVisible = true }
            }
        }
    }
}
