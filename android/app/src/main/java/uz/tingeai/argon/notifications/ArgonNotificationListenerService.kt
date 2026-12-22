package uz.tingeai.argon.notifications

import android.app.Notification
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.annotation.VisibleForTesting
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import uniffi.argon_core.ArgonCoreInterface
import uniffi.argon_core.CoreException
import uniffi.argon_core.IngestOutcome
import uniffi.argon_core.ReconcileResult
import uz.tingeai.argon.EngineHolder
import uz.tingeai.argon.payments.VerifiedBankRegistry
import java.security.MessageDigest
import java.util.Collections
import java.util.Locale

internal data class ParsedOutgoingDebit(
    val bank: String,
    val amountUzs: Long,
    val rawHash: String,
    val amountTiyin: Long = amountUzs * 100L
)

data class CapturedNotificationRecord(
    val id: String,
    val sourcePackage: String,
    val title: String,
    val maskedText: String,
    val outcome: String,
    val amountTiyin: Long?,
    val timestampSec: Long
)

object NotificationCaptureStore {
    private const val PREFS_NOTIF = "argon_notification_prefs"
    private const val KEY_CAPTURE_ALL_APPS = "capture_all_apps_enabled"
    private const val MAX_RECORDS = 25

    private val records = Collections.synchronizedList(ArrayList<CapturedNotificationRecord>())

    fun isCaptureAllAppsEnabled(context: Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NOTIF, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_CAPTURE_ALL_APPS, false)
    }

    fun setCaptureAllAppsEnabled(context: Context, enabled: Boolean) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NOTIF, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_CAPTURE_ALL_APPS, enabled).apply()
    }

    fun recordEvent(item: CapturedNotificationRecord) {
        synchronized(records) {
            records.add(0, item)
            while (records.size > MAX_RECORDS) {
                records.removeAt(records.lastIndex)
            }
        }
    }

    fun recentEvents(): List<CapturedNotificationRecord> {
        synchronized(records) {
            return records.toList()
        }
    }

    fun clear() {
        synchronized(records) { records.clear() }
    }

    @VisibleForTesting
    internal fun clearForTest() {
        clear()
    }
}

