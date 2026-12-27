package app.kosh.data

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

fun Long.toLocalDate(): LocalDate = Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).toLocalDate()
fun Txn.date(): LocalDate = timestamp.toLocalDate()
fun Txn.month(): YearMonth = YearMonth.from(date())

fun Txn.tagList(): List<String> = tags?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()

/** Turns what the user typed ("Goa trip, #Reimbursable") into the stored form ("goa-trip,reimbursable"). */
fun cleanTags(input: String): String? = input.split(',', '#', ';', '\n')
    .map { it.trim().lowercase().replace(Regex("\\s+"), "-") }.filter { it.isNotEmpty() }.distinct()
    .joinToString(",").ifEmpty { null }

object Keys {
    const val GOAL_AMOUNT = "goal.amount"
    const val GOAL_DATE = "goal.date"
    const val TOTAL_BUDGET = "budget.total"

    /** The day (yyyy-MM-dd) to remind the user about settling up with one person. */
    fun personReminder(id: Long) = "remind.person.$id"
}

/** Category names used for money that merely moves around and must not count as spending. */
object Special {
    const val TRANSFER = "Transfer"
    const val CARD_PAYMENT = "Credit Card Payment"
    const val OTHER = "Other"
    const val OTHER_INCOME = "Other Income"

    // Transfers linked to a person or an investment. The category also carries the direction.
    /** Money given to a person: lent to them, or a debt to them repaid. */
    const val TO_PERSON = "Lending"
    /** Money received from a person: a loan to them repaid, or borrowed from them. */
    const val FROM_PERSON = "Lending Settlement"
    /** Money put into an investment. */
    const val INVEST = "Investment"
    /** Money taken out of an investment. */
    const val REDEEM = "Investment Redemption"
    /** Money paid towards a loan (EMI / prepayment). */
    const val LOAN_EMI = "Loan Repayment"
}

