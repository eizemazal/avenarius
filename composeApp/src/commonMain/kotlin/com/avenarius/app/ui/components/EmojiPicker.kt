package com.avenarius.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.avenarius.app.ui.AppIcons

internal const val MAX_RECENT_EMOJIS = 24

internal val DefaultPopularEmojis: List<String> =
    listOf(
        "❤️",
        "👍",
        "🔥",
        "😂",
        "🥰",
        "🙏",
        "🎉",
        "😊",
        "😍",
        "🤣",
        "😭",
        "😘",
        "🤔",
        "👏",
        "💯",
        "😎",
        "✨",
        "🙌",
        "😢",
        "😱",
        "🤝",
        "💪",
        "🥳",
        "🤩",
    )

internal data class EmojiCategory(
    val title: String,
    val badge: String,
    val emojis: List<String>,
)

internal val EmojiCategories: List<EmojiCategory> =
    listOf(
        EmojiCategory(
            title = "Смайлы",
            badge = "😀",
            emojis =
                listOf(
                    "😀",
                    "😃",
                    "😄",
                    "😁",
                    "😆",
                    "😅",
                    "🤣",
                    "😂",
                    "🙂",
                    "🙃",
                    "😉",
                    "😊",
                    "😇",
                    "🥰",
                    "😍",
                    "🤩",
                    "😘",
                    "😗",
                    "😚",
                    "😙",
                    "🥲",
                    "😋",
                    "😛",
                    "😜",
                    "🤪",
                    "😝",
                    "🤑",
                    "🤗",
                    "🤭",
                    "🤫",
                    "🤔",
                    "🫡",
                    "🤐",
                    "🤨",
                    "😐",
                    "😑",
                    "😶",
                    "😏",
                    "😒",
                    "🙄",
                    "😬",
                    "😮‍💨",
                    "🤥",
                    "😌",
                    "😔",
                    "😪",
                    "🤤",
                    "😴",
                    "😷",
                    "🤒",
                    "🤕",
                    "🤢",
                    "🤮",
                    "🤧",
                    "🥵",
                    "🥶",
                    "🥴",
                    "😵",
                    "🤯",
                    "🤠",
                    "🥳",
                    "🥸",
                    "😎",
                    "🤓",
                    "🧐",
                    "😕",
                    "😟",
                    "🙁",
                    "😮",
                    "😯",
                    "😲",
                    "😳",
                    "🥺",
                    "🥹",
                    "😦",
                    "😧",
                    "😨",
                    "😰",
                    "😥",
                    "😢",
                    "😭",
                    "😱",
                    "😖",
                    "😣",
                    "😞",
                    "😓",
                    "😩",
                    "😫",
                    "🥱",
                    "😤",
                    "😡",
                    "😠",
                    "🤬",
                    "😈",
                    "👿",
                    "💀",
                ),
        ),
        EmojiCategory(
            title = "Жесты",
            badge = "👋",
            emojis =
                listOf(
                    "👋",
                    "🤚",
                    "🖐️",
                    "✋",
                    "🖖",
                    "👌",
                    "🤌",
                    "🤏",
                    "✌️",
                    "🤞",
                    "🫰",
                    "🤟",
                    "🤘",
                    "🤙",
                    "👈",
                    "👉",
                    "👆",
                    "🖕",
                    "👇",
                    "☝️",
                    "👍",
                    "👎",
                    "✊",
                    "👊",
                    "🤛",
                    "🤜",
                    "👏",
                    "🙌",
                    "🫶",
                    "👐",
                    "🤲",
                    "🤝",
                    "🙏",
                    "✍️",
                    "💪",
                    "🦾",
                    "👀",
                    "👁️",
                    "👅",
                    "👄",
                ),
        ),
        EmojiCategory(
            title = "Сердца",
            badge = "❤️",
            emojis =
                listOf(
                    "❤️",
                    "🧡",
                    "💛",
                    "💚",
                    "💙",
                    "💜",
                    "🖤",
                    "🤍",
                    "🤎",
                    "💔",
                    "❤️‍🔥",
                    "❤️‍🩹",
                    "❣️",
                    "💕",
                    "💞",
                    "💓",
                    "💗",
                    "💖",
                    "💘",
                    "💝",
                    "💟",
                    "💯",
                    "💢",
                    "💥",
                    "💫",
                    "💦",
                    "💨",
                    "✨",
                    "⭐",
                    "🌟",
                    "✅",
                    "❌",
                    "⚠️",
                    "❓",
                    "❗",
                    "💤",
                    "🔥",
                    "🎉",
                    "🎊",
                    "🎈",
                ),
        ),
        EmojiCategory(
            title = "Природа",
            badge = "🐱",
            emojis =
                listOf(
                    "🐶",
                    "🐱",
                    "🐭",
                    "🐹",
                    "🐰",
                    "🦊",
                    "🐻",
                    "🐼",
                    "🐨",
                    "🐯",
                    "🦁",
                    "🐮",
                    "🐷",
                    "🐸",
                    "🐵",
                    "🙈",
                    "🙉",
                    "🙊",
                    "🐔",
                    "🐧",
                    "🐦",
                    "🦅",
                    "🦆",
                    "🦉",
                    "🐺",
                    "🐗",
                    "🐴",
                    "🦄",
                    "🐝",
                    "🦋",
                    "🐢",
                    "🐍",
                    "🐙",
                    "🐬",
                    "🐳",
                    "🌸",
                    "🌹",
                    "🌺",
                    "🌻",
                    "🍀",
                    "🌲",
                    "🌵",
                    "☀️",
                    "🌙",
                    "🌈",
                    "⚡",
                    "❄️",
                    "🌊",
                ),
        ),
        EmojiCategory(
            title = "Еда",
            badge = "🍕",
            emojis =
                listOf(
                    "🍎",
                    "🍐",
                    "🍊",
                    "🍋",
                    "🍌",
                    "🍉",
                    "🍇",
                    "🍓",
                    "🍒",
                    "🍑",
                    "🥭",
                    "🍍",
                    "🥑",
                    "🍅",
                    "🥒",
                    "🌶️",
                    "🥐",
                    "🍞",
                    "🧀",
                    "🍔",
                    "🍟",
                    "🍕",
                    "🌭",
                    "🌮",
                    "🍣",
                    "🍜",
                    "🍝",
                    "🍰",
                    "🎂",
                    "🧁",
                    "🍫",
                    "🍿",
                    "🍩",
                    "🍪",
                    "☕",
                    "🍵",
                    "🥤",
                    "🍺",
                    "🍻",
                    "🥂",
                ),
        ),
        EmojiCategory(
            title = "Объекты",
            badge = "🚀",
            emojis =
                listOf(
                    "⚽",
                    "🏀",
                    "🏈",
                    "🎾",
                    "🏐",
                    "🎱",
                    "🏆",
                    "🥇",
                    "🎮",
                    "🎲",
                    "🎸",
                    "🎹",
                    "🎧",
                    "🎤",
                    "🎬",
                    "🎨",
                    "🚗",
                    "✈️",
                    "🚀",
                    "🛸",
                    "🏠",
                    "🏖️",
                    "⌚",
                    "📱",
                    "💻",
                    "⌨️",
                    "📷",
                    "💡",
                    "🔦",
                    "📚",
                    "💰",
                    "💎",
                    "🔑",
                    "🔒",
                    "🎁",
                    "🎀",
                    "📌",
                    "📎",
                    "✏️",
                    "⏰",
                ),
        ),
    )

