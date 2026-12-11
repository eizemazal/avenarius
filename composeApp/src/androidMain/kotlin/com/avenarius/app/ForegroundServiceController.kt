package com.avenarius.app

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * Shared ordered start/stop controller for foreground [Service]s.
 *
 * Stops via an [actionStop] command rather than `stopService()` directly: service
 * commands are delivered in order, so a start still in flight reaches
 * `startForeground()` before stopping (avoiding `DidNotStartInTime` crashes).
 */
internal class ForegroundServiceController(
    private val serviceClass: Class<out Service>,
    val actionStop: String,
) {
    @Volatile
    private var requested = false

    fun start(context: Context) {
        val intent = Intent(context, serviceClass)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
            requested = true
        }
    }

    fun markStopped() {
        requested = false
    }

    fun stop(context: Context) {
        if (!requested) return
        requested = false
        runCatching {
            context.startService(Intent(context, serviceClass).setAction(actionStop))
        }.onFailure {
            // Not allowed from the background — then the service isn't in the
            // foreground either (it would make us a foreground app), so plain stop is safe.
            runCatching { context.stopService(Intent(context, serviceClass)) }
        }
    }
}
