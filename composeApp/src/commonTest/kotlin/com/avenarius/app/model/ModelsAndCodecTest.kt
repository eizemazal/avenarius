package com.avenarius.app.model

import com.avenarius.app.data.AppCache
import com.avenarius.app.data.CachedSession
import com.avenarius.app.data.InMemoryStorage
import com.avenarius.app.data.MessageCache
import com.avenarius.app.data.Prefs
import com.avenarius.app.data.RatePrompt
import com.avenarius.app.net.AuthAttest
import com.avenarius.app.net.CallEngineEvent
import com.avenarius.app.net.Lz4
import com.avenarius.app.net.MsgPack
import com.avenarius.app.net.PasswordSetupRequiredException
import com.avenarius.app.net.Privacy
import com.avenarius.app.net.RequestTimeoutException
import com.avenarius.app.net.TwoFaDetails
import com.avenarius.app.net.TypingEvent
import com.avenarius.app.net.parseInternalCallerParams
import com.avenarius.app.net.parseVcp
import io.ktor.utils.io.ByteReadChannel
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ModelsAndCodecTest {
    @Test
    fun domainModelsPropertiesCopiesAndPreviewLabels() {
        val account = Account(1L, "Иван", "Иванов", "https://img/1.jpg", twoFaEnabled = true)
        assertEquals("Иванов", account.copy().lastName)
        assertEquals("https://img/1.jpg", account.avatarUrl)
        assertEquals(true, account.twoFaEnabled)

        val search = SearchResult(10L, "Канал", "https://img/c.jpg", isDialog = false, phone = "+7999", subtitle = "+7999")
        assertEquals(10L, search.chatId)
        assertEquals("Канал", search.title)
        assertEquals("https://img/c.jpg", search.avatarUrl)
        assertFalse(search.isDialog)
        assertEquals("+7999", search.phone)
        assertEquals("+7999", search.subtitle)
        assertEquals(search, search.copy())

        val dc = DeviceContact("Анна", "+79001112233")
        assertEquals("Анна", dc.name)
        assertEquals("+79001112233", dc.phone)
        assertEquals(dc, dc.copy())

        val user =
            UserInfo(
                id = 5L,
                name = "Пётр",
                avatarUrl = "u",
                description = "bio",
                phone = "7900",
                gender = "MALE",
                link = "max.ru/u",
                country = "RU",
                registrationTime = 123L,
                twoFaEnabled = false,
            )
        assertEquals("MALE", user.gender)
        assertEquals("RU", user.country)
        assertEquals(123L, user.registrationTime)
        assertEquals(false, user.twoFaEnabled)
        assertEquals(user, user.copy())

        val chat =
            Chat(
                id = 99L,
                title = "Группа",
                lastMessageText = "Привет",
                lastEventTime = 500L,
                unreadCount = 2,
                isDialog = false,
                avatarUrl = "https://a",
                otherReadMark = 400L,
                readMarks = mapOf(2L to 400L),
                isChannel = true,
                ownerId = 1L,
                adminIds = setOf(1L, 2L),
                memberIds = setOf(1L, 2L, 3L),
                participantsCount = 3,
                link = "https://max.ru/join/abc",
                canWrite = false,
                canAddMembers = true,
                muted = true,
            )
        assertTrue(chat.isChannel)
        assertEquals(1L, chat.ownerId)
        assertEquals(setOf(1L, 2L), chat.adminIds)
        assertEquals(setOf(1L, 2L, 3L), chat.memberIds)
        assertEquals("https://max.ru/join/abc", chat.link)
        assertFalse(chat.canWrite)
        assertTrue(chat.canAddMembers)
        assertTrue(chat.muted)

        val reply = ReplyInfo(senderId = 2L, text = "Цитата")
        assertEquals(2L, reply.senderId)
        assertEquals("Цитата", reply.text)
        assertEquals(reply, reply.copy())

        val lp = LinkPreview("https://example.com", "Title", "Desc", "https://example.com/i.png")
        assertEquals("Title", lp.title)
        assertEquals("Desc", lp.description)
        assertEquals("https://example.com/i.png", lp.imageUrl)
        assertEquals(lp, lp.copy())

        val se = ServiceEvent("title", actorId = 1L, userIds = listOf(2L), title = "Новое", message = "Сменил")
        assertEquals("title", se.event)
        assertEquals(1L, se.actorId)
        assertEquals(listOf(2L), se.userIds)
        assertEquals("Новое", se.title)
        assertEquals(se, se.copy())

        val mediaAttach = MediaAttach(MediaType.VIDEO, "u", 100, 200, videoId = 7L, durationSec = 12, isVideoNote = true)
        assertEquals(100, mediaAttach.width)
        assertEquals(200, mediaAttach.height)
        assertEquals(7L, mediaAttach.videoId)
        assertEquals(12, mediaAttach.durationSec)

        val fileAttach = FileAttach(11L, "doc.pdf", 1024L)
        assertEquals(11L, fileAttach.fileId)
        assertEquals(1024L, fileAttach.size)

        val voiceAttach = VoiceAttach(22L, 5, listOf(0.5f), "tok")
        assertEquals(22L, voiceAttach.audioId)
        assertEquals(5, voiceAttach.durationSeconds)
        assertEquals(listOf(0.5f), voiceAttach.waveform)
        assertEquals("tok", voiceAttach.token)

        val pending = PendingAttach(preview = "uri", kind = PickedKind.PHOTO, state = UploadState.UPLOADING, progress = 0.4f)
        assertEquals("uri", pending.preview)
        assertEquals(PickedKind.PHOTO, pending.kind)
        assertEquals(UploadState.UPLOADING, pending.state)
        assertEquals(0.4f, pending.progress)
        assertEquals(pending, pending.copy())

        val msg = Message(id = "1", cid = 2L, chatId = 3L, senderId = 4L, text = "", time = 5L, pending = listOf(pending))
        assertEquals(1, msg.pending.size)
        assertEquals("", msg.previewLabel())
        assertEquals("Служебное сообщение", msg.copy(service = ServiceEvent("join", 1L)).previewLabel())
        assertEquals("https://ex.com", msg.copy(linkPreview = lp.copy(url = "https://ex.com")).previewLabel())
    }

    @Test
    fun callAndMediaAndLinkModelsCoverage() {
        assertEquals(listOf(CallKind.AUDIO, CallKind.VIDEO), CallKind.entries)
        assertEquals(listOf(CallDirection.OUTGOING, CallDirection.INCOMING), CallDirection.entries)
        assertEquals(5, CallStatus.entries.size)

        val setup =
            CallSetup(
                conversationId = "c1",
                internalId = 10L,
                externalId = "20",
                wsEndpoint = "wss://sfu",
                wtEndpoint = "https://wt",
                iceServers = listOf(IceServer(listOf("stun:s"), "u", "p")),
            )
        assertEquals("https://wt", setup.wtEndpoint)
        assertEquals(setup, setup.copy())

        val incoming =
            IncomingCall(
                conversationId = "c1",
                callerId = 2L,
                chatId = 3L,
                kind = CallKind.VIDEO,
                callerName = "Алиса",
                callerAvatarUrl = "https://av",
                setup = setup,
            )
        assertEquals("c1", incoming.conversationId)
        assertEquals(2L, incoming.callerId)
        assertEquals(3L, incoming.chatId)
        assertEquals(CallKind.VIDEO, incoming.kind)
        assertEquals("Алиса", incoming.callerName)
        assertEquals("https://av", incoming.callerAvatarUrl)
        assertEquals(setup, incoming.setup)
        assertEquals(incoming, incoming.copy())

        val mediaState = CallMediaState(micEnabled = false, cameraEnabled = true, speakerOn = true, remoteVideoActive = true)
        assertFalse(mediaState.micEnabled)
        assertTrue(mediaState.cameraEnabled)
        assertTrue(mediaState.speakerOn)
        assertTrue(mediaState.remoteVideoActive)
        assertEquals(mediaState, mediaState.copy())

        val state =
            CallState(
                conversationId = "c1",
                peerId = 2L,
                chatId = 3L,
                kind = CallKind.AUDIO,
                direction = CallDirection.INCOMING,
                status = CallStatus.ACTIVE,
                peerName = "Боб",
                peerAvatarUrl = "av",
                media = mediaState,
                connectedAtMs = 999L,
                endReason = null,
            )
        assertEquals("c1", state.conversationId)
        assertEquals(2L, state.peerId)
        assertEquals(3L, state.chatId)
        assertEquals(CallKind.AUDIO, state.kind)
        assertEquals(CallDirection.INCOMING, state.direction)
        assertEquals(CallStatus.ACTIVE, state.status)
        assertEquals("Боб", state.peerName)
        assertEquals("av", state.peerAvatarUrl)
        assertEquals(999L, state.connectedAtMs)
        assertNull(state.endReason)
        assertEquals(state, state.copy(endReason = "ok").copy(endReason = null))

        val content =
            object : MediaContent {
                override val size: Long = 3L
                override val previewModel: Any = "model"

                override fun openChannel(): ByteReadChannel = ByteReadChannel("abc".encodeToByteArray())
            }
        val picked = PickedMedia(content, "image/jpeg", "p.jpg", PickedKind.PHOTO)
        assertEquals(3L, picked.size)
        assertEquals("model", picked.content.previewModel)
        assertEquals("image/jpeg", picked.mime)
        assertEquals("p.jpg", picked.fileName)
        assertEquals(PickedKind.PHOTO, picked.kind)

        val voice = RecordedVoice(content, 7)
        assertEquals(7, voice.durationSeconds)

        val oaPhoto = OutAttach.Photo("t1")
        val oaVideo = OutAttach.Video(5L, "t2")
        val oaFile = OutAttach.File(9L)
        val oaVoice = OutAttach.Voice("t3", 4)
        val oaNote = OutAttach.VideoNote("t4", 6)
        assertEquals("t1", oaPhoto.copy().token)
        assertEquals(5L, oaVideo.copy().videoId)
        assertEquals(9L, oaFile.copy().fileId)
        assertEquals(4, oaVoice.copy().durationSeconds)
        assertEquals(6, oaNote.copy().durationSeconds)

        val joinCall = parseMaxLink("max://max.ru/joincall/room42?foo=1#bar") as? MaxLink.JoinCall
        assertEquals("room42", joinCall?.copy()?.id)
        assertNull(parseMaxLink("https://max.ru/joincall/"))

        // Extra net data classes & exceptions
        val candEv = CallEngineEvent.LocalCandidate("c", "0", 1)
        assertEquals("c", candEv.copy().candidate)
        val rvEv = CallEngineEvent.RemoteVideo(true)
        assertTrue(rvEv.copy().active)
        val te = TypingEvent(1L, 2L)
        assertEquals(2L, te.copy().userId)
        val tfd = TwoFaDetails(true, "hint", "a@b.c")
        assertEquals("hint", tfd.copy().hint)
        val priv = Privacy()
        assertEquals(Privacy.ALL, priv.copy().chatsInvite)
        val pseNull = PasswordSetupRequiredException(null)
        assertEquals("Для входа нужен пароль", pseNull.message)
        val pseText = PasswordSetupRequiredException("Нужен облачный пароль")
        assertEquals("Нужен облачный пароль", pseText.serverText)
        assertEquals("timeout", RequestTimeoutException("timeout").message)
    }

    @Test
    fun dataCachesAndPrefsEdgeBranches() {
        val storage = InMemoryStorage()
        val prefs = Prefs(storage)
        prefs.accent = "emerald"
        assertEquals("emerald", prefs.accent)
        assertTrue(Prefs.UI_SCALE_RANGE.contains(1.0f))
        assertTrue(Prefs.FONT_SCALE_RANGE.contains(1.0f))

        val appCache = AppCache(storage)
        assertEquals(emptyMap(), appCache.downloadedFiles())
        appCache.saveDownloadedFiles(mapOf(10L to "/tmp/a.pdf"))
        assertEquals(mapOf(10L to "/tmp/a.pdf"), appCache.downloadedFiles())
        appCache.saveDownloadedFiles(emptyMap())
        assertEquals(emptyMap(), appCache.downloadedFiles())

        // Corrupt JSON in downloadedFiles & drafts & session
        storage.putString("downloaded_files", "{corrupt")
        assertEquals(emptyMap(), appCache.downloadedFiles())
        storage.putString("chat_drafts", "{corrupt")
        assertEquals(emptyMap(), appCache.drafts())
        storage.putString("cache_session", "{corrupt")
        assertNull(appCache.loadSession(1L))
        assertNull(storage.getString("cache_session"))

        val session = CachedSession(userId = 1L)
        assertEquals(1L, session.copy().userId)

        // MessageCache corrupt blob & unsent-only messages deletion
        val msgCache = MessageCache(storage)
        storage.writeBlob("messages_7", "{not-json")
        assertEquals(emptyList(), msgCache.load(7L))
        assertNull(storage.readBlob("messages_7"))

        storage.writeBlob("messages_8", "[]")
        msgCache.save(8L, listOf(Message(id = null, cid = 1L, chatId = 8L, senderId = 1L, text = "local", time = 1L)))
        assertNull(storage.readBlob("messages_8"))

        // RatePrompt non-numeric storage fallback branch
        val ratePrompt = RatePrompt(storage)
        storage.putString("rate_first_seen", "not-a-number")
        assertFalse(ratePrompt.isEligible(100_000_000_000L))
    }

    @Test
    fun msgPackAllWireTypesAndLargeBuffers() {
        // Encode & roundtrip primitives, negative ints, doubles, large strings/arrays/maps
        val mediumStr = "x".repeat(100) // str8
        val largeStr = "y".repeat(700) // str16
        val bigArray = JsonArray((0 until 20).map { JsonPrimitive(it) }) // array16
        val bigMap = JsonObject((0 until 20).associate { "k$it" to JsonPrimitive(it) }) // map16
        val complex =
            buildJsonObject {
                put("null", JsonNull)
                put("true", true)
                put("false", false)
                put("posFix", 42)
                put("negFix", -5)
                put("u8", 200)
                put("u16", 40_000)
                put("u32", 3_000_000_000L)
                put("i8", -100)
                put("i16", -20_000)
                put("i32", -100_000)
                put("i64", -5_000_000_000L)
                put("dbl", 3.25)
                put("s8", mediumStr)
                put("s16", largeStr)
                put("arr16", bigArray)
                put("map16", bigMap)
            }
        val encoded = MsgPack.encode(complex)
        val decoded = MsgPack.decode(encoded).jsonObject
        assertEquals(JsonNull, decoded["null"])
        assertEquals("true", decoded["true"]?.jsonPrimitive?.content)
        assertEquals("false", decoded["false"]?.jsonPrimitive?.content)
        assertEquals(42L, decoded["posFix"]?.jsonPrimitive?.long)
        assertEquals(-5L, decoded["negFix"]?.jsonPrimitive?.long)
        assertEquals(200L, decoded["u8"]?.jsonPrimitive?.long)
        assertEquals(40_000L, decoded["u16"]?.jsonPrimitive?.long)
        assertEquals(3_000_000_000L, decoded["u32"]?.jsonPrimitive?.long)
        assertEquals(-100L, decoded["i8"]?.jsonPrimitive?.long)
        assertEquals(-20_000L, decoded["i16"]?.jsonPrimitive?.long)
        assertEquals(-100_000L, decoded["i32"]?.jsonPrimitive?.long)
        assertEquals(-5_000_000_000L, decoded["i64"]?.jsonPrimitive?.long)
        assertEquals(3.25, decoded["dbl"]?.jsonPrimitive?.double)
        assertEquals(mediumStr, decoded["s8"]?.jsonPrimitive?.content)
        assertEquals(largeStr, decoded["s16"]?.jsonPrimitive?.content)
        assertEquals(20, decoded["arr16"]?.jsonArray?.size)
        assertEquals(20, decoded["map16"]?.jsonObject?.size)

        // str32 (> 65535 bytes) + ByteSink multi-doubling from initial 64 bytes
        val hugeStr = "z".repeat(66_000)
        val hugeEncoded = MsgPack.encode(JsonPrimitive(hugeStr))
        assertEquals(hugeStr, MsgPack.decode(hugeEncoded).jsonPrimitive.content)

        // Hand-crafted wire tags that encoder doesn't emit but decoder supports:
        // bin8 (0xc4), bin16 (0xc5), bin32 (0xc6), float32 (0xca),
        // uint64 positive & overflow (0xcf), map32 (0xdf), array32 (0xdd),
        // fixext 1/2/4/8/16 (0xd4..0xd8), ext8/16/32 (0xc7..0xc9),
        // non-primitive map key, and unknown tag (0xc1).
        assertEquals("hi", MsgPack.decode(byteArrayOf(0xc4.toByte(), 2, 'h'.code.toByte(), 'i'.code.toByte())).jsonPrimitive.content)
        assertEquals(
            "ab",
            MsgPack.decode(byteArrayOf(0xc5.toByte(), 0, 2, 'a'.code.toByte(), 'b'.code.toByte())).jsonPrimitive.content,
        )
        assertEquals(
            "cd",
            MsgPack.decode(byteArrayOf(0xc6.toByte(), 0, 0, 0, 2, 'c'.code.toByte(), 'd'.code.toByte())).jsonPrimitive.content,
        )
        val f32Bits = 1.5f.toRawBits()
        val f32Bytes =
            byteArrayOf(
                0xca.toByte(),
                (f32Bits ushr 24).toByte(),
                (f32Bits ushr 16).toByte(),
                (f32Bits ushr 8).toByte(),
                f32Bits.toByte(),
            )
        assertEquals(1.5, MsgPack.decode(f32Bytes).jsonPrimitive.double)

        // uint64 positive & uint64 > Long.MAX_VALUE (stored as decimal ULong string)
        val u64Pos = byteArrayOf(0xcf.toByte(), 0, 0, 0, 0, 0, 0, 0, 7)
        assertEquals(7L, MsgPack.decode(u64Pos).jsonPrimitive.long)
        val u64Big = byteArrayOf(0xcf.toByte(), 0xff.toByte(), 0, 0, 0, 0, 0, 0, 1)
        assertTrue(MsgPack.decode(u64Big).jsonPrimitive.isString)

        // map32 with 1 entry whose key is an array (non-primitive key branch)
        val map32NonPrimKey =
            byteArrayOf(
                0xdf.toByte(),
                0,
                0,
                0,
                1, // map32 size 1
                0x91.toByte(),
                1, // key = [1]
                2, // value = 2
            )
        assertEquals(
            2L,
            MsgPack
                .decode(map32NonPrimKey)
                .jsonObject["[1]"]
                ?.jsonPrimitive
                ?.long,
        )

        // array32 containing all extension types + unknown 0xc1
        val extArray =
            byteArrayOf(
                0xdd.toByte(),
                0,
                0,
                0,
                9, // array32 of 9 elements
                0xd4.toByte(),
                1,
                0x11, // fixext1
                0xd5.toByte(),
                1,
                1,
                2, // fixext2
                0xd6.toByte(),
                1,
                1,
                2,
                3,
                4, // fixext4
                0xd7.toByte(),
                1,
                1,
                2,
                3,
                4,
                5,
                6,
                7,
                8, // fixext8
                0xd8.toByte(),
                1,
                1,
                2,
                3,
                4,
                5,
                6,
                7,
                8,
                9,
                10,
                11,
                12,
                13,
                14,
                15,
                16, // fixext16
                0xc7.toByte(),
                1,
                9,
                0x42, // ext8 (len=1)
                0xc8.toByte(),
                0,
                1,
                9,
                0x42, // ext16 (len=1)
                0xc9.toByte(),
                0,
                0,
                0,
                1,
                9,
                0x42, // ext32 (len=1)
                0xc1.toByte(), // never-used MessagePack tag -> JsonNull
            )
        val decodedExts = MsgPack.decode(extArray).jsonArray
        assertEquals(9, decodedExts.size)
        assertTrue(decodedExts.all { it is JsonNull })
    }

    @Test
    fun lz4ExtendedLiteralAndExtendedMatchLengths() {
        // Build an LZ4 block with:
        // 1) 280 literal 'A' bytes: token high nibble = 15, extra literal len = 255, 10
        // 2) match of offset=1, matchLen = 600 (token low nibble = 15 => 19 + 255 + 255 + 71)
        // Total output = 880 'A' bytes from ~290 input bytes -> also exercises buffer doubling!
        val block = ArrayList<Byte>()
        block.add(0xff.toByte()) // high=15, low=15
        block.add(255.toByte())
        block.add(10.toByte()) // 15 + 255 + 10 = 280 literals
        repeat(280) { block.add('A'.code.toByte()) }
        block.add(1) // offset low byte = 1
        block.add(0) // offset high byte = 0
        block.add(255.toByte())
        block.add(255.toByte())
        block.add(71.toByte()) // 4 + 15 + 255 + 255 + 71 = 600 match bytes
        val out = Lz4.decompressBlock(block.toByteArray())
        assertEquals(880, out.size)
        assertTrue(out.all { it == 'A'.code.toByte() })
    }

    @OptIn(ExperimentalEncodingApi::class)
    @Test
    fun authAttestAndCallSetupParserFallbackBranches() {
        // AuthAttest rejects phone strings >= 32 bytes (fixstr limit)
        val mode = AuthAttest.mode(12345L, "dev-1")
        assertFailsWith<IllegalArgumentException> {
            AuthAttest.startAuthPayload(mode, "7".repeat(40))
        }

        // CallSetupParser minimal JSON without optional fields -> exercises all fallback branches
        val minimal = parseInternalCallerParams("fallback-conv", "{}")
        assertEquals("fallback-conv", minimal.conversationId)
        assertEquals(0L, minimal.internalId)
        assertEquals("", minimal.externalId)
        assertEquals("", minimal.wsEndpoint)
        assertNull(minimal.wtEndpoint)
        assertEquals(emptyList(), minimal.iceServers)

        // parseVcp with minimal JSON `{}` encoded as uncompressed LZ4 literals block
        val rawJson = """{"wte":"https://wt.example"}""".encodeToByteArray()
        val lz4LiteralOnly =
            if (rawJson.size < 15) {
                byteArrayOf((rawJson.size shl 4).toByte()) + rawJson
            } else {
                byteArrayOf(0xf0.toByte(), (rawJson.size - 15).toByte()) + rawJson
            }
        val b64Unpadded = Base64.Default.encode(lz4LiteralOnly).trimEnd('=')
        val vcpSetup = parseVcp("conv-9", "${rawJson.size}:$b64Unpadded")
        assertEquals("conv-9", vcpSetup.conversationId)
        assertEquals(0L, vcpSetup.internalId)
        assertEquals("https://wt.example", vcpSetup.wtEndpoint)
        assertEquals(emptyList(), vcpSetup.iceServers)
    }
}
