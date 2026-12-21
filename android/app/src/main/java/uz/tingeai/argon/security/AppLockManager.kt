package uz.tingeai.argon.security

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.annotation.VisibleForTesting
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

sealed class PinVerifyResult {
    data object Success : PinVerifyResult()
    data class InvalidFormat(val reason: String) : PinVerifyResult()
    data object NotConfigured : PinVerifyResult()
    data class WrongPin(
        val failedAttempts: Int,
        val remainingBeforeLockout: Int,
        val lockoutRemainingMs: Long
    ) : PinVerifyResult()

    data class LockedOut(
        val failedAttempts: Int,
        val lockoutRemainingMs: Long
    ) : PinVerifyResult()
}

object AppLockManager {
    const val PIN_LENGTH: Int = 4
    private const val LEGACY_PIN_LENGTH = 6
    private const val KEY_PIN_LENGTH = "pin_length"

    // Older vaults have no length field and always used six digits.
    fun configuredPinLength(context: Context): Int {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return if (prefs.contains(KEY_PIN_HASH_HEX)) prefs.getInt(KEY_PIN_LENGTH, LEGACY_PIN_LENGTH) else PIN_LENGTH
    }
    const val PBKDF2_ALGORITHM: String = "PBKDF2WithHmacSHA256"
    const val PBKDF2_ITERATIONS: Int = 120_000
    const val PBKDF2_KEY_BITS: Int = 256
    const val SALT_BYTES: Int = 16
    const val MAX_ATTEMPTS_BEFORE_LOCKOUT: Int = 5
    const val BASE_LOCKOUT_MS: Long = 30_000L
    const val MAX_LOCKOUT_MS: Long = 30L * 60L * 1000L

    private const val PREFS_NAME = "argon_app_lock_prefs"
    private const val KEY_PIN_SALT_HEX = "pin_salt_hex"
    private const val KEY_PIN_HASH_HEX = "pin_hash_hex"
    private const val KEY_FAILED_ATTEMPTS = "pin_failed_attempts"
    private const val KEY_LOCKOUT_UNTIL_MS = "pin_lockout_until_ms"
    private const val KEY_LOCKOUT_DURATION_MS = "pin_lockout_duration_ms"
    private const val KEY_LOCKOUT_STARTED_WALL_MS = "pin_lockout_started_wall_ms"
    private const val KEY_LOCKOUT_STARTED_ELAPSED_MS = "pin_lockout_started_elapsed_ms"
    private const val KEY_DEMO_SKIPPED = "pin_demo_skipped"

    private val lock = Any()

    fun validatePinFormat(pin: String): Boolean {
        return (pin.length == PIN_LENGTH || pin.length == LEGACY_PIN_LENGTH) && pin.all { it in '0'..'9' }
    }

    fun generateSalt(random: SecureRandom = SecureRandom()): ByteArray {
        return ByteArray(SALT_BYTES).also { random.nextBytes(it) }
    }

    fun hashPin(pin: String, saltBytes: ByteArray): ByteArray {
        require(validatePinFormat(pin)) { "PIN должен состоять ровно из $PIN_LENGTH цифр" }
        require(saltBytes.size >= SALT_BYTES) { "Соль должна содержать не менее $SALT_BYTES байт" }

        val chars = pin.toCharArray()
        val spec = PBEKeySpec(chars, saltBytes, PBKDF2_ITERATIONS, PBKDF2_KEY_BITS)
        try {
            val factory = SecretKeyFactory.getInstance(PBKDF2_ALGORITHM)
            return factory.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
    }

    fun verifyPinHash(pin: String, saltBytes: ByteArray, expectedHash: ByteArray): Boolean {
        if (!validatePinFormat(pin) || saltBytes.size < SALT_BYTES || expectedHash.isEmpty()) {
            return false
        }
        val actual = hashPin(pin, saltBytes)
        return try {
            MessageDigest.isEqual(actual, expectedHash)
        } finally {
            actual.fill(0)
        }
    }

    fun computeLockoutMillis(failedAttempts: Int): Long {
        if (failedAttempts < MAX_ATTEMPTS_BEFORE_LOCKOUT) {
            return 0L
        }
        val exponent = (failedAttempts - MAX_ATTEMPTS_BEFORE_LOCKOUT).coerceAtMost(6)
        return (BASE_LOCKOUT_MS shl exponent).coerceAtMost(MAX_LOCKOUT_MS)
    }

    fun isPinSet(context: Context): Boolean {
        return synchronized(lock) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val salt = prefs.getString(KEY_PIN_SALT_HEX, null)
            val hash = prefs.getString(KEY_PIN_HASH_HEX, null)
            !salt.isNullOrBlank() && !hash.isNullOrBlank()
        }
    }

