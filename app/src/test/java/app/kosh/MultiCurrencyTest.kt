package app.kosh

import app.kosh.capture.AlertParser
import app.kosh.data.CurrencySpec
import app.kosh.data.TxnType
import app.kosh.ui.money
import app.kosh.ui.moneyShort
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class MultiCurrencyTest {

    @Test
    fun formatsInrUsdAndCustomCurrencies() {
        assertEquals("₹846.91", money(846.91, CurrencySpec.INR))
        assertEquals("₹1.08Cr", moneyShort(10802846.91, CurrencySpec.INR))
        assertEquals("₹2.50L", moneyShort(250000.0, CurrencySpec.INR))

        assertEquals("$1,234,567.89", money(1234567.89, CurrencySpec.USD))
        assertEquals("$1.23M", moneyShort(1234567.89, CurrencySpec.USD))

        val eur = CurrencySpec("EUR", "€", "Euro", indianGrouping = false, custom = true)
        assertEquals("−€450.50", money(-450.5, eur))
        assertEquals("€12.5K", moneyShort(12500.0, eur))
    }

    @Test
    fun isolatesDatabaseNamesPerCurrency() {
        assertEquals("kosh.db", CurrencySpec.INR.dbName)
        assertEquals("proofs", CurrencySpec.INR.proofsDirName)

        assertEquals("kosh_USD.db", CurrencySpec.USD.dbName)
        assertEquals("proofs_USD", CurrencySpec.USD.proofsDirName)

        val eur = CurrencySpec("EUR", "€", "Euro", custom = true)
        assertEquals("kosh_EUR.db", eur.dbName)
        assertEquals("proofs_EUR", eur.proofsDirName)
    }

    @Test
    fun parsesUsdAndCustomCurrencyAlerts() {
        val eur = CurrencySpec("EUR", "€", "Euro", custom = true)
        val aed = CurrencySpec("AED", "AED", "UAE Dirham", custom = true)
        val extras = listOf(CurrencySpec.INR, CurrencySpec.USD, eur, aed)

        val usdAlert = AlertParser.parse(
            "CHASE",
            "Chase: You spent $42.50 at Whole Foods on card ending 1234.",
            extras,
        )
        assertNotNull(usdAlert)
        assertEquals("USD", usdAlert!!.currency)
        assertEquals(42.50, usdAlert.amount, 0.001)
        assertEquals(TxnType.EXPENSE, usdAlert.type)
        assertEquals("Chase", usdAlert.bank)
        assertEquals("1234", usdAlert.last4)

        val eurAlert = AlertParser.parse(
            "REVOLUT",
            "Revolut: Paid €19.90 at Cafe Berlin from account 8899.",
            extras,
        )
        assertNotNull(eurAlert)
        assertEquals("EUR", eurAlert!!.currency)
        assertEquals(19.90, eurAlert.amount, 0.001)

        val aedAlert = AlertParser.parse(
            "EMIRATES",
            "Emirates NBD: AED 250.00 debited from account ending 4321 at Carrefour.",
            extras,
        )
        assertNotNull(aedAlert)
        assertEquals("AED", aedAlert!!.currency)
        assertEquals(250.0, aedAlert.amount, 0.001)

        val inrAlert = AlertParser.parse(
            "VM-HDFCBK",
            "Rs.500.00 debited from a/c **1234 at Swiggy.",
            extras,
        )
        assertNotNull(inrAlert)
        assertEquals("INR", inrAlert!!.currency)
    }
}
