import 'dart:convert';
import 'dart:math';

import 'package:flutter/material.dart';
import 'package:http/http.dart' as http;

import 'mina_platform.dart';

class MusicTrack {
  final String title;
  final String url;
  final bool isLiveStream;

  const MusicTrack({
    required this.title,
    required this.url,
    this.isLiveStream = false,
  });

  Map<String, String> toPlatformMap() => {'title': title, 'url': url};
}

class MusicCategory {
  final String id;
  final String name;
  final String subtitle;
  final IconData icon;
  final Color color;
  final List<String> keywords;
  final List<MusicTrack> liveStreams;
  final List<String> archiveIds;
  final bool shuffleTracks;

  const MusicCategory({
    required this.id,
    required this.name,
    required this.subtitle,
    required this.icon,
    required this.color,
    required this.keywords,
    this.liveStreams = const [],
    this.archiveIds = const [],
    this.shuffleTracks = true,
  });
}

class MusicPlayResult {
  final bool ok;
  final String categoryName;
  final String trackTitle;
  final int totalTracks;
  final String message;

  const MusicPlayResult({
    required this.ok,
    required this.categoryName,
    required this.trackTitle,
    required this.totalTracks,
    required this.message,
  });
}

/// Kho Nhạc Nền MCP cho Mina Visbot:
/// - Phát nhạc trực tiếp qua MediaPlayer nội bộ (GIỮ NGUYÊN KHUÔN MẶT MINA, KHÔNG MỞ YOUTUBE).
/// - Kết hợp kênh nhạc trực tuyến 24/7 (Zing Bolero, Chạm Radio, XONE FM, VOV3)
///   và kho hàng trăm bài MP3 đầy đủ trên Internet Archive (Thiếu nhi, Bolero, Nhạc trẻ, Trịnh,
///   Không lời, Lofi, Ru ngủ, Thiền, Dân ca, Cổ tích) + tìm kiếm động theo tên bài/ca sĩ.
class MinaMusicService {
  static const _ua =
      'Mozilla/5.0 (Linux; Android 8.1.0; Visbot) AppleWebKit/537.36 (KHTML, like Gecko) '
      'Chrome/120.0 Mobile Safari/537.36';

  static final Map<String, List<MusicTrack>> _archiveTrackCache = {};
  static final Random _rng = Random();

