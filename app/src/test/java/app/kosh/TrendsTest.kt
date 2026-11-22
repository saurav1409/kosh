package app.kosh

import app.kosh.data.Account
import app.kosh.data.AccountType
import app.kosh.data.AppData
import app.kosh.data.BudgetStatus
import app.kosh.data.Category
import app.kosh.data.Forecast
import app.kosh.data.Trends
import app.kosh.data.Txn
import app.kosh.data.TxnType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

class TrendsTest {
    private val today = LocalDate.of(2026, 11, 15)
    private var nextId = 1L
    private fun at(date: LocalDate) = date.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private fun spend(amount: Double, date: LocalDate, category: String = "Food") =
        Txn(id = nextId++, amount = amount, type = TxnType.EXPENSE, accountId = 1, category = category, timestamp = at(date))
    private fun income(amount: Double, date: LocalDate) =
        Txn(id = nextId++, amount = amount, type = TxnType.INCOME, accountId = 1, category = "Salary", timestamp = at(date))
    private val bank = Account(id = 1, name = "Bank", type = AccountType.BANK, openingBalance = 100_000.0)
    private fun data(txns: List<Txn>, categories: List<Category> = emptyList()) =
        AppData(accounts = listOf(bank), txns = txns.sortedByDescending { it.timestamp }, categories = categories, loaded = true)
    private fun month(back: Long) = today.minusMonths(back).withDayOfMonth(10)

    @Test fun predictFollowsAFlatSeries() = assertEquals(100.0, Trends.predict(listOf(100.0, 100.0, 100.0, 100.0)), 0.001)

    @Test fun predictLeansIntoARiseWithoutRunningAway() {
        // Trend line says 500, recent-weighted average says 300: halfway between.
        assertEquals(400.0, Trends.predict(listOf(100.0, 200.0, 300.0, 400.0)), 0.001)
    }

    @Test fun predictWithTooLittleHistoryIsTheAverage() = assertEquals(150.0, Trends.predict(listOf(100.0, 200.0)), 0.001)

    @Test fun predictNeverGoesNegative() = assertEquals(0.0, Trends.predict(listOf(900.0, 500.0, 100.0, 0.0)), 0.001)

    @Test fun slopeOfAStraightLine() = assertEquals(-50.0, Trends.slope(listOf(300.0, 250.0, 200.0, 150.0)), 0.001)

    @Test fun pastMonthsStopAtTheFirstMonthWithData() {
        val d = data(listOf(spend(10.0, month(2))))
        assertEquals(listOf(YearMonth.of(2026, 9), YearMonth.of(2026, 10)), Trends.pastMonths(d, today, 6))
    }

    @Test fun recordsFindBestWorstAndWhy() {
        val d = data(
            listOf(
                income(50_000.0, month(3)), spend(20_000.0, month(3)),
                income(50_000.0, month(2)), spend(20_000.0, month(2)), spend(25_000.0, month(2), "Travel"),
                income(50_000.0, month(1)), spend(10_000.0, month(1)),
                spend(99_000.0, month(0)), // the current month is not a full month and is left out
            )
        )
        val r = Trends.records(d, today)!!
        assertEquals(3, r.months.size)
        assertEquals(YearMonth.of(2026, 10), r.best.month)
        assertEquals(YearMonth.of(2026, 9), r.worst.month)
        assertEquals(YearMonth.of(2026, 9), r.highestSpending.month)
        assertEquals(YearMonth.of(2026, 10), r.lowestSpending.month)
        assertEquals("Travel", r.highestReason!!.first)
    }

    @Test fun recordsNeedTwoMonths() = assertNull(Trends.records(data(listOf(spend(10.0, month(1)))), today))

    @Test fun planComparesBudgetsAndListsUnbudgetedSpending() {
        val cats = listOf(Category("Food", "🍔", budget = 5000.0), Category("Fuel", "⛽", budget = 2000.0), Category("Fun", "🎉"))
        val d = data(listOf(spend(6000.0, month(1)), spend(1500.0, month(1), "Fuel"), spend(800.0, month(1), "Fun")), cats)
        val p = Trends.plan(d, YearMonth.of(2026, 10), today)!!
        assertEquals(7000.0, p.planned, 0.001)
        assertEquals(7500.0, p.actual, 0.001)
        assertEquals(1, p.withinCount)
        assertEquals("Food", p.lines.first().name) // furthest over first
        assertNull(p.lines.first().projected) // past month: nothing to project
        assertEquals(listOf("Fun" to 800.0), p.unplanned)
    }

