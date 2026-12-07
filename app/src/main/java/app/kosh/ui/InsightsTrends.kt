package app.kosh.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.kosh.data.AppData
import app.kosh.data.MonthTotals
import app.kosh.data.Trends
import app.kosh.data.TxnType
import app.kosh.data.month
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private fun short(m: YearMonth) = m.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)
private fun full(m: YearMonth) = m.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH) +
    if (m.year != YearMonth.now().year) " ${m.year}" else ""
private fun pct(v: Double) = "${(v * 100).roundToInt()}%"
private fun signed(v: Double) = (if (v < 0) "−" else "+") + money(Math.rint(abs(v)))

/** Budgeted categories: what was planned against what was spent, for any month. */
@Composable
fun PlanPanel(data: AppData, month: YearMonth) {
    val plan = remember(data.txns, data.categories, month) { Trends.plan(data, month) } ?: return
    val current = month == YearMonth.now()
    val diff = plan.planned - plan.actual
    Panel {
        Label("Planned vs actual")
        Spacer(Modifier.height(8.dp))
        Text(
            when {
                current && diff >= 0 -> "${money(Math.rint(diff))} of your plan still free"
                diff >= 0 -> "${money(Math.rint(diff))} under plan"
                else -> "${money(Math.rint(-diff))} over plan"
            },
            style = MaterialTheme.typography.titleLarge, color = if (diff < 0) K.neg else K.text,
        )
        Text(
            "${money(Math.rint(plan.actual))} spent against ${money(Math.rint(plan.planned))} planned · " +
                "${plan.withinCount} of ${plan.lines.size} ${if (plan.lines.size == 1) "category" else "categories"} within budget",
            color = K.dim, style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(14.dp))
        Row {
            Text("", Modifier.weight(1.3f))
            listOf("Plan", "Actual", if (current) "Heading" else "Diff").forEach {
                Text(it.uppercase(), Modifier.weight(1f), textAlign = TextAlign.End, color = K.dim, style = MaterialTheme.typography.labelSmall)
            }
        }
        plan.lines.forEach { l ->
            Spacer(Modifier.height(8.dp))
            Divider()
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${l.emoji} ${l.name}", Modifier.weight(1.3f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(moneyShort(l.planned), Modifier.weight(1f), textAlign = TextAlign.End, color = K.dim, style = MaterialTheme.typography.bodyMedium.merge(MoneyStyle))
                Text(
                    moneyShort(l.actual), Modifier.weight(1f), textAlign = TextAlign.End,
                    color = if (l.within) K.text else K.neg, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium.merge(MoneyStyle),
                )
                val last = if (current) l.projected ?: l.actual else l.actual - l.planned
                Text(
                    if (current) moneyShort(last) else (if (last > 0) "+" else "−") + moneyShort(abs(last)),
                    Modifier.weight(1f), textAlign = TextAlign.End,
                    color = if ((current && last > l.planned) || (!current && last > 0)) K.neg else K.pos,
                    style = MaterialTheme.typography.bodyMedium.merge(MoneyStyle),
                )
            }
        }
        if (plan.unplanned.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text(
                "Also ${money(Math.rint(plan.unplannedTotal))} on things with no budget: " +
                    plan.unplanned.take(3).joinToString { "${it.first} ${moneyShort(it.second)}" } +
                    if (plan.unplanned.size > 3) " and more" else "",
                color = K.dim, style = MaterialTheme.typography.bodySmall,
            )
        }
        if (!current) {
            Spacer(Modifier.height(6.dp))
            Text("Compared with the budgets you have set today.", color = K.dim, style = MaterialTheme.typography.labelSmall)
        }
    }
}

