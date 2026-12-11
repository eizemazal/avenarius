package com.avenarius.app.net

import com.avenarius.app.model.CallKind
import com.avenarius.app.model.MaxLink
import com.avenarius.app.model.MediaContent
import com.avenarius.app.model.MediaType
import com.avenarius.app.model.MessageStatus
import com.avenarius.app.model.OutAttach
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpTimeout
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class FakePacketTransport(
    override val host: String = "api.oneme.ru",
) : PacketTransport {
    override val events = MutableSharedFlow<Pair<Int, JsonObject>>(extraBufferCapacity = 64)

    override val drops = MutableSharedFlow<Unit>(extraBufferCapacity = 8)

    override var isConnected: Boolean = false
    var pingStarted = false
    val requests = mutableListOf<Pair<Int, JsonObject>>()
    val rawRequests = mutableListOf<Triple<Int, Int, ByteArray>>()
    val notifications = mutableListOf<Pair<Int, JsonObject>>()

    var handler: suspend (Int, JsonObject) -> JsonObject = { _, _ -> buildJsonObject {} }
    var rawHandler: suspend (Int, Int, Int, ByteArray) -> JsonObject = { _, _, _, _ -> buildJsonObject {} }

    override suspend fun connect() {
        isConnected = true
    }

    override fun startPing(intervalMs: Long) {
        pingStarted = true
    }

    override fun disconnect() {
        isConnected = false
    }

    override suspend fun request(
        opcode: Int,
        payload: JsonObject,
        timeoutMs: Long,
    ): JsonObject {
        requests += opcode to payload
        return handler(opcode, payload)
    }

    override suspend fun requestRaw(
        opcode: Int,
        ver: Int,
        flag: Int,
        payload: ByteArray,
        timeoutMs: Long,
    ): JsonObject {
        rawRequests += Triple(opcode, ver, payload)
        return rawHandler(opcode, ver, flag, payload)
    }

    override suspend fun notify(
        opcode: Int,
        payload: JsonObject,
    ) {
        notifications += opcode to payload
    }
}

private fun memContent(
    bytes: ByteArray,
    declaredSize: Long = bytes.size.toLong(),
): MediaContent =
    object : MediaContent {
        override val size: Long = declaredSize
        override val previewModel: Any? = null

        override fun openChannel(): ByteReadChannel = ByteReadChannel(bytes)
    }

class MaxClientFullTest {
    @Test
    fun createsConferenceInviteAndJoinsUsingTheLinkToken(): Unit =
        runBlocking {
            val transport = FakePacketTransport()
            val client = MaxClient(transport = transport)
            transport.handler = { op, _ ->
                when (op) {
                    76 -> buildJsonObject { put("conversationId", "room") }
                    84 -> buildJsonObject { put("joinLink", "https://max.ru/joincall/room-token") }
                    166 ->
                        buildJsonObject {
                            put("conversationId", "room")
                            put("internalParams", """{"id":{"internal":117},"endpoint":"wss://sfu.example/ws2"}""")
                        }
                    else -> error("Unexpected opcode $op")
                }
            }

            val invite = client.createGroupCall()
            assertEquals(MaxLink.JoinCall("room-token"), invite)
            val setup = client.joinGroupCall(invite)
            assertEquals("room", setup.conversationId)
            assertEquals(117L, setup.internalId)
            assertEquals("wss://sfu.example/ws2", setup.wsEndpoint)
            assertEquals(listOf(76, 84, 166), transport.requests.map { it.first })
            assertEquals(JsonPrimitive("room"), transport.requests[1].second["conversationId"])
            assertEquals(JsonPrimitive("room-token"), transport.requests[2].second["joinLink"])
            assertEquals(JsonPrimitive(false), transport.requests[2].second["isVideo"])
        }

