package app.kosh.data

import androidx.room.withTransaction
import app.kosh.capture.AlertParser
import app.kosh.capture.Categorizer
import app.kosh.capture.ParsedAlert
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/** [proofDir] is where proof pictures attached to transactions are kept (see [Txn.photo]). */
class Repo(internal val db: KoshDb, val proofDir: File? = null) {
    val dao: KoshDao = db.dao()
    /** Serializes live SMS + notification captures arriving at the same instant. */
    private val ingestLock = Mutex()

    suspend fun seed() {
        if (dao.categoryCount() > 0) return
        DEFAULT_CATEGORIES.forEach { dao.putIfAbsent(it) }
    }

    // ------------------------------------------------------------------ capture

    /**
     * Stores a parsed bank alert unless the payment is already known (see [Dedup]).
     * Returns true if a transaction was added.
     */
    suspend fun ingest(p: ParsedAlert, ts: Long, source: Source, raw: String): Boolean = ingestLock.withLock { db.withTransaction {
        // Never re-import an SMS or notification the user already discarded from Review.
        val discarded = dao.missedAll().filter { it.dismissed }
        if (Dedup.matchesDiscarded(raw, ts, p.refNo, discarded)) return@withTransaction false

        val known = p.last4?.let { findAccount(it) } ?: findByIssuer(p)
        val span = 36 * 3_600_000L
        val around = dao.between(ts - span, ts + span)
        val sameAmount = around.filter { kotlin.math.abs(it.amount - p.amount) < 0.005 }
        val sameRef = p.refNo?.let { dao.byRef(it) }.orEmpty()

        // The second half of money moved between two of the user's own accounts: turn the first half into
        // one transfer between them, rather than keeping spending from one and income into the other.
        val leg = Dedup.otherLeg(p, ts, known?.id, sameRef, sameAmount)
        if (leg != null && known != null) {
            val latest = ts >= (dao.latestFor(known.id) ?: 0L)
            dao.put(
                if (p.type == TxnType.INCOME) leg.copy(type = TxnType.TRANSFER, toAccountId = known.id, category = Special.TRANSFER, altText = raw)
                else leg.copy(type = TxnType.TRANSFER, accountId = known.id, toAccountId = leg.accountId, category = Special.TRANSFER, altText = raw)
            )
            if (latest && p.balance != null) {
                calibrateBalance(known, p.balance, ts, around)
            }
            return@withTransaction false
        }

        // The second half of a credit-card bill payment (bank debit + card issuer's payment-received alert):
        // join both halves into a single Bank → Card transfer.
        val billPair = Dedup.cardBillPair(p, ts, known?.id, around)
        if (billPair != null && known != null) {
            val latest = ts >= (dao.latestFor(known.id) ?: 0L)
            dao.put(
                if (p.cardPayment) billPair.copy(toAccountId = known.id, altText = raw, refNo = billPair.refNo ?: p.refNo)
                else billPair.copy(accountId = known.id, amount = p.amount, altText = raw, refNo = billPair.refNo ?: p.refNo)
            )
            if (latest && p.balance != null) {
                calibrateBalance(known, p.balance, ts, around)
            }
            return@withTransaction false
        }

        when (val r = Dedup.check(p, ts, source, raw, known?.id, sameAmount, sameRef.isNotEmpty(), around = around)) {
            Dedup.Result.Duplicate -> return@withTransaction false
            is Dedup.Result.Absorb -> {
                val t = r.into
                dao.put(
                    if (r.asSecondAlert) t.copy(
                        altText = raw, refNo = t.refNo ?: p.refNo,
                        accountId = t.accountId ?: known?.id?.takeIf { t.type != TxnType.TRANSFER },
                    )
                    // A hand-entered or imported transaction gains the alert as its source message.
                    else t.copy(
                        rawText = raw, refNo = t.refNo ?: p.refNo,
                        accountId = t.accountId ?: known?.id?.takeIf { t.type != TxnType.TRANSFER },
                    )
                )
                return@withTransaction false
            }
            Dedup.Result.New -> {}
        }

        val account = known ?: p.last4?.let { createAccount(it, p) } ?: createCardWithoutDigits(p)
        val wasLatest = account != null && ts >= (dao.latestFor(account.id) ?: 0L)

        val txn = if (p.paysCard) {
            // A card bill paid from this account. Which card is not stated, and the card's own "payment received"
            // alert credits the card, so this side only takes the money out of the bank account.
            Txn(
                amount = p.amount, type = TxnType.TRANSFER, accountId = account?.id, toAccountId = null,
                category = Special.CARD_PAYMENT, note = p.merchant, timestamp = ts, source = source,
                reviewed = false, rawText = raw, refNo = p.refNo,
            )
        } else if (p.cardPayment) {
            Txn(
                amount = p.amount, type = TxnType.TRANSFER, accountId = null, toAccountId = account?.id,
                category = Special.CARD_PAYMENT, note = p.merchant, timestamp = ts, source = source,
                reviewed = false, rawText = raw, refNo = p.refNo,
            )
        } else {
            val rule = dao.rule(Categorizer.ruleKey(p.merchant))
            val category = rule?.category?.takeIf { it.isNotBlank() } ?: Categorizer.guess(p.merchant, raw, p.type)
            ensureCategory(category, p.type == TxnType.INCOME)
            Txn(
                amount = p.amount, type = p.type, accountId = account?.id ?: ruleAccount(p, rule), category = category,
                note = rule?.rename ?: p.merchant, tags = rule?.tags,
                timestamp = ts, source = source, reviewed = false, rawText = raw, refNo = p.refNo,
            )
        }
        dao.put(txn)

        // If the bank told us the balance after this (most recent) transaction, trust it unless a recent
        // manual entry (e.g. an FD redemption) on the same day would be silently overwritten.
        if (account != null && wasLatest && p.balance != null) {
            calibrateBalance(account, p.balance, ts, around)
        }
        true
    } }

