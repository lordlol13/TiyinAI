package uz.tingeai.argon.ui.web

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.util.Log
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import uniffi.argon_core.ArgonCoreInterface
import uniffi.argon_core.AuthProof
import uniffi.argon_core.Card
import uniffi.argon_core.CardNetwork
import uniffi.argon_core.CommandProposal
import uniffi.argon_core.ConfirmTransferOutcome
import uniffi.argon_core.ContactCandidate
import uniffi.argon_core.ContactRecord
import uniffi.argon_core.CoreException
import uniffi.argon_core.HandoffInstruction
import uniffi.argon_core.LlmStatus
import uniffi.argon_core.PaymentRailKind
import uniffi.argon_core.PendingTransaction
import uniffi.argon_core.RailMode
import uniffi.argon_core.RecurringBill
import uniffi.argon_core.TransactionReceipt
import uniffi.argon_core.TransactionRecord
import uniffi.argon_core.TxOrigin
import uniffi.argon_core.WalletSnapshot
import uz.tingeai.argon.EngineHolder
import uz.tingeai.argon.llm.LocalModelManager
import uz.tingeai.argon.llm.ModelCatalogEntry
import uz.tingeai.argon.llm.ModelInstallCoordinator
import uz.tingeai.argon.notifications.ArgonNotificationListenerService
import uz.tingeai.argon.notifications.NotificationCaptureStore
import uz.tingeai.argon.notifications.OemBackgroundHelper
import uz.tingeai.argon.payments.PaymentHandoffLauncher
import uz.tingeai.argon.R
import uz.tingeai.argon.security.ConfirmationSigner
import uz.tingeai.argon.security.UserAuthPrompt
import uz.tingeai.argon.util.Money
import uz.tingeai.argon.vision.BillOcrEngine
import uz.tingeai.argon.vision.BillScanOutcome
import uz.tingeai.argon.voice.AudioCapture
import uz.tingeai.argon.voice.OfflineSpeechRecognizer
import uz.tingeai.argon.voice.SpeakerEmbedder
import uz.tingeai.argon.voice.SttRecognitionResult
import uniffi.argon_core.ChatItem
import uniffi.argon_core.IngestOutcome
import uniffi.argon_core.SpeakerDecision

private val TASHKENT_ZONE: ZoneId = ZoneId.of("Asia/Tashkent")
private val SHORT_DAY_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("dd.MM", Locale.US)

internal object TiyinWebAssets {
    /** HTTP status the bridge answers with while the app lock covers the UI. */
    const val HTTP_LOCKED: Int = 423

    /**
     * Returns [HTTP_LOCKED] when a bridge request must be refused because the app is locked, or
     * `null` when it may be dispatched. No endpoint is reachable while locked: unlocking happens in
     * the native PIN screen, never through the WebView.
     */
    fun lockGateStatus(locked: Boolean): Int? =
        if (locked) HTTP_LOCKED else null

    /**
     * Source text for a transfer typed on the transfer screen. Rust cross-checks that the amount
     * appears in the source text (`verify_amount_in_text`), so it must be included; the user's note
     * is kept for context. Mirrors the desktop demo server.
     */
    fun manualTransferSourceText(amountTiyin: Long, note: String): String {
        val whole = amountTiyin / 100
        val frac = amountTiyin % 100
        val amount = if (frac == 0L) "$whole" else "$whole.${frac.toString().padStart(2, '0')}"
        val trimmed = note.trim()
        return if (trimmed.isEmpty()) "Перевод $amount сум" else "Перевод $amount сум ($trimmed)"
    }

    /** What to do with a pending transfer returned for a (possibly retried) submission attempt. */
    enum class RetriedTransferAction { CONFIRM, REPORT_EXECUTED, REPORT_HANDOFF, IN_PROGRESS, CLOSED }

