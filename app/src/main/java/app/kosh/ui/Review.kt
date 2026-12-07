package app.kosh.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.kosh.data.AppData
import app.kosh.data.Dedup
import app.kosh.data.MissedAlert
import app.kosh.data.Source
import app.kosh.data.Txn
import app.kosh.data.TxnType
import app.kosh.data.date
import app.kosh.data.toLocalDate

/** "2 h earlier", "40 min later": how far apart two alerts arrived. */
private fun apart(ms: Long): String {
    val m = kotlin.math.abs(ms) / 60_000
    val span = when {
        m < 60 -> "$m min"
        m < 48 * 60 -> "${m / 60} h"
        else -> "${m / (24 * 60)} days"
    }
    return span + if (ms < 0) " earlier" else " later"
}

/** Inbox of auto-captured transactions: confirm, fix the category in one tap, edit, swipe or discard. */
@Composable
fun ReviewScreen(
    data: AppData,
    onBack: () -> Unit,
    onConfirm: (Txn) -> Unit,
    onConfirmAll: () -> Unit,
    onRecategorize: (Txn, String) -> Unit,
    onEdit: (Txn) -> Unit,
    /** Opens the form for this alert set to "Lent / Borrowed". */
    onLend: (Txn) -> Unit,
    onDelete: (Txn) -> Unit,
    onMatch: (Txn, Txn) -> Unit,
    /** Two captured alerts are the same payment: keep one transaction. */
    onJoin: (Txn, Txn) -> Unit,
    onAddMissed: (MissedAlert) -> Unit,
    onDismissMissed: (MissedAlert) -> Unit,
    onDismissAllMissed: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    // How often each category has been used, for spending and for income, so the usual ones come first.
    val usage = remember(data.txns) {
        data.txns.filter { it.type == TxnType.EXPENSE }.groupingBy { it.category }.eachCount() to
            data.txns.filter { it.type == TxnType.INCOME }.groupingBy { it.category }.eachCount()
    }
    Column(Modifier.fillMaxSize().background(K.bg)) {
        TopBar("Review", onBack) {
            if (data.toReview.isNotEmpty()) TextButton(onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onConfirmAll()
            }) { Text("Confirm all") }
        }
        if (data.toReview.isEmpty() && data.missed.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(40.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("✓", style = MaterialTheme.typography.displaySmall, color = K.accent)
                    Spacer(Modifier.height(8.dp))
                    Text("All caught up", style = MaterialTheme.typography.titleLarge)
                    Text("New bank alerts will show up here.", color = K.dim)
                }
            }
            return@Column
        }
        LazyColumn(
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.navigationBarsPadding(),
        ) {
            if (data.toReview.isNotEmpty()) {
                item(key = "swipe-hint") {
                    Text(
                        "Swipe right to confirm, left to discard",
                        color = K.dim, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
            items(data.toReview, key = { it.id }) { t ->
                val dismissState = rememberSwipeToDismissBoxState(
                    confirmValueChange = { value ->
                        when (value) {
                            SwipeToDismissBoxValue.StartToEnd -> {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onConfirm(t)
                                true
                            }
                            SwipeToDismissBoxValue.EndToStart -> {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onDelete(t)
                                true
                            }
                            SwipeToDismissBoxValue.Settled -> false
                        }
                    },
                )
                SwipeToDismissBox(
                    state = dismissState,
                    modifier = Modifier.animateItem(),
                    backgroundContent = { SwipeBackdrop(dismissState.dismissDirection, confirmLabel = "Confirm", discardLabel = "Discard") },
                ) {
                    Panel {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            EmojiBadge(data.emoji(t.category))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(t.title(), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    listOfNotNull(dayLabel(t.date()), data.accountLabel(t)).joinToString(" · "),
                                    color = K.dim, style = MaterialTheme.typography.bodySmall, maxLines = 1,
                                )
                            }
                            Text(t.signedLabelUi(), style = MaterialTheme.typography.titleMedium.merge(MoneyStyle), color = t.amountColor())
                        }
                        if (!t.rawText.isNullOrBlank()) {
                            Spacer(Modifier.height(12.dp))
                            Text(
                                t.rawText, color = K.dim, style = MaterialTheme.typography.bodySmall, maxLines = 4, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(K.surfaceHi).padding(12.dp),
                            )
                        }
                        val same = remember(t, data.txns) { Dedup.candidates(t, data.txns) }
                        if (same.isNotEmpty()) {
                            Spacer(Modifier.height(12.dp))
                            Label("Already entered this yourself? Tap it to match")
                            Spacer(Modifier.height(8.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                same.forEach { e ->
                                    Chip("🔗  ${e.title()} · ${dayLabel(e.date())}", false, {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onMatch(t, e)
                                    })
                                }
                            }
                        }
                        val repeats = remember(t, data.txns) { Dedup.repeats(t, data.txns) }
                        if (repeats.isNotEmpty()) {
                            Spacer(Modifier.height(12.dp))
                            Label("Same payment alerted twice? Tap the other alert to join them")
                            Spacer(Modifier.height(8.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                repeats.forEach { e ->
                                    val via = if (e.source == Source.SMS) "SMS" else "alert"
                                    Chip("🔗  ${e.title()} · $via ${apart(e.timestamp - t.timestamp)}", false, {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onJoin(t, e)
                                    })
                                }
                            }
                        }
                        if (t.type != TxnType.TRANSFER) {
                            Spacer(Modifier.height(12.dp))
                            val options = if (t.type == TxnType.INCOME) data.incomeCategories else data.expenseCategories
                            // The current guess, then the categories used most, then lending; the rest only on request.
                            var more by remember(t.id) { mutableStateOf(false) }
                            val counts = if (t.type == TxnType.INCOME) usage.second else usage.first
                            val (current, others) = options.partition { it.name == t.category }
                            val ranked = others.sortedByDescending { counts[it.name] ?: 0 }
                            val top = ranked.take(3)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                current.forEach { c ->
                                    Chip("${c.emoji} ${c.name}", true, {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onRecategorize(t, c.name)
                                    })
                                }
                                top.forEach { c ->
                                    Chip("${c.emoji} ${c.name}", false, {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onRecategorize(t, c.name)
                                    })
                                }
                                Chip(if (t.type == TxnType.INCOME) "🤝 Borrowed / repaid" else "🤝 Lent / repaid", false, { onLend(t) })
                                if (more) {
                                    ranked.drop(3).forEach { c ->
                                        Chip("${c.emoji} ${c.name}", false, {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onRecategorize(t, c.name)
                                        })
                                    }
                                } else if (ranked.size > 3) {
                                    Chip("More…", false, { more = true })
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            DangerText("Discard", {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onDelete(t)
                            })
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { onEdit(t) }) { Text("Edit") }
                            Spacer(Modifier.width(6.dp))
                            Button(onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onConfirm(t)
                            }, shape = RoundedCornerShape(14.dp)) { Text("Confirm") }
                        }
                    }
                }
            }
            if (data.missed.isNotEmpty()) {
                item(key = "missed-header") {
                    Column(Modifier.padding(top = 6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Label("Alerts Kosh couldn't read · ${data.missed.size}", Modifier.weight(1f).padding(start = 4.dp))
                            TextButton(onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onDismissAllMissed()
                            }) { Text("Dismiss all") }
                        }
                        Text(
                            "These look like bank alerts about money moving, but Kosh could not work out the details. Add the ones that are real transactions.",
                            color = K.dim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                }
                items(data.missed, key = { "m${it.id}" }) { m ->
                    val dismissState = rememberSwipeToDismissBoxState(
                        confirmValueChange = { value ->
                            if (value == SwipeToDismissBoxValue.EndToStart) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onDismissMissed(m)
                                true
                            } else false
                        },
                    )
                    SwipeToDismissBox(
                        state = dismissState,
                        enableDismissFromStartToEnd = false,
                        modifier = Modifier.animateItem(),
                        backgroundContent = { SwipeBackdrop(dismissState.dismissDirection, confirmLabel = "", discardLabel = "Dismiss") },
                    ) {
                        Panel(padding = 16.dp) {
                            Text(
                                listOfNotNull(m.sender?.takeIf { it.isNotBlank() }, dayLabel(m.timestamp.toLocalDate())).joinToString(" · "),
                                color = K.dim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                m.body, style = MaterialTheme.typography.bodySmall, maxLines = 6, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(K.surfaceHi).padding(12.dp),
                            )
                            Spacer(Modifier.height(10.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                DangerText("Dismiss", {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onDismissMissed(m)
                                })
                                Spacer(Modifier.weight(1f))
                                Button(onClick = { onAddMissed(m) }, shape = RoundedCornerShape(14.dp)) { Text("Add as transaction") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SwipeBackdrop(direction: SwipeToDismissBoxValue, confirmLabel: String, discardLabel: String) {
    val shape = RoundedCornerShape(24.dp)
    val (bg, border, alignment) = when (direction) {
        SwipeToDismissBoxValue.StartToEnd -> Triple(K.pos.copy(alpha = 0.20f), K.pos.copy(alpha = 0.45f), Alignment.CenterStart)
        SwipeToDismissBoxValue.EndToStart -> Triple(K.neg.copy(alpha = 0.20f), K.neg.copy(alpha = 0.45f), Alignment.CenterEnd)
        SwipeToDismissBoxValue.Settled -> Triple(Color.Transparent, Color.Transparent, Alignment.Center)
    }
    Box(
        Modifier.fillMaxSize().clip(shape).background(bg).border(1.dp, border, shape).padding(horizontal = 24.dp),
        contentAlignment = alignment,
    ) {
        when (direction) {
            SwipeToDismissBoxValue.StartToEnd -> Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Check, null, tint = K.pos, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(8.dp))
                Text(confirmLabel, color = K.pos, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
            SwipeToDismissBoxValue.EndToStart -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(discardLabel, color = K.neg, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(8.dp))
                Icon(Icons.Rounded.DeleteOutline, null, tint = K.neg, modifier = Modifier.size(22.dp))
            }
            SwipeToDismissBoxValue.Settled -> {}
        }
    }
}
