package app.kosh.data

import org.json.JSONObject
import java.security.MessageDigest
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/**
 * How two copies of the same data (this phone's and the cloud's) are combined, record by record, without
 * losing changes made on either side.
 *
 * Each side is compared with the **base**: the version both last agreed on (what this device last read
 * from, or wrote to, the cloud). A record changed only here keeps this device's version; one changed only
 * in the cloud takes the cloud's; one deleted on one side and untouched on the other is deleted; one added
 * on either side is kept. When both sides changed the same record, the cloud's version wins (so every
 * device ends up the same), except that an edit beats a delete.
 *
 * Plain logic with no Android or Firebase in it, so it can be unit-tested.
 */
object SyncMerge {
    fun hash(s: String): String {
        val d = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
        return d.take(16).joinToString("") { "%02x".format(it) }
    }

    data class Merged<T>(
        val records: Map<String, T>,
        /** Whether the merged result differs from the cloud's copy, so it has to be written back. */
        val pushNeeded: Boolean,
    )

    fun <T> merge3(local: Map<String, T>, remote: Map<String, T>, base: Map<String, String>, hashOf: (T) -> String): Merged<T> {
        val out = LinkedHashMap<String, T>()
        var push = false
        for (k in LinkedHashSet(local.keys + remote.keys + base.keys)) {
            val l = local[k]
            val r = remote[k]
            val lh = l?.let(hashOf)
            val rh = r?.let(hashOf)
            val bh = base[k]
            val pick = when {
                lh == rh -> l
                lh == bh -> r // only the cloud changed it (or added or deleted it)
                rh == bh -> l // only this device did
                else -> r ?: l // both did: the cloud's version, but an edit beats a delete
            }
            if (pick != null) out[k] = pick
            if (pick?.let(hashOf) != rh) push = true
        }
        return Merged(out, push)
    }

    // ------------------------------------------------------------------ transactions

    /** A transaction's content, leaving out the row number each device gives it. */
    fun txnHash(t: Txn): String = hash(Backup.txnJson(t).apply { remove("id") }.toString())

    fun hashes(txns: List<Txn>): Map<String, String> = txns.associate { it.syncId to txnHash(it) }

    /** The same payment captured on two devices before they ever synced: same moment, amount, kind and text. */
    private fun twinKey(t: Txn) = "${t.timestamp}|${t.amount}|${t.type}|${t.rawText ?: t.note}"

    data class MonthPlan(
        val inserts: List<Txn>,
        /** Rows to overwrite; each keeps this device's [Txn.id]. */
        val updates: List<Txn>,
        val deletes: List<Txn>,
        val pushNeeded: Boolean,
        /** The cloud's copy of the month, record by record: the new base. */
        val remoteBase: Map<String, String>,
    )

    /**
     * Combines the cloud's copy of [month] with this device's transactions.
     *
     * @param remote the cloud's transactions for the month, each paired with whether it carried its own sync
     *   id (older copies, written before sync ids existed, did not)
     * @param base what both sides last agreed the month held
     */
    fun planMonth(
        localAll: List<Txn>,
        month: YearMonth,
        remote: List<Pair<Txn, Boolean>>,
        base: Map<String, String>,
        zone: ZoneId = ZoneId.systemDefault(),
    ): MonthPlan {
        fun monthOf(t: Txn) = YearMonth.from(Instant.ofEpochMilli(t.timestamp).atZone(zone))
        var local = localAll
        var legacy = false
        val claimed = HashSet<String>()
        val remoteIds = remote.filter { it.second }.map { it.first.syncId }.toSet()

        // Match cloud records this device does not know by sync id to the same payment captured here.
        val keyed = remote.map { (r, hadId) ->
            val known = hadId && (local.any { it.syncId == r.syncId } || r.syncId in base)
            if (known) return@map r
            val twin = local.firstOrNull {
                monthOf(it) == month && it.syncId !in claimed && it.syncId !in remoteIds && twinKey(it) == twinKey(r) &&
                    // A cloud record without an id may be one this device already took in on an earlier pull.
                    (!hadId || it.syncId !in base)
            }
            if (!hadId) legacy = true
            when {
                twin == null -> r
                hadId -> {
                    // Take the cloud's sync id for the copy here, so every device calls it the same.
                    local = local.map { if (it.syncId == twin.syncId) it.copy(syncId = r.syncId) else it }
                    claimed += r.syncId
                    r
                }
                else -> { claimed += twin.syncId; r.copy(syncId = twin.syncId) }
            }
        }
        val remoteMap = keyed.associateBy { it.syncId }
        val bySync = local.associateBy { it.syncId }
        val localMap = LinkedHashMap<String, Txn>()
        local.filter { monthOf(it) == month }.forEach { localMap[it.syncId] = it }
        // Moved into this month elsewhere: the copy here is still in its old month.
        remoteMap.keys.forEach { k -> bySync[k]?.let { localMap.putIfAbsent(k, it) } }

        val merged = merge3(localMap, remoteMap, base, ::txnHash)
        val original = localAll.associateBy { it.id }
        val inserts = ArrayList<Txn>()
        val updates = ArrayList<Txn>()
        for ((k, t) in merged.records) {
            val here = bySync[k]
            if (here == null) inserts += t.copy(id = 0)
            else {
                val next = t.copy(id = here.id)
                if (original[here.id] != next) updates += next
            }
        }
        val deletes = localMap.filterKeys { it !in merged.records }.values.mapNotNull { original[it.id] }
        // Records the cloud holds without an id are not part of the base: they get one when this device writes the month back.
        val withIds = keyed.filterIndexed { i, _ -> remote[i].second }
        return MonthPlan(inserts, updates, deletes, merged.pushNeeded || legacy, hashes(withIds))
    }

