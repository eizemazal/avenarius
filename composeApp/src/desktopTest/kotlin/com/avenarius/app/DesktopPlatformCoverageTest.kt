package com.avenarius.app

import coil3.disk.DiskCache
import com.avenarius.app.data.blobFilesSize
import com.avenarius.app.data.deleteAllBlobFiles
import com.avenarius.app.data.deleteBlobFile
import com.avenarius.app.data.readBlobFile
import com.avenarius.app.data.writeBlobFile
import com.avenarius.app.model.IceServer
import com.avenarius.app.net.Presence
import com.avenarius.app.net.createCallEngine
import com.avenarius.app.net.createHttpClient
import com.avenarius.app.net.deviceProfile
import com.avenarius.app.net.sha256
import com.avenarius.app.ui.ImageDiskCache
import com.avenarius.app.ui.clearImageCacheOnDisk
import com.avenarius.app.ui.formatClock
import com.avenarius.app.ui.formatDate
import com.avenarius.app.ui.formatDay
import com.avenarius.app.ui.formatListTime
import com.avenarius.app.ui.imageCacheDirectory
import com.avenarius.app.ui.imageCacheSizeOnDisk
import com.avenarius.app.ui.lastSeenText
import com.avenarius.app.ui.nowMillis
import com.avenarius.app.ui.sameDay
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.File
import java.nio.file.Files
import java.util.Calendar
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopPlatformCoverageTest {
    @Test
    fun desktopStoragePersistsReloadsAndManagesBlobs() {
        val tempDir = Files.createTempDirectory("avenarius-storage-test").toFile()
        try {
            val storage = DesktopStorage(tempDir)
            assertNull(storage.getString("missing"))
            storage.putString("token", "secret-123")
            storage.putString("theme", "dark")
            assertEquals("secret-123", storage.getString("token"))

            // Reload from disk in a second instance to exercise init { props.load(...) }
            val reloaded = DesktopStorage(tempDir)
            assertEquals("secret-123", reloaded.getString("token"))
            assertEquals("dark", reloaded.getString("theme"))

            // Null removes key
            reloaded.putString("token", null)
            assertNull(reloaded.getString("token"))

            // Blob operations through DesktopStorage + BlobFiles
            assertNull(reloaded.readBlob("chat_1"))
            assertEquals(0L, reloaded.blobsSizeBytes())

            reloaded.writeBlob("chat_1", "first")
            assertEquals("first", reloaded.readBlob("chat_1"))
            assertTrue(reloaded.blobsSizeBytes() > 0L)

            // Overwrite existing file (exercises Windows rename fallback)
            reloaded.writeBlob("chat_1", "second-longer")
            assertEquals("second-longer", reloaded.readBlob("chat_1"))

            // Path traversal characters are sanitized safely inside blobDir
            reloaded.writeBlob("../evil/name:1", "safe")
            assertEquals("safe", reloaded.readBlob("../evil/name:1"))

            reloaded.deleteBlob("chat_1")
            assertNull(reloaded.readBlob("chat_1"))

            reloaded.deleteAllBlobs()
            assertEquals(0L, reloaded.blobsSizeBytes())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun blobFilesEdgeCases() {
        val tempDir = Files.createTempDirectory("avenarius-blobs-edge").toFile()
        try {
            // Directory with same sanitized name is not treated as a readable file
            File(tempDir, "dir_entry").mkdirs()
            assertNull(readBlobFile(tempDir, "dir_entry"))

            writeBlobFile(tempDir, "a.json", "hello")
            assertEquals(5L, blobFilesSize(tempDir))
            deleteBlobFile(tempDir, "a.json")
            assertEquals(0L, blobFilesSize(tempDir))
            deleteAllBlobFiles(tempDir)
            assertEquals(0L, blobFilesSize(tempDir))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun timeFormattingAndSameDayCoverAllBranches() {
        val now = nowMillis()
        assertTrue(now > 0L)
        assertTrue(sameDay(now, now))

        val clock = formatClock(now)
        assertEquals(5, clock.length)
        assertTrue(clock.contains(':'))

        val date = formatDate(now)
        assertEquals(10, date.length)

        // Today
        assertEquals("Сегодня", formatDay(now))
        assertEquals(clock, formatListTime(now))

        // Yesterday
        val yesterdayCal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
        val yesterdayMs = yesterdayCal.timeInMillis
        assertFalse(sameDay(now, yesterdayMs))
        assertEquals("Вчера", formatDay(yesterdayMs))
        assertEquals("Вчера", formatListTime(yesterdayMs))

        // Another day in the same year (pick Jan 2 if today is >= Jan 5, else Dec 28)
        val todayCal = Calendar.getInstance()
        val sameYearCal =
            Calendar.getInstance().apply {
                if (todayCal.get(Calendar.DAY_OF_YEAR) > 5) {
                    set(Calendar.MONTH, Calendar.JANUARY)
                    set(Calendar.DAY_OF_MONTH, 2)
                } else {
                    set(Calendar.MONTH, Calendar.DECEMBER)
                    set(Calendar.DAY_OF_MONTH, 28)
                }
            }
        val sameYearDay = formatDay(sameYearCal.timeInMillis)
        assertTrue(sameYearDay.isNotBlank() && sameYearDay != "Сегодня" && sameYearDay != "Вчера")
        val sameYearList = formatListTime(sameYearCal.timeInMillis)
        assertEquals(5, sameYearList.length)

        // Previous year
        val prevYearCal = Calendar.getInstance().apply { add(Calendar.YEAR, -2) }
        assertFalse(sameDay(now, prevYearCal.timeInMillis))
        val prevYearDay = formatDay(prevYearCal.timeInMillis)
        assertTrue(prevYearDay.contains(prevYearCal.get(Calendar.YEAR).toString()))
        val prevYearList = formatListTime(prevYearCal.timeInMillis)
        assertEquals(8, prevYearList.length)

        // lastSeenText branches using real JVM Calendar helpers
        assertEquals("в сети", lastSeenText(Presence(1L, online = true), now))
        assertEquals("был(а) недавно", lastSeenText(Presence(1L, online = false, status = 2), now))
        assertEquals("был(а) давно", lastSeenText(Presence(1L, online = false, status = 3), now))
        assertNull(lastSeenText(Presence(1L, online = false, seen = 0L), now))
        assertTrue(lastSeenText(Presence(1L, online = false, seen = now / 1000), now)!!.startsWith("был(а) в сети в "))
        assertTrue(
            lastSeenText(Presence(1L, online = false, seen = (now - 86_400_000L) / 1000), now)!!
                .startsWith("был(а) в сети вчера в "),
        )
        assertTrue(
            lastSeenText(Presence(1L, online = false, seen = prevYearCal.timeInMillis / 1000), now)!!
                .startsWith("был(а) в сети "),
        )
    }

    @Test
    fun imageDiskCacheWithAndWithoutCoilInstance() {
        val dirPath = imageCacheDirectory()
        assertNotNull(dirPath)

        // Fallback branch when instance == null
        ImageDiskCache.instance = null
        assertTrue(ImageDiskCache.sizeBytes >= 0L)
        ImageDiskCache.clear()
        clearImageCacheOnDisk()
        assertEquals(0L, imageCacheSizeOnDisk())

        // With a real temporary Coil DiskCache instance
        val tempCacheDir = Files.createTempDirectory("coil-disk-cache-test").toFile()
        try {
            val diskCache =
                DiskCache
                    .Builder()
                    .directory(tempCacheDir.toOkioPath())
                    .fileSystem(FileSystem.SYSTEM)
                    .maxSizeBytes(1024 * 1024)
                    .build()
            ImageDiskCache.instance = diskCache
            assertEquals(0L, ImageDiskCache.sizeBytes)
            ImageDiskCache.clear()
            diskCache.shutdown()
        } finally {
            ImageDiskCache.instance = null
            tempCacheDir.deleteRecursively()
        }
    }

    @Test
    fun desktopPlatformHelpersDeviceProfileCallEngineHttpClientAndSha256() =
        runTest {
            // Cover multiple hash buckets in DeviceProfile.jvm.kt
            val profiles = (1..20).map { id -> deviceProfile("device-$id").copy() }
            assertTrue(profiles.all { it.osVersion.startsWith("Android ") && it.screen.contains("dpi") })
            assertEquals(deviceProfile("stable-id"), deviceProfile("stable-id"))

            // NoopCallEngine on desktop
            val engine = createCallEngine(listOf(IceServer(listOf("stun:example.com:3478"))), video = true)
            assertEquals("", engine.createOffer())
            engine.setRemoteDescription("offer", "v=0")
            assertEquals("", engine.createAnswer())
            engine.addRemoteCandidate("cand", "0", 0)
            engine.setMicEnabled(false)
            engine.setCameraEnabled(true)
            engine.switchCamera()
            engine.close()

            // Ktor CIO HttpClient factory
            val client = createHttpClient()
            client.close()

            // SHA-256
            val digest = sha256("abc".encodeToByteArray())
            assertEquals(32, digest.size)

            // Desktop file:// spreadsheet fetcher
            val tempCsv = Files.createTempFile("avenarius-sheet-", ".csv").toFile()
            try {
                tempCsv.writeText("ФИО,Логин\nКомаров,LVS16\n")
                val fetched =
                    com.avenarius.app.data.PlatformSpreadsheetFetcher
                        .fetchBytes(tempCsv.toURI().toString())
                val parsed =
                    com.avenarius.app.data
                        .parseSpreadsheetBytes(fetched)
                assertEquals("LVS16", parsed.single().rows[1][1])
            } finally {
                tempCsv.delete()
            }
        }
}
