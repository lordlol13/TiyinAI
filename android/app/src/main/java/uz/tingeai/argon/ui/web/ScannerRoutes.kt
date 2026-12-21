package uz.tingeai.argon.ui.web

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import uniffi.argon_core.IngestOutcome
import uz.tingeai.argon.EngineHolder
import uz.tingeai.argon.util.Money
import uz.tingeai.argon.vision.BillOcrEngine
import kotlin.coroutines.resume

internal class ScannerRoutes(private val ctx: BridgeContext) : BridgeRouteGroup {

    override fun routes(): Map<String, BridgeRouteHandler> = mapOf(
        "/api/qr/scan" to ::handleScan,
        "/api/ocr/scan" to ::handleScan,
        "/api/qr/record-receipt" to ::handleRecordReceipt,
    )

    private suspend fun handleScan(
        method: String,
        path: String,
        body: JSONObject,
        nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "POST")
        val mode = if (path == "/api/ocr/scan") "ocr" else "qr"
        val sourceCardId = body.optString("source_card_id", "").trim().ifEmpty {
            withContext(Dispatchers.IO) {
                ctx.core.getWalletSnapshot().cards.firstOrNull()?.id.orEmpty()
            }
        }
        val scanOut = awaitNativeScanner(mode, sourceCardId)
        return 200 to buildScannerResponseJson(scanOut, nowSec).toString()
    }

    private suspend fun handleRecordReceipt(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        body: JSONObject,
        nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "POST")
        val sourceCardId = body.optString("source_card_id", "").trim()
        val merchant = body.optString("merchant", "Чек QR/OCR").trim().ifEmpty { "Чек QR/OCR" }
        val amountTiyin = body.optLong("amount_tiyin", 0L)
        val rawText = body.optString("raw_text", "").trim()
        val result = withContext(Dispatchers.IO) {
            val cards = ctx.core.listUserCards()
            val card = (if (sourceCardId.isNotEmpty()) cards.firstOrNull { it.id == sourceCardId } else null)
                ?: cards.firstOrNull { it.isDefault }
                ?: cards.firstOrNull()
                ?: throw IllegalStateException("Добавьте карту перед записью чека")
            var recordedSummary = "Чек сохранён"
            val formattedSum = Money.formatWithSpaces(amountTiyin / 100L)
            val ingestMsg = if (amountTiyin > 0L) {
                "Оплата: $formattedSum сум, карта *${card.cardLast4}, $merchant"
            } else {
                rawText
            }
            val outcome = if (ingestMsg.isNotBlank()) {
                ctx.core.ingestSharedText(ingestMsg, nowSec)
            } else {
                IngestOutcome.UnmatchedNotification
            }
            var isDuplicate = false
            when (outcome) {
                is IngestOutcome.RecordedExpense -> {
                    recordedSummary = "Расход ${Money.formatTiyinToUzs(outcome.amountTiyin)} ($merchant) записан"
                }
                is IngestOutcome.DetectedIncomingBill -> {
                    recordedSummary = "Обнаружен счёт: ${outcome.merchant} (${Money.formatTiyinToUzs(outcome.amountTiyin)})"
                }
                is IngestOutcome.DuplicateIgnored -> {
                    isDuplicate = true
                    recordedSummary = "Этот чек уже учтён"
                }
                is IngestOutcome.UnmatchedNotification, is IngestOutcome.IgnoredNotAllowed -> {
                    if (amountTiyin > 0L) {
                        val fallbackIngest = "Оплата: $formattedSum сум, карта *${card.cardLast4}, $merchant"
                        val fbOutcome = ctx.core.ingestSharedText(fallbackIngest, nowSec)
                        if (fbOutcome is IngestOutcome.DuplicateIgnored) {
                            isDuplicate = true
                            recordedSummary = "Этот чек уже учтён"
                        } else {
                            recordedSummary = if (fbOutcome is IngestOutcome.RecordedExpense) {
                                "Расход ${Money.formatTiyinToUzs(amountTiyin)} ($merchant) записан"
                            } else {
                                "Чек распознан ($merchant)"
                            }
                        }
                    }
                }
            }
            EngineHolder.notifyVaultUpdated()
            JSONObject()
                .put("ok", true)
                .put("is_duplicate", isDuplicate)
                .put("summary_ru", recordedSummary)
                .put("state", BridgeJson.buildWalletStateJson(ctx.core))
        }
        return 200 to result.toString()
    }

    private suspend fun awaitNativeScanner(mode: String, sourceCardId: String): NativeScannerOutput {
        val launcher = ctx.onLaunchNativeScanner
            ?: throw IllegalStateException("Сканер камеры доступен только в Android-приложении")
        return suspendCancellableCoroutine { cont ->
            ctx.activity.runOnUiThread {
                launcher(mode, sourceCardId) { result ->
                    if (cont.isActive) cont.resume(result)
                }
            }
        }
    }

    private fun buildScannerResponseJson(out: NativeScannerOutput, @Suppress("UNUSED_PARAMETER") nowSec: Long): JSONObject {
        if (out.cancelled) {
            return JSONObject().put("ok", false).put("cancelled", true)
        }
        val rawQr = out.rawQr ?: out.billOutcome?.soliqQr?.rawUrl
        if (!rawQr.isNullOrBlank()) {
            val parsedQr = BillOcrEngine.parsePaymentQrPayload(rawQr)
            val soliqObj = parsedQr.soliq?.let { s ->
                JSONObject()
                    .put("fiscal_drive_id", s.fiscalDriveId)
                    .put("fiscal_receipt_id", s.fiscalReceiptId)
                    .put("fiscal_sign", s.fiscalSign)
                    .put("total_amount_tiyin", s.totalAmountTiyin)
            }
            val amount = parsedQr.amountTiyin
            val formattedAmt = amount?.let { Money.formatTiyinToUzs(it) }
            val summary = buildString {
                append(parsedQr.merchant ?: parsedQr.providerHint ?: "QR-код распознан")
                if (formattedAmt != null) {
                    append(" · ")
                    append(formattedAmt)
                }
            }
            return JSONObject()
                .put("ok", true)
                .put("cancelled", false)
                .put("mode", out.mode)
                .put("qr_type", parsedQr.qrType)
                .put("raw_qr", parsedQr.rawQr)
                .put("merchant", parsedQr.merchant ?: JSONObject.NULL)
                .put("amount_tiyin", parsedQr.amountTiyin ?: JSONObject.NULL)
                .put("card_pan", parsedQr.cardPan ?: JSONObject.NULL)
                .put("provider_hint", parsedQr.providerHint ?: JSONObject.NULL)
                .put("soliq", soliqObj ?: JSONObject.NULL)
                .put("raw_text", parsedQr.rawQr)
                .put("is_neural_ocr", false)
                .put("summary_ru", summary)
        }

        val bill = out.billOutcome
        if (bill != null) {
            val linesArr = JSONArray()
            bill.ocrLines.forEach { l -> linesArr.put(l.text) }
            val formattedAmt = bill.amountTiyin?.let { Money.formatTiyinToUzs(it) }
            val summary = buildString {
                append(bill.merchant ?: "Чек распознан (PP-OCRv5)")
                if (formattedAmt != null) {
                    append(" · ")
                    append(formattedAmt)
                }
            }
            return JSONObject()
                .put("ok", true)
                .put("cancelled", false)
                .put("mode", "ocr")
                .put("qr_type", bill.sourceKind)
                .put("raw_qr", JSONObject.NULL)
                .put("merchant", bill.merchant ?: JSONObject.NULL)
                .put("amount_tiyin", bill.amountTiyin ?: JSONObject.NULL)
                .put("currency", bill.currency)
                .put("receipt_date", bill.receiptDate ?: JSONObject.NULL)
                .put("raw_text", bill.maskedText)
                .put("ocr_lines", linesArr)
                .put("is_neural_ocr", BillOcrEngine.isOcrNeuralReady())
                .put("summary_ru", summary)
        }

        return JSONObject()
            .put("ok", false)
            .put("cancelled", false)
            .put("error", "На изображении не найдены QR-код или текст чека")
    }
}
