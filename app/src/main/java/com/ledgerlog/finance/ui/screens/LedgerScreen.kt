package com.ledgerlog.finance.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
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
import com.ledgerlog.finance.data.local.TransactionEntity
import com.ledgerlog.finance.data.model.TransactionSource
import com.ledgerlog.finance.data.model.TransactionType
import com.ledgerlog.finance.data.prefs.LedgerLogSettings
import com.ledgerlog.finance.domain.BankImportEngine
import com.ledgerlog.finance.domain.LedgerEngine
import com.ledgerlog.finance.ui.labelRes
import com.ledgerlog.finance.ui.localizedName
import com.ledgerlog.finance.ui.theme.LedgerColors
import com.ledgerlog.finance.util.AppLocaleManager
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LedgerScreen(
    container: LedgerLogContainer,
    settings: LedgerLogSettings
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val isLv = remember(context.resources.configuration) { AppLocaleManager.isLatvianActive(context) }

    val accounts by container.repository.accountsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val categories by container.repository.categoriesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val transactions by container.repository.transactionsFlow.collectAsStateWithLifecycle(initialValue = emptyList())

    var searchQuery by remember { mutableStateOf("") }
    var selectedType by remember { mutableStateOf<TransactionType?>(null) }
    var selectedAccountId by remember { mutableStateOf<Long?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }

    val accountsById = remember(accounts) { accounts.associateBy { it.id } }
    val categoriesById = remember(categories) { categories.associateBy { it.id } }

    val filtered = remember(transactions, searchQuery, selectedType, selectedAccountId) {
        val q = searchQuery.trim().lowercase(Locale.ROOT)
        transactions.filter { tx ->
            val typeOk = selectedType == null || tx.type == selectedType
            val accOk = selectedAccountId == null ||
                tx.accountId == selectedAccountId ||
                tx.transferAccountId == selectedAccountId
            val queryOk = q.isEmpty() ||
                tx.merchant.lowercase(Locale.ROOT).contains(q) ||
                tx.reference.lowercase(Locale.ROOT).contains(q) ||
                tx.notes.lowercase(Locale.ROOT).contains(q) ||
                tx.counterpartyIban.lowercase(Locale.ROOT).contains(q)
            typeOk && accOk && queryOk
        }
    }

    val needAccountMsg = stringResource(R.string.ledger_need_account)
    val txSavedMsg = stringResource(R.string.ledger_tx_saved)
    val txDeletedMsg = stringResource(R.string.ledger_tx_deleted)

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.ledger_title),
                        fontWeight = FontWeight.Bold,
                        color = LedgerColors.VaultRose
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    if (accounts.isEmpty()) {
                        scope.launch { snackbarHostState.showSnackbar(needAccountMsg) }
                    } else {
                        showAddDialog = true
                    }
                },
                containerColor = LedgerColors.VaultRose,
                contentColor = MaterialTheme.colorScheme.onPrimary
            ) {
                Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.ledger_add_tx))
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                placeholder = { Text(stringResource(R.string.ledger_search_hint), fontSize = 13.sp) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            )

            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    FilterChip(
                        selected = selectedType == null,
                        onClick = { selectedType = null },
                        label = { Text(stringResource(R.string.tx_type_all), fontSize = 11.sp) }
                    )
                }
                items(TransactionType.entries) { type ->
                    FilterChip(
                        selected = selectedType == type,
                        onClick = { selectedType = if (selectedType == type) null else type },
                        label = { Text(stringResource(type.labelRes()), fontSize = 11.sp) }
                    )
                }
            }

            if (accounts.isNotEmpty()) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item {
                        FilterChip(
                            selected = selectedAccountId == null,
                            onClick = { selectedAccountId = null },
                            label = { Text(stringResource(R.string.ledger_all_accounts), fontSize = 11.sp) }
                        )
                    }
                    items(accounts, key = { it.id }) { acc ->
                        FilterChip(
                            selected = selectedAccountId == acc.id,
                            onClick = { selectedAccountId = if (selectedAccountId == acc.id) null else acc.id },
                            label = { Text(acc.name, fontSize = 11.sp) }
                        )
                    }
                }
            }

            if (filtered.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.ledger_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 84.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(filtered, key = { it.id }) { tx ->
                        val cat = categoriesById[tx.categoryId]
                        val srcAcc = accountsById[tx.accountId]
                        val dstAcc = tx.transferAccountId?.let { accountsById[it] }
                        val catColor = cat?.let { LedgerColors.parseHex(it.colorHex) } ?: LedgerColors.VaultRose
                        val signedMinor = when (tx.type) {
                            TransactionType.EXPENSE -> -tx.amountMinor
                            TransactionType.INCOME -> tx.amountMinor
                            TransactionType.TRANSFER -> tx.amountMinor
                        }
                        val amountColor = when (tx.type) {
                            TransactionType.INCOME -> LedgerColors.Emerald
                            TransactionType.EXPENSE -> LedgerColors.VaultRose
                            TransactionType.TRANSFER -> LedgerColors.Sky
                        }

                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(catColor)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = tx.merchant.ifBlank { cat?.localizedName(isLv) ?: tx.type.name },
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                    val accountLine = if (tx.type == TransactionType.TRANSFER && dstAcc != null) {
                                        "${srcAcc?.name.orEmpty()} → ${dstAcc.name}"
                                    } else {
                                        "${srcAcc?.name.orEmpty()} · ${cat?.localizedName(isLv) ?: tx.categoryId}"
                                    }
                                    Text(
                                        text = "${tx.dateIso} · $accountLine",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1
                                    )
                                    if (tx.reference.isNotBlank() || tx.source != TransactionSource.MANUAL) {
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            if (tx.source != TransactionSource.MANUAL) {
                                                Surface(
                                                    shape = RoundedCornerShape(6.dp),
                                                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                                                ) {
                                                    Text(
                                                        text = tx.source.name.removePrefix("IMPORT_"),
                                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                                        fontSize = 9.sp,
                                                        fontFamily = FontFamily.Monospace,
                                                        color = LedgerColors.RoseBright
                                                    )
                                                }
                                            }
                                            if (tx.reference.isNotBlank()) {
                                                Text(
                                                    text = tx.reference.take(36),
                                                    fontSize = 10.sp,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                    }
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(
                                        text = LedgerEngine.formatMinor(
                                            amountMinor = signedMinor,
                                            currency = tx.currency,
                                            masked = settings.privacyMaskEnabled,
                                            showPlusSign = tx.type == TransactionType.INCOME
                                        ),
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                        color = amountColor
                                    )
                                    IconButton(
                                        onClick = {
                                            scope.launch {
                                                container.repository.deleteTransaction(tx.id)
                                                snackbarHostState.showSnackbar(txDeletedMsg)
                                            }
                                        },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            Icons.Filled.DeleteOutline,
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
    }

    if (showAddDialog && accounts.isNotEmpty()) {
        AddTransactionDialog(
            accounts = accounts,
            categories = categories,
            isLatvian = isLv,
            onDismiss = { showAddDialog = false },
            onSave = { tx ->
                showAddDialog = false
                scope.launch {
                    container.repository.addTransaction(tx)
                    snackbarHostState.showSnackbar(txSavedMsg)
                }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddTransactionDialog(
    accounts: List<AccountEntity>,
    categories: List<CategoryEntity>,
    isLatvian: Boolean,
    onDismiss: () -> Unit,
    onSave: (TransactionEntity) -> Unit
) {
    var txType by remember { mutableStateOf(TransactionType.EXPENSE) }
    var sourceAccount by remember { mutableStateOf(accounts.first()) }
    var destAccount by remember { mutableStateOf(accounts.getOrNull(1) ?: accounts.first()) }
    val matchingCats = remember(categories, txType) {
        categories.filter { it.type == txType }.ifEmpty { categories }
    }
    var selectedCategoryId by remember(txType) {
        mutableStateOf(matchingCats.firstOrNull()?.id ?: "other_expense")
    }
    var amountText by remember { mutableStateOf("") }
    var destAmountText by remember { mutableStateOf("") }
    var merchantText by remember { mutableStateOf("") }
    var dateText by remember { mutableStateOf(LocalDate.now().toString()) }
    var notesText by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val invalidAmtMsg = stringResource(R.string.ledger_invalid_amount)
    val transferNeedTwoMsg = stringResource(R.string.ledger_transfer_need_two_accounts)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ledger_add_tx), fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TransactionType.entries.forEach { t ->
                        FilterChip(
                            selected = txType == t,
                            onClick = { txType = t },
                            label = { Text(stringResource(t.labelRes()), fontSize = 11.sp) }
                        )
                    }
                }

                Text(stringResource(R.string.ledger_field_account), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    accounts.forEach { acc ->
                        FilterChip(
                            selected = sourceAccount.id == acc.id,
                            onClick = {
                                sourceAccount = acc
                                if (destAccount.id == acc.id) {
                                    destAccount = accounts.firstOrNull { it.id != acc.id } ?: acc
                                }
                                errorMsg = null
                            },
                            label = { Text("${acc.name} (${acc.currency})", fontSize = 11.sp) }
                        )
                    }
                }

                if (txType == TransactionType.TRANSFER && accounts.size >= 2) {
                    Text(stringResource(R.string.ledger_field_dest_account), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        accounts.filter { it.id != sourceAccount.id }.forEach { acc ->
                            FilterChip(
                                selected = destAccount.id == acc.id,
                                onClick = { destAccount = acc },
                                label = { Text("${acc.name} (${acc.currency})", fontSize = 11.sp) }
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = amountText,
                    onValueChange = {
                        amountText = it
                        errorMsg = null
                    },
                    label = { Text("${stringResource(R.string.ledger_field_amount)} (${sourceAccount.currency})") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                if (txType == TransactionType.TRANSFER && destAccount.currency != sourceAccount.currency) {
                    OutlinedTextField(
                        value = destAmountText,
                        onValueChange = { destAmountText = it },
                        label = { Text("${stringResource(R.string.ledger_field_dest_amount)} (${destAccount.currency})") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                OutlinedTextField(
                    value = merchantText,
                    onValueChange = { merchantText = it },
                    label = { Text(stringResource(R.string.ledger_field_merchant)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                if (txType != TransactionType.TRANSFER) {
                    Text(stringResource(R.string.ledger_field_category), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        matchingCats.forEach { cat ->
                            FilterChip(
                                selected = selectedCategoryId == cat.id,
                                onClick = { selectedCategoryId = cat.id },
                                label = { Text(cat.localizedName(isLatvian), fontSize = 11.sp) }
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = dateText,
                    onValueChange = { dateText = it },
                    label = { Text(stringResource(R.string.ledger_field_date)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = notesText,
                    onValueChange = { notesText = it },
                    label = { Text(stringResource(R.string.ledger_field_notes)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                if (errorMsg != null) {
                    Text(errorMsg!!, color = LedgerColors.RedAlert, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val amt = LedgerEngine.parseMajorToMinor(amountText)
                    if (amt == null || amt <= 0L) {
                        errorMsg = invalidAmtMsg
                        return@Button
                    }
                    if (txType == TransactionType.TRANSFER && (accounts.size < 2 || destAccount.id == sourceAccount.id)) {
                        errorMsg = transferNeedTwoMsg
                        return@Button
                    }
                    val validDate = BankImportEngine.normalizeDateIso(dateText) ?: LocalDate.now().toString()
                    val ts = runCatching {
                        LocalDate.parse(validDate).atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
                    }.getOrDefault(System.currentTimeMillis())

                    val effectiveDestId = if (txType == TransactionType.TRANSFER && destAccount.id != sourceAccount.id) {
                        destAccount.id
                    } else null
                    val destAmtMinor = if (effectiveDestId != null && destAmountText.isNotBlank()) {
                        LedgerEngine.parseMajorToMinor(destAmountText)?.takeIf { it > 0L }
                    } else null

                    onSave(
                        TransactionEntity(
                            accountId = sourceAccount.id,
                            transferAccountId = effectiveDestId,
                            transferToAmountMinor = destAmtMinor,
                            categoryId = if (txType == TransactionType.TRANSFER) "transfer" else selectedCategoryId,
                            type = txType,
                            amountMinor = amt,
                            currency = sourceAccount.currency,
                            dateIso = validDate,
                            timestampMs = ts,
                            merchant = merchantText.trim().ifBlank { txType.name },
                            reference = notesText.trim(),
                            notes = notesText.trim(),
                            source = TransactionSource.MANUAL,
                            dedupHash = null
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
