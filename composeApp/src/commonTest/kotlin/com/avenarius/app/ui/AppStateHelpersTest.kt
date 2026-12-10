package com.avenarius.app.ui

import com.avenarius.app.data.SheetTab
import com.avenarius.app.data.SpreadsheetSnapshot
import com.avenarius.app.model.Chat
import com.avenarius.app.model.Message
import com.avenarius.app.model.UserInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class AppStateHelpersTest {
    private fun chat(
        id: Long,
        time: Long,
    ) = Chat(id = id, title = "Chat $id", lastMessageText = null, lastEventTime = time)

    private fun message(
        id: Long,
        time: Long,
        chatId: Long = 1,
    ) = Message(id = id.toString(), cid = id, chatId = chatId, senderId = id + 20, text = "Message $id", time = time)

    @Test
    fun chatUpdatesMatchStableSortingForOrderedAndRestoredSnapshots() {
        val ordered = listOf(chat(1, 100), chat(2, 60), chat(3, 60), chat(4, 20))
        val restored = listOf(ordered[2], ordered[3], ordered[0], ordered[1])

        for (original in listOf(ordered, restored, emptyList())) {
            for (index in 0..original.size) {
                for (time in listOf(120L, 100L, 60L, 45L, 20L, 0L)) {
                    val replacement = original.getOrNull(index)?.copy(lastEventTime = time) ?: chat(5, time)
                    val expected = original.toMutableList()
                    if (index == original.size) expected.add(replacement) else expected[index] = replacement
                    assertEquals(expected.sortedByDescending(Chat::lastEventTime), original.withChatAt(index, replacement))
                }
            }
        }
        assertSame(ordered, ordered.withChatAt(2, ordered[2]))
        val renamed = ordered[2].copy(title = "Renamed")
        assertEquals(listOf(ordered[0], ordered[1], renamed, ordered[3]), ordered.withChatAt(2, renamed))
    }

    @Test
    fun messageMergeSortsBothInputsAndKeepsTheFirstCopyOfEachId() {
        val first = listOf(message(1, 30), message(2, 10), message(2, 25), message(3, 20))
        val second = listOf(message(4, 40), message(3, 1), message(5, 20), message(6, 5), message(6, 8))

        assertEquals((first + second).sortedBy(Message::time), mergeMessagesByTime(first, second))
        assertEquals((first + second).distinctBy(Message::id).sortedBy(Message::time), mergeDistinctMessages(first, second, Message::id))
        assertEquals(first.sortedBy(Message::time), mergeMessagesByTime(first, emptyList()))
        assertEquals(second.sortedBy(Message::time), mergeMessagesByTime(emptyList(), second))
        assertEquals(emptyList(), mergeMessagesByTime(emptyList(), emptyList()))
    }

    @Test
    fun chatPreviewTracksNewestMessageAndFallsBackOnDeletion() {
        val latest = message(3, 100)
        val previous = message(2, 80)
        val other = chat(2, 90)
        val current = chat(1, 70).withLastMessage(latest)
        val chats = listOf(current, other)

        assertEquals(latest.text, current.lastMessageText)
        assertEquals(latest.senderId, current.lastSenderId)
        assertSame(current, current.withLastMessage(previous))
        val metadataOnly = current.withLastMessage(message(4, 105).copy(text = ""))
        assertEquals(latest.text, metadataOnly.lastMessageText)
        assertEquals(105L, metadataOnly.lastMessageTime)
        assertSame(chats, chats.withLastMessage(previous))
        assertEquals(chats, chats.reversed().withLastMessage(message(4, 200, chatId = 99)))
        assertEquals(chats, chats.withoutMessage(previous, listOf(latest)))

        val afterDeletion = chats.withoutMessage(latest, listOf(previous))
        assertEquals(listOf(2L, 1L), afterDeletion.map(Chat::id))
        val fallback = afterDeletion.last()
        assertEquals(previous.text, fallback.lastMessageText)
        assertEquals(previous.senderId, fallback.lastSenderId)
        assertEquals(previous.time, fallback.lastMessageTime)
        assertEquals(previous.time, fallback.lastEventTime)

        val withLaterEvent = current.copy(lastEventTime = 120)
        val blank = previous.copy(text = "")
        val blankFallback = listOf(withLaterEvent).withoutMessage(latest, listOf(blank)).single()
        assertEquals(null, blankFallback.lastMessageText)
        assertEquals(120L, blankFallback.lastEventTime)
        val emptyFallback = listOf(current).withoutMessage(latest, emptyList()).single()
        assertEquals(null, emptyFallback.lastMessageText)
        assertEquals(0L, emptyFallback.lastSenderId)
        assertEquals(0L, emptyFallback.lastMessageTime)
        assertEquals(latest.time, emptyFallback.lastEventTime)
    }

    @Test
    fun readMarksNeverMoveBackwardsAndPendingRemovalOnlyTouchesItsChat() {
        val readMarks = mapOf(1L to 30L, 2L to 10L)
        assertSame(readMarks, readMarks.plusMark(1, 29))
        assertSame(readMarks, readMarks.plusMark(2, 10))
        assertEquals(mapOf(1L to 30L, 2L to 20L, 3L to 5L), readMarks.plusMarks(mapOf(1L to 12L, 2L to 20L, 3L to 5L)))

        val first = message(1, 1)
        val second = message(2, 2)
        val other = message(1, 3, chatId = 2)
        val pending = emptyMap<Long, List<Message>>().plusPending(1, first).plusPending(1, second).plusPending(2, other)
        assertSame(pending, pending.minusPending(3, 1))
        assertSame(pending, pending.minusPending(1, 99))
        val afterFirst = pending.minusPending(1, 1)
        assertEquals(mapOf(1L to listOf(second), 2L to listOf(other)), afterFirst)
        assertEquals(mapOf(2L to listOf(other)), afterFirst.minusPending(1, 2))
    }

    @Test
    fun unchangedMappingReusesTheListAndChangesPreserveAllPositions() {
        val items = listOf("one", "two", "three", "four")
        assertSame(items, items.mapIfAnyChanged { it })
        assertSame(items, items.mapIfAnyChanged { String(it.toCharArray()) })
        val replacements = mapOf("two" to "TWO", "four" to "FOUR")
        assertEquals(listOf("one", "TWO", "three", "FOUR"), items.mapIfAnyChanged { replacements[it] ?: it })
    }

    @Test
    fun contactRenameOnlyRetitlesTheMatchingDialog() {
        val myId = 10L
        val peerId = 20L
        val group = chat(myId xor peerId, 100)
        val dialog = group.copy(isDialog = true)
        val saved = chat(0, 100).copy(isDialog = true)

        assertEquals(dialog.copy(title = "New name"), dialog.retitleIfDialogWith(myId, peerId, "New name"))
        assertSame(dialog, dialog.retitleIfDialogWith(null, peerId, "New name"))
        assertSame(dialog, dialog.retitleIfDialogWith(myId, 99, "New name"))
        assertSame(group, group.retitleIfDialogWith(myId, peerId, "New name"))
        assertSame(saved, saved.retitleIfDialogWith(myId, myId, "New name"))
    }

    @Test
    fun districtResolutionUsesEveryKnownUserSourceAndExcludesTheAccount() {
        val sheet =
            SpreadsheetSnapshot(
                sourceUrl = "test://districts",
                fetchedAt = 0,
                sheets =
                    listOf(
                        SheetTab(
                            "Координаторы",
                            listOf(listOf("Район", "ФИО", "Телефон")) +
                                (1L..5L).map { listOf("Район $it", "Координатор $it", "+7999000000$it") },
                        ),
                    ),
            )
        val users = (1L..5L).associateWith { UserInfo(it, "User $it", phone = "+7999000000$it") }
        val contacts = listOf(users.getValue(1), users.getValue(5))
        val members = mapOf(2L to users.getValue(2), 5L to users.getValue(5))
        val memberList = listOf(users.getValue(3), users.getValue(5))

        assertEquals(emptyMap(), resolveKnownUserDistricts(null, 5, contacts, members, memberList, null))
        val expected = (1L..4L).associateWith { "Район $it" }
        assertEquals(expected, resolveKnownUserDistricts(sheet, 5, contacts, members, memberList, users.getValue(4)))
        assertEquals(expected - 4L, resolveKnownUserDistricts(sheet, 5, contacts, members, memberList, users.getValue(5)))
    }
}
