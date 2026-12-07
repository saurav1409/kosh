package app.kosh

import app.kosh.capture.AlertParser
import app.kosh.capture.Categorizer
import app.kosh.capture.ParsedAlert
import app.kosh.data.Dedup
import app.kosh.data.Source
import app.kosh.data.Txn
import app.kosh.data.TxnType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Messages exactly as banks sent them to a real phone (DBS, HDFC, American Express, Canara), with
 * people's names, account digits and reference numbers changed. Wording, punctuation, line breaks and
 * spacing are untouched, because those are what the parser has to cope with.
 */
class RealMessagesTest {
    private fun p(sender: String, body: String): ParsedAlert =
        AlertParser.parse(sender, body) ?: throw AssertionError("not parsed: $body")

    /** Neither a transaction nor something to show under "alerts Kosh couldn't read". */
    private fun ignored(sender: String, body: String) {
        assertNull("should not be a transaction: $body", AlertParser.parse(sender, body))
        assertFalse("should not be listed as unread: $body", AlertParser.looksMissed(sender, body))
    }

    private val hdfc = "VM-HDFCBK"
    private val dbs = "VM-DBSBNK"
    private val amex = "AX-AMEXIN"
    private val canara = "AD-CANBNK"

    // ------------------------------------------------------------------ DBS

    @Test fun dbsCardSpendHasNoDigitsAndNoMerchant() {
        val r = p(dbs, "Alert: An amount of INR 4975.6 is debited from your DBS Bank Credit Card towards ecommerce transaction. Avl limit: INR 181641.4.Not you? Call 18602676789.")
        assertEquals(4975.6, r.amount, 0.001)
        assertEquals(TxnType.EXPENSE, r.type)
        assertTrue(r.isCreditCard)
        assertNull(r.last4)
        assertEquals("DBS", r.bank)
        assertEquals("DBS", r.merchant) // "ecommerce transaction" is not a merchant
        assertNull("a card limit is not a balance", r.balance)
    }

    @Test fun dbsWholeRupeeSpend() {
        assertEquals(2.0, p(dbs, "Alert: An amount of INR 2 is debited from your DBS Bank Credit Card towards ecommerce transaction. Avl limit: INR 190996.Not you? Call 18602676789.").amount, 0.001)
    }

    @Test fun dbsCardPaymentReceivedIsATransfer() {
        val r = p(dbs, "Update: We have received your payment of INR 1,223.43 towards your DBS Bank Credit Card. Available limit: INR 191,000.00.")
        assertEquals(TxnType.TRANSFER, r.type)
        assertTrue(r.cardPayment)
        assertEquals(1223.43, r.amount, 0.001)
    }

    @Test fun dbsAccountCredit() {
        val r = p(dbs, "Dear Customer, your DBS account no XXXXXXXX4097 is credited with INR 50.00 on 06-Nov-2026 and is subject to clearance. Current Balance is INR 14127.83.")
        assertEquals(TxnType.INCOME, r.type)
        assertEquals(50.0, r.amount, 0.001)
        assertEquals("4097", r.last4)
        assertEquals(14127.83, r.balance!!, 0.001)
        assertFalse(r.isCreditCard)
    }

    @Test fun dbsNoticesAreIgnored() {
        ignored(dbs, "DBS Security Alert: DBS Bank never authorizes courier executives to collect money for the delivery of debit cards, welcome kits, or other banking documents. Do not make any payment. Contact DBS Bank to verify any payment request.")
        ignored(dbs, "Scheduled maintenance for DBS Card+ IN app on 26th Sep 2026, 12:00 a.m. - 6.00 a.m. IST. Services pertaining to it will be unavailable. We regret the inconvenience.")
        ignored(dbs, "Merchant token functionality on your DBS Spark Credit Card is temporarily unavailable. To add a token, call 1860 267 6789. A new self-service experience is coming soon. Stay tuned!")
        ignored(dbs, "The e-statement for your DBS Bank Credit Card **4332 has been generated and emailed to you. Your min. due is INR 100 and total due is 921. Kindly pay by 02-12-2026.")
    }

    // ------------------------------------------------------------------ HDFC account

