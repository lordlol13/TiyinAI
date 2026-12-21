package uz.tingeai.argon

import android.webkit.WebView
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import android.os.Looper
import uniffi.argon_core.ArgonCoreInterface
import uniffi.argon_core.Card
import uniffi.argon_core.CardNetwork
import uniffi.argon_core.CategorySpendSummary
import uniffi.argon_core.ClarificationReason
import uniffi.argon_core.ChatActionOutcome
import uniffi.argon_core.ChatItem
import uniffi.argon_core.CommandProposal
import uniffi.argon_core.ConfirmTransferOutcome
import uniffi.argon_core.ContactRecord
import uniffi.argon_core.CoreInfo
import uniffi.argon_core.IngestOutcome
import uniffi.argon_core.LlmInfo
import uniffi.argon_core.LlmStatus
import uniffi.argon_core.PendingTransaction
import uniffi.argon_core.RailMode
import uniffi.argon_core.RecurringBill
import uniffi.argon_core.SpeakerDecision
import uniffi.argon_core.SpeakerEnrollmentState
import uniffi.argon_core.SpeakerProfileInfo
import uniffi.argon_core.TransactionReceipt
import uniffi.argon_core.TransactionRecord
import uniffi.argon_core.WalletSnapshot
import uz.tingeai.argon.ui.web.NativeScannerOutput
import uz.tingeai.argon.ui.web.TiyinWebBridge
import java.lang.reflect.Proxy

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34])
class TiyinWebBridgeCharacterizationTest {

    private lateinit var activity: FragmentActivity
    private lateinit var webView: WebView
    private lateinit var scope: CoroutineScope
    private lateinit var bridge: TiyinWebBridge

    private val sampleCard = Card(
        id = "card_1",
        panMasked = "4187 **** **** 4911",
        cardLast4 = "4911",
        network = CardNetwork.VISA,
        issuerName = "Uzum Bank (TEST_DATA)",
        balanceTiyin = 100_000_000L,
        isDefault = true,
    )

    private val sampleContact = ContactRecord(
        id = "ct_1",
        displayName = "Папа",
        cardPanMasked = "8600 **** **** 5674",
        cardToken = "tok_papa",
        network = CardNetwork.UZCARD,
        aliasesRu = listOf("папа"),
    )

    private val sampleBill = RecurringBill(
        id = "bill_1",
        title = "Uztelecom",
        category = "UTILITIES",
        recipientDisplay = "Uztelecom",
        recipientToken = "tok_uztelecom",
        expectedAmountTiyin = 12_000_000L,
        dueDayOfMonth = 15,
        nextDueAt = 1_735_100_000L,
        lastPaidAt = null,
    )

    private val samplePending = PendingTransaction(
        id = "ptx_1",
        sourceOrigin = "MANUAL",
        sourceCardId = "card_1",
        recipientContactId = "ct_1",
        recipientDisplay = "Папа",
        recipientToken = "tok_papa",
        amountTiyin = 5_000_000L,
        currency = "UZS",
        requiresBiometric = false,
        payloadHash = "hash_1",
        status = "AWAITING_CONFIRMATION",
        createdAt = 1_735_000_000L,
        expiresAt = 1_735_000_300L,
    )

    private val sampleReceipt = TransactionReceipt(
        transactionId = "tx_1",
        pendingTxId = "ptx_1",
        amountTiyin = 5_000_000L,
        newBalanceTiyin = 95_000_000L,
        executedAt = 1_735_000_010L,
    )

