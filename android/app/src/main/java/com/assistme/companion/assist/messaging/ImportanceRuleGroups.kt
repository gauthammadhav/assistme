package com.assistme.companion.assist.messaging

internal object FinancialMessageRuleGroup : MessageRuleGroup {
    override val name = "FinancialMessages"

    private val TRANSACTION_PATTERNS = listOf(
        Regex("\\b(?:debited|credited|withdrawn|deposited|spent|transferred)\\b"),
        Regex("\\b(?:a/c|acct|account)\\s*(?:xx+|\\*{2,}|ending|no\\.?|number)?\\s*[x*\\d]{2,}"),
        Regex("\\b(?:avl\\.?\\s*bal|available\\s+balance|closing\\s+balance|account\\s+balance)\\b"),
        Regex("\\b(?:upi|imps|neft|rtgs|atm\\s+withdrawal|pos\\s+txn|txn|transaction)\\b"),
        Regex("\\b(?:card\\s+ending|credit\\s+card|debit\\s+card)\\b.*\\b(?:spent|used|charged|txn|debited)\\b")
    )

    private val BILL_PATTERNS = listOf(
        Regex("\\b(?:electricity|water|gas|power|broadband|wifi|postpaid|mobile|dth|credit\\s+card)\\s+bill\\b"),
        Regex("\\b(?:bill\\s+(?:is\\s+)?(?:due|generated|ready)|payment\\s+due|minimum\\s+(?:amount\\s+)?due|total\\s+due)\\b"),
        Regex("\\b(?:due\\s+date|pay\\s+before|overdue|autopay|e-statement|statement\\s+(?:is\\s+)?ready|emi\\s+due)\\b")
    )

    private val ACCOUNT_ALERT_PATTERNS = listOf(
        Regex("\\b(?:otp|one[-\\s]?time\\s+password|verification\\s+code|security\\s+code)\\b"),
        Regex("\\b(?:login\\s+alert|new\\s+sign[-\\s]?in|password\\s+changed|pin\\s+changed|kyc)\\b"),
        Regex("\\b(?:bank\\s+account|savings\\s+account|account)\\b.*\\b(?:blocked|suspended|frozen|deactivated|hold|alert|update)\\b")
    )

    private val CURRENCY_REGEX = Regex("(?:\\brs\\.?\\s*|\\binr\\s*|₹\\s*|\\$\\s*)\\d[\\d,]*(?:\\.\\d{1,2})?")
    private val PROMO_FINANCE_REGEX = Regex("\\b(?:pre-?approved|apply\\s+now|instant\\s+loan|loan\\s+offer|0%\\s+interest|zero\\s+fee|get\\s+card)\\b")

    override fun evaluate(context: MessageContext): List<RuleSignal> {
        val text = context.lowerText
        val signals = ArrayList<RuleSignal>()

        val txnMatches = TRANSACTION_PATTERNS.count { it.containsMatchIn(text) }
        val billMatches = BILL_PATTERNS.count { it.containsMatchIn(text) }
        val accountMatches = ACCOUNT_ALERT_PATTERNS.count { it.containsMatchIn(text) }
        val hasCurrency = CURRENCY_REGEX.containsMatchIn(text)
        val isPromoLoan = PROMO_FINANCE_REGEX.containsMatchIn(text) && txnMatches == 0 && billMatches == 0

        if (txnMatches > 0 && !isPromoLoan) {
            signals.add(
                RuleSignal(
                    dimension = SignalDimension.IMPORTANCE,
                    weight = 3 + (txnMatches - 1).coerceAtMost(2) + if (hasCurrency) 1 else 0,
                    reason = "Contains bank or payment transaction details",
                    importanceTarget = MessageImportance.IMPORTANT,
                    subcategory = ImportanceSubcategory.BANK_TRANSACTION
                )
            )
        }

        if (billMatches > 0) {
            signals.add(
                RuleSignal(
                    dimension = SignalDimension.IMPORTANCE,
                    weight = 3 + (billMatches - 1).coerceAtMost(2) + if (hasCurrency) 1 else 0,
                    reason = "Mentions a bill payment or due date reminder",
                    importanceTarget = MessageImportance.IMPORTANT,
                    subcategory = ImportanceSubcategory.BILL_PAYMENT
                )
            )
        }

        if (accountMatches > 0 && !isPromoLoan) {
            signals.add(
                RuleSignal(
                    dimension = SignalDimension.IMPORTANCE,
                    weight = 3 + (accountMatches - 1).coerceAtMost(2),
                    reason = "Contains an account security or verification notice",
                    importanceTarget = MessageImportance.IMPORTANT,
                    subcategory = ImportanceSubcategory.ACCOUNT_NOTIFICATION
                )
            )
        }

        return signals
    }
}