    fun retriedTransferAction(status: String): RetriedTransferAction = when (status) {
        "AWAITING_CONFIRMATION" -> RetriedTransferAction.CONFIRM
        "EXECUTED" -> RetriedTransferAction.REPORT_EXECUTED
        "PENDING_HANDOFF" -> RetriedTransferAction.REPORT_HANDOFF
        "IN_FLIGHT" -> RetriedTransferAction.IN_PROGRESS
        else -> RetriedTransferAction.CLOSED
    }

    /**
     * Resolves a URL path under `assets/web/` and rejects traversal, backslashes,
     * encoded dot segments, and control characters.
     */
    fun resolveWebAssetPath(rawPath: String?): String? {
        val cleaned = (rawPath ?: "").substringBefore('?').substringBefore('#')
        val lower = cleaned.lowercase(Locale.ROOT)
        if (
            cleaned.indexOf('\u0000') >= 0 ||
            cleaned.contains('\\') ||
            lower.contains("%2e") ||
            lower.contains("%2f") ||
            lower.contains("%5c")
        ) {
            return null
        }
        for (ch in cleaned) {
            if (ch.code < 0x20) return null
        }

        val trimmed = cleaned.trimStart('/')
        if (trimmed.isEmpty()) {
            return "index.html"
        }

        val segments = trimmed.split('/')
        for (segment in segments) {
            if (segment.isEmpty() || segment == "." || segment == "..") {
                return null
            }
        }
        return segments.joinToString("/")
    }

    fun mimeTypeForAssetPath(path: String): String {
        val ext = path.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when (ext) {
            "html" -> "text/html"
            "js", "mjs" -> "application/javascript"
            "css" -> "text/css"
            "json" -> "application/json"
            "svg" -> "image/svg+xml"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "woff2" -> "font/woff2"
            "woff" -> "font/woff"
            "ico" -> "image/x-icon"
            else -> "application/octet-stream"
        }
    }

    fun cardNetworkToWire(network: CardNetwork): String =
        when (network) {
            CardNetwork.UZCARD -> "Uzcard"
            CardNetwork.HUMO -> "Humo"
            CardNetwork.VISA -> "Visa"
            CardNetwork.MASTERCARD -> "Mastercard"
            CardNetwork.UNKNOWN -> "Unknown"
        }

    fun maskApiKey(rawKey: String?): String {
        val trimmed = rawKey?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        if (trimmed.length <= 8) return "•".repeat(trimmed.length)
        return "${trimmed.take(4)}•••${trimmed.takeLast(4)}"
    }

    fun validateCloudBaseUrl(rawUrl: String?): String {
        val clean = rawUrl?.trim()?.trimEnd('/').orEmpty()
        if (clean.isEmpty()) return "https://coarena.ai/api/v1"
        if (!clean.startsWith("https://")) {
            throw IllegalArgumentException("Cloud Base URL должен начинаться с https://")
        }
        val parsed = URL(clean)
        if (parsed.host.isNullOrBlank()) {
            throw IllegalArgumentException("Некорректный Cloud Base URL")
        }
        return clean
    }

