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
import java.io.File;
import java.io.FileFilter;
import java.io.RandomAccessFile;
import java.util.Locale;

class CpuMemReader {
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

}
