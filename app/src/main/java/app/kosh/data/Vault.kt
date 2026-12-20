package app.kosh.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import java.util.UUID

/**
 * Categories of sensitive / critical data stored in the Kosh Vault.
 * Kept in sync with `VaultItemType` in `web/src/vaultTypes.ts`.
 */
enum class VaultItemType(val label: String, val singular: String, val emoji: String) {
    LOGIN("Logins", "Website Login", "🔑"),
    BANK("Bank Accounts", "Bank Account", "🏦"),
    CARD("Cards", "Credit / Debit Card", "💳"),
    IDENTITY("Codes & IDs", "Code / ID", "🪪"),
    NOTE("Secure Notes", "Secure Note", "📝");

    companion object {
        fun from(raw: String?): VaultItemType =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: NOTE
    }
}

/**
 * Specification for a structured field inside a [VaultItemType].
 */
data class VaultFieldSpec(
    val key: String,
    val label: String,
    val placeholder: String = "",
    val secret: Boolean = false,
    val copyable: Boolean = true,
    val isPassword: Boolean = false,
    val isUrl: Boolean = false,
    val isCardNumber: Boolean = false,
)

object VaultSchemas {
    val LOGIN_FIELDS = listOf(
        VaultFieldSpec("url", "Website / App URL", "https://example.com", isUrl = true),
        VaultFieldSpec("username", "Username / Email / Phone", "name@example.com"),
        VaultFieldSpec("password", "Password", "Enter or generate password", secret = true, isPassword = true),
        VaultFieldSpec("totpSecret", "2FA / Recovery Info", "Backup codes or authenticator note", secret = true),
    )

    val BANK_FIELDS = listOf(
        VaultFieldSpec("bankName", "Bank Name", "e.g., HDFC Bank, Chase"),
        VaultFieldSpec("accountHolder", "Account Holder", "Full name on account"),
        VaultFieldSpec("accountType", "Account Type", "Savings / Current / Salary / NRE"),
        VaultFieldSpec("accountNumber", "Account Number", "Full account number", secret = true),
        VaultFieldSpec("ifsc", "IFSC / Routing / Sort Code", "e.g., HDFC0001234"),
        VaultFieldSpec("micr", "MICR No.", "9-digit MICR code"),
        VaultFieldSpec("swift", "SWIFT / BIC Code", "Optional international code"),
        VaultFieldSpec("branch", "Branch", "Branch name or city"),
        VaultFieldSpec("branchCode", "PR Code / Branch Code", "Branch or PR code"),
        VaultFieldSpec("branchPhone", "Branch Phone / Helpline", "Branch phone or RM contact"),
        VaultFieldSpec("customerId", "Customer ID / CIF / CRN", "Login / CIF ID"),
        VaultFieldSpec("netbankingPassword", "I-Banking / NetBanking Password", "Online login password", secret = true, isPassword = true),
        VaultFieldSpec("transactionPassword", "Transaction / Profile Password", "Optional transaction password", secret = true, isPassword = true),
        VaultFieldSpec("upiPin", "UPI PIN / MPIN", "4 or 6 digit PIN", secret = true),
        VaultFieldSpec("atmPin", "Debit / ATM PIN", "4 digit PIN", secret = true),
        VaultFieldSpec("rmContact", "RM / Additional Contact", "Optional RM phone or email"),
    )