    fun buildOfflineChatReply(
        rawCommand: String,
        totalBalanceUzsFormatted: String,
        cardSummaries: List<String>,
        contactNames: List<String>,
        recentTxSummaries: List<String>,
        billSummaries: List<String>,
        llmLoadedModelId: String?,
    ): String {
        val lower = rawCommand.trim().lowercase(Locale.ROOT)
        val normalized = lower.replace('ё', 'е')
        val words = normalized.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        val wordPhrase = words.joinToString(" ")

        val greetingTokens = setOf("привет", "здравствуй", "здравствуйте", "салом", "salom", "assalom", "hi", "hello", "hey")
        val isGreeting =
            words.any { it in greetingTokens } ||
                wordPhrase.startsWith("доброе утро") ||
                wordPhrase.startsWith("добрый день") ||
                wordPhrase.startsWith("добрый вечер")
        if (isGreeting) {
            return buildString {
                append("Привет! Я Тийин — твой приватный финансовый помощник. ")
                append("Сейчас у тебя ")
                append(cardSummaries.size)
                append(" карт на общую сумму ")
                append(totalBalanceUzsFormatted)
                append(".\n\nПопробуй, например:\n")
                append("• «Скинь 50 000 сум папе»\n")
                append("• «Сколько я потратил за месяц?»\n")
                append("• «Напомни платить за интернет 15 числа»")
            }
        }

        if (listOf("баланс", "сколько денег", "сколько на карт", "мои карты", "какие карты", "остаток", "balans")
                .any { normalized.contains(it) }
        ) {
            val cardsLine = if (cardSummaries.isEmpty()) {
                "Карт пока нет — добавьте первую на главном экране."
            } else {
                cardSummaries.joinToString("\n• ", prefix = "• ")
            }
            return "Общий баланс: $totalBalanceUzsFormatted\n\nКарты:\n$cardsLine"
        }

        if (listOf("контакт", "кому перевести", "получател", "кому можно").any { normalized.contains(it) }) {
            return if (contactNames.isEmpty()) {
                "Список получателей пока пуст. Нажмите «Перевести» на главном экране, чтобы добавить контакт."
            } else {
                "Сохранённые получатели: ${contactNames.joinToString(", ")}.\nНапример: «Скинь 50 000 сум ${contactNames.first()}»."
            }
        }

        if (listOf("истор", "последн", "операц", "покупк", "что тратил").any { normalized.contains(it) }) {
            return if (recentTxSummaries.isEmpty()) {
                "Операций пока нет."
            } else {
                "Последние операции:\n• ${recentTxSummaries.take(5).joinToString("\n• ")}"
            }
        }

        if (listOf("счет", "напоминан", "подписк", "коммунал", "регулярн").any { normalized.contains(it) }) {
            return if (billSummaries.isEmpty()) {
                "Регулярных счетов пока нет. Напиши, например: «Напомни платить за интернет 150000 сум 15 числа»."
            } else {
                "Запланированные счета:\n• ${billSummaries.joinToString("\n• ")}"
            }
        }

        if (listOf("что ты умеешь", "помощ", "help", "команд", "как пользоват", "возможност")
                .any { normalized.contains(it) }
        ) {
            return "Я работаю локально в ArgonCore и сразу понимаю команды:\n" +
                "• Переводы: «Скинь 50 000 сум папе»\n" +
                "• Аналитика: «Сколько я потратил за месяц?»\n" +
                "• Напоминания: «Напомни про интернет 15 числа»\n" +
                "• Голос: зажми золотую монету 1 тийин внизу экрана.\n" +
                "Для свободного генеративного чата можно скачать Qwen3.5 или указать API-ключ в Параметрах."
        }

        if (listOf("спасибо", "рахмат", "rahmat", "thanks", "пока", "до свидан").any { normalized.contains(it) }) {
            return "Всегда рад помочь! Если понадобится перевод или отчёт по расходам — просто напиши или зажми монету тийин."
        }

        val engineNote = if (!llmLoadedModelId.isNullOrBlank()) {
            "Локальная модель ($llmLoadedModelId) настроена на безопасные финансовые команды (переводы, аналитика, счета)."
        } else {
            "Офлайн-режим сейчас поддерживает финансовые команды (переводы, баланс, аналитика, напоминания)."
        }
        return "$engineNote\n" +
            "Попробуй: «Скинь 50 000 сум папе», «Какой у меня баланс?» или «Сколько я потратил за месяц?».\n" +
            "Для свободного общения на любые темы добавь API-ключ в Параметры → Облачный ИИ."
    }
}

/**
 * Native `@JavascriptInterface` bridge routing `/api/...` requests from the
 * Vite/React UI directly to [ArgonCore] and [ConfirmationSigner]/[BiometricPrompt].
 */