  static const List<MusicCategory> categories = [
    MusicCategory(
      id: 'thieu_nhi',
      name: 'Nhạc Thiếu Nhi',
      subtitle: '180+ bài Mầm Chồi Lá & Xuân Mai',
      icon: Icons.child_care_rounded,
      color: Color(0xFFFACC15),
      keywords: [
        'thieu nhi',
        'nhac cho be',
        'nhac be',
        'xuan mai',
        'mam choi la',
        'con co be be',
        'mot con vit',
        'chau len ba',
        'trung thu',
        'tre em',
        'kids',
      ],
      archiveIds: [
        'oh-christmas-tree',
        'lvcd346-xuan-mai-con-co-be-be-4-flac',
        'lvcd349-xuan-mai-con-co-be-be-7-flac',
        '09.-mua-goi-lua-dan-ca-thai-nguyen-xuan-mai',
        'top-nhac-trung-thu-cho-be-yeu',
      ],
    ),
    MusicCategory(
      id: 'bolero',
      name: 'Nhạc Bolero',
      subtitle: 'Zing Bolero 24/7 & 145+ bài Nhạc Vàng',
      icon: Icons.music_note_rounded,
      color: Color(0xFFF59E0B),
      keywords: [
        'bolero',
        'nhac vang',
        'tru tinh',
        'nhac sen',
        'nhac xua',
        'le quyen',
        'quang le',
        'tuan vu',
        'nhu quynh',
        'che linh',
      ],
      liveStreams: [
        MusicTrack(
          title: 'Zing Bolero 24/7',
          url: 'https://vnno-ne-3-tf-multi-playlist-zmp3.zmdcdn.me/BJ7DyJjfG_E/zhls/playback-realtime/audio/5bace800d4453d1b6454/audio.m3u8',
          isLiveStream: true,
        ),
      ],
      archiveIds: [
        'LeQuyen',
        'lien-khuc-nhac-vang-tru-tinh-song-ca-bolero-hay-nhat-2020-tuyen-chon-nhung-ca-khuc-vang-hay-nhat',
        '150CaKhucNhacVangBoleroHayNhatTongHopNhungCaSiTreHaiNgoaiHatNhacXua',
      ],
    ),
    MusicCategory(
      id: 'nhac_tre',
      name: 'Nhạc Trẻ V-Pop',
      subtitle: 'Chạm Radio, XONE FM 24/7 & V-Pop',
      icon: Icons.headphones_rounded,
      color: Color(0xFF00E5FF),
      keywords: [
        'nhac tre',
        'vpop',
        'v-pop',
        'nhac viet',
        'cham radio',
        'xone',
        'pop',
        'ballad',
        'nhac moi',
        'hit',
      ],
      liveStreams: [
        MusicTrack(
          title: 'Chạm Radio (Nhạc Trẻ 24/7)',
          url: 'https://vnno-ne-2-tf-multi-playlist-zmp3.zmdcdn.me/j20SDlO5EQk/zhls/playback-realtime/audio/59a2ee0ed24b3b15625a/audio.m3u8',
          isLiveStream: true,
        ),
        MusicTrack(
          title: 'XONE FM (V-Pop & US-UK 24/7)',
          url: 'https://vnno-ne-2-tf-multi-playlist-zmp3.zmdcdn.me/Wbo0diyYozY/zhls/playback-realtime/audio/e75e51f26db784e9dda6/audio.m3u8',
          isLiveStream: true,
        ),
      ],
      archiveIds: [
        'y-2mate.com-top-20-ca-khuc-nhac-tre-buon-nghe-la-nghien-nhac-buon-that-tinh-khon',
        'chuyen-cu-bo-qua-3-truc-nhan-ricky-star-mirinda-v-pop-hay-nhat-2021-v.-a-playlist-nhac-cua-tui',
      ],
    ),
    MusicCategory(
      id: 'nhac_remix',
      name: 'Nhạc Remix',
      subtitle: 'Nonstop, Việt Mix & Sôi Động',
      icon: Icons.equalizer_rounded,
      color: Color(0xFFEC4899),
      keywords: [
        'remix',
        'nonstop',
        'vinahouse',
        'viet mix',
        'soi dong',
        'nhac san',
        'dj',
        'nhay',
      ],
      archiveIds: [
        'nhac-tre-remix-2020-hay-nhat-hien-nay-nonstop-2020-bass-cuc-manh-viet-mix-nonstop-2020-vinahouse',
        'nonstop-2021-nua-doi-sau-nua-doi-au-co-doc-vuong-remix-nonstop-viet-mix-nhac-tre-remix-2021',
        'so-lam-2-remix-x-khac-biet-to-lon-remix-nonstop-vinahouse-nhac-tre-dj-remix-2021-moi-nhat',
      ],
    ),
    MusicCategory(
      id: 'nhac_trinh',
      name: 'Nhạc Trịnh',
      subtitle: '115 ca khúc Trịnh Công Sơn',
      icon: Icons.library_music_rounded,
      color: Color(0xFFA78BFA),
      keywords: ['nhac trinh', 'trinh cong son', 'khanh ly', 'ha trang', 'diem xua'],
      archiveIds: ['NhacTrinhCongSon'],
    ),
    MusicCategory(
      id: 'khong_loi',
      name: 'Nhạc Không Lời',
      subtitle: '180+ bản Hòa tấu, Piano, Guitar',
      icon: Icons.piano_rounded,
      color: Color(0xFF38BDF8),
      keywords: [
        'khong loi',
        'hoa tau',
        'piano',
        'guitar',
        'dan tranh',
        'co dien',
        'thu gian',
        'hoc bai',
        'tap trung',
        'instrumental',
      ],
      archiveIds: ['AlbumNhacKhongLoi', 'dan-tranh', 'nhac-piano'],
    ),
    MusicCategory(
      id: 'lofi_chill',
      name: 'Nhạc Lofi Chill',
      subtitle: 'Lofi Việt nhẹ nhàng & Chạm Radio',
      icon: Icons.nightlight_round,
      color: Color(0xFF818CF8),
      keywords: ['lofi', 'chill', 'nhe nhang', 'tam trang', 'ca phe', 'cafe', 'acoustic'],
      archiveIds: [
        'nhung-ban-lofi-viet-nhe-nhang-cuc-chill-nhac-lofi-chill-buon-nhat-2021-lofi-gay-nghien-tam-trang',
      ],
      liveStreams: [
        MusicTrack(
          title: 'Chạm Radio (Chill 24/7)',
          url: 'https://vnno-ne-2-tf-multi-playlist-zmp3.zmdcdn.me/j20SDlO5EQk/zhls/playback-realtime/audio/59a2ee0ed24b3b15625a/audio.m3u8',
          isLiveStream: true,
        ),
      ],
    ),
    MusicCategory(
      id: 'ru_ngu',
      name: 'Nhạc Ru Ngủ',
      subtitle: 'Chúc bé ngủ ngon & Hát ru dịu êm',
      icon: Icons.bedtime_rounded,
      color: Color(0xFF6366F1),
      keywords: ['ru ngu', 'ngu ngon', 'hat ru', 'di ngu', 'chuc be ngu ngon', 'lullaby'],
      archiveIds: [
        'chuc_be_ngu_ngon_dai_1h_chuc_em_ngu_ngon_1_gio_hat_ru_con_1_gio_chuc_be_ngu_ngon_dai_ljNn4L9qodI',
        'dan-tranh',
      ],
      shuffleTracks: false,
    ),
    MusicCategory(
      id: 'nhac_thien',
      name: 'Nhạc Thiền',
      subtitle: 'Tĩnh tâm, Hoa sen & An nhiên',
      icon: Icons.spa_rounded,
      color: Color(0xFF10B981),
      keywords: ['nhac thien', 'thien', 'tinh tam', 'phat giao', 'an nhien', 'niem phat', 'yoga'],
      archiveIds: ['nhac-thien-mp3', 'HoaSenNuocChayNhacThien', 'nhacthientinhtamannhientutaihoatau4588155'],
    ),
    MusicCategory(
      id: 'que_huong',
      name: 'Dân Ca & Quê Hương',
      subtitle: '53+ bài Quan họ & Nhạc quê hương',
      icon: Icons.landscape_rounded,
      color: Color(0xFF4ADE80),
      keywords: ['que huong', 'dan ca', 'quan ho', 'nhac do', 'cach mang', 'bac ninh', 'cai luong'],
      archiveIds: [
        'lk-dan-ca-quan-ho-bac-ninh-2020-ngoi-tua-man-thuyen-mc-ngoc-khanh-khien-trieu-nguoi-me',
        'liveshow-quang-le-tet-2021-ha-nh-phu-c-da-u-xua-n-full-program-hat-tren-que-huong-dac-biet',
      ],
    ),
    MusicCategory(
      id: 'co_tich',
      name: 'Truyện Cổ Tích',
      subtitle: '216 truyện cổ tích Việt Nam Audio',
      icon: Icons.auto_stories_rounded,
      color: Color(0xFFC084FC),
      keywords: ['co tich', 'truyen audio', 'nghe truyen', 'ke chuyen audio', 'truyen cho be'],
      archiveIds: ['kho-tang-truyen-co-tich-viet-nam.sna'],
    ),
  ];

