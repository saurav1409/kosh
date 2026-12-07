package app.kosh.data

import java.time.LocalDate
import java.time.YearMonth

/** Money in and out over one month. */
data class MonthTotals(val month: YearMonth, val income: Double, val spending: Double) {
    val saved: Double get() = income - spending
    /** Share of income kept; null when there was no income. */
    val rate: Double? get() = if (income > 0) saved / income else null
}

/** One budgeted category: what was planned and what happened. */
data class PlanLine(
    val name: String,
    val emoji: String,
    val planned: Double,
    val actual: Double,
    /** Where the month is heading; only for the current month. */
    val projected: Double?,
) {
    val within: Boolean get() = actual <= planned
}

data class PlanSummary(
    val month: YearMonth,
    val lines: List<PlanLine>,
    /** Spending in categories that have no budget, biggest first. */
    val unplanned: List<Pair<String, Double>>,
) {
    val planned: Double get() = lines.sumOf { it.planned }
    val actual: Double get() = lines.sumOf { it.actual }
    val unplannedTotal: Double get() = unplanned.sumOf { it.second }
    val withinCount: Int get() = lines.count { it.within }
}

/** How fast things are improving (or not), month on month. */
data class Velocity(
    /** How many full months the recent figures cover (at most 3). */
    val months: Int,
    val savedPerMonth: Double,
    /** The same over the three months before those; null without that much history. */
    val savedBefore: Double?,
    val rate: Double?,
    val rateBefore: Double?,
    /** Change in credit-card dues per month over the last three months; negative means they are coming down. */
    val cardDebtPerMonth: Double?,
    /** EMIs going to loans each month. */
    val loanEmi: Double,
    /** Net worth change per month lately. */
    val netWorthPerMonth: Double?,
)

data class MonthRecords(
    /** Every month considered, oldest first. */
    val months: List<MonthTotals>,
    /** Most saved. */
    val best: MonthTotals,
    /** Least saved (or most overspent). */
    val worst: MonthTotals,
    val lowestSpending: MonthTotals,
    val highestSpending: MonthTotals,
    /** The category that pushed the highest-spending month up most, and by how much over its usual. */
    val highestReason: Pair<String, Double>?,
    val averageSpending: Double,
    val averageSaved: Double,
)

/** What next month is likely to look like, going by the trend of recent months. */
data class Outlook(
    val month: YearMonth,
    val income: Double,
    val spending: Double,
    /** Biggest expected categories. */
    val categories: List<Pair<String, Double>>,
    /** How many past months this is based on. */
    val basedOn: Int,
    /** Which way spending has been moving, per month. */
    val spendingTrend: Double,
)

/**
 * Month-by-month comparisons and projections over the transaction history. Plain arithmetic, free of
 * Android, so it can be unit-tested. "Full months" are the months before the current one: the current
 * month is still under way and would drag every average down.
 */
object Trends {
    fun totals(data: AppData, month: YearMonth) = MonthTotals(month, data.earned(month), data.spent(month))

    /** Full months before [today]'s month, oldest first, back to the first month with any transaction, at most [count]. */
    fun pastMonths(data: AppData, today: LocalDate, count: Int): List<YearMonth> {
        val earliest = data.txns.minOfOrNull { it.timestamp }?.toLocalDate()?.let(YearMonth::from) ?: return emptyList()
        val current = YearMonth.from(today)
        return (count downTo 1).map { current.minusMonths(it.toLong()) }.filter { it >= earliest }
    }

    /**
     * The next value of a monthly series (oldest first). Half a straight-line trend, half an average that
     * leans on recent months: a pure trend line overreacts to one expensive month, a pure average ignores a
     * real change. Never below zero and never more than half again the highest month seen.
     */
    fun predict(values: List<Double>): Double {
        val n = values.size
        if (n == 0) return 0.0
        if (n < 3) return values.average()
        val weighted = values.withIndex().sumOf { (i, v) -> v * (i + 1) } / (n * (n + 1) / 2.0)
        val trend = slope(values)
        val line = values.average() + trend * (n - (n - 1) / 2.0)
        return ((weighted + line) / 2).coerceIn(0.0, values.max() * 1.5)
    }

    /** Least-squares slope of a series against 0, 1, 2…: how much it moves per step. */
    fun slope(values: List<Double>): Double {
        val n = values.size
        if (n < 2) return 0.0
        val mx = (n - 1) / 2.0
        val my = values.average()
        var num = 0.0
        var den = 0.0
        values.forEachIndexed { i, v -> num += (i - mx) * (v - my); den += (i - mx) * (i - mx) }
        return if (den == 0.0) 0.0 else num / den
    }

