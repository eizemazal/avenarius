package com.avenarius.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.avenarius.app.data.SpreadsheetMatch
import com.avenarius.app.model.Message
import com.avenarius.app.model.PendingAttach
import com.avenarius.app.model.PickedKind
import com.avenarius.app.model.TextSpan
import com.avenarius.app.model.UploadState
import com.avenarius.app.model.UserInfo
import com.avenarius.app.model.previewLabel
import com.avenarius.app.ui.AppIcons
import com.avenarius.app.ui.MediaViewer
import com.avenarius.app.ui.PlatformBackHandler
import com.avenarius.app.ui.VideoPlayer
import com.avenarius.app.ui.components.AppSheet
import com.avenarius.app.ui.components.Avatar
import com.avenarius.app.ui.components.PillTextField
import com.avenarius.app.ui.components.SheetAction
import com.avenarius.app.ui.components.SheetLoadingSpinner
import com.avenarius.app.ui.components.spanStyleOf
import com.avenarius.app.ui.components.tileColor
import com.avenarius.app.ui.formatDay
import com.avenarius.app.ui.theme.Radius
import com.avenarius.app.ui.theme.Spacing
import com.avenarius.app.ui.theme.onScrim
import com.avenarius.app.ui.theme.outgoingBubbleColor
import com.avenarius.app.util.formatElapsedDuration
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun ReplyBanner(
    msg: Message,
    contacts: Map<Long, String>,
    myId: Long,
    onCancel: () -> Unit,
) {
    ComposerBanner(
        AppIcons.Reply,
        if (msg.senderId == myId) "Вы" else contacts[msg.senderId] ?: "Сообщение",
        msg.previewLabel().ifBlank { "Вложение" },
        onCancel,
    )
}

/** Strip at the top of the input pill while editing a message. */
@Composable
internal fun EditBanner(
    text: String,
    onCancel: () -> Unit,
) {
    ComposerBanner(AppIcons.Edit, "Редактирование", text.ifBlank { "Сообщение" }, onCancel)
}

@Composable
internal fun ComposerBanner(
    icon: Painter,
    title: String,
    text: String,
    onCancel: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(start = Spacing.m, end = Spacing.xs, top = Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = cs.primary, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(Spacing.m))
        Box(
            Modifier
                .width(3.dp)
                .height(32.dp)
                .clip(CircleShape)
                .background(cs.primary),
        )
        Spacer(Modifier.width(Spacing.s))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.labelLarge, color = cs.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                text,
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onCancel, modifier = Modifier.size(40.dp)) {
            Icon(AppIcons.Close, contentDescription = "Отменить", modifier = Modifier.size(20.dp))
        }
    }
}

internal val QuickReactions = listOf("❤️", "👍", "🤣", "😱", "🥰", "🔥", "😢")

private val MoreReactions = listOf("👏", "😄", "😘", "🙏", "💯", "🎉", "😡", "🤔", "👎", "🤝", "😍", "🤯", "😭", "👀", "✅", "💔")

private val ExtraReactions = listOf("🤩", "😎", "🙌", "💪", "🥳", "✨", "🫡", "😴", "🚀")

