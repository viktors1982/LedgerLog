package com.ledgerlog.finance.ui

import androidx.annotation.StringRes
import com.ledgerlog.finance.R
import com.ledgerlog.finance.data.local.CategoryEntity
import com.ledgerlog.finance.data.model.AccountType
import com.ledgerlog.finance.data.model.AppThemeMode
import com.ledgerlog.finance.data.model.BudgetStatus
import com.ledgerlog.finance.data.model.CapitalGainsModel
import com.ledgerlog.finance.data.model.InvestmentEventType
import com.ledgerlog.finance.data.model.SubscriptionCadence
import com.ledgerlog.finance.data.model.TransactionType
import com.ledgerlog.finance.util.AppLanguage

@StringRes
fun AppThemeMode.labelRes(): Int = when (this) {
    AppThemeMode.OLED_BLACK -> R.string.theme_oled
    AppThemeMode.DARK -> R.string.theme_dark
    AppThemeMode.LIGHT -> R.string.theme_light
    AppThemeMode.SYSTEM -> R.string.theme_system
}

@StringRes
fun AppLanguage.labelRes(): Int = when (this) {
    AppLanguage.SYSTEM -> R.string.lang_system
    AppLanguage.ENGLISH -> R.string.lang_english
    AppLanguage.LATVIAN -> R.string.lang_latvian
}

@StringRes
fun AccountType.labelRes(): Int = when (this) {
    AccountType.CHECKING -> R.string.acc_type_checking
    AccountType.SAVINGS -> R.string.acc_type_savings
    AccountType.CASH -> R.string.acc_type_cash
    AccountType.CARD -> R.string.acc_type_card
    AccountType.INVESTMENT -> R.string.acc_type_investment
    AccountType.LOAN -> R.string.acc_type_loan
    AccountType.ASSET -> R.string.acc_type_asset
}

@StringRes
fun TransactionType.labelRes(): Int = when (this) {
    TransactionType.EXPENSE -> R.string.tx_type_expense
    TransactionType.INCOME -> R.string.tx_type_income
    TransactionType.TRANSFER -> R.string.tx_type_transfer
}

@StringRes
fun BudgetStatus.labelRes(): Int = when (this) {
    BudgetStatus.ON_TRACK -> R.string.budget_on_track
    BudgetStatus.FAST_PACE -> R.string.budget_fast_pace
    BudgetStatus.OVERSPENT -> R.string.budget_overspent
    BudgetStatus.NO_BUDGET -> R.string.budget_no_limit
}

@StringRes
fun SubscriptionCadence.labelRes(): Int = when (this) {
    SubscriptionCadence.MONTHLY -> R.string.cadence_monthly
    SubscriptionCadence.QUARTERLY -> R.string.cadence_quarterly
    SubscriptionCadence.ANNUAL -> R.string.cadence_annual
}

@StringRes
fun CapitalGainsModel.labelRes(): Int = when (this) {
    CapitalGainsModel.FIFO -> R.string.tax_model_fifo
    CapitalGainsModel.LIFO -> R.string.tax_model_lifo
    CapitalGainsModel.LV_INVESTMENT_ACCOUNT -> R.string.tax_model_lv_inv
}

@StringRes
fun InvestmentEventType.labelRes(): Int = when (this) {
    InvestmentEventType.CONTRIBUTION -> R.string.inv_contribution
    InvestmentEventType.WITHDRAWAL -> R.string.inv_withdrawal
    InvestmentEventType.BUY -> R.string.inv_buy
    InvestmentEventType.SELL -> R.string.inv_sell
    InvestmentEventType.DIVIDEND -> R.string.inv_dividend
}

fun CategoryEntity.localizedName(isLatvian: Boolean): String =
    if (isLatvian) nameLv.ifBlank { nameEn } else nameEn.ifBlank { nameLv }

@StringRes
fun auditCheckLabelRes(id: String): Int = when (id) {
    "ZERO_INTERNET_MANIFEST" -> R.string.audit_zero_internet
    "NO_CLOUD_BACKUP" -> R.string.audit_no_cloud_backup
    "EXACT_INTEGER_LEDGER" -> R.string.audit_exact_integer
    "VAULT_LOCK_ACTIVE" -> R.string.audit_vault_lock
    "BIOMETRIC_OR_PIN_READY" -> R.string.audit_biometric_pin
    "FLAG_SECURE_SHIELD" -> R.string.audit_flag_secure
    "RECENT_VAULT_EXPORT" -> R.string.audit_recent_export
    else -> R.string.audit_zero_internet
}
