package com.ledgerlog.finance.ui.screens

import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ledgerlog.finance.BuildConfig
import com.ledgerlog.finance.LedgerLogContainer
import com.ledgerlog.finance.R
import com.ledgerlog.finance.data.local.FxRateEntity
import com.ledgerlog.finance.data.model.AccountType
import com.ledgerlog.finance.data.model.AppThemeMode
import com.ledgerlog.finance.data.model.SupportedCurrencies
import com.ledgerlog.finance.data.prefs.LedgerLogSettings
import com.ledgerlog.finance.domain.AppSecurityLockEngine
import com.ledgerlog.finance.domain.ExportDocument
import com.ledgerlog.finance.domain.FireSimulationParams
import com.ledgerlog.finance.domain.LedgerEngine
import com.ledgerlog.finance.domain.LedgerVaultCrypto
import com.ledgerlog.finance.domain.PassphraseStrength
import com.ledgerlog.finance.domain.SubscriptionBloodhoundEngine
import com.ledgerlog.finance.domain.TaxAndFireEngine
import com.ledgerlog.finance.domain.VaultDecryptOutcome
import com.ledgerlog.finance.ui.auditCheckLabelRes
import com.ledgerlog.finance.ui.labelRes
import com.ledgerlog.finance.ui.theme.LedgerColors
import com.ledgerlog.finance.util.AppLanguage
import com.ledgerlog.finance.util.AppLocaleManager
import com.ledgerlog.finance.util.WealthStoryCardRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.charset.StandardCharsets
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun VaultSettingsScreen(
    container: LedgerLogContainer,
    settings: LedgerLogSettings,
    biometricHardwareReady: Boolean,
    onRequestImmediateLock: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val fxRates by container.repository.fxRatesFlow.collectAsStateWithLifecycle(initialValue = emptyList())

    val zeroInternetOk = remember { container.verifyZeroInternetPermission() }
    val audit = remember(zeroInternetOk, settings, biometricHardwareReady) {
        LedgerVaultCrypto.evaluatePrivacyAudit(
            zeroInternetVerified = zeroInternetOk,
            settings = settings,
            biometricHardwareReady = biometricHardwareReady
        )
    }

    var currentLanguage by remember { mutableStateOf(AppLocaleManager.getCurrentLanguage(context)) }
    var showPinDialog by remember { mutableStateOf(false) }
    var showExportPassphraseDialog by remember { mutableStateOf(false) }
    var pendingEncryptedRestoreContent by remember { mutableStateOf<String?>(null) }
    var editingFxRate by remember { mutableStateOf<FxRateEntity?>(null) }
    var showClearConfirm by remember { mutableStateOf(false) }

    val pinSavedMsg = stringResource(R.string.vault_pin_saved)
    val restoreFailedMsg = stringResource(R.string.vault_restore_failed)
    val demoLoadedMsg = stringResource(R.string.vault_demo_loaded)
    val demoClearedMsg = stringResource(R.string.vault_demo_cleared)
    val loghubMissingMsg = stringResource(R.string.vault_loghub_missing)

    val vaultImportPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val raw = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { LedgerVaultCrypto.readBoundedText(it) }
                }.getOrNull()
            }
            if (raw.isNullOrBlank()) {
                snackbarHostState.showSnackbar(restoreFailedMsg)
            } else if (LedgerVaultCrypto.isEncryptedLedgerVault(raw)) {
                pendingEncryptedRestoreContent = raw
            } else {
                val snap = withContext(Dispatchers.Default) { LedgerVaultCrypto.parseBackupJson(raw) }
                if (snap == null) {
                    snackbarHostState.showSnackbar(restoreFailedMsg)
                } else {
                    container.repository.restoreBackupSnapshot(snap)
                    snackbarHostState.showSnackbar(
                        context.getString(R.string.vault_restore_success, snap.accounts.size, snap.transactions.size)
                    )
                }
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.vault_title),
                        fontWeight = FontWeight.Bold,
                        color = LedgerColors.VaultRose
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Section 1: Privacy Audit Card
            item {
                SectionCard(
                    title = stringResource(R.string.vault_audit_title),
                    trailingAction = {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (audit.score0to100 >= 80) LedgerColors.Emerald.copy(alpha = 0.16f) else LedgerColors.Amber.copy(alpha = 0.16f)
                        ) {
                            Text(
                                text = stringResource(R.string.vault_audit_score, audit.score0to100),
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                color = if (audit.score0to100 >= 80) LedgerColors.Emerald else LedgerColors.Amber
                            )
                        }
                    }
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        audit.checks.forEach { chk ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (chk.passed) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                                    contentDescription = null,
                                    tint = if (chk.passed) LedgerColors.Emerald else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = stringResource(auditCheckLabelRes(chk.id)),
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "+${chk.weight}",
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = if (chk.passed) LedgerColors.Emerald else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // Section 2: Vault Lock, Privacy Mask & FLAG_SECURE
            item {
                SectionCard(title = stringResource(R.string.vault_privacy_section)) {
                    SettingSwitchRow(
                        title = stringResource(R.string.vault_privacy_mask_title),
                        subtitle = stringResource(R.string.vault_privacy_mask_sub),
                        checked = settings.privacyMaskEnabled,
                        onCheckedChange = { enabled ->
                            scope.launch {
                                container.settingsRepository.setPrivacyMaskEnabled(enabled)
                                container.repository.refreshWidget()
                            }
                        }
                    )
                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))

                    SettingSwitchRow(
                        title = stringResource(R.string.vault_lock_toggle),
                        checked = settings.vaultLockEnabled,
                        onCheckedChange = { enabled ->
                            scope.launch { container.settingsRepository.setVaultLockEnabled(enabled) }
                        }
                    )
                    if (biometricHardwareReady) {
                        SettingSwitchRow(
                            title = stringResource(R.string.vault_biometric_toggle),
                            checked = settings.biometricUnlockEnabled,
                            onCheckedChange = { enabled ->
                                scope.launch { container.settingsRepository.setBiometricUnlockEnabled(enabled) }
                            }
                        )
                    }
                    SettingSwitchRow(
                        title = stringResource(R.string.vault_flag_secure_toggle),
                        checked = settings.flagSecureEnabled,
                        onCheckedChange = { enabled ->
                            scope.launch { container.settingsRepository.setFlagSecureEnabled(enabled) }
                        }
                    )

                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.vault_timeout_label),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(0 to "0s", 30 to "30s", 60 to "1m", 300 to "5m").forEach { (sec, lbl) ->
                            FilterChip(
                                selected = settings.vaultLockTimeoutSec == sec,
                                onClick = { scope.launch { container.settingsRepository.setVaultLockTimeoutSec(sec) } },
                                label = { Text(lbl, fontSize = 11.sp) }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { showPinDialog = true },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.vault_set_pin), fontSize = 11.sp)
                        }
                        val canLockNow = settings.vaultPinHash.isNotBlank() ||
                            (settings.biometricUnlockEnabled && biometricHardwareReady)
                        Button(
                            onClick = onRequestImmediateLock,
                            enabled = canLockNow
                        ) {
                            Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.vault_lock_now), fontSize = 11.sp)
                        }
                    }
                }
            }

            // Section 3: Encrypted Vault & Exports + 1080x1350 Story Card
            item {
                SectionCard(title = stringResource(R.string.vault_backup_section)) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { showExportPassphraseDialog = true },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Filled.Shield, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.vault_export_encrypted), fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = { vaultImportPicker.launch(arrayOf("application/json", "text/*", "*/*")) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.vault_import_encrypted), fontSize = 12.sp)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        val file = withContext(Dispatchers.IO) {
                                            val snap = container.repository.createBackupSnapshot()
                                            val doc = LedgerVaultCrypto.exportTransactionsCsv(
                                                transactions = snap.transactions,
                                                accountsById = snap.accounts.associateBy { it.id },
                                                categoriesById = snap.categories.associateBy { it.id }
                                            )
                                            writeExportDocumentFile(context, doc)
                                        }
                                        shareFile(context, file, "text/csv")
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(stringResource(R.string.vault_export_csv), fontSize = 11.sp)
                            }
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        val doc = withContext(Dispatchers.Default) {
                                            val snap = container.repository.createBackupSnapshot()
                                            val ov = LedgerEngine.buildOverview(
                                                snap.accounts, snap.categories, snap.transactions, snap.fxRates, settings.baseCurrency
                                            )
                                            val subs = SubscriptionBloodhoundEngine.analyze(
                                                snap.transactions, snap.recurringBills, snap.fxRates, settings.baseCurrency
                                            )
                                            val tax = TaxAndFireEngine.evaluateCapitalGains(
                                                snap.investmentEvents, settings.taxModel, settings.taxRateBps, settings.baseCurrency, snap.fxRates
                                            )
                                            val invPortfolio = ov.accountBalances
                                                .filter { it.account.type == AccountType.INVESTMENT || it.account.type == AccountType.SAVINGS }
                                                .sumOf { it.baseBalanceMinor.coerceAtLeast(0L) }
                                                .takeIf { it > 0L } ?: ov.netWorthBaseMinor.coerceAtLeast(0L)
                                            val fire = TaxAndFireEngine.runMonteCarloFire(
                                                FireSimulationParams(
                                                    initialPortfolioMinor = invPortfolio,
                                                    monthlyContributionMinor = settings.fireMonthlyContributionMinor,
                                                    targetAnnualSpendMinor = settings.fireTargetAnnualSpendMinor,
                                                    expectedAnnualReturnPct = settings.fireExpectedReturnBps / 100.0,
                                                    annualVolatilityPct = settings.fireVolatilityBps / 100.0,
                                                    annualInflationPct = settings.fireInflationBps / 100.0,
                                                    safeWithdrawalRatePct = settings.fireSwrBps / 100.0,
                                                    horizonYears = settings.fireHorizonYears
                                                )
                                            )
                                            LedgerVaultCrypto.exportFinancialMarkdownReport(
                                                ov, subs, tax, fire, masked = settings.privacyMaskEnabled
                                            )
                                        }
                                        val file = withContext(Dispatchers.IO) {
                                            writeExportDocumentFile(context, doc)
                                        }
                                        shareFile(context, file, doc.mimeType)
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(stringResource(R.string.vault_export_md), fontSize = 11.sp)
                            }
                        }

                        Button(
                            onClick = {
                                scope.launch {
                                    val pngFile = withContext(Dispatchers.Default) {
                                        val snap = container.repository.createBackupSnapshot()
                                        val ov = LedgerEngine.buildOverview(
                                            snap.accounts, snap.categories, snap.transactions, snap.fxRates, settings.baseCurrency
                                        )
                                        val subs = SubscriptionBloodhoundEngine.analyze(
                                            snap.transactions, snap.recurringBills, snap.fxRates, settings.baseCurrency
                                        )
                                        val invPortfolio = ov.accountBalances
                                            .filter { it.account.type == AccountType.INVESTMENT || it.account.type == AccountType.SAVINGS }
                                            .sumOf { it.baseBalanceMinor.coerceAtLeast(0L) }
                                            .takeIf { it > 0L } ?: ov.netWorthBaseMinor.coerceAtLeast(0L)
                                        val fire = TaxAndFireEngine.runMonteCarloFire(
                                            FireSimulationParams(
                                                initialPortfolioMinor = invPortfolio,
                                                monthlyContributionMinor = settings.fireMonthlyContributionMinor,
                                                targetAnnualSpendMinor = settings.fireTargetAnnualSpendMinor,
                                                expectedAnnualReturnPct = settings.fireExpectedReturnBps / 100.0,
                                                annualVolatilityPct = settings.fireVolatilityBps / 100.0,
                                                annualInflationPct = settings.fireInflationBps / 100.0,
                                                safeWithdrawalRatePct = settings.fireSwrBps / 100.0,
                                                horizonYears = settings.fireHorizonYears
                                            )
                                        )
                                        WealthStoryCardRenderer.renderToFile(
                                            context = context,
                                            overview = ov,
                                            subscriptions = subs,
                                            fireResult = fire,
                                            privacyMaskEnabled = settings.privacyMaskEnabled,
                                            dateIso = LocalDate.now().toString()
                                        )
                                    }
                                    shareFile(context, pngFile, "image/png")
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.vault_export_card), fontSize = 12.sp)
                        }
                    }
                }
            }

            // Section 4: Base Currency & Local Offline FX Rates
            item {
                SectionCard(
                    title = stringResource(R.string.vault_fx_section),
                    trailingAction = {
                        TextButton(onClick = { scope.launch { container.repository.resetDefaultFxRates() } }) {
                            Text(stringResource(R.string.vault_fx_reset), fontSize = 11.sp, color = LedgerColors.VaultRose)
                        }
                    }
                ) {
                    Text(
                        text = stringResource(R.string.vault_fx_sub),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SupportedCurrencies.DEFAULT_LIST.forEach { cur ->
                            FilterChip(
                                selected = settings.baseCurrency == cur,
                                onClick = {
                                    scope.launch {
                                        container.settingsRepository.setBaseCurrency(cur)
                                        container.repository.refreshWidget()
                                    }
                                },
                                label = { Text(cur, fontSize = 11.sp) }
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    val displayRates = if (fxRates.isNotEmpty()) fxRates else LedgerEngine.defaultFxRates()
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        displayRates.filter { it.currency != "EUR" }.forEach { r ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { editingFxRate = r }
                                    .padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("1 ${r.currency}", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                Text(
                                    text = "= ${LedgerEngine.formatFxMicros(r.rateToEurMicros)} EUR",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    color = LedgerColors.RoseBright
                                )
                            }
                        }
                    }
                }
            }

            // Section 5: 6-Month Baltic Household Demo
            item {
                SectionCard(title = stringResource(R.string.vault_demo_section)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                scope.launch {
                                    container.repository.loadDemoHouseholdDataset()
                                    snackbarHostState.showSnackbar(demoLoadedMsg)
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.vault_demo_load), fontSize = 11.sp)
                        }
                        OutlinedButton(
                            onClick = { showClearConfirm = true },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = LedgerColors.RedAlert)
                        ) {
                            Text(stringResource(R.string.vault_demo_clear), fontSize = 11.sp)
                        }
                    }
                }
            }

            // Section 6: Appearance, Language & LogHub
            item {
                SectionCard(title = stringResource(R.string.vault_appearance_section)) {
                    Text(stringResource(R.string.vault_theme_label), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AppThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = settings.themeMode == mode,
                                onClick = { scope.launch { container.settingsRepository.setThemeMode(mode) } },
                                label = { Text(stringResource(mode.labelRes()), fontSize = 11.sp) }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Text(stringResource(R.string.vault_lang_label), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AppLanguage.entries.forEach { lang ->
                            FilterChip(
                                selected = currentLanguage == lang,
                                onClick = {
                                    currentLanguage = lang
                                    AppLocaleManager.setLanguage(context, lang)
                                    scope.launch { container.repository.refreshWidget() }
                                },
                                label = { Text(stringResource(lang.labelRes()), fontSize = 11.sp) }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = {
                            val hubIntent = Intent("com.loghub.suite.ACTION_CHECK_UPDATES").apply {
                                putExtra("extra_package_id", context.packageName)
                                putExtra("extra_auto_check", true)
                            }
                            val launched = runCatching {
                                if (hubIntent.resolveActivity(context.packageManager) != null) {
                                    context.startActivity(hubIntent)
                                    true
                                } else false
                            }.getOrDefault(false)
                            if (!launched) {
                                scope.launch { snackbarHostState.showSnackbar(loghubMissingMsg) }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Filled.SystemUpdate, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.vault_loghub_check), fontSize = 12.sp)
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = stringResource(
                            R.string.vault_version_footer,
                            BuildConfig.VERSION_NAME,
                            BuildConfig.APPLICATION_ID
                        ),
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }

    if (showPinDialog) {
        SetPinDialog(
            onDismiss = { showPinDialog = false },
            onSavePin = { rawPin ->
                showPinDialog = false
                scope.launch {
                    val hash = withContext(Dispatchers.Default) { AppSecurityLockEngine.hashPin(rawPin) }
                    container.settingsRepository.setVaultPinHash(hash)
                    container.settingsRepository.setVaultLockEnabled(true)
                    snackbarHostState.showSnackbar(pinSavedMsg)
                }
            }
        )
    }

    if (showExportPassphraseDialog) {
        PassphraseDialog(
            title = stringResource(R.string.vault_passphrase_title),
            showStrength = true,
            onDismiss = { showExportPassphraseDialog = false },
            onConfirm = { pass ->
                showExportPassphraseDialog = false
                scope.launch {
                    val doc = withContext(Dispatchers.Default) {
                        val snap = container.repository.createBackupSnapshot()
                        val json = LedgerVaultCrypto.serializeBackupJson(snap)
                        LedgerVaultCrypto.encryptVault(json, pass.toCharArray())
                    }
                    val file = withContext(Dispatchers.IO) {
                        writeExportDocumentFile(context, doc)
                    }
                    container.settingsRepository.recordVaultExport()
                    shareFile(context, file, doc.mimeType)
                }
            }
        )
    }

    pendingEncryptedRestoreContent?.let { vaultRaw ->
        PassphraseDialog(
            title = stringResource(R.string.vault_decrypt_title),
            showStrength = false,
            onDismiss = { pendingEncryptedRestoreContent = null },
            onConfirm = { pass ->
                pendingEncryptedRestoreContent = null
                scope.launch {
                    val outcome = withContext(Dispatchers.Default) {
                        LedgerVaultCrypto.decryptVault(vaultRaw, pass.toCharArray())
                    }
                    when (outcome) {
                        is VaultDecryptOutcome.Success -> {
                            val snap = withContext(Dispatchers.Default) {
                                LedgerVaultCrypto.parseBackupJson(outcome.plaintextJson)
                            }
                            if (snap == null) {
                                snackbarHostState.showSnackbar(restoreFailedMsg)
                            } else {
                                container.repository.restoreBackupSnapshot(snap)
                                snackbarHostState.showSnackbar(
                                    context.getString(R.string.vault_restore_success, snap.accounts.size, snap.transactions.size)
                                )
                            }
                        }
                        is VaultDecryptOutcome.Failure -> {
                            snackbarHostState.showSnackbar(restoreFailedMsg)
                        }
                    }
                }
            }
        )
    }

    editingFxRate?.let { fx ->
        var rateInput by remember(fx.currency) { mutableStateOf(LedgerEngine.formatFxMicros(fx.rateToEurMicros)) }
        AlertDialog(
            onDismissRequest = { editingFxRate = null },
            title = { Text(stringResource(R.string.vault_fx_edit_title, fx.currency), fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = rateInput,
                    onValueChange = { rateInput = it },
                    label = { Text(stringResource(R.string.vault_fx_edit_label, fx.currency)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val micros = LedgerEngine.parseFxRateToMicros(rateInput) ?: return@Button
                        editingFxRate = null
                        scope.launch { container.repository.upsertFxRate(fx.currency, micros) }
                    }
                ) {
                    Text(stringResource(R.string.action_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { editingFxRate = null }) { Text(stringResource(R.string.action_cancel)) }
            }
        )
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text(stringResource(R.string.vault_clear_confirm_title), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.vault_clear_confirm_body)) },
            confirmButton = {
                Button(
                    onClick = {
                        showClearConfirm = false
                        scope.launch {
                            container.repository.clearAllUserData()
                            snackbarHostState.showSnackbar(demoClearedMsg)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = LedgerColors.RedAlert)
                ) {
                    Text(stringResource(R.string.action_clear))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text(stringResource(R.string.action_cancel)) }
            }
        )
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SetPinDialog(
    onDismiss: () -> Unit,
    onSavePin: (String) -> Unit
) {
    var pin1 by remember { mutableStateOf("") }
    var pin2 by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }
    val mismatchMsg = stringResource(R.string.vault_pin_mismatch)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.vault_pin_dialog_title), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = pin1,
                    onValueChange = { if (it.length <= 8 && it.all(Char::isDigit)) { pin1 = it; err = null } },
                    label = { Text(stringResource(R.string.vault_pin_label)) },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = pin2,
                    onValueChange = { if (it.length <= 8 && it.all(Char::isDigit)) { pin2 = it; err = null } },
                    label = { Text(stringResource(R.string.vault_pin_confirm_label)) },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (err != null) Text(err!!, color = LedgerColors.RedAlert, fontSize = 12.sp)
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (AppSecurityLockEngine.isValidPinFormat(pin1) && pin1 == pin2) {
                        onSavePin(pin1)
                    } else {
                        err = mismatchMsg
                    }
                }
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}

@Composable
private fun PassphraseDialog(
    title: String,
    showStrength: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var pass by remember { mutableStateOf("") }
    val strength = remember(pass) { LedgerVaultCrypto.evaluatePassphraseStrength(pass) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = pass,
                    onValueChange = { pass = it },
                    label = { Text(stringResource(R.string.vault_passphrase_hint)) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (showStrength && pass.isNotEmpty()) {
                    val (lblRes, color) = when (strength) {
                        PassphraseStrength.WEAK -> R.string.vault_strength_weak to LedgerColors.RedAlert
                        PassphraseStrength.FAIR -> R.string.vault_strength_fair to LedgerColors.Amber
                        PassphraseStrength.STRONG -> R.string.vault_strength_strong to LedgerColors.Emerald
                    }
                    Text(stringResource(lblRes), color = color, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(pass) },
                enabled = pass.isNotEmpty()
            ) {
                Text(stringResource(R.string.action_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}

private fun writeExportDocumentFile(context: Context, doc: ExportDocument): File {
    val dir = File(context.cacheDir, "exports").apply { mkdirs() }
    val file = File(dir, doc.fileName)
    file.writeText(doc.content, StandardCharsets.UTF_8)
    return file
}

private fun shareFile(context: Context, file: File, mimeType: String) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val shareIntent = Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(shareIntent, file.name))
}
