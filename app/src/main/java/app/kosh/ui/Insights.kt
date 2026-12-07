package app.kosh.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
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
import app.kosh.data.Repo
import app.kosh.data.TxnType
import app.kosh.data.date
import app.kosh.data.month
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun InsightsScreen(
    data: AppData,
    pad: PaddingValues,
    section: Int,
    onSection: (Int) -> Unit,
    onBudgets: () -> Unit,
    run: (suspend Repo.() -> Unit) -> Unit,
    listStates: List<LazyListState> = List(3) { rememberLazyListState() },
    onCategory: (String, YearMonth) -> Unit,
) {
    var month by remember { mutableStateOf(YearMonth.now()) }
    val now = YearMonth.now()
    val cats = remember(data.txns, month) { data.byCategory(month) }
    val spent = cats.sumOf { it.second }
    val earned = remember(data.txns, month) { data.earned(month) }
    val budgets = remember(data.categories) { data.categories.filter { it.budget != null }.associate { it.name to it.budget!! } }
    val pagerState = rememberPagerState(initialPage = section.coerceIn(0, 2), pageCount = { 3 })
    val scope = rememberCoroutineScope()
    val latestOnSection by rememberUpdatedState(onSection)

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.distinctUntilChanged().collect { page ->
            latestOnSection(page)
        }
    }
    LaunchedEffect(section) {
        val target = section.coerceIn(0, 2)
        if (pagerState.currentPage != target || pagerState.currentPageOffsetFraction != 0f) {
            pagerState.animateScrollToPage(target)
        }
    }

    Column(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding() + 10.dp)) {
        Row(
            Modifier.padding(horizontal = 20.dp).heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Insights", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            AnimatedVisibility(
                visible = pagerState.currentPage != 2,
                enter = fadeIn(tween(180)),
                exit = fadeOut(tween(150)),
            ) {
                MonthSwitcher(month) { month = it }
            }
        }
        Spacer(Modifier.height(14.dp))
        Box(Modifier.padding(horizontal = 20.dp)) {
            Segments(listOf("Overview", "Budgets", "Trends"), pagerState.currentPage, pagerState) { target ->
                scope.launch { pagerState.animateScrollToPage(target) }
            }
        }
        Spacer(Modifier.height(10.dp))

        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = 1,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) { page ->
            LazyColumn(
                state = listStates[page],
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 20.dp, end = 20.dp,
                    top = 4.dp, bottom = pad.calculateBottomPadding() + 24.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                when (page) {
            0 -> {
                if (month == now) item { ComparePanel(data) }

                item {
                    var pickedSlice by remember(month, cats) { mutableIntStateOf(-1) }
                    Panel {
                        val colors = cats.indices.map { K.chart(it) }
                        val active = cats.getOrNull(pickedSlice)
                        Donut(
                            cats.map { it.second }, colors.ifEmpty { listOf(K.line) }, K.surfaceHi,
                            Modifier.fillMaxWidth().height(210.dp),
                            selected = pickedSlice,
                            onSelect = if (cats.isNotEmpty()) ({ pickedSlice = it }) else null,
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.widthIn(max = 128.dp),
                            ) {
                                if (active != null) {
                                    Text(
                                        "${data.emoji(active.first)} ${active.first}",
                                        color = K.dim, style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                    FittedText(moneyUi(active.second), style = MaterialTheme.typography.titleLarge.merge(MoneyStyle))
                                    Text(
                                        "${(active.second / spent * 100).roundToInt()}% of spend",
                                        color = colors[pickedSlice], style = MaterialTheme.typography.bodySmall,
                                    )
                                } else {
                                    Label("Spent")
                                    AnimatedMoney(spent, style = MaterialTheme.typography.headlineSmall.merge(MoneyStyle))
                                    if (earned > 0) {
                                        val saved = earned - spent
                                        Text(
                                            "${moneyUi(abs(saved))} ${if (saved >= 0) "saved" else "over income"}",
                                            color = if (saved >= 0) K.pos else K.neg, style = MaterialTheme.typography.bodySmall,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                        if (cats.isEmpty()) EmptyNote("No spending recorded for this month.")
                        cats.forEachIndexed { i, (name, amount) ->
                            val highlighted = i == pickedSlice
                            Column(
                                Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (highlighted) K.surfaceHi else Color.Transparent)
                                    .clickable { onCategory(name, month) }
                                    .padding(horizontal = if (highlighted) 8.dp else 0.dp, vertical = 9.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(10.dp).clip(CircleShape).background(colors[i]))
                                    Spacer(Modifier.width(10.dp))
                                    Text("${data.emoji(name)}  $name", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${(amount / spent * 100).roundToInt()}%", color = K.dim, style = MaterialTheme.typography.bodySmall)
                                    Spacer(Modifier.width(12.dp))
                                    Text(moneyUi(amount), style = MoneyStyle)
                                }
                                budgets[name]?.let { b ->
                                    Spacer(Modifier.height(7.dp))
                                    val over = amount > b
                                    Meter((amount / b).toFloat(), if (over) K.neg else colors[i])
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        if (over) "${moneyUi(amount - b)} over the ${moneyUi(b)} budget" else "${moneyUi(b - amount)} left of ${moneyUi(b)}",
                                        color = if (over) K.neg else K.dim, style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                        }
                    }
                }

                item {
                    val days = month.lengthOfMonth()
                    val daily = remember(data.txns, month) {
                        DoubleArray(days).also { arr ->
                            data.txns.forEach { if (it.type == TxnType.EXPENSE && it.month() == month) arr[it.date().dayOfMonth - 1] += it.amount }
                        }.toList()
                    }
                    val elapsed = if (month == now) LocalDate.now().dayOfMonth else days
                    var pickedDay by remember(month) { mutableIntStateOf(-1) }
                    val monthShort = month.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)
                    Panel {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Column(Modifier.weight(1f)) {
                                Label("Daily spending")
                                Text(moneyUi(spent / elapsed) + " a day", style = MaterialTheme.typography.titleMedium.merge(MoneyStyle))
                            }
                            if (pickedDay in daily.indices) {
                                val v = daily[pickedDay]
                                Text(
                                    "${pickedDay + 1} $monthShort · ${if (v > 0) moneyUi(v) else "No spending"}",
                                    color = K.accent, style = MaterialTheme.typography.bodySmall.merge(MoneyStyle),
                                )
                            } else {
                                daily.withIndex().maxByOrNull { it.value }?.takeIf { it.value > 0 }?.let {
                                    Text(
                                        "Biggest: ${it.index + 1} $monthShort · ${moneyShortUi(it.value)}",
                                        color = K.dim, style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Bars(
                            daily, K.dim.copy(alpha = 0.45f), K.accent, Modifier.fillMaxWidth().height(96.dp),
                            highlight = if (month == now) LocalDate.now().dayOfMonth - 1 else -1,
                            selected = pickedDay,
                            onSelect = { pickedDay = it },
                        )
                        Spacer(Modifier.height(6.dp))
                        Row {
                            Text("1", color = K.dim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            Text("$days", color = K.dim, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }

                item { IncomeSpendPanel(data, month) }
            }

            1 -> {
                if (month == now) {
                    item { BudgetPanel(data, onBudgets, run) }
                    item { PlanPanel(data, month) }
                    item { ForecastPanel(data) }
                } else {
                    if (budgets.isEmpty()) {
                        item {
                            Panel {
                                EmptyNote("No category budgets set yet. Set monthly limits to see planned vs actual spending for past months.")
                                PrimaryButton("Set category budgets", onClick = onBudgets)
                            }
                        }
                    } else {
                        item { PlanPanel(data, month) }
                    }
                }
                item { DebtPanel(data) }
            }

            else -> {
                item {
                    val months = (5 downTo 0).map { now.minusMonths(it.toLong()) }
                    val out = remember(data.txns) { months.map { data.spent(it) } }
                    val inn = remember(data.txns) { months.map { data.earned(it) } }
                    var pickedMonth by remember { mutableIntStateOf(-1) }
                    Panel {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Label("Last 6 months", Modifier.weight(1f))
                            Legend(K.pos, "Income")
                            Spacer(Modifier.width(12.dp))
                            Legend(K.neg, "Spending")
                        }
                        if (pickedMonth in months.indices) {
                            val m = months[pickedMonth]
                            val iVal = inn[pickedMonth]
                            val oVal = out[pickedMonth]
                            val net = iVal - oVal
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "${m.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)}: " +
                                    "+${moneyShortUi(iVal)} in · −${moneyShortUi(oVal)} out · " +
                                    "${if (net < 0) "−" else ""}${moneyShortUi(abs(net))} ${if (net >= 0) "saved" else "over"}",
                                color = if (net >= 0) K.accent else K.neg,
                                style = MaterialTheme.typography.bodySmall.merge(MoneyStyle),
                            )
                        }
                        Spacer(Modifier.height(14.dp))
                        PairedBars(
                            inn, out, K.pos, K.neg, Modifier.fillMaxWidth().height(110.dp),
                            selected = pickedMonth,
                            onSelect = { pickedMonth = it },
                        )
                        Spacer(Modifier.height(6.dp))
                        Row {
                            months.forEachIndexed { i, it ->
                                Text(
                                    it.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH), Modifier.weight(1f),
                                    textAlign = TextAlign.Center,
                                    color = if (i == pickedMonth) K.accent else K.dim,
                                    fontWeight = if (i == pickedMonth) FontWeight.SemiBold else FontWeight.Normal,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                        MonthTable(data, highlighted = months.getOrNull(pickedMonth))
                    }
                }
                item { CategoryTrendPanel(data) }
                item { CategoryHistoryPanel(data) }
                item { OutlookPanel(data) }
                item { MomentumPanel(data) }
                item { RecordsPanel(data) }
            }
        }
            }
        }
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
