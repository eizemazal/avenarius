package com.avenarius.app.net

import kotlin.concurrent.Volatile

object GhostMode {
    @Volatile
    var enabled: Boolean = true
        set(value) {
            field = value
            onChange?.invoke(value)
        }

    /** Вызывается при каждом переключении (Prefs сохраняет значение). */
    var onChange: ((Boolean) -> Unit)? = null
}
