package app.kosh

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.RemoteViews
import android.view.View
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.kosh.capture.SmsScanner
import app.kosh.data.ActiveCurrency
import app.kosh.data.AppData
import app.kosh.data.BudgetStatus
import app.kosh.data.CurrencySpec
import app.kosh.data.Forecast
import app.kosh.data.Reminders
import app.kosh.data.Repo
import app.kosh.data.Txn
import app.kosh.data.TxnType
import app.kosh.data.date
import app.kosh.ui.dayLabel
import app.kosh.ui.money
import app.kosh.ui.moneyShort
import app.kosh.ui.title
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.util.concurrent.TimeUnit

/** Everything in the database as one snapshot, for work done away from the screen. */
suspend fun Repo.snapshot(): AppData = AppData(
    accounts = dao.accountsNow(),
    txns = dao.txnsNow().sortedWith(compareByDescending<Txn> { it.timestamp }.thenByDescending { it.id }),
    categories = dao.categoriesNow(),
    storedHoldings = dao.holdingsNow(),
    storedPeople = dao.peopleNow(),
    points = dao.pointsNow(),
    missed = dao.missedNow(),
    recurring = dao.recurringNow(),
    settings = dao.settingsNow().associate { it.name to it.value },
    loaded = true,
)

/** Opens the app, optionally deep-linking to a specific action (add transaction, review alerts, activity, budgets). */
private fun openApp(context: Context, action: String? = null): PendingIntent {
    val reqCode = when (action) {
        MainActivity.ACTION_ADD -> 1
        MainActivity.ACTION_REVIEW -> 2
        MainActivity.ACTION_ACTIVITY -> 3
        MainActivity.ACTION_BUDGETS -> 4
        else -> 0
    }
    val intent = Intent(context, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        .apply { if (action != null) this.action = action }
    return PendingIntent.getActivity(
        context,
        reqCode,
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

/** Broadcast PendingIntent targeted at [KoshDashboardWidget] for interactive widget buttons (privacy eye, refresh). */
private fun widgetAction(context: Context, action: String, reqCode: Int): PendingIntent =
    PendingIntent.getBroadcast(
        context,
        reqCode,
        Intent(context, KoshDashboardWidget::class.java).setAction(action),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

/** Posts reminder notifications: card bills coming due, investments maturing, budgets running out. */
object Notifier {
    private const val CHANNEL = "reminders"

    /** Each reminder is announced once; this remembers which ones already were. */
    @SuppressLint("MissingPermission") // areNotificationsEnabled() is checked first
    suspend fun run(context: Context, repo: Repo, budgetsOnly: Boolean = false) {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        val data = repo.snapshot()
        val due = (Reminders.budgets(data, money = ::money) +
            if (budgetsOnly) emptyList() else Reminders.upcoming(data, money = ::money)).filter { it.notify }
        if (due.isEmpty()) return

        val prefs = context.getSharedPreferences("reminders", Context.MODE_PRIVATE)
        val seen = LinkedHashSet(prefs.getStringSet("seen", emptySet()) ?: emptySet())
        if (Build.VERSION.SDK_INT >= 26) {
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "Reminders", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Card bills due, investments maturing and budgets running out"
                }
            )
        }
        for (r in due) {
            if (!seen.add(r.key)) continue
            val title = if (r.key.startsWith("budget:") || r.key.startsWith("person:")) r.title else r.title + when (r.daysLeft) {
                0 -> " today"
                1 -> " tomorrow"
                else -> " in ${r.daysLeft} days"
            }
            manager.notify(
                r.key.hashCode(),
                NotificationCompat.Builder(context, CHANNEL)
                    .setSmallIcon(R.drawable.ic_stat)
                    .setContentTitle(title)
                    .setContentText(r.detail)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(r.detail))
                    .setPriority(if (r.urgent) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
                    .setContentIntent(openApp(context))
                    .setAutoCancel(true)
                    .build(),
            )
        }
        prefs.edit().putStringSet("seen", seen.toList().takeLast(500).toSet()).apply()
    }
}

/**
 * Runs twice a day in the background: adds recurring transactions that have come due, sends reminders,
 * saves the weekly backup when one is due, refreshes the widget.
 */
class ReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as KoshApp
        return runCatching {
            app.allCurrencies.value.forEach { app.repoFor(it.code).postRecurring() }
            SmsScanner.catchUp(app)
            Notifier.run(app, app.repo)
            AutoBackup.run(app)
            KoshWidget.refresh(app)
            Result.success()
        }.getOrElse { Result.retry() }
    }

    companion object {
        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "daily-check", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<ReminderWorker>(12, TimeUnit.HOURS).build(),
            )
        }
    }
}

