package com.mtc.minalilybridge

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Intent
import android.graphics.Path
import android.os.Build
import android.os.Handler
import android.os.Looper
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

        @Volatile
        private var lastBlankRecoveryMs: Long = 0L

        private val mainHandler = Handler(Looper.getMainLooper())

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
         * Đánh thức & tự phục hồi kết nối Lily VIP 100% khi gọi "Hi Thỏ Khờ / Thỏ Khờ ơi":
         * 1. Nếu đang ở màn hình Chat Hub có nút "Kết nối" (kể cả khi bị "Lỗi kết nối") -> tự bấm "Kết nối".
         * 2. Nếu đang nghe / đang nói thực sự (có 3 chấm "." hoặc "Đang lắng nghe"/"Đang nói"/"Dừng nghe"/"Dừng nói") -> giữ nguyên không cắt lời.
         * 3. Nếu đang ở gương mặt ngủ "z z z" -> chạm nhẹ chính giữa (154, 120) để chuyển sang ". . .".
         * 4. Nếu đang ở gương mặt Mắt Trắng Trống (Lỗi kết nối ẩn sau RoboEyes — KHÔNG có "." và KHÔNG có "z") ->
         *    chạm (154, 120) hiện nút X -> chạm (29, 29) thoát ra Chat Hub -> tự bấm nút "Kết nối"!
         */
        fun wakeLilyIfSleeping(): Boolean {
            val svc = instanceRef?.get() ?: return false
            return try {
                val root = svc.rootInActiveWindow ?: return false
                if (root.packageName?.toString() != MinaBridgeService.LILY_PKG) return false

                // 1. Trường hợp đang ở màn hình Chat Hub chưa kết nối / Lỗi kết nối
                if (clickConnectButton(root)) {
                    return true
                }

                // 2. Nếu thực sự đang kết nối / đang nghe / đang nói -> tuyệt đối không chạm tránh ngắt phiên!
                if (isLilyActivelyConnected(root)) {
                    return false
                }

                // 3. Phát hiện trạng thái ngủ "z z z" trên gương mặt Lily -> chạm nhẹ giữa màn hình (154, 120)
                val zNodes = root.findAccessibilityNodeInfosByText("z") ?: emptyList()
                val sleepingZzz = zNodes.any { it.text?.toString()?.trim()?.equals("z", ignoreCase = true) == true }
                if (sleepingZzz) {
                    if (dispatchTap(svc, 154f, 120f)) {
                        Log.i(TAG, "Lily face in Zzz sleep -> dispatched center wake tap (154,120)")
                        return true
                    }
                    val clicked = clickFirstFullScreenNode(root)
                    Log.i(TAG, "Lily face in Zzz sleep -> fallback ACTION_CLICK -> $clicked")
                    return clicked
                }

                // 4. Phát hiện Gương mặt Mắt Trắng Trống (RoboEyes đang ẩn "Lỗi kết nối": không có ".", không có "z")
                if (isRoboEyesFace(root)) {
                    val now = System.currentTimeMillis()
                    if (now - lastBlankRecoveryMs < 1400L) {
                        return false
                    }
                    lastBlankRecoveryMs = now
                    val closeVisible = hasContentDesc(root, "Đóng")
                    if (closeVisible) {
                        Log.i(TAG, "Lily blank RoboEyes (Lỗi kết nối) with X visible -> tapping close (29,29) then Kết nối")
                        dispatchTap(svc, 29f, 29f)
                        mainHandler.postDelayed({ clickConnectIfOnChatHub() }, 550L)
                        mainHandler.postDelayed({ clickConnectIfOnChatHub() }, 1200L)
                        return true
                    }
                    Log.i(TAG, "Lily blank RoboEyes (Lỗi kết nối) -> tapping (154,120) then recovering via Chat Hub")
                    dispatchTap(svc, 154f, 120f)
                    mainHandler.postDelayed({
                        val s2 = instanceRef?.get() ?: return@postDelayed
                        val r2 = try { s2.rootInActiveWindow } catch (_: Throwable) { null } ?: return@postDelayed
                        if (r2.packageName?.toString() != MinaBridgeService.LILY_PKG) return@postDelayed
                        if (isLilyActivelyConnected(r2)) {
                            Log.i(TAG, "Center tap woke Lily into active state -> done")
                            return@postDelayed
                        }
                        if (clickConnectButton(r2)) return@postDelayed
                        if (hasContentDesc(r2, "Đóng") || isRoboEyesFace(r2)) {
                            Log.i(TAG, "Still disconnected behind RoboEyes -> tapping X (29,29) to exit to Chat Hub")
                            dispatchTap(s2, 29f, 29f)
                            mainHandler.postDelayed({ clickConnectIfOnChatHub() }, 550L)
                            mainHandler.postDelayed({ clickConnectIfOnChatHub() }, 1200L)
                        }
                    }, 450L)
                    return true
                }
                false
            } catch (e: Throwable) {
                Log.w(TAG, "wakeLilyIfSleeping warning: ${e.message}")
                false
            }
        }

        private fun clickConnectIfOnChatHub(): Boolean {
            val svc = instanceRef?.get() ?: return false
            return try {
                val root = svc.rootInActiveWindow ?: return false
                if (root.packageName?.toString() != MinaBridgeService.LILY_PKG) return false
                if (isLilyActivelyConnected(root)) return false
                clickConnectButton(root)
            } catch (_: Throwable) {
                false
            }
        }

        private fun clickConnectButton(root: AccessibilityNodeInfo): Boolean {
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
            return false
        }

        private fun isLilyActivelyConnected(root: AccessibilityNodeInfo): Boolean {
            if (hasExactTextNode(root, ".")) return true
            return hasAnyTextContaining(
                root,
                listOf("Đang lắng nghe", "Đang nói", "Dừng nghe", "Dừng nói", "Đang kết nối")
            )
        }

        private fun isRoboEyesFace(root: AccessibilityNodeInfo): Boolean {
            if (hasClassName(root, "Fp1")) return true
            val isSubMenu = hasAnyTextContaining(
                root,
                listOf("Cài đặt", "Quản lý MCP", "Chọn trợ lý", "Quản lý kỹ năng", "Cuộc trò chuyện", "Tùy chỉnh")
            )
            if (isSubMenu) return false
            return hasNoTextNodes(root)
        }

        private fun dispatchTap(svc: AccessibilityService, x: Float, y: Float): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
            return try {
                val tapPath = Path().apply { moveTo(x, y) }
                val gesture = GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(tapPath, 0L, 55L))
                    .build()
                svc.dispatchGesture(gesture, null, null)
            } catch (e: Throwable) {
                Log.w(TAG, "dispatchTap($x,$y) failed: ${e.message}")
                false
            }
        }

        private fun hasClassName(node: AccessibilityNodeInfo?, target: String): Boolean {
            if (node == null) return false
            if (node.className?.toString() == target) return true
            for (i in 0 until node.childCount) {
                if (hasClassName(node.getChild(i), target)) return true
            }
            return false
        }

        private fun hasAnyTextContaining(node: AccessibilityNodeInfo?, needles: List<String>): Boolean {
            if (node == null) return false
            val t = node.text?.toString()
            if (!t.isNullOrEmpty() && needles.any { t.contains(it, ignoreCase = true) }) return true
            for (i in 0 until node.childCount) {
                if (hasAnyTextContaining(node.getChild(i), needles)) return true
            }
            return false
        }

        private fun hasNoTextNodes(node: AccessibilityNodeInfo?): Boolean {
            if (node == null) return true
            if (!node.text.isNullOrBlank()) return false
            for (i in 0 until node.childCount) {
                if (!hasNoTextNodes(node.getChild(i))) return false
            }
            return true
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
