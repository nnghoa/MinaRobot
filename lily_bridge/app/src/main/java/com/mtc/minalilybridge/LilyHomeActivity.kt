package com.mtc.minalilybridge

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Màn hình chính (Home Launcher) & Màn hình Ngủ Thỏ Khờ (Sleep Face) cho Robot Lily VIP:
 * 1. `sleep_mode=true`: Hiển thị gương mặt Thỏ Khờ đang ngủ (︶ ︶ z z z + đồng hồ), đưa `com.sensornotes.xiaozhi`
 *    về nền và gọi `killBackgroundProcesses` giải phóng 100% AudioRecord + AudioTrack rò rỉ (diệt tận gốc cả lỗi -38
 *    lẫn lỗi -12 ENOMEM, đồng thời nhả Mic 100% cho "Hi Thỏ Khờ / Thỏ Khờ ơi" lắng nghe 24/7 không còn vòng lặp 2 phút!).
 *    Chạm bất kỳ đâu trên màn hình hoặc nói "Hi Thỏ Khờ" sẽ đánh thức Lily VIP mới tinh tức thì.
 * 2. `recycle_lily=true`: Làm mới tiến trình Lily VIP (~0.9s) rồi mở lại ngay.
 * 3. Mặc định (bấm Home / bật máy): Khởi chạy dịch vụ MCP và mở thẳng giao diện Lily VIP.
 */
class LilyHomeActivity : Activity() {

    companion object {
        private const val TAG = "LilyHome"
        const val EXTRA_RECYCLE_LILY = "recycle_lily"
        const val EXTRA_RECYCLE_REASON = "recycle_reason"
        const val EXTRA_SLEEP_MODE = "sleep_mode"
        const val EXTRA_SLEEP_REASON = "sleep_reason"

        @Volatile
        var isSleepFaceActive: Boolean = false
            private set
    }

    private val handler = Handler(Looper.getMainLooper())
    private var inSleepMode = false
    private var learningVoice = false
    private var isDimmed = false
    private var tvClock: TextView? = null
    private var tvZzz: TextView? = null
    private var tvHint: TextView? = null
    private var tvEyes: TextView? = null
    private var btnLearnVoice: TextView? = null
    private var zzzFrame = 0

    private val sleepTickRunnable = object : Runnable {
        override fun run() {
            if (!inSleepMode || isFinishing) return
            val nowStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
            tvClock?.text = nowStr
            val zFrames = arrayOf("z", "z  z", "z  z  z", "   z  z  Z")
            tvZzz?.text = zFrames[zzzFrame % zFrames.size]
            zzzFrame++
            // Khi đã hạ sáng tiết kiệm pin, giãn nhịp vẽ lại xuống 10 giây để giảm wake GPU/SurfaceFlinger
            handler.postDelayed(this, if (isDimmed) 10_000L else 1_500L)
        }
    }

