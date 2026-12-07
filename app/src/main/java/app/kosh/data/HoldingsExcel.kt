package app.kosh.data

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Pure-Kotlin Excel (.xlsx) exporter and Excel/CSV importer for [Holding] records.
 *
 * Exports a real Office Open XML workbook with two sheets ("Investments" and "Guide"),
 * frozen header row, auto-sized column widths, and explicit text formatting on Reference
 * and Date columns so Excel does not convert long FD/folio numbers to scientific notation.
 *
 * Imports both `.xlsx` (including files re-saved by Excel / Google Sheets / LibreOffice)
 * and `.csv`, matching columns by header name and updating existing holdings by ID in place.
 */
object HoldingsExcel {

    private val HEADERS = listOf(
        "ID",
        "Name",
        "Type",
        "Institution",
        "Reference",
        "Invested",
        "Current Value",
        "Interest Rate (%)",
        "Start Date",
        "Maturity Date",
        "Maturity Value",
        "Units",
        "Monthly",
        "Risk",
        "Note",
    )

    private val COL_WIDTHS = listOf(
        8.0,   // ID
        28.0,  // Name
        18.0,  // Type
        22.0,  // Institution
        22.0,  // Reference
        15.0,  // Invested
        15.0,  // Current Value
        16.0,  // Interest Rate (%)
        14.0,  // Start Date
        14.0,  // Maturity Date
        15.0,  // Maturity Value
        12.0,  // Units
        14.0,  // Monthly
        10.0,  // Risk
        30.0,  // Note
    )

    /** One parsed row from an imported spreadsheet, ready to preview or apply. */
    data class ParsedRow(
        val rowNumber: Int,
        val existingId: Long?,
        val holding: Holding,
    )

    data class ParseResult(
        val rows: List<ParsedRow>,
        val warnings: List<String>,
    )

    // ------------------------------------------------------------------ export (.xlsx)

    fun exportXlsx(holdings: List<Holding>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putText("[Content_Types].xml", contentTypesXml())
            zip.putText("_rels/.rels", rootRelsXml())
            zip.putText("xl/workbook.xml", workbookXml())
            zip.putText("xl/_rels/workbook.xml.rels", workbookRelsXml())
            zip.putText("xl/styles.xml", stylesXml())
            zip.putText("xl/worksheets/sheet1.xml", investmentsSheetXml(holdings))
            zip.putText("xl/worksheets/sheet2.xml", guideSheetXml())
        }
        return out.toByteArray()
    }

    private fun ZipOutputStream.putText(name: String, content: String) {
        putNextEntry(ZipEntry(name))
        write(content.toByteArray(Charsets.UTF_8))
        closeEntry()
    }

    private fun contentTypesXml(): String = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
  <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
  <Override PartName="/xl/worksheets/sheet2.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
  <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
</Types>"""

    private fun rootRelsXml(): String = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>"""

    private fun workbookXml(): String = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets>
    <sheet name="Investments" sheetId="1" r:id="rId1"/>
    <sheet name="Guide" sheetId="2" r:id="rId2"/>
  </sheets>
</workbook>"""

    private fun workbookRelsXml(): String = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
  <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet2.xml"/>
  <Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
</Relationships>"""

    /**
     * Style indices:
     * 0 = Default
     * 1 = Header (bold + subtle grey fill)
     * 2 = Text format ("@") so Reference / Date cells stay literal text when edited in Excel
     */
    private fun stylesXml(): String = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <fonts count="2">
    <font><sz val="11"/><name val="Calibri"/></font>
    <font><b/><sz val="11"/><name val="Calibri"/></font>
  </fonts>
  <fills count="3">
    <fill><patternFill patternType="none"/></fill>
    <fill><patternFill patternType="gray125"/></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFE8F0D8"/><bgColor indexed="64"/></patternFill></fill>
  </fills>
  <borders count="1">
    <border><left/><right/><top/><bottom/><diagonal/></border>
  </borders>
  <cellStyleXfs count="1">
    <xf numFmtId="0" fontId="0" fillId="0" borderId="0"/>
  </cellStyleXfs>
  <cellXfs count="3">
    <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>
    <xf numFmtId="0" fontId="1" fillId="2" borderId="0" xfId="0" applyFont="1" applyFill="1"/>
    <xf numFmtId="49" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/>
  </cellXfs>
