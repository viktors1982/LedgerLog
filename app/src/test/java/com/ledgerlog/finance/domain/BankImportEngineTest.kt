package com.ledgerlog.finance.domain

import com.ledgerlog.finance.data.model.TransactionSource
import com.ledgerlog.finance.data.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BankImportEngineTest {

    @Test
    fun `parses ISO 20022 CAMT053 XML with namespaces, DBIT and CRDT, IBAN, and ignores DOCTYPE XXE`() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <!DOCTYPE foo [ <!ENTITY xxe SYSTEM "file:///etc/passwd"> ]>
            <ns:Document xmlns:ns="urn:iso:std:iso:20022:tech:xsd:camt.053.001.02">
              <ns:BkToCstmrStmt>
                <ns:Stmt>
                  <ns:Acct><ns:Id><ns:IBAN>LV80HABA0551012345678</ns:IBAN></ns:Id></ns:Acct>
                  <ns:Ntry>
                    <ns:Amt Ccy="EUR">45.90</ns:Amt>
                    <ns:CdtDbtInd>DBIT</ns:CdtDbtInd>
                    <ns:BookgDt><ns:Dt>2026-04-12</ns:Dt></ns:BookgDt>
                    <ns:NtryDtls>
                      <ns:TxDtls>
                        <ns:RltdPties>
                          <ns:Cdtr><ns:Nm>Rimi Latvia &amp; Co</ns:Nm></ns:Cdtr>
                          <ns:CdtrAcct><ns:Id><ns:IBAN>LV97HABA0012345678901</ns:IBAN></ns:Id></ns:CdtrAcct>
                        </ns:RltdPties>
                        <ns:RmtInf><ns:Ustrd>POS Card Payment #1234</ns:Ustrd></ns:RmtInf>
                      </ns:TxDtls>
                    </ns:NtryDtls>
                  </ns:Ntry>
                  <ns:Ntry>
                    <ns:Amt Ccy="EUR">3150.00</ns:Amt>
                    <ns:CdtDbtInd>CRDT</ns:CdtDbtInd>
                    <ns:BookgDt><ns:DtTm>2026-04-01T08:00:00Z</ns:DtTm></ns:BookgDt>
                    <ns:NtryDtls>
                      <ns:TxDtls>
                        <ns:RltdPties>
                          <ns:Dbtr><ns:Nm>SIA Baltic Software</ns:Nm></ns:Dbtr>
                        </ns:RltdPties>
                        <ns:RmtInf><ns:Ustrd>Darba alga aprīlis</ns:Ustrd></ns:RmtInf>
                      </ns:TxDtls>
                    </ns:NtryDtls>
                  </ns:Ntry>
                </ns:Stmt>
              </ns:BkToCstmrStmt>
            </ns:Document>
        """.trimIndent()

        val result = BankImportEngine.parseAuto(xml, "swedbank.xml")
        assertEquals(StatementFormat.CAMT053_XML, result.format)
        assertEquals("LV80HABA0551012345678", result.statementIban)
        assertEquals(2, result.transactions.size)

        val dbit = result.transactions[0]
        assertEquals(TransactionType.EXPENSE, dbit.type)
        assertEquals(4_590L, dbit.amountMinor)
        assertEquals("EUR", dbit.currency)
        assertEquals("2026-04-12", dbit.dateIso)
        assertEquals("Rimi Latvia & Co", dbit.counterparty)
        assertEquals("LV97HABA0012345678901", dbit.counterpartyIban)
        assertEquals("groceries", dbit.suggestedCategoryId)
        assertEquals(TransactionSource.IMPORT_CAMT053, dbit.source)

        val crdt = result.transactions[1]
        assertEquals(TransactionType.INCOME, crdt.type)
        assertEquals(315_000L, crdt.amountMinor)
        assertEquals("2026-04-01", crdt.dateIso)
        assertEquals("SIA Baltic Software", crdt.counterparty)
        assertEquals("salary", crdt.suggestedCategoryId)
    }

    @Test
    fun `parses SWIFT MT940 blocks with multi-line 86 subfields`() {
        val mt940 = """
            :20:STMT202604
            :25:LV80HABA0551012345678
            :60F:C260401EUR1500,00
            :61:2604050405D84,50NTRFNONREF//REF001
            :86:166?20Electricity April?31LV44UNLA0050011111111?32Elektrum Latvija
            :61:2604100410C250,00NTRFNONREF//REF002
            :86:/NAME/Anna Ozola/REMI/Invoice 42/IBAN/LV12PARX0001234567890
            :62F:C260430EUR1665,50
            -
        """.trimIndent()

        val res = BankImportEngine.parseAuto(mt940, "statement.sta")
        assertEquals(StatementFormat.MT940_SWIFT, res.format)
        assertEquals("LV80HABA0551012345678", res.statementIban)
        assertEquals(2, res.transactions.size)

        assertEquals(TransactionType.EXPENSE, res.transactions[0].type)
        assertEquals(8_450L, res.transactions[0].amountMinor)
        assertEquals("2026-04-05", res.transactions[0].dateIso)
        assertEquals("Elektrum Latvija", res.transactions[0].counterparty)
        assertEquals("utilities", res.transactions[0].suggestedCategoryId)

        assertEquals(TransactionType.INCOME, res.transactions[1].type)
        assertEquals(25_000L, res.transactions[1].amountMinor)
        assertEquals("Anna Ozola", res.transactions[1].counterparty)
        assertEquals("LV12PARX0001234567890", res.transactions[1].counterpartyIban)
    }

    @Test
    fun `parses OFX SGML and XML statement blocks accurately`() {
        val ofx = """
            OFXHEADER:100
            DATA:OFXSGML
            <OFX>
              <BANKMSGSRSV1>
                <STMTRS>
                  <CURDEF>EUR
                  <BANKACCTFROM><ACCTID>LV80HABA0551012345678</BANKACCTFROM>
                  <BANKTRANLIST>
                    <STMTTRN>
                      <TRNTYPE>POS
                      <DTPOSTED>20260418120000[+3:EEST]
                      <TRNAMT>-19.99
                      <FITID>TX991
                      <NAME>Spotify AB
                      <MEMO>Monthly plan
                    </STMTTRN>
                    <STMTTRN>
                      <TRNTYPE>CREDIT</TRNTYPE>
                      <DTPOSTED>20260419</DTPOSTED>
                      <TRNAMT>120.50</TRNAMT>
                      <FITID>TX992</FITID>
                      <NAME>Dividend Payout</NAME>
                    </STMTTRN>
                  </BANKTRANLIST>
                </STMTRS>
              </BANKMSGSRSV1>
            </OFX>
        """.trimIndent()

        val res = BankImportEngine.parseAuto(ofx, "export.ofx")
        assertEquals(StatementFormat.OFX_QFX, res.format)
        assertEquals(2, res.transactions.size)
        assertEquals(1_999L, res.transactions[0].amountMinor)
        assertEquals(TransactionType.EXPENSE, res.transactions[0].type)
        assertEquals("2026-04-18", res.transactions[0].dateIso)
        assertEquals("subscriptions", res.transactions[0].suggestedCategoryId)
        assertEquals(12_050L, res.transactions[1].amountMinor)
        assertEquals(TransactionType.INCOME, res.transactions[1].type)
    }

    @Test
    fun `parses Baltic Swedbank semicolon CSV with European decimal commas and skips summary rows`() {
        val swedbankCsv = """
            "Datums";"Saņēmējs/Maksātājs";"Maksājuma mērķis";"Summa";"Valūta";"D/K";"Arhīva kods"
            "01.04.2026";"";"Sākuma atlikums";"1 500,00";"EUR";"K";""
            "03.04.2026";"MAXIMA LATVIJA, SIA";"Pirkums ar karti";"42,75";"EUR";"D";"ARC1001"
            "05.04.2026";"SIA BALTIC TECH";"Darba alga";"2 850,00";"EUR";"K";"ARC1002"
            "30.04.2026";"";"Beigu atlikums";"4 307,25";"EUR";"K";""
        """.trimIndent()

        val res = BankImportEngine.parseCsv(swedbankCsv)
        assertEquals(2, res.transactions.size)
        assertEquals(2, res.skippedRows) // opening & closing balance skipped
        assertEquals(TransactionType.EXPENSE, res.transactions[0].type)
        assertEquals(4_275L, res.transactions[0].amountMinor)
        assertEquals("2026-04-03", res.transactions[0].dateIso)
        assertEquals("groceries", res.transactions[0].suggestedCategoryId)

        assertEquals(TransactionType.INCOME, res.transactions[1].type)
        assertEquals(285_000L, res.transactions[1].amountMinor)
        assertEquals("salary", res.transactions[1].suggestedCategoryId)
    }

    @Test
    fun `parses Revolut comma CSV with quoted fields and verifies deterministic SHA-256 deduplication`() {
        val revolutCsv = """
            Type,Product,Started Date,Completed Date,Description,Amount,Fee,Currency,State,Balance
            CARD_PAYMENT,Current,2026-04-14 09:15:00,2026-04-15 08:00:00,"Rocket Bean, Riga",-7.40,0.00,EUR,COMPLETED,512.60
            TOPUP,Current,2026-04-15 10:00:00,2026-04-15 10:00:00,Swedbank Topup,200.00,0.00,EUR,COMPLETED,712.60
        """.trimIndent()

        val firstImport = BankImportEngine.parseCsv(revolutCsv)
        val secondImport = BankImportEngine.parseCsv(revolutCsv)
        assertEquals(2, firstImport.transactions.size)
        assertEquals(740L, firstImport.transactions[0].amountMinor)
        assertEquals("Rocket Bean, Riga", firstImport.transactions[0].counterparty)
        assertEquals("dining", firstImport.transactions[0].suggestedCategoryId)

        // Exact deterministic SHA-256 deduplication across overlapping re-imports
        assertEquals(64, firstImport.transactions[0].dedupHash.length)
        assertEquals(firstImport.transactions[0].dedupHash, secondImport.transactions[0].dedupHash)
        assertNotEquals(firstImport.transactions[0].dedupHash, firstImport.transactions[1].dedupHash)

        // Punctuation/case normalization produces identical hash
        val h1 = BankImportEngine.computeDedupHash("2026-04-14", TransactionType.EXPENSE, 740L, "EUR", "Rocket Bean, Riga", "POS #1")
        val h2 = BankImportEngine.computeDedupHash("2026-04-14", TransactionType.EXPENSE, 740L, "eur", "  rocket   bean riga ", "pos 1")
        assertEquals(h1, h2)
    }

    @Test
    fun `decodes EPC SEPA QR payload and validates ISO 13616 MOD-97 IBAN checksum`() {
        // Real MOD-97 valid German IBAN DE89370400440532013000
        val validQr = """
            BCD
            002
            1
            SCT
            COBADEFFXXX
            Elektrum Latvija AS
            DE89370400440532013000
            EUR64.50


            Electricity invoice 2026-04
        """.trimIndent()

        val sepa = BankImportEngine.parseEpcSepaQr(validQr)
        assertNotNull(sepa)
        assertEquals("002", sepa!!.version)
        assertEquals("COBADEFFXXX", sepa.bic)
        assertEquals("Elektrum Latvija AS", sepa.recipientName)
        assertEquals("DE89370400440532013000", sepa.iban)
        assertTrue(sepa.ibanChecksumValid)
        assertEquals(6_450L, sepa.amountMinor)
        assertEquals("EUR", sepa.currency)
        assertEquals("Electricity invoice 2026-04", sepa.bestReference)

        // Tampered check digit fails MOD-97 cleanly
        assertFalse(BankImportEngine.isValidIban("DE88370400440532013000"))
        // Invalid header rejected
        assertNull(BankImportEngine.parseEpcSepaQr("NOT_A_SEPA_QR"))
    }
}
