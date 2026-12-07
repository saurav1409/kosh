package app.kosh.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.kosh.data.Account
import app.kosh.data.AccountType
import app.kosh.data.AppData
import app.kosh.data.Holding
import app.kosh.data.HoldingKind
import app.kosh.data.Person
import app.kosh.data.Repo
import kotlin.math.abs
import kotlin.math.roundToInt

private sealed interface Editing {
    data class Acc(val a: Account?, val card: Boolean) : Editing
    data class Hold(val h: Holding?, val loan: Boolean) : Editing
    data class Per(val p: Person?) : Editing
}

@Composable
fun WealthScreen(
    data: AppData, pad: PaddingValues,
    discreet: Boolean,
    onToggleDiscreet: () -> Unit,
    onAccount: (Long) -> Unit, onInvestments: () -> Unit,
    /** Opens one person's balance and their history of lending and borrowing. */
    onPerson: (Long) -> Unit,
    /** Opens the transaction form set to lending or borrowing, with a new person. */
    onLend: () -> Unit,
    run: (suspend Repo.() -> Unit) -> Unit,
    listState: LazyListState = rememberLazyListState(),
) {
    var editing by remember { mutableStateOf<Editing?>(null) }

    val banks = data.accounts.filter { it.type != AccountType.CREDIT_CARD }
    val cards = data.accounts.filter { it.type == AccountType.CREDIT_CARD }
    val assets = data.holdings.filter { !it.kind.liability }
    val loans = data.holdings.filter { it.kind.liability }

    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(
            start = 20.dp, end = 20.dp,
            top = pad.calculateTopPadding() + 10.dp, bottom = pad.calculateBottomPadding() + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Wealth", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                IconButton(onClick = onToggleDiscreet) {
                    Icon(
                        if (discreet) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        if (discreet) "Show amounts" else "Hide amounts",
                        tint = if (discreet) K.accent else K.dim,
                    )
                }
            }
        }

        item {
            Panel {
                Label("Net worth")
                Spacer(Modifier.height(4.dp))
                AnimatedMoney(data.netWorth, style = MaterialTheme.typography.displaySmall)
                Spacer(Modifier.height(16.dp))
                val total = data.assets + data.liabilities
                Row(Modifier.fillMaxWidth().height(10.dp).clip(CircleShape).background(K.surfaceHi)) {
                    if (total > 0) {
                        if (data.assets > 0) Box(Modifier.weight((data.assets / total).toFloat()).fillMaxHeight().background(K.pos))
                        if (data.liabilities > 0) Box(Modifier.weight((data.liabilities / total).toFloat()).fillMaxHeight().background(K.neg))
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Label("You own", color = K.pos)
                        FittedText(moneyUi(data.assets), style = MaterialTheme.typography.titleMedium.merge(MoneyStyle))
                    }
                    Column(Modifier.weight(1f)) {
                        Label("You owe", color = K.neg)
                        FittedText(moneyUi(data.liabilities), style = MaterialTheme.typography.titleMedium.merge(MoneyStyle))
                    }
                }
            }
        }

        // What the assets are made of.
        val mix = buildList {
            val cash = banks.sumOf { data.balance(it).coerceAtLeast(0.0) }
            if (cash > 0) add("Cash & bank" to cash)
            assets.groupBy { it.kind }.forEach { (k, v) -> v.sumOf { it.currentValue }.takeIf { it > 0 }?.let { add(k.label to it) } }
            val lent = data.people.sumOf { it.amount.coerceAtLeast(0.0) }
            if (lent > 0) add("Lent out" to lent)
        }.sortedByDescending { it.second }
        if (mix.size >= 2) item {
            var pickedMix by remember(mix) { mutableIntStateOf(-1) }
            Panel {
                val active = mix.getOrNull(pickedMix)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label("What you own", Modifier.weight(1f))
                    if (active != null) {
                        Text(
                            "${active.first} · ${moneyUi(Math.rint(active.second))}",
                            color = K.chart(pickedMix), style = MaterialTheme.typography.bodySmall.merge(MoneyStyle),
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Donut(
                        mix.map { it.second }, mix.indices.map { K.chart(it) }, K.surfaceHi,
                        Modifier.size(120.dp), thickness = 16.dp,
                        selected = pickedMix, onSelect = { pickedMix = it },
                    ) {
                        if (active != null) {
                            Text(moneyShortUi(active.second), style = MaterialTheme.typography.labelMedium.merge(MoneyStyle))
                        }
                    }
                    Spacer(Modifier.width(18.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        val sum = mix.sumOf { it.second }
                        mix.forEachIndexed { i, (name, v) ->
                            val on = i == pickedMix
                            Row(
                                Modifier.clickable { pickedMix = if (on) -1 else i },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.size(9.dp).clip(CircleShape).background(K.chart(i)))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    name, Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (on) K.text else if (pickedMix != -1) K.dim else K.text,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "${(v / sum * 100).roundToInt()}%",
                                    color = if (on) K.chart(i) else K.dim,
                                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    }
                }
            }
        }

        item { SectionHeader("Cash & bank", "+ Add") { editing = Editing.Acc(null, card = false) } }
        item {
            Group(banks.isEmpty(), "Add your bank accounts, wallets and cash. Accounts are also created automatically from bank alerts.") {
                banks.forEachIndexed { i, a ->
                    val emoji = when (a.type) { AccountType.CASH -> "💵"; AccountType.WALLET -> "👛"; else -> "🏦" }
                    WealthRow(emoji, a.name, listOfNotNull(a.type.label, a.last4?.let { "••$it" }).joinToString(" · "), moneyUi(data.balance(a)), last = i == banks.lastIndex) {
                        onAccount(a.id)
                    }
                }
            }
        }

        item { SectionHeader("Credit cards", "+ Add") { editing = Editing.Acc(null, card = true) } }
        item {
            Group(cards.isEmpty(), "Card spends count as expenses; what you owe on the card is subtracted from your net worth.") {
                cards.forEachIndexed { i, a ->
                    val due = -data.balance(a)
                    val used = a.creditLimit?.let { (due.coerceAtLeast(0.0) / it * 100).roundToInt() }
                    WealthRow(
                        "💳", a.name,
                        listOfNotNull(a.last4?.let { "••$it" }, used?.let { "$it% of limit used" }).joinToString(" · ").ifEmpty { "Credit card" },
                        if (due >= 0) moneyUi(due) else "+" + moneyUi(-due),
                        note = if (due > 0) "due" else null, valueColor = if (due > 0) K.neg else K.text, last = i == cards.lastIndex,
                        subColor = if (used != null && used >= 80) K.neg else K.dim,
                    ) { onAccount(a.id) }
                }
            }
        }

        item { SectionHeader("Investments & assets", if (assets.isEmpty()) "+ Add" else "See all", onInvestments) }
        item {
            // One line per type here; the Investments screen has every instrument and its details.
            val types = assets.groupBy { it.kind }.toList().sortedByDescending { (_, l) -> l.sumOf { it.currentValue } }
            Group(assets.isEmpty(), "Fixed deposits, stocks, mutual funds, gold, EPF, property — anything you own.") {
                types.forEachIndexed { i, (kind, list) ->
                    val value = list.sumOf { it.currentValue }
                    val put = list.sumOf { it.invested }
                    val gain = list.sumOf { if (it.invested > 0) it.currentValue - it.invested else 0.0 }
                    val pct = if (put > 0) gain / put * 100 else 0.0
                    WealthRow(
                        kind.emoji, kind.label, "${list.size} ${if (list.size == 1) "holding" else "holdings"}", moneyUi(value),
                        note = if (put > 0 && abs(gain) >= 1) "${if (gain >= 0) "+" else "−"}${String.format("%.1f", abs(pct))}%" else null,
                        noteColor = if (gain >= 0) K.pos else K.neg, last = i == types.lastIndex, onClick = onInvestments,
                    )
                }
            }
        }

        item { SectionHeader("Loans", "+ Add") { editing = Editing.Hold(null, loan = true) } }
        item {
            Group(loans.isEmpty(), "Home, car, education or personal loans you are repaying.") {
                loans.forEachIndexed { i, h ->
                    val sub = listOfNotNull(
                        h.institution, h.rate?.let { "${it.editable()}%" }, h.monthly?.let { "EMI ${moneyUi(it)}" },
                        if (h.invested > 0) "of ${moneyUi(h.invested)}" else null,
                    ).joinToString(" · ").ifEmpty { "Loan" }
                    WealthRow(h.kind.emoji, h.name, sub, moneyUi(h.currentValue), valueColor = K.neg, last = i == loans.lastIndex) {
                        editing = Editing.Hold(h, loan = true)
                    }
                }
            }
        }

        // Recorded as a transaction, so the money leaves (or reaches) one of your accounts.
        item { SectionHeader("Lent & borrowed", "+ Add", onLend) }
        item {
            Group(data.people.isEmpty(), "Money friends and family owe you, or that you owe them.") {
                data.people.forEachIndexed { i, p ->
                    WealthRow(
                        "🤝", p.name, if (p.amount >= 0) "owes you" else "you owe", moneyUi(abs(p.amount)),
                        valueColor = if (p.amount >= 0) K.pos else K.neg, last = i == data.people.lastIndex,
                    ) { onPerson(p.id) }
                }
            }
        }
    }

    when (val e = editing) {
        is Editing.Acc -> AccountSheet(e.a, e.card, data, { editing = null }, run)
        is Editing.Hold -> HoldingSheet(e.h, e.loan, { editing = null }, run, linked = e.h?.let { data.holdingDelta(it.id) } ?: 0.0)
        is Editing.Per -> PersonSheet(e.p, e.p?.let { data.personDelta(it.id) } ?: 0.0, { editing = null }, run)
        null -> {}
    }
}

@Composable
private fun Group(empty: Boolean, hint: String, content: @Composable ColumnScope.() -> Unit) {
    Panel(padding = 0.dp) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            if (empty) EmptyNote(hint) else content()
        }
    }
}

