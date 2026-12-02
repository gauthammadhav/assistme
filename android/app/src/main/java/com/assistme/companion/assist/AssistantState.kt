package com.assistme.companion.assist

import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Shared thread-safe state connecting the Android AccessibilityService,
 * the Context Decision Engine, and the React Native bridge module.
 */
object AssistantState {
    private const val TAG = "AssistMeEngine"

    interface StatusListener {
        fun onStatusChanged()
    }

    interface ServiceCommandHandler {
        fun onAssistantEnabledChanged(enabled: Boolean)
        fun onPhonePermissionGranted()
        fun onPreviewGuidance()
        fun onPreviewMessageCard()
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<StatusListener>()

    @Volatile
    var assistantEnabled: Boolean = false
        private set

    @Volatile
    var serviceConnected: Boolean = false
        private set

    @Volatile
    var guidanceVisible: Boolean = false
        private set

    @Volatile
    var messageCardVisible: Boolean = false
        private set

    @Volatile
    var commandHandler: ServiceCommandHandler? = null

    fun addListener(listener: StatusListener) {
        listeners.add(listener)
    }

    fun removeListener(listener: StatusListener) {
        listeners.remove(listener)
    }

    fun setAssistantEnabled(enabled: Boolean) {
        if (assistantEnabled == enabled) return
        assistantEnabled = enabled
        Log.i(TAG, if (enabled) "Assistant STARTED" else "Assistant STOPPED")
        commandHandler?.onAssistantEnabledChanged(enabled)
        notifyListeners()
    }

    fun setServiceConnected(connected: Boolean) {
        if (serviceConnected == connected) return
        serviceConnected = connected
        Log.i(TAG, if (connected) "AccessibilityService CONNECTED" else "AccessibilityService DISCONNECTED")
        notifyListeners()
    }

    fun setGuidanceVisible(visible: Boolean) {
        if (guidanceVisible == visible) return
        guidanceVisible = visible
        notifyListeners()
    }

    fun setMessageCardVisible(visible: Boolean) {
        if (messageCardVisible == visible) return
        messageCardVisible = visible
        notifyListeners()
    }

    fun notifyPhonePermissionGranted() {
        Log.i(TAG, "READ_PHONE_STATE permission granted")
        commandHandler?.onPhonePermissionGranted()
        notifyListeners()
    }

    fun requestPreviewGuidance() {
        Log.i(TAG, "Guidance preview requested")
        commandHandler?.onPreviewGuidance()
    }

    fun requestPreviewMessageCard() {
        Log.i(TAG, "Message card preview requested")
        commandHandler?.onPreviewMessageCard()
    }

    private fun notifyListeners() {
        mainHandler.post {
            for (listener in listeners) {
                listener.onStatusChanged()
            }
        }
    }
}
