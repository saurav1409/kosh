package app.kosh.data

import org.json.JSONArray
import org.json.JSONObject

/** Everything Kosh stores, as it goes into and comes out of a backup file. */
data class BackupContent(
    val accounts: List<Account> = emptyList(),
    val txns: List<Txn> = emptyList(),
    val categories: List<Category> = emptyList(),
    val holdings: List<Holding> = emptyList(),
    val people: List<Person> = emptyList(),
    val rules: List<MerchantRule> = emptyList(),
    val recurring: List<Recurring> = emptyList(),
    val points: List<NwPoint> = emptyList(),
    val settings: List<Setting> = emptyList(),
    val missed: List<MissedAlert> = emptyList(),
    /** Proof pictures attached to transactions: file name to the picture's bytes, Base64-encoded. */
    val photos: Map<String, String> = emptyMap(),
)

/** One currency's data inside a full backup. */
data class WorkspaceBackup(val currency: CurrencySpec, val content: BackupContent)

/** A full backup: every currency, and the vault sealed with the vault passphrase (when one is set). */
data class FullBackup(
    val workspaces: List<WorkspaceBackup>,
    /** The vault as a sealed envelope (see [VaultCrypto]); null when the backup has no vault. */
    val vault: String? = null,
)

/**
 * The backup file format. Kept apart from the database so a test can check that every field of every
 * table survives a save and a restore. Ids are written as they are; whoever restores re-numbers them.
 *
 * Each kind of record also has its own writer, so cloud sync can compare records one at a time.
 */
object Backup {
    const val VERSION = 3
    const val FULL_VERSION = 1

    fun accountJson(it: Account): JSONObject = JSONObject().put("id", it.id).put("name", it.name).put("type", it.type.name)
        .put("openingBalance", it.openingBalance).putOpt("last4", it.last4).putOpt("bank", it.bank)
        .putOpt("statementDay", it.statementDay).putOpt("creditLimit", it.creditLimit).putOpt("dueDay", it.dueDay)

    fun txnJson(it: Txn): JSONObject = JSONObject().put("id", it.id).put("syncId", it.syncId).put("amount", it.amount)
        .put("type", it.type.name).putOpt("accountId", it.accountId)
        .putOpt("toAccountId", it.toAccountId).put("category", it.category).put("note", it.note)
        .put("timestamp", it.timestamp).put("source", it.source.name).put("reviewed", it.reviewed)
        .putOpt("rawText", it.rawText).putOpt("refNo", it.refNo).putOpt("altText", it.altText)
        .putOpt("personId", it.personId).putOpt("holdingId", it.holdingId).putOpt("tags", it.tags)
        .putOpt("photo", it.photo).putOpt("warranty", it.warranty).putOpt("refundFor", it.refundFor).putOpt("recurringId", it.recurringId)

    fun categoryJson(it: Category): JSONObject =
        JSONObject().put("name", it.name).put("emoji", it.emoji).put("income", it.income).putOpt("budget", it.budget)

    fun holdingJson(it: Holding): JSONObject = JSONObject().put("id", it.id).put("name", it.name).put("kind", it.kind.name)
        .put("invested", it.invested).put("currentValue", it.currentValue).put("note", it.note)
        .putOpt("institution", it.institution).putOpt("reference", it.reference).putOpt("rate", it.rate)
        .putOpt("startDate", it.startDate).putOpt("maturityDate", it.maturityDate).putOpt("maturityValue", it.maturityValue)
        .putOpt("units", it.units).putOpt("monthly", it.monthly).putOpt("risk", it.risk)

    fun personJson(it: Person): JSONObject = JSONObject().put("id", it.id).put("name", it.name).put("amount", it.amount)

    fun ruleJson(it: MerchantRule): JSONObject = JSONObject().put("merchant", it.merchant).put("category", it.category)
        .putOpt("rename", it.rename).putOpt("accountId", it.accountId).putOpt("tags", it.tags)

    fun recurringJson(it: Recurring): JSONObject = JSONObject().put("id", it.id).put("amount", it.amount).put("type", it.type.name)
        .putOpt("accountId", it.accountId).putOpt("toAccountId", it.toAccountId).put("category", it.category).put("note", it.note)
        .put("dayOfMonth", it.dayOfMonth).putOpt("lastPosted", it.lastPosted)
        .putOpt("personId", it.personId).putOpt("holdingId", it.holdingId)
        .put("cadence", it.cadence.name).put("paused", it.paused)

