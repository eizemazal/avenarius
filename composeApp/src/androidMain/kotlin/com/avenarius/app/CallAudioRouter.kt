package com.avenarius.app

import android.media.AudioManager
import android.os.Build
import com.avenarius.app.net.CallAudioDevice
import com.avenarius.app.net.selectCommunicationDeviceType

/**
 * Shared communication-mode audio routing and restoration for Android calls
 * (used by both pre-engine call progress tones in [CallTonePlayer] and active
 * WebRTC sessions in [com.avenarius.app.net.AndroidCallEngine]).
 */
internal object CallAudioRouter {
    private val modeLock = Any()
    private var savedNonCommMode: Int? = null

    fun applyCommunicationRoute(
        audioManager: AudioManager,
        useSpeaker: Boolean,
    ) {
        runCatching {
            synchronized(modeLock) {
                val currentMode = audioManager.mode
                if (currentMode != AudioManager.MODE_IN_COMMUNICATION) {
                    if (savedNonCommMode == null) {
                        savedNonCommMode = currentMode
                    }
                    audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val devices = audioManager.availableCommunicationDevices
                val supportedTypes = devices.mapNotNull { CallAudioDevice.fromAndroidType(it.type) }
                val preferredType = selectCommunicationDeviceType(supportedTypes, useSpeaker)
                val target = preferredType?.let { device -> devices.firstOrNull { it.type == device.androidType } }
                if (target != null) {
                    audioManager.setCommunicationDevice(target)
                } else if (!useSpeaker) {
                    audioManager.clearCommunicationDevice()
                }
            } else {
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = useSpeaker
            }
        }
    }

    fun restoreAudioRoute(
        audioManager: AudioManager,
        previousMode: Int = AudioManager.MODE_NORMAL,
    ) {
        runCatching {
            val targetMode =
                synchronized(modeLock) {
                    val saved = savedNonCommMode
                    savedNonCommMode = null
                    when {
                        saved != null -> saved
                        previousMode != AudioManager.MODE_IN_COMMUNICATION -> previousMode
                        else -> AudioManager.MODE_NORMAL
                    }
                }
            audioManager.mode = targetMode
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                audioManager.clearCommunicationDevice()
            } else {
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = false
            }
        }
    }
}