    @Test fun hdfcUpiSentOnSeparateLines() {
        val r = p(hdfc, "Sent Rs.275.00\nFrom HDFC Bank A/C *1234\nTo Rohit\nOn 30/01/26\nRef 016004280001\nNot You?\nCall 18002586161/SMS BLOCK UPI to 7308080808")
        assertEquals(275.0, r.amount, 0.001)
        assertEquals(TxnType.EXPENSE, r.type)
        assertEquals("1234", r.last4)
        assertEquals("Rohit", r.merchant)
        assertEquals("016004280001", r.refNo)
        assertFalse(r.paysCard)
    }

    @Test fun hdfcUpiEmailReadsReferenceNumberAndAccount() {
        val email = "HDFC Bank InstaAlerts. ❗ You have done a UPI txn. Check details! Dear Customer, Rs.275.00 has been debited from account **1234 to VPA rohit@okaxis ROHIT on 30-01-26. Your UPI transaction reference number is 016004280001."
        val r = p("HDFC Bank InstaAlerts", email)
        assertEquals(275.0, r.amount, 0.001)
        assertEquals(TxnType.EXPENSE, r.type)
        assertEquals("1234", r.last4)
        assertEquals("HDFC", r.bank)
        assertEquals("016004280001", r.refNo)
        // Also handles "account number ending 1234"
        val r2 = p("HDFC Bank InstaAlerts", "HDFC Bank InstaAlerts. Rs.275.00 debited from account number ending 1234 to VPA rohit@okaxis. Ref no. is 016004280001")
        assertEquals("1234", r2.last4)
        assertEquals("016004280001", r2.refNo)
    }

    @Test fun hdfcMerchantNamesAreKeptWhole() {
        fun to(name: String) = p(hdfc, "Sent Rs.100.00\nFrom HDFC Bank A/C *1234\nTo $name\nOn 04/04/26\nRef 266460920002\nNot You?\nCall 18002586161/SMS BLOCK UPI to 7308080808").merchant
        assertEquals("Indian Mountaineering Fou", to("INDIAN MOUNTAINEERING FOU"))
        assertEquals("Aswal Himalayan View Res", to("Aswal Himalayan View  Res")) // double space in the original
        assertEquals("Mr Himanshu", to("Mr  Himanshu"))
        assertEquals("Appu and achus tea shop", to("Appu and achus tea shop"))
        assertEquals("Scissor And Style", to("SCISSOR AND STYLE"))
        assertEquals("Cbdt Tin 2 0", to("CBDT TIN 2 0"))
        assertEquals("Angel One Securities", to("ANGEL ONE SECURITIES"))
    }

    @Test fun payingACardBillFromTheBankIsATransferNotSpending() {
        val cred = p(hdfc, "Sent Rs.919.00\nFrom HDFC Bank A/C *1234\nTo CRED Club\nOn 16/11/26\nRef 668622430003\nNot You?\nCall 18002586161/SMS BLOCK UPI to 7308080808")
        assertTrue(cred.paysCard)
        assertEquals("1234", cred.last4)
        assertTrue(p(hdfc, "Sent Rs.76270.72\nFrom HDFC Bank A/C *1234\nTo American Express\nOn 03/04/26\nRef 645930760004\nNot You?\nCall 18002586161/SMS BLOCK UPI to 7308080808").paysCard)
        assertTrue(p(canara, "Dear Customer, Acct XXXX5678 Dr. INR 17,963.00 on 28/09/26 to CRED; UPI: 627141420005; Bal INR 63,463.15.Not you?SMS BLOCKUPI to 9901771222-CanaraBank").paysCard)
        assertTrue(p(canara, "Dear Customer, Acct XXXX5678 Dr. INR 29,624.04 on 14/10/26 to American Exp; UPI: 628761350006; Bal INR 47,183.11.Not you?SMS BLOCKUPI to 9901771222-CanaraBank").paysCard)
    }

    @Test fun hdfcUpiMandateDoesNotKeepTheDateInTheName() {
        val r = p(hdfc, "UPI Mandate:\nSent Rs.1000.00\nfrom HDFC Bank A/c 1234\nTo PHONEPE\n12/11/26\nRef 631665260007\nNot You? Call 18002586161/SMS BLOCK UPI to 7308080808")
        assertEquals(1000.0, r.amount, 0.001)
        assertEquals("1234", r.last4)
        assertEquals("Phonepe", r.merchant)
    }

