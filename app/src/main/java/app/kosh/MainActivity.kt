package app.kosh

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.PieChart
import androidx.compose.material.icons.rounded.Receipt
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import android.os.Build
import app.kosh.capture.AlertParser
import app.kosh.data.MissedAlert
import app.kosh.data.Person
import app.kosh.data.Special
import app.kosh.data.Recurring
import app.kosh.data.Txn
import app.kosh.data.TxnType
import app.kosh.data.date
import app.kosh.ui.*
import java.time.YearMonth

class MainActivity : ComponentActivity() {
    /** Goes up each time the app is asked to open straight into "add a transaction" (launcher shortcut, widget button). */
    private val addRequests = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null && intent?.action == ACTION_ADD) addRequests.intValue++
        setContent { KoshTheme { KoshRoot(addRequests.intValue) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == ACTION_ADD) addRequests.intValue++
    }

    companion object {
        const val ACTION_ADD = "app.kosh.ADD"
    }
}

private fun hasSms(c: Context) =
    ContextCompat.checkSelfPermission(c, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

private fun hasNotifAccess(c: Context) =
    NotificationManagerCompat.getEnabledListenerPackages(c).contains(c.packageName)

@Composable
private fun KoshRoot(addRequest: Int, vm: MainVM = viewModel()) {
    val context = LocalContext.current
    val data by vm.data.collectAsStateWithLifecycle()

    var tab by rememberSaveable { mutableIntStateOf(0) }
    var overlay by rememberSaveable { mutableStateOf("") } // "", review, settings, categories, account:<id>
    var query by rememberSaveable { mutableStateOf("") }
    // Activity's month and view live here so they survive a trip into a statement and back.
    var activityMonth by rememberSaveable { mutableStateOf(YearMonth.now().toString()) }
    var activityView by rememberSaveable { mutableIntStateOf(0) }
    var filter by remember { mutableStateOf(TxnFilter()) }
    // Where "back" from the category list leads: it can be opened from Settings or from Insights.
    var categoriesFrom by rememberSaveable { mutableStateOf("settings") }
    val prefs = remember { context.getSharedPreferences("kosh", Context.MODE_PRIVATE) }
    // People who already granted SMS access before the wizard existed are not walked through it again.
    var onboarded by rememberSaveable { mutableStateOf(prefs.getBoolean("onboarded", false) || hasSms(context)) }
    var editing by remember { mutableStateOf<Txn?>(null) }
    var adding by remember { mutableStateOf(false) }
    // The unread alert a draft transaction was started from, so it can be cleared once saved.
    var fromMissed by remember { mutableStateOf<MissedAlert?>(null) }
    // The form was opened from Review's "Lent / Borrowed" button, so it starts in that mode.
    var lendingStart by remember { mutableStateOf(false) }
    var remindersOn by remember { mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled()) }
    var smsOn by remember { mutableStateOf(hasSms(context)) }
    var notifOn by remember { mutableStateOf(hasNotifAccess(context)) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        smsOn = hasSms(context)
        notifOn = hasNotifAccess(context)
        remindersOn = NotificationManagerCompat.from(context).areNotificationsEnabled()
    }
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        remindersOn = NotificationManagerCompat.from(context).areNotificationsEnabled()
        // Refused before, so Android will not ask again: take the user to the switch instead.
        if (!granted) context.startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        )
    }
    val allowReminders = {
        if (Build.VERSION.SDK_INT >= 33) askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
        else context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
    }

    val askSms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        smsOn = hasSms(context)
        // First grant: bring in the last three months straight away.
        if (smsOn) vm.scanSms(90)
    }
    val enableSms = { askSms.launch(arrayOf(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS)) }
    val pickImport = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::importFrom) }
    val pickExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri -> uri?.let(vm::exportTo) }
    val pickBackupFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> uri?.let(vm::setBackupFolder) }

    LaunchedEffect(addRequest) {
        if (addRequest > 0 && onboarded) {
            overlay = ""
            adding = true
        }
    }

    if (!onboarded) {
        OnboardingScreen(
            smsOn, notifOn,
            onAllowSms = enableSms,
            onNotifSettings = { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) },
            onDone = {
                prefs.edit().putBoolean("onboarded", true).apply()
                onboarded = true
            },
        )
        return
    }

    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }

    if (vm.pendingRestore != null) {
        AlertDialog(
            onDismissRequest = { vm.answerRestore(false) },
            title = { Text("Replace everything?") },
            text = {
                Text(
                    "Restoring this backup replaces all the accounts, transactions, investments and settings on this phone " +
                        "with the ones in the file. Anything added since the backup was made will be gone. " +
                        "Make a fresh backup first if you might want it back."
                )
            },
            confirmButton = { TextButton(onClick = { vm.answerRestore(true) }) { Text("Restore") } },
            dismissButton = { TextButton(onClick = { vm.answerRestore(false) }) { Text("Cancel") } },
        )
    }

    BackHandler(enabled = overlay.isNotEmpty() || tab != 0) {
        when {
            overlay == "categories" -> overlay = categoriesFrom
            overlay == "recurring" -> overlay = "settings"
            overlay.isNotEmpty() -> overlay = ""
            else -> tab = 0
        }
    }

    Scaffold(
        containerColor = K.bg,
        contentColor = K.text,
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = { if (overlay.isEmpty()) BottomBar(tab, { tab = it }, { adding = true }) },
    ) { pad ->
        when {
            overlay.startsWith("account:") -> StatementScreen(
                data, overlay.substringAfter(':').toLong(),
                onBack = { overlay = "" },
                onTxn = { editing = it },
                run = vm::run,
            )
            overlay.startsWith("person:") -> {
                val id = overlay.substringAfter(':').toLong()
                PersonScreen(
                    data, id,
                    onBack = { overlay = "" },
                    onTxn = { editing = it },
                    onNew = { gave ->
                        // A blank entry already set to this person and direction.
                        editing = Txn(
                            amount = 0.0, type = TxnType.TRANSFER, personId = id,
                            category = if (gave) Special.TO_PERSON else Special.FROM_PERSON, timestamp = System.currentTimeMillis(),
                        )
                    },
                    run = vm::run,
                )
            }
            else -> when (overlay) {
            "review" -> ReviewScreen(
                data,
                onBack = { overlay = "" },
                onConfirm = { t -> vm.run { dao.put(t.copy(reviewed = true)) } },
                onConfirmAll = { vm.run { dao.markAllReviewed() } },
                onRecategorize = { t, c -> vm.run { saveTxn(t.copy(category = c), t) } },
                onEdit = { editing = it },
                onLend = { editing = it; lendingStart = true },
                onDelete = { t -> vm.run { deleteTxn(t) } },
                onMatch = { captured, entry ->
                    vm.run { mergeInto(captured, entry) }
                    vm.messages.tryEmit("Matched to ${entry.note.ifBlank { entry.category }}")
                },
                onJoin = { a, b ->
                    vm.run { joinAlerts(a, b) }
                    vm.messages.tryEmit("Joined: kept as one transaction")
                },
                onAddMissed = { m ->
                    fromMissed = m
                    val income = Regex("credited|received|deposited|refund", RegexOption.IGNORE_CASE).containsMatchIn(m.body)
                    editing = Txn(
                        amount = AlertParser.firstAmount(m.body) ?: 0.0, type = if (income) TxnType.INCOME else TxnType.EXPENSE,
                        category = "", timestamp = m.timestamp, source = m.source, rawText = m.body,
                    )
                },
                onDismissMissed = { m -> vm.run { dao.dismissMissed(m.id) } },
                onDismissAllMissed = { vm.run { dao.dismissAllMissed() } },
            )
            "settings" -> SettingsScreen(
                data, smsOn, notifOn, vm.scanning,
                onBack = { overlay = "" },
                onEnableSms = enableSms,
                onScan = vm::scanSms,
                onNotifSettings = { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) },
                onCategories = { categoriesFrom = "settings"; overlay = "categories" },
                onRecurring = { overlay = "recurring" },
                remindersOn = remindersOn,
                onAllowReminders = allowReminders,
                onImport = { pickImport.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
                onExport = { pickExport.launch("kosh-backup.json") },
                backup = vm.backup,
                onBackupFolder = { pickBackupFolder.launch(null) },
                onBackupNow = vm::backupNow,
                onBackupOff = vm::turnOffBackup,
                onWipe = { vm.run { wipe(); sweepPhotos(0) } },
            )
            "categories" -> CategoriesScreen(data, { overlay = categoriesFrom }, vm::run)
            "investments" -> InvestmentsScreen(data, { overlay = "" }, vm::run)
            "networth" -> NetWorthScreen(data, vm::run) { overlay = "" }
            "recurring" -> RecurringScreen(data, { overlay = "settings" }, vm::run)
            else -> when (tab) {
                0 -> HomeScreen(
                    data, pad, smsOn, enableSms,
                    onReview = { overlay = "review" },
                    onSettings = { overlay = "settings" },
                    onSeeAll = { tab = 1 },
                    onInsights = { tab = 2 },
                    onNetWorth = { overlay = "networth" },
                    onQuickAdd = { amount, category ->
                        // Same default as the full form: the account used most recently.
                        val account = data.txns.firstOrNull { it.accountId != null && data.accountMap.containsKey(it.accountId) }?.accountId
                            ?: data.accounts.firstOrNull()?.id
                        vm.run { saveTxn(Txn(amount = amount, type = TxnType.EXPENSE, accountId = account, category = category, timestamp = System.currentTimeMillis()), null) }
                        vm.messages.tryEmit("Added ${money(amount)} to $category")
                    },
                    onTxn = { editing = it },
                )
                1 -> ActivityScreen(
                    data, pad, query, { query = it },
                    YearMonth.parse(activityMonth), { activityMonth = it.toString() },
                    activityView, { activityView = it },
                    filter, { filter = it },
                    onTxn = { editing = it },
                    onAccount = { overlay = "account:$it" },
                )
                2 -> InsightsScreen(
                    data, pad,
                    onBudgets = { categoriesFrom = ""; overlay = "categories" },
                    run = vm::run,
                ) { category, month ->
                    // Show exactly the transactions behind the figure that was tapped.
                    query = ""
                    filter = TxnFilter(categories = setOf(category), from = month.atDay(1), to = month.atEndOfMonth())
                    tab = 1
                }
                else -> WealthScreen(data, pad, { overlay = "account:$it" }, { overlay = "investments" }, { overlay = "person:$it" }, { adding = true; lendingStart = true }, vm::run)
            }
        }
        }
    }

    if (adding || editing != null) {
        val previous = editing
        TxnSheet(
            initial = previous,
            data = data,
            startLending = lendingStart,
            onJoin = { a, b ->
                vm.run { joinAlerts(a, b) }
                vm.messages.tryEmit("Joined: kept as one transaction")
                adding = false; editing = null; fromMissed = null; lendingStart = false
            },
            onSave = { txn, repeat, newPerson ->
                val missed = fromMissed
                vm.run {
                    // Lent to or borrowed from someone not listed yet: add them, starting from nothing owed.
                    val t = newPerson?.let { txn.copy(personId = dao.put(Person(name = it, amount = 0.0))) } ?: txn
                    val joined = saveTxn(t, previous?.takeIf { it.id != 0L })
                    if (joined != null) vm.messages.tryEmit("Matched to the bank alert already captured (${joined.note.ifBlank { joined.category }})")
                    missed?.let { dao.dismissMissed(it.id) }
                    if (repeat) {
                        val day = t.date()
                        dao.put(
                            Recurring(
                                amount = t.amount, type = t.type, accountId = t.accountId, toAccountId = t.toAccountId,
                                category = t.category, note = t.note, dayOfMonth = day.dayOfMonth,
                                lastPosted = YearMonth.from(day).toString(), personId = t.personId, holdingId = t.holdingId,
                            )
                        )
                    }
                }
                adding = false; editing = null; fromMissed = null; lendingStart = false
            },
            onDelete = { t -> vm.run { deleteTxn(t) }; adding = false; editing = null; fromMissed = null; lendingStart = false },
            onDismiss = { adding = false; editing = null; fromMissed = null; lendingStart = false },
        )
    }
}

@Composable
private fun BottomBar(tab: Int, onTab: (Int) -> Unit, onAdd: () -> Unit) {
    Column(Modifier.background(K.surface)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(K.line))
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().height(68.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NavItem(Icons.Rounded.Home, "Home", tab == 0) { onTab(0) }
            NavItem(Icons.Rounded.Receipt, "Activity", tab == 1) { onTab(1) }
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Box(
                    Modifier.size(52.dp).clip(CircleShape).background(K.accent).clickable(onClick = onAdd),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.Add, "Add transaction", tint = K.onAccent, modifier = Modifier.size(28.dp)) }
            }
            NavItem(Icons.Rounded.PieChart, "Insights", tab == 2) { onTab(2) }
            NavItem(Icons.Rounded.AccountBalanceWallet, "Wealth", tab == 3) { onTab(3) }
        }
    }
}

@Composable
private fun RowScope.NavItem(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit) {
    val color = if (selected) K.accent else K.dim
    Column(
        Modifier.weight(1f).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, tint = color, modifier = Modifier.size(24.dp))
        Spacer(Modifier.height(3.dp))
        Text(label, color = color, style = MaterialTheme.typography.labelMedium)
    }
}