  static MusicCategory? categoryById(String? id) {
    if (id == null || id.trim().isEmpty) return null;
    final clean = id.trim().toLowerCase();
    for (final c in categories) {
      if (c.id == clean) return c;
    }
    return null;
  }

  /// Phát theo mã thể loại (từ menu Kho Nhạc hoặc từ MCP).
  static Future<MusicPlayResult> playCategory(
    String categoryId, {
    String? songFilter,
    bool preferMp3OverLive = false,
  }) async {
    final cat = categoryById(categoryId) ?? categories.first;
    final tracks = <MusicTrack>[];

    // 1. Nếu có kênh live 24/7 và người dùng không yêu cầu tìm bài lẻ cụ thể -> đặt lên đầu phát tức thì (<1s)
    final filterText = (songFilter ?? '').trim();
    final hasFilter = filterText.isNotEmpty;
    if (!hasFilter && !preferMp3OverLive && cat.liveStreams.isNotEmpty) {
      tracks.addAll(cat.liveStreams);
    }

    // 2. Nạp thêm playlist MP3 đầy đủ từ Internet Archive (hỗ trợ Next/Prev/Auto-next & dự phòng khi live lỗi)
    final mp3Tracks = <MusicTrack>[];
    for (final id in cat.archiveIds) {
      final fetched = await _fetchArchiveMp3Tracks(id);
      mp3Tracks.addAll(fetched);
      // Nếu đã đủ nhiều bài để nghe liên tục (và không đang lọc bài cụ thể), dừng tải sớm để phản hồi thật nhanh!
      if (!hasFilter && mp3Tracks.length >= 25) break;
    }

    if (hasFilter && mp3Tracks.isNotEmpty) {
      final normFilter = normalizeVi(filterText);
      final words = normFilter.split(' ').where((w) => w.length >= 2).toList();
      final matched = <MusicTrack>[];
      final others = <MusicTrack>[];
      for (final t in mp3Tracks) {
        final nt = normalizeVi(t.title);
        final hit = nt.contains(normFilter) || (words.isNotEmpty && words.every((w) => nt.contains(w)));
        if (hit) {
          matched.add(t);
        } else {
          others.add(t);
        }
      }
      if (matched.isNotEmpty) {
        tracks.addAll(matched);
        if (cat.shuffleTracks && others.length > 1) others.shuffle(_rng);
        tracks.addAll(others.take(30));
      } else {
        if (cat.shuffleTracks && mp3Tracks.length > 1) mp3Tracks.shuffle(_rng);
        tracks.addAll(mp3Tracks.take(40));
      }
    } else if (mp3Tracks.isNotEmpty) {
      if (cat.shuffleTracks && mp3Tracks.length > 1) mp3Tracks.shuffle(_rng);
      tracks.addAll(mp3Tracks.take(40));
    }

    // Đảm bảo kênh live luôn có mặt ở cuối làm dự phòng nếu preferMp3OverLive = true
    if ((hasFilter || preferMp3OverLive) && cat.liveStreams.isNotEmpty) {
      tracks.addAll(cat.liveStreams);
    }

    if (tracks.isEmpty) {
      return MusicPlayResult(
        ok: false,
        categoryName: cat.name,
        trackTitle: '',
        totalTracks: 0,
        message: 'Không tải được danh sách nhạc ${cat.name}, anh kiểm tra lại kết nối Wi-Fi giúp em nhé.',
      );
    }

    final ok = await MinaPlatform.mediaPlayList(
      tracks.map((t) => t.toPlatformMap()).toList(),
      startIndex: 0,
      genre: cat.name,
    );
    final first = tracks.first;
    return MusicPlayResult(
      ok: ok,
      categoryName: cat.name,
      trackTitle: first.title,
      totalTracks: tracks.length,
      message: ok
          ? 'Đã bật ${cat.name}: "${first.title}" (${tracks.length} bài trong danh sách, giữ nguyên màn hình Mina).'
          : 'Không phát được "${first.title}".',
    );
  }

