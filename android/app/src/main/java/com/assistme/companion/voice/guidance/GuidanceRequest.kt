package com.assistme.companion.voice.guidance

/**
 * Expected user gesture for visual guidance (no hardcoded screen coordinates).
 */
data class ExpectedInteraction(
    val type: String,
    val direction: String? = null
)

/**
 * Post-guidance verification rule used once the visual guidance phase completes.
 */
data class GuidanceVerification(
    val type: String,
    val setting: String,
    val expected: String
)

/**
 * Canonical contract passed from the Malayalam Voice Assistant to the Shared Guidance Engine.
 */
data class GuidanceRequest(
    val guidanceId: String,
    val setting: String,
    val action: String,
    val targetElement: String,
    val targetApplication: String,
    val expectedInteraction: ExpectedInteraction,
    val verification: GuidanceVerification,
    val instructionMl: String
)