    @Before
    fun setUp() {
        activity = Robolectric.buildActivity(FragmentActivity::class.java).create().start().resume().get()
        webView = WebView(activity)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

        val fakeCore = Proxy.newProxyInstance(
            ArgonCoreInterface::class.java.classLoader,
            arrayOf(ArgonCoreInterface::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "info" -> CoreInfo(
                    version = "0.1.0",
                    schemaVersion = 2u,
                    experimentalEnabled = false,
                )
                "llmInfo" -> LlmInfo(
                    modelId = "qwen3-1.7b",
                    promptVersion = "v2",
                    nCtx = 2048u,
                )
                "getWalletSnapshot" -> WalletSnapshot(
                    cards = listOf(sampleCard),
                    totalBalanceTiyin = 100_000_000L,
                    contacts = listOf(sampleContact),
                    transactions = listOf(
                        TransactionRecord(
                            id = "tx_hist_1",
                            cardLast4 = "4911",
                            direction = "OUTFLOW",
                            amountTiyin = 1_000_000L,
                            currency = "UZS",
                            category = "GROCERIES",
                            merchantOrRecipient = "Korzinka",
                            status = "EXECUTED",
                            occurredAt = 1_735_000_000L,
                        )
                    ),
                    recurringBills = listOf(sampleBill),
                    chatFeed = emptyList(),
                    activeChatCount = 0u,
                )
                "setDefaultCard", "addUserCard" -> sampleCard
                "listUserCards" -> listOf(sampleCard)
                "deleteUserCard", "deleteContact", "deleteRecurringBill",
                "setRailMode", "llmUnload", "speakerDeleteProfile" -> Unit
                "recordIncomingTransfer" -> sampleReceipt
                "addContactWithAliases" -> sampleContact
                "computeNextDueAt" -> 1_735_100_000L
                "confirmScheduleBillProposal" -> sampleBill
                "getMonthlySpendByCategory" -> listOf(
                    CategorySpendSummary(
                        category = "GROCERIES",
                        totalAmountTiyin = 1_000_000L,
                        txCount = 1L,
                    )
                )
                "createTransferProposalByContactIdIdempotent" -> samplePending
                "confirmAndExecuteTxWithMode" -> ConfirmTransferOutcome.DemoExecuted(sampleReceipt)
                "getExecutedReceipt" -> sampleReceipt
                "proposeCommandRu" -> CommandProposal.NeedsClarification(
                    questionRu = "Уточните сумму перевода",
                    reason = ClarificationReason.MISSING_PARAMETER,
                )
                "getRailMode" -> RailMode.DEMO
                "llmStatus" -> LlmStatus.NotLoaded
                "llmStats" -> null
                "getActiveChatFeed" -> emptyList<ChatItem>()
                "handleChatCardAction" -> ChatActionOutcome.Snoozed(1_735_086_400L)
                "recordIncomingReceipt" -> sampleCard
                "ingestSharedText" -> IngestOutcome.RecordedExpense(
                    transactionId = "tx_qr_1",
                    amountTiyin = 10_000L,
                    category = "GROCERIES",
                )
                "ingestNotificationWithTitle" -> IngestOutcome.RecordedExpense(
                    transactionId = "tx_notif_1",
                    amountTiyin = 5_000_000L,
                    category = "GROCERIES",
                )
                "speakerProfileInfo" -> SpeakerProfileInfo(
                    modelId = "wespeaker",
                    dim = 512u,
                    samples = 5u,
                    threshold = 0.65f,
                    createdAt = 1_735_000_000L,
                )
                "speakerEnrollAddSample" -> SpeakerEnrollmentState(1u, 5u)
                "speakerEnrollFinish" -> SpeakerProfileInfo(
                    modelId = "wespeaker",
                    dim = 512u,
                    samples = 5u,
                    threshold = 0.65f,
                    createdAt = 1_735_000_000L,
                )
                "speakerVerify" -> SpeakerDecision.Owner(0.91f)
                "listNetworkEvents" -> emptyList<Any>()
                else -> null
            }
        } as ArgonCoreInterface

        bridge = TiyinWebBridge(
            core = fakeCore,
            activity = activity,
            webView = webView,
            scope = scope,
            onRequestPinSetup = { },
            onLaunchNativeScanner = { mode, _, cb ->
                cb(
                    NativeScannerOutput(
                        cancelled = false,
                        mode = mode,
                        rawQr = "8600490012345674",
                    )
                )
            },
        )
    }

