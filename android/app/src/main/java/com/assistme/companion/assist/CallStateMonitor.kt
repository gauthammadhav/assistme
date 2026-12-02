package com.assistme.companion.assist

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * Monitors incoming call state (IDLE, RINGING, OFFHOOK) using TelephonyCallback on API 31+
 * with a PhoneStateListener fallback for older Android versions.
 */
class CallStateMonitor(
    private val context: Context,
    private val onCallStateChanged: (CallState) -> Unit
) {
    enum class CallState {
        IDLE,
        RINGING,
        OFFHOOK
    }

    companion object {
        private const val TAG = "AssistMeEngine"
    }

    private val telephonyManager =
        context.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager

    private var isRegistered = false
    private var telephonyCallback: TelephonyCallback? = null

    @Suppress("DEPRECATION")
    private var legacyListener: PhoneStateListener? = null

    fun hasPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun start() {
        if (isRegistered) return
        if (!hasPermission()) {
            Log.i(TAG, "CallStateMonitor waiting for READ_PHONE_STATE permission")
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val callback = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                override fun onCallStateChanged(state: Int) {
                    dispatchState(state)
                }
            }
            telephonyManager.registerTelephonyCallback(context.mainExecutor, callback)
            telephonyCallback = callback
        } else {
            @Suppress("DEPRECATION")
            val listener = object : PhoneStateListener() {
                @Deprecated("Deprecated in Java")
                override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                    dispatchState(state)
                }
            }
            @Suppress("DEPRECATION")
            telephonyManager.listen(listener, PhoneStateListener.LISTEN_CALL_STATE)
            legacyListener = listener
        }

        isRegistered = true
        Log.i(TAG, "CallStateMonitor started")
    }

    fun stop() {
        if (!isRegistered) return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            telephonyCallback?.let { telephonyManager.unregisterTelephonyCallback(it) }
            telephonyCallback = null
        } else {
            @Suppress("DEPRECATION")
            legacyListener?.let { telephonyManager.listen(it, PhoneStateListener.LISTEN_NONE) }
            legacyListener = null
        }

        isRegistered = false
        Log.i(TAG, "CallStateMonitor stopped")
    }

    private fun dispatchState(rawState: Int) {
        val mapped = when (rawState) {
            TelephonyManager.CALL_STATE_RINGING -> CallState.RINGING
            TelephonyManager.CALL_STATE_OFFHOOK -> CallState.OFFHOOK
            else -> CallState.IDLE
        }
        onCallStateChanged(mapped)
    }
}
