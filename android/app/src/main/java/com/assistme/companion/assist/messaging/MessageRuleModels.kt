package com.assistme.companion.assist.messaging

/**
 * Pre-processed message representation shared across all rule groups.
 */
data class MessageContext(
    val rawText: String,
    val normalizedText: String,
    val lowerText: String,
    val words: List<String>,
    val urls: List<String>,
    val hasProtectiveOtpDisclaimer: Boolean
)

enum class SignalDimension {
    IMPORTANCE,
    SECURITY
}

data class RuleSignal(
    val dimension: SignalDimension,
    val weight: Int,
    val reason: String,
    val importanceTarget: MessageImportance? = null,
    val subcategory: ImportanceSubcategory = ImportanceSubcategory.NONE,
    val isStandaloneMalicious: Boolean = false
)

interface MessageRuleGroup {
    val name: String
    fun evaluate(context: MessageContext): List<RuleSignal>
}

internal object MessageContextBuilder {
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val WORD_SPLIT_REGEX = Regex("[^a-z0-9]+")
    private val URL_REGEX = Regex(
        "(?i)\\b((?:https?://|www\\.)[^\\s<>\"']+|(?:bit\\.ly|tinyurl\\.com|t\\.co|goo\\.gl|rb\\.gy|cutt\\.ly|is\\.gd|ow\\.ly|shorturl\\.at|tiny\\.cc|rebrand\\.ly|buff\\.ly|bit\\.do|wa\\.me|v\\.gd|clk\\.im|s\\.id)/[^\\s<>\"']+|[a-z0-9][a-z0-9-]{1,}\\.(?:co\\.in|org\\.in|net\\.in|gov\\.in|nic\\.in|com|in|org|net|co|io|me|info|biz|app|site|online|live|store|shop|club|cc|link|xyz|top|click|tk|ml|ga|cf|gq|buzz|vip|icu|work|cam|loan)(?:/[^\\s<>\"']*)?)(?=[\\s.,;!?)\"']|$)"
    )

    private val PROTECTIVE_PATTERNS = listOf(
        Regex("\\bnever\\s+share\\b"),
        Regex("\\bdo\\s+not\\s+share\\b"),
        Regex("\\bdon['’]?t\\s+share\\b"),
        Regex("\\bnot\\s+to\\s+share\\b"),
        Regex("\\bnever\\s+disclose\\b"),
        Regex("\\bdo\\s+not\\s+disclose\\b"),
        Regex("\\bdon['’]?t\\s+disclose\\b"),
        Regex("\\bnever\\s+ask(?:s)?\\s+(?:you\\s+)?for\\s+(?:your\\s+)?(?:otp|pin|cvv|password)\\b"),
        Regex("\\bbank\\s+never\\s+asks\\b"),
        Regex("\\bkeep\\s+(?:it|your\\s+(?:otp|pin|password))\\s+(?:secret|confidential|private)\\b"),
        Regex("\\bdo\\s+not\\s+forward\\b")
    )

    fun build(rawMessage: String): MessageContext {
        val normalized = rawMessage.trim().replace(WHITESPACE_REGEX, " ")
        val lower = normalized.lowercase()
        val words = lower.split(WORD_SPLIT_REGEX).filter { it.isNotEmpty() }
        val urls = URL_REGEX.findAll(normalized)
            .map { it.value.trimEnd('.', ',', ';', ')', ']') }
            .distinct()
            .toList()
        val protective = PROTECTIVE_PATTERNS.any { it.containsMatchIn(lower) }

        return MessageContext(
            rawText = rawMessage,
            normalizedText = normalized,
            lowerText = lower,
            words = words,
            urls = urls,
            hasProtectiveOtpDisclaimer = protective
        )
    }
}
