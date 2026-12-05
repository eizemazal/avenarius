package com.avenarius.app.net

import com.avenarius.app.model.IceServer
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/** iOS пока без WebRTC: движок-заглушка, звонок не начнётся. */
private class NoopCallEngine : CallEngine {
    override val events: SharedFlow<CallEngineEvent> = MutableSharedFlow()

    override suspend fun createOffer(): String = throw IllegalStateException("Звонки на iOS пока не поддерживаются")

    override suspend fun setRemoteDescription(
        type: String,
        sdp: String,
    ) {}

    override suspend fun createAnswer(): String = throw IllegalStateException("Звонки на iOS пока не поддерживаются")

    override fun addRemoteCandidate(
        candidate: String,
        sdpMid: String?,
        sdpMLineIndex: Int?,
    ) {}

    override fun setMicEnabled(enabled: Boolean) {}

    override fun setCameraEnabled(enabled: Boolean) {}

    override fun switchCamera() {}

    override fun close() {}
}

actual fun createCallEngine(
    iceServers: List<IceServer>,
    video: Boolean,
): CallEngine = NoopCallEngine()
