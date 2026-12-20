package app.kosh.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Dao
interface KoshDao {
    @Query("SELECT * FROM accounts ORDER BY id") fun accounts(): Flow<List<Account>>
    @Query("SELECT * FROM txns ORDER BY timestamp DESC, id DESC") fun txns(): Flow<List<Txn>>
    @Query("SELECT * FROM categories ORDER BY income, name") fun categories(): Flow<List<Category>>
    @Query("SELECT * FROM holdings ORDER BY currentValue DESC") fun holdings(): Flow<List<Holding>>
    @Query("SELECT * FROM people ORDER BY name") fun people(): Flow<List<Person>>
    @Query("SELECT * FROM networth_points ORDER BY day") fun points(): Flow<List<NwPoint>>
    @Query("SELECT * FROM missed_alerts WHERE dismissed = 0 ORDER BY timestamp DESC") fun missed(): Flow<List<MissedAlert>>
    @Query("SELECT * FROM recurring ORDER BY dayOfMonth, id") fun recurring(): Flow<List<Recurring>>
    @Query("SELECT * FROM settings") fun settings(): Flow<List<Setting>>
    @Query("SELECT * FROM merchant_rules ORDER BY merchant") fun rules(): Flow<List<MerchantRule>>

    @Query("SELECT * FROM accounts") suspend fun accountsNow(): List<Account>
    @Query("SELECT * FROM txns") suspend fun txnsNow(): List<Txn>
    @Query("SELECT * FROM txns WHERE id = :id") suspend fun txn(id: Long): Txn?
    @Query("SELECT photo FROM txns WHERE photo IS NOT NULL") suspend fun photosNow(): List<String>
    @Query("SELECT * FROM categories") suspend fun categoriesNow(): List<Category>
    @Query("SELECT * FROM holdings") suspend fun holdingsNow(): List<Holding>
    @Query("SELECT * FROM people") suspend fun peopleNow(): List<Person>
    @Query("SELECT * FROM merchant_rules") suspend fun rulesNow(): List<MerchantRule>
    @Query("SELECT COUNT(*) FROM categories") suspend fun categoryCount(): Int
    @Query("SELECT * FROM networth_points ORDER BY day") suspend fun pointsNow(): List<NwPoint>
    @Query("SELECT * FROM recurring") suspend fun recurringNow(): List<Recurring>
    @Query("SELECT * FROM settings") suspend fun settingsNow(): List<Setting>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(s: Setting)
    @Query("DELETE FROM settings WHERE name = :name") suspend fun clearSetting(name: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(m: MissedAlert): Long
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(r: Recurring): Long
    @Delete suspend fun delete(r: Recurring)
    @Query("UPDATE missed_alerts SET dismissed = 1 WHERE id = :id") suspend fun dismissMissed(id: Long)
    @Query("UPDATE missed_alerts SET dismissed = 1") suspend fun dismissAllMissed()
    /** A notification is often posted again with a new time, so for those the text alone identifies it. */
    @Query("SELECT COUNT(*) FROM missed_alerts WHERE body = :body AND (timestamp = :ts OR source = 'NOTIFICATION')")
    suspend fun countMissed(body: String, ts: Long): Int
    @Query("DELETE FROM missed_alerts WHERE id NOT IN (SELECT id FROM missed_alerts ORDER BY timestamp DESC LIMIT 300)")
    suspend fun trimMissed()

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(a: Account): Long
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(t: Txn): Long
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(c: Category)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun putIfAbsent(c: Category)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(h: Holding): Long
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(p: Person): Long
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(p: NwPoint)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(r: MerchantRule)
    @Query("SELECT * FROM merchant_rules WHERE merchant = :key") suspend fun rule(key: String): MerchantRule?
    @Query("SELECT * FROM txns WHERE reviewed = 0 AND rawText IS NOT NULL") suspend fun pendingCaptured(): List<Txn>
    @Query("SELECT * FROM missed_alerts WHERE dismissed = 0") suspend fun missedNow(): List<MissedAlert>
    @Query("SELECT * FROM missed_alerts") suspend fun missedAll(): List<MissedAlert>

    @Delete suspend fun delete(t: Txn)
    @Delete suspend fun delete(h: Holding)
    @Delete suspend fun delete(p: Person)
    @Delete suspend fun delete(a: Account)
    @Delete suspend fun delete(c: Category)
    @Delete suspend fun delete(r: MerchantRule)
    @Delete suspend fun delete(m: MissedAlert)

    @Query("UPDATE txns SET accountId = NULL WHERE accountId = :id") suspend fun detachFrom(id: Long)
    @Query("UPDATE txns SET toAccountId = NULL WHERE toAccountId = :id") suspend fun detachTo(id: Long)
    @Query("UPDATE txns SET category = :to WHERE category = :from") suspend fun recategorize(from: String, to: String)
    @Query("UPDATE txns SET reviewed = 1 WHERE reviewed = 0") suspend fun markAllReviewed()

    // --- capture / de-duplication helpers ---
    @Query("SELECT COUNT(*) FROM txns WHERE rawText = :raw AND timestamp = :ts")
    suspend fun countRaw(raw: String, ts: Long): Int

    @Query("SELECT COUNT(*) FROM txns WHERE refNo = :ref") suspend fun countRef(ref: String): Int
    @Query("SELECT * FROM txns WHERE refNo = :ref") suspend fun byRef(ref: String): List<Txn>
    @Query("SELECT * FROM txns WHERE timestamp BETWEEN :from AND :to") suspend fun between(from: Long, to: Long): List<Txn>

    @Query("SELECT * FROM txns WHERE amount = :amount AND timestamp BETWEEN :from AND :to")
    suspend fun near(amount: Double, from: Long, to: Long): List<Txn>

    @Query("SELECT MAX(timestamp) FROM txns WHERE accountId = :id OR toAccountId = :id")
    suspend fun latestFor(id: Long): Long?

    @Query(
        """SELECT COALESCE(SUM(CASE
             WHEN type = 'INCOME' AND accountId = :id THEN amount
             WHEN type = 'EXPENSE' AND accountId = :id THEN -amount
             WHEN type = 'TRANSFER' AND accountId = :id AND (toAccountId IS NULL OR toAccountId != :id) THEN -amount
             WHEN type = 'TRANSFER' AND toAccountId = :id AND (accountId IS NULL OR accountId != :id) THEN amount
             ELSE 0 END), 0)
           FROM txns WHERE accountId = :id OR toAccountId = :id"""
    )
    suspend fun movement(id: Long): Double

    @Query("DELETE FROM accounts") suspend fun wipeAccounts()
    @Query("DELETE FROM txns") suspend fun wipeTxns()
    @Query("DELETE FROM categories") suspend fun wipeCategories()
    @Query("DELETE FROM holdings") suspend fun wipeHoldings()
    @Query("DELETE FROM people") suspend fun wipePeople()
    @Query("DELETE FROM networth_points") suspend fun wipePoints()
    @Query("DELETE FROM merchant_rules") suspend fun wipeRules()
    @Query("DELETE FROM missed_alerts") suspend fun wipeMissed()
    @Query("DELETE FROM recurring") suspend fun wipeRecurring()
    @Query("DELETE FROM settings") suspend fun wipeSettings()
}

@Database(
    entities = [
        Account::class, Txn::class, Category::class, Holding::class, Person::class, NwPoint::class, MerchantRule::class,
        MissedAlert::class, Recurring::class, Setting::class,
    ],
    version = 11,
    exportSchema = false,
)
abstract class KoshDb : RoomDatabase() {
    abstract fun dao(): KoshDao

