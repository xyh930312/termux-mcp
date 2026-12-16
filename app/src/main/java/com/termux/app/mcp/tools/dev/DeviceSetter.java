package com.termux.app.mcp.tools.dev;
import com.termux.app.mcp.tools.dev.reader.DevSupport;
import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.Context;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.provider.Settings;

import com.termux.shared.mcp.McpToolSpec;

import java.util.Locale;

/**
 * 设备自身能力：状态读取、音视频外设控制、传感器、剪贴板、定位、前台应用。
 *
 * <p>与 Ble/Usb 不同，这些全是 Android 框架调用，不依赖外部进程；除亮度、前台应用
 * 需要特殊授权外，其余只要 manifest 声明过的 normal 权限就能用。</p>
 */
/** 设备设置与外设控制：音量/亮度/手电/振动/剪贴板/前台应用（由 DeviceState 拆分，行为等价）。 */
public final class DeviceSetter {

    private static final DeviceSetter INSTANCE = new DeviceSetter();

    /** 单例访问器：能力由实例承载，避免静态方法不可替换。 */
    public static DeviceSetter get() { return INSTANCE; }


    public String set(Context c, String action, int value, int ms, String stream)
            throws McpToolSpec.McpError {
        return set(c, action, value, ms, stream, "", 0);
    }

    public String set(Context c, String action, int value, int ms, String stream,
                             String key, int keyValue) throws McpToolSpec.McpError {
        if (c == null) throw new McpToolSpec.McpError(-32001, "没有 Context");
        String a = action == null ? "" : action.trim().toLowerCase(Locale.ROOT);
        switch (a) {
            case "volume":
                int st = AudioManager.STREAM_MUSIC;
                String sn = stream == null ? "" : stream.trim().toLowerCase(Locale.ROOT);
                switch (sn) {
                    case "ring": st = AudioManager.STREAM_RING; break;
                    case "notification": st = AudioManager.STREAM_NOTIFICATION; break;
                    case "alarm": st = AudioManager.STREAM_ALARM; break;
                    case "system": st = AudioManager.STREAM_SYSTEM; break;
                    case "voice": st = AudioManager.STREAM_VOICE_CALL; break;
                    default: break;
                }
                return setVolume(c, st, value);
            case "brightness": return setBrightness(c, value);
            case "torch": return setTorch(c, value > 0);
            case "vibrate": return vibrate(c, ms > 0 ? ms : 200);
            case "setting": return setSetting(c, key, keyValue);
            default:
                throw new McpToolSpec.McpError(-32602,
                    "action 只能是 volume / brightness / torch / vibrate", "invalid_argument");
        }
    }