    val CARD_FIELDS = listOf(
        VaultFieldSpec("cardCategory", "Card Type", "Credit Card / Debit Card / Forex"),
        VaultFieldSpec("network", "Network", "Visa / Mastercard / RuPay / Amex"),
        VaultFieldSpec("bankName", "Issuing Bank", "e.g., ICICI, Amex, Citi"),
        VaultFieldSpec("cardholderName", "Holder (Name on Card)", "Cardholder full name"),
        VaultFieldSpec("cardNumber", "Card Number", "1234 5678 9012 3456", secret = true, isCardNumber = true),
        VaultFieldSpec("expiry", "Expiration (MM/YY)", "08/29"),
        VaultFieldSpec("cvv", "Security Code (CVV)", "3 or 4 digits", secret = true),
        VaultFieldSpec("pin", "Card / ATM PIN", "4 digit PIN", secret = true),
        VaultFieldSpec("paymentLimitInternet", "Payment Limit (Internet)", "Online / e-commerce limit"),
        VaultFieldSpec("paymentLimitShop", "Payment Limit (Shop / POS)", "Retail / tap / swipe limit"),
        VaultFieldSpec("creditLimit", "Credit Limit", "e.g., ₹5,00,000"),
        VaultFieldSpec("branchCode", "Branch Code", "Issuing branch code"),
        VaultFieldSpec("billingDay", "Statement / Due Date", "e.g., Bill 12th, Due 2nd"),
        VaultFieldSpec("customerCare", "Helpline / Block Number", "24x7 card support number"),
    )

    val IDENTITY_FIELDS = listOf(
        VaultFieldSpec("idNumber", "Code / ID Number", "Secret code or document number", secret = true),
        VaultFieldSpec("docType", "Document / Code Type", "Code / PIN / PAN / Aadhaar / Passport / License"),
        VaultFieldSpec("holderName", "Full Name", "Name as printed on document"),
        VaultFieldSpec("issuingAuthority", "Issuing Authority / Country", "e.g., Govt of India, US Dept of State"),
        VaultFieldSpec("issueDate", "Issue Date", "YYYY-MM-DD"),
        VaultFieldSpec("expiryDate", "Expiry Date", "YYYY-MM-DD (if applicable)"),
    )

    val NOTE_FIELDS = emptyList<VaultFieldSpec>()

    fun fieldsFor(type: VaultItemType): List<VaultFieldSpec> = when (type) {
        VaultItemType.LOGIN -> LOGIN_FIELDS
        VaultItemType.BANK -> BANK_FIELDS
        VaultItemType.CARD -> CARD_FIELDS
        VaultItemType.IDENTITY -> IDENTITY_FIELDS
        VaultItemType.NOTE -> NOTE_FIELDS
    }
}

data class VaultCustomField(
    val id: String = UUID.randomUUID().toString(),
    val label: String,
    val value: String,
    val secret: Boolean = false,
)

