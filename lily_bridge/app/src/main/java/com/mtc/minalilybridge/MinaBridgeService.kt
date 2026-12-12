package com.mtc.minalilybridge

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.database.ContentObserver
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.net.TrafficStats
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class MinaBridgeService : Service() {

    companion object {
        private const val TAG = "MinaBridgeSvc"
        private const val NOTIF_CHANNEL_ID = "mina_lily_bridge_channel"
        private const val NOTIF_ID = 1808
        private const val CURRENT_KW_SCHEMA_VERSION = 16

        const val PREFS_NAME = "mina_lily_bridge_prefs"
        const val KEY_ENABLED = "listening_enabled"
        const val KEY_THRESHOLD = "kws_threshold"
        const val KEY_SCORE = "kws_score"
        const val KEY_AUTO_BOOT = "auto_boot"
        const val KEY_PLAY_BEEP = "play_beep"
        const val KEY_NOD_ON_WAKE = "nod_on_wake"
        const val KEY_LOCK_LANDSCAPE = "lock_landscape"
        const val KEY_HAL_AUDIO_PARAM = "hal_audio_param"
        const val KEY_MIC_ROUTE = "mic_route"
        const val KEY_SW_GAIN_X10 = "sw_gain_x10"
        const val KEY_KW_SCHEMA_VER = "kw_schema_ver"
        const val KEY_KWS_MIGRATED_V11 = "kws_default_off_v11"
        const val KEY_KWS_MIGRATED_V122 = "kws_hi_lily_on_v122"
        const val KEY_AUTO_OPEN_LILY_ON_TUTOR = "auto_open_lily_on_tutor"
        const val KEY_AUTO_LAUNCH_LILY_BOOT = "auto_launch_lily_boot"
        const val KEY_SHOW_FLOATING_PILL = "show_floating_power_pill"
        const val KEY_BRIGHTNESS_PERCENT = "screen_brightness_percent"
        const val KEY_BRIGHTNESS_MIGRATED_V140 = "brightness_migrated_v140"
        const val KEY_AUTO_SHUTDOWN_MINUTES = "auto_shutdown_minutes"
        const val KEY_AUTO_SHUTDOWN_ONLY_BATTERY = "auto_shutdown_only_battery"
        const val KEY_AUTO_SCREEN_OFF_SEC = "auto_screen_off_sec"
        const val KEY_LOW_BATTERY_SHUTDOWN_PCT = "low_battery_shutdown_pct"
        const val KEY_QUIET_SLEEP_SEC = "quiet_lily_sleep_sec"

        const val DEFAULT_BRIGHTNESS_PERCENT = 45
        const val DEFAULT_AUTO_SHUTDOWN_MINUTES = 10
        const val DEFAULT_AUTO_SCREEN_OFF_SEC = 120
        const val DEFAULT_LOW_BATTERY_SHUTDOWN_PCT = 8
        const val DEFAULT_QUIET_SLEEP_SEC = 25

        const val ACTION_START_LISTENING = "com.mtc.mina_lily_bridge.START_LISTENING"
        const val ACTION_PAUSE_LISTENING = "com.mtc.mina_lily_bridge.PAUSE_LISTENING"
        const val ACTION_RELOAD_CONFIG = "com.mtc.mina_lily_bridge.RELOAD_CONFIG"
        const val ACTION_WAKE_LILY_NOW = "com.mtc.mina_lily_bridge.WAKE_LILY_NOW"
        const val ACTION_YIELD_30S = "com.mtc.mina_lily_bridge.YIELD_30S"
        const val ACTION_MOTOR_CMD = "com.mtc.mina_lily_bridge.MOTOR_CMD"
        const val ACTION_APPLY_ROTATION_LOCK = "com.mtc.mina_lily_bridge.APPLY_ROTATION_LOCK"
        const val ACTION_BOOT_LAUNCH_LILY = "com.mtc.mina_lily_bridge.BOOT_LAUNCH_LILY"
        const val ACTION_POWER_SAVE = "com.mtc.mina_lily_bridge.POWER_SAVE"
        const val ACTION_SCREEN_OFF = "com.mtc.mina_lily_bridge.SCREEN_OFF"
        const val ACTION_POWER_OFF = "com.mtc.mina_lily_bridge.POWER_OFF"
        const val ACTION_WAKE_FROM_BLACKOUT = "com.mtc.mina_lily_bridge.WAKE_FROM_BLACKOUT"
        const val ACTION_TOGGLE_LILY_MENU = "com.mtc.mina_lily_bridge.TOGGLE_LILY_MENU"
        const val ACTION_MUSIC_CMD = "com.mtc.mina_lily_bridge.MUSIC_CMD"
        const val ACTION_UPDATE_FLOATING_PILL = "com.mtc.mina_lily_bridge.UPDATE_FLOATING_PILL"
        const val ACTION_SET_BRIGHTNESS = "com.mtc.mina_lily_bridge.SET_BRIGHTNESS"
        const val ACTION_UPDATE_POWER_POLICY = "com.mtc.mina_lily_bridge.UPDATE_POWER_POLICY"
        const val ACTION_TRIGGER_AUTO_SHUTDOWN = "com.mtc.mina_lily_bridge.TRIGGER_AUTO_SHUTDOWN"
        const val ACTION_CANCEL_AUTO_SHUTDOWN = "com.mtc.mina_lily_bridge.CANCEL_AUTO_SHUTDOWN"
        const val ACTION_UI_UPDATE = "com.mtc.mina_lily_bridge.UI_UPDATE"

        const val LILY_PKG = "com.sensornotes.xiaozhi"
        const val LILY_WAKE_ACTION = "com.hy.honeybot.launch.action"

        const val STATE_PAUSED = "PAUSED"
        const val STATE_LISTENING = "LISTENING"
        const val STATE_YIELDED = "YIELDED"
        const val STATE_ERROR = "ERROR"

        // Bộ từ khóa v8 (Hiệu chuẩn trực tiếp trên phần cứng Visbot right_ADC3):
        // - Chỉ đánh thức rảnh tay: "Hi Thỏ Khờ" / "Thỏ Khờ ơi" / "Chào Thỏ Khờ" (bỏ hoàn toàn Hi Lily & Mina)
        // - 7 khẩu lệnh chuyển động Offline tức thì (< 100ms):
        //   "Thỏ Khờ tiến lên / lùi lại / quay trái / quay phải / gật đầu / nhảy múa / dừng lại"
        // - Dùng :score #threshold riêng theo độ dài từ khóa để vừa nhạy khẩu lệnh dài vừa không kích nhầm.
        val DEFAULT_KEYWORDS_V2 = """
HH AY1 T AO1 K ER1 :2.9 #0.05 @Hi_Thỏ_Khờ
HH AY1 T AO1 HH ER1 :2.9 #0.05 @Hi_Thỏ_Khờ
HH AY1 T AA1 K ER1 :2.9 #0.05 @Hi_Thỏ_Khờ
HH AY1 T AA1 HH ER1 :2.9 #0.05 @Hi_Thỏ_Khờ
HH AY1 TH AO1 K ER1 :2.9 #0.05 @Hi_Thỏ_Khờ
HH AY0 T AO1 K ER1 :2.9 #0.05 @Hi_Thỏ_Khờ
āi t ào h ē :2.9 #0.05 @Hi_Thỏ_Khờ
āi t ào h é :2.9 #0.05 @Hi_Thỏ_Khờ
āi t ào k ē :2.9 #0.05 @Hi_Thỏ_Khờ
āi t ào k è :2.9 #0.05 @Hi_Thỏ_Khờ
h āi t ào h ē :2.9 #0.05 @Hi_Thỏ_Khờ
h āi t ào h é :2.9 #0.05 @Hi_Thỏ_Khờ
h āi t ào k è :2.9 #0.05 @Hi_Thỏ_Khờ
h āi t ǎo h ē :2.9 #0.05 @Hi_Thỏ_Khờ
h āi t ǎo h é :2.9 #0.05 @Hi_Thỏ_Khờ
h āi t ǎo k è :2.9 #0.05 @Hi_Thỏ_Khờ
h āi d ào k è :2.9 #0.05 @Hi_Thỏ_Khờ
h āi d ào h ē :2.9 #0.05 @Hi_Thỏ_Khờ
h āi h ǎo h ē :2.9 #0.05 @Hi_Thỏ_Khờ
h āi h ǎo h é :2.9 #0.05 @Hi_Thỏ_Khờ
h āi h ǎo k è :2.9 #0.05 @Hi_Thỏ_Khờ
h ái t ào h ē :2.9 #0.05 @Hi_Thỏ_Khờ
h ài t ào h ē :2.9 #0.05 @Hi_Thỏ_Khờ
h āi h òu k ē :2.9 #0.05 @Hi_Thỏ_Khờ
h āi h òu h é :2.9 #0.05 @Hi_Thỏ_Khờ
h āi t uǒ h é :2.9 #0.05 @Hi_Thỏ_Khờ
h āi t uǒ k è :2.9 #0.05 @Hi_Thỏ_Khờ
n ǐ k ào h ē :2.9 #0.05 @Hi_Thỏ_Khờ
n ǐ k ào h é :2.9 #0.05 @Hi_Thỏ_Khờ
n ǐ t ào h ē :2.9 #0.05 @Hi_Thỏ_Khờ
h āi k ào h ē :2.9 #0.05 @Hi_Thỏ_Khờ
h āi k ào h é :2.9 #0.05 @Hi_Thỏ_Khờ
āi k ào h ē :2.9 #0.05 @Hi_Thỏ_Khờ
y ī t ào h ē :2.9 #0.05 @Hi_Thỏ_Khờ
y ī t ào h é :2.9 #0.05 @Hi_Thỏ_Khờ
y ī t ǎo h ē :2.9 #0.05 @Hi_Thỏ_Khờ
y ī d ào h ē :2.9 #0.05 @Hi_Thỏ_Khờ
y ī k ào h ē :2.9 #0.05 @Hi_Thỏ_Khờ
y ī t ào k è :2.9 #0.05 @Hi_Thỏ_Khờ
y í t ào h ē :2.9 #0.05 @Hi_Thỏ_Khờ
y ì t ào h ē :2.9 #0.05 @Hi_Thỏ_Khờ
y ī h ǎo h ē :2.9 #0.05 @Hi_Thỏ_Khờ
y ī h ǎo h é :2.9 #0.05 @Hi_Thỏ_Khờ
n ǐ t ou h ē :2.9 #0.05 @Hi_Thỏ_Khờ
n ǐ t ou h ēng :2.9 #0.05 @Hi_Thỏ_Khờ
n ǐ t óu h é :2.9 #0.05 @Hi_Thỏ_Khờ
n ǐ t òu h ē :2.9 #0.05 @Hi_Thỏ_Khờ
n ǐ k òu k ēng :2.9 #0.05 @Hi_Thỏ_Khờ
n ǐ k òu h ē :2.9 #0.05 @Hi_Thỏ_Khờ
h āi t óu h é :2.9 #0.05 @Hi_Thỏ_Khờ
h āi t óu h ē :2.9 #0.05 @Hi_Thỏ_Khờ
h āi t òu h é :2.9 #0.05 @Hi_Thỏ_Khờ
h āi t òu h ē :2.9 #0.05 @Hi_Thỏ_Khờ
h āi t ǒu h é :2.9 #0.05 @Hi_Thỏ_Khờ
h āi t ou h ē :2.9 #0.05 @Hi_Thỏ_Khờ
h āi t ou h é :2.9 #0.05 @Hi_Thỏ_Khờ
h āi t ōu h é :2.9 #0.05 @Hi_Thỏ_Khờ
h āi t ō h ē :2.9 #0.05 @Hi_Thỏ_Khờ
h āi t ǎo k ě :2.9 #0.05 @Hi_Thỏ_Khờ
h āi t ào k ě :2.9 #0.05 @Hi_Thỏ_Khờ
h āi t uǒ k ě :2.9 #0.05 @Hi_Thỏ_Khờ
h āi t uō h é :2.9 #0.05 @Hi_Thỏ_Khờ
h āi k òu h ē :2.9 #0.05 @Hi_Thỏ_Khờ
h āi k óu h é :2.9 #0.05 @Hi_Thỏ_Khờ
h āi k ǎo h é :2.9 #0.05 @Hi_Thỏ_Khờ
h āi d ǎo h ē :2.9 #0.05 @Hi_Thỏ_Khờ
h āi d óu h é :2.9 #0.05 @Hi_Thỏ_Khờ
h ǎi t ào h é :2.9 #0.05 @Hi_Thỏ_Khờ
h ǎi t ào h ē :2.9 #0.05 @Hi_Thỏ_Khờ
h ǎi t ǎo h é :2.9 #0.05 @Hi_Thỏ_Khờ
h ǎi t óu h é :2.9 #0.05 @Hi_Thỏ_Khờ
h ái t ǎo h é :2.9 #0.05 @Hi_Thỏ_Khờ
h ái t ǎo h ē :2.9 #0.05 @Hi_Thỏ_Khờ
h ái t óu h é :2.9 #0.05 @Hi_Thỏ_Khờ
h ài t ào h é :2.9 #0.05 @Hi_Thỏ_Khờ
h ài t óu h é :2.9 #0.05 @Hi_Thỏ_Khờ
āi t óu h é :2.9 #0.05 @Hi_Thỏ_Khờ
āi t ǎo h ē :2.9 #0.05 @Hi_Thỏ_Khờ
āi t ǎo h é :2.9 #0.05 @Hi_Thỏ_Khờ
h ǎo h ē ēi :3.1 #0.035 @Thỏ_Khờ_ơi
h ǎo h é ēi :3.1 #0.035 @Thỏ_Khờ_ơi
h ǎo k è ēi :3.1 #0.035 @Thỏ_Khờ_ơi
h ǎo h ē er :3.1 #0.035 @Thỏ_Khờ_ơi
h ǎo h ē ér :3.1 #0.035 @Thỏ_Khờ_ơi
h ǎo h ēi :3.1 #0.035 @Thỏ_Khờ_ơi
h ǎo h éi :3.1 #0.035 @Thỏ_Khờ_ơi
t ā y ào h é ā y ī :3.1 #0.035 @Thỏ_Khờ_ơi
t ā y ào h ē ā y ī :3.1 #0.035 @Thỏ_Khờ_ơi
y ào h é ā y ī :3.1 #0.035 @Thỏ_Khờ_ơi
y ào h ē ā y ī :3.1 #0.035 @Thỏ_Khờ_ơi
t ào h é ā y ī :3.1 #0.035 @Thỏ_Khờ_ơi
t ào h ē ā y ī :3.1 #0.035 @Thỏ_Khờ_ơi
t ào h é āi :3.1 #0.035 @Thỏ_Khờ_ơi
d ào h é ā y ī :3.1 #0.035 @Thỏ_Khờ_ơi
h ǎo h é ā y ī :3.1 #0.035 @Thỏ_Khờ_ơi
t ào h ē ēi :3.1 #0.035 @Thỏ_Khờ_ơi
t ào h ēi :3.1 #0.035 @Thỏ_Khờ_ơi
t ào k è ēi :3.1 #0.035 @Thỏ_Khờ_ơi
t ǎo h é ēi :3.1 #0.035 @Thỏ_Khờ_ơi
d ào k è ēi :3.1 #0.035 @Thỏ_Khờ_ơi
d ào h ēi :3.1 #0.035 @Thỏ_Khờ_ơi
d ào h é ēi :3.1 #0.035 @Thỏ_Khờ_ơi
T AO1 K ER1 ER1 :3.1 #0.035 @Thỏ_Khờ_ơi
T AO1 HH ER1 ER1 :3.1 #0.035 @Thỏ_Khờ_ơi
T AO1 K ER1 OY1 :3.1 #0.035 @Thỏ_Khờ_ơi
q iáo t òu h é :3.0 #0.045 @Chào_Thỏ_Khờ
q iáo t òu h ē :3.0 #0.045 @Chào_Thỏ_Khờ
q iāo t òu h é :3.0 #0.045 @Chào_Thỏ_Khờ
q iáo t ào h é :3.0 #0.045 @Chào_Thỏ_Khờ
ch áo t òu h é :3.0 #0.045 @Chào_Thỏ_Khờ
q iāo k è h é :3.0 #0.045 @Chào_Thỏ_Khờ
q iāo k è h ē :3.0 #0.045 @Chào_Thỏ_Khờ
q iáo k è h ē :3.0 #0.045 @Chào_Thỏ_Khờ
q iǎng k è h ē :3.0 #0.045 @Chào_Thỏ_Khờ
q iǎng k è h é :3.0 #0.045 @Chào_Thỏ_Khờ
q iǎng t ào h ē :3.0 #0.045 @Chào_Thỏ_Khờ
q iǎng t ào h é :3.0 #0.045 @Chào_Thỏ_Khờ
q iǎng h ǎo h ē :3.0 #0.045 @Chào_Thỏ_Khờ
j iǎng k è h ē :3.0 #0.045 @Chào_Thỏ_Khờ
q iāo h ǎo h é :3.0 #0.045 @Chào_Thỏ_Khờ
q iāo t ào h ē :3.0 #0.045 @Chào_Thỏ_Khờ
q iāo d ào k è :3.0 #0.045 @Chào_Thỏ_Khờ
q iáo k è h é :3.0 #0.045 @Chào_Thỏ_Khờ
q iáo h ǎo h ē :3.0 #0.045 @Chào_Thỏ_Khờ
ch áo h ǎo h ē :3.0 #0.045 @Chào_Thỏ_Khờ
ch áo h ǎo h é :3.0 #0.045 @Chào_Thỏ_Khờ
ch áo h ǎo k è :3.0 #0.045 @Chào_Thỏ_Khờ
ch áo t ào h ē :3.0 #0.045 @Chào_Thỏ_Khờ
ch áo t ào k è :3.0 #0.045 @Chào_Thỏ_Khờ
ch áo d ào k è :3.0 #0.045 @Chào_Thỏ_Khờ
ch ào h ǎo h ē :3.0 #0.045 @Chào_Thỏ_Khờ
ch ào t ào h ē :3.0 #0.045 @Chào_Thỏ_Khờ
CH AW1 T AO1 K ER1 :3.0 #0.045 @Chào_Thỏ_Khờ
CH AW1 T AO1 HH ER1 :3.0 #0.045 @Chào_Thỏ_Khờ
CH AW1 T AA1 K ER1 :3.0 #0.045 @Chào_Thỏ_Khờ
h ǎo h ěn n ián w ēi :2.5 #0.095 @Motor_Forward
h ǎo h ěn t iàn l ēn :2.5 #0.095 @Motor_Forward
h ǎo h é t iàn l ēn :2.5 #0.095 @Motor_Forward
h ǎo k è t iàn l ēn :2.5 #0.095 @Motor_Forward
d ào k è t iàn l ēn :2.5 #0.095 @Motor_Forward
t ào h ē t iàn l ēn :2.5 #0.095 @Motor_Forward
T AO1 K ER1 T IY1 N L EH1 N :2.5 #0.095 @Motor_Forward
d ào k ě n éng d ā y í :2.5 #0.095 @Motor_Backward
d ào k ě l uì l ài :2.5 #0.095 @Motor_Backward
d ào k è l uì l ài :2.5 #0.095 @Motor_Backward
h ǎo h é l uì l ài :2.5 #0.095 @Motor_Backward
h ǎo k è l uì l ài :2.5 #0.095 @Motor_Backward
t ào h ē l uì l ài :2.5 #0.095 @Motor_Backward
T AO1 K ER1 L UW1 Y L AY1 :2.5 #0.095 @Motor_Backward
h ǎo h é g uān y ī j iā :2.5 #0.095 @Motor_Left
h ǎo k è g uān y ī j iā :2.5 #0.095 @Motor_Left
h ǎo h é g uāi zh ái :2.5 #0.095 @Motor_Left
h ǎo k è g uāi zh ái :2.5 #0.095 @Motor_Left
d ào k è g uāi zh ái :2.5 #0.095 @Motor_Left
t ào h ē g uāi zh ái :2.5 #0.095 @Motor_Left
T AO1 K ER1 K W AY1 CH AY1 :2.5 #0.095 @Motor_Left
h ǎo k è h uān y ī f àn :2.5 #0.095 @Motor_Right
h ǎo h é h uān y ī f àn :2.5 #0.095 @Motor_Right
h ǎo h é g uāi f ǎi :2.5 #0.095 @Motor_Right
h ǎo k è g uāi f ǎi :2.5 #0.095 @Motor_Right
d ào k è g uāi f ǎi :2.5 #0.095 @Motor_Right
t ào h ē g uāi f ǎi :2.5 #0.095 @Motor_Right
T AO1 K ER1 K W AY1 F AY1 :2.5 #0.095 @Motor_Right
d ào k è g ēn d ōu :2.5 #0.095 @Motor_Nod
h ǎo h é g ēn d ōu :2.5 #0.095 @Motor_Nod
h ǎo k è g ēn d ōu :2.5 #0.095 @Motor_Nod
t ào h ē g ēn d ōu :2.5 #0.095 @Motor_Nod
d ào k è g è d òu :2.5 #0.095 @Motor_Nod
h ǎo h é g è d òu :2.5 #0.095 @Motor_Nod
T AO1 K ER1 G AH1 T D AW1 :2.5 #0.095 @Motor_Nod
h ǎo h ē n èi g uó :2.5 #0.095 @Motor_Dance
h ǎo h é n èi g uó :2.5 #0.095 @Motor_Dance
h ǎo k è n èi g uó :2.5 #0.095 @Motor_Dance
d ào k è n èi g uó :2.5 #0.095 @Motor_Dance
h ǎo h é n iá m uá :2.5 #0.095 @Motor_Dance
h ǎo k è n iá m uá :2.5 #0.095 @Motor_Dance
d ào k è n iá m uá :2.5 #0.095 @Motor_Dance
t ào h ē n iá m uá :2.5 #0.095 @Motor_Dance
T AO1 K ER1 N AY1 M UW1 AA0 :2.5 #0.095 @Motor_Dance
h ǎo g è zh ēn d e :2.5 #0.095 @Thỏ_Khờ_dừng_lại
h ǎo h é zh ēn d e :2.5 #0.095 @Thỏ_Khờ_dừng_lại
h ǎo k è zh ēn d e :2.5 #0.095 @Thỏ_Khờ_dừng_lại
h ǎo h é y íng l ài :2.5 #0.095 @Thỏ_Khờ_dừng_lại
h ǎo k è y íng l ài :2.5 #0.095 @Thỏ_Khờ_dừng_lại
d ào k è y íng l ài :2.5 #0.095 @Thỏ_Khờ_dừng_lại
t ào h ē y íng l ài :2.5 #0.095 @Thỏ_Khờ_dừng_lại
T AO1 K ER1 Z IH1 NG L AY1 :2.5 #0.095 @Thỏ_Khờ_dừng_lại
""".trimIndent() + "\n"

        @Volatile
        var currentState: String = STATE_PAUSED
            private set

        @Volatile
        var statusDetail: String = "Chưa khởi động"
            private set

        @Volatile
        var lastTriggerInfo: String = "Chưa có lượt gọi nào"
            private set

        @Volatile
        var lastPeakLevel: Int = 0
            private set

        @Volatile
        var lastNoiseFloor: Int = 0
            private set

        @Volatile
        var isAudioGateOpen: Boolean = false
            private set

        @Volatile
        var activeMusicLibrary: MinaMusicLibrary? = null
            private set

        @Volatile
        var isBlackoutVisible: Boolean = false
            private set

        @Volatile
        var lilyWsState: String = "IDLE"
            private set

        @Volatile
        var lilyTxQueueBytes: Long = 0L
            private set

        @Volatile
        var lilyWsRto: Int = 0
            private set

        @Volatile
        var lilyTxRateBps: Long = 0L
            private set

        @Volatile
        var lilyPostTtsReviveCount: Int = 0
            private set

        @Volatile
        var wifiHighPerfLocked: Boolean = false
            private set

        @Volatile
        var isSleepFaceDimmed: Boolean = false

        @Volatile
        var currentBrightnessPercent: Int = DEFAULT_BRIGHTNESS_PERCENT
            private set

        @Volatile
        var lastUserActivityMs: Long = System.currentTimeMillis()
            private set

        @Volatile
        var lastIdleSeconds: Long = 0L
            private set

        @Volatile
        var isAutoShutdownCountdownVisible: Boolean = false
            private set

        @Volatile
        var suppressedNoiseCount: Int = 0
            private set

        fun markUserActivity(reason: String = "") {
            lastUserActivityMs = System.currentTimeMillis()
            lastIdleSeconds = 0L
            if (reason.isNotBlank()) {
                Log.d(TAG, "markUserActivity: $reason")
            }
        }

        // Bộ lọc thông cao Butterworth bậc 2 (fc = 200Hz @ 16kHz, Q = 0.7071):
        // Triệt tiêu mạnh tiếng ồn quạt/máy lạnh/ù bàn 50–150Hz (-12..-24dB) mà giữ nguyên 100% băng giọng người 300–7000Hz!
        class BiquadHpf200 {
            private var x1 = 0f
            private var x2 = 0f
            private var y1 = 0f
            private var y2 = 0f
            private var initialized = false

            fun process(x: Float): Float {
                if (!initialized) {
                    x1 = x
                    x2 = x
                    y1 = 0f
                    y2 = 0f
                    initialized = true
                    return 0f
                }
                val y = 0.94597686f * x - 1.89195371f * x1 + 0.94597686f * x2 +
                    1.88903308f * y1 - 0.89487435f * y2
                x2 = x1
                x1 = x
                y2 = y1
                y1 = y
                return y
            }
        }

        data class LearnWakeResult(
            val ok: Boolean,
            val learned: Boolean,
            val tokens: String,
            val addedLine: String,
            val peak: Int,
            val meanAbs: Int,
            val message: String
        )

        @SuppressLint("MissingPermission")
        fun learnWakeVoiceSync(
            context: Context,
            label: String = "Hi_Thỏ_Khờ",
            durationMs: Int = 3200,
            playBeep: Boolean = true,
            saveToKeywords: Boolean = true,
            onReadyToRecord: (() -> Unit)? = null
        ): LearnWakeResult {
            val appCtx = context.applicationContext
            val modelDir = File(appCtx.filesDir, "mina_kws")
            val enc = File(modelDir, "encoder.int8.onnx")
            val dec = File(modelDir, "decoder.onnx")
            val joi = File(modelDir, "joiner.int8.onnx")
            val tok = File(modelDir, "tokens.txt")
            if (!enc.exists() || !dec.exists() || !joi.exists() || !tok.exists()) {
                return LearnWakeResult(false, false, "", "", 0, 0, "Model KWS chưa sẵn sàng")
            }

            // 1. Tạm nhường Mic của MinaBridgeService
            val yieldIntent = Intent(appCtx, MinaBridgeService::class.java)
                .setAction(ACTION_YIELD_30S)
                .putExtra("yield_ms", 15_000L)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) appCtx.startForegroundService(yieldIntent)
                else appCtx.startService(yieldIntent)
            } catch (_: Throwable) {}
            Thread.sleep(450)

            // 2. Phát bíp báo hiệu sẵn sàng thu âm trước khi mở AudioRecord
            if (playBeep) {
                try {
                    val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 85)
                    tg.startTone(ToneGenerator.TONE_PROP_BEEP, 90)
                    Thread.sleep(260)
                    tg.release()
                } catch (_: Throwable) {}
            }

            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val gainX10 = prefs.getInt(KEY_SW_GAIN_X10, 25).coerceIn(5, 120)
            val sampleRate = 16000
            val ms = durationMs.coerceIn(1200, 6000)
            val totalMono = (sampleRate * ms) / 1000
            val monoOut = ShortArray(totalMono)
            val minBuf = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            val bufSize = (minBuf * 8).coerceAtLeast(131072)

            var rec: AudioRecord? = null
            var written = 0
            var peak = 0
            var sumAbs = 0L
            try {
                rec = AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufSize
                )
                if (rec.state != AudioRecord.STATE_INITIALIZED) {
                    return LearnWakeResult(false, false, "", "", 0, 0, "Không mở được Micro ghi âm")
                }
                rec.startRecording()
                onReadyToRecord?.invoke()

                val readBuf = ShortArray(1920)
                val hpf200 = BiquadHpf200()
                while (written < totalMono) {
                    val n = rec.read(readBuf, 0, readBuf.size)
                    if (n <= 0) break
                    val mc = (n / 2).coerceAtMost(totalMono - written)
                    for (i in 0 until mc) {
                        val raw = readBuf[i * 2 + 1].toFloat() // right_ADC3
                        val yf = hpf200.process(raw)
                        val boosted = ((yf * gainX10) / 10f).toInt().coerceIn(-32768, 32767)
                        monoOut[written + i] = boosted.toShort()
                        val av = abs(boosted)
                        sumAbs += av
                        if (av > peak) peak = av
                    }
                    written += mc
                }
            } catch (t: Throwable) {
                return LearnWakeResult(false, false, "", "", peak, 0, "Lỗi ghi âm: ${t.message}")
            } finally {
                try { rec?.stop() } catch (_: Throwable) {}
                try { rec?.release() } catch (_: Throwable) {}
            }

            val meanAbs = if (written > 0) (sumAbs / written).toInt() else 0
            val phones = MinaKwsNative.nativeDecodePhonemes(
                enc.absolutePath,
                dec.absolutePath,
                joi.absolutePath,
                tok.absolutePath,
                monoOut,
                written
            ).trim()

            var addedLine = ""
            var learned = false
            val msg: String
            if (saveToKeywords && phones.split(Regex("\\s+")).count { it.isNotBlank() } >= 2) {
                val saved = appendCustomWakeKeyword(appCtx, phones, label)
                if (saved != null) {
                    addedLine = saved
                    learned = true
                    msg = "Đã học giọng của chị Mina: [$phones]"
                    if (playBeep) {
                        try {
                            val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 85)
                            tg.startTone(ToneGenerator.TONE_PROP_ACK, 120)
                            Thread.sleep(220)
                            tg.release()
                        } catch (_: Throwable) {}
                    }
                } else {
                    msg = "Chưa đủ âm tiết rõ ràng ([$phones]), hãy nói lại gần & rõ hơn nhé!"
                }
            } else if (!saveToKeywords) {
                msg = if (phones.isNotEmpty()) "Giải mã được: [$phones]" else "Không nghe thấy giọng nói rõ"
            } else {
                msg = "Chưa nghe rõ câu gọi (peak=$peak, tokens=[$phones]), hãy bấm lại và nói rõ 'Hi Thỏ Khờ' nhé!"
            }

            // 3. Khôi phục ngay lắng nghe 24/7 (xóa yield 15s ngay lập tức!)
            if (prefs.getBoolean(KEY_ENABLED, true)) {
                val resumeIntent = Intent(appCtx, MinaBridgeService::class.java).setAction(ACTION_START_LISTENING)
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) appCtx.startForegroundService(resumeIntent)
                    else appCtx.startService(resumeIntent)
                } catch (_: Throwable) {}
            }
            return LearnWakeResult(true, learned, phones, addedLine, peak, meanAbs, msg)
        }

        fun getKeywordsFile(context: Context): File {
            val dir = File(context.filesDir, "mina_kws")
            if (!dir.exists()) dir.mkdirs()
            return File(dir, "keywords.txt")
        }

        fun getCustomKeywordsFile(context: Context): File {
            val dir = File(context.filesDir, "mina_kws")
            if (!dir.exists()) dir.mkdirs()
            return File(dir, "custom_keywords.txt")
        }

        fun rebuildKeywordsFile(context: Context): Int {
            val baseLines = DEFAULT_KEYWORDS_V2.lines().map { it.trim() }.filter { it.isNotEmpty() }
            val customFile = getCustomKeywordsFile(context)
            val customLines = if (customFile.exists()) {
                customFile.readText(Charsets.UTF_8).lines().map { it.trim() }.filter { it.isNotEmpty() }
            } else {
                emptyList()
            }
            val merged = LinkedHashSet<String>()
            merged.addAll(baseLines)
            merged.addAll(customLines)
            val kwFile = getKeywordsFile(context)
            kwFile.writeText(merged.joinToString("\n") + "\n", Charsets.UTF_8)
            return merged.size
        }

        fun appendCustomWakeKeyword(context: Context, rawTokens: String, label: String = "Hi_Thỏ_Khờ"): String? {
            val cleanTokens = rawTokens.trim().replace(Regex("\\s+"), " ")
            val parts = cleanTokens.split(" ").filter { it.isNotBlank() }
            if (parts.size < 2) return null
            val cleanLabel = label.trim().removePrefix("@").ifBlank { "Hi_Thỏ_Khờ" }
            val score = if (parts.size >= 4) "2.8" else "2.6"
            val threshold = if (parts.size >= 4) "0.050" else "0.065"
            val line = "$cleanTokens :$score #$threshold @$cleanLabel"
            val customFile = getCustomKeywordsFile(context)
            val existing = if (customFile.exists()) {
                customFile.readText(Charsets.UTF_8).lines().map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
            } else {
                mutableListOf()
            }
            if (existing.none { it.startsWith("$cleanTokens ") }) {
                existing.add(line)
                customFile.writeText(existing.joinToString("\n") + "\n", Charsets.UTF_8)
            }
            rebuildKeywordsFile(context)
            val reload = Intent(context, MinaBridgeService::class.java).setAction(ACTION_RELOAD_CONFIG)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(reload)
                else context.startService(reload)
            } catch (_: Throwable) {}
            Log.i(TAG, "Learned custom wake keyword: $line")
            return line
        }
    }

    private val workerRunning = AtomicBoolean(false)
    private val reloadRequested = AtomicBoolean(false)
    private val manualWakeRequested = AtomicBoolean(false)
    private val touchYieldRequested = AtomicBoolean(false)
    @Volatile
    private var activeQueueLock: Object? = null
    @Volatile
    private var forceYieldUntilMs: Long = 0L

    private var orchestratorThread: Thread? = null
    private var musicLibrary: MinaMusicLibrary? = null
    private var mcpServer: MinaLocalMcpServer? = null
    private var cpuWakeLock: PowerManager.WakeLock? = null
    private var wifiHighPerfLock: WifiManager.WifiLock? = null
    private var cachedLilyUid: Int = -1
    private lateinit var audioManager: AudioManager
    private lateinit var windowManager: WindowManager
    private var landscapeOverlayView: View? = null
    private var floatingPillView: TextView? = null
    private var quickPanelView: View? = null
    private var blackoutOverlayView: View? = null
    private var shutdownOverlayView: View? = null
    private var shutdownCountdownRunnable: Runnable? = null
    private var isDeepPowerSaveActive: Boolean = false
    private var isAutoIdleBlackout: Boolean = false
    private var lastKnownCharging: Boolean? = null
    private var rotationWatchRegistered = false
    private val mainHandler = Handler(Looper.getMainLooper())

    private val batteryRefreshRunnable = object : Runnable {
        override fun run() {
            updateFloatingPillText()
            evaluateIdlePowerSaving()
            syncWifiHighPerfLock()
            mainHandler.postDelayed(this, 5_000L)
        }
    }

    private val rotationSettingsObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            enforceSystemRotationSettings()
        }
    }

    private val screenStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            applyRotationLockPolicy()
        }
    }

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        createNotificationChannel()
        startForeground(NOTIF_ID, buildNotification("🐰 Thỏ Khờ của chị Mina • 18 Gia sư & Kho Nhạc sẵn sàng"))

        registerRotationWatchers()
        applyRotationLockPolicy()
        VisbotMotorController.onFrontSensorPressed = { sensorId ->
            Log.i(TAG, "Physical Visbot touch/button pressed ($sensorId)")
            if (blackoutOverlayView != null) {
                mainHandler.post { exitBlackoutOverlay() }
            } else if (workerRunning.get()) {
                manualWakeRequested.set(true)
            } else {
                triggerLilyConversation("Chạm nút thân máy ($sensorId)")
            }
        }
        VisbotMotorController.init(applicationContext)

        val lib = MinaMusicLibrary(applicationContext) {
            mainHandler.post {
                if (musicLibrary?.isPlaying == true) {
                    markUserActivity("Music playing")
                }
                syncWifiHighPerfLock()
                updateFloatingPillText()
                broadcastUiUpdate()
            }
        }
        musicLibrary = lib
        activeMusicLibrary = lib

        mcpServer = MinaLocalMcpServer(
            appContext = applicationContext,
            musicLibrary = lib,
            onPowerSave = {
                mainHandler.post { enterBlackoutOverlay(deepPowerSave = true) }
                "Đã vào chế độ Tiết kiệm pin sâu."
            },
            onScreenOff = {
                mainHandler.post { enterBlackoutOverlay(deepPowerSave = false) }
                "Đã tắt màn hình."
            },
            onPowerOff = {
                mainHandler.post { performPowerOffFromService() }
                "Đã mở bảng Tắt nguồn hệ thống."
            },
            onSetBrightness = { pct ->
                mainHandler.post { applyScreenBrightnessPercent(pct, persist = true) }
                "Đã chỉnh độ sáng màn hình về ${pct.coerceIn(5, 100)}%."
            },
            onAutoShutdownNow = { reason, sec ->
                mainHandler.post { startAutoShutdownCountdown(reason, countdownSec = sec) }
                "Đang đếm ngược ${sec} giây để tự tắt nguồn ($reason)."
            },
            onCancelAutoShutdown = {
                mainHandler.post { cancelAutoShutdownCountdown() }
                "Đã hủy hẹn giờ tắt nguồn."
            }
        ).also { it.start() }

        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_BRIGHTNESS_MIGRATED_V140, false)) {
            prefs.edit()
                .putInt(KEY_BRIGHTNESS_PERCENT, DEFAULT_BRIGHTNESS_PERCENT)
                .putInt(KEY_AUTO_SHUTDOWN_MINUTES, DEFAULT_AUTO_SHUTDOWN_MINUTES)
                .putBoolean(KEY_AUTO_SHUTDOWN_ONLY_BATTERY, true)
                .putInt(KEY_AUTO_SCREEN_OFF_SEC, DEFAULT_AUTO_SCREEN_OFF_SEC)
                .putInt(KEY_LOW_BATTERY_SHUTDOWN_PCT, DEFAULT_LOW_BATTERY_SHUTDOWN_PCT)
                .putBoolean(KEY_BRIGHTNESS_MIGRATED_V140, true)
                .apply()
            Log.i(TAG, "Migrated to v1.4.0 power policy: brightness=45%, autoShutdown=10m (battery only), screenOff=2m")
        }
        applyScreenBrightnessPercent(prefs.getInt(KEY_BRIGHTNESS_PERCENT, DEFAULT_BRIGHTNESS_PERCENT), persist = false)
        markUserActivity("Service onCreate")
        if (!prefs.getBoolean(KEY_KWS_MIGRATED_V122, false)) {
            // Lily v3.1.2 đóng hẳn AudioRecord khi về trạng thái Zzz -> bật KWS "Hi Lily / Lily ơi" mặc định
            // và tự nhường Mic tức thì (< 5ms) mỗi khi Lily đàm thoại!
            prefs.edit()
                .putBoolean(KEY_ENABLED, true)
                .putBoolean(KEY_KWS_MIGRATED_V11, true)
                .putBoolean(KEY_KWS_MIGRATED_V122, true)
                .apply()
            Log.i(TAG, "Migrated to v1.2.2: enabled offline 'Hi Lily / Lily ơi' KWS with auto Mic-yield")
        }
        if (prefs.getBoolean(KEY_ENABLED, true)) {
            startWorkerIfNeeded()
        } else {
            // Không giữ CPU WakeLock khi tắt KWS -> tiết kiệm pin
            releaseCpuWakeLock()
            val active = MinaTutorCatalog.getActive(applicationContext)
            updateState(STATE_PAUSED, "Lily thủ công • 18 Gia sư, Kho Nhạc & Nguồn • ${active.shortName}")
        }

        applyFloatingPillPolicy()
        mainHandler.postDelayed(batteryRefreshRunnable, 5_000L)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        applyRotationLockPolicy()
        applyFloatingPillPolicy()
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        when (intent?.action) {
            ACTION_BOOT_LAUNCH_LILY -> {
                if (prefs.getBoolean(KEY_AUTO_LAUNCH_LILY_BOOT, true)) {
                    Log.i(TAG, "Boot completed -> scheduling auto-launch of Lily chat UI")
                    mainHandler.postDelayed({ launchLilyChatScreen() }, 4500L)
                }
                if (prefs.getBoolean(KEY_ENABLED, true)) {
                    startWorkerIfNeeded()
                }
            }
            ACTION_POWER_SAVE -> {
                mainHandler.post { enterBlackoutOverlay(deepPowerSave = true) }
            }
            ACTION_SCREEN_OFF -> {
                mainHandler.post { enterBlackoutOverlay(deepPowerSave = false) }
            }
            ACTION_POWER_OFF -> {
                mainHandler.post { performPowerOffFromService() }
            }
            ACTION_WAKE_FROM_BLACKOUT -> {
                mainHandler.post { exitBlackoutOverlay() }
            }
            ACTION_TOGGLE_LILY_MENU -> {
                mainHandler.post { MinaPowerAccessibilityService.toggleLilyAndMenu(applicationContext) }
            }
            ACTION_UPDATE_FLOATING_PILL -> {
                applyFloatingPillPolicy()
            }
            ACTION_SET_BRIGHTNESS -> {
                val pct = intent.getIntExtra("brightness_percent", DEFAULT_BRIGHTNESS_PERCENT)
                mainHandler.post {
                    markUserActivity("Set brightness $pct%")
                    applyScreenBrightnessPercent(pct, persist = true)
                }
            }
            ACTION_UPDATE_POWER_POLICY -> {
                markUserActivity("Update power policy")
                mainHandler.post {
                    updateFloatingPillText()
                    broadcastUiUpdate()
                }
            }
            ACTION_TRIGGER_AUTO_SHUTDOWN -> {
                val reason = intent.getStringExtra("reason") ?: "Tự tắt nguồn tiết kiệm pin"
                val sec = intent.getIntExtra("countdown_sec", 15).coerceIn(3, 60)
                mainHandler.post { startAutoShutdownCountdown(reason, countdownSec = sec) }
            }
            ACTION_CANCEL_AUTO_SHUTDOWN -> {
                mainHandler.post { cancelAutoShutdownCountdown() }
            }
            ACTION_MUSIC_CMD -> {
                val mAct = intent.getStringExtra("music_action") ?: ""
                val cat = intent.getStringExtra("category") ?: ""
                val lib = musicLibrary
                if (lib != null) {
                    when (mAct) {
                        "play_cat" -> lib.playCategoryAsync(cat) { msg ->
                            Toast.makeText(applicationContext, msg.substringBefore(" ("), Toast.LENGTH_SHORT).show()
                        }
                        "next" -> lib.next(0L)
                        "previous" -> lib.previous(0L)
                        "pause" -> lib.pause()
                        "resume" -> lib.resume()
                        "stop" -> lib.stop()
                    }
                }
            }
            ACTION_APPLY_ROTATION_LOCK -> {
                applyRotationLockPolicy()
                if (!prefs.getBoolean(KEY_ENABLED, false)) {
                    val active = MinaTutorCatalog.getActive(applicationContext)
                    updateState(STATE_PAUSED, "Lily mặc định • 18 Gia sư, Kho Nhạc & Nguồn • ${active.shortName}")
                }
            }
            ACTION_PAUSE_LISTENING -> {
                prefs.edit().putBoolean(KEY_ENABLED, false).apply()
                stopWorker()
                val active = MinaTutorCatalog.getActive(applicationContext)
                updateState(STATE_PAUSED, "Lily mặc định • 18 Gia sư, Kho Nhạc & Nguồn • ${active.shortName}")
            }
            ACTION_START_LISTENING -> {
                prefs.edit().putBoolean(KEY_ENABLED, true).apply()
                forceYieldUntilMs = 0L
                activeQueueLock?.let { lk -> synchronized(lk) { lk.notifyAll() } }
                startWorkerIfNeeded()
            }
            ACTION_RELOAD_CONFIG -> {
                reloadRequested.set(true)
                activeQueueLock?.let { lk -> synchronized(lk) { lk.notifyAll() } }
                if (prefs.getBoolean(KEY_ENABLED, true)) {
                    startWorkerIfNeeded()
                }
            }
            ACTION_YIELD_30S -> {
                val yieldMs = (intent.getLongExtra("yield_ms", 30_000L)).coerceIn(2_000L, 120_000L)
                forceYieldUntilMs = System.currentTimeMillis() + yieldMs
                activeQueueLock?.let { lk -> synchronized(lk) { lk.notifyAll() } }
                if (prefs.getBoolean(KEY_ENABLED, true)) {
                    startWorkerIfNeeded()
                }
                Log.i(TAG, "Requested ${yieldMs}ms mic yield")
            }
            ACTION_WAKE_LILY_NOW -> {
                if (workerRunning.get()) {
                    manualWakeRequested.set(true)
                    activeQueueLock?.let { lk -> synchronized(lk) { lk.notifyAll() } }
                } else {
                    triggerLilyConversation("Nút gọi trực tiếp")
                }
            }
            ACTION_MOTOR_CMD -> {
                if (!VisbotMotorController.isInitialized) {
                    VisbotMotorController.init(applicationContext)
                }
                val mv = intent.getStringExtra("move")
                val hd = intent.getStringExtra("head")
                val dur = intent.getLongExtra("durationMs", 1100L)
                if (!mv.isNullOrEmpty()) {
                    val res = VisbotMotorController.move(mv, dur)
                    Log.i(TAG, "ACTION_MOTOR_CMD move($mv) -> $res")
                }
                if (!hd.isNullOrEmpty()) {
                    val res = VisbotMotorController.head(hd)
                    Log.i(TAG, "ACTION_MOTOR_CMD head($hd) -> $res")
                }
            }
            else -> {
                if (prefs.getBoolean(KEY_ENABLED, true)) {
                    startWorkerIfNeeded()
                } else {
                    val active = MinaTutorCatalog.getActive(applicationContext)
                    updateState(STATE_PAUSED, "Lily thủ công • 18 Gia sư, Kho Nhạc & Nguồn • ${active.shortName}")
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(batteryRefreshRunnable)
        stopWorker()
        unregisterRotationWatchers()
        updateLandscapeOverlay(false)
        hideQuickPanel()
        cancelAutoShutdownCountdown()
        exitBlackoutOverlay()
        removeFloatingPill()
        mcpServer?.stop()
        mcpServer = null
        musicLibrary?.stop()
        musicLibrary = null
        activeMusicLibrary = null
        releaseCpuWakeLock()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun registerRotationWatchers() {
        if (rotationWatchRegistered) return
        try {
            contentResolver.registerContentObserver(
                Settings.System.getUriFor(Settings.System.ACCELEROMETER_ROTATION),
                false,
                rotationSettingsObserver
            )
            contentResolver.registerContentObserver(
                Settings.System.getUriFor(Settings.System.USER_ROTATION),
                false,
                rotationSettingsObserver
            )
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(Intent.ACTION_CONFIGURATION_CHANGED)
            }
            registerReceiver(screenStateReceiver, filter)
            rotationWatchRegistered = true
        } catch (t: Throwable) {
            Log.w(TAG, "registerRotationWatchers warning: ${t.message}")
        }
    }

    private fun unregisterRotationWatchers() {
        if (!rotationWatchRegistered) return
        rotationWatchRegistered = false
        try {
            contentResolver.unregisterContentObserver(rotationSettingsObserver)
        } catch (_: Throwable) {
        }
        try {
            unregisterReceiver(screenStateReceiver)
        } catch (_: Throwable) {
        }
    }

    private fun applyRotationLockPolicy() {
        val lock = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_LOCK_LANDSCAPE, true)
        if (lock) {
            enforceSystemRotationSettings()
        }
        mainHandler.post {
            updateLandscapeOverlay(lock)
        }
    }

    private fun enforceSystemRotationSettings() {
        val lock = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_LOCK_LANDSCAPE, true)
        if (!lock) return
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.System.canWrite(this)) {
                val cr = contentResolver
                if (Settings.System.getInt(cr, Settings.System.ACCELEROMETER_ROTATION, 0) != 0) {
                    Settings.System.putInt(cr, Settings.System.ACCELEROMETER_ROTATION, 0)
                    Log.i(TAG, "Locked Settings.System.ACCELEROMETER_ROTATION -> 0 (308x240)")
                }
                if (Settings.System.getInt(cr, Settings.System.USER_ROTATION, 0) != 0) {
                    Settings.System.putInt(cr, Settings.System.USER_ROTATION, 0)
                    Log.i(TAG, "Locked Settings.System.USER_ROTATION -> 0 (308x240)")
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "enforceSystemRotationSettings warning: ${t.message}")
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    @Suppress("DEPRECATION")
    private fun updateLandscapeOverlay(enable: Boolean) {
        if (!enable) {
            val existing = landscapeOverlayView ?: return
            landscapeOverlayView = null
            try {
                windowManager.removeViewImmediate(existing)
                Log.i(TAG, "Removed Landscape Lock Overlay")
            } catch (_: Throwable) {
            }
            return
        }

        if (landscapeOverlayView != null) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            return
        }

        try {
            val v = View(applicationContext).apply {
                setBackgroundColor(Color.TRANSPARENT)
                setOnTouchListener { _, event ->
                    if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                        markUserActivity("Screen touch")
                        if (!MainActivity.isInForeground && !LilyHomeActivity.isSleepFaceActive) {
                            if (workerRunning.get() && currentState == STATE_LISTENING) {
                                touchYieldRequested.set(true)
                                activeQueueLock?.let { lk -> synchronized(lk) { lk.notifyAll() } }
                            }
                        }
                    }
                    false
                }
            }
            val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                WindowManager.LayoutParams.TYPE_SYSTEM_OVERLAY
            }
            val lp = WindowManager.LayoutParams(
                0,
                0,
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                screenOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                title = "MinaVisbotLandscapeLock"
            }
            windowManager.addView(v, lp)
            landscapeOverlayView = v
            Log.i(TAG, "Attached 0x0 Landscape Lock + OutsideTouch Mic-Yield Overlay (308x240)")
        } catch (t: Throwable) {
            Log.w(TAG, "updateLandscapeOverlay failed: ${t.message}")
        }
    }

    @Suppress("DEPRECATION")
    private fun acquireCpuWakeLock() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            cpuWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mina_lily_bridge:kws_cpu").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Throwable) {
        }
        syncWifiHighPerfLock()
    }

    /**
     * Tiết kiệm pin Wi-Fi (v1.4.0):
     * Chỉ giữ WIFI_MODE_FULL_HIGH_PERF khi đang đàm thoại với Lily VIP (STATE_YIELDED) hoặc đang phát nhạc online.
     * Khi về Gương mặt ngủ (STATE_LISTENING — KWS offline 100% không cần mạng), nhả WifiLock ngay để chip Wi-Fi
     * vào chế độ ngủ tiết kiệm điện 802.11 PSM (giảm ~150-200mA dòng chờ!).
     */
    @Suppress("DEPRECATION")
    private fun syncWifiHighPerfLock() {
        val needHighPerf = (currentState == STATE_YIELDED) || (musicLibrary?.isPlaying == true)
        if (needHighPerf) {
            try {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                if (wm != null && wifiHighPerfLock?.isHeld != true) {
                    wifiHighPerfLock = wm.createWifiLock(
                        WifiManager.WIFI_MODE_FULL_HIGH_PERF,
                        "mina_lily_bridge:wifi_hp"
                    ).apply {
                        setReferenceCounted(false)
                        acquire()
                    }
                    wifiHighPerfLocked = wifiHighPerfLock?.isHeld == true
                    Log.i(TAG, "Acquired WIFI_MODE_FULL_HIGH_PERF lock (active chat/music, held=$wifiHighPerfLocked)")
                }
            } catch (t: Throwable) {
                Log.w(TAG, "acquireWifiLock warning: ${t.message}")
            }
        } else {
            if (wifiHighPerfLock?.isHeld == true) {
                try {
                    wifiHighPerfLock?.release()
                    Log.i(TAG, "Released WIFI_MODE_FULL_HIGH_PERF lock on idle sleep (Wi-Fi PSM enabled to save battery)")
                } catch (_: Throwable) {
                }
            }
            wifiHighPerfLock = null
            wifiHighPerfLocked = false
        }
    }

    private fun releaseCpuWakeLock() {
        try {
            if (cpuWakeLock?.isHeld == true) cpuWakeLock?.release()
        } catch (_: Throwable) {
        }
        cpuWakeLock = null
        try {
            if (wifiHighPerfLock?.isHeld == true) wifiHighPerfLock?.release()
        } catch (_: Throwable) {
        }
        wifiHighPerfLock = null
        wifiHighPerfLocked = false
    }

    private data class LilyWsHealth(
        val hasEstablished443: Boolean,
        val hasCloseWaitStalled: Boolean,
        val maxTxQueueBytes: Long,
        val maxRto: Int
    )

    private fun resolveLilyUid(): Int {
        if (cachedLilyUid > 0) return cachedLilyUid
        return try {
            val uid = packageManager.getApplicationInfo(LILY_PKG, 0).uid
            cachedLilyUid = uid
            uid
        } catch (_: Throwable) {
            -1
        }
    }

    private fun readLilyWebSocketHealth(): LilyWsHealth? {
        val uid = resolveLilyUid()
        if (uid <= 0) return null
        val uidStr = uid.toString()
        var hasEst = false
        var hasCloseWait = false
        var maxTxQ = 0L
        var maxRto = 0
        var parsedAnyFile = false

        for (procPath in arrayOf("/proc/net/tcp6", "/proc/net/tcp")) {
            val f = File(procPath)
            if (!f.canRead()) continue
            try {
                parsedAnyFile = true
                f.forEachLine { rawLine ->
                    val cols = rawLine.trim().split(Regex("\\s+"))
                    if (cols.size < 13) return@forEachLine
                    if (cols[7] != uidStr) return@forEachLine
                    val rem = cols[2]
                    if (!rem.endsWith(":01BB", ignoreCase = true)) return@forEachLine
                    val st = cols[3]
                    if (st != "01" && st != "08") return@forEachLine
                    val txHex = cols[4].substringBefore(":")
                    val txQ = txHex.toLongOrNull(16) ?: 0L
                    val rto = cols[12].toIntOrNull() ?: 0
                    if (st == "01") hasEst = true
                    if (st == "08" && txQ >= 16384L) hasCloseWait = true
                    if (txQ > maxTxQ || (txQ == maxTxQ && rto > maxRto)) {
                        maxTxQ = txQ
                        maxRto = rto
                    }
                }
            } catch (_: Throwable) {
            }
        }
        if (!parsedAnyFile) return null
        return LilyWsHealth(
            hasEstablished443 = hasEst,
            hasCloseWaitStalled = hasCloseWait,
            maxTxQueueBytes = maxTxQ,
            maxRto = maxRto
        )
    }

    private fun readLilyTrafficBytes(): Pair<Long, Long>? {
        // 1. Ưu tiên đọc /proc/net/dev (wlan0) — world-readable 100% trên Android 8.1
        //    (TrafficStats.getUidTxBytes(otherUid) trả về 0 trên Android 8.1 với targetSdk 33!).
        val devFile = File("/proc/net/dev")
        if (devFile.canRead()) {
            try {
                var rx = -1L
                var tx = -1L
                devFile.forEachLine { rawLine ->
                    val trimmed = rawLine.trim()
                    if (trimmed.startsWith("wlan0:")) {
                        val vals = trimmed.substringAfter(":").trim().split(Regex("\\s+"))
                        if (vals.size >= 9) {
                            rx = vals[0].toLongOrNull() ?: -1L
                            tx = vals[8].toLongOrNull() ?: -1L
                        }
                    }
                }
                if (rx >= 0L && tx >= 0L) {
                    return Pair(rx, tx)
                }
            } catch (_: Throwable) {
            }
        }
        // 2. Fallback: TrafficStats toàn hệ thống (không bị giới hạn theo UID)
        val totRx = try { TrafficStats.getTotalRxBytes() } catch (_: Throwable) { -1L }
        val totTx = try { TrafficStats.getTotalTxBytes() } catch (_: Throwable) { -1L }
        if (totRx > 0L || totTx > 0L) {
            return Pair(totRx.coerceAtLeast(0L), totTx.coerceAtLeast(0L))
        }
        return null
    }

    private fun startWorkerIfNeeded() {
        if (workerRunning.getAndSet(true)) return
        acquireCpuWakeLock()
        val t = Thread({ runOrchestratorLoop() }, "MinaKwsOrchestrator")
        orchestratorThread = t
        t.start()
    }

    private fun stopWorker() {
        workerRunning.set(false)
        orchestratorThread?.interrupt()
        try {
            orchestratorThread?.join(1500)
        } catch (_: Throwable) {
        }
        orchestratorThread = null
        releaseCpuWakeLock()
    }

    // ---------- Tự mở Lily khi bật máy + Nút nổi % Pin / Tắt nguồn / Kho nhạc ----------

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt().coerceAtLeast(1)

    @Suppress("DEPRECATION")
    private fun overlayWindowType(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    } else {
        WindowManager.LayoutParams.TYPE_PHONE
    }

    private fun canDrawOverlays(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)

    private fun readBatteryPair(): Pair<Int, Boolean> {
        return try {
            val bm = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val raw = bm?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = (bm?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100).coerceAtLeast(1)
            val lvl = if (raw >= 0) (raw * 100) / scale else -1
            val st = bm?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val chg = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
            Pair(lvl, chg)
        } catch (_: Throwable) {
            Pair(-1, false)
        }
    }

    private fun launchLilyChatScreen() {
        try {
            applyRotationLockPolicy()
            val launch = packageManager.getLaunchIntentForPackage(LILY_PKG)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                startActivity(launch)
                Log.i(TAG, "Auto-launched Lily chat UI ($LILY_PKG)")
            }
        } catch (e: Throwable) {
            Log.w(TAG, "launchLilyChatScreen failed: ${e.message}")
        }
    }

    private fun applyFloatingPillPolicy() {
        val show = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_SHOW_FLOATING_PILL, true)
        mainHandler.post {
            if (show && blackoutOverlayView == null) {
                showFloatingPill()
            } else {
                removeFloatingPill()
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showFloatingPill() {
        if (!canDrawOverlays()) return
        if (floatingPillView != null) {
            updateFloatingPillText()
            return
        }
        try {
            val pill = TextView(applicationContext).apply {
                textSize = 9.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor("#00F5A0"))
                gravity = Gravity.CENTER
                setPadding(dp(7), dp(3), dp(7), dp(3))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(12).toFloat()
                    setColor(Color.parseColor("#BB0F172A"))
                    setStroke(dp(1), Color.parseColor("#8800F5A0"))
                }
            }
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.END
                x = dp(4)
                y = dp(4)
                title = "LilyPowerMusicPill"
            }

            var startX = 0
            var startY = 0
            var downRawX = 0f
            var downRawY = 0f
            var dragged = false
            pill.setOnTouchListener { _, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = lp.x
                        startY = lp.y
                        downRawX = ev.rawX
                        downRawY = ev.rawY
                        dragged = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (ev.rawX - downRawX).toInt()
                        val dy = (ev.rawY - downRawY).toInt()
                        if (abs(dx) > 6 || abs(dy) > 6) {
                            dragged = true
                            lp.x = (startX - dx).coerceAtLeast(0)
                            lp.y = (startY - dy).coerceAtLeast(0)
                            try { windowManager.updateViewLayout(pill, lp) } catch (_: Throwable) {}
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!dragged) {
                            toggleQuickPanel()
                        }
                        true
                    }
                    else -> false
                }
            }

            windowManager.addView(pill, lp)
            floatingPillView = pill
            updateFloatingPillText()
        } catch (t: Throwable) {
            Log.w(TAG, "showFloatingPill failed: ${t.message}")
        }
    }

    private fun updateFloatingPillText() {
        val pill = floatingPillView ?: return
        val (lvl, chg) = readBatteryPair()
        val playing = musicLibrary?.isPlaying == true
        val prefix = when {
            playing -> "♫"
            chg -> "⚡"
            else -> "⏻"
        }
        val label = if (lvl >= 0) "$prefix $lvl%" else "$prefix Nguồn"
        val accent = when {
            playing -> Color.parseColor("#38BDF8")
            chg || lvl >= 50 -> Color.parseColor("#00F5A0")
            lvl in 21..49 -> Color.parseColor("#FACC15")
            lvl in 0..20 -> Color.parseColor("#EF4444")
            else -> Color.WHITE
        }
        pill.text = label
        pill.setTextColor(accent)
        (pill.background as? GradientDrawable)?.setStroke(dp(1), accent)
    }

    private fun removeFloatingPill() {
        val v = floatingPillView ?: return
        floatingPillView = null
        try { windowManager.removeViewImmediate(v) } catch (_: Throwable) {}
    }

    private fun toggleQuickPanel() {
        if (quickPanelView != null) {
            hideQuickPanel()
        } else {
            showQuickPanel()
        }
    }

    private fun hideQuickPanel() {
        val v = quickPanelView ?: return
        quickPanelView = null
        try { windowManager.removeViewImmediate(v) } catch (_: Throwable) {}
    }

    private fun showQuickPanel() {
        if (!canDrawOverlays()) return
        hideQuickPanel()
        val (lvl, chg) = readBatteryPair()
        val lib = musicLibrary
        val playing = lib?.isPlaying == true
        val nowTitle = lib?.currentTitle ?: ""

        fun makeBg(fillHex: String, strokeHex: String = "#334155"): GradientDrawable =
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(8).toFloat()
                setColor(Color.parseColor(fillHex))
                setStroke(dp(1), Color.parseColor(strokeHex))
            }

        fun makeBtn(textStr: String, fillHex: String, onClick: () -> Unit): Button =
            Button(applicationContext).apply {
                text = textStr
                textSize = 9.5f
                typeface = Typeface.DEFAULT_BOLD
                isAllCaps = false
                setTextColor(Color.WHITE)
                setPadding(dp(4), dp(2), dp(4), dp(2))
                minHeight = 0
                minimumHeight = 0
                background = makeBg(fillHex, fillHex)
                setOnClickListener { onClick() }
            }

        val card = LinearLayout(applicationContext).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(7), dp(8), dp(7))
            background = makeBg("#F20F172A", "#38BDF8")
        }

        // Header: Pin + Đóng
        val header = LinearLayout(applicationContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val tvTitle = TextView(applicationContext).apply {
            text = if (lvl >= 0) {
                "🐰 Thỏ Khờ của chị Mina • Pin: $lvl% (${if (chg) "Đang sạc" else "Đang dùng"})"
            } else {
                "🐰 Thỏ Khờ của chị Mina • Nguồn & Kho Nhạc"
            }
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        }
        header.addView(tvTitle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val btnClose = makeBtn("✕", "#334155") { hideQuickPanel() }
        header.addView(btnClose, LinearLayout.LayoutParams(dp(26), dp(24)))
        card.addView(header)

        // Hàng 1: Nguồn (Tiết kiệm pin / Tắt màn / Tắt nguồn)
        val rowPower = LinearLayout(applicationContext).apply { orientation = LinearLayout.HORIZONTAL }
        rowPower.addView(
            makeBtn("Tiết kiệm pin", "#0D9488") {
                hideQuickPanel()
                enterBlackoutOverlay(deepPowerSave = true)
            },
            LinearLayout.LayoutParams(0, dp(30), 1f).apply { rightMargin = dp(4) }
        )
        rowPower.addView(
            makeBtn("Tắt màn hình", "#0284C7") {
                hideQuickPanel()
                enterBlackoutOverlay(deepPowerSave = false)
            },
            LinearLayout.LayoutParams(0, dp(30), 1f).apply { rightMargin = dp(4) }
        )
        rowPower.addView(
            makeBtn("⏻ Tắt nguồn", "#DC2626") {
                hideQuickPanel()
                performPowerOffFromService()
            },
            LinearLayout.LayoutParams(0, dp(30), 1f)
        )
        card.addView(
            rowPower,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            }
        )

        // Hàng 1b (v1.4.0): Chỉnh độ sáng màn hình nhanh (15% / 45% / 85%) + Hẹn giờ tự tắt khi dùng pin
        val prefsPanel = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val curBri = prefsPanel.getInt(KEY_BRIGHTNESS_PERCENT, DEFAULT_BRIGHTNESS_PERCENT)
        val curAutoMin = prefsPanel.getInt(KEY_AUTO_SHUTDOWN_MINUTES, DEFAULT_AUTO_SHUTDOWN_MINUTES)
        val rowBright = LinearLayout(applicationContext).apply { orientation = LinearLayout.HORIZONTAL }
        val brightLevels = listOf(
            Pair("🌙 15%", 15),
            Pair("🌤 45%", 45),
            Pair("☀ 85%", 85)
        )
        for ((label, pct) in brightLevels) {
            val active = kotlin.math.abs(curBri - pct) <= 10
            rowBright.addView(
                makeBtn(label, if (active) "#0284C7" else "#334155") {
                    markUserActivity("Quick brightness $pct%")
                    applyScreenBrightnessPercent(pct, persist = true)
                    hideQuickPanel()
                    Toast.makeText(applicationContext, "Độ sáng màn hình: $pct%", Toast.LENGTH_SHORT).show()
                },
                LinearLayout.LayoutParams(0, dp(24), 1f).apply { rightMargin = dp(3) }
            )
        }
        val autoLabel = if (curAutoMin > 0) "⏱ ${curAutoMin}p" else "⏱ Tắt"
        rowBright.addView(
            makeBtn(autoLabel, if (curAutoMin > 0) "#0F766E" else "#475569") {
                val cycle = listOf(10, 15, 30, 5, 0)
                val nextIdx = (cycle.indexOf(curAutoMin) + 1) % cycle.size
                val nextMin = cycle[nextIdx]
                prefsPanel.edit().putInt(KEY_AUTO_SHUTDOWN_MINUTES, nextMin).apply()
                markUserActivity("Cycle auto shutdown -> $nextMin min")
                hideQuickPanel()
                val desc = if (nextMin > 0) "Tự tắt máy sau $nextMin phút không dùng (khi dùng pin)" else "Đã tắt hẹn giờ tự tắt máy"
                Toast.makeText(applicationContext, desc, Toast.LENGTH_SHORT).show()
                broadcastUiUpdate()
            },
            LinearLayout.LayoutParams(0, dp(24), 1f)
        )
        card.addView(
            rowBright,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
            }
        )

        // Thanh điều khiển nhạc nếu đang phát
        if (playing) {
            val tvNow = TextView(applicationContext).apply {
                text = "♫ $nowTitle"
                textSize = 9.5f
                maxLines = 1
                setTextColor(Color.parseColor("#00F5A0"))
            }
            card.addView(
                tvNow,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(6)
                }
            )
            val rowPlay = LinearLayout(applicationContext).apply { orientation = LinearLayout.HORIZONTAL }
            rowPlay.addView(
                makeBtn("⏮ Trước", "#334155") { lib?.previous(0L); hideQuickPanel() },
                LinearLayout.LayoutParams(0, dp(26), 1f).apply { rightMargin = dp(4) }
            )
            rowPlay.addView(
                makeBtn("⏭ Tiếp", "#334155") { lib?.next(0L); hideQuickPanel() },
                LinearLayout.LayoutParams(0, dp(26), 1f).apply { rightMargin = dp(4) }
            )
            rowPlay.addView(
                makeBtn("⏹ Tắt nhạc", "#B91C1C") { lib?.stop(); hideQuickPanel() },
                LinearLayout.LayoutParams(0, dp(26), 1f)
            )
            card.addView(
                rowPlay,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(3)
                }
            )
        }

        // Hàng 2: Kho Nhạc nền nhanh (16 thể loại — giữ nguyên khuôn mặt Lily) + 18 Gia sư
        val rowMusic = LinearLayout(applicationContext).apply { orientation = LinearLayout.HORIZONTAL }
        val quickItems: List<Triple<String, String, () -> Unit>> = listOf(
            Triple("Bolero", "#D97706") {
                hideQuickPanel()
                lib?.playCategoryAsync("bolero")
                Unit
            },
            Triple("Nhạc trẻ", "#0891B2") {
                hideQuickPanel()
                lib?.playCategoryAsync("nhac_tre")
                Unit
            },
            Triple("Remix", "#DB2777") {
                hideQuickPanel()
                lib?.playCategoryAsync("nhac_remix")
                Unit
            },
            Triple("Nhạc Trịnh", "#7C3AED") {
                hideQuickPanel()
                lib?.playCategoryAsync("nhac_trinh")
                Unit
            },
            Triple("18 Gia sư", "#2563EB") {
                hideQuickPanel()
                try {
                    startActivity(Intent(applicationContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: Throwable) {}
                Unit
            }
        )
        for ((i, itm) in quickItems.withIndex()) {
            rowMusic.addView(
                makeBtn(itm.first, itm.second, itm.third),
                LinearLayout.LayoutParams(0, dp(26), 1f).apply {
                    if (i < quickItems.size - 1) rightMargin = dp(3)
                }
            )
        }
        card.addView(
            rowMusic,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            }
        )

        val rowMusic2 = LinearLayout(applicationContext).apply { orientation = LinearLayout.HORIZONTAL }
        val quickItems2: List<Triple<String, String, () -> Unit>> = listOf(
            Triple("Không lời", "#0284C7") {
                hideQuickPanel()
                lib?.playCategoryAsync("khong_loi")
                Unit
            },
            Triple("Lofi", "#4F46E5") {
                hideQuickPanel()
                lib?.playCategoryAsync("lofi_chill")
                Unit
            },
            Triple("Âu Mỹ", "#0369A1") {
                hideQuickPanel()
                lib?.playCategoryAsync("au_my")
                Unit
            },
            Triple("Thiếu nhi", "#CA8A04") {
                hideQuickPanel()
                lib?.playCategoryAsync("thieu_nhi")
                Unit
            },
            Triple("Radio VN", "#0D9488") {
                hideQuickPanel()
                lib?.playCategoryAsync("radio_vn")
                Unit
            }
        )
        for ((i, itm) in quickItems2.withIndex()) {
            rowMusic2.addView(
                makeBtn(itm.first, itm.second, itm.third),
                LinearLayout.LayoutParams(0, dp(26), 1f).apply {
                    if (i < quickItems2.size - 1) rightMargin = dp(3)
                }
            )
        }
        card.addView(
            rowMusic2,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
            }
        )

        val backdrop = FrameLayout(applicationContext).apply {
            setBackgroundColor(Color.parseColor("#88000000"))
            setOnClickListener { hideQuickPanel() }
            addView(
                card,
                FrameLayout.LayoutParams(dp(292), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
            )
        }

        try {
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                title = "LilyQuickPowerPanel"
            }
            windowManager.addView(backdrop, lp)
            quickPanelView = backdrop
        } catch (t: Throwable) {
            Log.w(TAG, "showQuickPanel failed: ${t.message}")
        }
    }

    private fun applyScreenBrightnessPercent(percent: Int, persist: Boolean = true) {
        val clamped = percent.coerceIn(5, 100)
        currentBrightnessPercent = clamped
        if (persist) {
            getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putInt(KEY_BRIGHTNESS_PERCENT, clamped)
                .apply()
        }
        try {
            val canWrite = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.System.canWrite(applicationContext)
            if (canWrite) {
                val cr = contentResolver
                Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                val rawVal = ((clamped * 255) / 100).coerceIn(10, 255)
                Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, rawVal)
                Log.i(TAG, "Applied system screen brightness -> $clamped% (raw=$rawVal/255)")
            } else {
                Log.w(TAG, "Cannot write system brightness (WRITE_SETTINGS not granted yet)")
            }
        } catch (t: Throwable) {
            Log.w(TAG, "applyScreenBrightnessPercent warning: ${t.message}")
        }
        broadcastUiUpdate()
    }

    /**
     * Bộ quản lý tiết kiệm pin 3 tầng (v1.4.0):
     * - Tầng 1 (20 giây trên Gương mặt ngủ): LilyHomeActivity tự hạ độ sáng 4% + nhả servo cổ + giãn vẽ 10s + nhả Wi-Fi HighPerf.
     * - Tầng 2 (2 phút không dùng khi chạy pin, không phát nhạc): Tự phủ lớp màn đen tắt đèn nền LCD (0%), vẫn nghe "Hi Thỏ Khờ".
     * - Tầng 3 (10 phút không dùng khi chạy pin — hoặc pin yếu <= 8% khi không sạc): Đếm ngược 15 giây rồi tự động TẮT NGUỒN HẲN!
     */
    private fun evaluateIdlePowerSaving() {
        val (lvl, charging) = readBatteryPair()
        val prevChg = lastKnownCharging
        lastKnownCharging = charging
        if (prevChg == true && !charging) {
            // Vừa rút cáp sạc -> bắt đầu đếm mới từ đầu
            markUserActivity("Unplugged charger")
        }

        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val autoShutdownMin = prefs.getInt(KEY_AUTO_SHUTDOWN_MINUTES, DEFAULT_AUTO_SHUTDOWN_MINUTES)
        val onlyOnBattery = prefs.getBoolean(KEY_AUTO_SHUTDOWN_ONLY_BATTERY, true)
        val autoScreenOffSec = prefs.getInt(KEY_AUTO_SCREEN_OFF_SEC, DEFAULT_AUTO_SCREEN_OFF_SEC)
        val lowBatPct = prefs.getInt(KEY_LOW_BATTERY_SHUTDOWN_PCT, DEFAULT_LOW_BATTERY_SHUTDOWN_PCT)

        val isBusy = (currentState == STATE_YIELDED) ||
            (musicLibrary?.isPlaying == true) ||
            MainActivity.isInForeground

        if (isBusy) {
            markUserActivity("Active chat/music/UI")
            if (isAutoShutdownCountdownVisible) cancelAutoShutdownCountdown()
            return
        }

        if (charging && onlyOnBattery && isAutoShutdownCountdownVisible) {
            cancelAutoShutdownCountdown()
        }

        val now = System.currentTimeMillis()
        val idleSec = ((now - lastUserActivityMs) / 1000L).coerceAtLeast(0L)
        lastIdleSeconds = idleSec

        // Bảo vệ khẩn cấp chống kiệt chai pin khi pin <= 8% và không cắm sạc
        if (!charging && lvl in 1..lowBatPct && !isAutoShutdownCountdownVisible) {
            Log.w(TAG, "Low battery protection triggered (level=$lvl%, threshold=$lowBatPct%) -> starting 15s auto-shutdown")
            startAutoShutdownCountdown("Pin yếu $lvl% (bảo vệ pin)", countdownSec = 15)
            return
        }

        // Tầng 3: Tự tắt máy sau X phút không dùng (mặc định 10 phút, CHỈ khi dùng pin không cắm sạc)
        if (autoShutdownMin > 0 && (!onlyOnBattery || !charging) && idleSec >= autoShutdownMin * 60L) {
            if (!isAutoShutdownCountdownVisible) {
                Log.i(TAG, "Idle ${idleSec}s >= ${autoShutdownMin}m on battery (lvl=$lvl%) -> starting 15s auto-shutdown countdown")
                startAutoShutdownCountdown("Không dùng trong $autoShutdownMin phút", countdownSec = 15)
            }
            return
        }

        // Tầng 2: Tự tắt đèn nền màn hình (0%) sau 2 phút rảnh khi dùng pin, vẫn giữ nghe "Hi Thỏ Khờ"
        if (!charging &&
            autoScreenOffSec > 0 &&
            idleSec >= autoScreenOffSec &&
            blackoutOverlayView == null &&
            !isAutoShutdownCountdownVisible &&
            LilyHomeActivity.isSleepFaceActive
        ) {
            Log.i(TAG, "Idle ${idleSec}s >= ${autoScreenOffSec}s on battery -> Auto Screen Blackout (0% backlight, KWS active)")
            enterBlackoutOverlay(deepPowerSave = false, autoIdleScreenOff = true)
        }
    }

    private fun startAutoShutdownCountdown(reason: String, countdownSec: Int = 15) {
        if (isAutoShutdownCountdownVisible) return
        hideQuickPanel()
        if (blackoutOverlayView != null) {
            exitBlackoutOverlay(keepUserActivity = false)
        }
        if (!canDrawOverlays()) {
            executeFinalAutoShutdown(reason)
            return
        }

        isAutoShutdownCountdownVisible = true
        try {
            val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 65)
            tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 180)
            mainHandler.postDelayed({ try { tg.release() } catch (_: Throwable) {} }, 280L)
        } catch (_: Throwable) {
        }

        var remaining = countdownSec.coerceIn(3, 60)
        val tvMsg = TextView(applicationContext).apply {
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val tvSub = TextView(applicationContext).apply {
            text = "👆 Chạm màn hình bất kỳ đâu để HỦY"
            textSize = 10f
            setTextColor(Color.parseColor("#FDE047"))
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(4), dp(8), dp(8))
        }
        val card = LinearLayout(applicationContext).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(Color.parseColor("#F5111827"))
                setStroke(dp(2), Color.parseColor("#EF4444"))
            }
            addView(tvMsg)
            addView(tvSub)
        }
        val cover = FrameLayout(applicationContext).apply {
            setBackgroundColor(Color.parseColor("#CC000000"))
            isClickable = true
            isFocusable = true
            addView(card, FrameLayout.LayoutParams(dp(280), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            setOnClickListener {
                cancelAutoShutdownCountdown()
                markUserActivity("User tapped to cancel auto-shutdown")
                Toast.makeText(applicationContext, "Đã hủy tự tắt nguồn — Thỏ Khờ tiếp tục chờ chị Mina!", Toast.LENGTH_SHORT).show()
            }
        }

        try {
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_FULLSCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                screenBrightness = 0.35f
                title = "MinaAutoShutdownCountdown"
            }
            windowManager.addView(cover, lp)
            shutdownOverlayView = cover
        } catch (t: Throwable) {
            Log.w(TAG, "showAutoShutdownCountdown failed: ${t.message}")
            isAutoShutdownCountdownVisible = false
            executeFinalAutoShutdown(reason)
            return
        }

        val ticker = object : Runnable {
            override fun run() {
                if (!isAutoShutdownCountdownVisible) return
                if (remaining <= 0) {
                    executeFinalAutoShutdown(reason)
                    return
                }
                tvMsg.text = "⏻ Thỏ Khờ tự tắt máy sau ${remaining} giây\n($reason)"
                remaining--
                mainHandler.postDelayed(this, 1_000L)
            }
        }
        shutdownCountdownRunnable = ticker
        mainHandler.post(ticker)
    }

    private fun cancelAutoShutdownCountdown() {
        isAutoShutdownCountdownVisible = false
        shutdownCountdownRunnable?.let { mainHandler.removeCallbacks(it) }
        shutdownCountdownRunnable = null
        val v = shutdownOverlayView
        shutdownOverlayView = null
        if (v != null) {
            try { windowManager.removeViewImmediate(v) } catch (_: Throwable) {}
        }
    }

    @SuppressLint("MissingPermission")
    private fun executeFinalAutoShutdown(reason: String) {
        Log.w(TAG, "Executing automatic system power off ($reason)")
        cancelAutoShutdownCountdown()
        hideQuickPanel()
        removeFloatingPill()
        musicLibrary?.stop()
        stopWorker()
        releaseCpuWakeLock()
        try {
            if (!VisbotMotorController.isInitialized) VisbotMotorController.init(applicationContext)
            VisbotMotorController.releaseServos()
        } catch (_: Throwable) {
        }
        try {
            val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            am.killBackgroundProcesses(LILY_PKG)
        } catch (_: Throwable) {
        }

        if (MinaPowerAccessibilityService.isConnected()) {
            MinaPowerAccessibilityService.performAutoSystemPowerOff { clicked ->
                if (!clicked) {
                    Log.w(TAG, "Auto power-off dialog click unsuccessful -> falling back to Deep Power Save")
                    mainHandler.post { enterBlackoutOverlay(deepPowerSave = true) }
                }
            }
        } else {
            Log.w(TAG, "AccessibilityService not connected -> falling back to Deep Power Save")
            enterBlackoutOverlay(deepPowerSave = true)
        }
    }

    private fun enterBlackoutOverlay(deepPowerSave: Boolean, autoIdleScreenOff: Boolean = false) {
        hideQuickPanel()
        removeFloatingPill()
        isAutoIdleBlackout = autoIdleScreenOff
        if (deepPowerSave) {
            isDeepPowerSaveActive = true
            musicLibrary?.stop()
            stopWorker()
            releaseCpuWakeLock()
            if (!VisbotMotorController.isInitialized) VisbotMotorController.init(applicationContext)
            VisbotMotorController.releaseServos()
            Log.i(TAG, "Entered Deep Power Save mode (WakeLock released + /servo/release)")
        } else {
            Log.i(TAG, "Entered Screen Blackout mode (autoIdle=$autoIdleScreenOff, keeping KWS/music)")
        }

        if (!canDrawOverlays() || blackoutOverlayView != null) return
        try {
            val hint = TextView(applicationContext).apply {
                text = when {
                    deepPowerSave -> "💤 Thỏ Khờ đang ngủ tiết kiệm pin\nChạm màn hình để đánh thức Thỏ Khờ nhé chị Mina!"
                    autoIdleScreenOff -> "🌙 Đã tự tắt đèn nền tiết kiệm pin\nGọi \"Hi Thỏ Khờ\" hoặc chạm màn hình để sáng lại"
                    else -> "🌙 Thỏ Khờ đang phát nhạc tắt màn hình\nChị Mina chạm bất kỳ đâu để sáng lại nhé"
                }
                textSize = 11f
                setTextColor(Color.parseColor("#CCFFFFFF"))
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(12), dp(12), dp(12))
            }
            val cover = FrameLayout(applicationContext).apply {
                setBackgroundColor(Color.BLACK)
                isClickable = true
                isFocusable = true
                addView(
                    hint,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        Gravity.CENTER
                    )
                )
                setOnClickListener { exitBlackoutOverlay(keepUserActivity = true) }
            }
            hint.postDelayed({ hint.animate().alpha(0f).setDuration(600).start() }, 1800L)

            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_FULLSCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.OPAQUE
            ).apply {
                screenBrightness = 0.0f
                title = "LilyBlackoutOverlay"
            }
            windowManager.addView(cover, lp)
            blackoutOverlayView = cover
            isBlackoutVisible = true
        } catch (t: Throwable) {
            Log.w(TAG, "enterBlackoutOverlay failed: ${t.message}")
        }
    }

    private fun exitBlackoutOverlay(keepUserActivity: Boolean = true) {
        isBlackoutVisible = false
        isAutoIdleBlackout = false
        if (keepUserActivity) {
            markUserActivity("Exit blackout overlay")
        }
        val v = blackoutOverlayView
        blackoutOverlayView = null
        if (v != null) {
            try { windowManager.removeViewImmediate(v) } catch (_: Throwable) {}
        }
        if (isDeepPowerSaveActive) {
            isDeepPowerSaveActive = false
            val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (prefs.getBoolean(KEY_ENABLED, false)) {
                startWorkerIfNeeded()
            }
            Log.i(TAG, "Exited Deep Power Save mode")
        }
        applyFloatingPillPolicy()
    }

    private fun performPowerOffFromService() {
        hideQuickPanel()
        cancelAutoShutdownCountdown()
        exitBlackoutOverlay()
        musicLibrary?.stop()
        stopWorker()
        releaseCpuWakeLock()
        if (!VisbotMotorController.isInitialized) VisbotMotorController.init(applicationContext)
        VisbotMotorController.releaseServos()

        if (MinaPowerAccessibilityService.isConnected()) {
            val opened = MinaPowerAccessibilityService.openSystemPowerDialog()
            if (opened) {
                Log.i(TAG, "Opened Android GlobalActions Power Off dialog via AccessibilityService")
                return
            }
        }

        Toast.makeText(
            applicationContext,
            "Hãy bật mục 'Lily/Mina - Nút Tắt nguồn' trong Trợ năng để tắt nguồn 1 chạm",
            Toast.LENGTH_LONG
        ).show()
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Throwable) {
        }
    }

    private fun ensureModelsExtracted(): File {
        val modelDir = File(filesDir, "mina_kws")
        if (!modelDir.exists()) modelDir.mkdirs()

        val binaryAssets = listOf(
            "encoder.int8.onnx",
            "decoder.onnx",
            "joiner.int8.onnx",
            "tokens.txt"
        )
        for (name in binaryAssets) {
            val dst = File(modelDir, name)
            if (!dst.exists() || dst.length() == 0L) {
                assets.open("models/kws/$name").use { input ->
                    FileOutputStream(dst).use { out ->
                        input.copyTo(out)
                        out.flush()
                    }
                }
            }
        }

        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedVer = prefs.getInt(KEY_KW_SCHEMA_VER, 0)
        val kwFile = File(modelDir, "keywords.txt")
        if (!kwFile.exists() || kwFile.length() == 0L || savedVer < CURRENT_KW_SCHEMA_VERSION) {
            val totalLines = rebuildKeywordsFile(applicationContext)
            prefs.edit()
                .putInt(KEY_KW_SCHEMA_VER, CURRENT_KW_SCHEMA_VERSION)
                .putInt(KEY_MIC_ROUTE, 2)
                .putInt(KEY_SW_GAIN_X10, 20)
                .putFloat(KEY_SCORE, 2.5f)
                .putFloat(KEY_THRESHOLD, 0.075f)
                .apply()
            Log.i(TAG, "Upgraded keywords/audio schema to v$CURRENT_KW_SCHEMA_VERSION ($totalLines lines, right_ADC3 + 200Hz Butterworth HPF + 2.5x gain)")
        }
        return modelDir
    }

    private fun createSpotterFromPrefs(modelDir: File): Long {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val score = prefs.getFloat(KEY_SCORE, 2.6f)
        val threshold = prefs.getFloat(KEY_THRESHOLD, 0.065f)
        return MinaKwsNative.nativeCreate(
            File(modelDir, "encoder.int8.onnx").absolutePath,
            File(modelDir, "decoder.onnx").absolutePath,
            File(modelDir, "joiner.int8.onnx").absolutePath,
            File(modelDir, "tokens.txt").absolutePath,
            File(modelDir, "keywords.txt").absolutePath,
            score,
            threshold
        )
    }

    private fun hasExternalRecorder(mySessionId: Int): Boolean {
        return try {
            val cfgs = audioManager.activeRecordingConfigurations
            cfgs.any { cfg -> cfg.clientAudioSessionId != mySessionId }
        } catch (_: Throwable) {
            false
        }
    }

    private fun applyHardwareAudioParams() {
        try {
            val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val halParam = prefs.getString(KEY_HAL_AUDIO_PARAM, "") ?: ""
            if (halParam.isNotBlank()) {
                audioManager.setParameters(halParam)
                Log.i(TAG, "Applied HAL audio param: $halParam")
            }
        } catch (t: Throwable) {
            Log.w(TAG, "applyHardwareAudioParams warning: ${t.message}")
        }
    }

    @SuppressLint("MissingPermission")
    private fun openMic(): Triple<AudioRecord?, AcousticEchoCanceler?, NoiseSuppressor?> {
        applyHardwareAudioParams()
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val route = prefs.getInt(KEY_MIC_ROUTE, 2)
        val sampleRate = 16000
        val useStereo = (route == 1 || route == 2)
        val chMask = if (useStereo) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
        val preferredSource = when (route) {
            5 -> MediaRecorder.AudioSource.CAMCORDER
            6 -> MediaRecorder.AudioSource.VOICE_RECOGNITION
            7 -> MediaRecorder.AudioSource.VOICE_COMMUNICATION
            else -> MediaRecorder.AudioSource.MIC
        }
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            chMask,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) return Triple(null, null, null)
        // Bộ đệm 64KB+ đảm bảo AudioFlinger trên MT8167S không bao giờ tràn bộ đệm
        val bufSize = (minBuf * 8).coerceAtLeast(if (useStereo) 131072 else 65536)

        return try {
            val rec = try {
                AudioRecord(
                    preferredSource,
                    sampleRate,
                    chMask,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufSize
                )
            } catch (_: Throwable) {
                AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufSize
                )
            }

            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                return Triple(null, null, null)
            }
            // Không gắn AcousticEchoCanceler khi đang ở màn hình ngủ im lặng vì AEC trên MT8167S có thể làm méo/suy hao giọng người từ xa!
            val aec: AcousticEchoCanceler? = null
            var ns: NoiseSuppressor? = null
            try {
                if (NoiseSuppressor.isAvailable()) {
                    ns = NoiseSuppressor.create(rec.audioSessionId)?.apply { enabled = true }
                }
            } catch (_: Throwable) {
            }
            rec.startRecording()
            if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                try { aec?.release() } catch (_: Throwable) {}
                try { ns?.release() } catch (_: Throwable) {}
                rec.release()
                return Triple(null, null, null)
            }
            Log.i(TAG, "Opened MIC (route=$route, stereo=$useStereo, session=${rec.audioSessionId}, buf=$bufSize)")
            Triple(rec, aec, ns)
        } catch (e: Throwable) {
            Log.e(TAG, "openMic failed: ${e.message}")
            Triple(null, null, null)
        }
    }

    private fun closeMic(rec: AudioRecord?, aec: AcousticEchoCanceler?, ns: NoiseSuppressor?) {
        try { aec?.release() } catch (_: Throwable) {}
        try { ns?.release() } catch (_: Throwable) {}
        if (rec != null) {
            try {
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    rec.stop()
                }
            } catch (_: Throwable) {
            }
            try {
                rec.release()
            } catch (_: Throwable) {
            }
        }
    }

    /**
     * Kiến trúc Tách Kép 2 Luồng (Zero Buffer-Overflow):
     * - Luồng 1 (MicReaderThread - URGENT_AUDIO): Chỉ đọc AudioRecord.read() liên tục mỗi 60ms và đẩy vào hàng đợi vòng,
     *   tuyệt đối không chờ ONNX nên không bao giờ bị mất âm tiết ("RecordThread: buffer overflow").
     * - Luồng 2 (Orchestrator / KWS Decode): Lấy lô mẫu từ hàng đợi, chạy Sherpa-ONNX và quản lý chuyển giao Mic với Lily VIP.
     */
    private fun runOrchestratorLoop() {
        if (!MinaKwsNative.isLoaded) {
            updateState(STATE_ERROR, "Lỗi nạp thư viện Sherpa-ONNX: ${MinaKwsNative.loadError}")
            workerRunning.set(false)
            return
        }

        val modelDir = try {
            ensureModelsExtracted()
        } catch (e: Throwable) {
            updateState(STATE_ERROR, "Lỗi giải nén model KWS: ${e.message}")
            workerRunning.set(false)
            return
        }

        var kwsHandle = createSpotterFromPrefs(modelDir)
        if (kwsHandle == 0L) {
            updateState(STATE_ERROR, "Không khởi tạo được Sherpa-ONNX KeywordSpotter")
            workerRunning.set(false)
            return
        }

        // Hàng đợi mẫu PCM giữa MicReaderThread và KwsDecodeThread (tối đa 9600 mẫu = 600ms, đủ chứa 300ms pre-roll + frame mới)
        val queueLock = Object()
        activeQueueLock = queueLock
        val maxQueueSamples = 9600
        val sampleQueue = ShortArray(maxQueueSamples)
        var queueLen = 0
        val micThreadActive = AtomicBoolean(false)
        val micSilencedBySystem = AtomicBoolean(false)
        val resetKwsOnIdle = AtomicBoolean(false)
        var micReaderThread: Thread? = null

        var audioRecord: AudioRecord? = null
        var aec: AcousticEchoCanceler? = null
        var ns: NoiseSuppressor? = null

        fun stopActiveCapture() {
            micThreadActive.set(false)
            synchronized(queueLock) {
                queueLen = 0
                queueLock.notifyAll()
            }
            closeMic(audioRecord, aec, ns)
            try {
                micReaderThread?.join(400)
            } catch (_: Throwable) {
            }
            micReaderThread = null
            audioRecord = null
            aec = null
            ns = null
            lastPeakLevel = 0
            isAudioGateOpen = false
        }

        fun startActiveCapture(): Boolean {
            val opened = openMic()
            val rec = opened.first ?: return false
            audioRecord = rec
            aec = opened.second
            ns = opened.third
            micSilencedBySystem.set(false)
            synchronized(queueLock) {
                queueLen = 0
            }
            micThreadActive.set(true)

            val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val route = prefs.getInt(KEY_MIC_ROUTE, 2)
            val gainX10 = prefs.getInt(KEY_SW_GAIN_X10, 10).coerceIn(5, 120)
            val isStereo = (rec.channelCount == 2)

            val reader = Thread({
                Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
                val readBuf = ShortArray(if (isStereo) 1920 else 960) // 60ms @ 16kHz
                val monoFrame = ShortArray(960)
                var silentFrames = 0
                var exactZeroFrames = 0
                val hpf200 = BiquadHpf200()
                // Cổng ngủ thích ứng theo nền ồn phòng (Adaptive Noise-Floor Gate) + Bộ đệm 480ms pre-roll
                // Giúp phòng yên tĩnh hạ CPU giải mã ONNX xuống ~1-2% mà vẫn giữ trọn âm tiết đầu ("Hi" / "Thỏ").
                var noiseFloor = 0f
                var framesSeen = 0
                var gateOpenFrames = 0
                var gateOpen = true
                isAudioGateOpen = true
                val preRollSlots = 8 // 8 * 60ms = 480ms giữ trọn âm tiết đầu ("Hi" / "Thỏ") kể cả khi nói từ xa
                val preRollBuf = Array(preRollSlots) { ShortArray(960) }
                val preRollLens = IntArray(preRollSlots)
                var preRollWriteIdx = 0
                var preRollCount = 0

                fun enqueuePcmLocked(src: ShortArray, len: Int) {
                    if (len <= 0) return
                    val copyLen = len.coerceAtMost(maxQueueSamples)
                    val srcOffset = len - copyLen
                    if (queueLen + copyLen > maxQueueSamples) {
                        val drop = (queueLen + copyLen) - maxQueueSamples
                        if (drop < queueLen) {
                            System.arraycopy(sampleQueue, drop, sampleQueue, 0, queueLen - drop)
                            queueLen -= drop
                        } else {
                            queueLen = 0
                        }
                    }
                    System.arraycopy(src, srcOffset, sampleQueue, queueLen, copyLen)
                    queueLen += copyLen
                }

                while (micThreadActive.get() && workerRunning.get()) {
                    val nRead = try {
                        rec.read(readBuf, 0, readBuf.size)
                    } catch (_: Throwable) {
                        -1
                    }
                    if (nRead <= 0) {
                        if (!micThreadActive.get()) break
                        Thread.sleep(20)
                        continue
                    }

                    val monoCount = if (isStereo) (nRead / 2) else nRead
                    if (monoCount <= 0) continue

                    if (isStereo) {
                        val pickRight = (route == 2)
                        for (i in 0 until monoCount) {
                            monoFrame[i] = readBuf[i * 2 + (if (pickRight) 1 else 0)]
                        }
                    } else {
                        System.arraycopy(readBuf, 0, monoFrame, 0, monoCount)
                    }

                    var rawMax = 0
                    for (i in 0 until monoCount step 2) {
                        val v = kotlin.math.abs(monoFrame[i].toInt())
                        if (v > rawMax) rawMax = v
                    }

                    if (rawMax == 0) {
                        exactZeroFrames++
                        if (exactZeroFrames > 25) {
                            micSilencedBySystem.set(true)
                            synchronized(queueLock) { queueLock.notifyAll() }
                            break
                        }
                    } else {
                        exactZeroFrames = 0
                    }

                    // Bộ lọc thông cao Butterworth bậc 2 (fc = 200Hz) diệt tiếng ồn quạt/máy lạnh/ù 50-150Hz, giữ trọn giọng nói 300-7000Hz!
                    var boostedMax = 0
                    var sumAbs = 0L
                    for (i in 0 until monoCount) {
                        val yf = hpf200.process(monoFrame[i].toFloat())
                        val boosted = ((yf * gainX10) / 10f).toInt()
                        val clamped = boosted.coerceIn(-32768, 32767)
                        monoFrame[i] = clamped.toShort()
                        val absV = kotlin.math.abs(clamped)
                        sumAbs += absV
                        if (absV > boostedMax) boostedMax = absV
                    }
                    lastPeakLevel = boostedMax

                    val meanAbs = sumAbs.toFloat() / monoCount.coerceAtLeast(1)
                    framesSeen++
                    if (gateOpen) gateOpenFrames++ else gateOpenFrames = 0
                    // Bỏ qua 8 frame đầu (~480ms) chờ pre-amp MT8167S ổn định mức khuếch đại để không bị đóng băng noiseFloor quá thấp!
                    if (framesSeen <= 8) {
                        noiseFloor = meanAbs.coerceIn(40f, 3500f)
                    } else if (noiseFloor <= 0f || framesSeen <= 25) {
                        noiseFloor = (noiseFloor * 0.75f + meanAbs * 0.25f).coerceIn(40f, 3500f)
                    } else if (!gateOpen) {
                        if (meanAbs <= noiseFloor * 1.35f + 30f) {
                            noiseFloor = (noiseFloor * 0.88f + meanAbs * 0.12f).coerceIn(40f, 3500f)
                        } else {
                            noiseFloor = (noiseFloor * 0.996f + meanAbs * 0.004f).coerceIn(40f, 3500f)
                        }
                    } else if (meanAbs < noiseFloor) {
                        noiseFloor = (noiseFloor * 0.90f + meanAbs * 0.10f).coerceIn(40f, 3500f)
                    } else if (gateOpenFrames > 42 && meanAbs < noiseFloor * 3.5f + 300f) {
                        // Nếu độ ồn phòng (quạt/máy lạnh) tăng ổn định > 2.5s -> thích nghi mượt để cổng đóng nghỉ & reset Sherpa-ONNX sạch!
                        noiseFloor = (noiseFloor * 0.95f + meanAbs * 0.05f).coerceIn(40f, 3500f)
                    }
                    lastNoiseFloor = noiseFloor.toInt()

                    // Ngưỡng mở cổng nhạy giọng người thật từ xa 1–3m mà vẫn đóng sạch khi phòng im lặng/quạt đều
                    val openThresh = (noiseFloor * 1.28f + 50f).coerceAtLeast(95f)
                    val keepThresh = (noiseFloor * 1.12f + 28f).coerceAtLeast(65f)
                    val speechNow = if (gateOpen) {
                        (meanAbs > keepThresh) || (boostedMax > noiseFloor * 4.2f + 650f)
                    } else {
                        (meanAbs > openThresh) || (boostedMax > noiseFloor * 5.0f + 850f)
                    }

                    if (!gateOpen) {
                        if (!speechNow) {
                            System.arraycopy(monoFrame, 0, preRollBuf[preRollWriteIdx], 0, monoCount)
                            preRollLens[preRollWriteIdx] = monoCount
                            preRollWriteIdx = (preRollWriteIdx + 1) % preRollSlots
                            if (preRollCount < preRollSlots) preRollCount++
                            continue
                        }
                        // Có giọng nói vượt nền ồn -> mở cổng & đẩy toàn bộ 480ms pre-roll + frame hiện tại vào ONNX
                        gateOpen = true
                        isAudioGateOpen = true
                        silentFrames = 0
                        synchronized(queueLock) {
                            val startIdx = (preRollWriteIdx - preRollCount + preRollSlots) % preRollSlots
                            for (k in 0 until preRollCount) {
                                val slot = (startIdx + k) % preRollSlots
                                enqueuePcmLocked(preRollBuf[slot], preRollLens[slot])
                            }
                            preRollCount = 0
                            enqueuePcmLocked(monoFrame, monoCount)
                            queueLock.notifyAll()
                        }
                        continue
                    }

                    if (!speechNow) {
                        silentFrames++
                        if (silentFrames > 38) {
                            // Im lặng > 2.3s so với nền phòng -> đóng cổng để CPU ONNX nghỉ về ~1-2%
                            gateOpen = false
                            isAudioGateOpen = false
                            preRollCount = 0
                            resetKwsOnIdle.set(true)
                            continue
                        }
                    } else {
                        silentFrames = 0
                    }

                    synchronized(queueLock) {
                        enqueuePcmLocked(monoFrame, monoCount)
                        queueLock.notifyAll()
                    }
                }
            }, "MinaMicUrgentReader")
            micReaderThread = reader
            reader.start()
            return true
        }

        var yielded = false
        var wasYielded = false
        var yieldEnteredAtMs = 0L
        var yieldGraceUntilMs = 0L
        var seenExternalRecorderDuringYield = false
        var externalSilentSinceMs = 0L
        var zombieMicSinceMs = 0L
        var stalledWsSinceMs = 0L
        var lastWsRecoveryMs = 0L
        var wsPollTick = 0
        var lastWsHasEst443 = true
        var completedLilySessions = 0
        var checkExtCounter = 0

        // Bộ phát hiện kẹt truyền Opus 0 B/s sau lượt TTS đầu tiên của Lily VIP v3.1.2 trên Visbot MT8167S
        var lastTrafficSampleMs = 0L
        var lastTrafficTx = -1L
        var lastTrafficRx = -1L
        var sawRealTtsThisTurn = false
        var ttsActiveSinceMs = 0L
        var turnRxAccum = 0L
        var ttsEndedAtMs = 0L
        var postTtsTxBaseline = -1L
        var zeroTxSinceMs = 0L
        var zeroTxBaseline = -1L
        var zeroTxRevivesWithoutTts = 0
        var lastPostTtsReviveMs = 0L
        var revivesInCurrentSession = 0
        var lastConversationActivityMs = 0L
        var initialSessionChatSig = ""
        var lastObservedChatSig = ""
        var lastSuppressedChatSig = ""
        var lastQuietSleepTriggerMs = 0L

        fun resetPostTtsTracker(resetSession: Boolean) {
            lastTrafficSampleMs = 0L
            lastTrafficTx = -1L
            lastTrafficRx = -1L
            sawRealTtsThisTurn = false
            ttsActiveSinceMs = 0L
            turnRxAccum = 0L
            ttsEndedAtMs = 0L
            postTtsTxBaseline = -1L
            zeroTxSinceMs = 0L
            zeroTxBaseline = -1L
            if (resetSession) {
                zeroTxRevivesWithoutTts = 0
                revivesInCurrentSession = 0
                lastWsHasEst443 = true
                lilyTxRateBps = 0L
                lastConversationActivityMs = System.currentTimeMillis()
                initialSessionChatSig = MinaPowerAccessibilityService.scanActiveLilyChat()?.signature ?: ""
                lastObservedChatSig = initialSessionChatSig
            }
        }

        try {
            while (workerRunning.get()) {
                val now = System.currentTimeMillis()

                // 1. Nạp lại cấu hình độ nhạy / từ khóa / kênh Mic nếu vừa chỉnh
                if (reloadRequested.getAndSet(false)) {
                    stopActiveCapture()
                    applyHardwareAudioParams()
                    MinaKwsNative.nativeDestroy(kwsHandle)
                    kwsHandle = createSpotterFromPrefs(modelDir)
                    if (kwsHandle == 0L) {
                        updateState(STATE_ERROR, "Lỗi cú pháp trong file keywords.txt")
                        break
                    }
                }

                // 2. Yêu cầu gọi Lily thủ công
                if (manualWakeRequested.getAndSet(false)) {
                    stopActiveCapture()
                    yielded = true
                    seenExternalRecorderDuringYield = false
                    externalSilentSinceMs = 0L
                    yieldGraceUntilMs = System.currentTimeMillis() + 12_000L
                    triggerLilyConversation("Gọi nhanh")
                    updateState(STATE_YIELDED, "Đang nhường Mic cho Lily VIP đàm thoại...")
                    continue
                }

                // 2b. Người dùng chạm trực tiếp vào màn hình Lily -> nhả Mic ngay lập tức (< 3ms) trước khi nhấc tay!
                if (touchYieldRequested.getAndSet(false)) {
                    Log.i(TAG, "Outside screen touch -> instant Mic yield for Lily touch-to-talk")
                    stopActiveCapture()
                    yielded = true
                    seenExternalRecorderDuringYield = false
                    externalSilentSinceMs = 0L
                    yieldGraceUntilMs = System.currentTimeMillis() + 9500L
                    updateState(STATE_YIELDED, "Chạm màn hình -> Nhường Mic cho Lily VIP...")
                    continue
                }

                // 3. Tạm nhường Mic từ thông báo hoặc chuyển trợ lý VIP
                if (now < forceYieldUntilMs) {
                    if (audioRecord != null) stopActiveCapture()
                    yielded = true
                    externalSilentSinceMs = 0L
                    zombieMicSinceMs = 0L
                    stalledWsSinceMs = 0L
                    val remSec = ((forceYieldUntilMs - now) / 1000L).coerceAtLeast(1L)
                    updateState(STATE_YIELDED, "Đang tạm nhường Mic (${remSec}s)...")
                    Thread.sleep(450)
                    continue
                }

                // 4. Trạng thái ĐANG NHƯỜNG MIC CHO LILY VIP (Chờ cả lúc Lily đang kết nối / nghe / phát TTS / chuyển VIP,
                //    tự chữa lỗi rò rỉ zombie AudioRecord, tự phát hiện WebSocket chết/tắc nghẽn Wi-Fi,
                //    VÀ tự khôi phục lỗi Lily v3.1.2 ngừng truyền Opus 0 B/s sau mỗi lượt trả lời TTS!)
                if (yielded) {
                    if (!wasYielded) {
                        wasYielded = true
                        yieldEnteredAtMs = now
                        resetPostTtsTracker(resetSession = true)
                    }
                    val lilyRecording = hasExternalRecorder(-1)
                    val lilyUiActive = MinaPowerAccessibilityService.isLilyActiveOrConnecting()
                    val ownMusicPlaying = musicLibrary?.isPlaying == true
                    val lilySpeakingTts = (!ownMusicPlaying && audioManager.isMusicActive) ||
                        audioManager.mode == AudioManager.MODE_IN_COMMUNICATION

                    // Giám sát sức khỏe WebSocket của Lily qua /proc/net/tcp6 mỗi ~1.35s để phát hiện:
                    // (a) Lily kẹt "Đang lắng nghe..." sau SocketTimeoutException/EOF (không còn socket :443 nào)
                    // (b) Mạng Wi-Fi rớt gói nặng khiến tx_queue > 140KB & rto >= 6s (kết nối treo cứng không gửi được giọng nói)
                    if ((lilyRecording || lilyUiActive) && !lilySpeakingTts && !MinaPowerAccessibilityService.isVipSwitchInProgress()) {
                        wsPollTick++
                        if (wsPollTick % 3 == 0) {
                            val ws = readLilyWebSocketHealth()
                            if (ws != null) {
                                lastWsHasEst443 = ws.hasEstablished443
                                lilyTxQueueBytes = ws.maxTxQueueBytes
                                lilyWsRto = ws.maxRto
                                val isDeadNoSocket = !ws.hasEstablished443 && !ws.hasCloseWaitStalled
                                val isWedgedWifi = ws.hasCloseWaitStalled || (ws.maxTxQueueBytes >= 140_000L && ws.maxRto >= 600)
                                lilyWsState = when {
                                    ws.hasCloseWaitStalled -> "CLOSE_WAIT"
                                    isWedgedWifi -> "STALLED_WIFI"
                                    isDeadNoSocket -> "DEAD_NO_SOCKET"
                                    else -> "OK"
                                }
                                if (isDeadNoSocket || isWedgedWifi) {
                                    if (stalledWsSinceMs == 0L) {
                                        stalledWsSinceMs = now
                                    } else if (now - stalledWsSinceMs >= 10_000L && now - lastWsRecoveryMs >= 25_000L) {
                                        lastWsRecoveryMs = now
                                        stalledWsSinceMs = 0L
                                        val qKb = ws.maxTxQueueBytes / 1024L
                                        Log.w(
                                            TAG,
                                            "Detected ended/stuck Lily WebSocket (state=$lilyWsState, txQueue=${qKb}KB, rto=${ws.maxRto}) -> entering Thỏ Khờ Sleep Mode!"
                                        )
                                        if (isWedgedWifi) {
                                            val warnMsg = "⚠️ Wi-Fi rớt gói lớn (${qKb}KB tắc nghẽn) -> chuyển về Thỏ Khờ chờ gọi lại!"
                                            mainHandler.post {
                                                Toast.makeText(applicationContext, warnMsg, Toast.LENGTH_LONG).show()
                                            }
                                            updateState(STATE_YIELDED, warnMsg)
                                        } else {
                                            updateState(STATE_YIELDED, "Phiên Lily kết thúc -> chuyển sang gương mặt ngủ Thỏ Khờ...")
                                        }
                                        MinaPowerAccessibilityService.enterThoKhoSleepMode(
                                            applicationContext,
                                            "WS $lilyWsState"
                                        )
                                    }
                                } else {
                                    stalledWsSinceMs = 0L
                                }
                            }
                        }
                    } else {
                        stalledWsSinceMs = 0L
                        if (!lilyRecording && !lilyUiActive) {
                            lilyWsState = "IDLE"
                            lilyTxQueueBytes = 0L
                            lilyWsRto = 0
                            lastWsHasEst443 = false
                        }
                    }

                    // Giám sát lưu lượng Opus của Lily (TrafficStats / xt_qtaguid) mỗi ~900ms để chữa dứt điểm lỗi
                    // Lily VIP v3.1.2 sau mỗi lượt TTS (AudioTrack BUFFER TIMEOUT) ngừng gửi Opus (0 B/s vĩnh viễn)
                    // dù UI vẫn hiện "Đang lắng nghe..." và WebSocket :443 vẫn ESTABLISHED!
                    if (now - lastTrafficSampleMs >= 850L) {
                        val traffic = readLilyTrafficBytes()
                        if (traffic != null) {
                            val (curRx, curTx) = traffic
                            if (lastTrafficSampleMs == 0L || lastTrafficTx < 0L || lastTrafficRx < 0L) {
                                lastTrafficSampleMs = now
                                lastTrafficTx = curTx
                                lastTrafficRx = curRx
                            } else {
                                val dtMs = (now - lastTrafficSampleMs).coerceAtLeast(1L)
                                val txDelta = (curTx - lastTrafficTx).coerceAtLeast(0L)
                                val rxDelta = (curRx - lastTrafficRx).coerceAtLeast(0L)
                                val txRate = (txDelta * 1000L) / dtMs
                                lilyTxRateBps = txRate
                                lastTrafficSampleMs = now
                                lastTrafficTx = curTx
                                lastTrafficRx = curRx

                                val inStartupOrReviveGrace =
                                    (now - yieldEnteredAtMs < 2_500L) ||
                                        (now - lastPostTtsReviveMs < 2_800L) ||
                                        MinaPowerAccessibilityService.isVipSwitchInProgress()

                                if (txRate >= 4_000L) {
                                    zeroTxRevivesWithoutTts = 0
                                    zeroTxSinceMs = 0L
                                    zeroTxBaseline = -1L
                                    if (ttsEndedAtMs > 0L && postTtsTxBaseline >= 0L && (curTx - postTtsTxBaseline) >= 5_000L) {
                                        sawRealTtsThisTurn = false
                                        turnRxAccum = 0L
                                        ttsEndedAtMs = 0L
                                        postTtsTxBaseline = -1L
                                    }
                                }

                                val receivingTtsAudio = !ownMusicPlaying && rxDelta >= 1_500L
                                if (!inStartupOrReviveGrace && (lilySpeakingTts || receivingTtsAudio)) {
                                    lastConversationActivityMs = now
                                    ttsEndedAtMs = 0L
                                    postTtsTxBaseline = -1L
                                    zeroTxSinceMs = 0L
                                    zeroTxBaseline = -1L
                                    if (ttsActiveSinceMs == 0L) ttsActiveSinceMs = now
                                    if (receivingTtsAudio) turnRxAccum += rxDelta
                                    if ((lilySpeakingTts && now - ttsActiveSinceMs >= 800L) || turnRxAccum >= 5_000L) {
                                        if (!sawRealTtsThisTurn) {
                                            sawRealTtsThisTurn = true
                                            zeroTxRevivesWithoutTts = 0
                                            Log.i(TAG, "Lily real TTS turn detected (speaking=$lilySpeakingTts, rxAccum=${turnRxAccum}B)")
                                        }
                                    }
                                }

                                // v1.4.1: Bộ lọc chống ảo giác phụ đề YouTube (La La School / subscribe / Ghiền Mì Gõ...)
                                // & chặn câu tự phát "Có lẽ bạn đang bận, khi nào cần thì gọi Thỏ Khờ..."!
                                if (!inStartupOrReviveGrace && !MinaPowerAccessibilityService.isVipSwitchInProgress()) {
                                    val chatScan = MinaPowerAccessibilityService.scanActiveLilyChat()
                                    if (chatScan != null) {
                                        val isNewBubble = chatScan.signature.isNotEmpty() && chatScan.signature != initialSessionChatSig
                                        val shouldSuppress = isNewBubble &&
                                            chatScan.signature != lastSuppressedChatSig &&
                                            (chatScan.isHallucination || chatScan.isIdleFarewell)
                                        if (shouldSuppress) {
                                            lastSuppressedChatSig = chatScan.signature
                                            suppressedNoiseCount++
                                            val tagReason = if (chatScan.isHallucination) {
                                                "YouTube hallucination '${chatScan.matchedSnippet}'"
                                            } else {
                                                "Idle farewell '${chatScan.matchedSnippet}'"
                                            }
                                            Log.w(TAG, "v1.4.1 Guard suppressed $tagReason -> cutting TTS & sleeping quietly!")
                                            MinaPowerAccessibilityService.suppressUnwantedLilySpeech(
                                                applicationContext,
                                                tagReason,
                                                sleepAfter = true
                                            )
                                            lastConversationActivityMs = now
                                            lastQuietSleepTriggerMs = now
                                            sawRealTtsThisTurn = false
                                            turnRxAccum = 0L
                                            ttsEndedAtMs = 0L
                                            postTtsTxBaseline = -1L
                                        } else if (chatScan.signature.isNotEmpty() && chatScan.signature != lastObservedChatSig) {
                                            lastObservedChatSig = chatScan.signature
                                            lastConversationActivityMs = now
                                        } else if (chatScan.isSpeakingUi) {
                                            lastConversationActivityMs = now
                                        }
                                    }

                                    // Tự ngủ êm về gương mặt Thỏ Khờ sau 25 giây im lặng (trước mốc ~55-60s máy chủ Lily tự phát "Có lẽ bạn đang bận...")!
                                    val quietSleepSec = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                                        .getInt(KEY_QUIET_SLEEP_SEC, DEFAULT_QUIET_SLEEP_SEC)
                                    if (ownMusicPlaying) {
                                        lastConversationActivityMs = now
                                    } else if (quietSleepSec > 0 &&
                                        !lilySpeakingTts &&
                                        !receivingTtsAudio &&
                                        lilyRecording &&
                                        !MinaPowerAccessibilityService.isLilyDisconnectedOrSleeping() &&
                                        (now - lastConversationActivityMs >= quietSleepSec * 1_000L) &&
                                        (now - lastQuietSleepTriggerMs >= 10_000L)
                                    ) {
                                        lastQuietSleepTriggerMs = now
                                        lastConversationActivityMs = now
                                        Log.i(
                                            TAG,
                                            "v1.4.1 Quiet Auto-Sleep (${quietSleepSec}s silence) -> silently returning to Thỏ Khờ Sleep Face (no 'Có lẽ bạn đang bận'!)"
                                        )
                                        MinaPowerAccessibilityService.enterThoKhoSleepMode(
                                            applicationContext,
                                            "Quiet idle ${quietSleepSec}s"
                                        )
                                    }
                                }

                                if (!(!inStartupOrReviveGrace && (lilySpeakingTts || receivingTtsAudio))) {
                                    ttsActiveSinceMs = 0L
                                    val canEvaluateStall =
                                        !inStartupOrReviveGrace &&
                                            lilyRecording &&
                                            !MinaPowerAccessibilityService.isLilyDisconnectedOrSleeping() &&
                                            (now - lastPostTtsReviveMs >= 8_500L)

                                    if (canEvaluateStall && sawRealTtsThisTurn) {
                                        if (ttsEndedAtMs == 0L) {
                                            ttsEndedAtMs = now
                                            postTtsTxBaseline = curTx
                                        } else if (now - ttsEndedAtMs >= 2_200L) {
                                            val postTxDelta = (curTx - postTtsTxBaseline).coerceAtLeast(0L)
                                            if (postTxDelta < 1_800L) {
                                                val liveWs = readLilyWebSocketHealth()
                                                if (liveWs == null || liveWs.hasEstablished443) {
                                                    val nextSessionRevives = revivesInCurrentSession + 1
                                                    val fired = if (nextSessionRevives >= 6 &&
                                                        MinaPowerAccessibilityService.recycleLilyProcess(
                                                            applicationContext,
                                                            "Post-TTS AudioTrack GC after 6 turns"
                                                        )
                                                    ) {
                                                        revivesInCurrentSession = 0
                                                        updateState(STATE_YIELDED, "Làm mới bộ nhớ âm thanh Lily sau 6 lượt nói...")
                                                        true
                                                    } else {
                                                        val ok = MinaPowerAccessibilityService.reviveStuckLilyPostTts()
                                                        if (ok) {
                                                            revivesInCurrentSession = nextSessionRevives
                                                            updateState(STATE_YIELDED, "Tự khôi phục Mic Lily VIP cho lượt nói tiếp theo...")
                                                        }
                                                        ok
                                                    }
                                                    if (fired) {
                                                        lilyPostTtsReviveCount++
                                                        lastPostTtsReviveMs = now
                                                        Log.w(
                                                            TAG,
                                                            "Post-TTS Opus stall (postTx=${postTxDelta}B in ${now - ttsEndedAtMs}ms, revives=$lilyPostTtsReviveCount, session=$revivesInCurrentSession) -> auto-revived!"
                                                        )
                                                    }
                                                } else {
                                                    lastWsHasEst443 = false
                                                    Log.i(TAG, "Post-TTS ended with closed WebSocket (server goodbye) -> skip revive")
                                                }
                                            }
                                            sawRealTtsThisTurn = false
                                            turnRxAccum = 0L
                                            ttsEndedAtMs = 0L
                                            postTtsTxBaseline = -1L
                                            zeroTxSinceMs = 0L
                                            zeroTxBaseline = -1L
                                        }
                                    } else if (canEvaluateStall && !sawRealTtsThisTurn &&
                                        zeroTxRevivesWithoutTts < 1 &&
                                        (now - yieldEnteredAtMs >= 5_000L)
                                    ) {
                                        // Lưới an toàn: bắt trường hợp lời chào ngay sau khi chuyển Trợ lý VIP (vd Lily mỏ hỗn)
                                        // phát xong trong thời gian grace rồi rơi ngay vào trạng thái kẹt 0 B/s!
                                        if (txRate < 1_200L) {
                                            if (zeroTxSinceMs == 0L) {
                                                zeroTxSinceMs = now
                                                zeroTxBaseline = curTx
                                            } else if (now - zeroTxSinceMs >= 4_500L) {
                                                val zDelta = (curTx - zeroTxBaseline).coerceAtLeast(0L)
                                                if (zDelta < 1_800L) {
                                                    val liveWs = readLilyWebSocketHealth()
                                                    if (liveWs == null || liveWs.hasEstablished443) {
                                                        if (MinaPowerAccessibilityService.reviveStuckLilyPostTts()) {
                                                            zeroTxRevivesWithoutTts++
                                                            revivesInCurrentSession++
                                                            lilyPostTtsReviveCount++
                                                            lastPostTtsReviveMs = now
                                                            Log.w(
                                                                TAG,
                                                                "Zero-TX stuck Lily listener (${zDelta}B in 4.5s, revives=$lilyPostTtsReviveCount) -> auto-revived!"
                                                            )
                                                            updateState(STATE_YIELDED, "Tự khôi phục Mic Lily VIP sau chuyển giọng...")
                                                        }
                                                    } else {
                                                        lastWsHasEst443 = false
                                                    }
                                                }
                                                zeroTxSinceMs = 0L
                                                zeroTxBaseline = -1L
                                            }
                                        } else {
                                            zeroTxSinceMs = 0L
                                            zeroTxBaseline = -1L
                                        }
                                    } else if (!lilyRecording || MinaPowerAccessibilityService.isLilyDisconnectedOrSleeping()) {
                                        ttsEndedAtMs = 0L
                                        postTtsTxBaseline = -1L
                                        zeroTxSinceMs = 0L
                                        zeroTxBaseline = -1L
                                    }
                                }
                            }
                        }
                    }

                    if (lilyRecording) {
                        seenExternalRecorderDuringYield = true
                        externalSilentSinceMs = 0L
                        if (!lilySpeakingTts && MinaPowerAccessibilityService.isLilyDisconnectedOrSleeping()) {
                            if (zombieMicSinceMs == 0L) {
                                zombieMicSinceMs = now
                            } else if (now - zombieMicSinceMs >= 6_000L) {
                                Log.i(TAG, "Lily idle/sleeping while holding AudioRecord (>6s) -> entering Thỏ Khờ Sleep Mode (frees Mic & AudioTracks cleanly!)")
                                zombieMicSinceMs = 0L
                                completedLilySessions = 0
                                MinaPowerAccessibilityService.enterThoKhoSleepMode(
                                    applicationContext,
                                    "Lily sleeping with AudioRecord"
                                )
                                updateState(STATE_YIELDED, "Đưa Thỏ Khờ về gương mặt ngủ để nghe 'Hi Thỏ Khờ'...")
                            }
                        } else {
                            zombieMicSinceMs = 0L
                            updateState(STATE_YIELDED, "Lily VIP đang nghe đàm thoại...")
                        }
                    } else if (lilySpeakingTts) {
                        externalSilentSinceMs = 0L
                        zombieMicSinceMs = 0L
                        updateState(STATE_YIELDED, "Lily VIP đang trả lời (giữ nhường Mic)...")
                    } else if (lilyUiActive) {
                        externalSilentSinceMs = 0L
                        zombieMicSinceMs = 0L
                        updateState(STATE_YIELDED, "Lily VIP đang kết nối / trò chuyện...")
                    } else {
                        zombieMicSinceMs = 0L
                        val onOwnSleepFace = MinaPowerAccessibilityService.currentForegroundPkg == packageName
                        if (!onOwnSleepFace && now < yieldGraceUntilMs && !seenExternalRecorderDuringYield) {
                            Thread.sleep(350)
                            continue
                        }
                        val quietNeedMs = if (onOwnSleepFace) 1_200L else 5_200L
                        if (externalSilentSinceMs == 0L) {
                            externalSilentSinceMs = now
                        } else if (now - externalSilentSinceMs >= quietNeedMs) {
                            yielded = false
                            wasYielded = false
                            resetPostTtsTracker(resetSession = true)
                            seenExternalRecorderDuringYield = false
                            externalSilentSinceMs = 0L
                            MinaKwsNative.nativeReset(kwsHandle)
                            Log.i(TAG, "Mic free (onSleepFace=$onOwnSleepFace) -> Re-acquiring mic for Hi Tho Kho KWS")
                            continue
                        }
                    }
                    Thread.sleep(450)
                    continue
                }

                // 5. Đảm bảo luồng đọc Mic đang chạy
                if (audioRecord == null) {
                    val ownMusicPlaying = musicLibrary?.isPlaying == true
                    val lilySpeakingNow = (!ownMusicPlaying && audioManager.isMusicActive) ||
                        audioManager.mode == AudioManager.MODE_IN_COMMUNICATION
                    if (hasExternalRecorder(-1) || lilySpeakingNow || MinaPowerAccessibilityService.isLilyActiveOrConnecting()) {
                        yielded = true
                        seenExternalRecorderDuringYield = hasExternalRecorder(-1)
                        externalSilentSinceMs = 0L
                        zombieMicSinceMs = 0L
                        updateState(STATE_YIELDED, "Lily VIP đang sử dụng Mic...")
                        Thread.sleep(500)
                        continue
                    }
                    if (!startActiveCapture()) {
                        updateState(STATE_YIELDED, "Mic đang bận, chờ 2s...")
                        Thread.sleep(1800)
                        continue
                    }
                    MinaKwsNative.nativeReset(kwsHandle)
                    updateState(STATE_LISTENING, "Đang nghe: \"Hi Thỏ Khờ\", \"Thỏ Khờ ơi\", \"Chào Thỏ Khờ\"")
                }

                if (micSilencedBySystem.getAndSet(false)) {
                    stopActiveCapture()
                    yielded = true
                    seenExternalRecorderDuringYield = false
                    externalSilentSinceMs = 0L
                    yieldGraceUntilMs = System.currentTimeMillis() + 5000L
                    updateState(STATE_YIELDED, "Nhường Mic cho ứng dụng tiền cảnh...")
                    continue
                }

                checkExtCounter++
                if (checkExtCounter % 20 == 0) {
                    applyRotationLockPolicy()
                }
                val curRec = audioRecord
                if (curRec != null && checkExtCounter % 6 == 0 && hasExternalRecorder(curRec.audioSessionId)) {
                    stopActiveCapture()
                    yielded = true
                    seenExternalRecorderDuringYield = true
                    externalSilentSinceMs = 0L
                    updateState(STATE_YIELDED, "Tự động nhường Mic cho Lily VIP...")
                    continue
                }

                // 6. Chờ lấy lô mẫu âm thanh từ hàng đợi mà không giữ khóa khi giải mã ONNX
                if (resetKwsOnIdle.getAndSet(false)) {
                    MinaKwsNative.nativeReset(kwsHandle)
                }
                var chunk: ShortArray? = null
                synchronized(queueLock) {
                    if (queueLen == 0 && workerRunning.get() && !manualWakeRequested.get() && !touchYieldRequested.get() && !reloadRequested.get()) {
                        queueLock.wait(300)
                    }
                    if (queueLen > 0) {
                        chunk = sampleQueue.copyOfRange(0, queueLen)
                        queueLen = 0
                    }
                }

                val data = chunk ?: continue
                val kw = MinaKwsNative.nativeAcceptAndDecode(kwsHandle, data, data.size).trim()
                if (kw.isNotEmpty()) {
                    Log.i(TAG, "WAKE KEYWORD SPOTTED: $kw")
                    val ts = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())

                    if (kw.contains("dừng_lại", ignoreCase = true)) {
                        VisbotMotorController.stop()
                        mcpServer?.stopRadio()
                        lastTriggerInfo = "$kw ($ts) -> Đã dừng bánh xe & media"
                        broadcastUiUpdate()
                        continue
                    }

                    // Khẩu lệnh điều khiển chuyển động Offline tức thì (< 100ms, không cần mạng)
                    // Lưu ý: Sherpa-ONNX C API bỏ tiền tố '@' khi trả về res->keyword (vd: "Motor_Nod")
                    val cleanKw = kw.removePrefix("@")
                    if (cleanKw.startsWith("Motor_", ignoreCase = true)) {
                        if (!VisbotMotorController.isInitialized) {
                            VisbotMotorController.init(applicationContext)
                        }
                        val actDesc = when (cleanKw) {
                            "Motor_Forward" -> VisbotMotorController.move("forward", 1300L)
                            "Motor_Backward" -> VisbotMotorController.move("backward", 1300L)
                            "Motor_Left" -> VisbotMotorController.move("turn_left", 950L)
                            "Motor_Right" -> VisbotMotorController.move("turn_right", 950L)
                            "Motor_Nod" -> VisbotMotorController.head("nod")
                            "Motor_Dance" -> VisbotMotorController.dance()
                            else -> "Đã nhận $cleanKw"
                        }
                        lastTriggerInfo = "$cleanKw ($ts) -> $actDesc"
                        broadcastUiUpdate()
                        continue
                    }

                    // NHẢ MIC TỨC THÌ (< 5ms) TRƯỚC KHI GỌI LILY VIP!
                    stopActiveCapture()
                    mcpServer?.stopRadio()

                    yielded = true
                    seenExternalRecorderDuringYield = false
                    externalSilentSinceMs = 0L
                    yieldGraceUntilMs = System.currentTimeMillis() + 12_000L

                    triggerLilyConversation(kw)
                    updateState(STATE_YIELDED, "Đã gọi Lily VIP (từ khóa: $kw)...")
                }
            }
        } catch (_: InterruptedException) {
        } catch (t: Throwable) {
            Log.e(TAG, "Orchestrator loop crashed: ${t.message}", t)
            updateState(STATE_ERROR, "Lỗi luồng âm thanh: ${t.message}")
        } finally {
            activeQueueLock = null
            stopActiveCapture()
            if (kwsHandle != 0L) {
                MinaKwsNative.nativeDestroy(kwsHandle)
            }
            workerRunning.set(false)
        }
    }

    @Suppress("DEPRECATION")
    private fun triggerLilyConversation(reason: String) {
        MinaPowerAccessibilityService.markUserWakeNow()
        markUserActivity("Wake Lily ($reason)")
        mainHandler.post { cancelAutoShutdownCountdown() }
        val ts = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        lastTriggerInfo = "$reason lúc $ts"
        applyRotationLockPolicy()
        applyHardwareAudioParams()

        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            val wl = pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "mina_lily_bridge:wakeup"
            )
            wl.acquire(8000L)
        } catch (_: Throwable) {
        }

        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_NOD_ON_WAKE, true)) {
            mainHandler.post {
                try {
                    if (!VisbotMotorController.isInitialized) {
                        VisbotMotorController.init(applicationContext)
                    }
                    VisbotMotorController.head("nod")
                } catch (_: Throwable) {
                }
            }
        }
        if (prefs.getBoolean(KEY_PLAY_BEEP, true)) {
            try {
                val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80)
                tg.startTone(ToneGenerator.TONE_PROP_ACK, 80)
                mainHandler.postDelayed({
                    try { tg.release() } catch (_: Throwable) {}
                }, 220L)
            } catch (_: Throwable) {
            }
        }

        mainHandler.post {
            if (blackoutOverlayView != null) {
                exitBlackoutOverlay()
            }
            try {
                val wakeIntent = Intent(LILY_WAKE_ACTION).apply {
                    setPackage(LILY_PKG)
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP
                    )
                }
                if (wakeIntent.resolveActivity(packageManager) != null) {
                    startActivity(wakeIntent)
                    MinaPowerAccessibilityService.markForeground(LILY_PKG)
                    Log.i(TAG, "Triggered Lily via $LILY_WAKE_ACTION ($reason)")
                } else {
                    val fallback = packageManager.getLaunchIntentForPackage(LILY_PKG)
                    if (fallback != null) {
                        fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(fallback)
                        MinaPowerAccessibilityService.markForeground(LILY_PKG)
                        Log.i(TAG, "Triggered Lily via launcher fallback ($reason)")
                    } else {
                        updateState(STATE_ERROR, "Không tìm thấy ứng dụng Lily ($LILY_PKG)")
                    }
                }
                // Đánh thức & tự phục hồi 100%: xử lý cả gương mặt ngủ "z z z", Chat Hub "Kết nối",
                // lẫn gương mặt Mắt Trắng Trống (Lỗi kết nối ẩn sau RoboEyes). Bản thân wakeLilyIfSleeping()
                // tự kiểm tra dấu "." / "Đang lắng nghe" / "Đang nói" để không bao giờ ngắt phiên đang hoạt động.
                mainHandler.postDelayed({
                    MinaPowerAccessibilityService.wakeLilyIfSleeping()
                }, 450L)
                mainHandler.postDelayed({
                    MinaPowerAccessibilityService.wakeLilyIfSleeping()
                }, 2200L)
                mainHandler.postDelayed({
                    MinaPowerAccessibilityService.wakeLilyIfSleeping()
                }, 4200L)
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to launch Lily: ${e.message}")
            }
        }
    }

    private fun updateState(newState: String, detail: String) {
        val changed = (currentState != newState || statusDetail != detail)
        currentState = newState
        statusDetail = detail
        syncWifiHighPerfLock()
        if (changed) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_ID, buildNotification(detail))
            broadcastUiUpdate()
        }
    }

    private fun broadcastUiUpdate() {
        sendBroadcast(Intent(ACTION_UI_UPDATE).setPackage(packageName))
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(
                NOTIF_CHANNEL_ID,
                "Mina Bridge -> Lily VIP",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Lắng nghe từ khóa Mina Offline và đánh thức Lily VIP"
                setShowBadge(false)
            }
            nm.createNotificationChannel(ch)
        }
    }

    @Suppress("DEPRECATION")
    private fun buildNotification(text: String): Notification {
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val openUiPi = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java),
            piFlags
        )
        val yieldPi = PendingIntent.getService(
            this,
            2,
            Intent(this, MinaBridgeService::class.java).setAction(ACTION_YIELD_30S),
            piFlags
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, NOTIF_CHANNEL_ID)
        } else {
            Notification.Builder(this)
        }

        return builder
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("🐰 Robot Thỏ Khờ • Chủ nhân: Chị Mina")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openUiPi)
            .addAction(android.R.drawable.ic_media_pause, "Nhường Mic 30s", yieldPi)
            .build()
    }
}