@Composable
private fun WealthRow(
    emoji: String, title: String, sub: String, value: String,
    note: String? = null, valueColor: Color = K.text, noteColor: Color = K.dim, last: Boolean = false, subColor: Color = K.dim,
    onClick: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        EmojiBadge(emoji)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, color = subColor, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(10.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(value, style = MaterialTheme.typography.bodyLarge.merge(MoneyStyle), color = valueColor)
            if (note != null) Text(note, color = noteColor, style = MaterialTheme.typography.bodySmall)
        }
    }
    if (!last) Divider()
}

@Composable
internal fun AccountSheet(a: Account?, card: Boolean, data: AppData, close: () -> Unit, run: (suspend Repo.() -> Unit) -> Unit) {
    var name by remember { mutableStateOf(a?.name ?: "") }
    var type by remember { mutableStateOf(a?.type ?: if (card) AccountType.CREDIT_CARD else AccountType.BANK) }
    var last4 by remember { mutableStateOf(a?.last4 ?: "") }
    var statementDay by remember { mutableStateOf(a?.statementDay?.toString() ?: "") }
    var limit by remember { mutableStateOf(a?.creditLimit?.editable() ?: "") }
    var dueDay by remember { mutableStateOf(a?.dueDay?.toString() ?: "") }
    val current = a?.let { data.balance(it) } ?: 0.0
    // For cards the user thinks in "what I owe", which is the balance with the sign flipped.
    var amount by remember { mutableStateOf((if (card) -current else current).let { if (it < 0) "" else it.editable() }) }

    Sheet(if (a == null) (if (card) "New credit card" else "New account") else "Edit ${a.name}", close) {
        Field("Name", name, { name = it })
        if (!card) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(AccountType.BANK, AccountType.CASH, AccountType.WALLET).forEach { t -> Chip(t.label, type == t, { type = t }) }
        }
        Field(if (card) "Amount you owe right now" else "Balance right now", amount, { amount = it }, number = true, prefix = LocalCurrency.current.symbol)
        if (type != AccountType.CASH) {
            Field("Last 4 digits (matches bank alerts to this ${if (card) "card" else "account"})", last4, { last4 = it.filter(Char::isDigit).take(4) }, number = true)
        }
        if (card) {
            Field("Credit limit (optional)", limit, { limit = it }, number = true, prefix = LocalCurrency.current.symbol)
            Field("Statement date (day of month, 1–31)", statementDay, { v -> statementDay = v.filter(Char::isDigit).take(2) }, number = true)
            Text(
                "The day your card's statement is generated. Its billing cycle runs from the day after, to this day next month.",
                color = K.dim, style = MaterialTheme.typography.bodySmall,
            )
        }
        if (card) Field("Payment due date (day of month, optional)", dueDay, { v -> dueDay = v.filter(Char::isDigit).take(2) }, number = true)
        val day = statementDay.toIntOrNull()
        // A new card must say when its cycle ends; older cards without one can still be saved.
        val dayOk = !card || (day != null && day in 1..31) || (a != null && statementDay.isBlank())
        PrimaryButton("Save", enabled = name.isNotBlank() && dayOk, onClick = {
            val entered = amount.toDoubleOrNull()
            val target = if (entered == null) current else if (card) -entered else entered
            // Balance = opening balance + transactions, so shift the opening balance to hit the target.
            val opening = (a?.openingBalance ?: 0.0) + (target - current)
            val saved = (a ?: Account(name = "", type = type)).copy(
                name = name.trim(), type = type, openingBalance = opening, last4 = last4.ifBlank { null },
                statementDay = if (card) day else null,
                creditLimit = if (card) limit.toDoubleOrNull()?.takeIf { it > 0 } else null,
                dueDay = if (card) dueDay.toIntOrNull()?.takeIf { it in 1..31 } else null,
            )
            run { dao.put(saved) }
            close()
        })
        if (a != null) DangerText("Delete (its transactions are kept)", { run { deleteAccount(a) }; close() }, Modifier.align(Alignment.CenterHorizontally))
    }
}

