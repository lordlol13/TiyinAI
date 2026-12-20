package uz.tingeai.argon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.argon_core.CardNetwork
import uniffi.argon_core.ChatItem
import uniffi.argon_core.ClarificationReason
import uniffi.argon_core.CommandProposal
import uniffi.argon_core.ContactCandidate
import uniffi.argon_core.ParseTier
import uniffi.argon_core.PendingTransaction
import uz.tingeai.argon.ui.a2ui.A2UiAction
import uz.tingeai.argon.ui.a2ui.A2UiBoundValue
import uz.tingeai.argon.ui.a2ui.A2UiComponentKind
import uz.tingeai.argon.ui.a2ui.A2UiComponentNode
import uz.tingeai.argon.ui.a2ui.A2UiContextBinding
import uz.tingeai.argon.ui.a2ui.A2UiDataEntry
import uz.tingeai.argon.ui.a2ui.A2UiMessage
import uz.tingeai.argon.ui.a2ui.A2UiProposalMapper
import uz.tingeai.argon.ui.a2ui.A2UiSurfaceStore
import uz.tingeai.argon.ui.components.GesturePhysics

class A2UiAndGesturesTest {

    @Test
    fun surfaceStoreAppliesLifecycleMessagesAndResolvesPointers() {
        val store = A2UiSurfaceStore()
        val initialRev = store.revision

        store.applyMessages(
            listOf(
                A2UiMessage.SurfaceUpdate(
                    surfaceId = "s-1",
                    components = listOf(
                        A2UiComponentNode("root", A2UiComponentKind.Card(child = "col", tone = "accent")),
                        A2UiComponentNode("col", A2UiComponentKind.Column(listOf("txt", "input", "btn"))),
                        A2UiComponentNode("txt", A2UiComponentKind.Text(A2UiBoundValue.Path("/user/name"), "body")),
                        A2UiComponentNode(
                            "input",
                            A2UiComponentKind.TextField(
                                label = A2UiBoundValue.LiteralString("Комментарий"),
                                text = A2UiBoundValue.Path("/form/note")
                            )
                        ),
                        A2UiComponentNode("btn_lbl", A2UiComponentKind.Text(A2UiBoundValue.LiteralString("Ок"))),
                        A2UiComponentNode(
                            "btn",
                            A2UiComponentKind.Button(
                                child = "btn_lbl",
                                primary = true,
                                action = A2UiAction(
                                    name = "submit_form",
                                    context = listOf(
                                        A2UiContextBinding("user", A2UiBoundValue.Path("/user/name")),
                                        A2UiContextBinding("note", A2UiBoundValue.Path("/form/note")),
                                        A2UiContextBinding("static_flag", A2UiBoundValue.LiteralBoolean(true)),
                                        A2UiContextBinding("attempt", A2UiBoundValue.LiteralNumber(2))
                                    )
                                )
                            )
                        )
                    )
                ),
                A2UiMessage.DataModelUpdate(
                    surfaceId = "s-1",
                    path = "/user",
                    contents = listOf(A2UiDataEntry("name", "Алишер"))
                ),
                A2UiMessage.BeginRendering(
                    surfaceId = "s-1",
                    root = "root",
                    catalogId = A2UiProposalMapper.CATALOG_ID
                )
            )
        )

        assertTrue(store.revision > initialRev)
        val surface = store.getSurface("s-1")
        assertNotNull(surface)
        assertEquals("root", surface!!.root)
        assertTrue(surface.ready)
        assertEquals("Алишер", store.getPath("s-1", "/user/name"))
        assertEquals("Алишер", store.resolveBoundString("s-1", A2UiBoundValue.Path("/user/name")))

        val revBeforeInput = store.revision
        store.setPath("s-1", "/form/note", "За обед")
        assertTrue(store.revision > revBeforeInput)
        assertEquals("За обед", store.getPath("s-1", "/form/note"))

        assertEquals(listOf("a/b", "c~d"), A2UiSurfaceStore.parsePointerSegments("/a~1b/c~0d"))
        store.setPath("s-1", "/meta/a~1b", "escaped")
        assertEquals("escaped", store.getPath("s-1", "/meta/a~1b"))

        val btnKind = surface.components["btn"]!!.kind as A2UiComponentKind.Button
        val userAction = store.buildUserAction("s-1", "btn", btnKind.action, nowMs = 123456789L)
        assertEquals("submit_form", userAction.name)
        assertEquals("s-1", userAction.surfaceId)
        assertEquals("btn", userAction.sourceComponentId)
        assertEquals(123456789L, userAction.timestampEpochMs)
        assertEquals("Алишер", userAction.context["user"])
        assertEquals("За обед", userAction.context["note"])
        assertEquals(true, userAction.context["static_flag"])
        assertEquals(2, userAction.context["attempt"])

        store.applyMessages(listOf(A2UiMessage.DeleteSurface("s-1")))
        assertNull(store.getSurface("s-1"))
    }