    private suspend fun calibrateBalance(account: Account, reportedBalance: Double, ts: Long, around: List<Txn>) {
        if (account.type == AccountType.CREDIT_CARD) return
        val dayMs = 24 * 3_600_000L
        val hasRecentManual = around.any { t ->
            t.source == Source.MANUAL &&
                t.rawText == null &&
                (t.accountId == account.id || t.toAccountId == account.id) &&
                kotlin.math.abs(t.timestamp - ts) <= dayMs
        }
        if (hasRecentManual) return
        dao.put(account.copy(openingBalance = reportedBalance - dao.movement(account.id)))
    }

    private suspend fun findAccount(last4: String): Account? = dao.accountsNow().firstOrNull { a ->
        val l = a.last4
        !l.isNullOrBlank() && (l == last4 || l.endsWith(last4) || last4.endsWith(l))
    }

    /**
     * For an alert whose account digits match nothing. If the alert gives no digits (DBS card alerts do
     * not), the one account of that issuer and kind is used. If it does give digits and there is exactly
     * one account of that issuer and kind that has none recorded yet (an imported card, typically), that
     * account is the one, and it remembers the digits from now on.
     */
    private suspend fun findByIssuer(p: ParsedAlert): Account? {
        val bank = p.bank ?: return null
        val same = dao.accountsNow().filter { a ->
            (a.type == AccountType.CREDIT_CARD) == p.isCreditCard && (a.bank.equals(bank, true) || a.name.contains(bank, true))
        }
        if (p.last4 == null) return same.singleOrNull()
        val unnumbered = same.filter { it.last4.isNullOrBlank() }.singleOrNull() ?: return null
        return unnumbered.copy(last4 = p.last4, bank = unnumbered.bank ?: bank).also { dao.put(it) }
    }

    /** A card alert that names its issuer but no digits, with no such card on file yet. */
    private suspend fun createCardWithoutDigits(p: ParsedAlert): Account? {
        if (!p.isCreditCard || p.last4 != null) return null
        val bank = p.bank ?: return null
        val fresh = Account(name = "$bank Credit Card", type = AccountType.CREDIT_CARD, bank = bank)
        return fresh.copy(id = dao.put(fresh))
    }

    private suspend fun createAccount(last4: String, p: ParsedAlert): Account {
        val type = if (p.isCreditCard) AccountType.CREDIT_CARD else AccountType.BANK
        val label = p.bank ?: if (p.isCreditCard) "Card" else "Account"
        val fresh = Account(name = "$label ••$last4", type = type, last4 = last4, bank = p.bank)
        return fresh.copy(id = dao.put(fresh))
    }

    /** Remembers an alert that looked like a money movement but could not be read. */
    suspend fun noteMissed(sender: String?, body: String, ts: Long, source: Source) {
        if (dao.countMissed(body, ts) > 0) return
        dao.put(MissedAlert(sender = sender, body = body, timestamp = ts, source = source))
        dao.trimMissed()
    }

