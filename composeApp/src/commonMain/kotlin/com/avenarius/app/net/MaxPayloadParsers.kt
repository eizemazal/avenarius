package com.avenarius.app.net

import com.avenarius.app.model.BotButton
import com.avenarius.app.model.ChatFolder
import com.avenarius.app.model.ContactCard
import com.avenarius.app.model.FileAttach
import com.avenarius.app.model.GeoPoint
import com.avenarius.app.model.LinkPreview
import com.avenarius.app.model.MediaAttach
import com.avenarius.app.model.MediaType
import com.avenarius.app.model.Message
import com.avenarius.app.model.MessageStatus
import com.avenarius.app.model.Poll
import com.avenarius.app.model.PollAnswer
import com.avenarius.app.model.Reaction
import com.avenarius.app.model.ReplyInfo
import com.avenarius.app.model.ServiceEvent
import com.avenarius.app.model.Sticker
import com.avenarius.app.model.StickerSet
import com.avenarius.app.model.TextSpan
import com.avenarius.app.model.UserInfo
import com.avenarius.app.model.VoiceAttach
import com.avenarius.app.util.formatElapsedDuration
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.http.ContentType
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * Parses a chat `participants` object into per-user read marks (userId → ms), leaving
 * out [myId] — our own mark says nothing about who read our messages. Entries with a
 * non-numeric key or value are skipped rather than failing the whole chat.
 */
internal fun JsonObject.toReadMarks(myId: Long): Map<Long, Long> =
    entries
        .mapNotNull { (key, value) ->
            val userId = key.toLongOrNull()?.takeIf { it != myId } ?: return@mapNotNull null
            val mark = value.jsonPrimitive.longOrNullSafe() ?: return@mapNotNull null
            userId to mark
        }.toMap()

/**
 * A file name fit for the upload's `Content-Disposition`.
 *
 * The value goes into the header unquoted, exactly as the official client sends it:
 * the server stores whatever follows `filename=`, so quoting it once made every
 * uploaded document arrive called `"doc.pdf"` — quotes and all — which in turn hid
 * its extension from the phone when opening it. Quotes and line breaks are stripped
 * (the latter would also let a name inject headers).
 */
internal fun headerFileName(fileName: String): String =
    fileName
        // Cut at a line break rather than deleting it: that both stops a name from
        // injecting a header and leaves something sensible behind.
        .substringBefore('\r')
        .substringBefore('\n')
        .replace("\"", "")
        .trim()
        .ifBlank { "file" }

/**
 * Cleans a file name received from the server. Older uploads (ours included) were
 * labelled with a quoted `filename=`, and those quotes became part of the stored
 * name — so they are trimmed off here rather than reaching the UI, the saved file's
 * name, or the extension that decides which app opens it.
 */
internal fun String.cleanFileName(): String = trim().removeSurrounding("\"").trim()

/**
 * Picks a playable link out of an AUDIO_PLAY reply.
 *
 * The reply carries three of them — opus, m4a and mp3 (the official client's own
 * response class names exactly those three) — but their key names aren't recoverable,
 * since that parser is compiled away. So a link is identified by what it looks like
 * rather than what it is called. m4a is preferred: it is the format Android's
 * MediaPlayer handles most reliably, with mp3 next and opus last.
 */
internal fun JsonObject.audioLink(): String? {
    val links = mutableListOf<String>()

    fun collect(obj: JsonObject) {
        obj.values.forEach { value ->
            when (value) {
                is JsonPrimitive -> value.contentOrNullSafe()?.let { if (it.startsWith("http")) links += it }
                is JsonObject -> collect(value)
                else -> Unit
            }
        }
    }
    collect(this)
    return links.firstOrNull { it.contains(".m4a") }
        ?: links.firstOrNull { it.contains(".mp3") }
        ?: links.firstOrNull()
}

/**
 * The `duration` of an audio attach, in seconds.
 *
 * The wire value is milliseconds. An earlier version guessed the unit from the
 * magnitude, which misread every clip under 3.6 seconds — a two-second message came
 * out as 33:20.
 */
internal fun audioDurationSeconds(raw: Long?): Int = ((raw ?: 0L) / 1000).toInt()

/**
 * The server's amplitude sketch, normalised to 0..1.
 *
 * It arrives as a list of numbers whose scale isn't fixed, so it is scaled by its
 * own peak — the shape is what the bubble draws, not the absolute values.
 */
internal fun parseWaveform(raw: JsonElement?): List<Float> {
    val values =
        (raw as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNullSafe()?.toFloatOrNull() }
            ?.takeIf { it.isNotEmpty() } ?: return emptyList()
    val peak = values.max()
    if (peak <= 0f) return emptyList()
    return values.map { (it / peak).coerceIn(0f, 1f) }
}

/** [mime] as a content type, falling back to octet-stream if it doesn't parse. */
internal fun contentTypeOf(mime: String): ContentType =
    runCatching { ContentType.parse(mime) }.getOrDefault(ContentType.Application.OctetStream)

