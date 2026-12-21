package app.kosh.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.kosh.data.AccountType
import app.kosh.data.AppData
import app.kosh.data.Cadence
import app.kosh.data.Recurring
import app.kosh.data.RecurringSchedule
import app.kosh.data.Reminders
import app.kosh.data.Repo
import app.kosh.data.TxnType
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

private val WEEKDAYS = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

private fun ordinal(n: Int): String = "$n" + when {
    n % 100 in 11..13 -> "th"
    n % 10 == 1 -> "st"
    n % 10 == 2 -> "nd"
    n % 10 == 3 -> "rd"
    else -> "th"
}

private fun scheduleLabel(r: Recurring): String = when (r.cadence) {
    Cadence.WEEKLY -> "Every ${DayOfWeek.of(r.dayOfMonth.coerceIn(1, 7)).getDisplayName(TextStyle.FULL, Locale.ENGLISH)}"
    Cadence.MONTHLY -> "Every month on the ${ordinal(r.dayOfMonth)}"
    Cadence.QUARTERLY -> "Every quarter on the ${ordinal(r.dayOfMonth)}"
    Cadence.YEARLY -> "Every year on the ${ordinal(r.dayOfMonth)}"
}

/** Everything that repeats on a schedule: rent, SIPs, EMIs, subscriptions, insurance, salary. */
@Composable
fun RecurringScreen(data: AppData, onBack: () -> Unit, run: (suspend Repo.() -> Unit) -> Unit) {
    var editing by remember { mutableStateOf<Recurring?>(null) }
    var adding by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(K.bg)) {
        TopBar("Recurring", onBack) { TextButton(onClick = { adding = true }) { Text("+ New") } }
        LazyColumn(
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.navigationBarsPadding(),
        ) {
            item {
                Text(
                    "Kosh adds each payment on schedule, notifies you 1 day before, and warns you if the linked account or card doesn't have enough balance or credit limit.",
                    color = K.dim, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                )
            }
            if (data.recurring.isEmpty()) item {
                Panel { EmptyNote("Nothing repeats yet. Tap + New, or tick \"Repeat every month\" when adding a transaction.") }
            }
            items(data.recurring, key = { it.id }) { r ->
                val today = remember { LocalDate.now() }
                val shortfall = remember(data, r, today) {
                    if (r.paused || r.type == TxnType.INCOME) null
                    else Reminders.recurringShortfall(data, r, RecurringSchedule.nextDue(r, today), today)
                }
                Panel(
                    modifier = Modifier.alpha(if (r.paused) 0.55f else 1f),
                    onClick = { editing = r },
                    padding = 14.dp,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        EmojiBadge(data.emoji(r.category), 38.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(r.note.ifBlank { r.category }, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val account = (r.accountId ?: r.toAccountId)?.let { data.accountMap[it]?.name }
                            Text(
                                listOfNotNull(
                                    if (r.paused) "Paused" else scheduleLabel(r),
                                    account,
                                ).joinToString(" · "),
                                color = if (r.paused) K.warn else K.dim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            if (shortfall != null) {
                                val kindWord = if (shortfall.isCreditCard) "limit" else "balance"
                                Text(
                                    "⚠️ Low $kindWord in ${shortfall.account.name} · short by ${moneyUi(shortfall.shortBy)}",
                                    color = K.neg,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Text(
                            (if (r.type == TxnType.INCOME) "+" else if (r.type == TxnType.EXPENSE) "−" else "") + moneyUi(r.amount),
                            style = MaterialTheme.typography.bodyLarge.merge(MoneyStyle), color = if (r.type == TxnType.INCOME) K.pos else K.text,
                        )
                    }
                }
            }
        }
    }
    if (adding || editing != null) RecurringSheet(editing, data, { adding = false; editing = null }, run)
}

@Composable
private fun RecurringSheet(r: Recurring?, data: AppData, close: () -> Unit, run: (suspend Repo.() -> Unit) -> Unit) {
    var type by remember { mutableStateOf(r?.type ?: TxnType.EXPENSE) }
    var cadence by remember { mutableStateOf(r?.cadence ?: Cadence.MONTHLY) }
    var paused by remember { mutableStateOf(r?.paused ?: false) }
    var amount by remember { mutableStateOf(r?.amount?.editable() ?: "") }
    var note by remember { mutableStateOf(r?.note ?: "") }
    var category by remember { mutableStateOf(r?.category) }
    var accountId by remember { mutableStateOf(r?.accountId ?: data.accounts.firstOrNull()?.id) }
    var day by remember { mutableStateOf(r?.dayOfMonth?.toString() ?: if (cadence == Cadence.WEEKLY) LocalDate.now().dayOfWeek.value.toString() else "") }
    var weekday by remember { mutableIntStateOf((r?.dayOfMonth ?: LocalDate.now().dayOfWeek.value).coerceIn(1, 7)) }
    // Transfers (to an account, a person, an investment or a loan) are set up from the transaction screen; here only their schedule and note change.
    val transfer = r?.type == TxnType.TRANSFER
    val options = if (type == TxnType.INCOME) data.incomeCategories else data.expenseCategories
    val chosen = category?.takeIf { c -> transfer || options.any { it.name == c } }
    val dayNumber = if (cadence == Cadence.WEEKLY) weekday else day.toIntOrNull()?.takeIf { it in 1..31 }

    Sheet(
        title = if (r == null) "New recurring transaction" else "Edit ${r.note.ifBlank { r.category }}",
        onDismiss = close,
        headerAction = if (r != null) {
            { DangerText("Delete", { run { dao.delete(r) }; close() }) }
        } else null,
        footer = {
            PrimaryButton("Save", enabled = (amount.toDoubleOrNull() ?: 0.0) > 0 && dayNumber != null && chosen != null, onClick = {
                val today = LocalDate.now()
                val saved = if (r != null) r.copy(
                    amount = amount.toDouble(), note = note.trim(), dayOfMonth = dayNumber!!,
                    cadence = cadence, paused = paused,
                    type = if (transfer) r.type else type, category = chosen!!, accountId = accountId,
                ) else Recurring(
                    amount = amount.toDouble(), type = type, accountId = accountId, category = chosen!!, note = note.trim(),
                    dayOfMonth = dayNumber!!, cadence = cadence, paused = paused,
                    lastPosted = RecurringSchedule.initialAnchor(cadence, dayNumber, today),
                )
                run { dao.put(saved); postRecurring() }
                close()
            })
        },
    ) {
        if (!transfer) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Spent", type == TxnType.EXPENSE, { type = TxnType.EXPENSE })
            Chip("Received", type == TxnType.INCOME, { type = TxnType.INCOME })
        }
        Label("Repeats")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Cadence.entries.forEach { c -> Chip(c.label, cadence == c, { cadence = c }) }
        }
        Field("Amount", amount, { amount = it }, number = true, prefix = LocalCurrency.current.symbol)
        Field(if (type == TxnType.INCOME) "From (for example: Salary)" else "For (for example: House rent)", note, { note = it })
        if (cadence == Cadence.WEEKLY) {
            Label("Day of the week")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                WEEKDAYS.forEachIndexed { idx, label -> Chip(label, weekday == idx + 1, { weekday = idx + 1 }) }
            }
        } else {
            Field("Day of the month (1–31)", day, { v -> day = v.filter(Char::isDigit).take(2) }, number = true)
        }
        if (r != null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Pause recurring", style = MaterialTheme.typography.titleSmall)
                    Text("Skip future entries without deleting this rule", color = K.dim, style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = paused, onCheckedChange = { paused = it })
            }
        }
        if (!transfer) {
            Label("Category")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                options.forEach { c -> Chip("${c.emoji} ${c.name}", chosen == c.name, { category = c.name }) }
            }
        }
        if (data.accounts.isNotEmpty()) {
            Label(if (type == TxnType.INCOME) "Credit to account" else "Debit from account / card")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                data.accounts.forEach { a -> Chip(a.name, accountId == a.id, { accountId = if (accountId == a.id) null else a.id }) }
            }
            val pickedAcc = accountId?.let { data.accountMap[it] }
            if (pickedAcc != null && type != TxnType.INCOME) {
                val hint = if (pickedAcc.type == AccountType.CREDIT_CARD) {
                    val limit = pickedAcc.creditLimit?.takeIf { it > 0 }
                    if (limit != null) {
                        val avail = (limit - (-data.balance(pickedAcc)).coerceAtLeast(0.0)).coerceAtLeast(0.0)
                        "Available credit limit: ${moneyUi(avail)} · Kosh will warn you 1 day before if limit is short."
                    } else {
                        "Set a credit limit on ${pickedAcc.name} to enable low-limit warnings."
                    }
                } else {
                    "Current balance: ${moneyUi(data.balance(pickedAcc))} · Kosh will warn you 1 day before if balance is short."
                }
                Text(hint, color = K.dim, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
