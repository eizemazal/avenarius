package com.avenarius.app.net

import com.avenarius.app.model.ChatFolder
import com.avenarius.app.model.FileAttach
import com.avenarius.app.model.MediaContent
import com.avenarius.app.model.MediaType
import com.avenarius.app.model.OutAttach
import com.avenarius.app.model.Reaction
import com.avenarius.app.model.TextSpan
import com.avenarius.app.model.previewLabel
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DemoMaxApiTest {
    private val api = DemoMaxApi(now = 1_800_000_000_000L)

    private suspend fun messages(chatId: Long) = api.fetchHistory(chatId, Long.MAX_VALUE, 500)

    private suspend fun chat(chatId: Long) = api.sync("demo").chats.first { it.id == chatId }

    @Test
    fun everyChatHasMessages() =
        runTest {
            val chats = api.sync("demo").chats
            assertTrue(chats.size >= 12)
            chats.forEach { assertTrue(messages(it.id).isNotEmpty(), "${it.title} is empty") }
            // The list shows the newest first, and each row previews its last message.
            assertEquals(chats.sortedByDescending { it.lastEventTime }, chats)
            assertTrue(chats.all { it.lastMessageText != null })
        }

    @Test
    fun mediaRequestReturnsEveryKind() =
        runTest {
            val chat = DemoFixtures.dialog(DemoFixtures.ALICE)
            val anchor = messages(chat).last().id!!
            for (type in listOf("PHOTO", "FILE", "SHARE", "AUDIO")) {
                assertTrue(api.fetchChatMedia(chat, listOf(type), anchor, 50, withAnchor = true).isNotEmpty(), type)
            }
        }

    @Test
    fun aVoteChangesTheTallyAndStays() =
        runTest {
            val chat = DemoFixtures.dialog(DemoFixtures.ALICE)
            val msg = messages(chat).first { it.poll != null }
            val poll = msg.poll!!
            val counted = assertNotNull(api.votePoll(chat, msg.id!!, poll, listOf(0)))
            assertEquals(poll.total + 1, counted.total)
            assertEquals(1, counted.answers.first { it.id == 0 }.votes)
            assertTrue(
                messages(chat)
                    .first { it.id == msg.id }
                    .poll!!
                    .answers
                    .first { it.id == 0 }
                    .mine,
            )
        }

    @Test
    fun sentStickerAndPollAreKeptInTheChat() =
        runTest {
            val chat = DemoFixtures.WORK
            val sticker = api.sendMessage(chat, "", 1, attaches = listOf(OutAttach.Sticker(DemoFixtures.STICKER_OK)))
            val poll = api.sendMessage(chat, "", 2, attaches = listOf(OutAttach.Poll("Обед?", listOf("Да", "Нет"), 0)))
            assertNotNull(sticker.stickerUrl)
            assertEquals(listOf("Да", "Нет"), poll.poll?.answers?.map { it.text })
            assertEquals(listOf(sticker.id, poll.id), messages(chat).takeLast(2).map { it.id })
        }

    @Test
    fun searchFindsDemoMessages() =
        runTest {
            assertTrue(api.searchMessages(null, "палатку").isNotEmpty())
            assertTrue(api.searchMessages(DemoFixtures.WORK, "палатку").isEmpty())
        }

    @Test
    fun settingsHaveContent() =
        runTest {
            assertEquals(3, api.getSessions().size)
            assertEquals(1, api.getBlockedPage(0).users.size)
            assertEquals(4, api.getFolders().folders.size)
        }

    @Test
    fun editingAndDeletingAPinnedReplyUpdatesHistoryAndChatPreview() =
        runTest {
            val chatId = DemoFixtures.WORK
            val original = messages(chatId).last()
            val originalId = assertNotNull(original.id)
            val spans = listOf(TextSpan("STRONG", 0, 5))
            val reply = api.sendMessage(chatId, "Draft", 1, replyToId = originalId, spans = spans)
            val replyId = assertNotNull(reply.id)
            assertEquals(originalId, reply.replyTo?.messageId)

            api.editMessage(chatId, replyId, "Final", spans = null)
            val edited = messages(chatId).last()
            assertEquals(spans, edited.spans)
            assertTrue(edited.edited)
            assertEquals("Final", edited.text)
            assertEquals(edited, api.pinMessage(chatId, replyId, notify = false)?.pinnedMessage)

            api.markUnread(chatId, original.time)
            assertTrue(chat(chatId).unreadCount > 0)
            api.markRead(chatId, replyId, reply.time)
            assertEquals(0, chat(chatId).unreadCount)

            api.deleteMessages(chatId, listOf(replyId), forAll = false)
            val row = chat(chatId)
            assertNull(row.pinnedMessage)
            assertEquals(original.previewLabel(), row.lastMessageText)
            assertEquals(original, messages(chatId).last())
        }

    @Test
    fun switchingAndClearingAReactionKeepsOnlyTheCurrentSelection() =
        runTest {
            val chatId = DemoFixtures.dialog(DemoFixtures.ALICE)
            val messageId = assertNotNull(api.sendMessage(chatId, "React to this", 1).id)
            val me = DemoFixtures.ME

            api.setReaction(chatId, messageId, "👍")
            api.setReaction(chatId, messageId, "👍")
            assertEquals(listOf(Reaction("👍", 1, mine = true)), messages(chatId).last().reactions)

            api.setReaction(chatId, messageId, "🎉")
            assertEquals(listOf(me to "🎉"), api.getReactionUsers(chatId, messageId))
            assertEquals(listOf(Reaction("🎉", 1, mine = true)), messages(chatId).last().reactions)

            api.setReaction(chatId, messageId, null)
            assertTrue(messages(chatId).last().reactions.isEmpty())
            assertTrue(api.getReactionUsers(chatId, messageId).isEmpty())
        }

    @Test
    fun removingAGroupAdminUpdatesMembershipAndRecordsServiceMessages() =
        runTest {
            val alice = DemoFixtures.ALICE
            val member = DemoFixtures.BORIS
            val chatId = api.createGroup("Planning", listOf(alice, alice), photoToken = null)
            assertEquals(setOf(DemoFixtures.ME, alice), api.getChatMembers(chatId).map { it.id }.toSet())

            api.addMembers(chatId, listOf(alice, member))
            api.addMembers(chatId, listOf(member))
            api.setAdmin(chatId, member, admin = true)
            val edited =
                assertNotNull(
                    api.editChat(chatId, "Launch", "Schedule", photoToken = null, options = mapOf("ALL_CAN_PIN_MESSAGE" to true)),
                )
            assertEquals("Launch", edited.title)
            assertEquals("Schedule", edited.description)
            assertEquals(3, edited.participantsCount)
            assertTrue(edited.allCanPin)
            assertTrue(member in edited.adminIds)

            api.removeMember(chatId, member)
            val updated =
                assertNotNull(
                    api.editChat(chatId, null, "", photoToken = null, options = mapOf("ALL_CAN_PIN_MESSAGE" to false)),
                )
            assertEquals("Launch", updated.title)
            assertNull(updated.description)
            assertEquals(2, updated.participantsCount)
            assertFalse(updated.allCanPin)
            assertFalse(member in updated.adminIds)
            assertFalse(member in updated.memberIds)
            assertEquals(listOf("new", "add", "remove"), messages(chatId).map { it.service?.event })

            assertNotEquals(edited.link, api.revokeChatLink(chatId)?.link)
            api.leaveGroup(chatId)
            assertFalse(api.sync("demo").chats.any { it.id == chatId })
            assertTrue(messages(chatId).isEmpty())
        }

    @Test
    fun uploadedAttachmentsKeepTheirDisplayMetadataInHistory() =
        runTest {
            val chatId = DemoFixtures.WORK
            val content =
                object : MediaContent {
                    override val size = -1L
                    override val previewModel = "content://demo/media"

                    override fun openChannel(): ByteReadChannel = error("Demo uploads should use metadata only")
                }
            val photo = api.uploadPhoto(content, "photo.jpg", "image/jpeg")
            val video = api.uploadVideo(content, "clip.mp4", "video/mp4")
            val note = api.uploadVideoNote(content, durationSeconds = 4)
            val voice = api.uploadVoice(content, durationSeconds = 6)
            val file = api.uploadFile(content, "notes.txt", "text/plain")
            val sent = api.sendMessage(chatId, "", 1, attaches = listOf(photo, video, note, voice, file, OutAttach.File(-1)))

            val saved = messages(chatId).last()
            assertEquals(sent, saved)
            assertEquals(listOf(MediaType.PHOTO, MediaType.VIDEO, MediaType.VIDEO), saved.media.map { it.type })
            assertEquals(listOf(content.previewModel, content.previewModel), saved.media.take(2).map { it.url })
            assertTrue(saved.media.last().isVideoNote)
            assertEquals(4, saved.media.last().durationSec)
            val recording = assertNotNull(saved.voice)
            assertEquals(6, recording.durationSeconds)
            assertTrue(recording.waveform.isNotEmpty())
            assertEquals(listOf(FileAttach(file.fileId, "notes.txt", 0)), saved.files)
        }

    @Test
    fun contactEditsAndBlockingAreReflectedInSync() =
        runTest {
            val peer = 900L
            assertNull(api.renameContact(peer, "Missing", null))
            val added = api.addContact(peer, "Alex", "Rivera")
            assertEquals("Alex Rivera", added.name)
            assertEquals(added, api.sync("demo").contactsList.single { it.id == peer })

            assertEquals("Alex", api.renameContact(peer, "Alex", null)?.name)
            assertEquals("Alex", api.fetchContactName(peer))
            api.removeContact(peer)
            assertFalse(api.sync("demo").contactsList.any { it.id == peer })
            assertTrue(assertNotNull(api.sync("demo").peers[peer]).notContact)

            api.setBlocked(peer, true)
            assertTrue(assertNotNull(api.fetchUser(peer)).blocked)
            assertTrue(api.getBlockedPage(0).users.any { it.id == peer && it.blocked })
            api.setBlocked(peer, false)
            assertFalse(assertNotNull(api.fetchUser(peer)).blocked)
            assertFalse(api.getBlockedPage(0).users.any { it.id == peer })
        }

    @Test
    fun updatingFavoritesReordersPinsAndClearsRemovedPins() =
        runTest {
            val all = api.getFolders().folders.single { it.isAll }
            val work = DemoFixtures.WORK
            val alice = DemoFixtures.dialog(DemoFixtures.ALICE)
            val folder = ChatFolder("custom", "Project", include = listOf(work))

            api.saveFolder(folder)
            api.saveFolder(folder.copy(title = "Launch"))
            val otherFolders = api.getFolders().folders.filterNot { it.isAll || it.id == folder.id }
            api.reorderFolders(listOf(all.id, folder.id) + otherFolders.map { it.id })
            val updated = api.getFolders()
            assertEquals(listOf(all.id, folder.id), updated.order?.take(2))
            assertEquals("Launch", updated.folders.single { it.id == folder.id }.title)

            api.saveFolder(all.copy(favorites = listOf(work, alice)))
            val first = api.sync("demo").chats.associate { it.id to it.favIndex }
            assertEquals(2L, first[work])
            assertEquals(1L, first[alice])

            api.saveFolder(all.copy(favorites = listOf(alice)))
            val second = api.sync("demo").chats.associate { it.id to it.favIndex }
            assertEquals(0L, second[work])
            assertEquals(1L, second[alice])

            api.deleteFolder(folder.id)
            assertFalse(api.getFolders().folders.any { it.id == folder.id })
        }
}
