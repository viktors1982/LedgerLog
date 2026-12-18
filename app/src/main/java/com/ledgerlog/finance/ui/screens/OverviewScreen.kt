package com.ledgerlog.finance.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ledgerlog.finance.LedgerLogContainer
import com.ledgerlog.finance.R
import com.ledgerlog.finance.data.local.AccountEntity
import com.ledgerlog.finance.data.local.CategoryEntity
import com.ledgerlog.finance.data.model.AccountType
import com.ledgerlog.finance.data.model.BudgetStatus
import com.ledgerlog.finance.data.model.SupportedCurrencies
import com.ledgerlog.finance.data.prefs.LedgerLogSettings
import com.ledgerlog.finance.domain.LedgerEngine
import com.ledgerlog.finance.domain.SubscriptionBloodhoundEngine
import com.ledgerlog.finance.ui.components.CategoryBreakdownBars
import com.ledgerlog.finance.ui.components.MonthlyCashflowBarChart
import com.ledgerlog.finance.ui.components.NetWorthLineChart
import com.ledgerlog.finance.ui.labelRes
import com.ledgerlog.finance.ui.localizedName
import com.ledgerlog.finance.ui.theme.LedgerColors
import com.ledgerlog.finance.util.AppLocaleManager
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun OverviewScreen(
    container: LedgerLogContainer,
    settings: LedgerLogSettings,
    onNavigateToImport: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val isLv = remember(context.resources.configuration) { AppLocaleManager.isLatvianActive(context) }

    val accounts by container.repository.accountsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val categories by container.repository.categoriesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val transactions by container.repository.transactionsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val fxRates by container.repository.fxRatesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val pendingDrafts by container.repository.pendingDraftsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val pinnedBills by container.repository.recurringBillsFlow.collectAsStateWithLifecycle(initialValue = emptyList())

    val overview = remember(accounts, categories, transactions, fxRates, settings.baseCurrency) {
        LedgerEngine.buildOverview(
            accounts = accounts,
            categories = categories,
            transactions = transactions,
            fxRatesList = fxRates,
            baseCurrency = settings.baseCurrency,
            today = LocalDate.now(),
            monthsHistory = 6
        )
    }

    val bloodhound = remember(transactions, pinnedBills, fxRates, settings.baseCurrency) {
        SubscriptionBloodhoundEngine.analyze(
            transactions = transactions,
            pinnedBills = pinnedBills,
            fxRatesList = fxRates,
            baseCurrency = settings.baseCurrency,
            today = LocalDate.now()
        )
    }

    var showAddAccountDialog by remember { mutableStateOf(false) }
    var editingBudgetCategory by remember { mutableStateOf<CategoryEntity?>(null) }
    var deletingAccount by remember { mutableStateOf<AccountEntity?>(null) }

    val masked = settings.privacyMaskEnabled
    val cur = settings.baseCurrency
    val accountSavedMsg = stringResource(R.string.account_saved)
    val accountDeletedMsg = stringResource(R.string.account_deleted)
    val budgetSavedMsg = stringResource(R.string.budget_saved)
    val demoLoadedMsg = stringResource(R.string.vault_demo_loaded)

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.overview_title),
                            fontWeight = FontWeight.Bold,
                            color = LedgerColors.VaultRose
                        )
                        Text(
                            text = stringResource(R.string.overview_badge_offline),
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            scope.launch {
                                container.settingsRepository.setPrivacyMaskEnabled(!masked)
                                container.repository.refreshWidget()
                            }
                        }
                    ) {
                        Icon(
                            imageVector = if (masked) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            contentDescription = stringResource(
                                if (masked) R.string.overview_privacy_mask_on else R.string.overview_privacy_mask_off
                            ),
                            tint = if (masked) LedgerColors.VaultRose else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { showAddAccountDialog = true }) {
                        Icon(
                            imageVector = Icons.Filled.Add,
                            contentDescription = stringResource(R.string.overview_add_account),
                            tint = LedgerColors.VaultRose
                        )
                    }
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
            if (pendingDrafts.isNotEmpty()) {
                item {
                    Surface(
                        onClick = onNavigateToImport,
                        shape = RoundedCornerShape(16.dp),
                        color = LedgerColors.VaultRose.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, LedgerColors.VaultRose.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Filled.NotificationsActive,
                                contentDescription = null,
                                tint = LedgerColors.VaultRose,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = stringResource(R.string.overview_pending_banner, pendingDrafts.size),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = LedgerColors.RoseBright
                            )
                        }
                    }
                }
            }

            if (accounts.isEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        border = BorderStroke(1.dp, LedgerColors.VaultRose.copy(alpha = 0.4f)),
                        shape = RoundedCornerShape(20.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.overview_empty_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = LedgerColors.VaultRose
                            )
                            Text(
                                text = stringResource(R.string.overview_empty_body),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    onClick = {
                                        scope.launch {
                                            container.repository.loadDemoHouseholdDataset()
                                            snackbarHostState.showSnackbar(demoLoadedMsg)
                                        }
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(stringResource(R.string.overview_load_demo), fontSize = 12.sp)
                                }
                                OutlinedButton(
                                    onClick = { showAddAccountDialog = true }
                                ) {
                                    Text(stringResource(R.string.overview_add_account), fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }

            // Hero Net Worth Card
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    border = BorderStroke(1.dp, LedgerColors.VaultRose.copy(alpha = 0.35f)),
                    shape = RoundedCornerShape(22.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${stringResource(R.string.overview_net_worth)} ($cur)",
                                style = MaterialTheme.typography.labelLarge,
                                color = LedgerColors.RoseBright,
                                fontFamily = FontFamily.Monospace
                            )
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = LedgerColors.Emerald.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = "${stringResource(R.string.overview_savings_rate)} ${String.format(Locale.US, "%.1f%%", overview.currentMonthCashflow.savingsRatePct)}",
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    color = LedgerColors.Emerald
                                )
                            }
                        }

                        Text(
                            text = LedgerEngine.formatMinor(overview.netWorthBaseMinor, cur, masked = masked),
                            style = MaterialTheme.typography.headlineLarge,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            MiniStatTile(
                                label = stringResource(R.string.overview_assets),
                                value = LedgerEngine.formatMinor(overview.totalAssetsBaseMinor, cur, masked = masked),
                                accent = LedgerColors.Emerald,
                                modifier = Modifier.weight(1f)
                            )
                            MiniStatTile(
                                label = stringResource(R.string.overview_liabilities),
                                value = LedgerEngine.formatMinor(overview.totalLiabilitiesBaseMinor, cur, masked = masked),
                                accent = LedgerColors.VaultRose,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column {
                                Text(
                                    text = stringResource(R.string.overview_income_label),
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = LedgerEngine.formatMinor(overview.currentMonthCashflow.incomeBaseMinor, cur, masked = masked),
                                    fontSize = 13.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.SemiBold,
                                    color = LedgerColors.Emerald
                                )
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = stringResource(R.string.overview_expense_label),
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = LedgerEngine.formatMinor(overview.currentMonthCashflow.expenseBaseMinor, cur, masked = masked),
                                    fontSize = 13.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.SemiBold,
                                    color = LedgerColors.VaultRose
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = stringResource(R.string.overview_monthly_cashflow),
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                val net = overview.currentMonthCashflow.netCashflowBaseMinor
                                Text(
                                    text = LedgerEngine.formatMinor(net, cur, masked = masked, showPlusSign = true),
                                    fontSize = 13.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    color = if (net >= 0L) LedgerColors.Emerald else LedgerColors.RedAlert
                                )
                            }
                        }
                    }
                }
            }

            // Net Worth 6-Month Line Chart
            if (overview.netWorthHistory.size >= 2 && accounts.isNotEmpty()) {
                item {
                    SectionCard(title = stringResource(R.string.overview_net_worth_trend)) {
                        NetWorthLineChart(
                            points = overview.netWorthHistory,
                            baseCurrency = cur,
                            privacyMaskEnabled = masked
                        )
                    }
                }
            }

            // Monthly Income vs Expense Bar Chart + Top Spend Breakdown
            if (transactions.isNotEmpty()) {
                item {
                    SectionCard(title = stringResource(R.string.overview_cashflow_trend)) {
                        MonthlyCashflowBarChart(
                            points = overview.monthlyCashflowHistory,
                            incomeLabel = stringResource(R.string.overview_income_label),
                            expenseLabel = stringResource(R.string.overview_expense_label)
                        )
                        if (overview.categorySpendBreakdown.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(14.dp))
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
                            Spacer(modifier = Modifier.height(12.dp))
                            CategoryBreakdownBars(
                                items = overview.categorySpendBreakdown,
                                baseCurrency = cur,
                                isLatvian = isLv,
                                privacyMaskEnabled = masked
                            )
                        }
                    }
                }
            }

            // Accounts Card
            if (overview.accountBalances.isNotEmpty()) {
                item {
                    SectionCard(
                        title = stringResource(R.string.overview_accounts_title),
                        trailingAction = {
                            TextButton(onClick = { showAddAccountDialog = true }) {
                                Text(stringResource(R.string.overview_add_account), color = LedgerColors.VaultRose)
                            }
                        }
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            overview.accountBalances.forEach { ab ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.AccountBalance,
                                            contentDescription = null,
                                            tint = if (ab.nativeBalanceMinor < 0L) LedgerColors.VaultRose else LedgerColors.Emerald,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Column {
                                            Text(
                                                text = ab.account.name,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Text(
                                                text = buildString {
                                                    append(stringResource(ab.account.type.labelRes()))
                                                    if (ab.account.institution.isNotBlank()) append(" · ${ab.account.institution}")
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Column(horizontalAlignment = Alignment.End) {
                                            Text(
                                                text = LedgerEngine.formatMinor(ab.nativeBalanceMinor, ab.account.currency, masked = masked),
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 13.sp,
                                                color = if (ab.nativeBalanceMinor < 0L) LedgerColors.VaultRose else MaterialTheme.colorScheme.onSurface
                                            )
                                            if (ab.account.currency != cur) {
                                                Text(
                                                    text = "≈ ${LedgerEngine.formatMinor(ab.baseBalanceMinor, cur, masked = masked)}",
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = 10.sp,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                        IconButton(
                                            onClick = { deletingAccount = ab.account },
                                            modifier = Modifier.size(30.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.DeleteOutline,
                                                contentDescription = stringResource(R.string.action_delete),
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Category Envelope Budgets Card
            if (overview.categoryBudgets.isNotEmpty()) {
                item {
                    SectionCard(title = stringResource(R.string.overview_budgets_title)) {
                        Text(
                            text = stringResource(R.string.overview_budgets_hint),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            overview.categoryBudgets.forEach { b ->
                                val statusColor = LedgerColors.forBudgetStatus(b.status)
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable { editingBudgetCategory = b.category }
                                        .padding(vertical = 4.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Box(
                                                modifier = Modifier
                                                    .size(8.dp)
                                                    .clip(CircleShape)
                                                    .background(LedgerColors.parseHex(b.category.colorHex))
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = b.category.localizedName(isLv),
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Medium
                                            )
                                        }
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = statusColor.copy(alpha = 0.16f)
                                        ) {
                                            Text(
                                                text = stringResource(b.status.labelRes()),
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = statusColor
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = if (b.budgetBaseMinor > 0L) {
                                                "${LedgerEngine.formatMinor(b.spentBaseMinor, cur, masked)} / ${LedgerEngine.formatMinor(b.budgetBaseMinor, cur, masked)}"
                                            } else {
                                                LedgerEngine.formatMinor(b.spentBaseMinor, cur, masked)
                                            },
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        if (b.budgetBaseMinor > 0L) {
                                            Text(
                                                text = stringResource(
                                                    R.string.overview_projected_eom,
                                                    LedgerEngine.formatMinor(b.projectedMonthEndMinor, cur, masked)
                                                ),
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 10.sp,
                                                color = if (b.status == BudgetStatus.OVERSPENT || b.status == BudgetStatus.FAST_PACE) statusColor else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    if (b.budgetBaseMinor > 0L) {
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(6.dp)
                                                .clip(RoundedCornerShape(3.dp))
                                                .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth(b.usedFraction.coerceIn(0f, 1f))
                                                    .height(6.dp)
                                                    .clip(RoundedCornerShape(3.dp))
                                                    .background(statusColor)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Subscription Bloodhound Card
            item {
                SectionCard(title = stringResource(R.string.overview_subscriptions_title)) {
                    if (bloodhound.subscriptions.isEmpty()) {
                        Text(
                            text = stringResource(R.string.overview_no_subscriptions),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            MiniStatTile(
                                label = stringResource(R.string.overview_annual_burn),
                                value = LedgerEngine.formatMinor(bloodhound.annualizedBurnBaseMinor, cur, masked),
                                accent = LedgerColors.VaultRose,
                                modifier = Modifier.weight(1f)
                            )
                            MiniStatTile(
                                label = stringResource(R.string.overview_upcoming_30d),
                                value = LedgerEngine.formatMinor(bloodhound.upcoming30DayTotalBaseMinor, cur, masked),
                                accent = LedgerColors.Amber,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            bloodhound.subscriptions.take(8).forEach { sub ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                text = sub.displayName,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            if (sub.priceCreepDetected) {
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Icon(
                                                    Icons.Filled.Warning,
                                                    contentDescription = null,
                                                    tint = LedgerColors.Amber,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                            }
                                        }
                                        Text(
                                            text = "${stringResource(sub.cadence.labelRes())} · ${sub.nextExpectedDateIso}",
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        if (sub.priceCreepDetected) {
                                            Text(
                                                text = stringResource(R.string.overview_price_creep_badge, sub.priceCreepPct),
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = LedgerColors.Amber
                                            )
                                        }
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(
                                            text = LedgerEngine.formatMinor(sub.latestNativeMinor, sub.currency, masked),
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp
                                        )
                                        Text(
                                            text = "${LedgerEngine.formatMinor(sub.annualizedBaseMinor, cur, masked, compact = true)}/yr",
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddAccountDialog) {
        AddAccountDialog(
            defaultCurrency = cur,
            onDismiss = { showAddAccountDialog = false },
            onSave = { account ->
                showAddAccountDialog = false
                scope.launch {
                    container.repository.addAccount(account)
                    snackbarHostState.showSnackbar(accountSavedMsg)
                }
            }
        )
    }

    editingBudgetCategory?.let { cat ->
        EditBudgetDialog(
            category = cat,
            isLatvian = isLv,
            baseCurrency = cur,
            onDismiss = { editingBudgetCategory = null },
            onSave = { newBudgetMinor ->
                editingBudgetCategory = null
                scope.launch {
                    container.repository.updateCategoryBudget(cat.id, newBudgetMinor)
                    snackbarHostState.showSnackbar(budgetSavedMsg)
                }
            }
        )
    }

    deletingAccount?.let { acc ->
        AlertDialog(
            onDismissRequest = { deletingAccount = null },
            title = { Text(stringResource(R.string.account_delete_confirm_title), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.account_delete_confirm_body, acc.name)) },
            confirmButton = {
                Button(
                    onClick = {
                        deletingAccount = null
                        scope.launch {
                            container.repository.deleteAccount(acc.id)
                            snackbarHostState.showSnackbar(accountDeletedMsg)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = LedgerColors.RedAlert)
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingAccount = null }) { Text(stringResource(R.string.action_cancel)) }
            }
        )
    }
}

@Composable
internal fun SectionCard(
    title: String,
    trailingAction: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = LedgerColors.RoseBright
                )
                if (trailingAction != null) trailingAction()
            }
            Spacer(modifier = Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
internal fun MiniStatTile(
    label: String,
    value: String,
    accent: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.background.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.30f)),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(
                text = label,
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = value,
                fontSize = 14.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                color = accent,
                maxLines = 1
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddAccountDialog(
    defaultCurrency: String,
    onDismiss: () -> Unit,
    onSave: (AccountEntity) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var institution by remember { mutableStateOf("") }
    var iban by remember { mutableStateOf("") }
    var balanceText by remember { mutableStateOf("0.00") }
    var selectedType by remember { mutableStateOf(AccountType.CHECKING) }
    var isLiabilityBalance by remember { mutableStateOf(selectedType.isLiabilityByDefault) }
    var selectedCurrency by remember { mutableStateOf(defaultCurrency) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.account_dialog_title), fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.account_name_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AccountType.entries.forEach { t ->
                        FilterChip(
                            selected = selectedType == t,
                            onClick = {
                                selectedType = t
                                isLiabilityBalance = t.isLiabilityByDefault
                            },
                            label = { Text(stringResource(t.labelRes()), fontSize = 11.sp) }
                        )
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SupportedCurrencies.DEFAULT_LIST.forEach { c ->
                        FilterChip(
                            selected = selectedCurrency == c,
                            onClick = { selectedCurrency = c },
                            label = { Text(c, fontSize = 11.sp) }
                        )
                    }
                }
                OutlinedTextField(
                    value = balanceText,
                    onValueChange = { balanceText = it },
                    label = { Text("${stringResource(R.string.account_initial_balance_label)} ($selectedCurrency)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.account_is_liability_toggle),
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = isLiabilityBalance,
                        onCheckedChange = { isLiabilityBalance = it }
                    )
                }
                OutlinedTextField(
                    value = institution,
                    onValueChange = { institution = it },
                    label = { Text(stringResource(R.string.account_institution_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = iban,
                    onValueChange = { iban = it.uppercase() },
                    label = { Text(stringResource(R.string.account_iban_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmed = name.trim()
                    if (trimmed.isBlank()) return@Button
                    val rawParsed = LedgerEngine.parseMajorToMinor(balanceText) ?: 0L
                    val signedBalance = if (isLiabilityBalance) -kotlin.math.abs(rawParsed) else rawParsed
                    onSave(
                        AccountEntity(
                            name = trimmed,
                            type = selectedType,
                            currency = selectedCurrency,
                            initialBalanceMinor = signedBalance,
                            iban = iban.trim(),
                            institution = institution.trim()
                        )
                    )
                },
                enabled = name.isNotBlank()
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
private fun EditBudgetDialog(
    category: CategoryEntity,
    isLatvian: Boolean,
    baseCurrency: String,
    onDismiss: () -> Unit,
    onSave: (Long) -> Unit
) {
    val initialMajor = if (category.monthlyBudgetMinor > 0L) {
        "${category.monthlyBudgetMinor / 100L}.${(category.monthlyBudgetMinor % 100L).toString().padStart(2, '0')}"
    } else "0"
    var budgetText by remember(category.id) { mutableStateOf(initialMajor) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                "${stringResource(R.string.budget_dialog_title)} · ${category.localizedName(isLatvian)}",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            OutlinedTextField(
                value = budgetText,
                onValueChange = { budgetText = it },
                label = { Text("${stringResource(R.string.budget_limit_label)} ($baseCurrency)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    val minor = LedgerEngine.parseMajorToMinor(budgetText)?.coerceAtLeast(0L) ?: 0L
                    onSave(minor)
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