    fun pointJson(it: NwPoint): JSONObject = JSONObject().put("day", it.day).put("value", it.value)
    fun settingJson(it: Setting): JSONObject = JSONObject().put("name", it.name).put("value", it.value)
    fun missedJson(it: MissedAlert): JSONObject = JSONObject().put("id", it.id).putOpt("sender", it.sender).put("body", it.body)
        .put("timestamp", it.timestamp).put("source", it.source.name).put("dismissed", it.dismissed)

    fun toJson(c: BackupContent): JSONObject {
        val root = JSONObject().put("koshBackup", VERSION)
        root.put("accounts", JSONArray(c.accounts.map(::accountJson)))
        root.put("txns", JSONArray(c.txns.map(::txnJson)))
        root.put("settings", JSONArray(c.settings.map(::settingJson)))
        root.put("categories", JSONArray(c.categories.map(::categoryJson)))
        root.put("holdings", JSONArray(c.holdings.map(::holdingJson)))
        root.put("people", JSONArray(c.people.map(::personJson)))
        root.put("rules", JSONArray(c.rules.map(::ruleJson)))
        root.put("recurring", JSONArray(c.recurring.map(::recurringJson)))
        root.put("points", JSONArray(c.points.map(::pointJson)))
        root.put("missed", JSONArray(c.missed.map(::missedJson)))
        root.put("photos", JSONObject().apply { c.photos.forEach { (name, data) -> put(name, data) } })
        return root
    }

    fun write(c: BackupContent): String = toJson(c).toString(2)

    fun isBackup(root: JSONObject) = root.has("koshBackup")
    fun isFullBackup(root: JSONObject) = root.has("koshFullBackup")

    // ------------------------------------------------------------------ every currency at once

    fun currencyJson(c: CurrencySpec): JSONObject = JSONObject().put("code", c.code).put("symbol", c.symbol).put("name", c.name)
        .put("indianGrouping", c.indianGrouping).put("custom", c.custom)

    fun readCurrency(o: JSONObject): CurrencySpec? {
        val code = o.str("code")?.uppercase() ?: return null
        return CurrencySpec(code, o.optString("symbol", code), o.optString("name", code), o.optBoolean("indianGrouping"), o.optBoolean("custom"))
    }

    fun writeFull(b: FullBackup): String {
        val root = JSONObject().put("koshFullBackup", FULL_VERSION)
        root.put("workspaces", JSONArray(b.workspaces.map { w -> JSONObject().put("currency", currencyJson(w.currency)).put("data", toJson(w.content)) }))
        b.vault?.let { root.put("vault", JSONObject(it)) }
        return root.toString(2)
    }

    fun readFull(root: JSONObject): FullBackup = FullBackup(
        workspaces = root.items("workspaces").mapNotNull { o ->
            val cur = o.optJSONObject("currency")?.let(::readCurrency) ?: return@mapNotNull null
            WorkspaceBackup(cur, read(o.optJSONObject("data") ?: JSONObject()))
        },
        vault = root.optJSONObject("vault")?.toString(),
    )

    // ------------------------------------------------------------------ reading

    fun readAccount(o: JSONObject) = Account(
        id = o.optLong("id"), name = o.optString("name"), type = AccountType.valueOf(o.optString("type", "BANK")),
        openingBalance = o.optDouble("openingBalance", 0.0), last4 = o.str("last4"), bank = o.str("bank"),
        statementDay = o.num("statementDay")?.toInt(), creditLimit = o.num("creditLimit"), dueDay = o.num("dueDay")?.toInt(),
    )

