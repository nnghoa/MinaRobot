package com.mtc.minalilybridge

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Log

/**
 * Màn hình chính (Home Launcher) nhẹ trong suốt cho Robot Lily VIP:
 * Mỗi khi bật nguồn máy hoặc bấm về Home, tự động khởi chạy dịch vụ MCP 18 Gia sư / Kho Nhạc / Nguồn
 * và mở thẳng giao diện gương mặt trò chuyện của Lily (không dừng lại ở Menu hay màn hình xe hơi).
 * Nút cứng trước ngực (scanCode=182) được MinaPowerAccessibilityService bắt toàn hệ thống
 * để đổi qua lại tức thì giữa Gương mặt Lily ⇄ Menu ứng dụng (ATV Launcher).
 */
class LilyHomeActivity : Activity() {

    companion object {
        private const val TAG = "LilyHome"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        routeToLilyChat()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        routeToLilyChat()
    }

    private fun routeToLilyChat() {
        // 1. Đảm bảo dịch vụ nền MCP luôn hoạt động và tạm nhường Mic 6s để Lily khởi động lần đầu không bị lỗi AudioRecord -38
        try {
            val svc = Intent(this, MinaBridgeService::class.java).apply {
                action = MinaBridgeService.ACTION_YIELD_30S
                putExtra("yield_ms", 6000L)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(svc)
            } else {
                startService(svc)
            }
        } catch (e: Throwable) {
            Log.w(TAG, "Start MinaBridgeService warning: ${e.message}")
        }

        // 2. Mở thẳng giao diện trò chuyện của Lily VIP
        try {
            val launch = packageManager.getLaunchIntentForPackage(MinaBridgeService.LILY_PKG)
            if (launch != null) {
                launch.addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                )
                startActivity(launch)
                MinaPowerAccessibilityService.markForeground(MinaBridgeService.LILY_PKG)
                Log.i(TAG, "Home routed straight to Lily chat UI")
            } else {
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to launch Lily from Home: ${e.message}")
        }

        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
