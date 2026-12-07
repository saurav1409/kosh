package app.kosh.data

import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.ln

/** Where a budget stands, from fine to already blown. */
enum class BudgetStatus { ON_TRACK, WATCH, LIKELY_OVER, OVER }

data class BudgetLine(
    val name: String,
    val emoji: String,
    val budget: Double,
    val spent: Double,
    /** What the month is expected to end at, going by how the rest of recent months went. */
    val projected: Double,
    val status: BudgetStatus,
    /** Days of the month still to go, counting today. */
    val daysLeft: Int = 0,
    /** The day the budget is expected to be used up at the pace the month is heading; null if it is not. */
    val runsOut: LocalDate? = null,
) {
    val remaining: Double get() = (budget - spent).coerceAtLeast(0.0)
    /** What can be spent each remaining day and still stay within the budget. */
    val perDay: Double get() = if (daysLeft > 0) remaining / daysLeft else 0.0
}

/** Expected money in and out for one month, and the cash left at its end. */
data class MonthFlow(val month: YearMonth, val income: Double, val spending: Double, val other: Double, val endBalance: Double)

data class CashFlow(
    /** Cash and bank balances today, less what is owed on credit cards. */
    val start: Double,
    val months: List<MonthFlow>,
    /** How many past months the forecast is based on (0 means there was no history to go on). */
    val basedOnMonths: Int,
)

data class Comparison(
    /** Day of the month both figures run up to. */
    val upToDay: Int,
    val thisMonth: Double,
    val lastMonth: Double,
    /** Category, this month so far, last month to the same day; biggest swings first. */
    val categories: List<Triple<String, Double, Double>>,
)

data class Debt(
    val name: String,
    val emoji: String,
    val owed: Double,
    /** Months until it is paid off at the current monthly payment; null when that cannot be worked out. */
    val monthsLeft: Int?,
    val detail: String,
)

/**
 * Budget projections, a cash-flow forecast and month-to-month comparisons. Everything here is plain
 * arithmetic over the transactions, kept free of Android so it can be unit-tested.
 *
 * Projections use "how did the rest of the month go in recent months" rather than "today's pace
 * times the days left": a rent payment on the 3rd should not be multiplied by ten.
 */
object Forecast {
    private fun Txn.isSpend() = type == TxnType.EXPENSE
    private fun Txn.isOneOff() = tagList().any { it == "one-off" || it == "oneoff" }
    private fun Txn.netSpendFor(category: String? = null): Double = when {
        type == TxnType.EXPENSE && (category == null || this.category == category) -> amount
        type == TxnType.INCOME && refundFor != null && (category == null || refundFor == category) -> -amount
        else -> 0.0
    }
    private fun dayIn(m: YearMonth, day: Int): LocalDate = m.atDay(minOf(day, m.lengthOfMonth()))

    /**
     * The full months before [today]'s month that have any transactions, most recent first, at most [max].
     * Drops a very partial earliest month (first transaction after the 18th) when at least one fuller month exists.
     */
    private fun pastMonths(data: AppData, today: LocalDate, max: Int = 3): List<YearMonth> {
        val earliestTxn = data.txns.minByOrNull { it.timestamp } ?: return emptyList()
        val earliestDate = earliestTxn.date()
        val earliest = YearMonth.from(earliestDate)
        val current = YearMonth.from(today)
        val months = (1..max).map { current.minusMonths(it.toLong()) }.filter { it >= earliest }
        return if (months.size >= 2 && earliestDate.dayOfMonth > 18 && months.last() == earliest) {
            months.dropLast(1)
        } else months
    }

    /**
     * What [pick] typically adds up to over the part of a month that is still to come, averaged over recent
     * months (skipping transactions tagged #one-off). With no history it falls back to this month's pace.
     */
    private fun restOfMonth(data: AppData, today: LocalDate, soFar: Double, pick: (Txn) -> Double): Double {
        val past = pastMonths(data, today)
        val current = YearMonth.from(today)
        if (past.isEmpty()) {
            val left = current.lengthOfMonth() - today.dayOfMonth
            return (soFar / today.dayOfMonth * left).coerceAtLeast(0.0)
        }
        val day = today.dayOfMonth
        var sum = 0.0
        for (t in data.txns) {
            if (t.isOneOff()) continue
            val m = t.month()
            if (m in past && t.date() > dayIn(m, day)) sum += pick(t)
        }
        return (sum / past.size).coerceAtLeast(0.0)
    }

