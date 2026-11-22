package app.kosh.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kosh.data.AccountType
import app.kosh.data.AppData
import app.kosh.data.Source
import app.kosh.data.Txn
import app.kosh.data.TxnType
import app.kosh.data.date
import app.kosh.data.month
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale
import kotlin.math.roundToInt

private val VIEWS = listOf("Timeline", "Category", "Calendar", "Account")
private val FILTERS = listOf("All", "Spending", "Income", "Transfers", "Auto-captured")

/** One expandable row of the Category and Account views. */
private class Bucket(
    val key: String,
    val title: String,
    val emoji: String,
    val sub: String,
    val total: Double,
    val txns: List<Txn>,
    val accountId: Long? = null,
)

/**
 * Every transaction, one month at a time (the current month to begin with), seen four ways:
 * day by day, by category, on a calendar, or by account. Searching looks across all months.
 */
@Composable
fun ActivityScreen(
    data: AppData,
    pad: PaddingValues,
    query: String,
    onQuery: (String) -> Unit,
    month: YearMonth,
    onMonth: (YearMonth) -> Unit,
    view: Int,
    onView: (Int) -> Unit,
    filter: TxnFilter,
    onFilter: (TxnFilter) -> Unit,
    onTxn: (Txn) -> Unit,
    onAccount: (Long) -> Unit,
) {
    var kind by remember { mutableIntStateOf(0) }
    var showFilters by remember { mutableStateOf(false) }
    var open by remember(month, view) { mutableStateOf<String?>(null) }
    val today = LocalDate.now()
    var day by remember(month) { mutableIntStateOf(if (YearMonth.from(today) == month) today.dayOfMonth else 0) }

    val inMonth = remember(data.txns, month) { data.txns.filter { it.month() == month } }
    val spent = inMonth.sumOf { if (it.type == TxnType.EXPENSE) it.amount else 0.0 }
    val earned = inMonth.sumOf { if (it.type == TxnType.INCOME) it.amount else 0.0 }
    val searching = query.isNotBlank() || filter.active
    val incomeColor = K.pos

    LazyColumn(
        contentPadding = PaddingValues(
            start = 20.dp, end = 20.dp,
            top = pad.calculateTopPadding() + 10.dp, bottom = pad.calculateBottomPadding() + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Activity", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                if (!searching) MonthSwitcher(month, onMonth)
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { SearchBox(query, onQuery) }
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier.size(48.dp).clip(RoundedCornerShape(16.dp)).background(if (filter.active) K.accent else K.surfaceHi).clickable { showFilters = true },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.Tune, "Filters", tint = if (filter.active) K.onAccent else K.dim) }
            }
        }

        if (searching) {
            val q = query.trim().lowercase()
            val found = data.txns.filter { filter.matches(it) && (q.isEmpty() || matchesQuery(it, q, data)) }
            if (filter.active) item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    filter.describe(data).forEach { Chip(it, true, { showFilters = true }) }
                    Chip("Clear ✕", false, { onFilter(TxnFilter()) })
                }
            }
            item {
                val out = found.sumOf { if (it.type == TxnType.EXPENSE) it.amount else 0.0 }
                val inn = found.sumOf { if (it.type == TxnType.INCOME) it.amount else 0.0 }
                Label(
                    "${found.size} found" + (if (filter.from == null && filter.to == null) " in all months" else "") +
                        (if (out > 0) " · ${money(Math.rint(out))} spent" else "") + (if (inn > 0) " · ${money(Math.rint(inn))} received" else ""),
                    Modifier.padding(start = 4.dp, top = 4.dp),
                )
            }
            if (found.isEmpty()) item { EmptyNote("Nothing matches.") }
            days(found, data, onTxn)
            return@LazyColumn
        }

        item {
            Panel(padding = 16.dp) {
                Row {
                    Figure("Spent", money(Math.rint(spent)), K.text, Modifier.weight(1f))
                    Figure("Income", money(Math.rint(earned)), K.pos, Modifier.weight(1f))
                    val net = earned - spent
                    Figure(if (net >= 0) "Saved" else "Overspent", money(Math.rint(kotlin.math.abs(net))), if (net >= 0) K.text else K.neg, Modifier.weight(1f))
                }
            }
        }
        item {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(K.surfaceHi).padding(4.dp),
            ) {
                VIEWS.forEachIndexed { i, name ->
                    val on = view == i
                    Text(
                        name, textAlign = TextAlign.Center, maxLines = 1,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (on) K.onAccent else K.dim,
                        modifier = Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                            .background(if (on) K.accent else Color.Transparent)
                            .clickable { onView(i) }.padding(vertical = 9.dp),
                    )
                }
            }
        }

        when (view) {
            1 -> {
                val (income, spending) = inMonth.filter { it.type != TxnType.TRANSFER }.partition { it.type == TxnType.INCOME }
                fun group(list: List<Txn>, side: String) = list.groupBy { it.category }.map { (name, l) ->
                    Bucket("$side:$name", name, data.emoji(name), "${l.size} ${if (l.size == 1) "transaction" else "transactions"}", l.sumOf { it.amount }, l)
                }.sortedByDescending { it.total }
                if (spending.isEmpty() && income.isEmpty()) item { EmptyNote("Nothing recorded this month.") }
                if (spending.isNotEmpty()) {
                    item { Label("Spending", Modifier.padding(start = 4.dp, top = 6.dp)) }
                    buckets(group(spending, "out"), spent, open, { open = it }, data, onTxn, onAccount)
                }
                if (income.isNotEmpty()) {
                    item { Label("Income", Modifier.padding(start = 4.dp, top = 6.dp)) }
                    buckets(group(income, "in"), earned, open, { open = it }, data, onTxn, onAccount, incomeColor)
                }
            }

            2 -> {
                val spendByDay = DoubleArray(month.lengthOfMonth() + 1)
                val incomeDays = BooleanArray(month.lengthOfMonth() + 1)
                inMonth.forEach {
                    val d = it.date().dayOfMonth
                    if (it.type == TxnType.EXPENSE) spendByDay[d] += it.amount
                    if (it.type == TxnType.INCOME) incomeDays[d] = true
                }
                item { MonthGrid(month, spendByDay, incomeDays, day) { day = if (day == it) 0 else it } }
                if (day == 0) {
                    item { EmptyNote("Tap a day to see what happened on it.") }
                } else {
                    val list = inMonth.filter { it.date().dayOfMonth == day }
                    if (list.isEmpty()) item {
                        Label(dayLabel(month.atDay(day)), Modifier.padding(start = 4.dp, top = 8.dp))
                        EmptyNote("Nothing on this day.")
                    }
                    days(list, data, onTxn)
                }
            }

            3 -> {
                val list = buildList {
                    data.accounts.forEach { a ->
                        val mine = inMonth.filter { it.accountId == a.id || it.toAccountId == a.id }
                        if (mine.isEmpty()) return@forEach
                        val out = mine.sumOf { if (it.type == TxnType.EXPENSE) it.amount else 0.0 }
                        val came = mine.sumOf {
                            when {
                                it.type == TxnType.INCOME -> it.amount
                                it.type == TxnType.TRANSFER && it.toAccountId == a.id && it.accountId != a.id -> it.amount
                                else -> 0.0
                            }
                        }
                        val emoji = when (a.type) {
                            AccountType.CREDIT_CARD -> "💳"; AccountType.CASH -> "💵"; AccountType.WALLET -> "👛"; else -> "🏦"
                        }
                        val sub = "${mine.size} ${if (mine.size == 1) "transaction" else "transactions"}" +
                            if (came > 0) " · ${moneyShort(came)} in" else ""
                        add(Bucket("a${a.id}", a.name, emoji, sub, out, mine, a.id))
                    }
                    val loose = inMonth.filter { it.accountId == null && it.toAccountId == null }
                    if (loose.isNotEmpty()) {
                        add(Bucket("none", "No account", "❔", "${loose.size} not linked to an account", loose.sumOf { if (it.type == TxnType.EXPENSE) it.amount else 0.0 }, loose))
                    }
                }.sortedByDescending { it.total }
                if (list.isEmpty()) item { EmptyNote("Nothing recorded this month.") }
                else item { Label("Spent from each account", Modifier.padding(start = 4.dp, top = 6.dp)) }
                buckets(list, spent, open, { open = it }, data, onTxn, onAccount)
            }

            else -> {
                item {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FILTERS.forEachIndexed { i, f -> Chip(f, kind == i, { kind = i }) }
                    }
                }
                val list = inMonth.filter {
                    when (kind) {
                        1 -> it.type == TxnType.EXPENSE
                        2 -> it.type == TxnType.INCOME
                        3 -> it.type == TxnType.TRANSFER
                        4 -> it.source == Source.SMS || it.source == Source.NOTIFICATION
                        else -> true
                    }
                }
                if (list.isEmpty()) item { EmptyNote(if (inMonth.isEmpty()) "Nothing recorded this month." else "Nothing matches.") }
                days(list, data, onTxn)
            }
        }
    }
    if (showFilters) FilterSheet(filter, data, onFilter) { showFilters = false }
}

