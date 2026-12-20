package app.kosh

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.kosh.capture.SmsScanner
import app.kosh.data.Account
import app.kosh.data.AppData
import app.kosh.data.CloudSync
import app.kosh.data.CurrencySpec
import app.kosh.data.HoldingsExcel
import app.kosh.data.NwPoint
import app.kosh.data.Repo
import app.kosh.data.Special
import app.kosh.data.Txn
import app.kosh.data.TxnType
import app.kosh.data.VaultCodec
import app.kosh.data.VaultExcel
import app.kosh.data.VaultItem
import app.kosh.data.VaultItemType
import app.kosh.ui.money
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import kotlin.math.abs

@OptIn(ExperimentalCoroutinesApi::class)
class MainVM(app: Application) : AndroidViewModel(app) {
    private val koshApp: KoshApp = app as KoshApp
    val repo: Repo get() = koshApp.repo

    val activeCurrency: StateFlow<CurrencySpec> = koshApp.activeCurrency
    val allCurrencies: StateFlow<List<CurrencySpec>> = koshApp.allCurrencies
    val cloudStatus: StateFlow<CloudSync.Status> = koshApp.cloudSync.status
    val vaultItems: StateFlow<List<VaultItem>> = koshApp.vaultStore.items

    val data: StateFlow<AppData> = activeCurrency.flatMapLatest { cur ->
        val dao = koshApp.repoFor(cur.code).dao
        combine(
            combine(dao.accounts(), dao.txns(), dao.categories()) { a, t, c -> Triple(a, t, c) },
            combine(dao.holdings(), dao.people(), dao.points()) { h, p, pts -> Triple(h, p, pts) },
            combine(dao.missed(), dao.recurring(), dao.settings()) { m, r, s -> Triple(m, r, s.associate { it.name to it.value }) },
            dao.rules(),
        ) { (a, t, c), (h, p, pts), (m, r, s), rules -> AppData(a, t, c, h, p, pts, m, r, s, loaded = true, rules = rules) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, AppData())

    /** One-line results shown as a snackbar, optionally with an Undo action. */
    data class Notice(
        val text: String,
        val action: String? = null,
        val onAction: (() -> Unit)? = null,
        val onDismiss: (() -> Unit)? = null,
    )

    val notices = MutableSharedFlow<Notice>(extraBufferCapacity = 8)

    fun notify(text: String, action: String? = null, onAction: (() -> Unit)? = null, onDismiss: (() -> Unit)? = null) {
        notices.tryEmit(Notice(text, action, onAction, onDismiss))
    }

    var scanning by mutableStateOf(false)
        private set

    init {
        // Keep one net-worth point per day so the trend line fills in over time.
        viewModelScope.launch(Dispatchers.IO) {
            data.collect { d ->
                if (d.loaded) {
                    KoshWidget.render(getApplication(), d)
                    koshApp.cloudSync.schedulePush(activeCurrency.value.code)
                }
                if (!d.loaded || (d.accounts.isEmpty() && d.holdings.isEmpty() && d.people.isEmpty())) return@collect
                val today = LocalDate.now().toString()
                val existing = d.points.lastOrNull { it.day == today }
                if (existing == null || abs(existing.value - d.netWorth) > 0.5) repo.dao.put(NwPoint(today, d.netWorth))
            }
        }
    }

    fun selectCurrency(code: String) {
        koshApp.selectCurrency(code)
    }

    suspend fun cloudSignIn(email: String, password: String): String? =
        koshApp.cloudSync.signIn(email, password).fold(
            { notify("Signed in as ${it.email}"); null },
            { it.message ?: "Sign in failed" },
        )

    suspend fun cloudSignUp(email: String, password: String): String? =
        koshApp.cloudSync.signUp(email, password).fold(
            { notify("Account created & syncing to cloud"); null },
            { it.message ?: "Sign up failed" },
        )

    suspend fun cloudResetPassword(email: String): String? =
        koshApp.cloudSync.sendPasswordReset(email).fold(
            { notify("Password reset email sent to ${email.trim()}"); null },
            { it.message ?: "Could not send reset email" },
        )

    fun cloudSignOut() {
        koshApp.cloudSync.signOut()
        notify("Signed out of Cloud Sync")
    }

    fun cloudSyncNow() {
        viewModelScope.launch(Dispatchers.IO) {
            notices.emit(Notice(koshApp.cloudSync.syncNow()))
        }
    }

    fun addCustomCurrency(code: String, symbol: String, name: String) {
        val added = koshApp.addCustomCurrency(code, symbol, name)
        if (added != null) notify("Switched to ${added.code} (${added.symbol})")
    }

    fun removeCustomCurrency(code: String) {
        koshApp.removeCustomCurrency(code)
        notify("Removed $code workspace")
    }

    suspend fun accountsFor(code: String): List<Account> = withContext(Dispatchers.IO) {
        koshApp.repoFor(code).dao.accountsNow()
    }

    /**
     * Transfers money between accounts in two different currency workspaces at a user-specified
     * exchange rate, recording optional transaction charges as an expense in the source workspace.
     */
    fun transferAcrossCurrencies(
        fromCode: String,
        fromAccountId: Long,
        toCode: String,
        toAccountId: Long,
        sentAmount: Double,
        receivedAmount: Double,
        rateLabel: String,
        feeAmount: Double,
        timestamp: Long,
        note: String,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val msg = runCatching {
                val fromRepo = koshApp.repoFor(fromCode)
                val toRepo = koshApp.repoFor(toCode)
                val fromAcc = fromRepo.dao.accountsNow().firstOrNull { it.id == fromAccountId }?.name ?: fromCode
                val toAcc = toRepo.dao.accountsNow().firstOrNull { it.id == toAccountId }?.name ?: toCode
                val fromSpec = allCurrencies.value.firstOrNull { it.code == fromCode } ?: CurrencySpec.INR
                val toSpec = allCurrencies.value.firstOrNull { it.code == toCode } ?: CurrencySpec.USD

                val baseNote = note.trim()
                val outNote = buildString {
                    if (baseNote.isNotEmpty()) append("$baseNote · ")
                    append("FX → $toCode ($toAcc)")
                    if (rateLabel.isNotBlank()) append(" @ $rateLabel")
                }
                val inNote = buildString {
                    if (baseNote.isNotEmpty()) append("$baseNote · ")
                    append("FX ← $fromCode ($fromAcc)")
                    if (rateLabel.isNotBlank()) append(" @ $rateLabel")
                }

                fromRepo.saveTxn(
                    Txn(
                        amount = sentAmount,
                        type = TxnType.TRANSFER,
                        accountId = fromAccountId,
                        toAccountId = null,
                        category = Special.TRANSFER,
                        note = outNote,
                        timestamp = timestamp,
                    ),
                    previous = null,
                )
                if (feeAmount > 0.004) {
                    fromRepo.saveTxn(
                        Txn(
                            amount = feeAmount,
                            type = TxnType.EXPENSE,
                            accountId = fromAccountId,
                            toAccountId = null,
                            category = "Bills & Utilities",
                            note = "FX transfer fee ($fromCode → $toCode)",
                            timestamp = timestamp,
                        ),
                        previous = null,
                    )
                }
                toRepo.saveTxn(
                    Txn(
                        amount = receivedAmount,
                        type = TxnType.TRANSFER,
                        accountId = null,
                        toAccountId = toAccountId,
                        category = Special.TRANSFER,
                        note = inNote,
                        timestamp = timestamp,
                    ),
                    previous = null,
                )
                koshApp.cloudSync.schedulePush(fromCode)
                koshApp.cloudSync.schedulePush(toCode)
                "Transferred ${money(sentAmount, fromSpec)} → ${money(receivedAmount, toSpec)}"
            }.getOrElse { "Transfer failed: ${it.message ?: it.javaClass.simpleName}" }
            notices.emit(Notice(msg))
        }
    }

