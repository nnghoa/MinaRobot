package com.mtc.minalilybridge

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * Bảng chọn 18 Gia sư AI & Điều khiển Robot Visbot (308x240)
 * Tích hợp hoàn toàn với tài khoản Lily VIP qua MCP nội bộ (127.0.0.1:8765).
 * Mặc định nhường 100% Mic cho từ khóa đánh thức mặc định của Lily.
 */
class MainActivity : Activity() {

    companion object {
        @Volatile
        var isInForeground: Boolean = false
    }

    private lateinit var tvStateBadge: TextView
    private lateinit var tvActiveTutor: TextView
    private lateinit var tvActiveSubtitle: TextView
    private lateinit var cbEnableKws: CheckBox
    private val brightnessButtons = LinkedHashMap<Int, Button>()
    private val autoShutdownButtons = LinkedHashMap<Int, Button>()
    private var cbOnlyOnBattery: CheckBox? = null
    private val tutorButtons = LinkedHashMap<String, Pair<TutorProfile, Button>>()

    private val uiHandler = Handler(Looper.getMainLooper())
    private val refreshRunnable = object : Runnable {
        override fun run() {
            refreshStatusViews()
            uiHandler.postDelayed(this, 1000L)
        }
    }

    private val uiReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshStatusViews()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildCompactVisbotUi()
        ensureBridgeRunning()
    }

    override fun onResume() {
        super.onResume()
        isInForeground = true
        val filter = IntentFilter(MinaBridgeService.ACTION_UI_UPDATE)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(uiReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(uiReceiver, filter)
        }
        refreshStatusViews()
        uiHandler.post(refreshRunnable)
    }

    override fun onPause() {
        isInForeground = false
        uiHandler.removeCallbacks(refreshRunnable)
        try {
            unregisterReceiver(uiReceiver)
        } catch (_: Throwable) {
        }
        super.onPause()
    }

    private fun ensureBridgeRunning() {
        val prefs = getSharedPreferences(MinaBridgeService.PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getBoolean(MinaBridgeService.KEY_ENABLED, true)) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
                checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
            ) {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 101)
                return
            }
            sendServiceAction(MinaBridgeService.ACTION_START_LISTENING)
        } else {
            sendServiceAction(MinaBridgeService.ACTION_APPLY_ROTATION_LOCK)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 101 && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            sendServiceAction(MinaBridgeService.ACTION_START_LISTENING)
        } else if (requestCode == 101) {
            getSharedPreferences(MinaBridgeService.PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(MinaBridgeService.KEY_ENABLED, false).apply()
            cbEnableKws.isChecked = false
        }
    }

    private fun sendServiceAction(
        action: String,
        move: String? = null,
        head: String? = null,
        durationMs: Long = 1000L,
        musicAction: String? = null,
        category: String? = null,
        yieldMs: Long? = null
    ) {
        val svc = Intent(this, MinaBridgeService::class.java).setAction(action).apply {
            if (move != null) putExtra("move", move)
            if (head != null) putExtra("head", head)
            if (musicAction != null) putExtra("music_action", musicAction)
            if (category != null) putExtra("category", category)
            if (yieldMs != null) putExtra("yield_ms", yieldMs)
            putExtra("durationMs", durationMs)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(svc)
        } else {
            startService(svc)
        }
    }

    private fun openLilyApp() {
        try {
            val launch = packageManager.getLaunchIntentForPackage(MinaBridgeService.LILY_PKG)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(launch)
            } else {
                Toast.makeText(this, "Không tìm thấy app Lily", Toast.LENGTH_SHORT).show()
            }
        } catch (e: Throwable) {
            Toast.makeText(this, "Lỗi mở Lily: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun copyText(label: String, text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(this, "Đã sao chép: $text", Toast.LENGTH_SHORT).show()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt().coerceAtLeast(1)

    private fun roundedBg(fillColor: Int, strokeColor: Int = Color.TRANSPARENT, strokeDp: Int = 1, radiusDp: Int = 7): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(fillColor)
            if (strokeColor != Color.TRANSPARENT) {
                setStroke(dp(strokeDp), strokeColor)
            }
        }
    }

    private fun buildCompactVisbotUi() {
        val prefs = getSharedPreferences(MinaBridgeService.PREFS_NAME, Context.MODE_PRIVATE)
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0F172A"))
            isFillViewport = true
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(7), dp(6), dp(7), dp(10))
        }

        // 1. Huy hiệu trạng thái
        tvStateBadge = TextView(this).apply {
            text = "● ROBOT THỎ KHỜ • CHỦ NHÂN: CHỊ MINA • 18 GIA SƯ ONLINE"
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(5), dp(6), dp(5))
            background = roundedBg(Color.parseColor("#15803D"), radiusDp = 6)
        }
        root.addView(tvStateBadge, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // 2. Thẻ Gia sư đang chọn + Nút mở Lily nhanh
        val activeCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            background = roundedBg(Color.parseColor("#1E293B"), Color.parseColor("#334155"), radiusDp = 7)
        }

        tvActiveTutor = TextView(this).apply {
            text = "Đang chọn: Thỏ Khờ (Robot của chị Mina)"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#38BDF8"))
        }
        activeCard.addView(tvActiveTutor)

        tvActiveSubtitle = TextView(this).apply {
            text = "Chủ nhân: Chị Mina kute dễ thương xinh đẹp • MCP 127.0.0.1:8765"
            textSize = 9.5f
            setTextColor(Color.parseColor("#CBD5E1"))
        }
        activeCard.addView(tvActiveSubtitle)

        val rowQuick = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val btnOpenLily = Button(this).apply {
            text = "MỞ LILY VIP"
            textSize = 9.5f
            typeface = Typeface.DEFAULT_BOLD
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = roundedBg(Color.parseColor("#0D9488"), radiusDp = 6)
            setOnClickListener { openLilyApp() }
        }
        rowQuick.addView(btnOpenLily, LinearLayout.LayoutParams(0, dp(30), 1.05f).apply { rightMargin = dp(4) })

        val btnPowerSave = Button(this).apply {
            text = "Tiết kiệm pin"
            textSize = 9.5f
            typeface = Typeface.DEFAULT_BOLD
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = roundedBg(Color.parseColor("#0284C7"), radiusDp = 6)
            setOnClickListener { sendServiceAction(MinaBridgeService.ACTION_POWER_SAVE) }
        }
        rowQuick.addView(btnPowerSave, LinearLayout.LayoutParams(0, dp(30), 1f).apply { rightMargin = dp(4) })

        val btnPowerOff = Button(this).apply {
            text = "⏻ Tắt nguồn"
            textSize = 9.5f
            typeface = Typeface.DEFAULT_BOLD
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = roundedBg(Color.parseColor("#DC2626"), radiusDp = 6)
            setOnClickListener { sendServiceAction(MinaBridgeService.ACTION_POWER_OFF) }
        }
        rowQuick.addView(btnPowerOff, LinearLayout.LayoutParams(0, dp(30), 1f))

        activeCard.addView(
            rowQuick,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(5)
            }
        )

        val rowVipVoice = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val btnVipMoHon = Button(this).apply {
            text = "🎙️ VIP Mỏ Hỗn"
            textSize = 9.5f
            typeface = Typeface.DEFAULT_BOLD
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = roundedBg(Color.parseColor("#E11D48"), radiusDp = 6)
            setOnClickListener {
                MinaTutorCatalog.setActive(this@MainActivity, "mo_hon")
                MinaPowerAccessibilityService.extendVipSwitchGrace(14_000L)
                sendServiceAction(MinaBridgeService.ACTION_YIELD_30S, yieldMs = 12_000L)
                Toast.makeText(this@MainActivity, "Đang bật giọng VIP Lily mỏ hỗn...", Toast.LENGTH_SHORT).show()
                MinaPowerAccessibilityService.switchLilyVipAssistant("Lily mỏ hỗn")
            }
        }
        rowVipVoice.addView(btnVipMoHon, LinearLayout.LayoutParams(0, dp(28), 1f).apply { rightMargin = dp(4) })

        val btnVipThoKho = Button(this).apply {
            text = "🐰 Về Thỏ Khờ"
            textSize = 9.5f
            typeface = Typeface.DEFAULT_BOLD
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = roundedBg(Color.parseColor("#0284C7"), radiusDp = 6)
            setOnClickListener {
                MinaTutorCatalog.setActive(this@MainActivity, MinaTutorCatalog.DEFAULT_ID)
                MinaPowerAccessibilityService.extendVipSwitchGrace(14_000L)
                sendServiceAction(MinaBridgeService.ACTION_YIELD_30S, yieldMs = 12_000L)
                Toast.makeText(this@MainActivity, "Đang quay về Thỏ Khờ (Cấu hình chính)...", Toast.LENGTH_SHORT).show()
                MinaPowerAccessibilityService.switchLilyVipAssistant("Cấu hình chính")
            }
        }
        rowVipVoice.addView(btnVipThoKho, LinearLayout.LayoutParams(0, dp(28), 1f))

        activeCard.addView(
            rowVipVoice,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
            }
        )
        root.addView(
            activeCard,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(5)
            }
        )

        // 2a. Thẻ Tiết kiệm pin & Độ sáng màn hình (v1.4.0)
        val powerCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            background = roundedBg(Color.parseColor("#1E293B"), Color.parseColor("#0D9488"), radiusDp = 7)
        }
        val tvPowerHeader = TextView(this).apply {
            text = "🔋 Tiết kiệm pin & Độ sáng màn hình (v1.4.0)"
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#5EEAD4"))
        }
        powerCard.addView(tvPowerHeader)

        val rowBri = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val briSpecs = listOf(Pair("🌙 Tối 15%", 15), Pair("🌤 Vừa 45%", 45), Pair("☀ Sáng 85%", 85))
        for ((idx, spec) in briSpecs.withIndex()) {
            val btn = Button(this).apply {
                text = spec.first
                textSize = 9.2f
                isAllCaps = false
                setTextColor(Color.WHITE)
                setPadding(dp(3), dp(2), dp(3), dp(2))
                minHeight = 0
                minimumHeight = 0
                setOnClickListener {
                    val intent = Intent(this@MainActivity, MinaBridgeService::class.java).apply {
                        action = MinaBridgeService.ACTION_SET_BRIGHTNESS
                        putExtra("brightness_percent", spec.second)
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
                    prefs.edit().putInt(MinaBridgeService.KEY_BRIGHTNESS_PERCENT, spec.second).apply()
                    Toast.makeText(this@MainActivity, "Đã chỉnh độ sáng ${spec.second}%", Toast.LENGTH_SHORT).show()
                    refreshStatusViews()
                }
            }
            brightnessButtons[spec.second] = btn
            rowBri.addView(btn, LinearLayout.LayoutParams(0, dp(26), 1f).apply {
                if (idx < briSpecs.size - 1) rightMargin = dp(4)
            })
        }
        powerCard.addView(
            rowBri,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
            }
        )

        val tvAutoOffLabel = TextView(this).apply {
            text = "⏱ Tự tắt máy khi không dùng đến:"
            textSize = 9.5f
            setTextColor(Color.parseColor("#CBD5E1"))
        }
        powerCard.addView(
            tvAutoOffLabel,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(5)
            }
        )

        val rowAutoOff = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val autoSpecs = listOf(Pair("Tắt", 0), Pair("5p", 5), Pair("10p", 10), Pair("15p", 15), Pair("30p", 30))
        for ((idx, spec) in autoSpecs.withIndex()) {
            val btn = Button(this).apply {
                text = spec.first
                textSize = 9.2f
                isAllCaps = false
                setTextColor(Color.WHITE)
                setPadding(dp(2), dp(2), dp(2), dp(2))
                minHeight = 0
                minimumHeight = 0
                setOnClickListener {
                    prefs.edit().putInt(MinaBridgeService.KEY_AUTO_SHUTDOWN_MINUTES, spec.second).apply()
                    sendServiceAction(MinaBridgeService.ACTION_UPDATE_POWER_POLICY)
                    val msg = if (spec.second > 0) "Tự tắt máy sau ${spec.second} phút không dùng" else "Đã tắt hẹn giờ tự tắt máy"
                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                    refreshStatusViews()
                }
            }
            autoShutdownButtons[spec.second] = btn
            rowAutoOff.addView(btn, LinearLayout.LayoutParams(0, dp(25), 1f).apply {
                if (idx < autoSpecs.size - 1) rightMargin = dp(3)
            })
        }
        powerCard.addView(
            rowAutoOff,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(3)
            }
        )

        val cbBat = CheckBox(this).apply {
            text = "Chỉ tự tắt khi đang dùng pin (không tắt lúc cắm sạc)"
            textSize = 9.3f
            setTextColor(Color.parseColor("#E2E8F0"))
            isChecked = prefs.getBoolean(MinaBridgeService.KEY_AUTO_SHUTDOWN_ONLY_BATTERY, true)
            setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean(MinaBridgeService.KEY_AUTO_SHUTDOWN_ONLY_BATTERY, isChecked).apply()
                sendServiceAction(MinaBridgeService.ACTION_UPDATE_POWER_POLICY)
            }
        }
        cbOnlyOnBattery = cbBat
        powerCard.addView(cbBat)

        val tvPowerDesc = TextView(this).apply {
            text = "• Im lặng 25s tự ngủ êm (bỏ câu 'đang bận') • Chặn ảo giác YouTube\n• Mặt ngủ hạ sáng 4% sau 20s + nhả servo + Wi-Fi PSM • Tắt nền 2p • Pin ≤8% tự tắt"
            textSize = 8.6f
            setTextColor(Color.parseColor("#94A3B8"))
        }
        powerCard.addView(tvPowerDesc)

        root.addView(
            powerCard,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(5)
            }
        )

        // 2b. Kho Nhạc Nền 16 thể loại (giữ nguyên khuôn mặt Lily, KHÔNG mở YouTube)
        val tvMusicHeader = TextView(this).apply {
            text = "Kho Nhạc Nền 16 thể loại (2.000+ bài & 19 đài 24/7, KHÔNG mở YouTube):"
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#00F5A0"))
        }
        root.addView(
            tvMusicHeader,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(7)
                bottomMargin = dp(3)
            }
        )

        fun musicBtn(label: String, bgHex: String, onClick: () -> Unit): Button {
            return Button(this).apply {
                text = label
                textSize = 9f
                isAllCaps = false
                maxLines = 1
                setPadding(dp(2), dp(2), dp(2), dp(2))
                setTextColor(Color.WHITE)
                background = roundedBg(Color.parseColor("#1E293B"), Color.parseColor(bgHex), strokeDp = 1, radiusDp = 6)
                setOnClickListener { onClick() }
            }
        }

        val musicRows = listOf(
            listOf("bolero", "nhac_tre", "nhac_remix", "nhac_trinh"),
            listOf("khong_loi", "lofi_chill", "que_huong", "nhac_do"),
            listOf("au_my", "nhac_hoa", "nhac_han", "thieu_nhi"),
            listOf("ru_ngu", "nhac_thien", "co_tich", "radio_vn")
        )
        for (rowIds in musicRows) {
            val mRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for ((i, cid) in rowIds.withIndex()) {
                val cat = MinaMusicLibrary.categoryById(cid) ?: continue
                mRow.addView(
                    musicBtn(cat.shortName, cat.colorHex) {
                        sendServiceAction(MinaBridgeService.ACTION_MUSIC_CMD, musicAction = "play_cat", category = cat.id)
                    },
                    LinearLayout.LayoutParams(0, dp(27), 1f).apply { if (i < rowIds.size - 1) rightMargin = dp(3) }
                )
            }
            root.addView(
                mRow,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(3)
                }
            )
        }

        val musicCtrlRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val ctrlItems = listOf(
            Triple("⏮ Trước", "#0369A1") { sendServiceAction(MinaBridgeService.ACTION_MUSIC_CMD, musicAction = "previous") },
            Triple("⏯ Tạm dừng", "#D97706") { sendServiceAction(MinaBridgeService.ACTION_MUSIC_CMD, musicAction = "pause") },
            Triple("⏭ Bài tiếp", "#0EA5E9") { sendServiceAction(MinaBridgeService.ACTION_MUSIC_CMD, musicAction = "next") },
            Triple("⏹ Tắt nhạc", "#EF4444") { sendServiceAction(MinaBridgeService.ACTION_MUSIC_CMD, musicAction = "stop") }
        )
        for ((i, itm) in ctrlItems.withIndex()) {
            musicCtrlRow.addView(
                musicBtn(itm.first, itm.second, itm.third),
                LinearLayout.LayoutParams(0, dp(27), 1f).apply { if (i < ctrlItems.size - 1) rightMargin = dp(3) }
            )
        }
        root.addView(musicCtrlRow)

        // 3. Lưới chọn nhanh 18 Gia sư & Chuyên gia (3 cột x 6 hàng)
        val tvTutorHeader = TextView(this).apply {
            text = "Chọn nhanh 18 Gia sư AI (chạy qua Lily VIP):"
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#F8FAFC"))
        }
        root.addView(
            tvTutorHeader,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(7)
                bottomMargin = dp(3)
            }
        )

        tutorButtons.clear()
        val tutors = MinaTutorCatalog.all
        val cols = 3
        var idx = 0
        while (idx < tutors.size) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (c in 0 until cols) {
                if (idx < tutors.size) {
                    val t = tutors[idx]
                    val btn = Button(this).apply {
                        text = t.shortName
                        textSize = 9.5f
                        isAllCaps = false
                        maxLines = 1
                        setPadding(dp(2), dp(2), dp(2), dp(2))
                        setTextColor(Color.WHITE)
                        setOnClickListener {
                            MinaTutorCatalog.setActive(this@MainActivity, t.id)
                            sendServiceAction(MinaBridgeService.ACTION_APPLY_ROTATION_LOCK)
                            refreshStatusViews()
                            Toast.makeText(this@MainActivity, "Đã chọn: ${t.name}", Toast.LENGTH_SHORT).show()
                            if (prefs.getBoolean(MinaBridgeService.KEY_AUTO_OPEN_LILY_ON_TUTOR, true)) {
                                openLilyApp()
                            }
                        }
                    }
                    tutorButtons[t.id] = Pair(t, btn)
                    row.addView(
                        btn,
                        LinearLayout.LayoutParams(0, dp(32), 1f).apply {
                            if (c < cols - 1) rightMargin = dp(4)
                        }
                    )
                    idx++
                }
            }
            root.addView(
                row,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(4)
                }
            )
        }

        // 4. Bảng điều khiển nhanh Bánh xe & Đầu (ROSA)
        val tvMotorLabel = TextView(this).apply {
            text = "Điều khiển Bánh xe & Đầu Visbot (ROSA):"
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#F8FAFC"))
        }
        root.addView(
            tvMotorLabel,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            }
        )

        fun motorBtn(label: String, bgHex: String, onClick: () -> Unit): Button {
            return Button(this).apply {
                text = label
                textSize = 9.5f
                isAllCaps = false
                setTextColor(Color.WHITE)
                background = roundedBg(Color.parseColor(bgHex), radiusDp = 6)
                setOnClickListener { onClick() }
            }
        }

        val rowMotor1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val motorRow1Items = listOf(
            Triple("Tiến", "#0284C7") { sendServiceAction(MinaBridgeService.ACTION_MOTOR_CMD, move = "forward", durationMs = 1000L) },
            Triple("Lùi", "#0284C7") { sendServiceAction(MinaBridgeService.ACTION_MOTOR_CMD, move = "backward", durationMs = 1000L) },
            Triple("Trái", "#0369A1") { sendServiceAction(MinaBridgeService.ACTION_MOTOR_CMD, move = "turn_left", durationMs = 900L) },
            Triple("Phải", "#0369A1") { sendServiceAction(MinaBridgeService.ACTION_MOTOR_CMD, move = "turn_right", durationMs = 900L) }
        )
        for ((i, itm) in motorRow1Items.withIndex()) {
            rowMotor1.addView(
                motorBtn(itm.first, itm.second, itm.third),
                LinearLayout.LayoutParams(0, dp(30), 1f).apply {
                    if (i < motorRow1Items.size - 1) rightMargin = dp(4)
                }
            )
        }
        root.addView(
            rowMotor1,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(3)
            }
        )

        val rowMotor2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val motorRow2Items = listOf(
            Triple("Gật đầu", "#7C3AED") { sendServiceAction(MinaBridgeService.ACTION_MOTOR_CMD, head = "nod") },
            Triple("Nhảy múa", "#9333EA") { sendServiceAction(MinaBridgeService.ACTION_MOTOR_CMD, move = "dance") },
            Triple("Dừng", "#DC2626") { sendServiceAction(MinaBridgeService.ACTION_MOTOR_CMD, move = "stop") }
        )
        for ((i, itm) in motorRow2Items.withIndex()) {
            rowMotor2.addView(
                motorBtn(itm.first, itm.second, itm.third),
                LinearLayout.LayoutParams(0, dp(30), 1f).apply {
                    if (i < motorRow2Items.size - 1) rightMargin = dp(4)
                }
            )
        }
        root.addView(
            rowMotor2,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
            }
        )

        // 5. Cài đặt gọn
        val cbAutoLaunchLilyBoot = CheckBox(this).apply {
            text = "Tự mở thẳng giao diện trò chuyện Lily khi bật nguồn máy"
            textSize = 10f
            setTextColor(Color.parseColor("#00F5A0"))
            isChecked = prefs.getBoolean(MinaBridgeService.KEY_AUTO_LAUNCH_LILY_BOOT, true)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean(MinaBridgeService.KEY_AUTO_LAUNCH_LILY_BOOT, checked).apply()
            }
        }
        root.addView(cbAutoLaunchLilyBoot, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6)
        })

        val cbFloatingPill = CheckBox(this).apply {
            text = "Hiện nút nổi % Pin, Tắt nguồn & Kho Nhạc trên màn hình Lily"
            textSize = 10f
            setTextColor(Color.parseColor("#E2E8F0"))
            isChecked = prefs.getBoolean(MinaBridgeService.KEY_SHOW_FLOATING_PILL, true)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean(MinaBridgeService.KEY_SHOW_FLOATING_PILL, checked).apply()
                sendServiceAction(MinaBridgeService.ACTION_UPDATE_FLOATING_PILL)
            }
        }
        root.addView(cbFloatingPill)

        val cbAutoOpenLily = CheckBox(this).apply {
            text = "Tự mở Lily VIP sau khi chọn Gia sư"
            textSize = 10f
            setTextColor(Color.parseColor("#E2E8F0"))
            isChecked = prefs.getBoolean(MinaBridgeService.KEY_AUTO_OPEN_LILY_ON_TUTOR, true)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean(MinaBridgeService.KEY_AUTO_OPEN_LILY_ON_TUTOR, checked).apply()
            }
        }
        root.addView(cbAutoOpenLily)

        val cbLockLandscape = CheckBox(this).apply {
            text = "Khóa cố định màn hình ngang 308×240"
            textSize = 10f
            setTextColor(Color.parseColor("#E2E8F0"))
            isChecked = prefs.getBoolean(MinaBridgeService.KEY_LOCK_LANDSCAPE, true)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean(MinaBridgeService.KEY_LOCK_LANDSCAPE, checked).apply()
                if (checked && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    if (!Settings.System.canWrite(this@MainActivity)) {
                        try {
                            startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")))
                        } catch (_: Throwable) {
                        }
                    } else if (!Settings.canDrawOverlays(this@MainActivity)) {
                        try {
                            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                        } catch (_: Throwable) {
                        }
                    }
                }
                sendServiceAction(MinaBridgeService.ACTION_APPLY_ROTATION_LOCK)
            }
        }
        root.addView(cbLockLandscape)

        val cbAutoBoot = CheckBox(this).apply {
            text = "Tự chạy MCP 18 Gia sư khi bật nguồn Robot"
            textSize = 10f
            setTextColor(Color.parseColor("#E2E8F0"))
            isChecked = prefs.getBoolean(MinaBridgeService.KEY_AUTO_BOOT, true)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean(MinaBridgeService.KEY_AUTO_BOOT, checked).apply()
            }
        }
        root.addView(cbAutoBoot)

        cbEnableKws = CheckBox(this).apply {
            text = "Bật gọi rảnh tay \"Hi Thỏ Khờ / Thỏ Khờ ơi\" & lệnh di chuyển"
            textSize = 10f
            setTextColor(Color.parseColor("#00F5A0"))
            isChecked = prefs.getBoolean(MinaBridgeService.KEY_ENABLED, true)
            setOnCheckedChangeListener { _, checked ->
                if (checked) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
                        checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
                    ) {
                        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 101)
                    } else {
                        sendServiceAction(MinaBridgeService.ACTION_START_LISTENING)
                    }
                } else {
                    sendServiceAction(MinaBridgeService.ACTION_PAUSE_LISTENING)
                }
                refreshStatusViews()
            }
        }
        root.addView(cbEnableKws)

        val btnLearnVoice = Button(this).apply {
            text = "🎙️ Học giọng thật của chị Mina (nói \"Hi Thỏ Khờ\" trong 3s)"
            textSize = 10f
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = roundedBg(Color.parseColor("#0284C7"), Color.parseColor("#38BDF8"), radiusDp = 6)
            setPadding(dp(8), dp(6), dp(8), dp(6))
            setOnClickListener {
                isEnabled = false
                text = "🎙️ Sau tiếng bíp hãy nói rõ: \"Hi Thỏ Khờ\"..."
                Thread({
                    val r = MinaBridgeService.learnWakeVoiceSync(
                        context = applicationContext,
                        label = "Hi_Thỏ_Khờ",
                        durationMs = 3200,
                        playBeep = true,
                        saveToKeywords = true
                    )
                    runOnUiThread {
                        isEnabled = true
                        text = "🎙️ Học giọng thật của chị Mina (nói \"Hi Thỏ Khờ\" trong 3s)"
                        Toast.makeText(
                            this@MainActivity,
                            if (r.learned) "✅ ${r.message}" else "⚠️ ${r.message}",
                            Toast.LENGTH_LONG
                        ).show()
                        refreshStatusViews()
                    }
                }, "MainLearnWake").start()
            }
        }
        root.addView(btnLearnVoice, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6)
            bottomMargin = dp(4)
        })

        // 6. Chân trang địa chỉ MCP gắn vào Lily
        val tvMcpInfo = TextView(this).apply {
            text = "Link MCP gắn vào Lily v1.4.1 (🐰 Thỏ Khờ của chị Mina kute dễ thương xinh đẹp):\n" +
                "• Đổi giọng VIP Mỏ Hỗn: http://127.0.0.1:${MinaLocalMcpServer.PORT}/vip/mo_hon\n" +
                "• Quay về Thỏ Khờ: http://127.0.0.1:${MinaLocalMcpServer.PORT}/vip/tho_kho\n" +
                "• Nhân vật & 18 Gia sư: http://127.0.0.1:${MinaLocalMcpServer.PORT}/tutor\n" +
                "• Kho Nhạc Nền: http://127.0.0.1:${MinaLocalMcpServer.PORT}/music\n" +
                "• Nguồn & Pin: http://127.0.0.1:${MinaLocalMcpServer.PORT}/power\n" +
                "• Robot ROSA: http://127.0.0.1:${MinaLocalMcpServer.PORT}/robot"
            textSize = 9f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(dp(2), dp(6), dp(2), dp(4))
        }
        root.addView(tvMcpInfo)

        scroll.addView(root)
        setContentView(scroll)
    }

    private fun refreshStatusViews() {
        val active = MinaTutorCatalog.getActive(this)
        val prefs = getSharedPreferences(MinaBridgeService.PREFS_NAME, Context.MODE_PRIVATE)
        val kwsOn = prefs.getBoolean(MinaBridgeService.KEY_ENABLED, true)

        tvActiveTutor.text = "Đang chọn: ${active.name}"
        tvActiveSubtitle.text = "${active.subtitle} • ${if (kwsOn) "Đang bật gọi \"Hi Thỏ Khờ / Thỏ Khờ ơi\"" else "Đang tắt gọi rảnh tay"}"

        if (!kwsOn) {
            tvStateBadge.text = "● ROBOT THỎ KHỜ CỦA CHỊ MINA • MCP 18 GIA SƯ ONLINE"
            tvStateBadge.background = roundedBg(Color.parseColor("#15803D"), radiusDp = 6)
        } else if (MinaBridgeService.currentState == MinaBridgeService.STATE_LISTENING) {
            tvStateBadge.text = "● THỎ KHỜ ĐANG NGHE \"HI THỎ KHỜ / THỎ KHỜ ƠI\" CỦA CHỊ MINA"
            tvStateBadge.background = roundedBg(Color.parseColor("#15803D"), radiusDp = 6)
        } else {
            tvStateBadge.text = "⇄ THỎ KHỜ ĐANG TRÒ CHUYỆN VỚI CHỊ MINA"
            tvStateBadge.background = roundedBg(Color.parseColor("#0284C7"), radiusDp = 6)
        }

        for ((id, pair) in tutorButtons) {
            val (profile, btn) = pair
            val isSelected = (id == active.id)
            val baseColor = Color.parseColor(profile.colorHex)
            if (isSelected) {
                btn.background = roundedBg(baseColor, Color.WHITE, strokeDp = 2, radiusDp = 6)
                btn.typeface = Typeface.DEFAULT_BOLD
                btn.alpha = 1.0f
            } else {
                btn.background = roundedBg(Color.parseColor("#1E293B"), baseColor, strokeDp = 1, radiusDp = 6)
                btn.typeface = Typeface.DEFAULT
                btn.alpha = 0.92f
            }
        }

        val curBri = prefs.getInt(MinaBridgeService.KEY_BRIGHTNESS_PERCENT, MinaBridgeService.DEFAULT_BRIGHTNESS_PERCENT)
        for ((pct, btn) in brightnessButtons) {
            val sel = kotlin.math.abs(curBri - pct) <= 10
            btn.background = roundedBg(
                if (sel) Color.parseColor("#0284C7") else Color.parseColor("#334155"),
                if (sel) Color.WHITE else Color.TRANSPARENT,
                strokeDp = 1,
                radiusDp = 6
            )
            btn.typeface = if (sel) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }

        val curAuto = prefs.getInt(MinaBridgeService.KEY_AUTO_SHUTDOWN_MINUTES, MinaBridgeService.DEFAULT_AUTO_SHUTDOWN_MINUTES)
        for ((minVal, btn) in autoShutdownButtons) {
            val sel = (curAuto == minVal)
            btn.background = roundedBg(
                if (sel) Color.parseColor("#0D9488") else Color.parseColor("#334155"),
                if (sel) Color.WHITE else Color.TRANSPARENT,
                strokeDp = 1,
                radiusDp = 6
            )
            btn.typeface = if (sel) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        cbOnlyOnBattery?.isChecked = prefs.getBoolean(MinaBridgeService.KEY_AUTO_SHUTDOWN_ONLY_BATTERY, true)
    }
}
