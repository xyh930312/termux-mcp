package com.termux.app.mcp.tools.dev.reader;
import android.app.KeyguardManager;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioManager;
import android.net.TrafficStats;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.WindowManager;

import com.termux.shared.mcp.McpToolSpec;

import java.io.File;
import java.io.FileFilter;
import java.io.RandomAccessFile;
import java.util.Locale;

/**
 * 设备自身能力：状态读取、音视频外设控制、传感器、剪贴板、定位、前台应用。
 *
 * <p>与 Ble/Usb 不同，这些全是 Android 框架调用，不依赖外部进程；除亮度、前台应用
 * 需要特殊授权外，其余只要 manifest 声明过的 normal 权限就能用。</p>
 */
/** 系统状态读取：电量/温度/CPU/内存/网络/屏幕/存储/音频（由 DeviceState 拆分，行为等价）。 */
public final class SystemStateReader {

    private static final SystemStateReader INSTANCE = new SystemStateReader();

    /** 单例访问器：能力由实例承载，避免静态方法不可替换。 */
    public static SystemStateReader get() { return INSTANCE; }


    public String state(Context c, String action) throws McpToolSpec.McpError {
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

    String battery(Context c) {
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
            sb.append("状态: ").append(DevSupport.statusText(st)).append('\n');
            sb.append("供电: ").append(DevSupport.plugText(plug)).append('\n');
            sb.append("健康: ").append(DevSupport.healthText(health)).append('\n');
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

    String thermal(Context c) {
        StringBuilder sb = new StringBuilder("[温度]\n");
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
                if (pm != null) {
                    int st = pm.getCurrentThermalStatus();
                    sb.append("系统热状态: ").append(DevSupport.thermalStatusText(st)).append('\n');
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
            DevSupport.ArraysSort(zones);
            int shown = 0;
            for (File z : zones) {
                if (shown >= 12) break;
                String type = DevSupport.readText(new File(z, "type")).trim();
                String t = DevSupport.readText(new File(z, "temp")).trim();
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

    String cpu() {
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
            String cur = DevSupport.readText(new File("/sys/devices/system/cpu/cpu" + i + "/cpufreq/scaling_cur_freq")).trim();
            String max = DevSupport.readText(new File("/sys/devices/system/cpu/cpu" + i + "/cpufreq/cpuinfo_max_freq")).trim();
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

    long[] readStat() {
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

    String screen(Context c) {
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

    String net(Context c) {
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
            if (rx > 0) sb.append("累计接收: ").append(DevSupport.mb(rx)).append(" MB\n");
            if (tx > 0) sb.append("累计发送: ").append(DevSupport.mb(tx)).append(" MB\n");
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

    String mem() {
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
                String z = DevSupport.readText(new java.io.File("/sys/block/zram0/disksize")).trim();
                if (!z.isEmpty()) {
                    sb.append("ZRAM: ").append(Long.parseLong(z) / 1024 / 1024).append(" MB\n");
                }
            } catch (Throwable ignored) {}
        } catch (Throwable t) {
            sb.append("读取失败: ").append(t).append('\n');
        }
        return sb.toString().trim();
    }

    String storage() {
        StringBuilder sb = new StringBuilder("[存储]\n");
        DevSupport.part(sb, "/data", "应用数据");
        DevSupport.part(sb, "/storage/emulated/0", "内部存储");
        DevSupport.part(sb, "/system", "系统分区");
        return sb.toString().trim();
    }

    String audio(Context c) {
        StringBuilder sb = new StringBuilder("[音频]\n");
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        if (am != null) {
            int[] streams = {AudioManager.STREAM_MUSIC, AudioManager.STREAM_RING,
                AudioManager.STREAM_NOTIFICATION, AudioManager.STREAM_ALARM,
                AudioManager.STREAM_SYSTEM, AudioManager.STREAM_VOICE_CALL};
            for (int st : streams) {
                try {
                    sb.append(DevSupport.streamName(st)).append(": ")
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
}
