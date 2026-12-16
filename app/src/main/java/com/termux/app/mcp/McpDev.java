package com.termux.app.mcp;

import android.app.AppOpsManager;
import android.app.KeyguardManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.location.GnssStatus;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.net.TrafficStats;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.WindowManager;

import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;

import java.io.File;
import java.io.FileFilter;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 设备自身能力：状态读取、音视频外设控制、传感器、剪贴板、定位、前台应用。
 *
 * <p>与 Ble/Usb 不同，这些全是 Android 框架调用，不依赖外部进程；除亮度、前台应用
 * 需要特殊授权外，其余只要 manifest 声明过的 normal 权限就能用。</p>
 */
public final class McpDev {

    private McpDev() {}

    // ==================== dev_state ====================

    public static String state(Context c, String action) throws McpToolSpec.McpError {
        if (c == null) throw new McpToolSpec.McpError(-32001, "没有 Context");
        String a = action == null ? "all" : action.trim().toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder();
        if (a.equals("all") || a.equals("battery")) sb.append(battery(c)).append('\n');
        if (a.equals("all") || a.equals("thermal")) sb.append(thermal(c)).append('\n');
        if (a.equals("all") || a.equals("cpu")) sb.append(cpu()).append('\n');
        if (a.equals("all") || a.equals("screen")) sb.append(screen(c)).append('\n');
        if (a.equals("all") || a.equals("net")) sb.append(net(c)).append('\n');
        if (a.equals("all") || a.equals("mem")) sb.append(mem()).append('\n');
        if (a.equals("all") || a.equals("storage")) sb.append(storage()).append('\n');
        if (a.equals("all") || a.equals("audio")) sb.append(audio(c));
        String out = sb.toString().trim();
        return out.isEmpty()
            ? "不认识的 action=" + action + "（battery/thermal/cpu/screen/net/mem/storage/audio/all）"
            : out.replaceAll("\\n{2,}", "\n").trim();
    }

