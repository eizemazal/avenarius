package com.avenarius.app.data

import com.avenarius.app.model.UserInfo
import com.avenarius.app.util.containsOnlyPhoneChars
import com.avenarius.app.util.normalizeRussianPhoneDigits
import kotlinx.serialization.Serializable

/** One worksheet (tab) parsed from a Google Spreadsheet, `.xlsx` workbook, or `.csv` file. */
@Serializable
data class SheetTab(
    val name: String,
    /** Rows of cell strings; trailing empty cells are trimmed and blank rows omitted. */
    val rows: List<List<String>>,
)

/**
 * Marker for sparse worksheet rows so indexing, search, and UI summaries iterate only populated
 * columns in $O(K)$ instead of scanning thousands of empty virtual cells.
 */
internal interface SparseCellList : List<String> {
    val populatedCells: Map<Int, String>
}

/** Locally cached snapshot of the configured spreadsheet so chats can query it instantly. */
@Serializable
data class SpreadsheetSnapshot(
    val sourceUrl: String,
    val fetchedAt: Long,
    val sheets: List<SheetTab>,
) {
    /** Total number of non-empty rows across all sheets. */
    val totalRows: Int
        get() = sheets.sumOf { it.rows.size }

    private class IndexedRow(
        val sheetName: String,
        val sheetLower: String,
        val rowNumber: Int,
        val headers: List<String>,
        val cells: List<String>,
        val words: Set<String>,
        val joinedLower: String,
    )

    private class SearchIndex(
        val rows: List<IndexedRow>,
        val exactWords: Map<String, List<Int>>,
        val fragments: Map<String, List<Int>>,
    ) {
        // Every substring match contains all its trigrams. Verify candidates against the original text.
        fun candidates(tokens: List<String>): Iterable<Int> {
            var smallest: List<Int>? = null
            for (token in tokens) {
                for (offset in 0..token.length - 3) {
                    val posting = fragments[token.substring(offset, offset + 3)] ?: return emptyList()
                    if (smallest == null || posting.size < smallest.size) smallest = posting
                }
            }
            return smallest ?: rows.indices
        }
    }

    private val searchIndex: SearchIndex by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val rows = ArrayList<IndexedRow>()
        val exactWords = HashMap<String, MutableList<Int>>()
        val fragments = HashMap<String, MutableList<Int>>()

        fun indexFragments(
            text: String,
            row: Int,
        ) {
            for (offset in 0..text.length - 3) {
                val posting = fragments.getOrPut(text.substring(offset, offset + 3)) { ArrayList() }
                if (posting.lastOrNull() != row) posting.add(row)
            }
        }

        val sb = StringBuilder()
        for (sheet in sheets) {
            if (sheet.rows.isEmpty()) continue
            val headerIdx = detectHeaderRowIndex(sheet.rows)
            val headers = if (headerIdx != null) sheet.rows[headerIdx] else emptyList()
            val startIndex = if (headerIdx != null) headerIdx + 1 else 0
            val sheetLower = sheet.name.lowercase()
            for (rowIdx in startIndex..sheet.rows.lastIndex) {
                val row = sheet.rows[rowIdx]
                sb.setLength(0)
                val phoneTokens = ArrayList<String>(2)

                fun appendCell(cell: String) {
                    if (cell.isBlank()) return
                    if (sb.isNotEmpty()) sb.append('\u0000')
                    sb.append(cell.lowercase())
                    collectPhoneTokens(cell, phoneTokens)
                }

                if (row is SparseCellList) {
                    if (row.populatedCells.isEmpty()) continue
                    for (cell in row.populatedCells.values) {
                        appendCell(cell)
                    }
                } else {
                    for (cell in row) {
                        appendCell(cell)
                    }
                }
                if (sb.isEmpty()) continue
                for (phoneDigits in phoneTokens) {
                    sb.append('\u0000').append(phoneDigits)
                }
                val joined = sb.toString()
                val rowWords = HashSet<String>()
                for (match in WORD_TOKEN_REGEX.findAll(joined)) {
                    rowWords += match.value
                }
                for (phoneDigits in phoneTokens) {
                    rowWords += phoneDigits
                    if (phoneDigits.length > 10) {
                        rowWords += phoneDigits.takeLast(10)
                    }
                }
                for (word in rowWords) {
                    exactWords.getOrPut(word) { ArrayList() }.add(rows.size)
                }
                indexFragments(joined, rows.size)
                indexFragments(sheetLower, rows.size)
                rows +=
                    IndexedRow(
                        sheetName = sheet.name,
                        sheetLower = sheetLower,
                        rowNumber = rowIdx + 1,
                        headers = headers,
                        cells = row,
                        words = rowWords,
                        joinedLower = joined,
                    )
            }
        }
        SearchIndex(rows, exactWords, fragments)
    }

    private val extractedContacts: List<SpreadsheetContactEntry> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        buildExtractedContacts()
    }

    private class PersonDistrictEntry(
        val coreTokens: Set<String>,
        val patronymics: Set<String>,
        val district: String,
    )

    private class DistrictDirectory(
        val phoneToDistrict: Map<String, String>,
        val personEntries: List<PersonDistrictEntry>,
    )

    private val districtDirectory: DistrictDirectory by lazy(LazyThreadSafetyMode.PUBLICATION) {
        buildDistrictDirectory()
    }

    private fun buildExtractedContacts(
        sheetFilter: String? = null,
        query: String = "",
    ): List<SpreadsheetContactEntry> {
        val tokens =
            if (query.isBlank()) {
                emptyList()
            } else {
                normalizeQueryPhones(query.replace('\u0000', ' ').trim())
                    .lowercase()
                    .split(WHITESPACE_REGEX)
                    .filter { it.isNotEmpty() }
            }
        val byPhone = LinkedHashMap<String, SpreadsheetContactEntry>()
        for (sheet in sheets) {
            if (sheetFilter != null && sheet.name != sheetFilter) continue
            if (sheet.rows.isEmpty()) continue
            val headerIdx = detectHeaderRowIndex(sheet.rows)
            val headers = if (headerIdx != null) sheet.rows[headerIdx] else emptyList()
            val startIndex = if (headerIdx != null) headerIdx + 1 else 0
            val sheetLower = sheet.name.lowercase()
            val districtCol = findDistrictColumnIndex(headers)
            val sheetDistrict =
                if (districtCol < 0 && isDistrictWorksheet(sheet.name, headers)) {
                    sheet.name.trim()
                } else {
                    ""
                }
            var carriedDistrict = ""
            for (rowIdx in startIndex..sheet.rows.lastIndex) {
                val row = sheet.rows[rowIdx]
                if (districtCol >= 0) {
                    val dVal = row.getOrNull(districtCol)?.trim().orEmpty()
                    if (isValidDistrictLabel(dVal)) carriedDistrict = dVal
                } else if (headers.isEmpty() || headers.firstOrNull().isNullOrBlank()) {
                    val col0 = row.getOrNull(0)?.trim().orEmpty()
                    if (isValidDistrictLabel(col0) && !looksLikePersonFio(col0)) {
                        carriedDistrict = col0
                    }
                }
                val activeDistrict = carriedDistrict.ifEmpty { sheetDistrict }
                val match = SpreadsheetMatch(sheet.name, rowIdx + 1, headers, row)
                val entries = match.extractAllContacts(fallbackContext = activeDistrict)
                if (entries.isEmpty()) continue
                if (tokens.isNotEmpty()) {
                    val rowText =
                        buildString {
                            append(sheetLower)
                            if (activeDistrict.isNotBlank()) append('\u0000').append(activeDistrict.lowercase())
                            for ((header, value) in match.nonEmptyCellPairs()) {
                                if (header.isNotBlank()) append('\u0000').append(header.lowercase())
                                append('\u0000').append(value.lowercase())
                            }
                            for (entry in entries) {
                                val digits = entry.phone.removePrefix("+")
                                append('\u0000').append(digits)
                                if (digits.length > 10) append('\u0000').append(digits.takeLast(10))
                            }
                        }
                    if (!tokens.all { rowText.contains(it) }) continue
                }
                for (entry in entries) {
                    byPhone.putIfAbsent(entry.phone, entry)
                }
            }
        }
        return byPhone.values.toList()
    }

    private fun buildDistrictDirectory(): DistrictDirectory {
        val phoneToDistrict = LinkedHashMap<String, String>()
        val personEntries = ArrayList<PersonDistrictEntry>()

        // Pass 1: explicit district-column worksheets (e.g. "Координаторы"), then district-named tabs.
        val orderedSheets =
            sheets.sortedByDescending { sheet ->
                val headerIdx = detectHeaderRowIndex(sheet.rows)
                val headers = if (headerIdx != null) sheet.rows[headerIdx] else emptyList()
                findDistrictColumnIndex(headers) >= 0
            }

        for (sheet in orderedSheets) {
            if (sheet.rows.isEmpty()) continue
            val headerIdx = detectHeaderRowIndex(sheet.rows)
            val headers = if (headerIdx != null) sheet.rows[headerIdx] else emptyList()
            val startIndex = if (headerIdx != null) headerIdx + 1 else 0
            val districtCol = findDistrictColumnIndex(headers)
            val isDistrictTab = districtCol < 0 && isDistrictWorksheet(sheet.name, headers)
            val headerlessCarry = districtCol < 0 && !isDistrictTab && (headers.isEmpty() || headers.firstOrNull().isNullOrBlank())
            if (districtCol < 0 && !isDistrictTab && !headerlessCarry) continue

            val nameCol = findPersonNameColumnIndex(headers, excludeCol = districtCol)
            val roleCol = findRoleOrGradeColumnIndex(headers)
            val sheetDistrict = if (isDistrictTab) sheet.name.trim() else ""
            var carriedDistrict = ""

            for (rowIdx in startIndex..sheet.rows.lastIndex) {
                val row = sheet.rows[rowIdx]
                if (districtCol >= 0) {
                    val dVal = row.getOrNull(districtCol)?.trim().orEmpty()
                    if (isValidDistrictLabel(dVal)) carriedDistrict = dVal
                } else if (headerlessCarry) {
                    val col0 = row.getOrNull(0)?.trim().orEmpty()
                    if (isValidDistrictLabel(col0) && !looksLikePersonFio(col0)) {
                        carriedDistrict = col0
                    }
                }
                val activeDistrict = carriedDistrict.ifEmpty { sheetDistrict }
                if (activeDistrict.isEmpty()) continue

                // Index every valid phone in the row under activeDistrict.
                fun indexCellPhones(cell: String) {
                    for ((digits, _) in extractAllPhonesFromCell(cell)) {
                        phoneToDistrict.putIfAbsent(digits, activeDistrict)
                        if (digits.length > 10) {
                            phoneToDistrict.putIfAbsent(digits.takeLast(10), activeDistrict)
                        }
                    }
                }

                if (row is SparseCellList) {
                    for (cell in row.populatedCells.values) indexCellPhones(cell)
                } else {
                    for (cell in row) indexCellPhones(cell)
                }

                // Index adult / coordinator FIO entries (skipping student grade rows on district tabs).
                val includePersonByName =
                    if (isDistrictTab) {
                        roleCol >= 0 && isAdultRoleCell(row.getOrNull(roleCol).orEmpty())
                    } else {
                        true
                    }
                if (!includePersonByName) continue

                val rawPersonName =
                    row.getOrNull(nameCol)?.trim()?.takeIf { it.isNotEmpty() && extractNormalizedPhoneFromCell(it) == null }
                        ?: findFallbackFioCell(row, excludeCol = districtCol)
                        ?: continue
                if (rawPersonName.equals(activeDistrict, ignoreCase = true)) continue
                val (core, pats) = splitNormalizedPersonTokens(rawPersonName)
                if (core.isNotEmpty()) {
                    personEntries += PersonDistrictEntry(coreTokens = core, patronymics = pats, district = activeDistrict)
                }
            }
        }
        return DistrictDirectory(phoneToDistrict = phoneToDistrict, personEntries = personEntries)
    }

    /** Pre-builds the tokenized row index off the UI thread so the first lookup is instant. */
    fun warmIndex() {
        searchIndex
        districtDirectory
    }

    /**
     * Resolves [user]'s district (`Район`) from synchronized spreadsheet tabs:
     * matches by normalized phone number first, then by unambiguous coordinator / teacher FIO.
     */
    fun resolveUserDistrict(user: UserInfo): String? {
        val dir = districtDirectory
        if (dir.phoneToDistrict.isEmpty() && dir.personEntries.isEmpty()) return null

        val rawPhone = user.phone?.trim().orEmpty()
        if (rawPhone.isNotEmpty() && dir.phoneToDistrict.isNotEmpty()) {
            val norm = normalizeSpreadsheetPhoneDigits(rawPhone)
            if (norm != null) {
                dir.phoneToDistrict[norm]?.let { return it }
                if (norm.length > 10) {
                    dir.phoneToDistrict[norm.takeLast(10)]?.let { return it }
                }
            }
            val rawDigits = rawPhone.filter(Char::isDigit)
            if (rawDigits.length >= 10) {
                dir.phoneToDistrict[rawDigits]?.let { return it }
                dir.phoneToDistrict[rawDigits.takeLast(10)]?.let { return it }
            }
        }

        if (dir.personEntries.isEmpty()) return null
        val combinedName =
            buildString {
                append(user.name)
                if (!user.firstName.isNullOrBlank()) append(' ').append(user.firstName)
                if (!user.lastName.isNullOrBlank()) append(' ').append(user.lastName)
            }
        val (core, pats) = splitNormalizedPersonTokens(combinedName)
        if (core.isEmpty()) return null

        if (core.size >= 2) {
            if (pats.isNotEmpty()) {
                val strictDistricts = LinkedHashSet<String>(2)
                for (entry in dir.personEntries) {
                    val coreMatch =
                        entry.coreTokens.containsAll(core) ||
                            (entry.coreTokens.size >= 2 && core.containsAll(entry.coreTokens))
                    if (coreMatch && entry.patronymics.any { it in pats }) {
                        strictDistricts += entry.district
                        if (strictDistricts.size > 1) break
                    }
                }
                if (strictDistricts.size == 1) return strictDistricts.first()
                if (strictDistricts.size > 1) return null
            }

            val compatibleDistricts = LinkedHashSet<String>(2)
            for (entry in dir.personEntries) {
                val coreMatch =
                    entry.coreTokens.containsAll(core) ||
                        (entry.coreTokens.size >= 2 && core.containsAll(entry.coreTokens))
                val patCompatible =
                    pats.isEmpty() ||
                        entry.patronymics.isEmpty() ||
                        entry.patronymics.any { it in pats }
                if (coreMatch && patCompatible) {
                    compatibleDistricts += entry.district
                    if (compatibleDistricts.size > 1) break
                }
            }
            if (compatibleDistricts.size == 1) return compatibleDistricts.first()
            if (compatibleDistricts.size > 1) return null

            if (core.size == 2) {
                val typoDistricts = LinkedHashSet<String>(2)
                for (entry in dir.personEntries) {
                    if (entry.coreTokens.size < 2) continue
                    val patCompatible =
                        pats.isEmpty() ||
                            entry.patronymics.isEmpty() ||
                            entry.patronymics.any { it in pats }
                    if (patCompatible && matchesGivenAndSingleTypoSurname(core, entry.coreTokens)) {
                        typoDistricts += entry.district
                        if (typoDistricts.size > 1) break
                    }
                }
                return typoDistricts.singleOrNull()
            }
            return null
        }

        if (pats.isNotEmpty()) {
            val given = core.first()
            val districts = LinkedHashSet<String>(2)
            for (entry in dir.personEntries) {
                if (given in entry.coreTokens && entry.patronymics.any { it in pats }) {
                    districts += entry.district
                    if (districts.size > 1) break
                }
            }
            return districts.singleOrNull()
        }

        return null
    }

    /** Resolves `userId -> district` for every user in [users] whose district is present in the spreadsheet. */
    fun resolveUserDistricts(users: Iterable<UserInfo>): Map<Long, String> {
        val dir = districtDirectory
        if (dir.phoneToDistrict.isEmpty() && dir.personEntries.isEmpty()) return emptyMap()
        val result = LinkedHashMap<Long, String>()
        for (user in users) {
            if (user.id in result) continue
            val district = resolveUserDistrict(user)
            if (district != null) {
                result[user.id] = district
            }
        }
        return result
    }

    /** Extracts unique phone-addressable contacts found across the synchronized sheets. */
    fun extractContacts(): List<SpreadsheetContactEntry> = extractedContacts

    /**
     * Extracts unique phone-addressable contacts optionally restricted to [sheetFilter]
     * (e.g. `"Координаторы"`) and search [query], preserving carried-down district context.
     */
    fun extractContacts(
        sheetFilter: String?,
        query: String = "",
    ): List<SpreadsheetContactEntry> =
        if (sheetFilter == null && query.isBlank()) {
            extractedContacts
        } else {
            buildExtractedContacts(sheetFilter = sheetFilter, query = query)
        }

    /**
     * Searches rows across [sheets] (optionally restricted to [sheetFilter]).
     *
     * When [query] is blank, returns the first [limit] data rows so the viewer shows
     * table contents immediately. Multi-word queries require every word to match at
     * least one cell in the row or the sheet's title.
     */
    fun search(
        query: String,
        sheetFilter: String? = null,
        limit: Int = 80,
    ): List<SpreadsheetMatch> {
        if (limit <= 0) return emptyList()
        val normalizedQuery = normalizeQueryPhones(query.replace('\u0000', ' ').trim())
        val tokens =
            normalizedQuery
                .lowercase()
                .split(WHITESPACE_REGEX)
                .filter { it.isNotEmpty() }
        val results = ArrayList<SpreadsheetMatch>(limit.coerceAtMost(64))
        val index = searchIndex
        for (rowIndex in index.candidates(tokens)) {
            val row = index.rows[rowIndex]
            if (sheetFilter != null && row.sheetName != sheetFilter) continue
            val matched =
                tokens.isEmpty() ||
                    tokens.all { token ->
                        row.sheetLower.contains(token) ||
                            row.joinedLower.contains(token)
                    }
            if (matched) {
                results +=
                    SpreadsheetMatch(
                        sheetName = row.sheetName,
                        rowNumber = row.rowNumber,
                        headers = row.headers,
                        cells = row.cells,
                    )
                if (results.size >= limit) return results
            }
        }
        return results
    }

    /**
     * Automatically matches spreadsheet rows against an open conversation's [chatTitle],
     * optional 1:1 [peerPhone], and recent [messageTexts] (surnames, logins, phones, districts).
     *
     * Uses inverse-row-frequency weighting so specific identifiers (like a participant's
     * login `LVS16`, phone number, or surname `Комаров`) outrank broad words (like a district),
     * while generic conversational words are ignored.
     */
    fun matchChatContext(
        chatTitle: String?,
        messageTexts: List<String>,
        limit: Int = 10,
        peerPhone: String? = null,
    ): List<SpreadsheetMatch> {
        if (sheets.isEmpty() || limit <= 0) return emptyList()
        val candidates = extractContextTokens(chatTitle, messageTexts)
        val peerPhoneDigits = peerPhone?.let(::normalizeSpreadsheetPhoneDigits)
        if (candidates.isEmpty() && peerPhoneDigits == null) return emptyList()

        val index = searchIndex
        val indexedRows = index.rows
        if (indexedRows.isEmpty()) return emptyList()

        // Count each token's hits once and score only the matching rows.
        val scores = HashMap<Int, Int>()
        if (peerPhoneDigits != null) {
            val directMatches =
                index.exactWords[peerPhoneDigits]
                    ?: peerPhoneDigits.takeIf { it.length > 10 }?.let { index.exactWords[it.takeLast(10)] }
                    ?: emptyList()
            for (rowIndex in directMatches) {
                scores[rowIndex] = (scores[rowIndex] ?: 0) + 18
            }
        }
        val total = indexedRows.size
        for (token in candidates) {
            val matches =
                if (token.length < 5) {
                    index.exactWords[token].orEmpty()
                } else {
                    index.candidates(listOf(token)).filter { rowIndex ->
                        val row = indexedRows[rowIndex]
                        token in row.words ||
                            row.joinedLower.contains(token) ||
                            row.sheetLower.contains(token)
                    }
                }
            val hits = matches.size
            if (hits == 0) continue
            val isCode = token.any { it.isLetter() } && token.any { it.isDigit() }
            val isPhone = token.length in 10..12 && token.all { it.isDigit() }
            val weight =
                when {
                    (isCode || isPhone) && hits <= 10 -> 14
                    hits <= 3 -> 10
                    hits <= 12 -> 6
                    hits <= 45 -> 3
                    total <= 60 -> 2
                    else -> 0
                }
            if (weight > 0) {
                for (rowIndex in matches) {
                    val contribution = if (token in indexedRows[rowIndex].words) weight else (weight - 1).coerceAtLeast(1)
                    scores[rowIndex] = (scores[rowIndex] ?: 0) + contribution
                }
            }
        }
        if (sheets.size > 1) {
            val primarySheet = sheets.first().name
            for ((rowIndex, currentScore) in scores.entries.toList()) {
                if (currentScore >= 3 && indexedRows[rowIndex].sheetName == primarySheet) {
                    scores[rowIndex] = currentScore + 1
                }
            }
        }
        return bestSpreadsheetRows(scores, limit).map { rowIndex ->
            val row = indexedRows[rowIndex]
            SpreadsheetMatch(row.sheetName, row.rowNumber, row.headers, row.cells)
        }
    }
}

