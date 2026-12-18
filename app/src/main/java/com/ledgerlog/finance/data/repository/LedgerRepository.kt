package com.ledgerlog.finance.data.repository

import android.content.Context
import androidx.room.withTransaction
import com.ledgerlog.finance.data.local.AccountEntity
import com.ledgerlog.finance.data.local.CategoryEntity
import com.ledgerlog.finance.data.local.FxRateEntity
import com.ledgerlog.finance.data.local.InvestmentEventEntity
import com.ledgerlog.finance.data.local.LedgerLogDatabase
import com.ledgerlog.finance.data.local.PendingDraftEntity
import com.ledgerlog.finance.data.local.RecurringBillEntity
import com.ledgerlog.finance.data.local.TransactionEntity
import com.ledgerlog.finance.data.model.DraftStatus
import com.ledgerlog.finance.data.model.TransactionSource
import com.ledgerlog.finance.data.prefs.SettingsRepository
import com.ledgerlog.finance.domain.BankImportEngine
import com.ledgerlog.finance.domain.BankImportResult
import com.ledgerlog.finance.domain.DemoDatasetGenerator
import com.ledgerlog.finance.domain.LedgerBackupSnapshot
import com.ledgerlog.finance.domain.LedgerEngine
import com.ledgerlog.finance.widget.LedgerLogGlanceWidget
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

data class StatementImportOutcome(
    val formatName: String,
    val totalParsed: Int,
    val insertedCount: Int,
    val duplicateSkippedCount: Int,
    val invalidSkippedCount: Int,
    val targetAccountName: String
)

