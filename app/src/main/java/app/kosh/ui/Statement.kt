package app.kosh.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import app.kosh.data.Account
import app.kosh.data.AccountType
import app.kosh.data.Special
import app.kosh.data.toLocalDate
import java.time.LocalDate
import kotlin.math.roundToInt
import app.kosh.data.AppData
import app.kosh.data.Repo
import app.kosh.data.Txn
import app.kosh.data.TxnType
import app.kosh.data.date
import app.kosh.data.month
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One statement line: the transaction, what it did to this account, and the balance after it. */
private class Line(val t: Txn, val delta: Double, val balance: Double)

private val dayMonFmt = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private val monFmt = DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH)
private val monYearFmt = DateTimeFormatter.ofPattern("MMM yy", Locale.ENGLISH)

/**
 * Everything that happened in one account, laid out like a bank statement: oldest first, money in
 * and out, and the running balance after every line. One month at a time, or the whole history.
 */
@Composable
fun StatementScreen(
    data: AppData,
    accountId: Long,
    onBack: () -> Unit,
    onTxn: (Txn) -> Unit,
    run: (suspend Repo.() -> Unit) -> Unit,
) {
    val account = data.accountMap[accountId]
    if (account == null) {
        // Deleted while open (or not loaded yet).
        if (data.loaded) LaunchedEffect(Unit) { onBack() }
        Box(Modifier.fillMaxSize().background(K.bg))
        return
    }
    val card = account.type == AccountType.CREDIT_CARD
    var allTime by remember { mutableStateOf(false) }
    var newestFirst by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var paying by remember { mutableStateOf(false) }

    // A card with a statement date is shown one billing cycle at a time (the cycle that ends in
    // [month]); everything else is shown one calendar month at a time.
    val cycleDay = account.statementDay?.takeIf { card }
    fun range(m: YearMonth): Pair<LocalDate, LocalDate> {
        if (cycleDay == null) return m.atDay(1) to m.atEndOfMonth()
        val before = m.minusMonths(1)
        return before.atDay(minOf(cycleDay, before.lengthOfMonth())).plusDays(1) to m.atDay(minOf(cycleDay, m.lengthOfMonth()))
    }
    val today = LocalDate.now()
    val latest = YearMonth.from(today).let { if (today > range(it).second) it.plusMonths(1) else it }
    var month by remember(cycleDay) { mutableStateOf(latest) }
    val (from, to) = range(month)

    val lines = remember(data.txns, account) {
        var balance = account.openingBalance
        // data.txns is newest first; a statement is built from the oldest transaction forward.
        data.txns.asReversed().mapNotNull { t ->
            val delta = when (t.type) {
                TxnType.TRANSFER -> when {
                    t.accountId == t.toAccountId -> return@mapNotNull null
                    t.toAccountId == accountId -> t.amount
                    t.accountId == accountId -> -t.amount
                    else -> return@mapNotNull null
                }
                TxnType.EXPENSE -> if (t.accountId == accountId) -t.amount else return@mapNotNull null
                TxnType.INCOME -> if (t.accountId == accountId) t.amount else return@mapNotNull null
            }
            balance += delta
            Line(t, delta, balance)
        }
    }
    val shown = remember(lines, allTime, from, to) { if (allTime) lines else lines.filter { it.t.date() in from..to } }
    val opening = remember(lines, allTime, from) {
        if (allTime) account.openingBalance
        else lines.lastOrNull { it.t.date() < from }?.balance ?: account.openingBalance
    }
    val moneyIn = shown.sumOf { it.delta.coerceAtLeast(0.0) }
    val moneyOut = shown.sumOf { (-it.delta).coerceAtLeast(0.0) }
    val closing = opening + moneyIn - moneyOut
    val current = data.balance(account)

    // Export of exactly what is on screen: this account, this period, in date order.
    val context = LocalContext.current
    var exportMenu by remember { mutableStateOf(false) }
    val period = if (allTime) "All transactions" else "${from.format(exportDate)} to ${to.format(exportDate)}"
    val fileName = (account.name + " " + if (allTime) "all" else "$from to $to").replace(Regex("[^A-Za-z0-9 _-]"), "").trim().replace(' ', '-')
    val saveCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) run {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(statementCsv(shown, accountId, data, opening, closing).toByteArray()) }
            }
        }
    }
    val savePdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) run {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    val sub = listOfNotNull(account.type.label, account.last4?.let { "••$it" }, period).joinToString("  ·  ")
                    writeStatementPdf(out, account.name, sub, shown, accountId, data, opening, closing)
                }
            }
        }
    }

    Column(Modifier.fillMaxSize().background(K.bg)) {
        TopBar(account.name, onBack) {
            Box {
                TextButton(onClick = { exportMenu = true }) { Text("Export") }
                DropdownMenu(expanded = exportMenu, onDismissRequest = { exportMenu = false }) {
                    DropdownMenuItem(text = { Text("PDF statement") }, onClick = { exportMenu = false; savePdf.launch("$fileName.pdf") })
                    DropdownMenuItem(text = { Text("CSV (for spreadsheets)") }, onClick = { exportMenu = false; saveCsv.launch("$fileName.csv") })
                }
            }
            TextButton(onClick = { editing = true }) { Text("Edit") }
        }
        LazyColumn(
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 40.dp),
            modifier = Modifier.navigationBarsPadding(),
        ) {
            item {
                Panel(Modifier.fillMaxWidth()) {
                    Label(listOfNotNull(account.type.label, account.last4?.let { "••$it" }, cycleDay?.let { "Statement on day $it" }).joinToString(" · "))
                    Spacer(Modifier.height(4.dp))
                    FittedText(
                        if (card) moneyUi(kotlin.math.abs(current)) else moneyUi(current),
                        style = MaterialTheme.typography.displaySmall,
                        color = if (card && current < -0.004) K.neg else K.text,
                    )
                    Text(
                        if (!card) "Balance today" else if (current < -0.004) "You owe this today" else if (current > 0.004) "In credit today" else "Nothing due",
                        color = K.dim, style = MaterialTheme.typography.bodySmall,
                    )
                    val limit = account.creditLimit?.takeIf { card }
                    if (limit != null) {
                        // How much of the card's limit is in use; turns red from 80% so there is warning before it is hit.
                        val owed = (-current).coerceAtLeast(0.0)
                        val used = owed / limit
                        val tone = if (used >= 0.8) K.neg else K.accent
                        Spacer(Modifier.height(16.dp))
                        Meter(used.toFloat(), tone, height = 8.dp)
                        Spacer(Modifier.height(8.dp))
                        Row {
                            Text(
                                "${(used * 100).roundToInt()}% of ${moneyUi(limit)} limit used",
                                Modifier.weight(1f), color = tone, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                if (owed <= limit) "${moneyUi(limit - owed)} left" else "${moneyUi(owed - limit)} over",
                                color = if (owed <= limit) K.dim else K.neg, style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                    if (card) {
                        Spacer(Modifier.height(14.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Button(onClick = { paying = true }, shape = RoundedCornerShape(14.dp)) { Text("Record a payment") }
                            if (cycleDay == null || limit == null) {
                                Spacer(Modifier.width(6.dp))
                                TextButton(onClick = { editing = true }) {
                                    Text(if (cycleDay == null) "Set statement date" else "Set credit limit")
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Chip(if (cycleDay != null) "Cycle" else "Monthly", !allTime, { allTime = false })
                    Spacer(Modifier.width(8.dp))
                    Chip("All time", allTime, { allTime = true })
                    Spacer(Modifier.weight(1f))
                    if (!allTime) {
                        if (cycleDay == null) MonthSwitcher(month, { month = it })
                        else Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { month = month.minusMonths(1) }, modifier = Modifier.size(44.dp)) {
                                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Previous cycle", tint = K.text)
                            }
                            Text("${from.format(dayMonFmt)} – ${to.format(dayMonFmt)}", style = MaterialTheme.typography.titleSmall, maxLines = 1)
                            IconButton(onClick = { month = month.plusMonths(1) }, enabled = month < latest, modifier = Modifier.size(44.dp)) {
                                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "Next cycle", tint = if (month < latest) K.text else K.line)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Panel(padding = 16.dp) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Sum("Money in", "+" + moneyUi(moneyIn), K.pos, Modifier.weight(1f))
                        Sum("Money out", "−" + moneyUi(moneyOut), K.text, Modifier.weight(1f))
                        Sum("Transactions", "${shown.size}", K.text, Modifier.weight(0.8f))
                    }
                }
                Spacer(Modifier.height(16.dp))
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Label("Date", Modifier.width(52.dp))
                    Label("Details", Modifier.weight(1f))
                    Text(
                        if (newestFirst) "Newest first ↓" else "Oldest first ↓", color = K.accent,
                        style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable { newestFirst = !newestFirst }.padding(vertical = 6.dp, horizontal = 4.dp),
                    )
                }
                Spacer(Modifier.height(6.dp))
                if (newestFirst) Edge("Closing balance", closing, top = true) else Edge("Opening balance", opening, top = true)
            }
            if (shown.isEmpty()) item {
                LedgerBand(showDivider = false) {
                    EmptyNote(if (allTime) "No transactions in this account yet." else if (cycleDay != null) "No transactions in this billing cycle." else "No transactions in this month.")
                }
            }
            val ordered = if (newestFirst) shown.asReversed() else shown
            itemsIndexed(ordered, key = { _, line -> line.t.id }) { idx, line ->
                LedgerBand(showDivider = idx < ordered.lastIndex) {
                    StatementRow(line, accountId, data, allTime) { onTxn(line.t) }
                }
            }
            item { if (newestFirst) Edge("Opening balance", opening, top = false) else Edge("Closing balance", closing, top = false) }
        }
    }
    if (editing) AccountSheet(account, card, data, { editing = false }, run)
    if (paying) PaymentSheet(account, data, { paying = false }, run)
}

/** Records money paid towards a card's bill: a transfer onto the card, never an expense. */
@Composable
private fun PaymentSheet(card: Account, data: AppData, close: () -> Unit, run: (suspend Repo.() -> Unit) -> Unit) {
    val owed = (-data.balance(card)).coerceAtLeast(0.0)
    val sources = data.accounts.filter { it.type != AccountType.CREDIT_CARD }
    var amount by remember { mutableStateOf(owed.editable()) }
    var fromId by remember {
        // Default to the account the last payment to this card came from.
        mutableStateOf(
            data.txns.firstOrNull { it.type == TxnType.TRANSFER && it.toAccountId == card.id && it.accountId != null }?.accountId
                ?: sources.firstOrNull()?.id
        )
    }
    var ts by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var pickDate by remember { mutableStateOf(false) }
    val value = amount.toDoubleOrNull() ?: 0.0

    Sheet("Payment to ${card.name}", close) {
        Text(
            if (owed > 0) "You owe ${money(owed)} on this card. A payment lowers what you owe; it is not counted as spending."
            else "A payment is not counted as spending.",
            color = K.dim, style = MaterialTheme.typography.bodyMedium,
        )
        Field("Amount paid", amount, { amount = it }, number = true, prefix = LocalCurrency.current.symbol)
        if (sources.isNotEmpty()) {
            Label("Paid from")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                sources.forEach { a -> Chip(a.name, fromId == a.id, { fromId = if (fromId == a.id) null else a.id }) }
            }
        }
        Label("Date")
        Row { Chip("📅  " + dayLabel(ts.toLocalDate()), false, { pickDate = true }) }
        PrimaryButton("Save payment", enabled = value > 0, onClick = {
            val payment = Txn(
                amount = value, type = TxnType.TRANSFER, accountId = fromId, toAccountId = card.id,
                category = Special.CARD_PAYMENT, note = "", timestamp = ts,
            )
            // saveTxn joins this with the bank alert for the same payment if one was already captured.
            run { saveTxn(payment, null) }
            close()
        })
    }
    if (pickDate) DayPicker(ts, { ts = it }) { pickDate = false }
}

private val exportDate = DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH)

/** The one-line description of a statement line, as used in exported files. */
private fun describe(line: Line, accountId: Long, data: AppData): String {
    val t = line.t
    if (t.note.isNotBlank()) return t.note
    if (t.type != TxnType.TRANSFER) return t.category
    val other = (if (t.accountId == accountId) t.toAccountId else t.accountId)?.let { data.accountMap[it]?.name } ?: return t.category
    return if (line.delta < 0) "To $other" else "From $other"
}

private fun statementCsv(lines: List<Line>, accountId: Long, data: AppData, opening: Double, closing: Double): String = buildString {
    fun q(s: String) = "\"" + s.replace("\"", "\"\"") + "\""
    fun n(v: Double) = String.format(Locale.ENGLISH, "%.2f", v)
    append("Date,Details,Category,Money in,Money out,Balance\r\n")
    append(",${q("Opening balance")},,,,${n(opening)}\r\n")
    for (l in lines) {
        append(
            listOf(
                l.t.date().format(exportDate), q(describe(l, accountId, data)), q(l.t.category),
                if (l.delta >= 0) n(l.delta) else "", if (l.delta < 0) n(-l.delta) else "", n(l.balance),
            ).joinToString(",")
        )
        append("\r\n")
    }
    append(",${q("Closing balance")},,,,${n(closing)}\r\n")
}

/** Draws the statement as an A4 PDF: a heading, then one row per transaction with money in, money out and the running balance. */
private fun writeStatementPdf(
    out: java.io.OutputStream, title: String, subtitle: String, lines: List<Line>, accountId: Long, data: AppData, opening: Double, closing: Double,
) {
    val doc = android.graphics.pdf.PdfDocument()
    val left = 40f
    val right = 555f
    val colDetails = 105f
    val colIn = 400f
    val colOut = 475f
    val text = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = 9.5f; color = android.graphics.Color.BLACK }
    val bold = android.graphics.Paint(text).apply { typeface = android.graphics.Typeface.DEFAULT_BOLD }
    val dim = android.graphics.Paint(text).apply { color = 0xFF666666.toInt() }
    val head = android.graphics.Paint(bold).apply { textSize = 16f }
    val rule = android.graphics.Paint().apply { color = 0xFFCCCCCC.toInt(); strokeWidth = 0.7f }
    val made = "Generated by Kosh on ${java.time.LocalDate.now().format(exportDate)}"

    var number = 0
    var page: android.graphics.pdf.PdfDocument.Page? = null
    var y = 0f
    fun canvas() = page!!.canvas
    fun rightText(s: String, x: Float, p: android.graphics.Paint) = canvas().drawText(s, x - p.measureText(s), y, p)
    fun finish() {
        page?.let {
            it.canvas.drawText("$made  ·  page $number", left, 812f, dim)
            doc.finishPage(it)
        }
    }
    fun newPage() {
        finish()
        number++
        page = doc.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(595, 842, number).create())
        y = 56f
        canvas().drawText(title, left, y, head)
        y += 16f
        canvas().drawText(subtitle, left, y, dim)
        y += 26f
        canvas().drawText("Date", left, y, bold)
        canvas().drawText("Details", colDetails, y, bold)
        rightText("Money in", colIn, bold)
        rightText("Money out", colOut, bold)
        rightText("Balance", right, bold)
        y += 6f
        canvas().drawLine(left, y, right, y, rule)
        y += 14f
    }
    fun row(date: String, details: String, moneyIn: String, moneyOut: String, balance: String, p: android.graphics.Paint) {
        if (page == null || y > 780f) newPage()
        canvas().drawText(date, left, y, p)
        // Long descriptions are cut to the width of their column.
        val fit = p.breakText(details, true, colIn - 70f - colDetails, null)
        canvas().drawText(if (fit < details.length) details.take((fit - 1).coerceAtLeast(0)) + "…" else details, colDetails, y, p)
        rightText(moneyIn, colIn, p)
        rightText(moneyOut, colOut, p)
        rightText(balance, right, p)
        y += 5f
        canvas().drawLine(left, y, right, y, rule)
        y += 12f
    }
    row("", "Opening balance", "", "", money(opening), bold)
    for (l in lines) {
        row(
            l.t.date().format(exportDate), describe(l, accountId, data),
            if (l.delta >= 0) money(l.delta) else "", if (l.delta < 0) money(-l.delta) else "", money(l.balance), text,
        )
    }
    row("", "Closing balance", money(lines.sumOf { it.delta.coerceAtLeast(0.0) }), money(lines.sumOf { (-it.delta).coerceAtLeast(0.0) }), money(closing), bold)
    finish()
    doc.writeTo(out)
    doc.close()
}

