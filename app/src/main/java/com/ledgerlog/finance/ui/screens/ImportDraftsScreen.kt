package com.ledgerlog.finance.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ledgerlog.finance.LedgerLogContainer
import com.ledgerlog.finance.R
import com.ledgerlog.finance.data.local.TransactionEntity
import com.ledgerlog.finance.data.model.TransactionSource
import com.ledgerlog.finance.data.model.TransactionType
import com.ledgerlog.finance.data.prefs.LedgerLogSettings
import com.ledgerlog.finance.domain.BankImportEngine
import com.ledgerlog.finance.domain.EpcSepaPayment
import com.ledgerlog.finance.domain.LedgerEngine
import com.ledgerlog.finance.domain.LedgerVaultCrypto
import com.ledgerlog.finance.domain.NotificationDraftParser
import com.ledgerlog.finance.service.BankNotificationListenerService
import com.ledgerlog.finance.ui.localizedName
import com.ledgerlog.finance.ui.theme.LedgerColors
import com.ledgerlog.finance.util.AppLocaleManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ImportDraftsScreen(
    container: LedgerLogContainer,
    settings: LedgerLogSettings
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val isLv = remember(context.resources.configuration) { AppLocaleManager.isLatvianActive(context) }

    val accounts by container.repository.accountsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val categories by container.repository.categoriesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val pendingDrafts by container.repository.pendingDraftsFlow.collectAsStateWithLifecycle(initialValue = emptyList())

    var listenerGranted by remember {
        mutableStateOf(BankNotificationListenerService.isNotificationAccessGranted(context))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                listenerGranted = BankNotificationListenerService.isNotificationAccessGranted(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var selectedAccountId by remember { mutableStateOf<Long?>(null) } // null = auto-match IBAN
    var showPasteStatementDialog by remember { mutableStateOf(false) }
    var showTestParserDialog by remember { mutableStateOf(false) }
    var sepaInput by remember { mutableStateOf("") }
    var decodedSepa by remember { mutableStateOf<EpcSepaPayment?>(null) }
    var sepaManualAmt by remember { mutableStateOf("") }
    var sepaError by remember { mutableStateOf<String?>(null) }

    val draftApprovedMsg = stringResource(R.string.import_draft_approved)
    val draftDismissedMsg = stringResource(R.string.import_draft_dismissed)
    val nothingParsedMsg = stringResource(R.string.import_nothing_parsed)
    val needAccountMsg = stringResource(R.string.ledger_need_account)
    val sepaInvalidMsg = stringResource(R.string.import_sepa_invalid)
    val sepaLoggedMsg = stringResource(R.string.import_sepa_logged)
    val testRejectedMsg = stringResource(R.string.import_test_rejected)
    val testQueuedMsg = stringResource(R.string.import_test_queued)

    fun runImportRaw(rawText: String, fileName: String = "") {
        scope.launch {
            val parsed = withContext(Dispatchers.Default) {
                BankImportEngine.parseAuto(rawText, fileName)
            }
            if (parsed.transactions.isEmpty()) {
                snackbarHostState.showSnackbar(nothingParsedMsg)
                return@launch
            }
            val outcome = container.repository.importParsedStatement(parsed, selectedAccountId)
            val msg = context.getString(
                R.string.import_result_msg,
                outcome.formatName,
                outcome.insertedCount,
                outcome.duplicateSkippedCount,
                outcome.targetAccountName
            )
            snackbarHostState.showSnackbar(msg)
        }
    }

    val statementPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        LedgerVaultCrypto.readBoundedText(stream)
                    }
                }.getOrNull()
            }
            if (text.isNullOrBlank()) {
                snackbarHostState.showSnackbar(nothingParsedMsg)
            } else {
                runImportRaw(text, uri.lastPathSegment.orEmpty())
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.import_title),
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
            // Section 1: Opt-in On-Device Bank Push Drafts
            item {
                SectionCard(title = stringResource(R.string.import_drafts_section)) {
                    Text(
                        text = stringResource(R.string.import_drafts_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (listenerGranted) LedgerColors.Emerald.copy(alpha = 0.14f) else MaterialTheme.colorScheme.background.copy(alpha = 0.5f),
                        border = BorderStroke(
                            1.dp,
                            if (listenerGranted) LedgerColors.Emerald.copy(alpha = 0.4f) else MaterialTheme.colorScheme.outline
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (listenerGranted) Icons.Filled.CheckCircle else Icons.Filled.NotificationsOff,
                                contentDescription = null,
                                tint = if (listenerGranted) LedgerColors.Emerald else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(
                                    if (listenerGranted) R.string.import_listener_granted else R.string.import_listener_denied
                                ),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.import_capture_toggle),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = settings.notificationCaptureEnabled,
                            onCheckedChange = { enabled ->
                                scope.launch { container.settingsRepository.setNotificationCaptureEnabled(enabled) }
                            }
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                runCatching {
                                    context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.import_open_notif_settings), fontSize = 11.sp, maxLines = 1)
                        }
                        OutlinedButton(onClick = { showTestParserDialog = true }) {
                            Text(stringResource(R.string.import_test_parser), fontSize = 11.sp)
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                    Spacer(modifier = Modifier.height(12.dp))

                    if (pendingDrafts.isEmpty()) {
                        Text(
                            text = stringResource(R.string.import_no_drafts),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            pendingDrafts.forEach { draft ->
                                var chosenCatId by remember(draft.id) { mutableStateOf(draft.suggestedCategoryId) }
                                val targetAcc = accounts.firstOrNull { it.id == selectedAccountId }
                                    ?: accounts.firstOrNull { it.currency.equals(draft.currency, ignoreCase = true) }
                                    ?: accounts.firstOrNull()
                                val matchingCats = categories.filter { it.type == draft.type }.ifEmpty { categories }

                                Card(
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.background.copy(alpha = 0.65f)),
                                    border = BorderStroke(1.dp, LedgerColors.VaultRose.copy(alpha = 0.35f)),
                                    shape = RoundedCornerShape(14.dp)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = draft.merchant,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.Bold
                                                )
                                                Text(
                                                    text = "${draft.sourceLabel} · ${draft.dateIso}",
                                                    fontSize = 11.sp,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            Text(
                                                text = LedgerEngine.formatMinor(
                                                    if (draft.type == TransactionType.EXPENSE) -draft.amountMinor else draft.amountMinor,
                                                    draft.currency,
                                                    masked = settings.privacyMaskEnabled,
                                                    showPlusSign = draft.type == TransactionType.INCOME
                                                ),
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.Bold,
                                                color = if (draft.type == TransactionType.INCOME) LedgerColors.Emerald else LedgerColors.VaultRose
                                            )
                                        }

                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            matchingCats.take(6).forEach { cat ->
                                                FilterChip(
                                                    selected = chosenCatId == cat.id,
                                                    onClick = { chosenCatId = cat.id },
                                                    label = { Text(cat.localizedName(isLv), fontSize = 10.sp) }
                                                )
                                            }
                                        }

                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Button(
                                                onClick = {
                                                    if (targetAcc == null) {
                                                        scope.launch { snackbarHostState.showSnackbar(needAccountMsg) }
                                                        return@Button
                                                    }
                                                    scope.launch {
                                                        container.repository.approveDraft(draft, targetAcc.id, chosenCatId)
                                                        snackbarHostState.showSnackbar(draftApprovedMsg)
                                                    }
                                                },
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Text(stringResource(R.string.action_approve), fontSize = 12.sp)
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    scope.launch {
                                                        container.repository.dismissDraft(draft.id)
                                                        snackbarHostState.showSnackbar(draftDismissedMsg)
                                                    }
                                                }
                                            ) {
                                                Text(stringResource(R.string.action_dismiss), fontSize = 12.sp)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Section 2: Baltic/EU Bank Statement Importer
            item {
                SectionCard(title = stringResource(R.string.import_statement_section)) {
                    Text(
                        text = stringResource(R.string.import_statement_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    Text(
                        text = stringResource(R.string.import_target_account),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = selectedAccountId == null,
                            onClick = { selectedAccountId = null },
                            label = { Text(stringResource(R.string.import_auto_match_iban), fontSize = 11.sp) }
                        )
                        accounts.forEach { acc ->
                            FilterChip(
                                selected = selectedAccountId == acc.id,
                                onClick = { selectedAccountId = acc.id },
                                label = { Text(acc.name, fontSize = 11.sp) }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Button(
                        onClick = {
                            statementPicker.launch(arrayOf("text/*", "application/xml", "application/octet-stream", "*/*"))
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Filled.FileOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.import_pick_file))
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { showPasteStatementDialog = true },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.import_paste_raw), fontSize = 11.sp)
                        }
                        OutlinedButton(
                            onClick = { runImportRaw(SAMPLE_CAMT053_XML, "sample.xml") },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.import_sample_camt), fontSize = 11.sp)
                        }
                    }
                }
            }

            // Section 3: EPC SEPA QR Decoder
            item {
                SectionCard(title = stringResource(R.string.import_sepa_section)) {
                    Text(
                        text = stringResource(R.string.import_sepa_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = sepaInput,
                        onValueChange = {
                            sepaInput = it
                            sepaError = null
                        },
                        placeholder = { Text(stringResource(R.string.import_sepa_placeholder), fontSize = 11.sp) },
                        minLines = 4,
                        maxLines = 8,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val parsed = BankImportEngine.parseEpcSepaQr(sepaInput)
                                if (parsed == null) {
                                    decodedSepa = null
                                    sepaError = sepaInvalidMsg
                                } else {
                                    decodedSepa = parsed
                                    sepaManualAmt = ""
                                    sepaError = null
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.QrCode2, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.import_sepa_decode), fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = {
                                sepaInput = SAMPLE_EPC_SEPA_QR
                                decodedSepa = BankImportEngine.parseEpcSepaQr(SAMPLE_EPC_SEPA_QR)
                                sepaError = null
                            }
                        ) {
                            Text(stringResource(R.string.import_sepa_sample), fontSize = 12.sp)
                        }
                    }

                    if (sepaError != null) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(sepaError!!, color = LedgerColors.RedAlert, fontSize = 12.sp)
                    }

                    decodedSepa?.let { sepa ->
                        Spacer(modifier = Modifier.height(10.dp))
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.background.copy(alpha = 0.65f),
                            border = BorderStroke(1.dp, LedgerColors.Emerald.copy(alpha = 0.4f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(sepa.recipientName, fontWeight = FontWeight.Bold)
                                    Text(
                                        text = sepa.amountMinor?.let {
                                            LedgerEngine.formatMinor(it, sepa.currency, settings.privacyMaskEnabled)
                                        } ?: "—",
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        color = LedgerColors.VaultRose
                                    )
                                }
                                Text(
                                    text = "IBAN: ${sepa.iban}" + if (sepa.bic.isNotBlank()) " · BIC: ${sepa.bic}" else "",
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = stringResource(
                                        if (sepa.ibanChecksumValid) R.string.import_sepa_iban_valid else R.string.import_sepa_iban_invalid
                                    ),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (sepa.ibanChecksumValid) LedgerColors.Emerald else LedgerColors.Amber
                                )
                                if (sepa.bestReference.isNotBlank()) {
                                    Text(
                                        text = sepa.bestReference,
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (sepa.amountMinor == null) {
                                    Spacer(modifier = Modifier.height(6.dp))
                                    OutlinedTextField(
                                        value = sepaManualAmt,
                                        onValueChange = { sepaManualAmt = it },
                                        label = { Text(stringResource(R.string.import_sepa_enter_amount, sepa.currency), fontSize = 12.sp) },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                val effectiveSepaAmt = sepa.amountMinor
                                    ?: LedgerEngine.parseMajorToMinor(sepaManualAmt)?.takeIf { it > 0L }
                                Spacer(modifier = Modifier.height(6.dp))
                                Button(
                                    onClick = {
                                        val target = accounts.firstOrNull { it.id == selectedAccountId }
                                            ?: accounts.firstOrNull()
                                        if (target == null) {
                                            scope.launch { snackbarHostState.showSnackbar(needAccountMsg) }
                                            return@Button
                                        }
                                        val amt = effectiveSepaAmt ?: return@Button
                                        val todayIso = LocalDate.now().toString()
                                        val hash = BankImportEngine.computeDedupHash(
                                            todayIso, TransactionType.EXPENSE, amt, sepa.currency, sepa.recipientName, sepa.bestReference
                                        )
                                        scope.launch {
                                            container.repository.addTransaction(
                                                TransactionEntity(
                                                    accountId = target.id,
                                                    categoryId = BankImportEngine.suggestCategory(sepa.recipientName, sepa.bestReference, TransactionType.EXPENSE),
                                                    type = TransactionType.EXPENSE,
                                                    amountMinor = amt,
                                                    currency = sepa.currency,
                                                    dateIso = todayIso,
                                                    timestampMs = System.currentTimeMillis(),
                                                    merchant = sepa.recipientName,
                                                    counterpartyIban = sepa.iban,
                                                    reference = sepa.bestReference,
                                                    source = TransactionSource.SEPA_QR,
                                                    dedupHash = hash
                                                )
                                            )
                                            decodedSepa = null
                                            sepaInput = ""
                                            sepaManualAmt = ""
                                            snackbarHostState.showSnackbar(sepaLoggedMsg)
                                        }
                                    },
                                    enabled = effectiveSepaAmt != null,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(stringResource(R.string.import_sepa_log_expense))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showPasteStatementDialog) {
        var rawText by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showPasteStatementDialog = false },
            title = { Text(stringResource(R.string.import_paste_raw), fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = rawText,
                    onValueChange = { rawText = it },
                    minLines = 6,
                    maxLines = 12,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showPasteStatementDialog = false
                        runImportRaw(rawText)
                    },
                    enabled = rawText.isNotBlank()
                ) {
                    Text(stringResource(R.string.action_import))
                }
            },
            dismissButton = {
                TextButton(onClick = { showPasteStatementDialog = false }) { Text(stringResource(R.string.action_cancel)) }
            }
        )
    }

    if (showTestParserDialog) {
        var samplePush by remember {
            mutableStateOf("Maksājums ar karti: -14.85 EUR, RIMI HYPERMARKET, RIGA. Pieejamais atlikums: 1240.15 EUR")
        }
        AlertDialog(
            onDismissRequest = { showTestParserDialog = false },
            title = { Text(stringResource(R.string.import_test_dialog_title), fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = samplePush,
                    onValueChange = { samplePush = it },
                    label = { Text(stringResource(R.string.import_test_bank_label)) },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showTestParserDialog = false
                        val parsed = NotificationDraftParser.parse(
                            packageName = "lv.swedbank.mobile",
                            title = "Swedbank",
                            text = samplePush,
                            timestampMs = System.currentTimeMillis()
                        )
                        scope.launch {
                            if (parsed == null) {
                                snackbarHostState.showSnackbar(testRejectedMsg)
                            } else {
                                container.repository.insertPendingDraft(parsed)
                                snackbarHostState.showSnackbar(testQueuedMsg)
                            }
                        }
                    }
                ) {
                    Text(stringResource(R.string.action_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showTestParserDialog = false }) { Text(stringResource(R.string.action_cancel)) }
            }
        )
    }
}

private val SAMPLE_EPC_SEPA_QR = """
BCD
002
1
SCT
HABALV22
Elektrum Latvija AS
LV48HABA0551000012345
EUR64.50


Electricity invoice #2026-04
""".trimIndent()

private val SAMPLE_CAMT053_XML = """
<?xml version="1.0" encoding="UTF-8"?>
<Document xmlns="urn:iso:std:iso:20022:tech:xsd:camt.053.001.02">
  <BkToCstmrStmt>
    <Stmt>
      <Acct><Id><IBAN>LV87HABA0551012345678</IBAN></Id></Acct>
      <Ntry>
        <Amt Ccy="EUR">27.45</Amt>
        <CdtDbtInd>DBIT</CdtDbtInd>
        <BookgDt><Dt>2026-05-12</Dt></BookgDt>
        <NtryDtls>
          <TxDtls>
            <RltdPties><Cdtr><Nm>Rimi Hyper Riga</Nm></Cdtr></RltdPties>
            <RmtInf><Ustrd>POS Card Payment #8821</Ustrd></RmtInf>
          </TxDtls>
        </NtryDtls>
      </Ntry>
      <Ntry>
        <Amt Ccy="EUR">48.20</Amt>
        <CdtDbtInd>DBIT</CdtDbtInd>
        <BookgDt><Dt>2026-05-14</Dt></BookgDt>
        <NtryDtls>
          <TxDtls>
            <RltdPties><Cdtr><Nm>Circle K Latvia</Nm></Cdtr></RltdPties>
            <RmtInf><Ustrd>Fuel Miles95 Riga</Ustrd></RmtInf>
          </TxDtls>
        </NtryDtls>
      </Ntry>
    </Stmt>
  </BkToCstmrStmt>
</Document>
""".trimIndent()
