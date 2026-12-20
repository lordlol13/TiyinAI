package uz.tingeai.argon.notifications

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import uz.tingeai.argon.MainActivity
import java.util.Locale

/**
 * F3.8 / I-06: Канал «Поделиться текстом SMS / Telegram / WhatsApp / чека в Tiyin» (`ACTION_SEND text/plain`).
 * Всегда передаёт текст как черновик в открываемый UI `MainActivity` (`EXTRA_SHARED_*`),
 * чтобы пользователь явно подтвердил операцию перед записью в книгу или платежом.
 * Никогда не вызывает `ingestSharedText` или загрузку/инференс LLM напрямую.
 */
class ShareReceiverActivity : Activity() {
    companion object {
        const val EXTRA_SHARED_MESSAGE_TEXT = "uz.tingeai.argon.EXTRA_SHARED_MESSAGE_TEXT"
        const val EXTRA_SHARED_SOURCE_CHANNEL = "uz.tingeai.argon.EXTRA_SHARED_SOURCE_CHANNEL"

        internal fun isPlainTextMimeType(mimeType: String?): Boolean {
            val normalized = mimeType?.trim()?.lowercase(Locale.US) ?: return false
            return normalized == "text/plain" ||
                normalized.startsWith("text/plain;") ||
                normalized.startsWith("text/plain ")
        }

        internal fun resolveSourceChannel(referrerHost: String?): String {
            val callerPkg = referrerHost?.lowercase(Locale.US).orEmpty()
            return when {
                callerPkg.contains("telegram") -> "Telegram"
                callerPkg.contains("whatsapp") -> "WhatsApp"
                else -> "SMS"
            }
        }

        internal fun handleShareIntent(
            intent: Intent?,
            referrerHost: String?
        ): ShareIngestDecision {
            val sharedText = (intent?.getStringExtra(Intent.EXTRA_TEXT)
                ?: intent?.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString())
            return handleShareFields(
                action = intent?.action,
                mimeType = intent?.type,
                sharedTextRaw = sharedText,
                referrerHost = referrerHost
            )
        }

        internal fun handleShareFields(
            action: String?,
            mimeType: String?,
            sharedTextRaw: String?,
            referrerHost: String?
        ): ShareIngestDecision {
            val channel = resolveSourceChannel(referrerHost)
            if (action != Intent.ACTION_SEND || !isPlainTextMimeType(mimeType)) {
                return ShareIngestDecision(forwardText = null, toastMsg = null, channel = channel)
            }
            val sharedText = sharedTextRaw?.trim().orEmpty()
            if (sharedText.isEmpty()) {
                return ShareIngestDecision(forwardText = null, toastMsg = null, channel = channel)
            }
            return ShareIngestDecision(forwardText = sharedText, toastMsg = null, channel = channel)
        }
    }

    internal data class ShareIngestDecision(
        val forwardText: String?,
        val toastMsg: String?,
        val channel: String
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val decision = handleShareIntent(intent = intent, referrerHost = referrer?.host)
        launchMainAndFinish(decision.forwardText, decision.channel)
    }

    private fun buildMainLaunchIntent(
        context: Context,
        forwardText: String?,
        forwardChannel: String
    ): Intent {
        return Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (!forwardText.isNullOrEmpty()) {
                putExtra(EXTRA_SHARED_MESSAGE_TEXT, forwardText)
                putExtra(EXTRA_SHARED_SOURCE_CHANNEL, forwardChannel)
            }
        }
    }

    private fun launchMainAndFinish(forwardText: String?, forwardChannel: String) {
        startActivity(buildMainLaunchIntent(this, forwardText, forwardChannel))
        finish()
    }
}
