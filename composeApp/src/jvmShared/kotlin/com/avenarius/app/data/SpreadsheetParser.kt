package com.avenarius.app.data

import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.math.BigDecimal
import java.util.zip.ZipInputStream
import javax.xml.parsers.SAXParserFactory

private const val MAX_UNZIPPED_BYTES = 64 * 1024 * 1024
internal const val MAX_SPREADSHEET_FILE_BYTES = 32 * 1024 * 1024

internal fun readBoundedSpreadsheetBytes(
    stream: InputStream,
    maxBytes: Int = MAX_SPREADSHEET_FILE_BYTES,
): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    var total = 0
    while (true) {
        val n = stream.read(buffer)
        if (n < 0) break
        total += n
        if (total > maxBytes) {
            throw IllegalArgumentException("Файл таблицы слишком велик (> ${maxBytes / (1024 * 1024)} МБ)")
        }
        out.write(buffer, 0, n)
    }
    return out.toByteArray()
}

/**
 * Validates HTTP status, sign-in redirect/HTML responses, and declared
 * `Content-Length` before reading bounded spreadsheet bytes. Shared between
 * Android (OkHttp) and Desktop (`java.net.http.HttpClient`).
 */
internal fun readValidatedSpreadsheetHttpResponse(
    requestUrl: String,
    statusCode: Int,
    finalHost: String,
    contentType: String?,
    contentLength: Long,
    bodyStream: InputStream?,
    maxBytes: Int = MAX_SPREADSHEET_FILE_BYTES,
): ByteArray {
    if (statusCode == 401 || statusCode == 403 || finalHost.equals("accounts.google.com", ignoreCase = true)) {
        throw SpreadsheetAuthRequiredException()
    }
    if (statusCode !in 200..299) {
        throw IllegalStateException("Ошибка загрузки таблицы (HTTP $statusCode)")
    }
    if (contentType.orEmpty().contains("text/html", ignoreCase = true) && requestUrl.contains("/export?")) {
        throw SpreadsheetAuthRequiredException()
    }
    if (contentLength > maxBytes) {
        throw IllegalArgumentException(
            "Файл таблицы слишком велик (> ${maxBytes / (1024 * 1024)} МБ)",
        )
    }
    return bodyStream?.let { readBoundedSpreadsheetBytes(it, maxBytes) } ?: ByteArray(0)
}

private val AUTHENTICATED_SPREADSHEET_PATH_REGEX = Regex("""/spreadsheets/(?:u/\d+/)?d/""", RegexOption.IGNORE_CASE)

/**
 * Returns `true` when [url] has landed on an authenticated Google Docs page
 * (rather than an intermediate `ServiceLogin` / `/signin` redirect).
 */
internal fun isAuthenticatedGoogleDocsUrl(
    url: String,
    requireSpreadsheetPath: Boolean = false,
): Boolean =
    url.contains("docs.google.com", ignoreCase = true) &&
        !url.contains("ServiceLogin", ignoreCase = true) &&
        !url.contains("/signin", ignoreCase = true) &&
        !url.contains("AccountChooser", ignoreCase = true) &&
        (!requireSpreadsheetPath || AUTHENTICATED_SPREADSHEET_PATH_REGEX.containsMatchIn(url))

actual fun parseSpreadsheetBytes(
    bytes: ByteArray,
    defaultSheetName: String,
): List<SheetTab> {
    if (bytes.isEmpty()) throw IllegalArgumentException("Файл таблицы пуст")
    return if (isZipArchive(bytes)) {
        parseXlsxBytes(bytes)
    } else {
        parseDelimitedText(bytes.decodeToString(), defaultSheetName)
    }
}

private fun isZipArchive(bytes: ByteArray): Boolean =
    bytes.size >= 4 &&
        bytes[0] == 0x50.toByte() &&
        bytes[1] == 0x4B.toByte() &&
        bytes[2] == 0x03.toByte() &&
        bytes[3] == 0x04.toByte()

