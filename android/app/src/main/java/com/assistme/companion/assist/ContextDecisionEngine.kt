package com.assistme.companion.assist

import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Rule-based Context Decision Engine (Blueprint Section 8).
 * Decouples incoming-call difficulty detection from the visual guidance renderer
 * so future assistance workflows can reuse the same decision/guidance pipeline.
 */
class ContextDecisionEngine(
    private val overlay: FloatingGuidanceOverlay
) {
    companion object {
        private const val TAG = "AssistMeEngine"
        private const val GUIDANCE_DELAY_MS = 5000L
        private const val ATTENTION_DURATION_MS = 750L
    }

    private val handler = Handler(Looper.getMainLooper())

    private var assistantEnabled = false
    private var callState = CallStateMonitor.CallState.IDLE
    private var isCallUiVisible = false
    private var isShadeOrBannerVisible = false
    private var targetButtonRect: Rect? = null

    private var isGuidanceShowing = false
    private var attentionCompleted = false
    private var delayTimerRunnable: Runnable? = null
    private var attentionTimerRunnable: Runnable? = null

    fun setAssistantEnabled(enabled: Boolean) {
        assistantEnabled = enabled
        evaluate()
    }

    fun onCallStateChanged(newState: CallStateMonitor.CallState) {
        if (callState == newState) return
        val previous = callState
        callState = newState
        Log.i(TAG, "CallState -> $newState")

        // State 4 (Completion): user answered while guidance was active
        if (previous == CallStateMonitor.CallState.RINGING &&
            newState == CallStateMonitor.CallState.OFFHOOK &&
            isGuidanceShowing
        ) {
            cancelTimers()
            isGuidanceShowing = false
            attentionCompleted = false
            overlay.showCompletionAndHide()
            return
        }

        evaluate()
    }

    fun onUiContextChanged(
        callUiVisible: Boolean,
        shadeOrBannerVisible: Boolean,
        targetRect: Rect?
    ) {
        isCallUiVisible = callUiVisible
        isShadeOrBannerVisible = shadeOrBannerVisible
        targetButtonRect = targetRect?.let { Rect(it) }
        evaluate()
    }

    fun destroy() {
        cancelTimers()
        if (isGuidanceShowing) {
            isGuidanceShowing = false
            attentionCompleted = false
            overlay.hide()
        }
    }

    private fun evaluate() {
        if (!assistantEnabled || callState != CallStateMonitor.CallState.RINGING) {
            cancelTimers()
            if (isGuidanceShowing) {
                isGuidanceShowing = false
                attentionCompleted = false
                overlay.hide()
            }
            return
        }

        if (isCallUiVisible) {
            cancelTimers()
            if (isGuidanceShowing) {
                isGuidanceShowing = false
                attentionCompleted = false
                overlay.hide()
            }
            return
        }

        if (isGuidanceShowing) {
            updateActiveGuidanceState()
            return
        }

        if (delayTimerRunnable == null) {
            Log.i(TAG, "Call UI not visible while ringing -> starting 5s timer")
            val runnable = Runnable {
                delayTimerRunnable = null
                if (assistantEnabled &&
                    callState == CallStateMonitor.CallState.RINGING &&
                    !isCallUiVisible
                ) {
                    beginGuidanceSequence()
                }
            }
            delayTimerRunnable = runnable
            handler.postDelayed(runnable, GUIDANCE_DELAY_MS)
        }
    }

    private fun beginGuidanceSequence() {
        isGuidanceShowing = true
        // If Answer button is already visible in shade/heads-up, skip directly to pointing;
        // otherwise start with State 1 (Attention) -> State 2 (Swipe Down).
        if (isShadeOrBannerVisible && targetButtonRect != null) {
            attentionCompleted = true
            overlay.showState(FloatingGuidanceOverlay.GuidanceState.POINT_TARGET, targetButtonRect)
        } else {
            attentionCompleted = false
            overlay.showState(FloatingGuidanceOverlay.GuidanceState.ATTENTION, null)
            val attentionRunnable = Runnable {
                attentionTimerRunnable = null
                attentionCompleted = true
                if (isGuidanceShowing) {
                    updateActiveGuidanceState()
                }
            }
            attentionTimerRunnable = attentionRunnable
            handler.postDelayed(attentionRunnable, ATTENTION_DURATION_MS)
        }
    }

    private fun updateActiveGuidanceState() {
        if (!attentionCompleted) return
        val rect = targetButtonRect
        if (isShadeOrBannerVisible && rect != null) {
            overlay.showState(FloatingGuidanceOverlay.GuidanceState.POINT_TARGET, rect)
        } else {
            overlay.showState(FloatingGuidanceOverlay.GuidanceState.SWIPE_DOWN, null)
        }
    }

    private fun cancelTimers() {
        delayTimerRunnable?.let {
            handler.removeCallbacks(it)
            delayTimerRunnable = null
        }
        attentionTimerRunnable?.let {
            handler.removeCallbacks(it)
            attentionTimerRunnable = null
        }
    }
}