    private fun applySleepWindowBrightness(dim: Boolean) {
        isDimmed = dim
        MinaBridgeService.isSleepFaceDimmed = dim
        try {
            val lp = window.attributes
            lp.screenBrightness = if (dim) 0.04f else android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            window.attributes = lp
            if (dim) {
                tvEyes?.alpha = 0.45f
                tvClock?.alpha = 0.45f
                tvZzz?.alpha = 0.40f
                tvHint?.alpha = 0.30f
                btnLearnVoice?.alpha = 0.35f
            } else {
                tvEyes?.alpha = 1.0f
                tvClock?.alpha = 1.0f
                tvZzz?.alpha = 1.0f
                tvHint?.alpha = 1.0f
                btnLearnVoice?.alpha = 1.0f
            }
            Log.i(TAG, "SleepFace brightness -> ${if (dim) "DIMMED (4%)" else "SYSTEM NORMAL"}")
        } catch (e: Throwable) {
            Log.w(TAG, "applySleepWindowBrightness warning: ${e.message}")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onDestroy() {
        inSleepMode = false
        isSleepFaceActive = false
        isDimmed = false
        MinaBridgeService.isSleepFaceDimmed = false
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun handleIntent(inIntent: Intent?) {
        handler.removeCallbacksAndMessages(null)
        val sleepMode = inIntent?.getBooleanExtra(EXTRA_SLEEP_MODE, false) == true
        val recycle = inIntent?.getBooleanExtra(EXTRA_RECYCLE_LILY, false) == true
        when {
            sleepMode -> {
                val reason = inIntent?.getStringExtra(EXTRA_SLEEP_REASON) ?: "Idle sleep"
                enterSleepFace(reason)
            }
            recycle -> {
                val reason = inIntent?.getStringExtra(EXTRA_RECYCLE_REASON) ?: "AudioTrack GC"
                recycleLilyAndRelaunch(reason)
            }
            else -> {
                routeToLilyChat()
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun enterSleepFace(reason: String) {
        inSleepMode = true
        isSleepFaceActive = true
        MinaPowerAccessibilityService.markForeground(packageName)
        Log.i(TAG, "Entering Thỏ Khờ Sleep Face ($reason) -> freeing Lily AudioRecord/AudioTracks for 24/7 KWS")

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.BLACK)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setPadding(16, 10, 16, 10)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                if (learningVoice) return@setOnClickListener
                Log.i(TAG, "User tapped Thỏ Khờ Sleep Face -> waking Lily VIP now")
                wakeLilyFromSleepFace()
            }
        }

        val zzzView = TextView(this).apply {
            text = "z  z  z"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#FBBF24"))
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(0, 0, 18, 0)
            }
        }
        tvZzz = zzzView
        root.addView(zzzView)

        val eyesView = TextView(this).apply {
            text = "︶      ︶"
            textSize = 36f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#38BDF8"))
            gravity = Gravity.CENTER
            setPadding(0, 2, 0, 4)
        }
        tvEyes = eyesView
        root.addView(eyesView)

        val clockView = TextView(this).apply {
            text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
        }
        tvClock = clockView
        root.addView(clockView)

        val hintView = TextView(this).apply {
            text = "🐰 Thỏ Khờ của chị Mina • Nói \"Hi Thỏ Khờ\" hoặc chạm mắt"
            textSize = 9f
            setTextColor(Color.parseColor("#64748B"))
            gravity = Gravity.CENTER
            setPadding(0, 6, 0, 6)
        }
        tvHint = hintView
        root.addView(hintView)

        val bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val learnBtn = TextView(this).apply {
            text = "🎙️ Học giọng gọi"
            textSize = 9.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(10, 4, 10, 4)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 12f
                setColor(Color.parseColor("#0F172A"))
                setStroke(1, Color.parseColor("#0284C7"))
            }
            isClickable = true
            isFocusable = true
            setOnClickListener {
                startVoiceLearningOnSleepFace()
            }
        }
        btnLearnVoice = learnBtn
        bottomBar.addView(learnBtn)
        root.addView(bottomBar)

        setContentView(root)
        applySleepWindowBrightness(dim = false)
        handler.post(sleepTickRunnable)

        // Tiết kiệm pin: nhả lực giữ mô-tơ cổ servo ngay khi vào gương mặt ngủ & tự hạ độ sáng xuống 4% sau 20 giây!
        handler.postDelayed({
            if (inSleepMode && !isFinishing) {
                try {
                    if (!VisbotMotorController.isInitialized) VisbotMotorController.init(applicationContext)
                    VisbotMotorController.releaseServos()
                    Log.i(TAG, "SleepFace: released neck servos to save battery")
                } catch (_: Throwable) {
                }
            }
        }, 1_800L)
        handler.postDelayed({
            if (inSleepMode && !isFinishing && !learningVoice) {
                applySleepWindowBrightness(dim = true)
            }
        }, 20_000L)

        // Dọn sạch tiến trình Lily ở nền (450ms & 1200ms) để giải phóng 100% AudioRecord & AudioTrack rò rỉ
        handler.postDelayed({ killLilyBg("450ms") }, 450L)
        handler.postDelayed({
            killLilyBg("1200ms")
            // Đánh thức MinaBridgeService chiếm lại Mic ngay cho "Hi Thỏ Khờ / Thỏ Khờ ơi"
            try {
                val svc = Intent(this, MinaBridgeService::class.java)
                    .setAction(MinaBridgeService.ACTION_START_LISTENING)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(svc)
                } else {
                    startService(svc)
                }
            } catch (_: Throwable) {
            }
        }, 1200L)
    }

