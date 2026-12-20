package app.kosh.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import app.kosh.data.AppData
import app.kosh.data.Source
import app.kosh.data.Txn
import app.kosh.data.TxnType
import app.kosh.data.tagList
import app.kosh.data.warrantyInfo

@Composable
fun Panel(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    padding: Dp = 18.dp,
    color: Color = K.surface,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(24.dp)
    val base = if (onClick != null) {
        val interaction = remember { MutableInteractionSource() }
        val pressed by interaction.collectIsPressedAsState()
        val scale by animateFloatAsState(
            targetValue = if (pressed) 0.985f else 1f,
            animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
            label = "panelScale",
        )
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape).background(color).border(1.dp, K.line, shape)
            .clickable(interactionSource = interaction, indication = ripple(), onClick = onClick)
    } else {
        modifier.clip(shape).background(color).border(1.dp, K.line, shape)
    }
    Column(base.padding(padding), content = content)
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
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "chipScale",
    )
    val bg by animateColorAsState(if (selected) K.accent else K.surfaceHi, tween(180), label = "chipBg")
    val fg by animateColorAsState(if (selected) K.onAccent else K.text, tween(180), label = "chipFg")
    Box(
        modifier = modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .defaultMinSize(minHeight = 40.dp)
            .clip(CircleShape)
            .background(bg)
            .clickable(interactionSource = interaction, indication = ripple(), onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = fg,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
        )
    }
}

/**
 * Smoothly counts a currency figure from its previous value to [amount] with full Double precision,
 * and cross-fades cleanly when discreet/privacy mode is toggled.
 */
@Composable
fun AnimatedMoney(
    amount: Double,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
    textAlign: TextAlign? = null,
    roundToInt: Boolean = false,
) {
    val hidden = LocalPrivate.current
    val cur = LocalCurrency.current
    var from by remember { mutableDoubleStateOf(amount) }
    var displayed by remember { mutableDoubleStateOf(amount) }
    val progress = remember { Animatable(1f) }

    LaunchedEffect(amount) {
        if (kotlin.math.abs(amount - displayed) < 0.005) {
            displayed = amount
            from = amount
            return@LaunchedEffect
        }
        from = displayed
        progress.snapTo(0f)
        progress.animateTo(1f, tween(360, easing = FastOutSlowInEasing)) {
            displayed = from + (amount - from) * value
        }
        displayed = amount
        from = amount
    }

    AnimatedContent(
        targetState = hidden,
        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
        label = "privacyFade",
        modifier = modifier,
    ) { isPrivate ->
        val text = if (isPrivate) "${cur.symbol}••••" else money(if (roundToInt) Math.rint(displayed) else displayed, cur)
        FittedText(
            text = text,
            style = style,
            color = color,
            fontWeight = fontWeight,
            textAlign = textAlign,
        )
    }
}

/** Gentle breathing dot for pending alerts / unread indicators. */
@Composable
fun PulseDot(color: Color = K.accent, size: Dp = 8.dp, modifier: Modifier = Modifier) {
    val inf = rememberInfiniteTransition(label = "pulse")
    val scale by inf.animateFloat(
        initialValue = 0.88f,
        targetValue = 1.18f,
        animationSpec = infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "pulseScale",
    )
    val alpha by inf.animateFloat(
        initialValue = 0.65f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "pulseAlpha",
    )
    Box(
        modifier
            .size(size)
            .graphicsLayer { scaleX = scale; scaleY = scale; this.alpha = alpha }
            .clip(CircleShape)
            .background(color),
    )
}

/** Single-line text (ideal for currency figures) that shrinks gently if a large figure or font scale would clip. */
@Composable
fun FittedText(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
    textAlign: TextAlign? = null,
) {
    var scale by remember(text, style.fontSize) { mutableFloatStateOf(1f) }
    Text(
        text = text,
        modifier = modifier,
        color = color,
        fontWeight = fontWeight,
        textAlign = textAlign,
        style = if (scale < 1f && style.fontSize.isSpecified) style.copy(fontSize = style.fontSize * scale) else style,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { res ->
            if (res.didOverflowWidth && scale > 0.68f) {
                scale = (scale * 0.9f).coerceAtLeast(0.68f)
            }
        },
    )
}

/** Keeps digits and at most one decimal point (with up to [maxDecimals] fractional digits). */
fun cleanDecimal(input: String, maxLen: Int = 12, maxDecimals: Int = 2): String {
    val out = StringBuilder()
    var dot = false
    var frac = 0
    for (c in input) {
        if (out.length >= maxLen) break
        when {
            c.isDigit() -> {
                if (!dot || frac < maxDecimals) {
                    out.append(c)
                    if (dot) frac++
                }
            }
            c == '.' && !dot && maxDecimals > 0 -> {
                dot = true
                out.append(c)
            }
        }
    }
    return out.toString()
}