  /// Điểm vào thông minh cho MCP `self.music.play`:
  /// Chấp nhận cả thể loại (`category`) lẫn yêu cầu tự do (`query`: tên bài hát, ca sĩ, thể loại).
  static Future<MusicPlayResult> playByVoiceRequest({
    String? category,
    String? query,
  }) async {
    final rawCat = (category ?? '').trim();
    final rawQuery = (query ?? '').trim();

    // 1. Nếu AI truyền đúng mã thể loại và không có tên bài hát cụ thể -> phát ngay thể loại đó
    final explicitCat = categoryById(rawCat);
    if (explicitCat != null && rawQuery.isEmpty) {
      return playCategory(explicitCat.id);
    }

    final combined = rawQuery.isNotEmpty ? rawQuery : rawCat;
    if (combined.isEmpty) {
      // Người dùng chỉ nói chung chung "mở nhạc đi" -> phát Chạm Radio / Nhạc Trẻ 24/7
      return playCategory('nhac_tre');
    }

    final cleanedQuery = _stripCommandWords(combined);
    final norm = normalizeVi(cleanedQuery);

    // 2. Kiểm tra xem người dùng đang yêu cầu thể loại chung hay một bài hát/ca sĩ cụ thể
    final detectedCat = explicitCat ?? _matchCategory(norm);
    if (detectedCat != null && _isPureCategoryRequest(norm, detectedCat)) {
      return playCategory(detectedCat.id);
    }

    // 3. Người dùng yêu cầu một bài hát / ca sĩ cụ thể:
    //    (a) Nếu có thể loại gợi ý (vd "nhạc thiếu nhi bài 3 ngọn nến lung linh"), tìm trước trong kho MP3 thể loại đó
    if (detectedCat != null) {
      final songOnly = _removeCategoryKeywords(cleanedQuery, detectedCat);
      if (songOnly.length >= 2) {
        final inCat = await _searchInsideCategoryArchives(detectedCat, songOnly);
        if (inCat.isNotEmpty) {
          final ok = await MinaPlatform.mediaPlayList(
            inCat.map((t) => t.toPlatformMap()).toList(),
            startIndex: 0,
            genre: detectedCat.name,
          );
          if (ok) {
            return MusicPlayResult(
              ok: true,
              categoryName: detectedCat.name,
              trackTitle: inCat.first.title,
              totalTracks: inCat.length,
              message: 'Đã bật bài "${inCat.first.title}" trong kho ${detectedCat.name} (giữ nguyên màn hình Mina).',
            );
          }
        }
      }
    }

    //    (b) Tìm nhanh trong 2 kho lớn nhất (Nhạc Thiếu Nhi 156 bài + Bolero 139 bài) nếu khớp chính xác tên bài
    final quickLocal = await _searchQuickCuratedPools(cleanedQuery);
    if (quickLocal.isNotEmpty) {
      final ok = await MinaPlatform.mediaPlayList(
        quickLocal.map((t) => t.toPlatformMap()).toList(),
        startIndex: 0,
        genre: 'Kho nhạc Mina',
      );
      if (ok) {
        return MusicPlayResult(
          ok: true,
          categoryName: 'Kho nhạc Mina',
          trackTitle: quickLocal.first.title,
          totalTracks: quickLocal.length,
          message: 'Đã bật bài "${quickLocal.first.title}" từ kho nhạc Mina (giữ nguyên màn hình Mina).',
        );
      }
    }

    //    (c) Tìm kiếm động trên Internet Archive cho bài hát / ca sĩ bất kỳ
    final dynamicTracks = await _searchArchiveDynamic(cleanedQuery);
    if (dynamicTracks.isNotEmpty) {
      final ok = await MinaPlatform.mediaPlayList(
        dynamicTracks.map((t) => t.toPlatformMap()).toList(),
        startIndex: 0,
        genre: cleanedQuery,
      );
      if (ok) {
        return MusicPlayResult(
          ok: true,
          categoryName: 'Tìm nhạc: $cleanedQuery',
          trackTitle: dynamicTracks.first.title,
          totalTracks: dynamicTracks.length,
          message: 'Đã tìm và phát "${dynamicTracks.first.title}" (${dynamicTracks.length} bài, giữ nguyên màn hình Mina).',
        );
      }
    }

    //    (d) Dự phòng an toàn: phát thể loại gần nhất (không bao giờ chuyển sang YouTube!)
    return playCategory(detectedCat?.id ?? 'nhac_tre');
  }

