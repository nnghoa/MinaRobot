package com.mtc.minalilybridge

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Màn hình chính (Home Launcher) nhẹ tối giản cho Robot Lily VIP:
 * 1. Mỗi khi bật nguồn máy hoặc bấm về Home, tự động khởi chạy dịch vụ MCP 18 Gia sư / Kho Nhạc / Nguồn
 *    và mở thẳng giao diện gương mặt trò chuyện của Lily.
 * 2. Khi nhận extra `recycle_lily=true`: tạm giữ nền đen ~0.85s để đưa `com.sensornotes.xiaozhi` về nền,
 *    gọi `killBackgroundProcesses` giải phóng sạch toàn bộ AudioTrack / AudioRecord bị rò rỉ trên Lily v3.1.2
 *    (ngăn triệt để lỗi AudioTrack status -12 ENOMEM câm tiếng sau ~14 phiên!), rồi mở lại Lily mới tinh!
 */
class LilyHomeActivity : Activity() {

    companion object {
        private const val TAG = "LilyHome"
        const val EXTRA_RECYCLE_LILY = "recycle_lily"
        const val EXTRA_RECYCLE_REASON = "recycle_reason"
    }

    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(inIntent: Intent?) {
        val recycle = inIntent?.getBooleanExtra(EXTRA_RECYCLE_LILY, false) == true
        if (recycle) {
            val reason = inIntent?.getStringExtra(EXTRA_RECYCLE_REASON) ?: "AudioTrack GC"
            recycleLilyAndRelaunch(reason)
        } else {
            routeToLilyChat()
        }
    }

    @SuppressLint("MissingPermission")
    private fun recycleLilyAndRelaunch(reason: String) {
        Log.w(TAG, "Recycling com.sensornotes.xiaozhi process ($reason) to free leaked AudioTracks/AudioRecords")
        MinaPowerAccessibilityService.extendVipSwitchGrace(8_000L)
        try {
            val svc = Intent(this, MinaBridgeService::class.java).apply {
                action = MinaBridgeService.ACTION_YIELD_30S
                putExtra("yield_ms", 7_500L)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(svc)
            } else {
                startService(svc)
            }
        } catch (_: Throwable) {
        }

        // Chờ 450ms cho Lily VIP hoàn toàn xuống nền (CACHED_APP), rồi killBackgroundProcesses giải phóng sạch 100% AudioTrack!
        handler.postDelayed({
            try {
                val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                am.killBackgroundProcesses(MinaBridgeService.LILY_PKG)
                Log.i(TAG, "killBackgroundProcesses(${MinaBridgeService.LILY_PKG}) executed cleanly")
            } catch (e: Throwable) {
                Log.w(TAG, "killBackgroundProcesses warning: ${e.message}")
            }
            handler.postDelayed({
                routeToLilyChat(yieldMs = 6_500L)
                // Ngắt tự kết nối lạnh của Lily sau ~3.8s để Lily ngủ êm z z z (active_AudioIn=0)
                // và nhả Mic ngay cho "Hi Thỏ Khờ", chặn tuyệt đối vòng lặp tự recycle mỗi 2 phút!
                MinaPowerAccessibilityService.putFreshLilyToSleepAfterRecycle()
            }, 450L)
        }, 450L)
    }

    private fun routeToLilyChat(yieldMs: Long = 6000L) {
        try {
            val svc = Intent(this, MinaBridgeService::class.java).apply {
                action = MinaBridgeService.ACTION_YIELD_30S
                putExtra("yield_ms", yieldMs)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(svc)
            } else {
                startService(svc)
            }
        } catch (e: Throwable) {
            Log.w(TAG, "Start MinaBridgeService warning: ${e.message}")
        }

        try {
            val launch = packageManager.getLaunchIntentForPackage(MinaBridgeService.LILY_PKG)
            if (launch != null) {
                launch.addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP
                )
                startActivity(launch)
                MinaPowerAccessibilityService.markForeground(MinaBridgeService.LILY_PKG)
                Log.i(TAG, "Home routed straight to fresh Lily chat UI")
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
