package app.kosh.data

import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/** Something worth telling the user about: a bill coming due, an investment maturing, a budget running out. */
data class Reminder(
    /** Stable id for "already notified" bookkeeping. */
    val key: String,
    val emoji: String,
    val title: String,
    val detail: String,
    val date: LocalDate,
    /** Days from today; 0 is today. */
    val daysLeft: Int,
    /** Whether a phone notification is due for it today (as opposed to just listing it in the app). */
    val notify: Boolean,
    /** High-priority warning (e.g. insufficient account balance or card limit for an upcoming debit). */
    val urgent: Boolean = false,
)

/** Details when a linked account or credit card does not have enough balance/limit for upcoming recurring debits. */
data class PaymentShortfall(
    val account: Account,
    val isCreditCard: Boolean,
    val available: Double,
    val totalNeeded: Double,
    val shortBy: Double,
    val combinedCount: Int,
)

object Reminders {
    private fun dayIn(month: YearMonth, day: Int): LocalDate = month.atDay(minOf(day, month.lengthOfMonth()))

    /** The next date on or after [today] that falls on [day] of a month. */
    fun nextOn(day: Int, today: LocalDate): LocalDate {
        val thisMonth = dayIn(YearMonth.from(today), day)
        return if (thisMonth >= today) thisMonth else dayIn(YearMonth.from(today).plusMonths(1), day)
    }

    /**
     * Checks whether [r]'s linked debit account or credit card has enough balance / available limit
     * to cover [r] (plus any other active outgoing recurring payments due from that same account on or before [dueDate]).
     * Returns null when funds/limit are sufficient, when no account is linked, or when a credit card has no limit set.
     */
    fun recurringShortfall(
        data: AppData,
        r: Recurring,
        dueDate: LocalDate,
        today: LocalDate = LocalDate.now(),
    ): PaymentShortfall? {
        if (r.type == TxnType.INCOME) return null
        val accId = r.accountId ?: return null
        val acc = data.accountMap[accId] ?: return null
        val isCard = acc.type == AccountType.CREDIT_CARD
        val available = if (isCard) {
            val limit = acc.creditLimit?.takeIf { it > 0 } ?: return null
            val owed = (-data.balance(acc)).coerceAtLeast(0.0)
            (limit - owed).coerceAtLeast(0.0)
        } else {
            data.balance(acc)
        }
        val stacked = data.recurring.filter { other ->
            !other.paused &&
                other.type != TxnType.INCOME &&
                other.accountId == accId &&
                !RecurringSchedule.nextDue(other, today).isAfter(dueDate)
        }
        val totalNeeded = if (stacked.any { it.id == r.id }) {
            stacked.sumOf { it.amount }
        } else {
            stacked.sumOf { it.amount } + r.amount
        }
        if (available + 0.01 >= totalNeeded) return null
        val safeAvail = available.coerceAtLeast(0.0)
        return PaymentShortfall(
            account = acc,
            isCreditCard = isCard,
            available = safeAvail,
            totalNeeded = totalNeeded,
            shortBy = (totalNeeded - safeAvail).coerceAtLeast(0.0),
            combinedCount = maxOf(1, stacked.size),
        )
    }

