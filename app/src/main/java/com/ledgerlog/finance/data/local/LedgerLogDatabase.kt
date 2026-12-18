package com.ledgerlog.finance.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

@Database(
    entities = [
        AccountEntity::class,
        CategoryEntity::class,
        TransactionEntity::class,
        FxRateEntity::class,
        PendingDraftEntity::class,
        InvestmentEventEntity::class,
        RecurringBillEntity::class
    ],
    version = 1,
    exportSchema = true
)
@TypeConverters(Converters::class)
abstract class LedgerLogDatabase : RoomDatabase() {
    abstract fun accountDao(): AccountDao
    abstract fun categoryDao(): CategoryDao
    abstract fun transactionDao(): TransactionDao
    abstract fun fxRateDao(): FxRateDao
    abstract fun pendingDraftDao(): PendingDraftDao
    abstract fun investmentEventDao(): InvestmentEventDao
    abstract fun recurringBillDao(): RecurringBillDao

    companion object {
        private const val DB_NAME = "ledgerlog_vault.db"

        fun create(context: Context): LedgerLogDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                LedgerLogDatabase::class.java,
                DB_NAME
            )
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .build()
        }
    }
}
