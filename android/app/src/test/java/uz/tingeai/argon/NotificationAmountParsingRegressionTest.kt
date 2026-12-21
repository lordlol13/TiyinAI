package uz.tingeai.argon

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import uniffi.argon_core.ArgonCoreInterface
import uniffi.argon_core.Card
import uniffi.argon_core.CardNetwork
import uniffi.argon_core.IngestOutcome
import uniffi.argon_core.ReconcileResult
import uz.tingeai.argon.notifications.ArgonNotificationListenerService
import uz.tingeai.argon.notifications.NotificationCaptureStore
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34])
class NotificationAmountParsingRegressionTest {

    @Test
    fun exactReproductionReturns2473700TiyinNotConcatenatedCardDigits() {
        val text = "Pokupka: Karta *4242, 24 737.00 UZS, KORZINKA TEST, ostatok 1 500 000 UZS"
        val debit = ArgonNotificationListenerService.extractOutgoingDebit(
            sourcePackage = "com.miui.mms",
            title = "HUMOCARD",
            rawText = text,
            timestampMs = 1_735_000_000_000L,
        )
        assertNotNull("Expected outgoing debit to be parsed", debit)
        assertEquals(2_473_700L, debit!!.amountTiyin)
        assertEquals(24_737L, debit.amountUzs)
        assertNotEquals(424_224_737L, debit.amountUzs)
        assertEquals("4242", ArgonNotificationListenerService.extractCardLast4Hint(text))
    }

    @Test
    fun cardSuffixFollowedByTransactionAmountNeverConcatenates() {
        val cases = listOf(
            "Pokupka: Karta *4242, 24 737.00 UZS, KORZINKA TEST" to 2_473_700L,
            "Oplata: ••••4911 85 000 сум, EVOS" to 8_500_000L,
            "Spisanie: karta 8600****1234, 15,500.25 UZS, MAKRO" to 1_550_025L,
            "Pokupka Karta *0001: 1 250,50 so‘m, HAVAS" to 125_050L,
            "To’lov karta *9988, 12\u00A0345.67 so’m, Ucell" to 1_234_567L,
            "Oplata: Card #7766, 9 900 som" to 990_000L,
            "Pokupka Karta *4242 24 737 UZS" to 2_473_700L,
        )
        for ((text, expectedTiyin) in cases) {
            val debit = ArgonNotificationListenerService.extractOutgoingDebit(
                sourcePackage = "com.samsung.android.messaging",
                title = "UZCARD",
                rawText = text,
                timestampMs = 1_735_000_000_000L,
            )
            assertNotNull("Failed to parse outgoing debit: $text", debit)
            assertEquals("Wrong amount for: $text", expectedTiyin, debit!!.amountTiyin)
        }
    }

    @Test
    fun transactionAmountFollowedByRemainingBalanceUsesTransactionAmount() {
        val cases = listOf(
            "Pokupka: Karta *4242, 10 000.00 UZS, ostatok 1 500 000 UZS" to 1_000_000L,
            "To'lov 95 000 so'm, qoldiq 9 800 000 so'm" to 9_500_000L,
            "Оплата 45 000 сум, баланс: 500 000 сум" to 4_500_000L,
            "Payment 12,500.50 UZS, balance 2,000,000.00 UZS" to 1_250_050L,
            "Списание 7 500 сум, доступно 300 000 сум" to 750_000L,
            "Oplata 18 000 UZS, ost. 400 000 UZS" to 1_800_000L,
        )
        for ((text, expectedTiyin) in cases) {
            val debit = ArgonNotificationListenerService.extractOutgoingDebit(
                sourcePackage = "uz.dida.payme",
                title = "Payme",
                rawText = text,
                timestampMs = 1_735_000_000_000L,
            )
            assertNotNull("Failed to parse: $text", debit)
            assertEquals("Wrong amount for: $text", expectedTiyin, debit!!.amountTiyin)
        }
    }

