package app.kosh.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.kosh.data.AppData
import app.kosh.data.Holding
import app.kosh.data.HoldingKind
import app.kosh.data.HoldingMath
import app.kosh.data.RedeemedHolding
import app.kosh.data.Repo
import app.kosh.data.Special
import app.kosh.data.date
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

private val SORTS = listOf("Value", "Invested", "Gain %", "Maturity date", "Interest rate", "Start date", "Name")
private val dateFmt = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

private fun String?.asDate(): LocalDate? = this?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
private fun Holding.gain(): Double = currentValue - invested
private fun Holding.gainPct(): Double? = if (invested > 0) gain() / invested * 100 else null
private fun pct(v: Double): String = (if (v >= 0) "+" else "−") + String.format(Locale.ENGLISH, "%.1f", abs(v)) + "%"

/** "in 3 months", "in 12 days", "matured" — how far off a maturity date is. */
private fun until(d: LocalDate): String {
    val days = ChronoUnit.DAYS.between(LocalDate.now(), d)
    return when {
        days < 0 -> "matured"
        days == 0L -> "today"
        days < 60 -> "in $days days"
        days < 730 -> "in ${days / 30} months"
        else -> "in ${days / 365} years"
    }
}

/**
 * All investments: grouped by type (fixed deposits, stocks, …) or as one list of instruments that
 * can be ordered by value, amount invested, gain, maturity date, interest rate, start date or name.
 */
