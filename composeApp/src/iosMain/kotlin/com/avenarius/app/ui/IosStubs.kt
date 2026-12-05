package com.avenarius.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.avenarius.app.model.DeviceContact
import com.avenarius.app.model.PickedMedia
import com.avenarius.app.model.RecordedVoice
import com.avenarius.app.net.CallEngine
import platform.Foundation.NSDate
import platform.Foundation.NSURL
import platform.Foundation.NSUserDefaults
import platform.Foundation.timeIntervalSince1970
import platform.UIKit.UIApplication

// ---- AvenCore -------------------------------------------------------------

private object IosAvenPlatform : AvenPlatform {
    override fun now(): Long = (NSDate().timeIntervalSince1970 * 1000).toLong()

    override fun pget(
        key: String,
        def: String,
    ): String = NSUserDefaults.standardUserDefaults.stringForKey("aven_$key") ?: def

    override fun pput(
        key: String,
        value: String,
    ) {
        NSUserDefaults.standardUserDefaults.setObject(value, forKey = "aven_$key")
    }

    override fun scheduleSend(
        id: Long,
        text: String,
        atMillis: Long,
    ) {}

    override fun cancelScheduled(id: Long) {}

    override fun shareText(text: String): Boolean = false

    override fun requestNotifications() {}

    override fun openExternal(url: String): Boolean {
        val nsUrl = NSURL.URLWithString(url) ?: return false
        UIApplication.sharedApplication.openURL(nsUrl)
        return true
    }
}

@Composable
actual fun rememberAvenPlatform(): AvenPlatform = IosAvenPlatform

@Composable
actual fun AvenWebView(
    modifier: Modifier,
    proxy: String,
) {
}

// ---- Звонки ---------------------------------------------------------------

@Composable
actual fun CallVideoRenderer(
    engine: CallEngine?,
    local: Boolean,
    modifier: Modifier,
    mirror: Boolean,
) {
}

// ---- Адресная книга -------------------------------------------------------

@Composable
actual fun rememberDeviceContacts(): List<DeviceContact> = emptyList()

// ---- Загрузки и «поделиться» ---------------------------------------------

actual suspend fun downloadToDevice(
    url: String,
    fileName: String,
    mime: String,
    onProgress: ((Float) -> Unit)?,
): String? = throw IllegalStateException("Скачивание файлов на iOS пока не поддерживается")

actual suspend fun openDownloadedFile(
    reference: String,
    fileName: String,
): Boolean = false

actual fun shareMediaToOtherApps(
    url: String,
    fileName: String,
    mime: String,
) {}

// ---- Выбор медиа ----------------------------------------------------------

@Composable
actual fun rememberPhotoPickLauncher(onPicked: (PickedMedia) -> Unit): () -> Unit = {}

@Composable
actual fun rememberCameraPhotoLauncher(onPicked: (PickedMedia) -> Unit): () -> Unit = {}

@Composable
actual fun rememberCameraVideoLauncher(onPicked: (PickedMedia) -> Unit): () -> Unit = {}

@Composable
actual fun rememberVideoNoteLauncher(onPicked: (PickedMedia) -> Unit): () -> Unit = {}

@Composable
actual fun rememberFilePickLauncher(onPicked: (PickedMedia) -> Unit): () -> Unit = {}

@Composable
actual fun rememberSingleImagePickLauncher(onPicked: (PickedMedia) -> Unit): () -> Unit = {}

actual val cameraCaptureSupported: Boolean = false

// ---- QR -------------------------------------------------------------------

@Composable
actual fun rememberQrScanLauncher(onResult: (String) -> Unit): () -> Unit = {}

actual val qrScanSupported: Boolean = false

// ---- Видео ----------------------------------------------------------------

@Composable
actual fun VideoPlayer(
    url: String,
    modifier: Modifier,
    crop: Boolean,
) {
}

// ---- Голос ----------------------------------------------------------------

actual object VoiceAudio : VoicePlayback {
    override fun play(
        url: String,
        durationHintMs: Long,
        onStarted: () -> Unit,
        onProgress: (Float) -> Unit,
        onFinished: () -> Unit,
    ) {
        onFinished()
    }

    override fun pause() {}

    override fun resume() {}

    override fun seekTo(fraction: Float) {}

    override fun stop() {}
}

private object NoopVoiceRecording : VoiceRecording {
    override fun start() {}

    override fun stop() {}

    override fun cancel() {}
}

@Composable
actual fun rememberVoiceRecorder(onRecorded: (RecordedVoice) -> Unit): VoiceRecording = NoopVoiceRecording

actual val voiceRecordingSupported: Boolean = false

// ---- Telegram Portal ------------------------------------------------------

private object NoopTelegramLauncher : TelegramLauncher {
    override fun launchApp(): Boolean = false

    override fun openInstallPage(): Boolean = false
}

@Composable
actual fun rememberTelegramLauncher(): TelegramLauncher = NoopTelegramLauncher

private class IosForkStore : ForkStore {
    override fun getString(key: String): String? = NSUserDefaults.standardUserDefaults.stringForKey("fork_$key")

    override fun putString(
        key: String,
        value: String,
    ) {
        NSUserDefaults.standardUserDefaults.setObject(value, forKey = "fork_$key")
    }
}

@Composable
actual fun rememberForkStore(): ForkStore = remember { IosForkStore() }

@Composable
actual fun PortalWebView(
    url: String,
    proxy: String,
    modifier: Modifier,
    onLoaded: () -> Unit,
    onError: (String) -> Unit,
    onProgress: (Int) -> Unit,
    onUrl: (String) -> Unit,
    onClose: () -> Unit,
) {
    LaunchedEffect(Unit) { onError("Встроенный браузер на iOS пока не поддерживается") }
}

@Composable
actual fun PortalBackHandler(onBack: () -> Unit) {
}
