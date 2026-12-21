package uz.tingeai.argon

import android.content.Context
import android.os.Looper
import android.webkit.WebView
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import uniffi.argon_core.ArgonCoreInterface
import uniffi.argon_core.Card
import uniffi.argon_core.CardNetwork
import uniffi.argon_core.CategorySpendSummary
import uniffi.argon_core.RailMode
import uniffi.argon_core.WalletSnapshot
import uz.tingeai.argon.security.AppLockManager
import uz.tingeai.argon.security.PinVerifyResult
import uz.tingeai.argon.ui.AppLockState
import uz.tingeai.argon.ui.WalletViewModel
import uz.tingeai.argon.ui.lockScreenModeFor
import uz.tingeai.argon.ui.screens.PinLockMode
import uz.tingeai.argon.ui.web.TiyinWebBridge
import org.json.JSONObject
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PinUnlockWebSyncTest {

    private lateinit var activity: FragmentActivity
    private lateinit var webView: RecordingWebView
    private lateinit var scope: CoroutineScope
    private lateinit var snapshotCalls: AtomicInteger
    private lateinit var fakeCore: ArgonCoreInterface

    private class RecordingWebView(ctx: Context) : WebView(ctx) {
        val scripts = mutableListOf<String>()
        val lockedAtEmit = mutableListOf<Pair<String, Boolean>>()
        var lockStateReader: (() -> Boolean)? = null

        override fun post(action: Runnable?): Boolean {
            if (action == null) return false
            action.run()
            return true
        }

        override fun evaluateJavascript(script: String, resultCallback: android.webkit.ValueCallback<String>?) {
            scripts.add(script)
            val lockVal = lockStateReader?.invoke() ?: false
            lockedAtEmit.add(script to lockVal)
            resultCallback?.onReceiveValue("null")
        }
    }

    @Before
    fun setUp() {
        activity = Robolectric.buildActivity(FragmentActivity::class.java).create().start().resume().get()
        webView = RecordingWebView(activity)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        snapshotCalls = AtomicInteger(0)
        AppLockManager.clearPin(activity)
        AppLockManager.setDemoModeSkipped(activity, false)

        val sampleCard = Card(
            id = "card_1",
            panMasked = "4187 **** **** 4911",
            cardLast4 = "4911",
            network = CardNetwork.VISA,
            issuerName = "Uzum Bank",
            balanceTiyin = 50_000_000L,
            isDefault = true,
        )

        fakeCore = Proxy.newProxyInstance(
            ArgonCoreInterface::class.java.classLoader,
            arrayOf(ArgonCoreInterface::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getWalletSnapshot" -> {
                    snapshotCalls.incrementAndGet()
                    WalletSnapshot(
                        cards = listOf(sampleCard),
                        totalBalanceTiyin = 50_000_000L,
                        contacts = emptyList(),
                        transactions = emptyList(),
                        recurringBills = emptyList(),
                        chatFeed = emptyList(),
                        activeChatCount = 0u,
                    )
                }
                "getRailMode" -> RailMode.DEMO
                "getMonthlySpendByCategory" -> listOf(
                    CategorySpendSummary("GROCERIES", 1_000_000L, 1L)
                )
                else -> null
            }
        } as ArgonCoreInterface
    }

    @After
    fun tearDown() {
        scope.cancel()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun invokeBridgeRequest(
        bridge: TiyinWebBridge,
        reqId: String,
        method: String,
        path: String,
        body: String = "{}",
    ): Pair<Int, JSONObject> {
        webView.scripts.clear()
        bridge.request(reqId, method, path, body)
        val deadline = System.currentTimeMillis() + 5_000L
        while (webView.scripts.isEmpty() && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        check(webView.scripts.isNotEmpty()) { "Timed out waiting for bridge response for $method $path" }
        val script = webView.scripts.last()
        val match = Regex("""__tiyinNativeResolve\("[^"]+",\s*(\d+),\s*(".*")\);""").find(script)
            ?: error("Unexpected JS resolve call: $script")
        val status = match.groupValues[1].toInt()
        val unescapedJson = JSONObject("""{"v":${match.groupValues[2]}}""").getString("v")
        return status to JSONObject(unescapedJson)
    }

    @Test
    fun newFourDigitPinsAndLegacySixDigitPinsUseTheirOwnLengths() {
        val prefs = activity.getSharedPreferences("argon_app_lock_prefs", Context.MODE_PRIVATE)
        AppLockManager.setPinWithPrefs(prefs, "246810")
        prefs.edit().remove("pin_length").commit()
        assertEquals(6, AppLockManager.configuredPinLength(activity))
        assertTrue(AppLockManager.verifyPin(activity, "2468") is PinVerifyResult.InvalidFormat)
        assertTrue(AppLockManager.verifyPin(activity, "246810") is PinVerifyResult.Success)

        assertEquals(4, AppLockManager.PIN_LENGTH)
        AppLockManager.setPin(activity, "0123")
        assertEquals(4, AppLockManager.configuredPinLength(activity))
        assertTrue(AppLockManager.verifyPin(activity, "0124") is PinVerifyResult.WrongPin)
        assertTrue(AppLockManager.verifyPin(activity, "0123") is PinVerifyResult.Success)
    }

    @Test
    fun coldStartWithPinBlocksProtectedRoutesUntilCorrectPinUnlocks() {
        AppLockManager.setPin(activity, "2468")
        assertTrue(AppLockManager.isPinSet(activity))

        // On cold start with a configured PIN, lockState resolves to PIN_REQUIRED before any WebView access.
        val vm = WalletViewModel()
        assertEquals(PinLockMode.UNLOCK, lockScreenModeFor(AppLockState.PIN_REQUIRED))

        val bridge = TiyinWebBridge(
            core = fakeCore,
            activity = activity,
            webView = webView,
            scope = scope,
            initialLocked = true,
        )
        webView.lockStateReader = { bridge.isBridgeLocked() }

        assertTrue(bridge.isLocked())
        val (sState, jState) = invokeBridgeRequest(bridge, "r1", "GET", "/api/state")
        assertEquals(423, sState)
        assertEquals("APP_LOCKED", jState.getString("error_code"))
        val (sAnalytics, jAnalytics) = invokeBridgeRequest(bridge, "r2", "GET", "/api/analytics")
        assertEquals(423, sAnalytics)
        assertEquals("APP_LOCKED", jAnalytics.getString("error_code"))
        val (sTransfer, jTransfer) = invokeBridgeRequest(
            bridge,
            "r3",
            "POST",
            "/api/transfer",
            """{"source_card_id":"card_1","contact_id":"ct_1","amount_tiyin":1000}""",
        )
        assertEquals(423, sTransfer)
        assertEquals("APP_LOCKED", jTransfer.getString("error_code"))
        assertEquals("Core must never be called while locked", 0, snapshotCalls.get())

        val wrong = AppLockManager.verifyPin(activity, "1111")
        assertTrue(wrong is PinVerifyResult.WrongPin)
        assertTrue(bridge.isLocked())
        assertEquals(423, invokeBridgeRequest(bridge, "r4", "GET", "/api/state").first)
        assertEquals(0, snapshotCalls.get())

        val correct = AppLockManager.verifyPin(activity, "2468")
        assertTrue(correct is PinVerifyResult.Success)
        vm.onPinUnlocked()
        assertEquals(AppLockState.UNLOCKED_PIN, vm.uiState.value.lockState)

        // Strict ordering: setLocked(false) must happen before JS unlock notification.
        bridge.setLocked(false)
        bridge.emitLockStateChanged(false)
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(bridge.isLocked())
        val unlockEmit = webView.lockedAtEmit.lastOrNull { it.first.contains("__tiyinLockStateChanged(false,") }
        checkNotNull(unlockEmit) { "Expected __tiyinLockStateChanged(false, epoch) emission" }
        assertFalse("Bridge must already be unlocked when JS event fires", unlockEmit.second)

        val (okStatus, okJson) = invokeBridgeRequest(bridge, "r5", "GET", "/api/state")
        assertEquals(200, okStatus)
        assertEquals(50_000_000L, okJson.getLong("total_balance_tiyin"))
        assertEquals(1, snapshotCalls.get())
    }

    @Test
    fun backgroundForegroundAndRepeatedLockUnlockCyclesRemainDeterministic() {
        val vm = WalletViewModel()
        vm.onPinSetupCompleted()
        val bridge = TiyinWebBridge(
            core = fakeCore,
            activity = activity,
            webView = webView,
            scope = scope,
            initialLocked = false,
        )
        webView.lockStateReader = { bridge.isBridgeLocked() }

        repeat(3) { cycle ->
            // Short background (<30s, screen on) stays unlocked.
            vm.leaveForeground(nowMs = 10_000L + cycle * 100_000L, screenOn = true)
            vm.returnToForeground(nowMs = 15_000L + cycle * 100_000L)
            assertEquals(AppLockState.UNLOCKED_PIN, vm.uiState.value.lockState)

            // Long background (>=30s) locks app and blocks protected routes.
            vm.leaveForeground(nowMs = 20_000L + cycle * 100_000L, screenOn = true)
            vm.returnToForeground(nowMs = 55_000L + cycle * 100_000L)
            assertEquals(AppLockState.PIN_REQUIRED, vm.uiState.value.lockState)
            bridge.setLocked(true)
            bridge.emitLockStateChanged(true)
            shadowOf(Looper.getMainLooper()).idle()

            assertEquals(423, invokeBridgeRequest(bridge, "lk-$cycle", "GET", "/api/state").first)

            // Unlock immediately restores access.
            vm.onPinUnlocked()
            assertEquals(AppLockState.UNLOCKED_PIN, vm.uiState.value.lockState)
            bridge.setLocked(false)
            bridge.emitLockStateChanged(false)
            shadowOf(Looper.getMainLooper()).idle()

            val (status, json) = invokeBridgeRequest(bridge, "ul-$cycle", "GET", "/api/state")
            assertEquals(200, status)
            assertEquals(1, json.getJSONArray("cards").length())
        }
    }

    @Test
    fun demoModeWithoutPinIsImmediatelyUnlocked() {
        AppLockManager.setDemoModeSkipped(activity, true)
        val vm = WalletViewModel()
        vm.onSkipDemoMode()
        assertEquals(AppLockState.UNLOCKED_DEMO, vm.uiState.value.lockState)
        assertNull(lockScreenModeFor(vm.uiState.value.lockState))

        val bridge = TiyinWebBridge(
            core = fakeCore,
            activity = activity,
            webView = webView,
            scope = scope,
            initialLocked = false,
        )
        assertFalse(bridge.isLocked())
        val (status, json) = invokeBridgeRequest(bridge, "demo-1", "GET", "/api/state")
        assertEquals(200, status)
        assertEquals(50_000_000L, json.getLong("total_balance_tiyin"))
    }

    @Test
    fun biometricUnlockCallbackClearsLockoutAndUnlocksBridgeDeterministically() {
        AppLockManager.setPin(activity, "6543")
        repeat(5) {
            AppLockManager.verifyPin(activity, "0000")
        }
        assertTrue(AppLockManager.getLockoutRemainingMs(activity) > 0L)

        val vm = WalletViewModel()
        vm.lockAppIfPinSet()
        val bridge = TiyinWebBridge(
            core = fakeCore,
            activity = activity,
            webView = webView,
            scope = scope,
            initialLocked = true,
        )

        AppLockManager.resetLockoutOnBiometricSuccess(activity)
        assertEquals(0L, AppLockManager.getLockoutRemainingMs(activity))
        vm.onPinUnlocked()
        assertEquals(AppLockState.UNLOCKED_PIN, vm.uiState.value.lockState)
        bridge.setLocked(false)
        bridge.emitLockStateChanged(false)
        shadowOf(Looper.getMainLooper()).idle()

        val (status, _) = invokeBridgeRequest(bridge, "bio-1", "GET", "/api/state")
        assertEquals(200, status)
    }

    @Test
    fun lockingDuringInFlightBridgeRequestReturns423AndAdvancesMonotonicEpoch() {
        val enteredSnapshot = java.util.concurrent.CountDownLatch(1)
        val allowSnapshotFinish = java.util.concurrent.CountDownLatch(1)

        val slowCore = Proxy.newProxyInstance(
            ArgonCoreInterface::class.java.classLoader,
            arrayOf(ArgonCoreInterface::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getWalletSnapshot" -> {
                    enteredSnapshot.countDown()
                    allowSnapshotFinish.await(2, java.util.concurrent.TimeUnit.SECONDS)
                    WalletSnapshot(
                        cards = emptyList(),
                        totalBalanceTiyin = 99_999_000L,
                        contacts = emptyList(),
                        transactions = emptyList(),
                        recurringBills = emptyList(),
                        chatFeed = emptyList(),
                        activeChatCount = 0u,
                    )
                }
                "getRailMode" -> RailMode.DEMO
                else -> null
            }
        } as ArgonCoreInterface

        val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val bridge = TiyinWebBridge(
                core = slowCore,
                activity = activity,
                webView = webView,
                scope = ioScope,
                initialLocked = false,
            )
            val initialEpoch = bridge.getLockEpoch()
            webView.scripts.clear()
            bridge.request("inflight-1", "GET", "/api/state", "{}")
            assertTrue(
                "Expected request to enter getWalletSnapshot",
                enteredSnapshot.await(2, java.util.concurrent.TimeUnit.SECONDS),
            )

            // Lock while the IO request is actively executing.
            bridge.setLocked(true)
            bridge.emitLockStateChanged(true)
            assertTrue(bridge.getLockEpoch() > initialEpoch)
            val lockedEpoch = bridge.getLockEpoch()
            allowSnapshotFinish.countDown()

            val deadline = System.currentTimeMillis() + 5_000L
            while (webView.scripts.none { it.contains("__tiyinNativeResolve(\"inflight-1\"") } &&
                System.currentTimeMillis() < deadline
            ) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(5)
            }
            val resolveScript = webView.scripts.firstOrNull { it.contains("__tiyinNativeResolve(\"inflight-1\"") }
                ?: error("Timed out waiting for inflight-1 response")
            assertTrue("Expected HTTP 423 APP_LOCKED instead of leaking 200: $resolveScript", resolveScript.contains(", 423,"))
            assertTrue(resolveScript.contains("APP_LOCKED"))
            assertFalse("Protected balance must not leak", resolveScript.contains("99999000"))

            // Rapid unlock advances epoch monotonically and includes epoch in JS callback.
            bridge.setLocked(false)
            bridge.emitLockStateChanged(false)
            assertTrue(bridge.getLockEpoch() > lockedEpoch)
            assertTrue(
                webView.scripts.any {
                    it.contains("__tiyinLockStateChanged(false, ${bridge.getLockEpoch()})")
                },
            )
        } finally {
            ioScope.cancel()
        }
    }
}