/**
 * Floating context menu shown when a message is tapped: an (expandable) reactions
 * bar on top, then the actions. It springs in over a dimmed conversation; tapping
 * the backdrop dismisses it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MessageContextMenu(
    message: Message,
    canEdit: Boolean,
    isMine: Boolean,
    /** Whether this message can show a "who read" entry (our message in a group). */
    canShowReadBy: Boolean = false,
    /** How many members have read it; null when unknown (no read data yet). */
    readByCount: Int? = null,
    onDismiss: () -> Unit,
    onReact: (String) -> Unit,
    onReply: () -> Unit,
    onForward: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onShowReadBy: () -> Unit = {},
    /** The reactions offered first (the server's menu, or the built-in set). */
    quick: List<String> = QuickReactions,
    /** Starts multi-select with this message; null for a message that can't be picked. */
    onSelect: (() -> Unit)? = null,
    /** This message is the chat's pinned one (the item then unpins). */
    pinned: Boolean = false,
    /** Pins (true) / unpins (false); null where we may not pin. */
    onPin: ((Boolean) -> Unit)? = null,
    /** «Реакции»: who reacted; null when nobody has. */
    onShowReactions: (() -> Unit)? = null,
) {
    val clipboard = LocalClipboardManager.current
    var expanded by remember { mutableStateOf(false) }
    // Drop input focus so the soft keyboard closes — otherwise the menu (centered
    // over the whole screen) would sit behind the keyboard.
    val focusManager = LocalFocusManager.current
    PlatformBackHandler(enabled = true, onBack = onDismiss)
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        focusManager.clearFocus()
        appear.animateTo(1f, spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow))
    }
    val cs = MaterialTheme.colorScheme
    val scrimColor = cs.scrim
    val mineEmoji = message.reactions.firstOrNull { it.mine }?.emoji
    Box(
        Modifier
            .fillMaxSize()
            .drawBehind { drawRect(scrimColor, alpha = 0.55f * appear.value.coerceIn(0f, 1f)) }
            .clickable(interactionSource = null, indication = null, onClick = onDismiss)
            .imePadding(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .graphicsLayer {
                    val v = appear.value
                    alpha = v.coerceIn(0f, 1f)
                    scaleX = 0.86f + 0.14f * v
                    scaleY = 0.86f + 0.14f * v
                }.verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.l, vertical = Spacing.xl),
            horizontalAlignment = if (isMine) Alignment.End else Alignment.Start,
        ) {
            // Reactions bar (expandable): a full pill while it is one row.
            Surface(shape = RoundedCornerShape(REACTION_PICK / 2 + Spacing.xs), color = cs.surfaceContainerHigh) {
                Column(Modifier.padding(Spacing.xs).widthIn(max = REACTION_PICK * 8)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        quick.take(7).forEach { emoji -> ReactionPick(emoji, emoji == mineEmoji) { onReact(emoji) } }
                        Box(
                            Modifier
                                .size(
                                    REACTION_PICK,
                                ).clip(CircleShape)
                                .background(cs.surfaceContainerHighest)
                                .clickable { expanded = !expanded },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                AppIcons.ArrowDown,
                                contentDescription = if (expanded) "Свернуть" else "Больше реакций",
                                modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = if (expanded) 180f else 0f },
                            )
                        }
                    }
                    AnimatedVisibility(expanded) {
                        FlowRow {
                            (quick.drop(7) + (MoreReactions + ExtraReactions).filter { it !in quick }).forEach { emoji ->
                                ReactionPick(emoji, emoji == mineEmoji) { onReact(emoji) }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(Spacing.m))
            // What the menu is about: a short quote of the message, in its bubble's colours.
            Surface(
                shape = RoundedCornerShape(Radius.medium),
                color = if (isMine) outgoingBubbleColor() else incomingBubbleColor(),
                contentColor = if (isMine) cs.onPrimary else cs.onSurface,
                modifier = Modifier.widthIn(max = 300.dp),
            ) {
                Text(
                    message.previewLabel().ifBlank { "Сообщение" },
                    style = MaterialTheme.typography.bodyMedium.copy(lineBreak = LineBreak.Paragraph),
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = Spacing.m, vertical = Spacing.s),
                )
            }
            Spacer(Modifier.height(Spacing.m))
            // Action items.
            Surface(shape = RoundedCornerShape(Radius.medium), color = cs.surfaceContainerHigh) {
                Column(Modifier.width(250.dp).padding(vertical = Spacing.xs)) {
                    ContextMenuItem(AppIcons.Reply, "Ответить", onClick = onReply)
                    ContextMenuItem(AppIcons.Forward, "Переслать", onClick = onForward)
                    if (canEdit) {
                        ContextMenuItem(AppIcons.Edit, "Изменить", onClick = onEdit)
                    }
                    if (message.text.isNotBlank()) {
                        ContextMenuItem(AppIcons.Copy, "Копировать") {
                            clipboard.setText(AnnotatedString(message.text))
                            onDismiss()
                        }
                    }
                    onPin?.let { pin ->
                        if (pinned) {
                            ContextMenuItem(AppIcons.Unpin, "Открепить") { pin(false) }
                        } else {
                            ContextMenuItem(AppIcons.Pin, "Закрепить") { pin(true) }
                        }
                    }
                    onSelect?.let { ContextMenuItem(AppIcons.CheckCircle, "Выбрать", onClick = it) }
                    onShowReactions?.let { ContextMenuItem(AppIcons.Heart, "Реакции", onClick = it) }
                    if (canShowReadBy) {
                        val label = if (readByCount == null || readByCount == 0) "Кто прочитал" else "Кто прочитал ($readByCount)"
                        ContextMenuItem(AppIcons.Read, label, onClick = onShowReadBy)
                    }
                    if (isMine || message.service == null) {
                        ContextMenuItem(AppIcons.Delete, "Удалить", danger = true, onClick = onDelete)
                    }
                }
            }
        }
    }
}

