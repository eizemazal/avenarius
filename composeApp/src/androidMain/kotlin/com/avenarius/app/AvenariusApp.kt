package com.avenarius.app

import android.app.Application
import android.content.Context
import com.avenarius.app.data.Prefs
import com.avenarius.app.data.RatePrompt
import com.avenarius.app.net.CallSession
import com.avenarius.app.net.MaxClient
import com.avenarius.app.ui.clearMediaTempFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * App-scoped singletons shared by the UI (MainActivity/AppViewModel) and the
 * background [ConnectionService]. The single [client] is what lets the connection
 * survive when the Activity is gone — the service keeps the process alive and the
 * client's coroutines (reader + ping) keep running.
 *
 * The volatile flags are written by the Activity and read by the service to decide
 * whether a given incoming message should raise a notification.
 */
object Session {
    lateinit var client: MaxClient
        private set
    lateinit var prefs: Prefs
        private set

    /**
     * The call orchestrator, app-scoped for the same reason as [client]: an inbound
     * call must ring (via [ConnectionService]) even when no Activity is alive.
     */
    lateinit var callSession: CallSession
        private set

    /** Application context, for work needing one outside an Activity (e.g. downloads). */
    lateinit var appContext: Context
        private set

    val appContextOrNull: Context?
        get() = if (::appContext.isInitialized) appContext else null

    @Volatile var appInForeground: Boolean = false

    @Volatile var openChatId: Long? = null

    @Volatile var contacts: Map<Long, String> = emptyMap()

    /** chatId -> (title, isDialog), so notifications can show the chat + sender. */
    @Volatile var chatInfo: Map<Long, ChatBrief> = emptyMap()

    fun init(context: Context) {
        if (::client.isInitialized) return
        appContext = context.applicationContext
        prefs = Prefs(AndroidStorage(context.applicationContext))
        client = MaxClient()
        callSession = CallSession(client, System::currentTimeMillis)
        CallTonePlayer.attach(appContext, callSession)
    }
}

data class ChatBrief(
    val title: String,
    val isDialog: Boolean,
    val muted: Boolean = false,
)

class AvenariusApp : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        Session.init(this)
        rememberCrashes()
        // Copies of shared-in content and camera captures live in the cache dir.
        // Run off the main thread so cold startup never blocks on directory I/O.
        appScope.launch { clearMediaTempFiles(this@AvenariusApp) }
    }

    /**
     * Notes the time of a crash so the rating card isn't offered in the days after one.
     * commit(), not apply(): the process is about to die, so the write must land now.
     * Same preferences file as [AndroidStorage], so [RatePrompt] reads it back.
     */
    private fun rememberCrashes() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                getSharedPreferences("avenarius", MODE_PRIVATE)
                    .edit()
                    .putString(RatePrompt.KEY_LAST_PROBLEM, System.currentTimeMillis().toString())
                    .commit()
            }
            previous?.uncaughtException(thread, error)
        }
    }
}
