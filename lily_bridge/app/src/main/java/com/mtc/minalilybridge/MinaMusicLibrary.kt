package com.mtc.minalilybridge

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

data class LilyMusicTrack(
    val title: String,
    val url: String,
    val isLiveStream: Boolean = false
)

data class LilyMusicCategory(
    val id: String,
    val name: String,
    val shortName: String,
    val subtitle: String,
    val colorHex: String,
    val keywords: List<String>,
    val liveStreams: List<LilyMusicTrack> = emptyList(),
    val archiveIds: List<String> = emptyList(),
    val shuffleTracks: Boolean = true
)

/**
 * Kho Nhạc Nền tích hợp cho Robot Lily VIP (giữ nguyên giao diện khuôn mặt Lily, KHÔNG mở YouTube).
 * Hỗ trợ 11 thể loại nhạc Việt (Thiếu nhi, Bolero Zing 24/7, Nhạc trẻ Chạm/XONE, Remix, Trịnh,
 * Không lời, Lofi, Ru ngủ, Thiền, Dân ca, 216 Cổ tích) + tìm bài trên Archive.org + Playlist tự chuyển bài.
 */
class MinaMusicLibrary(
    private val appContext: Context,
    private val onStateChanged: () -> Unit
) {
    companion object {
        private const val TAG = "LilyMusicLib"
        private const val UA =
            "Mozilla/5.0 (Linux; Android 8.1.0; Visbot) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

        val categories: List<LilyMusicCategory> = listOf(
            LilyMusicCategory(
                id = "thieu_nhi",
                name = "Nhạc Thiếu Nhi",
                shortName = "Thiếu nhi",
                subtitle = "180+ bài Mầm Chồi Lá & Xuân Mai",
                colorHex = "#EAB308",
                keywords = listOf(
                    "thieu nhi", "nhac cho be", "nhac be", "xuan mai", "mam choi la",
                    "con co be be", "mot con vit", "chau len ba", "trung thu", "tre em", "kids"
                ),
                archiveIds = listOf(
                    "oh-christmas-tree",
                    "lvcd346-xuan-mai-con-co-be-be-4-flac",
                    "lvcd349-xuan-mai-con-co-be-be-7-flac",
                    "09.-mua-goi-lua-dan-ca-thai-nguyen-xuan-mai",
                    "top-nhac-trung-thu-cho-be-yeu"
                )
            ),
            LilyMusicCategory(
                id = "bolero",
                name = "Nhạc Bolero",
                shortName = "Bolero",
                subtitle = "Zing Bolero 24/7 & 145+ bài Nhạc Vàng",
                colorHex = "#F59E0B",
                keywords = listOf(
                    "bolero", "nhac vang", "tru tinh", "nhac sen", "nhac xua",
                    "le quyen", "quang le", "tuan vu", "nhu quynh", "che linh"
                ),
                liveStreams = listOf(
                    LilyMusicTrack(
                        title = "Zing Bolero 24/7",
                        url = "https://vnno-ne-3-tf-multi-playlist-zmp3.zmdcdn.me/BJ7DyJjfG_E/zhls/playback-realtime/audio/5bace800d4453d1b6454/audio.m3u8",
                        isLiveStream = true
                    )
                ),
                archiveIds = listOf(
                    "LeQuyen",
                    "lien-khuc-nhac-vang-tru-tinh-song-ca-bolero-hay-nhat-2020-tuyen-chon-nhung-ca-khuc-vang-hay-nhat",
                    "150CaKhucNhacVangBoleroHayNhatTongHopNhungCaSiTreHaiNgoaiHatNhacXua"
                )
            ),
            LilyMusicCategory(
                id = "nhac_tre",
                name = "Nhạc Trẻ V-Pop",
                shortName = "Nhạc trẻ",
                subtitle = "Chạm Radio, XONE FM 24/7 & V-Pop",
                colorHex = "#06B6D4",
                keywords = listOf(
                    "nhac tre", "vpop", "v pop", "nhac viet", "cham radio",
                    "xone", "pop", "ballad", "nhac moi", "hit"
                ),
                liveStreams = listOf(
                    LilyMusicTrack(
                        title = "Chạm Radio (Nhạc Trẻ 24/7)",
                        url = "https://vnno-ne-2-tf-multi-playlist-zmp3.zmdcdn.me/j20SDlO5EQk/zhls/playback-realtime/audio/59a2ee0ed24b3b15625a/audio.m3u8",
                        isLiveStream = true
                    )
                ),
                archiveIds = listOf(
                    "y-2mate.com-top-20-ca-khuc-nhac-tre-buon-nghe-la-nghien-nhac-buon-that-tinh-khon",
                    "chuyen-cu-bo-qua-3-truc-nhan-ricky-star-mirinda-v-pop-hay-nhat-2021-v.-a-playlist-nhac-cua-tui"
                )
            ),
            LilyMusicCategory(
                id = "nhac_remix",
                name = "Nhạc Remix",
                shortName = "Remix",
                subtitle = "Nonstop, Việt Mix & Sôi Động",
                colorHex = "#EC4899",
                keywords = listOf("remix", "nonstop", "vinahouse", "viet mix", "soi dong", "nhac san", "dj"),
                archiveIds = listOf(
                    "nhac-tre-remix-2020-hay-nhat-hien-nay-nonstop-2020-bass-cuc-manh-viet-mix-nonstop-2020-vinahouse",
                    "nonstop-2021-nua-doi-sau-nua-doi-au-co-doc-vuong-remix-nonstop-viet-mix-nhac-tre-remix-2021"
                )
            ),
            LilyMusicCategory(
                id = "nhac_trinh",
                name = "Nhạc Trịnh",
                shortName = "Nhạc Trịnh",
                subtitle = "115 ca khúc Trịnh Công Sơn",
                colorHex = "#8B5CF6",
                keywords = listOf("nhac trinh", "trinh cong son", "khanh ly", "ha trang", "diem xua"),
                archiveIds = listOf("NhacTrinhCongSon")
            ),
            LilyMusicCategory(
                id = "khong_loi",
                name = "Nhạc Không Lời",
                shortName = "Không lời",
                subtitle = "180+ Hòa tấu, Piano, Guitar",
                colorHex = "#38BDF8",
                keywords = listOf("khong loi", "hoa tau", "piano", "guitar", "dan tranh", "co dien", "thu gian", "hoc bai", "instrumental"),
                archiveIds = listOf("AlbumNhacKhongLoi", "dan-tranh", "nhac-piano")
            ),
            LilyMusicCategory(
                id = "lofi_chill",
                name = "Nhạc Lofi Chill",
                shortName = "Lofi Chill",
                subtitle = "Lofi Việt nhẹ nhàng & Chạm Radio",
                colorHex = "#6366F1",
                keywords = listOf("lofi", "chill", "nhe nhang", "tam trang", "ca phe", "cafe", "acoustic"),
                archiveIds = listOf("nhung-ban-lofi-viet-nhe-nhang-cuc-chill-nhac-lofi-chill-buon-nhat-2021-lofi-gay-nghien-tam-trang"),
                liveStreams = listOf(
                    LilyMusicTrack(
                        title = "Chạm Radio (Chill 24/7)",
                        url = "https://vnno-ne-2-tf-multi-playlist-zmp3.zmdcdn.me/j20SDlO5EQk/zhls/playback-realtime/audio/59a2ee0ed24b3b15625a/audio.m3u8",
                        isLiveStream = true
                    )
                )
            ),
            LilyMusicCategory(
                id = "ru_ngu",
                name = "Nhạc Ru Ngủ",
                shortName = "Ru ngủ",
                subtitle = "Chúc bé ngủ ngon & Hát ru dịu êm",
                colorHex = "#4F46E5",
                keywords = listOf("ru ngu", "ngu ngon", "hat ru", "chuc be ngu ngon", "lullaby"),
                archiveIds = listOf(
                    "chuc_be_ngu_ngon_dai_1h_chuc_em_ngu_ngon_1_gio_hat_ru_con_1_gio_chuc_be_ngu_ngon_dai_ljNn4L9qodI",
                    "dan-tranh"
                ),
                shuffleTracks = false
            ),
            LilyMusicCategory(
                id = "nhac_thien",
                name = "Nhạc Thiền",
                shortName = "Thiền",
                subtitle = "Tĩnh tâm, Hoa sen & An nhiên",
                colorHex = "#10B981",
                keywords = listOf("nhac thien", "thien", "tinh tam", "phat giao", "an nhien", "niem phat", "yoga"),
                archiveIds = listOf("nhac-thien-mp3", "HoaSenNuocChayNhacThien", "nhacthientinhtamannhientutaihoatau4588155")
            ),
            LilyMusicCategory(
                id = "que_huong",
                name = "Dân Ca & Quê Hương",
                shortName = "Dân ca",
                subtitle = "Quan họ Bắc Ninh & Quê hương",
                colorHex = "#22C55E",
                keywords = listOf("que huong", "dan ca", "quan ho", "nhac do", "cach mang", "bac ninh", "cai luong"),
                archiveIds = listOf(
                    "lk-dan-ca-quan-ho-bac-ninh-2020-ngoi-tua-man-thuyen-mc-ngoc-khanh-khien-trieu-nguoi-me",
                    "liveshow-quang-le-tet-2021-ha-nh-phu-c-da-u-xua-n-full-program-hat-tren-que-huong-dac-biet"
                )
            ),
            LilyMusicCategory(
                id = "co_tich",
                name = "Truyện Cổ Tích",
                shortName = "Cổ tích",
                subtitle = "216 truyện cổ tích Việt Nam Audio",
                colorHex = "#A855F7",
                keywords = listOf("co tich", "truyen audio", "nghe truyen", "ke chuyen audio", "truyen cho be"),
                archiveIds = listOf("kho-tang-truyen-co-tich-viet-nam.sna")
            )
        )

        private val archiveCache = ConcurrentHashMap<String, List<LilyMusicTrack>>()

        fun categoryById(id: String?): LilyMusicCategory? {
            val clean = id?.trim()?.lowercase() ?: return null
            return categories.firstOrNull { it.id == clean }
        }

        fun normalizeVi(text: String): String {
            val s = text.lowercase()
            val map = mapOf(
                'à' to 'a', 'á' to 'a', 'ả' to 'a', 'ã' to 'a', 'ạ' to 'a',
                'ă' to 'a', 'ằ' to 'a', 'ắ' to 'a', 'ẳ' to 'a', 'ẵ' to 'a', 'ặ' to 'a',
                'â' to 'a', 'ầ' to 'a', 'ấ' to 'a', 'ẩ' to 'a', 'ẫ' to 'a', 'ậ' to 'a',
                'è' to 'e', 'é' to 'e', 'ẻ' to 'e', 'ẽ' to 'e', 'ẹ' to 'e',
                'ê' to 'e', 'ề' to 'e', 'ế' to 'e', 'ể' to 'e', 'ễ' to 'e', 'ệ' to 'e',
                'ì' to 'i', 'í' to 'i', 'ỉ' to 'i', 'ĩ' to 'i', 'ị' to 'i',
                'ò' to 'o', 'ó' to 'o', 'ỏ' to 'o', 'õ' to 'o', 'ọ' to 'o',
                'ô' to 'o', 'ồ' to 'o', 'ố' to 'o', 'ổ' to 'o', 'ỗ' to 'o', 'ộ' to 'o',
                'ơ' to 'o', 'ờ' to 'o', 'ớ' to 'o', 'ở' to 'o', 'ỡ' to 'o', 'ợ' to 'o',
                'ù' to 'u', 'ú' to 'u', 'ủ' to 'u', 'ũ' to 'u', 'ụ' to 'u',
                'ư' to 'u', 'ừ' to 'u', 'ứ' to 'u', 'ử' to 'u', 'ữ' to 'u', 'ự' to 'u',
                'ỳ' to 'y', 'ý' to 'y', 'ỷ' to 'y', 'ỹ' to 'y', 'ỵ' to 'y',
                'đ' to 'd'
            )
            val sb = StringBuilder(s.length)
            for (ch in s) {
                val mapped = map[ch] ?: ch
                if (mapped in 'a'..'z' || mapped in '0'..'9') {
                    sb.append(mapped)
                } else {
                    sb.append(' ')
                }
            }
            return sb.toString().replace(Regex("\\s+"), " ").trim()
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newCachedThreadPool()
    private val playerLock = Any()

    private var mediaPlayer: MediaPlayer? = null
    private var prepared: Boolean = false
    private var wantPlaying: Boolean = false
    private var playlist: List<LilyMusicTrack> = emptyList()
    private var playlistIndex: Int = 0
    private var consecutiveErrors: Int = 0
    private var currentVolume: Float = 1.0f
    private var pausedByAudioFocus: Boolean = false

    @Volatile
    var currentTitle: String = ""
        private set

    @Volatile
    var currentGenre: String = ""
        private set

    val isPlaying: Boolean
        get() = synchronized(playerLock) { mediaPlayer != null && wantPlaying }

    val playlistSize: Int
        get() = synchronized(playerLock) { playlist.size }

    @Suppress("DEPRECATION")
    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        synchronized(playerLock) {
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                    setVolumeLocked(0.14f)
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    if (prepared && mediaPlayer?.isPlaying == true) {
                        try {
                            mediaPlayer?.pause()
                            pausedByAudioFocus = true
                        } catch (_: Throwable) {
                        }
                    }
                }
                AudioManager.AUDIOFOCUS_GAIN -> {
                    setVolumeLocked(1.0f)
                    if (pausedByAudioFocus && wantPlaying) {
                        pausedByAudioFocus = false
                        try {
                            if (prepared) mediaPlayer?.start()
                        } catch (_: Throwable) {
                        }
                    }
                }
                AudioManager.AUDIOFOCUS_LOSS -> {
                    // Nếu ứng dụng khác chiếm hẳn audio focus (như YouTube/Zing), tạm dừng lịch sự
                    if (prepared && mediaPlayer?.isPlaying == true) {
                        try {
                            mediaPlayer?.pause()
                            wantPlaying = false
                        } catch (_: Throwable) {
                        }
                    }
                    onStateChanged()
                }
            }
        }
    }

    private fun setVolumeLocked(vol: Float) {
        currentVolume = vol.coerceIn(0f, 1f)
        try {
            mediaPlayer?.setVolume(currentVolume, currentVolume)
        } catch (_: Throwable) {
        }
    }

    @Suppress("DEPRECATION")
    private fun requestFocus() {
        try {
            val am = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        } catch (_: Throwable) {
        }
    }

    @Suppress("DEPRECATION")
    private fun abandonFocus() {
        try {
            val am = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.abandonAudioFocus(focusListener)
        } catch (_: Throwable) {
        }
    }

    fun playSingleStream(url: String, title: String, genre: String = "Radio", duckForTtsMs: Long = 0L): String {
        val ok = playTrackList(listOf(LilyMusicTrack(title, url, isLiveStream = true)), 0, genre, duckForTtsMs)
        return if (ok) "Đang phát $title (giữ nguyên khuôn mặt Lily)." else "Không mở được $title."
    }

    fun playTrackList(
        tracks: List<LilyMusicTrack>,
        startIndex: Int = 0,
        genre: String = "",
        duckForTtsMs: Long = 0L
    ): Boolean {
        if (tracks.isEmpty()) return false
        synchronized(playerLock) {
            playlist = tracks
            playlistIndex = startIndex.coerceIn(0, tracks.size - 1)
            currentGenre = genre
            consecutiveErrors = 0
            return playAtLocked(playlistIndex, duckForTtsMs)
        }
    }

    private fun playAtLocked(index: Int, duckForTtsMs: Long = 0L): Boolean {
        if (index !in playlist.indices) return false
        val track = playlist[index]
        stopInternalLocked(clearPlaylist = false)
        return try {
            requestFocus()
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            val headers = mapOf("User-Agent" to UA)
            mp.setDataSource(appContext, Uri.parse(track.url), headers)
            val initialVol = if (duckForTtsMs > 0L) 0.16f else 1.0f
            currentVolume = initialVol
            mp.setVolume(initialVol, initialVol)
            mp.setOnPreparedListener { p ->
                synchronized(playerLock) {
                    if (mediaPlayer !== p) return@setOnPreparedListener
                    prepared = true
                    consecutiveErrors = 0
                    if (wantPlaying) {
                        try {
                            p.start()
                        } catch (_: Throwable) {
                        }
                    }
                }
                if (duckForTtsMs > 0L) {
                    mainHandler.postDelayed({
                        synchronized(playerLock) {
                            if (mediaPlayer === p && wantPlaying) {
                                setVolumeLocked(1.0f)
                            }
                        }
                    }, duckForTtsMs)
                }
                onStateChanged()
            }
            mp.setOnCompletionListener { p ->
                synchronized(playerLock) {
                    if (mediaPlayer !== p) return@setOnCompletionListener
                    if (playlist.size > 1 && wantPlaying) {
                        playlistIndex = (playlistIndex + 1) % playlist.size
                        mainHandler.post {
                            synchronized(playerLock) {
                                playAtLocked(playlistIndex, 0L)
                            }
                        }
                    } else {
                        wantPlaying = false
                        onStateChanged()
                    }
                }
            }
            mp.setOnErrorListener { p, what, extra ->
                Log.w(TAG, "MediaPlayer error ($what/$extra) on ${track.title}")
                synchronized(playerLock) {
                    if (mediaPlayer !== p) return@setOnErrorListener true
                    consecutiveErrors++
                    if (playlist.size > 1 && consecutiveErrors < playlist.size.coerceAtMost(6) && wantPlaying) {
                        playlistIndex = (playlistIndex + 1) % playlist.size
                        mainHandler.postDelayed({
                            synchronized(playerLock) {
                                playAtLocked(playlistIndex, 0L)
                            }
                        }, 300L)
                    } else {
                        stopInternalLocked(clearPlaylist = false)
                    }
                }
                onStateChanged()
                true
            }
            mp.prepareAsync()
            mediaPlayer = mp
            prepared = false
            wantPlaying = true
            pausedByAudioFocus = false
            currentTitle = track.title
            Log.i(TAG, "Playing [${index + 1}/${playlist.size}] ${track.title} ($currentGenre)")
            onStateChanged()
            true
        } catch (e: Throwable) {
            Log.e(TAG, "playAtLocked failed: ${e.message}")
            stopInternalLocked(clearPlaylist = false)
            onStateChanged()
            false
        }
    }

    private fun stopInternalLocked(clearPlaylist: Boolean) {
        wantPlaying = false
        prepared = false
        pausedByAudioFocus = false
        mediaPlayer?.let { p ->
            try { p.stop() } catch (_: Throwable) {}
            try { p.release() } catch (_: Throwable) {}
        }
        mediaPlayer = null
        currentTitle = ""
        if (clearPlaylist) {
            playlist = emptyList()
            playlistIndex = 0
            currentGenre = ""
            abandonFocus()
        }
    }

    fun stop(): String {
        val prev = currentTitle
        synchronized(playerLock) {
            stopInternalLocked(clearPlaylist = true)
        }
        onStateChanged()
        return if (prev.isNotEmpty()) "Đã tắt nhạc ($prev)." else "Hiện không có nhạc đang phát."
    }

    fun pause(): String {
        synchronized(playerLock) {
            wantPlaying = false
            try {
                if (prepared && mediaPlayer?.isPlaying == true) mediaPlayer?.pause()
            } catch (_: Throwable) {
            }
        }
        onStateChanged()
        return "Đã tạm dừng nhạc."
    }

    fun resume(): String {
        synchronized(playerLock) {
            if (mediaPlayer != null) {
                wantPlaying = true
                setVolumeLocked(1.0f)
                try {
                    if (prepared) mediaPlayer?.start()
                } catch (_: Throwable) {
                }
                onStateChanged()
                return "Đang phát tiếp $currentTitle."
            } else if (playlist.isNotEmpty()) {
                playAtLocked(playlistIndex, 0L)
                return "Đang phát tiếp $currentTitle."
            }
        }
        return "Chưa có bài nhạc nào đang phát."
    }

    fun next(duckForTtsMs: Long = 0L): String {
        synchronized(playerLock) {
            if (playlist.isEmpty()) return "Chưa có danh sách nhạc để chuyển bài."
            playlistIndex = (playlistIndex + 1) % playlist.size
            consecutiveErrors = 0
            val ok = playAtLocked(playlistIndex, duckForTtsMs)
            return if (ok) "Đã chuyển sang bài tiếp theo: $currentTitle." else "Không chuyển được bài."
        }
    }

    fun previous(duckForTtsMs: Long = 0L): String {
        synchronized(playerLock) {
            if (playlist.isEmpty()) return "Chưa có danh sách nhạc để quay lại bài trước."
            playlistIndex = ((playlistIndex - 1) % playlist.size + playlist.size) % playlist.size
            consecutiveErrors = 0
            val ok = playAtLocked(playlistIndex, duckForTtsMs)
            return if (ok) "Đã quay lại bài trước: $currentTitle." else "Không quay lại được bài trước."
        }
    }

    fun playCategoryAsync(categoryId: String, onDone: ((String) -> Unit)? = null) {
        ioExecutor.execute {
            val msg = playCategorySync(categoryId, duckForTtsMs = 0L)
            onDone?.let { cb -> mainHandler.post { cb(msg) } }
        }
    }

    fun playCategorySync(categoryId: String, songFilter: String = "", duckForTtsMs: Long = 2200L): String {
        val cat = categoryById(categoryId) ?: categories.first()
        val tracks = ArrayList<LilyMusicTrack>()
        val filterClean = songFilter.trim()
        val hasFilter = filterClean.isNotEmpty()

        if (!hasFilter && cat.liveStreams.isNotEmpty()) {
            tracks.addAll(cat.liveStreams)
        }

        val mp3Tracks = ArrayList<LilyMusicTrack>()
        for (aid in cat.archiveIds) {
            mp3Tracks.addAll(fetchArchiveMp3Tracks(aid))
            if (!hasFilter && mp3Tracks.size >= 25) break
        }

        if (hasFilter && mp3Tracks.isNotEmpty()) {
            val normF = normalizeVi(filterClean)
            val words = normF.split(" ").filter { it.length >= 2 }
            val matched = ArrayList<LilyMusicTrack>()
            val rest = ArrayList<LilyMusicTrack>()
            for (t in mp3Tracks) {
                val nt = normalizeVi(t.title)
                if (nt.contains(normF) || (words.isNotEmpty() && words.all { nt.contains(it) })) {
                    matched.add(t)
                } else {
                    rest.add(t)
                }
            }
            if (matched.isNotEmpty()) {
                tracks.addAll(matched)
                if (cat.shuffleTracks && rest.size > 1) Collections.shuffle(rest)
                tracks.addAll(rest.take(30))
            } else {
                if (cat.shuffleTracks && mp3Tracks.size > 1) Collections.shuffle(mp3Tracks)
                tracks.addAll(mp3Tracks.take(40))
            }
        } else if (mp3Tracks.isNotEmpty()) {
            if (cat.shuffleTracks && mp3Tracks.size > 1) Collections.shuffle(mp3Tracks)
            tracks.addAll(mp3Tracks.take(40))
        }

        if (hasFilter && cat.liveStreams.isNotEmpty()) {
            tracks.addAll(cat.liveStreams)
        }

        if (tracks.isEmpty()) {
            return "Không tải được kho ${cat.name}, vui lòng kiểm tra Wi-Fi."
        }
        val ok = playTrackList(tracks, 0, cat.name, duckForTtsMs)
        return if (ok) {
            "Đã bật ${cat.name}: \"${tracks.first().title}\" (${tracks.size} bài, phát nền giữ nguyên khuôn mặt Lily — KHÔNG mở YouTube). Hãy xác nhận thật ngắn gọn 1 câu."
        } else {
            "Không phát được \"${tracks.first().title}\"."
        }
    }

    /**
     * Phiên bản không chặn HTTP (< 5ms) cho Lily HTTP MCP: lệnh điều khiển chạy ngay,
     * lệnh mở nhạc/thể loại chạy bất đồng bộ trên ioExecutor để tránh timeout 10s của Lily.
     */
    fun handleVoiceOrQueryAsync(rawQuery: String, explicitCategory: String = "", duckForTtsMs: Long = 2200L): String {
        val raw = rawQuery.trim()
        val norm = normalizeVi(raw)
        when {
            norm == "stop" || norm.contains("tat nhac") || norm.contains("dung nhac") || norm.contains("ngung nhac") -> return stop()
            norm == "pause" || norm.contains("tam dung") -> return pause()
            norm == "resume" || norm.contains("phat tiep") || norm.contains("tiep tuc") -> return resume()
            norm == "next" || norm.contains("bai tiep") || norm.contains("chuyen bai") || norm.contains("bai khac") -> return next(duckForTtsMs)
            norm == "previous" || norm == "prev" || norm.contains("bai truoc") -> return previous(duckForTtsMs)
            norm == "status" || norm.contains("dang phat gi") -> {
                return if (isPlaying) "Đang phát: $currentTitle ($currentGenre)." else "Hiện không có nhạc đang phát."
            }
        }
        val matchedCat = categoryById(explicitCategory)
            ?: matchCategory(raw)
            ?: categories.first() // Mặc định mở Nhạc Thiếu Nhi khi gọi /music không kèm tham số
        val queryToRun = if (raw.isEmpty() && explicitCategory.isEmpty()) matchedCat.id else raw
        ioExecutor.execute {
            try {
                handleVoiceOrQuery(queryToRun, explicitCategory.ifBlank { matchedCat.id }, duckForTtsMs)
            } catch (e: Throwable) {
                Log.w(TAG, "handleVoiceOrQueryAsync error: ${e.message}")
            }
        }
        return "Đang bật ${matchedCat.name} trực tiếp trên loa (giữ nguyên khuôn mặt Lily — KHÔNG mở YouTube). Hãy xác nhận thật ngắn gọn 1 câu."
    }

    /**
     * Điểm vào thông minh cho MCP `/music` & JSON-RPC `mina_music_play`.
     * Xử lý cả điều khiển (dừng, tạm dừng, tiếp tục, bài tiếp, bài trước), chọn thể loại, lẫn tìm theo tên bài/ca sĩ.
     */
    fun handleVoiceOrQuery(rawQuery: String, explicitCategory: String = "", duckForTtsMs: Long = 2200L): String {
        val raw = rawQuery.trim()
        val norm = normalizeVi(raw)

        // 1. Lệnh điều khiển nhạc
        when {
            norm == "stop" || norm == "tat" || norm == "tat nhac" || norm == "dung nhac" || norm == "dung lai" ->
                return stop()
            norm == "pause" || norm == "tam dung" ->
                return pause()
            norm == "resume" || norm == "phat tiep" || norm == "tiep tuc" ->
                return resume()
            norm == "next" || norm == "bai tiep" || norm == "bai tiep theo" || norm == "chuyen bai" || norm == "doi bai" ->
                return next(duckForTtsMs)
            norm == "prev" || norm == "previous" || norm == "bai truoc" ->
                return previous(duckForTtsMs)
            norm == "status" || norm == "dang phat gi" ->
                return if (isPlaying) "Đang phát: $currentTitle ($currentGenre)." else "Hiện không có nhạc đang phát."
        }

        val catById = categoryById(explicitCategory) ?: categoryById(norm.replace(" ", "_"))
        if (catById != null && (raw.isEmpty() || norm.replace(" ", "_") == catById.id)) {
            return playCategorySync(catById.id, "", duckForTtsMs)
        }

        val cleaned = stripCommandWords(raw.ifEmpty { explicitCategory })
        val cleanNorm = normalizeVi(cleaned)
        if (cleanNorm.isEmpty()) {
            return playCategorySync("nhac_tre", "", duckForTtsMs)
        }

        val detectedCat = catById ?: matchCategory(cleanNorm)
        if (detectedCat != null && isPureCategoryRequest(cleanNorm, detectedCat)) {
            return playCategorySync(detectedCat.id, "", duckForTtsMs)
        }

        // Tìm bài cụ thể trong thể loại khớp
        if (detectedCat != null) {
            val songOnly = removeCategoryKeywords(cleaned, detectedCat)
            if (songOnly.length >= 2) {
                val found = searchInsideCategory(detectedCat, songOnly)
                if (found.isNotEmpty()) {
                    val ok = playTrackList(found, 0, detectedCat.name, duckForTtsMs)
                    if (ok) {
                        return "Đã bật bài \"${found.first().title}\" trong kho ${detectedCat.name} (phát nền giữ nguyên khuôn mặt Lily). Hãy xác nhận thật ngắn."
                    }
                }
            }
        }

        // Tìm kiếm động trên Internet Archive cho bài hát / ca sĩ bất kỳ
        val dynamic = searchArchiveDynamic(cleaned)
        if (dynamic.isNotEmpty()) {
            val ok = playTrackList(dynamic, 0, cleaned, duckForTtsMs)
            if (ok) {
                return "Đã tìm và bật \"${dynamic.first().title}\" (${dynamic.size} bài, phát nền giữ nguyên khuôn mặt Lily). Hãy xác nhận thật ngắn."
            }
        }

        // Dự phòng an toàn: phát thể loại gần nhất (tuyệt đối không chuyển sang YouTube!)
        return playCategorySync(detectedCat?.id ?: "nhac_tre", "", duckForTtsMs)
    }

    private fun searchInsideCategory(cat: LilyMusicCategory, songQuery: String): List<LilyMusicTrack> {
        val normQ = normalizeVi(songQuery)
        val words = normQ.split(" ").filter { it.length >= 2 }
        if (words.isEmpty()) return emptyList()
        val all = ArrayList<LilyMusicTrack>()
        for (aid in cat.archiveIds) all.addAll(fetchArchiveMp3Tracks(aid))
        val matched = ArrayList<LilyMusicTrack>()
        val rest = ArrayList<LilyMusicTrack>()
        for (t in all) {
            val nt = normalizeVi(t.title)
            if (nt.contains(normQ) || words.all { nt.contains(it) }) matched.add(t) else rest.add(t)
        }
        if (matched.isEmpty()) return emptyList()
        if (rest.size > 1) Collections.shuffle(rest)
        return matched + rest.take(25)
    }

    private fun searchArchiveDynamic(query: String): List<LilyMusicTrack> {
        return try {
            val normQ = normalizeVi(query)
            if (normQ.isEmpty()) return emptyList()
            val expr = "(\"$query\" OR \"$normQ\") AND mediatype:audio AND NOT subject:sachnoi"
            val encQ = URLEncoder.encode(expr, "UTF-8")
            val url = "https://archive.org/advancedsearch.php?q=$encQ&fl[]=identifier&sort[]=downloads+desc&rows=5&page=1&output=json"
            val body = httpGetString(url, 6500) ?: return emptyList()
            val docs = JSONObject(body).optJSONObject("response")?.optJSONArray("docs") ?: return emptyList()
            val words = normQ.split(" ").filter { it.length >= 2 }
            val results = ArrayList<LilyMusicTrack>()
            for (i in 0 until docs.length()) {
                val id = docs.optJSONObject(i)?.optString("identifier", "") ?: ""
                if (id.isEmpty() || id.endsWith(".sna")) continue
                val tracks = fetchArchiveMp3Tracks(id).sortedByDescending { t ->
                    val nt = normalizeVi(t.title)
                    when {
                        nt == normQ -> 200
                        nt.contains(normQ) -> 100
                        else -> words.count { nt.contains(it) } * 15
                    }
                }
                results.addAll(tracks.take(10))
                if (results.size >= 18) break
            }
            results
        } catch (e: Throwable) {
            Log.w(TAG, "searchArchiveDynamic error: ${e.message}")
            emptyList()
        }
    }

    private fun fetchArchiveMp3Tracks(identifier: String): List<LilyMusicTrack> {
        archiveCache[identifier]?.let { if (it.isNotEmpty()) return ArrayList(it) }
        return try {
            val body = httpGetString("https://archive.org/metadata/$identifier/files", 7000) ?: return emptyList()
            val files = JSONObject(body).optJSONArray("result") ?: return emptyList()
            val tracks = ArrayList<LilyMusicTrack>()
            val seen = HashSet<String>()
            for (i in 0 until files.length()) {
                val obj = files.optJSONObject(i) ?: continue
                val name = obj.optString("name", "")
                val low = name.lowercase()
                if (!low.endsWith(".mp3") || low.endsWith("_64kb.mp3") || low.contains("__ia_thumb")) continue
                val rawTitle = obj.optString("title", "").trim()
                val title = prettifyTitle(if (rawTitle.isNotEmpty()) rawTitle else name)
                val key = normalizeVi(title)
                if (key.isEmpty() || !seen.add(key)) continue
                val encodedPath = name.split("/").joinToString("/") { seg ->
                    URLEncoder.encode(seg, "UTF-8").replace("+", "%20")
                }
                tracks.add(LilyMusicTrack(title, "https://archive.org/download/$identifier/$encodedPath"))
            }
            if (tracks.isNotEmpty()) archiveCache[identifier] = tracks
            ArrayList(tracks)
        } catch (e: Throwable) {
            Log.w(TAG, "fetchArchiveMp3Tracks($identifier) error: ${e.message}")
            emptyList()
        }
    }

    private fun httpGetString(urlStr: String, timeoutMs: Int): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("User-Agent", UA)
            }
            if (conn.responseCode != 200) return null
            BufferedReader(InputStreamReader(conn.inputStream, StandardCharsets.UTF_8)).use { it.readText() }
        } catch (_: Throwable) {
            null
        } finally {
            try { conn?.disconnect() } catch (_: Throwable) {}
        }
    }

    private fun prettifyTitle(raw: String): String {
        var s = raw.substringAfterLast('/')
        s = s.replace(Regex("\\.(mp3|m4a|ogg|flac|wav)$", RegexOption.IGNORE_CASE), "")
        s = s.replace(Regex("^\\d{1,3}[.\\-\\s_]+"), "")
        s = s.replace(Regex("_128k.*$", RegexOption.IGNORE_CASE), "")
        s = s.replace("_", " ").replace(Regex("\\s+"), " ").trim()
        if (s.length > 50) s = s.substring(0, 48).trim() + "…"
        return s.ifEmpty { "Bài hát" }
    }

    private fun matchCategory(normQuery: String): LilyMusicCategory? {
        var best: LilyMusicCategory? = null
        var bestLen = 0
        for (cat in categories) {
            for (kw in cat.keywords) {
                if (normQuery.contains(kw) && kw.length > bestLen) {
                    bestLen = kw.length
                    best = cat
                }
            }
        }
        return best
    }

    private fun isPureCategoryRequest(normQuery: String, cat: LilyMusicCategory): Boolean {
        var rem = normQuery
        for (kw in cat.keywords) rem = rem.replace(kw, " ")
        rem = rem.replace(
            Regex("\\b(nhac|bai|hat|nghe|mo|bat|phat|cho|toi|minh|anh|em|be|con|nhe|di|hay|nhat|tuyen|chon|tap|lien|khuc|kenh|kho|tu|dong|nao|mot|vai|cac)\\b"),
            " "
        ).replace(Regex("\\s+"), " ").trim()
        return rem.length <= 2
    }

    private fun removeCategoryKeywords(raw: String, cat: LilyMusicCategory): String {
        var norm = normalizeVi(raw)
        for (kw in cat.keywords) norm = norm.replace(kw, " ")
        return norm.replace(Regex("\\b(nhac|bai|hat|cua|cho|be)\\b"), " ")
            .replace(Regex("\\s+"), " ").trim()
    }

    private fun stripCommandWords(raw: String): String {
        var s = raw.trim()
        s = s.replace(
            Regex(
                "^(lily\\s*ơi[,\\s]*|mina\\s*ơi[,\\s]*|hãy\\s+|cho\\s+(mình|tôi|anh|em|bé|con)\\s+nghe\\s+|mở\\s+nhạc\\s+|bật\\s+nhạc\\s+|phát\\s+nhạc\\s+|nghe\\s+nhạc\\s+|mở\\s+bài\\s+|bật\\s+bài\\s+|phát\\s+bài\\s+|mở\\s+|bật\\s+|phát\\s+)",
                RegexOption.IGNORE_CASE
            ),
            ""
        )
        s = s.replace(Regex("\\s+(nhé|nha|đi|nào|giúp\\s+\\S+)$", RegexOption.IGNORE_CASE), "")
        return s.trim()
    }
}
