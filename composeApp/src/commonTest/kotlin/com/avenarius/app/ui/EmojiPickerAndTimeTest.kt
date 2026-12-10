package com.avenarius.app.ui

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.avenarius.app.data.InMemoryStorage
import com.avenarius.app.data.Prefs
import com.avenarius.app.model.Chat
import com.avenarius.app.model.Message
import com.avenarius.app.net.DemoMaxApi
import com.avenarius.app.ui.components.EmojiCategories
import com.avenarius.app.ui.components.MAX_RECENT_EMOJIS
import com.avenarius.app.ui.components.deletePreviousEmojiOrChar
import com.avenarius.app.ui.components.insertEmojiAtSelection
import com.avenarius.app.ui.components.jumboEmojiCount
import com.avenarius.app.ui.components.recordRecentEmoji
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import java.util.Locale
import java.util.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class EmojiPickerAndTimeTest {
    private val testDispatcher = UnconfinedTestDispatcher()

    @BeforeTest
    fun setUp() {
        ensureBuildFingerprint()
        Dispatchers.setMain(testDispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun emojiInsertionAndClusterDeletionHandleComplexUnicode() {
        assertTrue(EmojiCategories.all { it.emojis.isNotEmpty() })

        // Insert at start, middle, end, and replacing a selection
        var v = TextFieldValue("Привет мир", TextRange(6))
        v = insertEmojiAtSelection(v, " 🔥")
        assertEquals("Привет 🔥 мир", v.text)
        assertEquals(TextRange(9), v.selection)

        // Replace selected "мир" with rocket emoji
        v = insertEmojiAtSelection(v.copy(selection = TextRange(10, 13)), "🚀")
        assertEquals("Привет 🔥 🚀", v.text)

        // Delete active selection
        val withSel = TextFieldValue("АБВГД", TextRange(1, 4))
        assertEquals(TextFieldValue("АД", TextRange(1)), deletePreviousEmojiOrChar(withSel))

        // Delete at empty / cursor 0 is a no-op
        assertEquals(TextFieldValue(""), deletePreviousEmojiOrChar(TextFieldValue("")))
        assertEquals(TextFieldValue("А", TextRange(0)), deletePreviousEmojiOrChar(TextFieldValue("А", TextRange(0))))

        // Surrogate pair ("😀"), variation selector ("❤️"), skin tone ("👋🏽"), keycap ("1️⃣"), flag ("🇷🇺"), ZWJ ("❤️‍🔥")
        val samples = listOf("😀", "❤️", "👋🏽", "1️⃣", "🇷🇺", "❤️‍🔥", "😮‍💨")
        for (cluster in samples) {
            val field = TextFieldValue("A$cluster", TextRange(1 + cluster.length))
            val after = deletePreviousEmojiOrChar(field)
            assertEquals("A", after.text, "Failed to delete full cluster: $cluster")
            assertEquals(TextRange(1), after.selection)
        }
    }

    @Test
    fun jumboEmojiDetectionAndRecentMruList() {
        assertEquals(0, jumboEmojiCount(""))
        assertEquals(0, jumboEmojiCount("   "))
        assertEquals(0, jumboEmojiCount("Привет 😀"))
        assertEquals(0, jumboEmojiCount("😀 Привет"))
        assertEquals(1, jumboEmojiCount("❤️"))
        assertEquals(1, jumboEmojiCount("❤️‍🔥"))
        assertEquals(1, jumboEmojiCount("🇷🇺"))
        assertEquals(2, jumboEmojiCount("🔥 👍"))
        assertEquals(3, jumboEmojiCount("😂🎉🚀"))
        assertEquals(3, jumboEmojiCount("🇷🇺 🇺🇸 👋🏽"))
        assertEquals(0, jumboEmojiCount("😀😃😄😁"))

        // MRU ordering, deduplication, blank ignore, and max cap
        var recent = emptyList<String>()
        assertEquals(emptyList(), recordRecentEmoji(recent, "   "))
        recent = recordRecentEmoji(recent, "🔥")
        recent = recordRecentEmoji(recent, "👍")
        recent = recordRecentEmoji(recent, "🔥")
        assertEquals(listOf("🔥", "👍"), recent)

        for (i in 1..30) {
            recent = recordRecentEmoji(recent, "e$i")
        }
        assertEquals(MAX_RECENT_EMOJIS, recent.size)
        assertEquals("e30", recent.first())
    }

    @Test
    fun prefsAndViewModelPersistRecentEmojis() {
        val storage = InMemoryStorage()
        val prefs = Prefs(storage)
        assertEquals(emptyList(), prefs.recentEmojis)
        prefs.recentEmojis = listOf("🔥", "❤️")
        assertEquals(listOf("🔥", "❤️"), prefs.recentEmojis)
        prefs.recentEmojis = emptyList()
        assertEquals(emptyList(), prefs.recentEmojis)

        prefs.token = "demo"
        val api = DemoMaxApi()
        val vm = AppViewModel(prefs = prefs, realClient = api, voiceSendRetryDelayMs = 0L, ioDispatcher = testDispatcher)
        vm.recordEmojiUsed("🎉")
        vm.recordEmojiUsed("🎉") // no-op when already first
        assertEquals(
            "🎉",
            vm.state.value.recentEmojis
                .first(),
        )
        assertEquals(listOf("🎉"), prefs.recentEmojis)

        val chat =
            vm.state.value.chats
                .firstOrNull() ?: Chat(1L, "Тест", null, 1L)
        vm.openChat(chat)
        val msg =
            vm.state.value.messages
                .firstOrNull() ?: Message("1", null, chat.id, 2L, "hi", 1L)
        vm.toggleReaction(msg, "🚀")
        assertEquals(
            "🚀",
            vm.state.value.recentEmojis
                .first(),
        )
    }

    @Test
    fun jvmTimeThreadLocalHandlesLocaleAndTimezoneChanges() {
        val origLocale = Locale.getDefault()
        val origZone = TimeZone.getDefault()
        try {
            val now = nowMillis()
            assertTrue(sameDay(now, now))
            assertFalse(sameDay(now, now - 3 * 86_400_000L))
            assertEquals("Сегодня", formatDay(now))
            assertEquals("Вчера", formatDay(now - 86_400_000L))
            assertEquals("Вчера", formatListTime(now - 86_400_000L))
            assertTrue(formatListTime(now).contains(":"))
            assertTrue(formatDay(now - 400L * 86_400_000L).isNotBlank())
            assertTrue(formatListTime(now - 400L * 86_400_000L).contains("."))

            Locale.setDefault(Locale.US)
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
            assertEquals("00:00", formatClock(0L))
            assertEquals("01.01.1970", formatDate(0L))
        } finally {
            Locale.setDefault(origLocale)
            TimeZone.setDefault(origZone)
        }
    }
}