/** Updates [current] MRU emoji list by placing [emoji] first without duplicates. */
internal fun recordRecentEmoji(
    current: List<String>,
    emoji: String,
    maxCount: Int = MAX_RECENT_EMOJIS,
): List<String> {
    if (emoji.isBlank()) return current
    val next = ArrayList<String>(minOf(current.size + 1, maxCount))
    next.add(emoji)
    for (item in current) {
        if (item != emoji) {
            next.add(item)
            if (next.size >= maxCount) break
        }
    }
    return next
}

/** Inserts [emoji] at the current selection/cursor of [value] and places the cursor right after it. */
internal fun insertEmojiAtSelection(
    value: TextFieldValue,
    emoji: String,
): TextFieldValue {
    val text = value.text
    val min = value.selection.min.coerceIn(0, text.length)
    val max = value.selection.max.coerceIn(0, text.length)
    val updated =
        buildString(text.length - (max - min) + emoji.length) {
            append(text, 0, min)
            append(emoji)
            append(text, max, text.length)
        }
    val newCursor = min + emoji.length
    return TextFieldValue(text = updated, selection = TextRange(newCursor))
}

/**
 * Deletes either the selected text or the single preceding emoji cluster / character
 * before the cursor (handling UTF-16 surrogate pairs, variation selectors, skin tones,
 * keycaps, regional indicator flags, and ZWJ sequences).
 */
