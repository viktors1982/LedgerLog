package com.ledgerlog.finance.domain

import com.ledgerlog.finance.data.local.TransactionEntity
import com.ledgerlog.finance.data.model.SubscriptionCadence
import com.ledgerlog.finance.data.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SubscriptionBloodhoundEngineTest {

    @Test
    fun `detects monthly, quarterly, annual subscriptions, price creep, and projects 30-day obligations`() {
        val today = LocalDate.of(2026, 5, 20)
        val txs = listOf(
            // Spotify monthly with +25% price creep on latest charge (€7.99 -> €9.99)
            tx(1, "2026-02-05", 799L, "Spotify Premium *A11"),
            tx(2, "2026-03-05", 799L, "Spotify Premium *B22"),
            tx(3, "2026-04-05", 799L, "Spotify Premium *C33"),
            tx(4, "2026-05-05", 999L, "Spotify Premium *D44"),

            // Quarterly cloud backup (€30.00 every ~90 days; last Feb 25 -> next May 25 = 5 days from today!)
            tx(5, "2025-11-26", 3_000L, "Proton Backup"),
            tx(6, "2026-02-25", 3_000L, "Proton Backup"),

            // Annual domain renewal (€15.00 every 365 days; last May 30, 2025 -> next May 30, 2026 = 10 days!)
            tx(7, "2024-05-30", 1_500L, "Cloudflare Domain"),
            tx(8, "2025-05-30", 1_500L, "Cloudflare Domain"),

            // Irregular grocery spend (wildly different amounts & intervals -> MUST NOT be detected)
            tx(9, "2026-03-02", 1_420L, "Rimi Hyper"),
            tx(10, "2026-03-10", 8_940L, "Rimi Hyper"),
            tx(11, "2026-04-01", 2_110L, "Rimi Hyper"),
            tx(12, "2026-04-28", 11_450L, "Rimi Hyper")
        )

        val report = SubscriptionBloodhoundEngine.analyze(
            transactions = txs,
            baseCurrency = "EUR",
            today = today
        )

        assertEquals(3, report.subscriptions.size)
        assertFalse(report.subscriptions.any { it.displayName.contains("Rimi", ignoreCase = true) })

        val spotify = report.subscriptions.first { it.displayName.contains("Spotify") }
        assertEquals(SubscriptionCadence.MONTHLY, spotify.cadence)
        assertTrue(spotify.priceCreepDetected)
        assertEquals(200L, spotify.priceCreepDeltaBaseMinor)
        assertEquals(25.03, spotify.priceCreepPct, 0.1)
        assertEquals(999L * 12L, spotify.annualizedBaseMinor)

        val proton = report.subscriptions.first { it.displayName.contains("Proton") }
        assertEquals(SubscriptionCadence.QUARTERLY, proton.cadence)
        assertFalse(proton.priceCreepDetected)
        assertEquals(3_000L * 4L, proton.annualizedBaseMinor)

        val cf = report.subscriptions.first { it.displayName.contains("Cloudflare") }
        assertEquals(SubscriptionCadence.ANNUAL, cf.cadence)
        assertEquals(1_500L, cf.annualizedBaseMinor)

        // Exact integer annualized burn = 11988 + 12000 + 1500 = 25488 cents (€254.88)
        assertEquals(25_488L, report.annualizedBurnBaseMinor)

        // All 3 fall within upcoming 30 days (May 25, May 30, Jun 05)
        assertEquals(3, report.upcoming30Days.size)
        assertEquals(999L + 3_000L + 1_500L, report.upcoming30DayTotalBaseMinor)
    }

    private fun tx(id: Long, dateIso: String, amountMinor: Long, merchant: String) = TransactionEntity(
        id = id,
        accountId = 1L,
        categoryId = "subscriptions",
        type = TransactionType.EXPENSE,
        amountMinor = amountMinor,
        currency = "EUR",
        dateIso = dateIso,
        timestampMs = id * 1000L,
        merchant = merchant
    )
}