    @Test fun hdfcCreditFromAMaskedUpiId() {
        val r = p(hdfc, "Credit Alert!\nRs.15000.00 credited to HDFC Bank A/c XX1234 on 02-11-26 from VPA *9894@ybl (UPI 258458600008)")
        assertEquals(TxnType.INCOME, r.type)
        assertEquals(15000.0, r.amount, 0.001)
        assertEquals("1234", r.last4)
        assertEquals("UPI ••9894", r.merchant)
        assertEquals("258458600008", r.refNo)
    }

    @Test fun hdfcDepositWithBalance() {
        val r = p(hdfc, "Update! INR 6,792.23 deposited in HDFC Bank A/c XX1234 on 12-OCT-26 for FT- 337699494-XXXXXXXXXX7974 - ANGEL ONE LIMITED DSCNB A/C.Avl bal INR 23,866.14. Cheque deposits in A/C are subject to clearing")
        assertEquals(TxnType.INCOME, r.type)
        assertEquals(6792.23, r.amount, 0.001)
        assertEquals("1234", r.last4)
        assertEquals(23866.14, r.balance!!, 0.001)
    }

    // ------------------------------------------------------------------ HDFC credit card

    @Test fun hdfcCardSpends() {
        val a = p(hdfc, "Spent Rs.537.46 On HDFC Bank Card 0362 At AJIT MOTORS On 2026-11-05:09:04:56.Not You? To Block+Reissue Call 18002586161/SMS BLOCK CC 0362 to 7308080808")
        assertEquals(537.46, a.amount, 0.001)
        assertEquals("0362", a.last4)
        assertEquals("Ajit Motors", a.merchant)
        assertTrue(a.isCreditCard)

        val b = p(hdfc, "Rs.1490 spent on HDFC Bank Card x0362 at MOXIEBE13572477 on 2026-11-13:00:25:36.Not U? To Block & Reissue Call 18002586161/SMS BLOCK CC 0362 to 7308080808")
        assertEquals(1490.0, b.amount, 0.001)
        assertEquals("0362", b.last4)
        assertEquals("Moxiebe13572477", b.merchant)
    }

    @Test fun hdfcCardMerchantNames() {
        fun at(name: String) = p(hdfc, "Spent Rs.500 On HDFC Bank Card 0362 At $name On 2026-11-12:19:55:39.Not You? To Block+Reissue Call 18002586161/SMS BLOCK CC 0362 to 7308080808").merchant
        assertEquals("world.taobao.com", at("world.taobao.com")) // a web address stays as written
        assertEquals("D K Optical", at("D K Optical"))
        assertEquals("Google Play", at("Google Play"))
        assertEquals("Bansiwal Service Stati", at("BANSIWAL SERVICE STATI"))
        assertEquals("Phnompenh Flower", at("PHNOMPENH FLOWER"))
        assertEquals("Asspl", at("ASSPL"))
        assertEquals("Playstation", at("PLAYSTATION"))
    }

    @Test fun hdfcCardBillPaymentReceived() {
        val r = p(hdfc, "DEAR HDFCBANK CARDMEMBER, PAYMENT OF Rs. 66543.00 RECEIVED TOWARDS YOUR CREDIT CARD ENDING WITH 0362 ON 2-11-2026.YOUR AVAILABLE LIMIT IS RS. 652685.86")
        assertEquals(TxnType.TRANSFER, r.type)
        assertTrue(r.cardPayment)
        assertEquals(66543.0, r.amount, 0.001)
        assertEquals("0362", r.last4)
        assertEquals(0.80, p(hdfc, "DEAR HDFCBANK CARDMEMBER, PAYMENT OF Rs. 0.80 RECEIVED TOWARDS YOUR CREDIT CARD ENDING WITH 0362 ON 5-11-2026.YOUR AVAILABLE LIMIT IS RS. 657623.66").amount, 0.001)
    }

    @Test fun hdfcAutopaySuccessIsASpendOnTheCard() {
        val r = p(hdfc, "AutoPay (E-mandate) Success!\nFor NETFLIX\nTxn Amt:INR649.00\nDt:27/10/2026\nVia:HDFC Bank CC 0362\nMandate ID: XxXwpbbvz8\nNot You? To Block+Reissue Call 18002586161/SMS BLOCK CC 0362 to 7308080808")
        assertEquals(TxnType.EXPENSE, r.type)
        assertEquals(649.0, r.amount, 0.001)
        assertEquals("0362", r.last4)
        assertEquals("Netflix", r.merchant)
        assertTrue(r.isCreditCard)
        assertEquals("Entertainment", Categorizer.guess(r.merchant, "", r.type))
    }