    @VisibleForTesting
    internal fun setPinWithPrefs(prefs: SharedPreferences, pin: String) {
        synchronized(lock) {
            require(validatePinFormat(pin)) { "PIN должен состоять ровно из $PIN_LENGTH цифр" }
            val salt = generateSalt()
            val hash = hashPin(pin, salt)
            try {
                val committed = clearLockoutFields(
                    prefs.edit()
                        .putInt(KEY_PIN_LENGTH, pin.length)
                        .putString(KEY_PIN_SALT_HEX, bytesToHex(salt))
                        .putString(KEY_PIN_HASH_HEX, bytesToHex(hash))
                        .putBoolean(KEY_DEMO_SKIPPED, false)
                ).commit()
                if (!committed) {
                    throw IllegalStateException("Не удалось синхронно сохранить PIN-код")
                }
            } finally {
                hash.fill(0)
            }
        }
    }

    fun setPin(context: Context, pin: String) {
        require(pin.length == PIN_LENGTH) { "Expected a four-digit PIN" }
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        setPinWithPrefs(prefs, pin)
    }

    fun verifyPin(
        context: Context,
        pin: String,
        nowMs: Long = System.currentTimeMillis()
    ): PinVerifyResult {
        return verifyPinWithClocks(
            context = context,
            pin = pin,
            nowMs = nowMs,
            elapsedRealtimeMs = currentElapsedRealtimeMsOrNull()
        )
    }

    @VisibleForTesting
    internal fun verifyPinWithClocks(
        context: Context,
        pin: String,
        nowMs: Long,
        elapsedRealtimeMs: Long?
    ): PinVerifyResult {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return verifyPinWithPrefs(prefs, pin, nowMs, elapsedRealtimeMs)
    }

    @VisibleForTesting
    internal fun verifyPinWithPrefs(
        prefs: SharedPreferences,
        pin: String,
        nowMs: Long,
        elapsedRealtimeMs: Long?
    ): PinVerifyResult {
        return synchronized(lock) {
            val saltHex = prefs.getString(KEY_PIN_SALT_HEX, null)
            val hashHex = prefs.getString(KEY_PIN_HASH_HEX, null)
            if (saltHex.isNullOrBlank() || hashHex.isNullOrBlank()) {
                return PinVerifyResult.NotConfigured
            }

            val failedAttempts = prefs.getInt(KEY_FAILED_ATTEMPTS, 0)
            val lockoutRemaining = computeRemainingLockoutFromPrefs(
                prefs = prefs,
                nowMs = nowMs,
                elapsedRealtimeMs = elapsedRealtimeMs
            )
            if (lockoutRemaining > 0L) {
                return PinVerifyResult.LockedOut(
                    failedAttempts = failedAttempts,
                    lockoutRemainingMs = lockoutRemaining
                )
            }

            if (!validatePinFormat(pin) || pin.length != prefs.getInt(KEY_PIN_LENGTH, LEGACY_PIN_LENGTH)) {
                return PinVerifyResult.InvalidFormat("PIN должен состоять ровно из $PIN_LENGTH цифр")
            }

            val salt = hexToBytes(saltHex) ?: return PinVerifyResult.NotConfigured
            val expectedHash = hexToBytes(hashHex) ?: return PinVerifyResult.NotConfigured

            val matched = try {
                verifyPinHash(pin, salt, expectedHash)
            } finally {
                expectedHash.fill(0)
            }

            if (matched) {
                clearLockoutFields(prefs.edit()).commit()
                return PinVerifyResult.Success
            }

            val newFailed = failedAttempts + 1
            val lockoutMs = computeLockoutMillis(newFailed)
            val editor = prefs.edit().putInt(KEY_FAILED_ATTEMPTS, newFailed)
            if (lockoutMs > 0L) {
                editor.putLong(KEY_LOCKOUT_UNTIL_MS, nowMs + lockoutMs)
                    .putLong(KEY_LOCKOUT_DURATION_MS, lockoutMs)
                    .putLong(KEY_LOCKOUT_STARTED_WALL_MS, nowMs)
                    .putLong(KEY_LOCKOUT_STARTED_ELAPSED_MS, elapsedRealtimeMs ?: -1L)
            } else {
                editor.putLong(KEY_LOCKOUT_UNTIL_MS, 0L)
                    .putLong(KEY_LOCKOUT_DURATION_MS, 0L)
                    .putLong(KEY_LOCKOUT_STARTED_WALL_MS, 0L)
                    .putLong(KEY_LOCKOUT_STARTED_ELAPSED_MS, -1L)
            }
            check(editor.commit()) { "Не удалось сохранить состояние блокировки приложения" }

            PinVerifyResult.WrongPin(
                failedAttempts = newFailed,
                remainingBeforeLockout = (MAX_ATTEMPTS_BEFORE_LOCKOUT - newFailed).coerceAtLeast(0),
                lockoutRemainingMs = lockoutMs
            )
        }
    }

    fun getLockoutRemainingMs(
        context: Context,
        nowMs: Long = System.currentTimeMillis()
    ): Long {
        return getLockoutRemainingMsWithClocks(
            context = context,
            nowMs = nowMs,
            elapsedRealtimeMs = currentElapsedRealtimeMsOrNull()
        )
    }

