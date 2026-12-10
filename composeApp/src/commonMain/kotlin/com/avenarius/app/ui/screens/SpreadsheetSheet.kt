package com.avenarius.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.avenarius.app.data.SpreadsheetContactEntry
import com.avenarius.app.data.SpreadsheetMatch
import com.avenarius.app.data.SpreadsheetSnapshot
import com.avenarius.app.ui.AppIcons
import com.avenarius.app.ui.SpreadsheetContactImportProgress
import com.avenarius.app.ui.SpreadsheetGoogleAuthDialog
import com.avenarius.app.ui.components.AppSheet
import com.avenarius.app.ui.components.PillTextField
import com.avenarius.app.ui.components.fadingEndScroll
import com.avenarius.app.ui.components.openUriSafely
import com.avenarius.app.ui.formatClock
import com.avenarius.app.ui.formatDate
import com.avenarius.app.ui.plural
import com.avenarius.app.ui.rememberSpreadsheetFileImporter
import com.avenarius.app.ui.spreadsheetFileImportSupported
import com.avenarius.app.ui.spreadsheetGoogleAuthSupported
import com.avenarius.app.ui.theme.Radius
import com.avenarius.app.ui.theme.Spacing
import com.avenarius.app.ui.theme.isLightTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val FILTER_ALL = "__all__"
private const val FILTER_CONTEXT = "__context__"

