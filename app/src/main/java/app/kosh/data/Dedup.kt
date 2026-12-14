package app.kosh.data

import app.kosh.capture.ParsedAlert
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs

/**
 * Decides whether a freshly parsed bank alert is a payment the app already knows about.
 *
 * One payment commonly reaches the phone several times: as an SMS, as a notification from the bank's
 * own app, as a notification for the bank's e-mail, and sometimes as the same notification re-posted.
 * It may also have been typed in by hand or imported before the alert arrived.
 */
object Dedup {
    sealed interface Result {
        /** Already recorded; drop the alert. */
        data object Duplicate : Result
        /** The same payment as [into], seen through another channel: attach the alert to it instead of adding a transaction. */
        data class Absorb(val into: Txn, val asSecondAlert: Boolean) : Result
        data object New : Result
    }

    private const val MINUTE = 60_000L
    const val SAME_TEXT_WINDOW = 10 * MINUTE
    const val CROSS_CHANNEL_WINDOW = 30 * MINUTE
    /**
     * A bank's e-mail alert can arrive hours after its SMS. When both name the same account and came
     * through different channels (SMS and a notification), they are matched this far apart.
     */
    const val LATE_ALERT_WINDOW = 12 * 60 * MINUTE

    private fun norm(s: String?): String? = s?.lowercase()?.replace(Regex("\\s+"), " ")?.trim()

    /** True when two alert texts are identical, or one wraps the other (e.g. a notification prepending the sender title or expanding a preview). */
    private fun sameOrWrapped(a: String?, b: String?): Boolean {
        if (a == null || b == null) return false
        if (a == b) return true
        val minLen = minOf(a.length, b.length)
        return minLen >= 25 && (a.contains(b) || b.contains(a))
    }

    /**
     * True when an incoming alert matches a captured transaction (or unread alert) that the user
     * already discarded/dismissed, so SMS catch-up scans and re-posted notifications never bring it back.
     */
    fun matchesDiscarded(raw: String, ts: Long, refNo: String?, discarded: List<MissedAlert>): Boolean {
        if (discarded.isEmpty()) return false
        val text = norm(raw)
        val refTag = refNo?.let { "discarded:$it" }
        return discarded.any { m ->
            if (!m.dismissed) return@any false
            if (refTag != null && m.sender == refTag) return@any true
            sameOrWrapped(norm(m.body), text) &&
                (m.timestamp == ts || m.source == Source.NOTIFICATION || abs(m.timestamp - ts) <= 24 * 60 * MINUTE)
        }
    }

    /** Heuristic for bank e-mail alert notifications (e.g. HDFC InstaAlerts), which can lag behind SMS/message alerts by hours. */
    private fun looksLikeEmailAlert(s: String?): Boolean {
        val t = norm(s) ?: return false
        return "instaalerts" in t || "you have done a upi txn" in t || "dear customer," in t ||
            "dear cardmember" in t || "greetings from" in t || "email alert" in t
    }

