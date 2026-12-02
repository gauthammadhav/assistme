package com.assistme.companion.assist

import android.accessibilityservice.AccessibilityService
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo

/**
 * Context Monitoring Engine (AccessibilityService):
 * Observes window transitions and SystemUI notification shade / heads-up call banners
 * independently of the React Native UI lifecycle.
 */
class AssistAccessibilityService : AccessibilityService(), AssistantState.ServiceCommandHandler {

    companion object {
        private const val TAG = "AssistMeEngine"
        private val DIALER_PACKAGES = setOf(
            "com.google.android.dialer",
            "com.android.dialer",
            "com.android.incallui",
            "com.samsung.android.incallui",
            "com.oneplus.dialer"
        )
        private const val CONTENT_SCAN_THROTTLE_MS = 220L
    }

    private lateinit var overlay: FloatingGuidanceOverlay
    private lateinit var decisionEngine: ContextDecisionEngine
    private lateinit var callMonitor: CallStateMonitor

    private var lastContentScanTimeMs = 0L
    private var lastWindowLog = ""
    private var lastShadeLog = ""
    private var latestCallState = CallStateMonitor.CallState.IDLE

    override fun onServiceConnected() {
        super.onServiceConnected()
        overlay = FloatingGuidanceOverlay(this)
        decisionEngine = ContextDecisionEngine(overlay)
        callMonitor = CallStateMonitor(this) { state ->
            latestCallState = state
            decisionEngine.onCallStateChanged(state)
            if (state == CallStateMonitor.CallState.RINGING) {
                evaluateCurrentWindows(forceShadeScan = true)
            }
        }

        AssistantState.commandHandler = this
        AssistantState.setServiceConnected(true)
        decisionEngine.setAssistantEnabled(AssistantState.assistantEnabled)
        callMonitor.start()
        evaluateCurrentWindows(forceShadeScan = true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> {
                evaluateCurrentWindows(forceShadeScan = true)
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                if (latestCallState == CallStateMonitor.CallState.RINGING) {
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastContentScanTimeMs >= CONTENT_SCAN_THROTTLE_MS) {
                        lastContentScanTimeMs = now
                        evaluateCurrentWindows(forceShadeScan = true)
                    }
                }
            }
        }
    }

    override fun onInterrupt() {
        Log.w(TAG, "AccessibilityService interrupted")
    }

    override fun onDestroy() {
        if (::callMonitor.isInitialized) callMonitor.stop()
        if (::decisionEngine.isInitialized) decisionEngine.destroy()
        if (AssistantState.commandHandler === this) {
            AssistantState.commandHandler = null
        }
        AssistantState.setServiceConnected(false)
        super.onDestroy()
    }

    override fun onAssistantEnabledChanged(enabled: Boolean) {
        if (!::decisionEngine.isInitialized) return
        decisionEngine.setAssistantEnabled(enabled)
        if (enabled) {
            callMonitor.start()
            evaluateCurrentWindows(forceShadeScan = true)
        }
    }

    override fun onPhonePermissionGranted() {
        if (::callMonitor.isInitialized) {
            callMonitor.start()
        }
    }

    override fun onPreviewGuidance() {
        if (::overlay.isInitialized) {
            overlay.showPreviewSequence()
        }
    }

    private fun evaluateCurrentWindows(forceShadeScan: Boolean) {
        if (!::decisionEngine.isInitialized) return

        val activeRootPkg = rootInActiveWindow?.packageName?.toString()
        val windowList = windows ?: emptyList()

        var callUiVisible = isDialerPackage(activeRootPkg)
        val winParts = ArrayList<String>()
        for (win in windowList) {
            val pkg = win.root?.packageName?.toString() ?: "?"
            winParts.add("$pkg(t=${win.type},act=${win.isActive})")
            if (isDialerPackage(pkg) &&
                win.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                (win.isActive || win.isFocused)
            ) {
                callUiVisible = true
            }
        }

        val winLog = "active=$activeRootPkg | ${winParts.joinToString(",")}"
        if (latestCallState == CallStateMonitor.CallState.RINGING && winLog != lastWindowLog) {
            lastWindowLog = winLog
            Log.i(TAG, "WIN: $winLog")
        }

        val shadeAnalysis = if (
            forceShadeScan &&
            latestCallState == CallStateMonitor.CallState.RINGING &&
            !callUiVisible
        ) {
            NotificationTargetFinder.analyze(windowList)
        } else {
            NotificationTargetFinder.ShadeAnalysis(
                shadeOrBannerVisible = false,
                answerButtonRect = null,
                callNotificationRect = null,
                debugSummary = ""
            )
        }

        if (latestCallState == CallStateMonitor.CallState.RINGING &&
            shadeAnalysis.debugSummary.isNotEmpty() &&
            shadeAnalysis.debugSummary != lastShadeLog
        ) {
            lastShadeLog = shadeAnalysis.debugSummary
            Log.i(TAG, "SHADE: ${shadeAnalysis.debugSummary}")
        }

        val targetRect = shadeAnalysis.answerButtonRect ?: shadeAnalysis.callNotificationRect
        decisionEngine.onUiContextChanged(
            callUiVisible = callUiVisible,
            shadeOrBannerVisible = shadeAnalysis.shadeOrBannerVisible,
            targetRect = targetRect
        )
    }

    private fun isDialerPackage(pkg: String?): Boolean {
        if (pkg.isNullOrBlank()) return false
        return pkg in DIALER_PACKAGES ||
            pkg.contains("dialer", ignoreCase = true) ||
            pkg.contains("incallui", ignoreCase = true)
    }
}
