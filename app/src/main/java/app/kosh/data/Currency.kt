package app.kosh.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * One isolated currency workspace. INR uses the existing `kosh.db` and Indian numbering (L/Cr);
 * USD and any user-added custom currencies each get their own Room database and proofs folder.
 */
data class CurrencySpec(
    val code: String,
    val symbol: String,
    val name: String,
    val indianGrouping: Boolean = false,
    val custom: Boolean = false,
) {
    val dbName: String get() = if (code == INR.code) "kosh.db" else "kosh_${code.uppercase(Locale.ENGLISH)}.db"
    val proofsDirName: String get() = if (code == INR.code) "proofs" else "proofs_${code.uppercase(Locale.ENGLISH)}"

    companion object {
        val INR = CurrencySpec("INR", "₹", "Indian Rupee", indianGrouping = true, custom = false)
        val USD = CurrencySpec("USD", "$", "US Dollar", indianGrouping = false, custom = false)
        val BUILT_IN = listOf(INR, USD)
    }
}

/** Process-wide active currency used by non-Composable formatters (notifications, exports, widget). */
object ActiveCurrency {
    @Volatile
    var current: CurrencySpec = CurrencySpec.INR
}

/** Persists the active currency code and any user-defined custom currencies in SharedPreferences. */
object CurrencyStore {
    private const val PREFS = "kosh"
    private const val KEY_ACTIVE = "currency.active"
    private const val KEY_CUSTOM = "currencies.custom"

    fun loadAll(context: Context): List<CurrencySpec> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_CUSTOM, null) ?: return CurrencySpec.BUILT_IN
        val custom = runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val code = o.optString("code").trim().uppercase(Locale.ENGLISH)
                    val sym = o.optString("symbol").trim()
                    val name = o.optString("name").trim().ifEmpty { code }
                    if (code.length in 2..5 && sym.isNotEmpty() && code != "INR" && code != "USD") {
                        add(CurrencySpec(code, sym, name, indianGrouping = false, custom = true))
                    }
                }
            }
        }.getOrDefault(emptyList())
        return CurrencySpec.BUILT_IN + custom
    }

    fun loadActive(context: Context): CurrencySpec {
        val all = loadAll(context)
        val code = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_ACTIVE, CurrencySpec.INR.code)
        return all.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: CurrencySpec.INR
    }

    fun saveActive(context: Context, code: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_ACTIVE, code.uppercase(Locale.ENGLISH)).apply()
    }

    fun addCustom(context: Context, code: String, symbol: String, name: String): List<CurrencySpec> {
        val cleanCode = code.trim().uppercase(Locale.ENGLISH).filter { it.isLetter() }.take(5)
        val cleanSymbol = symbol.trim().take(4).ifEmpty { cleanCode }
        val cleanName = name.trim().ifEmpty { cleanCode }
        val existing = loadAll(context).filter { it.custom && !it.code.equals(cleanCode, ignoreCase = true) }
        val next = if (cleanCode.length >= 2 && cleanCode != "INR" && cleanCode != "USD") {
            existing + CurrencySpec(cleanCode, cleanSymbol, cleanName, indianGrouping = false, custom = true)
        } else existing
        saveCustom(context, next)
        return CurrencySpec.BUILT_IN + next
    }

    fun removeCustom(context: Context, code: String): List<CurrencySpec> {
        val next = loadAll(context).filter { it.custom && !it.code.equals(code, ignoreCase = true) }
        saveCustom(context, next)
        return CurrencySpec.BUILT_IN + next
    }

    private fun saveCustom(context: Context, list: List<CurrencySpec>) {
        val arr = JSONArray()
        list.forEach { c ->
            arr.put(JSONObject().put("code", c.code).put("symbol", c.symbol).put("name", c.name))
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_CUSTOM, arr.toString()).apply()
    }
}
