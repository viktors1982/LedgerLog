package com.ledgerlog.finance.domain

import com.ledgerlog.finance.data.local.FxRateEntity
import com.ledgerlog.finance.data.local.InvestmentEventEntity
import com.ledgerlog.finance.data.model.CapitalGainsModel
import com.ledgerlog.finance.data.model.InvestmentEventType
import java.math.BigInteger
import java.util.Arrays
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sqrt

// -----------------------------------------------------------------------------
// Part 1: Capital Gains Tax Estimator (FIFO / LIFO + Latvian Ieguldijumu konts)
// -----------------------------------------------------------------------------

data class RealizedLotMatch(
    val dateIso: String,
    val ticker: String,
    val quantityMicros: Long,
    val proceedsBaseMinor: Long,
    val costBasisBaseMinor: Long,
    val sellFeeBaseMinor: Long,
    val realizedGainBaseMinor: Long,
    val unmatchedQtyMicros: Long = 0L
)

data class CapitalGainsReport(
    val model: CapitalGainsModel,
    val baseCurrency: String,
    val taxRateBps: Int,
    /** Cumulative cash contributed into investment account (minor units). */
    val cumulativeContributionsMinor: Long,
    /** Cumulative cash withdrawn from investment account (minor units). */
    val cumulativeWithdrawalsMinor: Long,
    /** Remaining tax-free withdrawal buffer under Latvian Ieguldijumu konts (minor units). */
    val taxFreeWithdrawalHeadroomMinor: Long,
    /** Gross realized gains from FIFO/LIFO lot sales (minor units). */
    val realizedGainsMinor: Long,
    /** Gross realized losses (positive magnitude) from FIFO/LIFO lot sales (minor units). */
    val realizedLossesMinor: Long,
    /** Net realized capital gain (realizedGains - realizedLosses). */
    val netRealizedGainMinor: Long,
    /** Total dividends logged (minor units). */
    val dividendsMinor: Long,
    /** Final taxable capital gain base under selected model (minor units, >= 0). */
    val taxableBaseMinor: Long,
    /** Estimated capital gains tax in exact integer minor units. */
    val estimatedTaxMinor: Long,
    /** Loss carryforward available if net realized gain < 0 (positive magnitude). */
    val lossCarryforwardMinor: Long,
    /** Estimated tax saved/deferred compared to immediate FIFO taxation (positive means deferral benefit). */
    val deferralSavingsVsFifoMinor: Long,
    val lotMatches: List<RealizedLotMatch>
)

// -----------------------------------------------------------------------------
// Part 2: Seeded 10,000-Run Monte Carlo FIRE Lab
// -----------------------------------------------------------------------------

data class FireSimulationParams(
    /** Starting investable portfolio in minor units (cents). */
    val initialPortfolioMinor: Long,
    /** Monthly real contribution during accumulation phase in minor units (cents). */
    val monthlyContributionMinor: Long,
    /** Target annual retirement spending in today's purchasing power (minor units). */
    val targetAnnualSpendMinor: Long,
    /** Expected nominal annual return in % (e.g. 7.5). */
    val expectedAnnualReturnPct: Double = 7.5,
    /** Annualized portfolio volatility (standard deviation) in % (e.g. 15.0). */
    val annualVolatilityPct: Double = 15.0,
    /** Expected annual inflation in % (e.g. 2.5). */
    val annualInflationPct: Double = 2.5,
    /** Safe withdrawal rate in % (e.g. 4.0 -> 25x annual spend). */
    val safeWithdrawalRatePct: Double = 4.0,
    /** Total simulation horizon in years (default 30). */
    val horizonYears: Int = 30,
    /** Number of Monte Carlo trajectories (default 10,000). */
    val runs: Int = 10_000,
    /** Deterministic SplitMix64 seed. */
    val seed: Long = 2026_05_01L
)

data class FireYearBand(
    val year: Int,
    val p10Minor: Long,
    val p25Minor: Long,
    val p50Minor: Long,
    val p75Minor: Long,
    val p90Minor: Long
)

data class FireSimulationResult(
    val params: FireSimulationParams,
    /** Target FI portfolio = targetAnnualSpend / (SWR / 100) in today's minor units. */
    val fiNumberMinor: Long,
    /** Present value needed today to coast to FI at horizon with €0 further contributions. */
    val coastFireNumberMinor: Long,
    /** Real geometric expected return = (1 + r) / (1 + inflation) - 1. */
    val realExpectedReturnPct: Double,
    /** % of runs that reach FI and finish the horizon solvent (portfolio > 0). */
    val successProbabilityPct: Double,
    /** Median years required to first reach FI number (null if <50% of runs reach FI within horizon). */
    val medianYearsToFi: Double?,
    val yearlyBands: List<FireYearBand>,
    val terminalP10Minor: Long,
    val terminalP50Minor: Long,
    val terminalP90Minor: Long
)