    @Test fun hdfcNoticesAreIgnored() {
        ignored(hdfc, "Available Bal in HDFC Bank A/c XX1234 as on yesterday:23-SEP-26 is INR 5,089.37. Cheques are subject to clearing.For updated A/C Bal dial 18002703333.")
        ignored(hdfc, "Alert:\nINR.975.00 will be debited on 18/11/2026 from HDFC Bank Card 0362 for Google Play - Conten..\nID:YhgpMqCJD3\nAct:https://1.hdfc.bank.in/HDFCBK/a/wLHlKg")
        ignored(hdfc, "Statement Generated:\nFor HDFC Bank Credit Card XX0362.\nView: https://1.hdfc.bank.in/HDFCBK/s/a/2NWZvkL8\nPay: https://1.hdfc.bank.in/HDFCBK/s/a/vZX91RMJ")
        ignored(hdfc, "Service Update\nYour HDFC Bank A/c ending xx1234 is eligible for a Lifetime FREE RuPay Credit Card.\nCheck: https://1.hdfc.bank.in/HDFCBK/s/JbbYyWAJ T&C")
        ignored(hdfc, "Dear HDFC Bank Cardmember, Cashback, Instant Discount and Payback given upfront will be debited within 120 Days of Loan Preclosure")
        ignored(hdfc, "E-Mandate!\nRs.1000.00 will be deducted on 18/10/26, 00:00:00\nFor PHONEPE mandate\nUMN 6598db3368e248649b261698f98243a3@ybl\nMaintain Balance\n-HDFC Bank")
        ignored(hdfc, "Login Alert!\nWe noticed that there was a login to your NetBanking.\nIf it wasn''t you, please call us immediately at 18002586161.\nStay secure with HDFC Bank!")
        ignored(hdfc, "AutoPay Alert!\nYour HDFC Bank Credit Card 0362 bill\nTotal Amt: Rs.70889\nwill be deducted from your A/C 1234 on 05/NOV/2026. Ignore if paid")
        ignored(hdfc, "Limit modified: Online international transactions\nOn HDFC Bank Credit Card ending 0362.\nNew limit: Rs. 12,000\nNot you? Chat with us 7070022222 or Call 18002026161 for assistance.")
        ignored(hdfc, "Dear Customer,\nHDFC Bank update: Zero Processing fee is applicable on your existing loan facility.\nView details: https://1.hdfc.bank.in/HDFCBK/s/amva8A3v\nT&C")
    }

    // ------------------------------------------------------------------ American Express

    @Test fun amexSpendsAreOnACreditCard() {
        val a = p(amex, "AMEX: A transaction of INR 646.00 was made on your Card ending 5001 at FNP E Retail Private on 16-11-2026. Call 18004190691 if this was not made by you.")
        assertEquals(646.0, a.amount, 0.001)
        assertEquals(TxnType.EXPENSE, a.type)
        assertEquals("5001", a.last4)
        assertEquals("FNP E Retail Private", a.merchant)
        assertTrue("Amex only issues cards", a.isCreditCard)

        val b = p(amex, "Alert: You've spent INR 786.00 on your AMEX card ** 45001 at RAZORPAY RET on 14 December 2025 at 12:39 PM IST. Call 18004190691 if this was not made by you.")
        assertEquals(786.0, b.amount, 0.001)
        assertEquals("5001", b.last4) // the same card as "ending 5001"
        assertEquals("Razorpay Ret", b.merchant)
        assertTrue(b.isCreditCard)
    }

    @Test fun amexNoticesAreIgnored() {
        ignored(amex, "Keep yourself protected while using your Amex Card. Read about \"RBI Kehta hai\", a safe digital banking initiative here: https://go.amex/rbi")
        ignored(amex, "Frauds during festivities are on the rise! Stay alert for fake offers, phishing links and fraudulent calls. Read more on how you can protect yourself with Amex: https://go.amex/online-safety")
        ignored(amex, "Dear Cardmember, there have been some changes made to the Most Important Terms and Conditions (MITC) applicable to your American Express Card. These changes are effective immediately. Please click on amex.in/mitc")
    }

