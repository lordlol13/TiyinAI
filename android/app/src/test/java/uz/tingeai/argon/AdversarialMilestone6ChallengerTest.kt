package uz.tingeai.argon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import uz.tingeai.argon.security.AppLockManager
import uz.tingeai.argon.security.ConfirmationSigner
import uz.tingeai.argon.voice.SpeakerEmbedder
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class AdversarialMilestone6ChallengerTest {

    @Test
    fun appLockManagerValidatesStrictSixDigitAsciiPinFormat() {
        assertTrue(AppLockManager.validatePinFormat("000000"))
        assertTrue(AppLockManager.validatePinFormat("123456"))
        assertTrue(AppLockManager.validatePinFormat("987654"))

        val invalidPins = listOf(
            "",
            "12345",
            "1234567",
            "12345a",
            "123 56",
            " 123456",
            "-12345",
            "١٢٣٤٥٦"
        )
        for (bad in invalidPins) {
            assertFalse("Expected invalid PIN format for '$bad'", AppLockManager.validatePinFormat(bad))
        }
    }

    @Test
    fun appLockManagerPbkdf2HashingVerificationAndWrongPinRejection() {
        val saltA = AppLockManager.generateSalt(SecureRandom())
        val saltB = ByteArray(AppLockManager.SALT_BYTES) { idx -> (idx + 17).toByte() }
        assertEquals(AppLockManager.SALT_BYTES, saltA.size)

        val hashA = AppLockManager.hashPin("482910", saltA)
        val hashB = AppLockManager.hashPin("482910", saltB)

        assertEquals(32, hashA.size)
        assertEquals(32, hashB.size)

        assertFalse(
            "Salted PBKDF2 hashes must differ for distinct salts",
            hashA.contentEquals(hashB)
        )

        assertTrue(AppLockManager.verifyPinHash("482910", saltA, hashA))
        assertTrue(AppLockManager.verifyPinHash("482910", saltB, hashB))

        assertFalse(AppLockManager.verifyPinHash("482911", saltA, hashA))
        assertFalse(AppLockManager.verifyPinHash("000000", saltA, hashA))
        assertFalse(AppLockManager.verifyPinHash("482910", saltB, hashA))
        assertFalse(AppLockManager.verifyPinHash("48291", saltA, hashA))
        assertFalse(AppLockManager.verifyPinHash("482910", ByteArray(8), hashA))
        assertFalse(AppLockManager.verifyPinHash("482910", saltA, ByteArray(0)))

        try {
            AppLockManager.hashPin("12345", saltA)
            fail("hashPin must reject 5-digit PIN")
        } catch (_: IllegalArgumentException) {
        }
        try {
            AppLockManager.hashPin("123456", ByteArray(8))
            fail("hashPin must reject < 16 byte salt")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test
    fun appLockManagerExponentialLockoutScheduleMatchesSpec() {
        assertEquals(5, AppLockManager.MAX_ATTEMPTS_BEFORE_LOCKOUT)
        assertEquals(30_000L, AppLockManager.BASE_LOCKOUT_MS)
        assertEquals(1_800_000L, AppLockManager.MAX_LOCKOUT_MS)

        for (attempts in -1..4) {
            assertEquals("attempts=$attempts must have 0 lockout", 0L, AppLockManager.computeLockoutMillis(attempts))
        }

        assertEquals(30_000L, AppLockManager.computeLockoutMillis(5))
        assertEquals(60_000L, AppLockManager.computeLockoutMillis(6))
        assertEquals(120_000L, AppLockManager.computeLockoutMillis(7))
        assertEquals(240_000L, AppLockManager.computeLockoutMillis(8))
        assertEquals(480_000L, AppLockManager.computeLockoutMillis(9))
        assertEquals(960_000L, AppLockManager.computeLockoutMillis(10))
        assertEquals(1_800_000L, AppLockManager.computeLockoutMillis(11))
        assertEquals(1_800_000L, AppLockManager.computeLockoutMillis(50))
    }

    private fun synthesizeVoiceLikeChirp(
        numSamples: Int,
        sampleRate: Double = 16_000.0,
        baseFreqHz: Double,
        chirpSpanHz: Double,
        leadingSilence: Int = 0,
        trailingSilence: Int = 0
    ): FloatArray {
        val total = leadingSilence + numSamples + trailingSilence
        val pcm = FloatArray(total)
        var phase1 = 0.0
        var phase2 = 0.0
        var phase3 = 0.0
        for (i in 0 until numSamples) {
            val t = i.toDouble() / numSamples.toDouble()
            val f0 = baseFreqHz + chirpSpanHz * sin(2.0 * PI * 1.5 * t)
            phase1 += 2.0 * PI * f0 / sampleRate
            phase2 += 2.0 * PI * (2.0 * f0) / sampleRate
            phase3 += 2.0 * PI * (3.0 * f0) / sampleRate
            val env = sin(PI * t)
            pcm[leadingSilence + i] =
                (env * (0.55 * sin(phase1) + 0.30 * sin(phase2) + 0.15 * sin(phase3))).toFloat()
        }
        return pcm
    }

    private fun l2Norm(vec: List<Float>): Double {
        var sumSq = 0.0
        for (v in vec) {
            assertTrue("Embedding element must be finite, got $v", v.isFinite())
            sumSq += v.toDouble() * v.toDouble()
        }
        return sqrt(sumSq)
    }

    @Test
    fun speakerEmbedderReportsHonestNonNeuralStatusAndHandlesEmptyOrSilentInput() {
        assertFalse(
            "SpeakerEmbedder must honestly report IS_NEURAL_ONNX_MODEL == false",
            SpeakerEmbedder.IS_NEURAL_ONNX_MODEL
        )
        assertEquals("spectral-cepstral-heuristic-v1", SpeakerEmbedder.DEFAULT_MODEL_ID)
        assertEquals(256, SpeakerEmbedder.EMBEDDING_DIM)

        val emptyEmb = SpeakerEmbedder.extractEmbeddingInMemory(FloatArray(0))
        assertEquals(SpeakerEmbedder.EMBEDDING_DIM, emptyEmb.size)
        assertEquals(0.0, l2Norm(emptyEmb), 1e-6)

        val silentEmb = SpeakerEmbedder.extractEmbeddingInMemory(FloatArray(16_000))
        assertEquals(SpeakerEmbedder.EMBEDDING_DIM, silentEmb.size)
        assertEquals(0.0, l2Norm(silentEmb), 1e-6)

        val noisy = synthesizeVoiceLikeChirp(numSamples = 8_000, baseFreqHz = 210.0, chirpSpanHz = 30.0)
        noisy[10] = Float.NaN
        noisy[500] = Float.POSITIVE_INFINITY
        noisy[1200] = Float.NEGATIVE_INFINITY
        val sanitizedEmb = SpeakerEmbedder.extractEmbeddingInMemory(noisy)
        assertEquals(SpeakerEmbedder.EMBEDDING_DIM, sanitizedEmb.size)
        assertTrue("Non-silent waveform must remain L2-normalized", abs(l2Norm(sanitizedEmb) - 1.0) < 1e-4)
    }

    @Test
    fun speakerEmbedderIsShiftInvariantL2NormalizedAndDiscriminatesFrequencyProfiles() {
        val base = synthesizeVoiceLikeChirp(
            numSamples = 16_000,
            baseFreqHz = 180.0,
            chirpSpanHz = 45.0,
            leadingSilence = 200,
            trailingSilence = 200
        )
        val shiftedShort = synthesizeVoiceLikeChirp(
            numSamples = 16_000,
            baseFreqHz = 180.0,
            chirpSpanHz = 45.0,
            leadingSilence = 200 + 237,
            trailingSilence = 200
        )
        val shiftedLong = synthesizeVoiceLikeChirp(
            numSamples = 16_000,
            baseFreqHz = 180.0,
            chirpSpanHz = 45.0,
            leadingSilence = 200 + 1_333,
            trailingSilence = 400
        )
        val distinctProfile = synthesizeVoiceLikeChirp(
            numSamples = 16_000,
            baseFreqHz = 1_350.0,
            chirpSpanHz = 180.0,
            leadingSilence = 200,
            trailingSilence = 200
        )

        val embBase = SpeakerEmbedder.extractEmbeddingInMemory(base)
        val embShiftedShort = SpeakerEmbedder.extractEmbeddingInMemory(shiftedShort)
        val embShiftedLong = SpeakerEmbedder.extractEmbeddingInMemory(shiftedLong)
        val embDistinct = SpeakerEmbedder.extractEmbeddingInMemory(distinctProfile)

        assertEquals(SpeakerEmbedder.EMBEDDING_DIM, embBase.size)
        assertTrue("Base embedding L2 norm must be ~1.0", abs(l2Norm(embBase) - 1.0) < 1e-4)
        assertTrue("Shifted embedding L2 norm must be ~1.0", abs(l2Norm(embShiftedShort) - 1.0) < 1e-4)
        assertTrue("Distinct embedding L2 norm must be ~1.0", abs(l2Norm(embDistinct) - 1.0) < 1e-4)

        val simShort = SpeakerEmbedder.cosineSimilarity(embBase, embShiftedShort)
        val simLong = SpeakerEmbedder.cosineSimilarity(embBase, embShiftedLong)
        val simDistinct = SpeakerEmbedder.cosineSimilarity(embBase, embDistinct)

        assertTrue(
            "Time-shifted waveform (+237 samples) must yield cosine similarity > 0.85, got $simShort",
            simShort > 0.85f
        )
        assertTrue(
            "Time-shifted waveform (+1333 samples) must yield cosine similarity > 0.85, got $simLong",
            simLong > 0.85f
        )
        assertTrue(
            "Distinct frequency profile similarity ($simDistinct) must be strictly lower than shifted similarity ($simShort)",
            simDistinct < simShort - 0.15f
        )
    }

    @Test
    fun confirmationSignerCompletesValidDerEcdsaP256SignatureHex() {
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"))
        val kp = kpg.generateKeyPair()

        val payloadHash = "a3f0c8d9e1b2a4c5d6e7f8091a2b3c4d5e6f708192a3b4c5d6e7f8091a2b3c4d"
        val signer = Signature.getInstance("SHA256withECDSA").apply {
            initSign(kp.private)
        }

        val sigHex = ConfirmationSigner.completeBiometricSignatureHex(signer, payloadHash)
        assertTrue("DER hex must have even length and lowercase hex digits", sigHex.length % 2 == 0 && sigHex.length >= 120)
        assertTrue(sigHex.all { it in '0'..'9' || it in 'a'..'f' })

        val derBytes = ByteArray(sigHex.length / 2) { i ->
            sigHex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        val verifier = Signature.getInstance("SHA256withECDSA").apply {
            initVerify(kp.public)
            update(payloadHash.toByteArray(Charsets.UTF_8))
        }
        assertTrue("Produced DER signature must verify against the P-256 public key", verifier.verify(derBytes))

        try {
            val emptySig = Signature.getInstance("SHA256withECDSA").apply { initSign(kp.private) }
            ConfirmationSigner.completeBiometricSignatureHex(emptySig, "")
            fail("Empty payloadHash must be rejected")
        } catch (_: IllegalArgumentException) {
        }
    }
}
