package uz.tingeai.argon

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.argon_core.ArgonCoreInterface
import uniffi.argon_core.Card
import uniffi.argon_core.CardNetwork
import uniffi.argon_core.IngestOutcome
import uniffi.argon_core.ReconcileResult
import uniffi.argon_core.TransactionReceipt
import uz.tingeai.argon.notifications.ArgonNotificationListenerService
import uz.tingeai.argon.notifications.NotificationCaptureStore
import uz.tingeai.argon.ui.web.TiyinWebAssets
import uz.tingeai.argon.vision.BillOcrEngine
import java.lang.reflect.Proxy

class TiyinWebBridgeTest {
    @Test
    fun resolveWebAssetPath_normalizesValidPaths() {
        assertEquals("index.html", TiyinWebAssets.resolveWebAssetPath(null))
        assertEquals("index.html", TiyinWebAssets.resolveWebAssetPath(""))
        assertEquals("index.html", TiyinWebAssets.resolveWebAssetPath("/"))
        assertEquals("index.html", TiyinWebAssets.resolveWebAssetPath("/index.html"))
        assertEquals(
            "assets/tiyin-coin-obverse.webp",
            TiyinWebAssets.resolveWebAssetPath("/assets/tiyin-coin-obverse.webp?v=1"),
        )
    }

    @Test
    fun resolveWebAssetPath_rejectsTraversalAndControlChars() {
        assertNull(TiyinWebAssets.resolveWebAssetPath("/../secret.txt"))
        assertNull(TiyinWebAssets.resolveWebAssetPath("../Cargo.toml"))
        assertNull(TiyinWebAssets.resolveWebAssetPath("/%2e%2e/secret"))
        assertNull(TiyinWebAssets.resolveWebAssetPath("/assets/%2Fsecret"))
        assertNull(TiyinWebAssets.resolveWebAssetPath("/assets\\win.js"))
        assertNull(TiyinWebAssets.resolveWebAssetPath("/assets/bad\u0000.js"))
        assertNull(TiyinWebAssets.resolveWebAssetPath("/assets//double.js"))
    }

    @Test
    fun mimeTypeForAssetPath_mapsExpectedTypes() {
        assertEquals("text/html", TiyinWebAssets.mimeTypeForAssetPath("index.html"))
        assertEquals("application/javascript", TiyinWebAssets.mimeTypeForAssetPath("assets/app.js"))
        assertEquals("application/javascript", TiyinWebAssets.mimeTypeForAssetPath("assets/chunk.mjs"))
        assertEquals("text/css", TiyinWebAssets.mimeTypeForAssetPath("assets/index.css"))
        assertEquals("image/png", TiyinWebAssets.mimeTypeForAssetPath("assets/tiyin-coin-obverse.png"))
        assertEquals("image/webp", TiyinWebAssets.mimeTypeForAssetPath("assets/tiyin-coin-obverse.webp"))
        assertEquals("image/jpeg", TiyinWebAssets.mimeTypeForAssetPath("assets/tiyin-coin-reverse.jpg"))
        assertEquals("image/svg+xml", TiyinWebAssets.mimeTypeForAssetPath("assets/icon.svg"))
        assertEquals("application/octet-stream", TiyinWebAssets.mimeTypeForAssetPath("assets/raw.bin"))
    }

    @Test
    fun cardNetworkToWire_matchesFrontendUnion() {
        assertEquals("Uzcard", TiyinWebAssets.cardNetworkToWire(CardNetwork.UZCARD))
        assertEquals("Humo", TiyinWebAssets.cardNetworkToWire(CardNetwork.HUMO))
        assertEquals("Visa", TiyinWebAssets.cardNetworkToWire(CardNetwork.VISA))
        assertEquals("Mastercard", TiyinWebAssets.cardNetworkToWire(CardNetwork.MASTERCARD))
        assertEquals("UnionPay", TiyinWebAssets.cardNetworkToWire(CardNetwork.UNION_PAY))
        assertEquals("Unknown", TiyinWebAssets.cardNetworkToWire(CardNetwork.UNKNOWN))
    }