/**
 * Pure-Kotlin Tax Estimator (FIFO / LIFO / Latvian Ieguldījumu konts) &
 * Seeded 10,000-Run Monte Carlo FIRE Simulator.
 *
 * Disclaimer: Educational financial modeling only — NOT certified legal or tax advice.
 */
object TaxAndFireEngine {

    private data class OpenLot(
        var remainingQtyMicros: Long,
        var remainingCostBaseMinor: Long
    )

    fun evaluateCapitalGains(
        events: List<InvestmentEventEntity>,
        model: CapitalGainsModel,
        taxRateBps: Int = 2550,
        baseCurrency: String = "EUR",
        fxRatesList: List<FxRateEntity> = emptyList()
    ): CapitalGainsReport {
        val fxRates = LedgerEngine.buildFxMap(fxRatesList)
        val clampedBps = taxRateBps.coerceIn(0, 6000)

        // Compute FIFO baseline first so we can show deferral savings under Ieguldijumu konts
        val fifoReport = computeLotModel(events, CapitalGainsModel.FIFO, clampedBps, baseCurrency, fxRates)

        return when (model) {
            CapitalGainsModel.FIFO -> fifoReport
            CapitalGainsModel.LIFO -> {
                val lifo = computeLotModel(events, CapitalGainsModel.LIFO, clampedBps, baseCurrency, fxRates)
                lifo.copy(deferralSavingsVsFifoMinor = fifoReport.estimatedTaxMinor - lifo.estimatedTaxMinor)
            }
            CapitalGainsModel.LV_INVESTMENT_ACCOUNT -> {
                computeLatvianInvestmentAccount(events, clampedBps, baseCurrency, fxRates, fifoReport)
            }
        }
    }