    /** Transactions saved before sync ids existed get a new one. */
    fun readTxn(o: JSONObject) = Txn(
        id = o.optLong("id"), amount = o.optDouble("amount"), type = TxnType.valueOf(o.optString("type")),
        accountId = o.long("accountId"), toAccountId = o.long("toAccountId"),
        category = o.optString("category"), note = o.optString("note"), timestamp = o.optLong("timestamp"),
        source = Source.valueOf(o.optString("source", "IMPORT")), reviewed = o.optBoolean("reviewed", true),
        rawText = o.str("rawText"), refNo = o.str("refNo"), altText = o.str("altText"),
        personId = o.long("personId"), holdingId = o.long("holdingId"), tags = o.str("tags"),
        photo = o.str("photo"), warranty = o.str("warranty"), refundFor = o.str("refundFor"), recurringId = o.long("recurringId"),
        syncId = o.str("syncId") ?: newSyncId(),
    )

    /** Whether a transaction record in a file carries its own sync id. */
    fun hasSyncId(o: JSONObject) = o.str("syncId") != null

    fun readCategory(o: JSONObject) = Category(o.optString("name"), o.optString("emoji", "🔖"), o.optBoolean("income"), o.num("budget"))

    fun readHolding(o: JSONObject) = Holding(
        id = o.optLong("id"), name = o.optString("name"), kind = HoldingKind.valueOf(o.optString("kind", "OTHER")),
        invested = o.optDouble("invested", 0.0), currentValue = o.optDouble("currentValue", 0.0), note = o.optString("note"),
        institution = o.str("institution"), reference = o.str("reference"), rate = o.num("rate"),
        startDate = o.str("startDate"), maturityDate = o.str("maturityDate"), maturityValue = o.num("maturityValue"),
        units = o.num("units"), monthly = o.num("monthly"), risk = o.str("risk"),
    )

    fun readPerson(o: JSONObject) = Person(id = o.optLong("id"), name = o.optString("name"), amount = o.optDouble("amount", 0.0))

    fun readRule(o: JSONObject) =
        MerchantRule(o.optString("merchant"), o.optString("category"), o.str("rename"), o.long("accountId"), o.str("tags"))

    fun readRecurring(o: JSONObject) = Recurring(
        id = o.optLong("id"), amount = o.optDouble("amount"), type = TxnType.valueOf(o.optString("type")),
        accountId = o.long("accountId"), toAccountId = o.long("toAccountId"),
        category = o.optString("category"), note = o.optString("note"), dayOfMonth = o.optInt("dayOfMonth", 1),
        lastPosted = o.str("lastPosted"), personId = o.long("personId"), holdingId = o.long("holdingId"),
        cadence = runCatching { Cadence.valueOf(o.optString("cadence", "MONTHLY")) }.getOrDefault(Cadence.MONTHLY),
        paused = o.optBoolean("paused", false),
    )

    fun read(root: JSONObject): BackupContent = BackupContent(
        accounts = root.items("accounts").map(::readAccount),
        txns = root.items("txns").map(::readTxn),
        categories = root.items("categories").map(::readCategory),
        holdings = root.items("holdings").map(::readHolding),
        people = root.items("people").map(::readPerson),
        rules = root.items("rules").map(::readRule),
        recurring = root.items("recurring").map(::readRecurring),
        points = root.items("points").mapNotNull { o -> o.str("day")?.let { NwPoint(it, o.optDouble("value", 0.0)) } },
        settings = root.items("settings").mapNotNull { o -> o.str("name")?.let { n -> o.str("value")?.let { v -> Setting(n, v) } } },
        missed = root.items("missed").mapNotNull { o ->
            o.str("body")?.let {
                MissedAlert(
                    id = o.optLong("id"), sender = o.str("sender"), body = it, timestamp = o.optLong("timestamp"),
                    source = Source.valueOf(o.optString("source", "SMS")), dismissed = o.optBoolean("dismissed"),
                )
            }
        },
        photos = root.optJSONObject("photos")?.let { o -> o.keys().asSequence().associateWith { o.optString(it) } }.orEmpty(),
    )

    fun JSONObject.items(key: String): List<JSONObject> {
        val arr = optJSONArray(key) ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }

    private fun JSONObject.str(key: String): String? = if (!has(key) || isNull(key)) null else optString(key).ifBlank { null }
    private fun JSONObject.num(key: String): Double? = if (!has(key) || isNull(key)) null else optString(key).toDoubleOrNull()
    private fun JSONObject.long(key: String): Long? = if (!has(key) || isNull(key)) null else optLong(key)
}