    @Test fun planIsNullWithoutBudgets() = assertNull(Trends.plan(data(listOf(spend(1.0, today))), YearMonth.from(today), today))

    @Test fun outlookProjectsFromFullMonths() {
        val d = data((1L..4L).flatMap { listOf(income(40_000.0, month(it)), spend(10_000.0 * (5 - it), month(it))) })
        // Spending went 10k, 20k, 30k, 40k: rising 10k a month.
        val o = Trends.outlook(d, today)!!
        assertEquals(YearMonth.of(2026, 12), o.month)
        assertEquals(4, o.basedOn)
        assertEquals(10_000.0, o.spendingTrend, 0.001)
        assertEquals(40_000.0, o.income, 0.001)
        assertTrue(o.spending > 30_000 && o.spending <= 60_000)
    }

    @Test fun velocityComparesRecentMonthsWithTheOnesBefore() {
        val txns = (1L..6L).flatMap { back -> listOf(income(50_000.0, month(back)), spend(if (back <= 3) 30_000.0 else 40_000.0, month(back))) }
        val v = Trends.velocity(data(txns), today)!!
        assertEquals(3, v.months)
        assertEquals(20_000.0, v.savedPerMonth, 0.001)
        assertEquals(10_000.0, v.savedBefore!!, 0.001)
        assertEquals(0.4, v.rate!!, 0.001)
        assertEquals(0.2, v.rateBefore!!, 0.001)
    }

    @Test fun categoryHistoryCoversTwelveMonthsEndingNow() {
        val d = data(listOf(spend(100.0, month(0)), spend(50.0, month(1)), spend(70.0, month(1), "Fuel"), spend(9.0, month(14))))
        val h = Trends.categoryHistory(d, "Food", today)
        assertEquals(12, h.size)
        assertEquals(YearMonth.from(today), h.last().first)
        assertEquals(100.0, h.last().second, 0.001)
        assertEquals(50.0, h[10].second, 0.001)
        assertEquals(150.0, h.sumOf { it.second }, 0.001)
    }

    @Test fun budgetLineGivesWhatIsLeftPerDay() {
        val cats = listOf(Category("Food", "🍔", budget = 3200.0))
        val b = Forecast.budgets(data(listOf(spend(1600.0, today.minusDays(1))), cats), today).single()
        assertEquals(16, b.daysLeft) // 15th to 30th, today included
        assertEquals(1600.0, b.remaining, 0.001)
        assertEquals(100.0, b.perDay, 0.001)
    }

    @Test fun runsOutDateFollowsTheProjectedPace() {
        // 15 days left after today, 1500 more expected at an even 100 a day; 500 of budget left: gone in 5 days.
        assertEquals(today.plusDays(5), Forecast.runsOut(budget = 1000.0, spent = 500.0, projected = 2000.0, today = today))
        assertNull(Forecast.runsOut(1000.0, 500.0, 900.0, today))
        assertNull(Forecast.runsOut(1000.0, 1200.0, 2000.0, today))
    }

    @Test fun overspendingWarningsCarryTheRunOutDate() {
        val cats = listOf(Category("Food", "🍔", budget = 4000.0))
        // Last month 1000 in the first half and 6000 in the second; this month 3000 by the 15th.
        val d = data(listOf(spend(1000.0, month(1).withDayOfMonth(5)), spend(6000.0, month(1).withDayOfMonth(25)), spend(3000.0, today)), cats)
        val b = Forecast.budgets(d, today).single()
        assertEquals(BudgetStatus.LIKELY_OVER, b.status)
        assertNotNull(b.runsOut)
        assertTrue(b.runsOut!! > today && b.runsOut!! <= today.withDayOfMonth(30))
    }
}