internal class TiyinWebBridge(
    private val core: ArgonCoreInterface,
    private val activity: FragmentActivity,
    private val webView: WebView,
    private val scope: CoroutineScope,
    private val onUiReadyCallback: (() -> Unit)? = null,
    private val onUiErrorCallback: ((String) -> Unit)? = null,
    private val onRequestPinSetup: (() -> Unit)? = null,
    private val onLaunchNativeScanner: ((mode: String, sourceCardId: String, callback: (NativeScannerOutput) -> Unit) -> Unit)? = null,
) {
    private var eventsJob: Job? = null

    /** Mirrors the app lock; while true every request is refused with HTTP 423. */
    @Volatile
    private var locked: Boolean = false

    fun setLocked(value: Boolean) {
        locked = value
    }

    private val cloudPrefs by lazy {
        activity.applicationContext.getSharedPreferences("argon_ai_cloud_prefs", Context.MODE_PRIVATE)
    }

    private val routeCtx by lazy {
        BridgeContext(
            core = core,
            activity = activity,
            scope = scope,
            cloudPrefs = cloudPrefs,
            emitAiStatusEvent = ::emitAiStatusEvent,
            emitVoiceEvent = ::emitVoiceEvent,
            onRequestPinSetup = onRequestPinSetup,
            onLaunchNativeScanner = onLaunchNativeScanner,
            emitAwaitingAuthEvent = ::emitAwaitingAuthEvent,
        )
    }

    private val aiRoutes by lazy { AiRoutes(routeCtx) }
    private val voiceRoutes by lazy { VoiceRoutes(routeCtx) }
    private val routeTable: Map<String, BridgeRouteHandler> by lazy {
        buildMap {
            putAll(WalletRoutes(routeCtx).routes())
            putAll(TransferRoutes(routeCtx).routes())
            putAll(aiRoutes.routes())
            putAll(voiceRoutes.routes())
            putAll(SystemRoutes(routeCtx).routes())
            putAll(ScannerRoutes(routeCtx).routes())
        }
    }

    init {
        scope.launch(Dispatchers.IO) {
            ModelInstallCoordinator.initializeAllInstalledSubsystems(activity, core)
        }
        eventsJob = scope.launch {
            launch {
                ModelInstallCoordinator.events.collect {
                    withContext(Dispatchers.IO) {
                        emitAiStatusEvent()
                    }
                }
            }
            launch {
                EngineHolder.vaultEvents.collect { ts ->
                    emitVaultUpdatedEvent(ts, null)
                }
            }
            launch {
                EngineHolder.reconcileEvents.collect { ev ->
                    emitVaultUpdatedEvent(System.currentTimeMillis(), "${ev.bank}: ${Money.formatWithSpaces(ev.amountUzs)} сум")
                }
            }
        }
    }

    @JavascriptInterface
    fun request(reqId: String, method: String, path: String, bodyJson: String) {
        TiyinWebAssets.lockGateStatus(locked)?.let { status ->
            deliverResponse(reqId, status, errorJson("Приложение заблокировано. Введите PIN-код."))
            return
        }
        scope.launch(BridgeRequestIdElement(reqId)) {
            // Re-check: the lock may have engaged between the JS call and this coroutine.
            val (status, responseJson) = TiyinWebAssets.lockGateStatus(locked)
                ?.let { it to errorJson("Приложение заблокировано. Введите PIN-код.") }
                ?: dispatchSafely(method, path, bodyJson)
            deliverResponse(reqId, status, responseJson)
        }
    }

    @JavascriptInterface
    fun onUiReady() {
        webView.post {
            onUiReadyCallback?.invoke()
        }
    }

    @JavascriptInterface
    fun reportUiError(message: String) {
        val clean = message.trim().ifEmpty { "Неизвестная ошибка Web UI" }
        Log.e("TiyinWebBridge", "WebUI error: $clean")
        webView.post {
            onUiErrorCallback?.invoke(clean)
        }
    }

    fun emitSharedTextEvent(text: String, channel: String? = null) {
        val payload = JSONObject()
            .put("text", text)
            .put("channel", channel ?: "SMS")
            .toString()
        val js =
            "window.__tiyinSharedText && " +
                "window.__tiyinSharedText(${JSONObject.quote(payload)});"
        webView.post {
            webView.evaluateJavascript(js, null)
        }
    }

    fun release() {
        voiceRoutes.release()
        eventsJob?.cancel()
        eventsJob = null
    }

    private fun deliverResponse(reqId: String, status: Int, bodyJson: String) {
        val js =
            "window.__tiyinNativeResolve && " +
                "window.__tiyinNativeResolve(${JSONObject.quote(reqId)}, $status, ${JSONObject.quote(bodyJson)});"
        webView.post {
            webView.evaluateJavascript(js, null)
        }
    }

    private fun emitAwaitingAuthEvent(reqId: String) {
        val payload = JSONObject()
            .put("type", "awaiting_auth")
            .put("req_id", reqId)
            .toString()
        val js =
            "window.__TIYIN_NATIVE_EVENT__ && " +
                "window.__TIYIN_NATIVE_EVENT__($payload);"
        webView.post {
            webView.evaluateJavascript(js, null)
        }
    }

    private fun emitAiStatusEvent() {
        val statusJson = aiRoutes.buildAiStatusJson().toString()
        val js =
            "window.__tiyinNativeAiEvent && " +
                "window.__tiyinNativeAiEvent(${JSONObject.quote(statusJson)});"
        webView.post {
            webView.evaluateJavascript(js, null)
        }
    }

    private fun emitVaultUpdatedEvent(tsMs: Long, banner: String?) {
        val payload = JSONObject()
            .put("ts", tsMs)
            .put("banner", banner ?: JSONObject.NULL)
            .toString()
        val js =
            "window.__tiyinVaultUpdated && " +
                "window.__tiyinVaultUpdated(${JSONObject.quote(payload)});"
        webView.post {
            webView.evaluateJavascript(js, null)
        }
    }

    private fun emitVoiceEvent(eventType: String, text: String) {
        val js =
            "window.__tiyinNativeVoiceEvent && " +
                "window.__tiyinNativeVoiceEvent(${JSONObject.quote(eventType)}, ${JSONObject.quote(text)});"
        webView.post {
            webView.evaluateJavascript(js, null)
        }
    }

    internal suspend fun dispatchSafely(
        method: String,
        rawPath: String,
        bodyJson: String,
    ): Pair<Int, String> {
        val upperMethod = method.trim().uppercase(Locale.ROOT)
        val path = rawPath.substringBefore('?').trim()
        return try {
            routeRequest(upperMethod, path, bodyJson)
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpMethodException) {
            405 to errorJson(e.message ?: "Method not allowed")
        } catch (e: HttpNotFoundException) {
            404 to errorJson(e.message ?: "Unknown endpoint: $path")
        } catch (e: CoreException) {
            400 to errorJson(formatCoreException(e))
        } catch (e: Exception) {
            400 to errorJson(e.message?.takeIf { it.isNotBlank() } ?: "Ошибка обработки запроса")
        }
    }

    private suspend fun routeRequest(
        method: String,
        path: String,
        bodyJson: String,
    ): Pair<Int, String> {
        val handler = routeTable[path] ?: throw HttpNotFoundException("Unknown endpoint: $path")
        val body = parseBodyObject(bodyJson)
        val nowSec = System.currentTimeMillis() / 1000L
        return handler(method, path, body, nowSec)
    }

    private fun parseBodyObject(bodyJson: String): JSONObject {
        val trimmed = bodyJson.trim()
        if (trimmed.isEmpty()) return JSONObject()
        return JSONObject(trimmed)
    }

    private fun formatCoreException(e: CoreException): String {
        if (e is CoreException.BiometricRequired) {
            return activity.getString(R.string.biometric_required)
        }
        val msg = e.message?.trim().orEmpty()
        return if (msg.isNotEmpty()) msg else e.javaClass.simpleName
    }

    private fun errorJson(message: String): String =
        JSONObject().put("error", message).toString()
}