private fun bestSpreadsheetRows(
    scores: Map<Int, Int>,
    limit: Int,
): List<Int> {
    val order = compareByDescending<Int> { scores.getValue(it) }.thenBy { it }
    // Keep the worst retained row at the root so a better row can replace it.
    val heap = ArrayList<Int>(minOf(scores.size, limit))
    for ((row, score) in scores) {
        if (score < 3) continue
        if (heap.size < limit) {
            var position = heap.size
            heap.add(row)
            while (position > 0) {
                val parent = (position - 1) / 2
                if (order.compare(row, heap[parent]) <= 0) break
                heap[position] = heap[parent]
                position = parent
            }
            heap[position] = row
        } else if (order.compare(row, heap[0]) < 0) {
            var position = 0
            while (position < heap.size / 2) {
                var child = 2 * position + 1
                if (child + 1 < heap.size && order.compare(heap[child + 1], heap[child]) > 0) child++
                if (order.compare(row, heap[child]) >= 0) break
                heap[position] = heap[child]
                position = child
            }
            heap[position] = row
        }
    }
    heap.sortWith(order)
    return heap
}

/** A single matched row from [SpreadsheetSnapshot] paired with its sheet's column headers. */
data class SpreadsheetMatch(
    val sheetName: String,
    val rowNumber: Int,
    val headers: List<String>,
    val cells: List<String>,
) {
    /** Non-blank `(header, value)` pairs in column order, avoiding $O(\text{width})$ scans on sparse rows. */
    fun nonEmptyCellPairs(): List<Pair<String, String>> {
        if (cells is SparseCellList) {
            if (cells.populatedCells.isEmpty()) return emptyList()
            val sortedEntries = cells.populatedCells.entries.sortedBy { it.key }
            val out = ArrayList<Pair<String, String>>(sortedEntries.size)
            for ((index, rawVal) in sortedEntries) {
                val value = expandScientificIntegers(rawVal.trim())
                if (value.isEmpty()) continue
                val header = headers.getOrNull(index)?.trim().orEmpty()
                out += header to value
            }
            return out
        }
        return cells.mapIndexedNotNull { index, rawVal ->
            val value = expandScientificIntegers(rawVal.trim())
            if (value.isEmpty()) return@mapIndexedNotNull null
            val header = headers.getOrNull(index)?.trim().orEmpty()
            header to value
        }
    }

    /** Compact human-readable summary (`Header: Value · ...`) for UI cards and draft insertion. */
    fun formatSummary(includeSheet: Boolean = true): String {
        val body =
            nonEmptyCellPairs().joinToString(" · ") { (header, value) ->
                if (header.isNotEmpty() && !header.equals(value, ignoreCase = true)) {
                    "$header: $value"
                } else {
                    value
                }
            }
        return if (includeSheet && sheetName.isNotBlank()) {
            "[$sheetName #$rowNumber] $body"
        } else {
            body
        }
    }

    /** Extracts the primary phone-addressable contact from this row when it contains a valid phone number. */
    fun extractContact(fallbackContext: String = ""): SpreadsheetContactEntry? = extractAllContacts(fallbackContext).firstOrNull()

    /**
     * Extracts all unique phone-addressable contacts from this row.
     *
     * Prefers mobile numbers (`+7 9xx` / `+7 7xx` / international) over Russian landlines
     * (`+7 3xx/4xx/8xx`) when a row lists both an office phone and a mobile phone.
     */
    fun extractAllContacts(fallbackContext: String = ""): List<SpreadsheetContactEntry> {
        val pairs = nonEmptyCellPairs()
        if (pairs.isEmpty()) return emptyList()

        class PhoneCandidate(
            val digits: String,
            val rawLabel: String,
        )

        val candidates = ArrayList<PhoneCandidate>(2)
        val phoneCellIndices = HashSet<Int>(2)
        for (i in pairs.indices) {
            val cellPhones = extractAllPhonesFromCell(pairs[i].second)
            if (cellPhones.isNotEmpty()) {
                phoneCellIndices += i
                val singleInCell = cellPhones.size == 1
                for ((digits, rawSpan) in cellPhones) {
                    candidates +=
                        PhoneCandidate(
                            digits = digits,
                            rawLabel = if (singleInCell) pairs[i].second else rawSpan,
                        )
                }
            }
        }
        if (candidates.isEmpty()) return emptyList()

        val hasNonLandline = candidates.any { !isRussianLandlineDigits(it.digits) }
        val chosen =
            (if (hasNonLandline) candidates.filterNot { isRussianLandlineDigits(it.digits) } else candidates)
                .distinctBy { it.digits }

        var nameIdx =
            pairs.indices.firstOrNull { idx ->
                idx !in phoneCellIndices &&
                    pairs[idx].first.lowercase().let { h ->
                        h.contains("фио") ||
                            h.contains("имя") ||
                            h.contains("фамил") ||
                            h.contains("ответств") ||
                            h.contains("контакт") ||
                            h.contains("координатор") ||
                            h.contains("учител")
                    }
            } ?: -1
        if (nameIdx < 0) {
            nameIdx =
                pairs.indices.firstOrNull { idx ->
                    idx !in phoneCellIndices && looksLikePersonFio(pairs[idx].second)
                } ?: pairs.indices.firstOrNull { idx ->
                    idx !in phoneCellIndices && pairs[idx].second.any(Char::isLetter)
                } ?: -1
        }

        val rawName = if (nameIdx >= 0) pairs[nameIdx].second.trim() else ""
        val extractedEmail =
            pairs
                .firstNotNullOfOrNull { (_, rawVal) ->
                    EMAIL_SPAN_REGEX
                        .find(rawVal)
                        ?.value
                        ?.trim()
                        ?.lowercase()
                }.orEmpty()
        val extraParts = ArrayList<String>(3)
        for (i in pairs.indices) {
            if (i in phoneCellIndices || i == nameIdx) continue
            val value = pairs[i].second.trim()
            if (value.isNotEmpty() && value.any(Char::isLetter)) {
                extraParts += value
            }
        }
        val trimmedFallback = fallbackContext.trim()
        if (
            trimmedFallback.isNotEmpty() &&
            !trimmedFallback.equals(rawName, ignoreCase = true) &&
            extraParts.none { it.equals(trimmedFallback, ignoreCase = true) }
        ) {
            extraParts.add(0, trimmedFallback)
        }

        return chosen.map { candidate ->
            val e164 = "+${candidate.digits}"
            val rawPhoneValue = candidate.rawLabel
            val displayName = rawName.ifBlank { extraParts.firstOrNull() ?: rawPhoneValue.ifBlank { e164 } }
            val (firstName, lastName) = splitSpreadsheetPersonName(displayName)
            val contextLabel = extraParts.filterNot { it.equals(displayName, ignoreCase = true) }.joinToString(" · ")
            val subtitle =
                buildList {
                    if (contextLabel.isNotBlank()) add(contextLabel)
                    add(rawPhoneValue.ifBlank { e164 })
                }.joinToString(" · ")
            SpreadsheetContactEntry(
                displayName = displayName,
                firstName = firstName,
                lastName = lastName,
                phone = e164,
                subtitle = subtitle,
                email = extractedEmail,
            )
        }
    }
}

