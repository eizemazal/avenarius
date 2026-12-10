@file:OptIn(ExperimentalUuidApi::class)

package com.avenarius.app.ui

import androidx.lifecycle.viewModelScope
import com.avenarius.app.model.Message
import com.avenarius.app.model.OutAttach
import com.avenarius.app.model.PendingAttach
import com.avenarius.app.model.PickedKind
import com.avenarius.app.model.PickedMedia
import com.avenarius.app.model.Poll
import com.avenarius.app.model.RecordedVoice
import com.avenarius.app.model.Sticker
import com.avenarius.app.model.UploadState
import com.avenarius.app.net.AuthSessionExpiredException
import com.avenarius.app.net.CodeResult
import com.avenarius.app.net.DemoMaxApi
import com.avenarius.app.net.PasswordSetupRequiredException
import com.avenarius.app.net.ProfileSuspendedException
import com.avenarius.app.ui.AppLinks.MAX_RECOVERY_DEFAULT
import com.avenarius.app.ui.AppViewModel.Companion.DEMO_CODE
import com.avenarius.app.ui.AppViewModel.Companion.DEMO_PHONE
import com.avenarius.app.ui.AppViewModel.Companion.MAX_ATTACHES_PER_MESSAGE
import com.avenarius.app.ui.AppViewModel.Companion.PROGRESS_STEP
import com.avenarius.app.ui.AppViewModel.Companion.VOICE_SEND_ATTEMPTS
import com.avenarius.app.ui.AppViewModel.OutgoingSend
import com.avenarius.app.ui.AppViewModel.SoloRecording
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.uuid.ExperimentalUuidApi

fun AppViewModel.requestCode(phone: String) =
    run {
        // Server expects clean international format, e.g. +79991234567.
        val normalized = normalizeContactPhone(phone).ifEmpty { "+" }
        // Demo account (Play review): skip the network entirely.
        if (normalized == DEMO_PHONE) {
            demoPending = true
            _state.update { it.copy(screen = Screen.CODE, codeLength = DEMO_CODE.length, busy = false, error = null) }
            return@run
        }
        demoPending = false
        pendingPhone = normalized
        launchBusy {
            client.connect(prefs.deviceId, prefs.mtInstance)
            val len = client.startAuth(normalized)
            _state.update { it.copy(screen = Screen.CODE, codeLength = len) }
        }
    }

fun AppViewModel.submitCode(code: String) {
    if (demoPending) {
        if (code.trim() == DEMO_CODE) {
            startDemo()
        } else {
            _state.update { it.copy(error = "Неверный код") }
        }
        return
    }
    launchBusy {
        val result =
            try {
                client.checkCode(code)
            } catch (e: PasswordSetupRequiredException) {
                // Same dead end as PasswordRequiredNotSet, but the server said so in
                // words: explain what to do instead of showing only its message.
                client.disconnect()
                _state.update {
                    it.copy(
                        screen = Screen.LOGIN_RESTRICTED,
                        loginRestrictedDetail = e.serverText,
                        loginSuspended = false,
                        recoveryUrl = recoveryUrlOrDefault(),
                    )
                }
                return@launchBusy
            } catch (e: ProfileSuspendedException) {
                // Suspended or blocked: Max restores it on the recovery site, not here.
                client.disconnect()
                _state.update {
                    it.copy(
                        screen = Screen.LOGIN_RESTRICTED,
                        loginRestrictedDetail = e.serverText,
                        loginSuspended = true,
                        recoveryUrl = recoveryUrlOrDefault(),
                    )
                }
                return@launchBusy
            }
        when (result) {
            is CodeResult.Success -> {
                prefs.token = result.loginToken
                connectAndSync(result.loginToken)
            }
            is CodeResult.NeedPassword -> {
                passwordTrackId = result.trackId
                _state.update {
                    it.copy(screen = Screen.PASSWORD, passwordHint = result.hint, passwordEmail = result.email)
                }
            }
            CodeResult.NeedRegister -> {
                _state.update { it.copy(screen = Screen.REGISTER) }
            }
            CodeResult.PasswordRequiredNotSet -> {
                // Nothing more this device can do: the password must be created on a
                // device that is already signed in; then the user retries from the phone.
                client.disconnect()
                _state.update {
                    it.copy(
                        screen = Screen.LOGIN_RESTRICTED,
                        loginRestrictedDetail = null,
                        loginSuspended = false,
                        recoveryUrl = recoveryUrlOrDefault(),
                    )
                }
            }
        }
    }
}

