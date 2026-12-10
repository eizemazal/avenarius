package com.avenarius.app.net

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A request got no reply in time. Deliberately NOT a CancellationException. */
class RequestTimeoutException(
    message: String,
) : RuntimeException(message)

/** Packet-level Max transport abstraction, enabling fake transports in [MaxClient] tests. */
interface PacketTransport {
    val host: String
    val events: SharedFlow<Pair<Int, JsonObject>>
    val drops: SharedFlow<Unit>
    val isConnected: Boolean

    suspend fun connect()

    fun startPing(intervalMs: Long = 30_000)

    fun disconnect()

    suspend fun request(
        opcode: Int,
        payload: JsonObject,
        timeoutMs: Long = 30_000,
    ): JsonObject

    suspend fun requestRaw(
        opcode: Int,
        ver: Int,
        flag: Int,
        payload: ByteArray,
        timeoutMs: Long = 30_000,
    ): JsonObject

    suspend fun notify(
        opcode: Int,
        payload: JsonObject,
    )
}

/**
 * The Max "mobile" transport: a raw TLS connection carrying length-prefixed,
 * MessagePack-encoded, optionally LZ4-compressed frames.
 *
 * Frame = 10-byte big-endian header + payload:
 *   [ver:u8][cmd:u16][seq:u8][opcode:u16][packedLen:u32]
 * where packedLen's top byte is a compression flag and the low 24 bits are the
 * payload length. Requests are sent uncompressed; responses may be LZ4-compressed.
 *
 * Lives in commonMain — the only platform-specific dependency is [TlsSocket].
 */