    /**
     * @param accountId the existing account the alert points at, if any
     * @param sameAmount transactions of the same amount within about a day and a half of [ts]
     * @param refSeen whether the alert's bank reference number is already on a transaction
     */
    fun check(
        p: ParsedAlert, ts: Long, source: Source, raw: String, accountId: Long?,
        sameAmount: List<Txn>, refSeen: Boolean, zone: ZoneId = ZoneId.systemDefault(),
        /** Every transaction within about a day and a half, whatever its amount. */
        around: List<Txn> = sameAmount,
    ): Result {
        if (refSeen) return Result.Duplicate

        // 0. The card issuer confirming a bill payment that is already recorded as a transfer onto this card
        //    (entered by hand, or joined up earlier). The amounts can differ by a few rupees when the payment
        //    went through an app that rounds or adds cashback.
        if (p.cardPayment && accountId != null) {
            val paid = around.filter { t ->
                t.type == TxnType.TRANSFER && t.toAccountId == accountId && t.accountId != null &&
                    abs(t.amount - p.amount) <= cardTolerance(p.amount) && abs(t.timestamp - ts) <= 24 * 60 * MINUTE
            }.minByOrNull { abs(it.timestamp - ts) }
            if (paid != null) return if (paid.altText == null) Result.Absorb(paid, asSecondAlert = true) else Result.Duplicate
        }

        // 1. The very same text again: an inbox re-scan, a notification that was re-posted/expanded, or an SMS
        //    repeated as a messaging-app notification with the sender prepended.
        val text = norm(raw)
        if (sameAmount.any { t ->
                (sameOrWrapped(norm(t.rawText), text) || sameOrWrapped(norm(t.altText), text)) &&
                    (abs(t.timestamp - ts) <= SAME_TEXT_WINDOW || p.refNo != null)
            }) return Result.Duplicate

        fun directionFits(t: Txn) = !(p.type == TxnType.EXPENSE && t.type == TxnType.INCOME) &&
            !(p.type == TxnType.INCOME && t.type == TxnType.EXPENSE)
        fun accountFits(t: Txn) = accountId == null || (t.accountId == null && t.toAccountId == null) ||
            t.accountId == accountId || t.toAccountId == accountId
        // Two alerts that each quote a reference number, and the numbers differ, are two payments.
        fun refFits(t: Txn) = p.refNo == null || t.refNo == null || t.refNo == p.refNo

        // 2. Another channel reporting the same payment: SMS + app notification, SMS + e-mail notification, or
        //    message notification + e-mail notification. Usually minutes apart; an e-mail can lag by hours, so
        //    different channels for the same account may be further apart. Each transaction takes one such second
        //    alert, and the closest in time is chosen, so two real payments of the same amount stay two.
        fun sameAccount(t: Txn) = accountId != null && (t.accountId == accountId || t.toAccountId == accountId)
        val rawIsEmail = looksLikeEmailAlert(raw)
        fun differentChannel(t: Txn) = t.source != source || (rawIsEmail != looksLikeEmailAlert(t.rawText))
        fun window(t: Txn) = if (sameAccount(t) && differentChannel(t)) LATE_ALERT_WINDOW else CROSS_CHANNEL_WINDOW
        val captured = sameAmount.filter { t ->
            (t.source == Source.SMS || t.source == Source.NOTIFICATION) &&
                !(t.source == Source.SMS && source == Source.SMS) &&
                t.altText == null && abs(t.timestamp - ts) <= window(t) &&
                directionFits(t) && accountFits(t) && refFits(t)
        }.minByOrNull { abs(it.timestamp - ts) }
        if (captured != null) return Result.Absorb(captured, asSecondAlert = true)

        // 3. Entered by hand, imported, or auto-posted by a Recurring rule, and not yet matched to any alert.
        //    Recurring entries match within ±3 days so weekend/holiday debit shifts don't create duplicates.
        val day = Instant.ofEpochMilli(ts).atZone(zone).toLocalDate()
        val recurringWindow = 3 * 24 * 60 * MINUTE
        val entered = sameAmount.filter { t ->
            val timeFits = if (t.recurringId != null) abs(t.timestamp - ts) <= recurringWindow
            else Instant.ofEpochMilli(t.timestamp).atZone(zone).toLocalDate() == day
            (t.source == Source.MANUAL || t.source == Source.IMPORT) && t.rawText == null &&
                timeFits && directionFits(t) && accountFits(t)
        }.minByOrNull { abs(it.timestamp - ts) }
        if (entered != null) return Result.Absorb(entered, asSecondAlert = false)

        return Result.New
    }

    /**
     * Pairs the two auto-captured alerts of a credit-card bill payment (bank debit to CRED/card + card issuer's
     * "payment received" alert) into a single Bank → Card transfer, regardless of arrival order.
     */
    fun cardBillPair(p: ParsedAlert, ts: Long, accountId: Long?, around: List<Txn>): Txn? {
        if (accountId == null || (!p.cardPayment && !p.paysCard)) return null
        val window = 48 * 60 * MINUTE
        return around.filter { t ->
            t.type == TxnType.TRANSFER && t.category == Special.CARD_PAYMENT &&
                (t.source == Source.SMS || t.source == Source.NOTIFICATION) && t.altText == null &&
                abs(t.amount - p.amount) <= cardTolerance(p.amount) && abs(t.timestamp - ts) <= window &&
                if (p.cardPayment) t.accountId != null && t.toAccountId == null && t.accountId != accountId
                else t.accountId == null && t.toAccountId != null && t.toAccountId != accountId
        }.minByOrNull { abs(it.timestamp - ts) }
    }

    /** How far apart a card payment's two alerts may be in amount and still be the same payment. */
    fun cardTolerance(amount: Double): Double = maxOf(10.0, amount * 0.01)

    /**
     * Money moved between two of the user's own accounts produces two alerts: a debit from one bank and a
     * credit from the other. Given the second one, this finds the transaction made from the first, so the
     * pair can become a single transfer instead of spending plus income (or, when both quote the same UPI
     * reference, instead of the second being thrown away as a duplicate).
     *
     * @param sameRef transactions carrying the same bank reference number as the alert
     */
    fun otherLeg(p: ParsedAlert, ts: Long, accountId: Long?, sameRef: List<Txn>, sameAmount: List<Txn>): Txn? {
        if (accountId == null || p.type == TxnType.TRANSFER || p.cardPayment || p.paysCard || p.isCreditCard) return null
        fun fits(t: Txn) = t.type != TxnType.TRANSFER && t.type != p.type && t.accountId != null && t.accountId != accountId &&
            abs(t.amount - p.amount) < 0.005 && (t.source == Source.SMS || t.source == Source.NOTIFICATION) && t.altText == null
        return sameRef.firstOrNull(::fits)
            ?: sameAmount.filter { fits(it) && abs(it.timestamp - ts) <= SAME_TEXT_WINDOW }.minByOrNull { abs(it.timestamp - ts) }
    }

