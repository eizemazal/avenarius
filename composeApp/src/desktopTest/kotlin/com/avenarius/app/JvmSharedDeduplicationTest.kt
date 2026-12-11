package com.avenarius.app

import com.avenarius.app.data.FileBackedAppStorage
import com.avenarius.app.data.SpreadsheetAuthRequiredException
import com.avenarius.app.data.formatXlsxNumericValue
import com.avenarius.app.data.isAuthenticatedGoogleDocsUrl
import com.avenarius.app.data.readValidatedSpreadsheetHttpResponse
import com.avenarius.app.net.CallAudioDevice
import com.avenarius.app.net.TlsSocket
import com.avenarius.app.net.selectCommunicationDeviceType
import kotlinx.coroutines.test.runTest
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.SocketAddress
import java.nio.file.Files
import javax.net.ssl.HandshakeCompletedListener
import javax.net.ssl.SSLSession
import javax.net.ssl.SSLSocket
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JvmSharedDeduplicationTest {
    private class TestFileBackedStorage(
        blobDir: File,
    ) : FileBackedAppStorage(blobDir) {
        private val map = mutableMapOf<String, String>()

        override fun getString(key: String): String? = map[key]

        override fun putString(
            key: String,
            value: String?,
        ) {
            if (value == null) map.remove(key) else map[key] = value
        }
    }

    private class FakeSslSocket(
        incomingBytes: ByteArray = ByteArray(0),
        private val failOnConnect: Throwable? = null,
        private val failOnHandshake: Throwable? = null,
    ) : SSLSocket() {
        private val inStream = ByteArrayInputStream(incomingBytes)
        val outStream = ByteArrayOutputStream()
        var connectedAddress: SocketAddress? = null
        var connectTimeoutUsed: Int = -1
        val timeoutHistory = mutableListOf<Int>()
        var handshakeStarted = false
        var closedCount = 0

        override fun connect(
            endpoint: SocketAddress?,
            timeout: Int,
        ) {
            failOnConnect?.let { throw it }
            connectedAddress = endpoint
            connectTimeoutUsed = timeout
        }

        override fun setSoTimeout(timeout: Int) {
            timeoutHistory += timeout
        }

        override fun startHandshake() {
            failOnHandshake?.let { throw it }
            handshakeStarted = true
        }

        override fun getInputStream(): InputStream = inStream

        override fun getOutputStream(): OutputStream = outStream

        override fun close() {
            closedCount++
        }

        override fun getSupportedCipherSuites(): Array<String> = emptyArray()

        override fun getEnabledCipherSuites(): Array<String> = emptyArray()

        override fun setEnabledCipherSuites(suites: Array<out String>?) = Unit

        override fun getSupportedProtocols(): Array<String> = emptyArray()

        override fun getEnabledProtocols(): Array<String> = emptyArray()

        override fun setEnabledProtocols(protocols: Array<out String>?) = Unit

        override fun getSession(): SSLSession = throw UnsupportedOperationException()

        override fun addHandshakeCompletedListener(listener: HandshakeCompletedListener?) = Unit

        override fun removeHandshakeCompletedListener(listener: HandshakeCompletedListener?) = Unit

        override fun setUseClientMode(mode: Boolean) = Unit

        override fun getUseClientMode(): Boolean = true

        override fun setNeedClientAuth(need: Boolean) = Unit

        override fun getNeedClientAuth(): Boolean = false

        override fun setWantClientAuth(want: Boolean) = Unit

        override fun getWantClientAuth(): Boolean = false

        override fun setEnableSessionCreation(flag: Boolean) = Unit

        override fun getEnableSessionCreation(): Boolean = true
    }

    @Test
    fun fileBackedAppStorageSupportsPrefixAndSingleBlobOperations() {
        val dir = Files.createTempDirectory("avenarius-shared-storage").toFile()
        try {
            val storage = TestFileBackedStorage(dir)
            storage.putString("k", "v")
            assertEquals("v", storage.getString("k"))

            storage.writeBlob("msg_1", "alpha")
            storage.writeBlob("msg_2", "beta12")
            storage.writeBlob("other_1", "zzz")

            assertEquals("alpha", storage.readBlob("msg_1"))
            assertEquals(5L, storage.blobSizeBytes("msg_1"))
            assertEquals(11L, storage.blobsSizeBytes("msg_"))
            assertEquals(14L, storage.blobsSizeBytes())

            storage.deleteBlobs("msg_")
            assertNull(storage.readBlob("msg_1"))
            assertNull(storage.readBlob("msg_2"))
            assertEquals("zzz", storage.readBlob("other_1"))
            assertEquals(0L, storage.blobsSizeBytes("msg_"))

            storage.deleteBlob("other_1")
            assertEquals(0L, storage.blobSizeBytes("other_1"))

            storage.writeBlob("temp", "1234")
            storage.deleteAllBlobs()
            assertEquals(0L, storage.blobsSizeBytes())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun tlsSocketConnectWriteReadCloseAndFailureCleanup() =
        runTest {
            val uninit = TlsSocket("127.0.0.1", 443) { FakeSslSocket() }
            assertFailsWith<IllegalStateException> { uninit.write(byteArrayOf(1)) }
            assertFailsWith<IllegalStateException> { uninit.readFully(ByteArray(1)) }
            uninit.close()

            val fake = FakeSslSocket(incomingBytes = byteArrayOf(10, 20, 30, 40))
            val socket = TlsSocket("example.com", 8443) { fake }
            socket.connect()
            assertEquals(TlsSocket.CONNECT_TIMEOUT_MS, fake.connectTimeoutUsed)
            assertTrue(fake.handshakeStarted)
            assertEquals(listOf(TlsSocket.HANDSHAKE_TIMEOUT_MS, 0), fake.timeoutHistory)

            socket.write(byteArrayOf(7, 8, 9))
            assertContentEquals(byteArrayOf(7, 8, 9), fake.outStream.toByteArray())

            val buf = ByteArray(4)
            socket.readFully(buf)
            assertContentEquals(byteArrayOf(10, 20, 30, 40), buf)

            socket.close()
            assertEquals(1, fake.closedCount)

            // Handshake failure closes the underlying socket and rethrows
            val failingFake = FakeSslSocket(failOnHandshake = IOException("handshake failed"))
            val failingSocket = TlsSocket("example.com", 8443) { failingFake }
            assertFailsWith<IOException> { failingSocket.connect() }
            assertEquals(1, failingFake.closedCount)
        }

    @Test
    fun callAudioDeviceSelectionPrefersSpeakerHeadsetsOrEarpiece() {
        val allDevices =
            listOf(
                CallAudioDevice.EARPIECE,
                CallAudioDevice.SPEAKER,
                CallAudioDevice.BLUETOOTH_SCO,
            )
        assertEquals(
            CallAudioDevice.SPEAKER,
            selectCommunicationDeviceType(allDevices, useSpeaker = true),
        )
        assertNull(
            selectCommunicationDeviceType(listOf(CallAudioDevice.EARPIECE), useSpeaker = true),
        )

        // Non-speaker mode prefers external headsets over earpiece
        assertEquals(
            CallAudioDevice.BLUETOOTH_SCO,
            selectCommunicationDeviceType(allDevices, useSpeaker = false),
        )
        for (headsetType in listOf(
            CallAudioDevice.BLE_HEADSET,
            CallAudioDevice.WIRED_HEADSET,
            CallAudioDevice.WIRED_HEADPHONES,
            CallAudioDevice.USB_HEADSET,
        )) {
            assertEquals(
                headsetType,
                selectCommunicationDeviceType(
                    listOf(CallAudioDevice.EARPIECE, headsetType),
                    useSpeaker = false,
                ),
            )
        }

        // Falls back to earpiece when no headset is connected
        assertEquals(
            CallAudioDevice.EARPIECE,
            selectCommunicationDeviceType(
                listOf(CallAudioDevice.SPEAKER, CallAudioDevice.EARPIECE),
                useSpeaker = false,
            ),
        )
        assertNull(
            selectCommunicationDeviceType(listOf(CallAudioDevice.SPEAKER), useSpeaker = false),
        )
    }

    @Test
    fun unsupportedAndroidAudioTypesAreIgnoredWithoutReorderingHeadsets() {
        val androidTypes = listOf(1, 999, 22, 7, 2)
        val supported = androidTypes.mapNotNull(CallAudioDevice::fromAndroidType)

        assertNull(CallAudioDevice.fromAndroidType(999))
        assertEquals(
            listOf(CallAudioDevice.EARPIECE, CallAudioDevice.USB_HEADSET, CallAudioDevice.BLUETOOTH_SCO, CallAudioDevice.SPEAKER),
            supported,
        )
        assertEquals(CallAudioDevice.USB_HEADSET, selectCommunicationDeviceType(supported, useSpeaker = false))
        assertEquals(CallAudioDevice.SPEAKER, selectCommunicationDeviceType(supported, useSpeaker = true))
    }

    @Test
    fun spreadsheetHttpValidationAndAuthenticatedDocsUrlChecks() {
        val csvBytes = "Col1,Col2\nA,B\n".encodeToByteArray()
        assertContentEquals(
            csvBytes,
            readValidatedSpreadsheetHttpResponse(
                requestUrl = "https://docs.google.com/spreadsheets/d/test/export?format=csv",
                statusCode = 200,
                finalHost = "docs.google.com",
                contentType = "text/csv",
                contentLength = csvBytes.size.toLong(),
                bodyStream = ByteArrayInputStream(csvBytes),
            ),
        )
        assertContentEquals(
            ByteArray(0),
            readValidatedSpreadsheetHttpResponse(
                requestUrl = "https://example.org/empty.csv",
                statusCode = 204,
                finalHost = "example.org",
                contentType = null,
                contentLength = -1L,
                bodyStream = null,
            ),
        )

        // Auth required conditions: 401, 403, accounts.google.com redirect, HTML export sign-in page
        for (code in listOf(401, 403)) {
            assertFailsWith<SpreadsheetAuthRequiredException> {
                readValidatedSpreadsheetHttpResponse(
                    requestUrl = "https://example.org/sheet.xlsx",
                    statusCode = code,
                    finalHost = "example.org",
                    contentType = "application/octet-stream",
                    contentLength = 0L,
                    bodyStream = null,
                )
            }
        }
        assertFailsWith<SpreadsheetAuthRequiredException> {
            readValidatedSpreadsheetHttpResponse(
                requestUrl = "https://docs.google.com/spreadsheets/d/test/export?format=xlsx",
                statusCode = 200,
                finalHost = "accounts.google.com",
                contentType = "text/html",
                contentLength = 10L,
                bodyStream = ByteArrayInputStream(ByteArray(10)),
            )
        }
        assertFailsWith<SpreadsheetAuthRequiredException> {
            readValidatedSpreadsheetHttpResponse(
                requestUrl = "https://docs.google.com/spreadsheets/d/test/export?format=xlsx",
                statusCode = 200,
                finalHost = "docs.google.com",
                contentType = "text/html; charset=utf-8",
                contentLength = 10L,
                bodyStream = ByteArrayInputStream(ByteArray(10)),
            )
        }

        // Non-2xx and oversized Content-Length
        assertFailsWith<IllegalStateException> {
            readValidatedSpreadsheetHttpResponse(
                requestUrl = "https://example.org/sheet.xlsx",
                statusCode = 502,
                finalHost = "example.org",
                contentType = null,
                contentLength = -1L,
                bodyStream = null,
            )
        }
        assertFailsWith<IllegalArgumentException> {
            readValidatedSpreadsheetHttpResponse(
                requestUrl = "https://example.org/sheet.xlsx",
                statusCode = 200,
                finalHost = "example.org",
                contentType = "application/octet-stream",
                contentLength = 2048L,
                bodyStream = ByteArrayInputStream(ByteArray(16)),
                maxBytes = 1024,
            )
        }

        // Authenticated Google Docs URL checks
        assertTrue(isAuthenticatedGoogleDocsUrl("https://docs.google.com/spreadsheets/d/sheet_1/edit"))
        assertTrue(
            isAuthenticatedGoogleDocsUrl(
                "https://docs.google.com/spreadsheets/d/sheet_1/edit",
                requireSpreadsheetPath = true,
            ),
        )
        assertTrue(
            isAuthenticatedGoogleDocsUrl(
                "https://docs.google.com/spreadsheets/u/0/d/sheet_1/htmlview",
                requireSpreadsheetPath = true,
            ),
        )
        assertFalse(
            isAuthenticatedGoogleDocsUrl(
                "https://docs.google.com/document/d/doc_1/edit",
                requireSpreadsheetPath = true,
            ),
        )
        assertFalse(isAuthenticatedGoogleDocsUrl("https://accounts.google.com/ServiceLogin?continue=https://docs.google.com"))
        assertFalse(isAuthenticatedGoogleDocsUrl("https://accounts.google.com/AccountChooser?continue=https://docs.google.com"))
        assertFalse(isAuthenticatedGoogleDocsUrl("https://docs.google.com/signin/v2/identifier"))

        // XLSX scientific numeric formatting
        assertEquals("79013992966", formatXlsxNumericValue("7.9013992966E10"))
        assertEquals("79211234560", formatXlsxNumericValue("7.921123456E10"))
        assertEquals("79119798864", formatXlsxNumericValue("79119798864"))
    }
}
