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

class BatteryThermalReader {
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

}
