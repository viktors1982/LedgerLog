package com.ledgerlog.finance.domain

import com.ledgerlog.finance.data.local.AccountEntity
import com.ledgerlog.finance.data.local.CategoryEntity
import com.ledgerlog.finance.data.local.FxRateEntity
import com.ledgerlog.finance.data.local.TransactionEntity
import com.ledgerlog.finance.data.model.BudgetStatus
import com.ledgerlog.finance.data.model.SupportedCurrencies
import com.ledgerlog.finance.data.model.TransactionType
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs

data class AccountBalanceSummary(
    val account: AccountEntity,
    /** Exact signed balance in account's native currency minor units (cents). */
    val nativeBalanceMinor: Long,
    /** Exact signed balance converted to base currency minor units (cents). */
    val baseBalanceMinor: Long
)

data class MonthlyCashflowPoint(
    val yearMonth: YearMonth,
    val label: String,
    /** Exact minor units in base currency. */
    val incomeBaseMinor: Long,
    /** Exact minor units in base currency. */
    val expenseBaseMinor: Long,
    /** incomeBaseMinor - expenseBaseMinor. */
    val netCashflowBaseMinor: Long,
    /** Savings rate in basis points (e.g. 3250 == 32.50%), clamped to [-10000, 10000]. */
    val savingsRateBps: Int
) {
    val savingsRatePct: Double
        get() = savingsRateBps / 100.0
}

data class NetWorthPoint(
    val dateIso: String,
    val label: String,
    val netWorthBaseMinor: Long,
    val assetsBaseMinor: Long,
    val liabilitiesBaseMinor: Long
)

data class CategoryBudgetSummary(
    val category: CategoryEntity,
    val spentBaseMinor: Long,
    val budgetBaseMinor: Long,
    val remainingBaseMinor: Long,
    val projectedMonthEndMinor: Long,
    /** Percentage used in basis points (10000 == 100.00%). */
    val usedBps: Int,
    val status: BudgetStatus
) {
    val usedFraction: Float
        get() = if (budgetBaseMinor <= 0L) 0f else (usedBps / 10_000f).coerceAtLeast(0f)
}

data class LedgerOverviewSnapshot(
    val baseCurrency: String,
    val totalAssetsBaseMinor: Long,
    val totalLiabilitiesBaseMinor: Long,
    val netWorthBaseMinor: Long,
    val currentMonthCashflow: MonthlyCashflowPoint,
    val monthlyCashflowHistory: List<MonthlyCashflowPoint>,
    val netWorthHistory: List<NetWorthPoint>,
    val accountBalances: List<AccountBalanceSummary>,
    val categoryBudgets: List<CategoryBudgetSummary>,
    val categorySpendBreakdown: List<Pair<CategoryEntity, Long>>
)

/**
 * Pure-Kotlin Exact Integer Minor-Unit Double-Entry Finance Engine.
 *
 * ZERO Float/Double arithmetic is ever used for account balances, transaction sums,
 * multi-currency FX conversions, net worth history, or category budget envelopes.
 */
object LedgerEngine {

    private const val RATE_SCALE = 1_000_000L

    fun defaultCategories(): List<CategoryEntity> = listOf(
        CategoryEntity("groceries", "Groceries", "Pārtika", TransactionType.EXPENSE, 0L, "#10B981", true),
        CategoryEntity("housing", "Housing & Rent", "Mājoklis un īre", TransactionType.EXPENSE, 0L, "#F43F5E", true),
        CategoryEntity("utilities", "Utilities & Bills", "Komunālie maksājumi", TransactionType.EXPENSE, 0L, "#F59E0B", true),
        CategoryEntity("transport", "Transport & Fuel", "Transports un degviela", TransactionType.EXPENSE, 0L, "#38BDF8", true),
        CategoryEntity("dining", "Dining & Coffee", "Restorāni un kafija", TransactionType.EXPENSE, 0L, "#FB7185", true),
        CategoryEntity("subscriptions", "Subscriptions", "Abonementi", TransactionType.EXPENSE, 0L, "#A855F7", true),
        CategoryEntity("health", "Health & Pharmacy", "Veselība un aptieka", TransactionType.EXPENSE, 0L, "#14B8A6", true),
        CategoryEntity("shopping", "Shopping & Home", "Iepirkšanās un māja", TransactionType.EXPENSE, 0L, "#F97316", true),
        CategoryEntity("travel", "Travel", "Ceļojumi", TransactionType.EXPENSE, 0L, "#0EA5E9", true),
        CategoryEntity("entertainment", "Entertainment", "Izklaide", TransactionType.EXPENSE, 0L, "#EC4899", true),
        CategoryEntity("education", "Education", "Izglītība", TransactionType.EXPENSE, 0L, "#6366F1", true),
        CategoryEntity("other_expense", "Other Expense", "Citi izdevumi", TransactionType.EXPENSE, 0L, "#94A3B8", true),
        CategoryEntity("salary", "Salary", "Alga", TransactionType.INCOME, 0L, "#10B981", true),
        CategoryEntity("freelance", "Freelance & Bonus", "Ārštats un prēmija", TransactionType.INCOME, 0L, "#22C55E", true),
        CategoryEntity("dividends", "Dividends & Interest", "Dividendes un procenti", TransactionType.INCOME, 0L, "#14B8A6", true),
        CategoryEntity("other_income", "Other Income", "Citi ienākumi", TransactionType.INCOME, 0L, "#34D399", true),
        CategoryEntity("transfer", "Transfer", "Pārskaitījums", TransactionType.TRANSFER, 0L, "#64748B", true)
    )

