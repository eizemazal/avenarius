package com.avenarius.app.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.avenarius.app.model.Chat
import com.avenarius.app.model.ChatFolder
import com.avenarius.app.model.SearchResult
import com.avenarius.app.model.UserInfo
import com.avenarius.app.model.dialogPeerId
import com.avenarius.app.model.isSavedMessages
import com.avenarius.app.model.matches
import com.avenarius.app.model.previewLabel
import com.avenarius.app.net.MessageHit
import com.avenarius.app.ui.AppIcons
import com.avenarius.app.ui.AppState
import com.avenarius.app.ui.AppViewModel
import com.avenarius.app.ui.PlatformBackHandler
import com.avenarius.app.ui.Tab
import com.avenarius.app.ui.components.AppSheet
import com.avenarius.app.ui.components.Avatar
import com.avenarius.app.ui.components.CircleIconButton
import com.avenarius.app.ui.components.DistrictBadge
import com.avenarius.app.ui.components.PillTextField
import com.avenarius.app.ui.components.SheetAction
import com.avenarius.app.ui.components.fadingEndScroll
import com.avenarius.app.ui.formatListTime
import com.avenarius.app.ui.formatTypingText
import com.avenarius.app.ui.normalizeContactPhone
import com.avenarius.app.ui.rememberAppReviewLauncher
import com.avenarius.app.ui.resolveKnownUserDistricts
import com.avenarius.app.ui.theme.Spacing
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal val CHAT_AVATAR = 54.dp

internal val NAV_BAR = 64.dp
internal val FAB = 56.dp

/** Room the floating bar takes at the bottom of every tab, so the last row scrolls clear of it. */
internal val NAV_SPACE = NAV_BAR + Spacing.m + Spacing.s

/** Extra room on the chats tab, where the compose button sits over the bar. */
internal val FAB_SPACE = FAB + Spacing.m

/** Bottom padding for a tab's scrolling content: the floating bar (and [fab] above it) plus the system nav inset. */
@Composable
internal fun navClearance(fab: Boolean = false): PaddingValues =
    PaddingValues(
        bottom = NAV_SPACE + (if (fab) FAB_SPACE else 0.dp) + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
    )