/** The server-provided recovery URL, or the official default. */
internal fun AppViewModel.recoveryUrlOrDefault(): String = client.recoveryUrl?.takeIf { it.isNotBlank() } ?: MAX_RECOVERY_DEFAULT

/** "Повторить вход" on the restricted screen (or an expired login step): start over. */
fun AppViewModel.restartLogin() {
    passwordTrackId = null
    _state.update {
        it.copy(
            screen = Screen.LOGIN,
            error = null,
            passwordHint = null,
            passwordEmail = null,
            loginRestrictedDetail = null,
            loginSuspended = false,
            restore = null,
        )
    }
}

/** Starts the offline demo session against [DemoMaxApi] (no network). */
internal fun AppViewModel.startDemo() {
    demoPending = false
    val demo = DemoMaxApi()
    client = demo
    viewModelScope.launch {
        val result = client.sync("demo")
        _state.update {
            it.copy(
                screen = Screen.CHATS,
                demoMode = true,
                account = result.account,
                chats = result.chats,
                contacts = result.contacts,
                contactsList = result.contactsList,
                groupMembers = it.groupMembers + result.peers,
                onlineUsers = result.online,
                presence = result.presence,
                privacy = result.privacy,
                reactionsMenu = result.reactionsMenu,
                pinLimit = result.pinLimit,
                pollsInDialogs = result.pollsInDialogs,
                // The demo has no live pushes, so its typing hint is set once and stays.
                typing = demo.typingNow,
                busy = false,
                error = null,
                reconnecting = false,
            )
        }
        loadFolders()
    }
}

fun AppViewModel.submitRegister(firstName: String) =
    launchBusy {
        val token = client.register(firstName.trim())
        prefs.token = token
        connectAndSync(token)
    }

fun AppViewModel.submitPassword(password: String) =
    launchBusy {
        val trackId = passwordTrackId ?: error("Нет идентификатора пароля")
        val token =
            try {
                client.checkPassword(password, trackId)
            } catch (e: AuthSessionExpiredException) {
                // The password track is dead (timed out / attempts exhausted): the
                // official client sends the user back to the phone step, so do we.
                restartLogin()
                _state.update { it.copy(error = e.message) }
                return@launchBusy
            }
        prefs.token = token
        connectAndSync(token)
    }

// ------------------------------------------------------------------ forgotten password

/**
 * "Забыли пароль?" on the password step. Only possible when the account has a recovery
 * e-mail (the challenge names it); the code goes there, on the challenge's own track.
 */
fun AppViewModel.startPasswordRestore() {
    val email = _state.value.passwordEmail ?: return
    launchBusy {
        val trackId = passwordTrackId ?: error("Нет идентификатора пароля")
        val info = restoreCall { client.restoreSendEmailCode(trackId) } ?: return@launchBusy
        restoreNewPassword = null
        _state.update {
            it.copy(
                screen = Screen.PASSWORD_RESTORE,
                restore = PasswordRestore(RestoreStep.EMAIL_CODE, email, info.codeLength, nowMillis() + info.resendAfterMs),
            )
        }
    }
}

fun AppViewModel.restoreResendCode() =
    launchBusy {
        val trackId = passwordTrackId ?: error("Нет идентификатора пароля")
        val info = restoreCall { client.restoreSendEmailCode(trackId) } ?: return@launchBusy
        _state.update { s ->
            s.copy(
                restore =
                    s.restore?.copy(
                        codeLength = info.codeLength ?: s.restore.codeLength,
                        resendAtMs =
                            nowMillis() + info.resendAfterMs,
                    ),
            )
        }
    }

fun AppViewModel.restoreSubmitCode(code: String) =
    launchBusy {
        val trackId = passwordTrackId ?: error("Нет идентификатора пароля")
        restoreCall { client.restoreCheckEmailCode(trackId, code.trim()) } ?: return@launchBusy
        _state.update { s -> s.copy(restore = s.restore?.copy(step = RestoreStep.NEW_PASSWORD)) }
    }

