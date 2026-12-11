package com.avenarius.app.data

import com.avenarius.app.model.UserInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SpreadsheetImportTest {
    @Test
    fun cacheDiscardsCorruptImportAndCanStoreAFreshSnapshot() {
        val cache = SpreadsheetCache(InMemoryStorage())
        cache.writeRawBlob("""{"sheets":""")

        assertNull(cache.load())
        assertNull(cache.readRawBlob())

        val snapshot = SpreadsheetSnapshot("test://import", 42, listOf(SheetTab("Roster", listOf(listOf("Alex")))))
        cache.save(snapshot)
        assertEquals(snapshot, cache.load())
    }

    @Test
    fun incompleteGidExportPromotesMatchingSparseTabAndKeepsAllWorkbookRows() {
        val sparseRow =
            object : AbstractList<String>(), SparseCellList {
                override val size = 1_001
                override val populatedCells = mapOf(1_000 to " North ", 0 to "Alex", 5 to " ")

                override fun get(index: Int): String {
                    if (index !in indices) throw IndexOutOfBoundsException("Index $index, size $size")
                    return populatedCells[index].orEmpty()
                }
            }
        val header = listOf("Name", "City")
        val directory = SheetTab("Directory", listOf(header, sparseRow, listOf("Morgan", "South")))
        val summary = SheetTab("Summary", listOf(listOf("Count", "2")))
        val empty = SheetTab("Empty", emptyList())
        val workbook = listOf(summary, directory, empty)
        val csvRow =
            MutableList(1_001) { "" }.apply {
                this[0] = "alex"
                this[1_000] = "north"
            }
        val partialCsv = SheetTab("Лист 1", listOf(header, csvRow))

        assertEquals(workbook, mergeGidCsvIntoSheets(workbook, listOf(empty), gid = "42"))
        assertEquals(listOf(directory, summary, empty), mergeGidCsvIntoSheets(workbook, listOf(empty, partialCsv), gid = "42"))
    }

    @Test
    fun unmatchedGidKeepsAnIndependentTabWhenWorkbookHasMultipleSheets() {
        val summary = SheetTab("Summary", listOf(listOf("Total", "2")))
        val directory = SheetTab("Directory", listOf(listOf("Alex", "North")))
        val workbook = listOf(summary, directory)
        val csv = SheetTab("Лист 1", listOf(listOf("Morgan", "South")))
        val fallback = csv.copy(name = "Лист (42)")
        val named = csv.copy(name = "Export")

        assertEquals(listOf(fallback) + workbook, mergeGidCsvIntoSheets(workbook, listOf(csv), gid = "42"))
        assertEquals(listOf(named) + workbook, mergeGidCsvIntoSheets(workbook, listOf(named), gid = "42"))
        assertEquals(listOf(fallback), mergeGidCsvIntoSheets(emptyList(), listOf(csv.copy(name = "")), gid = "42"))
        assertEquals(listOf(named), mergeGidCsvIntoSheets(emptyList(), listOf(named), gid = "42"))
    }

    @Test
    fun unmatchedSingleTabKeepsItsDataEvenWhenTheCsvHasMoreRows() {
        val workbook = SheetTab("Directory", listOf(listOf("Alex"), listOf("Morgan")))
        val partial = SheetTab("Лист 1", listOf(listOf("Casey")))
        val complete = partial.copy(rows = listOf(listOf("Casey"), listOf("Jordan"), listOf("Sam")))

        assertEquals(
            listOf(partial.copy(name = "Лист (42)"), workbook),
            mergeGidCsvIntoSheets(listOf(workbook), listOf(partial), gid = "42"),
        )
        assertEquals(
            listOf(complete.copy(name = "Лист (42)"), workbook),
            mergeGidCsvIntoSheets(listOf(workbook), listOf(complete), gid = "42"),
        )
    }

    @Test
    fun commonHeadersAndEqualDataOverlapLeaveWorkbookTabsIntact() {
        val header = listOf("Name", "City")
        val shared = listOf("Alex", "North")
        val first = SheetTab("First", listOf(header, shared, listOf("Casey", "South")))
        val second = SheetTab("Second", listOf(header, shared, listOf("Morgan", "West")))
        val workbook = listOf(first, second)
        val tied = SheetTab("First", listOf(header, shared, listOf("Jordan", "East")))
        val headerOnlyOverlap = tied.copy(rows = listOf(header, listOf("Jordan", "East")))

        assertEquals(
            listOf(tied.copy(name = "First (2)")) + workbook,
            mergeGidCsvIntoSheets(workbook, listOf(tied), gid = "42"),
        )
        assertEquals(
            listOf(headerOnlyOverlap.copy(name = "First (2)")) + workbook,
            mergeGidCsvIntoSheets(workbook, listOf(headerOnlyOverlap), gid = "42"),
        )
    }

    @Test
    fun oneIncidentalMatchInALargerExportDoesNotReplaceTheWorkbookTab() {
        val header = listOf("Name", "City")
        val shared = listOf("Alex", "North")
        val workbook = SheetTab("Directory", listOf(header, shared) + (1..5).map { listOf("Workbook $it", "North") })
        val csv = SheetTab("Лист 1", listOf(header, shared) + (1..5).map { listOf("Export $it", "South") })

        assertEquals(
            listOf(csv.copy(name = "Лист (42)"), workbook),
            mergeGidCsvIntoSheets(listOf(workbook), listOf(csv), gid = "42"),
        )
    }

    @Test
    fun cellsInDifferentColumnsDoNotMatchEvenWhenTheirTextIsIdentical() {
        val headers = listOf("Name", "Notes", "City")
        val workbook = SheetTab("Directory", listOf(headers, listOf("Alex", "", "North")))
        val csv = SheetTab("Import", listOf(headers, listOf("Alex", "North", "")))

        assertEquals(listOf(csv, workbook), mergeGidCsvIntoSheets(listOf(workbook), listOf(csv), gid = "42"))
    }

    @Test
    fun contactsDeduplicateByNormalizedPhoneAndCarryCityAcrossBlankRows() {
        val directory =
            SheetTab(
                "Directory",
                listOf(
                    listOf("Город", "Имя", "Телефон"),
                    listOf("Northport", "Alex Rivera", "8 (999) 000-01-23"),
                    listOf("", "Morgan Reed", "9990000456"),
                    listOf("", "Missing Phone", "Order 123"),
                ),
            )
        val duplicate = SheetTab("Duplicates", listOf(listOf("Old Name", "+7 999 000-01-23")))
        val snapshot = SpreadsheetSnapshot("test://contacts", 0, listOf(directory, duplicate, SheetTab("Empty", emptyList())))

        assertEquals(
            listOf(
                SpreadsheetContactEntry("Alex Rivera", "Alex", "Rivera", "+79990000123", "Northport · 8 (999) 000-01-23"),
                SpreadsheetContactEntry("Morgan Reed", "Morgan", "Reed", "+79990000456", "Northport · 9990000456"),
            ),
            snapshot.extractContacts(),
        )
    }

    @Test
    fun headerlessContactWithInternationalPhoneIsFoundBySearchAndChatContext() {
        val phone = "Office: +1 (202) 555-0123"
        val row = listOf(phone, "Alex Rivera")
        val snapshot = SpreadsheetSnapshot("test://contacts", 0, listOf(SheetTab("Directory", listOf(row))))
        val hit = snapshot.search("Rivera +1 (202) 555-0123").single()

        assertEquals(1, hit.rowNumber)
        assertEquals(emptyList(), hit.headers)
        assertEquals(row, hit.cells)
        assertEquals(listOf(hit), snapshot.matchChatContext(null, emptyList(), peerPhone = "+12025550123"))
        assertEquals(
            listOf(SpreadsheetContactEntry("Alex Rivera", "Alex", "Rivera", "+12025550123", phone)),
            snapshot.extractContacts(),
        )
        assertNull(SpreadsheetMatch("Directory", 2, emptyList(), listOf("Ticket 12345")).extractContact())
    }

    @Test
    fun sheetFilteredContactsPreferMobileOverLandlineAndExtractMultiPhoneCells() {
        val participants =
            SheetTab(
                "Участники",
                listOf(
                    listOf("ФИО", "Телефон"),
                    listOf("Сидоров Пётр Ильич", "+7 999 000-00-01"),
                ),
            )
        val coordinators =
            SheetTab(
                "Координаторы",
                listOf(
                    listOf("Район", "ФИО", "Рабочий телефон", "Мобильный", "E-mail"),
                    listOf("Гатчинский", "Иванова Елена Петровна", "8 (81371) 9-64-67", "+7 (921) 111-22-33", "elena@example.org"),
                    listOf("", "Петров Алексей Сергеевич", "8 (81371) 2-15-40; 911 444-55-66, +7 921 777-88-99", "", ""),
                    listOf("Подпорожский", "Хончева Оксана Владимировна", "", "7.9013992966E10", "mocbmr@yandex.ru"),
                    listOf("", "Макарьева Ирина Леонидовна", "", "7.921123456E10", "il_podporo@bk.ru"),
                ),
            )
        val snapshot = SpreadsheetSnapshot("test://coordinators", 0, listOf(participants, coordinators))

        val extracted = snapshot.extractContacts(sheetFilter = "Координаторы")
        assertEquals(
            listOf("+79211112233", "+79114445566", "+79217778899", "+79013992966", "+79211234560"),
            extracted.map { it.phone },
        )
        assertEquals("Елена Петровна", extracted[0].firstName)
        assertEquals("Иванова", extracted[0].lastName)
        assertEquals("elena@example.org", extracted[0].email)
        assertEquals("Алексей Сергеевич", extracted[1].firstName)
        assertEquals("Петров", extracted[1].lastName)
        assertEquals("Подпорожский · il_podporo@bk.ru · 79211234560", extracted[4].subtitle)
        assertEquals("il_podporo@bk.ru", extracted[4].email)
        assertEquals(1, snapshot.search("9013992966").size)
        assertEquals(
            listOf("+79211112233"),
            snapshot.extractContacts(sheetFilter = "Координаторы", query = "Иванова").map { it.phone },
        )
    }

    @Test
    fun resolvesUserDistrictsByPhoneCarriedCellsAndAdultNamesWhileIgnoringFooterAndStudents() {
        val coordinators =
            SheetTab(
                "Координаторы",
                listOf(
                    listOf("Район", "", "Координатор в районе", "Телефон", "E-mail"),
                    listOf("Выборгский", "", "Смирнова Анна Петровна", "8 (999) 100-20-30", "a@example.org"),
                    listOf("", "", "Кузнецов Павел Ильич", "+7 999 100-20-31", "p@example.org"),
                    listOf("Сосновый Бор", "", "Орлова Наталия Сергеевна", "", "n@example.org"),
                    listOf("Вход в тестирующую систему:", "https://contest.example.org", "", "", ""),
                    listOf("Чтобы получить Логин и Пароль необходимо обратиться к координатору.", "", "", "", ""),
                ),
            )
        val districtTab =
            SheetTab(
                "Всеволожский",
                listOf(
                    listOf("Фамилия Имя Отчество", "Школа", "Класс", "Логин"),
                    listOf("Белова Мария Викторовна", "СОШ №1", "учитель", "vsv_t1"),
                    listOf("Морозов Дмитрий Олегович", "ДДЮТ", "методист", "vsv_m1"),
                    listOf("Ксенофонтова Наталья Николаевна", "СОШ №3", "учитель", "vsv_t2"),
                    listOf("Соколов Артём Денисович", "СОШ №1", "10", "vsv01"),
                    listOf("Волкова София Андреевна", "СОШ №2", "8а", "vsv02"),
                ),
            )
        val snapshot = SpreadsheetSnapshot("test://districts", 0, listOf(coordinators, districtTab))

        val contacts =
            listOf(
                // Matches by phone even when MAX display name is only a first name
                UserInfo(id = 1L, name = "Анна", phone = "79991002030"),
                // Matches carried-down merged district cell by phone
                UserInfo(id = 2L, name = "Павел Кузнецов", phone = "+7 (999) 100-20-31"),
                // Matches coordinator without phone by Наталья/Наталия + surname
                UserInfo(id = 3L, name = "Наталья Орлова"),
                // Matches adult teacher on district tab by FIO
                UserInfo(id = 4L, name = "Мария Викторовна Белова"),
                // Matches adult methodist on district tab by (Имя + Отчество)
                UserInfo(id = 5L, name = "Дмитрий Олегович"),
                // Student row on district tab must NOT match as adult contact district
                UserInfo(id = 6L, name = "Артём Соколов"),
                // Unrelated personal contact / single name without phone must NOT match
                UserInfo(id = 7L, name = "Ольга"),
                // Matches adult teacher despite 1-character surname typo in MAX profile
                UserInfo(id = 8L, name = "Наталья Ксенофотова"),
            )

        val resolved = snapshot.resolveUserDistricts(contacts)
        assertEquals(
            mapOf(
                1L to "Выборгский",
                2L to "Выборгский",
                3L to "Сосновый Бор",
                4L to "Всеволожский",
                5L to "Всеволожский",
                8L to "Всеволожский",
            ),
            resolved,
        )
    }
}