    @Test
    fun multipleConflictingMonetaryValuesInTransactionClauseAreRejected() {
        assertNull(
            ArgonNotificationListenerService.extractOutgoingDebit(
                sourcePackage = "uz.dida.payme",
                title = "Payme",
                rawText = "Оплата 10 000 сум или 20 000 сум, Korzinka",
                timestampMs = 1_735_000_000_000L,
            )
        )
        assertNull(
            ArgonNotificationListenerService.extractOutgoingDebit(
                sourcePackage = "uz.dida.payme",
                title = "Payme",
                rawText = "Перевод 50 000 сум (комиссия 500 сум)",
                timestampMs = 1_735_000_000_000L,
            )
        )
        assertNull(
            ArgonNotificationListenerService.extractIncomingCreditAmountTiyin(
                "Пополнение 100 000 сум и 250 000 сум"
            )
        )

        val repeatedSame = ArgonNotificationListenerService.extractOutgoingDebit(
            sourcePackage = "uz.dida.payme",
            title = "Payme",
            rawText = "Оплата 10 000 сум (10 000.00 UZS), Korzinka",
            timestampMs = 1_735_000_000_000L,
        )
        assertNotNull(repeatedSame)
        assertEquals(1_000_000L, repeatedSame!!.amountTiyin)
    }

    @Test
    fun incomingTransfersClassifiedCorrectlyAndNeverAsOutgoing() {
        val cases = listOf(
            "Пополнение 500 000 сум на карту *4242, остаток 2 000 000 сум" to 50_000_000L,
            "Kirim: karta *4242, 125 000.50 so‘m, qoldiq 2 000 000 so‘m" to 12_500_050L,
            "Зачисление 1,200,000.75 UZS, карта *4911" to 120_000_075L,
            "To‘ldirildi: 75 000 so’m, баланс 500 000 so’m" to 7_500_000L,
            "Пополнение +50 000 сум на карту *4911" to 5_000_000L,
            "Получен перевод 300 000 сум" to 30_000_000L,
        )
        for ((text, expectedTiyin) in cases) {
            assertNull(
                "Incoming message must NOT classify as outgoing: $text",
                ArgonNotificationListenerService.extractOutgoingDebit(
                    sourcePackage = "uz.uzumbank.mobile",
                    title = "Uzum Bank",
                    rawText = text,
                    timestampMs = 1_735_000_000_000L,
                )
            )
            assertEquals(
                "Wrong incoming tiyin for: $text",
                expectedTiyin,
                ArgonNotificationListenerService.extractIncomingCreditAmountTiyin(text),
            )
        }
    }

    @Test
    fun outgoingPaymentsSupportUzbekFormatsAndNbspSeparators() {
        val cases = listOf(
            "Оплата 45\u00A0000 сум, Yandex Go" to 4_500_000L,
            "To'lov 95 000 so'm, Beeline" to 9_500_000L,
            "Chiqim: 12 345.67 UZS, karta *4242" to 1_234_567L,
            "Yechildi: karta *4242, 30 000 som" to 3_000_000L,
            "Xarid: 1\u202F500\u202F000.00 UZS, Korzinka" to 150_000_000L,
            "O‘tkazma: 250 000 so‘m" to 25_000_000L,
        )
        for ((text, expectedTiyin) in cases) {
            val debit = ArgonNotificationListenerService.extractOutgoingDebit(
                sourcePackage = "uz.dida.payme",
                title = "Payme",
                rawText = text,
                timestampMs = 1_735_000_000_000L,
            )
            assertNotNull("Expected outgoing payment: $text", debit)
            assertEquals(expectedTiyin, debit!!.amountTiyin)
            assertNull(ArgonNotificationListenerService.extractIncomingCreditAmountTiyin(text))
        }
    }

