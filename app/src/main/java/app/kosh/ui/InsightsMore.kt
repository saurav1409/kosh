package app.kosh.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.kosh.data.AppData
import app.kosh.data.BudgetLine
import app.kosh.data.BudgetStatus
import app.kosh.data.Forecast
import app.kosh.data.Keys
import app.kosh.data.Repo
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private fun mon(m: java.time.YearMonth) = m.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)

/** Spending so far this month against last month up to the same day, with the categories that moved most. */
@Composable
fun ComparePanel(data: AppData) {
    val c = remember(data.txns) { Forecast.compare(data) }
    if (c.thisMonth <= 0 && c.lastMonth <= 0) return
    val diff = c.thisMonth - c.lastMonth
    Panel {
        Label("This month vs last month")
        Spacer(Modifier.height(8.dp))
        Text(
            when {
                c.lastMonth <= 0 -> "${money(Math.rint(c.thisMonth))} spent so far"
                abs(diff) < 1 -> "Spending is level with last month"
                else -> "${money(Math.rint(abs(diff)))} ${if (diff > 0) "more" else "less"} than last month"
            },
            style = MaterialTheme.typography.titleLarge, color = if (diff > 0 && c.lastMonth > 0) K.neg else K.text,
        )
        Text(
            "${money(Math.rint(c.thisMonth))} so far, against ${money(Math.rint(c.lastMonth))} by day ${c.upToDay} of last month" +
                (if (c.lastMonth > 0) " (${if (diff >= 0) "+" else "−"}${(abs(diff) / c.lastMonth * 100).roundToInt()}%)" else ""),
            color = K.dim, style = MaterialTheme.typography.bodySmall,
        )
        val movers = c.categories.filter { abs(it.second - it.third) >= 1 }.take(4)
        if (movers.isNotEmpty() && c.lastMonth > 0) {
            Spacer(Modifier.height(12.dp))
            Divider()
            movers.forEach { (name, now, then) ->
                val d = now - then
                Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${data.emoji(name)}  $name", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${money(Math.rint(then))} → ${money(Math.rint(now))}", color = K.dim,
                        style = MaterialTheme.typography.bodySmall.merge(MoneyStyle),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        (if (d > 0) "▲ " else "▼ ") + moneyShort(abs(d)), color = if (d > 0) K.neg else K.pos,
                        style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(72.dp), textAlign = TextAlign.End,
                    )
                }
            }
        }
    }
}

@Composable
private fun statusColor(s: BudgetStatus): Color = when (s) {
    BudgetStatus.OVER, BudgetStatus.LIKELY_OVER -> K.neg
    BudgetStatus.WATCH -> K.chart(2)
    BudgetStatus.ON_TRACK -> K.pos
}

fun budgetDay(d: java.time.LocalDate) = "${d.dayOfMonth} ${d.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)}"

/** "₹1,200 a day for 9 days" — what can still be spent each day without going over. */
fun allowance(b: BudgetLine) = "${money(Math.rint(b.perDay))} a day for ${b.daysLeft} ${if (b.daysLeft == 1) "day" else "days"}"

fun statusText(b: BudgetLine): String = when (b.status) {
    BudgetStatus.OVER -> "Over by ${money(Math.rint(b.spent - b.budget))}"
    BudgetStatus.LIKELY_OVER -> "${money(Math.rint(b.remaining))} left, but heading for ${money(Math.rint(b.projected))}" +
        (b.runsOut?.let { ". Runs out around ${budgetDay(it)}" } ?: "")
    BudgetStatus.WATCH -> "${money(Math.rint(b.remaining))} left, nearly used · ${allowance(b)}"
    BudgetStatus.ON_TRACK -> "${money(Math.rint(b.remaining))} left · ${allowance(b)}"
}