    private fun computeLotModel(
        events: List<InvestmentEventEntity>,
        model: CapitalGainsModel,
        taxRateBps: Int,
        baseCurrency: String,
        fxRates: Map<String, Long>
    ): CapitalGainsReport {
        val sorted = events.sortedWith(
            compareBy<InvestmentEventEntity> { it.dateIso }
                .thenBy { it.timestampMs }
                .thenBy { eventOrderPriority(it.eventType) }
                .thenBy { it.id }
        )
        val lotsByTicker = HashMap<String, ArrayDeque<OpenLot>>()
        val matches = mutableListOf<RealizedLotMatch>()

        var contributions = 0L
        var withdrawals = 0L
        var realizedGains = 0L
        var realizedLosses = 0L
        var dividends = 0L

        for (ev in sorted) {
            val amtBase = LedgerEngine.convertMinor(abs(ev.totalAmountMinor), ev.currency, baseCurrency, fxRates)
            val feeBase = LedgerEngine.convertMinor(abs(ev.feeMinor), ev.currency, baseCurrency, fxRates)
            val ticker = ev.ticker.trim().uppercase().ifBlank { "ASSET" }

            when (ev.eventType) {
                InvestmentEventType.CONTRIBUTION -> contributions += amtBase
                InvestmentEventType.WITHDRAWAL -> withdrawals += amtBase
                InvestmentEventType.DIVIDEND -> dividends += (amtBase - feeBase).coerceAtLeast(0L)
                InvestmentEventType.BUY -> {
                    val qty = ev.quantityMicros.coerceAtLeast(1L)
                    // Buy brokerage fee increases cost basis
                    val totalCost = amtBase + feeBase
                    lotsByTicker.getOrPut(ticker) { ArrayDeque() }
                        .addLast(OpenLot(remainingQtyMicros = qty, remainingCostBaseMinor = totalCost))
                }
                InvestmentEventType.SELL -> {
                    val sellQty = ev.quantityMicros.coerceAtLeast(1L)
                    var remainingToSell = sellQty
                    val queue = lotsByTicker.getOrPut(ticker) { ArrayDeque() }
                    var matchedCostBasis = 0L

                    while (remainingToSell > 0L && queue.isNotEmpty()) {
                        val lot = if (model == CapitalGainsModel.FIFO) queue.first() else queue.last()
                        val takeQty = minOf(remainingToSell, lot.remainingQtyMicros)
                        val proportionalCost = if (takeQty == lot.remainingQtyMicros) {
                            lot.remainingCostBaseMinor
                        } else {
                            // Exact BigInteger half-up proportional cost basis
                            val num = BigInteger.valueOf(lot.remainingCostBaseMinor)
                                .multiply(BigInteger.valueOf(takeQty))
                            val den = BigInteger.valueOf(lot.remainingQtyMicros)
                            num.add(den.shiftRight(1)).divide(den).toLong()
                        }

                        matchedCostBasis += proportionalCost
                        lot.remainingQtyMicros -= takeQty
                        lot.remainingCostBaseMinor -= proportionalCost
                        remainingToSell -= takeQty

                        if (lot.remainingQtyMicros <= 0L) {
                            if (model == CapitalGainsModel.FIFO) queue.removeFirst() else queue.removeLast()
                        }
                    }

                    val realizedGain = amtBase - feeBase - matchedCostBasis
                    if (realizedGain >= 0L) realizedGains += realizedGain else realizedLosses += abs(realizedGain)
                    matches.add(
                        RealizedLotMatch(
                            dateIso = ev.dateIso,
                            ticker = ticker,
                            quantityMicros = sellQty,
                            proceedsBaseMinor = amtBase,
                            costBasisBaseMinor = matchedCostBasis,
                            sellFeeBaseMinor = feeBase,
                            realizedGainBaseMinor = realizedGain,
                            unmatchedQtyMicros = remainingToSell.coerceAtLeast(0L)
                        )
                    )
                }
            }
        }

        val netRealized = realizedGains - realizedLosses
        val taxableCapitalGain = netRealized.coerceAtLeast(0L)
        val taxableBase = taxableCapitalGain + dividends
        val estimatedTax = computeTaxMinor(taxableBase, taxRateBps)
        val carryforward = if (netRealized < 0L) abs(netRealized) else 0L

        return CapitalGainsReport(
            model = model,
            baseCurrency = baseCurrency.uppercase(),
            taxRateBps = taxRateBps,
            cumulativeContributionsMinor = contributions,
            cumulativeWithdrawalsMinor = withdrawals,
            taxFreeWithdrawalHeadroomMinor = (contributions - withdrawals).coerceAtLeast(0L),
            realizedGainsMinor = realizedGains,
            realizedLossesMinor = realizedLosses,
            netRealizedGainMinor = netRealized,
            dividendsMinor = dividends,
            taxableBaseMinor = taxableBase,
            estimatedTaxMinor = estimatedTax,
            lossCarryforwardMinor = carryforward,
            deferralSavingsVsFifoMinor = 0L,
            lotMatches = matches
        )
    }

    /**
     * Latvian Ieguldījumu konts (Personal Income Tax Law §11.⁹) model:
     * - Tracks cumulative cash contributions vs cumulative cash withdrawals.
     * - Internal BUY/SELL/reinvested DIVIDEND events inside the account are tax-deferred (0 immediate tax).
     * - Capital gains tax applies ONLY once cumulative withdrawals exceed cumulative contributions.
     */
    private fun computeLatvianInvestmentAccount(
        events: List<InvestmentEventEntity>,
        taxRateBps: Int,
        baseCurrency: String,
        fxRates: Map<String, Long>,
        fifoBaseline: CapitalGainsReport
    ): CapitalGainsReport {
        val invEvents = events.filter { it.isInvestmentAccount }
        val nonInvEvents = events.filter { !it.isInvestmentAccount }

        var contributions = 0L
        var withdrawals = 0L
        var internalDividends = 0L
        for (ev in invEvents) {
            val amtBase = LedgerEngine.convertMinor(abs(ev.totalAmountMinor), ev.currency, baseCurrency, fxRates)
            when (ev.eventType) {
                InvestmentEventType.CONTRIBUTION -> contributions += amtBase
                InvestmentEventType.WITHDRAWAL -> withdrawals += amtBase
                InvestmentEventType.DIVIDEND -> internalDividends += amtBase
                InvestmentEventType.BUY, InvestmentEventType.SELL -> Unit
            }
        }

        val invAccountTaxable = (withdrawals - contributions).coerceAtLeast(0L)
        val headroom = (contributions - withdrawals).coerceAtLeast(0L)

        // If user also has non-investment-account brokerage trades, tax those under FIFO and combine
        val nonInvFifo = if (nonInvEvents.isNotEmpty()) {
            computeLotModel(nonInvEvents, CapitalGainsModel.FIFO, taxRateBps, baseCurrency, fxRates)
        } else null

        val totalTaxableBase = invAccountTaxable + (nonInvFifo?.taxableBaseMinor ?: 0L)
        val estimatedTax = computeTaxMinor(totalTaxableBase, taxRateBps)
        val deferralSavings = fifoBaseline.estimatedTaxMinor - estimatedTax

        return CapitalGainsReport(
            model = CapitalGainsModel.LV_INVESTMENT_ACCOUNT,
            baseCurrency = baseCurrency.uppercase(),
            taxRateBps = taxRateBps,
            cumulativeContributionsMinor = contributions,
            cumulativeWithdrawalsMinor = withdrawals,
            taxFreeWithdrawalHeadroomMinor = headroom,
            realizedGainsMinor = fifoBaseline.realizedGainsMinor,
            realizedLossesMinor = fifoBaseline.realizedLossesMinor,
            netRealizedGainMinor = fifoBaseline.netRealizedGainMinor,
            dividendsMinor = internalDividends + (nonInvFifo?.dividendsMinor ?: 0L),
            taxableBaseMinor = totalTaxableBase,
            estimatedTaxMinor = estimatedTax,
            lossCarryforwardMinor = nonInvFifo?.lossCarryforwardMinor ?: 0L,
            deferralSavingsVsFifoMinor = deferralSavings,
            lotMatches = fifoBaseline.lotMatches
        )
    }

