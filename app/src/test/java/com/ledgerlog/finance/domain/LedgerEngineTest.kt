package com.ledgerlog.finance.domain

import com.ledgerlog.finance.data.local.AccountEntity
import com.ledgerlog.finance.data.local.FxRateEntity
import com.ledgerlog.finance.data.local.TransactionEntity
import com.ledgerlog.finance.data.model.AccountType
import com.ledgerlog.finance.data.model.BudgetStatus
import com.ledgerlog.finance.data.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class LedgerEngineTest {

    @Test
    fun `exact minor-unit parsing handles European commas, US dots, symbols and avoids float drift`() {
        assertEquals(1999L, LedgerEngine.parseMajorToMinor("19.99"))
        assertEquals(1250L, LedgerEngine.parseMajorToMinor("12,50"))
        assertEquals(123456L, LedgerEngine.parseMajorToMinor("1 234,56"))
        assertEquals(123456L, LedgerEngine.parseMajorToMinor("1.234,56"))
        assertEquals(123456L, LedgerEngine.parseMajorToMinor("1,234.56"))
        assertEquals(-4590L, LedgerEngine.parseMajorToMinor("-€45.90"))
        assertEquals(1200L, LedgerEngine.parseMajorToMinor("12"))
        assertEquals(99999999999L, LedgerEngine.parseMajorToMinor("999999999.99"))
        assertNull(LedgerEngine.parseMajorToMinor(""))
        assertNull(LedgerEngine.parseMajorToMinor("abc"))
    }

    @Test
    fun `exact integer FX conversion preserves identity and rounds half-up accurately`() {
        val fx = LedgerEngine.buildFxMap(
            listOf(
                FxRateEntity("EUR", 1_000_000L),
                FxRateEntity("USD", 920_000L),
                FxRateEntity("GBP", 1_170_000L)
            )
        )
        // Same currency: zero drift even for huge values
        assertEquals(123_456_789L, LedgerEngine.convertMinor(123_456_789L, "EUR", "EUR", fx))
        // $100.00 -> €92.00
        assertEquals(9_200L, LedgerEngine.convertMinor(10_000L, "USD", "EUR", fx))
        // -$50.00 -> -€46.00
        assertEquals(-4_600L, LedgerEngine.convertMinor(-5_000L, "USD", "EUR", fx))
        // £100.00 -> €117.00
        assertEquals(11_700L, LedgerEngine.convertMinor(10_000L, "GBP", "EUR", fx))
        // €92.00 -> $100.00
        assertEquals(10_000L, LedgerEngine.convertMinor(9_200L, "EUR", "USD", fx))
    }

    @Test
    fun `double-entry balances, cross-currency transfer, and loan payoff preserve exact Net Worth`() {
        val checking = AccountEntity(id = 1L, name = "Checking", type = AccountType.CHECKING, currency = "EUR", initialBalanceMinor = 200_000L)
        val usdAcc = AccountEntity(id = 2L, name = "Revolut USD", type = AccountType.CHECKING, currency = "USD", initialBalanceMinor = 10_000L)
        val loan = AccountEntity(id = 3L, name = "Loan", type = AccountType.LOAN, currency = "EUR", initialBalanceMinor = -100_000L)
        val accounts = listOf(checking, usdAcc, loan)
        val fx = LedgerEngine.defaultFxRates()
        val categories = LedgerEngine.defaultCategories()

        val txs = listOf(
            // Income +€3,000
            TransactionEntity(1, 1L, null, null, "salary", TransactionType.INCOME, 300_000L, "EUR", "2026-05-01", 1000L, "Employer"),
            // Expense -€500
            TransactionEntity(2, 1L, null, null, "groceries", TransactionType.EXPENSE, 50_000L, "EUR", "2026-05-05", 2000L, "Rimi"),
            // Loan payoff transfer €400 from Checking -> Loan (Net Worth unchanged, cashflow unaffected!)
            TransactionEntity(3, 1L, 3L, null, "transfer", TransactionType.TRANSFER, 40_000L, "EUR", "2026-05-06", 3000L, "Loan Payoff"),
            // Cross-currency transfer €92.00 -> $100.00
            TransactionEntity(4, 1L, 2L, 10_000L, "transfer", TransactionType.TRANSFER, 9_200L, "EUR", "2026-05-07", 4000L, "FX Transfer")
        )

        val overview = LedgerEngine.buildOverview(
            accounts = accounts,
            categories = categories,
            transactions = txs,
            fxRatesList = fx,
            baseCurrency = "EUR",
            today = LocalDate.of(2026, 5, 15)
        )

        val balById = overview.accountBalances.associateBy { it.account.id }
        // Checking: 2000 + 3000 - 500 - 400 - 92 = 4008.00 EUR
        assertEquals(400_800L, balById[1L]!!.nativeBalanceMinor)
        // Revolut USD: 100 + 100 = 200.00 USD -> €184.00
        assertEquals(20_000L, balById[2L]!!.nativeBalanceMinor)
        assertEquals(18_400L, balById[2L]!!.baseBalanceMinor)
        // Loan: -1000 + 400 = -600.00 EUR
        assertEquals(-60_000L, balById[3L]!!.nativeBalanceMinor)

        // Assets = 4008 + 184 = 4192.00; Liabilities = 600.00; Net Worth = 3592.00
        assertEquals(419_200L, overview.totalAssetsBaseMinor)
        assertEquals(60_000L, overview.totalLiabilitiesBaseMinor)
        assertEquals(359_200L, overview.netWorthBaseMinor)

        // Monthly cashflow strictly excludes transfers! Income = 3000, Expense = 500, Net = +2500, Savings Rate = 83.33%
        assertEquals(300_000L, overview.currentMonthCashflow.incomeBaseMinor)
        assertEquals(50_000L, overview.currentMonthCashflow.expenseBaseMinor)
        assertEquals(250_000L, overview.currentMonthCashflow.netCashflowBaseMinor)
        assertEquals(8333, overview.currentMonthCashflow.savingsRateBps)
    }

    @Test
    fun `category envelope budgets classify ON_TRACK, FAST_PACE, and OVERSPENT accurately`() {
        val cats = LedgerEngine.defaultCategories().map {
            when (it.id) {
                "groceries" -> it.copy(monthlyBudgetMinor = 40_000L) // €400
                "dining" -> it.copy(monthlyBudgetMinor = 10_000L)    // €100
                "utilities" -> it.copy(monthlyBudgetMinor = 15_000L) // €150
                else -> it
            }
        }
        val today = LocalDate.of(2026, 5, 10) // 10/31 = 32.2% of month elapsed
        val txs = listOf(
            // Groceries: €100 / €400 (25% vs 32% elapsed) -> ON_TRACK
            TransactionEntity(1, 1L, null, null, "groceries", TransactionType.EXPENSE, 10_000L, "EUR", "2026-05-05", 1L, "Rimi"),
            // Dining: €70 / €100 (70% vs 32% elapsed, projected €217) -> FAST_PACE
            TransactionEntity(2, 1L, null, null, "dining", TransactionType.EXPENSE, 7_000L, "EUR", "2026-05-08", 2L, "Wolt"),
            // Utilities: €165 / €150 -> OVERSPENT
            TransactionEntity(3, 1L, null, null, "utilities", TransactionType.EXPENSE, 16_500L, "EUR", "2026-05-09", 3L, "Elektrum")
        )

        val budgets = LedgerEngine.evaluateCategoryBudgets(
            categories = cats,
            transactions = txs,
            month = YearMonth.of(2026, 5),
            today = today,
            baseCurrency = "EUR",
            fxRates = LedgerEngine.buildFxMap(emptyList())
        ).associateBy { it.category.id }

        assertEquals(BudgetStatus.ON_TRACK, budgets["groceries"]!!.status)
        assertEquals(BudgetStatus.FAST_PACE, budgets["dining"]!!.status)
        assertEquals(BudgetStatus.OVERSPENT, budgets["utilities"]!!.status)
        assertEquals(-1_500L, budgets["utilities"]!!.remainingBaseMinor)
    }

    @Test
    fun `privacy mask hides amounts cleanly and demo dataset generates valid multi-month ledger`() {
        assertEquals("€••••", LedgerEngine.formatMinor(123_456L, "EUR", masked = true))
        assertEquals("€1,234.56", LedgerEngine.formatMinor(123_456L, "EUR", masked = false))
        assertEquals("-€45.05", LedgerEngine.formatMinor(-4_505L, "EUR", masked = false))

        val demo = DemoDatasetGenerator.generate(LocalDate.of(2026, 5, 18))
        assertTrue(demo.accounts.size >= 5)
        assertTrue(demo.transactions.size >= 80)
        assertEquals(3, demo.pendingDrafts.size)

        val subs = SubscriptionBloodhoundEngine.analyze(
            transactions = demo.transactions,
            pinnedBills = demo.recurringBills,
            fxRatesList = demo.fxRates,
            baseCurrency = "EUR",
            today = LocalDate.of(2026, 5, 18)
        )
        assertTrue("Demo must trigger Spotify price creep alert", subs.priceCreepAlerts.any { it.displayName.contains("Spotify", ignoreCase = true) })
    }
}
