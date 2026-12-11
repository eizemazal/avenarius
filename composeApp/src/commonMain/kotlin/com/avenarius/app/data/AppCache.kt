package com.avenarius.app.data

import com.avenarius.app.model.Account
import com.avenarius.app.model.Chat
import com.avenarius.app.model.UserInfo
import kotlinx.serialization.Serializable

/**
 * The last known session state, written after every sync and read back at startup
 * so the chat list paints immediately (with real names) instead of showing
 * placeholder titles until the network answers.
 *
 * [userId] guards the snapshot: a cache belonging to a different account is never
 * shown. Titles are stored as resolved, because [com.avenarius.app.net.MaxClient]
 * derives a dialog's title from the contact map at parse time — a chat parsed
 * before its contact was known reads "Диалог <id>" forever otherwise.
 */
@Serializable
data class CachedSession(
    val userId: Long,
    val account: Account? = null,
    val chats: List<Chat> = emptyList(),
    /** userId -> display name (the sender/avatar label map). */
    val contacts: Map<Long, String> = emptyMap(),
    val contactsList: List<UserInfo> = emptyList(),
    /** Resolved non-contact peers (group senders, dialog partners). */
    val peers: Map<Long, UserInfo> = emptyMap(),
    /** When this snapshot was written (ms since epoch). */
    val savedAt: Long = 0,
)

/**
 * Cached conversation state and unsent drafts, layered over the same
 * [AppStorage] key/value store that backs [Prefs].
 *
 * Drafts are deliberately *not* part of the cache: they are unsent user content,
 * so [clearCache] leaves them alone and only [clearAll] (logout) drops them.
 */
class AppCache(
    private val storage: AppStorage,
) {
    /** The cached session for [userId], or null if there is none (or it is another account's). */
    fun loadSession(userId: Long): CachedSession? {
        val blobRaw = storage.readBlob(BLOB_SESSION)
        if (blobRaw != null) {
            return storage.decodeBlobOrDelete<CachedSession>(BLOB_SESSION, blobRaw)?.takeIf { it.userId == userId }
        }
        // One-time migration from legacy SharedPreferences / properties storage.
        val legacyRaw = storage.getString(KEY_SESSION) ?: return null
        storage.putString(KEY_SESSION, null)
        val parsed = runCatching { CacheJson.decodeFromString<CachedSession>(legacyRaw) }.getOrNull() ?: return null
        if (parsed.userId == userId) {
            runCatching { storage.writeBlob(BLOB_SESSION, legacyRaw) }
            return parsed
        }
        return null
    }

    fun saveSession(session: CachedSession) {
        storage.writeJsonBlob(BLOB_SESSION, session)
        runCatching {
            if (storage.getString(KEY_SESSION) != null) {
                storage.putString(KEY_SESSION, null)
            }
        }
    }

    // --- drafts -------------------------------------------------------------

    /** Every saved draft, keyed by chat id. */
    fun drafts(): Map<Long, String> = storage.readLongStringMap(KEY_DRAFTS)

    /** Replaces the whole draft set (blank drafts are dropped rather than stored). */
    fun saveDrafts(drafts: Map<Long, String>) {
        storage.writeLongStringMap(KEY_DRAFTS, drafts.filterValues { it.isNotBlank() })
    }

    // --- downloaded files ---------------------------------------------------

    /**
     * Where previously-downloaded file attachments ended up, as fileId -> platform
     * reference. Lets a message offer "open" instead of "download" across restarts.
     */
    fun downloadedFiles(): Map<Long, String> = storage.readLongStringMap(KEY_DOWNLOADS)

    fun saveDownloadedFiles(refs: Map<Long, String>) {
        storage.writeLongStringMap(KEY_DOWNLOADS, refs)
    }

    @Serializable
    private data class PinnedContactsSnapshot(
        val userId: Long,
        val contacts: List<UserInfo> = emptyList(),
    )

    // --- locally pinned contacts (saved when MAX server temporarily limits OP_CONTACT_UPDATE) ---

    fun loadPinnedContacts(userId: Long): List<UserInfo> =
        storage
            .readJsonBlobOrDelete<PinnedContactsSnapshot>(BLOB_PINNED_CONTACTS)
            ?.takeIf { it.userId == userId }
            ?.contacts
            .orEmpty()

    fun savePinnedContacts(
        userId: Long,
        contacts: List<UserInfo>,
    ) {
        if (contacts.isEmpty()) {
            storage.deleteBlob(BLOB_PINNED_CONTACTS)
        } else {
            storage.writeJsonBlob(BLOB_PINNED_CONTACTS, PinnedContactsSnapshot(userId = userId, contacts = contacts))
        }
    }

    // --- clearing -----------------------------------------------------------

    /** Drops the cached conversation snapshot. Keeps drafts and locally pinned contacts (user content). */
    fun clearCache() {
        storage.deleteBlob(BLOB_SESSION)
        storage.putString(KEY_SESSION, null)
    }

    /** Drops everything this cache owns, drafts and pinned contacts included. Used on logout. */
    fun clearAll() {
        storage.deleteBlob(BLOB_SESSION)
        storage.deleteBlob(BLOB_PINNED_CONTACTS)
        storage.putString(KEY_SESSION, null)
        storage.putString(KEY_DRAFTS, null)
        storage.putString(KEY_DOWNLOADS, null)
    }

    /**
     * Approximate size of the cached data, in bytes — the encoded length of what
     * this cache stores, computed without allocating intermediate UTF-8 byte arrays.
     */
    fun sizeBytes(): Long =
        storage.blobSizeBytes(BLOB_SESSION) +
            listOf(KEY_SESSION, KEY_DRAFTS, KEY_DOWNLOADS)
                .sumOf { key -> storage.getString(key)?.utf8ByteLength() ?: 0L }

    private companion object {
        const val BLOB_SESSION = "cache_session"
        const val BLOB_PINNED_CONTACTS = "pinned_contacts"
        const val KEY_SESSION = "cache_session"
        const val KEY_DRAFTS = "chat_drafts"
        const val KEY_DOWNLOADS = "downloaded_files"
    }
}