class ArgonNotificationListenerService : NotificationListenerService() {
    companion object {
        @Volatile
        internal var testCoreProviderOverride: ((android.content.Context) -> ArgonCoreInterface)? = null

        internal const val MAX_SAFE_AMOUNT_TIYIN: Long = 100_000_000_000_000L

        private val OUTGOING_DEBIT_KEYWORDS = listOf(
            "перевод", "переведено", "списание", "списано", "оплата", "оплачено",
            "покупка", "отправлено", "perevod", "spisanie", "oplata", "pokupka",
            "o'tkazma", "o‘tkazma", "o’tkazma", "otkazma", "yechildi", "yechib olindi",
            "to'lov", "to‘lov", "to’lov", "tolov", "chiqim", "xarid", "sotib olish",
            "transfer", "debit", "sent", "payment"
        )

        private val INCOMING_OR_BILL_EXCLUSIONS = listOf(
            "пополнение", "пополнено", "зачисление", "зачислено", "получен перевод", "поступило",
            "входящий перевод", "kirim", "tushum", "qabul qilindi",
            "to'ldirildi", "to‘ldirildi", "to’ldirildi", "toldirildi", "keldi",
            "popolnenie", "zachislenie", "zachisleno", "incoming", "received", "credited",
            "счёт за", "счет за", "счёт к оплате", "счет к оплате"
        )

        private val BALANCE_TAIL_MARKERS = listOf(
            "остаток", "ostatok", "баланс", "balans", "qoldiq", "доступно", "balance", "ost.", "ост."
        )

        private val BALANCE_TAIL_REGEX = Regex(
            pattern = """(?i)(?<![\p{L}\p{N}])(?:остаток|ostatok|баланс|balans|qoldiq|доступно|balance|ost\.|ост\.)(?=$|[\s:.,;-])"""
        )

        private val FULL_OR_MASKED_PAN_REGEX = Regex(
            pattern = """\b[0-9]{4}[\s*-]*(?:[0-9]{4}|\*{4}|•{4})[\s*-]*(?:[0-9]{4}|\*{4}|•{4})[\s*-]*[0-9]{4}\b"""
        )

        private val KEYWORD_CARD_SUFFIX_REGEX = Regex(
            pattern = """(?i)(?<![\p{L}\p{N}])(?:карт[аы]?|karta|card)\s*(?:№|#)?\s*(?:\*+|•+|\.{2,4})?\s*[0-9]{4}\b"""
        )

        private val MASKED_CARD_SUFFIX_REGEX = Regex(
            pattern = """(?:\*{1,4}|•{1,4}|\.{3,4})\s*[0-9]{4}\b"""
        )

        private val CURRENCY_PATTERN = """(?:сум|sum|so['‘’`]m|som|uzs)"""

        private val UZS_AMOUNT_REGEX = Regex(
            pattern = """(?<![\p{L}\p{N}*•/])([0-9]+(?:(?:[ \u00A0\u202F]+[0-9]+)|(?:[.,][0-9]+))*)\s*$CURRENCY_PATTERN(?=$|[\s.,;:!?)\]])""",
            option = RegexOption.IGNORE_CASE
        )

        private val SPACE_THOUSANDS_INT_REGEX = Regex("""^[0-9]{1,3}(?:[ \u00A0\u202F]+[0-9]{3})+$""")
        private val COMMA_THOUSANDS_INT_REGEX = Regex("""^[0-9]{1,3}(?:,[0-9]{3})+$""")
        private val DOT_THOUSANDS_INT_REGEX = Regex("""^[0-9]{1,3}(?:\.[0-9]{3})+$""")
        private val PLAIN_INT_REGEX = Regex("""^[0-9]+$""")

        private val BANK_AND_SMS_SOURCE_PACKAGES: Set<String> = (
            VerifiedBankRegistry.allBanks.map { it.packageName.lowercase(Locale.US) } +
                listOf(
                    "uz.uzumbank.mobile",
                    "uz.uzum.app",
                    "uz.tbcbank.mobile",
                    "uz.avo.app",
                    "ge.space.app.uzbekistan",
                    "uz.paynet.flagship_mobile",
                    "uz.ipakyulibank.mobile",
                    "uz.ipotekabank.mobile",
                    "uz.nbu.milliy",
                    "uz.sqb.mobile",
                    "uz.anorbank.app",
                    "uz.hamkorbank.mobile",
                    "uz.aloqabank.zoomrad",
                    "uz.agrobank.mobile",
                    "uz.xazna.app",
                    "uz.asakabank.mobile",
                    "uz.ofb.mobile",
                    "uz.tengebank.mobile",
                    "uz.infinbank.mobile",
                    "uz.humans.app",
                    "uz.oson.app",
                    "uz.beepul.app",
                    "com.google.android.apps.messaging",
                    "com.samsung.android.messaging",
                    "com.android.mms",
                    "com.miui.mms",
                    "com.oneplus.mms",
                    "com.huawei.message",
                    "com.vivo.message",
                    "com.oppo.mms",
                    "com.coloros.mms",
                    "com.realme.mms",
                    "com.motorola.messaging",
                    "com.sonyericsson.conversations",
                    "com.textra",
                    "com.simplemobiletools.smsmessenger",
                    "org.fossify.messages"
                )
            ).toSet()

        private val MESSENGER_BANK_BOT_PACKAGES: Set<String> = setOf(
            "org.telegram.messenger",
            "org.telegram.messenger.web",
            "org.telegram.plus",
            "org.thunderdog.challegram",
            "tw.nekomimi.nekogram",
            "com.whatsapp",
            "com.whatsapp.w4b"
        )

        private val INCOMING_CREDIT_KEYWORDS = listOf(
            "пополнение", "пополнено", "зачисление", "зачислено", "получен перевод", "поступило",
            "входящий перевод", "kirim", "tushum", "qabul qilindi",
            "to'ldirildi", "to‘ldirildi", "to’ldirildi", "toldirildi", "keldi",
            "popolnenie", "zachislenie", "zachisleno", "incoming", "received", "credited"
        )

        private val FINANCIAL_TEXT_KEYWORDS: List<String> = (
            OUTGOING_DEBIT_KEYWORDS +
                INCOMING_OR_BILL_EXCLUSIONS +
                INCOMING_CREDIT_KEYWORDS +
                listOf("счёт", "счет", "квитанц", "карта", "kart", "card", "humo", "uzcard", "payme", "click", "uzum")
            ).distinct()

        internal fun stripBalanceTail(rawText: String): String {
            val match = BALANCE_TAIL_REGEX.find(rawText) ?: return rawText
            return if (match.range.first > 0) rawText.substring(0, match.range.first) else rawText
        }

        internal fun stripCardTokens(rawText: String): String {
            return rawText
                .replace(FULL_OR_MASKED_PAN_REGEX, " [CARD] ")
                .replace(KEYWORD_CARD_SUFFIX_REGEX, " [CARD] ")
                .replace(MASKED_CARD_SUFFIX_REGEX, " [CARD] ")
        }

        internal fun maskSensitiveNotificationText(raw: String): String {
            val maskedPan = raw.replace(Regex("""\b([0-9]{4})[\s-]?[0-9]{4}[\s-]?[0-9]{4}[\s-]?([0-9]{4})\b"""), "$1 **** **** $2")
            return maskedPan.replace(
                Regex("""(?i)(остаток|ostatok|баланс|balans|qoldiq|доступно|balance)([^\n\r]{0,36})"""),
                "$1 [СКРЫТО]"
            )
        }

        internal fun extractSingleTransactionAmountTiyin(rawText: String): Long? {
            if (rawText.isBlank()) return null
            val headText = stripCardTokens(stripBalanceTail(rawText))
            val matches = UZS_AMOUNT_REGEX.findAll(headText).toList()
            if (matches.isEmpty()) return null
            val parsedValues = ArrayList<Long>(matches.size)
            for (match in matches) {
                val tiyin = parseUzsAmountTiyin(match.groupValues[1]) ?: return null
                parsedValues.add(tiyin)
            }
            val distinct = parsedValues.distinct()
            return if (distinct.size == 1) distinct[0] else null
        }

        internal fun extractIncomingCreditAmountTiyin(rawText: String): Long? {
            val lower = rawText.lowercase(Locale.US)
            if (INCOMING_CREDIT_KEYWORDS.none { lower.contains(it) }) return null
            val strippedIncomingPhrases = lower
                .replace("получен перевод", " ")
                .replace("входящий перевод", " ")
                .replace("incoming transfer", " ")
                .replace("received transfer", " ")
            if (OUTGOING_DEBIT_KEYWORDS.any { strippedIncomingPhrases.contains(it) }) return null
            return extractSingleTransactionAmountTiyin(rawText)
        }

        internal fun extractIncomingCreditAmountUzs(rawText: String): Long? {
            return extractIncomingCreditAmountTiyin(rawText)?.div(100L)?.takeIf { it > 0L }
        }

        internal fun extractCardLast4Hint(rawText: String): String? {
            val m = Regex("""(?i)(?:карт[аы]?|karta|card|\*{2,4}|•{2,4})[\s:*.-]*([0-9]{4})\b""").find(rawText)
            return m?.groupValues?.getOrNull(1)
        }

        internal fun isAllowedSourcePackageCandidate(
            sourcePackage: String,
            title: String?,
            bodyTexts: List<String>
        ): Boolean {
            val pkgLower = sourcePackage.trim().lowercase(Locale.US)
            if (pkgLower.isEmpty()) return false
            if (pkgLower in BANK_AND_SMS_SOURCE_PACKAGES) {
                return true
            }
            if (pkgLower in MESSENGER_BANK_BOT_PACKAGES) {
                if (VerifiedBankRegistry.findByNameOrPackage(title) != null) {
                    return true
                }
                return bodyTexts.any { line ->
                    val lower = line.lowercase(Locale.US)
                    VerifiedBankRegistry.allBanks.any { bank ->
                        bank.aliases.any { alias -> lower.contains(alias) }
                    }
                }
            }
            return false
        }

        internal fun hasCandidateFinancialText(bodyText: String): Boolean {
            val lower = bodyText.lowercase(Locale.US)
            if (FINANCIAL_TEXT_KEYWORDS.none { lower.contains(it) }) return false
            val head = stripCardTokens(stripBalanceTail(bodyText))
            return UZS_AMOUNT_REGEX.containsMatchIn(head)
        }

        internal fun isCandidateFinancialNotification(
            sourcePackage: String?,
            title: String?,
            bodyTexts: List<String>
        ): Boolean {
            val pkg = sourcePackage?.trim()
            if (pkg.isNullOrEmpty() || bodyTexts.isEmpty()) return false
            if (!isAllowedSourcePackageCandidate(pkg, title, bodyTexts)) return false
            return bodyTexts.any(::hasCandidateFinancialText)
        }

        internal fun extractNotificationTexts(
            title: CharSequence?,
            bigText: CharSequence?,
            text: CharSequence?,
            textLines: Array<out CharSequence?>?
        ): List<String> {
            val cleanBig = bigText?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            if (cleanBig != null) {
                return listOf(cleanBig)
            }

            val cleanLines = textLines
                ?.mapNotNull { it?.toString()?.trim()?.takeIf(String::isNotEmpty) }
                .orEmpty()
            if (cleanLines.isNotEmpty()) {
                return cleanLines
            }

            val cleanText = text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            if (cleanText != null) {
                return listOf(cleanText)
            }

            val cleanTitle = title?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            return if (cleanTitle != null) listOf(cleanTitle) else emptyList()
        }

        internal fun computeIncomingCreditDedupHash(
            sourcePackage: String,
            notificationKey: String?,
            bodyText: String,
            postedTimeMs: Long
        ): String {
            val normalizedBody = bodyText.lowercase(Locale.ROOT).replace(Regex("\\s+"), " ").trim()
            val identity = notificationKey?.takeIf { it.isNotBlank() } ?: "t:$postedTimeMs"
            val canonical = "credit|$sourcePackage|$identity|$normalizedBody"
            val digest = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
            return "credit:" + digest.joinToString("") { "%02x".format(it) }
        }

        internal fun computeRawHashSha256(
            sourcePackage: String,
            title: String?,
            rawText: String,
            timestampMs: Long
        ): String {
            val canonical = "$sourcePackage|${title.orEmpty()}|$rawText|$timestampMs"
            val digest = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }

        internal fun resolveBankName(
            sourcePackage: String,
            title: String?,
            rawText: String
        ): String {
            VerifiedBankRegistry.findByPackage(sourcePackage)?.let { return it.displayName }
            when (sourcePackage.lowercase(Locale.US)) {
                "uz.uzumbank.mobile", "uz.uzum.app" -> return "Uzum Bank"
                "uz.tbcbank.mobile" -> return "TBC UZ"
            }
            val titleMatch = VerifiedBankRegistry.findByNameOrPackage(title)
            if (titleMatch != null) return titleMatch.displayName

            val textLower = rawText.lowercase(Locale.US)
            for (bank in VerifiedBankRegistry.allBanks) {
                if (bank.aliases.any { textLower.contains(it) }) {
                    return bank.displayName
                }
            }
            val cleanTitle = title?.trim()?.takeIf { it.isNotEmpty() }
            return cleanTitle ?: sourcePackage
        }

        internal fun parseUzsAmountTiyin(rawNumber: String): Long? {
            val trimmed = rawNumber.trim()
            if (trimmed.isEmpty()) return null
            if (trimmed.contains(", ") || trimmed.contains(". ") || trimmed.contains(" ,") || trimmed.contains(" .")) {
                return null
            }

            val hasSpace = trimmed.any { it == ' ' || it == '\u00A0' || it == '\u202F' }
            val hasComma = trimmed.contains(',')
            val hasDot = trimmed.contains('.')

            val intPartRaw: String
            val fracPartRaw: String

            when {
                hasSpace -> {
                    // Space/NBSP-grouped integer with at most one decimal separator ('.' or ',') of 1-2 digits.
                    if (hasComma && hasDot) return null
                    val sep = if (hasComma) ',' else if (hasDot) '.' else null
                    if (sep != null) {
                        val parts = trimmed.split(sep)
                        if (parts.size != 2) return null
                        intPartRaw = parts[0]
                        fracPartRaw = parts[1]
                        if (fracPartRaw.length !in 1..2 || !fracPartRaw.all(Char::isDigit)) return null
                    } else {
                        intPartRaw = trimmed
                        fracPartRaw = ""
                    }
                    if (!SPACE_THOUSANDS_INT_REGEX.matches(intPartRaw)) return null
                }
                hasComma && hasDot -> {
                    val lastComma = trimmed.lastIndexOf(',')
                    val lastDot = trimmed.lastIndexOf('.')
                    if (lastDot > lastComma) {
                        // Comma thousands, dot decimal: e.g. 24,737.50
                        intPartRaw = trimmed.substring(0, lastDot)
                        fracPartRaw = trimmed.substring(lastDot + 1)
                        if (!COMMA_THOUSANDS_INT_REGEX.matches(intPartRaw)) return null
                    } else {
                        // Dot thousands, comma decimal: e.g. 24.737,50
                        intPartRaw = trimmed.substring(0, lastComma)
                        fracPartRaw = trimmed.substring(lastComma + 1)
                        if (!DOT_THOUSANDS_INT_REGEX.matches(intPartRaw)) return null
                    }
                    if (fracPartRaw.length !in 1..2 || !fracPartRaw.all(Char::isDigit)) return null
                }
                hasComma -> {
                    val commaCount = trimmed.count { it == ',' }
                    if (commaCount > 1) {
                        if (!COMMA_THOUSANDS_INT_REGEX.matches(trimmed)) return null
                        intPartRaw = trimmed
                        fracPartRaw = ""
                    } else {
                        val parts = trimmed.split(',')
                        if (parts.size != 2) return null
                        val left = parts[0]
                        val right = parts[1]
                        if (!PLAIN_INT_REGEX.matches(left) || !PLAIN_INT_REGEX.matches(right)) return null
                        if (right.length in 1..2) {
                            intPartRaw = left
                            fracPartRaw = right
                        } else if (right.length == 3 && left.length in 1..3) {
                            intPartRaw = trimmed
                            fracPartRaw = ""
                        } else {
                            return null
                        }
                    }
                }
                hasDot -> {
                    val dotCount = trimmed.count { it == '.' }
                    if (dotCount > 1) {
                        if (!DOT_THOUSANDS_INT_REGEX.matches(trimmed)) return null
                        intPartRaw = trimmed
                        fracPartRaw = ""
                    } else {
                        val parts = trimmed.split('.')
                        if (parts.size != 2) return null
                        val left = parts[0]
                        val right = parts[1]
                        if (!PLAIN_INT_REGEX.matches(left) || !PLAIN_INT_REGEX.matches(right)) return null
                        if (right.length in 1..2) {
                            intPartRaw = left
                            fracPartRaw = right
                        } else if (right.length == 3 && left.length in 1..3) {
                            intPartRaw = trimmed
                            fracPartRaw = ""
                        } else {
                            return null
                        }
                    }
                }
                else -> {
                    if (!PLAIN_INT_REGEX.matches(trimmed)) return null
                    intPartRaw = trimmed
                    fracPartRaw = ""
                }
            }

            val intDigits = intPartRaw
                .replace(" ", "")
                .replace("\u00A0", "")
                .replace("\u202F", "")
                .replace(",", "")
                .replace(".", "")
            if (intDigits.isEmpty() || !intDigits.all(Char::isDigit)) return null
            val wholeUzs = intDigits.toLongOrNull() ?: return null
            val fracTiyin = when (fracPartRaw.length) {
                0 -> 0L
                1 -> (fracPartRaw[0] - '0') * 10L
                2 -> fracPartRaw.toLong()
                else -> return null
            }
            val totalTiyin = try {
                Math.addExact(Math.multiplyExact(wholeUzs, 100L), fracTiyin)
            } catch (_: ArithmeticException) {
                return null
            }
            if (totalTiyin !in 1L..MAX_SAFE_AMOUNT_TIYIN) return null
            return totalTiyin
        }

        internal fun parseUzsWholeAmount(rawNumber: String): Long? {
            return parseUzsAmountTiyin(rawNumber)?.div(100L)?.takeIf { it > 0L }
        }

        internal fun extractOutgoingDebit(
            sourcePackage: String,
            title: String?,
            rawText: String,
            timestampMs: Long
        ): ParsedOutgoingDebit? {
            val lower = rawText.lowercase(Locale.US)
            if (INCOMING_OR_BILL_EXCLUSIONS.any { lower.contains(it) }) {
                return null
            }
            if (OUTGOING_DEBIT_KEYWORDS.none { lower.contains(it) }) {
                return null
            }

            val amountTiyin = extractSingleTransactionAmountTiyin(rawText) ?: return null
            val amountUzs = amountTiyin / 100L
            val bank = resolveBankName(sourcePackage, title, rawText)
            val rawHash = computeRawHashSha256(sourcePackage, title, rawText, timestampMs)
            return ParsedOutgoingDebit(
                bank = bank,
                amountUzs = amountUzs,
                rawHash = rawHash,
                amountTiyin = amountTiyin
            )
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val notification = sbn ?: return
        val appContext = applicationContext
        if (notification.packageName == appContext.packageName) return
        val captureAllApps = NotificationCaptureStore.isCaptureAllAppsEnabled(appContext)
        serviceScope.launch {
            processNotification(
                notification = notification,
                coreProvider = {
                    testCoreProviderOverride?.invoke(appContext)
                        ?: EngineHolder.getCoreOnly(appContext)
                },
                onVaultUpdated = { EngineHolder.notifyVaultUpdated() },
                onReconcileConfirmed = { res ->
                    EngineHolder.notifyReconcileConfirmed(
                        pendingTxId = res.pendingTxId,
                        bank = res.bank,
                        amountUzs = res.amountUzs
                    )
                },
                captureAllApps = captureAllApps
            )
        }
    }

    internal suspend fun processNotification(
        notification: StatusBarNotification,
        coreProvider: () -> ArgonCoreInterface,
        onVaultUpdated: () -> Unit,
        onReconcileConfirmed: (ReconcileResult.Confirmed) -> Unit = {},
        captureAllApps: Boolean = false
    ): Boolean {
        val pkg = notification.packageName ?: return false
        val extras = notification.notification.extras ?: return false

        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)
        val textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)

