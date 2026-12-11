package com.avenarius.app.net

import android.os.Build
import com.avenarius.app.Session
import java.util.Locale
import java.util.TimeZone

actual fun deviceProfile(deviceId: String): DeviceProfile {
    val metrics =
        Session.appContextOrNull?.resources?.displayMetrics
            ?: return syntheticDeviceProfile(deviceId)
    val dpi = metrics.densityDpi
    // Portrait orientation like a phone held normally: narrower side first.
    val w = minOf(metrics.widthPixels, metrics.heightPixels)
    val h = maxOf(metrics.widthPixels, metrics.heightPixels)
    val manufacturer = Build.MANUFACTURER?.trim().orEmpty()
    val model = Build.MODEL?.trim().orEmpty()
    val realName = listOf(manufacturer, model).filter { it.isNotEmpty() }.joinToString(" ")
    val name =
        if (realName.isBlank() || realName.contains("unknown", ignoreCase = true) || realName == "Android") {
            syntheticDeviceProfile(deviceId).deviceName
        } else {
            realName
        }
    val lang = Locale.getDefault().language.ifBlank { "ru" }
    val release = Build.VERSION.RELEASE?.takeIf { it.isNotBlank() } ?: "14"
    return DeviceProfile(
        deviceName = name,
        osVersion = "Android $release",
        screen = "${dpi}dpi ${dpi}dpi ${w}x$h",
        locale = lang,
        deviceLocale = lang,
        timezone = TimeZone.getDefault().id,
    )
}
