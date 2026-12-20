package app.kosh

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PieChart
import androidx.compose.material.icons.rounded.Receipt
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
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
    /** Goes up each time the app is asked to open straight into a specific destination from a shortcut or widget. */
    private val addRequests = mutableIntStateOf(0)
    private val navRequest = mutableStateOf<Pair<Int, String>?>(null)
    private var navSeq = 0

    private fun handleShortcutIntent(intent: Intent?) {
        when (intent?.action) {
            ACTION_ADD -> addRequests.intValue++
            ACTION_REVIEW, ACTION_ACTIVITY, ACTION_BUDGETS -> navRequest.value = ++navSeq to intent.action!!
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handleShortcutIntent(intent)
        setContent {
            val prefs = remember { getSharedPreferences("kosh", Context.MODE_PRIVATE) }
            var themeMode by remember { mutableStateOf(ThemeMode.from(prefs.getString("theme", null))) }
            var discreet by remember { mutableStateOf(prefs.getBoolean("discreet", false)) }
            val canLock = remember { AppLock.canLock(this) }
            var appLockOn by remember { mutableStateOf(canLock && prefs.getBoolean("applock", false)) }
            var locked by remember { mutableStateOf(appLockOn) }
            var pausedAt by remember { mutableLongStateOf(0L) }

            // While App Lock is on, the app's screens stay out of the recent-apps preview and screenshots.
            LaunchedEffect(appLockOn) {
                if (appLockOn) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                runCatching { KoshWidget.refresh(this@MainActivity) }
            }

            LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
                if (appLockOn) pausedAt = System.currentTimeMillis()
            }
            LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                if (appLockOn && pausedAt > 0L && System.currentTimeMillis() - pausedAt > 30_000L) {
                    locked = true
                }
                pausedAt = 0L
            }

            val activeCurrency by (application as KoshApp).activeCurrency.collectAsStateWithLifecycle()

            KoshTheme(themeMode = themeMode, discreet = discreet, currency = activeCurrency) {
                val dark = K.isDark
                DisposableEffect(dark) {
                    val style = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                    enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                    onDispose {}
                }
                Box(Modifier.fillMaxSize()) {
                    // While locked, the app underneath keeps its place but cannot be read by TalkBack or touched.
                    Box(Modifier.fillMaxSize().then(if (locked) Modifier.clearAndSetSemantics {} else Modifier)) {
                    KoshRoot(
                        addRequest = addRequests.intValue,
                        navRequest = navRequest.value,
                        themeMode = themeMode,
                        onTheme = { m -> themeMode = m; prefs.edit().putString("theme", m.name).apply() },
                        discreet = discreet,
                        onToggleDiscreet = { discreet = !discreet; prefs.edit().putBoolean("discreet", discreet).apply() },
                        appLockOn = appLockOn,
                        canLock = canLock,
                        onToggleAppLock = {
                            if (appLockOn) {
                                // Turning it off needs the same proof as unlocking.
                                AppLock.authenticate(
                                    this@MainActivity,
                                    title = "Turn off App Lock",
                                    subtitle = "Confirm your fingerprint, face or PIN",
                                    onSuccess = {
                                        appLockOn = false
                                        locked = false
                                        prefs.edit().putBoolean("applock", false).apply()
                                    },
                                )
                            } else {
                                AppLock.authenticate(
                                    this@MainActivity,
                                    title = "Turn on App Lock",
                                    subtitle = "Confirm your fingerprint, face or PIN",
                                    onSuccess = {
                                        appLockOn = true
                                        prefs.edit().putBoolean("applock", true).apply()
                                    },
                                )
                            }
                        },
                    )
                    }
                    if (locked) {
                        LockOverlay(
                            onUnlock = {
                                AppLock.authenticate(
                                    this@MainActivity,
                                    onSuccess = { locked = false },
                                )
                            },
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShortcutIntent(intent)
    }

    companion object {
        const val ACTION_ADD = "app.kosh.ADD"
        const val ACTION_REVIEW = "app.kosh.REVIEW"
        const val ACTION_ACTIVITY = "app.kosh.ACTIVITY"
        const val ACTION_BUDGETS = "app.kosh.BUDGETS"
    }
}

private fun hasSms(c: Context) =
    ContextCompat.checkSelfPermission(c, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

private fun hasNotifAccess(c: Context) =
    NotificationManagerCompat.getEnabledListenerPackages(c).contains(c.packageName)

@Composable
private fun LockOverlay(onUnlock: () -> Unit) {
    LaunchedEffect(Unit) { onUnlock() }
    Column(
        Modifier.fillMaxSize().background(K.bg)
            // Swallow every touch, so taps cannot reach the app hidden underneath.
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } }
            .statusBarsPadding().navigationBarsPadding().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(72.dp).clip(CircleShape).background(K.surfaceHi), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Lock, null, tint = K.accent, modifier = Modifier.size(34.dp))
        }
        Spacer(Modifier.height(18.dp))
        Text("Kosh is locked", style = MaterialTheme.typography.headlineSmall, color = K.text)
        Spacer(Modifier.height(6.dp))
        Text("Use your fingerprint, face or screen PIN to continue.", color = K.dim, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(28.dp))
        PrimaryButton("Unlock", onClick = onUnlock, modifier = Modifier.widthIn(max = 220.dp))
    }
}

