package uz.tingeai.argon

import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import uz.tingeai.argon.security.ConfirmationSigner
import uz.tingeai.argon.security.UserAuthPrompt

class UserAuthPromptTest {

    @Test
    fun api30AndAboveAllowsBiometricOrDeviceCredentialForTheCryptoBoundKey() {
        assertEquals(BIOMETRIC_STRONG or DEVICE_CREDENTIAL, UserAuthPrompt.authenticators(30))
        assertEquals(BIOMETRIC_STRONG or DEVICE_CREDENTIAL, UserAuthPrompt.authenticators(35))
        assertTrue(UserAuthPrompt.allowsDeviceCredential(30))
    }

    @Test
    fun belowApi30OnlyStrongBiometricsCanUnlockTheKey() {
        // androidx.biometric cannot combine a CryptoObject with device credentials before API 30;
        // an unbound PIN prompt would prove nothing to Rust.
        assertEquals(BIOMETRIC_STRONG, UserAuthPrompt.authenticators(26))
        assertEquals(BIOMETRIC_STRONG, UserAuthPrompt.authenticators(29))
        assertFalse(UserAuthPrompt.allowsDeviceCredential(29))
    }

    @Test
    fun userAuthKeyUsesANewAliasSoExistingBiometricOnlyKeysAreReplaced() {
        assertNotEquals(ConfirmationSigner.LEGACY_BIO_CONFIRM_KEY_ALIAS, ConfirmationSigner.BIO_CONFIRM_KEY_ALIAS)
        assertNotEquals(ConfirmationSigner.CONFIRM_KEY_ALIAS, ConfirmationSigner.BIO_CONFIRM_KEY_ALIAS)
    }
}