class MobileTransport(
    override val host: String = "api.oneme.ru",
    private val port: Int = 443,
    private val socket: RawSocket = TlsSocket(host, port),
) : PacketTransport {
    private companion object {
        // Packet types (the high byte of the header's cmd field).
        const val PACKET_RESPONSE = 1
        const val PACKET_ERROR = 3
    }

    // A stray throwable in a background coroutine must never crash the app, so the
    // scope swallows uncaught exceptions (each coroutine also handles its own).
    private val scope = CoroutineScope(SupervisorJob() + CoroutineExceptionHandler { _, _ -> })
    private val writeLock = Mutex()
    private val pendingLock = Mutex()

    private var seq = 0

    // Swapped (not cleared) on disconnect, so a reconnect that races the async
    // fail-all never has its fresh waiters wiped by the previous connection's teardown.
    private var pending = mutableMapOf<Int, CompletableDeferred<JsonObject>>()

    // Consecutive keep-alive pings that got no reply. Two in a row (60 s of silence
    // from a socket that is supposedly fine) means the TCP connection is half-open —
    // reads block forever, nothing throws — so we tear it down and report a drop.
    private var missedPings = 0

    // Frames read off the wire since connect(). A missed ping only counts as silence if
    // this hasn't moved either: pushes or late replies prove the socket is alive even
    // when the ping reply itself went astray, and a live socket must never be dropped.
    @Volatile private var inboundFrames = 0L
    private var inboundAtLastPing = 0L

    private var readerJob: Job? = null
    private var pingJob: Job? = null
    private var connected = false

    // Each connect() bumps this; the reader carries its own generation. When the
    // two differ the reader has been superseded (by disconnect or a reconnect) and
    // must stay silent — otherwise a stale reader unblocking after the socket was
    // re-opened would emit a spurious drop and clobber the live connection's state.
    @Volatile private var generation = 0

    /** Server-pushed frames as (opcode, payload). */
    private val _events = MutableSharedFlow<Pair<Int, JsonObject>>(extraBufferCapacity = 64)
    override val events: SharedFlow<Pair<Int, JsonObject>> = _events

    /** Emitted when the connection drops unexpectedly (not via [disconnect]). */
    private val _drops = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    override val drops: SharedFlow<Unit> = _drops

    override val isConnected: Boolean get() = connected

    override suspend fun connect() {
        if (connected) return
        socket.connect()
        seq = 0 // fresh connection -> fresh seq sequence
        missedPings = 0
        inboundFrames = 0L
        inboundAtLastPing = 0L
        connected = true
        val myGeneration = ++generation
        readerJob = scope.launch { readLoop(myGeneration) }
    }

    override fun startPing(intervalMs: Long) {
        if (pingJob != null) return
        pingJob =
            scope.launch {
                while (isActive) {
                    delay(intervalMs)
                    if (!connected) continue
                    val ok = runCatching { request(1, buildJsonObject { put("interactive", true) }, timeoutMs = intervalMs) }.isSuccess
                    val sawTraffic = inboundFrames != inboundAtLastPing
                    inboundAtLastPing = inboundFrames
                    if (ok || sawTraffic) {
                        missedPings = 0
                    } else if (++missedPings >= 2 && connected) {
                        // Half-open socket: nothing will ever arrive. Drop it so the app reconnects.
                        generation++
                        connected = false
                        readerJob?.cancel()
                        readerJob = null
                        socket.close()
                        failAllPending(RequestTimeoutException("Сервер не отвечает"))
                        _drops.emit(Unit)
                    }
                }
            }
    }

    override fun disconnect() {
        generation++ // supersede the current reader so it won't emit a drop
        connected = false
        pingJob?.cancel()
        pingJob = null
        readerJob?.cancel()
        readerJob = null
        socket.close()
        failAllPending(IllegalStateException("Соединение закрыто"))
    }

    /**
     * Registers a waiter for [mySeq] under the write lock, sends [frame], and awaits the
     * reply. The waiter is always removed afterwards — including on timeout — so a late
     * reply can't be misdelivered to whoever reuses the 8-bit seq later, and stale
     * replies don't leak into [events] as fake pushes.
     */
    private suspend fun awaitReply(
        timeoutMs: Long,
        send: suspend (mySeq: Int) -> Unit,
    ): JsonObject {
        if (!connected) error("Нет соединения с сервером")
        val deferred = CompletableDeferred<JsonObject>()
        var mySeq = 0
        writeLock.withLock {
            seq = (seq + 1) and 0xff
            mySeq = seq
            pendingLock.withLock { pending[mySeq] = deferred }
            send(mySeq)
        }
        try {
            // withTimeoutOrNull rather than withTimeout: TimeoutCancellationException IS a
            // CancellationException, which callers rightly rethrow as "we were cancelled"
            // — a server timeout must surface as an ordinary failure instead.
            return withTimeoutOrNull(timeoutMs) { deferred.await() }
                ?: throw RequestTimeoutException("Сервер не ответил")
        } finally {
            pendingLock.withLock { pending.remove(mySeq) }
        }
    }

    /** Sends a request and suspends until the reply with the same seq arrives. */
    override suspend fun request(
        opcode: Int,
        payload: JsonObject,
        timeoutMs: Long,
    ): JsonObject =
        awaitReply(timeoutMs) { mySeq ->
            socket.write(encodeFrame(ver = 11, cmd = 0, seq = mySeq, opcode = opcode, payload = payload))
        }

    /**
     * Like [request], but sends a pre-encoded payload with an explicit protocol [ver] and
     * length-flag byte. The login-code AUTH_REQUEST must mirror the official client's
     * framing (ver=10, flag 0x01, a `f0 7c`-prefixed body carrying the binary `mode`
     * attestation) — a shape [MsgPack] and the default framing can't produce.
     */
    override suspend fun requestRaw(
        opcode: Int,
        ver: Int,
        flag: Int,
        payload: ByteArray,
        timeoutMs: Long,
    ): JsonObject =
        awaitReply(timeoutMs) { mySeq ->
            socket.write(encodeRawFrame(ver = ver, seq = mySeq, opcode = opcode, flag = flag, payload = payload))
        }

    /**
     * Sends a one-way frame and does NOT wait for a reply. Used for fire-and-forget
     * telemetry (e.g. the opcode-5 LOG event) that the server doesn't meaningfully
     * answer: registering a pending waiter for it would only leak until timeout.
     * If the server does echo a reply, the read loop routes it to [events] (unconsumed).
     */
    override suspend fun notify(
        opcode: Int,
        payload: JsonObject,
    ) {
        if (!connected) return
        writeLock.withLock {
            seq = (seq + 1) and 0xff
            socket.write(encodeFrame(ver = 11, cmd = 0, seq = seq, opcode = opcode, payload = payload))
        }
    }

    private suspend fun readLoop(myGeneration: Int) {
        val header = ByteArray(10)
        while (connected && myGeneration == generation) {
            // --- read one whole frame off the wire ---
            // I/O errors here mean the socket is dead -> end the connection.
            var packetType = 0
            var frameSeq = 0
            var opcode = 0
            var compFlag = 0
            var body = ByteArray(0)
            try {
                socket.readFully(header)
                // header[1..2] is a big-endian packet-type field; the meaningful byte
                // is the high one: 0=request/push, 1=response, 2=event, 3=error.
                packetType = header[1].toInt() and 0xff
                frameSeq = header[3].toInt() and 0xff
                opcode = ((header[4].toInt() and 0xff) shl 8) or (header[5].toInt() and 0xff)
                val packed =
                    ((header[6].toInt() and 0xff) shl 24) or ((header[7].toInt() and 0xff) shl 16) or
                        ((header[8].toInt() and 0xff) shl 8) or (header[9].toInt() and 0xff)
                compFlag = packed ushr 24
                val len = packed and 0xFFFFFF
                if (len > 0) {
                    body = ByteArray(len)
                    socket.readFully(body)
                }
                inboundFrames++
            } catch (e: Throwable) {
                // A superseded reader (disconnect/reconnect bumped the generation)
                // must stay silent: the live connection owns the state now.
                if (myGeneration != generation) break
                connected = false
                failAllPending(e)
                _drops.emit(Unit) // unexpected drop -> let the app reconnect
                break
            }

            // --- decode + route ---
            // A decode failure means one bad frame, NOT a dead connection (we
            // already consumed its bytes, so the stream stays aligned) — skip it.
            try {
                val raw = if (compFlag != 0 && body.isNotEmpty()) Lz4.decompressBlock(body) else body
                val payload =
                    if (raw.isNotEmpty()) {
                        MsgPack.decode(raw) as? JsonObject ?: JsonObject(emptyMap())
                    } else {
                        JsonObject(emptyMap())
                    }

                // Only RESPONSE/ERROR frames are replies to one of our requests and
                // may be matched by seq. Pushes (request/event type) carry their OWN
                // seq that can collide with ours, so they must go straight to events.
                val isReply = packetType == PACKET_RESPONSE || packetType == PACKET_ERROR
                if (!isReply) {
                    _events.emit(opcode to payload)
                } else {
                    val waiter = pendingLock.withLock { pending.remove(frameSeq) }
                    if (waiter != null && !waiter.isCompleted) {
                        waiter.complete(payload)
                    } else {
                        _events.emit(opcode to payload)
                    }
                }
            } catch (_: Throwable) {
                // skip the unparseable frame, keep the connection alive
            }
        }
    }

    private fun failAllPending(cause: Throwable) {
        // Detach the old connection's waiters synchronously; only they get failed, so a
        // connect()+request() that follows immediately is never caught in the sweep.
        val old = pending
        pending = mutableMapOf()
        scope.launch {
            pendingLock.withLock {
                old.values.forEach { if (!it.isCompleted) it.completeExceptionally(cause) }
                old.clear()
            }
        }
    }

    private fun encodeFrame(
        ver: Int,
        cmd: Int,
        seq: Int,
        opcode: Int,
        payload: JsonObject,
    ): ByteArray {
        val body = MsgPack.encode(payload)
        val frame = ByteArray(10 + body.size)
        frame[0] = ver.toByte()
        frame[1] = (cmd ushr 8).toByte()
        frame[2] = cmd.toByte()
        frame[3] = seq.toByte()
        frame[4] = (opcode ushr 8).toByte()
        frame[5] = opcode.toByte()
        val len = body.size // requests are uncompressed -> top byte 0
        frame[6] = (len ushr 24).toByte()
        frame[7] = (len ushr 16).toByte()
        frame[8] = (len ushr 8).toByte()
        frame[9] = len.toByte()
        body.copyInto(frame, 10)
        return frame
    }

    /** Frames an already-encoded [payload] with an explicit [ver] and length-flag byte. */
    private fun encodeRawFrame(
        ver: Int,
        seq: Int,
        opcode: Int,
        flag: Int,
        payload: ByteArray,
    ): ByteArray {
        val frame = ByteArray(10 + payload.size)
        frame[0] = ver.toByte()
        frame[3] = seq.toByte()
        frame[4] = (opcode ushr 8).toByte()
        frame[5] = opcode.toByte()
        frame[6] = flag.toByte()
        frame[7] = (payload.size ushr 16).toByte()
        frame[8] = (payload.size ushr 8).toByte()
        frame[9] = payload.size.toByte()
        payload.copyInto(frame, 10)
        return frame
    }
}
