package app.kosh

import app.kosh.data.Backup
import app.kosh.data.BackupContent
import app.kosh.data.Category
import app.kosh.data.CurrencySpec
import app.kosh.data.FullBackup
import app.kosh.data.SyncMerge
import app.kosh.data.Txn
import app.kosh.data.TxnType
import app.kosh.data.VaultCrypto
import app.kosh.data.WorkspaceBackup
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset

/** Two devices editing the same data must never lose each other's changes. */
class SyncMergeTest {
    private val zone = ZoneOffset.UTC
    private val month = YearMonth.of(2026, 5)
    private fun at(day: Int) = LocalDateTime.of(2026, 5, day, 12, 0).toInstant(zone).toEpochMilli()
    private fun txn(id: Long, sync: String, amount: Double, day: Int = 3, note: String = "") =
        Txn(id = id, syncId = sync, amount = amount, type = TxnType.EXPENSE, category = "Food", note = note, timestamp = at(day))

    private fun hashOf(s: String) = SyncMerge.hash(s)

    // ------------------------------------------------------------------ merge3

    @Test fun mergeKeepsBothSidesChanges() {
        val base = mapOf("a" to hashOf("1"), "b" to hashOf("1"))
        val local = mapOf("a" to "2", "b" to "1")          // a edited here
        val remote = mapOf("a" to "1", "b" to "3", "c" to "9") // b edited and c added elsewhere
        val m = SyncMerge.merge3(local, remote, base, ::hashOf)
        assertEquals(mapOf("a" to "2", "b" to "3", "c" to "9"), m.records)
        assertTrue(m.pushNeeded)
    }

    @Test fun deletionOnEitherSideWins() {
        val base = mapOf("a" to hashOf("1"), "b" to hashOf("1"))
        val m = SyncMerge.merge3(mapOf("b" to "1"), mapOf("a" to "1"), base, ::hashOf)
        assertTrue(m.records.isEmpty())
    }

    @Test fun editBeatsDeleteOnTheOtherSide() {
        val base = mapOf("a" to hashOf("1"))
        val m = SyncMerge.merge3(mapOf("a" to "2"), emptyMap(), base, ::hashOf)
        assertEquals(mapOf("a" to "2"), m.records)
        assertTrue(m.pushNeeded)
    }

    @Test fun nothingToPushWhenLocalMatchesCloud() {
        val m = SyncMerge.merge3(mapOf("a" to "1"), mapOf("a" to "1"), emptyMap(), ::hashOf)
        assertFalse(m.pushNeeded)
    }

    // ------------------------------------------------------------------ months of transactions

    @Test fun sameRowIdOnTwoDevicesDoesNotOverwrite() {
        // Both phones numbered their own transaction 7; they are different payments.
        val mine = txn(7, "s-mine", 100.0)
        val theirs = txn(7, "s-theirs", 250.0)
        val plan = SyncMerge.planMonth(listOf(mine), month, listOf(theirs to true), emptyMap(), zone)
        assertEquals(1, plan.inserts.size)
        assertEquals(0L, plan.inserts[0].id) // gets a fresh row here
        assertEquals("s-theirs", plan.inserts[0].syncId)
        assertTrue(plan.updates.isEmpty())
        assertTrue(plan.deletes.isEmpty())
        assertTrue(plan.pushNeeded) // the cloud is missing ours
    }

    @Test fun cloudEditUpdatesTheRowHere() {
        val mine = txn(3, "s1", 100.0)
        val base = SyncMerge.hashes(listOf(mine))
        val edited = txn(99, "s1", 120.0)
        val plan = SyncMerge.planMonth(listOf(mine), month, listOf(edited to true), base, zone)
        assertEquals(listOf(edited.copy(id = 3)), plan.updates)
        assertFalse(plan.pushNeeded)
    }

    @Test fun cloudDeleteRemovesTheRowHere() {
        val a = txn(1, "s1", 10.0)
        val b = txn(2, "s2", 20.0)
        val base = SyncMerge.hashes(listOf(a, b))
        val plan = SyncMerge.planMonth(listOf(a, b), month, listOf(a to true), base, zone)
        assertEquals(listOf(b), plan.deletes)
    }

    @Test fun emptiedMonthInCloudEmptiesItHere() {
        val a = txn(1, "s1", 10.0)
        val plan = SyncMerge.planMonth(listOf(a), month, emptyList(), SyncMerge.hashes(listOf(a)), zone)
        assertEquals(listOf(a), plan.deletes)
    }

    @Test fun paymentCapturedOnBothPhonesIsKeptOnce() {
        val mine = txn(5, "s-mine", 499.0, note = "Swiggy")
        val theirs = txn(8, "s-theirs", 499.0, note = "Swiggy")
        val plan = SyncMerge.planMonth(listOf(mine), month, listOf(theirs to true), emptyMap(), zone)
        assertTrue(plan.inserts.isEmpty())
        assertTrue(plan.deletes.isEmpty())
        // The copy here takes the cloud's sync id, so both devices call it the same.
        assertEquals(listOf(mine.copy(syncId = "s-theirs")), plan.updates)
    }

