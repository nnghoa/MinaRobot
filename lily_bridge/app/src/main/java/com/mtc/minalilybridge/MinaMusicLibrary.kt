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
 * Kho Nhạc Nền siêu đa dạng tích hợp cho Robot Thỏ Khờ / Lily VIP (giữ nguyên khuôn mặt Lily, KHÔNG mở YouTube).
 * 16 thể loại với 2.000+ bản MP3 & 19 kênh Radio/Stream 24/7 đã xác thực trực tiếp:
 * Bolero & Nhạc Vàng, Nhạc Trẻ V-Pop, Remix/Vinahouse, Nhạc Trịnh & Nhạc Xưa, Không Lời/Piano/Guitar/Cổ Điển,
 * Lofi Chill/Cafe, Quê Hương/Dân Ca/Cải Lương/Nhạc Xuân, Nhạc Đỏ Cách Mạng, Âu Mỹ US-UK, Nhạc Hoa, Nhạc Hàn K-Pop,
 * Thiếu Nhi, Ru Ngủ, Thiền Tĩnh Tâm, 216 Truyện Cổ Tích, và Radio Việt Nam VOV/FM 24/7.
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
                id = "bolero",
                name = "Nhạc Bolero & Nhạc Vàng",
                shortName = "Bolero",
                subtitle = "Zing Bolero 24/7 & 350+ bài Lệ Quyên, Đan Nguyên, Quang Lê, Như Quỳnh, Trường Vũ, Chế Linh",
                colorHex = "#F59E0B",
                keywords = listOf(
                    "bolero", "bo le ro", "nhac vang", "tru tinh", "nhac sen", "nhac xua",
                    "le quyen", "quang le", "tuan vu", "nhu quynh", "che linh", "dan nguyen",
                    "truong vu", "phi nhung", "manh quynh", "giao linh", "duy khanh",
                    "thanh tuyen", "ngoc son", "to my", "duyen phan", "hai ngoai"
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
                    "DanNguyen",
                    "nhu-quynh-quang-le-lk-nuoc-cuon-hoa-troi-chuyen-tinh-nguoi-dan-ao",
                    "cd-tinh-khuc-le-huu-ha-ngoc-son",
                    "QuangLe_201710",
                    "03-con-hoang-truong-vu",
                    "y-2mate.com-nhu-quynh-nhung-tinh-khuc-lam-phuong",
                    "y-2mate.com-truong-vu-va-20-bai-nhac-vang-chon-loc-hay-nhat-su-nghiep-truong-vu-",
                    "lien-khuc-nhac-vang-tru-tinh-song-ca-bolero-hay-nhat-2020-tuyen-chon-nhung-ca-khuc-vang-hay-nhat",
                    "y-2mate.com-cd-quang-le-tam-doan-tam-su-nguoi-linh-tre-tinh-khuc-tran-thien-thanh",
                    "y-2mate.com-phi-nhung-hay-nha-t-2019-lie-n-khu-c-co-n-thuo-ng-rau-da-ng-mo-c-sau",
                    "y-2mate.com-tuyen-tap-dac-biet-giao-linh-va-nhung-ca-khuc-nhac-xua-buon-te-tai-buot-gia-con-tim",
                    "che-linh-tuyen-chon-dac-biet-30-bai-nhac-vang-xua-cuc-ghien",
                    "LinKhhcTuTnV12345678910CCHay",
                    "DuynPhhnVnVuMiTucNgiIThNngTuyitHnhBolerocScHayNhlt2017SdqoXjsQ3Lc",
                    "150CaKhucNhacVangBoleroHayNhatTongHopNhungCaSiTreHaiNgoaiHatNhacXua"
                )
            ),
            LilyMusicCategory(
                id = "nhac_tre",
                name = "Nhạc Trẻ V-Pop",
                shortName = "Nhạc trẻ",
                subtitle = "Chạm Radio 24/7, Mỹ Tâm, Sơn Tùng, Đan Trường & 140+ bài V-Pop",
                colorHex = "#06B6D4",
                keywords = listOf(
                    "nhac tre", "vpop", "v pop", "nhac viet", "cham radio", "xone",
                    "pop viet", "ballad", "nhac moi", "hit viet", "my tam", "son tung",
                    "dan truong", "ha anh tuan", "nhac buon", "that tinh"
                ),
                liveStreams = listOf(
                    LilyMusicTrack(
                        title = "Chạm Radio (Nhạc Trẻ 24/7)",
                        url = "https://vnno-ne-2-tf-multi-playlist-zmp3.zmdcdn.me/j20SDlO5EQk/zhls/playback-realtime/audio/59a2ee0ed24b3b15625a/audio.m3u8",
                        isLiveStream = true
                    ),
                    LilyMusicTrack(
                        title = "VOV3 Âm Nhạc 24/7",
                        url = "https://str.vov.gov.vn/vovlive/vov3.sdp_aac/playlist.m3u8",
                        isLiveStream = true
                    )
                ),
                archiveIds = listOf(
                    "part2popsky",
                    "NhacMoi",
                    "AlbumNhacTuyenDanTruongVol1-KiepVeSau",
                    "11-dau-chi-rieng-em-my-tam",
                    "my-tam-vol1-mai-yeu-2001-wav",
                    "MThhmBmnEmSEnTngMTP",
                    "y-2mate.com-top-20-ca-khuc-nhac-tre-buon-nghe-la-nghien-nhac-buon-that-tinh-khon",
                    "chuyen-cu-bo-qua-3-truc-nhan-ricky-star-mirinda-v-pop-hay-nhat-2021-v.-a-playlist-nhac-cua-tui"
                )
            ),
            LilyMusicCategory(
                id = "nhac_remix",
                name = "Nhạc Remix & Vinahouse",
                shortName = "Remix",
                subtitle = "100+ Nonstop, Việt Mix, Vinahouse & Dance EDM 24/7",
                colorHex = "#EC4899",
                keywords = listOf(
                    "remix", "nonstop", "vinahouse", "viet mix", "soi dong",
                    "nhac san", "dj", "edm", "dance", "bay phong", "bass manh"
                ),
                liveStreams = listOf(
                    LilyMusicTrack(
                        title = "181.fm Energy 98 Dance/EDM 24/7",
                        url = "https://listen.181fm.com/181-energy98_128k.mp3",
                        isLiveStream = true
                    )
                ),
                archiveIds = listOf(
                    "hen-yeu-andy-remix-minh-vuong-m-4-u-ft.-thuong-vo-em-no-anh-mot-cau-yeu-thuong-cho-mai-nay...",
                    "nonstop-viet-mix-noi-buon-cua-fa-lien-khuc-nhac-tre-hay-nhat-thang-10-2015",
                    "nhac-tre-remix-2020-hay-nhat-hien-nay-nonstop-2020-bass-cuc-manh-viet-mix-nonstop-2020-vinahouse",
                    "y-2mate.com-nhac-tre-remix-hay-nhat-hien-nay-nonstop-vinahouse-2020-lk-nhac-tre-_202011",
                    "so-lam-2-remix-x-khac-biet-to-lon-remix-nonstop-vinahouse-nhac-tre-dj-remix-2021-moi-nhat",
                    "nonstop-dj-2021-vinahouse-viet-mix-bass-cuc-phe-lk-viet-remix-chon-loc-bass-cang-2021-hay-nhat-p-2",
                    "nonstop-2021-nua-doi-sau-nua-doi-au-co-doc-vuong-remix-nonstop-viet-mix-nhac-tre-remix-2021"
                )
            ),
            LilyMusicCategory(
                id = "nhac_trinh",
                name = "Nhạc Trịnh & Nhạc Xưa",
                shortName = "Nhạc Trịnh",
                subtitle = "165+ ca khúc Trịnh Công Sơn, Khánh Ly, Bằng Kiều, Lam Phương",
                colorHex = "#8B5CF6",
                keywords = listOf(
                    "nhac trinh", "trinh cong son", "khanh ly", "ha trang", "diem xua",
                    "tien chien", "ngo thuy mien", "lam phuong", "bang kieu", "tuan ngoc", "cat bui"
                ),
                archiveIds = listOf(
                    "NhacTrinhCongSon",
                    "EmiBoMacConUongKhanhLyTrinhCongSonDownloadLossless500kbps320kbps128kbps32kbpsEmD",
                    "dong-song-lo-dang-bang-kieu",
                    "y-2mate.com-nhu-quynh-nhung-tinh-khuc-lam-phuong"
                )
            ),
            LilyMusicCategory(
                id = "khong_loi",
                name = "Nhạc Không Lời & Piano",
                shortName = "Không lời",
                subtitle = "Solo Piano 24/7, Classic Radio & 430+ bản Hòa tấu, Clayderman, Saxophone, Cổ điển",
                colorHex = "#38BDF8",
                keywords = listOf(
                    "khong loi", "hoa tau", "piano", "guitar", "saxophone", "dan tranh",
                    "co dien", "giao huong", "mozart", "beethoven", "clayderman", "thu gian",
                    "hoc bai", "lam viec", "instrumental", "classical"
                ),
                liveStreams = listOf(
                    LilyMusicTrack(
                        title = "Whisperings Solo Piano 24/7",
                        url = "https://pianosolo.streamguys1.com/live",
                        isLiveStream = true
                    ),
                    LilyMusicTrack(
                        title = "Venice Classic Radio 24/7",
                        url = "https://uk2.streamingpulse.com/ssl/vcr1",
                        isLiveStream = true
                    )
                ),
                archiveIds = listOf(
                    "AlbumNhacKhongLoi",
                    "DJ.Kamikaze---Richard.Clayderman--The.Anniversary.Collection",
                    "100ClassicalMusicMasterpieces",
                    "3HOURSRomanticRelaxingSaxophoneMusic.HealingBackgroundForStressReliefStudyLoveCafe_201705",
                    "dan-tranh",
                    "nhac-piano"
                )
            ),
            LilyMusicCategory(
                id = "lofi_chill",
                name = "Nhạc Lofi Chill & Cafe",
                shortName = "Lofi Chill",
                subtitle = "Groove Salad 24/7, Lush Relax, Chạm Radio & Lofi Việt Freak D",
                colorHex = "#6366F1",
                keywords = listOf(
                    "lofi", "lo fi", "chill", "nhe nhang", "tam trang",
                    "ca phe", "cafe", "acoustic", "nhac mua", "freak d"
                ),
                liveStreams = listOf(
                    LilyMusicTrack(
                        title = "SomaFM Groove Salad (Chill/Lofi 24/7)",
                        url = "https://ice1.somafm.com/groovesalad-128-mp3",
                        isLiveStream = true
                    ),
                    LilyMusicTrack(
                        title = "SomaFM Lush (Vocal Chill 24/7)",
                        url = "https://ice1.somafm.com/lush-128-mp3",
                        isLiveStream = true
                    ),
                    LilyMusicTrack(
                        title = "Chạm Radio (Chill 24/7)",
                        url = "https://vnno-ne-2-tf-multi-playlist-zmp3.zmdcdn.me/j20SDlO5EQk/zhls/playback-realtime/audio/59a2ee0ed24b3b15625a/audio.m3u8",
                        isLiveStream = true
                    )
                ),
                archiveIds = listOf(
                    "nua-doi-sau-nua-doi-dau...-co-doc-vuong-lofi-lofi-viet-nam-2021-nhac-lofi-nhe-nhang-cuc-chill",
                    "nhung-ban-lofi-viet-nhe-nhang-cuc-chill-nhac-lofi-chill-buon-nhat-2021-lofi-gay-nghien-tam-trang",
                    "nhung-ban-lofi-viet-nhe-nhang-cuc-chill-nhac-lofi-chill-buon-nhat-2021-lofi-gay-nghien-hay-nhat",
                    "ke-dien-tin-vao-tinh-yeu-danh-mat-em-ke-mong-mo...-nhac-lofi-chill-buon-hay-nhat-cua-freak-d-7",
                    "nhung-ban-lofi-freak-d-mix-nhe-nhang-cuc-chill-danh-mat-em-the-thai-nhac-lofi-viet-buon-nhat-2020"
                )
            ),
            LilyMusicCategory(
                id = "que_huong",
                name = "Dân Ca, Quê Hương & Cải Lương",
                shortName = "Dân ca",
                subtitle = "120+ bài Quan họ Bắc Ninh, Anh Thơ, Tân cổ Cải lương & Nhạc Xuân",
                colorHex = "#22C55E",
                keywords = listOf(
                    "que huong", "dan ca", "quan ho", "bac ninh", "cai luong",
                    "tan co", "vong co", "anh tho", "nhac xuan", "nhac tet", "mien tay"
                ),
                archiveIds = listOf(
                    "lk-dan-ca-quan-ho-bac-ninh-2020-ngoi-tua-man-thuyen-mc-ngoc-khanh-khien-trieu-nguoi-me",
                    "tau-ve-que-huong-anh-tho-tuyen-tap-nhac-tru-tinh-que-huong-hay-nhat",
                    "liveshow-quang-le-tet-2021-ha-nh-phu-c-da-u-xua-n-full-program-hat-tren-que-huong-dac-biet",
                    "phi-nhung-manh-quynh-tan-co-buong-cau-que-ngoai",
                    "VietnameseTraditionalMusicRadioProgram2012",
                    "NhacXuan_201802",
                    "y-2mate.com-lien-khuc-xuan-2021-hay-nhat-nhac-tet-2021-nhac-xuan-tan-suu-2021-mo",
                    "nhac-xuan-paris-by-night-vol.-1"
                )
            ),
            LilyMusicCategory(
                id = "nhac_do",
                name = "Nhạc Đỏ & Cách Mạng",
                shortName = "Nhạc đỏ",
                subtitle = "190+ bài Trọng Tấn & Tuyển tập Cách mạng hào hùng",
                colorHex = "#EF4444",
                keywords = listOf(
                    "nhac do", "cach mang", "trong tan", "hao hung", "tien quan ca",
                    "dat nuoc", "truong son", "bo doi"
                ),
                archiveIds = listOf(
                    "70NamTinhCaTrongTanNhacVietNam",
                    "peto-nonstop-lien-khuc-nhac-do-remix"
                )
            ),
            LilyMusicCategory(
                id = "au_my",
                name = "Nhạc Âu Mỹ US-UK",
                shortName = "Âu Mỹ",
                subtitle = "181.fm Love Songs & Awesome 80s 24/7 + 105+ Tình khúc bất hủ, Westlife, BSB",
                colorHex = "#0EA5E9",
                keywords = listOf(
                    "au my", "us uk", "usuk", "tieng anh", "nhac anh", "quoc te",
                    "english", "love song", "westlife", "backstreet", "80s", "90s", "nhac ngoai"
                ),
                liveStreams = listOf(
                    LilyMusicTrack(
                        title = "181.fm The Heart (Love Songs 24/7)",
                        url = "https://listen.181fm.com/181-heart_128k.mp3",
                        isLiveStream = true
                    ),
                    LilyMusicTrack(
                        title = "181.fm Awesome 80s (US-UK 24/7)",
                        url = "https://listen.181fm.com/181-awesome80s_128k.mp3",
                        isLiveStream = true
                    )
                ),
                archiveIds = listOf(
                    "GLORYOFLOVE_201601",
                    "BackstreetBoysEverybodyBackstreetsBackOfficialVideo_201706",
                    "WestlifeFullAlbumWestlife",
                    "WestlifeFullAlbumCoastToCoast"
                )
            ),
            LilyMusicCategory(
                id = "nhac_hoa",
                name = "Nhạc Hoa & Cổ Phong",
                shortName = "Nhạc Hoa",
                subtitle = "BIG B C-Pop 24/7 + 95+ bài Đặng Lệ Quân, Nhạc Hoa lời Việt & Cổ phong",
                colorHex = "#F43F5E",
                keywords = listOf(
                    "nhac hoa", "trung quoc", "cpop", "co phong", "co trang",
                    "dang le quan", "teresa teng", "hoa loi viet", "sao truc"
                ),
                liveStreams = listOf(
                    LilyMusicTrack(
                        title = "BIG B Radio C-Pop 24/7",
                        url = "https://antares.dribbcast.com/proxy/cpop?mp=/s",
                        isLiveStream = true
                    )
                ),
                archiveIds = listOf(
                    "audition-teresa-teng-2010-wav",
                    "teresa_31",
                    "teresa_23",
                    "teresa_teng_01",
                    "teresa_teng_02",
                    "teresa_04",
                    "nhac-hoa-khong-loi-01",
                    "nu-hong-mong-manh-999-doa-hong-lien-khuc-nhac-hoa-loi-viet-remix-no-i-tie-ng-tho-i-7-x-8-x-9-x_202103"
                )
            ),
            LilyMusicCategory(
                id = "nhac_han",
                name = "Nhạc Hàn K-Pop",
                shortName = "K-Pop",
                subtitle = "BIG B K-Pop 24/7 + 350+ ca khúc K-Pop & Ballad Hàn",
                colorHex = "#D946EF",
                keywords = listOf(
                    "nhac han", "han quoc", "kpop", "k pop", "bts", "blackpink", "kdrama", "ost han"
                ),
                liveStreams = listOf(
                    LilyMusicTrack(
                        title = "BIG B Radio K-Pop 24/7",
                        url = "https://antares.dribbcast.com/proxy/kpop?mp=/s",
                        isLiveStream = true
                    )
                ),
                archiveIds = listOf(
                    "BTS-Songs-Update-5",
                    "BTS-Solo-Cover",
                    "bts-boyz-with-fun",
                    "BTS-soft-mellow",
                    "bts-popular"
                )
            ),
            LilyMusicCategory(
                id = "thieu_nhi",
                name = "Nhạc Thiếu Nhi",
                shortName = "Thiếu nhi",
                subtitle = "260+ bài Xuân Mai, Mầm Chồi Lá & Nhạc cho bé",
                colorHex = "#EAB308",
                keywords = listOf(
                    "thieu nhi", "nhac cho be", "nhac be", "xuan mai", "mam choi la",
                    "con co be be", "mot con vit", "chau len ba", "trung thu", "tre em", "kids"
                ),
                archiveIds = listOf(
                    "bong-hoa-mung-co-xuan-mai-bai-hat-lyrics-128k-2023-05-30-t-171153.756_202408",
                    "lvcd346-xuan-mai-con-co-be-be-4-flac",
                    "lvcd349-xuan-mai-con-co-be-be-7-flac",
                    "09.-mua-goi-lua-dan-ca-thai-nguyen-xuan-mai",
                    "top-nhac-trung-thu-cho-be-yeu",
                    "oh-christmas-tree"
                )
            ),
            LilyMusicCategory(
                id = "ru_ngu",
                name = "Nhạc Ru Ngủ & Ngủ Ngon",
                shortName = "Ru ngủ",
                subtitle = "Drone Zone 24/7 + 55+ bản Sóng Delta, Chúc bé ngủ ngon & Hát ru",
                colorHex = "#4F46E5",
                keywords = listOf(
                    "ru ngu", "ngu ngon", "hat ru", "chuc be ngu ngon",
                    "lullaby", "de ngu", "ngu sau", "sleep"
                ),
                liveStreams = listOf(
                    LilyMusicTrack(
                        title = "SomaFM Drone Zone (Sleep Ambient 24/7)",
                        url = "https://ice1.somafm.com/dronezone-128-mp3",
                        isLiveStream = true
                    )
                ),
                archiveIds = listOf(
                    "chuc_be_ngu_ngon_dai_1h_chuc_em_ngu_ngon_1_gio_hat_ru_con_1_gio_chuc_be_ngu_ngon_dai_ljNn4L9qodI",
                    "RelaxingSleepMusic.DeltaWavesBinauralBeatsHealingForDeepSleepStressReliefMeditation",
                    "deep-sleep-music-for-stress-relief",
                    "BabySleepSong",
                    "LullabiesLullabyForBabiesToGoToSleepBabySongSleepMusicBaby",
                    "dan-tranh"
                ),
                shuffleTracks = false
            ),
            LilyMusicCategory(
                id = "nhac_thien",
                name = "Nhạc Thiền & Tĩnh Tâm",
                shortName = "Thiền",
                subtitle = "40+ bản Thiền Tĩnh Tâm, 528Hz Chữa lành, Hoa sen & Yoga",
                colorHex = "#10B981",
                keywords = listOf(
                    "nhac thien", "thien", "tinh tam", "phat giao", "an nhien",
                    "niem phat", "yoga", "chua lanh", "528hz", "spa"
                ),
                liveStreams = listOf(
                    LilyMusicTrack(
                        title = "SomaFM Drone Zone (Thiền Tĩnh Tâm 24/7)",
                        url = "https://ice1.somafm.com/dronezone-128-mp3",
                        isLiveStream = true
                    )
                ),
                archiveIds = listOf(
                    "nhac-thien-mp3",
                    "528hzrepairsdnabringspositivetransformationsolfeggiosleepmusic_202003",
                    "RelaxingHarpMusicSleepMusicMeditationMusicSpaMusicStudyMusicInstrumentalMusic49",
                    "HoaSenNuocChayNhacThien",
                    "nhacthientinhtamannhientutaihoatau4588155"
                )
            ),
            LilyMusicCategory(
                id = "co_tich",
                name = "Truyện Cổ Tích",
                shortName = "Cổ tích",
                subtitle = "216 truyện cổ tích Việt Nam Audio",
                colorHex = "#A855F7",
                keywords = listOf(
                    "co tich", "truyen audio", "nghe truyen", "ke chuyen audio", "truyen cho be"
                ),
                archiveIds = listOf("kho-tang-truyen-co-tich-viet-nam.sna")
            ),
            LilyMusicCategory(
                id = "radio_vn",
                name = "Đài Radio Việt Nam 24/7",
                shortName = "Radio VN",
                subtitle = "VOV3, VOV1, VOV2, VOV Giao Thông HN/HCM & FM Hà Nội 90/96 MHz",
                colorHex = "#14B8A6",
                keywords = listOf(
                    "radio", "vov", "vov1", "vov2", "vov3", "giao thong",
                    "dai phat thanh", "fm ha noi", "tin tuc radio"
                ),
                liveStreams = listOf(
                    LilyMusicTrack(
                        title = "Đài VOV3 Âm Nhạc",
                        url = "https://str.vov.gov.vn/vovlive/vov3.sdp_aac/playlist.m3u8",
                        isLiveStream = true
                    ),
                    LilyMusicTrack(
                        title = "FM Hà Nội 90 MHz",
                        url = "http://14.162.146.90:8000/HANOI90",
                        isLiveStream = true
                    ),
                    LilyMusicTrack(
                        title = "FM Hà Nội 96 MHz",
                        url = "http://222.252.21.96:8000/HANOI96",
                        isLiveStream = true
                    ),
                    LilyMusicTrack(
                        title = "VOV Giao Thông Hà Nội",
                        url = "https://play.vovgiaothong.vn/live/gthn/playlist.m3u8",
                        isLiveStream = true
                    ),
                    LilyMusicTrack(
                        title = "VOV Giao Thông TP.HCM",
                        url = "https://play.vovgiaothong.vn/live/gthcm/playlist.m3u8",
                        isLiveStream = true
                    ),
                    LilyMusicTrack(
                        title = "Đài VOV1 Thời Sự",
                        url = "https://str.vov.gov.vn/vovlive/vov1vov5Vietnamese.sdp_aac/playlist.m3u8",
                        isLiveStream = true
                    ),
                    LilyMusicTrack(
                        title = "Đài VOV2 Văn Hóa",
                        url = "https://str.vov.gov.vn/vovlive/vov2.sdp_aac/playlist.m3u8",
                        isLiveStream = true
                    )
                ),
                shuffleTracks = false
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
                    if (playlist.size > 1 && consecutiveErrors < playlist.size.coerceAtMost(10) && wantPlaying) {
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
        val cat = categoryById(categoryId) ?: categoryById("bolero") ?: categories.first()
        val tracks = ArrayList<LilyMusicTrack>()
        val filterClean = songFilter.trim()
        val hasFilter = filterClean.isNotEmpty()

        // Ưu tiên phát ngay kênh Live 24/7 nếu không lọc bài cụ thể (hoặc lọc kênh radio cụ thể)
        if (!hasFilter && cat.liveStreams.isNotEmpty()) {
            tracks.addAll(cat.liveStreams)
        } else if (hasFilter && cat.liveStreams.isNotEmpty()) {
            val nf = normalizeVi(filterClean)
            val matchedLive = cat.liveStreams.filter { normalizeVi(it.title).contains(nf) }
            if (matchedLive.isNotEmpty()) {
                tracks.addAll(matchedLive)
            }
        }

        // Trộn nhiều album khác nhau trong cùng thể loại để danh sách phong phú (không chỉ lặp 1 album!)
        val mp3Tracks = ArrayList<LilyMusicTrack>()
        val orderedIds = ArrayList(cat.archiveIds)
        if (hasFilter) {
            val nf = normalizeVi(filterClean)
            val words = nf.split(" ").filter { it.length >= 2 }
            orderedIds.sortByDescending { aid ->
                val na = normalizeVi(aid)
                when {
                    na.contains(nf.replace(" ", "")) || na.contains(nf) -> 100
                    else -> words.count { na.contains(it) } * 20
                }
            }
            for (aid in orderedIds.take(6)) {
                mp3Tracks.addAll(fetchArchiveMp3Tracks(aid))
                if (mp3Tracks.size >= 80) break
            }
        } else {
            if (cat.shuffleTracks && orderedIds.size > 1) Collections.shuffle(orderedIds)
            val albumsToSample = orderedIds.take(4)
            for (aid in albumsToSample) {
                val list = fetchArchiveMp3Tracks(aid)
                if (list.isNotEmpty()) {
                    if (cat.shuffleTracks && list.size > 1) Collections.shuffle(list)
                    mp3Tracks.addAll(list.take(16))
                }
                if (mp3Tracks.size >= 55) break
            }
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
                tracks.addAll(rest.take(35))
            } else {
                if (cat.shuffleTracks && mp3Tracks.size > 1) Collections.shuffle(mp3Tracks)
                tracks.addAll(mp3Tracks.take(45))
            }
        } else if (mp3Tracks.isNotEmpty()) {
            if (cat.shuffleTracks && mp3Tracks.size > 1) Collections.shuffle(mp3Tracks)
            tracks.addAll(mp3Tracks.take(50))
        }

        if (hasFilter && cat.liveStreams.isNotEmpty()) {
            for (ls in cat.liveStreams) {
                if (tracks.none { it.url == ls.url }) tracks.add(ls)
            }
        }

        if (tracks.isEmpty()) {
            return "Không tải được kho ${cat.name}, vui lòng kiểm tra Wi-Fi."
        }
        val ok = playTrackList(tracks, 0, cat.name, duckForTtsMs)
        return if (ok) {
            "Đã bật ${cat.name}: \"${tracks.first().title}\" (${tracks.size} bài/kênh, phát nền giữ nguyên khuôn mặt Lily — KHÔNG mở YouTube). Hãy xác nhận thật ngắn gọn 1 câu."
        } else {
            "Không phát được \"${tracks.first().title}\"."
        }
    }

    /**
     * Phiên bản không chặn HTTP (< 5ms) cho Lily HTTP MCP & Agent Skill:
     * lệnh điều khiển chạy ngay; lệnh mở nhạc/thể loại/tìm bài chạy bất đồng bộ trên ioExecutor.
     */
    fun handleVoiceOrQueryAsync(rawQuery: String, explicitCategory: String = "", duckForTtsMs: Long = 2200L): String {
        val raw = rawQuery.trim()
        val norm = normalizeVi(raw)
        when {
            norm == "stop" || norm.contains("tat nhac") || norm.contains("dung nhac") || norm.contains("ngung nhac") || norm.contains("tat dai") || norm.contains("tat radio") ->
                return stop()
            norm == "pause" || norm.contains("tam dung") -> return pause()
            norm == "resume" || norm.contains("phat tiep") || norm.contains("tiep tuc") -> return resume()
            norm == "next" || norm.contains("bai tiep") || norm.contains("chuyen bai") || norm.contains("bai khac") || norm.contains("doi bai") ->
                return next(duckForTtsMs)
            norm == "previous" || norm == "prev" || norm.contains("bai truoc") -> return previous(duckForTtsMs)
            norm == "status" || norm.contains("dang phat gi") -> {
                return if (isPlaying) "Đang phát: $currentTitle ($currentGenre)." else "Hiện không có nhạc đang phát."
            }
        }

        val explicitCat = categoryById(explicitCategory)
        val matchedCat = explicitCat ?: if (norm.isNotEmpty()) matchCategory(norm) else null
        val effectiveCat = matchedCat ?: if (raw.isEmpty()) (categoryById("bolero") ?: categories.first()) else null

        val queryToRun = if (raw.isEmpty() && explicitCategory.isEmpty()) effectiveCat?.id ?: "bolero" else raw
        // CHỈ truyền explicitCategory khi người dùng thực sự chỉ định thể loại (không ép sai thể loại khi đang tìm tên bài hát!)
        val catToPass = explicitCat?.id ?: ""
        ioExecutor.execute {
            try {
                handleVoiceOrQuery(queryToRun, catToPass, duckForTtsMs)
            } catch (e: Throwable) {
                Log.w(TAG, "handleVoiceOrQueryAsync error: ${e.message}")
            }
        }
        val label = effectiveCat?.name ?: "\"${stripCommandWords(raw).ifBlank { raw }}\""
        return "Đang bật $label trực tiếp trên loa (giữ nguyên khuôn mặt Lily — KHÔNG mở YouTube). Hãy xác nhận thật ngắn gọn 1 câu."
    }

    /**
     * Điểm vào thông minh cho MCP `/music` & JSON-RPC `mina_music_play`.
     * Xử lý điều khiển (dừng, tạm dừng, tiếp tục, bài tiếp, bài trước), 16 thể loại nhạc & tìm theo tên bài/ca sĩ bất kỳ.
     */
    fun handleVoiceOrQuery(rawQuery: String, explicitCategory: String = "", duckForTtsMs: Long = 2200L): String {
        val raw = rawQuery.trim()
        val norm = normalizeVi(raw)

        // 1. Lệnh điều khiển nhạc
        when {
            norm == "stop" || norm == "tat" || norm.contains("tat nhac") || norm.contains("dung nhac") || norm.contains("ngung nhac") || norm == "dung lai" || norm.contains("tat radio") || norm.contains("tat dai") ->
                return stop()
            norm == "pause" || norm.contains("tam dung") ->
                return pause()
            norm == "resume" || norm.contains("phat tiep") || norm.contains("tiep tuc") ->
                return resume()
            norm == "next" || norm.contains("bai tiep") || norm.contains("chuyen bai") || norm.contains("doi bai") || norm.contains("bai khac") ->
                return next(duckForTtsMs)
            norm == "prev" || norm == "previous" || norm.contains("bai truoc") ->
                return previous(duckForTtsMs)
            norm == "status" || norm.contains("dang phat gi") ->
                return if (isPlaying) "Đang phát: $currentTitle ($currentGenre)." else "Hiện không có nhạc đang phát."
        }

        val catById = categoryById(explicitCategory) ?: categoryById(norm.replace(" ", "_"))
        if (catById != null && (raw.isEmpty() || norm.replace(" ", "_") == catById.id)) {
            return playCategorySync(catById.id, "", duckForTtsMs)
        }

        val cleaned = stripCommandWords(raw.ifEmpty { explicitCategory })
        val cleanNorm = normalizeVi(cleaned)
        if (cleanNorm.isEmpty()) {
            return playCategorySync("bolero", "", duckForTtsMs)
        }

        val detectedCat = catById ?: matchCategory(cleanNorm)
        if (detectedCat != null && isPureCategoryRequest(cleanNorm, detectedCat)) {
            return playCategorySync(detectedCat.id, "", duckForTtsMs)
        }

        // Tìm bài hoặc ca sĩ cụ thể trong thể loại khớp (vd: "mở nhạc bolero Lệ Quyên", "mở radio VOV1")
        if (detectedCat != null) {
            val songOnly = removeCategoryKeywords(cleaned, detectedCat)
            if (songOnly.length >= 2) {
                val found = searchInsideCategory(detectedCat, songOnly)
                if (found.isNotEmpty()) {
                    val ok = playTrackList(found, 0, detectedCat.name, duckForTtsMs)
                    if (ok) {
                        return "Đã bật \"${found.first().title}\" trong kho ${detectedCat.name} (phát nền giữ nguyên khuôn mặt Lily). Hãy xác nhận thật ngắn."
                    }
                }
            }
            // Nếu ca sĩ (như Lệ Quyên, Đan Nguyên, Quang Lê, Mỹ Tâm, Sơn Tùng...) chính là keyword của thể loại -> lọc ưu tiên trong thể loại đó!
            return playCategorySync(detectedCat.id, cleaned, duckForTtsMs)
        }

        // Tìm kiếm động trên Internet Archive cho bài hát / ca sĩ bất kỳ (lọc bỏ sách nói / fanfic)
        val dynamic = searchArchiveDynamic(cleaned)
        if (dynamic.isNotEmpty()) {
            val ok = playTrackList(dynamic, 0, cleaned, duckForTtsMs)
            if (ok) {
                return "Đã tìm và bật \"${dynamic.first().title}\" (${dynamic.size} bài, phát nền giữ nguyên khuôn mặt Lily). Hãy xác nhận thật ngắn."
            }
        }

        // Dự phòng an toàn: phát kho Bolero / Nhạc Trẻ (tuyệt đối không nhảy sang Thiếu nhi hay YouTube!)
        return playCategorySync(detectedCat?.id ?: "nhac_tre", "", duckForTtsMs)
    }

    private fun searchInsideCategory(cat: LilyMusicCategory, songQuery: String): List<LilyMusicTrack> {
        val normQ = normalizeVi(songQuery)
        val words = normQ.split(" ").filter { it.length >= 2 }
        if (words.isEmpty()) return emptyList()

        val matchedLive = cat.liveStreams.filter { t ->
            val nt = normalizeVi(t.title)
            nt.contains(normQ) || words.all { nt.contains(it) }
        }
        if (matchedLive.isNotEmpty()) {
            return matchedLive + cat.liveStreams.filterNot { it in matchedLive }
        }

        val all = ArrayList<LilyMusicTrack>()
        val orderedIds = ArrayList(cat.archiveIds).sortedByDescending { aid ->
            val na = normalizeVi(aid)
            if (na.contains(normQ.replace(" ", "")) || na.contains(normQ)) 100
            else words.count { na.contains(it) } * 20
        }
        for (aid in orderedIds.take(6)) {
            all.addAll(fetchArchiveMp3Tracks(aid))
            if (all.size >= 120) break
        }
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
            val expr = "(\"$query\" OR \"$normQ\") AND mediatype:audio AND NOT subject:sachnoi AND NOT title:audiobook AND NOT title:fanfic"
            val encQ = URLEncoder.encode(expr, "UTF-8")
            val url = "https://archive.org/advancedsearch.php?q=$encQ&fl[]=identifier&sort[]=downloads+desc&rows=6&page=1&output=json"
            val body = httpGetString(url, 6500) ?: return emptyList()
            val docs = JSONObject(body).optJSONObject("response")?.optJSONArray("docs") ?: return emptyList()
            val words = normQ.split(" ").filter { it.length >= 2 }
            val results = ArrayList<LilyMusicTrack>()
            for (i in 0 until docs.length()) {
                val id = docs.optJSONObject(i)?.optString("identifier", "") ?: ""
                if (id.isEmpty() || id.endsWith(".sna") || id.contains("audiobook", ignoreCase = true) || id.startsWith("gtaaudio_")) continue
                val tracks = fetchArchiveMp3Tracks(id).sortedByDescending { t ->
                    val nt = normalizeVi(t.title)
                    when {
                        nt == normQ -> 200
                        nt.contains(normQ) -> 100
                        else -> words.count { nt.contains(it) } * 15
                    }
                }
                results.addAll(tracks.take(10))
                if (results.size >= 20) break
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
            Regex("\\b(nhac|bai|hat|nghe|mo|bat|phat|cho|toi|minh|anh|em|chi|be|con|nhe|nha|di|hay|nhat|tuyen|chon|tap|lien|khuc|kenh|kho|tu|dong|nao|mot|vai|cac|giup|voi|thu|xem)\\b"),
            " "
        ).replace(Regex("\\s+"), " ").trim()
        return rem.length <= 2
    }

    private fun removeCategoryKeywords(raw: String, cat: LilyMusicCategory): String {
        var norm = normalizeVi(raw)
        for (kw in cat.keywords) norm = norm.replace(kw, " ")
        return norm.replace(Regex("\\b(nhac|bai|hat|cua|cho|be|chi|em|mo|bat|phat|nghe)\\b"), " ")
            .replace(Regex("\\s+"), " ").trim()
    }

    private fun stripCommandWords(raw: String): String {
        var s = raw.trim()
        s = s.replace(
            Regex(
                "^(thỏ\\s*khờ\\s*ơi[,\\s]*|lily\\s*ơi[,\\s]*|mina\\s*ơi[,\\s]*|hãy\\s+|giúp\\s+(mình|chị|em|anh|tôi)\\s+|cho\\s+(mình|chị|tôi|anh|em|bé|con)\\s+(nghe|mở|bật)\\s+|mở\\s+nhạc\\s+|bật\\s+nhạc\\s+|phát\\s+nhạc\\s+|nghe\\s+nhạc\\s+|mở\\s+bài\\s+|bật\\s+bài\\s+|phát\\s+bài\\s+|mở\\s+đài\\s+|mở\\s+|bật\\s+|phát\\s+|nghe\\s+)",
                RegexOption.IGNORE_CASE
            ),
            ""
        )
        s = s.replace(Regex("\\s+(nhé|nha|đi|nào|với|giúp\\s+\\S+|cho\\s+chị\\s*mina|cho\\s+chị)$", RegexOption.IGNORE_CASE), "")
        return s.trim()
    }
}
