package app.kosh.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.kosh.Proofs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import app.kosh.data.AccountType
import app.kosh.data.AppData
import app.kosh.data.Dedup
import app.kosh.data.ReceiptAttachment
import app.kosh.data.WarrantyCodec
import app.kosh.data.WarrantyInfo
import app.kosh.data.date
import app.kosh.data.Special
import app.kosh.data.Txn
import app.kosh.data.TxnType
import app.kosh.data.cleanTags
import app.kosh.data.toLocalDate
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.time.ZoneOffset

/**
 * Adds or edits a transaction. A transfer can be between two accounts, with a person (lending,
 * borrowing, settling up) or with an investment (putting money in, taking it out); the last two
 * keep that person's balance or that investment's amounts in step.
 *
 * [onSave] also says whether the user asked for the transaction to repeat every month, and the name of
 * a person to add first when the money was lent to or borrowed from someone not listed yet (the saved
 * transaction is then to be linked to that new person).
 *
 * [startLending] opens the form already set to "Lent / Borrowed" (from the Review inbox, for example);
 * with no [initial] it also starts on adding a new person.
 */
private data class SplitDraft(
    val amount: String,
    val category: String,
    val personId: Long? = null,
)

@Composable
fun TxnSheet(
    initial: Txn?,
    data: AppData,
    onSave: (Txn, Boolean, String?) -> Unit,
    onSplit: ((List<Txn>, Txn?) -> Unit)? = null,
    onDelete: (Txn) -> Unit,
    onDismiss: () -> Unit,
    startLending: Boolean = false,
    /** Joins this captured alert with another one for the same payment (see [Dedup.repeats]). */
    onJoin: (Txn, Txn) -> Unit = { _, _ -> },
    onCrossCurrency: (() -> Unit)? = null,
    onEnsureReceipt: (suspend (String) -> Result<File>)? = null,
) {
    // A draft that has never been saved (for example one started from an alert) counts as new.
    val isNew = initial == null || initial.id == 0L
    var type by remember { mutableStateOf(if (startLending) TxnType.TRANSFER else initial?.type ?: TxnType.EXPENSE) }
    var amount by remember { mutableStateOf(initial?.amount?.editable() ?: "") }
    var note by remember { mutableStateOf(initial?.note ?: "") }
    var category by remember { mutableStateOf(initial?.category) }
    var accountId by remember {
        // New entries default to the account used most recently.
        mutableStateOf(
            when {
                // Nothing chosen yet (a brand-new entry, or a draft started from an alert).
                initial == null || (initial.id == 0L && initial.accountId == null && initial.toAccountId == null) ->
                    data.txns.firstOrNull { it.accountId != null && data.accountMap.containsKey(it.accountId) }?.accountId
                        ?: data.accounts.firstOrNull()?.id
                // With a person or an investment there is one account, on whichever side the money moved.
                initial.personId != null || initial.holdingId != null -> initial.accountId ?: initial.toAccountId
                else -> initial.accountId
            }
        )
    }
    var toId by remember { mutableStateOf(initial?.toAccountId) }
    // What a transfer is with: 0 another account, 1 a person, 2 an investment.
    var link by remember { mutableIntStateOf(if (startLending || initial?.personId != null) 1 else if (initial?.holdingId != null) 2 else 0) }
    var personId by remember { mutableStateOf(initial?.personId) }
    var holdingId by remember { mutableStateOf(initial?.holdingId) }
    // For person / investment transfers: true when money leaves my account.
    var outward by remember {
        mutableStateOf(
            if (startLending) initial?.type != TxnType.INCOME
            else initial?.category != Special.FROM_PERSON && initial?.category != Special.REDEEM
        )
    }
    // Lending to or borrowing from someone not added yet: their name, typed here.
    var addingPerson by remember { mutableStateOf(data.people.isEmpty() || (startLending && initial == null)) }
    var newPersonName by remember { mutableStateOf("") }
    var photo by remember { mutableStateOf(initial?.photo) }
    var warrantyDraft by remember { mutableStateOf(WarrantyCodec.parse(initial?.warranty) ?: WarrantyInfo()) }
    var showWarranty by remember { mutableStateOf(!warrantyDraft.isEmpty()) }
    var repeat by remember { mutableStateOf(false) }
    var tags by remember { mutableStateOf(initial?.tags?.replace(",", ", ") ?: "") }
    var refundFor by remember { mutableStateOf(initial?.refundFor) }
    var ts by remember { mutableLongStateOf(initial?.timestamp ?: System.currentTimeMillis()) }
    var pickDate by remember { mutableStateOf(false) }
    var showMore by remember { mutableStateOf(!initial?.tags.isNullOrBlank() || initial?.photo != null) }
    var splitting by remember { mutableStateOf(false) }
    var splits by remember { mutableStateOf<List<SplitDraft>>(emptyList()) }
    val focus = remember { FocusRequester() }
    val haptic = LocalHapticFeedback.current

    val options = when (type) {
        TxnType.EXPENSE -> data.expenseCategories
        TxnType.INCOME -> data.incomeCategories
        TxnType.TRANSFER -> emptyList()
    }
    val holdings = data.holdings
    val value = amount.toDoubleOrNull() ?: 0.0
    val chosen = category?.takeIf { c -> options.any { it.name == c } }
    val person = data.people.firstOrNull { it.id == personId }
    val holding = holdings.firstOrNull { it.id == holdingId }
    val lending = type == TxnType.TRANSFER && link == 1
    val newName = newPersonName.trim()
    val personName = if (addingPerson) newName else person?.name
    // Lending and borrowing always move money in or out of one of your accounts, so one must be picked.
    val needsAccount = lending && data.accounts.isNotEmpty()
    val splitTotal = splits.sumOf { it.amount.toDoubleOrNull() ?: 0.0 }
    val splitValid = splitting && type == TxnType.EXPENSE && value > 0 && splits.size >= 2 &&
        kotlin.math.abs(splitTotal - value) < 0.01 &&
        splits.all { s -> (s.amount.toDoubleOrNull() ?: 0.0) > 0 && (s.personId != null || s.category.isNotBlank()) }
    val valid = if (splitting && type == TxnType.EXPENSE) splitValid else value > 0 && (!needsAccount || data.accountMap.containsKey(accountId)) && when {
        type != TxnType.TRANSFER -> chosen != null
        link == 1 -> if (addingPerson) newName.isNotEmpty() else person != null
        link == 2 -> holding != null
        else -> true
    }

    val extraCount = listOfNotNull(
        cleanTags(tags)?.takeIf { it.isNotEmpty() },
        photo,
        "repeat".takeIf { repeat },
    ).size

    Sheet(
        title = if (isNew) "New transaction" else "Edit transaction",
        onDismiss = onDismiss,
        headerAction = if (!isNew) {
            {
                DangerText("Delete", {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onDelete(initial!!)
                })
            }
        } else null,
        footer = {
            PrimaryButton(if (splitting && type == TxnType.EXPENSE) "Save ${splits.size} splits" else "Save", enabled = valid, onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                if (splitting && type == TxnType.EXPENSE && onSplit != null) {
                    val baseNote = note.trim()
                    val cleanedTags = cleanTags(tags)
                    val built = splits.map { s ->
                        val amt = s.amount.toDouble()
                        if (s.personId != null) {
                            val pName = data.people.firstOrNull { it.id == s.personId }?.name ?: "friend"
                            Txn(
                                amount = amt, type = TxnType.TRANSFER, accountId = accountId, toAccountId = null,
                                personId = s.personId, category = Special.TO_PERSON,
                                note = if (baseNote.isNotEmpty()) "$baseNote (split with $pName)" else "Split with $pName",
                                timestamp = ts, tags = cleanedTags,
                            )
                        } else {
                            Txn(
                                amount = amt, type = TxnType.EXPENSE, accountId = accountId, toAccountId = null,
                                category = s.category, note = baseNote, timestamp = ts, tags = cleanedTags,
                            )
                        }
                    }
                    onSplit(built, initial?.takeIf { it.id != 0L })
                    return@PrimaryButton
                }
                val base = initial ?: Txn(amount = value, type = type, category = "", timestamp = ts)
                val common = base.copy(
                    amount = value, type = type, timestamp = ts, personId = null, holdingId = null, tags = cleanTags(tags), photo = photo,
                    warranty = WarrantyCodec.write(warrantyDraft),
                    refundFor = if (type == TxnType.INCOME && chosen == "Refund") refundFor else null,
                )
                val saved = when {
                    type != TxnType.TRANSFER -> common.copy(note = note.trim(), accountId = accountId, toAccountId = null, category = chosen!!)
                    link == 1 -> common.copy(
                        // The account is on the side the money leaves from, or arrives at.
                        accountId = accountId.takeIf { outward }, toAccountId = accountId.takeIf { !outward },
                        // A new person gets their id when they are added, just before this is saved.
                        personId = if (addingPerson) null else personId, category = if (outward) Special.TO_PERSON else Special.FROM_PERSON,
                        note = note.trim().ifBlank { if (outward) "Given to $personName" else "Received from $personName" },
                    )
                    link == 2 -> {
                        val isLoan = holding!!.kind.liability
                        common.copy(
                            accountId = accountId.takeIf { outward }, toAccountId = accountId.takeIf { !outward },
                            holdingId = holdingId,
                            category = when {
                                isLoan && outward -> Special.LOAN_EMI
                                outward -> Special.INVEST
                                else -> Special.REDEEM
                            },
                            note = note.trim().ifBlank {
                                when {
                                    isLoan && outward -> "EMI for ${holding.name}"
                                    isLoan -> "Loan top-up (${holding.name})"
                                    outward -> "Invested in ${holding.name}"
                                    else -> "Withdrawn from ${holding.name}"
                                }
                            },
                        )
                    }
                    else -> common.copy(
                        note = note.trim(), accountId = accountId, toAccountId = toId,
                        category = when {
                            // Money moved onto a credit card is a bill payment, never spending.
                            data.accountMap[toId]?.type == AccountType.CREDIT_CARD -> Special.CARD_PAYMENT
                            initial?.type == TxnType.TRANSFER && initial.personId == null && initial.holdingId == null -> initial.category
                            else -> Special.TRANSFER
                        },
                    )
                }
                onSave(saved, repeat, newName.takeIf { lending && addingPerson })
            })
        },
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Spent", type == TxnType.EXPENSE, { type = TxnType.EXPENSE })
            Chip("Received", type == TxnType.INCOME, { type = TxnType.INCOME })
            Chip("Transfer", type == TxnType.TRANSFER && !lending, {
                type = TxnType.TRANSFER
                if (link == 1) link = 0
            })
            Chip("🤝 Lent / Borrowed", lending, {
                // Money that came in was most likely borrowed (or paid back); money that went out, lent.
                if (type != TxnType.TRANSFER) outward = type != TxnType.INCOME
                type = TxnType.TRANSFER
                link = 1
            })
        }

        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(K.surfaceHi).padding(horizontal = 20.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(LocalCurrency.current.symbol, fontSize = 34.sp, color = K.dim)
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f)) {
                if (amount.isEmpty()) Text("0", fontSize = 40.sp, color = K.dim)
                BasicTextField(
                    value = amount,
                    onValueChange = { v -> amount = cleanDecimal(v, maxLen = 12, maxDecimals = 2) },
                    singleLine = true,
                    textStyle = MoneyStyle.copy(fontSize = 40.sp, color = K.text),
                    cursorBrush = SolidColor(K.accent),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
            }
        }
        if (initial == null) LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

        if (options.isNotEmpty() && !(splitting && type == TxnType.EXPENSE)) {
            Label("Category")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                options.forEach { c -> Chip("${c.emoji} ${c.name}", chosen == c.name, { category = c.name }) }
            }
            if (type == TxnType.INCOME && chosen == "Refund" && data.expenseCategories.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Label("Offsets spending in (optional)")
                Text(
                    "Reduces that category's net spend instead of counting as extra income.",
                    color = K.dim, style = MaterialTheme.typography.bodySmall,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    data.expenseCategories.forEach { c ->
                        Chip("${c.emoji} ${c.name}", refundFor == c.name, { refundFor = if (refundFor == c.name) null else c.name })
                    }
                }
            }
        }

        if (splitting && type == TxnType.EXPENSE) {
            val remaining = value - splitTotal
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label("Split into ${splits.size} parts", Modifier.weight(1f))
                Text(
                    when {
                        kotlin.math.abs(remaining) < 0.01 -> "All split ✓"
                        remaining > 0 -> "${money(remaining)} left"
                        else -> "${money(-remaining)} over"
                    },
                    color = when {
                        kotlin.math.abs(remaining) < 0.01 -> K.pos
                        remaining > 0 -> K.warn
                        else -> K.neg
                    },
                    style = MaterialTheme.typography.bodySmall.merge(MoneyStyle),
                )
            }
            splits.forEachIndexed { idx, s ->
                Panel(padding = 12.dp, color = K.surfaceHi) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Label("Part ${idx + 1}", Modifier.weight(1f))
                        if (splits.size > 2) {
                            DangerText("Remove", { splits = splits.filterIndexed { i, _ -> i != idx } })
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Field(
                        "Amount", s.amount,
                        { v -> splits = splits.mapIndexed { i, it -> if (i == idx) it.copy(amount = v) else it } },
                        number = true, prefix = LocalCurrency.current.symbol,
                    )
                    Spacer(Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        data.expenseCategories.forEach { c ->
                            Chip(
                                "${c.emoji} ${c.name}", s.personId == null && s.category == c.name,
                                { splits = splits.mapIndexed { i, it -> if (i == idx) it.copy(category = c.name, personId = null) else it } },
                            )
                        }
                        data.people.forEach { p ->
                            Chip(
                                "🤝 ${p.name}", s.personId == p.id,
                                { splits = splits.mapIndexed { i, it -> if (i == idx) it.copy(personId = p.id) else it } },
                            )
                        }
                    }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("＋ Add part", false, {
                    val left = (value - splitTotal).coerceAtLeast(0.0)
                    val fallbackCat = data.expenseCategories.firstOrNull { it.name != splits.lastOrNull()?.category }?.name
                        ?: data.expenseCategories.firstOrNull()?.name ?: Special.OTHER
                    splits = splits + SplitDraft(if (left > 0.004) left.editable() else "", fallbackCat)
                })
                if (remaining > 0.004 && splits.isNotEmpty()) {
                    Chip("Fill rest onto Part ${splits.size}", false, {
                        val lastIdx = splits.lastIndex
                        val cur = splits[lastIdx].amount.toDoubleOrNull() ?: 0.0
                        splits = splits.mapIndexed { i, it -> if (i == lastIdx) it.copy(amount = (cur + remaining).editable()) else it }
                    })
                }
            }
        }

        if (type == TxnType.TRANSFER && !lending) {
            Label("Transfer with")
            Segments(listOf("An account", "Investment / Loan"), if (link == 2) 1 else 0) { link = if (it == 1) 2 else 0 }
            if (isNew && onCrossCurrency != null) {
                Row {
                    Chip("⇄ Another currency (FX)", false, {
                        onDismiss()
                        onCrossCurrency()
                    })
                }
            }
        }
        val linked = type == TxnType.TRANSFER && link != 0

        if (lending) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("↗ I gave money", outward, { outward = true })
                Chip("↙ I got money", !outward, { outward = false })
            }
            Text(
                if (outward) "Lending to someone, or paying back what you borrowed from them."
                else "Borrowing from someone, or getting back what you lent them.",
                color = K.dim, style = MaterialTheme.typography.bodySmall,
            )
            Label(if (outward) "Given to" else "Received from")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                data.people.forEach { p -> Chip(p.name, !addingPerson && personId == p.id, { personId = p.id; addingPerson = false }) }
                Chip("＋ New person", addingPerson, { addingPerson = true })
            }
            if (addingPerson) Field("Their name", newPersonName, { newPersonName = it })
            if (personName != null && personName.isNotEmpty()) {
                // When editing, first take this transaction's earlier effect back out of their balance.
                val p = person.takeIf { !addingPerson }
                val before = if (p == null) 0.0 else p.amount - if (initial != null && initial.id != 0L && initial.personId == p.id) {
                    if (initial.category == Special.FROM_PERSON) -initial.amount else initial.amount
                } else 0.0
                val after = before + if (outward) value else -value
                Text(
                    "$personName: " + when {
                        after > 0.004 -> "will owe you ${money(after)}"
                        after < -0.004 -> "you will owe ${money(-after)}"
                        else -> "all settled"
                    },
                    color = K.dim, style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        if (linked && link == 2) {
            val isLoan = holding?.kind?.liability == true
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip(if (isLoan) "Pay EMI / principal" else "Put money in", outward, { outward = true })
                Chip(if (isLoan) "Borrow / top-up" else "Took money out", !outward, { outward = false })
            }
            if (holdings.isEmpty()) {
                Text("Add an investment or loan under Wealth first.", color = K.dim, style = MaterialTheme.typography.bodyMedium)
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    holdings.forEach { h -> Chip("${h.kind.emoji} ${h.name}", holdingId == h.id, { holdingId = h.id }) }
                }
                Text(
                    when {
                        isLoan && outward && holding?.rate != null && holding.rate > 0 ->
                            "Lowers ${holding.name} outstanding by ${moneyUi(value)} (est. monthly interest ~${moneyUi(Math.rint(holding.currentValue * holding.rate / 1200.0))})."
                        isLoan -> "Its outstanding balance ${if (outward) "comes down" else "goes up"} by this amount."
                        else -> "Its invested amount and value ${if (outward) "go up" else "come down"} by this amount."
                    },
                    color = K.dim, style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        if (lending && data.accounts.isEmpty()) {
            Text(
                "Add an account (or Cash) under Wealth so lending and borrowing change its balance.",
                color = K.dim, style = MaterialTheme.typography.bodySmall,
            )
        }
        if (data.accounts.isNotEmpty()) {
            Label(
                when {
                    linked -> if (outward) "From account" else "Into account"
                    type == TxnType.TRANSFER -> "From"
                    else -> "Account"
                }
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                data.accounts.forEach { a ->
                    // For lending one account must stay picked, so tapping it again does not clear it.
                    Chip(a.name, accountId == a.id, { accountId = if (accountId == a.id && !needsAccount) null else a.id })
                }
            }
            if (needsAccount && !data.accountMap.containsKey(accountId)) {
                Text(
                    if (outward) "Pick the account the money left from (Cash if you paid in cash)."
                    else "Pick the account the money went into (Cash if you got cash).",
                    color = K.neg, style = MaterialTheme.typography.bodySmall,
                )
            }
            if (type == TxnType.TRANSFER && !linked) {
                Label("To")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    data.accounts.forEach { a -> Chip(a.name, toId == a.id, { toId = if (toId == a.id) null else a.id }) }
                }
            }
        }

        Field(if (type == TxnType.INCOME) "From (optional)" else if (type == TxnType.TRANSFER) "Note (optional)" else "Paid to (optional)", note, { note = it })

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("📅  " + dayLabel(ts.toLocalDate()), false, { pickDate = true })
            if (type == TxnType.EXPENSE && value > 0 && onSplit != null) {
                Chip(if (splitting) "✕ Cancel split" else "✂️ Split", splitting, {
                    if (!splitting) {
                        val half = Math.rint(value * 50) / 100.0
                        val rest = (value - half).coerceAtLeast(0.0)
                        val c1 = chosen ?: data.expenseCategories.firstOrNull()?.name ?: Special.OTHER
                        val c2 = data.expenseCategories.firstOrNull { it.name != c1 }?.name ?: c1
                        splits = listOf(SplitDraft(half.editable(), c1), SplitDraft(rest.editable(), c2))
                        splitting = true
                    } else {
                        splitting = false
                    }
                })
            }
            val moreLabel = when {
                showMore -> "Hide extras"
                extraCount > 0 -> "Tags, proof & repeat ($extraCount)"
                else -> "＋ Tags, proof & repeat"
            }
            Chip(moreLabel, showMore || extraCount > 0, { showMore = !showMore })
            if (!splitting) {
                val hasWarranty = !warrantyDraft.isEmpty()
                val warrantyLabel = when {
                    showWarranty -> "Hide warranty"
                    hasWarranty -> warrantyDraft.shortBadge() ?: "🛡️ Receipt & warranty"
                    else -> "🛡️ Receipt & warranty"
                }
                Chip(warrantyLabel, showWarranty || hasWarranty, { showWarranty = !showWarranty })
            }
        }

        AnimatedVisibility(
            visible = showWarranty && !splitting,
            enter = expandVertically(tween(220)) + fadeIn(tween(180)),
            exit = shrinkVertically(tween(180)) + fadeOut(tween(140)),
        ) {
            WarrantySection(
                draft = warrantyDraft,
                purchaseDate = ts.toLocalDate(),
                onChange = { warrantyDraft = it },
                onEnsureReceipt = onEnsureReceipt,
            )
        }

        AnimatedVisibility(
            visible = showMore,
            enter = expandVertically(tween(220)) + fadeIn(tween(180)),
            exit = shrinkVertically(tween(180)) + fadeOut(tween(140)),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (isNew && !splitting) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Chip("🔁  Repeat every month", repeat, { repeat = !repeat })
                    }
                    if (repeat) {
                        Text(
                            "Kosh will add this again on day ${ts.toLocalDate().dayOfMonth} of each month. Manage these in Settings → Recurring.",
                            color = K.dim, style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                Field("Tags (optional, separate with commas)", tags, { tags = it })
                val presentTags = cleanTags(tags)?.split(',') ?: emptyList()
                val suggested = (listOf("one-off") + data.allTags).distinct().filter { it !in presentTags }.take(6)
                if (suggested.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        suggested.forEach { t -> Chip("#$t", false, { tags = if (tags.isBlank()) t else tags.trimEnd().trimEnd(',') + ", $t" }) }
                    }
                }
                if (!splitting) {
                    ProofPicker(
                        photo, { photo = it },
                        hint = if (lending) "A photo of a signed note, a chat, or a payment screenshot, kept as proof." else null,
                    )
                }
            }
        }

        val repeats = remember(initial, data.txns) { if (isNew || initial == null) emptyList() else Dedup.repeats(initial, data.txns) }
        if (repeats.isNotEmpty()) {
            Label("Possible repeat · tap to keep just one")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                repeats.forEach { e -> Chip("🔗  ${e.title()} · ${dayLabel(e.date())}", false, { onJoin(initial!!, e) }) }
            }
        }

        if (!initial?.rawText.isNullOrBlank() || !initial?.altText.isNullOrBlank()) {
            val clipCtx = LocalContext.current
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Label(if (initial?.source == app.kosh.data.Source.SMS) "Original SMS" else "Original alert", Modifier.weight(1f))
                Text(
                    "Copy",
                    color = K.accent,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.clickable {
                        val full = listOfNotNull(initial?.rawText?.takeIf { it.isNotBlank() }, initial?.altText?.takeIf { it.isNotBlank() }).joinToString("\n\n")
                        val cm = clipCtx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                        cm?.setPrimaryClip(android.content.ClipData.newPlainText("Original SMS", full))
                    },
                )
            }
            if (!initial?.rawText.isNullOrBlank()) {
                Text(
                    initial!!.rawText!!, color = K.dim, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(K.surfaceHi).padding(12.dp),
                )
            }
            if (!initial?.altText.isNullOrBlank()) {
                Label("Second alert")
                Text(
                    initial!!.altText!!, color = K.dim, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(K.surfaceHi).padding(12.dp),
                )
            }
        }
    }

    if (pickDate) DayPicker(ts, { ts = it }) { pickDate = false }
}