    @VisibleForTesting
    internal fun getLockoutRemainingMsWithClocks(
        context: Context,
        nowMs: Long,
        elapsedRealtimeMs: Long?
    ): Long {
        return synchronized(lock) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            computeRemainingLockoutFromPrefs(prefs, nowMs, elapsedRealtimeMs)
        }
    }

    @VisibleForTesting
    internal fun getLockoutRemainingMsWithPrefs(
        prefs: SharedPreferences,
        nowMs: Long,
        elapsedRealtimeMs: Long?
    ): Long {
        return synchronized(lock) {
            computeRemainingLockoutFromPrefs(prefs, nowMs, elapsedRealtimeMs)
        }
    }

    fun getFailedAttempts(context: Context): Int {
        return synchronized(lock) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.getInt(KEY_FAILED_ATTEMPTS, 0)
        }
    }

    fun resetLockoutOnBiometricSuccess(context: Context) {
        synchronized(lock) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            clearLockoutFields(prefs.edit()).commit()
        }
    }

    fun clearPin(context: Context) {
        synchronized(lock) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val committed = clearLockoutFields(
                prefs.edit()
                    .remove(KEY_PIN_SALT_HEX)
                    .remove(KEY_PIN_LENGTH).remove(KEY_PIN_HASH_HEX)
            ).commit()
            if (!committed) {
                throw IllegalStateException("Не удалось синхронно удалить PIN-код")
            }
        }
    }

    @VisibleForTesting
    internal fun computeEffectiveRemainingLockoutMs(
        lockoutUntilWallMs: Long,
        lockoutDurationMs: Long,
        lockoutStartedWallMs: Long,
        lockoutStartedElapsedMs: Long,
        nowMs: Long,
        elapsedRealtimeMs: Long?
    ): Long {
        if (lockoutUntilWallMs <= 0L && lockoutDurationMs <= 0L) {
            return 0L
        }
        val maxDuration = if (lockoutDurationMs > 0L) {
            lockoutDurationMs.coerceAtMost(MAX_LOCKOUT_MS)
        } else {
            MAX_LOCKOUT_MS
        }
        val wallRemaining = if (lockoutStartedWallMs > 0L && nowMs < lockoutStartedWallMs) {
            maxDuration
        } else {
            (lockoutUntilWallMs - nowMs).coerceIn(0L, maxDuration)
        }

        if (elapsedRealtimeMs != null &&
            elapsedRealtimeMs >= 0L &&
            lockoutStartedElapsedMs >= 0L &&
            lockoutDurationMs > 0L
        ) {
            if (elapsedRealtimeMs >= lockoutStartedElapsedMs) {
                val monotonicDelta = elapsedRealtimeMs - lockoutStartedElapsedMs
                return (maxDuration - monotonicDelta).coerceIn(0L, maxDuration)
            }
        }
        return wallRemaining
    }

    @VisibleForTesting
    internal fun computeRemainingLockoutFromPrefs(
        prefs: SharedPreferences,
        nowMs: Long,
        elapsedRealtimeMs: Long?
    ): Long {
        return synchronized(lock) {
            computeEffectiveRemainingLockoutMs(
                lockoutUntilWallMs = prefs.getLong(KEY_LOCKOUT_UNTIL_MS, 0L),
                lockoutDurationMs = prefs.getLong(KEY_LOCKOUT_DURATION_MS, 0L),
                lockoutStartedWallMs = prefs.getLong(KEY_LOCKOUT_STARTED_WALL_MS, 0L),
                lockoutStartedElapsedMs = prefs.getLong(KEY_LOCKOUT_STARTED_ELAPSED_MS, -1L),
                nowMs = nowMs,
                elapsedRealtimeMs = elapsedRealtimeMs
            )
        }
    }

    private fun clearLockoutFields(editor: SharedPreferences.Editor): SharedPreferences.Editor {
        return editor
            .putInt(KEY_FAILED_ATTEMPTS, 0)
            .putLong(KEY_LOCKOUT_UNTIL_MS, 0L)
            .putLong(KEY_LOCKOUT_DURATION_MS, 0L)
            .putLong(KEY_LOCKOUT_STARTED_WALL_MS, 0L)
            .putLong(KEY_LOCKOUT_STARTED_ELAPSED_MS, -1L)
    }

    private fun currentElapsedRealtimeMsOrNull(): Long? {
        return try {
            SystemClock.elapsedRealtime()
        } catch (_: RuntimeException) {
            null
        } catch (_: LinkageError) {
            null
        }
    }

    fun isDemoModeSkipped(context: Context): Boolean {
        return synchronized(lock) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.getBoolean(KEY_DEMO_SKIPPED, false)
        }
    }

    fun setDemoModeSkipped(context: Context, skipped: Boolean) {
        synchronized(lock) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().putBoolean(KEY_DEMO_SKIPPED, skipped).commit()
        }
    }

    private fun bytesToHex(bytes: ByteArray): String {
        val digits = "0123456789abcdef"
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = digits[v ushr 4]
            out[i * 2 + 1] = digits[v and 0x0F]
        }
        return String(out)
    }

    private fun hexToBytes(hex: String): ByteArray? {
        if (hex.length % 2 != 0) return null
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) {
            val hi = Character.digit(hex[i * 2], 16)
            val lo = Character.digit(hex[i * 2 + 1], 16)
            if (hi < 0 || lo < 0) return null
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }
}
