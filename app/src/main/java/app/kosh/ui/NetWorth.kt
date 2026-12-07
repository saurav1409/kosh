package app.kosh.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.kosh.data.AppData
import app.kosh.data.Forecast
import app.kosh.data.Keys
import app.kosh.data.Repo
import app.kosh.data.NwPoint
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil

private val RANGES = listOf("1M" to 30L, "3M" to 91L, "6M" to 182L, "1Y" to 365L, "All" to 100_000L)
private val nwDate = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
private fun NwPoint.date(): String = runCatching { LocalDate.parse(day).format(nwDate) }.getOrDefault(day)

/** "+0.42%" — two decimals, because a month's change in net worth is often a fraction of a percent. */
fun changePct(from: Double, to: Double): String? {
    if (abs(from) < 1) return null
    val p = (to - from) / abs(from) * 100
    return (if (p >= 0) "+" else "−") + String.format(Locale.ENGLISH, "%.2f", abs(p)) + "%"
}

/**
 * Net worth over time. Net worth usually moves by a small fraction of its size, so the chart's scale
 * runs only from the lowest to the highest value in the period (not from zero), and a second chart
 * shows the change itself, period by period, as bars above and below a zero line.
 */
@Composable
fun NetWorthScreen(data: AppData, run: (suspend Repo.() -> Unit) -> Unit, onBack: () -> Unit) {
    var range by remember { mutableIntStateOf(1) }
    val all = data.history
    val pts = remember(all, range) {
        val cutoff = LocalDate.now().minusDays(RANGES[range].second).toString()
        all.filter { it.day >= cutoff }.ifEmpty { all.takeLast(1) }
    }
    val first = pts.first()
    val last = pts.last()
    val delta = last.value - first.value
    val up = delta >= 0
    val high = pts.maxBy { it.value }
    val low = pts.minBy { it.value }

    Column(Modifier.fillMaxSize().background(K.bg)) {
        TopBar("Net worth", onBack)
        LazyColumn(
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.navigationBarsPadding(),
        ) {
            item {
                Panel(Modifier.fillMaxWidth()) {
                    Label("Net worth today")
                    Spacer(Modifier.height(4.dp))
                    FittedText(moneyUi(Math.rint(data.netWorth)), style = MaterialTheme.typography.displaySmall)
                    Spacer(Modifier.height(6.dp))
                    if (pts.size >= 2) {
                        Text(
                            "${if (up) "▲" else "▼"} ${moneyUi(Math.rint(abs(delta)))}" + (changePct(first.value, last.value)?.let { "  ($it)" } ?: ""),
                            color = if (up) K.pos else K.neg, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                        )
                        Text("since ${first.date()}", color = K.dim, style = MaterialTheme.typography.bodySmall)
                    } else {
                        Text("History will build up as you use the app.", color = K.dim, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            item { GoalPanel(data, run) }
            item { Segments(RANGES.map { it.first }, range) { range = it } }

            if (pts.size >= 2) {
                item {
                    var picked by remember(pts) { mutableIntStateOf(-1) }
                    Panel(Modifier.fillMaxWidth(), padding = 16.dp) {
                        val inspected = pts.getOrNull(picked)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Label(if (inspected != null) inspected.date() else "Trend", Modifier.weight(1f))
                            if (inspected != null) {
                                val d = inspected.value - first.value
                                Text(
                                    moneyUi(Math.rint(inspected.value)) +
                                        if (picked > 0) " (${if (d >= 0) "+" else "−"}${moneyShortUi(abs(d))})" else "",
                                    style = MaterialTheme.typography.titleSmall.merge(MoneyStyle),
                                    color = if (d >= 0) K.pos else K.neg,
                                )
                            } else {
                                Text("Drag to inspect", color = K.dim, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        val values = pts.map { it.value }
                        val lo = values.min()
                        val hi = values.max()
                        Row(Modifier.height(210.dp)) {
                            TrendChart(
                                values, if (up) K.pos else K.neg, K.line, K.text,
                                Modifier.weight(1f).fillMaxHeight(),
                                selected = picked,
                                onSelect = { picked = it },
                            )
                            Spacer(Modifier.width(10.dp))
                            // The axis shows real rupee values so the zoomed scale is not mistaken for a big swing.
                            Column(Modifier.fillMaxHeight().padding(vertical = 10.dp), verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.End) {
                                listOf(hi, (hi + lo) / 2, lo).forEach {
                                    Text(moneyShortUi(it), color = K.dim, style = MaterialTheme.typography.labelSmall.merge(MoneyStyle))
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Row {
                            Text(first.date(), Modifier.weight(1f), color = K.dim, style = MaterialTheme.typography.bodySmall)
                            Text(last.date(), color = K.dim, style = MaterialTheme.typography.bodySmall)
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "The scale is zoomed in to this period's range (${moneyUi(Math.rint(hi - lo))} from lowest to highest) so that small changes are easy to see.",
                            color = K.dim, style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                item {
                    val stepPairs = pts.zipWithNext { a, b -> b.day to (b.value - a.value) }
                    val size = ceil(stepPairs.size / 30.0).toInt().coerceAtLeast(1)
                    val chunks = stepPairs.chunked(size)
                    val buckets = chunks.map { it.sumOf { s -> s.second } }
                    var pickedBar by remember(pts) { mutableIntStateOf(-1) }
                    Panel(Modifier.fillMaxWidth(), padding = 16.dp) {
                        val barVal = buckets.getOrNull(pickedBar)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Label(
                                if (barVal != null) {
                                    val c = chunks[pickedBar]
                                    val dEnd = runCatching { LocalDate.parse(c.last().first).format(nwDate) }.getOrDefault(c.last().first)
                                    if (c.size == 1) dEnd else "Ending $dEnd"
                                } else if (size == 1) "Change, day by day" else "Change, every $size days",
                                Modifier.weight(1f),
                            )
                            if (barVal != null) {
                                Text(
                                    (if (barVal >= 0) "+" else "−") + moneyUi(Math.rint(abs(barVal))),
                                    style = MaterialTheme.typography.titleSmall.merge(MoneyStyle),
                                    color = if (barVal >= 0) K.pos else K.neg,
                                )
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        DeltaBars(
                            buckets, K.pos, K.neg, K.line,
                            Modifier.fillMaxWidth().height(130.dp),
                            selected = pickedBar,
                            onSelect = { pickedBar = it },
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Column(Modifier.weight(1f)) {
                                Label("Biggest rise", color = K.pos)
                                FittedText("+" + moneyUi(Math.rint(buckets.max().coerceAtLeast(0.0))), style = MaterialTheme.typography.titleMedium.merge(MoneyStyle))
                            }
                            Column(Modifier.weight(1f)) {
                                Label("Biggest fall", color = K.neg)
                                FittedText("−" + moneyUi(Math.rint(abs(buckets.min().coerceAtMost(0.0)))), style = MaterialTheme.typography.titleMedium.merge(MoneyStyle))
                            }
                        }
                    }
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Panel(Modifier.weight(1f), padding = 16.dp) {
                            Label("Highest")
                            Spacer(Modifier.height(4.dp))
                            FittedText(moneyUi(Math.rint(high.value)), style = MaterialTheme.typography.titleMedium.merge(MoneyStyle))
                            Text(high.date(), color = K.dim, style = MaterialTheme.typography.bodySmall)
                        }
                        Panel(Modifier.weight(1f), padding = 16.dp) {
                            Label("Lowest")
                            Spacer(Modifier.height(4.dp))
                            FittedText(moneyUi(Math.rint(low.value)), style = MaterialTheme.typography.titleMedium.merge(MoneyStyle))
                            Text(low.date(), color = K.dim, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            item {
                Text(
                    "Days before you installed Kosh are worked out backwards from your transactions, with investments held at today's values.",
                    color = K.dim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }
    }
}

/** A net worth to aim for: how far along, how much is left, and whether the recent pace gets there in time. */
@Composable
private fun GoalPanel(data: AppData, run: (suspend Repo.() -> Unit) -> Unit) {
    val g = remember(data) { Forecast.goal(data) }
    var editing by remember { mutableStateOf(false) }
    Panel(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Label("Goal", Modifier.weight(1f))
            Text(
                if (g == null) "Set a goal" else "Change", color = K.accent, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable { editing = true }.padding(horizontal = 6.dp, vertical = 4.dp),
            )
        }
        if (g == null) {
            Spacer(Modifier.height(6.dp))
            Text("Pick a net worth to aim for, and optionally a date, to see how far along you are and what it takes each month.", color = K.dim, style = MaterialTheme.typography.bodyMedium)
        } else {
            Spacer(Modifier.height(6.dp))
            Text("${(g.fraction * 100).toInt()}% of ${moneyUi(Math.rint(g.target))}", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(10.dp))
            Meter(g.fraction.toFloat(), K.accent, height = 9.dp)
            Spacer(Modifier.height(8.dp))
            Text(
                if (g.remaining <= 0) "Goal reached." else "${moneyUi(Math.rint(g.remaining))} to go" + (g.date?.let { " by ${it.format(nwDate)}" } ?: ""),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (g.remaining > 0) {
                val need = g.neededPerMonth
                val pace = g.pacePerMonth
                val lines = listOfNotNull(
                    need?.let { "Getting there on time takes about ${moneyUi(Math.rint(it))} a month." },
                    pace?.let { "Over the last three months your net worth has ${if (it >= 0) "grown" else "fallen"} by about ${moneyUi(Math.rint(abs(it)))} a month." },
                )
                if (lines.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    val behind = need != null && pace != null && pace < need
                    Text(lines.joinToString(" "), color = if (behind) K.neg else K.dim, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
    if (editing) {
        var amount by remember { mutableStateOf(data.goalAmount?.editable() ?: "") }
        var date by remember { mutableStateOf(data.goalDate) }
        var picking by remember { mutableStateOf(false) }
        val zone = java.time.ZoneId.systemDefault()
        Sheet("Net worth goal", { editing = false }) {
            Field("Net worth to reach", amount, { amount = it }, number = true, prefix = LocalCurrency.current.symbol)
            Label("By when (optional)")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("📅  " + (date?.format(nwDate) ?: "Pick a date"), false, { picking = true })
                if (date != null) Chip("No date", false, { date = null })
            }
            PrimaryButton("Save", enabled = (amount.toDoubleOrNull() ?: 0.0) > 0, onClick = {
                val a = amount.toDouble().toString()
                val d = date?.toString()
                run { setSetting(Keys.GOAL_AMOUNT, a); setSetting(Keys.GOAL_DATE, d) }
                editing = false
            })
            if (data.goalAmount != null) DangerText("Remove goal", {
                run { setSetting(Keys.GOAL_AMOUNT, null); setSetting(Keys.GOAL_DATE, null) }
                editing = false
            }, Modifier.align(Alignment.CenterHorizontally))
        }
        if (picking) {
            val start = (date ?: LocalDate.now().plusYears(1)).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
            DayPicker(start, { ms -> date = java.time.Instant.ofEpochMilli(ms).atZone(zone).toLocalDate() }) { picking = false }
        }
    }
}

/** A line whose vertical scale spans only the lowest to the highest value given, with guide lines at top, middle and bottom. */
@Composable
fun TrendChart(
    values: List<Double>,
    color: Color,
    grid: Color,
    marker: Color,
    modifier: Modifier = Modifier,
    selected: Int = -1,
    onSelect: ((Int) -> Unit)? = null,
) {
    val haptic = LocalHapticFeedback.current
    val currentSelected by rememberUpdatedState(selected)
    val currentOnSelect by rememberUpdatedState(onSelect)

    val touch = if (onSelect == null || values.size < 2) Modifier else Modifier
        .pointerInput(values.size) {
            detectTapGestures { offset ->
                val idx = ((offset.x / size.width) * (values.size - 1) + 0.5f).toInt().coerceIn(0, values.lastIndex)
                val next = if (currentSelected == idx) -1 else idx
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                currentOnSelect?.invoke(next)
            }
        }
        .pointerInput(values.size) {
            var last = -1
            detectHorizontalDragGestures(
                onDragStart = { offset ->
                    val idx = ((offset.x / size.width) * (values.size - 1) + 0.5f).toInt().coerceIn(0, values.lastIndex)
                    last = idx
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    currentOnSelect?.invoke(idx)
                },
                onHorizontalDrag = { change, _ ->
                    val idx = ((change.position.x / size.width) * (values.size - 1) + 0.5f).toInt().coerceIn(0, values.lastIndex)
                    if (idx != last) {
                        last = idx
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        currentOnSelect?.invoke(idx)
                    }
                },
                onDragEnd = { currentOnSelect?.invoke(-1) },
                onDragCancel = { currentOnSelect?.invoke(-1) },
            )
        }

    Canvas(modifier.then(touch)) {
        if (values.size < 2) return@Canvas
        val min = values.min()
        val max = values.max()
        val pad = 10.dp.toPx()
        val h = size.height - pad * 2
        val flat = max - min < 1e-6
        fun x(i: Int) = size.width * i / (values.size - 1)
        fun y(v: Double) = if (flat) size.height / 2 else pad + h * (1f - ((v - min) / (max - min)).toFloat())

        val dash = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 6.dp.toPx()))
        listOf(pad, size.height / 2, size.height - pad).forEach { gy ->
            drawLine(grid, Offset(0f, gy), Offset(size.width, gy), 1.dp.toPx(), pathEffect = dash)
        }
        val line = Path().apply {
            moveTo(x(0), y(values[0]))
            for (i in 1 until values.size) lineTo(x(i), y(values[i]))
        }
        val fill = Path().apply {
            addPath(line)
            lineTo(size.width, size.height); lineTo(0f, size.height); close()
        }
        drawPath(fill, Brush.verticalGradient(listOf(color.copy(alpha = 0.30f), Color.Transparent)))
        drawPath(line, color, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        // Mark the high, the low and where it stands today.
        val hi = values.indexOf(max)
        val lo = values.indexOf(min)
        if (!flat) listOf(hi, lo).forEach { i ->
            drawCircle(marker, 4.dp.toPx(), Offset(x(i), y(values[i])))
            drawCircle(color, 2.5.dp.toPx(), Offset(x(i), y(values[i])))
        }
        drawCircle(color, 5.dp.toPx(), Offset(x(values.lastIndex), y(values.last())))
        if (selected in values.indices) {
            val sx = x(selected)
            val sy = y(values[selected])
            drawLine(marker.copy(alpha = 0.45f), Offset(sx, 0f), Offset(sx, size.height), 1.dp.toPx(), pathEffect = dash)
            drawCircle(color.copy(alpha = 0.25f), 11.dp.toPx(), Offset(sx, sy))
            drawCircle(marker, 6.dp.toPx(), Offset(sx, sy))
            drawCircle(color, 3.5.dp.toPx(), Offset(sx, sy))
        }
    }
}

/** Bars rising above or dropping below a zero line: gains one colour, losses another. */
@Composable
fun DeltaBars(
    values: List<Double>,
    up: Color,
    down: Color,
    axis: Color,
    modifier: Modifier = Modifier,
    selected: Int = -1,
    onSelect: ((Int) -> Unit)? = null,
) {
    val haptic = LocalHapticFeedback.current
    val currentSelected by rememberUpdatedState(selected)
    val currentOnSelect by rememberUpdatedState(onSelect)

    val touch = if (onSelect == null || values.isEmpty()) Modifier else Modifier
        .pointerInput(values.size) {
            detectTapGestures { offset ->
                val idx = ((offset.x / size.width) * values.size).toInt().coerceIn(0, values.lastIndex)
                val next = if (currentSelected == idx) -1 else idx
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                currentOnSelect?.invoke(next)
            }
        }
        .pointerInput(values.size) {
            var last = -1
            detectHorizontalDragGestures(
                onDragStart = { offset ->
                    val idx = ((offset.x / size.width) * values.size).toInt().coerceIn(0, values.lastIndex)
                    last = idx
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    currentOnSelect?.invoke(idx)
                },
                onHorizontalDrag = { change, _ ->
                    val idx = ((change.position.x / size.width) * values.size).toInt().coerceIn(0, values.lastIndex)
                    if (idx != last) {
                        last = idx
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        currentOnSelect?.invoke(idx)
                    }
                },
            )
        }

    Canvas(modifier.then(touch)) {
        if (values.isEmpty()) return@Canvas
        val top = values.max().coerceAtLeast(0.0)
        val bottom = abs(values.min().coerceAtMost(0.0))
        val span = (top + bottom).takeIf { it > 1e-6 } ?: 1.0
        val zero = (size.height * (top / span)).toFloat().coerceIn(1.dp.toPx(), size.height - 1.dp.toPx())
        val slot = size.width / values.size
        val w = (slot * 0.68f).coerceAtMost(18.dp.toPx())
        val r = CornerRadius(2.dp.toPx())
        val hasSelection = selected in values.indices
        values.forEachIndexed { i, v ->
            // Even a tiny change gets a visible sliver, so a quiet stretch does not look like missing data.
            val len = ((abs(v) / span) * size.height).toFloat().coerceAtLeast(if (abs(v) > 0.5) 2.dp.toPx() else 0f)
            val left = slot * i + (slot - w) / 2
            val alpha = if (hasSelection && i != selected) 0.35f else 1f
            if (v >= 0) drawRoundRect(up.copy(alpha = alpha), Offset(left, zero - len), Size(w, len), r)
            else drawRoundRect(down.copy(alpha = alpha), Offset(left, zero), Size(w, len), r)
        }
        drawLine(axis, Offset(0f, zero), Offset(size.width, zero), 1.dp.toPx())
    }
}
