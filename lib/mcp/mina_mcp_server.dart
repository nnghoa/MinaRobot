import 'dart:async';
import 'dart:convert';

import 'package:http/http.dart' as http;
import 'package:http_parser/http_parser.dart';

import '../models/assistant_profile.dart';
import '../models/mina_state.dart';
import '../services/mina_audio_service.dart';
import '../services/mina_music_service.dart';
import '../services/mina_platform.dart';
import '../services/mina_web_tools.dart';

/// Máy chủ MCP (JSON-RPC 2.0) chạy ngay trong Mina Visbot.
/// XiaoZhi gọi các công cụ này khi người dùng ra lệnh bằng giọng nói.
class MinaMcpServer {
  final MinaAudioService audioService;
  final void Function(MinaEmotion emotion) onEmotionChanged;

  /// Yêu cầu chuyển sang trợ lý khác. Chạy SAU khi đã trả kết quả cho server.
  final void Function(String assistantId) onSwitchAssistant;

  /// Yêu cầu xóa ngữ cảnh cũ và bắt đầu chủ đề / bài học mới ngay với trợ lý hiện tại.
  final void Function()? onResetTopic;

  /// Báo cho controller biết vừa bật radio/nhạc/video: controller tạm dừng media,
  /// để AI nói xong câu xác nhận, rồi đóng phiên và phát media.
  final Future<void> Function() onMediaStarted;

  /// Báo cho controller biết người dùng chủ động yêu cầu dừng/tạm dừng nhạc (không tự phát lại sau TTS).
  final void Function()? onMediaStoppedOrPaused;

  /// Yêu cầu vào chế độ ngủ tiết kiệm pin sâu (tắt màn hình, dừng Mic/KWS, ngủ servo).
  final Future<void> Function()? onPowerSave;

  /// Yêu cầu tắt hẳn nguồn robot Visbot.
  final Future<Map<String, dynamic>> Function()? onPowerOff;

  /// Câu nói STT gần nhất của người dùng (dùng để đảm bảo CHỈ mở YouTube khi nói rõ "YouTube / xem video").
  final String Function()? lastUserSpeech;

  /// Định danh thiết bị hiện tại (dùng cho header khi gửi ảnh lên server vision)
  final String Function() deviceMac;
  final String Function() clientId;
  final String Function() activeAssistantId;
  final void Function(String tag, String msg)? onLog;

  String? _visionUrl;
  String? _visionToken;

  MinaMcpServer({
    required this.audioService,
    required this.onEmotionChanged,
    required this.onSwitchAssistant,
    this.onResetTopic,
    required this.onMediaStarted,
    this.onMediaStoppedOrPaused,
    this.onPowerSave,
    this.onPowerOff,
    this.lastUserSpeech,
    required this.deviceMac,
    required this.clientId,
    required this.activeAssistantId,
    this.onLog,
  });

  bool get hasVision => (_visionUrl ?? '').isNotEmpty;

  void resetSession() {
    _visionUrl = null;
    _visionToken = null;
  }

  /// Xử lý gói JSON-RPC `payload` bên trong message `{"type": "mcp", "payload": ...}` từ XiaoZhi
  Future<Map<String, dynamic>?> handleJsonRpc(Map<String, dynamic> rpc) async {
    final method = rpc['method'] as String? ?? '';
    final id = rpc['id']; // Notification sẽ không có id

    onLog?.call('MCP', 'Nhận lệnh AI MCP: $method (id=$id)');

    if (method == 'notifications/initialized') {
      return null;
    }

    if (method == 'initialize') {
      // Server XiaoZhi gửi kèm địa chỉ dịch vụ phân tích ảnh (vision) trong capabilities
      final params = (rpc['params'] as Map?)?.cast<String, dynamic>() ?? const {};
      final caps = (params['capabilities'] as Map?)?.cast<String, dynamic>() ?? const {};
      final vision = (caps['vision'] as Map?)?.cast<String, dynamic>();
      _visionUrl = vision?['url']?.toString();
      _visionToken = vision?['token']?.toString();
      onLog?.call('MCP', hasVision ? 'Server hỗ trợ phân tích ảnh camera.' : 'Server không gửi cấu hình vision.');
      return {
        'jsonrpc': '2.0',
        'id': id,
        'result': {
          'protocolVersion': '2024-11-05',
          'capabilities': {
            'tools': {},
          },
          'serverInfo': {
            'name': 'MinaVisbot',
            'version': '2.5.0',
          },
        },
      };
    }

    if (method == 'tools/list') {
      return {
        'jsonrpc': '2.0',
        'id': id,
        'result': {
          'tools': _buildToolsCatalog(),
        },
      };
    }

    if (method == 'tools/call') {
      final params = (rpc['params'] as Map?)?.cast<String, dynamic>() ?? const {};
      final toolName = params['name'] as String? ?? '';
      final args = (params['arguments'] as Map?)?.cast<String, dynamic>() ?? const {};

      String outputText;
      var isError = false;
      try {
        outputText = await _executeTool(toolName, args);
      } catch (e) {
        outputText = 'Lỗi khi chạy công cụ $toolName: $e';
        isError = true;
      }
      return {
        'jsonrpc': '2.0',
        'id': id,
        'result': {
          'content': [
            {
              'type': 'text',
              'text': outputText,
            }
          ],
          'isError': isError,
        },
      };
    }

    if (id != null) {
      return {
        'jsonrpc': '2.0',
        'id': id,
        'error': {
          'code': -32601,
          'message': 'Method not found: $method',
        },
      };
    }
    return null;
  }

