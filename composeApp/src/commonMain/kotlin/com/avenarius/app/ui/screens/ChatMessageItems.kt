package com.avenarius.app.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.avenarius.app.model.BotButton
import com.avenarius.app.model.FileAttach
import com.avenarius.app.model.LinkPreview
import com.avenarius.app.model.MediaAttach
import com.avenarius.app.model.MediaType
import com.avenarius.app.model.Message
import com.avenarius.app.model.MessageStatus
import com.avenarius.app.model.PickedKind
import com.avenarius.app.model.PickedMedia
import com.avenarius.app.model.ServiceEvent
import com.avenarius.app.model.UploadState
import com.avenarius.app.model.UserInfo
import com.avenarius.app.model.VoiceAttach
import com.avenarius.app.ui.AppIcons
import com.avenarius.app.ui.PlayingVideoNote
import com.avenarius.app.ui.PlayingVoice
import com.avenarius.app.ui.VideoPlayer
import com.avenarius.app.ui.components.Avatar
import com.avenarius.app.ui.components.LinkedText
import com.avenarius.app.ui.components.SelectionCircle
import com.avenarius.app.ui.components.jumboEmojiCount
import com.avenarius.app.ui.components.openUriSafely
import com.avenarius.app.ui.components.senderNameColor
import com.avenarius.app.ui.formatClock
import com.avenarius.app.ui.plural
import com.avenarius.app.ui.theme.Radius
import com.avenarius.app.ui.theme.Spacing
import com.avenarius.app.ui.theme.isLightTheme
import com.avenarius.app.ui.theme.onScrim
import com.avenarius.app.util.formatByteCount
import com.avenarius.app.util.formatElapsedDuration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.math.roundToLong

@Composable
internal fun ChatMessageItemBody(
    msg: Message,
    myId: Long,
    isDialog: Boolean,
    startsRun: Boolean,
    highlighted: Boolean,
    selecting: Boolean,
    activeSearchQuery: String?,
    quickReaction: String?,
    contacts: Map<Long, String>,
    senderAvatars: Map<Long, String?>,
    senderDistrict: String? = null,
    selectedState: State<Set<String>>,
    voiceState: State<PlayingVoice?>,
    videoNoteStateHolder: State<PlayingVideoNote?>,
    downloadedFilesState: State<Set<Long>>,
    downloadingFilesState: State<Map<Long, Float>>,
    pressingButtonsState: State<Set<BotButton>>,
    contactIdsState: State<Set<Long>>,
    onOpenMenu: (Message) -> Unit,
    onToggleSelected: (String) -> Unit,
    onReact: (Message, String) -> Unit,
    onJumpToMessage: (String) -> Unit,
    onOpenUser: (Long) -> Unit,
    onMediaClick: (MediaAttach, String?) -> Unit,
    onReply: (Message) -> Unit,
    onFileClick: (Message, FileAttach) -> Unit,
    onLinkClick: (String) -> Boolean,
    onVoiceClick: (Message) -> Unit,
    onVoiceSeek: (Float) -> Unit,
    onVideoNoteClick: (Message) -> Unit,
    onRetrySend: (Message) -> Unit,
    onDiscardSend: (Message) -> Unit,
    onBotButton: (BotButton) -> Unit,
    onVote: (Message, Set<Int>) -> Unit,
    onWriteTo: (UserInfo) -> Unit,
    onAddContactPrompt: (AddContactPrompt) -> Unit,
    incomingColor: Color,
    outgoingColor: Color,
    messageTextStyle: TextStyle,
    uriHandler: UriHandler,
    clipboard: ClipboardManager,
    swipeScope: CoroutineScope,
    haptic: HapticFeedback,
    swipeTriggerPx: Float,
    swipeMaxPx: Float,
    rowModifier: Modifier,
) {
    // Group service events ("X joined", "X added Y") render as a centered chip.
    val service = msg.service
    if (service != null) {
        ServiceMessageChip(serviceMessageText(service, contacts, myId), rowModifier)
        return
    }
    val isMine = msg.senderId == myId
    val isRowSelected =
        if (selecting && msg.id != null) {
            val sel by remember(msg.id, selectedState) {
                derivedStateOf { msg.id in selectedState.value }
            }
            sel
        } else {
            false
        }
    val voice = msg.voice
    val voiceUiState: VoicePlaybackUiState
    val voiceDisplayedSeconds: Int
    val voiceProgressProvider: () -> Float
    if (voice != null) {
        val uiSt by remember(msg.id, voiceState) {
            derivedStateOf {
                val pv = voiceState.value?.takeIf { it.messageId == msg.id }
                when {
                    pv == null -> VoicePlaybackUiState.NONE
                    pv.progress == null -> VoicePlaybackUiState.LOADING
                    pv.paused -> VoicePlaybackUiState.PAUSED
                    else -> VoicePlaybackUiState.PLAYING
                }
            }
        }
        val dispSec by remember(msg.id, voice.durationSeconds, voiceState) {
            derivedStateOf {
                val pv = voiceState.value?.takeIf { it.messageId == msg.id }
                if (pv != null && voice.durationSeconds > 0) {
                    (voice.durationSeconds * (pv.progress ?: 0f)).toInt()
                } else {
                    voice.durationSeconds
                }
            }
        }
        voiceUiState = uiSt
        voiceDisplayedSeconds = dispSec
        voiceProgressProvider =
            remember(msg.id, voiceState) {
                { voiceState.value?.takeIf { it.messageId == msg.id }?.progress ?: 0f }
            }
    } else {
        voiceUiState = VoicePlaybackUiState.NONE
        voiceDisplayedSeconds = 0
        voiceProgressProvider = ZeroFloatProvider
    }
    val videoNoteState =
        if (msg.media.any { it.isVideoNote }) {
            val vns by remember(msg.id, videoNoteStateHolder) {
                derivedStateOf {
                    videoNoteStateHolder.value?.takeIf { it.messageId == msg.id }
                }
            }
            vns
        } else {
            null
        }
    val rowDownloadedFiles: Set<Long> =
        if (msg.files.isEmpty()) {
            emptySet()
        } else {
            remember(msg.id, msg.files, downloadedFilesState) {
                derivedStateOf {
                    val all = downloadedFilesState.value
                    if (all.isEmpty()) {
                        emptySet()
                    } else {
                        buildSet {
                            for (f in msg.files) {
                                if (f.fileId in all) add(f.fileId)
                            }
                        }
                    }
                }
            }.value
        }
    val rowDownloadingFiles =
        if (msg.files.isEmpty()) {
            emptyMap()
        } else {
            val dling by remember(msg.id, msg.files, downloadingFilesState) {
                derivedStateOf {
                    val all = downloadingFilesState.value
                    if (all.isEmpty()) {
                        emptyMap()
                    } else {
                        buildMap {
                            for (f in msg.files) {
                                all[f.fileId]?.let { put(f.fileId, it) }
                            }
                        }
                    }
                }
            }
            dling
        }
    val rowPressingButtons =
        if (msg.buttons.isEmpty()) {
            emptySet()
        } else {
            val pb by remember(msg.id, msg.buttons, pressingButtonsState) {
                derivedStateOf {
                    val all = pressingButtonsState.value
                    if (all.isEmpty()) {
                        emptySet()
                    } else {
                        buildSet {
                            for (row in msg.buttons) {
                                for (btn in row) {
                                    if (btn in all) add(btn)
                                }
                            }
                        }
                    }
                }
            }
            pb
        }
    val contactCard = msg.contact
    val canAddContact =
        if (contactCard == null) {
            false
        } else {
            val canAdd by remember(msg.id, contactCard, myId, contactIdsState) {
                derivedStateOf {
                    val uid = contactCard.userId
                    (uid != 0L && uid != myId && uid !in contactIdsState.value) ||
                        (uid == 0L && !contactCard.phone.isNullOrBlank())
                }
            }
            canAdd
        }

    val onLongClickRow = remember(msg, onOpenMenu) { { onOpenMenu(msg) } }
    val onToggleRow =
        remember(msg.id, onToggleSelected) {
            {
                msg.id?.let(onToggleSelected)
                Unit
            }
        }
    val onDoubleClickRow =
        remember(msg, quickReaction, selecting, onReact) {
            quickReaction?.takeIf { !selecting && msg.id != null }?.let { emoji -> { onReact(msg, emoji) } }
        }
    val onReplyClickRow =
        remember(msg.replyTo?.messageId, onJumpToMessage) {
            msg.replyTo?.messageId?.let { id -> { onJumpToMessage(id) } }
        }
    val onForwardClickRow =
        remember(msg.forwardedFrom, onOpenUser) {
            msg.forwardedFrom?.let { id -> { onOpenUser(id) } }
        }
    val onAvatarClickRow = remember(msg.senderId, onOpenUser) { { onOpenUser(msg.senderId) } }
    val onClickRow =
        remember(msg, selecting, onToggleSelected, onOpenMenu) {
            {
                val id = msg.id
                if (selecting && id != null) {
                    onToggleSelected(id)
                } else {
                    onOpenMenu(msg)
                }
            }
        }
    val onSwipeReplyRow = remember(msg, onReply) { { onReply(msg) } }
    val onReactionClickRow: (String) -> Unit = remember(msg, onReact) { { emoji -> onReact(msg, emoji) } }
    val onDownloadFileRow: (FileAttach) -> Unit = remember(msg, onFileClick) { { file -> onFileClick(msg, file) } }
    val onVoiceClickRow = remember(msg, onVoiceClick) { { onVoiceClick(msg) } }
    val onVideoNoteClickRow = remember(msg, onVideoNoteClick) { { onVideoNoteClick(msg) } }
    val onRetryRow = remember(msg, onRetrySend) { { onRetrySend(msg) } }
    val onDiscardRow = remember(msg, onDiscardSend) { { onDiscardSend(msg) } }
    val onVoteRow: (Set<Int>) -> Unit = remember(msg, onVote) { { answers -> onVote(msg, answers) } }
    val onAddContactCardRow =
        remember(onAddContactPrompt) {
            { card: com.avenarius.app.model.ContactCard ->
                onAddContactPrompt(
                    AddContactPrompt(
                        userId = card.userId,
                        initialName = card.name,
                        phone = card.phone,
                    ),
                )
            }
        }

    MessageRow(
        msg = msg,
        isMine = isMine,
        senderName = contacts[msg.senderId] ?: "—",
        senderAvatar = senderAvatars[msg.senderId],
        senderDistrict = senderDistrict,
        isGroup = !isDialog,
        startsRun = startsRun,
        highlighted = highlighted,
        selecting = selecting,
        selected = isRowSelected,
        searchQuery = activeSearchQuery,
        onLongClick = onLongClickRow,
        onToggle = onToggleRow,
        onDoubleClick = onDoubleClickRow,
        onReplyClick = onReplyClickRow,
        replyAuthor = msg.replyTo?.let { if (it.senderId == myId) "Вы" else contacts[it.senderId] ?: "—" },
        forwardAuthor = msg.forwardedFrom?.let { if (it == myId) "вас" else contacts[it] ?: "—" },
        onForwardClick = onForwardClickRow,
        onMediaClick = onMediaClick,
        onAvatarClick = onAvatarClickRow,
        onClick = onClickRow,
        onSwipeReply = onSwipeReplyRow,
        onReactionClick = onReactionClickRow,
        onDownloadFile = onDownloadFileRow,
        onLinkClick = onLinkClick,
        onVoiceClick = onVoiceClickRow,
        onVoiceSeek = onVoiceSeek,
        voiceUiState = voiceUiState,
        voiceDisplayedSeconds = voiceDisplayedSeconds,
        voiceProgressProvider = voiceProgressProvider,
        onVideoNoteClick = onVideoNoteClickRow,
        videoNoteState = videoNoteState,
        downloadedFiles = rowDownloadedFiles,
        downloadingFiles = rowDownloadingFiles,
        onRetry = onRetryRow,
        onDiscard = onDiscardRow,
        pressingButtons = rowPressingButtons,
        onBotButton = onBotButton,
        onVote = onVoteRow,
        onWriteTo = onWriteTo,
        onOpenContactUser = onOpenUser,
        canAddContact = canAddContact,
        onAddContactCard = onAddContactCardRow,
        incomingColor = incomingColor,
        outgoingColor = outgoingColor,
        messageTextStyle = messageTextStyle,
        uriHandler = uriHandler,
        clipboard = clipboard,
        swipeScope = swipeScope,
        haptic = haptic,
        triggerPx = swipeTriggerPx,
        maxPx = swipeMaxPx,
        modifier = rowModifier,
    )
}