// Eight of these (seven emoji and the chevron) fit the bar on a 360dp-wide screen.
private val REACTION_PICK = 38.dp

/** «Реакции»: everyone who reacted to a message, grouped by emoji; rows open the profile. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReactionsSheet(
    byEmoji: Map<String, List<Long>>?,
    myId: Long,
    userInfo: (Long) -> UserInfo,
    onDismiss: () -> Unit,
    onOpenUser: (Long) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    AppSheet(onDismiss) {
        Text("Реакции", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = Spacing.xl, bottom = Spacing.s))
        if (byEmoji == null) {
            SheetLoadingSpinner()
        } else {
            val sortedGroups = remember(byEmoji) { byEmoji.entries.sortedByDescending { it.value.size } }
            LazyColumn(Modifier.heightIn(max = 480.dp), contentPadding = PaddingValues(bottom = Spacing.l)) {
                sortedGroups.forEach { (emoji, users) ->
                    item(key = "e$emoji", contentType = "emoji_header") {
                        Text(
                            "$emoji  ${users.size}",
                            style = MaterialTheme.typography.labelLarge,
                            color = cs.primary,
                            modifier = Modifier.padding(start = Spacing.xl, top = Spacing.m, bottom = Spacing.xs),
                        )
                    }
                    items(users, key = { "e$emoji:$it" }, contentType = { "reaction_user" }) { id ->
                        val info = userInfo(id)
                        val name = if (id == myId) "Вы" else info.name
                        Row(
                            Modifier.fillMaxWidth().clickable { onOpenUser(id) }.padding(horizontal = Spacing.xl, vertical = Spacing.s),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Avatar(name, info.avatarUrl, 40.dp)
                            Spacer(Modifier.width(Spacing.l))
                            Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

/** One emoji in the reaction picker; ours is ringed. */
@Composable
private fun ReactionPick(
    emoji: String,
    mine: Boolean,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(REACTION_PICK)
            .clip(CircleShape)
            .then(if (mine) Modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest) else Modifier)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(emoji, style = MaterialTheme.typography.titleLarge)
    }
}

/**
 * "Who read this message" list, shown over the conversation like the context menu
 * (same scrim + back handling). Rows open the reader's profile.
 */