    fun defaultFxRates(nowMs: Long = System.currentTimeMillis()): List<FxRateEntity> =
        SupportedCurrencies.DEFAULT_RATES_TO_EUR_MICROS.map { (code, rateMicros) ->
            FxRateEntity(currency = code, rateToEurMicros = rateMicros, updatedAtMs = nowMs)
        }

    fun buildFxMap(rates: List<FxRateEntity>): Map<String, Long> {
        val merged = LinkedHashMap(SupportedCurrencies.DEFAULT_RATES_TO_EUR_MICROS)
        for (r in rates) {
            if (r.currency.isNotBlank() && r.rateToEurMicros > 0L) {
                merged[r.currency.uppercase()] = r.rateToEurMicros
            }
        }
        merged["EUR"] = RATE_SCALE
        return merged
    }

    /**
     * Exact integer FX conversion using BigInteger half-up division.
     * Preserves sign and guarantees zero rounding drift when [fromCurrency] == [toCurrency].
     */
    fun convertMinor(
        amountMinor: Long,
        fromCurrency: String,
        toCurrency: String,
        ratesToEurMicros: Map<String, Long>
    ): Long {
        if (amountMinor == 0L) return 0L
        val src = fromCurrency.trim().uppercase()
        val dst = toCurrency.trim().uppercase()
        if (src == dst) return amountMinor

        val fromRate = ratesToEurMicros[src] ?: SupportedCurrencies.DEFAULT_RATES_TO_EUR_MICROS[src] ?: RATE_SCALE
        val toRate = ratesToEurMicros[dst] ?: SupportedCurrencies.DEFAULT_RATES_TO_EUR_MICROS[dst] ?: RATE_SCALE
        if (fromRate <= 0L || toRate <= 0L) return amountMinor

        val sign = if (amountMinor < 0L) -1L else 1L
        val absAmt = BigInteger.valueOf(amountMinor).abs()
        val num = absAmt.multiply(BigInteger.valueOf(fromRate))
        val den = BigInteger.valueOf(toRate)
        val halfDen = den.shiftRight(1)
        val rounded = num.add(halfDen).divide(den).min(BigInteger.valueOf(Long.MAX_VALUE))
        return sign * rounded.toLong()
    }

