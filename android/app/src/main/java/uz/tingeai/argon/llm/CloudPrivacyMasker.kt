package uz.tingeai.argon.llm

/**
 * Masks PII (PANs, card last-4 mentions, phone numbers, account/contract numbers, dates, times,
 * and explicit balance figures) before any prompt is sent to an external cloud LLM.
 *
 * Regex rules ported from `crates/argon-core/src/llm/mod.rs`.
 */
object CloudPrivacyMasker {
    private val DATE_WORDS_RE = Regex(
        """(?iu)(?<![\p{L}\p{N}_])(?:кажд(?:ое|ого|ый)\s+)?(?:[1-9]|[12]\d|3[01])\s*(?:-?\s*(?:е|го|й)\s+)?(?:числ[аоуе]|январ[яе]|феврал[яе]|март[ае]?|апрел[яе]|ма[йяе]|июн[яе]|июл[яе]|август[ае]?|сентябр[яе]|октябр[яе]|ноябр[яе]|декабр[яе])(?![\p{L}\p{N}_])""",
    )
    private val FULL_DATE_TIME_RE = Regex(
        """\b(?:0?[1-9]|[12]\d|3[01])\.(?:0?[1-9]|1[0-2])\.\d{2,4}\b|\b\d{1,2}:\d{2}\b""",
    )
    private val ACCOUNT_DOC_RE = Regex(
        """(?iu)(?:№|#|л/с|лиц\.?\s*сч[её]т\w*|договор\w*|квитанц\w*|заказ\w*|тариф\s*№?)\s*[:№#-]?\s*\d+(?:[-/]\d+)*""",
    )
    private val PHONE_RE = Regex(
        """(?:\+?998[\s\-()]*(?:\d[\s\-()]*){8}\d|\+\d{9,15}\b|\b998\d{9}\b)""",
    )
    private val PAN_16_RE = Regex(
        """\b\d{4}[\s\-*]*\d{4}[\s\-*]*\d{4}[\s\-*]*\d{4}\b""",
    )
    private val CARD_LAST4_RE = Regex(
        """(?iu)\*\d{4}\b|(?<![\p{L}\p{N}_])(?:карт[ауые]|карточк[ауие]|karta|humo|uzcard|visa|mastercard|хумо|узкард)\s*(?:№|#|\*)?\s*\d{4}\b""",
    )
    private val SHORT_DATE_RE = Regex(
        """\b(?:0?[1-9]|[12]\d|3[01])\.(?:0[1-9]|1[0-2])\b""",
    )
    private val BALANCE_RE = Regex(
        """(?iu)(?<![\p{L}\p{N}_])(?:баланс|остаток|доступно|balans|qoldiq)\s*[:\-]?\s*\d[\d\s.,]*\s*(?:сум|uzs|so'm|som|сўм)?""",
    )

    private val AMOUNT_UNIT_PREFIXES = listOf(
        "тыс", "тыщ", "млн", "миллион", "лям", "сум", "uzs", "ming", "минг",
        "mln", "million", "som", "so'm", "сўм",
    )

    fun maskForCloud(rawText: String): String {
        if (rawText.isBlank()) return ""
        var sanitized = rawText
        for (re in listOf(
            DATE_WORDS_RE,
            FULL_DATE_TIME_RE,
            ACCOUNT_DOC_RE,
            PHONE_RE,
            PAN_16_RE,
            CARD_LAST4_RE,
            BALANCE_RE,
        )) {
            sanitized = re.replace(sanitized, " ")
        }

        val matches = SHORT_DATE_RE.findAll(sanitized).toList()
        if (matches.isNotEmpty()) {
            val out = StringBuilder(sanitized.length)
            var last = 0
            for (m in matches) {
                out.append(sanitized, last, m.range.first)
                val tailPrefix = sanitized
                    .substring(m.range.last + 1)
                    .trimStart()
                    .take(10)
                    .lowercase()
                val isAmount = AMOUNT_UNIT_PREFIXES.any { tailPrefix.startsWith(it) }
                if (isAmount) {
                    out.append(m.value)
                } else {
                    out.append(' ')
                }
                last = m.range.last + 1
            }
            out.append(sanitized, last, sanitized.length)
            sanitized = out.toString()
        }

        return sanitized.replace(Regex("""\s{2,}"""), " ").trim()
    }
}
