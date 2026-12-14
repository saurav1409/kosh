package app.kosh.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.kosh.data.Account
import app.kosh.data.CurrencySpec
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Lets the user switch between isolated currency workspaces (INR, USD, and custom currencies),
 * add or remove custom currencies, or launch a cross-currency transfer.
 */
@Composable
fun CurrencyPickerSheet(
    active: CurrencySpec,
    currencies: List<CurrencySpec>,
    onSelect: (String) -> Unit,
    onAddCustom: (code: String, symbol: String, name: String) -> Unit,
    onRemoveCustom: (String) -> Unit,
    onFxTransfer: () -> Unit,
    onDismiss: () -> Unit,
) {
    var adding by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    var symbol by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }

    Sheet("Currency workspace", onDismiss) {
        Text(
            "Each currency has its own accounts, transactions, budgets and investments. Bank SMS and notifications auto-capture into their matching currency in the background.",
            color = K.dim,
            style = MaterialTheme.typography.bodySmall,
        )

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            currencies.forEach { cur ->
                val isSelected = cur.code == active.code
                val shape = RoundedCornerShape(16.dp)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(if (isSelected) K.accent.copy(alpha = 0.14f) else K.surfaceHi)
                        .border(1.dp, if (isSelected) K.accent else K.line, shape)
                        .clickable {
                            onSelect(cur.code)
                            onDismiss()
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(38.dp).clip(CircleShape).background(if (isSelected) K.accent else K.surface),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            cur.symbol,
                            color = if (isSelected) K.onAccent else K.text,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleSmall,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(cur.code, fontWeight = FontWeight.SemiBold)
                        Text(cur.name, color = K.dim, style = MaterialTheme.typography.bodySmall)
                    }
                    if (isSelected) {
                        Icon(Icons.Rounded.Check, "Selected", tint = K.accent, modifier = Modifier.size(20.dp))
                    } else if (cur.custom) {
                        IconButton(onClick = { onRemoveCustom(cur.code) }, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Rounded.Close, "Remove ${cur.code}", tint = K.dim, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }

        if (!adding) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("＋ Custom currency", false, { adding = true })
            }
        }
        AnimatedVisibility(visible = adding) {
            Panel(padding = 14.dp, color = K.surfaceHi) {
                Label("Add custom currency")
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Field("Code (e.g. EUR)", code, { code = it.uppercase(Locale.ENGLISH).filter(Char::isLetter).take(5) }, Modifier.weight(1f))
                    Field("Symbol (e.g. €)", symbol, { symbol = it.take(4) }, Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                Field("Name (optional)", name, { name = it })
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton(
                        "Add & switch",
                        enabled = code.trim().length in 2..5 && symbol.trim().isNotEmpty(),
                        onClick = {
                            onAddCustom(code.trim(), symbol.trim(), name.trim())
                            onDismiss()
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        Divider()
        OutlinedButton(
            onClick = {
                onDismiss()
                onFxTransfer()
            },
            modifier = Modifier.fillMaxWidth().height(50.dp),
            shape = RoundedCornerShape(16.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, K.line),
        ) {
            Icon(Icons.Rounded.SwapHoriz, null, tint = K.accent, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("Transfer between currencies", color = K.text, fontWeight = FontWeight.SemiBold)
        }
    }
}

/**
 * Transfers an amount between accounts in two different currency workspaces at a user-specified
 * exchange rate and optional transaction charges (logged as an expense in the source workspace).
 */
@Composable
fun CrossCurrencyTransferSheet(
    active: CurrencySpec,
    currencies: List<CurrencySpec>,
    loadAccounts: suspend (String) -> List<Account>,
    onTransfer: (
        fromCode: String,
        fromAccountId: Long,
        toCode: String,
        toAccountId: Long,
        sentAmount: Double,
        receivedAmount: Double,
        rateLabel: String,
        feeAmount: Double,
        timestamp: Long,
        note: String,
    ) -> Unit,
    onDismiss: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    var fromCode by remember { mutableStateOf(active.code) }
    var toCode by remember {
        mutableStateOf(currencies.firstOrNull { it.code != active.code }?.code ?: CurrencySpec.USD.code)
    }

    val fromSpec = currencies.firstOrNull { it.code == fromCode } ?: CurrencySpec.INR
    val toSpec = currencies.firstOrNull { it.code == toCode } ?: CurrencySpec.USD

    var fromAccounts by remember { mutableStateOf<List<Account>>(emptyList()) }
    var toAccounts by remember { mutableStateOf<List<Account>>(emptyList()) }
    var fromAccountId by remember { mutableStateOf<Long?>(null) }
    var toAccountId by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(fromCode) {
        val list = loadAccounts(fromCode)
        fromAccounts = list
        fromAccountId = list.firstOrNull()?.id
    }
    LaunchedEffect(toCode) {
        val list = loadAccounts(toCode)
        toAccounts = list
        toAccountId = list.firstOrNull()?.id
    }

    // Default quote direction: "1 USD = X INR" when sending INR -> non-INR; else "1 From = X To"
    var quoteTargetInSource by remember(fromCode, toCode) { mutableStateOf(fromCode == CurrencySpec.INR.code) }
    var sentStr by remember { mutableStateOf("") }
    var rateStr by remember { mutableStateOf("") }
    var receivedStr by remember { mutableStateOf("") }
    var feeStr by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var ts by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var pickDate by remember { mutableStateOf(false) }

    fun fmtPlain(v: Double, decimals: Int = 2): String {
        if (v <= 0.0 || v.isNaN() || v.isInfinite()) return ""
        return String.format(Locale.ENGLISH, "%.${decimals}f", v).trimEnd('0').trimEnd('.')
    }

    fun recalcReceived(sentText: String, rateText: String, targetInSource: Boolean) {
        val s = sentText.toDoubleOrNull()
        val r = rateText.toDoubleOrNull()
        if (s != null && s > 0 && r != null && r > 0) {
            val rec = if (targetInSource) s / r else s * r
            receivedStr = fmtPlain(rec, 2)
        }
    }

    fun recalcRate(sentText: String, recText: String, targetInSource: Boolean) {
        val s = sentText.toDoubleOrNull()
        val rec = recText.toDoubleOrNull()
        if (s != null && s > 0 && rec != null && rec > 0) {
            val r = if (targetInSource) s / rec else rec / s
            rateStr = fmtPlain(r, 4)
        }
    }

    val sentVal = sentStr.toDoubleOrNull() ?: 0.0
    val recVal = receivedStr.toDoubleOrNull() ?: 0.0
    val feeVal = feeStr.toDoubleOrNull() ?: 0.0
    val canSave = fromCode != toCode && fromAccountId != null && toAccountId != null && sentVal > 0.0 && recVal > 0.0

    val dateLabel = remember(ts) {
        Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault()).toLocalDate()
            .format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH))
    }

    Sheet(
        title = "Cross-currency transfer",
        onDismiss = onDismiss,
        footer = {
            PrimaryButton(
                "Transfer",
                enabled = canSave,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    val r = rateStr.toDoubleOrNull()
                    val rateLabel = if (r != null && r > 0) {
                        if (quoteTargetInSource) "1 ${toSpec.code} = ${fmtPlain(r, 4)} ${fromSpec.code}"
                        else "1 ${fromSpec.code} = ${fmtPlain(r, 4)} ${toSpec.code}"
                    } else ""
                    onTransfer(fromCode, fromAccountId!!, toCode, toAccountId!!, sentVal, recVal, rateLabel, feeVal, ts, note)
                    onDismiss()
                },
            )
        },
    ) {
        Label("From currency")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            currencies.forEach { c ->
                Chip("${c.symbol} ${c.code}", fromCode == c.code, {
                    fromCode = c.code
                    if (toCode == c.code) {
                        toCode = currencies.firstOrNull { it.code != c.code }?.code ?: toCode
                    }
                })
            }
        }
        if (fromAccounts.isEmpty()) {
            Text(
                "No accounts in ${fromSpec.code} yet. Switch to ${fromSpec.code} and add an account under Wealth first.",
                color = K.neg,
                style = MaterialTheme.typography.bodySmall,
            )
        } else {
            Label("From account (${fromSpec.code})")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                fromAccounts.forEach { a -> Chip(a.name, fromAccountId == a.id, { fromAccountId = a.id }) }
            }
        }

        Label("To currency")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            currencies.filter { it.code != fromCode }.forEach { c ->
                Chip("${c.symbol} ${c.code}", toCode == c.code, { toCode = c.code })
            }
        }
        if (toAccounts.isEmpty()) {
            Text(
                "No accounts in ${toSpec.code} yet. Switch to ${toSpec.code} and add an account under Wealth first.",
                color = K.neg,
                style = MaterialTheme.typography.bodySmall,
            )
        } else {
            Label("To account (${toSpec.code})")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                toAccounts.forEach { a -> Chip(a.name, toAccountId == a.id, { toAccountId = a.id }) }
            }
        }

        Field(
            "Amount sent (${fromSpec.code})",
            sentStr,
            { v ->
                sentStr = v
                recalcReceived(v, rateStr, quoteTargetInSource)
            },
            number = true,
            prefix = fromSpec.symbol,
        )

        Row(verticalAlignment = Alignment.CenterVertically) {
            Label("Exchange rate", Modifier.weight(1f))
            Chip(
                if (quoteTargetInSource) "1 ${toSpec.code} → ${fromSpec.code}" else "1 ${fromSpec.code} → ${toSpec.code}",
                false,
                {
                    quoteTargetInSource = !quoteTargetInSource
                    recalcRate(sentStr, receivedStr, quoteTargetInSource)
                },
            )
        }
        Field(
            if (quoteTargetInSource) "1 ${toSpec.code} in ${fromSpec.code}" else "1 ${fromSpec.code} in ${toSpec.code}",
            rateStr,
            { v ->
                rateStr = v
                recalcReceived(sentStr, v, quoteTargetInSource)
            },
            number = true,
        )

        Field(
            "Amount received (${toSpec.code})",
            receivedStr,
            { v ->
                receivedStr = v
                recalcRate(sentStr, v, quoteTargetInSource)
            },
            number = true,
            prefix = toSpec.symbol,
        )

        Field(
            "Transaction charges (optional, ${fromSpec.code})",
            feeStr,
            { feeStr = it },
            number = true,
            prefix = fromSpec.symbol,
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Label("Date", Modifier.weight(1f))
            Chip(dateLabel, false, { pickDate = true })
        }

        Field("Note (optional)", note, { note = it })

        if (canSave) {
            val fromName = fromAccounts.firstOrNull { it.id == fromAccountId }?.name ?: fromSpec.code
            val toName = toAccounts.firstOrNull { it.id == toAccountId }?.name ?: toSpec.code
            Panel(padding = 14.dp, color = K.surfaceHi) {
                Label("Summary")
                Spacer(Modifier.height(6.dp))
                val totalOut = sentVal + feeVal
                Text(
                    "$fromName (${fromSpec.code}): −${money(totalOut, fromSpec)}" +
                        if (feeVal > 0.004) " (${money(sentVal, fromSpec)} + ${money(feeVal, fromSpec)} fee)" else "",
                    style = MaterialTheme.typography.bodySmall.merge(MoneyStyle),
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    "$toName (${toSpec.code}): +${money(recVal, toSpec)}",
                    color = K.pos,
                    style = MaterialTheme.typography.bodySmall.merge(MoneyStyle),
                )
            }
        }
    }

    if (pickDate) {
        DayPicker(ts, { picked -> ts = picked }) { pickDate = false }
    }
}