    @Test
    fun connectHandshakeStartAuthCheckCodeRegisterCheckPasswordAndAuthFailures(): Unit =
        runBlocking {
            val transport = FakePacketTransport()
            val client = MaxClient(transport = transport)
            assertFalse(client.isConnected)
            assertNull(client.recoveryUrl)

            // 1) startAuth BEFORE connect (no callsSeed -> plain JSON request)
            transport.handler = { op, _ ->
                when (op) {
                    17 -> buildJsonObject { put("token", "tmp-plain") } // default codeLength = 6
                    else -> buildJsonObject {}
                }
            }
            assertEquals(6, client.startAuth("+79990001122"))

            // 2) connect() performs handshake, captures callsSeed + recovery-url, starts ping
            transport.handler = { op, _ ->
                when (op) {
                    6 ->
                        buildJsonObject {
                            put("callsSeed", 987654321L)
                            put("recovery-url", "https://max.ru/recover")
                        }
                    else -> buildJsonObject {}
                }
            }
            client.connect("dev-123", "mt-456")
            client.connect("dev-123", "mt-456") // idempotent while connected
            assertTrue(client.isConnected)
            assertTrue(transport.pingStarted)
            assertEquals("https://max.ru/recover", client.recoveryUrl)

            // 3) startAuth AFTER connect uses requestRaw with AuthAttest mode
            transport.rawHandler = { _, ver, flag, _ ->
                assertEquals(10, ver)
                assertEquals(1, flag)
                buildJsonObject {
                    put("token", "tmp-auth")
                    put("codeLength", 5)
                }
            }
            assertEquals(5, client.startAuth("+79990001122"))

            // startAuth refusal (no token)
            transport.rawHandler = { _, _, _, _ ->
                buildJsonObject { put("error", "login.flood") }
            }
            assertFailsWith<IllegalStateException> { client.startAuth("+79990001122") }

            // checkCode without authToken (cleared by failed startAuth) throws
            assertFailsWith<IllegalStateException> { client.checkCode("12345") }

            // Restore valid authToken
            transport.rawHandler = { _, _, _, _ -> buildJsonObject { put("token", "tmp-auth") } }
            client.startAuth("+79990001122")

            // 4) checkCode branches: Success, NeedPassword (object & string), NeedRegister (+ presetAvatars), PasswordRequiredNotSet, Error
            transport.handler = { _, _ ->
                buildJsonObject {
                    putJsonObject("tokenAttrs") {
                        putJsonObject("LOGIN") { put("token", "login-tok-1") }
                    }
                }
            }
            assertEquals(CodeResult.Success("login-tok-1"), client.checkCode("11111"))

            transport.handler = { _, _ ->
                buildJsonObject {
                    putJsonObject("passwordChallenge") {
                        put("trackId", "trk-1")
                        put("hint", "pet")
                        put("email", "m***@mail.ru")
                    }
                }
            }
            assertEquals(CodeResult.NeedPassword("trk-1", "pet", "m***@mail.ru"), client.checkCode("22222"))

            transport.handler = { _, _ ->
                buildJsonObject { put("passwordChallenge", "trk-str") }
            }
            assertEquals(CodeResult.NeedPassword("trk-str", null, null), client.checkCode("22223"))

            transport.handler = { _, _ ->
                buildJsonObject {
                    putJsonObject("tokenAttrs") {
                        putJsonObject("REGISTER") { put("token", "reg-tok") }
                    }
                    putJsonArray("presetAvatars") {
                        addJsonObject {
                            putJsonArray("avatars") {
                                addJsonObject { put("id", 777L) }
                            }
                        }
                    }
                }
            }
            assertEquals(CodeResult.NeedRegister, client.checkCode("33333"))

            transport.handler = { _, _ -> buildJsonObject {} }
            assertEquals(CodeResult.PasswordRequiredNotSet, client.checkCode("44444"))

            transport.handler = { _, _ -> buildJsonObject { put("error", "verify.code.wrong") } }
            assertFailsWith<IllegalStateException> { client.checkCode("55555") }

            // 5) register: tokenAttrs.LOGIN, top-level token, and error
            transport.handler = { op, req ->
                assertEquals(23, op)
                assertEquals("777", req["photoId"]?.toString())
                buildJsonObject { put("token", "registered-tok") }
            }
            assertEquals("registered-tok", client.register("Иван", "Петров"))

            transport.handler = { _, _ -> buildJsonObject { put("error", "login.blocked") } }
            assertFailsWith<IllegalStateException> { client.register("Иван", null) }

            // 6) checkPassword: login token, empty reply error, and all authFailure codes
            transport.handler = { _, _ ->
                buildJsonObject {
                    putJsonObject("tokenAttrs") {
                        putJsonObject("LOGIN") { put("token", "pw-login-tok") }
                    }
                }
            }
            assertEquals("pw-login-tok", client.checkPassword("secret", "trk-1"))

            transport.handler = { _, _ -> buildJsonObject {} }
            assertFailsWith<IllegalStateException> { client.checkPassword("secret", "trk-1") }

            for (expiredCode in listOf("login.token", "track.not.found", "phone.not.checked", "password2fa.no.attempts")) {
                transport.handler = { _, _ -> buildJsonObject { put("error", expiredCode) } }
                assertFailsWith<AuthSessionExpiredException> { client.checkPassword("x", "t") }
            }
            for (errCode in listOf(
                "password2fa.wrong",
                "password.invalid",
                "hint.invalid",
                "email.wrong",
                "email.compromised",
                "code.invalid",
                "unknown.server.error",
            )) {
                transport.handler = { _, _ ->
                    buildJsonObject {
                        put("error", errCode)
                        put("localizedMessage", "Описание ошибки")
                    }
                }
                assertFailsWith<IllegalStateException> { client.checkPassword("x", "t") }
            }
            transport.handler = { _, _ ->
                buildJsonObject {
                    put("error", "login.2fa.required")
                    put("message", "Требуется двухфакторная защита")
                }
            }
            assertFailsWith<PasswordSetupRequiredException> { client.checkPassword("x", "t") }

            client.disconnect()
            assertFalse(client.isConnected)
        }

