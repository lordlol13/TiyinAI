package uz.tingeai.argon.ui.screens

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.argon_core.ArgonCore
import uz.tingeai.argon.EngineHolder
import uz.tingeai.argon.R
import uz.tingeai.argon.llm.LocalModelManager
import uz.tingeai.argon.voice.AudioCapture
import uz.tingeai.argon.voice.OfflineSpeechRecognizer
import uz.tingeai.argon.voice.SttRecognitionResult

@Composable
internal fun SpeechInputDialog(
    core: ArgonCore,
    onDismiss: () -> Unit,
    onText: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val deliver by rememberUpdatedState(onText)
    var ready by remember { mutableStateOf(OfflineSpeechRecognizer.isReady()) }
    var busy by remember { mutableStateOf(true) }
    var recording by remember { mutableStateOf(false) }
    var verifyOwner by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    fun load(download: Boolean) {
        busy = true
        error = null
        scope.launch {
            try {
                verifyOwner = withContext(Dispatchers.IO) {
                    EngineHolder.enforceSpeaker && core.speakerProfileInfo() != null
                }
                ready = withContext(Dispatchers.IO) {
                    if (download) {
                        val entry = LocalModelManager.findCatalogEntryById(context, "gigaam-v3-russian-ctc-int8")
                            ?: error(context.getString(R.string.stt_failed))
                        LocalModelManager.downloadAndVerifyModel(context, core, entry) {}.getOrThrow()
                    }
                    OfflineSpeechRecognizer.initialize(context)
                }
                if (download && !ready) error = context.getString(R.string.stt_failed)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = context.getString(R.string.stt_failed)
            } finally {
                busy = false
            }
        }
    }
    LaunchedEffect(Unit) { load(false) }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) {
            error = context.getString(R.string.stt_permission)
            return@rememberLauncherForActivityResult
        }
        recording = true
        error = null
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    var transcript: SttRecognitionResult = SttRecognitionResult.Empty
                    AudioCapture().capturePushToTalkInMemory(
                        shouldContinueRecording = { isActive },
                        onAudioReady = { pcm ->
                            if (isActive) {
                                transcript = OfflineSpeechRecognizer.transcribeCommand(context, core, pcm, verifyOwner)
                            }
                        }
                    )
                    transcript
                }
                when (result) {
                    is SttRecognitionResult.Success -> deliver(result.text)
                    is SttRecognitionResult.Unavailable -> error = result.reason
                    SttRecognitionResult.Empty -> error = context.getString(R.string.stt_retry)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = context.getString(R.string.stt_retry)
            } finally {
                recording = false
            }
        }
    }
    val system = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val heard = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
        if (result.resultCode == Activity.RESULT_OK && !heard.isNullOrEmpty()) deliver(heard)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.assistant_voice_btn)) },
        text = {
            Column {
                Text(stringResource(when {
                    recording -> R.string.stt_listening
                    busy -> R.string.stt_loading
                    verifyOwner -> R.string.stt_owner_notice
                    else -> R.string.stt_notice
                }))
                error?.let { Text(it) }
                if (!recording && !busy && !verifyOwner) {
                    TextButton(onClick = {
                        try {
                            system.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
                                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                            })
                        } catch (_: ActivityNotFoundException) {
                            error = context.getString(R.string.voice_unavailable)
                        }
                    }) { Text(stringResource(R.string.stt_system)) }
                }
            }
        },
        confirmButton = {
            Button(enabled = !busy && !recording, onClick = {
                if (ready) permission.launch(Manifest.permission.RECORD_AUDIO) else load(true)
            }) { Text(stringResource(if (ready) R.string.stt_record else R.string.stt_download)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.btn_cancel)) }
        }
    )
}
