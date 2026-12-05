@file:OptIn(ExperimentalForeignApi::class)

package com.avenarius.app.net

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.allocArrayOf
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.NSData
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionStreamTask
import platform.Foundation.create
import platform.posix.memcpy
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private fun ByteArray.toNSData(): NSData =
    memScoped {
        NSData.create(bytes = allocArrayOf(this@toNSData), length = this@toNSData.size.toULong())
    }

/**
 * TLS over NSURLSession's stream task: system trust store, system TLS stack.
 * The connection is opened lazily, so a connection failure surfaces on the first read or write.
 */
actual class TlsSocket actual constructor(
    private val host: String,
    private val port: Int,
) {
    private var task: NSURLSessionStreamTask? = null

    actual suspend fun connect() {
        close()
        val t = NSURLSession.sharedSession.streamTaskWithHostName(host, port.toLong())
        t.startSecureConnection()
        t.resume()
        task = t
    }

    actual suspend fun write(bytes: ByteArray) {
        val t = task ?: error("socket not connected")
        if (bytes.isEmpty()) return
        val data = bytes.toNSData()
        suspendCancellableCoroutine<Unit> { cont ->
            cont.invokeOnCancellation { t.cancel() }
            t.writeData(data, 20.0) { err ->
                if (err != null) {
                    cont.resumeWithException(IllegalStateException(err.localizedDescription))
                } else {
                    cont.resume(Unit)
                }
            }
        }
    }

    actual suspend fun readFully(buffer: ByteArray) {
        val t = task ?: error("socket not connected")
        if (buffer.isEmpty()) return
        val size = buffer.size.toULong()
        val data =
            suspendCancellableCoroutine<NSData> { cont ->
                cont.invokeOnCancellation { t.cancel() }
                t.readDataOfMinLength(size, size, 0.0) { d, _, err ->
                    when {
                        err != null -> cont.resumeWithException(IllegalStateException(err.localizedDescription))
                        d == null || d.length < size -> cont.resumeWithException(IllegalStateException("connection closed"))
                        else -> cont.resume(d)
                    }
                }
            }
        buffer.usePinned { memcpy(it.addressOf(0), data.bytes, size) }
    }

    actual fun close() {
        task?.cancel()
        task = null
    }
}
