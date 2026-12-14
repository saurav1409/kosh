package app.kosh

import app.kosh.capture.AlertParser
import app.kosh.capture.ParsedAlert
import app.kosh.data.Dedup
import app.kosh.data.Source
import app.kosh.data.Special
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

    /** Bank e-mails can come hours after the SMS; the same account through another channel is still one payment. */
    @Test fun lateEmailForTheSameAccountIsOnePayment() {
        val mail = "HDFC Bank InstaAlerts. Rs.349.00 has been debited from account 4821 to VPA swiggy@icici"
        val r = check(alert(), noon + 5 * 60 * min, Source.NOTIFICATION, mail, listOf(txn(Source.SMS, raw = sms)))
        assertTrue(r is Dedup.Result.Absorb && r.asSecondAlert)
    }

    /** A messaging app notification that wraps the SMS text with the sender name is dropped without consuming altText. */
    @Test fun smsAppNotificationDoesNotConsumeAltTextBeforeEmailArrives() {
        val msgNotif = "VM-HDFCBK. $sms"
        val first = txn(Source.SMS, raw = sms)
        assertEquals(Dedup.Result.Duplicate, check(alert(), noon + 1 * min, Source.NOTIFICATION, msgNotif, listOf(first)))
        // Because altText is still free, the HDFC email notification that arrives afterwards is absorbed cleanly.
        val mail = "HDFC Bank InstaAlerts. Dear Customer, Rs.349.00 has been debited from account **4821 to VPA swiggy@icici on 15-11-26."
        val r = check(alert(), noon + 2 * min, Source.NOTIFICATION, mail, listOf(first))
        assertTrue(r is Dedup.Result.Absorb && r.asSecondAlert)
    }

    /** A message notification (e.g. RCS) plus a late HDFC e-mail notification for the same account is still one payment. */
    @Test fun messageNotificationAndLateEmailNotificationIsOnePayment() {
        val msgNotif = "HDFC Bank. $sms"
        val mail = "HDFC Bank InstaAlerts. You have done a UPI txn. Check details! Dear Customer, Rs.349.00 has been debited from account **4821 to VPA swiggy@icici"
        val r = check(alert(), noon + 4 * 60 * min, Source.NOTIFICATION, mail, listOf(txn(Source.NOTIFICATION, raw = msgNotif)))
        assertTrue(r is Dedup.Result.Absorb && r.asSecondAlert)
    }

    @Test fun lateAlertWithoutAKnownAccountStaysSeparate() {
        val mail = "Rs.349.00 has been debited to VPA swiggy@icici"
        assertEquals(Dedup.Result.New, check(alert(), noon + 5 * 60 * min, Source.NOTIFICATION, mail, listOf(txn(Source.SMS, raw = sms)), account = null))
    }

    @Test fun twoSmsHoursApartAreTwoPayments() {
        val again = "Sent Rs.349.00 From HDFC Bank A/C *4821 To SWIGGY On 15/11/26"
        assertEquals(Dedup.Result.New, check(alert(), noon + 5 * 60 * min, Source.SMS, again, listOf(txn(Source.SMS, raw = sms))))
    }

    @Test fun repeatsFindsTheSamePaymentCapturedTwice() {
        val first = txn(Source.SMS, raw = sms).copy(id = 1)
        val second = txn(Source.NOTIFICATION, at = noon + 20 * 60 * min, raw = push).copy(id = 2)
        val other = txn(Source.SMS, raw = sms, type = TxnType.INCOME).copy(id = 3)
        assertEquals(listOf(first), Dedup.repeats(second, listOf(first, second, other)))
        // Already joined to another alert: nothing to offer.
        assertTrue(Dedup.repeats(second, listOf(first.copy(altText = push), second)).isEmpty())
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
        // Past the late-alert window (12 hours for the same account through another channel).
        assertEquals(Dedup.Result.New, check(alert(), noon + 13 * 60 * min, Source.NOTIFICATION, push, listOf(txn(Source.SMS, raw = sms))))
        // Two notifications for the same account are only joined when minutes apart.
        assertEquals(Dedup.Result.New, check(alert(), noon + 45 * min, Source.NOTIFICATION, "Another alert Rs 349.00 debited A/c XX4821", listOf(txn(Source.NOTIFICATION, raw = push))))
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

    @Test fun cardBillBankDebitAndCardReceivedAutoPair() {
        val bankTxn = Txn(
            id = 11, amount = 18_250.0, type = TxnType.TRANSFER, accountId = 1, toAccountId = null,
            category = Special.CARD_PAYMENT, timestamp = noon, source = Source.SMS, rawText = "Sent Rs.18250 to CRED",
        )
        val cardAlert = ParsedAlert(18_250.0, TxnType.TRANSFER, "Card bill payment", "5521", true, "HDFC", null, null, cardPayment = true)
        assertEquals(bankTxn, Dedup.cardBillPair(cardAlert, noon + 2 * 60 * min, accountId = 5, around = listOf(bankTxn)))

        // And in reverse order (card confirmation arrived first, bank alert second)
        val cardTxn = Txn(
            id = 12, amount = 18_252.0, type = TxnType.TRANSFER, accountId = null, toAccountId = 5,
            category = Special.CARD_PAYMENT, timestamp = noon, source = Source.SMS, rawText = "Payment received",
        )
        val bankAlert = ParsedAlert(18_250.0, TxnType.EXPENSE, "CRED Club", "4821", false, "HDFC", null, null, cardPayment = false, paysCard = true)
        assertEquals(cardTxn, Dedup.cardBillPair(bankAlert, noon + 60 * min, accountId = 1, around = listOf(cardTxn)))
    }

    @Test fun recurringEntryMatchesAlertWithinThreeDays() {
        val recTxn = Txn(
            id = 20, amount = 349.0, type = TxnType.EXPENSE, accountId = 1, category = "Food",
            timestamp = noon, source = Source.MANUAL, recurringId = 4L,
        )
        // Weekend shift: bank alert arrives 2 days later -> still absorbed into recurring entry.
        val twoDaysLater = noon + 2 * 24 * 60 * min
        val r = check(alert(), twoDaysLater, Source.SMS, sms, listOf(recTxn))
        assertTrue(r is Dedup.Result.Absorb && !r.asSecondAlert)
        // 5 days later -> stays separate.
        val fiveDaysLater = noon + 5 * 24 * 60 * min
        assertEquals(Dedup.Result.New, check(alert(), fiveDaysLater, Source.SMS, sms, listOf(recTxn)))
    }

    @Test fun discardedAlertIsNeverRecaptured() {
        val notifText = "HDFC Bank. Rs.349.00 debited from A/c XX4821 at Swiggy"
        val discardedSms = app.kosh.data.MissedAlert(
            id = 1, sender = "discarded:432198765432", body = sms, timestamp = noon, source = Source.SMS, dismissed = true,
        )
        val discardedNotif = app.kosh.data.MissedAlert(
            id = 2, sender = "discarded", body = notifText, timestamp = noon, source = Source.NOTIFICATION, dismissed = true,
        )
        val list = listOf(discardedSms, discardedNotif)

        // Exact SMS re-scan (same timestamp) is blocked
        assertTrue(Dedup.matchesDiscarded(sms, noon, "432198765432", list))
        // Delayed email/notification carrying the same refNo is blocked
        assertTrue(Dedup.matchesDiscarded("HDFC InstaAlerts: Rs.349 debited ref 432198765432", noon + 180 * min, "432198765432", list))
        // Re-posted notification with a fresh timestamp is blocked
        assertTrue(Dedup.matchesDiscarded(notifText, noon + 5 * 24 * 60 * min, null, list))
        // Unrelated transaction is NOT blocked
        assertFalse(Dedup.matchesDiscarded("Rs.500 debited from A/c XX4821 at Uber", noon + 10 * min, "999988887777", list))
    }
}
