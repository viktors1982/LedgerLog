package com.ledgerlog.finance.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.ledgerlog.finance.data.model.AccountType
import com.ledgerlog.finance.data.model.DraftStatus
import com.ledgerlog.finance.data.model.InvestmentEventType
import com.ledgerlog.finance.data.model.SubscriptionCadence
import com.ledgerlog.finance.data.model.TransactionSource
import com.ledgerlog.finance.data.model.TransactionType

@Entity(
    tableName = "accounts",
    indices = [
        Index(value = ["iban"]),
        Index(value = ["type"])
    ]
)
data class AccountEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val type: AccountType,
    val currency: String = "EUR",
    /** Exact signed minor units (cents). Positive for assets/cash, negative for loans/credit card debt. */
    val initialBalanceMinor: Long = 0L,
    val iban: String = "",
    val institution: String = "",
    val includeInNetWorth: Boolean = true,
    val archived: Boolean = false,
    val createdAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "categories")
data class CategoryEntity(
    @PrimaryKey val id: String,
    val nameEn: String,
    val nameLv: String,
    val type: TransactionType,
    /** Exact monthly envelope budget in base-currency minor units (0L = no budget limit). */
    val monthlyBudgetMinor: Long = 0L,
    val colorHex: String = "#F43F5E",
    val isSystem: Boolean = true
)

@Entity(
    tableName = "transactions",
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["accountId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["accountId"]),
        Index(value = ["transferAccountId"]),
        Index(value = ["categoryId"]),
        Index(value = ["dateIso"]),
        Index(value = ["dedupHash"], unique = true)
    ]
)
data class TransactionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val accountId: Long,
    /** Destination account ID for TransactionType.TRANSFER; null for EXPENSE / INCOME. */
    val transferAccountId: Long? = null,
    /** Optional destination minor units when transferring across different currencies; null means same as amountMinor. */
    val transferToAmountMinor: Long? = null,
    val categoryId: String,
    val type: TransactionType,
    /** Exact non-negative minor units (cents) in [currency]. Direction is strictly defined by [type]. */
    val amountMinor: Long,
    val currency: String = "EUR",
    val dateIso: String,
    val timestampMs: Long,
    val merchant: String,
    val counterpartyIban: String = "",
    val reference: String = "",
    val notes: String = "",
    val source: TransactionSource = TransactionSource.MANUAL,
    /** Deterministic SHA-256 hex digest for statement/QR/draft deduplication; null allowed for manual entries. */
    val dedupHash: String? = null
)

@Entity(tableName = "fx_rates")
data class FxRateEntity(
    @PrimaryKey val currency: String,
    /** Exact integer EUR-micros per 1.00 unit of [currency] (1_000_000L == 1.000000 EUR). */
    val rateToEurMicros: Long,
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "pending_drafts",
    indices = [
        Index(value = ["status"]),
        Index(value = ["dedupKey"], unique = true)
    ]
)
data class PendingDraftEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val packageName: String,
    val sourceLabel: String,
    val type: TransactionType,
    /** Exact non-negative minor units (cents). */
    val amountMinor: Long,
    val currency: String = "EUR",
    val merchant: String,
    val suggestedCategoryId: String = "other_expense",
    val dateIso: String,
    val timestampMs: Long,
    val rawText: String,
    val dedupKey: String,
    val status: DraftStatus = DraftStatus.PENDING
)

@Entity(
    tableName = "investment_events",
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["accountId"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [
        Index(value = ["accountId"]),
        Index(value = ["dateIso"]),
        Index(value = ["ticker"])
    ]
)
data class InvestmentEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val accountId: Long? = null,
    val dateIso: String,
    val timestampMs: Long,
    val eventType: InvestmentEventType,
    val ticker: String = "CASH",
    /** Exact fractional share quantity scaled by 1_000_000L (1.5 shares == 1_500_000L). */
    val quantityMicros: Long = 0L,
    /** Exact minor units (cents) gross cash amount for this event. */
    val totalAmountMinor: Long,
    /** Exact minor units (cents) brokerage / commission fee. */
    val feeMinor: Long = 0L,
    val currency: String = "EUR",
    /** True if event occurred inside a registered Latvian Ieguldijumu konts. */
    val isInvestmentAccount: Boolean = true,
    val notes: String = ""
)

@Entity(
    tableName = "recurring_bills",
    indices = [
        Index(value = ["merchantNormalized"], unique = true)
    ]
)
data class RecurringBillEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val merchantNormalized: String,
    val displayName: String,
    /** Exact minor units (cents) expected recurring charge. */
    val expectedAmountMinor: Long,
    val currency: String = "EUR",
    val cadence: SubscriptionCadence = SubscriptionCadence.MONTHLY,
    val nextDueDateIso: String,
    val categoryId: String = "subscriptions",
    val active: Boolean = true,
    val notes: String = ""
)
