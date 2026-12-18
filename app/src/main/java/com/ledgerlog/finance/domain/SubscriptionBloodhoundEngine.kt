package com.ledgerlog.finance.domain

import com.ledgerlog.finance.data.local.FxRateEntity
import com.ledgerlog.finance.data.local.RecurringBillEntity
import com.ledgerlog.finance.data.local.TransactionEntity
import com.ledgerlog.finance.data.model.SubscriptionCadence
import com.ledgerlog.finance.data.model.TransactionType
import java.math.BigInteger
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs

data class DetectedSubscription(
    val merchantNormalized: String,
    val displayName: String,
    val cadence: SubscriptionCadence,
    val occurrences: Int,
    /** Latest charge in native currency minor units. */
    val latestNativeMinor: Long,
    val currency: String,
    /** Latest charge converted to base currency minor units. */
    val latestBaseMinor: Long,
    /** Average of prior occurrences (before latest) in base currency minor units. */
    val priorAverageBaseMinor: Long,
    /** Exact integer annualized burn in base currency minor units. */
    val annualizedBaseMinor: Long,
    val priceCreepDetected: Boolean,
    val priceCreepDeltaBaseMinor: Long,
    val priceCreepPct: Double,
    val lastChargeDateIso: String,
    val nextExpectedDateIso: String,
    val categoryId: String
)

data class UpcomingObligation(
    val displayName: String,
    val dueDateIso: String,
    val daysUntilDue: Int,
    val expectedBaseMinor: Long,
    val nativeAmountMinor: Long,
    val currency: String,
    val cadence: SubscriptionCadence,
    val priceCreepDetected: Boolean
)

data class SubscriptionBloodhoundReport(
    val baseCurrency: String,
    val subscriptions: List<DetectedSubscription>,
    val priceCreepAlerts: List<DetectedSubscription>,
    val upcoming30Days: List<UpcomingObligation>,
    /** Exact integer sum of annualized recurring costs in base currency minor units. */
    val annualizedBurnBaseMinor: Long,
    /** Exact integer sum of upcoming 30-day obligations in base currency minor units. */
    val upcoming30DayTotalBaseMinor: Long
)

/**
 * Pure-Kotlin Subscription Bloodhound & Recurring Bill Detector:
 * - Detects recurring merchants across Monthly (26–35d), Quarterly (85–96d), and Annual (355–375d) cadences
 * - Computes exact integer Annualized Subscription Burn
 * - Flags Price Creep (>= +10% sudden increase vs prior average)
 * - Projects upcoming 30-day recurring obligations
 */
object SubscriptionBloodhoundEngine {

    private val trailingNoiseRegex = Regex("""(?:\s*(?:#|\*|no\.?)\s*[a-z0-9\-]+|\s+\d{3,})$""", RegexOption.IGNORE_CASE)

    fun normalizeMerchantKey(merchant: String): String {
        val stripped = trailingNoiseRegex.replace(merchant.trim(), "")
            .lowercase(Locale.ROOT)
            .replace(Regex("""\b(?:riga|rīga|lv|ee|lt|eu|com|bill|sia|as)\b"""), " ")
            .replace(Regex("""[^a-z0-9\p{L}]+"""), " ")
            .trim()
        // Keep first 3 meaningful tokens to cluster "Spotify P29A81" & "Spotify Premium"
        val tokens = stripped.split(' ').filter { it.length >= 2 }.take(3)
        return tokens.joinToString(" ").ifBlank { merchant.trim().lowercase(Locale.ROOT) }
    }