/**
 * Modal bottom sheet for configuring, authenticating, syncing, and searching the
 * connected Google Spreadsheet (`.xlsx` / `.csv`).
 *
 * Reused in two places:
 * - **Настройки → Данные → Таблица данных** ([showUrlEditorByDefault] = true)
 * - **Чат → Таблица данных** ([contextMatches] populated from the conversation,
 *   and [onInsertToDraft] appends a selected row into the composer draft without auto-sending).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun SpreadsheetSheet(
    spreadsheetUrl: String,
    spreadsheet: SpreadsheetSnapshot?,
    loading: Boolean,
    error: String?,
    needsAuth: Boolean,
    showUrlEditorByDefault: Boolean = true,
    contextMatches: List<SpreadsheetMatch> = emptyList(),
    onSaveUrl: (String) -> Unit,
    onRefresh: () -> Unit,
    onImportFile: (fileName: String, bytes: ByteArray, persistentUri: String?) -> Unit = { _, _, _ -> },
    onInsertToDraft: ((String) -> Unit)? = null,
    onStartChatByPhone: ((String) -> Unit)? = null,
    onAddContactByPhone: ((phone: String, firstName: String, lastName: String) -> Unit)? = null,
    existingContactPhones: Set<String> = emptySet(),
    contactImportProgress: SpreadsheetContactImportProgress? = null,
    onImportSheetContacts: ((entries: List<SpreadsheetContactEntry>, sheetLabel: String) -> Unit)? = null,
    onCancelContactImport: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val clipboard = LocalClipboardManager.current
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()

    var urlDraft by remember(spreadsheetUrl) { mutableStateOf(spreadsheetUrl) }
    var editingUrl by remember { mutableStateOf(showUrlEditorByDefault || spreadsheet == null) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember(contextMatches.isNotEmpty()) {
        mutableStateOf(if (contextMatches.isNotEmpty()) FILTER_CONTEXT else FILTER_ALL)
    }
    var copiedFeedback by remember { mutableStateOf<String?>(null) }
    var showGoogleAuth by remember { mutableStateOf(false) }

    val importFile =
        rememberSpreadsheetFileImporter { fileName, bytes, persistentUri ->
            onImportFile(fileName, bytes, persistentUri)
        }

    if (showGoogleAuth && spreadsheetGoogleAuthSupported) {
        SpreadsheetGoogleAuthDialog(
            spreadsheetUrl = urlDraft.trim(),
            onAuthenticated = {
                showGoogleAuth = false
                if (urlDraft.trim() != spreadsheetUrl) {
                    onSaveUrl(urlDraft.trim())
                } else {
                    onRefresh()
                }
            },
            onImportFile = { fileName, bytes, persistentUri ->
                showGoogleAuth = false
                onImportFile(fileName, bytes, persistentUri)
            },
            onDismiss = { showGoogleAuth = false },
        )
    }

    AppSheet(onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.l)
                .padding(bottom = Spacing.xl),
            verticalArrangement = Arrangement.spacedBy(Spacing.s),
        ) {
            // Header row: title + quick actions (edit link, import file, open browser, refresh)
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(start = Spacing.xs)) {
                    Text("Таблица данных", style = MaterialTheme.typography.titleLarge)
                    val subtitle =
                        when {
                            loading -> "Синхронизация таблицы…"
                            spreadsheet != null -> {
                                val sheetsCount = spreadsheet.sheets.size
                                val rowsCount = spreadsheet.totalRows
                                val sheetsWord = plural(sheetsCount, "лист", "листа", "листов")
                                val rowsWord = plural(rowsCount, "строка", "строки", "строк")
                                val stamp =
                                    spreadsheet.fetchedAt
                                        .takeIf { it > 0 }
                                        ?.let { " · ${formatDate(it)} ${formatClock(it)}" }
                                        .orEmpty()
                                "$sheetsCount $sheetsWord · $rowsCount $rowsWord$stamp"
                            }
                            spreadsheetUrl.isBlank() -> "Ссылка на таблицу не указана"
                            else -> "Данные ещё не загружены"
                        }
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!showUrlEditorByDefault) {
                    IconButton(onClick = { editingUrl = !editingUrl }) {
                        Icon(AppIcons.Link, contentDescription = "Ссылка на таблицу")
                    }
                }
                if (spreadsheetFileImportSupported) {
                    IconButton(onClick = importFile) {
                        Icon(AppIcons.Folder, contentDescription = "Импортировать файл")
                    }
                }
                if (urlDraft.isNotBlank() && urlDraft.startsWith("http", ignoreCase = true)) {
                    IconButton(onClick = { uriHandler.openUriSafely(urlDraft.trim()) }) {
                        Icon(AppIcons.Open, contentDescription = "Открыть в браузере")
                    }
                }
                IconButton(
                    enabled = !loading && urlDraft.isNotBlank(),
                    onClick = {
                        if (urlDraft.trim() != spreadsheetUrl) {
                            onSaveUrl(urlDraft.trim())
                        } else {
                            onRefresh()
                        }
                    },
                ) {
                    if (loading) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(AppIcons.Retry, contentDescription = "Обновить таблицу")
                    }
                }
            }

            // URL editor card
            if (editingUrl) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(Radius.medium))
                        .background(if (isLightTheme()) cs.surfaceContainer else cs.surfaceContainerHigh)
                        .padding(Spacing.m),
                    verticalArrangement = Arrangement.spacedBy(Spacing.s),
                ) {
                    Text(
                        "Ссылка на Google Таблицу (.xlsx / .csv)",
                        style = MaterialTheme.typography.labelLarge,
                        color = cs.primary,
                    )
                    PillTextField(
                        value = urlDraft,
                        onValueChange = { urlDraft = it },
                        placeholder = "https://docs.google.com/spreadsheets/d/…",
                        leading = AppIcons.Link,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val changed = urlDraft.trim() != spreadsheetUrl
                        Button(
                            enabled = !loading && (changed || spreadsheet == null) && urlDraft.isNotBlank(),
                            onClick = { onSaveUrl(urlDraft.trim()) },
                        ) {
                            Text(if (changed) "Сохранить и загрузить" else "Загрузить")
                        }
                        if (urlDraft.isNotBlank() || spreadsheetUrl.isNotBlank()) {
                            TextButton(
                                onClick = {
                                    urlDraft = ""
                                    onSaveUrl("")
                                },
                            ) {
                                Text("Очистить")
                            }
                        }
                        if (spreadsheetGoogleAuthSupported && !needsAuth) {
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { showGoogleAuth = true }) {
                                Text("Аккаунт Google")
                            }
                        }
                    }
                }
            }

            // Auth banner when the Google Sheet is restricted (HTTP 401/403)
            if (needsAuth) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(Radius.medium))
                        .background(cs.secondaryContainer)
                        .padding(Spacing.m),
                    verticalArrangement = Arrangement.spacedBy(Spacing.s),
                ) {
                    Text(
                        "Требуется доступ к таблице",
                        style = MaterialTheme.typography.titleSmall,
                        color = cs.onSecondaryContainer,
                    )
                    Text(
                        "Таблица закрыта настройками доступа Google. Войдите в аккаунт Google, чтобы " +
                            "мессенджер автоматически читал данные по ссылке, или импортируйте файл .xlsx/.csv.",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSecondaryContainer,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        if (spreadsheetGoogleAuthSupported) {
                            Button(onClick = { showGoogleAuth = true }) {
                                Text("Войти в Google")
                            }
                        }
                        if (spreadsheetFileImportSupported) {
                            OutlinedButton(onClick = importFile) {
                                Text("Выбрать файл")
                            }
                        }
                    }
                }
            } else if (error != null) {
                Text(
                    error,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.error,
                    modifier = Modifier.padding(horizontal = Spacing.xs),
                )
            }

            if (copiedFeedback != null) {
                Text(
                    copiedFeedback!!,
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.primary,
                    modifier = Modifier.padding(horizontal = Spacing.xs),
                )
            }

            // Search + sheet filter chips + rows list
            val hasSheets = spreadsheet != null && spreadsheet.sheets.isNotEmpty()
            if (hasSheets || contextMatches.isNotEmpty()) {
                if (hasSheets) {
                    PillTextField(
                        value = searchQuery,
                        onValueChange = {
                            searchQuery = it
                            if (it.isNotBlank() && selectedFilter == FILTER_CONTEXT) {
                                selectedFilter = FILTER_ALL
                            }
                        },
                        placeholder = "Поиск по ФИО, логину, району, школе…",
                        leading = AppIcons.Search,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    val chipScroll = rememberScrollState()
                    Row(
                        Modifier.fillMaxWidth().fadingEndScroll(chipScroll),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                    ) {
                        if (contextMatches.isNotEmpty()) {
                            FilterChip(
                                selected = selectedFilter == FILTER_CONTEXT && searchQuery.isBlank(),
                                onClick = {
                                    searchQuery = ""
                                    selectedFilter = FILTER_CONTEXT
                                },
                                label = { Text("По переписке (${contextMatches.size})") },
                            )
                        }
                        FilterChip(
                            selected = selectedFilter == FILTER_ALL,
                            onClick = { selectedFilter = FILTER_ALL },
                            label = { Text("Все листы") },
                        )
                        spreadsheet.sheets.forEach { tab ->
                            FilterChip(
                                selected = selectedFilter == tab.name,
                                onClick = { selectedFilter = tab.name },
                                label = { Text(tab.name, maxLines = 1) },
                            )
                        }
                    }
                }

                val showContextDirectly =
                    (selectedFilter == FILTER_CONTEXT || !hasSheets) &&
                        searchQuery.isBlank() &&
                        contextMatches.isNotEmpty()

                val sheetContacts by produceState(
                    initialValue = emptyList(),
                    keys = arrayOf(spreadsheet, searchQuery, selectedFilter, contextMatches),
                ) {
                    if ((selectedFilter == FILTER_CONTEXT || !hasSheets) && searchQuery.isBlank() && contextMatches.isNotEmpty()) {
                        value =
                            withContext(Dispatchers.Default) {
                                contextMatches.flatMap { it.extractAllContacts() }.distinctBy { it.phone }
                            }
                    } else if (spreadsheet != null) {
                        if (searchQuery.isNotBlank()) delay(120)
                        val sheetFilter =
                            selectedFilter.takeUnless { it == FILTER_ALL || it == FILTER_CONTEXT }
                        value =
                            withContext(Dispatchers.Default) {
                                spreadsheet.extractContacts(sheetFilter = sheetFilter, query = searchQuery)
                            }
                    } else {
                        value = emptyList()
                    }
                }

                if (contactImportProgress != null && !contactImportProgress.finished) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(Radius.medium))
                            .background(cs.secondaryContainer)
                            .padding(horizontal = Spacing.m, vertical = Spacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = cs.onSecondaryContainer,
                        )
                        val waitNote = if (contactImportProgress.waitingForRateLimit) " · пауза антиспам MAX…" else ""
                        Text(
                            "Импорт (${contactImportProgress.sheetLabel}): " +
                                "${contactImportProgress.processed} из ${contactImportProgress.total} · " +
                                "добавлено ${contactImportProgress.added}$waitNote",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSecondaryContainer,
                            modifier = Modifier.weight(1f),
                        )
                        if (onCancelContactImport != null) {
                            TextButton(onClick = onCancelContactImport) {
                                Text("Стоп")
                            }
                        }
                    }
                } else if (onImportSheetContacts != null && sheetContacts.isNotEmpty()) {
                    val newContacts =
                        remember(sheetContacts, existingContactPhones) {
                            if (existingContactPhones.isEmpty()) {
                                sheetContacts
                            } else {
                                sheetContacts.filterNot { it.phone in existingContactPhones }
                            }
                        }
                    val coordinatorsTab =
                        remember(spreadsheet) {
                            spreadsheet?.sheets?.firstOrNull { it.name.contains("координатор", ignoreCase = true) }
                        }
                    val activeSheetLabel =
                        when {
                            selectedFilter != FILTER_ALL && selectedFilter != FILTER_CONTEXT -> selectedFilter
                            searchQuery.isNotBlank() -> "Поиск"
                            else -> "Все листы"
                        }
                    if (contactImportProgress?.finished == true && !contactImportProgress.summaryMessage.isNullOrBlank()) {
                        Text(
                            contactImportProgress.summaryMessage,
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = Spacing.xs),
                        )
                    }
                    if (newContacts.isNotEmpty()) {
                        FlowRow(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                        ) {
                            if (selectedFilter == FILTER_ALL &&
                                searchQuery.isBlank() &&
                                coordinatorsTab != null &&
                                (spreadsheet?.sheets?.size ?: 0) > 1
                            ) {
                                FilledTonalButton(
                                    onClick = {
                                        val tabName = coordinatorsTab.name
                                        selectedFilter = tabName
                                        scope.launch {
                                            val coordEntries =
                                                withContext(Dispatchers.Default) {
                                                    spreadsheet?.extractContacts(sheetFilter = tabName).orEmpty()
                                                }
                                            onImportSheetContacts(coordEntries, tabName)
                                        }
                                    },
                                ) {
                                    Text("Добавить из «${coordinatorsTab.name}»")
                                }
                            }
                            OutlinedButton(
                                onClick = { onImportSheetContacts(newContacts, activeSheetLabel) },
                            ) {
                                val buttonText =
                                    if (selectedFilter != FILTER_ALL && selectedFilter != FILTER_CONTEXT) {
                                        "Добавить все в контакты (${newContacts.size})"
                                    } else {
                                        "Добавить все контакты (${newContacts.size})"
                                    }
                                Text(buttonText)
                            }
                        }
                    } else {
                        Text(
                            "Все контакты с листа (${sheetContacts.size}) уже в ваших контактах",
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.primary,
                            modifier = Modifier.padding(horizontal = Spacing.xs),
                        )
                    }
                }

                val rowsToShow by produceState(
                    initialValue = if (showContextDirectly) contextMatches else emptyList(),
                    keys = arrayOf(spreadsheet, searchQuery, selectedFilter, contextMatches),
                ) {
                    if ((selectedFilter == FILTER_CONTEXT || !hasSheets) && searchQuery.isBlank() && contextMatches.isNotEmpty()) {
                        value = contextMatches
                    } else if (spreadsheet != null) {
                        if (searchQuery.isNotBlank()) delay(120)
                        val sheetFilter =
                            selectedFilter.takeUnless { it == FILTER_ALL || it == FILTER_CONTEXT }
                        value =
                            withContext(Dispatchers.Default) {
                                spreadsheet.search(query = searchQuery, sheetFilter = sheetFilter, limit = 80)
                            }
                    } else {
                        value = emptyList()
                    }
                }

                if (rowsToShow.isEmpty()) {
                    Box(
                        Modifier.fillMaxWidth().padding(vertical = Spacing.l),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "Ничего не найдено",
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(
                        Modifier.fillMaxWidth().heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                    ) {
                        items(
                            items = rowsToShow,
                            key = { "${it.sheetName}#${it.rowNumber}" },
                            contentType = { "match" },
                        ) { match ->
                            val rowContact = remember(match) { match.extractContact() }
                            val alreadySaved = rowContact != null && rowContact.phone in existingContactPhones
                            SpreadsheetMatchCard(
                                match = match,
                                onCopy = {
                                    val summary = match.formatSummary(includeSheet = true)
                                    clipboard.setText(AnnotatedString(summary))
                                    copiedFeedback = "Скопировано: строка #${match.rowNumber} (${match.sheetName})"
                                },
                                onInsert =
                                    onInsertToDraft?.let { insert ->
                                        {
                                            insert(match.formatSummary(includeSheet = false))
                                            onDismiss()
                                        }
                                    },
                                onMessageContact =
                                    if (rowContact != null && onStartChatByPhone != null) {
                                        {
                                            onStartChatByPhone(rowContact.phone)
                                            onDismiss()
                                        }
                                    } else {
                                        null
                                    },
                                onSaveContact =
                                    if (rowContact != null && !alreadySaved && onAddContactByPhone != null) {
                                        {
                                            onAddContactByPhone(rowContact.phone, rowContact.firstName, rowContact.lastName)
                                            copiedFeedback = "Добавление контакта: ${rowContact.displayName}"
                                        }
                                    } else {
                                        null
                                    },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SpreadsheetMatchCard(
    match: SpreadsheetMatch,
    onCopy: () -> Unit,
    onInsert: (() -> Unit)?,
    onMessageContact: (() -> Unit)? = null,
    onSaveContact: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val pairs = remember(match) { match.nonEmptyCellPairs() }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.medium))
            .background(if (isLightTheme()) cs.surfaceContainer else cs.surfaceContainerHigh)
            .clickable(onClick = onCopy)
            .padding(Spacing.m),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "${match.sheetName} · строка #${match.rowNumber}",
                style = MaterialTheme.typography.labelMedium,
                color = cs.primary,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                AppIcons.Copy,
                contentDescription = "Копировать строку",
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
            if (onMessageContact != null) {
                Spacer(Modifier.width(Spacing.xs))
                SpreadsheetActionPill("Написать", onClick = onMessageContact)
            }
            if (onSaveContact != null) {
                Spacer(Modifier.width(Spacing.xs))
                SpreadsheetActionPill("В контакты", onClick = onSaveContact)
            }
            if (onInsert != null) {
                Spacer(Modifier.width(Spacing.xs))
                SpreadsheetActionPill("В черновик", onClick = onInsert)
            }
        }
        pairs.forEach { (header, value) ->
            if (header.isNotEmpty() && !header.equals(value, ignoreCase = true)) {
                Text(
                    "$header: $value",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurface,
                )
            } else {
                Text(
                    value,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurface,
                )
            }
        }
    }
}

@Composable
private fun SpreadsheetActionPill(
    label: String,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Text(
        label,
        style = MaterialTheme.typography.labelMedium,
        color = cs.primary,
        fontWeight = FontWeight.SemiBold,
        modifier =
            Modifier
                .clip(CircleShape)
                .background(cs.primaryContainer)
                .clickable(onClick = onClick)
                .padding(horizontal = Spacing.s, vertical = 2.dp),
    )
}