    /** Budgeted categories for [month]: planned against actual (and, for the current month, where it is heading). */
    fun plan(data: AppData, month: YearMonth, today: LocalDate = LocalDate.now()): PlanSummary? {
        val budgeted = data.categories.filter { !it.income && (it.budget ?: 0.0) > 0 }
        if (budgeted.isEmpty()) return null
        val spent = data.byCategory(month)
        val byName = spent.toMap()
        val projected = if (month == YearMonth.from(today)) Forecast.budgets(data, today).associate { it.name to it.projected } else emptyMap()
        val names = budgeted.map { it.name }.toSet()
        val lines = budgeted.map { c ->
            PlanLine(c.name, c.emoji, c.budget!!, byName[c.name] ?: 0.0, projected[c.name])
        }.sortedByDescending { it.actual / it.planned }
        return PlanSummary(month, lines, spent.filter { it.first !in names && it.second > 0 })
    }

    fun velocity(data: AppData, today: LocalDate = LocalDate.now()): Velocity? {
        val past = pastMonths(data, today, 6).map { totals(data, it) }
        if (past.isEmpty()) return null
        val recent = past.takeLast(3)
        val before = past.dropLast(3)
        fun rate(ms: List<MonthTotals>): Double? = ms.sumOf { it.income }.takeIf { it > 0 }?.let { ms.sumOf { m -> m.saved } / it }
        val cards = Forecast.cardDebtByMonth(data, today, count = 4).map { it.second }
        val cardChange = if (cards.size >= 2 && cards.any { it > 0 }) (cards.last() - cards.first()) / (cards.size - 1) else null
        val emi = data.holdings.filter { it.kind.liability && it.currentValue > 0 }.sumOf { it.monthly ?: 0.0 }
        return Velocity(
            months = recent.size,
            savedPerMonth = recent.map { it.saved }.average(),
            savedBefore = before.takeIf { it.isNotEmpty() }?.map { it.saved }?.average(),
            rate = rate(recent),
            rateBefore = before.takeIf { it.isNotEmpty() }?.let(::rate),
            cardDebtPerMonth = cardChange,
            loanEmi = emi,
            netWorthPerMonth = Forecast.netWorthPace(data, today),
        )
    }

    /** Best and worst of the last [count] full months. Needs at least two months with something in them. */
    fun records(data: AppData, today: LocalDate = LocalDate.now(), count: Int = 12): MonthRecords? {
        val months = pastMonths(data, today, count).map { totals(data, it) }.filter { it.income > 0 || it.spending > 0 }
        if (months.size < 2) return null
        val highest = months.maxBy { it.spending }
        // What made the most expensive month expensive: the category furthest above its own usual level.
        val usual = HashMap<String, Double>()
        for (m in months) for ((cat, v) in data.byCategory(m.month)) usual[cat] = (usual[cat] ?: 0.0) + v / months.size
        val reason = data.byCategory(highest.month)
            .map { (cat, v) -> cat to v - (usual[cat] ?: 0.0) }
            .maxByOrNull { it.second }?.takeIf { it.second > 0 }
        return MonthRecords(
            months = months,
            best = months.maxBy { it.saved },
            worst = months.minBy { it.saved },
            lowestSpending = months.minBy { it.spending },
            highestSpending = highest,
            highestReason = reason,
            averageSpending = months.map { it.spending }.average(),
            averageSaved = months.map { it.saved }.average(),
        )
    }

    /** Next month, going by the last six full months. */
    fun outlook(data: AppData, today: LocalDate = LocalDate.now(), top: Int = 5): Outlook? {
        val past = pastMonths(data, today, 6)
        if (past.isEmpty()) return null
        val spending = past.map { data.spent(it) }
        val income = past.map { data.earned(it) }
        val byCat = HashMap<String, DoubleArray>()
        past.forEachIndexed { i, m ->
            for ((cat, v) in data.byCategory(m)) byCat.getOrPut(cat) { DoubleArray(past.size) }[i] = v
        }
        val cats = byCat.map { (cat, arr) -> cat to predict(arr.toList()) }
            .filter { it.second >= 1 }.sortedByDescending { it.second }.take(top)
        return Outlook(YearMonth.from(today).plusMonths(1), predict(income), predict(spending), cats, past.size, slope(spending))
    }

    /** Spending in one category for each of the last [count] months, the current one included, oldest first. */
    fun categoryHistory(data: AppData, category: String, today: LocalDate = LocalDate.now(), count: Int = 12): List<Pair<YearMonth, Double>> {
        val current = YearMonth.from(today)
        val months = (count - 1 downTo 0).map { current.minusMonths(it.toLong()) }
        val sums = HashMap<YearMonth, Double>()
        for (t in data.txns) {
            val delta = when {
                t.type == TxnType.EXPENSE && t.category == category -> t.amount
                t.type == TxnType.INCOME && t.refundFor == category -> -t.amount
                else -> continue
            }
            val m = t.month()
            if (m >= months.first()) sums[m] = (sums[m] ?: 0.0) + delta
        }
        return months.map { it to (sums[it] ?: 0.0).coerceAtLeast(0.0) }
    }

    /** Income for [month] by category, biggest first (excluding refunds linked to spending categories). */
    fun incomeBySource(data: AppData, month: YearMonth): List<Pair<String, Double>> =
        data.txns.filter { it.type == TxnType.INCOME && it.refundFor == null && it.month() == month }
            .groupBy { it.category }.map { (k, v) -> k to v.sumOf { it.amount } }.sortedByDescending { it.second }
}
