package com.avenarius.app.ui.screens

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.avenarius.app.model.Message
import com.avenarius.app.ui.AppIcons
import com.avenarius.app.ui.theme.Spacing

/** Non-overlapping dismissible banner shown above the message list when a chat action fails. */
@Composable
internal fun ChatErrorBanner(
    error: String?,
    onDismiss: () -> Unit,
) {
    if (error == null) return
    val cs = MaterialTheme.colorScheme
    Surface(
        color = cs.errorContainer,
        contentColor = cs.onErrorContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = Spacing.l, end = Spacing.xs, top = Spacing.xs, bottom = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                error,
                style = MaterialTheme.typography.bodySmall,
                color = cs.onErrorContainer,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                Icon(
                    AppIcons.Close,
                    contentDescription = "Закрыть ошибку",
                    tint = cs.onErrorContainer,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

/** Structural bucket for LazyColumn slot reuse so complex media/voice rows aren't recycled into plain text bubbles. */
internal fun messageContentType(m: Message): String =
    when {
        m.service != null -> "service"
        m.stickerUrl != null -> "sticker"
        m.media.size == 1 && m.media.single().isVideoNote -> "video_note"
        m.voice != null -> "voice"
        m.poll != null -> "poll"
        m.media.isNotEmpty() || m.pending.isNotEmpty() -> "media"
        m.files.isNotEmpty() -> "file"
        m.linkPreview != null || m.location != null || m.contact != null || m.buttons.isNotEmpty() -> "rich"
        m.replyTo != null -> "reply_text"
        else -> "text"
    }
