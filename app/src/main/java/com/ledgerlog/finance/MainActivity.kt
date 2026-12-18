package com.ledgerlog.finance

import android.content.Context
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ledgerlog.finance.data.model.AppThemeMode
import com.ledgerlog.finance.data.prefs.LedgerLogSettings
import com.ledgerlog.finance.ui.navigation.LedgerLogRoot
import com.ledgerlog.finance.ui.theme.LedgerLogTheme
import com.ledgerlog.finance.util.AppLocaleManager
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocaleManager.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)

        val container = (application as LedgerLogApp).container

        setContent {
            val loadedSettings by container.settingsRepository.settingsFlow
                .collectAsStateWithLifecycle(initialValue = null)
            val isLocked by container.lockSession.isLocked.collectAsStateWithLifecycle()
            val scope = rememberCoroutineScope()
            val lifecycleOwner = LocalLifecycleOwner.current
            val latestSettings by rememberUpdatedState(loadedSettings)
            var biometricReady by remember { mutableStateOf(container.isBiometricHardwareReady()) }
            val systemDark = isSystemInDarkTheme()

            val useDarkBars = when (loadedSettings?.themeMode ?: AppThemeMode.OLED_BLACK) {
                AppThemeMode.OLED_BLACK, AppThemeMode.DARK -> true
                AppThemeMode.LIGHT -> false
                AppThemeMode.SYSTEM -> systemDark
            }
            DisposableEffect(useDarkBars) {
                val style = if (useDarkBars) {
                    SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                } else {
                    SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose {}
            }

            LaunchedEffect(loadedSettings?.flagSecureEnabled) {
                val secure = loadedSettings?.flagSecureEnabled ?: false
                if (secure) {
                    window.setFlags(
                        WindowManager.LayoutParams.FLAG_SECURE,
                        WindowManager.LayoutParams.FLAG_SECURE
                    )
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }

            LaunchedEffect(
                loadedSettings?.vaultLockEnabled,
                loadedSettings?.vaultPinHash,
                loadedSettings?.biometricUnlockEnabled,
                biometricReady
            ) {
                val s = loadedSettings ?: return@LaunchedEffect
                val hasMethod = s.vaultPinHash.isNotBlank() || (s.biometricUnlockEnabled && biometricReady)
                container.lockSession.onFirstSettingsLoaded(
                    vaultLockEnabled = s.vaultLockEnabled,
                    hasUnlockMethod = hasMethod
                )
            }

            DisposableEffect(lifecycleOwner) {
                val observer = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_STOP -> {
                            if (!isChangingConfigurations) {
                                container.lockSession.onBackgrounded()
                            }
                        }
                        Lifecycle.Event.ON_START -> {
                            val currentBiometric = container.isBiometricHardwareReady()
                            biometricReady = currentBiometric
                            val s = latestSettings ?: return@LifecycleEventObserver
                            val hasMethod = s.vaultPinHash.isNotBlank() || (s.biometricUnlockEnabled && currentBiometric)
                            container.lockSession.onForegrounded(
                                vaultLockEnabled = s.vaultLockEnabled,
                                hasUnlockMethod = hasMethod,
                                timeoutSeconds = s.vaultLockTimeoutSec
                            )
                        }
                        else -> Unit
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }

            val settings: LedgerLogSettings? = loadedSettings
            if (settings == null) {
                Box(modifier = Modifier.fillMaxSize().background(Color.Black))
            } else {
                val hasUnlockMethod = settings.vaultPinHash.isNotBlank() ||
                    (settings.biometricUnlockEnabled && biometricReady)
                val effectiveLocked = isLocked ||
                    (!container.lockSession.isInitialized && settings.vaultLockEnabled && hasUnlockMethod)

                LedgerLogTheme(themeMode = settings.themeMode) {
                    LedgerLogRoot(
                        container = container,
                        settings = settings,
                        isLocked = effectiveLocked,
                        biometricHardwareReady = biometricReady,
                        onRequestImmediateLock = { container.lockSession.lockNow() },
                        onUpdateLockout = { fails, until ->
                            scope.launch { container.settingsRepository.updatePinLockoutState(fails, until) }
                        },
                        onUnlocked = { container.lockSession.unlock() }
                    )
                }
            }
        }
    }
}