private val WARRANTY_DATE_FMT = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

@Composable
private fun WarrantySection(
    draft: WarrantyInfo,
    purchaseDate: LocalDate,
    onChange: (WarrantyInfo) -> Unit,
    onEnsureReceipt: (suspend (String) -> Result<File>)?,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var statusErr by remember { mutableStateOf<String?>(null) }
    var viewingImage by remember { mutableStateOf<String?>(null) }
    var pickExpiryFor by remember { mutableStateOf<String?>(null) } // "main" | "ext"

    fun importUri(uri: Uri) {
        busy = true
        statusErr = null
        scope.launch {
            val res = withContext(Dispatchers.IO) { Proofs.importAttachment(context, uri) }
            busy = false
            res.onSuccess { att ->
                onChange(draft.copy(attachments = draft.attachments + att))
            }.onFailure { e ->
                statusErr = e.message ?: "Couldn't attach that file"
            }
        }
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(::importUri)
    }
    var shot by remember { mutableStateOf<File?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = shot
        if (ok && f != null && f.length() > 0) importUri(Uri.fromFile(f))
    }

    fun openAttachment(att: ReceiptAttachment, share: Boolean) {
        busy = true
        statusErr = null
        scope.launch {
            val fileRes = withContext(Dispatchers.IO) {
                Proofs.file(context, att.id)?.let { Result.success(it) }
                    ?: onEnsureReceipt?.invoke(att.id)
                    ?: Result.failure(IllegalStateException("File not found on this device"))
            }
            busy = false
            fileRes.onSuccess {
                if (!share && !att.isPdf) {
                    viewingImage = att.id
                    return@onSuccess
                }
                val uri = Proofs.contentUri(context, att.id)
                if (uri == null) {
                    statusErr = "Could not open file"
                    return@onSuccess
                }
                val intent = if (share) {
                    Intent(Intent.ACTION_SEND).apply {
                        type = att.mimeType
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                } else {
                    Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, att.mimeType)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                }
                runCatching {
                    context.startActivity(if (share) Intent.createChooser(intent, "Share ${att.name}") else intent)
                }.onFailure {
                    statusErr = if (att.isPdf) "No PDF viewer app found on this phone" else "Could not open file"
                }
            }.onFailure { e ->
                statusErr = e.message ?: "Could not load attachment"
            }
        }
    }

    Panel(color = K.surfaceHi, padding = 14.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label("Receipt & warranty", Modifier.weight(1f))
                if (!draft.isEmpty()) {
                    Text(
                        "Clear",
                        color = K.neg,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.clickable { onChange(WarrantyInfo()) },
                    )
                }
            }

            // Attachments (PDF / JPG / PNG / HEIC)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("📄  PDF / Image", false, {
                    filePicker.launch(arrayOf("application/pdf", "image/*"))
                })
                Chip("📷  Camera", false, {
                    runCatching {
                        val (file, uri) = Proofs.cameraTarget(context)
                        file.delete()
                        shot = file
                        camera.launch(uri)
                    }.onFailure { statusErr = "Could not open camera" }
                })
            }

            if (draft.attachments.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    draft.attachments.forEach { att ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(K.surface)
                                .clickable { openAttachment(att, share = false) }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(if (att.isPdf) "📄" else "🖼️")
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    att.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val meta = listOfNotNull(
                                    if (att.isPdf) "PDF" else "Image",
                                    Proofs.formatBytes(att.sizeBytes).takeIf { it.isNotEmpty() },
                                    "Tap to view",
                                ).joinToString(" · ")
                                Text(meta, color = K.dim, style = MaterialTheme.typography.labelSmall)
                            }
                            IconButton(
                                onClick = { openAttachment(att, share = true) },
                                modifier = Modifier.size(34.dp),
                            ) {
                                Icon(Icons.Rounded.Share, "Share", tint = K.dim, modifier = Modifier.size(18.dp))
                            }
                            IconButton(
                                onClick = {
                                    onChange(draft.copy(attachments = draft.attachments.filterNot { it.id == att.id }))
                                },
                                modifier = Modifier.size(34.dp),
                            ) {
                                Icon(Icons.Rounded.Close, "Remove", tint = K.dim, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
            if (busy) Text("Processing file…", color = K.dim, style = MaterialTheme.typography.bodySmall)
            statusErr?.let { Text(it, color = K.neg, style = MaterialTheme.typography.bodySmall) }

            // Warranty expiry date + presets
            Label("Warranty expiry")
            val parsedMain = draft.expiryDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip(
                    parsedMain?.let { "📅  ${it.format(WARRANTY_DATE_FMT)}" } ?: "📅  Pick date",
                    parsedMain != null,
                    { pickExpiryFor = "main" },
                )
                listOf("6 mo" to 6L, "1 yr" to 12L, "2 yr" to 24L, "3 yr" to 36L, "5 yr" to 60L).forEach { (lbl, months) ->
                    val target = purchaseDate.plusMonths(months).toString()
                    Chip(lbl, draft.expiryDate == target, { onChange(draft.copy(expiryDate = target)) })
                }
                if (draft.expiryDate != null) {
                    Chip("✕", false, { onChange(draft.copy(expiryDate = null)) })
                }
            }

            draft.daysUntilExpiry()?.let { days ->
                val tone = when {
                    days < 0 -> K.neg
                    days <= 30 -> K.warn
                    else -> K.pos
                }
                val txt = when {
                    days < 0 -> "Expired ${-days} ${if (days == -1L) "day" else "days"} ago"
                    days == 0L -> "Expires today"
                    else -> "$days ${if (days == 1L) "day" else "days"} of warranty remaining"
                }
                Text(txt, color = tone, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium)
            }

            // Optional extended warranty / product details
            val parsedExt = draft.extendedExpiryDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip(
                    parsedExt?.let { "🛡️  Extended: ${it.format(WARRANTY_DATE_FMT)}" } ?: "＋ Extended warranty date",
                    parsedExt != null,
                    { pickExpiryFor = "ext" },
                )
                if (draft.extendedExpiryDate != null) {
                    Chip("✕", false, { onChange(draft.copy(extendedExpiryDate = null)) })
                }
            }

            Field("Brand / Model (optional)", draft.brandModel, { onChange(draft.copy(brandModel = it)) })
            Field("Serial / IMEI number (optional)", draft.serialNumber, { onChange(draft.copy(serialNumber = it)) })
            Field("Support phone or claim URL (optional)", draft.supportContact, { onChange(draft.copy(supportContact = it)) })
            Field("Warranty notes (optional)", draft.notes, { onChange(draft.copy(notes = it)) })
        }
    }

    viewingImage?.let { imgId ->
        ProofViewer(imgId) { viewingImage = null }
    }

    pickExpiryFor?.let { which ->
        val cur = (if (which == "ext") draft.extendedExpiryDate else draft.expiryDate)
            ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            ?: purchaseDate.plusYears(1)
        val initialMs = cur.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        DayPicker(
            ts = initialMs,
            onPick = { pickedMs ->
                val pickedDate = Instant.ofEpochMilli(pickedMs).atZone(ZoneId.systemDefault()).toLocalDate().toString()
                onChange(
                    if (which == "ext") draft.copy(extendedExpiryDate = pickedDate)
                    else draft.copy(expiryDate = pickedDate)
                )
            },
            onClose = { pickExpiryFor = null },
        )
    }
}

