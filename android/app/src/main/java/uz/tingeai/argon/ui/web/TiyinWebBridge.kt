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
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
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
    const val HTTP_LOCKED: Int = 423

    fun lockGateStatus(locked: Boolean): Int? =
        if (locked) HTTP_LOCKED else null

    fun manualTransferSourceText(amountTiyin: Long, note: String): String {
        val whole = amountTiyin / 100
        val frac = amountTiyin % 100
        val amount = if (frac == 0L) "$whole" else "$whole.${frac.toString().padStart(2, '0')}"
        val trimmed = note.trim()
        return if (trimmed.isEmpty()) "Перевод $amount сум" else "Перевод $amount сум ($trimmed)"
    }

    enum class RetriedTransferAction { CONFIRM, REPORT_EXECUTED, REPORT_HANDOFF, IN_PROGRESS, CLOSED }

    fun retriedTransferAction(status: String): RetriedTransferAction = when (status) {
        "AWAITING_CONFIRMATION" -> RetriedTransferAction.CONFIRM
        "EXECUTED" -> RetriedTransferAction.REPORT_EXECUTED
        "PENDING_HANDOFF" -> RetriedTransferAction.REPORT_HANDOFF
        "IN_FLIGHT", "CONFIRMED" -> RetriedTransferAction.IN_PROGRESS
        else -> RetriedTransferAction.CLOSED
    }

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
            CardNetwork.UNION_PAY -> "UnionPay"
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
        val uri = try {
            URI(clean)
        } catch (_: Exception) {
            throw IllegalArgumentException("Некорректный Cloud Base URL")
        }
        if (uri.scheme?.lowercase(Locale.ROOT) != "https") {
            throw IllegalArgumentException("Cloud Base URL должен начинаться с https://")
        }
        if (uri.rawUserInfo != null || uri.userInfo != null) {
            throw IllegalArgumentException("Cloud Base URL не должен содержать учётные данные")
        }
        if (uri.rawQuery != null || uri.rawFragment != null) {
            throw IllegalArgumentException("Cloud Base URL не должен содержать query или fragment")
        }
        val rawHost = uri.host?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val host = rawHost.removePrefix("[").removeSuffix("]").trimEnd('.')
        if (host.isEmpty()) {
            throw IllegalArgumentException("Некорректный Cloud Base URL")
        }
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local") || host.endsWith(".internal")) {
            throw IllegalArgumentException("Локальные и внутренние адреса не разрешены для Cloud Base URL")
        }
        val isLiteralIp = host.contains(':') || host.matches(Regex("""^[0-9.]+$"""))
        if (isLiteralIp) {
            val addr = try {
                InetAddress.getByName(host)
            } catch (_: Exception) {
                throw IllegalArgumentException("Некорректный IP-адрес в Cloud Base URL")
            }
            if (
                addr.isAnyLocalAddress ||
                addr.isLoopbackAddress ||
                addr.isLinkLocalAddress ||
                addr.isSiteLocalAddress ||
                addr.isMulticastAddress
            ) {
                throw IllegalArgumentException("Приватные и локальные IP-адреса не разрешены для Cloud Base URL")
            }
            val bytes = addr.address
            if (bytes.size == 4) {
                val b0 = bytes[0].toInt() and 0xFF
                val b1 = bytes[1].toInt() and 0xFF
                val b2 = bytes[2].toInt() and 0xFF
                val b3 = bytes[3].toInt() and 0xFF
                val isCgnat = b0 == 100 && b1 in 64..127
                val isBroadcast = b0 == 255 && b1 == 255 && b2 == 255 && b3 == 255
                val isBenchmark = b0 == 198 && (b1 == 18 || b1 == 19)
                if (isCgnat || isBroadcast || isBenchmark) {
                    throw IllegalArgumentException("Приватные и локальные IP-адреса не разрешены для Cloud Base URL")
                }
            }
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
        locale: String = "ru",
        monthlySpendFormatted: String = "",
        previousMonthSpendFormatted: String = "",
        mostUsedCardSummary: String = "",
        largestExpenseSummary: String = "",
        categorySpendMap: Map<String, String> = emptyMap(),
    ): String {
        val isUz = locale.lowercase(Locale.ROOT).startsWith("uz")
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
            return if (isUz) {
                "Salom! Men Tiyin — shaxsiy moliyaviy yordamchingiz. Hozir sizda ${cardSummaries.size} ta karta bor, umumiy balans: $totalBalanceUzsFormatted.\n\nSavol bering:\n• «Bu oy qancha sarfladim?»\n• «Mening balansim qancha?»\n• «Qaysi kartadan eng ko'p foydalandim?»\n• «Eng katta xarajat qaysi edi?»"
            } else {
                "Привет! Я Тийин — твой приватный финансовый помощник. Сейчас у тебя ${cardSummaries.size} карт на общую сумму $totalBalanceUzsFormatted.\n\nПопробуй, например:\n• «Сколько я потратил за месяц?»\n• «Какой у меня баланс?»\n• «Какой картой я пользовался чаще всего?»\n• «Какая была самая крупная трата?»"
            }
        }

        // Compare spending with last month
        if (listOf("сравни", "прошлым месяц", "taqqosla", "o'tgan oy", "otgan oy").any { normalized.contains(it) }) {
            return if (monthlySpendFormatted.isNotEmpty() && previousMonthSpendFormatted.isNotEmpty()) {
                if (isUz) {
                    "Xarajatlar taqqoslovi:\n• Shu oy: $monthlySpendFormatted\n• O'tgan oy: $previousMonthSpendFormatted"
                } else {
                    "Сравнение расходов:\n• В этом месяце: $monthlySpendFormatted\n• В прошлом месяце: $previousMonthSpendFormatted"
                }
            } else {
                if (isUz) "Taqqoslash uchun yetarli xarajat tarixi hali yo'q." else "Для сравнения с прошлым месяцем пока недостаточно данных о расходах."
            }
        }

        // Most-used card
        if (listOf("чаще всего", "самая популярная карта", "какой картой", "qaysi karta", "eng ko'p foydalan", "eng kop foydalan").any { normalized.contains(it) }) {
            return if (mostUsedCardSummary.isNotEmpty()) {
                if (isUz) "Eng ko'p foydalanilgan karta: $mostUsedCardSummary" else "Чаще всего вы пользовались картой: $mostUsedCardSummary"
            } else {
                if (isUz) "Kartalar bo'yicha yetarli amallar hali yo'q." else "Пока недостаточно операций, чтобы определить самую используемую карту."
            }
        }

        // Largest expense
        if (listOf("самая крупн", "самый больш", "крупнейш", "максимальн", "eng katta", "eng yirik").any { normalized.contains(it) }) {
            return if (largestExpenseSummary.isNotEmpty()) {
                if (isUz) "Eng katta xarajat: $largestExpenseSummary" else "Самая крупная трата: $largestExpenseSummary"
            } else {
                if (isUz) "Hozircha xarajatlar qayd etilmagan." else "Расходы пока не зафиксированы."
            }
        }

        // Category spend (e.g. groceries)
        if (listOf("продукт", "супермаркет", "еда", "корзинк", "oziq", "ovqat", "bozor", "korzinka").any { normalized.contains(it) }) {
            val groceriesVal = categorySpendMap["GROCERIES"] ?: categorySpendMap["FOOD"] ?: categorySpendMap["Продукты"]
            return if (groceriesVal != null) {
                if (isUz) "Oziq-ovqatga xarajatlar: $groceriesVal" else "Траты на продукты и еду: $groceriesVal"
            } else {
                if (isUz) "Oziq-ovqat toifasida bu oy xarajat yo'q." else "В категории «Продукты» за этот месяц трат пока нет."
            }
        }

        // Monthly total spend
        if (listOf("потратил", "расход", "траты за месяц", "sarfladim", "xarajat", "bu oy").any { normalized.contains(it) } && monthlySpendFormatted.isNotEmpty()) {
            return if (isUz) {
                "Bu oydagi umumiy xarajatlar (o'z kartalar orasidagi o'tkazmalarsiz): $monthlySpendFormatted"
            } else {
                "Расходы за текущий месяц (без переводов между своими картами): $monthlySpendFormatted"
            }
        }

        if (listOf("баланс", "сколько денег", "сколько на карт", "мои карты", "какие карты", "остаток", "balans", "qoldiq")
                .any { normalized.contains(it) }
        ) {
            val cardsLine = if (cardSummaries.isEmpty()) {
                if (isUz) "Hozircha kartalar yo'q — birinchisini bosh ekranda qo'shing." else "Карт пока нет — добавьте первую на главном экране."
            } else {
                cardSummaries.joinToString("\n• ", prefix = "• ")
            }
            return if (isUz) {
                "Umumiy balans (lokal hisob): $totalBalanceUzsFormatted\n\nKartalar:\n$cardsLine"
            } else {
                "Общий баланс (локальный учёт): $totalBalanceUzsFormatted\n\nКарты:\n$cardsLine"
            }
        }

        if (listOf("контакт", "кому перевести", "получател", "кому можно", "qabul qiluv", "kontakt").any { normalized.contains(it) }) {
            return if (contactNames.isEmpty()) {
                if (isUz) "Qabul qiluvchilar ro'yxati bo'sh. Kontakt qo'shish uchun «O'tkazma» bo'limini oching." else "Список получателей пока пуст. Нажмите «Перевести» на главном экране, чтобы добавить контакт."
            } else {
                if (isUz) "Saqlangan qabul qiluvchilar: ${contactNames.joinToString(", ")}." else "Сохранённые получатели: ${contactNames.joinToString(", ")}."
            }
        }

        if (listOf("истор", "последн", "операц", "покупк", "что тратил", "oxirgi", "tarix", "amallar").any { normalized.contains(it) }) {
            return if (recentTxSummaries.isEmpty()) {
                if (isUz) "Amallar hozircha yo'q." else "Операций пока нет."
            } else {
                val hdr = if (isUz) "Oxirgi amallar:\n• " else "Последние операции:\n• "
                "$hdr${recentTxSummaries.take(5).joinToString("\n• ")}"
            }
        }

        if (listOf("счет", "напоминан", "подписк", "коммунал", "регулярн", "predst", "предстоя", "to'lov", "tolov", "yaqinlash", "eslatma").any { normalized.contains(it) }) {
            return if (billSummaries.isEmpty()) {
                if (isUz) "Rejalashtirilgan to'lovlar hozircha yo'q." else "Предстоящих регулярных платежей пока нет."
            } else {
                val hdr = if (isUz) "Yaqinlashayotgan to'lovlar:\n• " else "Запланированные счета:\n• "
                "$hdr${billSummaries.joinToString("\n• ")}"
            }
        }

        if (listOf("что ты умеешь", "помощ", "help", "команд", "как пользоват", "возможност", "yordam", "nima qila").any { normalized.contains(it) }) {
            return if (isUz) {
                "Men lokal ArgonCore ma'lumotlari bilan ishlayman:\n• «Bu oy qancha sarfladim?»\n• «Mening balansim qancha?»\n• «Qaysi kartadan eng ko'p foydalandim?»\n• «Eng katta xarajat qaysi edi?»\n• «Xarajatlarni o'tgan oy bilan taqqosla»\n• «Oxirgi amallarni ko'rsat»"
            } else {
                "Я работаю локально в ArgonCore и сразу отвечаю по вашим реальным записям:\n• «Сколько я потратил за месяц?»\n• «Какой у меня баланс?»\n• «Какой картой я пользовался чаще всего?»\n• «Какая была самая крупная трата?»\n• «Сравни траты с прошлым месяцем»\n• «Покажи последние операции»"
            }
        }

        if (listOf("спасибо", "рахмат", "rahmat", "thanks", "пока", "до свидан").any { normalized.contains(it) }) {
            return if (isUz) "Arzimaydi! Kerak bo'lsa yana yozing." else "Всегда рад помочь! Если понадобится отчёт по расходам — просто напишите."
        }

        val engineNote = if (!llmLoadedModelId.isNullOrBlank()) {
            if (isUz) "Lokal model ($llmLoadedModelId) xavfsiz moliyaviy buyruqlarga sozlangan." else "Локальная модель ($llmLoadedModelId) настроена на безопасные финансовые команды."
        } else {
            if (isUz) "Oflayn rejim balans, xarajatlar, kartalar va eslatmalar bo'yicha aniq savollarga javob beradi. Erkin suhbat uchun «Sozlamalar → Bulutli AI» bo'limida kalit qo'shishingiz mumkin." else "Офлайн-режим отвечает по реальному балансу, расходам, картам и напоминаниям. Для свободного диалога можно подключить ключ в «Параметры → Облачный ИИ»."
        }
        return if (isUz) {
            "$engineNote\nMasalan: «Mening balansim qancha?», «Bu oy qancha sarfladim?» yoki «Eng katta xarajat qaysi edi?»"
        } else {
            "$engineNote\nПопробуйте: «Какой у меня баланс?», «Сколько я потратил за месяц?» или «Какая была самая крупная трата?»"
        }
    }
}

