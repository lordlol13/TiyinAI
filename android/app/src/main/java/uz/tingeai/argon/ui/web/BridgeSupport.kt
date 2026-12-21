package uz.tingeai.argon.ui.web

import android.content.SharedPreferences
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.CoroutineScope
import org.json.JSONArray
import org.json.JSONObject
import uniffi.argon_core.ArgonCoreInterface
import uniffi.argon_core.Card
import uniffi.argon_core.ChatItem
import uniffi.argon_core.CommandProposal
import uniffi.argon_core.ContactCandidate
import uniffi.argon_core.ContactRecord
import uniffi.argon_core.PendingTransaction
import uniffi.argon_core.RailMode
import uniffi.argon_core.RecurringBill
import uniffi.argon_core.SpeakerProfileInfo
import uniffi.argon_core.TransactionReceipt
import uniffi.argon_core.TransactionRecord
import uniffi.argon_core.WalletSnapshot
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal typealias BridgeRouteHandler =
    suspend (method: String, path: String, body: JSONObject, nowSec: Long) -> Pair<Int, String>

internal interface BridgeRouteGroup {
    fun routes(): Map<String, BridgeRouteHandler>
}

internal class HttpMethodException(message: String) : IllegalStateException(message)
internal class HttpNotFoundException(message: String) : IllegalStateException(message)
internal class BridgeCodedException(
    val errorCode: String,
    message: String,
    val httpStatus: Int = 400,
) : IllegalStateException(message)

internal class BridgeRequestIdElement(val reqId: String) :
    kotlin.coroutines.AbstractCoroutineContextElement(Key) {
    companion object Key : kotlin.coroutines.CoroutineContext.Key<BridgeRequestIdElement>
}

internal class BridgeContext(
    val core: ArgonCoreInterface,
    val activity: FragmentActivity,
    val scope: CoroutineScope,
    val cloudPrefs: SharedPreferences,
    val emitAiStatusEvent: () -> Unit,
    val emitVoiceEvent: (eventType: String, text: String) -> Unit,
    val onRequestPinSetup: (() -> Unit)?,
    val onLaunchNativeScanner: ((mode: String, sourceCardId: String, callback: (NativeScannerOutput) -> Unit) -> Unit)?,
    val emitAwaitingAuthEvent: (reqId: String) -> Unit = {},
)

internal object BridgeJson {
    private val TASHKENT_ZONE: ZoneId = ZoneId.of("Asia/Tashkent")
    private val SHORT_DAY_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("dd.MM", Locale.US)

    fun requireMethod(actual: String, expected: String) {
        if (actual != expected) {
            throw HttpMethodException("Expected $expected, got $actual")
        }
    }

    fun buildWalletStateJson(core: ArgonCoreInterface): JSONObject {
        val snap: WalletSnapshot = core.getWalletSnapshot()
        val railMode = runCatching { core.getRailMode() }.getOrElse { RailMode.DEMO }
        val demoMode = railMode == RailMode.DEMO

        val cardsArr = JSONArray()
        snap.cards.forEach { cardsArr.put(cardToJson(it, core)) }

        val contactsArr = JSONArray()
        snap.contacts.forEach { contactsArr.put(contactToJson(it)) }

        val txArr = JSONArray()
        snap.transactions.forEach { txArr.put(transactionToJson(it)) }

        val billsArr = JSONArray()
        snap.recurringBills.forEach { billsArr.put(billToJson(it)) }

        return JSONObject()
            .put("demo_mode", demoMode)
            .put("rail_mode", if (demoMode) "DEMO" else "SMART_HANDOFF")
            .put("privacy_context_shared", false)
            .put("total_balance_tiyin", snap.totalBalanceTiyin)
            .put("cards", cardsArr)
            .put("contacts", contactsArr)
            .put("transactions", txArr)
            .put("recurring_bills", billsArr)
    }

