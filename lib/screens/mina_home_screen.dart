import 'dart:async';

import 'package:flutter/material.dart';
import 'package:permission_handler/permission_handler.dart';

import '../models/mina_state.dart';
import '../services/mina_platform.dart';
import '../services/xiaozhi_session_service.dart';
import '../widgets/mina_animated_face.dart';
import 'launcher_menu_screen.dart';

/// Màn hình chính (Launcher) của Mina Visbot: khuôn mặt toàn màn hình, chạm để nói chuyện.
/// Thiết kế cho màn hình nhỏ 308x240 px của Visbot (~410x320 dp).
class MinaHomeScreen extends StatefulWidget {
  const MinaHomeScreen({super.key});

  @override
  State<MinaHomeScreen> createState() => _MinaHomeScreenState();
}

class _MinaHomeScreenState extends State<MinaHomeScreen> {
  late final MinaBrainController _brain;
  Timer? _mediaPoll;
  Timer? _batteryPoll;
  Map<String, dynamic> _media = const {};
  int _batteryLevel = -1;
  bool _batteryCharging = false;

  @override
  void initState() {
    super.initState();
    _brain = MinaBrainController();
    MinaPlatform.setFrontButtonHandler((source, isBackKey) async {
      if (!mounted) return;
      if (isBackKey && Navigator.of(context).canPop()) {
        await Navigator.of(context).maybePop();
        return;
      }
      await _brain.onFrontButtonPressed(source: source);
    });
    _bootMina();
    _refreshBattery();
    _mediaPoll = Timer.periodic(const Duration(seconds: 2), (_) => _refreshMedia());
    _batteryPoll = Timer.periodic(const Duration(seconds: 30), (_) => _refreshBattery());
  }

  Future<void> _bootMina() async {
    try {
      await [Permission.microphone, Permission.camera].request();
    } catch (_) {}
    await _brain.initializeAll();
  }

  Future<void> _refreshMedia() async {
    try {
      final m = await MinaPlatform.mediaState();
      if (mounted &&
          (m['playing'] != _media['playing'] ||
              m['title'] != _media['title'] ||
              m['hasPlaylist'] != _media['hasPlaylist'])) {
        setState(() => _media = m);
      }
    } catch (_) {}
  }

  Future<void> _refreshBattery() async {
    try {
      final b = await MinaPlatform.getBatteryStatus();
      final lvl = (b['level'] as num?)?.toInt() ?? -1;
      final chg = b['charging'] == true;
      if (mounted && (lvl != _batteryLevel || chg != _batteryCharging)) {
        setState(() {
          _batteryLevel = lvl;
          _batteryCharging = chg;
        });
      }
    } catch (_) {}
  }

  @override
  void dispose() {
    _mediaPoll?.cancel();
    _batteryPoll?.cancel();
    _brain.dispose();
    super.dispose();
  }

  void _openMenu() {
    _brain.recordUserActivity();
    Navigator.of(context).push(
      MaterialPageRoute<void>(builder: (_) => LauncherMenuScreen(brain: _brain)),
    );
  }