/**
 * A minimal client for the "Max" messenger MOBILE protocol.
 *
 * Unlike the web client (JSON over WebSocket, QR login only), the mobile protocol
 * runs over a raw TLS connection with binary-framed, MessagePack-encoded payloads
 * (see [MobileTransport]) and — crucially — supports phone + SMS login, exactly
 * like the official Android app.
 *
 * Everything here is platform-independent (commonMain) and shared by the Android
 * and desktop clients; only [TlsSocket] differs per platform.
 */

internal fun defaultMaxHttpClient(): HttpClient =
    HttpClient {
        install(HttpTimeout) {
            connectTimeoutMillis = 30_000
            socketTimeoutMillis = 60_000
            requestTimeoutMillis = 60_000
        }
    }

/** The message hits of a MSG_SEARCH / CHAT_SEARCH reply; results without a message (chats, channels) are skipped. */
internal fun MaxClient.parseMessageHits(
    payload: JsonObject,
    chatId: Long?,
): List<MessageHit> =
    (payload["result"] as? JsonArray).orEmptyList().mapNotNull { el ->
        val o = el as? JsonObject ?: return@mapNotNull null
        val chat = o["chat"] as? JsonObject
        val cid =
            (o["chatId"] as? JsonPrimitive)?.longOrNullSafe()
                ?: (chat?.get("id") as? JsonPrimitive)?.longOrNullSafe()
                ?: chatId
                ?: return@mapNotNull null
        val message = (o["message"] as? JsonObject)?.let { parseMessage(it, cid) } ?: return@mapNotNull null
        MessageHit(message, chat?.let { parseChat(it, emptyMap()) })
    }