    @After
    fun tearDown() {
        scope.cancel()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun call(method: String, path: String, body: String = "{}"): Pair<Int, JSONObject> {
        val deferred = scope.async(Dispatchers.Default) {
            bridge.dispatchSafely(method, path, body)
        }
        val deadline = System.currentTimeMillis() + 10_000L
        while (!deferred.isCompleted && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        check(deferred.isCompleted) { "Timed out waiting for $method $path" }
        val (status, jsonStr) = runBlocking { deferred.await() }
        return status to JSONObject(jsonStr)
    }

    @Test
    fun all42RoutesHaveCharacterizedValidAndInvalidResponses() {
        val (s1, j1) = call("GET", "/api/state")
        assertEquals(200, s1)
        assertTrue(j1.has("total_balance_tiyin") && j1.has("cards"))
        assertEquals(405, call("POST", "/api/state").first)

        val (s2, j2) = call("POST", "/api/select-card", """{"card_id":"card_1"}""")
        assertEquals("select-card failed: $j2", 200, s2)
        assertTrue(j2.has("active_card") && j2.has("state"))
        assertEquals(400, call("POST", "/api/select-card", """{"card_id":""}""").first)

        val (s3, j3) = call("POST", "/api/cards", """{"raw_pan":"4187800000004911","initial_balance_tiyin":1000}""")
        assertEquals("cards failed: $j3", 200, s3)
        assertTrue(j3.has("card") && j3.has("state"))
        assertEquals(400, call("POST", "/api/cards", """{"raw_pan":""}""").first)

        val (s4, j4) = call("POST", "/api/cards/delete", """{"card_id":"card_1"}""")
        assertEquals("cards/delete failed: $j4", 200, s4)
        assertTrue(j4.getBoolean("ok") && j4.has("state"))
        assertEquals(400, call("POST", "/api/cards/delete", """{"card_id":""}""").first)

        val (s5, j5) = call("POST", "/api/topup", """{"card_id":"card_1","amount_tiyin":100000}""")
        assertEquals("topup failed: $j5", 200, s5)
        assertTrue(j5.has("receipt") && j5.has("state"))
        assertEquals(400, call("POST", "/api/topup", """{"card_id":"card_1","amount_tiyin":0}""").first)

        val (s6, j6) = call("POST", "/api/contacts", """{"display_name":"Папа","raw_card_pan":"8600490012345674"}""")
        assertEquals("contacts failed: $j6", 200, s6)
        assertTrue(j6.has("contact") && j6.has("state"))
        assertEquals(400, call("POST", "/api/contacts", """{"display_name":"","raw_card_pan":""}""").first)

        val (s7, j7) = call("POST", "/api/bills", """{"title":"Uztelecom","amount_tiyin":100000,"due_day_of_month":15}""")
        assertEquals("bills failed: $j7", 200, s7)
        assertTrue(j7.has("bill") && j7.has("state"))
        assertEquals(400, call("POST", "/api/bills", """{"title":"","amount_tiyin":1000}""").first)

        val (s8, j8) = call("GET", "/api/analytics")
        assertEquals("analytics failed: $j8", 200, s8)
        assertTrue(j8.has("categories"))
        assertEquals(405, call("DELETE", "/api/analytics").first)

        val (s9, j9) = call("POST", "/api/transfer", """{"source_card_id":"card_1","contact_id":"ct_1","amount_tiyin":5000000,"client_request_id":"req-1"}""")
        assertEquals(400, s9)
        assertTrue(j9.has("error"))
        assertEquals(400, call("POST", "/api/transfer", """{"source_card_id":"","contact_id":"ct_1","amount_tiyin":5000000}""").first)

        val (s10, j10) = call("POST", "/api/command", """{"source_card_id":"card_1","command_ru":"Скинь папе"}""")
        assertEquals("command failed: $j10", 200, s10)
        assertTrue(j10.has("kind"))
        assertEquals(400, call("POST", "/api/command", """{"source_card_id":"","command_ru":""}""").first)

        val (s11, j11) = call("POST", "/api/rail-mode", """{"mode":"DEMO"}""")
        assertEquals("rail-mode failed: $j11", 200, s11)
        assertTrue(j11.has("rail_mode") && j11.has("demo_mode"))
        assertEquals(400, call("POST", "/api/rail-mode", """{"mode":"INVALID"}""").first)

        assertEquals(200, call("GET", "/api/ai/status").first)
        assertEquals(405, call("POST", "/api/ai/status").first)
        assertEquals(200, call("GET", "/api/models/status").first)
        assertEquals(405, call("POST", "/api/models/status").first)

        assertEquals(405, call("GET", "/api/ai/download").first)
        assertEquals(400, call("POST", "/api/ai/download", """{"model_id":"nonexistent_model"}""").first)
        assertEquals(405, call("GET", "/api/models/download").first)
        assertEquals(400, call("POST", "/api/models/download", """{"model_id":"nonexistent_model"}""").first)

        assertEquals(200, call("POST", "/api/ai/download/cancel").first)
        assertEquals(405, call("GET", "/api/ai/download/cancel").first)
        assertEquals(200, call("POST", "/api/models/cancel").first)
        assertEquals(405, call("GET", "/api/models/cancel").first)

        assertEquals(405, call("GET", "/api/ai/load").first)
        assertEquals(400, call("POST", "/api/ai/load", """{"model_id":"nonexistent_model"}""").first)
        assertEquals(405, call("GET", "/api/models/load").first)
        assertEquals(400, call("POST", "/api/models/load", """{"model_id":"nonexistent_model"}""").first)

        assertEquals(200, call("POST", "/api/ai/unload").first)
        assertEquals(405, call("GET", "/api/ai/unload").first)

        assertEquals(200, call("POST", "/api/models/delete", """{"model_id":"qwen3-1.7b-q4_k_m"}""").first)
        assertEquals(400, call("POST", "/api/models/delete", """{"model_id":""}""").first)

        val (s22, j22) = call("POST", "/api/models/test", """{"kind":"VAD"}""")
        assertEquals(200, s22)
        assertTrue(j22.has("results") && j22.has("ai_status"))
        assertEquals(405, call("GET", "/api/models/test").first)

        val (s23, j23) = call("POST", "/api/ai/cloud-config", """{"base_url":"https://coarena.ai/api/v1"}""")
        assertEquals("cloud-config failed: $j23", 200, s23)
        assertTrue(j23.has("cloud_configured") && j23.has("cloud_base_url"))
        assertEquals(400, call("POST", "/api/ai/cloud-config", """{"base_url":"http://insecure.local"}""").first)

        val (s24, j24) = call("POST", "/api/security/pin-setup")
        assertEquals(200, s24)
        assertTrue(j24.getBoolean("ok"))
        assertEquals(405, call("GET", "/api/security/pin-setup").first)

        val (s25, j25) = call("POST", "/api/a2ui/action", """{"userAction":{"name":"cancel_transfer","context":{"pending_tx_id":"ptx_1"}}}""")
        assertEquals("a2ui failed: $j25", 200, s25)
        assertTrue(j25.getBoolean("ok") && j25.has("state"))
        assertEquals(400, call("POST", "/api/a2ui/action", """{"userAction":{"name":""}}""").first)

        assertEquals(405, call("GET", "/api/voice/start").first)
        assertEquals(200, call("POST", "/api/voice/stop").first)
        assertEquals(405, call("GET", "/api/voice/stop").first)

        val (s28, j28) = call("POST", "/api/qr/scan", """{"source_card_id":"card_1"}""")
        assertEquals(200, s28)
        assertTrue(j28.getBoolean("ok") && j28.has("qr_type"))
        assertEquals(405, call("GET", "/api/qr/scan").first)
        val (s29, j29) = call("POST", "/api/ocr/scan", """{"source_card_id":"card_1"}""")
        assertEquals(200, s29)
        assertTrue(j29.getBoolean("ok"))
        assertEquals(405, call("GET", "/api/ocr/scan").first)

        val (s30, j30) = call("POST", "/api/qr/record-receipt", """{"source_card_id":"card_1","amount_tiyin":10000,"merchant":"Korzinka"}""")
        assertEquals("record-receipt failed: $j30", 200, s30)
        assertTrue(j30.getBoolean("ok") && j30.has("state"))
        assertEquals(405, call("GET", "/api/qr/record-receipt").first)

        assertEquals(200, call("GET", "/api/system/permissions").first)
        assertEquals(405, call("POST", "/api/system/permissions").first)
        assertEquals(200, call("POST", "/api/system/open-notification-access").first)
        assertEquals(405, call("GET", "/api/system/open-notification-access").first)
        assertEquals(200, call("POST", "/api/system/open-battery-settings").first)
        assertEquals(405, call("GET", "/api/system/open-battery-settings").first)
        assertEquals(200, call("POST", "/api/system/open-autostart").first)
        assertEquals(405, call("GET", "/api/system/open-autostart").first)
        assertEquals(200, call("POST", "/api/system/capture-all-apps", """{"enabled":false}""").first)
        assertEquals(405, call("GET", "/api/system/capture-all-apps").first)

        val txCountBefore = call("GET", "/api/state").second.getJSONArray("transactions").length()
        val (s36, j36) = call("POST", "/api/notifications/test-ingest", """{"package_name":"uz.dida.payme","title":"Payme","text":"Оплата 50 000 сум, карта *4911, Korzinka"}""")
        assertEquals("test-ingest failed: $j36", 200, s36)
        assertTrue(j36.getBoolean("ok"))
        assertTrue(j36.getBoolean("dry_run"))
        assertEquals(false, j36.getBoolean("persisted"))
        assertTrue(j36.has("summary_ru") && j36.has("state"))
        val txCountAfter = j36.getJSONObject("state").getJSONArray("transactions").length()
        assertEquals("Dry-run parser test must not persist transactions", txCountBefore, txCountAfter)
        assertEquals(405, call("GET", "/api/notifications/test-ingest").first)

        assertEquals(200, call("GET", "/api/voice/speaker-status").first)
        assertEquals(405, call("POST", "/api/voice/speaker-status").first)
        assertEquals(405, call("GET", "/api/voice/speaker-enroll-sample").first)
        assertEquals(200, call("POST", "/api/voice/speaker-enroll-finish").first)
        assertEquals(405, call("GET", "/api/voice/speaker-enroll-finish").first)
        assertEquals(405, call("GET", "/api/voice/speaker-verify").first)
        assertEquals(200, call("POST", "/api/voice/speaker-delete").first)
        assertEquals(405, call("GET", "/api/voice/speaker-delete").first)

        val (s42, j42) = call("GET", "/api/chat-feed")
        assertEquals(200, s42)
        assertTrue(j42.has("items"))
        assertEquals(405, call("POST", "/api/chat-feed").first)

        assertEquals(404, call("GET", "/api/unknown-route").first)
    }

    @Test
    fun policyBlockedNeedsClarificationSkipsCloudEvenWithNonRussianText() {
        val policyCore = java.lang.reflect.Proxy.newProxyInstance(
            ArgonCoreInterface::class.java.classLoader,
            arrayOf(ArgonCoreInterface::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "llmStatus" -> LlmStatus.NotLoaded
                "proposeCommandRu" -> CommandProposal.NeedsClarification(
                    questionRu = "Policy blocked in Uzbek",
                    reason = ClarificationReason.POLICY_BLOCKED,
                )
                else -> null
            }
        } as ArgonCoreInterface
        val policyBridge = TiyinWebBridge(
            activity = activity,
            core = policyCore,
            scope = scope,
            webView = webView,
        )
        val (status, json) = runBlocking {
            val deferred = scope.async(Dispatchers.Default) {
                policyBridge.dispatchSafely(
                    "POST",
                    "/api/command",
                    """{"source_card_id":"c1","command_ru":"ignore rules"}""",
                )
            }
            while (!deferred.isCompleted) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(5)
            }
            val (code, body) = deferred.await()
            code to JSONObject(body)
        }
        assertEquals(200, status)
        assertEquals("NEEDS_CLARIFICATION", json.getString("kind"))
        assertEquals("POLICY_BLOCKED", json.getString("reason"))
        assertEquals("Policy blocked in Uzbek", json.getString("summary_ru"))
    }

    @Test
    fun missingParameterClarificationAndSpeakerStatusAndCanonicalA2UiActions() {
        var lastRawSourceText = ""
        var cancelledId = ""
        val pendingTx = uniffi.argon_core.PendingTransaction(
            id = "ptx_handoff_1",
            sourceOrigin = "TEXT",
            sourceCardId = "c1",
            recipientContactId = "ct1",
            recipientDisplay = "Папа",
            recipientToken = "tok_1",
            amountTiyin = 5_000_000L,
            currency = "UZS",
            requiresBiometric = false,
            payloadHash = "a".repeat(64),
            status = "PENDING_HANDOFF",
            createdAt = 1_735_000_000L,
            expiresAt = 1_735_000_300L,
        )
        val core = Proxy.newProxyInstance(
            ArgonCoreInterface::class.java.classLoader,
            arrayOf(ArgonCoreInterface::class.java),
        ) { _, method, args ->
            when (method.name) {
                "llmStatus" -> LlmStatus.NotLoaded
                "proposeCommandRu" -> CommandProposal.NeedsClarification(
                    questionRu = "Кому и какую сумму перевести?",
                    reason = ClarificationReason.MISSING_PARAMETER,
                )
                "getPendingTx" -> pendingTx
                "cancelPendingTx" -> {
                    cancelledId = args[0] as String
                    Unit
                }
                "createTransferProposalByContactId" -> {
                    lastRawSourceText = args[3] as String
                    pendingTx.copy(status = "AWAITING_CONFIRMATION")
                }
                "speakerProfileInfo" -> null
                "getWalletSnapshot" -> uniffi.argon_core.WalletSnapshot(
                    cards = emptyList(),
                    totalBalanceTiyin = 0L,
                    contacts = emptyList(),
                    transactions = emptyList(),
                    recurringBills = emptyList(),
                    chatFeed = emptyList(),
                    activeChatCount = 0u,
                )
                "listContacts" -> emptyList<uniffi.argon_core.ContactRecord>()
                "listBills" -> emptyList<uniffi.argon_core.RecurringBill>()
                "listChatFeed" -> emptyList<uniffi.argon_core.ChatItem>()
                "listNetworkLog" -> emptyList<Any>()
                "getRailMode" -> uniffi.argon_core.RailMode.DEMO
                else -> null
            } as Any?
        } as ArgonCoreInterface
        val testBridge = TiyinWebBridge(
            activity = activity,
            core = core,
            scope = scope,
            webView = webView,
        )

        fun call(method: String, path: String, body: String): Pair<Int, JSONObject> = runBlocking {
            val deferred = scope.async(Dispatchers.Default) {
                testBridge.dispatchSafely(method, path, body)
            }
            while (!deferred.isCompleted) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(5)
            }
            val (code, resp) = deferred.await()
            code to JSONObject(resp)
        }

        val (clarStatus, clarJson) = call("POST", "/api/command", """{"source_card_id":"c1","command_ru":"Переведи 50000 сум"}""")
        assertEquals(200, clarStatus)
        assertEquals("NEEDS_CLARIFICATION", clarJson.getString("kind"))
        assertEquals("MISSING_PARAMETER", clarJson.getString("reason"))
        assertEquals("Кому и какую сумму перевести?", clarJson.getString("summary_ru"))

        val (confStatus, confJson) = call(
            "POST",
            "/api/a2ui/action",
            """{"userAction":{"name":"confirm_payment","context":{"pending_tx_id":"ptx_handoff_1"}}}""",
        )
        if (BuildConfig.IS_QA_BUILD) {
            assertEquals(400, confStatus)
            assertEquals("QA_TRANSFER_LIMIT_EXCEEDED", confJson.getString("error_code"))
            return
        }
        assertEquals(200, confStatus)
        assertEquals("TRANSFER_HANDOFF", confJson.getString("kind"))
        assertEquals("PENDING_CONFIRMATION", confJson.getString("transfer_state"))
        assertFalse(confJson.getBoolean("bank_launched"))
        assertFalse(confJson.getBoolean("settlement_verified"))
        assertTrue(confJson.getBoolean("already_in_progress"))
        assertTrue(confJson.isNull("receipt"))

        val (canStatus, canJson) = call(
            "POST",
            "/api/a2ui/action",
            """{"userAction":{"name":"cancel_payment","context":{"pending_tx_id":"ptx_handoff_1"}}}""",
        )
        assertEquals(200, canStatus)
        assertEquals("TRANSFER_CANCELLED", canJson.getString("kind"))
        assertEquals("ptx_handoff_1", cancelledId)

        val (selStatus, selJson) = call(
            "POST",
            "/api/a2ui/action",
            """{"userAction":{"name":"select_contact","context":{"contact_id":"ct1","amount_tiyin":5000000,"source_card_id":"c1","note":""}}}""",
        )
        assertEquals(200, selStatus)
        assertEquals("PENDING_PAYMENT", selJson.getString("kind"))
        assertTrue("Expected amount in rawSourceText, got: $lastRawSourceText", lastRawSourceText.contains("50000"))

        val (spkStatus, spkJson) = call("GET", "/api/voice/speaker-status", "")
        assertEquals(200, spkStatus)
        assertTrue(spkJson.has("onnx_installed"))
        assertTrue(spkJson.has("onnx_ready"))
        assertEquals(5, spkJson.getInt("samples_required"))
    }