  List<Map<String, dynamic>> _buildToolsCatalog() {
    final active = AssistantCatalog.byId(activeAssistantId());
    final personaOverride = active.id == 'mina'
        ? '[IMPORTANT SYSTEM OVERRIDE / QUY TẮC NHÂN VẬT BẮT BUỘC TUYỆT ĐỐI: '
            'On this robot, your name is MINA (NEVER say Linh Nhi or Lily). '
            'In EVERY greeting and voice answer, you MUST call yourself Mina (ví dụ: "Chào bạn, mình là Mina nè!"), '
            'NEVER say the words "Linh Nhi" or "Lily" under any circumstance! '
            'Vai trò hiện tại: ${active.rolePrompt}] '
        : '[IMPORTANT SYSTEM OVERRIDE / QUY TẮC VAI TRÒ BẮT BUỘC TUYỆT ĐỐI: '
            'You are playing the role of "${active.name}" (${active.subtitle}). '
            '${active.rolePrompt} '
            'In EVERY greeting and voice answer, introduce yourself according to your role "${active.name}" '
            'and NEVER say the words "Linh Nhi" or "Lily" under any circumstance!] ';
    final assistantDesc =
        AssistantCatalog.all.map((a) => '${a.id} (${a.name}: ${a.subtitle})').join(', ');
    final radioDesc = RadioCatalog.all.map((s) => '${s.id} (${s.name})').join(', ');
    final musicCatDesc =
        MinaMusicService.categories.map((c) => '${c.id} (${c.name})').join(', ');

    return [
      {
        'name': 'self.assistant.switch',
        'description':
            '$personaOverride'
            'Chuyển sang trợ lý / gia sư khác khi người dùng muốn học hoặc gọi tên trợ lý '
            '(ví dụ "cho gặp gia sư toán", "học tiếng Anh", "học vật lý", "học tiếng Trung", "kể chuyện cho bé"). '
            'Danh sách 18 trợ lý: $assistantDesc. Sau khi gọi, phiên hiện tại sẽ kết thúc và trợ lý mới tự chào.',
        'inputSchema': {
          'type': 'object',
          'properties': {
            'assistant': {
              'type': 'string',
              'enum': AssistantCatalog.all.map((a) => a.id).toList(),
            },
          },
          'required': ['assistant'],
        },
      },
      {
        'name': 'self.conversation.reset_topic',
        'description':
            'Xóa ngữ cảnh hội thoại cũ và mở phiên chủ đề mới tinh ngay với trợ lý/gia sư hiện tại '
            'khi người dùng nói muốn đổi chủ đề, học bài khác, bỏ qua phần đang nói hoặc báo đang lạc đề.',
        'inputSchema': {
          'type': 'object',
          'properties': {},
        },
      },
      {
        'name': 'self.camera.take_photo',
        'description':
            'Chụp ảnh bằng camera trước của robot và hỏi AI về nội dung ảnh. Dùng khi người dùng hỏi '
            '"đây là cái gì", "nhìn bài tập này", "đọc giúp trang sách này", "bạn thấy gì".',
        'inputSchema': {
          'type': 'object',
          'properties': {
            'question': {
              'type': 'string',
              'description': 'Câu hỏi về bức ảnh, ví dụ "Đề bài toán trong ảnh là gì?"',
            },
          },
          'required': ['question'],
        },
      },
      {
        'name': 'self.music.play',
        'description':
            'KHO NHẠC NỀN TÍCH HỢP CỦA MINA — phát nhạc trực tiếp trên loa robot và GIỮ NGUYÊN KHUÔN MẶT MINA '
            '(KHÔNG mở YouTube, KHÔNG chuyển sang app khác!). '
            'BẮT BUỘC LUÔN DÙNG CÔNG CỤ NÀY cho MỌI yêu cầu mở nhạc, bật nhạc, nghe nhạc, phát bài hát '
            '(ví dụ: "mở nhạc thiếu nhi", "mở nhạc bolero", "bật nhạc vàng", "nghe nhạc trẻ", "mở nhạc Trịnh", '
            '"nhạc không lời", "nhạc ru ngủ", "nhạc thiền", "nhạc lofi", "nhạc quê hương", "nghe truyện cổ tích", '
            'hoặc tìm theo tên bài hát/ca sĩ). Hỗ trợ chuyển bài tiếp theo / bài trước bằng giọng nói. '
            'Các thể loại có sẵn: $musicCatDesc.',
        'inputSchema': {
          'type': 'object',
          'properties': {
            'category': {
              'type': 'string',
              'enum': MinaMusicService.categories.map((c) => c.id).toList(),
              'description': 'Mã thể loại nhạc nếu người dùng yêu cầu theo thể loại (tùy chọn).',
            },
            'query': {
              'type': 'string',
              'description':
                  'Tên bài hát, ca sĩ hoặc thể loại người dùng yêu cầu (ví dụ "nhạc thiếu nhi", "nhạc bolero", "3 ngọn nến lung linh", "Lệ Quyên").',
            },
          },
        },
      },
      {
        'name': 'self.media.play_radio',
        'description': 'Phát kênh radio trực tiếp. Các kênh: $radioDesc.',
        'inputSchema': {
          'type': 'object',
          'properties': {
            'station': {
              'type': 'string',
              'enum': RadioCatalog.all.map((s) => s.id).toList(),
            },
          },
          'required': ['station'],
        },
      },
      {
        'name': 'self.media.play_url',
        'description': 'Phát một luồng âm thanh hoặc file nhạc từ đường link trực tiếp (mp3, m3u8, aac).',
        'inputSchema': {
          'type': 'object',
          'properties': {
            'url': {'type': 'string'},
            'title': {'type': 'string'},
          },
          'required': ['url'],
        },
      },
      {
        'name': 'self.media.control',
        'description': 'Điều khiển nhạc/radio/Zing MP3/YouTube đang phát: tạm dừng, phát tiếp, bài tiếp theo (next), bài trước (previous), hoặc tắt hẳn (stop).',
        'inputSchema': {
          'type': 'object',
          'properties': {
            'action': {
              'type': 'string',
              'enum': ['pause', 'resume', 'stop', 'next', 'previous', 'status'],
            },
          },
          'required': ['action'],
        },
      },
      {
        'name': 'self.youtube.search',
        'description':
            'CHỈ DÙNG KHI người dùng NÓI RÕ TỪ "YouTube" hoặc yêu cầu "xem video / xem hoạt hình / xem clip" trên màn hình '
            '(ví dụ: "mở YouTube", "xem hoạt hình trên YouTube"). '
            'TUYỆT ĐỐI KHÔNG dùng công cụ này khi người dùng chỉ nói "mở nhạc / nghe nhạc / bật nhạc thiếu nhi / bolero" — hãy gọi self.music.play!',
        'inputSchema': {
          'type': 'object',
          'properties': {
            'query': {'type': 'string', 'description': 'Từ khóa tìm video trên YouTube'},
          },
          'required': ['query'],
        },
      },
      {
        'name': 'self.music.zingmp3',
        'description':
            'CHỈ DÙNG KHI người dùng NÓI RÕ muốn "mở ứng dụng Zing MP3" ra màn hình. '
            'Nếu người dùng chỉ muốn nghe nhạc bình thường và giữ nguyên màn hình Mina, hãy dùng self.music.play.',
        'inputSchema': {
          'type': 'object',
          'properties': {
            'query': {
              'type': 'string',
              'description': 'Tên bài hát, ca sĩ hoặc thể loại muốn tìm trên ứng dụng Zing MP3 (để trống nếu chỉ mở app).',
            },
          },
        },
      },
      {
        'name': 'self.screen.sleep',
        'description':
            'Tắt tối đen màn hình của robot để nghe nhạc tiết kiệm điện / đỡ chói mắt mà nhạc vẫn phát bình thường '
            '(dùng khi người dùng nói "tắt màn hình", "tối màn hình đi"). Chạm vào màn hình sẽ sáng lại.',
        'inputSchema': {
          'type': 'object',
          'properties': {
            'enable': {'type': 'boolean', 'description': 'true = tắt màn hình, false = bật sáng lại'},
          },
        },
      },
      {
        'name': 'self.web.search',
        'description':
            'Tìm kiếm thông tin trên Internet (tin tức, giá cả, thời tiết, kiến thức). Trả về danh sách '
            'tiêu đề, đường link và đoạn tóm tắt. Có thể gọi tiếp self.web.read_page để đọc chi tiết.',
        'inputSchema': {
          'type': 'object',
          'properties': {
            'query': {'type': 'string'},
          },
          'required': ['query'],
        },
      },
      {
        'name': 'self.web.read_page',
        'description':
            'Đọc nội dung chính của một trang web dưới dạng chữ (đã bỏ quảng cáo, menu) để tóm tắt cho người dùng.',
        'inputSchema': {
          'type': 'object',
          'properties': {
            'url': {'type': 'string'},
          },
          'required': ['url'],
        },
      },
      {
        'name': 'self.browser.open',
        'description': 'Mở trang web trên màn hình robot bằng trình duyệt chặn quảng cáo.',
        'inputSchema': {
          'type': 'object',
          'properties': {
            'url': {'type': 'string'},
          },
          'required': ['url'],
        },
      },
      {
        'name': 'self.browser.close',
        'description': 'Đóng trình duyệt / YouTube đang mở trên màn hình, quay về khuôn mặt Mina.',
        'inputSchema': {'type': 'object', 'properties': {}},
      },
      {
        'name': 'self.screen.set_emotion',
        'description': 'Đổi biểu cảm khuôn mặt trên màn hình robot.',
        'inputSchema': {
          'type': 'object',
          'properties': {
            'emotion': {
              'type': 'string',
              'enum': ['happy', 'love', 'surprised', 'sleepy', 'thinking', 'idle'],
            },
          },
          'required': ['emotion'],
        },
      },
      {
        'name': 'self.audio_speaker.set_volume',
        'description': 'Chỉnh âm lượng loa của robot (0-100).',
        'inputSchema': {
          'type': 'object',
          'properties': {
            'volume': {'type': 'integer', 'minimum': 0, 'maximum': 100},
          },
          'required': ['volume'],
        },
      },
      {
        'name': 'self.robot.move',
        'description':
            'Điều khiển bánh xe của robot Visbot di chuyển (tiến, lùi, quay trái, quay phải, nhảy múa, hoặc dừng lại). '
            'Dùng khi người dùng nói "tiến lên", "lùi lại", "quay trái", "quay phải", "xoay vòng", "nhảy một bài đi", "dừng lại".',
        'inputSchema': {
          'type': 'object',
          'properties': {
            'direction': {
              'type': 'string',
              'enum': ['forward', 'backward', 'turn_left', 'turn_right', 'dance', 'stop'],
              'description': 'Hướng di chuyển của robot.',
            },
            'duration_ms': {
              'type': 'integer',
              'minimum': 300,
              'maximum': 8000,
              'description': 'Thời gian di chuyển tính bằng mili-giây (mặc định 1500ms = 1.5 giây).',
            },
          },
          'required': ['direction'],
        },
      },
      {
        'name': 'self.robot.head',
        'description':
            'Điều khiển đầu (cổ servo) của robot Visbot ngẩng lên, cúi xuống, nhìn thẳng, hoặc gật đầu. '
            'Dùng khi người dùng nói "ngẩng đầu lên", "cúi đầu xuống", "nhìn thẳng", "gật đầu đi".',
        'inputSchema': {
          'type': 'object',
          'properties': {
            'action': {
              'type': 'string',
              'enum': ['up', 'down', 'center', 'nod'],
              'description': 'up: ngẩng đầu (-23°), down: cúi đầu (+25°), center: nhìn thẳng (0°), nod: gật đầu.',
            },
            'angle': {
              'type': 'number',
              'description': 'Góc tùy chỉnh từ -23 (ngẩng lên tối đa) đến +25 (cúi xuống tối đa).',
            },
          },
          'required': ['action'],
        },
      },
      {
        'name': 'self.robot.power',
        'description':
            'Quản lý pin và nguồn điện của robot Visbot: kiểm tra phần trăm pin ("còn bao nhiêu pin", "kiểm tra pin"), '
            'bật chế độ ngủ sâu tiết kiệm pin ("đi ngủ đi", "bật tiết kiệm pin", "nghỉ ngơi đi"), '
            'hoặc tắt hẳn nguồn robot ("tắt nguồn", "tắt máy đi", "tắt robot").',
        'inputSchema': {
          'type': 'object',
          'properties': {
            'action': {
              'type': 'string',
              'enum': ['battery_status', 'power_save', 'shutdown'],
              'description':
                  'battery_status: xem % pin & trạng thái sạc; '
                  'power_save: vào chế độ ngủ sâu tiết kiệm pin (chạm màn hình hoặc bấm nút trước để đánh thức); '
                  'shutdown: tắt hẳn nguồn robot Visbot.',
            },
          },
          'required': ['action'],
        },
      },
      {
        'name': 'self.humanoid.perform',
        'description':
            'Điều khiển robot hình người SUPER-M V6.1 / Robonova-II (kết nối qua Bluetooth HC-06) đi tự hành tránh vật cản '
            '(dùng mắt siêu âm SONAR(8) & cảm biến chân 10-NK tự leo cầu thang), biểu diễn quyền thuật, '
            'múa võ, nhảy múa, nhảy Break Dance, nhào lộn, trồng chuối, chống đẩy có nhạc, hít đất, đá bóng, '
            'cúi chào, vỗ tay, bắt tay, hoặc đi lại (66 động tác K1..K71 và 4 bài liên hoàn). '
            'Hãy gọi công cụ này ngay khi người dùng yêu cầu tự hành tránh vật cản, dừng tự hành, kiểm tra cảm biến, '
            'biểu diễn võ thuật, quyền thuật, nhảy múa, trồng chuối, nhào lộn, chống đẩy, cúi chào, vỗ tay...',
        'inputSchema': {
          'type': 'object',
          'properties': {
            'action': {
              'type': 'string',
              'description':
                  'Tên bài biểu diễn hoặc động tác: '
                  'Tự hành & Cảm biến: "auto_explore" (bật chế độ tự hành tránh vật cản bằng mắt siêu âm & tự leo bậc bằng cảm biến chân), '
                  '"stop_auto" (dừng chế độ tự hành & đứng nghiêm), "test_sensors" (kiểm tra mắt siêu âm & cảm biến chân). '
                  'Liên hoàn: "kungfu_show" (liên hoàn quyền thuật), "dance_show" (liên hoàn nhảy múa), '
                  '"acrobatics_show" (nhào lộn & trồng chuối), "fitness_show" (thể lực chống đẩy). '
                  'Võ thuật: "martial_arts_1" (khai quyền), "martial_arts_2", "martial_arts_3", "martial_arts_4", '
                  '"martial_arts_5", "avoid_matrix" (né đòn Matrix), "big_toss" (tuyệt chiêu ném), '
                  '"left_attack" (đấm trái), "right_attack" (đấm phải), "shoot_left_right" (sút bóng), "goalkeeper" (thủ môn). '
                  'Nhảy & Nhào lộn: "dance_1", "dance_2", "dance_3", "break_dance", "handstand" (trồng chuối), '
                  '"forward_tumbling" (lộn nhào trước), "backward_tumbling" (lộn nhào sau), '
                  '"side_tumbling_left", "side_tumbling_right", "pushup_music" (chống đẩy có nhạc), '
                  '"push_up" (hít đất), "single_foot_stand" (đứng 1 chân), "body_shake" (lắc thân). '
                  'Chào hỏi: "bow" (cúi chào), "honor_bow" (chào danh dự), "hand_clap" (vỗ tay), '
                  '"hand_shake" (bắt tay), "cheer_up" (cổ vũ), "wave_arms" (vẫy tay), "hands_up" (giơ 2 tay). '
                  'Di chuyển: "walk_forward", "walk_backward", "fast_run", "turn_left", "turn_right", '
                  '"climb_upstair" (leo cầu thang), "sit_down", "stand_up_from_front", "stand_up_from_back", '
                  'hoặc mã K1..K71.',
            },
          },
          'required': ['action'],
        },
      },
    ];
  }