/**
 * Attach, view, replace or remove a proof picture. A new picture, from the camera or the gallery, is
 * copied into the app's own storage right away; [photo] is that copy's file name.
 */
@Composable
private fun ProofPicker(photo: String?, onPhoto: (String?) -> Unit, hint: String?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    fun take(uri: Uri) {
        busy = true; failed = false
        scope.launch {
            val name = withContext(Dispatchers.IO) { Proofs.import(context, uri) }
            busy = false
            if (name != null) onPhoto(name) else failed = true
        }
    }

    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let(::take) }
    var shot by remember { mutableStateOf<File?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = shot
        if (ok && f != null && f.length() > 0) take(Uri.fromFile(f))
    }

    Label("Proof (optional)")
    if (hint != null && photo == null) Text(hint, color = K.dim, style = MaterialTheme.typography.bodySmall)

    val bitmap by produceState<ImageBitmap?>(null, photo) {
        value = photo?.let { withContext(Dispatchers.IO) { Proofs.load(context, it, 900)?.asImageBitmap() } }
    }
    bitmap?.let { b ->
        Image(
            b, "Proof picture", contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxWidth().height(180.dp).clip(RoundedCornerShape(16.dp)).clickable { viewing = true },
        )
    }
    if (photo != null && bitmap == null && !busy) {
        Text("The picture could not be found.", color = K.dim, style = MaterialTheme.typography.bodySmall)
    }

    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip(if (photo == null) "📷  Take photo" else "📷  Retake", false, {
            runCatching {
                val (file, uri) = Proofs.cameraTarget(context)
                file.delete()
                shot = file
                camera.launch(uri)
            }.onFailure { failed = true }
        })
        Chip("🖼️  ${if (photo == null) "From gallery" else "Replace"}", false, {
            gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        })
        if (photo != null) Chip("✕  Remove", false, { onPhoto(null) })
    }
    if (busy) Text("Saving picture…", color = K.dim, style = MaterialTheme.typography.bodySmall)
    if (failed) Text("Couldn't get that picture. Try another.", color = K.neg, style = MaterialTheme.typography.bodySmall)

    if (viewing && photo != null) ProofViewer(photo) { viewing = false }
}

