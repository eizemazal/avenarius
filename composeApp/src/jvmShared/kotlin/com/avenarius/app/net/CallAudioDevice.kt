package com.avenarius.app.net

/** Communication devices supported by the routing policy, with their Android AudioDeviceInfo type IDs. */
internal enum class CallAudioDevice(
    val androidType: Int,
    val isHeadset: Boolean,
) {
    EARPIECE(1, false),
    SPEAKER(2, false),
    WIRED_HEADSET(3, true),
    WIRED_HEADPHONES(4, true),
    BLUETOOTH_SCO(7, true),
    USB_HEADSET(22, true),
    BLE_HEADSET(26, true),
    ;

    companion object {
        fun fromAndroidType(type: Int): CallAudioDevice? = entries.firstOrNull { it.androidType == type }
    }
}

/**
 * Picks the preferred device from [availableDevices] for a
 * voice/video call:
 * - when [useSpeaker] is `true`, prefers the built-in loudspeaker;
 * - when [useSpeaker] is `false`, prefers any connected Bluetooth/wired/USB
 *   headset, falling back to the built-in earpiece.
 */
internal fun selectCommunicationDeviceType(
    availableDevices: List<CallAudioDevice>,
    useSpeaker: Boolean,
): CallAudioDevice? =
    if (useSpeaker) {
        availableDevices.firstOrNull { it == CallAudioDevice.SPEAKER }
    } else {
        availableDevices.firstOrNull { it.isHeadset }
            ?: availableDevices.firstOrNull { it == CallAudioDevice.EARPIECE }
    }
