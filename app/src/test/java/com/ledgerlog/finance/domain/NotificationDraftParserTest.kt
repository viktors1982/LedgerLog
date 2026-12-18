package com.ledgerlog.finance.domain

import com.ledgerlog.finance.data.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneOffset

class NotificationDraftParserTest {

    private val ts = 1_776_254_400_000L // 2026-04-15T12:00:00Z

    @Test
    fun `parses Swedbank LV card expense and ignores trailing available balance`() {
        val draft = NotificationDraftParser.parse(
            packageName = "lv.swedbank.mobile",
            title = "Swedbank",
            text = "Maksājums ar karti: -14.85 EUR, RIMI HYPERMARKET, RIGA. Pieejamais atlikums: 1240.15 EUR",
            timestampMs = ts,
            zoneId = ZoneOffset.UTC
        )
        assertNotNull(draft)
        assertEquals(TransactionType.EXPENSE, draft!!.type)
        assertEquals(1_485L, draft.amountMinor)
        assertEquals("EUR", draft.currency)
        assertEquals("RIMI HYPERMARKET, RIGA", draft.merchant)
        assertEquals("groceries", draft.suggestedCategoryId)
    }

    @Test
    fun `parses Swedbank LV incoming salary and SEB LV European decimal comma`() {
        val income = NotificationDraftParser.parse(
            packageName = "com.swedbank.mobile",
            title = "Swedbank",
            text = "Ienākošais maksājums: +2450.00 EUR no SIA BALTIC TECH. Alga",
            timestampMs = ts,
            zoneId = ZoneOffset.UTC
        )
        assertNotNull(income)
        assertEquals(TransactionType.INCOME, income!!.type)
        assertEquals(245_000L, income.amountMinor)
        assertEquals("SIA BALTIC TECH", income.merchant)
        assertEquals("salary", income.suggestedCategoryId)

        val seb = NotificationDraftParser.parse(
            packageName = "lv.seb.android.bank",
            title = "SEB",
            text = "Darījums ar karti 23,90 EUR MAXIMA XX Rīga",
            timestampMs = ts,
            zoneId = ZoneOffset.UTC
        )
        assertNotNull(seb)
        assertEquals(TransactionType.EXPENSE, seb!!.type)
        assertEquals(2_390L, seb.amountMinor)
        assertEquals("MAXIMA XX Rīga", seb.merchant)
        assertEquals("groceries", seb.suggestedCategoryId)
    }

    @Test
    fun `parses Revolut EN, Wise USD, and Google Wallet notifications accurately`() {
        val revolut = NotificationDraftParser.parse(
            packageName = "com.revolut.revolut",
            title = "Revolut",
            text = "Spent €12.50 at Spotify",
            timestampMs = ts,
            zoneId = ZoneOffset.UTC
        )
        assertNotNull(revolut)
        assertEquals(TransactionType.EXPENSE, revolut!!.type)
        assertEquals(1_250L, revolut.amountMinor)
        assertEquals("EUR", revolut.currency)
        assertEquals("Spotify", revolut.merchant)
        assertEquals("subscriptions", revolut.suggestedCategoryId)

        val wiseIncome = NotificationDraftParser.parse(
            packageName = "com.transferwise.android",
            title = "Wise",
            text = "You received 500.00 USD from Acme Corp",
            timestampMs = ts,
            zoneId = ZoneOffset.UTC
        )
        assertNotNull(wiseIncome)
        assertEquals(TransactionType.INCOME, wiseIncome!!.type)
        assertEquals(50_000L, wiseIncome.amountMinor)
        assertEquals("USD", wiseIncome.currency)
        assertEquals("Acme Corp", wiseIncome.merchant)

        val gWallet = NotificationDraftParser.parse(
            packageName = "com.google.android.apps.walletnfcrel",
            title = "Circle K Riga",
            text = "19,45 € ar Mastercard •••• 1234",
            timestampMs = ts,
            zoneId = ZoneOffset.UTC
        )
        assertNotNull(gWallet)
        assertEquals(TransactionType.EXPENSE, gWallet!!.type)
        assertEquals(1_945L, gWallet.amountMinor)
        assertEquals("EUR", gWallet.currency)
        assertEquals("Circle K Riga", gWallet.merchant)
        assertEquals("transport", gWallet.suggestedCategoryId)
    }

    @Test
    fun `strictly rejects OTP codes, Smart-ID prompts, balance-only alerts, declined payments, and unknown apps`() {
        // OTP / 3DS EN
        assertNull(
            NotificationDraftParser.parse(
                "com.swedbank.mobile",
                "Swedbank",
                "Your 3D Secure verification code is 482910 for 45.00 EUR payment",
                timestampMs = ts
            )
        )
        // Smart-ID / LV auth code
        assertNull(
            NotificationDraftParser.parse(
                "lv.swedbank.mobile",
                "Swedbank",
                "Apstiprinājuma kods: 7391. Smart-ID autorizācija",
                timestampMs = ts
            )
        )
        // Balance-only alert (LV & EN)
        assertNull(
            NotificationDraftParser.parse(
                "lv.seb.android.bank",
                "SEB",
                "Jūsu konta atlikums ir 1240.15 EUR",
                timestampMs = ts
            )
        )
        assertNull(
            NotificationDraftParser.parse(
                "com.revolut.revolut",
                "Revolut",
                "Available balance: €980.00",
                timestampMs = ts
            )
        )
        // Declined card payment
        assertNull(
            NotificationDraftParser.parse(
                "com.revolut.revolut",
                "Revolut",
                "Card payment of €34.00 at Wolt was declined (insufficient funds)",
                timestampMs = ts
            )
        )
        // Non-allowlisted messaging app
        assertNull(
            NotificationDraftParser.parse(
                "com.whatsapp",
                "John",
                "Spent €12.50 at Spotify",
                timestampMs = ts
            )
        )
    }

    @Test
    fun `generates deterministic dedupKey preventing duplicate drafts on re-posted notifications`() {
        val d1 = NotificationDraftParser.parse("com.revolut.revolut", "Revolut", "Spent €9.99 at Netflix", timestampMs = ts, zoneId = ZoneOffset.UTC)
        val d2 = NotificationDraftParser.parse("com.revolut.revolut", "Revolut", "Spent €9.99 at Netflix", timestampMs = ts + 5_000L, zoneId = ZoneOffset.UTC)
        assertNotNull(d1)
        assertNotNull(d2)
        assertEquals(d1!!.dedupKey, d2!!.dedupKey)
    }
}
