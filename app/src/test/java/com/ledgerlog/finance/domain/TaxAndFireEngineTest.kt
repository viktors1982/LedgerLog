package com.ledgerlog.finance.domain

import com.ledgerlog.finance.data.local.InvestmentEventEntity
import com.ledgerlog.finance.data.model.CapitalGainsModel
import com.ledgerlog.finance.data.model.InvestmentEventType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaxAndFireEngineTest {

    @Test
    fun `FIFO and LIFO produce exact proportional cost basis and distinct realized gains`() {
        val events = listOf(
            // Lot 1: Buy 10 shares VWCE for €1,000 (€100/share), €2 fee -> total basis €1,002
            InvestmentEventEntity(1, 1L, "2025-01-10", 1000L, InvestmentEventType.BUY, "VWCE", 10_000_000L, 100_000L, 200L, "EUR", false),
            // Lot 2: Buy 10 shares VWCE for €1,400 (€140/share), €0 fee -> total basis €1,400
            InvestmentEventEntity(2, 1L, "2025-06-10", 2000L, InvestmentEventType.BUY, "VWCE", 10_000_000L, 140_000L, 0L, "EUR", false),
            // Sell 5 shares for €750 (€150/share), €1 fee
            InvestmentEventEntity(3, 1L, "2026-03-10", 3000L, InvestmentEventType.SELL, "VWCE", 5_000_000L, 75_000L, 100L, "EUR", false)
        )

        val fifo = TaxAndFireEngine.evaluateCapitalGains(events, CapitalGainsModel.FIFO, taxRateBps = 2550)
        // FIFO matches half of Lot 1: basis = €501.00; proceeds €750 - €1 fee - €501 basis = €248.00 (24_800 cents)
        assertEquals(24_800L, fifo.netRealizedGainMinor)
        // 25.5% of 24_800 = 6_324 cents (€63.24)
        assertEquals(6_324L, fifo.estimatedTaxMinor)

        val lifo = TaxAndFireEngine.evaluateCapitalGains(events, CapitalGainsModel.LIFO, taxRateBps = 2550)
        // LIFO matches half of Lot 2: basis = €700.00; proceeds €750 - €1 fee - €700 basis = €49.00 (4_900 cents)
        assertEquals(4_900L, lifo.netRealizedGainMinor)
        // 25.5% of 4_900 = 1_249.5 -> half-up 1_250 cents (€12.50)
        assertEquals(1_250L, lifo.estimatedTaxMinor)
    }

    @Test
    fun `Latvian Ieguldijumu konts defers tax on internal sells until cumulative withdrawals exceed contributions`() {
        val baseEvents = listOf(
            InvestmentEventEntity(1, 1L, "2025-01-01", 1000L, InvestmentEventType.CONTRIBUTION, "CASH", 0L, 1_000_000L, 0L, "EUR", true), // €10,000 in
            InvestmentEventEntity(2, 1L, "2025-01-02", 2000L, InvestmentEventType.BUY, "VWCE", 100_000_000L, 1_000_000L, 0L, "EUR", true),
            // Internal profitable sale (+€3,000 gain)
            InvestmentEventEntity(3, 1L, "2026-01-15", 3000L, InvestmentEventType.SELL, "VWCE", 100_000_000L, 1_300_000L, 0L, "EUR", true),
            // Withdraw €8,000 (<= €10,000 contributed -> €0 tax, €2,000 headroom left!)
            InvestmentEventEntity(4, 1L, "2026-02-01", 4000L, InvestmentEventType.WITHDRAWAL, "CASH", 0L, 800_000L, 0L, "EUR", true)
        )

        val underLimit = TaxAndFireEngine.evaluateCapitalGains(baseEvents, CapitalGainsModel.LV_INVESTMENT_ACCOUNT, taxRateBps = 2550)
        assertEquals(1_000_000L, underLimit.cumulativeContributionsMinor)
        assertEquals(800_000L, underLimit.cumulativeWithdrawalsMinor)
        assertEquals(200_000L, underLimit.taxFreeWithdrawalHeadroomMinor)
        assertEquals(0L, underLimit.taxableBaseMinor)
        assertEquals(0L, underLimit.estimatedTaxMinor)
        // Compared to FIFO (€3,000 * 25.5% = €765.00), deferral savings == €765.00
        assertEquals(76_500L, underLimit.deferralSavingsVsFifoMinor)

        // Now withdraw another €4,000 -> total withdrawals €12,000 > €10,000 -> taxable base = €2,000 -> tax = €510.00!
        val overLimit = TaxAndFireEngine.evaluateCapitalGains(
            baseEvents + InvestmentEventEntity(5, 1L, "2026-03-01", 5000L, InvestmentEventType.WITHDRAWAL, "CASH", 0L, 400_000L, 0L, "EUR", true),
            CapitalGainsModel.LV_INVESTMENT_ACCOUNT,
            taxRateBps = 2550
        )
        assertEquals(0L, overLimit.taxFreeWithdrawalHeadroomMinor)
        assertEquals(200_000L, overLimit.taxableBaseMinor)
        assertEquals(51_000L, overLimit.estimatedTaxMinor)
    }

    @Test
    fun `seeded 10000-run Monte Carlo FIRE simulator is deterministic with monotonic percentile bands`() {
        val params = FireSimulationParams(
            initialPortfolioMinor = 5_000_000L,   // €50,000
            monthlyContributionMinor = 150_000L,  // €1,500/mo
            targetAnnualSpendMinor = 2_400_000L,  // €24,000/yr -> FI Number = €600,000 at 4% SWR
            expectedAnnualReturnPct = 7.5,
            annualVolatilityPct = 15.0,
            annualInflationPct = 2.5,
            safeWithdrawalRatePct = 4.0,
            horizonYears = 30,
            runs = 10_000,
            seed = 42_000L
        )

        val runA = TaxAndFireEngine.runMonteCarloFire(params)
        val runB = TaxAndFireEngine.runMonteCarloFire(params)

        // 100% deterministic for identical seed
        assertEquals(runA.successProbabilityPct, runB.successProbabilityPct, 0.0)
        assertEquals(runA.terminalP50Minor, runB.terminalP50Minor)
        assertEquals(runA.medianYearsToFi, runB.medianYearsToFi)

        // Exact FI Number = €24,000 / 0.04 = €600,000 (60_000_000 cents)
        assertEquals(60_000_000L, runA.fiNumberMinor)
        assertTrue("Coast-FIRE must be strictly below FI Number under positive real return", runA.coastFireNumberMinor in 1L until runA.fiNumberMinor)
        assertEquals(31, runA.yearlyBands.size) // Year 0..30
        assertNotNull(runA.medianYearsToFi)
        assertTrue("Expected realistic success probability in (50%, 100%]", runA.successProbabilityPct > 50.0 && runA.successProbabilityPct <= 100.0)

        for (band in runA.yearlyBands) {
            assertTrue("P10 <= P25 at year ${band.year}", band.p10Minor <= band.p25Minor)
            assertTrue("P25 <= P50 at year ${band.year}", band.p25Minor <= band.p50Minor)
            assertTrue("P50 <= P75 at year ${band.year}", band.p50Minor <= band.p75Minor)
            assertTrue("P75 <= P90 at year ${band.year}", band.p75Minor <= band.p90Minor)
        }
    }

    @Test
    fun `Monte Carlo FIRE handles zero-portfolio zero-contribution boundary without NaN`() {
        val zero = TaxAndFireEngine.runMonteCarloFire(
            FireSimulationParams(
                initialPortfolioMinor = 0L,
                monthlyContributionMinor = 0L,
                targetAnnualSpendMinor = 2_400_000L,
                runs = 1_000,
                seed = 7L
            )
        )
        assertEquals(0.0, zero.successProbabilityPct, 0.001)
        assertNull(zero.medianYearsToFi)
        assertEquals(0L, zero.terminalP50Minor)
    }
}