/** Home-screen widget: net worth, what was spent today, and what was spent this month. Tapping it opens the app. */
class KoshWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val app = context.applicationContext as KoshApp
        val pending = goAsync()
        app.scope.launch {
            try {
                refresh(app)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val PREF_WIDGET_HIDDEN = "widget_hidden"

        suspend fun refresh(context: Context) {
            val app = context.applicationContext as KoshApp
            val anyActive = ids(app, KoshWidget::class.java).isNotEmpty() ||
                ids(app, BudgetWidget::class.java).isNotEmpty() ||
                ids(app, KoshDashboardWidget::class.java).isNotEmpty()
            if (anyActive) render(app, app.repo.snapshot())
        }

        /** Requests the launcher to pin one of Kosh's home-screen widgets directly from inside the app. */
        fun requestPin(context: Context, widgetClass: Class<out AppWidgetProvider>): Boolean {
            val mgr = AppWidgetManager.getInstance(context)
            if (!mgr.isRequestPinAppWidgetSupported) return false
            return runCatching {
                mgr.requestPinAppWidget(ComponentName(context, widgetClass), null, null)
            }.getOrDefault(false)
        }

        internal fun toggleWidgetPrivacy(context: Context) {
            val prefs = context.getSharedPreferences("kosh", Context.MODE_PRIVATE)
            val next = !prefs.getBoolean(PREF_WIDGET_HIDDEN, false)
            prefs.edit().putBoolean(PREF_WIDGET_HIDDEN, next).apply()
        }

        private fun ids(context: Context, widget: Class<*>): IntArray =
            AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, widget))

        /** App Lock always masks home-screen widgets since anyone holding the phone can see the home screen. */
        private fun appLocked(context: Context) =
            context.getSharedPreferences("kosh", Context.MODE_PRIVATE).getBoolean("applock", false)

        private fun hidden(context: Context): Boolean {
            val prefs = context.getSharedPreferences("kosh", Context.MODE_PRIVATE)
            return prefs.getBoolean("applock", false) || prefs.getBoolean(PREF_WIDGET_HIDDEN, false)
        }

        private fun currency(context: Context): CurrencySpec =
            (context.applicationContext as? KoshApp)?.activeCurrency?.value ?: ActiveCurrency.current

        private fun shown(context: Context, v: Double, cur: CurrencySpec = currency(context), compact: Boolean = false): String =
            if (hidden(context)) "${cur.symbol}••••"
            else if (compact) moneyShort(v, cur)
            else money(Math.rint(v), cur)

        private fun spentOn(data: AppData, day: LocalDate): Double = data.txns.sumOf {
            when {
                it.date() != day -> 0.0
                it.type == TxnType.EXPENSE -> it.amount
                it.type == TxnType.INCOME && it.refundFor != null -> -it.amount
                else -> 0.0
            }
        }.coerceAtLeast(0.0)

        /** Draws all placed Kosh widgets from data already in hand (used when the app itself has just loaded or changed it). */
        fun render(context: Context, data: AppData) {
            val cur = currency(context)
            if (ids(context, KoshDashboardWidget::class.java).isNotEmpty()) renderDashboard(context, data, cur)
            if (ids(context, BudgetWidget::class.java).isNotEmpty()) renderBudget(context, data, cur)
            if (ids(context, KoshWidget::class.java).isEmpty()) return
            val today = LocalDate.now()
            val spentToday = spentOn(data, today)
            val views = RemoteViews(context.packageName, R.layout.widget).apply {
                setTextViewText(R.id.widget_networth, shown(context, data.netWorth, cur))
                setTextViewText(R.id.widget_today, shown(context, spentToday, cur))
                setTextViewText(R.id.widget_month, shown(context, data.spent(YearMonth.from(today)), cur))
                setOnClickPendingIntent(R.id.widget_root, openApp(context))
                setOnClickPendingIntent(R.id.widget_add, openApp(context, MainActivity.ACTION_ADD))
            }
            AppWidgetManager.getInstance(context).updateAppWidget(ComponentName(context, KoshWidget::class.java), views)
        }

        /** The balance-and-budget widget: money available now, and this month's spending against the overall budget. */
        private fun renderBudget(context: Context, data: AppData, cur: CurrencySpec) {
            val line = Forecast.overall(data)
            val isHidden = hidden(context)
            val views = RemoteViews(context.packageName, R.layout.widget_budget).apply {
                setTextViewText(R.id.budget_balance, shown(context, data.cashAndBank, cur))
                if (isHidden) {
                    setTextViewText(R.id.budget_spent, if (appLocked(context)) "Kosh is locked" else "Amounts hidden")
                    setTextViewText(R.id.budget_status, "Open the app to see your budget")
                    setProgressBar(R.id.budget_bar, 100, 0, false)
                } else if (line == null) {
                    setTextViewText(R.id.budget_spent, money(Math.rint(data.spent(YearMonth.now())), cur) + " spent this month")
                    setTextViewText(R.id.budget_status, "Set a budget in the app to track it here")
                    setProgressBar(R.id.budget_bar, 100, 0, false)
                } else {
                    val pct = (line.spent / line.budget * 100).toInt()
                    setTextViewText(R.id.budget_spent, "${money(Math.rint(line.spent), cur)} of ${money(Math.rint(line.budget), cur)}")
                    setTextViewText(
                        R.id.budget_status,
                        when (line.status) {
                            BudgetStatus.OVER -> "$pct% used · over by ${money(Math.rint(line.spent - line.budget), cur)}"
                            BudgetStatus.LIKELY_OVER -> "$pct% used · heading over budget"
                            else -> "$pct% used · ${money(Math.rint(line.budget - line.spent), cur)} left"
                        },
                    )
                    setProgressBar(R.id.budget_bar, 100, pct.coerceIn(0, 100), false)
                }
                setOnClickPendingIntent(R.id.budget_root, openApp(context, MainActivity.ACTION_BUDGETS))
                setOnClickPendingIntent(R.id.budget_add, openApp(context, MainActivity.ACTION_ADD))
            }
            AppWidgetManager.getInstance(context).updateAppWidget(ComponentName(context, BudgetWidget::class.java), views)
        }

        /**
         * Flagship 4x3 resizable Kosh Dashboard widget:
         * Net worth, cash & bank, pending alerts review callout, today/month spend, budget status bar,
         * recent activity rows, plus interactive privacy-eye and refresh controls.
         */
        private fun renderDashboard(context: Context, data: AppData, cur: CurrencySpec) {
            val today = LocalDate.now()
            val month = YearMonth.from(today)
            val spentToday = spentOn(data, today)
            val spentMonth = data.spent(month)
            val earnedMonth = data.earned(month)
            val line = Forecast.overall(data, today)
            val isHidden = hidden(context)
            val isLocked = appLocked(context)
            val pendingAlerts = data.toReview.size + data.missed.size

            val colorOk = 0xFF5FE3A1.toInt()
            val colorWarn = 0xFFFFC857.toInt()
            val colorOver = 0xFFFF8272.toInt()
            val colorText = 0xFFEEF3EF.toInt()
            val colorDim = 0xFF9BA8A0.toInt()

            val views = RemoteViews(context.packageName, R.layout.widget_dashboard).apply {
                setTextViewText(R.id.dash_currency, cur.code)
                setImageViewResource(
                    R.id.dash_privacy,
                    if (isHidden) R.drawable.ic_widget_eye_off else R.drawable.ic_widget_eye,
                )
                setTextViewText(R.id.dash_networth, shown(context, data.netWorth, cur))
                setTextViewText(R.id.dash_cash, shown(context, data.cashAndBank, cur, compact = true))
                setTextViewText(R.id.dash_today, shown(context, spentToday, cur, compact = spentToday >= 100_000))
                setTextViewText(R.id.dash_month, shown(context, spentMonth, cur, compact = spentMonth >= 100_000))

                // Pending alerts banner (captured bank SMS/notifications awaiting review)
                if (pendingAlerts > 0 && !isLocked) {
                    setViewVisibility(R.id.dash_review_banner, View.VISIBLE)
                    val label = if (pendingAlerts == 1) "1 bank alert to review" else "$pendingAlerts bank alerts to review"
                    setTextViewText(R.id.dash_review_text, label)
                    setOnClickPendingIntent(R.id.dash_review_banner, openApp(context, MainActivity.ACTION_REVIEW))
                } else {
                    setViewVisibility(R.id.dash_review_banner, View.GONE)
                }

                // 3rd metric column & budget meter
                if (line != null) {
                    setTextViewText(R.id.dash_third_label, context.getString(R.string.widget_budget_short))
                    if (isHidden) {
                        setTextViewText(R.id.dash_third_value, "••%")
                        setTextColor(R.id.dash_third_value, colorDim)
                        setViewVisibility(R.id.dash_budget_block, View.GONE)
                    } else {
                        val pct = (line.spent / line.budget * 100).toInt()
                        val barPct = pct.coerceIn(0, 100)
                        setTextViewText(R.id.dash_third_value, "$pct% used")
                        val statusColor = when (line.status) {
                            BudgetStatus.OVER -> colorOver
                            BudgetStatus.LIKELY_OVER, BudgetStatus.WATCH -> colorWarn
                            BudgetStatus.ON_TRACK -> colorOk
                        }
                        setTextColor(R.id.dash_third_value, statusColor)
                        setViewVisibility(R.id.dash_budget_block, View.VISIBLE)

                        val showOver = line.status == BudgetStatus.OVER
                        val showWarn = line.status == BudgetStatus.LIKELY_OVER || line.status == BudgetStatus.WATCH
                        val showOk = !showOver && !showWarn
                        setViewVisibility(R.id.dash_bar_ok, if (showOk) View.VISIBLE else View.GONE)
                        setViewVisibility(R.id.dash_bar_warn, if (showWarn) View.VISIBLE else View.GONE)
                        setViewVisibility(R.id.dash_bar_over, if (showOver) View.VISIBLE else View.GONE)
                        if (showOk) setProgressBar(R.id.dash_bar_ok, 100, barPct, false)
                        if (showWarn) setProgressBar(R.id.dash_bar_warn, 100, barPct, false)
                        if (showOver) setProgressBar(R.id.dash_bar_over, 100, barPct, false)

                        val statusText = when (line.status) {
                            BudgetStatus.OVER -> "Over by ${money(Math.rint(line.spent - line.budget), cur)} of ${money(Math.rint(line.budget), cur)}"
                            BudgetStatus.LIKELY_OVER -> "${money(Math.rint(line.remaining), cur)} left · heading over budget"
                            else -> "${money(Math.rint(line.remaining), cur)} left of ${money(Math.rint(line.budget), cur)} budget"
                        }
                        setTextViewText(R.id.dash_budget_status, statusText)
                    }
                } else {
                    setTextViewText(R.id.dash_third_label, context.getString(R.string.widget_income_short))
                    setTextViewText(R.id.dash_third_value, shown(context, earnedMonth, cur, compact = earnedMonth >= 100_000))
                    setTextColor(R.id.dash_third_value, if (isHidden) colorDim else colorOk)
                    setViewVisibility(R.id.dash_budget_block, View.GONE)
                }

                // Recent activity rows (up to 3)
                val rowIds = listOf(
                    RowIds(R.id.dash_row_0, R.id.dash_row_0_emoji, R.id.dash_row_0_title, R.id.dash_row_0_date, R.id.dash_row_0_amount),
                    RowIds(R.id.dash_row_1, R.id.dash_row_1_emoji, R.id.dash_row_1_title, R.id.dash_row_1_date, R.id.dash_row_1_amount),
                    RowIds(R.id.dash_row_2, R.id.dash_row_2_emoji, R.id.dash_row_2_title, R.id.dash_row_2_date, R.id.dash_row_2_amount),
                )
                val recent = if (isHidden) emptyList() else data.txns.take(3)
                if (isHidden) {
                    setViewVisibility(R.id.dash_empty, View.VISIBLE)
                    setTextViewText(
                        R.id.dash_empty,
                        if (isLocked) "Kosh is locked — open the app to view activity"
                        else "Amounts hidden — tap the eye icon to reveal",
                    )
                    rowIds.forEach { setViewVisibility(it.root, View.GONE) }
                } else if (recent.isEmpty()) {
                    setViewVisibility(R.id.dash_empty, View.VISIBLE)
                    setTextViewText(R.id.dash_empty, context.getString(R.string.widget_empty_recent))
                    rowIds.forEach { setViewVisibility(it.root, View.GONE) }
                } else {
                    setViewVisibility(R.id.dash_empty, View.GONE)
                    rowIds.forEachIndexed { i, ids ->
                        val t = recent.getOrNull(i)
                        if (t == null) {
                            setViewVisibility(ids.root, View.GONE)
                        } else {
                            setViewVisibility(ids.root, View.VISIBLE)
                            setTextViewText(ids.emoji, data.emoji(t.category))
                            setTextViewText(ids.title, t.title())
                            setTextViewText(ids.date, dayLabel(t.date()))
                            val formatted = money(Math.rint(t.amount), cur)
                            val (signed, amtColor) = when (t.type) {
                                TxnType.EXPENSE -> "−$formatted" to colorText
                                TxnType.INCOME -> "+$formatted" to colorOk
                                TxnType.TRANSFER -> formatted to colorDim
                            }
                            setTextViewText(ids.amount, signed)
                            setTextColor(ids.amount, amtColor)
                        }
                    }
                }

                // Click targets
                setOnClickPendingIntent(R.id.dash_root, openApp(context))
                setOnClickPendingIntent(R.id.dash_add, openApp(context, MainActivity.ACTION_ADD))
                setOnClickPendingIntent(R.id.dash_metrics_card, openApp(context, MainActivity.ACTION_BUDGETS))
                setOnClickPendingIntent(R.id.dash_recent_header, openApp(context, MainActivity.ACTION_ACTIVITY))
                setOnClickPendingIntent(R.id.dash_all_activity, openApp(context, MainActivity.ACTION_ACTIVITY))
                setOnClickPendingIntent(
                    R.id.dash_privacy,
                    widgetAction(context, KoshDashboardWidget.ACTION_TOGGLE_PRIVACY, 10),
                )
                setOnClickPendingIntent(
                    R.id.dash_refresh,
                    widgetAction(context, KoshDashboardWidget.ACTION_REFRESH, 11),
                )
            }
            AppWidgetManager.getInstance(context).updateAppWidget(ComponentName(context, KoshDashboardWidget::class.java), views)
        }

        private data class RowIds(val root: Int, val emoji: Int, val title: Int, val date: Int, val amount: Int)
    }
}

