package com.ledgerlog.finance.domain

import com.ledgerlog.finance.data.local.AccountEntity
import com.ledgerlog.finance.data.local.CategoryEntity
import com.ledgerlog.finance.data.local.FxRateEntity
import com.ledgerlog.finance.data.local.InvestmentEventEntity
import com.ledgerlog.finance.data.local.PendingDraftEntity
import com.ledgerlog.finance.data.local.RecurringBillEntity
import com.ledgerlog.finance.data.local.TransactionEntity
import com.ledgerlog.finance.data.model.AccountType
import com.ledgerlog.finance.data.model.DraftStatus
import com.ledgerlog.finance.data.model.InvestmentEventType
import com.ledgerlog.finance.data.model.SubscriptionCadence
import com.ledgerlog.finance.data.model.TransactionSource
import com.ledgerlog.finance.data.model.TransactionType
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset

data class DemoHouseholdBundle(
    val accounts: List<AccountEntity>,
    val categories: List<CategoryEntity>,
    val fxRates: List<FxRateEntity>,
    val transactions: List<TransactionEntity>,
    val investmentEvents: List<InvestmentEventEntity>,
    val pendingDrafts: List<PendingDraftEntity>,
    val recurringBills: List<RecurringBillEntity>
)

/**
 * Generates a realistic 6-Month Baltic Household Demo Dataset (exact integer minor units):
 * - Swedbank Checking (EUR), SEB Savings (EUR), Ieguldījumu konts ETF (EUR), Revolut Multi-Currency (USD),
 *   Cash Wallet (EUR), and Home Renovation Loan (-EUR)
 * - 6 months of salary, rent/utilities, groceries, fuel, dining, transfers, and subscriptions
 * - Spotify Premium price creep (+25.0%: €7.99 -> €9.99) so Subscription Bloodhound flags it immediately
 * - Latvian Ieguldījumu konts contributions + VWCE/IWDA lots + partial sale + dividend for side-by-side FIFO vs LV tax comparison
 * - 3 localized EN/LV pending bank push drafts ready for 1-tap Approve / Dismiss
 */
object DemoDatasetGenerator {