    /**
     * Creates any due transactions for active recurring rules (weekly, monthly, quarterly, or yearly).
     * Returns how many were created. Safe to call as often as you like.
     */
    suspend fun postRecurring(today: LocalDate = LocalDate.now()): Int = db.withTransaction {
        var created = 0
        val zone = ZoneId.systemDefault()
        for (r in dao.recurringNow()) {
            if (r.paused) continue
            val due = RecurringSchedule.dueDates(r, today)
            if (due.isEmpty()) continue
            for (date in due) {
                dao.put(
                    Txn(
                        amount = r.amount, type = r.type, accountId = r.accountId, toAccountId = r.toAccountId,
                        category = r.category, note = r.note, personId = r.personId, holdingId = r.holdingId,
                        recurringId = r.id,
                        timestamp = date.atTime(9, 0).atZone(zone).toInstant().toEpochMilli(),
                    )
                )
                created++
            }
            dao.put(r.copy(lastPosted = due.last().toString()))
        }
        created
    }

    /**
     * The account remembered for an alert that names none: first the one chosen for this payee, then the
     * one chosen for this issuer. Only used when the alert gives no account digits, so a remembered choice
     * never overrides what the bank says.
     */
    private suspend fun ruleAccount(p: ParsedAlert, payee: MerchantRule?): Long? {
        if (p.last4 != null) return null
        val known = dao.accountsNow().map { it.id }.toSet()
        payee?.accountId?.takeIf { it in known }?.let { return it }
        val bank = p.bank ?: return null
        return dao.rule(sourceKey(bank))?.accountId?.takeIf { it in known }
    }

    private fun sourceKey(bank: String) = "src:" + bank.lowercase()

    /** The payee and issuer as the parser reads them from a captured alert's text today. */
    private fun reread(raw: String): ParsedAlert? = AlertParser.parse(null, raw)

    /**
     * Remembers what the user chose for a captured alert, so the next alert from the same payee arrives
     * filled in the same way: the name under "Paid to", the category, the account (when the alert does not
     * say), and the tags. Then re-applies it to alerts still waiting in the Review inbox.
     */
    private suspend fun learn(t: Txn, previous: Txn) {
        val raw = previous.rawText ?: return
        val parsed = reread(raw)
        val payee = parsed?.merchant ?: previous.note
        val key = Categorizer.ruleKey(payee)
        if (key.isEmpty()) return
        val old = dao.rule(key)
        val noAccountInAlert = parsed != null && parsed.last4 == null
        if (t.type != TxnType.TRANSFER || old != null) {
            dao.put(
                MerchantRule(
                    merchant = key,
                    category = if (t.type != TxnType.TRANSFER) t.category else old?.category.orEmpty(),
                    rename = t.note.trim().takeIf { it.isNotEmpty() && !it.equals(payee, ignoreCase = false) },
                    accountId = if (noAccountInAlert) t.accountId ?: old?.accountId else old?.accountId,
                    tags = t.tags,
                )
            )
        }
        // Alerts from this issuer that never name an account (a wallet, say) go to the account chosen here.
        val bank = parsed?.bank
        if (noAccountInAlert && bank != null && t.accountId != null) {
            dao.put(MerchantRule(sourceKey(bank), category = "", accountId = t.accountId))
        }
        refreshPending()
    }

    /**
     * Goes over captured transactions the user has not touched yet (everything in the Review inbox) and
     * fills them in again with the current parser and what has been learned since they arrived. Anything
     * the user has confirmed or edited is left alone.
     */
    suspend fun refreshPending() {
        for (t in dao.pendingCaptured()) {
            if (t.type == TxnType.TRANSFER) continue
            val p = reread(t.rawText!!) ?: continue
            if (p.type != t.type) continue
            // A rule learned under the name an older parser gave this alert still counts.
            val rule = dao.rule(Categorizer.ruleKey(p.merchant)) ?: dao.rule(Categorizer.ruleKey(t.note))
            val category = rule?.category?.takeIf { it.isNotBlank() } ?: Categorizer.guess(p.merchant, t.rawText, p.type)
            ensureCategory(category, p.type == TxnType.INCOME)
            val updated = t.copy(
                note = rule?.rename ?: p.merchant, category = category,
                accountId = t.accountId ?: ruleAccount(p, rule), tags = t.tags ?: rule?.tags,
            )
            if (updated != t) dao.put(updated)
        }
    }

    /**
     * Looks again at alerts listed as "couldn't read": ones the parser can read now are added as
     * transactions, and ones it now knows to be notices rather than money moving are dropped.
     */
    suspend fun refreshMissed() {
        for (m in dao.missedNow()) {
            val p = AlertParser.parse(m.sender, m.body)
            if (p != null) {
                ingest(p, m.timestamp, m.source, m.body)
                dao.dismissMissed(m.id)
            } else if (!AlertParser.looksMissed(m.sender, m.body)) {
                dao.dismissMissed(m.id)
            }
        }
    }

    private suspend fun ensureCategory(name: String, income: Boolean) {
        val preset = DEFAULT_CATEGORIES.firstOrNull { it.name == name }
        dao.putIfAbsent(preset ?: Category(name, "🔖", income))
    }