    // ------------------------------------------------------------------ Canara

    @Test fun canaraCredit() {
        val r = p(canara, "Dear Customer, Acct XXXX5678 credited with INR 7,000.00 on 23/09/26 from ARJUN MEHTA; UPI:935665080009; Bal INR 4,098.40-CanaraBank")
        assertEquals(TxnType.INCOME, r.type)
        assertEquals(7000.0, r.amount, 0.001)
        assertEquals("5678", r.last4)
        assertEquals("Arjun Mehta", r.merchant)
        assertEquals("935665080009", r.refNo)
        assertEquals(4098.40, r.balance!!, 0.001)
        assertEquals("Canara", r.bank)
    }

    /** The account credited is the one after "credited to", not the sender's account named later. */
    @Test fun canaraNeftCreditIsToOwnAccountNotSenders() {
        val r = p(canara, "An amount of INR 298.56 has been credited to XXXX1234 on 25/11/2026 towards NEFT by Sender Sovereign Gold Bonds Interest, IFSC RBIS0MBPA04, Sender A/c XXXX9876, RESERVE BANK OF INDIA, PAD MUM, UTR U000000011974108, Total Avail. Bal INR 10863.55- Canara Bank")
        assertEquals(TxnType.INCOME, r.type)
        assertEquals(298.56, r.amount, 0.001)
        assertEquals("1234", r.last4)
        assertEquals(10863.55, r.balance!!, 0.001)
    }

    @Test fun beneficiaryAccountIsNotMistakenForOwn() {
        val r = p(canara, "Beneficiary A/c XXXX4321 credited. Your a/c XXXX1234 debited with INR 5,000.00 on 20/11/26 via IMPS. Bal INR 1,000.00-Canara Bank")
        assertEquals("1234", r.last4)
    }

    @Test fun canaraDrIsADebit() {
        val r = p(canara, "Dear Customer, Acct XXXX5678 Dr. INR 5,000.00 on 06/11/26 to ARJUN MEHTA; UPI: 654420080010; Bal INR 8,923.81.Not you?SMS BLOCKUPI to 9901771222-CanaraBank")
        assertEquals(TxnType.EXPENSE, r.type)
        assertEquals(5000.0, r.amount, 0.001)
        assertEquals("5678", r.last4)
        assertEquals("Arjun Mehta", r.merchant)
        assertEquals("654420080010", r.refNo)
        assertEquals(8923.81, r.balance!!, 0.001)
    }

    @Test fun canaraLoanDebit() {
        val r = p(canara, "An amount of INR 1,819.00 has been DEBITED to your account XXXX5678 on 29/09/2026 towards Loan Drawdown. Total Avail.bal INR 61,644.15. - Canara Bank")
        assertEquals(TxnType.EXPENSE, r.type)
        assertEquals(1819.0, r.amount, 0.001)
        assertEquals("5678", r.last4)
        assertEquals("Loan Drawdown", r.merchant)
        assertEquals(61644.15, r.balance!!, 0.001)
        assertEquals("EMI & Loans", Categorizer.guess(r.merchant, "", r.type))
    }

    @Test fun canaraNoticesAreIgnored() {
        ignored(canara, "An amount of INR 2,783.60 has been kept as hold in your account Number ending with XXXX5678. Total Avail Bal INR 0.00 - Canara Bank.")
        ignored(canara, "SECURITY ALERT: You have logged in to Net Banking on 26.09.26 23:04. If not you, to lock IB services, SMS LOCKIBU <USERID> to 7799735705. -Canara Bank")
        ignored(canara, "Card ending 6899:PIN set is successful. For Online purchases, pls enable ecom channel and set limit through ai1/IB/ATM/Branch.-Canara Bank")
        ignored(canara, "UPI Autopay Mandate for Google Play debit of Rs.849.00 is scheduled on 10/11/2026 for the Month Bumble Pr with 0f0e259ede7341d0b8e15c4932cc397f@okaxis. Please ensure sufficient balance in your account. To stop, PAUSE/REVOKE mandate- Canara Bank.")
    }

    // ------------------------------------------------------------------ PhonePe wallet