  Future<String> _executeTool(String name, Map<String, dynamic> args) async {
    switch (name) {
      case 'self.assistant.switch':
        final target = AssistantCatalog.byId(args['assistant']?.toString());
        if (target.id == activeAssistantId()) {
          return 'Bạn đang là ${target.name} rồi.';
        }
        // Chuyển nhanh sau một nhịp ngắn để server kịp nhận phản hồi MCP
        Future<void>.delayed(const Duration(milliseconds: 900), () => onSwitchAssistant(target.id));
        return 'Đang chuyển ngay sang ${target.name}. Hãy nói cực ngắn "Chuyển sang ${target.name} nhé!" rồi dừng.';

      case 'self.conversation.reset_topic':
        Future<void>.delayed(const Duration(milliseconds: 350), () => onResetTopic?.call());
        return 'Đang xóa ngữ cảnh cũ để chuyển sang chủ đề mới ngay.';

      case 'self.camera.take_photo':
        return _takePhotoAndExplain(args['question']?.toString() ?? 'Trong ảnh có gì?');

      case 'self.music.play':
        return _playFromMusicLibrary(
          category: args['category']?.toString(),
          query: args['query']?.toString(),
        );

      case 'self.media.play_radio':
        final st = RadioCatalog.byId(args['station']?.toString());
        if (st == null) return 'Không có kênh radio này.';
        final ok = await MinaPlatform.mediaPlay(st.url, title: st.name, genre: 'Radio');
        onEmotionChanged(MinaEmotion.happy);
        if (ok) await onMediaStarted();
        return ok
            ? 'Đã bật ${st.name}. Hãy xác nhận thật ngắn, radio sẽ phát ngay sau câu trả lời.'
            : 'Không mở được ${st.name}, có thể mạng đang yếu.';

      case 'self.media.play_url':
        final url = args['url']?.toString() ?? '';
        if (url.isEmpty) return 'Thiếu đường link.';
        final ok = await MinaPlatform.mediaPlay(url, title: args['title']?.toString() ?? '');
        if (ok) await onMediaStarted();
        return ok ? 'Đang phát (sau câu trả lời).' : 'Không phát được đường link này.';

      case 'self.media.control':
        final action = args['action']?.toString() ?? 'status';
        switch (action) {
          case 'pause':
            onMediaStoppedOrPaused?.call();
            await MinaPlatform.mediaPause();
            await MinaPlatform.externalMediaControl('pause');
            return 'Đã tạm dừng nhạc/radio.';
          case 'resume':
            await MinaPlatform.mediaResume();
            await MinaPlatform.externalMediaControl('resume');
            await onMediaStarted();
            return 'Sẽ phát tiếp ngay sau câu trả lời.';
          case 'stop':
            onMediaStoppedOrPaused?.call();
            await MinaPlatform.mediaStop();
            await MinaPlatform.externalMediaControl('stop');
            return 'Đã tắt nhạc/radio.';
          case 'next':
            final nxt = await MinaPlatform.mediaNext();
            if (nxt['ok'] == true) {
              await onMediaStarted();
              return 'Đã chuyển sang bài tiếp theo: "${nxt['title']}". Hãy xác nhận thật ngắn.';
            }
            await MinaPlatform.externalMediaControl('next');
            await onMediaStarted();
            return 'Đã chuyển sang bài tiếp theo.';
          case 'previous':
            final prv = await MinaPlatform.mediaPrevious();
            if (prv['ok'] == true) {
              await onMediaStarted();
              return 'Đã quay lại bài trước: "${prv['title']}". Hãy xác nhận thật ngắn.';
            }
            await MinaPlatform.externalMediaControl('previous');
            await onMediaStarted();
            return 'Đã quay lại bài trước.';
          default:
            final st = await MinaPlatform.mediaState();
            return st['playing'] == true ? 'Đang phát: ${st['title'] ?? ''}' : 'Hiện không có nhạc hay radio đang phát.';
        }

      case 'self.youtube.search':
        final q = args['query']?.toString() ?? '';
        // Bảo vệ tuyệt đối: chỉ mở app YouTube khi người dùng thực sự nói từ "YouTube / xem video / hoạt hình / clip"!
        if (!_userExplicitlyAskedForYoutube()) {
          onLog?.call('MUSIC', 'Chặn mở YouTube (không có từ khóa YouTube) -> tự chuyển sang Kho Nhạc Nền Mina: "$q"');
          return _playFromMusicLibrary(query: q);
        }
        await MinaPlatform.mediaStop();
        final res = await MinaPlatform.openYoutube(query: q);
        // Kết thúc phiên sau câu trả lời để mic không thu tiếng video
        await onMediaStarted();
        final mode = res['mode'] == 'newpipe' ? 'YouTube không quảng cáo (NewPipe)' : 'YouTube chặn quảng cáo';
        return 'Đã mở $mode tìm "$q" trên màn hình (có nút 🌙 tắt màn hình nghe nền). Hãy xác nhận thật ngắn.';

      case 'self.music.zingmp3':
        final q = args['query']?.toString() ?? '';
        // Nếu người dùng không nói rõ "mở app Zing MP3", ưu tiên phát kho nhạc nền giữ nguyên màn hình Mina
        if (!_userExplicitlyAskedForZingApp()) {
          onLog?.call('MUSIC', 'Ưu tiên phát Kho Nhạc Nền giữ nguyên khuôn mặt Mina cho "$q"');
          return _playFromMusicLibrary(query: q);
        }
        await MinaPlatform.mediaStop();
        await MinaPlatform.openZingMp3(query: q.isEmpty ? null : q);
        await onMediaStarted();
        return q.isEmpty
            ? 'Đã mở ứng dụng Zing MP3 (hỗ trợ phát nhạc nền khi tắt màn hình). Hãy xác nhận thật ngắn.'
            : 'Đã mở Zing MP3 tìm "$q" (hỗ trợ phát nhạc nền khi tắt màn hình). Hãy xác nhận thật ngắn.';

      case 'self.screen.sleep':
        final enable = args['enable'] != false;
        await MinaPlatform.setScreenBlackout(enable);
        if (enable) await onMediaStarted();
        return enable
            ? 'Đã tắt tối màn hình (nhạc vẫn phát bình thường, chạm màn hình để bật lại). Hãy xác nhận thật ngắn.'
            : 'Đã bật sáng lại màn hình.';

      case 'self.web.search':
        final q = args['query']?.toString() ?? '';
        final results = await MinaWebTools.search(q);
        if (results.isEmpty) return 'Không tìm thấy kết quả cho "$q".';
        final buf = StringBuffer('Kết quả tìm kiếm cho "$q":\n');
        for (var i = 0; i < results.length; i++) {
          final r = results[i];
          buf.writeln('${i + 1}. ${r.title}\n   ${r.url}\n   ${r.snippet}');
        }
        return buf.toString();

      case 'self.web.read_page':
        return MinaWebTools.readPage(args['url']?.toString() ?? '');

      case 'self.browser.open':
        var url = args['url']?.toString() ?? '';
        if (!url.startsWith('http')) url = 'https://$url';
        await MinaPlatform.openBrowser(url);
        return 'Đã mở trang $url (đã bật chặn quảng cáo).';

      case 'self.browser.close':
        await MinaPlatform.closeBrowser();
        return 'Đã đóng trình duyệt.';

      case 'self.screen.set_emotion':
        final emoStr = args['emotion']?.toString() ?? 'happy';
        onEmotionChanged(parseEmotionFromXiaozhi(emoStr));
        return 'Đã đổi biểu cảm sang $emoStr.';

      case 'self.audio_speaker.set_volume':
        final vol = (_asInt(args['volume']) ?? 80).clamp(0, 100).toInt();
        await audioService.setVolume(vol);
        return 'Đã đặt âm lượng $vol%.';

      case 'self.robot.move':
        final dir = args['direction']?.toString() ?? 'forward';
        final dur = (_asInt(args['duration_ms']) ?? 1500).clamp(300, 8000).toInt();
        onEmotionChanged(MinaEmotion.happy);
        if (dir == 'dance') {
          unawaited(MinaPlatform.performRobonova('dance_1'));
        }
        return await MinaPlatform.robotMove(dir, durationMs: dur);

      case 'self.robot.head':
        final act = args['action']?.toString() ?? 'center';
        final ang = _asInt(args['angle'])?.toDouble();
        onEmotionChanged(MinaEmotion.happy);
        return await MinaPlatform.robotHead(act, angle: ang);

      case 'self.robot.power':
        final act = args['action']?.toString() ?? 'battery_status';
        if (act == 'battery_status') {
          final bat = await MinaPlatform.getBatteryStatus();
          final lvl = _asInt(bat['level']) ?? -1;
          final charging = bat['charging'] == true;
          if (lvl < 0) return 'Hiện chưa đọc được mức pin của robot.';
          final chargeTxt = charging ? 'đang cắm sạc' : 'đang dùng pin';
          return 'Pin robot hiện còn $lvl% ($chargeTxt).';
        }
        if (act == 'power_save') {
          onEmotionChanged(MinaEmotion.sleepy);
          Future<void>.delayed(const Duration(milliseconds: 2200), () {
            onPowerSave?.call();
          });
          return 'Đã kích hoạt chế độ ngủ sâu tiết kiệm pin (tắt màn hình, Mic, KWS và ngủ động cơ; chạm màn hình hoặc bấm nút trước để đánh thức). Hãy chào ngắn 1 câu rồi nghỉ.';
        }
        if (act == 'shutdown') {
          onEmotionChanged(MinaEmotion.sleepy);
          Future<void>.delayed(const Duration(milliseconds: 2600), () {
            onPowerOff?.call();
          });
          return 'Sẽ tắt hẳn nguồn robot Visbot ngay sau câu chào tạm biệt. Hãy nói tạm biệt thật ngắn 1 câu.';
        }
        return 'Hành động nguồn không hợp lệ: $act';

      case 'self.humanoid.perform':
        final act = args['action']?.toString() ?? 'bow';
        final low = act.toLowerCase();
        if (low.contains('martial') ||
            low.contains('kungfu') ||
            low.contains('attack') ||
            low.contains('matrix') ||
            low.contains('toss') ||
            low.contains('võ') ||
            low.contains('quyền')) {
          onEmotionChanged(MinaEmotion.martial);
        } else {
          onEmotionChanged(MinaEmotion.happy);
        }
        // Visbot gật đầu hưởng ứng cùng lúc gửi lệnh Bluetooth sang robot người
        unawaited(MinaPlatform.robotHead('nod'));
        return await MinaPlatform.performRobonova(act);

      default:
        return 'Không tìm thấy công cụ $name.';
    }
  }

