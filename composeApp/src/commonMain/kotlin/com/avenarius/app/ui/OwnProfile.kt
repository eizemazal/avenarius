package com.avenarius.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** The signed-in user's own profile link (from the server), for the "my QR code" screen. */
object OwnProfile {
    var link by mutableStateOf<String?>(null)
}

/** Turns the server's `link` (a full URL, `max.ru/...` or a bare token) into an https Max link. */
fun maxProfileUrl(raw: String): String {
    val s = raw.trim()
    return when {
        s.startsWith("http://") || s.startsWith("https://") -> s
        s.startsWith("max.ru/") || s.startsWith("www.max.ru/") -> "https://" + s
        else -> "https://max.ru/" + s.removePrefix("/")
    }
}