/** Where the month's money came from and where it went, and how much of it was kept. */
@Composable
fun IncomeSpendPanel(data: AppData, month: YearMonth) {
    val sources = remember(data.txns, month) { Trends.incomeBySource(data, month) }
    val spending = remember(data.txns, month) { data.byCategory(month) }
    val income = sources.sumOf { it.second }
    val spent = spending.sumOf { it.second }
    if (income <= 0 && spent <= 0) return
    val saved = income - spent
    val avgRate = remember(data.txns) {
        Trends.pastMonths(data, java.time.LocalDate.now(), 6).map { Trends.totals(data, it) }
            .let { ms -> ms.sumOf { it.income }.takeIf { it > 0 }?.let { ms.sumOf { m -> m.saved } / it } }
    }
    Panel {
        Label("Income vs spending")
        Spacer(Modifier.height(8.dp))
        Text(
            when {
                income <= 0 -> "${money(Math.rint(spent))} spent, no income recorded"
                saved >= 0 -> "Kept ${pct(saved / income)} of what came in"
                else -> "Spent ${pct(spent / income)} of what came in"
            },
            style = MaterialTheme.typography.titleLarge, color = if (saved < 0) K.neg else K.text,
        )
        if (income > 0) Text(
            "${money(Math.rint(abs(saved)))} ${if (saved >= 0) "saved" else "more out than in"}" +
                (avgRate?.let { " · your 6-month average is ${pct(it)}" } ?: ""),
            color = K.dim, style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(16.dp))
        // Two bars on the same scale: the gap between them is what was saved (or overspent).
        val max = maxOf(income, spent).takeIf { it > 0 } ?: 1.0
        SplitBar("In", income, max, sources.map { it.second }, true)
        Spacer(Modifier.height(10.dp))
        SplitBar("Out", spent, max, spending.map { it.second }, false)
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f)) {
                Label("Came from")
                if (sources.isEmpty()) Text("Nothing recorded", color = K.dim, style = MaterialTheme.typography.bodySmall)
                sources.take(4).forEachIndexed { i, (name, v) -> LegendLine(incomeColor(i), name, v, income) }
            }
            Column(Modifier.weight(1f)) {
                Label("Went to")
                spending.take(4).forEachIndexed { i, (name, v) -> LegendLine(K.chart(i), name, v, spent) }
                if (spending.size > 4) LegendLine(K.line, "Everything else", spending.drop(4).sumOf { it.second }, spent)
            }
        }
    }
}

@Composable
private fun incomeColor(i: Int): Color = K.pos.copy(alpha = (1f - i * 0.2f).coerceAtLeast(0.35f))

@Composable
private fun SplitBar(label: String, total: Double, max: Double, parts: List<Double>, income: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(34.dp), color = K.dim, style = MaterialTheme.typography.labelMedium)
        Box(Modifier.weight(1f).height(14.dp)) {
            Row(Modifier.fillMaxWidth((total / max).toFloat().coerceIn(0.01f, 1f)).fillMaxHeight().clip(CircleShape)) {
                val shown = if (income) parts.take(4) else parts.take(4) + listOfNotNull(parts.drop(4).sum().takeIf { it > 0 })
                shown.forEachIndexed { i, v ->
                    val color = if (income) incomeColor(i) else if (i < 4) K.chart(i) else K.line
                    Box(Modifier.weight((v / total).toFloat().coerceAtLeast(0.001f)).fillMaxHeight().background(color))
                }
                if (income && parts.size > 4) Box(Modifier.weight((parts.drop(4).sum() / total).toFloat().coerceAtLeast(0.001f)).fillMaxHeight().background(K.line))
            }
        }
        Text(moneyShort(total), Modifier.width(72.dp), textAlign = TextAlign.End, style = MaterialTheme.typography.bodyMedium.merge(MoneyStyle))
    }
}