class LedgerRepository(
    private val appContext: Context,
    val db: LedgerLogDatabase,
    private val settingsRepository: SettingsRepository
) {
    val accountsFlow: Flow<List<AccountEntity>> = db.accountDao().observeAll()
    val categoriesFlow: Flow<List<CategoryEntity>> = db.categoryDao().observeAll()
    val transactionsFlow: Flow<List<TransactionEntity>> = db.transactionDao().observeAllDesc()
    val fxRatesFlow: Flow<List<FxRateEntity>> = db.fxRateDao().observeAll()
    val pendingDraftsFlow: Flow<List<PendingDraftEntity>> = db.pendingDraftDao().observePending()
    val investmentEventsFlow: Flow<List<InvestmentEventEntity>> = db.investmentEventDao().observeAllAsc()
    val recurringBillsFlow: Flow<List<RecurringBillEntity>> = db.recurringBillDao().observeAll()

    suspend fun ensureDefaultsSeeded() {
        if (db.categoryDao().getAll().isEmpty()) {
            db.categoryDao().insertIgnoreAll(LedgerEngine.defaultCategories())
        }
        if (db.fxRateDao().getAll().isEmpty()) {
            db.fxRateDao().insertIgnoreAll(LedgerEngine.defaultFxRates())
        }
    }

    suspend fun addAccount(account: AccountEntity): Long {
        val id = db.accountDao().insert(account)
        refreshWidget()
        return id
    }

    suspend fun deleteAccount(accountId: Long) {
        db.withTransaction {
            db.transactionDao().clearTransferAccountReference(accountId)
            db.accountDao().deleteById(accountId)
        }
        refreshWidget()
    }

    suspend fun addTransaction(tx: TransactionEntity): Long {
        val id = db.transactionDao().insertIgnore(tx)
        refreshWidget()
        return id
    }

    suspend fun deleteTransaction(txId: Long) {
        db.transactionDao().deleteById(txId)
        refreshWidget()
    }

    suspend fun updateCategoryBudget(categoryId: String, budgetMinor: Long) {
        db.categoryDao().updateBudget(categoryId, budgetMinor.coerceAtLeast(0L))
        refreshWidget()
    }

    suspend fun upsertFxRate(currency: String, rateToEurMicros: Long) {
        db.fxRateDao().upsert(
            FxRateEntity(
                currency = currency.uppercase(),
                rateToEurMicros = rateToEurMicros.coerceAtLeast(1_000L),
                updatedAtMs = System.currentTimeMillis()
            )
        )
        refreshWidget()
    }

    suspend fun resetDefaultFxRates() {
        db.fxRateDao().insertReplaceAll(LedgerEngine.defaultFxRates())
        refreshWidget()
    }

    suspend fun addInvestmentEvent(event: InvestmentEventEntity): Long {
        val id = db.investmentEventDao().insert(event)
        refreshWidget()
        return id
    }

    suspend fun deleteInvestmentEvent(eventId: Long) {
        db.investmentEventDao().deleteById(eventId)
    }

    suspend fun upsertRecurringBill(bill: RecurringBillEntity): Long =
        db.recurringBillDao().upsert(bill)

    suspend fun deleteRecurringBill(billId: Long) {
        db.recurringBillDao().deleteById(billId)
    }

    suspend fun insertPendingDraft(draft: PendingDraftEntity): Long {
        val id = db.pendingDraftDao().insertIgnore(draft)
        if (id > 0L) refreshWidget()
        return id
    }

    suspend fun approveDraft(
        draft: PendingDraftEntity,
        targetAccountId: Long,
        categoryId: String
    ): Long {
        val txHash = BankImportEngine.computeDedupHash(
            dateIso = draft.dateIso,
            type = draft.type,
            amountMinor = draft.amountMinor,
            currency = draft.currency,
            counterparty = draft.merchant,
            reference = "draft:${draft.dedupKey.take(16)}"
        )
        val insertedId = db.withTransaction {
            val id = db.transactionDao().insertIgnore(
                TransactionEntity(
                    accountId = targetAccountId,
                    categoryId = categoryId,
                    type = draft.type,
                    amountMinor = draft.amountMinor,
                    currency = draft.currency,
                    dateIso = draft.dateIso,
                    timestampMs = draft.timestampMs,
                    merchant = draft.merchant,
                    reference = draft.sourceLabel,
                    notes = draft.rawText,
                    source = TransactionSource.NOTIFICATION_DRAFT,
                    dedupHash = txHash
                )
            )
            db.pendingDraftDao().updateStatus(draft.id, DraftStatus.APPROVED)
            id
        }
        refreshWidget()
        return insertedId
    }

    suspend fun dismissDraft(draftId: Long) {
        db.pendingDraftDao().updateStatus(draftId, DraftStatus.DISMISSED)
        refreshWidget()
    }

    suspend fun importParsedStatement(
        parsed: BankImportResult,
        explicitAccountId: Long?
    ): StatementImportOutcome {
        val accounts = db.accountDao().getAll()
        val matchedAccount = explicitAccountId?.let { id -> accounts.firstOrNull { it.id == id } }
            ?: parsed.statementIban.takeIf { it.isNotBlank() }?.let { iban ->
                val normIban = iban.replace(" ", "").uppercase()
                accounts.firstOrNull { it.iban.replace(" ", "").uppercase() == normIban }
            }
            ?: accounts.firstOrNull()
            ?: run {
                val defaultAcc = AccountEntity(
                    name = "Imported Bank Account",
                    type = com.ledgerlog.finance.data.model.AccountType.CHECKING,
                    currency = parsed.transactions.firstOrNull()?.currency ?: "EUR",
                    iban = parsed.statementIban,
                    institution = "Bank Import"
                )
                val newId = db.accountDao().insert(defaultAcc)
                defaultAcc.copy(id = newId)
            }

        val entities = parsed.transactions.map { pt ->
            TransactionEntity(
                accountId = matchedAccount.id,
                categoryId = pt.suggestedCategoryId,
                type = pt.type,
                amountMinor = pt.amountMinor,
                currency = pt.currency,
                dateIso = pt.dateIso,
                timestampMs = pt.epochMs(),
                merchant = pt.counterparty,
                counterpartyIban = pt.counterpartyIban,
                reference = pt.reference,
                source = pt.source,
                dedupHash = pt.dedupHash
            )
        }

        val rowIds = db.transactionDao().insertIgnoreAll(entities)
        val inserted = rowIds.count { it > 0L }
        val dupes = entities.size - inserted
        if (inserted > 0) refreshWidget()

        return StatementImportOutcome(
            formatName = parsed.format.name,
            totalParsed = parsed.transactions.size,
            insertedCount = inserted,
            duplicateSkippedCount = dupes,
            invalidSkippedCount = parsed.skippedRows,
            targetAccountName = matchedAccount.name
        )
    }

    suspend fun createBackupSnapshot(): LedgerBackupSnapshot = LedgerBackupSnapshot(
        accounts = db.accountDao().getAll(),
        categories = db.categoryDao().getAll(),
        transactions = db.transactionDao().getAllAsc(),
        fxRates = db.fxRateDao().getAll(),
        pendingDrafts = db.pendingDraftDao().getAll(),
        investmentEvents = db.investmentEventDao().getAllAsc(),
        recurringBills = db.recurringBillDao().getAll()
    )

    suspend fun restoreBackupSnapshot(snapshot: LedgerBackupSnapshot) {
        db.withTransaction {
            db.transactionDao().deleteAll()
            db.investmentEventDao().deleteAll()
            db.pendingDraftDao().deleteAll()
            db.recurringBillDao().deleteAll()
            db.accountDao().deleteAll()
            db.categoryDao().deleteAll()
            db.fxRateDao().deleteAll()

            val cats = snapshot.categories.ifEmpty { LedgerEngine.defaultCategories() }
            val fx = snapshot.fxRates.ifEmpty { LedgerEngine.defaultFxRates() }
            db.categoryDao().insertReplaceAll(cats)
            db.fxRateDao().insertReplaceAll(fx)
            db.accountDao().insertAll(snapshot.accounts)
            db.transactionDao().insertReplaceAll(snapshot.transactions)
            db.pendingDraftDao().insertReplaceAll(snapshot.pendingDrafts)
            db.investmentEventDao().insertAll(snapshot.investmentEvents)
            db.recurringBillDao().insertAll(snapshot.recurringBills)
        }
        refreshWidget()
    }

    suspend fun loadDemoHouseholdDataset(today: LocalDate = LocalDate.now()) {
        val bundle = DemoDatasetGenerator.generate(today)
        db.withTransaction {
            db.transactionDao().deleteAll()
            db.investmentEventDao().deleteAll()
            db.pendingDraftDao().deleteAll()
            db.recurringBillDao().deleteAll()
            db.accountDao().deleteAll()
            db.categoryDao().deleteAll()
            db.fxRateDao().deleteAll()

            db.categoryDao().insertReplaceAll(bundle.categories)
            db.fxRateDao().insertReplaceAll(bundle.fxRates)
            db.accountDao().insertAll(bundle.accounts)
            db.transactionDao().insertReplaceAll(bundle.transactions)
            db.investmentEventDao().insertAll(bundle.investmentEvents)
            db.pendingDraftDao().insertReplaceAll(bundle.pendingDrafts)
            db.recurringBillDao().insertAll(bundle.recurringBills)
        }
        refreshWidget()
    }

    suspend fun clearAllUserData() {
        db.withTransaction {
            db.transactionDao().deleteAll()
            db.investmentEventDao().deleteAll()
            db.pendingDraftDao().deleteAll()
            db.recurringBillDao().deleteAll()
            db.accountDao().deleteAll()
            db.categoryDao().deleteAll()
            db.fxRateDao().deleteAll()

            db.categoryDao().insertReplaceAll(LedgerEngine.defaultCategories())
            db.fxRateDao().insertReplaceAll(LedgerEngine.defaultFxRates())
        }
        refreshWidget()
    }

    suspend fun refreshWidget() {
        runCatching { LedgerLogGlanceWidget.refreshAll(appContext) }
    }
}
