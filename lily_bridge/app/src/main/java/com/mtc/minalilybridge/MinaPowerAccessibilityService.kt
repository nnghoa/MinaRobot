package com.mtc.minalilybridge

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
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
 * 2. Gọi performGlobalAction(GLOBAL_ACTION_POWER_DIALOG) mở hộp thoại Tắt nguồn / Khởi động lại gốc Android.
 * 3. Đánh thức & tự phục hồi kết nối Lily VIP 100% chính xác (tránh chạm nhầm ≡ Drawer, dùng dispatchTap trên Rect Compose).
 * 4. Tự động chuyển đổi giọng Trợ lý VIP thật trong "Danh sách trợ lý" (Lily mỏ hỗn, Cấu hình chính, Thầy Minh, Cô Xuân...).
 * 5. Tự chữa lỗi rò rỉ zombie AudioRecord của Lily VIP v3.1.2 (flush Compose lifecycle khi bị kẹt Mic lúc đang ngủ / Lỗi kết nối).
 */
class MinaPowerAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "LilyPowerAcc"
        const val ATV_LAUNCHER_PKG = "ca.dstudio.atvlauncher.pro"
        const val ATV_LAUNCHER_ACT = "ca.dstudio.atvlauncher.screens.launcher.LauncherActivity"

        private val ASSISTANT_CARD_MARKERS = listOf(
            "Lily mỏ hỗn", "Thầy Minh", "Cấu hình chính", "Lily thân thiện",
            "Thầy Hùng", "Cô Xuân", "Thầy Khoa", "Thầy Trung", "Thầy Duy",
            "Cô Kim", "Thầy Toàn", "Thầy Hải", "Trung Kiên", "Nam Minh"
        )

        // Các cụm phụ đề YouTube rác kinh điển do Whisper STT tự bịa khi nghe im lặng / tiếng quạt / tạp âm không rõ
        private val WHISPER_YOUTUBE_HALLUCINATIONS = listOf(
            "subscribe", "subcribe", "la la school", "lala school", "ghien mi go",
            "dang ky kenh", "khong bo lo", "video hap dan", "video moi nhat",
            "cam on cac ban da xem", "hen gap lai cac ban trong nhung video",
            "nhung video tiep theo", "like va share", "bam chuong", "kenh youtube",
            "phu de boi", "chuyen ngu boi", "thank you for watching", "thanks for watching",
            "please subscribe", "forget to subscribe", "amara.org"
        )

        // Các câu tạm biệt tự phát thừa thãi của máy chủ khi người dùng im lặng
        private val IDLE_FAREWELL_PHRASES = listOf(
            "co le ban dang ban", "co le chi dang ban", "khi nao can thi goi",
            "ban dang ban", "hen gap lai sau nhe", "em tam nghi nhe",
            "minh tam nghi nhe", "khong nghe thay ban noi", "khong nghe thay gi"
        )

        data class ActiveChatScan(
            val signature: String,
            val isHallucination: Boolean,
            val isIdleFarewell: Boolean,
            val isSpeakingUi: Boolean,
            val matchedSnippet: String
        )

        @Volatile
        private var instanceRef: WeakReference<MinaPowerAccessibilityService>? = null

        @Volatile
        var currentForegroundPkg: String = MinaBridgeService.LILY_PKG
            private set

        @Volatile
        private var lastChestPressMs: Long = 0L

        @Volatile
        private var lastBlankRecoveryMs: Long = 0L

        @Volatile
        private var lastZombieHealMs: Long = 0L

        @Volatile
        private var vipSwitchActiveUntilMs: Long = 0L

        @Volatile
        private var lastUserWakeMs: Long = 0L

        @Volatile
        private var lastPostTtsReviveTokenMs: Long = 0L

        private val mainHandler = Handler(Looper.getMainLooper())

        fun markUserWakeNow() {
            lastUserWakeMs = System.currentTimeMillis()
        }

        fun isConnected(): Boolean = instanceRef?.get() != null

        fun markForeground(pkg: String) {
            if (pkg.isNotBlank()) currentForegroundPkg = pkg
        }

        /**
         * Đọc chính xác câu nói gần nhất của chị Mina từ bong bóng chat màu xanh (canh lề phải x >= 268)
         * trên màn hình Cuộc trò chuyện của Lily VIP v3.1.2!
         * Cực kỳ quan trọng vì Custom MCP dạng Truy vấn HTTP của Lily chỉ gửi GET /music hoặc GET /tutor
         * mà KHÔNG đính kèm tham số câu hỏi — nhờ hàm này Robot biết ngay chị Mina vừa nói "mở nhạc bolero",
         * "mở nhạc Lệ Quyên", "chuyển bài", "tắt nhạc" hay "cho gặp gia sư tiếng Anh"!
         */
        fun readLatestUserUtterance(): String {
            val svc = instanceRef?.get() ?: return ""
            return try {
                val root = svc.rootInActiveWindow ?: return ""
                if (root.packageName?.toString() != MinaBridgeService.LILY_PKG) return ""
                val listNode = findChatScrollContainer(root) ?: return ""
                val timeRegex = Regex("^\\d{1,2}:\\d{2}(:\\d{2})?$")
                var bestText = ""
                var bestBottom = -1
                for (i in 0 until listNode.childCount) {
                    val row = listNode.getChild(i) ?: continue
                    val card = findFirstClickableCard(row) ?: row
                    val r = Rect()
                    card.getBoundsInScreen(r)
                    if (r.isEmpty) continue
                    // Bong bóng người dùng (màu xanh) canh lề phải sát 278px (trợ lý canh lề trái kết thúc ở ~261px)
                    val texts = ArrayList<String>()
                    collectLeafTexts(card, texts)
                    val contentTexts = texts.filter { it.isNotBlank() && !timeRegex.matches(it.trim()) }
                    if (contentTexts.isEmpty()) continue
                    val firstHeader = contentTexts.first().trim()
                    val isAssistantHeader = ASSISTANT_CARD_MARKERS.any { firstHeader.equals(it, ignoreCase = true) } ||
                        firstHeader.startsWith("Cấu hình", ignoreCase = true) ||
                        firstHeader.startsWith("Thầy ", ignoreCase = true) ||
                        firstHeader.startsWith("Cô ", ignoreCase = true) ||
                        firstHeader.startsWith("Bác sĩ ", ignoreCase = true) ||
                        firstHeader.startsWith("Lily", ignoreCase = true)
                    val isRightAlignedUserBubble = (r.right >= 268 && !isAssistantHeader && contentTexts.size == 1)
                    if (isRightAlignedUserBubble && r.bottom >= bestBottom) {
                        bestBottom = r.bottom
                        bestText = firstHeader
                    }
                }
                if (bestText.isNotEmpty()) {
                    Log.i(TAG, "readLatestUserUtterance -> '$bestText'")
                }
                bestText
            } catch (e: Throwable) {
                Log.w(TAG, "readLatestUserUtterance warning: ${e.message}")
                ""
            }
        }

        private fun findChatScrollContainer(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.isScrollable) {
                val r = Rect()
                node.getBoundsInScreen(r)
                if (!r.isEmpty && r.left >= 100 && r.right >= 270) return node
            }
            for (i in 0 until node.childCount) {
                val found = findChatScrollContainer(node.getChild(i))
                if (found != null) return found
            }
            return null
        }

        private fun findFirstClickableCard(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.isClickable) return node
            for (i in 0 until node.childCount) {
                val found = findFirstClickableCard(node.getChild(i))
                if (found != null) return found
            }
            return null
        }

        private fun collectLeafTexts(node: AccessibilityNodeInfo?, out: MutableList<String>) {
            if (node == null) return
            val t = node.text?.toString()?.trim()
            if (!t.isNullOrEmpty()) out.add(t)
            for (i in 0 until node.childCount) {
                collectLeafTexts(node.getChild(i), out)
            }
        }

        /**
         * Quét nhanh bong bóng chat mới nhất trên màn hình Lily VIP để:
         * 1. Nhận diện tin nhắn mới thật sự (reset bộ đếm ngủ êm 25 giây).
         * 2. Phát hiện tức thì ảo giác phụ đề YouTube của Whisper ("subscribe", "La La School", "Ghiền Mì Gõ"...)
         *    hoặc câu chào tự phát thừa ("Có lẽ bạn đang bận, khi nào cần thì gọi Thỏ Khờ...") để ngắt loa ngay lập tức!
         */
        fun scanActiveLilyChat(): ActiveChatScan? {
            val svc = instanceRef?.get() ?: return null
            return try {
                val root = svc.rootInActiveWindow ?: return null
                if (root.packageName?.toString() != MinaBridgeService.LILY_PKG) return null
                if (isNavigationDrawerOpen(root) || isSubPage(root) || isAssistantsListPage(root)) return null

                val speakingUi = hasExactTextNode(root, "Dừng nói") || hasAnyTextContaining(root, listOf("Đang nói"))
                val listNode = findChatScrollContainer(root) ?: return ActiveChatScan(
                    signature = "",
                    isHallucination = false,
                    isIdleFarewell = false,
                    isSpeakingUi = speakingUi,
                    matchedSnippet = ""
                )

                val recentRows = ArrayList<Pair<Int, String>>()
                for (i in 0 until listNode.childCount) {
                    val row = listNode.getChild(i) ?: continue
                    val r = Rect()
                    row.getBoundsInScreen(r)
                    if (r.isEmpty) continue
                    val texts = ArrayList<String>()
                    collectLeafTexts(row, texts)
                    val joined = texts.joinToString(" ").trim()
                    if (joined.isNotEmpty()) {
                        recentRows.add(r.bottom to joined)
                    }
                }
                if (recentRows.isEmpty()) {
                    return ActiveChatScan("", false, false, speakingUi, "")
                }
                recentRows.sortBy { it.first }
                val tail = recentRows.takeLast(2)
                val latestText = tail.last().second
                val combinedTail = tail.joinToString(" | ") { it.second }
                val normTail = MinaTutorCatalog.normalize(combinedTail)

                val matchedHallu = WHISPER_YOUTUBE_HALLUCINATIONS.firstOrNull { normTail.contains(it) }
                val matchedFarewell = IDLE_FAREWELL_PHRASES.firstOrNull { normTail.contains(it) }

                ActiveChatScan(
                    signature = latestText.take(120),
                    isHallucination = matchedHallu != null,
                    isIdleFarewell = matchedFarewell != null,
                    isSpeakingUi = speakingUi,
                    matchedSnippet = matchedHallu ?: matchedFarewell ?: ""
                )
            } catch (e: Throwable) {
                Log.w(TAG, "scanActiveLilyChat warning: ${e.message}")
                null
            }
        }

        /**
         * Ngắt loa Lily VIP tức thì (< 300ms) khi phát hiện ảo giác YouTube hoặc câu "Có lẽ bạn đang bận",
         * sau đó nhẹ nhàng đưa về Gương mặt ngủ Thỏ Khờ (z z Z) không phát thêm tiếng ồn thừa.
         */
        fun suppressUnwantedLilySpeech(context: android.content.Context, reason: String, sleepAfter: Boolean = true) {
            Log.w(TAG, "suppressUnwantedLilySpeech($reason, sleepAfter=$sleepAfter)")
            mainHandler.post {
                val svc = instanceRef?.get()
                if (svc != null) {
                    val root = safeRoot(svc)
                    if (root != null && root.packageName?.toString() == MinaBridgeService.LILY_PKG) {
                        val stopSpeakBtn = findNodeByExactText(root, "Dừng nói")
                            ?: findNodeByExactText(root, "Dừng nghe")
                        if (stopSpeakBtn != null) {
                            tapNodeBounds(svc, stopSpeakBtn, 252f, 216f)
                            Log.i(TAG, "Suppressed unwanted Lily TTS via '${stopSpeakBtn.text}'")
                        }
                    }
                }
                if (sleepAfter) {
                    mainHandler.postDelayed({
                        enterThoKhoSleepMode(context, reason)
                    }, 180L)
                }
            }
        }

        fun extendVipSwitchGrace(durationMs: Long) {
            val until = System.currentTimeMillis() + durationMs.coerceIn(1000L, 25000L)
            if (until > vipSwitchActiveUntilMs) {
                vipSwitchActiveUntilMs = until
            }
        }

        fun isVipSwitchInProgress(): Boolean = System.currentTimeMillis() < vipSwitchActiveUntilMs

        /**
         * Kiểm tra xem Lily VIP có đang mở phiên đàm thoại / đang kết nối / đang chuyển trợ lý VIP hay không.
         * Giúp MinaBridgeService KHÔNG BAO GIỜ cướp Mic giữa chừng gây lỗi AudioRecord status -38!
         */
        fun isLilyActiveOrConnecting(): Boolean {
            if (isVipSwitchInProgress()) return true
            val svc = instanceRef?.get() ?: return false
            return try {
                val root = svc.rootInActiveWindow ?: return false
                if (root.packageName?.toString() != MinaBridgeService.LILY_PKG) return false
                isLilyActivelyConnected(root)
            } catch (_: Throwable) {
                false
            }
        }

        /**
         * Trả về true khi giao diện Lily VIP rõ ràng đang ở trạng thái NGẮT KẾT NỐI / NGỦ / MẮT TRẮNG LỖI KẾT NỐI
         * (không phải đang nghe / đang nói / đang kết nối / đang chuyển trợ lý).
         * Dùng để phát hiện chính xác lỗi rò rỉ zombie AudioRecord của Lily VIP v3.1.2!
         */
        fun isLilyDisconnectedOrSleeping(): Boolean {
            if (isVipSwitchInProgress()) return false
            val svc = instanceRef?.get() ?: return false
            return try {
                val root = svc.rootInActiveWindow ?: return false
                if (root.packageName?.toString() != MinaBridgeService.LILY_PKG) return false
                if (isLilyActivelyConnected(root)) return false
                // 1. Chat Hub đang hiển thị nút "Kết nối" hoặc "Chưa kết nối" / "Lỗi kết nối"
                if (hasExactTextNode(root, "Kết nối")) return true
                if (hasAnyTextContaining(root, listOf("Chưa kết nối", "Lỗi kết nối"))) return true
                // 2. Gương mặt RoboEyes (Fp1) đang ngủ "z z z" hoặc Mắt Trắng Trống (không có ".")
                if (isStrictRoboEyesFace(root)) {
                    return !hasExactTextNode(root, ".")
                }
                false
            } catch (_: Throwable) {
                false
            }
        }

        /**
         * Khởi động lại tiến trình Lily VIP cực mượt (~0.9s qua LilyHomeActivity nền đen)
         * để giải phóng 100% AudioTrack bị rò rỉ (tránh lỗi AudioTrack status -12 ENOMEM câm tiếng sau ~14 phiên)
         * lẫn AudioRecord bị kẹt zombie!
         */
        fun recycleLilyProcess(context: android.content.Context, reason: String): Boolean {
            val now = System.currentTimeMillis()
            if (isVipSwitchInProgress() || now - lastZombieHealMs < 45_000L) return false
            lastZombieHealMs = now
            extendVipSwitchGrace(8_500L)
            Log.w(TAG, "Recycling Lily VIP process ($reason) via LilyHomeActivity")
            return try {
                val intent = Intent(context, LilyHomeActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                    putExtra(LilyHomeActivity.EXTRA_RECYCLE_LILY, true)
                    putExtra(LilyHomeActivity.EXTRA_RECYCLE_REASON, reason)
                }
                context.startActivity(intent)
                true
            } catch (e: Throwable) {
                Log.w(TAG, "recycleLilyProcess startActivity failed: ${e.message}")
                false
            }
        }

        /**
         * Sau khi LilyHomeActivity khởi động lại tiến trình Lily mới tinh (để dọn AudioTrack / zombie AudioRecord),
         * Lily v3.1.2 mặc định tự động Kết nối lại ngay khi mở màn hình Cuộc trò chuyện -> giữ Mic 100s gây vòng lặp 2 phút!
         * Hàm này chờ Lily mở xong (~3.6s) rồi bấm êm "Dừng nghe" 1 lần để đưa Lily về ngủ z z z (active_AudioIn = 0),
         * nhả Mic ngay cho MinaBridgeService lắng nghe "Hi Thỏ Khờ / Thỏ Khờ ơi" cả ngày không bao giờ lặp lại!
         */
        /**
         * Đưa Robot vào Màn hình Ngủ Thỏ Khờ (LilyHomeActivity sleep_mode=true):
         * 1. Nếu Lily VIP đang mở phiên nghe/kết nối -> bấm êm "Dừng nghe" trước để hạ tiến trình Lily xuống nền (adj 700).
         * 2. Mở gương mặt ngủ Thỏ Khờ (︶ ︶ z z z + đồng hồ), dọn sạch 100% AudioRecord & AudioTrack của Lily ở nền,
         *    giải phóng hoàn toàn Mic cho "Hi Thỏ Khờ / Thỏ Khờ ơi" lắng nghe 24/7 — dứt điểm hoàn toàn vòng lặp 2 phút!
         */
        fun enterThoKhoSleepMode(context: android.content.Context, reason: String): Boolean {
            val now = System.currentTimeMillis()
            if (isVipSwitchInProgress() || now - lastZombieHealMs < 15_000L) return false
            val s = instanceRef?.get()
            val root = if (s != null) safeRoot(s) else null
            // Tuyệt đối không ngắt khi đang ở màn hình phụ (Cài đặt, Quản lý MCP, Danh sách trợ lý) hoặc app khác
            if (root != null) {
                val pkg = root.packageName?.toString()
                if (pkg != MinaBridgeService.LILY_PKG) return false
                if (isSubPage(root) || isAssistantsListPage(root) || isNavigationDrawerOpen(root)) return false
            }

            lastZombieHealMs = now
            val wasActive = root != null && isLilyActivelyConnected(root)
            Log.i(TAG, "Entering Thỏ Khờ Sleep Mode ($reason, wasActive=$wasActive)")
            if (wasActive) {
                stopStuckLilyListening(bypassGrace = true)
            }
            val delayMs = if (wasActive) 1_350L else 180L
            val appCtx = context.applicationContext
            mainHandler.postDelayed({
                if (isVipSwitchInProgress() || lastUserWakeMs >= now) return@postDelayed
                try {
                    val intent = Intent(appCtx, LilyHomeActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                        putExtra(LilyHomeActivity.EXTRA_SLEEP_MODE, true)
                        putExtra(LilyHomeActivity.EXTRA_SLEEP_REASON, reason)
                    }
                    appCtx.startActivity(intent)
                } catch (e: Throwable) {
                    Log.w(TAG, "enterThoKhoSleepMode startActivity failed: ${e.message}")
                }
            }, delayMs)
            return true
        }

        fun putFreshLilyToSleepAfterRecycle() {
            val scheduledAt = System.currentTimeMillis()
            mainHandler.postDelayed({ trySleepFreshLilyIfIdle(scheduledAt, "3.8s") }, 3_800L)
            mainHandler.postDelayed({ trySleepFreshLilyIfIdle(scheduledAt, "6.0s") }, 6_000L)
        }

        private fun trySleepFreshLilyIfIdle(scheduledAt: Long, attemptLabel: String) {
            if (lastUserWakeMs >= scheduledAt) {
                Log.i(TAG, "putFreshLilyToSleepAfterRecycle($attemptLabel) skipped: user woke Lily")
                return
            }
            val s = instanceRef?.get() ?: return
            val root = safeRoot(s) ?: return
            if (root.packageName?.toString() != MinaBridgeService.LILY_PKG) return
            if (!isLilyActivelyConnected(root)) {
                Log.i(TAG, "putFreshLilyToSleepAfterRecycle($attemptLabel): Lily already idle/sleeping")
                vipSwitchActiveUntilMs = 0L
                return
            }
            Log.i(TAG, "putFreshLilyToSleepAfterRecycle($attemptLabel): stopping cold-start auto-connect so 'Hi Thỏ Khờ' can listen")
            stopStuckLilyListening(bypassGrace = true)
        }

        /**
         * Tự chữa lỗi rò rỉ zombie AudioRecord + AudioTrack của Lily VIP v3.1.2:
         * Ưu tiên recycle tiến trình Lily mượt (~0.9s qua LilyHomeActivity) để giải phóng sạch cả AudioRecord lẫn 14 AudioTrack rác!
         */
        fun healLilyZombieMic(context: android.content.Context): Boolean {
            if (recycleLilyProcess(context, "Zombie AudioRecord leak")) {
                return true
            }
            val now = System.currentTimeMillis()
            if (isVipSwitchInProgress() || now - lastZombieHealMs < 25_000L) return false
            val svc = instanceRef?.get() ?: return false
            lastZombieHealMs = now
            extendVipSwitchGrace(5_500L)
            Log.w(TAG, "Fallback healing Lily v3.1.2 zombie AudioRecord leak via Compose lifecycle flush (MCP -> Chat)")

            mainHandler.post {
                val s = instanceRef?.get() ?: return@post
                val r = safeRoot(s) ?: return@post
                if (r.packageName?.toString() != MinaBridgeService.LILY_PKG) return@post

                if (isStrictRoboEyesFace(r)) {
                    val closeNode = findNodeByContentDesc(r, "Đóng")
                    if (closeNode != null) {
                        tapNodeBounds(s, closeNode, 29f, 29f)
                        mainHandler.postDelayed({ zombieFlushOpenDrawerAndBounce() }, 500L)
                    } else {
                        dispatchTap(s, 154f, 120f)
                        mainHandler.postDelayed({
                            val s2 = instanceRef?.get() ?: return@postDelayed
                            val r2 = safeRoot(s2)
                            if (r2 != null && isStrictRoboEyesFace(r2)) {
                                val c2 = findNodeByContentDesc(r2, "Đóng")
                                if (c2 != null) tapNodeBounds(s2, c2, 29f, 29f) else dispatchTap(s2, 29f, 29f)
                            }
                            mainHandler.postDelayed({ zombieFlushOpenDrawerAndBounce() }, 500L)
                        }, 360L)
                    }
                } else {
                    zombieFlushOpenDrawerAndBounce()
                }
            }
            return true
        }

        private fun zombieFlushOpenDrawerAndBounce() {
            val s = instanceRef?.get() ?: return
            val r = safeRoot(s) ?: return
            if (r.packageName?.toString() != MinaBridgeService.LILY_PKG) return
            if (isLilyActivelyConnected(r)) return

            if (!isNavigationDrawerOpen(r)) {
                openDrawerFromSubPage(s, r)
            }
            mainHandler.postDelayed({
                val s2 = instanceRef?.get() ?: return@postDelayed
                val r2 = safeRoot(s2) ?: return@postDelayed
                if (isNavigationDrawerOpen(r2)) {
                    tapNodeByExactText(s2, r2, "Quản lý MCP") || dispatchTap(s2, 150f, 175f)
                    Log.i(TAG, "Zombie heal step 1 -> opened Quản lý MCP to release leaked AudioRecord")
                }
                // Đợi 850ms cho DisposableEffect đóng hẳn AudioRecord -> quay lại Cuộc trò chuyện!
                mainHandler.postDelayed({
                    val s3 = instanceRef?.get() ?: return@postDelayed
                    val r3 = safeRoot(s3) ?: return@postDelayed
                    if (r3.packageName?.toString() != MinaBridgeService.LILY_PKG) return@postDelayed
                    openDrawerFromSubPage(s3, r3)
                    mainHandler.postDelayed({
                        val s4 = instanceRef?.get() ?: return@postDelayed
                        val r4 = safeRoot(s4) ?: return@postDelayed
                        if (isNavigationDrawerOpen(r4)) {
                            tapNodeByExactText(s4, r4, "Cuộc trò chuyện") || dispatchTap(s4, 150f, 75f)
                            Log.i(TAG, "Zombie heal step 2 -> returned to Cuộc trò chuyện cleanly")
                        }
                        vipSwitchActiveUntilMs = 0L
                    }, 480L)
                }, 850L)
            }, 480L)
        }

        /**
         * Ngắt êm phiên đàm thoại bị treo (khi WebSocket tới máy chủ Lily đã chết/EOF hoặc tắc nghẽn Wi-Fi > 140KB
         * nhưng giao diện Lily v3.1.2 vẫn kẹt ở "Đang lắng nghe..." và giữ chặt Micro vĩnh viễn).
         * Bấm nút "Dừng nghe" để đưa Lily về ngủ nhẹ nhàng, giải phóng Mic cho "Hi Thỏ Khờ" mà không nhấp nháy màn hình!
         */
        fun stopStuckLilyListening(bypassGrace: Boolean = false): Boolean {
            if (!bypassGrace && isVipSwitchInProgress()) return false
            val svc = instanceRef?.get() ?: return false
            mainHandler.post {
                val s = instanceRef?.get() ?: return@post
                val root = safeRoot(s) ?: return@post
                if (root.packageName?.toString() != MinaBridgeService.LILY_PKG) return@post

                val stopBtn = findNodeByExactText(s.rootInActiveWindow, "Dừng nghe")
                    ?: findNodeByExactText(root, "Dừng nghe")
                if (stopBtn != null) {
                    val ok = tapNodeBounds(s, stopBtn, 252f, 216f)
                    Log.w(TAG, "Stopped stuck Lily listening session via 'Dừng nghe' -> $ok")
                    return@post
                }

                if (isStrictRoboEyesFace(root)) {
                    val closeNode = findNodeByContentDesc(root, "Đóng")
                    if (closeNode != null) {
                        tapNodeBounds(s, closeNode, 29f, 29f)
                    } else {
                        dispatchTap(s, 154f, 120f)
                        mainHandler.postDelayed({
                            val s2 = instanceRef?.get() ?: return@postDelayed
                            val r2 = safeRoot(s2) ?: return@postDelayed
                            if (isStrictRoboEyesFace(r2)) {
                                val c2 = findNodeByContentDesc(r2, "Đóng")
                                if (c2 != null) tapNodeBounds(s2, c2, 29f, 29f) else dispatchTap(s2, 29f, 29f)
                            }
                        }, 360L)
                    }
                    mainHandler.postDelayed({
                        val s3 = instanceRef?.get() ?: return@postDelayed
                        val r3 = safeRoot(s3) ?: return@postDelayed
                        if (r3.packageName?.toString() != MinaBridgeService.LILY_PKG) return@postDelayed
                        val stop2 = findNodeByExactText(r3, "Dừng nghe")
                        if (stop2 != null) {
                            val ok2 = tapNodeBounds(s3, stop2, 252f, 216f)
                            Log.w(TAG, "Stopped stuck Lily RoboEyes session via 'Dừng nghe' -> $ok2")
                        }
                    }, 950L)
                }
            }
            return true
        }

        /**
         * Tự khôi phục lỗi kẹt truyền giọng nói sau lượt trả lời đầu tiên của Lily VIP v3.1.2 trên Visbot MT8167S:
         * Sau mỗi câu TTS (AudioTrack BUFFER TIMEOUT), Lily v3.1.2 vẫn hiện "Đang lắng nghe..." và WebSocket còn ESTABLISHED
         * nhưng ngừng gửi gói Opus lên máy chủ (0 bytes/sec vĩnh viễn).
         * Chu kỳ êm 1.4s: bấm "Dừng nghe" -> chờ 1350ms -> bấm "Kết nối" (tự lặp ở 2250ms nếu Compose vẽ chậm)
         * giúp khôi phục ngay luồng Opus ~9.7 KB/s cho lượt nói thứ 2, 3, ..., N liên tục!
         */
        fun reviveStuckLilyPostTts(): Boolean {
            if (isVipSwitchInProgress()) {
                Log.d(TAG, "reviveStuckLilyPostTts skipped: VIP switch in progress")
                return false
            }
            val svc = instanceRef?.get() ?: return false
            val rootCheck = safeRoot(svc) ?: return false
            if (rootCheck.packageName?.toString() != MinaBridgeService.LILY_PKG) return false
            if (isNavigationDrawerOpen(rootCheck) || isSubPage(rootCheck) || isAssistantsListPage(rootCheck)) {
                Log.d(TAG, "reviveStuckLilyPostTts skipped: Lily on drawer/sub-page")
                return false
            }

            extendVipSwitchGrace(5_500L)
            val reviveToken = System.currentTimeMillis()
            lastPostTtsReviveTokenMs = reviveToken

            mainHandler.post {
                val s = instanceRef?.get() ?: return@post
                val root = safeRoot(s) ?: return@post
                if (root.packageName?.toString() != MinaBridgeService.LILY_PKG) return@post
                if (isNavigationDrawerOpen(root) || isSubPage(root) || isAssistantsListPage(root)) return@post

                // 1. Nếu nút "Kết nối" đã hiển thị sẵn -> bấm trực tiếp ngay!
                if (clickConnectButton(s, root)) {
                    Log.i(TAG, "Post-TTS revive: clicked existing 'Kết nối' directly")
                    vipSwitchActiveUntilMs = System.currentTimeMillis() + 1_400L
                    return@post
                }

                // 2. Nếu đang ở Chat Hub với nút "Dừng nghe" -> bấm "Dừng nghe" -> 1350ms -> "Kết nối"
                val stopBtn = findNodeByExactText(s.rootInActiveWindow, "Dừng nghe")
                    ?: findNodeByExactText(root, "Dừng nghe")
                if (stopBtn != null) {
                    val ok = tapNodeBounds(s, stopBtn, 252f, 216f)
                    Log.i(TAG, "Post-TTS revive: tapped 'Dừng nghe' -> $ok; scheduling 'Kết nối' at +1350ms & +2250ms")
                    schedulePostTtsReconnectRetries(reviveToken, 1_350L, 2_250L)
                    return@post
                }

                // 3. Nếu đang ở gương mặt RoboEyes (Fp1) -> thoát ra Chat Hub -> "Dừng nghe" -> "Kết nối"
                if (isStrictRoboEyesFace(root)) {
                    Log.i(TAG, "Post-TTS revive: on RoboEyes (Fp1) -> exiting to Chat Hub to cycle Dừng nghe -> Kết nối")
                    val closeNode = findNodeByContentDesc(root, "Đóng")
                    if (closeNode != null) {
                        tapNodeBounds(s, closeNode, 29f, 29f)
                    } else {
                        dispatchTap(s, 154f, 120f)
                        mainHandler.postDelayed({
                            val s2 = instanceRef?.get() ?: return@postDelayed
                            val r2 = safeRoot(s2) ?: return@postDelayed
                            if (isStrictRoboEyesFace(r2)) {
                                val c2 = findNodeByContentDesc(r2, "Đóng")
                                if (c2 != null) tapNodeBounds(s2, c2, 29f, 29f) else dispatchTap(s2, 29f, 29f)
                            }
                        }, 360L)
                    }
                    mainHandler.postDelayed({
                        if (lastPostTtsReviveTokenMs != reviveToken) return@postDelayed
                        val s3 = instanceRef?.get() ?: return@postDelayed
                        val r3 = safeRoot(s3) ?: return@postDelayed
                        if (r3.packageName?.toString() != MinaBridgeService.LILY_PKG) return@postDelayed
                        if (isNavigationDrawerOpen(r3) || isSubPage(r3) || isAssistantsListPage(r3)) return@postDelayed
                        if (clickConnectButton(s3, r3)) {
                            Log.i(TAG, "Post-TTS revive (from RoboEyes): clicked 'Kết nối'")
                            vipSwitchActiveUntilMs = System.currentTimeMillis() + 1_400L
                            return@postDelayed
                        }
                        val stop3 = findNodeByExactText(r3, "Dừng nghe")
                        if (stop3 != null) {
                            val ok3 = tapNodeBounds(s3, stop3, 252f, 216f)
                            Log.i(TAG, "Post-TTS revive (from RoboEyes): tapped 'Dừng nghe' -> $ok3; scheduling 'Kết nối'")
                            extendVipSwitchGrace(3_600L)
                            schedulePostTtsReconnectRetries(reviveToken, 1_350L, 2_250L)
                        }
                    }, 950L)
                }
            }
            return true
        }

        private fun schedulePostTtsReconnectRetries(reviveToken: Long, firstDelayMs: Long, secondDelayMs: Long) {
            mainHandler.postDelayed({
                clickConnectDuringPostTtsRevive(reviveToken, "${firstDelayMs}ms")
            }, firstDelayMs)
            mainHandler.postDelayed({
                clickConnectDuringPostTtsRevive(reviveToken, "${secondDelayMs}ms")
            }, secondDelayMs)
        }

        private fun clickConnectDuringPostTtsRevive(reviveToken: Long, label: String): Boolean {
            if (lastPostTtsReviveTokenMs != reviveToken) return false
            val svc = instanceRef?.get() ?: return false
            return try {
                val root = svc.rootInActiveWindow ?: return false
                if (root.packageName?.toString() != MinaBridgeService.LILY_PKG) return false
                if (isNavigationDrawerOpen(root) || isSubPage(root) || isAssistantsListPage(root)) return false
                if (isLilyActivelyConnected(root)) {
                    Log.i(TAG, "Post-TTS revive($label): Lily already actively connected -> done")
                    vipSwitchActiveUntilMs = System.currentTimeMillis() + 800L
                    return true
                }
                val ok = clickConnectButton(svc, root)
                if (ok) {
                    Log.i(TAG, "Post-TTS revive($label): tapped 'Kết nối' -> Opus streaming restored")
                    vipSwitchActiveUntilMs = System.currentTimeMillis() + 1_400L
                }
                ok
            } catch (e: Throwable) {
                Log.w(TAG, "Post-TTS revive($label) warning: ${e.message}")
                false
            }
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
         * Tự động mở hộp thoại Tắt nguồn Android (`GLOBAL_ACTION_POWER_DIALOG`) và tự bấm nút "Tắt nguồn" / "Power off"
         * (kèm tự xác nhận bước 2 nếu Android hiện hộp thoại "OK / Tắt nguồn").
         * Hoạt động 100% không cần Root — dùng cho tính năng Tự tắt máy sau 10 phút không dùng hoặc pin yếu <= 8%.
         */
        fun performAutoSystemPowerOff(onResult: ((Boolean) -> Unit)? = null) {
            val svc = instanceRef?.get()
            if (svc == null) {
                Log.w(TAG, "performAutoSystemPowerOff: AccessibilityService not connected")
                onResult?.invoke(false)
                return
            }
            val opened = openSystemPowerDialog()
            if (!opened) {
                onResult?.invoke(false)
                return
            }
            val attempts = longArrayOf(850L, 1_650L, 2_500L)
            var clicked = false
            for ((idx, delayMs) in attempts.withIndex()) {
                mainHandler.postDelayed({
                    if (clicked) return@postDelayed
                    val ok = findAndClickPowerOffButton(svc, isConfirmStep = false)
                    if (ok) {
                        clicked = true
                        Log.i(TAG, "performAutoSystemPowerOff: clicked Power Off button at attempt #${idx + 1}")
                        // Kiểm tra thêm bước xác nhận 2 ("OK" / "Tắt nguồn") nếu ROM Android 8.1 hiện dialog xác nhận
                        mainHandler.postDelayed({
                            findAndClickPowerOffButton(svc, isConfirmStep = true)
                        }, 850L)
                        mainHandler.postDelayed({
                            findAndClickPowerOffButton(svc, isConfirmStep = true)
                        }, 1_650L)
                        onResult?.invoke(true)
                    } else if (idx == attempts.lastIndex) {
                        Log.w(TAG, "performAutoSystemPowerOff: could not find Power Off button in system dialog")
                        onResult?.invoke(false)
                    }
                }, delayMs)
            }
        }

        private fun collectAllWindowRoots(svc: AccessibilityService): List<AccessibilityNodeInfo> {
            val roots = ArrayList<AccessibilityNodeInfo>()
            try {
                val active = svc.rootInActiveWindow
                if (active != null) roots.add(active)
            } catch (_: Throwable) {
            }
            try {
                val wins = svc.windows
                if (wins != null) {
                    for (w in wins) {
                        val r = w.root ?: continue
                        if (roots.none { it == r }) roots.add(r)
                    }
                }
            } catch (_: Throwable) {
            }
            return roots
        }

        private fun findAndClickPowerOffButton(svc: AccessibilityService, isConfirmStep: Boolean): Boolean {
            val roots = collectAllWindowRoots(svc)
            val primaryTargets = listOf("tắt nguồn", "tat nguon", "power off", "shut down", "shutdown", "关机")
            val confirmTargets = listOf("ok", "đồng ý", "dong y", "xác nhận", "xac nhan", "tắt nguồn", "power off", "确定", "confirm")
            val excluded = listOf("khởi động", "khoi dong", "restart", "reboot", "chụp", "screenshot", "máy bay", "airplane", "hủy", "huỷ", "cancel", "khẩn cấp", "emergency")

            fun scan(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                if (node == null) return null
                val rawTxt = (node.text?.toString() ?: "").trim()
                val rawDesc = (node.contentDescription?.toString() ?: "").trim()
                val combined = "$rawTxt $rawDesc".trim().lowercase()
                if (combined.isNotEmpty() && excluded.none { combined.contains(it) }) {
                    val matched = if (!isConfirmStep) {
                        primaryTargets.any { combined.contains(it) }
                    } else {
                        confirmTargets.any { combined == it || combined.contains("tắt nguồn") || combined.contains("power off") }
                    }
                    if (matched) {
                        val pkg = node.packageName?.toString() ?: ""
                        // Tránh bấm nhầm nút trong chính app MinaLilyBridge
                        if (pkg != svc.packageName) {
                            return node
                        }
                    }
                }
                for (i in 0 until node.childCount) {
                    val found = scan(node.getChild(i))
                    if (found != null) return found
                }
                return null
            }

            for (root in roots) {
                val target = scan(root) ?: continue
                var clickable: AccessibilityNodeInfo? = target
                while (clickable != null && !clickable.isClickable) {
                    clickable = clickable.parent
                }
                val viaAction = if (clickable != null) {
                    try { clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK) } catch (_: Throwable) { false }
                } else {
                    false
                }
                if (viaAction) {
                    Log.i(TAG, "PowerDialog(${if (isConfirmStep) "confirm" else "primary"}) ACTION_CLICK -> '${target.text}'")
                    return true
                }
                val viaGesture = tapNodeBounds(svc, clickable ?: target, -1f, -1f)
                if (viaGesture) {
                    Log.i(TAG, "PowerDialog(${if (isConfirmStep) "confirm" else "primary"}) gesture tap -> '${target.text}'")
                    return true
                }
            }
            return false
        }

        /**
         * Đánh thức & tự phục hồi kết nối Lily VIP 100% khi gọi "Hi Thỏ Khờ / Thỏ Khờ ơi / Chào Thỏ Khờ":
         * 1. Nếu đang bận chuyển trợ lý VIP -> bỏ qua.
         * 2. Nếu đang mở trình đơn điều hướng (≡ Drawer) -> chạm chính xác "Cuộc trò chuyện" rồi bấm "Kết nối".
         * 3. Nếu đang ở màn hình phụ (Chọn trợ lý / Quản lý MCP / Cài đặt...) -> mở ≡ -> "Cuộc trò chuyện" -> "Kết nối".
         * 4. Nếu đang ở Chat Hub có nút "Kết nối" -> bấm bằng dispatchTap lên đúng Rect (fix Compose không nhận ACTION_CLICK).
         * 5. Nếu đang nghe / đang nói / đang kết nối thực sự (có "." hoặc "Đang lắng nghe"/"Đang nói"/"Đang kết nối") -> giữ nguyên!
         * 6. Nếu đang ở gương mặt ngủ "z z z" -> chạm nhẹ chính giữa (154, 120) và kiểm tra phục hồi nếu chuyển sang Lỗi kết nối.
         * 7. Nếu đang ở gương mặt Mắt Trắng Trống (Fp1 không có "." và không có "z") -> chỉ bấm nút "Đóng" đúng tọa độ Rect khi chắc chắn đang ở Fp1 -> ra Chat Hub -> bấm "Kết nối"!
         */
        fun wakeLilyIfSleeping(): Boolean {
            if (isVipSwitchInProgress()) {
                Log.d(TAG, "wakeLilyIfSleeping skipped: VIP switch in progress")
                return false
            }
            val svc = instanceRef?.get() ?: return false
            return try {
                val root = svc.rootInActiveWindow ?: return false
                if (root.packageName?.toString() != MinaBridgeService.LILY_PKG) return false

                // 1. Nếu đang bị kẹt ở ≡ Navigation Drawer -> quay ngay về "Cuộc trò chuyện" rồi Kết nối!
                if (isNavigationDrawerOpen(root)) {
                    val now = System.currentTimeMillis()
                    if (now - lastBlankRecoveryMs < 1500L) return false
                    lastBlankRecoveryMs = now
                    val tapped = tapNodeByExactText(svc, root, "Cuộc trò chuyện")
                        || dispatchTap(svc, 150f, 75f)
                    Log.i(TAG, "Lily stuck on ≡ drawer -> tapped 'Cuộc trò chuyện' ($tapped) then Kết nối")
                    mainHandler.postDelayed({ clickConnectIfOnChatHub() }, 500L)
                    mainHandler.postDelayed({ clickConnectIfOnChatHub() }, 1250L)
                    return tapped
                }

                // 2. Nếu đang ở Chat Hub có nút "Kết nối" -> bấm ngay bằng dispatchTap trên Rect!
                if (clickConnectButton(svc, root)) {
                    return true
                }

                // 3. Nếu thực sự đang kết nối / đang nghe / đang nói -> tuyệt đối không chạm tránh ngắt phiên!
                if (isLilyActivelyConnected(root)) {
                    return false
                }

                // 4. Nếu đang ở màn hình phụ khác (Chọn trợ lý, Cài đặt, Quản lý MCP...) -> quay về Cuộc trò chuyện
                if (isSubPage(root) || isAssistantsListPage(root)) {
                    val now = System.currentTimeMillis()
                    if (now - lastBlankRecoveryMs < 1800L) return false
                    lastBlankRecoveryMs = now
                    Log.i(TAG, "Lily on sub-page -> navigating back to Cuộc trò chuyện & Kết nối")
                    openDrawerFromSubPage(svc, root)
                    mainHandler.postDelayed({
                        val s2 = instanceRef?.get() ?: return@postDelayed
                        val r2 = safeRoot(s2) ?: return@postDelayed
                        if (isNavigationDrawerOpen(r2)) {
                            tapNodeByExactText(s2, r2, "Cuộc trò chuyện") || dispatchTap(s2, 150f, 75f)
                            mainHandler.postDelayed({ clickConnectIfOnChatHub() }, 550L)
                            mainHandler.postDelayed({ clickConnectIfOnChatHub() }, 1250L)
                        } else {
                            clickConnectIfOnChatHub()
                        }
                    }, 500L)
                    return true
                }

                // 5. Phát hiện trạng thái ngủ "z z z" trên gương mặt Lily -> chạm nhẹ giữa màn hình (154, 120)
                val zNodes = root.findAccessibilityNodeInfosByText("z") ?: emptyList()
                val sleepingZzz = zNodes.any { it.text?.toString()?.trim()?.equals("z", ignoreCase = true) == true }
                if (sleepingZzz) {
                    val now = System.currentTimeMillis()
                    if (now - lastBlankRecoveryMs < 1400L) return false
                    lastBlankRecoveryMs = now
                    val tapped = dispatchTap(svc, 154f, 120f) || clickFirstFullScreenNode(root)
                    Log.i(TAG, "Lily face in Zzz sleep -> dispatched center wake tap (154,120) -> $tapped")
                    mainHandler.postDelayed({
                        val s2 = instanceRef?.get() ?: return@postDelayed
                        val r2 = safeRoot(s2) ?: return@postDelayed
                        if (r2.packageName?.toString() != MinaBridgeService.LILY_PKG) return@postDelayed
                        if (isLilyActivelyConnected(r2)) return@postDelayed
                        if (clickConnectButton(s2, r2)) return@postDelayed
                    }, 950L)
                    return tapped
                }

                // 6. Phát hiện Gương mặt Mắt Trắng Trống (CHẮC CHẮN là Fp1 RoboEyes, KHÔNG phải Drawer/Chat Hub)
                if (isStrictRoboEyesFace(root)) {
                    val now = System.currentTimeMillis()
                    if (now - lastBlankRecoveryMs < 2200L) {
                        return false
                    }
                    lastBlankRecoveryMs = now
                    val closeNode = findNodeByContentDesc(root, "Đóng")
                    if (closeNode != null) {
                        val tappedX = tapNodeBounds(svc, closeNode, 29f, 29f)
                        Log.i(TAG, "Lily blank RoboEyes (Fp1) with Đóng visible -> tapped Đóng ($tappedX) then Kết nối")
                        mainHandler.postDelayed({ clickConnectIfOnChatHub() }, 550L)
                        mainHandler.postDelayed({ clickConnectIfOnChatHub() }, 1250L)
                        return tappedX
                    }
                    Log.i(TAG, "Lily blank RoboEyes (Fp1) -> tapping (154,120) then recovering via Chat Hub")
                    dispatchTap(svc, 154f, 120f)
                    mainHandler.postDelayed({
                        val s2 = instanceRef?.get() ?: return@postDelayed
                        val r2 = safeRoot(s2) ?: return@postDelayed
                        if (r2.packageName?.toString() != MinaBridgeService.LILY_PKG) return@postDelayed
                        if (isLilyActivelyConnected(r2)) {
                            Log.i(TAG, "Center tap woke Lily into active state -> done")
                            return@postDelayed
                        }
                        if (clickConnectButton(s2, r2)) return@postDelayed
                        if (isStrictRoboEyesFace(r2)) {
                            val close2 = findNodeByContentDesc(r2, "Đóng")
                            val tappedX = if (close2 != null) {
                                tapNodeBounds(s2, close2, 29f, 29f)
                            } else {
                                dispatchTap(s2, 29f, 29f)
                            }
                            Log.i(TAG, "Still blank Fp1 behind RoboEyes -> tapped Đóng ($tappedX) to exit to Chat Hub")
                            mainHandler.postDelayed({ clickConnectIfOnChatHub() }, 550L)
                            mainHandler.postDelayed({ clickConnectIfOnChatHub() }, 1250L)
                        }
                    }, 480L)
                    return true
                }
                false
            } catch (e: Throwable) {
                Log.w(TAG, "wakeLilyIfSleeping warning: ${e.message}")
                false
            }
        }

        /**
         * Chuyển đổi trực tiếp sang Trợ lý VIP thật trong "Danh sách trợ lý" của Lily VIP
         * (vd: "Lily mỏ hỗn", "Cấu hình chính", "Thầy Minh", "Cô Xuân", "Thầy Khang", "Bác sĩ Tuấn"...).
         */
        fun switchLilyVipAssistant(
            targetDisplayName: String,
            onDone: ((Boolean, String) -> Unit)? = null
        ) {
            extendVipSwitchGrace(9_000L)
            mainHandler.post {
                val svc = instanceRef?.get()
                if (svc == null) {
                    Log.w(TAG, "switchLilyVipAssistant($targetDisplayName): AccessibilityService not connected")
                    onDone?.invoke(false, "Chưa bật dịch vụ Trợ năng")
                    return@post
                }
                Log.i(TAG, "Starting VIP assistant switch -> '$targetDisplayName'")

                val curRoot = safeRoot(svc)
                if (curRoot?.packageName?.toString() != MinaBridgeService.LILY_PKG) {
                    try {
                        val li = svc.packageManager.getLaunchIntentForPackage(MinaBridgeService.LILY_PKG)
                        if (li != null) {
                            li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                            svc.startActivity(li)
                            markForeground(MinaBridgeService.LILY_PKG)
                        }
                    } catch (e: Throwable) {
                        Log.w(TAG, "Failed to foreground Lily: ${e.message}")
                    }
                    mainHandler.postDelayed({ stepEnsureAssistantsList(targetDisplayName, 0, onDone) }, 650L)
                } else {
                    stepEnsureAssistantsList(targetDisplayName, 0, onDone)
                }
            }
        }

        private fun stepEnsureAssistantsList(
            targetDisplayName: String,
            attempt: Int,
            onDone: ((Boolean, String) -> Unit)?
        ) {
            val svc = instanceRef?.get() ?: run {
                onDone?.invoke(false, "Mất kết nối Trợ năng")
                return
            }
            if (attempt > 6) {
                Log.w(TAG, "switchLilyVipAssistant: exceeded navigation attempts for '$targetDisplayName'")
                vipSwitchActiveUntilMs = System.currentTimeMillis() + 1000L
                onDone?.invoke(false, "Không mở được Danh sách trợ lý")
                return
            }
            val root = safeRoot(svc)
            if (root == null || root.packageName?.toString() != MinaBridgeService.LILY_PKG) {
                mainHandler.postDelayed({ stepEnsureAssistantsList(targetDisplayName, attempt + 1, onDone) }, 450L)
                return
            }

            // Đã ở màn hình "Chọn trợ lý" (kể cả khi tiêu đề đã cuộn khuất lên trên!) -> tìm và bấm thẻ nhân vật ngay!
            if (isAssistantsListPage(root)) {
                Log.i(TAG, "Reached 'Chọn trợ lý' -> searching for '$targetDisplayName'")
                stepFindAndTapAssistant(targetDisplayName, scrollUpAttempts = 0, scrollDownAttempts = 0, onDone = onDone)
                return
            }

            // Đang mở ≡ Navigation Drawer -> bấm "Danh sách trợ lý"
            if (isNavigationDrawerOpen(root)) {
                val tapped = tapNodeByExactText(svc, root, "Danh sách trợ lý")
                    || dispatchTap(svc, 150f, 111f)
                Log.i(TAG, "On ≡ drawer -> tapped 'Danh sách trợ lý' ($tapped)")
                mainHandler.postDelayed({ stepEnsureAssistantsList(targetDisplayName, attempt + 1, onDone) }, 850L)
                return
            }

            // Đang ở gương mặt RoboEyes (Fp1) -> thoát ra Chat Hub trước!
            if (isStrictRoboEyesFace(root)) {
                val closeNode = findNodeByContentDesc(root, "Đóng")
                if (closeNode != null) {
                    tapNodeBounds(svc, closeNode, 29f, 29f)
                    Log.i(TAG, "On RoboEyes (Fp1, Đóng visible) -> tapped Đóng to exit to Chat Hub")
                    mainHandler.postDelayed({ stepEnsureAssistantsList(targetDisplayName, attempt + 1, onDone) }, 480L)
                } else {
                    dispatchTap(svc, 154f, 120f)
                    Log.i(TAG, "On RoboEyes (Fp1, Đóng hidden) -> tapped center (154,120) to reveal Đóng")
                    mainHandler.postDelayed({
                        val s2 = instanceRef?.get() ?: return@postDelayed
                        val r2 = safeRoot(s2)
                        if (r2 != null && isStrictRoboEyesFace(r2)) {
                            val c2 = findNodeByContentDesc(r2, "Đóng")
                            if (c2 != null) tapNodeBounds(s2, c2, 29f, 29f) else dispatchTap(s2, 29f, 29f)
                            Log.i(TAG, "Tapped revealed Đóng on RoboEyes -> exiting to Chat Hub")
                        }
                        mainHandler.postDelayed({ stepEnsureAssistantsList(targetDisplayName, attempt + 1, onDone) }, 500L)
                    }, 360L)
                }
                return
            }

            // Đang ở Chat Hub hoặc trang con khác -> mở ≡ Drawer!
            openDrawerFromSubPage(svc, root)
            Log.i(TAG, "On Chat Hub / sub-page -> opening ≡ drawer (attempt=$attempt)")
            mainHandler.postDelayed({ stepEnsureAssistantsList(targetDisplayName, attempt + 1, onDone) }, 520L)
        }

        private fun stepFindAndTapAssistant(
            targetDisplayName: String,
            scrollUpAttempts: Int,
            scrollDownAttempts: Int,
            onDone: ((Boolean, String) -> Unit)?
        ) {
            val svc = instanceRef?.get() ?: run {
                onDone?.invoke(false, "Mất kết nối Trợ năng")
                return
            }
            val root = safeRoot(svc)
            if (root == null || root.packageName?.toString() != MinaBridgeService.LILY_PKG) {
                vipSwitchActiveUntilMs = System.currentTimeMillis() + 1000L
                onDone?.invoke(false, "Lily không còn ở tiền cảnh")
                return
            }
            if (!isAssistantsListPage(root)) {
                if (isLilyActivelyConnected(root)) {
                    vipSwitchActiveUntilMs = System.currentTimeMillis() + 2500L
                    onDone?.invoke(true, "Đã kết nối $targetDisplayName")
                    return
                }
                if (scrollUpAttempts == 0 && scrollDownAttempts == 0) {
                    stepEnsureAssistantsList(targetDisplayName, 3, onDone)
                    return
                }
                vipSwitchActiveUntilMs = System.currentTimeMillis() + 1000L
                onDone?.invoke(false, "Rời khỏi màn hình Chọn trợ lý")
                return
            }

            val match = findAssistantCardNode(root, targetDisplayName)
            if (match != null) {
                val rect = Rect()
                match.getBoundsInScreen(rect)
                if (!rect.isEmpty && rect.bottom > 48 && rect.top < 232) {
                    val cx = rect.centerX().toFloat().coerceIn(36f, 295f)
                    val cy = rect.centerY().toFloat().coerceIn(50f, 226f)
                    val ok = dispatchTap(svc, cx, cy)
                    Log.i(TAG, "VIP switch HIT '$targetDisplayName' bounds=$rect -> dispatchTap($cx, $cy) -> $ok")
                    vipSwitchActiveUntilMs = System.currentTimeMillis() + 2_800L

                    // Nếu thẻ vừa bấm vốn đã là hồ sơ ĐANG CHỌN, Lily sẽ đứng yên trên 'Chọn trợ lý'
                    // -> sau 950ms kiểm tra: nếu vẫn ở 'Chọn trợ lý' thì tự quay về 'Cuộc trò chuyện' và bấm 'Kết nối'!
                    mainHandler.postDelayed({
                        val s2 = instanceRef?.get() ?: return@postDelayed
                        val r2 = safeRoot(s2) ?: return@postDelayed
                        if (r2.packageName?.toString() == MinaBridgeService.LILY_PKG && isAssistantsListPage(r2)) {
                            Log.i(TAG, "'$targetDisplayName' was already selected -> returning to Cuộc trò chuyện & Kết nối")
                            openDrawerFromSubPage(s2, r2)
                            mainHandler.postDelayed({
                                val s3 = instanceRef?.get() ?: return@postDelayed
                                val r3 = safeRoot(s3) ?: return@postDelayed
                                if (isNavigationDrawerOpen(r3)) {
                                    tapNodeByExactText(s3, r3, "Cuộc trò chuyện") || dispatchTap(s3, 150f, 75f)
                                    mainHandler.postDelayed({
                                        val s4 = instanceRef?.get() ?: return@postDelayed
                                        val r4 = safeRoot(s4) ?: return@postDelayed
                                        if (!isLilyActivelyConnected(r4)) {
                                            clickConnectButton(s4, r4)
                                        }
                                    }, 550L)
                                }
                            }, 480L)
                        }
                    }, 950L)

                    onDone?.invoke(ok, "Đã chuyển sang $targetDisplayName")
                    return
                }
            }

            // Nếu tiêu đề "Chọn trợ lý" chưa thấy (danh sách đã bị Lily tự cuộn xuống giữa) -> CUỘN LÊN ĐẦU trước!
            // Nhờ vậy "Cấu hình chính" (Hàng 1) LUÔN được tìm thấy trong 1 nhịp vuốt!
            val headerVisible = hasExactTextNode(root, "Chọn trợ lý")
            if (!headerVisible && scrollUpAttempts < 3 && scrollDownAttempts == 0) {
                Log.i(TAG, "Scrolling 'Chọn trợ lý' UP to top to locate '$targetDisplayName' (up=${scrollUpAttempts + 1}/3)")
                dispatchSwipe(svc, 165f, 65f, 165f, 215f, 260L)
                mainHandler.postDelayed({
                    stepFindAndTapAssistant(targetDisplayName, scrollUpAttempts + 1, scrollDownAttempts, onDone)
                }, 550L)
                return
            }

            if (scrollDownAttempts >= 5) {
                Log.w(TAG, "VIP assistant '$targetDisplayName' not found after scrolling")
                vipSwitchActiveUntilMs = System.currentTimeMillis() + 1000L
                onDone?.invoke(false, "Không tìm thấy $targetDisplayName trong Danh sách trợ lý")
                return
            }

            Log.i(TAG, "Scrolling 'Chọn trợ lý' DOWN to locate '$targetDisplayName' (down=${scrollDownAttempts + 1}/5)")
            dispatchSwipe(svc, 165f, 210f, 165f, 65f, 280L)
            mainHandler.postDelayed({
                stepFindAndTapAssistant(targetDisplayName, scrollUpAttempts, scrollDownAttempts + 1, onDone)
            }, 580L)
        }

        private fun safeRoot(svc: AccessibilityService): AccessibilityNodeInfo? {
            return try {
                svc.rootInActiveWindow
            } catch (_: Throwable) {
                null
            }
        }

        private fun openDrawerFromSubPage(svc: AccessibilityService, root: AccessibilityNodeInfo) {
            val menuNode = findTopLeftClickableNode(root)
            if (menuNode != null) {
                val r = Rect()
                menuNode.getBoundsInScreen(r)
                if (!r.isEmpty) {
                    dispatchTap(svc, r.centerX().toFloat(), r.centerY().toFloat())
                    return
                }
            }
            dispatchTap(svc, 34f, 21f)
        }

        private fun findTopLeftClickableNode(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.isClickable) {
                val r = Rect()
                node.getBoundsInScreen(r)
                if (!r.isEmpty && r.left in 0..48 && r.top in 0..44 && r.width() <= 60 && r.height() <= 60) {
                    return node
                }
            }
            for (i in 0 until node.childCount) {
                val found = findTopLeftClickableNode(node.getChild(i))
                if (found != null) return found
            }
            return null
        }

        private fun clickConnectIfOnChatHub(): Boolean {
            if (isVipSwitchInProgress()) return false
            val svc = instanceRef?.get() ?: return false
            return try {
                val root = svc.rootInActiveWindow ?: return false
                if (root.packageName?.toString() != MinaBridgeService.LILY_PKG) return false
                if (isLilyActivelyConnected(root)) return false
                clickConnectButton(svc, root)
            } catch (_: Throwable) {
                false
            }
        }

        private fun clickConnectButton(svc: AccessibilityService, root: AccessibilityNodeInfo): Boolean {
            val connectNode = findNodeByExactText(root, "Kết nối") ?: return false
            val rect = Rect()
            connectNode.getBoundsInScreen(rect)
            if (!rect.isEmpty) {
                val cx = rect.centerX().toFloat()
                val cy = rect.centerY().toFloat()
                val ok = dispatchTap(svc, cx, cy)
                Log.i(TAG, "Clicked Lily 'Kết nối' via dispatchTap($cx, $cy) bounds=$rect -> $ok")
                if (ok) return true
            }
            var cur: AccessibilityNodeInfo? = connectNode
            while (cur != null) {
                if (cur.isClickable) {
                    val ok = cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    Log.i(TAG, "Clicked Lily 'Kết nối' via fallback ACTION_CLICK -> $ok")
                    return ok
                }
                cur = cur.parent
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

        private fun isNavigationDrawerOpen(root: AccessibilityNodeInfo): Boolean {
            if (hasContentDesc(root, "Đóng trình đơn điều hướng")) return true
            return hasAnyTextContaining(root, listOf("Lily - Trợ lý AI", "Danh sách trợ lý", "Kỹ năng tác nhân"))
        }

        private fun isAssistantsListPage(root: AccessibilityNodeInfo): Boolean {
            if (isNavigationDrawerOpen(root)) return false
            if (hasClassName(root, "Fp1")) return false
            if (hasExactTextNode(root, "Chọn trợ lý")) return true
            // Nếu tiêu đề "Chọn trợ lý" đã cuộn lên trên, vẫn nhận diện chắc chắn qua lưới thẻ trợ lý (không có nút Kết nối / RoboEyes)
            if (hasExactTextNode(root, "Kết nối") || hasExactTextNode(root, "Dừng nghe") || hasContentDesc(root, "RoboEyes")) {
                return false
            }
            return hasAnyTextContaining(root, ASSISTANT_CARD_MARKERS)
        }

        private fun isSubPage(root: AccessibilityNodeInfo): Boolean {
            if (isNavigationDrawerOpen(root)) return false
            return hasAnyTextContaining(
                root,
                listOf("Chọn trợ lý", "Cài đặt", "Quản lý MCP", "Quản lý kỹ năng", "Tùy chỉnh cuộc trò chuyện", "Quản lý thiết bị")
            )
        }

        private fun isStrictRoboEyesFace(root: AccessibilityNodeInfo): Boolean {
            if (isNavigationDrawerOpen(root) || isSubPage(root)) return false
            if (hasExactTextNode(root, "Kết nối")) return false
            return hasClassName(root, "Fp1")
        }

        private fun findAssistantCardNode(node: AccessibilityNodeInfo?, targetName: String): AccessibilityNodeInfo? {
            if (node == null) return null
            val t = node.text?.toString()?.trim() ?: ""
            val d = node.contentDescription?.toString()?.trim() ?: ""
            val matched = t.equals(targetName, ignoreCase = true) ||
                d.equals(targetName, ignoreCase = true) ||
                (t.isNotEmpty() && t.contains(targetName, ignoreCase = true))
            if (matched) {
                var cur: AccessibilityNodeInfo? = node
                while (cur != null) {
                    if (cur.isClickable) return cur
                    cur = cur.parent
                }
                return node
            }
            for (i in 0 until node.childCount) {
                val found = findAssistantCardNode(node.getChild(i), targetName)
                if (found != null) return found
            }
            return null
        }

        private fun tapNodeByExactText(svc: AccessibilityService, root: AccessibilityNodeInfo, target: String): Boolean {
            val n = findNodeByExactText(root, target) ?: return false
            return tapNodeBounds(svc, n, -1f, -1f)
        }

        private fun tapNodeBounds(
            svc: AccessibilityService,
            node: AccessibilityNodeInfo,
            fallbackX: Float,
            fallbackY: Float
        ): Boolean {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            if (!rect.isEmpty) {
                return dispatchTap(svc, rect.centerX().toFloat(), rect.centerY().toFloat())
            }
            if (fallbackX >= 0f && fallbackY >= 0f) {
                return dispatchTap(svc, fallbackX, fallbackY)
            }
            return false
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

        private fun dispatchSwipe(
            svc: AccessibilityService,
            x1: Float,
            y1: Float,
            x2: Float,
            y2: Float,
            durationMs: Long
        ): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
            return try {
                val path = Path().apply {
                    moveTo(x1, y1)
                    lineTo(x2, y2)
                }
                val gesture = GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(120L, 600L)))
                    .build()
                svc.dispatchGesture(gesture, null, null)
            } catch (e: Throwable) {
                Log.w(TAG, "dispatchSwipe($x1,$y1->$x2,$y2) failed: ${e.message}")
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

        private fun hasExactTextNode(node: AccessibilityNodeInfo?, target: String): Boolean {
            return findNodeByExactText(node, target) != null
        }

        private fun findNodeByExactText(node: AccessibilityNodeInfo?, target: String): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.text?.toString()?.trim()?.equals(target, ignoreCase = true) == true) return node
            for (i in 0 until node.childCount) {
                val found = findNodeByExactText(node.getChild(i), target)
                if (found != null) return found
            }
            return null
        }

        private fun hasContentDesc(node: AccessibilityNodeInfo?, target: String): Boolean {
            return findNodeByContentDesc(node, target) != null
        }

        private fun findNodeByContentDesc(node: AccessibilityNodeInfo?, target: String): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.contentDescription?.toString()?.trim()?.equals(target, ignoreCase = true) == true) return node
            for (i in 0 until node.childCount) {
                val found = findNodeByContentDesc(node.getChild(i), target)
                if (found != null) return found
            }
            return null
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

            val inLily = (currentForegroundPkg == MinaBridgeService.LILY_PKG) || LilyHomeActivity.isSleepFaceActive
            if (inLily) {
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
        Log.i(TAG, "MinaPowerAccessibilityService connected (KeyFilter + PowerDialog + VIP Switcher + ZombieHeal active)")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg.isBlank() || pkg == "com.android.systemui" || pkg == "android") return
        val cls = event.className?.toString() ?: ""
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
