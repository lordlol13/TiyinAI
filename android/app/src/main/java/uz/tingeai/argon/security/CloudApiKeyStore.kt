package uz.tingeai.argon.security

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import android.util.Base64
import androidx.annotation.RequiresApi
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object CloudApiKeyStore {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val MASTER_KEY_ALIAS = "argon_cloud_key_wrap_v1"
    private const val SECURE_PREFS_NAME = "argon_secure_prefs"
    private const val KEY_CIPHERTEXT = "wrapped_cloud_api_key_ct"
    private const val KEY_IV = "wrapped_cloud_api_key_iv"
    private const val LEGACY_PLAINTEXT_KEY = "cloud_api_key"

    interface CipherAdapter {
        fun encrypt(plaintext: ByteArray): Pair<ByteArray, ByteArray>
        fun decrypt(iv: ByteArray, ciphertext: ByteArray): ByteArray
    }

    object KeystoreCipherAdapter : CipherAdapter {
        override fun encrypt(plaintext: ByteArray): Pair<ByteArray, ByteArray> {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateHardwareKey())
            val ct = cipher.doFinal(plaintext)
            return cipher.iv to ct
        }

        override fun decrypt(iv: ByteArray, ciphertext: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateHardwareKey(), GCMParameterSpec(128, iv))
            return cipher.doFinal(ciphertext)
        }

        @Synchronized
        private fun getOrCreateHardwareKey(): SecretKey {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            ks.getKey(MASTER_KEY_ALIAS, null)?.let { return it as SecretKey }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                try {
                    return generateStrongBoxKey()
                } catch (_: StrongBoxUnavailableException) {
                } catch (_: ProviderException) {
                }
            }
            return generateTeeHardwareKey()
        }

        @RequiresApi(Build.VERSION_CODES.P)
        private fun generateStrongBoxKey(): SecretKey {
            val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            keyGen.init(
                KeyGenParameterSpec.Builder(
                    MASTER_KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setIsStrongBoxBacked(true)
                    .build(),
            )
            return keyGen.generateKey()
        }

        private fun generateTeeHardwareKey(): SecretKey {
            val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            keyGen.init(
                KeyGenParameterSpec.Builder(
                    MASTER_KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            return keyGen.generateKey()
        }
    }

    @Synchronized
    fun readApiKey(
        context: Context,
        cloudPrefs: SharedPreferences,
        cipherAdapter: CipherAdapter = KeystoreCipherAdapter,
    ): String {
        val securePrefs = context.getSharedPreferences(SECURE_PREFS_NAME, Context.MODE_PRIVATE)
        val legacy = cloudPrefs.getString(LEGACY_PLAINTEXT_KEY, null)?.trim().orEmpty()
        if (legacy.isNotEmpty()) {
            writeEncrypted(securePrefs, legacy, cipherAdapter)
            check(cloudPrefs.edit().remove(LEGACY_PLAINTEXT_KEY).commit()) {
                "Не удалось удалить устаревший открытый ключ API"
            }
            return legacy
        }
        if (cloudPrefs.contains(LEGACY_PLAINTEXT_KEY)) {
            check(cloudPrefs.edit().remove(LEGACY_PLAINTEXT_KEY).commit()) {
                "Не удалось удалить устаревший открытый ключ API"
            }
        }

        val ctB64 = securePrefs.getString(KEY_CIPHERTEXT, null) ?: return ""
        val ivB64 = securePrefs.getString(KEY_IV, null) ?: return ""
        val iv = Base64.decode(ivB64, Base64.NO_WRAP)
        val ct = Base64.decode(ctB64, Base64.NO_WRAP)
        if (iv.isEmpty() || ct.isEmpty()) return ""
        val plainBytes = cipherAdapter.decrypt(iv, ct)
        return try {
            String(plainBytes, Charsets.UTF_8).trim()
        } finally {
            plainBytes.fill(0)
        }
    }

    @Synchronized
    fun writeApiKey(
        context: Context,
        cloudPrefs: SharedPreferences,
        apiKey: String,
        cipherAdapter: CipherAdapter = KeystoreCipherAdapter,
    ) {
        val securePrefs = context.getSharedPreferences(SECURE_PREFS_NAME, Context.MODE_PRIVATE)
        val trimmed = apiKey.trim()
        val clearedLegacy = cloudPrefs.edit().remove(LEGACY_PLAINTEXT_KEY).commit()
        check(clearedLegacy) { "Не удалось очистить устаревший открытый ключ API" }
        if (trimmed.isEmpty()) {
            val cleared = securePrefs.edit()
                .remove(KEY_CIPHERTEXT)
                .remove(KEY_IV)
                .commit()
            check(cleared) { "Не удалось удалить зашифрованный ключ API" }
            return
        }
        writeEncrypted(securePrefs, trimmed, cipherAdapter)
    }

    private fun writeEncrypted(
        securePrefs: SharedPreferences,
        apiKey: String,
        cipherAdapter: CipherAdapter,
    ) {
        val bytes = apiKey.toByteArray(Charsets.UTF_8)
        try {
            val (iv, ct) = cipherAdapter.encrypt(bytes)
            val committed = securePrefs.edit()
                .putString(KEY_CIPHERTEXT, Base64.encodeToString(ct, Base64.NO_WRAP))
                .putString(KEY_IV, Base64.encodeToString(iv, Base64.NO_WRAP))
                .commit()
            check(committed) { "Failed to persist encrypted cloud API key" }
        } finally {
            bytes.fill(0)
        }
    }
}