@Composable
internal fun MainScreen(
    state: AppState,
    vm: AppViewModel,
) {
    MainScreen(rememberUpdatedState(state), vm)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MainScreen(
    stateState: State<AppState>,
    vm: AppViewModel,
) {
    val activeTab by remember(stateState) { derivedStateOf { stateState.value.tab } }
    val notice by remember(stateState) { derivedStateOf { stateState.value.notice } }
    val connecting by remember(stateState) {
        derivedStateOf {
            val s = stateState.value
            if (s.reconnecting) (if (s.syncedOnce) "Переподключение…" else "Подключение…") else null
        }
    }
    val unreadChats by remember(stateState) {
        derivedStateOf { stateState.value.chats.count { it.unreadCount > 0 && !it.muted } }
    }

    // Non-null opens NewChatSheet on that tab (0 = Чат, 1 = Группа, 2 = Канал).
    var newChatTab by remember { mutableStateOf<Int?>(null) }
    var showContactsMenu by remember { mutableStateOf(false) }
    var showAddContact by remember { mutableStateOf(false) }
    var showSearchByPhone by remember { mutableStateOf(false) }
    var showInviteLink by remember { mutableStateOf(false) }
    // The folder editor, from a chip's long press or Settings → Папки; a blank id = a new folder.
    var editingFolder by remember { mutableStateOf<ChatFolder?>(null) }
    editingFolder?.let { folder ->
        val s = stateState.value
        val live = s.folders.firstOrNull { it.id == folder.id } ?: folder
        val myId = s.account?.userId ?: -1L
        val folderContactAvatars =
            remember(s.contactsList) {
                buildMap<Long, String?> {
                    for (contact in s.contactsList) {
                        if (contact.id !in this) put(contact.id, contact.avatarUrl)
                    }
                }
            }
        FolderEditorSheet(
            folder = live,
            chats = s.chats,
            avatarOf = { chatAvatar(it, myId, s.groupMembers, folderContactAvatars::get) },
            onSave = { title, ids ->
                editingFolder = null
                if (live.id.isEmpty()) vm.createFolder(title, ids) else vm.saveFolder(live.copy(title = title, include = ids))
            },
            onDelete =
                {
                    editingFolder = null
                    vm.deleteFolder(live.id)
                }.takeIf { live.id.isNotEmpty() },
            onDismiss = { editingFolder = null },
        )
    }
    // Search: a header icon expands an inline field; the query filters the loaded chats
    // and, past two characters, also asks the server for people and public chats.
    var searchActive by remember { mutableStateOf(false) }
    var chatQuery by remember { mutableStateOf("") }
    val searching = searchActive && activeTab == Tab.CHATS
    LaunchedEffect(chatQuery, searching) {
        if (searching && chatQuery.trim().length >= 2) {
            delay(350) // let typing settle before hitting the network
            vm.searchUsers(chatQuery)
            vm.searchAllMessages(chatQuery)
        } else if (newChatTab == null) {
            vm.clearSearch()
        }
    }
    val closeSearch = {
        searchActive = false
        chatQuery = ""
    }
    PlatformBackHandler(enabled = searching, onBack = closeSearch)
    // Transient feedback (e.g. QR web-login result). Guarded so idle frames allocate no coroutine.
    val snackbarHostState = remember { SnackbarHostState() }
    val pendingNotice = notice
    if (pendingNotice != null) {
        LaunchedEffect(pendingNotice) {
            snackbarHostState.showSnackbar(pendingNotice)
            vm.clearNotice()
        }
    }
    if (showContactsMenu) {
        ContactsActionsSheet(
            onAddContact = {
                showContactsMenu = false
                showAddContact = true
            },
            onCreateGroup = {
                showContactsMenu = false
                newChatTab = 1
            },
            onCreateChannel = {
                showContactsMenu = false
                newChatTab = 2
            },
            onCreateGroupCall = {
                showContactsMenu = false
                vm.showNotice("Групповые звонки пока не поддерживаются")
            },
            onSearchByPhone = {
                showContactsMenu = false
                showSearchByPhone = true
            },
            onInviteViaLink = {
                showContactsMenu = false
                vm.ensureAccountLink()
                showInviteLink = true
            },
            onDismiss = { showContactsMenu = false },
        )
    }
    if (showAddContact) {
        AddContactDialog(
            onAdd = { phone, firstName, lastName ->
                showAddContact = false
                vm.addContactByPhone(phone, firstName, lastName)
            },
            onDismiss = { showAddContact = false },
        )
    }
    if (showSearchByPhone) {
        SearchByPhoneDialog(
            onSearch = { phone ->
                showSearchByPhone = false
                vm.startChatByPhone(phone)
            },
            onDismiss = { showSearchByPhone = false },
        )
    }
    if (showInviteLink) {
        val accountLink by remember(stateState) { derivedStateOf { stateState.value.account?.link } }
        InviteViaLinkSheet(
            accountLink = accountLink,
            onCopyNotice = { vm.showNotice("Ссылка скопирована") },
            onDismiss = { showInviteLink = false },
        )
    }
    newChatTab?.let { initialTab ->
        val searchResults by remember(stateState) { derivedStateOf { stateState.value.searchResults } }
        val isSearching by remember(stateState) { derivedStateOf { stateState.value.searching } }
        val contactsList by remember(stateState) { derivedStateOf { stateState.value.contactsList } }
        val myId by remember(stateState) { derivedStateOf { stateState.value.account?.userId ?: -1L } }
        val spreadsheet by remember(stateState) { derivedStateOf { stateState.value.spreadsheet } }
        val groupMembers by remember(stateState) { derivedStateOf { stateState.value.groupMembers } }
        val groupMemberList by remember(stateState) { derivedStateOf { stateState.value.groupMemberList } }
        val viewingUser by remember(stateState) { derivedStateOf { stateState.value.viewingUser } }
        val userDistricts =
            remember(spreadsheet, myId, contactsList, groupMembers, groupMemberList, viewingUser) {
                resolveKnownUserDistricts(spreadsheet, myId, contactsList, groupMembers, groupMemberList, viewingUser)
            }
        NewChatSheet(
            initialTab = initialTab,
            searchResults = searchResults,
            searching = isSearching,
            contacts = contactsList,
            myId = myId,
            onSearch = vm::searchUsers,
            onPickResult = { r ->
                newChatTab = null
                vm.clearSearch()
                // Address-book entries have no chat yet — open by phone lookup.
                val phone = r.phone
                if (phone != null) vm.startChatByPhone(phone) else vm.openSearchResult(r)
            },
            onLoadDeviceContacts = vm::setDeviceContacts,
            onPhone = { phone ->
                newChatTab = null
                vm.clearSearch()
                vm.startChatByPhone(phone)
            },
            onCreateGroup = { name, memberIds, phones, avatar ->
                newChatTab = null
                vm.clearSearch()
                vm.createGroup(name, memberIds, phones, avatar)
            },
            onCreateChannel = { name, description, avatar ->
                newChatTab = null
                vm.clearSearch()
                vm.createChannel(name, description, avatar)
            },
            onDismiss = {
                newChatTab = null
                vm.clearSearch()
            },
            userDistricts = userDistricts,
        )
    }
    val cs = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize().background(cs.background)) {
        // Settings scrolls under the status bar (it pads its own content); the other tabs sit below it.
        Column(Modifier.fillMaxSize().then(if (activeTab == Tab.SETTINGS) Modifier else Modifier.statusBarsPadding())) {
            if (activeTab == Tab.CHATS) {
                MainHeader(
                    // The connection state lives in the search pill instead of a strip pushing the UI down.
                    connecting = connecting,
                    searchActive = searching,
                    query = chatQuery,
                    onQuery = { chatQuery = it },
                    onOpenSearch = { searchActive = true },
                    onCloseSearch = closeSearch,
                )
            } else if (activeTab == Tab.CONTACTS) {
                AnimatedVisibility(connecting != null, Modifier.align(Alignment.CenterHorizontally)) {
                    ConnectingLabel(connecting ?: "", Modifier.padding(vertical = Spacing.s))
                }
            }
            AnimatedContent(
                targetState = activeTab,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                modifier = Modifier.weight(1f),
                label = "tab",
            ) { tab ->
                when (tab) {
                    Tab.CHATS ->
                        MainChatsTabHost(
                            stateState = stateState,
                            vm = vm,
                            searching = searching,
                            chatQuery = chatQuery,
                            closeSearch = closeSearch,
                            onEditFolder = { editingFolder = it },
                        )
                    Tab.CONTACTS ->
                        MainContactsTabHost(
                            stateState = stateState,
                            vm = vm,
                        )
                    Tab.SETTINGS ->
                        MainSettingsTabHost(
                            stateState = stateState,
                            vm = vm,
                            onEditFolder = { editingFolder = it },
                        )
                }
            }
        }
        if (activeTab == Tab.SETTINGS) {
            // Over the settings, which run under the status bar: a small pill instead of a strip pushing them down.
            AnimatedVisibility(connecting != null, Modifier.align(Alignment.TopCenter).statusBarsPadding()) {
                ConnectingLabel(
                    connecting ?: "",
                    Modifier
                        .padding(top = Spacing.s)
                        .clip(CircleShape)
                        .background(cs.surfaceContainerHigh)
                        .padding(horizontal = Spacing.m, vertical = Spacing.xs),
                )
            }
        }
        FloatingNav(
            tab = activeTab,
            unreadChats = unreadChats,
            onSelect = vm::selectTab,
            onCompose = { newChatTab = 0 },
            onContactsAction = { showContactsMenu = true },
            modifier = Modifier.align(Alignment.BottomCenter),
        )
        SnackbarHost(
            snackbarHostState,
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = NAV_SPACE + if (activeTab == Tab.CHATS || activeTab == Tab.CONTACTS) FAB_SPACE else 0.dp),
        )
    }
}