/** Budgets for the current month: the overall limit, then each category, with where each is heading. */
@Composable
fun BudgetPanel(data: AppData, onSetBudgets: () -> Unit, run: (suspend Repo.() -> Unit) -> Unit) {
    val lines = remember(data.txns, data.categories) { Forecast.budgets(data) }
    val overall = remember(data.txns, data.categories, data.settings) { Forecast.overall(data) }
    var editingTotal by remember { mutableStateOf(false) }

    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Label("Budgets this month", Modifier.weight(1f))
            Text(
                "Set category budgets", color = K.accent, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clip(CircleShape).clickable(onClick = onSetBudgets).padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
        if (overall == null && lines.isEmpty()) {
            EmptyNote("Give a category a monthly limit, or set one limit for all spending, and Kosh will tell you how you are doing and where the month is heading.")
        }
        overall?.let { BudgetRow(it, big = true) }
        Text(
            if (data.settings[Keys.TOTAL_BUDGET] != null) "Change the overall limit" else if (overall != null) "Overall limit is your category budgets added up. Set your own" else "Set an overall monthly limit",
            color = K.accent, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = 10.dp).clickable { editingTotal = true },
        )
        if (lines.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Divider()
            lines.forEach { BudgetRow(it, big = false) }
        }
    }
    if (editingTotal) {
        var value by remember { mutableStateOf(data.settings[Keys.TOTAL_BUDGET]?.toDoubleOrNull()?.editable() ?: "") }
        Sheet("Overall monthly limit", { editingTotal = false }) {
            Text("The most you want to spend in a month across every category. Leave it empty to use your category budgets added together.", color = K.dim)
            Field("Limit for all spending", value, { value = it }, number = true, prefix = LocalCurrency.current.symbol)
            PrimaryButton("Save", onClick = {
                val v = value.toDoubleOrNull()?.takeIf { it > 0 }?.toString()
                run { setSetting(Keys.TOTAL_BUDGET, v) }
                editingTotal = false
            })
        }
    }
}

@Composable
private fun BudgetRow(b: BudgetLine, big: Boolean) {
    val color = statusColor(b.status)
    Column(Modifier.padding(top = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${b.emoji}  ${b.name}", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (big) FontWeight.SemiBold else FontWeight.Normal)
            Text("${money(Math.rint(b.spent))} of ${money(Math.rint(b.budget))}", style = MaterialTheme.typography.bodyMedium.merge(MoneyStyle))
        }
        Spacer(Modifier.height(7.dp))
        Meter((b.spent / b.budget).toFloat(), color, height = if (big) 9.dp else 6.dp)
        Spacer(Modifier.height(4.dp))
        Text(statusText(b), color = if (b.status == BudgetStatus.ON_TRACK) K.dim else color, style = MaterialTheme.typography.bodySmall)
    }
}

