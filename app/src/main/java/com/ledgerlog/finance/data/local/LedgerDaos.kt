package com.ledgerlog.finance.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.ledgerlog.finance.data.model.DraftStatus
import kotlinx.coroutines.flow.Flow

@Dao
interface AccountDao {
    @Query("SELECT * FROM accounts ORDER BY archived ASC, id ASC")
    fun observeAll(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts ORDER BY id ASC")
    suspend fun getAll(): List<AccountEntity>

    @Query("SELECT * FROM accounts WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): AccountEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: AccountEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entities: List<AccountEntity>)

    @Update
    suspend fun update(entity: AccountEntity)

    @Query("DELETE FROM accounts WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM accounts")
    suspend fun deleteAll()
}

@Dao
interface CategoryDao {
    @Query("SELECT * FROM categories ORDER BY type ASC, id ASC")
    fun observeAll(): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories ORDER BY type ASC, id ASC")
    suspend fun getAll(): List<CategoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: CategoryEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnoreAll(entities: List<CategoryEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertReplaceAll(entities: List<CategoryEntity>)

    @Query("UPDATE categories SET monthlyBudgetMinor = :budgetMinor WHERE id = :categoryId")
    suspend fun updateBudget(categoryId: String, budgetMinor: Long)

    @Query("DELETE FROM categories")
    suspend fun deleteAll()
}

@Dao
interface TransactionDao {
    @Query("SELECT * FROM transactions ORDER BY dateIso DESC, timestampMs DESC, id DESC")
    fun observeAllDesc(): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions ORDER BY dateIso ASC, timestampMs ASC, id ASC")
    suspend fun getAllAsc(): List<TransactionEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(entity: TransactionEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnoreAll(entities: List<TransactionEntity>): List<Long>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertReplaceAll(entities: List<TransactionEntity>)

    @Update
    suspend fun update(entity: TransactionEntity)

    @Query("UPDATE transactions SET transferAccountId = NULL WHERE transferAccountId = :accountId")
    suspend fun clearTransferAccountReference(accountId: Long)

    @Query("DELETE FROM transactions WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM transactions")
    suspend fun deleteAll()
}

@Dao
interface FxRateDao {
    @Query("SELECT * FROM fx_rates ORDER BY currency ASC")
    fun observeAll(): Flow<List<FxRateEntity>>

    @Query("SELECT * FROM fx_rates ORDER BY currency ASC")
    suspend fun getAll(): List<FxRateEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: FxRateEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnoreAll(entities: List<FxRateEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertReplaceAll(entities: List<FxRateEntity>)

    @Query("DELETE FROM fx_rates")
    suspend fun deleteAll()
}

@Dao
interface PendingDraftDao {
    @Query("SELECT * FROM pending_drafts WHERE status = 'PENDING' ORDER BY timestampMs DESC, id DESC")
    fun observePending(): Flow<List<PendingDraftEntity>>

    @Query("SELECT * FROM pending_drafts ORDER BY timestampMs DESC, id DESC")
    suspend fun getAll(): List<PendingDraftEntity>

    @Query("SELECT COUNT(*) FROM pending_drafts WHERE status = 'PENDING'")
    suspend fun countPending(): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(entity: PendingDraftEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnoreAll(entities: List<PendingDraftEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertReplaceAll(entities: List<PendingDraftEntity>)

    @Query("UPDATE pending_drafts SET status = :status WHERE id = :id")
    suspend fun updateStatus(id: Long, status: DraftStatus)

    @Query("DELETE FROM pending_drafts WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM pending_drafts")
    suspend fun deleteAll()
}

@Dao
interface InvestmentEventDao {
    @Query("SELECT * FROM investment_events ORDER BY dateIso ASC, timestampMs ASC, id ASC")
    fun observeAllAsc(): Flow<List<InvestmentEventEntity>>

    @Query("SELECT * FROM investment_events ORDER BY dateIso ASC, timestampMs ASC, id ASC")
    suspend fun getAllAsc(): List<InvestmentEventEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: InvestmentEventEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entities: List<InvestmentEventEntity>)

    @Query("DELETE FROM investment_events WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM investment_events")
    suspend fun deleteAll()
}

@Dao
interface RecurringBillDao {
    @Query("SELECT * FROM recurring_bills ORDER BY active DESC, nextDueDateIso ASC")
    fun observeAll(): Flow<List<RecurringBillEntity>>

    @Query("SELECT * FROM recurring_bills ORDER BY nextDueDateIso ASC")
    suspend fun getAll(): List<RecurringBillEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: RecurringBillEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entities: List<RecurringBillEntity>)

    @Query("DELETE FROM recurring_bills WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM recurring_bills")
    suspend fun deleteAll()
}