internal const val PASSWORD_MISMATCH_ERROR = "Пароли не совпадают, попробуйте ещё раз"

internal data class ValidatedHint(
    val value: String?,
)

/** Trims [rawHint], skips blank hints, and validates non-blank hints on [trackId]. */
internal suspend fun AppViewModel.validateOptionalHintOnTrack(
    trackId: String,
    rawHint: String,
): ValidatedHint {
    val normalized = rawHint.trim().ifBlank { null }
    if (normalized != null) client.twoFaValidateHint(trackId, normalized)
    return ValidatedHint(normalized)
}

fun AppViewModel.restoreSubmitPassword(
    password: String,
    repeat: String,
) {
    if (password != repeat) {
        _state.update { it.copy(error = PASSWORD_MISMATCH_ERROR) }
        return
    }
    launchBusy {
        val trackId = passwordTrackId ?: error("Нет идентификатора пароля")
        restoreCall { client.twoFaValidatePassword(trackId, password) } ?: return@launchBusy
        restoreNewPassword = password
        _state.update { s -> s.copy(restore = s.restore?.copy(step = RestoreStep.HINT)) }
    }
}

/** Last step: optional hint, then set the password — which also signs the user in. */
fun AppViewModel.restoreSubmitHint(hint: String) =
    launchBusy {
        val trackId = passwordTrackId ?: error("Нет идентификатора пароля")
        val password = restoreNewPassword ?: error("Сначала придумайте пароль")
        val validated = restoreCall { validateOptionalHintOnTrack(trackId, hint) } ?: return@launchBusy
        val token = restoreCall { client.restorePassword(trackId, password, validated.value) } ?: return@launchBusy
        restoreNewPassword = null
        _state.update { it.copy(restore = null) }
        prefs.token = token
        connectAndSync(token)
    }

/** Back from the restore flow to the password step. */
fun AppViewModel.cancelPasswordRestore() {
    restoreNewPassword = null
    _state.update { it.copy(screen = Screen.PASSWORD, restore = null, error = null) }
}

/** Runs a restore step; a dead track sends the user back to the phone step, like elsewhere. */
internal suspend fun <T> AppViewModel.restoreCall(block: suspend () -> T): T? =
    try {
        block()
    } catch (e: AuthSessionExpiredException) {
        restoreNewPassword = null
        restartLogin()
        _state.update { it.copy(error = e.message, restore = null) }
        null
    }

internal suspend fun AppViewModel.connectAndSync(token: String) {
    // The shared client may already be connected (and already synced once) from
    // a previous Activity/background session, and sync is once-per-connection —
    // so always (re)connect fresh here.
    client.disconnect()
    client.connect(prefs.deviceId, prefs.mtInstance)
    val result = client.sync(token)
    applySync(result) { it.copy(screen = Screen.CHATS, busy = false) }
    ratePrompt.recordUse(nowMillis())
    resolveDialogTitles()
    afterSync()
    pendingInvite?.let { invite ->
        pendingInvite = null
        openInvite(invite)
    }
    // If a notification asked us to open a specific chat, do it now.
    val pending = pendingOpenChatId
    if (pending != null) {
        pendingOpenChatId = null
        result.chats.firstOrNull { it.id == pending }?.let { openChat(it) }
    }
}

fun AppViewModel.sendMedia(
    items: List<PickedMedia>,
    caption: String,
) {
    val chat = _state.value.currentChat ?: return
    val myId = _state.value.account?.userId ?: return
    if (items.isEmpty()) return
    val replyToId = _state.value.replyingTo?.id
    // A message can only carry so many attachments (the official client caps it
    // with a server-set `max-attach-count`, 10 by default), so a bigger pick goes
    // out as several messages. The caption rides on the first one.
    val sends =
        items.chunked(MAX_ATTACHES_PER_MESSAGE).mapIndexed { chunkIndex, chunk ->
            OutgoingSend(
                chatId = chat.id,
                cid = nextCid(),
                caption = if (chunkIndex == 0) caption.trim() else "",
                replyToId = if (chunkIndex == 0) replyToId else null,
                items = chunk,
            )
        }
    sends.forEach { send -> outgoing[send.cid] = send }
    _state.update { st ->
        st.copy(
            replyingTo = null,
            pendingSends =
                sends.fold(st.pendingSends) { acc, send ->
                    acc.plusPending(
                        chat.id,
                        Message(
                            id = null,
                            cid = send.cid,
                            chatId = send.chatId,
                            senderId = myId,
                            text = send.caption,
                            time = send.cid,
                            pending = send.items.map { PendingAttach(it.content.previewModel, it.kind) },
                        ),
                    )
                },
        )
    }
    startSend(sends)
}

