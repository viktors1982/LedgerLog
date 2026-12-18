package com.ledgerlog.finance.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.ledgerlog.finance.data.model.AppThemeMode
import com.ledgerlog.finance.data.model.CapitalGainsModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.ledgerDataStore: DataStore<Preferences> by preferencesDataStore(name = "ledgerlog_settings")

data class LedgerLogSettings(
    val themeMode: AppThemeMode = AppThemeMode.OLED_BLACK,
    val baseCurrency: String = "EUR",
    val privacyMaskEnabled: Boolean = false,
    val notificationCaptureEnabled: Boolean = false,
    val vaultLockEnabled: Boolean = false,
    val biometricUnlockEnabled: Boolean = false,
    val vaultPinHash: String = "",
    val vaultLockTimeoutSec: Int = 30,
    val pinFailedAttempts: Int = 0,
    val pinLockedUntilMs: Long = 0L,
    val flagSecureEnabled: Boolean = false,
    val lastVaultExportMs: Long = 0L,
    val taxModel: CapitalGainsModel = CapitalGainsModel.LV_INVESTMENT_ACCOUNT,
    /** Capital gains tax rate in basis points (2550 = 25.5% Latvia 2025/2026 default). */
    val taxRateBps: Int = 2550,
    /** FIRE simulator persisted parameters (exact integer minor units / bps). */
    val fireMonthlyContributionMinor: Long = 100_000L,
    val fireTargetAnnualSpendMinor: Long = 2_400_000L,
    val fireExpectedReturnBps: Int = 750,
    val fireVolatilityBps: Int = 1500,
    val fireInflationBps: Int = 250,
    val fireSwrBps: Int = 400,
    val fireHorizonYears: Int = 30
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val BASE_CURRENCY = stringPreferencesKey("base_currency")
        val PRIVACY_MASK = booleanPreferencesKey("privacy_mask_enabled")
        val NOTIF_CAPTURE = booleanPreferencesKey("notification_capture_enabled")
        val VAULT_LOCK = booleanPreferencesKey("vault_lock_enabled")
        val BIOMETRIC_UNLOCK = booleanPreferencesKey("biometric_unlock_enabled")
        val VAULT_PIN_HASH = stringPreferencesKey("vault_pin_hash")
        val VAULT_LOCK_TIMEOUT = intPreferencesKey("vault_lock_timeout_sec")
        val PIN_FAILS = intPreferencesKey("pin_failed_attempts")
        val PIN_LOCKED_UNTIL = longPreferencesKey("pin_locked_until_ms")
        val FLAG_SECURE = booleanPreferencesKey("flag_secure_enabled")
        val LAST_VAULT_EXPORT = longPreferencesKey("last_vault_export_ms")
        val TAX_MODEL = stringPreferencesKey("tax_model")
        val TAX_RATE_BPS = intPreferencesKey("tax_rate_bps")
        val FIRE_MONTHLY_CONTRIB = longPreferencesKey("fire_monthly_contrib_minor")
        val FIRE_TARGET_SPEND = longPreferencesKey("fire_target_annual_spend_minor")
        val FIRE_RETURN_BPS = intPreferencesKey("fire_expected_return_bps")
        val FIRE_VOL_BPS = intPreferencesKey("fire_volatility_bps")
        val FIRE_INF_BPS = intPreferencesKey("fire_inflation_bps")
        val FIRE_SWR_BPS = intPreferencesKey("fire_swr_bps")
        val FIRE_HORIZON_YRS = intPreferencesKey("fire_horizon_years")
    }

    val settingsFlow: Flow<LedgerLogSettings> = context.ledgerDataStore.data.map { prefs ->
        LedgerLogSettings(
            themeMode = AppThemeMode.entries.firstOrNull { it.name == prefs[Keys.THEME_MODE] }
                ?: AppThemeMode.OLED_BLACK,
            baseCurrency = prefs[Keys.BASE_CURRENCY]?.uppercase()?.ifBlank { "EUR" } ?: "EUR",
            privacyMaskEnabled = prefs[Keys.PRIVACY_MASK] ?: false,
            notificationCaptureEnabled = prefs[Keys.NOTIF_CAPTURE] ?: false,
            vaultLockEnabled = prefs[Keys.VAULT_LOCK] ?: false,
            biometricUnlockEnabled = prefs[Keys.BIOMETRIC_UNLOCK] ?: false,
            vaultPinHash = prefs[Keys.VAULT_PIN_HASH] ?: "",
            vaultLockTimeoutSec = (prefs[Keys.VAULT_LOCK_TIMEOUT] ?: 30).coerceIn(0, 3600),
            pinFailedAttempts = (prefs[Keys.PIN_FAILS] ?: 0).coerceAtLeast(0),
            pinLockedUntilMs = (prefs[Keys.PIN_LOCKED_UNTIL] ?: 0L).coerceAtLeast(0L),
            flagSecureEnabled = prefs[Keys.FLAG_SECURE] ?: false,
            lastVaultExportMs = prefs[Keys.LAST_VAULT_EXPORT] ?: 0L,
            taxModel = CapitalGainsModel.entries.firstOrNull { it.name == prefs[Keys.TAX_MODEL] }
                ?: CapitalGainsModel.LV_INVESTMENT_ACCOUNT,
            taxRateBps = (prefs[Keys.TAX_RATE_BPS] ?: 2550).coerceIn(0, 6000),
            fireMonthlyContributionMinor = (prefs[Keys.FIRE_MONTHLY_CONTRIB] ?: 100_000L).coerceAtLeast(0L),
            fireTargetAnnualSpendMinor = (prefs[Keys.FIRE_TARGET_SPEND] ?: 2_400_000L).coerceAtLeast(100_000L),
            fireExpectedReturnBps = (prefs[Keys.FIRE_RETURN_BPS] ?: 750).coerceIn(100, 2000),
            fireVolatilityBps = (prefs[Keys.FIRE_VOL_BPS] ?: 1500).coerceIn(100, 4500),
            fireInflationBps = (prefs[Keys.FIRE_INF_BPS] ?: 250).coerceIn(0, 1500),
            fireSwrBps = (prefs[Keys.FIRE_SWR_BPS] ?: 400).coerceIn(150, 800),
            fireHorizonYears = (prefs[Keys.FIRE_HORIZON_YRS] ?: 30).coerceIn(5, 50)
        )
    }

    suspend fun getSnapshot(): LedgerLogSettings = settingsFlow.first()

    suspend fun setThemeMode(mode: AppThemeMode) {
        context.ledgerDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setBaseCurrency(currency: String) {
        context.ledgerDataStore.edit { it[Keys.BASE_CURRENCY] = currency.uppercase() }
    }

    suspend fun setPrivacyMaskEnabled(enabled: Boolean) {
        context.ledgerDataStore.edit { it[Keys.PRIVACY_MASK] = enabled }
    }

    suspend fun setNotificationCaptureEnabled(enabled: Boolean) {
        context.ledgerDataStore.edit { it[Keys.NOTIF_CAPTURE] = enabled }
    }

    suspend fun setVaultLockEnabled(enabled: Boolean) {
        context.ledgerDataStore.edit { it[Keys.VAULT_LOCK] = enabled }
    }

    suspend fun setBiometricUnlockEnabled(enabled: Boolean) {
        context.ledgerDataStore.edit { it[Keys.BIOMETRIC_UNLOCK] = enabled }
    }

    suspend fun setVaultPinHash(hash: String) {
        context.ledgerDataStore.edit {
            it[Keys.VAULT_PIN_HASH] = hash
            it[Keys.PIN_FAILS] = 0
            it[Keys.PIN_LOCKED_UNTIL] = 0L
        }
    }

    suspend fun setVaultLockTimeoutSec(seconds: Int) {
        context.ledgerDataStore.edit { it[Keys.VAULT_LOCK_TIMEOUT] = seconds.coerceIn(0, 3600) }
    }

    suspend fun updatePinLockoutState(failedAttempts: Int, lockedUntilMs: Long) {
        context.ledgerDataStore.edit {
            it[Keys.PIN_FAILS] = failedAttempts.coerceAtLeast(0)
            it[Keys.PIN_LOCKED_UNTIL] = lockedUntilMs.coerceAtLeast(0L)
        }
    }

    suspend fun setFlagSecureEnabled(enabled: Boolean) {
        context.ledgerDataStore.edit { it[Keys.FLAG_SECURE] = enabled }
    }

    suspend fun recordVaultExport(nowMs: Long = System.currentTimeMillis()) {
        context.ledgerDataStore.edit { it[Keys.LAST_VAULT_EXPORT] = nowMs }
    }

    suspend fun setTaxConfig(model: CapitalGainsModel, taxRateBps: Int) {
        context.ledgerDataStore.edit {
            it[Keys.TAX_MODEL] = model.name
            it[Keys.TAX_RATE_BPS] = taxRateBps.coerceIn(0, 6000)
        }
    }

    suspend fun updateFireParams(
        monthlyContributionMinor: Long,
        targetAnnualSpendMinor: Long,
        expectedReturnBps: Int,
        volatilityBps: Int,
        inflationBps: Int,
        swrBps: Int,
        horizonYears: Int
    ) {
        context.ledgerDataStore.edit {
            it[Keys.FIRE_MONTHLY_CONTRIB] = monthlyContributionMinor.coerceAtLeast(0L)
            it[Keys.FIRE_TARGET_SPEND] = targetAnnualSpendMinor.coerceAtLeast(100_000L)
            it[Keys.FIRE_RETURN_BPS] = expectedReturnBps.coerceIn(100, 2000)
            it[Keys.FIRE_VOL_BPS] = volatilityBps.coerceIn(100, 4500)
            it[Keys.FIRE_INF_BPS] = inflationBps.coerceIn(0, 1500)
            it[Keys.FIRE_SWR_BPS] = swrBps.coerceIn(150, 800)
            it[Keys.FIRE_HORIZON_YRS] = horizonYears.coerceIn(5, 50)
        }
    }
}
