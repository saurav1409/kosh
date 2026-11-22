package app.kosh

import app.kosh.capture.AlertParser
import app.kosh.capture.Categorizer
import app.kosh.data.TxnType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertParserTest {
    private fun p(body: String, sender: String = "VM-HDFCBK") = AlertParser.parse(sender, body)

    @Test fun hdfcUpiSent() {
        val r = p("Sent Rs.249.00 From HDFC Bank A/C *4821 To SWIGGY On 12/11/26 Ref 630912345678 Not You? Call 18002586161/SMS BLOCK UPI to 7308080808")!!
        assertEquals(249.0, r.amount, 0.001)
        assertEquals(TxnType.EXPENSE, r.type)
        assertEquals("4821", r.last4)
        assertEquals("Swiggy", r.merchant)
        assertEquals("630912345678", r.refNo)
        assertEquals("HDFC", r.bank)
        assertEquals("Food & Dining", Categorizer.guess(r.merchant, "", r.type))
    }

    @Test fun sbiUpiDebitWithoutCurrency() {
        val r = p("Dear UPI user A/C X7788 debited by 120.0 on date 11Nov26 trf to RAMESH KUMAR Refno 631245678901. If not u? call 1800111109. -SBI", "AD-SBIUPI")!!
        assertEquals(120.0, r.amount, 0.001)
        assertEquals(TxnType.EXPENSE, r.type)
        assertEquals("7788", r.last4)
        assertEquals("Ramesh Kumar", r.merchant)
        assertEquals("SBI", r.bank)
    }

    @Test fun iciciDebitWithBalanceIgnoresBalanceAsAmount() {
        val r = p("ICICI Bank Acct XX123 debited for Rs 1,500.00 on 10-Nov-26; ZOMATO credited. UPI:631098765432. Avl Bal Rs 42,310.55. Call 18002662 for dispute.", "JD-ICICIB")!!
        assertEquals(1500.0, r.amount, 0.001)
        assertEquals(TxnType.EXPENSE, r.type)
        assertEquals("123", r.last4)
        assertEquals(42310.55, r.balance!!, 0.001)
    }

    @Test fun salaryCredit() {
        val r = p("Rs.85,000.00 credited to your A/c XX4821 on 01-11-26 by NEFT from ACME TECHNOLOGIES PVT LTD towards SALARY. Avl bal: Rs.1,12,400.10")!!
        assertEquals(85000.0, r.amount, 0.001)
        assertEquals(TxnType.INCOME, r.type)
        assertEquals("4821", r.last4)
        assertEquals(112400.10, r.balance!!, 0.001)
        assertEquals("Acme Technologies Pvt Ltd", r.merchant)
        assertEquals("Salary", Categorizer.guess(r.merchant, "towards SALARY", r.type))
    }

    @Test fun creditCardSpend() {
        val r = p("Rs.2,399.00 spent on your SBI Credit Card ending 9012 at AMAZON PAY INDIA on 09/11/26. Trxn. not done by you? Report at https://sbicard.com/Dispute", "DM-SBICRD")!!
        assertEquals(2399.0, r.amount, 0.001)
        assertEquals(TxnType.EXPENSE, r.type)
        assertTrue(r.isCreditCard)
        assertEquals("9012", r.last4)
        assertEquals("Amazon Pay India", r.merchant)
        assertNull(r.balance)
    }

    @Test fun creditCardBillPaymentIsATransfer() {
        val r = p("Payment of Rs 18,250.00 received towards your HDFC Bank Credit Card ending 5521 on 05-11-26. Thank you.")!!
        assertEquals(TxnType.TRANSFER, r.type)
        assertTrue(r.cardPayment)
        assertEquals("5521", r.last4)
    }

    @Test fun vpaMerchant() {
        val r = p("Rs 60.00 debited from A/c XX4821 to VPA chaipoint.blr@okaxis on 12-11-26. UPI Ref 631200001111.")!!
        assertEquals("Chaipoint Blr", r.merchant)
        assertEquals(TxnType.EXPENSE, r.type)
    }

    @Test fun rejectsOtp() {
        assertNull(p("123456 is the OTP for txn of INR 4,999.00 at FLIPKART on HDFC Bank card ending 5521. Do not share it with anyone."))
    }

    @Test fun rejectsUpcomingAndRequests() {
        assertNull(p("Rs.999 will be debited from A/c XX4821 on 15-11-26 for NETFLIX autopay."))
        assertNull(p("Your HDFC Bank Credit Card statement: Total due Rs 18,250. Min due Rs 912. Due on 20-11-26."))
        assertNull(p("RAHUL has requested money Rs 500 from you on UPI. Approve in app."))
    }

    @Test fun rejectsFailuresAndPromos() {
        assertNull(p("Your txn of Rs 450.00 at UBER on card ending 5521 has failed. No amount debited? ...".replace("debited", "charged")))
        assertNull(p("Get a pre-approved personal loan of Rs 5,00,000 at 10.5%. Apply now! T&C"))
    }

    @Test fun senderFilter() {
        assertTrue(AlertParser.isAlertSender("VM-HDFCBK"))
        assertTrue(!AlertParser.isAlertSender("+919876543210"))
        assertTrue(!AlertParser.isAlertSender(null))
        assertNotNull(p("INR 300.00 received in your a/c XX4821 from PRIYA S. UPI Ref 631200002222"))
    }
}
