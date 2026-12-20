package uz.tingeai.argon.security

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import androidx.annotation.VisibleForTesting
import uniffi.argon_core.ArgonCore
import uniffi.argon_core.ArgonCoreInterface
import uz.tingeai.argon.EngineHolder
import java.lang.ref.WeakReference
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec

object ConfirmationSigner {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    const val CONFIRM_KEY_ALIAS = "argon_tx_confirm_p256_v1"

    const val BIO_CONFIRM_KEY_ALIAS = "argon_tx_confirm_userauth_p256_v2"

    internal const val LEGACY_BIO_CONFIRM_KEY_ALIAS = "argon_tx_confirm_bio_p256_v1"

    private val keystoreLock = Any()

    internal interface KeyProvider {
        fun getStandardPublicKeySpki(): ByteArray
        fun signWithStandardKey(payloadHash: String): String
        fun getBiometricPublicKeySpki(): ByteArray
        fun prepareBiometricSignature(): Signature?
        fun regenerateBiometricKeySpki(): ByteArray = getBiometricPublicKeySpki()
    }

    @Volatile
    private var testKeyProvider: KeyProvider? = null

    private var lastRegisteredStdCore: WeakReference<ArgonCoreInterface>? = null
    private var lastRegisteredStdSpki: ByteArray? = null
    private var lastRegisteredBioCore: WeakReference<ArgonCoreInterface>? = null
    private var lastRegisteredBioSpki: ByteArray? = null

    @VisibleForTesting
    internal fun setTestKeyProvider(provider: KeyProvider?) {
        synchronized(keystoreLock) {
            testKeyProvider = provider
            clearRegistrationCachesLocked()
        }
    }

    @VisibleForTesting
    internal fun resetRegistrationCacheForTest() {
        synchronized(keystoreLock) {
            clearRegistrationCachesLocked()
        }
    }

    private fun clearRegistrationCachesLocked() {
        lastRegisteredStdCore = null
        lastRegisteredStdSpki = null
        lastRegisteredBioCore = null
        lastRegisteredBioSpki = null
    }

    fun ensureRegisteredWithCore(core: ArgonCoreInterface) {
        ensureRegisteredWithCoreInternal(core)
    }

    @VisibleForTesting
    internal fun ensureRegisteredWithCoreInternal(core: ArgonCoreInterface) {
        try {
            synchronized(keystoreLock) {
                val spkiBytes = testKeyProvider?.getStandardPublicKeySpki()
                    ?: getOrCreateStandardKeyPairPublicKeySpkiLocked()
                registerStandardIfNeededLocked(core, spkiBytes)
            }
        } catch (e: Exception) {
            throw IllegalStateException(
                "Не удалось зарегистрировать аппаратный ключ подтверждения AndroidKeyStore",
                e
            )
        }
    }

    fun ensureBiometricKeyRegisteredWithCore(core: ArgonCoreInterface) {
        ensureBiometricKeyRegisteredWithCoreInternal(core)
    }

    @VisibleForTesting
    internal fun ensureBiometricKeyRegisteredWithCoreInternal(core: ArgonCoreInterface) {
        try {
            synchronized(keystoreLock) {
                val spkiBytes = testKeyProvider?.getBiometricPublicKeySpki()
                    ?: getOrCreateBiometricKeyPairPublicKeySpkiLocked()
                registerBiometricIfNeededLocked(core, spkiBytes)
            }
        } catch (e: Exception) {
            throw IllegalStateException(
                "Не удалось зарегистрировать биометрический ключ подтверждения AndroidKeyStore",
                e
            )
        }
    }

    fun prepareBiometricSignature(): Signature? {
        return prepareBiometricSignatureInternal(EngineHolder.currentOrNull())
    }

    fun prepareBiometricSignature(core: ArgonCoreInterface?): Signature? {
        return prepareBiometricSignatureInternal(core ?: EngineHolder.currentOrNull())
    }

