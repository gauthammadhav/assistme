package com.assistme.companion.assist

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/**
 * Inspects visible SystemUI windows and nodes to locate:
 * 1. Whether the notification shade or heads-up call notification is visible,
 * 2. The exact screen bounds of the incoming call "Answer" action button.
 */
object NotificationTargetFinder {

    data class ShadeAnalysis(
        val shadeOrBannerVisible: Boolean,
        val answerButtonRect: Rect?,
        val callNotificationRect: Rect?,
        val debugSummary: String
    )

    private data class AnswerCandidate(
        val rect: Rect,
        val clickable: Boolean,
        val isAction1: Boolean
    )

    private const val SYSTEM_UI_PACKAGE = "com.android.systemui"
    private val NON_ALNUM = Regex("[^a-zA-Z0-9\\s]")

    fun analyze(windows: List<AccessibilityWindowInfo>): ShadeAnalysis {
        var shadeVisible = false
        val answerCandidates = ArrayList<AnswerCandidate>()
        var callNotificationRect: Rect? = null
        val debugItems = ArrayList<String>()

        for (window in windows) {
            val root = window.root ?: continue
            val pkg = root.packageName?.toString() ?: ""
            if (pkg != SYSTEM_UI_PACKAGE) continue

            val scan = ScanState()
            traverseSystemUi(root, depth = 0, scan = scan)

            if (scan.hasShadeContainer) {
                shadeVisible = true
            }
            answerCandidates.addAll(scan.answerCandidates)
            if (callNotificationRect == null && scan.callCardRect != null) {
                callNotificationRect = scan.callCardRect
            }
            debugItems.addAll(scan.debugItems)
        }

        val bestAnswer = answerCandidates.maxWithOrNull(
            compareBy<AnswerCandidate> { it.clickable }
                .thenBy { it.isAction1 }
                .thenBy { it.rect.width() }
        )?.rect

        return ShadeAnalysis(
            shadeOrBannerVisible = shadeVisible || bestAnswer != null || callNotificationRect != null,
            answerButtonRect = bestAnswer,
            callNotificationRect = callNotificationRect,
            debugSummary = debugItems.joinToString(" | ")
        )
    }

    private class ScanState {
        var hasShadeContainer = false
        val answerCandidates = ArrayList<AnswerCandidate>()
        var callCardRect: Rect? = null
        val debugItems = ArrayList<String>()
    }

    private fun traverseSystemUi(
        node: AccessibilityNodeInfo,
        depth: Int,
        scan: ScanState
    ) {
        if (depth > 22) return

        val viewId = node.viewIdResourceName ?: ""
        val text = node.text?.toString() ?: ""
        val desc = node.contentDescription?.toString() ?: ""
        val rect = Rect()
        node.getBoundsInScreen(rect)

        val visibleOnScreen = node.isVisibleToUser && rect.width() > 0 && rect.height() > 0

        if (visibleOnScreen && (
                viewId.contains("notification_stack_scroller", ignoreCase = true) ||
                    viewId.contains("notification_panel", ignoreCase = true) ||
                    viewId.contains("quick_settings_panel", ignoreCase = true)
                ) && rect.height() > 200
        ) {
            scan.hasShadeContainer = true
        }

        if (visibleOnScreen && (text.isNotBlank() || desc.isNotBlank() || viewId.contains("action1"))) {
            val rawLabel = text.ifBlank { desc }
            val clean = rawLabel
                .replace(NON_ALNUM, " ")
                .replace(Regex("\\s+"), " ")
                .trim()
                .lowercase()

            val isAction1 = viewId.endsWith("action1")
            val matchesAnswer = clean == "answer" ||
                clean.split(' ').any { it == "answer" } ||
                clean.contains("answer call")

            if (matchesAnswer) {
                val copy = Rect(rect)
                scan.answerCandidates.add(
                    AnswerCandidate(
                        rect = copy,
                        clickable = node.isClickable,
                        isAction1 = isAction1
                    )
                )
                scan.debugItems.add("ANS['$clean' click=${node.isClickable} id=$viewId rect=$copy]")
            } else if (clean.contains("incoming call") ||
                clean.contains("decline") ||
                viewId.endsWith("action0") ||
                isAction1
            ) {
                if (clean.contains("incoming call") && scan.callCardRect == null) {
                    scan.callCardRect = Rect(rect)
                }
                if (scan.debugItems.size < 8) {
                    scan.debugItems.add("NODE['$clean' click=${node.isClickable} id=$viewId rect=$rect]")
                }
            }
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            traverseSystemUi(child, depth + 1, scan)
        }
    }
}
