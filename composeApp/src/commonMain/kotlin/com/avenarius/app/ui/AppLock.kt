package com.avenarius.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.avenarius.app.data.AppStorage
import okio.ByteString.Companion.encodeUtf8
import kotlin.random.Random

object AppLock {
    private const val KEY = "app_lock"
    private var storage: AppStorage? = null
    var enabled by mutableStateOf(false)
        private set
    var locked by mutableStateOf(false)

    fun attach(s: AppStorage) {
        val first = storage == null
        storage = s
        enabled = s.getString(KEY) != null
        if (first) locked = enabled
    }

    private fun hash(salt: String, pin: String) = (salt + pin).encodeUtf8().sha256().hex()

    fun set(pin: String) {
        val salt = Random.nextLong().toString()
        storage?.putString(KEY, salt + ":" + hash(salt, pin))
        enabled = true
    }

    fun disable() {
        storage?.putString(KEY, null)
        enabled = false
        locked = false
    }

    fun unlock(pin: String): Boolean {
        val saved = storage?.getString(KEY) ?: return false
        val ok = hash(saved.substringBefore(':'), pin) == saved.substringAfter(':')
        if (ok) locked = false
        return ok
    }
}

@Composable
fun LockGate() {
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (AppLock.enabled) AppLock.locked = true }
    if (AppLock.locked) {
        PinDialog(onDismiss = {}) { PinPad("Введите код") { AppLock.unlock(it) } }
    }
}

@Composable
fun PinSetupDialog(onClose: () -> Unit) {
    var first by remember { mutableStateOf<String?>(null) }
    PinDialog(onDismiss = onClose, closable = true) {
        PinPad(if (first == null) "Придумайте код" else "Повторите код") { pin ->
            when (first) {
                null -> {
                    first = pin
                    true
                }
                pin -> {
                    AppLock.set(pin)
                    onClose()
                    true
                }
                else -> false
            }
        }
    }
}

