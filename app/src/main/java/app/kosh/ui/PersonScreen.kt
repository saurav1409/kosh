package app.kosh.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Share
import androidx.compose.ui.platform.LocalContext
import app.kosh.data.Keys
import app.kosh.data.toLocalDate
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.kosh.data.AppData
import app.kosh.data.Repo
import app.kosh.data.Special
import app.kosh.data.Txn
import app.kosh.data.TxnType
import app.kosh.data.date
import kotlin.math.abs

/**
 * Everything that has passed between you and one person: what they owe (or you owe) now, and every
 * lending, borrowing and repayment with them, newest first, with the balance after each one.
 * Tapping an entry opens it (with its proof picture, if any).
 */
@Composable
fun PersonScreen(
    data: AppData,
    personId: Long,
    onBack: () -> Unit,
    onTxn: (Txn) -> Unit,
    /** Start a new entry with this person; true when money is given to them. */
    onNew: (gave: Boolean) -> Unit,
    run: (suspend Repo.() -> Unit) -> Unit,
) {
    val person = data.people.firstOrNull { it.id == personId }
    val stored = data.storedPeople.firstOrNull { it.id == personId }
    var editing by remember { mutableStateOf(false) }
    if (person == null || stored == null) {
        // Removed (for example after "Settled — remove").
        LaunchedEffect(Unit) { onBack() }
        return
    }

    // Oldest first to work out the balance after each entry, then shown newest first.
    val history = remember(data.txns, personId, stored.amount) {
        var running = stored.amount
        data.txns.filter { it.personId == personId && it.type == TxnType.TRANSFER }
            .sortedWith(compareBy<Txn> { it.timestamp }.thenBy { it.id })
            .map { t ->
                running += if (t.category == Special.FROM_PERSON) -t.amount else t.amount
                t to running
            }
            .reversed()
    }
    val gave = history.filter { it.first.category != Special.FROM_PERSON }.sumOf { it.first.amount }
    val got = history.filter { it.first.category == Special.FROM_PERSON }.sumOf { it.first.amount }
    val context = LocalContext.current
    val reminderKey = Keys.personReminder(personId)
    val reminder = data.settings[reminderKey]?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    var pickReminder by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(K.bg)) {
        TopBar(person.name, onBack) {
            IconButton(onClick = {
                val text = statement(person.name, person.amount, stored.amount, history.reversed().map { it.first })
                context.startActivity(
                    Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share statement")
                )
            }) { Icon(Icons.Rounded.Share, "Share statement", tint = K.text) }
            TextButton(onClick = { editing = true }) { Text("Edit") }
        }
        LazyColumn(
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.navigationBarsPadding(),
        ) {
            item {
                Panel {
                    Label(
                        when {
                            person.amount > 0.004 -> "${person.name} owes you"
                            person.amount < -0.004 -> "You owe ${person.name}"
                            else -> "All settled"
                        }
                    )
                    Spacer(Modifier.height(4.dp))
                    FittedText(
                        moneyUi(abs(person.amount)), style = MaterialTheme.typography.displaySmall,
                        color = if (person.amount >= 0) K.pos else K.neg,
                    )
                    if (history.isNotEmpty()) {
                        Spacer(Modifier.height(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Column(Modifier.weight(1f)) {
                                Label("You gave")
                                FittedText(moneyUi(gave), style = MaterialTheme.typography.titleMedium.merge(MoneyStyle))
                            }
                            Column(Modifier.weight(1f)) {
                                Label("You got")
                                FittedText(moneyUi(got), style = MaterialTheme.typography.titleMedium.merge(MoneyStyle))
                            }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Chip("↗ I gave money", false, { onNew(true) })
                        Chip("↙ I got money", false, { onNew(false) })
                    }
                    if (abs(person.amount) >= 0.005 || reminder != null) {
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Chip(
                                if (reminder == null) "🔔 Remind me" else "🔔 Reminder: ${dayLabel(reminder)}",
                                reminder != null, { pickReminder = true },
                            )
                            if (reminder != null) Chip("✕", false, { run { setSetting(reminderKey, null) } })
                        }
                    }
                }
            }

            item { SectionHeader("History") }
            item {
                Panel(padding = 0.dp) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                        if (history.isEmpty() && abs(stored.amount) < 0.005) {
                            EmptyNote("Nothing yet. Mark a transaction as Lent / Borrowed with ${person.name} and it shows up here.")
                        }
                        history.forEachIndexed { i, (t, after) ->
                            HistoryRow(t, after, data) { onTxn(t) }
                            if (i != history.lastIndex || abs(stored.amount) >= 0.005) HorizontalDivider(color = K.line)
                        }
                        // What was typed in by hand for this person, before (or apart from) any transactions.
                        if (abs(stored.amount) >= 0.005) {
                            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                EmojiBadge("📝")
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("Starting balance", fontWeight = FontWeight.Medium)
                                    Text("Entered by hand", color = K.dim, style = MaterialTheme.typography.bodySmall)
                                }
                                Text(
                                    if (stored.amount >= 0) "owes ${moneyUi(stored.amount)}" else "you owe ${moneyUi(-stored.amount)}",
                                    color = K.dim, style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (editing) PersonSheet(person, data.personDelta(person.id), { editing = false }, run)
    if (pickReminder) {
        // Starts a week out, at midday so the day doesn't shift with time zones.
        val start = (reminder ?: LocalDate.now().plusWeeks(1)).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        DayPicker(start, { ms -> run { setSetting(reminderKey, ms.toLocalDate().toString()) } }) { pickReminder = false }
    }
}

private val statementDay = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

/** A plain-text record of everything with one person, oldest first, to send them. */
private fun statement(name: String, balance: Double, starting: Double, entries: List<Txn>): String = buildString {
    appendLine(
        when {
            balance > 0.004 -> "$name owes me ${money(balance)}"
            balance < -0.004 -> "I owe $name ${money(-balance)}"
            else -> "$name and I are all settled"
        }
    )
    appendLine()
    if (abs(starting) >= 0.005) {
        appendLine("Earlier balance: " + if (starting > 0) "you owed me ${money(starting)}" else "I owed you ${money(-starting)}")
    }
    for (t in entries) {
        val gave = t.category != Special.FROM_PERSON
        val line = "${t.date().format(statementDay)} · ${if (gave) "I gave" else "I got"} ${money(t.amount)}"
        val note = t.note.trim().takeIf { it.isNotEmpty() && it != "Given to $name" && it != "Received from $name" }
        appendLine(if (note != null) "$line · $note" else line)
    }
    appendLine()
    append("Shared from Kosh")
}

@Composable
private fun HistoryRow(t: Txn, after: Double, data: AppData, onClick: () -> Unit) {
    val gave = t.category != Special.FROM_PERSON
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        EmojiBadge(if (gave) "↗" else "↙")
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(t.title(), fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(
                    dayLabel(t.date()),
                    data.accountMap[t.accountId ?: t.toAccountId]?.name,
                    "📎 proof".takeIf { t.photo != null },
                ).joinToString(" · "),
                color = K.dim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                (if (gave) "−" else "+") + moneyUi(t.amount),
                style = MaterialTheme.typography.bodyLarge.merge(MoneyStyle), color = if (gave) K.neg else K.pos,
            )
            Text(
                when {
                    after > 0.004 -> "owes ${moneyUi(after)}"
                    after < -0.004 -> "you owe ${moneyUi(-after)}"
                    else -> "settled"
                },
                color = K.dim, style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
