package com.ledgerlog.finance.data.model

enum class AppThemeMode {
    OLED_BLACK,
    DARK,
    LIGHT,
    SYSTEM
}

enum class AccountType(val isLiabilityByDefault: Boolean) {
    CHECKING(false),
    SAVINGS(false),
    CASH(false),
    CARD(true),
    INVESTMENT(false),
    LOAN(true),
    ASSET(false)
}

enum class TransactionType {
    EXPENSE,
    INCOME,
    TRANSFER
}

enum class TransactionSource {
    MANUAL,
    IMPORT_CAMT053,
    IMPORT_MT940,
    IMPORT_OFX,
    IMPORT_CSV,
    SEPA_QR,
    NOTIFICATION_DRAFT,
    DEMO
}

enum class DraftStatus {
    PENDING,
    APPROVED,
    DISMISSED
}

enum class CapitalGainsModel {
    FIFO,
    LIFO,
    LV_INVESTMENT_ACCOUNT
}

enum class InvestmentEventType {
    CONTRIBUTION,
    WITHDRAWAL,
    BUY,
    SELL,
    DIVIDEND
}

enum class SubscriptionCadence(val nominalDays: Int) {
    MONTHLY(30),
    QUARTERLY(91),
    ANNUAL(365)
}

enum class BudgetStatus {
    ON_TRACK,
    FAST_PACE,
    OVERSPENT,
    NO_BUDGET
}

object SupportedCurrencies {
    val DEFAULT_LIST = listOf("EUR", "USD", "GBP", "PLN", "SEK", "CHF")

    /**
     * Default offline exchange rates expressed as exact integer EUR-micros per 1 unit of currency
     * (1_000_000L == 1.000000 EUR). User-editable offline in Settings.
     */
    val DEFAULT_RATES_TO_EUR_MICROS: Map<String, Long> = linkedMapOf(
        "EUR" to 1_000_000L,
        "USD" to 920_000L,
        "GBP" to 1_170_000L,
        "PLN" to 232_000L,
        "SEK" to 88_000L,
        "CHF" to 1_055_000L
    )

    fun symbolFor(code: String): String = when (code.uppercase()) {
        "EUR" -> "€"
        "USD" -> "$"
        "GBP" -> "£"
        "PLN" -> "zł"
        "SEK" -> "kr"
        "CHF" -> "CHF"
        else -> code.uppercase()
    }
}