data class VaultItem(
    val id: String = UUID.randomUUID().toString(),
    val type: VaultItemType,
    val title: String,
    val subtitle: String = "",
    val favorite: Boolean = false,
    val tags: List<String> = emptyList(),
    val fields: Map<String, String> = emptyMap(),
    val customFields: List<VaultCustomField> = emptyList(),
    val notes: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
) {
    /** Best one-line summary shown in list cards without exposing secrets. */
    fun displaySubtitle(): String {
        if (subtitle.isNotBlank()) return subtitle
        return when (type) {
            VaultItemType.LOGIN -> fields["username"]?.takeIf { it.isNotBlank() }
                ?: fields["url"]?.removePrefix("https://")?.removePrefix("http://")?.trimEnd('/')?.takeIf { it.isNotBlank() }
                ?: "Website login"
            VaultItemType.BANK -> listOfNotNull(
                fields["bankName"]?.takeIf { it.isNotBlank() },
                fields["accountNumber"]?.filter { it.isDigit() }?.takeLast(4)?.takeIf { it.isNotEmpty() }?.let { "•••• $it" },
            ).joinToString(" · ").ifBlank { fields["accountType"].orEmpty().ifBlank { "Bank account" } }
            VaultItemType.CARD -> listOfNotNull(
                fields["bankName"]?.takeIf { it.isNotBlank() } ?: fields["network"]?.takeIf { it.isNotBlank() },
                fields["cardNumber"]?.filter { it.isDigit() }?.takeLast(4)?.takeIf { it.isNotEmpty() }?.let { "•••• $it" },
                fields["expiry"]?.takeIf { it.isNotBlank() },
            ).joinToString(" · ").ifBlank { fields["cardCategory"].orEmpty().ifBlank { "Card" } }
            VaultItemType.IDENTITY -> listOfNotNull(
                fields["docType"]?.takeIf { it.isNotBlank() },
                fields["idNumber"]?.trim()?.takeLast(4)?.takeIf { it.isNotEmpty() }?.let { "•••• $it" },
            ).joinToString(" · ").ifBlank { "ID & document" }
            VaultItemType.NOTE -> notes.lineSequence().firstOrNull { it.isNotBlank() }?.take(60)
                ?: if (customFields.isNotEmpty()) "${customFields.size} custom ${if (customFields.size == 1) "field" else "fields"}" else "Secure note"
        }
    }

    /** Formats a masked representation for a secret field value. */
    fun matchesQuery(rawQuery: String): Boolean {
        val q = rawQuery.trim().lowercase()
        if (q.isEmpty()) return true
        if (title.lowercase().contains(q)) return true
        if (subtitle.lowercase().contains(q)) return true
        if (type.label.lowercase().contains(q) || type.singular.lowercase().contains(q)) return true
        if (tags.any { it.lowercase().contains(q) }) return true
        if (notes.lowercase().contains(q)) return true
        // Search non-secret fields and custom field labels
        val specsByKey = VaultSchemas.fieldsFor(type).associateBy { it.key }
        if (fields.any { (k, v) -> !(specsByKey[k]?.secret ?: false) && v.lowercase().contains(q) }) return true
        if (customFields.any { cf -> cf.label.lowercase().contains(q) || (!cf.secret && cf.value.lowercase().contains(q)) }) return true
        // Also allow searching last 4 digits of card or bank account
        val digitsOnly = q.filter { it.isDigit() }
        if (digitsOnly.length in 2..4) {
            val cardLast4 = fields["cardNumber"]?.filter { it.isDigit() }?.takeLast(4).orEmpty()
            val acctLast4 = fields["accountNumber"]?.filter { it.isDigit() }?.takeLast(4).orEmpty()
            if (cardLast4.contains(digitsOnly) || acctLast4.contains(digitsOnly)) return true
        }
        return false
    }
}

object VaultCodec {
    const val VERSION = 1

    fun write(items: List<VaultItem>): String {
        val root = JSONObject()
        root.put("vaultVersion", VERSION)
        val arr = JSONArray()
        items.sortedWith(compareByDescending<VaultItem> { it.favorite }.thenByDescending { it.updatedAt }).forEach { item ->
            val obj = JSONObject()
            obj.put("id", item.id)
            obj.put("type", item.type.name)
            obj.put("title", item.title)
            obj.put("subtitle", item.subtitle)
            obj.put("favorite", item.favorite)
            val tagsArr = JSONArray()
            item.tags.forEach { t -> if (t.isNotBlank()) tagsArr.put(t.trim()) }
            obj.put("tags", tagsArr)

            val fieldsObj = JSONObject()
            item.fields.forEach { (k, v) ->
                if (k.isNotBlank() && v.isNotEmpty()) fieldsObj.put(k, v)
            }
            obj.put("fields", fieldsObj)

            val customArr = JSONArray()
            item.customFields.forEach { cf ->
                if (cf.label.isNotBlank() || cf.value.isNotEmpty()) {
                    customArr.put(
                        JSONObject()
                            .put("id", cf.id)
                            .put("label", cf.label)
                            .put("value", cf.value)
                            .put("secret", cf.secret)
                    )
                }
            }
            obj.put("customFields", customArr)
            obj.put("notes", item.notes)
            obj.put("createdAt", item.createdAt)
            obj.put("updatedAt", item.updatedAt)
            arr.put(obj)
        }
        root.put("items", arr)
        return root.toString()
    }