/**
 * Email + password sign-in / account creation and sync controls for the Kosh desktop web app.
 */
@Composable
fun CloudSyncSheet(
    status: app.kosh.data.CloudSync.Status,
    onSignIn: suspend (String, String) -> String?,
    onSignUp: suspend (String, String) -> String?,
    onResetPassword: suspend (String) -> String? = { null },
    onSyncNow: () -> Unit,
    onSignOut: () -> Unit,
    onDismiss: () -> Unit,
    onVaultPassphrase: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var mode by remember { mutableIntStateOf(0) } // 0 = Sign in, 1 = Create account
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    Sheet("Desktop Web Sync", onDismiss) {
        if (status.signedIn) {
            Panel(padding = 14.dp, color = K.surfaceHi) {
                Label("Connected account")
                Spacer(Modifier.height(4.dp))
                Text(status.email ?: status.uid ?: "", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                val syncNote = when {
                    status.syncing -> "Syncing now…"
                    status.lastSyncedAt > 0L -> {
                        val fmt = java.time.Instant.ofEpochMilli(status.lastSyncedAt)
                            .atZone(java.time.ZoneId.systemDefault())
                            .format(DateTimeFormatter.ofPattern("d MMM, h:mm a", Locale.ENGLISH))
                        "Last synced $fmt"
                    }
                    else -> "Auto-sync is on"
                }
                Text(syncNote, color = K.pos, style = MaterialTheme.typography.bodySmall)
                status.error?.let {
                    Spacer(Modifier.height(4.dp))
                    Text(it, color = K.neg, style = MaterialTheme.typography.bodySmall)
                }
            }
            Text(
                "Open https://moneymatetracked.web.app on your desktop browser and sign in with the same email to view and edit all your currencies in real time.",
                color = K.dim,
                style = MaterialTheme.typography.bodySmall,
            )
            Panel(padding = 14.dp, color = K.surfaceHi, onClick = onVaultPassphrase) {
                Label("Vault")
                Spacer(Modifier.height(4.dp))
                Text(
                    when (status.vault) {
                        app.kosh.data.VaultSync.ON -> "Synced, locked with your vault passphrase"
                        app.kosh.data.VaultSync.NEEDS_PASSPHRASE -> "Locked on another device. Tap to enter its passphrase"
                        app.kosh.data.VaultSync.NO_PASSPHRASE -> "Not synced. Tap to set a vault passphrase"
                        app.kosh.data.VaultSync.OFF -> "Checking…"
                    },
                    color = if (status.vault == app.kosh.data.VaultSync.ON) K.pos else K.text,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            PrimaryButton(if (status.syncing) "Syncing…" else "Sync now", enabled = !status.syncing, onClick = onSyncNow)
            DangerText("Sign out", {
                onSignOut()
                onDismiss()
            }, Modifier.align(Alignment.CenterHorizontally))
        } else {
            Text(
                "Sign in or create a free account to sync your Kosh data to https://moneymatetracked.web.app on desktop. Your phone stays offline-first.",
                color = K.dim,
                style = MaterialTheme.typography.bodySmall,
            )
            Segments(listOf("Sign in", "Create account"), mode) { mode = it; error = null }
            Field("Email", email, { email = it; error = null })
            OutlinedTextField(
                value = password,
                onValueChange = { password = it; error = null },
                label = { Text("Password (6+ characters)") },
                singleLine = true,
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            error?.let { Text(it, color = K.neg, style = MaterialTheme.typography.bodySmall) }
            PrimaryButton(
                if (busy) "Please wait…" else if (mode == 0) "Sign in & sync" else "Create account & sync",
                enabled = !busy && email.contains("@") && password.length >= 6,
                onClick = {
                    busy = true
                    error = null
                    scope.launch {
                        val err = if (mode == 0) onSignIn(email, password) else onSignUp(email, password)
                        busy = false
                        if (err != null) error = err else onDismiss()
                    }
                },
            )
            if (mode == 0) {
                TextButton(
                    onClick = {
                        if (!email.contains("@")) {
                            error = "Enter your email first"
                            return@TextButton
                        }
                        busy = true
                        error = null
                        scope.launch {
                            val err = onResetPassword(email)
                            busy = false
                            if (err != null) error = err
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) {
                    Text("Forgot password? Send reset email", color = K.dim)
                }
            }
        }
    }
}

/**
 * Sets the vault passphrase. The vault is sealed with it before it leaves the phone (cloud sync and backup
 * files), so only someone who knows it can read the vault. It is never stored or sent anywhere, and it
 * cannot be recovered: forgetting it means the synced and backed-up copies of the vault cannot be opened.
 */
@Composable
fun VaultPassphraseSheet(
    alreadySet: Boolean,
    /** The cloud already has a vault sealed on another device: the same passphrase must be entered. */
    existing: Boolean,
    onSet: suspend (String) -> String?,
    onChange: (suspend (String, String) -> String?)? = null,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var changing by remember { mutableStateOf(false) }
    var currentPass by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val hide = androidx.compose.ui.text.input.PasswordVisualTransformation()
    Sheet(
        when {
            existing -> "Unlock your synced vault"
            changing -> "Change vault passphrase"
            else -> "Vault passphrase"
        },
        onDismiss,
    ) {
        Text(
            when {
                existing -> "Your vault was locked with a passphrase on another device. Enter the same passphrase to sync it here."
                changing -> "Enter your current passphrase and a new one. Your cloud vault will be re-sealed with a fresh key, and any open web tabs will ask for the new passphrase."
                alreadySet -> "A vault passphrase is already set on this phone, and your vault is synced and backed up locked with it."
                else -> "Your vault is locked with this passphrase before it is synced or saved in a backup, so nobody else can read it — not even the cloud service. " +
                    "Use the same passphrase on your other devices and on the web. It can't be recovered if you forget it."
            },
            color = K.dim, style = MaterialTheme.typography.bodySmall,
        )
        if (!alreadySet || existing) {
            OutlinedTextField(
                value = pass, onValueChange = { pass = it; error = null }, singleLine = true,
                label = { Text("Passphrase (8+ characters)") }, visualTransformation = hide,
                shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth(),
            )
            if (!existing) OutlinedTextField(
                value = again, onValueChange = { again = it; error = null }, singleLine = true,
                label = { Text("Type it again") }, visualTransformation = hide,
                shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth(),
            )
            error?.let { Text(it, color = K.neg, style = MaterialTheme.typography.bodySmall) }
            PrimaryButton(
                if (busy) "Please wait…" else if (existing) "Unlock vault" else "Set passphrase",
                enabled = !busy && pass.length >= 8 && (existing || pass == again),
                onClick = {
                    busy = true
                    scope.launch {
                        val err = onSet(pass)
                        busy = false
                        if (err != null) error = err else onDismiss()
                    }
                },
            )
            if (!existing && again.isNotEmpty() && pass != again) Text("The two don't match", color = K.neg, style = MaterialTheme.typography.bodySmall)
        } else if (changing && onChange != null) {
            OutlinedTextField(
                value = currentPass, onValueChange = { currentPass = it; error = null }, singleLine = true,
                label = { Text("Current passphrase") }, visualTransformation = hide,
                shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = pass, onValueChange = { pass = it; error = null }, singleLine = true,
                label = { Text("New passphrase (8+ characters)") }, visualTransformation = hide,
                shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = again, onValueChange = { again = it; error = null }, singleLine = true,
                label = { Text("Type new passphrase again") }, visualTransformation = hide,
                shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth(),
            )
            error?.let { Text(it, color = K.neg, style = MaterialTheme.typography.bodySmall) }
            if (again.isNotEmpty() && pass != again) Text("The two new passphrases don't match", color = K.neg, style = MaterialTheme.typography.bodySmall)
            PrimaryButton(
                if (busy) "Re-sealing vault…" else "Update passphrase",
                enabled = !busy && currentPass.isNotEmpty() && pass.length >= 8 && pass == again,
                onClick = {
                    busy = true
                    error = null
                    scope.launch {
                        val err = onChange(currentPass, pass)
                        busy = false
                        if (err != null) error = err else onDismiss()
                    }
                },
            )
        } else {
            if (onChange != null) {
                OutlinedButton(
                    onClick = { changing = true },
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(16.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, K.line),
                ) {
                    Text("Change passphrase", color = K.text, fontWeight = FontWeight.SemiBold)
                }
            }
            PrimaryButton("Done", onClick = onDismiss)
        }
    }
}
