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
import com.ledgerlog.finance.data.prefs.LedgerLogSettings
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

enum class VaultCryptoError {
    EMPTY_PASSWORD,
    INVALID_FORMAT,
    WRONG_PASSWORD_OR_TAMPERED,
    CRYPTO_ERROR
}

sealed class VaultDecryptOutcome {
    data class Success(val plaintextJson: String, val createdAtUtc: String) : VaultDecryptOutcome()
    data class Failure(val error: VaultCryptoError, val detail: String = "") : VaultDecryptOutcome()
}

enum class PassphraseStrength {
    WEAK,
    FAIR,
    STRONG
}

data class ExportDocument(
    val fileName: String,
    val mimeType: String,
    val content: String
)

data class LedgerBackupSnapshot(
    val accounts: List<AccountEntity>,
    val categories: List<CategoryEntity>,
    val transactions: List<TransactionEntity>,
    val fxRates: List<FxRateEntity>,
    val pendingDrafts: List<PendingDraftEntity>,
    val investmentEvents: List<InvestmentEventEntity>,
    val recurringBills: List<RecurringBillEntity>
)

data class PrivacyAuditCheck(
    val id: String,
    val passed: Boolean,
    val weight: Int
)

data class PrivacyAuditReport(
    val score0to100: Int,
    val checks: List<PrivacyAuditCheck>
)

/**
 * Pure JCA Zero-Cloud Encrypted Finance Vault (`.ledgervault.json`),
 * Lossless 7-Table Exact-Integer JSON Backup/Restore, Formula-Safe CSV & Markdown Exporter,
 * and 7-Check Offline Privacy & Security Audit.
 *
 * - KDF: PBKDF2WithHmacSHA256 (120,000 iterations, 16-byte SecureRandom salt, 256-bit key)
 * - Cipher: AES-256-GCM (12-byte SecureRandom IV, 128-bit auth tag, header-bound AAD)
 * - Compression: GZIP with 64 MB decompression zip-bomb ceiling
 * - Key material is explicitly zeroed in `finally` blocks
 */
object LedgerVaultCrypto {

    const val VAULT_FORMAT_ID = "LEDGERLOG_FINANCE_VAULT_V1"
    const val BACKUP_FORMAT_ID = "ledgerlog_backup"
    const val MAX_VAULT_FILE_BYTES = 32 * 1024 * 1024
    private const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val CIPHER_LABEL = "AES-256-GCM"
    private const val COMPRESSION_LABEL = "GZIP"
    private const val DEFAULT_ITERATIONS = 120_000
    private const val KEY_BITS = 256
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val GCM_TAG_BITS = 128

    private val secureRandom = SecureRandom()
    private val isoUtc = DateTimeFormatter.ISO_INSTANT.withZone(ZoneOffset.UTC)

    fun evaluatePassphraseStrength(passphrase: String): PassphraseStrength {
        if (passphrase.length < 8) return PassphraseStrength.WEAK
        var classes = 0
        if (passphrase.any { it.isLowerCase() }) classes++
        if (passphrase.any { it.isUpperCase() }) classes++
        if (passphrase.any { it.isDigit() }) classes++
        if (passphrase.any { !it.isLetterOrDigit() }) classes++
        return when {
            passphrase.length >= 12 && classes >= 3 -> PassphraseStrength.STRONG
            passphrase.length >= 16 -> PassphraseStrength.STRONG
            passphrase.length >= 8 && classes >= 2 -> PassphraseStrength.FAIR
            else -> PassphraseStrength.WEAK
        }
    }

    fun isEncryptedLedgerVault(rawContent: String): Boolean {
        val trimmed = rawContent.removePrefix("\uFEFF").trimStart()
        if (!trimmed.startsWith("{") || !trimmed.contains(VAULT_FORMAT_ID)) return false
        return runCatching {
            val root = JSONObject(trimmed)
            root.optString("format") == VAULT_FORMAT_ID && root.has("ciphertextB64")
        }.getOrDefault(false)
    }