/** Phone-addressable contact extracted from a [SpreadsheetSnapshot] row. */
data class SpreadsheetContactEntry(
    val displayName: String,
    val firstName: String,
    val lastName: String,
    val phone: String,
    val subtitle: String,
    val email: String = "",
)

/** Thrown when reading a Google Spreadsheet fails because the link requires Google sign-in. */
class SpreadsheetAuthRequiredException(
    message: String = "Таблица ограничена настройками доступа — выполните вход в Google",
) : Exception(message)

/** Platform HTTP/content bytes loader for spreadsheet export URLs. */
fun interface SpreadsheetFetcher {
    suspend fun fetchBytes(url: String): ByteArray
}

/** Blob-backed persistence for the last loaded [SpreadsheetSnapshot]. */
class SpreadsheetCache(
    private val storage: AppStorage,
) {
    fun load(): SpreadsheetSnapshot? = storage.readJsonBlobOrDelete<SpreadsheetSnapshot>(BLOB_NAME)?.also { it.warmIndex() }

    fun save(snapshot: SpreadsheetSnapshot) {
        snapshot.warmIndex()
        storage.writeJsonBlob(BLOB_NAME, snapshot)
    }

    fun readRawBlob(): String? = storage.readBlob(BLOB_NAME)

    fun writeRawBlob(raw: String) = storage.writeBlob(BLOB_NAME, raw)

    fun clear() = storage.deleteBlob(BLOB_NAME)

    companion object {
        const val BLOB_NAME = "spreadsheet_data"
    }
}

