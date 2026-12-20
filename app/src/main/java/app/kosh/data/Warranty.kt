package app.kosh.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * A receipt or warranty file attached to a [Txn] (PDF or compressed JPEG from JPG/PNG/HEIC).
 * Stored locally in the app's proofs folder under [id], and synced lazily to Firestore `kosh_files/{id}`.
 */
data class ReceiptAttachment(
    val id: String,
    val name: String,
    val mimeType: String,
    val sizeBytes: Long = 0L,
) {
    val isPdf: Boolean get() = mimeType.equals("application/pdf", ignoreCase = true) || id.endsWith(".pdf", ignoreCase = true)
}

/**
 * Optional warranty & receipt bundle attached to a [Txn] (stored as JSON in [Txn.warranty]).
 * Kept null on normal transactions so everyday entry stays fast and uncluttered.
 */
data class WarrantyInfo(
    /** Manufacturer warranty expiry date in yyyy-MM-dd format. */
    val expiryDate: String? = null,
    /** Optional extended warranty / AppleCare / AMC expiry date in yyyy-MM-dd format. */
    val extendedExpiryDate: String? = null,
    val brandModel: String = "",
    val serialNumber: String = "",
    val supportContact: String = "",
    val notes: String = "",
    val attachments: List<ReceiptAttachment> = emptyList(),
) {
    fun isEmpty(): Boolean =
        expiryDate.isNullOrBlank() &&
            extendedExpiryDate.isNullOrBlank() &&
            brandModel.isBlank() &&
            serialNumber.isBlank() &&
            supportContact.isBlank() &&
            notes.isBlank() &&
            attachments.isEmpty()

    /** The latest active coverage date (extended if later than manufacturer expiry). */
    fun effectiveExpiry(): LocalDate? {
        val a = expiryDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val b = extendedExpiryDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        return when {
            a != null && b != null -> if (b.isAfter(a)) b else a
            else -> a ?: b
        }
    }

    fun daysUntilExpiry(today: LocalDate = LocalDate.now()): Long? =
        effectiveExpiry()?.let { ChronoUnit.DAYS.between(today, it) }

    fun shortBadge(today: LocalDate = LocalDate.now()): String? {
        val exp = effectiveExpiry()
        val days = exp?.let { ChronoUnit.DAYS.between(today, it) }
        return when {
            days != null && days < 0 -> "🛡️ Warranty expired"
            days != null && days == 0L -> "🛡️ Warranty ends today"
            days != null && days <= 60 -> "🛡️ Warranty · ${days}d left"
            exp != null -> "🛡️ Warranty · ${exp.format(SHORT_MONTH_YEAR)}"
            attachments.isNotEmpty() -> "📄 ${attachments.size} ${if (attachments.size == 1) "receipt" else "receipts"}"
            brandModel.isNotBlank() || serialNumber.isNotBlank() -> "🛡️ Warranty"
            else -> null
        }
    }

    companion object {
        private val SHORT_MONTH_YEAR = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH)
    }
}

object WarrantyCodec {
    fun parse(raw: String?): WarrantyInfo? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val o = JSONObject(raw)
            val arr = o.optJSONArray("attachments")
            val files = buildList {
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val f = arr.optJSONObject(i) ?: continue
                        val id = f.optString("id").trim()
                        if (id.isEmpty()) continue
                        add(
                            ReceiptAttachment(
                                id = id,
                                name = f.optString("name").ifBlank { id },
                                mimeType = f.optString("mimeType").ifBlank {
                                    if (id.endsWith(".pdf", true)) "application/pdf" else "image/jpeg"
                                },
                                sizeBytes = f.optLong("sizeBytes", 0L),
                            )
                        )
                    }
                }
            }
            WarrantyInfo(
                expiryDate = o.optString("expiryDate").takeIf { it.isNotBlank() },
                extendedExpiryDate = o.optString("extendedExpiryDate").takeIf { it.isNotBlank() },
                brandModel = o.optString("brandModel", ""),
                serialNumber = o.optString("serialNumber", ""),
                supportContact = o.optString("supportContact", ""),
                notes = o.optString("notes", ""),
                attachments = files,
            ).takeUnless { it.isEmpty() }
        }.getOrNull()
    }

    fun write(info: WarrantyInfo?): String? {
        if (info == null || info.isEmpty()) return null
        val o = JSONObject()
        info.expiryDate?.takeIf { it.isNotBlank() }?.let { o.put("expiryDate", it.trim()) }
        info.extendedExpiryDate?.takeIf { it.isNotBlank() }?.let { o.put("extendedExpiryDate", it.trim()) }
        if (info.brandModel.isNotBlank()) o.put("brandModel", info.brandModel.trim())
        if (info.serialNumber.isNotBlank()) o.put("serialNumber", info.serialNumber.trim())
        if (info.supportContact.isNotBlank()) o.put("supportContact", info.supportContact.trim())
        if (info.notes.isNotBlank()) o.put("notes", info.notes.trim())
        if (info.attachments.isNotEmpty()) {
            o.put(
                "attachments",
                JSONArray().apply {
                    info.attachments.forEach { f ->
                        put(
                            JSONObject()
                                .put("id", f.id)
                                .put("name", f.name)
                                .put("mimeType", f.mimeType)
                                .put("sizeBytes", f.sizeBytes)
                        )
                    }
                }
            )
        }
        return o.toString()
    }
}

fun Txn.warrantyInfo(): WarrantyInfo? = WarrantyCodec.parse(warranty)
