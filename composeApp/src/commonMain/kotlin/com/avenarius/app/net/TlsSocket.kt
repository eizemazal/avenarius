package com.avenarius.app.net

/** Abstraction over a stream socket so [MobileTransport] can be unit-tested without network I/O. */
interface RawSocket {
    suspend fun connect()

    suspend fun write(bytes: ByteArray)

    /** Reads exactly [buffer].size bytes, suspending until they arrive. */
    suspend fun readFully(buffer: ByteArray)

    fun close()
}

/**
 * A blocking TLS client socket, exposed as suspend functions. The mobile Max
 * protocol runs over a raw TLS/TCP connection (not HTTP), so we need plain
 * socket I/O. Implemented per platform; both Android and desktop use the JVM's
 * built-in SSLSocket, so the actuals are tiny.
 */
expect class TlsSocket(
    host: String,
    port: Int,
) : RawSocket {
    override suspend fun connect()

    override suspend fun write(bytes: ByteArray)

    /** Reads exactly [buffer].size bytes, suspending until they arrive. */
    override suspend fun readFully(buffer: ByteArray)

    override fun close()
}