  void _showPowerQuickSheet() {
    _brain.recordUserActivity();
    _refreshBattery();
    final autoMin = _brain.autoPowerSaveMinutes;
    final batText = _batteryLevel >= 0
        ? 'Pin Visbot: $_batteryLevel% (${_batteryCharging ? "Đang sạc" : "Đang dùng pin"})'
        : 'Quản lý nguồn Visbot';
    final autoText = autoMin > 0 ? 'Tự ngủ sau $autoMin phút rảnh' : 'Tự ngủ: Đang tắt';

    showModalBottomSheet<void>(
      context: context,
      isScrollControlled: true,
      backgroundColor: const Color(0xFF0F172A),
      builder: (ctx) => Padding(
        padding: const EdgeInsets.fromLTRB(10, 8, 10, 8),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Row(
              children: [
                Expanded(
                  child: Text(
                    batText,
                    style: const TextStyle(color: Colors.white, fontSize: 12, fontWeight: FontWeight.w600),
                  ),
                ),
                Text(autoText, style: const TextStyle(color: Colors.white54, fontSize: 10)),
              ],
            ),
            const Divider(color: Colors.white12, height: 10),
            ListTile(
              dense: true,
              visualDensity: const VisualDensity(vertical: -3),
              contentPadding: const EdgeInsets.symmetric(horizontal: 4),
              leading: const Icon(Icons.battery_saver_rounded, color: Color(0xFF14B8A6), size: 20),
              title: const Text('Tiết kiệm pin (Ngủ sâu)', style: TextStyle(color: Colors.white, fontSize: 12.5)),
              subtitle: const Text(
                'Tắt màn, dừng Mic/KWS & thả cổ servo',
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: TextStyle(color: Colors.white54, fontSize: 10),
              ),
              onTap: () {
                Navigator.of(ctx).pop();
                _brain.enterPowerSaveMode(manual: true);
              },
            ),
            ListTile(
              dense: true,
              visualDensity: const VisualDensity(vertical: -3),
              contentPadding: const EdgeInsets.symmetric(horizontal: 4),
              leading: const Icon(Icons.bedtime_rounded, color: Color(0xFF38BDF8), size: 20),
              title: const Text('Tắt màn hình (Giữ nhạc nền)', style: TextStyle(color: Colors.white, fontSize: 12.5)),
              onTap: () {
                Navigator.of(ctx).pop();
                MinaPlatform.setScreenBlackout(true);
              },
            ),
            ListTile(
              dense: true,
              visualDensity: const VisualDensity(vertical: -3),
              contentPadding: const EdgeInsets.symmetric(horizontal: 4),
              leading: const Icon(Icons.power_settings_new_rounded, color: Color(0xFFEF4444), size: 20),
              title: const Text('Tắt hẳn nguồn robot', style: TextStyle(color: Color(0xFFFCA5A5), fontSize: 12.5)),
              subtitle: const Text(
                'Mở bảng Tắt nguồn gốc của Android',
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: TextStyle(color: Colors.white54, fontSize: 10),
              ),
              onTap: () {
                Navigator.of(ctx).pop();
                LauncherMenuScreen.confirmAndPowerOff(context, _brain);
              },
            ),
          ],
        ),
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    // Là Launcher: nút Back ở màn hình chính không được thoát ứng dụng
    return PopScope(
      canPop: false,
      child: Scaffold(
        backgroundColor: Colors.black,
        body: AnimatedBuilder(
          animation: _brain,
          builder: (context, _) {
            final a = _brain.activeAssistant;
            return Stack(
              children: [
                Positioned.fill(
                  child: GestureDetector(
                    behavior: HitTestBehavior.opaque,
                    onTap: _brain.onFaceTapped,
                    onLongPress: _openMenu,
                    child: MinaAnimatedFace(
                      emotion: _brain.emotion,
                      status: _brain.status,
                    ),
                  ),
                ),

                // Thanh trên: trợ lý đang dùng + trạng thái + nút menu
                Positioned(
                  top: 4,
                  left: 6,
                  right: 4,
                  child: Row(
                    children: [
                      _chip(
                        icon: a.icon,
                        color: a.color,
                        label: a.name,
                        dot: _statusColor(),
                        onTap: _openMenu,
                      ),
                      const SizedBox(width: 6),
                      if (_media['playing'] == true)
                        Flexible(
                          child: Container(
                            padding: const EdgeInsets.symmetric(horizontal: 7, vertical: 3),
                            decoration: BoxDecoration(
                              color: Colors.white.withOpacity(0.10),
                              borderRadius: BorderRadius.circular(16),
                              border: Border.all(color: const Color(0xFF00F5A0).withOpacity(0.45)),
                            ),
                            child: Row(
                              mainAxisSize: MainAxisSize.min,
                              children: [
                                const Icon(Icons.music_note_rounded, color: Color(0xFF00F5A0), size: 15),
                                const SizedBox(width: 4),
                                Flexible(
                                  child: Text(
                                    (_media['title'] ?? '').toString().isEmpty
                                        ? 'Đang phát nhạc'
                                        : _media['title'].toString(),
                                    overflow: TextOverflow.ellipsis,
                                    style: const TextStyle(color: Colors.white, fontSize: 11.5),
                                  ),
                                ),
                                if (_media['hasPlaylist'] == true) ...[
                                  const SizedBox(width: 4),
                                  GestureDetector(
                                    onTap: () async {
                                      await MinaPlatform.mediaPrevious();
                                      _refreshMedia();
                                    },
                                    child: const Padding(
                                      padding: EdgeInsets.symmetric(horizontal: 2),
                                      child: Icon(Icons.skip_previous_rounded, color: Colors.white70, size: 16),
                                    ),
                                  ),
                                  GestureDetector(
                                    onTap: () async {
                                      await MinaPlatform.mediaNext();
                                      _refreshMedia();
                                    },
                                    child: const Padding(
                                      padding: EdgeInsets.symmetric(horizontal: 2),
                                      child: Icon(Icons.skip_next_rounded, color: Colors.white70, size: 16),
                                    ),
                                  ),
                                ],
                                const SizedBox(width: 2),
                                GestureDetector(
                                  onTap: () async {
                                    await MinaPlatform.mediaStop();
                                    _refreshMedia();
                                  },
                                  child: const Padding(
                                    padding: EdgeInsets.symmetric(horizontal: 2),
                                    child: Icon(Icons.stop_rounded, color: Colors.redAccent, size: 16),
                                  ),
                                ),
                              ],
                            ),
                          ),
                        ),
                      const Spacer(),
                      if (_brain.isInConversation) ...[
                        _chip(
                          icon: Icons.autorenew_rounded,
                          color: const Color(0xFF38BDF8),
                          label: 'Chủ đề mới',
                          onTap: () => _brain.resetTopicAndListen(reason: 'Nút Chủ đề mới trên màn hình'),
                        ),
                        const SizedBox(width: 4),
                      ],
                      _batteryPill(),
                      IconButton(
                        visualDensity: VisualDensity.compact,
                        icon: const Icon(Icons.apps_rounded, color: Colors.white70, size: 26),
                        onPressed: _openMenu,
                      ),
                    ],
                  ),
                ),

                if (_brain.pairingCode != null)
                  Positioned(
                    top: 46,
                    left: 16,
                    right: 16,
                    child: Center(child: _pairingCard(_brain.pairingCode!, a.name)),
                  ),

                // Phụ đề
                Positioned(
                  bottom: 6,
                  left: 10,
                  right: 10,
                  child: IgnorePointer(
                    child: Center(
                      child: Container(
                        padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
                        decoration: BoxDecoration(
                          color: Colors.white.withOpacity(0.08),
                          borderRadius: BorderRadius.circular(14),
                        ),
                        child: Text(
                          _brain.subtitle,
                          textAlign: TextAlign.center,
                          maxLines: 2,
                          overflow: TextOverflow.ellipsis,
                          style: const TextStyle(color: Colors.white, fontSize: 13),
                        ),
                      ),
                    ),
                  ),
                ),
              ],
            );
          },
        ),
      ),
    );
  }