private val GOOGLE_SHEETS_ID_REGEX = Regex("""docs\.google\.com/spreadsheets/d/([a-zA-Z0-9_-]+)""")
private val GOOGLE_SHEETS_GID_REGEX = Regex("""[?#&]gid=(\d+)""")
private val WHITESPACE_REGEX = Regex("""\s+""")
private val WORD_TOKEN_REGEX = Regex("""[\p{L}\p{N}_-]+""")
private val EMAIL_SPAN_REGEX = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
private val PHONE_SPAN_REGEX =
    Regex(
        """(?<!\d)(?:\+7|8|7)[\s().\u00A0-]*\d{3}[\s().\u00A0-]*\d{3}[\s().\u00A0-]*\d{2}[\s().\u00A0-]*\d{2}(?!\d)|""" +
            """(?<!\d)\+\d[\d\s().\u00A0-]{8,16}\d(?!\d)""",
    )

/** Extracts the `<spreadsheetId>` from a `docs.google.com/spreadsheets/d/<id>/...` URL, or null. */
fun parseGoogleSpreadsheetId(url: String): String? =
    GOOGLE_SHEETS_ID_REGEX
        .find(url)
        ?.groupValues
        ?.getOrNull(1)

/** Extracts the target worksheet `<gid>` from a Google Spreadsheet URL (`?gid=...` or `#gid=...`), or null. */
fun parseGoogleSpreadsheetGid(url: String): String? =
    GOOGLE_SHEETS_GID_REGEX
        .findAll(url)
        .lastOrNull()
        ?.groupValues
        ?.getOrNull(1)