    // ------------------------------------------------------------------ edits

    /**
     * Saves a transaction the user entered or edited. If it is a new hand-made entry for a payment whose
     * bank alert was already captured, the two are joined: the entry is kept as the user wrote it, takes
     * over the message and reference of the alert, and the captured copy is removed. Returns that removed
     * transaction, or null when nothing was joined.
     */
    suspend fun saveTxn(t: Txn, previous: Txn?): Txn? = db.withTransaction {
        var saved = t.copy(reviewed = true)
        var twin: Txn? = null
        if (previous == null && t.id == 0L && t.rawText == null && t.source == Source.MANUAL) {
            val span = 36 * 3_600_000L
            val twins = Dedup.capturedTwins(saved, dao.between(t.timestamp - span, t.timestamp + span))
            twin = twins.firstOrNull()
            if (twin != null) {
                saved = saved.copy(rawText = twin.rawText, altText = twins.getOrNull(1)?.rawText ?: twin.altText, refNo = saved.refNo ?: twin.refNo)
                twins.forEach { dao.delete(it) }
            }
        }
        // A proof picture that was replaced or removed is no longer needed.
        val oldPhoto = if (saved.id != 0L) dao.txn(saved.id)?.photo else null
        dao.put(saved)
        if (oldPhoto != null && oldPhoto != saved.photo) deletePhoto(oldPhoto)
        if (previous != null && previous.rawText != null) {
            learn(saved, previous)
        } else {
            // Typed in by hand: remember the category for that name, keeping anything else already remembered.
            val merchant = Categorizer.ruleKey(t.note)
            if (merchant.isNotEmpty() && t.type != TxnType.TRANSFER && (previous == null || previous.category != t.category)) {
                val old = dao.rule(merchant)
                dao.put(old?.copy(category = t.category) ?: MerchantRule(merchant, t.category))
            }
        }
        twin
    }

    /**
     * The captured alert [captured] turns out to be the payment already entered as [entry]: keep the entry
     * (its category, note and date were chosen by the user), give it the alert's message and bank reference,
     * and drop the captured copy.
     */
    suspend fun mergeInto(captured: Txn, entry: Txn) = db.withTransaction {
        dao.put(
            entry.copy(
                rawText = captured.rawText, altText = captured.altText, refNo = entry.refNo ?: captured.refNo,
                accountId = entry.accountId ?: captured.accountId.takeIf { entry.type != TxnType.TRANSFER },
                photo = entry.photo ?: captured.photo,
                reviewed = true,
            )
        )
        dao.delete(captured)
    }

    /**
     * Two captured alerts turned out to be one payment. The one already confirmed (so its category and
     * note are the user's) is kept, else the earlier; it takes the earlier time, since that is closest to
     * when the money moved, and the other alert is attached to it as its second alert and removed.
     */
    suspend fun joinAlerts(a: Txn, b: Txn) = db.withTransaction {
        val (keep, drop) = when {
            a.reviewed != b.reviewed -> if (a.reviewed) a to b else b to a
            a.timestamp <= b.timestamp -> a to b
            else -> b to a
        }
        dao.put(
            keep.copy(
                timestamp = minOf(keep.timestamp, drop.timestamp),
                altText = drop.rawText, refNo = keep.refNo ?: drop.refNo,
                accountId = keep.accountId ?: drop.accountId, toAccountId = keep.toAccountId ?: drop.toAccountId,
                photo = keep.photo ?: drop.photo, tags = keep.tags ?: drop.tags,
            )
        )
        dao.delete(drop)
    }

    /** Replaces [previous] (if any) with multiple split transactions in one atomic write, preserving alert metadata on the first piece so SMS re-scans never re-import it. */
    suspend fun saveSplit(parts: List<Txn>, previous: Txn?) = db.withTransaction {
        if (parts.isEmpty()) return@withTransaction
        val first = parts.first().copy(
            id = previous?.id ?: 0L,
            reviewed = true,
            source = previous?.source ?: parts.first().source,
            rawText = previous?.rawText ?: parts.first().rawText,
            altText = previous?.altText ?: parts.first().altText,
            refNo = previous?.refNo ?: parts.first().refNo,
            photo = previous?.photo ?: parts.first().photo,
            syncId = previous?.syncId ?: parts.first().syncId,
        )
        dao.put(first)
        parts.drop(1).forEach { p ->
            dao.put(p.copy(id = 0L, reviewed = true, rawText = null, altText = null, refNo = null, photo = null, syncId = newSyncId()))
        }
    }

