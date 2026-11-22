package app.kosh

import app.kosh.capture.AlertParser
import app.kosh.capture.ParsedAlert
import app.kosh.data.TxnType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression net for the SMS parser: one test per bank wording the app is expected to read, plus the
 * messages it must leave alone. When a real message is misread, add it here first, then fix the parser.
 */
class ParserVariationsTest {
    private fun p(sender: String, body: String): ParsedAlert =
        AlertParser.parse(sender, body) ?: throw AssertionError("not parsed: $body")

    private fun expect(r: ParsedAlert, amount: Double, type: TxnType, last4: String? = null, merchant: String? = null) {
        assertEquals("amount", amount, r.amount, 0.001)
        assertEquals("type", type, r.type)
        if (last4 != null) assertEquals("account digits", last4, r.last4)
        if (merchant != null) assertEquals("merchant", merchant, r.merchant)
    }

    // ------------------------------------------------------------------ debits

    @Test fun hdfcUpiDebit() = expect(
        p("VM-HDFCBK", "Amt Sent Rs.1250.00 From HDFC Bank A/C *4821 To RELIANCE FRESH On 14-11 Ref 631812345678 Not You? Call 18002586161/SMS BLOCK UPI to 7308080808"),
        1250.0, TxnType.EXPENSE, "4821", "Reliance Fresh",
    )

    @Test fun hdfcDebitCardPos() = expect(
        p("AD-HDFCBK", "Rs.899.00 spent on HDFC Bank Card x4321 at DECATHLON SPORTS on 2026-11-12:18:22:10. Avl bal: Rs.45,210.33. Not you? Call 18002586161"),
        899.0, TxnType.EXPENSE, "4321", "Decathlon Sports",
    )

    @Test fun sbiDebitCardWithdrawal() = expect(
        p("BZ-SBIATM", "Dear Customer, Rs.5000 withdrawn at SBI ATM S1BW000123 from A/cX7788 on 11Nov26 Transaction Number 6315. Available Balance Rs.21,455.10."),
        5000.0, TxnType.EXPENSE, "7788",
    )

    @Test fun iciciDebitCard() = expect(
        p("VK-ICICIB", "ICICI Bank Acct XX123 debited for Rs 2,499.00 on 10-Nov-26; BIGBASKET credited. UPI:631098765432. Call 18002662 for dispute."),
        2499.0, TxnType.EXPENSE, "123",
    )

    @Test fun axisDebit() = expect(
        p("AX-AXISBK", "INR 349.00 debited from A/c no. XX0877 on 13-11-26 14:02:11 IST at UPI/P2M/631712345678/Zomato. Avl Bal INR 20,536.84 - Axis Bank"),
        349.0, TxnType.EXPENSE, "0877",
    )

    @Test fun kotakDebit() = expect(
        p("VM-KOTAKB", "Sent Rs.180.00 from Kotak Bank AC X5566 to uber.india@axisbank on 14-11-26.UPI Ref 631800004444. Not you, https://kotak.com/KBANKT/Fraud"),
        180.0, TxnType.EXPENSE, "5566", "Uber India",
    )

    @Test fun canaraDebit() = expect(
        p("AD-CANBNK", "An amount of INR 1,500.00 has been DEBITED to your account XXX3920 on 12/11/2026 towards UPI/DR/631712340000/RAJESH STORES. Total Avail.bal INR 50,381.35 - Canara Bank"),
        1500.0, TxnType.EXPENSE, "3920",
    )

    @Test fun pnbDebit() = expect(
        p("JM-PNBSMS", "Ac XXXXXXXX1234 Debited with Rs.750.00 , 13-11-26 10:05:33 thru UPI:631712349999. Aval Bal Rs.8,112.40 CR Helpline 18001800 -PNB"),
        750.0, TxnType.EXPENSE, "1234",
    )

    @Test fun bobDebit() = expect(
        p("VM-BOBTXN", "Rs.2000 Dr. from A/C XXXXXX4455 and Cr. to shop@ybl. Ref:631712341111. AvlBal:Rs12045.50(2026:11:13 09:12:01). Not you? Call 18005700 -BOB"),
        2000.0, TxnType.EXPENSE, "4455",
    )

    @Test fun idfcDebit() = expect(
        p("AD-IDFCFB", "Your A/C XXXXXXX9911 is debited by INR 425.00 on 13/11/26 17:45. New Bal :INR 15,300.25. Call us at 180010888 if not done by you - IDFC FIRST Bank"),
        425.0, TxnType.EXPENSE, "9911",
    )

