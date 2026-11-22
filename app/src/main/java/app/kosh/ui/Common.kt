package app.kosh.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kosh.data.AppData
import app.kosh.data.Source
import app.kosh.data.Txn
import app.kosh.data.TxnType
import app.kosh.data.tagList

@Composable
fun Panel(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    padding: Dp = 18.dp,
    color: Color = K.surface,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(24.dp)
    var m = modifier.clip(shape).background(color).border(1.dp, K.line, shape)
    if (onClick != null) m = m.clickable(onClick = onClick)
    Column(m.padding(padding), content = content)
}

@Composable
fun Label(text: String, modifier: Modifier = Modifier, color: Color = K.dim) {
    Text(text.uppercase(), modifier, style = MaterialTheme.typography.labelSmall, color = color)
}

@Composable
fun SectionHeader(title: String, action: String? = null, onAction: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Label(title, Modifier.weight(1f).padding(start = 4.dp))
        if (action != null) {
            Text(
                action, color = K.accent, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clip(CircleShape).clickable(onClick = onAction).padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
fun EmojiBadge(emoji: String, size: Dp = 42.dp, color: Color = K.surfaceHi) {
    Box(Modifier.size(size).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
        Text(emoji, fontSize = (size.value * 0.45f).sp)
    }
}

@Composable
fun Chip(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Text(
        text,
        color = if (selected) K.onAccent else K.text,
        style = MaterialTheme.typography.labelLarge,
        maxLines = 1,
        modifier = modifier
            .clip(CircleShape)
            .background(if (selected) K.accent else K.surfaceHi)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
    )
}

@Composable
fun Divider() = Box(Modifier.fillMaxWidth().height(1.dp).background(K.line))

/** A thin rounded progress bar. */
@Composable
fun Meter(fraction: Float, color: Color, modifier: Modifier = Modifier, height: Dp = 6.dp) {
    Box(modifier.fillMaxWidth().height(height).clip(CircleShape).background(K.surfaceHi)) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().clip(CircleShape).background(color))
    }
}

fun Txn.signedLabel(): String = when (type) {
    TxnType.EXPENSE -> "−" + money(amount)
    TxnType.INCOME -> "+" + money(amount)
    TxnType.TRANSFER -> money(amount)
}

@Composable
fun Txn.amountColor(): Color = when (type) {
    TxnType.EXPENSE -> K.text
    TxnType.INCOME -> K.pos
    TxnType.TRANSFER -> K.dim
}

fun Txn.title(): String = note.ifBlank { category }

fun AppData.accountLabel(t: Txn): String? = when {
    t.type == TxnType.TRANSFER -> listOfNotNull(
        t.accountId?.let { accountMap[it]?.name }, t.toAccountId?.let { accountMap[it]?.name },
    ).joinToString(" → ").ifBlank { null }
    else -> t.accountId?.let { accountMap[it]?.name }
}

@Composable
fun TxnRow(t: Txn, data: AppData, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EmojiBadge(data.emoji(t.category))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    t.title(), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                )
                if (!t.reviewed) {
                    Spacer(Modifier.width(6.dp))
                    Box(Modifier.size(7.dp).clip(CircleShape).background(K.accent))
                }
            }
            val sub = listOfNotNull(
                t.category.takeIf { t.note.isNotBlank() },
                data.accountLabel(t),
                "auto".takeIf { t.source == Source.SMS || t.source == Source.NOTIFICATION },
                "📎 proof".takeIf { t.photo != null },
                t.tagList().joinToString(" ") { "#$it" }.ifEmpty { null },
            ).joinToString(" · ")
            if (sub.isNotEmpty()) {
                Text(sub, style = MaterialTheme.typography.bodySmall, color = K.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.width(10.dp))
        Text(t.signedLabel(), style = MaterialTheme.typography.bodyLarge.merge(MoneyStyle), color = t.amountColor())
    }
}

@Composable
fun TopBar(title: String, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(start = 6.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = K.text) }
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).padding(start = 4.dp))
        actions()
    }
}

@Composable
fun Sheet(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = K.surface,
        contentColor = K.text,
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            content()
        }
    }
}

@Composable
fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier.fillMaxWidth(),
    number: Boolean = false,
    prefix: String? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { v -> onChange(if (number) v.filter { it.isDigit() || it == '.' } else v) },
        modifier = modifier,
        label = { Text(label) },
        singleLine = true,
        shape = RoundedCornerShape(16.dp),
        prefix = prefix?.let { p -> { Text(p) } },
        keyboardOptions = KeyboardOptions(
            keyboardType = if (number) KeyboardType.Decimal else KeyboardType.Text,
            capitalization = KeyboardCapitalization.Sentences,
        ),
    )
}

@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(
        onClick = onClick, enabled = enabled, shape = RoundedCornerShape(18.dp),
        modifier = modifier.fillMaxWidth().height(54.dp),
    ) { Text(text, style = MaterialTheme.typography.titleMedium) }
}

@Composable
fun DangerText(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(onClick = onClick, modifier = modifier) { Text(text, color = K.neg) }
}

@Composable
fun EmptyNote(text: String) {
    Text(
        text, color = K.dim, style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp, horizontal = 4.dp),
    )
}

/** A plain number for editing: "1200" rather than "1200.0", and never more than two decimals. */
fun Double.editable(): String {
    val r = Math.round(this * 100) / 100.0
    return if (r == 0.0) "" else if (r % 1.0 == 0.0) r.toLong().toString() else java.math.BigDecimal.valueOf(r).toPlainString()
}

private val monthYear = java.time.format.DateTimeFormatter.ofPattern("MMM yyyy", java.util.Locale.ENGLISH)

/** ‹ Nov 2026 › — steps through months, never past the current one. */
@Composable
fun MonthSwitcher(month: java.time.YearMonth, onMonth: (java.time.YearMonth) -> Unit) {
    val now = java.time.YearMonth.now()
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onMonth(month.minusMonths(1)) }, modifier = Modifier.size(40.dp)) {
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Previous month", tint = K.text)
        }
        Text(month.format(monthYear), style = MaterialTheme.typography.titleMedium)
        IconButton(onClick = { onMonth(month.plusMonths(1)) }, enabled = month < now, modifier = Modifier.size(40.dp)) {
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "Next month", tint = if (month < now) K.text else K.line)
        }
    }
}
