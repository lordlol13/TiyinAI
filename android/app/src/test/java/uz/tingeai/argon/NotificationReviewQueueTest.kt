package uz.tingeai.argon

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import uniffi.argon_core.ArgonCoreInterface
import uniffi.argon_core.Card
import uniffi.argon_core.CardNetwork
import uniffi.argon_core.ChatItem
import uniffi.argon_core.IngestOutcome
import uniffi.argon_core.ReconcileResult
import uniffi.argon_core.TransactionReceipt
import uz.tingeai.argon.notifications.ArgonNotificationListenerService
import java.lang.reflect.Proxy

@RunWith(RobolectricTestRunner::class)
class NotificationReviewQueueTest {

    @Test
    fun nonAllowlistedCaptureQueuesReviewItemWithoutWritingLedger() = runBlocking {
        var enqueueCalls = 0
        var directDedupCalls = 0

        val card = Card(
            id = "card_1",
            panMasked = "8600 **** **** 4911",
            cardLast4 = "4911",
            network = CardNetwork.UZCARD,
            issuerName = "Uzum Bank",
            balanceTiyin = 1_000_000L,
            isDefault = true,
        )

        val core = Proxy.newProxyInstance(
            ArgonCoreInterface::class.java.classLoader,
            arrayOf(ArgonCoreInterface::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "reconcileIncomingNotification" -> ReconcileResult.NoMatch
                "ingestNotificationWithTitle" -> IngestOutcome.IgnoredNotAllowed
                "ingestSharedText" -> IngestOutcome.UnmatchedNotification
                "listUserCards" -> listOf(card)
                "enqueueCapturedCreditReview" -> {
                    enqueueCalls++
                    ChatItem(
                        id = "ci_review_1",
                        role = "assistant",
                        triggerKind = "CAPTURED_CREDIT_REVIEW",
                        triggerRefId = "dedup_1",
                        triggerScope = "card_1",
                        bodyText = "Обнаружено поступление 50 000 сум — подтвердить зачисление?",
                        status = "ACTIVE",
                        remindAt = null,
                        pendingTxId = null,
                        createdAt = 1_735_000_000L,
                    )
                }
                "recordIncomingTransferDedup" -> {
                    directDedupCalls++
                    TransactionReceipt(
                        transactionId = "tx_1",
                        pendingTxId = "ptx_1",
                        amountTiyin = 5_000_000L,
                        newBalanceTiyin = 6_000_000L,
                        executedAt = 1_735_000_000L,
                    )
                }
                else -> null
            }
        } as ArgonCoreInterface

        val service = ArgonNotificationListenerService()
        val handled = service.processNotificationFields(
            sourcePackage = "org.telegram.messenger",
            title = "Uzum Bot",
            bigText = null,
            text = "Пополнение +50 000 сум на карту *4911",
            textLines = null,
            postedEpochSec = 1_735_000_000L,
            coreProvider = { core },
            onVaultUpdated = {},
            captureAllApps = true,
        )

        assertTrue(handled)
        assertEquals(1, enqueueCalls)
        assertEquals(0, directDedupCalls)
    }

    @Test
    fun untrustedAppDebitNotificationNeverReconcilesPendingHandoff() = runBlocking {
        var reconcileCalls = 0
        var ingestCalls = 0
        val core = Proxy.newProxyInstance(
            ArgonCoreInterface::class.java.classLoader,
            arrayOf(ArgonCoreInterface::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "reconcileIncomingNotification" -> {
                    reconcileCalls++
                    ReconcileResult.Confirmed(
                        pendingTxId = "ptx_should_not_confirm",
                        transactionId = "tx_bad",
                        bank = "FakeBank",
                        amountUzs = 500_000L,
                        amountTiyin = 50_000_000L,
                        newBalanceTiyin = 0L,
                    )
                }
                "ingestNotificationWithTitle" -> {
                    ingestCalls++
                    IngestOutcome.IgnoredNotAllowed
                }
                "ingestSharedText" -> IngestOutcome.UnmatchedNotification
                else -> null
            }
        } as ArgonCoreInterface

        val service = ArgonNotificationListenerService()
        service.processNotificationFields(
            sourcePackage = "com.whatsapp",
            title = "Unknown",
            bigText = null,
            text = "Перевод 500 000 сум выполнен",
            textLines = null,
            postedEpochSec = 1_735_000_100L,
            coreProvider = { core },
            onVaultUpdated = {},
            captureAllApps = true,
        )

        assertEquals(0, reconcileCalls)
        assertEquals(1, ingestCalls)
    }
}