    fun buildAnalyticsJson(core: ArgonCoreInterface, nowSec: Long): JSONObject {
        val categories = core.getMonthlySpendByCategory(nowSec)
        val snap = core.getWalletSnapshot()

        val catArr = JSONArray()
        categories.forEach { item ->
            catArr.put(
                JSONObject()
                    .put("category", item.category)
                    .put("total_amount_tiyin", item.totalAmountTiyin)
                    .put("tx_count", item.txCount),
            )
        }

        var totalIncomeTiyin = 0L
        var totalSpendTiyin = 0L
        snap.transactions.forEach { tx ->
            if (tx.direction.uppercase(Locale.ROOT) == "INFLOW") {
                totalIncomeTiyin += tx.amountTiyin
            } else {
                totalSpendTiyin += tx.amountTiyin
            }
        }

        val today = Instant.ofEpochSecond(nowSec).atZone(TASHKENT_ZONE).toLocalDate()
        val bucketSums = LinkedHashMap<String, Long>()
        val bucketLabels = ArrayList<Pair<String, String>>()
        for (offset in 6 downTo 0) {
            val day = today.minusDays(offset.toLong())
            val key = day.toString()
            bucketSums[key] = 0L
            bucketLabels.add(key to day.format(SHORT_DAY_FORMATTER))
        }
        snap.transactions.forEach { tx ->
            if (tx.direction.uppercase(Locale.ROOT) != "INFLOW") {
                val txDayKey = Instant.ofEpochSecond(tx.occurredAt)
                    .atZone(TASHKENT_ZONE)
                    .toLocalDate()
                    .toString()
                if (bucketSums.containsKey(txDayKey)) {
                    bucketSums[txDayKey] = (bucketSums[txDayKey] ?: 0L) + tx.amountTiyin
                }
            }
        }
        val weeklyArr = JSONArray()
        bucketLabels.forEach { (key, label) ->
            weeklyArr.put(
                JSONObject()
                    .put("id", key)
                    .put("label", label)
                    .put("amount_tiyin", bucketSums[key] ?: 0L),
            )
        }

        return JSONObject()
            .put("categories", catArr)
            .put("total_income_tiyin", totalIncomeTiyin)
            .put("total_spend_tiyin", totalSpendTiyin)
            .put("weekly_spend", weeklyArr)
    }

    fun commandProposalToJson(proposal: CommandProposal): JSONObject =
        when (proposal) {
            is CommandProposal.PaymentProposed -> JSONObject()
                .put("kind", "PENDING_PAYMENT")
                .put("summary_ru", proposal.summaryRu)
                .put("pending_tx", pendingTxToJson(proposal.pendingTx))

            is CommandProposal.SpendSummary -> JSONObject()
                .put("kind", "SPEND_REPORT")
                .put("summary_ru", proposal.summaryRu)
                .put("category", proposal.category)
                .put("total_amount_tiyin", proposal.totalAmountTiyin)

            is CommandProposal.Disambiguation -> {
                val cands = JSONArray()
                proposal.candidates.forEach { cands.put(candidateToJson(it)) }
                JSONObject()
                    .put("kind", "DISAMBIGUATION")
                    .put(
                        "summary_ru",
                        "Найдено несколько получателей по запросу «${proposal.alias}». Выберите нужного:",
                    )
                    .put("alias", proposal.alias)
                    .put("candidates", cands)
                    .put("amount_tiyin", proposal.amountTiyin)
            }

            is CommandProposal.BillScheduleProposed -> JSONObject()
                .put("kind", "BILL_SCHEDULE")
                .put("summary_ru", proposal.summaryRu)
                .put("title", proposal.title)
                .put("category", proposal.category)
                .put("recipient_display", proposal.recipientDisplay)
                .put("recipient_token", proposal.recipientToken)
                .put("due_day_of_month", proposal.dueDayOfMonth)
                .put("amount_tiyin", proposal.amountTiyin)

            is CommandProposal.NeedsClarification -> JSONObject()
                .put("kind", "NEEDS_CLARIFICATION")
                .put("reason", proposal.reason.name)
                .put("summary_ru", proposal.questionRu)
        }

    fun cardToJson(card: Card, core: ArgonCoreInterface? = null): JSONObject {
        val obj = JSONObject()
            .put("id", card.id)
            .put("pan_masked", card.panMasked)
            .put("card_last4", card.cardLast4)
            .put("network", TiyinWebAssets.cardNetworkToWire(card.network))
            .put("issuer_name", card.issuerName ?: JSONObject.NULL)
            .put("balance_tiyin", card.balanceTiyin)
            .put("is_default", card.isDefault)
        if (core != null) {
            val meta = runCatching { JSONObject(core.getCardMetadataJson(card.id)) }.getOrNull()
            if (meta != null) {
                obj.put("custom_label", if (meta.isNull("custom_label")) JSONObject.NULL else meta.optString("custom_label"))
                obj.put("expiry_ym", if (meta.isNull("expiry_ym")) JSONObject.NULL else meta.optString("expiry_ym"))
                obj.put("balance_source", if (meta.isNull("balance_source")) JSONObject.NULL else meta.optString("balance_source"))
            }
        }
        return obj
    }

