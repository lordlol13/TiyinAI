package uz.tingeai.argon.config

import uz.tingeai.argon.BuildConfig

internal object QaRuntimePolicy {
    const val QA_APPLICATION_ID_SUFFIX = ".qa"
    const val QA_MAX_TRANSFER_TIYIN = 100_000L
    const val PROD_VAULT_DB_NAME = "argon_vault.db"
    const val QA_VAULT_DB_NAME = "argon_vault_qa.db"

    fun isQaBuild(isQa: Boolean = BuildConfig.IS_QA_BUILD): Boolean = isQa

    fun vaultDbFileName(isQa: Boolean = BuildConfig.IS_QA_BUILD): String =
        if (isQa) QA_VAULT_DB_NAME else PROD_VAULT_DB_NAME

    fun isBankHandoffDisabled(disableHandoff: Boolean = BuildConfig.QA_DISABLE_BANK_HANDOFF): Boolean =
        disableHandoff

    fun maxSimulatedTransferTiyin(
        isQa: Boolean = BuildConfig.IS_QA_BUILD,
        configuredLimit: Long = BuildConfig.QA_MAX_TRANSFER_TIYIN,
    ): Long? {
        if (!isQa) return null
        return if (configuredLimit > 0L) configuredLimit else QA_MAX_TRANSFER_TIYIN
    }

    fun isSimulatedTransferAmountAllowed(
        amountTiyin: Long,
        isQa: Boolean = BuildConfig.IS_QA_BUILD,
        configuredLimit: Long = BuildConfig.QA_MAX_TRANSFER_TIYIN,
    ): Boolean {
        if (amountTiyin <= 0L) return false
        val limit = maxSimulatedTransferTiyin(isQa = isQa, configuredLimit = configuredLimit) ?: return true
        return amountTiyin <= limit
    }
}