internal fun deletePreviousEmojiOrChar(value: TextFieldValue): TextFieldValue {
    val text = value.text
    if (text.isEmpty()) return value
    val min = value.selection.min.coerceIn(0, text.length)
    val max = value.selection.max.coerceIn(0, text.length)
    if (min != max) {
        val updated = text.removeRange(min, max)
        return TextFieldValue(text = updated, selection = TextRange(min))
    }
    if (min == 0) return value
    val start = previousGraphemeStart(text, min)
    val updated = text.removeRange(start, min)
    return TextFieldValue(text = updated, selection = TextRange(start))
}

private fun previousGraphemeStart(
    text: String,
    cursor: Int,
): Int {
    var i = cursor

    fun stepBackCodePoint(): Int {
        if (i <= 0) return -1
        val low = text[i - 1]
        if (low.isLowSurrogate() && i >= 2 && text[i - 2].isHighSurrogate()) {
            val cp = ((text[i - 2].code - 0xD800) shl 10) + (low.code - 0xDC00) + 0x10000
            i -= 2
            return cp
        }
        i -= 1
        return low.code
    }

    var cp = stepBackCodePoint()
    if (cp == 0x20E3) {
        cp = stepBackCodePoint()
    }
    while (cp == 0xFE0E || cp == 0xFE0F || cp in 0x1F3FB..0x1F3FF) {
        cp = stepBackCodePoint()
    }
    if (cp in 0x1F1E6..0x1F1FF && i >= 2) {
        val prevIdx = i
        val prevCp = stepBackCodePoint()
        if (prevCp !in 0x1F1E6..0x1F1FF) i = prevIdx
        return i
    }
    while (i > 0 && text[i - 1] == '\u200D') {
        i -= 1
        cp = stepBackCodePoint()
        while (cp == 0xFE0E || cp == 0xFE0F || cp in 0x1F3FB..0x1F3FF) {
            cp = stepBackCodePoint()
        }
    }
    return i.coerceAtLeast(0)
}

/**
 * Returns `1..3` if [text] consists strictly of 1 to 3 emojis (and optional whitespace),
 * or `0` for ordinary text / longer emoji strings. Powers Telegram-style jumbo emojis.
 */