    fun analyze(
        transactions: List<TransactionEntity>,
        pinnedBills: List<RecurringBillEntity> = emptyList(),
        fxRatesList: List<FxRateEntity> = emptyList(),
        baseCurrency: String = "EUR",
        today: LocalDate = LocalDate.now(),
        priceCreepThresholdPct: Double = 10.0
    ): SubscriptionBloodhoundReport {
        val fxRates = LedgerEngine.buildFxMap(fxRatesList)

        val expenseGroups = transactions
            .filter { it.type == TransactionType.EXPENSE && it.amountMinor > 0L }
            .mapNotNull { tx ->
                val d = runCatching { LocalDate.parse(tx.dateIso) }.getOrNull() ?: return@mapNotNull null
                if (d.isAfter(today)) return@mapNotNull null
                Triple(normalizeMerchantKey(tx.merchant), d, tx)
            }
            .filter { it.first.isNotBlank() }
            .groupBy { it.first }

        val detected = mutableListOf<DetectedSubscription>()

        for ((normKey, items) in expenseGroups) {
            if (items.size < 2) continue
            val sorted = items.sortedBy { it.second }

            // Collapse same-day duplicate/split charges into distinct billing dates
            val distinctDateEntries = sorted.groupBy { it.second }.entries
                .sortedBy { it.key }
                .map { (date, list) ->
                    val maxTx = list.maxBy { it.third.amountMinor }.third
                    date to maxTx
                }
            if (distinctDateEntries.size < 2) continue

            val intervals = mutableListOf<Long>()
            for (i in 1 until distinctDateEntries.size) {
                intervals.add(ChronoUnit.DAYS.between(distinctDateEntries[i - 1].first, distinctDateEntries[i].first))
            }

            val cadence = classifyCadence(intervals) ?: continue

            // Ignore stale subscriptions that stopped > 2.2x cadence ago
            val lastDate = distinctDateEntries.last().first
            val daysSinceLast = ChronoUnit.DAYS.between(lastDate, today)
            val maxStaleDays = (cadence.nominalDays * 2.2).toLong().coerceAtLeast(65L)
            if (daysSinceLast > maxStaleDays) continue

            // Convert amounts to base currency using exact integer FX math
            val baseAmounts = distinctDateEntries.map { (_, tx) ->
                LedgerEngine.convertMinor(abs(tx.amountMinor), tx.currency, baseCurrency, fxRates)
            }

            val latestTx = distinctDateEntries.last().second
            val latestBase = baseAmounts.last()
            val priorAmounts = baseAmounts.dropLast(1)
            val priorAvgBase = exactAverage(priorAmounts)

            // Validate amount consistency so irregular grocery/fuel spend is not falsely tagged as a subscription!
            // Check stability on prior baseline (so a single recent price creep jump is still detected!)
            if (!isRecurringAmountConsistent(priorAmounts, latestBase, priorAvgBase)) continue

            val deltaBase = latestBase - priorAvgBase
            val creepPct = if (priorAvgBase > 0L) {
                (deltaBase.toDouble() * 100.0) / priorAvgBase.toDouble()
            } else 0.0
            val priceCreep = deltaBase > 0L && creepPct >= priceCreepThresholdPct

            val annualizedBase = when (cadence) {
                SubscriptionCadence.MONTHLY -> latestBase * 12L
                SubscriptionCadence.QUARTERLY -> latestBase * 4L
                SubscriptionCadence.ANNUAL -> latestBase
            }

            val nextDate = projectNextDueDate(lastDate, cadence, today)

            detected.add(
                DetectedSubscription(
                    merchantNormalized = normKey,
                    displayName = latestTx.merchant.ifBlank { normKey },
                    cadence = cadence,
                    occurrences = distinctDateEntries.size,
                    latestNativeMinor = abs(latestTx.amountMinor),
                    currency = latestTx.currency.uppercase(Locale.ROOT),
                    latestBaseMinor = latestBase,
                    priorAverageBaseMinor = priorAvgBase,
                    annualizedBaseMinor = annualizedBase,
                    priceCreepDetected = priceCreep,
                    priceCreepDeltaBaseMinor = deltaBase,
                    priceCreepPct = creepPct,
                    lastChargeDateIso = lastDate.toString(),
                    nextExpectedDateIso = nextDate.toString(),
                    categoryId = latestTx.categoryId
                )
            )
        }

        // Merge active pinned bills not already detected automatically
        val detectedKeys = detected.map { it.merchantNormalized }.toHashSet()
        for (bill in pinnedBills) {
            if (!bill.active || bill.expectedAmountMinor <= 0L) continue
            val key = bill.merchantNormalized.ifBlank { normalizeMerchantKey(bill.displayName) }
            if (key in detectedKeys) continue
            val baseAmt = LedgerEngine.convertMinor(abs(bill.expectedAmountMinor), bill.currency, baseCurrency, fxRates)
            val annualized = when (bill.cadence) {
                SubscriptionCadence.MONTHLY -> baseAmt * 12L
                SubscriptionCadence.QUARTERLY -> baseAmt * 4L
                SubscriptionCadence.ANNUAL -> baseAmt
            }
            val parsedNext = runCatching { LocalDate.parse(bill.nextDueDateIso) }.getOrDefault(today.plusDays(14))
            val nextDate = if (parsedNext.isBefore(today)) {
                projectNextDueDate(parsedNext, bill.cadence, today)
            } else parsedNext

            detected.add(
                DetectedSubscription(
                    merchantNormalized = key,
                    displayName = bill.displayName,
                    cadence = bill.cadence,
                    occurrences = 1,
                    latestNativeMinor = abs(bill.expectedAmountMinor),
                    currency = bill.currency.uppercase(Locale.ROOT),
                    latestBaseMinor = baseAmt,
                    priorAverageBaseMinor = baseAmt,
                    annualizedBaseMinor = annualized,
                    priceCreepDetected = false,
                    priceCreepDeltaBaseMinor = 0L,
                    priceCreepPct = 0.0,
                    lastChargeDateIso = today.toString(),
                    nextExpectedDateIso = nextDate.toString(),
                    categoryId = bill.categoryId
                )
            )
        }

        val sortedSubs = detected.sortedWith(
            compareByDescending<DetectedSubscription> { it.priceCreepDetected }
                .thenByDescending { it.annualizedBaseMinor }
        )

        val upcomingWindowEnd = today.plusDays(30)
        val upcoming = sortedSubs.mapNotNull { sub ->
            val due = runCatching { LocalDate.parse(sub.nextExpectedDateIso) }.getOrNull() ?: return@mapNotNull null
            if (due.isBefore(today) || due.isAfter(upcomingWindowEnd)) return@mapNotNull null
            val daysUntil = ChronoUnit.DAYS.between(today, due).toInt()
            UpcomingObligation(
                displayName = sub.displayName,
                dueDateIso = due.toString(),
                daysUntilDue = daysUntil,
                expectedBaseMinor = sub.latestBaseMinor,
                nativeAmountMinor = sub.latestNativeMinor,
                currency = sub.currency,
                cadence = sub.cadence,
                priceCreepDetected = sub.priceCreepDetected
            )
        }.sortedBy { it.daysUntilDue }

        val annualizedTotal = sortedSubs.sumOf { it.annualizedBaseMinor }
        val upcoming30Total = upcoming.sumOf { it.expectedBaseMinor }

        return SubscriptionBloodhoundReport(
            baseCurrency = baseCurrency.uppercase(Locale.ROOT),
            subscriptions = sortedSubs,
            priceCreepAlerts = sortedSubs.filter { it.priceCreepDetected },
            upcoming30Days = upcoming,
            annualizedBurnBaseMinor = annualizedTotal,
            upcoming30DayTotalBaseMinor = upcoming30Total
        )
    }

