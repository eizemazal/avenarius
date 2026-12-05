package com.avenarius.app.net

import platform.Foundation.NSLocale
import platform.Foundation.NSTimeZone
import platform.Foundation.preferredLanguages
import platform.Foundation.localTimeZone
import kotlin.math.absoluteValue

// Same idea as the desktop build: the server only knows Android clients, so report a plausible,
// real Android phone model picked deterministically from the install's deviceId.
private data class Phone(
    val name: String,
    val android: String,
    val dpi: Int,
    val w: Int,
    val h: Int,
)

private val PHONES =
    listOf(
        Phone("samsung SM-A515F", "12", 420, 1080, 2400),
        Phone("samsung SM-G991B", "14", 425, 1080, 2400),
        Phone("Xiaomi 2201123G", "13", 440, 1080, 2400),
        Phone("Xiaomi 23021RAAEG", "14", 395, 1080, 2400),
        Phone("Redmi Note 12", "13", 395, 1080, 2400),
        Phone("realme RMX3630", "14", 450, 1080, 2412),
        Phone("HUAWEI STK-L21", "10", 480, 1080, 2340),
        Phone("vivo V2120", "13", 408, 1080, 2400),
    )

actual fun deviceProfile(deviceId: String): DeviceProfile {
    val phone = PHONES[(deviceId.hashCode().toLong().absoluteValue % PHONES.size).toInt()]
    val lang =
        (NSLocale.preferredLanguages.firstOrNull() as? String)
            ?.substringBefore('-')
            ?.takeIf { it.isNotBlank() }
            ?: "ru"
    return DeviceProfile(
        deviceName = phone.name,
        osVersion = "Android ${phone.android}",
        screen = "${phone.dpi}dpi ${phone.dpi}dpi ${phone.w}x${phone.h}",
        locale = lang,
        deviceLocale = lang,
        timezone = NSTimeZone.localTimeZone.name,
    )
}