internal fun MaxClient.parseMessage(
    obj: JsonObject,
    chatId: Long,
): Message? {
    // A forwarded message carries its real content (text + attaches) inside
    // link.message; the outer object is empty. Parse content from there, but keep
    // the outer id/sender/time/status (sender = who forwarded it).
    val link = obj["link"] as? JsonObject
    val linkType = link?.get("type")?.jsonPrimitive?.contentOrNullSafe()
    val forwardObj = if (linkType == "FORWARD") link["message"] as? JsonObject else null
    val content = forwardObj ?: obj
    val forwardedFrom = forwardObj?.get("sender")?.jsonPrimitive?.longOrNullSafe()

    val baseText = localize(content["text"]?.jsonPrimitive?.contentOrNullSafe() ?: "")
    val attaches = content["attaches"]?.jsonArray.orEmptyList()
    // Formatting runs (`elements`): {type, from (absent = 0), length, attributes:{url}}.
    // Offsets index the server's text, so they are dropped if we replaced it.
    val spans =
        if (baseText != content["text"]?.jsonPrimitive?.contentOrNullSafe()) {
            emptyList()
        } else {
            (content["elements"] as? JsonArray).orEmptyList().mapNotNull { el ->
                val e = el as? JsonObject ?: return@mapNotNull null
                val type = e["type"]?.jsonPrimitive?.contentOrNullSafe() ?: return@mapNotNull null
                val length = e["length"]?.jsonPrimitive?.intOrNullSafe() ?: return@mapNotNull null
                TextSpan(
                    type = type,
                    from = e["from"]?.jsonPrimitive?.intOrNullSafe() ?: 0,
                    length = length,
                    url = (e["attributes"] as? JsonObject)?.get("url")?.jsonPrimitive?.contentOrNullSafe(),
                )
            }
        }
    // A bot's buttons: {callbackId, keyboard: {buttons: rows of {text, type, url?, payload?…}}}.
    val keyboard =
        attaches.firstNotNullOfOrNull { el ->
            (el as? JsonObject)?.takeIf { it["_type"]?.jsonPrimitive?.contentOrNullSafe() == "INLINE_KEYBOARD" }
        }
    val callbackId = keyboard?.get("callbackId")?.jsonPrimitive?.contentOrNullSafe()
    val buttons =
        ((keyboard?.get("keyboard") as? JsonObject)?.get("buttons") as? JsonArray)
            .orEmptyList()
            .mapNotNull { row ->
                (row as? JsonArray)
                    ?.mapNotNull { btn ->
                        val o = btn as? JsonObject ?: return@mapNotNull null
                        val label = o["text"]?.jsonPrimitive?.contentOrNullSafe()?.ifBlank { null } ?: return@mapNotNull null
                        BotButton(
                            text = label,
                            url = o["url"]?.jsonPrimitive?.contentOrNullSafe()?.ifBlank { null },
                            type = o["type"]?.jsonPrimitive?.contentOrNullSafe(),
                            payload = o["payload"]?.jsonPrimitive?.contentOrNullSafe(),
                            callbackId = callbackId,
                        )
                    }?.ifEmpty { null }
            }
    // `url` is the sticker's still image for every kind; a LOTTIE one also has a
    // `lottieUrl` (Lottie JSON) we can't play, so the still stands in for it.
    val stickerUrl =
        attaches.firstNotNullOfOrNull { el ->
            (el as? JsonObject)
                ?.takeIf { it["_type"]?.jsonPrimitive?.contentOrNullSafe() == "STICKER" }
                ?.let { (it["url"] ?: it["baseUrl"])?.jsonPrimitive?.contentOrNullSafe() }
        }
    // A SHARE attach is a link preview: {url, title, description, image:{url}}.
    val linkPreview =
        attaches.firstNotNullOfOrNull { el ->
            val a = el.jsonObject
            if (a["_type"]?.jsonPrimitive?.contentOrNullSafe() != "SHARE") {
                null
            } else {
                val u = (a["url"] ?: a["link"])?.jsonPrimitive?.contentOrNullSafe()
                if (u.isNullOrBlank()) {
                    null
                } else {
                    LinkPreview(
                        url = u,
                        title = a["title"]?.jsonPrimitive?.contentOrNullSafe()?.ifBlank { null },
                        description = a["description"]?.jsonPrimitive?.contentOrNullSafe()?.ifBlank { null },
                        imageUrl =
                            a["image"]
                                ?.jsonObject
                                ?.get("url")
                                ?.jsonPrimitive
                                ?.contentOrNullSafe(),
                    )
                }
            }
        }

    val poll =
        attaches.firstNotNullOfOrNull { el ->
            (el as? JsonObject)?.takeIf { it["_type"]?.jsonPrimitive?.contentOrNullSafe() == "POLL" }?.let(::parsePoll)
        }

    fun JsonObject.typed(type: String) = takeIf { it["_type"]?.jsonPrimitive?.contentOrNullSafe() == type }
    val location =
        attaches.firstNotNullOfOrNull { el ->
            val a = (el as? JsonObject)?.typed("LOCATION") ?: return@firstNotNullOfOrNull null
            val lat = a["latitude"]?.jsonPrimitive?.contentOrNullSafe()?.toDoubleOrNull() ?: return@firstNotNullOfOrNull null
            val lon = a["longitude"]?.jsonPrimitive?.contentOrNullSafe()?.toDoubleOrNull() ?: return@firstNotNullOfOrNull null
            GeoPoint(lat, lon)
        }
    val contact =
        attaches.firstNotNullOfOrNull { el ->
            val a = (el as? JsonObject)?.typed("CONTACT") ?: return@firstNotNullOfOrNull null
            val vcf = a["vcfBody"]?.jsonPrimitive?.contentOrNullSafe()
            val name =
                a["name"]?.jsonPrimitive?.contentOrNullSafe()?.ifBlank { null }
                    ?: listOfNotNull(a["firstName"], a["lastName"])
                        .mapNotNull { it.jsonPrimitive.contentOrNullSafe() }
                        .joinToString(" ")
                        .ifBlank { null }
                    ?: vcf?.let {
                        Regex("""(?m)^FN[^:]*:(.+)$""")
                            .find(it)
                            ?.groupValues
                            ?.get(1)
                            ?.trim()
                    }
                    ?: "Контакт"
            ContactCard(
                userId = a["contactId"]?.jsonPrimitive?.longOrNullSafe() ?: 0L,
                name = name,
                phone =
                    a["phone"]?.jsonPrimitive?.contentOrNullSafe()?.ifBlank { null }
                        ?: vcf?.let {
                            Regex("""(?m)^TEL[^:]*:(.+)$""")
                                .find(it)
                                ?.groupValues
                                ?.get(1)
                                ?.trim()
                        },
            )
        }
    // Images/videos we render inline (PHOTO baseUrl, VIDEO thumbnail).
    val media =
        attaches.mapNotNull { el ->
            val a = el.jsonObject
            val w = a["width"]?.jsonPrimitive?.intOrNullSafe() ?: 0
            val h = a["height"]?.jsonPrimitive?.intOrNullSafe() ?: 0
            when (a["_type"]?.jsonPrimitive?.contentOrNullSafe()) {
                "PHOTO" ->
                    a["baseUrl"]
                        ?.jsonPrimitive
                        ?.contentOrNullSafe()
                        ?.let { MediaAttach(MediaType.PHOTO, it, w, h) }
                "VIDEO" ->
                    a["thumbnail"]
                        ?.jsonPrimitive
                        ?.contentOrNullSafe()
                        ?.let {
                            MediaAttach(
                                type = MediaType.VIDEO,
                                url = it,
                                width = w,
                                height = h,
                                videoId = a["videoId"]?.jsonPrimitive?.longOrNullSafe() ?: 0L,
                                durationSec = a["duration"]?.jsonPrimitive?.intOrNullSafe() ?: 0,
                                // A round video message carries a videoType; an
                                // unexpected value simply renders as a plain video.
                                isVideoNote =
                                    a["videoType"]?.jsonPrimitive?.intOrNullSafe() == MaxClient.VIDEO_TYPE_VIDEO_NOTE,
                            )
                        }
                else -> null
            }
        }
    // Downloadable file attachments (rendered as tappable rows, not text).
    val files =
        attaches.mapNotNull { el ->
            val a = el.jsonObject
            if (a["_type"]?.jsonPrimitive?.contentOrNullSafe() != "FILE") {
                null
            } else {
                val fileId = a["fileId"]?.jsonPrimitive?.longOrNullSafe() ?: return@mapNotNull null
                FileAttach(
                    fileId = fileId,
                    name =
                        a["name"]
                            ?.jsonPrimitive
                            ?.contentOrNullSafe()
                            ?.cleanFileName()
                            ?.ifBlank { null }
                            ?: "Файл",
                    size = a["size"]?.jsonPrimitive?.longOrNullSafe() ?: 0L,
                )
            }
        }
    val voice =
        attaches.firstNotNullOfOrNull { el ->
            val a = el.jsonObject
            if (a["_type"]?.jsonPrimitive?.contentOrNullSafe() != "AUDIO") return@firstNotNullOfOrNull null
            val audioId = a["audioId"]?.jsonPrimitive?.longOrNullSafe() ?: return@firstNotNullOfOrNull null
            VoiceAttach(
                audioId = audioId,
                durationSeconds = audioDurationSeconds(a["duration"]?.jsonPrimitive?.longOrNullSafe()),
                waveform = parseWaveform(a["wave"]),
                token = a["token"]?.jsonPrimitive?.contentOrNullSafe(),
            )
        }
    // Non-renderable attaches still get a text label so they aren't invisible.
    // For SHARE we surface the actual URL/title so it renders as a tappable link.
    val mediaLabel =
        attaches.firstNotNullOfOrNull { el ->
            val a = el.jsonObject
            when (a["_type"]?.jsonPrimitive?.contentOrNullSafe()) {
                // Only as a stand-in: a voice attach we could parse gets a real
                // bubble instead, and its chat-list line comes from previewLabel().
                "AUDIO" -> if (voice == null) "🎵 Голосовое сообщение" else null
                else -> null
            }
        }
    // System/service messages carry a CONTROL attach: an `event` (new/add/remove/
    // join/leave/title/…), the `userId` who acted, affected `userIds`, and maybe
    // a `title` or a ready-made `message`/`shortMessage` text.
    val control =
        attaches.firstNotNullOfOrNull { el ->
            val a = el.jsonObject
            if (a["_type"]?.jsonPrimitive?.contentOrNullSafe() == "CONTROL") a else null
        }
    val controlText = control?.let { (it["message"] ?: it["shortMessage"])?.jsonPrimitive?.contentOrNullSafe() }
    val service =
        control?.get("event")?.jsonPrimitive?.contentOrNullSafe()?.let { event ->
            ServiceEvent(
                event = event,
                actorId =
                    control["userId"]?.jsonPrimitive?.longOrNullSafe()
                        ?: obj["sender"]?.jsonPrimitive?.longOrNullSafe() ?: 0L,
                userIds =
                    control["userIds"]
                        ?.jsonArray
                        .orEmptyList()
                        .mapNotNull { it.jsonPrimitive.longOrNullSafe() },
                title = control["title"]?.jsonPrimitive?.contentOrNullSafe()?.ifBlank { null },
                message = controlText?.ifBlank { null },
            )
        }
    // A CALL attach is a call-history entry: {callType, hangupType, duration(ms), contactIds}.
    // It carries no text, so without a label the bubble renders empty.
    val callLabel =
        attaches
            .firstNotNullOfOrNull { el ->
                el.jsonObject.takeIf { it["_type"]?.jsonPrimitive?.contentOrNullSafe() == "CALL" }
            }?.let { a ->
                val isVideo = a["callType"]?.jsonPrimitive?.contentOrNullSafe() == "VIDEO"
                val kind = if (isVideo) "видеозвонок" else "звонок"
                val durMs = a["duration"]?.jsonPrimitive?.longOrNullSafe() ?: 0L
                val outgoing = (obj["sender"]?.jsonPrimitive?.longOrNullSafe() ?: 0L) == myId
                when {
                    durMs > 0 -> {
                        val mmss = formatElapsedDuration(durMs / 1000L)
                        (if (outgoing) "Исходящий $kind" else "Входящий $kind") + " · $mmss"
                    }
                    outgoing -> "Отменённый $kind"
                    else -> "Пропущенный $kind"
                }.replaceFirstChar { it.uppercase() }
            }
    // A call entry renders as a centered system chip (see [service]), never an
    // editable/repliable bubble — so it does NOT go into the message text.
    val callService =
        callLabel?.let {
            ServiceEvent(
                event = "call",
                actorId = obj["sender"]?.jsonPrimitive?.longOrNullSafe() ?: 0L,
                message = it,
            )
        }
    val text =
        buildString {
            append(if (baseText.isNotEmpty()) baseText else (controlText ?: ""))
            if (mediaLabel != null) {
                if (isNotEmpty()) append('\n')
                append(mediaLabel)
            }
        }
    val sender = obj["sender"]?.jsonPrimitive?.longOrNullSafe() ?: 0L
    val time = obj["time"]?.jsonPrimitive?.longOrNullSafe() ?: 0L
    val id = obj["id"]?.jsonPrimitive?.contentOrNullSafe()
    val cid = obj["cid"]?.jsonPrimitive?.longOrNullSafe()
    // Server `status`: 3 == READ (per the maxplus reference), otherwise treat as SENT.
    val status =
        when (obj["status"]?.jsonPrimitive?.intOrNullSafe()) {
            null -> MessageStatus.UNKNOWN
            3 -> MessageStatus.READ
            else -> MessageStatus.SENT
        }
    val reactions = parseReactions(obj["reactionInfo"]?.jsonObject)
    // A reply carries the quoted message inline under link.message (type REPLY).
    val replyTo =
        (obj["link"] as? JsonObject)
            ?.takeIf { it["type"]?.jsonPrimitive?.contentOrNullSafe() == "REPLY" }
            ?.get("message")
            ?.let { it as? JsonObject }
            ?.let { q ->
                ReplyInfo(
                    messageId = q["id"]?.jsonPrimitive?.contentOrNullSafe(),
                    senderId = q["sender"]?.jsonPrimitive?.longOrNullSafe() ?: 0L,
                    text = localize(q["text"]?.jsonPrimitive?.contentOrNullSafe() ?: "").ifBlank { "Вложение" },
                )
            }
    // A CONTROL service event takes precedence; otherwise a call entry is its own
    // service chip.
    val effectiveService = service ?: callService
    // Skip empty service messages with no text, no media and no id.
    if (text.isEmpty() &&
        media.isEmpty() &&
        files.isEmpty() &&
        linkPreview == null &&
        effectiveService == null &&
        stickerUrl == null &&
        poll == null &&
        location == null &&
        contact == null &&
        id == null
    ) {
        return null
    }
    return Message(
        id = id,
        cid = cid,
        chatId = chatId,
        senderId = sender,
        text = text,
        time = time,
        status = status,
        media = media,
        reactions = reactions,
        replyTo = replyTo,
        files = files,
        forwardedFrom = forwardedFrom,
        linkPreview = linkPreview,
        service = effectiveService,
        voice = voice,
        edited = content["status"]?.jsonPrimitive?.contentOrNullSafe() == "EDITED",
        spans = spans,
        buttons = buttons,
        stickerUrl = stickerUrl,
        views = (obj["stats"] as? JsonObject)?.get("views")?.jsonPrimitive?.intOrNullSafe() ?: 0,
        poll = poll,
        location = location,
        contact = contact,
    )
}

