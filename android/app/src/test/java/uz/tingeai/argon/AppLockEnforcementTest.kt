package uz.tingeai.argon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uz.tingeai.argon.ui.AppLockState
import uz.tingeai.argon.ui.WalletViewModel
import uz.tingeai.argon.ui.lockScreenModeFor
import uz.tingeai.argon.ui.screens.PinLockMode
import uz.tingeai.argon.ui.web.TiyinWebAssets

/**
 * Regression guard for the lock bypass introduced in 9f9a97d, where PIN_REQUIRED rendered the
 * wallet. MainActivity draws [lockScreenModeFor]'s screen over the wallet and the bridge refuses
 * requests through [TiyinWebAssets.lockGateStatus].
 */
class AppLockEnforcementTest {

    @Test
    fun lockedStatesMapToALockScreenAndUnlockedStatesDoNot() {
        assertEquals(PinLockMode.UNLOCK, lockScreenModeFor(AppLockState.PIN_REQUIRED))
        assertEquals(PinLockMode.SETUP, lockScreenModeFor(AppLockState.PIN_SETUP_PROMPT))
        assertNull(lockScreenModeFor(AppLockState.UNLOCKED_PIN))
        assertNull(lockScreenModeFor(AppLockState.UNLOCKED_DEMO))
        assertNull(lockScreenModeFor(AppLockState.LOADING))
    }

    @Test
    fun everyAppLockStateIsDecidedExplicitly() {
        // Adding a new state must not silently fall through to "show the wallet".
        val locked = AppLockState.entries.filter { lockScreenModeFor(it) != null }.toSet()
        assertEquals(setOf(AppLockState.PIN_REQUIRED, AppLockState.PIN_SETUP_PROMPT), locked)
    }

    @Test
    fun bridgeRefusesRequestsWhileLocked() {
        assertEquals(423, TiyinWebAssets.lockGateStatus(locked = true))
        assertNull(TiyinWebAssets.lockGateStatus(locked = false))
    }

    @Test
    fun backgroundingWithPinShowsTheUnlockScreen() {
        val vm = WalletViewModel()
        vm.onPinSetupCompleted()
        assertNull(lockScreenModeFor(vm.uiState.value.lockState))
        vm.leaveForeground(1_000L, screenOn = false)
        assertEquals(PinLockMode.UNLOCK, lockScreenModeFor(vm.uiState.value.lockState))
        vm.onPinUnlocked()
        assertNull(lockScreenModeFor(vm.uiState.value.lockState))
    }

    @Test
    fun pinSetupCanBeRequestedFromDemoModeOnly() {
        val vm = WalletViewModel()
        vm.onSkipDemoMode()
        vm.requestPinSetup()
        assertEquals(AppLockState.PIN_SETUP_PROMPT, vm.uiState.value.lockState)
    }

    @Test
    fun pinSetupIsIgnoredWhenAPinAlreadyExists() {
        // The setup screen offers "skip", which would mark an existing PIN as unset.
        val vm = WalletViewModel()
        vm.onPinSetupCompleted()
        vm.requestPinSetup()
        assertEquals(AppLockState.UNLOCKED_PIN, vm.uiState.value.lockState)
    }

    @Test
    fun webViewNeverResumesWhileAppLockIsShown() {
        assertFalse(uz.tingeai.argon.ui.web.shouldResumeWebView(locked = true, lifecycleResumed = true))
        assertFalse(uz.tingeai.argon.ui.web.shouldResumeWebView(locked = true, lifecycleResumed = false))
        assertFalse(uz.tingeai.argon.ui.web.shouldResumeWebView(locked = false, lifecycleResumed = false))
        assertTrue(uz.tingeai.argon.ui.web.shouldResumeWebView(locked = false, lifecycleResumed = true))
    }
}