    /** Every category that has a budget, with where it stands and where it is heading. Worst first. */
    fun budgets(data: AppData, today: LocalDate = LocalDate.now()): List<BudgetLine> {
        val month = YearMonth.from(today)
        val spent = data.byCategory(month).toMap()
        return data.categories.mapNotNull { c ->
            val budget = c.budget?.takeIf { it > 0 } ?: return@mapNotNull null
            val used = spent[c.name] ?: 0.0
            val projected = used + restOfMonth(data, today, used) { it.netSpendFor(c.name) }
            line(c.name, c.emoji, budget, used, projected, today)
        }.sortedWith(compareByDescending<BudgetLine> { it.status.ordinal }.thenByDescending { it.spent / it.budget })
    }

    /** The whole month against the overall budget (the one set by hand, or else the category budgets added up). */
    fun overall(data: AppData, today: LocalDate = LocalDate.now()): BudgetLine? {
        val budget = data.totalBudget ?: return null
        val used = data.spent(YearMonth.from(today))
        val projected = used + restOfMonth(data, today, used) { it.netSpendFor() }
        return line("All spending", "🧮", budget, used, projected, today)
    }

    private fun line(name: String, emoji: String, budget: Double, spent: Double, projected: Double, today: LocalDate): BudgetLine {
        val month = YearMonth.from(today)
        val daysLeft = month.lengthOfMonth() - today.dayOfMonth + 1
        return BudgetLine(
            name, emoji, budget, spent, projected, status(spent, projected, budget),
            daysLeft = daysLeft, runsOut = runsOut(budget, spent, projected, today),
        )
    }

    /**
     * When the budget runs out if the rest of the month goes the way it is projected to, spread evenly over
     * the days left. Null when it is already used up or is not expected to run out this month.
     */
    fun runsOut(budget: Double, spent: Double, projected: Double, today: LocalDate): LocalDate? {
        if (spent >= budget || projected <= budget) return null
        val rest = YearMonth.from(today).lengthOfMonth() - today.dayOfMonth
        if (rest <= 0) return null
        val perDay = (projected - spent) / rest
        val days = ceil((budget - spent) / perDay).toLong().coerceIn(1, rest.toLong())
        return today.plusDays(days)
    }

    fun status(spent: Double, projected: Double, budget: Double): BudgetStatus = when {
        spent >= budget -> BudgetStatus.OVER
        projected > budget -> BudgetStatus.LIKELY_OVER
        spent >= budget * 0.8 -> BudgetStatus.WATCH
        else -> BudgetStatus.ON_TRACK
    }

    /**
     * Cash expected at the end of this month and the [ahead] months after it. "Cash" is bank, cash and
     * wallet balances less credit-card dues, since those dues get paid out of the same money.
     */
    fun cashFlow(data: AppData, today: LocalDate = LocalDate.now(), ahead: Int = 2): CashFlow {
        val start = data.accounts.sumOf { data.balance(it) }
        fun known(id: Long?) = id != null && data.accountMap.containsKey(id)
        fun income(t: Txn) = if (t.type == TxnType.INCOME && t.refundFor == null && known(t.accountId)) t.amount else 0.0
        fun spend(t: Txn) = when {
            t.type == TxnType.EXPENSE && known(t.accountId) -> t.amount
            t.type == TxnType.INCOME && t.refundFor != null && known(t.accountId) -> -t.amount
            else -> 0.0
        }
        // Money moved to or from somewhere that is not one of the accounts: investments, people, untracked accounts.
        fun other(t: Txn): Double {
            if (t.type != TxnType.TRANSFER || t.accountId == t.toAccountId) return 0.0
            return (if (known(t.toAccountId)) t.amount else 0.0) - (if (known(t.accountId)) t.amount else 0.0)
        }

        val past = pastMonths(data, today)
        val current = YearMonth.from(today)
        fun typical(pick: (Txn) -> Double): Double =
            if (past.isEmpty()) 0.0 else data.txns.sumOf { if (!it.isOneOff() && it.month() in past) pick(it) else 0.0 } / past.size
        fun soFar(pick: (Txn) -> Double) = data.txns.sumOf { if (it.month() == current) pick(it) else 0.0 }

        val months = ArrayList<MonthFlow>()
        // This month: only what is still to come changes the balance.
        val restIn = restOfMonth(data, today, soFar(::income), ::income)
        val restOut = restOfMonth(data, today, soFar(::spend), ::spend)
        val restOther = if (past.isEmpty()) 0.0 else restOfMonth(data, today, 0.0, ::other)
        var balance = start + restIn - restOut + restOther
        months += MonthFlow(current, restIn, restOut, restOther, balance)

        val typicalIn = if (past.isEmpty()) soFar(::income) + restIn else typical(::income)
        val typicalOut = if (past.isEmpty()) soFar(::spend) + restOut else typical(::spend)
        val typicalOther = typical(::other)
        for (i in 1..ahead) {
            balance += typicalIn - typicalOut + typicalOther
            months += MonthFlow(current.plusMonths(i.toLong()), typicalIn, typicalOut, typicalOther, balance)
        }
        return CashFlow(start, months, past.size)
    }

