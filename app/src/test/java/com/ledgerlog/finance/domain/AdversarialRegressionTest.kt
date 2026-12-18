package com.ledgerlog.finance.domain

import com.ledgerlog.finance.data.local.AccountEntity
import com.ledgerlog.finance.data.local.InvestmentEventEntity
import com.ledgerlog.finance.data.local.TransactionEntity
import com.ledgerlog.finance.data.model.AccountType
import com.ledgerlog.finance.data.model.BudgetStatus
import com.ledgerlog.finance.data.model.CapitalGainsModel
import com.ledgerlog.finance.data.model.InvestmentEventType
import com.ledgerlog.finance.data.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset

class AdversarialRegressionTest {

    @Test
    fun `LedgerEngine does not wrap-overflow 32-bit savingsRateBps or budget usedBps on extreme ratios`() {
        // 300_000 * 10_000 = 3_000_000_000 > Int.MAX_VALUE (wraps to -1_294_967_296 if .toInt() precedes clamping!)
        val extremeTxs = listOf(
            TransactionEntity(1, 1L, null, null, "salary", TransactionType.INCOME, 1L, "EUR", "2026-05-01", 1000L, "Penny"),
            TransactionEntity(2, 1L, null, null, "housing", TransactionType.EXPENSE, 300_000L, "EUR", "2026-05-02", 2000L, "Rent")
        )
        val cf = LedgerEngine.computeMonthlyCashflow(extremeTxs, YearMonth.of(2026, 5), "EUR", LedgerEngine.buildFxMap(emptyList()))
        assertEquals(-10_000, cf.savingsRateBps)

        val tinyBudgetCats = LedgerEngine.defaultCategories().map {
            if (it.id == "housing") it.copy(monthlyBudgetMinor = 1L) else it
        }
        val budgets = LedgerEngine.evaluateCategoryBudgets(
            categories = tinyBudgetCats,
            transactions = extremeTxs,
            month = YearMonth.of(2026, 5),
            today = LocalDate.of(2026, 5, 10),
            baseCurrency = "EUR",
            fxRates = LedgerEngine.buildFxMap(emptyList())
        ).associateBy { it.category.id }
        assertEquals(BudgetStatus.OVERSPENT, budgets["housing"]!!.status)
        assertEquals(999_999, budgets["housing"]!!.usedBps)
    }

    @Test
    fun `LedgerEngine parseMajorToMinor handles SEK kr, accounting parens, trailing minus, MT940 trailing comma, and rejects scientific notation`() {
        assertEquals(12_050L, LedgerEngine.parseMajorToMinor("120,50 kr"))
        assertEquals(-4_590L, LedgerEngine.parseMajorToMinor("(45.90)"))
        assertEquals(-4_590L, LedgerEngine.parseMajorToMinor("45,90-"))
        assertEquals(25_000L, LedgerEngine.parseMajorToMinor("250,"))
        assertEquals(123_456_700L, LedgerEngine.parseMajorToMinor("1.234.567"))
        assertNull(LedgerEngine.parseMajorToMinor("1e5"))
    }