@Composable
internal fun ReadBySheet(
    readers: List<UserInfo>,
    totalMembers: Int,
    loading: Boolean,
    onDismiss: () -> Unit,
    onOpenUser: (Long) -> Unit,
) {
    val focusManager = LocalFocusManager.current
    DisposableEffect(focusManager) {
        focusManager.clearFocus()
        onDispose {}
    }
    PlatformBackHandler(enabled = true, onBack = onDismiss)
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.6f))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            // Swallow taps so a tap inside the card doesn't dismiss it.
            modifier = Modifier.fillMaxWidth().padding(Spacing.xxl).clickable(enabled = false) {},
            shape = RoundedCornerShape(Radius.medium),
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Column(Modifier.padding(vertical = Spacing.m)) {
                Text(
                    "Кто прочитал",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.xs),
                )
                Text(
                    if (totalMembers > 0) "Прочитали ${readers.size} из $totalMembers" else "Прочитали ${readers.size}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Spacing.l),
                )
                Spacer(Modifier.height(Spacing.s))
                when {
                    loading && readers.isEmpty() -> SheetLoadingSpinner()
                    readers.isEmpty() ->
                        Text(
                            "Пока никто не прочитал",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.m),
                        )
                    else -> {
                        HorizontalDivider()
                        LazyColumn(Modifier.heightIn(max = 360.dp)) {
                            items(readers, key = { it.id }, contentType = { "reader" }) { reader ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable { onOpenUser(reader.id) }
                                        .padding(horizontal = Spacing.l, vertical = Spacing.s),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Avatar(reader.name, reader.avatarUrl, 40.dp)
                                    Spacer(Modifier.width(Spacing.m))
                                    Text(
                                        reader.name,
                                        style = MaterialTheme.typography.bodyLarge,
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

@Composable
private fun ContextMenuItem(
    icon: Painter,
    label: String,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    SheetAction(icon = icon, label = label, danger = danger, horizontalPadding = Spacing.l, minHeight = 48.dp, onClick = onClick)
}

/** The header while searching inside a chat: the field, the hit counter and older/newer steps. */
@Composable
internal fun ChatSearchBar(
    query: String,
    onQuery: (String) -> Unit,
    position: String?,
    nothingFound: Boolean,
    /** History is being paged back to a hit. */
    loading: Boolean = false,
    onOlder: () -> Unit,
    onNewer: () -> Unit,
    onClose: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        // Opened from the ⋮ popup: focus taken while it is still closing is lost, and the
        // first typed text with it.
        delay(250)
        focus.requestFocus()
    }
    Row(
        Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .height(64.dp)
            .padding(horizontal = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onClose) { Icon(AppIcons.Back, contentDescription = "Закрыть поиск") }
        PillTextField(query, onQuery, "Поиск в чате", Modifier.weight(1f), focusRequester = focus)
        if (loading) {
            Spacer(Modifier.width(Spacing.s))
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        }
        Text(
            position ?: if (nothingFound) "нет" else "",
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = Spacing.s),
        )
        IconButton(onClick = onOlder, enabled = position != null, modifier = Modifier.size(40.dp)) {
            Icon(AppIcons.ArrowDown, contentDescription = "Раньше", modifier = Modifier.graphicsLayer { rotationZ = 180f })
        }
        IconButton(onClick = onNewer, enabled = position != null, modifier = Modifier.size(40.dp)) {
            Icon(AppIcons.ArrowDown, contentDescription = "Позже")
        }
    }
}

/** The composer's formatting bar: «Ж», «К», «З̶», «моно» for the selected text, under the field. */
@Composable
internal fun FormatBar(onFormat: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.padding(start = Spacing.m, end = Spacing.m, bottom = Spacing.s), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        // Each label drawn the way its run looks: Ж bold, К italic, З struck through, моно monospace.
        listOf("STRONG" to "Ж", "EMPHASIZED" to "К", "STRIKETHROUGH" to "З", "MONOSPACED" to "моно").forEach { (type, label) ->
            Text(
                AnnotatedString(label, spanStyleOf(type) ?: SpanStyle()),
                style = MaterialTheme.typography.labelLarge,
                color = cs.onSurface,
                modifier =
                    Modifier
                        .clip(CircleShape)
                        .background(cs.surfaceContainerHighest)
                        .clickable { onFormat(type) }
                        .padding(horizontal = Spacing.m, vertical = Spacing.xs),
            )
        }
    }
}

/** Shows the composer's formatting runs in the field itself (the text is unchanged). */
internal fun spansShown(spans: List<TextSpan>): VisualTransformation =
    if (spans.isEmpty()) {
        VisualTransformation.None
    } else {
        VisualTransformation { text ->
            val ranges =
                spans.mapNotNull { s ->
                    val start = s.from.coerceIn(0, text.length)
                    val end = (s.from + s.length).coerceIn(start, text.length)
                    spanStyleOf(s.type)?.takeIf { end > start }?.let { AnnotatedString.Range(it, start, end) }
                }
            TransformedText(AnnotatedString(text.text, spanStyles = ranges), OffsetMapping.Identity)
        }
    }

/** The pulsing red dot of an ongoing recording. */
@Composable
internal fun RecordingDot() {
    val pulse = rememberInfiniteTransition(label = "rec")
    val alpha by pulse.animateFloat(1f, 0.25f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "recAlpha")
    Box(
        Modifier
            .size(10.dp)
            .graphicsLayer { this.alpha = alpha }
            .background(MaterialTheme.colorScheme.error, CircleShape),
    )
}

/** Isolated 1-second elapsed timer for voice recording so ticks don't recompose [ChatScreen]. */
@Composable
internal fun RecordingTimerText(color: Color) {
    var recordedSeconds by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            recordedSeconds++
        }
    }
    Text(
        formatElapsedDuration(recordedSeconds.toLong()),
        style = MaterialTheme.typography.titleMedium,
        color = color,
    )
}

/**
 * Floating date chip (top-center): the day of the top-most visible message, shown only while
 * scrolling and fading out when the list settles. Isolated so scroll-state reads never recompose [ChatScreen].
 */
