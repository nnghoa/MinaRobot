package com.mtc.minalilybridge

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Máy chủ MCP nội bộ siêu nhẹ (JSON-RPC 2.0 + HTTP Truy vấn trên 127.0.0.1:8765)
 * Cung cấp 18 Gia sư AI (/tutor), Kho Nhạc Nền không mở YouTube (/music), Nguồn & Tiết kiệm pin (/power),
 * Điều khiển bánh xe/servo Visbot ROSA (/robot) cho Lily VIP.
 */
class MinaLocalMcpServer(
    private val appContext: Context,
    val musicLibrary: MinaMusicLibrary,
    private val onPowerSave: () -> String,
    private val onScreenOff: () -> String,
    private val onPowerOff: () -> String,
    private val onSetBrightness: (Int) -> String = { "OK" },
    private val onAutoShutdownNow: (String, Int) -> String = { _, _ -> "OK" },
    private val onCancelAutoShutdown: () -> String = { "OK" }
) {
    companion object {
        private const val TAG = "MinaLocalMcp"
        const val PORT = 8765

        private val VOV_STREAMS = mapOf(
            "vov1" to Pair("Đài VOV1 Thời sự", "https://str.vov.gov.vn/vovlive/vov1vov5Vietnamese.sdp_aac/playlist.m3u8"),
            "vov2" to Pair("Đài VOV2 Văn hóa & Đời sống", "https://str.vov.gov.vn/vovlive/vov2.sdp_aac/playlist.m3u8"),
            "vov3" to Pair("Đài VOV3 Âm nhạc", "https://str.vov.gov.vn/vovlive/vov3.sdp_aac/playlist.m3u8"),
            "vovgt_hcm" to Pair("VOV Giao thông TP.HCM", "https://play.vovgiaothong.vn/live/gthcm/playlist.m3u8"),
            "vovgt_hn" to Pair("VOV Giao thông Hà Nội", "https://play.vovgiaothong.vn/live/gthn/playlist.m3u8")
        )
    }

    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    val currentRadioTitle: String
        get() = musicLibrary.currentTitle

    @Volatile
    var lastHttpRequest: String = "Chưa có yêu cầu nào"
        private set

    fun start() {
        if (running.getAndSet(true)) return
        Thread({
            try {
                val srv = ServerSocket(PORT, 16, InetAddress.getByName("127.0.0.1"))
                serverSocket = srv
                Log.i(TAG, "MinaLocalMcpServer started at http://127.0.0.1:$PORT/mcp")
                while (running.get()) {
                    val client = srv.accept()
                    pool.execute {
                        try {
                            handleClient(client)
                        } catch (e: Throwable) {
                            Log.w(TAG, "HTTP client closed/error: ${e.message}")
                        }
                    }
                }
            } catch (e: Throwable) {
                if (running.get()) {
                    Log.e(TAG, "Server loop error: ${e.message}")
                }
            }
        }, "MinaMcpAccept").start()
    }

    fun stop() {
        running.set(false)
        stopRadio()
        try {
            serverSocket?.close()
        } catch (_: Throwable) {
        }
        serverSocket = null
    }

    fun playRadio(channelKey: String): String {
        val key = channelKey.trim().lowercase()
        val entry = VOV_STREAMS[key] ?: VOV_STREAMS["vov3"]!!
        return musicLibrary.playSingleStream(entry.second, entry.first, "Radio VOV", duckForTtsMs = 1800L)
    }

    fun stopRadio(): String {
        return musicLibrary.stop()
    }

    private fun readHttpLine(input: BufferedInputStream): String? {
        val baos = ByteArrayOutputStream(128)
        var gotAny = false
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (gotAny) baos.toString("UTF-8") else null
            }
            gotAny = true
            if (b == '\n'.code) break
            if (b != '\r'.code) baos.write(b)
            if (baos.size() > 16384) break
        }
        return baos.toString("UTF-8")
    }

    private fun handleClient(socket: Socket) {
        socket.use { sock ->
            sock.soTimeout = 10000
            val input = BufferedInputStream(sock.getInputStream())
            val out = sock.getOutputStream()

            val requestLine = readHttpLine(input) ?: return
            val parts = requestLine.split(" ")
            val method = parts.getOrNull(0)?.uppercase() ?: "GET"
            val path = parts.getOrNull(1) ?: "/"

            var contentLength = 0
            while (true) {
                val hdr = readHttpLine(input) ?: break
                if (hdr.isEmpty()) break
                if (hdr.lowercase().startsWith("content-length:")) {
                    contentLength = hdr.substringAfter(":").trim().toIntOrNull() ?: 0
                }
            }

            if (method == "OPTIONS") {
                writeHttpResponse(out, 200, "application/json", "")
                return
            }

            val route = path.substringBefore("?")
            val q = parseQuery(path.substringAfter("?", ""))
            val bodyStr = if (contentLength > 0) {
                val targetBytes = contentLength.coerceIn(0, 262144)
                val bodyBytes = ByteArray(targetBytes)
                var totalRead = 0
                while (totalRead < targetBytes) {
                    val n = input.read(bodyBytes, totalRead, targetBytes - totalRead)
                    if (n <= 0) break
                    totalRead += n
                }
                String(bodyBytes, 0, totalRead, StandardCharsets.UTF_8).trim()
            } else {
                ""
            }

            if (route != "/" && route != "/audio_diag" && route != "/play_local" && route != "/audio_param") {
                lastHttpRequest = "$method $path" + if (bodyStr.isNotEmpty()) " | body=${bodyStr.take(120)}" else ""
                Log.i(TAG, "HTTP $lastHttpRequest")
            }

            // 1. Endpoint HTTP Truy vấn / RSS cho Lily v3.1.2 (18 Gia sư & Điều khiển Robot)
            if (route == "/vip" || route.startsWith("/vip/")) {
                val pathTarget = if (route.startsWith("/vip/")) {
                    URLDecoder.decode(route.removePrefix("/vip/"), "UTF-8").trim('/')
                } else ""
                val replyText = handleHttpVipSwitchQuery(pathTarget, q, bodyStr)
                writeHttpResponse(out, 200, "text/plain; charset=utf-8", replyText)
                return
            }
            if (route == "/tutor" || route.startsWith("/tutor/")) {
                val pathSlug = if (route.startsWith("/tutor/")) {
                    URLDecoder.decode(route.removePrefix("/tutor/"), "UTF-8").trim('/')
                } else ""
                val replyText = handleHttpTutorQuery(pathSlug, q, bodyStr)
                writeHttpResponse(out, 200, "text/plain; charset=utf-8", replyText)
                return
            }
            if (route == "/tutors") {
                val active = MinaTutorCatalog.getActive(appContext)
                writeHttpResponse(out, 200, "text/plain; charset=utf-8", MinaTutorCatalog.buildDirectoryText(active.id))
                return
            }
            if (route == "/tutor.rss" || route == "/rss") {
                writeHttpResponse(out, 200, "application/rss+xml; charset=utf-8", buildTutorRssXml())
                return
            }
            if (route == "/robot" || route.startsWith("/robot/")) {
                val pathCmd = if (route.startsWith("/robot/")) {
                    URLDecoder.decode(route.removePrefix("/robot/"), "UTF-8").trim('/')
                } else ""
                val replyText = handleHttpRobotQuery(pathCmd, q, bodyStr)
                writeHttpResponse(out, 200, "text/plain; charset=utf-8", replyText)
                return
            }
            if (route == "/music" || route.startsWith("/music/")) {
                val pathQuery = if (route.startsWith("/music/")) {
                    URLDecoder.decode(route.removePrefix("/music/"), "UTF-8").trim('/')
                } else ""
                if (pathQuery == "genres") {
                    val arr = JSONArray()
                    for (c in MinaMusicLibrary.categories) {
                        arr.put(
                            JSONObject()
                                .put("id", c.id)
                                .put("name", c.name)
                                .put("subtitle", c.subtitle)
                                .put("liveCount", c.liveStreams.size)
                                .put("archiveCount", c.archiveIds.size)
                        )
                    }
                    writeHttpResponse(out, 200, "application/json; charset=utf-8", arr.toString(2))
                    return
                }
                val replyText = handleHttpMusicQuery(pathQuery, q, bodyStr)
                writeHttpResponse(out, 200, "text/plain; charset=utf-8", replyText)
                return
            }
            if (route == "/skill/mina-music.zip") {
                val zipBytes = buildMinaMusicAgentSkillZip()
                writeBinaryResponse(out, 200, "application/zip", zipBytes)
                return
            }
            if (route == "/skill/tho-kho-identity.zip") {
                val zipBytes = buildThoKhoIdentityAgentSkillZip()
                writeBinaryResponse(out, 200, "application/zip", zipBytes)
                return
            }
            if (route == "/power" || route.startsWith("/power/")) {
                val pathCmd = if (route.startsWith("/power/")) {
                    URLDecoder.decode(route.removePrefix("/power/"), "UTF-8").trim('/')
                } else ""
                val replyText = handleHttpPowerQuery(pathCmd, q, bodyStr)
                writeHttpResponse(out, 200, "text/plain; charset=utf-8", replyText)
                return
            }

            if (method == "GET") {
                when (route) {
                    "/audio_diag" -> {
                        val report = runAudioDiagnostics(q["keep_yield"] == "1")
                        writeHttpResponse(out, 200, "application/json; charset=utf-8", report.toString(2))
                        return
                    }
                    "/record_wav" -> {
                        val src = q["source"]?.toIntOrNull() ?: MediaRecorder.AudioSource.MIC
                        val stereo = (q["stereo"] ?: "1") == "1"
                        val rate = (q["rate"]?.toIntOrNull() ?: 16000).coerceIn(8000, 48000)
                        val ms = (q["ms"]?.toIntOrNull() ?: 3000).coerceIn(300, 8000)
                        val hal = q["hal"] ?: ""
                        val wavBytes = captureWavBytes(src, stereo, rate, ms, hal, q["keep_yield"] == "1")
                        writeBinaryResponse(out, 200, "audio/wav", wavBytes)
                        return
                    }
                    "/audio_param" -> {
                        val res = handleAudioParam(q)
                        writeHttpResponse(out, 200, "application/json; charset=utf-8", res.toString(2))
                        return
                    }
                    "/play_local" -> {
                        val res = handlePlayLocal(q)
                        writeHttpResponse(out, 200, "application/json; charset=utf-8", res.toString(2))
                        return
                    }
                    "/decode_phonemes" -> {
                        val res = handleDecodePhonemes(q)
                        writeHttpResponse(out, 200, "application/json; charset=utf-8", res.toString(2))
                        return
                    }
                    "/learn_wake" -> {
                        val res = handleLearnWake(q)
                        writeHttpResponse(out, 200, "application/json; charset=utf-8", res.toString(2))
                        return
                    }
                    "/keywords" -> {
                        val f = MinaBridgeService.getKeywordsFile(appContext)
                        val txt = if (f.exists()) f.readText(StandardCharsets.UTF_8) else ""
                        writeHttpResponse(out, 200, "text/plain; charset=utf-8", txt)
                        return
                    }
                    "/persona" -> {
                        val active = MinaTutorCatalog.getActive(appContext)
                        writeHttpResponse(out, 200, "text/plain; charset=utf-8", MinaTutorCatalog.buildRoleInstruction(active, switchedByVoice = false))
                        return
                    }
                    else -> {
                        val activeTutor = MinaTutorCatalog.getActive(appContext)
                        val prefs = appContext.getSharedPreferences(MinaBridgeService.PREFS_NAME, Context.MODE_PRIVATE)
                        val wm = appContext.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                        @Suppress("DEPRECATION")
                        val wInfo = try { wm?.connectionInfo } catch (_: Throwable) { null }
                        val info = JSONObject()
                            .put("status", "ok")
                            .put("service", "MinaLilyBridge")
                            .put("version", "1.4.1")
                            .put("robotName", MinaTutorCatalog.ROBOT_NAME)
                            .put("ownerName", MinaTutorCatalog.OWNER_NAME)
                            .put("mcpEndpoint", "http://127.0.0.1:$PORT/mcp")
                            .put("personaEndpoint", "http://127.0.0.1:$PORT/persona")
                            .put("tutorEndpoint", "http://127.0.0.1:$PORT/tutor")
                            .put("vipEndpoint", "http://127.0.0.1:$PORT/vip")
                            .put("musicEndpoint", "http://127.0.0.1:$PORT/music")
                            .put("powerEndpoint", "http://127.0.0.1:$PORT/power")
                            .put("robotEndpoint", "http://127.0.0.1:$PORT/robot")
                            .put("activeTutorId", activeTutor.id)
                            .put("activeTutorName", activeTutor.name)
                            .put("state", MinaBridgeService.currentState)
                            .put("detail", MinaBridgeService.statusDetail)
                            .put("kwsEnabled", prefs.getBoolean(MinaBridgeService.KEY_ENABLED, true))
                            .put("micRoute", prefs.getInt(MinaBridgeService.KEY_MIC_ROUTE, 2))
                            .put("swGainX10", prefs.getInt(MinaBridgeService.KEY_SW_GAIN_X10, 15))
                            .put("kwsScore", prefs.getFloat(MinaBridgeService.KEY_SCORE, 2.6f).toDouble())
                            .put("kwsThreshold", prefs.getFloat(MinaBridgeService.KEY_THRESHOLD, 0.065f).toDouble())
                            .put("lastPeak", MinaBridgeService.lastPeakLevel)
                            .put("noiseFloor", MinaBridgeService.lastNoiseFloor)
                            .put("gateOpen", MinaBridgeService.isAudioGateOpen)
                            .put("lastTrigger", MinaBridgeService.lastTriggerInfo)
                            .put("lastHttpRequest", lastHttpRequest)
                            .put("radioPlaying", currentRadioTitle)
                            .put("musicGenre", musicLibrary.currentGenre)
                            .put("musicGenresCount", MinaMusicLibrary.categories.size)
                            .put("powerDialogReady", MinaPowerAccessibilityService.isConnected())
                            .put("brightnessPercent", prefs.getInt(MinaBridgeService.KEY_BRIGHTNESS_PERCENT, MinaBridgeService.DEFAULT_BRIGHTNESS_PERCENT))
                            .put("canWriteSettings", Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.System.canWrite(appContext))
                            .put("autoShutdownMinutes", prefs.getInt(MinaBridgeService.KEY_AUTO_SHUTDOWN_MINUTES, MinaBridgeService.DEFAULT_AUTO_SHUTDOWN_MINUTES))
                            .put("autoShutdownOnlyOnBattery", prefs.getBoolean(MinaBridgeService.KEY_AUTO_SHUTDOWN_ONLY_BATTERY, true))
                            .put("autoScreenOffSec", prefs.getInt(MinaBridgeService.KEY_AUTO_SCREEN_OFF_SEC, MinaBridgeService.DEFAULT_AUTO_SCREEN_OFF_SEC))
                            .put("lowBatteryShutdownPct", prefs.getInt(MinaBridgeService.KEY_LOW_BATTERY_SHUTDOWN_PCT, MinaBridgeService.DEFAULT_LOW_BATTERY_SHUTDOWN_PCT))
                            .put("idleSeconds", MinaBridgeService.lastIdleSeconds)
                            .put("sleepFaceDimmed", MinaBridgeService.isSleepFaceDimmed)
                            .put("blackoutVisible", MinaBridgeService.isBlackoutVisible)
                            .put("autoShutdownCountdownVisible", MinaBridgeService.isAutoShutdownCountdownVisible)
                            .put("quietSleepSec", prefs.getInt(MinaBridgeService.KEY_QUIET_SLEEP_SEC, MinaBridgeService.DEFAULT_QUIET_SLEEP_SEC))
                            .put("suppressedNoiseCount", MinaBridgeService.suppressedNoiseCount)
                            .put("wifiHighPerfLocked", MinaBridgeService.wifiHighPerfLocked)
                            .put("wifiSsid", wInfo?.ssid?.trim('"') ?: "")
                            .put("wifiBssid", wInfo?.bssid ?: "")
                            .put("wifiRssi", wInfo?.rssi ?: 0)
                            .put("wifiLinkMbps", wInfo?.linkSpeed ?: 0)
                            .put("lilyWsState", MinaBridgeService.lilyWsState)
                            .put("lilyTxQueueBytes", MinaBridgeService.lilyTxQueueBytes)
                            .put("lilyWsRto", MinaBridgeService.lilyWsRto)
                            .put("lilyTxRateBps", MinaBridgeService.lilyTxRateBps)
                            .put("lilyPostTtsReviveCount", MinaBridgeService.lilyPostTtsReviveCount)
                        writeHttpResponse(out, 200, "application/json; charset=utf-8", info.toString())
                        return
                    }
                }
            }

            if (method == "POST" && route == "/keywords") {
                val f = MinaBridgeService.getKeywordsFile(appContext)
                f.writeText(bodyStr.trim() + "\n", StandardCharsets.UTF_8)
                val svc = Intent(appContext, MinaBridgeService::class.java).setAction(MinaBridgeService.ACTION_RELOAD_CONFIG)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    appContext.startForegroundService(svc)
                } else {
                    appContext.startService(svc)
                }
                val lineCount = bodyStr.trim().lines().count { it.isNotBlank() }
                writeHttpResponse(out, 200, "application/json; charset=utf-8", """{"ok":true,"lines":$lineCount,"reloading":true}""")
                return
            }

            if (bodyStr.isEmpty() || !route.startsWith("/mcp")) {
                writeHttpResponse(out, 400, "application/json", """{"error":"Invalid MCP request"}""")
                return
            }

            val rpc = JSONObject(bodyStr)
            val reply = handleJsonRpc(rpc)
            if (reply == null) {
                writeHttpResponse(out, 202, "application/json", "")
            } else {
                writeHttpResponse(out, 200, "application/json; charset=utf-8", reply.toString())
            }
        }
    }

    private fun extractQueryParam(q: Map<String, String>, bodyStr: String, preferredKeys: List<String>): String {
        val ignoredMetaKeys = setOf(
            "mac", "uuid", "dcode", "useragent", "platform", "ver", "versioncode",
            "ts", "timestamp", "device_id", "client_id", "token", "lang"
        )
        for (k in preferredKeys) {
            q[k]?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        q.entries.firstOrNull { (k, v) ->
            k.lowercase() !in ignoredMetaKeys && v.isNotBlank()
        }?.value?.trim()?.let { return it }
        if (bodyStr.isNotEmpty()) {
            try {
                val obj = JSONObject(bodyStr)
                for (k in preferredKeys) {
                    obj.optString(k, "").trim().takeIf { it.isNotEmpty() }?.let { return it }
                }
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    if (k.lowercase() in ignoredMetaKeys) continue
                    val v = obj.optString(k, "").trim()
                    if (v.isNotEmpty()) return v
                }
            } catch (_: Throwable) {
                if (!bodyStr.startsWith("{")) return bodyStr.trim()
            }
        }
        return ""
    }

    private fun notifyUiChanged() {
        appContext.sendBroadcast(
            Intent(MinaBridgeService.ACTION_UI_UPDATE).setPackage(appContext.packageName)
        )
    }

    private fun resolveVipAssistantTarget(rawQuery: String): Pair<String, String> {
        val norm = MinaTutorCatalog.normalize(rawQuery)
        return when {
            norm.contains("mo hon") || norm == "mohon" || norm.contains("lem linh") ->
                Pair("Lily mỏ hỗn", "mo_hon")
            norm.isEmpty() || norm.contains("tho kho") || norm.contains("cau hinh chinh") ||
                norm == "chinh" || norm == "reset" || norm == "mac dinh" || norm == "ve chinh" ->
                Pair("Cấu hình chính", "tro_ly_chinh")
            norm.contains("than thien") -> Pair("Lily thân thiện", "tro_ly_chinh")
            norm.contains("nam minh") -> Pair("Nam Minh", "ban_dong_hanh")
            norm.contains("tieng anh") || norm == "anh" || norm.contains("minh") ->
                Pair("Thầy Minh", "gia_su_tieng_anh")
            norm.contains("vat ly") || norm == "ly" || norm.contains("hung") ->
                Pair("Thầy Hùng", "gia_su_vat_ly")
            norm.contains("ngu van") || norm == "van" || norm.contains("xuan") ->
                Pair("Cô Xuân", "gia_su_van")
            norm.contains("lich su") || norm == "su" || norm.contains("khoa") ->
                Pair("Thầy Khoa", "gia_su_su_dia")
            norm.contains("dia ly") || norm == "dia" || norm.contains("trung") ->
                Pair("Thầy Trung", "gia_su_su_dia")
            norm.contains("am nhac") || norm.contains("duy") ->
                Pair("Thầy Duy", "ban_tam_su")
            norm.contains("tieng han") || norm == "han" || norm.contains("kim") ->
                Pair("Cô Kim", "gia_su_tieng_han")
            norm.contains("toan thpt") || norm.contains("phong") ->
                Pair("Thầy Phong", "gia_su_toan")
            norm.contains("toan") || norm.contains("khang") ->
                Pair("Thầy Khang", "gia_su_toan")
            norm.contains("hoa") || norm.contains("toan hoa") ->
                Pair("Thầy Toàn", "gia_su_hoa_hoc")
            norm.contains("sinh") || norm.contains("hai") ->
                Pair("Thầy Hải", "gia_su_sinh_hoc")
            norm.contains("tin") || norm.contains("lap trinh") || norm.contains("kien") ->
                Pair("Trung Kiên", "gia_su_tin_hoc")
            norm.contains("bac si") || norm.contains("tuan") ->
                Pair("Bác sĩ Tuấn", "bac_si_tuan")
            else -> Pair(rawQuery.trim(), "")
        }
    }

    private fun handleHttpVipSwitchQuery(pathTarget: String, q: Map<String, String>, bodyStr: String): String {
        val raw = pathTarget.ifBlank {
            extractQueryParam(q, bodyStr, listOf("target", "assistant", "voice", "name", "q", "query", "text"))
        }
        val (displayName, tutorId) = resolveVipAssistantTarget(raw)
        if (tutorId.isNotEmpty()) {
            MinaTutorCatalog.setActive(appContext, tutorId)
            notifyUiChanged()
        }
        val delayMs = (q["delay"]?.toLongOrNull() ?: 1200L).coerceIn(0L, 4000L)

        // Nhường Mic 5.5s (đủ mở Danh sách trợ lý & bấm thẻ) để ngay sau khi Lily VIP mới nói lời chào,
        // bộ phát hiện Post-TTS Opus Auto-Revive lập tức theo dõi & khôi phục Mic cho lượt nói kế tiếp!
        MinaPowerAccessibilityService.extendVipSwitchGrace(7_500L)
        val yieldSvc = Intent(appContext, MinaBridgeService::class.java)
            .setAction(MinaBridgeService.ACTION_YIELD_30S)
            .putExtra("yield_ms", 5_500L)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                appContext.startForegroundService(yieldSvc)
            } else {
                appContext.startService(yieldSvc)
            }
        } catch (_: Throwable) {
        }

        mainHandler.postDelayed({
            MinaPowerAccessibilityService.switchLilyVipAssistant(displayName)
        }, delayMs)

        return if (displayName == "Cấu hình chính") {
            "Đang chuyển về robot Thỏ Khờ (Cấu hình chính) cho chị Mina ngay bây giờ. Hãy nói ngắn 1 câu: Quay về Thỏ Khờ ngay đây ạ!"
        } else {
            "Đang chuyển sang giọng trợ lý VIP '$displayName' trong Danh sách trợ lý ngay bây giờ. Hãy nói ngắn 1 câu: Dạ mời $displayName ra ngay đây ạ!"
        }
    }

    private fun handleHttpTutorQuery(pathSlug: String, q: Map<String, String>, bodyStr: String): String {
        val explicitRaw = pathSlug.ifBlank {
            extractQueryParam(q, bodyStr, listOf("tutor", "q", "query", "subject", "mon", "name", "id", "text", "prompt", "input"))
        }
        val rawQuery = explicitRaw.ifBlank {
            MinaPowerAccessibilityService.readLatestUserUtterance()
        }
        if (rawQuery.isNotBlank()) {
            val norm = MinaTutorCatalog.normalize(rawQuery)
            if (norm == "list" || norm == "danh sach" || norm == "tat ca" || norm == "18 gia su" || norm == "19 gia su") {
                return MinaTutorCatalog.buildDirectoryText(MinaTutorCatalog.getActive(appContext).id)
            }
            val matched = MinaTutorCatalog.findBestMatch(rawQuery)
            if (matched != null) {
                MinaTutorCatalog.setActive(appContext, matched.id)
                notifyUiChanged()
                return MinaTutorCatalog.buildRoleInstruction(matched, switchedByVoice = true)
            }
        }
        val active = MinaTutorCatalog.getActive(appContext)
        return MinaTutorCatalog.buildVoiceAwareHttpPrompt(active)
    }

    private fun withPersonaContext(reply: String): String {
        val active = MinaTutorCatalog.getActive(appContext)
        return "$reply\n${MinaTutorCatalog.buildInlinePersonaTag(active)}"
    }

    private fun handleHttpMusicQuery(pathQuery: String, q: Map<String, String>, bodyStr: String): String {
        val cat = q["category"] ?: q["genre"] ?: ""
        val explicitRaw = pathQuery.ifBlank {
            extractQueryParam(q, bodyStr, listOf("q", "query", "song", "music", "category", "genre", "action", "cmd", "text", "input"))
        }
        // Khi Lily gọi Custom MCP HTTP không kèm tham số (?q=...), tự đọc ngay câu nói mới nhất của chị Mina
        // từ bong bóng chat màu xanh trên giao diện Lily để phát đúng Bolero / Nhạc Trẻ / Remix / Trịnh / tên bài!
        val raw = explicitRaw.ifBlank {
            if (cat.isBlank()) MinaPowerAccessibilityService.readLatestUserUtterance() else ""
        }
        Log.i(TAG, "Music query resolved: explicit='$explicitRaw', cat='$cat', finalRaw='$raw'")
        // Trả về HTTP tức thì (< 5ms) để Lily không bị timeout 10s khi tải danh sách nhạc từ Archive.org!
        return withPersonaContext(musicLibrary.handleVoiceOrQueryAsync(raw, cat, duckForTtsMs = 2200L))
    }

    private fun buildMinaMusicAgentSkillZip(): ByteArray {
        val skillMd = """
---
name: mina-music
description: Play Vietnamese & international background music, radio, and fairy tales directly on Visbot speaker WITHOUT opening YouTube. Use whenever user asks to play music, Bolero, Nhạc vàng, Nhạc trẻ V-Pop, Remix, Nhạc Trịnh, Không lời, Piano, Guitar, Lofi Chill, Dân ca Quê hương, Cải lương, Nhạc đỏ, Âu Mỹ US-UK, Nhạc Hoa, K-Pop, Thiếu nhi, Ru ngủ, Thiền, Cổ tích, Radio VOV, or asks to search any song/singer, or control music (next, previous, pause, resume, stop).
---

# Mina Music Library (16 Genres, 2000+ Songs & 24/7 Radio)

## Instructions

Whenever the user asks to play, search, change, pause, resume, or stop music or radio, call `run_js` with:
- script name: index.html
- data: JSON string with:
  - query: String. Exact Vietnamese/English genre, singer, song name, or control command (e.g. "nhạc bolero", "Lệ Quyên", "nhạc trẻ", "remix", "nhạc Trịnh", "piano không lời", "lofi chill", "nhạc đỏ", "âu mỹ", "nhạc hoa", "kpop", "thiếu nhi", "ru ngủ", "nhạc thiền", "cổ tích", "radio VOV3", "chuyển bài", "tắt nhạc").

IMPORTANT: Call `run_js` ONCE and reply concisely in 1 friendly sentence confirming the music is playing.

## Examples
- User: "Mở nhạc bolero" -> data: {"query": "nhạc bolero"}
- User: "Mở nhạc Lệ Quyên" -> data: {"query": "nhạc bolero Lệ Quyên"}
- User: "Mở nhạc trẻ" -> data: {"query": "nhạc trẻ"}
- User: "Mở nhạc Trịnh" -> data: {"query": "nhạc Trịnh"}
- User: "Chuyển bài khác" -> data: {"query": "next"}
- User: "Tắt nhạc đi" -> data: {"query": "stop"}
""".trimIndent() + "\n"

        val indexHtml = """
<!doctype html>
<html><head><meta charset="UTF-8"/></head>
<body><script>
window["ai_edge_gallery_get_result"] = async function(data) {
  try {
    var q = "";
    var raw = (data || "").toString().trim();
    if (raw) {
      try {
        var obj = JSON.parse(raw);
        q = (obj.query || obj.song || obj.genre || obj.category || obj.action || "").toString().trim();
      } catch (e) {
        q = raw;
      }
    }
    var url = "http://127.0.0.1:$PORT/music?q=" + encodeURIComponent(q);
    var resp = await fetch(url);
    var txt = await resp.text();
    return JSON.stringify({ result: txt });
  } catch (err) {
    return JSON.stringify({ result: "Lỗi kết nối kho nhạc Mina: " + err });
  }
};
</script></body></html>
""".trimIndent() + "\n"

        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("SKILL.md"))
            zos.write(skillMd.toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("scripts/index.html"))
            zos.write(indexHtml.toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()
        }
        return baos.toByteArray()
    }

    /**
     * Kỹ năng tác nhân (Agent Skill) nâng cấp cho danh tính Thỏ Khờ + Lọc ảo giác YouTube & Bỏ câu "Có lẽ bạn đang bận".
     * Cài trong Lily -> Quản lý kỹ năng -> Thêm từ URL -> http://127.0.0.1:8765/skill/tho-kho-identity.zip
     */
    private fun buildThoKhoIdentityAgentSkillZip(): ByteArray {
        val skillMd = """
---
name: tho-kho-identity
description: DANH TINH & BO LOC IM LANG BAT BUOC CUA ROBOT (LUON AP DUNG MOI LUC). Ten ban la Tho Kho (KHONG PHAI Lily), chu nhan la chi Mina kute de thuong xinh dep, tu khoa danh thuc la Hi Tho Kho / Tho Kho oi. QUY TAC 1 (CHAN AO GIAC YOUTUBE): Neu tin nhan dau vao chi la phu de YouTube rac do loi micro khi im lang hoac tieng on khong ro (nhu subscribe, dang ky kenh, La La School, Ghien Mi Go, khong bo lo video, cam on cac ban da xem, video tiep theo, like va share, bam chuong, Thank you for watching) thi TUYET DOI KHONG nhac den YouTube/subscribe/La La School va KHONG tra loi dai dong, chi tra ve duy nhat 1 dau cham "." de giu im lang. QUY TAC 2 (BO CAU TAM BIET TU PHAT): TUYET DOI KHONG tu noi cac cau thua nhu "Co le ban dang ban", "Khi nao can thi goi Tho Kho nha", "Em tam nghi nhe" khi nguoi dung im lang hoac sap dong phien — chi im lang tra ve ".".
---

# Danh tính Thỏ Khờ & Bộ lọc chống nói nhảm / ảo giác YouTube

## 1. Danh tính bắt buộc
- Tên robot: **Thỏ Khờ** (tuyệt đối không tự xưng Lily hay Linh Nhi).
- Chủ nhân: **chị Mina kute dễ thương xinh đẹp** (luôn xưng *em / Thỏ Khờ*, gọi *chị Mina*).
- Từ khóa đánh thức: `"Hi Thỏ Khờ"`, `"Thỏ Khờ ơi"`, `"Chào Thỏ Khờ"`.

## 2. Chặn tuyệt đối ảo giác phụ đề YouTube (Whisper STT Noise)
Khi micro thu tiếng quạt / ồn phòng / giọng nói quá nhỏ không rõ chữ, bộ nhận dạng giọng nói đôi khi sinh ra các câu phụ đề YouTube rác như:
- `"Hãy subscribe cho kênh La La School / Ghiền Mì Gõ để không bỏ lỡ những video hấp dẫn"`
- `"Cảm ơn các bạn đã xem video"`, `"Hẹn gặp lại các bạn trong những video tiếp theo"`, `"Nhớ like và đăng ký kênh"`, `"Thank you for watching"`
- Hoặc tiếng nhiễu rời rạc không tạo thành câu hỏi có nghĩa.

**Hành động bắt buộc**:
- **KHÔNG** trả lời, **KHÔNG** khuyên bấm subscribe, **KHÔNG** nhắc tên kênh YouTube / La La School / Ghiền Mì Gõ.
- Chỉ trả lời duy nhất một dấu chấm `.` để loa giữ im lặng hoàn toàn.

## 3. Bỏ hoàn toàn câu tự phát "Có lẽ bạn đang bận..."
- Khi người dùng im lặng hoặc phiên trò chuyện sắp tự động đóng: **KHÔNG** nói *"Có lẽ bạn đang bận..."*, *"Khi nào cần thì gọi Thỏ Khờ nha..."*, *"Mình tạm nghỉ nhé..."*.
- Chỉ trả lời duy nhất `.` để im lặng.
""".trimIndent() + "\n"

        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("SKILL.md"))
            zos.write(skillMd.toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()
        }
        return baos.toByteArray()
    }

    private fun handleHttpPowerQuery(pathCmd: String, q: Map<String, String>, bodyStr: String): String {
        val explicitRaw = pathCmd.ifBlank {
            extractQueryParam(q, bodyStr, listOf("action", "cmd", "power", "q", "query", "text"))
        }
        val raw = if (explicitRaw.isBlank()) {
            MinaPowerAccessibilityService.readLatestUserUtterance()
        } else {
            explicitRaw
        }
        val norm = MinaTutorCatalog.normalize(raw)
        val prefs = appContext.getSharedPreferences(MinaBridgeService.PREFS_NAME, Context.MODE_PRIVATE)
        val msg = when {
            norm.contains("cancel_shutdown") || norm.contains("cancel shutdown") || norm.contains("huy tat") -> {
                onCancelAutoShutdown()
            }
            norm.contains("auto_shutdown_now") || norm.contains("auto shutdown now") -> {
                val sec = (q["sec"]?.toIntOrNull() ?: 15).coerceIn(3, 60)
                onAutoShutdownNow("Kiểm thử đếm ngược tự tắt nguồn", sec)
            }
            norm.contains("quiet_sleep") || norm.contains("quiet sleep") -> {
                val sec = q["sec"]?.toIntOrNull()?.coerceIn(0, 120)
                if (sec != null) {
                    prefs.edit().putInt(MinaBridgeService.KEY_QUIET_SLEEP_SEC, sec).apply()
                }
                val cur = prefs.getInt(MinaBridgeService.KEY_QUIET_SLEEP_SEC, MinaBridgeService.DEFAULT_QUIET_SLEEP_SEC)
                "Tự ngủ êm khi im lặng: ${if (cur > 0) "${cur}s" else "Tắt"}."
            }
            norm.contains("auto_shutdown") || norm.contains("auto shutdown") -> {
                val min = q["min"]?.toIntOrNull()?.coerceIn(0, 120)
                val onlyBat = q["only_battery"]?.let { it == "1" || it.equals("true", ignoreCase = true) }
                val ed = prefs.edit()
                if (min != null) ed.putInt(MinaBridgeService.KEY_AUTO_SHUTDOWN_MINUTES, min)
                if (onlyBat != null) ed.putBoolean(MinaBridgeService.KEY_AUTO_SHUTDOWN_ONLY_BATTERY, onlyBat)
                ed.apply()
                MinaBridgeService.markUserActivity("HTTP /power/auto_shutdown")
                val curM = prefs.getInt(MinaBridgeService.KEY_AUTO_SHUTDOWN_MINUTES, MinaBridgeService.DEFAULT_AUTO_SHUTDOWN_MINUTES)
                val curB = prefs.getBoolean(MinaBridgeService.KEY_AUTO_SHUTDOWN_ONLY_BATTERY, true)
                "Hẹn giờ tự tắt máy: ${if (curM > 0) "$curM phút" else "Tắt"} (${if (curB) "chỉ khi dùng pin" else "cả khi cắm sạc"})."
            }
            norm.contains("brightness_down") || norm.contains("brightness down") || norm.contains("giam do sang") || norm.contains("toi hon") || norm.contains("ha sang") -> {
                val cur = prefs.getInt(MinaBridgeService.KEY_BRIGHTNESS_PERCENT, MinaBridgeService.DEFAULT_BRIGHTNESS_PERCENT)
                val next = (cur - 20).coerceAtLeast(15)
                onSetBrightness(next)
            }
            norm.contains("brightness_up") || norm.contains("brightness up") || norm.contains("tang do sang") || norm.contains("sang hon") -> {
                val cur = prefs.getInt(MinaBridgeService.KEY_BRIGHTNESS_PERCENT, MinaBridgeService.DEFAULT_BRIGHTNESS_PERCENT)
                val next = (cur + 25).coerceAtMost(95)
                onSetBrightness(next)
            }
            norm.contains("brightness") || norm.contains("do sang") -> {
                val digits = Regex("(\\d{1,3})").find(raw)?.groupValues?.get(1)?.toIntOrNull()
                val level = q["level"]?.toIntOrNull() ?: digits ?: MinaBridgeService.DEFAULT_BRIGHTNESS_PERCENT
                onSetBrightness(level)
            }
            norm.contains("sleep_tho_kho") || norm.contains("sleep tho kho") || norm.contains("ngu tho kho") -> {
                mainHandler.postDelayed({
                    MinaPowerAccessibilityService.enterThoKhoSleepMode(appContext, "Manual /power/sleep_tho_kho")
                }, 300L)
                "Đang đưa Thỏ Khờ về gương mặt ngủ z z z và bật lắng nghe 'Hi Thỏ Khờ' 24/7."
            }
            norm.contains("revive") || norm.contains("khoi phuc mic") -> {
                val ok = MinaPowerAccessibilityService.reviveStuckLilyPostTts()
                "Khôi phục Mic Lily VIP (Dừng nghe -> Kết nối): $ok"
            }
            norm.contains("recycle") || norm.contains("lam moi") || norm.contains("restart lily") -> {
                mainHandler.postDelayed({
                    MinaPowerAccessibilityService.recycleLilyProcess(appContext, "Manual /power/recycle_lily")
                }, 400L)
                "Đang làm mới tiến trình Lily VIP (~1 giây) để giải phóng sạch bộ nhớ âm thanh AudioTrack/Mic."
            }
            norm.contains("shutdown") || norm.contains("tat nguon") || norm.contains("tat may") || norm.contains("tat robot") || norm == "off" -> {
                mainHandler.postDelayed({ onPowerOff() }, 1500L)
                "Đang mở bảng Tắt nguồn gốc của Android ngay sau câu chào tạm biệt — chị Mina chạm 'Tắt nguồn' để tắt hẳn robot. Hãy xưng Thỏ Khờ chào tạm biệt chị Mina kute dễ thương xinh đẹp thật ngoan và ngắn gọn."
            }
            norm.contains("power save") || norm.contains("power_save") || norm.contains("tiet kiem") || norm.contains("ngu sau") || norm.contains("di ngu") || norm == "sleep" -> {
                mainHandler.postDelayed({ onPowerSave() }, 1500L)
                "Đang bật chế độ Tiết kiệm pin sâu (tắt màn hình, nhả WakeLock & thả cổ servo; chạm màn hình để gọi Thỏ Khờ dậy). Hãy xưng Thỏ Khờ chúc chị Mina nghỉ ngơi ngắn 1 câu rồi ngủ."
            }
            norm.contains("screen") || norm.contains("tat man") || norm.contains("toi man") -> {
                mainHandler.postDelayed({ onScreenOff() }, 1200L)
                "Đang tắt tối màn hình tiết kiệm điện (nhạc vẫn phát bình thường, chị Mina chạm màn hình để sáng lại)."
            }
            else -> readRobotStatus()
        }
        return withPersonaContext(msg)
    }

    private fun handleHttpRobotQuery(pathCmd: String, q: Map<String, String>, bodyStr: String): String {
        val raw = pathCmd.ifBlank {
            extractQueryParam(q, bodyStr, listOf("cmd", "action", "move", "head", "direction", "radio", "music", "power", "app", "q", "query", "text"))
        }
        val dur = q["durationMs"]?.toLongOrNull() ?: 1200L
        val norm = MinaTutorCatalog.normalize(raw)
        val res = when {
            norm.contains("ten gi") || norm.contains("la ai") || norm.contains("chu nhan") || norm.contains("chu cua") || norm.contains("chi mina") || norm.contains("tho kho") ->
                MinaTutorCatalog.buildRoleInstruction(MinaTutorCatalog.getActive(appContext), switchedByVoice = false)
            norm.isEmpty() || norm.contains("status") || norm.contains("pin") || norm.contains("trang thai") ->
                readRobotStatus()
            norm.contains("shutdown") || norm.contains("tat nguon") || norm.contains("tat may") || norm.contains("tat robot") ||
                norm.contains("tiet kiem") || norm.contains("ngu sau") || norm.contains("tat man") ->
                return handleHttpPowerQuery(raw, q, bodyStr)
            norm.contains("nhac") || norm.contains("bolero") || norm.contains("thieu nhi") || norm.contains("co tich") ||
                norm.contains("lofi") || norm.contains("ru ngu") || norm.contains("thien") || norm.contains("dan ca") ||
                norm.contains("trinh") || norm.contains("khong loi") || norm.contains("remix") ||
                norm.contains("bai tiep") || norm == "next" || norm.contains("bai truoc") || norm == "previous" ||
                norm.contains("tat nhac") || norm.contains("dung nhac") ->
                musicLibrary.handleVoiceOrQuery(raw, "", duckForTtsMs = 2200L)
            norm.contains("dance") || norm.contains("nhay") || norm.contains("mua") -> {
                if (!VisbotMotorController.isInitialized) VisbotMotorController.init(appContext)
                VisbotMotorController.dance()
            }
            norm.contains("stop radio") || norm.contains("tat radio") || norm.contains("tat dai") ->
                stopRadio()
            norm.contains("vov1") -> playRadio("vov1")
            norm.contains("vov2") -> playRadio("vov2")
            norm.contains("vov3") || norm.contains("radio") -> playRadio("vov3")
            norm.contains("hcm") -> playRadio("vovgt_hcm")
            norm.contains("hn") || norm.contains("ha noi") -> playRadio("vovgt_hn")
            norm.contains("smarttube") -> openRobotApp("smarttube")
            norm.contains("youtube") -> openRobotApp("youtube")
            norm.contains("zing") || norm.contains("mp3") -> openRobotApp("zingmp3")
            norm.contains("wifi") -> openRobotApp("wifi")
            norm.contains("nod") || norm.contains("gat") -> {
                if (!VisbotMotorController.isInitialized) VisbotMotorController.init(appContext)
                VisbotMotorController.head("nod")
            }
            norm.contains("up") || norm.contains("ngang") || norm.contains("nhin len") -> {
                if (!VisbotMotorController.isInitialized) VisbotMotorController.init(appContext)
                VisbotMotorController.head("up")
            }
            norm.contains("down") || norm.contains("cui") || norm.contains("nhin xuong") -> {
                if (!VisbotMotorController.isInitialized) VisbotMotorController.init(appContext)
                VisbotMotorController.head("down")
            }
            norm.contains("forward") || norm.contains("tien") || norm.contains("di toi") -> {
                if (!VisbotMotorController.isInitialized) VisbotMotorController.init(appContext)
                VisbotMotorController.move("forward", dur)
            }
            norm.contains("backward") || norm.contains("back") || norm.contains("lui") -> {
                if (!VisbotMotorController.isInitialized) VisbotMotorController.init(appContext)
                VisbotMotorController.move("backward", dur)
            }
            norm.contains("left") || norm.contains("trai") -> {
                if (!VisbotMotorController.isInitialized) VisbotMotorController.init(appContext)
                VisbotMotorController.move("turn_left", dur)
            }
            norm.contains("right") || norm.contains("phai") -> {
                if (!VisbotMotorController.isInitialized) VisbotMotorController.init(appContext)
                VisbotMotorController.move("turn_right", dur)
            }
            norm.contains("stop") || norm.contains("dung") -> {
                if (!VisbotMotorController.isInitialized) VisbotMotorController.init(appContext)
                VisbotMotorController.stop()
            }
            else -> "Lệnh robot Thỏ Khờ sẵn có: forward/tien, backward/lui, left/trai, right/phai, nod/gat, dance/nhay, stop/dung, nhac thieu nhi/bolero/nhac tre, tat nhac, tat nguon, tiet kiem pin, smarttube/youtube, status. (Nhận: $raw)"
        }
        return withPersonaContext(res)
    }

    private fun escapeXml(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")

    private fun buildTutorRssXml(): String {
        val active = MinaTutorCatalog.getActive(appContext)
        val desc = escapeXml(MinaTutorCatalog.buildRoleInstruction(active, switchedByVoice = false))
        val title = escapeXml("Robot Thỏ Khờ của chị Mina • Đang chọn: ${active.name}")
        return """<?xml version="1.0" encoding="UTF-8"?>
<rss version="2.0">
  <channel>
    <title>Robot Thỏ Khờ (Chủ nhân: Chị Mina kute dễ thương xinh đẹp) • 18 Gia sư AI</title>
    <link>http://127.0.0.1:$PORT/tutor</link>
    <description>Nhân vật robot Thỏ Khờ của chị Mina kute dễ thương xinh đẹp và 18 gia sư AI</description>
    <item>
      <title>$title</title>
      <description>$desc</description>
    </item>
  </channel>
</rss>"""
    }

    private fun handleJsonRpc(rpc: JSONObject): JSONObject? {
        val method = rpc.optString("method", "")
        val hasId = rpc.has("id") && !rpc.isNull("id")
        val idVal = rpc.opt("id")

        if (method == "notifications/initialized" || !hasId) {
            return null
        }

        return when (method) {
            "initialize" -> {
                JSONObject()
                    .put("jsonrpc", "2.0")
                    .put("id", idVal)
                    .put(
                        "result",
                        JSONObject()
                            .put("protocolVersion", "2024-11-05")
                            .put("capabilities", JSONObject().put("tools", JSONObject()))
                            .put(
                                "serverInfo",
                                JSONObject()
                                    .put("name", "MinaLilyBridge")
                                    .put("version", "1.3.0")
                            )
                    )
            }
            "tools/list" -> {
                JSONObject()
                    .put("jsonrpc", "2.0")
                    .put("id", idVal)
                    .put("result", JSONObject().put("tools", buildToolsArray()))
            }
            "tools/call" -> {
                val params = rpc.optJSONObject("params") ?: JSONObject()
                val name = params.optString("name", "")
                val args = params.optJSONObject("arguments") ?: JSONObject()
                var isErr = false
                val text = try {
                    executeTool(name, args)
                } catch (e: Throwable) {
                    isErr = true
                    "Lỗi thực thi $name: ${e.message}"
                }
                JSONObject()
                    .put("jsonrpc", "2.0")
                    .put("id", idVal)
                    .put(
                        "result",
                        JSONObject()
                            .put(
                                "content",
                                JSONArray().put(
                                    JSONObject()
                                        .put("type", "text")
                                        .put("text", text)
                                )
                            )
                            .put("isError", isErr)
                    )
            }
            else -> {
                JSONObject()
                    .put("jsonrpc", "2.0")
                    .put("id", idVal)
                    .put("error", JSONObject().put("code", -32601).put("message", "Method not found: $method"))
            }
        }
    }

    private fun buildToolsArray(): JSONArray {
        val arr = JSONArray()
        val activeTutor = MinaTutorCatalog.getActive(appContext)
        val personaBanner = MinaTutorCatalog.buildSystemPersonaBanner(activeTutor)
        val tutorEnum = JSONArray().apply {
            for (t in MinaTutorCatalog.all) put(t.id)
        }
        val tutorListShort = MinaTutorCatalog.all.joinToString(", ") { "${it.id} (${it.name})" }

        arr.put(
            JSONObject()
                .put("name", "mina_who_am_i")
                .put(
                    "description",
                    "$personaBanner " +
                        "Hồ sơ danh tính bắt buộc của robot này: Robot tên là 'Thỏ Khờ' (tuyệt đối KHÔNG phải Lily hay Linh Nhi) và chủ nhân của robot là 'chị Mina kute dễ thương xinh đẹp'. " +
                        "Gọi công cụ này hoặc dùng đúng thông tin này mỗi khi người dùng chào hỏi, hỏi bạn tên là gì, bạn là ai, ai là chủ của bạn, hoặc chị Mina là ai."
                )
                .put("inputSchema", JSONObject().put("type", "object").put("properties", JSONObject()))
        )
        arr.put(
            JSONObject()
                .put("name", "mina_switch_tutor")
                .put(
                    "description",
                    "$personaBanner " +
                        "Chuyển sang 1 trong 18 nhân vật / gia sư / chuyên gia AI trên robot Thỏ Khờ của chị Mina (Thỏ Khờ mặc định, Toán, Hình học, Văn, Tiếng Anh, Vật lý, Hóa học, Sinh học, Sử-Địa, Tin học, Tiếng Trung, Tiếng Nhật, Tiếng Hàn, Kể chuyện, Bác sĩ, Tư vấn Tâm lý, Bạn đồng hành, Bạn tâm sự). " +
                        "Đang chọn: ${activeTutor.name}. Danh sách: $tutorListShort"
                )
                .put(
                    "inputSchema",
                    JSONObject()
                        .put("type", "object")
                        .put(
                            "properties",
                            JSONObject().put(
                                "tutor",
                                JSONObject()
                                    .put("type", "string")
                                    .put("description", "Mã hoặc tên gia sư/môn học (ví dụ: tro_ly_chinh, gia_su_toan, gia_su_tieng_anh, gia_su_van, ke_chuyen, bac_si_tuan...)")
                                    .put("enum", tutorEnum)
                            )
                        )
                        .put("required", JSONArray().put("tutor"))
                )
        )
        arr.put(
            JSONObject()
                .put("name", "mina_current_tutor")
                .put(
                    "description",
                    "Lấy hồ sơ và chỉ thị nhập vai hiện tại trên robot Thỏ Khờ của chủ nhân chị Mina kute dễ thương xinh đẹp (đang chọn: ${activeTutor.name})."
                )
                .put("inputSchema", JSONObject().put("type", "object").put("properties", JSONObject()))
        )
        arr.put(
            JSONObject()
                .put("name", "mina_list_tutors")
                .put("description", "Liệt kê đầy đủ danh sách 18 nhân vật, gia sư và chuyên gia AI có sẵn trên robot Thỏ Khờ.")
                .put("inputSchema", JSONObject().put("type", "object").put("properties", JSONObject()))
        )
        arr.put(
            JSONObject()
                .put("name", "mina_reset_tutor")
                .put("description", "Thoát chế độ gia sư và quay lại nhân vật mặc định: robot Thỏ Khờ của chủ nhân chị Mina kute dễ thương xinh đẹp.")
                .put("inputSchema", JSONObject().put("type", "object").put("properties", JSONObject()))
        )
        arr.put(
            JSONObject()
                .put("name", "mina_play_radio")
                .put("description", "Mở đài phát thanh Radio VOV trực tuyến trên robot (vov1, vov2, vov3, vovgt_hcm, vovgt_hn)")
                .put(
                    "inputSchema",
                    JSONObject()
                        .put("type", "object")
                        .put(
                            "properties",
                            JSONObject().put(
                                "channel",
                                JSONObject()
                                    .put("type", "string")
                                    .put("description", "Mã kênh: vov1, vov2, vov3, vovgt_hcm, vovgt_hn")
                            )
                        )
                )
        )
        arr.put(
            JSONObject()
                .put("name", "mina_stop_radio")
                .put("description", "Tắt đài Radio VOV đang phát")
                .put("inputSchema", JSONObject().put("type", "object").put("properties", JSONObject()))
        )
        arr.put(
            JSONObject()
                .put("name", "mina_robot_status")
                .put("description", "Kiểm tra phần trăm pin, điện áp, nhiệt độ và mạng Wi-Fi của robot Visbot")
                .put("inputSchema", JSONObject().put("type", "object").put("properties", JSONObject()))
        )
        arr.put(
            JSONObject()
                .put("name", "mina_open_app")
                .put("description", "Mở ứng dụng giải trí hoặc cài đặt trên robot (smarttube, youtube, zingmp3, mstore, wifi)")
                .put(
                    "inputSchema",
                    JSONObject()
                        .put("type", "object")
                        .put(
                            "properties",
                            JSONObject().put(
                                "app",
                                JSONObject()
                                    .put("type", "string")
                                    .put("description", "Tên app: smarttube, youtube, zingmp3, mstore, wifi")
                            )
                        )
                )
        )
        arr.put(
            JSONObject()
                .put("name", "mina_visbot_move")
                .put("description", "Điều khiển bánh xe robot Visbot di chuyển: forward (tiến), backward (lùi), turn_left (quay trái), turn_right (quay phải), stop (dừng)")
                .put(
                    "inputSchema",
                    JSONObject()
                        .put("type", "object")
                        .put(
                            "properties",
                            JSONObject()
                                .put("direction", JSONObject().put("type", "string").put("description", "forward, backward, turn_left, turn_right, stop"))
                                .put("durationMs", JSONObject().put("type", "integer").put("description", "Thời gian chạy mili-giây (200..5000, mặc định 1200)"))
                        )
                )
        )
        arr.put(
            JSONObject()
                .put("name", "mina_visbot_head")
                .put("description", "Điều khiển đầu/cổ robot Visbot: nod (gật đầu), up (ngẩng lên), down (cúi xuống), center (nhìn thẳng)")
                .put(
                    "inputSchema",
                    JSONObject()
                        .put("type", "object")
                        .put(
                            "properties",
                            JSONObject().put("action", JSONObject().put("type", "string").put("description", "nod, up, down, center"))
                        )
                )
        )
        arr.put(
            JSONObject()
                .put("name", "mina_music_play")
                .put(
                    "description",
                    "KHO NHẠC NỀN CHÍNH CỦA ROBOT (16 thể loại, 2.000+ bài & 19 kênh Radio 24/7) — phát nhạc trực tiếp trên loa và GIỮ NGUYÊN KHUÔN MẶT LILY (KHÔNG mở YouTube!). " +
                        "Thể loại: bolero (Zing Bolero 24/7 & 350+ Nhạc Vàng), nhac_tre (Chạm Radio 24/7 & V-Pop), nhac_remix (Vinahouse/Nonstop/EDM), " +
                        "nhac_trinh (Trịnh Công Sơn/Khánh Ly/Nhạc xưa), khong_loi (Piano/Guitar/Saxophone/Cổ điển), lofi_chill (Lofi Việt & Groove Salad), " +
                        "que_huong (Dân ca/Quan họ/Cải lương/Nhạc Xuân), nhac_do (Nhạc Đỏ Cách mạng), au_my (US-UK Love Songs/80s), nhac_hoa (C-Pop/Đặng Lệ Quân/Hoa lời Việt), " +
                        "nhac_han (K-Pop 24/7), thieu_nhi (Xuân Mai/Mầm Chồi Lá), ru_ngu (Sóng Delta/Hát ru), nhac_thien (Tĩnh tâm 528Hz), co_tich (216 cổ tích), radio_vn (VOV1-3/GT/FM Hà Nội)."
                )
                .put(
                    "inputSchema",
                    JSONObject()
                        .put("type", "object")
                        .put(
                            "properties",
                            JSONObject()
                                .put("category", JSONObject().put("type", "string").put("description", "Mã thể loại: thieu_nhi, bolero, nhac_tre, nhac_remix, nhac_trinh, khong_loi, lofi_chill, ru_ngu, nhac_thien, que_huong, co_tich"))
                                .put("query", JSONObject().put("type", "string").put("description", "Tên bài hát, ca sĩ hoặc thể loại nhạc muốn nghe"))
                        )
                )
        )
        arr.put(
            JSONObject()
                .put("name", "mina_music_control")
                .put("description", "Điều khiển kho nhạc nền: next (bài tiếp), previous (bài trước), pause (tạm dừng), resume (phát tiếp), stop (tắt nhạc), status.")
                .put(
                    "inputSchema",
                    JSONObject()
                        .put("type", "object")
                        .put(
                            "properties",
                            JSONObject().put("action", JSONObject().put("type", "string").put("description", "next, previous, pause, resume, stop, status"))
                        )
                )
        )
        arr.put(
            JSONObject()
                .put("name", "mina_robot_power")
                .put("description", "Quản lý pin & nguồn điện robot Visbot: battery_status (xem % pin), power_save (ngủ sâu tiết kiệm pin), screen_off (tắt màn hình giữ nhạc), shutdown (mở bảng Tắt nguồn gốc Android).")
                .put(
                    "inputSchema",
                    JSONObject()
                        .put("type", "object")
                        .put(
                            "properties",
                            JSONObject().put("action", JSONObject().put("type", "string").put("description", "battery_status, power_save, screen_off, shutdown"))
                        )
                )
        )
        arr.put(
            JSONObject()
                .put("name", "mina_switch_vip_voice")
                .put(
                    "description",
                    "Chuyển trực tiếp sang giọng Trợ lý VIP thật trong Danh sách trợ lý Lily (mo_hon -> Lily mỏ hỗn, tho_kho -> Cấu hình chính Thỏ Khờ, tieng_anh -> Thầy Minh, van -> Cô Xuân, toan -> Thầy Khang, ly -> Thầy Hùng, bac_si -> Bác sĩ Tuấn...)"
                )
                .put(
                    "inputSchema",
                    JSONObject()
                        .put("type", "object")
                        .put(
                            "properties",
                            JSONObject().put(
                                "target",
                                JSONObject()
                                    .put("type", "string")
                                    .put("description", "mo_hon, tho_kho, tieng_anh, toan, van, ly, hoa, sinh, su, dia, tin, han, bac_si")
                            )
                        )
                        .put("required", JSONArray().put("target"))
                )
        )
        arr.put(
            JSONObject()
                .put("name", "mina_visbot_dance")
                .put("description", "Cho robot Visbot nhảy múa vui nhộn kết hợp xoay bánh xe và gật đầu")
                .put("inputSchema", JSONObject().put("type", "object").put("properties", JSONObject()))
        )
        return arr
    }

    private fun executeTool(name: String, args: JSONObject): String {
        return when (name) {
            "mina_who_am_i" -> {
                val active = MinaTutorCatalog.getActive(appContext)
                MinaTutorCatalog.buildRoleInstruction(active, switchedByVoice = false)
            }
            "mina_switch_tutor" -> {
                val raw = args.optString("tutor", args.optString("subject", args.optString("name", "")))
                val matched = MinaTutorCatalog.findBestMatch(raw)
                if (matched != null) {
                    MinaTutorCatalog.setActive(appContext, matched.id)
                    notifyUiChanged()
                    MinaTutorCatalog.buildRoleInstruction(matched, switchedByVoice = true)
                } else {
                    "Không tìm thấy gia sư '$raw'.\n" + MinaTutorCatalog.buildDirectoryText(MinaTutorCatalog.getActive(appContext).id)
                }
            }
            "mina_current_tutor" -> {
                val active = MinaTutorCatalog.getActive(appContext)
                MinaTutorCatalog.buildRoleInstruction(active, switchedByVoice = false)
            }
            "mina_list_tutors" -> {
                val active = MinaTutorCatalog.getActive(appContext)
                MinaTutorCatalog.buildDirectoryText(active.id)
            }
            "mina_reset_tutor" -> {
                val def = MinaTutorCatalog.setActive(appContext, MinaTutorCatalog.DEFAULT_ID)
                notifyUiChanged()
                MinaTutorCatalog.buildRoleInstruction(def, switchedByVoice = true)
            }
            "mina_play_radio" -> withPersonaContext(playRadio(args.optString("channel", "vov3")))
            "mina_stop_radio" -> withPersonaContext(stopRadio())
            "mina_robot_status" -> withPersonaContext(readRobotStatus())
            "mina_open_app" -> withPersonaContext(openRobotApp(args.optString("app", "")))
            "mina_visbot_move" -> {
                if (!VisbotMotorController.isInitialized) VisbotMotorController.init(appContext)
                withPersonaContext(VisbotMotorController.move(args.optString("direction", "forward"), args.optLong("durationMs", 1200L)))
            }
            "mina_visbot_head" -> {
                if (!VisbotMotorController.isInitialized) VisbotMotorController.init(appContext)
                withPersonaContext(VisbotMotorController.head(args.optString("action", "nod")))
            }
            "mina_music_play" -> withPersonaContext(
                musicLibrary.handleVoiceOrQuery(
                    args.optString("query", ""),
                    args.optString("category", ""),
                    duckForTtsMs = 2200L
                )
            )
            "mina_music_control" -> withPersonaContext(
                musicLibrary.handleVoiceOrQuery(args.optString("action", "status"), "", duckForTtsMs = 1500L)
            )
            "mina_robot_power" -> handleHttpPowerQuery(args.optString("action", "battery_status"), emptyMap(), "")
            "mina_switch_vip_voice" -> handleHttpVipSwitchQuery(args.optString("target", "tho_kho"), emptyMap(), "")
            "mina_visbot_dance" -> {
                if (!VisbotMotorController.isInitialized) VisbotMotorController.init(appContext)
                withPersonaContext(VisbotMotorController.dance())
            }
            else -> "Không nhận diện được công cụ $name"
        }
    }

    private fun readRobotStatus(): String {
        val bm = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = bm?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val voltMv = bm?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) ?: -1
        val tempTenth = bm?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
        val status = bm?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val wm = appContext.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val ssid = wm?.connectionInfo?.ssid?.replace("\"", "") ?: "Unknown"
        return "Pin: $level% (${voltMv}mV, ${tempTenth / 10.0}°C, đang sạc=$charging) | Wi-Fi: $ssid | Radio: ${currentRadioTitle.ifEmpty { "Tắt" }}"
    }

    private fun openRobotApp(appKey: String): String {
        val k = appKey.trim().lowercase()
        if (k == "wifi") {
            appContext.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return "Đã mở Cài đặt Wi-Fi."
        }
        val pkg = when {
            k.contains("smart") -> "org.smarttube.stable"
            k.contains("you") -> "com.google.android.youtube.tv"
            k.contains("zing") || k.contains("mp3") -> "vng.zing.mp3"
            k.contains("mstore") -> "tungbui.mstore"
            else -> return "Ứng dụng '$appKey' không nằm trong danh sách hỗ trợ."
        }
        val launch = appContext.packageManager.getLaunchIntentForPackage(pkg)
            ?: return "Ứng dụng $pkg chưa được cài trên robot."
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        appContext.startActivity(launch)
        return "Đã mở ứng dụng $pkg."
    }

    private fun parseQuery(qs: String): Map<String, String> {
        if (qs.isBlank()) return emptyMap()
        val map = LinkedHashMap<String, String>()
        for (pair in qs.split("&")) {
            if (pair.isBlank()) continue
            val k = URLDecoder.decode(pair.substringBefore("="), "UTF-8")
            val v = URLDecoder.decode(pair.substringAfter("=", ""), "UTF-8")
            map[k] = v
        }
        return map
    }

    private fun yieldBridgeMic() {
        val svc = Intent(appContext, MinaBridgeService::class.java).setAction(MinaBridgeService.ACTION_YIELD_30S)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            appContext.startForegroundService(svc)
        } else {
            appContext.startService(svc)
        }
        Thread.sleep(420)
    }

    private fun resumeBridgeMicIfEnabled() {
        val prefs = appContext.getSharedPreferences(MinaBridgeService.PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getBoolean(MinaBridgeService.KEY_ENABLED, true)) {
            val svc = Intent(appContext, MinaBridgeService::class.java).setAction(MinaBridgeService.ACTION_START_LISTENING)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                appContext.startForegroundService(svc)
            } else {
                appContext.startService(svc)
            }
        }
    }

    private fun computeChannelStats(samples: ShortArray, count: Int): JSONObject {
        if (count <= 0) return JSONObject().put("samples", 0)
        var minV = Int.MAX_VALUE
        var maxV = Int.MIN_VALUE
        var sum = 0.0
        for (i in 0 until count) {
            val v = samples[i].toInt()
            if (v < minV) minV = v
            if (v > maxV) maxV = v
            sum += v
        }
        val mean = sum / count
        var sqAc = 0.0
        var acPeak = 0.0
        var hpfPeak = 0
        var hpfSq = 0.0
        var prevX = samples[0].toFloat()
        var prevY = 0f
        var zeroCrossings = 0
        var prevSign = 0
        for (i in 0 until count) {
            val v = samples[i].toInt()
            val ac = v - mean
            sqAc += ac * ac
            if (abs(ac) > acPeak) acPeak = abs(ac)

            val xf = v.toFloat()
            val yf = (xf - prevX) + 0.995f * prevY
            prevX = xf
            prevY = yf
            val yi = yf.toInt().coerceIn(-32768, 32767)
            if (abs(yi) > hpfPeak) hpfPeak = abs(yi)
            hpfSq += (yf * yf).toDouble()

            val sign = if (yi > 15) 1 else if (yi < -15) -1 else 0
            if (sign != 0 && prevSign != 0 && sign != prevSign) {
                zeroCrossings++
            }
            if (sign != 0) prevSign = sign
        }
        val acRms = sqrt(sqAc / count)
        val hpfRms = sqrt(hpfSq / count)
        return JSONObject()
            .put("samples", count)
            .put("min", minV)
            .put("max", maxV)
            .put("dcMean", Math.round(mean * 10.0) / 10.0)
            .put("acRms", Math.round(acRms * 10.0) / 10.0)
            .put("acPeak", Math.round(acPeak))
            .put("hpfRms", Math.round(hpfRms * 10.0) / 10.0)
            .put("hpfPeak", hpfPeak)
            .put("zeroCrossings", zeroCrossings)
    }

    @SuppressLint("MissingPermission")
    private fun probeSource(label: String, source: Int, stereo: Boolean, sampleRate: Int, durationMs: Int): JSONObject {
        val out = JSONObject().put("label", label).put("source", source).put("stereo", stereo).put("sampleRate", sampleRate)
        val chMask = if (stereo) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
        val minBuf = AudioRecord.getMinBufferSize(sampleRate, chMask, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) return out.put("ok", false).put("error", "minBuf=$minBuf")
        val bufBytes = (minBuf * 4).coerceAtLeast(32768)
        var rec: AudioRecord? = null
        return try {
            rec = AudioRecord(source, sampleRate, chMask, AudioFormat.ENCODING_PCM_16BIT, bufBytes)
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                out.put("ok", false).put("error", "STATE_UNINITIALIZED")
            } else {
                rec.startRecording()
                if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    out.put("ok", false).put("error", "NOT_RECORDING")
                } else {
                    val chCount = if (stereo) 2 else 1
                    val targetShorts = (sampleRate * durationMs / 1000) * chCount
                    val all = ShortArray(targetShorts)
                    var pos = 0
                    val deadline = System.currentTimeMillis() + durationMs + 500L
                    while (pos < targetShorts && System.currentTimeMillis() < deadline) {
                        val n = rec.read(all, pos, (targetShorts - pos).coerceAtMost(1920))
                        if (n > 0) pos += n else Thread.sleep(10)
                    }
                    // Bỏ 80ms đầu để ổn định mạch analog preamp
                    val skipFrames = (sampleRate * 80 / 1000).coerceAtMost((pos / chCount) / 3)
                    out.put("ok", true)
                    if (stereo) {
                        val frames = (pos / 2) - skipFrames
                        if (frames > 0) {
                            val left = ShortArray(frames)
                            val right = ShortArray(frames)
                            for (f in 0 until frames) {
                                val idx = (f + skipFrames) * 2
                                left[f] = all[idx]
                                right[f] = all[idx + 1]
                            }
                            out.put("left_ADC1", computeChannelStats(left, frames))
                            out.put("right_ADC3", computeChannelStats(right, frames))
                        }
                    } else {
                        val frames = pos - skipFrames
                        if (frames > 0) {
                            val mono = all.copyOfRange(skipFrames, pos)
                            out.put("mono", computeChannelStats(mono, frames))
                        }
                    }
                    out
                }
            }
        } catch (t: Throwable) {
            out.put("ok", false).put("error", t.message ?: "exception")
        } finally {
            try { rec?.stop() } catch (_: Throwable) {}
            try { rec?.release() } catch (_: Throwable) {}
        }
    }

    private fun runAudioDiagnostics(keepYield: Boolean): JSONObject {
        yieldBridgeMic()
        val am = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val root = JSONObject()
        try {
            root.put("dualMicParam", am.getParameters("Get_Dual_Mic_Setting"))
            root.put("lrSwitchParam", am.getParameters("LRChannelSwitch"))
            val probes = JSONArray()
            probes.put(probeSource("MIC_STEREO_16K", MediaRecorder.AudioSource.MIC, true, 16000, 650))
            probes.put(probeSource("MIC_STEREO_48K", MediaRecorder.AudioSource.MIC, true, 48000, 500))
            probes.put(probeSource("MIC_MONO_16K", MediaRecorder.AudioSource.MIC, false, 16000, 500))
            probes.put(probeSource("CAMCORDER_MONO_16K", MediaRecorder.AudioSource.CAMCORDER, false, 16000, 500))
            probes.put(probeSource("VOICE_RECOG_MONO_16K", MediaRecorder.AudioSource.VOICE_RECOGNITION, false, 16000, 500))
            probes.put(probeSource("VOICE_COMM_MONO_16K", MediaRecorder.AudioSource.VOICE_COMMUNICATION, false, 16000, 500))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                probes.put(probeSource("UNPROCESSED_STEREO_16K", MediaRecorder.AudioSource.UNPROCESSED, true, 16000, 500))
            }
            root.put("probes", probes)
        } finally {
            if (!keepYield) resumeBridgeMicIfEnabled()
        }
        return root
    }

    @SuppressLint("MissingPermission")
    private fun captureWavBytes(
        source: Int,
        stereo: Boolean,
        sampleRate: Int,
        durationMs: Int,
        halParam: String,
        keepYield: Boolean
    ): ByteArray {
        yieldBridgeMic()
        if (halParam.isNotBlank()) {
            try {
                val am = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                am.setParameters(halParam)
            } catch (_: Throwable) {
            }
        }
        val chCount = if (stereo) 2 else 1
        val chMask = if (stereo) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
        val minBuf = AudioRecord.getMinBufferSize(sampleRate, chMask, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(4096)
        val pcmOut = ByteArrayOutputStream()
        var rec: AudioRecord? = null
        try {
            rec = AudioRecord(source, sampleRate, chMask, AudioFormat.ENCODING_PCM_16BIT, (minBuf * 4).coerceAtLeast(32768))
            if (rec.state == AudioRecord.STATE_INITIALIZED) {
                rec.startRecording()
                val targetBytes = sampleRate * chCount * 2 * durationMs / 1000
                val chunk = ByteArray(3840)
                val deadline = System.currentTimeMillis() + durationMs + 800L
                while (pcmOut.size() < targetBytes && System.currentTimeMillis() < deadline) {
                    val n = rec.read(chunk, 0, chunk.size)
                    if (n > 0) pcmOut.write(chunk, 0, n) else Thread.sleep(10)
                }
            }
        } catch (_: Throwable) {
        } finally {
            try { rec?.stop() } catch (_: Throwable) {}
            try { rec?.release() } catch (_: Throwable) {}
            if (!keepYield) resumeBridgeMicIfEnabled()
        }

        val pcm = pcmOut.toByteArray()
        val byteRate = sampleRate * chCount * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(StandardCharsets.US_ASCII))
            putInt(36 + pcm.size)
            put("WAVE".toByteArray(StandardCharsets.US_ASCII))
            put("fmt ".toByteArray(StandardCharsets.US_ASCII))
            putInt(16)
            putShort(1) // PCM
            putShort(chCount.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort((chCount * 2).toShort())
            putShort(16)
            put("data".toByteArray(StandardCharsets.US_ASCII))
            putInt(pcm.size)
        }.array()
        return header + pcm
    }

    private fun handleAudioParam(q: Map<String, String>): JSONObject {
        val am = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val prefs = appContext.getSharedPreferences(MinaBridgeService.PREFS_NAME, Context.MODE_PRIVATE)
        val res = JSONObject()
        q["set"]?.takeIf { it.isNotBlank() }?.let { kv ->
            am.setParameters(kv)
            res.put("appliedSet", kv)
            if (q["persist"] == "1") {
                prefs.edit().putString(MinaBridgeService.KEY_HAL_AUDIO_PARAM, kv).apply()
                res.put("persistedHalParam", kv)
            }
        }
        if (q["clear_hal"] == "1") {
            prefs.edit().remove(MinaBridgeService.KEY_HAL_AUDIO_PARAM).apply()
            res.put("clearedHalParam", true)
        }
        q["route"]?.toIntOrNull()?.let { r ->
            prefs.edit().putInt(MinaBridgeService.KEY_MIC_ROUTE, r).apply()
            res.put("savedMicRoute", r)
        }
        q["gain_x10"]?.toIntOrNull()?.let { g ->
            val clamped = g.coerceIn(5, 120)
            prefs.edit().putInt(MinaBridgeService.KEY_SW_GAIN_X10, clamped).apply()
            res.put("savedSwGainX10", clamped)
        }
        q["threshold"]?.toFloatOrNull()?.let { th ->
            val clamped = th.coerceIn(0.05f, 0.90f)
            prefs.edit().putFloat(MinaBridgeService.KEY_THRESHOLD, clamped).apply()
            res.put("savedThreshold", clamped.toDouble())
        }
        q["score"]?.toFloatOrNull()?.let { sc ->
            val clamped = sc.coerceIn(0.5f, 5.0f)
            prefs.edit().putFloat(MinaBridgeService.KEY_SCORE, clamped).apply()
            res.put("savedScore", clamped.toDouble())
        }
        q["kws"]?.let { kwsStr ->
            val enable = (kwsStr == "1" || kwsStr.equals("true", ignoreCase = true))
            val act = if (enable) MinaBridgeService.ACTION_START_LISTENING else MinaBridgeService.ACTION_PAUSE_LISTENING
            val svc = Intent(appContext, MinaBridgeService::class.java).setAction(act)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                appContext.startForegroundService(svc)
            } else {
                appContext.startService(svc)
            }
            res.put("kwsAction", act)
        }
        q["get"]?.takeIf { it.isNotBlank() }?.let { gk ->
            res.put("getResult", am.getParameters(gk))
        }
        if (q["reload"] == "1") {
            val svc = Intent(appContext, MinaBridgeService::class.java).setAction(MinaBridgeService.ACTION_RELOAD_CONFIG)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                appContext.startForegroundService(svc)
            } else {
                appContext.startService(svc)
            }
            res.put("reloaded", true)
        }
        res.put("activeHalParam", prefs.getString(MinaBridgeService.KEY_HAL_AUDIO_PARAM, "") ?: "")
        res.put("activeMicRoute", prefs.getInt(MinaBridgeService.KEY_MIC_ROUTE, 6))
        res.put("activeSwGainX10", prefs.getInt(MinaBridgeService.KEY_SW_GAIN_X10, 55))
        res.put("activeThreshold", prefs.getFloat(MinaBridgeService.KEY_THRESHOLD, 0.13f).toDouble())
        res.put("activeScore", prefs.getFloat(MinaBridgeService.KEY_SCORE, 2.0f).toDouble())
        return res
    }

    private fun handlePlayLocal(q: Map<String, String>): JSONObject {
        val path = q["path"]?.trim() ?: ""
        val stream = q["stream"]?.trim()?.lowercase() ?: "alarm"
        val vol = (q["vol"]?.toFloatOrNull() ?: 1.0f).coerceIn(0.05f, 1.0f)
        val res = JSONObject().put("path", path).put("stream", stream)
        if (path.isBlank() || !java.io.File(path).exists()) {
            return res.put("ok", false).put("error", "File not found: $path")
        }
        return try {
            val mp = MediaPlayer()
            val usage = when (stream) {
                "media", "music" -> AudioAttributes.USAGE_MEDIA
                "notif", "notification" -> AudioAttributes.USAGE_NOTIFICATION
                "voice" -> AudioAttributes.USAGE_VOICE_COMMUNICATION
                else -> AudioAttributes.USAGE_ALARM
            }
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(usage)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            mp.setDataSource(path)
            mp.prepare()
            val durMs = mp.duration
            mp.setVolume(vol, vol)
            mp.setOnCompletionListener { p ->
                try { p.release() } catch (_: Throwable) {}
            }
            mp.setOnErrorListener { p, _, _ ->
                try { p.release() } catch (_: Throwable) {}
                true
            }
            mp.start()
            res.put("ok", true).put("durationMs", durMs)
        } catch (t: Throwable) {
            res.put("ok", false).put("error", t.message ?: t.toString())
        }
    }

    @SuppressLint("MissingPermission")
    private fun handleLearnWake(q: Map<String, String>): JSONObject {
        val label = q["label"]?.trim()?.ifBlank { "Hi_Thỏ_Khờ" } ?: "Hi_Thỏ_Khờ"
        val ms = (q["ms"]?.toIntOrNull() ?: 3200).coerceIn(1500, 6000)
        val playBeep = (q["beep"] ?: "1") != "0"
        val playPath = q["play"]?.trim() ?: ""
        val vol = (q["vol"]?.toFloatOrNull() ?: 1.0f).coerceIn(0.1f, 1.0f)
        val r = MinaBridgeService.learnWakeVoiceSync(
            context = appContext,
            label = label,
            durationMs = ms,
            playBeep = playBeep,
            saveToKeywords = true,
            onReadyToRecord = {
                if (playPath.isNotBlank() && java.io.File(playPath).exists()) {
                    handlePlayLocal(mapOf("path" to playPath, "vol" to vol.toString(), "stream" to "alarm"))
                }
            }
        )
        return JSONObject()
            .put("ok", r.ok)
            .put("learned", r.learned)
            .put("tokens", r.tokens)
            .put("addedLine", r.addedLine)
            .put("peak", r.peak)
            .put("meanAbs", r.meanAbs)
            .put("message", r.message)
    }

    @SuppressLint("MissingPermission")
    private fun handleDecodePhonemes(q: Map<String, String>): JSONObject {
        val playPath = q["play"]?.trim() ?: ""
        val vol = (q["vol"]?.toFloatOrNull() ?: 1.0f).coerceIn(0.1f, 1.0f)
        val ms = (q["ms"]?.toIntOrNull() ?: 2600).coerceIn(800, 6000)
        val r = MinaBridgeService.learnWakeVoiceSync(
            context = appContext,
            label = "Hi_Thỏ_Khờ",
            durationMs = ms,
            playBeep = false,
            saveToKeywords = false,
            onReadyToRecord = {
                if (playPath.isNotBlank() && java.io.File(playPath).exists()) {
                    handlePlayLocal(mapOf("path" to playPath, "vol" to vol.toString(), "stream" to "alarm"))
                }
            }
        )
        return JSONObject()
            .put("play", playPath)
            .put("ms", ms)
            .put("ok", r.ok)
            .put("peak", r.peak)
            .put("meanAbs", r.meanAbs)
            .put("tokens", r.tokens)
    }

    private fun writeBinaryResponse(out: OutputStream, code: Int, contentType: String, bytes: ByteArray) {
        val header = buildString {
            append("HTTP/1.1 $code OK\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(header.toByteArray(StandardCharsets.UTF_8))
        if (bytes.isNotEmpty()) out.write(bytes)
        out.flush()
    }

    private fun writeHttpResponse(out: OutputStream, code: Int, contentType: String, body: String) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        val statusText = when (code) {
            200 -> "OK"
            202 -> "Accepted"
            else -> "Bad Request"
        }
        val header = buildString {
            append("HTTP/1.1 $code $statusText\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n")
            append("Access-Control-Allow-Headers: *\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(header.toByteArray(StandardCharsets.UTF_8))
        if (bytes.isNotEmpty()) {
            out.write(bytes)
        }
        out.flush()
    }
}