/** Cash expected at the end of this month and the two after, from how recent months went. */
@Composable
fun ForecastPanel(data: AppData) {
    val f = remember(data.txns, data.accounts) { Forecast.cashFlow(data) }
    if (data.accounts.isEmpty()) return
    Panel {
        Label("Cash-flow forecast")
        Spacer(Modifier.height(8.dp))
        val end = f.months.first().endBalance
        Text(
            "About ${money(Math.rint(end))} at the end of ${f.months.first().month.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)}",
            style = MaterialTheme.typography.titleLarge, color = if (end < 0) K.neg else K.text,
        )
        Text(
            "You have ${money(Math.rint(f.start))} today (bank, cash and wallets, less what you owe on cards).",
            color = K.dim, style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(14.dp))
        Row {
            Text("", Modifier.weight(0.8f))
            listOf("In", "Out", "Balance").forEach {
                Text(it.uppercase(), Modifier.weight(1f), textAlign = TextAlign.End, color = K.dim, style = MaterialTheme.typography.labelSmall)
            }
        }
        f.months.forEachIndexed { i, m ->
            Spacer(Modifier.height(8.dp))
            Divider()
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(0.8f)) {
                    Text(mon(m.month), fontWeight = FontWeight.Medium)
                    if (i == 0) Text("rest of month", color = K.dim, style = MaterialTheme.typography.labelSmall)
                }
                Text("+" + moneyShort(m.income), Modifier.weight(1f), textAlign = TextAlign.End, color = K.pos, style = MaterialTheme.typography.bodyMedium.merge(MoneyStyle))
                // "Out" includes money moved to investments and the like, which leaves your accounts just the same.
                Text("−" + moneyShort(m.spending - m.other.coerceAtMost(0.0)), Modifier.weight(1f), textAlign = TextAlign.End, style = MaterialTheme.typography.bodyMedium.merge(MoneyStyle))
                Text(
                    moneyShort(m.endBalance), Modifier.weight(1f), textAlign = TextAlign.End, fontWeight = FontWeight.SemiBold,
                    color = if (m.endBalance < 0) K.neg else K.text, style = MaterialTheme.typography.bodyMedium.merge(MoneyStyle),
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        val short = f.months.firstOrNull { it.endBalance < 0 }
        Text(
            when {
                short != null -> "At this rate your cash runs short in ${short.month.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)}."
                f.basedOnMonths == 0 -> "This is a rough guess from this month alone. It gets better after a full month of history."
                else -> "Based on your last ${f.basedOnMonths} ${if (f.basedOnMonths == 1) "month" else "months"}: typical income, spending and money moved to investments."
            },
            color = if (short != null) K.neg else K.dim, style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** Six months of spending, each bar split into the biggest categories. */
@Composable
fun CategoryTrendPanel(data: AppData) {
    val (names, rows) = remember(data.txns) { Forecast.categoriesByMonth(data) }
    if (names.isEmpty() || rows.count { it.second.sum() > 0 } < 2) return
    val colors = names.indices.map { if (names[it] == "Everything else") K.line else K.chart(it) }
    Panel {
        Label("Spending by category, month by month")
        Spacer(Modifier.height(16.dp))
        val max = rows.maxOf { it.second.sum() }
        val track = K.surfaceHi
        Canvas(Modifier.fillMaxWidth().height(150.dp)) {
            val slot = size.width / rows.size
            val w = (slot * 0.56f).coerceAtMost(40.dp.toPx())
            rows.forEachIndexed { i, (_, parts) ->
                val left = slot * i + (slot - w) / 2
                var y = size.height
                if (parts.sum() <= 0) drawRoundRect(track, Offset(left, size.height - 3.dp.toPx()), Size(w, 3.dp.toPx()), CornerRadius(2.dp.toPx()))
                parts.forEachIndexed { j, v ->
                    val h = (v / max * size.height).toFloat()
                    if (h > 0.5f) {
                        y -= h
                        drawRect(colors[j], Offset(left, y), Size(w, (h - 1.5.dp.toPx()).coerceAtLeast(1f)))
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row {
            rows.forEach { (m, parts) ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(mon(m), color = K.dim, style = MaterialTheme.typography.bodySmall)
                    Text(if (parts.sum() > 0) moneyShort(parts.sum()).removePrefix(LocalCurrency.current.symbol) else "–", color = K.dim, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            names.forEachIndexed { i, n ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(9.dp).clip(CircleShape).background(colors[i]))
                    Spacer(Modifier.width(6.dp))
                    Text(n, color = K.dim, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

/** What is owed, when each loan will be cleared at its current EMI, and how card debt has moved. */
@Composable
fun DebtPanel(data: AppData) {
    val debts = remember(data) { Forecast.debts(data, ::money) }
    if (debts.isEmpty()) return
    val total = debts.sumOf { it.owed }
    Panel {
        Label("Debt")
        Spacer(Modifier.height(8.dp))
        Text("${money(Math.rint(total))} owed in all", style = MaterialTheme.typography.titleLarge)
        debts.forEach { d ->
            Column(Modifier.padding(top = 14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${d.emoji}  ${d.name}", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(money(Math.rint(d.owed)), style = MoneyStyle)
                }
                Spacer(Modifier.height(6.dp))
                Meter((d.owed / total).toFloat(), K.neg, height = 5.dp)
                Spacer(Modifier.height(4.dp))
                val payoff = d.monthsLeft?.let { m ->
                    when {
                        m <= 0 -> null
                        m < 12 -> "cleared in about $m ${if (m == 1) "month" else "months"}"
                        else -> "cleared in about ${m / 12} ${if (m / 12 == 1) "year" else "years"}" + if (m % 12 > 0) " ${m % 12} months" else ""
                    }
                }
                Text(listOfNotNull(d.detail.ifBlank { null }, payoff).joinToString(" · "), color = K.dim, style = MaterialTheme.typography.bodySmall)
            }
        }
        val cards = remember(data.txns, data.accounts) { Forecast.cardDebtByMonth(data) }
        if (cards.any { it.second > 0 }) {
            var pickedCard by remember(cards) { mutableIntStateOf(-1) }
            Spacer(Modifier.height(16.dp))
            Divider()
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label("Credit card dues at each month end", Modifier.weight(1f))
                if (pickedCard in cards.indices) {
                    val (m, v) = cards[pickedCard]
                    Text(
                        "${mon(m)} · ${money(Math.rint(v))}",
                        color = K.neg, style = MaterialTheme.typography.bodySmall.merge(MoneyStyle),
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Bars(
                cards.map { it.second }, K.neg.copy(alpha = 0.55f), K.neg,
                Modifier.fillMaxWidth().height(74.dp),
                highlight = cards.lastIndex,
                selected = pickedCard,
                onSelect = { pickedCard = it },
            )
            Spacer(Modifier.height(6.dp))
            Row {
                cards.forEachIndexed { i, (m, v) ->
                    val on = i == pickedCard
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(mon(m), color = if (on) K.neg else K.dim, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, style = MaterialTheme.typography.bodySmall)
                        Text(if (v > 0) moneyShort(v).removePrefix(LocalCurrency.current.symbol) else "–", color = if (on) K.text else K.dim, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

/** Income, spending and what was left over for each of the last six months. */
@Composable
fun MonthTable(data: AppData, highlighted: java.time.YearMonth? = null) {
    val now = java.time.YearMonth.now()
    val months = (5 downTo 0).map { now.minusMonths(it.toLong()) }
    Column {
        Row(Modifier.padding(top = 14.dp)) {
            Text("", Modifier.weight(0.7f))
            listOf("Income", "Spent", "Saved").forEach {
                Text(it.uppercase(), Modifier.weight(1f), textAlign = TextAlign.End, color = K.dim, style = MaterialTheme.typography.labelSmall)
            }
        }
        months.reversed().forEach { m ->
            val inn = data.earned(m)
            val out = data.spent(m)
            if (inn <= 0 && out <= 0) return@forEach
            val on = m == highlighted
            Row(
                Modifier.fillMaxWidth()
                    .padding(top = 6.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (on) K.surfaceHi else Color.Transparent)
                    .padding(horizontal = if (on) 6.dp else 0.dp, vertical = if (on) 4.dp else 2.dp),
            ) {
                Text(mon(m), Modifier.weight(0.7f), color = if (on) K.accent else K.dim, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
                Text(moneyShort(inn), Modifier.weight(1f), textAlign = TextAlign.End, style = MaterialTheme.typography.bodyMedium.merge(MoneyStyle))
                Text(moneyShort(out), Modifier.weight(1f), textAlign = TextAlign.End, style = MaterialTheme.typography.bodyMedium.merge(MoneyStyle))
                Text(
                    (if (inn - out < 0) "−" else "") + moneyShort(abs(inn - out)), Modifier.weight(1f), textAlign = TextAlign.End,
                    color = if (inn - out >= 0) K.pos else K.neg, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium.merge(MoneyStyle),
                )
            }
        }
    }
}
