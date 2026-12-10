package com.avenarius.app.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import com.avenarius.app.model.Chat
import com.avenarius.app.model.FileAttach
import com.avenarius.app.model.LinkPreview
import com.avenarius.app.model.MediaAttach
import com.avenarius.app.model.MediaType
import com.avenarius.app.model.Message
import com.avenarius.app.model.MessageStatus
import com.avenarius.app.model.PendingAttach
import com.avenarius.app.model.PickedKind
import com.avenarius.app.model.PickedMedia
import com.avenarius.app.model.Reaction
import com.avenarius.app.model.ReplyInfo
import com.avenarius.app.model.ServiceEvent
import com.avenarius.app.model.UploadState
import com.avenarius.app.model.UserInfo
import com.avenarius.app.model.VoiceAttach
import com.avenarius.app.ui.screens.ChatScreen
import com.avenarius.app.ui.screens.MediaViewerOverlay
import com.avenarius.app.ui.theme.Accent
import com.avenarius.app.ui.theme.AvenariusTheme
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ChatScreensUiTest {
    @BeforeTest
    fun setUp() = ensureBuildFingerprint()

    @Test
    fun chatScreenServiceEventsAttachmentsMenusAndMediaViewer(): Unit =
        runSupportedComposeUiTest {
            fun SemanticsNodeInteraction.clickAndSettle() {
                performClick()
                repeat(6) { mainClock.advanceTimeBy(100) }
            }

            val noopUri =
                object : UriHandler {
                    override fun openUri(uri: String) = Unit
                }
            val contacts = mapOf(200L to "Алиса", 300L to "Борис")
            val dialogChat =
                Chat(
                    id = 100L xor 200L,
                    title = "Алиса",
                    lastMessageText = "Привет",
                    lastEventTime = 10L,
                    isDialog = true,
                )
            val readOnlyChannel =
                Chat(
                    id = 700L,
                    title = "Канал",
                    lastMessageText = null,
                    lastEventTime = 10L,
                    isDialog = false,
                    isChannel = true,
                    canWrite = false,
                )
            val groupChat =
                Chat(
                    id = 800L,
                    title = "Группа",
                    lastMessageText = null,
                    lastEventTime = 10L,
                    isDialog = false,
                    participantsCount = 5,
                )

            val serviceEvents =
                listOf(
                    ServiceEvent("new", 100L),
                    ServiceEvent("add", 200L, userIds = listOf(300L)),
                    ServiceEvent("remove", 200L, userIds = emptyList()),
                    ServiceEvent("join", 300L),
                    ServiceEvent("leave", 300L),
                    ServiceEvent("title", 200L, title = "Новое имя"),
                    ServiceEvent("icon", 200L),
                    ServiceEvent("pin", 200L),
                    ServiceEvent("unpin", 200L),
                    ServiceEvent("hello", 300L),
                    ServiceEvent("joinByLink", 300L),
                    ServiceEvent("call", 200L, message = "Аудиозвонок завершён"),
                    ServiceEvent("custom", 200L),
                ).mapIndexed { idx, ev ->
                    Message(
                        id = "srv-$idx",
                        cid = null,
                        chatId = 800L,
                        senderId = ev.actorId,
                        text = "",
                        time = 1_000L + idx,
                        service = ev,
                    )
                }

            val interactiveMessages =
                listOf(
                    Message(
                        id = "m-pending",
                        cid = 999L,
                        chatId = 800L,
                        senderId = 100L,
                        text = "Не отправлено фото",
                        time = 2_300L,
                        pending =
                            listOf(
                                PendingAttach(null, PickedKind.FILE, UploadState.FAILED, 0f),
                                PendingAttach(null, PickedKind.PHOTO, UploadState.DONE, 1f),
                                PendingAttach(null, PickedKind.VIDEO, UploadState.UPLOADING, 0.5f),
                            ),
                    ),
                    Message(
                        id = "m-mine",
                        cid = 1000L,
                        chatId = 800L,
                        senderId = 100L,
                        text = "Моё сообщение для редактирования",
                        time = 2_400L,
                        status = MessageStatus.READ,
                    ),
                )

            val mediaAndVoiceMessages =
                listOf(
                    Message(
                        id = "m-in-1",
                        cid = null,
                        chatId = 800L,
                        senderId = 200L,
                        text = "Входящее сообщение с превью",
                        time = 2_000L,
                        replyTo = ReplyInfo(senderId = 100L, text = "Исходная цитата"),
                        forwardedFrom = 300L,
                        reactions = listOf(Reaction("❤️", 2, mine = true), Reaction("👍", 1, mine = false)),
                        linkPreview = LinkPreview("https://example.org", "Заголовок сайта", "Описание страницы", null),
                        files =
                            listOf(
                                FileAttach(1L, "small.txt", 500L),
                                FileAttach(2L, "archive.zip", 25_000L),
                                FileAttach(3L, "movie.mkv", 3_500_000L),
                            ),
                        voice = VoiceAttach(audioId = 10L, durationSeconds = 42, waveform = listOf(0.2f, 0.8f, 0.5f)),
                    ),
                    Message(
                        id = "m-media",
                        cid = null,
                        chatId = 800L,
                        senderId = 200L,
                        text = "",
                        time = 2_100L,
                        media =
                            listOf(
                                MediaAttach(MediaType.PHOTO, "test://p.jpg", 400, 300),
                                MediaAttach(MediaType.VIDEO, "test://v.jpg", 0, 0, videoId = 9L, durationSec = 3665),
                            ),
                    ),
                    Message(
                        id = "m-vnote",
                        cid = null,
                        chatId = 800L,
                        senderId = 200L,
                        text = "",
                        time = 2_200L,
                        media = listOf(MediaAttach(MediaType.VIDEO, "test://vn.jpg", 200, 200, isVideoNote = true)),
                    ),
                )

            var activeChat by mutableStateOf<Chat?>(readOnlyChannel)
            var activeMessages by mutableStateOf<List<Message>>(emptyList())
            var currentError by mutableStateOf<String?>("Тестовая ошибка")
            var replyingTo by mutableStateOf<Message?>(null)
            var readingMsgId by mutableStateOf<String?>(null)
            var staged by mutableStateOf<List<PickedMedia>>(emptyList())
            var viewer by mutableStateOf<MediaViewer?>(null)

            val sentTexts = mutableListOf<String>()
            val editedTexts = mutableListOf<Pair<String?, String>>()
            val deletedIds = mutableListOf<Pair<String?, Boolean>>()
            val reacted = mutableListOf<String>()
            var retried = 0
            var discarded = 0
            var callsStarted = 0
            var chatDeleted = 0
            var groupLeft = 0
            var viewerDownloaded = 0
            var viewerForwarded = 0
            var viewerShared = 0

            mainClock.autoAdvance = false
            setContent {
                CompositionLocalProvider(LocalUriHandler provides noopUri) {
                    AvenariusTheme(dark = true, accent = Accent.TEAL, uiScale = 1f, fontScale = 1f) {
                        val v = viewer
                        if (v != null) {
                            MediaViewerOverlay(
                                viewer = v,
                                canForward = true,
                                onDownload = { viewerDownloaded++ },
                                onForward = { viewerForwarded++ },
                                onShare = { viewerShared++ },
                                onGalleryPage = {},
                                onClose = { viewer = null },
                            )
                        } else {
                            ChatScreen(
                                chat = activeChat,
                                messages = activeMessages,
                                myId = 100L,
                                contacts = contacts,
                                senderAvatars = emptyMap(),
                                unreadAtOpen = 2,
                                busy = false,
                                error = currentError,
                                onDismissError = { currentError = null },
                                loadingOlder = false,
                                replyingTo = replyingTo,
                                sendingAttachment = false,
                                stagedMedia = staged,
                                initialDraft = "",
                                typingText = null,
                                onlineUsers = setOf(200L),
                                presence = emptyMap(),
                                onLoadOlder = {},
                                onBack = {},
                                onStartCall = { _, _ -> callsStarted++ },
                                onToggleMute = {},
                                onDraftChange = {},
                                onSend = { text, _ -> sentTexts += text },
                                onSendMedia = { _, caption -> sentTexts += "media:$caption" },
                                onStagedConsumed = { staged = emptyList() },
                                onMediaClick = { _, _ -> },
                                onOpenUser = {},
                                onReact = { _, e -> reacted += e },
                                onReply = { replyingTo = it },
                                onForward = {},
                                onEditMessage = { m, t -> editedTexts += m.id to t },
                                onDeleteMany = { messages, all -> deletedIds += messages.map { it.id to all } },
                                onRetrySend = { retried++ },
                                onDiscardSend = { discarded++ },
                                onLinkClick = { false },
                                onSendVoice = {},
                                onSendVideoNote = {},
                                onVoiceClick = {},
                                onVoiceSeek = {},
                                playingVoice = PlayingVoice("m-in-1", progress = 0.5f, paused = false),
                                onVideoNoteClick = {},
                                playingVideoNote = PlayingVideoNote("m-vnote", url = "invalid uri with spaces"),
                                onFileClick = { _, _ -> },
                                downloadedFiles = setOf(1L),
                                downloadingFiles = mapOf(2L to 0.45f),
                                onCancelReply = { replyingTo = null },
                                onDeleteChat = { chatDeleted++ },
                                onLeaveGroup = { groupLeft++ },
                                onOpenGroup = {},
                                readMarks = mapOf(200L to 3_000L),
                                readingMessageId = readingMsgId,
                                readMarksLoading = false,
                                onShowReadBy = { readingMsgId = it.id },
                                onCloseReadBy = { readingMsgId = null },
                                readerInfo = { UserInfo(it, contacts[it] ?: "Участник $it") },
                            )
                        }
                    }
                }
            }
            mainClock.advanceTimeBy(60)

            // 1. Read-only channel + dismissible error banner
            onNodeWithText("Отключить уведомления").assertIsDisplayed()
            onNodeWithText("Тестовая ошибка").assertIsDisplayed()
            onNodeWithContentDescription("Закрыть ошибку").clickAndSettle()
            assertEquals(null, currentError)

            // 2. Dialog header, call buttons, delete chat menu
            activeChat = dialogChat
            mainClock.advanceTimeBy(60)
            onNodeWithText("в сети").assertIsDisplayed()
            onNodeWithContentDescription("Аудиозвонок").clickAndSettle()
            onNodeWithContentDescription("Видеозвонок").clickAndSettle()
            assertEquals(2, callsStarted)
            onNodeWithContentDescription("Меню").clickAndSettle()
            onNodeWithText("Удалить чат").clickAndSettle()
            onNodeWithText("Удалить чат?").assertIsDisplayed()
            onNodeWithText("Удалить").clickAndSettle()
            assertEquals(1, chatDeleted)

            // 3. Group service events
            activeChat = groupChat
            activeMessages = serviceEvents
            mainClock.advanceTimeBy(60)
            onNodeWithText("5 участников").assertIsDisplayed()
            onNodeWithContentDescription("Меню").clickAndSettle()
            onNodeWithText("Выйти из группы").clickAndSettle()
            onNodeWithText("Выйти").clickAndSettle()
            assertEquals(1, groupLeft)

            // 4. Group interactive messages (pending actions, context menu, edit, reply, read-by, delete)
            mainClock.advanceTimeBy(350)
            activeMessages = interactiveMessages
            mainClock.advanceTimeBy(350)
            onNodeWithText("Повторить отправку").clickAndSettle()
            onNodeWithText("Отменить").clickAndSettle()
            assertEquals(1, retried)
            assertEquals(1, discarded)
            activeMessages = interactiveMessages.drop(1)
            mainClock.advanceTimeBy(350)

            // Tap own message -> context menu -> expand reactions -> react
            onNodeWithText("Моё сообщение для редактирования").clickAndSettle()
            onNodeWithContentDescription("Больше реакций").performSemanticsAction(SemanticsActions.OnClick)
            mainClock.advanceTimeBy(400)
            onNodeWithText("🔥").performSemanticsAction(SemanticsActions.OnClick)
            mainClock.advanceTimeBy(350)
            assertEquals(listOf("🔥"), reacted)

            // Who read sheet
            onNodeWithText("Моё сообщение для редактирования").clickAndSettle()
            onNodeWithText("Кто прочитал (1)").clickAndSettle()
            onNodeWithText("Прочитали 1 из 5").assertIsDisplayed()
            readingMsgId = null
            mainClock.advanceTimeBy(60)

            // Edit message flow
            onNodeWithText("Моё сообщение для редактирования").clickAndSettle()
            onNodeWithText("Изменить").clickAndSettle()
            onNodeWithText("Редактирование").assertIsDisplayed()
            onNodeWithContentDescription("Сохранить").clickAndSettle()
            assertEquals<List<Pair<String?, String>>>(listOf("m-mine" to "Моё сообщение для редактирования"), editedTexts)

            // Reply banner & cancel
            onNodeWithText("Моё сообщение для редактирования").clickAndSettle()
            onNodeWithText("Ответить").clickAndSettle()
            onNodeWithContentDescription("Отменить").clickAndSettle()

            // Delete for everyone
            onNodeWithText("Моё сообщение для редактирования").clickAndSettle()
            onNodeWithText("Удалить").clickAndSettle()
            onNodeWithText("Удалить у всех").clickAndSettle()
            assertEquals<List<Pair<String?, Boolean>>>(listOf("m-mine" to true), deletedIds)

            // Staged media & composer send + Emoji Picker panel & jumbo emoji
            staged =
                listOf(
                    dummyPicked("a.jpg", PickedKind.PHOTO),
                    dummyPicked("b.mp4", PickedKind.VIDEO),
                    dummyPicked("c.pdf", PickedKind.FILE),
                )
            mainClock.advanceTimeBy(60)
            onNodeWithContentDescription("Отправить").clickAndSettle()
            assertTrue(sentTexts.any { it.startsWith("media:") })

            // Open Emoji Picker, switch categories, pick emojis, backspace, toggle keyboard, send jumbo emoji
            onNodeWithContentDescription("Эмодзи").clickAndSettle()
            onNodeWithContentDescription("Смайлы").clickAndSettle()
            onNodeWithText("😃").clickAndSettle()
            onNodeWithContentDescription("Жесты").clickAndSettle()
            onNodeWithText("👌").clickAndSettle()
            onNodeWithContentDescription("Стереть").clickAndSettle()
            onNodeWithContentDescription("Сердца").clickAndSettle()
            onNodeWithContentDescription("Природа").clickAndSettle()
            onNodeWithContentDescription("Еда").clickAndSettle()
            onNodeWithContentDescription("Объекты").clickAndSettle()
            onNodeWithContentDescription("Недавние").clickAndSettle()
            onNodeWithContentDescription("Клавиатура").clickAndSettle()
            onNodeWithContentDescription("Отправить").clickAndSettle()
            assertTrue(sentTexts.contains("😃"))
            val ts = nowMillis()
            activeMessages =
                listOf(
                    Message(id = "m-jumbo-1", cid = 71L, chatId = 700L, senderId = 100L, text = "🔥", time = ts),
                    Message(id = "m-jumbo-2", cid = 72L, chatId = 700L, senderId = 200L, text = "😃 👌", time = ts + 1_000L),
                )
            mainClock.advanceTimeBy(100)
            onNodeWithText("🔥").assertIsDisplayed()
            onNodeWithText("😃 👌").assertIsDisplayed()

            // 5. Media, voice, file, link preview, video-note bubbles
            activeMessages = mediaAndVoiceMessages.take(1)
            mainClock.advanceTimeBy(200)
            onNodeWithText("Входящее сообщение с превью").assertIsDisplayed()
            activeMessages = mediaAndVoiceMessages.drop(1)
            mainClock.advanceTimeBy(200)
            activeMessages = emptyList()
            mainClock.advanceTimeBy(100)

            // 6. MediaViewerOverlay (Image + actions menu + Video + Loading)
            viewer = MediaViewer.Image("test://full.jpg", source = interactiveMessages.last())
            mainClock.advanceTimeBy(200)
            onNodeWithContentDescription("Действия").clickAndSettle()
            onNodeWithText("Сохранить").clickAndSettle()
            onNodeWithContentDescription("Действия").clickAndSettle()
            onNodeWithText("Переслать").clickAndSettle()
            onNodeWithContentDescription("Действия").clickAndSettle()
            onNodeWithText("Поделиться").clickAndSettle()
            assertEquals(1, viewerDownloaded)
            assertEquals(1, viewerForwarded)
            assertEquals(1, viewerShared)

            viewer = MediaViewer.Video("invalid uri with spaces")
            mainClock.advanceTimeBy(200)
            onNodeWithText("Видео открыто во внешнем плеере").assertIsDisplayed()

            viewer = MediaViewer.Loading
            mainClock.advanceTimeByFrame()
            viewer = null
            mainClock.advanceTimeByFrame()
            mainClock.autoAdvance = true
        }
}
