package app.kosh

import app.kosh.data.Account
import app.kosh.data.AccountType
import app.kosh.data.AppData
import app.kosh.data.BudgetStatus
import app.kosh.data.Cadence
import app.kosh.data.Category
import app.kosh.data.Dedup
import app.kosh.data.Forecast
import app.kosh.data.Holding
import app.kosh.data.HoldingKind
import app.kosh.data.HoldingMath
import app.kosh.data.Person
import app.kosh.data.Recurring
import app.kosh.data.RecurringSchedule
import app.kosh.data.Source
import app.kosh.data.Special
import app.kosh.data.Txn
import app.kosh.data.TxnType
import app.kosh.data.cleanTags
import app.kosh.data.tagList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class ForecastTest {
    private val today = LocalDate.of(2026, 11, 15)
    private var nextId = 1L

    private fun at(date: LocalDate) = date.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun spend(amount: Double, date: LocalDate, category: String = "Food", account: Long = 1) =
        Txn(id = nextId++, amount = amount, type = TxnType.EXPENSE, accountId = account, category = category, timestamp = at(date))

    private fun income(amount: Double, date: LocalDate) =
        Txn(id = nextId++, amount = amount, type = TxnType.INCOME, accountId = 1, category = "Salary", timestamp = at(date))

    private val bank = Account(id = 1, name = "Bank", type = AccountType.BANK, openingBalance = 100_000.0)
    private val card = Account(id = 2, name = "Card", type = AccountType.CREDIT_CARD)

    private fun data(txns: List<Txn>, categories: List<Category> = emptyList(), settings: Map<String, String> = emptyMap(), accounts: List<Account> = listOf(bank, card)) =
        AppData(accounts = accounts, txns = txns.sortedByDescending { it.timestamp }, categories = categories, settings = settings, loaded = true)

    @Test fun budgetStatuses() {
        assertEquals(BudgetStatus.ON_TRACK, Forecast.status(spent = 100.0, projected = 400.0, budget = 1000.0))
        assertEquals(BudgetStatus.WATCH, Forecast.status(spent = 850.0, projected = 950.0, budget = 1000.0))
        assertEquals(BudgetStatus.LIKELY_OVER, Forecast.status(spent = 500.0, projected = 1200.0, budget = 1000.0))
        assertEquals(BudgetStatus.OVER, Forecast.status(spent = 1000.0, projected = 1000.0, budget = 1000.0))
    }

    @Test fun aLumpEarlyInTheMonthIsNotMultipliedForward() {
        // Rent on the 3rd of every month, nothing else. By the 15th the projection must still be one rent.
        val txns = listOf(
            spend(28_000.0, LocalDate.of(2026, 9, 3), "Rent"), spend(28_000.0, LocalDate.of(2026, 10, 3), "Rent"),
            spend(28_000.0, LocalDate.of(2026, 11, 3), "Rent"),
        )
        val line = Forecast.budgets(data(txns, listOf(Category("Rent", "🏠", budget = 30_000.0))), today).single()
        assertEquals(28_000.0, line.projected, 0.01)
        assertEquals(BudgetStatus.WATCH, line.status)
    }

    @Test fun projectionAddsWhatUsuallyComesLaterInTheMonth() {
        // Past months: 2,000 in the first half and 4,000 in the second. This month: 2,000 so far.
        val txns = listOf(9, 10).flatMap { m ->
            listOf(spend(2_000.0, LocalDate.of(2026, m, 5)), spend(4_000.0, LocalDate.of(2026, m, 25)))
        } + spend(2_000.0, LocalDate.of(2026, 11, 5))
        val line = Forecast.budgets(data(txns, listOf(Category("Food", "🍔", budget = 5_000.0))), today).single()
        assertEquals(2_000.0, line.spent, 0.01)
        assertEquals(6_000.0, line.projected, 0.01)
        assertEquals(BudgetStatus.LIKELY_OVER, line.status)
    }

    @Test fun firstMonthFallsBackToTheCurrentPace() {
        val line = Forecast.budgets(data(listOf(spend(1_500.0, LocalDate.of(2026, 11, 10))), listOf(Category("Food", "🍔", budget = 10_000.0))), today).single()
        assertEquals(3_000.0, line.projected, 0.01) // 1,500 in 15 days → 3,000 in 30
    }

    @Test fun overallBudgetUsesTheManualLimitOrElseTheCategoriesAddedUp() {
        val cats = listOf(Category("Food", "🍔", budget = 5_000.0), Category("Fuel", "⛽", budget = 3_000.0), Category("Other", "🔖"))
        val txns = listOf(spend(1_000.0, LocalDate.of(2026, 11, 2)))
        assertEquals(8_000.0, Forecast.overall(data(txns, cats), today)!!.budget, 0.01)
        assertEquals(20_000.0, Forecast.overall(data(txns, cats, mapOf("budget.total" to "20000")), today)!!.budget, 0.01)
        assertNull(Forecast.overall(data(txns), today))
    }

    @Test fun cashFlowStartsFromBalancesLessCardDuesAndAddsATypicalMonth() {
        val txns = listOf(9, 10).flatMap { m ->
            listOf(income(50_000.0, LocalDate.of(2026, m, 1)), spend(30_000.0, LocalDate.of(2026, m, 20)))
        } + income(50_000.0, LocalDate.of(2026, 11, 1)) + spend(5_000.0, LocalDate.of(2026, 11, 10), account = 2)
        val f = Forecast.cashFlow(data(txns), today)
        // Bank: 100,000 + 3×50,000 − 2×30,000 = 190,000; card owes 5,000.
        assertEquals(185_000.0, f.start, 0.01)
        assertEquals(2, f.basedOnMonths)
        // Rest of this month: the usual 30,000 on the 20th is still to come; the salary already arrived.
        assertEquals(155_000.0, f.months[0].endBalance, 0.01)
        // Each later month: +50,000 − 30,000.
        assertEquals(175_000.0, f.months[1].endBalance, 0.01)
        assertEquals(195_000.0, f.months[2].endBalance, 0.01)
    }

    @Test fun comparisonStopsLastMonthAtTheSameDay() {
        val txns = listOf(
            spend(1_000.0, LocalDate.of(2026, 10, 10)), spend(9_000.0, LocalDate.of(2026, 10, 28)), // the 28th is past "day 15"
            spend(1_500.0, LocalDate.of(2026, 11, 12)), spend(400.0, LocalDate.of(2026, 11, 14), "Fuel"),
        )
        val c = Forecast.compare(data(txns), today)
        assertEquals(1_900.0, c.thisMonth, 0.01)
        assertEquals(1_000.0, c.lastMonth, 0.01)
        assertEquals("Food", c.categories.first().first) // moved by 500, more than Fuel's 400
    }

    @Test fun categoriesByMonthKeepsTheBiggestAndLumpsTheRest() {
        val txns = listOf(
            spend(500.0, LocalDate.of(2026, 11, 2), "A"), spend(400.0, LocalDate.of(2026, 11, 2), "B"),
            spend(300.0, LocalDate.of(2026, 10, 2), "C"), spend(50.0, LocalDate.of(2026, 10, 2), "D"),
        )
        val (names, rows) = Forecast.categoriesByMonth(data(txns), today, count = 2, top = 2)
        assertEquals(listOf("A", "B", "Everything else"), names)
        assertEquals(listOf(0.0, 0.0, 350.0), rows[0].second) // October
        assertEquals(listOf(500.0, 400.0, 0.0), rows[1].second) // November
    }

    @Test fun cardDebtIsWalkedBackMonthByMonth() {
        val txns = listOf(
            spend(4_000.0, LocalDate.of(2026, 10, 5), account = 2),
            Txn(id = nextId++, amount = 3_000.0, type = TxnType.TRANSFER, accountId = 1, toAccountId = 2, category = Special.CARD_PAYMENT, timestamp = at(LocalDate.of(2026, 11, 2))),
            spend(2_000.0, LocalDate.of(2026, 11, 9), account = 2),
        )
        val months = Forecast.cardDebtByMonth(data(txns), today, count = 3)
        assertEquals(listOf(0.0, 4_000.0, 3_000.0), months.map { it.second }) // Sep, Oct, now
    }

    @Test fun loanPayoff() {
        assertEquals(10, Forecast.monthsToClear(10_000.0, 1_000.0, null))
        assertEquals(0, Forecast.monthsToClear(0.0, 1_000.0, 9.0))
        // 2,84,000 at 8.9% with an EMI of 13,400 takes two years.
        assertEquals(24, Forecast.monthsToClear(284_000.0, 13_400.0, 8.9))
        // An EMI that does not cover the interest never clears the loan.
        assertNull(Forecast.monthsToClear(1_000_000.0, 5_000.0, 12.0))
    }

    @Test fun debtsListLoansCardsAndBorrowings() {
        val d = AppData(
            accounts = listOf(bank, card),
            txns = listOf(spend(7_000.0, LocalDate.of(2026, 11, 3), account = 2)),
            storedHoldings = listOf(
                Holding(id = 1, name = "Car loan", kind = HoldingKind.LOAN, currentValue = 284_000.0, rate = 8.9, monthly = 13_400.0),
                Holding(id = 2, name = "FD", kind = HoldingKind.FD, currentValue = 100_000.0),
            ),
            storedPeople = listOf(Person(id = 1, name = "Meera", amount = -3_500.0), Person(id = 2, name = "Rohan", amount = 12_000.0)),
            loaded = true,
        )
        val debts = Forecast.debts(d) { "₹${it.toLong()}" }
        assertEquals(listOf("Car loan", "Card", "Meera"), debts.map { it.name })
        assertEquals(24, debts[0].monthsLeft)
    }

    @Test fun goalProgress() {
        val d = data(emptyList(), settings = mapOf("goal.amount" to "400000", "goal.date" to "2027-11-15"))
        val g = Forecast.goal(d, today)!!
        assertEquals(0.25, g.fraction, 0.001) // net worth is the 100,000 in the bank
        assertEquals(300_000.0, g.remaining, 0.01)
        assertEquals(25_000.0, g.neededPerMonth!!, 0.01) // over 12 months
        assertNull(Forecast.goal(data(emptyList()), today))
    }

    @Test fun tagsAreCleanedAndSplit() {
        assertEquals("goa-trip,reimbursable", cleanTags(" Goa Trip, #Reimbursable ,, goa trip"))
        assertNull(cleanTags("  , "))
        assertEquals(listOf("goa-trip", "work"), Txn(amount = 1.0, type = TxnType.EXPENSE, category = "x", timestamp = 0, tags = "goa-trip,work").tagList())
        assertTrue(Txn(amount = 1.0, type = TxnType.EXPENSE, category = "x", timestamp = 0).tagList().isEmpty())
    }

    @Test fun reconciliationOffersNearbyEntriesOfTheSameAmount() {
        val captured = Txn(id = 50, amount = 28_000.0, type = TxnType.EXPENSE, category = "Other", timestamp = at(LocalDate.of(2026, 11, 5)), source = Source.SMS, rawText = "Rs.28000 debited")
        val rent = spend(28_000.0, LocalDate.of(2026, 11, 3), "Rent")           // two days earlier: offered
        val older = spend(28_000.0, LocalDate.of(2026, 10, 3), "Rent")          // a month earlier: not offered
        val other = spend(27_999.0, LocalDate.of(2026, 11, 5))                  // different amount
        val taken = spend(28_000.0, LocalDate.of(2026, 11, 4)).copy(rawText = "already matched to an alert")
        val salary = income(28_000.0, LocalDate.of(2026, 11, 5))                // money in, not out
        val found = Dedup.candidates(captured, listOf(captured, rent, older, other, taken, salary))
        assertEquals(listOf(rent.id), found.map { it.id })
    }

    @Test fun refundLinkedToCategoryOffsetsSpendWithoutInflatingIncome() {
        val month = java.time.YearMonth.of(2026, 11)
        val jacket = spend(4_000.0, LocalDate.of(2026, 11, 4), "Shopping")
        val refund = Txn(id = nextId++, amount = 4_000.0, type = TxnType.INCOME, accountId = 1, category = "Refund", refundFor = "Shopping", timestamp = at(LocalDate.of(2026, 11, 8)))
        val d = data(listOf(jacket, refund))
        assertEquals(0.0, d.spent(month), 0.01)
        assertEquals(0.0, d.earned(month), 0.01)
        assertTrue(d.byCategory(month).isEmpty())
        assertEquals(100_000.0, d.balance(bank), 0.01)
    }

    @Test fun loanEmiTransferReducesLoanOutstandingAndKeepsNetWorthNeutral() {
        val loan = Holding(id = 10, name = "Home loan", kind = HoldingKind.LOAN, invested = 500_000.0, currentValue = 400_000.0, rate = 8.5)
        val emi = Txn(id = nextId++, amount = 25_000.0, type = TxnType.TRANSFER, accountId = 1, holdingId = 10, category = Special.LOAN_EMI, timestamp = at(LocalDate.of(2026, 11, 5)))
        val d = AppData(accounts = listOf(bank), txns = listOf(emi), storedHoldings = listOf(loan), loaded = true)
        assertEquals(75_000.0, d.balance(bank), 0.01)
        assertEquals(375_000.0, d.holdings.single().currentValue, 0.01)
        assertEquals(-300_000.0, d.netWorth, 0.01) // same as 100k - 400k before EMI
    }

    @Test fun oneOffTagDoesNotInflateFutureProjections() {
        val txns = listOf(
            spend(2_000.0, LocalDate.of(2026, 9, 20), "Shopping"),
            spend(2_000.0, LocalDate.of(2026, 10, 20), "Shopping"),
            spend(90_000.0, LocalDate.of(2026, 10, 22), "Shopping").copy(tags = "one-off"),
            spend(1_000.0, LocalDate.of(2026, 11, 5), "Shopping"),
        )
        val line = Forecast.budgets(data(txns, listOf(Category("Shopping", "🛍️", budget = 5_000.0))), today).single()
        // Without the #one-off ₹90,000 purchase, rest-of-month projection is 2,000 -> total 3,000.
        assertEquals(3_000.0, line.projected, 0.01)
        assertEquals(BudgetStatus.ON_TRACK, line.status)
    }

    @Test fun recurringCadencesAndPause() {
        val weekly = Recurring(id = 1, amount = 500.0, type = TxnType.EXPENSE, category = "Food", dayOfMonth = 1, cadence = Cadence.WEEKLY, lastPosted = "2026-11-02")
        assertEquals(listOf(LocalDate.of(2026, 11, 9)), RecurringSchedule.dueDates(weekly, LocalDate.of(2026, 11, 15)))
        assertTrue(RecurringSchedule.dueDates(weekly.copy(paused = true), LocalDate.of(2026, 11, 15)).isEmpty())

        val quarterly = Recurring(id = 2, amount = 3_000.0, type = TxnType.EXPENSE, category = "Bills", dayOfMonth = 10, cadence = Cadence.QUARTERLY, lastPosted = "2026-08-10")
        assertEquals(listOf(LocalDate.of(2026, 11, 10)), RecurringSchedule.dueDates(quarterly, LocalDate.of(2026, 11, 15)))

        val yearly = Recurring(id = 3, amount = 12_000.0, type = TxnType.EXPENSE, category = "Health", dayOfMonth = 1, cadence = Cadence.YEARLY, lastPosted = "2025-11-01")
        assertEquals(listOf(LocalDate.of(2026, 11, 1)), RecurringSchedule.dueDates(yearly, LocalDate.of(2026, 11, 15)))
    }

    @Test fun fdAccruedValueCompoundsQuarterly() {
        val v = HoldingMath.accruedValue(
            kind = HoldingKind.FD, invested = 100_000.0, ratePercent = 8.0,
            startDate = LocalDate.of(2025, 11, 15), today = LocalDate.of(2026, 11, 15),
        )!!
        // 1,00,000 at 8% quarterly for 1 year ≈ 1,08,243
        assertTrue("expected ~108243, got $v", v in 108_150.0..108_350.0)
    }
}
