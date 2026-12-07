package app.kosh.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.kosh.data.AppData
import app.kosh.data.Txn
import app.kosh.data.date
import app.kosh.data.tagList
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What the Activity list is narrowed down to. An empty set means "any". */
data class TxnFilter(
    val categories: Set<String> = emptySet(),
    val accounts: Set<Long> = emptySet(),
    val tags: Set<String> = emptySet(),
    val from: LocalDate? = null,
    val to: LocalDate? = null,
) {
    val active: Boolean get() = categories.isNotEmpty() || accounts.isNotEmpty() || tags.isNotEmpty() || from != null || to != null

    fun matches(t: Txn): Boolean {
        if (categories.isNotEmpty() && t.category !in categories) return false
        if (accounts.isNotEmpty() && t.accountId !in accounts && t.toAccountId !in accounts) return false
        if (tags.isNotEmpty() && t.tagList().none { it in tags }) return false
        if (from != null || to != null) {
            val d = t.date()
            if (from != null && d < from) return false
            if (to != null && d > to) return false
        }
        return true
    }
}

private val filterDate = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

/** Short labels for what a filter is set to, for showing above the results. */
fun TxnFilter.describe(data: AppData): List<String> = buildList {
    if (from != null || to != null) add(
        when {
            from != null && to != null -> "${from.format(filterDate)} – ${to.format(filterDate)}"
            from != null -> "From ${from.format(filterDate)}"
            else -> "Until ${to!!.format(filterDate)}"
        }
    )
    categories.forEach { add("${data.emoji(it)} $it") }
    accounts.forEach { id -> data.accountMap[id]?.let { add(it.name) } }
    tags.forEach { add("#$it") }
}

/** Free-text search: merchant or note, category, account, tag, or an amount. */
fun matchesQuery(t: Txn, q: String, data: AppData): Boolean {
    if (t.note.lowercase().contains(q) || t.category.lowercase().contains(q)) return true
    if (data.accountLabel(t)?.lowercase()?.contains(q) == true) return true
    val tag = q.removePrefix("#")
    if (t.tagList().any { it.contains(tag) }) return true
    // "450" finds ₹450 and ₹450.50; "1,200" works too.
    val number = q.replace(",", "").removePrefix("₹").removePrefix("$").removePrefix(app.kosh.data.ActiveCurrency.current.symbol)
    return number.toDoubleOrNull() != null && t.amount.editable().startsWith(number.removeSuffix(".0"))
}

@Composable
fun FilterSheet(filter: TxnFilter, data: AppData, onChange: (TxnFilter) -> Unit, onClose: () -> Unit) {
    var picking by remember { mutableStateOf(0) } // 1 = from, 2 = to
    val today = LocalDate.now()
    val month = YearMonth.from(today)
    val presets = listOf(
        "Any time" to (null to null),
        "This month" to (month.atDay(1) to month.atEndOfMonth()),
        "Last month" to (month.minusMonths(1).atDay(1) to month.minusMonths(1).atEndOfMonth()),
        "Last 3 months" to (month.minusMonths(2).atDay(1) to month.atEndOfMonth()),
        "This year" to (LocalDate.of(today.year, 1, 1) to LocalDate.of(today.year, 12, 31)),
    )

    Sheet("Filter transactions", onClose) {
        Label("Dates")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            presets.forEach { (name, range) ->
                Chip(name, filter.from == range.first && filter.to == range.second, { onChange(filter.copy(from = range.first, to = range.second)) })
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("From: " + (filter.from?.format(filterDate) ?: "any"), false, { picking = 1 })
            Chip("To: " + (filter.to?.format(filterDate) ?: "any"), false, { picking = 2 })
        }

        Label("Categories")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // Categories on the list, plus any others that transactions actually use (transfers, card payments…).
            val names = (data.categories.map { it.name } + data.txns.map { it.category }).distinct()
            names.forEach { n -> Chip("${data.emoji(n)} $n", n in filter.categories, { onChange(filter.copy(categories = filter.categories.toggle(n))) }) }
        }

        if (data.accounts.isNotEmpty()) {
            Label("Accounts")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                data.accounts.forEach { a -> Chip(a.name, a.id in filter.accounts, { onChange(filter.copy(accounts = filter.accounts.toggle(a.id))) }) }
            }
        }

        Label("Tags")
        if (data.allTags.isEmpty()) {
            Text("No tags yet. Add tags to a transaction when you create or edit it, for example \"goa-trip\" or \"reimbursable\".", color = K.dim, style = MaterialTheme.typography.bodySmall)
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                data.allTags.forEach { t -> Chip("#$t", t in filter.tags, { onChange(filter.copy(tags = filter.tags.toggle(t))) }) }
            }
        }

        val count = remember(filter, data.txns) { data.txns.count { filter.matches(it) } }
        PrimaryButton(if (filter.active) "Show $count ${if (count == 1) "transaction" else "transactions"}" else "Done", onClick = onClose)
        if (filter.active) TextButton(onClick = { onChange(TxnFilter()) }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Clear all filters") }
    }

    if (picking != 0) {
        val zone = ZoneId.systemDefault()
        val current = (if (picking == 1) filter.from else filter.to) ?: today
        DayPicker(current.atTime(12, 0).atZone(zone).toInstant().toEpochMilli(), { ms ->
            val d = java.time.Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
            onChange(if (picking == 1) filter.copy(from = d) else filter.copy(to = d))
        }) { picking = 0 }
    }
}

private fun <T> Set<T>.toggle(item: T): Set<T> = if (item in this) this - item else this + item