    @Test
    fun surfaceStoreParsesCanonicalJsonMessages() {
        val json = """
            [
              {
                "surfaceUpdate": {
                  "surfaceId": "json-surf",
                  "components": [
                    { "id": "root", "component": { "Card": { "child": "col", "tone": "info" } } },
                    { "id": "col", "component": { "Column": { "children": { "explicitList": ["hdr", "div1", "act_btn"] } } } },
                    { "id": "hdr", "component": { "Text": { "text": { "path": "/proposal/title" }, "usageHint": "h3" } } },
                    { "id": "div1", "component": { "Divider": {} } },
                    { "id": "btn_lbl", "component": { "Text": { "text": { "literalString": "Далее" } } } },
                    {
                      "id": "act_btn",
                      "component": {
                        "Button": {
                          "child": "btn_lbl",
                          "primary": true,
                          "action": {
                            "name": "next_step",
                            "context": [
                              { "key": "amount", "value": { "path": "/proposal/amount" } },
                              { "key": "confirmed", "value": { "literalBoolean": false } }
                            ]
                          }
                        }
                      }
                    }
                  ]
                }
              },
              {
                "dataModelUpdate": {
                  "surfaceId": "json-surf",
                  "path": "/proposal",
                  "contents": [
                    { "key": "title", "valueString": "Автоплатёж" },
                    { "key": "amount", "valueNumber": 50000 },
                    { "key": "active", "valueBoolean": true }
                  ]
                }
              },
              {
                "beginRendering": {
                  "surfaceId": "json-surf",
                  "root": "root",
                  "catalogId": "https://a2ui.org/specification/v0_8/standard_catalog_definition.json"
                }
              }
            ]
        """.trimIndent()

        val parsed = A2UiSurfaceStore.fromJsonMessages(json)
        assertEquals(3, parsed.size)

        val store = A2UiSurfaceStore()
        store.applyMessages(parsed)

        val surface = store.getSurface("json-surf")
        assertNotNull(surface)
        assertEquals("root", surface!!.root)
        assertTrue(surface.ready)
        assertTrue(surface.components["div1"]?.kind is A2UiComponentKind.Divider)
        assertEquals("Автоплатёж", store.getPath("json-surf", "/proposal/title"))
        assertEquals(true, store.getPath("json-surf", "/proposal/active"))

        val btn = surface.components["act_btn"]!!.kind as A2UiComponentKind.Button
        val act = store.buildUserAction("json-surf", "act_btn", btn.action, nowMs = 42L)
        assertEquals("next_step", act.name)
        assertEquals(50000, act.context["amount"])
        assertEquals(false, act.context["confirmed"])

        val deleteParsed = A2UiSurfaceStore.fromJsonMessages("""[{"deleteSurface":{"surfaceId":"json-surf"}}]""")
        store.applyMessages(deleteParsed)
        assertNull(store.getSurface("json-surf"))
    }

