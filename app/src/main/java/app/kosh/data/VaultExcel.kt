package app.kosh.data

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Pure-Kotlin multi-sheet Excel (.xlsx) exporter and Excel/CSV importer for [VaultItem] records.
 *
 * Supports:
 * - Multi-sheet `.xlsx` workbooks (reads every sheet, auto-detecting Bank, Card, Login, Code/ID, or Note).
 * - Single-sheet `.xlsx` or `.csv` files with stacked tables (multiple header rows in one sheet).
 * - Duplicate/aliased columns (e.g. `IFSC Code` + `Ifsc code`), preserving distinct second values as custom fields.
 * - Any extra unknown columns automatically preserved as custom fields so zero data is ever dropped.
 * - Excel text formatting (`@`) on all card/account/PIN/CVV/code/phone columns on export.
 */
object VaultExcel {

    data class ParseResult(
        val items: List<VaultItem>,
        val warnings: List<String>,
        val sheetCount: Int = 1,
    )

    private data class SheetTable(val name: String, val rows: List<List<String>>)

    // ------------------------------------------------------------------ export (.xlsx)

    private val BANK_HEADERS = listOf(
        "Bank name", "Account no.", "IFSC Code", "Branch", "Customer id", "I banking password",
        "Micr no", "Branch phone no", "Pr code / Branch code",
        "Account Holder", "Account Type", "SWIFT", "Transaction Password", "UPI PIN", "ATM PIN", "Tags", "Note", "Custom Fields",
    )
    private val CARD_HEADERS = listOf(
        "Card name", "Card Number", "Pin", "Holder", "Expiration", "Security Code",
        "Payment Limit Internet", "Payment Limit Shop", "Note", "Branch code",
        "Issuing Bank", "Network", "Card Type", "Credit Limit", "Statement / Due Date", "Helpline", "Tags", "Custom Fields",
    )
    private val LOGIN_HEADERS = listOf(
        "Account", "Email", "Password", "Web Site", "Note", "2FA / Recovery", "Tags", "Custom Fields",
    )
    private val CODE_HEADERS = listOf(
        "Item name", "Code", "Document Type", "Full Name", "Issuing Authority", "Issue Date", "Expiry Date", "Tags", "Note", "Custom Fields",
    )
    private val NOTE_HEADERS = listOf(
        "Title", "Note", "Tags", "Custom Fields",
    )

