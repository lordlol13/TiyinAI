package uz.tingeai.argon.security

import android.content.Context
import android.security.keystore.KeyPermanentlyInvalidatedException
import java.io.File
import java.security.KeyStore
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException
import javax.crypto.BadPaddingException

object KeystoreRecoveryHelper {
    private const val SECURE_PREFS_NAME = "argon_secure_prefs"
    private const val CLOUD_PREFS_NAME = "argon_ai_cloud_prefs"
    private const val LEGACY_CLOUD_PREFS_NAME = "argon_cloud_ai"
    private const val APP_LOCK_PREFS_NAME = "argon_app_lock_prefs"
    private const val LEGACY_APP_LOCK_PREFS_NAME = "argon_app_lock"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"

    private val KEYSTORE_ALIASES = listOf(
        "argon_sqlcipher_wrap_key_v1",
        "argon_cloud_key_wrap_v1",
        "argon_tx_confirm_p256_v1",
        "argon_tx_confirm_userauth_p256_v2",
        "argon_tx_confirm_bio_p256_v1",
    )

    private val DB_FILENAMES = listOf(
        "argon_vault.db",
        "argon_vault.db-wal",
        "argon_vault.db-shm",
        "argon_vault.db-journal",
        "argon_vault_qa.db",
        "argon_vault_qa.db-wal",
        "argon_vault_qa.db-shm",
        "argon_vault_qa.db-journal",
        "argon_core.db",
        "argon_core.db-wal",
        "argon_core.db-shm",
        "argon_core.db-journal",
    )

    fun isKeystoreUnrecoverable(throwable: Throwable?): Boolean {
        val visited = HashSet<Throwable>()
        var current = throwable
        while (current != null && visited.add(current)) {
            if (
                current is AEADBadTagException ||
                current is KeyPermanentlyInvalidatedException ||
                current is UnrecoverableKeyException ||
                current is BadPaddingException
            ) {
                return true
            }
            current = current.cause
        }
        return false
    }

    fun resetLocalData(context: Context): Boolean {
        var allDeleted = true

        for (name in DB_FILENAMES) {
            val fileInFiles = File(context.filesDir, name)
            if (fileInFiles.exists() && !fileInFiles.delete()) {
                allDeleted = false
            }
            val dbPath = context.getDatabasePath(name)
            if (dbPath.exists() && !dbPath.delete()) {
                allDeleted = false
            }
        }

        for (
            prefsName in listOf(
                SECURE_PREFS_NAME,
                CLOUD_PREFS_NAME,
                LEGACY_CLOUD_PREFS_NAME,
                APP_LOCK_PREFS_NAME,
                LEGACY_APP_LOCK_PREFS_NAME,
            )
        ) {
            val cleared = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
                .edit()
                .clear()
                .commit()
            if (!cleared) {
                allDeleted = false
            }
        }

        runCatching {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            for (alias in KEYSTORE_ALIASES) {
                if (ks.containsAlias(alias)) {
                    ks.deleteEntry(alias)
                }
            }
        }

        return allDeleted
    }
}
