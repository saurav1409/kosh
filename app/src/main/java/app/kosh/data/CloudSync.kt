package app.kosh.data

import android.content.Context
import androidx.room.withTransaction
import app.kosh.KoshApp
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.firestore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.YearMonth
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Where the vault stands with cloud sync. */
enum class VaultSync {
    /** Not signed in. */
    OFF,
    /** No vault passphrase on this phone yet, so the vault is not synced. */
    NO_PASSPHRASE,
    /** The cloud holds a vault sealed with a passphrase this phone does not have yet. */
    NEEDS_PASSPHRASE,
    ON,
}

/**
 * Two-way sync between each currency's Room database and Cloud Firestore
 * (`users/{uid}/kosh_meta/{code}` and its `months/{yyyy-MM}`), plus the vault (`kosh_vault/vault`).
 *
 * Nothing is replaced wholesale. Each device remembers the **base** — what it and the cloud last agreed
 * on — and every upload or download is a record-by-record merge against it ([SyncMerge]):
 * - before anything is written, the cloud's copy is read and merged in, so changes made on another device
 *   are never overwritten;
 * - on signing in, the cloud is read before anything is uploaded, so a new, empty device adds itself to the
 *   existing data instead of wiping it;
 * - a deleted transaction stays deleted (it is in the base and missing here), and an emptied month is
 *   written back empty;
 * - transactions are matched by [Txn.syncId], never by row number, so numbers that clash between devices
 *   cannot overwrite one another.
 *
 * The vault is only ever uploaded sealed with the vault passphrase ([VaultCrypto]).
 */
