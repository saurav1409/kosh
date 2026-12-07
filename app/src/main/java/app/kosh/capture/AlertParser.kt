package app.kosh.capture

import app.kosh.data.CurrencySpec
import app.kosh.data.TxnType
import java.util.Locale

data class ParsedAlert(
    val amount: Double,
    val type: TxnType,
    val merchant: String,
    val last4: String?,
    val isCreditCard: Boolean,
    val bank: String?,
    val refNo: String?,
    /** Available balance quoted in the alert, if any (never a credit-card limit). */
    val balance: Double?,
    /** A payment received towards a credit-card bill: a transfer, not income. */
    val cardPayment: Boolean,
    /** Money leaving a bank account to pay a credit-card bill (to CRED, American Express…): a transfer, not spending. */
    val paysCard: Boolean = false,
    /** ISO currency code detected from the alert (defaults to "INR"). */
    val currency: String = "INR",
)

/**
 * Turns a bank alert (SMS text, or the text of an e-mail / app notification) into a transaction.
 * Pure Kotlin on purpose so it can be unit-tested on the JVM. Returns null for anything that is
 * not a completed money movement: OTPs, payment requests, due-date reminders, failures, promos.
 */
object AlertParser {
    private val I = RegexOption.IGNORE_CASE
    private const val NUM = """([0-9][0-9,]*(?:\.\d{1,2})?)"""

    private val AMOUNT = Regex("""(?<![A-Za-z])(rs\.?|inr|₹|us\$|usd|\$)\s*$NUM""", I)
    private val AMOUNT_BARE = Regex("""(?:debited|credited)\s+(?:by|with|for)\s+$NUM""", I)
    private val BALANCE = Regex(
        """\bbal(?:ance)?\.?\s*(?:is|:|-)?\s*(?:rs\.?|inr|₹|us\$|usd|\$)?\s*$NUM""", I
    )
    private val ACCOUNT = Regex(
        """\b(a/c|acct|account|ac|card|cc)(?![a-wyz])\.?\s*(?:(?:no\.?|number)\s*)?(?:ending(?:\s+(?:with|in))?\s*)?[:\-]?\s*[x*.#]*\s*(\d{3,})""", I
    )
    /** Masked digits straight after "credited to" / "debited from", with no "a/c" word: "credited to XXXX3954". */
    private val OWN_MASKED = Regex(
        """\b(?:credited|debited|deposited|withdrawn)\s+(?:to|from|in|into)\s+(?:your\s+)?[x*#]{2,}\s*(\d{3,})""", I
    )
    /** Words that mark the account named after them as the other party's, not the user's. */
    private val OTHER_PARTY = Regex("""\b(sender|senders|sender's|remitter|beneficiary|payee|receiver|counterparty)\W*$""", I)
    private val REF = Regex(
        """(?:ref(?:erence)?(?:\s*(?:no\.?|number))?(?:\s+is)?|refno|utr|rrn|txn\s*id|upi)[\s.:#\-]*(\d{8,})""", I
    )
    private val DEBIT = Regex("""\b(debited|spent|paid|withdrawn|sent|purchase|deducted|txn of|txn amt|transaction of|dr)\b""", I)
    private val CREDIT = Regex("""\b(credited|received|deposited|refund(?:ed)?|reversed|cr)\b""", I)
    private val STRONG = Regex("""\b(debited|credited|spent|withdrawn)\b""", I)
    private val OTP = Regex("""\b(otp|one[\s-]time password|verification code)\b""", I)
    private val CARD_PAYMENT = Regex("""payment.{0,60}\b(received|credited)\b|received.{0,40}\bpayment\b|received towards""", I)