internal fun jumboEmojiCount(text: String): Int {
    val trimmed = text.trim()
    if (trimmed.isEmpty() || trimmed.length > 42) return 0
    var count = 0
    var i = 0
    var afterZwj = false
    var prevWasRegional = false
    while (i < trimmed.length) {
        val ch = trimmed[i]
        if (ch.isWhitespace()) {
            afterZwj = false
            prevWasRegional = false
            i++
            continue
        }
        val cp: Int
        val charLen: Int
        if (ch.isHighSurrogate() && i + 1 < trimmed.length && trimmed[i + 1].isLowSurrogate()) {
            cp = ((ch.code - 0xD800) shl 10) + (trimmed[i + 1].code - 0xDC00) + 0x10000
            charLen = 2
        } else {
            cp = ch.code
            charLen = 1
        }
        when {
            cp == 0x200D -> {
                if (count == 0) return 0
                afterZwj = true
                prevWasRegional = false
            }
            cp == 0xFE0E || cp == 0xFE0F || cp == 0x20E3 || cp in 0x1F3FB..0x1F3FF -> {
                if (count == 0) return 0
            }
            cp in 0x1F1E6..0x1F1FF -> {
                if (prevWasRegional) {
                    prevWasRegional = false
                } else {
                    count++
                    if (count > 3) return 0
                    prevWasRegional = true
                }
                afterZwj = false
            }
            isEmojiCodePoint(cp) -> {
                if (!afterZwj) {
                    count++
                    if (count > 3) return 0
                }
                afterZwj = false
                prevWasRegional = false
            }
            else -> return 0
        }
        i += charLen
    }
    return if (afterZwj) 0 else count
}

private fun isEmojiCodePoint(cp: Int): Boolean =
    cp in 0x1F300..0x1FAFF ||
        cp in 0x2600..0x27BF ||
        cp in 0x2300..0x23FF ||
        cp == 0x2B50 ||
        cp == 0x2B55 ||
        cp == 0x203C ||
        cp == 0x2049 ||
        cp == 0x3030 ||
        cp == 0x303D ||
        cp == 0x3297 ||
        cp == 0x3299

/**
 * Categorized bottom emoji panel with MRU ("Недавние") tab, category switcher,
 * adaptive grid (`key` + `contentType`), and trailing backspace action.
 */
@Composable
internal fun EmojiPickerPanel(
    recentEmojis: List<String>,
    onSelectEmoji: (String) -> Unit,
    onBackspace: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val effectiveRecent =
        remember(recentEmojis) {
            if (recentEmojis.isEmpty()) {
                DefaultPopularEmojis
            } else {
                (recentEmojis + DefaultPopularEmojis).distinct().take(MAX_RECENT_EMOJIS)
            }
        }
    val activeEmojis =
        if (selectedTab == 0) {
            effectiveRecent
        } else {
            EmojiCategories.getOrNull(selectedTab - 1)?.emojis ?: effectiveRecent
        }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 2.dp,
        modifier = modifier.fillMaxWidth().height(256.dp),
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 6.dp, end = 4.dp, top = 4.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LazyRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    contentPadding = PaddingValues(horizontal = 2.dp),
                ) {
                    item(key = "cat_recent", contentType = "cat") {
                        CategoryChip(
                            badge = "🕒",
                            title = "Недавние",
                            selected = selectedTab == 0,
                            onClick = { selectedTab = 0 },
                        )
                    }
                    itemsIndexed(
                        EmojiCategories,
                        key = { idx, c -> "cat_${idx}_${c.title}" },
                        contentType = { _, _ -> "cat" },
                    ) { idx, category ->
                        CategoryChip(
                            badge = category.badge,
                            title = category.title,
                            selected = selectedTab == idx + 1,
                            onClick = { selectedTab = idx + 1 },
                        )
                    }
                }
                IconButton(
                    onClick = onBackspace,
                    modifier = Modifier.size(38.dp),
                ) {
                    Icon(
                        AppIcons.Backspace,
                        contentDescription = "Стереть",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 44.dp),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                itemsIndexed(
                    activeEmojis,
                    key = { idx, emoji -> "${selectedTab}_${idx}_$emoji" },
                    contentType = { _, _ -> "emoji" },
                ) { _, emoji ->
                    Box(
                        Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSelectEmoji(emoji) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(emoji, style = MaterialTheme.typography.headlineSmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryChip(
    badge: String,
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface.copy(alpha = 0f))
            .semantics { contentDescription = title }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            badge,
            style = MaterialTheme.typography.titleMedium,
        )
    }
}