    @Test
    fun proposalMapperPaymentProposedRespectsBiometricAndVoiceOptions() {
        val bioTx = PendingTransaction(
            id = "tx-bio",
            sourceOrigin = "TEXT",
            sourceCardId = "card-uzum",
            recipientContactId = "c-1",
            recipientDisplay = "Алишер",
            recipientToken = "tok-1",
            amountTiyin = 25_000_000L,
            currency = "UZS",
            requiresBiometric = true,
            payloadHash = "hash-bio",
            status = "PENDING",
            createdAt = 100L,
            expiresAt = 200L
        )
        val storeBio = A2UiSurfaceStore()
        storeBio.applyMessages(
            A2UiProposalMapper.fromCommandProposal(
                surfaceId = "prop-bio",
                proposal = CommandProposal.PaymentProposed(
                    pendingTx = bioTx,
                    summaryRu = "Перевод 250 000 сум для Алишер",
                    tier = ParseTier.Tier0
                )
            )
        )
        val surfBio = storeBio.getSurface("prop-bio")!!
        assertEquals("root", surfBio.root)
        assertTrue(surfBio.ready)
        assertNull("Biometric tx must not offer voice confirmation button", surfBio.components["voice_confirm_btn"])
        val confirmBtnBio = surfBio.components["confirm_btn"]!!.kind as A2UiComponentKind.Button
        val confirmActBio = storeBio.buildUserAction("prop-bio", "confirm_btn", confirmBtnBio.action, nowMs = 1L)
        assertEquals("confirm_payment", confirmActBio.name)
        assertEquals("tx-bio", confirmActBio.context["pending_tx_id"])
        assertEquals("hash-bio", confirmActBio.context["payload_hash"])
        assertEquals(true, confirmActBio.context["requires_biometric"])

        val smallTx = bioTx.copy(
            id = "tx-small",
            amountTiyin = 5_000_000L,
            requiresBiometric = false,
            payloadHash = "hash-small"
        )
        val storeSmall = A2UiSurfaceStore()
        storeSmall.applyMessages(
            A2UiProposalMapper.fromCommandProposal(
                surfaceId = "prop-small",
                proposal = CommandProposal.PaymentProposed(
                    pendingTx = smallTx,
                    summaryRu = "Перевод 50 000 сум для Алишер",
                    tier = ParseTier.Tier1(modelId = "qwen3-1.7b", latencyMs = 140u)
                )
            )
        )
        val surfSmall = storeSmall.getSurface("prop-small")!!
        assertNotNull("Small tx without biometric should expose voice_confirm_btn", surfSmall.components["voice_confirm_btn"])
        val voiceBtn = surfSmall.components["voice_confirm_btn"]!!.kind as A2UiComponentKind.Button
        assertEquals("voice_confirm_payment", voiceBtn.action.name)
        assertTrue(storeSmall.getPath("prop-small", "/proposal/tier").toString().contains("qwen3-1.7b"))
    }

    @Test
    fun proposalMapperHandlesBillDisambiguationSpendClarificationAndChatItem() {
        val store = A2UiSurfaceStore()

        store.applyMessages(
            A2UiProposalMapper.fromCommandProposal(
                surfaceId = "bill",
                proposal = CommandProposal.BillScheduleProposed(
                    title = "Beeline",
                    category = "mobile",
                    recipientDisplay = "Beeline UZ",
                    recipientToken = "tok-beeline",
                    amountTiyin = 4_500_000L,
                    dueDayOfMonth = 15,
                    summaryRu = "Ежемесячный платёж Beeline",
                    tier = ParseTier.Tier0
                )
            )
        )
        val billBtn = store.getSurface("bill")!!.components["confirm_bill_btn"]!!.kind as A2UiComponentKind.Button
        val billAct = store.buildUserAction("bill", "confirm_bill_btn", billBtn.action, nowMs = 1L)
        assertEquals("confirm_bill_schedule", billAct.name)
        assertEquals("Beeline", billAct.context["title"])
        assertEquals(4_500_000L, billAct.context["amount_tiyin"])
        assertEquals(15, billAct.context["due_day_of_month"])

        store.applyMessages(
            A2UiProposalMapper.fromCommandProposal(
                surfaceId = "disambig",
                proposal = CommandProposal.Disambiguation(
                    alias = "Тимур",
                    candidates = listOf(
                        ContactCandidate("c-1", "Тимур А.", "8600 **** 1111", CardNetwork.UZCARD),
                        ContactCandidate("c-2", "Тимур Б.", "9860 **** 2222", CardNetwork.HUMO)
                    ),
                    amountTiyin = 3_000_000L,
                    tier = ParseTier.Tier0
                ),
                sourceCardId = "card-monix",
                rawCommandRu = "переведи тимуру 30000"
            )
        )
        val cand0Btn = store.getSurface("disambig")!!.components["cand_btn_0"]!!.kind as A2UiComponentKind.Button
        val cand0Act = store.buildUserAction("disambig", "cand_btn_0", cand0Btn.action, nowMs = 1L)
        assertEquals("select_contact", cand0Act.name)
        assertEquals("c-1", cand0Act.context["contact_id"])
        assertEquals("card-monix", cand0Act.context["source_card_id"])
        assertEquals("переведи тимуру 30000", cand0Act.context["raw_command_ru"])
        assertNotNull(store.getSurface("disambig")!!.components["cand_btn_1"])

        store.applyMessages(
            A2UiProposalMapper.fromCommandProposal(
                surfaceId = "spend",
                proposal = CommandProposal.SpendSummary(
                    category = "Еда",
                    totalAmountTiyin = 12_000_000L,
                    summaryRu = "Траты за неделю в категории Еда",
                    tier = ParseTier.Tier0
                )
            )
        )
        assertEquals("Категория: Еда", store.getPath("spend", "/proposal/category"))
        assertEquals("Траты за неделю в категории Еда", store.getPath("spend", "/proposal/summary"))

        store.applyMessages(
            A2UiProposalMapper.fromCommandProposal(
                surfaceId = "clarify",
                proposal = CommandProposal.NeedsClarification(
                    questionRu = "Укажите сумму перевода в сумах.",
                    reason = ClarificationReason.MISSING_PARAMETER,
                )
            )
        )
        assertEquals("Укажите сумму перевода в сумах.", store.getPath("clarify", "/proposal/question"))

        val chatItem = ChatItem(
            id = "ci-42",
            role = "assistant",
            triggerKind = "BILL_DUE_SOON",
            triggerRefId = "b-42",
            triggerScope = "monthly",
            bodyText = "Оплата коммунальных услуг через 2 дня",
            status = "ACTIVE",
            remindAt = null,
            pendingTxId = null,
            createdAt = 123L
        )
        store.applyMessages(A2UiProposalMapper.fromChatItem("chat-42", chatItem))
        val chatSurf = store.getSurface("chat-42")!!
        assertEquals("Оплата коммунальных услуг через 2 дня", store.getPath("chat-42", "/chat_item/body"))
        val payBtn = chatSurf.components["pay_btn"]!!.kind as A2UiComponentKind.Button
        assertEquals("chat_pay_now", payBtn.action.name)
        assertEquals(
            "chat_snooze",
            (chatSurf.components["snooze_btn"]!!.kind as A2UiComponentKind.Button).action.name
        )
        assertEquals(
            "chat_dismiss",
            (chatSurf.components["dismiss_btn"]!!.kind as A2UiComponentKind.Button).action.name
        )
        assertEquals(
            "chat_suppress",
            (chatSurf.components["suppress_btn"]!!.kind as A2UiComponentKind.Button).action.name
        )
    }