  Color _statusColor() {
    switch (_brain.status) {
      case MinaVoiceStatus.standbyWakeWord:
        return const Color(0xFF00F5A0);
      case MinaVoiceStatus.listeningUser:
        return const Color(0xFF00D9FF);
      case MinaVoiceStatus.aiSpeaking:
        return const Color(0xFFF472B6);
      case MinaVoiceStatus.connectingCloud:
        return const Color(0xFFFACC15);
      case MinaVoiceStatus.pairingRequired:
        return const Color(0xFFFF9F1C);
      case MinaVoiceStatus.error:
        return Colors.redAccent;
      case MinaVoiceStatus.initializing:
        return Colors.grey;
    }
  }

  Widget _batteryPill() {
    final Color color;
    final IconData icon;
    if (_batteryCharging) {
      color = const Color(0xFF00F5A0);
      icon = Icons.battery_charging_full_rounded;
    } else if (_batteryLevel >= 0 && _batteryLevel <= 20) {
      color = const Color(0xFFEF4444);
      icon = Icons.battery_alert_rounded;
    } else if (_batteryLevel >= 0 && _batteryLevel < 50) {
      color = const Color(0xFFFACC15);
      icon = Icons.battery_3_bar_rounded;
    } else if (_batteryLevel >= 50) {
      color = const Color(0xFF00F5A0);
      icon = Icons.battery_full_rounded;
    } else {
      color = Colors.white70;
      icon = Icons.power_settings_new_rounded;
    }
    return GestureDetector(
      onTap: _showPowerQuickSheet,
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 3),
        decoration: BoxDecoration(
          color: Colors.white.withOpacity(0.08),
          borderRadius: BorderRadius.circular(14),
          border: Border.all(color: color.withOpacity(0.45), width: 0.8),
        ),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            Icon(icon, color: color, size: 14),
            if (_batteryLevel >= 0) ...[
              const SizedBox(width: 2),
              Text(
                '$_batteryLevel%',
                style: TextStyle(color: color, fontSize: 11, fontWeight: FontWeight.w600),
              ),
            ],
          ],
        ),
      ),
    );
  }

  Widget _chip({
    required IconData icon,
    required Color color,
    required String label,
    Color? dot,
    VoidCallback? onTap,
    IconData? trailing,
  }) {
    return GestureDetector(
      onTap: onTap,
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
        decoration: BoxDecoration(
          color: Colors.white.withOpacity(0.08),
          borderRadius: BorderRadius.circular(16),
        ),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            if (dot != null) ...[
              Container(
                width: 7,
                height: 7,
                decoration: BoxDecoration(color: dot, shape: BoxShape.circle),
              ),
              const SizedBox(width: 5),
            ],
            Icon(icon, color: color, size: 15),
            const SizedBox(width: 4),
            Flexible(
              child: Text(
                label,
                overflow: TextOverflow.ellipsis,
                style: const TextStyle(color: Colors.white, fontSize: 12),
              ),
            ),
            if (trailing != null) ...[
              const SizedBox(width: 4),
              Icon(trailing, color: Colors.white70, size: 15),
            ],
          ],
        ),
      ),
    );
  }

  Widget _pairingCard(String code, String name) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 6),
      decoration: BoxDecoration(
        color: const Color(0xFF0F172A).withOpacity(0.92),
        borderRadius: BorderRadius.circular(12),
        border: Border.all(color: const Color(0xFF00E5FF)),
      ),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          Text(
            'Mã ghép nối "$name" trên xiaozhi.me',
            style: const TextStyle(color: Colors.white70, fontSize: 11),
          ),
          Text(
            code,
            style: const TextStyle(
              color: Color(0xFF00F5A0),
              fontSize: 24,
              letterSpacing: 5,
              fontWeight: FontWeight.bold,
            ),
          ),
        ],
      ),
    );
  }
}
