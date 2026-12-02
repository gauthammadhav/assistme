package com.assistme.companion.assist

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.transition.TransitionManager
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.assistme.companion.R
import com.assistme.companion.assist.messaging.ClassificationConfidence
import com.assistme.companion.assist.messaging.MessageClassificationResult
import com.assistme.companion.assist.messaging.MessageImportance
import com.assistme.companion.assist.messaging.MessageSecurity

/**
 * Renders the senior-accessible floating Message Intelligence card directly over Google Messages
 * using AccessibilityService TYPE_ACCESSIBILITY_OVERLAY without stealing input focus.
 */
class FloatingMessageOverlay(private val serviceContext: Context) {

    companion object {
        private const val TAG = "AssistMeEngine"
        private const val ENTER_DURATION_MS = 280L
        private const val EXIT_DURATION_MS = 200L
        private const val REFRESH_DURATION_MS = 220L
    }

    private data class CardStyle(
        val cardBg: Int,
        val cardBorder: Int,
        val badgeCircleBg: Int,
        val badgeTextColor: Int,
        val titleColor: Int,
        val detailsBg: Int,
        val detailsBorder: Int,
        val primaryBtnBg: Int,
        val secondaryBtnBg: Int,
        val secondaryBtnText: Int,
        val secondaryBtnBorder: Int,
        val iconRes: Int
    )

    private val windowManager =
        serviceContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var overlayView: View? = null
    private var activeAnimator: Animator? = null
    private var pulseAnimator: AnimatorSet? = null
    private var isDismissing = false
    private var detailsExpanded = false

    fun showClassification(result: MessageClassificationResult) {
        mainHandler.post {
            val wasAlreadyAttached = overlayView != null && !isDismissing
            if (isDismissing) {
                activeAnimator?.cancel()
                detachOverlayImmediate()
            }
            if (overlayView == null) {
                attachOverlay()
            }
            val root = overlayView ?: return@post
            bindResult(root, result)
            if (wasAlreadyAttached) {
                animateRefresh(root, result.security == MessageSecurity.SUSPICIOUS)
            } else {
                animateEntrance(root, result.security == MessageSecurity.SUSPICIOUS)
            }
        }
    }

    fun hide() {
        mainHandler.post {
            if (overlayView == null || isDismissing) return@post
            animateExitAndDetach()
        }
    }

    fun hideImmediate() {
        mainHandler.post {
            activeAnimator?.cancel()
            pulseAnimator?.cancel()
            detachOverlayImmediate()
        }
    }

    private fun attachOverlay() {
        val inflater = LayoutInflater.from(serviceContext)
        val view = inflater.inflate(R.layout.overlay_message_intelligence, null)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dpToPx(8f)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        try {
            windowManager.addView(view, params)
            overlayView = view
            isDismissing = false
            AssistantState.setMessageCardVisible(true)
            setupSwipeToDismiss(view)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to attach message intelligence overlay: ${e.message}")
        }
    }

    private fun detachOverlayImmediate() {
        activeAnimator?.cancel()
        activeAnimator = null
        pulseAnimator?.cancel()
        pulseAnimator = null
        isDismissing = false
        overlayView?.let { view ->
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
        }
        overlayView = null
        AssistantState.setMessageCardVisible(false)
    }

