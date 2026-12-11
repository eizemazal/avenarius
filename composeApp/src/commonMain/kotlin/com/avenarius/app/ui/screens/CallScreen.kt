package com.avenarius.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.avenarius.app.model.CallState
import com.avenarius.app.model.CallStatus
import com.avenarius.app.net.CallEngine
import com.avenarius.app.ui.AppIcons
import com.avenarius.app.ui.CallVideoRenderer
import com.avenarius.app.ui.components.Avatar
import com.avenarius.app.ui.nowMillis
import com.avenarius.app.ui.shareText
import com.avenarius.app.ui.theme.Radius
import com.avenarius.app.ui.theme.Spacing
import com.avenarius.app.util.formatElapsedDuration
import kotlinx.coroutines.delay

/**
 * The full-screen in-call UI: remote video (or an avatar with ringing halo for audio calls),
 * a local self-view PiP, the peer's name + primary status/timer + detailed connection stage,
 * and the control bar (speaker, mic, camera, switch-camera, hang-up). When the call has ended
 * it shows the reason and a close button.
 */
@Composable
internal fun CallScreen(
    call: CallState,
    engine: CallEngine?,
    onHangup: () -> Unit,
    onToggleMic: () -> Unit,
    onToggleCamera: () -> Unit,
    onSwitchCamera: () -> Unit,
    onDismiss: () -> Unit,
    onToggleSpeaker: () -> Unit = {},
    nowMs: () -> Long = ::nowMillis,
) {
    // Once the call ends, show the reason briefly then dismiss the screen automatically.
    if (call.status == CallStatus.ENDED) {
        LaunchedEffect(call.conversationId, call.status) {
            delay(1500)
            onDismiss()
        }
    }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize()) {
            // Any call can carry video (you can switch it on mid-call), so drive the UI
            // off the live media state, not the call's initial kind.
            val showRemoteVideo = call.media.remoteVideoActive && call.status == CallStatus.ACTIVE

            if (showRemoteVideo) {
                CallVideoRenderer(engine = engine, local = false, modifier = Modifier.fillMaxSize())
            } else {
                // Audio call, or video not yet flowing: centered avatar with visual ringing/connecting halo.
                Column(
                    Modifier.fillMaxSize().padding(top = 128.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val showHalo = call.status == CallStatus.DIALING || call.status == CallStatus.CONNECTING
                    val primary = MaterialTheme.colorScheme.primary
                    Box(
                        modifier =
                            Modifier
                                .size(176.dp)
                                .then(
                                    if (showHalo) {
                                        Modifier.border(
                                            width = 1.5.dp,
                                            color = primary.copy(alpha = if (call.ringingPeer) 0.35f else 0.16f),
                                            shape = CircleShape,
                                        )
                                    } else {
                                        Modifier
                                    },
                                ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .size(152.dp)
                                    .then(
                                        if (showHalo) {
                                            Modifier.border(
                                                width = 2.dp,
                                                color = primary.copy(alpha = if (call.ringingPeer) 0.65f else 0.32f),
                                                shape = CircleShape,
                                            )
                                        } else {
                                            Modifier
                                        },
                                    ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Avatar(call.peerName ?: "?", call.peerAvatarUrl, 128.dp)
                        }
                    }
                }
            }

            // Header: peer name + primary status + live stage pill.
            Column(
                Modifier.fillMaxWidth().padding(top = 40.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    call.peerName ?: "Звонок",
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.headlineSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = Spacing.xl),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    statusText(call, nowMs),
                    color =
                        when {
                            call.status == CallStatus.ENDED && call.endReason != null -> MaterialTheme.colorScheme.error
                            call.ringingPeer || call.status == CallStatus.ACTIVE -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    style = MaterialTheme.typography.titleMedium,
                )
                val progress = call.progressText
                if (!progress.isNullOrBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.9f),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (call.ringingPeer) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.tertiary
                                        },
                                    ),
                            )
                            Text(
                                progress,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            // Local self-view PiP, shown whenever our camera is on.
            if (call.media.cameraEnabled && call.status != CallStatus.ENDED) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = Spacing.l, bottom = 124.dp)
                        .width(108.dp)
                        .aspectRatio(3f / 4f)
                        .clip(RoundedCornerShape(Radius.medium))
                        .background(MaterialTheme.colorScheme.scrim),
                ) {
                    CallVideoRenderer(engine = engine, local = true, modifier = Modifier.fillMaxSize(), mirror = true)
                }
            }

            // Controls.
            if (call.status == CallStatus.ENDED) {
                Row(
                    Modifier.align(Alignment.BottomCenter).padding(bottom = 48.dp),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    RoundCallButton(
                        icon = AppIcons.Close,
                        bg = MaterialTheme.colorScheme.surfaceContainerHighest,
                        onClick = onDismiss,
                        contentDescription = "Закрыть",
                    )
                }
            } else {
                val fiveButtons = call.media.cameraEnabled
                val buttonSize = if (fiveButtons) 56.dp else 60.dp
                val buttonSpacing = if (fiveButtons) Spacing.m else Spacing.l
                Row(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = 48.dp),
                    horizontalArrangement = Arrangement.spacedBy(buttonSpacing, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RoundCallButton(
                        icon = if (call.media.speakerOn) AppIcons.SpeakerOn else AppIcons.SpeakerOff,
                        bg =
                            if (call.media.speakerOn) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHighest
                            },
                        tint =
                            if (call.media.speakerOn) {
                                MaterialTheme.colorScheme.surface
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        onClick = onToggleSpeaker,
                        contentDescription = "Динамик",
                        size = buttonSize,
                    )
                    RoundCallButton(
                        icon = if (call.media.micEnabled) AppIcons.Mic else AppIcons.MicOff,
                        bg =
                            if (call.media.micEnabled) {
                                MaterialTheme.colorScheme.surfaceContainerHighest
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        tint = if (call.media.micEnabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surface,
                        onClick = onToggleMic,
                        contentDescription = "Микрофон",
                        size = buttonSize,
                    )
                    if (call.isGroup) {
                        call.inviteUrl?.let { link ->
                            RoundCallButton(
                                icon = AppIcons.Share,
                                bg = MaterialTheme.colorScheme.surfaceContainerHighest,
                                tint = MaterialTheme.colorScheme.onSurface,
                                onClick = { shareText(link) },
                                contentDescription = "Поделиться ссылкой на звонок",
                                size = buttonSize,
                            )
                        }
                    } else {
                        RoundCallButton(
                            icon = if (call.media.cameraEnabled) AppIcons.Video else AppIcons.VideoOff,
                            bg =
                                if (call.media.cameraEnabled) {
                                    MaterialTheme.colorScheme.surfaceContainerHighest
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                            tint = if (call.media.cameraEnabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surface,
                            onClick = onToggleCamera,
                            contentDescription = "Камера",
                            size = buttonSize,
                        )
                    }
                    if (call.media.cameraEnabled) {
                        RoundCallButton(
                            icon = AppIcons.SwitchCamera,
                            bg = MaterialTheme.colorScheme.surfaceContainerHighest,
                            onClick = onSwitchCamera,
                            contentDescription = "Сменить камеру",
                            size = buttonSize,
                        )
                    }
                    RoundCallButton(
                        icon = AppIcons.CallEnd,
                        bg = MaterialTheme.colorScheme.error,
                        onClick = onHangup,
                        tint = MaterialTheme.colorScheme.onError,
                        contentDescription = "Завершить",
                        size = buttonSize,
                    )
                }
            }
        }
    }
}

@Composable
private fun statusText(
    call: CallState,
    nowMs: () -> Long,
): String =
    when (call.status) {
        CallStatus.DIALING -> if (call.ringingPeer) "Гудок…" else "Вызов…"
        CallStatus.RINGING -> "Входящий звонок"
        CallStatus.CONNECTING -> "Соединение…"
        CallStatus.ACTIVE -> {
            var now by remember { mutableStateOf(nowMs()) }
            LaunchedEffect(call.connectedAtMs) {
                while (true) {
                    now = nowMs()
                    delay(1000)
                }
            }
            val secs = ((now - (call.connectedAtMs ?: now)) / 1000).coerceAtLeast(0)
            formatElapsedDuration(secs, zeroPadMinutes = true)
        }
        CallStatus.ENDED -> call.endReason ?: "Звонок завершён"
    }

@Composable
internal fun RoundCallButton(
    icon: androidx.compose.ui.graphics.painter.Painter,
    bg: Color,
    onClick: () -> Unit,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    contentDescription: String? = null,
    size: Dp = 60.dp,
    iconSize: Dp = 26.dp,
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = bg,
        modifier = Modifier.size(size),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size(iconSize))
        }
    }
}