    @Test fun federalDebit() = expect(
        p("AD-FEDBNK", "Rs 90.00 debited from your A/c XX6677 on 13NOV2026 14:20:05. via UPI to NAMMA METRO. Bal: Rs 3,410.75 -Federal Bank"),
        90.0, TxnType.EXPENSE, "6677",
    )

    @Test fun paytmWalletPayment() = expect(
        p("VM-PAYTMB", "Paid Rs.60 to Chai Point from Paytm Payments Bank a/c 91XX4567. UPI Ref 631712342222. Bal Rs.540."),
        60.0, TxnType.EXPENSE, merchant = "Chai Point",
    )

    // ------------------------------------------------------------------ credit cards

    @Test fun hdfcCreditCard() {
        val r = p("VM-HDFCBK", "Rs.2399 spent on HDFC Bank Credit Card ending 5521 at AMAZON PAY INDIA on 2026-11-15:07:14:02. Avl Lmt: Rs.1,05,470. Not you? Call 18002586161")
        expect(r, 2399.0, TxnType.EXPENSE, "5521", "Amazon Pay India")
        assertTrue(r.isCreditCard)
        assertNull("a card's available limit is not a balance", r.balance)
    }

    @Test fun iciciCreditCard() {
        val r = p("VM-ICICIB", "INR 1,318.64 spent on ICICI Bank Card XX9012 on 06-Nov-26 at ZOMATO. Avl Lmt: INR 78,681.36. To dispute, call 18002662/SMS BLOCK 9012 to 9215676766")
        expect(r, 1318.64, TxnType.EXPENSE, "9012", "Zomato")
    }

    @Test fun amexCard() {
        val r = p("AX-AMEXIN", "Alert: You've spent INR 674.00 on your AMEX card ** 31005 at AMAZON on 10 November 2026 at 11:40 AM IST. Call 18004192122 if this was not made by you.")
        expect(r, 674.0, TxnType.EXPENSE, merchant = "Amazon")
    }

    @Test fun sbiCard() {
        val r = p("DM-SBICRD", "Rs.6,400.00 spent on your SBI Credit Card ending 9012 at INDIGO AIRLINES on 26/10/26. Trxn. not done by you? Report at https://sbicard.com/Dispute")
        expect(r, 6400.0, TxnType.EXPENSE, "9012", "Indigo Airlines")
        assertTrue(r.isCreditCard)
    }

    @Test fun cardBillPaymentIsATransferNotIncome() {
        val r = p("VM-HDFCBK", "DEAR HDFCBANK CARDMEMBER, PAYMENT OF Rs. 18250.00 RECEIVED TOWARDS YOUR CREDIT CARD ENDING WITH 5521 ON 05-11-2026.YOUR AVAILABLE LIMIT IS Rs. 150000.00")
        assertEquals(TxnType.TRANSFER, r.type)
        assertTrue(r.cardPayment)
        assertEquals(18250.0, r.amount, 0.001)
        assertEquals("5521", r.last4)
    }

    // ------------------------------------------------------------------ credits

    @Test fun salaryByNeft() = expect(
        p("VM-HDFCBK", "Update! INR 1,18,500.00 deposited in HDFC Bank A/c XX4821 on 01-NOV-26 for NEFT Cr-CITI0000001-ACME TECHNOLOGIES PVT LTD-SALARY NOV. Avl bal INR 1,35,260.10. Cheque deposits in A/C are subject to clearing"),
        118500.0, TxnType.INCOME, "4821",
    )

    @Test fun upiCredit() = expect(
        p("AD-SBIUPI", "Dear SBI User, your A/c X7788-credited by Rs.300 on 12Nov26 transfer from PRIYA S Ref No 631712343333 -SBI"),
        300.0, TxnType.INCOME, "7788", "Priya S",
    )

    @Test fun refundToCard() = expect(
        p("VM-HDFCBK", "Refund of Rs.1,299.00 from AMAZON has been credited to your HDFC Bank Credit Card ending 5521 on 07-11-26."),
        1299.0, TxnType.INCOME, "5521",
    )

    @Test fun interestCredit() = expect(
        p("AD-CANBNK", "An amount of INR 412.00 has been CREDITED to your account XXX3920 on 01/10/2026 towards INT.PD:01-07-2026 TO 30-09-2026. Total Avail.bal INR 51,881.35 - Canara Bank"),
        412.0, TxnType.INCOME, "3920",
    )

