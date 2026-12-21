package uz.tingeai.argon.ui.web

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import uniffi.argon_core.AuthProof
import uniffi.argon_core.ConfirmTransferOutcome
import uniffi.argon_core.HandoffInstruction
import uniffi.argon_core.PendingTransaction
import uniffi.argon_core.RailMode
import uniffi.argon_core.TransactionReceipt
import uniffi.argon_core.TxOrigin
import uz.tingeai.argon.EngineHolder
import uz.tingeai.argon.config.QaRuntimePolicy
import uz.tingeai.argon.payments.PaymentHandoffLauncher
import uz.tingeai.argon.payments.SmartHandoffResult
import uz.tingeai.argon.security.ConfirmationSigner
import uz.tingeai.argon.security.UserAuthPrompt
import uz.tingeai.argon.util.Money
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal class TransferRoutes(private val ctx: BridgeContext) : BridgeRouteGroup {

    override fun routes(): Map<String, BridgeRouteHandler> = mapOf(
        "/api/transfer" to ::handleTransfer,
        "/api/rail-mode" to ::handleRailMode,
        "/api/a2ui/action" to ::handleA2UiActionRoute,
    )

    private suspend fun handleTransfer(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        body: JSONObject,
        nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "POST")
        val sourceCardId = body.optString("source_card_id", "").trim()
        val contactId = body.optString("contact_id", "").trim()
        val amountTiyin = body.optLong("amount_tiyin", 0L)
        val note = body.optString("note", "").trim()
        val clientRequestId = body.optString("client_request_id", "").trim()
        if (sourceCardId.isEmpty() || contactId.isEmpty() || amountTiyin <= 0L) {
            throw BridgeCodedException("REQUIRED_FIELD_MISSING", "Карта списания, получатель и сумма обязательны")
        }
        if (!QaRuntimePolicy.isSimulatedTransferAmountAllowed(amountTiyin)) {
            throw BridgeCodedException(
                "QA_TRANSFER_LIMIT_EXCEEDED",
                "В QA-сборке максимальная сумма тестового перевода — 1 000 сум",
            )
        }
        val sourceText = TiyinWebAssets.manualTransferSourceText(amountTiyin, note)
        val pending = withContext(Dispatchers.IO) {
            if (clientRequestId.isNotEmpty()) {
                ctx.core.createTransferProposalByContactIdIdempotent(
                    sourceCardId = sourceCardId,
                    contactId = contactId,
                    amountTiyin = amountTiyin,
                    rawSourceText = sourceText,
                    origin = TxOrigin.TEXT,
                    nowTs = nowSec,
                    clientRequestId = clientRequestId,
                )
            } else {
                ctx.core.createTransferProposalByContactId(
                    sourceCardId = sourceCardId,
                    contactId = contactId,
                    amountTiyin = amountTiyin,
                    rawSourceText = sourceText,
                    origin = TxOrigin.TEXT,
                    nowTs = nowSec,
                )
            }
        }
        val payload = JSONObject()
        when (TiyinWebAssets.retriedTransferAction(pending.status)) {
            TiyinWebAssets.RetriedTransferAction.CONFIRM -> {
                val conf = confirmPendingTx(pending, targetBank = null)
                EngineHolder.notifyVaultUpdated()
                applyConfirmationResultToPayload(payload, pending, conf)
            }
            TiyinWebAssets.RetriedTransferAction.REPORT_EXECUTED -> {
                val original = withContext(Dispatchers.IO) { ctx.core.getExecutedReceipt(pending.id) }
                    ?: throw BridgeCodedException("TRANSFER_ALREADY_EXECUTED", "Перевод уже выполнен. Проверьте историю операций.")
                payload
                    .put("ok", true)
                    .put("kind", "TRANSFER_EXECUTED")
                    .put("transfer_state", "DEMO_EXECUTED")
                    .put("demo_mode", true)
                    .put("execution_mode", "DEMO")
                    .put("bank_launched", false)
                    .put("settlement_verified", false)
                    .put("already_executed", true)
                    .put("already_submitted", true)
                    .put("receipt", BridgeJson.receiptToJson(original))
            }
            TiyinWebAssets.RetriedTransferAction.REPORT_HANDOFF -> {
                payload
                    .put("ok", true)
                    .put("kind", "TRANSFER_HANDOFF")
                    .put("transfer_state", "PENDING_CONFIRMATION")
                    .put("handoff_status", "PENDING_CONFIRMATION")
                    .put("demo_mode", false)
                    .put("execution_mode", "SMART_HANDOFF")
                    .put("bank_launched", false)
                    .put("settlement_verified", false)
                    .put("already_in_progress", true)
                    .put("already_submitted", true)
                    .put("pending_tx_id", pending.id)
                    .put("summary_ru", "Перевод ожидает подтверждения в банке. Проверьте приложение банка или отмените заявку.")
                    .put("receipt", JSONObject.NULL)
            }
            TiyinWebAssets.RetriedTransferAction.IN_PROGRESS -> {
                payload
                    .put("ok", true)
                    .put("kind", "TRANSFER_PROCESSING")
                    .put("transfer_state", "PROCESSING")
                    .put("pending_status", pending.status)
                    .put("demo_mode", false)
                    .put("bank_launched", false)
                    .put("settlement_verified", false)
                    .put("already_in_progress", true)
                    .put("already_submitted", true)
                    .put("pending_tx_id", pending.id)
                    .put("summary_ru", "Перевод обрабатывается. Проверьте историю операций.")
                    .put("receipt", JSONObject.NULL)
            }
            TiyinWebAssets.RetriedTransferAction.CLOSED ->
                throw BridgeCodedException("TRANSFER_CLOSED", "Эта попытка перевода закрыта (${pending.status}). Начните перевод заново.")
        }
        val stateJson = withContext(Dispatchers.IO) { BridgeJson.buildWalletStateJson(ctx.core) }
        payload.put("state", stateJson)
        return 200 to payload.toString()
    }

    private suspend fun handleRailMode(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        body: JSONObject,
        @Suppress("UNUSED_PARAMETER") nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "POST")
        val modeStr = body.optString("mode", "").trim().uppercase(Locale.ROOT)
        val targetMode = when (modeStr) {
            "DEMO" -> RailMode.DEMO
            "SMART_HANDOFF" -> {
                if (QaRuntimePolicy.isBankHandoffDisabled()) {
                    throw BridgeCodedException(
                        "QA_BANK_HANDOFF_DISABLED",
                        "Реальный перевод через банк отключён в QA-сборке",
                    )
                }
                RailMode.SMART_HANDOFF
            }
            else -> throw BridgeCodedException("INVALID_RAIL_MODE", "Неизвестный режим: $modeStr")
        }
        val result = withContext(Dispatchers.IO) {
            ctx.core.setRailMode(targetMode)
            EngineHolder.notifyVaultUpdated()
            JSONObject()
                .put("ok", true)
                .put("rail_mode", if (targetMode == RailMode.DEMO) "DEMO" else "SMART_HANDOFF")
                .put("demo_mode", targetMode == RailMode.DEMO)
                .put("state", BridgeJson.buildWalletStateJson(ctx.core))
        }
        return 200 to result.toString()
    }

    private suspend fun handleA2UiActionRoute(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        body: JSONObject,
        nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "POST")
        val userAction = body.optJSONObject("userAction") ?: body
        val actionName = userAction.optString("name", "").trim()
        val context = userAction.optJSONObject("context") ?: JSONObject()
        return 200 to handleA2UiAction(actionName, context, nowSec).toString()
    }

    private suspend fun handleA2UiAction(
        actionName: String,
        context: JSONObject,
        nowSec: Long,
    ): JSONObject {
        return when (actionName) {
            "confirm_payment", "confirm_transfer" -> {
                val pendingTxId = context.optString("pending_tx_id", "").trim()
                if (pendingTxId.isEmpty()) throw BridgeCodedException("REQUIRED_FIELD_MISSING", "pending_tx_id обязателен")
                val targetBank = context.optString("target_bank", "").trim().ifEmpty { null }
                val pending = withContext(Dispatchers.IO) { ctx.core.getPendingTx(pendingTxId) }
                if (!QaRuntimePolicy.isSimulatedTransferAmountAllowed(pending.amountTiyin)) {
                    throw BridgeCodedException(
                        "QA_TRANSFER_LIMIT_EXCEEDED",
                        "В QA-сборке максимальная сумма тестового перевода — 1 000 сум",
                    )
                }
                when (pending.status) {
                    "EXECUTED" -> {
                        val original = withContext(Dispatchers.IO) { ctx.core.getExecutedReceipt(pending.id) }
                        val stateJson = withContext(Dispatchers.IO) { BridgeJson.buildWalletStateJson(ctx.core) }
                        return JSONObject()
                            .put("ok", true)
                            .put("already_executed", true)
                            .put("already_submitted", true)
                            .put("kind", "TRANSFER_EXECUTED")
                            .put("transfer_state", "DEMO_EXECUTED")
                            .put("demo_mode", true)
                            .put("execution_mode", "DEMO")
                            .put("bank_launched", false)
                            .put("settlement_verified", false)
                            .put(
                                "summary_ru",
                                if (original != null) {
                                    "Демо-перевод уже выполнен: ${Money.formatTiyinToUzs(original.amountTiyin)} → ${pending.recipientDisplay}"
                                } else {
                                    "Демо-перевод уже выполнен → ${pending.recipientDisplay}"
                                },
                            )
                            .put("receipt", original?.let(BridgeJson::receiptToJson) ?: JSONObject.NULL)
                            .put("state", stateJson)
                    }
                    "PENDING_HANDOFF" -> {
                        val stateJson = withContext(Dispatchers.IO) { BridgeJson.buildWalletStateJson(ctx.core) }
                        return JSONObject()
                            .put("ok", true)
                            .put("already_in_progress", true)
                            .put("already_submitted", true)
                            .put("kind", "TRANSFER_HANDOFF")
                            .put("transfer_state", "PENDING_CONFIRMATION")
                            .put("demo_mode", false)
                            .put("execution_mode", "SMART_HANDOFF")
                            .put("handoff_status", "PENDING_CONFIRMATION")
                            .put("bank_launched", false)
                            .put("settlement_verified", false)
                            .put("pending_tx_id", pending.id)
                            .put("summary_ru", "Перевод ожидает подтверждения в банке. Проверьте приложение банка или отмените заявку.")
                            .put("receipt", JSONObject.NULL)
                            .put("state", stateJson)
                    }
                    "CONFIRMED", "IN_FLIGHT" -> {
                        val stateJson = withContext(Dispatchers.IO) { BridgeJson.buildWalletStateJson(ctx.core) }
                        return JSONObject()
                            .put("ok", true)
                            .put("already_in_progress", true)
                            .put("already_submitted", true)
                            .put("kind", "TRANSFER_PROCESSING")
                            .put("transfer_state", "PROCESSING")
                            .put("pending_status", pending.status)
                            .put("demo_mode", false)
                            .put("bank_launched", false)
                            .put("settlement_verified", false)
                            .put("pending_tx_id", pending.id)
                            .put("summary_ru", "Перевод обрабатывается. Проверьте историю операций.")
                            .put("receipt", JSONObject.NULL)
                            .put("state", stateJson)
                    }
                    "CANCELLED", "EXPIRED" ->
                        throw BridgeCodedException("TRANSFER_CLOSED", "Эта попытка перевода закрыта (${pending.status}). Начните перевод заново.")
                }
                val conf = confirmPendingTx(pending, targetBank = targetBank)
                EngineHolder.notifyVaultUpdated()
                val stateJson = withContext(Dispatchers.IO) { BridgeJson.buildWalletStateJson(ctx.core) }
                val res = JSONObject()
                    .put("ok", true)
                    .put("state", stateJson)
                applyConfirmationResultToPayload(res, pending, conf)
                res
            }

            "cancel_payment", "cancel_transfer", "cancel_proposal" -> {
                val pendingTxId = context.optString("pending_tx_id", "").trim()
                if (pendingTxId.isEmpty()) throw BridgeCodedException("REQUIRED_FIELD_MISSING", "pending_tx_id обязателен")
                withContext(Dispatchers.IO) { ctx.core.cancelPendingTx(pendingTxId) }
                EngineHolder.notifyVaultUpdated()
                val stateJson = withContext(Dispatchers.IO) { BridgeJson.buildWalletStateJson(ctx.core) }
                JSONObject()
                    .put("ok", true)
                    .put("kind", "TRANSFER_CANCELLED")
                    .put("summary_ru", "Перевод отменён")
                    .put("state", stateJson)
            }

            "select_contact", "select_disambiguation_contact" -> {
                val contactId = context.optString("contact_id", "").trim()
                val amountTiyin = context.optLong("amount_tiyin", 0L)
                var sourceCardId = context.optString("source_card_id", "").trim()
                val note = context.optString("note", "").trim()
                if (contactId.isEmpty() || amountTiyin <= 0L) {
                    throw IllegalArgumentException("contact_id и amount_tiyin обязательны")
                }
                if (!QaRuntimePolicy.isSimulatedTransferAmountAllowed(amountTiyin)) {
                    throw BridgeCodedException(
                        "QA_TRANSFER_LIMIT_EXCEEDED",
                        "В QA-сборке максимальная сумма тестового перевода — 1 000 сум",
                    )
                }
                val sourceText = TiyinWebAssets.manualTransferSourceText(amountTiyin, note)
                val pending = withContext(Dispatchers.IO) {
                    if (sourceCardId.isEmpty()) {
                        sourceCardId = ctx.core.getWalletSnapshot().cards.firstOrNull()?.id.orEmpty()
                    }
                    ctx.core.createTransferProposalByContactId(
                        sourceCardId = sourceCardId,
                        contactId = contactId,
                        amountTiyin = amountTiyin,
                        rawSourceText = sourceText,
                        origin = TxOrigin.TEXT,
                        nowTs = nowSec,
                    )
                }
                val summary = "Подтвердите перевод ${Money.formatTiyinToUzs(pending.amountTiyin)} → ${pending.recipientDisplay}"
                JSONObject()
                    .put("ok", true)
                    .put("kind", "PENDING_PAYMENT")
                    .put("summary_ru", summary)
                    .put("pending_tx", BridgeJson.pendingTxToJson(pending))
            }

            "confirm_bill_schedule", "confirm_schedule_bill" -> {
                val title = context.optString("title", "").trim()
                val category = context.optString("category", "Счета").trim().ifEmpty { "Счета" }
                val recipientDisplay = context.optString("recipient_display", title).trim().ifEmpty { title }
                val recipientToken = context.optString("recipient_token", "").trim()
                    .ifEmpty { "bill_${UUID.randomUUID().toString().take(8)}" }
                val amountTiyin = context.optLong("amount_tiyin", 0L)
                if (!QaRuntimePolicy.isSimulatedTransferAmountAllowed(amountTiyin)) {
                    throw BridgeCodedException(
                        "QA_TRANSFER_LIMIT_EXCEEDED",
                        "В QA-сборке максимальная сумма тестового платежа — 1 000 сум",
                    )
                }
                val dueDay = context.optInt("due_day_of_month", 15).coerceIn(1, 28)
                val bill = withContext(Dispatchers.IO) {
                    val nextDueAt = ctx.core.computeNextDueAt(dueDay, nowSec)
                    ctx.core.confirmScheduleBillProposal(
                        title = title,
                        category = category,
                        recipientDisplay = recipientDisplay,
                        recipientToken = recipientToken,
                        expectedAmountTiyin = amountTiyin,
                        dueDayOfMonth = dueDay,
                        nextDueAt = nextDueAt,
                    )
                }
                EngineHolder.notifyVaultUpdated()
                val stateJson = withContext(Dispatchers.IO) { BridgeJson.buildWalletStateJson(ctx.core) }
                JSONObject()
                    .put("ok", true)
                    .put("kind", "BILL_SCHEDULED")
                    .put("summary_ru", "Напоминание «${bill.title}» сохранено на ${bill.dueDayOfMonth}-е число")
                    .put("bill", BridgeJson.billToJson(bill))
                    .put("state", stateJson)
            }

            "accept_captured_credit" -> {
                val chatItemId = context.optString("chat_item_id", "").trim()
                if (chatItemId.isEmpty()) throw IllegalArgumentException("chat_item_id обязателен")
                val receipt = withContext(Dispatchers.IO) {
                    ctx.core.acceptCapturedCredit(chatItemId, nowSec)
                }
                EngineHolder.notifyVaultUpdated()
                val stateJson = withContext(Dispatchers.IO) { BridgeJson.buildWalletStateJson(ctx.core) }
                JSONObject()
                    .put("ok", true)
                    .put("kind", "CAPTURED_CREDIT_ACCEPTED")
                    .put("receipt", receipt?.let(BridgeJson::receiptToJson) ?: JSONObject.NULL)
                    .put("state", stateJson)
            }

            "dismiss_captured_credit" -> {
                val chatItemId = context.optString("chat_item_id", "").trim()
                if (chatItemId.isEmpty()) throw IllegalArgumentException("chat_item_id обязателен")
                val dismissed = withContext(Dispatchers.IO) {
                    ctx.core.dismissCapturedCredit(chatItemId)
                }
                EngineHolder.notifyVaultUpdated()
                val stateJson = withContext(Dispatchers.IO) { BridgeJson.buildWalletStateJson(ctx.core) }
                JSONObject()
                    .put("ok", true)
                    .put("kind", "CAPTURED_CREDIT_DISMISSED")
                    .put("dismissed", dismissed)
                    .put("state", stateJson)
            }

            else -> throw IllegalArgumentException("Неизвестное действие A2UI: $actionName")
        }
    }

    private sealed class ConfirmationResult {
        data class Demo(val receipt: TransactionReceipt) : ConfirmationResult()
        data class Handoff(
            val instruction: HandoffInstruction,
            val launchResult: SmartHandoffResult,
        ) : ConfirmationResult()
    }

    private fun applyConfirmationResultToPayload(
        target: JSONObject,
        pending: PendingTransaction,
        conf: ConfirmationResult,
    ) {
        when (conf) {
            is ConfirmationResult.Demo -> {
                target
                    .put("ok", true)
                    .put("kind", "TRANSFER_EXECUTED")
                    .put("transfer_state", "DEMO_EXECUTED")
                    .put("demo_mode", true)
                    .put("execution_mode", "DEMO")
                    .put("bank_launched", false)
                    .put("settlement_verified", false)
                    .put(
                        "summary_ru",
                        "Демо-перевод выполнен: ${Money.formatTiyinToUzs(conf.receipt.amountTiyin)} → ${pending.recipientDisplay}",
                    )
                    .put("receipt", BridgeJson.receiptToJson(conf.receipt))
            }
            is ConfirmationResult.Handoff -> {
                val fields = when (val lr = conf.launchResult) {
                    is SmartHandoffResult.LaunchedBankApp -> HandoffFields(
                        kind = "TRANSFER_HANDOFF",
                        transferState = "BANK_OPENED",
                        status = "LAUNCHED_BANK_APP",
                        bankLaunched = true,
                        bank = lr.bank.displayName,
                        message = lr.confirmationMessage,
                        copied = lr.copiedToClipboard,
                        installedBanks = emptyList(),
                    )
                    is SmartHandoffResult.NeedsBankPicker -> HandoffFields(
                        kind = "TRANSFER_HANDOFF",
                        transferState = "NEEDS_BANK_PICKER",
                        status = "NEEDS_BANK_PICKER",
                        bankLaunched = false,
                        bank = lr.targetBankApp?.displayName ?: conf.instruction.targetBank,
                        message = lr.confirmationMessage,
                        copied = lr.copiedToClipboard,
                        installedBanks = lr.installedBanks.map { it.displayName },
                    )
                    is SmartHandoffResult.Failed -> HandoffFields(
                        kind = "TRANSFER_HANDOFF_FAILED",
                        transferState = "LAUNCH_FAILED",
                        status = "FAILED",
                        bankLaunched = false,
                        bank = conf.instruction.targetBank,
                        message = lr.confirmationMessage ?: lr.reason,
                        copied = false,
                        installedBanks = emptyList(),
                    )
                }
                val installedArr = org.json.JSONArray()
                fields.installedBanks.forEach { installedArr.put(it) }
                val handoffObj = JSONObject()
                    .put("pending_tx_id", conf.instruction.pendingTxId)
                    .put("status", fields.status)
                    .put("transfer_state", fields.transferState)
                    .put("bank_launched", fields.bankLaunched)
                    .put("settlement_verified", false)
                    .put("bank", fields.bank)
                    .put("message", fields.message)
                    .put("copied_to_clipboard", fields.copied)
                    .put("installed_banks", installedArr)
                    .put("amount_tiyin", conf.instruction.amountTiyin)
                    .put("recipient_label", conf.instruction.recipientLabel)
                target
                    .put("ok", true)
                    .put("kind", fields.kind)
                    .put("transfer_state", fields.transferState)
                    .put("demo_mode", false)
                    .put("execution_mode", "SMART_HANDOFF")
                    .put("handoff_status", fields.status)
                    .put("bank_launched", fields.bankLaunched)
                    .put("settlement_verified", false)
                    .put("handoff_bank", fields.bank)
                    .put("handoff_message", fields.message)
                    .put("copied_to_clipboard", fields.copied)
                    .put("installed_banks", installedArr)
                    .put("pending_tx_id", conf.instruction.pendingTxId)
                    .put("handoff", handoffObj)
                    .put("summary_ru", fields.message)
                    .put("receipt", JSONObject.NULL)
            }
        }
    }

    private data class HandoffFields(
        val kind: String,
        val transferState: String,
        val status: String,
        val bankLaunched: Boolean,
        val bank: String,
        val message: String,
        val copied: Boolean,
        val installedBanks: List<String>,
    )

    private suspend fun confirmPendingTx(
        pending: PendingTransaction,
        targetBank: String?,
    ): ConfirmationResult {
        val sigHex: String = if (pending.requiresBiometric) {
            promptBiometricSignatureHex(pending)
        } else {
            withContext(Dispatchers.IO) {
                ConfirmationSigner.ensureRegisteredWithCore(ctx.core)
                ConfirmationSigner.signPayloadHashHex(pending.payloadHash)
            }
        }

        val outcome = withContext(Dispatchers.IO) {
            if (QaRuntimePolicy.isBankHandoffDisabled()) {
                runCatching { ctx.core.setRailMode(RailMode.DEMO) }
            }
            ctx.core.confirmTransfer(
                pendingTxId = pending.id,
                targetBank = targetBank,
                authProof = AuthProof.BiometricOrButtonConfirmed(
                    signedPayloadHash = pending.payloadHash,
                    keystoreSignatureHex = sigHex,
                ),
                nowMs = System.currentTimeMillis(),
            )
        }

        return when (outcome) {
            is ConfirmTransferOutcome.DemoExecuted -> ConfirmationResult.Demo(outcome.receipt)
            is ConfirmTransferOutcome.SmartHandoff -> {
                if (QaRuntimePolicy.isBankHandoffDisabled()) {
                    throw BridgeCodedException(
                        "QA_BANK_HANDOFF_DISABLED",
                        "Реальный перевод через банк отключён в QA-сборке",
                    )
                }
                val launchResult = withContext(Dispatchers.Main) {
                    PaymentHandoffLauncher.executeSmartHandoffFromInstruction(
                        ctx.activity,
                        outcome.instruction,
                    )
                }
                ConfirmationResult.Handoff(outcome.instruction, launchResult)
            }
        }
    }

    private suspend fun promptBiometricSignatureHex(pending: PendingTransaction): String {
        val bioManager = BiometricManager.from(ctx.activity)
        val canUserAuth = UserAuthPrompt.canAuthenticate(bioManager)
        val preparedSig = if (canUserAuth) {
            withContext(Dispatchers.IO) { ConfirmationSigner.prepareBiometricSignature() }
        } else {
            null
        }

        if (canUserAuth && preparedSig != null) {
            val activeReqId = kotlin.coroutines.coroutineContext[BridgeRequestIdElement]?.reqId ?: ""
            ctx.emitAwaitingAuthEvent(activeReqId)
            return suspendCancellableCoroutine { cont ->
                ctx.activity.runOnUiThread {
                    val executor = ContextCompat.getMainExecutor(ctx.activity)
                    val prompt = BiometricPrompt(
                        ctx.activity,
                        executor,
                        object : BiometricPrompt.AuthenticationCallback() {
                            override fun onAuthenticationSucceeded(
                                result: BiometricPrompt.AuthenticationResult,
                            ) {
                                val unlocked = result.cryptoObject?.signature
                                if (unlocked == null) {
                                    if (cont.isActive) {
                                        cont.resumeWithException(
                                            IllegalStateException("Аппаратная биометрическая подпись недоступна"),
                                        )
                                    }
                                    return
                                }
                                ctx.scope.launch(Dispatchers.IO) {
                                    try {
                                        val hex = ConfirmationSigner.completeBiometricSignatureHex(
                                            unlocked,
                                            pending.payloadHash,
                                        )
                                        ConfirmationSigner.ensureBiometricKeyRegisteredWithCore(ctx.core)
                                        if (cont.isActive) cont.resume(hex)
                                    } catch (e: Exception) {
                                        if (cont.isActive) cont.resumeWithException(e)
                                    }
                                }
                            }

                            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                                if (cont.isActive) {
                                    cont.resumeWithException(
                                        IllegalStateException("Подтверждение отменено: $errString"),
                                    )
                                }
                            }
                        },
                    )
                    val promptInfo = UserAuthPrompt.promptInfo(
                        title = "Подтвердите платёж в Tiyin",
                        subtitle = "${pending.recipientDisplay} — ${Money.formatTiyinToUzs(pending.amountTiyin)}",
                    )
                    prompt.authenticate(promptInfo, BiometricPrompt.CryptoObject(preparedSig))
                }
            }
        }

        val canDeviceCredential = bioManager.canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL,
        ) == BiometricManager.BIOMETRIC_SUCCESS

        if (!canDeviceCredential) {
            return withContext(Dispatchers.IO) {
                ConfirmationSigner.ensureRegisteredWithCore(ctx.core)
                ConfirmationSigner.signPayloadHashHex(pending.payloadHash)
            }
        }

        val activeReqId = kotlin.coroutines.coroutineContext[BridgeRequestIdElement]?.reqId ?: ""
        ctx.emitAwaitingAuthEvent(activeReqId)
        return suspendCancellableCoroutine { cont ->
            ctx.activity.runOnUiThread {
                val executor = ContextCompat.getMainExecutor(ctx.activity)
                val prompt = BiometricPrompt(
                    ctx.activity,
                    executor,
                    object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                            ctx.scope.launch(Dispatchers.IO) {
                                try {
                                    ConfirmationSigner.ensureRegisteredWithCore(ctx.core)
                                    val hex = ConfirmationSigner.signPayloadHashHex(pending.payloadHash)
                                    if (cont.isActive) cont.resume(hex)
                                } catch (e: Exception) {
                                    if (cont.isActive) cont.resumeWithException(e)
                                }
                            }
                        }

                        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                            if (cont.isActive) {
                                cont.resumeWithException(
                                    IllegalStateException("Подтверждение отменено: $errString"),
                                )
                            }
                        }
                    },
                )
                val info = BiometricPrompt.PromptInfo.Builder()
                    .setTitle("Подтвердите платёж в Tiyin")
                    .setSubtitle(
                        "${pending.recipientDisplay} — ${Money.formatTiyinToUzs(pending.amountTiyin)}",
                    )
                    .setAllowedAuthenticators(
                        BiometricManager.Authenticators.BIOMETRIC_STRONG or
                            BiometricManager.Authenticators.DEVICE_CREDENTIAL,
                    )
                    .build()
                prompt.authenticate(info)
            }
        }
    }
}
