package com.avenarius.app

import com.avenarius.app.data.MAX_SPREADSHEET_FILE_BYTES
import com.avenarius.app.data.PlatformSpreadsheetFetcher
import com.avenarius.app.data.SpreadsheetAuthRequiredException
import com.avenarius.app.data.parseCellColumnIndex
import com.avenarius.app.data.readBoundedSpreadsheetBytes
import com.avenarius.app.ui.formatClockJvm
import com.avenarius.app.ui.formatDateJvm
import com.avenarius.app.ui.formatDayLabel
import com.avenarius.app.ui.formatListTimeLabel
import com.avenarius.app.ui.sameCalendarDay
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import java.io.ByteArrayInputStream
import java.net.InetSocketAddress
import java.util.Locale
import java.util.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopSpreadsheetAndJvmTimeTest {
    @Test
    fun parseCellColumnIndexAndBoundedStreamCoverEdgeCases() {
        assertNull(parseCellColumnIndex(""))
        assertNull(parseCellColumnIndex("42"))
        assertNull(parseCellColumnIndex("$1"))
        assertEquals(0, parseCellColumnIndex("A1"))
        assertEquals(2, parseCellColumnIndex("c15"))
        assertEquals(26, parseCellColumnIndex("AA3"))
        assertEquals(16_383, parseCellColumnIndex("XFD1"))
        assertNull(parseCellColumnIndex("ZZZZZZZZ1"))

        val exact = ByteArray(64) { (it % 10 + '0'.code).toByte() }
        assertEquals(64, readBoundedSpreadsheetBytes(ByteArrayInputStream(exact), maxBytes = 64).size)
        assertFailsWith<IllegalArgumentException> {
            readBoundedSpreadsheetBytes(ByteArrayInputStream(ByteArray(65)), maxBytes = 64)
        }
    }

    @Test
    fun platformSpreadsheetFetcherHandlesHttpStatusesHtmlAuthAndContentLengthLimit() =
        runTest {
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.createContext("/ok.csv") { ex ->
                val payload = "ФИО,Код\nСидоров,A-10\n".encodeToByteArray()
                ex.responseHeaders.add("Content-Type", "text/csv; charset=utf-8")
                ex.sendResponseHeaders(200, payload.size.toLong())
                ex.responseBody.use { it.write(payload) }
            }
            server.createContext("/unauth") { ex ->
                ex.sendResponseHeaders(401, -1)
                ex.close()
            }
            server.createContext("/forbidden") { ex ->
                ex.sendResponseHeaders(403, -1)
                ex.close()
            }
            server.createContext("/spreadsheets/d/demo/export") { ex ->
                val html = "<html><body>Sign in</body></html>".encodeToByteArray()
                ex.responseHeaders.add("Content-Type", "text/html; charset=UTF-8")
                ex.sendResponseHeaders(200, html.size.toLong())
                ex.responseBody.use { it.write(html) }
            }
            server.createContext("/err500") { ex ->
                ex.sendResponseHeaders(500, -1)
                ex.close()
            }
            server.createContext("/huge") { ex ->
                ex.responseHeaders.add("Content-Type", "application/octet-stream")
                runCatching {
                    ex.sendResponseHeaders(200, MAX_SPREADSHEET_FILE_BYTES.toLong() + 1024L)
                    ex.responseBody.close()
                }
            }
            server.start()
            val base = "http://127.0.0.1:${server.address.port}"
            try {
                val okBytes = PlatformSpreadsheetFetcher.fetchBytes("$base/ok.csv")
                assertTrue(okBytes.decodeToString().contains("Сидоров"))

                assertFailsWith<SpreadsheetAuthRequiredException> {
                    PlatformSpreadsheetFetcher.fetchBytes("$base/unauth")
                }
                assertFailsWith<SpreadsheetAuthRequiredException> {
                    PlatformSpreadsheetFetcher.fetchBytes("$base/forbidden")
                }
                assertFailsWith<SpreadsheetAuthRequiredException> {
                    PlatformSpreadsheetFetcher.fetchBytes("$base/spreadsheets/d/demo/export?format=xlsx")
                }
                assertFailsWith<IllegalStateException> {
                    PlatformSpreadsheetFetcher.fetchBytes("$base/err500")
                }
                assertFailsWith<IllegalArgumentException> {
                    PlatformSpreadsheetFetcher.fetchBytes("$base/huge")
                }
            } finally {
                server.stop(0)
            }
        }

    @Test
    fun jvmTimeScratchpadRecoversWhenClearedAndAdaptsToLocaleAndTimeZoneChanges() {
        val origLocale = Locale.getDefault()
        val origZone = TimeZone.getDefault()
        try {
            val field =
                Class
                    .forName("com.avenarius.app.ui.JvmTimeKt")
                    .getDeclaredField("scratchLocal")
                    .apply { isAccessible = true }

            @Suppress("UNCHECKED_CAST")
            val tl = field.get(null) as ThreadLocal<Any?>
            tl.set(null)

            TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
            Locale.setDefault(Locale.US)

            assertEquals("00:00", formatClockJvm(0L))
            assertEquals("01.01.1970", formatDateJvm(0L))
            assertTrue(sameCalendarDay(1_700_000_000_000L, 1_700_000_005_000L))
            assertTrue(formatListTimeLabel(0L).isNotBlank())
            assertTrue(formatDayLabel(0L).isNotBlank())

            // Change timezone while cached in ThreadLocal to trigger TimeScratch.prepare() rebuild
            TimeZone.setDefault(TimeZone.getTimeZone("GMT+03:00"))
            Locale.setDefault(Locale.forLanguageTag("ru-RU"))
            assertEquals("03:00", formatClockJvm(0L))
        } finally {
            Locale.setDefault(origLocale)
            TimeZone.setDefault(origZone)
        }
    }
}