    // ------------------------------------------------------------------ details read out of the message

    @Test fun balanceIsReadAndNotMistakenForTheAmount() {
        val r = p("AX-AXISBK", "INR 349.00 debited from A/c no. XX0877 on 13-11-26 at Zomato. Avl Bal INR 20,536.84 - Axis Bank")
        assertEquals(349.0, r.amount, 0.001)
        assertEquals(20536.84, r.balance!!, 0.001)
    }

    @Test fun balanceFirstMessagesStillFindTheAmount() {
        val r = p("VM-HDFCBK", "Avl bal Rs.45,210.33. Rs.899.00 debited from A/c XX4821 at DECATHLON on 12-11-26.")
        assertEquals(899.0, r.amount, 0.001)
        assertEquals(45210.33, r.balance!!, 0.001)
    }

    @Test fun lakhsAndPaiseAndNoDecimals() {
        assertEquals(125000.5, p("VM-HDFCBK", "Rs.1,25,000.50 debited from A/c XX4821 to RAVI MOTORS on 12-11-26.").amount, 0.001)
        assertEquals(5.0, p("VM-HDFCBK", "Rs 5 debited from A/c XX4821 to PARKING on 12-11-26.").amount, 0.001)
        assertEquals(1200.0, p("VM-HDFCBK", "INR1200 debited from A/c XX4821 to SOCIETY MAINT on 12-11-26.").amount, 0.001)
        assertEquals(75.5, p("VM-HDFCBK", "₹75.50 debited from A/c XX4821 to MILK BASKET on 12-11-26.").amount, 0.001)
    }

    @Test fun referenceNumbersAreRead() {
        assertEquals("631812345678", p("VM-HDFCBK", "Sent Rs.10.00 From HDFC Bank A/C *4821 To X On 14-11 Ref 631812345678").refNo)
        assertEquals("631712343333", p("AD-SBIUPI", "A/c X7788-credited by Rs.300 on 12Nov26 transfer from PRIYA S Ref No 631712343333 -SBI").refNo)
        assertEquals("631800004444", p("VM-KOTAKB", "Sent Rs.180.00 from Kotak Bank AC X5566 to a@b on 14-11-26.UPI Ref 631800004444.").refNo)
    }

    @Test fun bankIsRecognisedFromSenderOrText() {
        assertEquals("HDFC", p("VM-HDFCBK", "Rs 5 debited from A/c XX4821 to PARKING on 12-11-26.").bank)
        assertEquals("ICICI", p("VK-ICICIB", "ICICI Bank Acct XX123 debited for Rs 2,499.00 on 10-Nov-26; BIGBASKET credited.").bank)
        assertEquals("Axis", p("AX-AXISBK", "INR 349.00 debited from A/c no. XX0877 on 13-11-26 at Zomato").bank)
        assertEquals("Kotak", p("VM-KOTAKB", "Sent Rs.180.00 from Kotak Bank AC X5566 to a@b on 14-11-26.").bank)
        // An e-mail notification has no sender ID; the bank comes from the wording.
        assertEquals("HDFC", p("", "HDFC Bank InstaAlerts. Rs.349.00 has been debited from account 4821 to VPA swiggy@icici on 15-11-26.").bank)
    }

    @Test fun multiLineAndOddSpacingAreHandled() = expect(
        p("VM-HDFCBK", "Sent Rs.249.00\nFrom HDFC Bank A/C *4821\nTo   SWIGGY\nOn 12/11/26\nRef 630912345678\nNot You? Call 18002586161"),
        249.0, TxnType.EXPENSE, "4821", "Swiggy",
    )

    @Test fun debitThatMentionsTheCreditedPartyIsStillADebit() = expect(
        p("VK-ICICIB", "ICICI Bank Acct XX123 debited for Rs 150.00 on 10-Nov-26; RAMESH KUMAR credited. UPI:631098760001."),
        150.0, TxnType.EXPENSE, "123",
    )

    // ------------------------------------------------------------------ must not become transactions