    @Test
    fun twoFaAndPasswordRestoreOperations(): Unit =
        runBlocking {
            val transport = FakePacketTransport()
            val client = MaxClient(transport = transport)

            transport.handler = { op, _ ->
                when (op) {
                    112 -> buildJsonObject { put("trackId", "2fa-trk") }
                    104 ->
                        buildJsonObject {
                            putJsonObject("password") {
                                put("enabled", 1)
                                put("hint", "my-hint")
                                put("email", "u***@x.ru")
                            }
                        }
                    113 -> buildJsonObject { put("trackId", "confirmed-trk") }
                    109 ->
                        buildJsonObject {
                            put("codeLength", 6)
                            put("blockingDuration", 60L)
                        }
                    101 ->
                        buildJsonObject {
                            putJsonObject("tokenAttrs") {
                                putJsonObject("LOGIN") { put("token", "restored-tok") }
                            }
                        }
                    else -> buildJsonObject {}
                }
            }

            assertEquals("2fa-trk", client.twoFaCreateTrack())
            assertEquals(TwoFaDetails(true, "my-hint", "u***@x.ru"), client.twoFaDetails("2fa-trk"))

            // Primitive boolean & absent `password` variants in twoFaDetails
            transport.handler = { _, _ -> buildJsonObject { put("password", false) } }
            assertEquals(TwoFaDetails(false, null, null), client.twoFaDetails(null))
            transport.handler = { _, _ -> buildJsonObject {} }
            assertEquals(TwoFaDetails(null, null, null), client.twoFaDetails(""))

            transport.handler = { _, _ -> buildJsonObject {} }
            client.twoFaValidatePassword("t", "pw")
            client.twoFaValidateHint("t", "h")
            client.twoFaVerifyEmail("t", "a@b.c")
            client.twoFaCheckEmail("t", "123456")
            assertEquals("t", client.twoFaCheckPassword("t", "pw")) // fallback when reply omits trackId
            client.twoFaSet("t", "pw", "hint", update = true, withEmail = true)
            client.twoFaSet("t", "pw", null, update = false, withEmail = false)
            client.twoFaRemove("t")
            client.restoreCheckEmailCode("t", "123456")

            transport.handler = { _, _ ->
                buildJsonObject {
                    put("codeLength", 4)
                    put("blockingDuration", 60L)
                }
            }
            assertEquals(EmailCodeInfo(4, 60_000L), client.restoreSendEmailCode("t"))

            // Already-in-ms blockingDuration (> 3600)
            transport.handler = { _, _ -> buildJsonObject { put("blockingDuration", 120_000L) } }
            assertEquals(120_000L, client.restoreSendEmailCode("t").resendAfterMs)

            transport.handler = { _, _ ->
                buildJsonObject {
                    putJsonObject("tokenAttrs") {
                        putJsonObject("LOGIN") { put("token", "restored-login") }
                    }
                }
            }
            assertEquals("restored-login", client.restorePassword("t", "newpw", "hint"))

            // Missing loginToken in restorePassword throws
            transport.handler = { _, _ -> buildJsonObject {} }
            assertFailsWith<IllegalStateException> { client.restorePassword("t", "newpw", null) }
            assertFailsWith<IllegalStateException> { client.twoFaCreateTrack() }
        }