    @Test
    fun cloudHelpers_maskKeyAndEnforceHttps() {
        assertEquals("", TiyinWebAssets.maskApiKey("   "))
        assertEquals("••••", TiyinWebAssets.maskApiKey("1234"))
        assertEquals("sk-1•••7890", TiyinWebAssets.maskApiKey("sk-1234567890"))
        assertEquals("https://coarena.ai/api/v1", TiyinWebAssets.validateCloudBaseUrl("https://coarena.ai/api/v1/"))
        assertEquals("https://coarena.ai/api/v1", TiyinWebAssets.validateCloudBaseUrl(""))
        var rejected = false
        try {
            TiyinWebAssets.validateCloudBaseUrl("http://insecure.local/v1")
        } catch (_: IllegalArgumentException) {
            rejected = true
        }
        assertEquals(true, rejected)
    }

    @Test
    fun offlineChatReply_answersGreetingsBalanceContactsAndFallback() {
        val greet = TiyinWebAssets.buildOfflineChatReply(
            rawCommand = "Привет!",
            totalBalanceUzsFormatted = "20 350 000 сум",
            cardSummaries = listOf("Uzum ••4911: 8 450 000 сум"),
            contactNames = listOf("Папа", "Мама"),
            recentTxSummaries = listOf("Korzinka: −120 000 сум"),
            billSummaries = emptyList(),
            llmLoadedModelId = null,
        )
        assertEquals(true, greet.contains("Привет") && greet.contains("20 350 000 сум"))
        assertEquals(false, greet.contains("ModelNotLoaded"))

        val bal = TiyinWebAssets.buildOfflineChatReply(
            rawCommand = "Какой у меня баланс?",
            totalBalanceUzsFormatted = "20 350 000 сум",
            cardSummaries = listOf("Uzum ••4911: 8 450 000 сум"),
            contactNames = listOf("Папа"),
            recentTxSummaries = emptyList(),
            billSummaries = emptyList(),
            llmLoadedModelId = null,
        )
        assertEquals(true, bal.contains("Uzum ••4911"))

        val fallback = TiyinWebAssets.buildOfflineChatReply(
            rawCommand = "Расскажи что-нибудь интересное",
            totalBalanceUzsFormatted = "20 350 000 сум",
            cardSummaries = listOf("Uzum ••4911: 8 450 000 сум"),
            contactNames = listOf("Папа"),
            recentTxSummaries = emptyList(),
            billSummaries = emptyList(),
            llmLoadedModelId = null,
        )
        assertEquals(false, fallback.contains("ModelNotLoaded"))
        assertEquals(true, fallback.contains("Параметры → Облачный ИИ"))
    }

    @Test
    fun parsePaymentQrPayload_classifiesSoliqPaymeEmvAndCardPan() {
        val soliq = BillOcrEngine.parsePaymentQrPayload("https://ofd.soliq.uz/check?t=LG123&s=85500.50&r=998&f=4455")
        assertEquals("SOLIQ_FISCAL", soliq.qrType)
        assertEquals(8_550_050L, soliq.amountTiyin)
        assertEquals("Soliq.uz", soliq.providerHint)

        val payme = BillOcrEngine.parsePaymentQrPayload("https://payme.uz/checkout?merchant=Korzinka&amount=12000000")
        assertEquals("UZBEK_PAYMENT_QR", payme.qrType)
        assertEquals("Payme", payme.providerHint)
        assertEquals("Korzinka", payme.merchant)
        assertEquals(12_000_000L, payme.amountTiyin)

        val emv = BillOcrEngine.parsePaymentQrPayload("00020101021154075000.005909Evos Cafe6304ABCD")
        assertEquals("UZBEK_PAYMENT_QR", emv.qrType)
        assertEquals("Evos Cafe", emv.merchant)
        assertEquals(500_000L, emv.amountTiyin)

        val pan = BillOcrEngine.parsePaymentQrPayload("8600 4912 3456 7890")
        assertEquals("CARD_PAN", pan.qrType)
        assertEquals("8600491234567890", pan.cardPan)
    }