/** Returns the direct CSV export URL for the specific `gid` in a Google Spreadsheet URL, or null. */
fun resolveGoogleSpreadsheetGidCsvUrl(url: String): String? {
    val trimmed = url.trim()
    val sheetId = parseGoogleSpreadsheetId(trimmed) ?: return null
    val gid = parseGoogleSpreadsheetGid(trimmed) ?: return null
    return "https://docs.google.com/spreadsheets/d/$sheetId/export?format=csv&gid=$gid"
}

/**
 * Resolves a user-configured Google Sheets / `.xlsx` / `.csv` URL into ordered download URLs.
 *
 * For Google Spreadsheets, prefers `/export?format=xlsx` so every worksheet tab is fetched
 * in a single request, with `/export?format=csv` (preserving `gid` if present) as fallback.
 */
fun resolveSpreadsheetExportUrls(url: String): List<String> {
    val trimmed = url.trim()
    if (trimmed.isEmpty()) return emptyList()
    val sheetId = parseGoogleSpreadsheetId(trimmed)
    if (sheetId != null) {
        val gid = parseGoogleSpreadsheetGid(trimmed)
        val xlsxUrl = "https://docs.google.com/spreadsheets/d/$sheetId/export?format=xlsx"
        val csvUrl =
            if (gid != null) {
                "https://docs.google.com/spreadsheets/d/$sheetId/export?format=csv&gid=$gid"
            } else {
                "https://docs.google.com/spreadsheets/d/$sheetId/export?format=csv"
            }
        return listOf(xlsxUrl, csvUrl)
    }
    val hasSupportedScheme =
        trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("content://", ignoreCase = true) ||
            trimmed.startsWith("file://", ignoreCase = true)
    return if (hasSupportedScheme) listOf(trimmed) else emptyList()
}