/**
 * Drops a pending send: cancels its upload if one is running, and takes the
 * bubble off the chat. The way out of a send that won't go through.
 */
fun AppViewModel.discardPendingSend(message: Message) {
    val cid = message.cid ?: return
    if (message.id != null) return // a delivered message isn't ours to discard
    activeSends.remove(cid)?.cancel()
    outgoing.remove(cid)
    _state.update {
        it.copy(
            pendingSends = it.pendingSends.minusPending(message.chatId, cid),
            sendingAttachment = activeSends.isNotEmpty(),
        )
    }
}

/**
 * Sends a finished recording as a voice message.
 *
 * Uses the same optimistic bubble as any other attachment, so it appears at once
 * with a progress ring and can be retried or discarded if the upload fails.
 */
fun AppViewModel.sendVoice(recorded: RecordedVoice) =
    sendSolo(
        SoloRecording(
            content = recorded.content,
            durationSeconds = recorded.durationSeconds,
            isVideoNote = false,
        ),
    )

/**
 * Sends [media] as a round video message rather than a plain video attachment.
 */
fun AppViewModel.sendVideoNote(media: PickedMedia) =
    sendSolo(
        SoloRecording(
            content = media.content,
            // The camera capture doesn't report a length; the server and the
            // receiving client can work it out from the file.
            durationSeconds = 0,
            isVideoNote = true,
        ),
    )

internal fun AppViewModel.sendSolo(recording: SoloRecording) {
    val chat = _state.value.currentChat ?: return
    val myId = _state.value.account?.userId ?: return
    val send =
        OutgoingSend(
            chatId = chat.id,
            cid = nextCid(),
            caption = "",
            replyToId = _state.value.replyingTo?.id,
            items = emptyList(),
            solo = recording,
        )
    outgoing[send.cid] = send
    _state.update {
        it.copy(
            replyingTo = null,
            pendingSends =
                it.pendingSends.plusPending(
                    chat.id,
                    Message(
                        id = null,
                        cid = send.cid,
                        chatId = send.chatId,
                        senderId = myId,
                        text = "",
                        time = send.cid,
                        // Its own thumbnail-less pending entry: the bubble shows a
                        // ring while the clip goes up.
                        pending = listOf(PendingAttach(preview = null, kind = PickedKind.FILE)),
                    ),
                ),
        )
    }
    startSend(listOf(send))
}

/**
 * Retries a bubble whose attachments failed. Items that had already uploaded are
 * not sent up again, and the original cid is reused so a send the server did
 * receive (but never acknowledged to us) is deduplicated rather than doubled.
 */
fun AppViewModel.retrySend(message: Message) {
    val cid = message.cid ?: return
    val send = outgoing[cid] ?: return
    if (cid in activeSends) return // already on its way
    mapPending(send.chatId, cid) { m ->
        m.copy(
            pending =
                m.pending.mapIndexed { i, p ->
                    if (send.attaches.getOrNull(i) == null) {
                        p.copy(state = UploadState.QUEUED, progress = 0f)
                    } else {
                        p
                    }
                },
        )
    }
    _state.update { it.copy(error = null) }
    startSend(listOf(send))
}

/**
 * Runs [sends] one after another in a single job, so uploads take turns on the
 * connection instead of fighting over it, and any of their bubbles can cancel it.
 */
internal fun AppViewModel.startSend(sends: List<OutgoingSend>) {
    val queue = sends.filter { it.cid !in activeSends }
    if (queue.isEmpty()) return
    // LAZY: the job must be registered before it runs, or a fast completion would
    // tidy up entries that hadn't been added yet.
    val job =
        viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                queue.forEach { send -> performSend(send) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(error = e.message ?: "Ошибка отправки") }
            } finally {
                queue.forEach { activeSends.remove(it.cid) }
                _state.update { it.copy(sendingAttachment = activeSends.isNotEmpty()) }
            }
        }
    queue.forEach { activeSends[it.cid] = job }
    _state.update { it.copy(sendingAttachment = true) }
    job.start()
}