    fun read(raw: String): List<VaultItem> {
        if (raw.isBlank()) return emptyList()
        val root = JSONObject(raw)
        val arr = root.optJSONArray("items") ?: return emptyList()
        val out = ArrayList<VaultItem>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id").trim().ifEmpty { UUID.randomUUID().toString() }
            val type = VaultItemType.from(o.optString("type"))
            val title = o.optString("title").trim()
            if (title.isEmpty()) continue
            val subtitle = o.optString("subtitle", "")
            val favorite = o.optBoolean("favorite", false)

            val tags = buildList {
                val ta = o.optJSONArray("tags")
                if (ta != null) {
                    for (j in 0 until ta.length()) {
                        val s = ta.optString(j).trim()
                        if (s.isNotEmpty()) add(s)
                    }
                }
            }

            val fields = LinkedHashMap<String, String>()
            val fo = o.optJSONObject("fields")
            if (fo != null) {
                val keys = fo.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = fo.optString(k, "")
                    if (v.isNotEmpty()) fields[k] = v
                }
            }

            val customFields = buildList {
                val ca = o.optJSONArray("customFields")
                if (ca != null) {
                    for (j in 0 until ca.length()) {
                        val co = ca.optJSONObject(j) ?: continue
                        val label = co.optString("label", "").trim()
                        val value = co.optString("value", "")
                        if (label.isNotEmpty() || value.isNotEmpty()) {
                            add(
                                VaultCustomField(
                                    id = co.optString("id").trim().ifEmpty { UUID.randomUUID().toString() },
                                    label = label,
                                    value = value,
                                    secret = co.optBoolean("secret", false),
                                )
                            )
                        }
                    }
                }
            }

            val notes = o.optString("notes", "")
            val createdAt = o.optLong("createdAt", System.currentTimeMillis()).takeIf { it > 0L } ?: System.currentTimeMillis()
            val updatedAt = o.optLong("updatedAt", createdAt).takeIf { it > 0L } ?: createdAt

            out.add(
                VaultItem(
                    id = id,
                    type = type,
                    title = title,
                    subtitle = subtitle,
                    favorite = favorite,
                    tags = tags,
                    fields = fields,
                    customFields = customFields,
                    notes = notes,
                    createdAt = createdAt,
                    updatedAt = updatedAt,
                )
            )
        }
        return out.sortedWith(compareByDescending<VaultItem> { it.favorite }.thenByDescending { it.updatedAt })
    }

    /** Formats a card number into groups of 4 digits (or 4-6-5 for 15-digit Amex). */
    fun formatCardNumber(raw: String): String {
        val digits = raw.filter { it.isDigit() }
        if (digits.isEmpty()) return raw
        if (digits.length == 15) {
            return "${digits.substring(0, 4)} ${digits.substring(4, 10)} ${digits.substring(10)}"
        }
        return digits.chunked(4).joinToString(" ")
    }

    /** Masks a secret value, optionally preserving last 4 characters for card/account numbers. */
    fun maskSecret(raw: String, keepLast4: Boolean = false): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        if (keepLast4) {
            val digits = trimmed.filter { it.isDigit() }
            if (digits.length >= 6) {
                return "•••• •••• •••• ${digits.takeLast(4)}"
            }
            if (trimmed.length >= 6) {
                return "••••••${trimmed.takeLast(4)}"
            }
        }
        return "•".repeat(trimmed.length.coerceIn(6, 14))
    }

    private val rng = SecureRandom()

    /** Generates a cryptographically strong random password. */
    fun generatePassword(
        length: Int = 16,
        upper: Boolean = true,
        lower: Boolean = true,
        digits: Boolean = true,
        symbols: Boolean = true,
    ): String {
        val u = "ABCDEFGHJKLMNPQRSTUVWXYZ"
        val l = "abcdefghijkmnopqrstuvwxyz"
        val d = "23456789"
        val s = "!@#\$%^&*-_=+?"
        val pools = buildList {
            if (upper) add(u)
            if (lower) add(l)
            if (digits) add(d)
            if (symbols) add(s)
        }.ifEmpty { listOf(u, l, d) }

        val targetLen = length.coerceIn(8, 48)
        val chars = ArrayList<Char>(targetLen)
        // Guarantee at least one char from each selected pool
        for (pool in pools) {
            if (chars.size < targetLen) {
                chars.add(pool[rng.nextInt(pool.length)])
            }
        }
        val all = pools.joinToString("")
        while (chars.size < targetLen) {
            chars.add(all[rng.nextInt(all.length)])
        }
        // Fisher-Yates shuffle using SecureRandom
        for (i in chars.lastIndex downTo 1) {
            val j = rng.nextInt(i + 1)
            val tmp = chars[i]
            chars[i] = chars[j]
            chars[j] = tmp
        }
        return chars.joinToString("")
    }
}

