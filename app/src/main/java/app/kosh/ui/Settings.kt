package app.kosh.ui

import android.appwidget.AppWidgetProvider
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kosh.AutoBackup
import app.kosh.BudgetWidget
import app.kosh.KoshDashboardWidget
import app.kosh.KoshWidget
import app.kosh.data.AppData
import app.kosh.data.BudgetStatus
import app.kosh.data.Forecast
import app.kosh.data.toLocalDate
import app.kosh.data.Category
import app.kosh.data.Repo
import app.kosh.data.Special
import app.kosh.data.TxnType
import app.kosh.data.date
import java.time.LocalDate
import java.time.YearMonth

@Composable
fun SettingsScreen(
    data: AppData,
    smsOn: Boolean,
    notifOn: Boolean,
    scanning: Boolean,
    themeMode: ThemeMode,
    onTheme: (ThemeMode) -> Unit,
    discreet: Boolean,
    onToggleDiscreet: () -> Unit,
    appLockOn: Boolean,
    canLock: Boolean,
    onToggleAppLock: () -> Unit,
    onBack: () -> Unit,
    onEnableSms: () -> Unit,
    onScan: (Int) -> Unit,
    onNotifSettings: () -> Unit,
    onCategories: () -> Unit,
    onRecurring: () -> Unit,
    onRules: () -> Unit,
    remindersOn: Boolean,
    onAllowReminders: () -> Unit,
    onImport: () -> Unit,
    onExport: () -> Unit,
    backup: AutoBackup.Info,
    onBackupFolder: () -> Unit,
    onBackupNow: () -> Unit,
    onBackupOff: () -> Unit,
    onWipe: () -> Unit,
    onCurrency: () -> Unit = {},
    onFxTransfer: () -> Unit = {},
    cloudStatus: app.kosh.data.CloudSync.Status = app.kosh.data.CloudSync.Status(),
    onCloudSync: () -> Unit = {},
    vaultPassphraseSet: Boolean = false,
    onVaultPassphrase: () -> Unit = {},
    vaultCount: Int = 0,
    onVault: () -> Unit = {},
    onPinWidget: (Class<out AppWidgetProvider>, String) -> Unit = { _, _ -> },
    listState: LazyListState = rememberLazyListState(),
) {
    var confirmWipe by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(K.bg)) {
        TopBar("Settings", onBack)
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.navigationBarsPadding(),
        ) {
            item { SectionHeader("Automatic tracking") }
            item {
                Panel {
                    StatusLine("Bank SMS", smsOn)
                    Text(
                        "Debits and credits in your bank's SMS alerts are logged as they arrive. Everything is read and stored on this phone only.",
                        color = K.dim, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp),
                    )
                    Spacer(Modifier.height(12.dp))
                    if (!smsOn) {
                        Button(onClick = onEnableSms, shape = RoundedCornerShape(14.dp)) { Text("Allow SMS access") }
                    } else if (scanning) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                            Text("Reading your inbox…", color = K.dim)
                        }
                    } else {
                        Label("Pull in older alerts from the last")
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Chip("30 days", false, { onScan(30) })
                            Chip("3 months", false, { onScan(90) })
                            Chip("1 year", false, { onScan(365) })
                        }
                    }
                }
            }
            item {
                Panel {
                    StatusLine("E-mail and app alerts", notifOn)
                    Text(
                        "With notification access, Kosh also picks up transaction alerts your bank sends by e-mail (through your mail app's notification) and alerts from banking and UPI apps. The same payment seen twice is only counted once.",
                        color = K.dim, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp),
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(onClick = onNotifSettings, shape = RoundedCornerShape(14.dp)) {
                        Text(if (notifOn) "Manage notification access" else "Allow notification access")
                    }
                }
            }

            item {
                Panel {
                    StatusLine("Reminders", remindersOn)
                    Text(
                        "A notification when a credit card bill is due (3 days before, the day before and on the day), when an investment is about to mature, and when a category's budget is nearly or fully used.",
                        color = K.dim, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp),
                    )
                    if (!remindersOn) {
                        Spacer(Modifier.height(12.dp))
                        OutlinedButton(onClick = onAllowReminders, shape = RoundedCornerShape(14.dp)) { Text("Allow notifications") }
                    }
                }
            }

            item { SectionHeader("Desktop Web Sync") }
            item {
                val sub = when {
                    !cloudStatus.signedIn -> "Sign in to view & edit on desktop (moneymatetracked.web.app)"
                    cloudStatus.syncing -> "${cloudStatus.email} · Syncing…"
                    else -> "${cloudStatus.email} · Connected"
                }
                Panel(padding = 0.dp) {
                    NavRow("Cloud Sync & Web Access", sub, onCloudSync)
                    NavRow(
                        "Vault passphrase",
                        if (vaultPassphraseSet) "Set: your vault is synced and backed up locked with it"
                        else "Not set: your vault is not synced or included in backups",
                        onVaultPassphrase,
                    )
                }
            }

            item { SectionHeader("Secure Vault") }
            item {
                val vaultSub = if (vaultCount == 0) {
                    "Save website passwords, bank details, cards & IDs"
                } else {
                    "$vaultCount saved ${if (vaultCount == 1) "item" else "items"} · Passwords, banks, cards & IDs"
                }
                Panel(padding = 0.dp) {
                    NavRow("Open Secure Vault", vaultSub, onVault)
                }
            }

            item { SectionHeader("Currency") }
            item {
                val cur = LocalCurrency.current
                Panel(padding = 0.dp) {
                    NavRow("Currency workspace", "${cur.symbol} ${cur.code} · ${cur.name}", onCurrency)
                    Divider()
                    NavRow("Transfer between currencies", "Move money across currency accounts with FX rate & charges", onFxTransfer)
                }
            }

            item { SectionHeader("Appearance") }
            item {
                Panel {
                    Text("Theme", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(10.dp))
                    Segments(ThemeMode.entries.map { it.label }, themeMode.ordinal) { onTheme(ThemeMode.entries[it]) }
                    Spacer(Modifier.height(14.dp))
                    Divider()
                    Spacer(Modifier.height(10.dp))
                    Row(
                        Modifier.fillMaxWidth().clickable(onClick = onToggleDiscreet).padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Privacy mode", style = MaterialTheme.typography.titleMedium)
                            Text("Hide balances and amounts on screen", color = K.dim, style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(checked = discreet, onCheckedChange = { onToggleDiscreet() })
                    }
                    if (canLock) {
                        Spacer(Modifier.height(10.dp))
                        Divider()
                        Spacer(Modifier.height(10.dp))
                        Row(
                            Modifier.fillMaxWidth().clickable(onClick = onToggleAppLock).padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("App lock", style = MaterialTheme.typography.titleMedium)
                                Text("Require fingerprint, face or screen PIN to open Kosh", color = K.dim, style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(checked = appLockOn, onCheckedChange = { onToggleAppLock() })
                        }
                    }
                }
            }

            item { SectionHeader("Home screen widgets") }
            item {
                Panel {
                    Text("Live widget preview", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Pin a Kosh widget to your Android home screen for instant net worth, spending, budget and recent activity.",
                        color = K.dim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 2.dp),
                    )
                    Spacer(Modifier.height(12.dp))
                    DashboardWidgetPreview(data)
                    Spacer(Modifier.height(14.dp))
                    Divider()
                    WidgetPinRow(
                        title = "Kosh dashboard (4×3)",
                        sub = "Net worth, cash, spend, budget bar, alerts & recent activity",
                        onAdd = { onPinWidget(KoshDashboardWidget::class.java, "Kosh dashboard") },
                    )
                    Divider()
                    WidgetPinRow(
                        title = "Net worth & spend (3×2)",
                        sub = "Compact net worth, spent today & this month with + Add",
                        onAdd = { onPinWidget(KoshWidget::class.java, "Kosh widget") },
                    )
                    Divider()
                    WidgetPinRow(
                        title = "Cash & budget (3×2)",
                        sub = "Available cash & bank balance with monthly budget meter",
                        onAdd = { onPinWidget(BudgetWidget::class.java, "Kosh budget widget") },
                    )
                }
            }

            item { SectionHeader("Organise") }
            item {
                Panel(padding = 0.dp) {
                    NavRow("Categories & budgets", "${data.categories.size} categories", onCategories)
                    Divider()
                    NavRow(
                        "Recurring transactions",
                        if (data.recurring.isEmpty()) "Rent, SIPs, subscriptions, salary" else "${data.recurring.size} scheduled", onRecurring,
                    )
                    Divider()
                    val ruleCount = data.rules.size
                    NavRow(
                        "Auto-categorisation rules",
                        if (ruleCount == 0) "Learned from your alert corrections" else "$ruleCount ${if (ruleCount == 1) "rule" else "rules"} active",
                        onRules,
                    )
                }
            }

            item { SectionHeader("Your data") }
            item {
                Panel {
                    StatusLine("Weekly backup", backup.folder != null)
                    Text(
                        if (backup.folder == null) {
                            "Once a week Kosh saves everything, proof photos included, to a folder you choose. " +
                                "Pick a folder that is copied off the phone (a synced cloud folder, say) so a lost phone doesn't lose your records."
                        } else {
                            "Saved every week to “${backup.folderName ?: "your folder"}”. The 8 newest backups are kept."
                        },
                        color = K.dim, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp),
                    )
                    if (backup.folder != null) {
                        Text(
                            backup.last?.let { "Last backup: " + dayLabel(it.toLocalDate()) } ?: "No backup saved yet",
                            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    backup.error?.let {
                        Text("Last attempt failed: $it", color = K.neg, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                    }
                    Spacer(Modifier.height(12.dp))
                    if (backup.folder == null) {
                        Button(onClick = onBackupFolder, shape = RoundedCornerShape(14.dp)) { Text("Choose folder") }
                    } else {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = onBackupNow, shape = RoundedCornerShape(14.dp)) { Text("Back up now") }
                            OutlinedButton(onClick = onBackupFolder, shape = RoundedCornerShape(14.dp)) { Text("Change folder") }
                            TextButton(onClick = onBackupOff) { Text("Turn off", color = K.neg) }
                        }
                    }
                }
            }
            item {
                Panel(padding = 0.dp) {
                    NavRow("Import", "A MoneyMate export (added), or a Kosh backup (replaces what is here)", onImport)
                    Divider()
                    NavRow("Back up", "Save everything to a file", onExport)
                    Divider()
                    NavRow("Erase everything", "Delete all data from this phone", { confirmWipe = true }, K.neg)
                }
            }
        }
    }
    if (confirmWipe) {
        AlertDialog(
            onDismissRequest = { confirmWipe = false },
            title = { Text("Erase everything?") },
            text = { Text("All accounts, transactions, investments and history on this phone will be deleted. This can't be undone.") },
            confirmButton = { TextButton(onClick = { confirmWipe = false; onWipe() }) { Text("Erase", color = K.neg) } },
            dismissButton = { TextButton(onClick = { confirmWipe = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun StatusLine(title: String, on: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        Text(
            if (on) "On" else "Off", color = if (on) K.pos else K.dim,
            style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun WidgetPinRow(title: String, sub: String, onAdd: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium)
            Text(sub, color = K.dim, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.width(10.dp))
        OutlinedButton(
            onClick = onAdd,
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
        ) {
            Text("Add")
        }
    }
}

@Composable
private fun DashboardWidgetPreview(data: AppData) {
    val cur = LocalCurrency.current
    val today = LocalDate.now()
    val month = YearMonth.from(today)
    val spentToday = data.txns.sumOf {
        when {
            it.date() != today -> 0.0
            it.type == TxnType.EXPENSE -> it.amount
            it.type == TxnType.INCOME && it.refundFor != null -> -it.amount
            else -> 0.0
        }
    }.coerceAtLeast(0.0)
    val spentMonth = data.spent(month)
    val earnedMonth = data.earned(month)
    val budget = Forecast.overall(data, today)
    val recent = data.txns.take(2)
    val widgetBg = Color(0xFF151A18)
    val widgetCard = Color(0xFF1D2421)
    val widgetLine = Color(0xFF2A332E)
    val widgetText = Color(0xFFEEF3EF)
    val widgetDim = Color(0xFF9BA8A0)
    val widgetAccent = Color(0xFFC8F169)
    val widgetPos = Color(0xFF5FE3A1)

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(widgetBg)
            .border(1.dp, widgetLine, RoundedCornerShape(20.dp))
            .padding(14.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("NET WORTH", color = widgetDim, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
            Spacer(Modifier.width(6.dp))
            Box(
                Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF222A26))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text(cur.code, color = widgetAccent, fontSize = 9.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.weight(1f))
            Box(
                Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(widgetAccent)
                    .padding(horizontal = 10.dp, vertical = 3.dp),
            ) {
                Text("+ Add", color = Color(0xFF10140A), fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Text(
                moneyUi(Math.rint(data.netWorth)),
                color = widgetText,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                style = MoneyStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Column(horizontalAlignment = Alignment.End) {
                Text("CASH & BANK", color = widgetDim, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                Text(moneyShortUi(data.cashAndBank), color = widgetPos, fontSize = 12.sp, fontWeight = FontWeight.Bold, style = MoneyStyle)
            }
        }
        Spacer(Modifier.height(10.dp))
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(widgetCard)
                .border(1.dp, widgetLine, RoundedCornerShape(14.dp))
                .padding(10.dp),
        ) {
            Row(Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text("SPENT TODAY", color = widgetDim, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                    Text(moneyUi(Math.rint(spentToday)), color = widgetAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
                Column(Modifier.weight(1f)) {
                    Text("THIS MONTH", color = widgetDim, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                    Text(moneyUi(Math.rint(spentMonth)), color = widgetText, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
                Column(Modifier.weight(1f)) {
                    if (budget != null) {
                        val pct = (budget.spent / budget.budget * 100).toInt()
                        val col = when (budget.status) {
                            BudgetStatus.OVER -> Color(0xFFFF8272)
                            BudgetStatus.LIKELY_OVER, BudgetStatus.WATCH -> Color(0xFFFFC857)
                            BudgetStatus.ON_TRACK -> widgetPos
                        }
                        Text("BUDGET", color = widgetDim, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                        Text(if (LocalPrivate.current) "••%" else "$pct% used", color = col, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    } else {
                        Text("INCOME", color = widgetDim, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                        Text(moneyUi(Math.rint(earnedMonth)), color = widgetPos, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
            }
        }
        if (recent.isNotEmpty() && !LocalPrivate.current) {
            Spacer(Modifier.height(8.dp))
            Text("RECENT ACTIVITY", color = widgetDim, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp)
            recent.forEach { t ->
                Spacer(Modifier.height(4.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(data.emoji(t.category), fontSize = 12.sp)
                    Spacer(Modifier.width(6.dp))
                    Text(t.title(), color = widgetText, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(6.dp))
                    val amt = money(Math.rint(t.amount), cur)
                    val (signed, col) = when (t.type) {
                        TxnType.EXPENSE -> "−$amt" to widgetText
                        TxnType.INCOME -> "+$amt" to widgetPos
                        TxnType.TRANSFER -> amt to widgetDim
                    }
                    Text(signed, color = col, fontSize = 11.sp, fontWeight = FontWeight.Bold, style = MoneyStyle)
                }
            }
        }
    }
}

@Composable
private fun NavRow(title: String, sub: String, onClick: () -> Unit, color: Color = K.text) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = color, fontWeight = FontWeight.Medium)
            Text(sub, color = K.dim, style = MaterialTheme.typography.bodySmall)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = K.dim)
    }
}

@Composable
fun CategoriesScreen(data: AppData, onBack: () -> Unit, run: (suspend Repo.() -> Unit) -> Unit) {
    var editing by remember { mutableStateOf<Category?>(null) }
    var adding by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(K.bg)) {
        TopBar("Categories & budgets", onBack) { TextButton(onClick = { adding = true }) { Text("+ New") } }
        LazyColumn(
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.navigationBarsPadding(),
        ) {
            item { SectionHeader("Spending") }
            items(data.expenseCategories, key = { it.name }) { c -> CategoryRow(c) { editing = c } }
            item { SectionHeader("Income") }
            items(data.incomeCategories, key = { it.name }) { c -> CategoryRow(c) { editing = c } }
        }
    }
    if (adding || editing != null) {
        CategorySheet(editing, { adding = false; editing = null }, run)
    }
}

@Composable
private fun CategoryRow(c: Category, onClick: () -> Unit) {
    Panel(onClick = onClick, padding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            EmojiBadge(c.emoji, 38.dp)
            Spacer(Modifier.width(12.dp))
            Text(c.name, Modifier.weight(1f), fontWeight = FontWeight.Medium)
            Text(
                c.budget?.let { "${money(it)} / month" } ?: if (c.income) "" else "No budget",
                color = K.dim, style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun CategorySheet(c: Category?, close: () -> Unit, run: (suspend Repo.() -> Unit) -> Unit) {
    var name by remember { mutableStateOf(c?.name ?: "") }
    var emoji by remember { mutableStateOf(c?.emoji ?: "🔖") }
    var income by remember { mutableStateOf(c?.income ?: false) }
    var budget by remember { mutableStateOf(c?.budget?.editable() ?: "") }
    val builtIn = c?.name == Special.OTHER || c?.name == Special.OTHER_INCOME

    Sheet(c?.name ?: "New category", close) {
        if (c == null) {
            Field("Name", name, { name = it })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("Spending", !income, { income = false })
                Chip("Income", income, { income = true })
            }
        }
        Field("Emoji", emoji, { emoji = it.take(4) })
        if (!income) Field("Monthly budget (optional)", budget, { budget = it }, number = true, prefix = LocalCurrency.current.symbol)
        PrimaryButton("Save", enabled = name.isNotBlank(), onClick = {
            val saved = Category(name.trim(), emoji.ifBlank { "🔖" }, income, if (income) null else budget.toDoubleOrNull()?.takeIf { it > 0 })
            run { dao.put(saved) }
            close()
        })
        if (c != null && !builtIn) {
            DangerText(
                "Delete (its transactions move to ${if (c.income) Special.OTHER_INCOME else Special.OTHER})",
                { run { deleteCategory(c) }; close() }, Modifier.align(Alignment.CenterHorizontally),
            )
        }
    }
}
