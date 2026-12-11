package com.avenarius.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.avenarius.app.data.AppCache
import com.avenarius.app.data.CachedSession
import com.avenarius.app.data.MessageCache
import com.avenarius.app.data.PlatformSpreadsheetFetcher
import com.avenarius.app.data.Prefs
import com.avenarius.app.data.RatePrompt
import com.avenarius.app.data.SpreadsheetAuthRequiredException
import com.avenarius.app.data.SpreadsheetCache
import com.avenarius.app.data.SpreadsheetContactEntry
import com.avenarius.app.data.SpreadsheetFetcher
import com.avenarius.app.data.SpreadsheetSnapshot
import com.avenarius.app.data.mergeGidCsvIntoSheets
import com.avenarius.app.data.parseGoogleSpreadsheetGid
import com.avenarius.app.data.parseSpreadsheetBytes
import com.avenarius.app.data.resolveGoogleSpreadsheetGidCsvUrl
import com.avenarius.app.data.resolveSpreadsheetExportUrls
import com.avenarius.app.model.Account
import com.avenarius.app.model.BotButton
import com.avenarius.app.model.CallStatus
import com.avenarius.app.model.Chat
import com.avenarius.app.model.ChatFolder
import com.avenarius.app.model.DeviceContact
import com.avenarius.app.model.FileAttach
import com.avenarius.app.model.MaxLink
import com.avenarius.app.model.MediaAttach
import com.avenarius.app.model.MediaContent
import com.avenarius.app.model.MediaType
import com.avenarius.app.model.Message
import com.avenarius.app.model.MessageStatus
import com.avenarius.app.model.OutAttach
import com.avenarius.app.model.PickedMedia
import com.avenarius.app.model.Poll
import com.avenarius.app.model.Reaction
import com.avenarius.app.model.SearchResult
import com.avenarius.app.model.TextSpan
import com.avenarius.app.model.UploadState
import com.avenarius.app.model.UserInfo
import com.avenarius.app.model.dialogPeerId
import com.avenarius.app.model.editable
import com.avenarius.app.model.isSavedMessages
import com.avenarius.app.model.parseMaxLink
import com.avenarius.app.model.previewLabel
import com.avenarius.app.model.remapSpans
import com.avenarius.app.net.AuthRejectedException
import com.avenarius.app.net.BlockedPage
import com.avenarius.app.net.CallEngine
import com.avenarius.app.net.CallSession
import com.avenarius.app.net.FoldersUpdate
import com.avenarius.app.net.FoundUser
import com.avenarius.app.net.MaxApi
import com.avenarius.app.net.MaxClient
import com.avenarius.app.net.MessageHit
import com.avenarius.app.net.Privacy
import com.avenarius.app.net.SyncResult
import com.avenarius.app.net.applying
import com.avenarius.app.net.applyingOrder
import com.avenarius.app.net.isMaxProfileLimited
import com.avenarius.app.net.swapping
import com.avenarius.app.ui.components.recordRecentEmoji
import com.avenarius.app.ui.theme.Accent
import com.avenarius.app.ui.theme.ThemeMode
import com.avenarius.app.ui.theme.accentOf
import com.avenarius.app.ui.theme.prefValue
import com.avenarius.app.ui.theme.themeModeOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * Holds all app state and drives the [MaxClient]. Lives in commonMain, so the
 * exact same logic runs on Android and on desktop.
 */