  static Future<List<MusicTrack>> _searchInsideCategoryArchives(
    MusicCategory cat,
    String songQuery,
  ) async {
    final normQ = normalizeVi(songQuery);
    final words = normQ.split(' ').where((w) => w.length >= 2).toList();
    if (words.isEmpty) return const [];

    final allTracks = <MusicTrack>[];
    for (final id in cat.archiveIds) {
      allTracks.addAll(await _fetchArchiveMp3Tracks(id));
    }

    final matched = <MusicTrack>[];
    final rest = <MusicTrack>[];
    for (final t in allTracks) {
      final nt = normalizeVi(t.title);
      if (nt.contains(normQ) || words.every((w) => nt.contains(w))) {
        matched.add(t);
      } else {
        rest.add(t);
      }
    }
    if (matched.isEmpty) return const [];
    if (rest.length > 1) rest.shuffle(_rng);
    return [...matched, ...rest.take(25)];
  }

  static Future<List<MusicTrack>> _searchQuickCuratedPools(String query) async {
    final normQ = normalizeVi(query);
    final words = normQ.split(' ').where((w) => w.length >= 2).toList();
    if (words.isEmpty) return const [];

    // Kiểm tra các kho đã có trong RAM cache trước (0ms!)
    for (final tracks in _archiveTrackCache.values) {
      final matched = tracks.where((t) {
        final nt = normalizeVi(t.title);
        return nt.contains(normQ) || words.every((w) => nt.contains(w));
      }).toList();
      if (matched.isNotEmpty) {
        final rest = tracks.where((t) => !matched.contains(t)).take(20).toList();
        return [...matched, ...rest];
      }
    }
    return const [];
  }