    @Test
    fun notificationListener_captureAllApps_queuesUntrustedCreditAndDedupAllowlistedInflow() = runBlocking {
        NotificationCaptureStore.clearForTest()
        val service = ArgonNotificationListenerService()
        var recordedInflowAmount = 0L
        var recordedInflowCount = 0
        var queuedReviewCount = 0
        val seenDedupKeys = HashSet<String>()
        var vaultUpdates = 0

        val fakeCore = Proxy.newProxyInstance(
            ArgonCoreInterface::class.java.classLoader,
            arrayOf(ArgonCoreInterface::class.java)
        ) { _, method, args ->
            when (method.name) {
                "reconcileIncomingNotification" -> ReconcileResult.NoMatch
                "ingestNotificationWithTitle" -> {
                    val pkg = args[0] as String
                    if (pkg == "com.whatsapp") IngestOutcome.IgnoredNotAllowed
                    else IngestOutcome.UnmatchedNotification
                }
                "ingestSharedText" -> IngestOutcome.UnmatchedNotification
                "listUserCards" -> listOf(
                    Card(
                        id = "c1",
                        panMasked = "8600 49** **** 4911",
                        cardLast4 = "4911",
                        network = CardNetwork.UZCARD,
                        issuerName = "Kapitalbank",
                        balanceTiyin = 1_000_000L,
                        isDefault = true,
                    )
                )
                "enqueueCapturedCreditReview" -> {
                    val dedupKey = args[4] as String
                    if (!seenDedupKeys.add("rev:$dedupKey")) return@newProxyInstance null
                    queuedReviewCount++
                    uniffi.argon_core.ChatItem(
                        id = "ci_rev_1",
                        role = "assistant",
                        triggerKind = "CAPTURED_CREDIT_REVIEW",
                        triggerRefId = dedupKey,
                        triggerScope = args[1] as String,
                        bodyText = args[3] as String,
                        status = "ACTIVE",
                        remindAt = null,
                        pendingTxId = null,
                        createdAt = args[5] as Long,
                    )
                }
                "recordIncomingTransferDedup" -> {
                    if (!seenDedupKeys.add(args[4] as String)) return@newProxyInstance null
                    recordedInflowAmount = args[2] as Long
                    recordedInflowCount++
                    TransactionReceipt(
                        transactionId = "tx_inflow_1",
                        pendingTxId = "",
                        amountTiyin = recordedInflowAmount,
                        newBalanceTiyin = 1_000_000L + recordedInflowAmount,
                        executedAt = 1_735_000_500L,
                    )
                }
                else -> throw UnsupportedOperationException("Unexpected call: ${method.name}")
            }
        } as ArgonCoreInterface

        val acceptedReview = service.processNotificationFields(
            sourcePackage = "com.whatsapp",
            title = "Agrobank",
            bigText = null,
            text = "Popolnenie karty 8600123456784911: 350 000 sum, ostatok 4 500 000 sum",
            textLines = null,
            postedEpochSec = 1_735_000_500L,
            coreProvider = { fakeCore },
            onVaultUpdated = { vaultUpdates++ },
            captureAllApps = true,
            notificationKey = "0|com.whatsapp|7|null|10123",
        )
        assertTrue(acceptedReview)
        assertEquals(1, queuedReviewCount)
        assertEquals(0, recordedInflowCount)
        assertEquals(1, vaultUpdates)
        val storedReview = NotificationCaptureStore.recentEvents()
        assertEquals(1, storedReview.size)
        assertEquals("REVIEW_QUEUED", storedReview[0].outcome)
        assertFalse(storedReview[0].maskedText.contains("12345678"))
        assertTrue(storedReview[0].maskedText.contains("[СКРЫТО]"))

        val acceptedCredit = service.processNotificationFields(
            sourcePackage = "uz.kapitalbank.android",
            title = "Uzum Bank",
            bigText = null,
            text = "Popolnenie karty 8600123456784911: 350 000 sum, ostatok 4 500 000 sum",
            textLines = null,
            postedEpochSec = 1_735_000_520L,
            coreProvider = { fakeCore },
            onVaultUpdated = { vaultUpdates++ },
            captureAllApps = true,
            notificationKey = "0|uz.kapitalbank.android|8|null|10124",
        )
        assertTrue(acceptedCredit)
        assertEquals(35_000_000L, recordedInflowAmount)
        assertEquals(1, recordedInflowCount)
        assertEquals(2, vaultUpdates)

        val repostedCredit = service.processNotificationFields(
            sourcePackage = "uz.kapitalbank.android",
            title = "Uzum Bank",
            bigText = null,
            text = "Popolnenie karty 8600123456784911: 350 000 sum, ostatok 4 500 000 sum",
            textLines = null,
            postedEpochSec = 1_735_000_570L,
            coreProvider = { fakeCore },
            onVaultUpdated = { vaultUpdates++ },
            captureAllApps = true,
            notificationKey = "0|uz.kapitalbank.android|8|null|10124",
        )
        assertFalse(repostedCredit)
        assertEquals(1, recordedInflowCount)
        assertEquals(2, vaultUpdates)

        val rejectedChat = service.processNotificationFields(
            sourcePackage = "com.whatsapp",
            title = "Друг",
            bigText = null,
            text = "Привет, как дела?",
            textLines = null,
            postedEpochSec = 1_735_000_510L,
            coreProvider = { fakeCore },
            onVaultUpdated = { vaultUpdates++ },
            captureAllApps = true,
        )
        assertFalse(rejectedChat)
    }