    fun readBoundedText(inputStream: InputStream, maxBytes: Int = MAX_VAULT_FILE_BYTES): String? {
        val out = ByteArrayOutputStream(minOf(65_536, maxBytes))
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = inputStream.read(buf)
            if (n <= 0) break
            total += n
            if (total > maxBytes) return null
            out.write(buf, 0, n)
        }
        return out.toString(StandardCharsets.UTF_8.name()).removePrefix("\uFEFF")
    }

    fun encryptVault(
        plaintextJson: String,
        passphrase: CharArray,
        iterations: Int = DEFAULT_ITERATIONS
    ): ExportDocument {
        require(passphrase.isNotEmpty()) { "Passphrase must not be empty" }
        val iter = iterations.coerceIn(10_000, 600_000)

        val salt = ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { secureRandom.nextBytes(it) }
        val keyBytes = deriveKey(passphrase, salt, iter)

        try {
            val createdAtUtc = isoUtc.format(Instant.now())
            val aadBytes = buildHeaderAad(VAULT_FORMAT_ID, KDF_ALGORITHM, iter, CIPHER_LABEL, COMPRESSION_LABEL, createdAtUtc)
            val compressed = gzipCompress(plaintextJson.toByteArray(StandardCharsets.UTF_8))

            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(aadBytes)
            val ciphertext = cipher.doFinal(compressed)

            val b64 = Base64.getEncoder()
            val envelope = JSONObject()
                .put("format", VAULT_FORMAT_ID)
                .put("aadVersion", 2)
                .put("kdf", KDF_ALGORITHM)
                .put("iterations", iter)
                .put("cipher", CIPHER_LABEL)
                .put("compression", COMPRESSION_LABEL)
                .put("createdAtUtc", createdAtUtc)
                .put("saltB64", b64.encodeToString(salt))
                .put("ivB64", b64.encodeToString(iv))
                .put("ciphertextB64", b64.encodeToString(ciphertext))

            return ExportDocument(
                fileName = "ledgerlog_vault_${System.currentTimeMillis() / 1000L}.ledgervault.json",
                mimeType = "application/json",
                content = envelope.toString(2)
            )
        } finally {
            keyBytes.fill(0)
        }
    }

    fun decryptVault(vaultJson: String, passphrase: CharArray): VaultDecryptOutcome {
        if (passphrase.isEmpty()) {
            return VaultDecryptOutcome.Failure(VaultCryptoError.EMPTY_PASSWORD)
        }
        val root = runCatching { JSONObject(vaultJson.removePrefix("\uFEFF")) }.getOrNull()
            ?: return VaultDecryptOutcome.Failure(VaultCryptoError.INVALID_FORMAT, "Malformed JSON")

        val format = root.optString("format", "")
        if (format != VAULT_FORMAT_ID) {
            return VaultDecryptOutcome.Failure(VaultCryptoError.INVALID_FORMAT, "Unknown vault format")
        }

        val kdf = root.optString("kdf", "")
        val cipherLabel = root.optString("cipher", "")
        val compression = root.optString("compression", "")
        if (kdf != KDF_ALGORITHM || cipherLabel != CIPHER_LABEL || compression != COMPRESSION_LABEL) {
            return VaultDecryptOutcome.Failure(VaultCryptoError.INVALID_FORMAT, "Unsupported header")
        }

        val iterations = root.optInt("iterations", DEFAULT_ITERATIONS)
        if (iterations !in 1_000..1_000_000) {
            return VaultDecryptOutcome.Failure(VaultCryptoError.INVALID_FORMAT, "Invalid KDF iterations")
        }

        val b64 = Base64.getDecoder()
        val salt = runCatching { b64.decode(root.getString("saltB64")) }.getOrNull()
        val iv = runCatching { b64.decode(root.getString("ivB64")) }.getOrNull()
        val ciphertext = runCatching { b64.decode(root.getString("ciphertextB64")) }.getOrNull()
        if (salt == null || salt.size < 8 || iv == null || iv.size != IV_BYTES || ciphertext == null || ciphertext.size < 16) {
            return VaultDecryptOutcome.Failure(VaultCryptoError.INVALID_FORMAT, "Invalid payload")
        }

        val createdAtUtc = root.optString("createdAtUtc", "")
        val aadBytes = buildHeaderAad(format, kdf, iterations, cipherLabel, compression, createdAtUtc)
        val keyBytes = deriveKey(passphrase, salt, iterations)

        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(aadBytes)
            val compressed = cipher.doFinal(ciphertext)
            val plain = gzipDecompress(compressed)
            VaultDecryptOutcome.Success(
                plaintextJson = String(plain, StandardCharsets.UTF_8),
                createdAtUtc = createdAtUtc
            )
        } catch (_: AEADBadTagException) {
            VaultDecryptOutcome.Failure(VaultCryptoError.WRONG_PASSWORD_OR_TAMPERED)
        } catch (e: Exception) {
            VaultDecryptOutcome.Failure(VaultCryptoError.CRYPTO_ERROR, e.message.orEmpty())
        } finally {
            keyBytes.fill(0)
        }
    }

    fun serializeBackupJson(snapshot: LedgerBackupSnapshot): String {
        val accArr = JSONArray()
        for (a in snapshot.accounts) {
            accArr.put(
                JSONObject()
                    .put("id", a.id)
                    .put("name", a.name)
                    .put("type", a.type.name)
                    .put("currency", a.currency)
                    .put("initialBalanceMinor", a.initialBalanceMinor)
                    .put("iban", a.iban)
                    .put("institution", a.institution)
                    .put("includeInNetWorth", a.includeInNetWorth)
                    .put("archived", a.archived)
                    .put("createdAtMs", a.createdAtMs)
            )
        }

        val catArr = JSONArray()
        for (c in snapshot.categories) {
            catArr.put(
                JSONObject()
                    .put("id", c.id)
                    .put("nameEn", c.nameEn)
                    .put("nameLv", c.nameLv)
                    .put("type", c.type.name)
                    .put("monthlyBudgetMinor", c.monthlyBudgetMinor)
                    .put("colorHex", c.colorHex)
                    .put("isSystem", c.isSystem)
            )
        }

        val txArr = JSONArray()
        for (t in snapshot.transactions) {
            val o = JSONObject()
                .put("accountId", t.accountId)
                .put("categoryId", t.categoryId)
                .put("type", t.type.name)
                .put("amountMinor", t.amountMinor)
                .put("currency", t.currency)
                .put("dateIso", t.dateIso)
                .put("timestampMs", t.timestampMs)
                .put("merchant", t.merchant)
                .put("counterpartyIban", t.counterpartyIban)
                .put("reference", t.reference)
                .put("notes", t.notes)
                .put("source", t.source.name)
            if (t.transferAccountId != null) o.put("transferAccountId", t.transferAccountId)
            if (t.transferToAmountMinor != null) o.put("transferToAmountMinor", t.transferToAmountMinor)
            if (t.dedupHash != null) o.put("dedupHash", t.dedupHash)
            txArr.put(o)
        }

        val fxArr = JSONArray()
        for (r in snapshot.fxRates) {
            fxArr.put(
                JSONObject()
                    .put("currency", r.currency)
                    .put("rateToEurMicros", r.rateToEurMicros)
                    .put("updatedAtMs", r.updatedAtMs)
            )
        }

        val draftArr = JSONArray()
        for (d in snapshot.pendingDrafts) {
            draftArr.put(
                JSONObject()
                    .put("packageName", d.packageName)
                    .put("sourceLabel", d.sourceLabel)
                    .put("type", d.type.name)
                    .put("amountMinor", d.amountMinor)
                    .put("currency", d.currency)
                    .put("merchant", d.merchant)
                    .put("suggestedCategoryId", d.suggestedCategoryId)
                    .put("dateIso", d.dateIso)
                    .put("timestampMs", d.timestampMs)
                    .put("rawText", d.rawText)
                    .put("dedupKey", d.dedupKey)
                    .put("status", d.status.name)
            )
        }

        val invArr = JSONArray()
        for (e in snapshot.investmentEvents) {
            val o = JSONObject()
                .put("dateIso", e.dateIso)
                .put("timestampMs", e.timestampMs)
                .put("eventType", e.eventType.name)
                .put("ticker", e.ticker)
                .put("quantityMicros", e.quantityMicros)
                .put("totalAmountMinor", e.totalAmountMinor)
                .put("feeMinor", e.feeMinor)
                .put("currency", e.currency)
                .put("isInvestmentAccount", e.isInvestmentAccount)
                .put("notes", e.notes)
            if (e.accountId != null) o.put("accountId", e.accountId)
            invArr.put(o)
        }

        val recArr = JSONArray()
        for (b in snapshot.recurringBills) {
            recArr.put(
                JSONObject()
                    .put("merchantNormalized", b.merchantNormalized)
                    .put("displayName", b.displayName)
                    .put("expectedAmountMinor", b.expectedAmountMinor)
                    .put("currency", b.currency)
                    .put("cadence", b.cadence.name)
                    .put("nextDueDateIso", b.nextDueDateIso)
                    .put("categoryId", b.categoryId)
                    .put("active", b.active)
                    .put("notes", b.notes)
            )
        }

        return JSONObject()
            .put("format", BACKUP_FORMAT_ID)
            .put("version", 1)
            .put("exportedAtUtc", isoUtc.format(Instant.now()))
            .put("accounts", accArr)
            .put("categories", catArr)
            .put("transactions", txArr)
            .put("fxRates", fxArr)
            .put("pendingDrafts", draftArr)
            .put("investmentEvents", invArr)
            .put("recurringBills", recArr)
            .toString(2)
    }

    fun parseBackupJson(rawJson: String): LedgerBackupSnapshot? {
        val root = runCatching { JSONObject(rawJson.removePrefix("\uFEFF")) }.getOrNull() ?: return null
        if (root.optString("format") != BACKUP_FORMAT_ID) return null

        val accounts = mutableListOf<AccountEntity>()
        val accArr = root.optJSONArray("accounts") ?: JSONArray()
        val validAccountIds = HashSet<Long>()
        for (i in 0 until accArr.length()) {
            val o = accArr.optJSONObject(i) ?: continue
            val name = o.optString("name")
            if (name.isBlank()) continue
            val id = o.optLong("id", 0L).coerceAtLeast(0L)
            if (id > 0L) validAccountIds.add(id)
            accounts.add(
                AccountEntity(
                    id = id,
                    name = name,
                    type = AccountType.entries.firstOrNull { it.name == o.optString("type") } ?: AccountType.CHECKING,
                    currency = o.optString("currency", "EUR").uppercase(Locale.ROOT).ifBlank { "EUR" },
                    initialBalanceMinor = o.optLong("initialBalanceMinor", 0L),
                    iban = o.optString("iban", ""),
                    institution = o.optString("institution", ""),
                    includeInNetWorth = o.optBoolean("includeInNetWorth", true),
                    archived = o.optBoolean("archived", false),
                    createdAtMs = o.optLong("createdAtMs", System.currentTimeMillis())
                )
            )
        }

        val categories = mutableListOf<CategoryEntity>()
        val catArr = root.optJSONArray("categories") ?: JSONArray()
        for (i in 0 until catArr.length()) {
            val o = catArr.optJSONObject(i) ?: continue
            val id = o.optString("id")
            if (id.isBlank()) continue
            categories.add(
                CategoryEntity(
                    id = id,
                    nameEn = o.optString("nameEn", id),
                    nameLv = o.optString("nameLv", id),
                    type = TransactionType.entries.firstOrNull { it.name == o.optString("type") } ?: TransactionType.EXPENSE,
                    monthlyBudgetMinor = o.optLong("monthlyBudgetMinor", 0L).coerceAtLeast(0L),
                    colorHex = o.optString("colorHex", "#F43F5E"),
                    isSystem = o.optBoolean("isSystem", false)
                )
            )
        }

        val transactions = mutableListOf<TransactionEntity>()
        val txArr = root.optJSONArray("transactions") ?: JSONArray()
        for (i in 0 until txArr.length()) {
            val o = txArr.optJSONObject(i) ?: continue
            val dateIso = o.optString("dateIso")
            val accId = o.optLong("accountId", 0L)
            if (dateIso.isBlank() || accId !in validAccountIds) continue
            val transferAccId = if (!o.isNull("transferAccountId")) {
                o.optLong("transferAccountId", 0L).takeIf { it in validAccountIds }
            } else null
            val transferToMinor = if (!o.isNull("transferToAmountMinor")) {
                o.optLong("transferToAmountMinor", -1L).takeIf { it >= 0L }
            } else null
            val dedupHash = if (!o.isNull("dedupHash")) {
                o.optString("dedupHash", "").takeIf { it.isNotBlank() }
            } else null
            transactions.add(
                TransactionEntity(
                    accountId = accId,
                    transferAccountId = transferAccId,
                    transferToAmountMinor = transferToMinor,
                    categoryId = o.optString("categoryId", "other_expense"),
                    type = TransactionType.entries.firstOrNull { it.name == o.optString("type") } ?: TransactionType.EXPENSE,
                    amountMinor = o.optLong("amountMinor", 0L).coerceAtLeast(0L),
                    currency = o.optString("currency", "EUR").uppercase(Locale.ROOT).ifBlank { "EUR" },
                    dateIso = dateIso,
                    timestampMs = o.optLong("timestampMs", System.currentTimeMillis()),
                    merchant = o.optString("merchant", ""),
                    counterpartyIban = o.optString("counterpartyIban", ""),
                    reference = o.optString("reference", ""),
                    notes = o.optString("notes", ""),
                    source = TransactionSource.entries.firstOrNull { it.name == o.optString("source") } ?: TransactionSource.MANUAL,
                    dedupHash = dedupHash
                )
            )
        }

        val fxRates = mutableListOf<FxRateEntity>()
        val fxArr = root.optJSONArray("fxRates") ?: JSONArray()
        for (i in 0 until fxArr.length()) {
            val o = fxArr.optJSONObject(i) ?: continue
            val cur = o.optString("currency").uppercase(Locale.ROOT)
            val rate = o.optLong("rateToEurMicros", 0L)
            if (cur.length == 3 && rate > 0L) {
                fxRates.add(
                    FxRateEntity(
                        currency = cur,
                        rateToEurMicros = rate,
                        updatedAtMs = o.optLong("updatedAtMs", System.currentTimeMillis())
                    )
                )
            }
        }

        val drafts = mutableListOf<PendingDraftEntity>()
        val draftArr = root.optJSONArray("pendingDrafts") ?: JSONArray()
        for (i in 0 until draftArr.length()) {
            val o = draftArr.optJSONObject(i) ?: continue
            val dedupKey = o.optString("dedupKey")
            if (dedupKey.isBlank()) continue
            drafts.add(
                PendingDraftEntity(
                    packageName = o.optString("packageName", ""),
                    sourceLabel = o.optString("sourceLabel", ""),
                    type = TransactionType.entries.firstOrNull { it.name == o.optString("type") } ?: TransactionType.EXPENSE,
                    amountMinor = o.optLong("amountMinor", 0L).coerceAtLeast(0L),
                    currency = o.optString("currency", "EUR").uppercase(Locale.ROOT).ifBlank { "EUR" },
                    merchant = o.optString("merchant", ""),
                    suggestedCategoryId = o.optString("suggestedCategoryId", "other_expense"),
                    dateIso = o.optString("dateIso", ""),
                    timestampMs = o.optLong("timestampMs", System.currentTimeMillis()),
                    rawText = o.optString("rawText", ""),
                    dedupKey = dedupKey,
                    status = DraftStatus.entries.firstOrNull { it.name == o.optString("status") } ?: DraftStatus.PENDING
                )
            )
        }

        val invEvents = mutableListOf<InvestmentEventEntity>()
        val invArr = root.optJSONArray("investmentEvents") ?: JSONArray()
        for (i in 0 until invArr.length()) {
            val o = invArr.optJSONObject(i) ?: continue
            val dateIso = o.optString("dateIso")
            if (dateIso.isBlank()) continue
            val accId = if (!o.isNull("accountId")) {
                o.optLong("accountId", 0L).takeIf { it in validAccountIds }
            } else null
            invEvents.add(
                InvestmentEventEntity(
                    accountId = accId,
                    dateIso = dateIso,
                    timestampMs = o.optLong("timestampMs", System.currentTimeMillis()),
                    eventType = InvestmentEventType.entries.firstOrNull { it.name == o.optString("eventType") }
                        ?: InvestmentEventType.CONTRIBUTION,
                    ticker = o.optString("ticker", "CASH"),
                    quantityMicros = o.optLong("quantityMicros", 0L).coerceAtLeast(0L),
                    totalAmountMinor = o.optLong("totalAmountMinor", 0L).coerceAtLeast(0L),
                    feeMinor = o.optLong("feeMinor", 0L).coerceAtLeast(0L),
                    currency = o.optString("currency", "EUR").uppercase(Locale.ROOT).ifBlank { "EUR" },
                    isInvestmentAccount = o.optBoolean("isInvestmentAccount", true),
                    notes = o.optString("notes", "")
                )
            )
        }

        val recurringBills = mutableListOf<RecurringBillEntity>()
        val recArr = root.optJSONArray("recurringBills") ?: JSONArray()
        for (i in 0 until recArr.length()) {
            val o = recArr.optJSONObject(i) ?: continue
            val key = o.optString("merchantNormalized")
            if (key.isBlank()) continue
            recurringBills.add(
                RecurringBillEntity(
                    merchantNormalized = key,
                    displayName = o.optString("displayName", key),
                    expectedAmountMinor = o.optLong("expectedAmountMinor", 0L).coerceAtLeast(0L),
                    currency = o.optString("currency", "EUR").uppercase(Locale.ROOT).ifBlank { "EUR" },
                    cadence = SubscriptionCadence.entries.firstOrNull { it.name == o.optString("cadence") }
                        ?: SubscriptionCadence.MONTHLY,
                    nextDueDateIso = o.optString("nextDueDateIso", ""),
                    categoryId = o.optString("categoryId", "subscriptions"),
                    active = o.optBoolean("active", true),
                    notes = o.optString("notes", "")
                )
            )
        }

        return LedgerBackupSnapshot(
            accounts = accounts,
            categories = categories,
            transactions = transactions,
            fxRates = fxRates,
            pendingDrafts = drafts,
            investmentEvents = invEvents,
            recurringBills = recurringBills
        )
    }

    fun exportTransactionsCsv(
        transactions: List<TransactionEntity>,
        accountsById: Map<Long, AccountEntity>,
        categoriesById: Map<String, CategoryEntity>
    ): ExportDocument {
        val sb = StringBuilder(2048)
        sb.appendLine("date_iso,type,account,transfer_account,category,merchant,amount_minor,amount_major,currency,iban,reference,source,dedup_hash")
        for (tx in transactions) {
            val accName = accountsById[tx.accountId]?.name ?: "#${tx.accountId}"
            val destName = tx.transferAccountId?.let { accountsById[it]?.name ?: "#$it" }.orEmpty()
            val catName = categoriesById[tx.categoryId]?.nameEn ?: tx.categoryId
            val absMinor = kotlin.math.abs(tx.amountMinor)
            val whole = absMinor / 100L
            val cents = (absMinor % 100L).toString().padStart(2, '0')
            val signedMajor = if (tx.type == TransactionType.EXPENSE) "-$whole.$cents" else "$whole.$cents"
            sb.appendLine(
                listOf(
                    tx.dateIso,
                    tx.type.name,
                    csvSafe(accName),
                    csvSafe(destName),
                    csvSafe(catName),
                    csvSafe(tx.merchant),
                    tx.amountMinor.toString(),
                    signedMajor,
                    tx.currency,
                    csvSafe(tx.counterpartyIban),
                    csvSafe(tx.reference),
                    tx.source.name,
                    tx.dedupHash.orEmpty()
                ).joinToString(",")
            )
        }
        return ExportDocument(
            fileName = "ledgerlog_transactions_${System.currentTimeMillis() / 1000L}.csv",
            mimeType = "text/csv",
            content = sb.toString()
        )
    }

    fun exportFinancialMarkdownReport(
        overview: LedgerOverviewSnapshot,
        subscriptions: SubscriptionBloodhoundReport,
        taxReport: CapitalGainsReport,
        fireResult: FireSimulationResult,
        masked: Boolean = false
    ): ExportDocument {
        val cur = overview.baseCurrency
        fun fmt(minor: Long, showPlus: Boolean = false) =
            LedgerEngine.formatMinor(minor, cur, masked = masked, showPlusSign = showPlus)

        val sb = StringBuilder(2048)
        sb.appendLine("# LedgerLog — Offline Wealth, Tax & FIRE Report")
        sb.appendLine()
        sb.appendLine("- **Generated (UTC):** ${isoUtc.format(Instant.now())}")
        sb.appendLine("- **Privacy Architecture:** 100% On-Device · Exact Integer Minor-Unit Ledger · 0 INTERNET")
        if (masked) sb.appendLine("- **Privacy Mask Mode:** ENABLED (amounts intentionally obscured)")
        sb.appendLine()

        sb.appendLine("## 1. Net Worth & Monthly Cashflow ($cur)")
        sb.appendLine("| Metric | Value |")
        sb.appendLine("|---|---|")
        sb.appendLine("| Net Worth | ${fmt(overview.netWorthBaseMinor)} |")
        sb.appendLine("| Total Assets | ${fmt(overview.totalAssetsBaseMinor)} |")
        sb.appendLine("| Total Liabilities | ${fmt(overview.totalLiabilitiesBaseMinor)} |")
        sb.appendLine("| Current Month Income | ${fmt(overview.currentMonthCashflow.incomeBaseMinor)} |")
        sb.appendLine("| Current Month Expenses | ${fmt(overview.currentMonthCashflow.expenseBaseMinor)} |")
        sb.appendLine("| Net Monthly Cashflow | ${fmt(overview.currentMonthCashflow.netCashflowBaseMinor, showPlus = true)} |")
        sb.appendLine(String.format(Locale.US, "| Monthly Savings Rate | %.1f%% |", overview.currentMonthCashflow.savingsRatePct))
        sb.appendLine()

        sb.appendLine("## 2. Accounts")
        sb.appendLine("| Account | Type | Native Balance | Base ($cur) |")
        sb.appendLine("|---|---|---|---|")
        for (ab in overview.accountBalances) {
            sb.appendLine(
                "| ${ab.account.name} | ${ab.account.type.name} | ${LedgerEngine.formatMinor(ab.nativeBalanceMinor, ab.account.currency, masked)} | ${fmt(ab.baseBalanceMinor)} |"
            )
        }
        sb.appendLine()

        sb.appendLine("## 3. Subscription Bloodhound")
        sb.appendLine("- **Annualized Subscription Burn:** ${fmt(subscriptions.annualizedBurnBaseMinor)} / year")
        sb.appendLine("- **Upcoming 30-Day Obligations:** ${fmt(subscriptions.upcoming30DayTotalBaseMinor)} (${subscriptions.upcoming30Days.size} bills)")
        if (subscriptions.priceCreepAlerts.isNotEmpty()) {
            sb.appendLine("- **Price Creep Alerts:**")
            for (alert in subscriptions.priceCreepAlerts) {
                sb.appendLine(
                    String.format(
                        Locale.US,
                        "  - **%s**: %s (+%.1f%% vs prior avg %s)",
                        alert.displayName,
                        fmt(alert.latestBaseMinor),
                        alert.priceCreepPct,
                        fmt(alert.priorAverageBaseMinor)
                    )
                )
            }
        }
        sb.appendLine()

        sb.appendLine("## 4. Capital Gains Tax Estimator (${taxReport.model.name} · ${String.format(Locale.US, "%.1f%%", taxReport.taxRateBps / 100.0)})")
        sb.appendLine("> *Disclaimer: Informational estimate only — not legal or certified tax advice.*")
        sb.appendLine("- Cumulative Contributions: ${fmt(taxReport.cumulativeContributionsMinor)}")
        sb.appendLine("- Cumulative Withdrawals: ${fmt(taxReport.cumulativeWithdrawalsMinor)}")
        sb.appendLine("- Tax-Free Withdrawal Headroom (LV Investment Account): ${fmt(taxReport.taxFreeWithdrawalHeadroomMinor)}")
        sb.appendLine("- Net Realized Capital Gain (FIFO/LIFO): ${fmt(taxReport.netRealizedGainMinor, showPlus = true)}")
        sb.appendLine("- Estimated Tax Due: **${fmt(taxReport.estimatedTaxMinor)}**")
        sb.appendLine()

        sb.appendLine("## 5. Monte Carlo FIRE Lab (${fireResult.params.runs} seeded runs · ${fireResult.params.horizonYears}y)")
        sb.appendLine(String.format(Locale.US, "- **Success Probability:** %.1f%%", fireResult.successProbabilityPct))
        sb.appendLine("- **FI Number:** ${fmt(fireResult.fiNumberMinor)}")
        sb.appendLine("- **Coast-FIRE Number:** ${fmt(fireResult.coastFireNumberMinor)}")
        sb.appendLine("- **Median Years to FI:** ${fireResult.medianYearsToFi?.let { String.format(Locale.US, "%.1f yrs", it) } ?: ">${fireResult.params.horizonYears} yrs"}")
        sb.appendLine("- **Terminal Horizon P10 / P50 / P90:** ${fmt(fireResult.terminalP10Minor)} / ${fmt(fireResult.terminalP50Minor)} / ${fmt(fireResult.terminalP90Minor)}")

        return ExportDocument(
            fileName = "ledgerlog_report_${System.currentTimeMillis() / 1000L}.md",
            mimeType = "text/markdown",
            content = sb.toString()
        )
    }

    fun evaluatePrivacyAudit(
        zeroInternetVerified: Boolean,
        settings: LedgerLogSettings,
        biometricHardwareReady: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): PrivacyAuditReport {
        val recentBackup = settings.lastVaultExportMs > 0L && (nowMs - settings.lastVaultExportMs) <= 30L * 86_400_000L
        val lockConfigured = settings.vaultLockEnabled && (settings.vaultPinHash.isNotBlank() || (settings.biometricUnlockEnabled && biometricHardwareReady))
        val checks = listOf(
            PrivacyAuditCheck("ZERO_INTERNET_MANIFEST", zeroInternetVerified, 30),
            PrivacyAuditCheck("NO_CLOUD_BACKUP", true, 15),
            PrivacyAuditCheck("EXACT_INTEGER_LEDGER", true, 15),
            PrivacyAuditCheck("VAULT_LOCK_ACTIVE", lockConfigured, 15),
            PrivacyAuditCheck("BIOMETRIC_OR_PIN_READY", settings.vaultPinHash.isNotBlank() || biometricHardwareReady, 10),
            PrivacyAuditCheck("FLAG_SECURE_SHIELD", settings.flagSecureEnabled, 10),
            PrivacyAuditCheck("RECENT_VAULT_EXPORT", recentBackup, 5)
        )
        val score = checks.filter { it.passed }.sumOf { it.weight }.coerceIn(0, 100)
        return PrivacyAuditReport(score0to100 = score, checks = checks)
    }

    internal fun csvSafe(raw: String): String {
        val noBreaks = raw.replace('\n', ' ').replace('\r', ' ')
        val firstSignificant = noBreaks.trimStart().firstOrNull()
        val neutralized = if (firstSignificant != null && firstSignificant in charArrayOf('=', '+', '-', '@', '\t')) {
            "'$noBreaks"
        } else {
            noBreaks
        }
        val escaped = neutralized.replace("\"", "\"\"")
        return if (escaped.contains(',') || escaped.contains('"') || escaped.contains('\'')) "\"$escaped\"" else escaped
    }

    private fun buildHeaderAad(
        format: String,
        kdf: String,
        iterations: Int,
        cipher: String,
        compression: String,
        createdAtUtc: String
    ): ByteArray = "$format|$kdf|$iterations|$cipher|$compression|$createdAtUtc".toByteArray(StandardCharsets.UTF_8)

    private fun deriveKey(passphrase: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(passphrase, salt, iterations, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance(KDF_ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun gzipCompress(raw: ByteArray): ByteArray {
        val bos = ByteArrayOutputStream(raw.size / 3 + 64)
        GZIPOutputStream(bos).use { it.write(raw) }
        return bos.toByteArray()
    }

    private fun gzipDecompress(compressed: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPInputStream(ByteArrayInputStream(compressed)).use { gis ->
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
                val n = gis.read(buf)
                if (n <= 0) break
                total += n
                if (total > 64 * 1024 * 1024) throw IllegalStateException("Vault exceeds 64 MB safety limit")
                out.write(buf, 0, n)
            }
        }
        return out.toByteArray()
    }
}