@Composable
private fun Sum(label: String, value: String, color: Color, modifier: Modifier) {
    Column(modifier) {
        Label(label)
        Spacer(Modifier.height(3.dp))
        FittedText(value, style = MaterialTheme.typography.titleMedium.merge(MoneyStyle), color = color)
    }
}

/** The rounded opening / closing balance cap that brackets the statement card. */
@Composable
private fun Edge(label: String, value: Double, top: Boolean) {
    val shape = if (top) RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp) else RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp)
    Row(
        Modifier.fillMaxWidth()
            .clip(shape)
            .background(K.surfaceHi)
            .border(1.dp, K.line, shape)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
        Text(moneyUi(value), style = MaterialTheme.typography.bodyLarge.merge(MoneyStyle), fontWeight = FontWeight.SemiBold)
    }
}

/** One lazy slice of the statement card body, keeping side borders continuous without breaking virtualization. */
@Composable
private fun LedgerBand(showDivider: Boolean, content: @Composable ColumnScope.() -> Unit) {
    val border = K.line
    Column(
        Modifier.fillMaxWidth()
            .background(K.surface)
            .drawBehind {
                val stroke = 1.dp.toPx()
                val half = stroke / 2f
                drawLine(border, Offset(half, 0f), Offset(half, size.height), stroke)
                drawLine(border, Offset(size.width - half, 0f), Offset(size.width - half, size.height), stroke)
            }
            .padding(horizontal = 16.dp),
    ) {
        content()
        if (showDivider) Divider()
    }
}