    @Test
    fun incomingCreditDedupKeyIsStableAcrossRepostsAndDistinctPerMessage() {
        val text = "Popolnenie: 350 000 sum, ostatok 4 500 000 sum"
        val key = "0|uz.bank|7|null|10123"
        val first = ArgonNotificationListenerService.computeIncomingCreditDedupHash("uz.bank", key, text, 1_000L)
        val reposted = ArgonNotificationListenerService.computeIncomingCreditDedupHash("uz.bank", key, "  $text ", 61_000L)
        val nextMessage = ArgonNotificationListenerService.computeIncomingCreditDedupHash(
            "uz.bank", key, "Popolnenie: 350 000 sum, ostatok 4 850 000 sum", 61_000L,
        )
        assertEquals(first, reposted)
        assertTrue(first != nextMessage)
    }

    @Test
    fun retriedTransferAttemptNeverConfirmsTwice() {
        val action = TiyinWebAssets::retriedTransferAction
        assertEquals(TiyinWebAssets.RetriedTransferAction.CONFIRM, action("AWAITING_CONFIRMATION"))
        assertEquals(TiyinWebAssets.RetriedTransferAction.REPORT_EXECUTED, action("EXECUTED"))
        assertEquals(TiyinWebAssets.RetriedTransferAction.REPORT_HANDOFF, action("PENDING_HANDOFF"))
        assertEquals(TiyinWebAssets.RetriedTransferAction.IN_PROGRESS, action("IN_FLIGHT"))
        assertEquals(TiyinWebAssets.RetriedTransferAction.CLOSED, action("CANCELLED"))
        assertEquals(TiyinWebAssets.RetriedTransferAction.CLOSED, action("EXPIRED"))
    }

    @Test
    fun manualTransferSourceTextAlwaysContainsTheAmount() {
        assertEquals("Перевод 50000 сум", TiyinWebAssets.manualTransferSourceText(5_000_000L, ""))
        assertEquals("Перевод 50000 сум (за обед)", TiyinWebAssets.manualTransferSourceText(5_000_000L, "  за обед "))
        assertEquals("Перевод 1234.05 сум", TiyinWebAssets.manualTransferSourceText(123_405L, ""))
    }