    fun generate(today: LocalDate = LocalDate.now()): DemoHouseholdBundle {
        val nowMs = today.atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

        val accSwedbank = AccountEntity(
            id = 1L,
            name = "Swedbank Checking",
            type = AccountType.CHECKING,
            currency = "EUR",
            initialBalanceMinor = 215_000L, // €2,150.00 starting 6 months ago
            iban = "LV87HABA0551012345678",
            institution = "Swedbank LV",
            includeInNetWorth = true,
            createdAtMs = nowMs
        )
        val accSebSavings = AccountEntity(
            id = 2L,
            name = "SEB Emergency Fund",
            type = AccountType.SAVINGS,
            currency = "EUR",
            initialBalanceMinor = 750_000L, // €7,500.00
            iban = "LV86UNLA0050019876543",
            institution = "SEB LV",
            includeInNetWorth = true,
            createdAtMs = nowMs
        )
        val accInvest = AccountEntity(
            id = 3L,
            name = "Ieguldījumu konts (ETF)",
            type = AccountType.INVESTMENT,
            currency = "EUR",
            initialBalanceMinor = 2_100_000L, // €21,000.00
            iban = "LV56HABA0551099887766",
            institution = "Swedbank / IBKR",
            includeInNetWorth = true,
            createdAtMs = nowMs
        )
        val accRevolutUsd = AccountEntity(
            id = 4L,
            name = "Revolut USD",
            type = AccountType.CHECKING,
            currency = "USD",
            initialBalanceMinor = 84_000L, // $840.00
            iban = "LT853250098765432101",
            institution = "Revolut",
            includeInNetWorth = true,
            createdAtMs = nowMs
        )
        val accCash = AccountEntity(
            id = 5L,
            name = "Cash Wallet",
            type = AccountType.CASH,
            currency = "EUR",
            initialBalanceMinor = 18_500L, // €185.00
            institution = "Cash",
            includeInNetWorth = true,
            createdAtMs = nowMs
        )
        val accLoan = AccountEntity(
            id = 6L,
            name = "Home Renovation Loan",
            type = AccountType.LOAN,
            currency = "EUR",
            initialBalanceMinor = -540_000L, // -€5,400.00 debt
            institution = "SEB LV",
            includeInNetWorth = true,
            createdAtMs = nowMs
        )

        val accounts = listOf(accSwedbank, accSebSavings, accInvest, accRevolutUsd, accCash, accLoan)

        // Default categories with realistic monthly Baltic household envelope budgets
        val budgetMap = mapOf(
            "groceries" to 42_000L,      // €420
            "housing" to 80_000L,        // €800
            "utilities" to 15_000L,      // €150
            "transport" to 14_000L,      // €140
            "dining" to 14_000L,         // €140
            "subscriptions" to 8_500L,   // €85
            "health" to 6_000L,          // €60
            "shopping" to 15_000L        // €150
        )
        val categories = LedgerEngine.defaultCategories().map { cat ->
            cat.copy(monthlyBudgetMinor = budgetMap[cat.id] ?: 0L)
        }
        val fxRates = LedgerEngine.defaultFxRates(nowMs)

        val txs = mutableListOf<TransactionEntity>()
        val invEvents = mutableListOf<InvestmentEventEntity>()

        fun epochFor(d: LocalDate, hour: Int = 11): Long =
            d.atTime(hour, 15).toInstant(ZoneOffset.UTC).toEpochMilli()

        fun addTx(
            date: LocalDate,
            accountId: Long,
            type: TransactionType,
            amountMinor: Long,
            currency: String,
            categoryId: String,
            merchant: String,
            reference: String = "",
            transferAccountId: Long? = null,
            source: TransactionSource = TransactionSource.DEMO
        ) {
            if (date.isAfter(today)) return
            val dateIso = date.toString()
            val hash = BankImportEngine.computeDedupHash(dateIso, type, amountMinor, currency, merchant, "$accountId:$reference")
            txs.add(
                TransactionEntity(
                    accountId = accountId,
                    transferAccountId = transferAccountId,
                    categoryId = categoryId,
                    type = type,
                    amountMinor = amountMinor,
                    currency = currency,
                    dateIso = dateIso,
                    timestampMs = epochFor(date),
                    merchant = merchant,
                    reference = reference,
                    source = source,
                    dedupHash = hash
                )
            )
        }

        val currentYm = YearMonth.from(today)

        // Seed opening investment lot 10 months ago so FIFO/LIFO shows clear capital gain vs Ieguldijumu konts deferral
        val seedDate = today.minusMonths(10)
        invEvents.add(
            InvestmentEventEntity(
                accountId = accInvest.id,
                dateIso = seedDate.toString(),
                timestampMs = epochFor(seedDate, 9),
                eventType = InvestmentEventType.CONTRIBUTION,
                ticker = "CASH",
                totalAmountMinor = 1_500_000L, // €15,000 contributed
                currency = "EUR",
                isInvestmentAccount = true,
                notes = "Initial ETF funding"
            )
        )
        invEvents.add(
            InvestmentEventEntity(
                accountId = accInvest.id,
                dateIso = seedDate.plusDays(1).toString(),
                timestampMs = epochFor(seedDate.plusDays(1), 10),
                eventType = InvestmentEventType.BUY,
                ticker = "VWCE",
                quantityMicros = 120_000_000L, // 120.0 shares @ €105.00
                totalAmountMinor = 1_260_000L,
                feeMinor = 300L,
                currency = "EUR",
                isInvestmentAccount = true,
                notes = "Core All-World ETF"
            )
        )

        for (mBack in 5 downTo 0) {
            val ym = currentYm.minusMonths(mBack.toLong())
            fun clampDay(day: Int): LocalDate = ym.atDay(day.coerceAtMost(ym.lengthOfMonth()))

            // 1. Salary (1st of month)
            addTx(clampDay(1), accSwedbank.id, TransactionType.INCOME, 315_000L, "EUR", "salary", "SIA Baltic Software", "Alga ${ym}", source = TransactionSource.IMPORT_CAMT053)

            // Occasional freelance consulting (every 2 months)
            if (mBack % 2 == 1) {
                addTx(clampDay(14), accSwedbank.id, TransactionType.INCOME, 42_000L, "EUR", "freelance", "Nordic Cloud OÜ", "Invoice #2026-${6 - mBack}", source = TransactionSource.IMPORT_CAMT053)
            }

            // 2. Rent & Utilities
            addTx(clampDay(2), accSwedbank.id, TransactionType.EXPENSE, 78_000L, "EUR", "housing", "Rīgas Namu Pārvaldnieks", "Dzīvokļa īre ${ym}", source = TransactionSource.IMPORT_CAMT053)
            val elecMinor = 8_200L + (mBack * 350L) // seasonal electricity ~€82–€99
            addTx(clampDay(5), accSwedbank.id, TransactionType.EXPENSE, elecMinor, "EUR", "utilities", "Elektrum Latvija", "Elektrība ${ym}", source = TransactionSource.IMPORT_CAMT053)
            addTx(clampDay(6), accSwedbank.id, TransactionType.EXPENSE, 2_490L, "EUR", "utilities", "Tet Fiber", "Optiskais internets ${ym}", source = TransactionSource.IMPORT_CAMT053)

            // 3. Monthly Savings, Investment & Loan Payoff Transfers (double-entry!)
            addTx(clampDay(3), accSwedbank.id, TransactionType.TRANSFER, 30_000L, "EUR", "transfer", "Transfer to SEB Emergency", "Monthly reserve", transferAccountId = accSebSavings.id)
            addTx(clampDay(4), accSwedbank.id, TransactionType.TRANSFER, 55_000L, "EUR", "transfer", "Ieguldījumu konts DCA", "Monthly ETF contribution", transferAccountId = accInvest.id)
            addTx(clampDay(7), accSwedbank.id, TransactionType.TRANSFER, 22_000L, "EUR", "transfer", "Home Loan Payment", "Principal reduction", transferAccountId = accLoan.id)

            // Investment DCA contribution + ETF buy
            val dcaDate = clampDay(4)
            if (!dcaDate.isAfter(today)) {
                invEvents.add(
                    InvestmentEventEntity(
                        accountId = accInvest.id,
                        dateIso = dcaDate.toString(),
                        timestampMs = epochFor(dcaDate, 10),
                        eventType = InvestmentEventType.CONTRIBUTION,
                        ticker = "CASH",
                        totalAmountMinor = 55_000L,
                        currency = "EUR",
                        isInvestmentAccount = true,
                        notes = "Monthly DCA"
                    )
                )
                invEvents.add(
                    InvestmentEventEntity(
                        accountId = accInvest.id,
                        dateIso = dcaDate.toString(),
                        timestampMs = epochFor(dcaDate, 11),
                        eventType = InvestmentEventType.BUY,
                        ticker = "VWCE",
                        quantityMicros = 4_500_000L, // 4.5 shares
                        totalAmountMinor = 54_700L,
                        feeMinor = 150L,
                        currency = "EUR",
                        isInvestmentAccount = true,
                        notes = "Auto-invest VWCE"
                    )
                )
            }

            // 4. Recurring Subscriptions (Spotify always bills on day 10; latest billed cycle has +25% price creep €7.99 -> €9.99!)
            val spotifyCreepMonthBack = if (today.dayOfMonth >= 10) 0 else 1
            val spotifyMinor = if (mBack == spotifyCreepMonthBack) 999L else 799L
            addTx(clampDay(10), accSwedbank.id, TransactionType.EXPENSE, spotifyMinor, "EUR", "subscriptions", "Spotify Premium", "SPOTIFY *EU${6 - mBack}", source = TransactionSource.IMPORT_CAMT053)
            addTx(clampDay(12), accSwedbank.id, TransactionType.EXPENSE, 1_199L, "EUR", "subscriptions", "Netflix", "NETFLIX.COM", source = TransactionSource.IMPORT_CAMT053)
            addTx(clampDay(8), accSwedbank.id, TransactionType.EXPENSE, 4_900L, "EUR", "subscriptions", "MyFitness Riga", "Gym membership", source = TransactionSource.IMPORT_CAMT053)
            addTx(clampDay(15), accSwedbank.id, TransactionType.EXPENSE, 299L, "EUR", "subscriptions", "iCloud+", "APPLE.COM/BILL", source = TransactionSource.IMPORT_CAMT053)
            addTx(clampDay(16), accRevolutUsd.id, TransactionType.EXPENSE, 400L, "USD", "subscriptions", "GitHub Pro", "GITHUB.COM", source = TransactionSource.IMPORT_CSV)

            // 5. Weekly Groceries (Rimi / Maxima / Lidl)
            val groceryDays = listOf(3, 9, 16, 23, 27)
            val groceryAmounts = listOf(8_450L, 9_120L, 7_890L, 8_640L, 6_950L)
            val groceryMerchants = listOf("Rimi Hyper Riga", "Maxima XXX", "Lidl Latvija", "Rimi Hyper Riga", "Barbora.lv")
            for (idx in groceryDays.indices) {
                addTx(
                    clampDay(groceryDays[idx]),
                    accSwedbank.id,
                    TransactionType.EXPENSE,
                    groceryAmounts[idx] + ((mBack * 130L) % 600L),
                    "EUR",
                    "groceries",
                    groceryMerchants[idx],
                    source = TransactionSource.IMPORT_CAMT053
                )
            }

            // 6. Transport, Dining, Health & Shopping
            addTx(clampDay(6), accSwedbank.id, TransactionType.EXPENSE, 6_450L, "EUR", "transport", "Circle K Riga", "Miles95 fuel")
            addTx(clampDay(19), accSwedbank.id, TransactionType.EXPENSE, 5_820L, "EUR", "transport", "Neste Latvija", "Fuel")
            addTx(clampDay(11), accCash.id, TransactionType.EXPENSE, 1_850L, "EUR", "dining", "Rocket Bean Coffee", "Lunch & coffee")
            addTx(clampDay(21), accSwedbank.id, TransactionType.EXPENSE, 4_650L, "EUR", "dining", "Lido Atpūtas centrs", "Family dinner")
            if (mBack == 0) {
                // Make current month dining slightly over budget / fast-pace so budget alerts shine
                addTx(clampDay(minOf(today.dayOfMonth, 14)), accSwedbank.id, TransactionType.EXPENSE, 9_800L, "EUR", "dining", "Wolt Riga", "Dinner delivery")
            }
            if (mBack % 2 == 0) {
                addTx(clampDay(13), accSwedbank.id, TransactionType.EXPENSE, 3_420L, "EUR", "health", "Apotheka Riga", "Vitamins & pharmacy")
            }
            addTx(clampDay(18), accSwedbank.id, TransactionType.EXPENSE, 8_900L, "EUR", "shopping", "IKEA Rīga", "Home supplies")
        }

        // Rebalance partial ETF sale + dividend inside Ieguldijumu konts (demonstrates €0 LV tax vs FIFO tax!)
        val sellDate = today.minusDays(22)
        invEvents.add(
            InvestmentEventEntity(
                accountId = accInvest.id,
                dateIso = sellDate.toString(),
                timestampMs = epochFor(sellDate, 14),
                eventType = InvestmentEventType.SELL,
                ticker = "VWCE",
                quantityMicros = 30_000_000L, // Sold 30 shares @ €132 = €3,960 (cost €3,150 -> €810 gain!)
                totalAmountMinor = 396_000L,
                feeMinor = 300L,
                currency = "EUR",
                isInvestmentAccount = true,
                notes = "Rebalance inside Ieguldījumu konts (tax-deferred)"
            )
        )
        invEvents.add(
            InvestmentEventEntity(
                accountId = accInvest.id,
                dateIso = today.minusDays(15).toString(),
                timestampMs = epochFor(today.minusDays(15), 15),
                eventType = InvestmentEventType.DIVIDEND,
                ticker = "IWDA",
                totalAmountMinor = 14_500L, // €145.00 dividend
                currency = "EUR",
                isInvestmentAccount = true,
                notes = "Quarterly ETF distribution"
            )
        )
        invEvents.add(
            InvestmentEventEntity(
                accountId = accInvest.id,
                dateIso = today.minusDays(10).toString(),
                timestampMs = epochFor(today.minusDays(10), 16),
                eventType = InvestmentEventType.WITHDRAWAL,
                ticker = "CASH",
                totalAmountMinor = 200_000L, // €2,000 withdrawn (still well below cumulative contributions -> €0 LV tax!)
                currency = "EUR",
                isInvestmentAccount = true,
                notes = "Partial cash withdrawal (within contribution basis)"
            )
        )

        // 3 Realistic Pending Bank Push Drafts (EN + LV Swedbank, Revolut, Google Wallet)
        val draft1 = NotificationDraftParser.parse(
            packageName = "lv.swedbank.mobile",
            title = "Swedbank",
            text = "Maksājums ar karti: -16.45 EUR, RIMI MINI BRIVIBAS, RIGA. Pieejamais atlikums: 2840.20 EUR",
            timestampMs = nowMs - 3_600_000L
        )
        val draft2 = NotificationDraftParser.parse(
            packageName = "com.revolut.revolut",
            title = "Revolut",
            text = "Spent €12.80 at Bolt Riga",
            timestampMs = nowMs - 7_200_000L
        )
        val draft3 = NotificationDraftParser.parse(
            packageName = "com.google.android.apps.walletnfcrel",
            title = "Rocket Bean Roastery",
            text = "€6.90 with Visa •••• 4821",
            timestampMs = nowMs - 10_800_000L
        )
        val pendingDrafts = listOfNotNull(draft1, draft2, draft3)

        val pinnedBills = listOf(
            RecurringBillEntity(
                merchantNormalized = "octa car insurance",
                displayName = "OCTA Car Insurance",
                expectedAmountMinor = 11_800L,
                currency = "EUR",
                cadence = SubscriptionCadence.ANNUAL,
                nextDueDateIso = today.plusDays(19).toString(),
                categoryId = "transport",
                active = true,
                notes = "Annual policy renewal"
            )
        )

        return DemoHouseholdBundle(
            accounts = accounts,
            categories = categories,
            fxRates = fxRates,
            transactions = txs,
            investmentEvents = invEvents,
            pendingDrafts = pendingDrafts,
            recurringBills = pinnedBills
        )
    }
}