    /** Records a discarded auto-captured alert as dismissed so SMS catch-up scans and re-posted notifications never bring it back. */
    private suspend fun recordDiscarded(t: Txn) {
        val tag = t.refNo?.let { "discarded:$it" } ?: "discarded"
        val texts = listOfNotNull(t.rawText?.takeIf { it.isNotBlank() }, t.altText?.takeIf { it.isNotBlank() }).distinct()
        for (body in texts) {
            if (dao.countMissed(body, t.timestamp) == 0) {
                dao.put(MissedAlert(sender = tag, body = body, timestamp = t.timestamp, source = t.source, dismissed = true))
            }
        }
        if (texts.isNotEmpty()) dao.trimMissed()
    }

    /** Removes the discarded tombstone when the user taps Undo right after discarding a captured alert. */
    suspend fun unrecordDiscarded(t: Txn) {
        val texts = listOfNotNull(t.rawText?.takeIf { it.isNotBlank() }, t.altText?.takeIf { it.isNotBlank() }).toSet()
        if (texts.isEmpty()) return
        val tag = t.refNo?.let { "discarded:$it" } ?: "discarded"
        dao.missedAll()
            .filter { it.dismissed && it.sender == tag && it.timestamp == t.timestamp && it.body in texts }
            .forEach { dao.delete(it) }
    }

    /** Deletes a transaction along with its proof picture, remembering any captured alert as discarded. */
    suspend fun deleteTxn(t: Txn) {
        dao.delete(t)
        recordDiscarded(t)
        t.photo?.let { deletePhoto(it) }
    }

    /** Deletes a transaction row while keeping its proof photo intact until any Undo window closes. */
    suspend fun removeTxnKeepPhoto(t: Txn) {
        dao.delete(t)
        recordDiscarded(t)
    }

    /** Removes a proof photo file if no transaction references it anymore. */
    suspend fun cleanupUnusedPhoto(name: String) {
        if (name !in dao.photosNow()) deletePhoto(name)
    }

    // ------------------------------------------------------------------ proof pictures

    fun photoFile(name: String): File? = proofDir?.let { File(it, name) }?.takeIf { it.exists() }

    private fun deletePhoto(name: String) {
        // Only a plain file name inside the proofs folder, never a path elsewhere.
        if (name.contains('/') || name.contains('\\')) return
        proofDir?.let { File(it, name).delete() }
    }

    /**
     * Removes proof pictures no transaction refers to: ones picked for a transaction that was then never
     * saved. Pictures newer than [minAgeMs] are left, since a form may still be open with one chosen.
     */
    suspend fun sweepPhotos(minAgeMs: Long = 24 * 3_600_000L) {
        val dir = proofDir ?: return
        val used = dao.photosNow().toSet()
        val cutoff = System.currentTimeMillis() - minAgeMs
        dir.listFiles()?.forEach { f -> if (f.name !in used && f.lastModified() <= cutoff) f.delete() }
    }

    suspend fun setSetting(name: String, value: String?) {
        if (value.isNullOrBlank()) dao.clearSetting(name) else dao.put(Setting(name, value))
    }

    suspend fun deleteAccount(a: Account) = db.withTransaction {
        dao.detachFrom(a.id); dao.detachTo(a.id); dao.delete(a)
    }

    suspend fun deleteCategory(c: Category) = db.withTransaction {
        dao.recategorize(c.name, if (c.income) Special.OTHER_INCOME else Special.OTHER)
        dao.delete(c)
    }

    suspend fun wipe() = db.withTransaction {
        dao.wipeAccounts(); dao.wipeTxns(); dao.wipeCategories(); dao.wipeHoldings()
        dao.wipePeople(); dao.wipePoints(); dao.wipeRules(); dao.wipeMissed(); dao.wipeRecurring(); dao.wipeSettings()
        DEFAULT_CATEGORIES.forEach { dao.putIfAbsent(it) }
    }

    // ------------------------------------------------------------------ backup / import

    suspend fun exportJson(): String = Backup.write(exportContent())

    /** Everything in this currency's database, with its proof pictures. */
    suspend fun exportContent(): BackupContent = (
        BackupContent(
            accounts = dao.accountsNow(), txns = dao.txnsNow(), categories = dao.categoriesNow(), holdings = dao.holdingsNow(),
            people = dao.peopleNow(), rules = dao.rulesNow(), recurring = dao.recurringNow(), points = dao.pointsNow(),
            settings = dao.settingsNow(), missed = dao.missedAll(),
            photos = dao.photosNow().distinct().mapNotNull { name ->
                photoFile(name)?.let { name to java.util.Base64.getEncoder().encodeToString(it.readBytes()) }
            }.toMap(),
        )
    )