    private fun eventOrderPriority(type: InvestmentEventType): Int = when (type) {
        InvestmentEventType.CONTRIBUTION -> 0
        InvestmentEventType.BUY -> 1
        InvestmentEventType.DIVIDEND -> 2
        InvestmentEventType.SELL -> 3
        InvestmentEventType.WITHDRAWAL -> 4
    }

    private fun computeTaxMinor(taxableBaseMinor: Long, taxRateBps: Int): Long {
        if (taxableBaseMinor <= 0L || taxRateBps <= 0) return 0L
        val num = BigInteger.valueOf(taxableBaseMinor).multiply(BigInteger.valueOf(taxRateBps.toLong()))
        val den = BigInteger.valueOf(10_000L)
        return num.add(den.shiftRight(1)).divide(den).toLong()
    }

    // -------------------------------------------------------------------------
    // Deterministic SplitMix64 + Box-Muller 10,000-Run Monte Carlo FIRE Engine
    // -------------------------------------------------------------------------

    private class SplitMix64(private var state: Long) {
        private var hasSpare = false
        private var spare = 0.0

        fun nextLong(): Long {
            state += -7046029254386353131L // 0x9E3779B97F4A7C15
            var z = state
            z = (z xor (z ushr 30)) * -4658895280553007687L // 0xBF58476D1CE4E5B9
            z = (z xor (z ushr 27)) * -7723592293110705685L // 0x94D049BB133111EB
            return z xor (z ushr 31)
        }

        fun nextUnitDouble(): Double {
            // Strictly in (0, 1] using top 53 bits to prevent ln(0)
            val bits = (nextLong() ushr 11) + 1L
            return bits.toDouble() / (1L shl 53).toDouble()
        }

        fun nextGaussian(): Double {
            if (hasSpare) {
                hasSpare = false
                return spare
            }
            val u1 = nextUnitDouble().coerceIn(1e-12, 1.0)
            val u2 = nextUnitDouble()
            val r = sqrt(-2.0 * ln(u1))
            val theta = 2.0 * Math.PI * u2
            spare = r * kotlin.math.sin(theta)
            hasSpare = true
            return r * cos(theta)
        }
    }

