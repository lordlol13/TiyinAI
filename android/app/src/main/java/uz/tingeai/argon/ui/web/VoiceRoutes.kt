package uz.tingeai.argon.ui.web

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import uniffi.argon_core.SpeakerDecision
import uz.tingeai.argon.EngineHolder
import uz.tingeai.argon.llm.LocalModelManager
import uz.tingeai.argon.voice.AudioCapture
import uz.tingeai.argon.voice.OfflineSpeechRecognizer
import uz.tingeai.argon.voice.SpeakerEmbedder
import uz.tingeai.argon.voice.SpeakerEmbeddingResult
import uz.tingeai.argon.voice.SttRecognitionResult
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

internal class VoiceRoutes(private val ctx: BridgeContext) : BridgeRouteGroup {

    private val voiceListeningFlag = AtomicBoolean(false)
    private val voiceSessionSeq = AtomicLong(0L)
    @Volatile
    private var voiceCaptureJob: Job? = null
    @Volatile
    private var platformSpeechRecognizer: SpeechRecognizer? = null
    @Volatile
    private var lastVoiceTranscript: String = ""

    override fun routes(): Map<String, BridgeRouteHandler> = mapOf(
        "/api/voice/start" to ::handleVoiceStart,
        "/api/voice/stop" to ::handleVoiceStop,
        "/api/voice/speaker-status" to ::handleSpeakerStatus,
        "/api/voice/speaker-enroll-sample" to ::handleSpeakerEnrollSample,
        "/api/voice/speaker-enroll-finish" to ::handleSpeakerEnrollFinish,
        "/api/voice/speaker-verify" to ::handleSpeakerVerify,
        "/api/voice/speaker-delete" to ::handleSpeakerDelete,
    )

    fun release() {
        stopVoiceCaptureInternal()
    }

