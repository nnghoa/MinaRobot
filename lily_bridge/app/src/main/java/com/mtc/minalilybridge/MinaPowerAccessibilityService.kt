package com.mtc.minalilybridge

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Intent
import android.graphics.Path
import android.os.Build
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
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
         * Đánh thức Lily VIP chắc chắn 100% khi gọi "Hi Thỏ Khờ / Thỏ Khờ ơi":
         * 1. Nếu đang ở màn hình Chat Hub có nút "Kết nối" -> tự bấm "Kết nối".
         * 2. Nếu đang ở màn hình Gương mặt ngủ "z z z" (nơi intent launch.action bị bỏ qua ở SINGLE_TOP) ->
         *    tự chạm nhẹ chính giữa gương mặt (154, 120) để chuyển từ "z z z" sang ". . ." nghe ngay lập tức!
         */
        fun wakeLilyIfSleeping(): Boolean {
            val svc = instanceRef?.get() ?: return false
            return try {
                val root = svc.rootInActiveWindow ?: return false
                if (root.packageName?.toString() != MinaBridgeService.LILY_PKG) return false

                // 1. Trường hợp đang ở màn hình Chat Hub chưa kết nối
                val connectNodes = root.findAccessibilityNodeInfosByText("Kết nối") ?: emptyList()
                for (n in connectNodes) {
                    val txt = n.text?.toString()?.trim() ?: ""
                    if (txt != "Kết nối") continue
                    var cur: AccessibilityNodeInfo? = n
                    while (cur != null) {
                        if (cur.isClickable) {
                            val ok = cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                            Log.i(TAG, "Clicked Lily 'Kết nối' button via Accessibility -> $ok")
                            return ok
                        }
                        cur = cur.parent
                    }
                }

                // 2. Nếu đã có nút "Đóng" hoặc dấu "." (đang nghe / đang nói) -> tuyệt đối không chạm tránh ngắt phiên!
                val activeDot = hasExactTextNode(root, ".")
                val closeBtn = (root.findAccessibilityNodeInfosByText("Đóng")?.isNotEmpty() == true) ||
                    hasContentDesc(root, "Đóng")
                if (activeDot || closeBtn) {
                    return false
                }

                // 3. Phát hiện trạng thái ngủ "z z z" trên gương mặt Lily -> chạm nhẹ giữa màn hình (154, 120)
                val zNodes = root.findAccessibilityNodeInfosByText("z") ?: emptyList()
                val sleepingZzz = zNodes.count { it.text?.toString()?.trim()?.equals("z", ignoreCase = true) == true } >= 2
                if (sleepingZzz || zNodes.isNotEmpty()) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        val tapPath = Path().apply { moveTo(154f, 120f) }
                        val gesture = GestureDescription.Builder()
                            .addStroke(GestureDescription.StrokeDescription(tapPath, 0L, 55L))
                            .build()
                        val dispatched = svc.dispatchGesture(gesture, null, null)
                        Log.i(TAG, "Lily face in Zzz sleep -> dispatched center wake tap (154,120) -> $dispatched")
                        if (dispatched) return true
                    }
                    val clicked = clickFirstFullScreenNode(root)
                    Log.i(TAG, "Lily face in Zzz sleep -> fallback ACTION_CLICK -> $clicked")
                    return clicked
                }
                false
            } catch (e: Throwable) {
                Log.w(TAG, "wakeLilyIfSleeping warning: ${e.message}")
                false
            }
        }

        private fun hasExactTextNode(node: AccessibilityNodeInfo?, target: String): Boolean {
            if (node == null) return false
            if (node.text?.toString()?.trim() == target) return true
            for (i in 0 until node.childCount) {
                if (hasExactTextNode(node.getChild(i), target)) return true
            }
            return false
        }

        private fun hasContentDesc(node: AccessibilityNodeInfo?, target: String): Boolean {
            if (node == null) return false
            if (node.contentDescription?.toString()?.trim()?.equals(target, ignoreCase = true) == true) return true
            for (i in 0 until node.childCount) {
                if (hasContentDesc(node.getChild(i), target)) return true
            }
            return false
        }

        private fun clickFirstFullScreenNode(node: AccessibilityNodeInfo?): Boolean {
            if (node == null) return false
            if (node.isClickable) {
                if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            }
            for (i in 0 until node.childCount) {
                if (clickFirstFullScreenNode(node.getChild(i))) return true
            }
            return false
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