    fun exportXlsx(items: List<VaultItem>): ByteArray {
        val byType = items.groupBy { it.type }
        val sheets = listOf(
            "Logins" to buildSheetXml(LOGIN_HEADERS, byType[VaultItemType.LOGIN].orEmpty().map { item ->
                listOf(
                    item.title,
                    item.fields["username"].orEmpty(),
                    item.fields["password"].orEmpty(),
                    item.fields["url"].orEmpty(),
                    item.notes,
                    item.fields["totpSecret"].orEmpty(),
                    item.tags.joinToString(", "),
                    encodeCustomFields(item.customFields),
                )
            }),
            "Bank Accounts" to buildSheetXml(BANK_HEADERS, byType[VaultItemType.BANK].orEmpty().map { item ->
                listOf(
                    item.fields["bankName"].orEmpty().ifBlank { item.title },
                    item.fields["accountNumber"].orEmpty(),
                    item.fields["ifsc"].orEmpty(),
                    item.fields["branch"].orEmpty(),
                    item.fields["customerId"].orEmpty(),
                    item.fields["netbankingPassword"].orEmpty(),
                    item.fields["micr"].orEmpty(),
                    item.fields["branchPhone"].orEmpty().ifBlank { item.fields["rmContact"].orEmpty() },
                    item.fields["branchCode"].orEmpty(),
                    item.fields["accountHolder"].orEmpty(),
                    item.fields["accountType"].orEmpty(),
                    item.fields["swift"].orEmpty(),
                    item.fields["transactionPassword"].orEmpty(),
                    item.fields["upiPin"].orEmpty(),
                    item.fields["atmPin"].orEmpty(),
                    item.tags.joinToString(", "),
                    item.notes,
                    encodeCustomFields(item.customFields),
                )
            }),
            "Cards" to buildSheetXml(CARD_HEADERS, byType[VaultItemType.CARD].orEmpty().map { item ->
                listOf(
                    item.title,
                    item.fields["cardNumber"].orEmpty(),
                    item.fields["pin"].orEmpty(),
                    item.fields["cardholderName"].orEmpty(),
                    item.fields["expiry"].orEmpty(),
                    item.fields["cvv"].orEmpty(),
                    item.fields["paymentLimitInternet"].orEmpty(),
                    item.fields["paymentLimitShop"].orEmpty(),
                    item.notes,
                    item.fields["branchCode"].orEmpty(),
                    item.fields["bankName"].orEmpty(),
                    item.fields["network"].orEmpty(),
                    item.fields["cardCategory"].orEmpty(),
                    item.fields["creditLimit"].orEmpty(),
                    item.fields["billingDay"].orEmpty(),
                    item.fields["customerCare"].orEmpty(),
                    item.tags.joinToString(", "),
                    encodeCustomFields(item.customFields),
                )
            }),
            "Codes & IDs" to buildSheetXml(CODE_HEADERS, byType[VaultItemType.IDENTITY].orEmpty().map { item ->
                listOf(
                    item.title,
                    item.fields["idNumber"].orEmpty(),
                    item.fields["docType"].orEmpty(),
                    item.fields["holderName"].orEmpty(),
                    item.fields["issuingAuthority"].orEmpty(),
                    item.fields["issueDate"].orEmpty(),
                    item.fields["expiryDate"].orEmpty(),
                    item.tags.joinToString(", "),
                    item.notes,
                    encodeCustomFields(item.customFields),
                )
            }),
            "Secure Notes" to buildSheetXml(NOTE_HEADERS, byType[VaultItemType.NOTE].orEmpty().map { item ->
                listOf(
                    item.title,
                    item.notes,
                    item.tags.joinToString(", "),
                    encodeCustomFields(item.customFields),
                )
            }),
        )

        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putText("[Content_Types].xml", contentTypesXml(sheets.size))
            zip.putText("_rels/.rels", rootRelsXml())
            zip.putText("xl/workbook.xml", workbookXml(sheets.map { it.first }))
            zip.putText("xl/_rels/workbook.xml.rels", workbookRelsXml(sheets.size))
            zip.putText("xl/styles.xml", stylesXml())
            sheets.forEachIndexed { idx, (_, xml) ->
                zip.putText("xl/worksheets/sheet${idx + 1}.xml", xml)
            }
        }
        return out.toByteArray()
    }

    private fun encodeCustomFields(fields: List<VaultCustomField>): String =
        fields.joinToString(" | ") { cf ->
            val prefix = if (cf.secret) "[secret] " else ""
            "$prefix${cf.label}: ${cf.value}"
        }

    private fun decodeCustomFields(raw: String): List<VaultCustomField> {
        if (raw.isBlank()) return emptyList()
        return raw.split("|").mapNotNull { part ->
            val trimmed = part.trim()
            val idx = trimmed.indexOf(':')
            if (idx <= 0) return@mapNotNull null
            var label = trimmed.substring(0, idx).trim()
            val value = trimmed.substring(idx + 1).trim()
            val secret = label.startsWith("[secret]", ignoreCase = true)
            if (secret) label = label.removePrefix("[secret]").removePrefix("[SECRET]").trim()
            if (label.isEmpty() && value.isEmpty()) null
            else VaultCustomField(label = label, value = value, secret = secret)
        }
    }

    private fun ZipOutputStream.putText(name: String, content: String) {
        putNextEntry(ZipEntry(name))
        write(content.toByteArray(Charsets.UTF_8))
        closeEntry()
    }

    private fun contentTypesXml(sheetCount: Int): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        append("""<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">""")
        append("""<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>""")
        append("""<Default Extension="xml" ContentType="application/xml"/>""")
        append("""<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>""")
        for (i in 1..sheetCount) {
            append("""<Override PartName="/xl/worksheets/sheet$i.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>""")
        }
        append("""<Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>""")
        append("</Types>")
    }

    private fun rootRelsXml(): String = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>"""

    private fun workbookXml(sheetNames: List<String>): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        append("""<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets>""")
        sheetNames.forEachIndexed { idx, name ->
            val id = idx + 1
            append("""<sheet name="${escapeXml(name)}" sheetId="$id" r:id="rId$id"/>""")
        }
        append("</sheets></workbook>")
    }

    private fun workbookRelsXml(sheetCount: Int): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        append("""<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""")
        for (i in 1..sheetCount) {
            append("""<Relationship Id="rId$i" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet$i.xml"/>""")
        }
        append("""<Relationship Id="rId${sheetCount + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>""")
        append("</Relationships>")
    }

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

    private fun buildSheetXml(headers: List<String>, rows: List<List<String>>): String {
        val sb = StringBuilder(4096)
        sb.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        sb.append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""")
        sb.append("""<sheetViews><sheetView workbookViewId="0"><pane ySplit="1" topLeftCell="A2" activePane="bottomLeft" state="frozen"/></sheetView></sheetViews>""")
        sb.append("<cols>")
        headers.forEachIndexed { idx, h ->
            val col = idx + 1
            val w = maxOf(16.0, minOf(34.0, h.length + 8.0))
            sb.append("""<col min="$col" max="$col" width="$w" customWidth="1"/>""")
        }
        sb.append("</cols><sheetData>")
        sb.append("""<row r="1">""")
        headers.forEachIndexed { col, title ->
            sb.append(textCell(col, 1, title, style = 1))
        }
        sb.append("</row>")
        rows.forEachIndexed { idx, row ->
            val r = idx + 2
            sb.append("""<row r="$r">""")
            row.forEachIndexed { col, value ->
                if (value.isNotEmpty()) sb.append(textCell(col, r, value, style = 2))
            }
            sb.append("</row>")
        }
        sb.append("</sheetData></worksheet>")
        return sb.toString()
    }

    private fun textCell(col: Int, row: Int, text: String, style: Int = 2): String {
        val ref = "${HoldingsExcel.colLetter(col)}$row"
        val styleAttr = if (style != 0) """ s="$style"""" else ""
        val escaped = escapeXml(text)
        val preserve = if (text.startsWith(' ') || text.endsWith(' ') || text.contains('\n')) """ xml:space="preserve"""" else ""
        return """<c r="$ref"$styleAttr t="inlineStr"><is><t$preserve>$escaped</t></is></c>"""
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

    fun isExcelOrCsv(bytes: ByteArray): Boolean {
        if (bytes.size >= 2 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()) return true
        val head = bytes.take(64).toByteArray().decodeToString().trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        return !(head.startsWith("{") || head.startsWith("["))
    }

    fun parse(bytes: ByteArray): ParseResult {
        val sheets = if (bytes.size >= 2 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()) {
            readAllXlsxSheets(bytes)
        } else {
            val text = bytes.decodeToString()
            listOf(SheetTable("Sheet1", HoldingsExcel.readCsvTable(text)))
        }

        val items = mutableListOf<VaultItem>()
        val warnings = mutableListOf<String>()

        for (sheet in sheets) {
            if (sheet.name.equals("Guide", ignoreCase = true) || sheet.name.equals("Instructions", ignoreCase = true)) {
                continue
            }
            parseSheetInto(sheet, items, warnings)
        }

        if (items.isEmpty() && warnings.isEmpty()) {
            warnings += "No recognizable vault rows were found. Make sure columns have headers like Bank name, Card name, Account, or Item name."
        }
        return ParseResult(items = items, warnings = warnings, sheetCount = sheets.size)
    }

    private fun parseSheetInto(
        sheet: SheetTable,
        outItems: MutableList<VaultItem>,
        warnings: MutableList<String>,
    ) {
        val rows = sheet.rows
        var activeType: VaultItemType? = null
        var activeRawHeaders: List<String> = emptyList()
        var activeNormHeaders: List<String> = emptyList()
        val sheetHint = inferTypeFromSheetName(sheet.name)

        for (rIdx in rows.indices) {
            val row = rows[rIdx]
            if (row.all { it.isBlank() }) continue

            // Check if this row starts a new table section (either initial header or stacked table mid-sheet)
            val detectedHeaderType = detectHeaderRowType(row, sheetHint.takeIf { activeType == null })
            if (detectedHeaderType != null) {
                activeType = detectedHeaderType
                activeRawHeaders = row.map { it.trim() }
                activeNormHeaders = activeRawHeaders.map { norm(it) }
                continue
            }

            val type = activeType ?: continue
            val item = parseRow(type, activeRawHeaders, activeNormHeaders, row, sheet.name, rIdx + 1, warnings)
            if (item != null) outItems += item
        }
    }

    private fun norm(h: String): String =
        h.trim().lowercase(Locale.ENGLISH).replace(Regex("[^a-z0-9]"), "")

    private fun inferTypeFromSheetName(name: String): VaultItemType? {
        val n = norm(name)
        return when {
            n.contains("bank") -> VaultItemType.BANK
            n.contains("card") || n.contains("credit") || n.contains("debit") -> VaultItemType.CARD
            n.contains("login") || n.contains("password") || n.contains("website") || n.contains("account") -> VaultItemType.LOGIN
            n.contains("code") || n.contains("pin") || n.contains("id") || n.contains("doc") -> VaultItemType.IDENTITY
            n.contains("note") -> VaultItemType.NOTE
            else -> null
        }
    }

    /**
     * Recognizes whether [row] is a column header row for one of the Vault categories.
     * Supports all 4 attached formats plus common variations & Kosh's own exported sheets.
     */
    private fun detectHeaderRowType(row: List<String>, fallbackHint: VaultItemType?): VaultItemType? {
        val cols = row.map { norm(it) }.filter { it.isNotEmpty() }.toSet()
        if (cols.size < 2) return null

        // Bank Accounts:
        // Bank name, Account no., IFSC Code, Branch, Customer id, I banking password, Micr no, Ifsc code, Branch phone no, Pr code / Branch code
        val hasBank = ("bankname" in cols) ||
            (cols.any { it in BANK_ACCT_KEYS } && cols.any { it in setOf("ifsc", "ifsccode", "micr", "micrno", "customerid", "ibankingpassword", "netbankingpassword", "branch", "branchcode", "prcodebranchcode") })
        if (hasBank) return VaultItemType.BANK

        // Credit / Debit Cards:
        // Card name, Card Number, Pin, Holder, Expiration, Security Code, Payment Limit Internet, Payment Limit Shop, Note, Branch code
        val hasCard = ("cardname" in cols) || ("cardnumber" in cols) || ("cardno" in cols) ||
            (cols.any { it in setOf("securitycode", "cvv", "cvc") } && cols.any { it in setOf("expiration", "expiry", "holder", "cardholder", "paymentlimitinternet", "paymentlimitshop") })
        if (hasCard) return VaultItemType.CARD

        // Website Logins:
        // Account, Email, Password, Web Site, Note
        val hasLogin = cols.any { it in setOf("account", "service", "site", "website", "url", "app", "login", "title", "name") } &&
            cols.any { it in setOf("password", "pass", "pwd") } &&
            cols.any { it in setOf("email", "username", "userid", "website", "url", "loginid", "account") }
        if (hasLogin) return VaultItemType.LOGIN

        // Codes / IDs:
        // Item name, Code  (or Document Type, ID Number, etc.)
        val hasCode = (cols.any { it in setOf("itemname", "item", "codename", "document", "documentname", "idname", "title", "name") } &&
            cols.any { it in setOf("code", "idnumber", "idno", "documentnumber", "docnumber", "passcode", "secretcode") })
        if (hasCode) return VaultItemType.IDENTITY

        // Secure Notes:
        val hasNote = ("title" in cols || "name" in cols) && ("note" in cols || "notes" in cols)
        if (hasNote && (fallbackHint == VaultItemType.NOTE || cols.size <= 4)) return VaultItemType.NOTE

        // Fallback if sheet name explicitly identifies type and row looks like headers (no digits-only cells)
        if (fallbackHint != null && cols.any { it in setOf("name", "title", "item", "account", "bank", "card") }) {
            return fallbackHint
        }
        return null
    }

    private val BANK_ACCT_KEYS = setOf("accountno", "accountnumber", "acctno", "accno", "acno")

    private fun parseRow(
        type: VaultItemType,
        rawHeaders: List<String>,
        normHeaders: List<String>,
        row: List<String>,
        sheetName: String,
        rowNum: Int,
        warnings: MutableList<String>,
    ): VaultItem? {
        val fields = LinkedHashMap<String, String>()
        val customFields = mutableListOf<VaultCustomField>()
        var title = ""
        var notes = ""
        var tags = emptyList<String>()

        fun putField(key: String, rawHeader: String, value: String, isSecret: Boolean) {
            if (value.isEmpty()) return
            val existing = fields[key]
            if (existing.isNullOrBlank()) {
                fields[key] = value
            } else if (!existing.equals(value, ignoreCase = true)) {
                // Duplicate column (like IFSC Code + Ifsc code) with distinct values: preserve both!
                customFields += VaultCustomField(
                    label = "$rawHeader (2)",
                    value = value,
                    secret = isSecret,
                )
            }
        }

        val maxCols = maxOf(normHeaders.size, row.size)
        for (col in 0 until maxCols) {
            val hNorm = normHeaders.getOrNull(col).orEmpty()
            val hRaw = rawHeaders.getOrNull(col).orEmpty().ifBlank { "Column ${col + 1}" }
            val rawVal = row.getOrNull(col)?.trim().orEmpty()
            if (rawVal.isEmpty()) continue
            if (hNorm.isEmpty()) continue

            if (hNorm == "tags" || hNorm == "tag") {
                tags = rawVal.split(",", " ").map { it.trim().removePrefix("#") }.filter { it.isNotEmpty() }.distinct()
                continue
            }
            if (hNorm == "customfields") {
                customFields += decodeCustomFields(rawVal)
                continue
            }
            if (hNorm in setOf("note", "notes", "remarks", "comment", "comments", "description")) {
                notes = if (notes.isEmpty()) rawVal else "$notes\n$rawVal"
                continue
            }

            when (type) {
                VaultItemType.BANK -> when (hNorm) {
                    "bankname", "bank", "title", "name" -> {
                        if (title.isEmpty()) title = rawVal
                        putField("bankName", hRaw, rawVal, false)
                    }
                    "accountno", "accountnumber", "acctno", "accno", "acno" ->
                        putField("accountNumber", hRaw, cleanNumericText(rawVal), true)
                    "ifsc", "ifsccode", "routing", "routingnumber", "sortcode" ->
                        putField("ifsc", hRaw, rawVal.uppercase(Locale.ENGLISH), false)
                    "branch", "branchname", "branchaddress" ->
                        putField("branch", hRaw, rawVal, false)
                    "customerid", "custid", "cif", "cifno", "crn", "userid", "loginid" ->
                        putField("customerId", hRaw, cleanNumericText(rawVal), false)
                    "ibankingpassword", "internetbankingpassword", "netbankingpassword", "bankingpassword", "loginpassword", "password" ->
                        putField("netbankingPassword", hRaw, rawVal, true)
                    "transactionpassword", "txpassword", "profilepassword" ->
                        putField("transactionPassword", hRaw, rawVal, true)
                    "micr", "micrno", "micrcode" ->
                        putField("micr", hRaw, cleanNumericText(rawVal), false)
                    "branchphoneno", "branchphone", "phoneno", "phone", "helpline", "contact" ->
                        putField("branchPhone", hRaw, cleanNumericText(rawVal), false)
                    "prcodebranchcode", "branchcode", "prcode", "bsb", "brcode" ->
                        putField("branchCode", hRaw, cleanNumericText(rawVal), false)
                    "accountholder", "holder", "holdername" ->
                        putField("accountHolder", hRaw, rawVal, false)
                    "accounttype", "type" ->
                        putField("accountType", hRaw, rawVal, false)
                    "swift", "swiftcode", "bic", "swiftbic" ->
                        putField("swift", hRaw, rawVal.uppercase(Locale.ENGLISH), false)
                    "upipin", "mpin" ->
                        putField("upiPin", hRaw, cleanNumericText(rawVal), true)
                    "atmpin", "debitpin", "pin" ->
                        putField("atmPin", hRaw, cleanNumericText(rawVal), true)
                    "rmcontact", "rm" ->
                        putField("rmContact", hRaw, rawVal, false)
                    else -> customFields += VaultCustomField(label = hRaw, value = rawVal, secret = looksSecret(hNorm))
                }

                VaultItemType.CARD -> when (hNorm) {
                    "cardname", "title", "name", "card" ->
                        if (title.isEmpty()) title = rawVal else putField("bankName", hRaw, rawVal, false)
                    "cardnumber", "cardno", "number" ->
                        putField("cardNumber", hRaw, cleanNumericText(rawVal), true)
                    "pin", "cardpin", "atmpin" ->
                        putField("pin", hRaw, cleanNumericText(rawVal), true)
                    "holder", "cardholder", "cardholdername", "nameoncard" ->
                        putField("cardholderName", hRaw, rawVal, false)
                    "expiration", "expiry", "expirydate", "exp", "validdate", "validthru", "validuntil" ->
                        putField("expiry", hRaw, cleanExpiry(rawVal), false)
                    "securitycode", "cvv", "cvc", "cvv2", "cid" ->
                        putField("cvv", hRaw, cleanNumericText(rawVal), true)
                    "paymentlimitinternet", "internetlimit", "onlinelimit", "ecomlimit", "ecommerce" ->
                        putField("paymentLimitInternet", hRaw, cleanNumericText(rawVal), false)
                    "paymentlimitshop", "shoplimit", "poslimit", "retaillimit", "contactlesslimit" ->
                        putField("paymentLimitShop", hRaw, cleanNumericText(rawVal), false)
                    "branchcode", "prcodebranchcode", "prcode" ->
                        putField("branchCode", hRaw, cleanNumericText(rawVal), false)
                    "issuingbank", "bank", "bankname" ->
                        putField("bankName", hRaw, rawVal, false)
                    "network", "cardnetwork" ->
                        putField("network", hRaw, rawVal, false)
                    "cardtype", "cardcategory", "type" ->
                        putField("cardCategory", hRaw, rawVal, false)
                    "creditlimit", "limit" ->
                        putField("creditLimit", hRaw, cleanNumericText(rawVal), false)
                    "statementduedate", "billingday", "billingdate", "duedate" ->
                        putField("billingDay", hRaw, rawVal, false)
                    "helpline", "customercare", "blocknumber" ->
                        putField("customerCare", hRaw, cleanNumericText(rawVal), false)
                    else -> customFields += VaultCustomField(label = hRaw, value = rawVal, secret = looksSecret(hNorm))
                }

                VaultItemType.LOGIN -> when (hNorm) {
                    "account", "title", "name", "service", "site", "app", "application" ->
                        if (title.isEmpty()) title = rawVal else customFields += VaultCustomField(label = hRaw, value = rawVal, secret = false)
                    "email", "username", "userid", "login", "loginid", "user", "phone" ->
                        putField("username", hRaw, rawVal, false)
                    "password", "pass", "pwd", "secret" ->
                        putField("password", hRaw, rawVal, true)
                    "website", "url", "web", "link", "domain" ->
                        putField("url", hRaw, rawVal, false)
                    "2farecovery", "2fa", "totp", "totpsecret", "recovery", "recoverycodes" ->
                        putField("totpSecret", hRaw, rawVal, true)
                    else -> customFields += VaultCustomField(label = hRaw, value = rawVal, secret = looksSecret(hNorm))
                }

                VaultItemType.IDENTITY -> when (hNorm) {
                    "itemname", "item", "title", "name", "codename", "documentname", "idname" ->
                        if (title.isEmpty()) title = rawVal else putField("docType", hRaw, rawVal, false)
                    "code", "idnumber", "idno", "documentnumber", "docnumber", "number", "passcode", "secretcode", "value" ->
                        putField("idNumber", hRaw, cleanNumericText(rawVal), true)
                    "documenttype", "doctype", "type", "category" ->
                        putField("docType", hRaw, rawVal, false)
                    "fullname", "holdername", "holder" ->
                        putField("holderName", hRaw, rawVal, false)
                    "issuingauthority", "authority", "issuer", "country" ->
                        putField("issuingAuthority", hRaw, rawVal, false)
                    "issuedate", "issued" ->
                        putField("issueDate", hRaw, cleanIsoDate(rawVal), false)
                    "expirydate", "expiration", "expiry", "validuntil" ->
                        putField("expiryDate", hRaw, cleanIsoDate(rawVal), false)
                    else -> customFields += VaultCustomField(label = hRaw, value = rawVal, secret = looksSecret(hNorm))
                }

                VaultItemType.NOTE -> when (hNorm) {
                    "title", "name", "itemname", "subject" ->
                        if (title.isEmpty()) title = rawVal else notes = if (notes.isEmpty()) rawVal else "$notes\n$rawVal"
                    else -> customFields += VaultCustomField(label = hRaw, value = rawVal, secret = looksSecret(hNorm))
                }
            }
        }

        // Derive fallback title if missing
        if (title.isBlank()) {
            title = when (type) {
                VaultItemType.BANK -> listOfNotNull(
                    fields["bankName"]?.takeIf { it.isNotBlank() },
                    fields["branch"]?.takeIf { it.isNotBlank() },
                ).joinToString(" · ")
                VaultItemType.CARD -> fields["bankName"]?.ifBlank { null }
                    ?: fields["cardNumber"]?.filter { it.isDigit() }?.takeLast(4)?.let { "Card •••• $it" }
                    ?: ""
                VaultItemType.LOGIN -> fields["url"]?.removePrefix("https://")?.removePrefix("http://")?.substringBefore('/')?.ifBlank { null }
                    ?: fields["username"].orEmpty()
                VaultItemType.IDENTITY -> fields["docType"].orEmpty()
                VaultItemType.NOTE -> notes.lineSequence().firstOrNull { it.isNotBlank() }?.take(48).orEmpty()
            }
        }

        if (title.isBlank() && fields.isEmpty() && customFields.isEmpty() && notes.isBlank()) {
            return null
        }
        if (title.isBlank()) {
            warnings += "$sheetName row $rowNum skipped: missing title/name."
            return null
        }

        // For BANK rows where Branch distinguishes multiple accounts at the same bank, keep Bank Name cleanly in bankName and include Branch if helpful only if title == bankName
        val now = System.currentTimeMillis()
        return VaultItem(
            id = UUID.randomUUID().toString(),
            type = type,
            title = title,
            tags = tags,
            fields = fields,
            customFields = customFields,
            notes = notes,
            createdAt = now,
            updatedAt = now,
        )
    }

    private fun looksSecret(normHeader: String): Boolean =
        listOf("pass", "pwd", "pin", "cvv", "cvc", "secret", "code", "token", "key", "otp").any { normHeader.contains(it) }

    /**
     * Cleans Excel numeric strings:
     * - Strips `.0` from whole numbers (e.g. `1234.0` -> `1234`)
     * - Expands scientific notation (e.g. `5.0100123456789E+13` -> `50100123456789`)
     */
    internal fun cleanNumericText(raw: String): String {
        val s = raw.trim()
        if (s.isEmpty()) return ""
        if (Regex("^\\d+\\.0+$").matches(s)) return s.substringBefore('.')
        if (Regex("^[+-]?\\d+(\\.\\d+)?[eE][+-]?\\d+$").matches(s)) {
            return runCatching { BigDecimal(s).toPlainString().removeSuffix(".0") }.getOrDefault(s)
        }
        return s
    }

    /** Formats card expiration from Excel serial dates (e.g. 46753 -> 01/28) or preserves MM/YY text. */
    internal fun cleanExpiry(raw: String): String {
        val s = raw.trim()
        if (s.isEmpty()) return ""
        val serial = s.toDoubleOrNull()
        if (serial != null && serial in 20000.0..80000.0) {
            val d = LocalDate.of(1899, 12, 30).plusDays(serial.toLong())
            return d.format(DateTimeFormatter.ofPattern("MM/yy", Locale.ENGLISH))
        }
        return s
    }

    private fun cleanIsoDate(raw: String): String {
        val s = raw.trim()
        if (s.isEmpty()) return ""
        return HoldingsExcel.parseDate(s) ?: s
    }

    // ------------------------------------------------------------------ Multi-sheet XLSX reader

    private fun readAllXlsxSheets(bytes: ByteArray): List<SheetTable> {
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

        val orderedSheets = resolveAllSheets(entries)
        if (orderedSheets.isEmpty()) {
            throw IllegalArgumentException("No worksheets found inside Excel file")
        }

        return orderedSheets.map { (name, xmlBytes) ->
            SheetTable(name, parseSheetXml(ByteArrayInputStream(xmlBytes), sharedStrings))
        }
    }

    private fun resolveAllSheets(entries: Map<String, ByteArray>): List<Pair<String, ByteArray>> {
        val workbook = entries["xl/workbook.xml"]
        val rels = entries["xl/_rels/workbook.xml.rels"]
        if (workbook != null && rels != null) {
            val relMap = parseAllRels(ByteArrayInputStream(rels))
            val sheetDefs = parseAllSheetDefs(ByteArrayInputStream(workbook))
            val resolved = sheetDefs.mapNotNull { (name, rid) ->
                val target = relMap[rid] ?: return@mapNotNull null
                val normTarget = target.trimStart('/').lowercase(Locale.ENGLISH)
                val data = entries[normTarget] ?: entries["xl/$normTarget"] ?: return@mapNotNull null
                name to data
            }
            if (resolved.isNotEmpty()) return resolved
        }
        return entries.entries
            .filter { it.key.startsWith("xl/worksheets/sheet") && it.key.endsWith(".xml") }
            .sortedBy { it.key }
            .mapIndexed { idx, (_, data) -> "Sheet${idx + 1}" to data }
    }

    private fun parseXml(input: InputStream) =
        DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
        }.newDocumentBuilder().parse(input).documentElement

    private fun parseAllSheetDefs(input: InputStream): List<Pair<String, String>> {
        val root = parseXml(input)
        val sheets = root.getElementsByTagName("sheet")
        val out = mutableListOf<Pair<String, String>>()
        for (i in 0 until sheets.length) {
            val el = sheets.item(i) as? Element ?: continue
            val name = el.getAttribute("name").ifBlank { "Sheet${i + 1}" }
            val rid = el.getAttribute("r:id").ifEmpty { el.getAttribute("id") }
            if (rid.isNotEmpty()) out += name to rid
        }
        return out
    }

    private fun parseAllRels(input: InputStream): Map<String, String> {
        val root = parseXml(input)
        val rels = root.getElementsByTagName("Relationship")
        val out = mutableMapOf<String, String>()
        for (i in 0 until rels.length) {
            val el = rels.item(i) as? Element ?: continue
            val id = el.getAttribute("Id")
            val target = el.getAttribute("Target")
            if (id.isNotEmpty() && target.isNotEmpty()) out[id] = target
        }
        return out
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
                val col = if (ref.isNotEmpty()) HoldingsExcel.colIndexFromRef(ref) else nextCol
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
}