@Composable
private fun MainChatsTabHost(
    stateState: State<AppState>,
    vm: AppViewModel,
    searching: Boolean,
    chatQuery: String,
    closeSearch: () -> Unit,
    onEditFolder: (ChatFolder) -> Unit,
) {
    val chats by remember(stateState) { derivedStateOf { stateState.value.chats } }
    val myId by remember(stateState) { derivedStateOf { stateState.value.account?.userId ?: -1L } }
    val contactsList by remember(stateState) { derivedStateOf { stateState.value.contactsList } }
    val peers by remember(stateState) { derivedStateOf { stateState.value.groupMembers } }
    val online by remember(stateState) { derivedStateOf { stateState.value.onlineUsers } }
    val drafts by remember(stateState) { derivedStateOf { stateState.value.drafts } }
    val rawTyping by remember(stateState) { derivedStateOf { stateState.value.typing } }
    val contactsMap by remember(stateState) { derivedStateOf { stateState.value.contacts } }
    val typingMap =
        remember(rawTyping, chats, contactsMap) {
            if (rawTyping.isEmpty()) {
                emptyMap()
            } else {
                buildMap<Long, String> {
                    rawTyping.forEach { (id, chatTyping) ->
                        val isDialog = chats.firstOrNull { it.id == id }?.isDialog ?: true
                        formatTypingText(chatTyping, isDialog, contactsMap)?.let { put(id, it) }
                    }
                }
            }
        }
    val searchResults by remember(stateState, searching) {
        derivedStateOf { if (searching) stateState.value.searchResults else emptyList() }
    }
    val searchingRemote by remember(stateState, searching) {
        derivedStateOf { searching && stateState.value.searching }
    }
    val messageHits by remember(stateState, searching) {
        derivedStateOf { if (searching) stateState.value.messageHits else emptyList() }
    }
    val hasMoreSearch by remember(stateState, searching) {
        derivedStateOf { searching && stateState.value.searchMarker != null }
    }
    val isRefreshing by remember(stateState) { derivedStateOf { stateState.value.refreshing } }
    val folders by remember(stateState) { derivedStateOf { stateState.value.folders } }
    val folderOrder by remember(stateState) { derivedStateOf { stateState.value.folderOrder } }
    val showRatePrompt by remember(stateState) {
        derivedStateOf { stateState.value.showRatePrompt && stateState.value.call == null }
    }
    val spreadsheet by remember(stateState) { derivedStateOf { stateState.value.spreadsheet } }
    val groupMemberList by remember(stateState) { derivedStateOf { stateState.value.groupMemberList } }
    val viewingUser by remember(stateState) { derivedStateOf { stateState.value.viewingUser } }
    val userDistricts =
        remember(spreadsheet, myId, contactsList, peers, groupMemberList, viewingUser) {
            resolveKnownUserDistricts(spreadsheet, myId, contactsList, peers, groupMemberList, viewingUser)
        }
    ChatsTab(
        chats = chats,
        myId = myId,
        contacts = contactsList,
        peers = peers,
        online = online,
        drafts = drafts,
        typing = typingMap,
        query = if (searching) chatQuery else "",
        searchResults = searchResults,
        searchingRemote = searchingRemote,
        messageHits = messageHits,
        onOpenHit = { hit ->
            closeSearch()
            vm.openMessageHit(hit)
        },
        onShowMore = vm::searchMore.takeIf { hasMoreSearch },
        onOpenResult = { r ->
            closeSearch()
            val phone = r.phone
            if (phone != null) vm.startChatByPhone(phone) else vm.openSearchResult(r)
        },
        isRefreshing = isRefreshing,
        onRefresh = vm::refresh,
        onOpenChat = vm::openChat,
        onOpenUser = vm::openUser,
        onOpenGroup = vm::openGroup,
        onTogglePin = vm::togglePin,
        onToggleMute = vm::toggleMute,
        onMarkUnread = vm::markUnread,
        folders = folders,
        folderOrder = folderOrder,
        onEditFolder = onEditFolder,
        onDeleteFolder = vm::deleteFolder,
        onToggleFolderChat = vm::toggleChatInFolder,
        showRatePrompt = showRatePrompt,
        onRateNow = vm::rateNow,
        onRateLater = vm::rateLater,
        onRateNever = vm::rateNever,
        userDistricts = userDistricts,
    )
}

@Composable
private fun MainContactsTabHost(
    stateState: State<AppState>,
    vm: AppViewModel,
) {
    val contactsList by remember(stateState) { derivedStateOf { stateState.value.contactsList } }
    val onlineUsers by remember(stateState) { derivedStateOf { stateState.value.onlineUsers } }
    val presence by remember(stateState) { derivedStateOf { stateState.value.presence } }
    val myId by remember(stateState) { derivedStateOf { stateState.value.account?.userId ?: -1L } }
    val spreadsheet by remember(stateState) { derivedStateOf { stateState.value.spreadsheet } }
    val groupMembers by remember(stateState) { derivedStateOf { stateState.value.groupMembers } }
    val groupMemberList by remember(stateState) { derivedStateOf { stateState.value.groupMemberList } }
    val viewingUser by remember(stateState) { derivedStateOf { stateState.value.viewingUser } }
    val userDistricts =
        remember(spreadsheet, myId, contactsList, groupMembers, groupMemberList, viewingUser) {
            resolveKnownUserDistricts(spreadsheet, myId, contactsList, groupMembers, groupMemberList, viewingUser)
        }
    ContactsTab(contactsList, onlineUsers, presence, vm::openUser, userDistricts = userDistricts)
}

