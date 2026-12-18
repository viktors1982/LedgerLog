package com.ledgerlog.finance.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ledgerlog.finance.LedgerLogContainer
import com.ledgerlog.finance.R
import com.ledgerlog.finance.data.local.InvestmentEventEntity
import com.ledgerlog.finance.data.model.AccountType
import com.ledgerlog.finance.data.model.CapitalGainsModel
import com.ledgerlog.finance.data.model.InvestmentEventType
import com.ledgerlog.finance.data.prefs.LedgerLogSettings
import com.ledgerlog.finance.domain.BankImportEngine
import com.ledgerlog.finance.domain.FireSimulationParams
import com.ledgerlog.finance.domain.FireSimulationResult
import com.ledgerlog.finance.domain.LedgerEngine
import com.ledgerlog.finance.domain.TaxAndFireEngine
import com.ledgerlog.finance.ui.components.MonteCarloFanChart
import com.ledgerlog.finance.ui.labelRes
import com.ledgerlog.finance.ui.theme.LedgerColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TaxFireScreen(
    container: LedgerLogContainer,
    settings: LedgerLogSettings
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val accounts by container.repository.accountsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val transactions by container.repository.transactionsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val fxRates by container.repository.fxRatesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val investmentEvents by container.repository.investmentEventsFlow.collectAsStateWithLifecycle(initialValue = emptyList())

    val cur = settings.baseCurrency
    val masked = settings.privacyMaskEnabled

    // Derive current investable portfolio automatically from Investment + Savings accounts (or Net Worth if positive)
    val initialPortfolioMinor = remember(accounts, transactions, fxRates, cur) {
        val fxMap = LedgerEngine.buildFxMap(fxRates)
        val balances = LedgerEngine.computeAccountBalances(accounts, transactions, cur, fxMap)
        val invSum = balances
            .filter { it.account.type == AccountType.INVESTMENT || it.account.type == AccountType.SAVINGS }
            .sumOf { it.baseBalanceMinor.coerceAtLeast(0L) }
        if (invSum > 0L) invSum else balances.sumOf { it.baseBalanceMinor }.coerceAtLeast(0L)
    }

    // Capital Gains state
    var selectedTaxModel by remember(settings.taxModel) { mutableStateOf(settings.taxModel) }
    var taxRatePct by remember(settings.taxRateBps) { mutableFloatStateOf(settings.taxRateBps / 100f) }
    var showAddEventDialog by remember { mutableStateOf(false) }

    val taxReport = remember(investmentEvents, selectedTaxModel, taxRatePct, fxRates, cur) {
        TaxAndFireEngine.evaluateCapitalGains(
            events = investmentEvents,
            model = selectedTaxModel,
            taxRateBps = (taxRatePct * 100f).roundToInt(),
            baseCurrency = cur,
            fxRatesList = fxRates
        )
    }

    // FIRE Lab interactive state
    var monthlyContribText by remember(settings.fireMonthlyContributionMinor) {
        mutableStateOf(formatEditableMajor(settings.fireMonthlyContributionMinor))
    }
    var targetSpendText by remember(settings.fireTargetAnnualSpendMinor) {
        mutableStateOf(formatEditableMajor(settings.fireTargetAnnualSpendMinor))
    }
    var expectedReturnPct by remember(settings.fireExpectedReturnBps) {
        mutableFloatStateOf(settings.fireExpectedReturnBps / 100f)
    }
    var volatilityPct by remember(settings.fireVolatilityBps) {
        mutableFloatStateOf(settings.fireVolatilityBps / 100f)
    }
    var inflationPct by remember(settings.fireInflationBps) {
        mutableFloatStateOf(settings.fireInflationBps / 100f)
    }
    var swrPct by remember(settings.fireSwrBps) {
        mutableFloatStateOf(settings.fireSwrBps / 100f)
    }
    var horizonYears by remember(settings.fireHorizonYears) {
        mutableIntStateOf(settings.fireHorizonYears)
    }

    val fireParams = remember(
        initialPortfolioMinor,
        monthlyContribText,
        targetSpendText,
        expectedReturnPct,
        volatilityPct,
        inflationPct,
        swrPct,
        horizonYears
    ) {
        val contrib = LedgerEngine.parseMajorToMinor(monthlyContribText)?.coerceAtLeast(0L)
            ?: settings.fireMonthlyContributionMinor
        val spend = LedgerEngine.parseMajorToMinor(targetSpendText)?.coerceAtLeast(100_000L)
            ?: settings.fireTargetAnnualSpendMinor
        FireSimulationParams(
            initialPortfolioMinor = initialPortfolioMinor,
            monthlyContributionMinor = contrib,
            targetAnnualSpendMinor = spend,
            expectedAnnualReturnPct = expectedReturnPct.toDouble(),
            annualVolatilityPct = volatilityPct.toDouble(),
            annualInflationPct = inflationPct.toDouble(),
            safeWithdrawalRatePct = swrPct.toDouble(),
            horizonYears = horizonYears,
            runs = 10_000,
            seed = 2026_05_01L
        )
    }

    var fireResult by remember { mutableStateOf<FireSimulationResult?>(null) }
    LaunchedEffect(fireParams) {
        if (fireResult != null) {
            delay(60L)
        }
        fireResult = withContext(Dispatchers.Default) {
            TaxAndFireEngine.runMonteCarloFire(fireParams)
        }
    }

    val fireSavedMsg = stringResource(R.string.fire_params_saved)

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.tax_fire_title),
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
            // Section 1: Capital Gains Tax Estimator
            item {
                SectionCard(
                    title = stringResource(R.string.tax_section_title),
                    trailingAction = {
                        TextButton(onClick = { showAddEventDialog = true }) {
                            Text(stringResource(R.string.tax_add_event), color = LedgerColors.VaultRose, fontSize = 12.sp)
                        }
                    }
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = LedgerColors.Amber.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, LedgerColors.Amber.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Filled.Info,
                                contentDescription = null,
                                tint = LedgerColors.Amber,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.tax_disclaimer),
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        CapitalGainsModel.entries.forEach { m ->
                            FilterChip(
                                selected = selectedTaxModel == m,
                                onClick = {
                                    selectedTaxModel = m
                                    scope.launch {
                                        container.settingsRepository.setTaxConfig(m, (taxRatePct * 100f).roundToInt())
                                    }
                                },
                                label = { Text(stringResource(m.labelRes()), fontSize = 11.sp) }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(stringResource(R.string.tax_rate_label), fontSize = 12.sp)
                        Text(
                            text = String.format(Locale.US, "%.1f%%", taxRatePct),
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = LedgerColors.VaultRose
                        )
                    }
                    Slider(
                        value = taxRatePct,
                        onValueChange = { taxRatePct = (it * 2f).roundToInt() / 2f },
                        onValueChangeFinished = {
                            scope.launch {
                                container.settingsRepository.setTaxConfig(
                                    selectedTaxModel,
                                    (taxRatePct * 100f).roundToInt()
                                )
                            }
                        },
                        valueRange = 0f..45f
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        MiniStatTile(
                            label = stringResource(R.string.tax_estimated_due),
                            value = LedgerEngine.formatMinor(taxReport.estimatedTaxMinor, cur, masked),
                            accent = LedgerColors.VaultRose,
                            modifier = Modifier.weight(1f)
                        )
                        MiniStatTile(
                            label = stringResource(R.string.tax_deferral_savings),
                            value = LedgerEngine.formatMinor(taxReport.deferralSavingsVsFifoMinor, cur, masked, showPlusSign = true),
                            accent = LedgerColors.Emerald,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        TaxRow(
                            stringResource(R.string.tax_contributions),
                            LedgerEngine.formatMinor(taxReport.cumulativeContributionsMinor, cur, masked)
                        )
                        TaxRow(
                            stringResource(R.string.tax_withdrawals),
                            LedgerEngine.formatMinor(taxReport.cumulativeWithdrawalsMinor, cur, masked)
                        )
                        if (selectedTaxModel == CapitalGainsModel.LV_INVESTMENT_ACCOUNT) {
                            TaxRow(
                                stringResource(R.string.tax_headroom),
                                LedgerEngine.formatMinor(taxReport.taxFreeWithdrawalHeadroomMinor, cur, masked),
                                valueColor = LedgerColors.Emerald
                            )
                        }
                        TaxRow(
                            stringResource(R.string.tax_net_realized),
                            LedgerEngine.formatMinor(taxReport.netRealizedGainMinor, cur, masked, showPlusSign = true)
                        )
                        TaxRow(
                            stringResource(R.string.tax_dividends),
                            LedgerEngine.formatMinor(taxReport.dividendsMinor, cur, masked)
                        )
                    }

                    if (investmentEvents.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.tax_events_title, investmentEvents.size),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            investmentEvents.reversed().take(6).forEach { ev ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${stringResource(ev.eventType.labelRes())} · ${ev.ticker}",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = "${ev.dateIso}${if (ev.isInvestmentAccount) " · LV IK" else ""}",
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = LedgerEngine.formatMinor(ev.totalAmountMinor, ev.currency, masked),
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        IconButton(
                                            onClick = { scope.launch { container.repository.deleteInvestmentEvent(ev.id) } },
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Icon(
                                                Icons.Filled.DeleteOutline,
                                                contentDescription = stringResource(R.string.action_delete),
                                                modifier = Modifier.size(16.dp),
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Section 2: 10,000-Run Monte Carlo FIRE Lab
            item {
                SectionCard(title = stringResource(R.string.fire_section_title)) {
                    Text(
                        text = stringResource(R.string.fire_subtitle),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    fireResult?.let { res ->
                        val yearsStr = res.medianYearsToFi?.let { String.format(Locale.US, "%.1f y", it) }
                            ?: ">${res.params.horizonYears} y"

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            MiniStatTile(
                                label = stringResource(R.string.fire_success_prob),
                                value = String.format(Locale.US, "%.1f%%", res.successProbabilityPct),
                                accent = if (res.successProbabilityPct >= 80.0) LedgerColors.Emerald else if (res.successProbabilityPct >= 50.0) LedgerColors.Amber else LedgerColors.VaultRose,
                                modifier = Modifier.weight(1f)
                            )
                            MiniStatTile(
                                label = stringResource(R.string.fire_years_to_fi),
                                value = yearsStr,
                                accent = LedgerColors.VaultRose,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            MiniStatTile(
                                label = stringResource(R.string.fire_fi_number),
                                value = LedgerEngine.formatMinor(res.fiNumberMinor, cur, masked, compact = true),
                                accent = LedgerColors.Sky,
                                modifier = Modifier.weight(1f)
                            )
                            MiniStatTile(
                                label = stringResource(R.string.fire_coast_fire),
                                value = LedgerEngine.formatMinor(res.coastFireNumberMinor, cur, masked, compact = true),
                                accent = LedgerColors.Violet,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Spacer(modifier = Modifier.height(14.dp))
                        MonteCarloFanChart(
                            result = res,
                            baseCurrency = cur,
                            privacyMaskEnabled = masked
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                    Spacer(modifier = Modifier.height(10.dp))

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = monthlyContribText,
                            onValueChange = { monthlyContribText = it },
                            label = { Text("${stringResource(R.string.fire_monthly_contrib)} ($cur)", fontSize = 11.sp) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = targetSpendText,
                            onValueChange = { targetSpendText = it },
                            label = { Text("${stringResource(R.string.fire_target_spend)} ($cur)", fontSize = 11.sp) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Text(stringResource(R.string.fire_return_pct, expectedReturnPct), fontSize = 12.sp)
                    Slider(
                        value = expectedReturnPct,
                        onValueChange = { expectedReturnPct = (it * 2f).roundToInt() / 2f },
                        valueRange = 2f..14f
                    )

                    Text(stringResource(R.string.fire_vol_pct, volatilityPct), fontSize = 12.sp)
                    Slider(
                        value = volatilityPct,
                        onValueChange = { volatilityPct = it.roundToInt().toFloat() },
                        valueRange = 4f..30f
                    )

                    Text(stringResource(R.string.fire_inflation_pct, inflationPct), fontSize = 12.sp)
                    Slider(
                        value = inflationPct,
                        onValueChange = { inflationPct = (it * 2f).roundToInt() / 2f },
                        valueRange = 0f..8f
                    )

                    Text(stringResource(R.string.fire_swr_pct, swrPct), fontSize = 12.sp)
                    Slider(
                        value = swrPct,
                        onValueChange = { swrPct = (it * 4f).roundToInt() / 4f },
                        valueRange = 2.5f..6.0f
                    )

                    Text(stringResource(R.string.fire_horizon_yrs, horizonYears), fontSize = 12.sp)
                    Slider(
                        value = horizonYears.toFloat(),
                        onValueChange = { horizonYears = it.roundToInt() },
                        valueRange = 10f..45f
                    )

                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                container.settingsRepository.updateFireParams(
                                    monthlyContributionMinor = fireParams.monthlyContributionMinor,
                                    targetAnnualSpendMinor = fireParams.targetAnnualSpendMinor,
                                    expectedReturnBps = (expectedReturnPct * 100f).roundToInt(),
                                    volatilityBps = (volatilityPct * 100f).roundToInt(),
                                    inflationBps = (inflationPct * 100f).roundToInt(),
                                    swrBps = (swrPct * 100f).roundToInt(),
                                    horizonYears = horizonYears
                                )
                                snackbarHostState.showSnackbar(fireSavedMsg)
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.fire_save_params))
                    }
                }
            }
        }
    }

    if (showAddEventDialog) {
        AddInvestmentEventDialog(
            defaultCurrency = cur,
            onDismiss = { showAddEventDialog = false },
            onSave = { ev ->
                showAddEventDialog = false
                scope.launch { container.repository.addInvestmentEvent(ev) }
            }
        )
    }
}

private fun formatEditableMajor(minor: Long): String {
    val whole = minor / 100L
    val cents = kotlin.math.abs(minor % 100L)
    return if (cents == 0L) "$whole" else "$whole.${cents.toString().padStart(2, '0')}"
}

@Composable
private fun TaxRow(
    label: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontSize = 12.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, color = valueColor)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddInvestmentEventDialog(
    defaultCurrency: String,
    onDismiss: () -> Unit,
    onSave: (InvestmentEventEntity) -> Unit
) {
    var eventType by remember { mutableStateOf(InvestmentEventType.CONTRIBUTION) }
    var ticker by remember { mutableStateOf("VWCE") }
    var qtyText by remember { mutableStateOf("10") }
    var amountText by remember { mutableStateOf("") }
    var feeText by remember { mutableStateOf("0") }
    var dateText by remember { mutableStateOf(LocalDate.now().toString()) }
    var isLvInvAcc by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tax_event_dialog_title), fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    InvestmentEventType.entries.forEach { t ->
                        FilterChip(
                            selected = eventType == t,
                            onClick = { eventType = t },
                            label = { Text(stringResource(t.labelRes()), fontSize = 11.sp) }
                        )
                    }
                }
                OutlinedTextField(
                    value = ticker,
                    onValueChange = { ticker = it.uppercase() },
                    label = { Text(stringResource(R.string.tax_event_ticker)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (eventType == InvestmentEventType.BUY || eventType == InvestmentEventType.SELL) {
                    OutlinedTextField(
                        value = qtyText,
                        onValueChange = { qtyText = it },
                        label = { Text(stringResource(R.string.tax_event_qty)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("${stringResource(R.string.tax_event_amount)} ($defaultCurrency)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = feeText,
                    onValueChange = { feeText = it },
                    label = { Text("${stringResource(R.string.tax_event_fee)} ($defaultCurrency)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = dateText,
                    onValueChange = { dateText = it },
                    label = { Text(stringResource(R.string.ledger_field_date)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.tax_event_lv_flag), fontSize = 12.sp, modifier = Modifier.weight(1f))
                    Switch(checked = isLvInvAcc, onCheckedChange = { isLvInvAcc = it })
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val amt = LedgerEngine.parseMajorToMinor(amountText) ?: return@Button
                    if (amt <= 0L) return@Button
                    val fee = LedgerEngine.parseMajorToMinor(feeText)?.coerceAtLeast(0L) ?: 0L
                    val qtyMicros = runCatching {
                        BigDecimal(qtyText.trim().replace(',', '.'))
                            .movePointRight(6)
                            .setScale(0, RoundingMode.HALF_UP)
                            .longValueExact()
                            .coerceAtLeast(0L)
                    }.getOrDefault(0L)
                    val iso = BankImportEngine.normalizeDateIso(dateText) ?: LocalDate.now().toString()
                    val ts = runCatching {
                        LocalDate.parse(iso).atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
                    }.getOrDefault(System.currentTimeMillis())

                    onSave(
                        InvestmentEventEntity(
                            dateIso = iso,
                            timestampMs = ts,
                            eventType = eventType,
                            ticker = ticker.trim().ifBlank { "CASH" },
                            quantityMicros = if (eventType == InvestmentEventType.BUY || eventType == InvestmentEventType.SELL) qtyMicros.coerceAtLeast(1L) else 0L,
                            totalAmountMinor = amt,
                            feeMinor = fee,
                            currency = defaultCurrency,
                            isInvestmentAccount = isLvInvAcc
                        )
                    )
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
