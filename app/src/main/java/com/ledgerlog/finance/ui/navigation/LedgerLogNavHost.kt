package com.ledgerlog.finance.ui.navigation

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.MoveToInbox
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.ledgerlog.finance.LedgerLogContainer
import com.ledgerlog.finance.R
import com.ledgerlog.finance.data.prefs.LedgerLogSettings
import com.ledgerlog.finance.ui.components.VaultLockGate
import com.ledgerlog.finance.ui.screens.ImportDraftsScreen
import com.ledgerlog.finance.ui.screens.LedgerScreen
import com.ledgerlog.finance.ui.screens.OverviewScreen
import com.ledgerlog.finance.ui.screens.TaxFireScreen
import com.ledgerlog.finance.ui.screens.VaultSettingsScreen
import com.ledgerlog.finance.ui.theme.LedgerColors

private enum class LedgerTab(
    val route: String,
    @StringRes val labelRes: Int,
    val icon: ImageVector
) {
    OVERVIEW("overview", R.string.nav_overview, Icons.Filled.AccountBalanceWallet),
    LEDGER("ledger", R.string.nav_ledger, Icons.AutoMirrored.Filled.ReceiptLong),
    IMPORT("import", R.string.nav_import, Icons.Filled.MoveToInbox),
    TAX_FIRE("tax_fire", R.string.nav_tax_fire, Icons.AutoMirrored.Filled.ShowChart),
    VAULT("vault", R.string.nav_vault, Icons.Filled.Security)
}

@Composable
fun LedgerLogRoot(
    container: LedgerLogContainer,
    settings: LedgerLogSettings,
    isLocked: Boolean,
    biometricHardwareReady: Boolean,
    onRequestImmediateLock: () -> Unit,
    onUpdateLockout: (failedAttempts: Int, lockedUntilMs: Long) -> Unit,
    onUnlocked: () -> Unit
) {
    if (isLocked) {
        VaultLockGate(
            storedPinHash = settings.vaultPinHash,
            biometricEnabled = settings.biometricUnlockEnabled,
            biometricHardwareReady = biometricHardwareReady,
            failedAttempts = settings.pinFailedAttempts,
            lockedUntilEpochMs = settings.pinLockedUntilMs,
            onUpdateLockout = onUpdateLockout,
            onUnlocked = onUnlocked
        )
        return
    }

    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route ?: LedgerTab.OVERVIEW.route
    val pendingDrafts by container.repository.pendingDraftsFlow.collectAsStateWithLifecycle(initialValue = emptyList())

    Scaffold(
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                LedgerTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = currentRoute == tab.route,
                        onClick = {
                            navController.navigate(tab.route) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = {
                            if (tab == LedgerTab.IMPORT && pendingDrafts.isNotEmpty()) {
                                BadgedBox(
                                    badge = {
                                        Badge(containerColor = LedgerColors.VaultRose) {
                                            Text(pendingDrafts.size.toString(), fontSize = 9.sp)
                                        }
                                    }
                                ) {
                                    Icon(tab.icon, contentDescription = null)
                                }
                            } else {
                                Icon(tab.icon, contentDescription = null)
                            }
                        },
                        label = { Text(stringResource(tab.labelRes), fontSize = 10.sp, maxLines = 1) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = LedgerColors.VaultRose,
                            selectedTextColor = LedgerColors.RoseBright,
                            indicatorColor = LedgerColors.VaultRose.copy(alpha = 0.16f)
                        )
                    )
                }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = LedgerTab.OVERVIEW.route,
            modifier = Modifier.padding(innerPadding)
        ) {
            composable(LedgerTab.OVERVIEW.route) {
                OverviewScreen(
                    container = container,
                    settings = settings,
                    onNavigateToImport = {
                        navController.navigate(LedgerTab.IMPORT.route) {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }
                )
            }
            composable(LedgerTab.LEDGER.route) {
                LedgerScreen(container = container, settings = settings)
            }
            composable(LedgerTab.IMPORT.route) {
                ImportDraftsScreen(container = container, settings = settings)
            }
            composable(LedgerTab.TAX_FIRE.route) {
                TaxFireScreen(container = container, settings = settings)
            }
            composable(LedgerTab.VAULT.route) {
                VaultSettingsScreen(
                    container = container,
                    settings = settings,
                    biometricHardwareReady = biometricHardwareReady,
                    onRequestImmediateLock = onRequestImmediateLock
                )
            }
        }
    }
}