/**
 * Merges a targeted `gid` CSV export into full workbook [xlsxSheets]:
 * Promotes a uniquely matched worksheet and preserves its real title. If the CSV cannot be
 * matched by its data, adds it as a separate tab and keeps every workbook tab.
 */
internal fun mergeGidCsvIntoSheets(
    xlsxSheets: List<SheetTab>,
    gidCsvTabs: List<SheetTab>,
    gid: String,
): List<SheetTab> {
    val csvTab = gidCsvTabs.firstOrNull { it.rows.isNotEmpty() } ?: return xlsxSheets
    val csvFingerprints = sheetRowFingerprints(csvTab.rows)
    var bestIdx = -1
    var bestOverlap = 0
    var requiredOverlap = 1
    xlsxSheets.forEachIndexed { index, tab ->
        val tabPrints = sheetRowFingerprints(tab.rows)
        val overlap = csvFingerprints.count { it in tabPrints }
        if (overlap > bestOverlap) {
            bestOverlap = overlap
            bestIdx = index
            // A few incidental matches are insufficient for a larger export.
            requiredOverlap = (minOf(csvFingerprints.size, tabPrints.size) + 1) / 2
        } else if (overlap == bestOverlap) {
            bestIdx = -1
        }
    }
    if (bestIdx >= 0 && bestOverlap >= requiredOverlap) {
        val matched = xlsxSheets[bestIdx]
        val chosenRows = if (csvTab.rows.size >= matched.rows.size) csvTab.rows else matched.rows
        val primary = SheetTab(name = matched.name, rows = chosenRows)
        return buildList(xlsxSheets.size) {
            add(primary)
            xlsxSheets.forEachIndexed { idx, tab ->
                if (idx != bestIdx) add(tab)
            }
        }
    }
    val baseName = csvTab.name.takeIf { it.isNotBlank() && it != "Лист 1" } ?: "Лист ($gid)"
    val workbookNames = xlsxSheets.map { it.name.lowercase() }.toSet()
    var name = baseName
    var suffix = 2
    while (name.lowercase() in workbookNames) {
        name = "$baseName (${suffix++})"
    }
    return listOf(csvTab.copy(name = name)) + xlsxSheets
}

private fun sheetRowFingerprints(rows: List<List<String>>): Set<Map<Int, String>> =
    rows
        .asSequence()
        .drop(detectHeaderRowIndex(rows)?.plus(1) ?: 0)
        .take(25)
        .map { row ->
            buildMap {
                fun addCell(
                    index: Int,
                    cell: String,
                ) {
                    val value = cell.trim().lowercase()
                    if (value.isNotEmpty()) put(index, normalizeQueryPhones(value))
                }

                if (row is SparseCellList) {
                    row.populatedCells.forEach { (index, cell) -> addCell(index, cell) }
                } else {
                    row.forEachIndexed(::addCell)
                }
            }
        }.filter { it.isNotEmpty() }
        .toSet()

private fun detectHeaderRowIndex(rows: List<List<String>>): Int? {
    if (rows.size <= 1) return null
    if (nonBlankCellCount(rows[0]) <= 1 && rows.size >= 3) {
        val maxCandidate = minOf(3, rows.lastIndex - 1)
        for (idx in 1..maxCandidate) {
            if (nonBlankCellCount(rows[idx]) >= 3) return idx
        }
    }
    return 0
}

private fun nonBlankCellCount(row: List<String>): Int =
    if (row is SparseCellList) {
        row.populatedCells.values.count { it.isNotBlank() }
    } else {
        row.count { it.isNotBlank() }
    }

internal fun normalizeSpreadsheetPhoneDigits(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val digits = trimmed.filter(Char::isDigit)
    return normalizeRussianPhoneDigits(digits)
        ?: digits.takeIf { trimmed.startsWith('+') && it.length in 10..15 }
}

private val MULTI_PHONE_DELIMITER_REGEX = Regex("""[,;/\r\n]+""")

/** True for 11-digit `+7` numbers outside the `+7 9xx` (RU mobile) and `+7 7xx` (KZ mobile) ranges. */
private fun isRussianLandlineDigits(digits: String): Boolean =
    digits.length == 11 && digits[0] == '7' && digits[1] != '9' && digits[1] != '7'

private val SCIENTIFIC_INT_TOKEN_REGEX =
    Regex("""(?<![\p{L}\p{N}_.+-])([+]?)(\d+)(?:\.(\d+))?[eE]\+?(\d{1,2})(?![\p{L}\p{N}_.])""")

/**
 * Expands IEEE-754 scientific-notation integer tokens (e.g. `"7.9013992966E10"` from XLSX `<v>`
 * numeric cells) into plain digits (`"79013992966"`).
 */
internal fun expandScientificIntegers(text: String): String {
    if (!text.contains('E') && !text.contains('e')) return text
    return SCIENTIFIC_INT_TOKEN_REGEX.replace(text) { m ->
        val sign = m.groupValues[1]
        val whole = m.groupValues[2]
        val frac = m.groupValues[3]
        val exp = m.groupValues[4].toIntOrNull() ?: return@replace m.value
        if ((exp in 7..18 || (frac.isNotEmpty() && exp in 1..18)) && exp >= frac.length) {
            sign + whole + frac.padEnd(exp, '0')
        } else {
            m.value
        }
    }
}