    @SuppressLint("MissingPermission")
    private fun killLilyBg(label: String) {
        if (!inSleepMode || isFinishing) return
        try {
            val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            am.killBackgroundProcesses(MinaBridgeService.LILY_PKG)
            Log.i(TAG, "SleepFace($label): killBackgroundProcesses(${MinaBridgeService.LILY_PKG}) executed")
        } catch (e: Throwable) {
            Log.w(TAG, "SleepFace($label) kill warning: ${e.message}")
        }
    }

    private fun startVoiceLearningOnSleepFace() {
        if (learningVoice || !inSleepMode) return
        learningVoice = true
        MinaBridgeService.markUserActivity("Học giọng trên màn hình ngủ")
        applySleepWindowBrightness(dim = false)
        tvEyes?.text = "◉      ◉"
        tvEyes?.setTextColor(Color.parseColor("#22C55E"))
        tvHint?.text = "🎙️ Sau tiếng bíp hãy nói rõ: \"Hi Thỏ Khờ\" (3 giây)..."
        tvHint?.setTextColor(Color.parseColor("#FDE047"))
        btnLearnVoice?.text = "⏳ Đang nghe giọng..."
        Thread({
            val res = MinaBridgeService.learnWakeVoiceSync(
                context = applicationContext,
                label = "Hi_Thỏ_Khờ",
                durationMs = 3200,
                playBeep = true,
                saveToKeywords = true
            )
            handler.post {
                if (isFinishing || !inSleepMode) return@post
                if (res.learned) {
                    tvEyes?.text = "^      ^"
                    tvEyes?.setTextColor(Color.parseColor("#4ADE80"))
                    tvHint?.text = "✅ Đã học giọng! (${res.tokens}) — Thử gọi \"Hi Thỏ Khờ\" nhé!"
                    tvHint?.setTextColor(Color.parseColor("#4ADE80"))
                } else {
                    tvEyes?.text = "︶      ︶"
                    tvEyes?.setTextColor(Color.parseColor("#F59E0B"))
                    tvHint?.text = "⚠️ ${res.message}"
                    tvHint?.setTextColor(Color.parseColor("#FBBF24"))
                }
                btnLearnVoice?.text = "🎙️ Học giọng gọi"
                handler.postDelayed({
                    learningVoice = false
                    if (!isFinishing && inSleepMode) {
                        tvEyes?.text = "︶      ︶"
                        tvEyes?.setTextColor(Color.parseColor("#38BDF8"))
                        tvHint?.text = "🐰 Thỏ Khờ của chị Mina • Nói \"Hi Thỏ Khờ\" hoặc chạm mắt"
                        tvHint?.setTextColor(Color.parseColor("#64748B"))
                    }
                }, 4000L)
            }
        }, "SleepFaceLearnWake").start()
    }

    private fun wakeLilyFromSleepFace() {
        inSleepMode = false
        isSleepFaceActive = false
        MinaBridgeService.isSleepFaceDimmed = false
        MinaBridgeService.markUserActivity("Chạm gương mặt ngủ Thỏ Khờ")
        applySleepWindowBrightness(dim = false)
        handler.removeCallbacksAndMessages(null)
        try {
            val svc = Intent(this, MinaBridgeService::class.java)
                .setAction(MinaBridgeService.ACTION_WAKE_LILY_NOW)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(svc)
            } else {
                startService(svc)
            }
        } catch (e: Throwable) {
            Log.w(TAG, "wakeLilyFromSleepFace fallback: ${e.message}")
            routeToLilyChat()
        }
    }

    @SuppressLint("MissingPermission")
    private fun recycleLilyAndRelaunch(reason: String) {
        inSleepMode = false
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
            }, 450L)
        }, 450L)
    }

    private fun routeToLilyChat(yieldMs: Long = 6000L) {
        inSleepMode = false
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