    @Test
    fun syncChatParsingMessageParsingHistorySendForwardEditDeleteAndCalls(): Unit =
        runBlocking {
            val transport = FakePacketTransport().apply { isConnected = true }
            val client = MaxClient(transport = transport)

            // Sync error branches: AuthRejectedException vs generic error
            transport.handler = { _, _ -> buildJsonObject { put("error", "auth.token") } }
            assertFailsWith<AuthRejectedException> { client.sync("dead-tok") }
            transport.handler = { _, _ -> buildJsonObject { put("error", "internal.error") } }
            assertFailsWith<IllegalStateException> { client.sync("tok") }

            // Rich sync: self-chat, dialog with Alice (10 xor 20 = 30), muted group, channel with ONLY_ADMIN_CAN_ADD_MEMBER
            transport.handler = { op, _ ->
                when (op) {
                    19 ->
                        buildJsonObject {
                            put("token", "rolled-tok")
                            putJsonObject("config") {
                                putJsonObject("chats") {
                                    putJsonObject("-100") { put("dontDisturbUntil", -1L) }
                                }
                                putJsonObject("user") {
                                    put("SEARCH_BY_PHONE", "CONTACTS")
                                    put("HIDDEN", true)
                                    put("SHOW_READ_MARK", 0)
                                }
                            }
                            putJsonObject("presence") {
                                putJsonObject("20") {
                                    put("seen", 1700000000L)
                                    put("status", 1)
                                }
                            }
                            putJsonArray("chats") {
                                // Dialog 1: me(10) + Alice(20)
                                addJsonObject {
                                    put("id", 30L)
                                    put("type", "DIALOG")
                                    put("lastEventTime", 200L)
                                    put("newMessages", 2)
                                    putJsonObject("participants") {
                                        put("10", 150L)
                                        put("20", 180L)
                                    }
                                    putJsonObject("lastMessage") {
                                        put("id", "m1")
                                        put("sender", 20L)
                                        put("time", 200L)
                                        put("text", "Привет")
                                    }
                                }
                                // Self-chat (only me=10)
                                addJsonObject {
                                    put("id", 0L)
                                    put("type", "DIALOG")
                                    put("lastEventTime", 100L)
                                    putJsonObject("participants") { put("10", 100L) }
                                    putJsonObject("lastMessage") {
                                        put("id", "m0")
                                        put("sender", 10L)
                                        put("time", 100L)
                                        put("text", "welcome.saved.dialog.message")
                                    }
                                }
                                // Muted group with options array
                                addJsonObject {
                                    put("id", -100L)
                                    put("type", "CHAT")
                                    put("title", "Команда")
                                    put("lastEventTime", 300L)
                                    put("ownerId", 10L)
                                    putJsonObject("adminParticipants") { put("10", buildJsonObject {}) }
                                    putJsonObject("participants") {
                                        put("10", 300L)
                                        put("20", 250L)
                                    }
                                    putJsonArray("options") { add("ONLY_ADMIN_CAN_ADD_MEMBER") }
                                    put("baseIconUrl", "https://img/g.png")
                                    put("link", "https://max.ru/join/team")
                                }
                                // Channel where I am NOT admin, options as JsonObject
                                addJsonObject {
                                    put("id", -200L)
                                    put("type", "CHANNEL")
                                    put("lastEventTime", 50L)
                                    put("ownerId", 99L)
                                    putJsonObject("options") { put("ONLY_ADMIN_CAN_ADD_MEMBER", true) }
                                }
                            }
                        }
                    32 ->
                        buildJsonObject {
                            putJsonArray("contacts") {
                                addJsonObject {
                                    put("id", 10L)
                                    putJsonArray("names") {
                                        addJsonObject {
                                            put("firstName", "Я")
                                            put("lastName", "Сам")
                                        }
                                    }
                                    put("baseRawUrl", "https://img/me.jpg")
                                }
                                addJsonObject {
                                    put("id", 20L)
                                    putJsonArray("names") { addJsonObject { put("firstName", "Алиса") } }
                                    put("phone", "7999")
                                }
                            }
                        }
                    35 ->
                        buildJsonObject {
                            putJsonObject("presence") {
                                putJsonObject("20") {
                                    put("seen", 1700000005L)
                                    put("status", 1)
                                }
                            }
                        }
                    else -> buildJsonObject {}
                }
            }

            val sync = client.sync("valid-tok")
            assertEquals(10L, sync.account.userId)
            assertEquals("Я", sync.account.firstName)
            assertEquals("Сам", sync.account.lastName)
            assertEquals("rolled-tok", sync.refreshedToken)
            assertEquals(setOf(20L), sync.online)
            assertEquals(true, sync.privacy?.hideOnline)
            assertEquals(false, sync.privacy?.showReadMarks)
            assertEquals(4, sync.chats.size)

            val groupChat = sync.chats.first { it.id == -100L }
            assertTrue(groupChat.muted)
            assertTrue(groupChat.canAddMembers)
            val channelChat = sync.chats.first { it.id == -200L }
            assertTrue(channelChat.isChannel)
            assertFalse(channelChat.canWrite)
            assertFalse(channelChat.canAddMembers)
            val selfChat = sync.chats.first { it.id == 0L }
            assertEquals("Избранное", selfChat.title)
            assertTrue(selfChat.lastMessageText!!.startsWith("Добро пожаловать"))

            // fetchHistory with every attach & link kind: PHOTO, VIDEO, VIDEO_NOTE, FILE, AUDIO+wave, AUDIO broken, SHARE, CONTROL, CALL (in/out/missed/canceled), FORWARD, REPLY, reactions
            transport.handler = { op, _ ->
                assertEquals(49, op)
                buildJsonObject {
                    putJsonArray("messages") {
                        // 1) Rich media + file + voice + share + reply + object reactions + READ status
                        addJsonObject {
                            put("id", "101")
                            put("cid", 1L)
                            put("sender", 10L)
                            put("time", 10L)
                            put("status", 3)
                            put("text", "Смотри")
                            putJsonObject("link") {
                                put("type", "REPLY")
                                putJsonObject("message") {
                                    put("sender", 20L)
                                    put("text", "")
                                }
                            }
                            putJsonObject("reactionInfo") {
                                putJsonObject("yourReaction") { put("id", "❤️") }
                                putJsonArray("counters") {
                                    addJsonObject {
                                        putJsonObject("reaction") { put("id", "❤️") }
                                        put("count", 2)
                                    }
                                    addJsonObject {
                                        put("reaction", "👍")
                                        put("count", 1)
                                    }
                                }
                            }
                            putJsonArray("attaches") {
                                addJsonObject {
                                    put("_type", "PHOTO")
                                    put("baseUrl", "https://img/p.jpg")
                                    put("width", 800)
                                    put("height", 600)
                                }
                                addJsonObject {
                                    put("_type", "VIDEO")
                                    put("thumbnail", "https://img/v.jpg")
                                    put("videoId", 55L)
                                    put("duration", 12)
                                    put("videoType", 1)
                                }
                                addJsonObject {
                                    put("_type", "FILE")
                                    put("fileId", 77L)
                                    put("name", "\"report.pdf\"")
                                    put("size", 2048L)
                                }
                                addJsonObject {
                                    put("_type", "AUDIO")
                                    put("audioId", 88L)
                                    put("duration", 4500L)
                                    putJsonArray("wave") {
                                        add(0)
                                        add(50)
                                        add(100)
                                    }
                                    put("token", "aud-tok")
                                }
                                addJsonObject {
                                    put("_type", "SHARE")
                                    put("url", "https://example.org")
                                    put("title", "Ex")
                                    put("description", "Desc")
                                    putJsonObject("image") { put("url", "https://example.org/i.png") }
                                }
                            }
                        }
                        // 2) Forwarded message + broken AUDIO attach (no audioId -> fallback text label) + SENT status
                        addJsonObject {
                            put("id", "102")
                            put("sender", 20L)
                            put("time", 20L)
                            put("status", 1)
                            putJsonObject("link") {
                                put("type", "FORWARD")
                                putJsonObject("message") {
                                    put("sender", 99L)
                                    put("text", "Переслано")
                                    putJsonArray("attaches") {
                                        addJsonObject { put("_type", "AUDIO") }
                                    }
                                }
                            }
                        }
                        // 3) CONTROL service event
                        addJsonObject {
                            put("id", "103")
                            put("sender", 10L)
                            put("time", 30L)
                            putJsonArray("attaches") {
                                addJsonObject {
                                    put("_type", "CONTROL")
                                    put("event", "add")
                                    put("userId", 10L)
                                    putJsonArray("userIds") { add(20L) }
                                    put("title", "Новое")
                                    put("shortMessage", "Добавил участника")
                                }
                            }
                        }
                        // 4) CALL attaches: outgoing connected, incoming connected, outgoing canceled, incoming missed
                        addJsonObject {
                            put("id", "104")
                            put("sender", 10L)
                            put("time", 40L)
                            putJsonArray("attaches") {
                                addJsonObject {
                                    put("_type", "CALL")
                                    put("callType", "VIDEO")
                                    put("duration", 65_000L)
                                }
                            }
                        }
                        addJsonObject {
                            put("id", "105")
                            put("sender", 20L)
                            put("time", 41L)
                            putJsonArray("attaches") {
                                addJsonObject {
                                    put("_type", "CALL")
                                    put("callType", "AUDIO")
                                    put("duration", 5_000L)
                                }
                            }
                        }
                        addJsonObject {
                            put("id", "106")
                            put("sender", 10L)
                            put("time", 42L)
                            putJsonArray("attaches") { addJsonObject { put("_type", "CALL") } }
                        }
                        addJsonObject {
                            put("id", "107")
                            put("sender", 20L)
                            put("time", 43L)
                            putJsonArray("attaches") { addJsonObject { put("_type", "CALL") } }
                        }
                        // 5) Completely empty message without id -> skipped (returns null)
                        addJsonObject {}
                    }
                }
            }
            val history = client.fetchHistory(30L, 0L, 50)
            assertEquals(7, history.size)
            val first = history[0]
            assertEquals(MessageStatus.READ, first.status)
            assertEquals("Вложение", first.replyTo?.text)
            assertEquals(2, first.media.size)
            assertEquals(MediaType.PHOTO, first.media[0].type)
            assertTrue(first.media[1].isVideoNote)
            assertEquals("report.pdf", first.files.single().name)
            assertEquals(4, first.voice?.durationSeconds)
            assertEquals(listOf(0f, 0.5f, 1f), first.voice?.waveform)
            assertEquals("https://example.org", first.linkPreview?.url)
            assertTrue(first.reactions.first { it.emoji == "❤️" }.mine)
            assertEquals(99L, history[1].forwardedFrom)
            assertTrue(history[1].text.contains("Голосовое сообщение"))
            assertEquals("add", history[2].service?.event)
            assertEquals("Исходящий видеозвонок · 1:05", history[3].service?.message)
            assertEquals("Входящий звонок · 0:05", history[4].service?.message)
            assertEquals("Отменённый звонок", history[5].service?.message)
            assertEquals("Пропущенный звонок", history[6].service?.message)

            // sendMessage with all 5 OutAttach types + replyToId + error reply
            transport.handler = { op, _ ->
                assertEquals(64, op)
                buildJsonObject {
                    putJsonObject("message") {
                        put("id", "sent-1")
                        put("sender", 10L)
                        put("time", 500L)
                        put("text", "ok")
                    }
                }
            }
            val sent =
                client.sendMessage(
                    chatId = 30L,
                    text = "ok",
                    cid = 99L,
                    replyToId = "101",
                    attaches =
                        listOf(
                            OutAttach.Photo("pt"),
                            OutAttach.Video(1L, "vt"),
                            OutAttach.File(2L),
                            OutAttach.VideoNote("vnt", 5),
                            OutAttach.Voice("vot", 3),
                        ),
                )
            assertEquals("sent-1", sent?.id)

            transport.handler = { _, _ -> buildJsonObject { put("message", "Чат закрыт") } }
            assertFailsWith<IllegalStateException> { client.sendMessage(30L, "x", 1L) }

            transport.handler = { _, _ ->
                buildJsonObject {
                    put("error", "chat.denied")
                    put("message", "Can't start chat. Profile is limited")
                }
            }
            val limitedErr = assertFailsWith<IllegalStateException> { client.sendMessage(30L, "x", 1L) }
            assertEquals(
                "Нельзя начать чат: профиль ограничен настройками приватности или лимитами Max.",
                limitedErr.message,
            )

            // forwardMessage (non-numeric id -> null, valid -> parsed, error -> throws)
            assertNull(client.forwardMessage(30L, "not-num", 20L, 1L))
            transport.handler = { _, _ ->
                buildJsonObject {
                    putJsonObject("message") {
                        put("id", "fwd-1")
                        put("sender", 10L)
                        put("time", 501L)
                        put("text", "f")
                    }
                }
            }
            assertEquals("fwd-1", client.forwardMessage(30L, "101", 20L, 2L)?.id)
            transport.handler = { _, _ -> buildJsonObject { put("error", "forbidden") } }
            assertFailsWith<IllegalStateException> { client.forwardMessage(30L, "101", 20L, 3L) }

            // editMessage & deleteMessages & markRead & setReaction
            client.editMessage(30L, "non-numeric", "ignored")
            assertFailsWith<IllegalStateException> { client.editMessage(30L, "101", "new") }
            transport.handler = { _, _ -> buildJsonObject { putJsonObject("message") { put("id", "101") } } }
            client.editMessage(30L, "101", "new")

            client.deleteMessages(30L, listOf("bad"), forAll = false)
            client.deleteMessages(30L, listOf("101", "102"), forAll = true)
            client.markRead(30L, "bad", 1L)
            client.markRead(30L, "101", 500L)
            client.setReaction(30L, "bad", "👍")
            client.setReaction(30L, "101", "👍")
            client.setReaction(30L, "101", null)

            // Calls stage 1: startCall, acceptCall, hangupCall, sendTyping
            transport.handler = { op, _ ->
                when (op) {
                    78 ->
                        buildJsonObject {
                            put("internalCallerParams", """{"endpoint":"wss://sfu/ws2","id":{"internal":"7","external":"10"}}""")
                        }
                    else -> buildJsonObject {}
                }
            }
            assertEquals("wss://sfu/ws2", client.startCall(20L, isVideo = false).wsEndpoint)
            assertEquals("wss://sfu/ws2", client.acceptCall("conv-x", 20L, isVideo = true).wsEndpoint)
            client.hangupCall("conv-x", "HUNGUP", 20L)
            client.sendTyping(30L)

            transport.handler = { _, _ -> buildJsonObject { put("error", "calls.disabled") } }
            assertFailsWith<IllegalStateException> { client.startCall(20L, isVideo = false) }
        }