    internal fun classifyCadence(intervals: List<Long>): SubscriptionCadence? {
        if (intervals.isEmpty()) return null
        val sorted = intervals.sorted()
        val median = sorted[sorted.size / 2]

        fun matchRatio(low: Long, high: Long): Double =
            intervals.count { it in low..high }.toDouble() / intervals.size.toDouble()

        return when {
            median in 26L..35L && matchRatio(24L, 38L) >= 0.6 -> SubscriptionCadence.MONTHLY
            median in 85L..96L && matchRatio(80L, 102L) >= 0.6 -> SubscriptionCadence.QUARTERLY
            median in 355L..375L && matchRatio(350L, 380L) >= 0.6 -> SubscriptionCadence.ANNUAL
            else -> null
        }
    }

    private fun isRecurringAmountConsistent(
        priorAmounts: List<Long>,
        latestBase: Long,
        priorAvgBase: Long
    ): Boolean {
        if (priorAvgBase <= 0L || latestBase <= 0L) return false
        // If only 1 prior occurrence: allow up to 60% price jump/drop (covers price creep like €7.99 -> €9.99 or seasonal utility)
        if (priorAmounts.size == 1) {
            val ratio = latestBase.toDouble() / priorAvgBase.toDouble()
            return ratio in 0.55..1.65
        }
        // For >= 2 prior occurrences: check prior baseline dispersion (subscriptions & utility bills have tight baseline)
        val priorMin = priorAmounts.min()
        val priorMax = priorAmounts.max()
        val priorSpread = (priorMax - priorMin).toDouble() / priorAvgBase.toDouble()
        val latestRatio = latestBase.toDouble() / priorAvgBase.toDouble()
        // Very tight prior baseline (<= 25% spread, e.g. fixed SaaS/streaming promo) -> allow up to 3.0x jump to catch post-promo hikes!
        if (priorSpread <= 0.25) return latestRatio in 0.50..3.00
        // Moderate baseline (<= 35% spread, e.g. seasonal electricity like Latvenergo) -> allow 0.5..2.0x
        return priorSpread <= 0.35 && latestRatio in 0.50..2.00
    }

    private fun exactAverage(values: List<Long>): Long {
        if (values.isEmpty()) return 0L
        var sum = BigInteger.ZERO
        for (v in values) sum = sum.add(BigInteger.valueOf(v))
        val n = BigInteger.valueOf(values.size.toLong())
        return sum.add(n.shiftRight(1)).divide(n).toLong()
    }

    private fun projectNextDueDate(lastDate: LocalDate, cadence: SubscriptionCadence, today: LocalDate): LocalDate {
        var next = when (cadence) {
            SubscriptionCadence.MONTHLY -> lastDate.plusMonths(1)
            SubscriptionCadence.QUARTERLY -> lastDate.plusMonths(3)
            SubscriptionCadence.ANNUAL -> lastDate.plusYears(1)
        }
        var guard = 0
        while (next.isBefore(today) && guard < 24) {
            next = when (cadence) {
                SubscriptionCadence.MONTHLY -> next.plusMonths(1)
                SubscriptionCadence.QUARTERLY -> next.plusMonths(3)
                SubscriptionCadence.ANNUAL -> next.plusYears(1)
            }
            guard++
        }
        return next
    }
}