/**
 * Parses `reactionInfo = {counters:[{reaction, count}], totalCount, yourReaction}`.
 * `reaction`/`yourReaction` may be a bare emoji string or an object with an `id`.
 */
internal fun parseReactions(info: JsonObject?): List<Reaction> {
    if (info == null) return emptyList()
    val mine = emojiOf(info["yourReaction"])
    return info["counters"]
        ?.jsonArray
        .orEmptyList()
        .mapNotNull { el ->
            val c = el.jsonObject
            val emoji = emojiOf(c["reaction"]) ?: return@mapNotNull null
            val count = c["count"]?.jsonPrimitive?.intOrNullSafe() ?: 0
            Reaction(emoji, count, mine = emoji == mine)
        }
}

/** Formatting runs in the wire shape: `{type, from, length, attributes: {url}?}` (UTF-16 offsets, as Kotlin's). */
internal fun List<TextSpan>.toElements(): JsonArray =
    buildJsonArray {
        forEach { span ->
            addJsonObject {
                put("type", span.type)
                put("from", span.from)
                put("length", span.length)
                span.url?.let { url -> putJsonObject("attributes") { put("url", url) } }
            }
        }
    }

/** A POLL attach: {pollId, title, settings, answers: [{answerId, text}], state}. */
internal fun parsePoll(a: JsonObject): Poll? {
    val pollId = a["pollId"]?.jsonPrimitive?.longOrNullSafe() ?: return null
    val answers =
        (a["answers"] as? JsonArray).orEmptyList().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            PollAnswer(
                o["answerId"]?.jsonPrimitive?.intOrNullSafe() ?: return@mapNotNull null,
                o["text"]?.jsonPrimitive?.contentOrNullSafe() ?: "",
            )
        }
    return Poll(
        pollId = pollId,
        title = a["title"]?.jsonPrimitive?.contentOrNullSafe() ?: "",
        settings = a["settings"]?.jsonPrimitive?.intOrNullSafe() ?: 0,
        answers = answers,
    ).withState(a["state"] as? JsonObject)
}

