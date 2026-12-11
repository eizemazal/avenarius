package com.avenarius.app.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.avenarius.app.data.Prefs
import com.avenarius.app.data.SpreadsheetContactEntry
import com.avenarius.app.data.SpreadsheetSnapshot
import com.avenarius.app.model.Account
import com.avenarius.app.model.ChatFolder
import com.avenarius.app.model.UserInfo
import com.avenarius.app.net.Privacy
import com.avenarius.app.net.SessionInfo
import com.avenarius.app.ui.AppIcons
import com.avenarius.app.ui.AppLinks
import com.avenarius.app.ui.SpreadsheetContactImportProgress
import com.avenarius.app.ui.Tab
import com.avenarius.app.ui.components.AppSheet
import com.avenarius.app.ui.components.Avatar
import com.avenarius.app.ui.components.CircleIconButton
import com.avenarius.app.ui.components.ConfirmAlertDialog
import com.avenarius.app.ui.components.GroupCard
import com.avenarius.app.ui.components.GroupRow
import com.avenarius.app.ui.components.SheetLoadingSpinner
import com.avenarius.app.ui.components.fadingEndScroll
import com.avenarius.app.ui.components.tileColor
import com.avenarius.app.ui.formatClock
import com.avenarius.app.ui.formatDate
import com.avenarius.app.ui.plural
import com.avenarius.app.ui.qrScanSupported
import com.avenarius.app.ui.rememberQrScanLauncher
import com.avenarius.app.ui.shareText
import com.avenarius.app.ui.theme.Accent
import com.avenarius.app.ui.theme.Radius
import com.avenarius.app.ui.theme.Spacing
import com.avenarius.app.ui.theme.ThemeMode
import com.avenarius.app.ui.theme.WALLPAPERS
import com.avenarius.app.ui.theme.chatWallpaper
import com.avenarius.app.ui.theme.dynamicColorScheme
import com.avenarius.app.ui.theme.isLightTheme
import com.avenarius.app.util.formatByteCount
import kotlin.math.roundToInt

