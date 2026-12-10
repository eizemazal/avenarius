package com.avenarius.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.avenarius.app.model.Chat
import com.avenarius.app.model.UserInfo
import com.avenarius.app.model.isSavedMessages
import com.avenarius.app.ui.AppIcons
import com.avenarius.app.ui.components.CircleIconButton
import com.avenarius.app.ui.components.ConfirmAlertDialog
import com.avenarius.app.ui.components.PillTextField
import com.avenarius.app.ui.components.clickableRow
import com.avenarius.app.ui.plural
import com.avenarius.app.ui.theme.Spacing

/** "Send to…" chat picker shown when media is shared into the app from elsewhere. */
@Composable
internal fun SharePickScreen(
    chats: List<Chat>,
    contacts: List<UserInfo>,
    myId: Long,
    count: Int,
    onPick: (Chat) -> Unit,
    onCancel: () -> Unit,
) {
    // Confirm the destination by name before actually sending.
    var confirmTarget by remember { mutableStateOf<Chat?>(null) }
    confirmTarget?.let { target ->
        ConfirmAlertDialog(
            onDismiss = { confirmTarget = null },
            title = "Отправить?",
            text =
                if (count > 1) {
                    "Отправить $count ${plural(count, "вложение", "вложения", "вложений")} в «${target.title}»?"
                } else {
                    "Отправить в «${target.title}»?"
                },
            confirmLabel = "Отправить",
            onConfirm = { onPick(target) },
            confirmColor = MaterialTheme.colorScheme.primary,
        )
    }
    var query by remember { mutableStateOf("") }
    val shown =
        remember(chats, query) {
            val q = query.trim()
            if (q.isEmpty()) chats else chats.filter { it.title.contains(q, ignoreCase = true) }
        }
    val contactAvatars = remember(contacts) { contacts.associate { it.id to it.avatarUrl } }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.m, vertical = Spacing.s), verticalAlignment = Alignment.CenterVertically) {
            CircleIconButton(AppIcons.Close, "Отмена", onCancel, size = 48.dp, container = MaterialTheme.colorScheme.surfaceContainer)
            Spacer(Modifier.width(Spacing.m))
            Text(
                if (count > 1) "Отправить ($count) в…" else "Отправить в…",
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        PillTextField(query, { query = it }, "Поиск", Modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.xs))
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding =
                PaddingValues(
                    top = Spacing.xs,
                    bottom =
                        Spacing.l + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
                ),
        ) {
            items(shown, key = { it.id }, contentType = { "chat" }) { chat ->
                val avatarUrl = chatAvatar(chat, myId, contactAvatar = contactAvatars::get)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickableRow { confirmTarget = chat }
                        .padding(horizontal = Spacing.l, vertical = Spacing.s),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ChatAvatar(chat.isSavedMessages, chat.title, avatarUrl, 48.dp)
                    Spacer(Modifier.width(Spacing.m))
                    Column(Modifier.weight(1f)) {
                        Text(chat.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                        chat.lastMessageText?.let { raw ->
                            val preview = remember(raw) { raw.replace('\n', ' ') }
                            Text(
                                preview,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}
