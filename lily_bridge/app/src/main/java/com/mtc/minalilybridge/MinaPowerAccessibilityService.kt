package com.mtc.minalilybridge

import android.accessibilityservice.AccessibilityService
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import java.lang.ref.WeakReference

/**
 * Dịch vụ Trợ năng chuẩn Android SDK cho Mina Lily Bridge:
 * Chỉ dùng performGlobalAction(GLOBAL_ACTION_POWER_DIALOG) để bật hộp thoại Tắt nguồn / Khởi động lại gốc của Android.
 */
class MinaPowerAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "LilyPowerAcc"

        @Volatile
        private var instanceRef: WeakReference<MinaPowerAccessibilityService>? = null

        fun isConnected(): Boolean = instanceRef?.get() != null

        fun openSystemPowerDialog(): Boolean {
            val svc = instanceRef?.get() ?: return false
            return try {
                val ok = svc.performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
                Log.i(TAG, "performGlobalAction(GLOBAL_ACTION_POWER_DIALOG) -> $ok")
                ok
            } catch (e: Throwable) {
                Log.w(TAG, "GLOBAL_ACTION_POWER_DIALOG failed: ${e.message}")
                false
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
        Log.i(TAG, "MinaPowerAccessibilityService connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
    }

    override fun onInterrupt() {
    }

    override fun onDestroy() {
        if (instanceRef?.get() === this) {
            instanceRef = null
        }
        super.onDestroy()
    }
}