    /** Spending this month so far against last month up to the same day. */
    fun compare(data: AppData, today: LocalDate = LocalDate.now()): Comparison {
        val current = YearMonth.from(today)
        val previous = current.minusMonths(1)
        val cutoff = dayIn(previous, today.dayOfMonth)
        val now = HashMap<String, Double>()
        val then = HashMap<String, Double>()
        for (t in data.txns) {
            val cat: String
            val delta: Double
            when {
                t.isSpend() -> { cat = t.category; delta = t.amount }
                t.type == TxnType.INCOME && t.refundFor != null -> { cat = t.refundFor; delta = -t.amount }
                else -> continue
            }
            val m = t.month()
            if (m == current) now[cat] = (now[cat] ?: 0.0) + delta
            else if (m == previous && t.date() <= cutoff) then[cat] = (then[cat] ?: 0.0) + delta
        }
        val categories = (now.keys + then.keys).map { Triple(it, (now[it] ?: 0.0).coerceAtLeast(0.0), (then[it] ?: 0.0).coerceAtLeast(0.0)) }
            .sortedByDescending { abs(it.second - it.third) }
        return Comparison(today.dayOfMonth, now.values.sum().coerceAtLeast(0.0), then.values.sum().coerceAtLeast(0.0), categories)
    }

    /** Spending for each of the last [count] months, split into the [top] biggest categories plus "Everything else". */
    fun categoriesByMonth(data: AppData, today: LocalDate = LocalDate.now(), count: Int = 6, top: Int = 4): Pair<List<String>, List<Pair<YearMonth, List<Double>>>> {
        val months = (count - 1 downTo 0).map { YearMonth.from(today).minusMonths(it.toLong()) }
        val totals = HashMap<String, Double>()
        val grid = HashMap<Pair<YearMonth, String>, Double>()
        for (t in data.txns) {
            val cat: String
            val delta: Double
            when {
                t.isSpend() -> { cat = t.category; delta = t.amount }
                t.type == TxnType.INCOME && t.refundFor != null -> { cat = t.refundFor; delta = -t.amount }
                else -> continue
            }
            val m = t.month()
            if (m !in months) continue
            totals[cat] = (totals[cat] ?: 0.0) + delta
            grid[m to cat] = (grid[m to cat] ?: 0.0) + delta
        }
        val names = totals.entries.sortedByDescending { it.value }.take(top).map { it.key }
        val hasRest = totals.size > names.size
        val rows = months.map { m ->
            val parts = names.map { grid[m to it] ?: 0.0 }
            val all = totals.keys.sumOf { grid[m to it] ?: 0.0 }
            m to if (hasRest) parts + (all - parts.sum()) else parts
        }
        return (if (hasRest) names + "Everything else" else names) to rows
    }

    /** What is owed on credit cards at the end of each of the last [count] months (the current month: as of now). */
    fun cardDebtByMonth(data: AppData, today: LocalDate = LocalDate.now(), count: Int = 6): List<Pair<YearMonth, Double>> {
        val cards = data.accounts.filter { it.type == AccountType.CREDIT_CARD }.map { it.id }.toSet()
        if (cards.isEmpty()) return emptyList()
        var owed = data.accounts.filter { it.id in cards }.sumOf { -data.balance(it) }
        val current = YearMonth.from(today)
        val out = ArrayList<Pair<YearMonth, Double>>()
        var month = current
        out += month to owed.coerceAtLeast(0.0)
        // Walk back in time, undoing each month's card activity. data.txns is newest first.
        var i = 0
        repeat(count - 1) {
            while (i < data.txns.size && data.txns[i].month() >= month) {
                val t = data.txns[i++]
                if (t.month() != month) continue
                val change = when (t.type) { // effect on the amount owed
                    TxnType.EXPENSE -> if (t.accountId in cards) t.amount else 0.0
                    TxnType.INCOME -> if (t.accountId in cards) -t.amount else 0.0
                    TxnType.TRANSFER -> (if (t.accountId in cards) t.amount else 0.0) - (if (t.toAccountId in cards) t.amount else 0.0)
                }
                owed -= change
            }
            month = month.minusMonths(1)
            out += month to owed.coerceAtLeast(0.0)
        }
        return out.reversed()
    }

    /** Months to clear [owed] paying [monthly] at [ratePercent] a year; null if the payment does not even cover the interest. */
    fun monthsToClear(owed: Double, monthly: Double, ratePercent: Double?): Int? {
        if (owed <= 0) return 0
        if (monthly <= 0) return null
        val r = (ratePercent ?: 0.0) / 1200
        if (r <= 0) return ceil(owed / monthly).toInt()
        if (monthly <= owed * r) return null
        return ceil(-ln(1 - r * owed / monthly) / ln(1 + r)).toInt()
    }

