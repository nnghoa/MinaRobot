package com.mtc.mina_robot

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import java.lang.ref.WeakReference

/**
 * Dịch vụ Trợ năng (AccessibilityService) tối giản của Mina Visbot:
 * Dùng API chuẩn Android SDK (GLOBAL_ACTION_POWER_DIALOG) để mở hộp thoại Tắt nguồn gốc của hệ điều hành
 * ngay trên màn hình robot khi bấm "Tắt nguồn" hoặc ra lệnh giọng nói.
 */
class MinaPowerAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "MinaPowerAcc"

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

        fun lockScreenIfSupported(): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
            val svc = instanceRef?.get() ?: return false
            return try {
                svc.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
            } catch (_: Throwable) {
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
        // Không theo dõi hay đọc nội dung màn hình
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