    private fun bindResult(root: View, result: MessageClassificationResult) {
        val cardContainer = root.findViewById<LinearLayout>(R.id.messageCardContainer)
        val dragHandle = root.findViewById<View>(R.id.dragHandle)
        val badgeCircle = root.findViewById<View>(R.id.badgeIconCircle)
        val iconView = root.findViewById<ImageView>(R.id.ivCardStatusIcon)
        val badgeLabel = root.findViewById<TextView>(R.id.tvCardBadgeLabel)
        val secondaryBadge = root.findViewById<TextView>(R.id.tvSecondaryBadge)
        val titleView = root.findViewById<TextView>(R.id.tvCardTitle)
        val bodyView = root.findViewById<TextView>(R.id.tvCardBody)
        val detailsContainer = root.findViewById<LinearLayout>(R.id.detailsContainer)
        val reasonsHeader = root.findViewById<TextView>(R.id.tvReasonsHeader)
        val reasonsList = root.findViewById<TextView>(R.id.tvReasonsList)
        val confidenceNote = root.findViewById<TextView>(R.id.tvConfidenceNote)
        val toggleDetailsBtn = root.findViewById<TextView>(R.id.btnToggleDetails)
        val dismissBtn = root.findViewById<TextView>(R.id.btnDismiss)
        val closeIconBtn = root.findViewById<View>(R.id.btnCloseIcon)

        val style = resolveStyle(result)

        cardContainer.background = roundedBox(
            fillColor = style.cardBg,
            strokeColor = style.cardBorder,
            strokeWidthDp = 2f,
            cornerRadiusDp = 22f
        )
        dragHandle.background = roundedBox(
            fillColor = style.badgeTextColor,
            strokeColor = Color.TRANSPARENT,
            strokeWidthDp = 0f,
            cornerRadiusDp = 4f
        )
        badgeCircle.background = circleDrawable(style.badgeCircleBg)
        iconView.setImageResource(style.iconRes)

        detailsContainer.background = roundedBox(
            fillColor = style.detailsBg,
            strokeColor = style.detailsBorder,
            strokeWidthDp = 1f,
            cornerRadiusDp = 14f
        )

        dismissBtn.background = roundedBox(
            fillColor = style.primaryBtnBg,
            strokeColor = Color.TRANSPARENT,
            strokeWidthDp = 0f,
            cornerRadiusDp = 14f
        )
        toggleDetailsBtn.background = roundedBox(
            fillColor = style.secondaryBtnBg,
            strokeColor = style.secondaryBtnBorder,
            strokeWidthDp = 1.5f,
            cornerRadiusDp = 14f
        )
        toggleDetailsBtn.setTextColor(style.secondaryBtnText)

        badgeLabel.setTextColor(style.badgeTextColor)
        titleView.setTextColor(style.titleColor)

        val isSuspicious = result.security == MessageSecurity.SUSPICIOUS
        if (isSuspicious && result.importance == MessageImportance.IMPORTANT) {
            secondaryBadge.visibility = View.VISIBLE
            secondaryBadge.text = "IMPORTANT • VERIFY CAREFULLY"
            secondaryBadge.setTextColor(Color.parseColor("#163A5F"))
            secondaryBadge.background = roundedBox(
                fillColor = Color.parseColor("#E8F0F8"),
                strokeColor = Color.parseColor("#B9CDE2"),
                strokeWidthDp = 1f,
                cornerRadiusDp = 8f
            )
        } else {
            secondaryBadge.visibility = View.GONE
        }

        when {
            isSuspicious -> {
                badgeLabel.text = "WARNING"
                titleView.text = "Potentially suspicious message"
                bodyView.text = "Please verify with the official organisation before taking action."
                reasonsHeader.text = "Why we flagged it:"
            }
            result.importance == MessageImportance.IMPORTANT -> {
                badgeLabel.text = "IMPORTANT MESSAGE"
                titleView.text = result.importanceCategory.userSummary
                    .ifBlank { "Important notification." }
                bodyView.text = buildNonSuspiciousBody(
                    primary = "This message may require your attention.",
                    security = result.security
                )
                reasonsHeader.text = "Why we marked this important:"
            }
            result.importance == MessageImportance.PROMOTIONAL -> {
                badgeLabel.text = "PROMOTIONAL MESSAGE"
                titleView.text = "This appears to be a marketing or discount offer."
                bodyView.text = buildNonSuspiciousBody(
                    primary = "Not urgent.",
                    security = result.security
                )
                reasonsHeader.text = "What we noticed:"
            }
            result.importance == MessageImportance.NORMAL -> {
                badgeLabel.text = "NORMAL MESSAGE"
                titleView.text = "No obvious security warning was detected."
                bodyView.text = buildNonSuspiciousBody(
                    primary = "This looks like a casual or personal message.",
                    security = result.security
                )
                reasonsHeader.text = "What we noticed:"
            }
            else -> {
                badgeLabel.text = "UNABLE TO IDENTIFY"
                titleView.text = "We couldn't confidently classify this message."
                bodyView.text = if (result.security == MessageSecurity.UNKNOWN) {
                    "Please read carefully before clicking any links or sharing details."
                } else {
                    "No known suspicious pattern was detected, though the category is unclear."
                }
                reasonsHeader.text = "Details:"
            }
        }

        val bullets = result.reasons
            .filter { it.isNotBlank() }
            .joinToString("\n") { "• $it" }
        reasonsList.text = bullets.ifBlank { "• Checked using on-device message rules" }
        confidenceNote.text = buildConfidenceNote(result)

        // Show reasons immediately for suspicious messages; keep other cards compact unless expanded.
        detailsExpanded = isSuspicious
        updateDetailsVisibility(
            cardContainer = cardContainer,
            detailsContainer = detailsContainer,
            toggleButton = toggleDetailsBtn,
            animate = false
        )

        toggleDetailsBtn.setOnClickListener {
            detailsExpanded = !detailsExpanded
            updateDetailsVisibility(
                cardContainer = cardContainer,
                detailsContainer = detailsContainer,
                toggleButton = toggleDetailsBtn,
                animate = true
            )
        }

        dismissBtn.setOnClickListener { hide() }
        closeIconBtn.setOnClickListener { hide() }
    }

