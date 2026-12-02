package com.assistme.companion.assist.messaging

/**
 * Importance dimension evaluated independently from security risk.
 */
enum class MessageImportance {
    IMPORTANT,
    NORMAL,
    PROMOTIONAL,
    UNKNOWN
}

/**
 * Security risk dimension evaluated from combined contextual indicators.
 */
enum class MessageSecurity {
    SUSPICIOUS,
    NO_KNOWN_THREAT,
    UNKNOWN
}

/**
 * Qualitative rule-match strength (not a calibrated statistical probability).
 */
enum class ClassificationConfidence {
    HIGH,
    MEDIUM,
    LOW
}

/**
 * Specific category hint used to present clear, senior-friendly explanations.
 */
enum class ImportanceSubcategory(val userSummary: String) {
    NONE(""),
    BANK_TRANSACTION("Bank transaction notification."),
    BILL_PAYMENT("Bill payment reminder."),
    APPOINTMENT_REMINDER("Appointment reminder."),
    DELIVERY_UPDATE("Delivery update."),
    GOVERNMENT_NOTICE("Important government notification."),
    ACCOUNT_NOTIFICATION("Account-related notification."),
    PERSONAL_CONVERSATION("Personal or casual message."),
    MARKETING_OFFER("Marketing or discount offer.")
}

/**
 * Structured output returned by the local message classification engine.
 */
data class MessageClassificationResult(
    val importance: MessageImportance,
    val security: MessageSecurity,
    val confidence: ClassificationConfidence,
    val reasons: List<String>,
    val importanceCategory: ImportanceSubcategory = ImportanceSubcategory.NONE
)

/**
 * Extensible analyzer contract so future NLP or on-device ML models can
 * augment or replace the initial rule-based implementation cleanly.
 */
interface MessageClassifier {
    fun classify(rawMessage: String?): MessageClassificationResult
}
