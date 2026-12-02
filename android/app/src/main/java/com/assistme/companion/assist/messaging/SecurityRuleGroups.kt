package com.assistme.companion.assist.messaging

internal object CredentialTheftRuleGroup : MessageRuleGroup {
    override val name = "CredentialTheft"

    private val DIRECT_SOLICITATION_PATTERNS = listOf(
        Regex("\\b(?:share|send|reply|provide|give|tell|forward|enter|submit|confirm|verify)\\b.{0,28}\\b(?:otp|pin|mpin|upi\\s+pin|atm\\s+pin|cvv|password|passcode|card\\s+number|security\\s+code)\\b"),
        Regex("\\b(?:otp|pin|mpin|cvv|password|passcode)\\b.{0,24}\\b(?:to\\s+verify|to\\s+unblock|to\\s+activate|to\\s+claim|to\\s+avoid|to\\s+complete)\\b")
    )

    private val UPI_RECEIVE_PIN_TRAP = Regex(
        "\\b(?:enter|type|input|confirm|share|use)\\b.{0,24}\\b(?:upi\\s+pin|pin|mpin)\\b.{0,28}\\b(?:receive|accept|get|claim|credit|collect)\\b|" +
            "\\b(?:receive|accept|claim)\\b.{0,24}\\b(?:money|amount|payment|rs\\.?|inr)\\b.{0,24}\\b(?:enter|using)\\b.{0,12}\\b(?:upi\\s+pin|pin)\\b"
    )

    private val CREDENTIAL_MENTION = Regex("\\b(?:otp|pin|mpin|cvv|password|passcode|card\\s+number)\\b")
    private val STANDARD_OTP_NOTICE = Regex("\\b(?:your\\s+(?:otp|verification\\s+code|one[-\\s]?time\\s+password)\\s+(?:is|for)|otp\\s+is\\s+\\d{4,8})\\b")
    private val COURIER_DELIVERY_PIN = Regex("\\b(?:delivery\\s+(?:pin|code)|package|parcel|doorstep)\\b")

    override fun evaluate(context: MessageContext): List<RuleSignal> {
        val text = context.lowerText

        // Protective advisories such as "Never share your OTP with anyone" must not be flagged.
        if (context.hasProtectiveOtpDisclaimer) {
            return emptyList()
        }

        val signals = ArrayList<RuleSignal>()

        if (UPI_RECEIVE_PIN_TRAP.containsMatchIn(text)) {
            signals.add(
                RuleSignal(
                    dimension = SignalDimension.SECURITY,
                    weight = 4,
                    reason = "Asks for a PIN to receive money (you never need a PIN to receive funds)",
                    isStandaloneMalicious = true
                )
            )
            return signals
        }

        // Legitimate doorstep delivery PINs without links or account threats should not be flagged.
        if (COURIER_DELIVERY_PIN.containsMatchIn(text) &&
            context.urls.isEmpty() &&
            !text.contains("bank") &&
            !text.contains("kyc") &&
            !text.contains("blocked") &&
            !text.contains("suspended")
        ) {
            return emptyList()
        }

        val directMatch = DIRECT_SOLICITATION_PATTERNS.any { it.containsMatchIn(text) }
        if (directMatch && !STANDARD_OTP_NOTICE.containsMatchIn(text)) {
            signals.add(
                RuleSignal(
                    dimension = SignalDimension.SECURITY,
                    weight = 4,
                    reason = "Asks you to share or enter sensitive OTP, PIN, or password details",
                    isStandaloneMalicious = true
                )
            )
            return signals
        }

        // Corroborating signal only: credential keyword alongside an explicit URL (not a benign OTP notice).
        if (CREDENTIAL_MENTION.containsMatchIn(text) &&
            context.urls.isNotEmpty() &&
            !STANDARD_OTP_NOTICE.containsMatchIn(text)
        ) {
            signals.add(
                RuleSignal(
                    dimension = SignalDimension.SECURITY,
                    weight = 2,
                    reason = "Mentions sensitive verification codes alongside a link"
                )
            )
        }

        return signals
    }
}

internal object ScamPhishingRuleGroup : MessageRuleGroup {
    override val name = "ScamAndPhishing"