internal class TiyinWebBridge(
    private val core: ArgonCoreInterface,
    private val activity: FragmentActivity,
    private val webView: WebView,
    private val scope: CoroutineScope,
    private val onUiReadyCallback: (() -> Unit)? = null,
    private val onUiErrorCallback: ((String) -> Unit)? = null,
    private val onRequestPinSetup: (() -> Unit)? = null,
    private val onLaunchNativeScanner: ((mode: String, sourceCardId: String, callback: (NativeScannerOutput) -> Unit) -> Unit)? = null,
    initialLocked: Boolean = false,
) {
    private var eventsJob: Job? = null

    @Volatile
    private var locked: Boolean = initialLocked

    private val lockEpoch = AtomicLong(0L)
    private val lockStateGuard = Any()

    fun setLocked(value: Boolean) {
        val shouldReleaseVoice = synchronized(lockStateGuard) {
            if (locked != value) {
                locked = value
                lockEpoch.incrementAndGet()
            }
            value
        }
        if (shouldReleaseVoice) {
            voiceRoutes.release()
        }
    }

    internal fun currentLockEpoch(): Long = lockEpoch.get()

    internal fun isBridgeLocked(): Boolean = locked

    @JavascriptInterface
    fun isLocked(): Boolean = locked

    @JavascriptInterface
    fun getLockEpoch(): Long = lockEpoch.get()

    fun emitLockStateChanged(value: Boolean) {
        val epoch = synchronized(lockStateGuard) {
            if (locked != value) {
                locked = value
                lockEpoch.incrementAndGet()
            } else {
                lockEpoch.get()
            }
        }
        if (value) {
            voiceRoutes.release()
        }
        val js =
            "window.__tiyinLockStateChanged && " +
                "window.__tiyinLockStateChanged($value, $epoch);"
        webView.post {
            webView.evaluateJavascript(js, null)
        }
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
                    if (!locked) {
                        emitVaultUpdatedEvent(ts, null)
                    }
                }
            }
            launch {
                EngineHolder.reconcileEvents.collect { ev ->
                    if (!locked) {
                        emitVaultUpdatedEvent(System.currentTimeMillis(), "${ev.bank}: ${Money.formatWithSpaces(ev.amountUzs)} сум")
                    }
                }
            }
        }
    }

    @JavascriptInterface
    fun request(reqId: String, method: String, path: String, bodyJson: String) {
        val reqEpoch = synchronized(lockStateGuard) {
            TiyinWebAssets.lockGateStatus(locked)?.let { status ->
                deliverResponse(
                    reqId,
                    status,
                    errorJson("Приложение заблокировано. Введите PIN-код.", "APP_LOCKED"),
                )
                return
            }
            lockEpoch.get()
        }
        scope.launch(BridgeRequestIdElement(reqId)) {
            if (locked || lockEpoch.get() != reqEpoch) {
                deliverResponse(
                    reqId,
                    TiyinWebAssets.HTTP_LOCKED,
                    errorJson("Приложение заблокировано. Введите PIN-код.", "APP_LOCKED"),
                )
                return@launch
            }
            val (status, responseJson) = dispatchSafely(method, path, bodyJson)
            if (locked || lockEpoch.get() != reqEpoch) {
                deliverResponse(
                    reqId,
                    TiyinWebAssets.HTTP_LOCKED,
                    errorJson("Приложение заблокировано. Введите PIN-код.", "APP_LOCKED"),
                )
                return@launch
            }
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
        if (locked) return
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
        if (locked) return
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
        if (locked) return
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
            405 to errorJson(e.message ?: "Method not allowed", "METHOD_NOT_ALLOWED")
        } catch (e: HttpNotFoundException) {
            404 to errorJson(e.message ?: "Unknown endpoint: $path", "UNKNOWN_ENDPOINT")
        } catch (e: BridgeCodedException) {
            e.httpStatus to errorJson(e.message ?: e.errorCode, e.errorCode)
        } catch (e: CoreException) {
            val (status, code) = when (e) {
                is CoreException.BiometricRequired -> 400 to "BIOMETRIC_REQUIRED"
                is CoreException.DuplicateCard -> 409 to "DUPLICATE_CARD"
                else -> 400 to "CORE_ERROR"
            }
            status to errorJson(formatCoreException(e), code)
        } catch (e: Exception) {
            400 to errorJson(
                e.message?.takeIf { it.isNotBlank() } ?: "Ошибка обработки запроса",
                "INTERNAL_ERROR",
            )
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

    private fun errorJson(message: String, errorCode: String? = null): String {
        val obj = JSONObject().put("error", message)
        if (!errorCode.isNullOrBlank()) {
            obj.put("error_code", errorCode)
        }
        return obj.toString()
    }
}