    private val NOT_A_TXN = listOf(
        "will be debited", "will be deducted", "will be credited", "to be debited", "due on", "due by",
        "is due", "min due", "minimum due", "total due", "amount due", "has requested", "collect request",
        "payment request", "requested money", "reminder", "bill generated", "statement is ready",
        "failed", "declined", "unsuccessful", "could not be", "not processed",
        // Notices about an account that move no money: yesterday's balance, a hold, a changed limit, a debit planned for later.
        "as on yesterday", "kept as hold", "limit modified", "is scheduled",
        "available balance in your account", "account update for your",
    )
    private val PROMO = listOf(
        "pre-approved", "preapproved", "pre approved", "eligible", "apply now", "t&c", "limited period", "offer",
    )

    private const val STOP = """on|ref|refno|upi|avl|bal|via|using|from|txn|not you|if not|at|for|towards|thru|through|info|w\.e\.f"""
    private val TO_PARTY = Regex("""\b(?:at|to|towards)\s+((?:[^.,;\n]|(?-i:\.(?=[a-z]))){2,40}?)(?=\s+(?:$STOP)\b|\s*(?:[,;\n(]|(?-i:\.(?![a-z])))|\s*$)""", I)
    private val FROM_PARTY = Regex("""\b(?:from|by)\s+((?:[^.,;\n]|(?-i:\.(?=[a-z]))){2,40}?)(?=\s+(?:$STOP|to)\b|\s*(?:[,;\n(]|(?-i:\.(?![a-z])))|\s*$)""", I)
    private val INFO = Regex("""\binfo[:\s\-]+([^.,;\n]{2,40})""", I)
    private val BAD_PARTY = Regex("""^(your|e-?commerce|top-?up|.*https?:|.*\bclick\b|a/c|ac\b|acct|account|card|rs\b|inr|the\b|be\b|vpa$|upi$|\d+$|bank\b|you\b|(?:neft|imps|rtgs|ach|nach|upi|transfer|cash|cheque|chq|clg)\b)""", I)

    private val BANKS = listOf(
        "HDFC" to "HDFC", "SBI" to "SBI", "ICICI" to "ICICI", "AXIS" to "Axis", "KOTAK" to "Kotak",
        "PNB" to "PNB", "BOB" to "Bank of Baroda", "BARODA" to "Bank of Baroda", "CANARA" to "Canara",
        "CANBNK" to "Canara", "UNION" to "Union Bank", "IDFC" to "IDFC First", "YESB" to "Yes Bank", "YES BANK" to "Yes Bank",
        "INDUS" to "IndusInd", "FEDERAL" to "Federal", "FEDBNK" to "Federal", "IDBI" to "IDBI",
        "AUBANK" to "AU Bank", "RBL" to "RBL", "PAYTM" to "Paytm", "AMEX" to "Amex", "SCB" to "StanChart",
        "CITI" to "Citi", "HSBC" to "HSBC", "ONECARD" to "OneCard", "IOB" to "IOB", "UCO" to "UCO",
        "BOI" to "Bank of India", "CENTBK" to "Central Bank", "DBS" to "DBS", "JUPITER" to "Jupiter", "PHONEPE" to "PhonePe", "PHONPE" to "PhonePe",
        "CHASE" to "Chase", "BOFA" to "Bank of America", "BANK OF AMERICA" to "Bank of America",
        "WELLS FARGO" to "Wells Fargo", "CAPITAL ONE" to "Capital One", "DISCOVER" to "Discover",
        "REVOLUT" to "Revolut", "WISE" to "Wise", "MONZO" to "Monzo", "BARCLAYS" to "Barclays",
        "VENMO" to "Venmo", "ZELLE" to "Zelle", "PAYPAL" to "PayPal", "APPLE CARD" to "Apple Card",
        "EMIRATES NBD" to "Emirates NBD", "ADCB" to "ADCB", "SCHWAB" to "Schwab",
    )