    @Test fun otpsAreNeverTransactions() {
        assertNull(AlertParser.parse("VM-HDFCBK", "123456 is your OTP for txn of Rs.4,999.00 at FLIPKART on HDFC Bank Card ending 5521. Valid for 10 mins. Do not share."))
        assertNull(AlertParser.parse("AD-SBIOTP", "OTP for online purchase of Rs. 1200.00 at AMAZON thru State Bank Debit Card 6074*****11 is 482913. Do not share this with anyone."))
        assertNull(AlertParser.parse("AX-AXISBK", "Your One-Time Password for Net Banking login is 908172."))
        assertNull(AlertParser.parse("VM-ICICIB", "845201 is the verification code to add a payee. Never share it."))
    }

    @Test fun upcomingAndRequestedPaymentsAreNotTransactions() {
        assertNull(AlertParser.parse("VM-HDFCBK", "Rs.649 will be debited from your HDFC Bank A/c XX4821 on 16-11-26 towards NETFLIX mandate."))
        assertNull(AlertParser.parse("VM-HDFCBK", "Your HDFC Bank Credit Card ending 5521 statement is ready. Total due Rs.44,530. Min due Rs.2,227. Due by 08-12-26."))
        assertNull(AlertParser.parse("AD-SBIUPI", "RAHUL has requested money Rs.500 from you on UPI. Open your app to approve."))
        assertNull(AlertParser.parse("DM-SBICRD", "Reminder: Payment of Rs 6,400 for your SBI Card ending 9012 is due on 20-11-26. Ignore if paid."))
        assertNull(AlertParser.parse("VM-BESCOM", "Your electricity bill generated for Nov-26. Amount due Rs.1,840 by 25-11-26."))
    }

    @Test fun failuresAndReversalsNoticesAreNotDebits() {
        assertNull(AlertParser.parse("VM-HDFCBK", "Your UPI txn of Rs.450.00 to UBER has failed. If amount was deducted it will be refunded."))
        assertNull(AlertParser.parse("AX-AXISBK", "Transaction of INR 2,000 on Axis Bank Card XX1122 at IRCTC was declined due to insufficient funds."))
        assertNull(AlertParser.parse("VM-KOTAKB", "Your transaction of Rs 999 was unsuccessful. Please try again."))
    }

    @Test fun promotionsAreNotTransactions() {
        assertNull(AlertParser.parse("VM-HDFCBK", "Get a pre-approved Personal Loan of Rs.5,00,000 at 10.5%. Apply now: hdfc.in/pl T&C"))
        assertNull(AlertParser.parse("AD-AMAZON", "Big sale! Get Rs.500 off on orders above Rs.2,999. Limited period offer."))
        assertNull(AlertParser.parse("VM-JIOINF", "Recharge with Rs.299 and get 2GB/day for 28 days."))
        assertNull(AlertParser.parse("VM-ICICIB", "You are eligible for a credit limit increase on your card ending 9012 to Rs.2,00,000."))
    }

    @Test fun messagesWithNoMoneyAreIgnored() {
        assertNull(AlertParser.parse("VM-HDFCBK", "Dear Customer, your HDFC Bank NetBanking password was changed on 12-11-26."))
        assertNull(AlertParser.parse("VM-HDFCBK", "Your cheque book request has been processed and will be delivered in 7 days."))
        assertNull(AlertParser.parse("AD-SWIGGY", "Your order from Truffles is on the way."))
    }

    @Test fun personalSendersAreNotAlertSenders() {
        assertFalse(AlertParser.isAlertSender("+919812345678"))
        assertFalse(AlertParser.isAlertSender("9812345678"))
        assertFalse(AlertParser.isAlertSender("56161"))
        assertFalse(AlertParser.isAlertSender(null))
        assertTrue(AlertParser.isAlertSender("VM-HDFCBK"))
        assertTrue(AlertParser.isAlertSender("JD-SBIINB-S"))
        assertTrue(AlertParser.isAlertSender("AXISBK"))
    }

    @Test fun nothingReadableIsFlaggedAsMissedButJunkIsNot() {
        assertTrue(AlertParser.looksMissed("VM-HDFCBK", "Rs 1250.00 transferred from A/c XX4821 to RAMESH on 15-11-26 via NEFT."))
        assertFalse(AlertParser.looksMissed("VM-HDFCBK", "123456 is your OTP for txn of Rs.4,999.00 on card ending 5521."))
        assertFalse(AlertParser.looksMissed("AD-AMAZON", "Big sale! Get Rs.500 off on your card. Limited period offer."))
        assertFalse(AlertParser.looksMissed("VM-HDFCBK", "Your NetBanking password was changed."))
        assertNotNull(AlertParser.firstAmount("Rs 1250.00 transferred from A/c XX4821"))
    }
}
