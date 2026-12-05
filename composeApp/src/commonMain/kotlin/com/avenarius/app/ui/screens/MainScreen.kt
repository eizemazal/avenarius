package com.avenarius.app.ui.screens

import com.avenarius.app.ui.glass
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.ui.input.nestedscroll.nestedScroll
import com.avenarius.app.ui.liquidGlass
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.animation.animateContentSize
import com.avenarius.app.ui.AppLock
import com.avenarius.app.ui.PinSetupDialog
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.avenarius.app.data.Prefs
import com.avenarius.app.model.Account
import com.avenarius.app.model.Chat
import com.avenarius.app.model.DeviceContact
import com.avenarius.app.model.PickedMedia
import com.avenarius.app.model.SearchResult
import com.avenarius.app.model.UserInfo
import com.avenarius.app.net.Privacy
import com.avenarius.app.ui.AppIcons
import com.avenarius.app.ui.AppState
import com.avenarius.app.ui.AppViewModel
import com.avenarius.app.ui.Tab
import com.avenarius.app.ui.components.Avatar
import com.avenarius.app.ui.components.clickableRow
import com.avenarius.app.ui.formatListTime
import com.avenarius.app.ui.qrScanSupported
import com.avenarius.app.ui.rememberAppReviewLauncher
import com.avenarius.app.ui.rememberDeviceContacts
import com.avenarius.app.ui.rememberQrScanLauncher
import com.avenarius.app.ui.rememberSingleImagePickLauncher
import com.avenarius.app.ui.theme.Accent
import com.avenarius.app.ui.theme.ThemeMode
import com.avenarius.app.ui.theme.dynamicColorScheme
import com.avenarius.app.ui.theme.isLightTheme
import com.avenarius.app.ui.theme.rotateHue
import com.avenarius.app.ui.typingText
import kotlin.math.roundToInt
import androidx.compose.material3.Tab as MdTab

