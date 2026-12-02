package com.assistme.companion.assist

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import com.assistme.companion.R

/**
 * Visual Guidance Engine (Blueprint Section 5):
 * Renders a non-touch-blocking TYPE_ACCESSIBILITY_OVERLAY supporting all 4 animation states:
 * 1. ATTENTION: gentle bouncing hand to catch attention
 * 2. SWIPE_DOWN: repeated downward swipe gesture from top-center
 * 3. POINT_TARGET: glides onto the exact Answer button and points/pulses
 * 4. COMPLETION: soft-green checkmark confirmation, then auto-dismisses
 */
class FloatingGuidanceOverlay(private val serviceContext: Context) {

    enum class GuidanceState {
        NONE,
        ATTENTION,
        SWIPE_DOWN,
        POINT_TARGET,
        COMPLETION
    }

    companion object {
        private const val TAG = "AssistMeEngine"
        private const val COMPLETION_DISPLAY_MS = 1100L
    }

    private val windowManager =
        serviceContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var overlayView: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var currentAnimator: AnimatorSet? = null
    private var currentState = GuidanceState.NONE
    private var lastTargetRect: Rect? = null
    private val previewRunnables = ArrayList<Runnable>()
    private var completionHideRunnable: Runnable? = null

    fun showState(state: GuidanceState, targetRect: Rect?) {
        mainHandler.post {
            cancelPendingHides()
            if (overlayView == null) {
                attachOverlay()
            }
            applyState(state, targetRect)
        }
    }

    fun showCompletionAndHide() {
        mainHandler.post {
            cancelPendingHides()
            if (overlayView == null) {
                attachOverlay()
            }
            applyState(GuidanceState.COMPLETION, null)
            val hideRunnable = Runnable {
                completionHideRunnable = null
                detachOverlay()
            }
            completionHideRunnable = hideRunnable
            mainHandler.postDelayed(hideRunnable, COMPLETION_DISPLAY_MS)
        }
    }

    fun showPreviewSequence() {
        mainHandler.post {
            cancelPendingHides()
            if (overlayView == null) {
                attachOverlay()
            }
            applyState(GuidanceState.ATTENTION, null)

            schedulePreviewStep(750L) {
                if (overlayView != null) applyState(GuidanceState.SWIPE_DOWN, null)
            }
            schedulePreviewStep(3200L) {
                if (overlayView != null) applyState(GuidanceState.COMPLETION, null)
            }
            schedulePreviewStep(4300L) {
                detachOverlay()
            }
        }
    }

    fun hide() {
        mainHandler.post {
            cancelPendingHides()
            detachOverlay()
        }
    }

    private fun schedulePreviewStep(delayMs: Long, action: () -> Unit) {
        val runnable = Runnable { action() }
        previewRunnables.add(runnable)
        mainHandler.postDelayed(runnable, delayMs)
    }

    private fun attachOverlay() {
        val inflater = LayoutInflater.from(serviceContext)
        val view = inflater.inflate(R.layout.overlay_guidance, null)

        val params = WindowManager.LayoutParams(
            dpToPx(96f),
            dpToPx(152f),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fitInsetsTypes = 0
            }
        }

