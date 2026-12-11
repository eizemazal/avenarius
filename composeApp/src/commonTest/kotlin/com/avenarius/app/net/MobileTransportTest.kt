package com.avenarius.app.net

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.EOFException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private class ScriptedRawSocket : RawSocket {
    private val inboundChunks = Channel<ByteArray>(Channel.UNLIMITED)
    private var currentChunk = ByteArray(0)
    private var chunkPos = 0
    private val writeMutex = Mutex()

    val writtenFrames = Channel<ByteArray>(Channel.UNLIMITED)
    var connectCount = 0
    var closeCount = 0

    @Volatile var closed = false

    var onWrite: (suspend (ByteArray) -> Unit)? = null

    override suspend fun connect() {
        closed = false
        connectCount++
    }

    override suspend fun write(bytes: ByteArray) {
        val copy = bytes.copyOf()
        writtenFrames.send(copy)
        writeMutex.withLock {
            onWrite?.invoke(copy)
        }
    }

    override suspend fun readFully(buffer: ByteArray) {
        var offset = 0
        while (offset < buffer.size) {
            if (chunkPos >= currentChunk.size) {
                currentChunk = inboundChunks.receive()
                if (currentChunk.isEmpty()) throw EOFException("socket EOF")
                chunkPos = 0
            }
            val n = minOf(buffer.size - offset, currentChunk.size - chunkPos)
            currentChunk.copyInto(buffer, offset, chunkPos, chunkPos + n)
            chunkPos += n
            offset += n
        }
    }

    fun enqueueInbound(frame: ByteArray) {
        inboundChunks.trySend(frame)
    }

    fun triggerEof() {
        inboundChunks.trySend(ByteArray(0))
    }

    override fun close() {
        closed = true
        closeCount++
        inboundChunks.trySend(ByteArray(0))
    }
}

private fun serverFrame(
    packetType: Int,
    seq: Int,
    opcode: Int,
    body: ByteArray,
    compFlag: Int = 0,
): ByteArray {
    val frame = ByteArray(10 + body.size)
    frame[0] = 11
    frame[1] = packetType.toByte()
    frame[2] = 0
    frame[3] = seq.toByte()
    frame[4] = (opcode ushr 8).toByte()
    frame[5] = opcode.toByte()
    frame[6] = compFlag.toByte()
    frame[7] = (body.size ushr 16).toByte()
    frame[8] = (body.size ushr 8).toByte()
    frame[9] = body.size.toByte()
    body.copyInto(frame, 10)
    return frame
}

private fun lz4LiteralBlock(raw: ByteArray): ByteArray =
    if (raw.size < 15) {
        byteArrayOf((raw.size shl 4).toByte()) + raw
    } else {
        val out = ArrayList<Byte>(raw.size + 8)
        out.add(0xf0.toByte())
        var rem = raw.size - 15
        while (rem >= 255) {
            out.add(255.toByte())
            rem -= 255
        }
        out.add(rem.toByte())
        raw.forEach { out.add(it) }
        out.toByteArray()
    }