    fun run(block: suspend Repo.() -> Unit) {
        viewModelScope.launch(Dispatchers.IO) { repo.block() }
    }

    fun scanSms(days: Int) {
        if (scanning) return
        scanning = true
        viewModelScope.launch(Dispatchers.IO) {
            val since = System.currentTimeMillis() - days * 86_400_000L
            val msg = runCatching { SmsScanner.scan(getApplication(), since) }.fold(
                { (seen, added) -> if (added > 0) "Found $added new transactions in $seen messages" else "No new transactions in $seen messages" },
                { "Couldn't read messages: ${it.message}" },
            )
            scanning = false
            notices.emit(Notice(msg))
        }
    }

    fun exportTo(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val msg = runCatching {
                val (json, vaultIncluded) = koshApp.fullBackupJson()
                getApplication<Application>().contentResolver.openOutputStream(uri)!!.use { it.write(json.toByteArray()) }
                val n = koshApp.allCurrencies.value.size
                "Backup saved: ${if (n == 1) "1 currency" else "all $n currencies"}" + koshApp.vaultNote(vaultIncluded)
            }.getOrElse { "Backup failed: ${it.message}" }
            notices.emit(Notice(msg))
        }
    }

    /** Where weekly backups go and when the last one was saved. */
    var backup by mutableStateOf(AutoBackup.info(app))
        private set

    /** A folder was picked for weekly backups: remember it and save the first backup there right away. */
    fun setBackupFolder(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val msg = runCatching {
                AutoBackup.setFolder(getApplication(), uri)
                AutoBackup.run(getApplication(), force = true)
            }.getOrElse { "Couldn't use that folder: ${it.message}" }
            backup = AutoBackup.info(getApplication())
            msg?.let { notices.emit(Notice(it)) }
        }
    }

    fun backupNow() {
        viewModelScope.launch(Dispatchers.IO) {
            val msg = AutoBackup.run(getApplication(), force = true)
            backup = AutoBackup.info(getApplication())
            msg?.let { notices.emit(Notice(it)) }
        }
    }

    fun turnOffBackup() {
        AutoBackup.turnOff(getApplication())
        backup = AutoBackup.info(getApplication())
    }

    /** A Kosh backup waiting for the user to agree that it replaces data on the phone. */
    data class RestoreRequest(
        /** A full backup (every currency); null for an older single-currency file in [text]. */
        val full: app.kosh.data.FullBackup?,
        val text: String,
        /** The currencies whose data will be replaced, as shown to the user. */
        val currencies: List<String>,
        /** The file has a vault that this phone's vault key cannot open, so its passphrase is needed. */
        val needsVaultPassphrase: Boolean,
    )

    var pendingRestore by mutableStateOf<RestoreRequest?>(null)
        private set

    fun importFrom(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val msg = runCatching {
                val text = getApplication<Application>().contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }
                val root = org.json.JSONObject(text.trim().removePrefix("\uFEFF"))
                if (app.kosh.data.Backup.isFullBackup(root)) {
                    val full = app.kosh.data.Backup.readFull(root)
                    val key = koshApp.cloudSync.vaultKeys.get()
                    val vaultLocked = full.vault != null &&
                        (key == null || !key.salt.contentEquals(app.kosh.data.VaultCrypto.saltOf(full.vault)))
                    pendingRestore = RestoreRequest(full, text, full.workspaces.map { "${it.currency.symbol} ${it.currency.code}" }, vaultLocked)
                    return@launch
                }
                val r = repo
                if (r.isKoshBackup(text) && (r.dao.txnsNow().isNotEmpty() || r.dao.accountsNow().isNotEmpty())) {
                    // An older file holds one currency and does not say which: it goes into the one open now.
                    val cur = activeCurrency.value
                    pendingRestore = RestoreRequest(null, text, listOf("${cur.symbol} ${cur.code}"), false)
                    return@launch
                }
                r.importJson(text)
            }.getOrElse { "That file couldn't be imported: ${it.message ?: it.javaClass.simpleName}" }
            notices.emit(Notice(msg))
        }
    }

    fun answerRestore(go: Boolean, vaultPassphrase: String? = null) {
        val req = pendingRestore ?: return
        pendingRestore = null
        if (!go) return
        viewModelScope.launch(Dispatchers.IO) {
            val msg = runCatching {
                if (req.full != null) koshApp.restoreFull(req.full, vaultPassphrase) else repo.importJson(req.text)
            }.getOrElse { "That backup couldn't be restored: ${it.message ?: it.javaClass.simpleName}" }
            notices.emit(Notice(msg))
        }
    }

    /** Sets the vault passphrase used to seal the vault for cloud sync and backups. Returns an error to show, or null. */
    suspend fun setVaultPassphrase(passphrase: String): String? =
        kotlinx.coroutines.withContext(Dispatchers.IO) { koshApp.cloudSync.setVaultPassphrase(passphrase) }
            .also { vaultPassphraseSet = koshApp.cloudSync.vaultKeys.isSet }

    suspend fun changeVaultPassphrase(currentPassphrase: String, newPassphrase: String): String? =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            koshApp.cloudSync.changeVaultPassphrase(currentPassphrase, newPassphrase)
        }.also { err ->
            vaultPassphraseSet = koshApp.cloudSync.vaultKeys.isSet
            if (err == null) notify("Vault passphrase updated & re-sealed")
        }

    var vaultPassphraseSet by mutableStateOf(koshApp.cloudSync.vaultKeys.isSet)
        private set

    /** Parsed rows from an investments spreadsheet waiting for user confirmation before saving. */
    data class HoldingsImportPreview(
        val rows: List<HoldingsExcel.ParsedRow>,
        val updateCount: Int,
        val addCount: Int,
        val warnings: List<String>,
    )

    var pendingHoldingsImport by mutableStateOf<HoldingsImportPreview?>(null)
        private set

    fun exportHoldingsExcel(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val msg = runCatching {
                val list = data.value.holdings
                    .filter { !it.kind.liability }
                    .sortedWith(compareBy<app.kosh.data.Holding> { it.kind.ordinal }.thenByDescending { it.currentValue })
                val bytes = HoldingsExcel.exportXlsx(list)
                getApplication<Application>().contentResolver.openOutputStream(uri)!!.use { it.write(bytes) }
                "Exported ${list.size} ${if (list.size == 1) "investment" else "investments"} to Excel"
            }.getOrElse { "Export failed: ${it.message ?: it.javaClass.simpleName}" }
            notices.emit(Notice(msg))
        }
    }

    fun previewHoldingsImport(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val err = runCatching {
                val bytes = getApplication<Application>().contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                val res = HoldingsExcel.parse(bytes)
                if (res.rows.isEmpty()) {
                    res.warnings.firstOrNull() ?: "No investments found in that file"
                } else {
                    val existingIds = repo.dao.holdingsNow().map { it.id }.toSet()
                    val updates = res.rows.count { it.existingId != null && it.existingId in existingIds }
                    val adds = res.rows.size - updates
                    pendingHoldingsImport = HoldingsImportPreview(res.rows, updates, adds, res.warnings)
                    null
                }
            }.getOrElse { "Couldn't read that spreadsheet: ${it.message ?: it.javaClass.simpleName}" }
            if (err != null) notices.emit(Notice(err))
        }
    }

    fun confirmHoldingsImport(go: Boolean) {
        val preview = pendingHoldingsImport ?: return
        pendingHoldingsImport = null
        if (!go) return
        viewModelScope.launch(Dispatchers.IO) {
            val msg = runCatching { repo.applyHoldingsImport(preview.rows) }
                .getOrElse { "Import failed: ${it.message ?: it.javaClass.simpleName}" }
            notices.emit(Notice(msg))
        }
    }

    fun saveVaultItem(item: VaultItem) {
        viewModelScope.launch(Dispatchers.IO) {
            val isNew = koshApp.vaultStore.itemsNow().none { it.id == item.id }
            koshApp.vaultStore.upsert(item)
            koshApp.cloudSync.scheduleVaultPush()
            notify(if (isNew) "Saved “${item.title}” to Vault" else "Updated “${item.title}”")
        }
    }

    fun deleteVaultItem(item: VaultItem) {
        viewModelScope.launch(Dispatchers.IO) {
            koshApp.vaultStore.delete(item.id)
            koshApp.cloudSync.scheduleVaultPush()
            notify(
                text = "Deleted “${item.title}”",
                action = "Undo",
                onAction = {
                    viewModelScope.launch(Dispatchers.IO) {
                        koshApp.vaultStore.upsert(item)
                        koshApp.cloudSync.scheduleVaultPush()
                    }
                },
            )
        }
    }

    fun toggleVaultFavorite(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            koshApp.vaultStore.toggleFavorite(id)
            koshApp.cloudSync.scheduleVaultPush()
        }
    }

    fun replaceVaultItems(next: List<VaultItem>, message: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val prev = koshApp.vaultStore.itemsNow()
            koshApp.vaultStore.replaceAll(next)
            koshApp.cloudSync.scheduleVaultPush()
            notify(
                text = message,
                action = "Undo",
                onAction = {
                    viewModelScope.launch(Dispatchers.IO) {
                        koshApp.vaultStore.replaceAll(prev)
                        koshApp.cloudSync.scheduleVaultPush()
                    }
                },
            )
        }
    }

    data class VaultImportPreview(
        val items: List<VaultItem>,
        val byType: Map<VaultItemType, Int>,
        val warnings: List<String>,
    )

    var pendingVaultImport by mutableStateOf<VaultImportPreview?>(null)
        private set

    fun exportVaultTo(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val msg = runCatching {
                val items = koshApp.vaultStore.itemsNow()
                val json = VaultCodec.write(items)
                getApplication<Application>().contentResolver.openOutputStream(uri)!!.use { it.write(json.toByteArray()) }
                "Exported ${items.size} vault ${if (items.size == 1) "item" else "items"} to JSON"
            }.getOrElse { "Vault export failed: ${it.message}" }
            notices.emit(Notice(msg))
        }
    }

    fun exportVaultExcelTo(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val msg = runCatching {
                val items = koshApp.vaultStore.itemsNow()
                val bytes = VaultExcel.exportXlsx(items)
                getApplication<Application>().contentResolver.openOutputStream(uri)!!.use { it.write(bytes) }
                if (items.isEmpty()) "Saved blank Vault Excel template"
                else "Exported ${items.size} vault ${if (items.size == 1) "item" else "items"} to Excel"
            }.getOrElse { "Excel export failed: ${it.message ?: it.javaClass.simpleName}" }
            notices.emit(Notice(msg))
        }
    }

    fun previewVaultImport(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val err = runCatching {
                val bytes = getApplication<Application>().contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                val (parsed, warnings) = if (VaultExcel.isExcelOrCsv(bytes)) {
                    val res = VaultExcel.parse(bytes)
                    res.items to res.warnings
                } else {
                    VaultCodec.read(bytes.decodeToString()) to emptyList()
                }
                if (parsed.isEmpty()) {
                    warnings.firstOrNull() ?: "No vault items found in that file"
                } else {
                    pendingVaultImport = VaultImportPreview(
                        items = parsed,
                        byType = parsed.groupingBy { it.type }.eachCount(),
                        warnings = warnings,
                    )
                    null
                }
            }.getOrElse { "Couldn't read that file: ${it.message ?: it.javaClass.simpleName}" }
            if (err != null) notices.emit(Notice(err))
        }
    }

    fun confirmVaultImport(go: Boolean) {
        val preview = pendingVaultImport ?: return
        pendingVaultImport = null
        if (!go) return
        viewModelScope.launch(Dispatchers.IO) {
            val msg = runCatching {
                val (added, updated) = koshApp.vaultStore.mergeImport(preview.items)
                if (added > 0 || updated > 0) koshApp.cloudSync.scheduleVaultPush()
                when {
                    added > 0 && updated > 0 -> "Imported $added new and updated $updated vault items"
                    added > 0 -> "Imported $added new vault ${if (added == 1) "item" else "items"}"
                    updated > 0 -> "Updated $updated existing vault ${if (updated == 1) "item" else "items"}"
                    else -> "No vault changes applied"
                }
            }.getOrElse { "Vault import failed: ${it.message ?: it.javaClass.simpleName}" }
            notices.emit(Notice(msg))
        }
    }

    /** Uploads newly attached receipt/warranty files and cleans up removed ones locally + in Firestore. */
    fun syncTxnReceipts(saved: app.kosh.data.Txn, previous: app.kosh.data.Txn?) {
        val nextFiles = app.kosh.data.WarrantyCodec.parse(saved.warranty)?.attachments.orEmpty()
        val prevFiles = app.kosh.data.WarrantyCodec.parse(previous?.warranty)?.attachments.orEmpty()
        val prevIds = prevFiles.map { it.id }.toSet()
        val nextIds = nextFiles.map { it.id }.toSet()
        val ctx = getApplication<Application>()
        nextFiles.filter { it.id !in prevIds }.forEach { att ->
            Proofs.file(ctx, att.id)?.let { file ->
                koshApp.cloudSync.uploadReceiptFileAsync(att, file)
            }
        }
        prevFiles.filter { it.id !in nextIds }.forEach { att ->
            Proofs.file(ctx, att.id)?.delete()
            koshApp.cloudSync.deleteReceiptFileAsync(att.id)
        }
    }

    /** Ensures a receipt attachment is cached locally, lazy-downloading from Firestore if uploaded from Web. */
    suspend fun ensureReceiptLocal(fileId: String): Result<java.io.File> {
        val ctx = getApplication<Application>()
        Proofs.file(ctx, fileId)?.let { return Result.success(it) }
        val target = Proofs.targetFile(ctx, fileId)
        return koshApp.cloudSync.downloadReceiptFile(fileId, target)
    }
}