    /**
     * Exact decimal string -> integer minor units (cents) parser using BigDecimal.
     * Supports European commas ("1 234,50"), dot decimals ("1,234.50"), optional currency symbols & signs.
     * NEVER passes through binary Float/Double!
     */
    fun parseMajorToMinor(raw: String): Long? {
        var cleaned = raw.trim()
        if (cleaned.isEmpty()) return null

        // Handle accounting negative parentheses "(45.90)" and trailing minus "45,90-"
        var negative = false
        if (cleaned.startsWith("(") && cleaned.endsWith(")")) {
            negative = true
            cleaned = cleaned.substring(1, cleaned.length - 1).trim()
        }

        // Strip currency letters, symbols, NBSP and spaces
        cleaned = cleaned
            .replace("\u00A0", "")
            .replace("\u202F", "")
            .replace(" ", "")
            .replace("€", "")
            .replace("$", "")
            .replace("£", "")
            .replace("zł", "", ignoreCase = true)
            .replace("EUR", "", ignoreCase = true)
            .replace("USD", "", ignoreCase = true)
            .replace("GBP", "", ignoreCase = true)
            .replace("PLN", "", ignoreCase = true)
            .replace("SEK", "", ignoreCase = true)
            .replace("CHF", "", ignoreCase = true)
            .replace(Regex("(?i)(?:^kr|kr$)"), "")
            .replace("−", "-")
            .replace("–", "-")
            .trim()
        if (cleaned.isEmpty()) return null

        if (cleaned.endsWith("-") && !cleaned.startsWith("-")) {
            negative = true
            cleaned = cleaned.dropLast(1).trim()
        } else if (cleaned.startsWith("-")) {
            negative = !negative
            cleaned = cleaned.drop(1).trim()
        } else if (cleaned.startsWith("+")) {
            cleaned = cleaned.drop(1).trim()
        }
        if (cleaned.isEmpty()) return null
        // Reject scientific notation or unexpected letters
        if (!cleaned.all { it.isDigit() || it == '.' || it == ',' }) return null

        val lastComma = cleaned.lastIndexOf(',')
        val lastDot = cleaned.lastIndexOf('.')

        val normalized = when {
            lastComma >= 0 && lastDot >= 0 -> {
                if (lastComma > lastDot) {
                    // European: 1.234,56 -> 1234.56
                    cleaned.replace(".", "").replace(',', '.')
                } else {
                    // US/UK: 1,234.56 -> 1234.56
                    cleaned.replace(",", "")
                }
            }
            lastComma >= 0 -> {
                val digitsAfter = cleaned.length - lastComma - 1
                val commaCount = cleaned.count { it == ',' }
                when {
                    commaCount == 1 && digitsAfter == 0 -> cleaned.dropLast(1) // SWIFT MT940 "250,"
                    commaCount == 1 && digitsAfter in 1..2 -> cleaned.replace(',', '.')
                    commaCount >= 1 && digitsAfter == 3 -> cleaned.replace(",", "") // Thousands "1,250"
                    else -> cleaned.replace(',', '.')
                }
            }
            lastDot >= 0 -> {
                val dotCount = cleaned.count { it == '.' }
                if (dotCount >= 2 && cleaned.split('.').drop(1).all { it.length == 3 }) {
                    // European multi-thousands without decimals: "1.234.567"
                    cleaned.replace(".", "")
                } else {
                    cleaned
                }
            }
            else -> cleaned
        }

        if (normalized.isEmpty()) return null
        val signedNormalized = if (negative) "-$normalized" else normalized

        return runCatching {
            val bd = BigDecimal(signedNormalized)
            bd.movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact()
        }.getOrNull()
    }

    /**
     * Exact integer string -> FX rate micros (scaled by 1_000_000) parser.
     */
    fun parseFxRateToMicros(raw: String): Long? {
        val normalized = raw.trim().replace(',', '.').replace(" ", "")
        if (normalized.isEmpty()) return null
        return runCatching {
            val bd = BigDecimal(normalized)
            val micros = bd.movePointRight(6).setScale(0, RoundingMode.HALF_UP).longValueExact()
            micros.takeIf { it in 1_000L..1_000_000_000L }
        }.getOrNull()
    }

    fun formatFxMicros(rateMicros: Long): String {
        val whole = rateMicros / RATE_SCALE
        val frac = abs(rateMicros % RATE_SCALE)
        return "$whole.${frac.toString().padStart(6, '0').take(4)}"
    }

