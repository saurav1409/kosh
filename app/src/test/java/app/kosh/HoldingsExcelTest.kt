package app.kosh

import app.kosh.data.Holding
import app.kosh.data.HoldingKind
import app.kosh.data.HoldingsExcel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class HoldingsExcelTest {

    @Test
    fun roundTripXlsxPreservesAllFieldsAndLongReferences() {
        val input = listOf(
            Holding(
                id = 42L,
                name = "HDFC 1Y FD & Tax Saver",
                kind = HoldingKind.FD,
                invested = 250000.0,
                currentValue = 264500.5,
                note = "Auto-renew \"principal\"",
                institution = "HDFC Bank",
                reference = "5030012345678901",
                rate = 7.25,
                startDate = "2025-04-15",
                maturityDate = "2026-04-15",
                maturityValue = 268125.0,
                units = null,
                monthly = null,
                risk = "Low",
            ),
            Holding(
                id = 7L,
                name = "Parag Parikh Flexi Cap",
                kind = HoldingKind.MUTUAL_FUND,
                invested = 120000.0,
                currentValue = 148500.0,
                institution = "PPFAS",
                reference = "10293847/56",
                startDate = "2023-01-10",
                units = 1842.345,
                monthly = 10000.0,
                risk = "High",
            ),
        )

        val xlsx = HoldingsExcel.exportXlsx(input)
        val result = HoldingsExcel.parse(xlsx)

        assertTrue("Unexpected warnings: ${result.warnings}", result.warnings.isEmpty())
        assertEquals(2, result.rows.size)

        val fd = result.rows[0]
        assertEquals(42L, fd.existingId)
        assertEquals("HDFC 1Y FD & Tax Saver", fd.holding.name)
        assertEquals(HoldingKind.FD, fd.holding.kind)
        assertEquals("HDFC Bank", fd.holding.institution)
        assertEquals("5030012345678901", fd.holding.reference)
        assertEquals(250000.0, fd.holding.invested, 0.001)
        assertEquals(264500.5, fd.holding.currentValue, 0.001)
        assertEquals(7.25, fd.holding.rate!!, 0.001)
        assertEquals("2025-04-15", fd.holding.startDate)
        assertEquals("2026-04-15", fd.holding.maturityDate)
        assertEquals(268125.0, fd.holding.maturityValue!!, 0.001)
        assertEquals("Low", fd.holding.risk)
        assertEquals("Auto-renew \"principal\"", fd.holding.note)

        val mf = result.rows[1]
        assertEquals(7L, mf.existingId)
        assertEquals(HoldingKind.MUTUAL_FUND, mf.holding.kind)
        assertEquals("10293847/56", mf.holding.reference)
        assertEquals(1842.345, mf.holding.units!!, 0.001)
        assertEquals(10000.0, mf.holding.monthly!!, 0.001)
    }

    @Test
    fun parsesExcelResavedWithSharedStringsAndSerialDates() {
        // Simulate a workbook re-saved by desktop Excel: sharedStrings.xml, skipped empty cells, serial date 45762 = 2025-04-15
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            fun put(name: String, xml: String) {
                z.putNextEntry(ZipEntry(name))
                z.write(xml.toByteArray(Charsets.UTF_8))
                z.closeEntry()
            }
            put(
                "xl/sharedStrings.xml",
                """<?xml version="1.0" encoding="UTF-8"?>
                <sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" count="9" uniqueCount="9">
                  <si><t>ID</t></si>
                  <si><t>Name</t></si>
                  <si><t>Type</t></si>
                  <si><t>Institution</t></si>
                  <si><t>Reference</t></si>
                  <si><t>Invested</t></si>
                  <si><t>Start Date</t></si>
                  <si><t>SBI FD</t></si>
                  <si><t>Fixed deposit</t></si>
                  <si><t>SBI</t></si>
                </sst>""".trimIndent(),
            )
            put(
                "xl/worksheets/sheet1.xml",
                """<?xml version="1.0" encoding="UTF-8"?>
                <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                  <sheetData>
                    <row r="1">
                      <c r="A1" t="s"><v>0</v></c>
                      <c r="B1" t="s"><v>1</v></c>
                      <c r="C1" t="s"><v>2</v></c>
                      <c r="D1" t="s"><v>3</v></c>
                      <c r="E1" t="s"><v>4</v></c>
                      <c r="F1" t="s"><v>5</v></c>
                      <c r="G1" t="s"><v>6</v></c>
                    </row>
                    <row r="2">
                      <c r="A2"><v>12</v></c>
                      <c r="B2" t="s"><v>7</v></c>
                      <c r="C2" t="s"><v>8</v></c>
                      <c r="D2" t="s"><v>9</v></c>
                      <c r="F2"><v>100000</v></c>
                      <c r="G2"><v>45762</v></c>
                    </row>
                  </sheetData>
                </worksheet>""".trimIndent(),
            )
        }

        val res = HoldingsExcel.parse(out.toByteArray())
        assertTrue("Warnings: ${res.warnings}", res.warnings.isEmpty())
        assertEquals(1, res.rows.size)
        val row = res.rows[0]
        assertEquals(12L, row.existingId)
        assertEquals("SBI FD", row.holding.name)
        assertEquals(HoldingKind.FD, row.holding.kind)
        assertEquals("SBI", row.holding.institution)
        assertNull(row.holding.reference)
        assertEquals(100000.0, row.holding.invested, 0.001)
        assertEquals(100000.0, row.holding.currentValue, 0.001)
        assertEquals("2025-04-15", row.holding.startDate)
    }

    @Test
    fun parsesCsvWithCurrencySymbolsDatesAndFlexibleTypes() {
        val csv = "\uFEFFID,Name,Type,Bank,FD Number,Invested,Current Value,Interest Rate (%),Start Date,Maturity Date,Risk\n" +
            "5,\"ICICI FD, 18M\",FD,ICICI Bank,004123456789,\"₹1,50,000\",\"₹1,58,200\",7.1%,15/04/2025,15 Oct 2026,low\n" +
            ",Nifty 50 ETF,Stocks,Zerodha,,\"50,000\",\"54,200\",,,,high\n" +
            ",Bad Row,Spaceship,Mars,,1000,1000,,,,\n"

        val res = HoldingsExcel.parse(csv.toByteArray(Charsets.UTF_8))
        assertEquals(2, res.rows.size)
        assertEquals(1, res.warnings.size)

        val icici = res.rows[0]
        assertEquals(5L, icici.existingId)
        assertEquals("ICICI FD, 18M", icici.holding.name)
        assertEquals(HoldingKind.FD, icici.holding.kind)
        assertEquals("ICICI Bank", icici.holding.institution)
        assertEquals("004123456789", icici.holding.reference)
        assertEquals(150000.0, icici.holding.invested, 0.001)
        assertEquals(158200.0, icici.holding.currentValue, 0.001)
        assertEquals(7.1, icici.holding.rate!!, 0.001)
        assertEquals("2025-04-15", icici.holding.startDate)
        assertEquals("2026-10-15", icici.holding.maturityDate)
        assertEquals("Low", icici.holding.risk)

        val etf = res.rows[1]
        assertNull(etf.existingId)
        assertEquals(HoldingKind.EQUITY, etf.holding.kind)
        assertEquals("High", etf.holding.risk)
    }
}