@Composable
internal fun BoxScope.FloatingDateChip(
    listState: LazyListState,
    messages: List<Message>,
    bubbleColor: Color,
) {
    val latestMessages = rememberUpdatedState(messages)
    val topDayLabel by remember(listState) {
        derivedStateOf {
            latestMessages.value
                .getOrNull(listState.firstVisibleItemIndex)
                ?.time
                ?.let(::formatDay)
        }
    }
    val visible by remember(listState) {
        derivedStateOf { listState.isScrollInProgress && topDayLabel != null }
    }
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier.align(Alignment.TopCenter).padding(top = Spacing.s),
    ) {
        Surface(shape = CircleShape, color = bubbleColor) {
            Text(
                topDayLabel ?: "",
                modifier = Modifier.padding(horizontal = Spacing.m, vertical = Spacing.xs),
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
            )
        }
    }
}

/**
 * Jump-to-latest button (bottom-right), shown only while the newest bubble is out of sight so it
 * never covers its time and ticks. Isolated so `layoutInfo` reads stay in this leaf composable.
 */
@Composable
internal fun BoxScope.JumpToLatestButton(
    listState: LazyListState,
    messagesCount: Int,
    bubbleColor: Color,
) {
    val scrollScope = rememberCoroutineScope()
    val latestCount = rememberUpdatedState(messagesCount)
    val notAtBottom by remember(listState) {
        derivedStateOf {
            val info = listState.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: 0) < info.totalItemsCount - 1
        }
    }
    AnimatedVisibility(
        visible = notAtBottom,
        enter = fadeIn() + scaleIn(),
        exit = fadeOut() + scaleOut(),
        modifier = Modifier.align(Alignment.BottomEnd).padding(end = Spacing.m, bottom = Spacing.m),
    ) {
        Surface(
            onClick = {
                scrollScope.launch {
                    listState.animateScrollToItem((latestCount.value - 1).coerceAtLeast(0), END_OFFSET)
                }
            },
            shape = CircleShape,
            color = bubbleColor,
            shadowElevation = 2.dp,
            modifier = Modifier.size(44.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    AppIcons.ArrowDown,
                    contentDescription = "К последним сообщениям",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}

/** The attach picker: a sheet of big round shortcuts. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AttachSheet(
    onDismiss: () -> Unit,
    onGallery: () -> Unit,
    onFile: () -> Unit,
    /** Null where the platform has no camera capture. */
    onPhoto: (() -> Unit)?,
    onVideo: (() -> Unit)?,
    /** Null where a poll can't be sent. */
    onPoll: (() -> Unit)? = null,
) {
    AppSheet(onDismiss) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.m).padding(top = Spacing.xs, bottom = Spacing.xl),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            AttachOption(AppIcons.Image, "Галерея", tileColor(0f)) {
                onDismiss()
                onGallery()
            }
            onPhoto?.let {
                AttachOption(AppIcons.Camera, "Камера", tileColor(-70f)) {
                    onDismiss()
                    it()
                }
            }
            onVideo?.let {
                AttachOption(AppIcons.Video, "Видео", tileColor(70f)) {
                    onDismiss()
                    it()
                }
            }
            AttachOption(AppIcons.Document, "Файл", tileColor(150f)) {
                onDismiss()
                onFile()
            }
            onPoll?.let {
                AttachOption(AppIcons.Poll, "Опрос", tileColor(220f)) {
                    onDismiss()
                    it()
                }
            }
        }
    }
}