class AppViewModel(
    internal val prefs: Prefs,
    // The client is app-scoped (shared with the background service), so the
    // ViewModel must NOT create or tear it down — it's injected.
    realClient: MaxApi,
    internal val cache: AppCache = AppCache(prefs.storage),
    internal val messageCache: MessageCache = MessageCache(prefs.storage),
    /** Pause before re-sending a recording the server wasn't ready for; 0 in tests. */
    internal val voiceSendRetryDelayMs: Long = VOICE_SEND_RETRY_DELAY_MS,
    /** The audio player. Substituted in tests, which must not touch the real one. */
    internal val voicePlayer: VoicePlayback = VoiceAudio,
    /**
     * Orchestrates voice/video calls (STAGE 1 + STAGE 2 + WebRTC). App-scoped on
     * Android (shared with the background service so an inbound call rings without
     * the Activity); the default is for desktop and tests.
     */
    internal val callSession: CallSession = CallSession(realClient, ::nowMillis),
    /** Background dispatcher for disk/JSON cache operations; overridden in unit tests. */
    internal val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    /** Spreadsheet downloader; defaults to live platform fetcher in production, null in fake-API tests. */
    internal val spreadsheetFetcher: SpreadsheetFetcher? = if (realClient is MaxClient) PlatformSpreadsheetFetcher else null,
) : ViewModel() {
    // Swappable: the demo login (Google Play review account) replaces this with an
    // offline [DemoMaxApi] so it never touches the real servers. [originalClient] is
    // the real one, restored on logout.
    internal val originalClient: MaxApi = realClient
    internal var client: MaxApi = realClient
    internal val spreadsheetCache = SpreadsheetCache(prefs.storage)
    internal var spreadsheetJob: Job? = null
    internal var spreadsheetContactImportJob: Job? = null

    /** The live media engine, for the call screen's video renderers. */
    fun currentCallEngine(): CallEngine? = callSession.engine

    @Suppress("ktlint:standard:backing-property-naming", "ktlint:standard:property-naming")
    internal val _state =
        MutableStateFlow(
            AppState(
                theme = themeModeOf(prefs.theme),
                accent = accentOf(prefs.accent),
                uiScale = prefs.uiScale,
                fontScale = prefs.fontScale,
                sendOnEnter = prefs.sendOnEnter,
                quickReaction = prefs.quickReaction,
                wallpaper = prefs.chatWallpaper,
                recentEmojis = prefs.recentEmojis,
                spreadsheetUrl = prefs.spreadsheetUrl,
            ),
        )

    /** Who qualifies for the rating card; persisted per install. */
    internal val ratePrompt = RatePrompt(prefs.storage)
    internal var ratePromptShownThisSession = false
    internal var lastCallEndAt = 0L
    internal var lastReconnectAt = 0L
    val state: StateFlow<AppState> = _state.asStateFlow()

    // High-frequency transient playback and download progress live outside AppState so
    // 100ms audio ticks and download progress steps never re-trigger AppState observers.
    @Suppress("ktlint:standard:backing-property-naming", "ktlint:standard:property-naming")
    internal val _playingVoice = MutableStateFlow<PlayingVoice?>(null)
    val playingVoice: StateFlow<PlayingVoice?> = _playingVoice.asStateFlow()

    @Suppress("ktlint:standard:backing-property-naming", "ktlint:standard:property-naming")
    internal val _downloadingFiles = MutableStateFlow<Map<Long, Float>>(emptyMap())
    val downloadingFiles: StateFlow<Map<Long, Float>> = _downloadingFiles.asStateFlow()

    /** Persists and applies the selected app theme. */
    fun setTheme(mode: ThemeMode) {
        prefs.theme = mode.prefValue()
        _state.update { it.copy(theme = mode) }
    }

    fun setAccent(accent: Accent) {
        prefs.accent = accent.name
        _state.update { it.copy(accent = accent) }
    }

    fun setUiScale(scale: Float) {
        prefs.uiScale = scale
        _state.update { it.copy(uiScale = prefs.uiScale) }
    }

    fun setFontScale(scale: Float) {
        prefs.fontScale = scale
        _state.update { it.copy(fontScale = prefs.fontScale) }
    }

    /** Updates the Google Spreadsheet / XLSX / CSV URL in Settings and triggers a sync. */
    fun setSpreadsheetUrl(url: String) {
        val trimmed = url.trim()
        val previous = prefs.spreadsheetUrl
        prefs.spreadsheetUrl = trimmed
        if (trimmed != previous) {
            prefs.spreadsheetFallbackUri = null
        }
        _state.update {
            it.copy(
                spreadsheetUrl = trimmed,
                spreadsheetError = null,
                spreadsheetNeedsAuth = false,
            )
        }
        if (trimmed.isEmpty()) {
            spreadsheetJob?.cancel()
            _state.update { it.copy(spreadsheet = null, spreadsheetLoading = false) }
            viewModelScope.launch(ioDispatcher) { spreadsheetCache.clear() }
        } else {
            refreshSpreadsheet(silent = false)
        }
    }

    /** Silently re-syncs the configured Google Spreadsheet when the cached snapshot is stale or its URL changed. */
    internal fun refreshSpreadsheetIfStale() {
        if (spreadsheetFetcher == null) return
        val s = _state.value
        if (s.demoMode || s.spreadsheetLoading || s.spreadsheetNeedsAuth || s.spreadsheetUrl.isBlank()) return
        val current = s.spreadsheet
        val urlChanged = current != null && current.sourceUrl != s.spreadsheetUrl.trim()
        val stale = current == null || urlChanged || (nowMillis() - current.fetchedAt) >= SPREADSHEET_STALE_MS
        if (stale) {
            refreshSpreadsheet(silent = true)
        }
    }

    /** Downloads and parses the configured spreadsheet so chats can automatically query it. */
    fun refreshSpreadsheet(silent: Boolean = false) {
        val url = _state.value.spreadsheetUrl.trim()
        if (url.isEmpty()) return
        val exportUrls = resolveSpreadsheetExportUrls(url)
        if (exportUrls.isEmpty()) {
            if (!silent) {
                _state.update {
                    it.copy(
                        spreadsheetLoading = false,
                        spreadsheetNeedsAuth = false,
                        spreadsheetError = "Укажите корректную ссылку на Google Таблицу или файл",
                    )
                }
            }
            return
        }
        val targetGid = parseGoogleSpreadsheetGid(url)
        val gidCsvUrl = resolveGoogleSpreadsheetGidCsvUrl(url)
        val fetcher = spreadsheetFetcher ?: PlatformSpreadsheetFetcher
        spreadsheetJob?.cancel()
        spreadsheetJob =
            viewModelScope.launch {
                _state.update { it.copy(spreadsheetLoading = true, spreadsheetError = null) }
                var lastError: Throwable? = null
                var loadedSheets: List<com.avenarius.app.data.SheetTab>? = null
                for (candidateUrl in exportUrls) {
                    try {
                        val tabs =
                            withContext(ioDispatcher) {
                                val bytes = fetcher.fetchBytes(candidateUrl)
                                val parsed = parseSpreadsheetBytes(bytes)
                                val isZip =
                                    bytes.size >= 4 &&
                                        bytes[0] == 0x50.toByte() &&
                                        bytes[1] == 0x4B.toByte()
                                if (isZip && targetGid != null && gidCsvUrl != null && candidateUrl.endsWith("format=xlsx")) {
                                    val gidCsvTabs =
                                        runCatching {
                                            val csvBytes = fetcher.fetchBytes(gidCsvUrl)
                                            parseSpreadsheetBytes(csvBytes, defaultSheetName = "Лист ($targetGid)")
                                        }.getOrNull()
                                    if (!gidCsvTabs.isNullOrEmpty()) {
                                        mergeGidCsvIntoSheets(parsed, gidCsvTabs, targetGid)
                                    } else {
                                        parsed
                                    }
                                } else {
                                    parsed
                                }
                            }
                        if (tabs.isEmpty()) {
                            throw IllegalStateException("В таблице нет данных")
                        }
                        loadedSheets = tabs
                        break
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: SpreadsheetAuthRequiredException) {
                        lastError = e
                        break
                    } catch (e: Throwable) {
                        lastError = e
                    }
                }
                if (loadedSheets == null && lastError is SpreadsheetAuthRequiredException) {
                    val fallbackUri = prefs.spreadsheetFallbackUri
                    if (!fallbackUri.isNullOrBlank()) {
                        loadedSheets =
                            runCatching {
                                withContext(ioDispatcher) {
                                    val bytes = fetcher.fetchBytes(fallbackUri)
                                    parseSpreadsheetBytes(bytes).takeIf { it.isNotEmpty() }
                                }
                            }.getOrNull()
                    }
                }
                if (loadedSheets != null) {
                    val sheetsWord = plural(loadedSheets.size, "лист", "листа", "листов")
                    persistAndPublishSpreadsheet(
                        sourceUrl = url,
                        sheets = loadedSheets,
                        noticeText = "Таблица загружена: ${loadedSheets.size} $sheetsWord",
                        keepExistingNotice = silent,
                    )
                } else {
                    val needsAuth = lastError is SpreadsheetAuthRequiredException
                    _state.update {
                        it.copy(
                            spreadsheetLoading = false,
                            spreadsheetNeedsAuth = needsAuth,
                            spreadsheetError =
                                if (silent && !needsAuth && it.spreadsheet != null) {
                                    null
                                } else {
                                    lastError?.message ?: "Не удалось прочитать таблицу"
                                },
                        )
                    }
                }
            }
    }

    /** Parses an imported local/Drive `.xlsx` or `.csv` file and caches it for chat lookup. */
    fun importSpreadsheetFile(
        fileName: String,
        bytes: ByteArray,
        persistentUri: String? = null,
    ) {
        spreadsheetJob?.cancel()
        if (!persistentUri.isNullOrBlank()) {
            prefs.spreadsheetFallbackUri = persistentUri
        }
        spreadsheetJob =
            viewModelScope.launch {
                _state.update { it.copy(spreadsheetLoading = true, spreadsheetError = null) }
                try {
                    val defaultTab = fileName.substringBeforeLast('.').ifBlank { "Лист 1" }
                    val tabs =
                        withContext(ioDispatcher) {
                            parseSpreadsheetBytes(bytes, defaultSheetName = defaultTab)
                        }
                    if (tabs.isEmpty()) {
                        throw IllegalStateException("Выбранный файл не содержит строк")
                    }
                    val source =
                        _state.value.spreadsheetUrl.ifBlank {
                            persistentUri ?: fileName
                        }
                    persistAndPublishSpreadsheet(
                        sourceUrl = source,
                        sheets = tabs,
                        noticeText = "Загружен файл: $fileName",
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    _state.update {
                        it.copy(
                            spreadsheetLoading = false,
                            spreadsheetError = e.message ?: "Не удалось прочитать файл таблицы",
                        )
                    }
                }
            }
    }

    private suspend fun persistAndPublishSpreadsheet(
        sourceUrl: String,
        sheets: List<com.avenarius.app.data.SheetTab>,
        noticeText: String?,
        keepExistingNotice: Boolean = false,
    ) {
        val snapshot =
            SpreadsheetSnapshot(
                sourceUrl = sourceUrl,
                fetchedAt = nowMillis(),
                sheets = sheets,
            )
        withContext(ioDispatcher) { spreadsheetCache.save(snapshot) }
        _state.update {
            it.copy(
                spreadsheet = snapshot,
                spreadsheetLoading = false,
                spreadsheetError = null,
                spreadsheetNeedsAuth = false,
                notice = if (keepExistingNotice) it.notice else noticeText,
            )
        }
    }

    /**
     * Handles a link the user tapped (in a message) or opened from outside the app.
     *
     * A Max link is resolved in-app; anything else is left to the caller, which
     * returns false so it can hand the URL to the browser.
     */
    fun openLink(url: String): Boolean {
        when (val link = parseMaxLink(url) ?: return false) {
            is MaxLink.JoinCall -> {
                if (groupCallsAvailable) {
                    startGroupCall(link)
                } else {
                    _state.update { it.copy(openExternally = link.url) }
                }
            }
            is MaxLink.Invite -> openInvite(link)
        }
        return true
    }

    // ---------------------------------------------------------------------
    // Calls
    // ---------------------------------------------------------------------

    /** Places an outgoing call to [userId]. Ignored in demo mode. */
    fun startCall(
        userId: Long,
        isVideo: Boolean,
    ) {
        if (_state.value.demoMode) {
            _state.update { it.copy(notice = "Звонки недоступны в демо-режиме") }
            return
        }
        val chatId = _state.value.currentChat?.id ?: userId
        val name = _state.value.contacts[userId] ?: _state.value.currentChat?.title
        val avatar =
            _state.value.contactsList
                .firstOrNull { it.id == userId }
                ?.avatarUrl
        callSession.placeCall(userId, chatId, isVideo, peerName = name, peerAvatarUrl = avatar)
    }

    fun acceptCall() = callSession.accept()

    fun startGroupCall(invite: MaxLink.JoinCall? = null) {
        val reason =
            when {
                _state.value.demoMode -> "Звонки недоступны в демо-режиме"
                !groupCallsAvailable -> "Групповые звонки доступны на Android"
                callSession.state.value != null -> "Сначала завершите текущий звонок"
                else -> null
            }
        if (reason != null) {
            showNotice(reason)
        } else {
            callSession.enterGroupCall(invite)
        }
    }

    fun declineCall() = callSession.decline()

    fun hangupCall() = callSession.hangup()

    fun toggleCallMic() = callSession.toggleMic()

    fun toggleCallCamera() = callSession.toggleCamera()

    fun toggleCallSpeaker() = callSession.toggleSpeaker()

    fun switchCallCamera() = callSession.switchCamera()

    /** Dismisses an ENDED call from the UI. */
    fun dismissCall() = callSession.clear()

    /**
     * Opens what an invite points at: a chat we are already in, or one the server
     * lets us join.
     */
    internal fun openInvite(invite: MaxLink.Invite) {
        // Already a member? Then this is just a pointer to a chat we have.
        knownChatFor(invite)?.let { chat ->
            openChat(chat)
            return
        }
        if (prefs.token == null) {
            // Not signed in yet: remember it and act once the session is up.
            pendingInvite = invite
            return
        }
        launchBusy {
            val outcome = joinByAnyForm(invite)
            val joined = outcome.getOrNull()
            if (outcome.isFailure) {
                // The server didn't recognise the invite in any form we know. Hand it
                // to the browser rather than leaving a tap that appears to do nothing.
                _state.update {
                    it.copy(
                        notice = "Ссылку не удалось открыть в приложении",
                        openExternally = invite.url,
                        error = null,
                    )
                }
                return@launchBusy
            }
            if (joined != null) {
                _state.update { s ->
                    val merged =
                        if (s.chats.any { it.id == joined.id }) {
                            s.chats.map { if (it.id == joined.id) joined else it }
                        } else {
                            s.chats + joined
                        }
                    s.copy(chats = merged.sortedByDescending { it.lastEventTime })
                }
                openChat(joined)
                return@launchBusy
            }
            // The server accepted the join but didn't describe the chat: re-sync and
            // find it by its link rather than guessing at the reply's shape. Awaited,
            // so the lookup below sees the fresh list.
            resync()
            val found = knownChatFor(invite)
            if (found != null) {
                openChat(found)
            } else {
                _state.update {
                    it.copy(notice = "Ссылку не удалось открыть в приложении", openExternally = invite.url)
                }
            }
        }
    }

    /**
     * Joins with whichever spelling of the invite the server accepts.
     *
     * The hash alone is what the official client sends, so it is tried first; the
     * other forms cover a deployment that wants the whole link. Only if every form is
     * refused does this fail — the caller then falls back to a browser.
     */
    internal suspend fun joinByAnyForm(invite: MaxLink.Invite): Result<Chat?> {
        var last: Result<Chat?> = Result.failure(IllegalStateException("Ссылка не найдена"))
        for (form in listOf(invite.token, invite.url, invite.link).distinct()) {
            last = runCatching { client.joinByLink(form) }
            if (last.isSuccess) return last
        }
        return last
    }

    /** Called once the UI has opened [AppState.openExternally]. */
    fun consumedExternalLink() = _state.update { it.copy(openExternally = null) }

    /** A chat we already have whose public link points at the same thing as [invite]. */
    internal fun knownChatFor(invite: MaxLink.Invite): Chat? =
        _state.value.chats.firstOrNull { chat ->
            val parsed = chat.link?.let { parseMaxLink(it) }
            parsed is MaxLink.Invite && parsed.token == invite.token
        }

    // An invite that arrived before the session was up.
    internal var pendingInvite: MaxLink.Invite? = null

    /** Opens the "About" screen. */
    fun openAbout() = _state.update { it.copy(screen = Screen.ABOUT) }

    // ------------------------------------------------------------------ login password (2FA)

    internal var twoFaTrackId: String? = null
    internal var twoFaPassword: String? = null
    internal var twoFaHint: String? = null
    internal var twoFaEmailVerified = false

    /** Opens Settings → "Пароль для входа". Asks the server for the current state first. */
    fun openTwoFa() {
        val known = _state.value.account?.twoFaEnabled
        twoFaTrackId = null
        twoFaPassword = null
        twoFaHint = null
        twoFaEmailVerified = false
        _state.update {
            it.copy(
                screen = Screen.TWOFA,
                error = null,
                twoFa = TwoFaFlow(step = if (known == true) TwoFaStep.CHECK else TwoFaStep.INTRO, enabled = known),
            )
        }
        viewModelScope.launch {
            // The official client asks for details on a track; try track-less first (no
            // side effects), then open a track and keep it for the steps that follow.
            var details = runCatching { client.twoFaDetails(null) }.getOrNull()
            if (details?.enabled == null) {
                details =
                    runCatching {
                        val track = client.twoFaCreateTrack()
                        twoFaTrackId = track
                        client.twoFaDetails(track)
                    }.getOrElse { e ->
                        // e.g. the server's "password can be changed only 24 h after
                        // login" — show it here rather than on the first tap.
                        _state.update { s -> s.copy(twoFa = s.twoFa?.copy(notice = e.message)) }
                        null
                    } ?: details
            }
            details ?: return@launch
            val enabled = details.enabled ?: known
            _state.update { s ->
                val flow = s.twoFa ?: return@update s
                // Only re-route while still on the entry step — never yank the user out
                // of a step they have already started.
                val step =
                    when {
                        flow.step != TwoFaStep.INTRO && flow.step != TwoFaStep.CHECK -> flow.step
                        enabled == true -> TwoFaStep.CHECK
                        else -> TwoFaStep.INTRO
                    }
                s.copy(
                    twoFa = flow.copy(step = step, enabled = enabled, hint = details.hint, email = details.email),
                    account = if (enabled != null) s.account?.copy(twoFaEnabled = enabled) else s.account,
                )
            }
        }
    }

    fun closeTwoFa() = _state.update { it.copy(screen = Screen.CHATS, tab = Tab.SETTINGS, twoFa = null, error = null) }

    /** Moves the flow on; a step change also retires the previous step's notice. */
    internal fun updateTwoFa(block: (TwoFaFlow) -> TwoFaFlow) =
        _state.update { s -> s.copy(twoFa = s.twoFa?.let(block)?.copy(notice = null)) }

    /** [launchBusy] for the 2FA flow: failures land in [TwoFaFlow.notice], not the global error. */
    internal fun launchTwoFa(block: suspend () -> Unit) {
        _state.update { s -> s.copy(busy = true, twoFa = s.twoFa?.copy(notice = null)) }
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { s -> s.copy(twoFa = s.twoFa?.copy(notice = e.message ?: "Ошибка")) }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    /** "Установить пароль" on the intro step. */
    fun twoFaStartSetup() =
        launchTwoFa {
            if (twoFaTrackId == null) twoFaTrackId = client.twoFaCreateTrack()
            updateTwoFa { it.copy(step = TwoFaStep.PASSWORD, changing = false) }
        }

    /** "Изменить пароль" on the manage step (track already password-confirmed). */
    fun twoFaChangePassword() = updateTwoFa { it.copy(step = TwoFaStep.PASSWORD, changing = true) }

    fun twoFaSubmitPassword(
        password: String,
        repeat: String,
    ) {
        if (password != repeat) {
            _state.update { s -> s.copy(twoFa = s.twoFa?.copy(notice = PASSWORD_MISMATCH_ERROR)) }
            return
        }
        launchTwoFa {
            val track = twoFaTrackId ?: error("Настройка пароля не начата")
            client.twoFaValidatePassword(track, password)
            twoFaPassword = password
            updateTwoFa { it.copy(step = TwoFaStep.HINT) }
        }
    }

    /** Hint step; a blank hint is simply skipped. */
    fun twoFaSubmitHint(hint: String) =
        launchTwoFa {
            val track = twoFaTrackId ?: error("Настройка пароля не начата")
            twoFaHint = validateOptionalHintOnTrack(track, hint).value
            // The official client asks for a recovery e-mail only when none is linked.
            if (_state.value.twoFa?.email == null) {
                updateTwoFa { it.copy(step = TwoFaStep.EMAIL) }
            } else {
                commitTwoFaPassword()
            }
        }

    fun twoFaSubmitEmail(email: String) =
        launchTwoFa {
            val track = twoFaTrackId ?: error("Настройка пароля не начата")
            val e = email.trim()
            client.twoFaVerifyEmail(track, e)
            updateTwoFa { it.copy(step = TwoFaStep.EMAIL_CODE, pendingEmail = e) }
        }

    /** "Пропустить" on the e-mail step. */
    fun twoFaSkipEmail() = launchTwoFa { commitTwoFaPassword() }

    fun twoFaSubmitEmailCode(code: String) =
        launchTwoFa {
            val track = twoFaTrackId ?: error("Настройка пароля не начата")
            client.twoFaCheckEmail(track, code.trim())
            twoFaEmailVerified = true
            commitTwoFaPassword()
        }

    internal suspend fun commitTwoFaPassword() {
        val track = twoFaTrackId ?: error("Настройка пароля не начата")
        val password = twoFaPassword ?: error("Пароль не задан")
        val changing = _state.value.twoFa?.changing == true
        client.twoFaSet(track, password, twoFaHint, update = changing, withEmail = twoFaEmailVerified)
        twoFaPassword = null
        _state.update { s ->
            s.copy(
                account = s.account?.copy(twoFaEnabled = true),
                twoFa = s.twoFa?.copy(step = TwoFaStep.DONE_SET, enabled = true, hint = twoFaHint),
            )
        }
    }

    /** Confirms the existing password (manage/remove need a password-confirmed track). */
    fun twoFaCheckPassword(password: String) =
        launchTwoFa {
            val track = twoFaTrackId ?: client.twoFaCreateTrack().also { twoFaTrackId = it }
            twoFaTrackId = client.twoFaCheckPassword(track, password)
            updateTwoFa { it.copy(step = TwoFaStep.MANAGE) }
        }

    /** "Отключить пароль" (after the confirmation dialog). */
    fun twoFaDisable() =
        launchTwoFa {
            val track = twoFaTrackId ?: error("Сначала подтвердите пароль")
            client.twoFaRemove(track)
            _state.update { s ->
                s.copy(
                    account = s.account?.copy(twoFaEnabled = false),
                    twoFa = s.twoFa?.copy(step = TwoFaStep.DONE_REMOVED, enabled = false, hint = null),
                )
            }
        }

    // Where the profile editor was opened from (our profile page or Settings), to go back there.
    internal var editProfileReturn = Screen.CHATS

    /** Opens the edit-profile screen (for the signed-in user). */
    fun openEditProfile() {
        val s = _state.value
        val myId = s.account?.userId ?: return
        editProfileReturn = s.screen
        _state.update { it.copy(screen = Screen.EDIT_PROFILE) }
        // From Settings our profile isn't loaded: fetch it, or the bio field would start
        // blank and saving would wipe the bio.
        if (s.viewingUser?.id != myId) {
            _state.update { it.copy(viewingUser = null) }
            viewModelScope.launch {
                runCatching { client.fetchUser(myId) }.getOrNull()?.let { me ->
                    _state.update { if (it.screen == Screen.EDIT_PROFILE) it.copy(viewingUser = me) else it }
                }
            }
        }
    }

    internal fun AppState.leavingEditProfile() =
        copy(screen = editProfileReturn, viewingUser = viewingUser.takeIf { editProfileReturn == Screen.USER })

    /**
     * Saves the profile: uploads [avatar] (if any) as the new photo, then PROFILE-updates
     * name + bio. On success refreshes our account/profile and goes back where the editor was opened from.
     */
    fun saveProfile(
        firstName: String,
        lastName: String,
        description: String,
        avatar: PickedMedia?,
    ) {
        val myId = _state.value.account?.userId ?: return
        launchBusy {
            val token = avatar?.let { client.uploadPhoto(it.content, it.fileName, it.mime, profile = true).token }
            client.updateProfile(
                firstName.trim(),
                lastName.trim().ifBlank { null },
                description.trim().ifBlank { null },
                token,
            )
            // Re-fetch our own profile so the new avatar/bio show immediately.
            val me = runCatching { client.fetchUser(myId) }.getOrNull()
            _state.update { s ->
                s
                    .copy(
                        account =
                            s.account?.copy(
                                firstName = firstName.trim(),
                                lastName = lastName.trim().ifBlank { null },
                                avatarUrl = me?.avatarUrl ?: s.account.avatarUrl,
                            ),
                        viewingUser = me ?: s.viewingUser,
                    ).leavingEditProfile()
            }
        }
    }

    internal var pendingPhone: String? = null

    // Google Play review "demo account": this phone + code starts an offline session.
    internal var demoPending = false

    /**
     * A media send in progress: its items and whatever has uploaded so far. Held
     * here rather than in [AppState] because it owns live content handles; the
     * state only carries what the bubble needs to draw itself.
     */
    internal class OutgoingSend(
        val chatId: Long,
        val cid: Long,
        val caption: String,
        val replyToId: String?,
        val items: List<PickedMedia>,
        /** Set instead of [items] when this send is one self-contained recording. */
        val solo: SoloRecording? = null,
        /** Parallel to [items]; non-null once that item has uploaded. */
        val attaches: MutableList<OutAttach?> = MutableList(items.size) { null },
    ) {
        /** A solo send has one attachment, tracked separately from [attaches]. */
        var soloAttach: OutAttach? = null
    }

    /**
     * A recording sent on its own: a voice message or a round video message. They
     * differ only in which upload they use and how they are drawn, so they share the
     * send, retry and cancel machinery.
     */
    internal class SoloRecording(
        val content: MediaContent,
        val durationSeconds: Int,
        val isVideoNote: Boolean,
    )

    // Retry material for the bubbles in [AppState.pendingSends], keyed by cid.
    internal val outgoing = mutableMapOf<Long, OutgoingSend>()

    internal var lastCid = 0L

    /**
     * A client id for an outgoing message. Wall-clock millis on its own can repeat —
     * two sends inside the same millisecond would share a cid, which the server uses
     * to deduplicate and we use to match a bubble to its echo — so it only ever
     * moves forward.
     */
    internal fun nextCid(): Long {
        val now = nowMillis()
        lastCid = if (now > lastCid) now else lastCid + 1
        return lastCid
    }

    // cids with an upload/send job running, so a retry can't double-fire.
    internal val activeSends = mutableMapOf<Long, Job>()

    // Users already asked for this session (whether or not the server answered). Declared
    // before init, which resolves titles on its first sync.
    internal val askedUsers = mutableSetOf<Long>()

    // Unsent per-chat input, populated off the main thread at startup and flushed on debounce.
    internal val drafts = mutableMapOf<Long, String>()
    internal var draftFlushJob: Job? = null

    /** Contacts added locally (or restored from disk cache) that may not have a 1:1 dialog on the server yet. */
    internal val localAddedContacts = LinkedHashMap<Long, UserInfo>()

    /**
     * Contacts persisted locally in [AppCache] when MAX's server temporarily limits OP_CONTACT_UPDATE
     * (`"Can't add contact. Profile is limited"`). Preserved across refreshes and restarts.
     */
    internal val pinnedLocalContacts = LinkedHashMap<Long, UserInfo>()
    internal var pinnedContactsLoadedForUid: Long? = null

    /** Contact ids restored from [AppCache] on cold start, verified once via CONTACT_INFO after the first sync. */
    internal val restoredContactIds = HashSet<Long>()

    init {
        // Mirror the call session's state into AppState for the call UI.
        viewModelScope.launch {
            callSession.state.collect { call ->
                if (call?.status == CallStatus.ENDED) lastCallEndAt = nowMillis()
                // A call is never the moment to ask for a rating.
                _state.update { it.copy(call = call, showRatePrompt = it.showRatePrompt && call == null) }
            }
        }
        // An inbound call is ringing (the session picks it up itself); we only know the
        // caller's name/avatar, so supply those for the call UI.
        viewModelScope.launch {
            originalClient.incomingCalls.collect { call ->
                val name = _state.value.contacts[call.callerId]
                val avatar =
                    _state.value.contactsList
                        .firstOrNull { it.id == call.callerId }
                        ?.avatarUrl
                if (name != null || avatar != null) callSession.setPeerInfo(call.conversationId, name, avatar)
            }
        }
        // Forward server-pushed messages into whichever chat is open AND keep the
        // chat-list row live (preview text, timestamp, unread badge, ordering).
        viewModelScope.launch {
            client.incoming.collect { msg ->
                clearTyping(msg.chatId, msg.senderId)
                val openChatId = _state.value.currentChat?.id
                val isOpen = openChatId == msg.chatId
                val fromMe =
                    _state.value.account
                        ?.userId
                        ?.let { it == msg.senderId } ?: false
                val alreadyShown = isOpen && _state.value.messages.any { it.id != null && it.id == msg.id }
                _state.update { s ->
                    // Replace an existing message (picks up edits/reaction changes if
                    // they arrive as op128) or append a genuinely new one.
                    val messages =
                        when {
                            !isOpen -> s.messages
                            alreadyShown -> s.messages.map { if (it.id == msg.id) msg else it }
                            else -> s.messages + msg
                        }
                    // Our own echo (matched on the cid we sent): the server's copy is
                    // now in the list, so the local bubble has done its job.
                    val prunedPending =
                        msg.cid?.let { cid ->
                            outgoing.remove(cid)
                            s.pendingSends.minusPending(msg.chatId, cid)
                        } ?: s.pendingSends
                    val chatIndex = s.chats.indexOfFirst { it.id == msg.chatId }
                    val updated =
                        if (chatIndex >= 0) {
                            val row = s.chats[chatIndex].withLastMessage(msg)
                            val updatedRow = if (!isOpen && !fromMe) row.copy(unreadCount = row.unreadCount + 1) else row
                            s.chats.withChatAt(chatIndex, updatedRow)
                        } else {
                            // A message for a chat not in our list: a dialog we deleted that
                            // the other side revived, or a new dialog whose NOTIF_CHAT we
                            // missed. Synthesize a row so it appears immediately (the title
                            // is refined on the next sync). For a 1:1 dialog the chatId is
                            // myId xor otherUserId, so it equals myId xor senderId here.
                            val myId = s.account?.userId
                            val isDialog = myId != null && msg.chatId == (myId xor msg.senderId)
                            val title =
                                if (isDialog) s.contacts[msg.senderId] ?: "Диалог ${msg.chatId}" else "Чат"
                            s.chats.withChatAt(
                                s.chats.size,
                                Chat(
                                    id = msg.chatId,
                                    title = title,
                                    lastMessageText = msg.previewLabel(),
                                    lastEventTime = msg.time,
                                    lastSenderId = msg.senderId,
                                    lastMessageTime = msg.time,
                                    unreadCount = if (fromMe) 0 else 1,
                                    isDialog = isDialog,
                                ),
                            )
                        }
                    s.copy(
                        messages = messages,
                        pendingSends = prunedPending,
                        chats = updated,
                    )
                }
                if (isOpen && !fromMe) resolveUnknownSenders(listOf(msg))
            }
        }
        // Apply read-mark updates (op130): turn our sent messages ✓ -> ✓✓ live.
        viewModelScope.launch {
            client.readMarks.collect { rm ->
                val myId = _state.value.account?.userId ?: return@collect
                // Our own mark: we read this chat on another device (e.g. the official app).
                if (rm.userId == myId) {
                    _state.update { s ->
                        val chats =
                            s.chats.mapIfAnyChanged {
                                if (it.id == rm.chatId && it.unreadCount != 0) it.copy(unreadCount = 0) else it
                            }
                        if (chats === s.chats) s else s.copy(chats = chats)
                    }
                    return@collect
                }
                // Only the OTHER party reading our messages flips them to ✓✓.
                _state.update { s ->
                    // Persist the new read mark on the chat so re-opening it (same
                    // session) still shows ✓✓ — not just the currently open messages.
                    fun applyReadMark(chat: Chat): Chat {
                        if (chat.id != rm.chatId) return chat
                        val nextOther = maxOf(chat.otherReadMark, rm.mark)
                        val nextMarks = chat.readMarks.plusMark(rm.userId, rm.mark)
                        return if (nextOther == chat.otherReadMark && nextMarks == chat.readMarks) {
                            chat
                        } else {
                            chat.copy(otherReadMark = nextOther, readMarks = nextMarks)
                        }
                    }

                    val chats = s.chats.mapIfAnyChanged(::applyReadMark)
                    val current = s.currentChat?.let(::applyReadMark)
                    // Keep an open "who read this" sheet current too.
                    val sheetMarks =
                        if (s.currentChat?.id == rm.chatId) {
                            val next = s.readMarks.plusMark(rm.userId, rm.mark)
                            if (next == s.readMarks) s.readMarks else next
                        } else {
                            s.readMarks
                        }
                    val messages =
                        if (s.currentChat?.id == rm.chatId) {
                            s.messages.mapIfAnyChanged { m ->
                                if (m.senderId == myId && m.time <= rm.mark && m.status != MessageStatus.READ) {
                                    m.copy(status = MessageStatus.READ)
                                } else {
                                    m
                                }
                            }
                        } else {
                            s.messages
                        }
                    if (chats === s.chats && current === s.currentChat && messages === s.messages && sheetMarks === s.readMarks) {
                        s
                    } else {
                        s.copy(chats = chats, currentChat = current, messages = messages, readMarks = sheetMarks)
                    }
                }
            }
        }
        // Live presence: flip the green dot on/off as contacts come and go.
        viewModelScope.launch {
            client.presence.collect { p ->
                _state.update {
                    val wasOnline = p.userId in it.onlineUsers
                    if (wasOnline == p.online && it.presence[p.userId] == p) {
                        it
                    } else {
                        it.copy(
                            onlineUsers = if (p.online) it.onlineUsers + p.userId else it.onlineUsers - p.userId,
                            presence = it.presence + (p.userId to p),
                        )
                    }
                }
            }
        }
        // Typing pushes (op129): remember who is typing where and forget them after
        // TYPING_TTL_MS without a repeat (the sender re-sends every few seconds while typing).
        viewModelScope.launch {
            client.typing.collect { t ->
                if (t.userId == _state.value.account?.userId) return@collect
                val until = nowMillis() + TYPING_TTL_MS
                _state.update { s ->
                    val perChat = (s.typing[t.chatId] ?: emptyMap()) + (t.userId to until)
                    s.copy(typing = s.typing + (t.chatId to perChat))
                }
                launch {
                    delay(TYPING_TTL_MS)
                    pruneTyping(t.chatId)
                }
            }
        }
        // Live reaction counts (op155): the push has counts only, so we keep our own
        // reaction flag from local state and just refresh the numbers/emojis.
        viewModelScope.launch {
            client.reactionUpdates.collect { u ->
                _state.update { s ->
                    if (s.currentChat?.id != u.chatId) {
                        s
                    } else {
                        val updated =
                            s.messages.mapIfAnyChanged { m ->
                                if (m.id != u.messageId) {
                                    m
                                } else {
                                    val mineEmoji = m.reactions.firstOrNull { it.mine }?.emoji
                                    val nextReactions = u.reactions.map { it.copy(mine = it.emoji == mineEmoji) }
                                    if (nextReactions == m.reactions) m else m.copy(reactions = nextReactions)
                                }
                            }
                        if (updated === s.messages) s else s.copy(messages = updated)
                    }
                }
            }
        }
        // Live chat-list updates (op135): a chat created/updated (added to a group,
        // a new dialog from someone) appears immediately instead of only after sync.
        viewModelScope.launch {
            client.chatUpdates.collect { chat ->
                _state.update { s ->
                    // Resolve a dialog's title from our contacts if the push lacked one.
                    val resolved =
                        if (chat.isDialog && chat.title.startsWith("Диалог ") && s.account != null) {
                            s.contacts[chat.id xor s.account.userId]?.let { chat.copy(title = it) } ?: chat
                        } else {
                            chat
                        }

                    // Mute state lives in the config, not on the chat object, and a title we
                    // already resolved beats the push's placeholder: keep ours.
                    fun over(old: Chat) =
                        resolved.copy(
                            muted = old.muted,
                            favIndex = old.favIndex,
                            title = if (resolved.title.startsWith("Диалог ")) old.title else resolved.title,
                        )
                    val merged =
                        if (s.chats.any { it.id == chat.id }) {
                            s.chats.map { if (it.id == chat.id) over(it) else it }
                        } else {
                            s.chats + resolved
                        }
                    s.copy(
                        chats = merged.sortedByDescending { it.lastEventTime },
                        // The open chat follows too, so its pinned bar is right after someone (un)pins.
                        currentChat = s.currentChat?.let { if (it.id == chat.id) over(it) else it },
                    )
                }
                // A pushed dialog from a non-contact still reads "Диалог <id>" — resolve it.
                resolveDialogTitles()
            }
        }
        // Folders changed on another device (op277).
        viewModelScope.launch {
            client.folderUpdates.collect { u ->
                _state.update { it.copy(folders = it.folders.applying(u), folderOrder = it.folderOrder.applyingOrder(u)) }
                // Pins travel with the folder: a pin made or removed elsewhere lands here too.
                applyFolderPins()
            }
        }
        // The other party deleted a message (op142): drop it from the open chat live.
        viewModelScope.launch {
            client.deletions.collect { d ->
                _state.update { s ->
                    if (s.currentChat?.id != d.chatId || s.messages.none { it.id != null && it.id in d.messageIds }) {
                        s
                    } else {
                        s.copy(messages = s.messages.filterNot { it.id != null && it.id in d.messageIds })
                    }
                }
            }
        }
        // Auto-reconnect transparently whenever the connection drops — from ANY signed-in
        // screen. A drop is a one-shot event: ignoring it because the user happened to be
        // in settings left the app offline until restart (every request then failed
        // with "Нет соединения с сервером").
        viewModelScope.launch {
            client.drops.collect {
                if (prefs.token != null && _state.value.screen.isSignedIn()) connectWithRetry(freshSession = false)
            }
        }
        // Safety net for a drop that slipped through anyway (e.g. one that arrived while
        // the client was being swapped): whenever a signed-in screen is shown on a dead
        // transport, bring the connection back.
        viewModelScope.launch {
            _state
                .map { it.screen }
                .distinctUntilChanged()
                .collect { screen ->
                    if (screen.isSignedIn() && prefs.token != null && !_state.value.demoMode && !client.isConnected) {
                        connectWithRetry(freshSession = false)
                    }
                }
        }
        // Keep the warm-start snapshot fresh. Pre-filtered by reference identity so
        // high-frequency transient updates (voice/download progress, typing, presence)
        // neither allocate a CachedSession nor run O(N) collection equality checks.
        viewModelScope.launch {
            _state
                .distinctUntilChanged { a, b ->
                    a.demoMode == b.demoMode &&
                        a.account === b.account &&
                        a.chats === b.chats &&
                        a.contacts === b.contacts &&
                        a.contactsList === b.contactsList &&
                        a.groupMembers === b.groupMembers
                }.map(::cacheableSnapshot)
                .distinctUntilChanged()
                .conflate()
                .collect { snapshot ->
                    if (snapshot != null) {
                        val dated = snapshot.copy(savedAt = nowMillis())
                        withContext(ioDispatcher) { cache.saveSession(dated) }
                        delay(CACHE_WRITE_THROTTLE_MS)
                    }
                }
        }
        // Keep each open chat's cached tail current, pre-filtered by reference identity.
        viewModelScope.launch {
            _state
                .distinctUntilChanged { a, b ->
                    a.currentChat?.id == b.currentChat?.id && a.messages === b.messages
                }.map { s -> s.currentChat?.id?.let { id -> id to s.messages } }
                .distinctUntilChanged()
                .conflate()
                .collect { open ->
                    // An empty list is "not loaded yet" far more often than "this chat
                    // is empty", so it is left alone rather than wiping a good cache.
                    if (open != null && open.second.isNotEmpty() && !_state.value.demoMode) {
                        withContext(ioDispatcher) { messageCache.save(open.first, open.second) }
                        delay(CACHE_WRITE_THROTTLE_MS)
                    }
                }
        }
        // Auto-login if we already have a token.
        if (prefs.token == null) {
            _state.update { it.copy(screen = Screen.LOGIN) }
        } else {
            viewModelScope.launch {
                restoreCachedSession()
                connectWithRetry(freshSession = true)
            }
        }
        if (spreadsheetFetcher != null) {
            viewModelScope.launch {
                val cachedSheet = withContext(ioDispatcher) { spreadsheetCache.load() }
                if (cachedSheet != null && _state.value.spreadsheet == null) {
                    _state.update { it.copy(spreadsheet = cachedSheet) }
                }
                if (_state.value.spreadsheetUrl.isNotBlank() && !_state.value.demoMode) {
                    refreshSpreadsheet(silent = true)
                }
            }
        }
    }

    /**
     * The slice of the state worth persisting, or null when there is nothing to
     * cache (not signed in, or in the offline demo session — whose fake data must
     * never overwrite a real account's snapshot). [CachedSession.savedAt] is left
     * at 0 here so the timestamp doesn't defeat distinctUntilChanged.
     */
    internal fun cacheableSnapshot(s: AppState): CachedSession? {
        if (s.demoMode) return null
        val account = s.account ?: return null
        return CachedSession(
            userId = account.userId,
            account = account,
            chats = s.chats,
            contacts = s.contacts,
            contactsList = s.contactsList,
            peers = s.groupMembers,
        )
    }

    /**
     * Paints the last known chat list before the network answers. Decoded on
     * [ioDispatcher] so cold startup never blocks the main thread on JSON/file I/O.
     */
    private data class StartupCacheSnapshot(
        val drafts: Map<Long, String>,
        val downloadedFiles: Map<Long, String>,
        val session: CachedSession?,
        val pinnedContacts: List<UserInfo>,
        val sheet: SpreadsheetSnapshot?,
    )

    internal suspend fun restoreCachedSession() {
        val uid = prefs.userId
        val (loadedDrafts, refs, cached, loadedPinned, cachedSheet) =
            withContext(ioDispatcher) {
                StartupCacheSnapshot(
                    drafts = cache.drafts(),
                    downloadedFiles = cache.downloadedFiles(),
                    session = uid?.let { cache.loadSession(it) },
                    pinnedContacts = uid?.let { cache.loadPinnedContacts(it) }.orEmpty(),
                    sheet = spreadsheetCache.load(),
                )
            }
        if (cachedSheet != null && _state.value.spreadsheet == null) {
            _state.update { it.copy(spreadsheet = cachedSheet) }
        }
        if (loadedDrafts.isNotEmpty()) {
            // Preserve anything typed in the tiny window before restore finished.
            loadedDrafts.forEach { (k, v) -> drafts.putIfAbsent(k, v) }
            _state.update { it.copy(drafts = drafts.toMap()) }
        }
        if (refs.isNotEmpty()) {
            _state.update { it.copy(downloadedFiles = refs) }
        }
        if (uid != null && pinnedContactsLoadedForUid != uid) {
            pinnedContactsLoadedForUid = uid
            loadedPinned.forEach { u ->
                if (!u.blocked && u.id != uid) {
                    val clean = u.copy(notContact = false)
                    pinnedLocalContacts.putIfAbsent(clean.id, clean)
                    localAddedContacts[clean.id] = clean
                }
            }
        }
        if (cached != null) {
            cached.contactsList.forEach { u ->
                if (!u.notContact && !u.blocked && u.id != cached.userId) {
                    if (localAddedContacts.putIfAbsent(u.id, u) == null && u.id !in pinnedLocalContacts) {
                        restoredContactIds += u.id
                    }
                }
            }
            _state.update {
                val baseList = if (it.contactsList.isEmpty()) cached.contactsList else it.contactsList
                val existingIds = baseList.mapTo(HashSet()) { c -> c.id }
                val pinnedExtras = pinnedLocalContacts.values.filter { p -> p.id !in existingIds && !p.blocked }
                val mergedList =
                    if (pinnedExtras.isEmpty()) baseList else (baseList + pinnedExtras).sortedBy { c -> c.name.lowercase() }
                val baseContacts = if (it.contacts.isEmpty()) cached.contacts else it.contacts
                val mergedContacts =
                    if (pinnedLocalContacts.isEmpty()) {
                        baseContacts
                    } else {
                        baseContacts + pinnedLocalContacts.mapValues { (_, p) -> p.name }
                    }
                it.copy(
                    screen = if (it.screen == Screen.LOADING) Screen.CHATS else it.screen,
                    account = cached.account ?: it.account,
                    chats = if (it.chats.isEmpty()) cached.chats else it.chats,
                    contacts = mergedContacts,
                    contactsList = mergedList,
                    groupMembers = if (it.groupMembers.isEmpty()) cached.peers else it.groupMembers,
                )
            }
        } else if (pinnedLocalContacts.isNotEmpty()) {
            _state.update { s ->
                val existingIds = s.contactsList.mapTo(HashSet()) { c -> c.id }
                val pinnedExtras = pinnedLocalContacts.values.filter { p -> p.id !in existingIds && !p.blocked }
                s.copy(
                    contactsList =
                        if (pinnedExtras.isEmpty()) {
                            s.contactsList
                        } else {
                            (s.contactsList + pinnedExtras).sortedBy { c -> c.name.lowercase() }
                        },
                    contacts = s.contacts + pinnedLocalContacts.mapValues { (_, p) -> p.name },
                )
            }
        }
    }

    internal var connectJob: Job? = null

    /**
     * Records the unsent text of the open chat so it survives leaving the screen.
     * Held in memory and flushed to storage shortly after typing stops (or at once
     * when the chat closes), to avoid a write per keystroke.
     */
    fun setDraft(text: String) {
        val chatId = _state.value.currentChat?.id ?: return
        if (text.isBlank()) drafts.remove(chatId) else drafts[chatId] = text
        notifyTyping(chatId, text)
        draftFlushJob?.cancel()
        draftFlushJob =
            viewModelScope.launch {
                delay(DRAFT_FLUSH_DELAY_MS)
                persistDrafts()
            }
    }

    internal fun flushDrafts() {
        draftFlushJob?.cancel()
        persistDrafts()
    }

    internal var lastTypingChatId = 0L
    internal var lastTypingSentAt = 0L

    /** Sends MSG_TYPING at most once per [TYPING_SEND_INTERVAL_MS] per chat while the user types. */
    internal fun notifyTyping(
        chatId: Long,
        text: String,
    ) {
        if (text.isBlank() || _state.value.demoMode) return
        val now = nowMillis()
        if (chatId == lastTypingChatId && now - lastTypingSentAt < TYPING_SEND_INTERVAL_MS) return
        lastTypingChatId = chatId
        lastTypingSentAt = now
        viewModelScope.launch { runCatching { client.sendTyping(chatId) } }
    }

    /** Drops expired typing entries for [chatId] (and the chat's map once empty). */
    internal fun pruneTyping(chatId: Long) {
        val now = nowMillis()
        _state.update { s ->
            val current = s.typing[chatId] ?: return@update s
            if (current.values.all { it > now }) return@update s
            val perChat = current.filterValues { it > now }
            s.copy(typing = if (perChat.isEmpty()) s.typing - chatId else s.typing + (chatId to perChat))
        }
    }

    /** A message from [userId] in [chatId] ends their typing hint at once. */
    internal fun clearTyping(
        chatId: Long,
        userId: Long,
    ) {
        _state.update { s ->
            val perChat = s.typing[chatId] ?: return@update s
            if (userId !in perChat) return@update s
            val rest = perChat - userId
            s.copy(typing = if (rest.isEmpty()) s.typing - chatId else s.typing + (chatId to rest))
        }
    }

    /**
     * Writes drafts to storage and publishes them for the chat list. Deliberately
     * not done per keystroke: the list isn't on screen while typing, so a write
     * (and a state update) once typing settles or the chat closes is enough.
     */
    internal fun persistDrafts() {
        val snapshot = drafts.toMap()
        _state.update { it.copy(drafts = snapshot) }
        viewModelScope.launch(ioDispatcher) { cache.saveDrafts(snapshot) }
    }

    /** Drops all locally stored data (snapshot + drafts). Used when the account goes away. */
    internal fun wipeLocalData() {
        draftFlushJob?.cancel()
        drafts.clear()
        outgoing.clear()
        localAddedContacts.clear()
        pinnedLocalContacts.clear()
        pinnedContactsLoadedForUid = null
        restoredContactIds.clear()
        activeSends.values.forEach { it.cancel() }
        activeSends.clear()
        viewModelScope.launch(ioDispatcher) {
            cache.clearAll()
            messageCache.clear()
        }
    }

    /**
     * Forgets the cached conversation snapshot. Drafts (unsent user content) and
     * any cached spreadsheet snapshot are kept, and the live session is untouched.
     */
    fun clearCache() {
        _state.update { it.copy(notice = "Кэш очищен") }
        viewModelScope.launch {
            withContext(ioDispatcher) {
                cache.clearCache()
                messageCache.clear()
                ImageDiskCache.clear()
            }
            refreshCacheSize()
        }
    }

    /**
     * Re-reads what the caches hold (the settings screen shows it) off the main
     * thread so walking the message-blob directory never stalls UI frames.
     */
    fun refreshCacheSize() {
        viewModelScope.launch {
            val (dataBytes, imageBytes) =
                withContext(ioDispatcher) {
                    (cache.sizeBytes() + messageCache.sizeBytes()) to ImageDiskCache.sizeBytes
                }
            _state.update {
                it.copy(
                    dataCacheBytes = dataBytes,
                    imageCacheBytes = imageBytes,
                )
            }
        }
    }

    /**
     * Establishes the session and keeps retrying on transient failures (with
     * backoff) instead of bouncing to login. Only a real auth rejection logs out.
     * [freshSession] forces a clean reconnect (needed when a previous session may
     * still be alive, since sync is once-per-connection).
     */
    internal fun connectWithRetry(freshSession: Boolean) {
        if (connectJob?.isActive == true) return
        val token = prefs.token ?: return
        connectJob =
            viewModelScope.launch {
                if (freshSession && client.isConnected) client.disconnect()
                _state.update { it.copy(reconnecting = true) }
                var backoff = 1_000L
                while (isActive) {
                    try {
                        client.connect(prefs.deviceId, prefs.mtInstance)
                        val result = client.sync(token)
                        applySync(result) { s ->
                            s.copy(screen = if (s.screen == Screen.LOADING) Screen.CHATS else s.screen, reconnecting = false, busy = false)
                        }
                        lastReconnectAt = nowMillis()
                        ratePrompt.recordUse(lastReconnectAt)
                        resolveDialogTitles()
                        afterSync()
                        _state.value.currentChat?.let { reloadOpenChat(it) } // catch up missed messages
                        return@launch
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        val msg = e.message ?: "Ошибка"
                        // A typed rejection from sync, or the legacy text heuristic — but
                        // never on the raw-payload fallback ("Ответ сервера: {...}"), where
                        // any chat title containing "вход" would wipe the account.
                        val authRejected =
                            e is AuthRejectedException ||
                                (!msg.contains("Ответ сервера") && (msg.contains("вход", true) || msg.contains("авториз", true)))
                        if (authRejected) {
                            // Genuine auth rejection -> the token is dead, must re-login.
                            prefs.clear()
                            wipeLocalData()
                            client.disconnect()
                            _state.update { AppState(screen = Screen.LOGIN, error = msg) }
                            return@launch
                        }
                        // Transient (connectivity/other): keep retrying with backoff. Sync
                        // is once-per-connection, so retrying over the same (already synced,
                        // or half-dead) socket can never succeed — start each attempt fresh.
                        runCatching { client.disconnect() }
                        _state.update { it.copy(reconnecting = true) }
                        delay(backoff)
                        backoff = (backoff * 2).coerceAtMost(20_000L)
                    }
                }
            }
    }

    internal fun reloadOpenChat(chat: Chat) {
        viewModelScope.launch {
            runCatching {
                val history = withReadMarks(client.fetchHistory(chat.id, fromTime = nowMillis(), count = 50), chat)
                _state.update { if (it.currentChat?.id == chat.id) it.copy(messages = history) else it }
            }
        }
    }

    fun dismissError() = _state.update { it.copy(error = null) }

    internal var passwordTrackId: String? = null

    internal var restoreNewPassword: String? = null
    internal var pendingOpenChatId: Long? = null

    /** Opens a chat by id (used when a message notification is tapped). */
    fun openChatById(id: Long) {
        val chat = _state.value.chats.firstOrNull { it.id == id }
        if (chat != null) openChat(chat) else pendingOpenChatId = id // open once chats load
    }

    private var openChatRequest = 0L
    private val markReadMutex = Mutex()

    fun openChat(
        chat: Chat,
        /** A message to load history back to and scroll to (a search hit). */
        jumpTo: Message? = null,
    ) {
        refreshSpreadsheetIfStale()
        // Switch screen immediately without blocking the tap frame on disk I/O;
        // the cached tail loads on ioDispatcher right before the network history fetch.
        _state.update {
            it.copy(
                screen = Screen.CHAT,
                currentChat = chat,
                messages = emptyList(),
                draft = drafts[chat.id] ?: "",
                openUnreadCount = chat.unreadCount,
                firstUnreadMessageId = null,
                openHistoryLoaded = false,
                loadingOlder = false,
                noMoreOlder = false,
                chatSearchHits = emptyList(),
                jumpTo = null,
                searchBackTo = null,
                searchOpenedChat = false,
                reactionsMessageId = null,
                reactedBy = null,
            )
        }
        launchBusy {
            // With unread messages the cache can't place the first unread: wait for the server page.
            if (chat.unreadCount <= 0) {
                val cached = withContext(ioDispatcher) { messageCache.load(chat.id) }
                if (cached.isNotEmpty()) {
                    _state.update { s ->
                        if (s.currentChat?.id == chat.id && s.messages.isEmpty()) s.copy(messages = cached) else s
                    }
                }
            }
            val history =
                withReadMarks(
                    client.fetchHistory(chat.id, fromTime = nowMillis(), count = 50),
                    chat,
                )
            _state.update { s -> if (s.currentChat?.id == chat.id) s.copy(messages = history) else s }
            // Cached at once rather than waiting for the throttled collector: this is
            // the authoritative copy, and it's what the next open will paint.
            if (!_state.value.demoMode) {
                withContext(ioDispatcher) { messageCache.save(chat.id, history) }
            }
            resolveUnknownSenders(history)
            // Mark read on the server and clear the local unread badge.
            history.lastOrNull()?.let { last ->
                val lastId = last.id
                if (lastId != null) {
                    runCatching { client.markRead(chat.id, lastId, last.time) }
                }
            }
            val myId = _state.value.account?.userId
            val history = fetchHistoryForOpenChat(chat, myId, request) ?: return@launchBusy
            val firstUnread =
                if (chat.unreadCount > 0) {
                    history
                        .asReversed()
                        .asSequence()
                        .filter { it.senderId != myId }
                        .take(chat.unreadCount)
                        .lastOrNull()
                } else {
                    null
                }
            _state.update { s ->
                if (request != openChatRequest || s.currentChat?.id != chat.id) return@update s
                val incomingWhileLoading = s.messages.filter { it.time > (history.lastOrNull()?.time ?: Long.MIN_VALUE) }
                s.copy(
                    messages = mergeDistinctMessages(history, incomingWhileLoading) { it.id ?: it.cid ?: it.time },
                    firstUnreadMessageId = firstUnread?.id,
                    openHistoryLoaded = true,
                )
            }
            if (jumpTo != null && _state.value.currentChat?.id == chat.id) {
                // Flagged, so a scroll to the top can't fetch the same page alongside it.
                _state.update { it.copy(loadingOlder = true) }
                try {
                    pageBackTo(chat, jumpTo)
                } finally {
                    _state.update { if (it.currentChat?.id == chat.id) it.copy(loadingOlder = false) else it }
                }
                _state.update { if (it.currentChat?.id == chat.id) it.copy(jumpTo = jumpTo.id) else it }
            }
        }
    }

    private suspend fun fetchHistoryForOpenChat(
        chat: Chat,
        myId: Long?,
        request: Long,
    ): List<Message>? {
        var fromTime = nowMillis()
        var unreadRemaining = chat.unreadCount
        val pages = ArrayDeque<List<Message>>()
        do {
            val page = client.fetchHistory(chat.id, fromTime, count = 50).filter { it.time <= fromTime }
            if (request != openChatRequest || _state.value.currentChat?.id != chat.id) return null
            val oldest = page.firstOrNull() ?: break
            pages.addFirst(page)
            unreadRemaining -= page.count { it.senderId != myId }
            if (oldest.time == Long.MIN_VALUE) break
            fromTime = oldest.time - 1
        } while (unreadRemaining > 0)
        return withReadMarks(pages.flatten(), chat)
    }

    internal fun markChatReadAtEnd(
        chatId: Long,
        messageId: String,
    ) {
        val request = openChatRequest
        viewModelScope.launch {
            markReadMutex.withLock {
                val s = _state.value
                if (request != openChatRequest || s.screen != Screen.CHAT || s.currentChat?.id != chatId || !s.openHistoryLoaded) {
                    return@withLock
                }
                val last = s.messages.lastOrNull() ?: return@withLock
                if (last.id != messageId || s.chats.none { it.id == chatId && it.unreadCount > 0 }) return@withLock
                try {
                    client.markRead(chatId, messageId, last.time)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    return@withLock
                }
                _state.update { current ->
                    if (current.account?.userId == s.account?.userId) current.withOwnReadMark(chatId, last.time) else current
                }
            }
        }
    }

    private fun AppState.withOwnReadMark(
        chatId: Long,
        mark: Long,
    ): AppState {
        val updated =
            chats.mapIfAnyChanged { chat ->
                if (chat.id != chatId || chat.unreadCount == 0) return@mapIfAnyChanged chat
                val remaining =
                    when {
                        chat.lastMessageTime <= mark -> 0
                        currentChat?.id == chatId && openHistoryLoaded -> {
                            val myId = account?.userId
                            messages.count { it.senderId != myId && it.time > mark }.coerceAtMost(chat.unreadCount)
                        }
                        else -> chat.unreadCount
                    }
                if (remaining == chat.unreadCount) chat else chat.copy(unreadCount = remaining)
            }
        return if (updated === chats) this else copy(chats = updated)
    }

    /** Opens "Избранное" (notes to self), creating the row if the chat was never used. */
    fun openSavedMessages() =
        openChat(
            _state.value.chats.firstOrNull { it.isSavedMessages }
                ?: Chat(id = 0L, title = "Избранное", lastMessageText = null, lastEventTime = nowMillis(), isDialog = true),
        )

    fun backToChats() {
        stopVoice()
        _state.update { it.copy(playingVideoNote = null) }
        // Decided before the chat is closed: its draft and failed sends matter.
        val offerRating = isCalmMomentForRating()
        flushDrafts()
        _state.update {
            it.copy(
                screen = Screen.CHATS,
                currentChat = null,
                messages = emptyList(),
                error = null,
                draft = "",
                searchBackTo = null,
                searchOpenedChat = false,
            )
        }
        if (offerRating) {
            ratePromptShownThisSession = true
            _state.update { it.copy(showRatePrompt = true) }
        }
    }

    /**
     * The user just finished reading a chat and is back on the list — a relaxed moment —
     * and nothing suggests they are busy or annoyed: no call now or in the last minutes,
     * nothing left unsent in the chat they're leaving, not straight after a reconnect,
     * and at most once per session. Whether they qualify at all is [RatePrompt]'s call.
     */
    internal fun isCalmMomentForRating(): Boolean {
        val s = _state.value
        val now = nowMillis()
        val chatId = s.currentChat?.id
        return !ratePromptShownThisSession &&
            !s.demoMode &&
            s.call == null &&
            now - lastCallEndAt >= RATE_AFTER_CALL_MS &&
            now - lastReconnectAt >= RATE_AFTER_RECONNECT_MS &&
            (chatId == null || drafts[chatId].isNullOrBlank()) &&
            s.visibleMessages.none { m -> m.pending.any { it.state == UploadState.FAILED } } &&
            ratePrompt.isEligible(now)
    }

    /** "Оценить": the UI opens the review flow; we just never ask again. */
    fun rateNow() {
        ratePrompt.rated()
        _state.update { it.copy(showRatePrompt = false) }
    }

    fun rateLater() {
        ratePrompt.later(nowMillis())
        _state.update { it.copy(showRatePrompt = false) }
    }

    fun rateNever() {
        ratePrompt.never()
        _state.update { it.copy(showRatePrompt = false) }
    }

    fun selectTab(tab: Tab) = _state.update { it.copy(tab = tab) }

    /** Opens a user's profile page (from a chat, the chat list, or contacts). */
    fun openUser(userId: Long) {
        // Seed from cached info, then fetch full details.
        val cached =
            _state.value.contactsList.firstOrNull { it.id == userId }
                ?: _state.value.groupMembers[userId]
                ?: _state.value.contacts[userId]?.let { UserInfo(userId, it) }
        _state.update { it.copy(screen = Screen.USER, viewingUser = cached) }
        viewModelScope.launch {
            runCatching { client.fetchUser(userId) }.getOrNull()?.let { full ->
                val pinned = pinnedLocalContacts[userId]
                if (pinned != null && !full.blocked) {
                    val merged = mergePinnedWithServer(pinned, full)
                    pinLocalContact(merged)
                    _state.update { s ->
                        s.copy(
                            viewingUser = if (s.screen == Screen.USER) merged else s.viewingUser,
                            contactsList =
                                (s.contactsList.filterNot { it.id == userId } + merged)
                                    .sortedBy { it.name.lowercase() },
                            contacts = s.contacts + (userId to merged.name),
                        )
                    }
                } else {
                    if (full.notContact || full.blocked) {
                        unpinLocalContact(userId)
                        localAddedContacts.remove(userId)
                        restoredContactIds.remove(userId)
                    }
                    _state.update { s ->
                        val cleanedContacts =
                            if (full.notContact || full.blocked) {
                                s.contactsList.filterNot { it.id == userId }
                            } else {
                                s.contactsList
                            }
                        val updatedPeers =
                            if (full.notContact || full.blocked) {
                                s.groupMembers + (userId to full)
                            } else {
                                s.groupMembers
                            }
                        s.copy(
                            viewingUser = if (s.screen == Screen.USER) full else s.viewingUser,
                            contactsList = cleanedContacts,
                            groupMembers = updatedPeers,
                        )
                    }
                }
            }
        }
    }

    fun closeUser() {
        // Return to the conversation if one is open, otherwise the main screen.
        _state.update {
            it.copy(screen = if (it.currentChat != null) Screen.CHAT else Screen.CHATS, viewingUser = null, infoMedia = null)
        }
    }

    /** Opens the group info page for [chat] and loads its member list. */
    fun openGroup(chat: Chat) {
        _state.update {
            it.copy(screen = Screen.GROUP, viewingGroup = chat, groupMemberList = emptyList(), groupMembersLoading = true)
        }
        viewModelScope.launch {
            val members = runCatching { client.getChatMembers(chat.id) }.getOrDefault(emptyList())
            // Owner + admins first, then the rest, each alphabetical.
            val sorted =
                members.sortedWith(
                    compareByDescending<UserInfo> { it.id == chat.ownerId }
                        .thenByDescending { it.id in chat.adminIds }
                        .thenBy { it.name.lowercase() },
                )
            _state.update {
                val updatedMembers = if (members.isEmpty()) it.groupMembers else mergeGroupMembersMap(it.groupMembers, members)
                if (it.screen == Screen.GROUP && it.viewingGroup?.id == chat.id) {
                    it.copy(groupMemberList = sorted, groupMembersLoading = false, groupMembers = updatedMembers)
                } else {
                    it.copy(groupMembers = updatedMembers)
                }
            }
        }
    }

    fun closeGroup() {
        _state.update {
            it.copy(screen = if (it.currentChat != null) Screen.CHAT else Screen.CHATS, viewingGroup = null, infoMedia = null)
        }
    }

    /**
     * Opens the "who read this message" sheet for [message] (group/channel chats).
     *
     * Seeded from the chat's `participants` read marks we already have, then refreshed
     * from the server — our copy can be hours old by the time the user asks. The
     * refresh is best-effort: if it fails the seed is still shown.
     */
    fun openReadBy(message: Message) {
        val chatId = message.chatId
        val seed =
            _state.value.currentChat
                ?.takeIf { it.id == chatId }
                ?.readMarks ?: emptyMap()
        _state.update { it.copy(readingMessageId = message.id, readMarks = seed, readMarksLoading = true) }
        viewModelScope.launch {
            val fresh = runCatching { client.getReadMarks(chatId) }.getOrNull()
            _state.update { s ->
                // The user may have closed the sheet (or switched chats) meanwhile.
                if (s.currentChat?.id != chatId) {
                    s
                } else {
                    s.copy(
                        readMarksLoading = false,
                        // Merge rather than replace: pushes that landed during the fetch
                        // are at least as new as the reply.
                        readMarks = fresh?.let { f -> seed.plusMarks(f) } ?: s.readMarks,
                    )
                }
            }
        }
    }

    /** Opens the «Реакции» sheet: who reacted to [message], grouped by emoji. */
    fun openReactions(message: Message) {
        val id = message.id ?: return
        _state.update { it.copy(reactionsMessageId = id, reactedBy = null) }
        viewModelScope.launch {
            val result = runCatching { client.getReactionUsers(message.chatId, id) }
            _state.update { s ->
                when {
                    s.reactionsMessageId != id -> s
                    result.isFailure ->
                        s.copy(reactionsMessageId = null, notice = result.exceptionOrNull()?.message ?: "Не удалось загрузить реакции")
                    else -> s.copy(reactedBy = result.getOrThrow().groupBy({ it.second }, { it.first }))
                }
            }
            // Reactors who are neither contacts nor known members get their names fetched.
            result.getOrNull()?.let { pairs -> resolveUsers(pairs.map { it.first }) }
        }
    }

    fun closeReactions() = _state.update { it.copy(reactionsMessageId = null, reactedBy = null) }

    /** Fetches, in one batch, the users among [ids] we have no name for (for lists of people). */
    internal suspend fun resolveUsers(ids: List<Long>) {
        val s = _state.value
        val unknown = ids.distinct().filter { it != s.account?.userId && it !in s.contacts && it !in s.groupMembers }
        if (unknown.isEmpty()) return
        val fetched = runCatching { client.fetchUsers(unknown) }.getOrDefault(emptyList())
        if (fetched.isNotEmpty()) _state.update { st -> st.copy(groupMembers = st.groupMembers + fetched.associateBy { it.id }) }
    }

    /** Closes the "who read this message" sheet. */
    fun closeReadBy() =
        _state.update {
            it.copy(readingMessageId = null, readMarksLoading = false, readMarks = emptyMap())
        }

    /** Reader [userId] as a name+avatar pair, preferring the open group's member list. */
    fun readerInfo(userId: Long): UserInfo {
        val s = _state.value
        return s.groupMembers[userId]
            ?: s.contactsList.firstOrNull { it.id == userId }
            ?: UserInfo(id = userId, name = s.contacts[userId] ?: "Пользователь $userId")
    }

    /** Adds [userIds] to the currently-open group, then refreshes the member list. */
    fun addMembersToGroup(
        userIds: List<Long>,
        phones: List<String> = emptyList(),
    ) {
        val group = _state.value.viewingGroup ?: return
        if (userIds.isEmpty() && phones.isEmpty()) return
        launchBusyless {
            // Resolve the selected address-book phones to Max ids through the rate
            // limiter (spaced out). Stop early if we hit the cap.
            val resolved = mutableListOf<Long>()
            var notOnMax = 0
            var rateLimited = false
            for (p in phones) {
                when (val r = lookupByPhone(p)) {
                    is LookupResult.Ok -> resolved += r.user.userId
                    is LookupResult.NotOnMax -> notOnMax++
                    is LookupResult.RateLimited -> {
                        rateLimited = true
                        break
                    }
                }
            }
            val allIds = (userIds + resolved).distinct()
            if (allIds.isNotEmpty()) {
                client.addMembers(group.id, allIds)
                val members = runCatching { client.getChatMembers(group.id) }.getOrDefault(_state.value.groupMemberList)
                val sorted =
                    members.sortedWith(
                        compareByDescending<UserInfo> { it.id == group.ownerId }
                            .thenByDescending { it.id in group.adminIds }
                            .thenBy { it.name.lowercase() },
                    )
                _state.update { it.copy(groupMemberList = sorted) }
            }
            val msg =
                when {
                    rateLimited -> RATE_LIMIT_MSG
                    notOnMax > 0 -> "Не добавлено: $notOnMax ${plural(notOnMax, "контакт", "контакта", "контактов")} не в MAX"
                    else -> null
                }
            if (msg != null) _state.update { it.copy(notice = msg) }
        }
    }

    /** Removes [userId] from the currently-open group. */
    fun removeGroupMember(userId: Long) {
        val group = _state.value.viewingGroup ?: return
        launchBusyless {
            client.removeMember(group.id, userId)
            _state.update {
                it.copy(
                    groupMemberList = it.groupMemberList.filterNot { m -> m.id == userId },
                    viewingGroup = it.viewingGroup?.let { g -> g.copy(memberIds = g.memberIds - userId) },
                )
            }
        }
    }

    /** Grants ([admin] = true) or revokes admin rights for [userId] in the open group. */
    fun setGroupAdmin(
        userId: Long,
        admin: Boolean,
    ) {
        val group = _state.value.viewingGroup ?: return
        launchBusyless {
            client.setAdmin(group.id, userId, admin)
            // Reflect the role change immediately (the badge reads viewingGroup.adminIds).
            _state.update {
                val g = it.viewingGroup ?: return@update it
                it.copy(viewingGroup = g.copy(adminIds = if (admin) g.adminIds + userId else g.adminIds - userId))
            }
        }
    }

    /**
     * Creates a group with [name], [memberIds] and an optional [avatar], then opens it.
     */
    fun createGroup(
        name: String,
        memberIds: List<Long>,
        phones: List<String>,
        avatar: PickedMedia?,
    ) {
        val title = name.trim()
        if (title.isEmpty()) return
        launchBusy {
            val token = avatar?.let { client.uploadPhoto(it.content, it.fileName, it.mime).token }
            // Resolve selected address-book phones through the rate limiter (spaced).
            val resolved = mutableListOf<Long>()
            var rateLimited = false
            for (p in phones) {
                when (val r = lookupByPhone(p)) {
                    is LookupResult.Ok -> resolved += r.user.userId
                    is LookupResult.NotOnMax -> {}
                    is LookupResult.RateLimited -> {
                        rateLimited = true
                        break
                    }
                }
            }
            if (rateLimited) _state.update { it.copy(notice = RATE_LIMIT_MSG) }
            syncAndOpen(client.createGroup(title, (memberIds + resolved).distinct(), token))
        }
    }

    /** «Создать канал»: [title], an optional [description] (set right after) and photo. */
    fun createChannel(
        name: String,
        description: String,
        avatar: PickedMedia?,
    ) {
        val title = name.trim()
        if (title.isEmpty()) return
        launchBusy {
            val token = avatar?.let { client.uploadPhoto(it.content, it.fileName, it.mime).token }
            val newId = client.createChannel(title, token)
            if (newId != null && description.isNotBlank()) {
                // The channel exists either way; a refused description is only said.
                runCatching { client.editChat(newId, description = description.trim()) }
                    .onFailure { e -> _state.update { it.copy(notice = e.message ?: "Не удалось сохранить описание") } }
            }
            syncAndOpen(newId)
        }
    }

    /** Re-syncs so a chat we just created is in the list, then opens it if we learned its id. */
    internal suspend fun syncAndOpen(newId: Long?) {
        // The demo keeps no token but its offline sync still has the new chat.
        val syncToken = prefs.token ?: "demo".takeIf { _state.value.demoMode }
        if (syncToken != null) {
            runCatching {
                client.disconnect()
                client.connect(prefs.deviceId, prefs.mtInstance)
                val result = client.sync(syncToken)
                result.refreshedToken?.let { if (it != prefs.token) prefs.token = it }
                _state.update {
                    it.copy(
                        chats = withLocalPins(result.chats),
                        contacts = withLocalContactNames(result.contacts),
                        contactsList = withLocalContacts(result.contactsList, result.peers.keys),
                        groupMembers = it.groupMembers + result.peers,
                    )
                }
            }
        }
        val chat = newId?.let { id -> _state.value.chats.firstOrNull { it.id == id } }
        if (chat != null) openChat(chat) else _state.update { it.copy(screen = Screen.CHATS, busy = false) }
    }

    /**
     * Saves the group/channel editor: only what the user changed since the editor opened on [opened] is sent
     * ([options] are the flags as the editor shows them). Name, description and flags show at once on [chat]
     * and revert if refused; a new photo shows once uploaded.
     */
    fun editChat(
        chat: Chat,
        title: String,
        description: String,
        avatar: PickedMedia?,
        options: Map<String, Boolean>,
        opened: Chat = chat,
    ) {
        val newTitle = title.trim().takeIf { it.isNotEmpty() && it != opened.title }
        val newDescription = description.trim().takeIf { it != (opened.description ?: "") }
        val flips = options.filter { (k, v) -> (k in opened.options) != v }
        if (newTitle == null && newDescription == null && flips.isEmpty() && avatar == null) return
        val shown =
            chat
                .copy(
                    title = newTitle ?: chat.title,
                    description = if (newDescription != null) newDescription.ifEmpty { null } else chat.description,
                    options = chat.options + flips.filterValues { it }.keys - flips.filterValues { !it }.keys,
                ).let { it.copy(allCanPin = "ALL_CAN_PIN_MESSAGE" in it.options) }
        showChat(shown)
        viewModelScope.launch {
            try {
                val token = avatar?.let { client.uploadPhoto(it.content, it.fileName, it.mime).token }
                client.editChat(chat.id, newTitle, newDescription, token, flips)?.let(::showChat)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                showChat(chat)
                _state.update { it.copy(notice = e.message ?: "Не удалось изменить чат") }
            }
        }
    }

    private fun mergePinnedWithServer(
        pinned: UserInfo,
        server: UserInfo,
    ): UserInfo =
        pinned.copy(
            avatarUrl = server.avatarUrl ?: pinned.avatarUrl,
            description = server.description ?: pinned.description,
            phone = server.phone ?: pinned.phone,
            link = server.link ?: pinned.link,
            registrationTime = server.registrationTime ?: pinned.registrationTime,
            blocked = server.blocked,
            notContact = false,
        )

    private fun persistPinnedContactsSnapshot() {
        if (_state.value.demoMode) return
        val uid = _state.value.account?.userId ?: prefs.userId ?: return
        cache.savePinnedContacts(uid, pinnedLocalContacts.values.toList())
    }

    internal fun pinLocalContact(user: UserInfo) {
        val clean = user.copy(notContact = false)
        pinnedLocalContacts[clean.id] = clean
        localAddedContacts[clean.id] = clean
        restoredContactIds.remove(clean.id)
        val uid = _state.value.account?.userId ?: prefs.userId
        if (uid != null) pinnedContactsLoadedForUid = uid
        persistPinnedContactsSnapshot()
    }

    internal fun unpinLocalContact(userId: Long): UserInfo? {
        val removed = pinnedLocalContacts.remove(userId)
        if (removed != null) {
            persistPinnedContactsSnapshot()
        }
        return removed
    }

    private fun mergeGroupMembersMap(
        existing: Map<Long, UserInfo>,
        incoming: Iterable<UserInfo>,
    ): Map<Long, UserInfo> {
        val merged = LinkedHashMap(existing)
        for (u in incoming) {
            val prev = merged[u.id]
            merged[u.id] =
                if (prev != null) {
                    u.copy(
                        phone = u.phone ?: prev.phone,
                        avatarUrl = u.avatarUrl ?: prev.avatarUrl,
                        description = u.description ?: prev.description,
                        link = u.link ?: prev.link,
                    )
                } else {
                    u
                }
        }
        return merged
    }

    internal fun withLocalContacts(
        serverList: List<UserInfo>,
        nonContactIds: Set<Long> = emptySet(),
    ): List<UserInfo> {
        nonContactIds.forEach { id ->
            if (id !in pinnedLocalContacts) {
                localAddedContacts.remove(id)
            }
            restoredContactIds.remove(id)
        }
        var pinnedChanged = false
        val mappedServerList =
            serverList.map { u ->
                restoredContactIds.remove(u.id)
                val pinned = pinnedLocalContacts[u.id]
                if (pinned != null) {
                    if (u.blocked) {
                        pinnedLocalContacts.remove(u.id)
                        localAddedContacts.remove(u.id)
                        pinnedChanged = true
                        u
                    } else {
                        val merged = mergePinnedWithServer(pinned, u)
                        if (merged != pinned) {
                            pinnedLocalContacts[u.id] = merged
                            pinnedChanged = true
                        }
                        localAddedContacts[u.id] = merged
                        merged
                    }
                } else {
                    if (u.id in localAddedContacts) localAddedContacts[u.id] = u
                    u
                }
            }
        if (pinnedChanged) persistPinnedContactsSnapshot()
        val hasPinnedOverrides = mappedServerList !== serverList && pinnedLocalContacts.isNotEmpty()
        if (localAddedContacts.isEmpty()) {
            return if (hasPinnedOverrides) mappedServerList.sortedBy { it.name.lowercase() } else mappedServerList
        }
        val knownIds = mappedServerList.mapTo(HashSet()) { it.id }
        val extras = localAddedContacts.values.filter { it.id !in knownIds && !it.notContact && !it.blocked }
        return if (extras.isEmpty() && !hasPinnedOverrides) {
            mappedServerList
        } else {
            (mappedServerList + extras).sortedBy { it.name.lowercase() }
        }
    }

    internal fun withLocalContactNames(serverNames: Map<Long, String>): Map<Long, String> {
        if (localAddedContacts.isEmpty() && pinnedLocalContacts.isEmpty()) return serverNames
        val base = localAddedContacts.mapValues { it.value.name } + serverNames
        return if (pinnedLocalContacts.isEmpty()) {
            base
        } else {
            base + pinnedLocalContacts.mapValues { it.value.name }
        }
    }

    /** Inserts or updates [user] in the Contacts tab, name map, open profile and 1:1 dialog header. */
    internal fun upsertContact(user: UserInfo) {
        val clean = user.copy(notContact = false)
        localAddedContacts[clean.id] = clean
        restoredContactIds.remove(clean.id)
        val myId = _state.value.account?.userId

        fun retitle(c: Chat) = c.retitleIfDialogWith(myId, clean.id, clean.name)

        _state.update { s ->
            val merged =
                (s.contactsList.filterNot { it.id == clean.id } + clean)
                    .sortedBy { it.name.lowercase() }
            s.copy(
                viewingUser =
                    s.viewingUser?.let {
                        if (it.id == clean.id) {
                            clean.copy(
                                avatarUrl = clean.avatarUrl ?: it.avatarUrl,
                                description = clean.description ?: it.description,
                                phone = clean.phone ?: it.phone,
                                link = clean.link ?: it.link,
                                registrationTime = clean.registrationTime ?: it.registrationTime,
                            )
                        } else {
                            it
                        }
                    },
                contacts = s.contacts + (clean.id to clean.name),
                contactsList = merged,
                chats = s.chats.map(::retitle),
                currentChat = s.currentChat?.let(::retitle),
            )
        }
    }

    /** «Добавить в контакты» for an already-known [user] (e.g. from their profile page or a 1:1 chat). */
    fun addUserToContacts(
        user: UserInfo,
        firstName: String = "",
        lastName: String = "",
    ) {
        val first = firstName.trim().ifEmpty { user.firstName ?: user.name.substringBefore(' ') }.trim()
        if (first.isEmpty()) return
        val hasCustomName = firstName.isNotBlank() || lastName.isNotBlank()
        val last = if (hasCustomName) lastName.trim().ifEmpty { null } else user.lastName
        val display = listOfNotNull(first, last).joinToString(" ")
        val added = user.copy(name = display, firstName = first, lastName = last, notContact = false)
        val prevEntry = _state.value.contactsList.firstOrNull { it.id == user.id }
        val prevName = _state.value.contacts[user.id]
        val wasLocal = localAddedContacts[user.id]
        upsertContact(added)
        viewModelScope.launch {
            try {
                val serverCopy = client.addContact(user.id, first, last)
                unpinLocalContact(user.id)
                serverCopy?.let(::upsertContact)
                _state.update { it.copy(notice = "Контакт добавлен") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (e.isMaxProfileLimited()) {
                    pinLocalContact(added)
                    upsertContact(added)
                    _state.update {
                        it.copy(notice = "Контакт сохранён в приложении (сервер MAX временно ограничил добавление контактов)")
                    }
                } else {
                    if (wasLocal == null) localAddedContacts.remove(user.id) else localAddedContacts[user.id] = wasLocal
                    showUser(user)
                    _state.update { s ->
                        val restoredList =
                            if (prevEntry == null) {
                                s.contactsList.filterNot { it.id == user.id }
                            } else {
                                (s.contactsList.filterNot { it.id == user.id } + prevEntry).sortedBy { it.name.lowercase() }
                            }
                        val restoredNames =
                            if (prevName == null) {
                                s.contacts - user.id
                            } else {
                                s.contacts + (user.id to prevName)
                            }
                        s.copy(
                            contactsList = restoredList,
                            contacts = restoredNames,
                            notice = e.message ?: "Не удалось добавить контакт",
                        )
                    }
                }
            }
        }
    }

    /** «Добавить контакт» by phone number, with an optional custom [firstName] and [lastName]. */
    fun addContactByPhone(
        phone: String,
        firstName: String = "",
        lastName: String = "",
    ) {
        val normalized = normalizeContactPhone(phone)
        if (normalized.isEmpty()) {
            _state.update { it.copy(notice = "Введите номер телефона") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            when (val result = lookupByPhone(normalized)) {
                is LookupResult.RateLimited -> _state.update { it.copy(busy = false, notice = RATE_LIMIT_MSG) }
                is LookupResult.NotOnMax ->
                    _state.update { it.copy(busy = false, notice = "У этого контакта нет аккаунта MAX") }
                is LookupResult.Ok -> {
                    try {
                        val outcome = addResolvedUserToContacts(result.user, normalized, firstName, lastName)
                        val msg =
                            if (outcome.savedLocallyOnly) {
                                "Контакт сохранён в приложении (сервер MAX временно ограничил добавление контактов)"
                            } else {
                                "Контакт добавлен"
                            }
                        _state.update { it.copy(busy = false, notice = msg) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        _state.update { it.copy(busy = false, notice = e.message ?: "Не удалось добавить контакт") }
                    }
                }
            }
        }
    }

    /**
     * Imports all [entries] extracted from a spreadsheet tab (e.g. «Координаторы») into MAX contacts.
     *
     * Skips numbers already present in [AppState.contactsList] without burning phone-lookup quota,
     * pre-loads group chat participants to resolve shared-group coordinators by phone or unique FIO,
     * paces [lookupByPhone] across MAX's short-window anti-abuse limit, and persists resolved contacts
     * locally in [AppCache] when MAX temporarily limits server-side `OP_CONTACT_UPDATE`.
     */
    fun importContactsFromSpreadsheet(
        entries: List<SpreadsheetContactEntry>,
        sheetLabel: String = "",
    ) {
        val uniqueEntries = LinkedHashMap<String, SpreadsheetContactEntry>()
        for (entry in entries) {
            val normalized = normalizeContactPhone(entry.phone)
            if (normalized.isEmpty()) continue
            uniqueEntries.putIfAbsent(normalized, entry)
        }
        if (uniqueEntries.isEmpty()) {
            _state.update { it.copy(notice = "На выбранном листе нет новых номеров телефонов") }
            return
        }

        val label = sheetLabel.trim().ifEmpty { "Таблица" }
        val total = uniqueEntries.size
        spreadsheetContactImportJob?.cancel()
        spreadsheetContactImportJob =
            viewModelScope.launch {
                var processed = 0
                var added = 0
                var alreadySaved = 0
                var notOnMax = 0
                var failed = 0
                var savedLocallyOnly = 0
                var serverAddLimited = false
                var stoppedByRateLimit = false
                var lastError: String? = null

                fun publishProgress(
                    waiting: Boolean = false,
                    finished: Boolean = false,
                    summaryMessage: String? = null,
                ) {
                    _state.update {
                        it.copy(
                            spreadsheetContactImport =
                                SpreadsheetContactImportProgress(
                                    sheetLabel = label,
                                    processed = processed,
                                    total = total,
                                    added = added,
                                    alreadySaved = alreadySaved,
                                    notOnMax = notOnMax,
                                    failed = failed,
                                    savedLocallyOnly = savedLocallyOnly,
                                    waitingForRateLimit = waiting,
                                    finished = finished,
                                    stoppedByRateLimit = stoppedByRateLimit,
                                    summaryMessage = summaryMessage,
                                ),
                        )
                    }
                }

                publishProgress()

                val hasUnresolvedEntries =
                    uniqueEntries.keys.any { phone ->
                        _state.value.contactsList.none { c ->
                            !c.notContact && c.phone?.let(::normalizeContactPhone) == phone
                        }
                    }
                val groupChats =
                    _state.value.chats
                        .filter { !it.isDialog && !it.isChannel }
                        .sortedByDescending { it.participantsCount ?: 0 }
                        .take(5)
                val groupMessagesByChatId = LinkedHashMap<Long, List<Message>>()
                if (hasUnresolvedEntries) {
                    for (groupChat in groupChats) {
                        val members =
                            try {
                                client.getChatMembers(groupChat.id)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Throwable) {
                                emptyList()
                            }
                        if (members.isNotEmpty()) {
                            _state.update { s -> s.copy(groupMembers = mergeGroupMembersMap(s.groupMembers, members)) }
                        }
                    }
                }

                for ((normalizedPhone, entry) in uniqueEntries) {
                    val currentState = _state.value
                    val existingByPhone =
                        currentState.contactsList.firstOrNull { c ->
                            !c.notContact && c.phone?.let(::normalizeContactPhone) == normalizedPhone
                        }
                    if (existingByPhone != null) {
                        val existingTokens =
                            parsePersonNameTokens(
                                existingByPhone.name,
                                existingByPhone.firstName.orEmpty(),
                                existingByPhone.lastName.orEmpty(),
                            )
                        if (existingTokens.core.size < 2 && entry.lastName.isNotBlank()) {
                            enrichSingleNameContactFromSpreadsheet(
                                existing = existingByPhone,
                                firstName = entry.firstName,
                                lastName = entry.lastName,
                                skipServerRename = serverAddLimited,
                            ).let { if (it) serverAddLimited = true }
                        }
                        alreadySaved++
                        processed++
                        publishProgress()
                        continue
                    }

                    val myId = currentState.account?.userId
                    val knownMemberByPhone =
                        currentState.groupMembers.values.firstOrNull { u ->
                            u.id != myId && !u.blocked && u.phone?.let(::normalizeContactPhone) == normalizedPhone
                        }
                    if (knownMemberByPhone != null) {
                        try {
                            val outcome =
                                addResolvedUserToContacts(
                                    found = FoundUser(knownMemberByPhone.id, knownMemberByPhone.name),
                                    normalizedPhone = normalizedPhone,
                                    firstName = entry.firstName,
                                    lastName = entry.lastName,
                                    skipServerAdd = serverAddLimited,
                                )
                            if (outcome.savedLocallyOnly) {
                                serverAddLimited = true
                                savedLocallyOnly++
                            }
                            added++
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            failed++
                            lastError = e.message
                        }
                        processed++
                        publishProgress()
                        continue
                    }

                    val fioCandidate = findUniqueKnownUserByFio(entry, normalizedPhone, currentState)
                    if (fioCandidate != null) {
                        val full =
                            try {
                                client.fetchUser(fioCandidate.id)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Throwable) {
                                null
                            }
                        if (full != null) {
                            _state.update { s -> s.copy(groupMembers = mergeGroupMembersMap(s.groupMembers, listOf(full))) }
                        }
                        val fetchedNorm = full?.phone?.let(::normalizeContactPhone).orEmpty()
                        val phoneMatchesOrHidden = fetchedNorm.isEmpty() || fetchedNorm == normalizedPhone
                        if (phoneMatchesOrHidden) {
                            val digits = normalizedPhone.removePrefix("+")
                            val existingContact =
                                _state.value.contactsList.firstOrNull { !it.notContact && it.id == fioCandidate.id }
                            if (existingContact != null) {
                                if (existingContact.phone.isNullOrBlank()) {
                                    val enriched = existingContact.copy(phone = full?.phone ?: digits)
                                    if (enriched.id in pinnedLocalContacts) pinLocalContact(enriched)
                                    upsertContact(enriched)
                                }
                                alreadySaved++
                                processed++
                                publishProgress()
                                continue
                            }
                            try {
                                val outcome =
                                    addResolvedUserToContacts(
                                        found = FoundUser(fioCandidate.id, full?.name ?: fioCandidate.name),
                                        normalizedPhone = normalizedPhone,
                                        firstName = entry.firstName,
                                        lastName = entry.lastName,
                                        prefetchedUser = full,
                                        skipServerAdd = serverAddLimited,
                                    )
                                if (outcome.savedLocallyOnly) {
                                    serverAddLimited = true
                                    savedLocallyOnly++
                                }
                                added++
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Throwable) {
                                failed++
                                lastError = e.message
                            }
                            processed++
                            publishProgress()
                            continue
                        }
                    }

                    val waitShortMs = shortWindowWaitMillis()
                    if (waitShortMs > 0L) {
                        publishProgress(waiting = true)
                        delay(waitShortMs)
                        publishProgress(waiting = false)
                    }

                    when (val result = lookupByPhone(normalizedPhone)) {
                        is LookupResult.RateLimited -> {
                            stoppedByRateLimit = true
                            break
                        }
                        is LookupResult.NotOnMax -> {
                            val patronymicCandidate =
                                findUniqueKnownUserByGivenAndPatronymic(entry, normalizedPhone, _state.value)
                                    ?: findUniqueGroupSenderByEmail(
                                        entry = entry,
                                        normalizedPhone = normalizedPhone,
                                        groupChats = groupChats,
                                        groupMessagesByChatId = groupMessagesByChatId,
                                        state = _state.value,
                                    )
                            var rescued = false
                            if (patronymicCandidate != null) {
                                val full =
                                    try {
                                        client.fetchUser(patronymicCandidate.id)
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: Throwable) {
                                        null
                                    }
                                val fetchedNorm = full?.phone?.let(::normalizeContactPhone).orEmpty()
                                if (fetchedNorm.isEmpty() || fetchedNorm == normalizedPhone) {
                                    rescued = true
                                    try {
                                        val outcome =
                                            addResolvedUserToContacts(
                                                found =
                                                    FoundUser(
                                                        patronymicCandidate.id,
                                                        full?.name ?: patronymicCandidate.name,
                                                    ),
                                                normalizedPhone = normalizedPhone,
                                                firstName = entry.firstName,
                                                lastName = entry.lastName,
                                                prefetchedUser = full,
                                                skipServerAdd = serverAddLimited,
                                            )
                                        if (outcome.savedLocallyOnly) {
                                            serverAddLimited = true
                                            savedLocallyOnly++
                                        }
                                        added++
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Throwable) {
                                        failed++
                                        lastError = e.message
                                    }
                                }
                            }
                            if (!rescued) {
                                notOnMax++
                            }
                            processed++
                            publishProgress()
                        }
                        is LookupResult.Ok -> {
                            if (result.user.userId == _state.value.account?.userId) {
                                processed++
                                publishProgress()
                                continue
                            }
                            val existingById =
                                _state.value.contactsList.firstOrNull { !it.notContact && it.id == result.user.userId }
                            if (existingById != null) {
                                if (existingById.phone.isNullOrBlank()) {
                                    val enriched = existingById.copy(phone = normalizedPhone.removePrefix("+"))
                                    if (enriched.id in pinnedLocalContacts) pinLocalContact(enriched)
                                    upsertContact(enriched)
                                }
                                alreadySaved++
                                processed++
                                publishProgress()
                                continue
                            }
                            try {
                                val outcome =
                                    addResolvedUserToContacts(
                                        found = result.user,
                                        normalizedPhone = normalizedPhone,
                                        firstName = entry.firstName,
                                        lastName = entry.lastName,
                                        skipServerAdd = serverAddLimited,
                                    )
                                if (outcome.savedLocallyOnly) {
                                    serverAddLimited = true
                                    savedLocallyOnly++
                                }
                                added++
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Throwable) {
                                failed++
                                lastError = e.message
                            }
                            processed++
                            publishProgress()
                        }
                    }
                }

                val parts =
                    buildList {
                        if (added > 0) {
                            if (savedLocallyOnly > 0) {
                                add("добавлено: $added (сохранено в приложении)")
                            } else {
                                add("добавлено: $added")
                            }
                        }
                        if (alreadySaved > 0) add("уже в контактах: $alreadySaved")
                        if (notOnMax > 0) add("нет в MAX: $notOnMax")
                        if (failed > 0) add("ошибок: $failed")
                    }
                val summary =
                    when {
                        stoppedByRateLimit && parts.isNotEmpty() ->
                            "Импорт приостановлен лимитом MAX (${parts.joinToString(", ")}). Остальные можно догрузить позже."
                        stoppedByRateLimit -> RATE_LIMIT_MSG
                        parts.isNotEmpty() -> "Контакты ($label) — ${parts.joinToString(", ")}"
                        lastError != null -> "Не удалось добавить контакты: $lastError"
                        else -> "Новых контактов для добавления не найдено"
                    }
                publishProgress(waiting = false, finished = true, summaryMessage = summary)
                _state.update { it.copy(notice = summary) }
            }
    }

    /** Stops an in-flight bulk contact import started by [importContactsFromSpreadsheet]. */
    fun cancelSpreadsheetContactImport() {
        spreadsheetContactImportJob?.cancel()
        spreadsheetContactImportJob = null
        _state.update { s ->
            val current = s.spreadsheetContactImport
            if (current != null && !current.finished) {
                val msg = "Импорт контактов остановлен (добавлено: ${current.added})"
                s.copy(
                    spreadsheetContactImport =
                        current.copy(
                            waitingForRateLimit = false,
                            finished = true,
                            summaryMessage = msg,
                        ),
                    notice = msg,
                )
            } else {
                s.copy(spreadsheetContactImport = null)
            }
        }
    }

    private data class AddResolvedOutcome(
        val savedLocallyOnly: Boolean,
    )

    private suspend fun addResolvedUserToContacts(
        found: FoundUser,
        normalizedPhone: String,
        firstName: String,
        lastName: String,
        prefetchedUser: UserInfo? = null,
        skipServerAdd: Boolean = false,
    ): AddResolvedOutcome {
        val digits = normalizedPhone.removePrefix("+")
        val full =
            prefetchedUser
                ?: try {
                    client.fetchUser(found.userId)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    null
                }
        val hasCustomName = firstName.isNotBlank() || lastName.isNotBlank()
        val first =
            firstName
                .trim()
                .ifEmpty { full?.firstName ?: found.name.substringBefore(' ').ifEmpty { found.name } }
                .trim()
                .ifEmpty { normalizedPhone }
        val last =
            if (hasCustomName) {
                lastName.trim().ifEmpty { null }
            } else {
                full?.lastName ?: found.name.substringAfter(' ', "").ifEmpty { null }
            }
        val display = listOfNotNull(first, last).joinToString(" ")

        var serverCopy: UserInfo? = null
        var savedLocallyOnly = skipServerAdd
        if (!skipServerAdd) {
            try {
                serverCopy = client.addContact(found.userId, first, last)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (e.isMaxProfileLimited()) {
                    savedLocallyOnly = true
                } else {
                    throw e
                }
            }
        }

        val base = serverCopy ?: full ?: UserInfo(id = found.userId, name = display, phone = digits)
        val resolved =
            base.copy(
                name = if (hasCustomName) display else (serverCopy?.name ?: display),
                firstName = if (hasCustomName) first else (serverCopy?.firstName ?: first),
                lastName = if (hasCustomName) last else (serverCopy?.lastName ?: last),
                phone = base.phone ?: digits,
                notContact = false,
            )
        if (savedLocallyOnly) {
            pinLocalContact(resolved)
        } else {
            unpinLocalContact(resolved.id)
        }
        upsertContact(resolved)
        return AddResolvedOutcome(savedLocallyOnly = savedLocallyOnly)
    }

    private data class ParsedPersonFio(
        val core: Set<String>,
        val patronymics: Set<String>,
    )

    private fun normalizePersonNameToken(raw: String): String {
        val clean = raw.lowercase().replace('ё', 'е').trim('-')
        return when (clean) {
            "наталья" -> "наталия"
            "софья" -> "софия"
            "дарья" -> "дария"
            "марья" -> "мария"
            else -> clean
        }
    }

    private fun isRussianPatronymicToken(token: String): Boolean =
        token.length >= 5 &&
            (token.endsWith("вна") || token.endsWith("вич") || token.endsWith("чна") || token.endsWith("ьич"))

    private fun parsePersonNameTokens(vararg parts: String): ParsedPersonFio {
        val core = LinkedHashSet<String>(3)
        val patronymics = LinkedHashSet<String>(1)
        for (part in parts) {
            for (match in PERSON_NAME_TOKEN_REGEX.findAll(part)) {
                val token = normalizePersonNameToken(match.value)
                if (token.length < 2) continue
                if (isRussianPatronymicToken(token)) {
                    patronymics += token
                } else {
                    core += token
                }
            }
        }
        return ParsedPersonFio(core = core, patronymics = patronymics)
    }

    private fun findUniqueKnownUserByFio(
        entry: SpreadsheetContactEntry,
        normalizedPhone: String,
        state: AppState,
    ): UserInfo? {
        val entryFio = parsePersonNameTokens(entry.displayName, entry.firstName, entry.lastName)
        if (entryFio.core.size < 2) return null
        val myId = state.account?.userId
        val candidatesById = LinkedHashMap<Long, UserInfo>()
        for (u in state.groupMembers.values) {
            if (u.id != myId && !u.blocked) candidatesById[u.id] = u
        }
        for (c in state.contactsList) {
            if (c.id != myId && !c.blocked) candidatesById[c.id] = c
        }
        var uniqueMatch: UserInfo? = null
        for (candidate in candidatesById.values) {
            val candNormPhone = candidate.phone?.let(::normalizeContactPhone).orEmpty()
            if (candNormPhone.isNotEmpty() && candNormPhone != normalizedPhone) continue
            val candFio = parsePersonNameTokens(candidate.name, candidate.firstName.orEmpty(), candidate.lastName.orEmpty())
            if (candFio.core.size < 2 || !candFio.core.containsAll(entryFio.core)) continue
            if (
                entryFio.patronymics.isNotEmpty() &&
                candFio.patronymics.isNotEmpty() &&
                entryFio.patronymics.none { it in candFio.patronymics }
            ) {
                continue
            }
            if (uniqueMatch != null) return null
            uniqueMatch = candidate
        }
        return uniqueMatch
    }

    /**
     * Fallback used only after [lookupByPhone] returned [LookupResult.NotOnMax] (phone hidden by privacy):
     * matches a group-chat participant whose MAX profile contains strictly `"Имя Отчество"` (no surname)
     * when that `(Имя + Отчество)` pair is globally unique across all known participants.
     */
    private fun findUniqueKnownUserByGivenAndPatronymic(
        entry: SpreadsheetContactEntry,
        normalizedPhone: String,
        state: AppState,
    ): UserInfo? {
        val entryFio = parsePersonNameTokens(entry.displayName, entry.firstName, entry.lastName)
        if (entryFio.core.size < 2 || entryFio.patronymics.isEmpty()) return null
        val myId = state.account?.userId
        val candidatesById = LinkedHashMap<Long, UserInfo>()
        for (u in state.groupMembers.values) {
            if (u.id != myId && !u.blocked) candidatesById[u.id] = u
        }
        for (c in state.contactsList) {
            if (c.id != myId && !c.blocked) candidatesById[c.id] = c
        }
        var uniqueSurnameLessMatch: UserInfo? = null
        var sharedGivenAndPatronymicCount = 0
        for (candidate in candidatesById.values) {
            val candFio = parsePersonNameTokens(candidate.name, candidate.firstName.orEmpty(), candidate.lastName.orEmpty())
            val sharesPatronymic = candFio.patronymics.any { it in entryFio.patronymics }
            val sharesGivenName = candFio.core.any { it in entryFio.core }
            if (sharesPatronymic && sharesGivenName) {
                sharedGivenAndPatronymicCount++
                if (sharedGivenAndPatronymicCount > 1) return null
                val candNormPhone = candidate.phone?.let(::normalizeContactPhone).orEmpty()
                val phoneOk = candNormPhone.isEmpty() || candNormPhone == normalizedPhone
                val alreadyContact = state.contactsList.any { !it.notContact && it.id == candidate.id }
                if (candFio.core.size == 1 && phoneOk && !alreadyContact) {
                    uniqueSurnameLessMatch = candidate
                }
            }
        }
        return if (sharedGivenAndPatronymicCount == 1) uniqueSurnameLessMatch else null
    }

    private suspend fun enrichSingleNameContactFromSpreadsheet(
        existing: UserInfo,
        firstName: String,
        lastName: String,
        skipServerRename: Boolean,
    ): Boolean {
        val first = firstName.trim().ifEmpty { existing.firstName ?: existing.name }.trim()
        val last = lastName.trim().ifEmpty { null } ?: return false
        if (first.isEmpty()) return false
        val display = "$first $last"
        val enriched = existing.copy(name = display, firstName = first, lastName = last, notContact = false)
        var limited = skipServerRename
        if (!skipServerRename) {
            try {
                val updated = client.renameContact(existing.id, first, last)
                if (updated != null) {
                    unpinLocalContact(existing.id)
                    upsertContact(updated.copy(phone = updated.phone ?: existing.phone))
                    return false
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (e.isMaxProfileLimited()) {
                    limited = true
                }
            }
        }
        pinLocalContact(enriched)
        upsertContact(enriched)
        return limited
    }

    /**
     * Fallback after [lookupByPhone] returned [LookupResult.NotOnMax]: matches a group-chat
     * participant who posted their exact spreadsheet [SpreadsheetContactEntry.email] in a shared
     * group chat and whose profile name shares a given-name token with [entry].
     */
    private suspend fun findUniqueGroupSenderByEmail(
        entry: SpreadsheetContactEntry,
        normalizedPhone: String,
        groupChats: List<Chat>,
        groupMessagesByChatId: MutableMap<Long, List<Message>>,
        state: AppState,
    ): UserInfo? {
        val targetEmail = entry.email.trim().lowercase()
        if (targetEmail.length < 5 || !targetEmail.contains('@') || groupChats.isEmpty()) return null
        val entryFio = parsePersonNameTokens(entry.displayName, entry.firstName, entry.lastName)
        if (entryFio.core.isEmpty()) return null
        val myId = state.account?.userId

        val senderIds = LinkedHashSet<Long>(2)
        for (groupChat in groupChats) {
            var msgs =
                groupMessagesByChatId.getOrPut(groupChat.id) {
                    val cached = localMessages(groupChat.id)
                    cached.ifEmpty {
                        try {
                            client
                                .fetchHistory(groupChat.id, fromTime = nowMillis(), count = 100)
                                .also { fetched ->
                                    if (fetched.isNotEmpty() && !state.demoMode) {
                                        withContext(ioDispatcher) { messageCache.save(groupChat.id, fetched) }
                                    }
                                }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Throwable) {
                            emptyList()
                        }
                    }
                }
            for (msg in msgs) {
                if (msg.senderId == myId || msg.senderId == 0L) continue
                if (msg.text.contains(targetEmail, ignoreCase = true)) {
                    senderIds += msg.senderId
                }
            }
            if (senderIds.isEmpty() && !state.demoMode) {
                val hits =
                    try {
                        client.searchMessages(chatId = groupChat.id, query = targetEmail)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        emptyList()
                    }
                for (hit in hits) {
                    val msg = hit.message
                    if (msg.senderId == myId || msg.senderId == 0L) continue
                    if (msg.text.contains(targetEmail, ignoreCase = true)) {
                        senderIds += msg.senderId
                    }
                }
            }
            if (senderIds.isEmpty() && !state.demoMode && msgs.isNotEmpty() && msgs.size < 350) {
                var oldestTime = msgs.minOf { it.time }
                val combined = ArrayList<Message>(msgs.size + 200)
                combined.addAll(msgs)
                val seenIds = combined.mapNotNullTo(HashSet()) { it.id }
                repeat(3) {
                    val older =
                        try {
                            client.fetchHistory(groupChat.id, fromTime = oldestTime - 1L, count = 100)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Throwable) {
                            emptyList()
                        }
                    if (older.isEmpty()) return@repeat
                    var addedOlder = false
                    for (m in older) {
                        if (m.id == null || seenIds.add(m.id)) {
                            combined += m
                            addedOlder = true
                        }
                    }
                    val minFetched = older.minOf { it.time }
                    if (!addedOlder || minFetched >= oldestTime) return@repeat
                    oldestTime = minFetched
                    for (m in older) {
                        if (m.senderId == myId || m.senderId == 0L) continue
                        if (m.text.contains(targetEmail, ignoreCase = true)) {
                            senderIds += m.senderId
                        }
                    }
                    if (senderIds.isNotEmpty() || older.size < 50) return@repeat
                }
                msgs = combined
                groupMessagesByChatId[groupChat.id] = msgs
            }
        }
        if (senderIds.isEmpty()) return null

        var uniqueCandidate: UserInfo? = null
        for (senderId in senderIds) {
            val alreadyContact = state.contactsList.any { !it.notContact && it.id == senderId }
            if (alreadyContact) continue
            val candidate =
                state.groupMembers[senderId]
                    ?: try {
                        client.fetchUser(senderId)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        null
                    }
                    ?: continue
            if (candidate.blocked) continue
            val candNormPhone = candidate.phone?.let(::normalizeContactPhone).orEmpty()
            if (candNormPhone.isNotEmpty() && candNormPhone != normalizedPhone) continue
            val candFio = parsePersonNameTokens(candidate.name, candidate.firstName.orEmpty(), candidate.lastName.orEmpty())
            if (candFio.core.none { it in entryFio.core }) continue
            if (
                entryFio.patronymics.isNotEmpty() &&
                candFio.patronymics.isNotEmpty() &&
                candFio.patronymics.none { it in entryFio.patronymics }
            ) {
                continue
            }
            if (uniqueCandidate != null) return null
            uniqueCandidate = candidate
        }
        return uniqueCandidate
    }

    private fun shortWindowWaitMillis(): Long {
        val now = nowMillis()
        while (phoneLookupTimes.isNotEmpty() && now - phoneLookupTimes.first() > LOOKUP_LONG_WINDOW_MS) {
            phoneLookupTimes.removeFirst()
        }
        if (phoneLookupTimes.size >= LOOKUP_MAX_PER_LONG) return 0L
        val recentShort = phoneLookupTimes.filter { now - it <= LOOKUP_SHORT_WINDOW_MS }
        if (recentShort.size < LOOKUP_MAX_PER_SHORT) return 0L
        val oldestBlocking = recentShort[recentShort.size - LOOKUP_MAX_PER_SHORT]
        return (LOOKUP_SHORT_WINDOW_MS - (now - oldestBlocking) + 100L).coerceAtLeast(0L)
    }

    /** Loads our own public/invite profile link if [Account.link] wasn't populated yet. */
    fun ensureAccountLink() {
        val current = _state.value.account
        if (current != null && !current.link.isNullOrBlank()) return
        viewModelScope.launch {
            val account = _state.value.account ?: return@launch
            if (!account.link.isNullOrBlank()) return@launch
            val fetched =
                try {
                    client.fetchUser(account.userId)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    null
                }
            val link = fetched?.link?.takeIf { it.isNotBlank() } ?: return@launch
            _state.update { s ->
                val acc = s.account
                if (acc != null && acc.userId == account.userId) s.copy(account = acc.copy(link = link)) else s
            }
        }
    }

    /** «Изменить контакт»: our own name for [user]. Shows at once; reverts if refused. */
    fun renameContact(
        user: UserInfo,
        firstName: String,
        lastName: String,
    ) {
        val first = firstName.trim()
        val last = lastName.trim().ifEmpty { null }
        if (first.isEmpty()) return
        val renamed = user.copy(name = listOfNotNull(first, last).joinToString(" "), firstName = first, lastName = last)
        val wasLocal = localAddedContacts[user.id]
        val wasPinned = pinnedLocalContacts[user.id]
        if (wasLocal != null) localAddedContacts[user.id] = renamed
        if (wasPinned != null) pinLocalContact(renamed)
        showUser(renamed)
        viewModelScope.launch {
            try {
                client.renameContact(user.id, first, last)?.let { updated ->
                    unpinLocalContact(user.id)
                    if (user.id in localAddedContacts) localAddedContacts[user.id] = updated
                    showUser(updated)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val keepLocally =
                    e.isMaxProfileLimited() ||
                        (wasPinned != null && e.message?.contains("contact.not.found", ignoreCase = true) == true)
                if (keepLocally) {
                    if (wasPinned == null) pinLocalContact(renamed)
                } else {
                    if (wasLocal != null) localAddedContacts[user.id] = wasLocal
                    if (wasPinned != null) pinLocalContact(wasPinned)
                    showUser(user)
                    _state.update { it.copy(notice = e.message ?: "Не удалось изменить контакт") }
                }
            }
        }
    }

    /** «Удалить контакт»: off the Contacts tab (the dialog stays). Optimistic; back if refused. */
    fun removeContact(user: UserInfo) {
        val before = _state.value.contactsList
        val wasLocal = localAddedContacts.remove(user.id)
        val wasPinned = unpinLocalContact(user.id)
        _state.update { s -> s.copy(contactsList = s.contactsList.filterNot { it.id == user.id }) }
        viewModelScope.launch {
            try {
                client.removeContact(user.id)
                _state.update { it.copy(notice = "Контакт удалён") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val removedLocalOnly =
                    wasPinned != null &&
                        (e.isMaxProfileLimited() || e.message?.contains("contact.not.found", ignoreCase = true) == true)
                if (removedLocalOnly) {
                    _state.update { it.copy(notice = "Контакт удалён") }
                } else {
                    if (wasLocal != null) localAddedContacts[user.id] = wasLocal
                    if (wasPinned != null) pinLocalContact(wasPinned)
                    _state.update { s ->
                        s.copy(
                            contactsList = if (s.contactsList.none { it.id == user.id }) before else s.contactsList,
                            notice = e.message ?: "Не удалось удалить контакт",
                        )
                    }
                }
            }
        }
    }

    /** Puts [user]'s name wherever it shows: their page, the contacts, the dialog's title. Only the name: the rest of an open page stays. */
    internal fun showUser(user: UserInfo) {
        val myId = _state.value.account?.userId

        fun retitle(c: Chat) = c.retitleIfDialogWith(myId, user.id, user.name)
        _state.update { s ->
            s.copy(
                viewingUser =
                    s.viewingUser?.let {
                        if (it.id == user.id) it.copy(name = user.name, firstName = user.firstName, lastName = user.lastName) else it
                    },
                contacts = if (user.id in s.contacts) s.contacts + (user.id to user.name) else s.contacts,
                contactsList =
                    s.contactsList.map {
                        if (it.id ==
                            user.id
                        ) {
                            it.copy(name = user.name, firstName = user.firstName, lastName = user.lastName)
                        } else {
                            it
                        }
                    },
                chats = s.chats.map(::retitle),
                // The open dialog's header too, for going straight back from their page.
                currentChat = s.currentChat?.let(::retitle),
            )
        }
    }

    /** «Сбросить ссылку»: a new private invite link; the old one stops working. */
    fun revokeChatLink(chat: Chat) {
        viewModelScope.launch {
            try {
                val updated = client.revokeChatLink(chat.id)
                updated?.let(::showChat)
                _state.update {
                    it.copy(
                        notice =
                            if (updated?.link !=
                                null
                            ) {
                                "Ссылка сброшена"
                            } else {
                                "Ссылка сброшена, новая появится после обновления"
                            },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(notice = e.message ?: "Не удалось сбросить ссылку") }
            }
        }
    }

    /** Puts [chat] wherever it is shown (list, open chat, info page), keeping what the server's copy lacks (mute, pin). */
    internal fun showChat(chat: Chat) {
        fun over(old: Chat) = chat.copy(muted = old.muted, favIndex = old.favIndex, pinnedMessage = chat.pinnedMessage ?: old.pinnedMessage)
        _state.update { s ->
            s.copy(
                chats = s.chats.map { if (it.id == chat.id) over(it) else it },
                currentChat = s.currentChat?.let { if (it.id == chat.id) over(it) else it },
                viewingGroup = s.viewingGroup?.let { if (it.id == chat.id) over(it) else it },
            )
        }
    }

    // Device address book (pushed in from the UI, which owns the READ_CONTACTS flow).
    internal var deviceContacts: List<DeviceContact> = emptyList()
    internal var lastSearchQuery: String = ""

    /** The new-chat picker supplies the loaded address book; re-rank if a query is live. */
    fun setDeviceContacts(list: List<DeviceContact>) {
        deviceContacts = list
        if (lastSearchQuery.isNotBlank()) searchUsers(lastSearchQuery)
    }

    /**
     * New-chat search, ranked: your Max contacts (those with an existing chat first),
     * then address-book contacts not already among them, then public results (channels).
     */
    fun searchUsers(query: String) {
        val q = query.trim()
        lastSearchQuery = q
        if (q.isBlank()) {
            _state.update { it.copy(searchResults = emptyList(), searching = false) }
            return
        }
        val s = _state.value
        val myId = s.account?.userId
        // 1) Server contacts matching the query, ones with an existing chat ranked first.
        val serverLocal =
            if (myId == null) {
                emptyList()
            } else {
                val chatIds = s.chats.mapTo(HashSet()) { it.id }
                val (existing, newDialogs) =
                    s.contactsList
                        .asSequence()
                        .filter { it.name.contains(q, ignoreCase = true) }
                        .map { u -> SearchResult(client.dialogChatId(myId, u.id), u.name, u.avatarUrl, isDialog = true) }
                        .partition { it.chatId in chatIds }
                existing + newDialogs
            }
        // 2) Address-book contacts. We dedup only by NAME (not phone): a person saved
        // under a different name in Max vs. the address book must still be findable by
        // the local name, so we keep the book entry even when the phone is a contact.
        val serverNames = s.contactsList.map { it.name.lowercase() }.toSet()
        val book =
            deviceContacts
                .filter { it.name.contains(q, ignoreCase = true) && it.name.lowercase() !in serverNames }
                .distinctBy { it.phone }
                .map { c ->
                    SearchResult(
                        // Synthetic negative id (real dialog ids are positive) so list keys stay unique.
                        chatId = -(c.phone.filter(Char::isDigit).toLongOrNull() ?: c.phone.hashCode().toLong()),
                        title = c.name,
                        avatarUrl = null,
                        isDialog = true,
                        phone = c.phone,
                        subtitle = c.phone,
                    )
                }
        val bookPhones = book.mapNotNullTo(HashSet()) { r -> r.phone?.let(::normalizeContactPhone) }
        val sheetContacts =
            s.spreadsheet
                ?.extractContacts()
                .orEmpty()
                .filter { entry ->
                    (entry.displayName.contains(q, ignoreCase = true) || entry.subtitle.contains(q, ignoreCase = true)) &&
                        entry.displayName.lowercase() !in serverNames &&
                        normalizeContactPhone(entry.phone) !in bookPhones
                }.map { entry ->
                    SearchResult(
                        chatId = -(entry.phone.filter(Char::isDigit).toLongOrNull() ?: entry.phone.hashCode().toLong()),
                        title = entry.displayName,
                        avatarUrl = null,
                        isDialog = true,
                        phone = entry.phone,
                        subtitle = entry.subtitle,
                    )
                }
        val localCombined = (serverLocal + book + sheetContacts).distinctBy { r -> r.chatId }
        _state.update { it.copy(searchResults = localCombined, searching = true, searchMarker = null) }
        viewModelScope.launch {
            // 3) Public search (channels etc.) ranked last.
            val remote = runCatching { client.searchChats(q) }.getOrNull()
            if (lastSearchQuery == q) {
                _state.update {
                    it.copy(
                        searchResults = (localCombined + remote?.results.orEmpty()).distinctBy { r -> r.chatId },
                        searchMarker = remote?.marker,
                        searching = false,
                    )
                }
            }
        }
    }

    // The query of the latest «СООБЩЕНИЯ» search, so a slow answer to an older one is dropped.
    internal var messageSearchQuery = ""

    /** «СООБЩЕНИЯ» of the chat-list search: [query] across all chats (CHAT_SEARCH). The caller debounces. */
    fun searchAllMessages(query: String) {
        val q = query.trim()
        messageSearchQuery = q
        if (q.length < 2) {
            _state.update { it.copy(messageHits = emptyList()) }
            return
        }
        viewModelScope.launch {
            val hits = runCatching { client.searchMessages(null, q) }.getOrDefault(emptyList())
            if (messageSearchQuery == q) _state.update { it.copy(messageHits = hits) }
        }
    }

    /** «Показать больше» under the public results: their next page. */
    fun searchMore() {
        val q = lastSearchQuery
        val marker = _state.value.searchMarker ?: return
        if (_state.value.searching) return
        _state.update { it.copy(searching = true) }
        viewModelScope.launch {
            val page = runCatching { client.searchChats(q, marker) }.getOrNull()
            if (lastSearchQuery != q) return@launch
            _state.update {
                it.copy(
                    searchResults = (it.searchResults + page?.results.orEmpty()).distinctBy { r -> r.chatId },
                    // A failed page keeps its marker, so «Показать больше» can be tried again.
                    searchMarker = if (page == null) marker else page.marker,
                    searching = false,
                )
            }
        }
    }

    fun clearSearch() =
        _state.update {
            it.copy(searchResults = emptyList(), searching = false, searchMarker = null, messageHits = emptyList())
        }

    /** Opens the chat of a «СООБЩЕНИЯ» hit at that message. */
    fun openMessageHit(hit: MessageHit) {
        val chatId = hit.message.chatId
        val chat =
            _state.value.chats.firstOrNull { it.id == chatId }
                ?: hit.chat
                ?: Chat(id = chatId, title = "Чат", lastMessageText = null, lastEventTime = hit.message.time)
        openChat(chat, jumpTo = hit.message)
    }

    // The query of the latest in-chat search, so a slow answer to an older one is dropped.
    internal var chatSearchQuery = ""

    /** The open chat's in-chat search on the server (its loaded messages are searched by the screen itself). */
    fun searchOpenChat(query: String) {
        val chat = _state.value.currentChat ?: return
        chatSearchQuery = query
        _state.update { it.copy(chatSearchHits = emptyList()) }
        if (query.isBlank()) return
        viewModelScope.launch {
            val hits = runCatching { client.searchMessages(chat.id, query) }.getOrDefault(emptyList()).map { it.message }
            if (chatSearchQuery == query && _state.value.currentChat?.id == chat.id) _state.update { it.copy(chatSearchHits = hits) }
        }
    }

    /** Loads history back to [target] (a search hit older than what is loaded) so the screen can scroll to it. */
    fun loadUntil(target: Message) {
        val chat = _state.value.currentChat ?: return
        if (_state.value.loadingOlder) return
        _state.update { it.copy(loadingOlder = true) }
        viewModelScope.launch {
            try {
                pageBackTo(chat, target)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(error = e.message ?: "Не удалось загрузить историю") }
            } finally {
                _state.update { it.copy(loadingOlder = false) }
            }
        }
    }

    /**
     * Prepends history pages until [target] is loaded or passed. History is kept contiguous
     * (the cached tail and the unread divider depend on it), so this pages rather than
     * jumping to a window around the hit.
     */
    internal suspend fun pageBackTo(
        chat: Chat,
        target: Message,
    ) {
        repeat(MAX_JUMP_PAGES) {
            val loaded = _state.value.messages
            if (loaded.any { it.id == target.id }) return
            // shortcut: a hit older than MAX_JUMP_PAGES pages stays out of reach; load around the hit instead (op 49 forward+backward) if that matters.
            if ((loaded.firstOrNull()?.time ?: 0L) < target.time || !fetchOlderPage(chat)) return
        }
        if (_state.value.messages.none { it.id == target.id }) _state.update { it.copy(notice = "Сообщение слишком далеко в истории") }
    }

    fun jumped() = _state.update { it.copy(jumpTo = null) }

    /** Opens a chat/channel chosen from search results. */
    fun openSearchResult(result: SearchResult) {
        openChat(
            Chat(
                id = result.chatId,
                title = result.title,
                lastMessageText = null,
                lastEventTime = nowMillis(),
                unreadCount = 0,
                isDialog = result.isDialog,
            ),
        )
    }

    /** Opens (or starts) a dialog with a user found via search/contacts. */
    fun openDialogWith(user: UserInfo) {
        val myId = _state.value.account?.userId ?: return
        _state.update { it.copy(contacts = it.contacts + (user.id to user.name)) }
        val chat =
            Chat(
                id = client.dialogChatId(myId, user.id),
                title = user.name,
                lastMessageText = null,
                lastEventTime = nowMillis(),
                unreadCount = 0,
                isDialog = true,
            )
        openChat(chat)
    }

    /** Opens the full-screen viewer for a tapped photo/video. */
    fun openMedia(
        media: MediaAttach,
        messageId: String?,
    ) {
        val s = _state.value
        // From the open chat or an info page's media tab (which may be another chat).
        val source = messageId?.let { id -> (s.messages + s.infoMedia?.items.orEmpty()).firstOrNull { it.id == id } }
        when (media.type) {
            MediaType.PHOTO -> {
                // Swipe through the photos of the list the tap came from: the chat or the info page's media tab.
                val list = if (source != null && s.messages.any { it.id == source.id }) s.messages else s.infoMedia?.items.orEmpty()
                val gallery = list.flatMap { m -> m.media.filter { it.type == MediaType.PHOTO }.map { MediaViewer.Image(it.url, m) } }
                val current = MediaViewer.Image(media.url, source)
                _state.update { it.copy(mediaViewer = current.copy(gallery = if (current in gallery) gallery else emptyList())) }
            }
            MediaType.VIDEO -> {
                val chatId = source?.chatId ?: s.currentChat?.id
                val mid = messageId?.toLongOrNull()
                if (chatId == null || mid == null || media.videoId == 0L) {
                    _state.update { it.copy(mediaViewer = MediaViewer.Image(media.url, source)) } // fallback: thumbnail
                    return
                }
                _state.update { it.copy(mediaViewer = MediaViewer.Loading) }
                viewModelScope.launch {
                    val url = runCatching { client.getVideoUrl(chatId, mid, media.videoId) }.getOrNull()
                    _state.update {
                        it.copy(
                            mediaViewer =
                                if (url != null) MediaViewer.Video(url, source) else MediaViewer.Image(media.url, source),
                        )
                    }
                }
            }
        }
    }

    private inline fun withCurrentViewerMedia(action: (url: String, fileName: String, mime: String) -> Unit) {
        val viewer = _state.value.mediaViewer ?: return
        val url = viewer.url ?: return
        action(url, suggestedMediaName(viewer), if (viewer.isVideo) "video/mp4" else "image/jpeg")
    }

    /** Saves the media currently shown in the viewer to the device's Downloads. */
    fun downloadCurrentMedia() =
        withCurrentViewerMedia { url, fileName, mime ->
            // The platform reports its own outcome (a toast); nothing here needs the result.
            launchBusyless { downloadToDevice(url, fileName, mime) }
        }

    /** Shares the media currently shown in the viewer to other apps (Android share sheet). */
    fun shareCurrentMedia() =
        withCurrentViewerMedia { url, fileName, mime ->
            shareMediaToOtherApps(url, fileName, mime)
        }

    /** Forwards the source message of the media currently shown to a chat (picker). */
    fun forwardCurrentMedia() {
        val source = _state.value.mediaViewer?.source ?: return
        closeMedia()
        startForward(source)
    }

    internal fun suggestedMediaName(v: MediaViewer): String {
        val ts = nowMillis()
        return if (v.isVideo) "video_$ts.mp4" else "photo_$ts.jpg"
    }

    /** Opens an arbitrary image URL (e.g. a profile avatar) in the full-screen viewer. */
    fun openImage(url: String) = _state.update { it.copy(mediaViewer = MediaViewer.Image(url)) }

    fun closeMedia() = _state.update { it.copy(mediaViewer = null) }

    /** The viewer swiped to another photo of its gallery: download/share/forward now act on that one. */
    fun showGalleryPhoto(index: Int) =
        _state.update { s ->
            val v = s.mediaViewer as? MediaViewer.Image ?: return@update s
            v.gallery.getOrNull(index)?.let { s.copy(mediaViewer = it.copy(gallery = v.gallery)) } ?: s
        }

    /** Reconstructs ✓✓ on loaded history: our messages the other side has already read. */
    internal fun withReadMarks(
        messages: List<Message>,
        chat: Chat,
    ): List<Message> {
        val myId = _state.value.account?.userId ?: return messages
        if (chat.otherReadMark <= 0) return messages
        return messages.map { m ->
            if (m.senderId == myId && m.time <= chat.otherReadMark && m.status != MessageStatus.READ) {
                m.copy(status = MessageStatus.READ)
            } else {
                m
            }
        }
    }

    /** Loads an older page of messages when the user scrolls to the top. */
    fun loadOlder() {
        val s = _state.value
        val chat = s.currentChat ?: return
        if (s.messages.isEmpty() || s.loadingOlder || s.noMoreOlder) return
        _state.update { it.copy(loadingOlder = true) }
        viewModelScope.launch {
            try {
                fetchOlderPage(chat)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(error = e.message ?: "Не удалось загрузить историю") }
            } finally {
                _state.update { it.copy(loadingOlder = false) }
            }
        }
    }

    /** Prepends the page of history before the oldest loaded message; false when there was none. */
    internal suspend fun fetchOlderPage(chat: Chat): Boolean {
        val oldest = _state.value.messages.firstOrNull() ?: return false
        val older = client.fetchHistory(chat.id, fromTime = oldest.time, count = 50)
        // Only a page with nothing older than our oldest is the end; one that brought only
        // messages we already hold is not.
        val page = withReadMarks(older.filter { it.time < oldest.time }, chat)
        _state.update { state ->
            if (state.currentChat?.id != chat.id) return@update state
            val existingIds = state.messages.mapNotNullTo(HashSet()) { it.id }
            val fresh = page.filter { it.id == null || existingIds.add(it.id) }
            state.copy(
                messages = if (fresh.isEmpty()) state.messages else mergeMessagesByTime(fresh, state.messages),
                noMoreOlder = page.isEmpty(),
            )
        }
        return page.isNotEmpty() && _state.value.currentChat?.id == chat.id
    }

    /** Resolves a phone number to a Max user and opens a dialog with them. */
    fun startChatByPhone(phone: String) {
        val normalized = normalizeContactPhone(phone)
        if (normalized.isEmpty()) {
            _state.update { it.copy(notice = "Введите номер телефона") }
            return
        }
        val myId = _state.value.account?.userId ?: return
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            val result = lookupByPhone(normalized)
            _state.update { it.copy(busy = false) }
            when (result) {
                is LookupResult.RateLimited -> _state.update { it.copy(notice = RATE_LIMIT_MSG) }
                is LookupResult.NotOnMax ->
                    _state.update { it.copy(notice = "У этого контакта нет аккаунта MAX") }
                is LookupResult.Ok -> {
                    val found = result.user
                    val addedOk = runCatching { client.addContact(found.userId, found.name) }.isSuccess
                    if (addedOk) {
                        val existing = _state.value.contactsList.firstOrNull { it.id == found.userId }
                        upsertContact(existing ?: UserInfo(id = found.userId, name = found.name, phone = normalized.removePrefix("+")))
                    } else {
                        _state.update { it.copy(contacts = it.contacts + (found.userId to found.name)) }
                    }
                    openChat(
                        Chat(
                            id = client.dialogChatId(myId, found.userId),
                            title = found.name,
                            lastMessageText = null,
                            lastEventTime = nowMillis(),
                            unreadCount = 0,
                            isDialog = true,
                        ),
                    )
                }
            }
        }
    }

    /**
     * Handles the platform "back" action. Returns the user one screen up the
     * stack instead of leaving the app. The chat list / login are roots, so
     * [PlatformBackHandler] is disabled there and the system handles it (exit).
     */
    fun onBack() {
        val s = _state.value
        when (s.screen) {
            Screen.USER -> closeUser()
            Screen.GROUP -> closeGroup()
            Screen.CHAT ->
                when (val info = s.searchBackTo) {
                    null -> backToChats()
                    else -> {
                        if (s.searchOpenedChat) backToChats()
                        _state.update { it.copy(screen = info, searchBackTo = null, searchOpenedChat = false) }
                    }
                }
            Screen.SHARE_PICK -> cancelShare()
            Screen.ABOUT -> _state.update { it.copy(screen = Screen.CHATS) }
            Screen.TWOFA -> closeTwoFa()
            Screen.EDIT_PROFILE -> _state.update { it.leavingEditProfile() }
            Screen.PASSWORD_RESTORE -> cancelPasswordRestore()
            Screen.CODE, Screen.PASSWORD, Screen.REGISTER, Screen.LOGIN_RESTRICTED -> restartLogin()
            Screen.CHATS -> if (s.tab != Tab.CHATS) _state.update { it.copy(tab = Tab.CHATS) }
            else -> Unit
        }
    }

    /** True when there is a screen/tab to go back to (so we should intercept "back"). */
    fun canGoBack(
        screen: Screen,
        tab: Tab,
    ): Boolean =
        when (screen) {
            Screen.CHAT, Screen.USER, Screen.GROUP, Screen.CODE, Screen.PASSWORD, Screen.PASSWORD_RESTORE, Screen.REGISTER,
            Screen.LOGIN_RESTRICTED, Screen.SHARE_PICK, Screen.ABOUT, Screen.EDIT_PROFILE, Screen.TWOFA,
            -> true
            Screen.CHATS -> tab != Tab.CHATS
            else -> false
        }

    /** Pull-to-refresh on the chat list: re-runs sync over the open connection. */
    fun refresh() {
        // No early return: every path (demo, no session, failure) goes through the finally below.
        _state.update { it.copy(refreshing = true) }
        viewModelScope.launch {
            try {
                resync()
            } catch (e: Throwable) {
                _state.update { it.copy(error = e.message ?: "Ошибка обновления") }
            } finally {
                _state.update { it.copy(refreshing = false) }
            }
        }
    }

    /**
     * Re-establishes the session and reloads the chat list, suspending until it is
     * done — callers that need the fresh list (following an invite link, say) must be
     * able to await it rather than read the state a moment too early.
     */
    internal suspend fun resync() {
        val token = prefs.token ?: return
        // The server allows sync (op 19) only ONCE per connection, so this
        // re-establishes a fresh session. It also recovers a dropped connection.
        client.disconnect()
        client.connect(prefs.deviceId, prefs.mtInstance)
        val result = client.sync(token)
        applySync(result)
        resolveDialogTitles()
        afterSync()
    }

    /**
     * Puts a sync's result into the state the same way on every path (first sync, reconnect, pull-to-refresh), so
     * what the server holds (pins and mutes among it) reads back alike everywhere; [extra] adds a path's own changes.
     */
    internal fun applySync(
        result: SyncResult,
        extra: (AppState) -> AppState = { it },
    ) {
        // The server rolls the login token on each sync: persist it so it doesn't expire between launches.
        result.refreshedToken?.let { if (it != prefs.token) prefs.token = it }
        prefs.userId = result.account.userId
        if (!_state.value.demoMode && pinnedContactsLoadedForUid != result.account.userId) {
            pinnedContactsLoadedForUid = result.account.userId
            cache.loadPinnedContacts(result.account.userId).forEach { u ->
                if (!u.blocked && u.id != result.account.userId) {
                    val clean = u.copy(notContact = false)
                    pinnedLocalContacts.putIfAbsent(clean.id, clean)
                    localAddedContacts[clean.id] = clean
                }
            }
        }
        var pinnedChanged = false
        result.peers.forEach { (id, peer) ->
            val pinned = pinnedLocalContacts[id] ?: return@forEach
            if (peer.blocked) {
                pinnedLocalContacts.remove(id)
                localAddedContacts.remove(id)
                pinnedChanged = true
            } else {
                val refreshed = mergePinnedWithServer(pinned, peer)
                pinnedLocalContacts[id] = refreshed
                localAddedContacts[id] = refreshed
            }
        }
        if (pinnedChanged) persistPinnedContactsSnapshot()
        val mergedContactsList = withLocalContacts(result.contactsList, result.peers.keys)
        val mergedContactNames = withLocalContactNames(result.contacts)
        val pinnedDialogTitles =
            if (pinnedLocalContacts.isEmpty()) {
                withLocalPins(result.chats)
            } else {
                withLocalPins(result.chats).map { chat ->
                    var current = chat
                    for ((peerId, pinned) in pinnedLocalContacts) {
                        current = current.retitleIfDialogWith(result.account.userId, peerId, pinned.name)
                    }
                    current
                }
            }
        _state.update {
            extra(
                it.copy(
                    account = result.account.copy(link = result.account.link ?: it.account?.link),
                    chats = pinnedDialogTitles,
                    contacts = mergedContactNames,
                    contactsList = mergedContactsList,
                    groupMembers = mergeGroupMembersMap(it.groupMembers, result.peers.values),
                    onlineUsers = result.online,
                    presence = result.presence,
                    privacy = result.privacy,
                    reactionsMenu = result.reactionsMenu,
                    pinLimit = result.pinLimit,
                    pollsInDialogs = result.pollsInDialogs,
                    error = null,
                    syncedOnce = true,
                ),
            )
        }
        if (restoredContactIds.isNotEmpty() && !_state.value.demoMode) {
            val toVerify = restoredContactIds.filterNot { it in pinnedLocalContacts }
            restoredContactIds.clear()
            if (toVerify.isNotEmpty()) {
                viewModelScope.launch {
                    val fetched = runCatching { client.fetchUsers(toVerify) }.getOrDefault(emptyList())
                    if (fetched.isNotEmpty()) {
                        val removed = fetched.filter { (it.notContact && it.id !in pinnedLocalContacts) || it.blocked }
                        val active = fetched.filter { !it.notContact && !it.blocked }
                        removed.forEach {
                            if (it.blocked) unpinLocalContact(it.id)
                            localAddedContacts.remove(it.id)
                        }
                        active.forEach { localAddedContacts[it.id] = it }
                        val removedIds = removed.mapTo(HashSet()) { it.id }
                        val activeById = active.associateBy { it.id }
                        _state.update { s ->
                            s.copy(
                                contactsList =
                                    s.contactsList
                                        .filterNot { it.id in removedIds }
                                        .map { activeById[it.id] ?: it }
                                        .sortedBy { it.name.lowercase() },
                                contacts = s.contacts + active.associate { it.id to it.name },
                                groupMembers = s.groupMembers + removed.associateBy { it.id },
                            )
                        }
                    }
                }
            }
        }
        if (!_state.value.demoMode) {
            val missingPresenceIds =
                mergedContactsList
                    .asSequence()
                    .map { it.id }
                    .filter { it != result.account.userId && it !in result.presence }
                    .distinct()
                    .toList()
            val serverCoveredIds = result.peers.keys + result.contactsList.map { it.id }
            val pinnedWithoutAvatarIds =
                pinnedLocalContacts.values
                    .filter { it.avatarUrl == null && it.id !in serverCoveredIds }
                    .map { it.id }
            if (missingPresenceIds.isNotEmpty() || pinnedWithoutAvatarIds.isNotEmpty()) {
                viewModelScope.launch {
                    if (missingPresenceIds.isNotEmpty()) {
                        val extraPresence = runCatching { client.fetchPresence(missingPresenceIds) }.getOrDefault(emptyMap())
                        if (extraPresence.isNotEmpty()) {
                            val extraOnline = extraPresence.filterValues { it.online }.keys
                            _state.update { s ->
                                s.copy(
                                    presence = extraPresence + s.presence,
                                    onlineUsers = s.onlineUsers + extraOnline,
                                )
                            }
                        }
                    }
                    if (pinnedWithoutAvatarIds.isNotEmpty()) {
                        val fetchedPinned = runCatching { client.fetchUsers(pinnedWithoutAvatarIds) }.getOrDefault(emptyList())
                        if (fetchedPinned.isNotEmpty()) {
                            var updatedAny = false
                            val refreshedById = HashMap<Long, UserInfo>(fetchedPinned.size)
                            for (serverUser in fetchedPinned) {
                                val currentPinned = pinnedLocalContacts[serverUser.id] ?: continue
                                if (serverUser.blocked) {
                                    pinnedLocalContacts.remove(serverUser.id)
                                    localAddedContacts.remove(serverUser.id)
                                    updatedAny = true
                                } else {
                                    val merged = mergePinnedWithServer(currentPinned, serverUser)
                                    if (merged != currentPinned) {
                                        pinnedLocalContacts[serverUser.id] = merged
                                        localAddedContacts[serverUser.id] = merged
                                        refreshedById[serverUser.id] = merged
                                        updatedAny = true
                                    }
                                }
                            }
                            if (updatedAny) {
                                persistPinnedContactsSnapshot()
                                _state.update { s ->
                                    s.copy(
                                        contactsList =
                                            s.contactsList
                                                .filterNot { it.id !in pinnedLocalContacts && it.id in pinnedWithoutAvatarIds }
                                                .map { refreshedById[it.id] ?: it }
                                                .sortedBy { it.name.lowercase() },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /** Sends [text] to the open chat with its formatting [spans] (moved along if trimming shifts the text). */
    fun sendMessage(
        text: String,
        spans: List<TextSpan> = emptyList(),
    ) {
        val chat = _state.value.currentChat ?: return
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        // Trimming moves the text left by its leading blanks and cuts the tail: the runs follow.
        val lead = text.indexOfFirst { !it.isWhitespace() }
        val elements =
            spans.mapNotNull { s ->
                val from = (s.from - lead).coerceAtLeast(0)
                val end = (s.from + s.length - lead).coerceAtMost(trimmed.length)
                s.copy(from = from, length = end - from).takeIf { end > from }
            }
        val cid = nextCid()
        val replyToId = _state.value.replyingTo?.id
        _state.update { it.copy(replyingTo = null) } // clear the reply banner on send
        launchBusyless {
            val sent = client.sendMessage(chat.id, trimmed, cid, replyToId, spans = elements)
            if (sent != null) {
                ratePrompt.recordMessageSent()
                _state.update { s ->
                    val chats = s.chats.withLastMessage(sent)
                    if (s.messages.any { it.id == sent.id }) {
                        s.copy(chats = chats)
                    } else {
                        s.copy(messages = s.messages + sent, chats = chats)
                    }
                }
            }
        }
    }

    /**
     * Sends [items] (photos, videos and/or files) as a SINGLE message carrying all
     * attaches, with an optional [caption].
     *
     * The bubble goes into the chat straight away with a thumbnail per item, and
     * each item's progress ring fills as its upload runs — rather than hiding the
     * whole batch behind one spinner until every byte is up. A single failed item
     * no longer costs the whole batch: whatever uploaded is still sent, and the
     * rest stays behind as a failed bubble that [retrySend] can pick up.
     */
    fun beginShare(items: List<PickedMedia>) {
        if (items.isEmpty() || prefs.token == null) return
        _state.update { it.copy(sharePending = items, screen = Screen.SHARE_PICK) }
    }

    /** Begins forwarding [msg]: show the chat picker to choose where to send it. */
    fun startForward(msg: Message) = startForward(listOf(msg))

    /** Begins forwarding several messages at once (multi-select); unsent ones are skipped. */
    fun startForward(msgs: List<Message>) {
        val sendable = msgs.filter { it.id != null }
        if (sendable.isEmpty()) return
        _state.update { it.copy(forwarding = sendable, screen = Screen.SHARE_PICK) }
    }

    /** Deletes several messages at once (multi-select), for us only. */
    fun deleteMessages(
        msgs: List<Message>,
        forAll: Boolean = false,
    ) {
        msgs.filter { it.id == null }.forEach(::discardPendingSend)
        msgs.filter { it.id != null }.groupBy { it.chatId }.forEach { (chatId, list) -> removeMessages(chatId, list, forAll) }
    }

    /**
     * Picks the destination [chat] for a pending share or forward: open it, then stage
     * the shared media or send the forwarded message.
     */
    fun pickShareTarget(chat: Chat) {
        val media = _state.value.sharePending
        val fwd = _state.value.forwarding
        _state.update { it.copy(sharePending = emptyList(), forwarding = emptyList(), stagedMedia = media) }
        openChat(chat)
        if (fwd.isNotEmpty()) {
            launchBusyless {
                // One at a time and in order, so they land as they were written.
                for (m in fwd.sortedBy { it.time }) {
                    val sent = client.forwardMessage(chat.id, m.id ?: continue, m.chatId, nextCid())
                    if (sent != null) {
                        _state.update { s ->
                            val chats = s.chats.withLastMessage(sent)
                            if (s.messages.any { it.id == sent.id }) {
                                s.copy(
                                    chats = chats,
                                )
                            } else {
                                s.copy(messages = s.messages + sent, chats = chats)
                            }
                        }
                    }
                }
            }
        }
    }

    fun cancelShare() = _state.update { it.copy(sharePending = emptyList(), forwarding = emptyList(), screen = Screen.CHATS) }

    /** ChatScreen calls this once it has moved [AppState.stagedMedia] into its input. */
    fun consumeStagedMedia() = _state.update { it.copy(stagedMedia = emptyList()) }

    /**
     * For group chats, fetches display info for senders not in our contacts so their
     * name + avatar show instead of a "—" placeholder. Results are cached in state.
     */
    internal fun resolveUnknownSenders(messages: List<Message>) {
        val s = _state.value
        val chat = s.currentChat ?: return
        val myId = s.account?.userId
        val ids =
            buildSet {
                // Group message senders (a dialog has one obvious peer).
                if (!chat.isDialog) messages.forEach { add(it.senderId) }
                // Original authors of forwarded messages (relevant in any chat type).
                messages.forEach { m -> m.forwardedFrom?.let { add(it) } }
                // Actors + affected members of group service events ("X added Y").
                messages.forEach { m ->
                    m.service?.let { s ->
                        add(s.actorId)
                        addAll(s.userIds)
                    }
                }
            }
        val unknown =
            ids.filter { it != 0L && it != myId && !s.contacts.containsKey(it) && !s.groupMembers.containsKey(it) && it !in askedUsers }
        if (unknown.isEmpty()) return
        askedUsers += unknown
        viewModelScope.launch {
            val fetched = runCatching { client.fetchUsers(unknown) }.getOrDefault(emptyList())
            if (fetched.isNotEmpty()) {
                _state.update { st -> st.copy(groupMembers = st.groupMembers + fetched.associateBy { it.id }) }
            }
        }
    }

    /**
     * People the chat list needs but we have no name for, fetched in one batch: peers of
     * dialogs titled "Диалог <id>" (no title from the server, not in our contacts) and
     * the last senders of groups, for the "Имя: …" preview prefix. Their profiles are
     * cached so the list avatars resolve too.
     */
    internal fun resolveDialogTitles() {
        val s = _state.value
        val myId = s.account?.userId ?: return
        val peers = s.chats.filter { it.isDialog && it.title.startsWith("Диалог ") }.mapNotNull { it.dialogPeerId(myId) }
        val senders =
            s.chats
                .filter { !it.isDialog && !it.isChannel }
                .map { it.lastSenderId }
                .filter { it != 0L && it != myId && it !in s.contacts && it !in s.groupMembers }
        // Each id is asked once a session: one the server never answers for must not be asked on every push.
        val ids = (peers + senders).distinct().filter { it !in askedUsers }
        if (ids.isEmpty()) return
        askedUsers += ids
        viewModelScope.launch {
            val fetched = runCatching { client.fetchUsers(ids) }.getOrDefault(emptyList())
            if (fetched.isEmpty()) return@launch
            val byId = fetched.associateBy { it.id }
            _state.update { st ->
                st.copy(
                    chats =
                        st.chats.map { c ->
                            if (c.isDialog && c.title.startsWith("Диалог ")) {
                                c.dialogPeerId(myId)?.let(byId::get)?.let { c.copy(title = it.name) } ?: c
                            } else {
                                c
                            }
                        },
                    groupMembers = st.groupMembers + byId,
                )
            }
        }
    }

    /**
     * Opens a file attachment if it has already been saved to the device, and
     * downloads it otherwise — so the same tap does the obvious thing, and a file
     * fetched once can be opened again straight from the message.
     */
    fun openOrDownloadFile(
        message: Message,
        file: FileAttach,
    ) {
        if (file.fileId in _downloadingFiles.value) return
        val msgId = message.id?.toLongOrNull() ?: return
        launchBusyless {
            _state.value.downloadedFiles[file.fileId]?.let { existing ->
                if (openDownloadedFile(existing, file.name)) return@launchBusyless
                // Gone from the device (cleared Downloads, moved, revoked): forget it
                // and fetch again, rather than leaving a button that does nothing.
                forgetDownloadedFile(file.fileId)
            }
            _downloadingFiles.update { it + (file.fileId to 0f) }
            try {
                val url =
                    client.getFileUrl(message.chatId, msgId, file.fileId)
                        ?: error("Не удалось получить ссылку на файл")
                // Progress goes to the row in the message; the platform stays quiet
                // (no toast) so it doesn't cover the very indicator it duplicates.
                val reference =
                    downloadToDevice(url, file.name, "application/octet-stream") { fraction ->
                        _downloadingFiles.update { current ->
                            val shown = current[file.fileId] ?: 0f
                            if (fraction - shown >= PROGRESS_STEP || fraction >= 1f) {
                                current + (file.fileId to fraction)
                            } else {
                                current
                            }
                        }
                    }
                if (reference != null) {
                    val refs = _state.value.downloadedFiles + (file.fileId to reference)
                    _state.update { it.copy(downloadedFiles = refs) }
                    withContext(ioDispatcher) { cache.saveDownloadedFiles(refs) }
                }
            } finally {
                _downloadingFiles.update { it - file.fileId }
            }
        }
    }

    /**
     * Starts or stops a voice message. Tapping the one already playing stops it;
     * tapping another switches to it, since only one clip plays at a time.
     */
    fun toggleVoice(message: Message) {
        val voice = message.voice ?: return
        val id = message.id ?: return
        val current = _playingVoice.value
        if (current?.messageId == id) {
            // Same bubble: pause and resume in place. Stopping here would throw the
            // position away, which is what made the pause button look like a rewind.
            if (current.paused) {
                voicePlayer.resume()
                _playingVoice.value = current.copy(paused = false)
            } else {
                voicePlayer.pause()
                _playingVoice.value = current.copy(paused = true)
            }
            return
        }
        voicePlayer.stop()
        // A circle and a voice clip must not play over each other.
        _playingVoice.value = PlayingVoice(messageId = id)
        if (_state.value.playingVideoNote != null) {
            _state.update { it.copy(playingVideoNote = null) }
        }
        launchBusyless {
            // Reported rather than swallowed: "no link in the reply" and "the server
            // refused" need telling apart when this goes wrong.
            val resolved =
                runCatching {
                    client.getAudioUrl(message.chatId, id.toLongOrNull() ?: 0L, voice.audioId, voice.token)
                }
            val url = resolved.getOrNull()
            if (url == null) {
                val reason =
                    resolved.exceptionOrNull()?.message
                        ?: "Сервер не вернул ссылку на аудио"
                _playingVoice.update { if (it?.messageId == id) null else it }
                _state.update { it.copy(error = reason) }
                return@launchBusyless
            }
            // The bubble may have been stopped (or another started) while we fetched.
            if (_playingVoice.value?.messageId != id) return@launchBusyless
            voicePlayer.play(
                url = url,
                // The player often can't tell how long a streamed clip is; the attach can.
                durationHintMs = voice.durationSeconds * 1000L,
                onStarted = {
                    // A position of 0 (rather than null) is what tells the bubble it is
                    // playing rather than still loading.
                    _playingVoice.update { playing ->
                        if (playing?.messageId != id) playing else playing.copy(progress = 0f)
                    }
                },
                onProgress = { fraction ->
                    _playingVoice.update { playing ->
                        if (playing?.messageId != id || playing.progress == fraction) {
                            playing
                        } else {
                            playing.copy(progress = fraction)
                        }
                    }
                },
                onFinished = {
                    _playingVoice.update { playing -> if (playing?.messageId == id) null else playing }
                },
            )
        }
    }

    /** Jumps to [fraction] (0..1) of the voice message that is loaded. */
    fun seekVoice(fraction: Float) {
        val playing = _playingVoice.value ?: return
        voicePlayer.seekTo(fraction)
        // Moved at once so the bar follows the finger; the next tick confirms it.
        _playingVoice.value = playing.copy(progress = fraction.coerceIn(0f, 1f))
    }

    /**
     * Starts or stops a round video message, played inside its own circle rather than
     * in the full-screen viewer. Tapping the one already playing stops it.
     */
    fun toggleVideoNote(message: Message) {
        val note = message.media.firstOrNull { it.isVideoNote } ?: return
        val id = message.id ?: return
        if (_state.value.playingVideoNote?.messageId == id) {
            _state.update { it.copy(playingVideoNote = null) }
            return
        }
        // Only one thing plays at a time.
        stopVoice()
        _state.update { it.copy(playingVideoNote = PlayingVideoNote(messageId = id)) }
        launchBusyless {
            val resolved =
                runCatching { client.getVideoUrl(message.chatId, id.toLongOrNull() ?: 0L, note.videoId) }
            val url = resolved.getOrNull()
            if (url == null) {
                _state.update {
                    it.copy(
                        playingVideoNote = null,
                        error = resolved.exceptionOrNull()?.message ?: "Не удалось воспроизвести видеосообщение",
                    )
                }
                return@launchBusyless
            }
            // It may have been stopped (or another started) while the URL was fetched.
            _state.update { s ->
                if (s.playingVideoNote?.messageId != id) s else s.copy(playingVideoNote = PlayingVideoNote(id, url))
            }
        }
    }

    /** Stops voice playback, if any. */
    fun stopVoice() {
        voicePlayer.stop()
        _playingVoice.value = null
    }

    internal fun forgetDownloadedFile(fileId: Long) {
        val refs = _state.value.downloadedFiles - fileId
        _state.update { it.copy(downloadedFiles = refs) }
        viewModelScope.launch(ioDispatcher) { cache.saveDownloadedFiles(refs) }
    }

    /** Edits our own [msg] to [newText] (optimistically updates the bubble). */
    fun editMessage(
        msg: Message,
        newText: String,
    ) {
        val id = msg.id ?: return
        val trimmed = newText.trim()
        if (trimmed.isEmpty() || trimmed == msg.text) return
        // Mentions can't be carried over, so a message with one is edited without `elements`
        // at all: the server then keeps its runs rather than losing the mentions.
        val spans = remapSpans(msg.text, trimmed, msg.spans).takeIf { msg.spans.all { it.editable } }
        val edited = msg.copy(text = trimmed, spans = spans ?: msg.spans, edited = true)
        _state.update { s ->
            s.copy(messages = s.messages.map { if (it.id == id) edited else it }, chats = s.chats.withLastMessage(edited))
        }
        launchBusyless { client.editMessage(msg.chatId, id, trimmed, spans) }
    }

    /** Deletes [msg] ([forAll] = for everyone), removing it from the open chat. */
    fun deleteMessage(
        msg: Message,
        forAll: Boolean,
    ) {
        // A bubble that never made it to the server is deleted locally.
        if (msg.id == null) {
            discardPendingSend(msg)
            return
        }
        removeMessages(msg.chatId, listOf(msg), forAll)
    }

    /** Deletes [msgs] of [chatId] in one MSG_DELETE. Optimistic; a refusal puts them back with a notice. */
    internal fun removeMessages(
        chatId: Long,
        msgs: List<Message>,
        forAll: Boolean,
    ) {
        val ids = msgs.mapNotNull { it.id }.toSet()
        val s0 = _state.value
        val row = s0.chats.firstOrNull { it.id == chatId }
        _state.update { s ->
            val left = s.messages.filterNot { it.id in ids }
            val chats = if (s.currentChat?.id == chatId) msgs.fold(s.chats) { c, m -> c.withoutMessage(m, left) } else s.chats
            s.copy(messages = left, chats = chats)
        }
        launchReverting("Не удалось удалить сообщения", { client.deleteMessages(chatId, ids.toList(), forAll) }) { s ->
            s.copy(
                messages = if (s.currentChat?.id == chatId) mergeDistinctMessages(s.messages, msgs) { it.id } else s.messages,
                chats = s.chats.map { if (it.id == chatId && row != null && it.lastMessageTime <= row.lastMessageTime) row else it },
            )
        }
    }

    /** Begins replying to [msg] (shows a banner above the input). */
    fun startReply(msg: Message) = _state.update { it.copy(replyingTo = msg) }

    fun cancelReply() = _state.update { it.copy(replyingTo = null) }

    /** Records [emoji] at the front of the MRU emoji list and persists it off-thread. */
    fun recordEmojiUsed(emoji: String) {
        val updated = recordRecentEmoji(_state.value.recentEmojis, emoji)
        if (updated == _state.value.recentEmojis) return
        _state.update { it.copy(recentEmojis = updated) }
        viewModelScope.launch(ioDispatcher) { prefs.recentEmojis = updated }
    }

    /**
     * Toggles our [emoji] reaction on [msg]: tapping the one we already chose removes
     * it. Updates the bubble optimistically, then tells the server.
     */
    fun toggleReaction(
        msg: Message,
        emoji: String,
    ) {
        val id = msg.id ?: return
        val chatId = msg.chatId
        // Tapping our current reaction clears it; otherwise it replaces/sets ours.
        val had = msg.reactions.any { it.mine && it.emoji == emoji }
        val target = if (had) null else emoji
        val before = msg.reactions.firstOrNull { it.mine }?.emoji
        if (target != null) recordEmojiUsed(target)
        _state.update { s ->
            s.copy(messages = s.messages.map { if (it.id == id) applyMyReaction(it, target) else it })
        }
        launchReverting("Не удалось изменить реакцию", { client.setReaction(chatId, id, target) }) { s ->
            s.copy(messages = s.messages.map { if (it.id == id) applyMyReaction(it, before) else it })
        }
    }

    /** Pins [msg] in its chat, or unpins it when [pin] is false. Optimistic; reverts with a notice if refused. */
    fun setPinned(
        msg: Message,
        pin: Boolean,
        /** Notify the members (the confirm dialog's «Уведомить участников»). */
        notify: Boolean = false,
    ) {
        val chatId = msg.chatId
        val before =
            _state.value.chats
                .firstOrNull { it.id == chatId }
                ?.pinnedMessage ?: _state.value.currentChat?.pinnedMessage

        fun apply(pinned: Message?) =
            _state.update { s ->
                s.copy(
                    currentChat = s.currentChat?.let { if (it.id == chatId) it.copy(pinnedMessage = pinned) else it },
                    chats = s.chats.map { if (it.id == chatId) it.copy(pinnedMessage = pinned) else it },
                )
            }
        apply(msg.takeIf { pin })
        viewModelScope.launch {
            try {
                // The server's copy, when it sends one, is the truth (it may carry more than ours).
                client.pinMessage(chatId, msg.id.takeIf { pin }, notify)?.let { apply(it.pinnedMessage) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                apply(before)
                _state.update { it.copy(notice = e.message ?: if (pin) "Не удалось закрепить" else "Не удалось открепить") }
            }
        }
    }

    /** Loads the [kind] tab of [chatId]'s info page, or its next (older) page when [more]. */
    fun loadChatMedia(
        chatId: Long,
        kind: MediaKind,
        more: Boolean = false,
    ) {
        val current = _state.value.infoMedia?.takeIf { it.chatId == chatId && it.kind == kind }
        if (more && (current == null || current.loading || current.end || current.anchor == null)) return
        if (!more && current != null) return // already showing (or loading) this tab
        _state.update { it.copy(infoMedia = (current ?: ChatMedia(chatId, kind)).copy(loading = true)) }
        viewModelScope.launch {
            val anchor = if (more) current?.anchor else newestMessageId(chatId)
            val page =
                anchor?.let { a ->
                    runCatching { client.fetchChatMedia(chatId, kind.types, a, MEDIA_PAGE, withAnchor = !more) }.getOrNull()
                }
            _state.update { s ->
                val now = s.infoMedia?.takeIf { it.chatId == chatId && it.kind == kind } ?: return@update s
                val raw = page.orEmpty().filter { it.id != null }
                val fresh = raw.filter { it.id !in now.seen }
                // The next page is anchored on what the server returned, not on what this tab shows:
                // a page of messages the tab can't draw must still move it on.
                val oldest = raw.minByOrNull { it.time }?.id
                val shown = fresh.filter(kind.matches).sortedByDescending { it.time }
                val pages = now.pages + 1
                val end = page == null || page.size < MEDIA_PAGE || fresh.isEmpty() || oldest == now.anchor || pages >= MAX_MEDIA_PAGES
                val media =
                    if (!more && shown.isEmpty()) {
                        // A miss on the first page (refused, empty, or a shape we can't read):
                        // show what this device already holds rather than a blank tab.
                        now.copy(items = localMessages(chatId).filter(kind.matches).sortedByDescending { it.time }, end = true)
                    } else {
                        now.copy(items = now.items + shown, end = end)
                    }
                s.copy(
                    infoMedia =
                        media.copy(
                            loading = false,
                            anchor = oldest ?: now.anchor,
                            seen = now.seen + fresh.mapNotNull { it.id },
                            pages = pages,
                        ),
                )
            }
        }
    }

    /** The newest message id of [chatId]: the anchor CHAT_MEDIA pages back from. */
    internal suspend fun newestMessageId(chatId: Long): String? {
        val s = _state.value
        if (s.currentChat?.id == chatId) {
            s.messages
                .lastOrNull { it.id != null }
                ?.id
                ?.let { return it }
        }
        return runCatching { client.fetchHistory(chatId, fromTime = nowMillis(), count = 1) }.getOrNull()?.lastOrNull { it.id != null }?.id
    }

    internal fun localMessages(chatId: Long): List<Message> =
        _state.value.let { s -> if (s.currentChat?.id == chatId) s.messages else messageCache.load(chatId) }

    /** The info page's «Найти»: [chat] with its in-chat search open. */
    fun searchInChat(chat: Chat) {
        val from = _state.value.screen
        val wasOpen = _state.value.currentChat?.id == chat.id
        if (wasOpen) {
            _state.update { it.copy(screen = Screen.CHAT) }
        } else {
            openChat(chat)
        }
        _state.update { it.copy(searchOnOpen = true, searchBackTo = from, searchOpenedChat = !wasOpen) }
    }

    fun searchOpened() = _state.update { it.copy(searchOnOpen = false) }

    // Polls with a vote on its way: one request per poll at a time, so replies can't land out of order.
    internal val votingPolls = mutableSetOf<String>()

    /** Sets our answers in [msg]'s poll to [ids] (empty retracts). Optimistic; ignored while a vote is in flight. */
    fun vote(
        msg: Message,
        ids: Set<Int>,
    ) {
        val id = msg.id ?: return
        // The live copy: a bubble's captured message may be a tap behind.
        val poll =
            _state.value.messages
                .firstOrNull { it.id == id }
                ?.poll ?: msg.poll ?: return
        val mine =
            poll.answers
                .filter { it.mine }
                .map { it.id }
                .toSet()
        if (id in votingPolls || !poll.canChoose || ids == mine || (ids.isEmpty() && !poll.revote)) return
        votingPolls += id

        fun show(p: Poll) = _state.update { s -> s.copy(messages = s.messages.map { if (it.id == id) it.copy(poll = p) else it }) }
        show(poll.withMyVotes(ids))
        viewModelScope.launch {
            try {
                client.votePoll(msg.chatId, id, poll, ids.toList())?.let { counted ->
                    // A tally that doesn't say which answers are ours keeps the ones we just picked.
                    show(
                        if (counted.voted ||
                            ids.isEmpty()
                        ) {
                            counted
                        } else {
                            counted.copy(answers = counted.answers.map { it.copy(mine = it.id in ids) })
                        },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                show(poll)
                _state.update { it.copy(notice = e.message ?: "Не удалось проголосовать") }
            } finally {
                votingPolls -= id
            }
        }
    }

    /** Presses a bot's CALLBACK [button]; it shows busy until the server has it. */
    fun pressBotButton(button: BotButton) {
        if (!button.isCallback || button in _state.value.pressingButtons) return
        _state.update { it.copy(pressingButtons = it.pressingButtons + button) }
        viewModelScope.launch {
            try {
                client.pressBotButton(button)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(notice = e.message ?: "Бот не ответил на кнопку") }
            } finally {
                _state.update { it.copy(pressingButtons = it.pressingButtons - button) }
            }
        }
    }

    /** «Отметить непрочитанным»: the row gets an unread badge. Optimistic; reverts if refused. */
    fun markUnread(chat: Chat) {
        val before =
            _state.value.chats
                .firstOrNull { it.id == chat.id }
                ?.unreadCount ?: chat.unreadCount

        fun badge(count: Int) =
            _state.update { s ->
                s.copy(
                    chats =
                        s.chats.map {
                            if (it.id ==
                                chat.id
                            ) {
                                it.copy(unreadCount = count)
                            } else {
                                it
                            }
                        },
                )
            }
        badge(maxOf(before, 1))
        viewModelScope.launch {
            try {
                client.markUnread(chat.id, chat.lastMessageTime.takeIf { it > 0 } ?: chat.lastEventTime)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                badge(before)
                _state.update { it.copy(notice = e.message ?: "Не удалось отметить непрочитанным") }
            }
        }
    }

    /** «Стереть переписку»: empties [chat]'s history for us, keeping the chat. Optimistic; reverts if refused. */
    fun clearHistory(chat: Chat) {
        val s0 = _state.value
        val open = s0.currentChat?.id == chat.id
        val before = s0.messages.takeIf { open }
        val row = s0.chats.firstOrNull { it.id == chat.id }
        // Up to the newest thing we know of in it.
        val upTo = maxOf(chat.lastEventTime, row?.lastEventTime ?: 0L, before?.lastOrNull()?.time ?: 0L)
        // What CHAT_CLEAR does with no time was never measured: don't ask.
        if (upTo <= 0L) {
            _state.update { it.copy(notice = "Переписка пуста") }
            return
        }
        _state.update { s ->
            s.copy(
                messages = if (open) emptyList() else s.messages,
                chats =
                    s.chats.map {
                        if (it.id ==
                            chat.id
                        ) {
                            it.copy(lastMessageText = null, lastSenderId = 0L, lastMessageTime = 0L, unreadCount = 0)
                        } else {
                            it
                        }
                    },
            )
        }
        viewModelScope.launch {
            try {
                client.clearHistory(chat.id, upTo)
                // The disk copy goes only once the server has agreed.
                if (!s0.demoMode) messageCache.save(chat.id, emptyList())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Put back what the clear took, keeping anything that arrived since.
                _state.update { s ->
                    s.copy(
                        messages =
                            if (before != null && s.currentChat?.id == chat.id) {
                                mergeDistinctMessages(before, s.messages) { it.id ?: it.cid ?: it.time }
                            } else {
                                s.messages
                            },
                        chats =
                            s.chats.map { c ->
                                if (c.id == chat.id && row != null && c.lastMessageTime == 0L) {
                                    c.copy(
                                        lastMessageText = row.lastMessageText,
                                        lastSenderId = row.lastSenderId,
                                        lastMessageTime = row.lastMessageTime,
                                        unreadCount = row.unreadCount,
                                    )
                                } else {
                                    c
                                }
                            },
                        notice = e.message ?: "Не удалось стереть переписку",
                    )
                }
            }
        }
    }

    /** Blocks or unblocks [user]. Optimistic; reverts with a notice if the server refuses. */
    fun setBlocked(
        user: UserInfo,
        blocked: Boolean,
    ) {
        val before = _state.value.blockedUsers

        fun apply(on: Boolean) =
            _state.update { s ->
                s.copy(
                    viewingUser = s.viewingUser?.let { if (it.id == user.id) it.copy(blocked = on) else it },
                    blockedUsers =
                        s.blockedUsers?.let { list ->
                            if (on) {
                                (
                                    list.filterNot { it.id == user.id } +
                                        user.copy(
                                            blocked = true,
                                        )
                                )
                            } else {
                                list.filterNot { it.id == user.id }
                            }
                        },
                )
            }
        apply(blocked)
        viewModelScope.launch {
            try {
                client.setBlocked(user.id, blocked)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                apply(!blocked)
                _state.update { it.copy(blockedUsers = before, notice = e.message ?: "Не удалось изменить чёрный список") }
            }
        }
    }

    /** Loads the black list for its settings sheet. */
    fun loadBlockedUsers() {
        _state.update { it.copy(blockedUsers = null) }
        viewModelScope.launch {
            try {
                // `from` counts the raw entries received, so one we can't read doesn't shift the pages.
                // A page with nothing new, a short one, or the cap ends it, in case the server ignores `from`.
                val list = LinkedHashMap<Long, UserInfo>()
                var from = 0
                for (i in 0 until MAX_BLACKLIST_PAGES) {
                    val page = client.getBlockedPage(from)
                    val fresh = page.users.filter { it.id !in list }
                    fresh.forEach { list[it.id] = it }
                    from += page.received
                    if (page.received < BlockedPage.SIZE || fresh.isEmpty()) break
                }
                _state.update { it.copy(blockedUsers = list.values.toList()) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(blockedUsers = emptyList(), notice = e.message ?: "Не удалось загрузить чёрный список") }
            }
        }
    }

    /** Fetches the chat folders once a sync is in; a refusal keeps the built-in chips. */
    internal fun loadFolders() {
        viewModelScope.launch {
            val update = runCatching { client.getFolders() }.getOrNull() ?: return@launch
            _state.update {
                it.copy(
                    folders = emptyList<ChatFolder>().applying(update),
                    folderOrder = emptyList<String>().applyingOrder(update),
                )
            }
            applyFolderPins()
        }
    }

    // Folder writes go one at a time. For a folder with writes still to finish, what the server last
    // accepted (null: it has no such folder) and how many writes are left.
    internal val folderWrites = Mutex()
    internal val folderAccepted = mutableMapOf<String, ChatFolder?>()
    internal val folderWritesLeft = mutableMapOf<String, Int>()

    /**
     * Creates or changes [folder] (sent whole). Optimistic; a refusal says so ([failureNotice]
     * names what the user tried — a folder edit or a pin) and, unless a newer change of the
     * folder is still on its way, puts back what the server last accepted.
     */
    fun saveFolder(
        folder: ChatFolder,
        failureNotice: String = "Не удалось сохранить папку",
    ) {
        val id = folder.id
        if (id !in folderAccepted) folderAccepted[id] = _state.value.folders.firstOrNull { it.id == id }
        folderWritesLeft[id] = (folderWritesLeft[id] ?: 0) + 1
        val update = FoldersUpdate(listOf(folder))
        _state.update { it.copy(folders = it.folders.applying(update), folderOrder = it.folderOrder.applyingOrder(update)) }
        // Folder pins follow the folder: the «Все» favorites decide which rows are pinned.
        applyFolderPins()
        viewModelScope.launch {
            folderWrites.withLock {
                try {
                    client.saveFolder(folder)
                    folderAccepted[id] = folder
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    val accepted = folderAccepted[id]
                    val newer = (folderWritesLeft[id] ?: 1) > 1
                    _state.update { s ->
                        when {
                            newer -> s // the newer write carries this change too
                            accepted != null -> s.copy(folders = s.folders.map { if (it.id == id) accepted else it })
                            else -> s.copy(folders = s.folders.filterNot { it.id == id }, folderOrder = s.folderOrder - id)
                        }.copy(notice = e.message ?: failureNotice)
                    }
                    // The pins follow the folder back, too.
                    applyFolderPins()
                } finally {
                    val left = (folderWritesLeft[id] ?: 1) - 1
                    if (left > 0) {
                        folderWritesLeft[id] = left
                    } else {
                        folderWritesLeft.remove(id)
                        folderAccepted.remove(id)
                    }
                }
            }
        }
    }

    /** A new folder named [title] holding [chatIds]. */
    @OptIn(ExperimentalUuidApi::class)
    fun createFolder(
        title: String,
        chatIds: List<Long>,
    ) = saveFolder(ChatFolder(id = Uuid.random().toString(), title = title.trim(), include = chatIds))

    /** Puts [chatId] into folder [folderId] by hand, or takes it out when it is there. */
    fun toggleChatInFolder(
        folderId: String,
        chatId: Long,
    ) {
        val folder = _state.value.folders.firstOrNull { it.id == folderId } ?: return
        saveFolder(folder.copy(include = if (chatId in folder.include) folder.include - chatId else folder.include + chatId))
    }

    /** Deletes folder [id] (its chats stay). Optimistic; reverts if refused. */
    fun deleteFolder(id: String) {
        val before = _state.value.folders
        if (before.none { it.id == id }) return
        val beforeOrder = _state.value.folderOrder
        _state.update { s -> s.copy(folders = s.folders.filterNot { it.id == id }, folderOrder = s.folderOrder - id) }
        launchReverting("Не удалось удалить папку", { client.deleteFolder(id) }) { s ->
            if (s.folders.any { it.id == id }) s else s.copy(folders = before, folderOrder = beforeOrder)
        }
    }

    /** Moves folder [id] one place up ([by] = -1) or down (1); «Все» stays first. Optimistic. */
    fun moveFolder(
        id: String,
        by: Int,
    ) {
        val before = _state.value.folders
        val i = before.indexOfFirst { it.id == id }
        val j = i + by
        if (i < 0 || j !in before.indices || before[i].isAll || before[j].isAll) return
        val moved = before.toMutableList().apply { add(j, removeAt(i)) }
        // The two trade places inside the server's own order, so ids it sent without a folder go back too.
        val beforeOrder = _state.value.folderOrder
        val order = beforeOrder.swapping(before[i].id, before[j].id)
        _state.update { it.copy(folders = moved, folderOrder = order) }
        launchReverting("Не удалось изменить порядок папок", { client.reorderFolders(order) }) { s ->
            val positions = HashMap<String, Int>()
            before.forEachIndexed { index, folder -> positions.getOrPut(folder.id) { index } }
            s.copy(folders = s.folders.sortedBy { positions[it.id] ?: -1 }, folderOrder = beforeOrder)
        }
    }

    internal var shelfLoading = false

    // Sticker ids asked for, so a set opened twice (or a recomposition) asks once.
    internal val stickersAsked = mutableSetOf<Long>()

    /** The sticker panel opened: its sets are loaded once a session (a failure lets the next opening retry). */
    fun showNotice(text: String) = _state.update { it.copy(notice = text) }

    /** Mutes/unmutes notifications for the open chat (optimistic; persisted server-side). */
    fun toggleMuteCurrentChat() {
        _state.value.currentChat?.let(::toggleMute)
    }

    /** Mutes/unmutes [chat] (from the open chat's menu or a chat-list long press). */
    fun toggleMute(chat: Chat) {
        val newMuted = !chat.muted

        fun mute(
            s: AppState,
            on: Boolean,
        ) = s.copy(
            currentChat = s.currentChat?.let { if (it.id == chat.id) it.copy(muted = on) else it },
            viewingGroup = s.viewingGroup?.let { if (it.id == chat.id) it.copy(muted = on) else it },
            chats = s.chats.map { if (it.id == chat.id) it.copy(muted = on) else it },
        )
        _state.update { mute(it, newMuted) }
        launchReverting("Не удалось изменить уведомления", { client.setChatMuted(chat.id, newMuted) }) { mute(it, chat.muted) }
    }

    /** Saves privacy settings optimistically; reverts and says so if the server refuses. */
    fun updatePrivacy(privacy: Privacy) {
        val before = _state.value.privacy
        _state.update { it.copy(privacy = privacy) }
        viewModelScope.launch {
            try {
                val saved = client.updatePrivacy(privacy)
                _state.update { it.copy(privacy = saved) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(privacy = before, notice = e.message ?: "Не удалось сохранить настройки") }
            }
        }
    }

    fun setWallpaper(preset: Int) {
        prefs.chatWallpaper = preset
        _state.update { it.copy(wallpaper = preset) }
    }

    fun setSendOnEnter(on: Boolean) {
        prefs.sendOnEnter = on
        _state.update { it.copy(sendOnEnter = on) }
    }

    /** Sets the double-tap reaction; null turns the gesture off. */
    fun setQuickReaction(emoji: String?) {
        prefs.quickReaction = emoji
        _state.update { it.copy(quickReaction = emoji) }
    }

    /** Loads the signed-in devices for the settings sheet. */
    fun loadSessions() {
        _state.update { it.copy(sessions = null) }
        viewModelScope.launch {
            try {
                val list = client.getSessions()
                _state.update { it.copy(sessions = list) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(sessions = emptyList(), notice = e.message ?: "Не удалось получить список устройств") }
            }
        }
    }

    /**
     * «Завершить все сессии, кроме текущей». The server answers with a new login token for this
     * device, which replaces the stored one exactly as a sync's refreshed token does. Without one
     * (no token, or the reply lost) the outcome is unknown, and the notice says so.
     */
    fun closeOtherSessions() {
        viewModelScope.launch {
            try {
                val token = client.closeOtherSessions()
                if (token == null) {
                    // The server may have ended them and revoked our token without us getting the new one.
                    _state.update { it.copy(notice = "Не удалось узнать, завершены ли другие сеансы. Возможно, придётся войти заново.") }
                    return@launch
                }
                if (token != prefs.token) prefs.token = token
                _state.update { it.copy(notice = "Другие сеансы завершены") }
                loadSessions()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(notice = e.message ?: "Не удалось завершить сеансы") }
            }
        }
    }

    /**
     * Pins [chatId] at the top of the list, or unpins it. A pin is the chat's id in the «Все»
     * folder's `favorites` (FOLDERS_UPDATE, newest first) — the mechanism the official client
     * uses, and the only one the server keeps across syncs, devices and logins (a CONFIG
     * `favIndex` write is accepted but reported back as 0 at the next sync, as measured).
     * The row pins optimistically; a refusal reverts it with a notice, but the device's own
     * copy of the pin ([Prefs.pinnedAt]) keeps it usable until folder data loads. The demo
     * keeps its pins in its own offline data, not on the device.
     */
    fun togglePin(chatId: Long) {
        val s = _state.value
        val chat = s.chats.firstOrNull { it.id == chatId } ?: return
        val pin = chat.favIndex == 0L
        val limit = s.pinLimit
        if (pin && limit != null && s.chats.count { it.favIndex > 0 } >= limit) {
            _state.update { it.copy(notice = "Закрепить можно не больше $limit ${plural(limit, "чата", "чатов", "чатов")}") }
            return
        }
        // The device's copy of the pin: the fallback while the folder list is unavailable, and
        // what a refused server write leaves working. On unpin it must go too, or the next
        // merge would pin the chat right back.
        if (!s.demoMode) prefs.pinnedAt = if (pin) prefs.pinnedAt + (chatId to nowMillis()) else prefs.pinnedAt - chatId
        val all = s.folders.firstOrNull { it.isAll }
        if (all == null) {
            // No folder data (FOLDERS_GET failed or hasn't finished): the local pin is all we can keep.
            val index = if (pin) nowMillis() else 0L
            _state.update { st -> st.copy(chats = st.chats.map { if (it.id == chatId) it.copy(favIndex = index) else it }) }
            return
        }
        // The folder is the pin list: the id goes to the head, so the newest pin sorts first.
        val favorites = if (pin) (listOf(chatId) + all.favorites).distinct() else all.favorites - chatId
        saveFolder(all.copy(favorites = favorites), "Не удалось закрепить чат")
    }

    /**
     * [chats] as the server sent them, with this device's pins added: pinned when either side says so,
     * at the later of the two times, so the latest pin stays on top. A pin from before times were kept
     * counts as the oldest. (The folder list isn't known yet at sync time; [applyFolderPins] follows
     * once it loads.)
     */
    internal fun withLocalPins(chats: List<Chat>): List<Chat> {
        val local = prefs.pinnedAt
        if (local.isEmpty()) return chats
        return chats.map { c -> local[c.id]?.let { at -> c.copy(favIndex = maxOf(c.favIndex, at, 1L)) } ?: c }
    }

    /**
     * Re-reads the chat pins from the «Все» folder's `favorites` — the server's pin list, newest
     * first, and the only thing that survives a re-login (the device's own pins do not). The chat's
     * `favIndex` is only a display sort key: the position in the list decides; a chat the list no
     * longer names is unpinned, unless this device keeps a local pin for it. Runs whenever the
     * folders change (load, our own writes, a push from another device).
     */
    internal fun applyFolderPins() {
        _state.update { s ->
            val favorites = s.folders.firstOrNull { it.isAll }?.favorites ?: return@update s
            val local = prefs.pinnedAt
            s.copy(
                chats =
                    s.chats.map { c ->
                        val i = favorites.indexOf(c.id)
                        when {
                            i >= 0 -> c.copy(favIndex = (favorites.size - i).toLong().coerceAtLeast(1L))
                            local.containsKey(c.id) -> c.copy(favIndex = local.getValue(c.id).coerceAtLeast(1L))
                            // Not in the list: a server-reported favIndex is stale by the next sync
                            // anyway (measured), so the folder's word stands — the pin is off.
                            else -> c.copy(favIndex = 0L)
                        }
                    },
            )
        }
    }

    /** Runs once a sync is in: the folders and a background spreadsheet freshness check. */
    internal fun afterSync() {
        loadFolders()
        refreshSpreadsheetIfStale()
    }

    /** Deletes the current 1:1 chat (removes it locally and returns to the list). */
    fun deleteCurrentChat() {
        val chat = _state.value.currentChat ?: return
        launchBusy {
            // Removes our own copy. Max doesn't allow deleting a dialog for the other
            // party (the official client can't either), so forAll stays false.
            client.deleteChat(chat.id, chat.lastEventTime, forAll = false)
            _state.update {
                it.copy(
                    screen = Screen.CHATS,
                    currentChat = null,
                    messages = emptyList(),
                    chats = it.chats.filterNot { c -> c.id == chat.id },
                )
            }
        }
    }

    /** Leaves the current group chat (removes it locally and returns to the list). */
    fun leaveCurrentGroup() {
        _state.value.currentChat?.let(::leaveGroup)
    }

    /** Leaves [chat] (a group or channel), drops it from the list and returns there. */
    fun leaveGroup(chat: Chat) {
        viewModelScope.launch {
            try {
                client.leaveGroup(chat.id)
                _state.update {
                    it.copy(
                        screen = Screen.CHATS,
                        currentChat = null,
                        viewingGroup = null,
                        messages = emptyList(),
                        chats = it.chats.filterNot { c -> c.id == chat.id },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Nothing was taken away yet: we stay in the chat and say why.
                _state.update { it.copy(notice = e.message ?: "Не удалось выйти из чата") }
            }
        }
    }

    /**
     * Confirms a web/desktop login from a scanned QR code ([qrLink] = the raw
     * decoded string). Shows a snackbar with the outcome.
     */
    fun confirmWebLogin(qrLink: String) {
        val link = qrLink.trim()
        if (link.isEmpty()) return
        viewModelScope.launch {
            val result = runCatching { client.approveQrLogin(link) }
            _state.update {
                it.copy(
                    notice =
                        if (result.isSuccess) {
                            "Вход в веб-версию подтверждён"
                        } else {
                            "Не удалось подтвердить вход: ${result.exceptionOrNull()?.message ?: "ошибка"}"
                        },
                )
            }
        }
    }

    fun clearNotice() = _state.update { it.copy(notice = null) }

    fun logout() {
        stopVoice()
        _downloadingFiles.value = emptyMap()
        spreadsheetContactImportJob?.cancel()
        spreadsheetContactImportJob = null
        prefs.clear()
        wipeLocalData()
        client.disconnect()
        client = originalClient // leave demo mode if we were in it
        demoPending = false
        _state.update {
            // Appearance is per device, not per account.
            AppState(
                screen = Screen.LOGIN,
                theme = it.theme,
                accent = it.accent,
                uiScale = it.uiScale,
                fontScale = it.fontScale,
                wallpaper = it.wallpaper,
            )
        }
    }

    // --- helpers ---

    // Timestamps (ms) of recent findByPhone calls, oldest first, for rate limiting.
    internal val phoneLookupTimes = ArrayDeque<Long>()

    /**
     * Gated wrapper around [MaxApi.findByPhone]. Rapid phone lookups look like number
     * enumeration to Max's anti-abuse system and can LOCK the account, so all lookups
     * go through here: a minimum spacing plus short- and long-window caps. When a limit
     * is hit it returns [LookupResult.RateLimited] WITHOUT calling the server. A call
     * that does go out is spaced by [LOOKUP_MIN_SPACING_MS] (awaited via delay).
     */
    internal suspend fun lookupByPhone(phone: String): LookupResult {
        val target = normalizeContactPhone(phone).ifEmpty { return LookupResult.NotOnMax }
        val now = nowMillis()
        while (phoneLookupTimes.isNotEmpty() && now - phoneLookupTimes.first() > LOOKUP_LONG_WINDOW_MS) {
            phoneLookupTimes.removeFirst()
        }
        val inShort = phoneLookupTimes.count { now - it <= LOOKUP_SHORT_WINDOW_MS }
        if (phoneLookupTimes.size >= LOOKUP_MAX_PER_LONG || inShort >= LOOKUP_MAX_PER_SHORT) {
            return LookupResult.RateLimited
        }
        phoneLookupTimes.lastOrNull()?.let { last ->
            val since = now - last
            if (since < LOOKUP_MIN_SPACING_MS) delay(LOOKUP_MIN_SPACING_MS - since)
        }
        // Count the request even if it fails — the server still saw it.
        phoneLookupTimes.addLast(nowMillis())
        val found =
            try {
                client.findByPhone(target)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
        return if (found != null) LookupResult.Ok(found) else LookupResult.NotOnMax
    }

    /** Returns [msg] with our own reaction changed to [emoji] (or removed when null). */
    internal fun applyMyReaction(
        msg: Message,
        emoji: String?,
    ): Message {
        if (msg.reactions.firstOrNull { it.mine }?.emoji == emoji) return msg
        // Drop our previous reaction (decrement, removing the bucket if it empties).
        var list =
            msg.reactions.mapNotNull { r ->
                if (!r.mine) {
                    r
                } else {
                    (r.count - 1).takeIf { it > 0 }?.let { r.copy(count = it, mine = false) }
                }
            }
        if (emoji != null) {
            val idx = list.indexOfFirst { it.emoji == emoji }
            list =
                if (idx >= 0) {
                    list.mapIndexed { i, r -> if (i == idx) r.copy(count = r.count + 1, mine = true) else r }
                } else {
                    list + Reaction(emoji, 1, mine = true)
                }
        }
        return msg.copy(reactions = list)
    }

    internal fun launchBusy(block: suspend () -> Unit) {
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                block()
            } catch (e: Throwable) {
                _state.update { it.copy(busy = false, error = e.message ?: "Ошибка") }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    /**
     * Runs [call] for a change already shown optimistically; if the server refuses, [revert]
     * undoes it and the server's words (or [fallback]) go to the snackbar.
     */
    internal fun launchReverting(
        fallback: String,
        call: suspend () -> Unit,
        revert: (AppState) -> AppState,
    ) {
        viewModelScope.launch {
            try {
                call()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { revert(it).copy(notice = e.message ?: fallback) }
            }
        }
    }

    /** Like [launchBusy] but does not toggle the global busy spinner (for sends). */
    internal fun launchBusyless(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                ratePrompt.recordProblem(nowMillis())
                _state.update { it.copy(error = e.message ?: "Ошибка отправки") }
            }
        }
    }

    // NOTE: we intentionally do NOT disconnect in onCleared — the client is
    // app-scoped and kept alive by the background service. Only logout disconnects.

    companion object {
        // Offline demo account for Google Play review (no real server access).
        const val DEMO_PHONE = "+79990000000"
        const val DEMO_CODE = "00000"

        // Phone-lookup rate limiting. Rapid findByPhone bursts read as number
        // enumeration to Max and can lock the account, so lookups are spaced out and
        // capped. Conservative on purpose — the exact server limit is unknown.
        const val LOOKUP_MIN_SPACING_MS = 3_000L
        const val LOOKUP_SHORT_WINDOW_MS = 60_000L
        const val LOOKUP_MAX_PER_SHORT = 5
        const val LOOKUP_LONG_WINDOW_MS = 3_600_000L
        const val LOOKUP_MAX_PER_LONG = 20
        const val RATE_LIMIT_MSG = "Слишком много проверок номеров. Подождите немного и повторите."

        // Attachments per message. Mirrors the official client's `max-attach-count`
        // default; the server can be stricter, which [deliver] discovers.
        const val MAX_ATTACHES_PER_MESSAGE = 10

        // Backoff step before re-sending a recording the server wasn't ready for:
        // the second attempt waits one step, the third waits two.
        //
        // 700ms, not less: at 250ms the ladder sometimes ran out before the server was
        // ready and the send failed outright. The visible cost is a brief pause with a
        // full progress ring, which is the better trade.
        const val VOICE_SEND_RETRY_DELAY_MS = 700L

        const val VOICE_SEND_ATTEMPTS = 3

        // Smallest upload-progress change worth publishing to the UI.
        const val PROGRESS_STEP = 0.02f

        // How long to wait after the last keystroke before writing a draft to storage.
        const val DRAFT_FLUSH_DELAY_MS = 800L

        /** No rating card within this long after a call ends. */
        const val RATE_AFTER_CALL_MS = 5 * 60_000L

        /** ...nor right after a reconnect (the user may be catching up). */
        const val RATE_AFTER_RECONNECT_MS = 60_000L

        /** How long a typing hint stays up without a repeat push. */
        const val TYPING_TTL_MS = 6_000L

        /** Minimum gap between our own MSG_TYPING sends for one chat. */
        const val TYPING_SEND_INTERVAL_MS = 5_000L

        /** History pages a jump to a search hit may load before giving up. */
        const val MAX_JUMP_PAGES = 40

        /** Messages asked of CHAT_MEDIA per page of an info-page tab. */
        const val MEDIA_PAGE = 60

        /** Pages an info-page tab may load in one visit. */
        const val MAX_MEDIA_PAGES = 20

        /** Black-list pages, at most (1000 people). */
        const val MAX_BLACKLIST_PAGES = 25

        // Minimum interval between warm-start snapshot writes.
        const val CACHE_WRITE_THROTTLE_MS = 1_000L

        /** Minimum age before a background reconnect or chat open silently re-syncs the Google Sheet. */
        const val SPREADSHEET_STALE_MS = 5 * 60_000L

        private val PERSON_NAME_TOKEN_REGEX = Regex("""[\p{L}-]+""")
    }
}