    @Test fun phonePeWalletNamesThePayeeAfterFor() {
        val a = p("VM-PHONPE", "You've paid Rs.20 via PhonePe wallet for Ajit rajput. Not you? Call us on 022-68727374. Remaining balance: Rs.1073. To top-up click https://phone.pe/PHONPE/ws")
        assertEquals(20.0, a.amount, 0.001)
        assertEquals(TxnType.EXPENSE, a.type)
        assertEquals("Ajit rajput", a.merchant) // not "top-up click https://…"
        assertEquals("PhonePe", a.bank)
        assertNull(a.last4)
        assertEquals(1073.0, a.balance!!, 0.001)
        assertFalse(a.isCreditCard)
        assertEquals("Vishal tea stall", p("VM-PHONPE", "You've paid Rs.15 via PhonePe wallet for Vishal tea stall. Not you? Call us on 022-68727374. Remaining balance: Rs.1038. To top-up click https://phone.pe/PHONPE/ws").merchant)
        // Without a sender ID (read again from the stored text), the payee and issuer come out the same.
        val again = AlertParser.parse(null, "You've paid Rs.20 via PhonePe wallet for Ajit rajput. Not you? Call us on 022-68727374. Remaining balance: Rs.983. To top-up click https://phone.pe/PHONPE/ws")!!
        assertEquals("Ajit rajput", again.merchant)
        assertEquals("PhonePe", again.bank)
    }

    @Test fun emailedBalanceUpdateIsIgnored() {
        ignored("HDFC Bank InstaAlerts", "HDFC Bank InstaAlerts. View: Account update for your HDFC Bank A/c\nDear Customer,\nGreetings from HDFC Bank!\n\nThe available balance in your account ending XX1234 is Rs. 32,911.91 as of 17-11-26.")
    }

    // ------------------------------------------------------------------ categories

    @Test fun boilerplateInTheMessageDoesNotDecideTheCategory() {
        // "Available" contains "lab", "AutoPay" contains "auto", "click" contains "lic": none of these is a clue.
        assertEquals("Other", Categorizer.guess("Rohit", "Sent Rs.20 To Rohit. YOUR AVAILABLE LIMIT IS RS. 100. AutoPay. Please click here, it is applicable.", TxnType.EXPENSE))
        assertEquals("Other", Categorizer.guess("Chawla", "", TxnType.EXPENSE)) // "ola" inside a name
        assertEquals("Food & Dining", Categorizer.guess("Chawla tea", "", TxnType.EXPENSE))
        assertEquals("Food & Dining", Categorizer.guess("Appu and achus tea shop", "", TxnType.EXPENSE))
        assertEquals("Transport", Categorizer.guess("Ola", "", TxnType.EXPENSE))
        assertEquals("Entertainment", Categorizer.guess("Playstation", "", TxnType.EXPENSE))
        assertEquals("Investments", Categorizer.guess("Angel One Securities", "", TxnType.EXPENSE))
    }

    // ------------------------------------------------------------------ pairing

    private val noon = 1_794_000_000_000L
    private val min = 60_000L