@Composable
internal fun SettingsTab(
    account: Account?,
    theme: ThemeMode,
    accent: Accent,
    uiScale: Float,
    fontScale: Float,
    onSetAccent: (Accent) -> Unit,
    onSetUiScale: (Float) -> Unit,
    onSetFontScale: (Float) -> Unit,
    wallpaper: Int = 0,
    onSetWallpaper: (Int) -> Unit = {},
    demoMode: Boolean,
    privacy: Privacy?,
    onUpdatePrivacy: (Privacy) -> Unit,
    dataCacheBytes: Long,
    imageCacheBytes: Long,
    onSetTheme: (ThemeMode) -> Unit,
    onConfirmWebLogin: (String) -> Unit,
    onOpenProfile: () -> Unit,
    onEditProfile: () -> Unit,
    onOpenSaved: () -> Unit,
    onOpenAbout: () -> Unit,
    onClearCache: () -> Unit,
    onRefreshCacheSize: () -> Unit,
    onLogout: () -> Unit,
    /** Login password (2FA) state for the "Пароль для входа" row; null = unknown yet. */
    twoFaEnabled: Boolean? = null,
    onOpenTwoFa: () -> Unit = {},
    sendOnEnter: Boolean = false,
    onSetSendOnEnter: (Boolean) -> Unit = {},
    quickReaction: String? = null,
    onSetQuickReaction: (String?) -> Unit = {},
    /** Emoji offered for the quick reaction (the server's menu when known). */
    reactionChoices: List<String> = emptyList(),
    /** Signed-in devices; null while loading. */
    sessions: List<SessionInfo>? = null,
    onLoadSessions: () -> Unit = {},
    onCloseOthers: () -> Unit = {},
    /** The black list; null while loading. */
    blockedUsers: List<UserInfo>? = null,
    onLoadBlocked: () -> Unit = {},
    onUnblock: (UserInfo) -> Unit = {},
    /** Server folders for Настройки → Папки. */
    folders: List<ChatFolder> = emptyList(),
    onMoveFolder: (id: String, by: Int) -> Unit = { _, _ -> },
    /** Opens the folder editor; a blank id makes a new folder. */
    onEditFolder: (ChatFolder) -> Unit = {},
    /** Google Spreadsheet / XLSX / CSV configuration for Настройки → Данные. */
    spreadsheetUrl: String = Prefs.DEFAULT_SPREADSHEET_URL,
    spreadsheet: SpreadsheetSnapshot? = null,
    spreadsheetLoading: Boolean = false,
    spreadsheetError: String? = null,
    spreadsheetNeedsAuth: Boolean = false,
    onSaveSpreadsheetUrl: (String) -> Unit = {},
    onRefreshSpreadsheet: () -> Unit = {},
    onImportSpreadsheetFile: (String, ByteArray, String?) -> Unit = { _, _, _ -> },
    onStartChatByPhone: ((String) -> Unit)? = null,
    onAddContactByPhone: ((String, String, String) -> Unit)? = null,
    existingContactPhones: Set<String> = emptySet(),
    spreadsheetContactImport: SpreadsheetContactImportProgress? = null,
    onImportSheetContacts: ((List<SpreadsheetContactEntry>, String) -> Unit)? = null,
    onCancelSpreadsheetContactImport: (() -> Unit)? = null,
) {
    var showSpreadsheet by remember { mutableStateOf(false) }
    if (showSpreadsheet) {
        SpreadsheetSheet(
            spreadsheetUrl = spreadsheetUrl,
            spreadsheet = spreadsheet,
            loading = spreadsheetLoading,
            error = spreadsheetError,
            needsAuth = spreadsheetNeedsAuth,
            showUrlEditorByDefault = true,
            onSaveUrl = onSaveSpreadsheetUrl,
            onRefresh = onRefreshSpreadsheet,
            onImportFile = onImportSpreadsheetFile,
            onStartChatByPhone = onStartChatByPhone,
            onAddContactByPhone = onAddContactByPhone,
            existingContactPhones = existingContactPhones,
            contactImportProgress = spreadsheetContactImport,
            onImportSheetContacts = onImportSheetContacts,
            onCancelContactImport = onCancelSpreadsheetContactImport,
            onDismiss = { showSpreadsheet = false },
        )
    }
    var showFolders by remember { mutableStateOf(false) }
    if (showFolders) {
        FoldersSheet(
            folders = folders,
            onMove = onMoveFolder,
            onOpen = {
                showFolders = false
                onEditFolder(it)
            },
            onCreate = {
                showFolders = false
                onEditFolder(ChatFolder(id = "", title = ""))
            },
        ) { showFolders = false }
    }
    var showSessions by remember { mutableStateOf(false) }
    if (showSessions) SessionsSheet(sessions, onCloseOthers) { showSessions = false }
    var showBlocked by remember { mutableStateOf(false) }
    if (showBlocked) BlackListSheet(blockedUsers, onUnblock) { showBlocked = false }
    var confirmLogout by remember { mutableStateOf(false) }
    var confirmClearCache by remember { mutableStateOf(false) }
    // The size is read from storage, so refresh it whenever this tab is shown.
    DisposableEffect(Unit) {
        onRefreshCacheSize()
        onDispose {}
    }
    if (confirmClearCache) {
        ConfirmAlertDialog(
            onDismiss = { confirmClearCache = false },
            title = "Очистить кэш?",
            text =
                "Загруженные изображения, сохранённые списки чатов и история сообщений " +
                    "будут удалены с устройства и загружены заново при необходимости. " +
                    "Сами сообщения и черновики не пострадают.",
            confirmLabel = "Очистить",
            onConfirm = onClearCache,
            confirmColor = MaterialTheme.colorScheme.primary,
        )
    }
    // QR scanner launcher for authorizing the web/desktop version.
    val scanWebLogin = rememberQrScanLauncher(onConfirmWebLogin)
    if (confirmLogout) {
        ConfirmAlertDialog(
            onDismiss = { confirmLogout = false },
            title = "Выйти из аккаунта?",
            text = "Вы выйдете из аккаунта на этом устройстве.",
            confirmLabel = "Выйти",
            onConfirm = onLogout,
            danger = true,
        )
    }
    val cacheSummary =
        when {
            imageCacheBytes <= 0 && dataCacheBytes <= 0 -> "Кэш пуст"
            imageCacheBytes <= 0 -> "Данные ${formatBytes(dataCacheBytes)}"
            // Split out, because the thumbnails are almost always the bulk of it
            // and a single total made the number look implausibly small.
            else -> "Фото ${formatBytes(imageCacheBytes)} · данные ${formatBytes(dataCacheBytes)}"
        }
    val cs = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .padding(horizontal = Spacing.l)
            .padding(navClearance()),
        verticalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        // Profile hero: the account centered, its shortcuts as round buttons in the top corners.
        Box(Modifier.fillMaxWidth().padding(vertical = Spacing.s)) {
            if (!demoMode && qrScanSupported) {
                CircleIconButton(AppIcons.QrScan, "Веб-вход", { scanWebLogin() }, Modifier.align(Alignment.TopStart))
            }
            CircleIconButton(AppIcons.Edit, "Изменить профиль", onEditProfile, Modifier.align(Alignment.TopEnd))
            Column(
                // Clear of the corner buttons, so a long name never runs under them.
                Modifier.fillMaxWidth().padding(horizontal = Spacing.xxl + Spacing.xl),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val name = listOfNotNull(account?.firstName, account?.lastName).joinToString(" ").ifBlank { "Профиль" }
                Avatar(name, account?.avatarUrl, 96.dp, onClick = onOpenProfile)
                Spacer(Modifier.height(Spacing.m))
                Text(
                    name,
                    style = MaterialTheme.typography.headlineSmall,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (demoMode) "Демо-режим" else "Мой профиль",
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }

        GroupCard {
            GroupRow(AppIcons.Person, tileColor(0f), "Мой профиль", "Как вас видят другие", chevron = true, onClick = onOpenProfile)
            GroupRow(AppIcons.Bookmark, tileColor(-150f), "Избранное", "Заметки и пересланное", chevron = true, onClick = onOpenSaved)
        }

        GroupCard("Оформление") {
            Column(
                Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s),
                verticalArrangement = Arrangement.spacedBy(Spacing.l),
            ) {
                ThemePicker(theme, onSetTheme)
                AccentPicker(accent, onSetAccent)
                WallpaperPicker(wallpaper, onSetWallpaper)
                ScaleSlider(AppIcons.Zoom, "Масштаб интерфейса", uiScale, Prefs.UI_SCALE_RANGE, onSetUiScale)
                ScaleSlider(AppIcons.FontSize, "Размер шрифта", fontScale, Prefs.FONT_SCALE_RANGE, onSetFontScale)
            }
        }

        GroupCard("Безопасность") {
            // The login password (2FA), as in the official Settings → Безопасность; it needs the server.
            if (!demoMode) {
                GroupRow(
                    AppIcons.Lock,
                    tileColor(-60f),
                    "Пароль для входа",
                    "Дополнительная защита",
                    value =
                        when (twoFaEnabled) {
                            true -> "Вкл."
                            false -> "Выкл."
                            null -> null
                        },
                    chevron = true,
                    onClick = onOpenTwoFa,
                )
            }
            GroupRow(
                AppIcons.Devices,
                tileColor(30f),
                "Устройства",
                "Где выполнен вход в аккаунт",
                chevron = true,
                onClick = {
                    onLoadSessions()
                    showSessions = true
                },
            )
            GroupRow(
                AppIcons.Block,
                tileColor(150f),
                "Чёрный список",
                "Заблокированные пользователи",
                chevron = true,
                onClick = {
                    onLoadBlocked()
                    showBlocked = true
                },
            )
        }

        GroupCard("Сообщения") {
            GroupRow(
                AppIcons.Folder,
                tileColor(240f),
                "Папки",
                "Вкладки над списком чатов",
                chevron = true,
                onClick = { showFolders = true },
            )
            GroupRow(
                AppIcons.Enter,
                tileColor(180f),
                "Отправка по вводу",
                "Enter отправляет сообщение",
                checked = sendOnEnter,
                onClick = { onSetSendOnEnter(!sendOnEnter) },
            )
            var pickReaction by remember { mutableStateOf(false) }
            Box {
                GroupRow(
                    AppIcons.Heart,
                    tileColor(-30f),
                    "Быстрая реакция",
                    "Двойной тап по сообщению",
                    value = quickReaction ?: "Выкл.",
                    onClick = { pickReaction = true },
                )
                // Anchored at the row's trailing edge, under the value it changes.
                Box(Modifier.align(Alignment.BottomEnd)) {
                    DropdownMenu(expanded = pickReaction, onDismissRequest = { pickReaction = false }) {
                        DropdownMenuItem(
                            text = { Text("Выключить") },
                            onClick = {
                                pickReaction = false
                                onSetQuickReaction(null)
                            },
                        )
                        // Four to a line: a short menu fits under the row instead of flipping up over the rows above.
                        reactionChoices.chunked(4).forEach { line ->
                            Row(Modifier.padding(horizontal = Spacing.s)) {
                                line.forEach { emoji ->
                                    Text(
                                        emoji,
                                        style = MaterialTheme.typography.titleLarge,
                                        textAlign = TextAlign.Center,
                                        modifier =
                                            Modifier
                                                .size(48.dp)
                                                .clip(CircleShape)
                                                .clickable {
                                                    pickReaction = false
                                                    onSetQuickReaction(emoji)
                                                }.wrapContentHeight(),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (privacy != null) {
            GroupCard("Конфиденциальность") {
                // Finding by phone takes no "nobody" on the server.
                PrivacyChoiceRow(AppIcons.Search, 0f, "Поиск по номеру", privacy.searchByPhone, nobody = false) {
                    onUpdatePrivacy(privacy.copy(searchByPhone = it))
                }
                PrivacyChoiceRow(AppIcons.Call, 120f, "Звонки", privacy.incomingCall) {
                    onUpdatePrivacy(privacy.copy(incomingCall = it))
                }
                PrivacyChoiceRow(AppIcons.Contacts, 240f, "Приглашения в чаты", privacy.chatsInvite) {
                    onUpdatePrivacy(privacy.copy(chatsInvite = it))
                }
                GroupRow(
                    AppIcons.HideOnline,
                    tileColor(-90f),
                    "Скрывать «в сети»",
                    checked = privacy.hideOnline,
                    onClick = { onUpdatePrivacy(privacy.copy(hideOnline = !privacy.hideOnline)) },
                )
                GroupRow(
                    AppIcons.Read,
                    tileColor(90f),
                    "Отметки о прочтении",
                    "Видны собеседникам",
                    checked = privacy.showReadMarks,
                    onClick = { onUpdatePrivacy(privacy.copy(showReadMarks = !privacy.showReadMarks)) },
                )
            }
        }

        val spreadsheetSubtitle =
            when {
                spreadsheetLoading -> "Загрузка данных…"
                spreadsheet != null -> {
                    val sheetsCount = spreadsheet.sheets.size
                    val rowsCount = spreadsheet.totalRows
                    val sheetsWord = plural(sheetsCount, "лист", "листа", "листов")
                    val rowsWord = plural(rowsCount, "строка", "строки", "строк")
                    val authHint = if (spreadsheetNeedsAuth) " · нужен вход" else ""
                    "$sheetsCount $sheetsWord · $rowsCount $rowsWord$authHint"
                }
                spreadsheetNeedsAuth -> "Требуется вход в Google или импорт файла"
                spreadsheetError != null -> spreadsheetError
                spreadsheetUrl.isBlank() -> "Ссылка не задана"
                else -> "Google Таблицы подключены"
            }

        GroupCard("Данные") {
            GroupRow(
                AppIcons.Document,
                tileColor(210f),
                "Таблица данных",
                spreadsheetSubtitle,
                chevron = true,
                onClick = { showSpreadsheet = true },
            )
            GroupRow(AppIcons.Storage, tileColor(150f), "Очистить кэш", cacheSummary, onClick = { confirmClearCache = true })
        }

        GroupCard {
            GroupRow(
                AppIcons.PersonAdd,
                tileColor(210f),
                "Пригласить друзей",
                "Поделиться ссылкой на Авенариус",
                onClick = { shareText("Я на связи в MAX через Авенариус — открытый клиент без слежки: ${AppLinks.GITHUB}") },
            )
            GroupRow(AppIcons.Info, tileColor(60f), "О программе", chevron = true, onClick = onOpenAbout)
            GroupRow(
                AppIcons.Logout,
                cs.error,
                "Выйти из аккаунта",
                danger = true,
                onClick = { confirmLogout = true },
            )
        }
    }
}

/** Settings → Устройства: every device signed in to the account. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SessionsSheet(
    sessions: List<SessionInfo>?,
    onCloseOthers: () -> Unit,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var confirm by remember { mutableStateOf(false) }
    if (confirm) {
        ConfirmAlertDialog(
            onDismiss = { confirm = false },
            title = "Завершить другие сеансы?",
            text =
                "На всех остальных устройствах будет выполнен выход из аккаунта, включая телефон " +
                    "с официальным приложением MAX. Войти там снова можно будет только заново, по коду. " +
                    "Этот сеанс останется.",
            confirmLabel = "Завершить",
            onConfirm = onCloseOthers,
            danger = true,
        )
    }
    AppSheet(onDismiss) {
        Column(Modifier.padding(horizontal = Spacing.l).padding(bottom = Spacing.xl)) {
            Text("Устройства", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = Spacing.s))
            Text(
                "Здесь выполнен вход в ваш аккаунт.",
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.s).padding(top = Spacing.xs, bottom = Spacing.m),
            )
            when {
                sessions == null -> SheetLoadingSpinner()
                sessions.isEmpty() ->
                    Text("Список устройств недоступен", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                else ->
                    LazyColumn(Modifier.heightIn(max = 460.dp), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        itemsIndexed(
                            sessions,
                            key = { idx, s -> "${s.current}:${s.client}:${s.time}:$idx" },
                            contentType = { _, _ -> "session" },
                        ) { _, session ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(Radius.medium))
                                    .background(if (isLightTheme()) cs.surfaceContainer else cs.surfaceContainerHigh)
                                    .padding(Spacing.m),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    Modifier
                                        .size(40.dp)
                                        .clip(RoundedCornerShape(Radius.small))
                                        .background(if (session.current) cs.primary else cs.surfaceContainerHighest),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        AppIcons.Devices,
                                        contentDescription = null,
                                        tint = if (session.current) cs.onPrimary else cs.onSurfaceVariant,
                                        modifier = Modifier.size(24.dp),
                                    )
                                }
                                Spacer(Modifier.width(Spacing.m))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        session.client.ifBlank { "Устройство" } + if (session.current) " · это устройство" else "",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = if (session.current) cs.primary else cs.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (session.info.isNotBlank()) {
                                        Text(
                                            session.info,
                                            style = MaterialTheme.typography.bodySmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    val seen = session.time.takeIf { it > 0 }?.let { "${formatDate(it)} ${formatClock(it)}" }
                                    listOfNotNull(
                                        session.location.ifBlank { null },
                                        seen,
                                    ).joinToString(" · ").takeIf { it.isNotBlank() }?.let {
                                        Text(it, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
            }
            if (sessions?.any { !it.current } == true) {
                Text(
                    "Завершить все сессии, кроме текущей",
                    style = MaterialTheme.typography.bodyLarge,
                    color = cs.error,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(Radius.medium))
                            .clickable { confirm = true }
                            // In line with the content of the cards above.
                            .padding(vertical = Spacing.m, horizontal = Spacing.m),
                )
            }
        }
    }
}

/** Settings → Безопасность → Чёрный список: everyone we blocked, each with «Разблокировать». */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BlackListSheet(
    users: List<UserInfo>?,
    onUnblock: (UserInfo) -> Unit,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    AppSheet(onDismiss) {
        Column(Modifier.padding(bottom = Spacing.xl)) {
            Text("Чёрный список", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = Spacing.xl))
            Text(
                "Список тех, кто не может вам писать, звонить и добавлять в чаты",
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.xl).padding(top = Spacing.xs, bottom = Spacing.m),
            )
            when {
                users == null -> SheetLoadingSpinner()
                users.isEmpty() ->
                    Column(Modifier.fillMaxWidth().padding(vertical = Spacing.xl), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            Modifier.size(72.dp).clip(CircleShape).background(cs.surfaceContainerHigh),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(AppIcons.Block, contentDescription = null, tint = cs.primary, modifier = Modifier.size(32.dp))
                        }
                        Spacer(Modifier.height(Spacing.m))
                        Text("Список пуст", style = MaterialTheme.typography.titleMedium)
                    }
                else ->
                    LazyColumn(Modifier.heightIn(max = 460.dp)) {
                        items(users, key = { it.id }, contentType = { "blocked-user" }) { u ->
                            PersonRow(u.name, u.avatarUrl, u.phone?.let { "+$it" }) {
                                TextButton(onClick = { onUnblock(u) }) { Text("Разблокировать") }
                            }
                        }
                    }
            }
        }
    }
}

/** A privacy "who can…" row; tapping opens Все / Контакты (/ Никто). */
@Composable
private fun PrivacyChoiceRow(
    icon: Painter,
    turn: Float,
    title: String,
    value: String,
    nobody: Boolean = true,
    onChange: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        GroupRow(icon, tileColor(turn), title, value = whoLabel(value), onClick = { open = true })
        // Anchored at the row's trailing edge, under the value it changes.
        Box(Modifier.align(Alignment.BottomEnd)) {
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                listOfNotNull(Privacy.ALL, Privacy.CONTACTS, Privacy.NOBODY.takeIf { nobody }).forEach { v ->
                    DropdownMenuItem(
                        text = { Text(whoLabel(v)) },
                        onClick = {
                            open = false
                            if (v != value) onChange(v)
                        },
                    )
                }
            }
        }
    }
}

private fun whoLabel(value: String): String =
    when (value) {
        Privacy.ALL -> "Все"
        Privacy.CONTACTS -> "Контакты"
        Privacy.NOBODY -> "Никто"
        else -> value
    }

/** Three cards, each a tiny preview of the conversation in that mode. */
@Composable
private fun ThemePicker(
    current: ThemeMode,
    onSelect: (ThemeMode) -> Unit,
) {
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        ThemeCard("Авто", AppIcons.AutoMode, ThemeMode.SYSTEM, current, onSelect)
        ThemeCard("Тёмная", AppIcons.DarkMode, ThemeMode.DARK, current, onSelect)
        ThemeCard("Светлая", AppIcons.LightMode, ThemeMode.LIGHT, current, onSelect)
    }
}

private val PreviewDark = Color(0xFF14161A)
private val PreviewLight = Color(0xFFF2F3F6)

@Composable
private fun RowScope.ThemeCard(
    label: String,
    icon: Painter,
    mode: ThemeMode,
    current: ThemeMode,
    onSelect: (ThemeMode) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val selected = mode == current
    val border by animateColorAsState(if (selected) cs.primary else cs.outlineVariant, label = "themeBorder")
    Column(
        Modifier
            .weight(1f)
            .clip(RoundedCornerShape(Radius.medium))
            .border(if (selected) 2.dp else 1.dp, border, RoundedCornerShape(Radius.medium))
            .selectable(selected = selected, onClick = { onSelect(mode) }, role = Role.RadioButton)
            .padding(Spacing.s),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val backdrop =
            when (mode) {
                ThemeMode.DARK -> SolidColor(PreviewDark)
                ThemeMode.LIGHT -> SolidColor(PreviewLight)
                // Split down the middle: it follows the system either way.
                ThemeMode.SYSTEM ->
                    Brush.horizontalGradient(
                        0f to PreviewLight,
                        0.5f to PreviewLight,
                        0.5f to PreviewDark,
                        1f to PreviewDark,
                    )
            }
        Column(
            Modifier
                .fillMaxWidth()
                .height(56.dp)
                .clip(RoundedCornerShape(Radius.small))
                .background(backdrop)
                .border(1.dp, cs.outlineVariant, RoundedCornerShape(Radius.small))
                .padding(Spacing.s),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(
                Modifier
                    .width(32.dp)
                    .height(12.dp)
                    .clip(CircleShape)
                    .background(Color.Gray.copy(alpha = 0.55f)),
            )
            Box(
                Modifier
                    .align(Alignment.End)
                    .width(40.dp)
                    .height(12.dp)
                    .clip(CircleShape)
                    .background(cs.primary),
            )
        }
        Spacer(Modifier.height(Spacing.s))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = if (selected) cs.primary else cs.onSurfaceVariant, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(Spacing.xs))
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) cs.primary else cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Row of accent swatches; "Системный" (Material You) only where the platform has it. */
@Composable
private fun AccentPicker(
    current: Accent,
    onSelect: (Accent) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val dark = !isLightTheme()
    val dynamic = dynamicColorScheme(dark)
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Цвет акцента", style = MaterialTheme.typography.bodyLarge, maxLines = 1, modifier = Modifier.weight(1f))
            Text(current.label, style = MaterialTheme.typography.bodyLarge, color = cs.primary, maxLines = 1)
        }
        // Equal slots across the width: every swatch fits (and is tappable) on a 360dp screen.
        Row(
            Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            Accent.entries.filter { it != Accent.SYSTEM || dynamic != null }.forEach { a ->
                val swatch = if (a == Accent.SYSTEM) dynamic!!.primary else (if (dark) a.dark else a.light).primary
                val selected = a == current
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Box(
                        Modifier
                            .widthIn(max = 48.dp)
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .then(if (selected) Modifier.border(2.dp, cs.primary, CircleShape) else Modifier)
                            .padding(Spacing.xs)
                            .clip(CircleShape)
                            .background(swatch)
                            .selectable(selected = selected, onClick = { onSelect(a) }, role = Role.RadioButton)
                            .semantics { contentDescription = a.label },
                        contentAlignment = Alignment.Center,
                    ) {
                        // The selected swatch is the scheme's own primary, so onPrimary contrasts with it.
                        if (selected) {
                            Icon(
                                AppIcons.Delivered,
                                contentDescription = null,
                                tint = cs.onPrimary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** «Фон чата»: a live tile per preset, a bubble each way on it, as the conversation will look. */
@Composable
private fun WallpaperPicker(
    current: Int,
    onSelect: (Int) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Фон чата", style = MaterialTheme.typography.bodyLarge, maxLines = 1, modifier = Modifier.weight(1f))
            Text(
                WALLPAPERS.getOrElse(current) { WALLPAPERS[0] },
                style = MaterialTheme.typography.bodyLarge,
                color = cs.primary,
                maxLines = 1,
            )
        }
        Row(Modifier.fadingEndScroll(rememberScrollState()).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            WALLPAPERS.forEachIndexed { i, name ->
                val selected = i == current
                Column(
                    Modifier
                        .size(width = 64.dp, height = 96.dp)
                        .clip(RoundedCornerShape(Radius.small))
                        .border(
                            if (selected) 2.dp else 1.dp,
                            if (selected) cs.primary else cs.outlineVariant,
                            RoundedCornerShape(Radius.small),
                        ).chatWallpaper(i)
                        .selectable(selected = selected, onClick = { onSelect(i) }, role = Role.RadioButton)
                        .semantics { contentDescription = name }
                        .padding(Spacing.s),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs, Alignment.Bottom),
                ) {
                    Box(
                        Modifier
                            .width(32.dp)
                            .height(12.dp)
                            .clip(CircleShape)
                            .background(incomingBubbleColor()),
                    )
                    Box(
                        Modifier
                            .align(Alignment.End)
                            .width(40.dp)
                            .height(12.dp)
                            .clip(CircleShape)
                            .background(cs.primary),
                    )
                }
            }
        }
    }
}

/** A 10%-step scale slider; applied on release, since rescaling mid-drag moves the slider under the finger. */
@Composable
private fun ScaleSlider(
    icon: Painter,
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    var draft by remember(value) { mutableFloatStateOf(value) }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(Spacing.m))
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                "${(draft * 100).roundToInt()}%",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
            )
        }
        Slider(
            value = draft,
            onValueChange = { draft = (it * 10).roundToInt() / 10f },
            valueRange = range,
            steps = ((range.endInclusive - range.start) * 10).roundToInt() - 1,
            onValueChangeFinished = { onChange(draft) },
        )
    }
}

