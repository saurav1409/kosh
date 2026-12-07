package app.kosh

import android.app.Application
import app.kosh.data.ActiveCurrency
import app.kosh.data.CloudSync
import app.kosh.data.CurrencySpec
import app.kosh.data.CurrencyStore
import app.kosh.data.KoshDb
import app.kosh.data.Repo
import app.kosh.data.VaultStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

class KoshApp : Application() {
    private val repos = ConcurrentHashMap<String, Repo>()

    private val _allCurrencies = MutableStateFlow(CurrencySpec.BUILT_IN)
    val allCurrencies: StateFlow<List<CurrencySpec>> = _allCurrencies.asStateFlow()

    private val _activeCurrency = MutableStateFlow(CurrencySpec.INR)
    val activeCurrency: StateFlow<CurrencySpec> = _activeCurrency.asStateFlow()

    /** The Repo for whichever currency workspace is currently open in the UI. */
    val repo: Repo get() = repoFor(_activeCurrency.value.code)

    /** Returns (lazily opening) the isolated [Repo] for a given currency code. */
    fun repoFor(code: String): Repo {
        val norm = code.uppercase(Locale.ENGLISH)
        val spec = _allCurrencies.value.firstOrNull { it.code == norm } ?: CurrencySpec.INR
        return repos.computeIfAbsent(spec.code) {
            Repo(KoshDb.open(this, spec.dbName), File(filesDir, spec.proofsDirName))
        }
    }

    fun selectCurrency(code: String) {
        val norm = code.uppercase(Locale.ENGLISH)
        val spec = _allCurrencies.value.firstOrNull { it.code == norm } ?: CurrencySpec.INR
        CurrencyStore.saveActive(this, spec.code)
        ActiveCurrency.current = spec
        _activeCurrency.value = spec
        scope.launch {
            val r = repoFor(spec.code)
            r.seed()
            r.postRecurring()
            runCatching { KoshWidget.refresh(this@KoshApp) }
        }
    }

    fun addCustomCurrency(code: String, symbol: String, name: String, switchTo: Boolean = true): CurrencySpec? {
        val cleanCode = code.trim().uppercase(Locale.ENGLISH).filter { it.isLetter() }.take(5)
        if (cleanCode.length < 2) return null
        val updated = CurrencyStore.addCustom(this, cleanCode, symbol, name)
        _allCurrencies.value = updated
        val spec = updated.firstOrNull { it.code == cleanCode } ?: return null
        if (switchTo) selectCurrency(spec.code)
        return spec
    }

    fun removeCustomCurrency(code: String) {
        val norm = code.uppercase(Locale.ENGLISH)
        if (norm == CurrencySpec.INR.code || norm == CurrencySpec.USD.code) return
        val updated = CurrencyStore.removeCustom(this, norm)
        _allCurrencies.value = updated
        if (_activeCurrency.value.code == norm) selectCurrency(CurrencySpec.INR.code)
    }

    /** Outlives any screen; used by the SMS receiver and notification listener. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Local offline-first store for critical Vault data (logins, banks, cards, IDs, notes). */
    val vaultStore: VaultStore by lazy { VaultStore(this) }

    /** Offline-first two-way Firebase Cloud Sync for the desktop web app. */
    val cloudSync: CloudSync by lazy { CloudSync(this, scope) }

    override fun onCreate() {
        super.onCreate()
        val loadedAll = CurrencyStore.loadAll(this)
        val loadedActive = CurrencyStore.loadActive(this)
        _allCurrencies.value = loadedAll
        _activeCurrency.value = loadedActive
        ActiveCurrency.current = loadedActive
        cloudSync.start()

        scope.launch {
            for (cur in loadedAll) {
                val r = repoFor(cur.code)
                r.seed()
                r.postRecurring()
                runCatching { r.refreshMissed(); r.refreshPending() }
                runCatching { r.sweepPhotos() }
            }
            // Catch any SMS across all configured currencies that arrived during OEM Doze/battery-saver pauses.
            runCatching { app.kosh.capture.SmsScanner.catchUp(this@KoshApp) }
        }
        ReminderWorker.schedule(this)
    }

    /**
     * One backup file holding every currency and the vault. The vault goes in sealed with the vault
     * passphrase; without a passphrase it is left out (the second value is false when that happened).
     */
    suspend fun fullBackupJson(): Pair<String, Boolean> {
        val workspaces = allCurrencies.value.map { app.kosh.data.WorkspaceBackup(it, repoFor(it.code).exportContent()) }
        val items = vaultStore.itemsNow()
        val vault = if (items.isEmpty()) null else cloudSync.sealedVault(items)
        return app.kosh.data.Backup.writeFull(app.kosh.data.FullBackup(workspaces, vault)) to (items.isEmpty() || vault != null)
    }

    /** What to add to a "backup saved" message when the vault had to be left out. */
    fun vaultNote(vaultIncluded: Boolean) =
        if (vaultIncluded) "" else ". Vault not included: set a vault passphrase in Settings to back it up"

    /**
     * Restores a full backup: each currency in the file replaces that currency's data here (currencies not in
     * the file are left alone), and the vault is replaced when the file has one that can be opened.
     */
    suspend fun restoreFull(b: app.kosh.data.FullBackup, vaultPassphrase: String?): String {
        var txns = 0
        for (w in b.workspaces) {
            if (allCurrencies.value.none { it.code == w.currency.code }) {
                addCustomCurrency(w.currency.code, w.currency.symbol, w.currency.name, switchTo = false)
            }
            repoFor(w.currency.code).restore(w.content)
            txns += w.content.txns.size
        }
        var vaultMsg = ""
        b.vault?.let { env ->
            val key = cloudSync.vaultKeys.get()
            val plain = runCatching {
                if (key != null && key.salt.contentEquals(app.kosh.data.VaultCrypto.saltOf(env))) app.kosh.data.VaultCrypto.open(env, key.key)
                else app.kosh.data.VaultCrypto.openWithPassphrase(env, vaultPassphrase ?: error("no passphrase"))
            }.getOrNull()
            if (plain != null) {
                val items = app.kosh.data.VaultCodec.read(plain)
                vaultStore.replaceAll(items)
                cloudSync.scheduleVaultPush()
                vaultMsg = " and ${items.size} vault ${if (items.size == 1) "item" else "items"}"
            } else vaultMsg = ". The vault was not restored: its passphrase was missing or wrong"
        }
        allCurrencies.value.forEach { cloudSync.schedulePush(it.code) }
        runCatching { KoshWidget.refresh(this) }
        return "Restored ${b.workspaces.size} ${if (b.workspaces.size == 1) "currency" else "currencies"} with $txns transactions$vaultMsg"
    }

    /** Called after a bank alert has been handled in the background: a budget may just have been crossed, and the widget is now out of date. */
    suspend fun afterCapture(currencyCode: String = _activeCurrency.value.code) {
        runCatching {
            Notifier.run(this, repoFor(currencyCode), budgetsOnly = true)
            KoshWidget.refresh(this)
            cloudSync.schedulePush(currencyCode)
        }
    }
}
