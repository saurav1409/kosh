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
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.kosh.capture.SmsScanner
import app.kosh.data.AppData
import app.kosh.data.Reminders
import app.kosh.data.Repo
import app.kosh.data.TxnType
import app.kosh.data.date
import app.kosh.ui.money
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.util.concurrent.TimeUnit

/** Everything in the database as one snapshot, for work done away from the screen. */
suspend fun Repo.snapshot(): AppData = AppData(
    accounts = dao.accountsNow(),
    txns = dao.txnsNow().sortedWith(compareByDescending<app.kosh.data.Txn> { it.timestamp }.thenByDescending { it.id }),
    categories = dao.categoriesNow(),
    storedHoldings = dao.holdingsNow(),
    storedPeople = dao.peopleNow(),
    points = dao.pointsNow(),
    recurring = dao.recurringNow(),
    settings = dao.settingsNow().associate { it.name to it.value },
    loaded = true,
)

/** Opens the app; with [add] it opens straight into "new transaction". */
private fun openApp(context: Context, add: Boolean = false): PendingIntent = PendingIntent.getActivity(
    context, if (add) 1 else 0,
    Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        .apply { if (add) action = MainActivity.ACTION_ADD },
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
        suspend fun refresh(context: Context) {
            val app = context.applicationContext as KoshApp
            if (ids(app, KoshWidget::class.java).isNotEmpty() || ids(app, BudgetWidget::class.java).isNotEmpty()) render(app, app.repo.snapshot())
        }

        private fun ids(context: Context, widget: Class<*>): IntArray =
            AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, widget))

        /** With App Lock on, home-screen widgets show no amounts: anyone holding the phone can see the home screen. */
        private fun hidden(context: Context) =
            context.getSharedPreferences("kosh", Context.MODE_PRIVATE).getBoolean("applock", false)

        private fun shown(context: Context, v: Double) = if (hidden(context)) "••••" else money(Math.rint(v))

        /** Draws the widget from data already in hand (used when the app itself has just loaded or changed it). */
        fun render(context: Context, data: AppData) {
            if (ids(context, BudgetWidget::class.java).isNotEmpty()) renderBudget(context, data)
            if (ids(context, KoshWidget::class.java).isEmpty()) return
            val today = LocalDate.now()
            val spentToday = data.txns.sumOf { if (it.type == TxnType.EXPENSE && it.date() == today) it.amount else 0.0 }
            val views = RemoteViews(context.packageName, R.layout.widget).apply {
                setTextViewText(R.id.widget_networth, shown(context, data.netWorth))
                setTextViewText(R.id.widget_today, shown(context, spentToday))
                setTextViewText(R.id.widget_month, shown(context, data.spent(YearMonth.from(today))))
                setOnClickPendingIntent(R.id.widget_root, openApp(context))
                setOnClickPendingIntent(R.id.widget_add, openApp(context, add = true))
            }
            AppWidgetManager.getInstance(context).updateAppWidget(ComponentName(context, KoshWidget::class.java), views)
        }

        /** The balance-and-budget widget: money available now, and this month's spending against the overall budget. */
        private fun renderBudget(context: Context, data: AppData) {
            val line = app.kosh.data.Forecast.overall(data)
            val views = RemoteViews(context.packageName, R.layout.widget_budget).apply {
                setTextViewText(R.id.budget_balance, shown(context, data.cashAndBank))
                if (hidden(context)) {
                    setTextViewText(R.id.budget_spent, "Kosh is locked")
                    setTextViewText(R.id.budget_status, "Open the app to see your budget")
                    setProgressBar(R.id.budget_bar, 100, 0, false)
                } else if (line == null) {
                    setTextViewText(R.id.budget_spent, money(Math.rint(data.spent(YearMonth.now()))) + " spent this month")
                    setTextViewText(R.id.budget_status, "Set a budget in the app to track it here")
                    setProgressBar(R.id.budget_bar, 100, 0, false)
                } else {
                    val pct = (line.spent / line.budget * 100).toInt()
                    setTextViewText(R.id.budget_spent, "${money(Math.rint(line.spent))} of ${money(Math.rint(line.budget))}")
                    setTextViewText(
                        R.id.budget_status,
                        when (line.status) {
                            app.kosh.data.BudgetStatus.OVER -> "$pct% used · over by ${money(Math.rint(line.spent - line.budget))}"
                            app.kosh.data.BudgetStatus.LIKELY_OVER -> "$pct% used · heading over budget"
                            else -> "$pct% used · ${money(Math.rint(line.budget - line.spent))} left"
                        },
                    )
                    setProgressBar(R.id.budget_bar, 100, pct.coerceIn(0, 100), false)
                }
                setOnClickPendingIntent(R.id.budget_root, openApp(context))
                setOnClickPendingIntent(R.id.budget_add, openApp(context, add = true))
            }
            AppWidgetManager.getInstance(context).updateAppWidget(ComponentName(context, BudgetWidget::class.java), views)
        }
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
