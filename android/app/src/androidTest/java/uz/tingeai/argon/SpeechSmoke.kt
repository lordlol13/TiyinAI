package uz.tingeai.argon

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import uniffi.argon_core.ArgonCore
import uniffi.argon_core.CommandProposal
import uniffi.argon_core.TxOrigin
import uz.tingeai.argon.llm.LocalModelManager
import uz.tingeai.argon.voice.OfflineSpeechRecognizer
import uz.tingeai.argon.voice.SpeakerEmbedder
import uz.tingeai.argon.voice.SttRecognitionResult

/** Opt-in device smoke test. Uses only the catalog's pinned GigaAM example, never the microphone. */
class SpeechSmoke : Instrumentation() {
    private var suite: String? = null

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        suite = arguments?.getString("suite")
        start()
    }

    override fun onStart() {
        val result = runCatching {
            when (suite) {
                "commands" -> runCommands(false)
                "owner" -> runCommands(true)
                else -> runSample()
            }
        }
        val message = result.getOrElse { it.stackTraceToString() }
        finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply { putString("stream", message) })
    }

    private fun runCommands(verifyOwner: Boolean): String {
        fun config(name: String) = targetContext.assets.open("config/test_$name.json")
            .bufferedReader().use { it.readText() }
        val dir = File(targetContext.filesDir, "TEST_DATA_speech")
        check(OfflineSpeechRecognizer.initialize(targetContext))
        var passed = 0
        try {
            ArgonCore(":memory:", ByteArray(32) { it.toByte() }, config("card_bins"),
                config("notification_rules"), config("engine_limits")).use { core ->
                val now = 1_730_000_000L
                val card = core.addUserCard("4187 8000 0000 4911", 100_000_000, true, now)
                val dad = core.addContactWithAliases("Папа", "8600 4900 0000 0000", "dad", listOf("папа"), now)
                val mom = core.addContactWithAliases("Мама", "4242 4242 4242 4242", "mom", listOf("мама"), now)
                if (verifyOwner) {
                    repeat(5) { i ->
                        val pcm = readWave(File(dir, "enroll$i.wav"))
                        try {
                            val sample = SpeakerEmbedder.requireNeuralSample(pcm, targetContext)
                            core.speakerEnrollAddSample(sample.embedding, sample.modelId, now)
                        } finally {
                            pcm.fill(0f)
                        }
                    }
                    core.speakerEnrollFinish(now)
                    check(core.speakerProfileInfo() != null)
                    sendStatus(1, Bundle().apply { putString("stream", "ENROLLMENT_OK\n") })
                }
                repeat(20) { i ->
                    val pcm = readWave(File(dir, "$i.wav"))
                    val transcript = try {
                        OfflineSpeechRecognizer.transcribeCommand(targetContext, core, pcm, verifyOwner)
                    } finally {
                        pcm.fill(0f)
                    }
                    val text = (transcript as? SttRecognitionResult.Success)?.text.orEmpty()
                    val proposal = if (text.isBlank()) null else core.proposeCommandRu(card.id, text, TxOrigin.VOICE, now + i)
                    val tx = (proposal as? CommandProposal.PaymentProposed)?.pendingTx
                    val expected = if (i < 10) dad.id else mom.id
                    val correct = tx?.recipientContactId == expected && tx.amountTiyin == (i % 10 + 1) * 1_000_000L
                    if (correct) passed++
                    sendStatus(1, Bundle().apply {
                        putString("stream", "TEST_DATA clip=$i correct=$correct transcript=$text\n")
                    })
                    check(tx == null || correct) { "Incorrect pending transfer for clip $i" }
                }
                check(core.getTotalBalanceTiyin() == 100_000_000L)
                if (verifyOwner) {
                    core.speakerDeleteProfile()
                    check(core.speakerProfileInfo() == null)
                }
            }
        } finally {
            SpeakerEmbedder.closeNeuralExtractor()
            OfflineSpeechRecognizer.release()
        }
        check(passed >= 17) { "Only $passed/20 correct proposals" }
        return "COMMANDS_OK passed=$passed/20"
    }

    private fun readWave(file: File): FloatArray {
        val wave = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        check(wave.getShort(22).toInt() == 1 && wave.getInt(24) == 16000 && wave.getShort(34).toInt() == 16)
        wave.position(12)
        while (wave.int != 0x61746164) {
            val size = wave.int
            wave.position(wave.position() + size + size % 2)
        }
        return FloatArray(wave.int / 2) { wave.short / 32768f }
    }

    private fun runSample(): String {
        val models = File(targetContext.filesDir, "models")
        val entry = checkNotNull(LocalModelManager.findCatalogEntryById(targetContext, "gigaam-v3-russian-ctc-int8"))
        val archive = File(models, checkNotNull(entry.filename))
        check(LocalModelManager.computeSha256Hex(archive).equals(entry.sha256, true))
        val dir = File(models, entry.id)
        check(LocalModelManager.extractTarBz2ArchiveSafely(archive, dir))
        val pcm = readWave(File(dir, "test_wavs/example.wav"))
        try {
            val sample = SpeakerEmbedder.requireNeuralSample(pcm, targetContext)
            check(sample.modelId == "wespeaker-en-voxceleb-campplus-lm")
            check(abs(sample.embedding.sumOf { it.toDouble() * it } - 1.0) < 0.001)
            val transcript = OfflineSpeechRecognizer.transcribeInMemory(pcm, context = targetContext)
            check(transcript is SttRecognitionResult.Success && transcript.modelId == entry.id)
            check(transcript.text.any { it in 'а'..'я' || it in 'А'..'Я' })
            return "SPEECH_OK dim=${sample.embedding.size} chars=${transcript.text.length} decodeMs=${transcript.latencyMs}"
        } finally {
            pcm.fill(0f)
            SpeakerEmbedder.closeNeuralExtractor()
            OfflineSpeechRecognizer.release()
        }
    }
}