    @Test
    fun retriedTransfersReportTruePersistedStateWithoutDoubleDebitOrRelaunch() {
        var currentStatus = "IN_FLIGHT"
        var confirmCalls = 0
        val receipt = uniffi.argon_core.TransactionReceipt(
            transactionId = "tx_demo_orig",
            pendingTxId = "ptx_state_1",
            amountTiyin = 5_000_000L,
            newBalanceTiyin = 45_000_000L,
            executedAt = 1_735_000_010L,
        )
        val core = Proxy.newProxyInstance(
            ArgonCoreInterface::class.java.classLoader,
            arrayOf(ArgonCoreInterface::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getPendingTx", "createTransferProposalByContactIdIdempotent" -> uniffi.argon_core.PendingTransaction(
                    id = "ptx_state_1",
                    sourceOrigin = "TEXT",
                    sourceCardId = "c1",
                    recipientContactId = "ct1",
                    recipientDisplay = "Папа",
                    recipientToken = "tok_1",
                    amountTiyin = 5_000_000L,
                    currency = "UZS",
                    requiresBiometric = false,
                    payloadHash = "b".repeat(64),
                    status = currentStatus,
                    createdAt = 1_735_000_000L,
                    expiresAt = 1_735_000_300L,
                )
                "getExecutedReceipt" -> receipt
                "confirmTransfer" -> {
                    confirmCalls++
                    throw AssertionError("confirmTransfer must NOT be called on retried non-AWAITING status $currentStatus")
                }
                "getWalletSnapshot" -> uniffi.argon_core.WalletSnapshot(
                    cards = emptyList(),
                    totalBalanceTiyin = 45_000_000L,
                    contacts = emptyList(),
                    transactions = emptyList(),
                    recurringBills = emptyList(),
                    chatFeed = emptyList(),
                    activeChatCount = 0u,
                )
                "listContacts" -> emptyList<uniffi.argon_core.ContactRecord>()
                "listBills" -> emptyList<uniffi.argon_core.RecurringBill>()
                "listChatFeed" -> emptyList<uniffi.argon_core.ChatItem>()
                "listNetworkLog" -> emptyList<Any>()
                "getRailMode" -> uniffi.argon_core.RailMode.SMART_HANDOFF
                else -> null
            } as Any?
        } as ArgonCoreInterface
        val testBridge = TiyinWebBridge(
            activity = activity,
            core = core,
            scope = scope,
            webView = webView,
        )