private fun parseXlsxBytes(bytes: ByteArray): List<SheetTab> {
    val entries = unzipEntries(bytes)
    val workbookBytes =
        entries["xl/workbook.xml"]
            ?: throw IllegalArgumentException("Некорректный формат XLSX (нет xl/workbook.xml)")

    val sharedStrings = entries["xl/sharedStrings.xml"]?.let(::parseSharedStrings).orEmpty()
    val rels = entries["xl/_rels/workbook.xml.rels"]?.let(::parseWorkbookRels).orEmpty()
    val sheetSpecs = parseWorkbookSheets(workbookBytes)

    val tabs = ArrayList<SheetTab>(sheetSpecs.size)
    sheetSpecs.forEachIndexed { index, (rawName, relId) ->
        val name = rawName.ifBlank { "Лист ${index + 1}" }
        val targetPath =
            rels[relId]?.let(::normalizeXlTarget)
                ?: "xl/worksheets/sheet${index + 1}.xml"
        val sheetBytes =
            entries[targetPath]
                ?: entries["xl/worksheets/sheet${index + 1}.xml"]
                ?: return@forEachIndexed
        val rows = parseWorksheet(sheetBytes, sharedStrings)
        tabs += SheetTab(name = name, rows = rows)
    }
    return tabs
}

private fun isRelevantXlsxEntry(entryName: String): Boolean =
    entryName == "xl/workbook.xml" ||
        entryName == "xl/sharedStrings.xml" ||
        entryName == "xl/_rels/workbook.xml.rels" ||
        (entryName.startsWith("xl/worksheets/") && entryName.endsWith(".xml")) ||
        (entryName.startsWith("xl/sheet") && entryName.endsWith(".xml"))

private fun unzipEntries(bytes: ByteArray): Map<String, ByteArray> {
    val result = HashMap<String, ByteArray>()
    var totalRead = 0
    ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
        val buffer = ByteArray(8192)
        while (true) {
            val entry = zis.nextEntry ?: break
            if (!entry.isDirectory) {
                val entryName = entry.name.replace('\\', '/').trimStart('/')
                if (isRelevantXlsxEntry(entryName)) {
                    val out = ByteArrayOutputStream()
                    while (true) {
                        val n = zis.read(buffer)
                        if (n < 0) break
                        totalRead += n
                        if (totalRead > MAX_UNZIPPED_BYTES) {
                            throw IllegalArgumentException("Таблица слишком велика (> 64 МБ)")
                        }
                        out.write(buffer, 0, n)
                    }
                    result[entryName] = out.toByteArray()
                }
            }
            zis.closeEntry()
        }
    }
    return result
}

private fun normalizeXlTarget(target: String): String {
    val clean = target.replace('\\', '/').trim()
    return when {
        clean.startsWith("/xl/") -> clean.removePrefix("/")
        clean.startsWith("xl/") -> clean
        else -> "xl/${clean.trimStart('/')}"
    }
}

private fun parseWorkbookSheets(bytes: ByteArray): List<Pair<String, String>> {
    val sheets = ArrayList<Pair<String, String>>()
    parseXmlSax(
        bytes,
        object : DefaultHandler() {
            override fun startElement(
                uri: String?,
                localName: String?,
                qName: String?,
                attributes: Attributes,
            ) {
                if (saxLocalName(localName, qName) == "sheet") {
                    val name = attributes.getValue("name").orEmpty()
                    val relId =
                        attributes
                            .getValue("http://schemas.openxmlformats.org/officeDocument/2006/relationships", "id")
                            .orEmpty()
                            .ifBlank { attributes.getValue("r:id").orEmpty() }
                    sheets += name to relId
                }
            }
        },
    )
    return sheets
}

private fun parseWorkbookRels(bytes: ByteArray): Map<String, String> {
    val map = HashMap<String, String>()
    parseXmlSax(
        bytes,
        object : DefaultHandler() {
            override fun startElement(
                uri: String?,
                localName: String?,
                qName: String?,
                attributes: Attributes,
            ) {
                if (saxLocalName(localName, qName) == "Relationship") {
                    val id = attributes.getValue("Id").orEmpty()
                    val target = attributes.getValue("Target").orEmpty()
                    if (id.isNotBlank() && target.isNotBlank()) {
                        map[id] = target
                    }
                }
            }
        },
    )
    return map
}