    @VisibleForTesting
    internal fun prepareBiometricSignatureInternal(core: ArgonCoreInterface?): Signature? {
        return try {
            initBiometricSignatureOnce()
        } catch (_: KeyPermanentlyInvalidatedException) {
            try {
                val newSpki = synchronized(keystoreLock) {
                    lastRegisteredBioCore = null
                    lastRegisteredBioSpki = null
                    val provider = testKeyProvider
                    if (provider != null) {
                        provider.regenerateBiometricKeySpki()
                    } else {
                        deleteKeyAliasQuietlyLocked(BIO_CONFIRM_KEY_ALIAS)
                        getOrCreateBiometricKeyPairPublicKeySpkiLocked()
                    }
                }
                val targetCore = core ?: EngineHolder.currentOrNull()
                if (targetCore != null) {
                    synchronized(keystoreLock) {
                        registerBiometricIfNeededLocked(targetCore, newSpki)
                    }
                }
                initBiometricSignatureOnce()
            } catch (_: Exception) {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun completeBiometricSignatureHex(signature: Signature, payloadHash: String): String {
        require(payloadHash.isNotEmpty()) { "payloadHash не может быть пустым" }
        try {
            signature.update(payloadHash.toByteArray(Charsets.UTF_8))
            val derBytes = signature.sign()
            return bytesToHex(derBytes)
        } catch (e: Exception) {
            throw IllegalStateException("Не удалось подписать payloadHash биометрическим ключом", e)
        }
    }

    fun signPayloadHashHex(payloadHash: String): String {
        require(payloadHash.isNotEmpty()) { "payloadHash не может быть пустым" }
        return synchronized(keystoreLock) {
            testKeyProvider?.let { return@synchronized it.signWithStandardKey(payloadHash) }

            try {
                val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
                val entry = ks.getEntry(CONFIRM_KEY_ALIAS, null) as? KeyStore.PrivateKeyEntry
                    ?: run {
                        getOrCreateStandardKeyPairPublicKeySpkiLocked()
                        val reloaded = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
                        reloaded.getEntry(CONFIRM_KEY_ALIAS, null) as KeyStore.PrivateKeyEntry
                    }
                signWithPrivateKey(entry.privateKey, payloadHash.toByteArray(Charsets.UTF_8))
            } catch (e: Exception) {
                throw IllegalStateException("Аппаратный ключ подтверждения недоступен", e)
            }
        }
    }

    fun bytesToHex(bytes: ByteArray): String {
        val hexChars = CharArray(bytes.size * 2)
        val digits = "0123456789abcdef"
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            hexChars[i * 2] = digits[v ushr 4]
            hexChars[i * 2 + 1] = digits[v and 0x0F]
        }
        return String(hexChars)
    }

    private fun registerStandardIfNeededLocked(core: ArgonCoreInterface, spkiBytes: ByteArray) {
        if (lastRegisteredStdCore?.get() === core &&
            lastRegisteredStdSpki != null &&
            lastRegisteredStdSpki!!.contentEquals(spkiBytes)
        ) {
            return
        }
        core.registerConfirmationPublicKey(spkiBytes)
        lastRegisteredStdCore = WeakReference(core)
        lastRegisteredStdSpki = spkiBytes.copyOf()
    }

    private fun registerBiometricIfNeededLocked(core: ArgonCoreInterface, spkiBytes: ByteArray) {
        if (lastRegisteredBioCore?.get() === core &&
            lastRegisteredBioSpki != null &&
            lastRegisteredBioSpki!!.contentEquals(spkiBytes)
        ) {
            return
        }
        core.registerBiometricConfirmationPubkeyHex(bytesToHex(spkiBytes))
        lastRegisteredBioCore = WeakReference(core)
        lastRegisteredBioSpki = spkiBytes.copyOf()
    }

    private fun initBiometricSignatureOnce(): Signature? {
        return synchronized(keystoreLock) {
            testKeyProvider?.let { return@synchronized it.prepareBiometricSignature() }
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val entry = ks.getEntry(BIO_CONFIRM_KEY_ALIAS, null) as? KeyStore.PrivateKeyEntry
                ?: run {
                    getOrCreateBiometricKeyPairPublicKeySpkiLocked()
                    val reloaded = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
                    reloaded.getEntry(BIO_CONFIRM_KEY_ALIAS, null) as KeyStore.PrivateKeyEntry
                }
            val signature = Signature.getInstance("SHA256withECDSA")
            signature.initSign(entry.privateKey)
            signature
        }
    }

    private fun getOrCreateStandardKeyPairPublicKeySpkiLocked(): ByteArray {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        ks.getCertificate(CONFIRM_KEY_ALIAS)?.publicKey?.encoded?.let { return it }

        val kpg = KeyPairGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_EC,
            ANDROID_KEYSTORE
        )
        val spec = KeyGenParameterSpec.Builder(
            CONFIRM_KEY_ALIAS,
            KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
        )
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .build()
        kpg.initialize(spec)
        return kpg.generateKeyPair().public.encoded
    }

    private fun getOrCreateBiometricKeyPairPublicKeySpkiLocked(): ByteArray {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        ks.getCertificate(BIO_CONFIRM_KEY_ALIAS)?.publicKey?.encoded?.let { return it }

        val kpg = KeyPairGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_EC,
            ANDROID_KEYSTORE
        )
        val builder = KeyGenParameterSpec.Builder(
            BIO_CONFIRM_KEY_ALIAS,
            KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
        )
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setUserAuthenticationParameters(
                0,
                KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL
            )
        } else {
            @Suppress("DEPRECATION")
            builder.setUserAuthenticationValidityDurationSeconds(-1)
        }

        kpg.initialize(builder.build())
        val publicKey = kpg.generateKeyPair().public.encoded
        deleteKeyAliasQuietlyLocked(LEGACY_BIO_CONFIRM_KEY_ALIAS)
        return publicKey
    }

    private fun deleteKeyAliasQuietlyLocked(alias: String) {
        try {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (ks.containsAlias(alias)) {
                ks.deleteEntry(alias)
            }
        } catch (_: Exception) {
        }
    }

    private fun signWithPrivateKey(privateKey: PrivateKey, messageBytes: ByteArray): String {
        val signature = Signature.getInstance("SHA256withECDSA")
        signature.initSign(privateKey)
        signature.update(messageBytes)
        return bytesToHex(signature.sign())
    }
}
