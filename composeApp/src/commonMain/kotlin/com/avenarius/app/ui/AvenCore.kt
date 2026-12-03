// patch22: aven-hub
package com.avenarius.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

/** Информация о форке для заставки и экрана «О форке». */
object AvenInfo {
    const val APP_NAME = "Avenarius"
    const val AUTHOR = "Andrui-youtuber"
    const val VERSION = "1.0"
    const val BASE = ""
    const val SPLASH_MS = 4200L
}

/** Всё, что зависит от платформы: хранилище, планировщик, отправка, внешние ссылки. */
interface AvenPlatform {
    fun now(): Long
    fun pget(key: String, def: String): String
    fun pput(key: String, value: String)
    fun scheduleSend(id: Long, text: String, atMillis: Long)
    fun cancelScheduled(id: Long)
    fun shareText(text: String): Boolean
    fun requestNotifications()
    fun openExternal(url: String): Boolean
}

@Composable
expect fun rememberAvenPlatform(): AvenPlatform

/** Встроенный браузер: страница, управляется через AvenBrowser. */
@Composable
expect fun AvenWebView(modifier: Modifier, proxy: String)

data class AvenScheduled(val id: Long, val at: Long, val text: String)

private fun avenEsc(s: String): String {
    val sb = StringBuilder()
    for (c in s) {
        when (c) {
            '\\' -> sb.append("\\\\")
            '|' -> sb.append("\\p")
            '\n' -> sb.append("\\n")
            '\r' -> Unit
            else -> sb.append(c)
        }
    }
    return sb.toString()
}

private fun avenUnesc(s: String): String {
    val sb = StringBuilder()
    var i = 0
    while (i < s.length) {
        val c = s[i]
        if (c == '\\' && i + 1 < s.length) {
            val n = s[i + 1]
            if (n == 'p') sb.append('|') else if (n == 'n') sb.append('\n') else sb.append(n)
            i += 2
        } else {
            sb.append(c)
            i += 1
        }
    }
    return sb.toString()
}

/** Сохраняемые настройки и список отложенных сообщений. */
object AvenSettings {
    var fabVisible by mutableStateOf(true)
    val scheduled = mutableStateListOf<AvenScheduled>()
    private var loaded = false
    private var lastId = 0L

    fun ensureLoaded(p: AvenPlatform) {
        if (loaded) return
        loaded = true
        fabVisible = p.pget("fab", "1") == "1"
        TelegramPortal.activeProxy = p.pget("proxy", "")
        scheduled.clear()
        for (line in p.pget("sched", "").split('\n')) {
            if (line.isBlank()) continue
            val parts = line.split('|', limit = 3)
            if (parts.size < 3) continue
            val id = parts[0].toLongOrNull() ?: continue
            val at = parts[1].toLongOrNull() ?: continue
            scheduled.add(AvenScheduled(id, at, avenUnesc(parts[2])))
        }
    }

    fun setFab(p: AvenPlatform, v: Boolean) {
        fabVisible = v
        p.pput("fab", if (v) "1" else "0")
    }

    fun setProxy(p: AvenPlatform, v: String) {
        TelegramPortal.activeProxy = v
        p.pput("proxy", v)
    }

    fun addScheduled(p: AvenPlatform, text: String, delayMs: Long) {
        val t = p.now()
        lastId = if (t > lastId) t else lastId + 1
        val item = AvenScheduled(lastId, t + delayMs, text)
        p.scheduleSend(item.id, item.text, item.at)
        scheduled.add(item)
        scheduled.sortBy { it.at }
        save(p)
    }

    fun removeScheduled(p: AvenPlatform, id: Long) {
        p.cancelScheduled(id)
        scheduled.removeAll { it.id == id }
        save(p)
    }

    private fun save(p: AvenPlatform) {
        p.pput("sched", scheduled.joinToString("\n") { it.id.toString() + "|" + it.at + "|" + avenEsc(it.text) })
    }
}

object AvenHub {
    var visible by mutableStateOf(false)
    fun open() {
        visible = true
    }

    fun close() {
        visible = false
    }
}

object AvenSchedule {
    var visible by mutableStateOf(false)
    fun open() {
        visible = true
    }

    fun close() {
        visible = false
    }
}

sealed class AvenCmd {
    data class Go(val url: String) : AvenCmd()
    object Back : AvenCmd()
    object Forward : AvenCmd()
    object Reload : AvenCmd()
    object Stop : AvenCmd()
}

/** Состояние встроенного браузера. Команды (назад, вперёд, обновить, перейти) отправляются через send(). */
object AvenBrowser {
    const val HOME = "https://duckduckgo.com/"

    var visible by mutableStateOf(false)
    var session by mutableStateOf(0)
    var startUrl by mutableStateOf(HOME)
    var url by mutableStateOf("")
    var input by mutableStateOf("")
    var progress by mutableStateOf(0)
    var canBack by mutableStateOf(false)
    var canForward by mutableStateOf(false)
    var error by mutableStateOf("")
    var cmd by mutableStateOf<AvenCmd?>(null)
    var cmdNonce by mutableStateOf(0)

    fun open(target: String = HOME) {
        startUrl = normalize(target)
        url = startUrl
        input = startUrl
        progress = 0
        canBack = false
        canForward = false
        error = ""
        cmd = null
        session += 1
        visible = true
    }

    fun close() {
        visible = false
    }

    fun send(c: AvenCmd) {
        cmd = c
        cmdNonce += 1
    }

    fun go(text: String) {
        error = ""
        send(AvenCmd.Go(normalize(text)))
    }

    fun normalize(raw: String): String {
        val t = raw.trim()
        if (t.isEmpty()) return HOME
        if (t.startsWith("http://") || t.startsWith("https://")) return t
        val hostLike = !t.contains(' ') && (t.contains('.') || t.startsWith("localhost"))
        if (hostLike) return "https://" + t
        return "https://duckduckgo.com/?q=" + avenUrlEncode(t)
    }
}

object AvenUi {
    /** Положение плавающей кнопки; хранится здесь, чтобы не сбрасываться, когда открывается другой экран. */
    var fabX by mutableStateOf(0f)
    var fabY by mutableStateOf(0f)

    /** true, если открыт любой полноэкранный слой: плавающую кнопку в это время прячем. */
    val overlayOpen: Boolean
        get() = TelegramPortal.visible || AvenHub.visible || AvenSchedule.visible || AvenBrowser.visible || AvenSplash.visible
}

internal fun avenUrlEncode(s: String): String {
    val sb = StringBuilder()
    for (b in s.encodeToByteArray()) {
        val v = b.toInt() and 0xFF
        val c = v.toChar()
        if ((c in 'a'..'z') || (c in 'A'..'Z') || (c in '0'..'9') || c == '-' || c == '_' || c == '.' || c == '~') {
            sb.append(c)
        } else {
            sb.append('%')
            sb.append(v.toString(16).uppercase().padStart(2, '0'))
        }
    }
    return sb.toString()
}

internal fun avenFmtLeft(ms: Long): String {
    val s = ms / 1000
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) h.toString() + " ч " + m + " мин" else if (m > 0) m.toString() + " мин " + sec + " с" else sec.toString() + " с"
}

internal fun avenFmtMinutes(min: Long): String {
    if (min < 60) return min.toString() + " мин"
    val h = min / 60
    val r = min % 60
    return if (r == 0L) h.toString() + " ч" else h.toString() + " ч " + r + " мин"
}