    @Test
    fun offlineChatReply_answersAllEightDeterministicQueriesInRuAndUz() {
        val ruArgs = mapOf(
            "Сколько я потратил за месяц?" to "1 250 000 сум",
            "Какой у меня баланс?" to "8 450 000 сум",
            "Какой картой я пользовался чаще всего?" to "Uzum ••4911 (14 ops)",
            "Сколько я потратил на продукты?" to "420 000 сум",
            "Покажи последние операции" to "Korzinka: −120 000 сум",
            "Какие предстоящие платежи?" to "Интернет: 150 000 сум",
            "Какая была самая крупная трата?" to "Macro: 380 000 сум",
            "Сравни расходы с прошлым месяцем" to "980 000 сум",
        )
        for ((query, expected) in ruArgs) {
            val reply = TiyinWebAssets.buildOfflineChatReply(
                rawCommand = query,
                totalBalanceUzsFormatted = "8 450 000 сум",
                cardSummaries = listOf("Uzum ••4911: 8 450 000 сум"),
                contactNames = listOf("Папа"),
                recentTxSummaries = listOf("Korzinka: −120 000 сум"),
                billSummaries = listOf("Интернет: 150 000 сум"),
                llmLoadedModelId = null,
                locale = "ru",
                monthlySpendFormatted = "1 250 000 сум",
                previousMonthSpendFormatted = "980 000 сум",
                mostUsedCardSummary = "Uzum ••4911 (14 ops)",
                largestExpenseSummary = "Macro: 380 000 сум",
                categorySpendMap = mapOf("GROCERIES" to "420 000 сум"),
            )
            assertTrue("RU query '$query' expected '$expected' in '$reply'", reply.contains(expected))
        }

        val uzArgs = mapOf(
            "Bu oy qancha sarfladim?" to "1 250 000 so'm",
            "Mening balansim qancha?" to "8 450 000 so'm",
            "Qaysi kartadan eng ko'p foydalandim?" to "Uzum ••4911 (14 ops)",
            "Oziq-ovqatga qancha sarfladim?" to "420 000 so'm",
            "Oxirgi amallarni ko'rsat" to "Korzinka: −120 000 so'm",
            "Yaqinlashayotgan to'lovlar qaysilar?" to "Internet: 150 000 so'm",
            "Eng katta xarajat qaysi edi?" to "Macro: 380 000 so'm",
            "Xarajatlarni o'tgan oy bilan taqqosla" to "980 000 so'm",
        )
        for ((query, expected) in uzArgs) {
            val reply = TiyinWebAssets.buildOfflineChatReply(
                rawCommand = query,
                totalBalanceUzsFormatted = "8 450 000 so'm",
                cardSummaries = listOf("Uzum ••4911: 8 450 000 so'm"),
                contactNames = listOf("Dada"),
                recentTxSummaries = listOf("Korzinka: −120 000 so'm"),
                billSummaries = listOf("Internet: 150 000 so'm"),
                llmLoadedModelId = null,
                locale = "uz",
                monthlySpendFormatted = "1 250 000 so'm",
                previousMonthSpendFormatted = "980 000 so'm",
                mostUsedCardSummary = "Uzum ••4911 (14 ops)",
                largestExpenseSummary = "Macro: 380 000 so'm",
                categorySpendMap = mapOf("GROCERIES" to "420 000 so'm"),
            )
            assertTrue("UZ query '$query' expected '$expected' in '$reply'", reply.contains(expected))
        }

        val emptyCompare = TiyinWebAssets.buildOfflineChatReply(
            rawCommand = "Сравни с прошлым месяцем",
            totalBalanceUzsFormatted = "0 сум",
            cardSummaries = emptyList(),
            contactNames = emptyList(),
            recentTxSummaries = emptyList(),
            billSummaries = emptyList(),
            llmLoadedModelId = null,
            locale = "ru",
        )
        assertTrue(emptyCompare.contains("недостаточно данных"))
    }

    @Test
    fun billOcrEngine_extractsReceiptDateAndCurrency() {
        assertEquals("2026-04-12", BillOcrEngine.extractReceiptDate("Дата: 12.04.2026 14:35"))
        assertEquals("2026-04-12", BillOcrEngine.extractReceiptDate("CHECK 2026-04-12"))
        assertNull(BillOcrEngine.extractReceiptDate("Без даты ИТОГО 50000"))

        assertEquals("USD", BillOcrEngine.extractReceiptCurrency("Total: $12.50"))
        assertEquals("USD", BillOcrEngine.extractReceiptCurrency("Amount 15 USD"))
        assertEquals("EUR", BillOcrEngine.extractReceiptCurrency("Summe 9.99 €"))
        assertEquals("RUB", BillOcrEngine.extractReceiptCurrency("Итого 1 200 ₽"))
        assertEquals("RUB", BillOcrEngine.extractReceiptCurrency("Оплата 500 руб"))
        assertEquals("UZS", BillOcrEngine.extractReceiptCurrency("ИТОГО 24 737.00 сум"))
        assertEquals("UZS", BillOcrEngine.extractReceiptCurrency("Total 15000"))
    }
}