    fun runMonteCarloFire(params: FireSimulationParams): FireSimulationResult {
        val runs = params.runs.coerceIn(100, 50_000)
        val years = params.horizonYears.coerceIn(1, 50)
        val swr = (params.safeWithdrawalRatePct / 100.0).coerceIn(0.01, 0.20)
        val nominalR = params.expectedAnnualReturnPct / 100.0
        val inf = params.annualInflationPct / 100.0
        val sigma = (params.annualVolatilityPct / 100.0).coerceIn(0.0, 0.80)

        // Real (inflation-adjusted) expected return
        val realR = ((1.0 + nominalR) / (1.0 + inf)) - 1.0
        val realReturnPct = realR * 100.0

        val initialMajor = params.initialPortfolioMinor.coerceAtLeast(0L) / 100.0
        val annualContribMajor = (params.monthlyContributionMinor.coerceAtLeast(0L) * 12L) / 100.0
        val annualSpendMajor = params.targetAnnualSpendMinor.coerceAtLeast(100L) / 100.0

        val fiNumberMajor = annualSpendMajor / swr
        val fiNumberMinor = (fiNumberMajor * 100.0).roundToLong()

        // Coast-FIRE: amount required today to grow to FI Number over `years` with €0 further contributions
        val coastFactor = if (realR > -0.95) (1.0 + realR).pow(years.toDouble()) else 1.0
        val coastFireMinor = if (coastFactor > 0.0) {
            ((fiNumberMajor / coastFactor) * 100.0).roundToLong().coerceAtLeast(0L)
        } else fiNumberMinor

        // Log-normal GBM drift so E[exp(drift + sigma*Z)] = 1 + realR
        val lnMean = ln((1.0 + realR).coerceAtLeast(0.05))
        val drift = lnMean - 0.5 * sigma * sigma

        // Store per-year balances across runs in flat arrays for low-GC fast sorting
        val balancesByYear = Array(years + 1) { DoubleArray(runs) }
        val yearsToFi = DoubleArray(runs) { Double.POSITIVE_INFINITY }

        val rng = SplitMix64(params.seed)
        var successCount = 0

        for (run in 0 until runs) {
            var portfolio = initialMajor
            var reachedFi = portfolio >= fiNumberMajor
            if (reachedFi) {
                yearsToFi[run] = 0.0
            }
            balancesByYear[0][run] = portfolio

            for (yr in 1..years) {
                val z = rng.nextGaussian()
                val growth = exp(drift + sigma * z)

                if (!reachedFi) {
                    // Accumulation phase: invest monthly contributions throughout the year
                    val prev = portfolio
                    portfolio = (portfolio + annualContribMajor * 0.5) * growth + annualContribMajor * 0.5
                    if (portfolio >= fiNumberMajor) {
                        reachedFi = true
                        val frac = if (portfolio > prev) {
                            ((fiNumberMajor - prev) / (portfolio - prev)).coerceIn(0.0, 1.0)
                        } else 1.0
                        yearsToFi[run] = (yr - 1) + frac
                    }
                } else {
                    // Retirement drawdown phase: withdraw target real annual spend at start of year
                    portfolio = ((portfolio - annualSpendMajor) * growth).coerceAtLeast(0.0)
                }

                if (!portfolio.isFinite() || portfolio < 0.0) portfolio = 0.0
                // Cap runaway astronomical extremes at €1e11 to keep Long minor conversion overflow-free
                if (portfolio > 1e11) portfolio = 1e11
                balancesByYear[yr][run] = portfolio
            }

            if (reachedFi && portfolio > 0.0) {
                successCount++
            }
        }

        val bands = ArrayList<FireYearBand>(years + 1)
        for (yr in 0..years) {
            val arr = balancesByYear[yr]
            Arrays.sort(arr)
            bands.add(
                FireYearBand(
                    year = yr,
                    p10Minor = toMinorCapped(percentileSorted(arr, 0.10)),
                    p25Minor = toMinorCapped(percentileSorted(arr, 0.25)),
                    p50Minor = toMinorCapped(percentileSorted(arr, 0.50)),
                    p75Minor = toMinorCapped(percentileSorted(arr, 0.75)),
                    p90Minor = toMinorCapped(percentileSorted(arr, 0.90))
                )
            )
        }

        Arrays.sort(yearsToFi)
        val rawMedianFi = percentileSorted(yearsToFi, 0.50)
        val medianYearsToFi = if (rawMedianFi.isFinite()) rawMedianFi else null
        val successPct = (successCount.toDouble() * 100.0) / runs.toDouble()
        val lastBand = bands.last()

        return FireSimulationResult(
            params = params.copy(runs = runs, horizonYears = years),
            fiNumberMinor = fiNumberMinor,
            coastFireNumberMinor = coastFireMinor,
            realExpectedReturnPct = realReturnPct,
            successProbabilityPct = successPct,
            medianYearsToFi = medianYearsToFi,
            yearlyBands = bands,
            terminalP10Minor = lastBand.p10Minor,
            terminalP50Minor = lastBand.p50Minor,
            terminalP90Minor = lastBand.p90Minor
        )
    }

    private fun percentileSorted(sorted: DoubleArray, q: Double): Double {
        if (sorted.isEmpty()) return 0.0
        val idx = (q * (sorted.size - 1)).toInt().coerceIn(0, sorted.lastIndex)
        return sorted[idx]
    }

    private fun toMinorCapped(major: Double): Long {
        if (!major.isFinite() || major <= 0.0) return 0L
        return (major * 100.0).coerceAtMost(9e15).roundToLong()
    }
}