@Composable
fun InvestmentsScreen(
    data: AppData,
    onBack: () -> Unit,
    run: (suspend Repo.() -> Unit) -> Unit,
    onExportExcel: () -> Unit = {},
    onImportExcel: () -> Unit = {},
) {
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { 3 })
    val scope = rememberCoroutineScope()
    var sort by remember { mutableIntStateOf(0) }
    var open by remember { mutableStateOf<HoldingKind?>(null) }
    var editing by remember { mutableStateOf<Holding?>(null) }
    var adding by remember { mutableStateOf(false) }
    var showExcel by remember { mutableStateOf(false) }

    val list = data.activeInvestments
    val redeemed = data.redeemedInvestments
    val value = list.sumOf { it.currentValue }
    val invested = list.sumOf { it.invested }
    val gain = list.sumOf { if (it.invested > 0) it.gain() else 0.0 }
    val next = list.mapNotNull { h -> h.maturityDate.asDate()?.takeIf { it >= LocalDate.now() }?.let { h to it } }.minByOrNull { it.second }

    val hPad = Modifier.padding(horizontal = 20.dp)

    Column(Modifier.fillMaxSize().background(K.bg)) {
        TopBar("Investments", onBack) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { showExcel = true }) {
                    Icon(Icons.Rounded.TableChart, "Excel export and import", tint = K.text)
                }
                TextButton(onClick = { adding = true }) { Text("+ Add") }
            }
        }
        Spacer(Modifier.height(6.dp))
        Panel(hPad.fillMaxWidth()) {
            Label("Value today")
            Spacer(Modifier.height(4.dp))
            FittedText(moneyUi(Math.rint(value)), style = MaterialTheme.typography.displaySmall)
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Label("Invested")
                    FittedText(moneyUi(Math.rint(invested)), style = MaterialTheme.typography.titleMedium.merge(MoneyStyle))
                }
                Column(Modifier.weight(1f)) {
                    Label(if (gain >= 0) "Gain" else "Loss")
                    FittedText(
                        moneyUi(Math.rint(abs(gain))) + if (invested > 0) "  ${pct(gain / invested * 100)}" else "",
                        style = MaterialTheme.typography.titleMedium.merge(MoneyStyle), color = if (gain >= 0) K.pos else K.neg,
                    )
                }
            }
            if (next != null) {
                Spacer(Modifier.height(14.dp))
                Divider()
                Spacer(Modifier.height(12.dp))
                Text(
                    "Next to mature: ${next.first.name} on ${next.second.format(dateFmt)} (${until(next.second)})",
                    color = K.dim, style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        if (list.isEmpty() && redeemed.isEmpty()) {
            Box(hPad) { EmptyNote("Add fixed deposits, stocks, mutual funds, gold, EPF, property — anything you own.") }
        } else {
            val redeemedTabLabel = if (redeemed.isNotEmpty()) "Redeemed (${redeemed.size})" else "Redeemed"
            Box(hPad) {
                Segments(listOf("By type", "All", redeemedTabLabel), pagerState.currentPage, pagerState) { target ->
                    scope.launch { pagerState.animateScrollToPage(target) }
                }
            }
            Spacer(Modifier.height(10.dp))
            HorizontalPager(
                state = pagerState,
                beyondViewportPageCount = 1,
                modifier = Modifier.weight(1f).fillMaxWidth().navigationBarsPadding(),
            ) { page ->
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 40.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (page == 0) {
                if (list.isEmpty()) item { Box(hPad) { EmptyNote("No active investments. Redeemed holdings are in the Redeemed tab.") } }
                val groups = list.groupBy { it.kind }.toList().sortedByDescending { (_, l) -> l.sumOf { it.currentValue } }
                itemsIndexed(groups, key = { _, g -> g.first.name }) { idx, (kind, members) ->
                    val total = members.sumOf { it.currentValue }
                    val put = members.sumOf { it.invested }
                    val expanded = open == kind
                    Panel(hPad, padding = 0.dp) {
                        Column(Modifier.fillMaxWidth().clickable { open = if (expanded) null else kind }.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                EmojiBadge(kind.emoji)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(kind.label, fontWeight = FontWeight.Medium)
                                    val change = if (put > 0) members.sumOf { if (it.invested > 0) it.gain() else 0.0 } / put * 100 else null
                                    Row {
                                        Text(
                                            "${members.size} ${if (members.size == 1) "holding" else "holdings"}",
                                            color = K.dim, style = MaterialTheme.typography.bodySmall,
                                        )
                                        if (change != null && abs(change) >= 0.05) {
                                            Text("  ${pct(change)}", color = if (change >= 0) K.pos else K.neg, style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(moneyUi(Math.rint(total)), style = MaterialTheme.typography.bodyLarge.merge(MoneyStyle))
                                    if (value > 0) Text("${(total / value * 100).roundToInt()}%", color = K.dim, style = MaterialTheme.typography.bodySmall)
                                }
                                val chevron by animateFloatAsState(if (expanded) 180f else 0f, tween(220), label = "chevron")
                                Icon(
                                    Icons.Rounded.KeyboardArrowDown,
                                    if (expanded) "Hide holdings" else "Show holdings", tint = K.dim,
                                    modifier = Modifier.padding(start = 6.dp).size(20.dp).rotate(chevron),
                                )
                            }
                            if (value > 0) {
                                Spacer(Modifier.height(12.dp))
                                Meter((total / value).toFloat(), K.chart(idx), height = 4.dp)
                            }
                        }
                        AnimatedVisibility(
                            visible = expanded,
                            enter = expandVertically(tween(220)) + fadeIn(tween(180)),
                            exit = shrinkVertically(tween(180)) + fadeOut(tween(140)),
                        ) {
                            Column {
                                Divider()
                                Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                                    val sorted = members.sortedByDescending { it.currentValue }
                                    sorted.forEachIndexed { i, h ->
                                        InstrumentRow(h, showKind = false, byMaturity = false) { editing = h }
                                        if (i < sorted.lastIndex) Divider()
                                    }
                                }
                            }
                        }
                    }
                }
            } else if (page == 1) {
                if (list.isEmpty()) {
                    item { Box(hPad) { EmptyNote("No active investments. Redeemed holdings are in the Redeemed tab.") } }
                } else {
                item {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        item { Label("Sort") }
                        itemsIndexed(SORTS) { i, s -> Chip(s, sort == i, { sort = i }) }
                    }
                }
                val far = LocalDate.MAX
                val sorted = when (sort) {
                    1 -> list.sortedByDescending { it.invested }
                    2 -> list.sortedByDescending { it.gainPct() ?: Double.NEGATIVE_INFINITY }
                    // Soonest maturity first; holdings with no maturity date go last.
                    3 -> list.sortedBy { it.maturityDate.asDate() ?: far }
                    4 -> list.sortedByDescending { it.rate ?: Double.NEGATIVE_INFINITY }
                    5 -> list.sortedBy { it.startDate.asDate() ?: far }
                    6 -> list.sortedBy { it.name.lowercase() }
                    else -> list.sortedByDescending { it.currentValue }
                }
                item {
                    Panel(hPad, padding = 0.dp) {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                            sorted.forEachIndexed { i, h ->
                                InstrumentRow(h, showKind = true, byMaturity = sort == 3) { editing = h }
                                if (i < sorted.lastIndex) Divider()
                            }
                        }
                    }
                }
                }
            } else {
                if (redeemed.isEmpty()) {
                    item {
                        Box(hPad) {
                            EmptyNote("No redeemed FDs or investments yet. When you redeem a holding to an account, its history appears here.")
                        }
                    }
                } else {
                    items(redeemed, key = { "r" + it.holding.id }) { r ->
                        RedeemedRow(r, hPad) { editing = r.holding }
                    }
                }
            }
                }
            }
        }
    }
    if (adding || editing != null) HoldingSheet(editing, loan = false, { adding = false; editing = null }, run, linked = editing?.let { data.holdingDelta(it.id) } ?: 0.0, data = data)
    if (showExcel) {
        Sheet("Investments spreadsheet", { showExcel = false }) {
            Text(
                "Download your investments as an Excel file (.xlsx), split bank names, FD numbers, rates and maturity dates into their columns, then import it back.",
                color = K.dim,
                style = MaterialTheme.typography.bodyMedium,
            )
            Panel(padding = 14.dp) {
                Text(
                    "Keep the ID column as-is to update existing investments in place (linked transactions stay intact). Leave ID blank to add new ones. Both .xlsx and .csv files are accepted on import.",
                    color = K.text,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            PrimaryButton("Download Excel (.xlsx)", onClick = {
                showExcel = false
                onExportExcel()
            })
            OutlinedButton(
                onClick = {
                    showExcel = false
                    onImportExcel()
                },
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(16.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, K.line),
            ) {
                Text("Import Excel / CSV", color = K.text, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun InstrumentRow(h: Holding, showKind: Boolean, byMaturity: Boolean, onClick: () -> Unit) {
    val matures = h.maturityDate.asDate()
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        EmojiBadge(h.kind.emoji)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(h.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val first = listOfNotNull(h.kind.label.takeIf { showKind }, h.institution).joinToString(" · ")
            if (first.isNotEmpty()) Text(first, color = K.dim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val second = listOfNotNull(
                h.rate?.let { "${it.editable()}% p.a." },
                matures?.let { "matures ${it.format(dateFmt)}" },
                h.units?.let { "${it.editable().ifEmpty { "0" }} units" },
                h.monthly?.let { "${moneyUi(it)}/month" },
            ).joinToString(" · ")
            if (second.isNotEmpty()) Text(second, color = K.dim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(10.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(moneyUi(Math.rint(h.currentValue)), style = MaterialTheme.typography.bodyLarge.merge(MoneyStyle))
            val change = h.gainPct()
            when {
                byMaturity && matures != null -> Text(until(matures), color = K.dim, style = MaterialTheme.typography.bodySmall)
                change != null && abs(h.gain()) >= 1 -> Text(pct(change), color = if (change >= 0) K.pos else K.neg, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** A row of equal-width choices with a continuous sliding pill indicator. */
@Composable
fun Segments(
    options: List<String>,
    selected: Int,
    pagerState: PagerState? = null,
    onSelect: (Int) -> Unit,
) {
    if (options.isEmpty()) return
    val animatedPos by animateFloatAsState(
        targetValue = selected.coerceIn(0, options.lastIndex).toFloat(),
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "segPos",
    )
    val pos = if (pagerState != null) {
        (pagerState.currentPage + pagerState.currentPageOffsetFraction).coerceIn(0f, options.lastIndex.toFloat())
    } else animatedPos

    BoxWithConstraints(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(K.surfaceHi).padding(4.dp),
    ) {
        val slotWidth = maxWidth / options.size
        Box(Modifier.matchParentSize()) {
            Box(
                Modifier
                    .offset(x = slotWidth * pos)
                    .width(slotWidth)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(12.dp))
                    .background(K.accent),
            )
        }
        Row(Modifier.fillMaxWidth()) {
            options.forEachIndexed { i, name ->
                val dist = kotlin.math.abs(pos - i).coerceIn(0f, 1f)
                val fg = androidx.compose.ui.graphics.lerp(K.onAccent, K.dim, dist)
                Text(
                    name,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (dist < 0.5f) FontWeight.SemiBold else FontWeight.Normal,
                    color = fg,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { onSelect(i) }
                        .padding(vertical = 9.dp),
                )
            }
        }
    }
}

/** What each kind of holding calls its details; a null label means the detail does not apply to it. */
private class Spec(
    val institution: String? = null,
    val reference: String? = null,
    val invested: String = "Amount invested",
    val value: String = "Value today",
    val rate: String? = null,
    val start: String? = null,
    val maturity: String? = null,
    val maturityValue: String? = null,
    val units: String? = null,
    val monthly: String? = null,
)

private fun specFor(kind: HoldingKind): Spec = when (kind) {
    HoldingKind.FD -> Spec(
        "Bank or institution", "FD / RD account number", "Amount deposited", "Value today",
        "Interest rate (% a year)", "Opened on", "Matures on", "Maturity value", monthly = "Monthly instalment (for an RD)",
    )
    HoldingKind.EQUITY -> Spec("Broker", "Demat / client ID", units = "Number of shares", start = "First bought on")
    HoldingKind.MUTUAL_FUND -> Spec("Fund house", "Folio number", units = "Units held", start = "First invested on", monthly = "SIP per month")
    HoldingKind.GOLD -> Spec(
        "Held as / with (jewellery, SGB, digital…)", "Certificate / bond number", "Amount paid", rate = "Interest rate (% a year, SGB)",
        start = "Bought on", maturity = "Matures on (SGB)", units = "Grams or units",
    )
    HoldingKind.RETIREMENT -> Spec(
        "Scheme or institution (EPF, PPF, NPS…)", "Account number / UAN / PRAN", "Amount contributed", rate = "Interest rate (% a year)",
        start = "Opened on", maturity = "Matures on", monthly = "Monthly contribution",
    )
    HoldingKind.REAL_ESTATE -> Spec("Location", "Registration / survey number", "Purchase price", start = "Bought on", units = "Area (sq ft)", monthly = "Rent received per month")
    HoldingKind.CRYPTO -> Spec("Exchange or wallet", null, units = "Coins held", start = "First bought on")
    HoldingKind.OTHER -> Spec(
        "Institution", "Reference number", rate = "Interest rate (% a year)", start = "Started on", maturity = "Matures on",
        maturityValue = "Maturity value", units = "Units", monthly = "Monthly contribution",
    )
    HoldingKind.LOAN -> Spec(
        "Lender", "Loan account number", "Amount borrowed (optional)", "Outstanding now", "Interest rate (% a year)",
        "Taken on", "Ends on", monthly = "EMI per month",
    )
}

@Composable
private fun RedeemedRow(r: RedeemedHolding, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val h = r.holding
    val redeemedDate = if (r.redeemedAt > 0L) {
        java.time.Instant.ofEpochMilli(r.redeemedAt).atZone(ZoneId.systemDefault()).toLocalDate().format(dateFmt)
    } else null
    Panel(modifier, onClick = onClick, padding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            EmojiBadge(h.kind.emoji, 40.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(h.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val meta = listOfNotNull(
                    h.institution,
                    h.reference,
                    redeemedDate?.let { "Redeemed $it" },
                ).joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Text(meta, color = K.dim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (r.creditedAccounts.isNotEmpty()) {
                    Text(
                        "Credited to ${r.creditedAccounts.joinToString(", ")}",
                        color = K.dim,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(moneyUi(r.redeemedAmount), style = MaterialTheme.typography.bodyLarge.merge(MoneyStyle), fontWeight = FontWeight.SemiBold)
                if (r.principal > 0 && abs(r.gain) >= 0.5) {
                    Text(
                        (if (r.gain >= 0) "+" else "−") + moneyUi(abs(r.gain)) + " gain",
                        color = if (r.gain >= 0) K.pos else K.neg,
                        style = MaterialTheme.typography.labelSmall,
                    )
                } else if (r.principal > 0) {
                    Text("Principal ${moneyUi(r.principal)}", color = K.dim, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
internal fun HoldingSheet(
    h: Holding?,
    loan: Boolean,
    close: () -> Unit,
    run: (suspend Repo.() -> Unit) -> Unit,
    linked: Double = 0.0,
    data: AppData = AppData(),
) {
    var name by remember { mutableStateOf(h?.name ?: "") }
    var kind by remember { mutableStateOf(h?.kind ?: if (loan) HoldingKind.LOAN else HoldingKind.FD) }
    var invested by remember { mutableStateOf(h?.invested?.editable() ?: "") }
    var value by remember { mutableStateOf(h?.currentValue?.editable() ?: "") }
    var note by remember { mutableStateOf(h?.note ?: "") }
    var institution by remember { mutableStateOf(h?.institution ?: "") }
    var reference by remember { mutableStateOf(h?.reference ?: "") }
    var rate by remember { mutableStateOf(h?.rate?.editable() ?: "") }
    var start by remember { mutableStateOf(h?.startDate) }
    var maturity by remember { mutableStateOf(h?.maturityDate) }
    var maturityValue by remember { mutableStateOf(h?.maturityValue?.editable() ?: "") }
    var units by remember { mutableStateOf(h?.units?.editable() ?: "") }
    var monthly by remember { mutableStateOf(h?.monthly?.editable() ?: "") }
    var risk by remember { mutableStateOf(h?.risk) }
    val s = specFor(kind)

    Sheet(if (h == null) (if (loan) "New loan" else "New investment") else "Edit ${h.name}", close) {
        if (!loan) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            HoldingKind.entries.filter { !it.liability }.forEach { k -> Chip("${k.emoji} ${k.label}", kind == k, { kind = k }) }
        }
        Field("Name", name, { name = it })
        s.institution?.let { Field(it, institution, { v -> institution = v }) }
        s.reference?.let { Field(it, reference, { v -> reference = v }) }
        Field(s.invested, invested, { invested = it }, number = true, prefix = LocalCurrency.current.symbol)
        Field(s.value, value, { value = it }, number = true, prefix = LocalCurrency.current.symbol)
        val estValue = remember(loan, kind, invested, rate, start, maturity, monthly) {
            if (loan) null
            else HoldingMath.accruedValue(
                kind = kind,
                invested = invested.toDoubleOrNull() ?: 0.0,
                ratePercent = rate.toDoubleOrNull(),
                startDate = start.asDate(),
                maturityDate = maturity.asDate(),
                monthly = monthly.toDoubleOrNull(),
            )
        }
        if (estValue != null && abs(estValue - (value.toDoubleOrNull() ?: 0.0)) >= 10.0) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(K.surfaceHi).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Estimated accrued value", color = K.dim, style = MaterialTheme.typography.bodySmall)
                    Text(money(Math.rint(estValue)), style = MaterialTheme.typography.titleSmall.merge(MoneyStyle), color = K.pos)
                }
                Chip("Apply", true, { value = Math.rint(estValue).editable() })
            }
        }
        s.rate?.let { Field(it, rate, { v -> rate = v }, number = true) }
        s.units?.let { Field(it, units, { v -> units = v }, number = true) }
        s.monthly?.let { Field(it, monthly, { v -> monthly = v }, number = true, prefix = LocalCurrency.current.symbol) }
        if (s.start != null || s.maturity != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            s.start?.let { DateField(it, start, Modifier.weight(1f)) { d -> start = d } }
            s.maturity?.let { DateField(it, maturity, Modifier.weight(1f)) { d -> maturity = d } }
        }
        s.maturityValue?.let { Field(it, maturityValue, { v -> maturityValue = v }, number = true, prefix = LocalCurrency.current.symbol) }
        if (!loan) {
            Label("Risk")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Low", "Medium", "High").forEach { r -> Chip(r, risk == r, { risk = if (risk == r) null else r }) }
            }
        }
        Field("Note (optional)", note, { note = it })
        val history = remember(h, data.txns) { h?.let { data.holdingTxns(it.id) }.orEmpty() }
        if (history.isNotEmpty()) {
            Label("Linked activity (${history.size})")
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(K.surfaceHi).padding(horizontal = 12.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                history.forEachIndexed { idx, t ->
                    val isRedeem = t.category == Special.REDEEM
                    val accName = (if (isRedeem) t.toAccountId else t.accountId)?.let { data.accountMap[it]?.name }
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (isRedeem) "Redeemed${accName?.let { " → $it" } ?: ""}"
                                else "Invested${accName?.let { " from $it" } ?: ""}",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                t.date().format(dateFmt),
                                color = K.dim,
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                        Text(
                            (if (isRedeem) "−" else "+") + moneyUi(t.amount),
                            style = MaterialTheme.typography.bodyMedium.merge(MoneyStyle),
                            color = if (isRedeem) K.pos else K.text,
                        )
                    }
                    if (idx < history.lastIndex) Divider()
                }
            }
        }
        PrimaryButton("Save", enabled = name.isNotBlank() && (value.toDoubleOrNull() != null || invested.toDoubleOrNull() != null), onClick = {
            val inv = invested.toDoubleOrNull() ?: 0.0
            val enteredVal = value.toDoubleOrNull() ?: inv
            val saved = (h ?: Holding(name = "", kind = kind)).copy(
                name = name.trim(), kind = kind, note = note.trim(),
                // What is stored excludes money moved through linked transactions, which is applied back when shown.
                invested = if (loan) inv else inv - linked,
                currentValue = if (loan) enteredVal + linked else enteredVal - linked,
                // Details the chosen kind has no field for are dropped rather than kept out of sight.
                institution = institution.trim().takeIf { s.institution != null && it.isNotEmpty() },
                reference = reference.trim().takeIf { s.reference != null && it.isNotEmpty() },
                rate = rate.toDoubleOrNull().takeIf { s.rate != null },
                startDate = start.takeIf { s.start != null },
                maturityDate = maturity.takeIf { s.maturity != null },
                maturityValue = maturityValue.toDoubleOrNull().takeIf { s.maturityValue != null },
                units = units.toDoubleOrNull().takeIf { s.units != null },
                monthly = monthly.toDoubleOrNull().takeIf { s.monthly != null },
                risk = risk.takeIf { !loan },
            )
            run { dao.put(saved) }
            close()
        })
        if (h != null) DangerText("Delete", { run { dao.delete(h) }; close() }, Modifier.align(Alignment.CenterHorizontally))
    }
}

/** A tappable date (stored as yyyy-MM-dd) with a clear button once one is set. */
@Composable
private fun DateField(label: String, iso: String?, modifier: Modifier, onChange: (String?) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    val date = iso.asDate()
    Row(
        modifier.clip(RoundedCornerShape(16.dp)).background(K.surfaceHi).clickable { picking = true }.padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, color = K.dim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(date?.format(dateFmt) ?: "Pick a date", color = if (date != null) K.text else K.dim, maxLines = 1)
        }
        if (date != null) IconButton(onClick = { onChange(null) }, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Rounded.Close, "Clear $label", tint = K.dim, modifier = Modifier.size(18.dp))
        }
    }
    if (picking) {
        val zone = ZoneId.systemDefault()
        val ts = (date ?: LocalDate.now()).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        DayPicker(ts, { picked -> onChange(java.time.Instant.ofEpochMilli(picked).atZone(zone).toLocalDate().toString()) }) { picking = false }
    }
}