    private val SUSPENSION_THREAT = Regex(
        "\\b(?:account|a/c|card|sim|kyc|pan|aadhaar|service|electricity|power|wallet|upi)\\b.{0,32}\\b(?:will\\s+be\\s+)?(?:blocked|suspended|deactivated|frozen|closed|terminated|disconnected|on\\s+hold|restricted)\\b"
    )
    private val KYC_URGENCY = Regex(
        "\\b(?:update|complete|verify|re-?verify|renew)\\b.{0,24}\\b(?:kyc|re-?kyc|pan|aadhaar|bank\\s+details|account\\s+details)\\b|\\bkyc\\b.{0,18}\\b(?:pending|expired|expiring|urgent|immediately|today)\\b"
    )
    private val URGENCY_PRESSURE = Regex(
        "\\b(?:immediately|urgently|within\\s+24\\s+hours|within\\s+2\\s+hours|today\\s+only|right\\s+now|last\\s+warning|final\\s+notice|legal\\s+action|police\\s+case|arrest)\\b"
    )
    private val PRIZE_LOTTERY = Regex(
        "\\b(?:won|winner|congratulations|selected\\s+for)\\b.{0,30}\\b(?:lottery|prize|jackpot|lucky\\s+draw|cash\\s+prize|crore|lakh|reward)\\b|\\bunclaimed\\s+(?:refund|reward|amount|bonus)\\b"
    )
    private val PRIZE_ACTION = Regex("\\b(?:claim|collect|processing\\s+fee|registration\\s+fee|tax\\s+fee)\\b")
    private val MONEY_TRANSFER_DEMAND = Regex(
        "\\b(?:transfer|send|pay|deposit)\\b.{0,28}\\b(?:money|amount|processing\\s+fee|registration\\s+fee|clearance\\s+fee|security\\s+deposit|to\\s+this\\s+account|to\\s+unknown)\\b"
    )
    private val IMPERSONATION_TRAP = Regex(
        "\\b(?:rbi|income\\s+tax|customs|cbi|cyber\\s+crime|trai|fedex|dhl|bank\\s+manager)\\b.{0,35}\\b(?:call\\s+(?:immediately|now)|helpline|verify\\s+now|legal\\s+action|arrest|seized)\\b"
    )
    private val REMOTE_APP_TRAP = Regex(
        "\\b(?:download|install)\\b.{0,25}\\b(?:apk|anydesk|teamviewer|quicksupport|rustdesk|support\\s+app)\\b"
    )
    private val DELIVERY_FEE_TRAP = Regex(
        "\\b(?:parcel|package|courier|delivery|shipment)\\b.{0,35}\\b(?:held|customs|incomplete\\s+address|redelivery\\s+fee|pay\\s+(?:rs\\.?|inr|\\$)?\\s*\\d+|update\\s+address)\\b"
    )

    // Bait pattern: claims funds/credit/refund/cashback arrived AND tells user to access/claim/accept via link.
    private val CREDIT_OR_FUNDS_CLAIM = Regex(
        "\\b(?:credited|deposited|received|sanctioned|approved|refund(?:ed)?|cashback|bonus)\\b"
    )
    private val ACCESS_OR_CLAIM_ACTION = Regex(
        "\\b(?:access|claim|collect|withdraw|accept|redeem|unlock|receive|check|view|open|click|tap|visit|use|using|via|go\\s+to|get\\s+(?:it|now)|verify\\s+to\\s+(?:get|receive))\\b"
    )
    private val DEFENSIVE_REPORT_PHRASE = Regex(
        "\\b(?:if\\s+not\\s+(?:done\\s+by\\s+)?you|not\\s+you\\??|report\\s+(?:fraud|unauthorized|unauthorised)|block\\s+card)\\b"
    )
    private val ACCOUNT_MASK_OR_REF = Regex(
        "\\b(?:a/c|acct|account)\\s*(?:xx+|\\*{2,}|ending|no\\.?\\s*[x*\\d]{2,})|\\bcard\\s+ending\\b|\\bupi\\s*ref\\b|\\bavl\\.?\\s*bal\\b"
    )

