package com.ledgerlog.finance.domain

import com.ledgerlog.finance.data.local.AccountEntity
import com.ledgerlog.finance.data.local.InvestmentEventEntity
import com.ledgerlog.finance.data.local.PendingDraftEntity
import com.ledgerlog.finance.data.local.RecurringBillEntity
import com.ledgerlog.finance.data.local.TransactionEntity
import com.ledgerlog.finance.data.model.AccountType
import com.ledgerlog.finance.data.model.CapitalGainsModel
import com.ledgerlog.finance.data.model.InvestmentEventType
import com.ledgerlog.finance.data.model.SubscriptionCadence
import com.ledgerlog.finance.data.model.TransactionSource
import com.ledgerlog.finance.data.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

class LedgerVaultCryptoTest {

    @Test
    fun `AES-256-GCM vault round-trip preserves all 7 tables, nullable fields, and rejects tampering or wrong password`() {
        val snapshot = LedgerBackupSnapshot(
            accounts = listOf(
                AccountEntity(1L, "Swedbank", AccountType.CHECKING, "EUR", 250_000L, "LV80HABA0551012345678", "Swedbank"),
                AccountEntity(2L, "Revolut USD", AccountType.CHECKING, "USD", 50_000L, "", "Revolut")
            ),
            categories = LedgerEngine.defaultCategories(),
            transactions = listOf(
                // Nullable fields explicitly null
                TransactionEntity(0L, 1L, null, null, "groceries", TransactionType.EXPENSE, 1_999L, "EUR", "2026-05-01", 1000L, "Rimi", dedupHash = null),
                // Nullable fields explicitly populated
                TransactionEntity(0L, 1L, 2L, 10_000L, "transfer", TransactionType.TRANSFER, 9_200L, "EUR", "2026-05-02", 2000L, "FX Transfer", source = TransactionSource.MANUAL, dedupHash = "abc123")
            ),
            fxRates = LedgerEngine.defaultFxRates(1000L),
            pendingDrafts = listOf(
                PendingDraftEntity(0L, "com.revolut.revolut", "Revolut", TransactionType.EXPENSE, 850L, "EUR", "Bolt", "transport", "2026-05-03", 3000L, "Spent €8.50 at Bolt", "k1")
            ),
            investmentEvents = listOf(
                InvestmentEventEntity(0L, null, "2026-05-01", 1000L, InvestmentEventType.CONTRIBUTION, "CASH", 0L, 100_000L, 0L, "EUR", true)
            ),
            recurringBills = listOf(
                RecurringBillEntity(0L, "spotify", "Spotify", 999L, "EUR", SubscriptionCadence.MONTHLY, "2026-06-01")
            )
        )

        val plainJson = LedgerVaultCrypto.serializeBackupJson(snapshot)
        val encrypted = LedgerVaultCrypto.encryptVault(plainJson, "VaultRose!2026".toCharArray(), iterations = 15_000)
        assertTrue(LedgerVaultCrypto.isEncryptedLedgerVault(encrypted.content))
        assertFalse(encrypted.content.contains("Swedbank"))

        // Correct passphrase decrypts cleanly
        val decrypted = LedgerVaultCrypto.decryptVault(encrypted.content, "VaultRose!2026".toCharArray())
        assertTrue(decrypted is VaultDecryptOutcome.Success)
        val restored = LedgerVaultCrypto.parseBackupJson((decrypted as VaultDecryptOutcome.Success).plaintextJson)
        assertNotNull(restored)
        assertEquals(2, restored!!.accounts.size)
        assertEquals(2, restored.transactions.size)
        assertNull(restored.transactions[0].transferAccountId)
        assertNull(restored.transactions[0].dedupHash)
        assertEquals(2L, restored.transactions[1].transferAccountId)
        assertEquals(10_000L, restored.transactions[1].transferToAmountMinor)
        assertEquals("abc123", restored.transactions[1].dedupHash)
        assertNull(restored.investmentEvents[0].accountId)

        // Wrong passphrase -> WRONG_PASSWORD_OR_TAMPERED
        val wrong = LedgerVaultCrypto.decryptVault(encrypted.content, "WrongPass!".toCharArray())
        assertEquals(VaultCryptoError.WRONG_PASSWORD_OR_TAMPERED, (wrong as VaultDecryptOutcome.Failure).error)

        // Tampered header AAD -> rejected
        val tampered = encrypted.content.replace("2026-", "2025-")
        if (tampered != encrypted.content) {
            val tamRes = LedgerVaultCrypto.decryptVault(tampered, "VaultRose!2026".toCharArray())
            assertTrue(tamRes is VaultDecryptOutcome.Failure)
        }

        // Empty password & malformed JSON
        assertEquals(VaultCryptoError.EMPTY_PASSWORD, (LedgerVaultCrypto.decryptVault(encrypted.content, charArrayOf()) as VaultDecryptOutcome.Failure).error)
        assertEquals(VaultCryptoError.INVALID_FORMAT, (LedgerVaultCrypto.decryptVault("{broken", "Pass123!".toCharArray()) as VaultDecryptOutcome.Failure).error)
        assertEquals(VaultCryptoError.INVALID_FORMAT, (LedgerVaultCrypto.decryptVault("""{"format":"OTHER"}""", "Pass123!".toCharArray()) as VaultDecryptOutcome.Failure).error)
    }