/** Uploads whatever [send] still needs, then delivers it. */
internal suspend fun AppViewModel.performSend(send: OutgoingSend) {
    send.solo?.let { recording ->
        performSoloSend(send, recording)
        return
    }
    var failed = 0
    send.items.forEachIndexed { index, media ->
        if (send.attaches[index] != null) return@forEachIndexed // already up
        updatePending(send.chatId, send.cid, index) {
            it.copy(state = UploadState.UPLOADING, progress = 0f)
        }
        // Progress arrives per written buffer; only meaningful steps are
        // published, so a big file doesn't cause a state update per chunk.
        val onProgress = throttledUploadProgress(send.chatId, send.cid, index)
        try {
            send.attaches[index] =
                when (media.kind) {
                    PickedKind.PHOTO ->
                        client.uploadPhoto(media.content, media.fileName, media.mime, onProgress = onProgress)
                    PickedKind.VIDEO ->
                        client.uploadVideo(media.content, media.fileName, media.mime, onProgress)
                    PickedKind.FILE ->
                        client.uploadFile(media.content, media.fileName, media.mime, onProgress)
                }
            updatePending(send.chatId, send.cid, index) {
                it.copy(state = UploadState.DONE, progress = 1f)
            }
        } catch (e: CancellationException) {
            // Discarded mid-upload: stop here rather than working through the rest.
            throw e
        } catch (e: Throwable) {
            // One bad item must not sink the others.
            failed++
            ratePrompt.recordProblem(nowMillis())
            updatePending(send.chatId, send.cid, index) { it.copy(state = UploadState.FAILED) }
        }
    }
    val ready = send.attaches.filterNotNull()
    if (ready.isEmpty()) {
        // Nothing made it: the bubble stays, showing what failed.
        _state.update { it.copy(error = "Не удалось загрузить вложения") }
        return
    }
    val sent =
        try {
            deliver(send, ready, send.cid, send.caption)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Uploaded, but the message itself didn't go out — the bubble has
            // to say so rather than showing finished rings. The attaches are
            // kept, so a retry goes straight to sending.
            markPendingFailed(send.chatId, send.cid)
            throw e
        }
    finishSend(send, sent, failed)
}

/**
 * Sends a recording, briefly retrying a refusal.
 *
 * A freshly uploaded clip is refused for a moment while the server finishes with
 * it, and it doesn't announce when it's done — so the send is attempted again a
 * couple of times with a short backoff. That is fast when the clip is already
 * usable, and it is what the user was otherwise doing by hand. Three attempts at
 * most: a genuine rejection should surface rather than hide behind retries.
 *
 * Every attempt reuses the same cid, so a send the server did receive is
 * deduplicated rather than doubled.
 */
internal suspend fun AppViewModel.deliverSolo(
    send: OutgoingSend,
    attach: OutAttach,
): List<Message> {
    var last: Throwable? = null
    for (attempt in 0 until VOICE_SEND_ATTEMPTS) {
        if (attempt > 0) delay(voiceSendRetryDelayMs * attempt)
        try {
            return deliver(send, listOf(attach), send.cid, caption = "")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            last = e
            // Printed so the reason a fresh recording is refused can be read off
            // logcat (`./dev.sh logs`). If it turns out not to be the server still
            // ingesting the clip, this ladder is the wrong fix and should go.
            println("Avenarius: voice send attempt ${attempt + 1} refused: ${e.message}")
        }
    }
    throw last ?: IllegalStateException("Не удалось отправить голосовое сообщение")
}

