package com.avenarius.app.data

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Shared lenient JSON codec used across local [AppStorage] caches. */
internal val CacheJson =
    Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

/**
 * Decodes [raw] from [blobName] with [CacheJson], deleting the corrupt or incompatible
 * blob and returning `null` if decoding fails.
 */
internal inline fun <reified T> AppStorage.decodeBlobOrDelete(
    blobName: String,
    raw: String,
): T? =
    runCatching { CacheJson.decodeFromString<T>(raw) }
        .getOrElse {
            deleteBlob(blobName)
            null
        }

/**
 * Reads and decodes a JSON blob named [blobName] using [CacheJson], deleting the
 * corrupt or incompatible blob and returning `null` if decoding fails.
 */
internal inline fun <reified T> AppStorage.readJsonBlobOrDelete(blobName: String): T? {
    val raw = readBlob(blobName) ?: return null
    return decodeBlobOrDelete(blobName, raw)
}

/** Encodes [value] with [CacheJson] and writes it to [blobName], ignoring I/O failures. */
internal inline fun <reified T> AppStorage.writeJsonBlob(
    blobName: String,
    value: T,
) {
    runCatching { writeBlob(blobName, CacheJson.encodeToString(value)) }
}

/** Reads a JSON-encoded `Map<Long, String>` preference from [key], or [emptyMap] on missing/corrupt value. */
internal fun AppStorage.readLongStringMap(key: String): Map<Long, String> {
    val raw = getString(key) ?: return emptyMap()
    return runCatching { CacheJson.decodeFromString<Map<Long, String>>(raw) }.getOrDefault(emptyMap())
}

/** Writes a JSON-encoded `Map<Long, String>` preference to [key], clearing the key when [entries] is empty. */
internal fun AppStorage.writeLongStringMap(
    key: String,
    entries: Map<Long, String>,
) {
    runCatching {
        putString(key, if (entries.isEmpty()) null else CacheJson.encodeToString(entries))
    }
}