    @Test
    fun gesturePhysicsRubberBandIsOddSymmetricBoundedAndSafe() {
        val dim = 320f
        val dPos = GesturePhysics.rubberBand(200f, dim)
        val dNeg = GesturePhysics.rubberBand(-200f, dim)

        assertEquals(-dPos, dNeg, 1e-4f)
        assertTrue(dPos > 0f && dPos < 200f && dPos < dim)
        assertTrue(GesturePhysics.rubberBand(100_000f, dim) < dim)

        assertEquals(0f, GesturePhysics.rubberBand(0f, dim), 1e-6f)
        assertEquals(0f, GesturePhysics.rubberBand(50f, 0f), 1e-6f)
        assertEquals(0f, GesturePhysics.rubberBand(50f, -100f), 1e-6f)
        assertEquals(0f, GesturePhysics.rubberBand(Float.NaN, dim), 1e-6f)
        assertEquals(0f, GesturePhysics.rubberBand(Float.POSITIVE_INFINITY, dim), 1e-6f)
        assertEquals(0f, GesturePhysics.rubberBand(50f, Float.NaN), 1e-6f)
    }

    @Test
    fun gesturePhysicsDragProgressMomentumAndLerp() {
        assertEquals(0f, GesturePhysics.computeDragProgress(0f, 200f), 1e-6f)
        assertEquals(0.5f, GesturePhysics.computeDragProgress(-100f, 200f), 1e-6f)
        assertEquals(1f, GesturePhysics.computeDragProgress(500f, 200f), 1e-6f)
        assertEquals(0f, GesturePhysics.computeDragProgress(100f, 0f), 1e-6f)
        assertEquals(0f, GesturePhysics.computeDragProgress(Float.NaN, 200f), 1e-6f)

        assertTrue(
            GesturePhysics.shouldCommitSwipe(
                distance = 120f,
                distanceThreshold = 100f,
                velocityPxPerSec = 0f,
                velocityThresholdPxPerSec = 500f
            )
        )
        assertTrue(
            GesturePhysics.shouldCommitSwipe(
                distance = 24f,
                distanceThreshold = 100f,
                velocityPxPerSec = 520f,
                velocityThresholdPxPerSec = 500f
            )
        )
        assertFalse(
            GesturePhysics.shouldCommitSwipe(
                distance = 24f,
                distanceThreshold = 100f,
                velocityPxPerSec = 400f,
                velocityThresholdPxPerSec = 500f
            )
        )

        assertEquals(10f, GesturePhysics.lerpFloat(10f, 30f, -0.5f), 1e-5f)
        assertEquals(20f, GesturePhysics.lerpFloat(10f, 30f, 0.5f), 1e-5f)
        assertEquals(30f, GesturePhysics.lerpFloat(10f, 30f, 1.5f), 1e-5f)
        assertEquals(10f, GesturePhysics.lerpFloat(10f, 30f, Float.NaN), 1e-5f)
    }
}