class CloudSync(
    private val app: KoshApp,
    private val scope: CoroutineScope,
) {
    private val auth: FirebaseAuth by lazy { Firebase.auth }
    private val firestore: FirebaseFirestore by lazy { Firebase.firestore }

    private val prefs = app.getSharedPreferences("kosh", Context.MODE_PRIVATE)
    val deviceId: String = prefs.getString("sync.deviceId", null) ?: ("android:" + UUID.randomUUID().toString().take(12)).also {
        prefs.edit().putString("sync.deviceId", it).apply()
    }

    val vaultKeys = VaultKeys(app)
    private val bases = SyncBases(File(app.filesDir, "sync"))

    data class Status(
        val email: String? = null,
        val uid: String? = null,
        val syncing: Boolean = false,
        val lastSyncedAt: Long = 0L,
        val error: String? = null,
        val vault: VaultSync = VaultSync.OFF,
    ) {
        val signedIn: Boolean get() = uid != null
    }

    private val _status = MutableStateFlow(
        Status(
            email = runCatching { auth.currentUser?.email }.getOrNull(),
            uid = runCatching { auth.currentUser?.uid }.getOrNull(),
            lastSyncedAt = prefs.getLong("sync.lastAt", 0L),
        )
    )
    val status: StateFlow<Status> = _status.asStateFlow()

    /** One sync step at a time: a download merging while an upload reads would undo each other. */
    private val lock = Mutex()
    private val listeners = mutableListOf<ListenerRegistration>()
    private val pendingPushJobs = ConcurrentHashMap<String, Job>()
    private var pendingVaultPushJob: Job? = null
    /** Set once this sign-in has read the cloud; nothing is uploaded before that. */
    @Volatile private var pulled = false

    fun start() {
        runCatching {
            auth.addAuthStateListener { fa ->
                val u = fa.currentUser
                _status.value = _status.value.copy(email = u?.email, uid = u?.uid, error = null)
                if (u != null) {
                    bases.useAccount(u.uid)
                    scope.launch(Dispatchers.IO) {
                        // Read first, then write, then listen.
                        runCatching { fullSync(u.uid) }.onFailure { e -> _status.value = _status.value.copy(syncing = false, error = e.message) }
                        attachListeners(u.uid)
                    }
                } else {
                    detachListeners()
                    pulled = false
                }
            }
        }
    }

    suspend fun signIn(email: String, password: String): Result<FirebaseUser> = runCatching {
        val res = auth.signInWithEmailAndPassword(email.trim(), password).await()
        res.user ?: error("Sign in failed")
    }

    suspend fun signUp(email: String, password: String): Result<FirebaseUser> = runCatching {
        val res = auth.createUserWithEmailAndPassword(email.trim(), password).await()
        res.user ?: error("Sign up failed")
    }

    suspend fun sendPasswordReset(email: String): Result<Unit> = runCatching {
        auth.sendPasswordResetEmail(email.trim()).await()
    }

    fun signOut() {
        detachListeners()
        pulled = false
        runCatching { auth.signOut() }
        // Another account may sign in next: start its sync from nothing.
        bases.clear()
        _status.value = Status()
    }

    /** Schedules an upload for [currencyCode] shortly after local edits (several edits make one upload). */
    fun schedulePush(currencyCode: String) {
        if (_status.value.uid == null) return
        pendingPushJobs[currencyCode]?.cancel()
        pendingPushJobs[currencyCode] = scope.launch(Dispatchers.IO) {
            delay(2_200L)
            val uid = _status.value.uid ?: return@launch
            if (!pulled) return@launch
            runCatching { lock.withLock { pushWorkspace(uid, currencyCode) } }
                .onFailure { e -> _status.value = _status.value.copy(error = e.message) }
        }
    }

    fun scheduleVaultPush() {
        if (_status.value.uid == null) return
        pendingVaultPushJob?.cancel()
        pendingVaultPushJob = scope.launch(Dispatchers.IO) {
            delay(1_200L)
            val uid = _status.value.uid ?: return@launch
            if (!pulled) return@launch
            runCatching { lock.withLock { syncVault(uid) } }
                .onFailure { e -> _status.value = _status.value.copy(error = e.message) }
        }
    }

    suspend fun syncNow(): String {
        val uid = _status.value.uid ?: return "Sign in to sync"
        return runCatching {
            fullSync(uid)
            "Synced with cloud"
        }.getOrElse { e ->
            _status.value = _status.value.copy(syncing = false, error = e.message)
            "Sync failed: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    /** Reads everything in the cloud and merges it in, then uploads whatever this phone has that the cloud lacks. */
    private suspend fun fullSync(uid: String) = lock.withLock {
        _status.value = _status.value.copy(syncing = true, error = null)
        val meta = metaCol(uid).get().await()
        for (doc in meta.documents) {
            val code = doc.getString("code") ?: doc.id
            if (app.allCurrencies.value.none { it.code == code }) {
                app.addCustomCurrency(code, doc.getString("symbol") ?: code, doc.getString("name") ?: code, switchTo = false)
            }
        }
        pulled = true
        for (cur in app.allCurrencies.value) pushWorkspace(uid, cur.code)
        syncVault(uid)
        val now = System.currentTimeMillis()
        prefs.edit().putLong("sync.lastAt", now).apply()
        _status.value = _status.value.copy(syncing = false, lastSyncedAt = now, error = null)
    }

    private fun metaCol(uid: String) = firestore.collection("users").document(uid).collection("kosh_meta")
    private fun vaultRef(uid: String) = firestore.collection("users").document(uid).collection("kosh_vault").document("vault")
    private fun filesCol(uid: String) = firestore.collection("users").document(uid).collection("kosh_files")

    // ------------------------------------------------------------------ accounts, categories and the rest

    private suspend fun localMeta(dao: KoshDao) = BackupContent(
        accounts = dao.accountsNow(), categories = dao.categoriesNow(), holdings = dao.holdingsNow(), people = dao.peopleNow(),
        rules = dao.rulesNow(), recurring = dao.recurringNow(), points = dao.pointsNow(), settings = dao.settingsNow(),
    )

    private suspend fun writeMeta(repo: Repo, c: BackupContent) = repo.db.withTransaction {
        val dao = repo.dao
        dao.wipeAccounts(); c.accounts.forEach { dao.put(it) }
        if (c.categories.isNotEmpty()) { dao.wipeCategories(); c.categories.forEach { dao.put(it) } }
        dao.wipeHoldings(); c.holdings.forEach { dao.put(it) }
        dao.wipePeople(); c.people.forEach { dao.put(it) }
        dao.wipeRecurring(); c.recurring.forEach { dao.put(it) }
        dao.wipeSettings(); c.settings.forEach { dao.put(it) }
        dao.wipePoints(); c.points.forEach { dao.put(it) }
        dao.wipeRules(); c.rules.forEach { dao.put(it) }
    }

    private fun isEmpty(c: BackupContent) = c.accounts.isEmpty() && c.holdings.isEmpty() && c.people.isEmpty() && c.recurring.isEmpty()

    /** Merges the cloud's copy of a currency's accounts and other records into this phone, then uploads the result if it differs. */
    private suspend fun pushWorkspace(uid: String, code: String) {
        val spec = app.allCurrencies.value.firstOrNull { it.code == code } ?: return
        val repo = app.repoFor(spec.code)
        val ref = metaCol(uid).document(spec.code)
        val snap = ref.get().await()
        val base = bases.meta(spec.code)

        var local = localMeta(repo.dao)
        var push: Boolean
        if (snap.exists()) {
            val remote = snap.getString("payload")?.let { runCatching { Backup.read(JSONObject(it)) }.getOrNull() } ?: BackupContent()
            val (merged, needed) = SyncMerge.mergeMeta(local, remote, base)
            if (SyncMerge.metaHashes(merged) != SyncMerge.metaHashes(local)) writeMeta(repo, merged)
            local = localMeta(repo.dao)
            push = needed || SyncMerge.metaHashes(local) != SyncMerge.metaHashes(remote)
            bases.setMeta(spec.code, SyncMerge.metaHashes(remote))
        } else {
            // Nothing in the cloud yet: upload, but never an empty workspace (that is what used to wipe other devices).
            push = !isEmpty(local) || repo.dao.txnsNow().isNotEmpty()
        }
        if (push) {
            ref.set(
                mapOf(
                    "code" to spec.code, "symbol" to spec.symbol, "name" to spec.name,
                    "indianGrouping" to spec.indianGrouping, "custom" to spec.custom,
                    "updatedAt" to System.currentTimeMillis(), "updatedBy" to deviceId,
                    "payload" to Backup.write(local),
                )
            ).await()
            bases.setMeta(spec.code, SyncMerge.metaHashes(local))
        }
        pushMonths(uid, spec.code, repo, ref)
    }

    // ------------------------------------------------------------------ transactions, a month at a time

    private fun readMonth(payload: String?): List<Pair<Txn, Boolean>> {
        val root = payload?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return emptyList()
        return with(Backup) { root.items("txns") }.map { o -> Backup.readTxn(o) to Backup.hasSyncId(o) }
    }

    private suspend fun applyPlan(repo: Repo, plan: SyncMerge.MonthPlan) {
        if (plan.inserts.isEmpty() && plan.updates.isEmpty() && plan.deletes.isEmpty()) return
        repo.db.withTransaction {
            plan.deletes.forEach { repo.dao.delete(it) }
            plan.updates.forEach { repo.dao.put(it) }
            plan.inserts.forEach { repo.dao.put(it) }
        }
    }

    private suspend fun pushMonths(uid: String, code: String, repo: Repo, metaRef: DocumentReference) {
        val all = repo.dao.txnsNow()
        val months = (all.map { it.month().toString() } + bases.monthKeys(code)).toSortedSet()
        for (m in months) {
            val ym = runCatching { YearMonth.parse(m) }.getOrNull() ?: continue
            val localHere = repo.dao.txnsNow().filter { it.month() == ym }
            val base = bases.month(code, m)
            if (SyncMerge.hashes(localHere) == base) continue // nothing changed here since the last agreement

            val ref = metaRef.collection("months").document(m)
            val snap = ref.get().await()
            if (snap.exists()) {
                val remote = readMonth(snap.getString("payload"))
                val remoteHashes = SyncMerge.hashes(remote.filter { it.second }.map { it.first })
                if (remoteHashes != base || remote.any { !it.second }) {
                    val plan = SyncMerge.planMonth(repo.dao.txnsNow(), ym, remote, base)
                    applyPlan(repo, plan)
                    bases.setMonth(code, m, plan.remoteBase)
                    if (!plan.pushNeeded) continue
                }
            }
            val now = repo.dao.txnsNow().filter { it.month() == ym }.sortedByDescending { it.timestamp }
            ref.set(
                mapOf(
                    "month" to m, "updatedAt" to System.currentTimeMillis(), "updatedBy" to deviceId,
                    "payload" to Backup.write(BackupContent(txns = now)),
                )
            ).await()
            bases.setMonth(code, m, SyncMerge.hashes(now))
        }
    }

    // ------------------------------------------------------------------ changes made on other devices

    private fun detachListeners() {
        synchronized(listeners) {
            listeners.forEach { runCatching { it.remove() } }
            listeners.clear()
        }
        monthListenerCodes.clear()
    }

    private fun attachListeners(uid: String) {
        detachListeners()
        val reg = metaCol(uid).addSnapshotListener { snap, err ->
            if (err != null || snap == null) return@addSnapshotListener
            for (doc in snap.documents) {
                val code = doc.getString("code") ?: doc.id
                ensureMonthListener(uid, code)
                if (doc.getString("updatedBy") == deviceId) continue
                scope.launch(Dispatchers.IO) {
                    runCatching {
                        lock.withLock {
                            if (app.allCurrencies.value.none { it.code == code }) {
                                app.addCustomCurrency(code, doc.getString("symbol") ?: code, doc.getString("name") ?: code, switchTo = false)
                            }
                            applyRemoteMeta(uid, code)
                        }
                    }
                }
            }
        }
        synchronized(listeners) { listeners += reg }
        app.allCurrencies.value.forEach { ensureMonthListener(uid, it.code) }

        val vaultReg = vaultRef(uid).addSnapshotListener { doc, err ->
            if (err != null || doc == null || !doc.exists()) return@addSnapshotListener
            if (doc.getString("updatedBy") == deviceId) return@addSnapshotListener
            scope.launch(Dispatchers.IO) { runCatching { lock.withLock { syncVault(uid) } } }
        }
        synchronized(listeners) { listeners += vaultReg }
    }

    /** Merges a change to a currency's accounts and the like made on another device; months have their own listeners. */
    private suspend fun applyRemoteMeta(uid: String, code: String) {
        val spec = app.allCurrencies.value.firstOrNull { it.code == code } ?: return
        val repo = app.repoFor(spec.code)
        val ref = metaCol(uid).document(spec.code)
        val snap = ref.get().await()
        if (!snap.exists()) return
        val base = bases.meta(spec.code)
        val remote = snap.getString("payload")?.let { runCatching { Backup.read(JSONObject(it)) }.getOrNull() } ?: return
        val remoteHashes = SyncMerge.metaHashes(remote)
        if (remoteHashes == base) return
        val local = localMeta(repo.dao)
        val (merged, needed) = SyncMerge.mergeMeta(local, remote, base)
        if (SyncMerge.metaHashes(merged) != SyncMerge.metaHashes(local)) writeMeta(repo, merged)
        bases.setMeta(spec.code, remoteHashes)
        if (needed) schedulePush(spec.code)
    }

    private val monthListenerCodes = ConcurrentHashMap.newKeySet<String>()

    private fun ensureMonthListener(uid: String, code: String) {
        if (!monthListenerCodes.add("$uid:$code")) return
        val col = metaCol(uid).document(code).collection("months")
        val reg = col.addSnapshotListener { snap, err ->
            if (err != null || snap == null) return@addSnapshotListener
            for (doc in snap.documents) {
                if (doc.getString("updatedBy") == deviceId) continue
                val m = doc.getString("month") ?: doc.id
                val payload = doc.getString("payload") ?: continue
                scope.launch(Dispatchers.IO) {
                    runCatching { lock.withLock { applyRemoteMonth(code, m, payload) } }
                }
            }
        }
        synchronized(listeners) { listeners += reg }
    }

    private suspend fun applyRemoteMonth(code: String, m: String, payload: String) {
        if (app.allCurrencies.value.none { it.code == code }) return
        val ym = runCatching { YearMonth.parse(m) }.getOrNull() ?: return
        val repo = app.repoFor(code)
        val remote = readMonth(payload)
        val base = bases.month(code, m)
        if (remote.all { it.second } && SyncMerge.hashes(remote.map { it.first }) == base) return
        val plan = SyncMerge.planMonth(repo.dao.txnsNow(), ym, remote, base)
        applyPlan(repo, plan)
        bases.setMonth(code, m, plan.remoteBase)
        if (plan.pushNeeded) schedulePush(code)
    }

    // ------------------------------------------------------------------ the vault, sealed

    /** Sets the vault passphrase on this phone, then syncs the vault. Returns an error to show, or null. */
    suspend fun setVaultPassphrase(passphrase: String): String? {
        if (passphrase.length < VaultCrypto.MIN_PASSPHRASE) return "Use at least ${VaultCrypto.MIN_PASSPHRASE} characters"
        val uid = _status.value.uid
        // If the cloud already holds a sealed vault, the passphrase must be the one it was sealed with.
        val remote = uid?.let { runCatching { vaultRef(it).get().await().getString("payload") }.getOrNull() }
        if (VaultCrypto.isSealed(remote)) {
            val salt = VaultCrypto.saltOf(remote!!)
            val iter = VaultCrypto.iterationsOf(remote)
            val key = VaultCrypto.deriveKey(passphrase, salt, iter)
            try { VaultCrypto.open(remote, key) } catch (e: VaultCrypto.WrongPassphrase) {
                return "That isn't the passphrase your vault was locked with on your other device"
            }
            vaultKeys.set(key, salt, iter)
        } else {
            val salt = VaultCrypto.newSalt()
            vaultKeys.set(VaultCrypto.deriveKey(passphrase, salt), salt, VaultCrypto.ITERATIONS)
        }
        if (uid != null) runCatching { lock.withLock { syncVault(uid) } }.onFailure { return it.message }
        else _status.value = _status.value.copy(vault = VaultSync.OFF)
        return null
    }

    /**
     * Rotates the vault passphrase: verifies [currentPassphrase] against this phone's key, pulls any
     * latest cloud items first, generates a fresh salt/key for [newPassphrase], and re-seals the cloud vault.
     * Returns an error message, or null on success.
     */
    suspend fun changeVaultPassphrase(currentPassphrase: String, newPassphrase: String): String? {
        if (newPassphrase.length < VaultCrypto.MIN_PASSPHRASE) {
            return "New passphrase must be at least ${VaultCrypto.MIN_PASSPHRASE} characters"
        }
        if (currentPassphrase == newPassphrase) {
            return "Choose a different passphrase than your current one"
        }
        val cur = vaultKeys.get() ?: return "No vault passphrase is set on this phone yet"
        val checkKey = VaultCrypto.deriveKey(currentPassphrase, cur.salt, cur.iterations)
        if (!java.security.MessageDigest.isEqual(checkKey, cur.key)) {
            return "Current passphrase is not right"
        }
        val newSalt = VaultCrypto.newSalt()
        val newKey = VaultCrypto.deriveKey(newPassphrase, newSalt, VaultCrypto.ITERATIONS)
        val uid = _status.value.uid
        if (uid != null) {
            runCatching {
                lock.withLock {
                    // Merge latest cloud vault items with the old key before re-sealing
                    syncVault(uid)
                    vaultKeys.set(newKey, newSalt, VaultCrypto.ITERATIONS)
                    val items = app.vaultStore.itemsNow()
                    vaultRef(uid).set(
                        mapOf(
                            "version" to 2,
                            "updatedAt" to System.currentTimeMillis(),
                            "updatedBy" to deviceId,
                            "payload" to VaultCrypto.seal(VaultCodec.write(items), newKey, newSalt, VaultCrypto.ITERATIONS),
                        )
                    ).await()
                    bases.setVault(items.associate { it.id to SyncMerge.vaultHash(it) })
                    _status.value = _status.value.copy(vault = VaultSync.ON)
                }
            }.onFailure { return it.message ?: "Couldn't update cloud vault" }
        } else {
            vaultKeys.set(newKey, newSalt, VaultCrypto.ITERATIONS)
        }
        return null
    }

    /** The vault sealed with this phone's vault key, for backups; null when no passphrase is set. */
    fun sealedVault(items: List<VaultItem>): String? {
        val k = vaultKeys.get() ?: return null
        return VaultCrypto.seal(VaultCodec.write(items), k.key, k.salt, k.iterations)
    }

    private suspend fun syncVault(uid: String) {
        val ref = vaultRef(uid)
        val snap = ref.get().await()
        val payload = snap.getString("payload")
        val key = vaultKeys.get()
        val local = app.vaultStore.itemsNow()
        val base = bases.vault()

        val remote: List<VaultItem>? = when {
            payload == null -> emptyList()
            VaultCrypto.isSealed(payload) -> {
                if (key == null || !key.salt.contentEquals(VaultCrypto.saltOf(payload))) {
                    _status.value = _status.value.copy(vault = VaultSync.NEEDS_PASSPHRASE)
                    return
                }
                try { VaultCodec.read(VaultCrypto.open(payload, key.key)) } catch (e: VaultCrypto.WrongPassphrase) {
                    _status.value = _status.value.copy(vault = VaultSync.NEEDS_PASSPHRASE)
                    return
                }
            }
            // Written by an older version, unencrypted. Take its items in; it is replaced or removed below.
            else -> runCatching { VaultCodec.read(payload) }.getOrNull()
        }
        val merged = SyncMerge.mergeVault(local, remote.orEmpty(), base)
        val items = merged.records.values.toList()
        if (items.map(SyncMerge::vaultHash).toSet() != local.map(SyncMerge::vaultHash).toSet()) app.vaultStore.replaceAll(items)

        val plainInCloud = payload != null && !VaultCrypto.isSealed(payload)
        if (key == null) {
            // Never upload the vault without a passphrase. An unencrypted copy left by an older version is
            // removed now that its items are safely on this phone.
            if (plainInCloud && remote != null) ref.delete().await()
            bases.setVault(emptyMap())
            _status.value = _status.value.copy(vault = VaultSync.NO_PASSPHRASE)
            return
        }
        if (merged.pushNeeded || plainInCloud || (payload == null && items.isNotEmpty())) {
            if (payload != null || items.isNotEmpty()) {
                ref.set(
                    mapOf(
                        "version" to 2, "updatedAt" to System.currentTimeMillis(), "updatedBy" to deviceId,
                        "payload" to VaultCrypto.seal(VaultCodec.write(items), key.key, key.salt, key.iterations),
                    )
                ).await()
            }
        }
        bases.setVault(items.associate { it.id to SyncMerge.vaultHash(it) })
        _status.value = _status.value.copy(vault = VaultSync.ON)
    }

    // ------------------------------------------------------------------ receipt & warranty files (lazy cloud sync)

    /** Uploads a local receipt/warranty file (PDF or compressed image) to Firestore `kosh_files/{id}` (chunked if > 550 KB). */
    suspend fun uploadReceiptFile(att: ReceiptAttachment, file: File): Result<Unit> = runCatching {
        val uid = _status.value.uid ?: error("Not signed in")
        val bytes = file.readBytes()
        val chunkBytes = 550_000
        val chunks = buildList {
            var offset = 0
            while (offset < bytes.size) {
                val end = minOf(offset + chunkBytes, bytes.size)
                add(android.util.Base64.encodeToString(bytes.copyOfRange(offset, end), android.util.Base64.NO_WRAP))
                offset = end
            }
            if (isEmpty()) add("")
        }
        require(chunks.size <= 6) { "File exceeds maximum sync size" }
        val docRef = filesCol(uid).document(att.id)
        docRef.set(
            mapOf(
                "fileId" to att.id,
                "name" to att.name.take(180),
                "mimeType" to att.mimeType.take(80),
                "sizeBytes" to bytes.size.toLong(),
                "chunkCount" to chunks.size,
                "data" to chunks[0],
                "updatedAt" to System.currentTimeMillis(),
                "updatedBy" to deviceId,
            )
        ).await()
        for (i in 1 until chunks.size) {
            docRef.collection("chunks").document(i.toString()).set(
                mapOf(
                    "index" to i,
                    "data" to chunks[i],
                )
            ).await()
        }
    }

    fun uploadReceiptFileAsync(att: ReceiptAttachment, file: File) {
        if (_status.value.uid == null || !file.exists()) return
        scope.launch(Dispatchers.IO) {
            runCatching { uploadReceiptFile(att, file) }
        }
    }

    /** Downloads a receipt/warranty file from Firestore `kosh_files/{fileId}` and caches it to [target]. */
    suspend fun downloadReceiptFile(fileId: String, target: File): Result<File> = runCatching {
        val uid = _status.value.uid ?: error("Sign in to download synced receipts")
        val docRef = filesCol(uid).document(fileId)
        val snap = docRef.get().await()
        if (!snap.exists()) error("Receipt file not found in cloud yet")
        val chunkCount = (snap.getLong("chunkCount") ?: 1L).toInt().coerceIn(1, 6)
        val out = java.io.ByteArrayOutputStream()
        val first = snap.getString("data").orEmpty()
        if (first.isNotEmpty()) out.write(android.util.Base64.decode(first, android.util.Base64.DEFAULT))
        for (i in 1 until chunkCount) {
            val cSnap = docRef.collection("chunks").document(i.toString()).get().await()
            val part = cSnap.getString("data").orEmpty()
            if (part.isNotEmpty()) out.write(android.util.Base64.decode(part, android.util.Base64.DEFAULT))
        }
        target.writeBytes(out.toByteArray())
        target
    }

    fun deleteReceiptFileAsync(fileId: String) {
        val uid = _status.value.uid ?: return
        scope.launch(Dispatchers.IO) {
            runCatching {
                val docRef = filesCol(uid).document(fileId)
                val snap = docRef.get().await()
                val chunkCount = (snap.getLong("chunkCount") ?: 1L).toInt().coerceIn(1, 6)
                for (i in 1 until chunkCount) {
                    runCatching { docRef.collection("chunks").document(i.toString()).delete().await() }
                }
                docRef.delete().await()
            }
        }
    }
}

/**
 * What this phone and the cloud last agreed on, per currency (accounts and the like, and each month) and for
 * the vault: record key to content hash. Kept in `filesDir/sync`, one file per currency.
 */
class SyncBases(private val dir: File) {
    private val cache = ConcurrentHashMap<String, JSONObject>()

    private fun file(name: String) = File(dir, "$name.json")

    private fun load(name: String): JSONObject = cache.getOrPut(name) {
        runCatching { JSONObject(file(name).readText()) }.getOrElse { JSONObject() }
    }

    private fun save(name: String) {
        dir.mkdirs()
        val tmp = File(dir, "$name.json.tmp")
        tmp.writeText(load(name).toString())
        if (!tmp.renameTo(file(name))) { file(name).writeText(tmp.readText()); tmp.delete() }
    }

    private fun JSONObject?.toMap(): Map<String, String> =
        this?.let { o -> o.keys().asSequence().associateWith { o.optString(it) } }.orEmpty()

    private fun Map<String, String>.toJson() = JSONObject().also { o -> forEach { (k, v) -> o.put(k, v) } }

    /** The bases belong to one account; signing in as someone else starts afresh. */
    @Synchronized fun useAccount(uid: String) {
        val owner = runCatching { File(dir, "owner").readText() }.getOrNull()
        if (owner != uid) {
            clear()
            dir.mkdirs()
            File(dir, "owner").writeText(uid)
        }
    }

    @Synchronized fun clear() {
        cache.clear()
        dir.listFiles()?.forEach { it.delete() }
    }

    fun meta(code: String): Map<String, String> = load(code).optJSONObject("meta").toMap()
    @Synchronized fun setMeta(code: String, h: Map<String, String>) { load(code).put("meta", h.toJson()); save(code) }

    fun month(code: String, m: String): Map<String, String> = load(code).optJSONObject("months")?.optJSONObject(m).toMap()
    fun monthKeys(code: String): List<String> = load(code).optJSONObject("months")?.keys()?.asSequence()?.toList().orEmpty()
    @Synchronized fun setMonth(code: String, m: String, h: Map<String, String>) {
        val root = load(code)
        val months = root.optJSONObject("months") ?: JSONObject().also { root.put("months", it) }
        if (h.isEmpty()) months.remove(m) else months.put(m, h.toJson())
        save(code)
    }

    fun vault(): Map<String, String> = load("_vault").optJSONObject("items").toMap()
    @Synchronized fun setVault(h: Map<String, String>) { load("_vault").put("items", h.toJson()); save("_vault") }
}
