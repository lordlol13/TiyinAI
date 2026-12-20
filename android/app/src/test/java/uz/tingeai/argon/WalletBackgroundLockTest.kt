package uz.tingeai.argon

import org.junit.Assert.assertEquals
import org.junit.Test
import uz.tingeai.argon.ui.AppLockState
import uz.tingeai.argon.ui.WalletViewModel

class WalletBackgroundLockTest {
    @Test fun shortPickerRoundTripKeepsSessionButThirtySecondsLocksIt() {
        val vm = WalletViewModel()
        vm.onPinSetupCompleted()
        vm.leaveForeground(100L, true)
        vm.returnToForeground(30_099L)
        assertEquals(AppLockState.UNLOCKED_PIN, vm.uiState.value.lockState)
        vm.leaveForeground(40_000L, true)
        vm.returnToForeground(70_000L)
        assertEquals(AppLockState.PIN_REQUIRED, vm.uiState.value.lockState)
    }

    @Test fun screenOffLocksImmediatelyAndDemoDoesNotRequireAnUnsetPin() {
        val vm = WalletViewModel()
        vm.onSkipDemoMode()
        vm.leaveForeground(1L, false)
        vm.returnToForeground(60_000L)
        assertEquals(AppLockState.UNLOCKED_DEMO, vm.uiState.value.lockState)
        vm.onPinSetupCompleted()
        vm.leaveForeground(70_000L, false)
        assertEquals(AppLockState.PIN_REQUIRED, vm.uiState.value.lockState)
    }
}