/** A proof picture shown full screen; tap anywhere to close. */
@Composable
fun ProofViewer(photo: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val bitmap by produceState<ImageBitmap?>(null, photo) {
        value = withContext(Dispatchers.IO) { Proofs.load(context, photo, 2400)?.asImageBitmap() }
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().background(Color.Black).clickable(onClick = onClose),
            contentAlignment = Alignment.Center,
        ) {
            bitmap?.let { Image(it, "Proof picture", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) }
                ?: CircularProgressIndicator()
        }
    }
}

/** A calendar dialog that changes the day of [ts] and keeps its time of day. */
@Composable
fun DayPicker(ts: Long, onPick: (Long) -> Unit, onClose: () -> Unit) {
    val zone = ZoneId.systemDefault()
    // The picker works in UTC days; convert to and from the local calendar day.
    val state = rememberDatePickerState(
        initialSelectedDateMillis = ts.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    )
    DatePickerDialog(
        onDismissRequest = onClose,
        confirmButton = {
            TextButton(onClick = {
                state.selectedDateMillis?.let { ms ->
                    val day = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()
                    val time = Instant.ofEpochMilli(ts).atZone(zone).toLocalTime()
                    onPick(day.atTime(time).atZone(zone).toInstant().toEpochMilli())
                }
                onClose()
            }) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    ) { DatePicker(state) }
}