internal object GovernmentNotificationRuleGroup : MessageRuleGroup {
    override val name = "GovernmentNotifications"

    private val GOV_PATTERNS = listOf(
        Regex("\\b(?:aadhaar|uidai|pan\\s+card|e-?pan|income\\s+tax|itr|e-?filing)\\b"),
        Regex("\\b(?:passport|digilocker|voter\\s+id|epfo|provident\\s+fund|pension)\\b"),
        Regex("\\b(?:ration\\s+card|driving\\s+licen[cs]e|parivahan|rto|e-?challan|traffic\\s+challan)\\b"),
        Regex("\\b(?:municipal(?:ity)?|property\\s+tax|government|govt\\.?\\s+of|ministry\\s+of)\\b"),
        Regex("(?:\\.gov\\.in|\\.nic\\.in|\\.gov\\b)")
    )

    override fun evaluate(context: MessageContext): List<RuleSignal> {
        val matches = GOV_PATTERNS.count { it.containsMatchIn(context.lowerText) }
        if (matches == 0) return emptyList()
        return listOf(
            RuleSignal(
                dimension = SignalDimension.IMPORTANCE,
                weight = 3 + (matches - 1).coerceAtMost(2),
                reason = "References a government or official document service",
                importanceTarget = MessageImportance.IMPORTANT,
                subcategory = ImportanceSubcategory.GOVERNMENT_NOTICE
            )
        )
    }
}

internal object AppointmentReminderRuleGroup : MessageRuleGroup {
    override val name = "AppointmentsAndReminders"

    private val APPOINTMENT_PATTERNS = listOf(
        Regex("\\b(?:appointment|check-?up|consultation|follow-?up\\s+visit|opd)\\b"),
        Regex("\\b(?:doctor|dr\\.?\\s+[a-z]+|clinic|hospital|dentist|diagnostic|lab\\s+report|test\\s+report|prescription)\\b"),
        Regex("\\b(?:scheduled\\s+(?:for|on)|slot\\s+booked|reschedule|token\\s+no\\.?|reminder:)\\b"),
        Regex("\\b(?:vaccination|vaccine\\s+dose)\\b")
    )

    override fun evaluate(context: MessageContext): List<RuleSignal> {
        val matches = APPOINTMENT_PATTERNS.count { it.containsMatchIn(context.lowerText) }
        if (matches == 0) return emptyList()
        val weight = if (matches >= 2) 4 else 3
        return listOf(
            RuleSignal(
                dimension = SignalDimension.IMPORTANCE,
                weight = weight,
                reason = "Mentions a scheduled appointment or medical reminder",
                importanceTarget = MessageImportance.IMPORTANT,
                subcategory = ImportanceSubcategory.APPOINTMENT_REMINDER
            )
        )
    }
}

internal object DeliveryNotificationRuleGroup : MessageRuleGroup {
    override val name = "DeliveryNotifications"

    private val DELIVERY_PATTERNS = listOf(
        Regex("\\b(?:out\\s+for\\s+delivery|arriving\\s+(?:today|tomorrow)|dispatched|shipped)\\b"),
        Regex("\\b(?:package|parcel|shipment|courier|awb|tracking\\s+(?:id|number|link)|order\\s*#?\\s*[a-z0-9-]{3,})\\b"),
        Regex("\\b(?:delivery\\s+(?:agent|partner|executive|pin|otp|attempt)|pickup\\s+scheduled|has\\s+been\\s+delivered)\\b")
    )