</styleSheet>"""

    private fun investmentsSheetXml(holdings: List<Holding>): String {
        val sb = StringBuilder(4096)
        sb.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        sb.append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""")
        sb.append("""<sheetViews><sheetView tabSelected="1" workbookViewId="0"><pane ySplit="1" topLeftCell="A2" activePane="bottomLeft" state="frozen"/></sheetView></sheetViews>""")
        sb.append("<cols>")
        COL_WIDTHS.forEachIndexed { i, w ->
            val col = i + 1
            sb.append("""<col min="$col" max="$col" width="$w" customWidth="1"/>""")
        }
        sb.append("</cols><sheetData>")

        // Header row
        sb.append("""<row r="1">""")
        HEADERS.forEachIndexed { col, title ->
            sb.append(textCell(col, 1, title, style = 1))
        }
        sb.append("</row>")

        // Data rows
        holdings.forEachIndexed { idx, h ->
            val r = idx + 2
            sb.append("""<row r="$r">""")
            if (h.id > 0L) sb.append(numCell(0, r, h.id.toDouble(), integer = true))
            sb.append(textCell(1, r, h.name))
            sb.append(textCell(2, r, h.kind.label))
            h.institution?.takeIf { it.isNotBlank() }?.let { sb.append(textCell(3, r, it)) }
            h.reference?.takeIf { it.isNotBlank() }?.let { sb.append(textCell(4, r, it, style = 2)) }
            sb.append(numCell(5, r, h.invested))
            sb.append(numCell(6, r, h.currentValue))
            h.rate?.let { sb.append(numCell(7, r, it)) }
            h.startDate?.takeIf { it.isNotBlank() }?.let { sb.append(textCell(8, r, it, style = 2)) }
            h.maturityDate?.takeIf { it.isNotBlank() }?.let { sb.append(textCell(9, r, it, style = 2)) }
            h.maturityValue?.let { sb.append(numCell(10, r, it)) }
            h.units?.let { sb.append(numCell(11, r, it)) }
            h.monthly?.let { sb.append(numCell(12, r, it)) }
            h.risk?.takeIf { it.isNotBlank() }?.let { sb.append(textCell(13, r, it)) }
            if (h.note.isNotBlank()) sb.append(textCell(14, r, h.note))
            sb.append("</row>")
        }

        sb.append("</sheetData></worksheet>")
        return sb.toString()
    }

    private fun guideSheetXml(): String {
        val rows = listOf(
            "Column" to "How to fill it",
            "ID" to "Leave as-is to update an existing investment in place (keeps linked transactions). Leave blank to add a new one.",
            "Name" to "Required. Clean display name (e.g. 'HDFC 1Y FD' or 'Nifty 50 Index Fund').",
            "Type" to "One of: ${HoldingKind.entries.joinToString(", ") { it.label }}",
            "Institution" to "Bank, broker, fund house, scheme or lender (e.g. HDFC Bank, Zerodha, SBI).",
            "Reference" to "FD / RD account number, folio number, demat ID, UAN / PRAN, or loan account number.",
            "Invested" to "Amount deposited / invested (plain number, e.g. 100000).",
            "Current Value" to "Value today (or outstanding balance for a Loan). If left blank, Invested is used.",
            "Interest Rate (%)" to "Annual interest rate as a number (e.g. 7.25).",
            "Start Date" to "YYYY-MM-DD (e.g. 2025-04-15). DD/MM/YYYY and Excel dates are also accepted on import.",
            "Maturity Date" to "YYYY-MM-DD (e.g. 2026-04-15). Optional.",
            "Maturity Value" to "Expected amount at maturity (optional).",
            "Units" to "Shares, mutual fund units, grams of gold, coins, or area in sq ft (optional).",
            "Monthly" to "Monthly SIP, RD instalment, contribution, or loan EMI (optional).",
            "Risk" to "Low, Medium, or High (optional).",
            "Note" to "Any extra details you want to remember (optional).",
        )
        val sb = StringBuilder(2048)
        sb.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        sb.append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""")
        sb.append("""<cols><col min="1" max="1" width="20" customWidth="1"/><col min="2" max="2" width="90" customWidth="1"/></cols><sheetData>""")
        rows.forEachIndexed { i, (k, v) ->
            val r = i + 1
            val s = if (i == 0) 1 else 0
            sb.append("""<row r="$r">${textCell(0, r, k, s)}${textCell(1, r, v, s)}</row>""")
        }
        sb.append("</sheetData></worksheet>")
        return sb.toString()
    }

    private fun textCell(col: Int, row: Int, text: String, style: Int = 0): String {
        val ref = "${colLetter(col)}$row"
        val styleAttr = if (style != 0) """ s="$style"""" else ""
        val escaped = escapeXml(text)
        val preserve = if (text.startsWith(' ') || text.endsWith(' ') || text.contains('\n')) """ xml:space="preserve"""" else ""
        return """<c r="$ref"$styleAttr t="inlineStr"><is><t$preserve>$escaped</t></is></c>"""
    }

    private fun numCell(col: Int, row: Int, value: Double, integer: Boolean = false): String {
        val ref = "${colLetter(col)}$row"
        val formatted = if (integer || value == value.toLong().toDouble()) {
            value.toLong().toString()
        } else {
            String.format(Locale.ENGLISH, "%.4f", value).trimEnd('0').trimEnd('.')
        }
        return """<c r="$ref"><v>$formatted</v></c>"""
    }

    internal fun colLetter(index: Int): String {
        var n = index
        val sb = StringBuilder()
        while (n >= 0) {
            sb.append(('A'.code + (n % 26)).toChar())
            n = n / 26 - 1
        }
        return sb.reverse().toString()
    }

    private fun escapeXml(s: String): String = buildString(s.length) {
        for (ch in s) when (ch) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&apos;")
            else -> if (ch == '\t' || ch == '\n' || ch == '\r' || ch.code >= 0x20) append(ch)
        }
    }

    // ------------------------------------------------------------------ import (.xlsx or .csv)

    fun parse(bytes: ByteArray): ParseResult {
        val table = if (bytes.size >= 2 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()) {
            readXlsxTable(bytes)
        } else {
            readCsvTable(bytes.decodeToString())
        }
        return parseTable(table)
    }

    private fun parseTable(table: List<List<String>>): ParseResult {
        if (table.isEmpty()) return ParseResult(emptyList(), listOf("The file is empty."))
        val headerIdx = table.indexOfFirst { row -> row.any { it.isNotBlank() } }
        if (headerIdx < 0) return ParseResult(emptyList(), listOf("The file is empty."))

        val rawHeaders = table[headerIdx]
        val colMap = mutableMapOf<String, Int>()
        rawHeaders.forEachIndexed { idx, h ->
            val key = normalizeHeader(h)
            if (key.isNotEmpty() && !colMap.containsKey(key)) colMap[key] = idx
        }

        fun col(vararg aliases: String): Int? = aliases.firstNotNullOfOrNull { colMap[it] }

        val cId = col("id")
        val cName = col("name", "investment", "holding", "title", "instrument")
        val cType = col("type", "kind", "category", "assettype", "assetclass")
        val cInst = col("institution", "bank", "broker", "fundhouse", "lender", "platform", "scheme")
        val cRef = col("reference", "ref", "fdnumber", "accountnumber", "folio", "folionumber", "number", "refno")
        val cInv = col("invested", "amountinvested", "deposited", "amountdeposited", "principal", "cost", "purchaseprice")
        val cVal = col("currentvalue", "value", "valuetoday", "presentvalue", "outstanding", "amount")
        val cRate = col("interestrate", "rate", "interest", "roi", "pa")
        val cStart = col("startdate", "openedon", "opened", "bought", "boughton", "start", "date")
        val cMat = col("maturitydate", "matureson", "maturity", "endson", "enddate")
        val cMatVal = col("maturityvalue", "maturityamount")
        val cUnits = col("units", "shares", "quantity", "qty", "grams", "coins", "area")
        val cMonthly = col("monthly", "sip", "emi", "instalment", "installment", "monthlycontribution")
        val cRisk = col("risk", "risklevel")
        val cNote = col("note", "notes", "remarks", "comment", "comments")

        if (cName == null) {
            return ParseResult(
                emptyList(),
                listOf("Couldn't find a 'Name' column. Make sure the first row has the column headings."),
            )
        }

        val parsed = mutableListOf<ParsedRow>()
        val warnings = mutableListOf<String>()

        for (i in (headerIdx + 1) until table.size) {
            val row = table[i]
            val rowNum = i + 1
            if (row.all { it.isBlank() }) continue

            fun cell(c: Int?): String = if (c != null && c < row.size) row[c].trim() else ""

            val name = cell(cName)
            if (name.isEmpty()) {
                warnings += "Row $rowNum skipped: Name is blank."
                continue
            }

            val rawType = cell(cType)
            val kind = parseKind(rawType)
            if (kind == null) {
                warnings += "Row $rowNum ($name) skipped: unknown Type '$rawType'."
                continue
            }

            val id = parseNumber(cell(cId))?.toLong()?.takeIf { it > 0L }
            val invested = parseNumber(cell(cInv))
            val currentValue = parseNumber(cell(cVal))
            val finalInvested = invested ?: 0.0
            val finalValue = currentValue ?: finalInvested

            val startRaw = cell(cStart)
            val startDate = parseDate(startRaw)
            if (startRaw.isNotEmpty() && startDate == null) {
                warnings += "Row $rowNum ($name): couldn't read Start Date '$startRaw' (ignored)."
            }

            val matRaw = cell(cMat)
            val matDate = parseDate(matRaw)
            if (matRaw.isNotEmpty() && matDate == null) {
                warnings += "Row $rowNum ($name): couldn't read Maturity Date '$matRaw' (ignored)."
            }

            val risk = parseRisk(cell(cRisk))

            val holding = Holding(
                id = id ?: 0L,
                name = name,
                kind = kind,
                invested = finalInvested,
                currentValue = finalValue,
                note = cell(cNote),
                institution = cell(cInst).ifEmpty { null },
                reference = cleanReference(cell(cRef)),
                rate = parseNumber(cell(cRate)),
                startDate = startDate,
                maturityDate = matDate,
                maturityValue = parseNumber(cell(cMatVal)),
                units = parseNumber(cell(cUnits)),
                monthly = parseNumber(cell(cMonthly)),
                risk = risk.takeIf { !kind.liability },
            )
            parsed += ParsedRow(rowNum, id, holding)
        }

        return ParseResult(parsed, warnings)
    }

    private fun normalizeHeader(h: String): String =
        h.trim().lowercase(Locale.ENGLISH).replace(Regex("[^a-z0-9]"), "")

    internal fun parseKind(raw: String): HoldingKind? {
        val cleaned = raw.trim()
        if (cleaned.isEmpty()) return HoldingKind.OTHER
        val lower = cleaned.lowercase(Locale.ENGLISH)
        HoldingKind.entries.firstOrNull {
            it.name.equals(cleaned, ignoreCase = true) || it.label.equals(cleaned, ignoreCase = true)
        }?.let { return it }
        return when {
            lower == "fd" || lower == "rd" || lower.contains("fixed") || lower.contains("recurring deposit") -> HoldingKind.FD
            lower.contains("stock") || lower.contains("equity") || lower.contains("share") -> HoldingKind.EQUITY
            lower.contains("mutual") || lower == "mf" || lower.contains("sip") -> HoldingKind.MUTUAL_FUND
            lower.contains("gold") || lower.contains("sgb") -> HoldingKind.GOLD
            lower.contains("epf") || lower.contains("ppf") || lower.contains("nps") || lower.contains("retire") -> HoldingKind.RETIREMENT
            lower.contains("prop") || lower.contains("real estate") || lower.contains("home") || lower.contains("land") -> HoldingKind.REAL_ESTATE
            lower.contains("crypto") || lower.contains("btc") || lower.contains("eth") -> HoldingKind.CRYPTO
            lower.contains("loan") || lower.contains("debt") || lower.contains("emi") || lower.contains("mortgage") -> HoldingKind.LOAN
            lower.contains("other") -> HoldingKind.OTHER
            else -> null
        }
    }

    internal fun parseNumber(raw: String): Double? {
        val s = raw.trim()
            .replace("₹", "")
            .replace(",", "")
            .replace("%", "")
            .replace(" ", "")
        if (s.isEmpty()) return null
        return s.toDoubleOrNull()
    }

    private fun cleanReference(raw: String): String? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        // If Excel stored an integer account number as "123456.0", strip the trailing ".0".
        return if (Regex("^\\d+\\.0+$").matches(s)) s.substringBefore('.') else s
    }

    private fun parseRisk(raw: String): String? = when (raw.trim().lowercase(Locale.ENGLISH)) {
        "low", "l" -> "Low"
        "medium", "med", "m", "moderate" -> "Medium"
        "high", "h" -> "High"
        else -> null
    }

    private val DATE_FORMATS = listOf(
        DateTimeFormatter.ISO_LOCAL_DATE,
        DateTimeFormatter.ofPattern("d/M/yyyy", Locale.ENGLISH),
        DateTimeFormatter.ofPattern("d-M-yyyy", Locale.ENGLISH),
        DateTimeFormatter.ofPattern("d/M/yy", Locale.ENGLISH),
        DateTimeFormatter.ofPattern("d-M-yy", Locale.ENGLISH),
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("d MMM yyyy").toFormatter(Locale.ENGLISH),
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("d-MMM-yyyy").toFormatter(Locale.ENGLISH),
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("d MMMM yyyy").toFormatter(Locale.ENGLISH),
        DateTimeFormatter.ofPattern("yyyy/M/d", Locale.ENGLISH),
    )

    internal fun parseDate(raw: String): String? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        // Excel serial date (days since 1899-12-30, e.g., 45658 = 2025-01-01)
        val serial = s.toDoubleOrNull()
        if (serial != null && serial >= 20000.0 && serial <= 80000.0) {
            return LocalDate.of(1899, 12, 30).plusDays(serial.toLong()).toString()
        }
        for (fmt in DATE_FORMATS) {
            val parsed = runCatching { LocalDate.parse(s, fmt) }.getOrNull()
            if (parsed != null) return parsed.toString()
        }
        return null
    }

    // ------------------------------------------------------------------ XLSX reader

    private fun readXlsxTable(bytes: ByteArray): List<List<String>> {
        val entries = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    entries[entry.name.lowercase(Locale.ENGLISH)] = zis.readBytes()
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        val sharedStrings = entries["xl/sharedstrings.xml"]?.let { parseSharedStrings(ByteArrayInputStream(it)) }
            ?: emptyList()

        val sheetBytes = resolveFirstSheet(entries)
            ?: throw IllegalArgumentException("No worksheet found inside Excel file")

        return parseSheetXml(ByteArrayInputStream(sheetBytes), sharedStrings)
    }

    private fun resolveFirstSheet(entries: Map<String, ByteArray>): ByteArray? {
        // Try standard sheet1.xml first if workbook.xml lookup isn't needed or fails
        val workbook = entries["xl/workbook.xml"]
        val rels = entries["xl/_rels/workbook.xml.rels"]
        if (workbook != null && rels != null) {
            val firstRid = parseFirstSheetRelId(ByteArrayInputStream(workbook))
            if (firstRid != null) {
                val target = parseRelTarget(ByteArrayInputStream(rels), firstRid)
                if (target != null) {
                    val normalized = target.trimStart('/').lowercase(Locale.ENGLISH)
                    entries[normalized]?.let { return it }
                    entries["xl/$normalized"]?.let { return it }
                }
            }
        }
        return entries["xl/worksheets/sheet1.xml"]
            ?: entries.entries.firstOrNull { it.key.startsWith("xl/worksheets/sheet") && it.key.endsWith(".xml") }?.value
    }

    private fun parseXml(input: InputStream) =
        DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
        }.newDocumentBuilder().parse(input).documentElement

    private fun parseFirstSheetRelId(input: InputStream): String? {
        val root = parseXml(input)
        val sheets = root.getElementsByTagName("sheet")
        if (sheets.length == 0) return null
        val first = sheets.item(0) as? Element ?: return null
        return first.getAttribute("r:id").ifEmpty { first.getAttribute("id") }.ifEmpty { null }
    }

    private fun parseRelTarget(input: InputStream, id: String): String? {
        val root = parseXml(input)
        val rels = root.getElementsByTagName("Relationship")
        for (i in 0 until rels.length) {
            val el = rels.item(i) as? Element ?: continue
            if (el.getAttribute("Id") == id) return el.getAttribute("Target").ifEmpty { null }
        }
        return null
    }

    private fun parseSharedStrings(input: InputStream): List<String> {
        val root = parseXml(input)
        val sis = root.getElementsByTagName("si")
        val result = ArrayList<String>(sis.length)
        for (i in 0 until sis.length) {
            val si = sis.item(i) as? Element ?: continue
            val ts = si.getElementsByTagName("t")
            val sb = StringBuilder()
            for (j in 0 until ts.length) {
                sb.append(ts.item(j).textContent ?: "")
            }
            result += sb.toString()
        }
        return result
    }

    private fun parseSheetXml(input: InputStream, sharedStrings: List<String>): List<List<String>> {
        val root = parseXml(input)
        val rowNodes = root.getElementsByTagName("row")
        val rows = ArrayList<List<String>>(rowNodes.length)
        for (i in 0 until rowNodes.length) {
            val rowEl = rowNodes.item(i) as? Element ?: continue
            val currentRow = mutableMapOf<Int, String>()
            var nextCol = 0
            val children = rowEl.childNodes
            for (j in 0 until children.length) {
                val child = children.item(j)
                if (child.nodeType != Node.ELEMENT_NODE) continue
                val cellEl = child as Element
                if (cellEl.tagName.substringAfter(':') != "c") continue
                val ref = cellEl.getAttribute("r")
                val col = if (ref.isNotEmpty()) colIndexFromRef(ref) else nextCol
                val type = cellEl.getAttribute("t")
                val value = when (type) {
                    "s" -> {
                        val idx = firstChildText(cellEl, "v")?.trim()?.toIntOrNull()
                        idx?.let { sharedStrings.getOrNull(it) } ?: ""
                    }
                    "inlineStr" -> {
                        val ts = cellEl.getElementsByTagName("t")
                        buildString { for (k in 0 until ts.length) append(ts.item(k).textContent ?: "") }
                    }
                    "b" -> if (firstChildText(cellEl, "v")?.trim() == "1") "TRUE" else "FALSE"
                    else -> firstChildText(cellEl, "v") ?: ""
                }
                currentRow[col] = value
                nextCol = col + 1
            }
            val maxCol = currentRow.keys.maxOrNull() ?: -1
            rows += if (maxCol < 0) emptyList() else List(maxCol + 1) { currentRow[it] ?: "" }
        }
        return rows
    }

    private fun firstChildText(parent: Element, tag: String): String? {
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child.nodeType == Node.ELEMENT_NODE && (child as Element).tagName.substringAfter(':') == tag) {
                return child.textContent
            }
        }
        return null
    }

    internal fun colIndexFromRef(ref: String): Int {
        var idx = 0
        for (ch in ref) {
            if (ch in 'A'..'Z') idx = idx * 26 + (ch - 'A' + 1)
            else if (ch in 'a'..'z') idx = idx * 26 + (ch - 'a' + 1)
            else break
        }
        return (idx - 1).coerceAtLeast(0)
    }

    // ------------------------------------------------------------------ CSV reader (RFC 4180)

    internal fun readCsvTable(raw: String): List<List<String>> {
        val text = raw.removePrefix("\uFEFF")
        val rows = mutableListOf<List<String>>()
        val row = mutableListOf<String>()
        val cell = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') {
                        cell.append('"')
                        i += 2
                        continue
                    } else {
                        inQuotes = false
                    }
                } else {
                    cell.append(ch)
                }
            } else {
                when (ch) {
                    '"' -> inQuotes = true
                    ',' -> {
                        row += cell.toString()
                        cell.setLength(0)
                    }
                    '\r' -> {
                        if (i + 1 < text.length && text[i + 1] == '\n') i++
                        row += cell.toString()
                        cell.setLength(0)
                        rows += row.toList()
                        row.clear()
                    }
                    '\n' -> {
                        row += cell.toString()
                        cell.setLength(0)
                        rows += row.toList()
                        row.clear()
                    }
                    else -> cell.append(ch)
                }
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) {
            row += cell.toString()
            rows += row.toList()
        }
        return rows
    }
}
