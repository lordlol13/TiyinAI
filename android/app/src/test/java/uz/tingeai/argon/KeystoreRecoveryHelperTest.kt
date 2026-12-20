package uz.tingeai.argon

import android.content.Context
import android.security.keystore.KeyPermanentlyInvalidatedException
import androidx.fragment.app.FragmentActivity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import uz.tingeai.argon.security.KeystoreRecoveryHelper
import java.io.File
import java.io.IOException
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException

@RunWith(RobolectricTestRunner::class)
class KeystoreRecoveryHelperTest {

    @Test
    fun detectsKeystoreUnrecoverableExceptionsInCauseChain() {
        assertTrue(KeystoreRecoveryHelper.isKeystoreUnrecoverable(AEADBadTagException("bad tag")))
        assertTrue(KeystoreRecoveryHelper.isKeystoreUnrecoverable(KeyPermanentlyInvalidatedException("invalidated")))
        assertTrue(KeystoreRecoveryHelper.isKeystoreUnrecoverable(UnrecoverableKeyException("unrecoverable")))
        assertTrue(
            KeystoreRecoveryHelper.isKeystoreUnrecoverable(
                IllegalStateException("wrapper", RuntimeException("inner", AEADBadTagException("bad tag")))
            )
        )

        assertFalse(KeystoreRecoveryHelper.isKeystoreUnrecoverable(null))
        assertFalse(KeystoreRecoveryHelper.isKeystoreUnrecoverable(IOException("disk full")))
        assertFalse(KeystoreRecoveryHelper.isKeystoreUnrecoverable(IllegalStateException("generic")))
    }

    @Test
    fun resetLocalDataDeletesDbFilesAndClearsSecurePrefs() {
        val activity = Robolectric.buildActivity(FragmentActivity::class.java).create().get()
        val dbFile = File(activity.filesDir, "argon_vault.db").apply { writeText("encrypted") }
        val walFile = File(activity.filesDir, "argon_vault.db-wal").apply { writeText("wal") }
        val shmFile = File(activity.filesDir, "argon_vault.db-shm").apply { writeText("shm") }
        val securePrefs = activity.getSharedPreferences("argon_secure_prefs", Context.MODE_PRIVATE)
        securePrefs.edit().putString("wrapped_db_key_ct", "abc").putString("wrapped_db_key_iv", "def").commit()
        val cloudPrefs = activity.getSharedPreferences("argon_ai_cloud_prefs", Context.MODE_PRIVATE)
        cloudPrefs.edit().putBoolean("cloud_consent_enabled", true).commit()
        val legacyCloudPrefs = activity.getSharedPreferences("argon_cloud_ai", Context.MODE_PRIVATE)
        legacyCloudPrefs.edit().putString("legacy", "1").commit()
        val lockPrefs = activity.getSharedPreferences("argon_app_lock_prefs", Context.MODE_PRIVATE)
        lockPrefs.edit().putString("pin_hash", "hash").commit()
        val legacyLockPrefs = activity.getSharedPreferences("argon_app_lock", Context.MODE_PRIVATE)
        legacyLockPrefs.edit().putString("legacy_lock", "1").commit()

        assertTrue(dbFile.exists())
        assertTrue(securePrefs.contains("wrapped_db_key_ct"))
        assertTrue(cloudPrefs.contains("cloud_consent_enabled"))
        assertTrue(lockPrefs.contains("pin_hash"))

        val ok = KeystoreRecoveryHelper.resetLocalData(activity)
        assertTrue(ok)
        assertFalse(dbFile.exists())
        assertFalse(walFile.exists())
        assertFalse(shmFile.exists())
        assertFalse(securePrefs.contains("wrapped_db_key_ct"))
        assertFalse(securePrefs.contains("wrapped_db_key_iv"))
        assertFalse(cloudPrefs.contains("cloud_consent_enabled"))
        assertFalse(legacyCloudPrefs.contains("legacy"))
        assertFalse(lockPrefs.contains("pin_hash"))
        assertFalse(legacyLockPrefs.contains("legacy_lock"))
    }
}