        try {
            windowManager.addView(view, params)
            overlayView = view
            layoutParams = params
            currentState = GuidanceState.NONE
            AssistantState.setGuidanceVisible(true)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to attach overlay: ${e.message}")
        }
    }

    private fun detachOverlay() {
        currentAnimator?.cancel()
        currentAnimator = null
        currentState = GuidanceState.NONE
        lastTargetRect = null
        overlayView?.let { view ->
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
        }
        overlayView = null
        layoutParams = null
        AssistantState.setGuidanceVisible(false)
    }

    private fun applyState(state: GuidanceState, targetRect: Rect?) {
        val view = overlayView ?: return
        val params = layoutParams ?: return
        val screenWidth = serviceContext.resources.displayMetrics.widthPixels
        Log.i(TAG, "OVERLAY -> $state (target=$targetRect)")

        when (state) {
            GuidanceState.ATTENTION -> {
                val centerX = ((screenWidth - params.width) / 2).coerceAtLeast(0)
                val topY = dpToPx(56f)
                updatePositionIfNeeded(view, params, centerX, topY)
                if (currentState != GuidanceState.ATTENTION) {
                    currentState = GuidanceState.ATTENTION
                    lastTargetRect = null
                    startAttentionAnimation(view)
                }
            }

            GuidanceState.SWIPE_DOWN -> {
                val centerX = ((screenWidth - params.width) / 2).coerceAtLeast(0)
                val topY = dpToPx(52f)
                updatePositionIfNeeded(view, params, centerX, topY)
                if (currentState != GuidanceState.SWIPE_DOWN) {
                    currentState = GuidanceState.SWIPE_DOWN
                    lastTargetRect = null
                    startSwipeDownAnimation(view)
                }
            }

            GuidanceState.POINT_TARGET -> {
                val rect = targetRect ?: return
                val fingerTipOffsetX = dpToPx(48f)
                val fingerTipOffsetY = dpToPx(24f)
                val verticalPointOffset = dpToPx(8f)
                val targetX = (rect.centerX() - fingerTipOffsetX)
                    .coerceIn(0, (screenWidth - params.width).coerceAtLeast(0))
                val targetY = (rect.centerY() + verticalPointOffset - fingerTipOffsetY)
                    .coerceAtLeast(0)

                updatePositionIfNeeded(view, params, targetX, targetY)
                if (currentState != GuidanceState.POINT_TARGET || lastTargetRect != rect) {
                    currentState = GuidanceState.POINT_TARGET
                    lastTargetRect = Rect(rect)
                    startPointAnimation(view)
                }
            }

            GuidanceState.COMPLETION -> {
                if (currentState != GuidanceState.COMPLETION) {
                    currentState = GuidanceState.COMPLETION
                    lastTargetRect = null
                    startCompletionAnimation(view)
                }
            }

            GuidanceState.NONE -> Unit
        }
    }

    private fun updatePositionIfNeeded(
        view: View,
        params: WindowManager.LayoutParams,
        x: Int,
        y: Int
    ) {
        if (params.x != x || params.y != y) {
            params.x = x
            params.y = y
            try {
                windowManager.updateViewLayout(view, params)
            } catch (_: Exception) {
            }
        }
    }

    private fun startAttentionAnimation(root: View) {
        currentAnimator?.cancel()
        val hand = root.findViewById<ImageView>(R.id.ivGuidanceHand) ?: return
        val pulse = root.findViewById<View>(R.id.viewTapPulse) ?: return
        val badge = root.findViewById<View>(R.id.completionBadge)

        badge?.visibility = View.GONE
        hand.visibility = View.VISIBLE
        pulse.visibility = View.VISIBLE
        hand.alpha = 1f
        hand.translationY = 0f
        pulse.translationY = 0f

        val bounce = ObjectAnimator.ofFloat(hand, View.TRANSLATION_Y, 0f, dpToPx(12f).toFloat()).apply {
            duration = 350L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
        }
        val scaleX = ObjectAnimator.ofFloat(pulse, View.SCALE_X, 0.8f, 1.35f).apply {
            duration = 550L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
        }
        val scaleY = ObjectAnimator.ofFloat(pulse, View.SCALE_Y, 0.8f, 1.35f).apply {
            duration = 550L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
        }

        currentAnimator = AnimatorSet().apply {
            playTogether(bounce, scaleX, scaleY)
            start()
        }
    }

    private fun startSwipeDownAnimation(root: View) {
        currentAnimator?.cancel()
        val hand = root.findViewById<ImageView>(R.id.ivGuidanceHand) ?: return
        val pulse = root.findViewById<View>(R.id.viewTapPulse) ?: return
        val badge = root.findViewById<View>(R.id.completionBadge)

        badge?.visibility = View.GONE
        hand.visibility = View.VISIBLE
        pulse.visibility = View.VISIBLE
        pulse.scaleX = 1f
        pulse.scaleY = 1f

        val travelPx = dpToPx(74f).toFloat()

        val handMove = ObjectAnimator.ofFloat(hand, View.TRANSLATION_Y, 0f, travelPx).apply {
            duration = 1050L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
            interpolator = AccelerateDecelerateInterpolator()
        }
        val handAlpha = ObjectAnimator.ofFloat(hand, View.ALPHA, 1f, 1f, 0.2f).apply {
            duration = 1050L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
        }
        val pulseMove = ObjectAnimator.ofFloat(pulse, View.TRANSLATION_Y, 0f, travelPx).apply {
            duration = 1050L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
            interpolator = AccelerateDecelerateInterpolator()
        }
        val pulseAlpha = ObjectAnimator.ofFloat(pulse, View.ALPHA, 0.9f, 0.9f, 0.1f).apply {
            duration = 1050L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
        }

        currentAnimator = AnimatorSet().apply {
            playTogether(handMove, handAlpha, pulseMove, pulseAlpha)
            start()
        }
    }

    private fun startPointAnimation(root: View) {
        currentAnimator?.cancel()
        val hand = root.findViewById<ImageView>(R.id.ivGuidanceHand) ?: return
        val pulse = root.findViewById<View>(R.id.viewTapPulse) ?: return
        val badge = root.findViewById<View>(R.id.completionBadge)

        badge?.visibility = View.GONE
        hand.visibility = View.VISIBLE
        pulse.visibility = View.VISIBLE
        hand.alpha = 1f
        pulse.translationY = 0f

        val bouncePx = dpToPx(12f).toFloat()

        val handBounce = ObjectAnimator.ofFloat(hand, View.TRANSLATION_Y, bouncePx, 0f).apply {
            duration = 550L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
        }
        val pulseScaleX = ObjectAnimator.ofFloat(pulse, View.SCALE_X, 0.75f, 1.35f).apply {
            duration = 750L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
        }
        val pulseScaleY = ObjectAnimator.ofFloat(pulse, View.SCALE_Y, 0.75f, 1.35f).apply {
            duration = 750L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
        }
        val pulseAlpha = ObjectAnimator.ofFloat(pulse, View.ALPHA, 0.95f, 0.25f).apply {
            duration = 750L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
        }

        currentAnimator = AnimatorSet().apply {
            playTogether(handBounce, pulseScaleX, pulseScaleY, pulseAlpha)
            start()
        }
    }

    private fun startCompletionAnimation(root: View) {
        currentAnimator?.cancel()
        val hand = root.findViewById<ImageView>(R.id.ivGuidanceHand) ?: return
        val pulse = root.findViewById<View>(R.id.viewTapPulse) ?: return
        val badge = root.findViewById<View>(R.id.completionBadge) ?: return

        hand.visibility = View.GONE
        pulse.visibility = View.GONE
        badge.visibility = View.VISIBLE
        badge.scaleX = 0.5f
        badge.scaleY = 0.5f
        badge.alpha = 0f

        val scaleX = ObjectAnimator.ofFloat(badge, View.SCALE_X, 0.5f, 1f).apply {
            duration = 320L
            interpolator = OvershootInterpolator()
        }
        val scaleY = ObjectAnimator.ofFloat(badge, View.SCALE_Y, 0.5f, 1f).apply {
            duration = 320L
            interpolator = OvershootInterpolator()
        }
        val fadeIn = ObjectAnimator.ofFloat(badge, View.ALPHA, 0f, 1f).apply {
            duration = 220L
        }

        currentAnimator = AnimatorSet().apply {
            playTogether(scaleX, scaleY, fadeIn)
            start()
        }
    }

    private fun dpToPx(dp: Float): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp,
            serviceContext.resources.displayMetrics
        ).toInt()
    }

    private fun cancelPendingHides() {
        completionHideRunnable?.let {
            mainHandler.removeCallbacks(it)
            completionHideRunnable = null
        }
        for (r in previewRunnables) {
            mainHandler.removeCallbacks(r)
        }
        previewRunnables.clear()
    }
}
