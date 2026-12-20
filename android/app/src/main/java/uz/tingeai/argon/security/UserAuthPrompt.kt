package uz.tingeai.argon.security

import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt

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

    fun canAuthenticate(manager: BiometricManager): Boolean =
        manager.canAuthenticate(authenticators()) == BiometricManager.BIOMETRIC_SUCCESS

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