@Composable
private fun StatementRow(line: Line, accountId: Long, data: AppData, showYear: Boolean, onClick: () -> Unit) {
    val t = line.t
    val d = t.date()
    val other = if (t.type != TxnType.TRANSFER) null else {
        val id = if (t.accountId == accountId) t.toAccountId else t.accountId
        id?.let { data.accountMap[it]?.name }
    }
    val title = t.note.ifBlank {
        when {
            t.type != TxnType.TRANSFER -> t.category
            other == null -> t.category
            line.delta < 0 -> "To $other"
            else -> "From $other"
        }
    }
    val sub = listOfNotNull(
        t.category.takeIf { it != title },
        other?.takeIf { t.note.isNotBlank() }?.let { if (line.delta < 0) "to $it" else "from $it" },
    ).joinToString(" · ")

    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.width(52.dp)) {
            Text("${d.dayOfMonth}", style = MaterialTheme.typography.titleMedium)
            Text(d.format(if (showYear) monYearFmt else monFmt), color = K.dim, style = MaterialTheme.typography.bodySmall, maxLines = 1)
        }
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub.isNotEmpty()) Text(sub, color = K.dim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(10.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                (if (line.delta >= 0) "+" else "−") + moneyUi(kotlin.math.abs(line.delta)),
                style = MaterialTheme.typography.bodyLarge.merge(MoneyStyle), color = if (line.delta >= 0) K.pos else K.text,
            )
            Text(moneyUi(line.balance), color = K.dim, style = MaterialTheme.typography.bodySmall.merge(MoneyStyle))
        }
    }
}