private fun Modifier.conversationBubbleWidth(gutter: Dp): Modifier =
    layout { measurable, constraints ->
        val maxWidth =
            if (constraints.hasBoundedWidth) {
                val conversationWidth = constraints.maxWidth + gutter.roundToPx()
                (conversationWidth * 0.90f).roundToInt().coerceAtMost(constraints.maxWidth)
            } else {
                Constraints.Infinity
            }
        val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = maxWidth))
        layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
    }

private val BUBBLE_CORNER_BIG = 14.dp
private val BUBBLE_CORNER_TIGHT = 4.dp

private val MineStartBubbleShape =
    RoundedCornerShape(
        topStart = BUBBLE_CORNER_BIG,
        topEnd = BUBBLE_CORNER_BIG,
        bottomEnd = BUBBLE_CORNER_TIGHT,
        bottomStart = BUBBLE_CORNER_BIG,
    )
private val MineContBubbleShape =
    RoundedCornerShape(
        topStart = BUBBLE_CORNER_BIG,
        topEnd = BUBBLE_CORNER_TIGHT,
        bottomEnd = BUBBLE_CORNER_TIGHT,
        bottomStart = BUBBLE_CORNER_BIG,
    )
private val IncomingStartBubbleShape =
    RoundedCornerShape(
        topStart = BUBBLE_CORNER_BIG,
        topEnd = BUBBLE_CORNER_BIG,
        bottomEnd = BUBBLE_CORNER_BIG,
        bottomStart = BUBBLE_CORNER_TIGHT,
    )
private val IncomingContBubbleShape =
    RoundedCornerShape(
        topStart = BUBBLE_CORNER_TIGHT,
        topEnd = BUBBLE_CORNER_BIG,
        bottomEnd = BUBBLE_CORNER_BIG,
        bottomStart = BUBBLE_CORNER_TIGHT,
    )

private enum class VoicePlaybackUiState { NONE, LOADING, PLAYING, PAUSED }