    /** Dated things coming up in the next [withinDays] days, soonest first. */
    fun upcoming(data: AppData, today: LocalDate = LocalDate.now(), withinDays: Int = 30, money: (Double) -> String): List<Reminder> {
        val out = ArrayList<Reminder>()
        fun days(d: LocalDate) = ChronoUnit.DAYS.between(today, d).toInt()

        for (a in data.accounts) {
            val due = a.dueDay ?: continue
            if (a.type != AccountType.CREDIT_CARD) continue
            val owed = -data.balance(a)
            if (owed < 1) continue
            val date = nextOn(due, today)
            val left = days(date)
            out += Reminder(
                "card:${a.id}:$date:$left", "💳", "${a.name} bill due", "${money(owed)} owed", date, left,
                notify = left == 3 || left == 1 || left == 0,
            )
        }
        for (h in data.holdings) {
            val date = h.maturityDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: continue
            if (date < today) continue
            val left = days(date)
            val what = if (h.kind.liability) "ends" else "matures"
            out += Reminder(
                "holding:${h.id}:$date:$left", h.kind.emoji, "${h.name} $what",
                h.maturityValue?.let { "Maturity value ${money(it)}" } ?: money(h.currentValue), date, left,
                notify = left == 7 || left == 1 || left == 0,
            )
        }
        for (p in data.people) {
            val date = data.settings[Keys.personReminder(p.id)]?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: continue
            // Paid back since the reminder was set: nothing to remind about.
            if (kotlin.math.abs(p.amount) < 0.005) continue
            // A day the phone missed (switched off, say) is still announced, as due today.
            val left = days(date).coerceAtLeast(0)
            out += Reminder(
                "person:${p.id}:$date", "🤝",
                if (p.amount > 0) "${p.name} owes you ${money(p.amount)}" else "You owe ${p.name} ${money(-p.amount)}",
                if (p.amount > 0) "Time to ask for it back" else "Time to pay it back",
                if (left == 0) today else date, left, notify = left == 0,
            )
        }
        for (r in data.recurring) {
            if (r.paused) continue
            val date = RecurringSchedule.nextDue(r, today)
            val left = days(date)
            val name = r.note.ifBlank { r.category }
            val isOutgoing = r.type == TxnType.EXPENSE || (r.type == TxnType.TRANSFER && r.accountId != null)
            val shortfall = if (isOutgoing) recurringShortfall(data, r, date, today) else null
            if (shortfall != null) {
                val kindWord = if (shortfall.isCreditCard) "limit" else "balance"
                val detail = buildString {
                    append("${money(r.amount)} due · only ${money(shortfall.available)} $kindWord left (short by ${money(shortfall.shortBy)})")
                    if (shortfall.combinedCount > 1) {
                        append(" across ${shortfall.combinedCount} payments")
                    }
                }
                out += Reminder(
                    key = "recurring:${r.id}:$date:low",
                    emoji = "⚠️",
                    title = "Low $kindWord in ${shortfall.account.name} for $name",
                    detail = detail,
                    date = date,
                    daysLeft = left,
                    notify = left == 1 || left == 0,
                    urgent = true,
                )
            } else if (isOutgoing) {
                val accName = r.accountId?.let { data.accountMap[it]?.name }
                val detail = listOfNotNull(
                    money(r.amount),
                    accName?.let { "from $it" },
                    r.cadence.label.lowercase(),
                ).joinToString(" · ")
                out += Reminder(
                    key = "recurring:${r.id}:$date",
                    emoji = "🔁",
                    title = "$name due",
                    detail = detail,
                    date = date,
                    daysLeft = left,
                    notify = left == 1,
                )
            } else {
                out += Reminder(
                    "recurring:${r.id}:$date", "🔁", name,
                    "${money(r.amount)} expected", date, left, notify = false,
                )
            }
        }
        for (t in data.txns) {
            val w = t.warrantyInfo() ?: continue
            val date = w.effectiveExpiry() ?: continue
            if (date < today) continue
            val left = days(date)
            val name = w.brandModel.ifBlank { t.note.ifBlank { t.category } }
            val detail = buildString {
                append("Purchased ${money(t.amount)}")
                if (w.serialNumber.isNotBlank()) append(" · S/N ${w.serialNumber}")
            }
            out += Reminder(
                "warranty:${t.syncId}:$date:$left", "🛡️", "$name warranty expires",
                detail, date, left,
                notify = left == 30 || left == 7 || left == 0,
            )
        }
        return out.filter { it.daysLeft in 0..withinDays }.sortedBy { it.daysLeft }
    }

    /** Budgets that are used up, nearly used, or on course to be exceeded this month. */
    fun budgets(data: AppData, today: LocalDate = LocalDate.now(), money: (Double) -> String): List<Reminder> {
        val month = YearMonth.from(today)
        // The overall limit only when set by hand: otherwise it is the category budgets added up, already covered.
        val overall = if (data.settings[Keys.TOTAL_BUDGET] != null) Forecast.overall(data, today) else null
        val lines = listOfNotNull(overall) + Forecast.budgets(data, today)
        return lines.mapNotNull { b ->
            val (level, title) = when (b.status) {
                BudgetStatus.OVER -> "100" to "${b.name} budget used up"
                BudgetStatus.WATCH -> "80" to "${b.name} budget ${(b.spent / b.budget * 100).toInt()}% used"
                // A projection only means something once a good part of the month has gone by.
                BudgetStatus.LIKELY_OVER -> if (today.dayOfMonth >= 10) "pace" to "${b.name} budget likely to be exceeded" else return@mapNotNull null
                BudgetStatus.ON_TRACK -> return@mapNotNull null
            }
            Reminder(
                "budget:${b.name}:$month:$level", b.emoji, title,
                if (level == "pace") "On course for ${money(b.projected)} against ${money(b.budget)}" +
                    (b.runsOut?.let { ", used up around ${it.dayOfMonth} ${it.month.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.ENGLISH)}" } ?: "")
                else if (level == "80") "${money(b.remaining)} left for ${b.daysLeft} ${if (b.daysLeft == 1) "day" else "days"}, about ${money(b.perDay)} a day"
                else "${money(b.spent)} of ${money(b.budget)} spent this month",
                today, 0, notify = true,
            )
        }
    }
}