private fun parseSharedStrings(bytes: ByteArray): List<String> {
    val items = ArrayList<String>()
    val sb = StringBuilder()
    var inSi = false
    var rPhDepth = 0
    var inT = false
    parseXmlSax(
        bytes,
        object : DefaultHandler() {
            override fun startElement(
                uri: String?,
                localName: String?,
                qName: String?,
                attributes: Attributes,
            ) {
                when (saxLocalName(localName, qName)) {
                    "si" -> {
                        inSi = true
                        rPhDepth = 0
                        inT = false
                        sb.setLength(0)
                    }
                    "rPh" -> if (inSi) rPhDepth++
                    "t" -> if (inSi && rPhDepth == 0) inT = true
                }
            }

            override fun characters(
                ch: CharArray,
                start: Int,
                length: Int,
            ) {
                if (inT) sb.append(ch, start, length)
            }

            override fun endElement(
                uri: String?,
                localName: String?,
                qName: String?,
            ) {
                when (saxLocalName(localName, qName)) {
                    "t" -> inT = false
                    "rPh" -> if (rPhDepth > 0) rPhDepth--
                    "si" -> {
                        if (inSi) {
                            items += sb.toString()
                            inSi = false
                        }
                    }
                }
            }
        },
    )
    return items
}

private fun parseWorksheet(
    bytes: ByteArray,
    sharedStrings: List<String>,
): List<List<String>> {
    val rows = ArrayList<List<String>>()
    val sb = StringBuilder()
    var inRow = false
    var cells = HashMap<Int, String>()
    var nextCol = 0
    var inCell = false
    var cellType = ""
    var cellColIndex = 0
    var rPhDepth = 0
    var inValue = false
    var inInlineText = false

    parseXmlSax(
        bytes,
        object : DefaultHandler() {
            override fun startElement(
                uri: String?,
                localName: String?,
                qName: String?,
                attributes: Attributes,
            ) {
                when (saxLocalName(localName, qName)) {
                    "row" -> {
                        inRow = true
                        cells = HashMap()
                        nextCol = 0
                    }
                    "c" -> {
                        if (inRow) {
                            inCell = true
                            cellType = attributes.getValue("t").orEmpty()
                            cellColIndex = parseCellColumnIndex(attributes.getValue("r").orEmpty()) ?: nextCol
                            rPhDepth = 0
                            inValue = false
                            inInlineText = false
                            sb.setLength(0)
                        }
                    }
                    "rPh" -> if (inCell) rPhDepth++
                    "v" -> {
                        if (inCell && cellType != "inlineStr") {
                            inValue = true
                            sb.setLength(0)
                        }
                    }
                    "t" -> {
                        if (inCell && cellType == "inlineStr" && rPhDepth == 0) {
                            inInlineText = true
                        }
                    }
                }
            }

            override fun characters(
                ch: CharArray,
                start: Int,
                length: Int,
            ) {
                if (inValue || inInlineText) sb.append(ch, start, length)
            }

            override fun endElement(
                uri: String?,
                localName: String?,
                qName: String?,
            ) {
                when (saxLocalName(localName, qName)) {
                    "v" -> inValue = false
                    "t" -> inInlineText = false
                    "rPh" -> if (rPhDepth > 0) rPhDepth--
                    "c" -> {
                        if (inCell) {
                            val raw = sb.toString()
                            val resolved =
                                when (cellType) {
                                    "inlineStr" -> raw
                                    "s" -> {
                                        val idx = raw.trim().toIntOrNull()
                                        if (idx != null && idx in sharedStrings.indices) sharedStrings[idx] else raw
                                    }
                                    "b" ->
                                        if (raw.trim() == "1" || raw.trim().equals("true", ignoreCase = true)) {
                                            "TRUE"
                                        } else {
                                            "FALSE"
                                        }
                                    "", "n" -> formatXlsxNumericValue(raw)
                                    else -> raw
                                }.trim()
                            if (resolved.isEmpty()) {
                                cells.remove(cellColIndex)
                            } else {
                                cells[cellColIndex] = resolved
                            }
                            nextCol = cellColIndex + 1
                            inCell = false
                        }
                    }
                    "row" -> {
                        if (inRow) {
                            val lastColumn = cells.keys.maxOrNull()
                            if (lastColumn != null) {
                                val width = lastColumn + 1
                                rows +=
                                    if (width - cells.size <= cells.size) {
                                        List(width) { cells[it].orEmpty() }
                                    } else {
                                        SparseWorksheetRow(width, cells)
                                    }
                            }
                            inRow = false
                        }
                    }
                }
            }
        },
    )
    return rows
}

private class SparseWorksheetRow(
    override val size: Int,
    override val populatedCells: Map<Int, String>,
) : AbstractList<String>(),
    SparseCellList,
    RandomAccess {
    override fun get(index: Int): String {
        if (index !in indices) throw IndexOutOfBoundsException("Index $index, size $size")
        return populatedCells[index].orEmpty()
    }
}

private val XLSX_SCIENTIFIC_NUMBER_REGEX = Regex("""^[+-]?\d+(?:\.\d+)?[eE][+-]?\d+$""")