    @Test
    fun decimalMonetaryValuesPreserveExactIntegerTiyin() {
        assertEquals(2_473_750L, ArgonNotificationListenerService.parseUzsAmountTiyin("24 737.50"))
        assertEquals(2_473_725L, ArgonNotificationListenerService.parseUzsAmountTiyin("24,737.25"))
        assertEquals(2_473_725L, ArgonNotificationListenerService.parseUzsAmountTiyin("24.737,25"))
        assertEquals(10_005L, ArgonNotificationListenerService.parseUzsAmountTiyin("100,05"))
        assertEquals(9_950L, ArgonNotificationListenerService.parseUzsAmountTiyin("99.5"))
        assertEquals(1_000_000L, ArgonNotificationListenerService.parseUzsAmountTiyin("10 000.00"))
        assertEquals(50_000_000L, ArgonNotificationListenerService.parseUzsAmountTiyin("500.000"))
        assertEquals(50L, ArgonNotificationListenerService.parseUzsAmountTiyin("0.50"))
        assertEquals(1L, ArgonNotificationListenerService.parseUzsAmountTiyin("0.01"))
    }

    @Test
    fun invalidAndAmbiguousNotificationsAreSafelyRejected() {
        val invalidTexts = listOf(
            "",
            "   ",
            "Код подтверждения: 482910. Никому не сообщайте.",
            "Pokupka: Karta *4242, ostatok 1 000 000 UZS",
            "Оплата 0 UZS, Korzinka",
            "Оплата 0.00 сум, Korzinka",
            "Оплата 12,34.56.78 UZS, Test",
            "Оплата 10.1234 UZS, Test",
            "Оплата 24 737.123 UZS, Test",
            "Оплата 4242 24 737 UZS, Test",
            "Пополнение и списание 50 000 сум",
            "Оплата без валюты 25000",
        )
        for (text in invalidTexts) {
            assertNull(
                "Expected outgoing reject for: $text",
                ArgonNotificationListenerService.extractOutgoingDebit(
                    sourcePackage = "com.miui.mms",
                    title = "HUMOCARD",
                    rawText = text,
                    timestampMs = 1_735_000_000_000L,
                )
            )
            assertNull(
                "Expected incoming reject for: $text",
                ArgonNotificationListenerService.extractIncomingCreditAmountTiyin(text),
            )
        }
        assertNull(ArgonNotificationListenerService.parseUzsAmountTiyin("4242, 24 737.00"))
        assertNull(ArgonNotificationListenerService.parseUzsAmountTiyin("12,34.56"))
        assertNull(ArgonNotificationListenerService.parseUzsAmountTiyin("0.00"))
        assertNull(ArgonNotificationListenerService.parseUzsAmountTiyin("1.2.3"))
        assertNull(ArgonNotificationListenerService.parseUzsAmountTiyin("10.1234"))
    }

    @Test
    fun extremelyLargeAmountsPreventOverflowAndAreRejectedSafely() {
        val hugeValues = listOf(
            "99999999999999999999",
            "9223372036854775807",
            "100000000000000000",
            "1000000000000.01",
            "999999999999999",
        )
        for (raw in hugeValues) {
            assertNull(
                "Expected overflow/bound reject for $raw",
                ArgonNotificationListenerService.parseUzsAmountTiyin(raw),
            )
            assertNull(
                "Expected outgoing reject for huge amount $raw",
                ArgonNotificationListenerService.extractOutgoingDebit(
                    sourcePackage = "uz.dida.payme",
                    title = "Payme",
                    rawText = "Оплата $raw UZS, Test",
                    timestampMs = 1_735_000_000_000L,
                )
            )
        }
        assertEquals(
            ArgonNotificationListenerService.MAX_SAFE_AMOUNT_TIYIN,
            ArgonNotificationListenerService.parseUzsAmountTiyin("1000000000000.00"),
        )
    }

