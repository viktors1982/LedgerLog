package com.ledgerlog.finance.ui.components

import android.content.Context
import android.content.ContextWrapper
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.ledgerlog.finance.R
import com.ledgerlog.finance.domain.AppSecurityLockEngine
import com.ledgerlog.finance.ui.theme.LedgerColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun VaultLockGate(
    storedPinHash: String,
    biometricEnabled: Boolean,
    biometricHardwareReady: Boolean,
    failedAttempts: Int,
    lockedUntilEpochMs: Long,
    onUpdateLockout: (failedAttempts: Int, lockedUntilMs: Long) -> Unit,
    onUnlocked: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val hasPin = storedPinHash.isNotBlank()
    val canBiometric = biometricEnabled && biometricHardwareReady

    var pinInput by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var isVerifying by remember { mutableStateOf(false) }
    var cooldownSec by remember(lockedUntilEpochMs) {
        val rem = ((lockedUntilEpochMs - System.currentTimeMillis() + 999L) / 1000L).toInt().coerceAtLeast(0)
        mutableIntStateOf(rem)
    }

    val promptTitle = stringResource(R.string.lock_title)
    val promptSubtitle = stringResource(R.string.lock_subtitle)
    val cancelLabel = stringResource(R.string.action_cancel)
    val wrongPinText = stringResource(R.string.lock_wrong_pin)
    val cooldownFmt = stringResource(R.string.lock_cooldown, cooldownSec)

    fun launchBiometricPrompt() {
        val activity = findFragmentActivity(context) ?: return
        val executor = ContextCompat.getMainExecutor(activity)
        val prompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    onUpdateLockout(0, 0L)
                    onUnlocked()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON &&
                        errorCode != BiometricPrompt.ERROR_USER_CANCELED
                    ) {
                        errorMsg = errString.toString()
                    }
                }
            }
        )
        val infoBuilder = BiometricPrompt.PromptInfo.Builder()
            .setTitle(promptTitle)
            .setSubtitle(promptSubtitle)
            .setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.BIOMETRIC_WEAK
            )
            .setNegativeButtonText(if (hasPin) "PIN" else cancelLabel)
        prompt.authenticate(infoBuilder.build())
    }

    LaunchedEffect(canBiometric) {
        if (canBiometric) {
            launchBiometricPrompt()
        }
    }

    LaunchedEffect(lockedUntilEpochMs) {
        while (true) {
            val rem = ((lockedUntilEpochMs - System.currentTimeMillis() + 999L) / 1000L).toInt().coerceAtLeast(0)
            cooldownSec = rem
            if (rem <= 0) break
            delay(500L)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Filled.Lock,
            contentDescription = null,
            tint = LedgerColors.VaultRose,
            modifier = Modifier.size(56.dp)
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = promptTitle,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = promptSubtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(24.dp))

        if (canBiometric) {
            OutlinedButton(
                onClick = { launchBiometricPrompt() },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Filled.Fingerprint, contentDescription = null, tint = LedgerColors.VaultRose)
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.lock_biometric_btn))
            }
            Spacer(modifier = Modifier.height(16.dp))
        }

        if (hasPin) {
            OutlinedTextField(
                value = pinInput,
                onValueChange = { next ->
                    if (next.length <= 8 && next.all { it.isDigit() }) {
                        pinInput = next
                        errorMsg = null
                    }
                },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                label = { Text("PIN (4–8)") },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(12.dp))
            if (cooldownSec > 0) {
                Text(cooldownFmt, color = LedgerColors.RedAlert, style = MaterialTheme.typography.bodyMedium)
            } else if (errorMsg != null) {
                Text(errorMsg!!, color = LedgerColors.RedAlert, style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(modifier = Modifier.height(16.dp))
            Button(
                onClick = {
                    if (isVerifying) return@Button
                    val candidate = pinInput
                    isVerifying = true
                    errorMsg = null
                    scope.launch {
                        val outcome = withContext(Dispatchers.Default) {
                            AppSecurityLockEngine.evaluatePinAttempt(
                                candidatePin = candidate,
                                storedRecord = storedPinHash,
                                priorFailedAttempts = failedAttempts,
                                lockedUntilEpochMs = lockedUntilEpochMs,
                                nowMs = System.currentTimeMillis()
                            )
                        }
                        isVerifying = false
                        onUpdateLockout(outcome.failedAttempts, outcome.lockedUntilEpochMs)
                        if (outcome.unlocked) {
                            pinInput = ""
                            errorMsg = null
                            onUnlocked()
                        } else {
                            pinInput = ""
                            cooldownSec = outcome.remainingCooldownSec
                            errorMsg = if (outcome.remainingCooldownSec > 0) null else wrongPinText
                        }
                    }
                },
                enabled = pinInput.length >= 4 && cooldownSec == 0 && !isVerifying,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(if (isVerifying) R.string.lock_verifying else R.string.lock_unlock))
            }
        } else if (errorMsg != null) {
            Text(errorMsg!!, color = LedgerColors.RedAlert, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

private fun findFragmentActivity(context: Context): FragmentActivity? {
    var curr: Context? = context
    while (curr is ContextWrapper) {
        if (curr is FragmentActivity) return curr
        curr = curr.baseContext
    }
    return null
}
