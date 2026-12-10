package com.avenarius.app.data

import java.io.File

/*
 * File-backed blob helpers behind [AppStorage]'s blob methods.
 *
 * Both of this project's targets run on the JVM, so this file is compiled into each
 * of them (see the jvmShared srcDir in build.gradle.kts) instead of being copied
 * into AndroidStorage's and DesktopStorage's source sets by hand. The two differ
 * only in which directory they hand over.
 */

private val SAFE_BLOB_NAME_REGEX = Regex("[^A-Za-z0-9_.-]")

/** Blob names come from us, but a stray separator must never escape the directory. */
private fun blobFile(
    dir: File,
    name: String,
): File = File(dir, name.replace(SAFE_BLOB_NAME_REGEX, "_"))

internal fun readBlobFile(
    dir: File,
    name: String,
): String? = runCatching { blobFile(dir, name).takeIf { it.isFile }?.readText() }.getOrNull()

/**
 * Writes through a temp file and a rename, so an interrupted write leaves the
 * previous copy in place rather than a truncated one.
 */
internal fun writeBlobFile(
    dir: File,
    name: String,
    value: String,
) {
    runCatching {
        dir.mkdirs()
        val target = blobFile(dir, name)
        val temp = File(target.parentFile, "${target.name}.tmp")
        temp.writeText(value)
        if (!temp.renameTo(target)) {
            // Windows/Android won't rename onto an existing file.
            target.delete()
            temp.renameTo(target)
        }
    }
}

internal fun deleteBlobFile(
    dir: File,
    name: String,
) {
    runCatching { blobFile(dir, name).delete() }
}

internal fun deleteBlobFilesWithPrefix(
    dir: File,
    prefix: String,
) {
    val safePrefix = prefix.replace(SAFE_BLOB_NAME_REGEX, "_")
    runCatching {
        dir
            .listFiles()
            ?.filter { it.isFile && it.name.startsWith(safePrefix) }
            ?.forEach { it.delete() }
    }
}

internal fun deleteAllBlobFiles(dir: File) {
    runCatching { dir.deleteRecursively() }
}

internal fun blobFileSize(
    dir: File,
    name: String,
): Long = runCatching { blobFile(dir, name).takeIf { it.isFile }?.length() ?: 0L }.getOrDefault(0L)

internal fun blobFilesSizeWithPrefix(
    dir: File,
    prefix: String,
): Long {
    val safePrefix = prefix.replace(SAFE_BLOB_NAME_REGEX, "_")
    return runCatching {
        dir
            .listFiles()
            ?.filter { it.isFile && it.name.startsWith(safePrefix) }
            ?.sumOf { it.length() } ?: 0L
    }.getOrDefault(0L)
}

internal fun blobFilesSize(dir: File): Long = runCatching { dir.walkTopDown().filter { it.isFile }.sumOf { it.length() } }.getOrDefault(0L)

/**
 * Shared file-backed blob implementation of [AppStorage] used by both
 * `AndroidStorage` and `DesktopStorage`. Subclasses only provide key-value
 * string preference persistence and the platform-specific [blobDir].
 */
abstract class FileBackedAppStorage(
    protected val blobDir: File,
) : AppStorage {
    override fun readBlob(name: String): String? = readBlobFile(blobDir, name)

    override fun writeBlob(
        name: String,
        value: String,
    ) = writeBlobFile(blobDir, name, value)

    override fun deleteBlob(name: String) = deleteBlobFile(blobDir, name)

    override fun deleteBlobs(prefix: String) = deleteBlobFilesWithPrefix(blobDir, prefix)

    override fun deleteAllBlobs() = deleteAllBlobFiles(blobDir)

    override fun blobSizeBytes(name: String): Long = blobFileSize(blobDir, name)

    override fun blobsSizeBytes(prefix: String): Long = blobFilesSizeWithPrefix(blobDir, prefix)

    override fun blobsSizeBytes(): Long = blobFilesSize(blobDir)
}
