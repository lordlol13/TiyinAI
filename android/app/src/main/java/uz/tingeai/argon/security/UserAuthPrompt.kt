package uz.tingeai.argon.security

import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt

/**
 * Single source of truth for unlocking the user-auth confirmation key
 * ([ConfirmationSigner.BIO_CONFIRM_KEY_ALIAS]) through `BiometricPrompt.CryptoObject`.
 *
 * Rust accepts only this key's signature for transfers above the confirmation limit, so every
 * screen that confirms a payment must use these authenticators:
 * - API 30+: strong biometrics **or** the device PIN/pattern/password. Both unlock the key
 *   cryptographically, so a phone without a fingerprint sensor can still approve large transfers.
 * - API 26–29: strong biometrics only. androidx.biometric cannot combine a `CryptoObject` with
 *   device credentials there, and an unbound PIN prompt proves nothing to Rust.
 */
object UserAuthPrompt {

    fun authenticators(sdkInt: Int = Build.VERSION.SDK_INT): Int =
        if (sdkInt >= Build.VERSION_CODES.R) {
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
        } else {
            BiometricManager.Authenticators.BIOMETRIC_STRONG
        }

    fun allowsDeviceCredential(sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
        authenticators(sdkInt) and BiometricManager.Authenticators.DEVICE_CREDENTIAL != 0

    /** True when this device can currently unlock the user-auth key. */
    fun canAuthenticate(manager: BiometricManager): Boolean =
        manager.canAuthenticate(authenticators()) == BiometricManager.BIOMETRIC_SUCCESS

    /**
     * Builds the prompt for a crypto-bound confirmation. A negative button is only legal when
     * device credentials are not allowed (the system then provides its own "use PIN" path).
     */
    fun promptInfo(title: String, subtitle: String): BiometricPrompt.PromptInfo {
        val builder = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(authenticators())
        if (!allowsDeviceCredential()) {
            builder.setNegativeButtonText("Отмена")
        }
        return builder.build()
    }
}