/**
 * [state] = {total, result: [{answerId, voteCount, options}]} applied to this poll; bit 1 of
 * `options` marks the answer we voted for. A missing state leaves the poll as it is.
 */
internal fun Poll.withState(state: JsonObject?): Poll {
    if (state == null) return this
    val results =
        (state["result"] as? JsonArray)
            .orEmptyList()
            .mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                (o["answerId"]?.jsonPrimitive?.intOrNullSafe() ?: return@mapNotNull null) to o
            }.toMap()
    return copy(
        total = state["total"]?.jsonPrimitive?.intOrNullSafe() ?: total,
        answers =
            answers.map { a ->
                val r = results[a.id]
                a.copy(
                    votes = r?.get("voteCount")?.jsonPrimitive?.intOrNullSafe() ?: 0,
                    mine = ((r?.get("options")?.jsonPrimitive?.intOrNullSafe() ?: 0) and 1) != 0,
                )
            },
    )
}

internal fun idsIn(el: JsonElement?): List<Long> =
    (el as? JsonArray).orEmptyList().mapNotNull { e ->
        (e as? JsonPrimitive)?.longOrNullSafe()
            ?: (e as? JsonObject)?.let { o -> (o["id"] ?: o["stickerId"]) as? JsonPrimitive }?.longOrNullSafe()
    }

