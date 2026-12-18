package com.ledgerlog.finance.domain

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

data class PinAttemptOutcome(
    val unlocked: Boolean,
    val failedAttempts: Int,
    val lockedUntilEpochMs: Long,
    val remainingCooldownSec: Int
)

/**
 * Salted PBKDF2-HMAC-SHA256 PIN Vault Lock fallback for BiometricPrompt,
 * with constant-time verification, exponential brute-force cooldown,
 * and configurable background auto-lock timeout.
 */
object AppSecurityLockEngine {

    private const val KDF_ALG = "PBKDF2WithHmacSHA256"
    private const val ITERATIONS = 100_000
    private const val KEY_BITS = 256
    private const val SALT_BYTES = 16
    private const val MAX_ATTEMPTS_BEFORE_LOCKOUT = 5
    private val secureRandom = SecureRandom()

    fun isValidPinFormat(pin: String): Boolean =
        pin.length in 4..8 && pin.all { it.isDigit() }

    fun hashPin(pin: String, iterations: Int = ITERATIONS): String {
        require(isValidPinFormat(pin)) { "PIN must be 4-8 digits" }
        val iter = iterations.coerceIn(10_000, 300_000)
        val salt = ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }
        val digest = derive(pin.toCharArray(), salt, iter)
        val b64 = Base64.getEncoder()
        return "pbkdf2_sha256\$$iter\$${b64.encodeToString(salt)}\$${b64.encodeToString(digest)}"
    }

    fun verifyPin(candidatePin: String, storedRecord: String): Boolean {
        if (candidatePin.isEmpty() || storedRecord.isBlank()) return false
        val parts = storedRecord.split('$')
        if (parts.size != 4 || parts[0] != "pbkdf2_sha256") return false
        val iter = parts[1].toIntOrNull() ?: return false
        if (iter !in 1_000..600_000) return false
        val b64 = Base64.getDecoder()
        val salt = runCatching { b64.decode(parts[2]) }.getOrNull() ?: return false
        val expectedHash = runCatching { b64.decode(parts[3]) }.getOrNull() ?: return false
        val actualHash = derive(candidatePin.toCharArray(), salt, iter)
        return try {
            MessageDigest.isEqual(actualHash, expectedHash)
        } finally {
            actualHash.fill(0)
        }
    }

    fun evaluatePinAttempt(
        candidatePin: String,
        storedRecord: String,
        priorFailedAttempts: Int,
        lockedUntilEpochMs: Long,
        nowMs: Long
    ): PinAttemptOutcome {
        if (lockedUntilEpochMs > nowMs) {
            val remSec = ((lockedUntilEpochMs - nowMs + 999L) / 1000L).toInt().coerceAtLeast(1)
            return PinAttemptOutcome(
                unlocked = false,
                failedAttempts = priorFailedAttempts,
                lockedUntilEpochMs = lockedUntilEpochMs,
                remainingCooldownSec = remSec
            )
        }
        if (verifyPin(candidatePin, storedRecord)) {
            return PinAttemptOutcome(
                unlocked = true,
                failedAttempts = 0,
                lockedUntilEpochMs = 0L,
                remainingCooldownSec = 0
            )
        }
        val nextFails = priorFailedAttempts + 1
        val cooldownSec = when {
            nextFails < MAX_ATTEMPTS_BEFORE_LOCKOUT -> 0
            nextFails == MAX_ATTEMPTS_BEFORE_LOCKOUT -> 30
            nextFails == MAX_ATTEMPTS_BEFORE_LOCKOUT + 1 -> 60
            nextFails == MAX_ATTEMPTS_BEFORE_LOCKOUT + 2 -> 120
            else -> 300
        }
        val nextLockUntil = if (cooldownSec > 0) nowMs + cooldownSec * 1000L else 0L
        return PinAttemptOutcome(
            unlocked = false,
            failedAttempts = nextFails,
            lockedUntilEpochMs = nextLockUntil,
            remainingCooldownSec = cooldownSec
        )
    }

    fun shouldRelockAfterBackground(
        appLockEnabled: Boolean,
        hasUnlockMethod: Boolean,
        backgroundedAtMs: Long,
        resumedAtMs: Long,
        timeoutSeconds: Int
    ): Boolean {
        if (!appLockEnabled || !hasUnlockMethod) return false
        if (backgroundedAtMs <= 0L) return true
        val elapsedMs = (resumedAtMs - backgroundedAtMs).coerceAtLeast(0L)
        return elapsedMs >= timeoutSeconds.coerceAtLeast(0) * 1000L
    }

    private fun derive(chars: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(chars, salt, iterations, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance(KDF_ALG).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
    }
}
