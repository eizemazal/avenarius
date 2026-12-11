package com.avenarius.app

import com.avenarius.app.data.SheetTab
import com.avenarius.app.data.parseSpreadsheetBytes
import com.avenarius.app.data.readValidatedSpreadsheetHttpResponse
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SpreadsheetParserFallbackTest {
    @Test
    fun workbookUsesAbsoluteRelationshipTargetsAndFallsBackToNumberedWorksheets() {
        val workbook =
            """
            <workbook xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <sheets>
                <sheet name="Absolute" r:id="rId1"/>
                <sheet name="Rooted" r:id="rId2"/>
                <sheet name="Fallback" r:id="rId3"/>
                <sheet name="Missing" r:id="rId4"/>
              </sheets>
            </workbook>
            """.trimIndent()
        val relationships =
            """
            <Relationships>
              <Relationship Id="rId1" Target="/xl/worksheets/custom.xml"/>
              <Relationship Id="rId2" Target="xl/worksheets/rooted.xml"/>
              <Relationship Id="rId3" Target="worksheets/missing.xml"/>
              <Relationship Id="rId4" Target=""/>
            </Relationships>
            """.trimIndent()
        val bytes =
            archive(
                "xl/workbook.xml" to workbook,
                "xl/_rels/workbook.xml.rels" to relationships,
                "xl/worksheets/custom.xml" to worksheet("North"),
                "xl/worksheets/rooted.xml" to worksheet("South"),
                "xl/worksheets/sheet3.xml" to worksheet("West"),
            )

        assertEquals(
            listOf(
                SheetTab("Absolute", listOf(listOf("North"))),
                SheetTab("Rooted", listOf(listOf("South"))),
                SheetTab("Fallback", listOf(listOf("West"))),
            ),
            parseSpreadsheetBytes(bytes),
        )
    }

    @Test
    fun zipWithoutWorkbookMetadataIsRejected() {
        val bytes = archive("xl/worksheets/sheet1.xml" to worksheet("North"))
        assertFailsWith<IllegalArgumentException> { parseSpreadsheetBytes(bytes) }
    }

    @Test
    fun spreadsheetResponseLimitsTheBodyWhenContentLengthIsUnknown() {
        val csv = "A,B\n1,2".encodeToByteArray()

        fun read(maxBytes: Int) =
            readValidatedSpreadsheetHttpResponse(
                requestUrl = "https://example.org/roster.csv",
                statusCode = 200,
                finalHost = "example.org",
                contentType = "text/csv",
                contentLength = -1,
                bodyStream = ByteArrayInputStream(csv),
                maxBytes = maxBytes,
            )

        assertContentEquals(csv, read(maxBytes = csv.size))
        assertFailsWith<IllegalArgumentException> { read(maxBytes = csv.size - 1) }
    }

    private fun worksheet(text: String): String =
        """<worksheet><sheetData><row><c r="A1" t="inlineStr"><is><t>$text</t></is></c></row></sheetData></worksheet>"""

    private fun archive(vararg entries: Pair<String, String>): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            for ((path, xml) in entries) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(xml.encodeToByteArray())
                zip.closeEntry()
            }
        }
        return bytes.toByteArray()
    }
}
