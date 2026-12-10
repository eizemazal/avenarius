package com.avenarius.app

import android.content.Context
import com.avenarius.app.data.FileBackedAppStorage
import java.io.File

/** [com.avenarius.app.data.AppStorage] backed by Android SharedPreferences, with blobs in the cache dir. */
class AndroidStorage(
    context: Context,
) : FileBackedAppStorage(
        // Cache dir, not files dir: this is all re-fetchable, so the system is welcome
        // to reclaim it under storage pressure.
        blobDir = File(context.cacheDir, "blobs"),
    ) {
    private val prefs = context.getSharedPreferences("avenarius", Context.MODE_PRIVATE)

    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun putString(
        key: String,
        value: String?,
    ) {
        prefs
            .edit()
            .apply {
                if (value == null) remove(key) else putString(key, value)
            }.apply()
    }
}
