package app.kosh.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

enum class TxnType { EXPENSE, INCOME, TRANSFER }
enum class AccountType(val label: String) {
    BANK("Bank account"), CASH("Cash"), WALLET("Wallet"), CREDIT_CARD("Credit card")
}
enum class Source { MANUAL, SMS, NOTIFICATION, IMPORT }
enum class Cadence(val label: String) {
    WEEKLY("Weekly"), MONTHLY("Monthly"), QUARTERLY("Quarterly"), YEARLY("Yearly")
}

enum class HoldingKind(val label: String, val emoji: String, val liability: Boolean = false) {
    FD("Fixed deposit", "🏦"),
    EQUITY("Stocks", "📈"),
    MUTUAL_FUND("Mutual fund", "🥧"),
    GOLD("Gold", "🪙"),
    RETIREMENT("EPF / PPF / NPS", "🛡️"),
    REAL_ESTATE("Property", "🏠"),
    CRYPTO("Crypto", "🔗"),
    OTHER("Other asset", "🔖"),
    LOAN("Loan", "📉", liability = true),
}

@Entity(tableName = "accounts")
data class Account(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val type: AccountType,
    val openingBalance: Double = 0.0,
    /** Last digits of the account / card number, used to match bank alerts to this account. */
    val last4: String? = null,
    val bank: String? = null,
    /** Credit cards only: the day of the month the statement is generated (the billing cycle ends on it). */
    val statementDay: Int? = null,
    /** Credit cards only: the most the card lets you owe. */
    val creditLimit: Double? = null,
    /** Credit cards only: the day of the month the bill must be paid by. */
    val dueDay: Int? = null,
)

/**
 * amount is always positive; direction comes from [type].
 * TRANSFER moves money out of [accountId] and into [toAccountId] (either may be null when the
 * other side is outside the app, e.g. a credit-card bill paid from an untracked account).
 */
@Entity(tableName = "txns", indices = [Index("timestamp"), Index("accountId"), Index("refNo")])
data class Txn(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val amount: Double,
    val type: TxnType,
    val accountId: Long? = null,
    val toAccountId: Long? = null,
    val category: String,
    val note: String = "",
    val timestamp: Long,
    val source: Source = Source.MANUAL,
    /** false for auto-captured transactions the user has not looked at yet. */
    val reviewed: Boolean = true,
    val rawText: String? = null,
    val refNo: String? = null,
    /** A second alert for this same payment that arrived through another channel (kept so it is recognised if it comes again). */
    val altText: String? = null,
    /** For a transfer to or from a person (see Special.TO_PERSON / FROM_PERSON). */
    val personId: Long? = null,
    /** For a transfer into or out of an investment (see Special.INVEST / REDEEM). */
    val holdingId: Long? = null,
    /** Free-form labels, lower case, separated by commas (for example "goa-trip,reimbursable"). */
    val tags: String? = null,
    /** File name of a picture kept as proof (a receipt, or a note of money lent or borrowed), in the app's proofs folder. */
    val photo: String? = null,
    /** Optional JSON-encoded [WarrantyInfo] (expiry dates, serial number, PDF/image receipts) recorded on big purchases. */
    val warranty: String? = null,
    /** For a refund (INCOME): the spending category this refund offsets so net spend stays accurate. */
    val refundFor: String? = null,
    /** Set when auto-posted by a [Recurring] rule, so bank alerts arriving ±3 days later still match it. */
    val recurringId: Long? = null,
    /**
     * The same on every device that syncs this transaction, unlike [id], which each device numbers for
     * itself. Cloud sync matches transactions by this. A copy that is a new transaction needs a new one.
     */
    val syncId: String = newSyncId(),
)

fun newSyncId(): String = java.util.UUID.randomUUID().toString()

@Entity(tableName = "categories")
data class Category(
    @PrimaryKey val name: String,
    val emoji: String,
    val income: Boolean = false,
    val budget: Double? = null,
)

@Entity(tableName = "holdings")
data class Holding(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val kind: HoldingKind,
    /** Amount put in (for loans: original principal). */
    val invested: Double = 0.0,
    /** What it is worth today (for loans: outstanding amount). */
    val currentValue: Double = 0.0,
    val note: String = "",
    /** Bank, broker, fund house, lender… */
    val institution: String? = null,
    /** FD / folio / loan account number. */
    val reference: String? = null,
    /** Interest rate, % a year. */
    val rate: Double? = null,
    /** Dates are stored as yyyy-MM-dd. */
    val startDate: String? = null,
    val maturityDate: String? = null,
    val maturityValue: Double? = null,
    /** Shares, fund units, grams, coins or square feet, depending on the kind. */
    val units: Double? = null,
    /** SIP, instalment, contribution or EMI per month. */
    val monthly: Double? = null,
    /** "Low", "Medium" or "High". */
    val risk: String? = null,
)

/** amount > 0: they owe me. amount < 0: I owe them. */
@Entity(tableName = "people")
data class Person(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val amount: Double,
)

@Entity(tableName = "networth_points")
data class NwPoint(@PrimaryKey val day: String, val value: Double)

/** Remembers the category the user picked for a merchant, so the next alert is filed the same way. */
/**
 * What the user chose last time for alerts about one payee, applied to the next alert from that payee.
 * [merchant] is the payee as read from the alert (lower case), so it still matches after the user has
 * renamed it. A key starting with "src:" holds only [accountId]: the account to use for alerts from that
 * issuer (a PhonePe wallet, say) that name no account digits.
 */
@Entity(tableName = "merchant_rules")
data class MerchantRule(
    @PrimaryKey val merchant: String,
    val category: String,
    /** What to show under "Paid to" / "From" instead of the name in the alert. */
    val rename: String? = null,
    /** The account for alerts that do not say which one. */
    val accountId: Long? = null,
    val tags: String? = null,
)


/** A bank alert that looked like a money movement but could not be read, kept so the user can add it by hand. */
@Entity(tableName = "missed_alerts")
data class MissedAlert(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sender: String? = null,
    val body: String,
    val timestamp: Long,
    val source: Source,
    /** Dealt with (added by hand or dismissed); kept so a re-scan does not bring it back. */
    val dismissed: Boolean = false,
)

/** A transaction that repeats on the same day every month (rent, a SIP, a subscription, a salary). */
@Entity(tableName = "recurring")
data class Recurring(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val amount: Double,
    val type: TxnType,
    val accountId: Long? = null,
    val toAccountId: Long? = null,
    val category: String,
    val note: String = "",
    val dayOfMonth: Int,
    /** The last date (yyyy-MM-dd) or month (yyyy-MM) a transaction was created for. */
    val lastPosted: String? = null,
    val personId: Long? = null,
    val holdingId: Long? = null,
    val cadence: Cadence = Cadence.MONTHLY,
    val paused: Boolean = false,
)

/** A single named preference kept with the data so it is backed up with it (net worth goal, overall budget). */
@Entity(tableName = "settings")
data class Setting(@PrimaryKey val name: String, val value: String)
