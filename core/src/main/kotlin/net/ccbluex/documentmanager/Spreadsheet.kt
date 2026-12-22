package net.ccbluex.documentmanager

import java.io.OutputStream
import java.math.BigDecimal
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** @agent claude-opus-5-6 */
internal class Formula(val text: String, val value: BigDecimal)

/** @agent claude-opus-5-6 */
internal class Spreadsheet(private val name: String, private val widths: List<Int>) {
    private val rows = StringBuilder()

    var size = 0
        private set

    fun add(cells: List<Any?>, isBold: Boolean = false) {
        size++
        rows.append("<row r=\"$size\">")
        cells.forEachIndexed { column, value -> value?.let { rows.append(cell("${'A' + column}$size", it, isBold)) } }
        rows.append("</row>")
    }

    fun write(to: OutputStream) {
        val zip = ZipOutputStream(to)
        parts().forEach { (path, xml) ->
            zip.putNextEntry(ZipEntry(path))
            zip.write("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>$xml""".encodeToByteArray())
            zip.closeEntry()
        }
        zip.finish()
    }

    private fun cell(at: String, value: Any, isBold: Boolean): String =
        when {
            value is LocalDate && value >= LocalDate.of(1900, 3, 1) ->
                """<c r="$at" s="1"><v>${ChronoUnit.DAYS.between(LocalDate.of(1899, 12, 30), value)}</v></c>"""
            value is BigDecimal -> """<c r="$at" s="2"><v>${value.toPlainString()}</v></c>"""
            value is Formula ->
                """<c r="$at" s="4"><f>${escaped(value.text)}</f><v>${value.value.toPlainString()}</v></c>"""
            else -> {
                val text = escaped(value.toString())
                """<c r="$at" s="${if (isBold) 3 else 0}" t="inlineStr"><is><t>$text</t></is></c>"""
            }
        }

    private fun escaped(text: String): String =
        text
            .replace(Regex("""[\p{Cntrl}\uFFFE\uFFFF]"""), " ")
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")

    private fun parts(): Map<String, String> =
        mapOf(
            "[Content_Types].xml" to
                """
                <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                <Default Extension="xml" ContentType="application/xml"/>
                <Override PartName="/xl/workbook.xml" ContentType="$FORMAT.sheet.main+xml"/>
                <Override PartName="/xl/worksheets/sheet1.xml" ContentType="$FORMAT.worksheet+xml"/>
                <Override PartName="/xl/styles.xml" ContentType="$FORMAT.styles+xml"/>
                </Types>
                """,
            "_rels/.rels" to
                """
                <Relationships xmlns="$PACKAGE">
                <Relationship Id="rId1" Type="$OFFICE/officeDocument" Target="xl/workbook.xml"/>
                </Relationships>
                """,
            "xl/workbook.xml" to
                """
                <workbook xmlns="$MAIN" xmlns:r="$OFFICE">
                <bookViews><workbookView/></bookViews>
                <sheets><sheet name="${escaped(name)}" sheetId="1" r:id="rId1"/></sheets>
                </workbook>
                """,
            "xl/_rels/workbook.xml.rels" to
                """
                <Relationships xmlns="$PACKAGE">
                <Relationship Id="rId1" Type="$OFFICE/worksheet" Target="worksheets/sheet1.xml"/>
                <Relationship Id="rId2" Type="$OFFICE/styles" Target="styles.xml"/>
                </Relationships>
                """,
            "xl/styles.xml" to styles,
            "xl/worksheets/sheet1.xml" to
                """
                <worksheet xmlns="$MAIN">
                <sheetPr><pageSetUpPr fitToPage="1"/></sheetPr>
                <sheetViews><sheetView workbookViewId="0">
                <pane ySplit="1" topLeftCell="A2" activePane="bottomLeft" state="frozen"/>
                </sheetView></sheetViews>
                <cols>${widths.mapIndexed(::column).joinToString("")}</cols>
                <sheetData>$rows</sheetData>
                <pageSetup paperSize="9" orientation="landscape" fitToHeight="0"/>
                </worksheet>
                """,
        )

    private val styles: String
        get() =
            """
            <styleSheet xmlns="$MAIN">
            <fonts count="2">
            <font><sz val="11"/><name val="Calibri"/></font>
            <font><b/><sz val="11"/><name val="Calibri"/></font>
            </fonts>
            <fills count="2">
            <fill><patternFill patternType="none"/></fill>
            <fill><patternFill patternType="gray125"/></fill>
            </fills>
            <borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>
            <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
            <cellXfs count="5">
            <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>
            <xf numFmtId="14" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1" applyAlignment="1">
            <alignment horizontal="left"/>
            </xf>
            <xf numFmtId="4" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/>
            <xf numFmtId="0" fontId="1" fillId="0" borderId="0" xfId="0" applyFont="1"/>
            <xf numFmtId="4" fontId="1" fillId="0" borderId="0" xfId="0" applyNumberFormat="1" applyFont="1"/>
            </cellXfs>
            <cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles>
            </styleSheet>
            """

    private fun column(index: Int, width: Int): String =
        """<col min="${index + 1}" max="${index + 1}" width="$width" customWidth="1"/>"""

    private companion object {
        const val FORMAT = "application/vnd.openxmlformats-officedocument.spreadsheetml"
        const val PACKAGE = "http://schemas.openxmlformats.org/package/2006/relationships"
        const val OFFICE = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
        const val MAIN = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    }
}