@Composable
private fun LegendLine(color: Color, name: String, value: Double, total: Double) {
    Row(Modifier.padding(top = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(6.dp))
        Text(name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
        Text(if (total > 0) pct(value / total) else "", color = K.dim, style = MaterialTheme.typography.bodySmall)
    }
}

/** Pick a category and see a year of it: each month, the usual level, and where next month is heading. */
@Composable
fun CategoryHistoryPanel(data: AppData) {
    val choices = remember(data.txns) {
        val since = YearMonth.now().minusMonths(11)
        data.txns.asSequence().filter { it.type == TxnType.EXPENSE && it.month() >= since }
            .groupBy { it.category }.map { (k, v) -> k to v.sumOf { it.amount } }.sortedByDescending { it.second }.map { it.first }
    }
    if (choices.isEmpty()) return
    var picked by remember { mutableStateOf<String?>(null) }
    val category = picked?.takeIf { it in choices } ?: choices.first()
    val history = remember(data.txns, category) { Trends.categoryHistory(data, category) }
    val past = history.dropLast(1).dropWhile { it.second <= 0 }
    val usual = past.map { it.second }.takeIf { it.isNotEmpty() }?.average() ?: 0.0
    val next = Trends.predict(past.takeLast(6).map { it.second })
    val thisMonth = history.last().second
    Panel(padding = 0.dp) {
        Label("A category over time", Modifier.padding(start = 18.dp, end = 18.dp, top = 18.dp))
        Spacer(Modifier.height(10.dp))
        LazyRow(
            contentPadding = PaddingValues(horizontal = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(choices.take(10)) { c -> Chip("${data.emoji(c)} $c", c == category, { picked = c }) }
        }
        Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 18.dp)) {
        if (past.isEmpty()) {
            EmptyNote("Only this month so far for $category. Come back after a month or two.")
        } else {
            var pickedBar by remember(category) { mutableIntStateOf(-1) }
            val inspected = history.getOrNull(pickedBar)
            Row(verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "Usually ${money(Math.rint(usual))} a month",
                        style = MaterialTheme.typography.titleMedium.merge(MoneyStyle),
                    )
                    val change = if (usual > 0) (next - usual) / usual else 0.0
                    Text(
                        if (inspected != null) "${full(inspected.first)}: ${money(Math.rint(inspected.second))}"
                        else "Next month likely about ${money(Math.rint(next))}" +
                            if (abs(change) >= 0.05) " (${if (change > 0) "up" else "down"} ${pct(abs(change))} on usual)" else ", about the usual",
                        color = if (inspected != null) K.accent else if (change >= 0.15) K.neg else K.dim,
                        style = MaterialTheme.typography.bodySmall.merge(if (inspected != null) MoneyStyle else MaterialTheme.typography.bodySmall),
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Bars(
                history.map { it.second }, K.chart(0).copy(alpha = 0.55f), K.accent,
                Modifier.fillMaxWidth().height(96.dp),
                highlight = history.lastIndex,
                selected = pickedBar,
                onSelect = { pickedBar = it },
            )
            Spacer(Modifier.height(6.dp))
            Row {
                history.forEachIndexed { i, (m, _) ->
                    val on = i == pickedBar
                    Text(
                        // Every other month, ending on this one, so twelve labels fit on a phone.
                        if (on || i % 2 == history.lastIndex % 2) short(m) else "",
                        Modifier.weight(1f), textAlign = TextAlign.Center,
                        color = if (on) K.accent else K.dim, style = MaterialTheme.typography.labelSmall, maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            val peak = past.maxBy { it.second }
            Text(
                "This month so far ${money(Math.rint(thisMonth))} · highest was ${full(peak.first)} at ${money(Math.rint(peak.second))}",
                color = K.dim, style = MaterialTheme.typography.bodySmall,
            )
        }
        }
    }
}

/** How fast savings and debt are moving, now against a few months ago. */
@Composable
fun MomentumPanel(data: AppData) {
    val v = remember(data) { Trends.velocity(data) } ?: return
    Panel {
        Label("Momentum")
        Spacer(Modifier.height(8.dp))
        Text(
            if (v.savedPerMonth >= 0) "Saving ${money(Math.rint(v.savedPerMonth))} a month" else "Overspending ${money(Math.rint(-v.savedPerMonth))} a month",
            style = MaterialTheme.typography.titleLarge, color = if (v.savedPerMonth < 0) K.neg else K.text,
        )
        Text(
            "Average of the last ${v.months} full ${if (v.months == 1) "month" else "months"}" +
                (v.savedBefore?.let { b -> ", against ${money(Math.rint(b))} the months before" } ?: ""),
            color = K.dim, style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(6.dp))
        v.rate?.let { r ->
            MomentumRow(
                "📈", "Savings rate", pct(r),
                v.rateBefore?.let { b -> val d = (r - b) * 100; if (abs(d) < 1) "level with before" else "${if (d > 0) "up" else "down"} ${abs(d).roundToInt()} points" },
                good = v.rateBefore?.let { r >= it },
            )
        }
        v.savedBefore?.let { b ->
            val d = v.savedPerMonth - b
            MomentumRow("💰", "Savings pace", signed(d) + "/mo", "change from the months before", good = d >= 0)
        }
        v.cardDebtPerMonth?.let { c ->
            MomentumRow(
                "💳", "Card dues",
                if (abs(c) < 1) "steady" else signed(c) + "/mo",
                if (c < -1) "coming down" else if (c > 1) "going up" else "over the last 3 months",
                good = c <= 0,
            )
        }
        if (v.loanEmi > 0) MomentumRow("📉", "Loans", money(Math.rint(v.loanEmi)) + "/mo", "paid in EMIs", good = null)
        v.netWorthPerMonth?.let { n ->
            MomentumRow("🏦", "Net worth", signed(n) + "/mo", "over the last 3 months", good = n >= 0)
        }
    }
}

@Composable
private fun MomentumRow(emoji: String, title: String, value: String, detail: String?, good: Boolean?) {
    Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(emoji)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title)
            detail?.let { Text(it, color = K.dim, style = MaterialTheme.typography.bodySmall) }
        }
        Text(
            value, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium.merge(MoneyStyle),
            color = when (good) { true -> K.pos; false -> K.neg; null -> K.text },
        )
    }
}

/** The best and worst of the last twelve months. */
@Composable
fun RecordsPanel(data: AppData) {
    val r = remember(data.txns) { Trends.records(data) } ?: return
    Panel {
        Label("Best and worst months")
        Spacer(Modifier.height(4.dp))
        Text(
            "Over the last ${r.months.size} months: ${money(Math.rint(r.averageSpending))} spent and " +
                "${money(Math.rint(abs(r.averageSaved)))} ${if (r.averageSaved >= 0) "saved" else "overspent"} in a typical month.",
            color = K.dim, style = MaterialTheme.typography.bodySmall,
        )
        RecordRow("🏆", "Best month", r.best, "${signed(r.best.saved)} saved" + (r.best.rate?.let { " (${pct(it)})" } ?: ""), K.pos)
        if (r.worst.month != r.best.month) {
            RecordRow("⚠️", "Worst month", r.worst, "${signed(r.worst.saved)} ${if (r.worst.saved >= 0) "saved" else "net"}", if (r.worst.saved < 0) K.neg else K.text)
        }
        RecordRow("🪶", "Lightest spending", r.lowestSpending, money(Math.rint(r.lowestSpending.spending)) + " spent", K.text)
        RecordRow(
            "🔥", "Heaviest spending", r.highestSpending,
            money(Math.rint(r.highestSpending.spending)) + " spent" +
                (r.highestReason?.let { (cat, extra) -> ", mostly ${money(Math.rint(extra))} more than usual on $cat" } ?: ""),
            K.neg,
        )
        Spacer(Modifier.height(14.dp))
        // Every month's savings, so the records sit in context.
        var pickedRec by remember(r.months) { mutableIntStateOf(-1) }
        val saved = r.months.map { it.saved }
        Bars(
            saved.map { it.coerceAtLeast(0.0) }, K.pos.copy(alpha = 0.5f), K.pos,
            Modifier.fillMaxWidth().height(60.dp),
            highlight = r.months.indexOf(r.best),
            selected = pickedRec,
            onSelect = { pickedRec = it },
        )
        Spacer(Modifier.height(4.dp))
        Row {
            r.months.forEachIndexed { i, m ->
                val on = i == pickedRec
                Text(
                    short(m.month).take(1), Modifier.weight(1f), textAlign = TextAlign.Center,
                    color = if (on) K.accent else if (m.saved < 0) K.neg else K.dim,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
        val inspectedRec = r.months.getOrNull(pickedRec)
        Text(
            if (inspectedRec != null) {
                "${full(inspectedRec.month)}: ${signed(inspectedRec.saved)} ${if (inspectedRec.saved >= 0) "saved" else "net"} " +
                    "(${moneyShort(inspectedRec.income)} in · ${moneyShort(inspectedRec.spending)} out)"
            } else {
                "Money saved each month; red letters are months that ended overspent."
            },
            color = if (inspectedRec != null) (if (inspectedRec.saved >= 0) K.pos else K.neg) else K.dim,
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

@Composable
private fun RecordRow(emoji: String, title: String, m: MonthTotals, detail: String, color: Color) {
    Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(emoji)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row {
                Text(title, Modifier.weight(1f))
                Text(full(m.month), fontWeight = FontWeight.SemiBold)
            }
            Text(detail, color = if (color == K.text) K.dim else color, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Next month by the trend of the last six. */
@Composable
fun OutlookPanel(data: AppData) {
    val o = remember(data.txns) { Trends.outlook(data) } ?: return
    if (o.spending <= 0 && o.income <= 0) return
    Panel {
        Label("Next month, by the trend")
        Spacer(Modifier.height(8.dp))
        Text("About ${money(Math.rint(o.spending))} of spending in ${full(o.month)}", style = MaterialTheme.typography.titleLarge)
        val net = o.income - o.spending
        Text(
            (if (o.income > 0) "${money(Math.rint(o.income))} likely to come in, leaving ${signed(net)}. " else "") +
                when {
                    abs(o.spendingTrend) < 0.02 * o.spending.coerceAtLeast(1.0) -> "Spending has been steady."
                    o.spendingTrend > 0 -> "Spending has been rising by about ${money(Math.rint(o.spendingTrend))} a month."
                    else -> "Spending has been falling by about ${money(Math.rint(-o.spendingTrend))} a month."
                },
            color = K.dim, style = MaterialTheme.typography.bodySmall,
        )
        if (o.categories.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            val max = o.categories.first().second
            o.categories.forEachIndexed { i, (cat, v) ->
                Row(Modifier.padding(top = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${data.emoji(cat)}  $cat", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(money(Math.rint(v)), style = MaterialTheme.typography.bodyMedium.merge(MoneyStyle))
                }
                Spacer(Modifier.height(5.dp))
                Meter((v / max).toFloat(), K.chart(i), height = 5.dp)
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "From your last ${o.basedOn} full ${if (o.basedOn == 1) "month" else "months"}: half the recent trend, half a recent-weighted average, so one unusual month does not swing it.",
            color = K.dim, style = MaterialTheme.typography.labelSmall,
        )
    }
}