/**
 * An ASSETS_UPDATE (STICKER) reply: every sticker-set id in section order, and the recent
 * stickers' ids (a RECENTS section, or `recentsList`).
 */
internal fun parseStickerSections(p: JsonObject): Pair<List<Long>, List<Long>> {
    val sections = (p["sections"] as? JsonArray).orEmptyList().filterIsInstance<JsonObject>()
    val sets = sections.flatMap { idsIn(it["stickerSets"]) }.distinct()
    val recents = sections.filter { (it["type"] as? JsonPrimitive)?.contentOrNullSafe() == "RECENTS" }.flatMap { idsIn(it["stickers"]) }
    return sets to (recents + idsIn(p["recentsList"])).distinct()
}

/** ASSETS_GET_BY_IDS (STICKER_SET): `{stickerSets: [{id, name, iconUrl, stickers: [ids]}]}`. */
internal fun parseStickerSets(p: JsonObject): List<StickerSet> =
    (p["stickerSets"] as? JsonArray).orEmptyList().mapNotNull { el ->
        val o = el as? JsonObject ?: return@mapNotNull null
        StickerSet(
            id = (o["id"] as? JsonPrimitive)?.longOrNullSafe() ?: return@mapNotNull null,
            name = (o["name"] as? JsonPrimitive)?.contentOrNullSafe() ?: "",
            iconUrl = (o["iconUrl"] as? JsonPrimitive)?.contentOrNullSafe()?.ifBlank { null },
            stickerIds = idsIn(o["stickers"]),
        )
    }

/** ASSETS_GET_BY_IDS (STICKER): stickers with a still image; `url` is that image for every kind. */
internal fun parseStickers(p: JsonObject): List<Sticker> =
    (p["stickers"] as? JsonArray).orEmptyList().mapNotNull { el ->
        val o = el as? JsonObject ?: return@mapNotNull null
        Sticker(
            id = (o["id"] as? JsonPrimitive)?.longOrNullSafe() ?: return@mapNotNull null,
            url = (o["url"] as? JsonPrimitive)?.contentOrNullSafe()?.ifBlank { null } ?: return@mapNotNull null,
        )
    }

// The keys of a per-chat CONFIG entry (OFF-25 dc2 o=15 writes them; ss2 reads them back).
internal val CHAT_SETTING_KEYS = setOf("dontDisturbUntil", "favIndex", "sound", "vibr", "led")

/**
 * One chat's entry for a CONFIG (op 22) `settings.chats` write, as the official builder makes it: always
 * `dontDisturbUntil`, `sound`, `vibr` and `led` (false when unknown), and `favIndex` when it has one. Starts
 * from [stored], the chat's `config.chats.<id>` as last known, and sets [key] to [value].
 */
internal fun chatSettingsEntry(
    stored: JsonObject?,
    key: String,
    value: Long,
): JsonObject {
    val kept = stored.orEmpty().filter { (k, v) -> k in CHAT_SETTING_KEYS && v is JsonPrimitive && v !is JsonNull }
    val defaults =
        mapOf(
            "dontDisturbUntil" to JsonPrimitive(0),
            "sound" to JsonPrimitive(false),
            "vibr" to JsonPrimitive(false),
            "led" to JsonPrimitive(false),
        )
    return JsonObject(defaults + kept + (key to JsonPrimitive(value)))
}

/** Folders from a FOLDERS_GET reply (`folders`) or a push/update reply (`folder`), with `foldersOrder` when sent. */
internal fun parseFolders(p: JsonObject): FoldersUpdate {
    fun ids(el: JsonElement?) = (el as? JsonArray).orEmptyList().mapNotNull { (it as? JsonPrimitive)?.longOrNullSafe() }
    val folders =
        ((p["folders"] as? JsonArray).orEmptyList() + listOfNotNull(p["folder"])).mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            ChatFolder(
                id = (o["id"] as? JsonPrimitive)?.contentOrNullSafe()?.ifBlank { null } ?: return@mapNotNull null,
                title = (o["title"] as? JsonPrimitive)?.contentOrNullSafe() ?: "",
                include = ids(o["include"]),
                favorites = ids(o["favorites"]),
                filters = o["filters"] as? JsonArray ?: JsonArray(emptyList()),
                options = o["options"] as? JsonArray ?: JsonArray(emptyList()),
            )
        }
    val order = (p["foldersOrder"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNullSafe() }
    return FoldersUpdate(folders, order)
}

/** A reaction's emoji: a bare string, or an object with an `id` (or `reaction`). */
internal fun emojiOf(node: JsonElement?): String? =
    when (node) {
        is JsonObject -> node["id"]?.jsonPrimitive?.contentOrNullSafe() ?: node["reaction"]?.jsonPrimitive?.contentOrNullSafe()
        else -> (node as? JsonPrimitive)?.contentOrNullSafe()
    }