@Composable
fun Divider() = Box(Modifier.fillMaxWidth().height(1.dp).background(K.line))

/** A thin rounded progress bar that smoothly animates value and tone changes. */
@Composable
fun Meter(fraction: Float, color: Color, modifier: Modifier = Modifier, height: Dp = 6.dp) {
    val fill by animateFloatAsState(
        targetValue = fraction.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
        label = "meterFill",
    )
    val tint by animateColorAsState(
        targetValue = color,
        animationSpec = tween(durationMillis = 260),
        label = "meterColor",
    )
    Box(modifier.fillMaxWidth().height(height).clip(CircleShape).background(K.surfaceHi)) {
        Box(Modifier.fillMaxWidth(fill).fillMaxHeight().clip(CircleShape).background(tint))
    }
}

fun Txn.signedLabel(): String = when (type) {
    TxnType.EXPENSE -> "−" + money(amount)
    TxnType.INCOME -> "+" + money(amount)
    TxnType.TRANSFER -> money(amount)
}

@Composable
fun Txn.signedLabelUi(): String {
    val cur = LocalCurrency.current
    return if (LocalPrivate.current) {
        when (type) {
            TxnType.EXPENSE -> "−${cur.symbol}••••"
            TxnType.INCOME -> "+${cur.symbol}••••"
            TxnType.TRANSFER -> "${cur.symbol}••••"
        }
    } else when (type) {
        TxnType.EXPENSE -> "−" + money(amount, cur)
        TxnType.INCOME -> "+" + money(amount, cur)
        TxnType.TRANSFER -> money(amount, cur)
    }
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
                t.warrantyInfo()?.shortBadge(),
                t.tagList().joinToString(" ") { "#$it" }.ifEmpty { null },
            ).joinToString(" · ")
            if (sub.isNotEmpty()) {
                Text(sub, style = MaterialTheme.typography.bodySmall, color = K.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.width(10.dp))
        Text(t.signedLabelUi(), style = MaterialTheme.typography.bodyLarge.merge(MoneyStyle), color = t.amountColor())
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
fun Sheet(
    title: String,
    onDismiss: () -> Unit,
    headerAction: (@Composable RowScope.() -> Unit)? = null,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = K.surface,
        contentColor = K.text,
    ) {
        Column(Modifier.fillMaxWidth().imePadding()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                headerAction?.invoke(this)
            }
            val blockSheetDrag = remember {
                object : NestedScrollConnection {
                    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset = available
                    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity = available
                }
            }
            Column(
                Modifier.fillMaxWidth()
                    .weight(1f, fill = false)
                    .nestedScroll(blockSheetDrag)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(top = 14.dp, bottom = if (footer == null) 28.dp else 18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                content = content,
            )
            if (footer != null) {
                Divider()
                Column(
                    Modifier.fillMaxWidth().background(K.surface).padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    content = footer,
                )
            }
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
    val curSym = LocalCurrency.current.symbol
    OutlinedTextField(
        value = value,
        onValueChange = { v -> onChange(if (number) cleanDecimal(v, maxDecimals = if (prefix == curSym || prefix == "₹") 2 else 4) else v) },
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
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.97f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "btnScale",
    )
    Button(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interaction,
        shape = RoundedCornerShape(18.dp),
        modifier = modifier.graphicsLayer { scaleX = scale; scaleY = scale }.fillMaxWidth().height(54.dp),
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
        IconButton(onClick = { onMonth(month.minusMonths(1)) }, modifier = Modifier.size(48.dp)) {
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Previous month", tint = K.text)
        }
        AnimatedContent(
            targetState = month,
            transitionSpec = {
                val dir = if (targetState > initialState) 1 else -1
                (slideInHorizontally(tween(200)) { dir * it / 2 } + fadeIn(tween(180))) togetherWith
                    (slideOutHorizontally(tween(180)) { -dir * it / 2 } + fadeOut(tween(140)))
            },
            label = "monthLabel",
        ) { m ->
            Text(m.format(monthYear), style = MaterialTheme.typography.titleMedium)
        }
        IconButton(onClick = { onMonth(month.plusMonths(1)) }, enabled = month < now, modifier = Modifier.size(48.dp)) {
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "Next month", tint = if (month < now) K.text else K.line)
        }
    }
}