    private fun amountRegex(extraCurrencies: List<CurrencySpec>): Regex {
        val extras = extraCurrencies.filter { it.custom }
        if (extras.isEmpty()) return AMOUNT
        val tokens = buildList {
            add("rs\\.?")
            add("inr")
            add("₹")
            add("us\\$")
            add("usd")
            add("\\$")
            extras.forEach { c ->
                add(Regex.escape(c.code))
                if (c.symbol.isNotBlank() && !c.symbol.equals(c.code, ignoreCase = true)) {
                    add(Regex.escape(c.symbol))
                }
            }
        }.sortedByDescending { it.length }.joinToString("|")
        return Regex("""(?<![A-Za-z])($tokens)\s*$NUM""", I)
    }

    private fun balanceRegex(extraCurrencies: List<CurrencySpec>): Regex {
        val extras = extraCurrencies.filter { it.custom }
        if (extras.isEmpty()) return BALANCE
        val tokens = buildList {
            add("rs\\.?"); add("inr"); add("₹"); add("us\\$"); add("usd"); add("\\$")
            extras.forEach { c ->
                add(Regex.escape(c.code))
                if (c.symbol.isNotBlank()) add(Regex.escape(c.symbol))
            }
        }.sortedByDescending { it.length }.joinToString("|")
        return Regex("""\bbal(?:ance)?\.?\s*(?:is|:|-)?\s*(?:$tokens)?\s*$NUM""", I)
    }

    private fun currencyFromPrefix(prefix: String, extraCurrencies: List<CurrencySpec>): String {
        val p = prefix.trim().lowercase(Locale.ENGLISH)
        return when {
            p == "₹" || p == "inr" || p == "rs" || p == "rs." -> CurrencySpec.INR.code
            p == "$" || p == "us$" || p == "usd" -> CurrencySpec.USD.code
            else -> extraCurrencies.firstOrNull {
                it.code.equals(p, ignoreCase = true) || it.symbol.equals(p, ignoreCase = true)
            }?.code ?: CurrencySpec.INR.code
        }
    }

    /** Detects the most likely currency workspace for an alert body (used for missed alerts). */
    fun detectCurrency(body: String, extraCurrencies: List<CurrencySpec> = emptyList()): String {
        val m = amountRegex(extraCurrencies).find(body) ?: return CurrencySpec.INR.code
        return currencyFromPrefix(m.groupValues[1], extraCurrencies)
    }

    /** Bank alerts come from alphanumeric sender IDs (e.g. "VM-HDFCBK"), never from phone numbers. */
    fun isAlertSender(sender: String?): Boolean =
        sender != null && sender.count { it.isLetter() } >= 3