/**
 * Formats IEEE-754 scientific-notation numeric cell values from XLSX `<v>` tags
 * (such as Google Sheets' `<v>7.9013992966E10</v>` for 11-digit phone numbers)
 * back into plain decimal strings (`"79013992966"`).
 */
internal fun formatXlsxNumericValue(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || (!trimmed.contains('E') && !trimmed.contains('e'))) return trimmed
    if (!XLSX_SCIENTIFIC_NUMBER_REGEX.matches(trimmed)) return trimmed
    return try {
        val bd = BigDecimal(trimmed).stripTrailingZeros()
        if (bd.scale() in -20..12) bd.toPlainString() else trimmed
    } catch (_: NumberFormatException) {
        trimmed
    }
}

/** Converts an Excel cell reference like `"A1"` -> `0`, `"C15"` -> `2`, `"AA3"` -> `26`. */
internal fun parseCellColumnIndex(ref: String): Int? {
    if (ref.isEmpty()) return null
    var col = 0
    var hasLetters = false
    for (ch in ref) {
        val upper = ch.uppercaseChar()
        if (upper in 'A'..'Z') {
            hasLetters = true
            val digit = upper - 'A' + 1
            if (col > (Int.MAX_VALUE - digit) / 26) return null
            col = col * 26 + digit
        } else {
            break
        }
    }
    return if (hasLetters) col - 1 else null
}

private fun parseXmlSax(
    bytes: ByteArray,
    handler: DefaultHandler,
) {
    val factory =
        SAXParserFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { isXIncludeAware = false }
        }
    factory.newSAXParser().parse(ByteArrayInputStream(bytes), handler)
}

private fun saxLocalName(
    localName: String?,
    qName: String?,
): String = if (!localName.isNullOrEmpty()) localName else qName.orEmpty().substringAfter(':')

private fun parseDelimitedText(
    rawText: String,
    defaultSheetName: String,
): List<SheetTab> {
    val text = rawText.removePrefix("\uFEFF")
    val probe = text.trimStart()
    if (probe.startsWith("<!DOCTYPE html", ignoreCase = true) ||
        probe.startsWith("<html", ignoreCase = true) ||
        probe.contains("accounts.google.com/ServiceLogin", ignoreCase = true)
    ) {
        throw SpreadsheetAuthRequiredException()
    }

    val firstLine = text.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
    val delimiter = if (firstLine.contains('\t') && !firstLine.contains(',')) '\t' else ','
    val rows = parseCsvRows(text, delimiter)
    return if (rows.isEmpty()) emptyList() else listOf(SheetTab(name = defaultSheetName, rows = rows))
}

private fun parseCsvRows(
    text: String,
    delimiter: Char,
): List<List<String>> {
    val rows = ArrayList<List<String>>()
    var currentRow = ArrayList<String>()
    val currentCell = StringBuilder()
    var inQuotes = false
    var i = 0

    fun finishRow() {
        currentRow.add(currentCell.toString().trim())
        currentCell.setLength(0)
        val trimmed = trimTrailingEmpty(currentRow)
        if (trimmed.any { it.isNotBlank() }) {
            rows += trimmed
        }
        currentRow = ArrayList()
    }

    while (i < text.length) {
        val ch = text[i]
        when {
            inQuotes -> {
                if (ch == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') {
                        currentCell.append('"')
                        i += 2
                        continue
                    } else {
                        inQuotes = false
                    }
                } else {
                    currentCell.append(ch)
                }
            }
            ch == '"' && currentCell.isEmpty() -> inQuotes = true
            ch == delimiter -> {
                currentRow.add(currentCell.toString().trim())
                currentCell.setLength(0)
            }
            ch == '\r' -> {
                finishRow()
                if (i + 1 < text.length && text[i + 1] == '\n') i++
            }
            ch == '\n' -> finishRow()
            else -> currentCell.append(ch)
        }
        i++
    }
    if (currentCell.isNotEmpty() || currentRow.isNotEmpty()) {
        finishRow()
    }
    return rows
}

private fun trimTrailingEmpty(cells: List<String>): List<String> {
    var lastNonEmpty = cells.lastIndex
    while (lastNonEmpty >= 0 && cells[lastNonEmpty].isBlank()) {
        lastNonEmpty--
    }
    return if (lastNonEmpty < 0) emptyList() else cells.subList(0, lastNonEmpty + 1).toList()
}