        return processNotificationFields(
            sourcePackage = pkg,
            title = title,
            bigText = bigText,
            text = text,
            textLines = textLines,
            postedEpochSec = notification.postTime / 1000L,
            coreProvider = coreProvider,
            onVaultUpdated = onVaultUpdated,
            postedTimeMs = notification.postTime,
            onReconcileConfirmed = onReconcileConfirmed,
            captureAllApps = captureAllApps,
            notificationKey = notification.key
        )
    }

    internal suspend fun processNotificationFields(
        sourcePackage: String?,
        title: String?,
        bigText: CharSequence?,
        text: CharSequence?,
        textLines: Array<out CharSequence?>?,
        postedEpochSec: Long,
        coreProvider: () -> ArgonCoreInterface,
        onVaultUpdated: () -> Unit,
        postedTimeMs: Long = postedEpochSec * 1000L,
        onReconcileConfirmed: (ReconcileResult.Confirmed) -> Unit = {},
        captureAllApps: Boolean = false,
        notificationKey: String? = null
    ): Boolean {
        val pkg = sourcePackage ?: return false
        val bodyTexts = extractNotificationTexts(
            title = title,
            bigText = bigText,
            text = text,
            textLines = textLines
        )
        if (bodyTexts.isEmpty()) return false
        val cleanTitle = title?.trim()?.takeIf { it.isNotEmpty() }
        val isAllowlistedPackage = isAllowedSourcePackageCandidate(pkg, cleanTitle, bodyTexts)
        val passesPackageGate = isAllowlistedPackage || captureAllApps
        if (!passesPackageGate || bodyTexts.none(::hasCandidateFinancialText)) {
            return false
        }

        return try {
            val core = coreProvider()
            var anyAccepted = false
            for (bodyText in bodyTexts) {
                if (!hasCandidateFinancialText(bodyText)) continue
                if (pkg in BANK_AND_SMS_SOURCE_PACKAGES) {
                    val outgoingDebit = extractOutgoingDebit(
                        sourcePackage = pkg,
                        title = cleanTitle,
                        rawText = bodyText,
                        timestampMs = postedTimeMs
                    )
                    if (outgoingDebit != null) {
                        val reconcileOutcome = runCatching {
                            core.reconcileIncomingNotification(
                                bank = outgoingDebit.bank,
                                amountUzs = outgoingDebit.amountUzs,
                                timestampMs = postedTimeMs,
                                rawHash = outgoingDebit.rawHash
                            )
                        }.getOrNull()
                        when (reconcileOutcome) {
                            is ReconcileResult.Confirmed -> {
                                anyAccepted = true
                                NotificationCaptureStore.recordEvent(
                                    CapturedNotificationRecord(
                                        id = "rec_${outgoingDebit.rawHash.take(10)}",
                                        sourcePackage = pkg,
                                        title = cleanTitle ?: outgoingDebit.bank,
                                        maskedText = maskSensitiveNotificationText(bodyText),
                                        outcome = "RECONCILED",
                                        amountTiyin = outgoingDebit.amountTiyin,
                                        timestampSec = postedEpochSec
                                    )
                                )
                                onReconcileConfirmed(reconcileOutcome)
                                continue
                            }
                            is ReconcileResult.DuplicateIgnored -> {
                                continue
                            }
                            is ReconcileResult.NoMatch, null -> Unit
                        }
                    }
                }

                var wasUntrustedSource = false
                var outcome: IngestOutcome = try {
                    core.ingestNotificationWithTitle(
                        sourcePackage = pkg,
                        title = cleanTitle,
                        rawText = bodyText,
                        timestamp = postedEpochSec
                    )
                } catch (_: CoreException.UntrustedNotificationSource) {
                    wasUntrustedSource = true
                    if (!captureAllApps) {
                        continue
                    }
                    IngestOutcome.IgnoredNotAllowed
                }

                if (outcome is IngestOutcome.IgnoredNotAllowed) {
                    wasUntrustedSource = true
                }

                if (wasUntrustedSource && captureAllApps) {
                    // Never auto-record untrusted third-party notifications as expenses;
                    // only incoming credits are queued for explicit user review below.
                    outcome = IngestOutcome.IgnoredNotAllowed
                }

                when (outcome) {
                    is IngestOutcome.RecordedExpense -> {
                        anyAccepted = true
                        NotificationCaptureStore.recordEvent(
                            CapturedNotificationRecord(
                                id = outcome.transactionId,
                                sourcePackage = pkg,
                                title = cleanTitle ?: resolveBankName(pkg, cleanTitle, bodyText),
                                maskedText = maskSensitiveNotificationText(bodyText),
                                outcome = "EXPENSE",
                                amountTiyin = outcome.amountTiyin,
                                timestampSec = postedEpochSec
                            )
                        )
                    }
                    is IngestOutcome.DetectedIncomingBill -> {
                        anyAccepted = true
                        NotificationCaptureStore.recordEvent(
                            CapturedNotificationRecord(
                                id = outcome.chatItemId,
                                sourcePackage = pkg,
                                title = cleanTitle ?: outcome.merchant,
                                maskedText = maskSensitiveNotificationText(bodyText),
                                outcome = "INCOMING_BILL",
                                amountTiyin = outcome.amountTiyin,
                                timestampSec = postedEpochSec
                            )
                        )
                    }
                    is IngestOutcome.UnmatchedNotification, is IngestOutcome.IgnoredNotAllowed -> {
                        if (captureAllApps) {
                            val creditTiyin = extractIncomingCreditAmountTiyin(bodyText)
                            if (creditTiyin != null) {
                                val dedupHash = computeIncomingCreditDedupHash(
                                    sourcePackage = pkg,
                                    notificationKey = notificationKey,
                                    bodyText = bodyText,
                                    postedTimeMs = postedTimeMs
                                )
                                val cards = runCatching { core.listUserCards() }.getOrDefault(emptyList())
                                val hintLast4 = extractCardLast4Hint(bodyText)
                                val targetCard = (if (hintLast4 != null) cards.firstOrNull { it.cardLast4 == hintLast4 } else null)
                                    ?: cards.firstOrNull { it.isDefault }
                                    ?: cards.firstOrNull()
                                if (targetCard != null) {
                                    val senderLabel = resolveBankName(pkg, cleanTitle, bodyText)
                                    val masked = maskSensitiveNotificationText(bodyText)
                                    if (wasUntrustedSource || outcome is IngestOutcome.IgnoredNotAllowed) {
                                        val queuedItem = runCatching {
                                            core.enqueueCapturedCreditReview(
                                                amountTiyin = creditTiyin,
                                                cardId = targetCard.id,
                                                senderDisplay = senderLabel,
                                                maskedText = masked,
                                                dedupKey = dedupHash,
                                                nowTs = postedEpochSec
                                            )
                                        }.getOrNull()
                                        if (queuedItem != null) {
                                            anyAccepted = true
                                            NotificationCaptureStore.recordEvent(
                                                CapturedNotificationRecord(
                                                    id = queuedItem.id,
                                                    sourcePackage = pkg,
                                                    title = senderLabel,
                                                    maskedText = masked,
                                                    outcome = "REVIEW_QUEUED",
                                                    amountTiyin = creditTiyin,
                                                    timestampSec = postedEpochSec
                                                )
                                            )
                                        }
                                    } else {
                                        val receipt = runCatching {
                                            core.recordIncomingTransferDedup(
                                                cardId = targetCard.id,
                                                senderDisplay = senderLabel,
                                                amountTiyin = creditTiyin,
                                                nowTs = postedEpochSec,
                                                rawHash = dedupHash
                                            )
                                        }.getOrNull()
                                        if (receipt != null) {
                                            anyAccepted = true
                                            NotificationCaptureStore.recordEvent(
                                                CapturedNotificationRecord(
                                                    id = receipt.transactionId,
                                                    sourcePackage = pkg,
                                                    title = senderLabel,
                                                    maskedText = masked,
                                                    outcome = "INFLOW",
                                                    amountTiyin = creditTiyin,
                                                    timestampSec = postedEpochSec
                                                )
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    is IngestOutcome.DuplicateIgnored -> Unit
                }
            }
            if (anyAccepted) {
                onVaultUpdated()
            }
            anyAccepted
        } catch (_: CoreException.UntrustedNotificationSource) {
            false
        } catch (_: Exception) {
            false
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }
}