@Composable
private fun AttachOption(
    icon: Painter,
    label: String,
    tile: Color,
    onClick: () -> Unit,
) {
    Column(
        Modifier.clip(RoundedCornerShape(Radius.medium)).clickable(onClick = onClick).padding(Spacing.s),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        Box(Modifier.size(56.dp).clip(CircleShape).background(tile), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(28.dp))
        }
        Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

/** A small icon + label action on a still-sending bubble (retry / cancel). */
@Composable
internal fun PendingAction(
    icon: Painter,
    label: String,
    fg: Color,
    onClick: () -> Unit,
) {
    Row(
        Modifier.clip(RoundedCornerShape(Radius.small)).clickable(onClick = onClick).padding(vertical = Spacing.xs, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(Spacing.xs))
        Text(label, style = MaterialTheme.typography.labelLarge, color = fg, maxLines = 1)
    }
}

/**
 * An attachment that is still going up: its local thumbnail, dimmed, with a
 * progress ring over it — or a retry-less failure marker if the upload broke.
 */
@Composable
internal fun PendingThumbnail(item: PendingAttach) {
    val shape = RoundedCornerShape(Radius.medium)
    val failed = item.state == UploadState.FAILED
    Box(
        Modifier.width(260.dp).heightIn(min = 120.dp, max = 320.dp).clip(shape),
        contentAlignment = Alignment.Center,
    ) {
        if (item.kind == PickedKind.FILE) {
            // Files have no image to show; the icon stands in for the thumbnail.
            Box(Modifier.matchParentSize().background(MaterialTheme.colorScheme.surfaceVariant))
            Icon(
                AppIcons.Attach,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(40.dp),
            )
        } else {
            AsyncImage(
                model = item.preview,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        }
        // Scrim, so a light photo doesn't swallow the indicator.
        Box(Modifier.matchParentSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.4f)))
        when {
            failed ->
                Text("Не отправлено", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onScrim)
            // A closed ring with a tick: this one is up, and the message is only
            // waiting on its siblings.
            item.state == UploadState.DONE ->
                Box(contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        progress = { 1f },
                        modifier = Modifier.size(32.dp),
                        strokeWidth = 3.dp,
                        color = MaterialTheme.colorScheme.onScrim,
                    )
                    Icon(
                        AppIcons.Delivered,
                        contentDescription = "Загружено",
                        tint = MaterialTheme.colorScheme.onScrim,
                        modifier = Modifier.size(16.dp),
                    )
                }
            item.state == UploadState.UPLOADING && item.progress > 0f ->
                CircularProgressIndicator(
                    progress = { item.progress },
                    modifier = Modifier.size(32.dp),
                    strokeWidth = 3.dp,
                    color = MaterialTheme.colorScheme.onScrim,
                )
            else ->
                CircularProgressIndicator(
                    modifier = Modifier.size(32.dp),
                    strokeWidth = 3.dp,
                    color = MaterialTheme.colorScheme.onScrim,
                )
        }
    }
}

/** Large scroll offset (clamped by LazyListState) so tall posts land at their bottom edge. */
internal const val END_OFFSET = 100_000

internal suspend fun androidx.compose.foundation.lazy.LazyListState.scrollToEnd(lastIndex: Int) = scrollToItem(lastIndex, END_OFFSET)

internal fun Message.listKey(): Any = id ?: cid ?: time

/** Whether the list follows a message appended at the end: our own send always, others only near the bottom. */
internal fun followAppended(
    mine: Boolean,
    lastVisible: Int,
    prevSize: Int,
): Boolean = mine || lastVisible >= prevSize - 2

/** Whether older history came in before the message the list was anchored on ([anchorKey], set when paging back). */
internal fun olderPrepended(
    firstKey: Any,
    anchorKey: Any?,
): Boolean = anchorKey != null && firstKey != anchorKey