@Composable
private fun NewChatDialog(
    searchResults: List<SearchResult>,
    searching: Boolean,
    contacts: List<UserInfo>,
    myId: Long,
    onSearch: (String) -> Unit,
    onPickResult: (SearchResult) -> Unit,
    onPhone: (String) -> Unit,
    onCreateGroup: (name: String, memberIds: List<Long>, phones: List<String>, avatar: PickedMedia?) -> Unit,
    onLoadDeviceContacts: (List<DeviceContact>) -> Unit,
    onDismiss: () -> Unit,
) {
    // Load the device address book (requests READ_CONTACTS) and feed it to the VM
    // so it can rank book contacts into the search results.
    val deviceContacts = rememberDeviceContacts()
    LaunchedEffect(deviceContacts) { onLoadDeviceContacts(deviceContacts) }
    var tab by remember { mutableStateOf(0) } // 0 = new chat, 1 = new group
    // --- New chat state ---
    var query by remember { mutableStateOf("") }
    val looksLikePhone = query.isNotBlank() && query.all { it.isDigit() || it == '+' || it == ' ' }
    LaunchedEffect(query, tab) {
        if (tab == 0 && !looksLikePhone && query.trim().length >= 2) onSearch(query) else onSearch("")
    }
    // --- New group state ---
    var groupName by remember { mutableStateOf("") }
    var avatar by remember { mutableStateOf<PickedMedia?>(null) }
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var selectedPhones by remember { mutableStateOf(setOf<String>()) }
    val pickAvatar = rememberSingleImagePickLauncher { avatar = it }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (tab == 0) "Новый чат" else "Новая группа") },
        text = {
            Column {
                TabRow(selectedTabIndex = tab) {
                    MdTab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Чат") })
                    MdTab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Группа") })
                }
                Spacer(Modifier.height(12.dp))
                if (tab == 0) {
                    NewChatTab(query, searching, searchResults, looksLikePhone, { query = it }, onPickResult)
                } else {
                    NewGroupTab(
                        groupName = groupName,
                        onName = { groupName = it },
                        avatarPicked = avatar != null,
                        onPickAvatar = pickAvatar,
                        contacts = contacts.filter { it.id != myId },
                        deviceContacts = deviceContacts,
                        selectedIds = selected,
                        selectedPhones = selectedPhones,
                        onToggleId = { id, on -> selected = if (on) selected + id else selected - id },
                        onTogglePhone = { p, on -> selectedPhones = if (on) selectedPhones + p else selectedPhones - p },
                    )
                }
            }
        },
        confirmButton = {
            if (tab == 0) {
                if (looksLikePhone) {
                    TextButton(onClick = { onPhone(query) }) { Text("Открыть по номеру") }
                }
            } else {
                TextButton(
                    onClick = { onCreateGroup(groupName, selected.toList(), selectedPhones.toList(), avatar) },
                    enabled = groupName.isNotBlank() && (selected.isNotEmpty() || selectedPhones.isNotEmpty()),
                ) { Text("Создать") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
private fun NewChatTab(
    query: String,
    searching: Boolean,
    searchResults: List<SearchResult>,
    looksLikePhone: Boolean,
    onQuery: (String) -> Unit,
    onPickResult: (SearchResult) -> Unit,
) {
    Column {
        Text("Имя пользователя или номер телефона", style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = query,
            onValueChange = onQuery,
            singleLine = true,
            placeholder = { Text("Например: Алиса или +7…") },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        if (!looksLikePhone) {
            if (searching) {
                Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(20.dp))
                }
            }
            LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 280.dp)) {
                items(searchResults, key = { it.chatId }) { result ->
                    Row(
                        Modifier.fillMaxWidth().clickableRow { onPickResult(result) }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Avatar(result.title, result.avatarUrl, 36.dp)
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(result.title, style = MaterialTheme.typography.bodyLarge)
                            result.subtitle?.let {
                                Text(
                                    it,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NewGroupTab(
    groupName: String,
    onName: (String) -> Unit,
    avatarPicked: Boolean,
    onPickAvatar: () -> Unit,
    contacts: List<UserInfo>,
    deviceContacts: List<DeviceContact>,
    selectedIds: Set<Long>,
    selectedPhones: Set<String>,
    onToggleId: (Long, Boolean) -> Unit,
    onTogglePhone: (String, Boolean) -> Unit,
) {
    var filter by remember { mutableStateOf("") }
    val serverNames = remember(contacts) { contacts.map { it.name.lowercase() }.toSet() }
    val book =
        remember(deviceContacts, serverNames) { deviceContacts.filter { it.name.lowercase() !in serverNames }.distinctBy { it.phone } }
    val q = filter.trim()
    val shownServer = contacts.filter { q.isBlank() || it.name.contains(q, ignoreCase = true) }
    val shownBook = book.filter { q.isBlank() || it.name.contains(q, ignoreCase = true) }
    Column {
        OutlinedTextField(
            value = groupName,
            onValueChange = onName,
            singleLine = true,
            label = { Text("Название группы") },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = onPickAvatar) {
            Text(if (avatarPicked) "Фото выбрано ✓" else "Добавить фото")
        }
        Spacer(Modifier.height(4.dp))
        Text("Участники (${selectedIds.size + selectedPhones.size})", style = MaterialTheme.typography.bodyMedium)
        OutlinedTextField(
            value = filter,
            onValueChange = { filter = it },
            singleLine = true,
            leadingIcon = { Icon(AppIcons.Search, contentDescription = null) },
            placeholder = { Text("Поиск по имени") },
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        )
        LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 240.dp)) {
            items(shownServer, key = { "u${it.id}" }) { c ->
                PickPersonRow(c.name, c.avatarUrl, null, c.id in selectedIds) { on -> onToggleId(c.id, on) }
            }
            items(shownBook, key = { "p${it.phone}" }) { c ->
                PickPersonRow(c.name, null, c.phone, c.phone in selectedPhones) { on -> onTogglePhone(c.phone, on) }
            }
        }
    }
}

/** A checkable person row (server contact or address-book entry with a phone subtitle). */
@Composable
private fun PickPersonRow(
    name: String,
    avatarUrl: String?,
    subtitle: String?,
    checked: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().toggleable(value = checked, onValueChange = onToggle).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Spacer(Modifier.width(8.dp))
        Avatar(name, avatarUrl, 36.dp)
        Spacer(Modifier.width(10.dp))
        Column {
            Text(name, style = MaterialTheme.typography.bodyLarge)
            subtitle?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MainScreen(
    state: AppState,
    vm: AppViewModel,
) {
    var showNewChat by remember { mutableStateOf(false) }
    // Telegram-style search: a top-bar icon expands an inline search field; the
    // typed query filters the chat list (handled in ChatsTab).
    var searchActive by remember { mutableStateOf(false) }
    var chatQuery by remember { mutableStateOf("") }
    // Transient feedback (e.g. QR web-login result).
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(state.notice) {
        state.notice?.let {
            snackbarHostState.showSnackbar(it)
            vm.clearNotice()
        }
    }
    if (showNewChat) {
        NewChatDialog(
            searchResults = state.searchResults,
            searching = state.searching,
            contacts = state.contactsList,
            myId = state.account?.userId ?: -1L,
            onSearch = vm::searchUsers,
            onPickResult = { r ->
                showNewChat = false
                vm.clearSearch()
                // Address-book entries have no chat yet — open by phone lookup.
                val phone = r.phone
                if (phone != null) vm.startChatByPhone(phone) else vm.openSearchResult(r)
            },
            onLoadDeviceContacts = vm::setDeviceContacts,
            onPhone = { phone ->
                showNewChat = false
                vm.clearSearch()
                vm.startChatByPhone(phone)
            },
            onCreateGroup = { name, memberIds, phones, avatar ->
                showNewChat = false
                vm.clearSearch()
                vm.createGroup(name, memberIds, phones, avatar)
            },
            onDismiss = {
                showNewChat = false
                vm.clearSearch()
            },
        )
    }
    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            if (state.tab == Tab.CHATS) {
                Column(Modifier.statusBarsPadding().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp)) {
                    Text("Avenarius", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(12.dp))
                    TextField(
                        value = chatQuery,
                        onValueChange = { chatQuery = it },
                        singleLine = true,
                        placeholder = { Text("Поиск") },
                        leadingIcon = { Icon(AppIcons.Search, contentDescription = null) },
                        trailingIcon = {
                            if (chatQuery.isNotEmpty()) {
                                IconButton(onClick = { chatQuery = "" }) { Icon(AppIcons.Close, contentDescription = "Очистить") }
                            }
                        },
                        shape = CircleShape,
                        colors =
                            TextFieldDefaults.colors(
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                            ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            } else if (state.tab != Tab.SETTINGS) {
                TopAppBar(
                    title = {
                        Text(
                            when (state.tab) {
                                Tab.CHATS -> "Чаты"
                                Tab.CONTACTS -> "Контакты"
                                Tab.CALLS -> "Звонки"
                                Tab.SETTINGS -> "Настройки"
                            },
                        )
                    },
                    actions = {
                        if (state.tab == Tab.CHATS) {
                            IconButton(onClick = { searchActive = true }) {
                                Icon(AppIcons.Search, contentDescription = "Поиск")
                            }
                        }
                    },
                )
            }
        },
        bottomBar = {
            Dock(state.tab, vm::selectTab)
        },
        floatingActionButton = {
            if (state.tab == Tab.CHATS) {
                FloatingActionButton(
                    onClick = { showNewChat = true },
                    shape = CircleShape,
                    containerColor = Color(0xFF3A3A3F),
                ) {
                    Icon(AppIcons.Edit, contentDescription = "Новый чат")
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).tabFade(state.tab)) {
            when (state.tab) {
                Tab.CHATS ->
                    ChatsTab(
                        chats = state.chats,
                        myId = state.account?.userId ?: -1L,
                        contacts = state.contactsList,
                        peers = state.groupMembers,
                        online = state.onlineUsers,
                        drafts = state.drafts,
                        typing =
                            state.typing.keys
                                .mapNotNull { id -> state.typingText(id, state.contacts)?.let { id to it } }
                                .toMap(),
                        query = chatQuery,
                        isRefreshing = state.refreshing,
                        onRefresh = vm::refresh,
                        onOpenChat = vm::openChat,
                        onOpenUser = vm::openUser,
                        pinned = state.pinnedChats,
                        onTogglePin = vm::togglePin,
                        onToggleMute = vm::toggleMute,
                        showRatePrompt = state.showRatePrompt && state.call == null,
                        onRateNow = vm::rateNow,
                        onRateLater = vm::rateLater,
                        onRateNever = vm::rateNever,
                    )
                Tab.CALLS -> CallsTab(state, vm)
                Tab.CONTACTS -> ContactsTab(state.contactsList, state.onlineUsers, vm::openUser)
                Tab.SETTINGS ->
                    SettingsTab(
                        account = state.account,
                        theme = state.theme,
                        accent = state.accent,
                        uiScale = state.uiScale,
                        fontScale = state.fontScale,
                        onSetAccent = vm::setAccent,
                        onSetUiScale = vm::setUiScale,
                        onSetFontScale = vm::setFontScale,
                        demoMode = state.demoMode,
                        privacy = state.privacy,
                        onUpdatePrivacy = vm::updatePrivacy,
                        dataCacheBytes = state.dataCacheBytes,
                        imageCacheBytes = state.imageCacheBytes,
                        onSetTheme = vm::setTheme,
                        onConfirmWebLogin = vm::confirmWebLogin,
                        onOpenProfile = { state.account?.let { vm.openUser(it.userId) } },
                        onOpenAbout = vm::openAbout,
                        twoFaEnabled = state.account?.twoFaEnabled,
                        onOpenTwoFa = vm::openTwoFa,
                        onClearCache = vm::clearCache,
                        onRefreshCacheSize = vm::refreshCacheSize,
                        onLogout = vm::logout,
                    )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun ChatsTab(
    chats: List<Chat>,
    myId: Long,
    contacts: List<UserInfo>,
    peers: Map<Long, UserInfo>,
    online: Set<Long>,
    /** Unsent text per chat, previewed instead of the last message. */
    drafts: Map<Long, String>,
    /** "печатает…" per chat where someone is typing right now; shown over the preview. */
    typing: Map<Long, String> = emptyMap(),
    query: String,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onOpenChat: (Chat) -> Unit,
    onOpenUser: (Long) -> Unit,
    /** Locally pinned chat ids, kept at the top of the list. */
    pinned: Set<Long> = emptySet(),
    onTogglePin: (Long) -> Unit = {},
    onToggleMute: (Chat) -> Unit = {},
    showRatePrompt: Boolean = false,
    onRateNow: () -> Unit = {},
    onRateLater: () -> Unit = {},
    onRateNever: () -> Unit = {},
) {
    val launchReview = rememberAppReviewLauncher()
    // Filter the already-loaded chat list by title (= the other party's name for
    // dialogs); the search box that drives [query] lives in the top app bar.
    var filter by remember { mutableStateOf(ChatFilter.ALL) }
    var menuFor by remember { mutableStateOf<Long?>(null) }
    val haptic = LocalHapticFeedback.current
    val visibleChats =
        remember(chats, query, filter, pinned) {
            val q = query.trim()
            chats
                .filter { filter.matches(it) && (q.isBlank() || it.title.contains(q, ignoreCase = true)) }
                .sortedByDescending { it.id in pinned } // stable: recency order kept within each group
        }
    val listState = rememberLazyListState()
    // When a chat jumps to the top (new message, or a deleted dialog revived by an
    // incoming message), a keyed LazyColumn anchors to the previously-visible row,
    // leaving the new top item just above the fold. If the user is already at/near
    // the top, scroll up to reveal it; if they've scrolled down, leave them be.
    val topChatId = visibleChats.firstOrNull()?.id // also follows a freshly pinned chat
    LaunchedEffect(topChatId) {
        if (topChatId != null && listState.firstVisibleItemIndex <= 2) {
            listState.animateScrollToItem(0)
        }
    }
    Column(Modifier.fillMaxSize()) {
        ChatFilterRow(chats, filter) { filter = it }
        PullToRefreshBox(isRefreshing = isRefreshing, onRefresh = onRefresh, modifier = Modifier.weight(1f)) {
            if (visibleChats.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        if (query.isBlank() && filter == ChatFilter.ALL) {
                            "Чатов пока нет (потяните вниз для обновления)"
                        } else {
                            "Ничего не найдено"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            } else {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    if (showRatePrompt && query.isBlank()) {
                        item(key = "rate-prompt") {
                            RatePromptCard(
                                onRate = {
                                    launchReview()
                                    onRateNow()
                                },
                                onLater = onRateLater,
                                onNever = onRateNever,
                            )
                        }
                    }
                    items(visibleChats, key = { it.id }) { chat ->
                        val otherId = if (chat.isDialog) chat.id xor myId else null
                        // Dialogs take their avatar from the contact (or a resolved
                        // non-contact peer); groups carry their own.
                        val avatarUrl =
                            if (chat.isDialog) {
                                otherId?.let { id ->
                                    contacts.firstOrNull { it.id == id }?.avatarUrl ?: peers[id]?.avatarUrl
                                }
                            } else {
                                chat.avatarUrl
                            }
                        Box {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .combinedClickable(
                                        onClick = { onOpenChat(chat) },
                                        onLongClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            menuFor = chat.id
                                        },
                                    ).padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Avatar(
                                    chat.title,
                                    avatarUrl,
                                    CHAT_AVATAR,
                                    onClick = otherId?.let { id -> { onOpenUser(id) } },
                                    online = otherId != null && otherId in online,
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            chat.title,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false),
                                        )
                                        if (chat.muted) {
                                            Spacer(Modifier.width(4.dp))
                                            Icon(
                                                AppIcons.Muted,
                                                contentDescription = "Без звука",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                    }
                                    val draft = drafts[chat.id]?.takeIf { it.isNotBlank() }
                                    val typingHere = typing[chat.id]
                                    if (typingHere != null) {
                                        Text(
                                            typingHere,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.primary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    } else if (draft != null) {
                                        Text(
                                            buildAnnotatedString {
                                                withStyle(SpanStyle(color = MaterialTheme.colorScheme.error)) {
                                                    append("Черновик: ")
                                                }
                                                // Newlines would make the row read oddly on one line.
                                                append(draft.replace('\n', ' ').trim())
                                            },
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    } else {
                                        chat.lastMessageText?.let {
                                            Text(
                                                it,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.width(8.dp))
                                // Trailing column: last-activity time over the unread badge (as the
                                // official list does), so a glance shows both recency and backlog.
                                Column(horizontalAlignment = Alignment.End) {
                                    if (chat.lastEventTime > 0) {
                                        Text(
                                            formatListTime(chat.lastEventTime),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                        )
                                    }
                                    if (chat.unreadCount > 0) {
                                        Spacer(Modifier.height(4.dp))
                                        UnreadBadge(chat.unreadCount, muted = chat.muted)
                                    } else if (chat.id in pinned) {
                                        Spacer(Modifier.height(4.dp))
                                        Icon(
                                            AppIcons.Pin,
                                            contentDescription = "Закреплён",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            }
                            DropdownMenu(expanded = menuFor == chat.id, onDismissRequest = { menuFor = null }) {
                                val isPinned = chat.id in pinned
                                DropdownMenuItem(
                                    text = { Text(if (isPinned) "Открепить" else "Закрепить") },
                                    leadingIcon = { Icon(AppIcons.Pin, contentDescription = null) },
                                    onClick = {
                                        menuFor = null
                                        onTogglePin(chat.id)
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(if (chat.muted) "Включить уведомления" else "Отключить уведомления") },
                                    leadingIcon = { Icon(if (chat.muted) AppIcons.Unmuted else AppIcons.Muted, contentDescription = null) },
                                    onClick = {
                                        menuFor = null
                                        onToggleMute(chat)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Client-side folders over the loaded chat list, like a messenger's chat tabs. */
private enum class ChatFilter(
    val label: String,
    val matches: (Chat) -> Boolean,
) {
    ALL("Все", { true }),
    PERSONAL("Личные", { it.isDialog }),
    GROUPS("Группы", { !it.isDialog && !it.isChannel }),
    CHANNELS("Каналы", { it.isChannel }),
    UNREAD("Непрочитанные", { it.unreadCount > 0 }),
}

/** Folder tabs, messenger-style: accent label and sliding indicator; a badge counts unread chats (muted aside). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatFilterRow(
    chats: List<Chat>,
    selected: ChatFilter,
    onSelect: (ChatFilter) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ChatFilter.entries.forEach { f ->
            val active = f == selected
            val unread = chats.count { f.matches(it) && it.unreadCount > 0 && !it.muted }
            val fill by androidx.compose.animation.animateColorAsState(
                if (active) Color(0xFF3A3A3F) else MaterialTheme.colorScheme.surfaceContainer,
            )
            Box(
                Modifier.weight(1f).height(44.dp).clip(CircleShape).background(fill).clickable { onSelect(f) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    f.label + if (unread > 0) "  " + (if (unread > 99) "99+" else "$unread") else "",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}

private val CHAT_AVATAR = 54.dp

@Composable
private fun ContactsTab(
    contacts: List<UserInfo>,
    online: Set<Long>,
    onOpenUser: (Long) -> Unit,
) {
    if (contacts.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Контактов нет", style = MaterialTheme.typography.bodyMedium)
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(contacts, key = { it.id }) { c ->
            Row(
                Modifier.fillMaxWidth().clickableRow { onOpenUser(c.id) }.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(c.name, c.avatarUrl, 44.dp, online = c.id in online)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(c.name, style = MaterialTheme.typography.titleMedium)
                    c.description?.takeIf { it.isNotBlank() }?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun SettingsTab(
    account: Account?,
    theme: ThemeMode,
    accent: Accent,
    uiScale: Float,
    fontScale: Float,
    onSetAccent: (Accent) -> Unit,
    onSetUiScale: (Float) -> Unit,
    onSetFontScale: (Float) -> Unit,
    demoMode: Boolean,
    privacy: Privacy?,
    onUpdatePrivacy: (Privacy) -> Unit,
    dataCacheBytes: Long,
    imageCacheBytes: Long,
    onSetTheme: (ThemeMode) -> Unit,
    onConfirmWebLogin: (String) -> Unit,
    onOpenProfile: () -> Unit,
    onOpenAbout: () -> Unit,
    onClearCache: () -> Unit,
    onRefreshCacheSize: () -> Unit,
    onLogout: () -> Unit,
    /** Login password (2FA) state for the "Пароль для входа" row; null = unknown yet. */
    twoFaEnabled: Boolean? = null,
    onOpenTwoFa: () -> Unit = {},
) {
    var confirmLogout by remember { mutableStateOf(false) }
    var confirmClearCache by remember { mutableStateOf(false) }
    // The size is read from storage, so refresh it whenever this tab is shown.
    LaunchedEffect(Unit) { onRefreshCacheSize() }
    if (confirmClearCache) {
        AlertDialog(
            onDismissRequest = { confirmClearCache = false },
            title = { Text("Очистить кэш?") },
            text = {
                Text(
                    "Загруженные изображения, сохранённые списки чатов и история сообщений " +
                        "будут удалены с устройства и загружены заново при необходимости. " +
                        "Сами сообщения и черновики не пострадают.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmClearCache = false
                    onClearCache()
                }) { Text("Очистить") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearCache = false }) { Text("Отмена") }
            },
        )
    }
    // QR scanner launcher for authorizing the web/desktop version.
    val scanWebLogin = rememberQrScanLauncher(onConfirmWebLogin)
    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text("Выйти из аккаунта?") },
            text = { Text("Вы выйдете из аккаунта на этом устройстве.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmLogout = false
                    onLogout()
                }) { Text("Выйти") }
            },
            dismissButton = {
                TextButton(onClick = { confirmLogout = false }) { Text("Отмена") }
            },
        )
    }
    val cacheSummary =
        when {
            imageCacheBytes <= 0 && dataCacheBytes <= 0 -> "Кэш пуст"
            imageCacheBytes <= 0 -> "Данные ${formatBytes(dataCacheBytes)}"
            // Split out, because the thumbnails are almost always the bulk of it
            // and a single total made the number look implausibly small.
            else -> "Изображения ${formatBytes(imageCacheBytes)} · данные ${formatBytes(dataCacheBytes)}"
        }
    val settingsScroll = rememberScrollState()
    var pull by remember { mutableStateOf(0f) }
    val pullMax = with(androidx.compose.ui.platform.LocalDensity.current) { 180.dp.toPx() }
    val pullConnection = remember(pullMax) {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            override fun onPreScroll(
                available: androidx.compose.ui.geometry.Offset,
                source: androidx.compose.ui.input.nestedscroll.NestedScrollSource,
            ): androidx.compose.ui.geometry.Offset {
                if (pull > 0f && available.y < 0f) {
                    val d = maxOf(available.y, -pull)
                    pull += d
                    return androidx.compose.ui.geometry.Offset(0f, d)
                }
                return androidx.compose.ui.geometry.Offset.Zero
            }

            override fun onPostScroll(
                consumed: androidx.compose.ui.geometry.Offset,
                available: androidx.compose.ui.geometry.Offset,
                source: androidx.compose.ui.input.nestedscroll.NestedScrollSource,
            ): androidx.compose.ui.geometry.Offset {
                if (available.y > 0f) {
                    pull += minOf(available.y * 0.6f, pullMax - pull)
                    return androidx.compose.ui.geometry.Offset(0f, available.y)
                }
                return androidx.compose.ui.geometry.Offset.Zero
            }

            override suspend fun onPostFling(
                consumed: androidx.compose.ui.unit.Velocity,
                available: androidx.compose.ui.unit.Velocity,
            ): androidx.compose.ui.unit.Velocity {
                if (pull > 0f) {
                    val target = if (pull > pullMax * 0.45f) pullMax else 0f
                    androidx.compose.animation.core.animate(pull, target) { v, _ -> pull = v }
                }
                return androidx.compose.ui.unit.Velocity.Zero
            }
        }
    }
    Column(
        Modifier.fillMaxSize().nestedScroll(pullConnection).verticalScroll(settingsScroll).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        ProfileCover(account, onEdit = onOpenProfile, onQr = if (qrScanSupported && !demoMode) ({ scanWebLogin() }) else null, scroll = { settingsScroll.value }, pull = { pull })
        SettingsCard {
            SettingsRow(AppIcons.Info, tile(0f), "Info", "Авторы, лицензия, исходный код", onClick = onOpenAbout)
        }

        if (!demoMode) {
            SettingsCard("Аккаунт") {
                // Authorize the web/desktop version by scanning its login QR code.
                if (qrScanSupported) {
                    SettingsRow(AppIcons.QrScan, tile(0f), "Войти в веб-версию по QR-коду", onClick = { scanWebLogin() })
                }
                // Security: the login password (2FA), as in the official Settings → Безопасность.
                SettingsRow(
                    AppIcons.Lock,
                    tile(-60f),
                    "Пароль для входа",
                    when (twoFaEnabled) {
                        true -> "Включён"
                        false -> "Отключён"
                        null -> "Дополнительная защита профиля"
                    },
                    onClick = onOpenTwoFa,
                )
            }
        }

        if (!demoMode && privacy != null) {
            SettingsCard {
                var privacyOpen by remember { mutableStateOf(false) }
                Column(Modifier.animateContentSize()) {
                    SettingsRow(
                        AppIcons.HideOnline,
                        tile(-90f),
                        "Конфиденциальность",
                        if (privacyOpen) "Нажмите, чтобы свернуть ▲" else "Нажмите, чтобы открыть ▼",
                        onClick = { privacyOpen = !privacyOpen },
                    )
                    if (privacyOpen) {
                        PrivacyChoiceRow(AppIcons.Search, 0f, "Кто может найти меня по номеру", privacy.searchByPhone) {
                            onUpdatePrivacy(privacy.copy(searchByPhone = it))
                        }
                        PrivacyChoiceRow(AppIcons.Call, 120f, "Кто может мне звонить", privacy.incomingCall) {
                            onUpdatePrivacy(privacy.copy(incomingCall = it))
                        }
                        PrivacyChoiceRow(AppIcons.Contacts, 240f, "Кто может приглашать в чаты", privacy.chatsInvite) {
                            onUpdatePrivacy(privacy.copy(chatsInvite = it))
                        }
                        var ghost by remember { mutableStateOf(com.avenarius.app.net.GhostMode.enabled) }
                        SettingsRow(
                            AppIcons.Read,
                            tile(90f),
                            "Призрак",
                            "Не отправлять «печатает» и отметки о прочтении",
                            checked = ghost,
                            onClick = {
                                ghost = !ghost
                                com.avenarius.app.net.GhostMode.enabled = ghost
                                onUpdatePrivacy(privacy.copy(showReadMarks = !ghost, hideOnline = ghost))
                            },
                        )
                    }
                }
            }
        }

        SettingsCard("Безопасность") {
            var pinSetup by remember { mutableStateOf(false) }
            SettingsRow(
                AppIcons.HideOnline,
                tile(180f),
                "Код-пароль на вход",
                "4 цифры при открытии приложения",
                checked = AppLock.enabled,
                onClick = { if (AppLock.enabled) AppLock.disable() else pinSetup = true },
            )
            if (pinSetup) PinSetupDialog(onClose = { pinSetup = false })
        }

        SettingsCard("Кастомизация") {
            SettingsRow(
                AppIcons.Settings,
                tile(150f),
                "Жидкое стекло",
                "Стеклянные панели, карточки и кнопки",
                checked = com.avenarius.app.ui.GlassPrefs.enabled,
                onClick = { com.avenarius.app.ui.GlassPrefs.set(!com.avenarius.app.ui.GlassPrefs.enabled) },
            )
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Тема", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Column(Modifier.selectableGroup()) {
                    ThemeOption("Системная", ThemeMode.SYSTEM, theme, onSetTheme)
                    ThemeOption("Тёмная", ThemeMode.DARK, theme, onSetTheme)
                    ThemeOption("Светлая", ThemeMode.LIGHT, theme, onSetTheme)
                }
                Text("Цвет акцента", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                AccentPicker(accent, onSetAccent)
                ScaleSlider("Масштаб интерфейса", uiScale, Prefs.UI_SCALE_RANGE, onSetUiScale)
                ScaleSlider("Размер шрифта", fontScale, Prefs.FONT_SCALE_RANGE, onSetFontScale)
            }
        }

        SettingsCard("Данные") {
            SettingsRow(AppIcons.Clean, tile(150f), "Очистить кэш", cacheSummary, onClick = { confirmClearCache = true })
        }

        SettingsCard {
            
            SettingsRow(
                AppIcons.Logout,
                MaterialTheme.colorScheme.error,
                "Выйти из аккаунта",
                danger = true,
                onClick = { confirmLogout = true },
            )
        }
    }
}

/** Settings tile color: the accent with its hue turned, so rows differ yet follow the theme. */
@Composable
private fun tile(turn: Float): Color = MaterialTheme.colorScheme.primary.rotateHue(turn)

/** A rounded settings group with an optional caption above it. */
@Composable
private fun SettingsCard(
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column {
        if (title != null) {
            Text(
                title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 16.dp, bottom = 8.dp),
            )
        }
        Surface(modifier = Modifier.liquidGlass(RoundedCornerShape(28.dp)), shape = RoundedCornerShape(28.dp), color = Color.Transparent) {
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), content = content)
        }
    }
}

/** One tappable settings row: white glyph on a colored tile, title and optional subtitle. */
@Composable
private fun SettingsRow(
    icon: Painter,
    tile: Color,
    title: String,
    subtitle: String? = null,
    danger: Boolean = false,
    /** Non-null renders a trailing switch; the whole row toggles it via [onClick]. */
    checked: Boolean? = null,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickableRow(onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(Color.Transparent), contentAlignment = Alignment.Center) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (checked != null) {
            Spacer(Modifier.width(12.dp))
            Switch(checked = checked, onCheckedChange = null)
        }
    }
}

/** A privacy "who can…" row; tapping opens Все / Мои контакты. */
@Composable
private fun PrivacyChoiceRow(
    icon: Painter,
    turn: Float,
    title: String,
    value: String,
    onChange: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        SettingsRow(icon, tile(turn), title, whoLabel(value), onClick = { open = true })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            listOf(Privacy.ALL, Privacy.CONTACTS).forEach { v ->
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

private fun whoLabel(value: String): String =
    when (value) {
        Privacy.ALL -> "Все"
        Privacy.CONTACTS -> "Мои контакты"
        else -> value
    }

@Composable
private fun ThemeOption(
    label: String,
    mode: ThemeMode,
    current: ThemeMode,
    onSelect: (ThemeMode) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .selectable(selected = mode == current, onClick = { onSelect(mode) }, role = Role.RadioButton)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = mode == current, onClick = null)
        Spacer(Modifier.width(12.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

/** Row of accent swatches; "Системный" (Material You) only where the platform has it. */
@Composable
private fun AccentPicker(
    current: Accent,
    onSelect: (Accent) -> Unit,
) {
    val dark = !isLightTheme()
    val dynamic = dynamicColorScheme(dark)
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Accent.entries.filter { it != Accent.SYSTEM || dynamic != null }.forEach { a ->
            val swatch = if (a == Accent.SYSTEM) dynamic!!.primary else (if (dark) a.dark else a.light).primary
            Box(
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(swatch)
                    .selectable(selected = a == current, onClick = { onSelect(a) }, role = Role.RadioButton)
                    .semantics { contentDescription = a.label },
                contentAlignment = Alignment.Center,
            ) {
                // The selected swatch is the scheme's own primary, so onPrimary contrasts with it.
                if (a == current) Icon(AppIcons.Delivered, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary)
            }
        }
    }
    Text(current.label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** A 10%-step scale slider; applied on release, since rescaling mid-drag moves the slider under the finger. */
@Composable
private fun ScaleSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    var draft by remember(value) { mutableFloatStateOf(value) }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text("${(draft * 100).roundToInt()}%", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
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
private fun formatBytes(bytes: Long): String =
    when {
        bytes < 1024 -> "$bytes Б"
        bytes < 1024 * 1024 -> "${bytes / 1024} КБ"
        else -> {
            val mb = bytes * 10 / (1024 * 1024)
            "${mb / 10},${mb % 10} МБ"
        }
    }

@Composable
private fun UnreadBadge(
    count: Int,
    muted: Boolean = false,
) {
    // Muted chats get a grey badge so they don't compete with the ones that ring.
    val bg = if (muted) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.primary
    val fg = if (muted) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onPrimary
    Box(
        Modifier
            .defaultMinSize(minWidth = 22.dp, minHeight = 22.dp)
            .clip(CircleShape)
            .background(bg)
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (count > 99) "99+" else "$count",
            color = fg,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
        )
    }
}

/**
 * A quiet, dismissable offer to rate the app, shown in the list rather than as a dialog.
 * Same offer for everyone who qualifies (Play policy: no asking whether they like it first,
 * no asking for a particular rating).
 */
@Composable
private fun RatePromptCard(
    onRate: () -> Unit,
    onLater: () -> Unit,
    onNever: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text("Оцените Авенариус", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(4.dp))
        Text(
            "Оценка в Google Play помогает другим людям найти приложение. Это займёт пару секунд.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onNever) { Text("Не показывать") }
            TextButton(onClick = onLater) { Text("Позже") }
            TextButton(onClick = onRate) { Text("Оценить") }
        }
    }
}