@Composable
private fun MainSettingsTabHost(
    stateState: State<AppState>,
    vm: AppViewModel,
    onEditFolder: (ChatFolder) -> Unit,
) {
    val account by remember(stateState) { derivedStateOf { stateState.value.account } }
    val theme by remember(stateState) { derivedStateOf { stateState.value.theme } }
    val accent by remember(stateState) { derivedStateOf { stateState.value.accent } }
    val uiScale by remember(stateState) { derivedStateOf { stateState.value.uiScale } }
    val fontScale by remember(stateState) { derivedStateOf { stateState.value.fontScale } }
    val wallpaper by remember(stateState) { derivedStateOf { stateState.value.wallpaper } }
    val demoMode by remember(stateState) { derivedStateOf { stateState.value.demoMode } }
    val privacy by remember(stateState) { derivedStateOf { stateState.value.privacy } }
    val dataCacheBytes by remember(stateState) { derivedStateOf { stateState.value.dataCacheBytes } }
    val imageCacheBytes by remember(stateState) { derivedStateOf { stateState.value.imageCacheBytes } }
    val sendOnEnter by remember(stateState) { derivedStateOf { stateState.value.sendOnEnter } }
    val quickReaction by remember(stateState) { derivedStateOf { stateState.value.quickReaction } }
    val reactionsMenu by remember(stateState) { derivedStateOf { stateState.value.reactionsMenu } }
    val sessions by remember(stateState) { derivedStateOf { stateState.value.sessions } }
    val blockedUsers by remember(stateState) { derivedStateOf { stateState.value.blockedUsers } }
    val folders by remember(stateState) { derivedStateOf { stateState.value.folders } }
    val spreadsheetUrl by remember(stateState) { derivedStateOf { stateState.value.spreadsheetUrl } }
    val spreadsheet by remember(stateState) { derivedStateOf { stateState.value.spreadsheet } }
    val spreadsheetLoading by remember(stateState) { derivedStateOf { stateState.value.spreadsheetLoading } }
    val spreadsheetError by remember(stateState) { derivedStateOf { stateState.value.spreadsheetError } }
    val spreadsheetNeedsAuth by remember(stateState) { derivedStateOf { stateState.value.spreadsheetNeedsAuth } }
    val spreadsheetContactImport by remember(stateState) { derivedStateOf { stateState.value.spreadsheetContactImport } }
    val contactsList by remember(stateState) { derivedStateOf { stateState.value.contactsList } }
    val existingContactPhones =
        remember(contactsList) {
            contactsList
                .mapNotNullTo(HashSet()) { c ->
                    if (!c.notContact) c.phone?.let(::normalizeContactPhone)?.takeIf { it.isNotEmpty() } else null
                }
        }
    val reactionChoices =
        remember(reactionsMenu) {
            reactionsMenu.ifEmpty { listOf("❤️", "👍", "🤣", "😱", "🥰", "🔥", "😢") }.take(8)
        }
    SettingsTab(
        account = account,
        theme = theme,
        accent = accent,
        uiScale = uiScale,
        fontScale = fontScale,
        onSetAccent = vm::setAccent,
        onSetUiScale = vm::setUiScale,
        onSetFontScale = vm::setFontScale,
        wallpaper = wallpaper,
        onSetWallpaper = vm::setWallpaper,
        demoMode = demoMode,
        privacy = privacy,
        onUpdatePrivacy = vm::updatePrivacy,
        dataCacheBytes = dataCacheBytes,
        imageCacheBytes = imageCacheBytes,
        onSetTheme = vm::setTheme,
        onConfirmWebLogin = vm::confirmWebLogin,
        onOpenProfile = { account?.let { vm.openUser(it.userId) } },
        onEditProfile = vm::openEditProfile,
        onOpenSaved = vm::openSavedMessages,
        onOpenAbout = vm::openAbout,
        twoFaEnabled = account?.twoFaEnabled,
        onOpenTwoFa = vm::openTwoFa,
        onClearCache = vm::clearCache,
        onRefreshCacheSize = vm::refreshCacheSize,
        onLogout = vm::logout,
        sendOnEnter = sendOnEnter,
        onSetSendOnEnter = vm::setSendOnEnter,
        quickReaction = quickReaction,
        onSetQuickReaction = vm::setQuickReaction,
        reactionChoices = reactionChoices,
        sessions = sessions,
        onLoadSessions = vm::loadSessions,
        onCloseOthers = vm::closeOtherSessions,
        blockedUsers = blockedUsers,
        onLoadBlocked = vm::loadBlockedUsers,
        onUnblock = { vm.setBlocked(it, false) },
        folders = folders,
        onMoveFolder = vm::moveFolder,
        onEditFolder = onEditFolder,
        spreadsheetUrl = spreadsheetUrl,
        spreadsheet = spreadsheet,
        spreadsheetLoading = spreadsheetLoading,
        spreadsheetError = spreadsheetError,
        spreadsheetNeedsAuth = spreadsheetNeedsAuth,
        onSaveSpreadsheetUrl = vm::setSpreadsheetUrl,
        onRefreshSpreadsheet = { vm.refreshSpreadsheet(silent = false) },
        onImportSpreadsheetFile = vm::importSpreadsheetFile,
        onStartChatByPhone = vm::startChatByPhone,
        onAddContactByPhone = vm::addContactByPhone,
        existingContactPhones = existingContactPhones,
        spreadsheetContactImport = spreadsheetContactImport,
        onImportSheetContacts = vm::importContactsFromSpreadsheet,
        onCancelSpreadsheetContactImport = vm::cancelSpreadsheetContactImport,
    )
}

/** A small spinner with the connection state, for wherever it has to show. */
@Composable
private fun ConnectingLabel(
    text: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = cs.onSurfaceVariant)
        Spacer(Modifier.width(Spacing.s))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, maxLines = 1)
    }
}

/** The chats tab's top: a search pill (showing the connection state while offline) that turns into a search field. */
@Composable
private fun MainHeader(
    connecting: String?,
    searchActive: Boolean,
    query: String,
    onQuery: (String) -> Unit,
    onOpenSearch: () -> Unit,
    onCloseSearch: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (searchActive) {
            val focusRequester = remember { FocusRequester() }
            LaunchedEffect(Unit) { focusRequester.requestFocus() }
            CircleIconButton(AppIcons.Back, "Закрыть поиск", onCloseSearch, size = 48.dp)
            Spacer(Modifier.width(Spacing.s))
            PillTextField(query, onQuery, "Поиск", Modifier.weight(1f), focusRequester = focusRequester)
        } else {
            Row(
                Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(CircleShape)
                    .background(cs.surfaceContainer)
                    .clickable(onClickLabel = "Поиск", onClick = onOpenSearch)
                    .padding(horizontal = Spacing.l),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (connecting != null) {
                    ConnectingLabel(connecting)
                } else {
                    Icon(AppIcons.Search, contentDescription = null, tint = cs.onSurfaceVariant, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(Spacing.m))
                    Text("Поиск", style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant, maxLines = 1)
                }
            }
        }
    }
}