private fun extractAllPhonesFromCell(cell: String): List<Pair<String, String>> {
    val trimmed = expandScientificIntegers(cell.trim())
    if (trimmed.isEmpty()) return emptyList()
    val results = ArrayList<Pair<String, String>>(2)
    val seen = HashSet<String>(2)
    val segments =
        if (trimmed.any { it == ',' || it == ';' || it == '/' || it == '\n' }) {
            trimmed.split(MULTI_PHONE_DELIMITER_REGEX)
        } else {
            listOf(trimmed)
        }
    for (part in segments) {
        val chunk = part.trim()
        if (chunk.isEmpty()) continue
        var matchedSpan = false
        for (m in PHONE_SPAN_REGEX.findAll(chunk)) {
            val norm = normalizeSpreadsheetPhoneDigits(m.value) ?: continue
            matchedSpan = true
            if (seen.add(norm)) results += norm to m.value.trim()
        }
        if (!matchedSpan && containsOnlyPhoneChars(chunk)) {
            val norm = normalizeSpreadsheetPhoneDigits(chunk)
            if (norm != null && seen.add(norm)) results += norm to chunk
        }
    }
    return results
}

private fun extractNormalizedPhoneFromCell(cell: String): String? {
    val all = extractAllPhonesFromCell(cell)
    if (all.isEmpty()) return null
    return all.firstOrNull { !isRussianLandlineDigits(it.first) }?.first ?: all.first().first
}

private fun collectPhoneTokens(
    cell: String,
    out: MutableList<String>,
) {
    for ((norm, _) in extractAllPhonesFromCell(cell)) {
        if (norm !in out) out += norm
    }
}

private fun normalizeQueryPhones(query: String): String {
    val expanded = expandScientificIntegers(query)
    if (containsOnlyPhoneChars(expanded)) {
        normalizeSpreadsheetPhoneDigits(expanded)?.let { return it }
    }
    return PHONE_SPAN_REGEX.replace(expanded) { m ->
        normalizeSpreadsheetPhoneDigits(m.value) ?: m.value
    }
}

private val PERSON_TOKEN_SPLIT_REGEX = Regex("""[^\p{L}]+""")

private fun isDistrictHeader(header: String): Boolean {
    val lower = header.trim().lowercase()
    return lower.contains("район") ||
        lower.contains("муниципал") ||
        lower.contains("город") ||
        lower.contains("округ")
}

private fun findDistrictColumnIndex(headers: List<String>): Int = headers.indexOfFirst(::isDistrictHeader)

private fun isValidDistrictLabel(raw: String): Boolean {
    val trimmed = raw.trim()
    if (trimmed.length !in 2..40 || !trimmed.any(Char::isLetter)) return false
    if (trimmed.any { it == ':' || it == '/' || it == '@' }) return false
    val lower = trimmed.lowercase()
    if (
        lower.startsWith("http") ||
        lower.startsWith("вход ") ||
        lower.startsWith("задач") ||
        lower.startsWith("чтобы ") ||
        lower.startsWith("примечан")
    ) {
        return false
    }
    return extractNormalizedPhoneFromCell(trimmed) == null
}

private fun isDistrictWorksheet(
    sheetName: String,
    headers: List<String>,
): Boolean {
    val trimmed = sheetName.trim()
    if (!isValidDistrictLabel(trimmed)) return false
    val lower = trimmed.lowercase()
    if (
        lower == "координаторы" ||
        lower.startsWith("лист") ||
        lower.startsWith("sheet") ||
        lower.startsWith("свод") ||
        lower.startsWith("итог") ||
        lower.startsWith("инструкц") ||
        lower.startsWith("памятк")
    ) {
        return false
    }
    val hasPersonHeader =
        headers.any { h ->
            val hl = h.lowercase()
            hl.contains("фио") || hl.contains("фамил") || hl.contains("имя") || hl.contains("участник")
        }
    val hasParticipantFields =
        headers.any { h ->
            val hl = h.lowercase()
            hl.contains("школ") || hl.contains("класс") || hl.contains("логин") || hl.contains("парол")
        }
    return hasPersonHeader && hasParticipantFields
}

private fun findPersonNameColumnIndex(
    headers: List<String>,
    excludeCol: Int,
): Int =
    headers.indices.firstOrNull { idx ->
        idx != excludeCol &&
            headers[idx].lowercase().let { h ->
                h.contains("фио") ||
                    h.contains("имя") ||
                    h.contains("фамил") ||
                    h.contains("ответств") ||
                    h.contains("контакт") ||
                    h.contains("координатор") ||
                    h.contains("учител")
            }
    } ?: -1

private fun findRoleOrGradeColumnIndex(headers: List<String>): Int =
    headers.indexOfFirst { h ->
        val lower = h.lowercase()
        lower.contains("класс") || lower.contains("должност") || lower.contains("роль") || lower.contains("статус")
    }

private fun isAdultRoleCell(raw: String): Boolean {
    val trimmed = raw.trim()
    if (trimmed.length < 3 || trimmed.any(Char::isDigit)) return false
    val lower = trimmed.lowercase()
    return lower.contains("учител") ||
        lower.contains("методист") ||
        lower.contains("координ") ||
        lower.contains("организ") ||
        lower.contains("педагог") ||
        lower.contains("преподав") ||
        lower.contains("наставн") ||
        lower.contains("сопровожд") ||
        lower.contains("руковод") ||
        lower.contains("директор") ||
        lower.contains("завуч") ||
        lower.contains("специалист") ||
        lower.contains("тьютор")
}

private fun findFallbackFioCell(
    row: List<String>,
    excludeCol: Int,
): String? {
    if (row is SparseCellList) {
        for ((idx, raw) in row.populatedCells) {
            if (idx == excludeCol) continue
            val trimmed = raw.trim()
            if (looksLikePersonFio(trimmed)) return trimmed
        }
        return null
    }
    for (idx in row.indices) {
        if (idx == excludeCol) continue
        val trimmed = row[idx].trim()
        if (looksLikePersonFio(trimmed)) return trimmed
    }
    return null
}

private fun normalizePersonNameToken(raw: String): String =
    when (val base = raw.lowercase().replace('ё', 'е')) {
        "наталья" -> "наталия"
        "софья" -> "софия"
        "дарья" -> "дария"
        "марья" -> "мария"
        else -> base
    }

private fun isRussianPatronymicToken(token: String): Boolean =
    token.length >= 5 &&
        (token.endsWith("вна") || token.endsWith("вич") || token.endsWith("чна") || token.endsWith("ьич"))