    fun parse(sender: String?, body: String, extraCurrencies: List<CurrencySpec> = emptyList()): ParsedAlert? {
        val text = body.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
        val lower = text.lowercase()
        val strong = STRONG.containsMatchIn(text)

        if (OTP.containsMatchIn(text) && !strong) return null
        if (NOT_A_TXN.any { it in lower }) return null
        if (!strong && PROMO.any { it in lower }) return null

        val balRe = balanceRegex(extraCurrencies)
        val amtRe = amountRegex(extraCurrencies)
        val balanceMatch = balRe.find(text)
        val prefixedMatch = amtRe.findAll(text).firstOrNull { m ->
            balanceMatch == null || m.range.first !in balanceMatch.range
        }
        val bareMatch = if (prefixedMatch == null) AMOUNT_BARE.find(text) else null
        val (amountStr, currency) = when {
            prefixedMatch != null -> prefixedMatch.groupValues[2] to currencyFromPrefix(prefixedMatch.groupValues[1], extraCurrencies)
            bareMatch != null -> bareMatch.groupValues[1] to CurrencySpec.INR.code
            else -> return null
        }
        val amount = amountStr.replace(",", "").toDoubleOrNull() ?: return null
        if (amount <= 0.0) return null

        val bank = bankOf(sender) ?: bankOf(text)
        val from = sender?.uppercase().orEmpty()
        // Some issuers only issue cards, and card alerts come from their own sender IDs.
        val isCreditCard = "credit card" in lower || Regex("""\bcc\b""").containsMatchIn(lower) ||
            bank == "Amex" || bank == "OneCard" || "CRD" in from || "CARD" in from
        val cardPayment = isCreditCard && CARD_PAYMENT.containsMatchIn(text)

        val debitAt = DEBIT.find(text)?.range?.first
        val creditAt = CREDIT.find(text)?.range?.first
        val type = when {
            cardPayment -> TxnType.TRANSFER
            debitAt == null && creditAt == null -> return null
            creditAt == null -> TxnType.EXPENSE
            debitAt == null -> TxnType.INCOME
            debitAt < creditAt -> TxnType.EXPENSE
            else -> TxnType.INCOME
        }

        // The user's own account: one named right after "credited to" / "debited from", else the first one
        // mentioned that is not the sender's or beneficiary's ("Sender A/c XXXX9438").
        val last4 = (
            OWN_MASKED.find(text)?.groupValues?.get(1)
                ?: ACCOUNT.findAll(text).firstOrNull { m ->
                    !OTHER_PARTY.containsMatchIn(text.substring(maxOf(0, m.range.first - 25), m.range.first))
                }?.groupValues?.get(2)
            )?.takeLast(4)
        val refNo = REF.find(text)?.groupValues?.get(1)
        val balance = if (isCreditCard) null
        else balanceMatch?.groupValues?.get(1)?.replace(",", "")?.toDoubleOrNull()

        val merchant = when {
            cardPayment -> "Card bill payment"
            else -> party(text, type) ?: bank ?: "Unknown"
        }
        val paysCard = type == TxnType.EXPENSE && !isCreditCard && CARD_BILL.matches(merchant)
        return ParsedAlert(amount, type, merchant, last4, isCreditCard, bank, refNo, balance, cardPayment, paysCard, currency)
    }

    /**
     * True for a message that seems to report money moving but that [parse] could not turn into a
     * transaction: it names an amount and an account or card, or says debited/credited without an
     * amount that could be found. Messages [parse] rejects on purpose (OTPs, reminders, requests,
     * failures, promotions) are not "missed".
     */
    fun looksMissed(sender: String?, body: String, extraCurrencies: List<CurrencySpec> = emptyList()): Boolean {
        val text = body.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
        val lower = text.lowercase()
        val strong = STRONG.containsMatchIn(text)
        if (OTP.containsMatchIn(text) || NOT_A_TXN.any { it in lower } || PROMO.any { it in lower }) return false
        if (parse(sender, body, extraCurrencies) != null) return false
        val hasAmount = amountRegex(extraCurrencies).containsMatchIn(text) || AMOUNT_BARE.containsMatchIn(text)
        return (strong && !hasAmount) || (hasAmount && ACCOUNT.containsMatchIn(text))
    }

    /** The first amount mentioned, for pre-filling a transaction the user adds from an unread alert. */
    fun firstAmount(body: String, extraCurrencies: List<CurrencySpec> = emptyList()): Double? {
        val m = amountRegex(extraCurrencies).find(body)
        if (m != null) return m.groupValues[2].replace(",", "").toDoubleOrNull()
        return AMOUNT_BARE.find(body)?.groupValues?.get(1)?.replace(",", "")?.toDoubleOrNull()
    }

    /** Whether the text names a bank or card issuer the app knows. */
    fun mentionsBank(text: String?): Boolean = bankOf(text) != null

    private fun bankOf(s: String?): String? {
        val up = s?.uppercase() ?: return null
        return BANKS.firstOrNull { (key, _) -> Regex("""(?<![A-Z])$key""").containsMatchIn(up) }?.second
    }

    private val TO_VPA = Regex("""\b(?:at|to|towards)\s+(?:vpa\s+|upi id\s+)?([\w.\-]{2,})@[a-z]{2,}""", I)
    private val FROM_VPA = Regex("""\b(?:from|by)\s+(?:vpa\s+|upi id\s+)?([\w.\-]{2,})@[a-z]{2,}""", I)