private val ZeroFloatProvider: () -> Float = { 0f }

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun MessageRow(
    msg: Message,
    isMine: Boolean,
    senderName: String,
    senderAvatar: String?,
    senderDistrict: String? = null,
    isGroup: Boolean,
    startsRun: Boolean,
    /** The current in-chat search hit: the row is tinted so it stands out. */
    highlighted: Boolean = false,
    /** Multi-select is on: every row shows its pick mark. */
    selecting: Boolean = false,
    selected: Boolean = false,
    /** The in-chat search query, marked inside the text. */
    searchQuery: String? = null,
    /** Picks/unpicks this message; every tap on the row does this while [selecting]. */
    onToggle: () -> Unit = {},
    onLongClick: () -> Unit = {},
    /** Double tap (quick reaction); null keeps single taps instant. */
    onDoubleClick: (() -> Unit)? = null,
    /** Jumps to the quoted message; null when there is nothing to jump to. */
    onReplyClick: (() -> Unit)? = null,
    replyAuthor: String?,
    forwardAuthor: String?,
    onForwardClick: (() -> Unit)?,
    onMediaClick: (MediaAttach, String?) -> Unit,
    onAvatarClick: () -> Unit,
    onClick: () -> Unit,
    onSwipeReply: () -> Unit,
    onReactionClick: (String) -> Unit,
    onDownloadFile: (FileAttach) -> Unit,
    onLinkClick: (String) -> Boolean,
    onVoiceClick: () -> Unit,
    onVoiceSeek: (Float) -> Unit,
    voiceUiState: VoicePlaybackUiState,
    voiceDisplayedSeconds: Int,
    voiceProgressProvider: () -> Float,
    onVideoNoteClick: () -> Unit,
    /** Non-null when this message's circle is the one playing. */
    videoNoteState: PlayingVideoNote?,
    downloadedFiles: Set<Long>,
    downloadingFiles: Map<Long, Float>,
    onRetry: () -> Unit,
    onDiscard: () -> Unit,
    pressingButtons: Set<BotButton> = emptySet(),
    onBotButton: (BotButton) -> Unit = {},
    onVote: (Set<Int>) -> Unit = {},
    onWriteTo: (UserInfo) -> Unit = {},
    onOpenContactUser: (Long) -> Unit = {},
    canAddContact: Boolean = false,
    onAddContactCard: (com.avenarius.app.model.ContactCard) -> Unit = {},
    incomingColor: Color,
    outgoingColor: Color,
    messageTextStyle: TextStyle,
    uriHandler: UriHandler,
    clipboard: ClipboardManager,
    swipeScope: CoroutineScope,
    haptic: HapticFeedback,
    triggerPx: Float,
    maxPx: Float,
    modifier: Modifier = Modifier,
) {
    // Swipe-to-reply: drag the row left; past the threshold a reply icon is revealed
    // (with a haptic tick) and releasing there starts a reply to this message.
    val scope = swipeScope
    val rowKey = msg.id ?: msg.cid ?: msg.time
    val offsetX = remember(rowKey) { Animatable(0f) }
    var triggered by remember(rowKey) { mutableStateOf(false) }
    val swiping by remember(offsetX) { derivedStateOf { offsetX.value < -0.5f } }

    val activeHighlight = highlighted || selected
    var hadHighlight by remember(rowKey) { mutableStateOf(activeHighlight) }
    if (activeHighlight && !hadHighlight) hadHighlight = true
    val tintState: State<Color>? =
        if (hadHighlight) {
            animateColorAsState(
                if (activeHighlight) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else Color.Transparent,
                label = "hit",
            )
        } else {
            null
        }
    // While picking, every tap anywhere on the row — the bubble, a photo, a link, a poll answer,
    // the gutters around the bubble, the pick mark — picks or unpicks this message: the child
    // actions below are held back so their taps can't escape, and the row itself takes the taps
    // that land nowhere else. (Outside picking, taps inside the bubble open the context menu and
    // a long-press opens it with a haptic tick, as the official client does.)
    val picking = selecting
    val openMenu = {
        if (!picking) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        onLongClick()
    }
    Box(
        modifier
            .fillMaxWidth()
            .padding(top = if (startsRun) Spacing.xs else 0.dp)
            .then(
                if (tintState != null) {
                    Modifier.drawBehind {
                        val c = tintState.value
                        if (c.alpha > 0f) {
                            val r = Radius.small.toPx()
                            drawRoundRect(color = c, cornerRadius = CornerRadius(r, r))
                        }
                    }
                } else {
                    Modifier
                },
            ).then(
                if (picking) {
                    Modifier.combinedClickable(onClick = onToggle, onLongClick = onToggle)
                } else {
                    Modifier
                },
            ),
    ) {
        if (selecting) {
            // The pick mark sits on the side the bubble doesn't.
            SelectionCircle(
                checked = selected,
                size = 22.dp,
                checkedContentDescription = "Выбрано",
                modifier =
                    Modifier
                        .align(if (isMine) Alignment.CenterStart else Alignment.CenterEnd)
                        .padding(horizontal = Spacing.m),
            )
        }
        if (swiping) {
            Icon(
                AppIcons.Reply,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier =
                    Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = Spacing.l)
                        .size(24.dp)
                        .graphicsLayer {
                            val progress = (-offsetX.value / triggerPx).coerceIn(0f, 1f)
                            alpha = progress
                            scaleX = progress
                            scaleY = progress
                        },
            )
        }
        // While picking, the row's taps toggle the message; swiping to reply would fight them.
        val latestOnSwipeReply by rememberUpdatedState(onSwipeReply)
        val swipeToReply =
            if (picking) {
                Modifier
            } else {
                Modifier.pointerInput(rowKey) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            if (offsetX.value <= -triggerPx) latestOnSwipeReply()
                            triggered = false
                            scope.launch { offsetX.animateTo(0f) }
                        },
                        onDragCancel = {
                            triggered = false
                            scope.launch { offsetX.animateTo(0f) }
                        },
                    ) { _, dragAmount ->
                        val target = (offsetX.value + dragAmount).coerceIn(-maxPx, 0f)
                        if (!triggered && target <= -triggerPx) {
                            triggered = true
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        } else if (triggered && target > -triggerPx) {
                            triggered = false
                        }
                        scope.launch { offsetX.snapTo(target) }
                    }
                }
            }
        Row(
            Modifier
                .fillMaxWidth()
                .offset { IntOffset(offsetX.value.roundToInt(), 0) }
                .then(swipeToReply),
            horizontalArrangement = if (isMine) Arrangement.End else Arrangement.Start,
        ) {
            // Avatars are only meaningful in group chats; in a 1:1 dialog the only
            // other participant is obvious, so no avatar gutter is shown.
            val showGroupGutter = !isMine && isGroup
            val rowInsets = Spacing.xs * 2 + if (showGroupGutter) 32.dp + Spacing.xs else 0.dp
            if (showGroupGutter) {
                if (startsRun) {
                    Avatar(senderName, senderAvatar, 32.dp, onClick = if (picking) onToggle else onAvatarClick)
                } else {
                    Spacer(Modifier.size(32.dp))
                }
                Spacer(Modifier.width(Spacing.xs))
            }
            // A message that is nothing but a round video gets no bubble: the circle
            // floats on the conversation, the way other messengers draw them.
            val bare =
                msg.text.isBlank() &&
                    msg.voice == null &&
                    msg.files.isEmpty() &&
                    msg.linkPreview == null &&
                    msg.replyTo == null &&
                    msg.pending.isEmpty() &&
                    msg.media.size == 1 &&
                    msg.media.single().isVideoNote ||
                    // …and so does a sticker.
                    (msg.stickerUrl != null && msg.text.isBlank() && msg.media.isEmpty() && msg.replyTo == null)
            // Own bubbles are a flat accent; incoming ones sit on a neutral raised tone.
            val bubbleColor =
                when {
                    bare -> Color.Transparent
                    isMine -> outgoingColor
                    else -> incomingColor
                }
            // Without a bubble behind it, the footer sits on the chat background, so it
            // can't use the on-bubble colour.
            val fg =
                when {
                    bare -> MaterialTheme.colorScheme.onSurfaceVariant
                    isMine -> MaterialTheme.colorScheme.onPrimary
                    else -> MaterialTheme.colorScheme.onSurface
                }
            // Messages in a run hug each other: the sender-side corners are tight, the first
            // bubble of a run keeps a round top on that side.
            val bubbleShape =
                if (isMine) {
                    if (startsRun) MineStartBubbleShape else MineContBubbleShape
                } else {
                    if (startsRun) IncomingStartBubbleShape else IncomingContBubbleShape
                }
            // Photos and videos run almost edge to edge; text keeps a compact inset.
            val mediaBubble = !bare && (msg.media.isNotEmpty() || msg.pending.isNotEmpty())
            val inset = if (mediaBubble) Modifier.padding(horizontal = 6.dp) else Modifier
            // A bare sticker or circle has no bubble padding: its name and «Переслано от» lines get the text
            // bubble's inset, or the clipped corner cuts them.
            val headerInset = if (bare) Modifier.padding(horizontal = Spacing.s) else inset
            Column(horizontalAlignment = if (isMine) Alignment.End else Alignment.Start) {
                Box(
                    Modifier
                        .conversationBubbleWidth(rowInsets)
                        .background(bubbleColor, bubbleShape)
                        .combinedClickable(
                            // Picking: any tap or long-press on the bubble picks/unpicks; otherwise
                            // a tap opens the menu and a long-press opens it with a haptic tick.
                            onClick = if (picking) onToggle else onClick,
                            onLongClick = if (picking) onToggle else openMenu,
                            onDoubleClick = onDoubleClick,
                        ).padding(
                            start =
                                if (bare) {
                                    0.dp
                                } else if (mediaBubble) {
                                    2.dp
                                } else {
                                    Spacing.s
                                },
                            end =
                                if (bare) {
                                    0.dp
                                } else if (mediaBubble) {
                                    2.dp
                                } else {
                                    Spacing.s
                                },
                            top =
                                if (bare) {
                                    0.dp
                                } else if (mediaBubble) {
                                    2.dp
                                } else {
                                    5.dp
                                },
                            bottom =
                                if (bare) {
                                    0.dp
                                } else if (mediaBubble) {
                                    2.dp
                                } else {
                                    Spacing.xs
                                },
                        ),
                ) {
                    // A media bubble wraps its 260dp media: captions, buttons and the footer wrap to it too.
                    Column(if (mediaBubble) Modifier.widthIn(max = 260.dp) else Modifier) {
                        if (isGroup && !isMine && startsRun) {
                            val nameColor = senderNameColor(senderName)
                            val districtColor = fg.copy(alpha = 0.68f)
                            val headerLabel =
                                remember(senderName, senderDistrict, nameColor, districtColor) {
                                    buildAnnotatedString {
                                        withStyle(SpanStyle(color = nameColor)) {
                                            append(senderName)
                                        }
                                        if (!senderDistrict.isNullOrBlank()) {
                                            withStyle(SpanStyle(color = districtColor, fontWeight = FontWeight.Normal)) {
                                                append(" · ")
                                                append(senderDistrict)
                                            }
                                        }
                                    }
                                }
                            Text(
                                headerLabel,
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = headerInset,
                            )
                        }
                        if (forwardAuthor != null) {
                            Text(
                                "Переслано от $forwardAuthor",
                                style = MaterialTheme.typography.labelMedium,
                                color = fg.copy(alpha = if (onForwardClick != null) 0.95f else 0.75f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier =
                                    if (onForwardClick != null) {
                                        headerInset.clickable(onClick = if (picking) onToggle else onForwardClick)
                                    } else {
                                        headerInset
                                    },
                            )
                            Spacer(Modifier.height(2.dp))
                        }
                        msg.replyTo?.let { reply ->
                            Box(
                                inset.then(
                                    if (onReplyClick != null) {
                                        Modifier
                                            .clip(
                                                RoundedCornerShape(Radius.small),
                                            ).clickable(onClick = if (picking) onToggle else onReplyClick)
                                    } else {
                                        Modifier
                                    },
                                ),
                            ) { ReplyQuote(replyAuthor ?: "—", reply.text, fg) }
                            Spacer(Modifier.height(2.dp))
                        }
                        msg.pending.forEach { item ->
                            PendingThumbnail(item)
                            Spacer(Modifier.height(2.dp))
                        }
                        if (msg.pending.isNotEmpty()) {
                            val failed = msg.pending.any { it.state == UploadState.FAILED }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (failed) {
                                    PendingAction(AppIcons.Retry, "Повторить отправку", fg, onRetry)
                                    Spacer(Modifier.width(Spacing.m))
                                }
                                // Always available: an upload in flight can be abandoned,
                                // and a failed one has to be dismissable.
                                PendingAction(AppIcons.Close, "Отменить", fg, onDiscard)
                            }
                            Spacer(Modifier.height(2.dp))
                        }
                        msg.stickerUrl?.let { sticker ->
                            AsyncImage(model = sticker, contentDescription = "Стикер", modifier = Modifier.size(STICKER_SIZE))
                            Spacer(Modifier.height(2.dp))
                        }
                        msg.media.forEach { media ->
                            if (media.isVideoNote) {
                                // Played in place, inside its circle — not in the
                                // full-screen rectangular viewer.
                                VideoNoteView(media, videoNoteState, if (picking) onToggle else onVideoNoteClick)
                            } else {
                                MediaThumbnail(media, onClick = { if (picking) onToggle() else onMediaClick(media, msg.id) })
                            }
                            Spacer(Modifier.height(2.dp))
                        }
                        msg.voice?.let { voice ->
                            Box(inset) {
                                VoiceMessageView(
                                    voice = voice,
                                    fg = fg,
                                    uiState = voiceUiState,
                                    displayedSeconds = voiceDisplayedSeconds,
                                    progressProvider = voiceProgressProvider,
                                    onClick = if (picking) onToggle else onVoiceClick,
                                    onSeek = onVoiceSeek,
                                )
                            }
                            Spacer(Modifier.height(2.dp))
                        }
                        msg.files.forEach { file ->
                            Box(inset) {
                                FileAttachView(
                                    file = file,
                                    fg = fg,
                                    downloaded = file.fileId in downloadedFiles,
                                    progress = downloadingFiles[file.fileId],
                                    onClick = { if (picking) onToggle() else onDownloadFile(file) },
                                )
                            }
                            Spacer(Modifier.height(2.dp))
                        }
                        val plainEmojiOnly =
                            searchQuery == null &&
                                msg.spans.isEmpty() &&
                                msg.media.isEmpty() &&
                                msg.voice == null &&
                                msg.files.isEmpty() &&
                                msg.linkPreview == null &&
                                msg.replyTo == null &&
                                msg.forwardedFrom == null &&
                                msg.pending.isEmpty() &&
                                msg.stickerUrl == null &&
                                msg.poll == null &&
                                msg.location == null &&
                                msg.buttons.isEmpty()
                        val jumboCount = if (plainEmojiOnly) remember(msg.text) { jumboEmojiCount(msg.text) } else 0
                        val inlineMeta =
                            !mediaBubble &&
                                !bare &&
                                jumboCount !in 1..3 &&
                                msg.text.isNotEmpty() &&
                                !(isGroup && !isMine && startsRun) &&
                                forwardAuthor == null &&
                                msg.replyTo == null &&
                                msg.voice == null &&
                                msg.files.isEmpty() &&
                                msg.stickerUrl == null &&
                                msg.linkPreview == null &&
                                msg.poll == null &&
                                msg.location == null &&
                                msg.contact == null &&
                                msg.buttons.isEmpty() &&
                                msg.reactions.isEmpty()
                        val linkTapHandler: (String) -> Boolean =
                            if (picking) {
                                // Picking: a link tap picks the message, and reports the
                                // tap handled so it never opens the browser.
                                { _: String ->
                                    onToggle()
                                    true
                                }
                            } else {
                                onLinkClick
                            }
                        val linkColor = if (isMine) fg else MaterialTheme.colorScheme.primary
                        if (jumboCount in 1..3) {
                            val typography = MaterialTheme.typography
                            Text(
                                msg.text,
                                style = if (jumboCount == 1) typography.displaySmall else typography.headlineMedium,
                                color = fg,
                            )
                        } else if (inlineMeta) {
                            TextWithInlineMeta(
                                text = { onTextLayout ->
                                    LinkedText(
                                        msg.text,
                                        messageTextStyle,
                                        fg,
                                        linkTapHandler,
                                        linkColor = linkColor,
                                        spans = msg.spans,
                                        highlight = searchQuery,
                                        uriHandler = uriHandler,
                                        onTextLayout = onTextLayout,
                                    )
                                },
                                meta = { MessageMeta(msg, isMine, fg) },
                            )
                        } else if (msg.text.isNotEmpty()) {
                            // Own bubbles are accent-tinted, so an accent link could vanish (issue #49):
                            // draw it in the bubble's text color, underlined.
                            Box(inset) {
                                LinkedText(
                                    msg.text,
                                    messageTextStyle,
                                    fg,
                                    linkTapHandler,
                                    linkColor = linkColor,
                                    spans = msg.spans,
                                    highlight = searchQuery,
                                    uriHandler = uriHandler,
                                )
                            }
                        }
                        msg.linkPreview?.let { preview ->
                            Box(inset) { LinkPreviewCard(preview, fg, if (picking) onToggle else null, uriHandler = uriHandler) }
                        }
                        msg.poll?.let { poll ->
                            Box(inset) { PollView(poll, fg, if (picking) ({ _: Set<Int> -> onToggle() }) else onVote) }
                        }
                        msg.location?.let { place ->
                            Box(inset) { LocationCard(place, fg, if (picking) onToggle else null, uriHandler = uriHandler) }
                        }
                        msg.contact?.let { card ->
                            Box(inset) {
                                ContactCardView(
                                    card = card,
                                    fg = fg,
                                    accent = if (isMine) fg else MaterialTheme.colorScheme.primary,
                                    onWriteTo =
                                        if (picking) {
                                            { _: UserInfo -> onToggle() }
                                        } else {
                                            onWriteTo
                                        },
                                    onOpenProfile =
                                        if (card.userId != 0L) {
                                            if (picking) {
                                                onToggle
                                            } else {
                                                { onOpenContactUser(card.userId) }
                                            }
                                        } else {
                                            null
                                        },
                                    onAddToContacts =
                                        if (canAddContact) {
                                            if (picking) {
                                                onToggle
                                            } else {
                                                { onAddContactCard(card) }
                                            }
                                        } else {
                                            null
                                        },
                                    clipboard = clipboard,
                                )
                            }
                        }
                        // A bot's buttons: full width, one per line, as the official client lays them out.
                        for (buttonRow in msg.buttons) {
                            for (button in buttonRow) {
                                BotButtonView(
                                    button,
                                    fg,
                                    busy = button in pressingButtons,
                                    onPress = { if (picking) onToggle() else onBotButton(button) },
                                    modifier = inset.padding(top = Spacing.xs).fillMaxWidth(),
                                    uriHandler = uriHandler,
                                )
                            }
                        }
                        if (!inlineMeta) {
                            // Footer line inside the bubble: reactions then time + delivery
                            // receipt. The row is sized to its content (not the full bubble
                            // width) so a short message keeps a snug bubble instead of being
                            // stretched out by the meta row.
                            if (msg.reactions.isNotEmpty() || msg.linkPreview != null) {
                                Spacer(Modifier.height(2.dp))
                            }
                            // Wraps instead of overflowing the bubble when there are many reactions;
                            // each line is end-aligned, so the time stays at the trailing edge.
                            FlowRow(
                                modifier = Modifier.align(Alignment.End).then(inset),
                                horizontalArrangement = Arrangement.spacedBy(Spacing.xs, Alignment.End),
                                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                            ) {
                                msg.reactions.forEach { r ->
                                    ReactionChip(r, fg) { if (picking) onToggle() else onReactionClick(r.emoji) }
                                }
                                MessageMeta(msg, isMine, fg, Modifier.align(Alignment.CenterVertically))
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Places [meta] at the trailing end of the last line of [text] when it fits within the bubble's
 * width, or directly underneath aligned to the trailing edge otherwise.
 */
@Composable
private fun TextWithInlineMeta(
    text: @Composable (onTextLayout: (TextLayoutResult) -> Unit) -> Unit,
    meta: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val lastLayout = remember { arrayOfNulls<TextLayoutResult>(1) }
    Layout(
        content = {
            text { lastLayout[0] = it }
            meta()
        },
        modifier = modifier,
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val textPlaceable = measurables[0].measure(loose)
        val metaPlaceable = measurables[1].measure(loose)
        val gap = Spacing.s.roundToPx()
        val maxW = constraints.maxWidth
        val layoutResult =
            lastLayout[0]?.takeIf {
                it.size.width == textPlaceable.width && it.size.height == textPlaceable.height
            }
        val lineCount = layoutResult?.lineCount ?: 1
        val lastLineRight =
            if (layoutResult != null && lineCount > 0) {
                layoutResult.getLineRight(lineCount - 1).roundToInt()
            } else {
                textPlaceable.width
            }
        val lastLineTop =
            if (layoutResult != null && lineCount > 0) {
                layoutResult.getLineTop(lineCount - 1).roundToInt()
            } else {
                0
            }
        val fitsInline =
            maxW == Constraints.Infinity ||
                if (lineCount <= 1) {
                    textPlaceable.width + gap + metaPlaceable.width <= maxW
                } else {
                    lastLineRight + gap + metaPlaceable.width <= maxW
                }
        if (fitsInline) {
            val totalWidth =
                if (lineCount <= 1) {
                    textPlaceable.width + gap + metaPlaceable.width
                } else {
                    maxOf(textPlaceable.width, lastLineRight + gap + metaPlaceable.width)
                }
            val totalHeight = maxOf(textPlaceable.height, lastLineTop + metaPlaceable.height)
            layout(totalWidth, totalHeight) {
                textPlaceable.placeRelative(0, 0)
                metaPlaceable.placeRelative(
                    totalWidth - metaPlaceable.width,
                    totalHeight - metaPlaceable.height,
                )
            }
        } else {
            val totalWidth = maxOf(textPlaceable.width, metaPlaceable.width)
            val totalHeight = textPlaceable.height + metaPlaceable.height
            layout(totalWidth, totalHeight) {
                textPlaceable.placeRelative(0, 0)
                metaPlaceable.placeRelative(
                    totalWidth - metaPlaceable.width,
                    textPlaceable.height,
                )
            }
        }
    }
}

/** Horizontal strip of picked photos/videos/files staged above the input. */
@Composable
internal fun StagedAttachments(
    items: List<PickedMedia>,
    onRemove: (PickedMedia) -> Unit,
) {
    Box {
        LazyRow(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.m, vertical = Spacing.s),
            horizontalArrangement = Arrangement.spacedBy(Spacing.s),
        ) {
            items(
                items,
                key = { media -> media.key },
                contentType = { media -> media.kind },
            ) { media ->
                Box(Modifier.size(56.dp)) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(Radius.small))
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                        contentAlignment = Alignment.Center,
                    ) {
                        when (media.kind) {
                            PickedKind.PHOTO ->
                                AsyncImage(
                                    // The URI/handle, not bytes: Coil decodes at thumbnail size.
                                    model = media.content.previewModel,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            PickedKind.VIDEO ->
                                Icon(AppIcons.Play, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            PickedKind.FILE ->
                                Icon(AppIcons.Attach, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Box(
                        Modifier
                            .align(Alignment.TopEnd)
                            .size(20.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surface)
                            .clickable { onRemove(media) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(AppIcons.Close, contentDescription = "Убрать", modifier = Modifier.size(12.dp))
                    }
                }
            }
        }
    }
}

/**
 * A link-preview card (server SHARE attach): image + title + description, opens the URL.
 * [onClick] replaces that action — it is what message picking passes, so a tap picks the message.
 */
@Composable
private fun LinkPreviewCard(
    preview: LinkPreview,
    fg: Color,
    onClick: (() -> Unit)? = null,
    uriHandler: UriHandler,
) {
    Column(
        Modifier
            .padding(top = 2.dp)
            .widthIn(max = 300.dp)
            .clip(RoundedCornerShape(Radius.small))
            .background(fg.copy(alpha = 0.10f))
            .clickable {
                if (onClick != null) {
                    onClick()
                } else {
                    uriHandler.openUriSafely(preview.url)
                }
            },
    ) {
        preview.imageUrl?.let { img ->
            AsyncImage(
                model = img,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().height(120.dp),
            )
        }
        Column(Modifier.padding(horizontal = Spacing.s, vertical = Spacing.xs)) {
            (preview.title ?: preview.url).let {
                Text(it, style = MaterialTheme.typography.labelLarge, color = fg, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            preview.description?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = fg.copy(alpha = 0.8f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * A voice message: play/pause, the server's waveform (bars already played are
 * filled), and the length. Tap along the bar to jump within the clip.
 */
@Composable
private fun VoiceMessageView(
    voice: VoiceAttach,
    fg: Color,
    uiState: VoicePlaybackUiState,
    displayedSeconds: Int,
    progressProvider: () -> Float,
    onClick: () -> Unit,
    onSeek: (Float) -> Unit,
) {
    // Loaded in the player (playing or paused) — the clip has a position to keep.
    val loaded = uiState != VoicePlaybackUiState.NONE
    val durationText = remember(displayedSeconds) { formatVoiceDuration(displayedSeconds) }
    Row(
        Modifier.padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(fg.copy(alpha = 0.15f))
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            when (uiState) {
                // Fetching the clip: nothing to show but a spinner.
                VoicePlaybackUiState.LOADING ->
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = fg)
                VoicePlaybackUiState.PLAYING ->
                    Icon(AppIcons.Pause, contentDescription = "Пауза", tint = fg, modifier = Modifier.size(20.dp))
                else ->
                    Icon(AppIcons.Play, contentDescription = "Воспроизвести", tint = fg, modifier = Modifier.size(20.dp))
            }
        }
        // Tap to jump; no drag handler here on purpose. A horizontal drag detector on
        // this bar competed with the chat's vertical scroll and with the row's
        // swipe-to-reply, which made both unreliable. A tap-only detector consumes
        // nothing until the finger lifts in place, so scrolling and swiping still
        // belong to the list and the row.
        //
        // The touch area is taller than the drawn bar: a 28dp strip is a hard target,
        // and missing it hit the bubble instead.
        val latestOnSeek by rememberUpdatedState(onSeek)
        val seekByTap =
            if (!loaded) {
                Modifier
            } else {
                Modifier.pointerInput(Unit) {
                    detectTapGestures { offset ->
                        latestOnSeek((offset.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f))
                    }
                }
            }
        Box(
            Modifier.width(140.dp).height(40.dp).then(seekByTap),
            contentAlignment = Alignment.Center,
        ) {
            Waveform(voice.waveform, progressProvider, fg, Modifier.fillMaxWidth().height(28.dp))
        }
        Text(
            // Counts up once per second while playing, like every other player.
            durationText,
            style = MaterialTheme.typography.bodySmall,
            color = fg.copy(alpha = 0.7f),
            maxLines = 1,
        )
    }
}

private val DefaultWaveformBars = List(WAVEFORM_BARS) { 0.35f }

/** The amplitude sketch, with the played part filled in. Evaluates [progressProvider] strictly in Draw phase. */
@Composable
private fun Waveform(
    samples: List<Float>,
    progressProvider: () -> Float,
    fg: Color,
    modifier: Modifier,
) {
    val bars =
        remember(samples) {
            if (samples.isEmpty()) DefaultWaveformBars else samples.resample(WAVEFORM_BARS)
        }
    val unplayedColor = remember(fg) { fg.copy(alpha = 0.4f) }
    Spacer(
        modifier.drawBehind {
            val progress = progressProvider()
            val count = bars.size
            val slot = size.width / count
            val barWidth = (slot * 0.55f).coerceAtLeast(1f)
            for (index in 0 until count) {
                val level = bars[index]
                val height = (size.height * level).coerceAtLeast(2f)
                val played = (index + 1f) / count <= progress
                drawRect(
                    color = if (played) fg else unplayedColor,
                    topLeft = Offset(x = index * slot, y = (size.height - height) / 2f),
                    size = Size(barWidth, height),
                )
            }
        },
    )
}

/** Averages [this] down (or stretches it up) to exactly [count] bars without boxing intermediates. */
private fun List<Float>.resample(count: Int): List<Float> {
    if (isEmpty()) return List(count) { 0f }
    return List(count) { i ->
        val start = i * size / count
        val end = ((i + 1) * size / count).coerceAtLeast(start + 1).coerceAtMost(size)
        var sum = 0f
        for (idx in start until end) {
            sum += this[idx]
        }
        sum / (end - start)
    }
}

/** "0:07" / "1:23". */
internal fun formatVoiceDuration(seconds: Int): String = formatElapsedDuration(seconds.toLong())

private const val WAVEFORM_BARS = 28

/** A downloadable file attachment row inside a message bubble (tap to download/open). */
@Composable
private fun FileAttachView(
    file: FileAttach,
    fg: Color,
    downloaded: Boolean,
    /** Non-null while downloading: the fraction fetched so far. */
    progress: Float?,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .clip(RoundedCornerShape(Radius.small))
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(fg.copy(alpha = 0.15f)),
            contentAlignment = Alignment.Center,
        ) {
            if (progress != null) {
                // Determinate as soon as bytes are counted; the size isn't always known.
                if (progress > 0f) {
                    CircularProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = fg,
                    )
                } else {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = fg)
                }
            } else {
                Icon(
                    // A saved file offers to open; an unsaved one, to fetch.
                    if (downloaded) AppIcons.Open else AppIcons.Attach,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Column {
            Text(file.name, style = MaterialTheme.typography.bodyMedium, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val action =
                when {
                    progress != null && progress > 0f -> "Загрузка… ${(progress * 100).toInt()}%"
                    progress != null -> "Загрузка…"
                    downloaded -> "Открыть"
                    else -> "Скачать"
                }
            Text(
                "${formatFileSize(file.size)} · $action",
                style = MaterialTheme.typography.bodySmall,
                color = fg.copy(alpha = 0.7f),
                maxLines = 1,
            )
        }
    }
}

/** Human-readable byte size, e.g. "2.4 МБ". */
internal fun formatFileSize(bytes: Long): String = formatByteCount(bytes)

/** Quoted-message block shown at the top of a reply bubble (author + preview). */
@Composable
private fun ReplyQuote(
    author: String,
    text: String,
    fg: Color,
) {
    // Light text (own bubbles, dark theme) gets a darker well, not a grey veil it can't stand out on.
    val wellColor = if (fg.luminance() > 0.5f) Color.Black.copy(alpha = 0.22f) else fg.copy(alpha = 0.12f)
    val barColor = fg.copy(alpha = 0.7f)
    Column(
        Modifier
            .clip(RoundedCornerShape(Radius.small))
            .background(wellColor)
            .drawBehind {
                drawRect(color = barColor, size = Size(width = 3.dp.toPx(), height = size.height))
            }.padding(start = 3.dp + 6.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
    ) {
        Text(author, style = MaterialTheme.typography.labelLarge, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = fg.copy(alpha = 0.9f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * A poll in its bubble: question, answers (with a bar and share once we voted or it closed),
 * and the voter count. Tapping an answer votes; tapping ours again retracts where revoting is on.
 */
@Composable
private fun PollView(
    poll: com.avenarius.app.model.Poll,
    fg: Color,
    onVote: (Set<Int>) -> Unit,
) {
    val mine = remember(poll) { poll.myAnswerIds() }
    // A multiple-choice poll collects ticks here and sends them once, with «Проголосовать».
    var picks by remember(poll) { mutableStateOf(mine) }
    val choosing = poll.multiple && poll.canChoose
    val results = (poll.voted || poll.closed) && !(choosing && picks != mine)
    Column(Modifier.widthIn(min = 220.dp).padding(vertical = 2.dp)) {
        Text(poll.title, style = MaterialTheme.typography.titleSmall.copy(lineBreak = LineBreak.Paragraph), color = fg)
        Text(
            when {
                poll.closed -> "Опрос завершён"
                else ->
                    listOfNotNull(
                        if (poll.anonymous) "Анонимный опрос" else "Опрос",
                        "несколько ответов".takeIf { poll.multiple },
                    ).joinToString(" · ")
            },
            style = MaterialTheme.typography.bodySmall,
            color = fg.copy(alpha = 0.7f),
        )
        Spacer(Modifier.height(Spacing.xs))
        poll.answers.forEach { a ->
            val share = if (poll.total > 0) a.votes * 100 / poll.total else 0
            val nextVotes = remember(poll, a.id, mine) { poll.votesAfterTapping(a.id, mine) }
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(Radius.small))
                    .clickable(enabled = if (choosing) true else nextVotes != null) {
                        if (choosing) {
                            picks = if (a.id in picks) picks - a.id else picks + a.id
                        } else {
                            nextVotes?.let(onVote)
                        }
                    }.padding(vertical = Spacing.xs),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (results) {
                        Text(
                            "$share%",
                            style = MaterialTheme.typography.labelLarge,
                            color = fg,
                            maxLines = 1,
                            modifier = Modifier.width(40.dp),
                        )
                    } else {
                        val shape = if (poll.multiple) RoundedCornerShape(4.dp) else CircleShape
                        Box(
                            Modifier
                                .size(18.dp)
                                .clip(shape)
                                .then(
                                    if (a.id in picks &&
                                        choosing
                                    ) {
                                        Modifier.background(fg)
                                    } else {
                                        Modifier.border(1.5.dp, fg.copy(alpha = 0.6f), shape)
                                    },
                                ),
                        )
                        Spacer(Modifier.width(Spacing.m))
                    }
                    Text(a.text, style = MaterialTheme.typography.bodyMedium, color = fg, modifier = Modifier.weight(1f))
                    if (a.mine) Icon(AppIcons.CheckCircle, contentDescription = "Ваш голос", tint = fg, modifier = Modifier.size(16.dp))
                }
                if (results) {
                    Box(
                        Modifier
                            .padding(top = Spacing.xs)
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(fg.copy(alpha = 0.15f)),
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(
                                    share / 100f,
                                ).fillMaxHeight()
                                .clip(CircleShape)
                                .background(fg.copy(alpha = if (a.mine) 1f else 0.55f)),
                        )
                    }
                }
            }
        }
        if (choosing && picks != mine && (picks.isNotEmpty() || poll.voted)) {
            TextButton(onClick = { onVote(picks) }, modifier = Modifier.fillMaxWidth()) {
                Text(if (picks.isEmpty()) "Отменить голос" else "Проголосовать", color = fg, maxLines = 1)
            }
        }
        Text(votesLabel(poll.total), style = MaterialTheme.typography.bodySmall, color = fg.copy(alpha = 0.7f))
    }
}

/**
 * A shared place: its coordinates; a tap opens it on a map (OpenStreetMap, which needs no app or
 * account). [onClick] replaces that action — it is what message picking passes, so a tap picks
 * the message.
 */
@Composable
private fun LocationCard(
    place: com.avenarius.app.model.GeoPoint,
    fg: Color,
    onClick: (() -> Unit)? = null,
    uriHandler: UriHandler,
) {
    fun short(v: Double) = ((v * 100_000).roundToLong() / 100_000.0).toString()
    val lat = short(place.latitude)
    val lon = short(place.longitude)
    Row(
        Modifier
            .clip(RoundedCornerShape(Radius.small))
            .background(fg.copy(alpha = 0.10f))
            .clickable {
                if (onClick != null) {
                    onClick()
                } else {
                    uriHandler.openUriSafely("https://www.openstreetmap.org/?mlat=$lat&mlon=$lon#map=16/$lat/$lon")
                }
            }.padding(Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(AppIcons.Location, contentDescription = null, tint = fg, modifier = Modifier.size(28.dp))
        Spacer(Modifier.width(Spacing.s))
        Column {
            Text("Местоположение", style = MaterialTheme.typography.titleSmall, color = fg)
            Text("$lat, $lon", style = MaterialTheme.typography.bodySmall, color = fg.copy(alpha = 0.75f))
        }
        Spacer(Modifier.width(Spacing.s))
        Icon(AppIcons.Open, contentDescription = "Открыть на карте", tint = fg.copy(alpha = 0.7f), modifier = Modifier.size(16.dp))
    }
}

internal data class AddContactPrompt(
    val userId: Long,
    val initialName: String,
    val phone: String? = null,
)

@Composable
internal fun QuickAddContactDialog(
    initialName: String,
    onDismiss: () -> Unit,
    onConfirm: (firstName: String, lastName: String) -> Unit,
) {
    val trimmed = initialName.trim()
    var first by remember(initialName) { mutableStateOf(trimmed.substringBefore(' ')) }
    var last by remember(initialName) { mutableStateOf(trimmed.substringAfter(' ', "")) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Добавить контакт") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                OutlinedTextField(first, { first = it }, label = { Text("Имя") }, singleLine = true)
                OutlinedTextField(last, { last = it }, label = { Text("Фамилия") }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(first, last) },
                enabled = first.isNotBlank(),
            ) { Text("Добавить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

/** A shared contact: name and phone, «Написать» / «В контакты» for a MAX user and «Скопировать номер». */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ContactCardView(
    card: com.avenarius.app.model.ContactCard,
    fg: Color,
    accent: Color,
    onWriteTo: (UserInfo) -> Unit,
    onOpenProfile: (() -> Unit)? = null,
    onAddToContacts: (() -> Unit)? = null,
    clipboard: ClipboardManager,
) {
    Column(
        Modifier
            .widthIn(min = 200.dp)
            .clip(RoundedCornerShape(Radius.small))
            .background(fg.copy(alpha = 0.10f)),
    ) {
        Row(
            Modifier
                .then(if (onOpenProfile != null) Modifier.clickable(onClick = onOpenProfile) else Modifier)
                .padding(Spacing.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Avatar(card.name, null, 40.dp)
            Spacer(Modifier.width(Spacing.s))
            Column {
                Text(card.name, style = MaterialTheme.typography.titleSmall, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                card.phone?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = fg.copy(alpha = 0.75f)) }
            }
        }
        if (card.userId != 0L || card.phone != null || onAddToContacts != null) {
            HorizontalDivider(color = fg.copy(alpha = 0.12f))
            FlowRow(Modifier.padding(horizontal = Spacing.xs)) {
                val pad = PaddingValues(horizontal = Spacing.s)
                if (card.userId != 0L) {
                    TextButton(onClick = { onWriteTo(UserInfo(card.userId, card.name)) }, contentPadding = pad) {
                        Text("Написать", color = accent, maxLines = 1)
                    }
                }
                if (onAddToContacts != null) {
                    TextButton(onClick = onAddToContacts, contentPadding = pad) {
                        Text("В контакты", color = accent, maxLines = 1)
                    }
                }
                card.phone?.let { phone ->
                    TextButton(onClick = { clipboard.setText(AnnotatedString(phone)) }, contentPadding = pad) {
                        Text("Скопировать номер", color = accent, maxLines = 1)
                    }
                }
            }
        }
    }
}

/** "Нет голосов" / "1 голос" / "3 голоса" / "5 голосов". */
private fun votesLabel(n: Int): String {
    if (n == 0) return "Нет голосов"
    return "$n ${plural(n, "голос", "голоса", "голосов")}"
}

/** A view count the way the official client prints it: 999, 1,3K, 12K, 1,2M. */
internal fun formatViews(n: Int): String {
    fun short(
        value: Int,
        unit: Int,
        suffix: String,
    ): String {
        val tenths = value / (unit / 10)
        return if (tenths >= 100 || tenths % 10 == 0) "${tenths / 10}$suffix" else "${tenths / 10},${tenths % 10}$suffix"
    }
    return when {
        n < 1_000 -> n.toString()
        n < 1_000_000 -> short(n, 1_000, "K")
        else -> short(n, 1_000_000, "M")
    }
}

/** Time + delivery receipt, shown at the trailing edge of a message bubble. */
@Composable
private fun MessageMeta(
    msg: Message,
    isMine: Boolean,
    fg: Color,
    modifier: Modifier = Modifier,
) {
    val metaStyle =
        MaterialTheme.typography.bodySmall.let { base ->
            if (base.fontSize.isSp) base.copy(lineHeight = (base.fontSize.value * 1.15f).sp) else base
        }
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (msg.views > 0) {
            val viewsLabel = remember(msg.views) { formatViews(msg.views) }
            Icon(AppIcons.Visibility, contentDescription = "Просмотры", tint = fg.copy(alpha = 0.7f), modifier = Modifier.size(14.dp))
            Text(viewsLabel, style = metaStyle, color = fg.copy(alpha = 0.7f), maxLines = 1)
        }
        if (msg.edited) Text("изм.", style = metaStyle, color = fg.copy(alpha = 0.7f), maxLines = 1)
        val clockLabel = remember(msg.time) { formatClock(msg.time) }
        Text(clockLabel, style = metaStyle, color = fg.copy(alpha = 0.7f), maxLines = 1)
        if (isMine) {
            val read = msg.status == MessageStatus.READ
            Icon(
                if (read) AppIcons.Read else AppIcons.Delivered,
                contentDescription = if (read) "Прочитано" else "Доставлено",
                // Own bubbles are accent-filled, so "read" is the full-strength glyph, not an accent one.
                tint =
                    if (read && !isMine) {
                        MaterialTheme.colorScheme.primary
                    } else if (read) {
                        fg
                    } else {
                        fg.copy(alpha = 0.6f)
                    },
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** One tappable reaction chip; its background derives from the bubble's [fg], denser for our own. */
@Composable
private fun ReactionChip(
    r: com.avenarius.app.model.Reaction,
    fg: Color,
    onClick: () -> Unit,
) {
    val chipBg = if (r.mine) fg.copy(alpha = 0.30f) else fg.copy(alpha = 0.12f)
    Row(
        Modifier
            .clip(CircleShape)
            .background(chipBg)
            .clickable(onClick = onClick)
            .padding(horizontal = Spacing.s, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Text(r.emoji, style = MaterialTheme.typography.bodyMedium)
        if (r.count > 1) Text("${r.count}", style = MaterialTheme.typography.labelMedium, color = fg, maxLines = 1)
    }
}

/** Strip at the top of the input pill showing which message is being replied to. */

@Composable
private fun VideoNoteView(
    media: MediaAttach,
    state: PlayingVideoNote?,
    onClick: () -> Unit,
) {
    Box(
        Modifier.size(VIDEO_NOTE_SIZE).clip(CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        val url = state?.url
        if (url != null) {
            VideoPlayer(url, Modifier.matchParentSize(), crop = true)
        } else {
            MediaTileImage(
                url = media.url,
                contentDescription = "Видеосообщение",
            )
            if (state != null) {
                // Tapped, waiting for the stream.
                CircularProgressIndicator(modifier = Modifier.size(32.dp), strokeWidth = 3.dp, color = MaterialTheme.colorScheme.onScrim)
            } else {
                Box(
                    Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.53f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        AppIcons.Play,
                        contentDescription = "Воспроизвести",
                        tint = MaterialTheme.colorScheme.onScrim,
                        modifier = Modifier.size(28.dp),
                    )
                }
            }
        }
    }
}

private val VIDEO_NOTE_SIZE = 200.dp

// Past any bubble's height: scrolling to the last item with it lands at the list's very end

private val STICKER_SIZE = 160.dp

/**
 * One button under a bot's message, full width as the official client draws them. Link
 * buttons open their URL (↗ in the corner), callback buttons tell the bot ([busy] while
 * that is on its way); other kinds need more than this client does and stay inert.
 */
@Composable
private fun BotButtonView(
    button: BotButton,
    fg: Color,
    busy: Boolean,
    onPress: () -> Unit,
    modifier: Modifier = Modifier,
    uriHandler: UriHandler,
) {
    val url = button.url
    val active = url != null || button.isCallback
    Box(
        modifier
            .clip(RoundedCornerShape(Radius.small))
            .background(fg.copy(alpha = 0.12f))
            .clickable(enabled = active && !busy) { if (url != null) uriHandler.openUriSafely(url) else onPress() }
            .padding(horizontal = Spacing.l, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = fg)
        } else {
            Text(
                button.text,
                style = MaterialTheme.typography.labelLarge,
                color = fg.copy(alpha = if (active) 1f else 0.55f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
        if (url != null) {
            Icon(
                AppIcons.Open,
                contentDescription = "Ссылка",
                tint = fg.copy(alpha = 0.8f),
                modifier = Modifier.align(Alignment.TopEnd).offset(x = 18.dp, y = (-4).dp).size(12.dp),
            )
        }
    }
}

/** The bar under the header that carries the chat's pinned message. */

private enum class MediaTileState { LOADING, READY, ERROR }

@Composable
private fun BoxScope.MediaTileImage(
    url: String,
    contentDescription: String,
) {
    var state by remember(url) { mutableStateOf(MediaTileState.LOADING) }
    if (state != MediaTileState.READY) {
        MediaTilePlaceholder(loading = state == MediaTileState.LOADING)
    }
    AsyncImage(
        model = url,
        contentDescription = contentDescription,
        contentScale = ContentScale.Crop,
        modifier = Modifier.matchParentSize(),
        onLoading = { state = MediaTileState.LOADING },
        onSuccess = { state = MediaTileState.READY },
        onError = { state = MediaTileState.ERROR },
    )
}

/**
 * Fills a media tile while its image is being fetched (or if the fetch failed), so
 * a message with several photos shows its layout and progress straight away rather
 * than an empty bubble.
 */
@Composable
private fun MediaTilePlaceholder(loading: Boolean) {
    var showSpinner by remember { mutableStateOf(false) }
    if (loading) {
        LaunchedEffect(Unit) {
            delay(120)
            showSpinner = true
        }
    }
    Box(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)),
        contentAlignment = Alignment.Center,
    ) {
        if (loading) {
            if (showSpinner) {
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    strokeWidth = 2.5.dp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            Text(
                "Не удалось загрузить",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun MediaThumbnail(
    media: MediaAttach,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(Radius.medium)
    // The server reports the dimensions, so the tile can take its final shape before
    // the bytes arrive — no blank bubble, and no reflow once the image lands. Without
    // them, fall back to a minimum height so the placeholder still has a box to fill.
    val size =
        if (media.width > 0 && media.height > 0) {
            Modifier.width(260.dp).aspectRatio(media.width.toFloat() / media.height)
        } else {
            Modifier.size(width = 260.dp, height = 140.dp)
        }
    Box(modifier = size.clip(shape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        MediaTileImage(
            url = media.url,
            contentDescription = if (media.type == MediaType.VIDEO) "Видео" else "Фото",
        )
        if (media.type == MediaType.VIDEO) {
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.53f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    AppIcons.Play,
                    contentDescription = "Воспроизвести",
                    tint = MaterialTheme.colorScheme.onScrim,
                    modifier = Modifier.size(28.dp),
                )
            }
            if (media.durationSec > 0) {
                Text(
                    formatDuration(media.durationSec),
                    color = MaterialTheme.colorScheme.onScrim,
                    style = MaterialTheme.typography.labelSmall,
                    modifier =
                        Modifier
                            .align(Alignment.BottomEnd)
                            .padding(Spacing.s)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.53f))
                            .padding(horizontal = Spacing.s, vertical = 2.dp),
                )
            }
        }
    }
}

/** "m:ss" (or "h:mm:ss") for a video-length badge. */
internal fun formatDuration(totalSec: Int): String = formatElapsedDuration(totalSec.toLong(), includeHours = true)

@Composable
internal fun ServiceMessageChip(
    text: String,
    modifier: Modifier = Modifier,
) {
    val baseStyle = MaterialTheme.typography.labelMedium
    val chipStyle = remember(baseStyle) { baseStyle.copy(lineBreak = LineBreak.Paragraph) }
    Row(
        modifier.fillMaxWidth().padding(vertical = Spacing.xs, horizontal = Spacing.l),
        horizontalArrangement = Arrangement.Center,
    ) {
        Text(
            text,
            style = chipStyle,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier =
                Modifier
                    .clip(RoundedCornerShape(Radius.medium))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .padding(horizontal = Spacing.s, vertical = 2.dp),
        )
    }
}

/** Builds a human-readable Russian label for a group service event. */
private fun serviceMessageText(
    service: ServiceEvent,
    contacts: Map<Long, String>,
    myId: Long,
): String {
    fun name(id: Long) = if (id == myId) "Вы" else contacts[id] ?: "Пользователь"
    val actor = name(service.actorId)
    val targets = service.userIds.joinToString(", ") { name(it) }
    return when (service.event) {
        "new" -> "$actor создал(а) группу"
        "add" -> if (targets.isNotBlank()) "$actor добавил(а): $targets" else "$actor добавил(а) участника"
        "remove" -> if (targets.isNotBlank()) "$actor исключил(а): $targets" else "$actor исключил(а) участника"
        "join" -> "$actor присоединил(ся/ась) к группе"
        "leave" -> "$actor покинул(а) группу"
        "title" -> if (service.title != null) "$actor изменил(а) название на «${service.title}»" else "$actor изменил(а) название"
        "icon" -> "$actor изменил(а) фото группы"
        "pin" -> "$actor закрепил(а) сообщение"
        "unpin" -> "$actor открепил(а) сообщение"
        "hello" -> "$actor теперь в MAX"
        "joinByLink" -> "$actor присоединил(ся/ась) по ссылке"
        "call" -> service.message ?: "Звонок"
        // "system" (e.g. the "Теперь в MAX!" greeting) and any unmapped event carry
        // ready-made server text — prefer it over a generic fallback.
        else -> service.message ?: "$actor обновил(а) чат"
    }
}

@Composable
internal fun NewMessagesDivider() {
    ServiceMessageChip("Новые сообщения")
}

/** Incoming bubbles (and the input pill): a raised neutral tone that reads on the plain backdrop. */
@Composable
internal fun incomingBubbleColor(): Color =
    // Light pages are grey, so incoming bubbles are white there; dark ones sit a step above the page.
    MaterialTheme.colorScheme.run { if (isLightTheme()) surfaceContainer else surfaceContainerHigh }

/** Message text: paragraph-balanced breaks, hyphenation, and compact line height without shrinking font size. */
@Composable
internal fun MessageTextStyle(): TextStyle {
    val base = MaterialTheme.typography.bodyLarge
    val tightLineHeight = if (base.fontSize.isSp) (base.fontSize.value * 1.25f).sp else base.lineHeight
    return base.copy(lineHeight = tightLineHeight, lineBreak = LineBreak.Paragraph, hyphens = Hyphens.Auto)
}