/** Uploads a recording (if it isn't up already) and sends it. */
internal suspend fun AppViewModel.performSoloSend(
    send: OutgoingSend,
    recording: SoloRecording,
) {
    updatePending(send.chatId, send.cid, 0) { it.copy(state = UploadState.UPLOADING, progress = 0f) }
    val attach =
        send.soloAttach ?: run {
            val onProgress = throttledUploadProgress(send.chatId, send.cid, 0)
            try {
                if (recording.isVideoNote) {
                    client.uploadVideoNote(recording.content, recording.durationSeconds, onProgress)
                } else {
                    client.uploadVoice(recording.content, recording.durationSeconds, onProgress)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                markPendingFailed(send.chatId, send.cid)
                throw e
            }
        }
    // Kept, so a retry after a failed send doesn't upload the clip again.
    send.soloAttach = attach
    updatePending(send.chatId, send.cid, 0) { it.copy(state = UploadState.DONE, progress = 1f) }
    val sent =
        try {
            deliverSolo(send, attach)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            markPendingFailed(send.chatId, send.cid)
            throw e
        }
    finishSend(send, sent, failedCount = 0)
}

/**
 * Sends [attaches] as one message — or, if the server says that is more than a
 * message may carry, as two halves and so on down.
 *
 * The ceiling isn't published (the official client reads a `max-attach-count`
 * from its server config, 10 by default) and this error may also be about total
 * size rather than count, so it is discovered here instead of assumed. Only the
 * first message keeps the caption.
 */
internal suspend fun AppViewModel.deliver(
    send: OutgoingSend,
    attaches: List<OutAttach>,
    cid: Long,
    caption: String,
    replyToId: String? = send.replyToId,
): List<Message> =
    try {
        listOfNotNull(client.sendMessage(send.chatId, caption, cid, replyToId, attaches))
    } catch (e: Throwable) {
        if (attaches.size <= 1 || !isAttachLimitError(e)) throw e
        // Caption and reply link stay with the first message of a split.
        val half = attaches.size / 2
        deliver(send, attaches.take(half), cid, caption, replyToId) +
            deliver(send, attaches.drop(half), nextCid(), caption = "", replyToId = null)
    }

/** True if [error] is the server refusing a message for carrying too much. */
internal fun AppViewModel.isAttachLimitError(error: Throwable): Boolean {
    val text = error.message ?: return false
    return text.contains("max-size-reached", ignoreCase = true) ||
        text.contains("attachment.max", ignoreCase = true)
}

/**
 * Retires [send]'s bubble now that its message is away. Items that never
 * uploaded are left behind as their own failed bubble (under a fresh cid, since
 * [send]'s belongs to the message just sent) so they can still be retried.
 */
internal fun AppViewModel.finishSend(
    send: OutgoingSend,
    sent: List<Message>,
    failedCount: Int,
) {
    outgoing.remove(send.cid)
    val leftovers = send.items.filterIndexed { i, _ -> send.attaches[i] == null }
    val leftover =
        leftovers
            .takeIf { it.isNotEmpty() }
            ?.let { OutgoingSend(send.chatId, nextCid(), caption = "", replyToId = null, items = it) }
            ?.also { outgoing[it.cid] = it }
    val leftoverBubble =
        leftover?.let { ls ->
            Message(
                id = null,
                cid = ls.cid,
                chatId = ls.chatId,
                senderId = _state.value.account?.userId ?: 0L,
                text = "",
                time = ls.cid,
                pending = ls.items.map { PendingAttach(it.content.previewModel, it.kind, UploadState.FAILED) },
            )
        }
    _state.update { s ->
        val retired = s.pendingSends.minusPending(send.chatId, send.cid)
        s.copy(
            pendingSends = if (leftoverBubble == null) retired else retired.plusPending(send.chatId, leftoverBubble),
            messages =
                if (s.currentChat?.id == send.chatId) {
                    // Skip any the server already pushed to us.
                    val known = s.messages.mapNotNull { it.id }.toSet()
                    s.messages + sent.filter { it.id !in known }
                } else {
                    s.messages
                },
            notice = if (failedCount > 0) "Не отправлено вложений: $failedCount" else s.notice,
            chats = sent.fold(s.chats) { chats, m -> chats.withLastMessage(m) },
        )
    }
}

/** Marks every pending attachment of the local message [cid] as failed. */
internal fun AppViewModel.markPendingFailed(
    chatId: Long,
    cid: Long,
) = mapPending(chatId, cid) { m -> m.copy(pending = m.pending.map { it.copy(state = UploadState.FAILED) }) }

/** Applies [transform] to the [index]-th pending attachment of local message [cid]. */
internal fun AppViewModel.throttledUploadProgress(
    chatId: Long,
    cid: Long,
    index: Int,
): (Float) -> Unit =
    { fraction ->
        updatePending(chatId, cid, index) { p ->
            if (fraction - p.progress >= PROGRESS_STEP || fraction >= 1f) {
                p.copy(progress = fraction)
            } else {
                p
            }
        }
    }

internal fun AppViewModel.updatePending(
    chatId: Long,
    cid: Long,
    index: Int,
    transform: (PendingAttach) -> PendingAttach,
) = mapPending(chatId, cid) { m ->
    if (index !in m.pending.indices) {
        m
    } else {
        m.copy(pending = m.pending.mapIndexed { i, p -> if (i == index) transform(p) else p })
    }
}

internal fun AppViewModel.mapPending(
    chatId: Long,
    cid: Long,
    transform: (Message) -> Message,
) {
    _state.update { s ->
        val current = s.pendingSends[chatId] ?: return@update s
        s.copy(
            pendingSends =
                s.pendingSends + (chatId to current.map { if (it.cid == cid) transform(it) else it }),
        )
    }
}

/**
 * Entry point for media shared in from another app: show the chat picker so the
 * user can choose a destination. Ignored if we aren't signed in yet.
 */

fun AppViewModel.loadStickerShelf() {
    if (_state.value.stickerShelf != null || shelfLoading) return
    shelfLoading = true
    viewModelScope.launch {
        try {
            val shelf = client.getStickerShelf()
            _state.update { it.copy(stickerShelf = shelf) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            _state.update { it.copy(notice = e.message ?: "Не удалось загрузить стикеры") }
        } finally {
            shelfLoading = false
        }
    }
}

/** Fetches whichever of [ids] (the open set, or the recents) aren't known yet, in one go. */
fun AppViewModel.loadStickers(ids: List<Long>) {
    val missing = ids.filter { it !in _state.value.stickers && it !in stickersAsked }
    if (missing.isEmpty()) return
    stickersAsked += missing
    viewModelScope.launch {
        try {
            val got = client.getStickers(missing)
            _state.update { it.copy(stickers = it.stickers + got.associateBy { s -> s.id }) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            stickersAsked -= missing.toSet()
            _state.update { it.copy(notice = e.message ?: "Не удалось загрузить стикеры") }
        }
    }
}

/** Sends [sticker] to the open chat (a reply, if one is set up), and puts it first among the recents. */
fun AppViewModel.sendSticker(sticker: Sticker) {
    val chat = _state.value.currentChat ?: return
    val replyToId = _state.value.replyingTo?.id
    _state.update { s ->
        s.copy(
            replyingTo = null,
            stickerShelf = s.stickerShelf?.let { it.copy(recent = listOf(sticker.id) + (it.recent - sticker.id)) },
        )
    }
    sendLone(chat.id, OutAttach.Sticker(sticker.id), replyToId)
}

/** Sends a message that is only [attach] (a sticker, a poll) to [chatId] and shows the server's echo. */
internal fun AppViewModel.sendLone(
    chatId: Long,
    attach: OutAttach,
    replyToId: String? = null,
) {
    launchBusyless {
        val sent = client.sendMessage(chatId, "", nextCid(), replyToId, listOf(attach)) ?: return@launchBusyless
        _state.update { s ->
            val chats = s.chats.withLastMessage(sent)
            if (s.messages.any { it.id == sent.id } ||
                s.currentChat?.id != chatId
            ) {
                s.copy(chats = chats)
            } else {
                s.copy(messages = s.messages + sent, chats = chats)
            }
        }
    }
}

/** Sends a new poll to the open chat: [question], 2–12 [answers], the server's [settings] bits. */
fun AppViewModel.sendPoll(
    question: String,
    answers: List<String>,
    settings: Int,
) {
    val chat = _state.value.currentChat ?: return
    val title = question.trim()
    val texts = answers.map { it.trim() }.filter { it.isNotEmpty() }
    if (title.isEmpty() || texts.size < 2) return
    sendLone(chat.id, OutAttach.Poll(title, texts, settings))
}

/** A transient message in the snackbar. */