    String setVolume(Context c, int stream, int value) throws McpToolSpec.McpError {
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) throw new McpToolSpec.McpError(-32001, "拿不到 AudioManager", "unsupported");
        int max = am.getStreamMaxVolume(stream);
        int cur = am.getStreamVolume(stream);
        int v = Math.max(0, Math.min(max, Math.round(value * max / 100f)));
        if (v == cur) {
            return DevSupport.streamName(stream) + "音量已经是 " + cur + "/" + max + "（" + value + "%），无需调整";
        }
        // vivo 把 STREAM_MUSIC 锁死了；先试「占音频焦点 + 播静音」模拟正在播放
        if (stream == AudioManager.STREAM_MUSIC) {
            String viaFocus = musicWithFocus(am, v, max, cur);
            if (viaFocus != null) return viaFocus;
        }
        try {
            // 带 FLAG_SHOW_UI：部分 ROM 只放行「会弹音量条」的调整
            am.setStreamVolume(stream, v, AudioManager.FLAG_SHOW_UI);
            Thread.sleep(120);
            int now = am.getStreamVolume(stream);
            if (now != v && stream == AudioManager.STREAM_MUSIC) {
                // 最后一招：先申请音频焦点。部分 ROM 只允许正在占用音频输出的应用改媒体音量
                AudioManager.OnAudioFocusChangeListener fl = new AudioManager.OnAudioFocusChangeListener() {
                    public void onAudioFocusChange(int f) {}
                };
                int got = am.requestAudioFocus(fl, AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT);
                if (got == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                    am.setStreamVolume(stream, v, AudioManager.FLAG_SHOW_UI);
                    Thread.sleep(150);
                    now = am.getStreamVolume(stream);
                    try { am.abandonAudioFocus(fl); } catch (Throwable ignored) {}
                }
            }
            if (now != v) {
                // 部分 ROM 会吞掉直接赋值，改用逐级 adjust 再试一次
                int step = v > now ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER;
                int guard = 0;
                while (now != v && guard++ < 200) {
                    am.adjustStreamVolume(stream, step, AudioManager.FLAG_SHOW_UI);
                    Thread.sleep(12);
                    int next = am.getStreamVolume(stream);
                    if (next == now) break;          // 系统不再响应，别死循环
                    now = next;
                }
            }
            if (now != v && Settings.System.canWrite(c)) {
                // AudioManager 被拦时，改走系统设置：AudioService 监听 Settings 变化
                String[] keys = {"volume_music_speaker", "volume_music", "volume_ring_speaker",
                                 "volume_notification_speaker", "volume_alarm_speaker"};
                for (String k : keys) {
                    try {
                        int oldVal = Settings.System.getInt(c.getContentResolver(), k, Integer.MIN_VALUE);
                        if (oldVal == Integer.MIN_VALUE) continue;
                        Settings.System.putInt(c.getContentResolver(), k, v);
                        Thread.sleep(150);
                        int am2 = am.getStreamVolume(stream);
                        if (am2 == v) {
                            return DevSupport.streamName(stream) + "音量 " + cur + " → " + am2
                                + "（AudioManager 被拦，已直写系统设置 " + k + "=" + v + "）";
                        }
                        // 写了设置但 AudioService 没同步：回滚，否则重启后音量会被这个值带偏
                        try { Settings.System.putInt(c.getContentResolver(), k, oldVal); } catch (Throwable ignored) {}
                    } catch (Throwable ignored) {}
                }
            }
            if (now != v) {
                return "音量没改动（stream=" + stream + "，目标 " + v + "/" + max + "，实际仍 " + now + "）。"
                    + "系统把媒体音量交给了自己的音量面板，第三方 setStreamVolume 被忽略；"
                    + "可以试着在前台播放音频时再调，或用 adb_shell input keyevent 24/25";
            }
            return DevSupport.streamName(stream) + "音量 " + cur + " → " + now + "（满格 " + max + "，按 " + value + "% 换算）";
        } catch (Throwable t) {
            throw new McpToolSpec.McpError(-32001, "设置音量失败: " + t, "permission_denied");
        }
    }

    String musicWithFocus(AudioManager am, int v, int max, int cur) {
        if (Build.VERSION.SDK_INT < 23) return null;
        AudioTrack track = null;
        boolean focused = false;
        AudioManager.OnAudioFocusChangeListener l = new AudioManager.OnAudioFocusChangeListener() {
            public void onAudioFocusChange(int f) {}
        };
        try {
            android.media.AudioAttributes aa = new android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                .build();
            if (Build.VERSION.SDK_INT >= 26) {
                android.media.AudioFocusRequest req = new android.media.AudioFocusRequest.Builder(
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(aa).build();
                focused = am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
            } else {
                focused = am.requestAudioFocus(l, AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
            }
            if (!focused) return null;

            android.media.AudioFormat fmt = new android.media.AudioFormat.Builder()
                .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(44100)
                .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO)
                .build();
            int min = AudioTrack.getMinBufferSize(44100,
                android.media.AudioFormat.CHANNEL_OUT_MONO,
                android.media.AudioFormat.ENCODING_PCM_16BIT);
            int size = Math.max(min > 0 ? min : 4096, 4096);
            track = new AudioTrack.Builder()
                .setAudioAttributes(aa)
                .setAudioFormat(fmt)
                .setBufferSizeInBytes(size)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build();
            track.play();
            track.write(new byte[size], 0, size);
            Thread.sleep(180);

            am.setStreamVolume(AudioManager.STREAM_MUSIC, v,
                AudioManager.FLAG_SHOW_UI | AudioManager.FLAG_PLAY_SOUND);
            Thread.sleep(250);
            int now = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            if (now == v) {
                return "媒体音量 " + cur + " → " + now + "（占用音频焦点并输出静音后写入成功）";
            }
            return null;
        } catch (Throwable t) {
            return null;
        } finally {
            if (track != null) {
                try { track.stop(); } catch (Throwable ignored) {}
                try { track.release(); } catch (Throwable ignored) {}
            }
            if (focused) {
                try { am.abandonAudioFocus(l); } catch (Throwable ignored) {}
            }
        }
    }

    String setSetting(Context c, String key, int value) throws McpToolSpec.McpError {
        if (!Settings.System.canWrite(c)) {
            throw new McpToolSpec.McpError(-32001,
                "没有「修改系统设置」权限：open_settings target=write_settings", "permission_denied");
        }
        String k = key == null ? "" : key.trim();
        if (!k.matches("[a-zA-Z][a-zA-Z0-9_]*")) {
            throw new McpToolSpec.McpError(-32602,
                "key 只能是字母开头的字母数字下划线，如 volume_music", "invalid_argument");
        }
        try {
            int old = Settings.System.getInt(c.getContentResolver(), k, Integer.MIN_VALUE);
            boolean ok = Settings.System.putInt(c.getContentResolver(), k, value);
            int now = Settings.System.getInt(c.getContentResolver(), k, Integer.MIN_VALUE);
            if (!ok) throw new McpToolSpec.McpError(-32001, "写入被拒绝: " + k, "permission_denied");
            return "系统设置 " + k + ": "
                + (old == Integer.MIN_VALUE ? "不存在" : String.valueOf(old))
                + " → " + (now == Integer.MIN_VALUE ? "读不回" : String.valueOf(now));
        } catch (McpToolSpec.McpError e) {
            throw e;
        } catch (Throwable t) {
            throw new McpToolSpec.McpError(-32001, "写设置失败: " + t, "failed");
        }
    }

    String setBrightness(Context c, int value) throws McpToolSpec.McpError {
        int v = Math.max(1, Math.min(255, Math.round(value * 255 / 100f)));
        ContentResolver cr = c.getContentResolver();
        try {
            // 先切手动模式，否则自动亮度会把值覆盖回去
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
            boolean ok = Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, v);
            int now = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, -1);
            if (!ok || Math.abs(now - v) > 2) {
                return "写入被系统拦下（当前 " + now + "/255）。需要「修改系统设置」权限："
                    + "调 open_settings target=write_settings 会跳到该系统页，"
                    + "或手动走 设置 → 应用 → 特殊应用权限 → 修改系统设置 → Termux";
            }
            return "亮度已设为 " + value + "%（" + v + "/255）";
        } catch (Throwable t) {
            throw new McpToolSpec.McpError(-32001, "设置亮度失败: " + t, "permission_denied");
        }
    }

    String setTorch(Context c, boolean on) throws McpToolSpec.McpError {
        CameraManager cm = (CameraManager) c.getSystemService(Context.CAMERA_SERVICE);
        if (cm == null) throw new McpToolSpec.McpError(-32001, "拿不到 CameraManager", "unsupported");
        try {
            String[] ids = cm.getCameraIdList();
            for (String id : ids) {
                CameraCharacteristics ch = cm.getCameraCharacteristics(id);
                Boolean flash = ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                if (flash == null || !flash) continue;
                cm.setTorchMode(id, on);
                return on ? "手电筒已打开（摄像头 " + id + "）" : "手电筒已关闭";
            }
            return "这台设备没有可用闪光灯";
        } catch (Throwable t) {
            throw new McpToolSpec.McpError(-32001,
                "手电筒切换失败（可能被相机占用或系统限制）: " + t, "failed");
        }
    }

    String vibrate(Context c, int ms) throws McpToolSpec.McpError {
        int dur = Math.max(20, Math.min(5000, ms));
        try {
            Vibrator v;
            if (Build.VERSION.SDK_INT >= 31) {
                VibratorManager vm = (VibratorManager) c.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
                v = vm != null ? vm.getDefaultVibrator() : null;
            } else {
                v = (Vibrator) c.getSystemService(Context.VIBRATOR_SERVICE);
            }
            if (v == null || !v.hasVibrator()) return "这台设备没有振动马达";
            // 后台应用默认走 USAGE_UNKNOWN，会被系统按「无前台」抑制；标成 ALARM 才有感知
            if (Build.VERSION.SDK_INT >= 33) {
                android.os.VibrationAttributes attrs = new android.os.VibrationAttributes.Builder()
                    .setUsage(android.os.VibrationAttributes.USAGE_ALARM).build();
                v.vibrate(VibrationEffect.createOneShot(dur, 255), attrs);
            } else if (Build.VERSION.SDK_INT >= 26) {
                android.media.AudioAttributes aa = new android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_ALARM).build();
                v.vibrate(VibrationEffect.createOneShot(dur, 255), aa);
            } else {
                v.vibrate(dur);
            }
            return "已振动 " + dur + " ms（走 alarm 通道，后台也生效）";
        } catch (Throwable t) {
            throw new McpToolSpec.McpError(-32001, "振动失败: " + t, "failed");
        }
    }

    public String clip(Context c, String action, String text) throws McpToolSpec.McpError {
        if (c == null) throw new McpToolSpec.McpError(-32001, "没有 Context");
        ClipboardManager cm = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null) throw new McpToolSpec.McpError(-32001, "拿不到 ClipboardManager", "unsupported");
        String a = action == null ? "get" : action.trim().toLowerCase(Locale.ROOT);
        if (a.equals("set")) {
            if (text == null || text.isEmpty()) {
                throw new McpToolSpec.McpError(-32602, "action=set 需要 text", "invalid_argument");
            }
            try {
                cm.setPrimaryClip(ClipData.newPlainText("mcp", text));
                return "已写入剪贴板（" + text.length() + " 字符）";
            } catch (Throwable t) {
                throw new McpToolSpec.McpError(-32001, "写剪贴板失败: " + t, "failed");
            }
        }
        // get：Android 10+ 只允许有焦点的应用读，后台调用大概率拿不到
        try {
            if (!cm.hasPrimaryClip()) {
                return "读不到剪贴板内容（Android 10+ 限制后台应用；返回空不代表真的空，"
                    + "把 Termux 切到前台再调用，或走 adb_shell）";
            }
            ClipData d = cm.getPrimaryClip();
            if (d == null || d.getItemCount() == 0) {
                return "读不到内容（Android 10+ 限制后台应用读剪贴板；"
                    + "把 Termux 切到前台再试，或用 adb_shell 读）";
            }
            ClipData.Item item = d.getItemAt(0);
            CharSequence cs = item.coerceToText(c);
            if (cs == null) return "剪贴板里不是文本";
            String s = cs.toString();
            if (s.length() > 4000) s = s.substring(0, 4000) + "…";
            return s;
        } catch (Throwable t) {
            return "读剪贴板失败（后台限制）: " + t;
        }
    }

    public String foreground(Context c) throws McpToolSpec.McpError {
        if (c == null) throw new McpToolSpec.McpError(-32001, "没有 Context");
        if (!hasUsageAccess(c)) {
            return "没有「使用情况访问」权限：调 open_settings target=usage 打开后授权，再重试";
        }
        try {
            UsageStatsManager usm = (UsageStatsManager) c.getSystemService(Context.USAGE_STATS_SERVICE);
            if (usm == null) throw new McpToolSpec.McpError(-32001, "拿不到 UsageStatsManager", "unsupported");
            long now = System.currentTimeMillis();
            UsageEvents ev = usm.queryEvents(now - 10 * 60 * 1000L, now);
            if (ev == null) return "查不到使用记录";
            String pkg = null;
            long ts = 0;
            UsageEvents.Event e = new UsageEvents.Event();
            while (ev.hasNextEvent()) {
                ev.getNextEvent(e);
                int t = e.getEventType();
                boolean fg = t == UsageEvents.Event.MOVE_TO_FOREGROUND
                    || (Build.VERSION.SDK_INT >= 29 && t == UsageEvents.Event.ACTIVITY_RESUMED);
                if (fg) { pkg = e.getPackageName(); ts = e.getTimeStamp(); }
            }
            if (pkg == null) return "最近 10 分钟没有前台切换记录";
            long ago = (now - ts) / 1000;
            return "当前前台: " + pkg + "（" + (ago < 3 ? "刚刚" : ago + " 秒前切换") + "）";
        } catch (Throwable t) {
            throw new McpToolSpec.McpError(-32001, "读取前台应用失败: " + t, "failed");
        }
    }

    boolean hasUsageAccess(Context c) {
        try {
            AppOpsManager ops = (AppOpsManager) c.getSystemService(Context.APP_OPS_SERVICE);
            if (ops == null) return false;
            int mode;
            if (Build.VERSION.SDK_INT >= 29) {
                mode = ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                    android.os.Process.myUid(), c.getPackageName());
            } else {
                mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                    android.os.Process.myUid(), c.getPackageName());
            }
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Throwable t) {
            return false;
        }
    }
}
