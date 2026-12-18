package com.ledgerlog.finance.data.local

import androidx.room.TypeConverter
import com.ledgerlog.finance.data.model.AccountType
import com.ledgerlog.finance.data.model.DraftStatus
import com.ledgerlog.finance.data.model.InvestmentEventType
import com.ledgerlog.finance.data.model.SubscriptionCadence
import com.ledgerlog.finance.data.model.TransactionSource
import com.ledgerlog.finance.data.model.TransactionType

class Converters {
    @TypeConverter
    fun fromAccountType(v: AccountType): String = v.name

    @TypeConverter
    fun toAccountType(v: String): AccountType =
        AccountType.entries.firstOrNull { it.name == v } ?: AccountType.CHECKING

    @TypeConverter
    fun fromTransactionType(v: TransactionType): String = v.name

    @TypeConverter
    fun toTransactionType(v: String): TransactionType =
        TransactionType.entries.firstOrNull { it.name == v } ?: TransactionType.EXPENSE

    @TypeConverter
    fun fromTransactionSource(v: TransactionSource): String = v.name

    @TypeConverter
    fun toTransactionSource(v: String): TransactionSource =
        TransactionSource.entries.firstOrNull { it.name == v } ?: TransactionSource.MANUAL

    @TypeConverter
    fun fromDraftStatus(v: DraftStatus): String = v.name

    @TypeConverter
    fun toDraftStatus(v: String): DraftStatus =
        DraftStatus.entries.firstOrNull { it.name == v } ?: DraftStatus.PENDING

    @TypeConverter
    fun fromInvestmentEventType(v: InvestmentEventType): String = v.name

    @TypeConverter
    fun toInvestmentEventType(v: String): InvestmentEventType =
        InvestmentEventType.entries.firstOrNull { it.name == v } ?: InvestmentEventType.CONTRIBUTION

    @TypeConverter
    fun fromSubscriptionCadence(v: SubscriptionCadence): String = v.name

    @TypeConverter
    fun toSubscriptionCadence(v: String): SubscriptionCadence =
        SubscriptionCadence.entries.firstOrNull { it.name == v } ?: SubscriptionCadence.MONTHLY
}
