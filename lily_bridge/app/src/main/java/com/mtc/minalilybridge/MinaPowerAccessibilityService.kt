package com.mtc.minalilybridge

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import java.lang.ref.WeakReference

/**
 * Dịch vụ Trợ năng chuẩn Android SDK cho Robot Lily Visbot:
 * 1. Bắt phím cứng trước ngực Visbot (mtk-irqkey scanCode=182 / mtk-pmic-keys scanCode=582)
 *    để nhấn 1 lần chuyển Gương mặt Lily -> Menu (ATV Launcher), nhấn lần nữa quay lại Gương mặt Lily!
 *    (Nếu đang tắt màn hình / Tiết kiệm pin thì nhấn nút ngực sẽ đánh thức ngay).
 * 2. Gọi performGlobalAction(GLOBAL_ACTION_POWER_DIALOG) mở hộp thoại Tắt nguồn / Khởi động lại gốc Android.
 */
class MinaPowerAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "LilyPowerAcc"
        const val ATV_LAUNCHER_PKG = "ca.dstudio.atvlauncher.pro"
        const val ATV_LAUNCHER_ACT = "ca.dstudio.atvlauncher.screens.launcher.LauncherActivity"

        @Volatile
        private var instanceRef: WeakReference<MinaPowerAccessibilityService>? = null

        @Volatile
        var currentForegroundPkg: String = MinaBridgeService.LILY_PKG
            private set

        @Volatile
        private var lastChestPressMs: Long = 0L

        fun isConnected(): Boolean = instanceRef?.get() != null

        fun markForeground(pkg: String) {
            if (pkg.isNotBlank()) currentForegroundPkg = pkg
        }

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

        /**
         * Nếu Lily đang ở màn hình Chat Hub ở trạng thái "Chưa kết nối" (nơi intent launch.action
         * không tự kích nối), tự nhấn nút "Kết nối" giúp từ khóa "Hi Lily" hoạt động từ mọi màn hình.
         */
        fun clickLilyConnectIfVisible(): Boolean {
            val svc = instanceRef?.get() ?: return false
            return try {
                val root = svc.rootInActiveWindow ?: return false
                if (root.packageName?.toString() != MinaBridgeService.LILY_PKG) return false
                val nodes = root.findAccessibilityNodeInfosByText("Kết nối") ?: emptyList()
                for (n in nodes) {
                    val txt = n.text?.toString()?.trim() ?: ""
                    if (txt != "Kết nối") continue
                    var cur: android.view.accessibility.AccessibilityNodeInfo? = n
                    while (cur != null) {
                        if (cur.isClickable) {
                            val ok = cur.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)
                            Log.i(TAG, "Clicked Lily 'Kết nối' button via Accessibility -> $ok")
                            return ok
                        }
                        cur = cur.parent
                    }
                }
                false
            } catch (e: Throwable) {
                Log.w(TAG, "clickLilyConnectIfVisible warning: ${e.message}")
                false
            }
        }

        fun toggleLilyAndMenu(context: android.content.Context) {
            // Nếu đang tắt màn hình / ngủ tiết kiệm pin -> đánh thức trước
            if (MinaBridgeService.isBlackoutVisible) {
                val wakeSvc = Intent(context, MinaBridgeService::class.java)
                    .setAction(MinaBridgeService.ACTION_WAKE_FROM_BLACKOUT)
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        context.startForegroundService(wakeSvc)
                    } else {
                        context.startService(wakeSvc)
                    }
                } catch (_: Throwable) {
                }
                return
            }

            val inLily = (currentForegroundPkg == MinaBridgeService.LILY_PKG)
            if (inLily) {
                // Đang ở gương mặt Lily -> chuyển sang Menu (ATV Launcher)
                val openedMenu = try {
                    val menuIntent = Intent(Intent.ACTION_MAIN).apply {
                        component = ComponentName(ATV_LAUNCHER_PKG, ATV_LAUNCHER_ACT)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                    }
                    context.startActivity(menuIntent)
                    currentForegroundPkg = ATV_LAUNCHER_PKG
                    Log.i(TAG, "Chest button toggle: Lily -> Menu (ATV Launcher)")
                    true
                } catch (e: Throwable) {
                    Log.w(TAG, "Open ATV Launcher failed (${e.message}), falling back to MainActivity")
                    false
                }
                if (!openedMenu) {
                    try {
                        context.startActivity(
                            Intent(context, MainActivity::class.java)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                        )
                        currentForegroundPkg = context.packageName
                    } catch (_: Throwable) {
                    }
                }
            } else {
                // Đang ở Menu (hoặc app khác) -> chuyển thẳng về Gương mặt trò chuyện Lily
                try {
                    val lilyIntent = context.packageManager.getLaunchIntentForPackage(MinaBridgeService.LILY_PKG)
                    if (lilyIntent != null) {
                        lilyIntent.addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                        )
                        context.startActivity(lilyIntent)
                        currentForegroundPkg = MinaBridgeService.LILY_PKG
                        Log.i(TAG, "Chest button toggle: Menu/Other -> Lily chat face")
                    }
                } catch (e: Throwable) {
                    Log.e(TAG, "Failed to switch back to Lily: ${e.message}")
                }
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
        Log.i(TAG, "MinaPowerAccessibilityService connected (KeyFilter + PowerDialog active)")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg.isBlank() || pkg == "com.android.systemui" || pkg == "android") return
        val cls = event.className?.toString() ?: ""
        // Bỏ qua các lớp phủ nổi (FrameLayout / TextView / LinearLayout) của chính cầu nối
        if (pkg == packageName &&
            (cls.contains("FrameLayout") || cls.contains("LinearLayout") || cls.contains("TextView") || cls.contains("View"))
        ) {
            return
        }
        if (currentForegroundPkg != pkg) {
            currentForegroundPkg = pkg
            Log.d(TAG, "Foreground package -> $pkg ($cls)")
        }
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val sc = event.scanCode
        val isChestButton = (sc == 182 || sc == 582)
        if (!isChestButton) {
            return super.onKeyEvent(event)
        }
        if (event.action == KeyEvent.ACTION_DOWN) {
            return true
        }
        if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) {
            val now = System.currentTimeMillis()
            if (now - lastChestPressMs >= 350L) {
                lastChestPressMs = now
                Log.i(TAG, "Physical chest button pressed (scanCode=$sc, fg=$currentForegroundPkg)")
                toggleLilyAndMenu(applicationContext)
            }
            return true
        }
        return true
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