    private fun buildNonSuspiciousBody(primary: String, security: MessageSecurity): String {
        val securityLine = when (security) {
            MessageSecurity.NO_KNOWN_THREAT -> "No known suspicious pattern was detected."
            MessageSecurity.UNKNOWN -> "Security status could not be confirmed."
            MessageSecurity.SUSPICIOUS -> ""
        }
        return if (securityLine.isBlank()) primary else "$primary\n$securityLine"
    }

    private fun buildConfidenceNote(result: MessageClassificationResult): String {
        val strength = when (result.confidence) {
            ClassificationConfidence.HIGH -> "Strong rule match"
            ClassificationConfidence.MEDIUM -> "Moderate rule match"
            ClassificationConfidence.LOW -> "Limited rule match"
        }
        val safetyReminder = when (result.security) {
            MessageSecurity.SUSPICIOUS -> "Checked locally on your device."
            MessageSecurity.NO_KNOWN_THREAT -> "Checked locally; pattern checks cannot guarantee safety."
            MessageSecurity.UNKNOWN -> "Checked locally; verify unfamiliar senders directly."
        }
        return "$strength • $safetyReminder"
    }

    private fun updateDetailsVisibility(
        cardContainer: ViewGroup,
        detailsContainer: View,
        toggleButton: TextView,
        animate: Boolean
    ) {
        if (animate) {
            TransitionManager.beginDelayedTransition(cardContainer)
        }
        detailsContainer.visibility = if (detailsExpanded) View.VISIBLE else View.GONE
        toggleButton.text = if (detailsExpanded) "Hide details" else "Show details"
    }

