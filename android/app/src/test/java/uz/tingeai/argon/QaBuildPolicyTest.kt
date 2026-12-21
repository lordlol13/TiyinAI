package uz.tingeai.argon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uz.tingeai.argon.config.QaRuntimePolicy

class QaBuildPolicyTest {

    @Test
    fun buildConfigMatchesActiveVariantContract() {
        if (BuildConfig.IS_QA_BUILD) {
            assertEquals("uz.tingeai.argon.qa", BuildConfig.APPLICATION_ID)
            assertTrue(BuildConfig.QA_DISABLE_BANK_HANDOFF)
            assertEquals(100_000L, BuildConfig.QA_MAX_TRANSFER_TIYIN)
            assertEquals(QaRuntimePolicy.QA_VAULT_DB_NAME, QaRuntimePolicy.vaultDbFileName())
            assertTrue(QaRuntimePolicy.isBankHandoffDisabled())
            assertTrue(QaRuntimePolicy.isSimulatedTransferAmountAllowed(100_000L))
            assertFalse(QaRuntimePolicy.isSimulatedTransferAmountAllowed(100_001L))
        } else {
            assertEquals("uz.tingeai.argon", BuildConfig.APPLICATION_ID)
            assertFalse(BuildConfig.QA_DISABLE_BANK_HANDOFF)
            assertEquals(0L, BuildConfig.QA_MAX_TRANSFER_TIYIN)
            assertEquals(QaRuntimePolicy.PROD_VAULT_DB_NAME, QaRuntimePolicy.vaultDbFileName())
            assertFalse(QaRuntimePolicy.isBankHandoffDisabled())
            assertNull(QaRuntimePolicy.maxSimulatedTransferTiyin())
            assertTrue(QaRuntimePolicy.isSimulatedTransferAmountAllowed(500_000_00L))
        }
    }

    @Test
    fun qaPolicyIsolatesStorageAndEnforces1000UzsTransferCap() {
        assertEquals("argon_vault_qa.db", QaRuntimePolicy.vaultDbFileName(isQa = true))
        assertEquals("argon_vault.db", QaRuntimePolicy.vaultDbFileName(isQa = false))

        assertTrue(QaRuntimePolicy.isBankHandoffDisabled(disableHandoff = true))
        assertFalse(QaRuntimePolicy.isBankHandoffDisabled(disableHandoff = false))

        assertEquals(100_000L, QaRuntimePolicy.maxSimulatedTransferTiyin(isQa = true, configuredLimit = 100_000L))
        assertEquals(100_000L, QaRuntimePolicy.maxSimulatedTransferTiyin(isQa = true, configuredLimit = 0L))
        assertNull(QaRuntimePolicy.maxSimulatedTransferTiyin(isQa = false, configuredLimit = 100_000L))

        assertFalse(QaRuntimePolicy.isSimulatedTransferAmountAllowed(0L, isQa = true, configuredLimit = 100_000L))
        assertFalse(QaRuntimePolicy.isSimulatedTransferAmountAllowed(-1L, isQa = true, configuredLimit = 100_000L))
        assertTrue(QaRuntimePolicy.isSimulatedTransferAmountAllowed(1L, isQa = true, configuredLimit = 100_000L))
        assertTrue(QaRuntimePolicy.isSimulatedTransferAmountAllowed(100_000L, isQa = true, configuredLimit = 100_000L))
        assertFalse(QaRuntimePolicy.isSimulatedTransferAmountAllowed(100_001L, isQa = true, configuredLimit = 100_000L))
        assertFalse(QaRuntimePolicy.isSimulatedTransferAmountAllowed(5_000_000L, isQa = true, configuredLimit = 100_000L))
    }
}
