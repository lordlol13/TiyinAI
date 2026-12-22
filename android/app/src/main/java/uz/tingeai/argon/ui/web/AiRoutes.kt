package uz.tingeai.argon.ui.web

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import uniffi.argon_core.ClarificationReason
import uniffi.argon_core.CommandProposal
import uniffi.argon_core.LlmStatus
import uniffi.argon_core.TxOrigin
import uz.tingeai.argon.llm.CloudPrivacyMasker
import uz.tingeai.argon.llm.LocalModelManager
import uz.tingeai.argon.llm.ModelCatalogEntry
import uz.tingeai.argon.llm.ModelInstallCoordinator
import uz.tingeai.argon.security.CloudApiKeyStore
import uz.tingeai.argon.util.Money
import uz.tingeai.argon.vision.BillOcrEngine
import uz.tingeai.argon.voice.OfflineSpeechRecognizer
import uz.tingeai.argon.voice.SpeakerEmbedder
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

internal class AiRoutes(private val ctx: BridgeContext) : BridgeRouteGroup {

    override fun routes(): Map<String, BridgeRouteHandler> = mapOf(
        "/api/command" to ::handleCommand,
        "/api/ai/status" to ::handleStatus,
        "/api/models/status" to ::handleStatus,
        "/api/ai/download" to ::handleDownload,
        "/api/models/download" to ::handleDownload,
        "/api/ai/download/cancel" to ::handleDownloadCancel,
        "/api/models/cancel" to ::handleDownloadCancel,
        "/api/ai/load" to ::handleLoad,
        "/api/models/load" to ::handleLoad,
        "/api/ai/unload" to ::handleUnload,
        "/api/models/delete" to ::handleDelete,
        "/api/models/test" to ::handleTest,
        "/api/ai/cloud-config" to ::handleCloudConfig,
    )