    @Test
    fun `CAMT053 parses multiple Stmt blocks, multi-entity DOCTYPE, single-pass entities, AddtlNtryInf fees, and same-day AcctSvcrRef uniqueness`() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <!DOCTYPE foo [
              <!ENTITY xxe1 SYSTEM "file:///etc/passwd">
              <!ENTITY xxe2 SYSTEM "http://evil.example/xxe">
            ]>
            <Document xmlns="urn:iso:std:iso:20022:tech:xsd:camt.053.001.02">
              <BkToCstmrStmt>
                <Stmt>
                  <Acct><Id><IBAN>LV87HABA0551012345678</IBAN></Id></Acct>
                  <Ntry>
                    <Amt Ccy="EUR">3.50</Amt>
                    <CdtDbtInd>DBIT</CdtDbtInd>
                    <BookgDt><Dt>2026-05-10</Dt></BookgDt>
                    <AcctSvcrRef>ARC0001</AcctSvcrRef>
                    <NtryDtls><TxDtls>
                      <RltdPties><Cdtr><Nm>Coffee &amp;lt; Lab</Nm></Cdtr></RltdPties>
                      <RmtInf><Ustrd>POS Card Payment</Ustrd></RmtInf>
                    </TxDtls></NtryDtls>
                  </Ntry>
                  <Ntry>
                    <Amt Ccy="EUR">3.50</Amt>
                    <CdtDbtInd>DBIT</CdtDbtInd>
                    <BookgDt><Dt>2026-05-10</Dt></BookgDt>
                    <AcctSvcrRef>ARC0002</AcctSvcrRef>
                    <NtryDtls><TxDtls>
                      <RltdPties><Cdtr><Nm>Coffee &amp;lt; Lab</Nm></Cdtr></RltdPties>
                      <RmtInf><Ustrd>POS Card Payment</Ustrd></RmtInf>
                    </TxDtls></NtryDtls>
                  </Ntry>
                </Stmt>
                <Stmt>
                  <Acct><Id><IBAN>LV87HABA0551012345678</IBAN></Id></Acct>
                  <Ntry>
                    <Amt Ccy="EUR">1.50</Amt>
                    <CdtDbtInd>DBIT</CdtDbtInd>
                    <BookgDt><Dt>2026-05-11</Dt></BookgDt>
                    <AddtlNtryInf>Monthly card service fee</AddtlNtryInf>
                  </Ntry>
                </Stmt>
              </BkToCstmrStmt>
            </Document>
        """.trimIndent()

        val res = BankImportEngine.parseCamt053(xml)
        assertEquals(3, res.transactions.size)
        assertEquals("Coffee &lt; Lab", res.transactions[0].counterparty)
        assertNotEquals(res.transactions[0].dedupHash, res.transactions[1].dedupHash)
        assertEquals("Monthly card service fee", res.transactions[2].counterparty)

        // Re-importing the same multi-Stmt XML produces identical hashes (deterministic dedup!)
        val reimport = BankImportEngine.parseCamt053(xml)
        assertEquals(res.transactions.map { it.dedupHash }, reimport.transactions.map { it.dedupHash })
    }

    @Test
    fun `CSV handles real Swedbank Debets-Kredits spelling, multiline quoted fields, archive code dedup, and skips Revolut REVERTED rows`() {
        val realSwedbankLv = """
            "Klienta konts";"Ieraksta tips";"Datums";"Saņēmējs/Maksātājs";"Informācija saņēmējam";"Summa";"Valūta";"Debets/Kredīts";"Arhīva kods"
            "LV87HABA0551012345678";"10";"01.04.2026";"";"Sākuma atlikums";"1 500,00";"EUR";"K";""
            "LV87HABA0551012345678";"20";"03.04.2026";"SIA Elektrum";"Rēķins Nr. 12345
            Periods: 01.03-31.03";"84,50";"EUR";"D";"ARC9001"
            "LV87HABA0551012345678";"20";"03.04.2026";"Rocket Bean";"POS pirkums";"4,20";"EUR";"D";"ARC9002"
            "LV87HABA0551012345678";"20";"03.04.2026";"Rocket Bean";"POS pirkums";"4,20";"EUR";"D";"ARC9003"
        """.trimIndent()

        val swedRes = BankImportEngine.parseCsv(realSwedbankLv)
        assertEquals(3, swedRes.transactions.size)
        assertEquals(1, swedRes.skippedRows)
        assertEquals(TransactionType.EXPENSE, swedRes.transactions[0].type)
        assertEquals(8_450L, swedRes.transactions[0].amountMinor)
        assertEquals(TransactionType.EXPENSE, swedRes.transactions[1].type)
        assertNotEquals(swedRes.transactions[1].dedupHash, swedRes.transactions[2].dedupHash)

        val revolutWithReverted = """
            Type,Product,Started Date,Completed Date,Description,Amount,Fee,Currency,State,Balance
            CARD_PAYMENT,Current,2026-04-14 09:15:00,,Wolt,-24.00,0.00,EUR,REVERTED,512.60
            CARD_PAYMENT,Current,2026-04-14 09:16:00,,Wolt,-24.00,0.00,EUR,DECLINED,512.60
            CARD_PAYMENT,Current,2026-04-14 09:17:00,2026-04-14 09:18:00,Wolt,-24.00,0.00,EUR,COMPLETED,488.60
        """.trimIndent()
        val revRes = BankImportEngine.parseCsv(revolutWithReverted)
        assertEquals(1, revRes.transactions.size)
        assertEquals(2, revRes.skippedRows)

        // Two genuinely identical same-day CSV entries without archive code stay distinct within a statement, yet deterministic across re-imports
        val dupCsv = """
            Date,Description,Amount,Currency
            2026-05-01,Caffeine,-3.50,EUR
            2026-05-01,Caffeine,-3.50,EUR
        """.trimIndent()
        val p1 = BankImportEngine.parseCsv(dupCsv)
        val p2 = BankImportEngine.parseCsv(dupCsv)
        assertEquals(2, p1.transactions.size)
        assertNotEquals(p1.transactions[0].dedupHash, p1.transactions[1].dedupHash)
        assertEquals(p1.transactions.map { it.dedupHash }, p2.transactions.map { it.dedupHash })
    }

    @Test
    fun `MT940 handles slash inside REMI value and SWIFT block trailer`() {
        val mt940 = """
            :25:LV87HABA0551012345678
            :60F:C260401EUR1500,00
            :61:2604050405D84,50NTRFNONREF//REF001
            :86:/NAME/SIA Elektrum/REMI/USTD//Invoice 2026/04/IBAN/LV48HABA0551000012345
            :62F:C260430EUR1415,50
            -}
        """.trimIndent()
        val res = BankImportEngine.parseMt940(mt940)
        assertEquals(1, res.transactions.size)
        assertEquals("Invoice 2026/04", res.transactions[0].reference)
        assertEquals("LV48HABA0551000012345", res.transactions[0].counterpartyIban)
    }

    @Test
    fun `EPC SEPA QR validates Latvian MOD-97 IBAN and supports optional blank amount`() {
        val qrNoAmount = """
            BCD
            002
            1
            SCT
            HABALV22
            Elektrum Latvija AS
            LV48HABA0551000012345
            
            
            
            Variable utility invoice
        """.trimIndent()
        val parsed = BankImportEngine.parseEpcSepaQr(qrNoAmount)
        assertNotNull(parsed)
        assertTrue(parsed!!.ibanChecksumValid)
        assertNull(parsed.amountMinor)
        assertEquals("Variable utility invoice", parsed.bestReference)
    }

    @Test
    fun `NotificationDraftParser parses thousands separators, NBSP, PLN zl, multiline balance bigText, domain merchants, merchant-before-amount, and Citadele app`() {
        val ts = 1_776_254_400_000L
        val usdComma = NotificationDraftParser.parse("com.transferwise.android", "Wise", "You received 1,250.00 USD from Acme Corp", timestampMs = ts, zoneId = ZoneOffset.UTC)
        assertNotNull(usdComma)
        assertEquals(125_000L, usdComma!!.amountMinor)
        assertEquals(TransactionType.INCOME, usdComma.type)

        val eurDot = NotificationDraftParser.parse("com.revolut.revolut", "Revolut", "You paid €1.250,50 at IKEA", timestampMs = ts, zoneId = ZoneOffset.UTC)
        assertNotNull(eurDot)
        assertEquals(125_050L, eurDot!!.amountMinor)
        assertEquals("IKEA", eurDot.merchant)

        val lvNbsp = NotificationDraftParser.parse("lv.swedbank.mobile", "Swedbank", "Ienākošais maksājums: +1\u00A0250,00 EUR no SIA Baltic", timestampMs = ts, zoneId = ZoneOffset.UTC)
        assertNotNull(lvNbsp)
        assertEquals(125_000L, lvNbsp!!.amountMinor)
        assertEquals(TransactionType.INCOME, lvNbsp.type)

        val pln = NotificationDraftParser.parse("com.revolut.revolut", "Revolut", "Spent 150,00 zł at Biedronka", timestampMs = ts, zoneId = ZoneOffset.UTC)
        assertNotNull(pln)
        assertEquals(15_000L, pln!!.amountMinor)
        assertEquals("PLN", pln.currency)
        assertEquals("Biedronka", pln.merchant)

        val multilineBalance = NotificationDraftParser.parse(
            packageName = "lv.swedbank.mobile",
            title = "Swedbank",
            text = "",
            bigText = "Maksājums ar karti: -14.85 EUR, RIMI MINI\nPieejamais atlikums:\n1240.15 EUR",
            timestampMs = ts,
            zoneId = ZoneOffset.UTC
        )
        assertNotNull(multilineBalance)
        assertEquals(1_485L, multilineBalance!!.amountMinor)

        val domain = NotificationDraftParser.parse("com.revolut.revolut", "Revolut", "Spent €9.99 at Apple.com/bill", timestampMs = ts, zoneId = ZoneOffset.UTC)
        assertNotNull(domain)
        assertEquals("Apple.com/bill", domain!!.merchant)
        assertEquals("subscriptions", domain.suggestedCategoryId)

        val beforeAmt = NotificationDraftParser.parse("com.revolut.revolut", "Revolut", "Netflix charged you €11.99", timestampMs = ts, zoneId = ZoneOffset.UTC)
        assertNotNull(beforeAmt)
        assertEquals("Netflix", beforeAmt!!.merchant)

        val citadele = NotificationDraftParser.parse("lv.citadele.app", "Citadele", "Maksājums ar karti 15,20 EUR Rimi Mini", timestampMs = ts, zoneId = ZoneOffset.UTC)
        assertNotNull(citadele)
        assertEquals(1_520L, citadele!!.amountMinor)

        // Approve-payment prompt rejected cleanly
        assertNull(NotificationDraftParser.parse("com.revolut.revolut", "Revolut", "Tap to approve payment of €89.00 at Amazon.de", timestampMs = ts))
    }

    @Test
    fun `TaxAndFireEngine matches same-day BUY before SELL and tracks unmatched sell quantity`() {
        val events = listOf(
            InvestmentEventEntity(1, 1L, "2026-05-10", 1000L, InvestmentEventType.SELL, "VWCE", 10_000_000L, 120_000L, 0L, "EUR", false),
            InvestmentEventEntity(2, 1L, "2026-05-10", 1000L, InvestmentEventType.BUY, "VWCE", 10_000_000L, 100_000L, 0L, "EUR", false)
        )
        val report = TaxAndFireEngine.evaluateCapitalGains(events, CapitalGainsModel.FIFO, taxRateBps = 2550)
        assertEquals(20_000L, report.netRealizedGainMinor)
        assertEquals(0L, report.lotMatches[0].unmatchedQtyMicros)

        // Selling more shares than owned records unmatchedQtyMicros explicitly
        val oversell = TaxAndFireEngine.evaluateCapitalGains(
            listOf(InvestmentEventEntity(1, 1L, "2026-05-10", 1000L, InvestmentEventType.SELL, "AAPL", 5_000_000L, 100_000L, 0L, "EUR", false)),
            CapitalGainsModel.FIFO
        )
        assertEquals(5_000_000L, oversell.lotMatches[0].unmatchedQtyMicros)
    }

    @Test
    fun `LedgerVaultCrypto rejects orphan transactions when accounts array is empty and neutralizes spaced CSV formulas`() {
        val json = """
            {
              "format": "ledgerlog_backup",
              "version": 1,
              "accounts": [],
              "categories": [],
              "transactions": [
                {"accountId": 99, "categoryId": "groceries", "type": "EXPENSE", "amountMinor": 500, "currency": "EUR", "dateIso": "2026-05-01"}
              ]
            }
        """.trimIndent()
        val snap = LedgerVaultCrypto.parseBackupJson(json)
        assertNotNull(snap)
        assertEquals(0, snap!!.transactions.size)

        val acc = AccountEntity(1L, "Checking", AccountType.CHECKING, "EUR", 100_000L)
        val spacedEvil = TransactionEntity(1L, 1L, null, null, "other_expense", TransactionType.EXPENSE, 100L, "EUR", "2026-05-01", 1L, "  =SUM(A1:A9)")
        val csv = LedgerVaultCrypto.exportTransactionsCsv(listOf(spacedEvil), mapOf(1L to acc), emptyMap())
        assertTrue(csv.content.contains("\"'  =SUM"))
    }

    @Test
    fun `DemoDatasetGenerator produces valid MOD-97 IBANs and clean Spotify cadence across all calendar days`() {
        for (day in listOf(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 9), LocalDate.of(2026, 6, 10), LocalDate.of(2026, 6, 28))) {
            val demo = DemoDatasetGenerator.generate(day)
            for (acc in demo.accounts.filter { it.iban.isNotBlank() }) {
                assertTrue("Demo IBAN ${acc.iban} for ${acc.name} must pass ISO 13616 MOD-97", BankImportEngine.isValidIban(acc.iban))
            }
            val subs = SubscriptionBloodhoundEngine.analyze(demo.transactions, demo.recurringBills, demo.fxRates, "EUR", day)
            assertTrue("Spotify creep must be detected on $day", subs.priceCreepAlerts.any { it.displayName.contains("Spotify", ignoreCase = true) })
        }
    }

    @Test
    fun `SubscriptionBloodhound detects post-promo over 100pct price hike after stable baseline`() {
        val today = LocalDate.of(2026, 5, 20)
        val txs = listOf(
            TransactionEntity(1, 1L, null, null, "subscriptions", TransactionType.EXPENSE, 499L, "EUR", "2026-02-05", 1L, "StreamPlus"),
            TransactionEntity(2, 1L, null, null, "subscriptions", TransactionType.EXPENSE, 499L, "EUR", "2026-03-05", 2L, "StreamPlus"),
            TransactionEntity(3, 1L, null, null, "subscriptions", TransactionType.EXPENSE, 499L, "EUR", "2026-04-05", 3L, "StreamPlus"),
            TransactionEntity(4, 1L, null, null, "subscriptions", TransactionType.EXPENSE, 1_099L, "EUR", "2026-05-05", 4L, "StreamPlus")
        )
        val report = SubscriptionBloodhoundEngine.analyze(txs, baseCurrency = "EUR", today = today)
        assertEquals(1, report.priceCreepAlerts.size)
        assertFalse(report.subscriptions.isEmpty())
    }
}