    private fun animateEntrance(root: View, pulseWarningIcon: Boolean) {
        activeAnimator?.cancel()
        pulseAnimator?.cancel()

        val card = root.findViewById<View>(R.id.messageCardContainer)
        card.alpha = 0f
        card.translationY = dpToPx(44f).toFloat()
        card.scaleX = 0.96f
        card.scaleY = 0.96f

        val fadeIn = ObjectAnimator.ofFloat(card, View.ALPHA, 0f, 1f).apply {
            duration = ENTER_DURATION_MS
            interpolator = DecelerateInterpolator()
        }
        val slideUp = ObjectAnimator.ofFloat(card, View.TRANSLATION_Y, dpToPx(44f).toFloat(), 0f).apply {
            duration = ENTER_DURATION_MS
            interpolator = OvershootInterpolator(0.75f)
        }
        val scaleX = ObjectAnimator.ofFloat(card, View.SCALE_X, 0.96f, 1f).apply {
            duration = ENTER_DURATION_MS
            interpolator = DecelerateInterpolator()
        }
        val scaleY = ObjectAnimator.ofFloat(card, View.SCALE_Y, 0.96f, 1f).apply {
            duration = ENTER_DURATION_MS
            interpolator = DecelerateInterpolator()
        }

        val enterSet = AnimatorSet().apply {
            playTogether(fadeIn, slideUp, scaleX, scaleY)
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (pulseWarningIcon && overlayView != null && !isDismissing) {
                        startGentleWarningPulse(root)
                    }
                }
            })
            start()
        }
        activeAnimator = enterSet
    }

    private fun animateRefresh(root: View, pulseWarningIcon: Boolean) {
        activeAnimator?.cancel()
        pulseAnimator?.cancel()

        val card = root.findViewById<View>(R.id.messageCardContainer)
        card.translationY = dpToPx(10f).toFloat()
        card.alpha = 0.65f

        val fade = ObjectAnimator.ofFloat(card, View.ALPHA, 0.65f, 1f).apply {
            duration = REFRESH_DURATION_MS
            interpolator = DecelerateInterpolator()
        }
        val settle = ObjectAnimator.ofFloat(card, View.TRANSLATION_Y, dpToPx(10f).toFloat(), 0f).apply {
            duration = REFRESH_DURATION_MS
            interpolator = DecelerateInterpolator()
        }

        activeAnimator = AnimatorSet().apply {
            playTogether(fade, settle)
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (pulseWarningIcon && overlayView != null && !isDismissing) {
                        startGentleWarningPulse(root)
                    }
                }
            })
            start()
        }
    }

    private fun startGentleWarningPulse(root: View) {
        val badgeCircle = root.findViewById<View>(R.id.badgeIconCircle) ?: return
        badgeCircle.scaleX = 1f
        badgeCircle.scaleY = 1f

        val sx = ObjectAnimator.ofFloat(badgeCircle, View.SCALE_X, 1f, 1.15f).apply {
            duration = 420L
            repeatCount = 3
            repeatMode = ValueAnimator.REVERSE
        }
        val sy = ObjectAnimator.ofFloat(badgeCircle, View.SCALE_Y, 1f, 1.15f).apply {
            duration = 420L
            repeatCount = 3
            repeatMode = ValueAnimator.REVERSE
        }
        pulseAnimator = AnimatorSet().apply {
            playTogether(sx, sy)
            start()
        }
    }

    private fun animateExitAndDetach() {
        val root = overlayView ?: return
        val card = root.findViewById<View>(R.id.messageCardContainer)
        isDismissing = true
        activeAnimator?.cancel()
        pulseAnimator?.cancel()

        val fadeOut = ObjectAnimator.ofFloat(card, View.ALPHA, card.alpha, 0f).apply {
            duration = EXIT_DURATION_MS
            interpolator = AccelerateInterpolator()
        }
        val slideDown = ObjectAnimator.ofFloat(
            card,
            View.TRANSLATION_Y,
            card.translationY,
            dpToPx(38f).toFloat()
        ).apply {
            duration = EXIT_DURATION_MS
            interpolator = AccelerateInterpolator()
        }

        activeAnimator = AnimatorSet().apply {
            playTogether(fadeOut, slideDown)
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    detachOverlayImmediate()
                }
            })
            start()
        }
    }

    private fun setupSwipeToDismiss(root: View) {
        val card = root.findViewById<View>(R.id.messageCardContainer)
        val dismissThresholdPx = dpToPx(48f).toFloat()
        var startY = 0f
        var dragging = false

        card.setOnTouchListener { _, event ->
            if (isDismissing) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startY = event.rawY
                    dragging = false
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val deltaY = event.rawY - startY
                    if (deltaY > dpToPx(10f)) {
                        dragging = true
                        card.translationY = deltaY
                        card.alpha = (1f - (deltaY / dpToPx(160f))).coerceIn(0.45f, 1f)
                        true
                    } else {
                        false
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        if (card.translationY >= dismissThresholdPx) {
                            hide()
                        } else {
                            card.animate()
                                .translationY(0f)
                                .alpha(1f)
                                .setDuration(160L)
                                .start()
                        }
                        dragging = false
                        true
                    } else {
                        false
                    }
                }
                else -> false
            }
        }
    }

    private fun resolveStyle(result: MessageClassificationResult): CardStyle {
        return when {
            result.security == MessageSecurity.SUSPICIOUS -> CardStyle(
                cardBg = Color.parseColor("#FEF2F2"),
                cardBorder = Color.parseColor("#DC2626"),
                badgeCircleBg = Color.parseColor("#B91C1C"),
                badgeTextColor = Color.parseColor("#991B1B"),
                titleColor = Color.parseColor("#7F1D1D"),
                detailsBg = Color.parseColor("#FFFFFF"),
                detailsBorder = Color.parseColor("#F5B8B8"),
                primaryBtnBg = Color.parseColor("#B91C1C"),
                secondaryBtnBg = Color.parseColor("#FFFFFF"),
                secondaryBtnText = Color.parseColor("#991B1B"),
                secondaryBtnBorder = Color.parseColor("#F5B8B8"),
                iconRes = R.drawable.ic_msg_warning
            )
            result.importance == MessageImportance.IMPORTANT -> CardStyle(
                cardBg = Color.parseColor("#F2F7FC"),
                cardBorder = Color.parseColor("#163A5F"),
                badgeCircleBg = Color.parseColor("#163A5F"),
                badgeTextColor = Color.parseColor("#163A5F"),
                titleColor = Color.parseColor("#0F172A"),
                detailsBg = Color.parseColor("#FFFFFF"),
                detailsBorder = Color.parseColor("#B9CDE2"),
                primaryBtnBg = Color.parseColor("#163A5F"),
                secondaryBtnBg = Color.parseColor("#FFFFFF"),
                secondaryBtnText = Color.parseColor("#163A5F"),
                secondaryBtnBorder = Color.parseColor("#B9CDE2"),
                iconRes = R.drawable.ic_msg_info
            )
            result.importance == MessageImportance.PROMOTIONAL -> CardStyle(
                cardBg = Color.parseColor("#FFFBEB"),
                cardBorder = Color.parseColor("#D97706"),
                badgeCircleBg = Color.parseColor("#B45309"),
                badgeTextColor = Color.parseColor("#92400E"),
                titleColor = Color.parseColor("#111827"),
                detailsBg = Color.parseColor("#FFFFFF"),
                detailsBorder = Color.parseColor("#FCD34D"),
                primaryBtnBg = Color.parseColor("#B45309"),
                secondaryBtnBg = Color.parseColor("#FFFFFF"),
                secondaryBtnText = Color.parseColor("#92400E"),
                secondaryBtnBorder = Color.parseColor("#FCD34D"),
                iconRes = R.drawable.ic_msg_promo
            )
            result.importance == MessageImportance.NORMAL -> CardStyle(
                cardBg = Color.parseColor("#E9F5EF"),
                cardBorder = Color.parseColor("#2E7D5B"),
                badgeCircleBg = Color.parseColor("#2E7D5B"),
                badgeTextColor = Color.parseColor("#1E5B41"),
                titleColor = Color.parseColor("#111827"),
                detailsBg = Color.parseColor("#FFFFFF"),
                detailsBorder = Color.parseColor("#9ED2B8"),
                primaryBtnBg = Color.parseColor("#2E7D5B"),
                secondaryBtnBg = Color.parseColor("#FFFFFF"),
                secondaryBtnText = Color.parseColor("#1E5B41"),
                secondaryBtnBorder = Color.parseColor("#9ED2B8"),
                iconRes = R.drawable.ic_check_mark
            )
            else -> CardStyle(
                cardBg = Color.parseColor("#F7F5F0"),
                cardBorder = Color.parseColor("#64748B"),
                badgeCircleBg = Color.parseColor("#475569"),
                badgeTextColor = Color.parseColor("#334155"),
                titleColor = Color.parseColor("#111827"),
                detailsBg = Color.parseColor("#FFFFFF"),
                detailsBorder = Color.parseColor("#CBD5E1"),
                primaryBtnBg = Color.parseColor("#334155"),
                secondaryBtnBg = Color.parseColor("#FFFFFF"),
                secondaryBtnText = Color.parseColor("#334155"),
                secondaryBtnBorder = Color.parseColor("#CBD5E1"),
                iconRes = R.drawable.ic_msg_unknown
            )
        }
    }

    private fun roundedBox(
        fillColor: Int,
        strokeColor: Int,
        strokeWidthDp: Float,
        cornerRadiusDp: Float
    ): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPx(cornerRadiusDp).toFloat()
            setColor(fillColor)
            if (strokeWidthDp > 0f && strokeColor != Color.TRANSPARENT) {
                setStroke(dpToPx(strokeWidthDp), strokeColor)
            }
        }
    }

    private fun circleDrawable(fillColor: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fillColor)
        }
    }

    private fun dpToPx(dp: Float): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp,
            serviceContext.resources.displayMetrics
        ).toInt()
    }
}
