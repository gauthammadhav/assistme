package com.assistme.companion.assist.messaging

/**
 * Modular rule-based classification engine evaluating MessageImportance and MessageSecurity
 * as two independent dimensions. Designed behind [MessageClassifier] for future NLP/ML extension.
 */
class RuleBasedMessageClassifier(
    private val importanceRuleGroups: List<MessageRuleGroup> = defaultImportanceGroups(),
    private val securityRuleGroups: List<MessageRuleGroup> = defaultSecurityGroups()
) : MessageClassifier {

    companion object {
        private const val MIN_IMPORTANCE_SCORE = 2
        private const val SUSPICIOUS_SCORE_THRESHOLD = 4
        private const val MIN_READABLE_ALPHA_CHARS = 3

        fun defaultImportanceGroups(): List<MessageRuleGroup> = listOf(
            FinancialMessageRuleGroup,
            GovernmentNotificationRuleGroup,
            AppointmentReminderRuleGroup,
            DeliveryNotificationRuleGroup,
            PromotionalMessageRuleGroup,
            NormalConversationRuleGroup
        )

        fun defaultSecurityGroups(): List<MessageRuleGroup> = listOf(
            CredentialTheftRuleGroup,
            ScamPhishingRuleGroup,
            SuspiciousUrlRuleGroup
        )
    }

    override fun classify(rawMessage: String?): MessageClassificationResult {
        if (rawMessage.isNullOrBlank()) {
            return MessageClassificationResult(
                importance = MessageImportance.UNKNOWN,
                security = MessageSecurity.UNKNOWN,
                confidence = ClassificationConfidence.LOW,
                reasons = listOf("Message text was empty or unavailable")
            )
        }

        val context = MessageContextBuilder.build(rawMessage)
        val alphaCount = context.lowerText.count { it in 'a'..'z' }
        if (alphaCount < MIN_READABLE_ALPHA_CHARS) {
            return MessageClassificationResult(
                importance = MessageImportance.UNKNOWN,
                security = MessageSecurity.UNKNOWN,
                confidence = ClassificationConfidence.LOW,
                reasons = listOf("Message did not contain enough readable text to classify")
            )
        }

        val importanceSignals = importanceRuleGroups.flatMap { it.evaluate(context) }
        val securitySignals = securityRuleGroups.flatMap { it.evaluate(context) }

        val importanceResolution = resolveImportance(importanceSignals)
        val securityResolution = resolveSecurity(context, securitySignals)

        val combinedReasons = buildReasons(
            importanceResolution = importanceResolution,
            securityResolution = securityResolution
        )
        val confidence = computeConfidence(
            importanceResolution = importanceResolution,
            securityResolution = securityResolution
        )

        return MessageClassificationResult(
            importance = importanceResolution.importance,
            security = securityResolution.security,
            confidence = confidence,
            reasons = combinedReasons,
            importanceCategory = importanceResolution.subcategory
        )
    }

    private data class ImportanceResolution(
        val importance: MessageImportance,
        val subcategory: ImportanceSubcategory,
        val winningScore: Int,
        val signalCount: Int,
        val reasons: List<String>
    )

    private data class SecurityResolution(
        val security: MessageSecurity,
        val totalScore: Int,
        val distinctReasons: List<String>,
        val hasStandaloneMalicious: Boolean
    )

    private fun resolveImportance(signals: List<RuleSignal>): ImportanceResolution {
        val importantSignals = signals.filter { it.importanceTarget == MessageImportance.IMPORTANT }
        val promoSignals = signals.filter { it.importanceTarget == MessageImportance.PROMOTIONAL }
        val normalSignals = signals.filter { it.importanceTarget == MessageImportance.NORMAL }

        val importantScore = importantSignals.sumOf { it.weight }
        val promoScore = promoSignals.sumOf { it.weight }
        val normalScore = normalSignals.sumOf { it.weight }

        // Promotional messages can mention banks or rewards; prefer PROMOTIONAL unless strong IMPORTANT signals exist.
        return when {
            importantScore >= MIN_IMPORTANCE_SCORE && importantScore >= promoScore -> {
                val topSubcategory = importantSignals.maxByOrNull { it.weight }?.subcategory
                    ?: ImportanceSubcategory.ACCOUNT_NOTIFICATION
                ImportanceResolution(
                    importance = MessageImportance.IMPORTANT,
                    subcategory = topSubcategory,
                    winningScore = importantScore,
                    signalCount = importantSignals.size,
                    reasons = importantSignals.map { it.reason }.distinct()
                )
            }
            promoScore >= MIN_IMPORTANCE_SCORE -> {
                ImportanceResolution(
                    importance = MessageImportance.PROMOTIONAL,
                    subcategory = ImportanceSubcategory.MARKETING_OFFER,
                    winningScore = promoScore,
                    signalCount = promoSignals.size,
                    reasons = promoSignals.map { it.reason }.distinct()
                )
            }
            normalScore >= MIN_IMPORTANCE_SCORE -> {
                ImportanceResolution(
                    importance = MessageImportance.NORMAL,
                    subcategory = ImportanceSubcategory.PERSONAL_CONVERSATION,
                    winningScore = normalScore,
                    signalCount = normalSignals.size,
                    reasons = normalSignals.map { it.reason }.distinct()
                )
            }
            else -> {
                ImportanceResolution(
                    importance = MessageImportance.UNKNOWN,
                    subcategory = ImportanceSubcategory.NONE,
                    winningScore = 0,
                    signalCount = 0,
                    reasons = emptyList()
                )
            }
        }
    }

    private fun resolveSecurity(
        context: MessageContext,
        signals: List<RuleSignal>
    ): SecurityResolution {
        val distinctReasons = signals.map { it.reason }.distinct()
        val totalScore = signals.sumOf { it.weight }
        val hasStandalone = signals.any { it.isStandaloneMalicious }

        // Never classify as SUSPICIOUS from a single generic keyword alone.
        // Require either corroborated multi-indicator score >= 4 or a high-specificity theft/scam pattern.
        val isSuspicious = (totalScore >= SUSPICIOUS_SCORE_THRESHOLD && distinctReasons.size >= 2) ||
            (hasStandalone && totalScore >= SUSPICIOUS_SCORE_THRESHOLD)

        val security = when {
            isSuspicious -> MessageSecurity.SUSPICIOUS
            // Borderline uncorroborated risky URL/cue should stay UNKNOWN rather than reassuring.
            totalScore in 2..3 && context.urls.isNotEmpty() -> MessageSecurity.UNKNOWN
            context.words.size >= 2 || context.normalizedText.length >= 8 -> MessageSecurity.NO_KNOWN_THREAT
            else -> MessageSecurity.UNKNOWN
        }

        return SecurityResolution(
            security = security,
            totalScore = totalScore,
            distinctReasons = distinctReasons,
            hasStandaloneMalicious = hasStandalone
        )
    }

    private fun buildReasons(
        importanceResolution: ImportanceResolution,
        securityResolution: SecurityResolution
    ): List<String> {
        val out = LinkedHashSet<String>()
        if (securityResolution.security == MessageSecurity.SUSPICIOUS) {
            out.addAll(securityResolution.distinctReasons.take(4))
        } else {
            out.addAll(importanceResolution.reasons.take(3))
            if (securityResolution.security == MessageSecurity.UNKNOWN &&
                securityResolution.distinctReasons.isNotEmpty()
            ) {
                out.addAll(securityResolution.distinctReasons.take(2))
            }
            if (out.isEmpty()) {
                out.add("No clear message category or suspicious pattern matched")
            }
        }
        return out.toList()
    }

    private fun computeConfidence(
        importanceResolution: ImportanceResolution,
        securityResolution: SecurityResolution
    ): ClassificationConfidence {
        if (securityResolution.security == MessageSecurity.SUSPICIOUS) {
            return if (securityResolution.totalScore >= 6 || securityResolution.distinctReasons.size >= 3) {
                ClassificationConfidence.HIGH
            } else {
                ClassificationConfidence.MEDIUM
            }
        }

        if (importanceResolution.importance == MessageImportance.UNKNOWN) {
            return ClassificationConfidence.LOW
        }

        return if (importanceResolution.winningScore >= 5 || importanceResolution.signalCount >= 2) {
            ClassificationConfidence.HIGH
        } else {
            ClassificationConfidence.MEDIUM
        }
    }
}