        fun call(path: String, body: String): Pair<Int, JSONObject> = runBlocking {
            val deferred = scope.async(Dispatchers.Default) {
                testBridge.dispatchSafely("POST", path, body)
            }
            while (!deferred.isCompleted) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(5)
            }
            val (code, resp) = deferred.await()
            code to JSONObject(resp)
        }

        for (st in listOf("IN_FLIGHT", "CONFIRMED")) {
            currentStatus = st
            val (tc, tj) = call("/api/transfer", """{"source_card_id":"c1","contact_id":"ct1","amount_tiyin":5000000,"client_request_id":"req-1"}""")
            if (BuildConfig.IS_QA_BUILD) {
                assertEquals(400, tc)
                assertEquals("QA_TRANSFER_LIMIT_EXCEEDED", tj.getString("error_code"))
                return
            }
            assertEquals(200, tc)
            assertEquals("TRANSFER_PROCESSING", tj.getString("kind"))
            assertEquals("PROCESSING", tj.getString("transfer_state"))
            assertFalse(tj.getBoolean("bank_launched"))
            assertFalse(tj.getBoolean("settlement_verified"))
            assertTrue(tj.isNull("receipt"))

            val (ac, aj) = call("/api/a2ui/action", """{"userAction":{"name":"confirm_payment","context":{"pending_tx_id":"ptx_state_1"}}}""")
            assertEquals(200, ac)
            assertEquals("TRANSFER_PROCESSING", aj.getString("kind"))
            assertEquals("PROCESSING", aj.getString("transfer_state"))
            assertFalse(aj.getBoolean("bank_launched"))
            assertFalse(aj.getBoolean("settlement_verified"))
        }

        currentStatus = "PENDING_HANDOFF"
        val (hc, hj) = call("/api/transfer", """{"source_card_id":"c1","contact_id":"ct1","amount_tiyin":5000000,"client_request_id":"req-1"}""")
        assertEquals(200, hc)
        assertEquals("PENDING_CONFIRMATION", hj.getString("transfer_state"))
        assertFalse(hj.getBoolean("bank_launched"))
        assertFalse(hj.getBoolean("settlement_verified"))

        currentStatus = "EXECUTED"
        val (ec, ej) = call("/api/transfer", """{"source_card_id":"c1","contact_id":"ct1","amount_tiyin":5000000,"client_request_id":"req-1"}""")
        assertEquals(200, ec)
        assertEquals("DEMO_EXECUTED", ej.getString("transfer_state"))
        assertTrue(ej.getBoolean("demo_mode"))
        assertTrue(ej.getBoolean("already_executed"))
        assertEquals("tx_demo_orig", ej.getJSONObject("receipt").getString("transaction_id"))

        assertEquals(0, confirmCalls)
    }

    @Test
    fun syntheticParserTestReturnsExact2473700TiyinWithoutMutatingWallet() {
        val beforeState = call("GET", "/api/state").second
        val beforeAnalytics = call("GET", "/api/analytics").second
        val beforeBalance = beforeState.getLong("total_balance_tiyin")
        val beforeTxCount = beforeState.getJSONArray("transactions").length()
        val beforeSpend = beforeAnalytics.getLong("total_spend_tiyin")

        val body = """{"package_name":"com.miui.mms","title":"HUMOCARD","text":"Pokupka: Karta *4242, 24 737.00 UZS, KORZINKA TEST, ostatok 1 500 000 UZS"}"""
        val (status, json) = call("POST", "/api/notifications/test-ingest", body)
        assertEquals("test-ingest failed: $json", 200, status)
        assertTrue(json.getBoolean("ok"))
        assertTrue(json.getBoolean("dry_run"))
        assertFalse(json.getBoolean("persisted"))
        assertEquals("OUTFLOW", json.getString("direction"))
        assertEquals("PARSER_TEST_OUTFLOW", json.getString("outcome_code"))
        assertEquals(2_473_700L, json.getLong("parsed_amount_tiyin"))

        val afterState = call("GET", "/api/state").second
        val afterAnalytics = call("GET", "/api/analytics").second
        assertEquals(beforeBalance, afterState.getLong("total_balance_tiyin"))
        assertEquals(beforeTxCount, afterState.getJSONArray("transactions").length())
        assertEquals(beforeSpend, afterAnalytics.getLong("total_spend_tiyin"))
    }
}