/**
 * Local offline-first store for Kosh Vault items (`filesDir/kosh_vault.json`),
 * shared across all currency workspaces and kept in sync with Firestore via [CloudSync].
 */
class VaultStore(context: Context) {
    private val file = File(context.applicationContext.filesDir, "kosh_vault.json")
    private val lock = Any()

    /** Set when the file was found unencrypted (written by an older version) and must be rewritten encrypted. */
    private var plainOnDisk = false

    private val _items = MutableStateFlow(loadFromDisk())
    val items: StateFlow<List<VaultItem>> = _items.asStateFlow()

    init {
        if (plainOnDisk) synchronized(lock) { writeToDisk(_items.value) }
    }

    /** The file is encrypted with this phone's Keystore key (see [DeviceCipher]); older plain files are still read. */
    private fun loadFromDisk(): List<VaultItem> = synchronized(lock) {
        if (!file.exists()) return emptyList()
        val text = runCatching { file.readText() }.getOrNull() ?: return emptyList()
        if (DeviceCipher.isEncrypted(text)) {
            runCatching { VaultCodec.read(String(DeviceCipher.decrypt(text), Charsets.UTF_8)) }.getOrElse {
                // The Keystore key is gone (it never survives a move to another phone). Set the file aside
                // instead of overwriting it, and start empty; the vault comes back from the cloud or a backup.
                file.renameTo(File(file.parentFile, "kosh_vault.unreadable-${System.currentTimeMillis()}.json"))
                emptyList()
            }
        } else {
            plainOnDisk = text.isNotBlank()
            runCatching { VaultCodec.read(text) }.getOrDefault(emptyList())
        }
    }

    private fun writeToDisk(list: List<VaultItem>) {
        val sorted = list.sortedWith(compareByDescending<VaultItem> { it.favorite }.thenByDescending { it.updatedAt })
        val json = VaultCodec.write(sorted)
        // Only if the Keystore cannot be used at all is the vault written as it is (still in app-private storage).
        val content = runCatching { DeviceCipher.encrypt(json.toByteArray(Charsets.UTF_8)) }.getOrDefault(json)
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(content)
        if (!tmp.renameTo(file)) {
            file.writeText(content)
            tmp.delete()
        }
        plainOnDisk = false
        _items.value = sorted
    }

    fun snapshotJson(): String = synchronized(lock) { VaultCodec.write(_items.value) }

    fun itemsNow(): List<VaultItem> = _items.value

    fun upsert(item: VaultItem): List<VaultItem> = synchronized(lock) {
        val now = System.currentTimeMillis()
        val existing = _items.value.firstOrNull { it.id == item.id }
        val updated = item.copy(
            createdAt = existing?.createdAt ?: item.createdAt.takeIf { it > 0L } ?: now,
            updatedAt = now,
        )
        val next = _items.value.filterNot { it.id == updated.id } + updated
        writeToDisk(next)
        _items.value
    }

    fun delete(id: String): List<VaultItem> = synchronized(lock) {
        val next = _items.value.filterNot { it.id == id }
        writeToDisk(next)
        _items.value
    }

    fun toggleFavorite(id: String): List<VaultItem> = synchronized(lock) {
        val now = System.currentTimeMillis()
        val next = _items.value.map {
            if (it.id == id) it.copy(favorite = !it.favorite, updatedAt = now) else it
        }
        writeToDisk(next)
        _items.value
    }