    /** "paid Rs.20 via PhonePe wallet for Ajit rajput": wallets name the payee after "for", not "to". */
    private val PAID_FOR = Regex("""\bpaid\s+(?:rs\.?|inr|₹)\s*[0-9][0-9,]*(?:\.\d{1,2})?\s+(?:via\s+[^.,;\n]{1,40}?\s+)?(?:for|to)\s+([^.,;\n]{2,40}?)(?=\s*[.,;\n]|\s+(?:$STOP)\b|\s*$)""", I)
    private val MASKED_VPA = Regex("""\b(?:from|by)\s+(?:vpa\s+|upi id\s+)?[*x]+(\d{2,})@[a-z]{2,}""", I)
    private val MANDATE = Regex("""autopay|mandate""", I)
    private val FOR_PARTY = Regex("""\bfor\s+((?:[^.,;\n]|(?-i:\.(?=[a-z]))){2,40}?)(?=\s+(?:$STOP)\b|\s*(?:[,;\n(]|(?-i:\.(?![a-z])))|\s*$)""", I)
    private val WEB_ADDRESS = Regex("""[a-z0-9-]+(\.[a-z0-9-]+)+""")
    /** Payees that are a credit-card bill being paid rather than something bought. */
    private val CARD_BILL = Regex("""cred(\s+club)?|american exp(ress)?|amex|sbi card.*|.*credit card.*|.*card bill.*""", I)

    private fun party(text: String, type: TxnType): String? {
        // UPI IDs contain dots, so they are matched whole before the general "to <name>" patterns.
        // Banks hide most of the payer's UPI ID ("from VPA *9894@ybl"); the visible digits still tell payers apart.
        if (type == TxnType.INCOME) MASKED_VPA.find(text)?.let { return "UPI ••" + it.groupValues[1] }
        (if (type == TxnType.INCOME) FROM_VPA else TO_VPA).find(text)?.let { return tidy(it.groupValues[1]) }
        if (type == TxnType.EXPENSE) PAID_FOR.find(text)?.let { m ->
            val s = m.groupValues[1].trim()
            if (s.length >= 2 && !BAD_PARTY.containsMatchIn(s)) return tidy(s)
        }
        val patterns = when {
            type == TxnType.INCOME -> listOf(FROM_PARTY, INFO)
            // "AutoPay Success! For NETFLIX": only mandate messages name the merchant after "for".
            MANDATE.containsMatchIn(text) -> listOf(TO_PARTY, FOR_PARTY, INFO)
            else -> listOf(TO_PARTY, INFO)
        }
        for (p in patterns) for (m in p.findAll(text)) {
            var s = m.groupValues[1].trim().trim('-', ':', '*', ' ')
            s = s.replace(Regex("""^(vpa|upi id|upi|m/s)[\s:\-]+""", I), "").trim()
            if (s.contains('@')) s = s.substringBefore('@')
            // A message laid out on separate lines can run the date into the name ("PHONEPE 12/11/26").
            s = s.replace(Regex("""\s+\d{1,2}[/-]\d{1,2}[/-]\d{2,4}.*$"""), "").trim()
            if (s.length < 2 || BAD_PARTY.containsMatchIn(s)) continue
            if (WEB_ADDRESS.matches(s)) return s
            return tidy(s)
        }
        return null
    }

    private fun tidy(s: String): String {
        val cleaned = s.replace(Regex("""[._]+"""), " ").replace(Regex("\\s+"), " ").trim()
        // Mixed case is already a proper name; ALL CAPS and all-lowercase (UPI IDs) get title-cased.
        return if (cleaned.any { it.isLowerCase() } && cleaned.any { it.isUpperCase() }) cleaned
        else cleaned.lowercase().split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
    }
}