  static Future<List<MusicTrack>> _searchArchiveDynamic(String query) async {
    try {
      final normQ = normalizeVi(query);
      if (normQ.isEmpty) return const [];
      final searchExpr = '("$query" OR "$normQ") AND mediatype:audio AND NOT subject:sachnoi';
      final uri = Uri.https('archive.org', '/advancedsearch.php', {
        'q': searchExpr,
        'fl[]': 'identifier',
        'sort[]': 'downloads desc',
        'rows': '6',
        'page': '1',
        'output': 'json',
      });
      final resp = await http.get(uri, headers: {'User-Agent': _ua}).timeout(const Duration(seconds: 7));
      if (resp.statusCode != 200) return const [];

      final data = jsonDecode(utf8.decode(resp.bodyBytes, allowMalformed: true)) as Map<String, dynamic>;
      final docs = ((data['response'] as Map?)?['docs'] as List?) ?? const [];
      final results = <MusicTrack>[];
      final words = normQ.split(' ').where((w) => w.length >= 2).toList();

      for (final d in docs) {
        final id = (d as Map?)?['identifier']?.toString() ?? '';
        if (id.isEmpty || id.endsWith('.sna')) continue;
        final tracks = await _fetchArchiveMp3Tracks(id);
        if (tracks.isEmpty) continue;
        // Ưu tiên bài có tiêu đề khớp nhất với câu hỏi
        tracks.sort((a, b) {
          final sa = _matchScore(normalizeVi(a.title), normQ, words);
          final sb = _matchScore(normalizeVi(b.title), normQ, words);
          return sb.compareTo(sa);
        });
        results.addAll(tracks.take(12));
        if (results.length >= 20) break;
      }
      return results;
    } catch (_) {
      return const [];
    }
  }