@Composable
private fun Figure(label: String, value: String, color: Color, modifier: Modifier) {
    Column(modifier) {
        Label(label)
        Spacer(Modifier.height(3.dp))
        Text(value, style = MaterialTheme.typography.titleMedium.merge(MoneyStyle), color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SearchBox(query: String, onQuery: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(K.surfaceHi).padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Search, null, tint = K.dim, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) Text("Search name, tag or amount", color = K.dim)
            BasicTextField(
                query, onQuery, singleLine = true, modifier = Modifier.fillMaxWidth(),
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = K.text), cursorBrush = SolidColor(K.accent),
            )
        }
        if (query.isNotEmpty()) {
            Icon(
                Icons.Rounded.Close, "Clear search", tint = K.dim,
                modifier = Modifier.size(20.dp).clip(RoundedCornerShape(50)).clickable { onQuery("") },
            )
        }
    }
}

/** Transactions grouped under a heading per day, newest day first. */
private fun LazyListScope.days(list: List<Txn>, data: AppData, onTxn: (Txn) -> Unit) {
    items(list.groupBy { it.date() }.toList(), key = { "d" + it.first.toEpochDay() }) { (date, txns) ->
        Column {
            Row(Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 8.dp)) {
                Label(dayLabel(date), Modifier.weight(1f))
                val out = txns.sumOf { if (it.type == TxnType.EXPENSE) it.amount else 0.0 }
                if (out > 0) Label("−" + money(out))
            }
            Panel(padding = 0.dp) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    txns.forEachIndexed { i, t ->
                        TxnRow(t, data, { onTxn(t) })
                        if (i < txns.lastIndex) Divider()
                    }
                }
            }
        }
    }
}