    /** Whether [text] is a Kosh backup (which replaces everything) rather than a MoneyMate export (which is added). */
    fun isKoshBackup(text: String): Boolean = runCatching { Backup.isBackup(JSONObject(text.trim().removePrefix("\uFEFF"))) }.getOrDefault(false)

    /** Accepts either a Kosh backup or a MoneyMate (web app) export. Returns a short summary. */
    suspend fun importJson(text: String): String {
        val root = JSONObject(text.trim().removePrefix("\uFEFF"))
        return if (Backup.isBackup(root)) importKosh(root) else importMoneyMate(root)
    }

    private fun JSONObject.items(key: String): List<JSONObject> {
        val arr = optJSONArray(key) ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }

    private fun JSONObject.str(key: String): String? = if (isNull(key)) null else optString(key).ifBlank { null }
    private fun JSONObject.num(key: String): Double? =
        if (isNull(key)) null else optString(key).toDoubleOrNull()

    /**
     * Restores a Kosh backup in place of what is on the phone. Adding it on top would count every account
     * balance and transaction twice. The tables are emptied first, so everything keeps the id it had when it
     * was saved and all links between accounts, transactions, people and investments stay as they were.
     */
    private suspend fun importKosh(root: JSONObject): String = restore(Backup.read(root))

    /** Replaces everything in this currency's database with [c]. */
    suspend fun restore(c: BackupContent): String {
        db.withTransaction {
            wipe()
            c.categories.forEach { dao.put(it) }
            c.accounts.forEach { dao.put(it) }
            c.holdings.forEach { dao.put(it) }
            c.people.forEach { dao.put(it) }
            c.txns.forEach { dao.put(it) }
            c.rules.forEach { dao.put(it) }
            c.recurring.forEach { dao.put(it) }
            c.points.forEach { dao.put(it) }
            c.settings.forEach { dao.put(it) }
            c.missed.forEach { dao.put(it) }
        }
        proofDir?.let { dir ->
            dir.mkdirs()
            c.photos.forEach { (name, data) ->
                if (name.contains('/') || name.contains('\\')) return@forEach
                runCatching { File(dir, name).writeBytes(java.util.Base64.getDecoder().decode(data)) }
            }
        }
        sweepPhotos(0)
        return "Restored ${c.txns.size} transactions, ${c.accounts.size} accounts and ${c.holdings.size} investments"
    }