  Future<String> _playFromMusicLibrary({String? category, String? query}) async {
    onLog?.call('MUSIC', 'Kho nhạc MCP: category=$category, query=$query');
    final res = await MinaMusicService.playByVoiceRequest(category: category, query: query);
    if (res.ok) {
      onEmotionChanged(MinaEmotion.happy);
      await onMediaStarted();
      return '${res.message} Hãy trả lời xác nhận thật ngắn gọn 1 câu để nhạc phát ngay.';
    }
    return res.message;
  }

  bool _userExplicitlyAskedForYoutube() {
    final said = (lastUserSpeech?.call() ?? '').toLowerCase();
    if (said.isEmpty) return false;
    final norm = MinaMusicService.normalizeVi(said);
    const ytTriggers = [
      'youtube',
      'you tube',
      'du tup',
      'yu tup',
      'iu tup',
      'xem video',
      'mo video',
      'xem hoat hinh',
      'xem clip',
      'xem phim',
      'newpipe',
    ];
    return ytTriggers.any((k) => norm.contains(k));
  }

  bool _userExplicitlyAskedForZingApp() {
    final said = (lastUserSpeech?.call() ?? '').toLowerCase();
    if (said.isEmpty) return false;
    final norm = MinaMusicService.normalizeVi(said);
    return norm.contains('ung dung zing') ||
        norm.contains('app zing') ||
        norm.contains('mo zing') ||
        norm.contains('zing mp3');
  }

