package app.kosh

import app.kosh.data.VaultCodec
import app.kosh.data.VaultCustomField
import app.kosh.data.VaultDedup
import app.kosh.data.VaultExcel
import app.kosh.data.VaultItem
import app.kosh.data.VaultItemType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultTest {

    @Test
    fun roundTripSerializationPreservesAllItemTypesAndCustomFields() {
        val items = listOf(
            VaultItem(
                id = "login-1",
                type = VaultItemType.LOGIN,
                title = "GitHub",
                favorite = true,
                tags = listOf("dev", "work"),
                fields = mapOf(
                    "url" to "https://github.com",
                    "username" to "saurav@example.com",
                    "password" to "Str0ng!Pass#99",
                ),
                customFields = listOf(
                    VaultCustomField(id = "cf-1", label = "Recovery Code", value = "ABCD-1234", secret = true),
                ),
                notes = "2FA via authenticator",
                createdAt = 1_700_000_000_000L,
                updatedAt = 1_700_000_001_000L,
            ),
            VaultItem(
                id = "bank-1",
                type = VaultItemType.BANK,
                title = "HDFC Salary",
                fields = mapOf(
                    "bankName" to "HDFC Bank",
                    "accountNumber" to "50100123456789",
                    "ifsc" to "HDFC0001234",
                    "upiPin" to "2580",
                ),
                createdAt = 1_700_000_002_000L,
                updatedAt = 1_700_000_003_000L,
            ),
            VaultItem(
                id = "card-1",
                type = VaultItemType.CARD,
                title = "ICICI Amazon Pay",
                fields = mapOf(
                    "bankName" to "ICICI",
                    "network" to "Visa",
                    "cardNumber" to "4111222233334444",
                    "expiry" to "09/29",
                    "cvv" to "842",
                ),
                createdAt = 1_700_000_004_000L,
                updatedAt = 1_700_000_005_000L,
            ),
            VaultItem(
                id = "id-1",
                type = VaultItemType.IDENTITY,
                title = "PAN Card",
                fields = mapOf(
                    "docType" to "PAN",
                    "idNumber" to "ABCDE1234F",
                ),
                createdAt = 1_700_000_006_000L,
                updatedAt = 1_700_000_007_000L,
            ),
            VaultItem(
                id = "note-1",
                type = VaultItemType.NOTE,
                title = "Home Wi-Fi & Locker",
                notes = "Locker #42 at main branch",
                createdAt = 1_700_000_008_000L,
                updatedAt = 1_700_000_009_000L,
            ),
        )

        val json = VaultCodec.write(items)
        val decoded = VaultCodec.read(json)

        assertEquals(5, decoded.size)
        // Favorite comes first
        assertEquals("login-1", decoded[0].id)
        assertEquals("Str0ng!Pass#99", decoded[0].fields["password"])
        assertEquals(listOf("dev", "work"), decoded[0].tags)
        assertEquals(1, decoded[0].customFields.size)
        assertTrue(decoded[0].customFields[0].secret)

        // Then ordered by updatedAt descending
        assertEquals("note-1", decoded[1].id)
        assertEquals("id-1", decoded[2].id)
        assertEquals("card-1", decoded[3].id)
        assertEquals("bank-1", decoded[4].id)
    }

    @Test
    fun maskingAndCardFormattingBehaveSafely() {
        assertEquals("4111 2222 3333 4444", VaultCodec.formatCardNumber("4111222233334444"))
        assertEquals("3782 822463 10005", VaultCodec.formatCardNumber("378282246310005"))
        assertEquals("•••• •••• •••• 4444", VaultCodec.maskSecret("4111 2222 3333 4444", keepLast4 = true))
        assertEquals("••••••", VaultCodec.maskSecret("842", keepLast4 = false))
    }

    @Test
    fun searchMatchesMetadataAndLast4WithoutLeakingPasswords() {
        val card = VaultItem(
            type = VaultItemType.CARD,
            title = "Travel Card",
            tags = listOf("travel", "forex"),
            fields = mapOf(
                "bankName" to "Axis Bank",
                "cardNumber" to "5123456789019876",
                "cvv" to "919",
                "pin" to "4321",
            ),
        )

        assertTrue(card.matchesQuery("axis"))
        assertTrue(card.matchesQuery("forex"))
        assertTrue(card.matchesQuery("9876"))
        assertFalse(card.matchesQuery("919"))
        assertFalse(card.matchesQuery("4321"))
    }

    @Test
    fun passwordGeneratorRespectsLengthAndCharacterClasses() {
        val pw = VaultCodec.generatePassword(length = 20, upper = true, lower = true, digits = true, symbols = true)
        assertEquals(20, pw.length)
        assertTrue(pw.any { it.isUpperCase() })
        assertTrue(pw.any { it.isLowerCase() })
        assertTrue(pw.any { it.isDigit() })
        assertTrue(pw.any { !it.isLetterOrDigit() })

        val noSym = VaultCodec.generatePassword(length = 14, upper = true, lower = true, digits = true, symbols = false)
        assertEquals(14, noSym.length)
        assertTrue(noSym.all { it.isLetterOrDigit() })
    }

    @Test
    fun excelImporterHandlesAllFourAttachedSchemasStackedAndDuplicateIfsc() {
        val csv = """
            Bank name,Account no.,IFSC Code,Branch,Customer id,I banking password,Micr no,Ifsc code,Branch phone no,Pr code / Branch code
            HDFC Bank,50100123456789.0,HDFC0001234,Indiranagar,99887766,NetPass#1,560240012,HDFC0001234,08025251234,PR-402
            SBI,3.0100987654321E+13,,Koramangala,11223344,SbiPass!2,560002011,SBIN0004321,08025530000,BR-09

            Item name,Code
            Home Safe,884422
            PAN Card,ABCDE1234F

            Card name,Card Number,Pin,Holder,Expiration,Security Code,Payment Limit Internet,Payment Limit Shop,Note,Branch code
            ICICI Amazon Pay,4111222233334444,1234,Saurav Kumar,08/29,842,100000,50000,Primary online card,BR-11

            Account,Email,Password,Web Site,Note
            GitHub,saurav@example.com,GhPass!99,https://github.com,Work & side projects
        """.trimIndent()

        val res = VaultExcel.parse(csv.toByteArray(Charsets.UTF_8))
        assertEquals(6, res.items.size)

        val hdfc = res.items.first { it.title == "HDFC Bank" }
        assertEquals(VaultItemType.BANK, hdfc.type)
        assertEquals("50100123456789", hdfc.fields["accountNumber"])
        assertEquals("HDFC0001234", hdfc.fields["ifsc"])
        assertEquals("Indiranagar", hdfc.fields["branch"])
        assertEquals("99887766", hdfc.fields["customerId"])
        assertEquals("NetPass#1", hdfc.fields["netbankingPassword"])
        assertEquals("560240012", hdfc.fields["micr"])
        assertEquals("08025251234", hdfc.fields["branchPhone"])
        assertEquals("PR-402", hdfc.fields["branchCode"])
        // Identical duplicate IFSC should not create redundant custom field
        assertTrue(hdfc.customFields.isEmpty())

        val sbi = res.items.first { it.title == "SBI" }
        assertEquals(VaultItemType.BANK, sbi.type)
        assertEquals("30100987654321", sbi.fields["accountNumber"])
        // First IFSC column was blank, second `Ifsc code` column populated it!
        assertEquals("SBIN0004321", sbi.fields["ifsc"])

        val safe = res.items.first { it.title == "Home Safe" }
        assertEquals(VaultItemType.IDENTITY, safe.type)
        assertEquals("884422", safe.fields["idNumber"])

        val card = res.items.first { it.title == "ICICI Amazon Pay" }
        assertEquals(VaultItemType.CARD, card.type)
        assertEquals("4111222233334444", card.fields["cardNumber"])
        assertEquals("1234", card.fields["pin"])
        assertEquals("Saurav Kumar", card.fields["cardholderName"])
        assertEquals("08/29", card.fields["expiry"])
        assertEquals("842", card.fields["cvv"])
        assertEquals("100000", card.fields["paymentLimitInternet"])
        assertEquals("50000", card.fields["paymentLimitShop"])
        assertEquals("Primary online card", card.notes)
        assertEquals("BR-11", card.fields["branchCode"])

        val login = res.items.first { it.title == "GitHub" }
        assertEquals(VaultItemType.LOGIN, login.type)
        assertEquals("saurav@example.com", login.fields["username"])
        assertEquals("GhPass!99", login.fields["password"])
        assertEquals("https://github.com", login.fields["url"])
        assertEquals("Work & side projects", login.notes)
    }

    @Test
    fun multiSheetXlsxExportAndReImportRoundTripsLosslessly() {
        val original = listOf(
            VaultItem(
                type = VaultItemType.BANK,
                title = "HDFC Bank",
                fields = mapOf(
                    "bankName" to "HDFC Bank",
                    "accountNumber" to "00123456789012",
                    "ifsc" to "HDFC0001234",
                    "micr" to "560240012",
                    "branch" to "MG Road",
                    "branchCode" to "PR-12",
                    "branchPhone" to "08012345678",
                    "customerId" to "9876543",
                    "netbankingPassword" to "BankSecret#7",
                ),
                tags = listOf("salary"),
            ),
            VaultItem(
                type = VaultItemType.CARD,
                title = "Amex Gold",
                fields = mapOf(
                    "cardNumber" to "378282246310005",
                    "pin" to "0420",
                    "cardholderName" to "Saurav",
                    "expiry" to "11/28",
                    "cvv" to "1234",
                    "paymentLimitInternet" to "250000",
                    "paymentLimitShop" to "150000",
                    "branchCode" to "AMX-01",
                ),
                notes = "Lounge access card",
            ),
            VaultItem(
                type = VaultItemType.LOGIN,
                title = "Zerodha",
                fields = mapOf(
                    "username" to "AB1234",
                    "password" to "Trade@2026!",
                    "url" to "https://kite.zerodha.com",
                ),
                customFields = listOf(
                    VaultCustomField(label = "Support PIN", value = "9090", secret = true),
                ),
            ),
            VaultItem(
                type = VaultItemType.IDENTITY,
                title = "Office Door Code",
                fields = mapOf("idNumber" to "0079"),
            ),
            VaultItem(
                type = VaultItemType.NOTE,
                title = "Recovery Codes",
                notes = "CODE-1\nCODE-2",
            ),
        )

        val xlsxBytes = VaultExcel.exportXlsx(original)
        assertTrue(VaultExcel.isExcelOrCsv(xlsxBytes))

        val parsed = VaultExcel.parse(xlsxBytes)
        assertEquals(5, parsed.sheetCount)
        assertEquals(5, parsed.items.size)

        val bank = parsed.items.first { it.type == VaultItemType.BANK }
        assertEquals("00123456789012", bank.fields["accountNumber"])
        assertEquals("560240012", bank.fields["micr"])
        assertEquals("PR-12", bank.fields["branchCode"])
        assertEquals("08012345678", bank.fields["branchPhone"])

        val card = parsed.items.first { it.type == VaultItemType.CARD }
        assertEquals("0420", card.fields["pin"])
        assertEquals("250000", card.fields["paymentLimitInternet"])
        assertEquals("150000", card.fields["paymentLimitShop"])
        assertEquals("AMX-01", card.fields["branchCode"])

        val login = parsed.items.first { it.type == VaultItemType.LOGIN }
        assertEquals(1, login.customFields.size)
        assertEquals("Support PIN", login.customFields[0].label)
        assertEquals("9090", login.customFields[0].value)
        assertTrue(login.customFields[0].secret)

        val code = parsed.items.first { it.type == VaultItemType.IDENTITY }
        assertEquals("0079", code.fields["idNumber"])
    }

    @Test
    fun dedup_mergesLoginVariants_preservesFieldsAndFlagsPasswordConflicts() {
        val older = VaultItem(
            id = "login-old",
            type = VaultItemType.LOGIN,
            title = "GitHub",
            favorite = true,
            tags = listOf("dev"),
            fields = mapOf(
                "url" to "https://www.github.com/login",
                "username" to "saurav@example.com",
                "password" to "oldPass123",
                "recoveryEmail" to "backup@example.com",
            ),
            customFields = listOf(VaultCustomField(label = "Backup Code", value = "112233", secret = true)),
            notes = "Old note",
            createdAt = 1000L,
            updatedAt = 2000L,
        )
        val newer = VaultItem(
            id = "login-new",
            type = VaultItemType.LOGIN,
            title = "Github Account",
            favorite = false,
            tags = listOf("work"),
            fields = mapOf(
                "url" to "github.com",
                "username" to "SAURAV@EXAMPLE.COM",
                "password" to "newPass456",
            ),
            notes = "New note",
            createdAt = 3000L,
            updatedAt = 5000L,
        )
        val unrelated = VaultItem(
            id = "login-other",
            type = VaultItemType.LOGIN,
            title = "GitLab",
            fields = mapOf("url" to "https://gitlab.com", "username" to "saurav@example.com", "password" to "abc"),
            updatedAt = 4000L,
        )

        val groups = VaultDedup.findGroups(listOf(older, newer, unrelated))
        assertEquals(1, groups.size)
        val g = groups.first()
        assertEquals(1, g.removeCount)
        assertTrue(g.hasPasswordConflict)
        assertEquals("login-new", g.merged.id)
        assertEquals("newPass456", g.merged.fields["password"])
        assertEquals("backup@example.com", g.merged.fields["recoveryEmail"])
        assertTrue(g.merged.favorite)
        assertEquals(listOf("work", "dev"), g.merged.tags)
        assertEquals(1, g.merged.customFields.size)
        assertTrue(g.merged.notes.contains("New note"))
        assertTrue(g.merged.notes.contains("Old note"))
        assertEquals(1000L, g.merged.createdAt)

        val cleaned = VaultDedup.applyRemoval(listOf(older, newer, unrelated), groups)
        assertEquals(2, cleaned.size)
        assertTrue(cleaned.any { it.id == "login-new" })
        assertTrue(cleaned.any { it.id == "login-other" })
        assertFalse(cleaned.any { it.id == "login-old" })
    }

    @Test
    fun dedup_matchesBanksAndCardsByDigits_andLeavesUnselectedGroupsUntouched() {
        val b1 = VaultItem(
            id = "b1",
            type = VaultItemType.BANK,
            title = "HDFC Savings",
            fields = mapOf("accountNumber" to "0012-3456-7890", "ifsc" to "HDFC0001234"),
            updatedAt = 1000L,
        )
        val b2 = VaultItem(
            id = "b2",
            type = VaultItemType.BANK,
            title = "HDFC Bank",
            fields = mapOf("accountNumber" to "0012 3456 7890", "upiPin" to "1234"),
            updatedAt = 2000L,
        )
        val c1 = VaultItem(
            id = "c1",
            type = VaultItemType.CARD,
            title = "Amex",
            fields = mapOf("cardNumber" to "3782 822463 10005", "pin" to "0420"),
            updatedAt = 1000L,
        )
        val c2 = VaultItem(
            id = "c2",
            type = VaultItemType.CARD,
            title = "Amex Platinum",
            fields = mapOf("cardNumber" to "378282246310005", "pin" to "0420"),
            updatedAt = 3000L,
        )

        val all = listOf(b1, b2, c1, c2)
        val groups = VaultDedup.findGroups(all)
        assertEquals(2, groups.size)
        assertTrue(groups.none { it.hasPasswordConflict })

        // Apply only the bank group, leaving cards untouched
        val bankOnly = groups.filter { it.merged.type == VaultItemType.BANK }
        val result = VaultDedup.applyRemoval(all, bankOnly)
        assertEquals(3, result.size)
        val mergedBank = result.first { it.type == VaultItemType.BANK }
        assertEquals("b2", mergedBank.id)
        assertEquals("HDFC0001234", mergedBank.fields["ifsc"])
        assertEquals("1234", mergedBank.fields["upiPin"])
        assertEquals(2, result.count { it.type == VaultItemType.CARD })
    }
}
