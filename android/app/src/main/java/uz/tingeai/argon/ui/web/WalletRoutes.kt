package uz.tingeai.argon.ui.web

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import uz.tingeai.argon.EngineHolder
import uz.tingeai.argon.config.QaRuntimePolicy
import java.util.UUID

internal class WalletRoutes(private val ctx: BridgeContext) : BridgeRouteGroup {

    override fun routes(): Map<String, BridgeRouteHandler> = mapOf(
        "/api/state" to ::handleState,
        "/api/select-card" to ::handleSelectCard,
        "/api/cards" to ::handleCards,
        "/api/cards/delete" to ::handleCardsDelete,
        "/api/cards/rename" to ::handleCardsRename,
        "/api/cards/refresh" to ::handleCardsRefresh,
        "/api/topup" to ::handleTopup,
        "/api/contacts" to ::handleContacts,
        "/api/bills" to ::handleBills,
        "/api/analytics" to ::handleAnalytics,
        "/api/chat-feed" to ::handleChatFeed,
    )

    private suspend fun handleState(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        @Suppress("UNUSED_PARAMETER") body: JSONObject,
        @Suppress("UNUSED_PARAMETER") nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "GET")
        val stateObj = withContext(Dispatchers.IO) { BridgeJson.buildWalletStateJson(ctx.core) }
        return 200 to stateObj.toString()
    }

    private suspend fun handleSelectCard(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        body: JSONObject,
        @Suppress("UNUSED_PARAMETER") nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "POST")
        val cardId = body.optString("card_id", "").trim()
        if (cardId.isEmpty()) throw BridgeCodedException("REQUIRED_FIELD_MISSING", "card_id обязателен")
        val result = withContext(Dispatchers.IO) {
            val active = ctx.core.setDefaultCard(cardId)
            EngineHolder.notifyVaultUpdated()
            JSONObject()
                .put("active_card", BridgeJson.cardToJson(active))
                .put("state", BridgeJson.buildWalletStateJson(ctx.core))
        }
        return 200 to result.toString()
    }

    private suspend fun handleCards(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        body: JSONObject,
        nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "POST")
        val rawPan = body.optString("raw_pan", "").trim()
        if (rawPan.isEmpty()) throw BridgeCodedException("REQUIRED_FIELD_MISSING", "Номер карты обязателен")
        val initialBalance = body.optLong("initial_balance_tiyin", 0L).coerceAtLeast(0L)
        val isDefault = body.optBoolean("is_default", false)
        val expiryYm = body.optString("expiry_ym", "").trim().ifEmpty { null }
        val customLabel = body.optString("custom_label", "").trim().ifEmpty { null }
        val balanceSource = when {
            QaRuntimePolicy.isQaBuild() -> "QA_SIMULATED"
            initialBalance > 0L -> "LOCAL_MANUAL"
            else -> "UNAVAILABLE"
        }
        val result = withContext(Dispatchers.IO) {
            val created = ctx.core.addUserCard(rawPan, initialBalance, isDefault, nowSec)
            runCatching {
                ctx.core.setCardMetadata(created.id, customLabel, expiryYm, balanceSource)
            }
            EngineHolder.notifyVaultUpdated()
            JSONObject()
                .put("card", BridgeJson.cardToJson(created, ctx.core))
                .put("state", BridgeJson.buildWalletStateJson(ctx.core))
        }
        return 200 to result.toString()
    }

    private suspend fun handleCardsRename(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        body: JSONObject,
        @Suppress("UNUSED_PARAMETER") nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "POST")
        val cardId = body.optString("card_id", "").trim()
        val customLabel = body.optString("custom_label", "").trim()
        if (cardId.isEmpty()) throw BridgeCodedException("REQUIRED_FIELD_MISSING", "card_id обязателен")
        val result = withContext(Dispatchers.IO) {
            val renamed = ctx.core.renameUserCard(cardId, customLabel)
            EngineHolder.notifyVaultUpdated()
            JSONObject()
                .put("ok", true)
                .put("card", BridgeJson.cardToJson(renamed, ctx.core))
                .put("state", BridgeJson.buildWalletStateJson(ctx.core))
        }
        return 200 to result.toString()
    }

    private suspend fun handleCardsRefresh(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        body: JSONObject,
        @Suppress("UNUSED_PARAMETER") nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "POST")
        val cardId = body.optString("card_id", "").trim()
        if (cardId.isEmpty()) throw BridgeCodedException("REQUIRED_FIELD_MISSING", "card_id обязателен")
        val result = withContext(Dispatchers.IO) {
            val card = ctx.core.listUserCards().firstOrNull { it.id == cardId }
                ?: throw BridgeCodedException("CARD_NOT_FOUND", "Карта не найдена", 404)
            val meta = runCatching { JSONObject(ctx.core.getCardMetadataJson(cardId)) }.getOrNull()
            val source = meta?.optString("balance_source", "").takeUnless { it.isNullOrBlank() || it == "null" }
                ?: if (QaRuntimePolicy.isQaBuild()) "QA_SIMULATED" else if (card.balanceTiyin > 0L) "LOCAL_MANUAL" else "UNAVAILABLE"
            JSONObject()
                .put("ok", true)
                .put("card", BridgeJson.cardToJson(card, ctx.core))
                .put("balance_source", source)
                .put("live_bank_sync_available", false)
                .put("state", BridgeJson.buildWalletStateJson(ctx.core))
        }
        return 200 to result.toString()
    }

    private suspend fun handleCardsDelete(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        body: JSONObject,
        @Suppress("UNUSED_PARAMETER") nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "POST")
        val cardId = body.optString("card_id", "").trim()
        if (cardId.isEmpty()) throw BridgeCodedException("REQUIRED_FIELD_MISSING", "card_id обязателен")
        val result = withContext(Dispatchers.IO) {
            ctx.core.deleteUserCard(cardId)
            EngineHolder.notifyVaultUpdated()
            JSONObject()
                .put("ok", true)
                .put("state", BridgeJson.buildWalletStateJson(ctx.core))
        }
        return 200 to result.toString()
    }

    private suspend fun handleTopup(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        body: JSONObject,
        nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "POST")
        val cardId = body.optString("card_id", "").trim()
        val amountTiyin = body.optLong("amount_tiyin", 0L)
        val senderDisplay = body.optString("sender_display", "Пополнение карты").trim()
            .ifEmpty { "Пополнение карты" }
        if (cardId.isEmpty()) throw BridgeCodedException("REQUIRED_FIELD_MISSING", "card_id обязателен")
        if (amountTiyin <= 0L) throw BridgeCodedException("INVALID_AMOUNT", "Сумма пополнения должна быть > 0")
        val result = withContext(Dispatchers.IO) {
            val receipt = ctx.core.recordIncomingTransfer(cardId, senderDisplay, amountTiyin, nowSec)
            EngineHolder.notifyVaultUpdated()
            JSONObject()
                .put("receipt", BridgeJson.receiptToJson(receipt))
                .put("state", BridgeJson.buildWalletStateJson(ctx.core))
        }
        return 200 to result.toString()
    }

    private suspend fun handleContacts(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        body: JSONObject,
        nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "POST")
        val displayName = body.optString("display_name", "").trim()
        val rawCardPan = body.optString("raw_card_pan", "").trim()
        val cardToken = body.optString("card_token", "").trim()
            .ifEmpty { "tok_contact_${UUID.randomUUID().toString().take(8)}" }
        if (displayName.isEmpty() || rawCardPan.isEmpty()) {
            throw BridgeCodedException("REQUIRED_FIELD_MISSING", "Имя и номер карты контакта обязательны")
        }
        val aliasesArr = body.optJSONArray("aliases_ru")
        val aliases = buildList {
            if (aliasesArr != null) {
                for (i in 0 until aliasesArr.length()) {
                    val alias = aliasesArr.optString(i, "").trim()
                    if (alias.isNotEmpty()) add(alias)
                }
            }
            if (isEmpty()) add(displayName)
        }
        val result = withContext(Dispatchers.IO) {
            val contact = ctx.core.addContactWithAliases(
                displayName = displayName,
                rawCardPan = rawCardPan,
                cardToken = cardToken,
                aliasesRu = aliases,
                nowTs = nowSec,
            )
            EngineHolder.notifyVaultUpdated()
            JSONObject()
                .put("contact", BridgeJson.contactToJson(contact))
                .put("state", BridgeJson.buildWalletStateJson(ctx.core))
        }
        return 200 to result.toString()
    }

    private suspend fun handleBills(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        body: JSONObject,
        nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "POST")
        val title = body.optString("title", "").trim()
        val category = body.optString("category", "Коммунальные").trim().ifEmpty { "Коммунальные" }
        val recipientDisplay = body.optString("recipient_display", title).trim().ifEmpty { title }
        val recipientToken = body.optString("recipient_token", "").trim()
            .ifEmpty { "bill_${UUID.randomUUID().toString().take(8)}" }
        val amountTiyin = body.optLong("amount_tiyin", 0L)
        val dueDay = body.optInt("due_day_of_month", 15).coerceIn(1, 28)
        if (title.isEmpty() || amountTiyin <= 0L) {
            throw BridgeCodedException("INVALID_AMOUNT", "Название счёта и сумма (> 0) обязательны")
        }
        if (!QaRuntimePolicy.isSimulatedTransferAmountAllowed(amountTiyin)) {
            throw BridgeCodedException(
                "QA_TRANSFER_LIMIT_EXCEEDED",
                "В QA-сборке максимальная сумма тестового платежа — 1 000 сум",
            )
        }
        val result = withContext(Dispatchers.IO) {
            val nextDueAt = ctx.core.computeNextDueAt(dueDay, nowSec)
            val bill = ctx.core.confirmScheduleBillProposal(
                title = title,
                category = category,
                recipientDisplay = recipientDisplay,
                recipientToken = recipientToken,
                expectedAmountTiyin = amountTiyin,
                dueDayOfMonth = dueDay,
                nextDueAt = nextDueAt,
            )
            EngineHolder.notifyVaultUpdated()
            JSONObject()
                .put("bill", BridgeJson.billToJson(bill))
                .put("state", BridgeJson.buildWalletStateJson(ctx.core))
        }
        return 200 to result.toString()
    }

    private suspend fun handleAnalytics(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        @Suppress("UNUSED_PARAMETER") body: JSONObject,
        nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "GET")
        val result = withContext(Dispatchers.IO) { BridgeJson.buildAnalyticsJson(ctx.core, nowSec) }
        return 200 to result.toString()
    }

    private suspend fun handleChatFeed(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        @Suppress("UNUSED_PARAMETER") body: JSONObject,
        nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "GET")
        val res = withContext(Dispatchers.IO) {
            val cards = ctx.core.listUserCards()
            val defCard = cards.firstOrNull { it.isDefault }?.id ?: cards.firstOrNull()?.id
            if (defCard != null) {
                runCatching { ctx.core.evaluateDeterministicTriggers(defCard, nowSec) }
            }
            val items = runCatching { ctx.core.getActiveChatFeed(nowSec) }.getOrDefault(emptyList())
            val arr = JSONArray()
            items.forEach { item -> arr.put(BridgeJson.chatItemToJson(item)) }
            JSONObject().put("items", arr)
        }
        return 200 to res.toString()
    }
}
