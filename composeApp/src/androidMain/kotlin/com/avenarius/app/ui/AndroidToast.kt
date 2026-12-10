package com.avenarius.app.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast

/** Posts a long [Toast] on the main thread from any background or UI thread. */
internal fun showMainThreadToast(
    context: Context,
    message: String,
) {
    Handler(Looper.getMainLooper()).post {
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }
}