    override fun evaluate(context: MessageContext): List<RuleSignal> {
        val text = context.lowerText
        val signals = ArrayList<RuleSignal>()

        if (SUSPENSION_THREAT.containsMatchIn(text)) {
            signals.add(
                RuleSignal(
                    dimension = SignalDimension.SECURITY,
                    weight = 3,
                    reason = "Urgent account suspension or service disconnection warning"
                )
            )
        }

        if (KYC_URGENCY.containsMatchIn(text)) {
            signals.add(
                RuleSignal(
                    dimension = SignalDimension.SECURITY,
                    weight = 2,
                    reason = "Requests immediate KYC or identity verification"
                )
            )
        }

        if (PRIZE_LOTTERY.containsMatchIn(text)) {
            val hasClaimAction = PRIZE_ACTION.containsMatchIn(text) || context.urls.isNotEmpty()
            signals.add(
                RuleSignal(
                    dimension = SignalDimension.SECURITY,
                    weight = if (hasClaimAction) 4 else 2,
                    reason = "Makes an unsolicited prize, lottery, or refund claim",
                    isStandaloneMalicious = hasClaimAction
                )
            )
        }

        val hasCreditClaim = CREDIT_OR_FUNDS_CLAIM.containsMatchIn(text)
        val hasLinkOrLure = context.urls.isNotEmpty() || SuspiciousUrlRuleGroup.hasLinkActionLure(text)
        val isDefensiveAlert = DEFENSIVE_REPORT_PHRASE.containsMatchIn(text)
        val hasUnmaskedCreditWithLink = hasCreditClaim &&
            !ACCOUNT_MASK_OR_REF.containsMatchIn(text) &&
            hasLinkOrLure &&
            !isDefensiveAlert

        if (hasCreditClaim && ACCESS_OR_CLAIM_ACTION.containsMatchIn(text) && hasLinkOrLure && !isDefensiveAlert) {
            signals.add(
                RuleSignal(
                    dimension = SignalDimension.SECURITY,
                    weight = 3,
                    reason = "Prompts you to access or claim credited money through a link"
                )
            )
        } else if (hasUnmaskedCreditWithLink) {
            signals.add(
                RuleSignal(
                    dimension = SignalDimension.SECURITY,
                    weight = 2,
                    reason = "Pairs a credit claim with an unverified link"
                )
            )
        }

        if (hasUnmaskedCreditWithLink) {
            signals.add(
                RuleSignal(
                    dimension = SignalDimension.SECURITY,
                    weight = 2,
                    reason = "Claims money was credited without real bank account details"
                )
            )
        }

        if (MONEY_TRANSFER_DEMAND.containsMatchIn(text)) {
            signals.add(
                RuleSignal(
                    dimension = SignalDimension.SECURITY,
                    weight = 3,
                    reason = "Requests an urgent money transfer or fee payment"
                )
            )
        }

        if (IMPERSONATION_TRAP.containsMatchIn(text)) {
            signals.add(
                RuleSignal(
                    dimension = SignalDimension.SECURITY,
                    weight = 3,
                    reason = "Appears to impersonate a bank or government authority"
                )
            )
        }

        if (REMOTE_APP_TRAP.containsMatchIn(text)) {
            signals.add(
                RuleSignal(
                    dimension = SignalDimension.SECURITY,
                    weight = 4,
                    reason = "Asks you to install an unfamiliar or remote-access app",
                    isStandaloneMalicious = true
                )
            )
        }

        if (DELIVERY_FEE_TRAP.containsMatchIn(text) && hasLinkOrLure) {
            signals.add(
                RuleSignal(
                    dimension = SignalDimension.SECURITY,
                    weight = 3,
                    reason = "Requests payment or address update for a held parcel via a link"
                )
            )
        }

        if (URGENCY_PRESSURE.containsMatchIn(text)) {
            signals.add(
                RuleSignal(
                    dimension = SignalDimension.SECURITY,
                    weight = 1,
                    reason = "Uses high-pressure urgency or threat language"
                )
            )
        }

        return signals
    }
}

internal object SuspiciousUrlRuleGroup : MessageRuleGroup {
    override val name = "SuspiciousUrls"

    private val SHORTENER_HOSTS = setOf(
        "bit.ly", "tinyurl.com", "t.co", "goo.gl", "rb.gy", "cutt.ly",
        "is.gd", "ow.ly", "shorturl.at", "tiny.cc", "rebrand.ly", "buff.ly",
        "bit.do", "s.id", "clk.im", "v.gd", "wa.me"
    )

    private val OFFICIAL_TRUSTED_HOSTS = setOf(
        "sbi.co.in", "onlinesbi.sbi", "hdfcbank.com", "icicibank.com",
        "axisbank.com", "kotak.com", "pnbindia.in", "bankofbaroda.in",
        "canarabank.com", "unionbankofindia.co.in", "paytm.com", "phonepe.com",
        "amazon.in", "amazon.com", "flipkart.com", "myntra.com",
        "airtel.in", "jio.com", "myvi.in", "bsnl.co.in",
        "bluedart.com", "delhivery.com", "dtdc.in", "google.com", "irctc.co.in"
    )