private fun LazyListScope.buckets(
    list: List<Bucket>,
    whole: Double,
    open: String?,
    onOpen: (String?) -> Unit,
    data: AppData,
    onTxn: (Txn) -> Unit,
    onAccount: (Long) -> Unit,
    color: Color? = null,
) {
    items(list, key = { "b" + it.key }) { b ->
        val expanded = open == b.key
        Panel(padding = 0.dp) {
            Column(Modifier.fillMaxWidth().clickable { onOpen(if (expanded) null else b.key) }.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    EmojiBadge(b.emoji)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(b.title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(b.sub, color = K.dim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(horizontalAlignment = Alignment.End) {
                        Text(money(b.total), style = MaterialTheme.typography.bodyLarge.merge(MoneyStyle), color = color ?: K.text)
                        if (whole > 0 && b.total > 0) {
                            Text("${(b.total / whole * 100).roundToInt()}%", color = K.dim, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Icon(
                        if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                        if (expanded) "Hide transactions" else "Show transactions", tint = K.dim,
                        modifier = Modifier.padding(start = 6.dp).size(20.dp),
                    )
                }
                if (whole > 0 && b.total > 0) {
                    Spacer(Modifier.height(12.dp))
                    Meter((b.total / whole).toFloat(), color ?: K.accent, height = 4.dp)
                }
            }
            if (expanded) {
                Divider()
                Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    b.txns.forEachIndexed { i, t ->
                        DatedRow(t, data) { onTxn(t) }
                        if (i < b.txns.lastIndex) Divider()
                    }
                }
                if (b.accountId != null) {
                    Divider()
                    Text(
                        "Open full statement", color = K.accent, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.fillMaxWidth().clickable { onAccount(b.accountId) }.padding(vertical = 14.dp),
                    )
                }
            }
        }
    }
}

/** A transaction line that leads with its date, for lists that are not already grouped by day. */
@Composable
private fun DatedRow(t: Txn, data: AppData, onClick: () -> Unit) {
    val d = t.date()
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.width(40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("${d.dayOfMonth}", style = MaterialTheme.typography.titleMedium)
            Text(d.month.getDisplayName(java.time.format.TextStyle.SHORT, Locale.ENGLISH), color = K.dim, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(t.title(), fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val sub = listOfNotNull(t.category.takeIf { t.note.isNotBlank() }, data.accountLabel(t)).joinToString(" · ")
            if (sub.isNotEmpty()) Text(sub, color = K.dim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(10.dp))
        Text(t.signedLabel(), style = MaterialTheme.typography.bodyLarge.merge(MoneyStyle), color = t.amountColor())
    }
}

private fun compact(v: Double): String = when {
    v >= 1e7 -> String.format(Locale.ENGLISH, "%.1fCr", v / 1e7)
    v >= 1e5 -> String.format(Locale.ENGLISH, "%.1fL", v / 1e5)
    v >= 1e4 -> String.format(Locale.ENGLISH, "%.0fK", v / 1e3)
    v >= 1e3 -> String.format(Locale.ENGLISH, "%.1fK", v / 1e3)
    else -> String.format(Locale.ENGLISH, "%.0f", v)
}

/** A month laid out Monday to Sunday; each day shows what was spent and is shaded by how much. */
@Composable
private fun MonthGrid(month: YearMonth, spend: DoubleArray, income: BooleanArray, selected: Int, onSelect: (Int) -> Unit) {
    val offset = month.atDay(1).dayOfWeek.value - 1
    val length = month.lengthOfMonth()
    val max = spend.max()
    val today = LocalDate.now()
    Panel(padding = 10.dp) {
        Row(Modifier.padding(bottom = 6.dp, top = 4.dp)) {
            listOf("M", "T", "W", "T", "F", "S", "S").forEach {
                Text(it, Modifier.weight(1f), textAlign = TextAlign.Center, color = K.dim, style = MaterialTheme.typography.labelSmall)
            }
        }
        for (week in 0 until (offset + length + 6) / 7) {
            Row(Modifier.fillMaxWidth()) {
                for (col in 0..6) {
                    val d = week * 7 + col - offset + 1
                    if (d < 1 || d > length) {
                        Spacer(Modifier.weight(1f))
                        continue
                    }
                    val amount = spend[d]
                    val on = d == selected
                    val isToday = month.atDay(d) == today
                    val shape = RoundedCornerShape(12.dp)
                    val fill = when {
                        on -> K.accent
                        amount > 0 -> K.accent.copy(alpha = 0.08f + 0.32f * kotlin.math.sqrt(amount / max).toFloat())
                        else -> Color.Transparent
                    }
                    Column(
                        Modifier.weight(1f).padding(2.dp).clip(shape).background(fill)
                            .then(if (isToday && !on) Modifier.border(1.dp, K.accent, shape) else Modifier)
                            .clickable { onSelect(d) }.padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            "$d", style = MaterialTheme.typography.bodyMedium, fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                            color = if (on) K.onAccent else if (month.atDay(d) > today) K.dim else K.text,
                        )
                        Text(
                            if (amount > 0) compact(amount) else if (income[d]) "+" else "",
                            fontSize = 10.sp, lineHeight = 13.sp, maxLines = 1,
                            color = if (on) K.onAccent else if (amount > 0) K.text else K.pos,
                        )
                    }
                }
            }
        }
    }
}