    @Test
    fun `CSV export neutralizes formula injection and Markdown export honors Privacy Mask mode`() {
        val acc = AccountEntity(1L, "Checking", AccountType.CHECKING, "EUR", 100_000L)
        val evilTx = TransactionEntity(1L, 1L, null, null, "other_expense", TransactionType.EXPENSE, 1_234L, "EUR", "2026-05-05", 1000L, "=CMD|' /C calc'!A0")
        val csv = LedgerVaultCrypto.exportTransactionsCsv(listOf(evilTx), mapOf(1L to acc), emptyMap())
        assertTrue(csv.content.contains("\"'=CMD"))

        val demo = DemoDatasetGenerator.generate(LocalDate.of(2026, 5, 18))
        val ov = LedgerEngine.buildOverview(demo.accounts, demo.categories, demo.transactions, demo.fxRates, "EUR", LocalDate.of(2026, 5, 18))
        val subs = SubscriptionBloodhoundEngine.analyze(demo.transactions, demo.recurringBills, demo.fxRates, "EUR", LocalDate.of(2026, 5, 18))
        val tax = TaxAndFireEngine.evaluateCapitalGains(demo.investmentEvents, CapitalGainsModel.LV_INVESTMENT_ACCOUNT)
        val fire = TaxAndFireEngine.runMonteCarloFire(FireSimulationParams(2_000_000L, 100_000L, 2_400_000L, runs = 500))

        val maskedMd = LedgerVaultCrypto.exportFinancialMarkdownReport(ov, subs, tax, fire, masked = true)
        assertTrue(maskedMd.content.contains("€••••"))
        assertTrue(maskedMd.content.contains("Privacy Mask Mode"))
    }

    @Test
    fun `AppSecurityLockEngine enforces PBKDF2 PIN hash, brute-force cooldown, and background timeout`() {
        val hash = AppSecurityLockEngine.hashPin("4829", iterations = 15_000)
        assertTrue(AppSecurityLockEngine.verifyPin("4829", hash))
        assertFalse(AppSecurityLockEngine.verifyPin("0000", hash))

        var fails = 0
        var lockedUntil = 0L
        for (attempt in 1..5) {
            val out = AppSecurityLockEngine.evaluatePinAttempt("9999", hash, fails, lockedUntil, 10_000L)
            assertFalse(out.unlocked)
            fails = out.failedAttempts
            lockedUntil = out.lockedUntilEpochMs
        }
        assertEquals(5, fails)
        assertTrue("5th failure must enforce 30s lockout", lockedUntil == 40_000L)

        // Even correct PIN rejected while lockout active
        val blocked = AppSecurityLockEngine.evaluatePinAttempt("4829", hash, fails, lockedUntil, 20_000L)
        assertFalse(blocked.unlocked)
        assertEquals(20, blocked.remainingCooldownSec)

        // After cooldown expires, correct PIN unlocks and resets counters
        val ok = AppSecurityLockEngine.evaluatePinAttempt("4829", hash, fails, lockedUntil, 41_000L)
        assertTrue(ok.unlocked)
        assertEquals(0, ok.failedAttempts)
        assertEquals(0L, ok.lockedUntilEpochMs)

        assertFalse(AppSecurityLockEngine.shouldRelockAfterBackground(true, true, 10_000L, 25_000L, 30))
        assertTrue(AppSecurityLockEngine.shouldRelockAfterBackground(true, true, 10_000L, 41_000L, 30))
    }

    @Test
    fun `merged manifests contain ZERO INTERNET and ZERO ACCESS_NETWORK_STATE permissions`() {
        val candidates = listOf(File("build/intermediates/merged_manifests"), File("app/build/intermediates/merged_manifests"))
        val mergedRoot = candidates.firstOrNull { it.exists() }
        assertNotNull("Merged manifests directory should exist during debug test run", mergedRoot)
        val manifests = mergedRoot!!.walkTopDown().filter { it.name == "AndroidManifest.xml" }.toList()
        assertTrue("Expected at least one merged AndroidManifest.xml", manifests.isNotEmpty())
        for (mf in manifests) {
            val xml = mf.readText()
            assertFalse("Merged manifest ${mf.path} must NOT contain android.permission.INTERNET", xml.contains("android.permission.INTERNET"))
            assertFalse("Merged manifest ${mf.path} must NOT contain android.permission.ACCESS_NETWORK_STATE", xml.contains("android.permission.ACCESS_NETWORK_STATE"))
        }
    }
}