    private val RISKY_TLDS = setOf(
        "xyz", "top", "click", "tk", "ml", "ga", "cf", "gq",
        "buzz", "vip", "icu", "work", "cam", "loan", "cc", "link"
    )

    private val PHISH_HOST_TOKENS = listOf(
        "kyc", "verify", "unblock", "rekyc", "reward", "lottery", "claim",
        "sbi-", "hdfc-", "icici-", "axis-", "paytm-", "pan-", "aadhaar-", "epfo-"
    )

    private val IP_HOST_REGEX = Regex("^\\d{1,3}(?:\\.\\d{1,3}){3}$")
    private val LINK_LURE_REGEX = Regex(
        "\\b(?:click|tap|open|use|using|visit|follow|access|check|view|see|go\\s+to|verify\\s+(?:via|at|on)|claim\\s+(?:via|at|on)|update\\s+(?:via|at|on))\\s+(?:(?:via|on|at|to|through|from)\\s+)?(?:this|the|below|above|following|given)?\\s*(?:links?|urls?)\\b|" +
            "\\b(?:via|through|from|on|at)\\s+(?:this|the|below|above|given)?\\s*(?:links?|urls?)\\b|" +
            "\\b(?:this|below|above|given)\\s+(?:links?|urls?)\\b|" +
            "\\b(?:links?|urls?)\\s+(?:below|above|here|given)\\b|" +
            "\\b(?:click|tap|access|open)\\s+here\\b"
    )

    fun hasLinkActionLure(lowerText: String): Boolean = LINK_LURE_REGEX.containsMatchIn(lowerText)

    override fun evaluate(context: MessageContext): List<RuleSignal> {
        val signals = ArrayList<RuleSignal>()

        for (rawUrl in context.urls) {
            val host = extractHost(rawUrl)
            if (host.isEmpty()) continue

            when {
                IP_HOST_REGEX.matches(host) -> {
                    signals.add(
                        RuleSignal(
                            dimension = SignalDimension.SECURITY,
                            weight = 3,
                            reason = "Contains a raw IP-address web link"
                        )
                    )
                }
                rawUrl.contains("@") -> {
                    signals.add(
                        RuleSignal(
                            dimension = SignalDimension.SECURITY,
                            weight = 3,
                            reason = "Contains a deceptive web link format"
                        )
                    )
                }
                SHORTENER_HOSTS.any { host == it || host.endsWith(".$it") } -> {
                    signals.add(
                        RuleSignal(
                            dimension = SignalDimension.SECURITY,
                            weight = 2,
                            reason = "Contains a shortened URL hiding the destination"
                        )
                    )
                }
                isPhishingOrRiskyDomain(host) -> {
                    signals.add(
                        RuleSignal(
                            dimension = SignalDimension.SECURITY,
                            weight = 3,
                            reason = "Contains an unfamiliar or lookalike web link"
                        )
                    )
                }
                !isTrustedOfficialDomain(host) -> {
                    signals.add(
                        RuleSignal(
                            dimension = SignalDimension.SECURITY,
                            weight = 1,
                            reason = "Contains an unfamiliar external web link"
                        )
                    )
                }
            }
        }

        if (LINK_LURE_REGEX.containsMatchIn(context.lowerText)) {
            signals.add(
                RuleSignal(
                    dimension = SignalDimension.SECURITY,
                    weight = 1,
                    reason = "Urges opening an unfamiliar link"
                )
            )
        }

        return signals
    }

    private fun extractHost(url: String): String {
        val withoutScheme = url.lowercase()
            .removePrefix("https://")
            .removePrefix("http://")
            .removePrefix("www.")
        val afterAt = if (withoutScheme.contains('@')) {
            withoutScheme.substringAfterLast('@')
        } else {
            withoutScheme
        }
        return afterAt.substringBefore('/').substringBefore('?').substringBefore(':').trim()
    }

    private fun isTrustedOfficialDomain(host: String): Boolean {
        if (host.endsWith(".gov.in") || host.endsWith(".nic.in") || host.endsWith(".gov")) {
            return true
        }
        return OFFICIAL_TRUSTED_HOSTS.any { host == it || host.endsWith(".$it") }
    }

    private fun isPhishingOrRiskyDomain(host: String): Boolean {
        if (host.startsWith("xn--") || host.contains(".xn--")) return true
        val tld = host.substringAfterLast('.', "")
        if (tld in RISKY_TLDS) return true
        return PHISH_HOST_TOKENS.any { host.contains(it) } && !isTrustedOfficialDomain(host)
    }
}