    /**
     * Formats exact minor units (cents) without binary floating-point conversion.
     * Honors [masked] Privacy Mask mode.
     */
    fun formatMinor(
        amountMinor: Long,
        currency: String = "EUR",
        masked: Boolean = false,
        showPlusSign: Boolean = false,
        compact: Boolean = false
    ): String {
        val symbol = SupportedCurrencies.symbolFor(currency)
        if (masked) {
            return if (symbol.length == 1) "${symbol}••••" else "•••• $symbol"
        }

        val isNeg = amountMinor < 0L
        val absVal = if (amountMinor == Long.MIN_VALUE) Long.MAX_VALUE else abs(amountMinor)
        val sign = when {
            isNeg -> "-"
            showPlusSign && amountMinor > 0L -> "+"
            else -> ""
        }

        val whole = absVal / 100L
        val cents = absVal % 100L

        val formattedNumber = if (compact && whole >= 1000L) {
            when {
                whole >= 1_000_000L -> {
                    val mWhole = whole / 1_000_000L
                    val mTenths = (whole % 1_000_000L) / 100_000L
                    if (mTenths > 0L) "${mWhole}.${mTenths}M" else "${mWhole}M"
                }
                else -> {
                    val kWhole = whole / 1000L
                    val kTenths = (whole % 1000L) / 100L
                    if (kTenths > 0L) "${kWhole}.${kTenths}k" else "${kWhole}k"
                }
            }
        } else {
            val wholeStr = groupThousands(whole)
            val centsStr = cents.toString().padStart(2, '0')
            "$wholeStr.$centsStr"
        }

        return when (currency.uppercase()) {
            "EUR", "USD", "GBP" -> "$sign$symbol$formattedNumber"
            else -> "$sign$formattedNumber $symbol"
        }
    }

    private fun groupThousands(value: Long): String {
        val s = value.toString()
        if (s.length <= 3) return s
        val sb = StringBuilder(s.length + s.length / 3)
        val firstGroup = s.length % 3
        if (firstGroup > 0) {
            sb.append(s, 0, firstGroup)
            if (s.length > firstGroup) sb.append(',')
        }
        var i = firstGroup
        while (i < s.length) {
            sb.append(s, i, i + 3)
            i += 3
            if (i < s.length) sb.append(',')
        }
        return sb.toString()
    }

    /**
     * Computes exact signed native & base-currency balances for every account using double-entry rules:
     * - INCOME on accountId: +amountMinor
     * - EXPENSE on accountId: -amountMinor
     * - TRANSFER from accountId to transferAccountId: -amountMinor on source, +(transferToAmountMinor ?: amountMinor) on destination
     */
    fun computeAccountBalances(
        accounts: List<AccountEntity>,
        transactions: List<TransactionEntity>,
        baseCurrency: String,
        fxRates: Map<String, Long>,
        upToDateIso: String? = null
    ): List<AccountBalanceSummary> {
        val balanceById = LinkedHashMap<Long, Long>(accounts.size)
        val currencyById = LinkedHashMap<Long, String>(accounts.size)
        for (acc in accounts) {
            balanceById[acc.id] = acc.initialBalanceMinor
            currencyById[acc.id] = acc.currency.uppercase()
        }

        for (tx in transactions) {
            if (upToDateIso != null && tx.dateIso > upToDateIso) continue
            val amt = abs(tx.amountMinor)
            when (tx.type) {
                TransactionType.INCOME -> {
                    val accCur = currencyById[tx.accountId] ?: continue
                    val nativeAmt = convertMinor(amt, tx.currency, accCur, fxRates)
                    balanceById[tx.accountId] = (balanceById[tx.accountId] ?: 0L) + nativeAmt
                }
                TransactionType.EXPENSE -> {
                    val accCur = currencyById[tx.accountId] ?: continue
                    val nativeAmt = convertMinor(amt, tx.currency, accCur, fxRates)
                    balanceById[tx.accountId] = (balanceById[tx.accountId] ?: 0L) - nativeAmt
                }
                TransactionType.TRANSFER -> {
                    val srcCur = currencyById[tx.accountId]
                    if (srcCur != null) {
                        val nativeOut = convertMinor(amt, tx.currency, srcCur, fxRates)
                        balanceById[tx.accountId] = (balanceById[tx.accountId] ?: 0L) - nativeOut
                    }
                    val destId = tx.transferAccountId
                    if (destId != null && balanceById.containsKey(destId)) {
                        val destCur = currencyById[destId] ?: tx.currency
                        val nativeIn = if (tx.transferToAmountMinor != null && tx.transferToAmountMinor >= 0L) {
                            tx.transferToAmountMinor
                        } else {
                            convertMinor(amt, tx.currency, destCur, fxRates)
                        }
                        balanceById[destId] = (balanceById[destId] ?: 0L) + nativeIn
                    }
                }
            }
        }

        return accounts.map { acc ->
            val nativeBal = balanceById[acc.id] ?: acc.initialBalanceMinor
            val baseBal = convertMinor(nativeBal, acc.currency, baseCurrency, fxRates)
            AccountBalanceSummary(
                account = acc,
                nativeBalanceMinor = nativeBal,
                baseBalanceMinor = baseBal
            )
        }
    }