    private suspend fun handleCommand(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        body: JSONObject,
        nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "POST")
        val sourceCardId = body.optString("source_card_id", "").trim()
        val commandRu = body.optString("command_ru", "").trim()
        val locale = body.optString("locale", "ru").trim().lowercase(Locale.ROOT)
        val historyArr = body.optJSONArray("history")
        if (sourceCardId.isEmpty() || commandRu.isEmpty()) {
            throw BridgeCodedException("REQUIRED_FIELD_MISSING", "Карта и текст команды обязательны")
        }
        val proposal = withContext(Dispatchers.IO) {
            if (ctx.core.llmStatus() is LlmStatus.NotLoaded && LocalModelManager.resolveLocalModelFile(ctx.activity) != null) {
                runCatching { LocalModelManager.loadModelIfPresent(ctx.activity, ctx.core) }
            }
            ctx.core.proposeCommandRu(sourceCardId, commandRu, TxOrigin.TEXT, nowSec)
        }
        if (proposal is CommandProposal.NeedsClarification) {
            if (proposal.reason != ClarificationReason.UNCLEAR_INTENT) {
                return 200 to BridgeJson.commandProposalToJson(proposal).toString()
            }
            val cloudReply = withContext(Dispatchers.IO) { tryCloudConversationReply(commandRu, locale, historyArr) }
            if (cloudReply != null) {
                val (replyText, modelName) = cloudReply
                val replyObj = JSONObject()
                    .put("kind", "AI_REPLY")
                    .put("summary_ru", replyText)
                    .put("model", modelName)
                return 200 to replyObj.toString()
            }
            val offlineReply = withContext(Dispatchers.IO) { buildOfflineChatResponseJson(commandRu, locale, nowSec) }
            return 200 to offlineReply.toString()
        }
        return 200 to BridgeJson.commandProposalToJson(proposal).toString()
    }

    private suspend fun handleStatus(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        @Suppress("UNUSED_PARAMETER") body: JSONObject,
        @Suppress("UNUSED_PARAMETER") nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "GET")
        val result = withContext(Dispatchers.IO) { buildAiStatusJson() }
        return 200 to result.toString()
    }

    private suspend fun handleDownload(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        body: JSONObject,
        @Suppress("UNUSED_PARAMETER") nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "POST")
        val bundle = body.optString("bundle", "").trim()
        val requestedId = body.optString("model_id", "").trim().ifEmpty { null }
        val allowMetered = body.optBoolean("allow_metered", false)
        withContext(Dispatchers.IO) {
            if (bundle.equals("recommended", ignoreCase = true)) {
                val ids = LocalModelManager.recommendedBundleIds(ctx.activity)
                ModelInstallCoordinator.startBundleDownload(ctx.activity, ctx.core, ids, allowMetered)
            } else {
                ModelInstallCoordinator.startSingleDownload(ctx.activity, ctx.core, requestedId, allowMetered)
            }
        }
        val result = withContext(Dispatchers.IO) { buildAiStatusJson() }
        return 200 to result.toString()
    }

    private suspend fun handleDownloadCancel(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        @Suppress("UNUSED_PARAMETER") body: JSONObject,
        @Suppress("UNUSED_PARAMETER") nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "POST")
        ModelInstallCoordinator.cancel()
        val result = withContext(Dispatchers.IO) { buildAiStatusJson() }
        ctx.emitAiStatusEvent()
        return 200 to result.toString()
    }

    private suspend fun handleLoad(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        body: JSONObject,
        @Suppress("UNUSED_PARAMETER") nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "POST")
        val requestedId = body.optString("model_id", "").trim().ifEmpty { null }
        val kind = body.optString("kind", "").trim().uppercase(Locale.ROOT).ifEmpty { null }
        withContext(Dispatchers.IO) {
            if (kind == null || kind == "LLM") {
                val loadRes = if (requestedId != null) {
                    val entry = LocalModelManager.findCatalogEntryById(ctx.activity, requestedId)
                    if (entry != null && !entry.kind.equals("LLM", ignoreCase = true)) {
                        val okInit = ModelInstallCoordinator.initializeSubsystemForEntry(ctx.activity, ctx.core, entry)
                        if (!okInit) throw BridgeCodedException("MODEL_LOAD_FAILED", "Не удалось активировать ${entry.id}")
                        null
                    } else {
                        LocalModelManager.loadModelById(ctx.activity, ctx.core, requestedId)
                    }
                } else {
                    LocalModelManager.loadModelIfPresent(ctx.activity, ctx.core)
                }
                if (loadRes != null && loadRes.isFailure) {
                    throw BridgeCodedException(
                        "MODEL_LOAD_FAILED",
                        loadRes.exceptionOrNull()?.message ?: "Не удалось загрузить локальную модель",
                    )
                }
            } else {
                val okInit = when (kind) {
                    "STT" -> OfflineSpeechRecognizer.initialize(ctx.activity)
                    "SPEAKER_EMBEDDING" -> SpeakerEmbedder.initializeNeuralExtractor(ctx.activity)
                    "OCR", "OCR_DET", "OCR_REC" -> BillOcrEngine.initialize(ctx.activity)
                    "VAD" -> LocalModelManager.resolveLocalArtifactByKind(ctx.activity, "VAD") != null
                    else -> throw BridgeCodedException("UNKNOWN_MODEL_KIND", "Неизвестный тип модели: $kind")
                }
                if (!okInit) {
                    throw BridgeCodedException("MODEL_LOAD_FAILED", "Модель $kind не установлена или не удалось её инициализировать")
                }
            }
        }
        val result = withContext(Dispatchers.IO) { buildAiStatusJson() }
        return 200 to result.toString()
    }

    private suspend fun handleUnload(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        @Suppress("UNUSED_PARAMETER") body: JSONObject,
        @Suppress("UNUSED_PARAMETER") nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "POST")
        withContext(Dispatchers.IO) { ctx.core.llmUnload() }
        val result = withContext(Dispatchers.IO) { buildAiStatusJson() }
        return 200 to result.toString()
    }

    private suspend fun handleDelete(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        body: JSONObject,
        @Suppress("UNUSED_PARAMETER") nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "POST")
        val modelId = body.optString("model_id", "").trim()
        if (modelId.isEmpty()) throw BridgeCodedException("REQUIRED_FIELD_MISSING", "model_id обязателен")
        withContext(Dispatchers.IO) {
            val entry = LocalModelManager.findCatalogEntryById(ctx.activity, modelId)
            if (entry != null) {
                when (entry.kind.uppercase(Locale.ROOT)) {
                    "LLM" -> {
                        val loaded = (ctx.core.llmStatus() as? LlmStatus.Ready)?.modelId
                        if (loaded == modelId) ctx.core.llmUnload()
                    }
                    "STT" -> OfflineSpeechRecognizer.release()
                    "SPEAKER_EMBEDDING" -> SpeakerEmbedder.closeNeuralExtractor()
                    "OCR_DET", "OCR_REC" -> BillOcrEngine.release()
                }
            }
            LocalModelManager.deleteCatalogModel(ctx.activity, modelId)
        }
        val result = withContext(Dispatchers.IO) { buildAiStatusJson() }
        return 200 to result.toString()
    }

    private suspend fun handleTest(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        body: JSONObject,
        @Suppress("UNUSED_PARAMETER") nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "POST")
        val kind = body.optString("kind", "ALL").trim().uppercase(Locale.ROOT).ifEmpty { "ALL" }
        val kindsToRun = if (kind == "ALL") {
            listOf("LLM", "VAD", "STT", "SPEAKER_EMBEDDING", "OCR")
        } else {
            listOf(kind)
        }
        val resultsArr = JSONArray()
        for (k in kindsToRun) {
            val testRes = ModelInstallCoordinator.runSelfTest(ctx.activity, ctx.core, k)
            resultsArr.put(
                JSONObject()
                    .put("kind", testRes.kind)
                    .put("ok", testRes.ok)
                    .put("model_id", testRes.modelId ?: JSONObject.NULL)
                    .put("latency_ms", testRes.latencyMs)
                    .put("details", testRes.details),
            )
        }
        val statusJson = withContext(Dispatchers.IO) { buildAiStatusJson() }
        return 200 to JSONObject()
            .put("results", resultsArr)
            .put("ai_status", statusJson)
            .toString()
    }

    private suspend fun handleCloudConfig(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        body: JSONObject,
        @Suppress("UNUSED_PARAMETER") nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "POST")
        val hasKey = body.has("api_key")
        val rawKey = body.optString("api_key", "").trim()
        val rawBase = body.optString("base_url", "").trim()
        val rawModel = body.optString("model", "").trim()

        val editor = ctx.cloudPrefs.edit()
        if (hasKey) {
            CloudApiKeyStore.writeApiKey(ctx.activity, ctx.cloudPrefs, rawKey)
        }
        if (body.has("consent_enabled")) {
            editor.putBoolean("cloud_consent_enabled", body.optBoolean("consent_enabled", false))
        } else if (body.has("cloud_consent_enabled")) {
            editor.putBoolean("cloud_consent_enabled", body.optBoolean("cloud_consent_enabled", false))
        }
        if (body.has("base_url")) {
            if (rawBase.isEmpty()) {
                editor.remove("cloud_base_url")
            } else {
                val validatedUrl = try {
                    TiyinWebAssets.validateCloudBaseUrl(rawBase)
                } catch (e: IllegalArgumentException) {
                    throw BridgeCodedException(
                        "INVALID_CLOUD_URL",
                        e.message ?: "Cloud Base URL должен начинаться с https://",
                    )
                }
                editor.putString("cloud_base_url", validatedUrl)
            }
        }
        if (body.has("model")) {
            if (rawModel.isEmpty()) {
                editor.remove("cloud_model")
            } else {
                editor.putString("cloud_model", rawModel)
            }
        }
        editor.apply()
        val result = withContext(Dispatchers.IO) { buildAiStatusJson() }
        return 200 to result.toString()
    }

    fun buildAiStatusJson(): JSONObject {
        val allEntries = LocalModelManager.readAllCatalogEntriesFromAssets(ctx.activity)
        val recommended = LocalModelManager.readCatalogFromAssets(ctx.activity)
        val llmEntries = allEntries.filter { it.kind.equals("LLM", ignoreCase = true) }

        val llmStatusObj = ctx.core.llmStatus()
        var llmStateWire = "not_loaded"
        var loadedModelId: String? = null
        var llmError: String? = null
        when (llmStatusObj) {
            is LlmStatus.NotLoaded -> llmStateWire = "not_loaded"
            is LlmStatus.Loading -> llmStateWire = "loading"
            is LlmStatus.Ready -> {
                llmStateWire = "ready"
                loadedModelId = llmStatusObj.modelId
            }
            is LlmStatus.Failed -> {
                llmStateWire = "failed"
                llmError = llmStatusObj.reason
            }
        }

        val vadInstalled = LocalModelManager.resolveLocalArtifactByKind(ctx.activity, "VAD")
        val sttResolved = LocalModelManager.resolveExtractedSttModelDir(ctx.activity)
        val sttReady = OfflineSpeechRecognizer.isReady()
        val speakerInstalled = LocalModelManager.resolveLocalArtifactByKind(ctx.activity, "SPEAKER_EMBEDDING")
        val speakerReady = SpeakerEmbedder.isNeuralOnnxReady()
        val ocrDetReady = LocalModelManager.resolveLocalArtifactFile(ctx.activity, BillOcrEngine.MODEL_DET_ID) != null
        val ocrRecReady = LocalModelManager.resolveLocalArtifactFile(ctx.activity, BillOcrEngine.MODEL_REC_ID) != null
        val ocrReady = BillOcrEngine.isOcrNeuralReady()

        val modelsArr = JSONArray()
        val allCatalogArr = JSONArray()
        for (entry in allEntries) {
            val installed = LocalModelManager.isCatalogModelInstalled(ctx.activity, entry)
            val loaded = when (entry.kind.uppercase(Locale.ROOT)) {
                "LLM" -> loadedModelId == entry.id
                "STT" -> sttReady && (OfflineSpeechRecognizer.activeModelId() == entry.id || sttResolved?.first?.id == entry.id)
                "VAD" -> installed
                "SPEAKER_EMBEDDING" -> speakerReady && SpeakerEmbedder.activeModelId() == entry.id
                "OCR_DET", "OCR_REC" -> ocrReady && installed
                else -> false
            }
            val itemObj = JSONObject()
                .put("id", entry.id)
                .put("kind", entry.kind)
                .put("filename", LocalModelManager.resolveModelFilename(entry))
                .put("size_bytes", entry.sizeBytes)
                .put("downloaded", installed)
                .put("loaded", loaded)
            allCatalogArr.put(itemObj)
            if (entry.kind.equals("LLM", ignoreCase = true)) {
                modelsArr.put(itemObj)
            }
        }

        val bundleIds = LocalModelManager.recommendedBundleIds(ctx.activity)
        val bundleArr = JSONArray().apply { bundleIds.forEach { put(it) } }
        val snap = ModelInstallCoordinator.snapshot()

        val modelsDir = File(ctx.activity.filesDir, "models")
        val targetEntry = recommended ?: llmEntries.firstOrNull()
        val availBytes = LocalModelManager.queryAvailableStorageBytes(modelsDir)
        val preflight = LocalModelManager.evaluateStoragePreflight(
            requiredModelBytes = targetEntry?.sizeBytes ?: 0L,
            existingPartialBytes = 0L,
            availableBytes = availBytes,
        )
        val networkState = LocalModelManager.detectNetworkMeteredState(ctx.activity).name

        val cloudKey = runCatching {
            CloudApiKeyStore.readApiKey(ctx.activity, ctx.cloudPrefs)
        }.getOrDefault("")
        val cloudConsentEnabled = ctx.cloudPrefs.getBoolean("cloud_consent_enabled", false)
        val cloudBaseUrl = ctx.cloudPrefs.getString("cloud_base_url", "https://coarena.ai/api/v1")
            ?.trim().orEmpty().ifEmpty { "https://coarena.ai/api/v1" }
        val cloudModel = ctx.cloudPrefs.getString("cloud_model", "gemini-3-8-flash")
            ?.trim().orEmpty().ifEmpty { "gemini-3-8-flash" }

        return JSONObject()
            .put("is_native_android", true)
            .put("llm_status", llmStateWire)
            .put("loaded_model_id", loadedModelId ?: JSONObject.NULL)
            .put("llm_error", llmError ?: JSONObject.NULL)
            .put("recommended_model_id", targetEntry?.id ?: JSONObject.NULL)
            .put("available_models", modelsArr)
            .put("all_models", allCatalogArr)
            .put("recommended_bundle_ids", bundleArr)
            .put("vad_installed", vadInstalled != null)
            .put("vad_model_id", vadInstalled?.first?.id ?: JSONObject.NULL)
            .put("stt_installed", sttResolved != null)
            .put("stt_ready", sttReady)
            .put("stt_model_id", OfflineSpeechRecognizer.activeModelId() ?: sttResolved?.first?.id ?: JSONObject.NULL)
            .put("speaker_onnx_installed", speakerInstalled != null)
            .put("speaker_onnx_ready", speakerReady)
            .put("speaker_model_id", if (speakerReady) SpeakerEmbedder.activeModelId() else (speakerInstalled?.first?.id ?: JSONObject.NULL))
            .put("ocr_installed", ocrDetReady && ocrRecReady)
            .put("ocr_ready", ocrReady)
            .put("download_state", snap.state)
            .put("download_model_id", snap.activeModelId ?: JSONObject.NULL)
            .put("downloaded_bytes", snap.downloadedBytes)
            .put("total_bytes", snap.totalBytes)
            .put("download_error", snap.errorMessage ?: JSONObject.NULL)
            .put("queue_index", snap.queueIndex)
            .put("queue_total", snap.queueTotal)
            .put("download_speed_bps", snap.speedBytesPerSec)
            .put("network_state", networkState)
            .put("storage_available_bytes", preflight.availableBytes)
            .put("storage_required_bytes", preflight.requiredBytes)
            .put("storage_sufficient", preflight.sufficient)
            .put("cloud_configured", cloudKey.isNotEmpty())
            .put("cloud_consent_enabled", cloudConsentEnabled)
            .put("cloud_base_url", cloudBaseUrl)
            .put("cloud_model", cloudModel)
            .put("cloud_key_masked", TiyinWebAssets.maskApiKey(cloudKey))
    }

    private fun buildOfflineChatResponseJson(
        commandRu: String,
        locale: String = "ru",
        nowSec: Long = System.currentTimeMillis() / 1000L,
    ): JSONObject {
        val snap = ctx.core.getWalletSnapshot()
        val loadedModelId = (ctx.core.llmStatus() as? LlmStatus.Ready)?.modelId
        val cardSummaries = snap.cards.map { c ->
            val label = c.issuerName?.trim()?.ifEmpty { null } ?: TiyinWebAssets.cardNetworkToWire(c.network)
            "$label ••${c.cardLast4}: ${Money.formatTiyinToUzs(c.balanceTiyin)}"
        }
        val contactNames = snap.contacts.map { it.displayName }
        val recentTxs = snap.transactions.take(5).map { tx ->
            val sign = if (tx.direction.uppercase(Locale.ROOT) == "INFLOW") "+" else "−"
            "${tx.merchantOrRecipient}: $sign${Money.formatTiyinToUzs(tx.amountTiyin)}"
        }
        val billSummaries = snap.recurringBills.map { b ->
            "${b.title} (${Money.formatTiyinToUzs(b.expectedAmountTiyin)}, ${b.dueDayOfMonth}-го)"
        }

        val tz = java.time.ZoneId.of("Asia/Tashkent")
        val nowDate = java.time.Instant.ofEpochSecond(nowSec).atZone(tz).toLocalDate()
        val curMonthStart = nowDate.withDayOfMonth(1).atStartOfDay(tz).toEpochSecond()
        val prevMonthStart = nowDate.minusMonths(1).withDayOfMonth(1).atStartOfDay(tz).toEpochSecond()

        val realOutflows = snap.transactions.filter { tx ->
            tx.direction.uppercase(Locale.ROOT) == "OUTFLOW" &&
                tx.status.uppercase(Locale.ROOT) == "COMPLETED" &&
                tx.category.uppercase(Locale.ROOT) !in setOf("SELF_TRANSFER", "INTERNAL_TRANSFER") &&
                !tx.merchantOrRecipient.lowercase(Locale.ROOT).contains("между своими") &&
                !tx.merchantOrRecipient.lowercase(Locale.ROOT).contains("o'z kartalarim")
        }
        val curMonthSpend = realOutflows.filter { it.occurredAt >= curMonthStart }.sumOf { it.amountTiyin }
        val prevMonthSpend = realOutflows.filter { it.occurredAt in prevMonthStart until curMonthStart }.sumOf { it.amountTiyin }
        val cardUsageCounts = realOutflows.groupingBy { it.cardLast4 }.eachCount()
        val topCard = cardUsageCounts.maxByOrNull { it.value }
        val mostUsedCardSummary = topCard?.let { (last4, cnt) ->
            "••$last4 ($cnt ${if (locale.startsWith("uz")) "ta amal" else "оп."})"
        }.orEmpty()
        val largest = realOutflows.maxByOrNull { it.amountTiyin }
        val largestExpenseSummary = largest?.let {
            "${it.merchantOrRecipient} — ${Money.formatTiyinToUzs(it.amountTiyin)} (••${it.cardLast4})"
        }.orEmpty()
        val catSums = realOutflows
            .filter { it.occurredAt >= curMonthStart }
            .groupBy { it.category.uppercase(Locale.ROOT) }
            .mapValues { (_, list) -> Money.formatTiyinToUzs(list.sumOf { it.amountTiyin }) }

        val replyText = TiyinWebAssets.buildOfflineChatReply(
            rawCommand = commandRu,
            totalBalanceUzsFormatted = Money.formatTiyinToUzs(snap.totalBalanceTiyin),
            cardSummaries = cardSummaries,
            contactNames = contactNames,
            recentTxSummaries = recentTxs,
            billSummaries = billSummaries,
            llmLoadedModelId = loadedModelId,
            locale = locale,
            monthlySpendFormatted = Money.formatTiyinToUzs(curMonthSpend),
            previousMonthSpendFormatted = Money.formatTiyinToUzs(prevMonthSpend),
            mostUsedCardSummary = mostUsedCardSummary,
            largestExpenseSummary = largestExpenseSummary,
            categorySpendMap = catSums,
        )
        return JSONObject()
            .put("kind", "AI_REPLY")
            .put("summary_ru", replyText)
            .put("model", loadedModelId ?: "offline-assistant")
    }

    private fun tryCloudConversationReply(
        commandRu: String,
        locale: String = "ru",
        historyArr: JSONArray? = null,
    ): Pair<String, String>? {
        if (!ctx.cloudPrefs.getBoolean("cloud_consent_enabled", false)) return null
        val apiKey = runCatching {
            CloudApiKeyStore.readApiKey(ctx.activity, ctx.cloudPrefs)
        }.getOrDefault("")
        if (apiKey.isEmpty()) return null
        val maskedCommand = CloudPrivacyMasker.maskForCloud(commandRu)
        if (maskedCommand.isEmpty()) return null
        val baseUrl = ctx.cloudPrefs.getString("cloud_base_url", "https://coarena.ai/api/v1")
            ?.trim()?.trimEnd('/').orEmpty().ifEmpty { "https://coarena.ai/api/v1" }
        val model = ctx.cloudPrefs.getString("cloud_model", "gemini-3-8-flash")
            ?.trim().orEmpty().ifEmpty { "gemini-3-8-flash" }
        val validatedBaseUrl = runCatching {
            TiyinWebAssets.validateCloudBaseUrl(baseUrl)
        }.getOrNull() ?: return null

        return runCatching {
            val endpoint = URL("$validatedBaseUrl/chat/completions")
            val conn = (endpoint.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10_000
                readTimeout = 25_000
                instanceFollowRedirects = false
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Authorization", "Bearer $apiKey")
            }
            try {
                val sysPrompt = if (locale.startsWith("uz")) {
                    "Siz Tiyin — O'zbekiston uchun maxfiy moliyaviy yordamchisiz. Qisqa va aniq o'zbek tilida javob bering. Hech qachon karta raqami, CVV yoki parol so'ramang."
                } else {
                    "Ты Тийин (Tiyin) — вежливый приватный финансовый ассистент для Узбекистана. Отвечай кратко и по делу на русском языке. Никогда не проси номера карт, CVV или пароли."
                }
                val messages = JSONArray().put(
                    JSONObject().put("role", "system").put("content", sysPrompt),
                )
                if (historyArr != null) {
                    val start = (historyArr.length() - 6).coerceAtLeast(0)
                    for (i in start until historyArr.length()) {
                        val item = historyArr.optJSONObject(i) ?: continue
                        val role = if (item.optString("role") == "assistant") "assistant" else "user"
                        val content = CloudPrivacyMasker.maskForCloud(item.optString("content", ""))
                        if (content.isNotBlank()) {
                            messages.put(JSONObject().put("role", role).put("content", content))
                        }
                    }
                }
                messages.put(JSONObject().put("role", "user").put("content", maskedCommand))
                val payload = JSONObject()
                    .put("model", model)
                    .put("temperature", 0.3)
                    .put("max_tokens", 360)
                    .put("messages", messages)
                    .toString()

                val payloadBytes = payload.toByteArray(Charsets.UTF_8)
                runCatching {
                    ctx.core.logNetworkEvent(
                        endpoint.host ?: validatedBaseUrl,
                        "cloud_chat",
                        payloadBytes.size.toLong(),
                        System.currentTimeMillis() / 1000L,
                    )
                }
                conn.outputStream.use { os ->
                    os.write(payloadBytes)
                }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val bodyStr = stream?.use { input ->
                    val maxBytes = 128 * 1024
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(4096)
                    var total = 0
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        val remaining = maxBytes - total
                        if (remaining <= 0) break
                        val toWrite = minOf(n, remaining)
                        out.write(buf, 0, toWrite)
                        total += toWrite
                    }
                    out.toString(Charsets.UTF_8.name())
                }.orEmpty()
                if (code !in 200..299) return@runCatching null

                val root = JSONObject(bodyStr)
                val content = root
                    .optJSONArray("choices")
                    ?.optJSONObject(0)
                    ?.optJSONObject("message")
                    ?.optString("content", "")
                    ?.trim()
                    .orEmpty()
                if (content.isEmpty()) null else (content to model)
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }
}