  static int _matchScore(String titleNorm, String queryNorm, List<String> words) {
    if (titleNorm == queryNorm) return 200;
    if (titleNorm.contains(queryNorm)) return 100;
    var hits = 0;
    for (final w in words) {
      if (titleNorm.contains(w)) hits++;
    }
    return hits * 15;
  }

  static Future<List<MusicTrack>> _fetchArchiveMp3Tracks(String identifier) async {
    final cached = _archiveTrackCache[identifier];
    if (cached != null && cached.isNotEmpty) {
      return List<MusicTrack>.from(cached);
    }
    try {
      final uri = Uri.https('archive.org', '/metadata/$identifier/files');
      final resp = await http.get(uri, headers: {'User-Agent': _ua}).timeout(const Duration(seconds: 8));
      if (resp.statusCode != 200) return const [];

      final map = jsonDecode(utf8.decode(resp.bodyBytes, allowMalformed: true)) as Map<String, dynamic>;
      final files = (map['result'] as List?) ?? const [];
      final tracks = <MusicTrack>[];
      final seenTitles = <String>{};

      for (final raw in files) {
        if (raw is! Map) continue;
        final name = (raw['name'] ?? '').toString();
        final lower = name.toLowerCase();
        if (!lower.endsWith('.mp3')) continue;
        if (lower.endsWith('_64kb.mp3') || lower.contains('__ia_thumb')) continue;

        final rawTitle = (raw['title'] ?? '').toString().trim();
        final title = _prettifyTrackTitle(rawTitle.isNotEmpty ? rawTitle : name);
        final key = normalizeVi(title);
        if (key.isEmpty || seenTitles.contains(key)) continue;
        seenTitles.add(key);

        tracks.add(MusicTrack(
          title: title,
          url: _buildArchiveFileUrl(identifier, name),
        ));
      }

      if (tracks.isNotEmpty) {
        _archiveTrackCache[identifier] = tracks;
      }
      return List<MusicTrack>.from(tracks);
    } catch (_) {
      return const [];
    }
  }

  static String _buildArchiveFileUrl(String identifier, String fileName) {
    final encodedPath = fileName.split('/').map(Uri.encodeComponent).join('/');
    return 'https://archive.org/download/$identifier/$encodedPath';
  }

  static String _prettifyTrackTitle(String raw) {
    var s = raw.split('/').last;
    s = s.replaceAll(RegExp(r'\.(mp3|m4a|ogg|flac|wav)$', caseSensitive: false), '');
    s = s.replaceAll(RegExp(r'^\d{1,3}[\.\-\s_]+'), '');
    s = s.replaceAll(RegExp(r'_128k.*$', caseSensitive: false), '');
    s = s.replaceAll(RegExp(r'-Copy$', caseSensitive: false), '');
    s = s.replaceAll('_', ' ').replaceAll(RegExp(r'\s+'), ' ').trim();
    if (s.length > 52) s = '${s.substring(0, 50).trim()}…';
    return s.isEmpty ? 'Bài hát Mina' : s;
  }

  static MusicCategory? _matchCategory(String normQuery) {
    MusicCategory? best;
    var bestLen = 0;
    for (final cat in categories) {
      for (final kw in cat.keywords) {
        if (normQuery.contains(kw) && kw.length > bestLen) {
          bestLen = kw.length;
          best = cat;
        }
      }
    }
    return best;
  }

