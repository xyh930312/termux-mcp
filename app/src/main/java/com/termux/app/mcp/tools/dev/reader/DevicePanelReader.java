package com.termux.app.mcp.tools.dev.reader;
import java.util.LinkedHashMap;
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
import java.io.File;
import java.io.FileFilter;
import java.io.RandomAccessFile;
import java.util.Locale;

class DevicePanelReader {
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
            LinkedHashMap<String, Long> m = new LinkedHashMap<>();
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
                String z = DevSupport.readText(new File("/sys/block/zram0/disksize")).trim();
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
