package com.assistme.companion.assist

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.core.content.ContextCompat
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReactContextBaseJavaModule
import com.facebook.react.bridge.ReactMethod
import com.facebook.react.bridge.WritableMap
import com.facebook.react.modules.core.DeviceEventManagerModule
import com.facebook.react.modules.core.PermissionAwareActivity
import com.facebook.react.modules.core.PermissionListener

/**
 * React Native Native Module exposing Context-Aware Assistance controls and live status.
 */
class AssistMeModule(
    private val reactContext: ReactApplicationContext
) : ReactContextBaseJavaModule(reactContext), AssistantState.StatusListener, PermissionListener {

    companion object {
        const val NAME = "AssistMeModule"
        private const val EVENT_STATUS_CHANGED = "AssistMeStatusChanged"
        private const val REQ_CODE_PHONE_STATE = 4101
    }

    private var pendingPermissionPromise: Promise? = null

    init {
        AssistantState.addListener(this)
    }

    override fun getName(): String = NAME

    override fun invalidate() {
        AssistantState.removeListener(this)
        super.invalidate()
    }

    @ReactMethod
    fun addListener(eventName: String) {
        // Required by React Native NativeEventEmitter
    }

    @ReactMethod
    fun removeListeners(count: Int) {
        // Required by React Native NativeEventEmitter
    }

    @ReactMethod
    fun getStatus(promise: Promise) {
        promise.resolve(buildStatusMap())
    }

    @ReactMethod
    fun startAssistant(promise: Promise) {
        AssistantState.setAssistantEnabled(true)
        promise.resolve(buildStatusMap())
    }

    @ReactMethod
    fun stopAssistant(promise: Promise) {
        AssistantState.setAssistantEnabled(false)
        promise.resolve(buildStatusMap())
    }

    @ReactMethod
    fun requestPhonePermission(promise: Promise) {
        if (isPhonePermissionGranted()) {
            AssistantState.notifyPhonePermissionGranted()
            promise.resolve(true)
            return
        }

        val activity = reactContext.currentActivity as? PermissionAwareActivity
        if (activity == null) {
            promise.resolve(false)
            return
        }

        pendingPermissionPromise = promise
        activity.requestPermissions(
            arrayOf(Manifest.permission.READ_PHONE_STATE),
            REQ_CODE_PHONE_STATE,
            this
        )
    }

    @ReactMethod
    fun openAccessibilitySettings(promise: Promise) {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        reactContext.startActivity(intent)
        promise.resolve(null)
    }

    @ReactMethod
    fun previewGuidance(promise: Promise) {
        AssistantState.requestPreviewGuidance()
        promise.resolve(null)
    }

    @ReactMethod
    fun previewMessageCard(promise: Promise) {
        AssistantState.requestPreviewMessageCard()
        promise.resolve(null)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray
    ): Boolean {
        if (requestCode != REQ_CODE_PHONE_STATE) return false
        val granted = grantResults.isNotEmpty() &&
            grantResults[0] == PackageManager.PERMISSION_GRANTED
        if (granted) {
            AssistantState.notifyPhonePermissionGranted()
        }
        pendingPermissionPromise?.resolve(granted)
        pendingPermissionPromise = null
        emitStatus()
        return true
    }

    override fun onStatusChanged() {
        emitStatus()
    }

    private fun emitStatus() {
        if (!reactContext.hasActiveReactInstance()) return
        reactContext
            .getJSModule(DeviceEventManagerModule.RCTDeviceEventEmitter::class.java)
            .emit(EVENT_STATUS_CHANGED, buildStatusMap())
    }

    private fun buildStatusMap(): WritableMap {
        return Arguments.createMap().apply {
            putBoolean("assistantEnabled", AssistantState.assistantEnabled)
            putBoolean("phonePermissionGranted", isPhonePermissionGranted())
            putBoolean("accessibilityEnabled", isAccessibilityEnabled())
            putBoolean("guidanceVisible", AssistantState.guidanceVisible)
            putBoolean("messageCardVisible", AssistantState.messageCardVisible)
        }
    }

    private fun isPhonePermissionGranted(): Boolean {
        return ContextCompat.checkSelfPermission(
            reactContext,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun isAccessibilityEnabled(): Boolean {
        if (AssistantState.serviceConnected) return true
        val am = reactContext.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
            ?: return false
        val enabled = am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
        val expectedId = "${reactContext.packageName}/${AssistAccessibilityService::class.java.name}"
        return enabled.any { info ->
            info.id == expectedId ||
                info.resolveInfo?.serviceInfo?.name == AssistAccessibilityService::class.java.name
        }
    }
}
