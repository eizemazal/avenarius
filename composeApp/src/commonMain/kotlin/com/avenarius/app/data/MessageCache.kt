package com.avenarius.app.data

import com.avenarius.app.model.Message

/**
 * Recent messages per chat, so opening a conversation shows it immediately instead
 * of an empty screen until the history request comes back.
 *
 * One blob per chat (see [AppStorage]'s blob methods): a chat costs a read when it
 * is opened and nothing at all otherwise. Only the newest [MAX_PER_CHAT] messages
 * of each chat are kept — this is a cache for the first screenful, not an archive.
 */
class MessageCache(
    private val storage: AppStorage,
) {
    /** Cached messages for [chatId], oldest first, or empty if there are none. */
    fun load(chatId: Long): List<Message> = storage.readJsonBlobOrDelete<List<Message>>(blobName(chatId)).orEmpty()

    /**
     * Stores the tail of [messages] for [chatId]. Messages that never reached the
     * server are skipped: they live in the send queue, not in history.
     */
    fun save(
        chatId: Long,
        messages: List<Message>,
    ) {
        val keep = messages.filter { it.id != null }.takeLast(MAX_PER_CHAT)
        if (keep.isEmpty()) {
            storage.deleteBlob(blobName(chatId))
            return
        }
        storage.writeJsonBlob(blobName(chatId), keep)
    }

    fun clear() = storage.deleteBlobs(BLOB_PREFIX)

    fun sizeBytes(): Long = storage.blobsSizeBytes(BLOB_PREFIX)

    private fun blobName(chatId: Long) = "$BLOB_PREFIX$chatId"

    private companion object {
        const val BLOB_PREFIX = "messages_"
        const val MAX_PER_CHAT = 60
    }
}
