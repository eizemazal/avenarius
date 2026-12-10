package com.avenarius.app

import com.avenarius.app.data.FileBackedAppStorage
import java.io.File
import java.util.Properties

/**
 * [com.avenarius.app.data.AppStorage] backed by a plain properties file under the user's home dir.
 * This is the desktop counterpart of AndroidStorage.
 */
class DesktopStorage(
    baseDir: File = File(System.getProperty("user.home"), ".avenarius"),
) : FileBackedAppStorage(blobDir = File(baseDir, "blobs")) {
    private val file = File(baseDir, "prefs.properties")
    private val props = Properties()

    init {
        if (file.exists()) file.inputStream().use { props.load(it) }
    }

    override fun getString(key: String): String? = props.getProperty(key)

    override fun putString(
        key: String,
        value: String?,
    ) {
        if (value == null) props.remove(key) else props.setProperty(key, value)
        file.parentFile?.mkdirs()
        file.outputStream().use { props.store(it, "Avenarius") }
    }
}
