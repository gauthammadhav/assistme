package com.assistme.companion.voice.guidance

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.core.content.ContextCompat
import com.assistme.companion.assist.FloatingGuidanceOverlay
import kotlin.math.abs

/**
 * Orchestrates live visual hand guidance for VOICE GUIDE requests using the existing
 * [AssistAccessibilityService] and [FloatingGuidanceOverlay].
 *
 * Strictly yields to Call Assistant whenever a call is actively ringing.
 */
class VoiceGuidanceCoordinator(
    private val service: AccessibilityService,
    private val overlay: FloatingGuidanceOverlay,
    private val isCallGuidanceActive: () -> Boolean
) : GuidanceDispatcher.GuidanceRenderer {

    companion object {
        private const val TAG = "AssistMeVoice"
        private const val GUIDANCE_TIMEOUT_MS = 18_000L
        private const val POLL_INTERVAL_MS = 350L
        private const val BRIGHTNESS_SETTINGS_FALLBACK_MS = 1800L
    }

    interface OutcomeListener {
        fun onGuidanceCompleted(guidanceId: String, verified: Boolean, messageMl: String)
    }

    private data class ActiveSession(
        val request: GuidanceRequest,
        var initialBrightness: Int = -1,
        var initialVolume: Int = -1,
        var initialWifiEnabled: Boolean? = null,
        var initialBluetoothEnabled: Boolean? = null,
        var initialNodeChecked: Boolean? = null,
        var targetEverFound: Boolean = false,
        var fallbackNavigationAttempted: Boolean = false,
        val startedAtMs: Long = System.currentTimeMillis()
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeSession: ActiveSession? = null
    private var pollRunnable: Runnable? = null
    private var timeoutRunnable: Runnable? = null
    private var brightnessFallbackRunnable: Runnable? = null

    @Volatile
    var outcomeListener: OutcomeListener? = null

    override fun canRender(): Boolean = !isCallGuidanceActive()

    fun isGuiding(): Boolean = activeSession != null

    override fun render(request: GuidanceRequest): Boolean {
        if (isCallGuidanceActive()) {
            Log.i(TAG, "Deferring voice guidance because Call Assistant is active")
            return false
        }

        mainHandler.post {
            startSessionOnMain(request)
        }
        return true
    }

    fun onAccessibilityTreeChanged(
        windows: List<AccessibilityWindowInfo>,
        activeWindowRoot: AccessibilityNodeInfo?
    ) {
        val session = activeSession ?: return
        if (isCallGuidanceActive()) {
            cancel(notifyIncomplete = false)
            return
        }
        evaluateSession(session, windows, activeWindowRoot)
    }

    fun cancel(notifyIncomplete: Boolean = false) {
        mainHandler.post {
            val session = activeSession ?: return@post
            stopTimersLocked()
            activeSession = null
            if (!isCallGuidanceActive()) {
                overlay.hide()
            }
            if (notifyIncomplete) {
                outcomeListener?.onGuidanceCompleted(
                    guidanceId = session.request.guidanceId,
                    verified = false,
                    messageMl = session.request.instructionMl
                )
            }
        }
    }

    private fun startSessionOnMain(request: GuidanceRequest) {
        stopTimersLocked()
        val session = ActiveSession(
            request = request,
            initialBrightness = readCurrentBrightness(),
            initialVolume = readCurrentMediaVolume(),
            initialWifiEnabled = readWifiEnabledSafely(),
            initialBluetoothEnabled = readBluetoothEnabledSafely()
        )
        activeSession = session

        val opened = openTargetInterface(request)
        if (!opened) {
            activeSession = null
            outcomeListener?.onGuidanceCompleted(
                guidanceId = request.guidanceId,
                verified = false,
                messageMl = "ആവശ്യമായ സ്ക്രീൻ തുറക്കാൻ കഴിഞ്ഞില്ല."
            )
            return
        }

        // Schedule brightness settings fallback if Quick Settings doesn't expose a slider
        if (request.targetElement == "BRIGHTNESS_SLIDER") {
            val fb = Runnable {
                val cur = activeSession
                if (cur != null &&
                    cur.request.guidanceId == request.guidanceId &&
                    !cur.targetEverFound &&
                    !cur.fallbackNavigationAttempted
                ) {
                    cur.fallbackNavigationAttempted = true
                    Log.i(TAG, "Quick Settings slider not found; opening Display Settings fallback")
                    launchSettingsIntent(Settings.ACTION_DISPLAY_SETTINGS)
                }
            }
            brightnessFallbackRunnable = fb
            mainHandler.postDelayed(fb, BRIGHTNESS_SETTINGS_FALLBACK_MS)
        }

        val poll = object : Runnable {
            override fun run() {
                val cur = activeSession ?: return
                if (isCallGuidanceActive()) {
                    cancel(notifyIncomplete = false)
                    return
                }
                evaluateSession(cur, service.windows ?: emptyList(), service.rootInActiveWindow)
                if (activeSession != null) {
                    mainHandler.postDelayed(this, POLL_INTERVAL_MS)
                }
            }
        }
        pollRunnable = poll
        mainHandler.postDelayed(poll, 250L)

        val timeout = Runnable {
            val cur = activeSession ?: return@Runnable
            if (cur.request.guidanceId == request.guidanceId) {
                Log.i(TAG, "Voice guidance timed out for ${request.guidanceId}")
                stopTimersLocked()
                activeSession = null
                if (!isCallGuidanceActive()) {
                    overlay.hide()
                }
                outcomeListener?.onGuidanceCompleted(
                    guidanceId = request.guidanceId,
                    verified = false,
                    messageMl = request.instructionMl
                )
            }
        }
        timeoutRunnable = timeout
        mainHandler.postDelayed(timeout, GUIDANCE_TIMEOUT_MS)
    }

    private fun evaluateSession(
        session: ActiveSession,
        windows: List<AccessibilityWindowInfo>,
        activeWindowRoot: AccessibilityNodeInfo?
    ) {
        val screenWidth = service.resources.displayMetrics.widthPixels
        val match = GuidanceTargetFinder.findTarget(
            targetElement = session.request.targetElement,
            windows = windows,
            activeWindowRoot = activeWindowRoot,
            screenWidthPx = screenWidth
        )

        if (match != null) {
            if (!session.targetEverFound) {
                session.targetEverFound = true
                session.initialNodeChecked = match.isChecked
                brightnessFallbackRunnable?.let { mainHandler.removeCallbacks(it) }
                brightnessFallbackRunnable = null
                Log.i(TAG, "Guidance target found: ${match.debugLabel}")
            }

            if (isActionCompleted(session, match)) {
                completeSession(session)
                return
            }

            val overlayState = when {
                session.request.expectedInteraction.type == "DRAG" &&
                    session.request.expectedInteraction.direction == "LEFT" ->
                    FloatingGuidanceOverlay.GuidanceState.DRAG_LEFT
                session.request.expectedInteraction.type == "DRAG" &&
                    session.request.expectedInteraction.direction == "RIGHT" ->
                    FloatingGuidanceOverlay.GuidanceState.DRAG_RIGHT
                else -> FloatingGuidanceOverlay.GuidanceState.POINT_TARGET
            }
            overlay.showState(overlayState, match.rect)
        } else if (session.targetEverFound && isActionCompleted(session, null)) {
            completeSession(session)
        } else if (session.targetEverFound &&
            System.currentTimeMillis() - session.startedAtMs > 1200L
        ) {
            // User closed the settings/shade without completing
            stopTimersLocked()
            activeSession = null
            if (!isCallGuidanceActive()) {
                overlay.hide()
            }
            outcomeListener?.onGuidanceCompleted(
                guidanceId = session.request.guidanceId,
                verified = false,
                messageMl = session.request.instructionMl
            )
        }
    }

    private fun isActionCompleted(
        session: ActiveSession,
        match: GuidanceTargetFinder.TargetMatch?
    ): Boolean {
        val v = session.request.verification
        return when (v.setting) {
            "BRIGHTNESS" -> {
                val now = readCurrentBrightness()
                if (now < 0 || session.initialBrightness < 0) return false
                when (v.expected) {
                    "DECREASE" -> now <= session.initialBrightness - 4
                    "INCREASE" -> now >= session.initialBrightness + 4
                    else -> abs(now - session.initialBrightness) >= 4
                }
            }

            "MEDIA_VOLUME" -> {
                val now = readCurrentMediaVolume()
                if (now < 0 || session.initialVolume < 0) return false
                when (v.expected) {
                    "DECREASE" -> now < session.initialVolume
                    "INCREASE" -> now > session.initialVolume
                    else -> now != session.initialVolume
                }
            }

            "WIFI" -> {
                val expectedOn = v.expected == "ENABLE"
                val sysWifi = readWifiEnabledSafely()
                if (sysWifi != null && session.initialWifiEnabled != null && sysWifi != session.initialWifiEnabled) {
                    return sysWifi == expectedOn
                }
                val nodeChecked = match?.isChecked
                nodeChecked != null && session.initialNodeChecked != null &&
                    nodeChecked != session.initialNodeChecked && nodeChecked == expectedOn
            }

            "BLUETOOTH" -> {
                val expectedOn = v.expected == "ENABLE"
                val sysBt = readBluetoothEnabledSafely()
                if (sysBt != null && session.initialBluetoothEnabled != null && sysBt != session.initialBluetoothEnabled) {
                    return sysBt == expectedOn
                }
                val nodeChecked = match?.isChecked
                nodeChecked != null && session.initialNodeChecked != null &&
                    nodeChecked != session.initialNodeChecked && nodeChecked == expectedOn
            }

            else -> false
        }
    }

    private fun completeSession(session: ActiveSession) {
        stopTimersLocked()
        activeSession = null
        overlay.showCompletionAndHide()

        val doneMsg = when (session.request.verification.setting) {
            "BRIGHTNESS" -> if (session.request.verification.expected == "DECREASE") {
                "നന്നായി! നിങ്ങൾ തെളിച്ചം കുറച്ചു."
            } else {
                "നന്നായി! നിങ്ങൾ തെളിച്ചം കൂട്ടി."
            }
            "MEDIA_VOLUME" -> if (session.request.verification.expected == "DECREASE") {
                "നന്നായി! നിങ്ങൾ ശബ്ദം കുറച്ചു."
            } else {
                "നന്നായി! നിങ്ങൾ ശബ്ദം കൂട്ടി."
            }
            "WIFI" -> if (session.request.verification.expected == "ENABLE") {
                "നന്നായി! നിങ്ങൾ വൈഫൈ ഓൺ ആക്കി."
            } else {
                "നന്നായി! നിങ്ങൾ വൈഫൈ ഓഫ് ആക്കി."
            }
            "BLUETOOTH" -> if (session.request.verification.expected == "ENABLE") {
                "നന്നായി! നിങ്ങൾ ബ്ലൂടൂത്ത് ഓൺ ആക്കി."
            } else {
                "നന്നായി! നിങ്ങൾ ബ്ലൂടൂത്ത് ഓഫ് ആക്കി."
            }
            else -> "നന്നായി! നിങ്ങൾ വിജയകരമായി പൂർത്തിയാക്കി."
        }

        Log.i(TAG, "Guidance completed & verified for ${session.request.guidanceId}")
        outcomeListener?.onGuidanceCompleted(
            guidanceId = session.request.guidanceId,
            verified = true,
            messageMl = doneMsg
        )
    }

    private fun openTargetInterface(request: GuidanceRequest): Boolean {
        return when (request.targetElement) {
            "BRIGHTNESS_SLIDER" -> {
                service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS) ||
                    launchSettingsIntent(Settings.ACTION_DISPLAY_SETTINGS)
            }
            "VOLUME_SLIDER" -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    launchSettingsIntent(Settings.Panel.ACTION_VOLUME) ||
                        launchSettingsIntent(Settings.ACTION_SOUND_SETTINGS)
                } else {
                    launchSettingsIntent(Settings.ACTION_SOUND_SETTINGS)
                }
            }
            "WIFI_TOGGLE" -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    launchSettingsIntent(Settings.Panel.ACTION_WIFI) ||
                        launchSettingsIntent(Settings.ACTION_WIFI_SETTINGS)
                } else {
                    launchSettingsIntent(Settings.ACTION_WIFI_SETTINGS)
                }
            }
            "BLUETOOTH_TOGGLE" -> launchSettingsIntent(Settings.ACTION_BLUETOOTH_SETTINGS)
            else -> false
        }
    }

    private fun launchSettingsIntent(action: String): Boolean {
        val intent = Intent(action).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            service.startActivity(intent)
            true
        } catch (e: Exception) {
            Log.w(TAG, "Failed launching $action: ${e.message}")
            false
        }
    }

    private fun readCurrentBrightness(): Int {
        return try {
            Settings.System.getInt(service.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        } catch (_: Exception) {
            -1
        }
    }

    private fun readCurrentMediaVolume(): Int {
        return try {
            val am = service.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            am?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: -1
        } catch (_: Exception) {
            -1
        }
    }

    private fun readWifiEnabledSafely(): Boolean? {
        if (ContextCompat.checkSelfPermission(service, Manifest.permission.ACCESS_WIFI_STATE)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }
        return try {
            val wm = service.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            wm?.isWifiEnabled
        } catch (_: Exception) {
            null
        }
    }

    @SuppressLint("MissingPermission")
    private fun readBluetoothEnabledSafely(): Boolean? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(service, Manifest.permission.BLUETOOTH_CONNECT)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }
        return try {
            val bm = service.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            bm?.adapter?.isEnabled
        } catch (_: Exception) {
            null
        }
    }

    private fun stopTimersLocked() {
        pollRunnable?.let { mainHandler.removeCallbacks(it) }
        pollRunnable = null
        timeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        timeoutRunnable = null
        brightnessFallbackRunnable?.let { mainHandler.removeCallbacks(it) }
        brightnessFallbackRunnable = null
    }
}