/** Human-readable byte size for the cache row ("42 КБ", "1,3 МБ"). */
private fun formatBytes(bytes: Long): String = formatByteCount(bytes, binaryUnits = true, decimalComma = true)

@Composable
internal fun UnreadBadge(
    count: Int,
    muted: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    // Muted chats get a grey badge so they don't compete with the ones that ring.
    Box(
        Modifier
            .defaultMinSize(minWidth = 20.dp, minHeight = 20.dp)
            .clip(CircleShape)
            .background(if (muted) cs.surfaceContainerHighest else cs.primary)
            .padding(horizontal = Spacing.xs),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (count > 999) "999+" else "$count",
            color = if (muted) cs.onSurfaceVariant else cs.onPrimary,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
        )
    }
}

/**
 * A quiet, dismissable offer to rate the app, shown in the list rather than as a dialog.
 * Same offer for everyone who qualifies (Play policy: no asking whether they like it first,
 * no asking for a particular rating).
 */
@Composable
internal fun RatePromptCard(
    onRate: () -> Unit,
    onLater: () -> Unit,
    onNever: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.l, vertical = Spacing.s)
            .clip(RoundedCornerShape(Radius.medium))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(start = Spacing.l, end = Spacing.s, top = Spacing.l, bottom = Spacing.xs),
    ) {
        Text("Оцените Авенариус", style = MaterialTheme.typography.titleMedium, maxLines = 1)
        Spacer(Modifier.height(Spacing.xs))
        Text(
            "Оценка в Google Play помогает другим людям найти приложение. Это займёт пару секунд.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onNever) { Text("Не показывать", maxLines = 1) }
            TextButton(onClick = onLater) { Text("Позже", maxLines = 1) }
            TextButton(onClick = onRate) { Text("Оценить", maxLines = 1) }
        }
    }
}

/** A two-way pill switch ("Чат | Группа"). */
@Composable
internal fun Segmented(
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(cs.surfaceContainerHighest)
            .padding(Spacing.xs)
            .selectableGroup(),
    ) {
        options.forEachIndexed { i, label ->
            val active = i == selected
            val bg by animateColorAsState(if (active) cs.primary.copy(alpha = 0.2f) else Color.Transparent, label = "segBg")
            Box(
                Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .background(bg)
                    .selectable(selected = active, onClick = { onSelect(i) }, role = Role.Tab)
                    .height(40.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (active) cs.primary else cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