@Composable
/**
 * Renames a person and sets their starting balance: what was owed before anything was recorded here.
 * Money that actually changes hands is entered as a transaction instead, so it moves an account's balance
 * too. [linked] is no longer used for the stored amount, which is exactly the starting balance.
 */
internal fun PersonSheet(p: Person?, linked: Double, close: () -> Unit, run: (suspend Repo.() -> Unit) -> Unit) {
    // The starting balance is what is stored; transactions are added on top when shown.
    val start = p?.let { it.amount - linked } ?: 0.0
    var name by remember { mutableStateOf(p?.name ?: "") }
    var theyOwe by remember { mutableStateOf(start >= 0) }
    var amount by remember { mutableStateOf(abs(start).editable()) }

    Sheet(if (p == null) "New person" else "Edit ${p.name}", close) {
        Field("Person", name, { name = it })
        Label("Starting balance (optional)")
        Text(
            "Only for money owed from before you started recording it here. It doesn't change any account. " +
                "For money you give or get now, use \"I gave money\" / \"I got money\" so the account is updated too.",
            color = K.dim, style = MaterialTheme.typography.bodySmall,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("They owed me", theyOwe, { theyOwe = true })
            Chip("I owed them", !theyOwe, { theyOwe = false })
        }
        Field("Amount", amount, { amount = it }, number = true, prefix = LocalCurrency.current.symbol)
        PrimaryButton("Save", enabled = name.isNotBlank(), onClick = {
            val v = amount.toDoubleOrNull() ?: 0.0
            val saved = (p ?: Person(name = "", amount = 0.0)).copy(name = name.trim(), amount = if (theyOwe) v else -v)
            run { dao.put(saved) }
            close()
        })
        if (p != null) DangerText("Settled — remove", { run { dao.delete(p) }; close() }, Modifier.align(Alignment.CenterHorizontally))
    }
}
