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
import uz.tingeai.argon.payments.PaymentHandoffLauncher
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
            throw IllegalArgumentException("Карта списания, получатель и сумма обязательны")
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
                val (receipt, handoff) = confirmPendingTx(pending, targetBank = null)
                EngineHolder.notifyVaultUpdated()
                if (receipt != null) {
                    payload.put("receipt", BridgeJson.receiptToJson(receipt))
                } else if (handoff != null) {
                    payload.put("receipt", BridgeJson.syntheticHandoffReceipt(pending, nowSec))
                    payload.put("handoff_bank", handoff.targetBank)
                }
            }
            TiyinWebAssets.RetriedTransferAction.REPORT_EXECUTED -> {
                val original = withContext(Dispatchers.IO) { ctx.core.getExecutedReceipt(pending.id) }
                    ?: throw IllegalStateException("Перевод уже выполнен. Проверьте историю операций.")
                payload.put("receipt", BridgeJson.receiptToJson(original)).put("already_submitted", true)
            }
            TiyinWebAssets.RetriedTransferAction.REPORT_HANDOFF -> {
                payload.put("receipt", BridgeJson.syntheticHandoffReceipt(pending, nowSec)).put("already_submitted", true)
            }
            TiyinWebAssets.RetriedTransferAction.IN_PROGRESS ->
                throw IllegalStateException("Перевод уже выполняется. Обновите экран через несколько секунд.")
            TiyinWebAssets.RetriedTransferAction.CLOSED ->
                throw IllegalStateException("Эта попытка перевода закрыта (${pending.status}). Начните перевод заново.")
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
            "SMART_HANDOFF" -> RailMode.SMART_HANDOFF
            else -> throw IllegalArgumentException("Неизвестный режим: $modeStr")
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
            "confirm_transfer" -> {
                val pendingTxId = context.optString("pending_tx_id", "").trim()
                if (pendingTxId.isEmpty()) throw IllegalArgumentException("pending_tx_id обязателен")
                val targetBank = context.optString("target_bank", "").trim().ifEmpty { null }
                val pending = withContext(Dispatchers.IO) { ctx.core.getPendingTx(pendingTxId) }
                if (pending.status == "EXECUTED") {
                    val original = withContext(Dispatchers.IO) { ctx.core.getExecutedReceipt(pending.id) }
                    if (original != null) {
                        val stateJson = withContext(Dispatchers.IO) { BridgeJson.buildWalletStateJson(ctx.core) }
                        return JSONObject()
                            .put("ok", true)
                            .put("kind", "TRANSFER_EXECUTED")
                            .put("summary_ru", "Перевод уже выполнен: ${Money.formatTiyinToUzs(original.amountTiyin)} → ${pending.recipientDisplay}")
                            .put("receipt", BridgeJson.receiptToJson(original))
                            .put("state", stateJson)
                    }
                }
                val (receipt, handoff) = confirmPendingTx(pending, targetBank = targetBank)
                EngineHolder.notifyVaultUpdated()
                val stateJson = withContext(Dispatchers.IO) { BridgeJson.buildWalletStateJson(ctx.core) }
                val summary = if (receipt != null) {
                    "Перевод выполнен: ${Money.formatTiyinToUzs(receipt.amountTiyin)} → ${pending.recipientDisplay}"
                } else {
                    "Подготовлен переход в ${handoff?.targetBank ?: "банк"}"
                }
                JSONObject()
                    .put("ok", true)
                    .put("kind", "TRANSFER_EXECUTED")
                    .put("summary_ru", summary)
                    .put("receipt", receipt?.let(BridgeJson::receiptToJson) ?: BridgeJson.syntheticHandoffReceipt(pending, nowSec))
                    .put("state", stateJson)
            }

            "cancel_transfer" -> {
                val pendingTxId = context.optString("pending_tx_id", "").trim()
                if (pendingTxId.isEmpty()) throw IllegalArgumentException("pending_tx_id обязателен")
                withContext(Dispatchers.IO) { ctx.core.cancelPendingTx(pendingTxId) }
                EngineHolder.notifyVaultUpdated()
                val stateJson = withContext(Dispatchers.IO) { BridgeJson.buildWalletStateJson(ctx.core) }
                JSONObject()
                    .put("ok", true)
                    .put("kind", "TRANSFER_CANCELLED")
                    .put("summary_ru", "Перевод отменён")
                    .put("state", stateJson)
            }

            "select_disambiguation_contact" -> {
                val contactId = context.optString("contact_id", "").trim()
                val amountTiyin = context.optLong("amount_tiyin", 0L)
                var sourceCardId = context.optString("source_card_id", "").trim()
                val note = context.optString("note", "").trim()
                    .ifEmpty { "Перевод по уточнённому контакту" }
                if (contactId.isEmpty() || amountTiyin <= 0L) {
                    throw IllegalArgumentException("contact_id и amount_tiyin обязательны")
                }
                val pending = withContext(Dispatchers.IO) {
                    if (sourceCardId.isEmpty()) {
                        sourceCardId = ctx.core.getWalletSnapshot().cards.firstOrNull()?.id.orEmpty()
                    }
                    ctx.core.createTransferProposalByContactId(
                        sourceCardId = sourceCardId,
                        contactId = contactId,
                        amountTiyin = amountTiyin,
                        rawSourceText = note,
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

            "confirm_schedule_bill" -> {
                val title = context.optString("title", "").trim()
                val category = context.optString("category", "Счета").trim().ifEmpty { "Счета" }
                val recipientDisplay = context.optString("recipient_display", title).trim().ifEmpty { title }
                val recipientToken = context.optString("recipient_token", "").trim()
                    .ifEmpty { "bill_${UUID.randomUUID().toString().take(8)}" }
                val amountTiyin = context.optLong("amount_tiyin", 0L)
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

    private suspend fun confirmPendingTx(
        pending: PendingTransaction,
        targetBank: String?,
    ): Pair<TransactionReceipt?, HandoffInstruction?> {
        val sigHex: String = if (pending.requiresBiometric) {
            promptBiometricSignatureHex(pending)
        } else {
            withContext(Dispatchers.IO) {
                ConfirmationSigner.ensureRegisteredWithCore(ctx.core)
                ConfirmationSigner.signPayloadHashHex(pending.payloadHash)
            }
        }

        val outcome = withContext(Dispatchers.IO) {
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
            is ConfirmTransferOutcome.DemoExecuted -> outcome.receipt to null
            is ConfirmTransferOutcome.SmartHandoff -> {
                ctx.activity.runOnUiThread {
                    PaymentHandoffLauncher.executeSmartHandoffFromInstruction(ctx.activity, outcome.instruction)
                }
                null to outcome.instruction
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