    /**
     * Captured alerts that a hand-made [entry] makes redundant: the one of the same amount (see
     * [capturedTwin]), and, for a payment onto a credit card, the issuer's own "payment received" alert
     * for that card, which may differ by a few rupees.
     */
    fun capturedTwins(entry: Txn, around: List<Txn>, zone: ZoneId = ZoneId.systemDefault()): List<Txn> {
        val first = capturedTwin(entry, around.filter { abs(it.amount - entry.amount) < 0.01 }, zone)
        val cardSide = if (entry.type != TxnType.TRANSFER || entry.toAccountId == null) null else around.filter { c ->
            c.id != entry.id && c.id != first?.id && (c.source == Source.SMS || c.source == Source.NOTIFICATION) &&
                c.type == TxnType.TRANSFER && c.accountId == null && c.toAccountId == entry.toAccountId &&
                abs(c.amount - entry.amount) <= cardTolerance(entry.amount) && abs(c.timestamp - entry.timestamp) <= 24 * 60 * MINUTE
        }.minByOrNull { abs(it.timestamp - entry.timestamp) }
        return listOfNotNull(first, cardSide)
    }

    /**
     * The other way round from [check]: the bank alert arrived first and was captured, and now the user is
     * entering the same payment by hand (recording a card bill payment, say). Returns the captured
     * transaction that [entry] duplicates, if there is one: same amount, same day, a compatible direction,
     * and not pointing at a different account.
     */
    fun capturedTwin(entry: Txn, sameAmount: List<Txn>, zone: ZoneId = ZoneId.systemDefault()): Txn? {
        fun day(t: Txn) = Instant.ofEpochMilli(t.timestamp).atZone(zone).toLocalDate()
        val mine = setOfNotNull(entry.accountId, entry.toAccountId)
        return sameAmount.filter { c ->
            c.id != entry.id && (c.source == Source.SMS || c.source == Source.NOTIFICATION) &&
                abs(c.amount - entry.amount) < 0.01 && day(c) == day(entry) &&
                !(entry.type == TxnType.EXPENSE && c.type == TxnType.INCOME) && !(entry.type == TxnType.INCOME && c.type == TxnType.EXPENSE) &&
                // Money leaving an account cannot be the alert for money arriving in that same account.
                !(entry.type == TxnType.TRANSFER && c.type == TxnType.INCOME && c.accountId == entry.accountId) &&
                setOfNotNull(c.accountId, c.toAccountId).let { theirs -> theirs.isEmpty() || mine.isEmpty() || theirs.any { it in mine } }
        }.minByOrNull { abs(it.timestamp - entry.timestamp) }
    }

    /**
     * Other captured alerts that may be this same payment reported again but were not joined automatically
     * (arrived too far apart, or the account was not known): same amount and direction, within [days] days,
     * neither already carrying a second alert, and not pointing at two different accounts. Closest first.
     */
    fun repeats(t: Txn, all: List<Txn>, days: Int = 3): List<Txn> {
        val span = days * 24 * 60 * MINUTE
        fun captured(x: Txn) = (x.source == Source.SMS || x.source == Source.NOTIFICATION) && x.rawText != null
        if (!captured(t) || t.altText != null) return emptyList()
        val mine = setOfNotNull(t.accountId, t.toAccountId)
        return all.filter { o ->
            o.id != t.id && captured(o) && o.altText == null && o.type == t.type &&
                abs(o.amount - t.amount) < 0.01 && abs(o.timestamp - t.timestamp) <= span &&
                (t.refNo == null || o.refNo == null || t.refNo == o.refNo) &&
                setOfNotNull(o.accountId, o.toAccountId).let { theirs -> theirs.isEmpty() || mine.isEmpty() || theirs.any { it in mine } }
        }.sortedBy { abs(it.timestamp - t.timestamp) }.take(3)
    }

    /**
     * Entries typed in or imported that could be the same payment as the captured alert [t] but were not
     * matched automatically (a different day, most often): same amount, within [days] days, not yet tied
     * to any alert. Closest in time first.
     */
    fun candidates(t: Txn, all: List<Txn>, days: Int = 5): List<Txn> {
        val span = days * 24 * 60 * MINUTE
        return all.filter { o ->
            o.id != t.id && (o.source == Source.MANUAL || o.source == Source.IMPORT) && o.rawText == null &&
                abs(o.amount - t.amount) < 0.01 && abs(o.timestamp - t.timestamp) <= span &&
                !(t.type == TxnType.EXPENSE && o.type == TxnType.INCOME) && !(t.type == TxnType.INCOME && o.type == TxnType.EXPENSE)
        }.sortedBy { abs(it.timestamp - t.timestamp) }.take(3)
    }
}