/** Home-screen widget showing the money available now and how much of the month's budget is used. */
class BudgetWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val app = context.applicationContext as KoshApp
        val pending = goAsync()
        app.scope.launch {
            try {
                KoshWidget.refresh(app)
            } finally {
                pending.finish()
            }
        }
    }
}

/**
 * Full 4x3 resizable Kosh Dashboard widget with net worth, cash & bank, today/month spend,
 * budget progress bar, pending bank alerts banner, recent transactions, and interactive privacy/refresh controls.
 */
class KoshDashboardWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val app = context.applicationContext as KoshApp
        val pending = goAsync()
        app.scope.launch {
            try {
                KoshWidget.refresh(app)
            } finally {
                pending.finish()
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_TOGGLE_PRIVACY -> {
                KoshWidget.toggleWidgetPrivacy(context)
                val app = context.applicationContext as KoshApp
                val pending = goAsync()
                app.scope.launch {
                    try {
                        KoshWidget.refresh(app)
                    } finally {
                        pending.finish()
                    }
                }
            }
            ACTION_REFRESH -> {
                val app = context.applicationContext as KoshApp
                val pending = goAsync()
                app.scope.launch {
                    try {
                        KoshWidget.refresh(app)
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }

    companion object {
        const val ACTION_TOGGLE_PRIVACY = "app.kosh.WIDGET_TOGGLE_PRIVACY"
        const val ACTION_REFRESH = "app.kosh.WIDGET_REFRESH"
    }
}
