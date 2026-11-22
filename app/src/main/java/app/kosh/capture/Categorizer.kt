package app.kosh.capture

import app.kosh.data.Special
import app.kosh.data.TxnType

/** Keyword-based first guess at a category. The user's own corrections (merchant rules) win over this. */
object Categorizer {
    private val EXPENSE = listOf(
        "Food & Dining" to listOf("swiggy", "zomato", "restaurant", "cafe", "coffee", "starbucks", "domino", "pizza", "mcdonald", "kfc", "burger", "biryani", "eatery", "dhaba", "bakery", "chai", "tea", "eatclub", "food"),
        "Groceries" to listOf("blinkit", "zepto", "bigbasket", "instamart", "dmart", "grofers", "grocery", "kirana", "supermarket", "reliance fresh", "more retail", "jiomart", "milk", "dairy", "licious"),
        "Fuel" to listOf("petrol", "fuel", "hpcl", "bpcl", "iocl", "indian oil", "bharat petroleum", "hindustan petroleum", "shell", "filling station"),
        "Transport" to listOf("uber", "ola", "rapido", "metro", "irctc", "redbus", "fastag", "toll", "parking", "namma yatri", "blusmart", "auto"),
        "Travel" to listOf("makemytrip", "goibibo", "indigo", "air india", "vistara", "akasa", "spicejet", "cleartrip", "yatra", "airbnb", "oyo", "hotel", "booking.com", "ixigo"),
        "Shopping" to listOf("amazon", "flipkart", "myntra", "ajio", "meesho", "nykaa", "croma", "decathlon", "ikea", "tata cliq", "lifestyle", "westside", "zara", "h&m", "mall", "retail"),
        "Bills & Utilities" to listOf("electricity", "bescom", "tneb", "msedcl", "adani", "tata power", "airtel", "jio", "vodafone", " vi ", "bsnl", "broadband", "recharge", "dth", "tatasky", "tata play", "gas", "water bill", "billdesk", "bbps", "postpaid", "act fibernet"),
        "Entertainment" to listOf("netflix", "spotify", "hotstar", "prime video", "bookmyshow", "pvr", "inox", "youtube", "sonyliv", "zee5", "playstation", "steam", "gaming"),
        "Health" to listOf("pharmacy", "pharma", "apollo", "medplus", "1mg", "netmeds", "pharmeasy", "hospital", "clinic", "diagnostic", "lab", "doctor", "practo", "cult", "gym", "medical"),
        "Rent & Home" to listOf("rent", "nobroker", "maintenance", "society", "housing", "urban company", "urbanclap"),
        "Education" to listOf("school", "college", "university", "tuition", "udemy", "coursera", "byju", "unacademy", "fees"),
        "Investments" to listOf("zerodha", "groww", "upstox", "kuvera", "coin", "mutual fund", " sip", "nps", "ppf", "indmoney", "smallcase", "angel one", "bse", "nse", "clearing corp"),
        "EMI & Loans" to listOf("emi", "loan", "bajaj fin", "nach", "ecs", "ach debit", "lic", "insurance", "premium"),
        "Cash" to listOf("atm", "cash withdrawal", "withdrawn", "cwdr"),
    )
    private val INCOME = listOf(
        "Salary" to listOf("salary", "payroll", "sal credit"),
        "Interest" to listOf("interest", "int.pd", "int pd", "dividend"),
        "Refund" to listOf("refund", "reversal", "reversed", "cashback"),
    )

    /**
     * Short keywords ("lab", "ola", "gas") must be whole words, or they turn up inside unrelated ones
     * ("available", "Chawla"). In the message text every keyword must be a whole word, because the text is
     * full of boilerplate ("AutoPay", "applicable", "click"). Longer keywords may be part of a merchant
     * name ("chai" in "Chaipoint").
     */
    private fun hit(key: String, hay: String, wholeWord: Boolean): Boolean {
        val k = key.trim()
        return if (wholeWord || k.length <= 3) Regex("\\b" + Regex.escape(k) + "\\b").containsMatchIn(hay) else k in hay
    }

    fun guess(merchant: String, text: String, type: TxnType): String {
        val table = if (type == TxnType.INCOME) INCOME else EXPENSE
        // The merchant name is the strongest signal; fall back to the whole message.
        val m = merchant.lowercase()
        table.firstOrNull { (_, keys) -> keys.any { hit(it, m, wholeWord = false) } }?.let { return it.first }
        val hay = text.lowercase()
        table.firstOrNull { (_, keys) -> keys.any { hit(it, hay, wholeWord = true) } }?.let { return it.first }
        return if (type == TxnType.INCOME) Special.OTHER_INCOME else Special.OTHER
    }

    fun ruleKey(merchant: String): String = merchant.trim().lowercase()
}