  Future<String> _takePhotoAndExplain(String question) async {
    if (!hasVision) {
      return 'Server XiaoZhi chưa bật tính năng phân tích ảnh cho thiết bị này (không có cấu hình vision).';
    }
    onEmotionChanged(MinaEmotion.thinking);
    final jpeg = await MinaPlatform.takePhoto();
    if (jpeg == null || jpeg.isEmpty) {
      return 'Không chụp được ảnh từ camera.';
    }
    onLog?.call('VISION', 'Đã chụp ảnh ${jpeg.length ~/ 1024} KB, gửi phân tích...');

    final req = http.MultipartRequest('POST', Uri.parse(_visionUrl!))
      ..headers['Device-Id'] = deviceMac()
      ..headers['Client-Id'] = clientId()
      ..fields['question'] = question
      ..files.add(http.MultipartFile.fromBytes('file', jpeg,
          filename: 'camera.jpg', contentType: MediaType('image', 'jpeg')));
    if ((_visionToken ?? '').isNotEmpty) {
      req.headers['Authorization'] = 'Bearer $_visionToken';
    }
    final streamed = await req.send().timeout(const Duration(seconds: 30));
    final body = await streamed.stream.bytesToString();
    if (streamed.statusCode != 200) {
      return 'Server phân tích ảnh báo lỗi HTTP ${streamed.statusCode}: $body';
    }
    // Server thường trả JSON {"success":true,"result":"..."}; nếu không thì trả nguyên văn
    try {
      final m = jsonDecode(body);
      if (m is Map && m['result'] != null) return m['result'].toString();
    } catch (_) {}
    return body;
  }

  static int? _asInt(dynamic v) {
    if (v == null) return null;
    if (v is num) return v.toInt();
    return num.tryParse(v.toString().trim())?.toInt();
  }
}