    companion object {
        fun open(context: Context, dbName: String = "kosh.db"): KoshDb =
            Room.databaseBuilder(context.applicationContext, KoshDb::class.java, dbName)
                .addMigrations(object : androidx.room.migration.Migration(1, 2) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        db.execSQL("ALTER TABLE accounts ADD COLUMN statementDay INTEGER")
                    }
                }, object : androidx.room.migration.Migration(2, 3) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        db.execSQL("ALTER TABLE accounts ADD COLUMN creditLimit REAL")
                    }
                }, object : androidx.room.migration.Migration(3, 4) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        listOf(
                            "institution TEXT", "reference TEXT", "rate REAL", "startDate TEXT", "maturityDate TEXT",
                            "maturityValue REAL", "units REAL", "monthly REAL", "risk TEXT",
                        ).forEach { db.execSQL("ALTER TABLE holdings ADD COLUMN $it") }
                    }
                }, object : androidx.room.migration.Migration(4, 5) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        db.execSQL("ALTER TABLE accounts ADD COLUMN dueDay INTEGER")
                        listOf("altText TEXT", "personId INTEGER", "holdingId INTEGER")
                            .forEach { db.execSQL("ALTER TABLE txns ADD COLUMN $it") }
                        db.execSQL(
                            "CREATE TABLE IF NOT EXISTS missed_alerts (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                                "sender TEXT, body TEXT NOT NULL, timestamp INTEGER NOT NULL, source TEXT NOT NULL, dismissed INTEGER NOT NULL)"
                        )
                        db.execSQL(
                            "CREATE TABLE IF NOT EXISTS recurring (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, amount REAL NOT NULL, " +
                                "type TEXT NOT NULL, accountId INTEGER, toAccountId INTEGER, category TEXT NOT NULL, note TEXT NOT NULL, " +
                                "dayOfMonth INTEGER NOT NULL, lastPosted TEXT, personId INTEGER, holdingId INTEGER)"
                        )
                    }
                }, object : androidx.room.migration.Migration(6, 7) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        listOf("rename TEXT", "accountId INTEGER", "tags TEXT")
                            .forEach { db.execSQL("ALTER TABLE merchant_rules ADD COLUMN $it") }
                    }
                }, object : androidx.room.migration.Migration(7, 8) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        db.execSQL("ALTER TABLE txns ADD COLUMN photo TEXT")
                    }
                }, object : androidx.room.migration.Migration(5, 6) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        db.execSQL("ALTER TABLE txns ADD COLUMN tags TEXT")
                        db.execSQL("CREATE TABLE IF NOT EXISTS settings (name TEXT NOT NULL, value TEXT NOT NULL, PRIMARY KEY(name))")
                    }
                }, object : androidx.room.migration.Migration(8, 9) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        db.execSQL("ALTER TABLE txns ADD COLUMN refundFor TEXT")
                        db.execSQL("ALTER TABLE txns ADD COLUMN recurringId INTEGER")
                        db.execSQL("ALTER TABLE recurring ADD COLUMN cadence TEXT NOT NULL DEFAULT 'MONTHLY'")
                        db.execSQL("ALTER TABLE recurring ADD COLUMN paused INTEGER NOT NULL DEFAULT 0")
                    }
                }, object : androidx.room.migration.Migration(9, 10) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        // Every existing transaction gets its own random sync id (a UUID-shaped hex string).
                        db.execSQL("ALTER TABLE txns ADD COLUMN syncId TEXT NOT NULL DEFAULT ''")
                        db.execSQL(
                            "UPDATE txns SET syncId = lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-' || " +
                                "hex(randomblob(2)) || '-' || hex(randomblob(2)) || '-' || hex(randomblob(6)))"
                        )
                    }
                }, object : androidx.room.migration.Migration(10, 11) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        db.execSQL("ALTER TABLE txns ADD COLUMN warranty TEXT")
                    }
                })
                .build()
    }
}
