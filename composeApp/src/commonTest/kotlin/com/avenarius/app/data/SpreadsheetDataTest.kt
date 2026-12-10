package com.avenarius.app.data

import com.avenarius.app.net.DemoMaxApi
import com.avenarius.app.ui.AppViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SpreadsheetDataTest {
    private val testDispatcher = UnconfinedTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun parseGoogleSpreadsheetIdAndExportUrls() {
        val configuredUrl = "https://docs.google.com/spreadsheets/d/test_sheet_alpha/edit?gid=777#gid=777"
        assertEquals("test_sheet_alpha", parseGoogleSpreadsheetId(configuredUrl))
        assertEquals("777", parseGoogleSpreadsheetGid(configuredUrl))
        assertEquals(
            "https://docs.google.com/spreadsheets/d/test_sheet_alpha/export?format=csv&gid=777",
            resolveGoogleSpreadsheetGidCsvUrl(configuredUrl),
        )
        assertEquals(
            listOf(
                "https://docs.google.com/spreadsheets/d/test_sheet_alpha/export?format=xlsx",
                "https://docs.google.com/spreadsheets/d/test_sheet_alpha/export?format=csv&gid=777",
            ),
            resolveSpreadsheetExportUrls(configuredUrl),
        )

        assertEquals("", Prefs(InMemoryStorage()).spreadsheetUrl)

        val noGid = "https://docs.google.com/spreadsheets/d/sheet_ABC-99/edit"
        assertNull(parseGoogleSpreadsheetGid(noGid))
        assertNull(resolveGoogleSpreadsheetGidCsvUrl(noGid))
        assertEquals(
            listOf(
                "https://docs.google.com/spreadsheets/d/sheet_ABC-99/export?format=xlsx",
                "https://docs.google.com/spreadsheets/d/sheet_ABC-99/export?format=csv",
            ),
            resolveSpreadsheetExportUrls(noGid),
        )

        assertEquals(
            listOf("https://example.org/participants.xlsx"),
            resolveSpreadsheetExportUrls(" https://example.org/participants.xlsx "),
        )
        assertEquals(emptyList(), resolveSpreadsheetExportUrls("not-a-valid-url"))
        assertEquals(emptyList(), resolveSpreadsheetExportUrls("   "))
    }

    @Test
    fun parseXlsxWorkbookWithMultipleSheetsAndSparseColumns() {
        val xlsxBytes =
            buildTestXlsx(
                sharedStrings = listOf("ФИО", "Район", "Логин", "Комаров Артём", "Всеволожский", "LVS16"),
                sheets =
                    listOf(
                        "Участники" to
                            """
                            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                              <sheetData>
                                <row r="1">
                                  <c r="A1" t="s"><v>0</v></c>
                                  <c r="B1" t="s"><v>1</v></c>
                                  <c r="D1" t="s"><v>2</v></c>
                                </row>
                                <row r="2">
                                  <c r="A2" t="s"><v>3</v></c>
                                  <c r="B2" t="s"><v>4</v></c>
                                  <c r="C2"><v>9</v></c>
                                  <c r="D2" t="s"><v>5</v></c>
                                </row>
                                <row r="3">
                                  <c r="XFD3"><v>9000</v></c>
                                  <c r="A3"><v>1000</v></c>
                                  <c r="B3"><v>2</v></c>
                                  <c r="B3"/>
                                  <c r="XFE3"/>
                                </row>
                              </sheetData>
                            </worksheet>
                            """.trimIndent(),
                        "Координаторы" to
                            """
                            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                              <sheetData>
                                <row r="1">
                                  <c r="A1" t="inlineStr"><is><t>Район</t></is></c>
                                  <c r="B1" t="inlineStr"><is><t>Ответственный</t></is></c>
                                </row>
                                <row r="2">
                                  <c r="A2" t="inlineStr"><is><t>Ломоносовский</t></is></c>
                                  <c r="B2" t="inlineStr"><is><t>Евгения</t></is></c>
                                </row>
                              </sheetData>
                            </worksheet>
                            """.trimIndent(),
                    ),
            )

        val tabs = parseSpreadsheetBytes(xlsxBytes)
        assertEquals(2, tabs.size)
        val wideRow = tabs[0].rows[2]
        assertEquals(16_384, wideRow.size)
        assertEquals("1000", wideRow.first())
        assertEquals("", wideRow[1])
        assertEquals("", wideRow[16_382])
        assertEquals("9000", wideRow.last())
        assertEquals("Участники", tabs[0].name)
        assertEquals(listOf("ФИО", "Район", "", "Логин"), tabs[0].rows[0])
        assertEquals(listOf("Комаров Артём", "Всеволожский", "9", "LVS16"), tabs[0].rows[1])

        assertEquals("Координаторы", tabs[1].name)
        assertEquals(listOf("Ломоносовский", "Евгения"), tabs[1].rows[1])

        // Sparse wide rows index, search, and summarize without scanning empty intermediate columns.
        val sparseSnapshot = SpreadsheetSnapshot(sourceUrl = "test://sparse", fetchedAt = 1L, sheets = tabs)
        val sparseHits = sparseSnapshot.search("1000 9000", sheetFilter = "Участники")
        assertEquals(1, sparseHits.size)
        assertEquals(listOf("ФИО" to "1000", "" to "9000"), sparseHits.single().nonEmptyCellPairs())
        assertEquals("[Участники #3] ФИО: 1000 · 9000", sparseHits.single().formatSummary())
    }

    @Test
    fun parseCsvTsvAndDetectHtmlAuthRedirect() {
        val csv =
            "\uFEFFФИО,Район,Комментарий\r\n" +
                "\"Иванов, Илья\",Гатчинский,\"Школа \"\"Интеллект\"\"\"\r\n" +
                "Петрова Анна,Ломоносовский,LOM104\r\n"
        val tabs = parseSpreadsheetBytes(csv.encodeToByteArray(), defaultSheetName = "Список")
        assertEquals(1, tabs.size)
        assertEquals("Список", tabs[0].name)
        assertEquals(3, tabs[0].rows.size)
        assertEquals(listOf("Иванов, Илья", "Гатчинский", "Школа \"Интеллект\""), tabs[0].rows[1])

        val tsv = "Логин\tПароль\nVSV01\tsec123\n"
        val tsvTabs = parseSpreadsheetBytes(tsv.encodeToByteArray())
        assertEquals(listOf("VSV01", "sec123"), tsvTabs.single().rows[1])

        val htmlLogin = "<!DOCTYPE html><html><body>accounts.google.com/ServiceLogin</body></html>"
        assertFailsWith<SpreadsheetAuthRequiredException> {
            parseSpreadsheetBytes(htmlLogin.encodeToByteArray())
        }
    }

    @Test
    fun parseXlsxRichTextAndBooleansWithMissingCellReferences() {
        val xlsxBytes =
            buildTestXlsx(
                sharedStrings = listOf("North Campus"),
                sheets =
                    listOf(
                        "" to
                            """
                            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                              <sheetData>
                                <row>
                                  <c t="s"><v>0</v></c>
                                  <c t="inlineStr"><is>
                                    <r><t>Room</t></r>
                                    <rPh sb="0" eb="4"><t>ignored</t></rPh>
                                    <r><t> 42</t></r>
                                  </is></c>
                                  <c t="b"><v>1</v></c>
                                  <c t="b"><v>TrUe</v></c>
                                  <c t="b"><v>0</v></c>
                                  <c t="s"><v>99</v></c>
                                  <c t="s"><v>invalid</v></c>
                                </row>
                                <row><c r="A2"/></row>
                              </sheetData>
                            </worksheet>
                            """.trimIndent(),
                    ),
            )

        assertEquals(
            listOf(SheetTab("Лист 1", listOf(listOf("North Campus", "Room 42", "TRUE", "TRUE", "FALSE", "99", "invalid")))),
            parseSpreadsheetBytes(xlsxBytes),
        )
    }

    @Test
    fun csvKeepsMultilineCellsAndDropsBlankRowsAndTrailingCells() {
        val csv = "Name,Note,\r\n\r\nAlex,\"First line\r\nSecond line\",\rPat,Last"
        assertEquals(
            listOf(
                SheetTab("Roster", listOf(listOf("Name", "Note"), listOf("Alex", "First line\r\nSecond line"), listOf("Pat", "Last"))),
            ),
            parseSpreadsheetBytes(csv.encodeToByteArray(), defaultSheetName = "Roster"),
        )
        assertEquals(emptyList(), parseSpreadsheetBytes(" , ,\r\n".encodeToByteArray()))
        assertFailsWith<IllegalArgumentException> { parseSpreadsheetBytes(ByteArray(0)) }
    }

    @Test
    fun searchAndAutomaticChatContextMatching() {
        val snapshot =
            SpreadsheetSnapshot(
                sourceUrl = "https://docs.google.com/spreadsheets/d/test_sheet_alpha/edit",
                fetchedAt = 1_700_000_000_000L,
                sheets =
                    listOf(
                        SheetTab(
                            name = "9 класс",
                            rows =
                                listOf(
                                    listOf("ФИО", "Район", "Логин", "Пароль"),
                                    listOf("Комаров Артём", "Всеволожский", "LVS16", "pass16"),
                                    listOf("Смирнова Мария", "Ломоносовский", "LOM08", "pass08"),
                                    listOf("Сидоров Павел", "Выборгский", "VYB22", "pass22"),
                                ),
                        ),
                    ),
            )

        assertEquals(4, snapshot.totalRows)
        val searchHits = snapshot.search("всеволожский комаров")
        assertEquals(1, searchHits.size)
        assertEquals(searchHits, snapshot.search("еволож комар 9"))
        assertEquals(
            "[9 класс #2] ФИО: Комаров Артём · Район: Всеволожский · Логин: LVS16 · Пароль: pass16",
            searchHits.single().formatSummary(),
        )

        // Generic greeting words produce no false-positive matches.
        assertTrue(
            snapshot
                .matchChatContext(
                    chatTitle = "МЭ ВсОШ по информатике",
                    messageTexts = listOf("Добрый день, коллеги! Спасибо за ссылку на зеркало tsweb-mirror"),
                ).isEmpty(),
        )

        // Mentioning a login or surname automatically surfaces the exact participant row first.
        val contextHits =
            snapshot.matchChatContext(
                chatTitle = "Евгения",
                messageTexts = listOf("Здравствуйте! Не подходит пароль у участника LOM08 в Ломоносовском"),
            )
        assertTrue(contextHits.isNotEmpty())
        assertEquals("LOM08", contextHits.first().cells[2])

        val codes = listOf("VYB22 LOM08 LVS16")
        val ranked = snapshot.matchChatContext(null, codes)
        assertEquals(listOf(2, 3, 4), ranked.map { it.rowNumber })
        assertEquals(ranked.take(2), snapshot.matchChatContext(null, codes, limit = 2))
    }

    @Test
    fun viewModelLoadsRefreshesHandlesAuthAndPreservesSpreadsheetOnClearCache() =
        runTest {
            val storage = InMemoryStorage()
            val prefs =
                Prefs(storage).apply {
                    spreadsheetUrl = "https://docs.google.com/spreadsheets/d/test_sheet_alpha/edit"
                }
            var shouldRequireAuth = true
            val csvPayload = "ФИО,Логин\nТестов Иван,TST01\n".encodeToByteArray()

            val fetcher =
                SpreadsheetFetcher { url ->
                    if (shouldRequireAuth) {
                        throw SpreadsheetAuthRequiredException()
                    }
                    assertTrue(url.contains("/export?format="))
                    csvPayload
                }

            val vm =
                AppViewModel(
                    prefs = prefs,
                    realClient = DemoMaxApi(),
                    voiceSendRetryDelayMs = 0L,
                    ioDispatcher = testDispatcher,
                    spreadsheetFetcher = fetcher,
                )

            // Startup sync saw 401 -> marks spreadsheetNeedsAuth = true
            assertTrue(vm.state.value.spreadsheetNeedsAuth)
            assertNull(vm.state.value.spreadsheet)

            // After Google sign-in succeeds, refresh loads and caches the snapshot
            shouldRequireAuth = false
            vm.refreshSpreadsheet(silent = false)
            val loaded = vm.state.value.spreadsheet
            assertNotNull(loaded)
            assertFalse(vm.state.value.spreadsheetNeedsAuth)
            assertEquals("TST01", loaded.sheets.single().rows[1][1])

            // Clearing chat/image cache keeps the loaded spreadsheet blob intact
            vm.clearCache()
            assertNotNull(SpreadsheetCache(storage).load())

            // Direct file import updates snapshot and clears any auth error
            vm.importSpreadsheetFile("olymp.csv", "Логин,Класс\nLVS99,11\n".encodeToByteArray())
            assertEquals(
                "LVS99",
                vm.state.value.spreadsheet
                    ?.sheets
                    ?.single()
                    ?.rows
                    ?.get(1)
                    ?.get(0),
            )

            // Setting blank URL clears snapshot and cache
            vm.setSpreadsheetUrl("   ")
            assertEquals("", vm.state.value.spreadsheetUrl)
            assertNull(vm.state.value.spreadsheet)
            assertNull(SpreadsheetCache(storage).load())
        }

    @Test
    fun sparseRowsTrigramBoundariesAndShortTokenSearchEdgeCases() {
        val xlsxBytes =
            buildTestXlsx(
                sharedStrings = emptyList(),
                sheets =
                    listOf(
                        "ТестГраниц" to
                            """
                            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                              <sheetData>
                                <row r="1">
                                  <c r="A1" t="inlineStr"><is><t>Код</t></is></c>
                                  <c r="B1" t="inlineStr"><is><t>Суффикс</t></is></c>
                                  <c r="J1" t="inlineStr"><is><t>Дальний</t></is></c>
                                </row>
                                <row r="2">
                                  <c r="A2" t="inlineStr"><is><t>abc</t></is></c>
                                  <c r="B2" t="inlineStr"><is><t>def</t></is></c>
                                </row>
                                <row r="3">
                                  <c r="A3" t="inlineStr"><is><t>черновик</t></is></c>
                                  <c r="A3" t="inlineStr"><is><t>   </t></is></c>
                                  <c r="J3" t="inlineStr"><is><t>Я9</t></is></c>
                                </row>
                                <row r="4">
                                  <c r="A4" t="inlineStr"><is><t>   </t></is></c>
                                </row>
                                <row r="5">
                                  <c r="ZZZZZZZZ5" t="inlineStr"><is><t>переполнение</t></is></c>
                                </row>
                              </sheetData>
                            </worksheet>
                            """.trimIndent(),
                    ),
            )

        val tabs = parseSpreadsheetBytes(xlsxBytes)
        val rows = tabs.single().rows
        // Row 4 (blank only) was skipped; Row 5 (overflow column ref) fell back to sequential col 0.
        assertEquals(4, rows.size)
        val sparseRow = rows[2]
        assertTrue(sparseRow is SparseCellList)
        assertEquals(10, sparseRow.size)
        assertEquals("", sparseRow[0])
        assertEquals("Я9", sparseRow[9])
        assertFailsWith<IndexOutOfBoundsException> { sparseRow[-1] }
        assertFailsWith<IndexOutOfBoundsException> { sparseRow[10] }
        assertEquals("переполнение", rows[3][0])

        class TestSparseRow(
            override val size: Int,
            override val populatedCells: Map<Int, String>,
        ) : AbstractList<String>(),
            SparseCellList {
            override fun get(index: Int): String = populatedCells[index].orEmpty()
        }

        val emptySparse = TestSparseRow(100, emptyMap())
        val blankSparse = TestSparseRow(100, mapOf(5 to "   "))
        assertEquals(emptyList(), SpreadsheetMatch("S", 1, listOf("H"), emptySparse).nonEmptyCellPairs())
        assertEquals(emptyList(), SpreadsheetMatch("S", 2, listOf("H"), blankSparse).nonEmptyCellPairs())

        val snapshot =
            SpreadsheetSnapshot(
                sourceUrl = "test://edges",
                fetchedAt = 2L,
                sheets =
                    listOf(
                        tabs.single(),
                        SheetTab("ПустыеРедкие", listOf(listOf("H"), emptySparse, blankSparse)),
                    ),
            )
        snapshot.warmIndex()

        assertEquals(emptyList(), snapshot.search("abc", limit = 0))
        assertEquals(emptyList(), snapshot.search("несуществующийтокен"))
        // Short (< 3 chars) tokens bypass trigram postings and still verify against row contents
        val shortHits = snapshot.search("я9")
        assertEquals(1, shortHits.size)
        assertEquals(listOf("Дальний" to "Я9"), shortHits.single().nonEmptyCellPairs())
        // Adjacent cells ("abc" | "def") are separated by NUL and must NOT match a cross-cell substring
        assertEquals(emptyList(), snapshot.search("abcdef"))
        assertEquals(1, snapshot.search("abc\u0000def").size)
        assertEquals(3, snapshot.search("тестграниц").size)
        assertEquals(emptyList(), snapshot.search("abc", sheetFilter = "ДругойЛист"))
    }

    @Test
    fun matchChatContextLargeSheetWeightsAndTopKMinHeapReplacement() {
        val header = listOf("ФИО", "Район", "Логин", "Школа", "Тег")
        val dataRows =
            (1..70).map { i ->
                when (i) {
                    // Highest scorer: code (14) + rare surname (10) + 4-char exact word "лиц7" (10) = 34
                    42 -> listOf("Белозёров Денис", "ОбщийРайон", "BLZ42", "Академическая", "лиц7")
                    // Tied pair on medium score (rare district 10 + substring "академич" 9 = 19)
                    15 -> listOf("Участник Пятнадцать", "Приозёрский", "USR15", "Академическая", "обычный")
                    28 -> listOf("Участник ДвадцатьВосемь", "Приозёрский", "USR28", "Академическая", "обычный")
                    // Lower scorers (10 pts each) to force heap insertions, replacements, and sift-downs
                    5 -> listOf("Участник Пять", "Приозёрский", "USR05", "Гимназия", "обычный")
                    19 -> listOf("Участник Девятнадцать", "Кингисеппский", "USR19", "Гимназия", "обычный")
                    33 -> listOf("Участник ТридцатьТри", "Кингисеппский", "USR33", "Гимназия", "обычный")
                    51 -> listOf("Участник ПятьдесятОдин", "Тосненский", "USR51", "Лицей", "обычный")
                    64 -> listOf("Участник ШестьдесятЧетыре", "Тосненский", "USR64", "Лицей", "обычный")
                    else -> listOf("Статист Номер$i", "ОбщийРайон", "FIL$i", "Школа$i", "фон")
                }
            }
        val snapshot =
            SpreadsheetSnapshot(
                sourceUrl = "test://large",
                fetchedAt = 3L,
                sheets = listOf(SheetTab("Итоги", listOf(header) + dataRows)),
            )

        assertEquals(emptyList(), snapshot.matchChatContext("Итоги", listOf("BLZ42"), limit = 0))
        // Ubiquitous >45-hit token on a >60-row sheet gets weight 0 -> no false matches
        assertEquals(
            emptyList(),
            snapshot.matchChatContext(
                chatTitle = "Чат",
                messageTexts = listOf("Проверяем ОбщийРайон сегодня"),
            ),
        )

        val top3 =
            snapshot.matchChatContext(
                chatTitle = "Приозёрский и Кингисеппский и Тосненский",
                messageTexts = listOf("У участника Белозёров логин BLZ42 из лиц7, школа академич"),
                limit = 3,
            )
        assertEquals(3, top3.size)
        assertEquals(listOf(43, 16, 29), top3.map { it.rowNumber })
        assertEquals("BLZ42", top3.first().cells[2])
    }

    private fun buildTestXlsx(
        sharedStrings: List<String>,
        sheets: List<Pair<String, String>>,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun putXml(
                path: String,
                xml: String,
            ) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(xml.encodeToByteArray())
                zip.closeEntry()
            }

            val workbookSheets =
                sheets
                    .mapIndexed { idx, (name, _) ->
                        """<sheet name="$name" sheetId="${idx + 1}" r:id="rId${idx + 1}"/>"""
                    }.joinToString("")
            putXml(
                "xl/workbook.xml",
                """
                <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                          xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                  <sheets>$workbookSheets</sheets>
                </workbook>
                """.trimIndent(),
            )

            val relItems =
                sheets
                    .indices
                    .joinToString("") { idx ->
                        """<Relationship Id="rId${idx + 1}" Target="worksheets/sheet${idx + 1}.xml"/>"""
                    }
            putXml(
                "xl/_rels/workbook.xml.rels",
                """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">$relItems</Relationships>""",
            )

            if (sharedStrings.isNotEmpty()) {
                val siXml = sharedStrings.joinToString("") { "<si><t>$it</t></si>" }
                putXml(
                    "xl/sharedStrings.xml",
                    """<sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">$siXml</sst>""",
                )
            }

            sheets.forEachIndexed { idx, (_, xml) ->
                putXml("xl/worksheets/sheet${idx + 1}.xml", xml)
            }
        }
        return out.toByteArray()
    }

    @Test
    fun gidCsvPromotesTargetTabDetectsBannerHeadersNormalizesPhonesAndExtractsContacts() =
        runTest {
            val xlsxBytes =
                buildTestXlsx(
                    sharedStrings = emptyList(),
                    sheets =
                        listOf(
                            "Сводка" to
                                """
                                <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                                  <sheetData>
                                    <row r="1">
                                      <c r="A1" t="inlineStr"><is><t>Статус</t></is></c>
                                      <c r="B1" t="inlineStr"><is><t>Значение</t></is></c>
                                    </row>
                                    <row r="2">
                                      <c r="A2" t="inlineStr"><is><t>Этап</t></is></c>
                                      <c r="B2" t="inlineStr"><is><t>Региональный</t></is></c>
                                    </row>
                                  </sheetData>
                                </worksheet>
                                """.trimIndent(),
                            "Ответственные" to
                                """
                                <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                                  <sheetData>
                                    <row r="1">
                                      <c r="A1" t="inlineStr"><is><t>Реестр координаторов (синтетический тест)</t></is></c>
                                    </row>
                                    <row r="2">
                                      <c r="A2" t="inlineStr"><is><t>Район</t></is></c>
                                      <c r="B2" t="inlineStr"><is><t>Должность</t></is></c>
                                      <c r="C2" t="inlineStr"><is><t>ФИО</t></is></c>
                                      <c r="D2" t="inlineStr"><is><t>Телефон</t></is></c>
                                    </row>
                                    <row r="3">
                                      <c r="A3" t="inlineStr"><is><t>Северный</t></is></c>
                                      <c r="B3" t="inlineStr"><is><t>Методист</t></is></c>
                                      <c r="C3" t="inlineStr"><is><t>Иванова Елена Петровна</t></is></c>
                                      <c r="D3" t="inlineStr"><is><t>79991112233</t></is></c>
                                    </row>
                                    <row r="4">
                                      <c r="C4" t="inlineStr"><is><t>Петров Алексей Сергеевич</t></is></c>
                                      <c r="D4" t="inlineStr"><is><t>79994445566</t></is></c>
                                    </row>
                                  </sheetData>
                                </worksheet>
                                """.trimIndent(),
                        ),
                )
            val gidCsv =
                (
                    "Реестр координаторов (синтетический тест),,,\n" +
                        "Район,Должность,ФИО,Телефон\n" +
                        "Северный,Методист,Иванова Елена Петровна,+7 999 111-22-33\n" +
                        ",,Петров Алексей Сергеевич,+7 999 444-55-66\n"
                ).encodeToByteArray()

            val storage = InMemoryStorage()
            val prefs =
                Prefs(storage).apply {
                    spreadsheetUrl = "https://docs.google.com/spreadsheets/d/test_sheet_alpha/edit?gid=777#gid=777"
                }
            val fetcher =
                SpreadsheetFetcher { url ->
                    when {
                        url.endsWith("format=xlsx") -> xlsxBytes
                        url.contains("format=csv&gid=777") -> gidCsv
                        else -> error("Unexpected URL: $url")
                    }
                }
            val vm =
                AppViewModel(
                    prefs = prefs,
                    realClient = DemoMaxApi(),
                    voiceSendRetryDelayMs = 0L,
                    ioDispatcher = testDispatcher,
                    spreadsheetFetcher = fetcher,
                )

            val snapshot = assertNotNull(vm.state.value.spreadsheet)
            // Target gid=777 tab ("Ответственные") is promoted to index 0 with formatted CSV cells.
            assertEquals(listOf("Ответственные", "Сводка"), snapshot.sheets.map { it.name })

            // Banner row 1 is skipped so row 2 becomes the column headers.
            val byFormattedPhone = snapshot.search("+7 (999) 111-22-33")
            assertEquals(1, byFormattedPhone.size)
            assertEquals(
                "[Ответственные #3] Район: Северный · Должность: Методист · ФИО: Иванова Елена Петровна · Телефон: +7 999 111-22-33",
                byFormattedPhone.single().formatSummary(),
            )
            assertEquals(byFormattedPhone, snapshot.search("89991112233"))
            assertEquals(byFormattedPhone, snapshot.search("9991112233"))

            // 1:1 peerPhone match works even when chat title is only a first name and messages are generic.
            val peerHits =
                snapshot.matchChatContext(
                    chatTitle = "Елена",
                    messageTexts = listOf("Добрый день!"),
                    peerPhone = "79991112233",
                )
            assertEquals(1, peerHits.size)
            assertEquals("Иванова Елена Петровна", peerHits.single().cells[2])

            // Contact extraction splits Russian FIO and carries down grouped district names.
            val contacts = snapshot.extractContacts()
            assertEquals(2, contacts.size)
            assertEquals("Елена Петровна", contacts[0].firstName)
            assertEquals("Иванова", contacts[0].lastName)
            assertEquals("+79991112233", contacts[0].phone)
            assertTrue(contacts[1].subtitle.contains("Северный"))
            assertEquals("+79994445566", contacts[1].phone)

            // New-chat search finds people from the synchronized spreadsheet by district or surname.
            vm.searchUsers("Северный")
            assertTrue(
                vm.state.value.searchResults
                    .any { it.phone == "+79991112233" && it.title == "Иванова Елена Петровна" },
            )
            assertTrue(
                vm.state.value.searchResults
                    .any { it.phone == "+79994445566" && it.title == "Петров Алексей Сергеевич" },
            )
        }
}