/** The floating tab pill, centered, with the primary action button floating above its end on Chats and Contacts. */
@Composable
private fun FloatingNav(
    tab: Tab,
    unreadChats: Int,
    onSelect: (Tab) -> Unit,
    onCompose: () -> Unit,
    onContactsAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val hasFab = tab == Tab.CHATS || tab == Tab.CONTACTS
    Column(
        modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = Spacing.l)
            .padding(bottom = Spacing.m),
        verticalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        val fabState = animateFloatAsState(if (hasFab) 1f else 0f, label = "fab")
        val showFab by remember(fabState) { derivedStateOf { fabState.value > 0f } }
        // The slot keeps its size on every tab (only the button fades), so the bar never moves.
        Box(Modifier.align(Alignment.End).size(FAB)) {
            if (showFab) {
                val isContacts = tab == Tab.CONTACTS
                Box(
                    Modifier
                        .matchParentSize()
                        .graphicsLayer {
                            val v = fabState.value
                            alpha = v
                            scaleX = v
                            scaleY = v
                            shadowElevation = Spacing.xs.toPx() * v
                            shape = CircleShape
                            clip = true
                        }.background(cs.primary)
                        .clickable(
                            enabled = hasFab,
                            onClick = if (isContacts) onContactsAction else onCompose,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (isContacts) AppIcons.Add else AppIcons.Edit,
                        contentDescription = if (isContacts) "Действия с контактами" else "Новый чат",
                        tint = cs.onPrimary,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }
        Surface(
            shape = CircleShape,
            color = cs.surfaceContainer,
            shadowElevation = Spacing.xs,
            modifier = Modifier.align(Alignment.CenterHorizontally).height(NAV_BAR),
        ) {
            Row(Modifier.padding(Spacing.xs).selectableGroup()) {
                NavItem(AppIcons.Chats, AppIcons.ChatsSelected, "Чаты", tab == Tab.CHATS, unreadChats) { onSelect(Tab.CHATS) }
                NavItem(AppIcons.Contacts, AppIcons.ContactsSelected, "Контакты", tab == Tab.CONTACTS) { onSelect(Tab.CONTACTS) }
                NavItem(AppIcons.Settings, AppIcons.SettingsSelected, "Настройки", tab == Tab.SETTINGS) { onSelect(Tab.SETTINGS) }
            }
        }
    }
}

@Composable
private fun NavItem(
    icon: Painter,
    selectedIcon: Painter,
    label: String,
    selected: Boolean,
    badge: Int = 0,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val bgState = animateColorAsState(if (selected) cs.primary.copy(alpha = 0.16f) else Color.Transparent, label = "navBg")
    val fgState = animateColorAsState(if (selected) cs.primary else cs.onSurfaceVariant, label = "navFg")
    val activeIcon = if (selected) selectedIcon else icon
    Column(
        Modifier
            .widthIn(min = 88.dp)
            .fillMaxHeight()
            .clip(CircleShape)
            .drawBehind { drawRect(bgState.value) }
            .selectable(selected = selected, onClick = onClick, role = Role.Tab)
            .padding(horizontal = Spacing.m),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box {
            Spacer(
                Modifier.size(24.dp).drawBehind {
                    with(activeIcon) {
                        draw(size, colorFilter = ColorFilter.tint(fgState.value))
                    }
                },
            )
            if (badge > 0) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(start = Spacing.l)
                        .defaultMinSize(minWidth = 16.dp, minHeight = 16.dp)
                        .background(cs.error, CircleShape)
                        .padding(horizontal = Spacing.xs),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(if (badge > 99) "99+" else "$badge", style = MaterialTheme.typography.labelSmall, color = cs.onError, maxLines = 1)
                }
            }
        }
        BasicText(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = { fgState.value },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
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
    /** People and public chats found beyond the loaded list, for the active search. */
    searchResults: List<SearchResult> = emptyList(),
    searchingRemote: Boolean = false,
    /** «СООБЩЕНИЯ»: messages found across the chats, one per chat. */
    messageHits: List<MessageHit> = emptyList(),
    onOpenHit: (MessageHit) -> Unit = {},
    /** «Показать больше» under the public results; null when there are no more. */
    onShowMore: (() -> Unit)? = null,
    onOpenResult: (SearchResult) -> Unit = {},
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onOpenChat: (Chat) -> Unit,
    onOpenUser: (Long) -> Unit,
    onOpenGroup: (Chat) -> Unit = {},
    onTogglePin: (Long) -> Unit = {},
    onToggleMute: (Chat) -> Unit = {},
    onMarkUnread: (Chat) -> Unit = {},
    /** Server folders («Все» included); empty keeps the built-in chips. */
    folders: List<ChatFolder> = emptyList(),
    /** The server's folder order, system folders sent as an id alone included. */
    folderOrder: List<String> = emptyList(),
    onEditFolder: (ChatFolder) -> Unit = {},
    onDeleteFolder: (String) -> Unit = {},
    onToggleFolderChat: (folderId: String, chatId: Long) -> Unit = { _, _ -> },
    showRatePrompt: Boolean = false,
    onRateNow: () -> Unit = {},
    onRateLater: () -> Unit = {},
    onRateNever: () -> Unit = {},
    userDistricts: Map<Long, String> = emptyMap(),
) {
    val launchReview = rememberAppReviewLauncher()
    var filterKey by remember { mutableStateOf(ChatFilter.ALL.name) }
    val chips = remember(folders, folderOrder, myId) { chatChips(folders, folderOrder, myId) }
    // A folder deleted while open falls back to «Все».
    val filter = chips.firstOrNull { it.key == filterKey } ?: chips.first()
    var menuFor by remember { mutableStateOf<Chat?>(null) }
    var folderMenu by remember { mutableStateOf<ChatFolder?>(null) }
    var folderPickFor by remember { mutableStateOf<Chat?>(null) }
    val haptic = LocalHapticFeedback.current
    val contactAvatars =
        remember(contacts) {
            buildMap<Long, String?> {
                for (contact in contacts) {
                    if (contact.id !in this) put(contact.id, contact.avatarUrl)
                }
            }
        }
    val q = query.trim()
    folderMenu?.let { folder ->
        FolderActionsSheet(
            folder = folder,
            onDismiss = { folderMenu = null },
            onEdit = {
                folderMenu = null
                onEditFolder(folder)
            },
            onDelete = {
                folderMenu = null
                onDeleteFolder(folder.id)
            },
        )
    }
    folderPickFor?.let { chat ->
        FolderPickSheet(chat, folders.filterNot { it.isAll }, onToggle = { onToggleFolderChat(it.id, chat.id) }) { folderPickFor = null }
    }
    val chatsById = remember(chats) { chats.associateBy { it.id } }
    val visibleChats =
        remember(chats, q, filter, myId, userDistricts) {
            chats
                // A search looks through every chat, whatever folder was open.
                .filter { chat ->
                    if (q.isBlank()) {
                        filter.matches(chat)
                    } else {
                        chat.title.contains(q, ignoreCase = true) ||
                            chat.dialogPeerId(myId)?.let { peerId ->
                                userDistricts[peerId]?.contains(q, ignoreCase = true) == true
                            } == true
                    }
                }
                // Pinned first, the latest pin on top; stable, so the rest keep their recency order.
                .sortedByDescending { it.favIndex }
        }
    val visibleChatIds = remember(visibleChats) { visibleChats.mapTo(HashSet(visibleChats.size)) { it.id } }
    val extraResults = remember(searchResults, visibleChatIds) { searchResults.filter { r -> r.chatId !in visibleChatIds } }
    val names =
        remember(contacts, peers) {
            if (peers.isEmpty()) {
                contacts.associate { it.id to it.name }
            } else {
                peers.mapValues { it.value.name } + contacts.associate { it.id to it.name }
            }
        }
    val listState = rememberLazyListState()
    val ptrState = rememberPullToRefreshState()
    val refreshingNow by rememberUpdatedState(isRefreshing)
    val scope = rememberCoroutineScope()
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
    menuFor?.let { chat ->
        // The live copy, so the sheet's labels follow a mute/pin made from it.
        val live = chatsById[chat.id] ?: chat
        ChatActionsSheet(
            chat = live,
            avatarUrl = chatAvatar(live, myId, peers, contactAvatars::get),
            isPinned = live.favIndex > 0,
            onDismiss = { menuFor = null },
            onTogglePin = {
                menuFor = null
                onTogglePin(live.id)
            },
            onToggleMute = {
                menuFor = null
                onToggleMute(live)
            },
            onMarkUnread =
                {
                    menuFor = null
                    onMarkUnread(live)
                }.takeIf { live.unreadCount == 0 && !live.isSavedMessages },
            onOpenInfo = {
                menuFor = null
                live.dialogPeerId(myId)?.let(onOpenUser) ?: onOpenGroup(live)
            },
            onAddToFolder =
                {
                    menuFor = null
                    folderPickFor = live
                }.takeIf { folders.any { !it.isAll } },
        )
    }
    Column(Modifier.fillMaxSize()) {
        if (q.isBlank()) {
            ChatFilterRow(chats, chips, filter, onSelect = { filterKey = it.key }) { chip ->
                chip.folder?.let {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    folderMenu = it
                }
            }
        }
        // Clipped, so the indicator slides out from under the chips instead of drawing over them.
        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = {
                onRefresh()
                // The box only hides on a change of isRefreshing; a refresh that ends before a frame
                // sees it (demo, no session) never produces one, so wait for the end and hide it here.
                scope.launch {
                    withFrameNanos { }
                    snapshotFlow { refreshingNow }.first { !it }
                    ptrState.animateToHidden()
                }
            },
            state = ptrState,
            modifier = Modifier.weight(1f).clipToBounds(),
        ) {
            if (visibleChats.isEmpty() && extraResults.isEmpty() && messageHits.isEmpty() && !searchingRemote) {
                EmptyState(
                    if (q.isBlank() && filter.key == ChatFilter.ALL.name) AppIcons.Chats else AppIcons.Search,
                    if (q.isBlank() && filter.key == ChatFilter.ALL.name) "Чатов пока нет" else "Ничего не найдено",
                    if (q.isBlank() && filter.key == ChatFilter.ALL.name) "Потяните вниз, чтобы обновить, или начните новый чат" else null,
                )
            } else {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = navClearance(fab = true)) {
                    if (showRatePrompt && q.isBlank()) {
                        item(key = "rate-prompt", contentType = "rate-prompt") {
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
                    items(visibleChats, key = { it.id }, contentType = { "chat" }) { chat ->
                        val otherId = chat.dialogPeerId(myId)
                        ChatRow(
                            chat = chat,
                            avatarUrl = chatAvatar(chat, myId, peers, contactAvatars::get),
                            online = otherId != null && otherId in online,
                            district = if (!chat.isSavedMessages && otherId != null) userDistricts[otherId] else null,
                            draft = drafts[chat.id]?.takeIf { it.isNotBlank() },
                            typing = typing[chat.id],
                            isPinned = chat.favIndex > 0,
                            prefix =
                                when {
                                    chat.isDialog || chat.isChannel || chat.lastSenderId == 0L -> null
                                    chat.lastSenderId == myId -> "Вы"
                                    else -> names[chat.lastSenderId]?.substringBefore(' ')
                                },
                            tick =
                                if (chat.lastSenderId == myId && !chat.isChannel && !chat.isSavedMessages && chat.lastMessageTime > 0) {
                                    chat.otherReadMark >= chat.lastMessageTime
                                } else {
                                    null
                                },
                            onAvatarClick = otherId?.takeIf { it != 0L }?.let { id -> { onOpenUser(id) } },
                            modifier =
                                Modifier.animateItem().combinedClickable(
                                    onClick = { onOpenChat(chat) },
                                    onLongClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        menuFor = chat
                                    },
                                ),
                        )
                    }
                    if (extraResults.isNotEmpty() || searchingRemote) {
                        item(key = "global-header", contentType = "header") {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                ListSectionHeader("Глобальный поиск")
                                if (searchingRemote) {
                                    CircularProgressIndicator(Modifier.padding(top = Spacing.s).size(12.dp), strokeWidth = 1.5.dp)
                                }
                            }
                        }
                        items(extraResults, key = { "r${it.chatId}" }, contentType = { "search-result" }) { r ->
                            PersonRow(r.title, r.avatarUrl, r.subtitle, Modifier.clickable { onOpenResult(r) })
                        }
                        if (onShowMore != null) {
                            item(key = "global-more", contentType = "show-more") {
                                Text(
                                    "Показать больше",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .clickable(
                                                onClick = onShowMore,
                                            ).padding(horizontal = Spacing.l, vertical = Spacing.m),
                                )
                            }
                        }
                    }
                    if (messageHits.isNotEmpty()) {
                        item(key = "messages-header", contentType = "header") { ListSectionHeader("Сообщения") }
                        items(messageHits, key = { "h${it.message.chatId}:${it.message.id}" }, contentType = { "message-hit" }) { hit ->
                            val chat = chatsById[hit.message.chatId] ?: hit.chat
                            Row(
                                Modifier.fillMaxWidth().clickable { onOpenHit(hit) }.padding(horizontal = Spacing.l, vertical = Spacing.s),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                val title = chat?.title ?: "Чат"
                                ChatAvatar(
                                    isSavedMessages = chat?.isSavedMessages == true,
                                    title = title,
                                    avatarUrl = chat?.let { chatAvatar(it, myId, peers, contactAvatars::get) },
                                    size = CHAT_AVATAR,
                                )
                                Spacer(Modifier.width(Spacing.m))
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            title,
                                            style = MaterialTheme.typography.titleMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Spacer(Modifier.width(Spacing.s))
                                        val hitTimeLabel = remember(hit.message.time) { formatListTime(hit.message.time) }
                                        Text(
                                            hitTimeLabel,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                        )
                                    }
                                    Spacer(Modifier.height(Spacing.xs))
                                    val hitPreview = remember(hit.message) { hit.message.previewLabel().replace('\n', ' ') }
                                    Text(
                                        hitPreview,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A section caption in a list: search sections, contact letters. */
@Composable
internal fun ListSectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        maxLines = 1,
        modifier = Modifier.padding(start = Spacing.l, end = Spacing.s, top = Spacing.m, bottom = Spacing.xs),
    )
}

/** Dialogs take their avatar from the contact (or a resolved non-contact peer); groups carry their own. */
internal fun chatAvatar(
    chat: Chat,
    myId: Long,
    contacts: List<UserInfo>,
    peers: Map<Long, UserInfo>,
): String? = chatAvatar(chat, myId, peers) { id -> contacts.firstOrNull { it.id == id }?.avatarUrl }

internal inline fun chatAvatar(
    chat: Chat,
    myId: Long,
    peers: Map<Long, UserInfo> = emptyMap(),
    contactAvatar: (Long) -> String?,
): String? =
    if (chat.isDialog) {
        val id = chat.dialogPeerId(myId) ?: return null
        contactAvatar(id) ?: peers[id]?.avatarUrl
    } else {
        chat.avatarUrl
    }

@Composable
private fun ChatRow(
    chat: Chat,
    avatarUrl: String?,
    online: Boolean,
    district: String? = null,
    draft: String?,
    typing: String?,
    isPinned: Boolean,
    /** Author of the last message for a group row ("Вы" for our own); null elsewhere. */
    prefix: String? = null,
    /** Delivery tick of our own last message: true = read; null = not ours. */
    tick: Boolean? = null,
    onAvatarClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val hasUnread = chat.unreadCount > 0
    Row(
        modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChatAvatar(
            isSavedMessages = chat.isSavedMessages,
            title = chat.title,
            avatarUrl = avatarUrl,
            size = CHAT_AVATAR,
            online = online,
            onClick = onAvatarClick,
        )
        Spacer(Modifier.width(Spacing.m))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // The name gives way to its marks and to the time, never the other way round.
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    if (chat.isChannel) {
                        Icon(AppIcons.Channel, contentDescription = "Канал", tint = cs.onSurfaceVariant, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(Spacing.xs))
                    }
                    Text(
                        chat.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (chat.official) {
                        Spacer(Modifier.width(Spacing.xs))
                        Icon(AppIcons.Verified, contentDescription = "Официальный", tint = cs.primary, modifier = Modifier.size(16.dp))
                    }
                    if (chat.muted) {
                        Spacer(Modifier.width(Spacing.xs))
                        Icon(AppIcons.Muted, contentDescription = "Без звука", tint = cs.onSurfaceVariant, modifier = Modifier.size(16.dp))
                    }
                }
                Spacer(Modifier.width(Spacing.s))
                if (tick != null) {
                    Icon(
                        if (tick) AppIcons.Read else AppIcons.Delivered,
                        contentDescription = if (tick) "Прочитано" else "Доставлено",
                        tint = cs.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(Spacing.xs))
                }
                if (chat.lastEventTime > 0) {
                    val timeLabel = remember(chat.lastEventTime) { formatListTime(chat.lastEventTime) }
                    Text(
                        timeLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (hasUnread && !chat.muted) cs.primary else cs.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.height(Spacing.xs))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (district != null) {
                    DistrictBadge(district)
                    Spacer(Modifier.width(Spacing.xs))
                }
                val errorColor = cs.error
                val prefixColor = cs.onSurface
                val lastMessageText = chat.lastMessageText
                val preview =
                    remember(typing, draft, prefix, lastMessageText, errorColor, prefixColor) {
                        when {
                            typing != null -> AnnotatedString(typing)
                            draft != null ->
                                buildAnnotatedString {
                                    withStyle(SpanStyle(color = errorColor)) { append("Черновик: ") }
                                    // Newlines would make the row read oddly.
                                    append(draft.replace('\n', ' ').trim())
                                }
                            prefix != null ->
                                buildAnnotatedString {
                                    // Who said it, in groups: "Имя: …" / "Вы: …".
                                    withStyle(SpanStyle(color = prefixColor)) { append("$prefix: ") }
                                    append(lastMessageText?.replace('\n', ' ') ?: "")
                                }
                            else -> AnnotatedString(lastMessageText?.replace('\n', ' ') ?: "")
                        }
                    }
                Text(
                    preview,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (typing != null) cs.primary else cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (hasUnread) {
                    Spacer(Modifier.width(Spacing.s))
                    UnreadBadge(chat.unreadCount, muted = chat.muted)
                } else if (isPinned) {
                    Spacer(Modifier.width(Spacing.s))
                    Icon(AppIcons.Pin, contentDescription = "Закреплён", tint = cs.onSurfaceVariant, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

/** The bookmark tile that stands in for an avatar on the saved-messages chat. */
@Composable
internal fun SavedMessagesAvatar(size: androidx.compose.ui.unit.Dp) {
    val cs = MaterialTheme.colorScheme
    Box(Modifier.size(size).background(cs.primary, CircleShape), contentAlignment = Alignment.Center) {
        Icon(AppIcons.Bookmark, contentDescription = null, tint = cs.onPrimary, modifier = Modifier.size(size * 0.48f))
    }
}

/** Renders [SavedMessagesAvatar] when [isSavedMessages] is `true`, or [Avatar] otherwise. */
@Composable
internal fun ChatAvatar(
    isSavedMessages: Boolean,
    title: String,
    avatarUrl: String?,
    size: androidx.compose.ui.unit.Dp,
    online: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    if (isSavedMessages) {
        SavedMessagesAvatar(size)
    } else {
        Avatar(title, avatarUrl, size, onClick = onClick, online = online)
    }
}

/** A plain avatar + name (+ subtitle) row, with the chat rows' metrics: search hits, the black list. */
@Composable
internal fun PersonRow(
    name: String,
    avatarUrl: String?,
    subtitle: String?,
    modifier: Modifier = Modifier,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(name, avatarUrl, CHAT_AVATAR)
        Spacer(Modifier.width(Spacing.m))
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            subtitle?.let {
                Spacer(Modifier.height(Spacing.xs))
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailing?.invoke()
    }
}

/** Icon, headline and an optional hint, centered: what a tab shows when it has nothing to list. */
@Composable
internal fun EmptyState(
    icon: Painter,
    title: String,
    hint: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    // Scrollable, so pull-to-refresh still works over an empty list.
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Spacing.xxl)
            .padding(bottom = NAV_SPACE),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(88.dp).clip(CircleShape).background(cs.surfaceContainer), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = cs.primary, modifier = Modifier.size(40.dp))
        }
        Spacer(Modifier.height(Spacing.l))
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        if (hint != null) {
            Spacer(Modifier.height(Spacing.xs))
            Text(hint, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, textAlign = TextAlign.Center)
        }
    }
}

/** Long-press actions for a chat row, under a small header naming the chat. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatActionsSheet(
    chat: Chat,
    avatarUrl: String?,
    isPinned: Boolean,
    onDismiss: () -> Unit,
    onTogglePin: () -> Unit,
    onToggleMute: () -> Unit,
    onOpenInfo: () -> Unit,
    /** Null when the chat already has unread messages. */
    onMarkUnread: (() -> Unit)? = null,
    /** Null when the account has no folders to put it in. */
    onAddToFolder: (() -> Unit)? = null,
) {
    AppSheet(onDismiss) {
        Row(Modifier.padding(horizontal = Spacing.xl).padding(bottom = Spacing.m), verticalAlignment = Alignment.CenterVertically) {
            ChatAvatar(chat.isSavedMessages, chat.title, avatarUrl, 48.dp)
            Spacer(Modifier.width(Spacing.m))
            Column {
                Text(chat.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    when {
                        chat.isSavedMessages -> "Ваши заметки и пересланное"
                        chat.isDialog -> "Личный чат"
                        chat.participantsCount > 0 -> participantsLabel(chat.participantsCount, chat.isChannel)
                        chat.isChannel -> "Канал"
                        else -> "Группа"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
        SheetAction(if (isPinned) AppIcons.Unpin else AppIcons.Pin, if (isPinned) "Открепить" else "Закрепить", onClick = onTogglePin)
        SheetAction(
            if (chat.muted) AppIcons.Unmuted else AppIcons.Muted,
            if (chat.muted) "Включить уведомления" else "Отключить уведомления",
            onClick = onToggleMute,
        )
        onMarkUnread?.let { SheetAction(AppIcons.MarkUnread, "Отметить непрочитанным", onClick = it) }
        onAddToFolder?.let { SheetAction(AppIcons.Folder, "Добавить в папку", onClick = it) }
        if (!chat.isSavedMessages) {
            SheetAction(
                if (chat.isDialog) AppIcons.Person else AppIcons.Info,
                if (chat.isDialog) {
                    "Открыть профиль"
                } else if (chat.isChannel) {
                    "О канале"
                } else {
                    "О группе"
                },
                onClick = onOpenInfo,
            )
        }
        Spacer(Modifier.height(Spacing.m))
    }
}

/** Client-side folders over the loaded chat list, like a messenger's chat tabs. */
private enum class ChatFilter(
    val label: String,
    val matches: (Chat) -> Boolean,
) {
    ALL("Все", { true }),
    UNREAD("Новые", { it.unreadCount > 0 }),
    PERSONAL("Личные", { it.isDialog }),
    GROUPS("Группы", { !it.isDialog && !it.isChannel }),
    CHANNELS("Каналы", { it.isChannel }),
}

/** One chip over the chat list: a built-in filter, or a server [folder]. */
private class ChatChip(
    val key: String,
    val label: String,
    val folder: ChatFolder? = null,
    val matches: (Chat) -> Boolean,
)

/**
 * The server's folders in its [order] after «Все» (and «Новые», unless a folder already is just that); the
 * built-in set without them. A system folder the order lists with no folder object shows as our own chip
 * when its id is known to mean one: only «Каналы» is.
 */
private fun chatChips(
    folders: List<ChatFolder>,
    order: List<String>,
    myId: Long,
): List<ChatChip> {
    val local = { f: ChatFilter -> ChatChip(f.name, f.label, matches = f.matches) }
    val shown = folders.filterNot { it.isAll }
    if (shown.isEmpty()) return ChatFilter.entries.map(local)
    val byId = shown.associateBy { it.id }
    val tabs =
        (order + shown.map { it.id }).distinct().mapNotNull { id ->
            byId[id]?.let { f -> ChatChip(f.id, f.title, f) { f.matches(it, myId) } }
                ?: local(ChatFilter.CHANNELS).takeIf { id == ChatFolder.CHANNELS_ID }
        }
    val unread = ChatFilter.UNREAD.takeIf { shown.none { it.filterIds == listOf(0) } }
    return listOfNotNull(ChatFilter.ALL, unread).map(local) + tabs
}

/** Folder chips in one shared pill: the active one on a tonal pill; a grey counter shows chats with unread (muted aside). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatFilterRow(
    chats: List<Chat>,
    chips: List<ChatChip>,
    selected: ChatChip,
    onSelect: (ChatChip) -> Unit,
    onLongPress: (ChatChip) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val unreadCounts =
        remember(chats, chips) {
            // These chips omit badges because they already show the unread list or the overall badge.
            val countedChips =
                chips.withIndex().filter { (_, chip) -> chip.key != ChatFilter.ALL.name && chip.key != ChatFilter.UNREAD.name }
            IntArray(chips.size).also { counts ->
                for (chat in chats) {
                    if (chat.unreadCount <= 0 || chat.muted) continue
                    for ((index, chip) in countedChips) {
                        if (chip.matches(chat)) counts[index]++
                    }
                }
            }
        }
    // The picked chip scrolls fully into view with the container's inner margin, never cut by the edge.
    val edge = with(LocalDensity.current) { Spacing.xs.toPx() }
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.l)
            .padding(bottom = Spacing.s)
            .clip(CircleShape)
            .background(cs.surfaceContainer),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .fadingEndScroll(rememberScrollState())
                .padding(Spacing.xs)
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            chips.forEachIndexed { index, f ->
                val active = f.key == selected.key
                val unread = unreadCounts[index]
                val bgState = animateColorAsState(if (active) cs.primary.copy(alpha = 0.16f) else Color.Transparent, label = "chipBg")
                val fgState = animateColorAsState(if (active) cs.primary else cs.onSurfaceVariant, label = "chipFg")
                val bring = remember { BringIntoViewRequester() }
                val chipWidthRef = remember { IntArray(1) }
                if (active) {
                    LaunchedEffect(f.key) {
                        var width = chipWidthRef[0]
                        if (width <= 0) {
                            withFrameNanos { }
                            width = chipWidthRef[0]
                        }
                        if (width > 0) bring.bringIntoView(Rect(-edge, 0f, width + edge, 1f))
                    }
                }
                Row(
                    Modifier
                        .bringIntoViewRequester(bring)
                        .onSizeChanged { chipWidthRef[0] = it.width }
                        .height(36.dp)
                        .clip(CircleShape)
                        .drawBehind { drawRect(bgState.value) }
                        .combinedClickable(role = Role.Tab, onLongClick = { onLongPress(f) }, onClick = { onSelect(f) })
                        .semantics { this.selected = active }
                        .padding(horizontal = Spacing.m),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BasicText(f.label, style = MaterialTheme.typography.labelLarge, color = { fgState.value }, maxLines = 1)
                    if (unread > 0) {
                        Spacer(Modifier.width(Spacing.s))
                        Box(
                            Modifier
                                .defaultMinSize(minWidth = 20.dp, minHeight = 20.dp)
                                .clip(CircleShape)
                                .background(cs.surfaceContainerHighest)
                                .padding(horizontal = Spacing.xs),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                if (unread > 99) "99+" else "$unread",
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}