    @Test
    fun uploadsGroupsContactsUrlsPrivacyAndRealtimePushes(): Unit =
        runBlocking {
            val transport = FakePacketTransport().apply { isConnected = true }
            var httpStatus = HttpStatusCode.OK
            val httpBody = """{"photos":{"1":{"token":"photo-tok-1"}}}"""
            val client =
                MaxClient(
                    transport = transport,
                    httpFactory = {
                        HttpClient(
                            MockEngine {
                                respond(
                                    content = httpBody,
                                    status = httpStatus,
                                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                                )
                            },
                        ) {
                            install(HttpTimeout)
                        }
                    },
                    attachReadyTimeoutMs = 80L,
                    maxBufferedUploadBytes = 16,
                )

            // 1) uploadPhoto, uploadVideo, uploadVideoNote, uploadVoice, uploadFile + progress + edge errors
            val progressValues = mutableListOf<Float>()
            transport.handler = { op, _ ->
                when (op) {
                    80 -> buildJsonObject { put("url", "https://upload.local/photo") }
                    82 ->
                        buildJsonObject {
                            putJsonArray("info") {
                                addJsonObject {
                                    put("url", "https://upload.local/video")
                                    put("videoId", 501L)
                                    put("token", "vid-tok")
                                }
                            }
                        }
                    87 ->
                        buildJsonObject {
                            putJsonArray("info") {
                                addJsonObject {
                                    put("url", "https://upload.local/file")
                                    put("fileId", 601L)
                                }
                            }
                        }
                    else -> buildJsonObject {}
                }
            }

            assertEquals(
                OutAttach.Photo("photo-tok-1"),
                client.uploadPhoto(memContent("img".encodeToByteArray()), "pic", "image/png", profile = true) { progressValues += it },
            )
            assertEquals(
                OutAttach.VideoNote("vid-tok", 5),
                client.uploadVideoNote(memContent("mp4".encodeToByteArray(), declaredSize = -1L), 5) { progressValues += it },
            )
            assertEquals(
                OutAttach.Voice("vid-tok", 3),
                client.uploadVoice(memContent("m4a".encodeToByteArray()), 3),
            )

            // Pre-emit NOTIF_ATTACH ready signals (replay buffer = 8) for videoId=501 and fileId=601
            transport.events.emit(136 to buildJsonObject { put("videoId", 501L) })
            transport.events.emit(136 to buildJsonObject { put("fileId", 601L) })
            delay(20)

            assertEquals(
                OutAttach.Video(501L, "vid-tok"),
                client.uploadVideo(memContent("video".encodeToByteArray()), "clip.mp4", "video/mp4"),
            )
            assertEquals(
                OutAttach.File(601L),
                client.uploadFile(memContent("doc".encodeToByteArray()), "doc\nname.pdf", "bad/mime/value"),
            )

            // Empty & oversized unknown-length uploads
            assertFailsWith<IllegalStateException> {
                client.uploadVoice(memContent(ByteArray(0)), 1)
            }
            assertFailsWith<IllegalStateException> {
                client.uploadVoice(memContent(ByteArray(32), declaredSize = -1L), 1)
            }

            // Timeout waiting for NOTIF_ATTACH on videoId=999
            transport.handler = { _, _ ->
                buildJsonObject {
                    putJsonArray("info") {
                        addJsonObject {
                            put("url", "https://upload.local/video")
                            put("videoId", 999L)
                            put("token", "t")
                        }
                    }
                }
            }
            assertFailsWith<IllegalStateException> {
                client.uploadVideo(memContent("v".encodeToByteArray()), "v.mp4", "video/mp4")
            }

            // HTTP 500 error on upload
            httpStatus = HttpStatusCode.InternalServerError
            assertFailsWith<IllegalStateException> {
                client.uploadVoice(memContent("a".encodeToByteArray()), 2)
            }

            // 2) Profile, privacy, groups, contacts, search, and media download URLs
            transport.handler = { op, _ ->
                when (op) {
                    16 -> buildJsonObject { putJsonObject("profile") { put("id", 10L) } }
                    22 ->
                        buildJsonObject {
                            putJsonObject("user") {
                                put("SEARCH_BY_PHONE", "CONTACTS")
                                put("INCOMING_CALL", "CONTACTS")
                                put("CHATS_INVITE", "ALL")
                                put("HIDDEN", 1)
                                put("SHOW_READ_MARK", true)
                            }
                        }
                    57 ->
                        buildJsonObject {
                            putJsonObject("chat") {
                                put("id", -500L)
                                put("type", "CHAT")
                                put("title", "Joined")
                            }
                        }
                    48 ->
                        buildJsonObject {
                            putJsonObject("chat") {
                                put("id", -500L)
                                put("type", "CHAT")
                                putJsonObject("participants") { put("20", 999L) }
                            }
                        }
                    59 ->
                        buildJsonObject {
                            putJsonArray("members") {
                                addJsonObject {
                                    putJsonObject("contact") {
                                        put("id", 20L)
                                        putJsonArray("names") { addJsonObject { put("firstName", "Алиса") } }
                                    }
                                }
                            }
                        }
                    64 ->
                        buildJsonObject {
                            putJsonObject("chat") { put("id", -777L) }
                        }
                    46 ->
                        buildJsonObject {
                            putJsonObject("contact") {
                                put("id", 33L)
                                putJsonArray("names") { addJsonObject { put("firstName", "Олег") } }
                            }
                        }
                    32 ->
                        buildJsonObject {
                            putJsonArray("contacts") {
                                addJsonObject {
                                    put("id", 33L)
                                    putJsonArray("names") { addJsonObject { put("firstName", "Олег") } }
                                }
                            }
                        }
                    60 ->
                        buildJsonObject {
                            putJsonArray("result") {
                                addJsonObject {
                                    putJsonObject("chat") {
                                        put("id", -800L)
                                        put("type", "CHANNEL")
                                        put("title", "Новости")
                                    }
                                }
                            }
                        }
                    83 -> buildJsonObject { put("MP4_720", "https://cdn/v720.mp4") }
                    301 -> buildJsonObject { put("m4a", "https://cdn/voice.m4a") }
                    88 -> buildJsonObject { put("url", "https://cdn/file.pdf") }
                    else -> buildJsonObject {}
                }
            }

            client.updateProfile("Имя", "Фамилия", "О себе", "photo-tok")
            val updatedPriv = client.updatePrivacy(Privacy(searchByPhone = Privacy.CONTACTS, hideOnline = true))
            assertEquals(Privacy.CONTACTS, updatedPriv.searchByPhone)
            assertTrue(updatedPriv.hideOnline)
            client.setChatMuted(-500L, muted = true)
            client.setChatMuted(-500L, muted = false)
            client.deleteChat(-500L, 100L, forAll = false)
            assertEquals(-500L, client.joinByLink("https://max.ru/join/abc")?.id)
            client.leaveGroup(-500L)
            assertEquals(mapOf(20L to 999L), client.getReadMarks(-500L))
            client.approveQrLogin("max://qr/123")
            assertEquals("Алиса", client.getChatMembers(-500L).single().name)
            client.addMembers(-500L, listOf(20L))
            client.removeMember(-500L, 20L)
            client.setAdmin(-500L, 20L, admin = true)
            client.setAdmin(-500L, 20L, admin = false)
            assertEquals(-777L, client.createGroup("Новая", listOf(20L), "ptok"))
            assertEquals(FoundUser(33L, "Олег"), client.findByPhone("+7999"))
            client.addContact(33L, "Олег")
            assertEquals(30L, client.dialogChatId(10L, 20L))
            assertEquals("Олег", client.fetchContactName(33L))
            assertEquals("Олег", client.fetchUser(33L)?.name)
            val searchResults = client.searchChats("нов").results
            assertEquals("Новости", searchResults.single().title)
            assertEquals("https://cdn/v720.mp4", client.getVideoUrl(30L, 1L, 55L))
            assertEquals("https://cdn/voice.m4a", client.getAudioUrl(30L, 1L, 88L, "tok"))
            assertEquals("https://cdn/file.pdf", client.getFileUrl(30L, 1L, 77L))
            client.reportHostReachability()
            assertTrue(transport.notifications.any { it.first == 5 })

            // 3) All server push opcodes on handlePush: 128, 129, 130, 132, 135, 137, 142, 155
            val incomingCh = Channel<String>(Channel.UNLIMITED)
            val markCh = Channel<ReadMark>(Channel.UNLIMITED)
            val presCh = Channel<Presence>(Channel.UNLIMITED)
            val typingCh = Channel<TypingEvent>(Channel.UNLIMITED)
            val reactCh = Channel<ReactionUpdate>(Channel.UNLIMITED)
            val chatCh = Channel<Long>(Channel.UNLIMITED)
            val delCh = Channel<MessageDeletion>(Channel.UNLIMITED)
            val callCh = Channel<CallKind>(Channel.UNLIMITED)

            val jobs =
                listOf(
                    launch(start = CoroutineStart.UNDISPATCHED) { client.incoming.collect { incomingCh.send(it.text) } },
                    launch(start = CoroutineStart.UNDISPATCHED) { client.readMarks.collect { markCh.send(it) } },
                    launch(start = CoroutineStart.UNDISPATCHED) { client.presence.collect { presCh.send(it) } },
                    launch(start = CoroutineStart.UNDISPATCHED) { client.typing.collect { typingCh.send(it) } },
                    launch(start = CoroutineStart.UNDISPATCHED) { client.reactionUpdates.collect { reactCh.send(it) } },
                    launch(start = CoroutineStart.UNDISPATCHED) { client.chatUpdates.collect { chatCh.send(it.id) } },
                    launch(start = CoroutineStart.UNDISPATCHED) { client.deletions.collect { delCh.send(it) } },
                    launch(start = CoroutineStart.UNDISPATCHED) { client.incomingCalls.collect { callCh.send(it.kind) } },
                )

            transport.events.emit(
                128 to
                    buildJsonObject {
                        put("chatId", 30L)
                        putJsonObject("message") {
                            put("id", "p1")
                            put("sender", 20L)
                            put("time", 1L)
                            put("text", "пуш!")
                        }
                    },
            )
            transport.events.emit(
                130 to
                    buildJsonObject {
                        put("chatId", 30L)
                        put("userId", 20L)
                        put("mark", 777L)
                    },
            )
            transport.events.emit(
                132 to
                    buildJsonObject {
                        put("userId", 20L)
                        putJsonObject("presence") { put("status", 1) }
                    },
            )
            transport.events.emit(
                129 to
                    buildJsonObject {
                        put("chatId", 30L)
                        put("userId", 20L)
                    },
            )
            transport.events.emit(
                155 to
                    buildJsonObject {
                        put("chatId", 30L)
                        put("messageId", 101L)
                        putJsonArray("counters") {
                            addJsonObject {
                                put("reaction", "🔥")
                                put("count", 3)
                            }
                        }
                    },
            )
            transport.events.emit(
                135 to
                    buildJsonObject {
                        putJsonObject("chat") {
                            put("id", -999L)
                            put("type", "CHAT")
                            put("title", "PushChat")
                        }
                    },
            )
            transport.events.emit(
                142 to
                    buildJsonObject {
                        putJsonObject("chat") { put("id", 30L) }
                        putJsonArray("messageIds") { add(101L) }
                        put("messageId", 102L)
                    },
            )
            transport.events.emit(
                137 to
                    buildJsonObject {
                        put("conversationId", "call-push-1")
                        put("callerId", 20L)
                        put("chatId", 30L)
                        put("type", "VIDEO")
                    },
            )

            assertEquals("пуш!", withTimeout(3_000) { incomingCh.receive() })
            assertEquals(ReadMark(30L, 20L, 777L), withTimeout(3_000) { markCh.receive() })
            assertTrue(withTimeout(3_000) { presCh.receive() }.online)
            assertEquals(TypingEvent(30L, 20L), withTimeout(3_000) { typingCh.receive() })
            assertEquals("🔥", withTimeout(3_000) { reactCh.receive() }.reactions.single().emoji)
            assertEquals(-999L, withTimeout(3_000) { chatCh.receive() })
            assertEquals(listOf("101", "102"), withTimeout(3_000) { delCh.receive() }.messageIds)
            assertEquals(CallKind.VIDEO, withTimeout(3_000) { callCh.receive() })

            jobs.forEach { it.cancel() }
        }