    /** Everything owed: loans (with a payoff estimate where the EMI is known), card dues and money borrowed from people. */
    fun debts(data: AppData, money: (Double) -> String): List<Debt> {
        val out = ArrayList<Debt>()
        for (h in data.holdings) {
            if (!h.kind.liability || h.currentValue <= 0) continue
            val months = h.monthly?.let { monthsToClear(h.currentValue, it, h.rate) }
            out += Debt(
                h.name, h.kind.emoji, h.currentValue, months,
                listOfNotNull(h.rate?.let { "${trim(it)}% a year" }, h.monthly?.let { "EMI ${money(it)}" }).joinToString(" · "),
            )
        }
        for (a in data.accounts) {
            val owed = -data.balance(a)
            if (a.type == AccountType.CREDIT_CARD && owed >= 1) out += Debt(a.name, "💳", owed, null, "Credit card")
        }
        for (p in data.people) if (p.amount <= -1) out += Debt(p.name, "🤝", -p.amount, null, "Borrowed")
        return out.sortedByDescending { it.owed }
    }

    /** How much net worth has changed per month over the last 90 days of history; null with under two weeks of it. */
    fun netWorthPace(data: AppData, today: LocalDate = LocalDate.now()): Double? {
        val history = data.history
        val from = history.lastOrNull { it.day <= today.minusDays(90).toString() } ?: history.firstOrNull() ?: return null
        val days = runCatching { java.time.temporal.ChronoUnit.DAYS.between(LocalDate.parse(from.day), today) }.getOrNull() ?: return null
        return if (days >= 14) (data.netWorth - from.value) / days * 30.44 else null
    }

    private fun trim(v: Double): String = if (v % 1.0 == 0.0) v.toLong().toString() else v.toString()

    /**
     * Progress towards the net worth goal: how far along (0..1), what must be added each month to get there
     * by the target date, and whether the recent pace is enough. Null when no goal is set.
     */
    fun goal(data: AppData, today: LocalDate = LocalDate.now()): GoalProgress? {
        val target = data.goalAmount ?: return null
        val now = data.netWorth
        val date = data.goalDate
        val monthsLeft = date?.let { ((it.year - today.year) * 12 + (it.monthValue - today.monthValue)).coerceAtLeast(0) }
        val needed = if (monthsLeft != null && monthsLeft > 0) (target - now).coerceAtLeast(0.0) / monthsLeft else null
        val pace = netWorthPace(data, today)
        return GoalProgress(target, date, (now / target).coerceIn(0.0, 1.0), (target - now).coerceAtLeast(0.0), needed, pace)
    }
}

data class GoalProgress(
    val target: Double,
    val date: LocalDate?,
    val fraction: Double,
    val remaining: Double,
    /** What net worth must grow by each month to reach the goal on time. */
    val neededPerMonth: Double?,
    /** What it has actually been growing by each month lately. */
    val pacePerMonth: Double?,
)

/** Simple compound-interest valuation helper for FDs, RDs, PPF/EPF, and SGBs. */
object HoldingMath {
    fun accruedValue(
        kind: HoldingKind,
        invested: Double,
        ratePercent: Double?,
        startDate: LocalDate?,
        maturityDate: LocalDate? = null,
        monthly: Double? = null,
        today: LocalDate = LocalDate.now(),
    ): Double? {
        if (kind.liability || ratePercent == null || ratePercent <= 0.0 || startDate == null) return null
        val end = if (maturityDate != null && maturityDate < today) maturityDate else today
        val days = java.time.temporal.ChronoUnit.DAYS.between(startDate, end)
        if (days <= 0L) return null
        val years = days / 365.25
        val r = ratePercent / 100.0
        val quarterly = kind == HoldingKind.FD
        if (monthly != null && monthly > 0.0) {
            val n = (days / 30.4375).toInt().coerceAtLeast(1)
            var total = 0.0
            for (i in 0 until n) {
                val mYears = (n - i) / 12.0
                total += if (quarterly) monthly * Math.pow(1.0 + r / 4.0, 4.0 * mYears)
                else monthly * Math.pow(1.0 + r, mYears)
            }
            val extra = (invested - monthly * n).coerceAtLeast(0.0)
            if (extra > 0.0) {
                total += if (quarterly) extra * Math.pow(1.0 + r / 4.0, 4.0 * years) else extra * Math.pow(1.0 + r, years)
            }
            return total
        }
        if (invested <= 0.0) return null
        return when {
            kind == HoldingKind.GOLD -> invested * (1.0 + r * years) // SGB pays simple annual interest
            quarterly -> invested * Math.pow(1.0 + r / 4.0, 4.0 * years)
            else -> invested * Math.pow(1.0 + r, years)
        }
    }
}
