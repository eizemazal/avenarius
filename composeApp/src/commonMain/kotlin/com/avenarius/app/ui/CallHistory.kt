package com.avenarius.app.ui

import androidx.compose.runtime.*
import com.avenarius.app.data.AppStorage
import com.avenarius.app.model.*

data class CallEntry(val time: Long, val peerId: Long, val incoming: Boolean, val missed: Boolean, val name: String)

/** Local call log: the last 50 calls seen by the app UI. */
object CallHistory {
    private var storage: AppStorage? = null
    var items by mutableStateOf(listOf<CallEntry>())
        private set

    fun attach(s: AppStorage) {
        storage = s
        items = s.getString("call_log").orEmpty().lines().mapNotNull { line ->
            val p = line.split("\t", limit = 5)
            if (p.size < 5) return@mapNotNull null
            CallEntry(p[0].toLongOrNull() ?: 0, p[1].toLongOrNull() ?: 0, p[2] == "true", p[3] == "true", p[4])
        }
    }

    fun add(e: CallEntry) {
        items = (listOf(e) + items).take(50)
        storage?.putString("call_log", items.joinToString("\n") { "${it.time}\t${it.peerId}\t${it.incoming}\t${it.missed}\t${it.name}" })
    }
}

@Composable
fun CallRecorder(call: CallState?) {
    var last by remember { mutableStateOf<CallState?>(null) }
    LaunchedEffect(call?.conversationId, call?.connectedAtMs) {
        val old = last
        if (old != null && old.peerId != call?.peerId) {
            val incoming = old.direction == CallDirection.INCOMING
            CallHistory.add(
                CallEntry(nowMillis(), old.peerId, incoming, incoming && old.connectedAtMs == null, old.peerName ?: "Контакт"),
            )
        }
        last = call
    }
}
