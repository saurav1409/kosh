package app.kosh

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.kosh.capture.SmsScanner
import app.kosh.data.AppData
import app.kosh.data.NwPoint
import app.kosh.data.Repo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlin.math.abs

class MainVM(app: Application) : AndroidViewModel(app) {
    val repo: Repo = (app as KoshApp).repo
    private val dao = repo.dao

    val data: StateFlow<AppData> = combine(
        combine(dao.accounts(), dao.txns(), dao.categories()) { a, t, c -> Triple(a, t, c) },
        combine(dao.holdings(), dao.people(), dao.points()) { h, p, pts -> Triple(h, p, pts) },
        combine(dao.missed(), dao.recurring(), dao.settings()) { m, r, s -> Triple(m, r, s.associate { it.name to it.value }) },
    ) { (a, t, c), (h, p, pts), (m, r, s) -> AppData(a, t, c, h, p, pts, m, r, s, loaded = true) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppData())

    /** One-line results shown as a snackbar. */
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 8)

    var scanning by mutableStateOf(false)
        private set

    init {
        // Keep one net-worth point per day so the trend line fills in over time.
        viewModelScope.launch(Dispatchers.IO) {
            data.collect { d ->
                if (d.loaded) KoshWidget.render(getApplication(), d)
                if (!d.loaded || (d.accounts.isEmpty() && d.holdings.isEmpty() && d.people.isEmpty())) return@collect
                val today = LocalDate.now().toString()
                val existing = d.points.lastOrNull { it.day == today }
                if (existing == null || abs(existing.value - d.netWorth) > 0.5) dao.put(NwPoint(today, d.netWorth))
            }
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
            val msg = runCatching { SmsScanner.scan(getApplication(), repo, since) }.fold(
                { (seen, added) -> if (added > 0) "Found $added new transactions in $seen messages" else "No new transactions in $seen messages" },
                { "Couldn't read messages: ${it.message}" },
            )
            scanning = false
            messages.emit(msg)
        }
    }

    fun exportTo(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val msg = runCatching {
                val json = repo.exportJson()
                getApplication<Application>().contentResolver.openOutputStream(uri)!!.use { it.write(json.toByteArray()) }
                "Backup saved"
            }.getOrElse { "Backup failed: ${it.message}" }
            messages.emit(msg)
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
                AutoBackup.run(getApplication(), repo, force = true)
            }.getOrElse { "Couldn't use that folder: ${it.message}" }
            backup = AutoBackup.info(getApplication())
            msg?.let { messages.emit(it) }
        }
    }

    fun backupNow() {
        viewModelScope.launch(Dispatchers.IO) {
            val msg = AutoBackup.run(getApplication(), repo, force = true)
            backup = AutoBackup.info(getApplication())
            msg?.let { messages.emit(it) }
        }
    }

    fun turnOffBackup() {
        AutoBackup.turnOff(getApplication())
        backup = AutoBackup.info(getApplication())
    }

    /** A Kosh backup waiting for the user to agree that it replaces what is on the phone. */
    var pendingRestore by mutableStateOf<String?>(null)
        private set

    fun importFrom(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val msg = runCatching {
                val text = getApplication<Application>().contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }
                if (repo.isKoshBackup(text) && (dao.txnsNow().isNotEmpty() || dao.accountsNow().isNotEmpty())) {
                    pendingRestore = text
                    return@launch
                }
                repo.importJson(text)
            }.getOrElse { "That file couldn't be imported: ${it.message ?: it.javaClass.simpleName}" }
            messages.emit(msg)
        }
    }

    fun answerRestore(go: Boolean) {
        val text = pendingRestore ?: return
        pendingRestore = null
        if (!go) return
        viewModelScope.launch(Dispatchers.IO) {
            val msg = runCatching { repo.importJson(text) }
                .getOrElse { "That backup couldn't be restored: ${it.message ?: it.javaClass.simpleName}" }
            messages.emit(msg)
        }
    }
}