    /**
     * Computes exact monthly income, expense, net cashflow, and savings rate (bps) for a single YearMonth.
     * Transfers are strictly excluded from income/expense cashflow.
     */
    fun computeMonthlyCashflow(
        transactions: List<TransactionEntity>,
        month: YearMonth,
        baseCurrency: String,
        fxRates: Map<String, Long>
    ): MonthlyCashflowPoint {
        val prefix = month.toString() // yyyy-MM
        var incomeMinor = 0L
        var expenseMinor = 0L
        for (tx in transactions) {
            if (!tx.dateIso.startsWith(prefix)) continue
            val amtBase = convertMinor(abs(tx.amountMinor), tx.currency, baseCurrency, fxRates)
            when (tx.type) {
                TransactionType.INCOME -> incomeMinor += amtBase
                TransactionType.EXPENSE -> expenseMinor += amtBase
                TransactionType.TRANSFER -> Unit
            }
        }
        val netMinor = incomeMinor - expenseMinor
        val savingsRateBps = if (incomeMinor <= 0L) {
            0
        } else {
            BigInteger.valueOf(netMinor)
                .multiply(BigInteger.valueOf(10_000L))
                .divide(BigInteger.valueOf(incomeMinor))
                .max(BigInteger.valueOf(-10_000L))
                .min(BigInteger.valueOf(10_000L))
                .toInt()
        }
        return MonthlyCashflowPoint(
            yearMonth = month,
            label = month.month.name.take(3).lowercase().replaceFirstChar { it.uppercase() },
            incomeBaseMinor = incomeMinor,
            expenseBaseMinor = expenseMinor,
            netCashflowBaseMinor = netMinor,
            savingsRateBps = savingsRateBps
        )
    }

    /**
     * Evaluates Category Envelope Budgets for [month] with pace & overspend alerts.
     */
    fun evaluateCategoryBudgets(
        categories: List<CategoryEntity>,
        transactions: List<TransactionEntity>,
        month: YearMonth,
        today: LocalDate,
        baseCurrency: String,
        fxRates: Map<String, Long>
    ): List<CategoryBudgetSummary> {
        val prefix = month.toString()
        val spentByCategory = HashMap<String, Long>()
        for (tx in transactions) {
            if (tx.type != TransactionType.EXPENSE) continue
            if (!tx.dateIso.startsWith(prefix)) continue
            val amtBase = convertMinor(abs(tx.amountMinor), tx.currency, baseCurrency, fxRates)
            spentByCategory[tx.categoryId] = (spentByCategory[tx.categoryId] ?: 0L) + amtBase
        }

        val daysInMonth = month.lengthOfMonth()
        val elapsedDays = when {
            YearMonth.from(today) == month -> today.dayOfMonth.coerceIn(1, daysInMonth)
            YearMonth.from(today).isAfter(month) -> daysInMonth
            else -> 1
        }
        val elapsedBps = (elapsedDays * 10_000) / daysInMonth

        return categories
            .filter { it.type == TransactionType.EXPENSE }
            .mapNotNull { cat ->
                val spent = spentByCategory[cat.id] ?: 0L
                val budget = cat.monthlyBudgetMinor.coerceAtLeast(0L)
                if (budget == 0L && spent == 0L) return@mapNotNull null

                val remaining = budget - spent
                val projected = if (elapsedDays > 0) {
                    BigInteger.valueOf(spent)
                        .multiply(BigInteger.valueOf(daysInMonth.toLong()))
                        .divide(BigInteger.valueOf(elapsedDays.toLong()))
                        .min(BigInteger.valueOf(Long.MAX_VALUE))
                        .toLong()
                } else spent

                val usedBps = if (budget <= 0L) {
                    0
                } else {
                    BigInteger.valueOf(spent)
                        .multiply(BigInteger.valueOf(10_000L))
                        .divide(BigInteger.valueOf(budget))
                        .max(BigInteger.ZERO)
                        .min(BigInteger.valueOf(999_999L))
                        .toInt()
                }

                val status = when {
                    budget <= 0L -> BudgetStatus.NO_BUDGET
                    spent > budget -> BudgetStatus.OVERSPENT
                    // Fast pace if spending is running >= 12 percentage points ahead of calendar elapsed time
                    // AND projected month-end spend exceeds budget (ignoring day 1-2 noise under 25%)
                    usedBps >= 2500 && usedBps > elapsedBps + 1200 && projected > budget -> BudgetStatus.FAST_PACE
                    else -> BudgetStatus.ON_TRACK
                }

                CategoryBudgetSummary(
                    category = cat,
                    spentBaseMinor = spent,
                    budgetBaseMinor = budget,
                    remainingBaseMinor = remaining,
                    projectedMonthEndMinor = projected,
                    usedBps = usedBps,
                    status = status
                )
            }
            .sortedWith(
                compareBy<CategoryBudgetSummary> {
                    when (it.status) {
                        BudgetStatus.OVERSPENT -> 0
                        BudgetStatus.FAST_PACE -> 1
                        BudgetStatus.ON_TRACK -> 2
                        BudgetStatus.NO_BUDGET -> 3
                    }
                }.thenByDescending { it.spentBaseMinor }
            )
    }