private fun splitNormalizedPersonTokens(text: String): Pair<Set<String>, Set<String>> {
    val core = LinkedHashSet<String>(3)
    val pats = LinkedHashSet<String>(1)
    for (part in text.split(PERSON_TOKEN_SPLIT_REGEX)) {
        if (part.length < 2 || !part.all(Char::isLetter)) continue
        val norm = normalizePersonNameToken(part)
        if (isRussianPatronymicToken(norm)) {
            pats += norm
        } else {
            core += norm
        }
    }
    return core to pats
}

private fun matchesGivenAndSingleTypoSurname(
    userCore: Set<String>,
    entryCore: Set<String>,
): Boolean {
    val userList = userCore.toList()
    if (userList.size != 2) return false
    for (givenIdx in 0..1) {
        val given = userList[givenIdx]
        val surname = userList[1 - givenIdx]
        if (surname.length < 7 || given !in entryCore) continue
        for (entryToken in entryCore) {
            if (entryToken == given || entryToken.length < 7) continue
            if (isSingleCharacterEdit(surname, entryToken)) return true
        }
    }
    return false
}

private fun isSingleCharacterEdit(
    a: String,
    b: String,
): Boolean {
    if (a == b) return false
    val diff = a.length - b.length
    if (diff < -1 || diff > 1) return false
    if (diff == 0) {
        var mismatches = 0
        for (i in a.indices) {
            if (a[i] != b[i] && ++mismatches > 1) return false
        }
        return mismatches == 1
    }
    val shorter = if (a.length < b.length) a else b
    val longer = if (a.length < b.length) b else a
    var si = 0
    var li = 0
    var skipped = false
    while (si < shorter.length && li < longer.length) {
        if (shorter[si] == longer[li]) {
            si++
            li++
        } else {
            if (skipped) return false
            skipped = true
            li++
        }
    }
    return true
}

private fun looksLikePersonFio(text: String): Boolean {
    val clean = text.trim()
    if (clean.length < 5 || clean.any(Char::isDigit)) return false
    val parts = clean.split(WHITESPACE_REGEX).filter { it.isNotEmpty() }
    if (parts.size !in 2..4) return false
    return parts.all { part ->
        val first = part.first()
        first.isLetter() && first.isUpperCase()
    }
}

private fun splitSpreadsheetPersonName(displayName: String): Pair<String, String> {
    val parts = displayName.trim().split(WHITESPACE_REGEX).filter { it.isNotEmpty() }
    return when {
        parts.isEmpty() -> displayName.trim() to ""
        parts.size == 1 -> parts[0] to ""
        // Russian FIO ("Фамилия Имя Отчество") -> firstName = "Имя Отчество", lastName = "Фамилия"
        parts.size >= 3 &&
            parts[2].lowercase().let { p ->
                p.endsWith("вна") || p.endsWith("вич") || p.endsWith("чна") || p.endsWith("ьич")
            } -> parts.drop(1).joinToString(" ") to parts[0]
        else -> parts[0] to parts.drop(1).joinToString(" ")
    }
}

private fun extractContextTokens(
    chatTitle: String?,
    messageTexts: List<String>,
): Set<String> {
    val tokens = LinkedHashSet<String>()
    val sources =
        buildList {
            if (!chatTitle.isNullOrBlank()) add(chatTitle)
            addAll(messageTexts.takeLast(15))
        }
    for (source in sources) {
        for (phoneMatch in PHONE_SPAN_REGEX.findAll(source)) {
            normalizeSpreadsheetPhoneDigits(phoneMatch.value)?.let { tokens += it }
        }
        for (match in WORD_TOKEN_REGEX.findAll(source.lowercase())) {
            val word = match.value.trim('-', '_')
            if (word.length < 3 || word in CONTEXT_STOP_WORDS) continue
            val hasLetter = word.any { it.isLetter() }
            val hasDigit = word.any { it.isDigit() }
            val keep =
                when {
                    // Login / participant code like "lvs16", "lom104", "spb_12" (skip "9а", "10б").
                    hasLetter && hasDigit -> word.count { it.isLetter() } >= 2
                    // Pure numeric ID / phone / code (skip years 2024..2027 and common ports).
                    hasDigit -> word.length >= 5 && word !in IGNORED_NUMBERS
                    // Regular word (surname, school, district, city).
                    else -> word.length >= 4
                }
            if (keep) tokens += word
        }
    }
    return tokens
}

private val IGNORED_NUMBERS = setOf("2024", "2025", "2026", "2027")

private val CONTEXT_STOP_WORDS =
    setOf(
        "привет",
        "здравствуйте",
        "добрый",
        "доброе",
        "доброго",
        "день",
        "утро",
        "вечер",
        "спасибо",
        "пожалуйста",
        "можно",
        "нужно",
        "надо",
        "когда",
        "почему",
        "зачем",
        "сейчас",
        "сегодня",
        "вчера",
        "завтра",
        "через",
        "после",
        "перед",
        "только",
        "очень",
        "будет",
        "были",
        "было",
        "есть",
        "нету",
        "этот",
        "этого",
        "этой",
        "этим",
        "такой",
        "какой",
        "какие",
        "который",
        "которая",
        "которые",
        "участник",
        "участники",
        "участников",
        "участника",
        "учитель",
        "учителя",
        "учителей",
        "список",
        "списки",
        "списке",
        "таблица",
        "таблице",
        "таблицу",
        "логин",
        "логины",
        "пароль",
        "пароли",
        "класс",
        "класса",
        "классе",
        "школа",
        "школы",
        "школе",
        "район",
        "района",
        "районе",
        "олимпиада",
        "олимпиады",
        "олимпиаде",
        "информатика",
        "информатике",
        "программирование",
        "программированию",
        "ссылка",
        "ссылку",
        "ссылке",
        "сайт",
        "сайте",
        "зеркало",
        "ошибка",
        "неверный",
        "войти",
        "вход",
        "доступ",
        "проблема",
        "проблемы",
        "вопрос",
        "вопросы",
        "ответ",
        "отправить",
        "написать",
        "проверить",
        "посмотрите",
        "подскажите",
        "коллеги",
        "http",
        "https",
        "tsweb",
        "mirror",
        "google",
        "docs",
        "spreadsheets",
        "edit",
        "cloudflare",
    )

/** Parses `.xlsx` or `.csv`/`.tsv` bytes into worksheet tabs. */
expect fun parseSpreadsheetBytes(
    bytes: ByteArray,
    defaultSheetName: String = "Лист 1",
): List<SheetTab>

/** Platform HTTP/content fetcher for spreadsheet export URLs. */
expect val PlatformSpreadsheetFetcher: SpreadsheetFetcher
