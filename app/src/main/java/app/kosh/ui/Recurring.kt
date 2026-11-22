package app.kosh.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.kosh.data.AppData
import app.kosh.data.Recurring
import app.kosh.data.Repo
import app.kosh.data.TxnType
import java.time.YearMonth

private fun ordinal(n: Int): String = "$n" + when {
    n % 100 in 11..13 -> "th"
    n % 10 == 1 -> "st"
    n % 10 == 2 -> "nd"
    n % 10 == 3 -> "rd"
    else -> "th"
}

/** Everything that repeats each month: rent, SIPs, subscriptions, salary. */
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
                    "Kosh adds each of these on its day every month. If your bank's alert for the same payment arrives too, it is matched to the entry rather than counted twice.",
                    color = K.dim, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                )
            }
            if (data.recurring.isEmpty()) item {
                Panel { EmptyNote("Nothing repeats yet. Tap + New, or tick \"Repeat every month\" when adding a transaction.") }
            }
            items(data.recurring, key = { it.id }) { r ->
                Panel(onClick = { editing = r }, padding = 14.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        EmojiBadge(data.emoji(r.category), 38.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(r.note.ifBlank { r.category }, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val account = (r.accountId ?: r.toAccountId)?.let { data.accountMap[it]?.name }
                            Text(
                                listOfNotNull("Every month on the ${ordinal(r.dayOfMonth)}", account).joinToString(" · "),
                                color = K.dim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            (if (r.type == TxnType.INCOME) "+" else if (r.type == TxnType.EXPENSE) "−" else "") + money(r.amount),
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
    var amount by remember { mutableStateOf(r?.amount?.editable() ?: "") }
    var note by remember { mutableStateOf(r?.note ?: "") }
    var category by remember { mutableStateOf(r?.category) }
    var accountId by remember { mutableStateOf(r?.accountId ?: data.accounts.firstOrNull()?.id) }
    var day by remember { mutableStateOf(r?.dayOfMonth?.toString() ?: "") }
    // Transfers (to an account, a person or an investment) are set up from the transaction screen; here only their amount, day and note change.
    val transfer = r?.type == TxnType.TRANSFER
    val options = if (type == TxnType.INCOME) data.incomeCategories else data.expenseCategories
    val chosen = category?.takeIf { c -> transfer || options.any { it.name == c } }
    val dayNumber = day.toIntOrNull()?.takeIf { it in 1..31 }

    Sheet(if (r == null) "New recurring transaction" else "Edit ${r.note.ifBlank { r.category }}", close) {
        if (!transfer) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Spent", type == TxnType.EXPENSE, { type = TxnType.EXPENSE })
            Chip("Received", type == TxnType.INCOME, { type = TxnType.INCOME })
        }
        Field("Amount each month", amount, { amount = it }, number = true, prefix = "₹")
        Field(if (type == TxnType.INCOME) "From (for example: Salary)" else "For (for example: House rent)", note, { note = it })
        Field("Day of the month (1–31)", day, { v -> day = v.filter(Char::isDigit).take(2) }, number = true)
        if (!transfer) {
            Label("Category")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                options.forEach { c -> Chip("${c.emoji} ${c.name}", chosen == c.name, { category = c.name }) }
            }
            if (data.accounts.isNotEmpty()) {
                Label("Account")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    data.accounts.forEach { a -> Chip(a.name, accountId == a.id, { accountId = if (accountId == a.id) null else a.id }) }
                }
            }
        }
        PrimaryButton("Save", enabled = (amount.toDoubleOrNull() ?: 0.0) > 0 && dayNumber != null && chosen != null, onClick = {
            val now = YearMonth.now()
            val saved = if (r != null) r.copy(
                amount = amount.toDouble(), note = note.trim(), dayOfMonth = dayNumber!!,
                type = if (transfer) r.type else type, category = chosen!!, accountId = if (transfer) r.accountId else accountId,
            ) else Recurring(
                amount = amount.toDouble(), type = type, accountId = accountId, category = chosen!!, note = note.trim(), dayOfMonth = dayNumber!!,
                // Start with this month if its day is still to come, otherwise from next month.
                lastPosted = (if (java.time.LocalDate.now().dayOfMonth <= dayNumber) now.minusMonths(1) else now).toString(),
            )
            run { dao.put(saved); postRecurring() }
            close()
        })
        if (r != null) DangerText("Stop repeating (past entries are kept)", { run { dao.delete(r) }; close() }, Modifier.align(Alignment.CenterHorizontally))
    }
}