    fun replaceAll(items: List<VaultItem>) = synchronized(lock) {
        writeToDisk(items)
    }

    /** Merges imported items by ID or natural key (type + normalized title + primary identifier). */
    fun mergeImport(imported: List<VaultItem>): Pair<Int, Int> = synchronized(lock) {
        val current = _items.value.toMutableList()
        var added = 0
        var updated = 0
        val now = System.currentTimeMillis()
        for (inc in imported) {
            val byIdIdx = current.indexOfFirst { it.id == inc.id }
            val matchIdx = if (byIdIdx >= 0) {
                byIdIdx
            } else {
                val incKey = naturalKey(inc)
                current.indexOfFirst { naturalKey(it) == incKey }
            }
            if (matchIdx >= 0) {
                val prev = current[matchIdx]
                val mergedFields = LinkedHashMap(prev.fields).apply { putAll(inc.fields) }
                val mergedCustom = (prev.customFields + inc.customFields).distinctBy {
                    it.label.trim().lowercase() to it.value.trim()
                }
                val mergedTags = (prev.tags + inc.tags).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                current[matchIdx] = prev.copy(
                    title = inc.title,
                    subtitle = inc.subtitle.ifBlank { prev.subtitle },
                    favorite = prev.favorite || inc.favorite,
                    tags = mergedTags,
                    fields = mergedFields,
                    customFields = mergedCustom,
                    notes = inc.notes.ifBlank { prev.notes },
                    updatedAt = maxOf(now, inc.updatedAt),
                )
                updated++
            } else {
                current.add(inc.copy(updatedAt = inc.updatedAt.takeIf { it > 0L } ?: now))
                added++
            }
        }
        if (added > 0 || updated > 0) writeToDisk(current)
        added to updated
    }

    private fun naturalKey(item: VaultItem): String {
        val normTitle = item.title.trim().lowercase()
        val discriminator = when (item.type) {
            VaultItemType.LOGIN -> item.fields["username"].orEmpty().trim().lowercase()
            VaultItemType.BANK -> item.fields["accountNumber"].orEmpty().filter { it.isDigit() }
            VaultItemType.CARD -> item.fields["cardNumber"].orEmpty().filter { it.isDigit() }
            VaultItemType.IDENTITY -> item.fields["docType"].orEmpty().trim().lowercase()
            VaultItemType.NOTE -> ""
        }
        return "${item.type.name}|$normTitle|$discriminator"
    }

    fun wipe() = synchronized(lock) {
        writeToDisk(emptyList())
    }
}

/**
 * Finds and safely merges duplicate [VaultItem] entries without losing fields, tags, custom fields,
 * favorites, or notes. Flags groups whose copies contain conflicting passwords/PINs so the user can review them.
 */
object VaultDedup {
    private val SECRET_CONFLICT_KEYS = setOf(
        "password", "netbankingPassword", "transactionPassword", "upiPin", "atmPin", "pin", "cvv",
    )

    data class DuplicateGroup(
        val key: String,
        val items: List<VaultItem>,
        val merged: VaultItem,
        val hasPasswordConflict: Boolean,
    ) {
        val removeCount: Int get() = (items.size - 1).coerceAtLeast(0)
    }

    private fun norm(s: String?): String =
        s.orEmpty().trim().lowercase().replace(Regex("\\s+"), " ")

    private fun hostOf(url: String?): String {
        val raw = url.orEmpty().trim().lowercase()
        if (raw.isEmpty()) return ""
        val noScheme = raw.removePrefix("https://").removePrefix("http://").removePrefix("www.")
        return noScheme.substringBefore('/').substringBefore('?').substringBefore('#').trim()
    }