  static bool _isPureCategoryRequest(String normQuery, MusicCategory cat) {
    var rem = normQuery;
    for (final kw in cat.keywords) {
      rem = rem.replaceAll(kw, ' ');
    }
    rem = rem
        .replaceAll(RegExp(r'\b(nhac|bai|hat|nghe|mo|bat|phat|cho|toi|minh|anh|em|be|con|nhe|di|hay|nhat|tuyen|chon|tap|lien|khuc|kenh|kho|tu|dong|di|nao|mot|vai|cac)\b'), ' ')
        .replaceAll(RegExp(r'\s+'), ' ')
        .trim();
    return rem.length <= 2;
  }

  static String _removeCategoryKeywords(String raw, MusicCategory cat) {
    var norm = normalizeVi(raw);
    for (final kw in cat.keywords) {
      norm = norm.replaceAll(kw, ' ');
    }
    return norm
        .replaceAll(RegExp(r'\b(nhac|bai|hat|cua|cho|be)\b'), ' ')
        .replaceAll(RegExp(r'\s+'), ' ')
        .trim();
  }

  static String _stripCommandWords(String raw) {
    var s = raw.trim();
    s = s.replaceAll(
      RegExp(
        r'^(mina\s*ơi[,\s]*|hãy\s+|làm\s+ơn\s+|cho\s+(mình|tôi|anh|em|bé|con)\s+nghe\s+|mở\s+nhạc\s+|bật\s+nhạc\s+|phát\s+nhạc\s+|nghe\s+nhạc\s+|mở\s+bài\s+|bật\s+bài\s+|phát\s+bài\s+|mở\s+|bật\s+|phát\s+)',
        caseSensitive: false,
      ),
      '',
    );
    s = s.replaceAll(RegExp(r'\s+(nhé|nha|đi|nào|giúp\s+\S+)$', caseSensitive: false), '');
    return s.trim();
  }

  static String normalizeVi(String text) {
    var s = text.toLowerCase();
    const map = <String, String>{
      'à': 'a', 'á': 'a', 'ả': 'a', 'ã': 'a', 'ạ': 'a',
      'ă': 'a', 'ằ': 'a', 'ắ': 'a', 'ẳ': 'a', 'ẵ': 'a', 'ặ': 'a',
      'â': 'a', 'ầ': 'a', 'ấ': 'a', 'ẩ': 'a', 'ẫ': 'a', 'ậ': 'a',
      'è': 'e', 'é': 'e', 'ẻ': 'e', 'ẽ': 'e', 'ẹ': 'e',
      'ê': 'e', 'ề': 'e', 'ế': 'e', 'ể': 'e', 'ễ': 'e', 'ệ': 'e',
      'ì': 'i', 'í': 'i', 'ỉ': 'i', 'ĩ': 'i', 'ị': 'i',
      'ò': 'o', 'ó': 'o', 'ỏ': 'o', 'õ': 'o', 'ọ': 'o',
      'ô': 'o', 'ồ': 'o', 'ố': 'o', 'ổ': 'o', 'ỗ': 'o', 'ộ': 'o',
      'ơ': 'o', 'ờ': 'o', 'ớ': 'o', 'ở': 'o', 'ỡ': 'o', 'ợ': 'o',
      'ù': 'u', 'ú': 'u', 'ủ': 'u', 'ũ': 'u', 'ụ': 'u',
      'ư': 'u', 'ừ': 'u', 'ứ': 'u', 'ử': 'u', 'ữ': 'u', 'ự': 'u',
      'ỳ': 'y', 'ý': 'y', 'ỷ': 'y', 'ỹ': 'y', 'ỵ': 'y',
      'đ': 'd',
    };
    final buf = StringBuffer();
    for (final ch in s.split('')) {
      buf.write(map[ch] ?? ch);
    }
    return buf
        .toString()
        .replaceAll(RegExp(r'[^a-z0-9]+'), ' ')
        .replaceAll(RegExp(r'\s+'), ' ')
        .trim();
  }
}
