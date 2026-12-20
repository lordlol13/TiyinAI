package uz.tingeai.argon

import android.content.Context
import androidx.fragment.app.FragmentActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import uz.tingeai.argon.security.CloudApiKeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@RunWith(RobolectricTestRunner::class)
class CloudApiKeyStoreTest {

    private class SoftwareAesGcmAdapter : CloudApiKeyStore.CipherAdapter {
        private val key: SecretKey = KeyGenerator.getInstance("AES").apply {
            init(256, SecureRandom())
        }.generateKey()

        override fun encrypt(plaintext: ByteArray): Pair<ByteArray, ByteArray> {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            return cipher.iv to cipher.doFinal(plaintext)
        }

        override fun decrypt(iv: ByteArray, ciphertext: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            return cipher.doFinal(ciphertext)
        }
    }

    @Test
    fun roundTripAndLegacyPlaintextMigrationDeletesPlaintext() {
        val activity = Robolectric.buildActivity(FragmentActivity::class.java).create().get()
        val cloudPrefs = activity.getSharedPreferences("argon_cloud_ai_test", Context.MODE_PRIVATE)
        val adapter = SoftwareAesGcmAdapter()

        // Seed legacy plaintext key
        cloudPrefs.edit().putString("cloud_api_key", "sk-legacy-secret-123").commit()
        assertTrue(cloudPrefs.contains("cloud_api_key"))

        // First read migrates to encrypted prefs and deletes legacy plaintext
        val migrated = CloudApiKeyStore.readApiKey(activity, cloudPrefs, adapter)
        assertEquals("sk-legacy-secret-123", migrated)
        assertFalse(cloudPrefs.contains("cloud_api_key"))
        assertNull(cloudPrefs.getString("cloud_api_key", null))

        // Subsequent read returns decrypted value from secure prefs
        assertEquals("sk-legacy-secret-123", CloudApiKeyStore.readApiKey(activity, cloudPrefs, adapter))

        // Write new key and verify encrypted storage + clearing
        CloudApiKeyStore.writeApiKey(activity, cloudPrefs, "sk-new-secret-456", adapter)
        assertFalse(cloudPrefs.contains("cloud_api_key"))
        assertEquals("sk-new-secret-456", CloudApiKeyStore.readApiKey(activity, cloudPrefs, adapter))

        CloudApiKeyStore.writeApiKey(activity, cloudPrefs, "", adapter)
        assertEquals("", CloudApiKeyStore.readApiKey(activity, cloudPrefs, adapter))
    }
}