    fun dedupKey(item: VaultItem): String {
        val titleNorm = norm(item.title)
        return when (item.type) {
            VaultItemType.LOGIN -> {
                val user = norm(item.fields["username"])
                val host = hostOf(item.fields["url"])
                when {
                    host.isNotEmpty() && user.isNotEmpty() -> "LOGIN:h:$host|$user"
                    user.isNotEmpty() -> "LOGIN:t:$titleNorm|$user"
                    else -> "LOGIN:t:$titleNorm"
                }
            }
            VaultItemType.BANK -> {
                val digits = item.fields["accountNumber"].orEmpty().filter { it.isDigit() }
                if (digits.length >= 4) "BANK:n:$digits"
                else "BANK:t:$titleNorm|${norm(item.fields["bankName"])}"
            }
            VaultItemType.CARD -> {
                val digits = item.fields["cardNumber"].orEmpty().filter { it.isDigit() }
                if (digits.length >= 4) "CARD:n:$digits"
                else "CARD:t:$titleNorm|${norm(item.fields["bankName"])}"
            }
            VaultItemType.IDENTITY -> {
                val idNorm = item.fields["idNumber"].orEmpty().replace(Regex("\\s+"), "").lowercase()
                if (idNorm.isNotEmpty()) "IDENTITY:n:$idNorm"
                else "IDENTITY:t:$titleNorm|${norm(item.fields["docType"])}"
            }
            VaultItemType.NOTE -> "NOTE:t:$titleNorm"
        }
    }

    private fun richness(item: VaultItem): Int =
        item.fields.values.count { it.isNotBlank() } +
            item.customFields.size +
            (if (item.notes.isNotBlank()) 1 else 0) +
            item.tags.size

    fun findGroups(items: List<VaultItem>): List<DuplicateGroup> {
        return items.groupBy(::dedupKey)
            .filterValues { it.size > 1 }
            .map { (key, group) ->
                val ordered = group.sortedWith(
                    compareByDescending<VaultItem> { it.updatedAt }
                        .thenByDescending { richness(it) }
                )
                val keeper = ordered.first()
                val mergedFields = LinkedHashMap<String, String>()
                // Fill from older copies first, then let the newest keeper win on non-blank keys
                ordered.asReversed().forEach { item ->
                    item.fields.forEach { (k, v) -> if (v.isNotBlank()) mergedFields[k] = v }
                }
                val mergedCustom = ordered.flatMap { it.customFields }.distinctBy {
                    it.label.trim().lowercase() to it.value.trim()
                }
                val mergedTags = ordered.flatMap { it.tags }.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                val noteParts = mutableListOf<String>()
                ordered.forEach { item ->
                    val n = item.notes.trim()
                    if (n.isNotEmpty() && noteParts.none { it.contains(n, ignoreCase = true) }) {
                        noteParts += n
                    }
                }
                val conflict = SECRET_CONFLICT_KEYS.any { k ->
                    ordered.mapNotNull { it.fields[k]?.trim()?.takeIf { v -> v.isNotEmpty() } }.distinct().size > 1
                }
                val merged = keeper.copy(
                    subtitle = ordered.firstNotNullOfOrNull { it.subtitle.trim().takeIf { s -> s.isNotEmpty() } }.orEmpty(),
                    favorite = ordered.any { it.favorite },
                    tags = mergedTags,
                    fields = mergedFields,
                    customFields = mergedCustom,
                    notes = noteParts.joinToString("\n---\n"),
                    createdAt = ordered.minOf { it.createdAt },
                    updatedAt = maxOf(System.currentTimeMillis(), ordered.maxOf { it.updatedAt }),
                )
                DuplicateGroup(key, ordered, merged, conflict)
            }
            .sortedByDescending { it.removeCount }
    }

    fun applyRemoval(all: List<VaultItem>, groupsToMerge: List<DuplicateGroup>): List<VaultItem> {
        if (groupsToMerge.isEmpty()) return all
        val removeIds = HashSet<String>()
        val replacements = HashMap<String, VaultItem>()
        for (g in groupsToMerge) {
            replacements[g.merged.id] = g.merged
            for (item in g.items) {
                if (item.id != g.merged.id) removeIds += item.id
            }
        }
        return all.mapNotNull { item ->
            if (item.id in removeIds) null else replacements[item.id] ?: item
        }
    }
}