    fun contactToJson(contact: ContactRecord): JSONObject =
        JSONObject()
            .put("id", contact.id)
            .put("display_name", contact.displayName)
            .put("card_pan_masked", contact.cardPanMasked)
            .put("card_token", contact.cardToken)
            .put("network", TiyinWebAssets.cardNetworkToWire(contact.network))
            .put("aliases_ru", JSONArray(contact.aliasesRu))

    fun candidateToJson(c: ContactCandidate): JSONObject =
        JSONObject()
            .put("contact_id", c.contactId)
            .put("display_name", c.displayName)
            .put("card_pan_masked", c.cardPanMasked)
            .put("network", TiyinWebAssets.cardNetworkToWire(c.network))

    fun transactionToJson(tx: TransactionRecord): JSONObject =
        JSONObject()
            .put("id", tx.id)
            .put("card_last4", tx.cardLast4)
            .put("direction", tx.direction)
            .put("amount_tiyin", tx.amountTiyin)
            .put("currency", tx.currency)
            .put("category", tx.category)
            .put("merchant_or_recipient", tx.merchantOrRecipient)
            .put("status", tx.status)
            .put("occurred_at", tx.occurredAt)

    fun billToJson(bill: RecurringBill): JSONObject =
        JSONObject()
            .put("id", bill.id)
            .put("title", bill.title)
            .put("category", bill.category)
            .put("recipient_display", bill.recipientDisplay)
            .put("recipient_token", bill.recipientToken)
            .put("expected_amount_tiyin", bill.expectedAmountTiyin)
            .put("due_day_of_month", bill.dueDayOfMonth)
            .put("next_due_at", bill.nextDueAt)
            .put("last_paid_at", bill.lastPaidAt ?: JSONObject.NULL)

    fun pendingTxToJson(p: PendingTransaction): JSONObject =
        JSONObject()
            .put("id", p.id)
            .put("source_origin", p.sourceOrigin)
            .put("source_card_id", p.sourceCardId)
            .put("recipient_contact_id", p.recipientContactId ?: JSONObject.NULL)
            .put("recipient_display", p.recipientDisplay)
            .put("recipient_token", p.recipientToken)
            .put("amount_tiyin", p.amountTiyin)
            .put("currency", p.currency)
            .put("requires_biometric", p.requiresBiometric)
            .put("payload_hash", p.payloadHash)
            .put("status", p.status)
            .put("created_at", p.createdAt)
            .put("expires_at", p.expiresAt)

    fun receiptToJson(r: TransactionReceipt): JSONObject =
        JSONObject()
            .put("transaction_id", r.transactionId)
            .put("pending_tx_id", r.pendingTxId)
            .put("amount_tiyin", r.amountTiyin)
            .put("new_balance_tiyin", r.newBalanceTiyin)
            .put("executed_at", r.executedAt)

    fun syntheticHandoffReceipt(pending: PendingTransaction, nowSec: Long): JSONObject =
        JSONObject()
            .put("transaction_id", "handoff_${pending.id}")
            .put("pending_tx_id", pending.id)
            .put("amount_tiyin", pending.amountTiyin)
            .put("new_balance_tiyin", 0L)
            .put("executed_at", nowSec)

    fun chatItemToJson(item: ChatItem): JSONObject =
        JSONObject()
            .put("id", item.id)
            .put("role", item.role)
            .put("trigger_kind", item.triggerKind ?: JSONObject.NULL)
            .put("body_text", item.bodyText)
            .put("status", item.status)
            .put("pending_tx_id", item.pendingTxId ?: JSONObject.NULL)
            .put("created_at", item.createdAt)

    fun speakerProfileToJson(profile: SpeakerProfileInfo): JSONObject =
        JSONObject()
            .put("model_id", profile.modelId)
            .put("dim", profile.dim.toInt())
            .put("samples", profile.samples.toInt())
            .put("threshold", profile.threshold.toDouble())
            .put("created_at", profile.createdAt)
}