@Composable
internal fun PinnedBar(
    message: Message,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val divider = cs.outlineVariant
    Row(
        Modifier
            .fillMaxWidth()
            .drawBehind { drawRect(divider, size = Size(size.width, 1.dp.toPx())) }
            .clickable(onClick = onClick)
            .padding(horizontal = Spacing.l, vertical = Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(3.dp)
                .height(32.dp)
                .clip(CircleShape)
                .background(cs.primary),
        )
        Spacer(Modifier.width(Spacing.m))
        Column(Modifier.weight(1f)) {
            Text(
                "Закреплённое сообщение",
                style = MaterialTheme.typography.labelLarge,
                color = cs.primary,
                maxLines = 1,
            )
            Text(
                message.previewLabel().replace('\n', ' '),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(Spacing.m))
        Icon(AppIcons.Pin, contentDescription = null, tint = cs.onSurfaceVariant, modifier = Modifier.size(20.dp))
    }
}

/** Automatic lookup strip shown under the chat header when messages match spreadsheet rows. */
@Composable
internal fun SpreadsheetContextBar(
    matches: List<SpreadsheetMatch>,
    onClick: () -> Unit,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val divider = cs.outlineVariant
    val top = matches.first()
    val heading =
        if (matches.size == 1) {
            "Таблица · ${top.sheetName} (#${top.rowNumber})"
        } else {
            "Таблица · найдено совпадений: ${matches.size}"
        }
    Row(
        Modifier
            .fillMaxWidth()
            .drawBehind { drawRect(divider, size = Size(size.width, 1.dp.toPx())) }
            .clickable(onClick = onClick)
            .padding(start = Spacing.l, end = Spacing.xs, top = Spacing.xs, bottom = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            AppIcons.Document,
            contentDescription = null,
            tint = cs.primary,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(Spacing.m))
        Column(Modifier.weight(1f)) {
            Text(
                heading,
                style = MaterialTheme.typography.labelLarge,
                color = cs.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                top.formatSummary(includeSheet = false),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
            Icon(
                AppIcons.Close,
                contentDescription = "Скрыть подсказку таблицы",
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/** The header while messages are being picked: the count and what can be done with them. */
@Composable
internal fun SelectionBar(
    count: Int,
    onClose: () -> Unit,
    /** Null when none of the picked messages has text. */
    onCopy: (() -> Unit)?,
    onForward: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .height(64.dp)
            .padding(horizontal = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onClose) { Icon(AppIcons.Close, contentDescription = "Отменить выбор") }
        Text(
            "Выбрано: $count",
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = Spacing.xs),
        )
        if (onCopy != null) IconButton(onClick = onCopy) { Icon(AppIcons.Copy, contentDescription = "Копировать") }
        IconButton(onClick = onForward) { Icon(AppIcons.Forward, contentDescription = "Переслать") }
        IconButton(onClick = onDelete) {
            Icon(AppIcons.Delete, contentDescription = "Удалить", tint = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
internal fun MediaViewerOverlay(
    viewer: MediaViewer,
    canForward: Boolean,
    onDownload: () -> Unit,
    onForward: () -> Unit,
    onShare: () -> Unit,
    onGalleryPage: (Int) -> Unit,
    onClose: () -> Unit,
) {
    PlatformBackHandler(enabled = true, onBack = onClose)
    var menuOpen by remember { mutableStateOf(false) }
    Box(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.95f)).clickable(onClick = onClose),
        contentAlignment = Alignment.Center,
    ) {
        when (viewer) {
            is MediaViewer.Loading -> CircularProgressIndicator(color = MaterialTheme.colorScheme.onScrim)
            is MediaViewer.Image ->
                if (viewer.gallery.size > 1) {
                    val gallery = viewer.gallery
                    val pager =
                        rememberPagerState(initialPage = gallery.indexOf(viewer.copy(gallery = emptyList())).coerceAtLeast(0)) {
                            gallery.size
                        }
                    LaunchedEffect(pager) { snapshotFlow { pager.settledPage }.collect(onGalleryPage) }
                    HorizontalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1) { ZoomableImage(gallery[it].url) }
                } else {
                    ZoomableImage(viewer.url)
                }
            is MediaViewer.Video -> VideoPlayer(viewer.url, Modifier.fillMaxWidth().heightIn(max = 480.dp))
        }
        Row(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top = 8.dp, end = 4.dp)) {
            // The action menu needs a loaded URL (download/share/forward target).
            if (viewer.url != null) {
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(AppIcons.More, contentDescription = "Действия", tint = MaterialTheme.colorScheme.onScrim)
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Сохранить") },
                            onClick = {
                                menuOpen = false
                                onDownload()
                            },
                        )
                        if (canForward) {
                            DropdownMenuItem(
                                text = { Text("Переслать") },
                                onClick = {
                                    menuOpen = false
                                    onForward()
                                },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Поделиться") },
                            onClick = {
                                menuOpen = false
                                onShare()
                            },
                        )
                    }
                }
            }
            IconButton(onClick = onClose) {
                Icon(AppIcons.Close, contentDescription = "Закрыть", tint = MaterialTheme.colorScheme.onScrim)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class) // transformable(canPan)
@Composable
private fun ZoomableImage(url: String) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val transform =
        rememberTransformableState { zoom, pan, _ ->
            scale = (scale * zoom).coerceIn(1f, 5f)
            offset = if (scale == 1f) Offset.Zero else offset + pan
        }
    AsyncImage(
        model = url,
        contentDescription = null,
        contentScale = ContentScale.Fit,
        modifier =
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                }
                // One-finger drags pan only a zoomed photo; otherwise they're left to the pager's swipe.
                .transformable(transform, canPan = { scale > 1f }),
    )
}