    /** 电池：粘性广播拿当前值，不需要常驻监听。 */
    static String battery(Context c) {
        StringBuilder sb = new StringBuilder("[电池]\n");
        try {
            Intent it = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (it == null) return sb.append("拿不到电池广播").toString();
            int level = it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = it.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
            int pct = (level >= 0 && scale > 0) ? level * 100 / scale : -1;
            int st = it.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            int plug = it.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1);
            int health = it.getIntExtra(BatteryManager.EXTRA_HEALTH, -1);
            int volt = it.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1);
            int temp = it.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1);
            sb.append("电量: ").append(pct).append("%\n");
            sb.append("状态: ").append(statusText(st)).append('\n');
            sb.append("供电: ").append(plugText(plug)).append('\n');
            sb.append("健康: ").append(healthText(health)).append('\n');
            if (temp > 0) sb.append("电池温度: ").append(temp / 10.0).append("℃\n");
            if (volt > 0) sb.append("电压: ").append(volt).append(" mV\n");
            int cyc = it.getIntExtra("android.os.extra.CYCLE_COUNT", -1);
            if (cyc > 0) sb.append("循环次数: ").append(cyc).append(" 次\n");
            BatteryManager bm = (BatteryManager) c.getSystemService(Context.BATTERY_SERVICE);
            if (bm != null) {
                int cur = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
                if (cur != Integer.MIN_VALUE) sb.append("电流: ").append(cur / 1000).append(" mA\n");
                int chg = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER);
                if (chg > 0) sb.append("剩余电量: ").append(chg / 1000).append(" mAh\n");
            }
        } catch (Throwable t) {
            sb.append("读取失败: ").append(t).append('\n');
        }
        return sb.toString().trim();
    }

    static String statusText(int s) {
        switch (s) {
            case BatteryManager.BATTERY_STATUS_CHARGING: return "充电中";
            case BatteryManager.BATTERY_STATUS_DISCHARGING: return "放电中";
            case BatteryManager.BATTERY_STATUS_FULL: return "已充满";
            case BatteryManager.BATTERY_STATUS_NOT_CHARGING: return "未充电";
            default: return "未知(" + s + ")";
        }
    }

    static String plugText(int p) {
        switch (p) {
            case 0: return "未接电源";
            case BatteryManager.BATTERY_PLUGGED_AC: return "AC 充电器";
            case BatteryManager.BATTERY_PLUGGED_USB: return "USB";
            case BatteryManager.BATTERY_PLUGGED_WIRELESS: return "无线";
            default: return "其他(" + p + ")";
        }
    }

    static String healthText(int h) {
        switch (h) {
            case BatteryManager.BATTERY_HEALTH_GOOD: return "良好";
            case BatteryManager.BATTERY_HEALTH_OVERHEAT: return "过热";
            case BatteryManager.BATTERY_HEALTH_DEAD: return "损坏";
            case BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE: return "过压";
            case BatteryManager.BATTERY_HEALTH_COLD: return "过冷";
            default: return "未知(" + h + ")";
        }
    }

    /** 温度：thermal_zone 逐个读，比 getCurrentThermalStatus 细。 */
    static String thermal(Context c) {
        StringBuilder sb = new StringBuilder("[温度]\n");
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
                if (pm != null) {
                    int st = pm.getCurrentThermalStatus();
                    sb.append("系统热状态: ").append(thermalStatusText(st)).append('\n');
                }
            }
            File dir = new File("/sys/class/thermal");
            File[] zones = dir.listFiles(new FileFilter() {
                public boolean accept(File f) {
                    String n = f.getName();
                    return n != null && n.startsWith("thermal_zone");
                }
            });
            if (zones == null || zones.length == 0) {
                sb.append("没有 thermal_zone（多数设备需要 root 才能读全）");
                return sb.toString().trim();
            }
            ArraysSort(zones);
            int shown = 0;
            for (File z : zones) {
                if (shown >= 12) break;
                String type = readText(new File(z, "type")).trim();
                String t = readText(new File(z, "temp")).trim();
                if (t.isEmpty()) continue;
                long mc;
                try { mc = Long.parseLong(t); } catch (Throwable e) { continue; }
                double c1 = mc > 10000 ? mc / 1000.0 : (mc > 200 ? mc / 10.0 : mc);
                if (c1 <= 0 || c1 > 150) continue;
                sb.append("  ").append(type.isEmpty() ? z.getName() : type)
                  .append(": ").append(String.format(Locale.ROOT, "%.1f", c1)).append("℃\n");
                shown++;
            }
            if (shown == 0) sb.append("thermal_zone 读不到有效值（权限受限）");
        } catch (Throwable t) {
            sb.append("读取失败: ").append(t);
        }
        return sb.toString().trim();
    }

    static String thermalStatusText(int s) {
        switch (s) {
            case 0: return "正常";
            case 1: return "轻度";
            case 2: return "中度";
            case 3: return "重度";
            case 4: return "严重";
            case 5: return "危急";
            case 6: return "关机";
            default: return "未知(" + s + ")";
        }
    }

    /** CPU：核数、每核当前频率、150ms 采样算总使用率。 */
    static String cpu() {
        StringBuilder sb = new StringBuilder("[CPU]\n");
        int n = Runtime.getRuntime().availableProcessors();
        sb.append("核心: ").append(n).append('\n');
        try {
            long[] a = readStat();
            Thread.sleep(150);
            long[] b = readStat();
            long dt = b[0] - a[0];
            long di = b[1] - a[1];
            if (dt > 0) {
                long used = (dt - di) * 100 / dt;
                sb.append("总使用率: ").append(Math.max(0, Math.min(100, used))).append("%（150ms 采样）\n");
            }
        } catch (Throwable ignored) {}
        StringBuilder freq = new StringBuilder();
        for (int i = 0; i < n; i++) {
            String cur = readText(new File("/sys/devices/system/cpu/cpu" + i + "/cpufreq/scaling_cur_freq")).trim();
            String max = readText(new File("/sys/devices/system/cpu/cpu" + i + "/cpufreq/cpuinfo_max_freq")).trim();
            if (cur.isEmpty()) continue;
            long kc;
            try { kc = Long.parseLong(cur); } catch (Throwable e) { continue; }
            freq.append("  cpu").append(i).append(": ").append(kc / 1000).append(" MHz");
            if (!max.isEmpty()) {
                try { freq.append(" / ").append(Long.parseLong(max) / 1000).append(" MHz"); } catch (Throwable ignored) {}
            }
            freq.append('\n');
        }
        if (freq.length() > 0) sb.append(freq);
        return sb.toString().trim();
    }

    /** /proc/stat 首行：user nice system idle iowait irq softirq steal ... */
    static long[] readStat() {
        long[] out = new long[]{0, 0};
        try (RandomAccessFile raf = new RandomAccessFile("/proc/stat", "r")) {
            String line = raf.readLine();
            if (line == null) return out;
            String[] p = line.trim().split("\\s+");
            for (int i = 1; i < p.length; i++) {
                long v;
                try { v = Long.parseLong(p[i]); } catch (Throwable e) { continue; }
                out[0] += v;
                if (i == 4 || i == 5) out[1] += v;   // idle + iowait
            }
        } catch (Throwable ignored) {}
        return out;
    }

    /** 屏幕：分辨率、DPI、刷新率、亮度、锁屏状态。 */
    static String screen(Context c) {
        StringBuilder sb = new StringBuilder("[屏幕]\n");
        try {
            WindowManager wm = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
            if (wm != null) {
                DisplayMetrics dm = new DisplayMetrics();
                wm.getDefaultDisplay().getRealMetrics(dm);
                sb.append("分辨率: ").append(dm.widthPixels).append("x").append(dm.heightPixels).append('\n');
                sb.append("密度: ").append(dm.densityDpi).append(" dpi\n");
                if (Build.VERSION.SDK_INT >= 23) {
                    float rate = wm.getDefaultDisplay().getMode().getRefreshRate();
                    sb.append("刷新率: ").append(String.format(Locale.ROOT, "%.1f", rate)).append(" Hz\n");
                    try {
                        java.util.TreeSet<Integer> rs = new java.util.TreeSet<>();
                        for (android.view.Display.Mode m : wm.getDefaultDisplay().getSupportedModes()) {
                            rs.add(Math.round(m.getRefreshRate()));
                        }
                        StringBuilder rb = new StringBuilder();
                        for (int r : rs) { if (rb.length() > 0) rb.append("/"); rb.append(r); }
                        if (rb.length() > 0) sb.append("支持刷新率: ").append(rb).append(" Hz\n");
                    } catch (Throwable ignored) {}
                }
            }
            ContentResolver cr = c.getContentResolver();
            int br = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, -1);
            if (br >= 0) sb.append("亮度: ").append(br * 100 / 255).append("%（原始值 ").append(br).append("/255）\n");
            KeyguardManager km = (KeyguardManager) c.getSystemService(Context.KEYGUARD_SERVICE);
            if (km != null) sb.append("锁屏: ").append(km.isKeyguardLocked() ? "已锁定" : "已解锁").append('\n');
        } catch (Throwable t) {
            sb.append("读取失败: ").append(t).append('\n');
        }
        return sb.toString().trim();
    }

    /** 网络：WiFi 连接信息 + 累计流量。 */
    static String net(Context c) {
        StringBuilder sb = new StringBuilder("[网络]\n");
        try {
            WifiManager wm = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                WifiInfo wi = wm.getConnectionInfo();
                if (wi != null && wi.getNetworkId() >= 0) {
                    String ssid = wi.getSSID();
                    if (ssid != null && ssid.length() > 1 && ssid.startsWith("\"") && ssid.endsWith("\"")) {
                        ssid = ssid.substring(1, ssid.length() - 1);
                    }
                    if (ssid == null || ssid.equals("<unknown ssid>")) {
                        sb.append("WiFi: 已连接（SSID 读不到，把定位总开关打开）\n");
                    } else {
                        sb.append("WiFi: ").append(ssid).append('\n');
                    }
                    sb.append("信号: ").append(wi.getRssi()).append(" dBm\n");
                    if (Build.VERSION.SDK_INT >= 21) sb.append("协商速率: ").append(wi.getLinkSpeed()).append(" Mbps\n");
                    int ip = wi.getIpAddress();
                    if (ip != 0) {
                        sb.append("本机 IP: ")
                          .append(ip & 0xff).append('.')
                          .append((ip >> 8) & 0xff).append('.')
                          .append((ip >> 16) & 0xff).append('.')
                          .append((ip >> 24) & 0xff).append('\n');
                    }
                } else {
                    sb.append("WiFi: 未连接\n");
                }
                sb.append("WiFi 开关: ").append(wm.isWifiEnabled() ? "开" : "关").append('\n');
            }
            long rx = TrafficStats.getTotalRxBytes();
            long tx = TrafficStats.getTotalTxBytes();
            if (rx > 0) sb.append("累计接收: ").append(mb(rx)).append(" MB\n");
            if (tx > 0) sb.append("累计发送: ").append(mb(tx)).append(" MB\n");
            try {
                long r1 = TrafficStats.getTotalRxBytes();
                long t1 = TrafficStats.getTotalTxBytes();
                Thread.sleep(1000);
                long r2 = TrafficStats.getTotalRxBytes();
                long t2 = TrafficStats.getTotalTxBytes();
                long dr = (r2 - r1) * 8 / 1000;
                long dt2 = (t2 - t1) * 8 / 1000;
                sb.append("实时速度: ↓ ").append(dr).append(" kbps  ↑ ").append(dt2).append(" kbps（1s 采样）\n");
            } catch (Throwable ignored) {}
        } catch (Throwable t) {
            sb.append("读取失败: ").append(t);
        }
        return sb.toString().trim();
    }

    static String mb(long bytes) {
        return String.format(Locale.ROOT, "%.1f", bytes / 1048576.0);
    }

    // ==================== dev_set ====================

    public static String set(Context c, String action, int value, int ms, String stream)
            throws McpToolSpec.McpError {
        return set(c, action, value, ms, stream, "", 0);
    }

    public static String set(Context c, String action, int value, int ms, String stream,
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

    static String setVolume(Context c, int stream, int value) throws McpToolSpec.McpError {
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) throw new McpToolSpec.McpError(-32001, "拿不到 AudioManager", "unsupported");
        int max = am.getStreamMaxVolume(stream);
        int cur = am.getStreamVolume(stream);
        int v = Math.max(0, Math.min(max, Math.round(value * max / 100f)));
        if (v == cur) {
            return streamName(stream) + "音量已经是 " + cur + "/" + max + "（" + value + "%），无需调整";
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
                            return streamName(stream) + "音量 " + cur + " → " + am2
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
            return streamName(stream) + "音量 " + cur + " → " + now + "（满格 " + max + "，按 " + value + "% 换算）";
        } catch (Throwable t) {
            throw new McpToolSpec.McpError(-32001, "设置音量失败: " + t, "permission_denied");
        }
    }

    /**
     * 媒体音量的最后一条路：请求音频焦点并开一条静音 AudioTrack，
     * 让系统认为媒体流正在输出，此时再改音量。部分 ROM 只放行这种状态。
     */
    static String musicWithFocus(AudioManager am, int v, int max, int cur) {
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

    /** 直写 Settings.System（仅此一域，不用 SECURE/GLOBAL），给特殊键留的出口。 */
    static String setSetting(Context c, String key, int value) throws McpToolSpec.McpError {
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

    static String mem() {
        StringBuilder sb = new StringBuilder("[内存]\n");
        try {
            java.util.LinkedHashMap<String, Long> m = new java.util.LinkedHashMap<>();
            java.io.BufferedReader br = new java.io.BufferedReader(new java.io.FileReader("/proc/meminfo"));
            String line;
            while ((line = br.readLine()) != null) {
                int i = line.indexOf(':');
                if (i <= 0) continue;
                String[] p = line.substring(i + 1).trim().split("\\s+");
                if (p.length < 1) continue;
                try { m.put(line.substring(0, i).trim(), Long.parseLong(p[0])); } catch (Throwable ignored) {}
            }
            br.close();
            Long total = m.get("MemTotal"), avail = m.get("MemAvailable"), cached = m.get("Cached"),
                 buffers = m.get("Buffers"), st = m.get("SwapTotal"), sf = m.get("SwapFree");
            if (total != null && total > 0) {
                sb.append("总内存: ").append(total / 1024).append(" MB\n");
                if (avail != null) {
                    sb.append("可用: ").append(avail / 1024).append(" MB（")
                      .append(avail * 100 / total).append("%）\n");
                }
            }
            if (cached != null) sb.append("缓存: ").append(cached / 1024).append(" MB\n");
            if (buffers != null) sb.append("缓冲: ").append(buffers / 1024).append(" MB\n");
            if (st != null && st > 0 && sf != null) {
                sb.append("Swap: ").append((st - sf) / 1024).append(" / ").append(st / 1024).append(" MB\n");
            }
            try {
                String z = readText(new java.io.File("/sys/block/zram0/disksize")).trim();
                if (!z.isEmpty()) {
                    sb.append("ZRAM: ").append(Long.parseLong(z) / 1024 / 1024).append(" MB\n");
                }
            } catch (Throwable ignored) {}
        } catch (Throwable t) {
            sb.append("读取失败: ").append(t).append('\n');
        }
        return sb.toString().trim();
    }

    static String storage() {
        StringBuilder sb = new StringBuilder("[存储]\n");
        part(sb, "/data", "应用数据");
        part(sb, "/storage/emulated/0", "内部存储");
        part(sb, "/system", "系统分区");
        return sb.toString().trim();
    }

    private static void part(StringBuilder sb, String path, String name) {
        try {
            android.os.StatFs fs = new android.os.StatFs(path);
            long total = fs.getTotalBytes();
            long free = fs.getAvailableBytes();
            if (total <= 0) return;
            sb.append(name).append(": 已用 ").append(gb(total - free)).append(" / ")
              .append(gb(total)).append(" GB（剩 ").append(free * 100 / total).append("%）\n");
        } catch (Throwable ignored) {}
    }

    private static String gb(long bytes) {
        return String.format(Locale.ROOT, "%.1f", bytes / 1024.0 / 1024 / 1024);
    }

    static String audio(Context c) {
        StringBuilder sb = new StringBuilder("[音频]\n");
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        if (am != null) {
            int[] streams = {AudioManager.STREAM_MUSIC, AudioManager.STREAM_RING,
                AudioManager.STREAM_NOTIFICATION, AudioManager.STREAM_ALARM,
                AudioManager.STREAM_SYSTEM, AudioManager.STREAM_VOICE_CALL};
            for (int st : streams) {
                try {
                    sb.append(streamName(st)).append(": ")
                      .append(am.getStreamVolume(st)).append("/")
                      .append(am.getStreamMaxVolume(st)).append('\n');
                } catch (Throwable ignored) {}
            }
        }
        try {
            android.app.NotificationManager nm =
                (android.app.NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && Build.VERSION.SDK_INT >= 23) {
                int f = nm.getCurrentInterruptionFilter();
                sb.append("勿扰: ").append(f == android.app.NotificationManager.INTERRUPTION_FILTER_ALL ? "关" : "开").append('\n');
            }
        } catch (Throwable ignored) {}
        try {
            int air = android.provider.Settings.Global.getInt(c.getContentResolver(),
                android.provider.Settings.Global.AIRPLANE_MODE_ON, 0);
            sb.append("飞行模式: ").append(air == 1 ? "开" : "关").append('\n');
        } catch (Throwable ignored) {}
        return sb.toString().trim();
    }

    static String streamName(int stream) {
        switch (stream) {
            case AudioManager.STREAM_MUSIC: return "媒体";
            case AudioManager.STREAM_RING: return "铃声";
            case AudioManager.STREAM_NOTIFICATION: return "通知";
            case AudioManager.STREAM_ALARM: return "闹钟";
            case AudioManager.STREAM_SYSTEM: return "系统";
            case AudioManager.STREAM_VOICE_CALL: return "通话";
            default: return "流" + stream;
        }
    }

    static String setBrightness(Context c, int value) throws McpToolSpec.McpError {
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

    /** 手电筒：找第一个带 FLASH_INFO_AVAILABLE 的摄像头。 */
    static String setTorch(Context c, boolean on) throws McpToolSpec.McpError {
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

    @SuppressWarnings("deprecation")
    static String vibrate(Context c, int ms) throws McpToolSpec.McpError {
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

    // ==================== sensor ====================

    public static String sensorList(Context c) throws McpToolSpec.McpError {
        if (c == null) throw new McpToolSpec.McpError(-32001, "没有 Context");
        SensorManager sm = (SensorManager) c.getSystemService(Context.SENSOR_SERVICE);
        if (sm == null) throw new McpToolSpec.McpError(-32001, "拿不到 SensorManager", "unsupported");
        List<Sensor> all = sm.getSensorList(Sensor.TYPE_ALL);
        if (all == null || all.isEmpty()) return "没有传感器";
        StringBuilder sb = new StringBuilder("共 " + all.size() + " 个传感器：\n");
        for (Sensor s : all) {
            sb.append("- ").append(s.getName())
              .append("  type=").append(s.getType())
              .append("  vendor=").append(s.getVendor())
              .append("  range=").append(s.getMaximumRange())
              .append("  res=").append(s.getResolution())
              .append("  power=").append(s.getPower()).append("mA");
            if (Build.VERSION.SDK_INT >= 21) {
                sb.append(s.isWakeUpSensor() ? "  wakeup" : "");
                sb.append("  minDelay=").append(s.getMinDelay()).append("us");
            }
            sb.append('\n');
        }
        sb.append("读值用 sensor action=read name=加速度");
        return sb.toString().trim();
    }

    public static String sensorRead(Context c, String name, int type, int ms)
            throws McpToolSpec.McpError {
        if (c == null) throw new McpToolSpec.McpError(-32001, "没有 Context");
        SensorManager sm = (SensorManager) c.getSystemService(Context.SENSOR_SERVICE);
        if (sm == null) throw new McpToolSpec.McpError(-32001, "拿不到 SensorManager", "unsupported");
        List<Sensor> all = sm.getSensorList(Sensor.TYPE_ALL);
        if (all == null || all.isEmpty()) return "没有传感器";
        Sensor target = null;
        if (type > 0) {
            target = sm.getDefaultSensor(type);
        }
        if (target == null && name != null && !name.trim().isEmpty()) {
            List<String> keys = new ArrayList<>();
            keys.add(name.trim().toLowerCase(Locale.ROOT));
            // 设备上报的多是英文名（lsm6dsox Accelerometer…），中文关键词先翻成英文片段
            for (String[] kv : SENSOR_ALIAS) {
                for (String cn : kv[0].split("\\|")) {
                    if (!cn.isEmpty() && name.contains(cn)) keys.add(kv[1]);
                }
            }
            for (Sensor s : all) {
                String sn = s.getName() == null ? "" : s.getName().toLowerCase(Locale.ROOT);
                for (String k : keys) {
                    if (sn.contains(k)) { target = s; break; }
                }
                if (target != null) break;
            }
        }
        if (target == null) {
            throw new McpToolSpec.McpError(-32001,
                "找不到传感器「" + (name == null ? "" : name) + "」，先用 sensor action=list 看名字",
                "not_found");
        }
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<float[]> got = new AtomicReference<>();
        final long[] at = new long[]{0};
        final Sensor s0 = target;
        SensorEventListener l = new SensorEventListener() {
            public void onSensorChanged(SensorEvent e) {
                got.compareAndSet(null, e.values.clone());
                at[0] = System.currentTimeMillis();
                latch.countDown();
            }
            public void onAccuracyChanged(Sensor s, int accuracy) {}
        };
        int wait = ms > 0 ? Math.min(ms, 5000) : 1000;
        try {
            sm.registerListener(l, s0, SensorManager.SENSOR_DELAY_NORMAL);
            latch.await(wait, TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            throw new McpToolSpec.McpError(-32001, "读传感器失败: " + t, "failed");
        } finally {
            try { sm.unregisterListener(l); } catch (Throwable ignored) {}
        }
        float[] v = got.get();
        if (v == null) {
            return "等 " + wait + "ms 没收到「" + s0.getName() + "」的数据（可能被系统限流或不支持）";
        }
        StringBuilder sb = new StringBuilder();
        sb.append(s0.getName()).append("  type=").append(s0.getType()).append('\n');
        sb.append("values: ");
        for (int i = 0; i < v.length; i++) {
            if (i > 0) sb.append(", ");
            sb.append(String.format(Locale.ROOT, "%.4f", v[i]));
        }
        sb.append('\n');
        String unit = null;
        switch (s0.getType()) {
            case Sensor.TYPE_ACCELEROMETER:
            case Sensor.TYPE_LINEAR_ACCELERATION:
                unit = "m/s²"; break;
            case Sensor.TYPE_GYROSCOPE:
                unit = "rad/s"; break;
            case Sensor.TYPE_MAGNETIC_FIELD:
                unit = "μT"; break;
            case Sensor.TYPE_PRESSURE:
                unit = "hPa"; break;
            case Sensor.TYPE_LIGHT:
                unit = "lx"; break;
            case Sensor.TYPE_PROXIMITY:
                unit = "cm"; break;
            case Sensor.TYPE_RELATIVE_HUMIDITY:
                unit = "%"; break;
            case Sensor.TYPE_AMBIENT_TEMPERATURE:
                unit = "℃"; break;
            case Sensor.TYPE_STEP_COUNTER:
                unit = "步"; break;
            default:
                break;
        }
        if (unit != null) sb.append("单位: ").append(unit).append('\n');
        sb.append("精度: ").append(s0.getResolution());
        return sb.toString().trim();
    }

    // ==================== clip ====================

    public static String clip(Context c, String action, String text) throws McpToolSpec.McpError {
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

    // ==================== location ====================

    public static String location(Context c, String action, String provider, int ms)
            throws McpToolSpec.McpError {
        if (c == null) throw new McpToolSpec.McpError(-32001, "没有 Context");
        LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) throw new McpToolSpec.McpError(-32001, "拿不到 LocationManager", "unsupported");
        String a = action == null ? "last" : action.trim().toLowerCase(Locale.ROOT);
        if (a.equals("gnss") || a.equals("sat") || a.equals("satellites")) return gnss(c, ms);
        String prov = provider == null ? "" : provider.trim();
        if (prov.isEmpty()) {
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) prov = LocationManager.GPS_PROVIDER;
            else if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) prov = LocationManager.NETWORK_PROVIDER;
            else return "定位服务没开（GPS 和网络定位都关闭）";
        }
        boolean gps = LocationManager.GPS_PROVIDER.equals(prov);
        if (!lm.isProviderEnabled(prov)) {
            return "定位服务没开（" + prov + " 不可用）";
        }
        if (a.equals("last")) {
            Location l = null;
            try { l = lm.getLastKnownLocation(prov); } catch (Throwable ignored) {}
            if (l == null) return "没有缓存位置（" + prov + "），用 action=once 现取一次";
            return format(l, prov, "缓存");
        }
        int wait = ms > 0 ? Math.min(ms, 30000) : 12000;
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<Location> got = new AtomicReference<>();
        LocationListener listener = new LocationListener() {
            public void onLocationChanged(Location l) { got.compareAndSet(null, l); latch.countDown(); }
            public void onStatusChanged(String p, int st, Bundle b) {}
            public void onProviderEnabled(String p) {}
            public void onProviderDisabled(String p) {}
        };
        try {
            lm.requestSingleUpdate(prov, listener, Looper.getMainLooper());
            latch.await(wait, TimeUnit.MILLISECONDS);
        } catch (SecurityException se) {
            throw new McpToolSpec.McpError(-32001,
                "没有定位权限：先 ble_grant 或系统设置里给 ACCESS_FINE_LOCATION", "permission_denied");
        } catch (Throwable t) {
            throw new McpToolSpec.McpError(-32001, "取定位失败: " + t, "failed");
        } finally {
            try { lm.removeUpdates(listener); } catch (Throwable ignored) {}
        }
        Location l = got.get();
        if (l == null) {
            // GPS 室内无结果，换网络定位兜底
            if (gps) {
                Location n = null;
                try { n = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER); } catch (Throwable ignored) {}
                if (n != null) return format(n, LocationManager.NETWORK_PROVIDER, "GPS 超时，回退网络缓存");
            }
            return "等 " + wait + "ms 没拿到定位（室内 GPS 常无结果，试试 provider=network）";
        }
        return format(l, prov, "实时");
    }

    static String format(Location l, String prov, String tag) {
        StringBuilder sb = new StringBuilder();
        sb.append("纬度: ").append(l.getLatitude()).append('\n');
        sb.append("经度: ").append(l.getLongitude()).append('\n');
        if (l.hasAccuracy()) sb.append("精度: ±").append(String.format(Locale.ROOT, "%.1f", l.getAccuracy())).append(" m\n");
        if (l.hasAltitude()) sb.append("海拔: ").append(String.format(Locale.ROOT, "%.1f", l.getAltitude())).append(" m\n");
        if (l.hasSpeed()) sb.append("速度: ").append(String.format(Locale.ROOT, "%.2f", l.getSpeed())).append(" m/s\n");
        sb.append("来源: ").append(prov).append("（").append(tag).append("）\n");
        long age = (System.currentTimeMillis() - l.getTime()) / 1000;
        sb.append("时间: ").append(age < 5 ? "刚刚" : age + " 秒前");
        return sb.toString();
    }

    // ==================== gnss ====================

    /** 卫星状态：注册 GnssStatus 回调收一帧，返回总数、参与定位数、各星座分布与信噪比。 */
    public static String gnss(Context c, int ms) throws McpToolSpec.McpError {
        if (c == null) throw new McpToolSpec.McpError(-32001, "没有 Context");
        if (Build.VERSION.SDK_INT < 24) return "Android 7 以下没有 GnssStatus，读不到卫星信息";
        LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) throw new McpToolSpec.McpError(-32001, "拿不到 LocationManager", "unsupported");
        final int wait = ms > 0 ? Math.min(ms, 10000) : 3000;
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<GnssStatus> got = new AtomicReference<>();
        GnssStatus.Callback cb = new GnssStatus.Callback() {
            @Override public void onSatelliteStatusChanged(GnssStatus status) {
                got.set(status);                 // 每帧都更新，超时时取最新一帧
                if (hasFix(status)) latch.countDown();   // 等到有卫星参与定位才提前返回
            }
        };
        final LocationListener kick = new LocationListener() {
            public void onLocationChanged(Location l) {}
            public void onStatusChanged(String p, int st, Bundle b) {}
            public void onProviderEnabled(String p) {}
            public void onProviderDisabled(String p) {}
        };
        try {
            boolean ok;
            if (Build.VERSION.SDK_INT >= 30) ok = lm.registerGnssStatusCallback(cb, new Handler(Looper.getMainLooper()));
            else ok = lm.registerGnssStatusCallback(cb);
            if (!ok) return "注册 GNSS 回调失败：可能没有定位权限（先给 ACCESS_FINE_LOCATION）";
            // 很多机型不主动推 GnssStatus：先发起一次 GPS 定位把 GNSS 引擎叫醒
            try { lm.requestSingleUpdate(LocationManager.GPS_PROVIDER, kick, Looper.getMainLooper()); } catch (Throwable ignored) {}
            try { latch.await(wait, TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) {}
        } catch (SecurityException se) {
            throw new McpToolSpec.McpError(-32001, "没有定位权限：先给 ACCESS_FINE_LOCATION", "permission_denied");
        } catch (Throwable t) {
            throw new McpToolSpec.McpError(-32001, "读卫星状态失败: " + t, "failed");
        } finally {
            try { lm.removeUpdates(kick); } catch (Throwable ignored) {}
            try { lm.unregisterGnssStatusCallback(cb); } catch (Throwable ignored) {}
        }
        GnssStatus s = got.get();
        if (s == null) return "等 " + wait + "ms 没收到卫星状态（室内常见，去窗边或室外再试；也可先 location provider=gps 预热一下）";
        if (!hasFix(s)) return formatGnss(s) + "\n（等了 " + wait + "ms 仍没锁定：以上是最新一帧，参与定位 0 颗）";
        return formatGnss(s);
    }

    static boolean hasFix(GnssStatus s) {
        int n = s.getSatelliteCount();
        for (int i = 0; i < n; i++) if (s.usedInFix(i)) return true;
        return false;
    }

    static String formatGnss(GnssStatus s) {
        int n = s.getSatelliteCount();
        int used = 0;
        for (int i = 0; i < n; i++) if (s.usedInFix(i)) used++;
        StringBuilder sb = new StringBuilder();
        sb.append("卫星: 共 ").append(n).append(" 颗，参与定位 ").append(used).append(" 颗\n");

        java.util.LinkedHashMap<Integer, int[]> cnt = new java.util.LinkedHashMap<>();
        java.util.LinkedHashMap<Integer, double[]> snr = new java.util.LinkedHashMap<>();
        Integer[] order = new Integer[n];
        for (int i = 0; i < n; i++) {
            order[i] = i;
            int ct = s.getConstellationType(i);
            int[] a = cnt.get(ct);
            if (a == null) { a = new int[2]; cnt.put(ct, a); }
            a[0]++;
            if (s.usedInFix(i)) a[1]++;
            double[] b = snr.get(ct);
            if (b == null) { b = new double[3]; snr.put(ct, b); }
            float cn = s.getCn0DbHz(i);
            if (cn > 0) { b[0] += cn; b[1] = Math.max(b[1], cn); b[2]++; }
        }
        for (java.util.Map.Entry<Integer, int[]> e : cnt.entrySet()) {
            int ct = e.getKey();
            int[] a = e.getValue();
            double[] b = snr.get(ct);
            sb.append("  ").append(constellationName(ct)).append(": ").append(a[0]).append(" 颗（定位 ").append(a[1]).append("）");
            if (b != null && b[2] > 0) {
                sb.append(String.format(Locale.ROOT, "，信噪比均 %.1f / 最高 %.1f dB-Hz", b[0] / b[2], b[1]));
            }
            sb.append('\n');
        }
        // 信噪比最高的 5 颗
        java.util.Arrays.sort(order, new Comparator<Integer>() {
            public int compare(Integer x, Integer y) {
                return Float.compare(s.getCn0DbHz(y), s.getCn0DbHz(x));
            }
        });
        sb.append("最强 5 颗: ");
        int shown = 0;
        for (int k = 0; k < n && shown < 5; k++) {
            int i = order[k];
            if (s.getCn0DbHz(i) <= 0) continue;
            if (shown > 0) sb.append("，");
            sb.append(constellationShort(s.getConstellationType(i))).append(s.getSvid(i))
              .append(String.format(Locale.ROOT, " %.0fdB", s.getCn0DbHz(i)))
              .append(s.usedInFix(i) ? "✓" : "");
            shown++;
        }
        if (shown == 0) sb.append("无有效信号");
        return sb.toString();
    }

    static String constellationName(int ct) {
        switch (ct) {
            case GnssStatus.CONSTELLATION_GPS: return "GPS";
            case GnssStatus.CONSTELLATION_SBAS: return "SBAS";
            case GnssStatus.CONSTELLATION_GLONASS: return "GLONASS";
            case GnssStatus.CONSTELLATION_QZSS: return "QZSS";
            case GnssStatus.CONSTELLATION_BEIDOU: return "北斗";
            case GnssStatus.CONSTELLATION_GALILEO: return "Galileo";
            case GnssStatus.CONSTELLATION_IRNSS: return "IRNSS";
            default: return "未知(" + ct + ")";
        }
    }

    static String constellationShort(int ct) {
        switch (ct) {
            case GnssStatus.CONSTELLATION_GPS: return "G";
            case GnssStatus.CONSTELLATION_SBAS: return "S";
            case GnssStatus.CONSTELLATION_GLONASS: return "R";
            case GnssStatus.CONSTELLATION_QZSS: return "Q";
            case GnssStatus.CONSTELLATION_BEIDOU: return "B";
            case GnssStatus.CONSTELLATION_GALILEO: return "E";
            case GnssStatus.CONSTELLATION_IRNSS: return "I";
            default: return "?";
        }
    }

    // ==================== app_fg ====================

    public static String foreground(Context c) throws McpToolSpec.McpError {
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

    static boolean hasUsageAccess(Context c) {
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

    /** 中文/常用词 → 传感器英文名片段。设备厂商上报的名字基本都是英文。 */
    static final String[][] SENSOR_ALIAS = {
        {"加速度", "accel"},
        {"重力", "gravity"},
        {"陀螺", "gyro"},
        {"磁力", "magnetic"}, {"磁场", "magnetic"}, {"磁", "mag"},
        {"气压", "pressure"},
        {"光感", "light"}, {"光线", "light"}, {"光", "light"},
        {"距离", "proximity"}, {"接近", "proximity"},
        {"湿度", "humid"},
        {"温度", "temperature"},
        {"步", "step"},
        {"旋转", "rotation"},
        {"方向", "orientation"},
        {"线性", "linear"},
        {"心率", "heart"},
    };

    // ==================== 小工具 ====================

    static String readText(File f) {
        try (RandomAccessFile raf = new RandomAccessFile(f, "r")) {
            return raf.readLine();
        } catch (Throwable t) {
            return "";
        }
    }

    /** thermal_zone 按编号排序，保证每次输出顺序一致。 */
    static void ArraysSort(File[] fs) {
        List<File> list = new ArrayList<>();
        Collections.addAll(list, fs);
        Collections.sort(list, new Comparator<File>() {
            public int compare(File a, File b) { return a.getName().compareTo(b.getName()); }
        });
        for (int i = 0; i < fs.length; i++) fs[i] = list.get(i);
    }
}