    // ------------------------------------------------------------------ accounts, categories and the rest

    /** Every non-transaction record of a workspace, keyed so the same record has the same key on every device. */
    fun metaRecords(c: BackupContent): Map<String, Pair<String, Any>> {
        val m = LinkedHashMap<String, Pair<String, Any>>()
        fun add(key: String, json: JSONObject, value: Any) { m[key] = json.toString() to value }
        c.accounts.forEach { add("a:${it.id}", Backup.accountJson(it), it) }
        c.categories.forEach { add("c:${it.name}", Backup.categoryJson(it), it) }
        c.holdings.forEach { add("h:${it.id}", Backup.holdingJson(it), it) }
        c.people.forEach { add("p:${it.id}", Backup.personJson(it), it) }
        c.rules.forEach { add("r:${it.merchant}", Backup.ruleJson(it), it) }
        c.recurring.forEach { add("re:${it.id}", Backup.recurringJson(it), it) }
        c.points.forEach { add("n:${it.day}", Backup.pointJson(it), it) }
        c.settings.forEach { add("s:${it.name}", Backup.settingJson(it), it) }
        return m
    }

    fun metaHashes(c: BackupContent): Map<String, String> = metaRecords(c).mapValues { hash(it.value.first) }

    /**
     * Merges accounts, categories, investments, people, rules, recurring items, net-worth points and
     * settings. On the very first sync (no base) this device's default categories are not added to the
     * cloud's own list, so categories deleted elsewhere do not come back.
     */
    fun mergeMeta(local: BackupContent, remote: BackupContent, base: Map<String, String>): Pair<BackupContent, Boolean> {
        var l = metaRecords(local)
        val r = metaRecords(remote)
        if (base.isEmpty() && remote.categories.isNotEmpty()) l = l.filterKeys { !it.startsWith("c:") || it in r }
        val merged = merge3(l, r, base) { hash(it.first) }
        val values = merged.records.values.map { it.second }
        return BackupContent(
            accounts = values.filterIsInstance<Account>(),
            categories = values.filterIsInstance<Category>(),
            holdings = values.filterIsInstance<Holding>(),
            people = values.filterIsInstance<Person>(),
            rules = values.filterIsInstance<MerchantRule>(),
            recurring = values.filterIsInstance<Recurring>(),
            points = values.filterIsInstance<NwPoint>().sortedBy { it.day },
            settings = values.filterIsInstance<Setting>(),
        ) to merged.pushNeeded
    }

    // ------------------------------------------------------------------ vault

    fun vaultHash(item: VaultItem): String = hash(VaultCodec.write(listOf(item)))

    fun mergeVault(local: List<VaultItem>, remote: List<VaultItem>, base: Map<String, String>): Merged<VaultItem> =
        merge3(local.associateBy { it.id }, remote.associateBy { it.id }, base, ::vaultHash)
}