    @Test
    fun duplicateNotificationHandlingPreventsDoubleRecording() = runBlocking {
        NotificationCaptureStore.clearForTest()
        val seenCreditHashes = mutableSetOf<String>()
        val recordedExpenses = AtomicInteger(0)
        val recordedInflows = AtomicInteger(0)
        val reconcileConfirmCount = AtomicInteger(0)
        val seenDebitHashes = mutableSetOf<String>()

        val sampleCard = Card(
            id = "card_4242",
            panMasked = "9860 **** **** 4242",
            cardLast4 = "4242",
            network = CardNetwork.HUMO,
            issuerName = "HUMO",
            balanceTiyin = 150_000_000L,
            isDefault = true,
        )

        val core = Proxy.newProxyInstance(
            ArgonCoreInterface::class.java.classLoader,
            arrayOf(ArgonCoreInterface::class.java),
        ) { _, method, args ->
            when (method.name) {
                "reconcileIncomingNotification" -> {
                    val hash = args[3] as String
                    if (seenDebitHashes.add(hash)) {
                        reconcileConfirmCount.incrementAndGet()
                        ReconcileResult.Confirmed(
                            pendingTxId = "ptx_1",
                            transactionId = "tx_rec_1",
                            bank = args[0] as String,
                            amountUzs = args[1] as Long,
                            amountTiyin = (args[1] as Long) * 100L,
                            newBalanceTiyin = 147_526_300L,
                        )
                    } else {
                        ReconcileResult.DuplicateIgnored(rawHash = hash)
                    }
                }
                "ingestNotificationWithTitle" -> {
                    recordedExpenses.incrementAndGet()
                    IngestOutcome.DuplicateIgnored
                }
                "listUserCards" -> listOf(sampleCard)
                "recordIncomingTransferDedup" -> {
                    val hash = args[4] as String
                    if (seenCreditHashes.add(hash)) {
                        recordedInflows.incrementAndGet()
                        uniffi.argon_core.TransactionReceipt(
                            transactionId = "tx_in_1",
                            pendingTxId = "in_1",
                            amountTiyin = args[2] as Long,
                            newBalanceTiyin = 155_000_000L,
                            executedAt = args[3] as Long,
                        )
                    } else {
                        throw IllegalStateException("Duplicate credit ignored")
                    }
                }
                else -> null
            }
        } as ArgonCoreInterface

        val service = ArgonNotificationListenerService()
        val debitText = "Pokupka: Karta *4242, 24 737.00 UZS, KORZINKA TEST, ostatok 1 500 000 UZS"
        assertTrue(
            service.processNotificationFields(
                sourcePackage = "uz.dida.payme",
                title = "Payme",
                bigText = null,
                text = debitText,
                textLines = null,
                postedEpochSec = 1_735_000_000L,
                coreProvider = { core },
                onVaultUpdated = {},
                notificationKey = "notif_dup_1",
            )
        )
        service.processNotificationFields(
            sourcePackage = "uz.dida.payme",
            title = "Payme",
            bigText = null,
            text = debitText,
            textLines = null,
            postedEpochSec = 1_735_000_000L,
            coreProvider = { core },
            onVaultUpdated = {},
            notificationKey = "notif_dup_1",
        )
        assertEquals(1, reconcileConfirmCount.get())
        assertEquals(0, recordedExpenses.get())

        val h1 = ArgonNotificationListenerService.computeIncomingCreditDedupHash(
            sourcePackage = "uz.uzumbank.mobile",
            notificationKey = "credit_key_1",
            bodyText = "Пополнение  50 000 сум",
            postedTimeMs = 1_735_000_000_000L,
        )
        val h2 = ArgonNotificationListenerService.computeIncomingCreditDedupHash(
            sourcePackage = "uz.uzumbank.mobile",
            notificationKey = "credit_key_1",
            bodyText = "пополнение 50 000 сум",
            postedTimeMs = 1_735_000_005_000L,
        )
        assertEquals(h1, h2)
    }
}