    /**
     * Builds the full dashboard snapshot (balances, Net Worth, 6-month cashflow & net worth history, budgets).
     */
    fun buildOverview(
        accounts: List<AccountEntity>,
        categories: List<CategoryEntity>,
        transactions: List<TransactionEntity>,
        fxRatesList: List<FxRateEntity>,
        baseCurrency: String = "EUR",
        today: LocalDate = LocalDate.now(),
        monthsHistory: Int = 6
    ): LedgerOverviewSnapshot {
        val fxRates = buildFxMap(fxRatesList)
        val balances = computeAccountBalances(accounts, transactions, baseCurrency, fxRates)

        var totalAssets = 0L
        var totalLiabilities = 0L
        for (b in balances) {
            if (!b.account.includeInNetWorth) continue
            if (b.baseBalanceMinor >= 0L) {
                totalAssets += b.baseBalanceMinor
            } else {
                totalLiabilities += abs(b.baseBalanceMinor)
            }
        }
        val netWorth = totalAssets - totalLiabilities

        val currentYm = YearMonth.from(today)
        val historyCount = monthsHistory.coerceIn(1, 24)
        val cashflowHistory = (historyCount - 1 downTo 0).map { back ->
            computeMonthlyCashflow(transactions, currentYm.minusMonths(back.toLong()), baseCurrency, fxRates)
        }
        val currentMonthCashflow = cashflowHistory.last()

        val netWorthHistory = (historyCount - 1 downTo 0).map { back ->
            val ym = currentYm.minusMonths(back.toLong())
            val cutoffDate = if (back == 0) today else ym.atEndOfMonth()
            val histBalances = computeAccountBalances(
                accounts = accounts,
                transactions = transactions,
                baseCurrency = baseCurrency,
                fxRates = fxRates,
                upToDateIso = cutoffDate.toString()
            )
            var a = 0L
            var l = 0L
            for (hb in histBalances) {
                if (!hb.account.includeInNetWorth) continue
                if (hb.baseBalanceMinor >= 0L) a += hb.baseBalanceMinor else l += abs(hb.baseBalanceMinor)
            }
            NetWorthPoint(
                dateIso = cutoffDate.toString(),
                label = ym.month.name.take(3).lowercase().replaceFirstChar { it.uppercase() },
                netWorthBaseMinor = a - l,
                assetsBaseMinor = a,
                liabilitiesBaseMinor = l
            )
        }

        val categoryBudgets = evaluateCategoryBudgets(
            categories = categories,
            transactions = transactions,
            month = currentYm,
            today = today,
            baseCurrency = baseCurrency,
            fxRates = fxRates
        )

        val categorySpendBreakdown = categoryBudgets
            .filter { it.spentBaseMinor > 0L }
            .sortedByDescending { it.spentBaseMinor }
            .map { it.category to it.spentBaseMinor }

        return LedgerOverviewSnapshot(
            baseCurrency = baseCurrency.uppercase(),
            totalAssetsBaseMinor = totalAssets,
            totalLiabilitiesBaseMinor = totalLiabilities,
            netWorthBaseMinor = netWorth,
            currentMonthCashflow = currentMonthCashflow,
            monthlyCashflowHistory = cashflowHistory,
            netWorthHistory = netWorthHistory,
            accountBalances = balances,
            categoryBudgets = categoryBudgets,
            categorySpendBreakdown = categorySpendBreakdown
        )
    }
}