    @Test fun olderCloudCopyWithoutIdsMatchesTheSamePayments() {
        val mine = txn(5, "s-mine", 499.0, note = "Swiggy")
        val legacy = txn(5, "random-from-reader", 499.0, note = "Swiggy")
        val plan = SyncMerge.planMonth(listOf(mine), month, listOf(legacy to false), emptyMap(), zone)
        assertTrue(plan.inserts.isEmpty())
        assertTrue(plan.updates.isEmpty())
        assertTrue(plan.deletes.isEmpty())
        assertTrue(plan.pushNeeded) // write it back with ids
        assertTrue(plan.remoteBase.isEmpty())
    }

    @Test fun moveToAnotherMonthIsNotADuplicate() {
        val april = Txn(id = 4, syncId = "s1", amount = 50.0, type = TxnType.EXPENSE, category = "Food",
            timestamp = LocalDateTime.of(2026, 4, 30, 12, 0).toInstant(zone).toEpochMilli())
        val movedToMay = april.copy(id = 77, timestamp = at(1))
        val plan = SyncMerge.planMonth(listOf(april), month, listOf(movedToMay to true), emptyMap(), zone)
        assertTrue(plan.inserts.isEmpty())
        assertEquals(1, plan.updates.size)
        assertEquals(4L, plan.updates[0].id)
        assertEquals(at(1), plan.updates[0].timestamp)
    }

    // ------------------------------------------------------------------ accounts, categories and the rest

    @Test fun firstSyncDoesNotBringBackCategoriesDeletedElsewhere() {
        val local = BackupContent(categories = listOf(Category("Food", "🍔"), Category("Fuel", "⛽")))
        val remote = BackupContent(categories = listOf(Category("Food", "🍔")))
        val (merged, _) = SyncMerge.mergeMeta(local, remote, emptyMap())
        assertEquals(listOf("Food"), merged.categories.map { it.name })
    }

    // ------------------------------------------------------------------ vault encryption

    @Test fun vaultSealsAndOpensWithThePassphrase() {
        val salt = VaultCrypto.newSalt()
        val key = VaultCrypto.deriveKey("correct horse", salt, 1000)
        val sealed = VaultCrypto.seal("""{"items":[]}""", key, salt, 1000)
        assertTrue(VaultCrypto.isSealed(sealed))
        assertFalse(sealed.contains("items"))
        assertEquals("""{"items":[]}""", VaultCrypto.openWithPassphrase(sealed, "correct horse"))
    }

    @Test(expected = VaultCrypto.WrongPassphrase::class)
    fun wrongPassphraseIsRefused() {
        val salt = VaultCrypto.newSalt()
        val sealed = VaultCrypto.seal("secret", VaultCrypto.deriveKey("right one", salt, 1000), salt, 1000)
        VaultCrypto.openWithPassphrase(sealed, "wrong one")
    }

    @Test fun plainPayloadIsNotSealed() {
        assertFalse(VaultCrypto.isSealed("""{"vaultVersion":1,"items":[]}"""))
        assertFalse(VaultCrypto.isSealed(null))
    }

    // ------------------------------------------------------------------ full backups

    @Test fun fullBackupKeepsEveryCurrencyAndTheVault() {
        val inr = CurrencySpec("INR", "₹", "Indian rupee", indianGrouping = true)
        val usd = CurrencySpec("USD", "$", "US dollar")
        val salt = VaultCrypto.newSalt()
        val vault = VaultCrypto.seal("{}", VaultCrypto.deriveKey("passphrase", salt, 1000), salt, 1000)
        val b = FullBackup(
            listOf(
                WorkspaceBackup(inr, BackupContent(txns = listOf(txn(1, "s1", 10.0)))),
                WorkspaceBackup(usd, BackupContent(txns = listOf(txn(1, "s2", 20.0)))),
            ),
            vault,
        )
        val root = JSONObject(Backup.writeFull(b))
        assertTrue(Backup.isFullBackup(root))
        val back = Backup.readFull(root)
        assertEquals(listOf("INR", "USD"), back.workspaces.map { it.currency.code })
        assertEquals("s2", back.workspaces[1].content.txns.single().syncId)
        assertEquals("{}", VaultCrypto.openWithPassphrase(back.vault!!, "passphrase"))
    }

    @Test fun fullBackupWithoutVault() {
        val b = FullBackup(listOf(WorkspaceBackup(CurrencySpec("EUR", "€", "Euro"), BackupContent())))
        assertNull(Backup.readFull(JSONObject(Backup.writeFull(b))).vault)
    }
}