    private suspend fun handleVoiceStart(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        body: JSONObject,
        @Suppress("UNUSED_PARAMETER") nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "POST")
        val requestedLocale = body.optString("locale", "ru").trim().lowercase()
        val langTag = if (requestedLocale.startsWith("uz")) "uz-UZ" else "ru-RU"
        return 200 to startNativeVoiceCapture(langTag).toString()
    }

    private suspend fun handleVoiceStop(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        @Suppress("UNUSED_PARAMETER") body: JSONObject,
        @Suppress("UNUSED_PARAMETER") nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "POST")
        val finalText = stopVoiceCaptureInternal()
        return 200 to JSONObject()
            .put("ok", true)
            .put("transcript", finalText)
            .toString()
    }

    private suspend fun handleSpeakerStatus(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        @Suppress("UNUSED_PARAMETER") body: JSONObject,
        @Suppress("UNUSED_PARAMETER") nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "GET")
        val res = withContext(Dispatchers.IO) { buildSpeakerStatusJson() }
        return 200 to res.toString()
    }

    private suspend fun handleSpeakerEnrollSample(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        @Suppress("UNUSED_PARAMETER") body: JSONObject,
        nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "POST")
        val hasAudioPermission = ContextCompat.checkSelfPermission(
            ctx.activity,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasAudioPermission) {
            ctx.activity.runOnUiThread {
                ActivityCompat.requestPermissions(
                    ctx.activity,
                    arrayOf(Manifest.permission.RECORD_AUDIO),
                    4103,
                )
            }
            throw BridgeCodedException("MIC_PERMISSION_REQUIRED", "Разрешите доступ к микрофону и повторите запись образца")
        }
        val emb = captureSpeakerEmbeddingInMemory(durationSec = 3)
        val res = withContext(Dispatchers.IO) {
            val st = ctx.core.speakerEnrollAddSample(emb.embedding, emb.modelId, nowSec)
            JSONObject()
                .put("ok", true)
                .put("samples_collected", st.samplesCollected.toInt())
                .put("samples_required", st.samplesRequired.toInt())
                .put("model_id", emb.modelId)
                .put("is_neural_onnx", emb.isNeuralOnnx)
                .put("speaker", buildSpeakerStatusJson())
        }
        return 200 to res.toString()
    }

    private suspend fun handleSpeakerEnrollFinish(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        @Suppress("UNUSED_PARAMETER") body: JSONObject,
        nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "POST")
        val res = withContext(Dispatchers.IO) {
            val profile = ctx.core.speakerEnrollFinish(nowSec)
            JSONObject()
                .put("ok", true)
                .put("profile", BridgeJson.speakerProfileToJson(profile))
                .put("speaker", buildSpeakerStatusJson())
        }
        return 200 to res.toString()
    }

    private suspend fun handleSpeakerVerify(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        @Suppress("UNUSED_PARAMETER") body: JSONObject,
        @Suppress("UNUSED_PARAMETER") nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "POST")
        val hasAudioPermission = ContextCompat.checkSelfPermission(
            ctx.activity,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasAudioPermission) {
            ctx.activity.runOnUiThread {
                ActivityCompat.requestPermissions(
                    ctx.activity,
                    arrayOf(Manifest.permission.RECORD_AUDIO),
                    4104,
                )
            }
            throw BridgeCodedException("MIC_PERMISSION_REQUIRED", "Разрешите доступ к микрофону и повторите проверку голоса")
        }
        val emb = captureSpeakerEmbeddingInMemory(durationSec = 3)
        val res = withContext(Dispatchers.IO) {
            val decision = ctx.core.speakerVerify(emb.embedding, emb.modelId)
            val (status, score) = when (decision) {
                is SpeakerDecision.Owner -> "OWNER" to decision.score.toDouble()
                is SpeakerDecision.NotOwner -> "NOT_OWNER" to decision.score.toDouble()
                is SpeakerDecision.NoProfile -> "NO_PROFILE" to 0.0
                is SpeakerDecision.ModelMismatch -> "MODEL_MISMATCH" to 0.0
            }
            JSONObject()
                .put("ok", status == "OWNER")
                .put("decision", status)
                .put("score", score)
                .put("model_id", emb.modelId)
                .put("is_neural_onnx", emb.isNeuralOnnx)
        }
        return 200 to res.toString()
    }

    private suspend fun handleSpeakerDelete(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        @Suppress("UNUSED_PARAMETER") body: JSONObject,
        @Suppress("UNUSED_PARAMETER") nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "POST")
        val res = withContext(Dispatchers.IO) {
            ctx.core.speakerDeleteProfile()
            JSONObject().put("ok", true).put("speaker", buildSpeakerStatusJson())
        }
        return 200 to res.toString()
    }

    private fun buildSpeakerStatusJson(): JSONObject {
        val profile = runCatching { ctx.core.speakerProfileInfo() }.getOrNull()
        val neuralInstalled = LocalModelManager.resolveLocalArtifactByKind(ctx.activity, "SPEAKER_EMBEDDING") != null
        val neuralReady = SpeakerEmbedder.isNeuralOnnxReady()
        return JSONObject()
            .put("enrolled", profile != null)
            .put("neural_installed", neuralInstalled)
            .put("neural_ready", neuralReady)
            .put("onnx_installed", neuralInstalled)
            .put("onnx_ready", neuralReady)
            .put("samples_required", 5)
            .put("active_model_id", if (neuralReady) SpeakerEmbedder.activeModelId() else SpeakerEmbedder.DEFAULT_MODEL_ID)
            .put("profile", profile?.let(BridgeJson::speakerProfileToJson) ?: JSONObject.NULL)
    }

    private suspend fun captureSpeakerEmbeddingInMemory(durationSec: Int = 3): SpeakerEmbeddingResult =
        withContext(Dispatchers.IO) {
            SpeakerEmbedder.initializeNeuralExtractor(ctx.activity)
            var capturedEmbedding: SpeakerEmbeddingResult? = null
            var captureError: IllegalStateException? = null
            AudioCapture.withContext(ctx.activity, maxDurationSeconds = durationSec).capturePushToTalkInMemory(
                shouldContinueRecording = { true },
                onAudioReady = { pcm ->
                    try {
                        capturedEmbedding = SpeakerEmbedder.requireNeuralSample(pcm, ctx.activity)
                    } catch (e: IllegalStateException) {
                        captureError = e
                    } finally {
                        java.util.Arrays.fill(pcm, 0f)
                    }
                },
            )
            captureError?.let { e ->
                throw BridgeCodedException(
                    "SPEAKER_MODEL_UNAVAILABLE",
                    e.message ?: "Нейросетевая модель проверки голоса не готова",
                )
            }
            capturedEmbedding ?: throw BridgeCodedException(
                "SPEAKER_CAPTURE_EMPTY",
                "Не удалось записать образец голоса — повторите попытку",
            )
        }

    private fun startNativeVoiceCapture(langTag: String = "ru-RU"): JSONObject {
        val hasAudioPermission = ContextCompat.checkSelfPermission(
            ctx.activity,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasAudioPermission) {
            ctx.activity.runOnUiThread {
                ActivityCompat.requestPermissions(
                    ctx.activity,
                    arrayOf(Manifest.permission.RECORD_AUDIO),
                    4102,
                )
            }
            return JSONObject()
                .put("ok", false)
                .put("mode", "permission_requested")
                .put("error_code", "MIC_PERMISSION_REQUIRED")
                .put("error", if (langTag.startsWith("uz")) "Mikrofonga ruxsat bering va qayta urinib koʻring" else "Разрешите доступ к микрофону и повторите")
        }

        stopVoiceCaptureInternal()
        val sessionId = voiceSessionSeq.incrementAndGet()
        lastVoiceTranscript = ""
        voiceListeningFlag.set(true)

        val verifyOwner = EngineHolder.enforceSpeaker &&
            runCatching { ctx.core.speakerProfileInfo() != null }.getOrDefault(false)

        // GigaAM offline STT is Russian-only; for Uzbek prefer Android SpeechRecognizer with uz-UZ
        val hasOfflineStt = !langTag.startsWith("uz") && (
            OfflineSpeechRecognizer.isReady() ||
                LocalModelManager.resolveExtractedSttModelDir(ctx.activity) != null
            )
        if (hasOfflineStt) {
            voiceCaptureJob = ctx.scope.launch(Dispatchers.IO) {
                try {
                    AudioCapture.withContext(ctx.activity, maxDurationSeconds = 8).capturePushToTalkInMemory(
                        shouldContinueRecording = { voiceListeningFlag.get() && voiceSessionSeq.get() == sessionId },
                        onAudioReady = { pcm ->
                            try {
                                if (voiceSessionSeq.get() != sessionId) return@capturePushToTalkInMemory
                                when (val res = OfflineSpeechRecognizer.transcribeCommand(ctx.activity, ctx.core, pcm, verifyOwner = verifyOwner)) {
                                    is SttRecognitionResult.Success -> {
                                        lastVoiceTranscript = res.text
                                        ctx.emitVoiceEvent("final", res.text)
                                    }
                                    SttRecognitionResult.Empty -> {
                                        ctx.emitVoiceEvent("error", "Речь не распознана")
                                    }
                                    is SttRecognitionResult.Unavailable -> {
                                        ctx.emitVoiceEvent("error", res.reason)
                                    }
                                }
                            } finally {
                                java.util.Arrays.fill(pcm, 0f)
                            }
                        },
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (voiceSessionSeq.get() == sessionId) {
                        ctx.emitVoiceEvent("error", e.message ?: "Ошибка записи микрофона")
                    }
                }
            }
            return JSONObject().put("ok", true).put("mode", "sherpa_offline")
        }

        if (verifyOwner) {
            voiceListeningFlag.set(false)
            val msg = "Для проверки владельца голоса требуется офлайн-модель распознавания речи"
            ctx.emitVoiceEvent("error", msg)
            return JSONObject()
                .put("ok", false)
                .put("mode", "speaker_verification_required")
                .put("error_code", "SPEAKER_VERIFICATION_REQUIRED")
                .put("error", msg)
        }

        if (!SpeechRecognizer.isRecognitionAvailable(ctx.activity)) {
            voiceListeningFlag.set(false)
            ctx.emitVoiceEvent("error", "Распознавание речи недоступно на устройстве")
            return JSONObject()
                .put("ok", false)
                .put("mode", "unavailable")
                .put("error", "Распознавание речи недоступно на устройстве")
        }

        ctx.activity.runOnUiThread {
            if (voiceSessionSeq.get() != sessionId) return@runOnUiThread
            platformSpeechRecognizer?.let { prev ->
                runCatching { prev.stopListening() }
                runCatching { prev.destroy() }
                platformSpeechRecognizer = null
            }
            val recognizer = SpeechRecognizer.createSpeechRecognizer(ctx.activity)
            platformSpeechRecognizer = recognizer
            recognizer.setRecognitionListener(
                object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {}
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onError(error: Int) {
                        if (platformSpeechRecognizer === recognizer) {
                            platformSpeechRecognizer = null
                        }
                        runCatching { recognizer.destroy() }
                        if (voiceSessionSeq.get() != sessionId) return
                        val wasListening = voiceListeningFlag.getAndSet(false)
                        if (wasListening) {
                            ctx.emitVoiceEvent("error", "Не удалось распознать речь ($error)")
                        }
                    }

                    override fun onResults(results: Bundle?) {
                        if (platformSpeechRecognizer === recognizer) {
                            platformSpeechRecognizer = null
                        }
                        runCatching { recognizer.destroy() }
                        if (voiceSessionSeq.get() != sessionId) return
                        voiceListeningFlag.set(false)
                        val best = results
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            ?.trim()
                            .orEmpty()
                        if (best.isNotEmpty()) {
                            lastVoiceTranscript = best
                            ctx.emitVoiceEvent("final", best)
                        } else {
                            ctx.emitVoiceEvent("error", "Речь не распознана")
                        }
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        if (voiceSessionSeq.get() != sessionId) return
                        val partial = partialResults
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            ?.trim()
                            .orEmpty()
                        if (partial.isNotEmpty()) {
                            lastVoiceTranscript = partial
                            ctx.emitVoiceEvent("partial", partial)
                        }
                    }

                    override fun onEvent(eventType: Int, params: Bundle?) {}
                },
            )
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
                )
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, langTag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, langTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            recognizer.startListening(intent)
        }
        return JSONObject().put("ok", true).put("mode", "android_speech_recognizer")
    }

    private fun stopVoiceCaptureInternal(): String {
        voiceSessionSeq.incrementAndGet()
        voiceListeningFlag.set(false)
        voiceCaptureJob?.cancel()
        voiceCaptureJob = null
        ctx.activity.runOnUiThread {
            val recognizer = platformSpeechRecognizer
            platformSpeechRecognizer = null
            if (recognizer != null) {
                runCatching { recognizer.stopListening() }
                runCatching { recognizer.destroy() }
            }
        }
        return lastVoiceTranscript
    }
}
