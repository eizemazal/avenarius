package com.avenarius.app.ui

import com.avenarius.app.model.Chat
import com.avenarius.app.model.Message
import com.avenarius.app.model.dialogPeerId
import com.avenarius.app.model.previewLabel
import com.avenarius.app.net.FoundUser
import com.avenarius.app.util.normalizeE164Phone
import kotlinx.coroutines.flow.map

/**
 * Maps elements with [transform], returning the original [List] reference (`===`)
 * without allocating a copy whenever every transformed element equals its original.
 */
internal inline fun <T> List<T>.mapIfAnyChanged(transform: (T) -> T): List<T> {
    var copy: ArrayList<T>? = null
    for (i in indices) {
        val original = this[i]
        val mapped = transform(original)
        if (copy != null) {
            copy.add(mapped)
        } else if (mapped != original) {
            copy = ArrayList<T>(size)
            for (j in 0 until i) {
                copy.add(this[j])
            }
            copy.add(mapped)
        }
    }
    return copy ?: this
}

/** These chats with [msg] as its row's newest message (unless the row has a newer one), newest first. */
internal fun List<Chat>.withLastMessage(msg: Message): List<Chat> {
    val index = indexOfFirst { it.id == msg.chatId }
    return if (index >= 0) {
        withChatAt(index, this[index].withLastMessage(msg))
    } else {
        sortedByDescending { it.lastEventTime }
    }
}

internal fun Chat.withLastMessage(msg: Message): Chat =
    if (msg.time < lastMessageTime) {
        this
    } else {
        copy(
            lastMessageText = msg.previewLabel().ifBlank { lastMessageText },
            lastEventTime = maxOf(lastEventTime, msg.time),
            lastSenderId = msg.senderId,
            lastMessageTime = msg.time,
        )
    }

internal fun List<Chat>.withChatAt(
    index: Int,
    chat: Chat,
): List<Chat> {
    // Cached and server snapshots can arrive out of order.
    if (!isOrderedBy { it.lastEventTime.inv() }) {
        val chats = toMutableList()
        if (index == size) chats.add(chat) else chats[index] = chat
        return chats.sortedByDescending { it.lastEventTime }
    }
    if (index < size && this[index].lastEventTime == chat.lastEventTime) {
        return if (this[index] == chat) this else toMutableList().apply { set(index, chat) }
    }
    val chats = toMutableList()
    if (index < size) chats.removeAt(index)
    // Keep the relative order of equal timestamps, as a stable sort would.
    var position = 0
    while (position < chats.size) {
        val time = chats[position].lastEventTime
        if (time < chat.lastEventTime || (time == chat.lastEventTime && position >= index)) break
        position++
    }
    chats.add(position, chat)
    return chats
}

internal inline fun <T> List<T>.isOrderedBy(key: (T) -> Long): Boolean {
    val items = iterator()
    if (!items.hasNext()) return true
    var previous = key(items.next())
    while (items.hasNext()) {
        val current = key(items.next())
        if (previous > current) return false
        previous = current
    }
    return true
}

internal inline fun <K> mergeDistinctMessages(
    first: List<Message>,
    second: List<Message>,
    key: (Message) -> K,
): List<Message> {
    val seen = HashSet<K>()
    return mergeMessagesByTime(first.filter { seen.add(key(it)) }, second.filter { seen.add(key(it)) })
}

internal fun mergeMessagesByTime(
    first: List<Message>,
    second: List<Message>,
): List<Message> {
    // An echo or a restored snapshot can arrive out of order.
    val left = if (first.isOrderedBy { it.time }) first else first.sortedBy { it.time }
    val right = if (second.isOrderedBy { it.time }) second else second.sortedBy { it.time }
    val merged = ArrayList<Message>(left.size + right.size)
    var leftIndex = 0
    var rightIndex = 0
    while (leftIndex < left.size && rightIndex < right.size) {
        if (left[leftIndex].time <= right[rightIndex].time) {
            merged.add(left[leftIndex++])
        } else {
            merged.add(right[rightIndex++])
        }
    }
    merged.addAll(left.subList(leftIndex, left.size))
    merged.addAll(right.subList(rightIndex, right.size))
    return merged
}

/**
 * When [removed] was its row's newest message, the row falls back to the newest of [left] (that chat's loaded
 * messages), its time too when the removed one was the row's latest event.
 */
internal fun List<Chat>.withoutMessage(
    removed: Message,
    left: List<Message>,
): List<Chat> =
    map { c ->
        if (c.id != removed.chatId || removed.time < c.lastMessageTime) {
            c
        } else {
            val newest = left.lastOrNull()
            c.copy(
                lastMessageText = newest?.previewLabel()?.ifBlank { null },
                lastSenderId = newest?.senderId ?: 0L,
                lastMessageTime = newest?.time ?: 0L,
                lastEventTime = if (newest != null && removed.time >= c.lastEventTime) newest.time else c.lastEventTime,
            )
        }
    }.sortedByDescending { it.lastEventTime }

/**
 * Records [userId]'s read mark, keeping the highest — marks only move forward, and a
 * late/duplicate push must never pull a reader back.
 */
internal fun Map<Long, Long>.plusMark(
    userId: Long,
    mark: Long,
): Map<Long, Long> {
    val current = this[userId] ?: Long.MIN_VALUE
    return if (current >= mark) this else this + (userId to mark)
}

/** Per-user merge of two read-mark maps (see [plusMark]). */
internal fun Map<Long, Long>.plusMarks(other: Map<Long, Long>): Map<Long, Long> =
    other.entries.fold(this) { acc, (userId, mark) -> acc.plusMark(userId, mark) }

/** Adds [message] to the pending-send list of [chatId]. */
internal fun Map<Long, List<Message>>.plusPending(
    chatId: Long,
    message: Message,
): Map<Long, List<Message>> = this + (chatId to (this[chatId].orEmpty() + message))

/** Removes the pending send with [cid] from [chatId], dropping the key when empty. */
internal fun Map<Long, List<Message>>.minusPending(
    chatId: Long,
    cid: Long,
): Map<Long, List<Message>> {
    val current = this[chatId] ?: return this
    val remaining = current.filterNot { it.cid == cid }
    return when {
        remaining.size == current.size -> this
        remaining.isEmpty() -> this - chatId
        else -> this + (chatId to remaining)
    }
}

/** Outcome of a rate-limited phone lookup. */
internal sealed interface LookupResult {
    data class Ok(
        val user: FoundUser,
    ) : LookupResult

    data object NotOnMax : LookupResult

    data object RateLimited : LookupResult
}

/**
 * Normalizes a user-entered or address-book phone number to E.164 (`+<digits>`),
 * converting Russian domestic `8XXXXXXXXXX` (11 digits) and `9XXXXXXXXX` (10 digits)
 * when no explicit `+` country code prefix was typed.
 */
internal fun normalizeContactPhone(raw: String): String = normalizeE164Phone(raw)

/** Retitles [this] chat if it is a 1:1 dialog with [peerId]. */
internal fun Chat.retitleIfDialogWith(
    myId: Long?,
    peerId: Long,
    newTitle: String,
): Chat {
    if (myId == null) return this
    val peer = dialogPeerId(myId, excludeSavedMessages = true)
    return if (peer == peerId) copy(title = newTitle) else this
}