/** Extracts tokenAttrs.LOGIN.token if present. */
internal fun JsonObject.loginToken(): String? =
    this["tokenAttrs"]
        ?.jsonObject
        ?.get("LOGIN")
        ?.jsonObject
        ?.get("token")
        ?.jsonPrimitive
        ?.contentOrNullSafe()

/** Extracts tokenAttrs.REGISTER.token if present (returned for unregistered phones). */
internal fun JsonObject.registerToken(): String? =
    this["tokenAttrs"]
        ?.jsonObject
        ?.get("REGISTER")
        ?.jsonObject
        ?.get("token")
        ?.jsonPrimitive
        ?.contentOrNullSafe()

/** The id of the first server-offered preset avatar, if any. */
internal fun JsonObject.firstPresetAvatarId(): Long? =
    this["presetAvatars"]
        ?.jsonArray
        ?.firstOrNull()
        ?.jsonObject
        ?.get("avatars")
        ?.jsonArray
        ?.firstOrNull()
        ?.jsonObject
        ?.get("id")
        ?.jsonPrimitive
        ?.longOrNullSafe()

/** Extracts the 2FA challenge trackId (passwordChallenge may be a string or an object). */
internal fun JsonObject.passwordTrackId(): String? {
    val challenge = this["passwordChallenge"] ?: return null
    (challenge as? JsonObject)?.let { obj ->
        return (obj["trackId"] ?: obj["track_id"])?.jsonPrimitive?.contentOrNullSafe()
    }
    return challenge.jsonPrimitive.contentOrNullSafe()
}

/** Optional password hint from the passwordChallenge. */
internal fun JsonObject.passwordHint(): String? =
    (this["passwordChallenge"] as? JsonObject)?.get("hint")?.jsonPrimitive?.contentOrNullSafe()

/** Masked recovery e-mail from the passwordChallenge (shown so the user knows recovery exists). */
internal fun JsonObject.passwordEmail(): String? =
    (this["passwordChallenge"] as? JsonObject)?.get("email")?.jsonPrimitive?.contentOrNullSafe()

/** The server's dotted error code (`error` field), e.g. `login.token`, if this is an error reply. */
internal fun JsonObject.errorCode(): String? = (this["error"] as? JsonPrimitive)?.contentOrNullSafe()

/** True for an error frame's payload: `{error, message, localizedMessage?}`. */
internal fun JsonObject.isErrorReply(): Boolean = errorCode() != null || this["message"] != null || this["localizedMessage"] != null

/** Maps the server's localization-key placeholders and raw English refusals to Russian text. */
internal val LOCALIZED_TEXT =
    mapOf(
        "welcome.saved.dialog.message" to "Добро пожаловать! Здесь хранятся ваши сохранённые сообщения.",
        "Can't start chat. Profile is limited" to
            "Нельзя начать чат: профиль ограничен настройками приватности или лимитами Max.",
        "Can't start chat. Profile is limited." to
            "Нельзя начать чат: профиль ограничен настройками приватности или лимитами Max.",
        "Can't add contact. Profile is limited" to
            "Сервер MAX временно ограничил добавление контактов для профиля.",
        "Can't add contact. Profile is limited." to
            "Сервер MAX временно ограничил добавление контактов для профиля.",
    )

/** True when [this] represents MAX's temporary `Profile is limited` refusal on contact/chat writes. */
internal fun Throwable.isMaxProfileLimited(): Boolean {
    val text = message ?: return false
    return text.contains("Profile is limited", ignoreCase = true) ||
        text.contains("ограничил добавление контактов", ignoreCase = true)
}

internal fun localize(text: String): String = LOCALIZED_TEXT[text] ?: text

/** Builds a human-readable message from a server error payload. */
internal fun JsonObject.serverMessage(default: String): String {
    val localized = this["localizedMessage"]?.jsonPrimitive?.contentOrNullSafe()
    val error = this["error"]?.jsonPrimitive?.contentOrNullSafe()
    val message = this["message"]?.jsonPrimitive?.contentOrNullSafe()
    val chosen = localized ?: message?.takeIf { it in LOCALIZED_TEXT } ?: error ?: message
    return chosen?.let(::localize) ?: "$default. Ответ сервера: $this"
}

/** Throws an [IllegalStateException] with [serverMessage] if [errorCode] is non-null. */
internal fun JsonObject.requireNoServerError(defaultMessage: String) {
    errorCode()?.let { error(serverMessage(defaultMessage)) }
}

/** Extracts a single chat [JsonObject] from either a "chat" object property or the first item in "chats". */
internal fun JsonObject.extractChatObject(): JsonObject? =
    (this["chat"] as? JsonObject) ?: (this["chats"] as? JsonArray)?.firstOrNull()?.jsonObject

internal fun buildJsonArrayEmpty() = kotlinx.serialization.json.buildJsonArray { }

internal fun kotlinx.serialization.json.JsonPrimitive.contentOrNullSafe(): String? =
    if (this is kotlinx.serialization.json.JsonNull) null else content

internal fun kotlinx.serialization.json.JsonPrimitive.longOrNullSafe(): Long? = contentOrNullSafe()?.toLongOrNull()