    private suspend fun importMoneyMate(root: JSONObject): String = db.withTransaction {
        val existing = dao.accountsNow()
        val zone = ZoneId.systemDefault()
        var newAccounts = 0

        val accountIds = HashMap<String, Long>()
        root.items("accounts").forEach { o ->
            val name = o.optString("name", "Account").trim()
            // MoneyMate keeps the account number's last digits in the free-text subtitle.
            val digits = o.str("subtitle")?.trim()?.takeIf { it.matches(Regex("""\d{3,6}""")) }
            val type = when (o.optString("type")) {
                "cash" -> AccountType.CASH
                "wallet" -> AccountType.WALLET
                else -> AccountType.BANK
            }
            val opening = o.num("openingBalance") ?: 0.0
            val sameName = existing.firstOrNull { it.type != AccountType.CREDIT_CARD && it.name.equals(name, ignoreCase = true) }
            // An account the app created by itself from a bank alert for the same account number.
            val sameDigits = if (digits == null) null else existing.firstOrNull { a ->
                val l = a.last4
                a.type != AccountType.CREDIT_CARD && !l.isNullOrBlank() && (l.endsWith(digits) || digits.endsWith(l))
            }
            accountIds[o.optString("id")] = when {
                sameName != null -> sameName.id
                sameDigits != null -> sameDigits.id.also {
                    dao.put(sameDigits.copy(name = name, openingBalance = opening))
                }
                else -> {
                    newAccounts++
                    dao.put(Account(name = name, type = type, openingBalance = opening, last4 = digits))
                }
            }
        }

        root.items("categories").forEach { o ->
            val name = o.str("name") ?: return@forEach
            dao.putIfAbsent(Category(name, o.optString("icon", "🔖")))
        }

        val rows = root.items("transactions").filter { it.num("amount") != null }
        fun JSONObject.amt() = num("amount")!!

        // A transfer or a card-bill payment is stored as two rows written at the same moment:
        // money out of one place, money into another. Join each pair back into one transfer.
        val pairable = setOf(Special.TRANSFER, Special.CARD_PAYMENT)
        val partner = HashMap<JSONObject, JSONObject>() // out-row -> in-row
        val taken = HashSet<JSONObject>()
        val ins = rows.filter { it.optString("category") in pairable && it.amt() > 0 }
        rows.filter { it.optString("category") in pairable && it.amt() < 0 }.forEach { out ->
            val match = ins.firstOrNull { inn ->
                inn !in taken && inn.optString("category") == out.optString("category") &&
                    kotlin.math.abs(inn.amt() + out.amt()) < 0.005 &&
                    kotlin.math.abs(inn.optLong("createdAt") - out.optLong("createdAt")) < 5_000
            } ?: return@forEach
            taken += match
            partner[out] = match
        }

        // The export has no card list, so cards are rebuilt from the rows that mention them. Their names
        // come from "Payment to <card>" on the paying side, or else from the e-mail source of a spend.
        val cardNames = HashMap<String, String>()
        partner.forEach { (out, inn) ->
            val key = inn.str("cardId") ?: return@forEach
            out.str("details")?.takeIf { it.startsWith("Payment to ", ignoreCase = true) }
                ?.let { cardNames.putIfAbsent(key, it.substring(11).trim()) }
        }
        rows.forEach { o ->
            val key = o.str("cardId") ?: return@forEach
            o.str("source")?.substringAfter("email:", "")?.takeIf { it.isNotBlank() }?.let { cardNames.putIfAbsent(key, it.trim()) }
        }
        val cardIds = HashMap<String, Long>()
        suspend fun cardFor(key: String): Long = cardIds[key] ?: run {
            val name = cardNames[key] ?: "Credit card ${cardIds.size + 1}"
            val id = existing.firstOrNull { it.type == AccountType.CREDIT_CARD && it.name.equals(name, ignoreCase = true) }?.id
                ?: dao.put(Account(name = name, type = AccountType.CREDIT_CARD)).also { newAccounts++ }
            cardIds[key] = id
            id
        }
        suspend fun placeOf(o: JSONObject): Long? {
            val card = o.str("cardId")
            return if (card != null) cardFor(card) else o.str("accountId")?.let { accountIds[it] }
        }

        fun timeOf(o: JSONObject): Long {
            val created = o.optLong("createdAt", 0L)
            val day = runCatching { LocalDate.parse(o.optString("date")) }.getOrNull()
                ?: return if (created > 0) created else System.currentTimeMillis()
            // Keep the real time of day when the entry was written on the day it happened.
            return if (created > 0 && created.toLocalDate() == day) created
            else day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        }

        val movesOnly = setOf(
            Special.TRANSFER, Special.CARD_PAYMENT, "Lending", "Borrowing", "Lending Settlement",
            "Borrowing Settlement", "Investment", "Investment Redemption",
        )
        var added = 0
        var skipped = 0
        for (o in rows) {
            if (o in taken) continue // the receiving half of a pair; handled with its other half
            // Remembering the MoneyMate id makes importing the same file twice harmless.
            val ref = "mm:" + o.optString("id")
            if (dao.countRef(ref) > 0) { skipped++; continue }
            val signed = o.amt()
            val category = o.optString("category", Special.OTHER)
            val details = o.optString("details").trim()
            val inn = partner[o]
            val txn = when {
                inn != null -> Txn(
                    amount = kotlin.math.abs(signed), type = TxnType.TRANSFER,
                    accountId = placeOf(o), toAccountId = placeOf(inn), category = category,
                    note = details.takeUnless { it.equals("Transfer out", true) || it.equals("Transfer in", true) } ?: "",
                    timestamp = timeOf(o), source = Source.IMPORT, refNo = ref,
                )
                category in movesOnly -> Txn(
                    amount = kotlin.math.abs(signed), type = TxnType.TRANSFER,
                    accountId = if (signed > 0) null else placeOf(o), toAccountId = if (signed > 0) placeOf(o) else null,
                    category = category, note = details, timestamp = timeOf(o), source = Source.IMPORT, refNo = ref,
                )
                else -> {
                    val income = signed > 0
                    val name = if (income && category == Special.OTHER) Special.OTHER_INCOME else category
                    dao.putIfAbsent(Category(name, "🔖", income = income))
                    Txn(
                        amount = kotlin.math.abs(signed), type = if (income) TxnType.INCOME else TxnType.EXPENSE,
                        accountId = placeOf(o), category = name, note = details, timestamp = timeOf(o),
                        source = Source.IMPORT, refNo = ref,
                    )
                }
            }
            dao.put(txn)
            added++
        }

        val holdings = dao.holdingsNow()
        var newHoldings = 0
        var filledIn = 0
        root.items("investments").forEach { o ->
            val kind = when (o.optString("category")) {
                "Fixed Deposits" -> HoldingKind.FD
                "Equities" -> HoldingKind.EQUITY
                "Mutual Funds" -> HoldingKind.MUTUAL_FUND
                "Gold" -> HoldingKind.GOLD
                else -> HoldingKind.OTHER
            }
            val name = o.optString("description", kind.label).trim().ifBlank { kind.label }
            val invested = o.num("amount") ?: 0.0
            fun day(key: String) = o.str(key)?.takeIf { runCatching { LocalDate.parse(it) }.isSuccess }
            val rate = o.num("interestRate")
            val start = day("dateOfCreation")
            val matures = day("dateOfMaturity")
            val maturityValue = o.num("maturityValue")
            val risk = o.str("risk")
            val same = holdings.firstOrNull { it.kind == kind && it.name == name && kotlin.math.abs(it.invested - invested) < 0.5 }
            if (same != null) {
                // Brought in by an earlier version that kept these details only as a line of text: fill them in now.
                val bare = same.rate == null && same.startDate == null && same.maturityDate == null && same.maturityValue == null && same.risk == null
                if (bare && (rate != null || start != null || matures != null || maturityValue != null || risk != null)) {
                    dao.put(
                        same.copy(
                            rate = rate, startDate = start, maturityDate = matures, maturityValue = maturityValue, risk = risk,
                            note = if (same.note.contains("p.a.") || same.note.contains("matures ") || same.note.contains("maturity value")) "" else same.note,
                        )
                    )
                    filledIn++
                }
                return@forEach
            }
            dao.put(
                Holding(
                    name = name, kind = kind, invested = invested, currentValue = o.num("currentValue") ?: invested,
                    rate = rate, startDate = start, maturityDate = matures, maturityValue = maturityValue, risk = risk,
                )
            )
            newHoldings++
        }

        val people = dao.peopleNow()
        root.items("people").forEach { o ->
            val name = o.optString("name", "Someone").trim()
            val amount = o.num("amount") ?: 0.0
            // Settled entries (nothing owed either way) are left behind.
            if (kotlin.math.abs(amount) < 0.005 || people.any { it.name.equals(name, ignoreCase = true) }) return@forEach
            dao.put(Person(name = name, amount = amount))
        }

        buildString {
            append("Imported $added transactions, $newAccounts accounts, $newHoldings investments")
            if (skipped > 0) append(" ($skipped already here)")
            if (filledIn > 0) append(", details added to $filledIn investments")
        }
    }

