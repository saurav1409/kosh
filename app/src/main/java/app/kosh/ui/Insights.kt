package app.kosh.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.kosh.data.AppData
import app.kosh.data.Repo
import app.kosh.data.TxnType
import app.kosh.data.date
import app.kosh.data.month
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val monthFmt = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)

@Composable
fun InsightsScreen(
    data: AppData,
    pad: PaddingValues,
    onBudgets: () -> Unit,
    run: (suspend Repo.() -> Unit) -> Unit,
    onCategory: (String, YearMonth) -> Unit,
) {
    var month by remember { mutableStateOf(YearMonth.now()) }
    val now = YearMonth.now()
    val cats = remember(data.txns, month) { data.byCategory(month) }
    val spent = cats.sumOf { it.second }
    val earned = remember(data.txns, month) { data.earned(month) }
    val budgets = remember(data.categories) { data.categories.filter { it.budget != null }.associate { it.name to it.budget!! } }

    LazyColumn(
        contentPadding = PaddingValues(
            start = 20.dp, end = 20.dp,
            top = pad.calculateTopPadding() + 10.dp, bottom = pad.calculateBottomPadding() + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Insights", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                IconButton(onClick = { month = month.minusMonths(1) }) {
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Previous month", tint = K.text)
                }
                Text(month.format(monthFmt), style = MaterialTheme.typography.titleMedium)
                IconButton(onClick = { month = month.plusMonths(1) }, enabled = month < now) {
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "Next month", tint = if (month < now) K.text else K.line)
                }
            }
        }

        if (month == now) item { ComparePanel(data) }

        item {
            Panel {
                val colors = cats.indices.map { K.chart(it) }
                Donut(
                    cats.map { it.second }, colors.ifEmpty { listOf(K.line) }, K.surfaceHi,
                    Modifier.fillMaxWidth().height(210.dp),
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Label("Spent")
                        Text(money(spent), style = MaterialTheme.typography.headlineSmall.merge(MoneyStyle))
                        if (earned > 0) {
                            val saved = earned - spent
                            Text(
                                "${money(abs(saved))} ${if (saved >= 0) "saved" else "over income"}",
                                color = if (saved >= 0) K.pos else K.neg, style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
                if (cats.isEmpty()) EmptyNote("No spending recorded for this month.")
                cats.forEachIndexed { i, (name, amount) ->
                    Column(Modifier.fillMaxWidth().clickable { onCategory(name, month) }.padding(vertical = 9.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(10.dp).clip(CircleShape).background(colors[i]))
                            Spacer(Modifier.width(10.dp))
                            Text("${data.emoji(name)}  $name", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${(amount / spent * 100).roundToInt()}%", color = K.dim, style = MaterialTheme.typography.bodySmall)
                            Spacer(Modifier.width(12.dp))
                            Text(money(amount), style = MoneyStyle)
                        }
                        budgets[name]?.let { b ->
                            Spacer(Modifier.height(7.dp))
                            val over = amount > b
                            Meter((amount / b).toFloat(), if (over) K.neg else colors[i])
                            Spacer(Modifier.height(3.dp))
                            Text(
                                if (over) "${money(amount - b)} over the ${money(b)} budget" else "${money(b - amount)} left of ${money(b)}",
                                color = if (over) K.neg else K.dim, style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
        }

        if (month == now) {
            item { BudgetPanel(data, onBudgets, run) }
            item { PlanPanel(data, month) }
            item { ForecastPanel(data) }
        } else {
            item { PlanPanel(data, month) }
        }

        item {
            val days = month.lengthOfMonth()
            val daily = remember(data.txns, month) {
                DoubleArray(days).also { arr ->
                    data.txns.forEach { if (it.type == TxnType.EXPENSE && it.month() == month) arr[it.date().dayOfMonth - 1] += it.amount }
                }.toList()
            }
            val elapsed = if (month == now) LocalDate.now().dayOfMonth else days
            Panel {
                Row(verticalAlignment = Alignment.Bottom) {
                    Column(Modifier.weight(1f)) {
                        Label("Daily spending")
                        Text(money(spent / elapsed) + " a day", style = MaterialTheme.typography.titleMedium.merge(MoneyStyle))
                    }
                    daily.withIndex().maxByOrNull { it.value }?.takeIf { it.value > 0 }?.let {
                        Text(
                            "Biggest: ${it.index + 1} ${month.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)} · ${moneyShort(it.value)}",
                            color = K.dim, style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                Bars(
                    daily, K.dim.copy(alpha = 0.45f), K.accent, Modifier.fillMaxWidth().height(96.dp),
                    highlight = if (month == now) LocalDate.now().dayOfMonth - 1 else -1,
                )
                Spacer(Modifier.height(6.dp))
                Row {
                    Text("1", color = K.dim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    Text("$days", color = K.dim, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        item { IncomeSpendPanel(data, month) }

        item {
            val months = (5 downTo 0).map { now.minusMonths(it.toLong()) }
            val out = remember(data.txns) { months.map { data.spent(it) } }
            val inn = remember(data.txns) { months.map { data.earned(it) } }
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label("Last 6 months", Modifier.weight(1f))
                    Legend(K.pos, "Income")
                    Spacer(Modifier.width(12.dp))
                    Legend(K.neg, "Spending")
                }
                Spacer(Modifier.height(16.dp))
                PairedBars(inn, out, K.pos, K.neg, Modifier.fillMaxWidth().height(110.dp))
                Spacer(Modifier.height(6.dp))
                Row {
                    months.forEach {
                        Text(
                            it.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH), Modifier.weight(1f),
                            textAlign = TextAlign.Center, color = K.dim, style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                MonthTable(data)
            }
        }
        item { CategoryTrendPanel(data) }
        item { CategoryHistoryPanel(data) }
        item { OutlookPanel(data) }
        item { MomentumPanel(data) }
        item { RecordsPanel(data) }
        item { DebtPanel(data) }
    }
}

@Composable
private fun Legend(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(5.dp))
        Text(text, color = K.dim, style = MaterialTheme.typography.bodySmall)
    }
}