class MobileTransportTest {
    @Test
    fun requestResponseRawNotifyPushesAndLz4Frames() =
        runBlocking {
            val socket = ScriptedRawSocket()
            val transport = MobileTransport(host = "test.max.local", port = 443, socket = socket)
            assertEquals("test.max.local", transport.host)
            assertFalse(transport.isConnected)

            // Disconnected guards
            assertFailsWith<IllegalStateException> {
                transport.request(6, buildJsonObject {})
            }
            transport.notify(5, buildJsonObject {}) // no-op when disconnected

            transport.connect()
            transport.connect() // idempotent second call
            assertEquals(1, socket.connectCount)
            assertTrue(transport.isConnected)

            val receivedEvents = Channel<Pair<Int, JsonObject>>(Channel.UNLIMITED)
            val collector =
                launch(start = CoroutineStart.UNDISPATCHED) {
                    transport.events.collect { receivedEvents.send(it) }
                }

            // 1) Normal request -> LZ4-compressed response
            socket.onWrite = { written ->
                val seq = written[3].toInt() and 0xff
                val opcode = ((written[4].toInt() and 0xff) shl 8) or (written[5].toInt() and 0xff)
                when (opcode) {
                    6 -> {
                        // Also inject a server push with the SAME seq=1 first — must go to events, not steal our waiter!
                        val pushBody = MsgPack.encode(buildJsonObject { put("push", "hello") })
                        socket.enqueueInbound(serverFrame(packetType = 0, seq = seq, opcode = 128, body = pushBody))
                        // Inject a malformed LZ4 frame (compFlag=1, truncated match) -> skipped without killing connection
                        socket.enqueueInbound(serverFrame(packetType = 0, seq = 99, opcode = 128, body = byteArrayOf(0x1f), compFlag = 1))
                        // Now send compressed response
                        val replyBytes = MsgPack.encode(buildJsonObject { put("ok", "yes") })
                        socket.enqueueInbound(
                            serverFrame(packetType = 1, seq = seq, opcode = opcode, body = lz4LiteralBlock(replyBytes), compFlag = 1),
                        )
                    }
                    17 -> {
                        // requestRaw -> PACKET_ERROR (3) reply with non-object JsonElement (primitive -> empty JsonObject)
                        val primBytes = MsgPack.encode(JsonPrimitive(42) as JsonElement)
                        socket.enqueueInbound(serverFrame(packetType = 3, seq = seq, opcode = opcode, body = primBytes))
                    }
                    50 -> {
                        // Empty body response
                        socket.enqueueInbound(serverFrame(packetType = 1, seq = seq, opcode = opcode, body = ByteArray(0)))
                    }
                    5 -> {
                        // Echo to a notify() (no waiter registered for seq) -> routed to events
                        val echoBytes = MsgPack.encode(buildJsonObject { put("logged", true) })
                        socket.enqueueInbound(serverFrame(packetType = 1, seq = seq, opcode = opcode, body = echoBytes))
                    }
                }
            }

            val r1 = withTimeout(5_000) { transport.request(6, buildJsonObject { put("hello", 1) }) }
            assertEquals("yes", r1["ok"]?.jsonPrimitive?.content)

            val push = withTimeout(5_000) { receivedEvents.receive() }
            assertEquals(128, push.first)
            assertEquals("hello", push.second["push"]?.jsonPrimitive?.content)

            val rRaw = withTimeout(5_000) { transport.requestRaw(17, ver = 10, flag = 1, payload = byteArrayOf(1, 2, 3)) }
            assertEquals(emptyMap(), rRaw)

            val rEmpty = withTimeout(5_000) { transport.request(50, buildJsonObject {}) }
            assertEquals(emptyMap(), rEmpty)

            transport.notify(5, buildJsonObject { put("ev", 1) })
            val notifyEcho = withTimeout(5_000) { receivedEvents.receive() }
            assertEquals(5, notifyEcho.first)

            transport.disconnect()
            assertFalse(transport.isConnected)
            collector.cancel()
        }

    @Test
    fun requestTimeoutAndUnexpectedDropFailWaiters() =
        runBlocking {
            val socket = ScriptedRawSocket()
            val transport = MobileTransport(socket = socket)
            transport.connect()

            // 1) Request timeout when server doesn't answer
            assertFailsWith<RequestTimeoutException> {
                transport.request(99, buildJsonObject {}, timeoutMs = 40)
            }

            // 2) Unexpected EOF fails in-flight request AND emits drops
            val dropReceived = CompletableDeferred<Unit>()
            val dropJob =
                launch(start = CoroutineStart.UNDISPATCHED) {
                    transport.drops.first()
                    dropReceived.complete(Unit)
                }

            socket.onWrite = {
                socket.triggerEof()
            }
            assertFailsWith<EOFException> {
                transport.request(19, buildJsonObject {}, timeoutMs = 5_000)
            }
            withTimeout(5_000) { dropReceived.await() }
            assertFalse(transport.isConnected)
            dropJob.cancel()
        }

    @Test
    fun startPingHandlesSuccessTrafficRescueAndHalfOpenDrop() =
        runBlocking {
            val socket = ScriptedRawSocket()
            val transport = MobileTransport(socket = socket)
            transport.connect()

            val dropSignal = CompletableDeferred<Unit>()
            val dropJob =
                launch(start = CoroutineStart.UNDISPATCHED) {
                    transport.drops.first()
                    dropSignal.complete(Unit)
                }

            var pingAttempt = 0
            socket.onWrite = { written ->
                val seq = written[3].toInt() and 0xff
                val opcode = ((written[4].toInt() and 0xff) shl 8) or (written[5].toInt() and 0xff)
                if (opcode == 1) {
                    pingAttempt++
                    when (pingAttempt) {
                        1 -> {
                            // First ping succeeds
                            val body = MsgPack.encode(buildJsonObject { put("pong", true) })
                            socket.enqueueInbound(serverFrame(packetType = 1, seq = seq, opcode = 1, body = body))
                        }
                        2 -> {
                            // Second ping gets no reply, BUT an inbound push arrives -> socket stays alive!
                            val push = MsgPack.encode(buildJsonObject { put("alive", 1) })
                            socket.enqueueInbound(serverFrame(packetType = 2, seq = 77, opcode = 132, body = push))
                        }
                        else -> {
                            // Pings 3 and 4 get complete silence -> 2 missed pings -> half-open drop!
                        }
                    }
                }
            }

            transport.startPing(intervalMs = 25)
            transport.startPing(intervalMs = 25) // second call is no-op while pingJob != null

            withTimeout(5_000) { dropSignal.await() }
            assertFalse(transport.isConnected)
            assertTrue(pingAttempt >= 4)

            // Wait briefly so the ping loop also executes one iteration while disconnected (`if (!connected) continue`)
            delay(35)
            transport.disconnect()
            dropJob.cancel()
        }
}