@Composable
private fun KoshRoot(
    addRequest: Int,
    navRequest: Pair<Int, String>?,
    themeMode: ThemeMode,
    onTheme: (ThemeMode) -> Unit,
    discreet: Boolean,
    onToggleDiscreet: () -> Unit,
    appLockOn: Boolean,
    canLock: Boolean,
    onToggleAppLock: () -> Unit,
    vm: MainVM = viewModel(),
) {
    val context = LocalContext.current
    val data by vm.data.collectAsStateWithLifecycle()
    val activeCurrency by vm.activeCurrency.collectAsStateWithLifecycle()
    val allCurrencies by vm.allCurrencies.collectAsStateWithLifecycle()
    val cloudStatus by vm.cloudStatus.collectAsStateWithLifecycle()
    val vaultItems by vm.vaultItems.collectAsStateWithLifecycle()
    var showCurrencySheet by remember { mutableStateOf(false) }
    var showFxSheet by remember { mutableStateOf(false) }
    var showCloudSheet by remember { mutableStateOf(false) }
    var showVaultPassSheet by remember { mutableStateOf(false) }

    var tab by rememberSaveable { mutableIntStateOf(0) }
    var overlay by rememberSaveable { mutableStateOf("") } // "", review, settings, categories, account:<id>
    var query by rememberSaveable { mutableStateOf("") }
    // Activity's month and view live here so they survive a trip into a statement and back.
    var activityMonth by rememberSaveable { mutableStateOf(YearMonth.now().toString()) }
    var activityView by rememberSaveable { mutableIntStateOf(0) }
    var insightsSection by rememberSaveable { mutableIntStateOf(0) }
    var filter by remember { mutableStateOf(TxnFilter()) }
    // Hoisted scroll states so navigating into an overlay (or switching tabs) preserves scroll position.
    val homeList = rememberLazyListState()
    val activityLists = List(4) { rememberLazyListState() }
    val insightsLists = List(3) { rememberLazyListState() }
    val wealthList = rememberLazyListState()
    val settingsList = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // Where "back" from the category list leads: it can be opened from Settings or from Insights.
    var categoriesFrom by rememberSaveable { mutableStateOf("settings") }
    var vaultFrom by rememberSaveable { mutableStateOf("") }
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
    val pickExportHoldings = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    ) { uri -> uri?.let(vm::exportHoldingsExcel) }
    val pickImportHoldings = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let(vm::previewHoldingsImport) }
    val pickExportVaultExcel = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    ) { uri -> uri?.let(vm::exportVaultExcelTo) }
    val pickExportVault = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri -> uri?.let(vm::exportVaultTo) }
    val pickImportVault = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let(vm::previewVaultImport) }

    LaunchedEffect(addRequest) {
        if (addRequest > 0 && onboarded) {
            overlay = ""
            adding = true
        }
    }
    LaunchedEffect(navRequest) {
        val action = navRequest?.second ?: return@LaunchedEffect
        if (!onboarded) return@LaunchedEffect
        when (action) {
            MainActivity.ACTION_REVIEW -> overlay = "review"
            MainActivity.ACTION_ACTIVITY -> {
                overlay = ""
                tab = 1
            }
            MainActivity.ACTION_BUDGETS -> {
                overlay = ""
                insightsSection = 1
                tab = 2
            }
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
    LaunchedEffect(Unit) {
        vm.notices.collectLatest { n ->
            var acted = false
            try {
                val res = snackbar.showSnackbar(
                    message = n.text,
                    actionLabel = n.action,
                    duration = if (n.action != null) SnackbarDuration.Long else SnackbarDuration.Short,
                )
                if (res == SnackbarResult.ActionPerformed) {
                    acted = true
                    n.onAction?.invoke()
                }
            } finally {
                if (!acted) n.onDismiss?.invoke()
            }
        }
    }

    fun deleteWithUndo(t: Txn, verb: String) {
        vm.run { removeTxnKeepPhoto(t) }
        vm.notify(
            text = "$verb ${t.title()}",
            action = "Undo",
            onAction = { vm.run { unrecordDiscarded(t); dao.put(t) } },
            onDismiss = { t.photo?.let { p -> vm.run { cleanupUnusedPhoto(p) } } },
        )
    }

    vm.pendingRestore?.let { req ->
        var passphrase by remember(req) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { vm.answerRestore(false) },
            title = { Text("Replace your data?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        (if (req.full == null) "This older backup holds one currency and doesn't say which. It will replace your " +
                            req.currencies.joinToString() + " data on this phone."
                        else "This replaces your " + req.currencies.joinToString() + " data on this phone" +
                            (if (req.full.vault != null) ", and your vault," else "") + " with what's in the file.") +
                            " Anything added since the backup was made will be gone, and if you sync, your other devices will match. " +
                            "Make a fresh backup first if you might want it back."
                    )
                    if (req.needsVaultPassphrase) {
                        Text("The vault in this backup is locked. Enter its vault passphrase to restore it too, or leave this empty to skip the vault.", color = K.dim)
                        OutlinedTextField(
                            value = passphrase, onValueChange = { passphrase = it }, singleLine = true,
                            label = { Text("Vault passphrase") },
                            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { vm.answerRestore(true, passphrase.ifBlank { null }) }) { Text("Restore") } },
            dismissButton = { TextButton(onClick = { vm.answerRestore(false) }) { Text("Cancel") } },
        )
    }

    vm.pendingHoldingsImport?.let { preview ->
        val summary = buildString {
            when {
                preview.updateCount > 0 && preview.addCount > 0 ->
                    append("${preview.updateCount} existing investments will be updated in place and ${preview.addCount} new ones will be added.")
                preview.updateCount > 0 ->
                    append("${preview.updateCount} existing ${if (preview.updateCount == 1) "investment" else "investments"} will be updated in place.")
                else ->
                    append("${preview.addCount} new ${if (preview.addCount == 1) "investment" else "investments"} will be added.")
            }
            append("\n\nLinked transactions and any other holdings won't be removed.")
            if (preview.warnings.isNotEmpty()) {
                append("\n\nNotes:\n")
                preview.warnings.take(4).forEach { append("• $it\n") }
                if (preview.warnings.size > 4) append("• +${preview.warnings.size - 4} more")
            }
        }
        AlertDialog(
            onDismissRequest = { vm.confirmHoldingsImport(false) },
            title = { Text("Import investments?") },
            text = { Text(summary.trimEnd()) },
            confirmButton = { TextButton(onClick = { vm.confirmHoldingsImport(true) }) { Text("Import") } },
            dismissButton = { TextButton(onClick = { vm.confirmHoldingsImport(false) }) { Text("Cancel") } },
        )
    }

    vm.pendingVaultImport?.let { preview ->
        val summary = buildString {
            append("Found ${preview.items.size} vault ${if (preview.items.size == 1) "item" else "items"} ready to import:\n\n")
            app.kosh.data.VaultItemType.entries.forEach { t ->
                val count = preview.byType[t] ?: 0
                if (count > 0) append("${t.emoji} $count ${if (count == 1) t.singular else t.label}\n")
            }
            append("\nMatching existing items will be updated in place; others will be added and synced.")
            if (preview.warnings.isNotEmpty()) {
                append("\n\nNotes:\n")
                preview.warnings.take(4).forEach { append("• $it\n") }
                if (preview.warnings.size > 4) append("• +${preview.warnings.size - 4} more")
            }
        }
        AlertDialog(
            onDismissRequest = { vm.confirmVaultImport(false) },
            title = { Text("Import into Secure Vault?") },
            text = { Text(summary.trimEnd()) },
            confirmButton = { TextButton(onClick = { vm.confirmVaultImport(true) }) { Text("Import") } },
            dismissButton = { TextButton(onClick = { vm.confirmVaultImport(false) }) { Text("Cancel") } },
        )
    }

    BackHandler(enabled = overlay.isNotEmpty() || tab != 0) {
        when {
            overlay == "categories" -> overlay = categoriesFrom
            overlay == "vault" -> overlay = vaultFrom
            overlay == "recurring" || overlay == "rules" -> overlay = "settings"
            overlay.isNotEmpty() -> overlay = ""
            else -> tab = 0
        }
    }

    val route = overlay.ifEmpty { "tabs" }
    val hasPendingAlerts = data.toReview.isNotEmpty() || data.missed.isNotEmpty()
    val tabPager = rememberPagerState(initialPage = tab.coerceIn(0, 3), pageCount = { 4 })
    val activitySearching = query.isNotBlank() || filter.active
    val outerScrollEnabled = when (tabPager.settledPage) {
        1 -> !activitySearching && (activityView == 0 || activityView == 3)
        2 -> insightsSection == 0 || insightsSection == 2
        else -> true
    }

    LaunchedEffect(tabPager) {
        snapshotFlow { tabPager.settledPage }.distinctUntilChanged().collect { page ->
            tab = page
        }
    }
    LaunchedEffect(tab, overlay) {
        val target = tab.coerceIn(0, 3)
        if (tabPager.currentPage != target || tabPager.currentPageOffsetFraction != 0f) {
            if (overlay.isEmpty()) tabPager.animateScrollToPage(target)
            else tabPager.scrollToPage(target)
        }
    }

    Scaffold(
        containerColor = K.bg,
        contentColor = K.text,
        snackbarHost = {
            SnackbarHost(snackbar) { snackData ->
                Snackbar(
                    snackbarData = snackData,
                    containerColor = K.surfaceHi,
                    contentColor = K.text,
                    actionColor = K.accent,
                    shape = RoundedCornerShape(16.dp),
                )
            }
        },
        bottomBar = {
            AnimatedVisibility(
                visible = overlay.isEmpty(),
                enter = slideInVertically(tween(220)) { it } + fadeIn(tween(180)),
                exit = slideOutVertically(tween(180)) { it } + fadeOut(tween(140)),
            ) {
                BottomBar(
                    tab, hasPendingAlerts,
                    onTab = { next ->
                        if (next == tab) {
                            val list = when (tab) {
                                0 -> homeList
                                1 -> activityLists[activityView.coerceIn(0, activityLists.lastIndex)]
                                2 -> insightsLists[insightsSection.coerceIn(0, insightsLists.lastIndex)]
                                else -> wealthList
                            }
                            scope.launch { list.animateScrollToItem(0) }
                        } else tab = next
                    },
                    onAdd = { adding = true },
                )
            }
        },
    ) { pad ->
        AnimatedContent(
            targetState = route,
            transitionSpec = {
                val fromOverlay = initialState != "tabs"
                val toOverlay = targetState != "tabs"
                when {
                    !fromOverlay && toOverlay ->
                        (slideInHorizontally(tween(240)) { it / 6 } + fadeIn(tween(220))) togetherWith fadeOut(tween(160))
                    fromOverlay && !toOverlay ->
                        fadeIn(tween(200)) togetherWith (slideOutHorizontally(tween(220)) { it / 6 } + fadeOut(tween(160)))
                    fromOverlay && toOverlay ->
                        (slideInHorizontally(tween(220)) { it / 8 } + fadeIn(tween(200))) togetherWith fadeOut(tween(150))
                    else ->
                        fadeIn(tween(180)) togetherWith fadeOut(tween(140))
                }
            },
            label = "koshRoute",
        ) { target ->
        when {
            target.startsWith("account:") -> StatementScreen(
                data, target.substringAfter(':').toLong(),
                onBack = { overlay = "" },
                onTxn = { editing = it },
                run = vm::run,
            )
            target.startsWith("person:") -> {
                val id = target.substringAfter(':').toLong()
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
            else -> when (target) {
            "review" -> ReviewScreen(
                data,
                onBack = { overlay = "" },
                onConfirm = { t ->
                    vm.run { dao.put(t.copy(reviewed = true)) }
                    vm.notify(
                        text = "Confirmed ${t.title()}",
                        action = "Undo",
                        onAction = { vm.run { dao.put(t) } },
                    )
                },
                onConfirmAll = {
                    val pending = data.toReview
                    vm.run { dao.markAllReviewed() }
                    if (pending.isNotEmpty()) {
                        vm.notify(
                            text = "Confirmed ${pending.size} ${if (pending.size == 1) "transaction" else "transactions"}",
                            action = "Undo",
                            onAction = { vm.run { pending.forEach { dao.put(it) } } },
                        )
                    }
                },
                onRecategorize = { t, c -> vm.run { saveTxn(t.copy(category = c), t) } },
                onEdit = { editing = it },
                onLend = { editing = it; lendingStart = true },
                onDelete = { t -> deleteWithUndo(t, "Discarded") },
                onMatch = { captured, entry ->
                    vm.run { mergeInto(captured, entry) }
                    vm.notify("Matched to ${entry.note.ifBlank { entry.category }}")
                },
                onJoin = { a, b ->
                    vm.run { joinAlerts(a, b) }
                    vm.notify("Joined: kept as one transaction")
                },
                onAddMissed = { m ->
                    fromMissed = m
                    val income = Regex("credited|received|deposited|refund", RegexOption.IGNORE_CASE).containsMatchIn(m.body)
                    editing = Txn(
                        amount = AlertParser.firstAmount(m.body) ?: 0.0, type = if (income) TxnType.INCOME else TxnType.EXPENSE,
                        category = "", timestamp = m.timestamp, source = m.source, rawText = m.body,
                    )
                },
                onDismissMissed = { m ->
                    vm.run { dao.dismissMissed(m.id) }
                    vm.notify(
                        text = "Alert dismissed",
                        action = "Undo",
                        onAction = { vm.run { dao.put(m.copy(dismissed = false)) } },
                    )
                },
                onDismissAllMissed = {
                    val items = data.missed
                    vm.run { dao.dismissAllMissed() }
                    if (items.isNotEmpty()) {
                        vm.notify(
                            text = "Dismissed ${items.size} ${if (items.size == 1) "alert" else "alerts"}",
                            action = "Undo",
                            onAction = { vm.run { items.forEach { dao.put(it.copy(dismissed = false)) } } },
                        )
                    }
                },
            )
            "settings" -> SettingsScreen(
                data, smsOn, notifOn, vm.scanning,
                themeMode = themeMode,
                onTheme = onTheme,
                discreet = discreet,
                onToggleDiscreet = onToggleDiscreet,
                appLockOn = appLockOn,
                canLock = canLock,
                onToggleAppLock = onToggleAppLock,
                onBack = { overlay = "" },
                onEnableSms = enableSms,
                onScan = vm::scanSms,
                onNotifSettings = { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) },
                onCategories = { categoriesFrom = "settings"; overlay = "categories" },
                onRecurring = { overlay = "recurring" },
                onRules = { overlay = "rules" },
                remindersOn = remindersOn,
                onAllowReminders = allowReminders,
                onImport = { pickImport.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
                onExport = {
                    val file = if (activeCurrency.code == "INR") "kosh-backup.json" else "kosh-${activeCurrency.code}-backup.json"
                    pickExport.launch(file)
                },
                backup = vm.backup,
                onBackupFolder = { pickBackupFolder.launch(null) },
                onBackupNow = vm::backupNow,
                onBackupOff = vm::turnOffBackup,
                onWipe = { vm.run { wipe(); sweepPhotos(0) } },
                onCurrency = { showCurrencySheet = true },
                onFxTransfer = { showFxSheet = true },
                cloudStatus = cloudStatus,
                onCloudSync = { showCloudSheet = true },
                vaultPassphraseSet = vm.vaultPassphraseSet && cloudStatus.vault != app.kosh.data.VaultSync.NEEDS_PASSPHRASE,
                onVaultPassphrase = { showVaultPassSheet = true },
                vaultCount = vaultItems.size,
                onVault = { vaultFrom = "settings"; overlay = "vault" },
                onPinWidget = { widgetClass, label ->
                    val pinned = KoshWidget.requestPin(context, widgetClass)
                    if (!pinned) {
                        vm.notify("Long-press your home screen → Widgets → Kosh to add $label")
                    }
                },
                listState = settingsList,
            )
            "vault" -> VaultScreen(
                items = vaultItems,
                cloudSignedIn = cloudStatus.signedIn,
                onBack = { overlay = vaultFrom },
                onSave = vm::saveVaultItem,
                onDelete = vm::deleteVaultItem,
                onToggleFavorite = vm::toggleVaultFavorite,
                onReplaceAll = vm::replaceVaultItems,
                onExportExcel = { pickExportVaultExcel.launch("kosh-vault.xlsx") },
                onExportJson = { pickExportVault.launch("kosh-vault.json") },
                onImport = {
                    pickImportVault.launch(
                        arrayOf(
                            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                            "text/csv",
                            "text/comma-separated-values",
                            "application/json",
                            "text/plain",
                            "application/octet-stream",
                            "*/*",
                        )
                    )
                },
                onNotify = { vm.notify(it) },
            )
            "categories" -> CategoriesScreen(data, { overlay = categoriesFrom }, vm::run)
            "investments" -> InvestmentsScreen(
                data,
                onBack = { overlay = "" },
                run = vm::run,
                onExportExcel = {
                    val file = if (activeCurrency.code == "INR") "kosh-investments.xlsx" else "kosh-${activeCurrency.code}-investments.xlsx"
                    pickExportHoldings.launch(file)
                },
                onImportExcel = {
                    pickImportHoldings.launch(
                        arrayOf(
                            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                            "text/csv",
                            "text/comma-separated-values",
                            "application/octet-stream",
                            "*/*",
                        )
                    )
                },
            )
            "networth" -> NetWorthScreen(data, vm::run) { overlay = "" }
            "recurring" -> RecurringScreen(data, { overlay = "settings" }, vm::run)
            "rules" -> RulesScreen(
                data,
                onBack = { overlay = "settings" },
                onDelete = { rule ->
                    vm.run { dao.delete(rule) }
                    vm.notify(
                        text = "Removed rule for ${rule.merchant.removePrefix("src:")}",
                        action = "Undo",
                        onAction = { vm.run { dao.put(rule) } },
                    )
                },
                run = vm::run,
            )
            else -> HorizontalPager(
                state = tabPager,
                beyondViewportPageCount = 1,
                userScrollEnabled = outerScrollEnabled,
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                when (page) {
                0 -> HomeScreen(
                    data, pad, smsOn, enableSms,
                    discreet = discreet,
                    onToggleDiscreet = onToggleDiscreet,
                    onReview = { overlay = "review" },
                    onSettings = { overlay = "settings" },
                    onVault = { vaultFrom = ""; overlay = "vault" },
                    onSeeAll = { tab = 1 },
                    onInsights = { insightsSection = 0; tab = 2 },
                    onBudgets = { insightsSection = 1; tab = 2 },
                    onNetWorth = { overlay = "networth" },
                    onQuickAdd = { amount, category ->
                        // Same default as the full form: the account used most recently.
                        val account = data.txns.firstOrNull { it.accountId != null && data.accountMap.containsKey(it.accountId) }?.accountId
                            ?: data.accounts.firstOrNull()?.id
                        vm.run { saveTxn(Txn(amount = amount, type = TxnType.EXPENSE, accountId = account, category = category, timestamp = System.currentTimeMillis()), null) }
                        vm.notify("Added ${money(amount)} to $category")
                    },
                    onTxn = { editing = it },
                    onCurrency = { showCurrencySheet = true },
                    listState = homeList,
                )
                1 -> ActivityScreen(
                    data, pad, query, { query = it },
                    YearMonth.parse(activityMonth), { activityMonth = it.toString() },
                    activityView, { activityView = it },
                    filter, { filter = it },
                    onTxn = { editing = it },
                    onAccount = { overlay = "account:$it" },
                    listStates = activityLists,
                )
                2 -> InsightsScreen(
                    data, pad,
                    section = insightsSection,
                    onSection = { insightsSection = it },
                    onBudgets = { categoriesFrom = ""; overlay = "categories" },
                    run = vm::run,
                    listStates = insightsLists,
                ) { category, month ->
                    // Show exactly the transactions behind the figure that was tapped.
                    query = ""
                    filter = TxnFilter(categories = setOf(category), from = month.atDay(1), to = month.atEndOfMonth())
                    tab = 1
                }
                else -> WealthScreen(
                    data, pad,
                    discreet = discreet,
                    onToggleDiscreet = onToggleDiscreet,
                    onAccount = { overlay = "account:$it" },
                    onInvestments = { overlay = "investments" },
                    onPerson = { overlay = "person:$it" },
                    onLend = { adding = true; lendingStart = true },
                    run = vm::run,
                    listState = wealthList,
                )
            }
            }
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
                vm.notify("Joined: kept as one transaction")
                adding = false; editing = null; fromMissed = null; lendingStart = false
            },
            onSplit = { parts, prev ->
                val missed = fromMissed
                vm.run {
                    saveSplit(parts, prev)
                    missed?.let { dao.dismissMissed(it.id) }
                }
                vm.notify("Saved ${parts.size} split transactions")
                adding = false; editing = null; fromMissed = null; lendingStart = false
            },
            onSave = { txn, repeat, newPerson ->
                val missed = fromMissed
                vm.run {
                    // Lent to or borrowed from someone not listed yet: add them, starting from nothing owed.
                    val t = newPerson?.let { txn.copy(personId = dao.put(Person(name = it, amount = 0.0))) } ?: txn
                    val joined = saveTxn(t, previous?.takeIf { it.id != 0L })
                    vm.syncTxnReceipts(t, previous)
                    if (joined != null) vm.notify("Matched to the bank alert already captured (${joined.note.ifBlank { joined.category }})")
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
            onDelete = { t ->
                deleteWithUndo(t, "Deleted")
                adding = false; editing = null; fromMissed = null; lendingStart = false
            },
            onDismiss = { adding = false; editing = null; fromMissed = null; lendingStart = false },
            onCrossCurrency = { showFxSheet = true },
            onEnsureReceipt = vm::ensureReceiptLocal,
        )
    }

    if (showCurrencySheet) {
        CurrencyPickerSheet(
            active = activeCurrency,
            currencies = allCurrencies,
            onSelect = vm::selectCurrency,
            onAddCustom = vm::addCustomCurrency,
            onRemoveCustom = vm::removeCustomCurrency,
            onFxTransfer = { showFxSheet = true },
            onDismiss = { showCurrencySheet = false },
        )
    }

    if (showFxSheet) {
        CrossCurrencyTransferSheet(
            active = activeCurrency,
            currencies = allCurrencies,
            loadAccounts = vm::accountsFor,
            onTransfer = vm::transferAcrossCurrencies,
            onDismiss = { showFxSheet = false },
        )
    }

    if (showCloudSheet) {
        CloudSyncSheet(
            status = cloudStatus,
            onSignIn = vm::cloudSignIn,
            onSignUp = vm::cloudSignUp,
            onResetPassword = vm::cloudResetPassword,
            onSyncNow = vm::cloudSyncNow,
            onSignOut = vm::cloudSignOut,
            onDismiss = { showCloudSheet = false },
            onVaultPassphrase = { showVaultPassSheet = true },
        )
    }

    if (showVaultPassSheet) {
        VaultPassphraseSheet(
            alreadySet = vm.vaultPassphraseSet,
            existing = cloudStatus.vault == app.kosh.data.VaultSync.NEEDS_PASSPHRASE,
            onSet = vm::setVaultPassphrase,
            onChange = vm::changeVaultPassphrase,
            onDismiss = { showVaultPassSheet = false },
        )
    }
}

@Composable
private fun BottomBar(tab: Int, hasPendingAlerts: Boolean, onTab: (Int) -> Unit, onAdd: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    Column(Modifier.background(K.surface)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(K.line))
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().height(68.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NavItem(Icons.Rounded.Home, "Home", tab == 0, badge = hasPendingAlerts && tab != 0) {
                if (tab != 0) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onTab(0)
            }
            NavItem(Icons.Rounded.Receipt, "Activity", tab == 1) {
                if (tab != 1) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onTab(1)
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                val addInteraction = remember { MutableInteractionSource() }
                val addPressed by addInteraction.collectIsPressedAsState()
                val addScale by animateFloatAsState(
                    targetValue = if (addPressed) 0.90f else 1f,
                    animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
                    label = "addFabScale",
                )
                Box(
                    Modifier
                        .graphicsLayer { scaleX = addScale; scaleY = addScale }
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(K.accent)
                        .clickable(interactionSource = addInteraction, indication = ripple()) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onAdd()
                        },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.Add, "Add transaction", tint = K.onAccent, modifier = Modifier.size(28.dp)) }
            }
            NavItem(Icons.Rounded.PieChart, "Insights", tab == 2) {
                if (tab != 2) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onTab(2)
            }
            NavItem(Icons.Rounded.AccountBalanceWallet, "Wealth", tab == 3) {
                if (tab != 3) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onTab(3)
            }
        }
    }
}

@Composable
private fun RowScope.NavItem(icon: ImageVector, label: String, selected: Boolean, badge: Boolean = false, onClick: () -> Unit) {
    val color by animateColorAsState(if (selected) K.accent else K.dim, tween(200), label = "navColor")
    val pill by animateColorAsState(if (selected) K.accent.copy(alpha = 0.14f) else Color.Transparent, tween(200), label = "navPill")
    Column(
        Modifier.weight(1f).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.clip(CircleShape).background(pill).padding(horizontal = 14.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = color, modifier = Modifier.size(23.dp))
            if (badge) {
                PulseDot(
                    color = K.accent,
                    size = 7.dp,
                    modifier = Modifier.align(Alignment.TopEnd).offset(x = 3.dp, y = (-1).dp),
                )
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(
            label,
            color = color,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            style = MaterialTheme.typography.labelMedium,
        )
    }
}
