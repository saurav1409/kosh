package app.kosh

import app.kosh.data.Account
import app.kosh.data.AccountType
import app.kosh.data.AppData
import app.kosh.data.Cadence
import app.kosh.data.Recurring
import app.kosh.data.Reminders
import app.kosh.data.Txn
import app.kosh.data.TxnType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class RecurringNotificationTest {

    @Test
    fun bankLowBalanceNotifiesOneDayBeforeWithShortfallDetails() {
        val today = LocalDate.of(2026, 12, 20)
        val hdfc = Account(id = 1L, name = "HDFC", type = AccountType.BANK, openingBalance = 6_000.0)
        val emi = Recurring(
            id = 10L,
            amount = 10_000.0,
            type = TxnType.EXPENSE,
            accountId = 1L,
            category = "EMI",
            note = "Car EMI",
            dayOfMonth = 21,
            cadence = Cadence.MONTHLY,
            lastPosted = "2026-11-21",
        )
        val data = AppData(accounts = listOf(hdfc), recurring = listOf(emi))

        val list = Reminders.upcoming(data, today = today, withinDays = 7) { "₹${it.toInt()}" }
        assertEquals(1, list.size)
        val r = list.first()
        assertTrue(r.notify)
        assertTrue(r.urgent)
        assertEquals("⚠️", r.emoji)
        assertEquals("Low balance in HDFC for Car EMI", r.title)
        assertTrue(r.detail.contains("₹6000"))
        assertTrue(r.detail.contains("short by ₹4000"))
    }

    @Test
    fun creditCardLowAvailableLimitTriggersUrgentNotification() {
        val today = LocalDate.of(2026, 12, 20)
        // Limit 50,000; already spent 49,200 -> only 800 limit left
        val card = Account(id = 2L, name = "Regalia Gold", type = AccountType.CREDIT_CARD, openingBalance = 0.0, creditLimit = 50_000.0)
        val spend = Txn(id = 1L, amount = 49_200.0, type = TxnType.EXPENSE, accountId = 2L, category = "Shopping", timestamp = 1_700_000_000_000L)
        val sub = Recurring(
            id = 11L,
            amount = 1_500.0,
            type = TxnType.EXPENSE,
            accountId = 2L,
            category = "Subscriptions",
            note = "Netflix & Prime",
            dayOfMonth = 21,
            cadence = Cadence.MONTHLY,
            lastPosted = "2026-11-21",
        )
        val data = AppData(accounts = listOf(card), txns = listOf(spend), recurring = listOf(sub))

        val list = Reminders.upcoming(data, today = today, withinDays = 7) { "₹${it.toInt()}" }
        assertEquals(1, list.size)
        val r = list.first()
        assertTrue(r.notify)
        assertTrue(r.urgent)
        assertEquals("Low limit in Regalia Gold for Netflix & Prime", r.title)
        assertTrue(r.detail.contains("₹800"))
        assertTrue(r.detail.contains("short by ₹700"))
    }

    @Test
    fun stackedPaymentsFromSameAccountDetectCombinedShortfall() {
        val today = LocalDate.of(2026, 12, 20)
        val hdfc = Account(id = 1L, name = "HDFC", type = AccountType.BANK, openingBalance = 10_000.0)
        val emi = Recurring(
            id = 10L, amount = 8_000.0, type = TxnType.EXPENSE, accountId = 1L,
            category = "EMI", note = "Bike EMI", dayOfMonth = 21, lastPosted = "2026-11-21",
        )
        val sip = Recurring(
            id = 11L, amount = 5_000.0, type = TxnType.TRANSFER, accountId = 1L,
            category = "Investment", note = "Nifty SIP", dayOfMonth = 21, lastPosted = "2026-11-21",
        )
        val data = AppData(accounts = listOf(hdfc), recurring = listOf(emi, sip))

        val sf = Reminders.recurringShortfall(data, emi, LocalDate.of(2026, 12, 21), today)
        assertNotNull(sf)
        assertEquals(2, sf!!.combinedCount)
        assertEquals(13_000.0, sf.totalNeeded, 0.01)
        assertEquals(3_000.0, sf.shortBy, 0.01)
    }

    @Test
    fun sufficientBalanceSendsNormalOneDayBeforeNotification() {
        val today = LocalDate.of(2026, 12, 20)
        val hdfc = Account(id = 1L, name = "HDFC", type = AccountType.BANK, openingBalance = 50_000.0)
        val sub = Recurring(
            id = 12L, amount = 649.0, type = TxnType.EXPENSE, accountId = 1L,
            category = "Subscriptions", note = "Netflix", dayOfMonth = 21, lastPosted = "2026-11-21",
        )
        val data = AppData(accounts = listOf(hdfc), recurring = listOf(sub))

        assertNull(Reminders.recurringShortfall(data, sub, LocalDate.of(2026, 12, 21), today))
        val list = Reminders.upcoming(data, today = today, withinDays = 7) { "₹${it.toInt()}" }
        assertEquals(1, list.size)
        assertTrue(list[0].notify)
        assertFalse(list[0].urgent)
        assertEquals("Netflix due", list[0].title)
        assertTrue(list[0].detail.contains("from HDFC"))
    }
}
