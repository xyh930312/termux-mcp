package com.termux.app.mcp.tools.dev.reader;
import android.location.GnssStatus;
import android.location.Location;
import android.media.AudioManager;
import android.os.BatteryManager;


import java.io.File;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * 设备自身能力：状态读取、音视频外设控制、传感器、剪贴板、定位、前台应用。
 *
 * <p>与 Ble/Usb 不同，这些全是 Android 框架调用，不依赖外部进程；除亮度、前台应用
 * 需要特殊授权外，其余只要 manifest 声明过的 normal 权限就能用。</p>
 */
/** 设备能力共享辅助（字节/温度/星座等格式化与文件读取）（由 DeviceState 拆分，行为等价）。 */
public final class DevSupport {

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

    static String readText(File f) {
        try (RandomAccessFile raf = new RandomAccessFile(f, "r")) {
            return raf.readLine();
        } catch (Throwable t) {
            return "";
        }
    }

    static void ArraysSort(File[] fs) {
        List<File> list = new ArrayList<>();
        Collections.addAll(list, fs);
        Collections.sort(list, new Comparator<File>() {
            public int compare(File a, File b) { return a.getName().compareTo(b.getName()); }
        });
        for (int i = 0; i < fs.length; i++) fs[i] = list.get(i);
    }

    public static String streamName(int stream) {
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

    static String mb(long bytes) {
        return String.format(Locale.ROOT, "%.1f", bytes / 1048576.0);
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

    public static void part(StringBuilder sb, String path, String name) {
        try {
            android.os.StatFs fs = new android.os.StatFs(path);
            long total = fs.getTotalBytes();
            long free = fs.getAvailableBytes();
            if (total <= 0) return;
            sb.append(name).append(": 已用 ").append(gb(total - free)).append(" / ")
              .append(gb(total)).append(" GB（剩 ").append(free * 100 / total).append("%）\n");
        } catch (Throwable ignored) {}
    }

    public static String gb(long bytes) {
        return String.format(Locale.ROOT, "%.1f", bytes / 1024.0 / 1024 / 1024);
    }
}