internal fun kotlinx.serialization.json.JsonPrimitive.intOrNullSafe(): Int? = contentOrNullSafe()?.toIntOrNull()

internal fun kotlinx.serialization.json.JsonArray?.orEmptyList(): List<kotlinx.serialization.json.JsonElement> = this ?: emptyList()

/** The `names` entry to show: our own name for them (`CUSTOM`) when we gave one, else the first. */
internal fun JsonObject?.nameEntry(): JsonObject? {
    val entries = (this?.get("names") as? JsonArray).orEmptyList().filterIsInstance<JsonObject>()
    return entries.firstOrNull { (it["type"] as? JsonPrimitive)?.contentOrNullSafe() == "CUSTOM" } ?: entries.firstOrNull()
}

// Trimmed: a stray space the server kept would show, split the name differently and change the avatar's colour.
internal fun JsonObject?.nameField(key: String): String? =
    (nameEntry()?.get(key) as? JsonPrimitive)?.contentOrNullSafe()?.trim()?.ifEmpty { null }

// An entry may carry only `name` (max-cli reads just that): it then stands in for the first name.
internal fun JsonObject?.firstName(): String? = nameField("firstName") ?: nameField("name")

internal fun JsonObject?.lastName(): String? = if (nameField("firstName") != null) nameField("lastName") else null

internal fun JsonObject.displayName(): String? {
    val first = firstName()
    val last = lastName()
    return listOfNotNull(first, last).joinToString(" ").ifBlank { null }
}

internal fun JsonObject.toPrivacy(): Privacy {
    fun who(key: String) =
        when (val v = this[key]?.jsonPrimitive?.contentOrNullSafe()) {
            null -> Privacy.ALL
            "NOBODY" -> Privacy.NOBODY
            else -> v
        }
    return Privacy(
        searchByPhone = who("SEARCH_BY_PHONE"),
        incomingCall = who("INCOMING_CALL"),
        chatsInvite = who("CHATS_INVITE"),
        hideOnline = this["HIDDEN"]?.jsonPrimitive?.asBoolean() ?: false,
        showReadMarks = this["SHOW_READ_MARK"]?.jsonPrimitive?.asBoolean() ?: true,
    )
}

/** Parses a presence map `{userId: {seen, status?}}`. */
internal fun presenceIn(presence: JsonElement?): Map<Long, Presence> =
    (presence as? JsonObject)
        ?.entries
        ?.mapNotNull { (key, value) -> key.toLongOrNull()?.let { uid -> (value as? JsonObject)?.toPresence(uid) } }
        ?.associateBy { it.userId } ?: emptyMap()

internal fun JsonObject.toPresence(userId: Long) =
    Presence(
        userId = userId,
        online = isOnline(),
        seen = this["seen"]?.jsonPrimitive?.longOrNullSafe(),
        status = this["status"]?.jsonPrimitive?.intOrNullSafe(),
    )

/**
 * A presence object means "online" only when its `status` is 1. The official client's
 * values: 0 offline (only `seen` present), 1 online, 2 "was recently", 3 "was long ago"
 * — 2 and 3 must not light the green dot.
 */
internal fun JsonObject.isOnline(): Boolean = (this["status"]?.jsonPrimitive?.intOrNullSafe() ?: 0) == 1

/** Best available avatar URL from a user/contact/chat object. */
internal fun JsonObject.avatarUrl(): String? =
    (this["baseRawUrl"] ?: this["baseUrl"] ?: this["baseRawIconUrl"] ?: this["baseIconUrl"])
        ?.jsonPrimitive
        ?.contentOrNullSafe()

/** Parses a server user/contact object into [UserInfo]. */
internal fun parseUser(o: JsonObject): UserInfo? {
    val id = o["id"]?.jsonPrimitive?.longOrNullSafe() ?: return null
    val status = o["status"]?.jsonPrimitive?.contentOrNullSafe()
    return UserInfo(
        id = id,
        name = o.displayName() ?: "Пользователь $id",
        avatarUrl = o.avatarUrl(),
        firstName = o.firstName(),
        lastName = o.lastName()?.ifBlank { null },
        description = o["description"]?.jsonPrimitive?.contentOrNullSafe(),
        phone = o["phone"]?.jsonPrimitive?.contentOrNullSafe(),
        gender = o["gender"]?.jsonPrimitive?.contentOrNullSafe(),
        link = o["link"]?.jsonPrimitive?.contentOrNullSafe(),
        country = o["country"]?.jsonPrimitive?.contentOrNullSafe(),
        registrationTime = o["registrationTime"]?.jsonPrimitive?.longOrNullSafe(),
        blocked = status == "BLOCKED",
        notContact = status == "REMOVED",
        // NOTE: a contact's `options` is a different enum from the profile's second-factor
        // options (which only the login-time `profile` object carries), so the password
        // state is not derivable here — it comes from AUTH_2FA_DETAILS instead.
    )
}

/** MessagePack booleans decode as `true`/`false`; some servers send 0/1 — accept both. */
internal fun JsonPrimitive.asBoolean(): Boolean? =
    when (contentOrNullSafe()) {
        "true", "1" -> true
        "false", "0" -> false
        else -> null
    }
