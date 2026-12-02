package com.assistme.companion.voice.models

enum class ActionStatus {
    SUCCESS,
    PARTIAL_SUCCESS,
    REQUIRES_USER_ACTION,
    PERMISSION_REQUIRED,
    UNSUPPORTED,
    FAILED,
    CANCELLED
}

enum class ExecutionType {
    DIRECT,
    SYSTEM_PANEL,
    SYSTEM_CONFIRMATION,
    SETTINGS_NAVIGATION,
    GUIDANCE,
    CLARIFICATION
}

/**
 * Verified outcome returned by Kotlin device controllers.
 * Never reports SUCCESS unless the actual device state change was verified.
 */
data class ActionResult(
    val commandId: String,
    val status: ActionStatus,
    val action: String,
    val executionType: ExecutionType,
    val verified: Boolean,
    val previousValue: String? = null,
    val currentValue: String? = null,
    val messageMl: String,
    val missingPermission: String? = null
)
