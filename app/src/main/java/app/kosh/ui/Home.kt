package app.kosh.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.input.KeyboardType
import app.kosh.data.TxnType
import app.kosh.data.AppData
import app.kosh.data.Reminders
import app.kosh.data.Txn
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs

@Composable
fun HomeScreen(
    data: AppData,
    pad: PaddingValues,
    smsOn: Boolean,
    onEnableSms: () -> Unit,
    discreet: Boolean,
    onToggleDiscreet: () -> Unit,
    onReview: () -> Unit,
    onSettings: () -> Unit,
    onVault: () -> Unit = {},
    onSeeAll: () -> Unit,
    onInsights: () -> Unit,
    onBudgets: () -> Unit,
    onNetWorth: () -> Unit,
    onQuickAdd: (Double, String) -> Unit,
    onTxn: (Txn) -> Unit,
    onCurrency: () -> Unit = {},
    listState: LazyListState = rememberLazyListState(),
) {
    val month = YearMonth.now()
    val monthName = month.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(
            start = 20.dp, end = 20.dp,
            top = pad.calculateTopPadding() + 10.dp, bottom = pad.calculateBottomPadding() + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    val hour = LocalTime.now().hour
                    Text(
                        when { hour < 12 -> "Good morning"; hour < 17 -> "Good afternoon"; else -> "Good evening" },
                        color = K.dim, style = MaterialTheme.typography.bodyMedium,
                    )
                    Text("Your money", style = MaterialTheme.typography.headlineSmall)
                }
                val cur = LocalCurrency.current
                Box(
                    Modifier
                        .clip(CircleShape)
                        .background(K.surfaceHi)
                        .border(1.dp, K.line, CircleShape)
                        .clickable(onClick = onCurrency)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "${cur.symbol} ${cur.code} ▾",
                        color = K.text,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                IconButton(onClick = onVault) { Icon(Icons.Rounded.Lock, "Secure Vault", tint = K.dim) }
                IconButton(onClick = onToggleDiscreet) {
                    Icon(
                        if (discreet) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        if (discreet) "Show amounts" else "Hide amounts",
                        tint = if (discreet) K.accent else K.dim,
                    )
                }
                IconButton(onClick = onSettings) { Icon(Icons.Rounded.Settings, "Settings", tint = K.dim) }
            }
        }

        item { NetWorthHero(data, onNetWorth) }

        if (data.toReview.isNotEmpty() || data.missed.isNotEmpty()) item {
            Panel(onClick = onReview, color = K.accent.copy(alpha = if (K.isDark) 0.12f else 0.08f), padding = 16.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(40.dp).clip(CircleShape).background(K.accent), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.AutoAwesome, null, tint = K.onAccent, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        val n = data.toReview.size
                        val m = data.missed.size
                        Text(
                            if (n > 0) "$n captured ${if (n == 1) "transaction" else "transactions"} to review"
                            else "$m ${if (m == 1) "alert" else "alerts"} Kosh couldn't read",
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            if (n > 0 && m > 0) "Plus $m ${if (m == 1) "alert" else "alerts"} it couldn't read"
                            else if (n > 0) "Picked up from your bank alerts" else "Add the real ones by hand",
                            color = K.dim, style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = K.dim)
                }
            }
        }

        item { QuickAdd(data, onQuickAdd) }

        if (!smsOn) item {
            Panel {
                Text("Track spending automatically", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Let Kosh read your bank SMS alerts and it will log every debit and credit for you. Messages are read on this phone only and never leave it.",
                    color = K.dim, style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(14.dp))
                Button(onClick = onEnableSms, shape = RoundedCornerShape(16.dp)) { Text("Turn on") }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                val spent = data.spent(month)
                val earned = data.earned(month)
                Panel(Modifier.weight(1f), padding = 16.dp) {
                    Label("Spent · ${monthName.take(3)}")
                    Spacer(Modifier.height(6.dp))
                    AnimatedMoney(spent, style = MaterialTheme.typography.titleLarge.merge(MoneyStyle))
                    val last = data.spent(month.minusMonths(1))
                    Text(
                        if (last > 0) "${moneyUi(last)} last month" else "this month so far",
                        color = K.dim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Panel(Modifier.weight(1f), padding = 16.dp) {
                    Label("Income · ${monthName.take(3)}")
                    Spacer(Modifier.height(6.dp))
                    AnimatedMoney(earned, style = MaterialTheme.typography.titleLarge.merge(MoneyStyle), color = K.pos)
                    val saved = earned - spent
                    Text(
                        if (earned > 0) "${moneyUi(abs(saved))} ${if (saved >= 0) "saved" else "overspent"}" else "nothing recorded yet",
                        color = K.dim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        val overall = app.kosh.data.Forecast.overall(data)
        if (overall != null) item { LeftToSpend(overall, onBudgets) }

        val soon = Reminders.budgets(data, money = ::money) + Reminders.upcoming(data, withinDays = 14, money = ::money)
        if (soon.isNotEmpty()) item {
            Panel {
                Label("Coming up")
                soon.take(5).forEach { r ->
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(r.emoji)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                r.title,
                                color = if (r.urgent) K.neg else K.text,
                                fontWeight = if (r.urgent) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(r.detail, color = K.dim, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            when {
                                r.key.startsWith("budget:") -> "now"
                                r.daysLeft == 0 -> "today"
                                r.daysLeft == 1 -> "tomorrow"
                                else -> "in ${r.daysLeft} days"
                            },
                            color = if (r.daysLeft <= 1) K.neg else K.dim, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }

        val top = data.byCategory(month).take(4)
        if (top.isNotEmpty()) item {
            Panel(onClick = onInsights) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label("Where it went · $monthName", Modifier.weight(1f))
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = K.dim, modifier = Modifier.size(18.dp))
                }
                val max = top.first().second
                top.forEachIndexed { i, (name, amount) ->
                    Spacer(Modifier.height(14.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(data.emoji(name))
                        Spacer(Modifier.width(8.dp))
                        Text(name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(moneyUi(amount), style = MoneyStyle)
                    }
                    Spacer(Modifier.height(7.dp))
                    Meter((amount / max).toFloat(), K.chart(i))
                }
            }
        }

        item { SectionHeader("Recent", if (data.txns.isNotEmpty()) "See all" else null, onSeeAll) }
        item {
            if (data.txns.isEmpty()) {
                Panel { EmptyNote("Nothing here yet. Tap + to add your first transaction, or turn on automatic tracking above.") }
            } else {
                Panel(padding = 0.dp) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                        val recent = data.txns.take(6)
                        recent.forEachIndexed { i, t ->
                            TxnRow(t, data, { onTxn(t) })
                            if (i < recent.lastIndex) Divider()
                        }
                    }
                }
            }
        }
    }
}

/** Type an amount, tap what it was for, done: an expense on today's date from the account used last. */
@Composable
private fun QuickAdd(data: AppData, onAdd: (Double, String) -> Unit) {
    var amount by remember { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val haptic = LocalHapticFeedback.current
    // The categories used most lately come first, then the rest.
    val categories = remember(data.txns, data.categories) {
        val known = data.expenseCategories.map { it.name }
        val recent = data.txns.asSequence().filter { it.type == TxnType.EXPENSE && it.category in known }.take(150)
            .groupingBy { it.category }.eachCount().entries.sortedByDescending { it.value }.map { it.key }
        (recent + known).distinct().take(8)
    }
    if (categories.isEmpty()) return
    val value = amount.toDoubleOrNull()?.takeIf { it > 0 }
    Panel(padding = 0.dp) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(34.dp).clip(CircleShape).background(K.surfaceHi),
                contentAlignment = Alignment.Center,
            ) {
                Text(LocalCurrency.current.symbol, color = if (value != null) K.accent else K.dim, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(12.dp))
            Box(Modifier.weight(1f)) {
                if (amount.isEmpty()) Text("Quick add expense…", color = K.dim, style = MaterialTheme.typography.bodyLarge)
                BasicTextField(
                    amount, { v -> amount = cleanDecimal(v, maxLen = 10, maxDecimals = 2) }, singleLine = true,
                    textStyle = MaterialTheme.typography.titleLarge.merge(MoneyStyle).copy(color = K.text), cursorBrush = SolidColor(K.accent),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth(),
                )
            }
            if (amount.isNotEmpty()) {
                IconButton(
                    onClick = { amount = ""; focus.clearFocus() },
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(Icons.Rounded.Close, "Clear", tint = K.dim, modifier = Modifier.size(18.dp))
                }
            }
        }
        AnimatedVisibility(
            visible = value != null,
            enter = expandVertically(tween(220)) + fadeIn(tween(180)),
            exit = shrinkVertically(tween(180)) + fadeOut(tween(140)),
        ) {
            Column {
                Divider()
                Spacer(Modifier.height(10.dp))
                Text(
                    "Tap a category to save",
                    color = K.dim, style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                Spacer(Modifier.height(8.dp))
                LazyRow(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(categories) { c ->
                        Chip("${data.emoji(c)} $c", false, {
                            val amt = value ?: return@Chip
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onAdd(amt, c)
                            amount = ""
                            focus.clearFocus()
                        })
                    }
                }
            }
        }
    }
}

@Composable
private fun NetWorthHero(data: AppData, onClick: () -> Unit) {
    val shape = RoundedCornerShape(28.dp)
    val glow = K.accent.copy(alpha = if (K.isDark) 0.22f else 0.14f)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(K.surface)
            .background(Brush.linearGradient(listOf(glow, K.surface.copy(alpha = 0f))))
            .border(1.dp, K.line, shape)
            .clickable(onClick = onClick)
            .padding(22.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Label("Net worth", Modifier.weight(1f))
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "Net worth history", tint = K.dim, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.height(6.dp))
        AnimatedMoney(data.netWorth, style = MaterialTheme.typography.displaySmall)

        val cutoff = LocalDate.now().minusDays(30).toString()
        val window = data.history.filter { it.day >= cutoff }
        if (window.size >= 2) {
            val from = window.first().value
            val delta = data.netWorth - from
            val up = delta >= 0
            Spacer(Modifier.height(4.dp))
            Text(
                "${if (up) "▲" else "▼"} ${moneyUi(abs(delta))}" + (changePct(from, data.netWorth)?.let { " ($it)" } ?: "") + " in 30 days",
                color = if (up) K.pos else K.neg, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(14.dp))
            // The line's scale runs from the period's low to its high, so a small change still shows as a clear slope.
            LineChart(window.map { it.value }, if (up) K.pos else K.neg, Modifier.fillMaxWidth().height(84.dp))
        } else {
            Spacer(Modifier.height(4.dp))
            Text("Your trend line will appear as the days go by", color = K.dim, style = MaterialTheme.typography.bodySmall)
        }

        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Label("You own")
                FittedText(moneyUi(data.assets), style = MaterialTheme.typography.titleMedium.merge(MoneyStyle))
            }
            Column(Modifier.weight(1f)) {
                Label("You owe")
                FittedText(moneyUi(data.liabilities), style = MaterialTheme.typography.titleMedium.merge(MoneyStyle))
            }
        }
    }
}

/** The month's spending limit at a glance: what is left, what that means per day, and whether it will last. */
@Composable
private fun LeftToSpend(b: app.kosh.data.BudgetLine, onOpen: () -> Unit) {
    val color = when (b.status) {
        app.kosh.data.BudgetStatus.OVER, app.kosh.data.BudgetStatus.LIKELY_OVER -> K.neg
        app.kosh.data.BudgetStatus.WATCH -> K.chart(2)
        app.kosh.data.BudgetStatus.ON_TRACK -> K.pos
    }
    Panel(onClick = onOpen) {
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Label("Left to spend this month")
                Spacer(Modifier.height(6.dp))
                FittedText(
                    if (b.spent >= b.budget) "−" + moneyUi(Math.rint(b.spent - b.budget)) else moneyUi(Math.rint(b.remaining)),
                    style = MaterialTheme.typography.headlineSmall.merge(MoneyStyle), color = if (b.spent >= b.budget) K.neg else K.text,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    if (b.spent >= b.budget) "over budget" else moneyUi(Math.rint(b.perDay)) + " a day",
                    fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium.merge(MoneyStyle), color = color,
                )
                Text("${b.daysLeft} ${if (b.daysLeft == 1) "day" else "days"} to go", color = K.dim, style = MaterialTheme.typography.bodySmall)
            }
        }
        Spacer(Modifier.height(10.dp))
        Meter((b.spent / b.budget).toFloat(), color, height = 8.dp)
        Spacer(Modifier.height(6.dp))
        Text(
            when (b.status) {
                app.kosh.data.BudgetStatus.OVER -> "${moneyUi(Math.rint(b.spent))} spent of ${moneyUi(Math.rint(b.budget))}"
                app.kosh.data.BudgetStatus.LIKELY_OVER -> "Heading for ${moneyUi(Math.rint(b.projected))}" + (b.runsOut?.let { ", runs out around ${budgetDay(it)}" } ?: "")
                else -> "${moneyUi(Math.rint(b.spent))} of ${moneyUi(Math.rint(b.budget))} used · on course for ${moneyUi(Math.rint(b.projected))}"
            },
            color = if (b.status == app.kosh.data.BudgetStatus.LIKELY_OVER) K.neg else K.dim, style = MaterialTheme.typography.bodySmall,
        )
    }
}
