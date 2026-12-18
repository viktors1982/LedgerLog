package com.ledgerlog.finance

import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import androidx.biometric.BiometricManager
import com.ledgerlog.finance.data.local.LedgerLogDatabase
import com.ledgerlog.finance.data.prefs.SettingsRepository
import com.ledgerlog.finance.data.repository.LedgerRepository
import com.ledgerlog.finance.domain.AppSecurityLockEngine
import com.ledgerlog.finance.service.WidgetRefreshWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Process-scoped Vault Lock session state surviving configuration changes
 * (rotation, theme switch, EN/LV locale switch) while locking on cold start & background timeout.
 */
class AppLockSessionController {
    private val _isLocked = MutableStateFlow(false)
    val isLocked: StateFlow<Boolean> = _isLocked.asStateFlow()

    @Volatile
    private var initialized = false

    val isInitialized: Boolean
        get() = initialized

    @Volatile
    private var backgroundedAtMs = 0L

    fun onFirstSettingsLoaded(vaultLockEnabled: Boolean, hasUnlockMethod: Boolean) {
        if (!initialized) {
            initialized = true
            _isLocked.value = vaultLockEnabled && hasUnlockMethod
        } else if (!vaultLockEnabled || !hasUnlockMethod) {
            _isLocked.value = false
        }
    }

    fun onBackgrounded(nowMs: Long = System.currentTimeMillis()) {
        backgroundedAtMs = nowMs
    }

    fun onForegrounded(
        vaultLockEnabled: Boolean,
        hasUnlockMethod: Boolean,
        timeoutSeconds: Int,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val bgAt = backgroundedAtMs
        if (bgAt > 0L) {
            backgroundedAtMs = 0L
            if (AppSecurityLockEngine.shouldRelockAfterBackground(
                    appLockEnabled = vaultLockEnabled,
                    hasUnlockMethod = hasUnlockMethod,
                    backgroundedAtMs = bgAt,
                    resumedAtMs = nowMs,
                    timeoutSeconds = timeoutSeconds
                )
            ) {
                _isLocked.value = true
            }
        }
    }

    fun lockNow() {
        initialized = true
        _isLocked.value = true
    }

    fun unlock() {
        initialized = true
        backgroundedAtMs = 0L
        _isLocked.value = false
    }
}

class LedgerLogContainer(private val appContext: Context) {
    val database: LedgerLogDatabase by lazy { LedgerLogDatabase.create(appContext) }
    val settingsRepository: SettingsRepository by lazy { SettingsRepository(appContext) }
    val repository: LedgerRepository by lazy { LedgerRepository(appContext, database, settingsRepository) }
    val lockSession: AppLockSessionController = AppLockSessionController()

    /**
     * Layer 2 of Triple-Layer Zero-Internet Enforcement:
     * Runtime PackageManager manifest/permission self-audit verifying ZERO INTERNET
     * and ZERO ACCESS_NETWORK_STATE permissions in the installed APK.
     */
    @Suppress("DEPRECATION")
    fun verifyZeroInternetPermission(): Boolean {
        return runCatching {
            val info = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                appContext.packageManager.getPackageInfo(
                    appContext.packageName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong())
                )
            } else {
                appContext.packageManager.getPackageInfo(
                    appContext.packageName,
                    PackageManager.GET_PERMISSIONS
                )
            }
            val requested = info.requestedPermissions?.toList().orEmpty()
            "android.permission.INTERNET" !in requested &&
                "android.permission.ACCESS_NETWORK_STATE" !in requested
        }.getOrDefault(true)
    }

    fun isBiometricHardwareReady(): Boolean {
        return runCatching {
            val bm = BiometricManager.from(appContext)
            val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.BIOMETRIC_WEAK
            bm.canAuthenticate(authenticators) == BiometricManager.BIOMETRIC_SUCCESS
        }.getOrDefault(false)
    }
}

class LedgerLogApp : Application() {
    lateinit var container: LedgerLogContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = LedgerLogContainer(this)
        // Layer 2 Runtime Zero-Internet self-audit on cold start
        check(container.verifyZeroInternetPermission()) {
            "ZERO-INTERNET VIOLATION: LedgerLog APK must not request INTERNET or ACCESS_NETWORK_STATE"
        }
        appScope.launch {
            runCatching { container.repository.ensureDefaultsSeeded() }
        }
        WidgetRefreshWorker.schedule(this)
    }
}
