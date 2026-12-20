package app.kosh

import app.kosh.data.AppData
import app.kosh.data.ReceiptAttachment
import app.kosh.data.Reminders
import app.kosh.data.Txn
import app.kosh.data.TxnType
import app.kosh.data.WarrantyCodec
import app.kosh.data.WarrantyInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class WarrantyTest {

    @Test
    fun codecRoundTripAndEmptyReturnsNull() {
        assertNull(WarrantyCodec.write(WarrantyInfo()))
        assertNull(WarrantyCodec.parse(null))
        assertNull(WarrantyCodec.parse(""))

        val original = WarrantyInfo(
            expiryDate = "2027-12-20",
            extendedExpiryDate = "2028-12-20",
            brandModel = "Apple MacBook Pro M4",
            serialNumber = "C02X12345",
            supportContact = "1800-102-9999",
            notes = "AppleCare+ included",
            attachments = listOf(
                ReceiptAttachment("rcpt_1.pdf", "Invoice.pdf", "application/pdf", 245_000L),
                ReceiptAttachment("rcpt_2.jpg", "WarrantyCard.jpg", "image/jpeg", 120_000L),
            ),
        )
        val json = WarrantyCodec.write(original)
        val parsed = WarrantyCodec.parse(json)
        assertEquals(original, parsed)
        assertEquals(LocalDate.of(2028, 12, 20), parsed?.effectiveExpiry())
        assertTrue(parsed!!.attachments[0].isPdf)
    }

    @Test
    fun remindersSurfaceExpiringWarrantyWithin30Days() {
        val today = LocalDate.of(2026, 12, 20)
        val info = WarrantyInfo(
            expiryDate = today.plusDays(7).toString(),
            brandModel = "LG OLED TV",
            serialNumber = "LG-9988",
        )
        val txn = Txn(
            id = 1L,
            amount = 125_000.0,
            type = TxnType.EXPENSE,
            category = "Shopping",
            note = "TV purchase",
            timestamp = 1_700_000_000_000L,
            warranty = WarrantyCodec.write(info),
        )
        val data = AppData(txns = listOf(txn))
        val upcoming = Reminders.upcoming(data, today = today, withinDays = 30) { "₹${it.toInt()}" }
        assertEquals(1, upcoming.size)
        assertEquals("🛡️", upcoming[0].emoji)
        assertEquals("LG OLED TV warranty expires", upcoming[0].title)
        assertEquals(7, upcoming[0].daysLeft)
        assertTrue(upcoming[0].notify)
    }
}