/** One immutable snapshot of everything in the database, plus the numbers derived from it. */
data class AppData(
    val accounts: List<Account> = emptyList(),
    val txns: List<Txn> = emptyList(),
    val categories: List<Category> = emptyList(),
    /** Investments and loans as stored, before linked transactions are applied. */
    val storedHoldings: List<Holding> = emptyList(),
    /** People as stored, before linked transactions are applied. */
    val storedPeople: List<Person> = emptyList(),
    val points: List<NwPoint> = emptyList(),
    val missed: List<MissedAlert> = emptyList(),
    val recurring: List<Recurring> = emptyList(),
    val settings: Map<String, String> = emptyMap(),
    val loaded: Boolean = false,
    val rules: List<MerchantRule> = emptyList(),
) {
    /** The net worth the user is aiming for, and optionally by when. */
    val goalAmount: Double? get() = settings[Keys.GOAL_AMOUNT]?.toDoubleOrNull()?.takeIf { it > 0 }
    val goalDate: LocalDate? get() = settings[Keys.GOAL_DATE]?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    /** The spending limit for a whole month: the one set by hand, or else every category budget added up. */
    val totalBudget: Double?
        get() = settings[Keys.TOTAL_BUDGET]?.toDoubleOrNull()?.takeIf { it > 0 }
            ?: categories.sumOf { it.budget ?: 0.0 }.takeIf { it > 0 }

    /** Every tag in use, most used first. */
    val allTags: List<String> by lazy {
        txns.flatMap { it.tagList() }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }
    }

    /** Money available now: bank, cash and wallet balances (credit cards are not counted). */
    val cashAndBank: Double by lazy { accounts.filter { it.type != AccountType.CREDIT_CARD }.sumOf { balance(it) } }

    val balances: Map<Long, Double> by lazy {
        val m = HashMap<Long, Double>()
        accounts.forEach { m[it.id] = it.openingBalance }
        fun add(id: Long?, delta: Double) {
            if (id != null && m.containsKey(id)) m[id] = m.getValue(id) + delta
        }
        for (t in txns) when (t.type) {
            TxnType.EXPENSE -> add(t.accountId, -t.amount)
            TxnType.INCOME -> add(t.accountId, t.amount)
            TxnType.TRANSFER -> if (t.accountId != t.toAccountId) {
                add(t.accountId, -t.amount); add(t.toAccountId, t.amount)
            }
        }
        m
    }

    fun balance(a: Account): Double = balances[a.id] ?: 0.0

    private val catMap: Map<String, Category> by lazy { categories.associateBy { it.name } }
    val accountMap: Map<Long, Account> by lazy { accounts.associateBy { it.id } }

    fun emoji(category: String): String = catMap[category]?.emoji ?: when (category) {
        Special.TRANSFER -> "🔁"
        Special.CARD_PAYMENT -> "💳"
        Special.TO_PERSON, Special.FROM_PERSON -> "🤝"
        Special.INVEST, Special.REDEEM -> "📈"
        Special.LOAN_EMI -> "📉"
        else -> "🔖"
    }

    val expenseCategories get() = categories.filter { !it.income }
    val incomeCategories get() = categories.filter { it.income }

    // ------------------------------------------------------------------ linked transfers

    /** What linked transfers have added to (or taken from) each person's balance. */
    private val personDeltas: Map<Long, Double> by lazy {
        val m = HashMap<Long, Double>()
        for (t in txns) {
            val id = t.personId ?: continue
            if (t.type != TxnType.TRANSFER) continue
            // Giving them money means they owe more (or I owe less); receiving means the opposite.
            m[id] = (m[id] ?: 0.0) + if (t.category == Special.FROM_PERSON) -t.amount else t.amount
        }
        m
    }

    /** What linked transfers have put into (or taken out of) each investment. */
    private val holdingDeltas: Map<Long, Double> by lazy {
        val m = HashMap<Long, Double>()
        for (t in txns) {
            val id = t.holdingId ?: continue
            if (t.type != TxnType.TRANSFER) continue
            m[id] = (m[id] ?: 0.0) + if (t.category == Special.REDEEM) -t.amount else t.amount
        }
        m
    }

    fun personDelta(id: Long): Double = personDeltas[id] ?: 0.0
    fun holdingDelta(id: Long): Double = holdingDeltas[id] ?: 0.0

    /** People with their balance as it stands now, linked transfers included. */
    val people: List<Person> by lazy { storedPeople.map { it.copy(amount = it.amount + personDelta(it.id)) } }

    /** Investments and loans as they stand now: money put in, taken out, or repaid towards loans is included. */
    val holdings: List<Holding> by lazy {
        storedHoldings.map { h ->
            val d = holdingDelta(h.id)
            if (d == 0.0) h
            else if (h.kind.liability) h.copy(currentValue = (h.currentValue - d).coerceAtLeast(0.0))
            else h.copy(
                invested = (h.invested + d).coerceAtLeast(0.0), currentValue = (h.currentValue + d).coerceAtLeast(0.0),
            )
        }.sortedByDescending { it.currentValue }
    }

    /** All linked transfer transactions (invest / redeem / EMI) for a holding, newest first. */
    fun holdingTxns(holdingId: Long): List<Txn> =
        txns.filter { it.type == TxnType.TRANSFER && it.holdingId == holdingId }

    /** True when a non-loan holding has been fully redeemed (value dropped to ~0 via redemption transfer). */
    fun isRedeemed(h: Holding): Boolean =
        !h.kind.liability && h.currentValue <= 0.005 && holdingTxns(h.id).any { it.category == Special.REDEEM }

    /** Active (unredeemed) investments shown in Wealth and Investments lists. */
    val activeInvestments: List<Holding> by lazy {
        holdings.filter { !it.kind.liability && !isRedeemed(it) }
    }

    /** Closed/redeemed investments (FDs, MFs, etc.) with payout, principal, gain, and credited accounts. */
    val redeemedInvestments: List<RedeemedHolding> by lazy {
        val storedById = storedHoldings.associateBy { it.id }
        holdings.filter { isRedeemed(it) }.map { h ->
            val linked = holdingTxns(h.id)
            val redemptions = linked.filter { it.category == Special.REDEEM }
            val addedIn = linked.filter { it.category != Special.REDEEM }.sumOf { it.amount }
            val baseInvested = storedById[h.id]?.invested ?: 0.0
            val principal = (baseInvested + addedIn).coerceAtLeast(0.0)
            val redeemedAmount = redemptions.sumOf { it.amount }
            val gain = if (principal > 0) redeemedAmount - principal else 0.0
            val redeemedAt = redemptions.maxOfOrNull { it.timestamp } ?: 0L
            val credited = redemptions.mapNotNull { it.toAccountId?.let { id -> accountMap[id]?.name } }.distinct()
            RedeemedHolding(
                holding = h,
                principal = principal,
                redeemedAmount = redeemedAmount,
                gain = gain,
                redeemedAt = redeemedAt,
                creditedAccounts = credited,
                transactions = linked,
            )
        }.sortedByDescending { it.redeemedAt }
    }

    // ------------------------------------------------------------------ net worth

    val assets: Double by lazy {
        accounts.sumOf { balance(it).coerceAtLeast(0.0) } +
            holdings.filter { !it.kind.liability }.sumOf { it.currentValue } +
            people.sumOf { it.amount.coerceAtLeast(0.0) }
    }
    val liabilities: Double by lazy {
        accounts.sumOf { (-balance(it)).coerceAtLeast(0.0) } +
            holdings.filter { it.kind.liability }.sumOf { it.currentValue } +
            people.sumOf { (-it.amount).coerceAtLeast(0.0) }
    }
    val netWorth: Double get() = assets - liabilities

    /** How much one transaction changed net worth: spending lowers it, income raises it, moving money between things you own does nothing. */
    private fun effect(t: Txn): Double {
        fun known(id: Long?) = id != null && accountMap.containsKey(id)
        return when (t.type) {
            TxnType.EXPENSE -> if (known(t.accountId)) -t.amount else 0.0
            TxnType.INCOME -> if (known(t.accountId)) t.amount else 0.0
            TxnType.TRANSFER -> {
                var e = 0.0
                if (t.accountId != t.toAccountId) {
                    if (known(t.accountId)) e -= t.amount
                    if (known(t.toAccountId)) e += t.amount
                }
                if (t.personId != null && storedPeople.any { it.id == t.personId }) {
                    e += if (t.category == Special.FROM_PERSON) -t.amount else t.amount
                }
                if (t.holdingId != null && storedHoldings.any { it.id == t.holdingId }) {
                    // For assets, INVEST raises assets (+); for loans, LOAN_EMI / INVEST lowers liabilities (+).
                    e += if (t.category == Special.REDEEM) -t.amount else t.amount
                }
                e
            }
        }
    }

    /**
     * Net worth for every day, oldest first. From the day the app started keeping daily snapshots those
     * are used; earlier days are worked out backwards from the transactions (investment values are
     * assumed unchanged that far back, since their past prices are not known).
     */
    val history: List<NwPoint> by lazy {
        val today = LocalDate.now()
        val stored = points.sortedBy { it.day }
        val anchorDay = stored.firstOrNull()?.let { runCatching { LocalDate.parse(it.day) }.getOrNull() } ?: today
        var value = stored.firstOrNull()?.value ?: netWorth
        val byDay = HashMap<LocalDate, Double>()
        var earliest = anchorDay
        for (t in txns) {
            val d = t.date()
            if (d > anchorDay) continue
            byDay[d] = (byDay[d] ?: 0.0) + effect(t)
            if (d < earliest) earliest = d
        }
        if (earliest < anchorDay.minusDays(730)) earliest = anchorDay.minusDays(730)
        val back = ArrayList<NwPoint>()
        var day = anchorDay
        // The value at the end of a day is the next day's value minus what happened on that next day.
        while (day > earliest) {
            value -= byDay[day] ?: 0.0
            day = day.minusDays(1)
            back += NwPoint(day.toString(), value)
        }
        back.reversed() + (if (stored.isEmpty()) listOf(NwPoint(today.toString(), netWorth)) else stored)
    }

    val toReview: List<Txn> by lazy { txns.filter { !it.reviewed } }

    fun spent(month: YearMonth): Double = txns.sumOf {
        when {
            it.month() != month -> 0.0
            it.type == TxnType.EXPENSE -> it.amount
            it.type == TxnType.INCOME && it.refundFor != null -> -it.amount
            else -> 0.0
        }
    }.coerceAtLeast(0.0)

    fun earned(month: YearMonth): Double =
        txns.sumOf { if (it.type == TxnType.INCOME && it.refundFor == null && it.month() == month) it.amount else 0.0 }

    /** Spending per category for a month, net of category-linked refunds, biggest first. */
    fun byCategory(month: YearMonth): List<Pair<String, Double>> {
        val m = HashMap<String, Double>()
        for (t in txns) {
            if (t.month() != month) continue
            when {
                t.type == TxnType.EXPENSE -> m[t.category] = (m[t.category] ?: 0.0) + t.amount
                t.type == TxnType.INCOME && t.refundFor != null -> m[t.refundFor] = (m[t.refundFor] ?: 0.0) - t.amount
            }
        }
        return m.entries.filter { it.value > 0.004 }.map { it.key to it.value }.sortedByDescending { it.second }
    }
}

/** Summary of a fully redeemed investment (e.g. matured FD) for redemption history views. */
data class RedeemedHolding(
    val holding: Holding,
    val principal: Double,
    val redeemedAmount: Double,
    val gain: Double,
    val redeemedAt: Long,
    val creditedAccounts: List<String>,
    val transactions: List<Txn>,
)
