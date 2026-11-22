package app.kosh

import app.kosh.capture.AlertParser
import app.kosh.capture.ParsedAlert
import app.kosh.data.Dedup
import app.kosh.data.Source
import app.kosh.data.Txn
import app.kosh.data.TxnType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class DedupTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val noon = 1_794_000_000_000L // an arbitrary moment
    private val min = 60_000L

    private fun alert(amount: Double = 349.0, type: TxnType = TxnType.EXPENSE, ref: String? = null) =
        ParsedAlert(amount, type, "Swiggy", "4821", false, "HDFC", ref, null, false)

    private fun txn(
        source: Source, at: Long = noon, raw: String? = null, alt: String? = null, type: TxnType = TxnType.EXPENSE,
        account: Long? = 1, ref: String? = null,
    ) = Txn(id = 7, amount = 349.0, type = type, accountId = account, category = "Food", timestamp = at, source = source, rawText = raw, altText = alt, refNo = ref)

    private fun check(p: ParsedAlert, at: Long, source: Source, raw: String, existing: List<Txn>, account: Long? = 1, refSeen: Boolean = false) =
        Dedup.check(p, at, source, raw, account, existing, refSeen, zone)

    private val sms = "Sent Rs.349.00 From HDFC Bank A/C *4821 To SWIGGY On 15/11/26 Ref 631912345678"
    private val push = "HDFC Bank. Rs 349.00 debited from A/c XX4821 to SWIGGY via UPI"

    @Test fun smsThenAppNotificationIsOnePayment() {
        val r = check(alert(), noon + 2 * min, Source.NOTIFICATION, push, listOf(txn(Source.SMS, raw = sms)))
        assertTrue(r is Dedup.Result.Absorb && r.asSecondAlert)
    }

    @Test fun notificationThenSmsIsOnePayment() {
        val r = check(alert(), noon + 1 * min, Source.SMS, sms, listOf(txn(Source.NOTIFICATION, raw = push)))
        assertTrue(r is Dedup.Result.Absorb && r.asSecondAlert)
    }

    @Test fun twoAppsNotifyingTheSamePaymentIsOnePayment() {
        val mail = "HDFC Bank InstaAlerts. Dear Customer, Rs.349.00 has been debited from account 4821 to VPA swiggy@icici"
        val r = check(alert(), noon + 4 * min, Source.NOTIFICATION, mail, listOf(txn(Source.NOTIFICATION, raw = push)))
        assertTrue(r is Dedup.Result.Absorb)
    }

    @Test fun repostedNotificationIsDropped() {
        assertEquals(Dedup.Result.Duplicate, check(alert(), noon + 3 * min, Source.NOTIFICATION, push, listOf(txn(Source.NOTIFICATION, raw = push))))
        // …also once it has been attached to the SMS as the second alert, and with different spacing.
        assertEquals(Dedup.Result.Duplicate, check(alert(), noon + 6 * min, Source.NOTIFICATION, "  HDFC Bank.  Rs 349.00 debited from A/c XX4821 to SWIGGY via UPI ", listOf(txn(Source.SMS, raw = sms, alt = push))))
    }

    @Test fun rescanningTheInboxIsDropped() {
        assertEquals(Dedup.Result.Duplicate, check(alert(), noon, Source.SMS, sms, listOf(txn(Source.SMS, raw = sms))))
        assertEquals(Dedup.Result.Duplicate, check(alert(ref = "631912345678"), noon, Source.SMS, sms, emptyList(), refSeen = true))
    }

    @Test fun twoRealPaymentsOfTheSameAmountStayTwo() {
        // Two SMS a couple of minutes apart are two payments.
        val second = sms.replace("631912345678", "631912349999")
        assertEquals(Dedup.Result.New, check(alert(), noon + 2 * min, Source.SMS, second, listOf(txn(Source.SMS, raw = sms))))
        // A transaction that already has its second alert does not swallow a third.
        assertEquals(Dedup.Result.New, check(alert(), noon + 5 * min, Source.NOTIFICATION, "Another alert Rs 349.00 debited A/c XX4821", listOf(txn(Source.SMS, raw = sms, alt = push))))
        // Different reference numbers mean different payments even across channels.
        assertEquals(Dedup.Result.New, check(alert(ref = "111122223333"), noon + 2 * min, Source.NOTIFICATION, push, listOf(txn(Source.SMS, raw = sms, ref = "631912345678"))))
    }

    @Test fun otherAccountOrDirectionOrLaterIsNotTheSamePayment() {
        assertEquals(Dedup.Result.New, check(alert(), noon + 2 * min, Source.NOTIFICATION, push, listOf(txn(Source.SMS, raw = sms, account = 2))))
        assertEquals(Dedup.Result.New, check(alert(type = TxnType.INCOME), noon + 2 * min, Source.NOTIFICATION, push, listOf(txn(Source.SMS, raw = sms))))
        assertEquals(Dedup.Result.New, check(alert(), noon + 45 * min, Source.NOTIFICATION, push, listOf(txn(Source.SMS, raw = sms))))
    }

    @Test fun alertForAHandEnteredTransactionAttachesToIt() {
        val r = check(alert(), noon + 90 * min, Source.SMS, sms, listOf(txn(Source.MANUAL, account = null)))
        assertTrue(r is Dedup.Result.Absorb && !r.asSecondAlert)
        // Once it carries an alert, a further alert of the same amount that day is a new payment.
        assertEquals(Dedup.Result.New, check(alert(), noon + 200 * min, Source.SMS, sms.replace("631912345678", "631912340000"), listOf(txn(Source.MANUAL, raw = sms))))
        // A hand-entered one from another day is left alone.
        assertEquals(Dedup.Result.New, check(alert(), noon + 26 * 60 * min, Source.SMS, sms, listOf(txn(Source.IMPORT))))
    }

    @Test fun entryMadeAfterItsAlertWasCapturedIsJoinedToIt() {
        // The bank alert for a card bill paid through an app arrives first, filed as spending…
        val captured = Txn(id = 9, amount = 919.0, type = TxnType.EXPENSE, accountId = 1, category = "Other", note = "CRED Club", timestamp = noon, source = Source.SMS, rawText = "Rs.919 debited to CRED Club")
        // …then the user records the payment: a transfer from the same bank account to the card.
        val payment = Txn(amount = 919.0, type = TxnType.TRANSFER, accountId = 1, toAccountId = 5, category = "Credit Card Payment", timestamp = noon + 40 * min)
        assertEquals(captured, Dedup.capturedTwin(payment, listOf(captured), zone))

        // Not joined: a different bank account, another day, money coming in, or something typed in by hand.
        assertEquals(null, Dedup.capturedTwin(payment, listOf(captured.copy(accountId = 2)), zone))
        assertEquals(null, Dedup.capturedTwin(payment, listOf(captured.copy(timestamp = noon - 30 * 60 * min)), zone))
        assertEquals(null, Dedup.capturedTwin(payment, listOf(captured.copy(type = TxnType.INCOME)), zone))
        assertEquals(null, Dedup.capturedTwin(payment, listOf(captured.copy(source = Source.MANUAL)), zone))
        // The card issuer's own "payment received" alert (money arriving on the card) is the same payment too.
        val received = Txn(id = 10, amount = 919.0, type = TxnType.TRANSFER, toAccountId = 5, category = "Credit Card Payment", timestamp = noon + 5 * min, source = Source.SMS, rawText = "Payment of Rs 919 received")
        assertEquals(received, Dedup.capturedTwin(payment, listOf(received), zone))
    }

    @Test fun spotsAlertsItCouldNotRead() {
        // Money moved, but worded in a way the parser has no rule for.
        assertTrue(AlertParser.looksMissed("VM-HDFCBK", "Rs 500.00 transferred from A/c XX4821 to RAMESH on 12-11-26."))
        assertTrue(AlertParser.looksMissed("AD-SBIINB", "Your A/C X7788 has been debited. Check statement for details."))
        // Read fine, or ignored on purpose: neither is "missed".
        assertFalse(AlertParser.looksMissed("VM-HDFCBK", "Rs 60.00 debited from A/c XX4821 to VPA chaipoint.blr@okaxis on 12-11-26."))
        assertFalse(AlertParser.looksMissed("VM-HDFCBK", "123456 is the OTP for txn of INR 4,999.00 on HDFC Bank card ending 5521."))
        assertFalse(AlertParser.looksMissed("VM-HDFCBK", "Rs.999 will be debited from A/c XX4821 on 15-11-26 for NETFLIX autopay."))
        assertFalse(AlertParser.looksMissed("VM-HDFCBK", "Get a pre-approved loan of Rs 5,00,000 on your account 4821. Apply now!"))
        assertFalse(AlertParser.looksMissed("VM-JIOINF", "Your Jio recharge plan expires tomorrow. Recharge now."))
    }
}