    @Test fun moneyMovedBetweenOwnAccountsBecomesOneTransfer() {
        // HDFC says "Sent to ARJUN MEHTA"; minutes earlier or later Canara says "credited from ARJUN MEHTA", same UPI reference.
        val sent = p(hdfc, "Sent Rs.50000.00\nFrom HDFC Bank A/C *1234\nTo ARJUN MEHTA\nOn 07/11/26\nRef 299799350011\nNot You?\nCall 18002586161/SMS BLOCK UPI to 7308080808")
        val got = p(canara, "Dear Customer, Acct XXXX5678 credited with INR 50,000.00 on 07/11/26 from ARJUN MEHTA; UPI:299799350011; Bal INR 65,772.81-CanaraBank")
        assertEquals(sent.refNo, got.refNo)

        val debit = Txn(id = 1, amount = 50_000.0, type = TxnType.EXPENSE, accountId = 1, category = "Other", timestamp = noon, source = Source.SMS, rawText = "sent", refNo = sent.refNo)
        // The credit arrives for account 2: the debit from account 1 is its other half.
        assertEquals(debit, Dedup.otherLeg(got, noon - 10 * min, accountId = 2, sameRef = listOf(debit), sameAmount = listOf(debit)))
        // And the other way round, when the credit was captured first.
        val credit = Txn(id = 2, amount = 50_000.0, type = TxnType.INCOME, accountId = 2, category = "Other Income", timestamp = noon, source = Source.SMS, rawText = "got", refNo = got.refNo)
        assertEquals(credit, Dedup.otherLeg(sent, noon + 10 * min, accountId = 1, sameRef = listOf(credit), sameAmount = listOf(credit)))

        // Not a pair: the same account (a re-scan), an alert for an unknown account, or one already paired.
        assertNull(Dedup.otherLeg(got, noon, accountId = 1, sameRef = listOf(debit), sameAmount = listOf(debit)))
        assertNull(Dedup.otherLeg(got, noon, accountId = null, sameRef = listOf(debit), sameAmount = listOf(debit)))
        assertNull(Dedup.otherLeg(got, noon, accountId = 2, sameRef = listOf(debit.copy(altText = "paired")), sameAmount = emptyList()))
        // Without a shared reference, the two must be minutes apart, not hours.
        val noRef = debit.copy(refNo = "other")
        assertEquals(noRef, Dedup.otherLeg(got, noon + 5 * min, 2, emptyList(), listOf(noRef)))
        assertNull(Dedup.otherLeg(got, noon + 90 * min, 2, emptyList(), listOf(noRef)))
        // A card bill payment is never "the other half of a transfer between accounts".
        val cred = p(hdfc, "Sent Rs.50000.00\nFrom HDFC Bank A/C *1234\nTo CRED Club\nOn 07/11/26\nRef 299799350012\nNot You?\nCall 18002586161/SMS BLOCK UPI to 7308080808")
        assertNull(Dedup.otherLeg(cred, noon, 1, emptyList(), listOf(credit)))
    }

    @Test fun cardIssuersConfirmationOfAPaymentAlreadyRecordedIsNotCountedAgain() {
        // ₹919 left the bank through an app; the card issuer confirms ₹921.
        val received = p(dbs, "Update: We have received your payment of INR 921.00 towards your DBS Bank Credit Card. Available limit: INR 191,000.00.")
        val recorded = Txn(id = 3, amount = 919.0, type = TxnType.TRANSFER, accountId = 1, toAccountId = 5, category = "Credit Card Payment", timestamp = noon)
        val r = Dedup.check(received, noon + 2 * min, Source.SMS, "received 921", accountId = 5, sameAmount = emptyList(), refSeen = false, around = listOf(recorded))
        assertTrue(r is Dedup.Result.Absorb)
        // A second confirmation for a payment that already has one is dropped.
        assertEquals(Dedup.Result.Duplicate, Dedup.check(received, noon + 3 * min, Source.SMS, "received 921", 5, emptyList(), false, around = listOf(recorded.copy(altText = "received 921"))))
        // A different card, a very different amount, or a transfer with no paying account on record: a new transaction.
        assertEquals(Dedup.Result.New, Dedup.check(received, noon, Source.SMS, "x", 6, emptyList(), false, around = listOf(recorded)))
        assertEquals(Dedup.Result.New, Dedup.check(received, noon, Source.SMS, "x", 5, emptyList(), false, around = listOf(recorded.copy(amount = 500.0))))
        assertEquals(Dedup.Result.New, Dedup.check(received, noon, Source.SMS, "x", 5, emptyList(), false, around = listOf(recorded.copy(accountId = null))))
    }

    @Test fun recordingACardPaymentByHandReplacesBothCapturedAlerts() {
        val bankSide = Txn(id = 7, amount = 919.0, type = TxnType.TRANSFER, accountId = 1, category = "Credit Card Payment", note = "CRED Club", timestamp = noon, source = Source.SMS, rawText = "Sent Rs.919.00 To CRED Club")
        val cardSide = Txn(id = 8, amount = 921.0, type = TxnType.TRANSFER, toAccountId = 5, category = "Credit Card Payment", timestamp = noon + min, source = Source.SMS, rawText = "received your payment of INR 921.00")
        val unrelated = Txn(id = 9, amount = 921.0, type = TxnType.TRANSFER, toAccountId = 6, category = "Credit Card Payment", timestamp = noon, source = Source.SMS, rawText = "another card")
        val entry = Txn(amount = 919.0, type = TxnType.TRANSFER, accountId = 1, toAccountId = 5, category = "Credit Card Payment", timestamp = noon + 30 * min)
        assertEquals(listOf(7L, 8L), Dedup.capturedTwins(entry, listOf(bankSide, cardSide, unrelated)).map { it.id })
    }
}
