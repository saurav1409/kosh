package app.kosh

import app.kosh.data.Account
import app.kosh.data.AccountType
import app.kosh.data.Backup
import app.kosh.data.BackupContent
import app.kosh.data.Cadence
import app.kosh.data.Category
import app.kosh.data.Holding
import app.kosh.data.HoldingKind
import app.kosh.data.MerchantRule
import app.kosh.data.MissedAlert
import app.kosh.data.NwPoint
import app.kosh.data.Person
import app.kosh.data.Recurring
import app.kosh.data.Setting
import app.kosh.data.Source
import app.kosh.data.Txn
import app.kosh.data.TxnType
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A backup must bring back every field of every table exactly as it was. */
class BackupTest {
    /** One of everything, with every field set to something other than its default. */
    private val full = BackupContent(
        accounts = listOf(
            Account(7, "HDFC Card", AccountType.CREDIT_CARD, -1234.5, "4321", "HDFC", statementDay = 12, creditLimit = 200000.0, dueDay = 2),
        ),
        txns = listOf(
            Txn(
                id = 41, amount = 99.75, type = TxnType.TRANSFER, accountId = 7, toAccountId = 8, category = "Investment",
                note = "SIP", timestamp = 1_763_000_000_000, source = Source.SMS, reviewed = false, rawText = "Rs 99.75 debited",
                refNo = "UPI123", altText = "second alert", personId = 3, holdingId = 5, tags = "goa-trip,reimbursable", photo = "proof-1.jpg",
                warranty = """{"expiryDate":"2028-11-05","brandModel":"Sony WH-1000XM5","serialNumber":"SN-42"}""",
                refundFor = "Shopping", recurringId = 9L,
            ),
        ),
        categories = listOf(Category("Office Chai", "☕", income = true, budget = 1500.0)),
        holdings = listOf(
            Holding(
                id = 5, name = "SBI FD", kind = HoldingKind.FD, invested = 100000.0, currentValue = 104000.0, note = "auto-renew",
                institution = "SBI", reference = "FD-889", rate = 7.1, startDate = "2025-01-01", maturityDate = "2027-01-01",
                maturityValue = 115000.0, units = 1.0, monthly = 0.5, risk = "Low",
            ),
        ),
        people = listOf(Person(3, "Ajit", -250.0)),
        rules = listOf(MerchantRule("phonepe wallet", "Office Chai", rename = "Chai", accountId = 7, tags = "office")),
        recurring = listOf(
            Recurring(
                id = 9, amount = 15000.0, type = TxnType.EXPENSE, accountId = 7, toAccountId = 8, category = "Rent", note = "flat",
                dayOfMonth = 5, lastPosted = "2026-11-05", personId = 3, holdingId = 5, cadence = Cadence.QUARTERLY, paused = true,
            ),
        ),
        points = listOf(NwPoint("2026-11-01", 523000.0)),
        settings = listOf(Setting("budget.total", "40000.0")),
        missed = listOf(MissedAlert(11, "AD-HDFCBK", "Rs 20 spent", 1_763_000_000_001, Source.NOTIFICATION, dismissed = true)),
        photos = mapOf("proof-1.jpg" to "/9j/4AAQSkZJRg=="),
    )

    private fun roundTrip(c: BackupContent) = Backup.read(JSONObject(Backup.write(c)))

    @Test fun everyTableAndFieldSurvivesARoundTrip() {
        val back = roundTrip(full)
        assertEquals(full.accounts, back.accounts)
        assertEquals(full.txns, back.txns)
        assertEquals(full.categories, back.categories)
        assertEquals(full.holdings, back.holdings)
        assertEquals(full.people, back.people)
        assertEquals(full.rules, back.rules)
        assertEquals(full.recurring, back.recurring)
        assertEquals(full.points, back.points)
        assertEquals(full.settings, back.settings)
        assertEquals(full.missed, back.missed)
        assertEquals(full.photos, back.photos)
        assertEquals(full, back)
    }

    /**
     * Guards the test above: if a field is added to a table and left out of the fixture, the round trip would
     * pass without checking it. Every field of every fixture row must be filled in.
     */
    @Test fun fixtureFillsEveryField() {
        val rows = listOf(full.accounts, full.txns, full.categories, full.holdings, full.people, full.rules,
            full.recurring, full.points, full.settings, full.missed).flatten()
        for (row in rows) for (f in row.javaClass.declaredFields) {
            if (java.lang.reflect.Modifier.isStatic(f.modifiers)) continue
            f.isAccessible = true
            assertNotNull("${row.javaClass.simpleName}.${f.name} is not set in the fixture", f.get(row))
        }
        // And BackupContent itself: a new table must be added to the fixture (and so to the file).
        for (f in BackupContent::class.java.declaredFields) {
            f.isAccessible = true
            val list = f.get(full) as? List<*> ?: continue
            assertTrue("BackupContent.${f.name} is empty in the fixture", list.isNotEmpty())
        }
    }

    @Test fun emptyAndMissingValuesStayEmpty() {
        val bare = BackupContent(
            accounts = listOf(Account(1, "Cash", AccountType.CASH)),
            txns = listOf(Txn(2, 10.0, TxnType.EXPENSE, category = "Food", timestamp = 5)),
        )
        assertEquals(bare, roundTrip(bare))
    }

    /** Files saved by the previous version had no transaction ids and no unread alerts. */
    @Test fun olderBackupsStillRestore() {
        val old = """{"koshBackup":2,
            "accounts":[{"id":3,"name":"Bank","type":"BANK","openingBalance":500}],
            "txns":[{"amount":12.5,"type":"EXPENSE","accountId":3,"category":"Food","note":"","timestamp":100,"source":"MANUAL","reviewed":true}],
            "rules":[{"merchant":"swiggy","category":"Food"}]}"""
        val c = Backup.read(JSONObject(old))
        assertEquals(1, c.txns.size)
        assertEquals(0L, c.txns[0].id)
        assertEquals(3L, c.txns[0].accountId)
        assertEquals(MerchantRule("swiggy", "Food"), c.rules.single())
        assertTrue(c.missed.isEmpty())
    }
}