    /**
     * Applies rows parsed from an investments Excel/CSV spreadsheet.
     * Matching IDs are updated in place (preserving linked transactions via [Txn.holdingId]);
     * rows with no matching ID are inserted as new holdings.
     */
    suspend fun applyHoldingsImport(rows: List<HoldingsExcel.ParsedRow>): String = db.withTransaction {
        val existingIds = dao.holdingsNow().map { it.id }.toSet()
        val deltas = HashMap<Long, Double>()
        for (t in dao.txnsNow()) {
            val hid = t.holdingId ?: continue
            if (t.type != TxnType.TRANSFER) continue
            deltas[hid] = (deltas[hid] ?: 0.0) + if (t.category == Special.REDEEM) -t.amount else t.amount
        }

        var updated = 0
        var added = 0
        for (row in rows) {
            val h = row.holding
            val id = row.existingId?.takeIf { it in existingIds }
            if (id != null) {
                val linked = deltas[id] ?: 0.0
                dao.put(
                    h.copy(
                        id = id,
                        invested = if (h.kind.liability) h.invested else h.invested - linked,
                        currentValue = if (h.kind.liability) h.currentValue + linked else h.currentValue - linked,
                    )
                )
                updated++
            } else {
                dao.put(h.copy(id = 0L))
                added++
            }
        }
        when {
            updated > 0 && added > 0 -> "Updated $updated and added $added investments"
            updated > 0 -> "Updated $updated ${if (updated == 1) "investment" else "investments"}"
            added > 0 -> "Added $added ${if (added == 1) "investment" else "investments"}"
            else -> "No changes made"
        }
    }

    companion object {
        val DEFAULT_CATEGORIES = listOf(
            Category("Food & Dining", "🍔"), Category("Groceries", "🛒"), Category("Transport", "🚕"),
            Category("Fuel", "⛽"), Category("Shopping", "🛍️"), Category("Bills & Utilities", "🧾"),
            Category("Entertainment", "🎬"), Category("Health", "💊"), Category("Travel", "✈️"),
            Category("Rent & Home", "🏠"), Category("Education", "📚"), Category("Investments", "📈"),
            Category("EMI & Loans", "🏦"), Category("Cash", "💵"), Category(Special.OTHER, "🔖"),
            Category("Salary", "💼", income = true), Category("Interest", "🪙", income = true),
            Category("Refund", "↩️", income = true), Category(Special.OTHER_INCOME, "💰", income = true),
        )
    }
}