    override fun evaluate(context: MessageContext): List<RuleSignal> {
        val matches = DELIVERY_PATTERNS.count { it.containsMatchIn(context.lowerText) }
        if (matches == 0) return emptyList()
        return listOf(
            RuleSignal(
                dimension = SignalDimension.IMPORTANCE,
                weight = 3 + (matches - 1).coerceAtMost(2),
                reason = "Provides a parcel or order delivery update",
                importanceTarget = MessageImportance.IMPORTANT,
                subcategory = ImportanceSubcategory.DELIVERY_UPDATE
            )
        )
    }
}

internal object PromotionalMessageRuleGroup : MessageRuleGroup {
    override val name = "PromotionalMessages"

    private val PROMO_PATTERNS = listOf(
        Regex("\\b(?:flat|up\\s*to|upto)?\\s*\\d{1,2}%\\s*off\\b"),
        Regex("\\b(?:discount|mega\\s+sale|flash\\s+sale|clearance\\s+sale|festive\\s+offer|special\\s+offer|exclusive\\s+deal)\\b"),
        Regex("\\b(?:limited\\s+(?:time|period)\\s+offer|shop\\s+now|buy\\s+now|order\\s+now|grab\\s+now|avail\\s+now)\\b"),
        Regex("\\b(?:buy\\s+1\\s+get\\s+1|bogo|cashback|coupon\\s+code|promo\\s+code|use\\s+code|voucher|free\\s+gift)\\b"),
        Regex("\\b(?:unsubscribe|reply\\s+stop|opt\\s+out|pre-?approved|apply\\s+now|instant\\s+loan|0%\\s+interest)\\b")
    )

    override fun evaluate(context: MessageContext): List<RuleSignal> {
        val matches = PROMO_PATTERNS.count { it.containsMatchIn(context.lowerText) }
        if (matches == 0) return emptyList()
        return listOf(
            RuleSignal(
                dimension = SignalDimension.IMPORTANCE,
                weight = 2 + matches.coerceAtMost(3),
                reason = "Contains marketing, discount, or promotional language",
                importanceTarget = MessageImportance.PROMOTIONAL,
                subcategory = ImportanceSubcategory.MARKETING_OFFER
            )
        )
    }
}

internal object NormalConversationRuleGroup : MessageRuleGroup {
    override val name = "NormalConversation"

    private val GREETING_PATTERNS = listOf(
        Regex("\\b(?:good\\s+(?:morning|afternoon|evening|night)|namaste|hello|hi|hey)\\b"),
        Regex("\\b(?:happy\\s+(?:birthday|anniversary|diwali|holi|new\\s+year|eid)|merry\\s+christmas)\\b"),
        Regex("\\b(?:how\\s+are\\s+you|hope\\s+you\\s+are|hope\\s+all\\s+is\\s+well|take\\s+care)\\b")
    )

    private val CASUAL_PERSONAL_PATTERNS = listOf(
        Regex("\\b(?:reached\\s+(?:home|safely)|on\\s+my\\s+way|coming\\s+home|at\\s+home)\\b"),
        Regex("\\b(?:call\\s+me|call\\s+you|talk\\s+soon|see\\s+you|let\\s+me\\s+know|ping\\s+me)\\b"),
        Regex("\\b(?:thank\\s+you|thanks|love\\s+you|miss\\s+you|sounds\\s+good|no\\s+problem)\\b"),
        Regex("\\b(?:dinner|lunch|breakfast|coffee|tea|family|mom|dad|beta|grandma|grandpa)\\b")
    )

    override fun evaluate(context: MessageContext): List<RuleSignal> {
        val greetingMatches = GREETING_PATTERNS.count { it.containsMatchIn(context.lowerText) }
        val casualMatches = CASUAL_PERSONAL_PATTERNS.count { it.containsMatchIn(context.lowerText) }
        val total = greetingMatches + casualMatches
        if (total == 0) return emptyList()

        return listOf(
            RuleSignal(
                dimension = SignalDimension.IMPORTANCE,
                weight = 2 + (total - 1).coerceAtMost(2),
                reason = "Reads like a personal greeting or casual message",
                importanceTarget = MessageImportance.NORMAL,
                subcategory = ImportanceSubcategory.PERSONAL_CONVERSATION
            )
        )
    }
}