    @Test
    fun addContactTwoStepProtocolAndSyncFiltersNonContacts() =
        runBlocking {
            val transport = FakePacketTransport()
            val client = MaxClient(transport = transport)

            transport.handler = { op, payload ->
                when (op) {
                    6 -> buildJsonObject {}
                    34 -> {
                        val id = payload["contactId"]?.toString()?.toLongOrNull() ?: 0L
                        if (id == 999L) {
                            buildJsonObject {
                                put("error", "contact.not.found")
                                put("localizedMessage", "Контакт не найден")
                            }
                        } else {
                            buildJsonObject {
                                putJsonObject("contact") {
                                    put("id", id)
                                    put("status", "ACTIVE")
                                    putJsonArray("names") {
                                        addJsonObject {
                                            put("type", "CUSTOM")
                                            put("firstName", "Олег")
                                        }
                                    }
                                }
                            }
                        }
                    }
                    19 ->
                        buildJsonObject {
                            putJsonObject("profile") {
                                putJsonObject("contact") {
                                    put("id", 10L)
                                    putJsonArray("names") { addJsonObject { put("firstName", "Я") } }
                                }
                            }
                            putJsonArray("chats") {
                                addJsonObject {
                                    put("id", 10L xor 20L)
                                    put("type", "DIALOG")
                                    putJsonObject("participants") {
                                        put("10", 0L)
                                        put("20", 0L)
                                    }
                                }
                                addJsonObject {
                                    put("id", 10L xor 21L)
                                    put("type", "DIALOG")
                                    putJsonObject("participants") {
                                        put("10", 0L)
                                        put("21", 0L)
                                    }
                                }
                                addJsonObject {
                                    put("id", 10L xor 22L)
                                    put("type", "DIALOG")
                                    putJsonObject("participants") {
                                        put("10", 0L)
                                        put("22", 0L)
                                    }
                                }
                            }
                        }
                    32 ->
                        buildJsonObject {
                            putJsonArray("contacts") {
                                addJsonObject {
                                    put("id", 20L)
                                    putJsonArray("names") { addJsonObject { put("firstName", "Контакт") } }
                                }
                                addJsonObject {
                                    put("id", 21L)
                                    put("status", "REMOVED")
                                    putJsonArray("names") { addJsonObject { put("firstName", "Собеседник") } }
                                }
                                addJsonObject {
                                    put("id", 22L)
                                    put("status", "BLOCKED")
                                    putJsonArray("names") { addJsonObject { put("firstName", "Заблокированный") } }
                                }
                            }
                        }
                    else -> buildJsonObject {}
                }
            }

            // 1) Custom name: ADD (strict {contactId, action}) followed by UPDATE ({contactId, action, firstName, lastName: null})
            val added = client.addContact(33L, "Олег", "")
            assertEquals("Олег", added?.name)
            assertFalse(added?.notContact ?: true)
            val op34 = transport.requests.filter { it.first == 34 }.map { it.second }
            assertEquals(2, op34.size)
            assertEquals("ADD", op34[0]["action"]?.toString()?.trim('"'))
            assertNull(op34[0]["firstName"])
            assertNull(op34[0]["lastName"])
            assertEquals("UPDATE", op34[1]["action"]?.toString()?.trim('"'))
            assertEquals("Олег", op34[1]["firstName"]?.toString()?.trim('"'))
            assertTrue("lastName" in op34[1])
            assertEquals("null", op34[1]["lastName"]?.toString())

            // 2) Blank custom name: ADD only (keeps MAX profile name)
            transport.requests.clear()
            client.addContact(34L, "   ", "")
            val op34Blank = transport.requests.filter { it.first == 34 }.map { it.second }
            assertEquals(1, op34Blank.size)
            assertEquals("ADD", op34Blank[0]["action"]?.toString()?.trim('"'))

            // 3) Server error on ADD throws IllegalStateException
            assertFailsWith<IllegalStateException> {
                client.addContact(999L, "Ошибка", "")
            }

            // 4) Sync excludes status == "REMOVED" and "BLOCKED" from contactsList while keeping them in peers + names
            val sync = client.sync("tok")
            assertEquals(listOf(20L), sync.contactsList.map { it.id })
            assertEquals(setOf(21L, 22L), sync.peers.keys)
            assertTrue(sync.peers.getValue(21L).notContact)
            assertTrue(sync.peers.getValue(22L).blocked)
            assertEquals("Собеседник", sync.contacts[21L])
            assertEquals("Собеседник", sync.chats.first { it.id == (10L xor 21L) }.title)

            // 5) renameContact trims surrounding whitespace and turns blank lastName into null
            transport.requests.clear()
            client.renameContact(33L, "  Олег  ", "   ")
            client.renameContact(33L, "  Олег  ", "  Петров  ")
            val op34Renames = transport.requests.filter { it.first == 34 }.map { it.second }
            assertEquals(2, op34Renames.size)
            assertEquals("Олег", op34Renames[0]["firstName"]?.toString()?.trim('"'))
            assertEquals("null", op34Renames[0]["lastName"]?.toString())
            assertEquals("Олег", op34Renames[1]["firstName"]?.toString()?.trim('"'))
            assertEquals("Петров", op34Renames[1]["lastName"]?.toString()?.trim('"'))
        }
}
